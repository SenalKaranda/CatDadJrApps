package studio.catdad.jr.core.designsystem.internal

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import androidx.compose.ui.text.input.KeyboardType
import studio.catdad.jr.core.designsystem.components.KidTextShortcut

/*
 * The guards of KidTextField that are not UI (00-shared-platform §7.4, §9.4): the clipboard, what may arrive in the
 * field (paste, drag and drop), the keyboard (IME), the hardware keyboard and the mouse. The text menu is in
 * components/KidTextMenu.kt.
 */

// ── Clipboard ────────────────────────────────────────────────────────────────────────────────────────────────────

/**
 * The most characters one paste or drop brings into a KidTextField, and the most the kit clipboard keeps. KidTextField
 * has no length limit of its own: a caller's `InputTransformation.maxLength` applies after this (and refuses a paste
 * that would go over it).
 */
internal const val KID_TEXT_CAP = 10_000

/** At most [cap] characters, never ending inside a surrogate pair. */
internal fun String.capped(cap: Int = KID_TEXT_CAP): String {
    if (length <= cap) return this
    val end = if (Character.isHighSurrogate(this[cap - 1])) cap - 1 else cap
    return substring(0, end)
}

/**
 * The kit clipboard: what Copy and Cut in a KidTextField keep, for Paste in any KidTextField of the app (one for the
 * process). Plain text, at most [KID_TEXT_CAP] characters, in memory only: never persisted, and never written to the
 * platform clipboard. On Android 13+ every write there shows the system's clipboard overlay, whose Share chip and
 * editor open other apps (`EXTRA_IS_SENSITIVE` only hides the preview). Snapshot state: an open menu follows it.
 */
internal object KidClipStore {
    var text: String? by mutableStateOf(null)
        private set

    /** Keeps [value], capped; null or empty clears. */
    fun put(value: String?) {
        text = value?.capped()?.ifEmpty { null }
    }
}

/**
 * The clipboard as a KidTextField sees it (`LocalClipboard` inside the field): plain text, both ways.
 *
 * - **Copy and cut** go to [KidClipStore] only. The platform clipboard is never written.
 * - **Paste** takes the kit clipboard. Only when that is empty and [allowSystemPaste] says so (the parent's setting)
 *   does it read the platform clipboard: its plain text only ([ClipData.Item.getText]; never `coerceToText`, which
 *   opens a content URI and reads what it points at), capped at [KID_TEXT_CAP]. Images, URIs, intents and HTML markup
 *   never reach the field.
 * - [clipboardManager] is the platform's. Compose only asks it whether there is a clip and whether it is text: for its
 *   own Paste item, which the kit's menu replaces, and for the accessibility paste action.
 */
internal class KidClipboard(
    private val platform: Clipboard,
    override val clipboardManager: ClipboardManager,
    private val allowSystemPaste: () -> Boolean,
) : AndroidClipboard {

    override suspend fun getClipEntry(): ClipEntry? {
        val text = KidClipStore.text
            ?: if (allowSystemPaste()) platform.getClipEntry()?.clipData?.plainText()?.capped() else null
        return text?.let { ClipEntry(plainClip(it)) }
    }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        if (clipEntry == null) KidClipStore.put(null) else clipEntry.clipData.plainText()?.let(KidClipStore::put)
    }

    /** Whether a paste would bring text: the kit clipboard has some, or (when allowed) the platform's has text. */
    fun hasText(): Boolean = KidClipStore.text != null || (allowSystemPaste() && clipboardManager.holdsText())
}

/**
 * Whether the platform clipboard holds text, as Compose's own clipboard asks it: from the clip's description only,
 * never the clip (and not the deprecated `ClipboardManager.hasText()`).
 */
private fun ClipboardManager.holdsText(): Boolean =
    hasPrimaryClip() && primaryClipDescription?.hasMimeType("text/*") == true

/** The text items of a clip, as plain strings (spans dropped), one per line; null when no item has text. */
internal fun ClipData.plainText(): String? {
    val parts = (0 until itemCount).mapNotNull { getItemAt(it).text?.toString() }
    return if (parts.isEmpty()) null else parts.joinToString("\n")
}

private fun plainClip(text: String): ClipData =
    ClipData(ClipDescription("", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)), ClipData.Item(text))

// ── What arrives in the field (paste, drag and drop) ─────────────────────────────────────────────────────────────

