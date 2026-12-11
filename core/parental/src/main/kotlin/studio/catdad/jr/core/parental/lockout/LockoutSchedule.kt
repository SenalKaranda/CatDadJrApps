package studio.catdad.jr.core.parental.lockout

/**
 * The brute-force schedule of 00-shared-platform §6.4: five free attempts, then lockouts of 30 s, 1 min, 5 min,
 * 15 min, then 60 min per attempt. PIN and recovery-code attempts share one counter; a correct answer resets it.
 *
 * "Five free attempts" means the first five tries need no waiting: the fifth failure in a row starts the first lockout
 * (30 s), as on Android's own lock screen. Each further failure starts the next one.
 */
object LockoutSchedule {

    /** Failures in a row that cost no waiting. */
    const val FREE_ATTEMPTS: Int = 5

    /** The longest lockout: every failure from the ninth on. */
    const val MAX_LOCKOUT_MILLIS: Long = 60 * 60_000L

    private val LOCKOUTS = longArrayOf(30_000L, 60_000L, 5 * 60_000L, 15 * 60_000L)

    /** The lockout that the [failures]-th failure in a row starts: 0 for the free ones. */
    fun lockoutMillisAfter(failures: Int): Long = when {
        failures < FREE_ATTEMPTS -> 0L
        failures - FREE_ATTEMPTS < LOCKOUTS.size -> LOCKOUTS[failures - FREE_ATTEMPTS]
        else -> MAX_LOCKOUT_MILLIS
    }

    /** Free attempts left after [failures] failures in a row (0 once lockouts have started). */
    fun freeAttemptsLeft(failures: Int): Int = (FREE_ATTEMPTS - failures).coerceAtLeast(0)
}
