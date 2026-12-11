package studio.catdad.jr.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.GradleException
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.plugin.KotlinBasePlugin

/** The `libs` version catalog (gradle/libs.versions.toml): the single place where versions are pinned. */
internal val Project.libs: VersionCatalog
    get() = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

internal fun VersionCatalog.version(alias: String): String =
    findVersion(alias).orElseThrow { GradleException("gradle/libs.versions.toml has no version \"$alias\"") }.requiredVersion

internal fun VersionCatalog.intVersion(alias: String): Int =
    version(alias).toIntOrNull() ?: throw GradleException("Version \"$alias\" in gradle/libs.versions.toml must be an integer")

internal fun VersionCatalog.library(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { GradleException("gradle/libs.versions.toml has no library \"$alias\"") }

/** Java bytecode level for every module (00-shared-platform §2: JDK 17+ toolchain, Java 17 bytecode). */
internal val javaVersion: JavaVersion = JavaVersion.VERSION_17

/**
 * Settings shared by `catdad.android.application` and `catdad.android.library` (00-shared-platform §2, §3.1).
 * SDK levels come from the version catalog, so they change in one place.
 */
internal fun Project.configureAndroidCommon(android: CommonExtension) {
    val catalog = libs
    android.compileSdk {
        version = release(catalog.intVersion("android-compileSdk")) {
            minorApiLevel = catalog.intVersion("android-compileSdkMinor")
        }
    }
    android.defaultConfig.minSdk = catalog.intVersion("android-minSdk")
    android.compileOptions.sourceCompatibility = javaVersion
    android.compileOptions.targetCompatibility = javaVersion
    // AGP's built-in Kotlin takes its JVM target from compileOptions.targetCompatibility.
    // Lint's security configuration (00 §9.6 check 5) is set and guarded by catdad.security.
    // JVM tests run on the JUnit Platform (Jupiter; JUnit 4 / Robolectric tests through the vintage engine).
    tasks.withType(Test::class.java).configureEach { useJUnitPlatform() }
    requireCatalogKotlinVersion()
}

/**
 * The Kotlin Gradle plugin on the build classpath must be the version pinned in the catalog. AGP's
 * built-in Kotlin would otherwise fall back to its own bundled default, which is older.
 */
internal fun Project.requireCatalogKotlinVersion() {
    val expected = libs.version("kotlin")
    plugins.withType(KotlinBasePlugin::class.java).configureEach {
        if (pluginVersion != expected) {
            throw GradleException(
                "Kotlin Gradle plugin $pluginVersion is on the build classpath, but gradle/libs.versions.toml pins " +
                    "kotlin = $expected. Keep the Kotlin plugins in the root build.gradle.kts `plugins { }` block " +
                    "(apply false) so that the catalog version wins (00-shared-platform §2).",
            )
        }
    }
}
