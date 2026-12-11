// :core:diagnostics — the local crash and exit log, the parent's diagnostics viewer and the crash-loop detector
// (00-shared-platform §9.3, §6.7 item 9; WP-C06).
//
// What is recorded (00 §9.3, binding): for an uncaught exception, the class names and stack frames of the exception
// and of its cause / suppressed chain, nothing else (no message, no toString(), no field, no thread name); for each
// process exit that ApplicationExitInfo reports, its reason, status, importance and timestamp only. The log stays on
// the device (filesDir/diagnostics/, outside every backup include of templates/app, at most 256 KB) and leaves it only
// when the parent copies it to the clipboard. The crash-loop state is in noBackupFilesDir/crashloop/.
// Contract for other work packages: docs/build/README.md §3.6.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.serialization)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.diagnostics"
    defaultConfig {
        // 00 §9.3: R8 strips Log.v/d/i and every DiagLog call from the release build of every app that uses this module.
        consumerProguardFiles("consumer-rules.pro")
    }
}

dependencies {
    // The viewer opens its windows through :core:parental's secure wrappers and asks its ParentGate; AtomicFiles, the
    // QuarantineStore, Compose and coroutine types are part of the public API. :core:parental brings :core:storage,
    // :core:designsystem, Compose and Material 3 with it.
    api(project(":core:parental"))
    api(project(":core:storage"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    constraints {
        // As in :core:parental: androidx.activity 1.13.0 (through :core:parental and :core:storage) asks for core-ktx
        // 1.18.0, and nothing else on this module's classpaths names core-ktx. Align it with the catalog version every
        // other module uses (and that gradle/verification-metadata.xml verifies). Adds no dependency.
        implementation(libs.androidx.core.ktx)
    }

    testImplementation(project(":core:testing"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}

// Inputs of the guard tests: SourceGuardTest reads the main sources, LoggingPolicyTest the consumer rules, and
// BackupRulesTest the app template's backup rules (the log must stay outside every include).
val guardedFiles = files("consumer-rules.pro", "../../templates/app/src/main/res/xml/data_extraction_rules.xml")

tasks.withType<Test>().configureEach {
    inputs.dir("src/main/kotlin").withPropertyName("mainSources").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(guardedFiles).withPropertyName("guardedFiles").withPathSensitivity(PathSensitivity.RELATIVE)
    // The window watch's Robolectric shadow (src/test/…/testing/WindowWatch.kt, as in :core:parental) is no test class:
    // it extends Robolectric's shadow of WindowManagerGlobal, whose methods name hidden platform types that only
    // Robolectric's sandbox has. Robolectric loads it by name (robolectric.properties); the UI fixture fails without it.
    exclude("**/testing/WindowWatchShadow.class")
}
