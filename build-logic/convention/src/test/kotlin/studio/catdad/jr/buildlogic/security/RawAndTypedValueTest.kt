package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import studio.catdad.jr.buildlogic.security.CompiledXml.Attr
import studio.catdad.jr.buildlogic.security.CompiledXml.Element
import studio.catdad.jr.buildlogic.security.CompiledXml.TYPE_INT_BOOLEAN
import studio.catdad.jr.buildlogic.security.CompiledXml.TYPE_INT_DEC
import studio.catdad.jr.buildlogic.security.CompiledXml.TYPE_NULL
import studio.catdad.jr.buildlogic.security.CompiledXml.element
import studio.catdad.jr.buildlogic.security.CompiledXml.string
import studio.catdad.jr.buildlogic.security.CompiledXml.typed
import studio.catdad.jr.buildlogic.security.Fixtures.allowlist
import studio.catdad.jr.buildlogic.security.Fixtures.rules
import java.io.File

/**
 * WP-C07 re-review, LOW 1. A compiled attribute stores a raw string and a typed value, and the platform has a reader
 * for each: `TypedArray` takes the typed value, `XmlBlock.Parser.getAttributeValue` the raw string first (the
 * `<action>` and `<category>` of an intent, `package` and `split`, the backup rules). aapt2 writes both alike. A
 * manifest rewritten after aapt2 with a raw `android.intent.action.MAIN` under a typed `…TTS_SERVICE` used to pass
 * the APK and AAB check as the known-safe text-to-speech query. Now an attribute with two readings fails wherever
 * the audit reads it. The files here are hand-built ([CompiledXml]): aapt2 does not write them.
 */
class RawAndTypedValueTest {

    private fun manifest(vararg children: Element, root: List<Attr> = listOf(string("package", "p.q", ns = null))): ByteArray =
        CompiledXml.encode(Element("manifest", root, children.toList()))

    private fun queries(vararg entries: Element) = element("queries", children = entries.toList())

    private fun intent(vararg children: Element) = element("intent", children = children.toList())

    private fun audit(bytes: ByteArray, allowlist: Allowlist = Allowlist.NONE): Pair<ManifestModel?, AuditResult> =
        PackageAuditor.audit("app.apk", bytes, ManifestPolicy(ModuleKind.LIBRARY, debuggable = false, allowlist = allowlist, targetSdk = Fixtures.TARGET_SDK))

