package studio.catdad.jr.core.designsystem.components

import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.suspendCancellableCoroutine
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.WrapRow
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.internal.rememberKidPress
import studio.catdad.jr.core.designsystem.size.KidTouchTargets
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.window.GuardWindowKeys
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.featureTag
import studio.catdad.jr.core.features.rememberFeatureEnabled
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/*
 * The text menu of KidTextField (00-shared-platform §7.4, §9.4): Cut, Copy, Paste and Select all, drawn by the kit,
 * and nothing else. The platform's floating toolbar is never started, so the items it would add (Share, Web search,
 * Translate, Autofill, smart-selection actions, PROCESS_TEXT activities of other apps, OEM extras) cannot show.
 *
 * Compose 1.13 asks for a menu in two ways, and both end here:
 * - the text context menu (ComposeFoundationFlags.isNewContextMenuEnabled, the default): the long-press toolbar
 *   asks LocalTextContextMenuToolbarProvider, the right-click menu LocalTextContextMenuDropdownProvider. Each
 *   request carries the field's items; only Cut, Copy and Select all are kept, with the kit's own words.
 * - the legacy TextToolbar (LocalTextToolbar), used when that flag is off: only its Cut, Copy and Select all
 *   callbacks are kept; the Autofill callback is dropped. (Its right-click menu never opens: kidLegacyMenuGuard.)
 *
 * Paste is always the kit's own item: Compose shows its Paste only when the platform clipboard has text, but a kid
 * field pastes from the kit clipboard (KidClipStore). The kit's Paste runs Compose's own paste, through a Paste key.
 */

/** The four actions; the order is the menu's. */
internal enum class KidTextAction(val key: Any, @StringRes val label: Int, val testTag: String) {
    Cut(TextContextMenuKeys.CutKey, R.string.ds_text_cut, KidTestTags.TEXT_MENU_CUT),
    Copy(TextContextMenuKeys.CopyKey, R.string.ds_text_copy, KidTestTags.TEXT_MENU_COPY),
    Paste(TextContextMenuKeys.PasteKey, R.string.ds_text_paste, KidTestTags.TEXT_MENU_PASTE),
    SelectAll(TextContextMenuKeys.SelectAllKey, R.string.ds_text_select_all, KidTestTags.TEXT_MENU_SELECT_ALL),
    ;

    val icon: ImageVector
        get() = when (this) {
            Cut -> KidIcons.Cut
            Copy -> KidIcons.Copy
            Paste -> KidIcons.Paste
            SelectAll -> KidIcons.SelectAll
        }

    companion object {
        /** The action of a menu item's key; null for every other item (Autofill, PROCESS_TEXT, smart selection…). */
        fun of(key: Any): KidTextAction? = entries.firstOrNull { it.key == key }
    }
}

/** One item of the menu. */
internal class KidMenuEntry(val action: KidTextAction, val run: () -> Unit)

/** A menu the field asked for. */
internal sealed class KidMenuRequest {
    /** The right-click menu (at the pointer) rather than the long-press toolbar (over the selection). */
    abstract val dropdown: Boolean

    /**
     * The field's own items the menu keeps (Cut, Copy, Select all; Paste is the kit's: [KidTextMenuState.pasteEntry]).
     * Reads the field's state: call it in composition, so the menu follows it.
     */
    abstract fun entries(): List<KidMenuEntry>

    /** Where the menu points, in window coordinates: the selection, or the pointer (an empty rect). */
    abstract fun target(field: LayoutCoordinates?, view: View): Rect?

    /** Closes the menu (a click outside it, the back button). */
    abstract fun close()

    /** A request of the text context menu (Compose 1.13). */
    class Platform(
        private val data: TextContextMenuDataProvider,
        override val dropdown: Boolean,
        private val session: TextContextMenuSession,
    ) : KidMenuRequest() {
        override fun entries(): List<KidMenuEntry> = data.data().components
            .filterIsInstance<TextContextMenuItem>()
            .mapNotNull { item ->
                KidTextAction.of(item.key)?.takeIf { it != KidTextAction.Paste }?.let { action -> KidMenuEntry(action) { item.onClick(session) } }
            }
            .distinctBy { it.action }

        override fun target(field: LayoutCoordinates?, view: View): Rect? {
            val coordinates = field?.takeIf { it.isAttached } ?: return null
            return if (dropdown) {
                val point = coordinates.localToWindow(data.position(coordinates))
                Rect(point, point)
            } else {
                val bounds = data.contentBounds(coordinates)
                Rect(coordinates.localToWindow(bounds.topLeft), coordinates.localToWindow(bounds.bottomRight))
            }
        }

        override fun close() = session.close()
    }

