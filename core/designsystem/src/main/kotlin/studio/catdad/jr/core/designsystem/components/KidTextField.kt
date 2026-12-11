package studio.catdad.jr.core.designsystem.components

import android.content.ClipboardManager
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.internal.KidClipboard
import studio.catdad.jr.core.designsystem.internal.KidImePolicy
import studio.catdad.jr.core.designsystem.internal.KidTextInputInterceptor
import studio.catdad.jr.core.designsystem.internal.forKids
import studio.catdad.jr.core.designsystem.internal.kidContentGuard
import studio.catdad.jr.core.designsystem.internal.kidLegacyMenuGuard
import studio.catdad.jr.core.designsystem.internal.kidShortcutFilter
import studio.catdad.jr.core.designsystem.size.KidTouchTargets
import studio.catdad.jr.core.designsystem.size.LocalUiSize

/**
 * The only text input of kid UI (00-shared-platform §7.4, §9.4): a `BasicTextField(TextFieldState)` with the ways out
 * of the app closed. Every kid text input uses it (NotePad builds its editor on it: [state], [inputTransformation],
 * [outputTransformation], [onTextLayout] and [decorator] are the plain BasicTextField ones).
 *
 * What it guarantees, whatever the caller passes:
 * - **Text menu:** the long-press toolbar, the selection-handle toolbar and the right-click menu show the kit's own
 *   menu with **Cut, Copy, Paste and Select all only** (whichever apply). The platform toolbar is never started, so
 *   Share, Web search, Translate, Autofill, smart-selection actions, other apps' `PROCESS_TEXT` actions and OEM extras
 *   cannot appear. Menu items play the tap sound; with [onSpeakLabel] a long-press speaks the item's name.
 * - **Clipboard:** Copy and Cut (menu, Ctrl+C / X, the keyboard's own commands) keep plain text in the kit
 *   clipboard: one for the app's KidTextFields, in memory only. The system clipboard is never written (on Android
 *   13+ that shows the system's clipboard overlay, whose Share chip and editor open other apps). Paste takes the kit
 *   clipboard, and the system clipboard's plain text only with [allowSystemClipboardPaste].
 * - **Plain text only, capped:** a paste or a drop brings plain text, at most 10,000 characters (a longer paste is
 *   cut, a longer drop refused; a caller's `InputTransformation.maxLength` applies on top). Images, URIs, intents and
 *   HTML are consumed by the field's innermost content receiver, so a `contentReceiver` on or around the field never
 *   sees them. The keyboard is told that the field takes no rich content, and keyboard GIFs, stickers and images are
 *   refused (`commitContent`).
 * - **Keyboard (IME):** `IME_FLAG_NO_PERSONALIZED_LEARNING` unless [allowPersonalizedLearning]; no full-screen
 *   keyboard editor; no suggestions or auto-correct unless `keyboardOptions.autoCorrectEnabled == true` (Compose
 *   text fields have no spell checker of their own: the suggestion strip is the keyboard's); the private IME options
 *   are only `nm` (no microphone key, for keyboards that honour it); only text, ASCII, number and decimal keyboards
 *   (anything else becomes text). Of the keys the keyboard sends, only typing and editing keys reach the field: Call,
 *   Search, Assist and every other key are swallowed. Of its menu commands, only select all, cut, copy and paste run.
 * - **Autofill:** the field is not an autofill target (`ContentDataType.None`, which the caller cannot override) and
 *   its text is marked sensitive (`isSensitiveData`), so it is left out of what autofill and non-tool accessibility
 *   services see. Belt and braces: the activity base (WP-C08) also excludes the root view from autofill.
 * - **Hardware keyboard:** only the shortcut groups in [allowedShortcuts] run; every other Ctrl or Meta chord is
 *   swallowed (deny by default). App shortcuts (NotePad's Ctrl+B / I / U) go in an `onPreviewKeyEvent` in [modifier]:
 *   it sees every key before the field does; attach it only while the feature's flag is on.
 * - **Legacy menu:** with `ComposeFoundationFlags.isNewContextMenuEnabled` off, the long-press toolbar is still the
 *   kit's, but a press with a secondary button on the field does nothing: Compose's legacy right-click menu cannot be
 *   replaced and offers Autofill, so those presses are consumed. Secondary is Compose's `isSecondaryPressed`: a
 *   mouse's right button, or a stylus's `BUTTON_STYLUS_SECONDARY`. A stylus's usual barrel button
 *   (`BUTTON_STYLUS_PRIMARY`) is a primary button to Compose and opens no right-click menu. Keep the flag on (the
 *   default).
 *
 * Never wrap a KidTextField in an `InterceptPlatformTextInput`: an outer interceptor changes what the keyboard is told
 * after the field has, so it could take away the no-learning and no-full-screen flags. The field cannot check that.
 *
 * Look: a rounded box at least [LocalUiSize]'s secondary size high (never below 56 dp), with [label] as the
 * placeholder while empty (and as the accessibility hint); focused, its outline is thicker as well as coloured.
 *
 * @param label what the field is for, ≤ 3 words: placeholder and accessibility hint.
 * @param allowedShortcuts the hardware-keyboard shortcut groups whose features are on (00 §5.2 rule 3).
 * @param allowPersonalizedLearning the parent's "let the keyboard learn words" setting (NotePad Q4); default off.
 * @param allowSystemClipboardPaste the parent's setting to let Paste take the system clipboard's text when the kit
 *   clipboard is empty; default off: Paste only brings what was copied in this app's KidTextFields.
 * @param onSpeakLabel speaks a menu item's name on long-press (pass `speech::speakLabel` of `:core:speech`); it runs
 *   only while `common.spoken_labels` is on and sound is not muted.
 * @param decorator replaces the kit's box, if the caller draws its own (NotePad's paper); the menu still works. The
 *   inner field it gets provides the kit's clipboard, menu providers and legacy toolbar again, so a
 *   `CompositionLocalProvider` in the decorator cannot replace them.
 */
