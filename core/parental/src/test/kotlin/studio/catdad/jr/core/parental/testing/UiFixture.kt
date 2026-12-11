package studio.catdad.jr.core.parental.testing

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.IdlingResource
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.sound.KidSoundPlayer
import studio.catdad.jr.core.designsystem.sound.LocalKidSoundPlayer
import studio.catdad.jr.core.parental.ParentAreaEntry
import studio.catdad.jr.core.parental.ParentalControls
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.store.PinCheck
import studio.catdad.jr.core.parental.store.SaveResult
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import java.io.File
import java.security.SecureRandom

/**
 * The parental controls of one UI test: a real store (low iterations) on real IO threads, the fake key and clocks,
 * flows and the session on the main looper, a process lifecycle the test drives.
 *
 * It also watches [compose]'s windows (WP-C02 review M2): at every point the test waits for the UI (every click,
 * every wait, every assertion syncs) it checks that while a parent or PIN screen shows, **every** window of the
 * process (the activity's, each dialog's and popup's) has FLAG_SECURE. Between those points the [WindowWatch] hook
 * checks every window as it is added or changed, so one that opens and closes in between is caught too. A window
 * without the flag fails the step it was seen after ([assertWindowsSecure]) and, at the latest, [close].
 */
internal class ParentalUiFixture(folder: File, compose: ComposeTestRule, random: SecureRandom = SecureRandom()) {
    private val job = SupervisorJob()

    /** What the window watch saw: the first insecure window while parent UI showed, if any. */
    @Volatile
    private var insecureSeen: String? = null

    private val windowWatch = object : IdlingResource {
        override val isIdleNow: Boolean
            get() {
                if (insecureSeen == null) insecureSeen = insecureParentWindows()
                return true
            }
    }

    init {
        WindowWatch.start()
        compose.registerIdlingResource(windowWatch)
    }

    /** Fails if a window without FLAG_SECURE was seen, at any sync point or by the hook so far, while parent UI showed. */
    fun assertWindowsSecure() {
        val seen = insecureSeen ?: insecureParentWindows()
        if (seen != null) throw AssertionError("a window without FLAG_SECURE while parent UI shows: $seen")
        assertNothingRecorded()
    }

    val pepper = FakePepper()
    val clock = FakeClock()
    val ended = ArrayList<SessionEndReason>()
    val process = object : LifecycleOwner {
        override val lifecycle: LifecycleRegistry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
    }
    val file = File(folder, "parental.pb")

    val controls: ParentalControls = ParentalControls.create(
        context = RuntimeEnvironment.getApplication(),
        scope = CoroutineScope(job),
        ioDispatcher = Dispatchers.IO,
        computeDispatcher = Dispatchers.Default,
        mainDispatcher = Dispatchers.Main,
        processLifecycle = process.lifecycle,
        pepper = pepper,
        clock = clock,
        iterations = TEST_ITERATIONS,
        file = file,
        onSessionEnded = { ended += it },
        random = random,
    )

    fun status(): PinStatus = runBlocking { controls.store.loaded() }

    fun setUpPin(pin: String = PIN, code: String = CODE) {
        status()
        val result = runBlocking { controls.store.setUp(pin.toCharArray(), code.toCharArray()) }
        check(result == SaveResult.Saved) { "setup: $result" }
    }

    /** Whether [pin] is the PIN now (a check: it counts, and a right one resets the counter). */
    fun pinWorks(pin: String): Boolean = runBlocking { controls.store.checkPin(pin.toCharArray()) is PinCheck.Correct }

    fun codeWorks(code: String): Boolean = runBlocking { controls.store.checkRecoveryCode(code.toCharArray()) is PinCheck.Correct }

    /** A gate call, as app code makes it (on the main thread). */
    fun ask(reason: GateReason): Deferred<Boolean> =
        CoroutineScope(job + Dispatchers.Main).async { controls.parentGate.requirePin(reason) }

