package studio.catdad.jr.core.diagnostics.testing

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.IdlingResource
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.diagnostics.CrashLoopDetector
import studio.catdad.jr.core.diagnostics.Diagnostics
import studio.catdad.jr.core.diagnostics.DiagnosticsClock
import studio.catdad.jr.core.diagnostics.DiagnosticsEvent
import studio.catdad.jr.core.diagnostics.capture.ExitRecord
import studio.catdad.jr.core.diagnostics.log.LogFormat
import studio.catdad.jr.core.diagnostics.log.LogLine
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsTestTags
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.gate.ParentGate
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.QuarantineStore
import java.io.File

/** A clock the test moves: wall and elapsed time together, and reboots (elapsed restarts, the boot count goes up). */
internal class TestClock(
    var wall: Long = 1_800_000_000_000,
    var elapsed: Long = 3_600_000,
    var boot: Int = 7,
) : DiagnosticsClock {
    /** Thrown from [wallMillis] when set (a clock that fails while the handler records). */
    var failWith: Throwable? = null

    override fun wallMillis(): Long {
        failWith?.let { throw it }
        return wall
    }

    override fun elapsedMillis(): Long = elapsed

    override fun bootCount(): Int = boot

    fun advance(millis: Long) {
        wall += millis
        elapsed += millis
    }

    /** A reboot [after] milliseconds of wall time: elapsed time restarts near zero and the boot count goes up. */
    fun reboot(after: Long) {
        wall += after
        elapsed = 8_000
        boot++
    }
}

/** The exits the system reports, as the test sets them (newest first, like the platform). */
internal class TestExits : () -> List<ExitRecord> {
    var exits: List<ExitRecord> = emptyList()
    var failure: RuntimeException? = null
    var calls = 0

    override fun invoke(): List<ExitRecord> {
        calls++
        failure?.let { throw it }
        return exits
    }
}

/**
 * One process of the app: a [Diagnostics] over the app's real folders (`filesDir/diagnostics`,
 * `noBackupFilesDir/crashloop`, `filesDir/quarantine`), made the way `Diagnostics.install` makes it but with the test's
 * clock and exit source. A second instance over the same folders is the next process.
 */
internal class TestApp(
    val clock: TestClock = TestClock(),
    val exits: () -> List<ExitRecord> = TestExits(),
    val io: CoroutineDispatcher = Dispatchers.IO,
    val appVersion: String? = "0.1.0 (1)",
    val decodeRecord: (String) -> LogLine? = LogFormat::decode,
) {
    val context: Application = RuntimeEnvironment.getApplication()
    val directory = File(context.filesDir, Diagnostics.DIRECTORY_NAME)
    val crashLoopFile = File(File(context.noBackupFilesDir, CrashLoopDetector.DIRECTORY_NAME), CrashLoopDetector.FILE_NAME)
    val quarantine: QuarantineStore = QuarantineStore.create(context, io)
    val files = AtomicFiles(io, quarantine)
    val crashLoop = CrashLoopDetector(crashLoopFile, clock, io)
    val diagnostics = Diagnostics(
        directory = directory,
        crashLoop = crashLoop,
        quarantine = quarantine,
        files = files,
        io = io,
        clock = clock,
        exitReasons = exits,
        appVersion = { appVersion },
        decodeRecord = decodeRecord,
    )

    /** The next process: new objects over the same folders, the same clock and exit source. */
    fun restart(): TestApp = TestApp(clock, exits, io, appVersion, decodeRecord)

    /** Every file this module wrote (the log folder and the crash-loop folder), recursively. */
    fun storedFiles(): List<File> = listOf(directory, crashLoopFile.parentFile!!).flatMap { dir ->
        dir.walkTopDown().filter { it.isFile }.toList()
    }

    /** Every file in the quarantine folder. */
    fun quarantinedFiles(): List<File> =
        File(context.filesDir, QuarantineStore.DIRECTORY_NAME).walkTopDown().filter { it.isFile }.toList()
}

/** The tests' events, defined once from constants as an app defines its own (README §3.6). */
internal object TestEvents {
    val WidgetBindFailed = DiagnosticsEvent.define("launcher.widget-bind-failed")
    val PictureQuarantined = DiagnosticsEvent.define("sketchpad.picture-quarantined")
    val Test = DiagnosticsEvent.define("test.event")
    val Other = DiagnosticsEvent.define("test.other-event")
}

