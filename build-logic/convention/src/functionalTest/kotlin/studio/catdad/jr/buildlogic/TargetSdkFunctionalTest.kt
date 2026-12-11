package studio.catdad.jr.buildlogic

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * `manifest.target-sdk` (WP-C07 re-review, NIT 3) as real Gradle builds: every manifest that ships targets the
 * `android-targetSdk` of the version catalog. An app that takes the level from `catdad.android.application` passes;
 * a build file that names another level fails the merged-manifest check; a level changed after that check is caught
 * in the APK and the AAB; a library, whose manifest has no target level, passes; and a build script cannot change the
 * level that the checks compare with.
 *
 * One fixture build holds a module per case and runs once with `--continue`, like [QueriesFunctionalTest].
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TargetSdkFunctionalTest {

    private lateinit var fixture: Fixture
    private lateinit var result: BuildResult

    /** The level the repository's catalog pins, and one that it does not. */
    private val level: Int = catalogTargetSdk()
    private val lower: Int = level - 1

    @BeforeAll
    fun buildFixture() {
        fixture = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "target-sdk"))
        with(fixture) {
            library("lib-ok")
            app("app-ok", dependencies = """implementation(project(":lib-ok"))""", buildExtra = VERSION + LEVEL_PLANTS)
            // A second language: bundletool then writes a configuration split next to the app's APK.
            write("app-ok/src/main/res/values-fr/strings.xml", "<resources><string name=\"app_name\">Fixture</string></resources>")
            // The module's own build file names a level: it overrides the one the convention plugin set.
            app("app-low", buildExtra = "android { defaultConfig { targetSdk = $lower } }")
            // A library whose source manifest names a level: AGP does not keep it (see the library test).
            library("lib-low", """<uses-sdk android:targetSdkVersion="$lower" />""")
            // A manifest transform registered after catdad.security's lowers the level after the merged-manifest check.
            app("app-late", buildExtra = VERSION + lateTarget(from = level, to = lower))
            finish()
        }
        result = fixture.runAndFail("catdadSecurityCheck", "--continue")
    }

    private fun Fixture.library(name: String, manifestContent: String = "") = module(
        name,
        """plugins { id("catdad.android.library") }
        android { namespace = "fixture.${name.replace("-", "")}" }""",
        """<manifest xmlns:android="http://schemas.android.com/apk/res/android">$manifestContent</manifest>""",
    )

    private fun outcome(task: String): TaskOutcome? = result.task(task)?.outcome

    /** The failure message Gradle printed for [module] and [variant]. */
    private fun failure(module: String, variant: String, output: String = result.output): String {
        val header = "CatDad Jr security check FAILED for :$module ($variant)"
        val start = output.indexOf(header)
        assertTrue(start >= 0, "No security failure for :$module ($variant) in the build output:\n$output")
        val end = output.indexOf("Never weaken or bypass this check", start)
        return output.substring(start, if (end < 0) output.length else end)
    }

    private fun assertFails(module: String, variant: String, vararg expected: String): String {
        val task = ":$module:catdadSecurityCheck" + variant.replaceFirstChar { it.uppercaseChar() }
        assertEquals(TaskOutcome.FAILED, outcome(task), task)
        val message = failure(module, variant)
        for (text in expected) assertTrue(text in message, "Expected \"$text\" in:\n$message")
        return message
    }

    private fun assertPasses(module: String, vararg reportLines: String) {
        for (variant in listOf("release", "debug")) {
            val task = ":$module:catdadSecurityCheck" + variant.replaceFirstChar { it.uppercaseChar() }
            assertEquals(TaskOutcome.SUCCESS, outcome(task), task)
            val report = fixture.reportOf(module, variant)
            assertTrue("Result: PASS" in report, report)
            for (line in reportLines) assertTrue(line in report, "Expected \"$line\" in:\n$report")
        }
    }

    private val wrongLevel: String
        get() = "[manifest.target-sdk] <uses-sdk> has android:targetSdkVersion=\"$lower\"; it must be exactly \"$level\"."

    // --- The merged manifest -------------------------------------------------------------------------

    @Test
    fun `an app that takes the level from the catalog passes, and the report names it`() {
        assertPasses("app-ok", "targetSdkVersion: $level")
        assertFalse("uses-sdk" in File(fixture.dir, "app-ok/src/main/AndroidManifest.xml").readText())
        assertTrue("android:targetSdkVersion=\"$level\"" in fixture.verifiedManifestOf("app-ok", "release").readText())
    }

    @Test
    fun `an app whose build file names another target level fails`() {
        for (variant in listOf("release", "debug")) {
            val message = assertFails(
                "app-low", variant,
                wrongLevel,
                "Android filters which other apps an app can see only for apps that target 30 or later",
                "gradle/libs.versions.toml (android-targetSdk = $level)",
                "This cannot be allowlisted.",
                "Spec: 00-shared-platform §2 (targetSdk), §9.2",
            )
            assertEquals(1, Regex("""\[manifest\.target-sdk]""").findAll(message).count(), message)
        }
        assertFalse(fixture.verifiedManifestOf("app-low", "release").exists(), "a failed check must not emit a verified manifest")
    }

    @Test
    fun `a library has no target level and passes`() {
        assertPasses("lib-ok", NO_LEVEL)
    }

    @Test
    fun `a level in a library's source manifest does not reach its merged manifest`() {
        // Measured with the AGP of the catalog: a library has no target level (AGP 9 has no `targetSdk` for one), and
        // the merger writes <uses-sdk> again without the level that the source names. So there is nothing to judge.
        // The rule itself ("a level that is there must be the same") is in TargetSdkAuditTest. If a later AGP keeps
        // the level, the check of :lib-low fails with manifest.target-sdk: that is the rule working, expect it here.
        val source = File(fixture.dir, "lib-low/src/main/AndroidManifest.xml").readText()
        assertTrue("android:targetSdkVersion=\"$lower\"" in source, source)
        assertPasses("lib-low", NO_LEVEL)
        for (variant in listOf("release", "debug")) {
            val merged = fixture.verifiedManifestOf("lib-low", variant).readText()
            assertTrue("<uses-sdk" in merged && "targetSdkVersion" !in merged, merged)
        }
    }

    // --- The final package ---------------------------------------------------------------------------

    @Test
    fun `the level is read in the APK, the AAB and the APKs made from the bundle`() {
        val checks = listOf(
            "catdadPackageCheckDebugApk" to "debug-apk",
            "catdadPackageCheckDebugBundle" to "debug-bundle",
            "catdadPackageCheckDebugUniversalApk" to "debug-universalapk",
            "catdadPackageCheckDebugApksFromBundle" to "debug-apksfrombundle",
        )
        val built = fixture.run(
            ":app-ok:catdadPackageCheckDebugApk", ":app-ok:catdadPackageCheckDebugBundle",
            ":app-ok:packageDebugUniversalApk", ":app-ok:makeApkFromBundleForDebug",
        )
        for ((task, name) in checks) {
            assertEquals(TaskOutcome.SUCCESS, built.task(":app-ok:$task")?.outcome, task)
            val report = File(fixture.dir, "app-ok/build/reports/catdad-security/$name.txt").readText()
            assertTrue("Result: PASS" in report, report)
            assertTrue("targetSdkVersion: $level" in report, "Expected the target level in $name:\n$report")
        }
        // The APK set holds the app's APK and the configuration split of the second language. Every manifest was
        // read: the app's names the level, and the split's <uses-sdk> has the minimum level only, which is what
        // bundletool writes (measured: all 85 configuration splits of :sample's debug APK set).
        val set = File(fixture.dir, "app-ok/build/reports/catdad-security/debug-apksfrombundle.txt").readText()
        val apks = Regex("""(?m)^\[APK (.*)]$""").findAll(set).map { it.groupValues[1] }.toList()
        assertTrue(apks.any { it.endsWith("/base-master.apk") } && apks.any { it.endsWith("/base-fr.apk") }, apks.toString())
        assertEquals(apks.size, Regex("""(?m)^targetSdkVersion: """).findAll(set).count(), set)
        assertEquals(1, set.lines().count { it == "targetSdkVersion: $level" }, set)
        assertEquals(apks.size - 1, set.lines().count { it == NO_LEVEL }, set)
    }

    @Test
    fun `a target level lowered after the merged-manifest check is caught in the APK and the AAB`() {
        // The merged-manifest check ran before the transform and passed.
        assertEquals(TaskOutcome.SUCCESS, outcome(":app-late:catdadSecurityCheckDebug"))
        val built = fixture.runAndFail(":app-late:catdadPackageCheckDebugApk", ":app-late:catdadPackageCheckDebugBundle", "--continue")
        for (task in listOf("catdadPackageCheckDebugApk", "catdadPackageCheckDebugBundle")) {
            assertEquals(TaskOutcome.FAILED, built.task(":app-late:$task")?.outcome, task)
        }
        for (variant in listOf("debug APK", "debug bundle")) {
            val message = failure("app-late", variant, built.output)
            assertTrue(wrongLevel in message, message)
        }
        assertTrue("The package was deleted: app-late-debug.apk" in built.output, built.output)
        assertFalse(File(fixture.dir, "app-late/build/outputs/apk/debug/app-late-debug.apk").exists())
        assertFalse(File(fixture.dir, "app-late/build/outputs/bundle/debug/app-late-debug.aab").exists())
    }

    // --- The level itself ----------------------------------------------------------------------------

    @Test
    fun `a build script cannot change the level that a check compares with`() {
        // Written before the plugin configures the task: the plugin's value replaces it. With the level 1 the check
        // of this app, which targets the catalog level, would fail.
        fixture.run(":app-ok:catdadSecurityCheckDebug", "-Pplant=early-level")
        assertTrue("targetSdkVersion: $level" in fixture.reportOf("app-ok", "debug"))
        // Written after it: the input is locked.
        val check = fixture.runAndFail(":app-ok:catdadSecurityCheckDebug", "-Pplant=check-level", "--dry-run").output
        assertTrue(LOCKED_CHECK.containsMatchIn(check), check)
        val packageCheck = fixture.runAndFail(":app-ok:catdadPackageCheckDebugApk", "-Pplant=package-level", "--dry-run").output
        assertTrue(LOCKED_PACKAGE_CHECK.containsMatchIn(packageCheck), packageCheck)
    }

    private companion object {
        /** `android-targetSdk` of the repository's version catalog, which the fixture build uses too. */
        fun catalogTargetSdk(): Int {
            val catalog = File(checkNotNull(System.getProperty("catdad.repoRoot")), "gradle/libs.versions.toml").readText()
            val match = checkNotNull(Regex("""(?m)^android-targetSdk\s*=\s*"(\d+)"""").find(catalog)) { "gradle/libs.versions.toml has no android-targetSdk" }
            return match.groupValues[1].toInt()
        }

        // bundletool needs a version code.
        const val VERSION = "android { defaultConfig { versionCode = 1; versionName = \"1.0\" } }\n"

        const val NO_LEVEL = "targetSdkVersion: (none; a library or a split takes the level of its app)"

        /**
         * With `-Pplant=…`: a script writes its own level into a check's input. An action that a script registers
         * in its body runs before the plugin configures the task (the plugin registers its tasks later, per
         * variant); one registered in `afterEvaluate` runs after it.
         */
        const val LEVEL_PLANTS = """
            when (providers.gradleProperty("plant").orNull) {
                "early-level" -> tasks.withType<studio.catdad.jr.buildlogic.CatdadSecurityCheckTask>().configureEach { targetSdk.set(1) }
                "check-level" -> afterEvaluate {
                    tasks.withType<studio.catdad.jr.buildlogic.CatdadSecurityCheckTask>().configureEach { targetSdk.set(1) }
                }
                "package-level" -> afterEvaluate {
                    tasks.withType<studio.catdad.jr.buildlogic.CatdadPackageCheckTask>().configureEach { targetSdk.set(1) }
                }
            }
        """

        /** Gradle's refusal to write a locked task input. */
        val LOCKED_CHECK = Regex("""task ':app-ok:catdadSecurityCheck\w+' property 'targetSdk' cannot be changed""")
        val LOCKED_PACKAGE_CHECK = Regex("""task ':app-ok:catdadPackageCheck\w+' property 'targetSdk' cannot be changed""")

        /** Like the late transform of [PackageCheckFunctionalTest]: it runs after the merged-manifest check. */
        fun lateTarget(from: Int, to: Int): String = """
            abstract class LowerTarget : DefaultTask() {
                @get:InputFile abstract val input: RegularFileProperty
                @get:OutputFile abstract val output: RegularFileProperty
                @TaskAction fun run() {
                    val text = input.get().asFile.readText()
                    val lowered = text.replace("android:targetSdkVersion=\"$from\"", "android:targetSdkVersion=\"$to\"")
                    check(lowered != text) { "the merged manifest does not target $from" }
                    output.get().asFile.writeText(lowered)
                }
            }
            androidComponents {
                onVariants { variant ->
                    val task = tasks.register<LowerTarget>("lowerTarget" + variant.name)
                    variant.artifacts.use(task)
                        .wiredWithFiles(LowerTarget::input, LowerTarget::output)
                        .toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
                }
            }
        """
    }
}