    /** `openParentArea()`, as the parent button calls it. */
    fun open(): Deferred<ParentAreaEntry> = CoroutineScope(job + Dispatchers.Main).async { controls.openParentArea() }

    /**
     * A parent session, as a correct PIN in [activity] starts one (only this module can): the activity takes part
     * like a `ParentGateHost` in it would. Main thread.
     */
    fun startSession(activity: ComponentActivity) {
        controls.session.attachActivity(activity.lifecycle)
        check(controls.session.start()) { "no session: the app is not in the foreground" }
    }

    fun close() {
        assertWindowsSecure()
        if (controls.session.isActive.value) controls.session.end(SessionEndReason.Done)
        job.cancel()
        // Let the main-looper coroutines see the cancel; IO work stops on its own.
        repeat(50) {
            if (job.children.none()) return
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    companion object {
        /** The PIN of [setUpPin]. */
        const val PIN: String = "2580"
    }
}

/**
 * The same bytes on every run (screenshots show a recovery code). Never for anything but tests: it overrides the
 * generator itself, whatever provider `SecureRandom` would pick.
 */
internal class FixedRandom : SecureRandom() {
    private var counter = 0

    @Synchronized
    override fun nextBytes(bytes: ByteArray) {
        for (i in bytes.indices) bytes[i] = (counter++ * 73 + 41).toByte()
    }
}

/** An activity that shows [content]: for tests that rotate it (recreate) or send it to the background. */
class ParentalTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { content.value() }
    }

    companion object {
        val content = mutableStateOf<@Composable () -> Unit>({})
    }
}

/** Registers [ParentalTestActivity] with Robolectric's package manager; order it before the compose rule. */
class ParentalTestActivityHost : ExternalResource() {
    override fun before() {
        val application = RuntimeEnvironment.getApplication()
        val info = ActivityInfo().apply {
            name = ParentalTestActivity::class.java.name
            packageName = application.packageName
            theme = android.R.style.Theme_Material_Light_NoActionBar
        }
        shadowOf(application.packageManager).addOrUpdateActivity(info)
    }

    override fun after() {
        ParentalTestActivity.content.value = {}
    }
}

internal class RecordingSounds : KidSoundPlayer {
    val played = ArrayList<KidSound>()
    override fun play(sound: KidSound) {
        played += sound
    }
}

internal class RecordingHaptics : HapticFeedback {
    val performed = ArrayList<HapticFeedbackType>()
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        performed += hapticFeedbackType
    }
}

/** The kid theme's sound player and haptics, as an app provides them around `ParentGateHost`. */
@Composable
internal fun WithKitFeedback(sounds: RecordingSounds, haptics: RecordingHaptics, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalKidSoundPlayer provides sounds, LocalHapticFeedback provides haptics, content = content)
}

internal const val UI_TIMEOUT: Long = 5_000

/** Taps the control tagged [tag], scrolling it into view first when it is inside a scroll container. */
internal fun ComposeTestRule.press(tag: String) {
    val node = onNodeWithTag(tag)
    if (node.fetchSemanticsNode().inScrollContainer()) node.performScrollTo()
    node.performClick()
    assertParentWindowsSecure()
}

/**
 * Fails when a window lacks FLAG_SECURE while a parent or PIN screen shows, now or (the [WindowWatch] hook) at any
 * moment since the fixture started: every helper step checks it.
 */
internal fun assertParentWindowsSecure() {
    insecureParentWindows()?.let { throw AssertionError("a window without FLAG_SECURE while parent UI shows: $it") }
    assertNothingRecorded()
}

private fun assertNothingRecorded() {
    val recorded = WindowWatch.recorded()
    if (recorded.isNotEmpty()) throw AssertionError("a window was $recorded while parent UI showed")
}

private fun SemanticsNode.inScrollContainer(): Boolean {
    var current = parent
    while (current != null) {
        if (SemanticsActions.ScrollBy in current.config) return true
        current = current.parent
    }
    return false
}

