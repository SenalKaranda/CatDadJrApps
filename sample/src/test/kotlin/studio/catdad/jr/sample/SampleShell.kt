package studio.catdad.jr.sample

import android.content.Intent
import android.os.Looper
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.IdlingResource
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ActivityScenario
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import studio.catdad.jr.core.app.CatDadJrApp
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsTestTags
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeaturesSectionTags
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import studio.catdad.jr.core.parentarea.ParentAreaTags
import studio.catdad.jr.core.parentarea.ParentSection
import studio.catdad.jr.core.parentarea.firstrun.SetupState
import studio.catdad.jr.core.testing.FakeAndroidKeyStore
import studio.catdad.jr.core.testing.SecureWindowWatch
import studio.catdad.jr.core.testing.TestProcessLifecycle
import studio.catdad.jr.core.testing.awaitNoTag
import studio.catdad.jr.core.testing.awaitTag
import studio.catdad.jr.core.testing.awaitTextAt
import studio.catdad.jr.core.testing.awaitThat
import studio.catdad.jr.core.testing.pressTag
import studio.catdad.jr.core.testing.tagExists

/**
 * The proof app as a test drives it (WP-C08): the **real** `MainActivity` on the real composition root
 * ([CatDadJrApp]: the real stores on real IO threads, the real PIN stretching, the real `AndroidKeyStorePepper` on
 * `:core:testing`'s stand-in key store), through its UI only.
 *
 * Two watches run at every point a step waits for the UI, and every step asserts them:
 * - **windows** ([SecureWindowWatch]): while any PIN or parent screen shows, every window of the process has
 *   FLAG_SECURE (the walk), and none was added or changed without it in between (the hook);
 * - **the kid UI** ([kidUiSeenTooEarly]): the kid home is on screen only while a PIN is set, the first run is finished
 *   and no parent session runs.
 */
internal class SampleShell(private val compose: ComposeTestRule) {
    lateinit var scenario: ActivityScenario<MainActivity>
        private set

    val app: CatDadJrApp get() = checkNotNull(CatDadJrApp.installed) { "no composition root" }

    /** What the kid watch saw: the state in which the kid home was on screen although it must not be. */
    @Volatile
    private var kidUiSeenTooEarly: String? = null

    private val kidWatch = object : IdlingResource {
        override val isIdleNow: Boolean
            get() {
                if (kidUiSeenTooEarly == null) kidUiSeenTooEarly = kidUiOutOfPlace()
                return true
            }
    }

    private fun kidUiOutOfPlace(): String? {
        val root = CatDadJrApp.installed ?: return null
        if (!SecureWindowWatch.anyShown(KID_TAGS)) return null
        val pin = root.controls.status.value
        val setup = root.setup.state.value
        val session = root.controls.session.isActive.value
        return if (pin == PinStatus.Set && setup == SetupState.Complete && !session) null else "pin=$pin setup=$setup session=$session"
    }

    private var process: TestProcessLifecycle? = null

    fun start() {
        FakeAndroidKeyStore.install()
        process = TestProcessLifecycle.install(RuntimeEnvironment.getApplication())
        SecureWindowWatch.start(PARENT_TAGS)
        SecureWindowWatch.watch(compose)
        compose.registerIdlingResource(kidWatch)
        launch()
    }

    fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    /** Both watches, now. */
    fun assertWatches() {
        SecureWindowWatch.assertSecure()
        (kidUiSeenTooEarly ?: kidUiOutOfPlace())?.let { throw AssertionError("the kid UI was on screen while $it") }
    }

    /**
     * Process death: the activity goes, and the composition root with everything in memory (the session, where the
     * first run was, the stickers). What is on disk stays; the next [launch] starts from it.
     */
    fun kill() {
        scenario.close()
        val root = CatDadJrApp.installed ?: return
        val job = root.shutDownForTest()
        // The stores release their files when the scope's children are done; main-looper coroutines need the looper.
        repeat(500) {
            if (job.isCompleted || job.children.none()) return
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        error("the composition root did not shut down")
    }

    fun close() {
        try {
            assertWatches()
        } finally {
            try {
                kill()
            } finally {
                process?.close()
            }
        }
    }

    // Steps. Each asserts the window watch (the shared steps do) and the kid watch.

    fun press(tag: String) = step { compose.pressTag(tag) }

    fun await(tag: String) = step { compose.awaitTag(tag) }

    fun awaitGone(tag: String) = step { compose.awaitNoTag(tag) }

    fun awaitThat(what: String, condition: () -> Boolean) = step { compose.awaitThat(what, condition = condition) }

    /** One step and both watches; a step that fails says where the app was. */
    private fun step(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            throw AssertionError("${e.message}\nThe app: ${describe()}", e)
        }
        assertWatches()
    }

    /** Where the app is: what the route is decided from, and which of the known screens show. No user data. */
    fun describe(): String {
        val root = CatDadJrApp.installed ?: return "no composition root"
        val screens = (PARENT_TAGS + KID_TAGS + SCREEN_TAGS).filter { SecureWindowWatch.anyShown(setOf(it)) }
        return "pin=${root.controls.status.value} setup=${root.setup.state.value} session=${root.controls.session.isActive.value} " +
            "pinFlow=${root.services.firstRun.pinFlow} finishing=${root.services.firstRun.finishing} " +
            "process=${ProcessLifecycleOwner.get().lifecycle.currentState} shows=$screens"
    }

