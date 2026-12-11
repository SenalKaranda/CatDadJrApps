package studio.catdad.jr.core.app

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import androidx.annotation.MainThread
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import studio.catdad.jr.core.designsystem.settings.LookSettingsStore
import studio.catdad.jr.core.designsystem.settings.LookStore
import studio.catdad.jr.core.designsystem.sound.KidSounds
import studio.catdad.jr.core.diagnostics.Diagnostics
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.features.FeatureFlagsStore
import studio.catdad.jr.core.features.FeatureRegistry
import studio.catdad.jr.core.parental.ParentalControls
import studio.catdad.jr.core.parental.session.SessionEndReason
import studio.catdad.jr.core.parentarea.ParentAreaServices
import studio.catdad.jr.core.parentarea.firstrun.SetupStore
import studio.catdad.jr.core.speech.KidSpeech
import studio.catdad.jr.core.speech.SpeechFeatures
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.QuarantineStore
import studio.catdad.jr.core.storage.document.DocumentArchives
import studio.catdad.jr.core.storage.document.DocumentFolders
import studio.catdad.jr.core.storage.gallery.GallerySaver
import studio.catdad.jr.core.storage.image.SafeImageDecoder
import studio.catdad.jr.core.storage.importer.PhotoImporter
import studio.catdad.jr.core.storage.share.ShareCache
import studio.catdad.jr.core.storage.share.Sharer

/** What the composition root needs to know about the app. */
class AppSpec(
    /**
     * The app's name in file names: letters and digits, such as `SketchPad`. Shared files are `<name>_<time>.<ext>`,
     * saved pictures go to `Pictures/CatDad <name>/` (docs/build/README.md §3.3).
     */
    val fileName: String,
    /** Every feature flag of the app (00-shared-platform §5.1). */
    val registry: FeatureRegistry,
    /** The app's speech flags besides `common.spoken_labels` (docs/build/README.md §3.7). */
    val speechFeatures: SpeechFeatures = SpeechFeatures(),
)

/**
 * The composition root of a CatDad Jr app (00-shared-platform §4): **one per process**, made by [install], holding the
 * one instance of everything the module contracts ask for one of. The order is theirs (docs/build/README.md §3.2–§3.7):
 *
 * 1. the quarantine and the atomic files, then **diagnostics first of all that can fail** (`Diagnostics.install`: the
 *    uncaught-exception handler), and `collect()` in the background;
 * 2. the share cache, emptied at cold start (`clearOnColdStart()`);
 * 3. the feature flags and the look settings (both read their files in the background; until then every feature is off);
 * 4. `KidSounds` on the flags and the look, then `KidSpeech` with **that** `KidSounds` as its gate (the kid mute and
 *    `common.sounds` govern automatic speech), on the main thread;
 * 5. the parental controls, whose session-end hook starts `flags.applyPendingChanges()`: every way out of the parent
 *    area ends the session, so every way out carries the parent's changes to the kid UI;
 * 6. the rest of storage (sharer, gallery saver, photo importer, documents, image decoder) and the first-run marker.
 *
 * [install] is called from `Application.onCreate` by an app that has an `Application` class, and by [CatDadJrActivity]
 * first thing in `onCreate` in any case (the app template's manifest declares no `Application`): the first call makes
 * the root, every later one returns it.
 */
class CatDadJrApp private constructor(context: Context, val spec: AppSpec, io: CoroutineDispatcher, compute: CoroutineDispatcher) {
    private val appContext: Context = context.applicationContext
    private val previousCrashHandler: Thread.UncaughtExceptionHandler? = Thread.getDefaultUncaughtExceptionHandler()

    /** Lives as long as the process. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val quarantine: QuarantineStore = QuarantineStore.create(appContext, io)
    val files: AtomicFiles = AtomicFiles(io, quarantine)

    /** Installed before anything below can crash. */
    val diagnostics: Diagnostics = Diagnostics.install(appContext, files, quarantine, io).also { diagnostics ->
        scope.launch { diagnostics.collect() }
    }

    val shareCache: ShareCache = ShareCache.create(appContext, io).also { cache ->
        scope.launch { cache.clearOnColdStart() }
    }

