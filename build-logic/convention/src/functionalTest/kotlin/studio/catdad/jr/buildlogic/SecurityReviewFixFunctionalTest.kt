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
 * Plants for the findings of the WP-C01 security review (docs/agents/briefs/WP-C01-fix1.md). Each plant
 * passed the checks before the fix; each must fail them now. Like [SecurityPluginFunctionalTest], one
 * fixture build holds a module per plant and runs once with `--continue`.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityReviewFixFunctionalTest {

    private lateinit var fixture: Fixture
    private lateinit var result: BuildResult

    /** A stub class file (no code) under OkHttp's package name; the bytes are parsed, never loaded. */
    private val okhttpClass = mapOf("okhttp3/OkHttpClient.class" to Fixture.classFile("okhttp3/OkHttpClient"))

    @BeforeAll
    fun buildFixture() {
        fixture = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "review"))
        with(fixture) {
            val manifest = templateManifest
            // --- passes ----------------------------------------------------------------------------
            app(
                "lock-apps",
                manifest = manifest.insertBeforeApplication(
                    """<uses-permission android:name="android.permission.LOCK_APPS" />
                    <uses-permission android:name="android.permission.VIBRATE" />""",
                ).insertIntoApplication(HOME_ACTIVITY),
                buildExtra = """
                    catdadSecurity {
                        permissions.allow("android.permission.LOCK_APPS", reason = "04-catdad-launcher §4.6")
                        permissions.allow("android.permission.VIBRATE", reason = "04-catdad-launcher §7")
                        exportedComponents.allow("fixture.lockapps.HomeActivity", reason = "04-catdad-launcher: HOME activity")
                    }
                """,
            )

            // --- B1: namespace tricks ------------------------------------------------------------
            app(
                "ns-element",
                manifest = manifest.declareNamespace("x", "urn:fixture:x")
                    .insertBeforeApplication("""<x:uses-permission android:name="android.permission.INTERNET" />""")
                    .insertIntoApplication("""<x:receiver android:name=".HiddenReceiver" android:exported="true" />"""),
            )
            app(
                "ns-private",
                manifest = manifest.declareNamespace("p", PRIVATE_ANDROID_NS)
                    .insertIntoApplication("""<receiver android:name=".PrvReceiver" p:exported="true" />"""),
            )

            // --- H1: aapt2 parameters through the variant API --------------------------------------
            app(
                "aapt-variant",
                buildExtra = """androidComponents { onVariants { it.androidResources.aaptAdditionalParameters.add("--debug-mode") } }""",
            )

            // --- H3 / M2: files() jars of other modules, content scan -------------------------------
            writeBytes("jvm-files/libs/clean.jar", jar(mapOf("fixture/Util.class" to Fixture.classFile("fixture/Util"))))
            module(
                "jvm-files",
                """plugins { id("java-library"); id("catdad.security") }
                dependencies { implementation(files("libs/clean.jar")) }
                catdadSecurity { dependencies.allow("file:libs/clean.jar", reason = "fixture: vendored jar") }""",
            )
            app("uses-jvm-files", dependencies = """implementation(project(":jvm-files"))""")
            writeBytes("jvm-files-okhttp/libs/okhttp-stub.jar", jar(okhttpClass))
            module(
                "jvm-files-okhttp",
                """plugins { id("java-library"); id("catdad.security") }
                dependencies { implementation(files("libs/okhttp-stub.jar")) }
                catdadSecurity { dependencies.allow("file:libs/okhttp-stub.jar", reason = "fixture: vendored jar") }""",
            )
            app("uses-jvm-files-okhttp", dependencies = """implementation(project(":jvm-files-okhttp"))""")
            stubJar("fixture.innocent", "utils", "1.0", entries = okhttpClass)
            app("shaded-okhttp", dependencies = """implementation("fixture.innocent:utils:1.0")""")
            writeBytes("local-okhttp/libs/net.jar", jar(okhttpClass))
            app(
                "local-okhttp",
                dependencies = """implementation(files("libs/net.jar"))""",
                buildExtra = """catdadSecurity { dependencies.allow("file:libs/net.jar", reason = "fixture: vendored jar") }""",
            )

            // --- H3: dynamic-feature modules are audited --------------------------------------------
            app("feature-base", buildExtra = """android { dynamicFeatures += setOf(":feature") }""")
            module(
                "feature",
                """plugins { id("com.android.dynamic-feature"); id("catdad.security") }
                android {
                    namespace = "fixture.feature"
                    compileSdk { version = release(37) { minorApiLevel = 1 } }
                    defaultConfig { minSdk = 36 }
                }
                dependencies { implementation(project(":feature-base")) }""",
                """<manifest xmlns:android="http://schemas.android.com/apk/res/android"
                    xmlns:dist="http://schemas.android.com/apk/distribution">
                    <dist:module dist:instant="false" dist:title="@string/app_name">
                        <dist:delivery><dist:on-demand /></dist:delivery>
                        <dist:fusing dist:include="true" />
                    </dist:module>
                    <application><receiver android:name=".FeatureReceiver" android:exported="true" /></application>
                </manifest>""",
            )

            // --- M1: shared UID, test-only, instrumentation --------------------------------------
            app("shared-uid", manifest = manifest.replaceFirst("<manifest ", """<manifest android:sharedUserId="fixture.shared" """))
            app(
                "test-only",
                manifest = manifest.replaceFirst("android:allowBackup=\"true\"", "android:allowBackup=\"true\"\n        android:testOnly=\"true\""),
            )
            app(
                "instrumentation",
                manifest = manifest.insertBeforeApplication(
                    """<instrumentation android:name="fixture.Runner" android:targetPackage="fixture.instrumentation" />""",
                ),
            )

            // --- M3: privileged components cannot be allowlisted as exported -----------------------
            app(
                "vpn-allowlisted",
                manifest = manifest.insertIntoApplication(
                    """<service android:name=".Vpn" android:exported="true" android:permission="android.permission.BIND_VPN_SERVICE">
                        <intent-filter><action android:name="android.net.VpnService" /></intent-filter>
                    </service>""",
                ),
                buildExtra = """catdadSecurity { exportedComponents.allow("fixture.vpnallowlisted.Vpn", reason = "we really want it") }""",
            )

            // --- L1: inline suppressions of security lints ---------------------------------------
            app("suppress-code")
            write(
                "suppress-code/src/main/java/fixture/Suppressed.java",
                "package fixture;\n\n@android.annotation.SuppressLint({\"HardcodedText\", \"ExportedReceiver\"})\nclass Suppressed {}\n",
            )
            app(
                "suppress-manifest",
                manifest = manifest.replaceFirst(
                    "android:theme=\"@style/Theme.CatDadJr\">",
                    "android:theme=\"@style/Theme.CatDadJr\"\n        tools:ignore=\"HardcodedText,ExportedReceiver\">",
                ),
            )

            // --- L3: consumer R8 rules of a dependency ---------------------------------------------
            stubAar(
                "fixture.vendor:rulelib:1.0",
                namespace = "fixture.vendor.rulelib",
                // With a minSdk, so that the merger implies no permissions for an "old" library.
                manifest = """<manifest xmlns:android="http://schemas.android.com/apk/res/android"><uses-sdk android:minSdkVersion="23" /></manifest>""",
                rootEntries = mapOf("proguard.txt" to "-keep class fixture.vendor.** { *; }\n-dontoptimize\n".toByteArray()),
            )
            app("consumer-rules", dependencies = """implementation("fixture.vendor:rulelib:1.0")""")

            // --- WP-C03 review L3: test code on app classpaths -----------------------------------
            // androidx.test:core as it arrives: its manifest merges REORDER_TASKS and three exported
            // InstrumentationActivityInvoker activities with a LAUNCHER filter (themes left out: no resources here).
            stubAar(
                "androidx.test:core:1.7.0",
                namespace = "androidx.test.core",
                manifest = """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
                    <uses-sdk android:minSdkVersion="21" />
                    <uses-permission android:name="android.permission.REORDER_TASKS" />
                    <application>""" + listOf("BootstrapActivity", "EmptyActivity", "EmptyFloatingActivity").joinToString("") {
                    """<activity android:name="androidx.test.core.app.InstrumentationActivityInvoker${'$'}$it" android:exported="true">
                        <intent-filter android:priority="-100"><category android:name="android.intent.category.LAUNCHER" /></intent-filter>
                    </activity>"""
                } + "</application></manifest>",
            )
            stubJar("junit", "junit", "4.13.2")
            // A stand-in for the real test-support module, at the same project path.
            module(
                "core:testing",
                """plugins { id("catdad.android.library") }
                android { namespace = "fixture.core.testing" }
                dependencies {
                    api("androidx.test:core:1.7.0")
                    api("junit:junit:4.13.2")
                }""",
                "<manifest />",
            )
            app("ships-test-code", dependencies = """implementation(project(":core:testing"))""")
            app("debug-test-code", dependencies = """debugImplementation(project(":core:testing"))""")
            app("ships-junit", dependencies = """implementation("junit:junit:4.13.2")""")
            finish()
        }
        result = fixture.runAndFail("catdadSecurityCheck", "--continue")
    }

    private fun outcome(task: String): TaskOutcome? = result.task(task)?.outcome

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

    @Test
    fun `M3 LOCK_APPS, VIBRATE and the HOME activity stay allowable`() {
        assertEquals(TaskOutcome.SUCCESS, outcome(":lock-apps:catdadSecurityCheckRelease"))
        val report = fixture.reportOf("lock-apps", "release")
        assertTrue("android.permission.LOCK_APPS  [allowlisted: 04-catdad-launcher §4.6]" in report, report)
    }

    @Test
    fun `B1 a namespaced element is read by its local name and fails`() {
        assertFails(
            "ns-element", "release",
            "[manifest.foreign-namespace] Namespace trick in the manifest: element <uses-permission> is in namespace \"urn:fixture:x\"",
            "element <receiver> is in namespace \"urn:fixture:x\"",
            "[manifest.forbidden-permission] Forbidden permission in the merged manifest: android.permission.INTERNET",
            "[manifest.exported-component] Exported component in the merged manifest: <receiver> fixture.nselement.HiddenReceiver",
        )
    }

    @Test
    fun `B1 the private android namespace counts as android and fails`() {
        assertFails(
            "ns-private", "release",
            "[manifest.foreign-namespace]",
            "attribute exported is in namespace \"$PRIVATE_ANDROID_NS\"",
            "[manifest.exported-component] Exported component in the merged manifest: <receiver> fixture.nsprivate.PrvReceiver",
        )
    }

    @Test
    fun `H1 aapt2 parameters added through the variant API fail the check`() {
        assertFails("aapt-variant", "release", "[aapt2.additional-parameters] The variant passes extra parameters to aapt2: [--debug-mode]")
        assertFails("aapt-variant", "debug", "[aapt2.additional-parameters]")
    }

    @Test
    fun `H3 a files() jar of another module is audited by the app`() {
        assertEquals(TaskOutcome.SUCCESS, outcome(":jvm-files:catdadSecurityCheckJvm"))
        assertFails(
            "uses-jvm-files", "release",
            "[dependency.local-file] Local file dependency on the runtime classpath: jvm-files/libs/clean.jar",
        )
    }

    @Test
    fun `H3 M2 an okhttp jar added with files() fails although the file is allowlisted`() {
        assertFails(
            "jvm-files-okhttp", "jvm",
            "[dependency.denied-content] OkHttp (network client) code inside a runtime classpath archive: okhttp3/OkHttpClient.class",
            "also not with a file: entry",
        )
        // The app that consumes the module cannot be built either: its classpath needs the module's jar.
        assertFalse(outcome(":uses-jvm-files-okhttp:catdadSecurityCheckRelease") == TaskOutcome.SUCCESS)
        assertFails(
            "local-okhttp", "release",
            "[dependency.denied-content] OkHttp (network client) code inside a runtime classpath archive: okhttp3/OkHttpClient.class",
            "also not with a file: entry",
        )
    }

    @Test
    fun `H3 a dynamic-feature module is audited, its dist module element is allowed`() {
        val message = assertFails(
            "feature", "release",
            "[manifest.exported-component] Exported component in the merged manifest: <receiver> fixture.feature.FeatureReceiver",
        )
        assertFalse("foreign-namespace" in message, message)
        assertTrue("dynamic-feature module" in fixture.reportOf("feature", "release"))
    }

    @Test
    fun `M2 okhttp classes under innocent coordinates fail`() {
        assertFails(
            "shaded-okhttp", "release",
            "[dependency.denied-content] OkHttp (network client) code inside a runtime classpath archive: okhttp3/OkHttpClient.class in fixture.innocent:utils:1.0",
        )
    }

    @Test
    fun `M1 shared UID fails, test-only and instrumentation fail in release only`() {
        assertFails("shared-uid", "debug", "[manifest.shared-user-id] <manifest> has android:sharedUserId=\"fixture.shared\"")
        assertFails("test-only", "release", "[manifest.test-only]")
        assertEquals(TaskOutcome.SUCCESS, outcome(":test-only:catdadSecurityCheckDebug"))
        assertFails("instrumentation", "release", "[manifest.instrumentation] <instrumentation> fixture.Runner")
        assertEquals(TaskOutcome.SUCCESS, outcome(":instrumentation:catdadSecurityCheckDebug"))
    }

    @Test
    fun `M3 an allowlisted exported VpnService still fails`() {
        assertFails("vpn-allowlisted", "release", "[manifest.exported-privileged]", "fixture.vpnallowlisted.Vpn")
    }

    @Test
    fun `L1 inline suppressions of security lints fail, other suppressions do not`() {
        val code = assertFails(
            "suppress-code", "release",
            "[lint.security-suppression] src/main/java/fixture/Suppressed.java line 3 suppresses the security lint ExportedReceiver.",
        )
        assertFalse("HardcodedText" in code, code)
        val manifest = assertFails(
            "suppress-manifest", "release",
            "[lint.security-suppression] src/main/AndroidManifest.xml line",
            "suppresses the security lint ExportedReceiver.",
        )
        assertFalse("lint HardcodedText" in manifest, manifest)
    }

    @Test
    fun `L3 a dependency's consumer rules with -dontoptimize fail`() {
        val message = assertFails("consumer-rules", "release", "[r8.forbidden-directive] consumer rules", "proguard.txt line 2: -dontoptimize")
        assertTrue("1 violation(s)" in message, message)
    }

    @Test
    fun `WP-C03 L3 test code on a shipping app's classpath fails by name`() {
        val prefix = "[dependency.test-code] Test code on the runtime classpath of a shipping app variant:"
        assertFails(
            "ships-test-code", "release",
            "$prefix project :core:testing (",
            "- the test-support module (fakes and test helpers; test configurations only)",
            "$prefix androidx.test:core:1.7.0 - AndroidX Test (androidx.test*)",
            "$prefix junit:junit:4.13.2 - JUnit 4 (junit:junit)",
            "Declare it with testImplementation or androidTestImplementation only",
        )
        assertFails("ships-junit", "release", "$prefix junit:junit:4.13.2 - JUnit 4 (junit:junit)")
        // JUnit merges nothing into a debug build: in debuggable variants, test frameworks are caught by what they
        // merge into the manifest (next test), and only the test-support module is denied by name.
        assertEquals(TaskOutcome.SUCCESS, outcome(":ships-junit:catdadSecurityCheckDebug"))
    }

    @Test
    fun `WP-C03 L3 debugImplementation of the test-support module fails the debug build, by name and by its test activities`() {
        assertFails(
            "debug-test-code", "debug",
            "[dependency.test-code] Test code on the runtime classpath of a debuggable app variant: project :core:testing (",
            "[manifest.exported-component] Exported component in the merged manifest: <activity> " +
                "androidx.test.core.app.InstrumentationActivityInvoker\$BootstrapActivity",
            "androidx.test.core.app.InstrumentationActivityInvoker\$EmptyActivity",
            "androidx.test.core.app.InstrumentationActivityInvoker\$EmptyFloatingActivity",
            "[manifest.unlisted-permission] Permission not allowed for this module: android.permission.REORDER_TASKS",
        )
        assertEquals(TaskOutcome.SUCCESS, outcome(":debug-test-code:catdadSecurityCheckRelease"))
        // The test-support library itself is no app: test frameworks are what it is made of.
        assertEquals(TaskOutcome.SUCCESS, outcome(":core:testing:catdadSecurityCheckRelease"))
    }

    private fun String.declareNamespace(prefix: String, uri: String): String {
        val anchor = "xmlns:tools=\"http://schemas.android.com/tools\""
        assertTrue(anchor in this)
        return replaceFirst(anchor, "$anchor\n    xmlns:$prefix=\"$uri\"")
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
        const val PRIVATE_ANDROID_NS = "http://schemas.android.com/apk/prv/res/android"
        val HOME_ACTIVITY = """<activity android:name=".HomeActivity" android:exported="true">
                <intent-filter>
                    <action android:name="android.intent.action.MAIN" />
                    <category android:name="android.intent.category.HOME" />
                    <category android:name="android.intent.category.DEFAULT" />
                </intent-filter>
            </activity>"""
    }
}
