package studio.catdad.jr.core.parentarea

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import studio.catdad.jr.core.designsystem.settings.InMemoryLookStore
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.CatDadJrTheme
import studio.catdad.jr.core.diagnostics.Diagnostics
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsTestTags
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureFlagsStore
import studio.catdad.jr.core.features.FeatureGroup
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.ProvideFeatures
import studio.catdad.jr.core.features.presetDefaults
import studio.catdad.jr.core.parental.ParentalControls
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.ui.ParentGateHost
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import studio.catdad.jr.core.parentarea.firstrun.FinishSetupScreen
import studio.catdad.jr.core.parentarea.firstrun.FirstRunScreen
import studio.catdad.jr.core.parentarea.firstrun.FirstRunSteps
import studio.catdad.jr.core.parentarea.firstrun.SetupState
import studio.catdad.jr.core.parentarea.firstrun.SetupStore
import studio.catdad.jr.core.speech.SpeechAvailability
import studio.catdad.jr.core.speech.SpeechEngine
import studio.catdad.jr.core.speech.SpeechOutcome
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.QuarantineStore
import studio.catdad.jr.core.testing.FakeAndroidKeyStore
import studio.catdad.jr.core.testing.SecureWindowWatch
import studio.catdad.jr.core.testing.TestProcessLifecycle
import studio.catdad.jr.core.testing.awaitNoTag
import studio.catdad.jr.core.testing.awaitTag
import studio.catdad.jr.core.testing.awaitTextAt
import studio.catdad.jr.core.testing.awaitThat
import studio.catdad.jr.core.testing.pressTag
import studio.catdad.jr.core.testing.tagExists
import studio.catdad.jr.core.features.R as FeaturesR

/** The activity of these tests: it shows what the fixture gave it, again after it was created anew. */
internal class HostActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { content() }
    }

    /** With [refuseStarts], the system refuses to start anything from here (a restricted profile does). */
    override fun startActivity(intent: Intent?) {
        if (refuseStarts) throw SecurityException("not allowed to start $intent")
        super.startActivity(intent)
    }

    companion object {
        var content: @Composable () -> Unit = {}
        var refuseStarts: Boolean = false
    }
}

/** The features of these tests: the common "Look and sound" switches, sharing, and one of the app's own. */
internal object TestFeatures {
    private val Fun = FeatureGroup("test.fun", FeaturesR.string.features_group_creations, order = 400)

    val Paint = FeatureKey(
        id = "test.paint",
        title = FeaturesR.string.features_common_delete_title,
        description = FeaturesR.string.features_common_delete_description,
        group = Fun,
        defaults = presetDefaults(little = false, growing = true, bigKid = true),
    )

    val registry: FeatureRegistry = FeatureRegistry.build {
        for (key in CommonFeatures.all) common(key)
        feature(Paint)
    }
}

/** A speech engine that says what the test tells it to and counts the checks. */
internal class FakeSpeech : SpeechEngine {
    val state = MutableStateFlow(SpeechAvailability.Unknown)
    var checks = 0

    override val availability: StateFlow<SpeechAvailability> get() = state

    override fun speakLabel(text: String): Boolean = false

    override fun echoLetter(letter: Char, flag: FeatureKey): Boolean = false

    override fun readAloud(text: String, flag: FeatureKey, onWord: (IntRange) -> Unit, onDone: (SpeechOutcome) -> Unit): Boolean = false

    override fun stop() = Unit

    override fun setRate(rate: Float): Float = rate

    override fun checkAvailability() {
        checks++
    }
}

/**
 * The parent area and the first run of one UI test, on the real things they work on: the real parental controls (the
 * public `create`: the real PIN stretching, the real `AndroidKeyStorePepper` on `:core:testing`'s stand-in key store,
 * the process's own lifecycle), the real feature store and setup marker, the real diagnostics. Only the look store
 * (in memory) and the speech engine are stand-ins.
 *
 * [Host] is a small shell around them, as `:core:app` builds it: no session can start any other way than through the
 * PIN screens, so a test enters the parent area the way a parent does ([firstRun], [openParentArea]).
 *
 * Every step asserts the window watch: while PIN or parent UI shows, every window of the process has FLAG_SECURE.
 */