    val flags: FeatureFlags = FeatureFlagsStore.create(appContext, spec.registry, scope, io)
    val look: LookStore = LookSettingsStore.create(appContext, scope, io)

    /** The theme's sound player and speech gate, and the speech engine's gate. Each activity adds it to its lifecycle. */
    val sounds: KidSounds = KidSounds.create(appContext, flags, look)
    val speech: KidSpeech = KidSpeech.create(appContext, flags, automaticSpeechGate = sounds, features = spec.speechFeatures)

    val controls: ParentalControls = ParentalControls.create(
        context = appContext,
        scope = scope,
        ioDispatcher = io,
        computeDispatcher = compute,
        // However the session ends (Done, back, the app or the activity stopping, the screen off, the timeout):
        // undispatched, so it is queued right behind a switch flipped just before (docs/build/README.md §3.2, §3.5).
        onSessionEnded = { scope.launch(start = CoroutineStart.UNDISPATCHED) { flags.applyPendingChanges() } },
    )

    val sharer: Sharer = Sharer.create(appContext, spec.fileName, shareCache)
    val gallery: GallerySaver = GallerySaver.create(appContext, spec.fileName, io)
    val photos: PhotoImporter = PhotoImporter.create(appContext, io, compute)
    val archives: DocumentArchives = DocumentArchives(files, quarantine)
    val folders: DocumentFolders = DocumentFolders(files, quarantine, io)
    val images: SafeImageDecoder = SafeImageDecoder(compute)

    /** Whether a parent finished the first run on this device. */
    val setup: SetupStore = SetupStore.create(appContext, scope, io)

    /** What the parent area and the first run work on. */
    val services: ParentAreaServices = ParentAreaServices(controls, flags, look, speech, diagnostics, setup)

    private val uiScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Main.immediate)

    /**
     * The parent button's action (`ParentButton(onOpen = app::openParentArea)`): asks for the PIN, and with the right
     * one a parent session starts and [CatDadJrRoot] shows the parent area. Runs in the process, not in the screen
     * that asked, so a rotation while the PIN pad shows keeps the question open.
     */
    fun openParentArea() {
        uiScope.launch { controls.openParentArea() }
    }

    /**
     * For JVM tests only, which share one process: ends this root as process death would (the session gone, every
     * coroutine cancelled, the crash handler as it was before), so that the next [install] makes a new one on the same
     * files. Wait for the returned job before installing again: the stores release their files when it completes.
     */
    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @MainThread
    fun shutDownForTest(): Job {
        controls.session.end(SessionEndReason.Done)
        speech.stop()
        ProcessLifecycleOwner.get().lifecycle.removeObserver(speech)
        sounds.release()
        Thread.setDefaultUncaughtExceptionHandler(previousCrashHandler)
        synchronized(LOCK) { if (instance === this) instance = null }
        val job = scope.coroutineContext[Job]!!
        scope.cancel()
        return job
    }

    companion object {
        private val LOCK = Any()

        @Volatile
        private var instance: CatDadJrApp? = null

        /** The process's root, once [install] has run. */
        val installed: CatDadJrApp? get() = instance

        /**
         * The process's root: made on the first call (then [spec] is asked once), returned on every later one. Main
         * thread only (the speech engine and the parental controls are created there). [io] runs every file read and
         * write, [compute] the PIN stretching and image decoding.
         */
        @MainThread
        fun install(
            context: Context,
            io: CoroutineDispatcher = Dispatchers.IO,
            compute: CoroutineDispatcher = Dispatchers.Default,
            spec: () -> AppSpec,
        ): CatDadJrApp {
            check(Looper.getMainLooper().isCurrentThread) { "CatDadJrApp.install runs on the main thread" }
            instance?.let { return it }
            synchronized(LOCK) {
                instance?.let { return it }
                return CatDadJrApp(context, spec(), io, compute).also { instance = it }
            }
        }
    }
}

/**
 * The app's `versionName`, for the About screen (00-shared-platform §7.7; app modules have no `BuildConfig`). Empty
 * when the package manager does not answer for the app's own package, which does not happen.
 */
fun appVersionName(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0)).versionName.orEmpty()
} catch (e: PackageManager.NameNotFoundException) {
    ""
}
