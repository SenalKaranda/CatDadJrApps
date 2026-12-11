// :core:app — the app shell every CatDad Jr app's single activity uses (00-shared-platform §4, §2.1; WP-C08).
//
// The composition root (one of everything per process, created in the order the module contracts require), the
// activity base (edge-to-edge, no autofill, the hardware Call / Camera / Search / Assist, voice and media keys consumed) and the root composable
// that decides what is on screen: the first run while no PIN is set, the parent area while a parent session runs, the
// app's kid UI otherwise. Contract: docs/build/README.md §3.8.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.app"
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    // The root hands out every service (flags, look, sounds, speech, parental controls, storage, diagnostics), and
    // the activity base is a ComponentActivity: all part of the public API.
    api(project(":core:parentarea"))
    api(project(":core:storage"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.kotlinx.coroutines.core)
    api(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    // ProcessLifecycleOwner: only to take the speech engine off it again when a test ends the root.
    implementation(libs.androidx.lifecycle.process)

    constraints {
        // As in :core:parental: align core-ktx with the catalog version (activity 1.13.0 asks for 1.18.0).
        implementation(libs.androidx.core.ktx)
    }

    testImplementation(project(":core:testing"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)

    // Instrumented tests (compiled and packaged by `check`, run only on a device), as in :core:parental: the same
    // entries in the same order, for the same resolution-order reason (see its build file), without ui-test-manifest
    // (the test APK's own manifest declares the activity these tests start). No new dependency.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    constraints {
        androidTestImplementation(libs.kotlinx.coroutines.test)
    }
}

// The instrumented tests must at least compile and package in CI, where there is no device (as in :core:parental).
tasks.named("check") {
    dependsOn("assembleDebugAndroidTest")
}

tasks.withType<Test>().configureEach {
    inputs.dir("src/main/kotlin").withPropertyName("mainSources").withPathSensitivity(PathSensitivity.RELATIVE)
}