/** Bytes of every file in [dir], recursively. */
internal fun folderBytes(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

/** A gate the test answers; it records every reason it was asked for. */
internal class FakeGate(var answer: Boolean = true) : ParentGate {
    val asked = ArrayList<GateReason>()

    override suspend fun requirePin(reason: GateReason): Boolean {
        synchronized(asked) { asked += reason }
        return answer
    }
}

/** A handler that only records what it is given (the platform's would end the process). */
internal class RecordingHandler : Thread.UncaughtExceptionHandler {
    val seen = ArrayList<Pair<Thread, Throwable>>()

    override fun uncaughtException(thread: Thread, error: Throwable) {
        synchronized(seen) { seen += thread to error }
    }
}

internal const val UI_TIMEOUT: Long = 10_000

/**
 * The UI tests' window check (as :core:parental's fixture): at every point the test waits for the UI it checks that,
 * while the viewer shows, every window of the process has FLAG_SECURE; the [WindowWatch] hook checks every window as it
 * is added or changed in between.
 */
internal class SecureWindowCheck(compose: ComposeTestRule) {
    @Volatile
    private var insecureSeen: String? = null

    private val check = object : IdlingResource {
        override val isIdleNow: Boolean
            get() {
                if (insecureSeen == null) insecureSeen = insecureParentWindows()
                return true
            }
    }

    init {
        WindowWatch.start()
        compose.registerIdlingResource(check)
    }

    fun assertSecure() {
        insecureSeen?.let { throw AssertionError("a window without FLAG_SECURE while the viewer showed: $it") }
        assertParentWindowsSecure()
    }
}

/** Taps the control tagged [tag], scrolling the viewer's list to it first. */
internal fun ComposeTestRule.press(tag: String) {
    if (onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()) {
        onNodeWithTag(DiagnosticsTestTags.LIST).performScrollToNode(hasTestTag(tag))
    } else if (onNodeWithTag(tag).fetchSemanticsNode().inScrollContainer()) {
        onNodeWithTag(DiagnosticsTestTags.LIST).performScrollToNode(hasTestTag(tag))
    }
    onNodeWithTag(tag).performClick()
    assertParentWindowsSecure()
}

/** Taps the control tagged [tag] in a dialog (no scrolling). */
internal fun ComposeTestRule.pressInDialog(tag: String) {
    waitForTag(tag)
    onNodeWithTag(tag).performClick()
    assertParentWindowsSecure()
}

internal fun ComposeTestRule.waitForTag(tag: String) {
    waitUntilAtLeastOneExists(hasTestTag(tag), UI_TIMEOUT)
    assertParentWindowsSecure()
}

internal fun ComposeTestRule.waitForGone(tag: String) {
    waitUntilDoesNotExist(hasTestTag(tag), UI_TIMEOUT)
    assertParentWindowsSecure()
}

internal fun ComposeTestRule.waitFor(what: String, condition: () -> Boolean) {
    waitUntil(what, UI_TIMEOUT) {
        waitForIdle()
        condition()
    }
    assertParentWindowsSecure()
}

/** The status line's text ("" when empty). */
internal fun ComposeTestRule.status(): String =
    onNodeWithTag(DiagnosticsTestTags.STATUS).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
        ?.joinToString("") { it.text }.orEmpty()

private fun SemanticsNode.inScrollContainer(): Boolean {
    var current = parent
    while (current != null) {
        if (SemanticsActions.ScrollBy in current.config) return true
        current = current.parent
    }
    return false
}

/** Every semantics node of every window (dialogs included), unmerged. */
internal fun SemanticsNodeInteractionsProvider.allNodes(): List<SemanticsNode> =
    onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

/** Everything a screen reader could read out of this node, and its test tag. */
internal fun SemanticsNode.spokenText(): String = buildString {
    config.getOrNull(SemanticsProperties.Text)?.forEach { append(it.text).append('\n') }
    config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { append(it).append('\n') }
    config.getOrNull(SemanticsProperties.StateDescription)?.let { append(it).append('\n') }
    config.getOrNull(SemanticsProperties.EditableText)?.let { append(it.text).append('\n') }
}

internal fun string(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)
