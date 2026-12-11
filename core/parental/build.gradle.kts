// :core:parental — the parent PIN gate (00-shared-platform §6.1–§6.6; WP-C02).
//
// The PIN scheme (PBKDF2-HMAC-SHA256 600,000 + an Android Keystore HMAC "pepper"), the store parental.pb in
// noBackupFilesDir/datastore/ (never backed up), the lockout that survives process death, clock changes and reboots,
// the recovery code, the parent session, the per-action gates (ParentGate, ShareGate, ImportGate), the PIN pad and the
// first-run screens, and the FLAG_SECURE window wrappers. Contract for other work packages: docs/build/README.md §3.5.
//
// Instrumented tests (src/androidTest) cannot run without a device here: `check` compiles them (and packages their
// APK) so they never rot. Run them on a device with `./gradlew :core:parental:connectedDebugAndroidTest`.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.serialization)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.parental"
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    // ShareGate / ImportGate (implemented here), AppBrand and the parent theme, Compose and coroutine types are part of
    // the public API. :core:designsystem brings :core:features, Compose, Material 3 and lifecycle-common with it.
    api(project(":core:storage"))
    api(project(":core:designsystem"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material3)
    api(libs.kotlinx.coroutines.core)
    api(libs.androidx.lifecycle.common)

    // parental.pb. datastore-core, not datastore: no Okio (catalog note).
    implementation(libs.androidx.datastore.core)
    // ProcessLifecycleOwner: the parent session ends when the app goes to the background (00 §6.5).
    implementation(libs.androidx.lifecycle.process)
    // LocalActivity (the activity window's FLAG_SECURE, its onStop) and BackHandler.
    implementation(libs.androidx.activity.compose)

    constraints {
        // androidx.activity 1.13.0 (from :core:storage and activity-compose) asks for core-ktx 1.18.0; nothing else on
        // this module's classpaths names core-ktx. Align it with the catalog version every other module uses (and that
        // gradle/verification-metadata.xml verifies) instead of resolving the older one. Adds no dependency.
        implementation(libs.androidx.core.ktx)
    }

    testImplementation(project(":core:testing"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Screenshot tests: the Roborazzi library only, as in :core:designsystem (docs/build/README.md §3.4).
    testImplementation(libs.roborazzi)

    // Instrumented tests (compiled by `check`, run only on a device). ui-test-manifest brings the exported
    // ComponentActivity that createComposeRule() starts: it is merged into the test APK only, never into this
    // library's manifest or an app's.
    // Resolution order, not new dependencies (both are already in the test APK at these versions): Compose UI is
    // reached before activity-compose's edge to runtime-saveable 1.7.0, and coroutines-test is pinned to the
    // catalog's version before ui-test-junit4's edge to 1.9.0. Otherwise Gradle selects those older versions first
    // and fetches their metadata, which gradle/verification-metadata.xml rightly does not list.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
    constraints {
        androidTestImplementation(libs.kotlinx.coroutines.test)
    }
}

// The instrumented tests must at least compile and package in CI, where there is no device (WP-C02).
tasks.named("check") {
    dependsOn("assembleDebugAndroidTest")
}

// Screenshot tests, as in :core:designsystem: -Pcatdad.screenshots=verify (default) | record | compare | off. The
// property and the reference images are inputs of the unit tests, so changing either runs them again.
val screenshotMode: String = providers.gradleProperty("catdad.screenshots").orElse("verify").get()
require(screenshotMode in setOf("verify", "record", "compare", "off")) {
    "catdad.screenshots must be verify, record, compare or off, not \"$screenshotMode\""
}

tasks.withType<Test>().configureEach {
    // Roborazzi reads these itself (RoborazziOptions / roborazziSystemPropertyTaskType).
    systemProperty("roborazzi.test.record", (screenshotMode == "record").toString())
    systemProperty("roborazzi.test.verify", (screenshotMode == "verify").toString())
    systemProperty("roborazzi.test.compare", (screenshotMode == "compare").toString())
    systemProperty("catdad.screenshots", screenshotMode)
    inputs.dir("src/test/screenshots").withPropertyName("screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
    // SourceGuardTest reads the main sources.
    inputs.dir("src/main/kotlin").withPropertyName("mainSources").withPathSensitivity(PathSensitivity.RELATIVE)
    if (screenshotMode == "record") outputs.upToDateWhen { false }
    // The window watch's Robolectric shadow (src/test/…/testing/WindowWatch.kt) is no test class, and JUnit must not
    // look for tests in it: it extends Robolectric's shadow of WindowManagerGlobal, whose methods name hidden platform
    // types that only Robolectric's sandbox has (discovery stops with NoClassDefFoundError: android/view/IWindowSession).
    // Robolectric loads it by name (robolectric.properties); the UI fixture fails if it is not installed.
    exclude("**/testing/WindowWatchShadow.class")
}