/**
 * The field's innermost content receiver: it runs before any `contentReceiver` a caller puts on or around the field,
 * and consumes every item that is not plain text within [KID_TEXT_CAP] characters. So images, URIs, intents and HTML,
 * pasted or dropped, reach neither an outer receiver nor the field, and a dropped text over the cap is refused (a paste
 * is already capped by [KidClipboard]).
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.kidContentGuard(): Modifier = contentReceiver(KidContentGuard)

@OptIn(ExperimentalFoundationApi::class)
private object KidContentGuard : ReceiveContentListener {
    override fun onReceive(transferableContent: TransferableContent): TransferableContent? =
        transferableContent.consume { item -> !item.isKidPlainText() }
}

private fun ClipData.Item.isKidPlainText(): Boolean {
    val text = text ?: return false
    return text.length <= KID_TEXT_CAP && htmlText == null && uri == null && intent == null && intentSender == null
}

// ── Keyboard (IME) ───────────────────────────────────────────────────────────────────────────────────────────────

/** What the keyboard may do in one KidTextField. */
internal data class KidImePolicy(
    /** The parent's "let the keyboard learn words" (NotePad Q4); off: `IME_FLAG_NO_PERSONALIZED_LEARNING`. */
    val personalizedLearning: Boolean,
    /** Word suggestions and auto-correct (`KeyboardOptions.autoCorrectEnabled == true`, e.g. `note.spelling`). */
    val suggestions: Boolean,
    /** The keyboard's own cut / copy / paste / select-all commands follow the same set as the hardware keys. */
    val shortcuts: Set<KidTextShortcut>,
)

/**
 * Wraps every input session the field starts, through `InterceptPlatformTextInput`. [policy] is read when the keyboard
 * connects (what it is told) and on every command (what it may do), so a change applies at once.
 *
 * It cannot defend against an `InterceptPlatformTextInput` around the field: that one is outer, so its request wraps
 * this one and edits the `EditorInfo` after [KidInputMethodRequest] has hardened it, and the keyboard reads the
 * `EditorInfo` before it makes any call on the connection. Hence the rule: never wrap a KidTextField in one.
 */
internal class KidTextInputInterceptor(private val policy: () -> KidImePolicy) : PlatformTextInputInterceptor {
    override suspend fun interceptStartInputMethod(
        request: PlatformTextInputMethodRequest,
        nextHandler: PlatformTextInputSession,
    ): Nothing = nextHandler.startInputMethod(KidInputMethodRequest(request, policy))
}

/** Compose's own request, then [hardenForKids] on what it told the keyboard, and a [KidInputConnection]. */
internal class KidInputMethodRequest(
    private val original: PlatformTextInputMethodRequest,
    private val policy: () -> KidImePolicy,
) : PlatformTextInputMethodRequest {
    override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
        val connection = original.createInputConnection(outAttributes)
        outAttributes.hardenForKids(policy())
        return KidInputConnection(connection) { policy().shortcuts }
    }
}

/**
 * What the keyboard is told:
 * - `IME_FLAG_NO_PERSONALIZED_LEARNING` unless the parent allowed learning: the keyboard must not learn or store the
 *   child's words (names, addresses).
 * - `IME_FLAG_NO_EXTRACT_UI` and `IME_FLAG_NO_FULLSCREEN`: no full-screen editor inside the keyboard (landscape
 *   phones). That editor is the keyboard's own text view, with the platform's selection toolbar (Share, Web search,
 *   Translate, `PROCESS_TEXT`) that this field exists to avoid.
 * - `TYPE_TEXT_FLAG_NO_SUGGESTIONS` (and no auto-correct / auto-complete) unless suggestions are allowed.
 * - No content MIME types (also not the AndroidX extras): keyboard GIFs, stickers and images are not accepted.
 * - The private IME options are exactly [NO_MICROPHONE] (the caller's are dropped): no voice typing key.
 */
