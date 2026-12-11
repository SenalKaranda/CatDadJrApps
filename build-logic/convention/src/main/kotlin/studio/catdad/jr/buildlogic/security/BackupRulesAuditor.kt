package studio.catdad.jr.buildlogic.security

import org.w3c.dom.Element
import java.io.InputStream

/**
 * Audits a `dataExtractionRules` XML file (00-shared-platform §6.6, §8.8, §9.6 check 4).
 *
 * What must hold, for cloud backup AND for device-to-device transfer:
 *  1. Both `<cloud-backup>` and `<device-transfer>` exist. A missing section means "back up
 *     everything" for that mode (Android docs, "Control backup on Android 12 or higher").
 *  2. `<cloud-backup disableIfNoEncryptionCapabilities="true">`: no unencrypted cloud backups.
 *  3. Each section names `parental.pb` in an `<exclude>`.
 *  4. No include/exclude combination lets a `parental.pb` at any canonical location through
 *     (checked by simulating the platform's include/exclude semantics).
 *  5. `<cross-platform-transfer platform="ios">` (Android 16 QPR2, API 36.1) exists too, with the same PIN
 *     rules. The official docs say that a missing section means "that mode is fully enabled"; whether that
 *     covers cross-platform transfer is UNCONFIRMED, so the section is required (fail-safe; WP-C01 review M4,
 *     docs/build/README.md).
 *  6. No other section.
 */
internal object BackupRulesAuditor {

    private const val SPEC = "00-shared-platform §6.6, §8.8, §9.6(4)"
    private const val TEMPLATE = "templates/app/src/main/res/xml/data_extraction_rules.xml"
    private val resourceRef = Regex("""@xml/([A-Za-z0-9_.]+)""")

    /** `@xml/name` -> `name`; null for anything else. */
    fun resourceName(attributeValue: String): String? = resourceRef.matchEntire(attributeValue)?.groupValues?.get(1)

    /** Domain -> canonical directory. `file:x` and `root:files/x` are the same file on the device. */
    private val domainRoots: Map<String, List<String>> = mapOf(
        "root" to listOf("ce"),
        "file" to listOf("ce", "files"),
        "database" to listOf("ce", "databases"),
        "sharedpref" to listOf("ce", "shared_prefs"),
        "external" to listOf("external", "files"),
        "device_root" to listOf("de"),
        "device_file" to listOf("de", "files"),
        "device_database" to listOf("de", "databases"),
        "device_sharedpref" to listOf("de", "shared_prefs"),
    )

    /** Directories the platform never backs up unless a rule names them explicitly. */
    private val autoExcluded: List<List<String>> = listOf("ce", "de").flatMap { storage ->
        listOf("no_backup", "cache", "code_cache").map { listOf(storage, it) }
    }

    /**
     * Every place the PIN store could plausibly end up: `noBackupFilesDir` (where 00 §6.3 puts it),
     * `filesDir`, and the default DataStore directory under each; credential- and device-protected.
     */
    private val pinSentinels: List<Sentinel> = listOf(
        Sentinel(listOf("ce", "files", SecurityPolicy.PIN_FILE), "file", SecurityPolicy.PIN_FILE),
        Sentinel(listOf("ce", "files", "datastore", SecurityPolicy.PIN_FILE), "file", "datastore/${SecurityPolicy.PIN_FILE}"),
        Sentinel(listOf("ce", "no_backup", SecurityPolicy.PIN_FILE), "root", "no_backup/${SecurityPolicy.PIN_FILE}"),
        Sentinel(listOf("ce", "no_backup", "datastore", SecurityPolicy.PIN_FILE), "root", "no_backup/datastore/${SecurityPolicy.PIN_FILE}"),
        Sentinel(listOf("de", "files", SecurityPolicy.PIN_FILE), "device_file", SecurityPolicy.PIN_FILE),
        Sentinel(listOf("de", "files", "datastore", SecurityPolicy.PIN_FILE), "device_file", "datastore/${SecurityPolicy.PIN_FILE}"),
        Sentinel(listOf("de", "no_backup", SecurityPolicy.PIN_FILE), "device_root", "no_backup/${SecurityPolicy.PIN_FILE}"),
        Sentinel(listOf("de", "no_backup", "datastore", SecurityPolicy.PIN_FILE), "device_root", "no_backup/datastore/${SecurityPolicy.PIN_FILE}"),
    )

