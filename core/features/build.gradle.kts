// :core:features — the parent feature-toggle framework (00-shared-platform §5, §6.7 item 2; WP-C03).
//
// FeatureKey / FeatureRegistry / CommonFeatures, the persisted FeatureFlagsStore (DataStore file
// datastore/features.pb, JSON through kotlinx.serialization), the Compose API (LocalFeatures, FeatureGate,
// featureTag) and the parent-panel Features section. Test fakes and flag-matrix helpers live in :core:testing.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.serialization)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.features"
}

dependencies {
    // Compose and coroutine types are part of the public API (FeatureFlags, LocalFeatures, FeatureGate).
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    api(libs.kotlinx.coroutines.core)

    // datastore-core, not datastore: no Okio on the runtime classpath (gradle/libs.versions.toml).
    implementation(libs.androidx.datastore.core)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
