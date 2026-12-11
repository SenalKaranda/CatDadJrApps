package studio.catdad.jr.core.parental.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.parental.LockoutStatus
import studio.catdad.jr.core.parental.ParentalSettings
import studio.catdad.jr.core.parental.PinRules
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.SettingChange
import studio.catdad.jr.core.parental.crypto.HashRecord
import studio.catdad.jr.core.parental.crypto.PepperException
import studio.catdad.jr.core.parental.crypto.PepperKey
import studio.catdad.jr.core.parental.crypto.PinHasher
import studio.catdad.jr.core.parental.crypto.RecoveryCodes
import studio.catdad.jr.core.parental.lockout.LockoutAnchor
import studio.catdad.jr.core.parental.lockout.LockoutSchedule
import studio.catdad.jr.core.parental.lockout.LockoutTime
import studio.catdad.jr.core.parental.lockout.ParentalClock
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/** Which secret a check was about. */
internal enum class SecretKind { Pin, Recovery }

/**
 * Proof of one correct PIN or recovery code, for the one action or change it was asked for (00-shared-platform §6.5):
 * in memory only, never persisted or logged, spent once, and void after [MAX_AGE_MILLIS] or for another store. A gate
 * approval spends it; so does the change it was asked for. It is never an approval for a time window.
 */
internal class ParentGrant(
    val kind: SecretKind,
    private val issuer: Any,
    private val issuedAt: Long,
) {
    private val spent = AtomicBoolean(false)

    fun isUsable(issuer: Any, now: Long): Boolean =
        !spent.get() && issuer === this.issuer && now - issuedAt in 0..MAX_AGE_MILLIS

    /** Spends it: true exactly once, and only while it is usable. */
    fun spend(issuer: Any, now: Long): Boolean = isUsable(issuer, now) && spent.compareAndSet(false, true)

    override fun toString(): String = "ParentGrant($kind)"

    companion object {
        /** A flow that takes longer than this between the check and the change asks again. */
        const val MAX_AGE_MILLIS: Long = 10 * 60_000L
    }
}

/** The answer to one PIN or recovery-code attempt. */
internal sealed interface PinCheck {
    /** Correct: the counter is back to zero. */
    class Correct(val grant: ParentGrant) : PinCheck

    /** Wrong, and counted. [lockoutMillis] > 0 when this failure started a lockout. */
    data class Wrong(val freeAttemptsLeft: Int, val lockoutMillis: Long) : PinCheck

    /** A lockout is running: nothing was checked or counted. */
    data class LockedOut(val remainingMillis: Long) : PinCheck

    /** No PIN is set, or the store is not loaded: nothing can be checked. */
    data object NotSet : PinCheck

    /** Not a well-formed recovery code: nothing was checked or counted. */
    data object InvalidInput : PinCheck

    /** The check could not run (storage or key store). If the attempt was already counted, it stays counted. */
    data object Failed : PinCheck
}

/** The answer to a change: first-run setup, a new PIN or a new recovery code. */
internal enum class SaveResult { Saved, NotAllowed, Invalid, Failed }

/**
 * The parent PIN store (00-shared-platform §6.3, §6.4, §6.6): `parental.pb`, a DataStore file in
 * `noBackupFilesDir/datastore/` (never backed up; every app's `data_extraction_rules.xml` also excludes it).
 *
 * **One queue.** Every call (checks, setup, changes, settings, lockout reads) is queued in call order and run by a
 * single coroutine in the store's scope, after the first read: two attempts can never overlap, and a check that has
 * started runs to its end even when its caller goes away. Secrets are copied into the queued call and zeroed when it
 * has run (or been dropped); the caller zeroes its own array.
 *
 * **Never open.** No file means [PinStatus.Unset]. A corrupt file (bad UTF-8 or JSON, too big, an unknown version, a
 * hash record that fails a check) is replaced by an empty one: [PinStatus.Unset]. A file with a PIN whose Keystore key
 * is gone (restore, transfer) is [PinStatus.Unset] too. Unset only allows the first-run setup, which needs no PIN;
 * every check answers [PinCheck.NotSet] and every gate says no. A damaged counter or lockout never unsets a PIN: it
 * keeps the PIN and locks out for the longest lockout from now ([lockOutDamagedAttempts]); a damaged setting reads as
 * its safe default ([parentalStateOf]). An IO error while reading is not corruption: the store stays
 * [PinStatus.Loading] (every gate says no) and reads again, after [FIRST_READ_RETRY_MS] doubling to
 * [MAX_READ_RETRY_MS]. A Keystore that cannot answer is treated the same way.
 *
 * **Brute force (§6.4).** A check first persists the incremented failure counter together with the lockout this
 * failure would start, then verifies, then resets both when the answer is right. Killing the process in between leaves
 * the attempt counted. While a lockout runs nothing is checked or counted. PIN and recovery code share the counter.
 *
 * **Settings** change only while a PIN is set and only when the caller says a parent session runs (`hasSession`,
 * asked inside the queue); "Read PIN keys aloud" may also be chosen before the PIN exists (first run) and is then
 * stored with it by [setUp].
 */
