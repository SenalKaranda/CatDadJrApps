package studio.catdad.jr.core.diagnostics

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.diagnostics.capture.CrashRecorder
import studio.catdad.jr.core.diagnostics.capture.ExitRecord
import studio.catdad.jr.core.diagnostics.capture.PendingCrashes
import studio.catdad.jr.core.diagnostics.capture.SyncFiles
import studio.catdad.jr.core.diagnostics.log.LogFormat
import studio.catdad.jr.core.diagnostics.testing.TestApp
import studio.catdad.jr.core.diagnostics.testing.TestEvents
import studio.catdad.jr.core.diagnostics.testing.TestExits
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import java.io.File
import java.lang.reflect.Modifier
import kotlin.concurrent.thread

/**
 * The facade: collecting exits once each (deduplicated across restarts and "Clear diagnostics", WP-C06 scope 1),
 * moving crash records into the log, events, clearing, and the copied text.
 */
@RunWith(RobolectricTestRunner::class)
class DiagnosticsTest {

    private val exits = TestExits()
    private val app = TestApp(exits = exits)

    private fun exit(reason: Int, at: Long, status: Int = 0, importance: Int = RunningAppProcessInfo.IMPORTANCE_FOREGROUND) =
        ExitRecord(reason, status, importance, at)

    private fun TestApp.entries() = runBlocking { diagnostics.entries() }

    private fun TestApp.collect() = runBlocking { diagnostics.collect() }

    @Test
    fun eachExitIsRecordedOnceAcrossCollectionsAndRestarts() {
        val t = app.clock.wall
        exits.exits = listOf(exit(ApplicationExitInfo.REASON_LOW_MEMORY, t - 1_000), exit(ApplicationExitInfo.REASON_USER_REQUESTED, t - 5_000))
        assertTrue(app.collect())
        assertTrue(app.collect())
        val next = app.restart()
        assertTrue(next.collect())
        val recorded = next.entries().filterIsInstance<DiagnosticsEntry.Exit>()
        assertEquals("newest first", listOf(t - 1_000, t - 5_000), recorded.map { it.timeMillis })
        assertEquals(listOf(ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_USER_REQUESTED), recorded.map { it.reason })

        // A new exit appears; the platform still reports the old ones too.
        exits.exits = listOf(exit(ApplicationExitInfo.REASON_SIGNALED, t + 9_000, status = 9)) + exits.exits
        assertTrue(next.restart().collect())
        val all = app.restart().entries().filterIsInstance<DiagnosticsEntry.Exit>()
        assertEquals(3, all.size)
        assertEquals(9, all.first().status)
    }

    @Test
    fun clearedExitsDoNotComeBack() {
        val t = app.clock.wall
        exits.exits = listOf(exit(ApplicationExitInfo.REASON_ANR, t - 1_000))
        assertTrue(app.collect())
        assertTrue(runBlocking { app.diagnostics.clear() })
        assertEquals(emptyList<DiagnosticsEntry>(), app.entries())
        assertTrue(app.restart().collect())
        assertEquals("the exit stays cleared", emptyList<DiagnosticsEntry>(), app.restart().entries())
    }

    @Test
    fun aFailingExitSourceOrADamagedStateIsNeverFatal() {
        exits.failure = SecurityException("no access")
        assertTrue(app.collect())
        assertEquals(emptyList<DiagnosticsEntry>(), app.entries())

        exits.failure = null
        exits.exits = listOf(exit(ApplicationExitInfo.REASON_CRASH, app.clock.wall - 10))
        assertTrue(app.collect())
        File(app.directory, "state.json").writeText("{\"v\":1,\"seen\":[\"Emma's secret diary\"]}")
        File(app.directory, "state.json.bak").delete()
        // The state is set aside; the exit already in the log is not recorded twice.
        assertTrue(app.restart().collect())
        assertEquals(1, app.restart().entries().size)
    }

