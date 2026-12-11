package studio.catdad.jr.core.parental

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import studio.catdad.jr.core.parental.crypto.AndroidKeyStorePepper
import studio.catdad.jr.core.parental.crypto.PepperKey
import studio.catdad.jr.core.parental.crypto.PinHasher
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.gate.ParentGate
import studio.catdad.jr.core.parental.gate.PinGate
import studio.catdad.jr.core.parental.gate.PinImportGate
import studio.catdad.jr.core.parental.gate.PinShareGate
import studio.catdad.jr.core.parental.lockout.ParentalClock
import studio.catdad.jr.core.parental.session.ParentSession
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.store.ParentalStore
import studio.catdad.jr.core.parental.ui.FlowStates
import java.io.File
import java.security.SecureRandom

/** What the parent button led to ([ParentalControls.openParentArea]). */
enum class ParentAreaEntry {
    /** The PIN was right: a parent session runs. Show the parent area (inside `ParentArea`). */
    Entered,

    /** No PIN is set: show `FirstRunPinSetup`, then the app's own first-run steps (00 §6.2 steps 4–5). */
    NeedsSetup,

    /**
     * The prompt was cancelled (or another one was showing), or the app went to the background before the session
     * could start: stay in the kid UI.
     */
    Denied,

    /** `parental.pb` could not be read in time: stay in the kid UI (try again later). */
    Unavailable,
}

/**
 * The parent PIN gate of one app (00-shared-platform §6): create **one per process** with [create] in the composition
 * root, compose `ParentGateHost` once at the root of the UI, and use:
 * - [openParentArea] from `ParentButton(onOpen = …)`; then the parent area inside `ParentArea(controls, onExit) { … }`;
 * - [parentGate] for every per-action gate (external exits such as the About screen's `mailto:`, delete-all, app
 *   actions); [shareGate] for `Sharer.prepare`; [newImportGate] for each photo import;
 * - [session] (`end(SessionEndReason.Done)` from the parent area's Done / back / up);
 * - `FirstRunPinSetup`, `ChangePinFlow`, `NewRecoveryCodeFlow`, [settings] / [setAskPinForShare] /
 *   [setReadPinKeysAloud] and [lockoutStatus] in the parent area's Security section (00 §6.7 item 6).
 *
 * Every change here needs a running parent session (a setting answers [SettingChange.NoSession] without one; the
 * Security flows show nothing); only this module starts a session.
 *
 * See docs/build/README.md §3.5 for the whole contract.
 */
