package studio.catdad.jr.core.parentarea

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.painter.Painter
import studio.catdad.jr.core.designsystem.about.LicenceNotice
import studio.catdad.jr.core.designsystem.settings.LookStore
import studio.catdad.jr.core.designsystem.theme.AppBrand
import studio.catdad.jr.core.diagnostics.Diagnostics
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.parental.ParentalControls
import studio.catdad.jr.core.parentarea.firstrun.FirstRunProgress
import studio.catdad.jr.core.parentarea.firstrun.SetupStore
import studio.catdad.jr.core.speech.SpeechEngine
import studio.catdad.jr.core.storage.QuarantineItem
import java.io.File

/**
 * The process's services the parent area and the first run work on: the app's one instance of each (the app shell's
 * composition root, `:core:app`, makes them and hands them over).
 *
 * [controls] must have been created with an `onSessionEnded` hook that starts `flags.applyPendingChanges()`
 * (docs/build/README.md §3.2, §3.5): every way out of the parent area ends the parent session, and that hook is what
 * carries the parent's changes to the kid UI. The scaffold ends the session; it never applies changes itself, so no
 * exit can be forgotten. (The first run's last step also applies them, a moment before it ends its session, so that
 * the kid UI's first frame has the chosen values.)
 */
class ParentAreaServices(
    val controls: ParentalControls,
    val flags: FeatureFlags,
    val look: LookStore,
    val speech: SpeechEngine,
    val diagnostics: Diagnostics,
    val setup: SetupStore,
) {
    /** Where the first run is, kept across configuration changes (never in saved state, never on disk). */
    val firstRun: FirstRunProgress = FirstRunProgress()
}

/** What the About screen shows for this app (00-shared-platform §7.7). */
@Immutable
class AboutInfo(
    /** The store title. */
    val appName: String,
    /** `BuildConfig.VERSION_NAME`. */
    val version: String,
    /** From the app's spec. */
    val tagline: String,
    /** The app's icon, shown under the title; null for none. */
    val appIcon: (@Composable () -> Painter)? = null,
    val studioName: String = STUDIO_NAME,
    val contactEmail: String = CONTACT_EMAIL,
) {
    companion object {
        const val STUDIO_NAME: String = "Cat Dad Studios"
        const val CONTACT_EMAIL: String = "catdadstudios@gmail.com"
    }
}

/** A section the app adds to the parent area: its [title] and its [content] (the scaffold scrolls it). */
@Immutable
class ParentAppSection(
    val title: String,
    /** One line under the title in the section list. */
    val summary: String,
    val content: @Composable ParentSectionScope.() -> Unit,
)

/**
 * What an app plugs into the shared parent area and first run (00-shared-platform §6.7, §6.2). Everything is optional
 * except the brand and the About texts: an app with no creations leaves [creations] out and that section is not shown.
 *
 * Every slot is composed **inside the parent area** (a running parent session, the parent theme, FLAG_SECURE on the
 * activity's window). A slot opens windows only through `:core:parental`'s `SecureDialog`, `SecureBottomSheet` and
 * `SecurePopup`, never a Material dialog, menu or sheet (each would be a window without FLAG_SECURE), and asks
 * `controls.parentGate` before anything leaves the app. For "delete everything" use [ParentSectionScope.DeleteAllButton]:
 * it asks for the PIN itself.
 */
@Immutable
class ParentAreaConfig(
    val brand: AppBrand,
    val about: AboutInfo,
    /** Section 4, "Creations": storage used, parent-only delete, "Save all to Photos". Null: no such section. */
    val creations: (@Composable ParentSectionScope.() -> Unit)? = null,
    /** Section 5: the app's own settings (per-app spec). Null: no such section. */
    val appSection: ParentAppSection? = null,
    /** A small picture of what a feature adds, shown in its row of the Features section. Null: none. */
    val featurePreview: (@Composable (FeatureKey) -> Unit)? = null,
    /** The app's own licence notices, after the shared ones. */
    val licences: List<LicenceNotice> = emptyList(),
    /**
     * Where the diagnostics viewer restores a quarantined item (docs/build/README.md §3.6): a new generated `<uuid>`
     * name in the folder the app's documents live in. Null: the viewer's default (`filesDir`).
     */
    val restoreTarget: ((QuarantineItem) -> File?)? = null,
    /**
     * First-run step 5, the app's own setup (00 §6.2; e.g. the Launcher's allowlist): shown after the age band, inside
     * the first run's parent session. Call `onDone` when the parent is through. Null: no such step.
     */
    val firstRunStep: (@Composable ParentSectionScope.(onDone: () -> Unit) -> Unit)? = null,
)
