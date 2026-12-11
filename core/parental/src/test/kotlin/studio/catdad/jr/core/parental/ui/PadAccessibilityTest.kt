package studio.catdad.jr.core.parental.ui

import android.content.pm.ApplicationInfo
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.parental.R
import studio.catdad.jr.core.parental.SettingChange
import studio.catdad.jr.core.parental.crypto.RecoveryCodes
import studio.catdad.jr.core.parental.testing.CODE
import studio.catdad.jr.core.parental.testing.ParentalUiFixture
import studio.catdad.jr.core.parental.testing.ParentalUiFixture.Companion.PIN
import studio.catdad.jr.core.parental.testing.RecordingHaptics
import studio.catdad.jr.core.parental.testing.RecordingSounds
import studio.catdad.jr.core.parental.testing.WithKitFeedback
import studio.catdad.jr.core.parental.testing.description
import studio.catdad.jr.core.parental.testing.plural
import studio.catdad.jr.core.parental.testing.press
import studio.catdad.jr.core.parental.testing.spokenText
import studio.catdad.jr.core.parental.testing.string
import studio.catdad.jr.core.parental.testing.typeOnPad
import studio.catdad.jr.core.parental.testing.waitFor
import studio.catdad.jr.core.parental.testing.waitForTag
import studio.catdad.jr.core.parental.testing.waitForText
import studio.catdad.jr.core.parental.testing.windowViews
import studio.catdad.jr.core.parental.ui.ParentalTestTags.CODE_SLOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.CODE_WRITTEN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.FORGOT_PIN
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_DELETE
import studio.catdad.jr.core.parental.ui.ParentalTestTags.KEY_OK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.NAV_BACK
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PIN_DOTS
import studio.catdad.jr.core.parental.ui.ParentalTestTags.PRIMARY
import studio.catdad.jr.core.parental.ui.ParentalTestTags.RECOVERY_CODE

