package studio.catdad.jr.buildlogic.security

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * The 00 §9.6(6) "release APK check" on what actually ships (WP-C01 review H1, H2): the compiled manifest
 * inside the final APK, or inside each module of the final AAB, read back and judged by the same
 * [ManifestAuditor] policy as the merged manifest. Anything that changes the manifest after the merged-
 * manifest audit (aapt2 parameters, a later manifest transform, a plugin) shows up here.
 */
internal object PackageAuditor {

    const val APK_MANIFEST = "AndroidManifest.xml"
    private const val MAX_MANIFEST_BYTES = 8 shl 20
    private val bundleManifest = Regex("""([^/]+)/manifest/AndroidManifest\.xml""")

    class PackageReadException(message: String) : Exception(message)

    /** The compiled `AndroidManifest.xml` of an APK, read through the central directory as the installer does. */
    fun apkManifest(apk: File): ByteArray = ZipFile(apk).use { zip ->
        val entries = zip.entries().asSequence().filter { it.name == APK_MANIFEST }.toList()
        if (entries.size != 1) throw PackageReadException("${apk.name} has ${entries.size} $APK_MANIFEST entries; expected exactly one")
        val entry = entries.single()
        if (entry.size !in 0..MAX_MANIFEST_BYTES.toLong()) throw PackageReadException("${apk.name}: $APK_MANIFEST is too large")
        zip.getInputStream(entry).use { readCapped(it, apk.name) }
    }

    /** Module name -> proto-format manifest bytes, for every module of an AAB (base, features, asset packs). */
    fun bundleManifests(aab: File): List<Pair<String, ByteArray>> = ZipFile(aab).use { zip ->
        val result = zip.entries().asSequence().mapNotNull { entry ->
            val module = bundleManifest.matchEntire(entry.name)?.groupValues?.get(1) ?: return@mapNotNull null
            if (module == "BUNDLE-METADATA") return@mapNotNull null
            module to zip.getInputStream(entry).use { readCapped(it, "${aab.name}!/${entry.name}") }
        }.toList()
        val duplicates = result.groupBy { it.first }.filterValues { it.size > 1 }.keys
        if (duplicates.isNotEmpty()) throw PackageReadException("${aab.name} has more than one manifest for module(s) $duplicates")
        if (result.none { it.first == "base" }) throw PackageReadException("${aab.name} has no base/manifest/AndroidManifest.xml")
        result.sortedBy { it.first }
    }

    /**
     * Copies `<module>/resources.pb` and `<module>/res/` of an AAB into [out] at the root, the layout
     * `aapt2 convert` reads (proto APK). Entries are capped; names that could escape (`..`) are refused.
     */
    fun copyModuleResources(aab: File, module: String, out: ZipOutputStream) = ZipFile(aab).use { zip ->
        var total = 0L
        val seen = HashSet<String>()
        for (entry in zip.entries()) {
            if (entry.isDirectory || !entry.name.startsWith("$module/")) continue
            val name = entry.name.removePrefix("$module/")
            if (name != "resources.pb" && !name.startsWith("res/")) continue
            if (name.split('/').any { it == ".." || it.isEmpty() }) throw PackageReadException("${aab.name}!/${entry.name}: bad entry name")
            if (!seen.add(name)) throw PackageReadException("${aab.name} has more than one ${entry.name}")
            val bytes = zip.getInputStream(entry).use { it.readNBytes(MAX_TABLE_BYTES + 1) }
            if (bytes.size > MAX_TABLE_BYTES) throw PackageReadException("${aab.name}!/${entry.name} is too large")
            total += bytes.size
            if (total > MAX_MODULE_BYTES) throw PackageReadException("${aab.name}: module $module has too many resource bytes")
            out.putNextEntry(ZipEntry(name))
            out.write(bytes)
            out.closeEntry()
        }
    }

    private const val MAX_MODULE_BYTES = 512L shl 20

    /**
     * The `split` attribute of a compiled manifest's root (`config.arm64_v8a`, a feature name), or null for a base APK.
     * It decides whether the APK is judged as the app or as a split, so a `split` with two readings fails here.
     * Any other attribute with two readings is reported by the audit of the manifest ([audit]).
     */
    fun splitName(manifest: ByteArray): String? =
        BinaryXml.parseKeepingConflicts(manifest).attributes.firstOrNull { it.namespace == null && it.name == "split" }?.let(::oneReading)