    private fun strictFailure(bytes: ByteArray): String =
        assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) { BinaryXml.parse(bytes) }.message.orEmpty()

    // --- What aapt2 writes -------------------------------------------------------------------------------------------

    @Test
    fun `the shape aapt2 writes has one reading and passes`() {
        val bytes = manifest(
            queries(intent(element("action", string("name", TTS, NAME)))),
            element("application", typed("debuggable", TYPE_INT_BOOLEAN, 0, DEBUGGABLE)),
        )
        val tree = BinaryXml.parse(bytes) // the strict reader accepts it
        assertTrue(tree.walk().flatMap { it.attributes }.all { it.conflict == null })
        val (model, result) = audit(bytes)
        assertEquals(emptyList<String>(), model!!.namespaceProblems)
        assertEquals(listOf(QueryInfo("intent action=$TTS")), model.queries)
        assertEquals("false", model.applicationAttributes?.get("debuggable"))
        assertEquals(emptyList<Violation>(), result.violations)
        assertTrue(TTS_LINE in result.facts, result.facts.toString())
    }

    // --- The finding: <queries> --------------------------------------------------------------------------------------

    @Test
    fun `a raw MAIN action under a typed text-to-speech action is not the known-safe query`() {
        // The platform reads <action android:name> raw-first: this app would ask for every launcher activity.
        val bytes = manifest(queries(intent(element("action", string("name", TTS, NAME, raw = MAIN)))))
        val (model, result) = audit(bytes)
        val query = model!!.queries.single()
        assertEquals("intent action=$TTS", query.entry) // what the typed value alone says
        assertTrue(
            "which has the raw value \"$MAIN\" but the typed value \"$TTS\"" in query.problem.orEmpty(),
            query.toString(),
        )
        assertEquals(listOf("manifest.foreign-namespace", "manifest.malformed-query"), result.rules().sorted())
        assertFalse(result.facts.any { "known-safe" in it }, result.facts.toString())

        // No allowlist entry helps, whichever reading it names.
        val allowed = audit(bytes, allowlist(AllowCategory.QUERY to "intent action=$TTS", AllowCategory.QUERY to "intent action=$MAIN")).second
        assertEquals(listOf("manifest.foreign-namespace", "manifest.malformed-query"), allowed.rules().sorted())
        assertTrue(allowed.usedAllowlistEntries.isEmpty())
    }

    @Test
    fun `every attribute of a queries entry must have one reading`() {
        val entries = mapOf(
            "the other way round" to intent(element("action", string("name", MAIN, NAME, raw = TTS))),
            "no raw value (the raw-first reader sees no action)" to intent(element("action", string("name", TTS, NAME, raw = null))),
            "a category" to intent(
                element("action", string("name", TTS, NAME)),
                element("category", string("name", "android.intent.category.DEFAULT", NAME, raw = "android.intent.category.HOME")),
            ),
            "a data scheme" to intent(element("action", string("name", TTS, NAME)), element("data", string("scheme", "content", SCHEME, raw = "https"))),
            "a package" to element("package", string("name", "com.example.a", NAME, raw = "com.example.b")),
            "a provider" to element("provider", string("authorities", "com.example.a", AUTHORITIES, raw = "com.example.b")),
            "a number with a raw string" to element("package", typed("name", TYPE_INT_DEC, 7, NAME, raw = "com.example.b")),
            "an attribute the platform does not read there" to
                intent(element("action", string("name", TTS, NAME), string("note", "a", ns = null, raw = "b"))),
        )
        for ((what, entry) in entries) {
            val (model, result) = audit(manifest(queries(entry)))
            assertTrue(model!!.queries.all { it.problem != null }, "$what: ${model.queries}")
            assertTrue("manifest.malformed-query" in result.rules(), "$what: ${result.rules()}")
            assertFalse(result.facts.any { "known-safe" in it || "allowlisted" in it }, "$what: ${result.facts}")
        }
    }

    // --- Every other reader of a compiled attribute --------------------------------------------------------------------

    @Test
    fun `an attribute with two readings fails the manifest audit wherever it is`() {
        val activity = string("name", "p.q.MainActivity", NAME)
        val plants = mapOf(
            // TypedArray reads the typed permission; a tool that reads the raw one would show another.
            "a permission" to manifest(element("uses-permission", string("name", "android.permission.VIBRATE", NAME, raw = "android.permission.INTERNET"))),
            "a permission, the other way round" to
                manifest(element("uses-permission", string("name", "android.permission.INTERNET", NAME, raw = "android.permission.VIBRATE"))),
            "exported with a raw string" to
                manifest(element("application", children = listOf(element("activity", activity, typed("exported", TYPE_INT_BOOLEAN, 0, EXPORTED, raw = "true"))))),
            // A typed null is "not set" for TypedArray (allowBackup then defaults to true); the decoder shows the raw "false".
            "allowBackup as a typed null beside a raw false" to manifest(element("application", typed("allowBackup", TYPE_NULL, 0, ALLOW_BACKUP, raw = "false"))),
            "a component permission as a typed null beside a raw string" to manifest(
                element(
                    "application",
                    children = listOf(element("service", activity, typed("permission", TYPE_NULL, 0, PERMISSION, raw = "android.permission.BIND_JOB_SERVICE"))),
                ),
            ),
            "the package name" to manifest(root = listOf(string("package", "p.q", ns = null, raw = "p.other"))),
            "a string without a raw value" to manifest(element("uses-permission", string("name", "android.permission.VIBRATE", NAME, raw = null))),
            "a string type without a string" to manifest(element("uses-permission", string("name", null, NAME, raw = "android.permission.VIBRATE"))),
        )
        for ((what, bytes) in plants) {
            val (model, result) = audit(bytes)
            assertEquals(1, model!!.namespaceProblems.size, "$what: ${model.namespaceProblems}")
            assertTrue("manifest.foreign-namespace" in result.rules(), "$what: ${result.rules()}")
            assertTrue("Malformed compiled XML: attribute" in strictFailure(bytes), what)
        }

        // The messages name both readings.
        val permission = audit(plants.getValue("a permission")).first!!.namespaceProblems.single()
        assertTrue(
            "has the raw value \"android.permission.INTERNET\" but the typed value \"android.permission.VIBRATE\"" in permission && "on /manifest/uses-permission" in permission,
            permission,
        )
        val backup = audit(plants.getValue("allowBackup as a typed null beside a raw false")).first!!
        assertEquals("false", backup.applicationAttributes?.get("allowBackup")) // the reading that used to pass
        assertTrue("has the raw value \"false\" beside a typed value that is not a string (type 0x00)" in backup.namespaceProblems.single(), backup.namespaceProblems.toString())
        assertTrue("has the typed value \"android.permission.VIBRATE\" but no raw value" in strictFailure(plants.getValue("a string without a raw value")))
        assertTrue("is typed as a string but names none" in strictFailure(plants.getValue("a string type without a string")))
    }

    @Test
    fun `a split name with two readings cannot decide how the APK is judged`() {
        val pkg = string("package", "p.q", ns = null)
        assertNull(PackageAuditor.splitName(manifest()))
        assertEquals("config.en", PackageAuditor.splitName(manifest(root = listOf(pkg, string("split", "config.en", ns = null)))))

        // Typed "config.en" and no raw value: the audit would judge a split, the installer's raw-first reader sees the app.
        for (raw in listOf(null, "", "other")) {
            val forged = manifest(root = listOf(pkg, string("split", "config.en", ns = null, raw = raw)))
            val e = assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) { PackageAuditor.splitName(forged) }
            assertTrue("Malformed compiled XML: attribute split " in e.message.orEmpty(), e.message)
            assertTrue("manifest.foreign-namespace" in audit(forged).second.rules())
        }

        // Another attribute's two readings are the manifest audit's to report: the split name itself is readable.
        val elsewhere = manifest(root = listOf(string("package", "p.q", ns = null, raw = "p.other"), string("split", "config.en", ns = null)))
        assertEquals("config.en", PackageAuditor.splitName(elsewhere))
        assertTrue("manifest.foreign-namespace" in audit(elsewhere).second.rules())
    }

    @Test
    fun `a distribution type with two readings is not read`() {
        val dist = SecurityPolicy.DISTRIBUTION_NS
        fun module(type: Attr) = manifest(Element("module", listOf(type), namespace = dist))
        assertEquals("asset-pack", PackageAuditor.distributionType(module(string("type", "asset-pack", ns = dist))))
        assertNull(PackageAuditor.distributionType(manifest()))
        assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) {
            PackageAuditor.distributionType(module(string("type", "feature", ns = dist, raw = "asset-pack")))
        }
    }

    @Test
    fun `backup rules with two readings cannot be audited`(@TempDir dir: File) {
        // The platform reads the rules raw-first (FullBackup.BackupScheme: getAttributeValue(null, "path")).
        val rules = XmlTrees.fromDom(SecureXml.parse(Fixtures.template("src/main/res/xml/data_extraction_rules.xml").inputStream()).documentElement)
        val manifestModel = Fixtures.parse(
            Fixtures.manifestXml(applicationAttributes = """android:allowBackup="true" android:dataExtractionRules="@0x7f010000" """),
        )
        fun shipped(file: Element): AuditResult {
            val apk = CompiledXml.apk(dir, mapOf("resources.arsc" to CompiledXml.resourceTable("res/xml/a.xml"), "res/xml/a.xml" to CompiledXml.encode(file)))
            return PackageAuditor.auditBackupRules("app.apk", apk, manifestModel)
        }

        // The control: the template's rules, as aapt2 compiles them.
        val clean = shipped(CompiledXml.fromText(rules))
        assertEquals(emptyList<Violation>(), clean.violations)
        assertTrue(clean.facts.any { "-> res/xml/a.xml" in it }, clean.facts.toString())

        // Typed: the PIN store is excluded, as the audit wants. Raw, which is what the device reads: another file is.
        var forgedAttributes = 0
        val forged = shipped(
            CompiledXml.fromText(rules) { node, attribute ->
                if (node.name == "exclude" && attribute.name == "path") {
                    forgedAttributes++
                    string("path", attribute.value, ns = null, raw = "datastore/nothing.pb")
                } else {
                    null
                }
            },
        )
        assertEquals(3, forgedAttributes)
        assertEquals(listOf("package.backup-rules-unreadable"), forged.rules())
        // The strict reader stops at the file: rules that cannot be read are not listed as resolved.
        assertTrue(
            "attribute \"path\" of element \"exclude\" has the raw value \"datastore/nothing.pb\" but the typed value \"datastore/parental.pb\"" in
                forged.violations.single().what,
            forged.violations.single().what,
        )
        assertEquals(emptyList<String>(), forged.facts)

        // The text that the rules auditor reads is written from the strict reader's tree; the writer refuses a tree
        // that still has two readings as well.
        val lenient = BinaryXml.parseKeepingConflicts(CompiledXml.encode(element("exclude", string("path", "a", ns = null, raw = "b"))))
        val refused = assertThrows(BinaryXml.MalformedBinaryXmlException::class.java) { ResourceTable.toXmlText(lenient) }
        assertTrue("attribute path of <exclude> has the raw value \"b\" but the typed value \"a\"" in refused.message.orEmpty(), refused.message)
    }

    @Test
    fun `the lenient reader keeps the tree, and its messages quote file content safely`() {
        val bytes = manifest(element("uses-permission", string("name", "a.b", NAME, raw = "line one\n\"two\" \\ ‮" + "x".repeat(200))))
        val attribute = BinaryXml.parseKeepingConflicts(bytes).children.single().attributes.single()
        assertEquals("a.b", attribute.value)
        val conflict = attribute.conflict.orEmpty()
        assertTrue("has the raw value \"line one\\u000a\\u0022two\\u0022 \\u005c \\u202e" in conflict, conflict)
        assertTrue(conflict.all { it.code in 0x20..0x7e }, conflict)
        assertTrue(conflict.length < 300, conflict)
        // A text manifest has no second reading.
        assertTrue(XmlTrees.fromDom(SecureXml.parse("""<a b="c" />""".byteInputStream()).documentElement).attributes.all { it.conflict == null && it.type == null })
    }

    private companion object {
        const val TTS = "android.intent.action.TTS_SERVICE"
        const val MAIN = "android.intent.action.MAIN"
        const val TTS_LINE = "  - intent action=$TTS  [known-safe §9.2: text-to-speech engines, from :core:speech]"

        // android.R.attr of android-37.1 (javap -constants android.R$attr), in ascending order.
        const val NAME = 0x01010003
        const val PERMISSION = 0x01010006
        const val DEBUGGABLE = 0x0101000f
        const val EXPORTED = 0x01010010
        const val AUTHORITIES = 0x01010018
        const val SCHEME = 0x01010027
        const val ALLOW_BACKUP = 0x01010280
    }
}
