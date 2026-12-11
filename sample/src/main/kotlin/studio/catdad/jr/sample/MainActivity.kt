package studio.catdad.jr.sample

import android.os.Bundle
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.catdad.jr.core.app.AppSpec
import studio.catdad.jr.core.app.CatDadJrActivity
import studio.catdad.jr.core.app.CatDadJrApp
import studio.catdad.jr.core.designsystem.components.MuteButton
import studio.catdad.jr.core.designsystem.components.ParentButton
import studio.catdad.jr.core.designsystem.settings.setMuted
import studio.catdad.jr.core.diagnostics.DiagLog
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGate
import studio.catdad.jr.core.features.FeatureSettings
import studio.catdad.jr.core.features.ProvideFeatures
import studio.catdad.jr.core.features.featureTag
import studio.catdad.jr.core.features.rememberFeatureEnabled
import studio.catdad.jr.core.storage.share.ShareFormat
import studio.catdad.jr.core.storage.share.ShareOutcome
import studio.catdad.jr.sample.parent.sampleParentArea

/**
 * The single activity of the proof app (00-shared-platform §4), on the app shell (WP-C08): [CatDadJrActivity] makes
 * the composition root (diagnostics first), draws edge to edge, switches autofill off and consumes the Call, Search
 * and Assist keys; `setShellContent` shows the first run while no PIN is set, the parent area while a parent session
 * runs, and [SampleHome] otherwise.
 */
class MainActivity : CatDadJrActivity() {

    override fun appSpec(): AppSpec = AppSpec(fileName = "Sample", registry = SampleFeatures.registry)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Proof for 00 §9.3: R8 strips Log.v / Log.d / Log.i from release builds (rule added by
        // catdad.security). Log.w stays, as a control. See docs/build/README.md, "Log stripping".
        Log.v(TAG, "sample: verbose")
        Log.d(TAG, "sample: debug")
        Log.i(TAG, "sample: info")
        Log.w(TAG, "sample: warning")
        // :core:diagnostics' consumer rules strip every DiagLog call from release builds, constant strings
        // included (and DiagLog is silent anyway unless the app is debuggable). README §3.6.
        DiagLog.i(TAG, "sample: diaglog")

        val creations = SampleServices.creations(app)
        setShellContent(sampleParentArea(this, creations)) { openParentArea -> SampleHome(app, creations, openParentArea) }
    }

    private companion object {
        const val TAG = "CatDadSample"
    }
}

/** Test tags of the sample screen that are not feature tags. */
internal object SampleTags {
    /** The kid home's root: present only while the kid UI is composed. */
    const val HOME = "sample:home"
    const val CANVAS = "sample:canvas"
    const val PARENT_BUTTON = "sample:parent_button"

    /** In the parent area: the Creations slot, the app's own section and its first-run step. */
    const val CREATIONS = "sample:creations"
    const val APP_SECTION = "sample:app_section"
    const val FIRST_RUN_STEP = "sample:first_run_step"
    const val FIRST_RUN_STEP_DONE = "sample:first_run_step:done"
}

/**
 * The kid home, wired to the process's services: the stickers are the sample's "creations", the mute button writes
 * the kid mute to the look settings, and Share goes through the feature flag, then the parent's share gate (the PIN,
 * unless the parent turned that off), then the share sheet.
 */
@Composable
internal fun SampleHome(app: CatDadJrApp, creations: SampleCreations, openParentArea: () -> Unit) {
    val stickers by creations.stickers.collectAsState()
    val look by app.look.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val shareTitle = stringResource(R.string.sample_share_title)
    Surface(modifier = Modifier.fillMaxSize()) {
        SampleScreen(
            stickers = stickers,
            onAddSticker = { creations.stickers.value++ },
            muted = look.muted,
            onMutedChange = { muted -> scope.launch { app.look.setMuted(muted) } },
            onStartAgain = { creations.stickers.value = 0 },
            onShare = {
                scope.launch {
                    // The feature gate is the caller's, checked again in the handler (00 §5.2).
                    if (!app.flags.isEnabled(CommonFeatures.Share)) return@launch
                    val outcome = app.sharer.prepare(ShareFormat.PNG, app.controls.shareGate, shareTitle) { out ->
                        SamplePicture.writePng(out)
                    }
                    if (outcome is ShareOutcome.Ready) activity?.startActivity(outcome.chooser)
                }
            },
            onOpenParentArea = openParentArea,
        )
    }
}

