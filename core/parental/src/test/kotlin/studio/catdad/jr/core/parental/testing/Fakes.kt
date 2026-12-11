package studio.catdad.jr.core.parental.testing

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.crypto.PepperException
import studio.catdad.jr.core.parental.crypto.PepperKey
import studio.catdad.jr.core.parental.crypto.PinHasher
import studio.catdad.jr.core.parental.lockout.ParentalClock
import studio.catdad.jr.core.parental.store.ParentalStore
import java.io.File
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Stands in for the Android Keystore (Robolectric has none): an HMAC-SHA256 key in memory. [recreate] makes a new
 * random key, as the Keystore would. Hooks let a test fail a call or "kill the process" in the middle of one.
 */
internal class FakePepper : PepperKey {
    // Volatile: UI tests call it from the store's IO threads and read it from the test thread.
    @Volatile
    private var key: ByteArray? = null

    /** Calls to [mac] so far. */
    @Volatile
    var macCalls: Int = 0
        private set

    /** Runs at the start of every [mac] (after counting it). */
    @Volatile
    var onMac: (() -> Unit)? = null

    @Volatile
    var failMac: Boolean = false

    @Volatile
    var failExists: Boolean = false

    @Volatile
    var failRecreate: Boolean = false

    override fun exists(): Boolean {
        if (failExists) throw PepperException("fake: no answer")
        return key != null
    }

    override fun recreate() {
        if (failRecreate) throw PepperException("fake: cannot create")
        key = ByteArray(32).also { SecureRandom().nextBytes(it) }
    }

    override fun mac(data: ByteArray): ByteArray {
        macCalls++
        onMac?.invoke()
        if (failMac) throw PepperException("fake: refused")
        val k = key ?: throw PepperException("fake: missing")
        return Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, "HmacSHA256")) }.doFinal(data)
    }

    /** The key is gone, as after a restore onto another device. */
    fun lose() {
        key = null
    }
}

/** Clocks a test can move: elapsed and wall time, and the boot count (a "reboot" resets the elapsed clock). */
internal class FakeClock(
    @Volatile var elapsed: Long = 5_000_000L,
    @Volatile var wall: Long = 1_800_000_000_000L,
    @Volatile var boot: Int? = 42,
) : ParentalClock {
    override fun elapsedRealtime(): Long = elapsed
    override fun wallTime(): Long = wall
    override fun bootCount(): Int? = boot

    /** Real time passes. */
    fun advance(millis: Long) {
        elapsed += millis
        wall += millis
    }

    /** The device restarts and has been up for [upMillis] (the wall clock moved on by that much). */
    fun reboot(upMillis: Long = 20_000L) {
        boot = boot?.plus(1)
        elapsed = upMillis
        wall += upMillis
    }
}

/** Fast stretching for tests: the scheme is the same, only the iteration count is lower. */
internal const val TEST_ITERATIONS: Int = 1_000

/** A store on [file] in [scope]; IO and stretching on [dispatcher]. */
internal fun testStore(
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    file: File,
    pepper: PepperKey,
    clock: ParentalClock,
    iterations: Int = TEST_ITERATIONS,
): ParentalStore {
    val random = SecureRandom()
    return ParentalStore.create(scope, dispatcher, dispatcher, pepper, clock, PinHasher(pepper, random, iterations), random) { file }
}

/** Runs [block] with a store of its own; the store's coroutines are stopped (and the file released) afterwards. */
internal suspend fun <T> withStore(
    dispatcher: CoroutineDispatcher,
    file: File,
    pepper: PepperKey,
    clock: ParentalClock,
    iterations: Int = TEST_ITERATIONS,
    block: suspend (ParentalStore) -> T,
): T {
    val job = Job()
    val store = testStore(CoroutineScope(job), dispatcher, file, pepper, clock, iterations)
    try {
        return block(store)
    } finally {
        job.cancelAndJoin()
    }
}

/** Waits for the first read. */
internal suspend fun ParentalStore.loaded(): PinStatus = status.first { it != PinStatus.Loading }

internal fun pin(text: String): CharArray = text.toCharArray()

/** A fixed, valid recovery code for tests. */
internal const val CODE: String = "ABCDEFGHJK23"

/** Another valid recovery code. */
internal const val OTHER_CODE: String = "ZYXWVUTS7654"
