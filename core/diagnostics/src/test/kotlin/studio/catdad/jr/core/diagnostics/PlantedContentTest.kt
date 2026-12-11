package studio.catdad.jr.core.diagnostics

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.example.secretapp.ForeignException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager
import org.robolectric.shadows.ShadowLog
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.CatDadJrParentTheme
import studio.catdad.jr.core.diagnostics.capture.systemExitReasons
import studio.catdad.jr.core.diagnostics.testing.FakeGate
import studio.catdad.jr.core.diagnostics.testing.RecordingHandler
import studio.catdad.jr.core.diagnostics.testing.SecureWindowCheck
import studio.catdad.jr.core.diagnostics.testing.TestApp
import studio.catdad.jr.core.diagnostics.testing.allNodes
import studio.catdad.jr.core.diagnostics.testing.press
import studio.catdad.jr.core.diagnostics.testing.spokenText
import studio.catdad.jr.core.diagnostics.testing.waitFor
import studio.catdad.jr.core.diagnostics.testing.waitForTag
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsScreen
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsTestTags
import studio.catdad.jr.core.testing.scrollThrough
import java.io.ByteArrayInputStream

/**
 * 00-shared-platform §9.3, the planted-content test (WP-C06 acceptance): a crash whose exception messages, `toString`,
 * cause, suppressed exceptions, exception class and thread name hold a child's note text, another app's package name
 * and a file path, and exits whose description, process name and trace hold the same. None of it may appear in the
 * stored files (the pending record before the next start, the log and the crash-loop state after it), in the
 * viewer's text (every crash opened) or in the copied text. The capture runs through the production paths: the
 * default handler on a real thread, and `systemExitReasons` on the platform's `ActivityManager` (Robolectric's).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PlantedContentTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var original: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        original = Thread.getDefaultUncaughtExceptionHandler()
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(original)
    }

    /** An exception that holds the planted content in every place a recorder might read text from. */
    private class PlantedException(cause: Throwable) : IllegalStateException("$NOTE ($PATH)", cause) {
        @Suppress("unused")
        val note = "$NOTE $PACKAGE $PATH"

        override fun toString(): String = "$NOTE $PACKAGE"

        override fun getLocalizedMessage(): String = PATH
    }

    private fun plantedCrash(): Throwable {
        val cause = java.io.FileNotFoundException("$PATH: open failed: ENOENT")
        cause.addSuppressed(ForeignException("$PACKAGE is installed"))
        val error = PlantedException(cause)
        error.addSuppressed(IllegalArgumentException("SELECT * FROM notes WHERE text MATCH '$NOTE'"))
        return error
    }

    private fun plantExit(reason: Int, at: Long, status: Int) {
        val manager = shadowOf(compose.activity.getSystemService(ActivityManager::class.java))
        manager.addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setReason(reason)
                .setStatus(status)
                .setImportance(RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
                .setTimestamp(at)
                .setPid(4242)
                .setDescription("$NOTE; $PACKAGE crashed reading $PATH")
                .setProcessName("$PACKAGE:remote")
                .setTraceInputStream(ByteArrayInputStream("$NOTE\n$PACKAGE\n$PATH\n".toByteArray()))
                .setProcessStateSummary(NOTE.toByteArray())
                .build(),
        )
    }

    private fun assertClean(where: String, text: String) {
        val lower = text.lowercase()
        for (planted in PLANTED) assertFalse("$where holds \"$planted\":\n$text", planted in lower)
    }

    private fun assertFilesClean(where: String, app: TestApp) {
        val files = app.storedFiles()
        assertTrue("$where: something was stored", files.isNotEmpty())
        for (file in files) assertClean("$where: ${file.name}", String(file.readBytes(), Charsets.ISO_8859_1))
    }

    @Test
    fun plantedContentReachesNeitherTheFilesNorTheViewerNorTheClipboard() {
        val platform = RecordingHandler()
        Thread.setDefaultUncaughtExceptionHandler(platform)
        val app = TestApp(exits = systemExitReasons(compose.activity))
        val now = app.clock.wall
        plantExit(ApplicationExitInfo.REASON_CRASH_NATIVE, now - 20_000, status = 11)
        plantExit(ApplicationExitInfo.REASON_ANR, now - 10_000, status = 0)
        ShadowLog.clear()

        // The crash, on a thread whose name holds the planted content too.
        app.diagnostics.installHandler(RecordingHandler())
        val thread = Thread({ throw plantedCrash() }, "$NOTE $PACKAGE")
        thread.start()
        thread.join(10_000)
        assertEquals("passed on to the platform's handler", 1, platform.seen.size)
        assertEquals(1, app.diagnostics.pending.records().size)
        assertFilesClean("before the next start", app)

        // The next start collects the record and the exits.
        val next = app.restart()
        assertTrue(runBlocking { next.diagnostics.collect() })
        assertFilesClean("after collecting", next)
        val entries = runBlocking { next.diagnostics.entries() }
        assertEquals(3, entries.size)
        val crash = entries.filterIsInstance<DiagnosticsEntry.Crash>().single()
        assertEquals(
            "class names only; the foreign one hidden",
            listOf(
                "studio.catdad.jr.core.diagnostics.PlantedContentTest\$PlantedException",
                "java.lang.IllegalArgumentException",
                "java.io.FileNotFoundException",
                "?",
            ),
            crash.throwables.map { it.className },
        )
        assertEquals(
            listOf(ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_CRASH_NATIVE),
            entries.filterIsInstance<DiagnosticsEntry.Exit>().map { it.reason },
        )
        val text = runBlocking { next.diagnostics.plainText() }
        assertClean("the plain text", text)

        // The viewer, every crash opened.
        val windows = SecureWindowCheck(compose)
        compose.setContent { CatDadJrParentTheme(AppBrand.SKETCHPAD) { DiagnosticsScreen(next.diagnostics, FakeGate()) } }
        compose.waitForTag(DiagnosticsTestTags.entry(0))
        entries.forEachIndexed { index, entry -> if (entry is DiagnosticsEntry.Crash) compose.press(DiagnosticsTestTags.entry(index)) }
        entries.forEachIndexed { index, entry -> if (entry is DiagnosticsEntry.Crash) compose.waitForTag(DiagnosticsTestTags.details(index)) }
        val shown = StringBuilder()
        compose.scrollThrough { compose.allNodes().forEach { shown.append(it.spokenText()) } }
        assertTrue("the viewer shows the crash's frames", "PlantedException" in shown && "at studio.catdad.jr.core.diagnostics" in shown)
        assertClean("the viewer", shown.toString())

        // "Copy diagnostics".
        val clipboard = compose.activity.getSystemService(ClipboardManager::class.java)
        compose.press(DiagnosticsTestTags.COPY)
        compose.waitFor("the copy") { clipboard.primaryClip != null }
        val copied = clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertEquals("the copied text is the plain text", text, copied)
        assertClean("the clipboard", copied)
        assertClean("the clipboard's label", clipboard.primaryClipDescription!!.label.toString())

        // Nothing of it was logged either.
        assertClean("the log output", ShadowLog.getLogs().joinToString("\n") { "${it.tag}: ${it.msg} ${it.throwable}" })
        windows.assertSecure()
    }

    private companion object {
        const val NOTE = "Emma's secret diary"
        const val PACKAGE = "com.example.secretapp"
        const val PATH = "/data/user/0/com.example.secretapp/files/notes/Emma's secret diary.txt"

        /** What must never appear (lower case): the note's words, the package name, the path's parts. */
        val PLANTED = listOf("emma", "secret", "diary", "com.example", "/data/user", "notes/", ".txt", "match '")
    }
}