    @Test
    fun nativeCrashesAndAnrsFoundAtStartupCountForTheCrashLoopDetector() {
        val t = app.clock.wall
        exits.exits = listOf(
            exit(ApplicationExitInfo.REASON_CRASH_NATIVE, t - 2_000, status = 11),
            exit(ApplicationExitInfo.REASON_ANR, t - 1_000),
            exit(ApplicationExitInfo.REASON_LOW_MEMORY, t - 500),
        )
        assertTrue(app.collect())
        assertTrue(app.restart().collect())
        val kinds = runBlocking { app.restart().crashLoop.status() }.crashes.map { it.kind }
        assertEquals(listOf(CrashKind.NotResponding, CrashKind.Native), kinds)
    }

    @Test
    fun damagedAndLeftoverRecordsAreDropped() {
        val pending = File(app.directory, PendingCrashes.DIRECTORY_NAME).apply { mkdirs() }
        val damaged = listOf(
            "{\"k\":\"c\",\"t\":1,\"id\":\"0123456789abcdef\",\"x\":[{\"c\":\"Emma's secret diary\",\"r\":\"t\",\"d\":0,\"f\":[],\"o\":0,\"m\":0}],\"tr\":false}\n",
            "{\"k\":\"x\",\"t\":1,\"r\":3,\"s\":0,\"i\":100}\n",
            "not json\n",
            "{\"k\":\"c\",\"t\":1,\"id\":\"0123456789abcdef\",\"x\":[{\"c\":\"a.B\",\"r\":\"t\",\"d\":0,\"f\":[],\"o\":0,\"m\":0}],\"tr\":false}",
        )
        damaged.forEachIndexed { index, text -> File(pending, PendingCrashes.fileName(index.toLong())).writeText(text) }
        File(pending, ".crash-0000000000000009.json.tmp").writeText("cut off")
        File(pending, "Emma's secret diary.txt").writeText("not ours")

        assertTrue(app.collect())
        assertEquals(emptyList<DiagnosticsEntry>(), app.entries())
        assertEquals("everything in the folder is gone", emptyList<String>(), pending.list()!!.toList())
    }

    @Test
    fun aRecordThatBreaksTheParserIsDroppedAndCollectGoesOn() {
        for (failure in listOf<Throwable>(IllegalStateException("a parser bug"), StackOverflowError("too deep"))) {
            val parsing = TestApp(clock = app.clock, exits = exits) { text ->
                if ("poison" in text) throw failure else LogFormat.decode(text)
            }
            val pending = File(parsing.directory, PendingCrashes.DIRECTORY_NAME).apply { mkdirs() }
            val poisoned = File(pending, PendingCrashes.fileName(1)).apply { writeText("{\"k\":\"c\",\"poison\":1}\n") }
            val recorder = CrashRecorder()
            val length = recorder.encode(IllegalArgumentException(), parsing.clock.wall, 2)
            File(pending, PendingCrashes.fileName(2)).writeBytes(recorder.bytes().copyOf(length))

            assertTrue("$failure: collect() goes on", runBlocking { parsing.diagnostics.collect() })
            assertFalse("$failure: the record is deleted", poisoned.exists())
            val crashes = runBlocking { parsing.diagnostics.entries() }.filterIsInstance<DiagnosticsEntry.Crash>()
            assertEquals("$failure: the good record is in the log", listOf("java.lang.IllegalArgumentException"), crashes.map { it.throwables.first().className })
            assertTrue(runBlocking { parsing.diagnostics.clear() })
        }
    }

