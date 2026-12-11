package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import studio.catdad.jr.buildlogic.security.Fixtures.classFile
import studio.catdad.jr.buildlogic.security.Fixtures.rules
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Unit plants for the WP-C01 re-review findings N3, N5 and N6 (fix pass 2). */
class ReviewFix2Test {

    // --- A small encoder for compiled XML and resource tables, the formats aapt2 writes ---------------

    private class Chunks {
        private val out = ByteArrayOutputStream()
        fun u8(v: Int) = apply { out.write(v and 0xff) }
        fun u16(v: Int) = apply { u8(v); u8(v ushr 8) }
        fun u32(v: Int) = apply { u16(v); u16(v ushr 16) }
        fun bytes(b: ByteArray) = apply { out.write(b) }
        fun size() = out.size()
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun chunk(type: Int, headerSize: Int, header: ByteArray, body: ByteArray): ByteArray =
        Chunks().u16(type).u16(headerSize).u32(8 + header.size + body.size).bytes(header).bytes(body).toByteArray()

    /** A UTF-16 string pool. */
    private fun pool(strings: List<String>): ByteArray {
        val data = Chunks()
        val offsets = Chunks()
        for (s in strings) {
            offsets.u32(data.size())
            data.u16(s.length)
            s.forEach { data.u16(it.code) }
            data.u16(0)
        }
        while (data.size() % 4 != 0) data.u8(0)
        val header = Chunks().u32(strings.size).u32(0).u32(0).u32(28 + strings.size * 4).u32(0).toByteArray()
        return chunk(0x0001, 28, header, offsets.bytes(data.toByteArray()).toByteArray())
    }

    /**
     * Encodes [root] as aapt2 would, except where a test asks for a crafted file: attribute names with a
     * resource id come first in the string pool (the resource map is indexed by string), values are strings.
     */
    private fun axml(root: XmlNode, poolAfterFirstNode: Boolean = false): ByteArray {
        val all = root.walk().toList()
        val withId = LinkedHashMap<String, Int>()
        all.flatMap { it.attributes }.forEach { a -> a.resourceId?.let { withId.putIfAbsent(a.name, it) } }
        val strings = ArrayList(withId.keys)
        fun idx(s: String?): Int = if (s == null) -1 else strings.indexOf(s).takeIf { it >= 0 } ?: strings.size.also { strings += s }
        val namespaces = all.flatMap { n -> listOf(n.namespace) + n.attributes.map { it.namespace } }.filterNotNull().distinct()
        val body = Chunks()
        namespaces.forEachIndexed { i, ns -> body.bytes(chunk(0x0100, 16, Chunks().u32(1).u32(-1).u32(idx("ns$i")).u32(idx(ns)).toByteArray(), ByteArray(0))) }
        var first = true
        fun element(node: XmlNode) {
            val ext = Chunks().u32(idx(node.namespace)).u32(idx(node.name)).u16(20).u16(20).u16(node.attributes.size).u16(0).u16(0).u16(0)
            for (a in node.attributes) {
                val value = idx(a.value)
                ext.u32(idx(a.namespace)).u32(idx(a.name)).u32(value).u16(8).u8(0).u8(0x03).u32(value)
            }
            body.bytes(chunk(0x0102, 16, Chunks().u32(1).u32(-1).toByteArray(), ext.toByteArray()))
            if (first && poolAfterFirstNode) body.bytes(pool(listOf("x")))
            first = false
            node.children.forEach(::element)
            body.bytes(chunk(0x0103, 16, Chunks().u32(1).u32(-1).toByteArray(), Chunks().u32(idx(node.namespace)).u32(idx(node.name)).toByteArray()))
        }
        element(root)
        namespaces.forEachIndexed { i, ns -> body.bytes(chunk(0x0101, 16, Chunks().u32(1).u32(-1).u32(idx("ns$i")).u32(idx(ns)).toByteArray(), ByteArray(0))) }
        val map = Chunks().apply { withId.values.forEach { u32(it) } }.toByteArray()
        val content = pool(strings) + chunk(0x0180, 8, ByteArray(0), map) + body.toByteArray()
        return chunk(0x0003, 8, ByteArray(0), content)
    }

    private val android = SecurityPolicy.ANDROID_NS
    private fun attr(name: String, value: String, id: Int? = null, ns: String? = android) = XmlAttr(ns, name, value, id)
    private fun manifest(vararg applicationAttributes: XmlAttr) = XmlNode(
        null, "manifest", listOf(attr("package", "x.y", ns = null)),
        listOf(XmlNode(null, "application", applicationAttributes.toList(), emptyList())),
    )

    private fun problems(root: XmlNode, poolAfterFirstNode: Boolean = false) =
        ManifestParser.parseCompiled(axml(root, poolAfterFirstNode)).namespaceProblems

    // --- N3 ---------------------------------------------------------------------------------------------

