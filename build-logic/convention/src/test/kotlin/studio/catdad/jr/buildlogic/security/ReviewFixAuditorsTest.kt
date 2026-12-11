package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import studio.catdad.jr.buildlogic.SecurityAllowList
import studio.catdad.jr.buildlogic.security.Fixtures.manifestXml
import studio.catdad.jr.buildlogic.security.Fixtures.rules
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Unit tests for the WP-C01 review fixes (docs/agents/briefs/WP-C01-fix1.md). */
class ReviewFixAuditorsTest {

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun audit(xml: String, debuggable: Boolean = false, allow: Map<AllowCategory, Map<String, String>> = emptyMap()) =
        ManifestAuditor.audit(ManifestParser.parse(xml.byteInputStream()), ManifestPolicy(ModuleKind.APPLICATION, debuggable, Allowlist(allow), Fixtures.TARGET_SDK))

    // --- B1 ------------------------------------------------------------------------------------------

    @Test
    fun `B1 namespaced elements are read by local name and fail`() {
        val xml = manifestXml(topLevel = Fixtures.KNOWN_SAFE_PERMISSIONS + """<x:uses-permission xmlns:x="urn:x" android:name="android.permission.INTERNET" />""")
        val model = ManifestParser.parse(xml.byteInputStream())
        assertTrue("android.permission.INTERNET" in model.usesPermissions)
        assertTrue(model.namespaceProblems.single().startsWith("element <uses-permission> is in namespace \"urn:x\""))
        assertEquals(listOf("manifest.forbidden-permission", "manifest.foreign-namespace"), audit(xml).rules().sorted())
    }

    @Test
    fun `B1 the private android namespace is android, and refused`() {
        val prv = "http://schemas.android.com/apk/prv/res/android"
        val xml = manifestXml(applicationAttributes = Fixtures.APPLICATION_ATTRIBUTES + """xmlns:p="$prv" p:debuggable="true"""")
        val model = ManifestParser.parse(xml.byteInputStream())
        assertEquals("true", model.applicationAttributes?.get("debuggable"))
        assertEquals(listOf("manifest.foreign-namespace", "manifest.release-debuggable"), audit(xml).rules().sorted())
    }

    @Test
    fun `B1 a malformed compiled manifest is refused, not skipped`() {
        assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) { BinaryXml.parse(byteArrayOf(3, 0, 8, 0, 0x7f, 0, 0, 0)) }
        val (model, result) = PackageAuditor.audit("x.apk", ByteArray(16), ManifestPolicy(ModuleKind.APPLICATION, false, Allowlist(emptyMap()), Fixtures.TARGET_SDK))
        assertNull(model)
        assertEquals(listOf("package.unreadable"), result.rules())
    }

    @Test
    fun `H1 aapt2 badging that disagrees with the decoder fails`() {
        val model = ManifestParser.parse(manifestXml().byteInputStream())
        val agree = "package: name='x'\nuses-permission: name='${Fixtures.PACKAGE}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'\n"
        assertEquals(emptyList<String>(), PackageAuditor.crossCheck("x.apk", model, agree).rules())
        val hidden = agree + "uses-permission: name='android.permission.INTERNET'\napplication-debuggable\n"
        assertEquals(listOf("package.decoder-mismatch", "package.decoder-mismatch"), PackageAuditor.crossCheck("x.apk", model, hidden).rules())
    }

    // --- M1 ------------------------------------------------------------------------------------------

