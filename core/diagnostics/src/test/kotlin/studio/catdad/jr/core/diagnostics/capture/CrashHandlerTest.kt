package studio.catdad.jr.core.diagnostics.capture

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.diagnostics.CrashKind
import studio.catdad.jr.core.diagnostics.DiagnosticsEntry
import studio.catdad.jr.core.diagnostics.testing.RecordingHandler
import studio.catdad.jr.core.diagnostics.testing.TestApp
import java.io.File

/**
 * The uncaught-exception handler (WP-C06 scope 1): it records synchronously, then always passes the exception on to
 * the handler it replaced (the platform's, which ends the process), also when recording fails in any way.
 */
@RunWith(RobolectricTestRunner::class)
class CrashHandlerTest {

    private var original: Thread.UncaughtExceptionHandler? = null
    private val platform = RecordingHandler()
    private val fallback = RecordingHandler()

    @Before
    fun setUp() {
        original = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(platform)
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(original)
    }

    private fun crashOnAThread(name: String = "worker", error: () -> Throwable) {
        val thread = Thread({ throw error() }, name)
        thread.start()
        thread.join(10_000)
        assertFalse(thread.isAlive)
    }

    @Test
    fun recordsThenPassesTheExceptionOnToThePreviousHandler() {
        val app = TestApp()
        val handler = app.diagnostics.installHandler(fallback)
        assertSame(handler, Thread.getDefaultUncaughtExceptionHandler())
        assertSame(platform, handler.previous)

        val error = IllegalStateException("boom")
        crashOnAThread { error }

        assertEquals(1, platform.seen.size)
        assertEquals("worker", platform.seen.single().first.name)
        assertSame(error, platform.seen.single().second)
        assertTrue("no fallback while there is a previous handler", fallback.seen.isEmpty())
        assertEquals(1, app.diagnostics.pending.records().size)
        assertEquals(1, runBlocking { app.crashLoop.crashCount(Long.MAX_VALUE) })
    }

    @Test
    fun theNextStartMovesTheRecordIntoTheLog() {
        val app = TestApp()
        app.diagnostics.installHandler(fallback)
        crashOnAThread { IllegalArgumentException("x", IllegalStateException("y")) }

        val next = app.restart()
        assertTrue(runBlocking { next.diagnostics.collect() })
        val crash = runBlocking { next.diagnostics.entries() }.single() as DiagnosticsEntry.Crash
        assertEquals(listOf("java.lang.IllegalArgumentException", "java.lang.IllegalStateException"), crash.throwables.map { it.className })
        assertEquals(app.clock.wall, crash.timeMillis)
        assertTrue("the record is gone once it is in the log", next.diagnostics.pending.records().isEmpty())
        val status = runBlocking { next.crashLoop.status() }
        assertEquals(listOf(CrashKind.Uncaught), status.crashes.map { it.kind })

        // Collecting again (or in a later process) does not add it twice.
        assertTrue(runBlocking { next.restart().diagnostics.collect() })
        assertEquals(1, runBlocking { next.restart().diagnostics.entries() }.size)
    }

    @Test
    fun aRecordThatCannotBeWrittenStillPassesTheExceptionOn() {
        val app = TestApp()
        // The pending folder and the crash-loop folder are files: neither write can succeed.
        app.directory.mkdirs()
        File(app.directory, PendingCrashes.DIRECTORY_NAME).writeText("not a folder")
        app.crashLoopFile.parentFile!!.parentFile!!.mkdirs()
        app.crashLoopFile.parentFile!!.writeText("not a folder")
        app.diagnostics.installHandler(fallback)

        val error = RuntimeException("disk full")
        crashOnAThread { error }
        assertSame(error, platform.seen.single().second)
    }

    @Test
    fun anErrorWhileRecordingStillPassesTheExceptionOn() {
        val app = TestApp()
        app.clock.failWith = OutOfMemoryError("while recording")
        app.diagnostics.installHandler(fallback)

        val error = RuntimeException("original")
        crashOnAThread { error }
        assertSame("the original exception, not the recorder's", error, platform.seen.single().second)
    }

