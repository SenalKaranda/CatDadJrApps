package studio.catdad.jr.core.parentarea

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.parental.ParentalControls
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.ui.SecureDialog

/**
 * What a section of the parent area can use: the process's [services] and the app's [brand]. The app's own slots
 * ([ParentAreaConfig.creations], [ParentAreaConfig.appSection], [ParentAreaConfig.firstRunStep]) get one as receiver.
 */
@Stable
class ParentSectionScope internal constructor(val services: ParentAreaServices, val brand: AppBrand) {

    /** For per-action gates: `controls.parentGate.requirePin(GateReason.X)` before anything leaves the app. */
    val controls: ParentalControls get() = services.controls

    /**
     * A "delete everything" button (00-shared-platform §6.5: a bulk delete asks for the PIN every time, also inside the
     * parent session). Tapping it asks "are you sure" in a FLAG_SECURE dialog, then for the PIN
     * ([GateReason.DeleteAll]); only after the right PIN does [onDelete] run, to its end even when the parent area
     * closes meanwhile. Nothing else in a slot should delete in bulk.
     */
    @Composable
    fun DeleteAllButton(
        label: String,
        confirmTitle: String,
        confirmText: String,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        onDelete: suspend () -> Unit,
    ) {
        var asking by rememberSaveable { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val gate = controls.parentGate
        OutlinedButton(
            onClick = { asking = true },
            enabled = enabled,
            modifier = modifier.heightIn(min = 48.dp).testTag(ParentAreaTags.DELETE_ALL),
        ) { Text(label) }
        if (asking) {
            SecureDialog(onDismissRequest = { asking = false }) {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.widthIn(max = 480.dp).testTag(ParentAreaTags.DELETE_DIALOG),
                ) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(confirmTitle, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                        Text(confirmText, style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.pa_delete_all_pin_note), style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = { asking = false },
                                modifier = Modifier.heightIn(min = 48.dp).testTag(ParentAreaTags.DELETE_CANCEL),
                            ) { Text(stringResource(R.string.pa_cancel)) }
                            Button(
                                onClick = {
                                    asking = false
                                    scope.launch {
                                        // The PIN, every time. Only then the delete, which is not cut short half-way.
                                        if (gate.requirePin(GateReason.DeleteAll)) withContext(NonCancellable) { onDelete() }
                                    }
                                },
                                modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp).testTag(ParentAreaTags.DELETE_CONFIRM),
                            ) { Text(stringResource(R.string.pa_delete_all_confirm)) }
                        }
                    }
                }
            }
        }
    }
}

/** A heading inside a section. */
@Composable
fun ParentSectionHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 16.dp).padding(top = 20.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** A paragraph inside a section. */
@Composable
fun ParentSectionText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = modifier.padding(horizontal = 16.dp, vertical = 6.dp))
}

/** A switch row: one accessibility node with the Switch role, its title and its text. At least 56 dp high. */
@Composable
fun ParentSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (text != null) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** A radio row: one accessibility node with the RadioButton role. At least 56 dp high. */
@Composable
fun ParentChoiceRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (text != null) {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Test tags of the parent area's scaffold and of the first run. */
object ParentAreaTags {
    /** The scaffold's root, inside `ParentArea` (`ParentalTestTags.PARENT_AREA` is around it). */
    const val SCAFFOLD: String = "parentarea:scaffold"
    const val TITLE: String = "parentarea:title"

    /** "Done": ends the parent session. */
    const val DONE: String = "parentarea:done"

    /** Back / up in the top bar. */
    const val UP: String = "parentarea:up"

    /** The list of sections. */
    const val SECTION_LIST: String = "parentarea:sections"

    /** The row of a section in the list, and the section's content. */
    fun section(id: String): String = "parentarea:section:$id"

    fun content(id: String): String = "parentarea:content:$id"

    /** An age band in the Child profile section and in first-run step 4 ([studio.catdad.jr.core.features.AgePreset] name). */
    fun preset(name: String): String = "parentarea:preset:$name"

    const val PRESET_KEEP: String = "parentarea:preset:keep"

    fun theme(name: String): String = "parentarea:theme:$name"

    fun uiSize(name: String): String = "parentarea:size:$name"

    const val UI_SIZE_DEFAULT: String = "parentarea:size:default"
    const val FOLLOW_SYSTEM: String = "parentarea:follow_system"
    const val LEFT_HANDED: String = "parentarea:left_handed"
    const val SPEECH_HINT: String = "parentarea:speech_hint"

    const val DELETE_ALL: String = "parentarea:delete_all"
    const val DELETE_DIALOG: String = "parentarea:delete_all:dialog"
    const val DELETE_CONFIRM: String = "parentarea:delete_all:confirm"
    const val DELETE_CANCEL: String = "parentarea:delete_all:cancel"

    const val CHANGE_PIN: String = "parentarea:change_pin"
    const val NEW_CODE: String = "parentarea:new_code"
    const val LOCKOUT: String = "parentarea:lockout"
    const val ASK_SHARE: String = "parentarea:ask_share"
    const val READ_ALOUD: String = "parentarea:read_aloud"
    const val SETTING_ERROR: String = "parentarea:setting_error"

    const val PIN_NOW: String = "parentarea:pin_now"
    const val PIN_FAILED: String = "parentarea:pin_failed"
    const val LICENCES: String = "parentarea:licences"
    const val NO_MAIL: String = "parentarea:no_mail"

    /** First run, step 0: the screen before the PIN, with "Read PIN keys aloud". */
    const val FIRST_RUN_INTRO: String = "firstrun:intro"
    const val FIRST_RUN_READ_ALOUD: String = "firstrun:read_aloud"
    const val FIRST_RUN_CONTINUE: String = "firstrun:continue"

    /** First run, step 4 (the age band) and step 5 (the app's own). */
    const val FIRST_RUN_AGE: String = "firstrun:age"
    const val FIRST_RUN_AGE_CONTINUE: String = "firstrun:age:continue"
    const val FIRST_RUN_APP_STEP: String = "firstrun:app_step"

    /** "A grown-up needs to finish setting up": a PIN is set, the first run is not finished, no session runs. */
    const val FIRST_RUN_RESUME: String = "firstrun:resume"
    const val FIRST_RUN_RESUME_BUTTON: String = "firstrun:resume:button"

    /** Every tag that marks parent UI of this module: FLAG_SECURE is on every window while one of them shows. */
    val PARENT_UI: Set<String> = setOf(SCAFFOLD, FIRST_RUN_INTRO, FIRST_RUN_AGE, FIRST_RUN_APP_STEP, DELETE_DIALOG)
}
