package studio.catdad.jr.core.parentarea.firstrun

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.designsystem.settings.setUiSize
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.theme.CatDadJrParentTheme
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.ui.FirstRunPinSetup
import studio.catdad.jr.core.parental.ui.ParentArea
import studio.catdad.jr.core.parental.ui.SecureActivityWindow
import studio.catdad.jr.core.parentarea.ParentAreaConfig
import studio.catdad.jr.core.parentarea.ParentAreaServices
import studio.catdad.jr.core.parentarea.ParentAreaTags
import studio.catdad.jr.core.parentarea.ParentChoiceRow
import studio.catdad.jr.core.parentarea.ParentSectionScope
import studio.catdad.jr.core.parentarea.ParentSwitchRow
import studio.catdad.jr.core.parentarea.R
import studio.catdad.jr.core.parentarea.presetText

/**
 * Where the first run is on screen. It lives in the process ([ParentAreaServices.firstRun]): a rotation keeps it, and
 * nothing of it is ever written to saved state or to disk. After process death it starts fresh, and the app shell
 * decides from what **was** saved where to go on (00-shared-platform §6.2; docs/build/README.md §3.8):
 * - no PIN saved yet: the first run starts again at step 0 (nothing was saved before "Done" under the recovery code);
 * - a PIN saved, the setup not finished: "a grown-up needs to finish setting up", then the PIN, then the age band.
 */
class FirstRunProgress internal constructor() {
    /**
     * `FirstRunPinSetup` (steps 1–3) is on screen. It stays composed until it calls back: the moment the PIN is saved,
     * [studio.catdad.jr.core.parental.PinStatus] already reads `Set`, but the flow still has to start the parent
     * session and say so.
     */
    var pinFlow: Boolean by mutableStateOf(false)
        internal set

    /** Step 5, the app's own setup, is on screen (step 4 is done). */
    var appStep: Boolean by mutableStateOf(false)
        internal set

    /** The last step is saving: the setup stays on screen until the session has ended. */
    var finishing: Boolean by mutableStateOf(false)
        internal set
}

/**
 * The first run while **no PIN is set** (00 §6.2): step 0, a short welcome that offers "Read PIN keys aloud" before any
 * pad shows (a blind parent would otherwise meet silent keys; docs/build/README.md §3.5), then steps 1–3,
 * `:core:parental`'s `FirstRunPinSetup` (welcome, PIN, PIN again, recovery code). When that ends inside a new parent
 * session, the app shell shows [FirstRunSteps].
 *
 * Parent UI: the parent theme and FLAG_SECURE on the window, from the first screen on.
 */
@Composable
fun FirstRunScreen(services: ParentAreaServices, config: ParentAreaConfig, modifier: Modifier = Modifier) {
    val progress = services.firstRun
    if (progress.pinFlow) {
        FirstRunPinSetup(
            controls = services.controls,
            brand = config.brand,
            // Entered: a parent session runs, and the shell goes on with steps 4–5.
            onComplete = { progress.pinFlow = false },
            // "Not now", back, or nothing to set up: back to step 0 (or wherever the saved state now leads).
            onCancel = { progress.pinFlow = false },
            modifier = modifier,
        )
    } else {
        FirstRunIntro(services, config, modifier)
    }
}

@Composable
private fun FirstRunIntro(services: ParentAreaServices, config: ParentAreaConfig, modifier: Modifier) {
    SecureActivityWindow()
    val controls = services.controls
    val settings by controls.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var starting by remember { mutableStateOf(false) }
    CatDadJrParentTheme(config.brand) {
        SetupFrame(modifier.testTag(ParentAreaTags.FIRST_RUN_INTRO)) {
            Text(
                stringResource(R.string.pa_first_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
            )
            Text(stringResource(R.string.pa_first_text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp))
            ParentSwitchRow(
                title = stringResource(R.string.pa_security_read_aloud),
                text = stringResource(R.string.pa_security_read_aloud_text),
                checked = settings.readPinKeysAloud,
                // Before a PIN exists this needs no session; it applies to the setup pads at once.
                onCheckedChange = { on -> scope.launch { controls.setReadPinKeysAloud(on) } },
                modifier = Modifier.testTag(ParentAreaTags.FIRST_RUN_READ_ALOUD),
            )
            Button(
                onClick = {
                    starting = true
                    scope.launch {
                        try {
                            // First the marker: from here on, a saved PIN without a finished setup is "not finished".
                            services.setup.markStarted()
                            services.firstRun.appStep = false
                            services.firstRun.pinFlow = true
                        } finally {
                            starting = false
                        }
                    }
                },
                enabled = !starting,
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 56.dp).testTag(ParentAreaTags.FIRST_RUN_CONTINUE),
            ) { Text(stringResource(R.string.pa_first_continue)) }
        }
    }
}

/**
 * First-run steps 4 and 5 (00 §6.2), inside the parent session the PIN setup started (or the one a parent started with
 * the PIN to finish an interrupted setup): the child's age band, which applies the preset and its button size, then the
 * app's own step ([ParentAreaConfig.firstRunStep]), if it has one. Finishing marks the setup complete, applies the
 * flags to the kid UI and ends the session; only then does the app shell start the kid UI.
 *
 * Composed only while the session runs (`ParentArea`): when it ends first (the app left, the screen off, two minutes
 * without a touch), nothing of this stays on screen and the shell shows [FinishSetupScreen].
 */
