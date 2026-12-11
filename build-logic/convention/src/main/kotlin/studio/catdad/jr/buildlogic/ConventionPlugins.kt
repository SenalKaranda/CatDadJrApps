package studio.catdad.jr.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

/**
 * `catdad.android.application` — an app module (00-shared-platform §3.1).
 *
 * SDK levels from the catalog, Java 17 bytecode, AGP built-in Kotlin, release builds with R8 +
 * resource shrinking and `debuggable = false`, security lints as fatal errors, and the
 * `catdad.security` checks, which are applied here so that no app module can skip them. DataStore's
 * multi-process native library is never packaged (see below).
 */
class AndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("com.android.application")
        target.pluginManager.apply(SecurityConventionPlugin::class.java)
        target.extensions.configure(ApplicationExtension::class.java) {
            target.configureAndroidCommon(this)
            defaultConfig.targetSdk = target.libs.intVersion("android-targetSdk")
            val defaultRules = getDefaultProguardFile("proguard-android-optimize.txt")
            buildTypes.getByName("release") {
                isMinifyEnabled = true
                isShrinkResources = true
                isDebuggable = false
                // The Log-stripping rules (00 §9.3) are added by catdad.security for every variant.
                proguardFiles(defaultRules, "proguard-rules.pro")
            }
            // DataStore 1.3 (00 §2, used by :core:features) brings libdatastore_shared_counter.so. Only
            // MultiProcessDataStoreFactory loads it (androidx.datastore.core.SharedCounter); the apps use the
            // single-process DataStoreFactory, which never does, and 00 §4 accepts no such native library. It is
            // left out of every package, so the package check never sees it. MultiProcessDataStoreFactory would fail
            // on a device ("DataStore failed to load the native library"): it needs a spec first (00 §4).
            packaging.jniLibs.excludes.add(DATASTORE_SHARED_COUNTER)
        }
    }

    private companion object {
        const val DATASTORE_SHARED_COUNTER = "**/libdatastore_shared_counter.so"
    }
}

/**
 * `catdad.android.library` — a `core:*` or feature library module (00-shared-platform §3.1).
 * Same SDK levels, lint and security checks as the application plugin.
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("com.android.library")
        target.pluginManager.apply(SecurityConventionPlugin::class.java)
        target.extensions.configure(LibraryExtension::class.java) {
            target.configureAndroidCommon(this)
            val targetSdk = target.libs.intVersion("android-targetSdk")
            lint.targetSdk = targetSdk
            testOptions.targetSdk = targetSdk
        }
    }
}

/**
 * `catdad.compose` — Compose for an Android module that already applies `catdad.android.application`
 * or `catdad.android.library`: the Compose compiler plugin, the Compose BOM on every classpath, and
 * the shared stability configuration file (`gradle/compose-stability.conf`).
 *
 * It deliberately adds no tooling dependency: `ui-tooling` and `ui-test-manifest` merge exported
 * activities into debug builds, so a module that wants them must also declare
 * `catdadSecurity { exportedComponents.allowInDebuggableBuilds(...) }` (docs/build/README.md).
 */
class ComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
        target.pluginManager.withPlugin("com.android.application") { configure(target) }
        target.pluginManager.withPlugin("com.android.library") { configure(target) }
    }

    private fun configure(project: Project) {
        project.extensions.getByType(CommonExtension::class.java).buildFeatures.compose = true
        val bom = project.dependencies.platform(project.libs.library("androidx-compose-bom"))
        for (configuration in listOf("implementation", "testImplementation", "androidTestImplementation")) {
            project.dependencies.add(configuration, bom)
        }
        val stabilityConfig = project.isolated.rootProject.projectDirectory.file("gradle/compose-stability.conf")
        project.extensions.configure(ComposeCompilerGradlePluginExtension::class.java) {
            stabilityConfigurationFiles.add(stabilityConfig)
        }
    }
}

/**
 * `catdad.jvm.library` — a pure-JVM module such as `:pixelpad:engine` (00-shared-platform §3.1):
 * Kotlin/JVM with Java 17 bytecode and API level, JUnit Platform tests, and the same dependency
 * deny-list as Android modules (`catdad.security`).
 */
class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("org.jetbrains.kotlin.jvm")
        target.pluginManager.apply("java-library")
        target.pluginManager.apply(SecurityConventionPlugin::class.java)
        target.requireCatalogKotlinVersion()
        target.extensions.configure(JavaPluginExtension::class.java) {
            sourceCompatibility = javaVersion
            targetCompatibility = javaVersion
        }
        val release = javaVersion.majorVersion.toInt()
        // No JDK 17 toolchain is required: the build JDK (17+) compiles against the Java 17 API.
        target.tasks.withType(JavaCompile::class.java).configureEach { options.release.set(release) }
        target.tasks.withType(KotlinJvmCompile::class.java).configureEach {
            compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
            compilerOptions.freeCompilerArgs.add("-Xjdk-release=$release")
        }
        target.tasks.withType(Test::class.java).configureEach { useJUnitPlatform() }
    }
}

/**
 * `catdad.serialization` — kotlinx.serialization (00-shared-platform §2: DataStore serializers, document manifests)
 * for a module that already applies `catdad.android.application`, `catdad.android.library` or
 * `catdad.jvm.library`: the Kotlin serialization compiler plugin (its version is the catalog's Kotlin version,
 * pinned by the root build) and `kotlinx-serialization-json`.
 *
 * Generated serializers only: no reflection and no polymorphic class loading from input (00 §8.3). Readers of
 * files we did not just write also need explicit size limits and `ignoreUnknownKeys = true` (00 §8.3).
 */
class SerializationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("org.jetbrains.kotlin.plugin.serialization")
        var added = false
        for (id in listOf("com.android.application", "com.android.library", "org.jetbrains.kotlin.jvm")) {
            target.pluginManager.withPlugin(id) {
                if (!added) {
                    added = true
                    target.dependencies.add("implementation", target.libs.library("kotlinx-serialization-json"))
                }
            }
        }
    }
}

/**
 * `catdad.baselineprofile` — PLACEHOLDER (00-shared-platform §3.1 "Baseline + Startup profile
 * generation wiring").
 *
 * WP-C01 only reserves the plugin id so that module build files can already apply it. It configures
 * nothing: no `androidx.baselineprofile` plugin, no benchmark build types, no profile. The work
 * package that adds the `:<app>:baselineprofile` modules replaces this class. When it does, note
 * that the `nonMinifiedRelease` build type the AndroidX plugin creates is non-debuggable and
 * unminified, so the app module then needs
 * `catdadSecurity { unminifiedBuildTypes.allow("nonMinifiedRelease", reason = "…") }`.
 */
class BaselineProfileConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.logger.warn(
            "catdad.baselineprofile is a placeholder (${target.path}): no baseline profile is generated yet. " +
                "See docs/build/README.md.",
        )
    }
}
