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
 * `<queries>` (package visibility) is default deny in the merged manifest of every app and library variant and in the
 * final APK and AAB: 00-shared-platform §9.2 as amended on 2026-12-09 (WP-C07 security review, MEDIUM 2). As real
 * Gradle builds: the text-to-speech engine query that `:core:speech` declares passes, in the library and in the app
 * that merges it; a planted `<package>`, `<provider>` or foreign `<intent>` query fails, and so does a query that a
 * library module or a third-party AAR merges into an app; an entry on the module's `catdadSecurity { queries }`
 * allowlist passes and is reported.
 *
 * One fixture build holds a module per case and runs once with `--continue`, like [SecurityPluginFunctionalTest].
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class QueriesFunctionalTest {

    private lateinit var fixture: Fixture
    private lateinit var result: BuildResult

    @BeforeAll
    fun buildFixture() {
        fixture = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "queries"))
        with(fixture) {
            // --- passes -------------------------------------------------------------------------
            // What :core:speech declares, and an app that merges it (the graph of :sample).
            library("lib-speech", queries(TTS))
            app("app-clean", dependencies = """implementation(project(":lib-speech"))""", buildExtra = BAD_FORM_PLANT)
            app("app-none")
            // One entry of each kind, each on the allowlist.
            app(
                "app-allowed",
                manifest = templateManifest.insertBeforeApplication(queries(TTS, OTHER_PACKAGE, DOCUMENTS_PROVIDER, LAUNCHER_INTENT, WEB_INTENT)),
                buildExtra = VERSION + """
                    catdadSecurity {
                        queries.allow("package com.example.other", reason = "fixture spec §3: the sibling app")
                        queries.allow("provider com.example.documents", reason = "fixture spec §3: documents")
                        queries.allow(
                            "intent action=android.intent.action.MAIN category=android.intent.category.LAUNCHER",
                            reason = "fixture spec §3: launchable apps",
                        )
                        queries.allow(
                            "intent action=android.intent.action.VIEW category=android.intent.category.BROWSABLE scheme=https host=example.com",
                            reason = "fixture spec §3: the browser",
                        )
                    }
                """,
            )
            // A library module that may query one package, and an app whose spec allows the same.
            library("lib-allowed", queries(LIBRARY_PACKAGE), buildExtra = ALLOW_LIBRARY_PACKAGE)
            app("app-merged-allowed", dependencies = """implementation(project(":lib-allowed"))""", buildExtra = ALLOW_LIBRARY_PACKAGE)

            // --- plants -------------------------------------------------------------------------
            app("plant-package", manifest = templateManifest.insertBeforeApplication(queries(OTHER_PACKAGE)))
            app("plant-provider", manifest = templateManifest.insertBeforeApplication(queries(DOCUMENTS_PROVIDER)))
            app("plant-intent", manifest = templateManifest.insertBeforeApplication(queries(TTS, LAUNCHER_INTENT)))
            // Merged from a library module that is itself allowed to declare it: the app is not.
            app("plant-merged", dependencies = """implementation(project(":lib-allowed"))""")
            // A library module is checked on its own, too.
            library("lib-plant", queries(OTHER_PACKAGE))
            // Merged from a third-party library.
            stubAar(
                "fixture.vendor:querylib:1.0",
                namespace = "fixture.vendor.querylib",
                manifest = """<manifest xmlns:android="http://schemas.android.com/apk/res/android">${queries(VENDOR_PACKAGE)}</manifest>""",
            )
            app("plant-aar", dependencies = """implementation("fixture.vendor:querylib:1.0")""")
            // More than the audit accepts (a path does not change the query): no allowlist entry helps.
            app(
                "plant-malformed",
                manifest = templateManifest.insertBeforeApplication(
                    queries("""<intent><action android:name="android.intent.action.VIEW" /><data android:scheme="https" android:pathPrefix="/a" /></intent>"""),
                ),
                buildExtra = """catdadSecurity { queries.allow("intent action=android.intent.action.VIEW scheme=https", reason = "we really want it") }""",
            )
            app("plant-unused", buildExtra = """catdadSecurity { queries.allow("package com.example.unused", reason = "no longer used") }""")
            // A manifest transform registered after catdad.security's adds a query after the merged-manifest check.
            app("pkg-query", buildExtra = VERSION + LATE_QUERY)
            finish()
        }
        result = fixture.runAndFail("catdadSecurityCheck", "--continue")
    }

    private fun Fixture.library(name: String, manifestContent: String, buildExtra: String = "") = module(
        name,
        """plugins { id("catdad.android.library") }
        android { namespace = "fixture.${name.replace("-", "")}" }
        $buildExtra""",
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

    // --- The clean case ------------------------------------------------------------------------------

    @Test
    fun `the text-to-speech query passes in the library that declares it and in the app that merges it`() {
        assertPasses("lib-speech", "queries:", TTS_LINE)
        assertPasses("app-clean", "queries:", TTS_LINE)
        // The app's manifest has no <queries>: the entry came from the library module.
        assertFalse("<queries" in File(fixture.dir, "app-clean/src/main/AndroidManifest.xml").readText())
        assertTrue("android.intent.action.TTS_SERVICE" in fixture.verifiedManifestOf("app-clean", "release").readText())
    }

    @Test
    fun `an app without queries says so`() {
        assertPasses("app-none", "queries: (none)")
    }

    // --- Default deny --------------------------------------------------------------------------------

    @Test
    fun `a planted package query fails the build`() {
        for (variant in listOf("release", "debug")) {
            assertFails(
                "plant-package", variant,
                "[manifest.unlisted-query] Package-visibility query not allowed for this module: package com.example.other",
                "makes other apps on the child's device visible to this app",
                """catdadSecurity { queries.allow("package com.example.other", reason = "<spec section>") }""",
                "Spec: 00-shared-platform §9.2",
            )
        }
        assertFalse(fixture.verifiedManifestOf("plant-package", "release").exists(), "a failed check must not emit a verified manifest")
    }

    @Test
    fun `a planted provider query fails the build`() {
        assertFails(
            "plant-provider", "release",
            "[manifest.unlisted-query] Package-visibility query not allowed for this module: provider com.example.documents",
            """queries.allow("provider com.example.documents", reason = "<spec section>")""",
        )
    }

    @Test
    fun `a planted foreign intent query fails the build, the text-to-speech query next to it does not`() {
        val message = assertFails(
            "plant-intent", "release",
            "[manifest.unlisted-query] Package-visibility query not allowed for this module: " +
                "intent action=android.intent.action.MAIN category=android.intent.category.LAUNCHER",
        )
        assertFalse("TTS_SERVICE" in message, message)
        assertEquals(1, Regex("""\[manifest\.unlisted-query]""").findAll(message).count(), message)
    }

    @Test
    fun `a query merged from a library module fails in the app`() {
        // The library may declare it (its own allowlist) ...
        assertPasses("lib-allowed", "  - package com.example.fromlib  [allowlisted: fixture spec §4: the companion app]")
        // ... but it lands in the manifest of every app that uses the library, and this app's spec does not list it.
        assertFalse("<queries" in File(fixture.dir, "plant-merged/src/main/AndroidManifest.xml").readText())
        for (variant in listOf("release", "debug")) {
            assertFails(
                "plant-merged", variant,
                "[manifest.unlisted-query] Package-visibility query not allowed for this module: package com.example.fromlib",
                "a library's entry is removed with tools:node=\"remove\"",
            )
        }
        // An app whose spec lists it allows it too, and passes.
        assertPasses("app-merged-allowed", "  - package com.example.fromlib  [allowlisted: fixture spec §4: the companion app]")
    }

    @Test
    fun `a query in a library module fails the library's own check`() {
        for (variant in listOf("release", "debug")) {
            assertFails("lib-plant", variant, "[manifest.unlisted-query] Package-visibility query not allowed for this module: package com.example.other")
        }
    }

    @Test
    fun `a query merged from a third-party library fails the build`() {
        assertFails(
            "plant-aar", "release",
            "[manifest.unlisted-query] Package-visibility query not allowed for this module: package com.example.vendorapp",
        )
    }

    // --- The allowlist -------------------------------------------------------------------------------

    @Test
    fun `allowlisted queries pass and are reported`() {
        assertPasses("app-allowed", "queries:", TTS_LINE, *ALLOWED_LINES)
    }

    @Test
    fun `an entry that the audit cannot read exactly fails, whatever the allowlist says`() {
        val message = assertFails(
            "plant-malformed", "release",
            "[manifest.malformed-query] A <queries> entry that the audit cannot judge: intent action=android.intent.action.VIEW scheme=https " +
                "(<data> has android:pathPrefix, which the audit does not accept on a <queries> entry).",
            "This cannot be allowlisted.",
        )
        // The allowlist entry that names it was not used.
        assertTrue("[allowlist.unused]" in message, message)
    }

    @Test
    fun `an unused queries allowlist entry fails the build`() {
        assertFails("plant-unused", "release", "[allowlist.unused]", "queries.allow(\"package com.example.unused\"")
    }

    @Test
    fun `an allowlist entry that is not in the printed form is refused when the build is configured`() {
        fixture.run("help")
        val output = fixture.runAndFail("help", "-Pplant=bad-form").output
        assertTrue("catdadSecurity { queries.allow(\"com.example.other\", …) }: this can never be allowlisted." in output, output)
        assertTrue("A queries entry must be written the way the failure message and the security report print it" in output, output)
    }

    // --- The final package ---------------------------------------------------------------------------

    @Test
    fun `allowlisted queries read the same in the APK and the AAB`() {
        val built = fixture.run(":app-allowed:catdadPackageCheckDebugApk", ":app-allowed:catdadPackageCheckDebugBundle")
        assertEquals(TaskOutcome.SUCCESS, built.task(":app-allowed:catdadPackageCheckDebugApk")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, built.task(":app-allowed:catdadPackageCheckDebugBundle")?.outcome)
        for (name in listOf("debug-apk", "debug-bundle")) {
            val report = File(fixture.dir, "app-allowed/build/reports/catdad-security/$name.txt").readText()
            assertTrue("Result: PASS" in report, report)
            for (line in listOf(TTS_LINE, *ALLOWED_LINES)) assertTrue(line in report, "Expected \"$line\" in $name:\n$report")
        }
    }

    @Test
    fun `a query added after the merged-manifest check is caught in the APK and the AAB`() {
        // The merged-manifest check ran before the transform and passed.
        assertEquals(TaskOutcome.SUCCESS, outcome(":pkg-query:catdadSecurityCheckDebug"))
        val built = fixture.runAndFail(":pkg-query:catdadPackageCheckDebugApk", ":pkg-query:catdadPackageCheckDebugBundle", "--continue")
        for (task in listOf("catdadPackageCheckDebugApk", "catdadPackageCheckDebugBundle")) {
            assertEquals(TaskOutcome.FAILED, built.task(":pkg-query:$task")?.outcome, task)
        }
        for (variant in listOf("debug APK", "debug bundle")) {
            val message = failure("pkg-query", variant, built.output)
            assertTrue("[manifest.unlisted-query] Package-visibility query not allowed for this module: package com.example.late" in message, message)
        }
        assertTrue("The package was deleted: pkg-query-debug.apk" in built.output, built.output)
        assertFalse(File(fixture.dir, "pkg-query/build/outputs/apk/debug/pkg-query-debug.apk").exists())
        assertFalse(File(fixture.dir, "pkg-query/build/outputs/bundle/debug/pkg-query-debug.aab").exists())
    }

    private fun String.insertBeforeApplication(element: String): String {
        assertTrue("    <application" in this)
        return replaceFirst("    <application", "    $element\n\n    <application")
    }

    private companion object {
        fun queries(vararg entries: String): String = "<queries>${entries.joinToString("")}</queries>"

        /** The entry of core/speech/src/main/AndroidManifest.xml. */
        const val TTS = """<intent><action android:name="android.intent.action.TTS_SERVICE" /></intent>"""
        const val OTHER_PACKAGE = """<package android:name="com.example.other" />"""
        const val LIBRARY_PACKAGE = """<package android:name="com.example.fromlib" />"""
        const val VENDOR_PACKAGE = """<package android:name="com.example.vendorapp" />"""
        const val DOCUMENTS_PROVIDER = """<provider android:authorities="com.example.documents" />"""
        const val LAUNCHER_INTENT =
            """<intent><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.LAUNCHER" /></intent>"""
        const val WEB_INTENT = """<intent><action android:name="android.intent.action.VIEW" />""" +
            """<category android:name="android.intent.category.BROWSABLE" /><data android:scheme="https" android:host="example.com" /></intent>"""

        const val TTS_LINE = "  - intent action=android.intent.action.TTS_SERVICE  [known-safe §9.2: text-to-speech engines, from :core:speech]"
        val ALLOWED_LINES = arrayOf(
            "  - package com.example.other  [allowlisted: fixture spec §3: the sibling app]",
            "  - provider com.example.documents  [allowlisted: fixture spec §3: documents]",
            "  - intent action=android.intent.action.MAIN category=android.intent.category.LAUNCHER  [allowlisted: fixture spec §3: launchable apps]",
            "  - intent action=android.intent.action.VIEW category=android.intent.category.BROWSABLE scheme=https host=example.com" +
                "  [allowlisted: fixture spec §3: the browser]",
        )

        const val ALLOW_LIBRARY_PACKAGE =
            """catdadSecurity { queries.allow("package com.example.fromlib", reason = "fixture spec §4: the companion app") }"""

        /** With `-Pplant=bad-form`: an entry that names the package, not the entry as the audit prints it. */
        const val BAD_FORM_PLANT = """
            if (providers.gradleProperty("plant").orNull == "bad-form") {
                catdadSecurity { queries.allow("com.example.other", reason = "fixture spec §3") }
            }
        """

        // bundletool needs a version code.
        const val VERSION = "android { defaultConfig { versionCode = 1; versionName = \"1.0\" } }\n"

        /** Like the late transform of [PackageCheckFunctionalTest]: it runs after the merged-manifest check. */
        val LATE_QUERY = """
            abstract class AddQuery : DefaultTask() {
                @get:InputFile abstract val input: RegularFileProperty
                @get:OutputFile abstract val output: RegularFileProperty
                @TaskAction fun run() {
                    val text = input.get().asFile.readText()
                    output.get().asFile.writeText(
                        text.replaceFirst("<application", "<queries><package android:name=\"com.example.late\" /></queries>\n    <application"),
                    )
                }
            }
            androidComponents {
                onVariants { variant ->
                    val task = tasks.register<AddQuery>("addQuery" + variant.name)
                    variant.artifacts.use(task)
                        .wiredWithFiles(AddQuery::input, AddQuery::output)
                        .toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
                }
            }
        """
    }
}
