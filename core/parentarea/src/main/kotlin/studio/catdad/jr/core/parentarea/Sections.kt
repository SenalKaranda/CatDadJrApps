package studio.catdad.jr.core.parentarea

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.designsystem.about.PrivacyStatement
import studio.catdad.jr.core.designsystem.about.StudioAboutScreen
import studio.catdad.jr.core.designsystem.settings.setFollowSystem
import studio.catdad.jr.core.designsystem.settings.setLeftHanded
import studio.catdad.jr.core.designsystem.settings.setParentTheme
import studio.catdad.jr.core.designsystem.settings.setUiSize
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.theme.KidTheme
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.features.CommonFeatureGroups
import studio.catdad.jr.core.features.FeaturesSection
import studio.catdad.jr.core.parental.LockoutStatus
import studio.catdad.jr.core.parental.SettingChange
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parentarea.firstrun.applyAgePreset
import studio.catdad.jr.core.speech.SpeechAvailability
import studio.catdad.jr.core.speech.R as SpeechR

/** The one-line description of an age band. */
@StringRes
internal fun presetText(preset: AgePreset): Int = when (preset) {
    AgePreset.LITTLE -> R.string.pa_preset_little_text
    AgePreset.GROWING -> R.string.pa_preset_growing_text
    AgePreset.BIG_KID -> R.string.pa_preset_big_kid_text
    AgePreset.CUSTOM -> R.string.pa_preset_custom_text
}

/** 1. Child profile: the age band. Picking one sets every feature and the button size (00 §5.3, §7.3). */
@Composable
internal fun ProfileSection(services: ParentAreaServices) {
    val snapshot by services.flags.state.collectAsState()
    val scope = rememberCoroutineScope()
    ParentSectionText(stringResource(R.string.pa_profile_intro))
    Column(Modifier.selectableGroup()) {
        for (preset in AgePreset.entries) {
            if (!preset.isNamed && snapshot.preset != preset) continue
            ParentChoiceRow(
                title = stringResource(preset.label),
                text = stringResource(presetText(preset)),
                selected = snapshot.preset == preset,
                onSelect = {
                    // Inside the click, so that it is queued before the apply of an exit that follows at once; and to
                    // its end, so that a band never comes without its button size.
                    if (preset.isNamed && snapshot.preset != preset) {
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            withContext(NonCancellable) { applyAgePreset(services, preset) }
                        }
                    }
                },
                modifier = Modifier.testTag(ParentAreaTags.preset(preset.name)),
            )
        }
    }
    if (snapshot.preset == AgePreset.CUSTOM) ParentSectionText(stringResource(R.string.pa_profile_replaces))
}

/**
 * 3. Look and sound: the theme and "follow the device's dark mode", the button size, the left-handed layout (all in
 * `look.pb`, applied at once), then the switches of the "Look and sound" feature group ("Choose colours", sounds,
 * vibration, calm motion: feature flags, applied when the parent leaves), and the speech hint.
 */
@Composable
internal fun LookSection(services: ParentAreaServices) {
    val look by services.look.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val availability by services.speech.availability.collectAsState()
    if (availability.needsParentHint) SpeechHint(availability)

    ParentSectionHeading(stringResource(R.string.pa_look_theme))
    ParentSectionText(stringResource(R.string.pa_look_theme_text))
    Column(Modifier.selectableGroup()) {
        for (theme in KidTheme.entries) {
            ParentChoiceRow(
                title = stringResource(theme.label),
                selected = look.parentTheme == theme,
                onSelect = { scope.launch(start = CoroutineStart.UNDISPATCHED) { services.look.setParentTheme(theme) } },
                modifier = Modifier.testTag(ParentAreaTags.theme(theme.name)),
            )
        }
    }
    ParentSwitchRow(
        title = stringResource(R.string.pa_look_follow_system),
        text = stringResource(R.string.pa_look_follow_system_text),
        checked = look.followSystem,
        onCheckedChange = { on -> scope.launch(start = CoroutineStart.UNDISPATCHED) { services.look.setFollowSystem(on) } },
        modifier = Modifier.testTag(ParentAreaTags.FOLLOW_SYSTEM),
    )

    ParentSectionHeading(stringResource(R.string.pa_look_size))
    Column(Modifier.selectableGroup()) {
        ParentChoiceRow(
            title = stringResource(R.string.pa_look_size_default),
            selected = look.uiSize == null,
            onSelect = { scope.launch(start = CoroutineStart.UNDISPATCHED) { services.look.setUiSize(null) } },
            modifier = Modifier.testTag(ParentAreaTags.UI_SIZE_DEFAULT),
        )
        for (size in UiSize.entries) {
            ParentChoiceRow(
                title = stringResource(size.label),
                selected = look.uiSize == size,
                onSelect = { scope.launch(start = CoroutineStart.UNDISPATCHED) { services.look.setUiSize(size) } },
                modifier = Modifier.testTag(ParentAreaTags.uiSize(size.name)),
            )
        }
    }
    ParentSwitchRow(
        title = stringResource(R.string.pa_look_left_handed),
        text = stringResource(R.string.pa_look_left_handed_text),
        checked = look.leftHanded,
        onCheckedChange = { on -> scope.launch(start = CoroutineStart.UNDISPATCHED) { services.look.setLeftHanded(on) } },
        modifier = Modifier.testTag(ParentAreaTags.LEFT_HANDED),
    )

    ParentSectionHeading(stringResource(R.string.pa_look_switches))
    FeaturesSection(flags = services.flags, groupFilter = { it.id == CommonFeatureGroups.LookAndSound.id })
}

