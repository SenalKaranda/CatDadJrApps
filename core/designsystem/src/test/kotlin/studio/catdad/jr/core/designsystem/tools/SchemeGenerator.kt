package studio.catdad.jr.core.designsystem.tools

import studio.catdad.jr.core.designsystem.theme.SchemeRole
import java.util.Locale

/**
 * Generates the committed colour schemes of `theme/GeneratedTonalSchemes.kt` (00-shared-platform §7.1: "generate full
 * light + dark tonal schemes at design time and commit them as code — no runtime colour library needed"). Test
 * sources only. `GeneratedTonalSchemesTest` fails when the committed file differs from [source]; rewrite it with
 * `./gradlew :core:designsystem:testDebugUnitTest -Pcatdad.regenerate=true`.
 *
 * Each scheme comes from a seed colour through five tonal palettes in HCT ([Hct]), then the Material 3 baseline role
 * tones ([ROLES]). The palettes are a little more colourful than Material Theme Builder's default ("tonal spot"),
 * for the "bright tonal colour" of 00 §1; contrast comes from the tones alone and is asserted by `ColorContrastTest`.
 */
internal object SchemeGenerator {

    /** One scheme to generate. [tertiarySeed]: an accent colour for the tertiary palette instead of hue + 60°. */
    class Definition(val constant: String, val id: String, val dark: Boolean, val seed: Int, val tertiarySeed: Int? = null)

    val definitions: List<Definition> = listOf(
        // The four apps' Signature colours (00 §7.1), light and dark ("Follow system" maps Signature to its dark variant).
        Definition("SketchpadLight", "sketchpad-light", false, 0xFF7A1A),
        Definition("SketchpadDark", "sketchpad-dark", true, 0xFF7A1A),
        Definition("PixelpadLight", "pixelpad-light", false, 0x00B3A6),
        Definition("PixelpadDark", "pixelpad-dark", true, 0x00B3A6),
        Definition("NotepadLight", "notepad-light", false, 0xFFC21A, tertiarySeed = 0x2F5BEA),
        Definition("NotepadDark", "notepad-dark", true, 0xFFC21A, tertiarySeed = 0x2F5BEA),
        Definition("LauncherLight", "launcher-light", false, 0x7A4DFF),
        Definition("LauncherDark", "launcher-dark", true, 0x7A4DFF),
        // The kid themes (proposals, like the brand seeds: tweak in the design pass, then regenerate).
        Definition("Ocean", "ocean", false, 0x1E88E5, tertiarySeed = 0x00B8D4),
        Definition("Jungle", "jungle", false, 0x2E9E44, tertiarySeed = 0xC6A700),
        Definition("Candy", "candy", false, 0xFF4FA3, tertiarySeed = 0x9C5CFF),
        Definition("Sunset", "sunset", false, 0xE8456B, tertiarySeed = 0xFF9E1B),
        Definition("NightSky", "night-sky", true, 0x6C7BFF, tertiarySeed = 0xFFD54F),
    )

    private enum class Palette { PRIMARY, SECONDARY, TERTIARY, NEUTRAL, NEUTRAL_VARIANT, ERROR }

    private class Tones(val palette: Palette, val light: Int, val dark: Int)

