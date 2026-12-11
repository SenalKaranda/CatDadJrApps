package studio.catdad.jr.buildlogic

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A throw-away multi-module Gradle build for the TestKit tests.
 *
 * App modules are built from the real files in `templates/app`, and the build uses the repository's
 * real version catalog, so the tests prove the templates and the convention plugins together.
 * Nothing is downloaded: plugins come from TestKit's injected classpath, the only repository is a
 * local directory with stub modules, and every build runs with `--offline`.
 */
internal class Fixture(val dir: File) {

    private val repoRoot = File(requireProperty("catdad.repoRoot"))
    private val testKitDir = File(requireProperty("catdad.testKitDir"))
    private val modules = ArrayList<String>()

    val templateManifest: String = template("src/main/AndroidManifest.xml")
    val templateBackupRules: String = template("src/main/res/xml/data_extraction_rules.xml")
    val templateFilePaths: String = template("src/main/res/xml/file_paths.xml")
    val templateGuardTest: String = template("src/test/kotlin/AppGuardsTest.kt")

    init {
        dir.deleteRecursively()
        dir.mkdirs()
        write(
            "gradle.properties",
            """
            org.gradle.jvmargs=-Xmx1g -Dfile.encoding=UTF-8
            org.gradle.configuration-cache=true
            org.gradle.configuration-cache.problems=fail
            org.gradle.java.installations.auto-download=false
            android.useAndroidX=true
            android.builder.sdkDownload=false
            # The fixtures' only code is Java (Fixture.app): keep Kotlin out so that no kotlin-stdlib has to be resolved.
            android.builtInKotlin=false
            kotlin.stdlib.default.dependency=false
            """.trimIndent(),
        )
        write("local.properties", "sdk.dir=${androidSdk().path.replace("\\", "\\\\").replace(":", "\\:")}\n")
        File(repoRoot, "gradle/libs.versions.toml").copyTo(File(dir, "gradle/libs.versions.toml"))
        write(
            "build.gradle.kts",
            """
            plugins {
                id("catdad.root")
                id("catdad.android.application") apply false
                id("catdad.android.library") apply false
                id("catdad.jvm.library") apply false
            }
            """.trimIndent(),
        )
        stubJar("com.squareup.okhttp3", "okhttp", "4.12.0")
        stubAar(FAKE_ANDROIDX, "androidx.fake", FAKE_ANDROIDX_MANIFEST)
        stubAapt2()
    }

    /** Writes settings.gradle.kts; call after all modules were added. */
    fun finish() {
        write(
            "settings.gradle.kts",
            """
            pluginManagement { repositories { } }
            dependencyResolutionManagement {
                repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
                repositories { maven { url = uri("stub-repo") } }
            }
            rootProject.name = "fixture"
            """.trimIndent() + "\n" + modules.joinToString("\n") { "include(\":$it\")" } + "\n",
        )
    }

    fun write(path: String, text: String): File = File(dir, path).apply {
        parentFile.mkdirs()
        writeText(text)
    }

    fun writeBytes(path: String, bytes: ByteArray): File = File(dir, path).apply {
        parentFile.mkdirs()
        writeBytes(bytes)
    }

    /** An app module built from templates/app, with optional planted changes. */
    fun app(
        name: String,
        manifest: String = templateManifest,
        backupRules: String = templateBackupRules,
        filePaths: String = templateFilePaths,
        dependencies: String = "",
        buildExtra: String = "",
        javaSources: Map<String, String>? = null,
        guardTest: String? = templateGuardTest,
    ) {
        modules += name
        // An app has code and the template's guard test (catdadGuardCheck<Variant> fails without either). Java: the
        // fixtures build without Kotlin. `javaSources` (path under src/main/java -> text) replaces the one class;
        // an empty map leaves the app without code. The class is the entry activity that the template's manifest
        // names (`.MainActivity`): catdadGuardCheck<Variant> looks for it among the classes it reads.
        val namespace = "fixture.${name.replace("-", "")}"
        val sources = javaSources
            ?: mapOf("${namespace.replace('.', '/')}/MainActivity.java" to "package $namespace;\n\npublic final class MainActivity {\n}\n")
        for ((path, text) in sources) write("$name/src/main/java/$path", text)
        if (guardTest != null) write("$name/src/test/kotlin/AppGuardsTest.kt", guardTest)
        write(
            "$name/build.gradle.kts",
            """
            plugins { id("catdad.android.application") }
            android { namespace = "fixture.${name.replace("-", "")}" }
            dependencies {
                implementation("$FAKE_ANDROIDX")
                $dependencies
            }
            $buildExtra
            """.trimIndent(),
        )
        write("$name/src/main/AndroidManifest.xml", manifest)
        write("$name/src/main/res/xml/data_extraction_rules.xml", backupRules)
        write("$name/src/main/res/xml/file_paths.xml", filePaths)
        write("$name/proguard-rules.pro", template("proguard-rules.pro"))
        // What the template manifest references, so that the fixture app can be packaged.
        write("$name/src/main/res/values/strings.xml", "<resources><string name=\"app_name\">Fixture</string></resources>")
        write(
            "$name/src/main/res/values/themes.xml",
            "<resources><style name=\"Theme.CatDadJr\" parent=\"android:Theme.Material.Light.NoActionBar\" /></resources>",
        )
        write(
            "$name/src/main/res/mipmap-anydpi/ic_launcher.xml",
            "<shape xmlns:android=\"http://schemas.android.com/apk/res/android\"><solid android:color=\"#FF808080\" /></shape>",
        )
    }

