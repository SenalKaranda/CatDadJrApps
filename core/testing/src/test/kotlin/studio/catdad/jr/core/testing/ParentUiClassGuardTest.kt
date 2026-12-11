package studio.catdad.jr.core.testing

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.PopupWindow
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.window.Dialog as ComposeDialog
import androidx.compose.ui.window.Popup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [ParentUiClassGuard] on probes compiled with these tests: each kind of window, text field and logger a module with
 * parent UI must not name is found in the compiled class, a platform window also by what it is (a subclass nobody
 * listed), and clean parent UI passes.
 */
@RunWith(RobolectricTestRunner::class)
class ParentUiClassGuardTest {

    private val all: List<ClassFile> by lazy { CompiledClasses.of(ParentUiClassGuardTest::class.java) }

    /** The compiled classes of one probe: the class itself and what the compiler made from it (lambdas, singletons). */
    private fun probe(name: String): List<ClassFile> {
        val path = "studio/catdad/jr/core/testing/$name"
        return all.filter { it.name == path || it.name.startsWith("$path$") || it.name.startsWith("${path}Kt") }
            .also { assertTrue("the probe $name was compiled", it.isNotEmpty()) }
    }

    private fun violations(name: String): List<String> = ParentUiClassGuard.violations(probe(name), javaClass.classLoader!!)

    private fun assertCaught(name: String, vararg references: String) {
        val found = violations(name)
        for (reference in references) assertTrue("$name: $reference in $found", found.any { reference in it })
    }

    @Test
    fun cleanParentUiPasses() {
        assertEquals(emptyList<String>(), violations("CleanProbe"))
    }

    @Test
    fun composeWindowsAreCaught() {
        assertCaught("ComposeWindowProbe", "androidx/compose/ui/window/AndroidDialog_androidKt", "androidx/compose/ui/window/AndroidPopup_androidKt")
    }

    @Test
    fun materialWindowsAreCaught() {
        assertCaught("MaterialWindowProbe", "AlertDialog", "ModalBottomSheet", "Menu")
    }

    @Test
    fun platformWindowsAreCaughtByNameAndByType() {
        assertCaught("PlatformWindowProbe", "android/app/Dialog", "android/widget/PopupWindow", "android/widget/Toast")
        // A subclass nobody listed: found because it is a Dialog.
        assertCaught("SubclassWindowProbe", "studio/catdad/jr/core/testing/ProbeDialog")
        assertTrue(ParentUiClassGuard.isPlatformWindow("studio/catdad/jr/core/testing/ProbeDialog", javaClass.classLoader!!))
    }

    @Test
    fun aViewAddedToTheWindowManagerIsCaught() {
        assertCaught("WindowManagerProbe", "android/view/WindowManager.addView")
    }

    @Test
    fun aViewAddedToAViewGroupIsNot() {
        assertEquals(emptyList<String>(), violations("ViewGroupProbe"))
    }

    @Test
    fun textFieldsAreCaught() {
        assertCaught("TextFieldProbe", "androidx/compose/material3/TextFieldKt", "androidx/compose/foundation/text/BasicTextFieldKt")
    }

    @Test
    fun loggersAreCaught() {
        // println is inlined by the compiler: what is left of it is System.out.
        assertCaught("LoggingProbe", "android/util/Log", "java/lang/System.out", "java/lang/Throwable.printStackTrace")
    }

    // ---- review fix pass 3 ----

    @Test
    fun materialComponentsThatBringAWindowOrATextFieldAreCaught() {
        assertCaught("RailProbe", "androidx/compose/material3/WideNavigationRailKt")
        assertCaught("SearchProbe", "androidx/compose/material3/SearchBarDefaults")
        assertCaught("TooltipComponentsProbe", "androidx/compose/material3/LabelKt", "androidx/compose/material3/SnackbarKt")
        assertCaught("PickerInputProbe", "androidx/compose/material3/DatePickerKt", "androidx/compose/material3/TimePickerKt")
    }

    @Test
    fun aHelperOutsideTheCheckedPackageIsFollowed() {
        val parent = probe("WindowFollowProbe")
        // What the rule did before: the parent class names nothing but the app's own helper, and passed.
        assertEquals(emptyList<String>(), ParentUiClassGuard.violations(parent, javaClass.classLoader!!))
        val found = ParentUiClassGuard.violations(parent, javaClass.classLoader!!, module = parent + probe("OutsideWindowHelper"))
        assertTrue("$found", found.any { "OutsideWindowHelper.Deeper" in it && "androidx/compose/material3/AndroidMenu_androidKt" in it && "reached from" in it })
        assertTrue("what the parent code does not reach is not its business: $found", found.none { "printStackTrace" in it })
    }

