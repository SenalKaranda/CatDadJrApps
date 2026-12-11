package studio.catdad.jr.core.diagnostics.capture

import com.example.secretapp.ForeignException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.diagnostics.CrashedThrowable.Relation
import studio.catdad.jr.core.diagnostics.DiagnosticsEntry
import studio.catdad.jr.core.diagnostics.log.LogFormat

/**
 * The crash record (00 §9.3: exception class names and stack frames only): what is kept, what is hidden, the caps, and
 * that every record the recorder writes is one the log's reader accepts unchanged.
 */
class CrashRecorderTest {

    private class Recorded(val text: String, val crash: DiagnosticsEntry.Crash)

    private fun record(error: Throwable, capacity: Int = CrashFormat.RECORD_CAPACITY): Recorded {
        val recorder = CrashRecorder(capacity)
        val length = recorder.encode(error, WALL, ID)
        assertTrue("within the buffer", length in 1..capacity)
        val text = String(recorder.bytes(), 0, length, Charsets.UTF_8)
        assertTrue("one line", text.endsWith("\n") && text.indexOf('\n') == text.length - 1)
        val line = LogFormat.decode(text.dropLast(1)) ?: throw AssertionError("not a log line: $text")
        val checked = LogFormat.validate(line)
        assertTrue("the reader accepts it: $text", checked is LogFormat.Checked.Valid)
        // The reader writes back exactly what the recorder wrote: the two agree on the format.
        assertEquals(text.dropLast(1), LogFormat.encode(line))
        return Recorded(text, (checked as LogFormat.Checked.Valid).entry as DiagnosticsEntry.Crash)
    }

    private fun assertNothingPlanted(text: String) {
        val lower = text.lowercase()
        for (planted in PLANTED) assertFalse("\"$planted\" in $text", planted in lower)
    }

    @Test
    fun keepsClassNamesAndFramesAndDropsTheMessage() {
        val error = IllegalStateException(PLANTED_TEXT)
        error.stackTrace = arrayOf(
            StackTraceElement("studio.catdad.jr.sketchpad.Canvas", "draw", "Canvas.kt", 42),
            StackTraceElement("android.view.View", "draw", "View.java", 100),
            StackTraceElement("com.example.secretapp.Spy", "run", "Spy.kt", 1),
            StackTraceElement("studio.catdad.jr.sketchpad.Canvas", "save Emma's diary", "/sdcard/Emma's secret diary.txt", 7),
            StackTraceElement("studio.catdad.jr.sketchpad.Canvas", "access\$lambda-0", null, 12),
            StackTraceElement("studio.catdad.jr.sketchpad.Canvas", "init", null, -1),
            StackTraceElement("studio.catdad.jr.sketchpad.Native", "nativeDraw", null, -2),
            StackTraceElement("a", "b", "SourceFile", 3),
            StackTraceElement("kotlinx.coroutines.DispatchedTask", "run", "DispatchedTask.kt", 1),
            StackTraceElement("studio.catdad.jr.sketchpad.Canvas", "<init>", "Canvas.kt", 5),
        )
        val recorded = record(error)
        assertNothingPlanted(recorded.text)
        val thrown = recorded.crash.throwables.single()
        assertEquals("java.lang.IllegalStateException", thrown.className)
        assertEquals(Relation.Thrown, thrown.relation)
        assertEquals(
            listOf(
                "studio.catdad.jr.sketchpad.Canvas.draw(Canvas.kt:42)",
                "android.view.View",
                "?",
                "studio.catdad.jr.sketchpad.Canvas.?(?:7)",
                "studio.catdad.jr.sketchpad.Canvas.access\$lambda-0(Unknown Source:12)",
                "studio.catdad.jr.sketchpad.Canvas.init(Unknown Source)",
                "studio.catdad.jr.sketchpad.Native.nativeDraw(Native Method)",
                "a.b(SourceFile:3)",
                "kotlinx.coroutines.DispatchedTask",
                "studio.catdad.jr.sketchpad.Canvas.<init>(Canvas.kt:5)",
            ),
            thrown.frames,
        )
        assertEquals(WALL, recorded.crash.timeMillis)
        assertEquals("0123456789abcdef", recorded.crash.id)
        assertFalse(recorded.crash.truncated)
    }

