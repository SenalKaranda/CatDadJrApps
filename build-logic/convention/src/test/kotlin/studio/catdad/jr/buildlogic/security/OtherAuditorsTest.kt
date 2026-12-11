package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import studio.catdad.jr.buildlogic.SecurityAllowList
import studio.catdad.jr.buildlogic.security.Fixtures.allowlist
import studio.catdad.jr.buildlogic.security.Fixtures.rules
import java.io.File

/** 00-shared-platform §8.6: FileProvider may only serve cacheDir/share/. */
class FileProviderPathsAuditorTest {

    private fun audit(xml: String) = FileProviderPathsAuditor.audit("res/xml/file_paths.xml", xml.byteInputStream())

    @Test
    fun `the template passes`() {
        val template = Fixtures.template("src/main/res/xml/file_paths.xml")
        assertEquals(emptyList<Violation>(), template.inputStream().use { FileProviderPathsAuditor.audit(template.name, it) }.violations)
    }

    @Test
    fun `only the share cache path is accepted`() {
        assertEquals(emptyList<Violation>(), audit("""<paths><cache-path name="share" path="share/" /></paths>""").violations)
        assertEquals(emptyList<Violation>(), audit("""<paths><cache-path name="x" path="./share" /></paths>""").violations)
        for (bad in listOf(
            """<cache-path name="all" path="." />""",
            """<cache-path name="all" path="" />""",
            """<cache-path name="deep" path="share/../" />""",
            """<cache-path name="other" path="exports/" />""",
            """<files-path name="files" path="share/" />""",
            """<files-path name="creations" path="creations/" />""",
            """<external-path name="ext" path="." />""",
            """<external-files-path name="ext" path="share/" />""",
            """<external-cache-path name="ext" path="share/" />""",
            """<root-path name="root" path="" />""",
        )) {
            assertEquals(listOf("fileprovider.path"), audit("<paths>$bad</paths>").rules(), bad)
        }
    }

    @Test
    fun `wrong root and broken xml fail`() {
        assertEquals(listOf("fileprovider.unreadable"), audit("<resources/>").rules())
        assertEquals(listOf("fileprovider.unreadable"), audit("<paths>").rules())
    }
}

/** 00-shared-platform §9.6 check 3 (+ security-crypto, §9.3). */
class DependencyAuditorTest {

    private fun component(coordinates: String, project: String? = null): ClasspathComponent {
        val (group, name) = coordinates.split(':')
        return ClasspathComponent(group, name, "1.0", listOf("project :app", "$coordinates:1.0"), project)
    }

    /** A shipping app variant by default: the strictest scope, so every other rule is shown to hold there too. */
    private fun audit(vararg coordinates: String, allowlist: Allowlist = Allowlist.NONE, scope: TestCodeScope = TestCodeScope.SHIPPING_APP) =
        DependencyAuditor.audit(coordinates.map { component(it) }, emptyList(), emptyList(), allowlist, scope)

    @ParameterizedTest
    @CsvSource(
        "com.squareup.okhttp3:okhttp",
        "com.squareup.okhttp3:logging-interceptor",
        "com.squareup.okhttp:okhttp",
        "com.squareup.retrofit2:retrofit",
        "io.ktor:ktor-client-core",
        "io.ktor:ktor-client-okhttp-jvm",
        "com.google.firebase:firebase-analytics",
        "com.google.firebase:firebase-crashlytics-ktx",
        "com.google.android.gms:play-services-base",
        "com.google.android.gms:play-services-ads",
        "com.google.mlkit:text-recognition",
        "io.sentry:sentry-android",
        "com.bugsnag:bugsnag-android",
        "com.appsflyer:af-android-sdk",
        "com.adjust.sdk:adjust-android",
        "com.facebook.android:facebook-core",
        "com.google.android.ads:mediation-test-suite",
        "androidx.security:security-crypto",
        "androidx.security:security-crypto-ktx",
    )
    fun `named families are denied and cannot be allowlisted`(coordinates: String) {
        val plain = audit(coordinates)
        assertEquals(listOf("dependency.denied"), plain.rules(), coordinates)
        assertTrue("cannot be allowlisted" in plain.violations.single().fix)
        assertTrue("§9.6(3)" in plain.violations.single().spec)
        val allowed = audit(coordinates, allowlist = allowlist(AllowCategory.DEPENDENCY to coordinates))
        assertEquals(listOf("dependency.denied"), allowed.rules(), coordinates)
        assertNotNull(SecurityAllowList.notAllowlistable("dependencies", coordinates))
    }