/**
 * The proof screen. `sample.stickers` has a gated button and a gated gesture (double-tap the canvas);
 * `sample.start_again` and `common.share` each have a gated button; the kid mute button exists only while
 * `common.sounds` is on (00 §5.4). Every piece of feature UI carries its featureTag. The parent button is always there.
 *
 * A lazy list, as most kid screens with more than a canvas will be: in a short window (a phone in landscape with a
 * large font) the button row is below the fold and not composed until it is scrolled to. The flag matrix scrolls it
 * through (SampleFlagMatrixTest runs it in such a window too).
 */
@Composable
internal fun SampleScreen(
    stickers: Int,
    onAddSticker: () -> Unit,
    muted: Boolean,
    onMutedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onStartAgain: () -> Unit = {},
    onShare: () -> Unit = {},
    onOpenParentArea: () -> Unit = {},
) {
    // The gesture is gated in its handler: with the feature off there is no double-tap detector at all.
    val stickersOn = rememberFeatureEnabled(SampleFeatures.Stickers)
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .testTag(SampleTags.HOME),
        contentPadding = PaddingValues(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.sample_hello),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                )
                ParentButton(onOpen = onOpenParentArea, modifier = Modifier.testTag(SampleTags.PARENT_BUTTON))
            }
        }
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CANVAS_HEIGHT)
                    .testTag(SampleTags.CANVAS)
                    .pointerInput(stickersOn) {
                        if (stickersOn) detectTapGestures(onDoubleTap = { onAddSticker() })
                    },
                contentAlignment = Alignment.Center,
            ) {
                FeatureGate(SampleFeatures.Stickers) {
                    Text(
                        text = pluralStringResource(R.plurals.sample_sticker_count, stickers, stickers),
                        modifier = Modifier.featureTag(SampleFeatures.Stickers),
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                FeatureGate(SampleFeatures.Stickers) {
                    Button(onClick = onAddSticker, modifier = Modifier.featureTag(SampleFeatures.Stickers)) {
                        Text(stringResource(R.string.sample_add_sticker))
                    }
                }
                FeatureGate(SampleFeatures.StartAgain) {
                    OutlinedButton(onClick = onStartAgain, modifier = Modifier.featureTag(SampleFeatures.StartAgain)) {
                        Text(stringResource(R.string.sample_start_again))
                    }
                }
                FeatureGate(CommonFeatures.Share) {
                    OutlinedButton(onClick = onShare, modifier = Modifier.featureTag(CommonFeatures.Share)) {
                        Text(stringResource(R.string.sample_share))
                    }
                }
                // The kit's mute button gates itself on common.sounds; the tag is for the flag matrix.
                MuteButton(muted = muted, onMutedChange = onMutedChange, modifier = Modifier.featureTag(CommonFeatures.Sounds))
            }
        }
    }
}

/** The canvas is a fixed height, so the button row below it leaves a short window. */
private val CANVAS_HEIGHT = 280.dp

@Preview
@Composable
private fun SampleScreenPreview() {
    val registry = SampleFeatures.registry
    MaterialTheme {
        Surface {
            ProvideFeatures(FeatureSettings.of(registry, AgePreset.GROWING).resolve(registry)) {
                SampleScreen(stickers = 2, onAddSticker = {}, muted = false, onMutedChange = {})
            }
        }
    }
}