/** Taps the pad's keys for [text]. */
internal fun ComposeTestRule.typeOnPad(text: String) {
    for (c in text) press(ParentalTestTags.key(c))
}

internal fun ComposeTestRule.waitForTag(tag: String) {
    waitUntilAtLeastOneExists(hasTestTag(tag), UI_TIMEOUT)
    assertParentWindowsSecure()
}

internal fun ComposeTestRule.waitForText(text: String) {
    waitUntilAtLeastOneExists(hasText(text), UI_TIMEOUT)
    assertParentWindowsSecure()
}

internal fun ComposeTestRule.waitForGone(tag: String) {
    waitUntilDoesNotExist(hasTestTag(tag), UI_TIMEOUT)
    assertParentWindowsSecure()
}

/**
 * Waits for [condition], running the main looper meanwhile: coroutines that IO threads resume on the main thread (a
 * gate's answer, a store result) only continue when the looper runs.
 */
internal fun ComposeTestRule.waitFor(what: String, condition: () -> Boolean) {
    waitUntil(what, UI_TIMEOUT) {
        waitForIdle()
        condition()
    }
    assertParentWindowsSecure()
}

/** The answer line's text ("" when empty). */
internal fun ComposeTestRule.message(): String =
    onNodeWithTag(ParentalTestTags.MESSAGE).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
        ?.joinToString("") { it.text }.orEmpty()

/** What a screen reader says for the node tagged [tag]. */
internal fun ComposeTestRule.description(tag: String): String =
    onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
        ?.joinToString(" ").orEmpty()

internal fun string(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

internal fun plural(id: Int, count: Int, vararg args: Any): String =
    RuntimeEnvironment.getApplication().resources.getQuantityString(id, count, *args)

/** Every semantics node of every window (dialogs included), unmerged. */
internal fun SemanticsNodeInteractionsProvider.allNodes(): List<SemanticsNode> =
    onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

/** Everything a screen reader could read out of this node. */
internal fun SemanticsNode.spokenText(): String = buildString {
    config.getOrNull(SemanticsProperties.Text)?.forEach { append(it.text).append(' ') }
    config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { append(it).append(' ') }
    config.getOrNull(SemanticsProperties.EditableText)?.let { append(it.text).append(' ') }
    config.getOrNull(SemanticsProperties.StateDescription)?.let { append(it).append(' ') }
}

/** The root views of every window of the process (the activity's, dialogs', popups'). */
internal fun windowViews(): List<View> = WindowInspector.getGlobalWindowViews()

internal fun View.hasSecureFlag(): Boolean =
    ((layoutParams as? WindowManager.LayoutParams)?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE != 0

/**
 * The windows without FLAG_SECURE (described), when a parent or PIN screen shows in any window; null when all have it
 * or no parent UI shows. Reads the views and the semantics owners directly (never the test API, which would sync).
 */
internal fun insecureParentWindows(): String? {
    val windows = windowViews()
    if (windows.none { it.showsParentUi() }) return null
    val insecure = windows.filter { !it.hasSecureFlag() }
    return if (insecure.isEmpty()) null else insecure.joinToString { "${it.javaClass.simpleName}(${(it.layoutParams as? WindowManager.LayoutParams)?.title})" }
}

/** Whether a Compose root under this view shows a PIN or setup screen, or the parent area. */
internal fun View.showsParentUi(): Boolean {
    if (this is ViewRootForTest) {
        val stack = ArrayDeque<SemanticsNode>()
        stack.addLast(semanticsOwner.unmergedRootSemanticsNode)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            val tag = node.config.getOrNull(SemanticsProperties.TestTag)
            if (tag == ParentalTestTags.SCREEN || tag == ParentalTestTags.PARENT_AREA) return true
            node.children.forEach(stack::addLast)
        }
    }
    if (this is ViewGroup) for (i in 0 until childCount) if (getChildAt(i).showsParentUi()) return true
    return false
}
