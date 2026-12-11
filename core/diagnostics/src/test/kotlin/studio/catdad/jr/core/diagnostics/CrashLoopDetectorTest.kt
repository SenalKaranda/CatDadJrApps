package studio.catdad.jr.core.diagnostics

import android.app.ApplicationExitInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import studio.catdad.jr.core.diagnostics.capture.ExitRecord
import studio.catdad.jr.core.diagnostics.testing.TestClock
import java.io.File

/**
 * The crash-loop detector: "N crashes within T since the last clean start" (WP-C06 scope 3), with an injected clock,
 * across simulated process restarts (a new detector over the same file is the next process) and reboots.
 */
class CrashLoopDetectorTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val clock = TestClock()
    private val file by lazy { File(folder.root, "crashloop/state") }

    /** A new process: a new detector over the same file and clock. */
    private fun process() = CrashLoopDetector(file, clock, Dispatchers.Unconfined)

    private fun CrashLoopDetector.count(withinMillis: Long) = runBlocking { crashCount(withinMillis) }

    private fun CrashLoopDetector.looping(policy: CrashLoopPolicy) = runBlocking { isLooping(policy) }

    @Test
    fun crashesCountAcrossProcessRestarts() {
        assertEquals(0, process().count(120_000))
        assertTrue(process().recordCrashBlocking(CrashKind.Uncaught))
        clock.advance(10_000)
        assertTrue(process().recordCrashBlocking(CrashKind.Uncaught))
        clock.advance(10_000)

        val next = process()
        assertEquals(2, next.count(120_000))
        val status = runBlocking { next.status() }
        assertEquals("youngest first", listOf(10_000L, 20_000L), status.crashes.map { it.ageMillis })
        assertEquals(listOf(CrashKind.Uncaught, CrashKind.Uncaught), status.crashes.map { it.kind })
        assertEquals(clock.wall - 10_000, status.crashes.first().wallTimeMillis)
        assertEquals("a crash 20 s old is outside 15 s", 1, next.count(15_000))
    }

    @Test
    fun theLauncherPolicyIsThreeCrashesWithinTwoMinutes() {
        val policy = CrashLoopPolicy.Launcher
        assertEquals(CrashLoopPolicy(crashes = 3, withinMillis = 120_000, cleanAfterMillis = 30_000), policy)
        process().recordCrashBlocking(CrashKind.Uncaught)
        clock.advance(50_000)
        process().recordCrashBlocking(CrashKind.Uncaught)
        clock.advance(50_000)
        assertFalse("two crashes are not a loop", process().looping(policy))
        process().recordCrashBlocking(CrashKind.Uncaught)
        assertTrue("three within 120 s are", process().looping(policy))
        clock.advance(20_001)
        assertFalse("the first is now older than 120 s", process().looping(policy))
    }

    @Test
    fun theSketchPadPolicyIsTwoCrashesWithinOneMinute() {
        val policy = CrashLoopPolicy.SketchPad
        assertEquals(2, policy.crashes)
        assertEquals(60_000L, policy.withinMillis)
        process().recordCrashBlocking(CrashKind.Uncaught)
        clock.advance(59_000)
        assertFalse(process().looping(policy))
        process().recordCrashBlocking(CrashKind.Uncaught)
        assertTrue(process().looping(policy))
        clock.advance(1_001)
        assertFalse(process().looping(policy))
    }

    @Test
    fun aCleanStartForgetsEveryCrashSoFar() {
        repeat(3) {
            process().recordCrashBlocking(CrashKind.Uncaught)
            clock.advance(1_000)
        }
        assertTrue(process().looping(CrashLoopPolicy.Launcher))
        assertTrue(runBlocking { process().markCleanStart() })
        assertEquals(0, process().count(Long.MAX_VALUE))
        assertFalse(process().looping(CrashLoopPolicy.Launcher))
        clock.advance(1_000)
        process().recordCrashBlocking(CrashKind.Uncaught)
        assertEquals("crashes after the clean start count", 1, process().count(Long.MAX_VALUE))
    }

    @Test
    fun agesUseTheElapsedClockWithinABootAndTheWallClockAcrossReboots() {
        process().recordCrashBlocking(CrashKind.Uncaught)
        // The wall clock is set back an hour; elapsed time goes on: the crash is 5 s old, not "in the future".
        clock.wall -= 3_600_000
        clock.elapsed += 5_000
        assertEquals(listOf(5_000L), runBlocking { process().status() }.crashes.map { it.ageMillis })

        // A reboot: elapsed time restarts, so the wall clock measures (and its jump back counts as age 0: still recent).
        clock.reboot(after = 30_000)
        assertEquals(listOf(0L), runBlocking { process().status() }.crashes.map { it.ageMillis })
        clock.wall += 3_600_000 + 60_000
        val age = runBlocking { process().status() }.crashes.single().ageMillis
        assertEquals("wall time since the crash: 30 s to the reboot, then 60 s", 90_000L, age)
    }

    @Test
    fun withoutABootCountAnElapsedClockThatWentBackMeansAReboot() {
        clock.boot = DiagnosticsClock.UNKNOWN_BOOT
        process().recordCrashBlocking(CrashKind.Uncaught)
        clock.advance(4_000)
        assertEquals(listOf(4_000L), runBlocking { process().status() }.crashes.map { it.ageMillis })
        clock.elapsed = 1_000 // rebooted: elapsed is below the crash's
        clock.wall += 10_000
        assertEquals(listOf(14_000L), runBlocking { process().status() }.crashes.map { it.ageMillis })
    }

    @Test
    fun nativeCrashesAndAnrsOfEarlierRunsCountOnceAndOnlyAfterTheCleanStart() {
        val detector = process()
        runBlocking { detector.markCleanStart() }
        val before = ExitRecord(ApplicationExitInfo.REASON_CRASH_NATIVE, 11, 100, clock.wall - 1)
        val native = ExitRecord(ApplicationExitInfo.REASON_CRASH_NATIVE, 11, 100, clock.wall + 1_000)
        val anr = ExitRecord(ApplicationExitInfo.REASON_ANR, 0, 100, clock.wall + 2_000)
        val lowMemory = ExitRecord(ApplicationExitInfo.REASON_LOW_MEMORY, 0, 400, clock.wall + 3_000)
        val javaCrash = ExitRecord(ApplicationExitInfo.REASON_CRASH, 0, 100, clock.wall + 3_500)
        clock.advance(10_000)
        assertTrue(process().recordExitsBlocking(listOf(lowMemory, anr, native, before, javaCrash)))
        assertTrue(process().recordExitsBlocking(listOf(native, anr)))
        val crashes = runBlocking { process().status() }.crashes
        assertEquals(listOf(CrashKind.NotResponding, CrashKind.Native), crashes.map { it.kind })
        assertEquals(listOf(8_000L, 9_000L), crashes.map { it.ageMillis })
    }

    @Test
    fun atMostSixteenCrashesAreKeptTheNewest() {
        repeat(CrashLoopDetector.MAX_TRACKED + 5) {
            process().recordCrashBlocking(CrashKind.Uncaught)
            clock.advance(1_000)
            assertTrue(file.length() <= CrashLoopDetector.MAX_FILE_SIZE)
        }
        val crashes = runBlocking { process().status() }.crashes
        assertEquals(CrashLoopDetector.MAX_TRACKED, crashes.size)
        assertEquals(1_000L, crashes.first().ageMillis)
    }

    @Test
    fun aDamagedStateReadsAsNoCrashAndIsReplacedByTheNextWrite() {
        process().recordCrashBlocking(CrashKind.Uncaught)
        val good = file.readBytes()
        val damaged = listOf(
            ByteArray(0),
            good.copyOf(good.size - 1),
            good.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }, // CRC
            good.copyOf().also { it[4] = 9 }, // version
            good.copyOf().also { it[0] = 'X'.code.toByte() }, // magic
            ByteArray(CrashLoopDetector.MAX_FILE_SIZE + 1),
            "Emma's secret diary".toByteArray(),
        )
        for (bytes in damaged) {
            file.writeBytes(bytes)
            assertEquals(0, process().count(Long.MAX_VALUE))
            assertFalse(process().looping(CrashLoopPolicy.SketchPad))
        }
        assertTrue(process().recordCrashBlocking(CrashKind.Uncaught))
        assertEquals(1, process().count(Long.MAX_VALUE))
    }

    @Test
    fun aStateThatCannotBeWrittenIsReportedNotThrown() {
        folder.newFile("blocked")
        val blocked = CrashLoopDetector(File(folder.root, "blocked/state"), clock, Dispatchers.Unconfined)
        assertFalse(blocked.recordCrashBlocking(CrashKind.Uncaught))
        assertFalse(runBlocking { blocked.markCleanStart() })
        assertEquals(0, runBlocking { blocked.crashCount(Long.MAX_VALUE) })
    }

    @Test
    fun theStateRoundTripsAndRejectsCountsBeyondTheCap() {
        val marks = List(3) { CrashLoopDetector.Mark(wall = 1_000L * it, elapsed = it - 1L, boot = it, kind = CrashKind.entries[it]) }
        val state = CrashLoopDetector.State(cleanStartWall = 42, marks = marks)
        assertEquals(state, CrashLoopDetector.decode(CrashLoopDetector.encode(state)))
        val tooMany = CrashLoopDetector.State(0, List(CrashLoopDetector.MAX_TRACKED + 1) { marks[0] })
        assertEquals(null, CrashLoopDetector.decode(CrashLoopDetector.encode(tooMany)))
    }

    @Test
    fun aPolicyNeedsSensibleNumbers() {
        for (bad in listOf({ CrashLoopPolicy(0, 1, 0) }, { CrashLoopPolicy(1, 0, 0) }, { CrashLoopPolicy(1, 1, -1) })) {
            assertTrue(runCatching(bad).exceptionOrNull() is IllegalArgumentException)
        }
    }
}