/**
 * What a screen reader can learn from the pads (owner decision, WP-C02: TalkBack is off by default for the PIN
 * prompts). Every character key of every pad screen (the first run's PIN pad, the prompt's PIN pad and its "Forgot
 * PIN" recovery pad, Change PIN's and New recovery code's PIN pads) is met as TalkBack meets it: its semantics, the
 * `AccessibilityNodeInfo` its view hands out, and the events an accessibility focus and a click send (Compose's
 * accessibility forced on, events caught on their way to the window). By default every key of a pad says the same
 * neutral name and nothing else; with "Read PIN keys aloud" on, each says its character. Either way the typed count is
 * announced, and Delete and OK keep their names. A new recovery code (first run, New recovery code) follows the same
 * rule: by default no character of it is anywhere a screen reader can look; with the setting on it is spelled out.
 * A release app tags no key with its character (Compose hands test tags out as extra data).
 *
 * Not covered, by design: the pad's fixed layout gives a key away by its place; see docs/build/README.md §3.5.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PadAccessibilityTest {

    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var f: ParentalUiFixture
    private val sounds = RecordingSounds()
    private val haptics = RecordingHaptics()

    /** The focus and click events sent, as (type, every string the event carries). */
    private val events = ArrayList<Pair<Int, List<String>>>()
    private val listening = HashSet<View>()

    @Before
    fun setUp() {
        f = ParentalUiFixture(folder.root, compose)
    }

    @After
    fun tearDown() {
        f.close()
    }

    private enum class Screen { None, FirstRun, ChangePin, NewCode }

    @Test
    fun theKeysSayNothingAboutWhichKeyTheyAreByDefault() {
        walkEveryPad(readAloud = false)
    }

    @Test
    fun theKeysSayTheirCharacterWhenTheParentTurnsItOn() {
        walkEveryPad(readAloud = true)
    }

    @Test
    fun aNewRecoveryCodeIsNotReadOutByDefault() {
        walkEveryCodeScreen(readAloud = false)
    }

    @Test
    fun aNewRecoveryCodeIsSpelledOutWhenTheParentTurnsItOn() {
        walkEveryCodeScreen(readAloud = true)
    }

    @Test
    fun aReleaseAppTagsNoKeyWithItsCharacter() {
        // This test's app is debuggable (the control: walkEveryPad finds the tags as extra data); this one is not.
        val app = compose.activity.applicationInfo
        val flags = app.flags
        assertTrue("the control", flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        app.flags = flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        try {
            f.status()
            compose.setContent {
                WithKitFeedback(sounds, haptics) { FirstRunPinSetup(f.controls, AppBrand.LAUNCHER, onComplete = {}, onCancel = {}) }
            }
            compose.waitForIdle()
            compose.press(PRIMARY)
            compose.waitForText(string(R.string.parental_set_title))
            val keys = compose.onAllNodesWithContentDescription(string(R.string.parental_key_pin)).fetchSemanticsNodes()
            assertEquals(DIGITS.length, keys.size)
            val keyTags = (DIGITS + RecoveryCodes.ALPHABET).map(ParentalTestTags::key).toSet()
            val tags = allNodes().mapNotNull { (_, node) -> node.config.getOrNull(SemanticsProperties.TestTag) }
            assertTrue("no key tag: $tags", tags.none { it in keyTags })
            val (root, _) = locate(PIN_DOTS)
            val provider = accessible(root)
            for (key in keys) {
                val info = provider.createAccessibilityNodeInfo(key.id)!!
                assertFalse("key ${key.id} offers a test tag", EXTRA_TEST_TAG in info.availableExtraData)
                compose.runOnUiThread { provider.addExtraDataToAccessibilityNodeInfo(key.id, info, EXTRA_TEST_TAG, null) }
                assertNull("key ${key.id} hands out a test tag", info.extras.getCharSequence(EXTRA_TEST_TAG))
            }
        } finally {
            app.flags = flags
        }
    }

    private fun walkEveryPad(readAloud: Boolean) {
        f.status()
        // Before the PIN exists the first-run screen may turn it on (a blind parent sets the PIN with it on).
        if (readAloud) assertEquals(SettingChange.Saved, runBlocking { f.controls.setReadPinKeysAloud(true) })
        var screen by mutableStateOf(Screen.FirstRun)
        compose.setContent {
            WithKitFeedback(sounds, haptics) {
                ParentGateHost(f.controls, AppBrand.LAUNCHER)
                when (screen) {
                    Screen.FirstRun -> FirstRunPinSetup(f.controls, AppBrand.LAUNCHER, onComplete = {}, onCancel = {})
                    Screen.ChangePin -> ChangePinFlow(f.controls, AppBrand.LAUNCHER, onDone = {})
                    Screen.NewCode -> NewRecoveryCodeFlow(f.controls, AppBrand.NOTEPAD, onDone = {})
                    Screen.None -> Unit
                }
            }
        }
        compose.waitForIdle()

        // The first run's PIN pad.
        compose.press(PRIMARY)
        compose.waitForText(string(R.string.parental_set_title))
        checkPad(DIGITS, R.string.parental_key_pin, PIN_DOTS, readAloud)
        screen = Screen.None
        compose.waitForIdle()
        f.setUpPin(PIN, CODE)
        assertEquals("stored with the PIN", readAloud, f.controls.settings.value.readPinKeysAloud)

        // The prompt's PIN pad, then its recovery pad ("Forgot PIN").
        val entry = f.open()
        compose.waitForTag(PIN_DOTS)
        checkPad(DIGITS, R.string.parental_key_pin, PIN_DOTS, readAloud)
        compose.press(FORGOT_PIN)
        compose.waitForTag(CODE_SLOTS)
        checkPad(RecoveryCodes.ALPHABET, R.string.parental_key_code, CODE_SLOTS, readAloud)
        compose.press(NAV_BACK)
        compose.waitForTag(PIN_DOTS)
        compose.press(NAV_BACK)
        compose.waitFor("the cancelled prompt's answer") { entry.isCompleted }

        // Change PIN and New recovery code, in a parent session.
        compose.runOnUiThread { f.startSession(compose.activity) }
        screen = Screen.ChangePin
        compose.waitForText(string(R.string.parental_title_change_pin))
        checkPad(DIGITS, R.string.parental_key_pin, PIN_DOTS, readAloud)
        screen = Screen.NewCode
        compose.waitForText(string(R.string.parental_title_new_code))
        checkPad(DIGITS, R.string.parental_key_pin, PIN_DOTS, readAloud)
    }

    /** Every key of [chars] on the pad that shows, as a screen reader meets it. */
    private fun checkPad(chars: String, neutralId: Int, countTag: String, readAloud: Boolean) {
        val neutral = string(neutralId)
        val heard = LinkedHashMap<Char, List<String>>()
        for (c in chars) {
            val tag = ParentalTestTags.key(c)

            // 1. The key's semantics (merged, as a screen reader gets them).
            val config = compose.onNodeWithTag(tag).fetchSemanticsNode().config
            val text = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            val description = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            assertNull("key $c: state", config.getOrNull(SemanticsProperties.StateDescription))
            assertNull("key $c: editable text", config.getOrNull(SemanticsProperties.EditableText))
            // Action labels are read out too ("Double-tap to …", custom actions): none may name the key.
            assertNull("key $c: click label", config.getOrNull(SemanticsActions.OnClick)?.label)
            assertNull("key $c: custom actions", config.getOrNull(SemanticsActions.CustomActions))
            if (readAloud) {
                assertEquals("key $c: text", c.toString(), text)
                assertNull("key $c: description", description)
            } else {
                assertNull("key $c: text", text)
                assertEquals("key $c: description", neutral, description)
            }

            // 2. The node infos its view hands to a screen reader: the key's, and its content's (TalkBack names a
            //    button by its content when the button has no name of its own).
            val (root, node) = locate(tag)
            val provider = accessible(root)
            val info = provider.createAccessibilityNodeInfo(node.id)!!
            // The control for aReleaseAppTagsNoKeyWithItsCharacter: a debuggable app's key offers its tag.
            assertTrue("key $c: extra data", EXTRA_TEST_TAG in info.availableExtraData)
            // Silent, the key has no content nodes, so it carries the button class itself (with content, Compose
            // leaves the class to the content, as on any button).
            if (!readAloud) assertEquals("key $c: a button", "android.widget.Button", info.className)
            assertTrue("key $c: TalkBack can press it", AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK in info.actionList)
            val own = info.said()
            val said = heard(provider, node)
            if (readAloud) {
                assertTrue("key $c: $said", c.toString() in said)
            } else {
                assertEquals("key $c", listOf(neutral), said)
            }

            // 3. What TalkBack gets when it focuses the key and the parent double-taps it.
            events.clear()
            compose.runOnUiThread {
                assertTrue(provider.performAction(node.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
                assertEquals("key $c: focused", own, provider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)!!.said())
                assertTrue(provider.performAction(node.id, AccessibilityNodeInfo.ACTION_CLICK, null))
                provider.performAction(node.id, AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS, null)
            }
            compose.waitForIdle()
            val types = events.map { it.first }
            assertTrue("key $c: a focus event", AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED in types)
            assertTrue("key $c: a click event", AccessibilityEvent.TYPE_VIEW_CLICKED in types)
            val inEvents = events.flatMap { it.second }.filter { it.isNotEmpty() }
            if (!readAloud) assertTrue("key $c: events say $inEvents", inEvents.all { it == neutral })
            heard[c] = said + inEvents

            // The count is announced (a polite live region) either way, then the key is taken back.
            assertEquals(countText(countTag, 1), compose.description(countTag))
            compose.press(KEY_DELETE)
            assertEquals(countText(countTag, 0), compose.description(countTag))
        }
        if (!readAloud) {
            assertEquals("every key sounds the same: $heard", 1, heard.values.toSet().size)
            if (chars == DIGITS) assertTrue(heard.values.flatten().none { s -> s.any(Char::isDigit) })
        }
        assertEquals(string(R.string.parental_key_delete), compose.description(KEY_DELETE))
        assertEquals(
            string(R.string.parental_key_ok),
            compose.onNodeWithTag(KEY_OK).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text },
        )
    }

    /**
     * The first run's code screen, then New recovery code's (in the session the first run starts), each checked by
     * [checkCode]. With [readAloud] the parent turns the setting on before the PIN exists (it is only in memory then).
     */
    private fun walkEveryCodeScreen(readAloud: Boolean) {
        f.status()
        if (readAloud) assertEquals(SettingChange.Saved, runBlocking { f.controls.setReadPinKeysAloud(true) })
        var screen by mutableStateOf(Screen.FirstRun)
        var completed = false
        compose.setContent {
            WithKitFeedback(sounds, haptics) {
                when (screen) {
                    Screen.FirstRun -> FirstRunPinSetup(f.controls, AppBrand.LAUNCHER, onComplete = { completed = true }, onCancel = {})
                    Screen.NewCode -> NewRecoveryCodeFlow(f.controls, AppBrand.NOTEPAD, onDone = {})
                    else -> Unit
                }
            }
        }
        compose.waitForIdle()

        compose.press(PRIMARY)
        compose.waitForText(string(R.string.parental_set_title))
        enter(NEW_PIN)
        compose.waitForText(string(R.string.parental_confirm_title))
        enter(NEW_PIN)
        compose.waitForTag(RECOVERY_CODE)
        checkCode(compose.runOnIdle { f.controls.flows.firstRun().code.code!!.concatToString() }, readAloud)
        compose.press(CODE_WRITTEN)
        compose.press(PRIMARY)
        compose.waitFor("the first run's end") { completed }
        assertEquals("stored with the PIN", readAloud, f.controls.settings.value.readPinKeysAloud)

        compose.runOnUiThread { f.startSession(compose.activity) }
        screen = Screen.NewCode
        compose.waitForText(string(R.string.parental_title_new_code))
        enter(NEW_PIN)
        compose.waitForTag(RECOVERY_CODE)
        checkCode(compose.runOnIdle { f.controls.flows.newCode().code.code!!.concatToString() }, readAloud)
    }

    /**
     * The code screen showing [code], as a screen reader meets it: the code's own semantics, then every node of every
     * window, in the semantics tree and in the node infos a screen reader gets. By default not one group of the code
     * (as drawn, or spelled) is anywhere; with [readAloud] the code is spelled out.
     */
    private fun checkCode(code: String, readAloud: Boolean) {
        assertEquals(RecoveryCodes.LENGTH, code.length)
        val groups = code.chunked(RecoveryCodes.GROUP)
        val spelled = groups.joinToString(", ") { it.toList().joinToString(" ") }
        val config = compose.onNodeWithTag(RECOVERY_CODE).fetchSemanticsNode().config
        val text = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        val description = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        if (readAloud) {
            assertEquals(RecoveryCodes.grouped(code.toCharArray()), text)
            assertEquals(spelled, description)
        } else {
            assertNull("the drawn code has no semantics", text)
            assertEquals(string(R.string.parental_code_shown), description)
        }

        val heard = ArrayList<String>()
        val providers = HashMap<ViewRootForTest, AccessibilityNodeProvider>()
        for ((root, node) in allNodes()) {
            heard += node.spokenText()
            providers.getOrPut(root) { accessible(root) }.createAccessibilityNodeInfo(node.id)?.let { heard += it.said() }
        }
        val pieces = groups + groups.map { it.toList().joinToString(" ") }
        val leaks = heard.filter { s -> pieces.any { it in s } }
        if (readAloud) {
            assertTrue("spelled out: $heard", heard.any { spelled in it })
        } else {
            assertEquals("the code where a screen reader can look", emptyList<String>(), leaks)
        }
    }

    private fun enter(pin: String) {
        compose.typeOnPad(pin)
        compose.press(KEY_OK)
    }

    /** Every node (unmerged, cleared ones too) of every window's Compose root, with its root. */
    private fun allNodes(): List<Pair<ViewRootForTest, SemanticsNode>> {
        val found = ArrayList<Pair<ViewRootForTest, SemanticsNode>>()
        fun walk(view: View) {
            if (view is ViewRootForTest) {
                val stack = ArrayDeque<SemanticsNode>()
                stack.addLast(view.semanticsOwner.unmergedRootSemanticsNode)
                while (stack.isNotEmpty()) {
                    val node = stack.removeLast()
                    found += view to node
                    node.children.forEach(stack::addLast)
                }
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        windowViews().forEach(::walk)
        return found
    }

    private fun countText(tag: String, count: Int): String = when {
        tag == CODE_SLOTS -> plural(R.plurals.parental_recovery_entered, count, count, RecoveryCodes.LENGTH)
        count == 0 -> string(R.string.parental_no_digits)
        else -> plural(R.plurals.parental_digits_entered, count, count)
    }

    /** What a screen reader can say for [node]: its node info's words, then those of every node below it. */
    private fun heard(provider: AccessibilityNodeProvider, node: SemanticsNode): List<String> {
        val words = ArrayList<String>()
        val queue = ArrayDeque<SemanticsNode>()
        queue.addLast(node)
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            provider.createAccessibilityNodeInfo(next.id)?.let { words += it.said() }
            next.children.forEach(queue::addLast) // the unmerged tree: cleared content too
        }
        return words
    }

    /**
     * Everything a screen reader could read out of a node info: its texts and states, and the label of every action,
     * standard ("Double-tap to …") or custom.
     */
    private fun AccessibilityNodeInfo.said(): List<String> = listOfNotNull(
        text,
        contentDescription,
        stateDescription,
        hintText,
        tooltipText,
        paneTitle,
        error,
        containerTitle,
        viewIdResourceName,
        extras.getCharSequence(ROLE_DESCRIPTION),
    ).map { it.toString() } + actionList.mapNotNull { it.label?.toString() }

    /** [root]'s accessibility, forced on as if TalkBack ran, with its focus and click events recorded. */
    private fun accessible(root: ViewRootForTest): AccessibilityNodeProvider {
        root.forceAccessibilityForTesting(true)
        val parent = root.view.parent as ViewGroup
        if (listening.add(parent)) {
            parent.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean {
                    if (event.eventType == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED ||
                        event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
                    ) {
                        val strings = event.text.map { it.toString() } + listOfNotNull(event.contentDescription, event.beforeText).map { it.toString() }
                        events += event.eventType to strings
                    }
                    return false // no accessibility manager to deliver to in a test
                }
            }
        }
        return root.view.accessibilityNodeProvider!!
    }

    /** The Compose root (in any window) holding the node tagged [tag], and that node. */
    private fun locate(tag: String): Pair<ViewRootForTest, SemanticsNode> {
        for (window in windowViews()) window.find(tag)?.let { return it }
        throw AssertionError("no node tagged $tag")
    }

    private fun View.find(tag: String): Pair<ViewRootForTest, SemanticsNode>? {
        if (this is ViewRootForTest) {
            val stack = ArrayDeque<SemanticsNode>()
            stack.addLast(semanticsOwner.unmergedRootSemanticsNode)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return this to node
                node.children.forEach(stack::addLast)
            }
        }
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).find(tag)?.let { return it }
        return null
    }

    private companion object {
        const val DIGITS = "0123456789"
        const val NEW_PIN = "482915"
        const val ROLE_DESCRIPTION = "AccessibilityNodeInfo.roleDescription"

        /** The extra data under which Compose hands out a node's test tag (`AndroidComposeViewAccessibilityDelegateCompat`). */
        const val EXTRA_TEST_TAG = "androidx.compose.ui.semantics.testTag"
    }
}
