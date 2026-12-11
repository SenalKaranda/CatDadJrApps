package studio.catdad.jr.buildlogic.security

import java.io.InputStream

/**
 * Audits a FileProvider paths XML (00-shared-platform §8.6): the only shareable location is
 * `cacheDir/share/`. Any other path element would let a granted URI reach creations, databases or
 * the PIN store.
 */
internal object FileProviderPathsAuditor {

    private const val SPEC = "00-shared-platform §8.6, §9.2"
    private const val TEMPLATE = "templates/app/src/main/res/xml/file_paths.xml"

    fun audit(label: String, input: InputStream): AuditResult {
        val out = AuditCollector()
        val root = try {
            SecureXml.parse(input).documentElement
        } catch (e: Exception) {
            out.violation(
                rule = "fileprovider.unreadable",
                what = "$label is not well-formed XML: ${e.message}",
                why = "The FileProvider paths cannot be verified.",
                fix = "Restore the file from $TEMPLATE.",
                spec = SPEC,
            )
            return out.result()
        }
        if (root.tagName != "paths") {
            out.violation(
                rule = "fileprovider.unreadable",
                what = "$label has root element <${root.tagName}>; expected <paths>.",
                why = "The FileProvider paths cannot be verified.",
                fix = "Restore the file from $TEMPLATE.",
                spec = SPEC,
            )
            return out.result()
        }
        val entries = root.childElements()
        out.fact("  $label: " + entries.map { "<${it.tagName} path=\"${it.plainAttr("path").orEmpty()}\"/>" }.ifEmpty { listOf("(no paths)") })
        for (entry in entries) {
            val path = entry.plainAttr("path").orEmpty()
            val normalized = path.split('/').filter { it.isNotEmpty() && it != "." }
            if (entry.tagName == "cache-path" && normalized == listOf(SecurityPolicy.SHARE_CACHE_PATH)) continue
            out.violation(
                rule = "fileprovider.path",
                what = "$label exposes <${entry.tagName} path=\"$path\"/>.",
                why = "FileProvider may only serve cacheDir/share/. Any wider path lets a share grant reach " +
                    "creations, databases or the parent PIN store.",
                fix = "Keep exactly <cache-path name=\"share\" path=\"share/\"/> (see $TEMPLATE) and write exports " +
                    "to cacheDir/share/ before sharing.",
                spec = SPEC,
            )
        }
        return out.result()
    }
}
