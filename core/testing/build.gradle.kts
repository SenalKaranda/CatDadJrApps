// :core:testing — test support for every module (00-shared-platform §3, §5.2 rule 7, §10.1; WP-C03):
// FakeFeatureFlags and the flag-matrix helpers; and the compiled-class check of 00 §9.3 that every module calling
// DiagLog or DiagnosticsEvent.define runs (DiagnosticsCallGuard, WP-C06; docs/build/README.md §3.6). It reads class
// files itself and depends on no module for it.
//
// Consume it ONLY from test configurations:
//     testImplementation(project(":core:testing"))          // Robolectric (JVM) tests
//     androidTestImplementation(project(":core:testing"))   // instrumented tests
// Its main source set holds test code (JUnit rules, Compose test APIs); it must never be on an app's runtime
// classpath.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.testing"
    // The class-file reader and the constant-argument check are one source for two builds: the build logic compiles
    // the same folder, and catdad.security runs the check on every app variant (docs/build/README.md §3.6).
    sourceSets.getByName("main").kotlin.srcDir(rootProject.file("build-logic/classguard/src/main/kotlin"))
}

dependencies {
    api(project(":core:features"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.ui.test.junit4)
    api(libs.kotlinx.coroutines.core)

    // A fresh ViewModelStore for every flag-matrix run, so screens with ViewModels start clean each time.
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // TestProcessLifecycle: the registry behind ProcessLifecycleOwner, which nothing drives in a Robolectric test.
    implementation(libs.androidx.lifecycle.process)
    // RobolectricComposeHost only. Never on a runtime classpath: catdad.robolectric adds Robolectric to unit tests.
    compileOnly(libs.robolectric)

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.foundation)
    testImplementation(libs.androidx.compose.material3)
}
