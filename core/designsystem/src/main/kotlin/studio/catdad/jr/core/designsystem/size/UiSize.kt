package studio.catdad.jr.core.designsystem.size

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.features.AgePreset

/**
 * The UI size of the kid UI (00-shared-platform §7.3): a parent setting with a default per age preset. Young
 * children need big targets (research: about 2 cm), which phones cannot fit everywhere, so the size is a choice.
 */
enum class UiSize(
    /** Persisted in `look.pb`: never change it. */
    internal val storageId: String,
    /** The parent-facing name. */
    @StringRes val label: Int,
    /** Primary kid controls: tools, undo / redo, dialog choices. */
    val primary: Dp,
    /** Secondary controls: swatches, the mute button, small actions. */
    val secondary: Dp,
    /** The gap between controls. */
    val spacing: Dp,
) {
    /** The default for Little (4–5). */
    LARGE("large", R.string.ds_ui_size_large, primary = 96.dp, secondary = 72.dp, spacing = 16.dp),

    /** The default for Growing (6–7). */
    MEDIUM("medium", R.string.ds_ui_size_medium, primary = 80.dp, secondary = 64.dp, spacing = 12.dp),

    /** The default for Big Kid (8–9). */
    STANDARD("standard", R.string.ds_ui_size_standard, primary = 64.dp, secondary = 56.dp, spacing = 12.dp),
    ;

    companion object {
        /**
         * The default size of an age preset. [AgePreset.CUSTOM] carries no age, so it gets the biggest targets (the
         * safe side): the parent area stores the size explicitly when a preset is applied (`LookStore`), so a custom
         * toggle never changes the size by itself.
         */
        fun defaultFor(preset: AgePreset): UiSize = when (preset) {
            AgePreset.LITTLE -> LARGE
            AgePreset.GROWING -> MEDIUM
            AgePreset.BIG_KID -> STANDARD
            AgePreset.CUSTOM -> LARGE
        }

        internal fun fromStorageId(id: String?): UiSize? = entries.firstOrNull { it.storageId == id }
    }
}

/** The absolute minimum touch targets (00-shared-platform §7.3). Tests assert them with `:core:testing`'s `assertTouchTargetsAtLeast`. */
object KidTouchTargets {
    /** Anywhere in kid UI. */
    val KidMinimum: Dp = 56.dp

    /** In the parent area, and for the one parent control that sits in kid UI (the "Grown-ups" button, 00 §6.1). */
    val ParentMinimum: Dp = 48.dp
}

/** The UI size of the kid UI; `CatDadJrTheme` provides it. Outside the theme it is [UiSize.LARGE], the safe side. */
val LocalUiSize: ProvidableCompositionLocal<UiSize> = staticCompositionLocalOf { UiSize.LARGE }

/** Which hand the child uses (00-shared-platform §7.3, a parent setting): the left-handed layout mirrors tool rails. */
enum class Handedness {
    RIGHT,
    LEFT,
    ;

    /**
     * Where a tool rail goes: on the side of the free hand, so the hand that draws does not cover it. True (the
     * physical left edge) for right-handed children, false (the physical right edge) for left-handed ones. Physical,
     * not start / end: it follows the hand, not the reading direction.
     */
    val railOnLeft: Boolean get() = this == RIGHT
}

/** The child's handedness; `CatDadJrTheme` provides it from the parent's setting. */
val LocalHandedness: ProvidableCompositionLocal<Handedness> = staticCompositionLocalOf { Handedness.RIGHT }

/**
 * A row with a tool [rail] beside the [content], on the physical left for right-handed children and mirrored to the
 * physical right for left-handed ones ([LocalHandedness]). Only the order is mirrored: text and icons inside keep
 * the layout direction they had.
 */
@Composable
fun HandedRow(
    rail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    content: @Composable RowScope.() -> Unit,
) {
    val direction = LocalLayoutDirection.current
    val railOnLeft = LocalHandedness.current.railOnLeft
    // Lay the row out left to right, so "first" is the physical left, then restore the direction for the children.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier, verticalAlignment = verticalAlignment) {
            if (railOnLeft) CompositionLocalProvider(LocalLayoutDirection provides direction) { rail() }
            val scope = this
            CompositionLocalProvider(LocalLayoutDirection provides direction) { scope.content() }
            if (!railOnLeft) CompositionLocalProvider(LocalLayoutDirection provides direction) { rail() }
        }
    }
}
