package studio.catdad.jr.core.speech

import android.content.pm.ApplicationInfo

/**
 * Which text-to-speech engines may speak (00-shared-platform §13 WP-C07: "system engines only"). Pure, so that the
 * rule is tested on its own.
 *
 * An engine qualifies only if its package is part of the system image: `ApplicationInfo.FLAG_SYSTEM`, or
 * `FLAG_UPDATED_SYSTEM_APP` (a system engine updated from the store). An engine the user (or anyone) installed is
 * never used, **even when it is the user's default engine**: a downloaded engine could send the child's words to a
 * server. The package must also offer exactly one TTS service, as `TextToSpeech` itself requires of an engine it
 * binds to by package (`TtsEngines.isEngineInstalled`); with two, `TextToSpeech` would not accept the package and
 * would fall back to the user's default engine.
 *
 * **While the user's default engine is a downloaded one, nothing speaks at all** ([isDownloadedDefault]). Choosing a
 * system engine is not enough then: when `TextToSpeech` cannot bind the engine it was asked for (it crashed, it is
 * frozen, it is being updated), it binds the user's default engine instead, and no public API says which engine it
 * ended up with ([AndroidTtsPlatform]).
 */
internal object EngineSelection {

    /** The flags that mark a package of the system image. */
    const val SYSTEM_APP_FLAGS: Int = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP

    /** True if [applicationFlags] (`ApplicationInfo.flags`) mark a system package. */
    fun isSystemApp(applicationFlags: Int): Boolean = applicationFlags and SYSTEM_APP_FLAGS != 0

    /**
     * The packages among [services] (every resolved TTS service) that qualify, best first: [defaultEngine] (the
     * user's choice in the system settings) if it qualifies, then by the services' priority, then by package name.
     */
    fun systemEngines(services: List<EngineService>, defaultEngine: String?): List<String> =
        services.groupBy { it.packageName }.values
            .filter { it.size == 1 && isSystemApp(it.single().applicationFlags) }
            .map { it.single() }
            .sortedWith(
                compareByDescending<EngineService> { it.packageName == defaultEngine }
                    .thenByDescending { it.priority }
                    .thenBy { it.packageName },
            )
            .map { it.packageName }

    /**
     * True if [defaultEngine] (the user's choice in the system settings) is an installed engine that is not part of
     * the system image: a package among [services] (every resolved TTS service) without the system flags. Then no
     * `TextToSpeech` may be created, whatever engine is asked for, because its fallback could bind that engine.
     *
     * A default that is not set, names no installed TTS service, or names a system package is fine: `TextToSpeech`'s
     * other fallbacks only ever reach an engine of the system image (`TtsEngines.getHighestRankedEngineName`).
     * Stricter than `TextToSpeech`, which takes a default engine only if its package has exactly one TTS service.
     */
    fun isDownloadedDefault(services: List<EngineService>, defaultEngine: String?): Boolean =
        defaultEngine != null && services.any { it.packageName == defaultEngine && !isSystemApp(it.applicationFlags) }
}

/** One resolved TTS service: its package, its intent-filter priority and its package's `ApplicationInfo.flags`. */
internal data class EngineService(val packageName: String, val priority: Int, val applicationFlags: Int)