@Composable
fun KidTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    inputTransformation: InputTransformation? = null,
    outputTransformation: OutputTransformation? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.SingleLine,
    allowedShortcuts: Set<KidTextShortcut> = KidTextShortcut.Default,
    allowPersonalizedLearning: Boolean = false,
    allowSystemClipboardPaste: Boolean = false,
    onSpeakLabel: ((String) -> Unit)? = null,
    onTextLayout: (Density.(getResult: () -> TextLayoutResult?) -> Unit)? = null,
    interactionSource: MutableInteractionSource? = null,
    decorator: TextFieldDecorator? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    val context = LocalContext.current
    val view = LocalView.current
    val platformClipboard = LocalClipboard.current
    val allowSystemPaste by rememberUpdatedState(allowSystemClipboardPaste)
    val clipboard = remember(platformClipboard, context) {
        val manager = (platformClipboard as? AndroidClipboard)?.clipboardManager
            ?: context.getSystemService(ClipboardManager::class.java)
        KidClipboard(platformClipboard, manager) { allowSystemPaste }
    }
    val editable by rememberUpdatedState(enabled && !readOnly)
    val menu = remember(view, clipboard) { KidTextMenuState(view) { editable && clipboard.hasText() } }
    val kidKeyboardOptions = remember(keyboardOptions) { keyboardOptions.forKids() }
    val policy = KidImePolicy(
        personalizedLearning = allowPersonalizedLearning,
        suggestions = kidKeyboardOptions.autoCorrectEnabled == true,
        shortcuts = allowedShortcuts,
    )
    val currentPolicy by rememberUpdatedState(policy)
    val interceptor = remember { KidTextInputInterceptor { currentPolicy } }
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val style = textStyle.copy(color = textStyle.color.takeOrElse { if (enabled) colors.onSurface else colors.onSurfaceVariant })
    val singleLine = lineLimits == TextFieldLineLimits.SingleLine

    val kidDecorator = object : TextFieldDecorator {
        @Composable
        override fun Decoration(innerTextField: @Composable () -> Unit) {
            // The decorator gets the inner field with the kit's text locals provided again, innermost. Compose reads the
            // toolbar provider inside the inner field (TextFieldCoreModifierNode), so a provider that a decorator put
            // around it would get the long-press menu, with every platform item. Compose 1.13 reads the other three
            // above the decorator; they are provided here too, so that a Compose update cannot open the same gap.
            val inner: @Composable () -> Unit = { ProvideKidTextLocals(clipboard, menu, innerTextField) }
            if (decorator != null) {
                decorator.Decoration(inner)
            } else {
                KidFieldDecoration(state, label, style, enabled, singleLine, source, inner)
            }
            KidTextMenuHost(menu, onSpeakLabel)
        }
    }

    ProvideKidTextLocals(clipboard, menu) {
        InterceptPlatformTextInput(interceptor) {
            BasicTextField(
                state = state,
                // Outermost, so the caller cannot undo them: not an autofill target, the text is sensitive, and (with
                // the new context menu off) no secondary-button press gets through. Then the caller's modifier (its
                // tags and key handlers win), then the innermost content receiver and the shortcut filter.
                modifier = Modifier
                    .semantics {
                        contentDataType = ContentDataType.None
                        isSensitiveData = true
                    }
                    .kidLegacyMenuGuard()
                    .then(modifier)
                    .kidContentGuard()
                    .kidShortcutFilter(allowedShortcuts) { menu.pasteKey }
                    .focusRequester(menu.focusRequester)
                    .semantics { hintText = label }
                    .testTag(KidTestTags.TEXT_FIELD)
                    .onPlaced { menu.field = it },
                enabled = enabled,
                readOnly = readOnly,
                inputTransformation = inputTransformation,
                textStyle = style,
                keyboardOptions = kidKeyboardOptions,
                onKeyboardAction = onKeyboardAction,
                lineLimits = lineLimits,
                onTextLayout = onTextLayout,
                interactionSource = source,
                cursorBrush = SolidColor(colors.primary),
                outputTransformation = outputTransformation,
                decorator = kidDecorator,
                scrollState = scrollState,
            )
        }
    }
}