    /** A request of the legacy [TextToolbar]: [rect] is the selection in the Compose view's coordinates. */
    class Legacy(
        private val rect: Rect,
        private val actions: List<Pair<KidTextAction, () -> Unit>>,
        private val onClose: () -> Unit,
    ) : KidMenuRequest() {
        override val dropdown: Boolean get() = false

        override fun entries(): List<KidMenuEntry> = actions.map { (action, run) ->
            KidMenuEntry(action) {
                run()
                onClose()
            }
        }

        override fun target(field: LayoutCoordinates?, view: View): Rect {
            val location = IntArray(2).also(view::getLocationInWindow)
            return rect.translate(Offset(location[0].toFloat(), location[1].toFloat()))
        }

        override fun close() = onClose()
    }
}

/**
 * The menu of one field: what to provide as the toolbar and dropdown providers and as the legacy [TextToolbar], and
 * the request [KidTextMenuHost] shows. One menu at a time: a new request replaces the one showing.
 *
 * [canPaste] says whether the kit's Paste is offered (the field is editable and a paste would bring text); [view] is
 * the field's view, which the kit's Paste sends its key to.
 */
internal class KidTextMenuState(private val view: View, private val canPaste: () -> Boolean) {
    /** The field's layout coordinates (set when it is placed): the menu's position is computed against them. */
    var field: LayoutCoordinates? = null

    /** On the field: the kit's Paste focuses it first, so that its key goes to this field. */
    val focusRequester = FocusRequester()

    /** The key event the kit's Paste is sending, while it is sent: the field's shortcut filter lets it through. */
    var pasteKey: KeyEvent? = null
        private set

    var request: KidMenuRequest? by mutableStateOf(null)
        private set

    private val mutex = MutatorMutex()

    val toolbar: TextContextMenuProvider = Provider(dropdown = false)
    val dropdown: TextContextMenuProvider = Provider(dropdown = true)
    val legacyToolbar: TextToolbar = LegacyToolbar()

    fun target(): Rect? = request?.target(field, view)

    /** The kit's Paste for [request], when [canPaste]: pastes, then closes the menu. Reads state: call in composition. */
    fun pasteEntry(request: KidMenuRequest): KidMenuEntry? = if (canPaste()) {
        KidMenuEntry(KidTextAction.Paste) {
            paste()
            request.close()
        }
    } else {
        null
    }

    /**
     * Compose's own paste (so the field's input transformation, line limits, undo and content receivers all apply):
     * focuses the field, then sends it a Paste key; the field reads [studio.catdad.jr.core.designsystem.internal.KidClipboard].
     * Nothing happens when the field cannot take focus.
     */
    private fun paste() {
        if (!focusRequester.requestFocus()) return
        val time = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val event = KeyEvent(time, time, action, KeyEvent.KEYCODE_PASTE, 0)
            pasteKey = event
            try {
                view.dispatchKeyEvent(event)
            } finally {
                pasteKey = null
            }
        }
    }

    private inner class Provider(private val dropdown: Boolean) : TextContextMenuProvider {
        /** Shows the menu until the field closes the session or cancels the request (Compose's contract). */
        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            mutex.mutate {
                var shown: KidMenuRequest? = null
                try {
                    suspendCancellableCoroutine { continuation ->
                        val session = object : TextContextMenuSession {
                            override fun close() {
                                if (continuation.isActive) continuation.resume(Unit)
                            }
                        }
                        shown = KidMenuRequest.Platform(dataProvider, dropdown, session).also { request = it }
                    }
                } finally {
                    if (request === shown) request = null
                }
            }
        }
    }

    private inner class LegacyToolbar : TextToolbar {
        override val status: TextToolbarStatus
            get() = if (request is KidMenuRequest.Legacy) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

        override fun showMenu(
            rect: Rect,
            onCopyRequested: (() -> Unit)?,
            onPasteRequested: (() -> Unit)?,
            onCutRequested: (() -> Unit)?,
            onSelectAllRequested: (() -> Unit)?,
        ) {
            // Paste is the kit's own item (pasteEntry), whatever the platform clipboard holds.
            val actions = listOfNotNull(
                onCutRequested?.let { KidTextAction.Cut to it },
                onCopyRequested?.let { KidTextAction.Copy to it },
                onSelectAllRequested?.let { KidTextAction.SelectAll to it },
            )
            request = KidMenuRequest.Legacy(rect, actions, onClose = ::hide)
        }

        /** The same menu: the Autofill item is never offered. */
        override fun showMenu(
            rect: Rect,
            onCopyRequested: (() -> Unit)?,
            onPasteRequested: (() -> Unit)?,
            onCutRequested: (() -> Unit)?,
            onSelectAllRequested: (() -> Unit)?,
            onAutofillRequested: (() -> Unit)?,
        ) = showMenu(rect, onCopyRequested, onPasteRequested, onCutRequested, onSelectAllRequested)

        override fun hide() {
            if (request is KidMenuRequest.Legacy) request = null
        }
    }
}

