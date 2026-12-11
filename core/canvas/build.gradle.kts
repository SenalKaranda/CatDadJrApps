// :core:canvas — SketchPad's raster canvas (01-catdad-sketchpad §6.1, §6.3, §6.4, §6.11; WP-S01). SketchPad-only in v1.
//
// WP-S01 builds the foundations: the document model (CanvasDocument, LayerStack, Layer, PaperSpec), the tiled raster
// layers (TiledLayer of lazily allocated 256×256 ARGB_8888 tiles, Tile, TilePool, DirtyRegion), the view
// (ViewTransform: canvas↔screen with fit / zoom / pan / rotate; CanvasView, the Compositor composable) and the memory
// budget (CanvasMemoryBudget: device probe → tier → canvas size, layer cap, undo caps). No dependency on :core:ink yet
// (WP-S02a/S02b build it; WP-S03 wires them together). Contract, threading and memory rules: docs/build/README.md §3.9.
//
// Instrumented tests (src/androidTest: the Compositor's frame test) cannot run without a device here: `check` compiles
// and packages them so they never rot. Run them with `./gradlew :core:canvas:connectedDebugAndroidTest`.

plugins {
    alias(libs.plugins.catdad.android.library)
    alias(libs.plugins.catdad.compose)
    alias(libs.plugins.catdad.robolectric)
}

android {
    namespace = "studio.catdad.jr.core.canvas"
    defaultConfig {
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
}

dependencies {
    // Compose types (Modifier, Color, IntRect, Offset, snapshot state) are part of the public API.
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.runtime)
    api(libs.androidx.compose.ui)
    // CanvasView: Spacer (foundation-layout) and the letterbox colour's default, MaterialTheme's surfaceContainer
    // (01 §6.3). Both already on the classpaths of the other core modules; no new artifact.
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)

    // CompiledClassGuardTest: the compiled-class checks of :core:testing (no logging, no DiagLog, no raw window).
    testImplementation(project(":core:testing"))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    // Instrumented tests (compiled and packaged by `check`, run only on a device), as in :core:parental: the same
    // entries in the same order, for the same resolution-order reason (see its build file). ui-test-manifest brings the
    // ComponentActivity the frame test starts; it is merged into the test APK only. No new dependency.
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
    constraints {
        androidTestImplementation(libs.kotlinx.coroutines.test)
    }
}

// The instrumented tests must at least compile and package in CI, where there is no device (as in :core:parental).
tasks.named("check") {
    dependsOn("assembleDebugAndroidTest")
}