    @Test
    fun kidUiOpensNoWindowButTheKits() {
        val raw = ParentUiClassGuard.kitViolations(probe("KidMenuProbe"), javaClass.classLoader!!)
        assertTrue("$raw", raw.any { "KidMenuProbe" in it && "androidx/compose/material3/AndroidMenu_androidKt" in it })
        for (name in listOf("ComposeWindowProbe", "MaterialWindowProbe", "PlatformWindowProbe", "SubclassWindowProbe", "WindowManagerProbe", "TextFieldProbe", "RailProbe")) {
            assertTrue(name, ParentUiClassGuard.kitViolations(probe(name), javaClass.classLoader!!).isNotEmpty())
        }
        // The kit's own dialog and text field are what kid UI is made of; parent UI may use neither.
        assertEquals(emptyList<String>(), ParentUiClassGuard.kitViolations(probe("KidKitProbe"), javaClass.classLoader!!))
        assertCaught("KidKitProbe", "components/KidDialogKt", "components/KidTextFieldKt", "android/util/Log")
        assertEquals(emptyList<String>(), ParentUiClassGuard.kitViolations(probe("CleanProbe"), javaClass.classLoader!!))
    }

    @Test
    fun assertOnlyKitWindowsFailsOnAProbeAndNamesIt() {
        val error = assertThrows(AssertionError::class.java) {
            ParentUiClassGuard.assertOnlyKitWindows(ParentUiClassGuardTest::class.java)
        }
        assertTrue(error.message.orEmpty(), "KidMenuProbe" in error.message.orEmpty() && "only through the kit" in error.message.orEmpty())
    }

    @Test
    fun assertNoRawWindowsFailsOnAProbeAndNamesIt() {
        val error = assertThrows(AssertionError::class.java) {
            ParentUiClassGuard.assertNoRawWindows(ParentUiClassGuardTest::class.java)
        }
        assertTrue(error.message.orEmpty(), "ComposeWindowProbe" in error.message.orEmpty())
    }

    @Test
    fun aPackageWithNoClassesIsAnError() {
        assertThrows(IllegalStateException::class.java) {
            ParentUiClassGuard.assertNoRawWindows(ParentUiClassGuardTest::class.java, "studio/catdad/jr/nothing/here")
        }
    }
}

object CleanProbe {
    @Composable
    fun Screen() {
        Column { Text("parent UI") }
    }
}

object ComposeWindowProbe {
    @Composable
    fun Screen() {
        ComposeDialog(onDismissRequest = {}) { Text("a dialog") }
        Popup { Text("a popup") }
    }
}

object MaterialWindowProbe {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun Screen() {
        AlertDialog(onDismissRequest = {}, confirmButton = {})
        ModalBottomSheet(onDismissRequest = {}) { Text("a sheet") }
        DropdownMenu(expanded = true, onDismissRequest = {}) { Text("a menu") }
    }
}

object PlatformWindowProbe {
    fun show(activity: Activity) {
        Dialog(activity).show()
        PopupWindow(activity).dismiss()
        Toast.makeText(activity, "a toast", Toast.LENGTH_SHORT).show()
    }
}

class ProbeDialog(context: Context) : Dialog(context)

object SubclassWindowProbe {
    fun show(context: Context) {
        ProbeDialog(context).show()
    }
}

object WindowManagerProbe {
    fun add(manager: WindowManager, view: View) {
        manager.addView(view, WindowManager.LayoutParams())
    }
}

object ViewGroupProbe {
    fun add(parent: android.widget.FrameLayout, view: View) {
        parent.addView(view)
    }
}

object TextFieldProbe {
    // The value-based BasicTextField: the oldest spelling is the one most likely to be pasted in.
    @Suppress("DEPRECATION")
    @Composable
    fun Screen() {
        TextField(value = "", onValueChange = {})
        BasicTextField(value = "", onValueChange = {})
    }
}

object LoggingProbe {
    fun log(error: Throwable) {
        Log.d("tag", "message")
        println("message")
        error.printStackTrace()
    }
}