/** The kit's clipboard, its text menu (toolbar and dropdown providers) and its legacy toolbar, for [content]. */
@Composable
private fun ProvideKidTextLocals(clipboard: KidClipboard, menu: KidTextMenuState, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalClipboard provides clipboard,
        LocalTextContextMenuToolbarProvider provides menu.toolbar,
        LocalTextContextMenuDropdownProvider provides menu.dropdown,
        LocalTextToolbar provides menu.legacyToolbar,
        content = content,
    )
}

/**
 * The hardware-keyboard shortcut groups a [KidTextField] may run (00-shared-platform §5.2 rule 3: a feature that is
 * off has no shortcut). Every other Ctrl or Meta chord is swallowed by the field: it reaches neither the field nor
 * anything above it. Typing, Shift-selection and moving or deleting by character, word or line always work.
 */
enum class KidTextShortcut {
    /** Ctrl+C / X / V, Ctrl+Insert, Shift+Insert, the Cut / Copy / Paste keys, and the keyboard's own commands. */
    Clipboard,

    /** Ctrl+A, and the keyboard's own select-all command. */
    SelectAll,

    /** Ctrl+Z, Ctrl+Y and Ctrl+Shift+Z: the field's own history (`TextFieldState.undoState`). */
    UndoRedo,
    ;

    companion object {
        /** All three, as a plain text field has them. Leave out [UndoRedo] when the app runs its own undo (NotePad). */
        val Default: Set<KidTextShortcut> = entries.toSet()
    }
}

/** The kit's box: fill, outline (thicker when focused), the placeholder while empty. */
@Composable
private fun KidFieldDecoration(
    state: TextFieldState,
    label: String,
    style: TextStyle,
    enabled: Boolean,
    singleLine: Boolean,
    interactionSource: MutableInteractionSource,
    innerTextField: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    val minimum = LocalUiSize.current.secondary.coerceAtLeast(KidTouchTargets.KidMinimum)
    val focused by interactionSource.collectIsFocusedAsState()
    val empty by remember(state) { derivedStateOf { state.text.isEmpty() } }
    val outlineWidth = if (focused) 4.dp else 2.dp
    val outline = when {
        !enabled -> colors.outlineVariant
        focused -> colors.primary
        else -> colors.outline
    }
    Box(
        modifier = Modifier
            .widthIn(min = minimum)
            .heightIn(min = minimum)
            .background(if (enabled) colors.surfaceContainerHighest else colors.surfaceContainer, shape)
            .border(outlineWidth, outline, shape)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
    ) {
        if (empty) {
            Text(
                text = label,
                // The field already carries the label as its hint.
                modifier = Modifier.clearAndSetSemantics { },
                style = style.copy(color = colors.onSurfaceVariant),
                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
        }
        innerTextField()
    }
}
