// :core:speech — offline-only system text-to-speech for every app (00-shared-platform §3, §5.4, §9.1, §9.2; WP-C07).
//
// SpeechEngine: spoken labels (common.spoken_labels), letter echo and read-aloud with word ranges, on a TextToSpeech
// that is created only when a speech feature is on and speech is first needed. Only TTS engines that are part of the
// system image (ApplicationInfo.FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP) are used, and only voices that need no network
// and are installed. The sound rule of 00 §5.4: automatic speech asks the AutomaticSpeechGate of :core:designsystem
// (KidSounds: the kid mute and common.sounds); speech the child asked for obeys only its own feature flag.
//
// The library manifest declares the one <queries> element the engine list needs (the TTS_SERVICE intent) and nothing
// else: no permission, no component. Contract for the apps and WP-C08: docs/build/README.md §3.7.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.speech"
}

dependencies {
    // FeatureFlags / FeatureKey (the speech flags), AutomaticSpeechGate (the sound rule), DefaultLifecycleObserver,
    // StateFlow and CompositionLocal are part of the public API.
    api(project(":core:features"))
    api(project(":core:designsystem"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.kotlinx.coroutines.core)
    api(libs.androidx.lifecycle.common)
    // Dispatchers.Main (the engine's state lives on the main thread) and ProcessLifecycleOwner (the engine is shut down
    // when the app leaves the foreground). Both already come with :core:parental; no new artifact.
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.process)

    testImplementation(project(":core:testing"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}

// ManifestTest reads the library manifest itself: exactly one <queries> intent (TTS_SERVICE), no permission.
tasks.withType<Test>().configureEach {
    inputs.file("src/main/AndroidManifest.xml").withPropertyName("libraryManifest").withPathSensitivity(PathSensitivity.RELATIVE)
}