internal class ParentAreaFixture(private val compose: ComposeTestRule) {
    private val context = RuntimeEnvironment.getApplication()
    private var process: TestProcessLifecycle? = null

    lateinit var scenario: ActivityScenario<HostActivity>
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val previousCrashHandler = Thread.getDefaultUncaughtExceptionHandler()

    /** Why each parent session ended, in order. */
    val ended = ArrayList<SessionEndReason>()

    val flags = FeatureFlagsStore.create(context, TestFeatures.registry, scope, Dispatchers.IO)
    val look = InMemoryLookStore()
    val speech = FakeSpeech()
    private val quarantine = QuarantineStore.create(context, Dispatchers.IO)
    val diagnostics: Diagnostics = Diagnostics.install(context, AtomicFiles(Dispatchers.IO, quarantine), quarantine, Dispatchers.IO)
    val controls: ParentalControls

    init {
        FakeAndroidKeyStore.install()
        controls = ParentalControls.create(
            context = context,
            scope = scope,
            ioDispatcher = Dispatchers.IO,
            computeDispatcher = Dispatchers.Default,
            // As the composition root wires it (docs/build/README.md §3.5).
            onSessionEnded = { reason ->
                ended += reason
                scope.launch(start = CoroutineStart.UNDISPATCHED) { flags.applyPendingChanges() }
            },
        )
    }

    val setup = SetupStore.create(context, scope, Dispatchers.IO)
    val services = ParentAreaServices(controls, flags, look, speech, diagnostics, setup)

    /** What the app's slots recorded. */
    var deleted = 0
    var appStepShown = 0

    fun config(
        creations: Boolean = true,
        appSection: Boolean = true,
        firstRunStep: Boolean = false,
    ): ParentAreaConfig = ParentAreaConfig(
        brand = AppBrand.SKETCHPAD,
        about = AboutInfo(appName = "Test App", version = "1.2.3", tagline = "A test"),
        creations = if (creations) {
            {
                Text("creations slot", Modifier.testTag(CREATIONS_SLOT))
                DeleteAllButton(label = "Delete everything", confirmTitle = "Delete everything?", confirmText = "It is gone for good.") { deleted++ }
            }
        } else {
            null
        },
        appSection = if (appSection) ParentAppSection("App things", "The app's own") { Text("app slot", Modifier.testTag(APP_SLOT)) } else null,
        featurePreview = { key -> if (key == TestFeatures.Paint) Text("preview", Modifier.testTag(PREVIEW)) },
        firstRunStep = if (firstRunStep) {
            { onDone ->
                appStepShown++
                androidx.compose.material3.Button(onClick = onDone, modifier = Modifier.testTag(APP_STEP_DONE)) { Text("Finish") }
            }
        } else {
            null
        },
    )

    /** The shell of these tests: the first run, the parent area, or a stand-in for the kid UI. */
    @Composable
    fun Host(config: ParentAreaConfig) {
        ProvideFeatures(flags) {
            val lookSettings by look.settings.collectAsState()
            CatDadJrTheme(config.brand, lookSettings) {
                val pin by controls.status.collectAsState()
                val state by setup.state.collectAsState()
                val session by controls.session.isActive.collectAsState()
                val progress = services.firstRun
                Box(Modifier.fillMaxSize()) {
                    when {
                        pin == PinStatus.Loading || state == SetupState.Loading -> Unit
                        progress.pinFlow || pin == PinStatus.Unset -> FirstRunScreen(services, config)
                        state != SetupState.Complete || (session && progress.finishing) ->
                            if (session) FirstRunSteps(services, config) else FinishSetupScreen(config, onEnterPin = ::open)
                        session -> ParentAreaScreen(services, config)
                        else -> Text("kid", Modifier.testTag(KID))
                    }
                }
                ParentGateHost(controls, config.brand)
            }
        }
    }

    private val uiScope = CoroutineScope(scope.coroutineContext + Dispatchers.Main)

    /** The parent button's action. */
    fun open() {
        uiScope.launch { controls.openParentArea() }
    }

    /** Shows [Host] with [config] in an activity of its own (a new one after `scenario.recreate()` shows it again). */
    fun start(config: ParentAreaConfig = config()) {
        process = TestProcessLifecycle.install(context)
        SecureWindowWatch.start(PARENT_TAGS)
        SecureWindowWatch.watch(compose)
        val host = ActivityInfo().apply {
            name = HostActivity::class.java.name
            packageName = context.packageName
        }
        shadowOf(context.packageManager).addOrUpdateActivity(host)
        HostActivity.content = { Host(config) }
        scenario = ActivityScenario.launch(HostActivity::class.java)
    }

