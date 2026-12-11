package studio.catdad.jr.core.designsystem.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.designsystem.theme.SchemeRole.*
import studio.catdad.jr.core.designsystem.tools.contrastRatio

/**
 * WCAG contrast of every committed scheme (00-shared-platform §7.1, §10.3): text at least 4.5:1 (AA) for every
 * on-colour / colour pair, UI elements (icons, outlines, the colours that carry a control) at least 3:1.
 */
class ColorContrastTest {

    /** Every "on" role with every colour that text or icons of that role sit on. */
    private val textPairs: List<Pair<SchemeRole, SchemeRole>> = buildList {
        add(ON_PRIMARY to PRIMARY)
        add(ON_PRIMARY_CONTAINER to PRIMARY_CONTAINER)
        add(ON_SECONDARY to SECONDARY)
        add(ON_SECONDARY_CONTAINER to SECONDARY_CONTAINER)
        add(ON_TERTIARY to TERTIARY)
        add(ON_TERTIARY_CONTAINER to TERTIARY_CONTAINER)
        add(ON_ERROR to ERROR)
        add(ON_ERROR_CONTAINER to ERROR_CONTAINER)
        add(ON_BACKGROUND to BACKGROUND)
        add(INVERSE_ON_SURFACE to INVERSE_SURFACE)
        // The undo snackbar's button: inverse-surface ink on the inverse primary.
        add(INVERSE_SURFACE to INVERSE_PRIMARY)
        // Primary-coloured text (the About screen's studio name and address, licence names).
        add(PRIMARY to SURFACE)
        add(PRIMARY to BACKGROUND)
        add(ON_SURFACE_VARIANT to SURFACE_VARIANT)
        for (surface in SURFACES) {
            add(ON_SURFACE to surface)
            add(ON_SURFACE_VARIANT to surface)
        }
        add(ON_PRIMARY_FIXED to PRIMARY_FIXED)
        add(ON_PRIMARY_FIXED to PRIMARY_FIXED_DIM)
        add(ON_PRIMARY_FIXED_VARIANT to PRIMARY_FIXED)
        add(ON_PRIMARY_FIXED_VARIANT to PRIMARY_FIXED_DIM)
        add(ON_SECONDARY_FIXED to SECONDARY_FIXED)
        add(ON_SECONDARY_FIXED to SECONDARY_FIXED_DIM)
        add(ON_SECONDARY_FIXED_VARIANT to SECONDARY_FIXED)
        add(ON_SECONDARY_FIXED_VARIANT to SECONDARY_FIXED_DIM)
        add(ON_TERTIARY_FIXED to TERTIARY_FIXED)
        add(ON_TERTIARY_FIXED to TERTIARY_FIXED_DIM)
        add(ON_TERTIARY_FIXED_VARIANT to TERTIARY_FIXED)
        add(ON_TERTIARY_FIXED_VARIANT to TERTIARY_FIXED_DIM)
    }

    /** The colours that draw a control, an icon or a boundary, on every surface they can sit on. */
    private val uiPairs: List<Pair<SchemeRole, SchemeRole>> = buildList {
        for (surface in SURFACES) {
            for (role in listOf(PRIMARY, SECONDARY, TERTIARY, ERROR, OUTLINE)) add(role to surface)
        }
        add(INVERSE_PRIMARY to INVERSE_SURFACE)
    }

    @Test
    fun `text pairs are at least 4_5 to 1 in every scheme`() = assertContrast(textPairs, 4.5)

    @Test
    fun `UI pairs are at least 3 to 1 in every scheme`() = assertContrast(uiPairs, 3.0)

    private fun assertContrast(pairs: List<Pair<SchemeRole, SchemeRole>>, minimum: Double) {
        val failures = ArrayList<String>()
        for (scheme in KidColorSchemes.all) {
            for ((foreground, background) in pairs) {
                val ratio = contrastRatio(scheme.rgb(foreground), scheme.rgb(background))
                if (ratio < minimum) failures += "${scheme.id}: $foreground on $background is %.2f:1".format(ratio)
            }
        }
        assertTrue("below $minimum:1:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `there are thirteen schemes, and only Night Sky and the Signature dark variants are dark`() {
        assertEquals(13, KidColorSchemes.all.size)
        assertEquals(KidColorSchemes.all.size, KidColorSchemes.all.map { it.id }.toSet().size)
        for (brand in AppBrand.entries) {
            assertTrue(brand.dark.isDark)
            assertTrue(!brand.light.isDark)
            for (theme in KidTheme.entries) {
                assertEquals("$theme", theme.isDark, theme.tonalScheme(brand, signatureDark = false).isDark)
            }
        }
    }

    @Test
    fun `the contrast formula is WCAG's`() {
        assertEquals(21.0, contrastRatio(0x000000, 0xFFFFFF), 0.01)
        assertEquals(1.0, contrastRatio(0x777777, 0x777777), 0.0001)
        // #767676 on white is the classic "just AA" grey.
        assertEquals(4.54, contrastRatio(0x767676, 0xFFFFFF), 0.01)
    }

    @Test
    fun `follow system maps only Signature to its dark variant`() {
        for (brand in AppBrand.entries) {
            assertEquals(KidColorSchemes.scheme(brand, KidTheme.SIGNATURE, signatureDark = true), KidColorSchemes.resolve(brand, KidTheme.SIGNATURE, followSystem = true, systemDark = true))
            assertEquals(KidColorSchemes.scheme(brand, KidTheme.SIGNATURE), KidColorSchemes.resolve(brand, KidTheme.SIGNATURE, followSystem = true, systemDark = false))
            assertEquals(KidColorSchemes.scheme(brand, KidTheme.SIGNATURE), KidColorSchemes.resolve(brand, KidTheme.SIGNATURE, followSystem = false, systemDark = true))
            for (theme in KidTheme.entries - KidTheme.SIGNATURE) {
                assertEquals(KidColorSchemes.scheme(brand, theme), KidColorSchemes.resolve(brand, theme, followSystem = true, systemDark = true))
            }
        }
        assertTrue(KidColorSchemes.isDark(KidTheme.NIGHT_SKY, followSystem = false, systemDark = false))
        assertTrue(KidColorSchemes.isDark(KidTheme.SIGNATURE, followSystem = true, systemDark = true))
        assertTrue(!KidColorSchemes.isDark(KidTheme.OCEAN, followSystem = true, systemDark = true))
    }

    private companion object {
        val SURFACES = listOf(
            SURFACE, BACKGROUND, SURFACE_BRIGHT, SURFACE_DIM, SURFACE_CONTAINER_LOWEST, SURFACE_CONTAINER_LOW,
            SURFACE_CONTAINER, SURFACE_CONTAINER_HIGH, SURFACE_CONTAINER_HIGHEST,
        )
    }
}
