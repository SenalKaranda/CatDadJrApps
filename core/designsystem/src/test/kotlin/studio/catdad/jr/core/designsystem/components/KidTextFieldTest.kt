package studio.catdad.jr.core.designsystem.components

import android.app.Activity
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.text.style.URLSpan
import android.view.ActionMode
import android.view.DragEvent
import android.view.InputDevice
import android.view.Menu
import android.view.MenuInflater
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.view.inspector.WindowInspector
import android.view.textclassifier.TextClassification
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import android.view.textclassifier.TextSelection
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.LocalTextClassifierCoroutineContext
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.MouseInjectionScope
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PlatformImeOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.fakes.RoboMenu
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.internal.KID_TEXT_CAP
import studio.catdad.jr.core.designsystem.internal.KidClipStore
import studio.catdad.jr.core.designsystem.internal.KidInputConnection
import studio.catdad.jr.core.designsystem.settings.InMemoryLookStore
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.sound.AutomaticSpeechGate
import studio.catdad.jr.core.designsystem.sound.ClipPool
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.sound.KidSoundPlayer
import studio.catdad.jr.core.designsystem.sound.KidSounds
import studio.catdad.jr.core.designsystem.sound.LocalAutomaticSpeechGate
import studio.catdad.jr.core.designsystem.testing.DeviceKeyCharacterMap
import studio.catdad.jr.core.designsystem.testing.DsFeatures
import studio.catdad.jr.core.designsystem.testing.KidTestContent
import studio.catdad.jr.core.designsystem.testing.RecordingAutofillManager
import studio.catdad.jr.core.designsystem.testing.RecordingSounds
import studio.catdad.jr.core.designsystem.window.ExitKeys
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.features.FeatureGroup
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.features.presetDefaults
import studio.catdad.jr.core.features.rememberFeatureEnabled
import studio.catdad.jr.core.testing.assertGestureGated
import studio.catdad.jr.core.testing.assertTouchTargetsAtLeast
import java.lang.reflect.InvocationTargetException
import kotlin.coroutines.EmptyCoroutineContext
import java.lang.reflect.Proxy

