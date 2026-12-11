package studio.catdad.jr.core.parental.lockout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.parental.testing.FakeClock

/**
 * The lockout (00-shared-platform §6.4): the schedule, and time that survives clock changes and reboots ("a kid
 * changing the clock or rebooting must not skip the lockout").
 */
class LockoutTest {

    @Test
    fun scheduleIsFiveFreeThenThirtySecondsOneFiveFifteenThenSixtyMinutes() {
        val expected = listOf(0L, 0L, 0L, 0L, 30_000L, 60_000L, 300_000L, 900_000L, 3_600_000L, 3_600_000L, 3_600_000L)
        assertEquals(expected, (1..11).map { LockoutSchedule.lockoutMillisAfter(it) })
        assertEquals(0L, LockoutSchedule.lockoutMillisAfter(0))
        assertEquals(3_600_000L, LockoutSchedule.lockoutMillisAfter(1_000_000))
        assertEquals(listOf(5, 4, 3, 2, 1, 0, 0), (0..6).map { LockoutSchedule.freeAttemptsLeft(it) })
    }

    @Test
    fun runsDownOnTheElapsedClock() {
        val clock = FakeClock()
        val anchor = LockoutAnchor.start(clock, 60_000)
        assertEquals(60_000, LockoutTime.remaining(anchor, clock))
        clock.advance(20_000)
        assertEquals(40_000, LockoutTime.remaining(anchor, clock))
        clock.advance(40_000)
        assertEquals(0, LockoutTime.remaining(anchor, clock))
        clock.advance(1_000_000)
        assertEquals(0, LockoutTime.remaining(anchor, clock))
    }

    @Test
    fun changingTheWallClockChangesNothingInTheSameBoot() {
        val clock = FakeClock()
        val anchor = LockoutAnchor.start(clock, 300_000)
        clock.wall += 24 * 3_600_000L // a day ahead
        assertEquals(300_000, LockoutTime.remaining(anchor, clock))
        clock.wall -= 48 * 3_600_000L // a day back
        clock.elapsed += 100_000
        assertEquals(200_000, LockoutTime.remaining(anchor, clock))
    }

    @Test
    fun aRebootRightAwayCostsTheWholeRemainder() {
        val clock = FakeClock()
        val anchor = LockoutAnchor.start(clock, 900_000)
        clock.advance(5_000)
        clock.reboot(upMillis = 30_000) // the reboot itself took a moment
        // At least what was left at the anchor, counted from boot: 900 s - 30 s up. The wall clock says 865 s.
        assertEquals(870_000, LockoutTime.remaining(anchor, clock))
    }

    @Test
    fun aRebootWithTheClockSetForwardDoesNotSkipIt() {
        val clock = FakeClock()
        val anchor = LockoutAnchor.start(clock, 900_000)
        clock.reboot(upMillis = 20_000)
        clock.wall += 7 * 24 * 3_600_000L // a week ahead
        assertEquals(880_000, LockoutTime.remaining(anchor, clock))
    }

    @Test
    fun aRebootWithTheClockSetBackDoesNotLengthenItBeyondWhatWasLeft() {
        val clock = FakeClock()
        val anchor = LockoutAnchor.start(clock, 60_000)
        clock.reboot(upMillis = 20_000)
        clock.wall -= 30 * 24 * 3_600_000L // a month back
        assertEquals(60_000, LockoutTime.remaining(anchor, clock))
    }

    @Test
    fun aLongRebootCountsTime() {
        val clock = FakeClock()
        val anchor = LockoutAnchor.start(clock, 60_000)
        clock.advance(10_000)
        clock.wall += 120_000 // the phone was off for two minutes
        clock.reboot(upMillis = 30_000)
        assertEquals(30_000, LockoutTime.remaining(anchor, clock))
    }

    @Test
    fun withoutABootCountTheElapsedClockGoingBackMeansAReboot() {
        val clock = FakeClock(boot = null)
        val anchor = LockoutAnchor.start(clock, 300_000)
        clock.advance(100_000)
        assertEquals(200_000, LockoutTime.remaining(anchor, clock))
        clock.elapsed = 10_000 // rebooted: the elapsed clock started again
        clock.wall += 7 * 24 * 3_600_000L
        assertEquals(290_000, LockoutTime.remaining(anchor, clock))
    }