/**
 * Shows [menu]'s request, if any, in a popup next to the field: over the selection (or under it when there is no room
 * above) for the toolbar, at the pointer for the right-click menu. The popup does not take focus, so the keyboard
 * stays up; a click outside closes it.
 */
@Composable
internal fun KidTextMenuHost(menu: KidTextMenuState, onSpeakLabel: ((String) -> Unit)?) {
    val request = menu.request ?: return
    val entries = (request.entries() + listOfNotNull(menu.pasteEntry(request))).sortedBy { it.action.ordinal }
    if (entries.isEmpty()) return
    val density = LocalDensity.current
    val position = remember(menu, request, density) { KidMenuPosition(menu::target, request.dropdown, density) }
    Popup(popupPositionProvider = position, onDismissRequest = request::close, properties = PopupProperties(focusable = false)) {
        GuardWindowKeys()
        KidTextMenuBar(entries, onSpeakLabel)
    }
}

/**
 * The menu itself: big icon buttons with their words (while `common.labels` is on), on a rounded card. Each item
 * plays the tap sound; with [onSpeakLabel], a long-press speaks its name (`common.spoken_labels`, not while muted).
 */
@Composable
internal fun KidTextMenuBar(entries: List<KidMenuEntry>, onSpeakLabel: ((String) -> Unit)?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.testTag(KidTestTags.TEXT_MENU),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerHighest,
        contentColor = colors.onSurface,
        border = BorderStroke(2.dp, colors.outline),
        shadowElevation = 6.dp,
    ) {
        WrapRow(spacing = 4.dp, modifier = Modifier.padding(6.dp)) {
            for (entry in entries) KidTextMenuItem(entry, onSpeakLabel)
        }
    }
}

@Composable
private fun KidTextMenuItem(entry: KidMenuEntry, onSpeakLabel: ((String) -> Unit)?) {
    val size = LocalUiSize.current.secondary.coerceAtLeast(KidTouchTargets.KidMinimum)
    val label = stringResource(entry.action.label)
    val showLabel = rememberFeatureEnabled(CommonFeatures.Labels)
    val press = rememberKidPress(
        onClick = entry.run,
        role = Role.Button,
        sound = KidSound.TAP,
        onSpeak = onSpeakLabel?.let { speak -> { speak(label) } },
        onSpeakLabel = stringResource(R.string.ds_action_hear_name),
    )
    Column(
        modifier = Modifier
            .widthIn(min = size)
            .heightIn(min = size)
            .clip(MaterialTheme.shapes.medium)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .then(press.clickable)
            .pressFeedback(press.feedback)
            .testTag(entry.action.testTag)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(entry.action.icon, contentDescription = null, modifier = Modifier.size(size * ICON_FRACTION))
        if (showLabel) {
            Text(
                text = label,
                // The tag goes first: clearAndSetSemantics clears what comes after it on this node.
                modifier = Modifier.featureTag(CommonFeatures.Labels).clearAndSetSemantics { },
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Places the menu in the window: the toolbar centred over [target] (under it, clear of the selection handles, when
 * there is no room above), the dropdown at the pointer (flipped when it would leave the window); always inside the
 * window with a margin.
 */
private class KidMenuPosition(
    private val target: () -> Rect?,
    private val dropdown: Boolean,
    density: Density,
) : PopupPositionProvider {
    private val margin = with(density) { 8.dp.roundToPx() }
    private val gap = with(density) { 8.dp.roundToPx() }
    private val handles = with(density) { 32.dp.roundToPx() }

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val t = target() ?: Rect(anchorBounds.left.toFloat(), anchorBounds.top.toFloat(), anchorBounds.right.toFloat(), anchorBounds.bottom.toFloat())
        val width = popupContentSize.width
        val height = popupContentSize.height
        val x: Float
        val y: Float
        if (dropdown) {
            // Towards the reading direction from the pointer; the other way when only that fits.
            val fitsRight = t.left + width <= windowSize.width - margin
            val fitsLeft = t.left - width >= margin
            val towardsRight = if (layoutDirection == LayoutDirection.Ltr) fitsRight || !fitsLeft else fitsRight && !fitsLeft
            x = if (towardsRight) t.left else t.left - width
            y = if (t.top + height <= windowSize.height - margin) t.top else t.top - height
        } else {
            x = t.center.x - width / 2f
            val above = t.top - gap - height
            y = if (above >= margin) above else t.bottom + handles
        }
        val maxX = (windowSize.width - width - margin).coerceAtLeast(margin)
        val maxY = (windowSize.height - height - margin).coerceAtLeast(margin)
        return IntOffset(x.roundToInt().coerceIn(margin, maxX), y.roundToInt().coerceIn(margin, maxY))
    }
}

private const val ICON_FRACTION = 0.42f
