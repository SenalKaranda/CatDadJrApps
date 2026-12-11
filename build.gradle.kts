// CatDad Jr — root build file (00-shared-platform §3).
//
// Every third-party Gradle plugin is declared here once, with `apply false`, so that:
//   * each plugin is loaded exactly once (one class loader for the whole build), and
//   * its version comes from gradle/libs.versions.toml and nowhere else.
// Modules never apply these directly for Android/Kotlin setup: they apply the `catdad.*` convention
// plugins from build-logic/, which also apply the build-failing security checks (00 §3.1, §9.6).
//
// Declaring a Kotlin plugin here is also what pins the Kotlin Gradle plugin used by AGP's built-in
// Kotlin support to the catalog version (AGP 9.5 would otherwise default to 2.2.10).

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.androidx.room3) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false

    // Convention plugins from build-logic/ (loaded once here, applied per module).
    alias(libs.plugins.catdad.android.application) apply false
    alias(libs.plugins.catdad.android.library) apply false
    alias(libs.plugins.catdad.compose) apply false
    alias(libs.plugins.catdad.jvm.library) apply false
    alias(libs.plugins.catdad.robolectric) apply false
    alias(libs.plugins.catdad.serialization) apply false
    alias(libs.plugins.catdad.baselineprofile) apply false
    alias(libs.plugins.catdad.security) apply false
    // Module guard (WP-C01 review H3): every code module must apply catdad.security.
    alias(libs.plugins.catdad.root)
}
