package studio.catdad.jr.core.diagnostics.log

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.diagnostics.CrashLoopDetector
import studio.catdad.jr.core.diagnostics.Diagnostics
import studio.catdad.jr.core.diagnostics.capture.CrashFormat
import studio.catdad.jr.core.diagnostics.capture.CrashRecorder
import studio.catdad.jr.core.diagnostics.testing.TestApp
import studio.catdad.jr.core.diagnostics.testing.folderBytes
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.Rejection
import java.io.File

/**
 * The log's storage (WP-C06 scope 2): rotation within 256 KB keeping the newest entries, a small versioned format, and
 * damaged files set aside (never fatal).
 */
@RunWith(RobolectricTestRunner::class)
class DiagnosticsLogTest {

    private val app = TestApp()

    /** The log of a new process over the same folder. */
    private fun log() = DiagnosticsLog(app.directory, AtomicFiles(app.io, app.quarantine))

    private fun exit(time: Long) = LogFormat.exitLine(time, reason = 3, status = 0, importance = 400)

    private fun crash(time: Long): LogLine {
        val recorder = CrashRecorder()
        val error = IllegalStateException("x", RuntimeException("y"))
        val length = recorder.encode(error, time, time)
        return LogFormat.decode(String(recorder.bytes(), 0, length - 1, Charsets.UTF_8))!!
    }

    private fun segmentFiles(): List<File> =
        (0 until DiagnosticsLog.SLOTS).flatMap { listOf(log().segmentFile(it), AtomicFiles.backupOf(log().segmentFile(it))) }

    @Test
    fun theBudgetFitsIn256KbAtEveryMoment() {
        assertTrue(
            "the worst case of the folder (${DiagnosticsLog.MAX_FOLDER_BYTES} bytes) is within ${Diagnostics.MAX_TOTAL_BYTES}",
            DiagnosticsLog.MAX_FOLDER_BYTES <= Diagnostics.MAX_TOTAL_BYTES,
        )
        assertEquals(256_000, Diagnostics.MAX_TOTAL_BYTES)
        assertTrue("a crash record fits in a segment", CrashFormat.RECORD_CAPACITY < DiagnosticsLog.APPEND_LIMIT - 64)
        // The crash-loop state is outside the diagnostics folder and tiny.
        assertTrue(CrashLoopDetector.MAX_FILE_SIZE < 1024)
    }

    @Test
    fun tempFilesOfKilledCopiesAreSweptBeforeTheFirstRead() {
        val segment = log().segmentFile(0)
        // The name AtomicFiles really gives a temp file of the segment, seen from inside a write (in another folder).
        val probeDir = File(app.context.cacheDir, "probe")
        var realTemp = ""
        runBlocking { app.files.write(File(probeDir, segment.name), verify = { true }) { realTemp = probeDir.list()!!.single { it.endsWith(".tmp") } } }
        assertTrue(realTemp, DiagnosticsLog.STALE_TEMP.matches(realTemp) && realTemp.startsWith(".${segment.name}."))
        fun stale(name: String, n: Int) = File(app.directory, ".$name.${n.toString(16).padStart(16, '0')}.tmp")

        // A segment with a .bak, and the segment gone: each read copies the .bak back. Processes killed during that copy,
        // start after start, each left one more temp file (state.json's copy too).
        val log = log()
        runBlocking { assertTrue(log.append(listOf(exit(1))) && log.append(listOf(exit(2)))) }
        assertTrue(AtomicFiles.backupOf(segment).exists())
        assertTrue(segment.delete())
        val left = (1..10).map { stale(segment.name, it) } + (1..3).map { stale("state.json", it) }
        left.forEach { it.writeBytes(ByteArray(DiagnosticsLog.SEGMENT_CAPACITY)) }
        assertTrue("enough to break the cap", folderBytes(app.directory) > Diagnostics.MAX_TOTAL_BYTES)

        // The next process sweeps them before its first read, which then copies the .bak back once.
        val next = app.restart()
        assertTrue(runBlocking { next.diagnostics.collect() })
        assertEquals(emptyList<String>(), left.filter { it.exists() }.map { it.name })
        assertTrue(folderBytes(app.directory) <= DiagnosticsLog.MAX_FOLDER_BYTES)
        assertEquals("the log reads from its .bak", listOf(1L), runBlocking { next.diagnostics.entries() }.map { it.timeMillis })
        assertTrue("copied back", segment.exists())
    }

