package studio.catdad.jr.core.parental.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import studio.catdad.jr.core.designsystem.components.KidIcons
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.sound.LocalKidSoundPlayer
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.designsystem.theme.CatDadJrParentTheme
import studio.catdad.jr.core.parental.ParentalControls
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.R
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.gate.PinGate
import studio.catdad.jr.core.parental.session.ParentSession
import studio.catdad.jr.core.parental.session.SessionEndReason

/*
 * The parent PIN UI (00-shared-platform §6.1–§6.6), in CatDadJrParentTheme, every window and the activity's window
 * FLAG_SECURE while it shows. The apps (WP-C08) compose:
 * - ParentGateHost once, at the root of the UI: it shows the PIN prompt for every ParentGate / ShareGate / ImportGate
 *   call ("Forgot PIN" inside);
 * - FirstRunPinSetup when ParentalControls.openParentArea() answers NeedsSetup (00 §6.2 steps 1–3; steps 4–5 follow in
 *   onComplete, inside a running parent session);
 * - ParentArea around the parent area, ChangePinFlow and NewRecoveryCodeFlow in its Security section.
 */

/**
 * Shows the PIN prompt whenever a gate asks (`ParentGate.requirePin`, `ShareGate.approve`, `ImportGate.approve`). Compose
 * it **once**, at the root of the app's UI, inside the kid theme (its sounds and haptics carry over). Without it on
 * screen every gate says no. The prompt is a full-window [SecureDialog]; it closes with "no" when the parent cancels or
 * the app goes to the background, and with "yes" only after the correct PIN, for that one request.
 */
@Composable
fun ParentGateHost(controls: ParentalControls, brand: AppBrand) {
    val gate = controls.gate
    DisposableEffect(gate) {
        gate.attachHost()
        onDispose { gate.detachHost() }
    }
    AttachToSession(controls.session)
    OnActivityStop { gate.cancelPending() }
    val request by gate.pending.collectAsState()
    request?.let { pending -> key(pending) { PinPromptDialog(controls, brand, pending) } }
}

@Composable
private fun PinPromptDialog(controls: ParentalControls, brand: AppBrand, request: PinGate.Request) {
    val model = rememberFlowModel(controls.flows, request) { prompt(request) }
    val gate = controls.gate
    val session = controls.session
    val onActivity = remember(session) { session::onUserActivity }
    SecureDialog(
        onDismissRequest = { if (!model.back()) gate.deny(request) },
        fullScreen = true,
    ) {
        FlowTheme(controls, brand) {
            // Typing a PIN in the parent area keeps its session alive (a no-op without a session).
            Box(Modifier.reportUserActivity(onActivity)) {
                PinPrompt(model, onCancel = { gate.deny(request) })
            }
        }
    }
}

/**
 * Tells [session] that this activity shows UI that can start a session (the PIN prompt, the first-run setup): a
 * session starts only while one of them is at least STARTED (WP-C02 review L3).
 */
@Composable
private fun AttachToSession(session: ParentSession) {
    val activity = rememberActivity()
    DisposableEffect(session, activity) {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle
        lifecycle?.let(session::attachActivity)
        onDispose { lifecycle?.let(session::detachActivity) }
    }
}