class ParentalControls internal constructor(
    internal val store: ParentalStore,
    internal val gate: PinGate,
    /** The parent session (00 §6.5). */
    val session: ParentSession,
    private val mainDispatcher: CoroutineDispatcher,
    mainScope: CoroutineScope,
) {
    /** Whether a PIN is set. [PinStatus.Unset] and [PinStatus.Loading] never unlock anything. */
    val status: StateFlow<PinStatus> get() = store.status

    /** The parent's settings while a PIN is set; the safe defaults (PIN for everything) otherwise. */
    val settings: StateFlow<ParentalSettings> get() = store.settings

    /** The per-action PIN gate: asks every time, also inside a parent session. */
    val parentGate: ParentGate get() = gate

    /** The `ShareGate` for `Sharer.prepare`: the PIN for each share unless the parent turned that off. */
    val shareGate: PinShareGate = PinShareGate(store, gate)

    /** A new `ImportGate` for **one** photo import (see [PinImportGate]). */
    fun newImportGate(): PinImportGate = PinImportGate(store, gate)

    /** The UI flows' in-progress state: kept across configuration changes, never in saved state. */
    internal val flows: FlowStates = FlowStates(store, gate, mainScope)

    /**
     * The parent button's action (00 §6.1). [ParentAreaEntry.Entered] (the PIN was right; a session now runs),
     * [ParentAreaEntry.NeedsSetup] (no PIN: run the first-run setup), [ParentAreaEntry.Denied] or
     * [ParentAreaEntry.Unavailable]. Call it from a UI coroutine.
     */
    suspend fun openParentArea(): ParentAreaEntry {
        val status = withTimeoutOrNull(PinGate.LOAD_TIMEOUT_MILLIS) { store.status.first { it != PinStatus.Loading } }
        return when (status) {
            PinStatus.Unset -> ParentAreaEntry.NeedsSetup
            PinStatus.Set -> {
                // The session starts only if the app is still in the foreground once the PIN is through (L3).
                if (gate.requirePin(GateReason.OpenParentArea) && withContext(mainDispatcher) { session.start() }) {
                    ParentAreaEntry.Entered
                } else {
                    ParentAreaEntry.Denied
                }
            }
            PinStatus.Loading, null -> ParentAreaEntry.Unavailable
        }
    }

    /**
     * "Ask for PIN each time I share" (00 §6.5, default on). Only inside a parent session ([SettingChange.NoSession]
     * otherwise) and while a PIN is set.
     */
    suspend fun setAskPinForShare(ask: Boolean): SettingChange = store.setAskPinForShare(ask, ::hasSession)

    /**
     * "Read PIN keys aloud (for screen-reader users)", default off (see [ParentalSettings.readPinKeysAloud]). While a
     * PIN is set: only inside a parent session ([SettingChange.NoSession] otherwise), from the Security section. While
     * none is set: the first-run screen offers it before the PIN (a blind parent needs it on to type one); it takes
     * effect on the setup pads at once and is stored with the PIN.
     */
    suspend fun setReadPinKeysAloud(on: Boolean): SettingChange = store.setReadPinKeysAloud(on, ::hasSession)

    private fun hasSession(): Boolean = session.isActive.value

    /** Failures in a row and the time left of the current lockout, for the Security section. */
    suspend fun lockoutStatus(): LockoutStatus = store.lockoutStatus()

    companion object {
        /**
         * The app's parental controls. [scope] must live as long as the process (an application scope); [ioDispatcher]
         * runs file IO (`Dispatchers.IO`), [computeDispatcher] the PIN stretching (`Dispatchers.Default`).
         * [onSessionEnded] runs on the main thread when a parent session ends, however it ends: WP-C08 starts
         * `FeatureFlags.applyPendingChanges()` from it, with `scope.launch(start = CoroutineStart.UNDISPATCHED)`
         * (docs/build/README.md §3.2, §3.5). Call on the main thread.
         */
        fun create(
            context: Context,
            scope: CoroutineScope,
            ioDispatcher: CoroutineDispatcher,
            computeDispatcher: CoroutineDispatcher,
            onSessionEnded: (SessionEndReason) -> Unit,
            pepper: PepperKey = AndroidKeyStorePepper(context),
            clock: ParentalClock = ParentalClock.system(context),
        ): ParentalControls {
            val store = ParentalStore.create(context, scope, ioDispatcher, computeDispatcher, pepper, clock)
            return assemble(context, scope, store, clock, Dispatchers.Main.immediate, ProcessLifecycleOwner.get().lifecycle, onSessionEnded)
        }

        /** For tests: an explicit file, iteration count, randomness, main dispatcher and process lifecycle. */
        internal fun create(
            context: Context,
            scope: CoroutineScope,
            ioDispatcher: CoroutineDispatcher,
            computeDispatcher: CoroutineDispatcher,
            mainDispatcher: CoroutineDispatcher,
            processLifecycle: Lifecycle,
            pepper: PepperKey,
            clock: ParentalClock,
            iterations: Int,
            file: File,
            onSessionEnded: (SessionEndReason) -> Unit = {},
            random: SecureRandom = SecureRandom(),
        ): ParentalControls {
            val store = ParentalStore.create(
                scope, ioDispatcher, computeDispatcher, pepper, clock, PinHasher(pepper, random, iterations), random,
            ) { file }
            return assemble(context, scope, store, clock, mainDispatcher, processLifecycle, onSessionEnded)
        }

        private fun assemble(
            context: Context,
            scope: CoroutineScope,
            store: ParentalStore,
            clock: ParentalClock,
            mainDispatcher: CoroutineDispatcher,
            processLifecycle: Lifecycle,
            onSessionEnded: (SessionEndReason) -> Unit,
        ): ParentalControls {
            val mainScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) + mainDispatcher)
            val session = ParentSession(
                appContext = context.applicationContext,
                processLifecycle = processLifecycle,
                elapsedRealtime = clock::elapsedRealtime,
                mainScope = mainScope,
                onEnded = onSessionEnded,
            )
            return ParentalControls(store, PinGate(store), session, mainDispatcher, mainScope)
        }
    }
}