    /** A module with an arbitrary build file and, optionally, a manifest. A nested [name] (`core:testing`) lives in `core/testing`. */
    fun module(name: String, build: String, manifest: String? = null) {
        modules += name
        val path = name.replace(':', '/')
        write("$path/build.gradle.kts", build.trimIndent())
        if (manifest != null) write("$path/src/main/AndroidManifest.xml", manifest.trimIndent())
    }

    fun run(vararg arguments: String): BuildResult = runner(*arguments).build()

    fun runAndFail(vararg arguments: String): BuildResult = runner(*arguments).buildAndFail()

    /** Runs the build without expecting success or failure; the test judges each task's outcome. */
    fun runAny(vararg arguments: String): BuildResult = runner(*arguments).run()

    private fun runner(vararg arguments: String): GradleRunner =
        GradleRunner.create()
            .withProjectDir(dir)
            .withTestKitDir(testKitDir)
            .withPluginClasspath()
            .withArguments(arguments.toList() + listOf("--offline", "--stacktrace"))

    fun reportOf(module: String, variant: String): String =
        File(dir, "$module/build/reports/catdad-security/$variant.txt").readText()

    fun verifiedManifestOf(module: String, variant: String): File {
        val task = "catdadSecurityCheck" + variant.replaceFirstChar { it.uppercaseChar() }
        return File(dir, "$module/build/intermediates/merged_manifest/$variant/$task/AndroidManifest.xml")
    }

    private fun template(path: String): String = File(repoRoot, "templates/app/$path").readText()

    /** A POM and a jar in the local stub repository: a dependency with real coordinates and, by default, no code. */
    fun stubJar(group: String, name: String, version: String, entries: Map<String, ByteArray> = emptyMap()) {
        val base = stubBase(group, name, version, packaging = "jar")
        File(dir, "$base.jar").writeBytes(jar(entries))
    }

