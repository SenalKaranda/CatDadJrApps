package studio.catdad.jr.sample.parent

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.app.appVersionName
import studio.catdad.jr.core.designsystem.components.KidIcons
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.parentarea.AboutInfo
import studio.catdad.jr.core.parentarea.ParentAppSection
import studio.catdad.jr.core.parentarea.ParentAreaConfig
import studio.catdad.jr.core.parentarea.ParentSectionHeading
import studio.catdad.jr.core.parentarea.ParentSectionText
import studio.catdad.jr.sample.R
import studio.catdad.jr.sample.SampleCreations
import studio.catdad.jr.sample.SampleFeatures
import studio.catdad.jr.sample.SampleTags

/**
 * What the proof app plugs into the shared parent area and first run (WP-C08): a fake "Creations" section (the sticker
 * count, and "Delete all stickers" behind the PIN), a section of its own, a preview for its stickers feature, and a
 * first-run step.
 *
 * In the sub-package `parent`, as in every app: `AppGuardsTest` runs the window rule and the exit rule of parent UI on
 * the classes of this package (docs/build/README.md §3.8).
 */
internal fun sampleParentArea(context: Context, creations: SampleCreations): ParentAreaConfig = ParentAreaConfig(
    brand = AppBrand.SKETCHPAD,
    about = AboutInfo(
        appName = context.getString(R.string.app_name),
        version = appVersionName(context),
        tagline = context.getString(R.string.sample_tagline),
    ),
    creations = {
        val stickers by creations.stickers.collectAsState()
        Column(Modifier.testTag(SampleTags.CREATIONS)) {
            ParentSectionText(pluralStringResource(R.plurals.sample_sticker_count, stickers, stickers))
            DeleteAllButton(
                label = stringResource(R.string.sample_delete_all),
                confirmTitle = stringResource(R.string.sample_delete_all_title),
                confirmText = stringResource(R.string.sample_delete_all_text),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                enabled = stickers > 0,
            ) { creations.stickers.value = 0 }
        }
    },
    appSection = ParentAppSection(
        title = context.getString(R.string.sample_section_title),
        summary = context.getString(R.string.sample_section_summary),
    ) {
        Column(Modifier.testTag(SampleTags.APP_SECTION)) {
            ParentSectionHeading(stringResource(R.string.sample_section_title))
            ParentSectionText(stringResource(R.string.sample_section_text))
        }
    },
    featurePreview = { key ->
        if (key == SampleFeatures.Stickers) {
            Icon(KidIcons.Star, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(32.dp))
        }
    },
    firstRunStep = { onDone ->
        Column(Modifier.testTag(SampleTags.FIRST_RUN_STEP)) {
            ParentSectionHeading(stringResource(R.string.sample_first_run_title))
            ParentSectionText(stringResource(R.string.sample_first_run_text))
            Button(
                onClick = onDone,
                modifier = Modifier.padding(16.dp).fillMaxWidth().heightIn(min = 56.dp).testTag(SampleTags.FIRST_RUN_STEP_DONE),
            ) { Text(stringResource(R.string.sample_first_run_done)) }
        }
    },
)
