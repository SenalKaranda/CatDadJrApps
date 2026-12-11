package studio.catdad.jr.core.features

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * The "Features" section of the parent area (00-shared-platform §6.7 item 2), bound to [flags]: the "settings were
 * reset" notice when there is one, the current preset, then every registered feature grouped by [FeatureGroup] (in
 * the registry's group order), each with its title, one-line description, an optional illustration, a switch and
 * its dependency notes.
 *
 * It edits [FeatureFlags.state]: each switch persists at once ([FeatureFlags.set], preset becomes Custom). The
 * edit is queued inside the click itself, so an [FeatureFlags.applyPendingChanges] that follows (the parent
 * leaving) includes it. The kid-facing UI changes only then: the parent-area scaffold (WP-C08) must call
 * [FeatureFlags.applyPendingChanges] on every way out of the parent area (back, PIN-session timeout, `onStop`);
 * this section cannot do it, because it is not composed when the parent leaves.
 *
 * Plain Material 3, not themed here (`:core:designsystem` does that), and not scrollable: the parent-area
 * scaffold hosts it in its own scrolling container. [groupFilter] lets the scaffold show some groups elsewhere
 * (00 §6.7 puts the theme, sound, haptics and motion toggles in "Look & sound": [CommonFeatureGroups.LookAndSound]).
 */
@Composable
fun FeaturesSection(
    flags: FeatureFlags,
    modifier: Modifier = Modifier,
    groupFilter: (FeatureGroup) -> Boolean = { true },
    illustration: (@Composable (FeatureKey) -> Unit)? = null,
) {
    val snapshot by flags.state.collectAsState()
    val scope = rememberCoroutineScope()
    FeaturesSection(
        registry = flags.registry,
        snapshot = snapshot,
        // UNDISPATCHED: the call starts, and is queued in the store, inside the click (FeatureFlags, "Call order").
        // The store runs it in its own scope, so leaving the screen cannot cancel a started edit.
        onCheckedChange = { key, enabled ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) { flags.set(key, enabled) }
        },
        modifier = modifier,
        onDismissResetNotice = { scope.launch(start = CoroutineStart.UNDISPATCHED) { flags.dismissResetNotice() } },
        groupFilter = groupFilter,
        illustration = illustration,
    )
}

/**
 * The stateless form of [FeaturesSection]: shows [snapshot], reports each switch change to [onCheckedChange] and
 * the dismissal of the reset notice ([FeatureSnapshot.resetNotice]) to [onDismissResetNotice]. Shows nothing while
 * [snapshot] is not loaded.
 */
@Composable
fun FeaturesSection(
    registry: FeatureRegistry,
    snapshot: FeatureSnapshot,
    onCheckedChange: (key: FeatureKey, enabled: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onDismissResetNotice: () -> Unit = {},
    groupFilter: (FeatureGroup) -> Boolean = { true },
    illustration: (@Composable (FeatureKey) -> Unit)? = null,
) {
    if (!snapshot.isLoaded) return
    Column(modifier.fillMaxWidth()) {
        if (snapshot.resetNotice) ResetNotice(onDismissResetNotice)
        Text(
            text = stringResource(R.string.features_preset_current, stringResource(snapshot.preset.label)),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(FeaturesSectionTags.PRESET),
        )
        for (group in registry.groups) {
            if (!groupFilter(group)) continue
            Text(
                text = stringResource(group.title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                    .semantics { heading() }
                    .testTag(FeaturesSectionTags.group(group)),
            )
            for (key in registry.keysIn(group)) {
                FeatureRow(registry, snapshot, key, onCheckedChange, illustration)
            }
        }
    }
}

/** Test tags of [FeaturesSection]. Deliberately not `feature:<id>`: the panel lists every feature, on or off. */
object FeaturesSectionTags {
    const val PRESET: String = "featuresSection:preset"

    /** The "settings were reset" notice, and its dismiss button. */
    const val RESET_NOTICE: String = "featuresSection:resetNotice"
    const val RESET_NOTICE_DISMISS: String = "featuresSection:resetNotice:dismiss"

    fun group(group: FeatureGroup): String = "featuresSection:group:${group.id}"

    fun row(key: FeatureKey): String = "featuresSection:row:${key.id}"
}

/**
 * Tells the parent that the stored settings could not be used and were reset to the LITTLE values, until the
 * parent dismisses it.
 */
@Composable
private fun ResetNotice(onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(FeaturesSectionTags.RESET_NOTICE),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
            Text(
                text = stringResource(R.string.features_reset_notice, stringResource(AgePreset.LITTLE.label)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(end = 8.dp),
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .testTag(FeaturesSectionTags.RESET_NOTICE_DISMISS),
            ) {
                Text(stringResource(R.string.features_reset_notice_dismiss))
            }
        }
    }
}

/** One switch row: a single merged accessibility node with the Switch role, its state and all of its text. */
@Composable
private fun FeatureRow(
    registry: FeatureRegistry,
    snapshot: FeatureSnapshot,
    key: FeatureKey,
    onCheckedChange: (key: FeatureKey, enabled: Boolean) -> Unit,
    illustration: (@Composable (FeatureKey) -> Unit)?,
) {
    val checked = snapshot[key]
    val notes = dependencyNotes(registry, snapshot, key)
    val state = stringResource(if (checked) R.string.features_state_on else R.string.features_state_off)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(FeaturesSectionTags.row(key))
            .semantics(mergeDescendants = true) { stateDescription = state }
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onCheckedChange(key, it) })
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        illustration?.invoke(key)
        Column(Modifier.weight(1f)) {
            Text(stringResource(key.title), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(key.description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (note in notes) {
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Display only: the whole row is the toggle (one touch target, one accessibility node).
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * The inline dependency notes of [key] (00 §5.2 rule 5):
 * - "Needs X." for its direct requirements;
 * - while it is off and some requirement is off: "Turning this on also turns on X." ([FeatureFlags.set] does);
 * - while it is on and features that need it are on: "Turning this off also turns off Y."
 */
@Composable
private fun dependencyNotes(registry: FeatureRegistry, snapshot: FeatureSnapshot, key: FeatureKey): List<String> {
    val notes = ArrayList<String>(3)
    val requirements = registry.requirementsOf(key)
    if (requirements.isNotEmpty()) notes += stringResource(R.string.features_note_needs, titles(requirements))
    if (!snapshot[key]) {
        val turnedOn = registry.allRequirementsOf(key).filterNot { snapshot[it] }
        if (turnedOn.isNotEmpty()) notes += stringResource(R.string.features_note_turns_on, titles(turnedOn))
    } else {
        val turnedOff = registry.allDependentsOf(key).filter { snapshot[it] }
        if (turnedOff.isNotEmpty()) notes += stringResource(R.string.features_note_turns_off, titles(turnedOff))
    }
    return notes
}

@Composable
private fun titles(keys: List<FeatureKey>): String {
    val separator = stringResource(R.string.features_list_separator)
    return keys.map { stringResource(it.title) }.joinToString(separator)
}
