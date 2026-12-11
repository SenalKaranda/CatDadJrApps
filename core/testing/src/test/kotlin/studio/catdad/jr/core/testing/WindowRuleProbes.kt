@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package studio.catdad.jr.core.testing

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Label
import androidx.compose.material3.ModalWideNavigationRail
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import studio.catdad.jr.core.designsystem.components.KidDialog
import studio.catdad.jr.core.designsystem.components.KidTextField

// Probes of ParentUiClassGuardTest (WP-C08 fix pass 3): Material 3 components that bring a window or a text field
// with them without being called a dialog or a menu, a helper outside the checked package, and kid UI.

internal object RailProbe {
    @Composable
    fun Screen() {
        ModalWideNavigationRail { Text("a dialog of its own") }
    }
}

internal object SearchProbe {
    @Composable
    fun Screen() {
        Text("${SearchBarDefaults.InputFieldHeight}")
    }
}

internal object TooltipComponentsProbe {
    @Composable
    fun Screen() {
        Label(label = { Text("a tooltip popup") }) { Text("anchor") }
        Snackbar { Text("its dismiss button has a tooltip") }
    }
}

internal object PickerInputProbe {
    @Composable
    fun Screen() {
        DatePicker(state = rememberDatePickerState())
        TimeInput(state = rememberTimePickerState())
    }
}

/** Parent UI that names no window: the helper outside its package opens the menu for it. */
internal object WindowFollowProbe {
    @Composable
    fun Section() {
        OutsideWindowHelper.Menu()
    }
}

internal object OutsideWindowHelper {
    @Composable
    fun Menu() = Deeper()

    @Composable
    private fun Deeper() {
        DropdownMenu(expanded = true, onDismissRequest = {}) { Text("raw") }
    }

    /** Not reached from [WindowFollowProbe]. */
    fun unrelated(error: Throwable) = error.printStackTrace()
}

/** Kid UI with a window the kit did not make. */
internal object KidMenuProbe {
    @Composable
    fun Screen() {
        DropdownMenu(expanded = true, onDismissRequest = {}) { Text("raw") }
    }
}

/** Kid UI as it should be: the kit's dialog and text field, and a log line, which the kit rule does not judge. */
internal object KidKitProbe {
    fun screen(): String {
        android.util.Log.w("kid", "a constant")
        return KidDialog("Save?") + KidTextField("name")
    }
}
