package studio.catdad.jr.buildlogic

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/** Attempts to weaken the checks from a module's build file are refused while the build is configured. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityConfigurationFunctionalTest {

    private lateinit var fixture: Fixture

    @BeforeAll
    fun buildFixture() {
        fixture = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "configuration"))
        with(fixture) {
            app(
                "app",
                buildExtra = """
                    when (providers.gradleProperty("plant").orNull) {
                        "allow-internet" -> catdadSecurity {
                            permissions.allow("android.permission.INTERNET", reason = "we really want it")
                        }
                        "allow-okhttp" -> catdadSecurity {
                            dependencies.allow("com.squareup.okhttp3:okhttp", reason = "we really want it")
                        }
                        "no-reason" -> catdadSecurity {
                            permissions.allow("android.permission.VIBRATE", reason = " ")
                        }
                        "disable-lint" -> android { lint { disable += "ExportedReceiver" } }
                        "lint-baseline" -> android { lint { baseline = file("lint-baseline.xml") } }
                        "no-abort" -> android { lint { abortOnError = false } }
                        "disable-check" -> tasks.configureEach {
                            if (name.startsWith("catdadSecurityCheck") && name != "catdadSecurityCheck") enabled = false
                        }
                        "conditional-check" -> tasks.configureEach {
                            if (name.startsWith("catdadSecurityCheck") && name != "catdadSecurityCheck") onlyIf { false }
                        }
                        // --- WP-C01 review fixes -------------------------------------------------------
                        "aapt-dsl" -> android { androidResources { additionalParameters += "--debug-mode" } }
                        "allow-bluetooth" -> catdadSecurity {
                            permissions.allow("android.permission.BLUETOOTH_CONNECT", reason = "we really want it")
                        }
                        "allow-billing" -> catdadSecurity {
                            permissions.allow("com.android.vending.BILLING", reason = "we really want it")
                        }
                        "allow-lock-apps" -> catdadSecurity {
                            permissions.allow("android.permission.LOCK_APPS", reason = "04-catdad-launcher §4.6")
                            permissions.allow("android.permission.VIBRATE", reason = "04-catdad-launcher §7")
                        }
                        "task-allowlist" -> tasks.withType<studio.catdad.jr.buildlogic.CatdadSecurityCheckTask>().configureEach {
                            allowlist.put("permissions:android.permission.INTERNET", "bypass")
                        }
                        "reflect-allowlist" -> {
                            val list = catdadSecurity.permissions
                            val field = generateSequence<Class<*>>(list.javaClass) { it.superclass }
                                .flatMap { it.declaredFields.asSequence() }
                                .first { it.name == "everyVariant" }
                            field.isAccessible = true
                            @Suppress("UNCHECKED_CAST")
                            (field.get(list) as MapProperty<String, String>).put("android.permission.INTERNET", "bypass")
                        }
                        "disable-lint-vital" -> tasks.configureEach { if (name == "lintVitalRelease") enabled = false }
                        // --- WP-C01 re-review N1: changing a check's actions --------------------------
                        "do-first" -> tasks.configureEach { if (name == "catdadSecurityCheckRelease") doFirst { throw StopExecutionException() } }
                        "do-last" -> tasks.configureEach { if (name == "catdadSecurityCheckRelease") doLast { } }
                        "clear-actions" -> tasks.configureEach { if (name == "catdadSecurityCheckRelease") actions.clear() }
                        "internal-actions" -> tasks.configureEach {
                            if (name == "catdadSecurityCheckRelease") (this as org.gradle.api.internal.TaskInternal).taskActions.clear()
                        }
                        // --- WP-C01 fix pass 3, finding 2: undoing the package gates in a build script ------
                        "unfinalize-package" -> afterEvaluate { tasks.named("packageRelease") { setFinalizedBy(emptyList<Any>()) } }
                        "assemble-no-deps" -> afterEvaluate { tasks.named("assembleRelease") { setDependsOn(emptyList<Any>()) } }
                        // WP-C01 fix pass 4: point a bundle-APK check at a decoy instead of the producer's output.
                        "decoy-derived" -> afterEvaluate {
                            tasks.named<studio.catdad.jr.buildlogic.CatdadPackageCheckTask>("catdadPackageCheckReleaseUniversalApk") {
                                derivedOutputs.setFrom(file("decoy.apk"))
                            }
                        }
                        // After every guard ran: only the ledger (task completion listener) can see it.
                        "late-internal-actions" -> gradle.taskGraph.whenReady {
                            allTasks.filter { it.path == ":app:catdadSecurityCheckDebug" }
                                .forEach { (it as org.gradle.api.internal.TaskInternal).taskActions.clear() }
                        }
                    }
                """,
            )
            // A Kotlin module: the convention plugins compare the Kotlin Gradle plugin with the catalog.
            module("jvm", """plugins { id("catdad.jvm.library") }""")
            // No plugin unless planted: a code module without catdad.security (WP-C01 review H3).
            module(
                "bare",
                """
                when (providers.gradleProperty("plant").orNull) {
                    "bare-java" -> apply(plugin = "java-library")
                    "late-java" -> afterEvaluate { apply(plugin = "java-library") } // WP-C01 re-review N4
                }
                """,
            )
            // Replaced by a test with an unsupported module type (WP-C01 re-review N4).
            module("other-kind", "")
            finish()
        }
    }

    private fun configureWith(plant: String): String = fixture.runAndFail("help", "-Pplant=$plant").output

    @Test
    fun `the unplanted fixture configures`() {
        fixture.run("help")
    }

    @Test
    fun `forbidden permission cannot be allowlisted`() {
        val output = configureWith("allow-internet")
        assertTrue("this can never be allowlisted" in output, output)
        assertTrue("android.permission.INTERNET is forbidden by 00-shared-platform §9.1" in output, output)
    }

    @Test
    fun `hard-denied dependency cannot be allowlisted`() {
        val output = configureWith("allow-okhttp")
        assertTrue("com.squareup.okhttp3:okhttp is OkHttp (network client), forbidden by 00-shared-platform §9.6(3)" in output, output)
    }

    @Test
    fun `allowlist entries need a reason`() {
        assertTrue("a reason is required" in configureWith("no-reason"))
    }

    @Test
    fun `security lints cannot be disabled, baselined or made non-fatal`() {
        val disabled = configureWith("disable-lint")
        assertTrue("the lint configuration weakens the security lints" in disabled, disabled)
        assertTrue("lint.disable contains security checks that must stay fatal: [ExportedReceiver]" in disabled, disabled)
        assertTrue("lint.baseline = lint-baseline.xml" in configureWith("lint-baseline"))
        assertTrue("lint.abortOnError = false" in configureWith("no-abort"))
    }

    @Test
    fun `check tasks cannot be disabled or made conditional`() {
        val disabled = fixture.runAndFail(":app:catdadSecurityCheck", "-Pplant=disable-check").output
        assertTrue("cannot be disabled or made conditional (enabled = false)" in disabled, disabled)
        val conditional = fixture.runAndFail(":app:catdadSecurityCheck", "-Pplant=conditional-check").output
        assertTrue("cannot be disabled or made conditional (onlyIf)" in conditional, conditional)
    }

    @Test
    fun `the Kotlin Gradle plugin must be the version that the catalog pins`() {
        val catalog = File(fixture.dir, "gradle/libs.versions.toml")
        val original = catalog.readText()
        val planted = original.replace(Regex("(?m)^kotlin = \"[^\"]+\""), "kotlin = \"0.0.1\"")
        assertTrue(planted != original, "The catalog has no `kotlin = \"...\"` version line to plant.")
        try {
            catalog.writeText(planted)
            val output = fixture.runAndFail("help").output
            assertTrue("gradle/libs.versions.toml pins kotlin = 0.0.1" in output, output)
        } finally {
            catalog.writeText(original)
        }
    }

    // --- WP-C01 review fixes (docs/agents/briefs/WP-C01-fix1.md) -----------------------------------

    @Test
    fun `H1 aapt2 additionalParameters in the DSL are refused`() {
        val output = configureWith("aapt-dsl")
        assertTrue("android.androidResources.additionalParameters is set: [--debug-mode]" in output, output)
    }

    @Test
    fun `H3 a code module without catdad_security stops the build`() {
        val output = configureWith("bare-java")
        assertTrue(":bare applies java, java-library but not catdad.security" in output, output)
    }

    @Test
    fun `H3 catdad_security refuses to run without the root guard`() {
        val root = File(fixture.dir, "build.gradle.kts")
        val original = root.readText()
        val planted = original.replace("""id("catdad.root")""", "")
        assertTrue(planted != original)
        try {
            root.writeText(planted)
            val output = fixture.runAndFail("help").output
            assertTrue("the root project does not apply catdad.root" in output, output)
        } finally {
            root.writeText(original)
        }
    }

    @Test
    fun `M3 never-allowlist permissions are refused, LOCK_APPS and VIBRATE stay allowable`() {
        for (plant in listOf("allow-bluetooth", "allow-billing")) {
            val output = configureWith(plant)
            assertTrue("this can never be allowlisted" in output, output)
            assertTrue("never-allowlist tier of the WP-C01 review" in output, output)
        }
        fixture.run("help", "-Pplant=allow-lock-apps")
    }

    @Test
    fun `M3 the allowlist cannot be widened past the DSL`() {
        // Writing to the task's input, or reflection past the DSL: the task validates every entry again when it runs.
        val task = fixture.runAndFail(":app:catdadSecurityCheckRelease", "-Pplant=task-allowlist").output
        assertTrue("CatDad Jr security check refused the allowlist of :app" in task, task)
        assertTrue("android.permission.INTERNET is forbidden by 00-shared-platform §9.1" in task, task)
        val reflected = fixture.runAndFail(":app:catdadSecurityCheckRelease", "-Pplant=reflect-allowlist").output
        assertTrue("CatDad Jr security check refused the allowlist of :app" in reflected, reflected)
        assertTrue("android.permission.INTERNET is forbidden by 00-shared-platform §9.1" in reflected, reflected)
    }

    @Test
    fun `H1 H2 Nit assemble and bundle depend on the package checks`() {
        // No configuration cache here: storing it would resolve lint's own jars, which the offline stub
        // repository does not have.
        val noCache = "--no-configuration-cache"
        val assemble = fixture.run(":app:assembleRelease", "--dry-run", noCache).output
        assertTrue(":app:catdadPackageCheckReleaseApk SKIPPED" in assemble, assemble)
        assertTrue(":app:lintVitalRelease SKIPPED" in assemble, assemble)
        val bundle = fixture.run(":app:bundleRelease", "--dry-run", noCache).output
        assertTrue(":app:catdadPackageCheckReleaseBundle SKIPPED" in bundle, bundle)
        val debug = fixture.run(":app:assembleDebug", "--dry-run", noCache).output
        assertTrue(":app:catdadPackageCheckDebugApk SKIPPED" in debug, debug)
    }

    @Test
    fun `H1 the package checks cannot be excluded`() {
        for ((task, check) in listOf(":app:assembleRelease" to "catdadPackageCheckReleaseApk", ":app:bundleRelease" to "catdadPackageCheckReleaseBundle")) {
            val output = fixture.runAndFail(task, "-x", ":app:$check", "--dry-run").output
            assertTrue(":app:$check is excluded, but $task needs its result" in output, output)
        }
    }

    @Test
    fun `L1 release lint tasks cannot be excluded or disabled`() {
        val vital = fixture.runAndFail(":app:assembleRelease", "-x", ":app:lintVitalRelease", "--dry-run").output
        assertTrue("a security check was excluded from the build (-x) or disabled" in vital, vital)
        assertTrue(":app:lintVitalRelease is excluded, but :app:" in vital, vital)
        val analyze = fixture.runAndFail(":app:assembleRelease", "-x", ":app:lintVitalAnalyzeRelease", "--dry-run").output
        assertTrue(":app:lintVitalAnalyzeRelease is excluded, but :app:" in analyze, analyze)
        val disabled = fixture.runAndFail(":app:assembleRelease", "-Pplant=disable-lint-vital", "--dry-run").output
        assertTrue(":app:lintVitalRelease is disabled (enabled = false), but it is part of the build" in disabled, disabled)
    }

    // --- WP-C01 re-review fixes (fix pass 2) -------------------------------------------------------

    @Test
    fun `N1 doFirst, doLast and actions changes on a check are refused`() {
        for ((plant, how) in listOf("do-first" to "doFirst", "do-last" to "doLast", "clear-actions" to "actions.clear")) {
            val output = fixture.runAndFail(":app:catdadSecurityCheckRelease", "-Pplant=$plant", "--dry-run").output
            assertTrue(":app:catdadSecurityCheckRelease cannot be disabled or made conditional ($how), and its actions cannot be changed" in output, output)
        }
    }

    @Test
    fun `N1 actions removed through Gradle's internal API fail the graph check`() {
        val output = fixture.runAndFail(":app:catdadSecurityCheckRelease", "-Pplant=internal-actions", "--dry-run").output
        assertTrue(":app:catdadSecurityCheckRelease has 0 actions instead of its own one." in output, output)
    }

    @Test
    fun `N1 a check that did not complete its audit fails the build through the ledger`() {
        val report = File(fixture.dir, "app/build/reports/catdad-security/debug.txt")
        fixture.run(":app:catdadSecurityCheckDebug")
        assertTrue(report.isFile)
        val output = fixture.runAndFail(":app:catdadSecurityCheckDebug", "-Pplant=late-internal-actions", "--rerun-tasks").output
        assertTrue("CatDad Jr security check FAILED: :app:catdadSecurityCheckDebug did not audit the build (it finished without completing its audit" in output, output)
        assertTrue(!report.exists(), "the stale report is deleted")
    }

    @Test
    fun `N2 packaging and signing run the package checks, which cannot be excluded there either`() {
        val noCache = "--no-configuration-cache"
        val pkg = fixture.run(":app:packageRelease", "--dry-run", noCache).output
        assertTrue(":app:catdadPackageCheckReleaseApk SKIPPED" in pkg, pkg)
        val sign = fixture.run(":app:signReleaseBundle", "--dry-run", noCache).output
        assertTrue(":app:catdadPackageCheckReleaseBundle SKIPPED" in sign, sign)
        for ((task, check) in listOf(":app:packageRelease" to "catdadPackageCheckReleaseApk", ":app:signReleaseBundle" to "catdadPackageCheckReleaseBundle")) {
            val output = fixture.runAndFail(task, "-x", ":app:$check", "--dry-run").output
            assertTrue(":app:$check is excluded, but $task is finalized by it" in output, output)
        }
    }

    @Test
    fun `N4 a plugin applied in afterEvaluate is still guarded`() {
        val output = configureWith("late-java")
        assertTrue(":bare applies java, java-library but not catdad.security" in output, output)
    }

    @Test
    fun `N4 buildSrc and other included builds are refused`() {
        val buildSrc = File(fixture.dir, "buildSrc")
        try {
            buildSrc.mkdirs()
            val output = fixture.runAndFail("help").output
            assertTrue("CatDad Jr build stopped: a buildSrc directory exists" in output, output)
        } finally {
            buildSrc.deleteRecursively()
        }
        val settings = File(fixture.dir, "settings.gradle.kts")
        val original = settings.readText()
        val other = File(fixture.dir, "other")
        try {
            fixture.write("other/settings.gradle.kts", "rootProject.name = \"other\"\n")
            settings.writeText(original + "includeBuild(\"other\")\n")
            val output = fixture.runAndFail("help").output
            assertTrue("CatDad Jr build stopped: included build(s) other than build-logic: [other (" in output, output)
        } finally {
            settings.writeText(original)
            other.deleteRecursively()
        }
    }

    @Test
    fun `N4 module types that catdad_security cannot audit are refused`() {
        val build = File(fixture.dir, "other-kind/build.gradle.kts")
        val original = build.readText()
        try {
            for (plugin in listOf("com.android.asset-pack", "com.android.ai-pack", "com.android.internal.asset-pack-bundle")) {
                build.writeText("plugins {\n    id(\"catdad.security\")\n    id(\"$plugin\")\n}\n")
                val output = fixture.runAndFail("help").output
                val shown = plugin.replace(".internal.", ".")
                assertTrue(":other-kind applies $shown, which catdad.security cannot audit yet" in output, output)
            }
        } finally {
            build.writeText(original)
        }
    }

    // --- WP-C01 fix pass 3 --------------------------------------------------------------------------

    @Test
    fun `F1 APKs made from the bundle are audited, and their checks cannot be excluded`() {
        val noCache = "--no-configuration-cache"
        for ((task, check) in listOf(
            ":app:packageReleaseUniversalApk" to "catdadPackageCheckReleaseUniversalApk",
            ":app:makeApkFromBundleForRelease" to "catdadPackageCheckReleaseApksFromBundle",
            ":app:extractApksForDebug" to "catdadPackageCheckDebugExtractedApks",
        )) {
            val output = fixture.run(task, "--dry-run", noCache).output
            assertTrue(":app:$check SKIPPED" in output, output)
            val excluded = fixture.runAndFail(task, "-x", ":app:$check", "--dry-run").output
            assertTrue(":app:$check is excluded, but $task is finalized by it" in excluded, excluded)
        }
    }

    @Test
    fun `F2 removing the finalizer or the dependency of a package task is caught by name`() {
        val unfinalized = fixture.runAndFail(":app:packageRelease", "-Pplant=unfinalize-package", "--dry-run").output
        assertTrue(":app:catdadPackageCheckReleaseApk is not part of the build, but :app:packageRelease is" in unfinalized, unfinalized)
        val noDeps = fixture.runAndFail(":app:assembleRelease", "-Pplant=assemble-no-deps", "--dry-run").output
        assertTrue(":app:catdadPackageCheckReleaseApk is not part of the build, but :app:assembleRelease is" in noDeps, noDeps)
    }

    @Test
    fun `F4 the audited files of a package check cannot be swapped for a decoy`() {
        val output = fixture.runAndFail(":app:packageReleaseUniversalApk", "-Pplant=decoy-derived", "--dry-run").output
        assertTrue("catdadPackageCheckReleaseUniversalApk" in output && "cannot be changed" in output, output)
    }
}