    @Test
    fun neverAsksTheExceptionForItsTextOrFields() {
        val error = TalkativeException()
        error.addSuppressed(ForeignException("$PLANTED_TEXT $PLANTED_PACKAGE"))
        val recorded = record(error)
        assertNothingPlanted(recorded.text)
        assertEquals(0, error.textAsked)
        // A class outside every known namespace (named like another app's package) is hidden.
        assertEquals(listOf("studio.catdad.jr.core.diagnostics.capture.CrashRecorderTest\$TalkativeException", "?"), recorded.crash.throwables.map { it.className })
    }

    @Test
    fun recordsTheChainInPrintStackTraceOrder() {
        val cause = IllegalArgumentException("cause $PLANTED_TEXT")
        cause.addSuppressed(UnsupportedOperationException("cause's suppressed"))
        val first = java.io.IOException("first suppressed", ArithmeticException("its cause"))
        first.addSuppressed(SecurityException("nested"))
        val top = RuntimeException(PLANTED_PATH, cause)
        top.addSuppressed(first)
        top.addSuppressed(IndexOutOfBoundsException("second suppressed"))

        val crash = record(top).crash
        assertEquals(
            listOf(
                Triple("java.lang.RuntimeException", Relation.Thrown, 0),
                Triple("java.io.IOException", Relation.Suppressed, 1),
                Triple("java.lang.SecurityException", Relation.Suppressed, 2),
                Triple("java.lang.ArithmeticException", Relation.Cause, 1),
                Triple("java.lang.IndexOutOfBoundsException", Relation.Suppressed, 1),
                Triple("java.lang.IllegalArgumentException", Relation.Cause, 0),
                Triple("java.lang.UnsupportedOperationException", Relation.Suppressed, 1),
            ),
            crash.throwables.map { Triple(it.className, it.relation, it.depth) },
        )
        assertFalse(crash.truncated)
        // A cause made in the same call stack shares its bottom frames with the enclosing exception (`... n more`).
        val enclosing = crash.throwables[0]
        val nested = crash.throwables[5]
        assertTrue("frames in common are counted", nested.framesInCommon > 0)
        assertEquals(enclosing.frames.size + enclosing.framesNotRecorded, top.stackTrace.size)
        assertEquals(nested.frames.size + nested.framesNotRecorded + nested.framesInCommon, cause.stackTrace.size)
    }

    @Test
    fun capsFramesExceptionsSuppressedAndDepth() {
        val manyFrames = RuntimeException("x").apply {
            stackTrace = Array(CrashFormat.MAX_FRAMES + 25) { StackTraceElement("studio.catdad.jr.A", "m$it", "A.kt", it) }
        }
        val frames = record(manyFrames).crash.throwables.single()
        assertEquals(CrashFormat.MAX_FRAMES, frames.frames.size)
        assertEquals(25, frames.framesNotRecorded)

        var deep: Throwable = RuntimeException("root")
        repeat(CrashFormat.MAX_THROWABLES + 4) { deep = RuntimeException("level $it", deep) }
        val chain = record(deep).crash
        assertEquals(CrashFormat.MAX_THROWABLES, chain.throwables.size)
        assertTrue(chain.truncated)

        val wide = RuntimeException("wide")
        repeat(CrashFormat.MAX_SUPPRESSED + 3) { wide.addSuppressed(IllegalStateException("s$it")) }
        val suppressed = record(wide).crash
        assertEquals(1 + CrashFormat.MAX_SUPPRESSED, suppressed.throwables.size)
        assertTrue(suppressed.truncated)

        var nested: Throwable = RuntimeException("bottom")
        repeat(CrashFormat.MAX_DEPTH + 2) { nested = RuntimeException("n$it").apply { addSuppressed(nested) } }
        val deepSuppressed = record(nested).crash
        assertTrue(deepSuppressed.throwables.all { it.depth <= CrashFormat.MAX_DEPTH })
        assertTrue(deepSuppressed.truncated)
    }

    @Test
    fun aCycleInTheChainEndsTheWalk() {
        val a = RuntimeException("a")
        val b = IllegalStateException("b", a)
        a.initCause(b)
        val crash = record(a).crash
        assertEquals(listOf("java.lang.RuntimeException", "java.lang.IllegalStateException"), crash.throwables.map { it.className })
        assertTrue(crash.truncated)
    }

