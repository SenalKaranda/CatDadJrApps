package studio.catdad.jr.core.parentarea

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import studio.catdad.jr.core.designsystem.about.Licences
import studio.catdad.jr.core.designsystem.about.LicencesScreen
import studio.catdad.jr.core.designsystem.theme.CatDadJrParentTheme
import studio.catdad.jr.core.designsystem.theme.rememberKidFonts
import studio.catdad.jr.core.diagnostics.ui.DiagnosticsScreen
import studio.catdad.jr.core.features.CommonFeatureGroups
import studio.catdad.jr.core.features.FeaturesSection
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parental.ui.ChangePinFlow
import studio.catdad.jr.core.parental.ui.NewRecoveryCodeFlow
import studio.catdad.jr.core.parental.ui.ParentArea

/** The sections of the parent area, in the order of 00-shared-platform §6.7. */
enum class ParentSection(val id: String, @StringRes internal val title: Int, @StringRes internal val summary: Int) {
    Profile("profile", R.string.pa_section_profile, R.string.pa_section_profile_summary),
    Features("features", R.string.pa_section_features, R.string.pa_section_features_summary),
    Look("look", R.string.pa_section_look, R.string.pa_section_look_summary),

    /** The app's slot ([ParentAreaConfig.creations]); left out when the app has none. */
    Creations("creations", R.string.pa_section_creations, R.string.pa_section_creations_summary),

    /** The app's own settings ([ParentAreaConfig.appSection], which also names it); left out when the app has none. */
    App("app", 0, 0),
    Security("security", R.string.pa_section_security, R.string.pa_section_security_summary),
    Help("help", R.string.pa_section_help, R.string.pa_section_help_summary),
    About("about", R.string.pa_section_about, R.string.pa_section_about_summary),
    Diagnostics("diagnostics", R.string.pa_section_diagnostics, R.string.pa_section_diagnostics_summary),
}

/** A screen on top of a section. Its name is all that goes to saved state. */
private enum class SubScreen { None, ChangePin, NewCode, Licences }

/**
 * The parent area (00-shared-platform §6.7): an ordinary adult Material 3 settings screen in the parent theme, with the
 * nine sections in the spec's order (the app fills Creations, its own section and the feature previews through
 * [config]). A list of sections on phones; the list beside the open section from 840 dp of width.
 *
 * **Entering:** it is composed only while a parent session runs (`ParentArea`), and only `:core:parental` starts one,
 * after the right PIN in `controls.openParentArea()` or at the end of the first run. Without a session it shows nothing.
 *
 * **Leaving:** every way out ends the parent session, and the session's end hook applies the parent's changes to the
 * kid UI (`applyPendingChanges()`, wired once in the app's composition root; docs/build/README.md §3.2, §3.5). "Done",
 * back and up at the top level (a predictive back gesture too: it arrives at the same handler) end it here; the
 * activity stopping, the screen turning off and two minutes without a touch end it in `:core:parental`. No screen of
 * this module applies changes itself, so none can be forgotten.
 *
 * **Windows:** the activity's window has FLAG_SECURE while this shows, and every dialog here opens through
 * `SecureDialog`. A leaving app (the About screen's contact) and "delete everything" ask for the PIN again.
 *
 * When it opens it asks the speech engine what it can do ([studio.catdad.jr.core.speech.SpeechEngine.checkAvailability]),
 * so that "Look and sound" can show its hint.
 */
@Composable
fun ParentAreaScreen(services: ParentAreaServices, config: ParentAreaConfig, modifier: Modifier = Modifier) {
    ParentArea(services.controls, onExit = {}) {
        CatDadJrParentTheme(config.brand) { ParentAreaScaffold(services, config, modifier) }
    }
}

@Composable
private fun ParentAreaScaffold(services: ParentAreaServices, config: ParentAreaConfig, modifier: Modifier) {
    val controls = services.controls
    val sections = remember(config) {
        ParentSection.entries.filter {
            when (it) {
                ParentSection.Creations -> config.creations != null
                ParentSection.App -> config.appSection != null
                else -> true
            }
        }
    }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var sub by rememberSaveable { mutableStateOf(SubScreen.None) }
    val scope = remember(services, config.brand) { ParentSectionScope(services, config.brand) }
    LaunchedEffect(services.speech) { services.speech.checkAvailability() }

    // The one way out of the scaffold. The session's end hook carries the changes to the kid UI.
    val leave: () -> Unit = { controls.session.end(SessionEndReason.Done) }

    Surface(modifier.fillMaxSize().testTag(ParentAreaTags.SCAFFOLD), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val twoPane = maxWidth >= TWO_PANE_WIDTH
            val open = sections.firstOrNull { it.id == openId } ?: if (twoPane) sections.first() else null
            val nested = sub != SubScreen.None || (open != null && !twoPane)
            val up: () -> Unit = {
                when {
                    sub != SubScreen.None -> sub = SubScreen.None
                    open != null && !twoPane -> openId = null
                    else -> leave()
                }
            }
            // Before the content: a flow inside (Change PIN) puts its own handler in front of this one.
            BackHandler(onBack = up)
            when (sub) {
                SubScreen.ChangePin -> ChangePinFlow(controls, config.brand, onDone = { sub = SubScreen.None })
                SubScreen.NewCode -> NewRecoveryCodeFlow(controls, config.brand, onDone = { sub = SubScreen.None })
                SubScreen.None, SubScreen.Licences -> Column(Modifier.fillMaxSize()) {
                    val title = when {
                        sub == SubScreen.Licences -> stringResource(R.string.pa_about_licences)
                        open != null && !twoPane -> sectionTitle(open, config)
                        else -> stringResource(R.string.pa_title)
                    }
                    TopBar(title, showUp = nested, onUp = up, onDone = leave)
                    val content: @Composable () -> Unit = {
                        if (open != null) {
                            SectionContent(open, sub, scope, config, onSub = { sub = it })
                        }
                    }
                    if (twoPane) {
                        Row(Modifier.fillMaxSize()) {
                            SectionList(sections, config, selected = open, onOpen = { openId = it.id; sub = SubScreen.None }, Modifier.width(LIST_WIDTH).fillMaxHeight())
                            Box(Modifier.weight(1f).fillMaxHeight()) { content() }
                        }
                    } else if (open == null) {
                        SectionList(sections, config, selected = null, onOpen = { openId = it.id }, Modifier.fillMaxSize())
                    } else {
                        content()
                    }
                }
            }
        }
    }
}