    @ParameterizedTest
    @CsvSource(
        "com.example:my-okhttp-fork",
        "org.shaded:retrofit-lite",
        "com.vendor.gms:core",
        "com.example:lib-admob-wrapper",
        "io.ktor:ktor-utils",
        "androidx.webkit:webkit",
        "androidx.browser:browser",
        "com.android.billingclient:billing",
        "com.android.volley:volley",
        "org.chromium.net:cronet-embedded",
        "com.google.android.play:review",
        "com.google.android.datatransport:transport-runtime",
    )
    fun `pattern and extended matches are denied unless a module allowlists them`(coordinates: String) {
        val plain = audit(coordinates)
        assertEquals(listOf("dependency.denied"), plain.rules(), coordinates)
        assertTrue("dependencies.allow(\"$coordinates\"" in plain.violations.single().fix)
        val allowed = audit(coordinates, allowlist = allowlist(AllowCategory.DEPENDENCY to coordinates))
        assertEquals(emptyList<Violation>(), allowed.violations, coordinates)
        assertEquals(setOf("dependencies:$coordinates"), allowed.usedAllowlistEntries)
        assertNull(SecurityAllowList.notAllowlistable("dependencies", coordinates))
    }

    @Test
    fun `the pre-approved stack passes`() {
        val result = audit(
            "androidx.activity:activity-compose",
            "androidx.compose.ui:ui-android",
            "androidx.compose.material3:material3-android",
            "androidx.core:core-ktx",
            "androidx.datastore:datastore",
            "androidx.emoji2:emoji2",
            "androidx.graphics:graphics-path",
            "androidx.ink:ink-brush",
            "androidx.lifecycle:lifecycle-process",
            "androidx.navigation3:navigation3-runtime",
            "androidx.profileinstaller:profileinstaller",
            "androidx.room3:room3-runtime",
            "androidx.sqlite:sqlite-bundled",
            "androidx.startup:startup-runtime",
            "com.google.dagger:hilt-android",
            "com.google.guava:listenablefuture",
            "org.jetbrains.kotlin:kotlin-stdlib",
            "org.jetbrains.kotlinx:kotlinx-coroutines-android",
            "org.jetbrains.kotlinx:kotlinx-serialization-json",
            "org.jspecify:jspecify",
            // Words that merely contain a short deny-list word must not match.
            "com.example:adjustable-layout",
            "com.example:programs",
        )
        assertEquals(emptyList<Violation>(), result.violations)
    }

    @Test
    fun `project modules are matched like external modules`() {
        val stub = ClasspathComponent("com.squareup.okhttp3", "okhttp", "unspecified", listOf("project :app", "project :okhttp"), ":okhttp")
        val result = DependencyAuditor.audit(listOf(stub), emptyList(), emptyList(), Allowlist.NONE, TestCodeScope.SHIPPING_APP)
        assertEquals(listOf("dependency.denied"), result.rules())
        assertTrue("project :okhttp (com.squareup.okhttp3:okhttp)" in result.violations.single().what)
        assertTrue("project :app -> project :okhttp" in result.violations.single().why)
    }

    @Test
    fun `unresolved and local file dependencies fail`() {
        val result = DependencyAuditor.audit(emptyList(), listOf("com.example:missing:1.0 (not found)"), listOf("libs/vendor.jar"), Allowlist.NONE, TestCodeScope.SHIPPING_APP)
        assertEquals(listOf("dependency.unresolved", "dependency.local-file"), result.rules())
        val allowed = DependencyAuditor.audit(
            emptyList(), emptyList(), listOf("libs/vendor.jar"), allowlist(AllowCategory.DEPENDENCY to "file:libs/vendor.jar"),
            TestCodeScope.SHIPPING_APP,
        )
        assertEquals(emptyList<Violation>(), allowed.violations)
        assertEquals(setOf("dependencies:file:libs/vendor.jar"), allowed.usedAllowlistEntries)
    }

    // Test code on app classpaths (WP-C03 security review L3).

