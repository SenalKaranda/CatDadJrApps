package studio.catdad.jr.core.testing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The touch-target helper (00-shared-platform §7.3) catches what it must. */
@RunWith(RobolectricTestRunner::class)
class TouchTargetsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun failure(block: () -> Unit): String = assertThrows(AssertionError::class.java) { block() }.message.orEmpty()

    @Test
    fun `targets of at least the minimum pass, and the count is returned`() {
        compose.setContent {
            Column {
                Box(Modifier.size(56.dp).clickable { })
                Box(Modifier.size(80.dp).toggleable(value = true, onValueChange = { }))
                Text("not a target")
            }
        }
        assertEquals(2, compose.assertTouchTargetsAtLeast(56.dp))
    }

    @Test
    fun `a target below the minimum fails and is named`() {
        compose.setContent {
            Column {
                Box(Modifier.size(64.dp).clickable { })
                // Compose pads a small clickable out to 48 dp for touches: still below the kid minimum.
                Box(Modifier.testTag("tiny").size(40.dp).clickable { })
            }
        }
        val message = failure { compose.assertTouchTargetsAtLeast(56.dp, where = "toolbar") }
        assertTrue(message, "toolbar: 1 of 2 touch target(s) are smaller than 56.0.dp" in message)
        assertTrue(message, "tag \"tiny\"" in message)
        // The same screen meets the parent minimum: the touch bounds of the small one are 48 dp.
        assertEquals(2, compose.assertTouchTargetsAtLeast(48.dp))
    }

    @Test
    fun `a disabled target is checked too`() {
        compose.setContent { Box(Modifier.size(30.dp, 80.dp).clickable(enabled = false) { }) }
        failure { compose.assertTouchTargetsAtLeast(56.dp) }
    }

    @Test
    fun `an exempt target is skipped`() {
        compose.setContent {
            Column {
                Box(Modifier.size(64.dp).clickable { })
                Box(Modifier.testTag("parent").size(48.dp).clickable { })
            }
        }
        failure { compose.assertTouchTargetsAtLeast(56.dp) }
        assertEquals(1, compose.assertTouchTargetsAtLeast(56.dp, exempt = hasTestTag("parent")))
    }

    @Test
    fun `targets in a dialog are checked`() {
        compose.setContent {
            Box(Modifier.size(64.dp).clickable { })
            Dialog(onDismissRequest = { }) { Box(Modifier.testTag("in dialog").size(40.dp).clickable { }) }
        }
        val message = failure { compose.assertTouchTargetsAtLeast(56.dp) }
        assertTrue(message, "in dialog" in message)
    }

    @Test
    fun `a screen without any target fails, so an empty screen cannot pass`() {
        compose.setContent { Text("nothing to press", Modifier.semantics { }) }
        val message = failure { compose.assertTouchTargetsAtLeast(56.dp) }
        assertTrue(message, "no touch target found" in message)
    }
}