private val TWO_PANE_WIDTH = 840.dp
private val LIST_WIDTH = 320.dp
private val CONTENT_WIDTH = 720.dp

@Composable
private fun sectionTitle(section: ParentSection, config: ParentAreaConfig): String =
    if (section == ParentSection.App) config.appSection?.title.orEmpty() else stringResource(section.title)

@Composable
private fun sectionSummary(section: ParentSection, config: ParentAreaConfig): String =
    if (section == ParentSection.App) config.appSection?.summary.orEmpty() else stringResource(section.summary)

/** Back (inside a section), the title, and "Done", which is always there. */
@Composable
private fun TopBar(title: String, showUp: Boolean, onUp: () -> Unit, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showUp) {
            TextButton(onClick = onUp, modifier = Modifier.heightIn(min = 48.dp).testTag(ParentAreaTags.UP)) {
                Text(stringResource(R.string.pa_back))
            }
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 2,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() }.testTag(ParentAreaTags.TITLE),
        )
        Button(onClick = onDone, modifier = Modifier.heightIn(min = 48.dp).testTag(ParentAreaTags.DONE)) {
            Text(stringResource(R.string.pa_done))
        }
    }
}

@Composable
private fun SectionList(
    sections: List<ParentSection>,
    config: ParentAreaConfig,
    selected: ParentSection?,
    onOpen: (ParentSection) -> Unit,
    modifier: Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()).testTag(ParentAreaTags.SECTION_LIST)) {
        for (section in sections) {
            val isSelected = section == selected
            Surface(
                color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .selectable(selected = isSelected, role = Role.Tab, onClick = { onOpen(section) })
                        .padding(horizontal = 24.dp, vertical = 10.dp)
                        .testTag(ParentAreaTags.section(section.id)),
                ) {
                    Text(sectionTitle(section, config), style = MaterialTheme.typography.titleMedium)
                    Text(
                        sectionSummary(section, config),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionContent(
    section: ParentSection,
    sub: SubScreen,
    scope: ParentSectionScope,
    config: ParentAreaConfig,
    onSub: (SubScreen) -> Unit,
) {
    val services = scope.services
    Box(Modifier.fillMaxSize().testTag(ParentAreaTags.content(section.id)), contentAlignment = Alignment.TopCenter) {
        when (section) {
            ParentSection.Profile -> Scrolling { ProfileSection(services) }
            ParentSection.Features -> Scrolling {
                // "Look and sound" has its own section (00 §6.7 item 3).
                FeaturesSection(
                    flags = services.flags,
                    groupFilter = { it.id != CommonFeatureGroups.LookAndSound.id },
                    illustration = config.featurePreview,
                )
            }
            ParentSection.Look -> Scrolling { LookSection(services) }
            ParentSection.Creations -> Scrolling { config.creations?.invoke(scope) }
            ParentSection.App -> Scrolling { config.appSection?.content?.invoke(scope) }
            ParentSection.Security -> Scrolling {
                SecuritySection(
                    services,
                    onChangePin = { onSub(SubScreen.ChangePin) },
                    onNewCode = { onSub(SubScreen.NewCode) },
                )
            }
            ParentSection.Help -> Scrolling { HelpSection() }
            ParentSection.About -> if (sub == SubScreen.Licences) {
                val fonts = rememberKidFonts()
                LicencesScreen(remember(fonts, config.licences) { Licences.shared(fonts) + config.licences })
            } else {
                AboutSection(scope, config.about, onLicences = { onSub(SubScreen.Licences) })
            }
            ParentSection.Diagnostics -> DiagnosticsScreen(
                diagnostics = services.diagnostics,
                gate = services.controls.parentGate,
                restoreTarget = config.restoreTarget,
            )
        }
    }
}

/** A section that scrolls as a whole, at most 720 dp wide. */
@Composable
private fun Scrolling(content: @Composable () -> Unit) {
    Column(Modifier.widthIn(max = CONTENT_WIDTH).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        content()
    }
}