    /**
     * A minimal AAR in the local stub repository, the way third-party Android libraries arrive:
     * a manifest that AGP merges into the app, plus optional `res/` files.
     */
    fun stubAar(
        coordinates: String,
        namespace: String,
        manifest: String,
        resources: Map<String, String> = emptyMap(),
        rootEntries: Map<String, ByteArray> = emptyMap(),
    ) {
        val (group, name, version) = coordinates.split(':')
        val base = stubBase(group, name, version, packaging = "aar")
        ZipOutputStream(File(dir, "$base.aar").outputStream()).use { zip ->
            fun entry(path: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
            entry("AndroidManifest.xml", manifest.trimIndent().replace("<manifest ", "<manifest package=\"$namespace\" ").toByteArray())
            entry("classes.jar", emptyJar())
            entry("R.txt", ByteArray(0))
            for ((path, text) in resources) entry("res/$path", text.toByteArray())
            for ((path, bytes) in rootEntries) entry(path, bytes)
        }
    }

    private fun stubBase(group: String, name: String, version: String, packaging: String): String {
        val base = "stub-repo/${group.replace('.', '/')}/$name/$version/$name-$version"
        write(
            "$base.pom",
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>$group</groupId>
              <artifactId>$name</artifactId>
              <version>$version</version>
              <packaging>$packaging</packaging>
            </project>
            """.trimIndent(),
        )
        return base
    }

    private fun emptyJar(): ByteArray = jar(emptyMap())

    /** A jar with [entries] (path -> bytes), built locally; no real library code is ever used. */
    fun jar(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        JarOutputStream(out).use { zip ->
            for ((path, bytes) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    /**
     * AGP resolves aapt2 from Google Maven (`com.android.tools.build:aapt2:<version>:<os>`), also for
     * `androidComponents.sdkComponents.aapt2`, which ignores the `android.aapt2FromMavenOverride` Gradle
     * property. Offline, the stub repository serves the SDK's own aapt2 under those coordinates; the
     * version is the one the real build verifies (gradle/verification-metadata.xml).
     */
    private fun stubAapt2() {
        val metadata = File(repoRoot, "gradle/verification-metadata.xml").readText()
        val version = Regex("""<component group="com\.android\.tools\.build" name="aapt2" version="([^"]+)"""")
            .find(metadata)?.groupValues?.get(1) ?: error("gradle/verification-metadata.xml has no aapt2 component")
        val os = System.getProperty("os.name").lowercase()
        val classifier = when {
            os.startsWith("windows") -> "windows"
            os.startsWith("mac") -> "osx"
            else -> "linux"
        }
        val aapt2 = sdkAapt2()
        val base = stubBase("com.android.tools.build", "aapt2", version, packaging = "jar")
        File(dir, "$base-$classifier.jar").writeBytes(jar(mapOf(aapt2.name to aapt2.readBytes())))
    }

    /** aapt2 of the newest installed build-tools. */
    private fun sdkAapt2(): File {
        val exe = if (System.getProperty("os.name").startsWith("Windows")) "aapt2.exe" else "aapt2"
        return File(androidSdk(), "build-tools").listFiles().orEmpty()
            .map { File(it, exe) }.filter { it.isFile }
            .maxByOrNull { file -> file.parentFile.name.split('.', '-').map { it.toIntOrNull() ?: 0 }.fold(0L) { acc, n -> acc * 1000 + n } }
            ?: error("The functional tests need build-tools with aapt2 in the Android SDK (${androidSdk()}).")
    }

    private fun androidSdk(): File {
        val fromEnvironment = sequenceOf("ANDROID_HOME", "ANDROID_SDK_ROOT").mapNotNull { System.getenv(it) }.firstOrNull { it.isNotBlank() }
        val fromLocalProperties = File(repoRoot, "local.properties").takeIf { it.isFile }?.let { file ->
            Properties().apply { file.inputStream().use(::load) }.getProperty("sdk.dir")
        }
        val path = fromEnvironment ?: fromLocalProperties
            ?: error("The functional tests need the Android SDK: set ANDROID_HOME, or sdk.dir in local.properties.")
        return File(path).also { check(it.isDirectory) { "Android SDK directory does not exist: $it" } }
    }

    private fun requireProperty(name: String): String =
        checkNotNull(System.getProperty(name)) { "System property $name is not set (see build-logic/convention/build.gradle.kts)" }

    companion object {
    /** A minimal, well-formed class file that declares [internalName] (`a/b/C`); it has no members. */
    fun classFile(internalName: String): ByteArray = java.io.ByteArrayOutputStream().also { bytes ->
        java.io.DataOutputStream(bytes).use { out ->
            out.writeInt(0xCAFEBABE.toInt())
            out.writeShort(0)
            out.writeShort(52)
            out.writeShort(3) // constant pool count: #1 Utf8, #2 Class
            out.writeByte(1)
            out.writeUTF(internalName)
            out.writeByte(7)
            out.writeShort(1)
            out.writeShort(0x21) // public super
            out.writeShort(2) // this_class
            repeat(5) { out.writeShort(0) } // super_class, interfaces, fields, methods, attributes
        }
    }.toByteArray()

        /** What real AndroidX libraries merge into every app; see the merged manifest of :sample. */
        val FAKE_ANDROIDX_MANIFEST = """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <uses-sdk android:minSdkVersion="23" />
                <permission
                    android:name="${'$'}{applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
                    android:protectionLevel="signature" />
                <uses-permission android:name="${'$'}{applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" />
                <application>
                    <provider
                        android:name="androidx.startup.InitializationProvider"
                        android:authorities="${'$'}{applicationId}.androidx-startup"
                        android:exported="false">
                        <meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer" android:value="androidx.startup" />
                        <meta-data android:name="androidx.lifecycle.ProcessLifecycleInitializer" android:value="androidx.startup" />
                        <meta-data android:name="androidx.profileinstaller.ProfileInstallerInitializer" android:value="androidx.startup" />
                    </provider>
                    <receiver
                        android:name="androidx.profileinstaller.ProfileInstallReceiver"
                        android:directBootAware="false"
                        android:enabled="true"
                        android:exported="true"
                        android:permission="android.permission.DUMP">
                        <intent-filter><action android:name="androidx.profileinstaller.action.INSTALL_PROFILE" /></intent-filter>
                        <intent-filter><action android:name="androidx.profileinstaller.action.SKIP_FILE" /></intent-filter>
                        <intent-filter><action android:name="androidx.profileinstaller.action.SAVE_PROFILE" /></intent-filter>
                        <intent-filter><action android:name="androidx.profileinstaller.action.BENCHMARK_OPERATION" /></intent-filter>
                    </receiver>
                </application>
            </manifest>
        """

        /** Coordinates of the stub AAR that stands in for AndroidX in every fixture app. */
        const val FAKE_ANDROIDX = "androidx.fake:fakeandroidx:1.0"
    }
}
