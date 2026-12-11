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
 * `catdadGuardCheck<Variant>` on real variants (WP-C08 review item 7; docs/build/README.md §3.6, §3.8): every
 * `com.android.application` module gets the diagnostics-constants check on its own compiled classes and must ship the
 * template's `AppGuardsTest.kt`, whether or not the app thought of either. One fixture build, a module per case.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GuardCheckFunctionalTest {

    private lateinit var fixture: Fixture
    private lateinit var result: BuildResult

    /** A stand-in for `:core:diagnostics`' logger, in the app's own sources: the check goes by the class's name. */
    private val diagLog = "studio/catdad/jr/core/diagnostics/DiagLog.java" to """
        package studio.catdad.jr.core.diagnostics;

        public final class DiagLog {
            public static void i(String tag, String message) {
            }

            static void own() {
                // The logger's own class is not a call site.
                i("x", String.valueOf(System.nanoTime()));
            }
        }
    """.trimIndent()

    /** The app's entry activity (the template's manifest names `.MainActivity`), or another class called [name]. */
    private fun main(namespace: String, body: String, name: String = "MainActivity") = "${namespace.replace('.', '/')}/$name.java" to """
        package $namespace;

        import studio.catdad.jr.core.diagnostics.DiagLog;

        public final class $name {
            public static void run(String name) {
                $body
            }
        }
    """.trimIndent()

    @BeforeAll
    fun buildFixture() {
        fixture = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "guards"))
        with(fixture) {
            app("clean")
            app("constant", javaSources = mapOf(diagLog, main("fixture.constant", """DiagLog.i("sample", "started");""")))
            // What the check is for: a text made at run time (here a name) on its way into the diagnostics log.
            app("computed", javaSources = mapOf(diagLog, main("fixture.computed", """DiagLog.i("sample", "opened " + name);""")))
            app("no-classes", javaSources = emptyMap())
            // L2: classes, but not the app's: the activity that the manifest names is not among them.
            app("no-launcher", javaSources = mapOf("fixture/nolauncher/Other.java" to "package fixture.nolauncher;\n\npublic final class Other {\n}\n"))
            // L3: what ships with the app is checked, not only what the app module compiles. A library module of the
            // project with a computed diagnostics text, and an app that is clean itself.
            module(
                "chatty-lib",
                """plugins { id("catdad.android.library") }
                android { namespace = "fixture.chattylib" }""",
                "<manifest />",
            )
            write("chatty-lib/src/main/java/" + diagLog.first, diagLog.second)
            main("fixture.chattylib", """DiagLog.i("lib", "opened " + name);""", name = "Chatty").let { (path, text) -> write("chatty-lib/src/main/java/$path", text) }
            app("with-lib", dependencies = """implementation(project(":chatty-lib"))""")
            // And an external library: its classes are read too.
            stubJar("fixture.code", "plain", "1.0", mapOf("x/Lib.class" to Fixture.classFile("x/Lib")))
            app("with-jar", dependencies = """implementation("fixture.code:plain:1.0")""")
            app("no-guard-test", guardTest = null)
            app(
                "half-guard-test",
                guardTest = templateGuardTest.replace(
                    "        ParentExitGuard.assertGatedExits(MainActivity::class.java, packagePath = parentPackage, allowed = gatedExits)",
                    "        // ParentExitGuard.assertGatedExits(MainActivity::class.java, packagePath = parentPackage, allowed = gatedExits)",
                ),
            )
            finish()
        }
        check("// ParentExitGuard.assertGatedExits(" in File(fixture.dir, "half-guard-test/src/test/kotlin/AppGuardsTest.kt").readText()) { "the plant was not applied" }
        result = fixture.runAny("catdadSecurityCheck", "--continue")
    }

    private fun outcome(module: String, variant: String = "Release"): TaskOutcome? = result.task(":$module:catdadGuardCheck$variant")?.outcome

    private fun report(module: String, variant: String = "release"): String =
        File(fixture.dir, "$module/build/reports/catdad-security/$variant-guards.txt").readText()

    @Test
    fun `every variant of an app is checked, without the app asking for it`() {
        for (variant in listOf("Debug", "Release")) {
            assertEquals(TaskOutcome.SUCCESS, outcome("clean", variant), result.output)
            assertEquals(TaskOutcome.SUCCESS, outcome("constant", variant), result.output)
        }
        val clean = report("clean")
        assertTrue("compiled classes of the variant: 1 " in clean, clean)
        assertTrue("guard test: AppGuardsTest.kt" in clean && "(incomplete)" !in clean, clean)
        val constant = report("constant", "debug")
        assertTrue("DiagLog / DiagnosticsEvent.define call sites: 1" in constant, constant)
        assertTrue("fixture/constant/MainActivity.run (MainActivity.java)" in constant && "[sample, started]" in constant, constant)
        assertTrue("entry activity, among the classes read: fixture.clean.MainActivity" in clean, clean)
    }

    @Test
    fun `classes that are not the app's fail, the entry activity of the manifest must be among them`() {
        assertEquals(TaskOutcome.FAILED, outcome("no-launcher"), result.output)
        val report = report("no-launcher")
        assertTrue("[guards.launcher-activity] The app's entry activity fixture.nolauncher.MainActivity is not among the 7 classes" in report, report)
        assertEquals(1, Regex("""\[guards\.[a-z-]+]""").findAll(report.substringBefore("How to fix")).map { it.value }.toSet().size, report)
    }

    @Test
    fun `a library module's computed diagnostics text fails the app that ships it`() {
        for (variant in listOf("Debug", "Release")) assertEquals(TaskOutcome.FAILED, outcome("with-lib", variant), result.output)
        val report = report("with-lib")
        assertTrue("[guards.diagnostics-constants] fixture/chattylib/Chatty.run (Chatty.java)" in report, report)
        assertTrue("entry activity, among the classes read: fixture.withlib.MainActivity" in report, report)
    }

    @Test
    fun `the classes of an external library are read too`() {
        assertEquals(TaskOutcome.SUCCESS, outcome("with-jar"), result.output)
        // The app's activity and the library's class.
        assertTrue("compiled classes of the variant: 2 " in report("with-jar"), report("with-jar"))
    }

    @Test
    fun `a build script cannot point the check at other classes`() {
        // What the review did in seven lines of a build file (L2): the check then read another module's clean classes
        // and passed. Here the app's own class has a computed diagnostics text, and each script tries to show the
        // check a folder with a clean class of the entry activity's name instead. Three ways to say it, each in a
        // build of its own (a failing configuration would take every other case with it).
        val type = "studio.catdad.jr.buildlogic.CatdadGuardCheckTask"
        val repoint = """
            classDirectories.set(listOf(layout.projectDirectory.dir("decoy")))
            classJars.set(emptyList())
        """.trimIndent()
        val attacks = mapOf(
            "after-evaluate" to "afterEvaluate { tasks.named(\"catdadGuardCheckDebug\", $type::class.java) { $repoint } }",
            "configure-each" to "tasks.withType($type::class.java).configureEach { $repoint }",
            "task-graph" to "gradle.taskGraph.whenReady { allTasks.filterIsInstance<$type>().forEach { it.apply { $repoint } } }",
        )
        for ((name, attack) in attacks) {
            val locked = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "guards-$name"))
            val namespace = "fixture.${name.replace("-", "")}"
            locked.app(name, javaSources = mapOf(diagLog, main(namespace, """DiagLog.i("sample", "opened " + name);""")), buildExtra = attack)
            locked.writeBytes("$name/decoy/${namespace.replace('.', '/')}/MainActivity.class", Fixture.classFile("${namespace.replace('.', '/')}/MainActivity"))
            locked.finish()
            val build = locked.runAndFail(":$name:catdadGuardCheckDebug", "--no-configuration-cache")
            assertEquals(null, build.task(":$name:catdadGuardCheckDebug")?.outcome?.takeIf { it != TaskOutcome.FAILED }, build.output)
            val refused = "property 'classDirectories' cannot be changed any further" in build.output
            val readTheRealClasses = "[guards.diagnostics-constants] ${namespace.replace('.', '/')}/MainActivity.run" in build.output
            assertTrue(refused || readTheRealClasses, "$name: ${build.output}")
        }
    }

    @Test
    fun `a computed diagnostics text fails the build`() {
        for (variant in listOf("Debug", "Release")) assertEquals(TaskOutcome.FAILED, outcome("computed", variant), result.output)
        val report = report("computed")
        assertTrue("[guards.diagnostics-constants] fixture/computed/MainActivity.run (MainActivity.java)" in report, report)
        assertTrue("studio/catdad/jr/core/diagnostics/DiagLog.i: an argument is not a string constant." in report, report)
        assertTrue("[guards.diagnostics-constants]" in result.output, result.output)
    }

    @Test
    fun `an app without a compiled class fails, it is not passed unread`() {
        assertEquals(TaskOutcome.FAILED, outcome("no-classes"), result.output)
        val report = report("no-classes")
        assertTrue("[guards.no-classes] The variant has no compiled class of its own" in report, report)
        assertTrue("compiled classes of the variant: 0 " in report, report)
    }

    @Test
    fun `an app without the guard test, or with half of it, fails`() {
        assertEquals(TaskOutcome.FAILED, outcome("no-guard-test"), result.output)
        assertTrue("[guards.app-guards-test] The app has no src/test/**/AppGuardsTest.kt." in report("no-guard-test"), report("no-guard-test"))
        assertEquals(TaskOutcome.FAILED, outcome("half-guard-test"), result.output)
        val half = report("half-guard-test")
        assertTrue("[guards.app-guards-test] AppGuardsTest.kt does not call" in half && "ParentExitGuard.assertGatedExits(" in half, half)
        assertTrue("guard test: AppGuardsTest.kt (incomplete)" in half, half)
    }

    @Test
    fun `nothing is packaged from classes that failed, and the check cannot be excluded or disabled`() {
        val packaged = fixture.runAndFail(":computed:assembleDebug")
        assertEquals(TaskOutcome.FAILED, packaged.task(":computed:catdadGuardCheckDebug")?.outcome, packaged.output)
        assertEquals(null, packaged.task(":computed:packageDebug"), packaged.output)
        // The package tasks themselves, not only the lifecycle tasks above them (L4): the check runs before each, in
        // the same build, whoever asks for the package.
        val direct = fixture.runAndFail(":computed:packageDebug")
        assertEquals(TaskOutcome.FAILED, direct.task(":computed:catdadGuardCheckDebug")?.outcome, direct.output)
        assertEquals(null, direct.task(":computed:packageDebug"), direct.output)
        for ((task, variant) in listOf(":clean:packageDebug" to "Debug", ":clean:packageReleaseBundle" to "Release", ":computed:packageReleaseBundle" to "Release")) {
            val module = task.substringBeforeLast(':')
            // Without the configuration cache: storing it resolves the lint tool, which the offline fixture does not have.
            val planned = fixture.run(task, "--dry-run", "--no-configuration-cache").output.lines().map { it.trim() }
            val check = planned.indexOf("$module:catdadGuardCheck$variant SKIPPED")
            val pack = planned.indexOf("$task SKIPPED")
            assertTrue(check in 0 until pack, "$task: the check comes before the package\n" + planned.joinToString("\n"))
            val excluded = fixture.runAndFail(task, "-x", "$module:catdadGuardCheck$variant", "--dry-run").output
            assertTrue("a security check was excluded from the build" in excluded, excluded)
            assertTrue("$module:catdadGuardCheck$variant" in excluded, excluded)
        }
        for (task in listOf(":clean:assembleDebug", ":clean:assembleRelease", ":clean:bundleRelease", ":clean:check")) {
            val variant = if ("Debug" in task) "Debug" else "Release"
            val excluded = fixture.runAndFail(task, "-x", ":clean:catdadGuardCheck$variant", "--dry-run").output
            assertTrue("a security check was excluded from the build" in excluded, excluded)
            assertTrue(":clean:catdadGuardCheck$variant" in excluded, excluded)
        }
        File(fixture.dir, "clean/build.gradle.kts").appendText("\ntasks.configureEach { if (name == \"catdadGuardCheckRelease\") enabled = false }\n")
        val disabled = fixture.runAndFail(":clean:assembleRelease", "--dry-run").output
        assertTrue(":clean:catdadGuardCheckRelease" in disabled && "enabled = false" in disabled, disabled)
    }
}
