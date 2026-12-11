package studio.catdad.jr.core.testing

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGate
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.LocalFeatures
import studio.catdad.jr.core.features.featureTag
import studio.catdad.jr.core.features.rememberFeatureEnabled
import studio.catdad.jr.core.features.runIfEnabled
import studio.catdad.jr.core.testing.TestRegistry.Paint
import studio.catdad.jr.core.testing.TestRegistry.Stickers
import studio.catdad.jr.core.testing.TestRegistry.registry

/**
 * The flag-matrix helpers catch what they must: ungated UI (also hidden, in dialogs and popups), untagged UI
 * (positive control), UI that ignores the cascade, ungated gestures and entry points, uncovered keys.
 */
@RunWith(RobolectricTestRunner::class)
class FlagMatrixTest {

    @get:Rule
    val compose = createComposeRule()

    private fun failure(block: () -> Unit): String =
        assertThrows(AssertionError::class.java) { block() }.message.orEmpty()

    private fun assertContains(message: String, vararg expected: String) {
        for (text in expected) assertTrue("expected \"$text\" in:\n$message", text in message)
    }

    @Composable
    private fun Tagged(key: FeatureKey) {
        Text(key.id, Modifier.featureTag(key))
    }

    @Test
    fun `a gated, tagged feature passes the off case and the positive control`() {
        compose.assertFeatureGated(registry, Stickers) {
            Column {
                Text("always here")
                FeatureGate(Stickers) { Tagged(Stickers) }
            }
        }
    }

    @Test
    fun `an ungated feature fails the off case`() {
        val message = failure { compose.assertFeatureGated(registry, Stickers) { Tagged(Stickers) } }
        assertContains(message, "test.stickers / screen / off", "\"test.stickers\" is OFF", "1 node(s) tagged \"feature:test.stickers\"")
    }

    @Test
    fun `an untagged feature fails the positive control`() {
        val message = failure {
            compose.assertFeatureGated(registry, Stickers) { FeatureGate(Stickers) { Text("stickers") } }
        }
        assertContains(message, "test.stickers / screen / on", "positive control failed", "Modifier.featureTag")
    }

