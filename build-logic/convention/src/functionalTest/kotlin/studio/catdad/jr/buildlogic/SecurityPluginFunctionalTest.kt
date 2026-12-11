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
 * WP-C01 acceptance (00-shared-platform §13) as real Gradle builds: planting `INTERNET`, an exported
 * receiver, an okhttp dependency, or backup rules without the `parental.pb` exclusion each fails the
 * build with a clear message; the known-safe AndroidX entries pass.
 *
 * One fixture build holds a module per case and runs once with `--continue`; the tests then look at
 * the outcome and the message of each module.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityPluginFunctionalTest {

    private lateinit var fixture: Fixture
    private lateinit var result: BuildResult

    @BeforeAll
    fun buildFixture() {
        fixture = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "security"))
        with(fixture) {
            // --- passes -------------------------------------------------------------------------
            app("good")
            app(
                "allowed",
                manifest = templateManifest
                    .insertBeforeApplication("""<uses-permission android:name="android.permission.VIBRATE" />""")
                    .insertIntoApplication(
                        """<activity android:name=".HomeActivity" android:exported="true">
                            <intent-filter>
                                <action android:name="android.intent.action.MAIN" />
                                <category android:name="android.intent.category.HOME" />
                                <category android:name="android.intent.category.DEFAULT" />
                            </intent-filter>
                        </activity>""",
                    ),
                buildExtra = """
                    catdadSecurity {
                        permissions.allow("android.permission.VIBRATE", reason = "fixture spec §1: haptics")
                        exportedComponents.allow("fixture.allowed.HomeActivity", reason = "fixture spec §2: HOME activity")
                    }
                """,
            )
            module("lib-good", """plugins { id("catdad.android.library") }
                android { namespace = "fixture.libgood" }""", "<manifest />")
            module("jvm-good", """plugins { id("catdad.jvm.library") }""")

            // --- the four acceptance plants ----------------------------------------------------
            app(
                "plant-internet",
                manifest = templateManifest.insertBeforeApplication("""<uses-permission android:name="android.permission.INTERNET" />"""),
            )
            app(
                "plant-receiver",
                manifest = templateManifest.insertIntoApplication("""<receiver android:name=".PlantedReceiver" android:exported="true" />"""),
            )
            app("plant-okhttp", dependencies = """implementation("com.squareup.okhttp3:okhttp:4.12.0")""")
            app(
                "plant-backup",
                backupRules = templateBackupRules.replace("""<exclude domain="file" path="datastore/parental.pb" />""", ""),
            )

            // --- further plants ----------------------------------------------------------------
            app("plant-emoji", manifest = templateManifest.replace(EMOJI_REMOVAL, ""))
            // A dependency ships rules with a more specific qualifier: on API 36+ they would win over the app's.
            stubAar(
                "fixture.vendor:shadowlib:1.0",
                namespace = "fixture.vendor.shadowlib",
                manifest = """<manifest xmlns:android="http://schemas.android.com/apk/res/android" />""",
                resources = mapOf(
                    "xml-v36/data_extraction_rules.xml" to
                        templateBackupRules.replace("""<exclude domain="file" path="datastore/parental.pb" />""", ""),
                ),
            )
            app("plant-shadow", dependencies = """implementation("fixture.vendor:shadowlib:1.0")""")
            app(
                "plant-filepaths",
                filePaths = templateFilePaths.replace("</paths>", """<files-path name="all" path="." /></paths>"""),
            )
            // (AGP itself refuses isShrinkResources without isMinifyEnabled, so both are switched off.)
            app(
                "plant-nominify",
                buildExtra = """android { buildTypes { getByName("release") { isMinifyEnabled = false; isShrinkResources = false } } }""",
            )
            app("plant-debuggable", buildExtra = """android { buildTypes { getByName("release") { isDebuggable = true } } }""")
            app(
                "plant-unused",
                buildExtra = """catdadSecurity { permissions.allow("android.permission.VIBRATE", reason = "no longer used") }""",
            )
            app("plant-dontoptimize")
            write("plant-dontoptimize/proguard-rules.pro", "-dontoptimize\n")
            module("lib-receiver", """plugins { id("catdad.android.library") }
                android { namespace = "fixture.libreceiver" }""",
                """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
                    <application><receiver android:name=".LibReceiver" android:exported="true" /></application>
                </manifest>""",
            )
            module("jvm-okhttp", """plugins { id("catdad.jvm.library") }
                dependencies { implementation("com.squareup.okhttp3:okhttp:4.12.0") }""")
            finish()
        }
        result = fixture.runAndFail("catdadSecurityCheck", "--continue")
    }

    private fun outcome(task: String): TaskOutcome? = result.task(task)?.outcome

    /** The failure message Gradle printed for [module] and [variant]. */
    private fun failure(module: String, variant: String): String {
        val header = "CatDad Jr security check FAILED for :$module ($variant)"
        val start = result.output.indexOf(header)
        assertTrue(start >= 0, "No security failure for :$module ($variant) in the build output:\n${result.output}")
        val end = result.output.indexOf("Never weaken or bypass this check", start)
        return result.output.substring(start, if (end < 0) result.output.length else end)
    }

    private fun assertFails(module: String, variant: String, vararg expected: String): String {
        val task = ":$module:catdadSecurityCheck" + variant.replaceFirstChar { it.uppercaseChar() }
        assertEquals(TaskOutcome.FAILED, outcome(task), task)
        val message = failure(module, variant)
        for (text in expected) assertTrue(text in message, "Expected \"$text\" in:\n$message")
        return message
    }

    // --- Known-safe entries pass ---------------------------------------------------------------------

    @Test
    fun `template app with the known-safe AndroidX entries passes in every variant`() {
        assertEquals(TaskOutcome.SUCCESS, outcome(":good:catdadSecurityCheckRelease"))
        assertEquals(TaskOutcome.SUCCESS, outcome(":good:catdadSecurityCheckDebug"))
        val report = fixture.reportOf("good", "release")
        assertTrue("Result: PASS" in report, report)
        assertTrue("fixture.good.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION  [known-safe §9.2: signature-level" in report, report)
        assertTrue("androidx.startup.InitializationProvider exported=false  [known-safe §9.2]" in report, report)
        assertTrue("ProfileInstallReceiver exported=true permission=android.permission.DUMP  [known-safe §9.2: DUMP guard present]" in report, report)
        // The template's tools:node="remove" took the emoji2 initializer out of the merged manifest.
        assertFalse("EmojiCompatInitializer" in report, report)
        assertTrue("<cloud-backup> includes=[file:creations, file:datastore, database:.] excludes=[file:datastore/parental.pb]" in report, report)
    }

    @Test
    fun `a passing check hands the unchanged manifest on to packaging`() {
        val verified = fixture.verifiedManifestOf("good", "release")
        val merged = File(verified.parentFile.parentFile, "processReleaseMainManifest/AndroidManifest.xml")
        assertTrue(verified.isFile && merged.isFile)
        assertEquals(merged.readText(), verified.readText())
    }

    @Test
    fun `allowlisted permission and exported component pass and are reported`() {
        assertEquals(TaskOutcome.SUCCESS, outcome(":allowed:catdadSecurityCheckRelease"))
        val report = fixture.reportOf("allowed", "release")
        assertTrue("uses-permission android.permission.VIBRATE  [allowlisted: fixture spec §1: haptics]" in report, report)
        assertTrue("fixture.allowed.HomeActivity exported=true  [allowlisted: fixture spec §2: HOME activity]" in report, report)
    }

    @Test
    fun `library and JVM modules pass`() {
        assertEquals(TaskOutcome.SUCCESS, outcome(":lib-good:catdadSecurityCheckRelease"))
        assertEquals(TaskOutcome.SUCCESS, outcome(":jvm-good:catdadSecurityCheckJvm"))
    }

    // --- The four acceptance plants ------------------------------------------------------------------

    @Test
    fun `planted INTERNET permission fails the build`() {
        for (variant in listOf("release", "debug")) {
            assertFails(
                "plant-internet", variant,
                "[manifest.forbidden-permission] Forbidden permission in the merged manifest: android.permission.INTERNET",
                "CatDad Jr apps are fully offline",
                "Spec: 00-shared-platform §9.1, §9.6(1)",
            )
        }
        assertFalse(fixture.verifiedManifestOf("plant-internet", "release").exists(), "a failed check must not emit a verified manifest")
    }

    @Test
    fun `planted exported receiver fails the build`() {
        assertFails(
            "plant-receiver", "release",
            "[manifest.exported-component] Exported component in the merged manifest: <receiver> fixture.plantreceiver.PlantedReceiver",
            "Spec: 00-shared-platform §9.2, §9.6(2)",
        )
    }

    @Test
    fun `planted okhttp dependency fails the build`() {
        assertFails(
            "plant-okhttp", "release",
            "[dependency.denied] Forbidden dependency on the runtime classpath: com.squareup.okhttp3:okhttp:4.12.0 - OkHttp (network client)",
            "project ':plant-okhttp' -> com.squareup.okhttp3:okhttp:4.12.0",
            "Spec: 00-shared-platform §9.6(3)",
        )
        assertFails("jvm-okhttp", "jvm", "[dependency.denied] Forbidden dependency on the runtime classpath: com.squareup.okhttp3:okhttp:4.12.0")
    }

    @Test
    fun `backup rules without the parental_pb exclusion fail the build`() {
        val message = assertFails(
            "plant-backup", "release",
            "[backup.pin-not-excluded] res/xml/data_extraction_rules.xml: <cloud-backup> does not exclude parental.pb.",
            "[backup.pin-not-excluded] res/xml/data_extraction_rules.xml: <device-transfer> does not exclude parental.pb.",
            "Spec: 00-shared-platform §6.6, §8.8, §9.6(4)",
        )
        assertTrue("backup.pin-reachable" in message, message)
    }

    // --- Further plants ------------------------------------------------------------------------------

    @Test
    fun `surviving EmojiCompatInitializer fails the build`() {
        assertFails("plant-emoji", "release", "[manifest.emoji-compat-initializer]", "tools:node=\"remove\"")
    }

    @Test
    fun `backup rules shipped by a dependency are audited too`() {
        val message = assertFails("plant-shadow", "release", "[backup.pin-not-excluded]", "xml-v36/data_extraction_rules.xml (from a dependency")
        assertFalse("[backup.pin-not-excluded] res/xml/data_extraction_rules.xml" in message, "the module's own rules are fine:\n$message")
    }

    @Test
    fun `wider FileProvider paths fail the build`() {
        assertFails("plant-filepaths", "release", "[fileprovider.path] res/xml/file_paths.xml exposes <files-path path=\".\"/>", "Spec: 00-shared-platform §8.6")
    }

    @Test
    fun `release without R8 fails, debug is not affected`() {
        assertFails("plant-nominify", "release", "[r8.minify-disabled]", "isMinifyEnabled=false")
        assertEquals(TaskOutcome.SUCCESS, outcome(":plant-nominify:catdadSecurityCheckDebug"))
    }

    @Test
    fun `debuggable release fails the build`() {
        assertFails("plant-debuggable", "release", "[manifest.release-debuggable]")
    }

    @Test
    fun `dontoptimize in module rules fails the build`() {
        assertFails("plant-dontoptimize", "release", "[r8.forbidden-directive] proguard-rules.pro line 1: -dontoptimize")
    }

    @Test
    fun `unused allowlist entry fails the build`() {
        assertFails("plant-unused", "release", "[allowlist.unused]", "permissions.allow(\"android.permission.VIBRATE\"")
    }

    @Test
    fun `exported receiver in a library module fails the build`() {
        assertFails("lib-receiver", "release", "[manifest.exported-component]", "<receiver> fixture.libreceiver.LibReceiver")
    }

    // --- The check cannot be bypassed ----------------------------------------------------------------

    @Test
    fun `packaging tasks cannot run without the check`() {
        // processReleaseManifest is AGP's next step after the merged manifest; nobody asked for the check.
        val packaging = fixture.runAndFail(":plant-internet:processReleaseManifest")
        assertEquals(TaskOutcome.FAILED, packaging.task(":plant-internet:catdadSecurityCheckRelease")?.outcome)
        assertEquals(null, packaging.task(":plant-internet:processReleaseManifest"))
        assertTrue("android.permission.INTERNET" in packaging.output)
    }

    @Test
    fun `excluding a check that the build needs fails the build`() {
        // Without this guard, packaging would reuse the manifest that an earlier build verified.
        val app = fixture.runAndFail(":good:processReleaseManifest", "-x", ":good:catdadSecurityCheckRelease")
        assertTrue("a security check was excluded from the build (-x)" in app.output, app.output)
        assertTrue(":good:catdadSecurityCheckRelease is excluded, but :good:" in app.output, app.output)
        assertEquals(null, app.task(":good:processReleaseManifest"))

        val jvm = fixture.runAndFail(":jvm-good:jar", "-x", "catdadSecurityCheckJvm")
        assertTrue(":jvm-good:catdadSecurityCheckJvm is excluded, but :jvm-good:jar needs its result." in jvm.output, jvm.output)

        // Excluding a check that no scheduled task needs is not a bypass.
        fixture.run(":good:catdadSecurityCheckDebug", "-x", ":good:catdadSecurityCheckRelease")
    }

    @Test
    fun `check tasks work with the configuration cache`() {
        val arguments = arrayOf(":good:catdadSecurityCheckRelease", ":jvm-good:catdadSecurityCheckJvm", ":good:catdadSecurityReport")
        fixture.run(*arguments)
        val second = fixture.run(*arguments)
        assertTrue("Reusing configuration cache." in second.output, second.output)
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":good:catdadSecurityCheckRelease")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, second.task(":good:catdadSecurityReport")?.outcome)
        assertTrue("CatDad Jr security report for :good (release, application module)" in second.output, second.output)
    }

    private fun String.insertBeforeApplication(element: String): String {
        assertTrue("    <application" in this)
        return replaceFirst("    <application", "    $element\n\n    <application")
    }

    private fun String.insertIntoApplication(element: String): String {
        assertTrue("    </application>" in this)
        return replaceFirst("    </application>", "        $element\n    </application>")
    }

    private companion object {
        val EMOJI_REMOVAL = Regex("""<meta-data\s+android:name="androidx\.emoji2\.text\.EmojiCompatInitializer"\s+tools:node="remove" />""")
    }
}
