// :sample — the WP-C01 proof app (00-shared-platform §13): a minimal Compose app built from the
// files in templates/app/. `assembleRelease` passes every catdad.security check, and its merged
// manifest contains all three known-safe AndroidX entries of 00 §9.2.
// WP-C03 adds the feature toggles: every common flag plus `sample.stickers` (needs `common.sounds`),
// a gated button and a gated gesture, and the flag-matrix test of :core:testing.
// WP-C04 adds :core:storage: its FileProvider declaration merges with the template's identical one, and
// the merged manifest still passes every catdad.security check.
// WP-C06 adds :core:diagnostics: the crash handler and exit capture are installed at startup, and the
// release build proves its consumer R8 rules (Log.v/d/i and every DiagLog call stripped).
// WP-C07 adds :core:speech for its manifest only: the merged manifest gains exactly the TTS_SERVICE <queries> entry
// (no permission, no component) and still passes every catdad.security check. The sample never speaks.
// WP-C08 puts it on the app shell (:core:app): the first run before any kid UI, the parent area with a fake
// "Creations" section, a second flag of its own, and a share button behind the parent's share gate.
// It is not one of the four products and is never published.

plugins {
    alias(libs.plugins.catdad.android.application)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.sample"

    defaultConfig {
        applicationId = "studio.catdad.jr.sample"
        versionCode = 1
        versionName = "0.1.0"
    }
}

catdadSecurity {
    // ui-tooling (debugImplementation below) merges an exported PreviewActivity into debug builds.
    // It is not on the 00 §9.2 known-safe list, so the exception is declared here, for debuggable
    // builds only. Release builds do not contain the activity and would reject it.
    exportedComponents.allowInDebuggableBuilds(
        "androidx.compose.ui.tooling.PreviewActivity",
        reason = "Compose @Preview rendering; debugImplementation only (docs/build/README.md)",
    )
}

dependencies {
    // The app shell (WP-C08): composition root, activity base, first run, the parent area. It brings every other
    // core module; the ones this module names in its own code are listed too.
    implementation(project(":core:app"))
    implementation(project(":core:parentarea"))
    implementation(project(":core:parental"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:features"))
    implementation(project(":core:storage"))
    implementation(project(":core:diagnostics"))
    implementation(project(":core:speech"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.profileinstaller)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(project(":core:testing"))
    // The end-to-end tests say where the process lifecycle is when a step fails (SampleShell.describe).
    testImplementation(libs.androidx.lifecycle.process)
}