    @Test
    fun tenThousandEntriesStayWithinTheCapKeepTheNewestAndStayReadable() {
        val log = log()
        val total = 10_000
        var largest = 0L
        for (i in 0 until total) {
            val line = when {
                i % 500 == 0 -> crash(i.toLong())
                i % 3 == 0 -> LogFormat.eventLine(i.toLong(), "test.event-${i % 7}", 1 + i % 5)
                else -> exit(i.toLong())
            }
            assertTrue("append $i", runBlocking { log.append(listOf(line)) })
            if (i % 50 == 0 || i > total - 5) {
                val bytes = folderBytes(app.directory)
                largest = maxOf(largest, bytes)
                assertTrue("after $i entries the folder holds $bytes bytes", bytes <= Diagnostics.MAX_TOTAL_BYTES)
                segmentFiles().forEach { assertTrue("${it.name}: ${it.length()}", it.length() <= DiagnosticsLog.SEGMENT_CAPACITY) }
            }
        }
        // A new process reads the log: the newest entries, in order, with no gap.
        val lines = checkNotNull(runBlocking { log().lines() }) { "the log is readable" }
        val times = lines.map { it.time }
        assertEquals("the newest is kept", (total - 1).toLong(), times.last())
        assertEquals("the kept entries are the newest, without a gap", (times.first()..times.last()).toList(), times)
        assertTrue("at least a segment's worth is kept: ${lines.size}", lines.size >= 300)
        assertTrue("the folder holds at most two segments and their backups: $largest", largest <= 4L * DiagnosticsLog.SEGMENT_CAPACITY)
        assertTrue("nothing was set aside", app.quarantinedFiles().isEmpty())
    }

    @Test
    fun aBatchLargerThanASegmentKeepsItsNewestLines() {
        val log = log()
        val lines = (0 until 3_000).map { exit(it.toLong()) }
        assertTrue(runBlocking { log.append(lines) })
        val kept = runBlocking { log().lines() }!!
        assertEquals(2_999L, kept.last().time)
        assertTrue(log.segmentFile(0).length() <= DiagnosticsLog.SEGMENT_CAPACITY)
    }

    @Test
    fun aDamagedSegmentFallsBackToItsBackup() {
        val log = log()
        runBlocking {
            log.append(listOf(exit(1)))
            log.append(listOf(exit(2)))
        }
        val segment = log.segmentFile(0)
        segment.writeText("{\"v\":1,\"seg\":0}\n{\"k\":\"x\",\"t\":3,\"r\":")
        val lines = runBlocking { log().lines() }!!
        assertEquals("the backup holds the previous good version", listOf(1L), lines.map { it.time })
        assertEquals("the damaged file was set aside", 1, runBlocking { app.quarantine.list() }.size)
    }

    @Test
    fun aSegmentWithBothCopiesDamagedIsQuarantinedAndTheLogGoesOn() {
        val log = log()
        runBlocking {
            log.append(listOf(exit(1)))
            log.append(listOf(exit(2)))
        }
        val segment = log.segmentFile(0)
        segment.writeBytes(byteArrayOf(0xC3.toByte(), 0x28)) // not UTF-8
        AtomicFiles.backupOf(segment).writeText("not json\n")
        val next = log()
        assertEquals(emptyList<LogLine>(), runBlocking { next.lines() })
        val items = runBlocking { app.quarantine.list() }
        assertEquals(1, items.size)
        assertEquals(DiagnosticsLog.ORIGIN, items.single().origin)
        assertEquals(Rejection.FILE_CORRUPT, items.single().reason)
        assertTrue(runBlocking { next.append(listOf(exit(3))) })
        assertEquals(listOf(3L), runBlocking { log().lines() }!!.map { it.time })
    }

    @Test
    fun anEditedLineOutsideTheFormatIsNeverShown() {
        val log = log()
        runBlocking { log.append(listOf(exit(1))) }
        val segment = log.segmentFile(0)
        val edits = listOf(
            // A class name, a frame and an event code that hold planted content.
            """{"k":"c","t":5,"id":"0123456789abcdef","x":[{"c":"Emma's secret diary","r":"t","d":0,"f":[],"o":0,"m":0}],"tr":false}""",
            """{"k":"c","t":5,"id":"0123456789abcdef","x":[{"c":"java.lang.X","r":"t","d":0,"f":["/data/user/0/com.example.secretapp"],"o":0,"m":0}],"tr":false}""",
            """{"k":"e","t":5,"c":"Emma's secret diary","n":1}""",
            """{"k":"x","t":-5,"r":3,"s":0,"i":100}""",
            """{"k":"c","t":5,"id":"0123456789abcdef","x":[],"tr":false}""",
        )
        for (edit in edits) {
            runBlocking { app.quarantine.deleteAll() }
            segment.writeText("{\"v\":1,\"seg\":0}\n$edit\n")
            AtomicFiles.backupOf(segment).delete()
            val lines = runBlocking { log().lines() }!!
            assertEquals(edit, emptyList<LogLine>(), lines)
            assertEquals(edit, 1, runBlocking { app.quarantine.list() }.size)
        }
    }

