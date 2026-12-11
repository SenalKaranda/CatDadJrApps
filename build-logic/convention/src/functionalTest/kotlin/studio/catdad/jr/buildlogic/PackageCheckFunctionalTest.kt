package studio.catdad.jr.buildlogic

import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * The release package check (00-shared-platform §9.6(6), WP-C01 review H1, H2, Nit): real APKs and AABs
 * are built with the SDK's aapt2 and audited. The debug variant is built: release packaging needs
 * lintVitalRelease, which needs lint jars that the offline stub repository does not have (and the build
 * refuses `-x lintVitalRelease`). The package check runs the same code for both; CI runs it on the release
 * APK and AAB of :sample. That `assemble*` and `bundle*` depend on the checks is shown in
 * [SecurityConfigurationFunctionalTest].
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PackageCheckFunctionalTest {

    private lateinit var fixture: Fixture

    @BeforeAll
    fun buildFixture() {
        fixture = Fixture(File(checkNotNull(System.getProperty("catdad.fixtureDir")), "package"))
        with(fixture) {
            // bundletool needs a version code.
            app("pkg-good", buildExtra = VERSION)
            // WP-C07 re-review, LOW 1: the package check accepts only attributes whose raw string and typed value
            // are one reading. These are values that aapt2 unescapes, keeps as an empty string or compiles to a
            // number: what it really writes must pass.
            app("pkg-values", manifest = templateManifest.insertIntoApplication(VALUES), buildExtra = VERSION)
            // H2: a manifest transform registered after catdad.security's (a plugin, a build script) runs
            // after the merged-manifest check, so only the package check can see what it adds.
            app("pkg-transform", buildExtra = VERSION + LATE_TRANSFORM)
            // N5: a later transform points dataExtractionRules at another XML resource (the FileProvider
            // paths). The source audit only judges files whose root is <data-extraction-rules>; the device
            // would read file_paths.xml as backup rules, which exclude nothing.
            app("pkg-rules", buildExtra = VERSION + LATE_RULES_TRANSFORM)
            // Fix pass 3 (owner decision (d), 00 §4): code where the platform does not load it, and an unlisted library.
            app("pkg-code", buildExtra = VERSION)
            // Fix pass 4: a Java resource named like a DEX slot (as the reviewer did with Compose's inspector DEX),
            // a .so among the Java resources, and a dependency jar that carries a root DEX. classes42.dex, not
            // classes2.dex: debug builds are multidex and packaging stops on the duplicate entry. The release case
            // (R8 writes one DEX, the resource ships as classes2.dex) was run on :sample and fails the same way.
            app("pkg-javares", buildExtra = VERSION)
            writeBytes("pkg-javares/src/main/resources/classes42.dex", DEX)
            app("pkg-javaso", buildExtra = VERSION)
            writeBytes("pkg-javaso/src/main/resources/libjava.so", elf())
            writeBytes("pkg-javaso/src/main/resources/lib/arm64-v8a/libjavalib.so", elf())
            stubJar("fixture.code", "dexres", "1.0", mapOf("classes42.dex" to DEX, "libroot.so" to elf(), "lib/arm64-v8a/libdep.so" to elf()))
            app("pkg-depdex", buildExtra = VERSION, dependencies = "implementation(\"fixture.code:dexres:1.0\")")
            writeBytes("pkg-code/src/main/assets/payload.dex", DEX)
            writeBytes("pkg-code/src/main/assets/blob.bin", DEX) // DEX by content, whatever the name
            writeBytes("pkg-code/src/main/res/raw/plugin.jar", jar(mapOf("classes.dex" to DEX)))
            writeBytes("pkg-code/src/main/assets/libhidden.so", elf())
            writeBytes("pkg-code/src/main/jniLibs/arm64-v8a/libevil.so", elf())
            // Java resources land at the APK root and in base/root/ of the AAB, which bundletool copies to the root.
            // (bundletool itself refuses root/classes9.dex; PackageContentsTest has that plant.)
            writeBytes("pkg-code/src/main/resources/plugin/code.dex", DEX)
            finish()
        }
    }

    @Test
    fun `the template app's APK and AAB pass the package check`() {
        val result = fixture.run(":pkg-good:catdadPackageCheckDebugApk", ":pkg-good:catdadPackageCheckDebugBundle")
        assertEquals(TaskOutcome.SUCCESS, result.task(":pkg-good:catdadPackageCheckDebugApk")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":pkg-good:catdadPackageCheckDebugBundle")?.outcome)
        val apkReport = File(fixture.dir, "pkg-good/build/reports/catdad-security/debug-apk.txt").readText()
        assertTrue("Result: PASS" in apkReport, apkReport)
        assertTrue("aapt2 dump badging agrees" in apkReport, apkReport)
        val bundleReport = File(fixture.dir, "pkg-good/build/reports/catdad-security/debug-bundle.txt").readText()
        assertTrue("[base module of pkg-good-debug.aab]" in bundleReport, bundleReport)
        // N5: the shipped rules were resolved through the resource table and audited.
        assertTrue("dataExtractionRules @0x7f" in apkReport && "res/xml/data_extraction_rules.xml" in apkReport, apkReport)
        assertTrue("dataExtractionRules @0x7f" in bundleReport && "res/xml/data_extraction_rules.xml" in bundleReport, bundleReport)
        assertTrue("Result: PASS" in bundleReport, bundleReport)
    }

    @Test
    fun `values that aapt2 unescapes, keeps empty or compiles to numbers have one reading and pass`() {
        val result = fixture.run(":pkg-values:catdadPackageCheckDebugApk", ":pkg-values:catdadPackageCheckDebugBundle")
        assertEquals(TaskOutcome.SUCCESS, result.task(":pkg-values:catdadPackageCheckDebugApk")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":pkg-values:catdadPackageCheckDebugBundle")?.outcome)
        for (report in listOf("debug-apk.txt", "debug-bundle.txt")) {
            val text = File(fixture.dir, "pkg-values/build/reports/catdad-security/$report").readText()
            assertTrue("Result: PASS" in text, text)
        }
        // The values reached packaging: they are in the manifest that the merged-manifest check handed on.
        val merged = fixture.verifiedManifestOf("pkg-values", "debug").readText()
        for (name in VALUE_NAMES) assertTrue("android:name=\"fixture.value.$name\"" in merged, "$name is missing in:\n$merged")
    }

    @Test
    fun `H2 a later manifest transform is caught in the APK and the AAB`() {
        val result = fixture.runAndFail(
            ":pkg-transform:catdadPackageCheckDebugApk", ":pkg-transform:catdadPackageCheckDebugBundle", "--continue",
        )
        // The merged-manifest check ran before the transform and passed (UP-TO-DATE when an earlier test built
        // the module).
        assertTrue(result.task(":pkg-transform:catdadSecurityCheckDebug")?.outcome in PASSED, result.output)
        for (task in listOf("catdadPackageCheckDebugApk", "catdadPackageCheckDebugBundle")) {
            assertEquals(TaskOutcome.FAILED, result.task(":pkg-transform:$task")?.outcome, task)
        }
        val output = result.output
        assertTrue("CatDad Jr security check FAILED for :pkg-transform (debug APK)" in output, output)
        assertTrue("CatDad Jr security check FAILED for :pkg-transform (debug bundle)" in output, output)
        assertTrue("[manifest.forbidden-permission] Forbidden permission in the merged manifest: android.permission.INTERNET" in output, output)
        assertTrue("The package was deleted: pkg-transform-debug.apk" in output, output)
        assertFalse(File(fixture.dir, "pkg-transform/build/outputs/bundle/debug/pkg-transform-debug.aab").exists())
    }

    @Test
    fun `N2 packaging alone runs the package check, which deletes the unaudited APK`() {
        val result = fixture.runAndFail(":pkg-transform:packageDebug")
        assertEquals(TaskOutcome.FAILED, result.task(":pkg-transform:catdadPackageCheckDebugApk")?.outcome)
        assertTrue("The package was deleted: pkg-transform-debug.apk. After fixing the finding, run ./gradlew clean" in result.output, result.output)
        val apkDir = File(fixture.dir, "pkg-transform/build/outputs/apk/debug")
        assertEquals(emptyList<String>(), apkDir.list()?.toList().orEmpty())
    }

    @Test
    fun `N5 rules that the manifest points at after the source audit are audited in the APK and the AAB`() {
        val result = fixture.runAndFail(":pkg-rules:catdadPackageCheckDebugApk", ":pkg-rules:catdadPackageCheckDebugBundle", "--continue")
        assertTrue(result.task(":pkg-rules:catdadSecurityCheckDebug")?.outcome in PASSED, result.output)
        for (task in listOf("catdadPackageCheckDebugApk", "catdadPackageCheckDebugBundle")) {
            assertEquals(TaskOutcome.FAILED, result.task(":pkg-rules:$task")?.outcome, task)
        }
        val output = result.output
        assertTrue("[backup.not-data-extraction-rules] pkg-rules-debug.apk!/res/xml/file_paths.xml has root element <paths>" in output, output)
        assertTrue("[backup.not-data-extraction-rules] base module of pkg-rules-debug.aab!/res/xml/file_paths.xml has root element <paths>" in output, output)
    }

    @Test
    fun `F1 the universal APK made from the bundle is audited, and deleted when it fails`() {
        val result = fixture.runAndFail(":pkg-transform:packageDebugUniversalApk")
        assertEquals(TaskOutcome.FAILED, result.task(":pkg-transform:catdadPackageCheckDebugUniversalApk")?.outcome)
        assertTrue("CatDad Jr security check FAILED for :pkg-transform (debug APKs of packageDebugUniversalApk)" in result.output, result.output)
        assertTrue("Forbidden permission in the merged manifest: android.permission.INTERNET" in result.output, result.output)
        val dir = File(fixture.dir, "pkg-transform/build/outputs/apk_from_bundle/debug")
        assertEquals(emptyList<String>(), dir.list()?.filter { it.endsWith(".apk") }.orEmpty())
    }

    @Test
    fun `F0 DEX and native code outside their slots fail in the APK and the AAB`() {
        val result = fixture.runAndFail(":pkg-code:catdadPackageCheckDebugApk", ":pkg-code:catdadPackageCheckDebugBundle", "--continue")
        val output = result.output
        for (expected in listOf(
            "[package.dex-location] pkg-code-debug.apk: assets/payload.dex is DEX",
            "[package.dex-location] pkg-code-debug.apk: assets/blob.bin is DEX",
            "[package.nested-code] pkg-code-debug.apk: res/raw/plugin.jar is an archive that holds DEX or ART code (classes.dex)",
            "[package.native-location] pkg-code-debug.apk: assets/libhidden.so is native code outside lib/<abi>/",
            "[package.native-library] pkg-code-debug.apk: lib/arm64-v8a/libevil.so is not on the native-library list",
            "[package.dex-location] pkg-code-debug.apk: plugin/code.dex is DEX",
            "[package.dex-location] pkg-code-debug.aab: base/root/plugin/code.dex is DEX",
            "[package.dex-location] pkg-code-debug.aab: base/assets/payload.dex is DEX",
            "[package.native-library] pkg-code-debug.aab: base/lib/arm64-v8a/libevil.so is not on the native-library list",
        )) {
            assertTrue(expected in output, expected + "\n" + output)
        }
    }

    @Test
    fun `F4 a Java resource that would be packaged as DEX or native code fails, also from a dependency`() {
        val own = fixture.runAndFail(":pkg-javares:catdadPackageCheckDebugApk").output
        assertTrue("[package.java-resource-code] merged Java resources: classes42.dex (DEX or ART code) is a Java resource that would be packaged as code" in own, own)
        assertTrue("[package.dex-mismatch] pkg-javares-debug.apk: the package holds" in own, own)
        val dependency = fixture.runAndFail(":pkg-depdex:catdadPackageCheckDebugApk").output
        assertTrue("[package.java-resource-code] merged Java resources: classes42.dex (DEX or ART code)" in dependency, dependency)
        assertTrue("[package.dex-mismatch] pkg-depdex-debug.apk" in dependency, dependency)
        // The jar's lib/<abi>/ .so is merged as a native library and stopped by the list; its root libroot.so is dropped.
        assertTrue("[package.native-library] pkg-depdex-debug.apk: lib/arm64-v8a/libdep.so is not on the native-library list" in dependency, dependency)
        assertFalse("libroot.so" in dependency, dependency)
    }

    @Test
    fun `F4 an so file among the Java resources of the module is not packaged at all`() {
        // AGP drops .so files from the module's Java resources (at the root and under lib/<abi>/), so the package
        // holds no native code and the check passes. If AGP ever packaged them, the Java-resource scan and the
        // native-library list would stop the build (PackageContentsTest has the scanner plant).
        val result = fixture.run(":pkg-javaso:catdadPackageCheckDebugApk", ":pkg-javaso:catdadPackageCheckDebugBundle")
        for (pkg in listOf("apk/debug/pkg-javaso-debug.apk", "bundle/debug/pkg-javaso-debug.aab")) {
            val names = java.util.zip.ZipFile(File(fixture.dir, "pkg-javaso/build/outputs/$pkg")).use { zip -> zip.entries().toList().map { it.name } }
            assertTrue(names.none { it.endsWith(".so") }, "$pkg: $names " + result.output)
        }
    }

    private fun String.insertIntoApplication(element: String): String {
        assertTrue("    </application>" in this)
        return replaceFirst("    </application>", "        $element\n    </application>")
    }

    private companion object {
        /**
         * `<meta-data>` values of every shape (measured with the aapt2 of AGP 9.5.3 and of build-tools 37.0.0): text
         * with escapes, which aapt2 resolves and then writes as both the raw and the typed string; an empty string
         * and one with spaces, written the same way; and numbers and a boolean, written as typed values without a
         * raw string.
         */
        private val VALUE_PLANTS = listOf(
            "escaped" to """It\'s \&quot;quoted\&quot; \\ \n \u0041 \@x \?y""",
            "empty" to "",
            "spaces" to "  two  ",
            "decimal" to "12",
            "hex" to "0x10",
            "float" to "1.5",
            "boolean" to "true",
        )
        val VALUE_NAMES = VALUE_PLANTS.map { it.first }
        val VALUES = VALUE_PLANTS.joinToString("\n        ") { (name, value) -> """<meta-data android:name="fixture.value.$name" android:value="$value" />""" }

        val DEX = byteArrayOf(0x64, 0x65, 0x78, 0x0a, 0x30, 0x33, 0x39, 0x00) + ByteArray(104)

        /** A minimal 64-bit ELF header with one 16 KB-aligned LOAD segment (no code). */
        fun elf(): ByteArray {
            val buffer = java.nio.ByteBuffer.allocate(64 + 56).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            buffer.put(byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 2, 1, 1))
            buffer.putShort(16, 3).putShort(18, 183).putInt(20, 1) // ET_DYN, EM_AARCH64, EV_CURRENT
            buffer.putLong(32, 64).putShort(52, 64).putShort(54, 56).putShort(56, 1)
            buffer.putInt(64, 1).putLong(64 + 48, 16384)
            return buffer.array()
        }

        val PASSED = setOf(TaskOutcome.SUCCESS, TaskOutcome.UP_TO_DATE)
        val LATE_RULES_TRANSFORM = """
            abstract class SwapRules : DefaultTask() {
                @get:InputFile abstract val input: RegularFileProperty
                @get:OutputFile abstract val output: RegularFileProperty
                @TaskAction fun run() {
                    output.get().asFile.writeText(input.get().asFile.readText().replace("@xml/data_extraction_rules", "@xml/file_paths"))
                }
            }
            androidComponents {
                onVariants { variant ->
                    val task = tasks.register<SwapRules>("swapRules" + variant.name)
                    variant.artifacts.use(task)
                        .wiredWithFiles(SwapRules::input, SwapRules::output)
                        .toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
                }
            }
        """

        const val VERSION = "android { defaultConfig { versionCode = 1; versionName = \"1.0\" } }\n"
        val LATE_TRANSFORM = """
            abstract class AddInternet : DefaultTask() {
                @get:InputFile abstract val input: RegularFileProperty
                @get:OutputFile abstract val output: RegularFileProperty
                @TaskAction fun run() {
                    val text = input.get().asFile.readText()
                    output.get().asFile.writeText(
                        text.replaceFirst("<application", "<uses-permission android:name=\"android.permission.INTERNET\" />\n    <application"),
                    )
                }
            }
            androidComponents {
                onVariants { variant ->
                    val task = tasks.register<AddInternet>("addInternet" + variant.name)
                    variant.artifacts.use(task)
                        .wiredWithFiles(AddInternet::input, AddInternet::output)
                        .toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
                }
            }
        """
    }
}
