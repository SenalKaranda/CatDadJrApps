package studio.catdad.jr.core.parentarea

import android.app.ActivityManager
import android.content.Intent
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.about.AboutTestTags
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.theme.KidTheme
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsTestTags
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeaturesSectionTags
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import studio.catdad.jr.core.speech.SpeechAvailability
import studio.catdad.jr.core.testing.assertTouchTargetsAtLeast
import studio.catdad.jr.core.speech.R as SpeechR

/**
 * The parent area's scaffold and its nine sections (00-shared-platform §6.7, §13 WP-C08; docs/build/README.md §3.5,
 * §3.7, §3.8), entered the way a parent enters it: the first run, then the parent button and the PIN. The fixture's
 * window watch checks FLAG_SECURE at every step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = ParentAreaFixture.PHONE)
class ParentAreaScreenTest {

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

    private fun enter(config: ParentAreaConfig = fixture.config()) {
        fixture.start(config)
        fixture.enterParentArea()
    }

    private fun string(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    /** The ids of the section rows, top to bottom. */
    private fun listedSections(): List<String> = ParentSection.entries
        .filter { fixture.shows(ParentAreaTags.section(it.id)) }
        .sortedBy { compose.onNodeWithTag(ParentAreaTags.section(it.id)).fetchSemanticsNode().positionInRoot.y }
        .map { it.id }

    @Test
    fun `the sections are the nine of the spec, in its order`() {
        enter()
        assertEquals(
            listOf("profile", "features", "look", "creations", "app", "security", "help", "about", "diagnostics"),
            listedSections(),
        )
    }

    @Test
    fun `an app without creations or a section of its own has seven`() {
        enter(fixture.config(creations = false, appSection = false))
        assertEquals(listOf("profile", "features", "look", "security", "help", "about", "diagnostics"), listedSections())
    }

    @Test
    fun `every section opens, shows its part and has parent-sized touch targets`() {
        enter()
        compose.assertTouchTargetsAtLeast(48.dp, where = "section list")
        val marks = mapOf(
            ParentSection.Profile to ParentAreaTags.preset(AgePreset.LITTLE.name),
            ParentSection.Features to FeaturesSectionTags.row(TestFeatures.Paint),
            ParentSection.Look to ParentAreaTags.LEFT_HANDED,
            ParentSection.Creations to ParentAreaFixture.CREATIONS_SLOT,
            ParentSection.App to ParentAreaFixture.APP_SLOT,
            ParentSection.Security to ParentAreaTags.CHANGE_PIN,
            ParentSection.Help to ParentAreaTags.PIN_NOW,
            ParentSection.About to AboutTestTags.EMAIL_PILL,
            ParentSection.Diagnostics to DiagnosticsTestTags.SCREEN,
        )
        assertEquals(ParentSection.entries.toSet(), marks.keys)
        for ((section, mark) in marks) {
            fixture.openSection(section)
            fixture.await(mark)
            compose.assertTouchTargetsAtLeast(48.dp, where = section.id)
            assertTrue("Done is on every screen", fixture.shows(ParentAreaTags.DONE))
            fixture.press(ParentAreaTags.UP)
            fixture.await(ParentAreaTags.SECTION_LIST)
            assertTrue("up leads to the list, not out", fixture.controls.session.isActive.value)
        }
    }

    @Test
    fun `features shows the app's switches with its preview, look and sound has its own section`() {
        enter()
        fixture.openSection(ParentSection.Features)
        assertTrue(fixture.shows(FeaturesSectionTags.row(TestFeatures.Paint)))
        assertTrue("the app's preview slot", fixture.shows(ParentAreaFixture.PREVIEW, unmerged = true))
        assertTrue(fixture.shows(FeaturesSectionTags.row(CommonFeatures.Share)))
        assertFalse(fixture.shows(FeaturesSectionTags.row(CommonFeatures.Sounds)))
        fixture.press(ParentAreaTags.UP)
        fixture.openSection(ParentSection.Look)
        for (key in listOf(CommonFeatures.Sounds, CommonFeatures.Haptics, CommonFeatures.CalmMotion, CommonFeatures.KidThemePicker)) {
            assertTrue(key.id, fixture.shows(FeaturesSectionTags.row(key)))
        }
        assertFalse(fixture.shows(FeaturesSectionTags.row(TestFeatures.Paint)))
    }

    @Test
    fun `opening the parent area asks the speech engine what it can do`() {
        fixture.start()
        fixture.firstRun()
        assertEquals("not before", 0, fixture.speech.checks)
        fixture.openParentArea()
        assertEquals(1, fixture.speech.checks)
        fixture.press(ParentAreaTags.DONE)
        fixture.await(ParentAreaFixture.KID)
        fixture.openParentArea()
        assertEquals("each time it opens", 2, fixture.speech.checks)
    }

    @Test
    fun `look and sound shows the speech hint whenever speech needs one`() {
        enter()
        fixture.openSection(ParentSection.Look)
        val hints = mapOf(
            SpeechAvailability.NoEngine to string(R.string.pa_speech_hint_no_engine),
            SpeechAvailability.NoOfflineVoice to string(R.string.pa_speech_hint_no_voice),
            SpeechAvailability.Failed to string(R.string.pa_speech_hint_failed),
            SpeechAvailability.NonSystemDefault to string(SpeechR.string.speech_hint_non_system_default),
        )
        for (availability in SpeechAvailability.entries) {
            fixture.speech.state.value = availability
            compose.waitForIdle()
            assertEquals("$availability", availability.needsParentHint, fixture.shows(ParentAreaTags.SPEECH_HINT))
            assertEquals("$availability", availability.needsParentHint, availability in hints)
            hints[availability]?.let { text ->
                assertEquals("$availability", 1, compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size)
            }
        }
    }

    @Test
    fun `a new age band sets every feature and the button size, and reaches the kid UI on Done`() {
        enter()
        assertEquals(AgePreset.LITTLE, fixture.flags.applied.value.preset)
        fixture.openSection(ParentSection.Profile)
        compose.onNodeWithTag(ParentAreaTags.preset(AgePreset.LITTLE.name)).assertIsSelected()
        fixture.press(ParentAreaTags.preset(AgePreset.GROWING.name))
        fixture.awaitThat("the band is stored") { fixture.flags.state.value.preset == AgePreset.GROWING }
        fixture.awaitThat("its button size is stored") { fixture.look.settings.value.uiSize == UiSize.MEDIUM }
        assertTrue(fixture.flags.state.value[TestFeatures.Paint])
        // The kid UI has the old values until the parent leaves.
        assertEquals(AgePreset.LITTLE, fixture.flags.applied.value.preset)
        assertFalse(fixture.flags.applied.value[TestFeatures.Paint])
        fixture.press(ParentAreaTags.DONE)
        fixture.await(ParentAreaFixture.KID)
        assertEquals(AgePreset.GROWING, fixture.flags.applied.value.preset)
        assertTrue(fixture.flags.applied.value[TestFeatures.Paint])
    }

    @Test
    fun `look settings are stored as they are chosen`() {
        enter()
        fixture.openSection(ParentSection.Look)
        fixture.press(ParentAreaTags.theme(KidTheme.entries.last().name))
        fixture.awaitThat("theme") { fixture.look.settings.value.parentTheme == KidTheme.entries.last() }
        val follow = fixture.look.settings.value.followSystem
        fixture.press(ParentAreaTags.FOLLOW_SYSTEM)
        fixture.awaitThat("follow system") { fixture.look.settings.value.followSystem == !follow }
        fixture.press(ParentAreaTags.uiSize(UiSize.STANDARD.name))
        fixture.awaitThat("size") { fixture.look.settings.value.uiSize == UiSize.STANDARD }
        fixture.press(ParentAreaTags.UI_SIZE_DEFAULT)
        fixture.awaitThat("the band's size") { fixture.look.settings.value.uiSize == null }
        fixture.press(ParentAreaTags.LEFT_HANDED)
        fixture.awaitThat("left-handed") { fixture.look.settings.value.leftHanded }
    }

    @Test
    fun `security shows the wrong tries and keeps its two switches`() {
        enter()
        fixture.openSection(ParentSection.Security)
        fixture.awaitThat("the lockout line is read") {
            compose.onAllNodes(hasText(string(R.string.pa_security_lockout_none))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(ParentAreaTags.ASK_SHARE).assertIsOn()
        fixture.press(ParentAreaTags.ASK_SHARE)
        fixture.await(ParentalTestTags.KEY_OK)
        fixture.typePin()
        fixture.awaitThat("ask for share is off") { !fixture.controls.settings.value.askPinForShare }
        compose.onNodeWithTag(ParentAreaTags.ASK_SHARE).assertIsOff()
        compose.onNodeWithTag(ParentAreaTags.READ_ALOUD).assertIsOff()
        fixture.press(ParentAreaTags.READ_ALOUD)
        fixture.awaitThat("read aloud is on") { fixture.controls.settings.value.readPinKeysAloud }
        assertFalse(fixture.shows(ParentAreaTags.SETTING_ERROR))

        // A wrong PIN at a gate inside the parent area shows up in the section.
        fixture.press(ParentAreaTags.UP)
        fixture.openSection(ParentSection.Creations)
        fixture.press(ParentAreaTags.DELETE_ALL)
        fixture.await(ParentAreaTags.DELETE_DIALOG)
        fixture.press(ParentAreaTags.DELETE_CONFIRM)
        fixture.await(ParentalTestTags.KEY_OK)
        fixture.typeWrongPin()
        fixture.press(ParentalTestTags.NAV_BACK)
        fixture.awaitGone(ParentalTestTags.KEY_OK)
        assertEquals("a wrong PIN deletes nothing", 0, fixture.deleted)
        fixture.press(ParentAreaTags.UP)
        fixture.openSection(ParentSection.Security)
        val one = RuntimeEnvironment.getApplication().resources.getQuantityString(R.plurals.pa_security_lockout_failed, 1, 1)
        fixture.awaitThat("one wrong try is shown") { compose.onAllNodes(hasText(one)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun `switching the share question off takes the PIN each time, switching it on does not`() {
        enter()
        fixture.openSection(ParentSection.Security)
        fun asks(): Boolean = fixture.controls.settings.value.askPinForShare
        compose.onNodeWithTag(ParentAreaTags.ASK_SHARE).assertIsOn()

        // Off: the PIN prompt, and nothing changes before it is answered.
        fixture.press(ParentAreaTags.ASK_SHARE)
        fixture.await(ParentalTestTags.KEY_OK)
        assertTrue("still asked while the prompt shows", asks())
        // Cancelled: still on.
        fixture.press(ParentalTestTags.NAV_BACK)
        fixture.awaitGone(ParentalTestTags.KEY_OK)
        assertTrue("a cancelled PIN changes nothing", asks())
        compose.onNodeWithTag(ParentAreaTags.ASK_SHARE).assertIsOn()
        // A wrong PIN: still on.
        fixture.press(ParentAreaTags.ASK_SHARE)
        fixture.await(ParentalTestTags.KEY_OK)
        fixture.typeWrongPin()
        assertTrue("a wrong PIN changes nothing", asks())
        // The right one: off.
        fixture.typePin()
        fixture.awaitThat("the question is off") { !asks() }
        fixture.awaitGone(ParentalTestTags.KEY_OK)
        compose.onNodeWithTag(ParentAreaTags.ASK_SHARE).assertIsOff()

        // On again: at once, no prompt.
        fixture.press(ParentAreaTags.ASK_SHARE)
        fixture.awaitThat("the question is on again") { asks() }
        assertFalse("tightening needs no PIN", fixture.shows(ParentalTestTags.KEY_OK))
        // And off once more: the PIN again (an approval is spent at once).
        fixture.press(ParentAreaTags.ASK_SHARE)
        fixture.await(ParentalTestTags.KEY_OK)
        assertTrue(asks())
        fixture.press(ParentalTestTags.NAV_BACK)
        fixture.awaitGone(ParentalTestTags.KEY_OK)
        assertFalse(fixture.shows(ParentAreaTags.SETTING_ERROR))
    }

    @Test
    fun `change PIN and new recovery code open their flows and come back to the section`() {
        enter()
        fixture.openSection(ParentSection.Security)
        for (button in listOf(ParentAreaTags.CHANGE_PIN, ParentAreaTags.NEW_CODE)) {
            fixture.press(button)
            // Each asks for the current PIN first.
            fixture.await(ParentalTestTags.KEY_OK)
            assertFalse("the flow has the whole window", fixture.shows(ParentAreaTags.DONE))
            fixture.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            fixture.await(ParentAreaTags.CHANGE_PIN)
            assertTrue("back left the flow, not the parent area", fixture.controls.session.isActive.value)
        }
        assertEquals("only the first run's session has ended", listOf(SessionEndReason.Done), fixture.ended)
    }

    @Test
    fun `help explains pinning, the keyboard and clear storage, and can start pinning`() {
        enter()
        fixture.openSection(ParentSection.Help)
        for (id in listOf(R.string.pa_help_pinning_title, R.string.pa_help_keyboard_title, R.string.pa_help_keyboard_text, R.string.pa_help_storage_title, R.string.pa_help_storage_text)) {
            assertEquals(string(id), 1, compose.onAllNodes(hasText(string(id))).fetchSemanticsNodes().size)
        }
        val manager = RuntimeEnvironment.getApplication().getSystemService(ActivityManager::class.java)
        assertEquals(ActivityManager.LOCK_TASK_MODE_NONE, manager.lockTaskModeState)
        fixture.press(ParentAreaTags.PIN_NOW)
        assertTrue("startLockTask was called", manager.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE)
        assertFalse(fixture.shows(ParentAreaTags.PIN_FAILED))
        assertNull("pinning starts no other app", fixture.nextStartedActivity())
    }

    @Test
    fun `the About contact starts the mail app only after the PIN`() {
        enter()
        fixture.openSection(ParentSection.About)
        compose.onNodeWithTag(AboutTestTags.EMAIL_ADDRESS, useUnmergedTree = true).assertTextEquals("catdadstudios@gmail.com")
        assertNull(fixture.nextStartedActivity())

        // Tapping it asks for the PIN; nothing has left the app yet.
        fixture.press(AboutTestTags.EMAIL_PILL)
        fixture.await(ParentalTestTags.KEY_OK)
        assertNull("no intent before the PIN", fixture.nextStartedActivity())
        // Cancelled: nothing.
        fixture.press(ParentalTestTags.NAV_BACK)
        fixture.awaitGone(ParentalTestTags.KEY_OK)
        assertNull("no intent after a cancelled PIN", fixture.nextStartedActivity())
        // A wrong PIN: nothing.
        fixture.press(AboutTestTags.EMAIL_PILL)
        fixture.await(ParentalTestTags.KEY_OK)
        fixture.typeWrongPin()
        assertNull("no intent after a wrong PIN", fixture.nextStartedActivity())
        // The right one: the mail app, with the studio's address and nothing else.
        fixture.typePin()
        fixture.awaitGone(ParentalTestTags.KEY_OK)
        var intent: Intent? = null
        fixture.awaitThat("the mail app is started") { intent = intent ?: fixture.nextStartedActivity(); intent != null }
        assertEquals(Intent.ACTION_SENDTO, intent!!.action)
        assertEquals("mailto:catdadstudios@gmail.com", intent!!.dataString)
        assertNull("no extras", intent!!.extras)
        assertNull("one intent", fixture.nextStartedActivity())
    }

    @Test
    fun `a mail app that may not be started is the same quiet no mail app`() {
        enter()
        fixture.openSection(ParentSection.About)
        HostActivity.refuseStarts = true
        fixture.press(AboutTestTags.EMAIL_PILL)
        fixture.await(ParentalTestTags.KEY_OK)
        fixture.typePin()
        fixture.awaitGone(ParentalTestTags.KEY_OK)
        // The SecurityException ends in the section's "no mail app" line, not in a crash.
        fixture.await(ParentAreaTags.NO_MAIL)
        assertNull(fixture.nextStartedActivity())
        assertTrue("the parent area is still there", fixture.shows(ParentAreaTags.SCAFFOLD))
    }

    @Test
    fun `licences open from About and up leads back`() {
        enter()
        fixture.openSection(ParentSection.About)
        fixture.press(ParentAreaTags.LICENCES)
        fixture.awaitGone(AboutTestTags.EMAIL_PILL)
        compose.onNodeWithTag(ParentAreaTags.TITLE).assertTextEquals(string(R.string.pa_about_licences))
        fixture.press(ParentAreaTags.UP)
        fixture.await(AboutTestTags.EMAIL_PILL)
        fixture.press(ParentAreaTags.UP)
        fixture.await(ParentAreaTags.SECTION_LIST)
    }

    @Test
    fun `delete everything asks to confirm in a secure dialog, then for the PIN`() {
        enter()
        fixture.openSection(ParentSection.Creations)
        fixture.press(ParentAreaTags.DELETE_ALL)
        fixture.await(ParentAreaTags.DELETE_DIALOG)
        compose.assertTouchTargetsAtLeast(48.dp, where = "delete dialog")
        fixture.press(ParentAreaTags.DELETE_CANCEL)
        fixture.awaitGone(ParentAreaTags.DELETE_DIALOG)
        assertEquals(0, fixture.deleted)

        fixture.press(ParentAreaTags.DELETE_ALL)
        fixture.await(ParentAreaTags.DELETE_DIALOG)
        fixture.press(ParentAreaTags.DELETE_CONFIRM)
        fixture.await(ParentalTestTags.KEY_OK)
        assertEquals("not before the PIN", 0, fixture.deleted)
        fixture.press(ParentalTestTags.NAV_BACK)
        fixture.awaitGone(ParentalTestTags.KEY_OK)
        assertEquals("not after a cancelled PIN", 0, fixture.deleted)

        fixture.press(ParentAreaTags.DELETE_ALL)
        fixture.await(ParentAreaTags.DELETE_DIALOG)
        fixture.press(ParentAreaTags.DELETE_CONFIRM)
        fixture.await(ParentalTestTags.KEY_OK)
        fixture.typePin()
        fixture.awaitThat("deleted once") { fixture.deleted == 1 }
        assertTrue("still in the parent area", fixture.controls.session.isActive.value)
    }

    @Test
    fun `a rotation keeps the section and the session`() {
        enter()
        fixture.openSection(ParentSection.Look)
        fixture.scenario.recreate()
        fixture.await(ParentAreaTags.content(ParentSection.Look.id))
        assertTrue(fixture.controls.session.isActive.value)
        assertEquals(emptyList<SessionEndReason>(), fixture.ended.drop(1))
    }

    @Test
    @Config(qualifiers = ParentAreaFixture.TABLET)
    fun `at 840 dp the list and a section show side by side`() {
        enter()
        assertTrue(fixture.shows(ParentAreaTags.SECTION_LIST))
        assertTrue("the first section is open", fixture.shows(ParentAreaTags.content(ParentSection.Profile.id)))
        assertFalse("nothing to go up to", fixture.shows(ParentAreaTags.UP))
        fixture.press(ParentAreaTags.section(ParentSection.Security.id))
        fixture.await(ParentAreaTags.content(ParentSection.Security.id))
        assertTrue(fixture.shows(ParentAreaTags.SECTION_LIST))
        compose.onNodeWithTag(ParentAreaTags.section(ParentSection.Security.id)).assertIsSelected()
        compose.assertTouchTargetsAtLeast(48.dp, where = "two panes")
        // Back has nowhere to go but out.
        fixture.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        fixture.await(ParentAreaFixture.KID)
        assertEquals(SessionEndReason.Done, fixture.ended.last())
    }

    @Test
    @Config(qualifiers = ParentAreaFixture.PHONE_LANDSCAPE)
    fun `a phone on its side shows two panes and every section still opens`() {
        enter()
        assertTrue(fixture.shows(ParentAreaTags.SECTION_LIST))
        for (section in ParentSection.entries) {
            fixture.press(ParentAreaTags.section(section.id))
            fixture.await(ParentAreaTags.content(section.id))
        }
    }
}
