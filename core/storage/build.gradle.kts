// :core:storage — files, documents and the app's exits for creations (00-shared-platform §8, §9.2–§9.4; WP-C04).
//
// Atomic files with a verified `.bak`, the quarantine store, the hardened ZIP reader and deterministic writer, the
// versioned document container (manifest.json), the safe image decoder, Save to Photos (MediaStore), share through
// FileProvider (declared in this library's manifest) and the Photo Picker import. Every app's untrusted-input
// boundary: nothing here throws on user content, and errors carry codes, never content.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.serialization)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.storage"
}

dependencies {
    // Coroutine, Activity-result (Photo Picker contract) and Lifecycle types are part of the public API.
    api(libs.kotlinx.coroutines.core)
    api(libs.androidx.activity)
    api(libs.androidx.lifecycle.common)

    // FileProvider (androidx.core.content.FileProvider).
    implementation(libs.androidx.core.ktx)

    testImplementation(libs.kotlinx.coroutines.test)
}

// FileProviderDeclarationTest checks that this library's <provider> and file_paths.xml match the app template's
// (an app's copy and this one must merge into one element): the template files are inputs of the unit tests.
val appTemplate = files(
    "../../templates/app/src/main/AndroidManifest.xml",
    "../../templates/app/src/main/res/xml/file_paths.xml",
)
tasks.withType<Test>().configureEach {
    inputs.files(appTemplate).withPropertyName("appTemplate").withPathSensitivity(PathSensitivity.RELATIVE)
}