    @Test
    fun `M1 shared UID always fails, test-only and instrumentation fail in release builds`() {
        val shared = manifestXml().replace("<manifest ", """<manifest android:sharedUserMaxSdkVersion="32" """)
        assertEquals(listOf("manifest.shared-user-id"), audit(shared, debuggable = true).rules())
        val testOnly = manifestXml(applicationAttributes = Fixtures.APPLICATION_ATTRIBUTES + """android:testOnly="true"""")
        assertEquals(listOf("manifest.test-only"), audit(testOnly).rules())
        assertEquals(emptyList<String>(), audit(testOnly, debuggable = true).rules())
        val instrumentation = manifestXml(
            topLevel = Fixtures.KNOWN_SAFE_PERMISSIONS + """<instrumentation android:name="x.Runner" android:targetPackage="${Fixtures.PACKAGE}" />""",
        )
        assertEquals(listOf("manifest.instrumentation"), audit(instrumentation).rules())
        assertEquals(emptyList<String>(), audit(instrumentation, debuggable = true).rules())
    }

    // --- M3 ------------------------------------------------------------------------------------------

    @Test
    fun `M3 never-allowlist tier, LOCK_APPS and VIBRATE stay allowable`() {
        for (permission in listOf(
            "android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH", "android.permission.CHANGE_WIFI_STATE",
            "com.android.vending.BILLING", "com.google.android.c2dm.permission.RECEIVE", "android.permission.ACCESS_ADSERVICES_AD_ID",
        )) {
            assertNotNull(SecurityPolicy.forbiddenPermissionReason(permission), permission)
            assertNotNull(SecurityAllowList.validate("permissions", permission, "a reason"), permission)
        }
        for (permission in listOf("android.permission.LOCK_APPS", "android.permission.VIBRATE")) {
            assertNull(SecurityAllowList.validate("permissions", permission, "04-catdad-launcher §7"), permission)
        }
        assertNotNull(SecurityAllowList.validate("permissions", "android.permission.VIBRATE", " "))
    }

    @Test
    fun `M3 privileged components cannot be allowlisted as exported, the HOME activity can`() {
        val vpn = """<service android:name="x.Vpn" android:exported="true" android:permission="android.permission.BIND_VPN_SERVICE">
            <intent-filter><action android:name="android.net.VpnService" /></intent-filter></service>"""
        val allow = mapOf(AllowCategory.EXPORTED_COMPONENT to mapOf("x.Vpn" to "reason"))
        assertTrue("manifest.exported-privileged" in audit(manifestXml(components = Fixtures.KNOWN_SAFE_COMPONENTS + vpn), allow = allow).rules())
        val guarded = """<service android:name="x.Tile" android:exported="true" android:permission="android.permission.BIND_QUICK_SETTINGS_TILE" />"""
        val tile = mapOf(AllowCategory.EXPORTED_COMPONENT to mapOf("x.Tile" to "reason"))
        assertTrue("manifest.exported-privileged" in audit(manifestXml(components = Fixtures.KNOWN_SAFE_COMPONENTS + guarded), allow = tile).rules())
        val home = """<activity android:name="x.Home" android:exported="true"><intent-filter>
            <action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.HOME" />
            <category android:name="android.intent.category.DEFAULT" /></intent-filter></activity>"""
        val homeAllow = mapOf(AllowCategory.EXPORTED_COMPONENT to mapOf("x.Home" to "04-catdad-launcher"))
        assertEquals(emptyList<String>(), audit(manifestXml(components = Fixtures.KNOWN_SAFE_COMPONENTS + home), allow = homeAllow).rules())
    }

    // --- M2 / L3: content scan -----------------------------------------------------------------------

    @Test
    fun `M2 denied class paths are found in jars, nested AARs and shaded or zip-slip names`(@TempDir dir: File) {
        val classesJar = zip(mapOf("com/google/firebase/A.class" to Fixtures.classFile("com/google/firebase/A")))
        val aar = File(dir, "lib.aar").apply {
            writeBytes(zip(mapOf("classes.jar" to classesJar, "proguard.txt" to "-dontshrink\n".toByteArray())))
        }
        val scan = ArchiveScanner.scan("lib.aar", aar)
        assertEquals(listOf("firebase"), scan.hits.map { it.rule.id })
        assertEquals("-dontshrink\n", scan.consumerRules.single().second)
        assertEquals(emptyList<String>(), scan.problems)

        val tricky = File(dir, "tricky.jar").apply {
            writeBytes(zip(mapOf("../../x/okhttp3/Call.class" to Fixtures.classFile("x/okhttp3/Call"), "okhttp3x/Fine.class" to Fixtures.classFile("okhttp3x/Fine"))))
        }
        val trickyScan = ArchiveScanner.scan("tricky.jar", tricky)
        assertEquals(listOf("okhttp"), trickyScan.hits.map { it.rule.id })
        assertFalse(File(dir.parentFile, "x").exists(), "entry names are data, never paths")

        val garbage = File(dir, "garbage.jar").apply { writeBytes(ByteArray(64) { 7 }) }
        assertTrue(ArchiveScanner.scan("garbage.jar", garbage).problems.isNotEmpty())
    }

    @Test
    fun `M2 file entries never exempt content, coordinates exempt only non-hard families`(@TempDir dir: File) {
        val jar = File(dir, "net.jar").apply { writeBytes(zip(mapOf("okhttp3/Call.class" to Fixtures.classFile("okhttp3/Call"), "io/grpc/A.class" to Fixtures.classFile("io/grpc/A")))) }
        val local = ClasspathArtifact("net.jar", null, localFile = true, fileKey = "libs/net.jar", file = jar)
        val scans = mapOf(jar to ArchiveScanner.scan("net.jar", jar))
        val fileAllow = Allowlist(mapOf(AllowCategory.DEPENDENCY to mapOf("file:libs/net.jar" to "reason")))
        assertEquals(List(2) { "dependency.denied-content" }, DependencyAuditor.auditContent(listOf(local), scans, fileAllow).rules())

        val module = ClasspathArtifact("x.y:z:1", "x.y:z", localFile = false, fileKey = null, file = jar)
        val moduleAllow = Allowlist(mapOf(AllowCategory.DEPENDENCY to mapOf("x.y:z" to "reviewed")))
        // gRPC (non-hard) is exempted by the reviewed coordinates; OkHttp (hard) is not.
        val result = DependencyAuditor.auditContent(listOf(module), scans, moduleAllow)
        assertEquals(listOf("dependency.denied-content"), result.rules())
        assertTrue("OkHttp" in result.violations.single().what)
    }

    @Test
    fun `L3 R8 rules may not switch off optimisation, shrinking or obfuscation, nor include other files`() {
        val text = "-dontobfuscate\n-include other.pro\n@more.pro\n-keep class a.B\n"
        assertEquals(List(3) { "r8.forbidden-directive" }, R8RulesAuditor.audit("consumer rules", text).rules())
        // Annotations inside or at the start of a class specification are not includes.
        val annotations = "-keepclasseswithmembers class * {\n    @androidx.annotation.Keep <methods>;\n}\n-keep\n@androidx.annotation.Keep class * { *; }\n"
        assertEquals(emptyList<String>(), R8RulesAuditor.audit("consumer rules", annotations).rules())
        // Where a rule starts, R8 reads `@name` as `-include name` (WP-C01-fix2): this line is an include, not a keep rule.
        val topLevel = R8RulesAuditor.audit("consumer rules", "@androidx.annotation.Keep class * { *; }\n")
        assertTrue("r8.forbidden-directive" in topLevel.rules(), topLevel.rules().toString())
        assertTrue(topLevel.violations.any { "@androidx.annotation.Keep (an include)" in it.what })
    }

    // --- L1: inline suppressions ---------------------------------------------------------------------

    @Test
    fun `L1 inline suppressions of security lints are found, others are not`() {
        val code = """
            @file:SuppressLint("UnsafeIntentLaunch")
            @SuppressLint("HardcodedText", "ExportedReceiver")
            @android.annotation.SuppressLint(value = ["SetWorldReadable"])
            @Suppress("UNUSED")
            //noinspection GrantAllUris
            fun f() {}
        """.trimIndent()
        assertEquals(
            listOf(1 to "UnsafeIntentLaunch", 2 to "ExportedReceiver", 3 to "SetWorldReadable", 5 to "GrantAllUris"),
            LintSuppressionScanner.codeSuppressions(code),
        )
        val xml = """<manifest xmlns:t="http://schemas.android.com/tools">
            <application t:ignore="HardcodedText,ExportedService" /></manifest>"""
        assertEquals(listOf(2 to "ExportedService"), LintSuppressionScanner.xmlSuppressions(xml))
        assertEquals(listOf(1 to "all"), LintSuppressionScanner.xmlSuppressions("""<a xmlns:tools="http://schemas.android.com/tools" tools:ignore="all" />"""))
    }

    // --- M4 ------------------------------------------------------------------------------------------

    @Test
    fun `M4 the template has all three transfer sections`() {
        val template = Fixtures.template("src/main/res/xml/data_extraction_rules.xml").readText()
        for (section in listOf("<cloud-backup", "<device-transfer>", "<cross-platform-transfer platform=\"ios\">")) {
            assertTrue(section in template, section)
        }
    }
}
