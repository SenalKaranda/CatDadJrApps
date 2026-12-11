package studio.catdad.jr.sample

import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import studio.catdad.jr.core.app.ExitKeys
import studio.catdad.jr.core.app.appVersionName
import studio.catdad.jr.core.designsystem.about.AboutTestTags
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsTestTags
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeaturesSectionTags
import studio.catdad.jr.core.parental.ui.ParentalTestTags
import studio.catdad.jr.core.parentarea.ParentAreaTags
import studio.catdad.jr.core.parentarea.ParentSection
import studio.catdad.jr.core.testing.SecureWindowWatch
import studio.catdad.jr.core.testing.featureNodes
import java.io.File
import java.time.Duration

/**
 * The parent area on the real app (00-shared-platform §6.3–§6.7, §13 WP-C08; docs/build/README.md §3.2, §3.5, §3.8):
 * a feature changed there reaches the kid UI on **every** way out and not before; every PIN and parent screen is on
 * FLAG_SECURE windows and the kid home is not; what leaves the app (the About contact, a share) and what deletes
 * everything needs the PIN; the keys that would leave the app are consumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = SampleShell.PHONE_PORTRAIT)
class SampleParentAreaTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var shell: SampleShell

    @Before
    fun setUp() {
        shell = SampleShell(compose)
        shell.start()
        // Growing: "Start again" is on, sharing is off.
        shell.firstRun(AgePreset.GROWING)
    }

    @After
    fun tearDown() {
        shell.close()
    }

    private fun string(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun shown(key: FeatureKey): Boolean = compose.featureNodes(key).isNotEmpty()

    private fun back() = shell.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

    private fun idleMain() = shadowOf(Looper.getMainLooper()).idle()

    /** Opens the parent area and switches "Start again" off: stored, and not yet in the kid UI. */
    private fun switchStartAgainOff() {
        assertTrue(shown(SampleFeatures.StartAgain))
        shell.openParentArea()
        shell.openSection(ParentSection.Features)
        shell.toggleFeature(SampleFeatures.StartAgain)
        shell.awaitThat("the change is stored") { !shell.app.flags.state.value[SampleFeatures.StartAgain] }
        assertTrue("the kid UI has the old value until the parent leaves", shell.app.flags.applied.value[SampleFeatures.StartAgain])
        assertTrue(shell.app.controls.session.isActive.value)
    }

    /** The parent area is gone and the kid UI has the new value, without a restart. */
    private fun assertTheKidUiChanged() {
        shell.awaitThat("the session has ended") { !shell.app.controls.session.isActive.value }
        shell.await(SampleTags.HOME)
        shell.awaitThat("the kid UI has the new value") { !shown(SampleFeatures.StartAgain) }
        assertFalse(shell.shows(ParentAreaTags.SCAFFOLD))
        assertTrue("other features are as they were", shown(SampleFeatures.Stickers))
    }

    // Every exit applies the pending changes.

    @Test
    fun `exit by Done`() {
        switchStartAgainOff()
        shell.press(ParentAreaTags.DONE)
        assertTheKidUiChanged()
    }

    @Test
    fun `exit by back - from a section to the list, then out`() {
        switchStartAgainOff()
        back()
        shell.await(ParentAreaTags.SECTION_LIST)
        assertTrue("back inside a section is not an exit", shell.app.controls.session.isActive.value)
        assertTrue(shell.app.flags.applied.value[SampleFeatures.StartAgain])
        back()
        assertTheKidUiChanged()
    }

    @Test
    fun `exit by up and Done`() {
        switchStartAgainOff()
        shell.press(ParentAreaTags.UP)
        shell.await(ParentAreaTags.SECTION_LIST)
        assertTrue("up inside a section is not an exit", shell.app.controls.session.isActive.value)
        shell.press(ParentAreaTags.DONE)
        assertTheKidUiChanged()
    }

    @Test
    fun `exit by the app going to the background`() {
        switchStartAgainOff()
        shell.moveTo(Lifecycle.State.CREATED)
        shell.awaitThat("the session ended in the background") { !shell.app.controls.session.isActive.value }
        assertFalse("applied in the background already", shell.app.flags.applied.value[SampleFeatures.StartAgain])
        shell.moveTo(Lifecycle.State.RESUMED)
        assertTheKidUiChanged()
    }

    @Test
    fun `exit by the screen turning off`() {
        switchStartAgainOff()
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleMain()
        assertTheKidUiChanged()
    }

    @Test
    fun `exit by two minutes without a touch`() {
        switchStartAgainOff()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(119))
        compose.waitForIdle()
        assertTrue("not before two minutes", shell.app.controls.session.isActive.value)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertTheKidUiChanged()
    }

    @Test
    fun `exit by process death - the change is on disk and applies at the next start`() {
        switchStartAgainOff()
        shell.kill()
        shell.launch()
        shell.await(SampleTags.HOME)
        assertFalse("no parent area without the PIN", shell.shows(ParentAreaTags.SCAFFOLD))
        assertFalse(shown(SampleFeatures.StartAgain))
    }

    @Test
    fun `a rotation is not an exit`() {
        switchStartAgainOff()
        shell.scenario.recreate()
        shell.await(ParentAreaTags.content(ParentSection.Features.id))
        assertTrue(shell.app.controls.session.isActive.value)
        assertTrue(shell.app.flags.applied.value[SampleFeatures.StartAgain])
        shell.press(ParentAreaTags.DONE)
        assertTheKidUiChanged()
    }

    @Test
    fun `a cancelled or wrong PIN opens nothing and changes nothing`() {
        shell.holdParentButton()
        shell.await(ParentalTestTags.KEY_OK)
        assertFalse(shell.shows(ParentAreaTags.SCAFFOLD))
        shell.typeWrongPin()
        assertFalse(shell.shows(ParentAreaTags.SCAFFOLD))
        assertFalse(shell.app.controls.session.isActive.value)
        shell.press(ParentalTestTags.NAV_BACK)
        shell.awaitGone(ParentalTestTags.KEY_OK)
        shell.await(SampleTags.HOME)
        assertFalse(shell.app.controls.session.isActive.value)
    }

    // Windows.

    @Test
    fun `every PIN and parent screen is on secure windows, the kid home is not`() {
        // Something to delete, so that the Creations section's dialog can open.
        compose.onNodeWithText(string(R.string.sample_add_sticker)).performClick()
        compose.waitForIdle()
        assertFalse("the kid home can be captured", shell.activityIsSecure())
        assertFalse(SecureWindowWatch.parentUiShows())

        shell.holdParentButton()
        shell.await(ParentalTestTags.KEY_OK)
        assertTrue("the PIN prompt counts as parent UI", SecureWindowWatch.parentUiShows())
        shell.typePin()
        shell.await(ParentAreaTags.SCAFFOLD)
        assertTrue(shell.activityIsSecure())

        // Each step of the walk asserts the window walk and the window hook (SampleShell).
        for (section in ParentSection.entries) {
            shell.openSection(section)
            assertTrue(section.id, SecureWindowWatch.parentUiShows())
            assertTrue(section.id, shell.activityIsSecure())
            when (section) {
                ParentSection.Creations -> {
                    shell.press(ParentAreaTags.DELETE_ALL)
                    shell.await(ParentAreaTags.DELETE_DIALOG)
                    assertTrue("the dialog is a window of its own", SecureWindowWatch.windowViews().size >= 2)
                    shell.press(ParentAreaTags.DELETE_CONFIRM)
                    shell.await(ParentalTestTags.KEY_OK)
                    shell.press(ParentalTestTags.NAV_BACK)
                    shell.awaitGone(ParentalTestTags.KEY_OK)
                }
                ParentSection.Security -> for (flow in listOf(ParentAreaTags.CHANGE_PIN, ParentAreaTags.NEW_CODE)) {
                    shell.press(flow)
                    shell.await(ParentalTestTags.KEY_OK)
                    assertTrue(shell.activityIsSecure())
                    back()
                    shell.await(ParentAreaTags.CHANGE_PIN)
                }
                ParentSection.About -> {
                    shell.press(ParentAreaTags.LICENCES)
                    shell.awaitGone(AboutTestTags.EMAIL_PILL)
                    shell.press(ParentAreaTags.UP)
                    shell.await(AboutTestTags.EMAIL_PILL)
                }
                ParentSection.Diagnostics -> shell.await(DiagnosticsTestTags.SCREEN)
                else -> Unit
            }
            shell.press(ParentAreaTags.UP)
            shell.await(ParentAreaTags.SECTION_LIST)
        }
        shell.done()
        compose.waitForIdle()
        assertFalse("the flag is cleared with the parent area", shell.activityIsSecure())
        assertFalse(SecureWindowWatch.parentUiShows())
        assertEquals("the hook recorded no window without the flag", emptyList<String>(), SecureWindowWatch.recorded())
    }

    // What leaves the app.

    @Test
    fun `the About screen names this app, and its contact needs the PIN`() {
        shell.openParentArea()
        shell.openSection(ParentSection.About)
        val version = appVersionName(RuntimeEnvironment.getApplication())
        assertTrue("the version is shown: $version", version.isNotEmpty() && compose.onAllNodes(hasText(version, substring = true)).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithTag(AboutTestTags.EMAIL_ADDRESS, useUnmergedTree = true).assertTextEquals("catdadstudios@gmail.com")
        assertNull(shell.nextStartedActivity())

        shell.press(AboutTestTags.EMAIL_PILL)
        shell.await(ParentalTestTags.KEY_OK)
        assertNull("nothing leaves before the PIN", shell.nextStartedActivity())
        shell.press(ParentalTestTags.NAV_BACK)
        shell.awaitGone(ParentalTestTags.KEY_OK)
        assertNull("nothing leaves after a cancelled PIN", shell.nextStartedActivity())

        shell.press(AboutTestTags.EMAIL_PILL)
        shell.await(ParentalTestTags.KEY_OK)
        shell.typePin()
        var intent: Intent? = null
        shell.awaitThat("the mail app is started") { intent = intent ?: shell.nextStartedActivity(); intent != null }
        assertEquals(Intent.ACTION_SENDTO, intent!!.action)
        assertEquals("mailto:catdadstudios@gmail.com", intent!!.dataString)
        assertNull("an address and nothing else", intent!!.extras)
    }

    /** Sharing is off in every age band: a parent switches it on in the Features section. */
    private fun allowSharing() {
        assertFalse("sharing is off in every age band", shown(CommonFeatures.Share))
        shell.openParentArea()
        shell.openSection(ParentSection.Features)
        shell.toggleFeature(CommonFeatures.Share)
        shell.awaitThat("stored") { shell.app.flags.state.value[CommonFeatures.Share] }
        shell.done()
        shell.awaitThat("the share button is there") { shown(CommonFeatures.Share) }
    }

    private fun pressShare() {
        compose.onNodeWithText(string(R.string.sample_share)).performClick()
    }

    /** Lets what a click started run to its end: the gate's answer, the export on an IO thread, what follows on main. */
    private fun settle() {
        repeat(30) {
            compose.waitForIdle()
            Thread.sleep(10)
        }
        shell.assertWatches()
    }

    @Test
    fun `sharing is off until a parent allows it, then asks for the PIN each time, unless the parent says otherwise`() {
        allowSharing()

        // The PIN each time: cancelled, nothing leaves.
        pressShare()
        shell.await(ParentalTestTags.KEY_OK)
        assertNull(shell.nextStartedActivity())
        shell.press(ParentalTestTags.NAV_BACK)
        shell.awaitGone(ParentalTestTags.KEY_OK)
        settle()
        assertNull("no share sheet after a cancelled PIN", shell.nextStartedActivity())
        assertFalse("a share gate starts no parent session", shell.app.controls.session.isActive.value)
        // A wrong PIN: nothing either, and the prompt stays.
        pressShare()
        shell.await(ParentalTestTags.KEY_OK)
        shell.typeWrongPin()
        assertNull("no share sheet after a wrong PIN", shell.nextStartedActivity())
        shell.press(ParentalTestTags.NAV_BACK)
        shell.awaitGone(ParentalTestTags.KEY_OK)

        // "Ask for PIN each time I share" off (Security section): no prompt any more.
        shell.openParentArea()
        shell.openSection(ParentSection.Security)
        shell.press(ParentAreaTags.ASK_SHARE)
        // Switching the question off takes the PIN itself (docs/build/README.md §3.8).
        shell.await(ParentalTestTags.KEY_OK)
        assertTrue("not off before the PIN", shell.app.controls.settings.value.askPinForShare)
        shell.typePin()
        shell.awaitThat("the setting is off") { !shell.app.controls.settings.value.askPinForShare }
        shell.awaitGone(ParentalTestTags.KEY_OK)
        shell.done()
        pressShare()
        settle()
        assertFalse("no PIN prompt", shell.shows(ParentalTestTags.KEY_OK))
        assertFalse(shell.app.controls.session.isActive.value)
        // And with the feature off again there is no button to press.
        shell.openParentArea()
        shell.openSection(ParentSection.Features)
        shell.toggleFeature(CommonFeatures.Share)
        shell.done()
        shell.awaitThat("the share button is gone") { !shown(CommonFeatures.Share) }
    }

    @Test
    fun `a share after the PIN starts the share sheet with a picture from this app's own provider`() {
        // androidx FileProvider matches paths with a hard-coded '/': on a host with another separator (Windows) it
        // maps nothing, as :core:storage's FileProviderDeclarationTest says. The gate is tested above on every host.
        assumeTrue("FileProvider path matching needs a '/' file separator", File.separatorChar == '/')
        allowSharing()
        pressShare()
        shell.await(ParentalTestTags.KEY_OK)
        shell.typePin()
        var chooser: Intent? = null
        shell.awaitThat("the share sheet is started") { chooser = chooser ?: shell.nextStartedActivity(); chooser != null }
        assertShareSheet(chooser!!)
        assertNull("one share sheet", shell.nextStartedActivity())
    }

    private fun assertShareSheet(chooser: Intent) {
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(send)
        assertEquals(Intent.ACTION_SEND, send!!.action)
        assertEquals("image/png", send.type)
        @Suppress("DEPRECATION")
        val stream = send.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
        assertEquals("content", stream!!.scheme)
        assertEquals("studio.catdad.jr.sample.fileprovider", stream.authority)
        assertTrue("read access for the receiver only", send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    @Test
    fun `the Creations section shows the app's creations and deletes them only after the PIN`() {
        repeat(2) { compose.onNodeWithText(string(R.string.sample_add_sticker)).performClick() }
        compose.waitForIdle()
        val creations = SampleServices.creations(shell.app)
        assertEquals(2, creations.stickers.value)

        shell.openParentArea()
        shell.openSection(ParentSection.Creations)
        shell.await(SampleTags.CREATIONS)
        shell.press(ParentAreaTags.DELETE_ALL)
        shell.await(ParentAreaTags.DELETE_DIALOG)
        shell.press(ParentAreaTags.DELETE_CONFIRM)
        shell.await(ParentalTestTags.KEY_OK)
        assertEquals("not before the PIN", 2, creations.stickers.value)
        shell.press(ParentalTestTags.NAV_BACK)
        shell.awaitGone(ParentalTestTags.KEY_OK)
        assertEquals("not after a cancelled PIN", 2, creations.stickers.value)

        shell.press(ParentAreaTags.DELETE_ALL)
        shell.await(ParentAreaTags.DELETE_DIALOG)
        shell.press(ParentAreaTags.DELETE_CONFIRM)
        shell.await(ParentalTestTags.KEY_OK)
        shell.typePin()
        shell.awaitThat("deleted") { creations.stickers.value == 0 }
        shell.done()
    }

    @Test
    fun `the app's own section and the feature preview are plugged in`() {
        shell.openParentArea()
        assertTrue(shell.shows(ParentAreaTags.section(ParentSection.App.id)))
        shell.openSection(ParentSection.App)
        shell.await(SampleTags.APP_SECTION)
        shell.press(ParentAreaTags.UP)
        shell.openSection(ParentSection.Features)
        for (key in listOf(SampleFeatures.Stickers, SampleFeatures.StartAgain)) {
            assertTrue(key.id, shell.shows(FeaturesSectionTags.row(key)))
        }
    }

    // The shell.

    @Test
    fun `the keys that would leave the app are consumed, in the kid UI and in the parent area`() {
        fun assertConsumed(where: String) {
            shell.scenario.onActivity { activity ->
                for (code in ExitKeys.KEY_CODES) {
                    assertTrue("$where: $code down", activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)))
                    assertTrue("$where: $code up", activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)))
                }
                assertFalse("$where: no search", activity.onSearchRequested())
            }
            assertNull("$where: nothing was started", shell.nextStartedActivity())
        }
        assertConsumed("kid home")
        shell.openParentArea()
        assertConsumed("parent area")
        assertTrue("a consumed key is not an exit", shell.app.controls.session.isActive.value)
    }

    @Test
    fun `no window of the app offers autofill, and each has the key guard`() {
        fun assertGuarded(where: String) {
            compose.waitForIdle()
            val roots = SecureWindowWatch.windowViews()
            assertTrue("$where: there are windows", roots.isNotEmpty())
            for (root in roots) {
                assertEquals("$where: autofill", View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, root.importantForAutofill)
                assertTrue("$where: key guard", ExitKeys.isGuarded(root))
            }
        }
        // What the platform does when a window on top takes the focus from [root]'s window. Robolectric moves no
        // focus between windows, so the test says it; on a device it is UNCONFIRMED until the instrumented run.
        fun focusLeaves(root: View) {
            ReflectionHelpers.callInstanceMethod<Any?>(
                root.viewTreeObserver,
                "dispatchOnWindowFocusChange",
                ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false),
            )
        }
        compose.onNodeWithText(string(R.string.sample_add_sticker)).performClick()
        assertGuarded("kid home")
        lateinit var activityRoot: View
        shell.scenario.onActivity { activityRoot = it.window.decorView }

        shell.holdParentButton()
        shell.await(ParentalTestTags.KEY_OK)
        val withPrompt = SecureWindowWatch.windowViews()
        assertTrue("the PIN prompt is a window of its own", withPrompt.size >= 2)
        focusLeaves(activityRoot)
        assertGuarded("PIN prompt")
        shell.typePin()
        shell.await(ParentAreaTags.SCAFFOLD)

        shell.openSection(ParentSection.Creations)
        shell.press(ParentAreaTags.DELETE_ALL)
        shell.await(ParentAreaTags.DELETE_DIALOG)
        focusLeaves(activityRoot)
        assertGuarded("delete dialog")
        // A window on top of a dialog takes the focus from the dialog, not from the activity: the dialog passes it on.
        val dialogRoots = SecureWindowWatch.windowViews().filter { it !== activityRoot }
        shell.press(ParentAreaTags.DELETE_CONFIRM)
        shell.await(ParentalTestTags.KEY_OK)
        dialogRoots.filter { it.isAttachedToWindow }.forEach(::focusLeaves)
        focusLeaves(activityRoot)
        assertGuarded("PIN prompt over the dialog")
        shell.press(ParentalTestTags.NAV_BACK)
        shell.awaitGone(ParentalTestTags.KEY_OK)
    }
}