    @ParameterizedTest
    @CsvSource(
        "androidx.test:core",
        "androidx.test:monitor",
        "androidx.test:runner",
        "androidx.test.espresso:espresso-core",
        "androidx.test.espresso:espresso-idling-resource",
        "androidx.test.ext:junit",
        "androidx.test.services:storage",
        "androidx.test.uiautomator:uiautomator",
        "androidx.compose.ui:ui-test",
        "androidx.compose.ui:ui-test-android",
        "androidx.compose.ui:ui-test-junit4",
        "androidx.compose.ui:ui-test-junit4-android",
        "androidx.compose.ui:ui-test-manifest",
        "junit:junit",
        "org.junit.jupiter:junit-jupiter-api",
        "org.junit.platform:junit-platform-launcher",
        "org.junit.vintage:junit-vintage-engine",
        "org.robolectric:robolectric",
        "org.robolectric:android-all-instrumented",
        "org.robolectric:shadows-framework",
    )
    fun `test frameworks fail a shipping app variant and can never be allowlisted`(coordinates: String) {
        val shipping = audit(coordinates)
        assertEquals(listOf("dependency.test-code"), shipping.rules(), coordinates)
        with(shipping.violations.single()) {
            assertTrue("a shipping app variant: $coordinates:1.0" in what, what)
            assertTrue("Reached through: project :app -> $coordinates:1.0" in why, why)
            assertTrue("testImplementation or androidTestImplementation" in fix && "cannot be allowlisted" in fix, fix)
        }
        val allowed = audit(coordinates, allowlist = allowlist(AllowCategory.DEPENDENCY to coordinates))
        assertEquals(listOf("dependency.test-code"), allowed.rules(), "an allowlist entry changes nothing: $coordinates")
        assertTrue("test code" in SecurityAllowList.notAllowlistable("dependencies", coordinates).orEmpty(), coordinates)
        // Debuggable app variants leave test frameworks to the manifest audit (their exported test activities);
        // libraries ship through an app and are not checked for them at all.
        assertEquals(emptyList<Violation>(), audit(coordinates, scope = TestCodeScope.DEBUGGABLE_APP).violations, coordinates)
        assertEquals(emptyList<Violation>(), audit(coordinates, scope = TestCodeScope.NONE).violations, coordinates)
    }

    @ParameterizedTest
    @CsvSource(
        "androidx.compose.ui:ui-tooling",
        "androidx.compose.ui:ui-tooling-preview",
        "androidx.compose.ui:ui-text",
        "androidx.compose.ui:ui-util",
        "androidx.tracing:tracing",
        "androidx.compose.ui:ui-graphics",
        "com.example.junit:helpers",
        "org.jetbrains.kotlin:kotlin-stdlib",
    )
    fun `look-alikes of the test families pass a shipping app variant`(coordinates: String) {
        assertEquals(emptyList<Violation>(), audit(coordinates).violations, coordinates)
        assertNull(SecurityAllowList.notAllowlistable("dependencies", coordinates), coordinates)
    }

    private val testSupport = ClasspathComponent(
        "CatDadJr.core", "testing", "unspecified", listOf("project :app", "project :core:testing"), ":core:testing",
    )

    @ParameterizedTest
    @ValueSource(strings = ["SHIPPING_APP", "DEBUGGABLE_APP"])
    fun `the test-support module fails every app variant, debuggable ones too`(scopeName: String) {
        val scope = TestCodeScope.valueOf(scopeName)
        val result = DependencyAuditor.audit(listOf(testSupport), emptyList(), emptyList(), Allowlist.NONE, scope)
        assertEquals(listOf("dependency.test-code"), result.rules())
        with(result.violations.single()) {
            assertTrue("${scope.variantDescription}: project :core:testing (CatDadJr.core:testing) - the test-support module" in what, what)
            assertTrue("project :app -> project :core:testing" in why, why)
        }
        val allowed = DependencyAuditor.audit(
            listOf(testSupport), emptyList(), emptyList(), allowlist(AllowCategory.DEPENDENCY to "CatDadJr.core:testing"), scope,
        )
        assertEquals(listOf("dependency.test-code"), allowed.rules(), "an allowlist entry changes nothing")
    }