    /** The Material 3 baseline role tones, light and dark. */
    private val ROLES: Map<SchemeRole, Tones> = mapOf(
        SchemeRole.PRIMARY to Tones(Palette.PRIMARY, 40, 80),
        SchemeRole.ON_PRIMARY to Tones(Palette.PRIMARY, 100, 20),
        SchemeRole.PRIMARY_CONTAINER to Tones(Palette.PRIMARY, 90, 30),
        SchemeRole.ON_PRIMARY_CONTAINER to Tones(Palette.PRIMARY, 10, 90),
        SchemeRole.INVERSE_PRIMARY to Tones(Palette.PRIMARY, 80, 40),
        SchemeRole.SECONDARY to Tones(Palette.SECONDARY, 40, 80),
        SchemeRole.ON_SECONDARY to Tones(Palette.SECONDARY, 100, 20),
        SchemeRole.SECONDARY_CONTAINER to Tones(Palette.SECONDARY, 90, 30),
        SchemeRole.ON_SECONDARY_CONTAINER to Tones(Palette.SECONDARY, 10, 90),
        SchemeRole.TERTIARY to Tones(Palette.TERTIARY, 40, 80),
        SchemeRole.ON_TERTIARY to Tones(Palette.TERTIARY, 100, 20),
        SchemeRole.TERTIARY_CONTAINER to Tones(Palette.TERTIARY, 90, 30),
        SchemeRole.ON_TERTIARY_CONTAINER to Tones(Palette.TERTIARY, 10, 90),
        SchemeRole.BACKGROUND to Tones(Palette.NEUTRAL, 98, 6),
        SchemeRole.ON_BACKGROUND to Tones(Palette.NEUTRAL, 10, 90),
        SchemeRole.SURFACE to Tones(Palette.NEUTRAL, 98, 6),
        SchemeRole.ON_SURFACE to Tones(Palette.NEUTRAL, 10, 90),
        SchemeRole.SURFACE_VARIANT to Tones(Palette.NEUTRAL_VARIANT, 90, 30),
        SchemeRole.ON_SURFACE_VARIANT to Tones(Palette.NEUTRAL_VARIANT, 30, 80),
        SchemeRole.SURFACE_TINT to Tones(Palette.PRIMARY, 40, 80),
        SchemeRole.INVERSE_SURFACE to Tones(Palette.NEUTRAL, 20, 90),
        SchemeRole.INVERSE_ON_SURFACE to Tones(Palette.NEUTRAL, 95, 20),
        SchemeRole.ERROR to Tones(Palette.ERROR, 40, 80),
        SchemeRole.ON_ERROR to Tones(Palette.ERROR, 100, 20),
        SchemeRole.ERROR_CONTAINER to Tones(Palette.ERROR, 90, 30),
        SchemeRole.ON_ERROR_CONTAINER to Tones(Palette.ERROR, 10, 90),
        SchemeRole.OUTLINE to Tones(Palette.NEUTRAL_VARIANT, 50, 60),
        SchemeRole.OUTLINE_VARIANT to Tones(Palette.NEUTRAL_VARIANT, 80, 30),
        SchemeRole.SCRIM to Tones(Palette.NEUTRAL, 0, 0),
        SchemeRole.SURFACE_BRIGHT to Tones(Palette.NEUTRAL, 98, 24),
        SchemeRole.SURFACE_DIM to Tones(Palette.NEUTRAL, 87, 6),
        SchemeRole.SURFACE_CONTAINER to Tones(Palette.NEUTRAL, 94, 12),
        SchemeRole.SURFACE_CONTAINER_HIGH to Tones(Palette.NEUTRAL, 92, 17),
        SchemeRole.SURFACE_CONTAINER_HIGHEST to Tones(Palette.NEUTRAL, 90, 22),
        SchemeRole.SURFACE_CONTAINER_LOW to Tones(Palette.NEUTRAL, 96, 10),
        SchemeRole.SURFACE_CONTAINER_LOWEST to Tones(Palette.NEUTRAL, 100, 4),
        // Fixed roles are the same in light and dark.
        SchemeRole.PRIMARY_FIXED to Tones(Palette.PRIMARY, 90, 90),
        SchemeRole.PRIMARY_FIXED_DIM to Tones(Palette.PRIMARY, 80, 80),
        SchemeRole.ON_PRIMARY_FIXED to Tones(Palette.PRIMARY, 10, 10),
        SchemeRole.ON_PRIMARY_FIXED_VARIANT to Tones(Palette.PRIMARY, 30, 30),
        SchemeRole.SECONDARY_FIXED to Tones(Palette.SECONDARY, 90, 90),
        SchemeRole.SECONDARY_FIXED_DIM to Tones(Palette.SECONDARY, 80, 80),
        SchemeRole.ON_SECONDARY_FIXED to Tones(Palette.SECONDARY, 10, 10),
        SchemeRole.ON_SECONDARY_FIXED_VARIANT to Tones(Palette.SECONDARY, 30, 30),
        SchemeRole.TERTIARY_FIXED to Tones(Palette.TERTIARY, 90, 90),
        SchemeRole.TERTIARY_FIXED_DIM to Tones(Palette.TERTIARY, 80, 80),
        SchemeRole.ON_TERTIARY_FIXED to Tones(Palette.TERTIARY, 10, 10),
        SchemeRole.ON_TERTIARY_FIXED_VARIANT to Tones(Palette.TERTIARY, 30, 30),
    )