/** Why nothing is spoken, and what the parent can do about it (docs/build/README.md §3.7). */
@Composable
private fun SpeechHint(availability: SpeechAvailability) {
    val text = when (availability) {
        SpeechAvailability.NoEngine -> stringResource(R.string.pa_speech_hint_no_engine)
        SpeechAvailability.NoOfflineVoice -> stringResource(R.string.pa_speech_hint_no_voice)
        SpeechAvailability.NonSystemDefault -> stringResource(SpeechR.string.speech_hint_non_system_default)
        else -> stringResource(R.string.pa_speech_hint_failed)
    }
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag(ParentAreaTags.SPEECH_HINT),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                stringResource(R.string.pa_speech_hint_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * 6. Security: Change PIN and a new recovery code (each asks for the current PIN itself; a code cannot be shown again,
 * only replaced), the lockout status, "Ask for PIN each time I share" (switching it **off** asks for the PIN, every
 * time; switching it on does not) and "Read PIN keys aloud". A photo import always asks for the PIN (owner decision),
 * so there is a line and no switch.
 */
@Composable
internal fun SecuritySection(services: ParentAreaServices, onChangePin: () -> Unit, onNewCode: () -> Unit) {
    val controls = services.controls
    val settings by controls.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var notSaved by remember { mutableStateOf(false) }
    val lockout by produceState<LockoutStatus?>(null, controls) { value = controls.lockoutStatus() }

    Button(
        onClick = onChangePin,
        modifier = Modifier.padding(horizontal = 16.dp).padding(top = 16.dp).fillMaxWidth().heightIn(min = 48.dp).testTag(ParentAreaTags.CHANGE_PIN),
    ) { Text(stringResource(R.string.pa_security_change_pin)) }
    OutlinedButton(
        onClick = onNewCode,
        modifier = Modifier.padding(horizontal = 16.dp).padding(top = 8.dp).fillMaxWidth().heightIn(min = 48.dp).testTag(ParentAreaTags.NEW_CODE),
    ) { Text(stringResource(R.string.pa_security_new_code)) }
    ParentSectionText(stringResource(R.string.pa_security_new_code_text))

    ParentSectionHeading(stringResource(R.string.pa_security_lockout_title))
    val status = lockout
    val lockoutText = when {
        status == null -> ""
        status.remainingMillis > 0 -> {
            val minutes = ((status.remainingMillis + 59_999) / 60_000).toInt()
            pluralStringResource(R.plurals.pa_security_lockout_wait, minutes, minutes)
        }
        status.failedAttempts > 0 -> pluralStringResource(R.plurals.pa_security_lockout_failed, status.failedAttempts, status.failedAttempts)
        else -> stringResource(R.string.pa_security_lockout_none)
    }
    ParentSectionText(lockoutText, Modifier.testTag(ParentAreaTags.LOCKOUT))

    ParentSwitchRow(
        title = stringResource(R.string.pa_security_ask_share),
        text = stringResource(R.string.pa_security_ask_share_text),
        checked = settings.askPinForShare,
        onCheckedChange = { ask ->
            scope.launch {
                // Switching the question off opens every later share without the PIN: that takes the PIN, this once
                // (00 §6.5: a per-action gate, also inside a parent session). Switching it on only tightens.
                if (ask || controls.parentGate.requirePin(GateReason.AppAction)) {
                    notSaved = controls.setAskPinForShare(ask) != SettingChange.Saved
                }
            }
        },
        modifier = Modifier.testTag(ParentAreaTags.ASK_SHARE),
    )
    ParentSwitchRow(
        title = stringResource(R.string.pa_security_read_aloud),
        text = stringResource(R.string.pa_security_read_aloud_text),
        checked = settings.readPinKeysAloud,
        onCheckedChange = { on -> scope.launch { notSaved = controls.setReadPinKeysAloud(on) != SettingChange.Saved } },
        modifier = Modifier.testTag(ParentAreaTags.READ_ALOUD),
    )
    if (notSaved) {
        Text(
            stringResource(R.string.pa_not_saved),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag(ParentAreaTags.SETTING_ERROR),
        )
    }
    ParentSectionText(stringResource(R.string.pa_security_import_note))
}

/**
 * 7. Help: how to keep the child in the app (app pinning, with a button that starts it), the privacy statement, what
 * the keyboard app can do outside this app (docs/build/README.md §3.4, "Beyond the text field"), and what "Clear
 * storage" does (the only way back without the PIN and the code, and a reset anyone with the device's settings has).
 */
@Composable
internal fun HelpSection() {
    val activity = LocalActivity.current
    var pinFailed by remember { mutableStateOf(false) }
    ParentSectionHeading(stringResource(R.string.pa_help_pinning_title))
    ParentSectionText(stringResource(R.string.pa_help_pinning_text))
    ParentSectionText(stringResource(R.string.pa_help_pinning_step_1))
    ParentSectionText(stringResource(R.string.pa_help_pinning_step_2))
    ParentSectionText(stringResource(R.string.pa_help_pinning_step_3))
    OutlinedButton(
        onClick = { pinFailed = !startPinning(activity) },
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp).testTag(ParentAreaTags.PIN_NOW),
    ) { Text(stringResource(R.string.pa_help_pin_now)) }
    if (pinFailed) {
        ParentSectionText(stringResource(R.string.pa_help_pin_failed), Modifier.testTag(ParentAreaTags.PIN_FAILED))
    }

    PrivacyStatement(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp))

    ParentSectionHeading(stringResource(R.string.pa_help_keyboard_title))
    ParentSectionText(stringResource(R.string.pa_help_keyboard_text))
    ParentSectionHeading(stringResource(R.string.pa_help_storage_title))
    ParentSectionText(stringResource(R.string.pa_help_storage_text))
}