    @Test
    fun `libraries may depend on the test-support module and test frameworks - they ship through an app`() {
        val components = listOf(testSupport, component("junit:junit"), component("androidx.test:core"))
        val result = DependencyAuditor.audit(components, emptyList(), emptyList(), Allowlist.NONE, TestCodeScope.NONE)
        assertEquals(emptyList<Violation>(), result.violations)
    }
}

/** 00-shared-platform §9.3: nothing may switch the Log stripping off. */
class R8RulesAuditorTest {

    @Test
    fun `the template passes`() {
        val template = Fixtures.template("proguard-rules.pro")
        assertEquals(emptyList<Violation>(), R8RulesAuditor.audit(template.name, template.readText()).violations)
    }

    @Test
    fun `dontoptimize, dontshrink and dontobfuscate fail, comments and keep rules do not`() {
        val text = """
            # -dontoptimize in a comment is fine
            -keep class studio.catdad.jr.Foo { *; }
              -dontoptimize
            -dontshrink # with a trailing comment
            -dontobfuscate
        """.trimIndent()
        val result = R8RulesAuditor.audit("proguard-rules.pro", text)
        assertEquals(List(3) { "r8.forbidden-directive" }, result.rules())
        assertTrue("line 3: -dontoptimize" in result.violations[0].what)
        assertTrue("line 4: -dontshrink" in result.violations[1].what)
        assertTrue("line 5: -dontobfuscate" in result.violations[2].what)
    }
}

/** Allowlist rules: what can never be allowlisted, and stale entries (docs/build/README.md). */
class AllowlistTest {

    @Test
    fun `forbidden permissions hard-denied dependencies and the emoji initializer are refused`() {
        assertNotNull(SecurityAllowList.notAllowlistable("permissions", "android.permission.INTERNET"))
        assertNotNull(SecurityAllowList.notAllowlistable("permissions", "android.permission.ACCESS_FINE_LOCATION"))
        assertNull(SecurityAllowList.notAllowlistable("permissions", "android.permission.VIBRATE"))
        assertNotNull(SecurityAllowList.notAllowlistable("dependencies", "com.squareup.okhttp3:okhttp"))
        assertNotNull(SecurityAllowList.notAllowlistable("dependencies", "com.squareup.okhttp3:okhttp:4.12.0"))
        assertNotNull(SecurityAllowList.notAllowlistable("dependencies", "okhttp"))
        assertNull(SecurityAllowList.notAllowlistable("dependencies", "file:libs/vendor.jar"))
        assertNotNull(SecurityAllowList.notAllowlistable("startupInitializers", "androidx.emoji2.text.EmojiCompatInitializer"))
        assertNotNull(SecurityAllowList.notAllowlistable("unminifiedBuildTypes", "release"))
        assertNull(SecurityAllowList.notAllowlistable("unminifiedBuildTypes", "nonMinifiedRelease"))
        assertNull(SecurityAllowList.notAllowlistable("exportedComponents", "studio.catdad.jr.launcher.HomeActivity"))
    }

    @Test
    fun `unused allowlist entries are violations`() {
        val list = allowlist(
            AllowCategory.PERMISSION to "android.permission.VIBRATE",
            AllowCategory.EXPORTED_COMPONENT to "com.example.Gone",
        )
        val result = SecurityReport.unusedAllowlistEntries(list, used = setOf("permissions:android.permission.VIBRATE"))
        assertEquals(listOf("allowlist.unused"), result.rules())
        assertTrue("exportedComponents.allow(\"com.example.Gone\"" in result.violations.single().what)
    }

    @Test
    fun `failure message is actionable`() {
        val violation = Violation("manifest.forbidden-permission", "what happened", "why it matters", "how to fix\nsecond line", "00-shared-platform §9.1")
        val message = SecurityReport.failureMessage(":app", "release", listOf(violation), "/tmp/report.txt")
        for (expected in listOf(
            "CatDad Jr security check FAILED for :app (release): 1 violation(s).",
            "1. [manifest.forbidden-permission] what happened",
            "Why:  why it matters",
            "Fix:  how to fix",
            "Spec: 00-shared-platform §9.1",
            "Full report: /tmp/report.txt",
            "Never weaken or bypass this check",
            "docs/build/README.md",
        )) {
            assertTrue(expected in message, "missing: $expected\n$message")
        }
    }
}