    @Test
    fun collectNeverDeletesTheTempFileOfARecordBeingWritten() {
        // collect() on this very thread (Unconfined), so the test sees it wait for the crash handler's lock.
        val sameThread = TestApp(clock = app.clock, exits = exits, io = Dispatchers.Unconfined)
        assertTrue("every class on the path is loaded before the race", sameThread.collect())
        val pending = File(sameThread.directory, PendingCrashes.DIRECTORY_NAME).apply { mkdirs() }
        val record = File(pending, PendingCrashes.fileName(7))
        val temp = File(pending, ".${record.name}${SyncFiles.TEMP_SUFFIX}")
        val collector: Thread
        // A crash on another thread is writing its record (as CrashHandler does, under the lock) while collect() runs.
        synchronized(PendingCrashes.LOCK) {
            val recorder = CrashRecorder()
            val length = recorder.encode(IllegalStateException(), app.clock.wall, 7)
            temp.writeBytes(recorder.bytes().copyOf(length))
            collector = thread(isDaemon = true) { runBlocking { sameThread.diagnostics.collect() } }
            var blocked = 0
            val deadline = System.nanoTime() + 10_000_000_000
            while (collector.state != Thread.State.TERMINATED && blocked < 5 && System.nanoTime() < deadline) {
                blocked = if (collector.state == Thread.State.BLOCKED) blocked + 1 else 0
                Thread.sleep(10)
            }
            assertTrue("the temp file of the record being written is still there", temp.exists())
            assertTrue("collect() waits for the write to end", collector.state == Thread.State.BLOCKED)
            assertTrue(temp.renameTo(record)) // the write ends: SyncFiles renames the temp file over the record
        }
        collector.join(10_000)
        assertFalse(collector.isAlive)
        assertTrue(sameThread.collect())
        val crashes = sameThread.entries().filterIsInstance<DiagnosticsEntry.Crash>()
        assertEquals("the record is in the log", listOf("java.lang.IllegalStateException"), crashes.map { it.throwables.first().className })
        assertEquals(emptyList<String>(), pending.list()!!.toList())
    }

    @Test
    fun theCopiedTextNamesNoQuarantinedFile() {
        // A damaged file with a UUID-style name: the quarantine keeps that name (and its own id) for the parent's list.
        val damaged = File(app.context.filesDir, "0f8fad5b-d9cb-469f-a165-70867728950e.json").apply { writeText("damaged") }
        runBlocking { app.files.read(damaged) { StorageResult.Failure(StorageError.Rejected(Rejection.FILE_CORRUPT)) } }
        val item = runBlocking { app.quarantine.list() }.single()
        val entry = item.entries.single()
        assertEquals("the store keeps the name", damaged.name, entry.originalName)

        val text = runBlocking { app.diagnostics.plainText() }
        val expected = "Quarantine: 1 item\n- ${PlainText.time(item.quarantinedAtMillis)} ${item.reasonCode} (from ${item.origin}), " +
            "1 file, ${item.totalBytes} bytes\n"
        assertTrue(text, text.endsWith("\n\n$expected"))
        for (secret in listOf(item.id, entry.originalName, "0f8fad5b", entry.name, "item-")) {
            assertFalse("no $secret in the copied text", secret in text)
        }
    }

    @Test
    fun repeatedEventsAreCountedInOneEntry() {
        val diagnostics = app.diagnostics
        runBlocking {
            assertTrue(diagnostics.recordEvent(TestEvents.WidgetBindFailed))
            app.clock.advance(1_000)
            assertTrue(diagnostics.recordEvent(TestEvents.WidgetBindFailed))
            app.clock.advance(1_000)
            assertTrue(diagnostics.recordEvent(TestEvents.WidgetBindFailed))
            assertTrue(diagnostics.recordEvent(TestEvents.PictureQuarantined))
            assertTrue(diagnostics.recordEvent(TestEvents.WidgetBindFailed))
        }
        val events = app.restart().entries().map { it as DiagnosticsEntry.Event }
        assertEquals(
            listOf("launcher.widget-bind-failed" to 1, "sketchpad.picture-quarantined" to 1, "launcher.widget-bind-failed" to 3),
            events.map { it.code to it.count },
        )
        assertEquals("the latest time", app.clock.wall, events.last().timeMillis)
    }

