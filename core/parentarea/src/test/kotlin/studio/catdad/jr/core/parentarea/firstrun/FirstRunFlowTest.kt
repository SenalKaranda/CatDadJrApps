package studio.catdad.jr.core.parentarea.firstrun

import android.os.Looper
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import studio.catdad.jr.core.parentarea.ParentAreaFixture
import studio.catdad.jr.core.parentarea.ParentAreaTags
import studio.catdad.jr.core.parentarea.TestFeatures
import studio.catdad.jr.core.testing.assertTouchTargetsAtLeast
import java.io.File

/**
 * The first run's own steps (00-shared-platform §6.2; docs/build/README.md §3.5, §3.8): the "Read PIN keys aloud"
 * offer (step 0), the PIN and the recovery code (`FirstRunPinSetup`, steps 1–3), the age band (step 4) and the app's
 * step (step 5); what is stored when; and that the kid UI comes only after the last one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = ParentAreaFixture.PHONE)
class FirstRunFlowTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var fixture: ParentAreaFixture

    @Before
    fun setUp() {
        fixture = ParentAreaFixture(compose)
    }

    @After
    fun tearDown() {
        fixture.close()
    }

    private val marker: File get() = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "setup/first-run")

    /** A scope like a composition's: what is launched in it waits for its dispatcher's turn. */
    private fun screenScope(scheduler: TestCoroutineScheduler) = CoroutineScope(Job() + StandardTestDispatcher(scheduler))

    private fun untilFinished(scheduler: TestCoroutineScheduler) {
        for (i in 0 until 1000) {
            scheduler.advanceUntilIdle()
            shadowOf(Looper.getMainLooper()).idle()
            if (!fixture.services.firstRun.finishing && fixture.setup.state.value == SetupState.Complete) return
            Thread.sleep(10)
        }
        fail("the last step did not run to its end: finishing=${fixture.services.firstRun.finishing}, setup=${fixture.setup.state.value}")
    }

    @Test
    fun `the last step runs to its end when its screen is gone before the dispatcher's turn`() {
        fixture.start()
        fixture.await(ParentAreaTags.FIRST_RUN_INTRO)
        val scheduler = TestCoroutineScheduler()
        val screen = screenScope(scheduler)
        finishFirstRun(fixture.services, screen)
        // The session ended in the same moment (the screen off): the composition and its scope are gone.
        screen.cancel()
        untilFinished(scheduler)
        assertFalse("Finish is not dead the next time", fixture.services.firstRun.finishing)
        assertFalse(fixture.services.firstRun.appStep)
    }

    @Test
    fun `the last step runs to its end even when its screen was already gone`() {
        fixture.start()
        fixture.await(ParentAreaTags.FIRST_RUN_INTRO)
        val scheduler = TestCoroutineScheduler()
        val gone = screenScope(scheduler).apply { cancel() }
        finishFirstRun(fixture.services, gone)
        untilFinished(scheduler)
        // A second finish is possible afterwards: the latch is free.
        finishFirstRun(fixture.services, screenScope(scheduler))
        untilFinished(scheduler)
    }

    @Test
    fun `the offer comes first, is off, and switches the setting at once`() {
        fixture.start()
        fixture.await(ParentAreaTags.FIRST_RUN_INTRO)
        compose.assertTouchTargetsAtLeast(48.dp, where = "welcome")
        compose.onNodeWithTag(ParentAreaTags.FIRST_RUN_READ_ALOUD).assertIsOff()
        assertFalse(fixture.controls.settings.value.readPinKeysAloud)
        fixture.press(ParentAreaTags.FIRST_RUN_READ_ALOUD)
        fixture.awaitThat("on") { fixture.controls.settings.value.readPinKeysAloud }
        fixture.press(ParentAreaTags.FIRST_RUN_READ_ALOUD)
        fixture.awaitThat("off again") { !fixture.controls.settings.value.readPinKeysAloud }
        assertFalse("nothing is marked before the parent goes on", marker.exists())
        assertEquals(PinStatus.Unset, fixture.controls.status.value)
    }

    @Test
    fun `without an app step the age band is the last step`() {
        fixture.start()
        fixture.setUpPin()
        assertEquals(PinStatus.Set, fixture.controls.status.value)
        assertTrue("the setup runs in a parent session", fixture.controls.session.isActive.value)
        assertEquals(SetupState.Incomplete, fixture.setup.state.value)
        assertEquals(SetupStore.STARTED, marker.readText())
        compose.assertTouchTargetsAtLeast(48.dp, where = "age band")
        compose.onNodeWithTag(ParentAreaTags.preset(AgePreset.LITTLE.name)).assertIsSelected()
        assertFalse("nothing to keep on a fresh install", fixture.shows(ParentAreaTags.PRESET_KEEP))
        fixture.press(ParentAreaTags.preset(AgePreset.BIG_KID.name))
        assertEquals("chosen is not applied", AgePreset.LITTLE, fixture.flags.state.value.preset)
        fixture.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        fixture.await(ParentAreaFixture.KID)
        assertEquals(SetupState.Complete, fixture.setup.state.value)
        assertEquals(SetupStore.COMPLETE, marker.readText())
        assertEquals(AgePreset.BIG_KID, fixture.flags.applied.value.preset)
        assertEquals(UiSize.STANDARD, fixture.look.settings.value.uiSize)
        assertEquals("the setup's session ended", listOf(SessionEndReason.Done), fixture.ended)
        assertFalse(fixture.controls.session.isActive.value)
        assertEquals(0, fixture.appStepShown)
    }

    @Test
    fun `the app's step comes after the age band and before the kid UI`() {
        fixture.start(fixture.config(firstRunStep = true))
        fixture.setUpPin()
        fixture.press(ParentAreaTags.preset(AgePreset.GROWING.name))
        fixture.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        fixture.await(ParentAreaTags.FIRST_RUN_APP_STEP)
        assertFalse(fixture.shows(ParentAreaFixture.KID))
        assertEquals("the band is stored before the app's step", AgePreset.GROWING, fixture.flags.state.value.preset)
        assertEquals(SetupState.Incomplete, fixture.setup.state.value)
        assertTrue(fixture.controls.session.isActive.value)
        // It survives a rotation.
        fixture.scenario.recreate()
        fixture.await(ParentAreaTags.FIRST_RUN_APP_STEP)
        fixture.press(ParentAreaFixture.APP_STEP_DONE)
        fixture.await(ParentAreaFixture.KID)
        assertEquals(SetupState.Complete, fixture.setup.state.value)
        assertEquals(AgePreset.GROWING, fixture.flags.applied.value.preset)
        assertTrue(fixture.flags.applied.value[TestFeatures.Paint])
    }

    @Test
    fun `a set of the parent's own that came with a backup can be kept`() {
        // Before the app starts: settings that are no band's (a restored backup).
        runBlocking {
            fixture.flags.awaitLoaded()
            fixture.flags.set(TestFeatures.Paint, true)
        }
        assertEquals(AgePreset.CUSTOM, fixture.flags.state.value.preset)
        fixture.start()
        fixture.setUpPin()
        compose.onNodeWithTag(ParentAreaTags.PRESET_KEEP).assertIsSelected()
        fixture.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        fixture.await(ParentAreaFixture.KID)
        assertEquals(AgePreset.CUSTOM, fixture.flags.applied.value.preset)
        assertTrue(fixture.flags.applied.value[TestFeatures.Paint])
    }

    @Test
    fun `leaving the setup half-way needs the PIN to go on`() {
        fixture.start()
        fixture.setUpPin()
        fixture.moveTo(Lifecycle.State.CREATED)
        fixture.moveTo(Lifecycle.State.RESUMED)
        fixture.await(ParentAreaTags.FIRST_RUN_RESUME)
        compose.assertTouchTargetsAtLeast(48.dp, where = "finish setting up")
        assertFalse(fixture.shows(ParentAreaFixture.KID))
        assertEquals(listOf(SessionEndReason.Background), fixture.ended)
        fixture.press(ParentAreaTags.FIRST_RUN_RESUME_BUTTON)
        fixture.await(ParentalTestTags.KEY_OK)
        fixture.typeWrongPin()
        assertFalse(fixture.shows(ParentAreaTags.FIRST_RUN_AGE))
        fixture.typePin()
        fixture.await(ParentAreaTags.FIRST_RUN_AGE)
        fixture.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        fixture.await(ParentAreaFixture.KID)
    }

    @Test
    fun `back on the age band does not skip it`() {
        fixture.start()
        fixture.setUpPin()
        fixture.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(fixture.shows(ParentAreaFixture.KID))
        assertEquals(SetupState.Incomplete, fixture.setup.state.value)
    }
}
