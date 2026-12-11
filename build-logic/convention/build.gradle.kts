import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// CatDad Jr build logic: convention plugins + the catdad.security checks (00-shared-platform §3.1, §9.6).
// Only AGP, Kotlin and the Compose compiler plugin are referenced, and only through their public APIs
// (compileOnly): the real plugin implementations come from the root build's `plugins { }` block.

plugins {
    `kotlin-dsl`
}

group = "studio.catdad.jr.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
    // The class-file reader and the constant-argument check (pure JVM): one source for the build logic, whose
    // catdadGuardCheck task runs it on every app variant, and for :core:testing, which compiles the same folder.
    sourceSets.named("main") {
        kotlin.srcDir("../classguard/src/main/kotlin")
    }
}

// The plugin implementations that TestKit builds need next to the convention plugins. They are NOT on
// the compile classpath: build logic must compile against the public AGP API only.
val functionalTestPluginClasspath: Configuration = configurations.create("functionalTestPluginClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    compileOnly(libs.android.gradle.api)
    compileOnly(libs.kotlin.gradle.plugin)
    compileOnly(libs.kotlin.compose.gradle.plugin)

    add(functionalTestPluginClasspath.name, libs.android.gradle.plugin)
    add(functionalTestPluginClasspath.name, libs.kotlin.gradle.plugin)
    add(functionalTestPluginClasspath.name, libs.kotlin.compose.gradle.plugin)
}

val repoRoot: File = rootDir.parentFile

testing {
    suites {
        // Unit tests of the pure-Kotlin auditors (no Gradle, no Android SDK).
        getByName<JvmTestSuite>("test") {
            useJUnitJupiter(libs.versions.junit.jupiter)
            targets.all {
                testTask.configure {
                    // The templates are test fixtures: they must always pass the checks they document.
                    inputs.dir(repoRoot.resolve("templates")).withPropertyName("templates").withPathSensitivity(PathSensitivity.RELATIVE)
                    // TemplatesTest compares :sample's copies with the templates, so a change to a copy
                    // must run the tests again.
                    inputs.files(
                        listOf(
                            "proguard-rules.pro",
                            "src/main/AndroidManifest.xml",
                            "src/main/res/xml/data_extraction_rules.xml",
                            "src/main/res/xml/file_paths.xml",
                            "src/test/kotlin/studio/catdad/jr/sample/AppGuardsTest.kt",
                        ).map { repoRoot.resolve("sample/$it") },
                    ).withPropertyName("sampleTemplateCopies").withPathSensitivity(PathSensitivity.RELATIVE)
                    // And where :sample keeps its parent sections (the `parent` sub-package the guard test checks).
                    inputs.dir(repoRoot.resolve("sample/src/main/kotlin")).withPropertyName("sampleSources").withPathSensitivity(PathSensitivity.RELATIVE)
                    systemProperty("catdad.repoRoot", repoRoot.path)
                }
            }
        }

        // TestKit: real Gradle builds with planted violations (00 §13, WP-C01 acceptance).
        register<JvmTestSuite>("functionalTest") {
            useJUnitJupiter(libs.versions.junit.jupiter)
            dependencies {
                implementation(gradleTestKit())
            }
            targets.all {
                testTask.configure {
                    shouldRunAfter(tasks.named("test"))
                    inputs.dir(repoRoot.resolve("templates")).withPropertyName("templates").withPathSensitivity(PathSensitivity.RELATIVE)
                    inputs.file(repoRoot.resolve("gradle/libs.versions.toml")).withPropertyName("versionCatalog").withPathSensitivity(PathSensitivity.NONE)
                    systemProperty("catdad.repoRoot", repoRoot.path)
                    // Keep TestKit's Gradle user home inside the repository's build directory.
                    systemProperty("catdad.testKitDir", layout.buildDirectory.dir("testkit").get().asFile.path)
                    systemProperty("catdad.fixtureDir", layout.buildDirectory.dir("functionalTest-fixtures").get().asFile.path)
                    maxParallelForks = 1
                }
            }
        }
    }
}

gradlePlugin {
    testSourceSets(sourceSets["functionalTest"])
    plugins {
        register("androidApplication") {
            id = "catdad.android.application"
            implementationClass = "studio.catdad.jr.buildlogic.AndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "catdad.android.library"
            implementationClass = "studio.catdad.jr.buildlogic.AndroidLibraryConventionPlugin"
        }
        register("compose") {
            id = "catdad.compose"
            implementationClass = "studio.catdad.jr.buildlogic.ComposeConventionPlugin"
        }
        register("jvmLibrary") {
            id = "catdad.jvm.library"
            implementationClass = "studio.catdad.jr.buildlogic.JvmLibraryConventionPlugin"
        }
        register("robolectric") {
            id = "catdad.robolectric"
            implementationClass = "studio.catdad.jr.buildlogic.RobolectricConventionPlugin"
        }
        register("serialization") {
            id = "catdad.serialization"
            implementationClass = "studio.catdad.jr.buildlogic.SerializationConventionPlugin"
        }
        register("baselineProfile") {
            id = "catdad.baselineprofile"
            implementationClass = "studio.catdad.jr.buildlogic.BaselineProfileConventionPlugin"
        }
        register("security") {
            id = "catdad.security"
            implementationClass = "studio.catdad.jr.buildlogic.SecurityConventionPlugin"
        }
        register("root") {
            id = "catdad.root"
            implementationClass = "studio.catdad.jr.buildlogic.RootGuardPlugin"
        }
    }
}

tasks.pluginUnderTestMetadata {
    pluginClasspath.from(functionalTestPluginClasspath)
}

tasks.check {
    dependsOn(testing.suites.named("functionalTest"))
}

tasks.validatePlugins {
    enableStricterValidation = true
    failOnWarning = true
}