    private class Sentinel(val canonical: List<String>, val domain: String, val path: String) {
        val display: String get() = "<exclude domain=\"$domain\" path=\"$path\"/>"
    }

    private class Rule(val domain: String, val path: String, val canonical: List<String>) {
        val display: String get() = "$domain:$path"
    }

    private class Section(val includes: List<Rule>, val excludes: List<Rule>)

    fun audit(label: String, input: InputStream): AuditResult {
        val out = AuditCollector()
        val root = try {
            SecureXml.parse(input).documentElement
        } catch (e: Exception) {
            out.violation(
                rule = "backup.unreadable",
                what = "$label is not well-formed XML: ${e.message}",
                why = "An unreadable rules file cannot protect the parent PIN.",
                fix = "Restore the file from $TEMPLATE.",
                spec = SPEC,
            )
            return out.result()
        }
        if (root.tagName != "data-extraction-rules") {
            out.violation(
                rule = "backup.not-data-extraction-rules",
                what = "$label has root element <${root.tagName}>; expected <data-extraction-rules>.",
                why = "android:dataExtractionRules needs the Android 12+ format, which covers cloud backup and device transfer.",
                fix = "Restore the file from $TEMPLATE.",
                spec = SPEC,
            )
            return out.result()
        }

        root.childElements().filter { it.tagName !in SECTIONS }.forEach { extra ->
            out.violation(
                rule = "backup.unknown-section",
                what = "$label contains a <${extra.tagName}> section.",
                why = "00 §8.8 covers cloud backup, device-to-device transfer and cross-platform transfer. Any other " +
                    "section would export data somewhere the spec does not cover.",
                fix = "Remove the <${extra.tagName}> section.",
                spec = SPEC,
            )
        }

        for (tag in SECTIONS) {
            val sections = root.childElements(tag)
            when {
                sections.isEmpty() -> out.violation(
                    rule = "backup.section-missing",
                    what = "$label has no <$tag> section.",
                    why = "A missing section means that mode copies ALL app data, including the parent PIN store " +
                        "(${SecurityPolicy.PIN_FILE})" + if (tag == CROSS_PLATFORM) {
                            ". For <$CROSS_PLATFORM> (API 36.1+) that default is UNCONFIRMED in the official docs, so " +
                                "the section is required (fail-safe)."
                        } else {
                            "."
                        },
                    fix = "Add a <$tag> section that excludes ${SecurityPolicy.PIN_FILE} (copy it from $TEMPLATE).",
                    spec = SPEC,
                )

                sections.size > 1 -> out.violation(
                    rule = "backup.duplicate-section",
                    what = "$label has ${sections.size} <$tag> sections.",
                    why = "Only one section per mode is read reliably; the rest could be silently ignored.",
                    fix = "Merge them into a single <$tag> section.",
                    spec = SPEC,
                )

                else -> auditSection(label, tag, sections.single(), out)
            }
        }
        return out.result()
    }

    private const val CROSS_PLATFORM = "cross-platform-transfer"
    private val SECTIONS = listOf("cloud-backup", "device-transfer", CROSS_PLATFORM)

