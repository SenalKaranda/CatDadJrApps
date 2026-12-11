// :core:parentarea — the parent area's shared scaffold and the first-run flow (00-shared-platform §6.2, §6.7; WP-C08).
//
// The adult settings screen every app shows behind the PIN (the nine sections of 00 §6.7, with slots for the app's
// Creations section, its own settings and its feature previews), and the first run (§6.2: "Read PIN keys aloud", the
// PIN and the recovery code from :core:parental, the age band, the app's own step). Contract: docs/build/README.md §3.8.
//
// Why its own module and not :core:parental: the scaffold shows the diagnostics viewer (:core:diagnostics) and the
// speech hint (:core:speech), and :core:diagnostics already depends on :core:parental (its viewer opens parental's
// secure windows and asks its gate). Inside :core:parental the scaffold would close that circle. It also keeps the
// PIN module small: nothing here can start a parent session or read parental.pb; it only uses the public API.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.parentarea"
}

dependencies {
    // ParentalControls, FeatureFlags, LookStore, SpeechEngine, Diagnostics, AppBrand and the licence types are part of
    // the public API. :core:parental brings :core:storage, :core:designsystem, :core:features, Compose and Material 3.
    api(project(":core:parental"))
    api(project(":core:diagnostics"))
    api(project(":core:speech"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    // BackHandler (predictive back, 00 §2.1) and LocalActivity.
    implementation(libs.androidx.activity.compose)

    constraints {
        // As in :core:parental: androidx.activity 1.13.0 asks for core-ktx 1.18.0, and nothing else on this module's
        // classpaths names core-ktx. Align it with the catalog version every other module uses (and that
        // gradle/verification-metadata.xml verifies). Adds no dependency.
        implementation(libs.androidx.core.ktx)
    }

    testImplementation(project(":core:testing"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}

tasks.withType<Test>().configureEach {
    // SourceGuardTest reads the main sources.
    inputs.dir("src/main/kotlin").withPropertyName("mainSources").withPathSensitivity(PathSensitivity.RELATIVE)
}
