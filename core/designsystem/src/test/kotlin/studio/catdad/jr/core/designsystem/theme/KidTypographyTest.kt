package studio.catdad.jr.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.designsystem.tools.Regenerate
import java.io.File

/** Typography (00-shared-platform §7.2): kid text never below 20 sp, the parent scale is Material's, the font slot. */
@RunWith(RobolectricTestRunner::class)
class KidTypographyTest {

    private class FakeFont(val file: String, override val weight: FontWeight) : Font {
        override val style: FontStyle = FontStyle.Normal
    }

    private val allFiles = KidFonts.Slot.entries.map { it.file }.toSet()

    private fun fonts(available: Set<String>) = KidFonts.resolve(available) { FakeFont(it.file, it.weight) }

    @Test
    fun `no kid text style is below 20 sp, with or without the bundled fonts`() {
        assertEquals(20f, KidTypography.MinimumKidTextSize.value, 0f)
        for (fonts in listOf(KidFonts.SystemFallback, fonts(allFiles))) {
            val styles = KidTypography.allStyles(KidTypography.kid(fonts))
            assertEquals("every Material 3 style, the emphasized ones included", 30, styles.size)
            for ((name, style) in styles) {
                assertTrue("$name is ${style.fontSize}", style.fontSize.isSp && style.fontSize.value >= 20f)
                assertTrue("$name: line height ${style.lineHeight} below its size", style.lineHeight.value >= style.fontSize.value)
            }
        }
    }

    @Test
    fun `the kid scale still has a hierarchy`() {
        val kid = KidTypography.kid(KidFonts.SystemFallback)
        assertTrue(kid.displayLarge.fontSize.value > kid.headlineLarge.fontSize.value)
        assertTrue(kid.headlineLarge.fontSize.value > kid.titleLarge.fontSize.value)
        assertTrue(kid.titleLarge.fontSize.value >= kid.bodyLarge.fontSize.value)
        assertTrue(kid.bodyLarge.fontSize.value >= kid.labelSmall.fontSize.value)
    }

    @Test
    fun `the parent area uses the standard Material 3 type scale`() {
        val material = KidTypography.allStyles(Typography())
        for (fonts in listOf(KidFonts.SystemFallback, fonts(allFiles))) {
            val parent = KidTypography.allStyles(KidTypography.parent(fonts))
            assertEquals(material.keys, parent.keys)
            for ((name, style) in parent) {
                val standard = material.getValue(name)
                assertEquals(name, standard.fontSize, style.fontSize)
                assertEquals(name, standard.lineHeight, style.lineHeight)
                assertEquals(name, standard.fontWeight, style.fontWeight)
                assertEquals(name, standard.letterSpacing, style.letterSpacing)
            }
        }
        // Without bundled fonts it is exactly Material's.
        assertEquals(Typography().bodyLarge, KidTypography.parent(KidFonts.SystemFallback).bodyLarge.copy(fontFamily = Typography().bodyLarge.fontFamily))
    }

    @Test
    fun `with no font file every family is the system font`() {
        val none = fonts(emptySet())
        assertSame(FontFamily.Default, none.ui)
        assertSame(FontFamily.Default, none.display)
        assertSame(FontFamily.Default, none.reading)
        assertTrue(none.bundledFiles.isEmpty())
        assertTrue(none.bundledFamilies.isEmpty())
        assertSame(FontFamily.Default, KidFonts.SystemFallback.ui)
    }

    @Test
    fun `each family falls back on its own, and files with other names are ignored`() {
        val some = fonts(setOf("Nunito-Regular.ttf", "Nunito-Bold.ttf", "OFL-Nunito.txt", "Comic.ttf"))
        assertNotEquals(FontFamily.Default, some.ui)
        assertSame(FontFamily.Default, some.display)
        assertSame(FontFamily.Default, some.reading)
        assertEquals(setOf("Nunito-Regular.ttf", "Nunito-Bold.ttf"), some.bundledFiles)
        assertEquals(listOf(KidFonts.Family.NUNITO), some.bundledFamilies)

        val all = fonts(allFiles)
        assertEquals(KidFonts.Family.entries, all.bundledFamilies)
        assertEquals(all.ui, KidTypography.kid(all).bodyLarge.fontFamily)
        assertEquals(all.display, KidTypography.kid(all).headlineMedium.fontFamily)
    }

    @Test
    fun `the slot matches the repository - the fonts found in assets are the fonts the theme uses`() {
        val dir = File(Regenerate.moduleDir, "src/main/assets/${KidFonts.ASSET_DIR}")
        val committed = dir.list().orEmpty().filter { it in allFiles }.toSet()
        val loaded = KidFonts.load(RuntimeEnvironment.getApplication().assets)
        assertEquals(committed, loaded.bundledFiles)
        if (committed.isEmpty()) assertSame("no font is bundled yet: the system font", FontFamily.Default, loaded.ui)
        // Every bundled family ships its licence text next to the fonts (shown on the licences screen).
        for (family in loaded.bundledFamilies) assertTrue("${family.licenceFile} is missing", File(dir, family.licenceFile).isFile)
    }

    @Test
    fun `fonts md lists every file of the slot and every licence file`() {
        val doc = File(Regenerate.moduleDir, "../../docs/licenses/fonts.md").readText()
        for (slot in KidFonts.Slot.entries) assertTrue("${slot.file} is not in docs/licenses/fonts.md", slot.file in doc)
        for (family in KidFonts.Family.entries) assertTrue("${family.licenceFile} is not in docs/licenses/fonts.md", family.licenceFile in doc)
        assertTrue("core/designsystem/src/main/assets/fonts" in doc)
    }
}