    @Test
    fun aBootCountThatAppearsOrVanishesKeepsTheElapsedRule() {
        val clock = FakeClock(boot = null)
        val anchor = LockoutAnchor.start(clock, 300_000)
        clock.boot = 9
        clock.advance(50_000)
        assertEquals(250_000, LockoutTime.remaining(anchor, clock))
    }

    /** WP-C02 review M1: `BOOT_COUNT` written by hand (adb, no reboot), then the wall clock set ahead. */
    @Test
    fun aBootCountChangedWithoutARebootDoesNotSkipIt() {
        val clock = FakeClock()
        val anchor = LockoutAnchor.start(clock, 900_000)
        clock.elapsed += 100_000
        clock.boot = 999
        clock.wall += 2 * 3_600_000L
        assertEquals(800_000, LockoutTime.remaining(anchor, clock))
        clock.boot = 1 // and back down
        assertEquals(800_000, LockoutTime.remaining(anchor, clock))
        clock.advance(800_000)
        assertEquals(0, LockoutTime.remaining(anchor, clock))
    }

    /**
     * A changed count after a real reboot with a long uptime (the elapsed clock is past the anchor again): the later
     * of the elapsed deadline (910 s, now 600 s: 310 s) and the reboot rule (900 s - 600 s up: 300 s). It errs long.
     */
    @Test
    fun aBootCountChangedAfterALongUptimeTakesTheLaterDeadline() {
        val clock = FakeClock(elapsed = 10_000)
        val anchor = LockoutAnchor.start(clock, 900_000)
        clock.reboot(upMillis = 600_000)
        assertEquals(310_000, LockoutTime.remaining(anchor, clock))
    }

    /** WP-C02 review H1: a negative `BOOT_COUNT` (adb can write one) is no boot count, so it never reaches the file. */
    @Test
    fun aNegativeBootCountIsNoBootCount() {
        val clock = FakeClock(boot = -1)
        val anchor = LockoutAnchor.start(clock, 300_000)
        assertNull(anchor.bootCount)
        assertNull(LockoutAnchor.anchor(clock, 1_000).bootCount)
        clock.boot = -7
        clock.advance(100_000)
        assertEquals(200_000, LockoutTime.remaining(anchor, clock))
        clock.boot = 5
        assertEquals(200_000, LockoutTime.remaining(anchor.copy(bootCount = -3), clock)) // an old negative anchor too
    }

    @Test
    fun reAnchoringKeepsTheRemainderAndShrinksTheRebootCost() {
        val clock = FakeClock()
        val first = LockoutAnchor.start(clock, 3_600_000)
        clock.advance(3_000_000)
        val left = LockoutTime.remaining(first, clock)
        assertEquals(600_000, left)
        val second = LockoutAnchor.anchor(clock, left)
        assertEquals(600_000, second.duration)
        clock.reboot(upMillis = 20_000)
        assertEquals(580_000, LockoutTime.remaining(second, clock))
        // Without the re-anchor a reboot would have cost the whole hour again (from boot).
        assertEquals(3_580_000, LockoutTime.remaining(first, clock))
    }

    @Test
    fun clockExtremesSaturate() {
        val clock = FakeClock(elapsed = Long.MAX_VALUE - 10, wall = Long.MAX_VALUE - 10)
        val anchor = LockoutAnchor.start(clock, 60_000)
        assertEquals(Long.MAX_VALUE, anchor.elapsedDeadline)
        assertTrue(LockoutTime.remaining(anchor, clock) in 0..60_000)
        assertEquals(Long.MAX_VALUE, saturatingAdd(Long.MAX_VALUE, 1))
        assertEquals(Long.MIN_VALUE, saturatingSubtract(Long.MIN_VALUE, 1))
        assertEquals("LockoutAnchor(boot=42, duration=60000)", LockoutAnchor.start(FakeClock(), 60_000).toString())
    }
}
