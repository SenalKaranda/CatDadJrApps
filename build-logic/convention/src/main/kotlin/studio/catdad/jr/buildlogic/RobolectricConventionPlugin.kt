package studio.catdad.jr.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.Test
import org.gradle.process.CommandLineArgumentProvider
import java.io.File

/**
 * `catdad.robolectric` — JVM tests with Robolectric (Compose UI tests included), fully offline
 * (WP-C03; 00-shared-platform §10.1). Apply it on top of `catdad.android.application` or
 * `catdad.android.library`.
 *
 * Robolectric runs every test on an instrumented Android framework jar (`android-all-instrumented`). Left alone, it
 * downloads that jar from Maven Central while the tests run: outside Gradle, outside dependency verification
 * (00 §9.5). This plugin makes that impossible:
 *  - The jar is an ordinary Gradle dependency (configuration [SDK_CONFIGURATION]), pinned in the catalog
 *    (`robolectric-androidAll`) and verified by `gradle/verification-metadata.xml` like every other artifact.
 *  - Every unit-test task runs Robolectric offline (`robolectric.offline=true`), with `robolectric.dependency.dir`
 *    pointing at the directory of that verified jar. Robolectric's `LocalDependencyResolver` then only looks there.
 *  - Robolectric's network resolver (`org.robolectric:plugins-maven-dependency-resolver`) is excluded from every
 *    configuration of the module, so it is never resolved and is not in the verification metadata. A test task that
 *    somehow lost the two properties fails instead of downloading.
 *  - Robolectric runs a test on the module's target SDK unless `@Config(sdk = …)` says otherwise. The catalog's
 *    `robolectric-sdk` must therefore equal `android-targetSdk` (checked here), so the default always finds the
 *    jar. A test that asks for another SDK fails with "Unable to locate dependency: …android-all-instrumented-…"
 *    instead of downloading it: add that SDK's jar here first. The SDK 36 and 37 jars need Java 21 or newer to run.
 *
 * It also adds the JUnit 4 stack that Robolectric and the Compose test rules need (JUnit 4 tests run on the JUnit
 * Platform through the vintage engine), Robolectric itself, and, in Compose library modules, `ui-test-manifest` for
 * the unit tests only: its exported test activity is merged into the library's unit-test manifest, which never
 * ships, and not into any variant that the security checks audit. App modules run their unit tests on the app's
 * own merged manifest; their Compose tests register that activity with `RobolectricComposeHost` from
 * `:core:testing`, so no APK ever contains it.
 *
 * Unit tests include the Android resources (`isIncludeAndroidResources`), so `stringResource` works in tests.
 */
class RobolectricConventionPlugin : Plugin<Project> {

    override fun apply(target: Project) {
        var configured = false
        for (id in ANDROID_PLUGINS) {
            target.pluginManager.withPlugin(id) {
                if (!configured) {
                    configured = true
                    configure(target, isLibrary = id == LIBRARY_PLUGIN)
                }
            }
        }
        target.afterEvaluate {
            if (!configured) {
                throw GradleException(
                    "catdad.robolectric (${target.path}) needs an Android module: apply catdad.android.application or " +
                        "catdad.android.library first (docs/build/README.md).",
                )
            }
        }
    }

