package studio.catdad.jr.core.parental.lockout

/**
 * A running lockout as `parental.pb` keeps it (00-shared-platform §6.4): the `BOOT_COUNT` of the boot it was anchored
 * in, its deadline on that boot's elapsed clock, its deadline on the wall clock, and [duration], what was left of it
 * when it was anchored. It is re-anchored (its [duration] shrinks) whenever the store looks at it, so a reboot costs as
 * little extra waiting as possible.
 */
internal data class LockoutAnchor(
    val bootCount: Int?,
    val elapsedDeadline: Long,
    val wallDeadline: Long,
    val duration: Long,
) {
    /** The elapsed-clock time it was anchored at. */
    val anchoredAt: Long get() = elapsedDeadline - duration

    override fun toString(): String = "LockoutAnchor(boot=$bootCount, duration=$duration)"

    companion object {
        /** A lockout of [duration] milliseconds from now. */
        fun start(clock: ParentalClock, duration: Long): LockoutAnchor = anchor(clock, duration)

        /** A lockout with [remaining] milliseconds left from now, anchored in the current boot. */
        fun anchor(clock: ParentalClock, remaining: Long): LockoutAnchor {
            val now = clock.elapsedRealtime()
            return LockoutAnchor(
                bootCount = validBootCount(clock.bootCount()),
                elapsedDeadline = saturatingAdd(now, remaining),
                wallDeadline = saturatingAdd(clock.wallTime(), remaining),
                duration = remaining,
            )
        }
    }
}

/**
 * How long a lockout still runs (00-shared-platform §6.4: "a kid changing the clock or rebooting must not skip the
 * lockout").
 *
 * - **Same boot** (the boot count is unchanged, and the elapsed clock has not gone back): the elapsed-clock deadline
 *   alone. Nobody can set that clock, so changing the wall clock changes nothing.
 * - **After a reboot** (the elapsed clock went back, which only a reboot does): the wall-clock deadline, **and at
 *   least** what was left at the last anchor, counted from boot (the "reboot rule"). Setting the clock forward cannot
 *   shorten it; setting it back cannot make it longer than what was left (no lockout for days).
 * - **The boot count changed but the elapsed clock did not go back**: a reboot after a long uptime, or `BOOT_COUNT`
 *   written by hand (adb can, without a reboot). Whichever is later, the elapsed deadline or the reboot rule: a
 *   changed count can never end a lockout early (WP-C02 review M1). In the same boot the wall clock still changes
 *   nothing, as only a changed count brings the reboot rule in.
 * - **Unknown boot count** (the device does not report `BOOT_COUNT`, or a negative one): the elapsed clock decides.
 *   When it went back, that was a reboot. When it did not, the elapsed deadline applies, which is never earlier than
 *   the boot rule would allow: the device has been up at least as long as since the anchor.
 *
 * The answer is in `0..anchor.duration`.
 */
internal object LockoutTime {

    fun remaining(anchor: LockoutAnchor, clock: ParentalClock): Long {
        val now = clock.elapsedRealtime()
        val bootNow = validBootCount(clock.bootCount())
        val anchoredBoot = validBootCount(anchor.bootCount)
        val left = when {
            now < anchor.anchoredAt -> afterReboot(anchor, clock, now)
            anchoredBoot != null && bootNow != null && anchoredBoot != bootNow ->
                maxOf(saturatingSubtract(anchor.elapsedDeadline, now), afterReboot(anchor, clock, now))
            else -> saturatingSubtract(anchor.elapsedDeadline, now)
        }
        return left.coerceIn(0, anchor.duration.coerceAtLeast(0))
    }

    /** The reboot rule: the wall-clock deadline, and at least what was left at the anchor, counted from boot. */
    private fun afterReboot(anchor: LockoutAnchor, clock: ParentalClock, now: Long): Long {
        val fromBoot = saturatingSubtract(anchor.duration, now.coerceAtLeast(0))
        val byWall = saturatingSubtract(anchor.wallDeadline, clock.wallTime()).coerceAtMost(anchor.duration)
        return maxOf(fromBoot, byWall)
    }
}

internal fun saturatingAdd(a: Long, b: Long): Long {
    val r = a + b
    return if (((a xor r) and (b xor r)) < 0) (if (a < 0) Long.MIN_VALUE else Long.MAX_VALUE) else r
}

internal fun saturatingSubtract(a: Long, b: Long): Long {
    val r = a - b
    return if (((a xor b) and (a xor r)) < 0) (if (a < 0) Long.MIN_VALUE else Long.MAX_VALUE) else r
}
