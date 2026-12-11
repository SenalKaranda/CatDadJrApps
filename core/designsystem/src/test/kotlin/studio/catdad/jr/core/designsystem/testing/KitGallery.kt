package studio.catdad.jr.core.designsystem.testing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import studio.catdad.jr.core.designsystem.components.GalleryGrid
import studio.catdad.jr.core.designsystem.components.KidColorSwatch
import studio.catdad.jr.core.designsystem.components.KidConfirmContent
import studio.catdad.jr.core.designsystem.components.KidIconButton
import studio.catdad.jr.core.designsystem.components.KidIcons
import studio.catdad.jr.core.designsystem.components.KidMenuEntry
import studio.catdad.jr.core.designsystem.components.KidTextAction
import studio.catdad.jr.core.designsystem.components.KidTextField
import studio.catdad.jr.core.designsystem.components.KidTextMenuBar
import studio.catdad.jr.core.designsystem.components.KidThemePicker
import studio.catdad.jr.core.designsystem.components.KidToolButton
import studio.catdad.jr.core.designsystem.components.KidUndoSnackbar
import studio.catdad.jr.core.designsystem.components.KidUndoState
import studio.catdad.jr.core.designsystem.components.MuteButton
import studio.catdad.jr.core.designsystem.components.ParentButton
import studio.catdad.jr.core.designsystem.components.SwatchPattern
import studio.catdad.jr.core.designsystem.components.UndoRedoPair
import studio.catdad.jr.core.designsystem.internal.WrapRow
import studio.catdad.jr.core.designsystem.size.HandedRow
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.KidTheme

/** Fixed content for tests and screenshots: every component of the kit, in the states that matter. */
internal object KitSamples {
    val tools: List<Pair<ImageVector, String>> = listOf(
        KidIcons.Palette to "Paint",
        KidIcons.Star to "Stamps",
        KidIcons.Add to "Shapes",
        KidIcons.Delete to "Eraser",
    )

    val colors: List<Pair<Color, String>> = listOf(
        Color(0xFFE53935) to "Red",
        Color(0xFFFB8C00) to "Orange",
        Color(0xFFFDD835) to "Yellow",
        Color(0xFF43A047) to "Green",
        Color(0xFF1E88E5) to "Blue",
        Color(0xFF8E24AA) to "Purple",
        Color(0xFF212121) to "Black",
        Color(0xFFFFFFFF) to "White",
    )

    val drawings: List<String> = listOf("Drawing 1", "Drawing 2", "Drawing 3", "Drawing 4", "Drawing 5")
}

/**
 * An editor-like screen: the top bar (mute, parent button), undo / redo, a tool rail on the child's free-hand side,
 * the colour swatches, icon buttons, and the undo snackbar when [undo] has something pending.
 */
@Composable
internal fun KitScreen(
    selectedTool: Int = 0,
    selectedColor: Int = 1,
    muted: Boolean = false,
    canUndo: Boolean = true,
    canRedo: Boolean = false,
    undo: KidUndoState? = null,
    onTool: (Int) -> Unit = {},
    onColor: (Int) -> Unit = {},
    onMuted: (Boolean) -> Unit = {},
    onParent: () -> Unit = {},
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onSpeak: ((String) -> Unit)? = null,
) {
    val spacing = LocalUiSize.current.spacing
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(spacing), verticalArrangement = Arrangement.spacedBy(spacing)) {
            // Two rows: at the Large size, undo / redo, mute and the parent button do not fit a 360 dp phone side by side.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing)) {
                MuteButton(muted = muted, onMutedChange = onMuted)
                Spacer(Modifier.weight(1f))
                ParentButton(onOpen = onParent)
            }
            UndoRedoPair(canUndo = canUndo, canRedo = canRedo, onUndo = onUndo, onRedo = onRedo)
            HandedRow(
                rail = {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
                        KitSamples.tools.forEachIndexed { index, (icon, label) ->
                            KidToolButton(
                                icon = icon,
                                label = label,
                                selected = index == selectedTool,
                                onClick = { onTool(index) },
                                onSpeakLabel = onSpeak?.let { { it(label) } },
                            )
                        }
                    }
                },
            ) {
                Column(Modifier.weight(1f).padding(horizontal = spacing), verticalArrangement = Arrangement.spacedBy(spacing)) {
                    Text("Pick a colour", style = MaterialTheme.typography.titleLarge)
                    WrapRow(spacing = spacing) {
                        KitSamples.colors.forEachIndexed { index, (color, name) ->
                            KidColorSwatch(
                                color = color,
                                name = name,
                                selected = index == selectedColor,
                                onClick = { onColor(index) },
                                pattern = SwatchPattern.forIndex(index),
                                onSpeakName = onSpeak?.let { { it(name) } },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                        KidIconButton(KidIcons.Add, contentDescription = "New page", onClick = {})
                        KidIconButton(KidIcons.Delete, contentDescription = "Delete", onClick = {}, enabled = false)
                    }
                }
            }
        }
        if (undo != null) KidUndoSnackbar(undo, Modifier.align(Alignment.BottomCenter))
    }
}

/** The "Delete?" card on the app's background. */
@Composable
internal fun ConfirmScreen(onConfirm: () -> Unit = {}, onDismiss: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        KidConfirmContent(question = "Delete this drawing?", onConfirm = onConfirm, onDismiss = onDismiss, modifier = Modifier.padding(LocalUiSize.current.spacing))
    }
}

/** A home screen: the kid theme picker above the gallery. */
@Composable
internal fun HomeScreen(
    brand: AppBrand = AppBrand.SKETCHPAD,
    theme: KidTheme = KidTheme.SIGNATURE,
    drawings: List<String> = KitSamples.drawings,
    onTheme: (KidTheme) -> Unit = {},
    onOpen: (String) -> Unit = {},
    onNew: () -> Unit = {},
) {
    val spacing = LocalUiSize.current.spacing
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        KidThemePicker(brand, selected = theme, onSelect = onTheme, modifier = Modifier.padding(spacing))
        GalleryGrid(
            items = drawings,
            key = { it },
            itemDescription = { it },
            onOpen = onOpen,
            onNew = onNew,
            newDescription = "New drawing",
            modifier = Modifier.weight(1f),
        ) { name ->
            // A stand-in thumbnail: a flat tint that differs per item.
            val tint = KitSamples.colors[KitSamples.drawings.indexOf(name).coerceAtLeast(0) % KitSamples.colors.size].first
            Box(Modifier.fillMaxSize().background(tint.copy(alpha = 0.35f)))
        }
    }
}

/**
 * The text field: filled, empty (the label shows), a two-line note, disabled, and the text menu as it shows when open
 * (drawn in place here; in use it floats above the selection).
 */
@Composable
internal fun TextFieldScreen() {
    val spacing = LocalUiSize.current.spacing
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        KidTextField(rememberTextFieldState("Cat Dad"), label = "Your name", modifier = Modifier.fillMaxWidth())
        KidTextField(rememberTextFieldState(), label = "Your name", modifier = Modifier.fillMaxWidth())
        KidTextField(
            rememberTextFieldState("A cat in a hat.\nA dog on a log."),
            label = "A note",
            modifier = Modifier.fillMaxWidth(),
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2),
        )
        KidTextField(rememberTextFieldState("Locked"), label = "Your name", modifier = Modifier.fillMaxWidth(), enabled = false)
        KidTextMenuBar(KidTextAction.entries.map { action -> KidMenuEntry(action) {} }, onSpeakLabel = null)
    }
}