internal fun EditorInfo.hardenForKids(policy: KidImePolicy) {
    imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
        (if (policy.personalizedLearning) 0 else EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
    if (!policy.suggestions && inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT) {
        inputType = (inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) and
            (InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE).inv()
    }
    contentMimeTypes = null
    extras?.let { bundle -> COMPAT_CONTENT_MIME_TYPES_KEYS.forEach(bundle::remove) }
    privateImeOptions = NO_MICROPHONE
}

/**
 * The private IME option that asks the keyboard to hide its microphone key, as the platform's own `SearchView` does
 * (`SearchView.IME_OPTION_NO_MICROPHONE = "nm"`, checked in android-all 37): voice typing would send the child's voice
 * to the keyboard's speech service. A keyboard that does not know it ignores it (whether Gboard honours it is not
 * confirmed). The keyboard's prefixed options (LatinIME's `noMicrophoneKey`, `noSettingsKey`) are not sent: their
 * package prefix differs per keyboard and cannot be checked here.
 */
internal const val NO_MICROPHONE = "nm"

/**
 * The connection the keyboard talks to: Compose's, with
 * - rich content refused: `commitContent` and its AndroidX private-command form return false, whatever a
 *   `contentReceiver` above the field would accept;
 * - only the four edit commands of [InputConnection.performContextMenuAction] (select all, cut, copy, paste), each
 *   held to [shortcuts] (the field's current [KidImePolicy.shortcuts]) like the hardware keyboard; any other id is
 *   refused before Compose sees it;
 * - only typing and editing keys from [sendKeyEvent] ([isKidImeKey]), then the same shortcut groups. Every other key
 *   (Call, Search, Assist, media, app keys…) is swallowed: it never reaches the window, whose fallback handler would
 *   start the dialer or a search.
 */
internal class KidInputConnection(
    target: InputConnection,
    private val shortcuts: () -> Set<KidTextShortcut>,
) : InputConnectionWrapper(target, false) {

    override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean = false

    override fun performPrivateCommand(action: String?, data: Bundle?): Boolean =
        if (action in COMPAT_COMMIT_CONTENT_ACTIONS) false else super.performPrivateCommand(action, data)

    override fun performContextMenuAction(id: Int): Boolean {
        val needs = when (id) {
            android.R.id.selectAll -> KidTextShortcut.SelectAll
            android.R.id.cut, android.R.id.copy, android.R.id.paste, android.R.id.pasteAsPlainText -> KidTextShortcut.Clipboard
            else -> return false
        }
        return needs in shortcuts() && super.performContextMenuAction(id)
    }

    override fun sendKeyEvent(event: android.view.KeyEvent): Boolean =
        if (!event.isKidImeKey() || KeyEvent(event).isBlockedFor(shortcuts())) true else super.sendKeyEvent(event)
}

/**
 * A key the keyboard may send to the field: a printing key (letters, digits, symbols), an editing or moving key
 * ([IME_EDITING_KEYS]) or a modifier. Ctrl and Meta chords then go through the shortcut groups ([isBlockedFor]).
 */
internal fun android.view.KeyEvent.isKidImeKey(): Boolean {
    val key = KeyEvent(this).key
    return isPrintingKey || key in IME_EDITING_KEYS || key in MODIFIER_KEYS
}

/** Typing, deleting and moving keys a keyboard sends, and the Cut / Copy / Paste keys (held to their group). */
private val IME_EDITING_KEYS = setOf(
    Key.Backspace, Key.Delete, Key.Enter, Key.NumPadEnter, Key.Tab, Key.Spacebar,
    Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter,
    Key.MoveHome, Key.MoveEnd, Key.PageUp, Key.PageDown,
    Key.Cut, Key.Copy, Key.Paste,
)

/** androidx.core's EditorInfoCompat extras keys for content MIME types (checked against core 1.19.1). */
private val COMPAT_CONTENT_MIME_TYPES_KEYS = listOf(
    "androidx.core.view.inputmethod.EditorInfoCompat.CONTENT_MIME_TYPES",
    "android.support.v13.view.inputmethod.EditorInfoCompat.CONTENT_MIME_TYPES",
)

/** androidx.core's InputConnectionCompat private commands for commitContent (checked against core 1.19.1). */
private val COMPAT_COMMIT_CONTENT_ACTIONS = setOf(
    "androidx.core.view.inputmethod.InputConnectionCompat.COMMIT_CONTENT",
    "android.support.v13.view.inputmethod.InputConnectionCompat.COMMIT_CONTENT",
)

// ── Keyboard options ─────────────────────────────────────────────────────────────────────────────────────────────

/**
 * The caller's keyboard options, made safe: only text, ASCII, number and decimal keyboards (a password, e-mail, phone
 * or URI keyboard type also makes the field an autofill candidate, and none belongs in kid UI); auto-correct only when
 * asked for explicitly (`autoCorrectEnabled = true`); no platform IME options.
 */
internal fun KeyboardOptions.forKids(): KeyboardOptions = copy(
    keyboardType = if (keyboardType in KID_KEYBOARD_TYPES) keyboardType else KeyboardType.Text,
    autoCorrectEnabled = autoCorrectEnabled == true,
    platformImeOptions = null,
)

private val KID_KEYBOARD_TYPES = setOf(KeyboardType.Text, KeyboardType.Ascii, KeyboardType.Number, KeyboardType.Decimal)

// ── Hardware keyboard ────────────────────────────────────────────────────────────────────────────────────────────

/** What a key event is to the shortcut filter. */
internal enum class KidKey {
    /** Typing, editing and moving the cursor: always let through. */
    Typing,
    Clipboard,
    SelectAll,
    UndoRedo,

    /** Any other Ctrl or Meta chord: swallowed, so it reaches neither the field nor anything above it. */
    Chord,
}

/** Sorts a key event; see [KidTextShortcut] for the keys of each group. */
internal fun KeyEvent.kidKey(): KidKey {
    val key = key
    if (key in MODIFIER_KEYS) return KidKey.Typing
    if (key == Key.Cut || key == Key.Copy || key == Key.Paste) return KidKey.Clipboard
    if (isMetaPressed) return KidKey.Chord
    if (!isCtrlPressed) {
        return if (isShiftPressed && (key == Key.Insert || key == Key.NumPadInsert)) KidKey.Clipboard else KidKey.Typing
    }
    return when (key) {
        Key.C, Key.X, Key.V, Key.Insert, Key.NumPadInsert -> KidKey.Clipboard
        Key.A -> KidKey.SelectAll
        Key.Z, Key.Y -> KidKey.UndoRedo
        in CTRL_EDITING_KEYS -> KidKey.Typing
        else -> KidKey.Chord
    }
}

/** True when the field must swallow this key event: a chord, or a shortcut whose group is not in [allowed]. */
internal fun KeyEvent.isBlockedFor(allowed: Set<KidTextShortcut>): Boolean = when (kidKey()) {
    KidKey.Typing -> false
    KidKey.Clipboard -> KidTextShortcut.Clipboard !in allowed
    KidKey.SelectAll -> KidTextShortcut.SelectAll !in allowed
    KidKey.UndoRedo -> KidTextShortcut.UndoRedo !in allowed
    KidKey.Chord -> true
}

/**
 * Swallows the hardware-keyboard shortcuts the field may not run (deny by default), key down and key up alike. It
 * goes after the caller's `modifier`, so the caller's own `onPreviewKeyEvent` sees every key first (NotePad's
 * Ctrl+B / I / U while `note.text_style` is on). [ownKey] is the Paste key of the kit's own menu, which is let
 * through: the menu's items are not shortcuts.
 */
internal fun Modifier.kidShortcutFilter(allowed: Set<KidTextShortcut>, ownKey: () -> android.view.KeyEvent?): Modifier =
    onPreviewKeyEvent { it.nativeKeyEvent !== ownKey() && it.isBlockedFor(allowed) }

private val MODIFIER_KEYS = setOf(
    Key.ShiftLeft, Key.ShiftRight, Key.CtrlLeft, Key.CtrlRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight,
    Key.Function, Key.Symbol, Key.CapsLock, Key.NumLock, Key.ScrollLock,
)

/** Ctrl with these moves the cursor or deletes (by word, line or paragraph): Compose's own editing keys. */
private val CTRL_EDITING_KEYS = setOf(
    Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown,
    Key.NumPadDirectionLeft, Key.NumPadDirectionRight, Key.NumPadDirectionUp, Key.NumPadDirectionDown,
    Key.MoveHome, Key.MoveEnd, Key.NumPadMoveHome, Key.NumPadMoveEnd,
    Key.PageUp, Key.PageDown, Key.NumPadPageUp, Key.NumPadPageDown,
    Key.Backspace, Key.Delete, Key.Enter, Key.NumPadEnter, Key.H, Key.Backslash,
)

// ── Mouse and stylus ─────────────────────────────────────────────────────────────────────────────────────────────

/**
 * Fails closed while `ComposeFoundationFlags.isNewContextMenuEnabled` is off: every pointer event on the field with a
 * secondary button pressed is consumed before the field sees it, so Compose's legacy right-click menu never opens.
 * That menu cannot be replaced or filtered, and offers Autofill, which asks the autofill service whatever the field's
 * `ContentDataType` says. Secondary is what the menu itself checks, `PointerButtons.isSecondaryPressed`:
 * `BUTTON_SECONDARY` (a mouse's right button) or `BUTTON_STYLUS_SECONDARY`. A stylus's usual barrel button,
 * `BUTTON_STYLUS_PRIMARY`, is primary to Compose (`isPrimaryPressed`) and opens no right-click menu: it goes through.
 * With the flag on (the default) the right-click menu is the kit's, and this lets every event through.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.kidLegacyMenuGuard(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.buttons.isSecondaryPressed && !ComposeFoundationFlags.isNewContextMenuEnabled) {
                event.changes.forEach { it.consume() }
            }
        }
    }
}
