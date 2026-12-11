package studio.catdad.jr.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** The two type scales (00-shared-platform §7.2). Sizes are `sp`: they follow the system font scale, up to 200 %. */
object KidTypography {
    /** No kid-facing text is smaller than this. */
    val MinimumKidTextSize: TextUnit = 20.sp

    /**
     * The kid scale: every style is at least [MinimumKidTextSize], so any Material component used in kid UI is
     * readable too. Display and headline styles use the display family, the rest the UI family, in heavy weights.
     */
    fun kid(fonts: KidFonts): Typography {
        fun display(size: Int, line: Int) = style(fonts.display, FontWeight.SemiBold, size, line)
        fun ui(weight: FontWeight, size: Int, line: Int) = style(fonts.ui, weight, size, line)
        val base = Typography(
            displayLarge = display(56, 64),
            displayMedium = display(48, 56),
            displaySmall = display(40, 48),
            headlineLarge = display(36, 44),
            headlineMedium = display(32, 40),
            headlineSmall = display(28, 36),
            titleLarge = ui(FontWeight.ExtraBold, 26, 32),
            titleMedium = ui(FontWeight.ExtraBold, 24, 30),
            titleSmall = ui(FontWeight.Bold, 22, 28),
            bodyLarge = ui(FontWeight.SemiBold, 24, 32),
            bodyMedium = ui(FontWeight.SemiBold, 22, 30),
            bodySmall = ui(FontWeight.SemiBold, 20, 28),
            labelLarge = ui(FontWeight.Bold, 22, 28),
            labelMedium = ui(FontWeight.Bold, 20, 26),
            labelSmall = ui(FontWeight.Bold, 20, 26),
        )
        // The emphasized styles of Material 3 Expressive: the same sizes, one step heavier.
        return base.copy(
            displayLargeEmphasized = base.displayLarge.copy(fontWeight = FontWeight.Bold),
            displayMediumEmphasized = base.displayMedium.copy(fontWeight = FontWeight.Bold),
            displaySmallEmphasized = base.displaySmall.copy(fontWeight = FontWeight.Bold),
            headlineLargeEmphasized = base.headlineLarge.copy(fontWeight = FontWeight.Bold),
            headlineMediumEmphasized = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
            headlineSmallEmphasized = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
            titleLargeEmphasized = base.titleLarge.copy(fontWeight = FontWeight.Black),
            titleMediumEmphasized = base.titleMedium.copy(fontWeight = FontWeight.Black),
            titleSmallEmphasized = base.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
            bodyLargeEmphasized = base.bodyLarge.copy(fontWeight = FontWeight.Bold),
            bodyMediumEmphasized = base.bodyMedium.copy(fontWeight = FontWeight.Bold),
            bodySmallEmphasized = base.bodySmall.copy(fontWeight = FontWeight.Bold),
            labelLargeEmphasized = base.labelLarge.copy(fontWeight = FontWeight.ExtraBold),
            labelMediumEmphasized = base.labelMedium.copy(fontWeight = FontWeight.ExtraBold),
            labelSmallEmphasized = base.labelSmall.copy(fontWeight = FontWeight.ExtraBold),
        )
    }

