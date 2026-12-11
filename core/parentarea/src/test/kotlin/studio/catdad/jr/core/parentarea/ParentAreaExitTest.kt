package studio.catdad.jr.core.parentarea

import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import studio.catdad.jr.core.features.FeaturesSectionTags
import studio.catdad.jr.core.parental.session.SessionEndReason
import java.time.Duration

/**
 * Every way out of the parent area ends the parent session, and the session's end carries the parent's changes to the
 * kid UI (00-shared-platform §5.2 rule 6, §6.3, §13 WP-C08; docs/build/README.md §3.2, §3.5). Each test changes a
 * feature in the parent area, checks that the kid UI does not have it yet, leaves one way, and checks that it has.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = ParentAreaFixture.PHONE)
class ParentAreaExitTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var fixture: ParentAreaFixture

    @Before
    fun setUp() {
        fixture = ParentAreaFixture(compose)
        fixture.start()
        fixture.enterParentArea()
    }

    @After
    fun tearDown() {
        fixture.close()
    }

    private val applied: Boolean get() = fixture.flags.applied.value[TestFeatures.Paint]

    /** Switches "Paint" on in the Features section: stored at once, not yet in the kid UI. */
    private fun changeAFeature() {
        assertFalse(applied)
        fixture.openSection(ParentSection.Features)
        fixture.press(FeaturesSectionTags.row(TestFeatures.Paint))
        fixture.awaitThat("the change is stored") { fixture.flags.state.value[TestFeatures.Paint] }
        assertFalse("the kid UI changes only when the parent leaves", applied)
        assertTrue(fixture.controls.session.isActive.value)
    }

    private fun assertLeft(reason: SessionEndReason) {
        fixture.awaitThat("the session has ended") { !fixture.controls.session.isActive.value }
        // The first run's own session ended with Done before; this one is the last.
        assertEquals(reason, fixture.ended.last())
        assertEquals(2, fixture.ended.size)
        fixture.awaitThat("the change reached the kid UI") { applied }
    }

    private fun back() = fixture.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun `Done inside a section`() {
        changeAFeature()
        fixture.press(ParentAreaTags.DONE)
        assertLeft(SessionEndReason.Done)
        fixture.await(ParentAreaFixture.KID)
    }

    @Test
    fun `Done on the section list`() {
        changeAFeature()
        fixture.press(ParentAreaTags.UP)
        fixture.await(ParentAreaTags.SECTION_LIST)
        assertFalse("up inside a section is not an exit", applied)
        fixture.press(ParentAreaTags.DONE)
        assertLeft(SessionEndReason.Done)
        fixture.await(ParentAreaFixture.KID)
    }

    @Test
    fun `back - first to the list, then out`() {
        changeAFeature()
        back()
        fixture.await(ParentAreaTags.SECTION_LIST)
        assertTrue(fixture.controls.session.isActive.value)
        assertFalse(applied)
        // A predictive back gesture that is completed arrives here too: it is the same dispatcher.
        back()
        assertLeft(SessionEndReason.Done)
        fixture.await(ParentAreaFixture.KID)
    }

    @Test
    fun `the app goes to the background`() {
        changeAFeature()
        fixture.moveTo(Lifecycle.State.CREATED)
        assertLeft(SessionEndReason.Background)
        fixture.moveTo(Lifecycle.State.RESUMED)
        fixture.await(ParentAreaFixture.KID)
        assertFalse("coming back does not open the parent area again", fixture.shows(ParentAreaTags.SCAFFOLD))
    }

    @Test
    fun `the screen turns off`() {
        changeAFeature()
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
        assertLeft(SessionEndReason.ScreenOff)
        fixture.await(ParentAreaFixture.KID)
    }

    @Test
    fun `two minutes without a touch`() {
        changeAFeature()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(119))
        compose.waitForIdle()
        assertTrue("not before two minutes", fixture.controls.session.isActive.value)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertLeft(SessionEndReason.Inactivity)
        fixture.await(ParentAreaFixture.KID)
    }

    @Test
    fun `the activity is destroyed`() {
        changeAFeature()
        fixture.moveTo(Lifecycle.State.DESTROYED)
        assertLeft(SessionEndReason.Background)
    }

    @Test
    fun `a rotation is not an exit`() {
        changeAFeature()
        fixture.scenario.recreate()
        fixture.await(ParentAreaTags.content(ParentSection.Features.id))
        assertTrue(fixture.controls.session.isActive.value)
        assertFalse(applied)
        assertEquals(1, fixture.ended.size)
        fixture.press(ParentAreaTags.DONE)
        assertLeft(SessionEndReason.Done)
    }
}