    @Test
    fun `N3 a well-formed compiled manifest has no problems`() {
        val model = ManifestParser.parseCompiled(axml(manifest(attr("name", "x.App", 0x01010003), attr("debuggable", "false", 0x0101000f))))
        assertEquals(emptyList<String>(), model.namespaceProblems)
        assertEquals("false", model.applicationAttributes?.get("debuggable"))
    }

    @Test
    fun `N3 t1 a duplicate attribute fails (the platform reads the first, a map the last)`() {
        val found = problems(manifest(attr("debuggable", "false", 0x0101000f), attr("debuggable", "true", 0x0101000f)))
        assertTrue(found.any { "appears twice" in it }, found.toString())
        assertTrue(found.any { "repeats resource id 0x0101000f" in it }, found.toString())
    }

    @Test
    fun `N3 t2 attributes out of resource-id order fail`() {
        val found = problems(manifest(attr("debuggable", "true", 0x0101000f), attr("name", "x.App", 0x01010003)))
        assertTrue(found.any { "out of resource-id order (0x01010003 after 0x0101000f)" in it }, found.toString())
    }

    @Test
    fun `N3 t3 an android attribute without a framework id, or a framework id outside android, fails`() {
        val noId = problems(manifest(attr("debuggable", "true")))
        assertTrue(noId.any { "is in the android namespace but has no framework resource id" in it }, noId.toString())
        val foreign = problems(manifest(attr("debuggable", "true", 0x0101000f, ns = null)))
        assertTrue(foreign.any { "has a framework resource id but is not in the android namespace" in it }, foreign.toString())
        val idAfterIdless = problems(manifest(attr("label", "x", ns = null), attr("debuggable", "true", 0x0101000f)))
        assertTrue(idAfterIdless.any { "follows an attribute without one" in it }, idAfterIdless.toString())
    }

    @Test
    fun `N3 t4 a string pool after the first node is refused`() {
        val e = assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) {
            ManifestParser.parseCompiled(axml(manifest(attr("debuggable", "false", 0x0101000f)), poolAfterFirstNode = true))
        }
        assertTrue("string pool or resource map after the first node" in e.message!!, e.message)
        val (model, result) = PackageAuditor.audit("x.apk", axml(manifest(), poolAfterFirstNode = true), ManifestPolicy(ModuleKind.APPLICATION, false, Allowlist(emptyMap()), Fixtures.TARGET_SDK))
        assertEquals(null, model)
        assertEquals(listOf("package.unreadable"), result.rules())
    }

    // --- N5 ---------------------------------------------------------------------------------------------

    /** A resource table with package 0x7f, type 1 = `xml`, entry 0 in one or more configurations. */
    private fun arsc(values: List<String>, entryFlags: Int = 0, dataType: Int = 0x03): ByteArray {
        val global = pool(values)
        val typeStrings = pool(listOf("xml"))
        val keyStrings = pool(listOf("rules"))
        val types = Chunks()
        values.forEachIndexed { i, _ ->
            val config = Chunks().u32(64).bytes(ByteArray(60)).toByteArray()
            config[i % 60 + 4] = i.toByte() // a different configuration per value
            val header = Chunks().u8(1).u8(0).u16(0).u32(1).u32(84 + 4).bytes(config).toByteArray()
            val entries = Chunks().u32(0) // offset of entry 0
                .u16(8).u16(entryFlags).u32(0) // ResTable_entry
                .u16(8).u8(0).u8(dataType).u32(i) // Res_value
            types.bytes(chunk(0x0201, 84, header, entries.toByteArray()))
        }
        val packageHeader = Chunks().u32(0x7f).bytes(ByteArray(256)).u32(288).u32(0).u32(288 + typeStrings.size).u32(0).u32(0).toByteArray()
        val pkg = chunk(0x0200, 288, packageHeader, typeStrings + keyStrings + types.toByteArray())
        val tableBody = global + pkg
        return Chunks().u16(0x0002).u16(12).u32(12 + tableBody.size).u32(1).bytes(tableBody).toByteArray()
    }

    private fun rulesNode(xml: String): XmlNode = XmlTrees.fromDom(SecureXml.parse(xml.byteInputStream()).documentElement)

