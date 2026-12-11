package studio.catdad.jr.core.diagnostics.ui

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import android.content.ClipboardManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.CatDadJrParentTheme
import studio.catdad.jr.core.diagnostics.R
import studio.catdad.jr.core.diagnostics.capture.ExitRecord
import studio.catdad.jr.core.diagnostics.log.DiagnosticsLog
import studio.catdad.jr.core.diagnostics.testing.FakeGate
import studio.catdad.jr.core.diagnostics.testing.RecordingHandler
import studio.catdad.jr.core.diagnostics.testing.SecureWindowCheck
import studio.catdad.jr.core.diagnostics.testing.TestApp
import studio.catdad.jr.core.diagnostics.testing.TestEvents
import studio.catdad.jr.core.diagnostics.testing.TestExits
import studio.catdad.jr.core.diagnostics.testing.hasSecureFlag
import studio.catdad.jr.core.diagnostics.testing.press
import studio.catdad.jr.core.diagnostics.testing.pressInDialog
import studio.catdad.jr.core.diagnostics.testing.status
import studio.catdad.jr.core.diagnostics.testing.string
import studio.catdad.jr.core.diagnostics.testing.waitFor
import studio.catdad.jr.core.diagnostics.testing.waitForGone
import studio.catdad.jr.core.diagnostics.testing.waitForTag
import studio.catdad.jr.core.diagnostics.testing.windowViews
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.storage.QuarantineItem
import studio.catdad.jr.core.storage.QuarantineStore
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.testing.assertTouchTargetsAtLeast
import studio.catdad.jr.core.testing.isTouchTarget
import studio.catdad.jr.core.testing.scrollThrough
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The parent's diagnostics viewer (00 §6.7 item 9; WP-C06 scope 4): the log with collapsible frames, "Copy
 * diagnostics" to the clipboard, "Clear diagnostics", and the quarantine with Restore, Delete and Delete all (the PIN
 * first). FLAG_SECURE on every window at every step ([SecureWindowCheck]); 48 dp touch targets (00 §7.3).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class DiagnosticsScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var original: Thread.UncaughtExceptionHandler? = null
    private val exits = TestExits()
    private val app = TestApp(exits = exits)
    private val gate = FakeGate()
    private lateinit var windows: SecureWindowCheck
    private var restoreTarget by mutableStateOf<((QuarantineItem) -> File?)?>(null)

    @Before
    fun setUp() {
        original = Thread.getDefaultUncaughtExceptionHandler()
        windows = SecureWindowCheck(compose)
    }

    @After
    fun tearDown() {
        windows.assertSecure()
        Thread.setDefaultUncaughtExceptionHandler(original)
    }

    private fun show() {
        compose.setContent {
            CatDadJrParentTheme(AppBrand.LAUNCHER, systemDark = false) {
                DiagnosticsScreen(app.diagnostics, gate, restoreTarget = restoreTarget)
            }
        }
        compose.waitForTag(DiagnosticsTestTags.SCREEN)
    }

    /** A crash recorded by the handler in an earlier run (collected when the viewer opens). */
    private fun earlierCrash() {
        Thread.setDefaultUncaughtExceptionHandler(RecordingHandler())
        val handler = app.diagnostics.installHandler(RecordingHandler())
        handler.uncaughtException(Thread.currentThread(), IllegalStateException("x", ArithmeticException("y")))
        Thread.setDefaultUncaughtExceptionHandler(original)
    }

    /** A damaged file of the app, quarantined by AtomicFiles; returns the item's id. */
    private fun quarantined(name: String, origin: String = QuarantineStore.ORIGIN_DOCUMENT): String {
        val file = File(app.context.filesDir, name).apply { writeText("damaged") }
        val result = runBlocking { app.files.read(file, origin) { StorageResult.Failure(StorageError.Rejected(Rejection.FILE_CORRUPT)) } }
        return ((result as StorageResult.Failure).error as StorageError.Quarantined).itemId
    }

    private fun items() = runBlocking { app.quarantine.list() }

    @Test
    fun everyWindowIsSecureWhileTheViewerShows() {
        quarantined(UUID_NAME)
        show()
        val activity = compose.activity.window
        assertTrue("the activity's window", activity.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        for (confirm in listOf(DiagnosticsTestTags.CLEAR, DiagnosticsTestTags.delete(0), DiagnosticsTestTags.DELETE_ALL)) {
            compose.press(confirm)
            compose.waitForTag(DiagnosticsTestTags.DIALOG)
            val all = windowViews()
            assertTrue("a dialog window of its own", all.size >= 2)
            all.forEach { assertTrue("$confirm: every window has FLAG_SECURE", it.hasSecureFlag()) }
            compose.pressInDialog(DiagnosticsTestTags.CANCEL)
            compose.waitForGone(DiagnosticsTestTags.DIALOG)
        }
        assertEquals("cancel changed nothing", 1, items().size)
        assertTrue(gate.asked.isEmpty())
    }

    @Test
    fun theLogShowsEachEntryAndACrashOpensToItsFrames() {
        earlierCrash()
        app.clock.advance(1_000)
        runBlocking { app.diagnostics.recordEvent(TestEvents.Test) }
        show()
        compose.waitForTag(DiagnosticsTestTags.entry(1))
        compose.onNodeWithTag(DiagnosticsTestTags.entry(0)).assertIsDisplayed()
        assertTrue(compose.onAllNodes(hasTestTag(DiagnosticsTestTags.details(1))).fetchSemanticsNodes().isEmpty())

        // The crash is the older entry (index 1): it opens and closes.
        compose.press(DiagnosticsTestTags.entry(1))
        compose.waitForTag(DiagnosticsTestTags.details(1))
        val details = compose.onNodeWithTag(DiagnosticsTestTags.details(1)).fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString { it.text }
        assertTrue(details, details.startsWith("java.lang.IllegalStateException\n    at studio.catdad.jr.core.diagnostics."))
        assertTrue(details, "Caused by: java.lang.ArithmeticException" in details)
        compose.press(DiagnosticsTestTags.entry(1))
        compose.waitForGone(DiagnosticsTestTags.details(1))
        compose.onNodeWithTag(DiagnosticsTestTags.QUARANTINE_EMPTY).assertIsDisplayed()
    }

    /** The text of the row tagged [tag] and everything inside it (unmerged tree), in order. */
    private fun rowText(tag: String): String {
        fun collect(node: SemanticsNode): List<String> =
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::collect)
        return collect(compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()).joinToString(" | ")
    }

    @Test
    fun eachEntryShowsItsTimeAndWhatHappened() {
        val crashAt = app.clock.wall
        earlierCrash()
        exits.exits = listOf(ExitRecord(ApplicationExitInfo.REASON_LOW_MEMORY, 0, RunningAppProcessInfo.IMPORTANCE_CACHED, crashAt - 60_000))
        app.clock.advance(1_000)
        runBlocking { app.diagnostics.recordEvent(TestEvents.Test) }
        runBlocking { app.diagnostics.recordEvent(TestEvents.Test) }
        show()
        compose.waitForTag(DiagnosticsTestTags.entry(2))
        val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
            .withLocale(compose.activity.resources.configuration.locales[0]).withZone(ZoneId.systemDefault())
        fun time(millis: Long) = format.format(Instant.ofEpochMilli(millis))

        // Newest first: the event, the crash, the exit.
        assertEquals(
            "${time(crashAt + 1_000)} | Event: test.event | 2 times in a row",
            rowText(DiagnosticsTestTags.entry(0)),
        )
        assertEquals("${time(crashAt)} | Crash: java.lang.IllegalStateException", rowText(DiagnosticsTestTags.entry(1)))
        assertEquals(
            "${time(crashAt - 60_000)} | App exit: LOW_MEMORY | Status 0, importance CACHED",
            rowText(DiagnosticsTestTags.entry(2)),
        )
        // Only a crash has frames to show; its row says so to TalkBack.
        val crashRow = compose.onNodeWithTag(DiagnosticsTestTags.entry(1)).fetchSemanticsNode().config
        assertEquals(string(R.string.diag_details_hidden), crashRow[SemanticsProperties.StateDescription])
        assertTrue(SemanticsActions.OnClick !in compose.onNodeWithTag(DiagnosticsTestTags.entry(0)).fetchSemanticsNode().config)
        assertTrue(SemanticsActions.OnClick !in compose.onNodeWithTag(DiagnosticsTestTags.entry(2)).fetchSemanticsNode().config)
    }

    @Test
    fun copyAsksForThePinThenPutsThePlainTextOnTheClipboard() {
        earlierCrash()
        show()
        compose.waitForTag(DiagnosticsTestTags.entry(0))
        val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
        // The PIN first, every time: refused, nothing reaches the clipboard.
        gate.answer = false
        compose.press(DiagnosticsTestTags.COPY)
        compose.waitFor("the PIN is asked") { synchronized(gate.asked) { gate.asked.size == 1 } }
        compose.waitFor("the button is free again") { compose.onNodeWithTag(DiagnosticsTestTags.COPY).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null }
        assertNull("no clip without the PIN", clipboard.primaryClip)
        gate.answer = true
        compose.press(DiagnosticsTestTags.COPY)
        compose.waitFor("the copy") { clipboard.primaryClip != null }
        assertEquals(listOf(GateReason.AppAction, GateReason.AppAction), synchronized(gate.asked) { gate.asked.toList() })
        val text = clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertEquals(runBlocking { app.diagnostics.plainText() }, text)
        assertTrue(text.startsWith("CatDad Jr diagnostics\n"))
        assertEquals(string(R.string.diag_clip_label), clipboard.primaryClipDescription!!.label.toString())
        assertTrue("plain text", clipboard.primaryClipDescription!!.hasMimeType("text/plain"))
    }

    @Test
    fun clearAsksFirstThenEmptiesTheLog() {
        earlierCrash()
        show()
        compose.waitForTag(DiagnosticsTestTags.entry(0))
        compose.press(DiagnosticsTestTags.CLEAR)
        compose.pressInDialog(DiagnosticsTestTags.CANCEL)
        compose.waitForGone(DiagnosticsTestTags.DIALOG)
        assertEquals(1, runBlocking { app.diagnostics.entries() }.size)

        compose.press(DiagnosticsTestTags.CLEAR)
        compose.pressInDialog(DiagnosticsTestTags.CONFIRM)
        compose.waitForTag(DiagnosticsTestTags.LOG_EMPTY)
        assertEquals(emptyList<Any>(), runBlocking { app.diagnostics.entries() })
        compose.waitFor("the status") { compose.status() == string(R.string.diag_status_cleared) }
    }

    @Test
    fun restorePutsAnItemBackUnderANewGeneratedName() {
        val id = quarantined(UUID_NAME)
        show()
        compose.waitForTag(DiagnosticsTestTags.item(0))
        compose.press(DiagnosticsTestTags.restore(0))
        compose.waitForTag(DiagnosticsTestTags.QUARANTINE_EMPTY)
        compose.waitFor("the status") { compose.status() == string(R.string.diag_status_restored) }
        assertTrue(items().none { it.id == id })
        val restored = app.context.filesDir.listFiles()!!.filter { it.isFile && it.name.endsWith(".cdpx") }
        assertEquals(1, restored.size)
        assertTrue("a new <uuid>.cdpx name: ${restored.single().name}", Regex("[0-9a-f-]{36}\\.cdpx").matches(restored.single().name))
        assertFalse("never the old name", restored.single().name == UUID_NAME)
        assertEquals("damaged", restored.single().readText())
    }

    @Test
    fun aRestoreThatCannotHappenSaysWhyAndKeepsTheItem() {
        quarantined(UUID_NAME)
        val taken = File(app.context.filesDir, "taken").apply { writeText("someone else's") }
        restoreTarget = { taken }
        show()
        compose.waitForTag(DiagnosticsTestTags.item(0))
        compose.press(DiagnosticsTestTags.restore(0))
        val expected = string(R.string.diag_status_restore_failed_code, Rejection.QUARANTINE_RESTORE_TARGET_EXISTS.code)
        compose.waitFor("the status") { compose.status() == expected }
        assertEquals(1, items().size)
        assertEquals("someone else's", taken.readText())

        restoreTarget = { null }
        compose.press(DiagnosticsTestTags.restore(0))
        compose.waitFor("the status") { compose.status() == string(R.string.diag_status_restore_failed) }
        assertEquals(1, items().size)
    }

    @Test
    fun aDamagedLogCanBeDeletedButNotRestored() {
        quarantined("log-0.jsonl", origin = DiagnosticsLog.ORIGIN)
        show()
        compose.waitForTag(DiagnosticsTestTags.item(0))
        assertTrue(compose.onAllNodes(hasTestTag(DiagnosticsTestTags.restore(0))).fetchSemanticsNodes().isEmpty())
        compose.press(DiagnosticsTestTags.delete(0))
        compose.pressInDialog(DiagnosticsTestTags.CONFIRM)
        compose.waitForTag(DiagnosticsTestTags.QUARANTINE_EMPTY)
        compose.waitFor("the status") { compose.status() == string(R.string.diag_status_deleted) }
        assertEquals(emptyList<QuarantineItem>(), items())
    }

    @Test
    fun deleteAllNeedsTheConfirmationAndThePin() {
        quarantined(UUID_NAME)
        quarantined("1b4e28ba-2fa1-11d2-883f-0016d3cca427.json", origin = QuarantineStore.ORIGIN_FILE)
        gate.answer = false
        show()
        compose.waitForTag(DiagnosticsTestTags.item(1))

        compose.press(DiagnosticsTestTags.DELETE_ALL)
        compose.pressInDialog(DiagnosticsTestTags.CONFIRM)
        compose.waitFor("the status") { compose.status() == string(R.string.diag_status_nothing_deleted) }
        assertEquals(listOf(GateReason.DeleteAll), gate.asked)
        assertEquals("a wrong or cancelled PIN deletes nothing", 2, items().size)

        gate.answer = true
        compose.press(DiagnosticsTestTags.DELETE_ALL)
        compose.pressInDialog(DiagnosticsTestTags.CONFIRM)
        compose.waitForTag(DiagnosticsTestTags.QUARANTINE_EMPTY)
        assertEquals(listOf(GateReason.DeleteAll, GateReason.DeleteAll), gate.asked)
        assertEquals(emptyList<QuarantineItem>(), items())
        val expected = compose.activity.resources.getQuantityString(R.plurals.diag_status_deleted_all, 2, 2)
        compose.waitFor("the status") { compose.status() == expected }
    }

    @Test
    fun everyControlIsAtLeast48Dp() {
        earlierCrash()
        // 30 rows: two events in turn (a repeat right after counts up in one row instead).
        runBlocking { repeat(30) { app.diagnostics.recordEvent(if (it % 2 == 0) TestEvents.Test else TestEvents.Other) } }
        quarantined(UUID_NAME)
        quarantined("log-1.jsonl", origin = DiagnosticsLog.ORIGIN)
        show()
        compose.waitForTag(DiagnosticsTestTags.entry(0))
        val seen = HashSet<String>()
        compose.scrollThrough {
            // A viewport of event rows alone has nothing to press (only crash rows open): the tags seen are the control.
            val visible = compose.onAllNodes(isTouchTarget, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            if (visible.isNotEmpty()) compose.assertTouchTargetsAtLeast(48.dp, where = "the viewer")
            visible.forEach { node -> node.config.getOrNull(SemanticsProperties.TestTag)?.let(seen::add) }
        }
        // Every control was checked: Copy, Clear, the crash row, Restore of the app's file, both Deletes, Delete all.
        for (tag in listOf(DiagnosticsTestTags.COPY, DiagnosticsTestTags.CLEAR, DiagnosticsTestTags.DELETE_ALL, DiagnosticsTestTags.delete(0), DiagnosticsTestTags.delete(1))) {
            assertTrue("$tag was checked: $seen", tag in seen)
        }
        assertEquals("one Restore (a damaged log cannot be restored): $seen", 1, seen.count { it.startsWith(DiagnosticsTestTags.restore(0).substringBeforeLast(':')) })
        assertEquals("the crash row only (events do not open): $seen", 1, seen.count { it.startsWith(DiagnosticsTestTags.entry(0).substringBeforeLast(':')) })
        compose.press(DiagnosticsTestTags.DELETE_ALL)
        compose.waitForTag(DiagnosticsTestTags.DIALOG)
        compose.assertTouchTargetsAtLeast(48.dp, where = "the confirmation")
        compose.pressInDialog(DiagnosticsTestTags.CANCEL)
    }

    private companion object {
        const val UUID_NAME = "0f8fad5b-d9cb-469f-a165-70867728950e.cdpx"
    }
}