    /** The colours of [definition], one per [SchemeRole], in enum order, as 0xRRGGBB. */
    fun colors(definition: Definition): IntArray {
        val seed = Cam16.of(definition.seed)
        val tertiary = definition.tertiarySeed?.let(Cam16::of)
        // hue and chroma per palette: a vivid primary (at least 48, as much as the seed has), a clearly tinted
        // secondary, an accent, and two faintly tinted neutrals.
        val palettes: Map<Palette, Pair<Double, Double>> = mapOf(
            Palette.PRIMARY to (seed.hue to maxOf(48.0, seed.chroma)),
            Palette.SECONDARY to (seed.hue to 24.0),
            Palette.TERTIARY to if (tertiary != null) tertiary.hue to maxOf(40.0, tertiary.chroma) else (seed.hue + 60.0) to 32.0,
            Palette.NEUTRAL to (seed.hue to 6.0),
            Palette.NEUTRAL_VARIANT to (seed.hue to 10.0),
            Palette.ERROR to (25.0 to 84.0),
        )
        return IntArray(SchemeRole.entries.size) { index ->
            val tones = ROLES.getValue(SchemeRole.entries[index])
            val (hue, chroma) = palettes.getValue(tones.palette)
            Hct.toRgb(hue, chroma, (if (definition.dark) tones.dark else tones.light).toDouble())
        }
    }

    /** The whole of `GeneratedTonalSchemes.kt`. Deterministic: same definitions, same text. */
    fun source(): String = buildString {
        append("// GENERATED FILE - do not edit by hand.\n")
        append("// Written by SchemeGenerator (core/designsystem/src/test/kotlin/.../tools/SchemeGenerator.kt) from the seed\n")
        append("// colours listed there (00-shared-platform §7.1). To change a colour: edit the seed, then run\n")
        append("//     ./gradlew :core:designsystem:testDebugUnitTest -Pcatdad.regenerate=true\n")
        append("// GeneratedTonalSchemesTest fails while this file and the generator disagree.\n")
        append("package studio.catdad.jr.core.designsystem.theme\n\n")
        append("internal object GeneratedTonalSchemes {\n")
        for (definition in definitions) {
            val colors = colors(definition)
            append("\n    /** Seed #").append(hex(definition.seed))
            definition.tertiarySeed?.let { append(", tertiary seed #").append(hex(it)) }
            append(if (definition.dark) "; dark." else "; light.").append(" */\n")
            append("    val ").append(definition.constant).append(": TonalScheme = TonalScheme(\n")
            append("        id = \"").append(definition.id).append("\",\n")
            append("        isDark = ").append(definition.dark).append(",\n")
            append("        rgb = intArrayOf(\n")
            for (role in SchemeRole.entries) {
                append("            0x").append(hex(colors[role.ordinal])).append(", // ").append(role.name).append('\n')
            }
            append("        ),\n    )\n")
        }
        append("\n    val all: List<TonalScheme> = listOf(\n")
        for (definition in definitions) append("        ").append(definition.constant).append(",\n")
        append("    )\n}\n")
    }

    private fun hex(rgb: Int): String = String.format(Locale.ROOT, "%06X", rgb)
}