@Composable
private fun PinPrompt(model: PromptModel, onCancel: () -> Unit) {
    val back = stringResource(R.string.parental_back)
    when (model.mode) {
        PromptModel.Mode.Pin -> SecretEntryScreen(
            title = stringResource(titleFor(model.request.reason)),
            entry = model.pin,
            onBack = onCancel,
            backLabel = stringResource(R.string.parental_cancel),
            hint = if (model.request.reason == GateReason.OpenParentArea) stringResource(R.string.parental_enter_pin) else null,
            footer = {
                TextButton(
                    onClick = model::forgotPin,
                    enabled = !model.pin.checking,
                    modifier = Modifier.testTag(ParentalTestTags.FORGOT_PIN),
                ) {
                    Text(stringResource(R.string.parental_forgot_pin))
                }
            },
        )
        PromptModel.Mode.Code -> SecretEntryScreen(
            title = stringResource(R.string.parental_recovery_title),
            entry = model.code,
            onBack = { model.back() },
            backLabel = back,
            hint = stringResource(R.string.parental_recovery_hint),
            footer = {
                Text(
                    stringResource(R.string.parental_recovery_lost),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            },
        )
        PromptModel.Mode.NewPin -> NewPinScreen(
            title = stringResource(R.string.parental_new_title),
            entry = model.newPin,
            onConfirm = model::confirmNewPin,
            onBack = { model.back() },
            backLabel = back,
        )
        PromptModel.Mode.ShowCode -> RecoveryCodeScreen(
            text = stringResource(R.string.parental_code_new_text),
            display = model.newCode,
            saving = model.saving,
            message = model.saveMessage,
            onDone = model::commitReset,
            onBack = { model.back() },
            backLabel = back,
        )
    }
}

/** The prompt's title for [reason]. */
internal fun titleFor(reason: GateReason): Int = when (reason) {
    GateReason.OpenParentArea -> R.string.parental_title_open
    GateReason.ExternalExit -> R.string.parental_title_exit
    GateReason.Share -> R.string.parental_title_share
    GateReason.ImportPhoto -> R.string.parental_title_import
    GateReason.DeleteAll -> R.string.parental_title_delete_all
    GateReason.ChangePin -> R.string.parental_title_change_pin
    GateReason.NewRecoveryCode -> R.string.parental_title_new_code
    GateReason.AppAction -> R.string.parental_title_app_action
}

/**
 * The first-run setup, 00-shared-platform §6.2 steps 1–3: welcome, set a PIN (an easy one gets a warning), the same PIN
 * again, then the recovery code with "I wrote it down". Show it when `openParentArea()` answers `NeedsSetup`.
 *
 * Nothing is saved until "Done" under the recovery code: then a new Keystore key, the PIN and the code are saved
 * together, a parent session starts, and [onComplete] runs once (WP-C08 continues with steps 4–5 in the parent area).
 * [onCancel] runs for "Not now", back on the welcome step, and when a PIN is already set (nothing to set up); also when
 * the app is no longer in the foreground as the setup ends (the PIN is saved, but no session starts: the parent signs
 * in with it next time). A rotation keeps the step and what was typed; leaving the app goes back to the welcome step
 * with nothing saved.
 *
 * The pads follow `ParentalControls.setReadPinKeysAloud`, which WP-C08's first-run screen offers before this one.
 */
@Composable
fun FirstRunPinSetup(
    controls: ParentalControls,
    brand: AppBrand,
    onComplete: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SecureActivityWindow()
    AttachToSession(controls.session)
    val model = rememberFlowModel(controls.flows, Unit) { firstRun() }
    val status by controls.status.collectAsState()
    val complete by rememberUpdatedState(onComplete)
    val cancel by rememberUpdatedState(onCancel)
    val done = model.step == FirstRunModel.Step.Done
    LaunchedEffect(done) {
        if (done && model.deliver()) {
            if (controls.session.start()) complete() else cancel()
        }
    }
    // A PIN that is set (and not by this flow) leaves nothing to set up.
    val notNeeded = status == PinStatus.Set && !done && !model.saving
    LaunchedEffect(notNeeded) {
        if (notNeeded && model.deliver()) cancel()
    }
    BackHandler(enabled = !done) { if (!model.back()) cancel() }
    val back = stringResource(R.string.parental_back)
    FlowTheme(controls, brand) { FirstRunSteps(model, status, done, notNeeded, cancel, back, modifier) }
}

@Composable
private fun FirstRunSteps(
    model: FirstRunModel,
    status: PinStatus,
    done: Boolean,
    notNeeded: Boolean,
    cancel: () -> Unit,
    back: String,
    modifier: Modifier,
) {
    Box(modifier) {
        when {
            done || notNeeded -> FlowFrame(onBack = null, backLabel = back) {}
            status == PinStatus.Loading -> LoadingScreen(onBack = cancel, backLabel = stringResource(R.string.parental_cancel))
            else -> when (model.step) {
                FirstRunModel.Step.Welcome -> WelcomeScreen(onStart = model::start, onNotNow = cancel)
                FirstRunModel.Step.Pin -> NewPinScreen(
                    title = stringResource(R.string.parental_set_title),
                    entry = model.newPin,
                    onConfirm = model::confirmPin,
                    onBack = { if (!model.back()) cancel() },
                    backLabel = back,
                )
                FirstRunModel.Step.Code -> RecoveryCodeScreen(
                    text = stringResource(R.string.parental_code_text),
                    display = model.code,
                    saving = model.saving,
                    message = model.message,
                    onDone = model::commit,
                    onBack = { model.back() },
                    backLabel = back,
                )
                FirstRunModel.Step.Done -> Unit
            }
        }
    }
}

@Composable
private fun WelcomeScreen(onStart: () -> Unit, onNotNow: () -> Unit) {
    FlowFrame(onBack = null, backLabel = "") {
        FlowColumn {
            Icon(KidIcons.GrownUps, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
            FlowTitle(stringResource(R.string.parental_welcome_title))
            Text(stringResource(R.string.parental_welcome_text), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Text(stringResource(R.string.parental_welcome_recovery), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Text(stringResource(R.string.parental_welcome_previous), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Button(onClick = onStart, modifier = Modifier.testTag(ParentalTestTags.PRIMARY)) {
                Text(stringResource(R.string.parental_welcome_start))
            }
            TextButton(onClick = onNotNow, modifier = Modifier.testTag(ParentalTestTags.SECONDARY)) {
                Text(stringResource(R.string.parental_not_now))
            }
        }
    }
}

/**
 * "Change PIN" for the parent area's Security section (00 §6.5, §6.7 item 6): the current PIN (asked again even inside
 * the session), a new PIN, the same again. The recovery code stays. [onDone] gets true once the new PIN is saved,
 * false when the parent backed out (nothing changed). Only inside a parent session: without one, or when it ends,
 * nothing shows and [onDone] gets false.
 */
@Composable
fun ChangePinFlow(
    controls: ParentalControls,
    brand: AppBrand,
    onDone: (changed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val done by rememberUpdatedState(onDone)
    InParentSession(controls, onNone = { done(false) }) { ChangePinSteps(controls, brand, done, modifier) }
}

/** [content] only while a parent session runs; otherwise nothing, and [onNone] runs (WP-C02 review L1). */
@Composable
private fun InParentSession(controls: ParentalControls, onNone: () -> Unit, content: @Composable () -> Unit) {
    val active by controls.session.isActive.collectAsState()
    val none by rememberUpdatedState(onNone)
    LaunchedEffect(active) { if (!active) none() }
    if (active) content()
}

/** The parent theme of [brand], with the pads following the parent's "Read PIN keys aloud" setting. */
@Composable
private fun FlowTheme(controls: ParentalControls, brand: AppBrand, content: @Composable () -> Unit) {
    val settings by controls.settings.collectAsState()
    CatDadJrParentTheme(brand) {
        CompositionLocalProvider(LocalReadPinKeysAloud provides settings.readPinKeysAloud, content = content)
    }
}

@Composable
private fun ChangePinSteps(controls: ParentalControls, brand: AppBrand, done: (Boolean) -> Unit, modifier: Modifier) {
    SecureActivityWindow()
    val model = rememberFlowModel(controls.flows, Unit) { changePin() }
    val finished = model.step == ChangePinModel.Step.Done
    BackHandler { if (finished) done(true) else if (!model.back()) done(false) }
    val back = stringResource(R.string.parental_back)
    FlowTheme(controls, brand) {
        Box(modifier) {
            when (model.step) {
                ChangePinModel.Step.Current -> SecretEntryScreen(
                    title = stringResource(R.string.parental_title_change_pin),
                    entry = model.current,
                    onBack = { done(false) },
                    backLabel = stringResource(R.string.parental_cancel),
                )
                ChangePinModel.Step.NewPin -> NewPinScreen(
                    title = stringResource(R.string.parental_new_title),
                    entry = model.newPin,
                    onConfirm = model::confirmPin,
                    onBack = { if (!model.back()) done(false) },
                    backLabel = back,
                    saving = model.saving,
                    message = model.message,
                )
                ChangePinModel.Step.Done -> ResultScreen(stringResource(R.string.parental_pin_changed)) { done(true) }
            }
        }
    }
}

/**
 * "New recovery code" for the parent area's Security section (00 §6.7 item 6; the old code can't be shown again: only
 * its hash is kept). The current PIN, then a new code to write down; the old code stops working at "Done". [onDone]
 * gets true once the new code is saved, false when the parent backed out (the old code still works). Only inside a
 * parent session: without one, or when it ends, nothing shows and [onDone] gets false.
 */
@Composable
fun NewRecoveryCodeFlow(
    controls: ParentalControls,
    brand: AppBrand,
    onDone: (replaced: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val done by rememberUpdatedState(onDone)
    InParentSession(controls, onNone = { done(false) }) { NewRecoveryCodeSteps(controls, brand, done, modifier) }
}

@Composable
private fun NewRecoveryCodeSteps(controls: ParentalControls, brand: AppBrand, done: (Boolean) -> Unit, modifier: Modifier) {
    SecureActivityWindow()
    val model = rememberFlowModel(controls.flows, Unit) { newCode() }
    val finished = model.step == NewCodeModel.Step.Done
    BackHandler { if (finished) done(true) else if (!model.back()) done(false) }
    FlowTheme(controls, brand) {
        Box(modifier) {
            when (model.step) {
                NewCodeModel.Step.Current -> SecretEntryScreen(
                    title = stringResource(R.string.parental_title_new_code),
                    entry = model.current,
                    onBack = { done(false) },
                    backLabel = stringResource(R.string.parental_cancel),
                )
                NewCodeModel.Step.ShowCode -> RecoveryCodeScreen(
                    text = stringResource(R.string.parental_code_new_text),
                    display = model.code,
                    saving = model.saving,
                    message = model.message,
                    onDone = model::commit,
                    onBack = { model.back() },
                    backLabel = stringResource(R.string.parental_back),
                )
                NewCodeModel.Step.Done -> ResultScreen(stringResource(R.string.parental_code_replaced)) { done(true) }
            }
        }
    }
}

/**
 * The parent area's frame (00 §6.5): [content] is composed only while a parent session runs; when it ends (Done, the
 * app or the activity going to the background, the screen turning off, two minutes without a touch) [onExit] runs and
 * nothing of the parent area stays on screen. While it shows, the activity's window has FLAG_SECURE, every touch and
 * key counts as activity, and windows opened inside with [SecureDialog], [SecureBottomSheet] or [SecurePopup] count too.
 * WP-C08 builds the scaffold inside and calls `controls.session.end(SessionEndReason.Done)` for Done, back and up.
 */
@Composable
fun ParentArea(controls: ParentalControls, onExit: () -> Unit, content: @Composable () -> Unit) {
    val session = controls.session
    val active by session.isActive.collectAsState()
    val exit by rememberUpdatedState(onExit)
    LaunchedEffect(active) { if (!active) exit() }
    if (active) {
        SecureActivityWindow()
        OnActivityStop { session.end(SessionEndReason.Background) }
        val onActivity = remember(session) { session::onUserActivity }
        CompositionLocalProvider(LocalParentUserActivity provides onActivity) {
            Box(Modifier.testTag(ParentalTestTags.PARENT_AREA).reportUserActivity(onActivity)) { content() }
        }
    }
}

/**
 * The flow model for this screen, kept across a configuration change and dropped (secrets zeroed) when the screen
 * leaves for real; reset to its first step when the activity stops. Wires the kit's feedback for answers.
 */
@Composable
internal fun <M : FlowModel> rememberFlowModel(flows: FlowStates, key: Any, get: FlowStates.() -> M): M {
    val activity = rememberActivity()
    val model = remember(flows, key) { flows.get() }
    DisposableEffect(model) {
        onDispose { if (!activity.isRecreating()) flows.discard(model) }
    }
    val sounds = LocalKidSoundPlayer.current
    val haptics = LocalHapticFeedback.current
    DisposableEffect(model, sounds, haptics) {
        model.feedback = { kind ->
            when (kind) {
                FlowFeedback.Wrong -> {
                    sounds.play(KidSound.ERROR_BOOP)
                    haptics.performHapticFeedback(HapticFeedbackType.Reject)
                }
                FlowFeedback.Correct -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            }
        }
        onDispose { model.feedback = null }
    }
    OnActivityStop { model.reset() }
    return model
}