/** 00-shared-platform §9.6 check 5: a module must not undo the security lint configuration. */
class LintPolicyTest {

    private fun settings(
        abortOnError: Boolean = true,
        checkReleaseBuilds: Boolean = true,
        checkOnly: Set<String> = emptySet(),
        fatal: Set<String> = LintPolicy.requiredFatal,
        weaker: Map<String, Set<String>> = emptyMap(),
        baseline: File? = null,
        lintXml: List<File> = emptyList(),
    ) = LintPolicy.Settings(abortOnError, checkReleaseBuilds, checkOnly, fatal, weaker, baseline, lintXml)

    @Test
    fun `the convention configuration is intact`() {
        assertEquals(emptyList<String>(), LintPolicy.weakenings(settings()))
        assertEquals(emptyList<String>(), LintPolicy.weakenings(settings(weaker = mapOf("disable" to LintPolicy.NETWORK_LINT_IDS))))
        assertTrue(LintPolicy.SECURITY_LINT_IDS.containsAll(listOf("MissingExplicitUriGrant", "ExportedReceiver", "UnsafeIntentLaunch", "UnspecifiedImmutableFlag")))
        assertTrue(LintPolicy.SECURITY_LINT_IDS.intersect(LintPolicy.NETWORK_LINT_IDS).isEmpty())
    }

    @Test
    fun `every way of switching a security lint off is reported`() {
        assertEquals(1, LintPolicy.weakenings(settings(abortOnError = false)).size)
        assertEquals(1, LintPolicy.weakenings(settings(checkReleaseBuilds = false)).size)
        assertEquals(1, LintPolicy.weakenings(settings(checkOnly = setOf("HardcodedText"))).size)
        assertEquals(1, LintPolicy.weakenings(settings(baseline = File("lint-baseline.xml"))).size)
        assertEquals(1, LintPolicy.weakenings(settings(fatal = LintPolicy.requiredFatal - "ExportedReceiver")).size)
        for (set in listOf("disable", "ignore", "informational", "warning", "error")) {
            val problems = LintPolicy.weakenings(settings(weaker = mapOf(set to setOf("UnsafeIntentLaunch", "HardcodedText"))))
            assertEquals(1, problems.size, set)
            assertTrue("lint.$set" in problems.single() && "UnsafeIntentLaunch" in problems.single() && "HardcodedText" !in problems.single())
        }
        assertEquals(1, LintPolicy.weakenings(settings(weaker = mapOf("disable" to setOf("UnknownIssueId")))).size)
    }

    @Test
    fun `lint xml files may not touch security checks`(@TempDir dir: File) {
        val harmless = File(dir, "harmless.xml").apply { writeText("""<lint><issue id="HardcodedText" severity="ignore" /></lint>""") }
        val weak = File(dir, "weak.xml").apply { writeText("""<lint><issue id="HardcodedText, ExportedReceiver" severity="ignore" /></lint>""") }
        val all = File(dir, "all.xml").apply { writeText("""<lint><issue id="all" severity="warning" /></lint>""") }
        val broken = File(dir, "broken.xml").apply { writeText("<lint>") }
        assertEquals(emptyList<String>(), LintPolicy.weakenings(settings(lintXml = listOf(harmless))))
        assertTrue("ExportedReceiver" in LintPolicy.weakenings(settings(lintXml = listOf(weak))).single())
        assertTrue("[all]" in LintPolicy.weakenings(settings(lintXml = listOf(all))).single())
        assertEquals(1, LintPolicy.weakenings(settings(lintXml = listOf(broken))).size)
    }
}

/** The files in templates/app are what app work packages copy: they must match what :sample proves. */
class TemplatesTest {

    @Test
    fun `sample uses the templates unchanged`() {
        val sample = File(Fixtures.repoRoot, "sample")
        for (path in listOf(
            "src/main/AndroidManifest.xml",
            "src/main/res/xml/data_extraction_rules.xml",
            "src/main/res/xml/file_paths.xml",
            "proguard-rules.pro",
        )) {
            assertEquals(Fixtures.template(path).readText(), File(sample, path).readText(), "sample/$path differs from templates/app/$path")
        }
    }