    fun shows(tag: String): Boolean = compose.tagExists(tag)

    fun typePin(pin: String = PIN) {
        for (c in pin) press(ParentalTestTags.key(c))
        press(ParentalTestTags.KEY_OK)
    }

    /** A PIN that is not the right one: waits for the pad's answer, so that the next step types into a ready pad. */
    fun typeWrongPin(pin: String = "1111") {
        typePin(pin)
        step { compose.awaitTextAt(ParentalTestTags.MESSAGE) }
    }

    /** First-run steps 0–3: the welcome, the PIN twice, the recovery code. Ends on the age band (step 4). */
    fun setUpPin(pin: String = PIN) {
        await(ParentAreaTags.FIRST_RUN_INTRO)
        press(ParentAreaTags.FIRST_RUN_CONTINUE)
        await(ParentalTestTags.PRIMARY)
        press(ParentalTestTags.PRIMARY)
        await(ParentalTestTags.KEY_OK)
        typePin(pin)
        awaitThat("the PIN is asked again") { !shows(ParentalTestTags.RECOVERY_CODE) && shows(ParentalTestTags.KEY_OK) }
        typePin(pin)
        await(ParentalTestTags.RECOVERY_CODE)
        press(ParentalTestTags.CODE_WRITTEN)
        press(ParentalTestTags.PRIMARY)
        await(ParentAreaTags.FIRST_RUN_AGE)
    }

    /** First-run steps 4–5: the age band, then the sample's own step. Ends in the kid home. */
    fun finishSetup(preset: AgePreset = AgePreset.GROWING) {
        await(ParentAreaTags.FIRST_RUN_AGE)
        press(ParentAreaTags.preset(preset.name))
        press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        await(SampleTags.FIRST_RUN_STEP)
        press(SampleTags.FIRST_RUN_STEP_DONE)
        await(SampleTags.HOME)
    }

    /** The whole first run, from a fresh install to the kid home. */
    fun firstRun(preset: AgePreset = AgePreset.GROWING, pin: String = PIN) {
        setUpPin(pin)
        finishSetup(preset)
    }

    /**
     * The parent button, as a screen reader activates it (the two-second hold is the kit's own test), then the PIN.
     * Ends in the parent area's section list (or, at 840 dp and wider, beside the first section).
     */
    fun openParentArea(pin: String = PIN) {
        holdParentButton()
        await(ParentalTestTags.KEY_OK)
        typePin(pin)
        await(ParentAreaTags.SCAFFOLD)
    }

    fun holdParentButton() {
        compose.onNodeWithTag(SampleTags.PARENT_BUTTON).performSemanticsAction(SemanticsActions.OnClick)
        assertWatches()
    }

    fun openSection(section: ParentSection) {
        press(ParentAreaTags.section(section.id))
        await(ParentAreaTags.content(section.id))
    }

    /** Flips the switch of [key] in the Features section (open it first). */
    fun toggleFeature(key: FeatureKey) = press(FeaturesSectionTags.row(key))

    fun done() {
        press(ParentAreaTags.DONE)
        await(SampleTags.HOME)
    }

    fun activityIsSecure(): Boolean {
        var secure = false
        scenario.onActivity { secure = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0 }
        return secure
    }

    /** The intent of the next activity the app started, if any (and takes it off the list). */
    fun nextStartedActivity(): Intent? = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity

    fun moveTo(state: Lifecycle.State) {
        scenario.moveToState(state)
        shadowOf(Looper.getMainLooper()).idle()
    }

    companion object {
        const val PIN: String = "2580"

        /** Phone and tablet, both ways up (00-shared-platform §2.1). */
        const val PHONE_PORTRAIT: String = "w411dp-h891dp-port"
        const val PHONE_LANDSCAPE: String = "w891dp-h411dp-land"
        const val TABLET_PORTRAIT: String = "w800dp-h1280dp-port"
        const val TABLET_LANDSCAPE: String = "w1280dp-h800dp-land"

        /** Every tag that marks PIN or parent UI: all windows must be FLAG_SECURE while one shows. */
        val PARENT_TAGS: Set<String> = ParentAreaTags.PARENT_UI +
            setOf(ParentalTestTags.SCREEN, ParentalTestTags.PARENT_AREA, DiagnosticsTestTags.SCREEN, DiagnosticsTestTags.DIALOG)

        /** More tags that say where the app is, for [describe]. */
        private val SCREEN_TAGS: Set<String> = setOf(
            ParentAreaTags.FIRST_RUN_RESUME, ParentalTestTags.KEY_OK, ParentalTestTags.RECOVERY_CODE, ParentalTestTags.PRIMARY,
            ParentalTestTags.MESSAGE, SampleTags.FIRST_RUN_STEP, "shell:loading",
        )

        /** Every tag that only kid UI has. */
        val KID_TAGS: Set<String> = setOf(SampleTags.HOME, SampleTags.CANVAS, SampleTags.PARENT_BUTTON)
    }
}