internal class ParentalStore private constructor(
    private val dataStore: DataStore<ParentalState>,
    private val pepper: PepperKey,
    private val hasher: PinHasher,
    private val random: SecureRandom,
    val clock: ParentalClock,
    private val computeDispatcher: CoroutineDispatcher,
    scope: CoroutineScope,
) {

    /** A queued call. [cleanup] runs after it ran, or when it is dropped unrun; it zeroes the call's secrets. */
    private class Operation(val run: suspend () -> Any?, val cleanup: () -> Unit) {
        val done = CompletableDeferred<Any?>()
    }

    private val queue = Channel<Operation>(Channel.UNLIMITED) { operation ->
        operation.cleanup()
        operation.done.cancel()
    }

    /** The file's content as last read or written. Only the queue's coroutine touches it. */
    private var state: ParentalState = ParentalState.Empty

    /** "Read PIN keys aloud" chosen while no PIN is set: stored with the PIN by [setUp]. Queue only. */
    private var pendingReadPinKeysAloud: Boolean = false

    private val statusFlow = MutableStateFlow(PinStatus.Loading)
    private val settingsFlow = MutableStateFlow(ParentalSettings.Defaults)

    val status: StateFlow<PinStatus> = statusFlow.asStateFlow()

    /** The parent's settings while a PIN is set; [ParentalSettings.Defaults] otherwise. */
    val settings: StateFlow<ParentalSettings> = settingsFlow.asStateFlow()

    init {
        scope.launch {
            try {
                load()
                for (operation in queue) execute(operation)
            } finally {
                queue.cancel()
            }
        }
    }

    /** Checks [pin] (00 §6.4: count, verify, reset). [pin] is not changed. */
    suspend fun checkPin(pin: CharArray): PinCheck {
        val secret = pin.copyOf()
        return enqueue(cleanup = { secret.fill(ZERO) }) { check(secret, SecretKind.Pin) }
    }

    /** Checks a typed recovery code (any case, dashes and spaces ignored). Shares the PIN's counter and lockout. */
    suspend fun checkRecoveryCode(code: CharArray): PinCheck {
        val normalized = RecoveryCodes.normalize(code) ?: return PinCheck.InvalidInput
        return enqueue(cleanup = { normalized.fill(ZERO) }) { check(normalized, SecretKind.Recovery) }
    }

    /**
     * The first-run setup (00 §6.2 steps 2–3): a new Keystore key, then the PIN and the recovery code, written together
     * with the "Read PIN keys aloud" choice made before ([setReadPinKeysAloud]). Only while [PinStatus.Unset];
     * [SaveResult.NotAllowed] otherwise.
     */
    suspend fun setUp(pin: CharArray, recoveryCode: CharArray): SaveResult {
        val pinCopy = pin.copyOf()
        val code = RecoveryCodes.normalize(recoveryCode)
        if (!PinRules.isValid(pinCopy) || code == null) {
            pinCopy.fill(ZERO)
            code?.fill(ZERO)
            return SaveResult.Invalid
        }
        return enqueue(cleanup = { pinCopy.fill(ZERO); code.fill(ZERO) }) {
            if (statusFlow.value != PinStatus.Unset) return@enqueue SaveResult.NotAllowed
            // Old PIN material goes first: a verifier must never outlive the key it was made with, or a failed write
            // below could leave a "set" PIN that nothing can match.
            if (!persist(ParentalState.Empty)) return@enqueue SaveResult.Failed
            val records = try {
                withContext(computeDispatcher) {
                    pepper.recreate()
                    hasher.hash(pinCopy) to hasher.hash(code)
                }
            } catch (e: PepperException) {
                return@enqueue SaveResult.Failed
            }
            val created = ParentalState(pin = records.first, recovery = records.second, readPinKeysAloud = pendingReadPinKeysAloud)
            if (!persist(created)) return@enqueue SaveResult.Failed
            publish(PinStatus.Set)
            SaveResult.Saved
        }
    }

    /** "Forgot PIN" (00 §6.6): after a correct recovery code, a new PIN and a new recovery code; the old code is void. */
    suspend fun resetWithRecoveryCode(grant: ParentGrant, newPin: CharArray, newRecoveryCode: CharArray): SaveResult =
        replace(grant, SecretKind.Recovery, newPin, newRecoveryCode)

    /** "Change PIN": after a correct PIN, a new PIN. The recovery code stays. */
    suspend fun changePin(grant: ParentGrant, newPin: CharArray): SaveResult = replace(grant, SecretKind.Pin, newPin, null)

    /** "New recovery code": after a correct PIN, a new recovery code; the old one is void. */
    suspend fun replaceRecoveryCode(grant: ParentGrant, newRecoveryCode: CharArray): SaveResult =
        replace(grant, SecretKind.Pin, null, newRecoveryCode)

    /** Spends a PIN grant for one gate approval: true exactly once per correct PIN. */
    fun redeem(grant: ParentGrant): Boolean = grant.kind == SecretKind.Pin && grant.spend(this, clock.elapsedRealtime())

    /** Failures in a row and the time left of the current lockout; re-anchors the lockout (see [LockoutAnchor]). */
    suspend fun lockoutStatus(): LockoutStatus = enqueue {
        if (statusFlow.value != PinStatus.Set) LockoutStatus(0, 0) else LockoutStatus(state.failedAttempts, lockoutRemaining())
    }

    /** "Ask for PIN each time I share" (00 §6.5). Only while a PIN is set and [hasSession] says a parent session runs. */
    suspend fun setAskPinForShare(ask: Boolean, hasSession: () -> Boolean): SettingChange =
        updateSettings(hasSession) { it.copy(askPinForShare = ask) }

    /** Whether an import needs the PIN: an owner decision (WP-C02), so not public yet. As [setAskPinForShare]. */
    suspend fun setAskPinForImport(ask: Boolean, hasSession: () -> Boolean): SettingChange =
        updateSettings(hasSession) { it.copy(askPinForImport = ask) }

    /**
     * "Read PIN keys aloud (for screen-reader users)". While a PIN is set: as [setAskPinForShare]. While none is set
     * (the first-run screen, before the PIN): kept in memory, shown in [settings] and stored by [setUp]; no session is
     * needed, as nothing is protected yet.
     */
    suspend fun setReadPinKeysAloud(on: Boolean, hasSession: () -> Boolean): SettingChange = enqueue {
        when (statusFlow.value) {
            PinStatus.Loading -> SettingChange.Unavailable
            PinStatus.Unset -> {
                pendingReadPinKeysAloud = on
                publish(PinStatus.Unset)
                SettingChange.Saved
            }
            PinStatus.Set -> changeSettings(hasSession) { it.copy(readPinKeysAloud = on) }
        }
    }

    /** A new recovery code from this store's `SecureRandom`; the caller zeroes it. */
    fun newRecoveryCode(): CharArray = RecoveryCodes.generate(random)

    private suspend fun check(secret: CharArray, kind: SecretKind): PinCheck {
        if (statusFlow.value != PinStatus.Set) return PinCheck.NotSet
        val remaining = lockoutRemaining()
        if (remaining > 0) return PinCheck.LockedOut(remaining)
        val before = state
        val record = before.recordOf(kind) ?: return PinCheck.NotSet

        // 1. Count the attempt, and the lockout it starts if it is wrong, before anything is checked.
        val failures = (before.failedAttempts + 1).coerceAtMost(StoredParental.MAX_FAILED_ATTEMPTS)
        val lockoutMillis = LockoutSchedule.lockoutMillisAfter(failures)
        val lockout = if (lockoutMillis > 0) LockoutAnchor.start(clock, lockoutMillis) else null
        val counted = before.copy(failedAttempts = failures, lockout = lockout)
        if (!persist(counted)) return PinCheck.Failed

        // 2. Verify.
        val correct = try {
            withContext(computeDispatcher) { hasher.matches(secret, record) }
        } catch (e: PepperException) {
            return PinCheck.Failed // counted: a key-store failure is never a free attempt
        }
        if (!correct) return PinCheck.Wrong(LockoutSchedule.freeAttemptsLeft(failures), lockoutMillis)

        // 3. Reset, and re-hash a record made with an older scheme or fewer iterations (upgrade on login). If this
        //    write fails, the attempt stays counted: the safe way round.
        val upgraded = if (hasher.isCurrent(record)) {
            record
        } else {
            try {
                withContext(computeDispatcher) { hasher.hash(secret) }
            } catch (e: PepperException) {
                record
            }
        }
        persist(counted.copy(failedAttempts = 0, lockout = null).withRecord(kind, upgraded))
        return PinCheck.Correct(ParentGrant(kind, this, clock.elapsedRealtime()))
    }

    private suspend fun replace(grant: ParentGrant, kind: SecretKind, newPin: CharArray?, newCode: CharArray?): SaveResult {
        val pinCopy = newPin?.copyOf()
        val code = newCode?.let { RecoveryCodes.normalize(it) }
        val wellFormed = (newPin == null || PinRules.isValid(pinCopy!!)) &&
            (newCode == null || code != null) &&
            (newPin != null || newCode != null) &&
            (kind != SecretKind.Recovery || (newPin != null && newCode != null))
        if (!wellFormed) {
            pinCopy?.fill(ZERO)
            code?.fill(ZERO)
            return SaveResult.Invalid
        }
        return enqueue(cleanup = { pinCopy?.fill(ZERO); code?.fill(ZERO) }) {
            if (statusFlow.value != PinStatus.Set) return@enqueue SaveResult.NotAllowed
            if (grant.kind != kind || !grant.isUsable(this, clock.elapsedRealtime())) return@enqueue SaveResult.NotAllowed
            val records = try {
                withContext(computeDispatcher) { pinCopy?.let(hasher::hash) to code?.let(hasher::hash) }
            } catch (e: PepperException) {
                return@enqueue SaveResult.Failed
            }
            val next = state.copy(
                pin = records.first ?: state.pin,
                recovery = records.second ?: state.recovery,
                failedAttempts = 0,
                lockout = null,
            )
            if (!persist(next)) return@enqueue SaveResult.Failed
            grant.spend(this, clock.elapsedRealtime())
            SaveResult.Saved
        }
    }

    private suspend fun updateSettings(hasSession: () -> Boolean, change: (ParentalSettings) -> ParentalSettings): SettingChange =
        enqueue { if (statusFlow.value != PinStatus.Set) SettingChange.Unavailable else changeSettings(hasSession, change) }

    /** On the queue, while a PIN is set: [change] the settings if a parent session runs. */
    private suspend fun changeSettings(hasSession: () -> Boolean, change: (ParentalSettings) -> ParentalSettings): SettingChange {
        if (!hasSession()) return SettingChange.NoSession
        val next = change(state.settings())
        val changed = state.copy(
            askPinForShare = next.askPinForShare,
            askPinForImport = next.askPinForImport,
            readPinKeysAloud = next.readPinKeysAloud,
        )
        if (!persist(changed)) return SettingChange.Failed
        publish(PinStatus.Set)
        return SettingChange.Saved
    }

    /**
     * A file whose counter or lockout failed its checks keeps its PIN and locks out now, for the longest lockout, with
     * at least [LockoutSchedule.FREE_ATTEMPTS] failures counted (WP-C02 review H1: fail closed into a lockout, never
     * "no PIN"). The repair is written at once; when that write fails it holds in memory, and the next start repairs
     * the file again.
     */
    private suspend fun lockOutDamagedAttempts() {
        val repaired = state.copy(
            failedAttempts = maxOf(state.failedAttempts, LockoutSchedule.FREE_ATTEMPTS),
            lockout = LockoutAnchor.start(clock, LockoutSchedule.MAX_LOCKOUT_MILLIS),
            attemptsDamaged = false,
        )
        state = repaired
        persist(repaired)
    }

    /**
     * What is left of the current lockout (00 §6.4, [LockoutTime]). When the lockout has run down by at least
     * [CHECKPOINT_MILLIS] since it was anchored, it is re-anchored in the current boot, so a reboot later costs at most
     * what was left then. A failed re-anchor changes nothing: the old anchor only errs on the long side.
     */
    private suspend fun lockoutRemaining(): Long {
        val anchor = state.lockout ?: return 0
        val left = LockoutTime.remaining(anchor, clock)
        if (left > 0 && anchor.duration - left >= CHECKPOINT_MILLIS) {
            persist(state.copy(lockout = LockoutAnchor.anchor(clock, left)))
        }
        return left
    }

    /** Reads the file; an IO or key-store error is retried with a capped backoff, never taken as "no PIN". */
    private suspend fun load() {
        var wait = FIRST_READ_RETRY_MS
        while (true) {
            val loaded = try {
                val read = dataStore.data.first()
                read to (read.hasPin && pepper.exists())
            } catch (e: IOException) {
                null
            } catch (e: PepperException) {
                null
            }
            if (loaded != null) {
                state = loaded.first
                pendingReadPinKeysAloud = state.readPinKeysAloud
                if (loaded.second && state.attemptsDamaged) lockOutDamagedAttempts()
                publish(if (loaded.second) PinStatus.Set else PinStatus.Unset)
                if (loaded.second) lockoutRemaining()
                return
            }
            delay(wait)
            wait = (wait * 2).coerceAtMost(MAX_READ_RETRY_MS)
        }
    }

    private fun publish(status: PinStatus) {
        settingsFlow.value = when (status) {
            PinStatus.Set -> state.settings()
            PinStatus.Unset -> ParentalSettings.Defaults.copy(readPinKeysAloud = pendingReadPinKeysAloud)
            PinStatus.Loading -> ParentalSettings.Defaults
        }
        statusFlow.value = status
    }

    /** Writes [next]; false when nothing was written (DataStore writes atomically). */
    private suspend fun persist(next: ParentalState): Boolean = try {
        state = dataStore.updateData { next }
        true
    } catch (e: IOException) {
        false
    }

    /** Queues [run] at once (no suspension before that), then waits for its result. */
    private suspend fun <T> enqueue(cleanup: () -> Unit = {}, run: suspend () -> T): T {
        val operation = Operation(run, cleanup)
        val sent = queue.trySend(operation)
        if (sent.isFailure) {
            cleanup()
            throw CancellationException("ParentalStore is closed", sent.exceptionOrNull())
        }
        @Suppress("UNCHECKED_CAST")
        return operation.done.await() as T
    }

    private suspend fun execute(operation: Operation) {
        try {
            operation.done.complete(operation.run())
        } catch (e: CancellationException) {
            operation.done.cancel(e)
            throw e
        } catch (e: Exception) {
            // Not expected (IO and key-store errors are answers); the caller gets it, the queue goes on.
            operation.done.completeExceptionally(e)
        } finally {
            operation.cleanup()
        }
    }

    companion object {
        /** The file name (00 §6.3); every app's backup rules exclude `datastore/parental.pb`. */
        const val FILE_NAME: String = "parental.pb"

        /** First wait before the file is read again after an IO error; it doubles up to [MAX_READ_RETRY_MS]. */
        const val FIRST_READ_RETRY_MS: Long = 100

        /** Longest wait between two reads of a file that keeps failing. */
        const val MAX_READ_RETRY_MS: Long = 2_000

        /** A lockout is re-anchored once it has run down by this much (each write is one small file). */
        const val CHECKPOINT_MILLIS: Long = 10_000

        private const val ZERO = '\u0000'

        /** The app's store: `noBackupFilesDir/datastore/parental.pb`. One per process. */
        fun create(
            context: Context,
            scope: CoroutineScope,
            ioDispatcher: CoroutineDispatcher,
            computeDispatcher: CoroutineDispatcher,
            pepper: PepperKey,
            clock: ParentalClock,
        ): ParentalStore {
            val appContext = context.applicationContext
            val random = SecureRandom()
            // Resolved lazily, on the IO dispatcher: noBackupFilesDir may touch the disk.
            return create(scope, ioDispatcher, computeDispatcher, pepper, clock, PinHasher(pepper, random), random) {
                File(appContext.noBackupFilesDir, "datastore/$FILE_NAME")
            }
        }

        internal fun create(
            scope: CoroutineScope,
            ioDispatcher: CoroutineDispatcher,
            computeDispatcher: CoroutineDispatcher,
            pepper: PepperKey,
            clock: ParentalClock,
            hasher: PinHasher,
            random: SecureRandom,
            produceFile: () -> File,
        ): ParentalStore {
            val storeScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) + ioDispatcher)
            val dataStore = DataStoreFactory.create(
                serializer = ParentalFileSerializer,
                corruptionHandler = ReplaceFileCorruptionHandler { ParentalState.Empty },
                scope = storeScope,
                produceFile = produceFile,
            )
            return ParentalStore(dataStore, pepper, hasher, random, clock, computeDispatcher, storeScope)
        }
    }
}

private fun ParentalState.settings(): ParentalSettings = ParentalSettings(askPinForShare, askPinForImport, readPinKeysAloud)

private fun ParentalState.recordOf(kind: SecretKind): HashRecord? = when (kind) {
    SecretKind.Pin -> pin
    SecretKind.Recovery -> recovery
}

private fun ParentalState.withRecord(kind: SecretKind, record: HashRecord): ParentalState = when (kind) {
    SecretKind.Pin -> copy(pin = record)
    SecretKind.Recovery -> copy(recovery = record)
}
