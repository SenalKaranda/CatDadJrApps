package studio.catdad.jr.core.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import studio.catdad.jr.core.designsystem.theme.CatDadJrTheme
import studio.catdad.jr.core.features.ProvideFeatures
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.ui.ParentGateHost
import studio.catdad.jr.core.parentarea.ParentAreaConfig
import studio.catdad.jr.core.parentarea.ParentAreaScreen
import studio.catdad.jr.core.parentarea.firstrun.FinishSetupScreen
import studio.catdad.jr.core.parentarea.firstrun.FirstRunScreen
import studio.catdad.jr.core.parentarea.firstrun.FirstRunSteps
import studio.catdad.jr.core.parentarea.firstrun.SetupState
import studio.catdad.jr.core.speech.ProvideSpeech

/** What the shell shows ([shellRoute]). */
enum class ShellRoute {
    /** Something is not read yet (the PIN file, the setup marker, the look settings): a blank screen, nothing decided. */
    Loading,

    /** No PIN is set: the first run, steps 0–3 (00-shared-platform §6.2). */
    FirstRun,

    /** A PIN is set, the first run was not finished and no session runs: "a grown-up needs to finish setting up". */
    FinishSetup,

    /** First-run steps 4–5, inside a parent session. */
    SetupSteps,

    /** The parent area, inside a parent session. */
    ParentArea,

    /** The app's kid UI. */
    Kid,
}

/**
 * Decides what is on screen, from what is saved and what runs: nothing here is remembered by the UI, so a rotation, a
 * new activity and a new process all arrive at the same answer.
 *
 * **The kid UI ([ShellRoute.Kid]) only when all of this holds:** the PIN file, the setup marker and the look settings
 * are read; a PIN **is set** (docs/build/README.md §3.5, REQUIRED: while none is set, on a first launch, after a
 * restore or a device transfer, or when the PIN file or its key was lost, a parent sets one before any kid UI exists
 * for a child to find the parent button in); the first run **was finished** on this device (fail closed: an unreadable
 * marker counts as not finished); and no parent session runs. [CatDadJrRoot] adds: the feature flags are loaded.
 *
 * [pinFlow]: the PIN setup is on screen and has not called back yet (it stays until it does, although the PIN reads
 * as set from the moment it is saved). [finishing]: the first run's last step is saving.
 */
fun shellRoute(
    pin: PinStatus,
    setup: SetupState,
    session: Boolean,
    lookLoaded: Boolean,
    pinFlow: Boolean,
    finishing: Boolean,
): ShellRoute = when {
    pin == PinStatus.Loading || setup == SetupState.Loading || !lookLoaded -> ShellRoute.Loading
    pinFlow || pin == PinStatus.Unset -> ShellRoute.FirstRun
    setup != SetupState.Complete -> if (session) ShellRoute.SetupSteps else ShellRoute.FinishSetup
    session -> if (finishing) ShellRoute.SetupSteps else ShellRoute.ParentArea
    else -> ShellRoute.Kid
}

/** Test tags of the shell. */
object ShellTestTags {
    /** The blank screen while something is still being read. */
    const val LOADING: String = "shell:loading"
}

/**
 * The root of an app's UI. It provides what the module contracts ask for, in their order: the applied feature flags
 * (nothing is composed until they are read), the kid theme with the app's sounds as sound player and speech gate, the
 * speech engine, and one `ParentGateHost`, which shows the PIN prompt for every gate of the app
 * (docs/build/README.md §3.2, §3.4, §3.5, §3.7). Inside, it shows what [shellRoute] says: the first run, the parent area,
 * or [kid].
 *
 * [kid] is **not composed** in any other state, so no kid composable exists while no PIN is set or while a parent
 * works in the parent area; what it saved (`rememberSaveable`) is kept for when it comes back. It gets the parent
 * button's action: `ParentButton(onOpen = openParentArea)`.
 */
@Composable
fun CatDadJrRoot(
    app: CatDadJrApp,
    config: ParentAreaConfig,
    modifier: Modifier = Modifier,
    kid: @Composable (openParentArea: () -> Unit) -> Unit,
) {
    val look by app.look.settings.collectAsState()
    ProvideFeatures(app.flags, whileLoading = { Blank(modifier) }) {
        CatDadJrTheme(config.brand, look, sounds = app.sounds) {
            ProvideSpeech(app.speech) {
                val controls = app.controls
                val services = app.services
                val pin by controls.status.collectAsState()
                val setup by app.setup.state.collectAsState()
                val session by controls.session.isActive.collectAsState()
                val route = shellRoute(pin, setup, session, look.isLoaded, services.firstRun.pinFlow, services.firstRun.finishing)
                val kidState = rememberSaveableStateHolder()
                val openParentArea = remember(app) { app::openParentArea }
                Box(modifier.fillMaxSize()) {
                    when (route) {
                        ShellRoute.Loading -> Blank(Modifier)
                        ShellRoute.FirstRun -> FirstRunScreen(services, config)
                        ShellRoute.FinishSetup -> FinishSetupScreen(config, onEnterPin = openParentArea)
                        ShellRoute.SetupSteps -> FirstRunSteps(services, config)
                        ShellRoute.ParentArea -> ParentAreaScreen(services, config)
                        ShellRoute.Kid -> kidState.SaveableStateProvider(KID_STATE) { kid(openParentArea) }
                    }
                }
                ParentGateHost(controls, config.brand)
            }
        }
    }
}

private const val KID_STATE = "kid"

@Composable
private fun Blank(modifier: Modifier) {
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(ShellTestTags.LOADING))
}