/**
 * KidTextField (00-shared-platform §7.4, §9.4; WP-C05 part B): the text field must not be a way out of the app.
 *
 * Every guard is tested against a **positive control**: a stock `BasicTextField` in the same setup shows the exit
 * (the `PROCESS_TEXT` activity in its menu, a receiver that gets the image, an autofill target, a chord that reaches
 * the screen), so a guard test cannot pass because the setup never produces what it looks for.
 *
 * The device has an app with a `PROCESS_TEXT` activity ([ESCAPE], installed through Robolectric's package manager),
 * and the activity's window callback records every platform action mode (floating toolbar) that starts, with the
 * items the toolbar would show. Keys go through [DeviceKeyCharacterMap], so Ctrl+A is a shortcut, as on a device.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w480dp-h800dp", shadows = [DeviceKeyCharacterMap::class, RecordingAutofillManager::class])
class KidTextFieldTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var view: View
    private val sounds = RecordingSounds()
    private val received = ArrayList<TransferableContent>()
    private val bubbled = ArrayList<KeyEvent>()

    /** The kit clipboard is one per process: every test starts (and ends) with it empty. */
    @Before
    fun startClean() {
        KidClipStore.put(null)
        RecordingAutofillManager.requests.clear()
    }

    @After
    fun cleanUp() {
        KidClipStore.put(null)
        ComposeFoundationFlags.isNewContextMenuEnabled = true
    }

    // ── Hosts ────────────────────────────────────────────────────────────────────────────────────────────────────

    /**
     * Kid UI with [content] in a box that records the keys that bubble up to it. With [receiveContent] the box is also
     * a content receiver, as a screen that takes pictures would be: it records everything offered, keeps the items
     * with a URI (images, stickers) and leaves text to the field.
     */
    @Composable
    private fun Host(
        receiveContent: Boolean = false,
        flags: FeatureFlags = DsFeatures.allOn(),
        look: LookSettings = LookSettings.Default,
        sounds: KidSoundPlayer = this.sounds,
        content: @Composable () -> Unit,
    ) {
        // Compose classifies the selected text before it shows a text menu, by default on Dispatchers.IO: on the test's
        // own thread instead, so that waitForIdle covers it and a menu is there when a test looks (in a fresh JVM the
        // first classification takes longer than a frame).
        KidTestContent(flags, look = look, sounds = sounds) {
            view = LocalView.current
            CompositionLocalProvider(LocalTextClassifierCoroutineContext provides EmptyCoroutineContext) { HostBox(receiveContent, content) }
        }
    }

    @Composable
    private fun HostBox(receiveContent: Boolean, content: @Composable () -> Unit) {
        Box(
            Modifier
                .then(if (receiveContent) receiver() else Modifier)
                .onKeyEvent {
                    bubbled += it
                    false
                }
                .padding(16.dp),
        ) { content() }
    }

    private fun receiver(): Modifier = Modifier.contentReceiver(
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                received += transferableContent
                return transferableContent.consume { it.uri != null }
            }
        },
    )

    /** A KidTextField with [text], full width, in [Host]. */
    private fun showKidField(
        text: String = TEXT,
        receiveContent: Boolean = false,
        field: @Composable (TextFieldState) -> Unit = { KidTextField(it, LABEL, Modifier.fillMaxWidth()) },
    ): TextFieldState {
        val state = TextFieldState(text)
        compose.setContent { Host(receiveContent) { field(state) } }
        compose.waitForIdle()
        return state
    }

    /** The positive control: a stock BasicTextField in the same place. */
    private fun showStockField(
        text: String = TEXT,
        receiveContent: Boolean = false,
        keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    ): TextFieldState {
        val state = TextFieldState(text)
        compose.setContent {
            Host(receiveContent) {
                BasicTextField(
                    state,
                    Modifier.fillMaxWidth().testTag(STOCK),
                    textStyle = TextStyle(fontSize = 24.sp, color = MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = keyboardOptions,
                )
            }
        }
        compose.waitForIdle()
        return state
    }

    private val kidField: SemanticsNodeInteraction get() = compose.onNodeWithTag(KidTestTags.TEXT_FIELD)
    private val stockField: SemanticsNodeInteraction get() = compose.onNodeWithTag(STOCK)

    /** Long-presses the first word of the field ([KID_TEXT_X] in: inside the kit's padding). */
    private fun SemanticsNodeInteraction.longPressFirstWord(x: Float = KID_TEXT_X) {
        performTouchInput { longClick(Offset(x.dp.toPx(), centerY)) }
        compose.waitForIdle()
    }

    private fun SemanticsNodeInteraction.rightClickFirstWord(x: Float = KID_TEXT_X) = mouseRightClick { Offset(x.dp.toPx(), centerY) }

    /** A right-click where [at] says (the middle by default). */
    private fun SemanticsNodeInteraction.mouseRightClick(at: MouseInjectionScope.() -> Offset = { center }) {
        performMouseInput { rightClick(at()) }
        compose.waitForIdle()
    }

    private fun focus(node: SemanticsNodeInteraction) {
        node.performClick()
        compose.waitForIdle()
    }

    // ── Platform probes ──────────────────────────────────────────────────────────────────────────────────────────

    private val context: Context get() = compose.activity

    private val clipboard: ClipboardManager get() = context.getSystemService(ClipboardManager::class.java)

    /** Installs an app whose activity handles `PROCESS_TEXT` for plain text, as Translate or a browser would. */
    private fun installProcessTextActivity() {
        val pm = shadowOf(context.packageManager)
        val component = ComponentName("com.example.escape", "com.example.escape.TranslateActivity")
        val app = ApplicationInfo().apply {
            packageName = component.packageName
            enabled = true
        }
        pm.installPackage(PackageInfo().apply {
            packageName = component.packageName
            applicationInfo = app
        })
        pm.addOrUpdateActivity(ActivityInfo().apply {
            packageName = component.packageName
            name = component.className
            applicationInfo = app
            exported = true
            enabled = true
            nonLocalizedLabel = ESCAPE
        })
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_PROCESS_TEXT).apply { addDataType("text/plain") })
        // The precondition: the device resolves it, as Compose asks.
        val resolved = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"), 0)
        assertEquals("the PROCESS_TEXT activity must be resolvable", listOf(ESCAPE), resolved.map { it.loadLabel(context.packageManager).toString() })
    }

    /** Records the platform action modes (the floating text toolbar) that start, with their items' titles. */
    private class ActionModeRecorder(activity: Activity) {
        val started = ArrayList<List<String>>()

        init {
            val window = activity.window
            val original = window.callback
            window.callback = Proxy.newProxyInstance(Window.Callback::class.java.classLoader, arrayOf(Window.Callback::class.java)) { _, method, args ->
                if (method.name == "onWindowStartingActionMode") {
                    val callback = args[0] as ActionMode.Callback
                    val menu = RoboMenu(activity)
                    val mode = FakeActionMode(menu, activity)
                    callback.onCreateActionMode(mode, menu)
                    callback.onPrepareActionMode(mode, menu)
                    started += (0 until menu.size()).map { menu.getItem(it).title.toString() }
                    mode
                } else {
                    try {
                        method.invoke(original, *(args ?: emptyArray()))
                    } catch (e: InvocationTargetException) {
                        throw e.targetException
                    }
                }
            } as Window.Callback
        }
    }

    private class FakeActionMode(private val menu: Menu, private val context: Context) : ActionMode() {
        init {
            type = TYPE_FLOATING
        }

        override fun setTitle(title: CharSequence?) = Unit
        override fun setTitle(resId: Int) = Unit
        override fun setSubtitle(subtitle: CharSequence?) = Unit
        override fun setSubtitle(resId: Int) = Unit
        override fun setCustomView(view: View?) = Unit
        override fun invalidate() = Unit
        override fun finish() = Unit
        override fun getMenu(): Menu = menu
        override fun getTitle(): CharSequence? = null
        override fun getSubtitle(): CharSequence? = null
        override fun getCustomView(): View? = null
        override fun getMenuInflater(): MenuInflater = MenuInflater(context)
    }

    /** The input connection the keyboard would get from the focused field, and what the field told the keyboard. */
    private fun inputConnection(info: EditorInfo = EditorInfo()): InputConnection {
        var connection: InputConnection? = null
        compose.runOnIdle { connection = view.onCreateInputConnection(info) }
        return checkNotNull(connection) { "no input session: the field is not focused" }
    }

    private fun kidMenuItems(): List<String> = compose.onAllNodes(isKidMenuItem, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .map { it.config[SemanticsProperties.TestTag] }

    /** No node of any window shows or names the escape activity or another platform text action. */
    private fun assertNoForeignActions() {
        for (word in listOf(ESCAPE, ESCAPE_LINK, "Share", "Web search", "Translate", "Autofill")) {
            compose.onAllNodes(hasText(word, substring = true, ignoreCase = true) or hasContentDescription(word, substring = true, ignoreCase = true), useUnmergedTree = true)
                .assertCountEquals(0)
        }
    }

    /** Exactly the four kit items, and nothing else clickable in the menu. */
    private fun assertKidMenuWithAllFour() {
        compose.onAllNodes(hasTestTag(KidTestTags.TEXT_MENU), useUnmergedTree = true).assertCountEquals(1)
        assertEquals(ALL_FOUR, kidMenuItems())
        compose.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(KidTestTags.TEXT_MENU)), useUnmergedTree = true).assertCountEquals(4)
        compose.onAllNodes(hasContentDescription("Cut") and hasTestTag(KidTestTags.TEXT_MENU_CUT), useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(hasContentDescription("Select all") and hasTestTag(KidTestTags.TEXT_MENU_SELECT_ALL), useUnmergedTree = true).assertCountEquals(1)
        // The menu's popup guards its own window against the exit keys (docs/build/README.md §3.8).
        compose.runOnUiThread {
            assertTrue("the menu's window is guarded", WindowInspector.getGlobalWindowViews().any { ExitKeys.isGuarded(it) })
        }
    }

    private fun menuItem(tag: String) = compose.onNode(hasTestTag(tag), useUnmergedTree = true)

    private fun setClipboardText(text: String) = clipboard.setPrimaryClip(ClipData.newPlainText("note", text))

    private fun systemClipText(): String? = clipboard.primaryClip?.getItemAt(0)?.text?.toString()

    /** Counts the writes to the system clipboard from now on (every write notifies its listeners). */
    private fun systemClipboardWrites(): () -> Int {
        var writes = 0
        clipboard.addPrimaryClipChangedListener { writes++ }
        return { writes }
    }

    private fun text(state: TextFieldState): String = compose.runOnIdle { state.text.toString() }

    private fun select(state: TextFieldState, start: Int, end: Int) = compose.runOnIdle { state.edit { selection = TextRange(start, end) } }

    /** Every text item the content receiver of [Host] was offered had no URI, intent or HTML. */
    private fun assertReceiverSawOnlyPlainText() {
        val items = received.flatMap { content -> (0 until content.clipEntry.clipData.itemCount).map { content.clipEntry.clipData.getItemAt(it) } }
        assertTrue("an outer receiver saw only plain text: $items", items.all { it.text != null && it.uri == null && it.intent == null && it.htmlText == null })
    }

    /**
     * Drops [clip] on the middle of [node], as a drag from another app would arrive: started, location, drop, ended
     * (`DragEvent.obtain` is hidden: reflection, for the android-all the tests run on).
     */
    private fun drop(node: SemanticsNodeInteraction, clip: ClipData) {
        val at = node.fetchSemanticsNode().boundsInRoot.center
        val obtain = DragEvent::class.java.methods.single { it.name == "obtain" && it.parameterCount == 13 }
        fun event(action: Int) = obtain.invoke(
            null, action, at.x, at.y, 0f, 0f, 0, 0, null, clip.description,
            if (action == DragEvent.ACTION_DROP) clip else null, null, null, false,
        ) as DragEvent
        compose.runOnIdle {
            for (action in listOf(DragEvent.ACTION_DRAG_STARTED, DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP, DragEvent.ACTION_DRAG_ENDED)) {
                view.dispatchDragEvent(event(action))
            }
        }
        compose.waitForIdle()
    }

    /** Records the key events that reach the activity's window (its `Window.Callback`). */
    private class WindowKeyRecorder(activity: Activity) {
        val keys = ArrayList<Int>()

        init {
            val window = activity.window
            val original = window.callback
            window.callback = Proxy.newProxyInstance(Window.Callback::class.java.classLoader, arrayOf(Window.Callback::class.java)) { _, method, args ->
                if (method.name == "dispatchKeyEvent") keys += (args[0] as android.view.KeyEvent).keyCode
                try {
                    method.invoke(original, *(args ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            } as Window.Callback
        }
    }

    /** Sends a key press (down and up) as a keyboard app does, through [connection]; true when both were taken. */
    private fun sendKey(connection: InputConnection, code: Int): Boolean = compose.runOnIdle {
        val down = connection.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        val up = connection.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
        down && up
    }

    /** The words of every text node (the field's own text is editable text, not among them): a menu's items. */
    private fun shownWords(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }

    private fun SemanticsNode.contentDataType(): ContentDataType? = config.getOrNull(SemanticsProperties.ContentDataType)

    /**
     * A stylus press on the middle of the node with [button] held, as a pen's button arrives: a touch with
     * `TOOL_TYPE_STYLUS`, from `SOURCE_STYLUS`, with the button in `buttonState`.
     */
    private fun SemanticsNodeInteraction.stylusPress(button: Int) {
        val at = fetchSemanticsNode().boundsInRoot.center
        val time = SystemClock.uptimeMillis()
        fun event(action: Int) = MotionEvent.obtain(
            time, time, action, 1,
            arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_STYLUS }),
            arrayOf(MotionEvent.PointerCoords().apply { x = at.x; y = at.y; pressure = 1f; size = 1f }),
            0, button, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS, 0,
        )
        compose.runOnIdle {
            view.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN))
            view.dispatchTouchEvent(event(MotionEvent.ACTION_UP))
        }
        compose.waitForIdle()
    }

    /**
     * The device's text classifier (smart selection), set on the activity's `TextClassificationManager`: whatever is
     * selected is a link, with an app's action ([ESCAPE_LINK], a `RemoteAction`) to open it.
     */
    private class LinkClassifier(private val context: Context) : TextClassifier {
        var asked = 0

        private fun classification(text: CharSequence, start: Int, end: Int): TextClassification {
            val open = PendingIntent.getActivity(context, 0, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), PendingIntent.FLAG_IMMUTABLE)
            val icon = Icon.createWithBitmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
            return TextClassification.Builder()
                .setText(text.subSequence(start, end).toString())
                .setEntityType(TextClassifier.TYPE_URL, 1f)
                .addAction(RemoteAction(icon, ESCAPE_LINK, ESCAPE_LINK, open))
                .build()
        }

        override fun suggestSelection(request: TextSelection.Request): TextSelection {
            asked++
            return TextSelection.Builder(request.startIndex, request.endIndex)
                .setEntityType(TextClassifier.TYPE_URL, 1f)
                .setTextClassification(classification(request.text, request.startIndex, request.endIndex))
                .build()
        }

        override fun classifyText(request: TextClassification.Request): TextClassification {
            asked++
            return classification(request.text, request.startIndex, request.endIndex)
        }
    }

    private fun installLinkClassifier(): LinkClassifier = LinkClassifier(context).also {
        context.getSystemService(TextClassificationManager::class.java).setTextClassifier(it)
    }

    /**
     * A caller's decorator that provides its own text locals around the inner field: toolbar and dropdown providers, a
     * legacy TextToolbar and a clipboard that writes the system clipboard (as the platform's does). Each records what
     * it is asked in [calls]. Its box has the kit's padding, so the tests' touch points still land on the first word.
     */
    private class ForeignTextLocals(private val system: ClipboardManager) {
        val calls = ArrayList<String>()

        private fun provider(name: String) = object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                calls += "$name: ${dataProvider.data().components.map { (it as? TextContextMenuItem)?.label ?: it.key }}"
            }
        }

        private val toolbar = provider("toolbar provider")
        private val dropdown = provider("dropdown provider")

        private val textToolbar = object : TextToolbar {
            override val status: TextToolbarStatus get() = TextToolbarStatus.Hidden
            override fun hide() = Unit
            override fun showMenu(
                rect: Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                onSelectAllRequested: (() -> Unit)?,
            ) {
                calls += "TextToolbar"
            }
        }

        private val clipboard = object : AndroidClipboard {
            override val clipboardManager: ClipboardManager get() = system

            override suspend fun getClipEntry(): ClipEntry? {
                calls += "clipboard read"
                return system.primaryClip?.let(::ClipEntry)
            }

            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                calls += "clipboard write"
                clipEntry?.let { system.setPrimaryClip(it.clipData) }
            }
        }

        val decorator = TextFieldDecorator { innerTextField ->
            Box(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                CompositionLocalProvider(
                    LocalTextContextMenuToolbarProvider provides toolbar,
                    LocalTextContextMenuDropdownProvider provides dropdown,
                    LocalTextToolbar provides textToolbar,
                    LocalClipboard provides clipboard,
                ) { innerTextField() }
            }
        }
    }

    // ── The text menu ────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `long-press - the kit's menu with exactly Cut, Copy, Paste, Select all - no platform toolbar, no PROCESS_TEXT`() {
        installProcessTextActivity()
        KidClipStore.put("paste me")
        showKidField()
        val recorder = ActionModeRecorder(compose.activity)
        kidField.longPressFirstWord()

        assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
        assertNoForeignActions()
        assertKidMenuWithAllFour()
    }

    @Test
    fun `positive control - a stock field's long-press toolbar offers the PROCESS_TEXT activity`() {
        installProcessTextActivity()
        setClipboardText("paste me")
        showStockField()
        val recorder = ActionModeRecorder(compose.activity)
        stockField.longPressFirstWord(x = STOCK_TEXT_X)

        assertEquals(1, recorder.started.size)
        assertTrue("the stock toolbar shows the escape: ${recorder.started}", ESCAPE in recorder.started.single())
    }

    @Test
    fun `right-click - the same four items, at the pointer, no PROCESS_TEXT`() {
        installProcessTextActivity()
        KidClipStore.put("paste me")
        val state = showKidField()
        val recorder = ActionModeRecorder(compose.activity)
        compose.runOnIdle { state.edit { selection = TextRange(0, 5) } } // "Hello"
        kidField.rightClickFirstWord()

        assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
        assertNoForeignActions()
        assertKidMenuWithAllFour()
    }

    @Test
    fun `positive control - a stock field's right-click menu offers the PROCESS_TEXT activity`() {
        installProcessTextActivity()
        val state = showStockField()
        compose.runOnIdle { state.edit { selection = TextRange(0, 5) } }
        stockField.rightClickFirstWord(x = STOCK_TEXT_X)

        compose.onAllNodes(hasText(ESCAPE), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `smart selection - the text classifier's action never shows, long-press or right-click, and no platform toolbar starts`() {
        val classifier = installLinkClassifier()
        KidClipStore.put("paste me")
        val state = showKidField()
        val recorder = ActionModeRecorder(compose.activity)

        kidField.longPressFirstWord()
        assertTrue("the field asked the classifier (so its action was on offer)", classifier.asked > 0)
        assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
        assertNoForeignActions()
        assertKidMenuWithAllFour()

        select(state, 0, 5)
        kidField.rightClickFirstWord()
        assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
        assertNoForeignActions()
        assertKidMenuWithAllFour()
    }

    @Test
    fun `positive control - a stock field's toolbar offers the text classifier's action`() {
        installLinkClassifier()
        showStockField()
        val recorder = ActionModeRecorder(compose.activity)
        stockField.longPressFirstWord(x = STOCK_TEXT_X)

        assertEquals(1, recorder.started.size)
        assertTrue("the stock toolbar shows the classifier's action: ${recorder.started}", ESCAPE_LINK in recorder.started.single())
    }

    @Test
    fun `dragging a selection handle - the menu that comes back is still the kit's`() {
        installProcessTextActivity()
        KidClipStore.put("paste me")
        val state = showKidField(text = LONG_TEXT)
        val recorder = ActionModeRecorder(compose.activity)
        kidField.longPressFirstWord()
        val before = compose.runOnIdle { state.selection }

        val handles = compose.onAllNodes(isSelectionHandle, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        assertTrue("selection handles show after a long-press", handles.isNotEmpty())
        compose.onAllNodes(isSelectionHandle, useUnmergedTree = true)[handles.lastIndex].performTouchInput {
            down(center)
            moveBy(Offset(20.dp.toPx(), 0f))
            moveBy(Offset(20.dp.toPx(), 0f))
            up()
        }
        compose.waitForIdle()

        val after = compose.runOnIdle { state.selection }
        assertNotEquals("the drag moved the selection", before, after)
        assertTrue("the drag did not select everything ($after)", after.length < LONG_TEXT.length)
        assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
        assertNoForeignActions()
        assertKidMenuWithAllFour()
    }

    @Test
    fun `legacy TextToolbar path (new context menu turned off) - still the kit's menu, no platform toolbar, no Autofill`() {
        assertTrue("Compose 1.13 default: KidTextField relies on the new text context menu", ComposeFoundationFlags.isNewContextMenuEnabled)
        ComposeFoundationFlags.isNewContextMenuEnabled = false
        try {
            installProcessTextActivity()
            KidClipStore.put("paste me")
            showKidField()
            val recorder = ActionModeRecorder(compose.activity)
            kidField.longPressFirstWord()

            assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
            assertNoForeignActions()
            assertKidMenuWithAllFour()

            // The legacy items work too, with the kit clipboard.
            menuItem(KidTestTags.TEXT_MENU_COPY).performClick()
            compose.waitForIdle()
            assertEquals("Hello", KidClipStore.text)
            assertFalse(clipboard.hasPrimaryClip())
        } finally {
            ComposeFoundationFlags.isNewContextMenuEnabled = true
        }
    }

    @Test
    fun `legacy path, right-click - nothing opens - no Autofill item, no autofill request - in an empty field or at a cursor`() {
        ComposeFoundationFlags.isNewContextMenuEnabled = false
        installProcessTextActivity()
        val state = showKidField(text = "")
        val recorder = ActionModeRecorder(compose.activity)

        // An empty field, and a collapsed cursor in text: where Compose's legacy menu would add Autofill.
        kidField.mouseRightClick()
        assertEquals("no menu in an empty field", emptyList<String>(), shownWords())
        compose.runOnIdle { state.setTextAndPlaceCursorAtEnd(TEXT) }
        kidField.mouseRightClick()
        assertEquals("no menu at a cursor", emptyList<String>(), shownWords())
        // A stylus's secondary button is a secondary press too (Compose's isSecondaryPressed).
        kidField.stylusPress(MotionEvent.BUTTON_STYLUS_SECONDARY)
        assertEquals("no menu from a stylus's secondary button", emptyList<String>(), shownWords())

        assertNoForeignActions()
        assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
        assertEquals("autofill was never requested", emptyList<View>(), RecordingAutofillManager.requests)
        // The long-press toolbar is still the kit's.
        kidField.longPressFirstWord()
        assertEquals(listOf(KidTestTags.TEXT_MENU_CUT, KidTestTags.TEXT_MENU_COPY, KidTestTags.TEXT_MENU_SELECT_ALL), kidMenuItems())
    }

    @Test
    fun `positive control - in the legacy path a stock field's right-click menu offers Autofill, which asks the autofill service`() {
        ComposeFoundationFlags.isNewContextMenuEnabled = false
        showStockField(text = "")
        // A stylus's barrel button (BUTTON_STYLUS_PRIMARY) is a primary press to Compose: no menu, even here.
        stockField.stylusPress(MotionEvent.BUTTON_STYLUS_PRIMARY)
        assertEquals("a stylus's barrel button opens no menu", emptyList<String>(), shownWords())

        stockField.mouseRightClick()
        assertTrue("the legacy menu offers Autofill: ${shownWords()}", "Autofill" in shownWords())
        compose.onNode(hasText("Autofill"), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, RecordingAutofillManager.requests.size)

        // A stylus's secondary button opens the same menu.
        stockField.stylusPress(MotionEvent.BUTTON_STYLUS_SECONDARY)
        assertTrue("a stylus's secondary button opens the legacy menu: ${shownWords()}", "Autofill" in shownWords())
    }

    @Test
    fun `positive control - in the legacy path a stock field starts the platform toolbar`() {
        ComposeFoundationFlags.isNewContextMenuEnabled = false
        try {
            showStockField()
            val recorder = ActionModeRecorder(compose.activity)
            stockField.longPressFirstWord(x = STOCK_TEXT_X)
            assertEquals(1, recorder.started.size)
        } finally {
            ComposeFoundationFlags.isNewContextMenuEnabled = true
        }
    }

    @Test
    fun `a decorator's own menu providers, TextToolbar and clipboard get nothing - long-press, Ctrl+C and right-click stay the kit's`() {
        installProcessTextActivity()
        KidClipStore.put("paste me")
        val writes = systemClipboardWrites()
        val foreign = ForeignTextLocals(clipboard)
        val state = showKidField { KidTextField(it, LABEL, Modifier.fillMaxWidth(), decorator = foreign.decorator) }
        val recorder = ActionModeRecorder(compose.activity)

        // Compose asks for the long-press menu from inside the inner field, where the decorator's provider is.
        kidField.longPressFirstWord()
        assertEquals("the decorator's providers were never asked", emptyList<String>(), foreign.calls)
        assertKidMenuWithAllFour()
        menuItem(KidTestTags.TEXT_MENU_COPY).performClick()
        compose.waitForIdle()
        assertEquals("Hello", KidClipStore.text)

        // The menu's Copy collapsed the selection: select the word again for Ctrl+C and the right-click.
        KidClipStore.put(null)
        select(state, 0, 5)
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        compose.waitForIdle()
        assertEquals("Hello", KidClipStore.text)

        kidField.rightClickFirstWord()
        assertKidMenuWithAllFour()

        assertEquals("the decorator's providers, toolbar and clipboard were never used", emptyList<String>(), foreign.calls)
        assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
        assertNoForeignActions()
        assertEquals("the system clipboard was never written", 0, writes())
    }

    @Test
    fun `legacy path - a decorator's own TextToolbar gets nothing, the long-press menu is the kit's`() {
        ComposeFoundationFlags.isNewContextMenuEnabled = false
        KidClipStore.put("paste me")
        val foreign = ForeignTextLocals(clipboard)
        showKidField { KidTextField(it, LABEL, Modifier.fillMaxWidth(), decorator = foreign.decorator) }
        val recorder = ActionModeRecorder(compose.activity)

        kidField.longPressFirstWord()
        assertEquals("the decorator's TextToolbar was never asked", emptyList<String>(), foreign.calls)
        assertEquals("no platform text toolbar may start", emptyList<List<String>>(), recorder.started)
        assertKidMenuWithAllFour()
    }

    @Test
    fun `menu items do what they say, with the kit clipboard, and the menu closes after Cut, Copy and Paste`() {
        setClipboardText(PARENT_CLIP)
        val writes = systemClipboardWrites()
        val state = showKidField()
        fun reset() = compose.runOnIdle { state.setTextAndPlaceCursorAtEnd(TEXT) }
        fun assertMenuClosed() = compose.onAllNodes(hasTestTag(KidTestTags.TEXT_MENU), useUnmergedTree = true).assertCountEquals(0)

        // Copy: the kit clipboard gets the plain text.
        kidField.longPressFirstWord()
        assertEquals(TextRange(0, 5), compose.runOnIdle { state.selection })
        menuItem(KidTestTags.TEXT_MENU_COPY).performClick()
        compose.waitForIdle()
        assertEquals("Hello", KidClipStore.text)
        assertEquals(TEXT, text(state))
        assertMenuClosed()

        // Select all.
        reset()
        kidField.longPressFirstWord()
        menuItem(KidTestTags.TEXT_MENU_SELECT_ALL).performClick()
        compose.waitForIdle()
        assertEquals(TextRange(0, TEXT.length), compose.runOnIdle { state.selection })

        // Cut.
        reset()
        KidClipStore.put(null)
        kidField.longPressFirstWord()
        menuItem(KidTestTags.TEXT_MENU_CUT).performClick()
        compose.waitForIdle()
        assertEquals(" kids", text(state))
        assertEquals("Hello", KidClipStore.text)
        assertMenuClosed()

        // Paste, over the selected word, from the kit clipboard.
        KidClipStore.put("Brave")
        reset()
        kidField.longPressFirstWord()
        menuItem(KidTestTags.TEXT_MENU_PASTE).performClick()
        compose.waitForIdle()
        assertEquals("Brave kids", text(state))
        assertMenuClosed()

        assertEquals("the system clipboard keeps what it had", PARENT_CLIP, systemClipText())
        assertEquals("the system clipboard was never written", 0, writes())
    }

    @Test
    fun `positive control - a stock field's copy writes the system clipboard`() {
        val writes = systemClipboardWrites()
        val state = showStockField()
        focus(stockField)
        select(state, 0, 5)
        stockField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        compose.waitForIdle()
        assertEquals("Hello", systemClipText())
        assertEquals(1, writes())
    }

    // ── The clipboard ────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `copy and cut never write the system clipboard - Ctrl+C and X, the keyboard's commands - and paste in the app works`() {
        setClipboardText(PARENT_CLIP)
        val writes = systemClipboardWrites()
        val state = showKidField()
        focus(kidField)

        select(state, 6, 10) // "kids"
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        compose.waitForIdle()
        assertEquals("kids", KidClipStore.text)
        select(state, 0, 6) // "Hello "
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.X) } }
        compose.waitForIdle()
        assertEquals("kids", text(state))
        assertEquals("Hello ", KidClipStore.text)

        // The keyboard's own copy and cut.
        val connection = inputConnection()
        select(state, 0, 2) // "ki"
        compose.runOnIdle { connection.performContextMenuAction(android.R.id.copy) }
        compose.waitForIdle()
        assertEquals("ki", KidClipStore.text)
        select(state, 2, 4) // "ds"
        compose.runOnIdle { connection.performContextMenuAction(android.R.id.cut) }
        compose.waitForIdle()
        assertEquals("ki", text(state))
        assertEquals("ds", KidClipStore.text)

        assertEquals("the system clipboard keeps what it had", PARENT_CLIP, systemClipText())
        assertEquals("the system clipboard was never written", 0, writes())

        // Paste in the app, from the kit clipboard: Ctrl+V and the keyboard's paste.
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals("kids", text(state))
        compose.runOnIdle { connection.performContextMenuAction(android.R.id.paste) }
        compose.waitForIdle()
        assertEquals("kidsds", text(state))
    }

    @Test
    fun `by default a system clip is never pasted - Ctrl+V, Shift+Insert, the Paste key, the keyboard's paste - and the menu has no Paste`() {
        setClipboardText(PARENT_CLIP)
        val state = showKidField()
        focus(kidField)
        compose.runOnIdle { state.edit { selection = TextRange(length) } }
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        kidField.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Insert) } }
        kidField.performKeyInput { pressKey(Key.Paste) }
        val connection = inputConnection()
        compose.runOnIdle { connection.performContextMenuAction(android.R.id.paste) }
        compose.waitForIdle()
        assertEquals(TEXT, text(state))

        kidField.longPressFirstWord()
        assertEquals(listOf(KidTestTags.TEXT_MENU_CUT, KidTestTags.TEXT_MENU_COPY, KidTestTags.TEXT_MENU_SELECT_ALL), kidMenuItems())
    }

    @Test
    fun `allowSystemClipboardPaste - a system clip pastes as plain text, from the keys and from the menu`() {
        clipboard.setPrimaryClip(ClipData.newHtmlText("web", "Hello kids", "<b>Hello</b> kids"))
        val state = showKidField(text = "") { KidTextField(it, LABEL, Modifier.fillMaxWidth(), allowSystemClipboardPaste = true) }
        focus(kidField)
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals("Hello kids", text(state))

        // The menu offers Paste although the kit clipboard is empty: over the selected "Hello".
        kidField.longPressFirstWord()
        assertKidMenuWithAllFour()
        menuItem(KidTestTags.TEXT_MENU_PASTE).performClick()
        compose.waitForIdle()
        assertEquals("Hello kids kids", text(state))
        assertNull("a system clip is not copied into the kit clipboard", KidClipStore.text)
    }

    @Test
    fun `the kit clipboard is shared by the app's fields - copy in one, paste from the menu of another`() {
        val first = TextFieldState(TEXT)
        val second = TextFieldState("Bye")
        compose.setContent {
            Host {
                Column {
                    KidTextField(first, LABEL, Modifier.fillMaxWidth())
                    KidTextField(second, LABEL, Modifier.fillMaxWidth())
                }
            }
        }
        compose.waitForIdle()
        val fields = compose.onAllNodesWithTag(KidTestTags.TEXT_FIELD)
        fields[0].longPressFirstWord()
        menuItem(KidTestTags.TEXT_MENU_COPY).performClick()
        compose.waitForIdle()

        fields[1].longPressFirstWord()
        menuItem(KidTestTags.TEXT_MENU_PASTE).performClick()
        compose.waitForIdle()
        assertEquals("Hello", text(second))
        assertEquals(TEXT, text(first))
        assertFalse("never through the system clipboard", clipboard.hasPrimaryClip())

        // The right-click menu of the field that is not focused pastes into that field, not into the focused one.
        compose.runOnIdle { second.setTextAndPlaceCursorAtEnd("Bye") }
        focus(fields[0])
        fields[1].rightClickFirstWord()
        menuItem(KidTestTags.TEXT_MENU_PASTE).performClick()
        compose.waitForIdle()
        assertEquals(TEXT, text(first))
        assertTrue(text(second), "Hello" in text(second))
    }

    @Test
    fun `the menu's Paste works with the Clipboard shortcuts off - menu items are not shortcuts`() {
        KidClipStore.put("Brave")
        val state = showKidField { KidTextField(it, LABEL, Modifier.fillMaxWidth(), allowedShortcuts = emptySet()) }
        kidField.longPressFirstWord()
        menuItem(KidTestTags.TEXT_MENU_PASTE).performClick()
        compose.waitForIdle()
        assertEquals("Brave kids", text(state))
    }

    @Test
    fun `an empty field's menu offers Paste from the kit clipboard - long-press and right-click`() {
        KidClipStore.put("Hello")
        val state = showKidField(text = "")
        kidField.longPressFirstWord()
        assertEquals(listOf(KidTestTags.TEXT_MENU_PASTE), kidMenuItems())
        menuItem(KidTestTags.TEXT_MENU_PASTE).performClick()
        compose.waitForIdle()
        assertEquals("Hello", text(state))

        compose.runOnIdle { state.clearText() }
        kidField.mouseRightClick()
        assertEquals(listOf(KidTestTags.TEXT_MENU_PASTE), kidMenuItems())
        menuItem(KidTestTags.TEXT_MENU_PASTE).performClick()
        compose.waitForIdle()
        assertEquals("Hello", text(state))
    }

    @Test
    fun `a 1 MB clip is cut to 10,000 characters - the kit clipboard, a system paste, a copy`() {
        val big = "a".repeat(1_000_000)
        KidClipStore.put(big)
        assertEquals(KID_TEXT_CAP, KidClipStore.text?.length)
        // Never half a surrogate pair.
        KidClipStore.put("a" + "\uD83D\uDE00".repeat(6_000))
        assertEquals(KID_TEXT_CAP - 1, KidClipStore.text?.length)
        assertFalse(Character.isHighSurrogate(KidClipStore.text!!.last()))

        KidClipStore.put(null)
        setClipboardText(big)
        val state = showKidField(text = "") {
            KidTextField(it, LABEL, Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3), allowSystemClipboardPaste = true)
        }
        focus(kidField)
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals(KID_TEXT_CAP, text(state).length)

        // A copy of a longer text keeps 10,000 characters too.
        kidField.performKeyInput { pressKey(Key.B) }
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.A) } }
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        compose.waitForIdle()
        assertEquals(KID_TEXT_CAP + 1, text(state).length)
        assertEquals(KID_TEXT_CAP, KidClipStore.text?.length)
    }

    // ── Plain text only ──────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `a paste of HTML or styled text lands as plain text`() {
        val state = showKidField(text = "") { KidTextField(it, LABEL, Modifier.fillMaxWidth(), allowSystemClipboardPaste = true) }
        focus(kidField)
        clipboard.setPrimaryClip(ClipData.newHtmlText("web", "Hello kids", "<b>Hello</b> <a href=\"https://example.com\">kids</a>"))
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals("Hello kids", compose.runOnIdle { state.text.toString() })

        compose.runOnIdle { state.clearText() }
        val styled = SpannableString("Bold kids").apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(URLSpan("https://example.com"), 5, 9, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("styled", styled))
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals("Bold kids", compose.runOnIdle { state.text.toString() })
    }

    @Test
    fun `under a content receiver, a paste offers only plain text - no HTML, no spans - and still lands`() {
        val state = showKidField(text = "", receiveContent = true) { KidTextField(it, LABEL, Modifier.fillMaxWidth(), allowSystemClipboardPaste = true) }
        focus(kidField)
        clipboard.setPrimaryClip(ClipData.newHtmlText("web", "Hello kids", "<b>Hello</b> <a href=\"https://example.com\">kids</a>"))
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals("Hello kids", compose.runOnIdle { state.text.toString() })
        val offered = received.single().clipEntry.clipData
        assertEquals(listOf(ClipDescription.MIMETYPE_TEXT_PLAIN), (0 until offered.description.mimeTypeCount).map { offered.description.getMimeType(it) })
        assertNull(offered.getItemAt(0).htmlText)
        assertNull(offered.getItemAt(0).uri)
        assertFalse(offered.getItemAt(0).text is Spanned)
    }

    @Test
    fun `positive control - under a receiver, a stock paste hands over the HTML`() {
        showStockField(text = "", receiveContent = true)
        focus(stockField)
        clipboard.setPrimaryClip(ClipData.newHtmlText("web", "Hello kids", "<b>Hello</b> kids"))
        stockField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals(1, received.size)
        assertEquals("<b>Hello</b> kids", received.single().clipEntry.clipData.getItemAt(0).htmlText)
    }

    @Test
    fun `an image on the clipboard is refused - nothing pasted, nothing handed to a receiver`() {
        val state = showKidField(receiveContent = true) { KidTextField(it, LABEL, Modifier.fillMaxWidth(), allowSystemClipboardPaste = true) }
        focus(kidField)
        clipboard.setPrimaryClip(ClipData.newRawUri("photo", Uri.parse(IMAGE)))
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals(TEXT, compose.runOnIdle { state.text.toString() })
        assertEquals(emptyList<TransferableContent>(), received)
    }

    @Test
    fun `positive control - under a receiver, a stock paste hands over the image`() {
        showStockField(receiveContent = true)
        focus(stockField)
        clipboard.setPrimaryClip(ClipData.newRawUri("photo", Uri.parse(IMAGE)))
        stockField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals(IMAGE, received.single().clipEntry.clipData.getItemAt(0).uri.toString())
    }

    @Test
    fun `a drop - an outer receiver never sees the image, plain text lands, a text over 10,000 characters is refused`() {
        val state = showKidField(text = "", receiveContent = true)
        val photoAndWords = ClipData(ClipDescription("drop", arrayOf("image/png", ClipDescription.MIMETYPE_TEXT_PLAIN)), ClipData.Item(Uri.parse(IMAGE)))
        photoAndWords.addItem(ClipData.Item("kids"))
        drop(kidField, photoAndWords)
        assertEquals("kids", text(state))
        assertTrue("the receiver was asked", received.isNotEmpty())
        assertReceiverSawOnlyPlainText()

        received.clear()
        drop(kidField, ClipData.newPlainText("big", "a".repeat(1_000_000)))
        assertEquals("kids", text(state))
        assertEquals(emptyList<TransferableContent>(), received)
    }

    @Test
    fun `positive control - a stock field's drop hands the image to the receiver`() {
        val state = showStockField(text = "", receiveContent = true)
        val photoAndWords = ClipData(ClipDescription("drop", arrayOf("image/png", ClipDescription.MIMETYPE_TEXT_PLAIN)), ClipData.Item(Uri.parse(IMAGE)))
        photoAndWords.addItem(ClipData.Item("kids"))
        drop(stockField, photoAndWords)
        assertEquals("kids", text(state))
        assertEquals(IMAGE, received.single().clipEntry.clipData.getItemAt(0).uri.toString())
    }

    @Test
    fun `keyboard GIFs, stickers and images are refused (commitContent), even under a receiver, and the keyboard is told`() {
        showKidField(receiveContent = true)
        focus(kidField)
        val info = EditorInfo()
        val connection = inputConnection(info)
        assertNull("the keyboard is told: no rich content", info.contentMimeTypes)
        assertFalse(info.extras?.containsKey(COMPAT_MIME_TYPES_KEY) == true)

        val sticker = InputContentInfo(Uri.parse(IMAGE), ClipDescription("sticker", arrayOf("image/png")))
        assertFalse("commitContent must be refused", compose.runOnIdle { connection.commitContent(sticker, 0, null) })
        assertFalse("the AndroidX commitContent command must be refused", compose.runOnIdle { connection.performPrivateCommand(COMPAT_COMMIT_CONTENT, Bundle()) })
        compose.waitForIdle()
        assertEquals(emptyList<TransferableContent>(), received)
        assertEquals(TEXT, kidField.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun `positive control - a stock field under a receiver advertises and takes keyboard images`() {
        showStockField(receiveContent = true)
        focus(stockField)
        val info = EditorInfo()
        val connection = inputConnection(info)
        assertTrue(info.contentMimeTypes.orEmpty().isNotEmpty())
        val sticker = InputContentInfo(Uri.parse(IMAGE), ClipDescription("sticker", arrayOf("image/png")))
        assertTrue(compose.runOnIdle { connection.commitContent(sticker, 0, null) })
        compose.waitForIdle()
        assertEquals(1, received.size)
    }

    // ── Keyboard (IME) ───────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `the keyboard is told - no personalised learning, no extract UI, no suggestions, no microphone key`() {
        showKidField { KidTextField(it, LABEL, Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(platformImeOptions = PlatformImeOptions("com.example.keyboard.gifs"))) }
        focus(kidField)
        val info = EditorInfo()
        inputConnection(info)
        assertTrue("IME_FLAG_NO_PERSONALIZED_LEARNING", info.imeOptions has EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertTrue("IME_FLAG_NO_EXTRACT_UI", info.imeOptions has EditorInfo.IME_FLAG_NO_EXTRACT_UI)
        assertTrue("IME_FLAG_NO_FULLSCREEN", info.imeOptions has EditorInfo.IME_FLAG_NO_FULLSCREEN)
        assertEquals(InputType.TYPE_CLASS_TEXT, info.inputType and InputType.TYPE_MASK_CLASS)
        assertTrue("TYPE_TEXT_FLAG_NO_SUGGESTIONS", info.inputType has InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertFalse("TYPE_TEXT_FLAG_AUTO_CORRECT", info.inputType has InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertEquals("privateImeOptions: no microphone key, and nothing of the caller's", "nm", info.privateImeOptions)
        assertNull("contentMimeTypes", info.contentMimeTypes)
    }

    @Test
    fun `the parent's settings pass through - learning allowed, suggestions with autoCorrectEnabled`() {
        showKidField {
            KidTextField(
                it, LABEL, Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = true),
                allowPersonalizedLearning = true,
            )
        }
        focus(kidField)
        val info = EditorInfo()
        inputConnection(info)
        assertFalse(info.imeOptions has EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertTrue("never the full-screen editor", info.imeOptions has EditorInfo.IME_FLAG_NO_EXTRACT_UI)
        assertFalse(info.inputType has InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertTrue(info.inputType has InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
    }

    @Test
    fun `positive control - a stock field does not ask for no-learning`() {
        showStockField()
        focus(stockField)
        val info = EditorInfo()
        inputConnection(info)
        assertFalse(info.imeOptions has EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertFalse(info.inputType has InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertNull(info.privateImeOptions)
    }

    @Test
    fun `password, e-mail, URI and phone keyboards become a plain text keyboard`() {
        var type by mutableStateOf(KeyboardType.Password)
        val state = TextFieldState(TEXT)
        compose.setContent {
            Host {
                key(type) { KidTextField(state, LABEL, Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = type)) }
            }
        }
        for (each in listOf(KeyboardType.Password, KeyboardType.Email, KeyboardType.Uri, KeyboardType.Phone, KeyboardType.NumberPassword)) {
            type = each
            compose.waitForIdle()
            focus(kidField)
            val info = EditorInfo()
            inputConnection(info)
            val kind = info.inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)
            assertEquals("$each", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL, kind)
            assertTrue("$each", info.inputType has InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            assertNull("$each", kidField.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentType))
        }
    }

    @Test
    fun `the keyboard's own cut, copy, paste and select-all commands follow allowedShortcuts`() {
        var allowed by mutableStateOf(emptySet<KidTextShortcut>())
        val state = TextFieldState(TEXT)
        compose.setContent { Host { KidTextField(state, LABEL, Modifier.fillMaxWidth(), allowedShortcuts = allowed) } }
        focus(kidField)
        compose.runOnIdle { state.edit { selection = TextRange(0, 5) } }
        val connection = inputConnection()
        // (Compose's connection answers false to these commands even when it carries them out: check the effects.)
        compose.runOnIdle {
            connection.performContextMenuAction(android.R.id.copy)
            connection.performContextMenuAction(android.R.id.cut)
            connection.performContextMenuAction(android.R.id.selectAll)
        }
        compose.waitForIdle()
        assertEquals(TEXT, compose.runOnIdle { state.text.toString() })
        assertEquals(TextRange(0, 5), compose.runOnIdle { state.selection })
        assertNull(KidClipStore.text)

        // The positive control, on the same connection: the parent turns the features on.
        allowed = KidTextShortcut.Default
        compose.waitForIdle()
        compose.runOnIdle { connection.performContextMenuAction(android.R.id.copy) }
        compose.waitForIdle()
        assertEquals("Hello", KidClipStore.text)
        assertFalse(clipboard.hasPrimaryClip())
        compose.runOnIdle { connection.performContextMenuAction(android.R.id.selectAll) }
        compose.waitForIdle()
        assertEquals(TextRange(0, TEXT.length), compose.runOnIdle { state.selection })
    }

    @Test
    fun `keys from the keyboard - Call, Search, Assist and other system keys never reach the window, typing, Delete and Enter work`() {
        val state = showKidField(text = "") { KidTextField(it, LABEL, Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.MultiLine()) }
        focus(kidField)
        val window = WindowKeyRecorder(compose.activity)
        val connection = inputConnection()
        for (code in SYSTEM_KEYS) assertTrue("${android.view.KeyEvent.keyCodeToString(code)} is taken", sendKey(connection, code))
        compose.waitForIdle()
        assertEquals(emptyList<Int>(), window.keys)
        assertEquals(emptyList<Int>(), bubbled.map { it.nativeKeyEvent.keyCode })

        for (code in listOf(android.view.KeyEvent.KEYCODE_H, android.view.KeyEvent.KEYCODE_I, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_A, android.view.KeyEvent.KEYCODE_DEL)) {
            sendKey(connection, code)
        }
        compose.waitForIdle()
        assertEquals("hi\n", text(state))
    }

    @Test
    fun `positive control - a stock field passes the keyboard's Call key on to the window`() {
        showStockField()
        focus(stockField)
        val window = WindowKeyRecorder(compose.activity)
        val connection = inputConnection()
        sendKey(connection, android.view.KeyEvent.KEYCODE_CALL)
        compose.waitForIdle()
        assertTrue("the window got the Call key: ${window.keys}", android.view.KeyEvent.KEYCODE_CALL in window.keys)
    }

    @Test
    fun `the keyboard's other menu commands and its system keys never reach Compose's connection`() {
        val seen = ArrayList<String>()
        val inner = object : InputConnectionWrapper(null, false) {
            override fun performContextMenuAction(id: Int): Boolean = seen.add("menu $id")
            override fun sendKeyEvent(event: android.view.KeyEvent): Boolean = seen.add("key ${event.keyCode}")
        }
        val connection = KidInputConnection(inner) { KidTextShortcut.Default }
        val otherCommands = listOf(
            android.R.id.switchInputMethod, android.R.id.startSelectingText, android.R.id.stopSelectingText, android.R.id.copyUrl,
            android.R.id.addToDictionary, android.R.id.undo, android.R.id.redo, android.R.id.replaceText, android.R.id.shareText,
            android.R.id.textAssist, android.R.id.autofill,
        )
        for (id in otherCommands) assertFalse(connection.performContextMenuAction(id))
        for (code in SYSTEM_KEYS) assertTrue(connection.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)))
        assertEquals(emptyList<String>(), seen)

        // What a keyboard needs still goes through.
        connection.performContextMenuAction(android.R.id.selectAll)
        connection.performContextMenuAction(android.R.id.copy)
        for (code in listOf(android.view.KeyEvent.KEYCODE_A, android.view.KeyEvent.KEYCODE_DEL, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_SHIFT_LEFT)) {
            connection.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        }
        assertEquals(
            listOf("menu ${android.R.id.selectAll}", "menu ${android.R.id.copy}", "key 29", "key 67", "key 66", "key 21", "key 59"),
            seen,
        )
    }

    // ── Autofill ─────────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `not an autofill target, and its text is sensitive - even when the caller asks otherwise`() {
        showKidField {
            Column {
                KidTextField(it, LABEL, Modifier.fillMaxWidth().semantics { contentDataType = ContentDataType.Text })
            }
        }
        val node = kidField.fetchSemanticsNode()
        assertEquals(ContentDataType.None, node.contentDataType())
        assertEquals(true, node.config.getOrNull(SemanticsProperties.IsSensitiveData))
        assertNull(node.config.getOrNull(SemanticsProperties.ContentType))
        assertEquals(LABEL, node.config.getOrNull(SemanticsProperties.HintText))
    }

    @Test
    fun `positive control - a stock field is an autofill target, a password one with a hint`() {
        showStockField(keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        val node = stockField.fetchSemanticsNode()
        assertEquals(ContentDataType.Text, node.contentDataType())
        assertEquals(ContentType.Password, node.config.getOrNull(SemanticsProperties.ContentType))
    }

    // ── Hardware keyboard ────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `default shortcuts - select all, copy, paste, undo`() {
        val state = showKidField()
        focus(kidField)
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.A) } }
        compose.waitForIdle()
        assertEquals(TextRange(0, TEXT.length), compose.runOnIdle { state.selection })
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        compose.waitForIdle()
        assertEquals(TEXT, KidClipStore.text)
        compose.runOnIdle { state.edit { selection = TextRange(length) } }
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        compose.waitForIdle()
        assertEquals(TEXT + TEXT, compose.runOnIdle { state.text.toString() })
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        compose.waitForIdle()
        assertEquals(TEXT, compose.runOnIdle { state.text.toString() })
    }

    @Test
    fun `no shortcuts allowed - select all, copy, paste and undo do nothing, typing and moving still work`() {
        val state = showKidField { KidTextField(it, LABEL, Modifier.fillMaxWidth(), allowedShortcuts = emptySet()) }
        focus(kidField)
        KidClipStore.put("pasted")
        compose.runOnIdle { state.edit { selection = TextRange(length) } }
        kidField.performKeyInput { pressKey(Key.S) }
        compose.waitForIdle()
        assertEquals("${TEXT}s", compose.runOnIdle { state.text.toString() })

        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.A) } }
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        kidField.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Insert) } }
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        kidField.performKeyInput { pressKey(Key.Paste) }
        compose.waitForIdle()
        assertEquals("${TEXT}s", compose.runOnIdle { state.text.toString() })
        assertEquals(TextRange(TEXT.length + 1), compose.runOnIdle { state.selection })

        // Moving by word (Ctrl+Left) and selecting (Shift+Left) are editing, not shortcuts.
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.DirectionLeft) } }
        compose.waitForIdle()
        assertNotEquals(TextRange(TEXT.length + 1), compose.runOnIdle { state.selection })
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionRight) } } }
        compose.waitForIdle()
        assertFalse(compose.runOnIdle { state.selection.collapsed })

        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        compose.waitForIdle()
        assertEquals("pasted", KidClipStore.text)
    }

    @Test
    fun `an unknown Ctrl or Meta chord never reaches the screen, the caller's own handler sees it first`() {
        var bold = 0
        showKidField {
            KidTextField(
                it, LABEL,
                Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                    if (event.isCtrlPressed && event.key == Key.I && event.type == KeyEventType.KeyDown) {
                        bold++
                        true
                    } else {
                        false
                    }
                },
            )
        }
        focus(kidField)
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.P) } }
        kidField.performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.C) } }
        kidField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.I) } }
        compose.waitForIdle()
        val chordKeys = setOf(Key.B, Key.P, Key.C, Key.I)
        assertEquals(emptyList<Key>(), bubbled.map { it.key }.filter { it in chordKeys })
        assertEquals("the caller's Ctrl+I handler ran", 1, bold)
    }

    @Test
    fun `positive control - with a stock field the chord reaches the screen`() {
        showStockField()
        focus(stockField)
        stockField.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
        compose.waitForIdle()
        assertTrue(bubbled.any { it.key == Key.B })
    }

    @Test
    fun `flag matrix - a shortcut whose feature is off does nothing`() {
        var state: TextFieldState? = null
        compose.assertGestureGated(
            registry = TestFeatures.registry,
            key = TestFeatures.SelectAll,
            content = {
                KidTestContent(it) {
                    val field = rememberTextFieldState(TEXT).also { s -> state = s }
                    val allowed = if (rememberFeatureEnabled(TestFeatures.SelectAll)) setOf(KidTextShortcut.SelectAll) else emptySet()
                    KidTextField(field, LABEL, Modifier.fillMaxWidth(), allowedShortcuts = allowed)
                }
            },
            arrange = {
                onNodeWithTag(KidTestTags.TEXT_FIELD).performClick()
                waitForIdle()
            },
            perform = { onNodeWithTag(KidTestTags.TEXT_FIELD).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.A) } } },
            probe = { state?.selection },
        )
    }

    // ── Sound, speech and size ───────────────────────────────────────────────────────────────────────────────────

    private class RecordingPool : ClipPool {
        val played = ArrayList<KidSound>()

        override fun play(sound: KidSound) {
            played += sound
        }

        override fun release() = Unit
    }

    @Test
    fun `muting silences the menu's sound effects and its automatic speech (Part A's AutomaticSpeechGate)`() {
        val store = InMemoryLookStore()
        val pool = RecordingPool()
        val flags = DsFeatures.allOn() // sounds and spoken labels on
        val kidSounds = KidSounds(flags, store) { pool }
        val spoken = ArrayList<String>()
        var gate: AutomaticSpeechGate? = null
        val state = TextFieldState(TEXT)
        compose.setContent {
            Host(flags = flags, sounds = kidSounds) {
                gate = LocalAutomaticSpeechGate.current
                KidTextField(state, LABEL, Modifier.fillMaxWidth(), onSpeakLabel = { spoken += it })
            }
        }
        compose.waitForIdle()

        fun round() {
            kidField.longPressFirstWord()
            menuItem(KidTestTags.TEXT_MENU_COPY).performTouchInput { longClick() }
            compose.waitForIdle()
            menuItem(KidTestTags.TEXT_MENU_COPY).performClick()
            compose.waitForIdle()
        }

        assertEquals(true, gate?.isAutomaticSpeechAllowed())
        round()
        assertEquals(listOf("Copy"), spoken)
        assertEquals(listOf(KidSound.TAP), pool.played)

        compose.runOnIdle { store.updateNow { it.copy(muted = true) } }
        assertEquals(false, gate?.isAutomaticSpeechAllowed())
        round()
        assertEquals("muted: no speech", listOf("Copy"), spoken)
        assertEquals("muted: no sound", listOf(KidSound.TAP), pool.played)

        compose.runOnIdle { store.updateNow { it.copy(muted = false) } }
        round()
        assertEquals(listOf("Copy", "Copy"), spoken)
        assertEquals(listOf(KidSound.TAP, KidSound.TAP), pool.played)
    }

    @Test
    fun `the field and its menu meet the 56 dp minimum at every UI size`() {
        var size by mutableStateOf(UiSize.LARGE)
        val state = TextFieldState(TEXT)
        KidClipStore.put("paste me")
        compose.setContent { Host(look = LookSettings(uiSize = size)) { KidTextField(state, LABEL, Modifier.fillMaxWidth()) } }
        kidField.longPressFirstWord()
        for (each in UiSize.entries) {
            size = each
            compose.waitForIdle()
            assertKidMenuWithAllFour()
            val checked = compose.assertTouchTargetsAtLeast(56.dp, where = "KidTextField, $each")
            assertTrue("$each: the field and the four items were checked ($checked)", checked >= 5)
            val height = kidField.fetchSemanticsNode().size.height / view.resources.displayMetrics.density
            assertTrue("$each: the field is at least the secondary size high ($height dp)", height + 0.5f >= each.secondary.value)
        }
    }

    @Test
    fun `the menu's words follow common_labels, its names stay for screen readers`() {
        val state = TextFieldState(TEXT)
        compose.setContent { Host(flags = DsFeatures.allOnExcept(studio.catdad.jr.core.features.CommonFeatures.Labels)) { KidTextField(state, LABEL, Modifier.fillMaxWidth()) } }
        compose.waitForIdle()
        kidField.longPressFirstWord()
        compose.onAllNodes(hasText("Copy"), useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodes(hasContentDescription("Copy") and hasTestTag(KidTestTags.TEXT_MENU_COPY), useUnmergedTree = true).assertCountEquals(1)
    }

    private object TestFeatures {
        private val group = FeatureGroup("test.group", R.string.ds_sound, order = 900)

        val SelectAll = FeatureKey(
            id = "test.select_all",
            title = R.string.ds_text_select_all,
            description = R.string.ds_text_select_all,
            group = group,
            defaults = presetDefaults(little = true, growing = true, bigKid = true),
        )

        val registry: FeatureRegistry = FeatureRegistry.build { feature(SelectAll) }
    }

    private companion object {
        const val TEXT = "Hello kids"
        const val LONG_TEXT = "Hello kids, time to draw"
        const val LABEL = "Name"

        /** What a parent copied in another app: a kid field never overwrites it, nor pastes it unless allowed. */
        const val PARENT_CLIP = "the parent's words"

        /** Keys a keyboard could send that would leave the app (the window's fallback handler) or start something. */
        val SYSTEM_KEYS = listOf(
            android.view.KeyEvent.KEYCODE_CALL, android.view.KeyEvent.KEYCODE_SEARCH, android.view.KeyEvent.KEYCODE_ASSIST,
            android.view.KeyEvent.KEYCODE_VOICE_ASSIST, android.view.KeyEvent.KEYCODE_EXPLORER, android.view.KeyEvent.KEYCODE_ENVELOPE,
            android.view.KeyEvent.KEYCODE_SETTINGS, android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_CAMERA,
            android.view.KeyEvent.KEYCODE_ESCAPE, android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_UNKNOWN,
        )
        const val STOCK = "stock"

        /** The label of the installed PROCESS_TEXT activity: it must never show in kid UI. */
        const val ESCAPE = "Kid Escape Hatch"

        /** The title of the text classifier's action (smart selection): it must never show in kid UI. */
        const val ESCAPE_LINK = "Escape link"

        const val IMAGE = "content://com.example.keyboard/sticker.png"
        const val COMPAT_MIME_TYPES_KEY = "androidx.core.view.inputmethod.EditorInfoCompat.CONTENT_MIME_TYPES"
        const val COMPAT_COMMIT_CONTENT = "androidx.core.view.inputmethod.InputConnectionCompat.COMMIT_CONTENT"

        /** Inside the first word: past the kit's 2 dp outline and 20 dp padding. */
        const val KID_TEXT_X = 34f

        /** Inside the first word of a stock field (no padding). */
        const val STOCK_TEXT_X = 12f

        val ALL_FOUR = listOf(KidTestTags.TEXT_MENU_CUT, KidTestTags.TEXT_MENU_COPY, KidTestTags.TEXT_MENU_PASTE, KidTestTags.TEXT_MENU_SELECT_ALL)

        val isKidMenuItem = SemanticsMatcher("is a kid text-menu item") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(KidTestTags.TEXT_MENU + ":") == true
        }

        /** Compose's selection handles carry a semantics key named "SelectionHandleInfo" (internal to foundation). */
        val isSelectionHandle = SemanticsMatcher("is a selection handle") { node -> node.config.any { it.key.name == "SelectionHandleInfo" } }

        infix fun Int.has(flag: Int): Boolean = this and flag == flag
    }
}