    @Test
    fun withoutAPreviousHandlerTheFallbackEndsTheProcess() {
        Thread.setDefaultUncaughtExceptionHandler(null)
        val app = TestApp()
        val handler = app.diagnostics.installHandler(fallback)
        assertEquals(null, handler.previous)
        val error = RuntimeException("no platform handler")
        handler.uncaughtException(Thread.currentThread(), error)
        assertSame(error, fallback.seen.single().second)
    }

    @Test
    fun installingAgainReplacesTheHandlerInsteadOfStackingIt() {
        val first = TestApp().diagnostics.installHandler(fallback)
        val second = TestApp().diagnostics.installHandler(fallback)
        assertSame(second, Thread.getDefaultUncaughtExceptionHandler())
        assertSame("the second chains to the platform's, not to the first", platform, second.previous)
        assertSame(platform, first.previous)

        crashOnAThread { RuntimeException("once") }
        assertEquals("passed on once", 1, platform.seen.size)
    }

    @Test
    fun aCrashIsRecordedOnceWhenALibraryWrappedOurHandlerAndInstallRanAgain() {
        val app = TestApp()
        val ours = app.diagnostics.installHandler(fallback)
        // A library wraps the default handler (ours) and passes every crash on to it.
        val library = Thread.UncaughtExceptionHandler { thread, error -> ours.uncaughtException(thread, error) }
        Thread.setDefaultUncaughtExceptionHandler(library)
        // install runs again: it cannot take ours out of the library's chain, so the new one goes in front of it.
        val again = app.restart().diagnostics.installHandler(fallback)
        assertSame(library, again.previous)

        crashOnAThread { IllegalStateException("once") }

        assertEquals("passed on once, to the platform", 1, platform.seen.size)
        assertEquals("recorded once", 1, app.diagnostics.pending.records().size)
        assertEquals("counted once", 1, runBlocking { app.crashLoop.crashCount(Long.MAX_VALUE) })
        assertTrue(fallback.seen.isEmpty())
    }

    @Test
    fun atMostFourRecordsWaitAndCutOffWritesAreCleanedUp() {
        val app = TestApp()
        val handler = app.diagnostics.installHandler(fallback)
        val pending = File(app.directory, PendingCrashes.DIRECTORY_NAME)
        pending.mkdirs()
        val leftover = File(pending, ".crash-00000000000000aa.json.tmp").apply { writeText("cut off") }

        repeat(PendingCrashes.MAX_PENDING + 3) { handler.uncaughtException(Thread.currentThread(), RuntimeException("crash $it")) }

        assertEquals(PendingCrashes.MAX_PENDING, app.diagnostics.pending.records().size)
        assertFalse("a cut-off write's temp file is deleted", leftover.exists())
        assertEquals(PendingCrashes.MAX_PENDING + 3, platform.seen.size)
        // Every crash still counts for the crash-loop detector.
        assertEquals(PendingCrashes.MAX_PENDING + 3, runBlocking { app.crashLoop.crashCount(Long.MAX_VALUE) })
        app.diagnostics.pending.records().forEach { assertTrue(it.length() <= CrashFormat.RECORD_CAPACITY) }
    }

    @Test
    fun recordsHaveGeneratedNamesOnly() {
        val app = TestApp()
        val handler = app.diagnostics.installHandler(fallback, idBase = 0x7fff_ffff_ffff_fffeL)
        repeat(2) { handler.uncaughtException(Thread.currentThread(), RuntimeException()) }
        val names = app.diagnostics.pending.records().map { it.name }
        assertEquals(listOf("crash-7ffffffffffffffe.json", "crash-7fffffffffffffff.json"), names)
        names.forEach { assertTrue(PendingCrashes.isRecordName(it)) }
        assertNotNull(app.diagnostics.pending.records().first().readText().takeIf { it.startsWith("{\"k\":\"c\"") })
    }
}
