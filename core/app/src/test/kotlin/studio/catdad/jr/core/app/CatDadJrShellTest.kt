package studio.catdad.jr.core.app

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.settings.setMuted
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeaturesSectionTags
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import studio.catdad.jr.core.parentarea.ParentAreaTags
import studio.catdad.jr.core.parentarea.ParentSection
import studio.catdad.jr.core.parentarea.firstrun.SetupState
import studio.catdad.jr.core.storage.share.ShareCache
import studio.catdad.jr.core.testing.CompiledClasses
import java.io.File
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference
import studio.catdad.jr.core.testing.SecureWindowWatch

/**
 * The app shell on an activity as an app writes it (00-shared-platform §2.1, §4, §6.2, §13 WP-C08;
 * docs/build/README.md §3.5 REQUIRED, §3.8): one composition root per process, made before anything else; the kid UI
 * **never composed** before the first run is finished, nor while the parent area is open; its state kept across a visit
 * to the parent area; a change made there applied when the parent leaves; the window's guards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = ShellFixture.PHONE)
class CatDadJrShellTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var shell: ShellFixture

    @Before
    fun setUp() {
        shell = ShellFixture(compose)
    }

    @After
    fun tearDown() {
        shell.close()
    }

    private val kidCompositions: Int get() = ShellHostActivity.kidCompositions

    @Test
    fun `the kid UI is never composed before the first run is finished`() {
        shell.start()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertEquals(PinStatus.Unset, shell.app.controls.status.value)
        assertEquals(0, kidCompositions)
        shell.press(ParentAreaTags.FIRST_RUN_CONTINUE)
        shell.await(ParentalTestTags.PRIMARY)
        // "Not now" and a new activity lead back to the welcome.
        shell.press(ParentalTestTags.SECONDARY)
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        shell.scenario.recreate()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertEquals(0, kidCompositions)
        shell.setUpPin()
        assertEquals(PinStatus.Set, shell.app.controls.status.value)
        assertEquals("a PIN alone is not a finished first run", 0, kidCompositions)
        shell.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        shell.await(ShellHostActivity.KID)
        assertTrue(kidCompositions > 0)
        assertEquals(SetupState.Complete, shell.app.setup.state.value)
    }

    @Test
    fun `nor after process death half-way, until a parent has finished it`() {
        shell.start()
        shell.setUpPin()
        shell.kill()
        shell.launch()
        shell.await(ParentAreaTags.FIRST_RUN_RESUME)
        assertEquals(0, kidCompositions)
        shell.press(ParentAreaTags.FIRST_RUN_RESUME_BUTTON)
        shell.await(ParentalTestTags.KEY_OK)
        shell.typePin()
        shell.await(ParentAreaTags.FIRST_RUN_AGE)
        assertEquals(0, kidCompositions)
        shell.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        shell.await(ShellHostActivity.KID)
    }

    @Test
    fun `a second instance of the activity shows what the first shows`() {
        // docs/build/README.md §3.8: what is on screen is the process's state, not an activity's. (Which state shows
        // what is ShellRouteTest's truth table.)
        shell.start()
        shell.firstRun()
        val root = shell.app
        val before = kidCompositions
        ActivityScenario.launch(ShellHostActivity::class.java).use { second ->
            shell.awaitThat("the second instance composes the kid UI") { kidCompositions > before }
            second.onActivity { assertSame("one composition root for both", root, it.app) }
            assertFalse("the first run is finished for every instance", shell.shows(ParentAreaTags.FIRST_RUN_INTRO))
            assertEquals(SetupState.Complete, root.setup.state.value)
            assertFalse("no parent session, so no parent area in either", root.controls.session.isActive.value)
            assertFalse(shell.shows(ParentAreaTags.SCAFFOLD))
        }
    }

    @Test
    fun `a second instance beside parent UI has a secure window from the start, and kid UI loses the flag again`() {
        // The window reaches the window manager before its content is composed: the activity holds FLAG_SECURE from
        // onCreate until the first traversal (secureUntilFirstLayout). The window watch of this class sees every
        // window as it is added.
        shell.start()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        ActivityScenario.launch(ShellHostActivity::class.java).use { second ->
            compose.waitForIdle()
            second.onActivity { assertTrue("the first run shows: secure", it.window.attributes.flags and FLAG_SECURE != 0) }
            SecureWindowWatch.assertSecure()
        }
        shell.firstRun()
        ActivityScenario.launch(ShellHostActivity::class.java).use { second ->
            val before = kidCompositions
            shell.awaitThat("the kid UI in a new instance") { kidCompositions > before || shell.shows(ShellHostActivity.KID) }
            compose.waitForIdle()
            second.onActivity { assertEquals("kid UI: the flag is gone after the first frame", 0, it.window.attributes.flags and FLAG_SECURE) }
        }
    }

    @Test
    fun `nothing is shown while the stores are read`() {
        shell.prepare()
        // The root with file IO that does not run yet: everything stays "loading".
        val gate = java.util.concurrent.CountDownLatch(1)
        val slowIo = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(4).let { real ->
            object : kotlinx.coroutines.CoroutineDispatcher() {
                override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                    real.dispatch(context, Runnable { gate.await(); block.run() })
                }
            }
        }
        CatDadJrApp.install(RuntimeEnvironment.getApplication(), io = slowIo) { AppSpec("ShellTest", ShellFeatures.registry) }
        shell.launch()
        compose.waitForIdle()
        assertEquals(0, kidCompositions)
        assertFalse(shell.shows(ParentAreaTags.FIRST_RUN_INTRO))
        assertFalse(shell.shows(ShellHostActivity.KID))
        assertTrue("a blank screen meanwhile", shell.shows(ShellTestTags.LOADING))
        gate.countDown()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertEquals(0, kidCompositions)
    }

    @Test
    fun `the parent area replaces the kid UI, whose state is there again afterwards, with the parent's change`() {
        shell.start()
        shell.firstRun()
        assertFalse("off for the youngest", shell.shows(ShellHostActivity.PAINT))
        repeat(3) { shell.press(ShellHostActivity.TAP) }
        compose.onNodeWithTag(ShellHostActivity.TAP).assertTextEquals("taps: 3")

        shell.openParentArea()
        assertFalse("the kid UI is not under the parent area", shell.shows(ShellHostActivity.KID))
        val before = kidCompositions
        shell.press(ParentAreaTags.section(ParentSection.Features.id))
        shell.press(FeaturesSectionTags.row(ShellFeatures.Paint))
        shell.awaitThat("stored") { shell.app.flags.state.value[ShellFeatures.Paint] }
        assertFalse("not applied while the parent area is open", shell.app.flags.applied.value[ShellFeatures.Paint])
        assertEquals("and the kid UI is not composed behind it", before, kidCompositions)

        shell.press(ParentAreaTags.DONE)
        shell.await(ShellHostActivity.KID)
        shell.await(ShellHostActivity.PAINT)
        compose.onNodeWithTag(ShellHostActivity.TAP).assertTextEquals("taps: 3")
    }

    @Test
    fun `however the parent session ends, the root applies the parent's changes`() {
        shell.start()
        shell.firstRun()
        val applied = { shell.app.flags.applied.value[ShellFeatures.Paint] }
        var expected = applied()
        val exits: List<Pair<String, () -> Unit>> = listOf(
            "Done" to { shell.press(ParentAreaTags.DONE) },
            "back on the list" to {
                shell.press(ParentAreaTags.UP)
                shell.await(ParentAreaTags.SECTION_LIST)
                shell.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            },
            "the screen turns off" to {
                RuntimeEnvironment.getApplication().sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
                shadowOf(Looper.getMainLooper()).idle()
            },
            "two minutes without a touch" to { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(121)) },
            "the app goes to the background" to {
                shell.scenario.moveToState(Lifecycle.State.CREATED)
                shell.scenario.moveToState(Lifecycle.State.RESUMED)
            },
        )
        for ((name, exit) in exits) {
            shell.openParentArea()
            shell.press(ParentAreaTags.section(ParentSection.Features.id))
            shell.press(FeaturesSectionTags.row(ShellFeatures.Paint))
            expected = !expected
            shell.awaitThat("$name: stored") { shell.app.flags.state.value[ShellFeatures.Paint] == expected }
            assertEquals("$name: not applied before the exit", !expected, applied())
            exit()
            shell.awaitThat("$name: the session has ended") { !shell.app.controls.session.isActive.value }
            shell.awaitThat("$name: the change is applied") { applied() == expected }
            shell.await(ShellHostActivity.KID)
            assertEquals("$name: and shows in the kid UI", expected, shell.shows(ShellHostActivity.PAINT))
        }
    }

    @Test
    fun `one composition root per process, made before the activity's own onCreate`() {
        shell.start()
        val root = shell.app
        var same = false
        shell.scenario.onActivity { same = it.app === root }
        assertTrue(same)
        assertEquals(1, ShellHostActivity.specsAsked)
        // Installing again gives the same root and does not ask for the spec.
        assertSame(root, CatDadJrApp.install(RuntimeEnvironment.getApplication()) { error("asked again") })
        shell.scenario.recreate()
        shell.scenario.onActivity { same = it.app === root }
        assertTrue("a new activity gets the same root", same)
        assertEquals(1, ShellHostActivity.specsAsked)
        // Diagnostics first: its crash handler is the process's.
        assertEquals("CrashHandler", Thread.getDefaultUncaughtExceptionHandler()!!.javaClass.simpleName)

        shell.kill()
        assertNull(CatDadJrApp.installed)
        assertFalse("the crash handler is put back", Thread.getDefaultUncaughtExceptionHandler()?.javaClass?.simpleName == "CrashHandler")
        shell.launch()
        assertNotSame(root, shell.app)
        assertEquals(2, ShellHostActivity.specsAsked)
    }

    @Test
    fun `the root is made on the main thread only`() {
        shell.prepare()
        val failure = AtomicReference<Throwable?>()
        val thread = Thread {
            try {
                CatDadJrApp.install(RuntimeEnvironment.getApplication()) { AppSpec("ShellTest", ShellFeatures.registry) }
            } catch (e: Throwable) {
                failure.set(e)
            }
        }
        thread.start()
        thread.join()
        assertTrue("${failure.get()}", failure.get() is IllegalStateException)
        assertNull(CatDadJrApp.installed)
    }

    @Test
    fun `a cold start empties the share cache`() {
        shell.prepare()
        val stale = File(File(RuntimeEnvironment.getApplication().cacheDir, ShareCache.DIRECTORY_NAME), "left-over/picture.png")
        stale.parentFile!!.mkdirs()
        stale.writeBytes(byteArrayOf(1, 2, 3))
        shell.launch()
        shell.awaitThat("the export of the last run is gone") { !stale.exists() }
    }

    @Test
    fun `a PIN prompt that comes back with a new activity is guarded although no window changed its focus`() {
        // The rotation while the prompt shows (review M1): the gate keeps its request, the new activity composes the
        // prompt's dialog in its first traversal, and the system gives the focus straight to that dialog. The
        // activity's window never gains or loses it, so nothing but the dialog itself can ask for the guard.
        shell.start()
        shell.firstRun()
        shell.press(ShellHostActivity.PARENT_BUTTON)
        shell.await(ParentalTestTags.KEY_OK)
        ShellHostActivity.quietWindow = true
        try {
            shell.scenario.recreate()
        } finally {
            ShellHostActivity.quietWindow = false
        }
        shell.await(ParentalTestTags.KEY_OK)
        shell.scenario.onActivity { activity ->
            val prompt = WindowInspector.getGlobalWindowViews().single { it !== activity.window.decorView && it.isAttachedToWindow }
            assertTrue("the prompt's own window is guarded", ExitKeys.isGuarded(prompt))
            // The focus goes to the dialog and to nothing else.
            KeyPipeline.reportFocus(prompt, hasFocus = true)
            val named = listOf(KeyEvent.KEYCODE_CALL, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SEARCH)
            for (code in named + ExitKeys.KEY_CODES) {
                assertTrue("$code down", KeyPipeline.consumes(prompt, KeyEvent(KeyEvent.ACTION_DOWN, code)))
                assertTrue("$code up", KeyPipeline.consumes(prompt, KeyEvent(KeyEvent.ACTION_UP, code)))
            }
        }
        shell.press(ParentalTestTags.NAV_BACK)
        shell.awaitGone(ParentalTestTags.KEY_OK)
    }

    @Test
    fun `the window has no autofill and consumes the keys that would leave the app`() {
        shell.start()
        shell.scenario.onActivity { activity ->
            val root = activity.window.decorView
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, root.importantForAutofill)
            assertTrue(ExitKeys.isGuarded(root))
            for (code in ExitKeys.KEY_CODES) {
                assertTrue("$code", activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)))
                assertTrue("$code", activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)))
            }
            assertFalse(activity.onSearchRequested())
        }
    }

    /** A text-to-speech engine of the system image, as the package manager lists one (`:core:speech` takes no other). */
    private fun installSystemSpeechEngine() {
        val packages = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        val name = "com.example.tts"
        val application = ApplicationInfo().apply {
            packageName = name
            flags = ApplicationInfo.FLAG_SYSTEM
        }
        packages.installPackage(
            PackageInfo().apply {
                packageName = name
                applicationInfo = application
                lastUpdateTime = 100
                longVersionCode = 1
            },
        )
        val component = ComponentName(name, "$name.TtsService")
        packages.addServiceIfNotPresent(component).applicationInfo = application
        packages.addIntentFilterForService(
            component,
            IntentFilter(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE).apply { addCategory(Intent.CATEGORY_DEFAULT) },
        )
    }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `automatic speech obeys the sound switch and the kid mute of this root`() {
        // 00 §5.4, docs/build/README.md §3.7: the root gives its KidSounds to the speech engine as the gate.
        installSystemSpeechEngine()
        shell.start()
        shell.firstRun()
        val app = shell.app
        fun flags(sounds: Boolean) = runBlocking {
            app.flags.set(CommonFeatures.Sounds, sounds)
            app.flags.set(CommonFeatures.SpokenLabels, sounds)
            app.flags.applyPendingChanges()
        }
        fun mute(muted: Boolean) = runBlocking { app.look.setMuted(muted) }

        flags(sounds = true)
        mute(false)
        idleMain()
        assertTrue("the control: with sounds on and no mute, a label is spoken", app.speech.speakLabel("cat"))

        mute(true)
        idleMain()
        assertFalse("the kid mute silences automatic speech", app.speech.speakLabel("cat"))

        mute(false)
        idleMain()
        assertTrue(app.speech.speakLabel("cat"))

        flags(sounds = false)
        idleMain()
        assertFalse("with common.sounds off nothing is spoken automatically", app.speech.speakLabel("cat"))
        // Sounds back on, but not the labels' own switch: still nothing (the control of the flags helper).
        runBlocking {
            app.flags.set(CommonFeatures.Sounds, true)
            app.flags.applyPendingChanges()
        }
        idleMain()
        assertFalse(app.speech.speakLabel("cat"))
    }

    @Test
    fun `the activity asks for edge to edge`() {
        // Robolectric has no system bars to measure; that the call is made is in the compiled class.
        val activity = CompiledClasses.of(CatDadJrActivity::class.java).single { it.name == "studio/catdad/jr/core/app/CatDadJrActivity" }
        assertTrue(activity.all.any { it.startsWith("androidx/activity/EdgeToEdge.enable") })
    }
}
