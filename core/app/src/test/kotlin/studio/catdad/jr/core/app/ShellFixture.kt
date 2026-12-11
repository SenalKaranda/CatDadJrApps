package studio.catdad.jr.core.app

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ActivityScenario
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsTestTags
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGate
import studio.catdad.jr.core.features.FeatureGroup
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.presetDefaults
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import studio.catdad.jr.core.parentarea.AboutInfo
import studio.catdad.jr.core.parentarea.ParentAreaConfig
import studio.catdad.jr.core.parentarea.ParentAreaTags
import studio.catdad.jr.core.testing.FakeAndroidKeyStore
import studio.catdad.jr.core.testing.SecureWindowWatch
import studio.catdad.jr.core.testing.TestProcessLifecycle
import studio.catdad.jr.core.testing.awaitNoTag
import studio.catdad.jr.core.testing.awaitTag
import studio.catdad.jr.core.testing.awaitThat
import studio.catdad.jr.core.testing.pressTag
import studio.catdad.jr.core.testing.tagExists
import studio.catdad.jr.core.features.R as FeaturesR

/** The features of the shell's tests: the common ones and one of the app's own, off for the youngest. */
internal object ShellFeatures {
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

/**
 * An app's activity as the shell expects it: the spec, and [setShellContent] with a kid UI. The kid UI counts every
 * time it is composed, so a test can say "never" and not only "not on screen at the moments I looked".
 */
internal class ShellHostActivity : CatDadJrActivity() {
    override fun appSpec(): AppSpec {
        specsAsked++
        return AppSpec(fileName = "ShellTest", registry = ShellFeatures.registry)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (quietWindow) {
            // What a device does when a prompt comes back with a new activity: the system gives the focus straight to
            // the dialog, and this window reports nothing. Robolectric reports a focus gain for every resumed
            // activity, so the guard's listeners on this window are taken off again: what is left is what the
            // dialog asks for itself.
            val guard = studio.catdad.jr.core.designsystem.window.ExitKeys::class.java
            val observer = window.decorView.viewTreeObserver
            observer.removeOnWindowFocusChangeListener(ReflectionHelpers.getStaticField(guard, "focusListener"))
            observer.removeOnGlobalLayoutListener(ReflectionHelpers.getStaticField(guard, "layoutListener"))
        }
        val config = ParentAreaConfig(brand = AppBrand.SKETCHPAD, about = AboutInfo(appName = "Shell", version = "1.0", tagline = "A test"))
        setShellContent(config) { openParentArea ->
            SideEffect { kidCompositions++ }
            var taps by rememberSaveable { mutableIntStateOf(0) }
            Column(Modifier.testTag(KID)) {
                Button(onClick = openParentArea, modifier = Modifier.testTag(PARENT_BUTTON)) { Text("Grown-ups") }
                Button(onClick = { taps++ }, modifier = Modifier.testTag(TAP)) { Text("taps: $taps") }
                FeatureGate(ShellFeatures.Paint) { Text("paint", Modifier.testTag(PAINT)) }
            }
        }
    }

    companion object {
        const val KID: String = "shell:kid"
        const val PARENT_BUTTON: String = "shell:kid:parent"
        const val TAP: String = "shell:kid:tap"
        const val PAINT: String = "shell:kid:paint"

        @Volatile
        var kidCompositions: Int = 0

        /** The next instances' windows report no focus change and no layout to the exit-key guard (see [onCreate]). */
        @Volatile
        var quietWindow: Boolean = false

        @Volatile
        var specsAsked: Int = 0
    }
}

/**
 * The shell of one test: [ShellHostActivity] on the real composition root, driven through its UI. Every step asserts
 * the window watch (FLAG_SECURE on every window while PIN or parent UI shows).
 */
internal class ShellFixture(private val compose: ComposeTestRule) {
    private val context = RuntimeEnvironment.getApplication()
    private var process: TestProcessLifecycle? = null

    lateinit var scenario: ActivityScenario<ShellHostActivity>
        private set

    val app: CatDadJrApp get() = checkNotNull(CatDadJrApp.installed) { "no composition root" }

    /** Everything a test needs before the activity starts. */
    fun prepare() {
        ShellHostActivity.kidCompositions = 0
        ShellHostActivity.specsAsked = 0
        FakeAndroidKeyStore.install()
        process = TestProcessLifecycle.install(context)
        SecureWindowWatch.start(PARENT_TAGS)
        SecureWindowWatch.watch(compose)
        val host = ActivityInfo().apply {
            name = ShellHostActivity::class.java.name
            packageName = context.packageName
        }
        shadowOf(context.packageManager).addOrUpdateActivity(host)
    }

    fun launch() {
        scenario = ActivityScenario.launch(ShellHostActivity::class.java)
    }

    fun start() {
        prepare()
        launch()
    }

    /** Process death: the activity and the composition root go, what is on disk stays. */
    fun kill() {
        if (::scenario.isInitialized) scenario.close()
        val root = CatDadJrApp.installed ?: return
        val job = root.shutDownForTest()
        for (i in 0 until 500) {
            if (job.children.none()) return
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        error("the composition root did not shut down")
    }

    fun close() {
        try {
            SecureWindowWatch.assertSecure()
        } finally {
            try {
                kill()
            } finally {
                process?.close()
            }
        }
    }

    fun press(tag: String) = compose.pressTag(tag)

    fun await(tag: String) = compose.awaitTag(tag)

    fun awaitGone(tag: String) = compose.awaitNoTag(tag)

    fun awaitThat(what: String, condition: () -> Boolean) = compose.awaitThat(what, condition = condition)

    fun shows(tag: String): Boolean = compose.tagExists(tag)

    fun typePin(pin: String = PIN) {
        for (c in pin) press(ParentalTestTags.key(c))
        press(ParentalTestTags.KEY_OK)
    }

    /** First-run steps 0–3. Ends on the age band. */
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

    /** The whole first run, to the kid UI. */
    fun firstRun() {
        setUpPin()
        press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        await(ShellHostActivity.KID)
    }

    fun openParentArea() {
        press(ShellHostActivity.PARENT_BUTTON)
        await(ParentalTestTags.KEY_OK)
        typePin()
        await(ParentAreaTags.SCAFFOLD)
    }

    companion object {
        const val PIN: String = "2580"
        const val PHONE: String = "w411dp-h891dp-port"

        val PARENT_TAGS: Set<String> = ParentAreaTags.PARENT_UI +
            setOf(ParentalTestTags.SCREEN, ParentalTestTags.PARENT_AREA, DiagnosticsTestTags.SCREEN, DiagnosticsTestTags.DIALOG)
    }
}