    /** The parent scale: the standard Material 3 sizes, weights and line heights, in the UI family. */
    fun parent(fonts: KidFonts): Typography {
        val standard = Typography()
        return standard.let {
            Typography(
                displayLarge = it.displayLarge.copy(fontFamily = fonts.ui),
                displayMedium = it.displayMedium.copy(fontFamily = fonts.ui),
                displaySmall = it.displaySmall.copy(fontFamily = fonts.ui),
                headlineLarge = it.headlineLarge.copy(fontFamily = fonts.ui),
                headlineMedium = it.headlineMedium.copy(fontFamily = fonts.ui),
                headlineSmall = it.headlineSmall.copy(fontFamily = fonts.ui),
                titleLarge = it.titleLarge.copy(fontFamily = fonts.ui),
                titleMedium = it.titleMedium.copy(fontFamily = fonts.ui),
                titleSmall = it.titleSmall.copy(fontFamily = fonts.ui),
                bodyLarge = it.bodyLarge.copy(fontFamily = fonts.ui),
                bodyMedium = it.bodyMedium.copy(fontFamily = fonts.ui),
                bodySmall = it.bodySmall.copy(fontFamily = fonts.ui),
                labelLarge = it.labelLarge.copy(fontFamily = fonts.ui),
                labelMedium = it.labelMedium.copy(fontFamily = fonts.ui),
                labelSmall = it.labelSmall.copy(fontFamily = fonts.ui),
                displayLargeEmphasized = it.displayLargeEmphasized.copy(fontFamily = fonts.ui),
                displayMediumEmphasized = it.displayMediumEmphasized.copy(fontFamily = fonts.ui),
                displaySmallEmphasized = it.displaySmallEmphasized.copy(fontFamily = fonts.ui),
                headlineLargeEmphasized = it.headlineLargeEmphasized.copy(fontFamily = fonts.ui),
                headlineMediumEmphasized = it.headlineMediumEmphasized.copy(fontFamily = fonts.ui),
                headlineSmallEmphasized = it.headlineSmallEmphasized.copy(fontFamily = fonts.ui),
                titleLargeEmphasized = it.titleLargeEmphasized.copy(fontFamily = fonts.ui),
                titleMediumEmphasized = it.titleMediumEmphasized.copy(fontFamily = fonts.ui),
                titleSmallEmphasized = it.titleSmallEmphasized.copy(fontFamily = fonts.ui),
                bodyLargeEmphasized = it.bodyLargeEmphasized.copy(fontFamily = fonts.ui),
                bodyMediumEmphasized = it.bodyMediumEmphasized.copy(fontFamily = fonts.ui),
                bodySmallEmphasized = it.bodySmallEmphasized.copy(fontFamily = fonts.ui),
                labelLargeEmphasized = it.labelLargeEmphasized.copy(fontFamily = fonts.ui),
                labelMediumEmphasized = it.labelMediumEmphasized.copy(fontFamily = fonts.ui),
                labelSmallEmphasized = it.labelSmallEmphasized.copy(fontFamily = fonts.ui),
            )
        }
    }

    /** Every style of [typography], by name: the fifteen baseline styles and their emphasized variants. */
    fun allStyles(typography: Typography): Map<String, TextStyle> = linkedMapOf(
        "displayLarge" to typography.displayLarge,
        "displayMedium" to typography.displayMedium,
        "displaySmall" to typography.displaySmall,
        "headlineLarge" to typography.headlineLarge,
        "headlineMedium" to typography.headlineMedium,
        "headlineSmall" to typography.headlineSmall,
        "titleLarge" to typography.titleLarge,
        "titleMedium" to typography.titleMedium,
        "titleSmall" to typography.titleSmall,
        "bodyLarge" to typography.bodyLarge,
        "bodyMedium" to typography.bodyMedium,
        "bodySmall" to typography.bodySmall,
        "labelLarge" to typography.labelLarge,
        "labelMedium" to typography.labelMedium,
        "labelSmall" to typography.labelSmall,
        "displayLargeEmphasized" to typography.displayLargeEmphasized,
        "displayMediumEmphasized" to typography.displayMediumEmphasized,
        "displaySmallEmphasized" to typography.displaySmallEmphasized,
        "headlineLargeEmphasized" to typography.headlineLargeEmphasized,
        "headlineMediumEmphasized" to typography.headlineMediumEmphasized,
        "headlineSmallEmphasized" to typography.headlineSmallEmphasized,
        "titleLargeEmphasized" to typography.titleLargeEmphasized,
        "titleMediumEmphasized" to typography.titleMediumEmphasized,
        "titleSmallEmphasized" to typography.titleSmallEmphasized,
        "bodyLargeEmphasized" to typography.bodyLargeEmphasized,
        "bodyMediumEmphasized" to typography.bodyMediumEmphasized,
        "bodySmallEmphasized" to typography.bodySmallEmphasized,
        "labelLargeEmphasized" to typography.labelLargeEmphasized,
        "labelMediumEmphasized" to typography.labelMediumEmphasized,
        "labelSmallEmphasized" to typography.labelSmallEmphasized,
    )

    private fun style(family: FontFamily, weight: FontWeight, size: Int, line: Int): TextStyle =
        TextStyle(fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)
}