    private fun auditSection(label: String, tag: String, element: Element, out: AuditCollector) {
        if (tag == CROSS_PLATFORM && element.plainAttr("platform") != "ios") {
            out.violation(
                rule = "backup.invalid-rule",
                what = "$label: <$CROSS_PLATFORM> has platform=" +
                    "${element.plainAttr("platform")?.let { "\"$it\"" } ?: "(absent)"}; the only supported value is \"ios\".",
                why = "The platform may ignore a section it does not understand, and then the default applies.",
                fix = "Copy the section from $TEMPLATE.",
                spec = SPEC,
            )
        }
        if (tag == "cloud-backup" && element.plainAttr("disableIfNoEncryptionCapabilities") != "true") {
            out.violation(
                rule = "backup.encryption-flag",
                what = "$label: <cloud-backup> has disableIfNoEncryptionCapabilities=" +
                    "${element.plainAttr("disableIfNoEncryptionCapabilities")?.let { "\"$it\"" } ?: "(absent)"}; it must be \"true\".",
                why = "Without it, a device with no screen lock uploads the child's creations unencrypted.",
                fix = "Write <cloud-backup disableIfNoEncryptionCapabilities=\"true\">.",
                spec = SPEC,
            )
        }

        val section = parseSection(label, tag, element, out)
        out.fact(
            "  <$tag> includes=${section.includes.map { it.display }.ifEmpty { listOf("(none: everything)") }} " +
                "excludes=${section.excludes.map { it.display }}",
        )

        val namesPinFile = section.excludes.any { it.canonical.lastOrNull() == SecurityPolicy.PIN_FILE }
        if (!namesPinFile) {
            out.violation(
                rule = "backup.pin-not-excluded",
                what = "$label: <$tag> does not exclude ${SecurityPolicy.PIN_FILE}.",
                why = "The parent PIN store must stay out of cloud backup and device transfer. A restored PIN hash " +
                    "is useless without the device's Keystore key and would lock parents out, and it must never " +
                    "leave the device (00 §6.6, SUBAGENT-BRIEFING §1.8).",
                fix = "Add <exclude domain=\"file\" path=\"datastore/${SecurityPolicy.PIN_FILE}\"/> to <$tag> " +
                    "(copy the section from $TEMPLATE).",
                spec = SPEC,
            )
        }

        for (sentinel in pinSentinels) {
            val included = if (section.includes.isEmpty()) {
                autoExcluded.none { it.isPrefixOf(sentinel.canonical) }
            } else {
                section.includes.any { it.canonical.isPrefixOf(sentinel.canonical) }
            }
            val excluded = section.excludes.any { it.canonical.isPrefixOf(sentinel.canonical) }
            if (included && !excluded) {
                val cause = section.includes.firstOrNull { it.canonical.isPrefixOf(sentinel.canonical) }
                    ?.let { "the include ${it.display} covers it" }
                    ?: "there is no <include>, so everything is included"
                out.violation(
                    rule = "backup.pin-reachable",
                    what = "$label: <$tag> would back up ${sentinel.domain}:${sentinel.path} ($cause).",
                    why = "If the PIN store is ever written there it leaves the device with the backup (00 §6.6).",
                    fix = "Add ${sentinel.display} to <$tag>, or narrow the <include>.",
                    spec = SPEC,
                )
            }
        }
    }

    private fun parseSection(label: String, tag: String, element: Element, out: AuditCollector): Section {
        val includes = ArrayList<Rule>()
        val excludes = ArrayList<Rule>()
        for (child in element.childElements()) {
            if (tag == CROSS_PLATFORM && child.tagName == "platform-specific-params") continue
            if (child.tagName != "include" && child.tagName != "exclude") {
                out.violation(
                    rule = "backup.invalid-rule",
                    what = "$label: <$tag> contains an unexpected <${child.tagName}> element.",
                    why = "Only <include> and <exclude> are understood; anything else may change what is backed up.",
                    fix = "Remove it.",
                    spec = SPEC,
                )
                continue
            }
            val domain = child.plainAttr("domain")
            val path = child.plainAttr("path")
            val canonical = if (domain != null && path != null) canonical(domain, path) else null
            if (domain == null || path == null || canonical == null) {
                out.violation(
                    rule = "backup.invalid-rule",
                    what = "$label: <$tag> has an invalid <${child.tagName} domain=\"${domain ?: ""}\" path=\"${path ?: ""}\"/>.",
                    why = "The platform skips rules it cannot parse, so an invalid <exclude> silently protects nothing. " +
                        "Valid domains: ${domainRoots.keys.joinToString()}; paths are relative, without \"..\" or wildcards.",
                    fix = "Fix the domain and path.",
                    spec = SPEC,
                )
                continue
            }
            val rule = Rule(domain, path, canonical)
            if (child.tagName == "include") includes += rule else excludes += rule
        }
        return Section(includes, excludes)
    }

    /** Canonical path segments for a rule, or null when the domain or path is invalid. */
    private fun canonical(domain: String, path: String): List<String>? {
        val base = domainRoots[domain] ?: return null
        if (path.isEmpty() || path.startsWith("/") || '*' in path || '\\' in path) return null
        val segments = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) return null
        return base + segments
    }

    private fun List<String>.isPrefixOf(other: List<String>): Boolean =
        size <= other.size && other.subList(0, size) == this
}
