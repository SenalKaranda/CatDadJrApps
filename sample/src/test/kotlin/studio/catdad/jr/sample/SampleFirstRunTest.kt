package studio.catdad.jr.sample

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import studio.catdad.jr.core.parentarea.ParentAreaTags
import studio.catdad.jr.core.parentarea.firstrun.SetupState
import studio.catdad.jr.core.testing.FakeAndroidKeyStore
import studio.catdad.jr.core.testing.featureNodes
import java.io.File

/**
 * The first run on the real app (00-shared-platform §6.2, §13 WP-C08; docs/build/README.md §3.5 REQUIRED): PIN,
 * recovery code, age band and the app's own step, on phones and tablets both ways up, across a rotation and across
 * process death; and never any kid UI before it is finished, on a first launch, after a restore or a device transfer
 * (the Keystore key gone) and after the PIN file was lost or damaged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SampleShell.PHONE_PORTRAIT)
class SampleFirstRunTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var shell: SampleShell

    @Before
    fun setUp() {
        shell = SampleShell(compose)
        shell.start()
    }

    @After
    fun tearDown() {
        shell.close()
    }

    private fun shown(key: studio.catdad.jr.core.features.FeatureKey): Boolean = compose.featureNodes(key).isNotEmpty()

    private fun firstRunEndsInTheKidHomeWithTheChosenBand() {
        assertFalse("no kid UI before the first run", shell.shows(SampleTags.HOME))
        shell.firstRun(AgePreset.GROWING)
        val app = shell.app
        assertEquals(PinStatus.Set, app.controls.status.value)
        assertEquals(SetupState.Complete, app.setup.state.value)
        assertFalse("the first run's parent session ended", app.controls.session.isActive.value)
        assertEquals(AgePreset.GROWING, app.flags.applied.value.preset)
        assertEquals(UiSize.MEDIUM, app.look.settings.value.uiSize)
        // The band's values are what the kid UI shows: "Start again" is off for Little and on for Growing.
        assertTrue(shown(SampleFeatures.StartAgain))
        assertFalse("the kid home is not a FLAG_SECURE screen", run { compose.waitForIdle(); shell.activityIsSecure() })
    }

    @Test
    fun `first run to the kid home, phone portrait`() = firstRunEndsInTheKidHomeWithTheChosenBand()

    @Test
    @Config(qualifiers = SampleShell.PHONE_LANDSCAPE)
    fun `first run to the kid home, phone landscape`() = firstRunEndsInTheKidHomeWithTheChosenBand()

    @Test
    @Config(qualifiers = SampleShell.TABLET_PORTRAIT)
    fun `first run to the kid home, tablet portrait`() = firstRunEndsInTheKidHomeWithTheChosenBand()

    @Test
    @Config(qualifiers = SampleShell.TABLET_LANDSCAPE)
    fun `first run to the kid home, tablet landscape`() = firstRunEndsInTheKidHomeWithTheChosenBand()

    @Test
    fun `Little keeps the youngest values`() {
        shell.firstRun(AgePreset.LITTLE)
        assertEquals(AgePreset.LITTLE, shell.app.flags.applied.value.preset)
        assertEquals(UiSize.LARGE, shell.app.look.settings.value.uiSize)
        assertFalse(shown(SampleFeatures.StartAgain))
        assertTrue(shown(SampleFeatures.Stickers))
    }

    @Test
    fun `no kid UI is composed at any step while no PIN is set`() {
        // The kid watch (SampleShell) checks every sync point of every step; this walks the steps and looks itself too.
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertFalse(shell.shows(SampleTags.HOME))
        shell.press(ParentAreaTags.FIRST_RUN_CONTINUE)
        shell.await(ParentalTestTags.PRIMARY)
        assertFalse(shell.shows(SampleTags.HOME))
        // "Not now" leads back to the welcome, never to the kid UI.
        shell.press(ParentalTestTags.SECONDARY)
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertFalse(shell.shows(SampleTags.HOME))
        assertEquals(PinStatus.Unset, shell.app.controls.status.value)
        // A new activity (the old one finished) starts at the welcome again.
        shell.scenario.recreate()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertFalse(shell.shows(SampleTags.HOME))
        // After the PIN, still none until the last step is done.
        shell.setUpPin()
        assertFalse(shell.shows(SampleTags.HOME))
        shell.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        shell.await(SampleTags.FIRST_RUN_STEP)
        assertFalse(shell.shows(SampleTags.HOME))
        shell.press(SampleTags.FIRST_RUN_STEP_DONE)
        shell.await(SampleTags.HOME)
    }

    @Test
    fun `read PIN keys aloud is offered before the PIN and kept with it`() {
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertFalse(shell.app.controls.settings.value.readPinKeysAloud)
        shell.press(ParentAreaTags.FIRST_RUN_READ_ALOUD)
        shell.awaitThat("the setting is on") { shell.app.controls.settings.value.readPinKeysAloud }
        shell.firstRun()
        assertTrue(shell.app.controls.settings.value.readPinKeysAloud)
        shell.kill()
        shell.launch()
        shell.await(SampleTags.HOME)
        assertTrue("stored with the PIN", shell.app.controls.settings.value.readPinKeysAloud)
    }

    @Test
    fun `a rotation keeps the step`() {
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        shell.press(ParentAreaTags.FIRST_RUN_CONTINUE)
        shell.await(ParentalTestTags.PRIMARY)
        shell.press(ParentalTestTags.PRIMARY)
        shell.await(ParentalTestTags.KEY_OK)
        shell.scenario.recreate()
        // Still on the PIN pad, not back at the welcome.
        shell.await(ParentalTestTags.KEY_OK)
        assertFalse(shell.shows(ParentAreaTags.FIRST_RUN_INTRO))
        shell.typePin()
        shell.awaitThat("the PIN is asked again") { shell.shows(ParentalTestTags.KEY_OK) }
        shell.typePin()
        shell.await(ParentalTestTags.RECOVERY_CODE)
        shell.press(ParentalTestTags.CODE_WRITTEN)
        shell.press(ParentalTestTags.PRIMARY)
        shell.await(ParentAreaTags.FIRST_RUN_AGE)
        // The age band survives one too, and so does the session (a rotation is not "the app left").
        shell.press(ParentAreaTags.preset(AgePreset.BIG_KID.name))
        shell.scenario.recreate()
        shell.await(ParentAreaTags.FIRST_RUN_AGE)
        assertTrue(shell.app.controls.session.isActive.value)
        shell.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        shell.await(SampleTags.FIRST_RUN_STEP)
        shell.scenario.recreate()
        shell.await(SampleTags.FIRST_RUN_STEP)
        shell.press(SampleTags.FIRST_RUN_STEP_DONE)
        shell.await(SampleTags.HOME)
        assertEquals(AgePreset.BIG_KID, shell.app.flags.applied.value.preset)
    }

    @Test
    fun `process death before the PIN is saved starts the first run again`() {
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        shell.press(ParentAreaTags.FIRST_RUN_CONTINUE)
        shell.await(ParentalTestTags.PRIMARY)
        shell.press(ParentalTestTags.PRIMARY)
        shell.await(ParentalTestTags.KEY_OK)
        shell.typePin()
        shell.kill()
        shell.launch()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertEquals("nothing was saved", PinStatus.Unset, shell.app.controls.status.value)
        assertFalse(shell.shows(SampleTags.HOME))
        shell.firstRun()
    }

    @Test
    fun `process death after the PIN is saved - a grown-up finishes with the PIN, no kid UI before`() {
        shell.setUpPin()
        shell.kill()
        shell.launch()
        shell.await(ParentAreaTags.FIRST_RUN_RESUME)
        assertFalse("the first run is not finished: no kid UI", shell.shows(SampleTags.HOME))
        assertEquals(PinStatus.Set, shell.app.controls.status.value)
        assertEquals(SetupState.Incomplete, shell.app.setup.state.value)
        // Cancelling the PIN leaves it there.
        shell.press(ParentAreaTags.FIRST_RUN_RESUME_BUTTON)
        shell.await(ParentalTestTags.KEY_OK)
        shell.press(ParentalTestTags.NAV_BACK)
        shell.awaitGone(ParentalTestTags.KEY_OK)
        assertTrue(shell.shows(ParentAreaTags.FIRST_RUN_RESUME))
        assertFalse(shell.shows(SampleTags.HOME))
        // The PIN leads to the age band, and on to the kid home.
        shell.press(ParentAreaTags.FIRST_RUN_RESUME_BUTTON)
        shell.await(ParentalTestTags.KEY_OK)
        shell.typePin()
        shell.finishSetup(AgePreset.GROWING)
        assertEquals(SetupState.Complete, shell.app.setup.state.value)
        // And it stays finished.
        shell.kill()
        shell.launch()
        shell.await(SampleTags.HOME)
    }

    @Test
    fun `the setup's session ending half-way leaves no kid UI either`() {
        shell.setUpPin()
        // The app goes to the background on the age band: the session ends.
        shell.moveTo(androidx.lifecycle.Lifecycle.State.CREATED)
        shell.moveTo(androidx.lifecycle.Lifecycle.State.RESUMED)
        shell.await(ParentAreaTags.FIRST_RUN_RESUME)
        assertFalse(shell.app.controls.session.isActive.value)
        assertFalse(shell.shows(SampleTags.HOME))
        shell.press(ParentAreaTags.FIRST_RUN_RESUME_BUTTON)
        shell.await(ParentalTestTags.KEY_OK)
        shell.typePin()
        shell.finishSetup()
    }

    @Test
    fun `after a restore or a device transfer the first run comes first again, and the creations settings are kept`() {
        shell.firstRun(AgePreset.BIG_KID)
        shell.kill()
        // The Keystore key does not travel (00 §6.6): the PIN reads as not set, whatever else is on disk.
        FakeAndroidKeyStore.deleteAllKeys()
        shell.launch()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertFalse(shell.shows(SampleTags.HOME))
        assertEquals(PinStatus.Unset, shell.app.controls.status.value)
        shell.setUpPin()
        // The band that came along is preselected: going on keeps it.
        shell.press(ParentAreaTags.FIRST_RUN_AGE_CONTINUE)
        shell.await(SampleTags.FIRST_RUN_STEP)
        shell.press(SampleTags.FIRST_RUN_STEP_DONE)
        shell.await(SampleTags.HOME)
        assertEquals(AgePreset.BIG_KID, shell.app.flags.applied.value.preset)
    }

    @Test
    fun `a lost or damaged PIN file leads to the first run, not to the kid UI`() {
        shell.firstRun()
        shell.kill()
        val file = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "datastore/parental.pb")
        assertTrue("the PIN file is where the backup rules expect it", file.isFile)
        file.writeBytes(byteArrayOf(0x7B, 0x00, 0x13, 0x37))
        shell.launch()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertFalse(shell.shows(SampleTags.HOME))
        shell.kill()
        file.delete()
        shell.launch()
        shell.await(ParentAreaTags.FIRST_RUN_INTRO)
        assertFalse(shell.shows(SampleTags.HOME))
    }

    @Test
    fun `a lost setup marker fails closed - the PIN is needed before the kid UI`() {
        shell.firstRun()
        shell.kill()
        val marker = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "setup/first-run")
        assertTrue(marker.isFile)
        marker.writeText("something else")
        shell.launch()
        shell.await(ParentAreaTags.FIRST_RUN_RESUME)
        assertFalse(shell.shows(SampleTags.HOME))
    }
}