    fun close() {
        try {
            SecureWindowWatch.assertSecure()
        } finally {
            if (::scenario.isInitialized) scenario.close()
            HostActivity.content = {}
            HostActivity.refuseStarts = false
            controls.session.end(SessionEndReason.Done)
            Thread.setDefaultUncaughtExceptionHandler(previousCrashHandler)
            process?.close()
            val job = scope.coroutineContext[kotlinx.coroutines.Job]!!
            scope.cancel()
            for (i in 0 until 500) {
                if (job.children.none()) break
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
        }
    }

    fun moveTo(state: Lifecycle.State) {
        scenario.moveToState(state)
        shadowOf(Looper.getMainLooper()).idle()
    }

    // Steps.

    fun press(tag: String) = compose.pressTag(tag)

    fun await(tag: String) = compose.awaitTag(tag)

    fun awaitGone(tag: String) = compose.awaitNoTag(tag)

    fun awaitThat(what: String, condition: () -> Boolean) = compose.awaitThat(what, condition = condition)

    fun shows(tag: String, unmerged: Boolean = false): Boolean = compose.tagExists(tag, unmerged)

    fun typePin(pin: String = PIN) {
        for (c in pin) press(ParentalTestTags.key(c))
        press(ParentalTestTags.KEY_OK)
    }

    /** A PIN that is not the right one: waits for the pad's answer, so that the next step types into a ready pad. */
    fun typeWrongPin(pin: String = "1111") {
        typePin(pin)
        compose.awaitTextAt(ParentalTestTags.MESSAGE)
    }

    /** First-run steps 0–3. Ends on the age band, inside the setup's parent session. */
    fun setUpPin(pin: String = PIN) {
        await(ParentAreaTags.FIRST_RUN_INTRO)
        press(ParentAreaTags.FIRST_RUN_CONTINUE)
        await(ParentalTestTags.PRIMARY)
        press(ParentalTestTags.PRIMARY)
        await(ParentalTestTags.KEY_OK)
        typePin(pin)
        awaitThat("the PIN is asked again") { shows(ParentalTestTags.KEY_OK) }
        typePin(pin)
        await(ParentalTestTags.RECOVERY_CODE)
        press(ParentalTestTags.CODE_WRITTEN)
        press(ParentalTestTags.PRIMARY)
        await(ParentAreaTags.FIRST_RUN_AGE)
    }

    /** The whole first run (no app step), ending in the kid stand-in. */
    fun firstRun() {
        setUpPin()
        press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        await(KID)
    }

    /** The parent button and the PIN. Ends in the parent area. */
    fun openParentArea(pin: String = PIN) {
        open()
        await(ParentalTestTags.KEY_OK)
        typePin(pin)
        await(ParentAreaTags.SCAFFOLD)
    }

    /** A fresh install to the parent area, in one go. */
    fun enterParentArea() {
        firstRun()
        openParentArea()
    }

    fun openSection(section: ParentSection) {
        press(ParentAreaTags.section(section.id))
        await(ParentAreaTags.content(section.id))
    }

    /** The intent of the next activity something started, if any (and takes it off the list). */
    fun nextStartedActivity(): Intent? = shadowOf(context).nextStartedActivity

    companion object {
        const val PIN: String = "2580"
        const val KID: String = "test:kid"
        const val CREATIONS_SLOT: String = "test:creations"
        const val APP_SLOT: String = "test:app"
        const val PREVIEW: String = "test:preview"
        const val APP_STEP_DONE: String = "test:app_step:done"

        const val PHONE: String = "w411dp-h891dp-port"
        const val PHONE_LANDSCAPE: String = "w891dp-h411dp-land"
        const val TABLET: String = "w1280dp-h800dp-land"

        val PARENT_TAGS: Set<String> = ParentAreaTags.PARENT_UI +
            setOf(ParentalTestTags.SCREEN, ParentalTestTags.PARENT_AREA, DiagnosticsTestTags.SCREEN, DiagnosticsTestTags.DIALOG)
    }
}