/**
 * Asks the system to pin this app's task (`Activity.startLockTask()`; for an ordinary app the system asks the user to
 * confirm). The app stays on screen: this is no way out of it. False when there is no activity or the system refused.
 */
private fun startPinning(activity: Activity?): Boolean {
    if (activity == null) return false
    return try {
        activity.startLockTask()
        true
    } catch (e: IllegalArgumentException) {
        false
    } catch (e: IllegalStateException) {
        false
    } catch (e: SecurityException) {
        false
    }
}

/**
 * 8. About: the Cat Dad Studios About screen (00 §7.7), with "Licences" below. The contact is the one way out of the
 * app here: it asks for the PIN every time ([GateReason.ExternalExit]), and only the right PIN starts the mail app.
 */
@Composable
internal fun AboutSection(section: ParentSectionScope, about: AboutInfo, onLicences: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gate = section.controls.parentGate
    var noMail by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        StudioAboutScreen(
            appName = about.appName,
            version = about.version,
            tagline = about.tagline,
            studioName = about.studioName,
            contactEmail = about.contactEmail,
            onContactClick = {
                scope.launch {
                    if (gate.requirePin(GateReason.ExternalExit)) noMail = !openMail(context, about.contactEmail)
                }
            },
            modifier = Modifier.weight(1f),
            appIcon = about.appIcon?.invoke(),
        )
        if (noMail) ParentSectionText(stringResource(R.string.pa_about_no_mail), Modifier.testTag(ParentAreaTags.NO_MAIL))
        OutlinedButton(
            onClick = onLicences,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().heightIn(min = 48.dp).testTag(ParentAreaTags.LICENCES),
        ) { Text(stringResource(R.string.pa_about_licences)) }
    }
}

/**
 * Starts the device's mail app for [email]: `ACTION_SENDTO` with a `mailto:` address and nothing else (no subject, no
 * text, no attachment). Only ever called behind the PIN gate (`ParentAreaClassGuardTest` lists it as the module's one
 * way out). False when no app takes it or the system refuses the start.
 */
private fun openMail(context: Context, email: String): Boolean = try {
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email"))
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    // A mail app that may not be started from here (a restricted profile, say): the same quiet "no mail app".
    false
}