    @Test
    fun `hiding is not removing - transparent UI fails`() {
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                val on = rememberFeatureEnabled(Paint)
                Text("paint", Modifier.alpha(if (on) 1f else 0f).featureTag(Paint))
            }
        }
        assertContains(message, "\"test.paint\" is OFF")
    }

    @Test
    fun `a leak inside a dialog is found`() {
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                FeatureGate(Paint) { Tagged(Paint) }
                Dialog(onDismissRequest = {}) { Box(Modifier.size(10.dp).featureTag(Paint)) } // not gated
            }
        }
        assertContains(message, "\"test.paint\" is OFF", "dialogs and popups")
    }

    @Test
    fun `a leak inside a popup is found`() {
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                FeatureGate(Paint) { Tagged(Paint) }
                Popup { Box(Modifier.size(10.dp).featureTag(Paint)) } // not gated
            }
        }
        assertContains(message, "\"test.paint\" is OFF")
    }

    @Test
    fun `gated UI inside a dialog passes`() {
        compose.assertFeatureGated(registry, Paint) {
            FeatureGate(Paint) {
                Dialog(onDismissRequest = {}) { Tagged(Paint) }
            }
        }
    }

    @Test
    fun `a feature that needs a feature that is off must be gone too`() {
        // Stickers UI wrongly gated by Paint: with sounds off, stickers is off by the cascade, but its UI stays.
        val message = failure {
            compose.assertFeatureGated(registry, CommonFeatures.Sounds) {
                FeatureGate(CommonFeatures.Sounds) { Tagged(CommonFeatures.Sounds) }
                FeatureGate(Paint) { Tagged(Stickers) }
            }
        }
        assertContains(message, "\"test.stickers\" needs \"common.sounds\", so it is off too")
    }

    @Test
    fun `a gated gesture passes, with its positive control`() {
        var stickers = 0
        compose.assertGestureGated(
            registry = registry,
            key = Stickers,
            content = { Canvas { stickers++ } },
            perform = { onNodeWithTag("canvas").performTouchInput { doubleClick() } },
            probe = { stickers },
        )
    }

    @Test
    fun `an ungated gesture fails`() {
        var stickers = 0
        val message = failure {
            compose.assertGestureGated(
                registry = registry,
                key = Stickers,
                content = {
                    Box(
                        Modifier
                            .size(100.dp)
                            .testTag("canvas")
                            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { stickers++ }) },
                    )
                },
                perform = { onNodeWithTag("canvas").performTouchInput { doubleClick() } },
                probe = { stickers },
            )
        }
        assertContains(message, "test.stickers / gesture / off", "changed the probe from <0> to <1>")
    }

    @Test
    fun `a gesture probe that observes nothing fails the positive control`() {
        val message = failure {
            compose.assertGestureGated(
                registry = registry,
                key = Stickers,
                content = { Canvas {} },
                perform = { onNodeWithTag("canvas").performTouchInput { doubleClick() } },
                probe = { 0 },
            )
        }
        assertContains(message, "test.stickers / gesture / on", "positive control failed")
    }

    @Test
    fun `the runner covers every key and passes a correct app`() {
        var stickers = 0
        var shortcuts = 0
        compose.flagMatrix(registry) { key ->
            when (key) {
                CommonFeatures.Sounds -> screen { FeatureGate(CommonFeatures.Sounds) { Tagged(CommonFeatures.Sounds) } }
                Stickers -> {
                    screen { FeatureGate(Stickers) { Tagged(Stickers) } }
                    gesture(content = { Canvas { stickers++ } }, perform = { onNodeWithTag("canvas").performTouchInput { doubleClick() } }, probe = { stickers })
                }
                Paint -> entryPoint("key shortcut", perform = { flags -> flags.runIfEnabled(Paint) { shortcuts++ } }, probe = { shortcuts })
            }
        }
        assertEquals("one effect in each positive control", 1, stickers)
        assertEquals(1, shortcuts)
    }

    @Test
    fun `the runner fails on a key without a case`() {
        val message = failure {
            compose.flagMatrix(registry) { key ->
                when (key) {
                    Stickers -> screen { FeatureGate(Stickers) { Tagged(Stickers) } }
                }
            }
        }
        assertContains(message, "no case for \"common.sounds\", \"test.paint\"")
    }

    @Test
    fun `noUi is checked against what the other cases show`() {
        val message = failure {
            compose.flagMatrix(registry) { key ->
                when (key) {
                    CommonFeatures.Sounds -> screen {
                        FeatureGate(CommonFeatures.Sounds) { Tagged(CommonFeatures.Sounds) }
                        FeatureGate(Paint) { Tagged(Paint) }
                    }
                    Stickers -> screen { FeatureGate(Stickers) { Tagged(Stickers) } }
                    Paint -> noUi("pretends to have no UI")
                }
            }
        }
        assertContains(message, "\"test.paint\" is declared noUi(\"pretends to have no UI\")", "common.sounds / screen / on")
    }

    @Test
    fun `UI tagged with an unregistered feature fails`() {
        val ghost = CommonFeatures.Labels // not in this registry: always off
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                FeatureGate(Paint) { Tagged(Paint) }
                Tagged(ghost)
            }
        }
        assertContains(message, "\"feature:common.labels\" is on screen, but no such feature is registered")
    }

    @Test
    fun `an ungated entry point fails`() {
        var opened = 0
        val message = failure {
            compose.flagMatrix(registry) { key ->
                when (key) {
                    CommonFeatures.Sounds -> noUi("test")
                    Stickers -> noUi("test")
                    Paint -> entryPoint("deep link", perform = { opened++ }, probe = { opened })
                }
            }
        }
        assertContains(message, "test.paint / deep link / off", "changed the probe")
    }

    /** 100 rows of 40 dp in a 200 dp viewport (about 5 rows): row [at] is [item], far below the first screen. */
    @Composable
    private fun LongList(at: Int = 80, item: @Composable () -> Unit = {}) {
        LazyColumn(Modifier.height(200.dp)) {
            items(100) { i -> if (i == at) item() else Text("row $i", Modifier.height(40.dp)) }
        }
    }

    @Test
    fun `a leak far down a lazy list is found, because screen cases scroll every list through`() {
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                Column {
                    FeatureGate(Paint) { Tagged(Paint) }
                    LongList { Tagged(Paint) } // not gated, and not composed until row 80 is scrolled to
                }
            }
        }
        assertContains(message, "test.paint / screen / off", "\"test.paint\" is OFF")
    }

    @Test
    fun `without scrolling the same leak is not seen - the documented limit`() {
        compose.assertFeatureGated(registry, Paint, scrollThrough = false) {
            Column {
                FeatureGate(Paint) { Tagged(Paint) }
                LongList { Tagged(Paint) }
            }
        }
    }

    @Test
    fun `a positive control that is only reached by scrolling passes`() {
        compose.assertFeatureGated(registry, Paint) { LongList { FeatureGate(Paint) { Tagged(Paint) } } }
    }

    @Test
    fun `an untagged feature far down a list fails the positive control, at every scroll position`() {
        val message = failure {
            compose.assertFeatureGated(registry, Stickers) { LongList { FeatureGate(Stickers) { Text("stickers") } } }
        }
        assertContains(message, "test.stickers / screen / on", "positive control failed", "at any scroll position")
    }

    @Test
    fun `a leak in a horizontal list nested in a vertical one is found`() {
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                Column {
                    FeatureGate(Paint) { Tagged(Paint) }
                    LongList(at = 30) {
                        LazyRow(Modifier.fillMaxWidth().height(40.dp)) {
                            items(50) { j -> if (j == 40) Tagged(Paint) else Text("cell $j", Modifier.width(80.dp)) }
                        }
                    }
                }
            }
        }
        assertContains(message, "\"test.paint\" is OFF")
    }

    @Test
    fun `a leak under clearAndSetSemantics is found, because the matrix reads the unmerged tree`() {
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                FeatureGate(Paint) { Tagged(Paint) }
                Box(Modifier.clearAndSetSemantics { contentDescription = "art" }) { Tagged(Paint) } // not gated
            }
        }
        assertContains(message, "\"test.paint\" is OFF", "text=\"test.paint\"")
    }

    @Test
    fun `a tag before clearAndSetSemantics on the same node is seen`() {
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                FeatureGate(Paint) { Tagged(Paint) }
                Box(Modifier.featureTag(Paint).clearAndSetSemantics { contentDescription = "paint" }) { Text("paint") }
            }
        }
        assertContains(message, "\"test.paint\" is OFF", "description=\"paint\"")
    }

    @Test
    fun `a tag after clearAndSetSemantics on the same node is cleared - the documented limit`() {
        compose.assertFeatureGated(registry, Paint) {
            FeatureGate(Paint) { Tagged(Paint) }
            // A leak the matrix cannot see: the tag is cleared with the node's own semantics.
            Box(Modifier.clearAndSetSemantics { contentDescription = "paint" }.featureTag(Paint)) { Text("paint") }
        }
    }

    @Test
    fun `a feature tagged only after clearAndSetSemantics fails the positive control`() {
        val message = failure {
            compose.assertFeatureGated(registry, Paint) {
                FeatureGate(Paint) {
                    Box(Modifier.clearAndSetSemantics { contentDescription = "paint" }.featureTag(Paint)) { Text("paint") }
                }
            }
        }
        assertContains(message, "positive control failed", "put featureTag first")
    }

    @Test
    fun `scrollThrough visits every item of a long list once and stops at its end`() {
        compose.setContent { LongList(at = -1) }
        val seen = HashSet<String>()
        var steps = 0
        compose.scrollThrough {
            steps++
            seen += compose.onAllNodes(hasText("row ", substring = true))
                .fetchSemanticsNodes()
                .flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }
        }
        assertEquals((0 until 100).map { "row $it" }.toSet(), seen)
        // 4000 dp of rows, a 200 dp viewport, steps of 90 %: about 22 steps plus the first screen.
        assertTrue("$steps steps", steps in 20..30)
    }

    @Test
    fun `an endless list stops scrollThrough with a clear error`() {
        compose.setContent {
            LazyColumn(Modifier.height(200.dp)) { items(Int.MAX_VALUE) { i -> Text("row $i", Modifier.height(40.dp)) } }
        }
        val message = failure { compose.scrollThrough(maxStepsPerContainer = 10) {} }
        assertContains(message, "still scrolling after 10 steps", "scrollThrough = false")
    }

    class CountingViewModel : ViewModel() {
        val id = ++created

        companion object {
            var created = 0
        }
    }

    @Test
    fun `every run gets a fresh ViewModelStore and the case's flags`() {
        val seen = ArrayList<Pair<Int, Boolean>>()
        CountingViewModel.created = 0
        compose.assertFeatureGated(registry, Paint) { flags ->
            val vm = viewModel { CountingViewModel() }
            seen += vm.id to flags.isEnabled(Paint)
            check(flags.isEnabled(Paint) == LocalFeatures.current[Paint])
            FeatureGate(Paint) { Tagged(Paint) }
        }
        assertEquals(listOf(1 to false, 2 to true), seen.distinct())
    }

    /** A double-tap target that adds a sticker only while Stickers is on. */
    @Composable
    private fun Canvas(onSticker: () -> Unit) {
        val enabled = rememberFeatureEnabled(Stickers)
        Box(
            Modifier
                .size(100.dp)
                .testTag("canvas")
                .pointerInput(enabled) { if (enabled) detectTapGestures(onDoubleTap = { onSticker() }) },
        )
    }
}
