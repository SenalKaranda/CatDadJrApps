package studio.catdad.jr.buildlogic

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * WP-C01-fix2: the R8 rules of every source R8 reads are audited. Before the fix, the consumer rules of this
 * repository's own library modules (AGP's `android-filtered-proguard-rules` on the runtime classpath) were never
 * read, the audit knew five directives only, and nothing looked at what R8 really used. Every plant below passed
 * the checks then; each must fail them now, with a message that names the rule.
 *
 * Set A plants each rule in a fixture library's `consumer-rules.pro`; set B puts the same rule in a file outside
 * the module that the library's consumer rules pull in with `-include`. The library's own check reads them and fails
 * (it runs first: an app's check and R8 need the library's audited artifacts). The app's check reads what R8 reads,
 * the library's exported and filtered consumer rules: `lib-export` changes them after its own check passed, and its
 * app's check fails. AGP refuses global options (`-include`, `-dontobfuscate`, …) in a module's consumer rules by
 * default (`android.r8.globalOptionsInConsumerRules.disallowed`); the check must not depend on that, so this fixture
 * switches it off, as any build could.
 *
 * The post-R8 check (`catdadR8Check<Variant>`) reads R8's printed configuration: what R8 used, from every source,
 * including the rules that the pre-R8 check cannot see (generated from the module's own classes).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class R8RulesFunctionalTest {

    private lateinit var fixture: Fixture
    private lateinit var result: BuildResult

    @BeforeAll
    fun buildFixture() {
        fixture = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "r8rules"))
        with(fixture) {
            File(dir, "gradle.properties").appendText("\nandroid.r8.globalOptionsInConsumerRules.disallowed=false\n")
            library("lib-clean", CLEAN_RULES)
            app("app-clean", dependencies = """implementation(project(":lib-clean"))""")
            for ((name, rules) in PLANTS) {
                library("lib-$name", rules)
                val external = write("external/$name.pro", rules)
                library("lib-inc-$name", "-include ${external.invariantSeparatorsPath}\n")
            }
            // Clean consumer rules, but the exported copy (what R8 reads) gets the Window rule after the export.
            library("lib-export", CLEAN_RULES, buildExtra = APPEND_AFTER_EXPORT)
            app("app-export", dependencies = """implementation(project(":lib-export"))""")
            // A third-party AAR whose consumer rules make a non-AndroidX class's calls disappear.
            stubAar(
                "fixture.vendor:tracker:1.0",
                namespace = "fixture.vendor.tracker",
                manifest = MINIMAL_MANIFEST,
                rootEntries = mapOf("proguard.txt" to "-assumenosideeffects class fixture.vendor.Tracker {\n    public static void track(...);\n}\n".toByteArray()),
            )
            app("app-aar-assume", dependencies = """implementation("fixture.vendor:tracker:1.0")""")
            // An AndroidX rule on the allowlist passes, from any archive.
            stubAar(
                "androidx.fake:rules:1.0",
                namespace = "androidx.fake.rules",
                manifest = MINIMAL_MANIFEST,
                rootEntries = mapOf("proguard.txt" to "-assumenosideeffects class androidx.startup.StartupLogger { public static <methods>; }\n".toByteArray()),
            )
            app("app-aar-androidx", dependencies = """implementation("androidx.fake:rules:1.0")""")
            // Post-R8 only: rules generated from the module's own classes, which the pre-R8 check cannot read.
            app("gen-rules", buildExtra = GENERATED_RULES)
            app("r8-no-config", buildExtra = DELETE_CONFIGURATION)
            finish()
        }
        result = fixture.runAny("catdadSecurityCheck", "--continue")
    }

    private fun Fixture.library(name: String, consumerRules: String, buildExtra: String = "") {
        module(
            name,
            """plugins { id("catdad.android.library") }
            android {
                namespace = "fixture.${name.replace("-", "")}"
                defaultConfig { consumerProguardFiles("consumer-rules.pro") }
            }
            $buildExtra""",
            "<manifest />",
        )
        write("$name/consumer-rules.pro", consumerRules)
    }

    private fun outcome(task: String): TaskOutcome? = result.task(task)?.outcome

    private fun failure(output: String, header: String): String {
        val start = output.indexOf(header)
        assertTrue(start >= 0, "No \"$header\" in the build output:\n$output")
        val end = output.indexOf("Never weaken or bypass this check", start)
        return output.substring(start, if (end < 0) output.length else end)
    }

    private fun assertFails(module: String, vararg expected: String): String {
        val task = ":$module:catdadSecurityCheckRelease"
        assertEquals(TaskOutcome.FAILED, outcome(task), "$task must fail")
        val message = failure(result.output, "CatDad Jr security check FAILED for :$module (release)")
        for (text in expected) assertTrue(text in message, "Expected \"$text\" in:\n$message")
        return message
    }

    @Test
    fun `clean consumer rules of a module are read and pass`() {
        assertEquals(TaskOutcome.SUCCESS, outcome(":app-clean:catdadSecurityCheckRelease"))
        assertEquals(TaskOutcome.SUCCESS, outcome(":lib-clean:catdadSecurityCheckRelease"))
        val report = fixture.reportOf("app-clean", "release")
        assertTrue("consumer rules of project :lib-clean" in report, report)
        assertTrue("Result: PASS" in report, report)
    }

    @Test
    fun `the reviewer's Window rule fails, in the consumer rules and through -include`() {
        assertFails("lib-window", "[r8.assume-not-allowed]", "consumer rules of this module (consumer-rules.pro) line 1",
            "-assumenosideeffects class android.view.Window")
        assertFails("lib-inc-window", "[r8.forbidden-directive]", "-include", "[r8.assume-not-allowed]", "-> included",
            "-assumenosideeffects class android.view.Window")
    }

    @Test
    fun `the app reads the consumer rules R8 reads, not only what a library declares`() {
        assertEquals(TaskOutcome.SUCCESS, outcome(":lib-export:catdadSecurityCheckRelease"))
        assertFails("app-export", "[r8.assume-not-allowed]", "consumer rules of project :lib-export",
            "-assumenosideeffects class android.view.Window")
    }

    @Test
    fun `-assumevalues on a gate class fails`() {
        for (module in listOf("lib-gate", "lib-inc-gate")) {
            assertFails(module, "[r8.assume-not-allowed]", "[r8.protected-target]", "studio.catdad.jr.core.parental.gate.PinGate")
        }
    }

    @Test
    fun `a keep-everything rule fails`() {
        for (module in listOf("lib-keepall", "lib-inc-keepall")) assertFails(module, "[r8.keep-everything]", "-keep class **")
    }

    @Test
    fun `-include fails`() {
        assertFails("lib-include", "[r8.forbidden-directive]", "-include other.pro")
        assertFails("lib-inc-include", "[r8.forbidden-directive]", "-include")
    }

    @Test
    fun `-dontobfuscate fails`() {
        for (module in listOf("lib-dontobfuscate", "lib-inc-dontobfuscate")) assertFails(module, "[r8.forbidden-directive]", "-dontobfuscate")
    }

    @Test
    fun `an assume rule in an external AAR on a non-AndroidX class fails, an allowlisted AndroidX rule passes`() {
        assertFails("app-aar-assume", "[r8.assume-not-allowed]", "-assumenosideeffects class fixture.vendor.Tracker")
        assertEquals(TaskOutcome.SUCCESS, outcome(":app-aar-androidx:catdadSecurityCheckRelease"))
    }

    @Test
    fun `after R8, the clean app passes and its report lists every directive R8 used`() {
        val build = fixture.run(":app-clean:minifyReleaseWithR8")
        assertEquals(TaskOutcome.SUCCESS, build.task(":app-clean:catdadR8CheckRelease")?.outcome)
        val report = File(fixture.dir, "app-clean/build/reports/catdad-security/release-r8.txt").readText()
        assertTrue("Result: PASS" in report, report)
        assertTrue("-assumenosideeffects class android.util.Log" in report, report)
        assertTrue("-allowaccessmodification" in report, report)
        // The configuration cache holds the new task (CI runs with it).
        val again = fixture.run(":app-clean:minifyReleaseWithR8")
        assertTrue("Configuration cache entry reused" in again.output, again.output)
    }

    @Test
    fun `rules generated from the module's own classes are caught after R8`() {
        val build = fixture.runAndFail(":gen-rules:minifyReleaseWithR8")
        assertTrue(build.task(":gen-rules:catdadSecurityCheckRelease")?.outcome in setOf(TaskOutcome.SUCCESS, TaskOutcome.UP_TO_DATE))
        assertEquals(TaskOutcome.FAILED, build.task(":gen-rules:catdadR8CheckRelease")?.outcome)
        val message = failure(build.output, "CatDad Jr security check FAILED for :gen-rules (release, after R8)")
        assertTrue("[r8.assume-not-allowed]" in message && "android.view.Window" in message, message)
    }

    @Test
    fun `a minified variant without R8's printed configuration fails`() {
        val build = fixture.runAndFail(":r8-no-config:minifyReleaseWithR8")
        assertEquals(TaskOutcome.FAILED, build.task(":r8-no-config:catdadR8CheckRelease")?.outcome)
        assertTrue("[r8.configuration-missing]" in build.output, build.output)
    }

    @Test
    fun `the post-R8 check cannot be excluded`() {
        val build = fixture.runAndFail(":app-clean:minifyReleaseWithR8", "-x", ":app-clean:catdadR8CheckRelease")
        assertTrue(":app-clean:catdadR8CheckRelease" in build.output && "excluded" in build.output, build.output)
        assertTrue("a security check was excluded from the build" in build.output, build.output)
    }

    private companion object {
        /** What :core:diagnostics ships (Log v/d/i and DiagLog stripping), plus an ordinary keep rule. */
        const val CLEAN_RULES = """# Fixture consumer rules
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
-assumenosideeffects class studio.catdad.jr.core.diagnostics.DiagLog {
    public static void d(...);
    public static void i(...);
    public static void w(...);
    public static void e(...);
}
-keep class fixture.libclean.Api { public <methods>; }
"""

        val PLANTS = linkedMapOf(
            // The reviewer's line: FLAG_SECURE calls would vanish from release builds.
            "window" to "-assumenosideeffects class android.view.Window { setFlags(int,int); addFlags(int); }\n",
            "gate" to "-assumevalues class studio.catdad.jr.core.parental.gate.PinGate {\n    boolean isOpen() return true;\n}\n",
            "keepall" to "-keep class ** {*;}\n",
            "include" to "-include other.pro\n",
            "dontobfuscate" to "-dontobfuscate\n",
        )

        const val MINIMAL_MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android"><uses-sdk android:minSdkVersion="23" /></manifest>"""

        /** A build script that adds a class directory with META-INF/proguard rules; AGP merges them for R8. */
        const val GENERATED_RULES = """
            abstract class GeneratedRules : DefaultTask() {
                @get:OutputDirectory abstract val output: DirectoryProperty
                @TaskAction fun write() {
                    val file = output.get().file("META-INF/proguard/generated.pro").asFile
                    file.parentFile.mkdirs()
                    file.writeText("-assumenosideeffects class android.view.Window {\n    public void setFlags(int,int);\n    public void addFlags(int);\n}\n")
                }
            }
            val generatedRules = tasks.register<GeneratedRules>("generatedRules") { output.set(layout.buildDirectory.dir("generated-rules")) }
            androidComponents {
                onVariants { variant ->
                    variant.artifacts.forScope(com.android.build.api.variant.ScopedArtifacts.Scope.PROJECT)
                        .use(generatedRules)
                        .toAppend(com.android.build.api.artifact.ScopedArtifact.CLASSES, GeneratedRules::output)
                }
            }
        """

        /** A library build script that adds the Window rule to its exported consumer rules (after its own check read them). */
        const val APPEND_AFTER_EXPORT = """
            val exported = layout.buildDirectory.dir("intermediates/consumer_proguard_dir/release/exportReleaseConsumerProguardFiles")
            tasks.named { it == "exportReleaseConsumerProguardFiles" }.configureEach {
                doLast {
                    exported.get().asFile.walkTopDown().filter { it.isFile }
                        .forEach { it.appendText("\n-assumenosideeffects class android.view.Window { setFlags(int,int); addFlags(int); }\n") }
                }
            }
        """

        /** A build script that deletes R8's printed configuration after R8 ran. */
        const val DELETE_CONFIGURATION = """
            val printedConfiguration = layout.buildDirectory.file("outputs/mapping/release/configuration.txt")
            tasks.named { it == "minifyReleaseWithR8" }.configureEach { doLast { printedConfiguration.get().asFile.delete() } }
        """
    }
}