    private fun apk(dir: File, entries: Map<String, ByteArray>): File = File(dir, "app.apk").apply {
        ZipOutputStream(outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private val model = Fixtures.parse(
        Fixtures.manifestXml(applicationAttributes = """android:allowBackup="true" android:dataExtractionRules="@0x7f010000" """),
    )

    @Test
    fun `N5 the resource table resolves a file in every configuration, and refuses anything else`() {
        assertEquals(
            listOf(ResourceTable.FileValue("xml", "res/xml/a.xml"), ResourceTable.FileValue("xml", "res/xml/b.xml")),
            ResourceTable.values(arsc(listOf("res/xml/a.xml", "res/xml/b.xml")), 0x7f010000),
        )
        assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) { ResourceTable.values(arsc(listOf("x"), entryFlags = 1), 0x7f010000) }
        assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) { ResourceTable.values(arsc(listOf("x"), dataType = 0x01), 0x7f010000) }
        assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) { ResourceTable.values(ByteArray(40), 0x7f010000) }
    }

    @Test
    fun `N5 the shipped dataExtractionRules are audited, in every configuration`(@TempDir dir: File) {
        val good = axml(rulesNode(Fixtures.template("src/main/res/xml/data_extraction_rules.xml").readText()))
        val evil = axml(rulesNode("""<data-extraction-rules><cloud-backup disableIfNoEncryptionCapabilities="true"/><device-transfer/><cross-platform-transfer platform="ios"/></data-extraction-rules>"""))

        val clean = apk(dir, mapOf("resources.arsc" to arsc(listOf("res/xml/a.xml")), "res/xml/a.xml" to good))
        val cleanResult = PackageAuditor.auditBackupRules("app.apk", clean, model)
        assertEquals(emptyList<String>(), cleanResult.rules())
        assertTrue(cleanResult.facts.any { "-> res/xml/a.xml" in it })

        // The default configuration is fine, a second one (say v31) points at rules without the PIN exclusion.
        val split = apk(dir, mapOf("resources.arsc" to arsc(listOf("res/xml/a.xml", "res/Zz.xml")), "res/xml/a.xml" to good, "res/Zz.xml" to evil))
        val splitRules = PackageAuditor.auditBackupRules("app.apk", split, model).rules()
        assertTrue(splitRules.isNotEmpty() && splitRules.all { it.startsWith("backup.") }, splitRules.toString())

        val missing = apk(dir, mapOf("resources.arsc" to arsc(listOf("res/xml/a.xml"))))
        assertEquals(listOf("package.backup-rules-unreadable"), PackageAuditor.auditBackupRules("app.apk", missing, model).rules())

        val namespaced = axml(XmlNode(null, "data-extraction-rules", emptyList(), listOf(XmlNode("urn:x", "include", emptyList(), emptyList()))))
        val crafted = apk(dir, mapOf("resources.arsc" to arsc(listOf("res/xml/a.xml")), "res/xml/a.xml" to namespaced))
        assertEquals(listOf("package.backup-rules-unreadable"), PackageAuditor.auditBackupRules("app.apk", crafted, model).rules())
    }

    // --- N6 ---------------------------------------------------------------------------------------------

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun `N6 a renamed class is found by the class it declares`(@TempDir dir: File) {
        val jar = File(dir, "renamed.jar").apply { writeBytes(zip(mapOf("a/b/C.class" to classFile("okhttp3/OkHttpClient")))) }
        val scan = ArchiveScanner.scan("renamed.jar", jar)
        assertEquals(listOf("okhttp"), scan.hits.map { it.rule.id })
        assertEquals("a/b/C.class (declares class okhttp3/OkHttpClient)", scan.hits.single().entry)
        assertEquals("okhttp3/OkHttpClient", ClassFiles.thisClass(classFile("okhttp3/OkHttpClient").inputStream()))
    }

    @Test
    fun `N6 an unreadable class file fails the scan`(@TempDir dir: File) {
        val jar = File(dir, "bad.jar").apply { writeBytes(zip(mapOf("a/B.class" to byteArrayOf(1, 2, 3)))) }
        assertTrue(ArchiveScanner.scan("bad.jar", jar).problems.single().contains("class file a/B.class cannot be read"))
    }

    @Test
    fun `N6 nested APKs and AABs are scanned, DEX is judged in the package check instead`(@TempDir dir: File) {
        // Owner decision (d), fix pass 3: DEX in a dependency archive is not a hit here (AARs carry tooling jars
        // that are never packaged); PackageContents judges what ships. Denied classes inside a nested APK still are.
        val apk = zip(mapOf("classes.dex" to byteArrayOf(0x64, 0x65, 0x78, 0x0a), "okhttp3/Call.class" to classFile("okhttp3/Call")))
        val aar = File(dir, "loader.aar").apply { writeBytes(zip(mapOf("assets/plugin.apk" to apk, "classes.jar" to zip(emptyMap())))) }
        val scan = ArchiveScanner.scan("loader.aar", aar)
        assertEquals(listOf("okhttp"), scan.hits.map { it.rule.id })
        assertEquals(emptyList<String>(), scan.problems)

        val bundle = File(dir, "x.jar").apply { writeBytes(zip(mapOf("m.aab" to zip(mapOf("base/root/io/sentry/A.class" to classFile("io/sentry/A")))))) }
        assertEquals(listOf("sentry"), ArchiveScanner.scan("x.jar", bundle).hits.map { it.rule.id })
    }
}
