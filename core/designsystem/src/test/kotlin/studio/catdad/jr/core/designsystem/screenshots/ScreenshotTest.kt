package studio.catdad.jr.core.designsystem.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import studio.catdad.jr.core.designsystem.about.Licences
import studio.catdad.jr.core.designsystem.about.LicencesScreen
import studio.catdad.jr.core.designsystem.about.StudioAboutScreen
import studio.catdad.jr.core.designsystem.components.KidUndoState
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.testing.ConfirmScreen
import studio.catdad.jr.core.designsystem.testing.DsFeatures
import studio.catdad.jr.core.designsystem.testing.HomeScreen
import studio.catdad.jr.core.designsystem.testing.KidTestContent
import studio.catdad.jr.core.designsystem.testing.KitScreen
import studio.catdad.jr.core.designsystem.testing.TextFieldScreen
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.CatDadJrParentTheme
import studio.catdad.jr.core.designsystem.theme.KidFonts
import studio.catdad.jr.core.designsystem.theme.KidTheme
import studio.catdad.jr.core.designsystem.tools.Regenerate
import java.io.File

/**
 * Screenshot tests (00-shared-platform §2, WP-C05): Roborazzi on Robolectric's native graphics, on the JVM, offline.
 *
 * The matrix: four screens of the kit × {Large, Medium, Standard} × {Signature, Night Sky} × {phone portrait,
 * tablet landscape}, plus the undo snackbar, 200 % font scale, and the parent-area screens. The reference images
 * are committed in `src/test/screenshots/`.
 *
 * Every unit-test run **verifies** them. `-Pcatdad.screenshots=record` writes them, `=compare` writes diff images to
 * `build/outputs/roborazzi/` without failing, `=off` skips them (core/designsystem/build.gradle.kts sets Roborazzi's
 * `roborazzi.test.*` system properties from that property; Roborazzi's Gradle plugin is not used).
 *
 * Each image is drawn at 1 px per dp in a box of the device's size, inside a window that is bigger than every box, so
 * a shot does not depend on the test device's screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1400dp-h900dp-mdpi")
class ScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private enum class Device(val widthDp: Int, val heightDp: Int) {
        PHONE(360, 640),
        TABLET(1280, 800),
    }

    private enum class KitShot { KIT, CONFIRM, HOME, TEXTFIELD }

    private class Frame(val device: Device, val fontScale: Float = 1f, val id: Int, val content: @Composable () -> Unit)

    private var frame: Frame? by mutableStateOf(null)
    private var frames = 0

    private val mode: String = System.getProperty("catdad.screenshots") ?: "off"

    private fun setUp() {
        compose.setContent {
            val current = frame ?: return@setContent
            key(current.id) {
                Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)) {
                    Box(Modifier.requiredSize(current.device.widthDp.dp, current.device.heightDp.dp).testTag(SHOT)) {
                        CompositionLocalProvider(LocalDensity provides Density(1f, current.fontScale), content = current.content)
                    }
                }
            }
        }
    }

    /** Shows [content] in a box of [device]'s size and verifies (or records) it as `<name>.png`. */
    private fun shoot(name: String, device: Device, fontScale: Float = 1f, settle: () -> Unit = {}, content: @Composable () -> Unit) {
        check(name in expectedNames) { "$name is not in the expected list" }
        frame = Frame(device, fontScale, frames++, content)
        compose.waitForIdle()
        settle()
        val file = File(directory, "$name.png")
        if (mode == "verify" || mode == "compare") {
            assertTrue("no reference image $file: record it with -Pcatdad.screenshots=record and commit it", file.isFile)
        }
        compose.onNodeWithTag(SHOT).captureRoboImage(file.path, options)
    }

    @Composable
    private fun Kid(size: UiSize, theme: KidTheme, content: @Composable () -> Unit) {
        // Every flag on except calm motion: labels, the mute button and the theme picker all show.
        KidTestContent(
            flags = DsFeatures.fullMotion(),
            look = LookSettings(parentTheme = theme, uiSize = size),
            brand = AppBrand.SKETCHPAD,
            content = content,
        )
    }

    @Test
    fun `the kit - sizes x themes x devices`() {
        setUp()
        for (shot in KitShot.entries) for (size in UiSize.entries) for (theme in THEMES) for (device in Device.entries) {
            shoot(kitName(shot, size, theme, device), device) {
                Kid(size, theme) {
                    when (shot) {
                        KitShot.KIT -> KitScreen()
                        KitShot.CONFIRM -> ConfirmScreen()
                        KitShot.HOME -> HomeScreen(theme = theme)
                        KitShot.TEXTFIELD -> TextFieldScreen()
                    }
                }
            }
        }
    }

    @Test
    fun `the undo snackbar, one second in`() {
        setUp()
        compose.mainClock.autoAdvance = false
        for (theme in THEMES) {
            val undo = KidUndoState()
            shoot(
                name = "undo_${theme.name.lowercase()}_phone",
                device = Device.PHONE,
                settle = {
                    compose.mainClock.advanceTimeBy(64)
                    compose.runOnUiThread { undo.show("Deleted", onUndo = {}) }
                    compose.waitForIdle()
                    compose.mainClock.advanceTimeBy(1_008) // the ring has drained by a fifth
                    compose.waitForIdle()
                },
            ) {
                Kid(UiSize.LARGE, theme) { KitScreen(undo = undo) }
            }
        }
    }

    @Test
    fun `200 percent font scale`() {
        setUp()
        shoot("fontscale200_kit_phone", Device.PHONE, fontScale = 2f) { Kid(UiSize.LARGE, KidTheme.SIGNATURE) { KitScreen() } }
        shoot("fontscale200_confirm_phone", Device.PHONE, fontScale = 2f) { Kid(UiSize.LARGE, KidTheme.SIGNATURE) { ConfirmScreen() } }
        shoot("fontscale200_textfield_phone", Device.PHONE, fontScale = 2f) { Kid(UiSize.LARGE, KidTheme.SIGNATURE) { TextFieldScreen() } }
        shoot("fontscale200_about_phone", Device.PHONE, fontScale = 2f) { CatDadJrParentTheme(AppBrand.SKETCHPAD, systemDark = false) { About() } }
    }

    @Test
    fun `the parent area - About and licences`() {
        setUp()
        shoot("about_light_phone", Device.PHONE) { CatDadJrParentTheme(AppBrand.SKETCHPAD, systemDark = false) { About() } }
        shoot("about_dark_tablet", Device.TABLET) { CatDadJrParentTheme(AppBrand.SKETCHPAD, systemDark = true) { About() } }
        shoot("licences_light_phone", Device.PHONE) {
            CatDadJrParentTheme(AppBrand.SKETCHPAD, systemDark = false) {
                androidx.compose.material3.Surface { LicencesScreen(Licences.shared(KidFonts.SystemFallback)) }
            }
        }
    }

    @Composable
    private fun About() {
        androidx.compose.material3.Surface {
            StudioAboutScreen(
                appName = "CatDad Jr SketchPad",
                version = "1.0.0",
                tagline = "A simple, safe drawing app for young kids.",
                studioName = "Cat Dad Studios",
                contactEmail = "catdadstudios@gmail.com",
                onContactClick = {},
            )
        }
    }

    @Test
    fun `the committed reference images are exactly the expected ones`() {
        assertTrue("the matrix must stay well under 200 images, it has ${expectedNames.size}", expectedNames.size < 100)
        assertEquals(48, KitShot.entries.size * UiSize.entries.size * THEMES.size * Device.entries.size)
        if (mode == "record" || mode == "off") return // being written, or not looked at
        val committed = directory.list().orEmpty().filter { it.endsWith(".png") }.map { it.removeSuffix(".png") }.toSet()
        assertEquals(
            "src/test/screenshots/ must hold exactly the expected images (record missing ones with -Pcatdad.screenshots=record, delete stale ones)",
            expectedNames.toSortedSet(),
            committed.toSortedSet(),
        )
    }

    private companion object {
        const val SHOT = "screenshot"

        /** Signature (light) and Night Sky (the dark theme). */
        val THEMES = listOf(KidTheme.SIGNATURE, KidTheme.NIGHT_SKY)

        val directory = File(Regenerate.moduleDir, "src/test/screenshots")

        /**
         * At most 0.1 % of an image's pixels may differ before a shot fails: room for anti-aliasing noise between
         * machines, far below the size of any real change (an icon is several hundred pixels).
         */
        val options = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(outputDirectoryPath = "build/outputs/roborazzi", changeThreshold = 0.001f),
        )

        fun kitName(shot: KitShot, size: UiSize, theme: KidTheme, device: Device): String =
            listOf(shot.name, size.name, theme.name, device.name).joinToString("_") { it.lowercase() }

        val expectedNames: Set<String> = buildSet {
            for (shot in KitShot.entries) for (size in UiSize.entries) for (theme in THEMES) for (device in Device.entries) {
                add(kitName(shot, size, theme, device))
            }
            for (theme in THEMES) add("undo_${theme.name.lowercase()}_phone")
            add("fontscale200_kit_phone")
            add("fontscale200_confirm_phone")
            add("fontscale200_textfield_phone")
            add("fontscale200_about_phone")
            add("about_light_phone")
            add("about_dark_tablet")
            add("licences_light_phone")
        }
    }
}
