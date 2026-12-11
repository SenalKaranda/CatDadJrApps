// :core:designsystem — "Playful Expressive" (00-shared-platform §7; WP-C05).
//
// The Material 3 Expressive theme (brand + kid colour schemes, typography with the bundled-font slot, shapes, motion
// levels), the UI-size system, the kid component kit, sounds (SoundPool) + mute + haptics, the Cat Dad Studios About
// screen, the licences screen and the privacy statement. Experimental Material 3 Expressive APIs stay inside this
// module (00 §2).
//
// Screenshot tests (Roborazzi, JVM, offline): every unit-test run VERIFIES the committed reference images in
// src/test/screenshots/. Record new ones with
//     ./gradlew :core:designsystem:testDebugUnitTest -Pcatdad.screenshots=record
// Generated sources (colour schemes, sound clips) are checked against their generators on every run; rewrite them with
//     ./gradlew :core:designsystem:testDebugUnitTest -Pcatdad.regenerate=true
// Details: docs/build/README.md §3.4.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.serialization)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.designsystem"
}

dependencies {
    // Feature flags (common.sounds, common.haptics, common.calm_motion, …) and Compose / Material 3 types are part of
    // the public API.
    api(project(":core:features"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material3)
    api(libs.kotlinx.coroutines.core)
    // DefaultLifecycleObserver: KidSounds releases its SoundPool in onStop / onDestroy.
    api(libs.androidx.lifecycle.common)

    // look.pb (theme, UI size, left-handed layout, kid mute). datastore-core, not datastore: no Okio (catalog note).
    implementation(libs.androidx.datastore.core)
    // LocalLifecycleOwner / repeatOnLifecycle: animations pause in onStop (00 §7.5).
    implementation(libs.androidx.lifecycle.runtime.compose)

    testImplementation(project(":core:testing"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Screenshot tests: the Roborazzi library only (its Gradle plugin is not an approved plugin, WP-C01).
    testImplementation(libs.roborazzi)
}

// -Pcatdad.screenshots=verify (default) | record | compare | off, and -Pcatdad.regenerate=true. Both are inputs of the
// unit tests, so changing one runs them again.
val screenshotMode: String = providers.gradleProperty("catdad.screenshots").orElse("verify").get()
require(screenshotMode in setOf("verify", "record", "compare", "off")) {
    "catdad.screenshots must be verify, record, compare or off, not \"$screenshotMode\""
}
val regenerate: Boolean = providers.gradleProperty("catdad.regenerate").orElse("false").get().toBoolean()

tasks.withType<Test>().configureEach {
    // Roborazzi reads these itself (RoborazziOptions / roborazziSystemPropertyTaskType).
    systemProperty("roborazzi.test.record", (screenshotMode == "record").toString())
    systemProperty("roborazzi.test.verify", (screenshotMode == "verify").toString())
    systemProperty("roborazzi.test.compare", (screenshotMode == "compare").toString())
    systemProperty("catdad.screenshots", screenshotMode)
    systemProperty("catdad.regenerate", regenerate.toString())
    // Reference images, generated sources and clips are read (and, when recording, written) by the tests.
    inputs.dir("src/test/screenshots").withPropertyName("screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/main/res/raw").withPropertyName("clips").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file("src/main/kotlin/studio/catdad/jr/core/designsystem/theme/GeneratedTonalSchemes.kt")
        .withPropertyName("generatedSchemes").withPathSensitivity(PathSensitivity.RELATIVE)
    if (screenshotMode == "record" || regenerate) outputs.upToDateWhen { false }
}