    /** WP-C08: the template's guard test is a file to copy too; only its package line changes. */
    @Test
    fun `sample ships the template's guard test, with its own package`() {
        val template = Fixtures.template("src/test/kotlin/AppGuardsTest.kt").readText()
        val placeholder = "package studio.catdad.jr.template"
        assertEquals(1, template.split(placeholder).size - 1, "the template has one package line")
        val sample = File(Fixtures.repoRoot, "sample/src/test/kotlin/studio/catdad/jr/sample/AppGuardsTest.kt")
        assertTrue(sample.isFile, "sample has no AppGuardsTest.kt")
        assertEquals(template.replace(placeholder, "package studio.catdad.jr.sample"), sample.readText(), "sample's AppGuardsTest.kt differs from the template")
        // What makes it a guard: every class of the module, and the real check.
        assertTrue("CompiledClasses.of(MainActivity::class.java, packagePath = \"\")" in template)
        assertTrue("DiagnosticsCallGuard.assertConstantArguments(classes)" in template)
    }

    @Test
    fun `the template's guard test is what catdad_security asks every app for`() {
        val template = Fixtures.template("src/test/kotlin/AppGuardsTest.kt").readText()
        assertEquals(emptyList<Violation>(), GuardAuditor.auditGuardTests(listOf("AppGuardsTest.kt" to template)).violations)
        // The parent sections are the app's sub-package `parent`, for the window rule and for the exit rule.
        assertTrue("ParentUiClassGuard.assertNoRawWindows(MainActivity::class.java, packagePath = parentPackage)" in template)
        assertTrue("ParentExitGuard.assertGatedExits(MainActivity::class.java, packagePath = parentPackage, allowed = gatedExits)" in template)
        assertTrue("substringBeforeLast('.').replace('.', '/') + \"/parent\"" in template)
        // Out of the box no way out is allowed.
        assertTrue("private val gatedExits: List<GatedExit> = emptyList()" in template)
    }

    @Test
    fun `sample keeps its parent sections in the parent sub-package`() {
        val sources = File(Fixtures.repoRoot, "sample/src/main/kotlin/studio/catdad/jr/sample")
        val configs = sources.walkTopDown().filter { it.isFile && it.extension == "kt" && "ParentAreaConfig(" in it.readText() }.toList()
        assertTrue(configs.isNotEmpty(), "sample has a ParentAreaConfig")
        for (file in configs) {
            assertEquals("parent", file.parentFile.name, "${file.name} builds the parent sections outside the parent package")
            assertTrue("package studio.catdad.jr.sample.parent\n" in file.readText().replace("\r\n", "\n"), file.name)
        }
    }

    @Test
    fun `every template header cites the spec`() {
        for (path in listOf(
            "src/main/AndroidManifest.xml",
            "src/main/res/xml/data_extraction_rules.xml",
            "src/main/res/xml/file_paths.xml",
            "proguard-rules.pro",
            "src/test/kotlin/AppGuardsTest.kt",
        )) {
            val text = Fixtures.template(path).readText()
            assertTrue("docs/specs/00-shared-platform.md §" in text, path)
        }
    }

    @Test
    fun `template manifest source passes the application rules`() {
        // The source manifest has no AndroidX entries yet; the merged one is proven by :sample and the TestKit tests.
        // The merger adds the package and <uses-sdk> (the level of the build file): added here the same way.
        val xml = Fixtures.template("src/main/AndroidManifest.xml").readText().replace("\${applicationId}", Fixtures.PACKAGE)
        val merged = xml.replace("<manifest ", """<manifest package="${Fixtures.PACKAGE}" """).replaceFirst("<application", Fixtures.USES_SDK + "\n    <application")
        assertTrue("<uses-sdk" !in xml && "<uses-sdk" in merged)
        val model = ManifestParser.parse(merged.byteInputStream())
        val result = ManifestAuditor.audit(model, ManifestPolicy(ModuleKind.APPLICATION, debuggable = false, allowlist = Allowlist.NONE, targetSdk = Fixtures.TARGET_SDK))
        // The only finding is the emoji2 removal marker, which is not a real initializer entry.
        assertEquals(emptyList<Violation>(), result.violations)
        assertEquals(listOf("@xml/file_paths"), model.fileProviderPathResources)
    }
}