    @Test
    fun eventCodesOutsideTheFormatAreRefused() {
        for (code in listOf("", "Emma's secret diary", "UPPER", "-start", "a".repeat(65), "path/to/file", "a b", "café")) {
            assertFalse(code, runBlocking { app.diagnostics.recordEvent(DiagnosticsEvent.define(code)) })
        }
        assertEquals(emptyList<DiagnosticsEntry>(), app.entries())
    }

    @Test
    fun anEventIsATypedConstantNeverAPlainString() {
        // 00 §9.3: "launcher.launch-failed." + pkg must not compile. No public constructor, and nothing public on
        // Diagnostics takes a String (no recordEvent(String)); define's argument is checked by CompiledClassGuardTest.
        // (Kotlin's synthetic accessor for the companion cannot be called from source.)
        assertEquals("no public constructor", emptyList<Any>(), DiagnosticsEvent::class.java.constructors.filterNot { it.isSynthetic })
        val publicApi = (Diagnostics::class.java.methods + Diagnostics.Companion::class.java.methods)
            .filter { it.declaringClass != Any::class.java && Modifier.isPublic(it.modifiers) }
        assertEquals(emptyList<String>(), publicApi.filter { method -> String::class.java in method.parameterTypes }.map { it.toString() })
        val record = publicApi.filter { it.name == "recordEvent" }
        assertEquals(listOf(DiagnosticsEvent::class.java), record.map { it.parameterTypes.first() })
        assertEquals(DiagnosticsEvent.define("test.event"), TestEvents.Test)
    }

    @Test
    fun clearKeepsTheQuarantineAndTheCrashLoopState() {
        val damaged = File(app.context.filesDir, "0f8fad5b-d9cb-469f-a165-70867728950e.json").apply { writeText("damaged") }
        val read = runBlocking { app.files.read(damaged) { StorageResult.Failure(StorageError.Rejected(Rejection.FILE_CORRUPT)) } }
        assertTrue(read is StorageResult.Failure && read.error is StorageError.Quarantined)
        app.crashLoop.recordCrashBlocking(CrashKind.Uncaught)
        runBlocking { app.diagnostics.recordEvent(TestEvents.Test) }
        File(app.directory, PendingCrashes.DIRECTORY_NAME).mkdirs()
        File(app.directory, "${PendingCrashes.DIRECTORY_NAME}/${PendingCrashes.fileName(1)}").writeText("{}\n")
        assertTrue(runBlocking { app.diagnostics.clear() })
        assertEquals(emptyList<DiagnosticsEntry>(), app.entries())
        assertTrue(app.diagnostics.pending.records().isEmpty())
        assertEquals(1, runBlocking { app.crashLoop.crashCount(Long.MAX_VALUE) })
        assertEquals("the quarantine is the parent's to clear, item by item", 1, runBlocking { app.quarantine.list() }.size)
    }

    @Test
    fun theCopiedTextHoldsTheEntriesTheVersionAndTheApiLevelOnly() {
        val t = 1_800_000_000_000L
        app.clock.wall = t
        exits.exits = listOf(exit(ApplicationExitInfo.REASON_LOW_MEMORY, t - 60_000, importance = RunningAppProcessInfo.IMPORTANCE_CACHED))
        runBlocking {
            app.diagnostics.collect()
            app.diagnostics.recordEvent(TestEvents.Test)
            app.diagnostics.recordEvent(TestEvents.Test)
        }
        val text = runBlocking { app.diagnostics.plainText() }
        assertTrue(text, text.startsWith("CatDad Jr diagnostics\nApp version: 0.1.0 (1)\nAndroid API level: ${Build.VERSION.SDK_INT}\n"))
        assertTrue(text, "- 2027-01-15T08:00:00Z event test.event x2\n" in text)
        assertTrue(text, "- 2027-01-15T07:59:00Z exit LOW_MEMORY, status 0, importance CACHED\n" in text)
        assertTrue(text, "Log: 2 entries, newest first\n" in text)
        assertTrue(text, text.endsWith("Quarantine: 0 items\n"))
        assertFalse("no package name", app.context.packageName in text)
    }
}