@Composable
fun FirstRunSteps(services: ParentAreaServices, config: ParentAreaConfig, modifier: Modifier = Modifier) {
    val progress = services.firstRun
    val scope = rememberCoroutineScope()
    val finish: () -> Unit = { finishFirstRun(services, scope) }
    ParentArea(services.controls, onExit = {}) {
        CatDadJrParentTheme(config.brand) {
            val appStep = config.firstRunStep
            if (progress.appStep && appStep != null) {
                SetupFrame(modifier.testTag(ParentAreaTags.FIRST_RUN_APP_STEP)) {
                    val section = remember(services, config.brand) { ParentSectionScope(services, config.brand) }
                    section.appStep(finish)
                }
            } else {
                AgeStep(services, modifier, enabled = !progress.finishing, last = appStep == null) {
                    if (appStep != null) progress.appStep = true else finish()
                }
            }
        }
    }
}

/**
 * The last step of the first run: marks the setup complete, applies the flags (the kid UI starts with the chosen
 * values; the session's end would apply them a moment later) and ends the parent session. A second call while one runs
 * does nothing ([FirstRunProgress.finishing]).
 *
 * It starts **at once**, in the caller's thread, and runs to its end whatever becomes of [scope] (the composition's,
 * which goes when the session ends: the screen off right after the tap, say). Started through the dispatcher, a scope
 * cancelled before its turn would never run it, and [FirstRunProgress.finishing], which lives in the process, would
 * stay set: "Finish" dead until the app is killed.
 */
internal fun finishFirstRun(services: ParentAreaServices, scope: CoroutineScope) {
    val progress = services.firstRun
    if (progress.finishing) return
    progress.finishing = true
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            withContext(NonCancellable) {
                services.setup.markComplete()
                services.flags.applyPendingChanges()
            }
        } finally {
            services.controls.session.end(SessionEndReason.Done)
            progress.appStep = false
            progress.finishing = false
        }
    }
}

/** Step 4: the age band. "Continue" applies the preset and stores its button size. */
@Composable
private fun AgeStep(services: ParentAreaServices, modifier: Modifier, enabled: Boolean, last: Boolean, onDone: () -> Unit) {
    val snapshot by services.flags.state.collectAsState()
    val scope = rememberCoroutineScope()
    // A named band is preselected; with a Custom set (a restored backup) the parent may keep it.
    val custom = snapshot.preset == AgePreset.CUSTOM
    var choice by rememberSaveable { mutableStateOf(if (custom) KEEP else snapshot.preset.name) }
    var applying by remember { mutableStateOf(false) }
    SetupFrame(modifier.testTag(ParentAreaTags.FIRST_RUN_AGE)) {
        Text(
            stringResource(R.string.pa_first_age_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
        )
        Text(stringResource(R.string.pa_profile_intro), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp))
        Column(Modifier.selectableGroup()) {
            for (preset in AgePreset.entries.filter { it.isNamed }) {
                ParentChoiceRow(
                    title = stringResource(preset.label),
                    text = stringResource(presetText(preset)),
                    selected = choice == preset.name,
                    onSelect = { choice = preset.name },
                    modifier = Modifier.testTag(ParentAreaTags.preset(preset.name)),
                )
            }
            if (custom) {
                ParentChoiceRow(
                    title = stringResource(R.string.pa_preset_keep),
                    text = stringResource(R.string.pa_preset_keep_text),
                    selected = choice == KEEP,
                    onSelect = { choice = KEEP },
                    modifier = Modifier.testTag(ParentAreaTags.PRESET_KEEP),
                )
            }
        }
        Button(
            onClick = {
                applying = true
                scope.launch {
                    try {
                        val preset = AgePreset.entries.firstOrNull { it.isNamed && it.name == choice }
                        if (preset != null) applyAgePreset(services, preset)
                    } finally {
                        applying = false
                    }
                    onDone()
                }
            },
            enabled = enabled && !applying,
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 56.dp).testTag(ParentAreaTags.FIRST_RUN_AGE_CONTINUE),
        ) { Text(stringResource(if (last) R.string.pa_first_finish else R.string.pa_first_continue)) }
    }
}

private const val KEEP = "keep"

/**
 * Applies [preset] to every feature and stores its button size (docs/build/README.md §3.4: a Custom set carries no age,
 * so the size is kept explicitly from the moment a band is chosen).
 */
internal suspend fun applyAgePreset(services: ParentAreaServices, preset: AgePreset) {
    services.flags.applyPreset(preset)
    services.look.setUiSize(UiSize.defaultFor(preset))
}

/**
 * "A grown-up needs to finish setting up": a PIN is set, the first run was not finished (the app was closed between the
 * recovery code and the age band, or the setup's session ended), and no parent session runs. The kid UI stays away
 * (fail closed); the button asks for the PIN ([onEnterPin]: the shell calls `controls.openParentArea()`), and the
 * session it starts shows [FirstRunSteps]. Nothing here is secret, so the window is not FLAG_SECURE; the PIN prompt's is.
 */
@Composable
fun FinishSetupScreen(config: ParentAreaConfig, onEnterPin: () -> Unit, modifier: Modifier = Modifier) {
    CatDadJrParentTheme(config.brand) {
        SetupFrame(modifier.testTag(ParentAreaTags.FIRST_RUN_RESUME)) {
            Text(
                stringResource(R.string.pa_first_resume_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
            )
            Text(stringResource(R.string.pa_first_resume_text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp))
            Button(
                onClick = onEnterPin,
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(min = 56.dp).testTag(ParentAreaTags.FIRST_RUN_RESUME_BUTTON),
            ) { Text(stringResource(R.string.pa_first_resume_button)) }
        }
    }
}

/** A full-window setup step: scrolls, keeps clear of the system bars and cutouts, at most 600 dp wide. */
@Composable
private fun SetupFrame(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) { content() }
        }
    }
}
