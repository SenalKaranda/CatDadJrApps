package studio.catdad.jr.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Every colour role of a Material 3 [ColorScheme], in the order the generated schemes store them
 * ([GeneratedTonalSchemes]). Internal: the UI reads colours from `MaterialTheme.colorScheme`.
 */
internal enum class SchemeRole {
    PRIMARY, ON_PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER, INVERSE_PRIMARY,
    SECONDARY, ON_SECONDARY, SECONDARY_CONTAINER, ON_SECONDARY_CONTAINER,
    TERTIARY, ON_TERTIARY, TERTIARY_CONTAINER, ON_TERTIARY_CONTAINER,
    BACKGROUND, ON_BACKGROUND, SURFACE, ON_SURFACE, SURFACE_VARIANT, ON_SURFACE_VARIANT, SURFACE_TINT,
    INVERSE_SURFACE, INVERSE_ON_SURFACE,
    ERROR, ON_ERROR, ERROR_CONTAINER, ON_ERROR_CONTAINER,
    OUTLINE, OUTLINE_VARIANT, SCRIM,
    SURFACE_BRIGHT, SURFACE_DIM, SURFACE_CONTAINER, SURFACE_CONTAINER_HIGH, SURFACE_CONTAINER_HIGHEST,
    SURFACE_CONTAINER_LOW, SURFACE_CONTAINER_LOWEST,
    PRIMARY_FIXED, PRIMARY_FIXED_DIM, ON_PRIMARY_FIXED, ON_PRIMARY_FIXED_VARIANT,
    SECONDARY_FIXED, SECONDARY_FIXED_DIM, ON_SECONDARY_FIXED, ON_SECONDARY_FIXED_VARIANT,
    TERTIARY_FIXED, TERTIARY_FIXED_DIM, ON_TERTIARY_FIXED, ON_TERTIARY_FIXED_VARIANT,
}

/**
 * One committed tonal scheme (00-shared-platform §7.1): an opaque sRGB colour (0xRRGGBB) for every [SchemeRole].
 * Generated at design time by `SchemeGenerator` (test sources); the apps carry no colour library.
 */
@Immutable
internal class TonalScheme(
    /** Stable name, e.g. `sketchpad-light`, `ocean`, `night-sky`. */
    val id: String,
    val isDark: Boolean,
    private val rgb: IntArray,
) {
    init {
        require(rgb.size == SchemeRole.entries.size) { "$id: ${rgb.size} colours for ${SchemeRole.entries.size} roles" }
    }

    /** The colour of [role] as 0xRRGGBB. */
    fun rgb(role: SchemeRole): Int = rgb[role.ordinal]

    private fun color(role: SchemeRole): Color = Color(0xFF000000.toInt() or rgb[role.ordinal])

    /** The Material 3 scheme. Built once per [TonalScheme] ([KidColorSchemes] caches it). */
    fun toColorScheme(): ColorScheme = ColorScheme(
        primary = color(SchemeRole.PRIMARY),
        onPrimary = color(SchemeRole.ON_PRIMARY),
        primaryContainer = color(SchemeRole.PRIMARY_CONTAINER),
        onPrimaryContainer = color(SchemeRole.ON_PRIMARY_CONTAINER),
        inversePrimary = color(SchemeRole.INVERSE_PRIMARY),
        secondary = color(SchemeRole.SECONDARY),
        onSecondary = color(SchemeRole.ON_SECONDARY),
        secondaryContainer = color(SchemeRole.SECONDARY_CONTAINER),
        onSecondaryContainer = color(SchemeRole.ON_SECONDARY_CONTAINER),
        tertiary = color(SchemeRole.TERTIARY),
        onTertiary = color(SchemeRole.ON_TERTIARY),
        tertiaryContainer = color(SchemeRole.TERTIARY_CONTAINER),
        onTertiaryContainer = color(SchemeRole.ON_TERTIARY_CONTAINER),
        background = color(SchemeRole.BACKGROUND),
        onBackground = color(SchemeRole.ON_BACKGROUND),
        surface = color(SchemeRole.SURFACE),
        onSurface = color(SchemeRole.ON_SURFACE),
        surfaceVariant = color(SchemeRole.SURFACE_VARIANT),
        onSurfaceVariant = color(SchemeRole.ON_SURFACE_VARIANT),
        surfaceTint = color(SchemeRole.SURFACE_TINT),
        inverseSurface = color(SchemeRole.INVERSE_SURFACE),
        inverseOnSurface = color(SchemeRole.INVERSE_ON_SURFACE),
        error = color(SchemeRole.ERROR),
        onError = color(SchemeRole.ON_ERROR),
        errorContainer = color(SchemeRole.ERROR_CONTAINER),
        onErrorContainer = color(SchemeRole.ON_ERROR_CONTAINER),
        outline = color(SchemeRole.OUTLINE),
        outlineVariant = color(SchemeRole.OUTLINE_VARIANT),
        scrim = color(SchemeRole.SCRIM),
        surfaceBright = color(SchemeRole.SURFACE_BRIGHT),
        surfaceDim = color(SchemeRole.SURFACE_DIM),
        surfaceContainer = color(SchemeRole.SURFACE_CONTAINER),
        surfaceContainerHigh = color(SchemeRole.SURFACE_CONTAINER_HIGH),
        surfaceContainerHighest = color(SchemeRole.SURFACE_CONTAINER_HIGHEST),
        surfaceContainerLow = color(SchemeRole.SURFACE_CONTAINER_LOW),
        surfaceContainerLowest = color(SchemeRole.SURFACE_CONTAINER_LOWEST),
        primaryFixed = color(SchemeRole.PRIMARY_FIXED),
        primaryFixedDim = color(SchemeRole.PRIMARY_FIXED_DIM),
        onPrimaryFixed = color(SchemeRole.ON_PRIMARY_FIXED),
        onPrimaryFixedVariant = color(SchemeRole.ON_PRIMARY_FIXED_VARIANT),
        secondaryFixed = color(SchemeRole.SECONDARY_FIXED),
        secondaryFixedDim = color(SchemeRole.SECONDARY_FIXED_DIM),
        onSecondaryFixed = color(SchemeRole.ON_SECONDARY_FIXED),
        onSecondaryFixedVariant = color(SchemeRole.ON_SECONDARY_FIXED_VARIANT),
        tertiaryFixed = color(SchemeRole.TERTIARY_FIXED),
        tertiaryFixedDim = color(SchemeRole.TERTIARY_FIXED_DIM),
        onTertiaryFixed = color(SchemeRole.ON_TERTIARY_FIXED),
        onTertiaryFixedVariant = color(SchemeRole.ON_TERTIARY_FIXED_VARIANT),
    )
}