    private fun configure(project: Project, isLibrary: Boolean) {
        val catalog = project.libs
        val android = project.extensions.getByType(CommonExtension::class.java)
        android.testOptions.unitTests.isIncludeAndroidResources = true

        val dependencies = project.dependencies
        dependencies.add(TEST_IMPLEMENTATION, dependencies.platform(catalog.library("junit-bom")))
        dependencies.add(TEST_IMPLEMENTATION, catalog.library("junit4"))
        dependencies.add(TEST_IMPLEMENTATION, catalog.library("robolectric"))
        dependencies.add(TEST_RUNTIME_ONLY, catalog.library("junit-vintage-engine"))
        dependencies.add(TEST_RUNTIME_ONLY, catalog.library("junit-platform-launcher"))
        if (isLibrary) {
            project.pluginManager.withPlugin(COMPOSE_COMPILER_PLUGIN) {
                // ComponentActivity for createComposeRule(); merged into the library's unit-test manifest only.
                // App modules run unit tests on the app's own manifest, where it is not merged: they register the
                // activity with RobolectricComposeHost (:core:testing) instead of shipping it in the debug APK.
                dependencies.add(TEST_IMPLEMENTATION, catalog.library("androidx-compose-ui-test-manifest"))
            }
        }

        // Robolectric's downloader is never resolved in this module, by any configuration: not for the unit tests
        // (defence in depth for the offline mode) and not for a compile classpath (:core:testing compiles against
        // Robolectric). So it is not in gradle/verification-metadata.xml either, and strict verification refuses it
        // anywhere it might still turn up.
        project.configurations.configureEach {
            exclude(mapOf("group" to ROBOLECTRIC_GROUP, "module" to ROBOLECTRIC_NETWORK_RESOLVER))
        }

        // The SDK jar, resolved and verified by Gradle. Not transitive: the jar is self-contained.
        val sdk = project.configurations.create(SDK_CONFIGURATION) {
            description = "The android-all-instrumented jar that Robolectric runs the unit tests on (offline; WP-C03)."
            isCanBeConsumed = false
            isCanBeResolved = true
            isTransitive = false
        }
        dependencies.add(sdk.name, catalog.library("robolectric-android-all-instrumented"))
        val sdkLevel = catalog.intVersion("robolectric-sdk")
        val sdkVersion = catalog.version("robolectric-androidAll")
        val targetSdk = catalog.intVersion("android-targetSdk")
        if (sdkLevel != targetSdk) {
            throw GradleException(
                "catdad.robolectric (${project.path}): robolectric-sdk = $sdkLevel but android-targetSdk = $targetSdk in " +
                    "gradle/libs.versions.toml. Robolectric runs tests on the target SDK, and only the jar for " +
                    "robolectric-sdk is available offline: update robolectric-sdk and robolectric-androidAll together " +
                    "(the version comes from Robolectric's DefaultSdkProvider), then the verification metadata.",
            )
        }

        project.tasks.withType(Test::class.java).configureEach {
            systemProperty(OFFLINE_PROPERTY, "true")
            val arguments = project.objects.newInstance(RobolectricOfflineArguments::class.java)
            arguments.sdkJars.from(sdk)
            arguments.expectedJarName.set("$ANDROID_ALL_MODULE-$sdkVersion.jar")
            jvmArgumentProviders.add(arguments)
        }
        project.logger.info("catdad.robolectric: ${project.path} runs Robolectric offline on SDK $sdkLevel ($sdkVersion).")
    }

    internal companion object {
        const val SDK_CONFIGURATION = "catdadRobolectricSdk"
        const val OFFLINE_PROPERTY = "robolectric.offline"
        const val DEPENDENCY_DIR_PROPERTY = "robolectric.dependency.dir"
        const val ROBOLECTRIC_GROUP = "org.robolectric"
        const val ROBOLECTRIC_NETWORK_RESOLVER = "plugins-maven-dependency-resolver"
        const val ANDROID_ALL_MODULE = "android-all-instrumented"
        private const val TEST_IMPLEMENTATION = "testImplementation"
        private const val TEST_RUNTIME_ONLY = "testRuntimeOnly"
        private const val COMPOSE_COMPILER_PLUGIN = "org.jetbrains.kotlin.plugin.compose"
        private const val LIBRARY_PLUGIN = "com.android.library"
        private val ANDROID_PLUGINS = listOf("com.android.application", LIBRARY_PLUGIN)
    }
}

/**
 * `-Drobolectric.dependency.dir=<directory of the verified SDK jar>` for a unit-test task. Robolectric's
 * `LocalDependencyResolver` looks for `<artifactId>-<version>.jar` in that directory, which is exactly the name of
 * the file in Gradle's cache, so the jar is used where Gradle verified it, without a copy.
 */
abstract class RobolectricOfflineArguments : CommandLineArgumentProvider {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val sdkJars: ConfigurableFileCollection

    @get:Input
    abstract val expectedJarName: Property<String>

    override fun asArguments(): Iterable<String> {
        val jars = sdkJars.files.toList()
        val expected = expectedJarName.get()
        val jar: File = jars.singleOrNull()
            ?: throw GradleException("catdad.robolectric: expected exactly one Robolectric SDK jar, got $jars.")
        if (jar.name != expected) {
            throw GradleException(
                "catdad.robolectric: the Robolectric SDK jar is ${jar.name}, but Robolectric looks for $expected in offline " +
                    "mode. Check robolectric-androidAll in gradle/libs.versions.toml.",
            )
        }
        return listOf("-D${RobolectricConventionPlugin.DEPENDENCY_DIR_PROPERTY}=${jar.parentFile.absolutePath}")
    }
}