    /** `dist:type` of `<dist:module>` in a compiled module manifest (`asset-pack`, `ai-pack`, …), or null. */
    fun distributionType(manifest: ByteArray): String? =
        BinaryXml.parseKeepingConflicts(manifest).children
            .firstOrNull { it.namespace == SecurityPolicy.DISTRIBUTION_NS && it.name == "module" }
            ?.attributes?.firstOrNull { it.namespace == SecurityPolicy.DISTRIBUTION_NS && it.name == "type" }?.let(::oneReading)

    /** The value of an attribute that this object decides on; an attribute with two readings ([XmlAttr.conflict]) fails. */
    private fun oneReading(attribute: XmlAttr): String {
        attribute.conflict?.let { throw BinaryXml.MalformedBinaryXmlException("Malformed compiled XML: attribute ${attribute.display()} $it") }
        return attribute.value
    }

    /**
     * Copies every `.apk` of an `.apks` set (bundletool's output) into [dir]; entry name -> file. Names are data:
     * files are numbered, never named after the entry. Capped like the manifests.
     */
    fun extractApks(apks: File, dir: File): List<Pair<String, File>> = ZipFile(apks).use { zip ->
        dir.mkdirs()
        var total = 0L
        zip.entries().asSequence().filter { !it.isDirectory && it.name.lowercase().endsWith(".apk") }.mapIndexed { index, entry ->
            val target = File(dir, "$index.apk")
            zip.getInputStream(entry).use { input ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_MODULE_BYTES) throw PackageReadException("${apks.name} holds more than $MAX_MODULE_BYTES bytes of APKs")
                        out.write(buffer, 0, read)
                    }
                }
            }
            entry.name to target
        }.toList()
    }

    private fun readCapped(input: java.io.InputStream, label: String): ByteArray {
        val bytes = input.readNBytes(MAX_MANIFEST_BYTES + 1)
        if (bytes.size > MAX_MANIFEST_BYTES) throw PackageReadException("$label: manifest is larger than $MAX_MANIFEST_BYTES bytes")
        return bytes
    }

    /** Audits one compiled manifest; [label] names the APK or AAB module. */
    fun audit(label: String, manifest: ByteArray, policy: ManifestPolicy): Pair<ManifestModel?, AuditResult> {
        val out = AuditCollector()
        val model = try {
            ManifestParser.parseCompiled(manifest)
        } catch (e: Exception) {
            out.violation(
                rule = "package.unreadable",
                what = "$label: the compiled manifest cannot be read (${e.message}).",
                why = "What cannot be read cannot be shown to be safe to ship.",
                fix = "Rebuild from a clean checkout; if it persists, something rewrote the package after aapt2.",
                spec = SPEC,
            )
            return null to out.result()
        }
        out.fact("[$label]")
        return model to (out.result() + ManifestAuditor.audit(model, policy))
    }

    /**
     * Cross-check with aapt2's own reading of the package (`aapt2 dump badging`): the permissions it reports
     * and its debuggable flag must agree with [model]. A disagreement means the decoder and the tool read
     * the package differently, and the build stops rather than trusting either.
     */
    fun crossCheck(label: String, model: ManifestModel, badging: String): AuditResult {
        val out = AuditCollector()
        val implied = HashSet<String>()
        val permissions = LinkedHashSet<String>()
        var debuggable = false
        for (line in badging.lineSequence()) {
            when {
                line.startsWith("uses-implied-permission:") -> quoted(line, "name")?.let { implied += it }
                line.startsWith("uses-permission:") || line.startsWith("uses-permission-sdk-23:") ->
                    quoted(line, "name")?.let { permissions += it }
                line.trim() == "application-debuggable" -> debuggable = true
            }
        }
        val unexpected = permissions - implied - model.usesPermissions.toSet()
        if (unexpected.isNotEmpty()) {
            out.violation(
                rule = "package.decoder-mismatch",
                what = "$label: aapt2 reports permission(s) $unexpected that the compiled-manifest decoder did not find.",
                why = "The audit must read the package the way the platform does; two readings that differ cannot both be trusted.",
                fix = "Report this to the security review with the APK; do not ship it.",
                spec = SPEC,
            )
        }
        val decodedDebuggable = model.applicationAttributes?.get("debuggable").let { it != null && it != "false" }
        if (debuggable && !decodedDebuggable) {
            out.violation(
                rule = "package.decoder-mismatch",
                what = "$label: aapt2 reports the package as debuggable, the compiled-manifest decoder does not.",
                why = "The audit must read the package the way the platform does.",
                fix = "Report this to the security review with the APK; do not ship it.",
                spec = SPEC,
            )
        }
        out.fact("aapt2 dump badging agrees: ${permissions.size} permission(s), debuggable=$debuggable")
        return out.result()
    }

    /**
     * WP-C01 re-review N5: the `android:dataExtractionRules` of the shipped manifest must lead to rules that
     * protect the parent PIN. The resource id is resolved through the APK's `resources.arsc` (every
     * configuration), each file is decoded and judged by [BackupRulesAuditor], exactly as the source file is.
     * A manifest that points at other rules than the ones audited in the source tree is caught here.
     */
    fun auditBackupRules(label: String, apk: File, model: ManifestModel): AuditResult {
        val reference = model.applicationAttributes?.get("dataExtractionRules") ?: return AuditResult.EMPTY
        if (!COMPILED_APP_RESOURCE.matches(reference)) return AuditResult.EMPTY // ManifestAuditor reports it.
        val out = AuditCollector()
        var rules = AuditResult.EMPTY
        fun unreadable(problem: String) = out.violation(
            rule = "package.backup-rules-unreadable",
            what = "$label: android:dataExtractionRules=\"$reference\" cannot be audited: $problem.",
            why = "The rules that ship decide whether the parent PIN leaves the device; rules that cannot be read " +
                "cannot be shown to exclude it.",
            fix = "Point android:dataExtractionRules at @xml/data_extraction_rules (copied from the template) and " +
                "rebuild from a clean checkout.",
            spec = SPEC,
        )
        try {
            ZipFile(apk).use { zip ->
                val values = ResourceTable.values(entryBytes(zip, apk.name, RESOURCES, MAX_TABLE_BYTES), reference.drop(3).toLong(16).toInt())
                if (values.isEmpty()) unreadable("the resource id is not in resources.arsc")
                for (value in values.distinct()) {
                    if (value.typeName != "xml") {
                        unreadable("it is an @${value.typeName} resource, not @xml")
                        continue
                    }
                    // Strict: the platform reads the rules raw-first, so a rule with two readings cannot be judged.
                    val node = BinaryXml.parse(entryBytes(zip, apk.name, value.path, MAX_MANIFEST_BYTES))
                    out.fact("dataExtractionRules $reference -> ${value.path}")
                    val text = ResourceTable.toXmlText(node)
                    rules += BackupRulesAuditor.audit("$label!/${value.path}", text.byteInputStream())
                }
            }
        } catch (e: Exception) {
            unreadable(e.message ?: e.toString())
        }
        return out.result() + rules
    }

    private fun entryBytes(zip: ZipFile, apk: String, name: String, max: Int): ByteArray {
        val entries = zip.entries().asSequence().filter { it.name == name }.toList()
        if (entries.size != 1) throw PackageReadException("$apk has ${entries.size} $name entries; expected exactly one")
        return zip.getInputStream(entries.single()).use { input ->
            input.readNBytes(max + 1).also { if (it.size > max) throw PackageReadException("$apk!/$name is larger than $max bytes") }
        }
    }

    private const val RESOURCES = "resources.arsc"
    private const val MAX_TABLE_BYTES = 64 shl 20
    private val COMPILED_APP_RESOURCE = Regex("""@0x7f[0-9a-f]{6}""")

    /** Value of `key='…'` in an aapt2 badging line (aapt2 escapes quotes and line breaks there). */
    private fun quoted(line: String, key: String): String? {
        val start = line.indexOf("$key='").takeIf { it >= 0 }?.plus(key.length + 2) ?: return null
        val end = line.indexOf('\'', start).takeIf { it >= 0 } ?: return null
        return line.substring(start, end)
    }

    private const val SPEC = "00-shared-platform §9.6(6)"
}