    @Test
    fun anExceptionWhoseMethodsThrowIsStillRecorded() {
        val crash = record(BrokenException()).crash
        val only = crash.throwables.single()
        assertEquals(emptyList<String>(), only.frames)
    }

    @Test
    fun aFullBufferCutsTheRecordAtAFrameAndFlagsIt() {
        var error: Throwable = RuntimeException("root")
        repeat(CrashFormat.MAX_THROWABLES) { level ->
            error = RuntimeException("level", error).apply {
                stackTrace = Array(CrashFormat.MAX_FRAMES) { StackTraceElement("studio.catdad.jr.LongName$level", "method$it", "LongName.kt", it) }
            }
        }
        val small = record(error, capacity = 2048)
        assertTrue(small.text.length <= 2048)
        assertTrue(small.crash.truncated)
        val last = small.crash.throwables.last()
        assertTrue("the cut frames are counted", last.framesNotRecorded > 0)

        // The real buffer holds the largest record the caps allow (every frame of every exception at the longest names).
        val longest = "studio.catdad.jr." + "A".repeat(CrashFormat.MAX_CLASS_NAME - "studio.catdad.jr.".length)
        var worst: Throwable = RuntimeException("x")
        repeat(CrashFormat.MAX_THROWABLES) {
            worst = RuntimeException("y", worst).apply {
                stackTrace = Array(CrashFormat.MAX_FRAMES) { StackTraceElement(longest, "m".repeat(CrashFormat.MAX_METHOD_NAME), "F".repeat(CrashFormat.MAX_FILE_NAME), Int.MAX_VALUE) }
            }
        }
        val full = record(worst)
        assertTrue(full.text.length <= CrashFormat.RECORD_CAPACITY)
        assertTrue(full.crash.truncated)
    }

    @Test
    fun theRecorderKeepsNoExceptionAfterwards() {
        val recorder = CrashRecorder()
        val weak = recordOnce(recorder)
        repeat(10) {
            System.gc()
            if (weak.get() == null) return
            Thread.sleep(20)
        }
        assertEquals("the recorder still holds the exception", null, weak.get())
    }

    /**
     * Records an exception in a frame of its own, so that only the recorder could still hold it afterwards (an
     * interpreted frame keeps every local reference alive until the method returns, inlined lambdas' included).
     */
    private fun recordOnce(recorder: CrashRecorder): java.lang.ref.WeakReference<Throwable> {
        val error = RuntimeException("gone", IllegalStateException("cause"))
        error.addSuppressed(IllegalArgumentException("suppressed"))
        recorder.encode(error, WALL, ID)
        return java.lang.ref.WeakReference(error)
    }

    /** An exception that holds planted content everywhere a recorder might look, and counts who asks for its text. */
    private class TalkativeException : IllegalStateException(PLANTED_TEXT) {
        @Suppress("unused")
        val note: String = "$PLANTED_TEXT $PLANTED_PATH"
        var textAsked = 0

        override val message: String
            get() {
                textAsked++
                return PLANTED_TEXT
            }

        override fun getLocalizedMessage(): String {
            textAsked++
            return PLANTED_PACKAGE
        }

        override fun toString(): String {
            textAsked++
            return PLANTED_PATH
        }
    }

    /** An exception whose stack trace and cause cannot be read. */
    private class BrokenException : RuntimeException(PLANTED_TEXT) {
        override fun getStackTrace(): Array<StackTraceElement> = throw IllegalStateException(PLANTED_TEXT)

        override val cause: Throwable
            get() = throw IllegalStateException(PLANTED_TEXT)
    }

    private companion object {
        const val WALL = 1_800_000_000_123L
        const val ID = 0x0123456789abcdefL
        const val PLANTED_TEXT = "Emma's secret diary"
        const val PLANTED_PACKAGE = "com.example.secretapp"
        const val PLANTED_PATH = "/data/user/0/com.example.secretapp/files/notes/Emma's secret diary.txt"
        val PLANTED = listOf("emma", "secret", "diary", "com.example", "/data/user", ".txt")
    }
}