    @Test
    fun aNameTheRecorderWouldHideIsInvalidOnRead() {
        val log = log()
        runBlocking { log.append(listOf(exit(1))) }
        val segment = log.segmentFile(0)
        fun crash(className: String, vararg frames: String) =
            """{"k":"c","t":5,"id":"0123456789abcdef","x":[{"c":"$className","r":"t","d":0,"f":[${frames.joinToString(",") { "\"$it\"" }}],"o":0,"m":0}],"tr":false}"""
        val edits = listOf(
            // A foreign class: the recorder writes "?" for it, as exception and as frame.
            crash("com.example.secretapp.Main"),
            crash("java.lang.IllegalStateException", "com.example.secretapp.Main"),
            crash("java.lang.IllegalStateException", "com.example.secretapp.Main.run(Main.kt:3)"),
            // A library frame keeps its class only; an app frame always has its method and location.
            crash("java.lang.IllegalStateException", "android.app.Activity.performCreate(Activity.java:8000)"),
            crash("java.lang.IllegalStateException", "studio.catdad.jr.Foo"),
            crash("java.lang.IllegalStateException", "studio.catdad.jr.Foo.bar(Foo.kt:1:2)"),
        )
        for (edit in edits) {
            runBlocking { app.quarantine.deleteAll() }
            segment.writeText("{\"v\":1,\"seg\":0}\n$edit\n")
            AtomicFiles.backupOf(segment).delete()
            assertEquals(edit, emptyList<LogLine>(), runBlocking { log().lines() })
            assertEquals(edit, 1, runBlocking { app.quarantine.list() }.size)
        }
        // Everything the recorder can write reads back.
        val recorded = crash(
            "?", "?", "android.app.Activity", "studio.catdad.jr.Foo.bar(Foo.kt:12)", "a.b(SourceFile:3)",
            "studio.catdad.jr.Foo.<init>(Native Method)", "studio.catdad.jr.Foo.?(Unknown Source)", "studio.catdad.jr.Foo.run(?:7)",
        )
        segment.writeText("{\"v\":1,\"seg\":0}\n$recorded\n")
        assertEquals(listOf(LogFormat.KIND_CRASH), runBlocking { log().lines() }!!.map { it.kind })
    }

    @Test
    fun unknownKindsAreSkippedAndUnknownKeysDropped() {
        val segment = log().segmentFile(0)
        segment.parentFile!!.mkdirs()
        segment.writeText(
            "{\"v\":1,\"seg\":4}\n" +
                "{\"k\":\"future\",\"t\":1,\"anything\":\"Emma's secret diary\"}\n" +
                "{\"k\":\"x\",\"t\":2,\"r\":3,\"s\":0,\"i\":400,\"note\":\"com.example.secretapp\"}\n",
        )
        val log = log()
        assertEquals(listOf("x"), runBlocking { log.lines() }!!.map { it.kind })
        assertTrue(runBlocking { log.append(listOf(exit(3))) })
        val text = segment.readText()
        assertFalse("rewritten without the unknown key and kind: $text", "secret" in text || "Emma" in text)
        assertTrue("the sequence goes on", text.startsWith("{\"v\":1,\"seg\":4}\n"))
    }

    @Test
    fun aSegmentOfAnotherVersionOrTooLargeIsSetAside() {
        val segment = log().segmentFile(0)
        segment.parentFile!!.mkdirs()
        for (content in listOf("{\"v\":2,\"seg\":0}\n", "{\"v\":1,\"seg\":0}", "{\"v\":1,\"seg\":0}\n" + "x".repeat(DiagnosticsLog.SEGMENT_CAPACITY))) {
            segment.writeText(content)
            assertEquals(emptyList<LogLine>(), runBlocking { log().lines() })
        }
    }

    @Test
    fun clearDeletesBothSegmentsAndTheirBackups() {
        val log = log()
        runBlocking { repeat(2_000) { log.append(listOf(exit(it.toLong()))) } }
        assertTrue(segmentFiles().count { it.exists() } >= 3)
        assertTrue(runBlocking { log.clear() })
        assertTrue(segmentFiles().none { it.exists() })
        assertEquals(emptyList<LogLine>(), runBlocking { log().lines() })
    }
}
