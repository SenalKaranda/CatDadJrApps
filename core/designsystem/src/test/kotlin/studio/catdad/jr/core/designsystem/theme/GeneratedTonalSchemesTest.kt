package studio.catdad.jr.core.designsystem.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.designsystem.tools.Cam16
import studio.catdad.jr.core.designsystem.tools.Hct
import studio.catdad.jr.core.designsystem.tools.Regenerate
import studio.catdad.jr.core.designsystem.tools.SchemeGenerator
import studio.catdad.jr.core.designsystem.tools.lstarOf
import java.io.File
import kotlin.math.abs

/** The committed schemes are exactly what the generator writes, and the generator's colour maths is right. */
class GeneratedTonalSchemesTest {

    private val file = File(Regenerate.moduleDir, "src/main/kotlin/studio/catdad/jr/core/designsystem/theme/GeneratedTonalSchemes.kt")

    @Test
    fun `the committed schemes are the generator's output`() {
        val expected = SchemeGenerator.source()
        if (Regenerate.requested) file.writeText(expected)
        assertEquals(
            "GeneratedTonalSchemes.kt differs from SchemeGenerator: run with -Pcatdad.regenerate=true and commit the result",
            expected,
            file.readText().replace("\r\n", "\n"),
        )
    }

    @Test
    fun `the compiled schemes are the generator's output`() {
        if (Regenerate.requested) return // the file was just rewritten; this run still has the old classes
        assertEquals(SchemeGenerator.definitions.map { it.id }, GeneratedTonalSchemes.all.map { it.id })
        for ((definition, scheme) in SchemeGenerator.definitions.zip(GeneratedTonalSchemes.all)) {
            assertEquals(definition.id, definition.dark, scheme.isDark)
            val colors = SchemeGenerator.colors(definition)
            for (role in SchemeRole.entries) assertEquals("${definition.id} $role", colors[role.ordinal], scheme.rgb(role))
        }
    }

    @Test
    fun `CAM16 of sRGB red, green and blue has the known values`() {
        // The reference values of the CAM16 model for the sRGB primaries under HCT's viewing conditions.
        assertCam(0xFF0000, j = 46.445, chroma = 113.357, hue = 27.408)
        assertCam(0x00FF00, j = 79.331, chroma = 108.410, hue = 142.139)
        assertCam(0x0000FF, j = 25.465, chroma = 87.230, hue = 282.788)
        val white = Cam16.of(0xFFFFFF)
        assertEquals(100.0, white.j, 0.01)
        assertTrue("white has almost no chroma: ${white.chroma}", white.chroma < 3.0)
    }

    private fun assertCam(rgb: Int, j: Double, chroma: Double, hue: Double) {
        val cam = Cam16.of(rgb)
        assertEquals("J", j, cam.j, 0.01)
        assertEquals("chroma", chroma, cam.chroma, 0.01)
        assertEquals("hue", hue, cam.hue, 0.01)
    }

    @Test
    fun `HCT to sRGB gives the asked tone and hue, and round-trips colours inside sRGB`() {
        for (hue in 0 until 360 step 15) {
            for (tone in listOf(4, 10, 20, 30, 40, 50, 60, 80, 90, 95, 98)) {
                for (chroma in listOf(0.0, 6.0, 24.0, 48.0, 120.0)) {
                    val rgb = Hct.toRgb(hue.toDouble(), chroma, tone.toDouble())
                    assertEquals("tone of h$hue c$chroma t$tone", tone.toDouble(), lstarOf(rgb), 0.75)
                    val cam = Cam16.of(rgb)
                    assertTrue("chroma of h$hue c$chroma t$tone is ${cam.chroma}", cam.chroma <= chroma + 2.5)
                    if (cam.chroma > 8.0) {
                        val delta = abs(((cam.hue - hue + 540.0) % 360.0) - 180.0)
                        assertTrue("hue of h$hue c$chroma t$tone is ${cam.hue}", delta < 4.0)
                    }
                }
            }
        }
        // A colour that is inside sRGB comes back as itself (within rounding).
        for (rgb in listOf(0xFF7A1A, 0x00B3A6, 0xFFC21A, 0x7A4DFF, 0x2F5BEA, 0x808080, 0x123456)) {
            val cam = Cam16.of(rgb)
            val back = Hct.toRgb(cam.hue, cam.chroma, lstarOf(rgb))
            for (shift in listOf(16, 8, 0)) {
                assertTrue("${Integer.toHexString(rgb)} -> ${Integer.toHexString(back)}", abs((rgb shr shift and 0xFF) - (back shr shift and 0xFF)) <= 2)
            }
        }
    }

    @Test
    fun `black and white ends`() {
        assertEquals(0x000000, Hct.toRgb(120.0, 48.0, 0.0))
        assertEquals(0xFFFFFF, Hct.toRgb(120.0, 48.0, 100.0))
    }
}
