package studio.catdad.jr.core.designsystem.about

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.components.KidIcons
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.CatDadJrParentTheme
import studio.catdad.jr.core.designsystem.theme.KidFonts
import studio.catdad.jr.core.testing.assertTouchTargetsAtLeast

/** The About screen, the licences screen and the privacy statement (00-shared-platform §6.7, §7.7): parent area. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h800dp")
class AboutAndLicencesTest {

    @get:Rule
    val compose = createComposeRule()

    private class RecordingUris : UriHandler {
        val opened = ArrayList<String>()

        override fun openUri(uri: String) {
            opened += uri
        }
    }

    private class FakeFont(override val weight: FontWeight) : Font {
        override val style: FontStyle = FontStyle.Normal
    }

    private val uris = RecordingUris()

    private fun showAbout(moreApps: List<MoreApp> = emptyList(), onContact: () -> Unit = {}) {
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides uris) {
                CatDadJrParentTheme(AppBrand.SKETCHPAD, systemDark = false) {
                    StudioAboutScreen(
                        appName = "CatDad Jr SketchPad",
                        version = "1.2.3",
                        tagline = "A simple, safe drawing app for young kids.",
                        studioName = "Cat Dad Studios",
                        contactEmail = "catdadstudios@gmail.com",
                        onContactClick = onContact,
                        moreApps = moreApps,
                    )
                }
            }
        }
    }

    @Test
    fun `the About screen shows the app's identity, version and contact`() {
        showAbout()
        compose.onNodeWithText("CAT DAD STUDIOS").assertExists()
        compose.onNodeWithText("CatDad Jr SketchPad").assertExists()
        compose.onNodeWithText("A simple, safe drawing app for young kids.").assertExists()
        compose.onNodeWithText("v1.2.3", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Email us", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("catdadstudios@gmail.com").assertExists()
        // v1: no cross-promotion row.
        compose.onNodeWithText("More from Cat Dad Studios").assertDoesNotExist()
        assertEquals(2, compose.assertTouchTargetsAtLeast(48.dp, where = "About"))
    }

    @Test
    fun `contacting goes through the caller, and the screen itself opens nothing`() {
        var asked = 0
        showAbout(onContact = { asked++ })
        compose.onNodeWithTag(AboutTestTags.EMAIL_PILL).assertHasClickAction().performClick()
        assertEquals(1, asked)
        compose.onNodeWithTag(AboutTestTags.EMAIL_ADDRESS).assertHasClickAction().performClick()
        assertEquals(2, asked)
        assertEquals("no link is opened by the screen: the caller's PIN gate decides", emptyList<String>(), uris.opened)
    }

    @Test
    fun `more apps appear only when the caller passes some`() {
        var opened = 0
        showAbout(moreApps = listOf(MoreApp("PixelPad", KidIcons.Palette) { opened++ }, MoreApp("NotePad", KidIcons.Star)))
        compose.onNodeWithText("More from Cat Dad Studios").assertExists()
        compose.onNodeWithText("PixelPad", useUnmergedTree = true).performClick()
        assertEquals(1, opened)
        compose.onNodeWithText("NotePad", useUnmergedTree = true).assertExists()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `the About screen lays out on a tablet too`() {
        showAbout()
        compose.onNodeWithText("CatDad Jr SketchPad").assertExists()
        compose.onNodeWithText("catdadstudios@gmail.com").assertExists()
        assertEquals(2, compose.assertTouchTargetsAtLeast(48.dp, where = "About, tablet"))
    }

    // ---- licences ----

    @Test
    fun `the shared notices list the sounds and the Apache libraries, and no font while none is bundled`() {
        val notices = Licences.shared(KidFonts.SystemFallback)
        assertTrue(notices.none { it.kind == LicenceKind.OFL_1_1 })
        assertEquals("Sound effects", notices.first().title)
        assertEquals(LicenceKind.ORIGINAL, notices.first().kind)
        assertEquals(LicenceText.None, notices.first().text)
        val apache = notices.filter { it.kind == LicenceKind.APACHE_2_0 }
        assertEquals(
            listOf("Android Jetpack (AndroidX)", "Material Design icons", "Kotlin", "kotlinx.coroutines", "kotlinx.serialization"),
            apache.map { it.title },
        )
        assertTrue(apache.all { it.text is LicenceText.Raw })
        assertEquals(notices.size, 1 + apache.size)
    }

    @Test
    fun `bundled fonts come first, each with its OFL text from the assets`() {
        val available = KidFonts.Slot.entries.map { it.file }.toSet()
        val fonts = KidFonts.resolve(available) { FakeFont(it.weight) }
        val notices = Licences.shared(fonts)
        val ofl = notices.takeWhile { it.kind == LicenceKind.OFL_1_1 }
        assertEquals(listOf("Nunito", "Fredoka", "Andika"), ofl.map { it.title })
        assertEquals(
            listOf("fonts/OFL-Nunito.txt", "fonts/OFL-Fredoka.txt", "fonts/OFL-Andika.txt"),
            ofl.map { (it.text as LicenceText.Asset).path },
        )
        val onlyNunito = Licences.shared(KidFonts.resolve(setOf("Nunito-Bold.ttf")) { FakeFont(it.weight) })
        assertEquals(listOf("Nunito"), onlyNunito.filter { it.kind == LicenceKind.OFL_1_1 }.map { it.title })
    }

    @Test
    fun `licence texts are read from resources, assets or the notice itself`() {
        val context = RuntimeEnvironment.getApplication()
        val apache = Licences.read(context, Licences.shared(KidFonts.SystemFallback).first { it.kind == LicenceKind.APACHE_2_0 }.text)!!
        assertTrue("Apache License" in apache && "Version 2.0, January 2004" in apache)
        assertTrue(apache.trimEnd().endsWith("END OF TERMS AND CONDITIONS"))
        assertEquals("MIT text", Licences.read(context, LicenceText.Inline("MIT text")))
        assertNull(Licences.read(context, LicenceText.None))
        assertNull("a missing asset is reported, not a crash", Licences.read(context, LicenceText.Asset("fonts/OFL-Missing.txt")))
        assertEquals(setOf("Apache License 2.0", "SIL Open Font License 1.1", "MIT License", "BSD License", "Original work"), LicenceKind.entries.map { it.displayName }.toSet())
    }

    private fun showLicences(notices: List<LicenceNotice>) {
        compose.setContent {
            CatDadJrParentTheme(AppBrand.SKETCHPAD, systemDark = false) { LicencesScreen(notices) }
        }
    }

    @Test
    fun `the licences screen shows the privacy statement and every notice, and opens a licence text`() {
        val notices = Licences.shared(KidFonts.SystemFallback) +
            LicenceNotice("Word list", "Copyright Example Authors", LicenceKind.MIT, LicenceText.Inline("Permission is hereby granted"))
        showLicences(notices)
        compose.onNodeWithTag(LicencesTestTags.PRIVACY).assertExists()
        compose.onNodeWithText("Nothing leaves this device. This app has no internet access.", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Licences").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("Sound effects", useUnmergedTree = true).assertExists()

        // Original work has no licence text to open.
        compose.onNodeWithTag(LicencesTestTags.notice(0)).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))

        // An Apache row opens the full text, and closes it again.
        val row = compose.onNodeWithTag(LicencesTestTags.notice(1))
        row.assertHasClickAction().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Licence hidden"))
        row.performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("Apache License", substring = true) and hasText("END OF TERMS AND CONDITIONS", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        row.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Licence shown"))
        row.performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(LicencesTestTags.text(1)).assertDoesNotExist()

        // The app's own notice, at the end of the list.
        compose.onNodeWithTag(LicencesTestTags.LIST).performScrollToNode(hasText("Word list"))
        compose.onNodeWithText("MIT License", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(LicencesTestTags.notice(notices.lastIndex)).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("Permission is hereby granted")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `licence rows meet the parent area's 48 dp minimum`() {
        showLicences(Licences.shared(KidFonts.SystemFallback))
        assertTrue(compose.assertTouchTargetsAtLeast(48.dp, where = "Licences") >= 3)
    }

    @Test
    fun `the privacy statement stands alone too`() {
        var shown by mutableStateOf(true)
        compose.setContent { CatDadJrParentTheme(AppBrand.LAUNCHER, systemDark = true) { if (shown) PrivacyStatement() } }
        compose.onNodeWithText("Privacy").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("Nothing leaves this device. This app has no internet access.").assertExists()
        shown = false
        compose.onNodeWithTag(LicencesTestTags.PRIVACY).assertDoesNotExist()
    }
}
