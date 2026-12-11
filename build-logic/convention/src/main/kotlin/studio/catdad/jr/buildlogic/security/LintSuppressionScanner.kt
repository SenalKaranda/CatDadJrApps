package studio.catdad.jr.buildlogic.security

import java.io.File

/**
 * Inline suppressions of the security lints in a module's own sources and manifests (WP-C01 review L1):
 * `tools:ignore` in XML, `@SuppressLint` / `@Suppress` / `@SuppressWarnings` and `//noinspection` in Kotlin and
 * Java. Lint honours all of them, so each one would switch a fatal security check off for that code. Only
 * the ids of [LintPolicy.requiredFatal] (and `all`) fail; suppressing any other check is fine.
 */
internal object LintSuppressionScanner {

    private const val SPEC = "00-shared-platform §9.6(5)"
    private const val MAX_FILE_BYTES = 4L shl 20

    private val annotation = Regex(
        """@(?:file:|field:|get:|set:|param:)?(?:[A-Za-z_][\w.]*\.)?(?:SuppressLint|Suppress|SuppressWarnings)\s*\(([^)]*)\)""",
    )
    private val stringLiteral = Regex("\"([^\"\\\\]*(?:\\\\.[^\"\\\\]*)*)\"")
    private val noInspection = Regex("""noinspection\s+([^\r\n*]+)""")
    private val toolsIgnoreFallback = Regex("""\bignore\s*=\s*["']([^"']*)["']""")

    private val ids: Set<String> = LintPolicy.requiredFatal

    fun audit(files: List<File>, moduleDir: File?): AuditResult {
        val out = AuditCollector()
        var scanned = 0
        for (file in files) {
            if (!file.isFile) continue
            scanned++
            val label = moduleDir?.let { file.relativeToOrNull(it)?.invariantSeparatorsPath }?.takeUnless { it.startsWith("..") } ?: file.path
            if (file.length() > MAX_FILE_BYTES) {
                out.violation(
                    rule = "lint.security-suppression",
                    what = "$label is larger than $MAX_FILE_BYTES bytes and was not scanned for lint suppressions.",
                    why = "A file that cannot be scanned could suppress a security lint unseen.",
                    fix = "Split the file.",
                    spec = SPEC,
                )
                continue
            }
            val text = file.readText()
            val found = if (file.extension.equals("xml", ignoreCase = true)) xmlSuppressions(text) else codeSuppressions(text)
            for ((line, id) in found) {
                out.violation(
                    rule = "lint.security-suppression",
                    what = "$label line $line suppresses the security lint $id.",
                    why = "Security lints are fatal in every module (00 §9.6 check 5); an inline suppression switches " +
                        "the check off for that code where no build setting can see it.",
                    fix = "Remove the suppression and fix the finding. If it is a false positive, report it for the " +
                        "security review (SUBAGENT-BRIEFING §5) instead of suppressing it. This cannot be allowlisted.",
                    spec = SPEC,
                )
            }
        }
        out.fact("scanned $scanned source / manifest / resource file(s) for suppressions of ${ids.size} security lint ids")
        return out.result()
    }

    /** (line, id) pairs of suppressed security ids in Kotlin / Java / Gradle Kotlin source. */
    internal fun codeSuppressions(text: String): List<Pair<Int, String>> {
        val result = ArrayList<Pair<Int, String>>()
        for (match in annotation.findAll(text)) {
            val names = stringLiteral.findAll(match.groupValues[1]).flatMap { it.groupValues[1].split(',') }
            names.map { it.trim() }.filter(::isSecurityId).forEach { result += lineOf(text, match.range.first) to it }
        }
        for (match in noInspection.findAll(text)) {
            match.groupValues[1].split(',', ' ', '\t').map { it.trim() }.filter(::isSecurityId)
                .forEach { result += lineOf(text, match.range.first) to it }
        }
        return result.distinct()
    }

    /** (line, id) pairs of `tools:ignore` values (any prefix bound to the tools namespace) in an XML file. */
    internal fun xmlSuppressions(text: String): List<Pair<Int, String>> {
        val result = ArrayList<Pair<Int, String>>()
        val fromDom = runCatching {
            XmlTrees.fromDom(SecureXml.parse(text.byteInputStream()).documentElement).walk()
                .flatMap { node -> node.attributes.filter { it.namespace == SecurityPolicy.TOOLS_NS && it.name == "ignore" } }
                .flatMap { it.value.split(',') }.map { it.trim() }.filter(::isSecurityId).toList()
        }.getOrNull()
        // Line numbers come from a plain text search; it also covers files the hardened parser refuses.
        for (match in toolsIgnoreFallback.findAll(text)) {
            match.groupValues[1].split(',').map { it.trim() }.filter(::isSecurityId)
                .forEach { result += lineOf(text, match.range.first) to it }
        }
        fromDom?.filter { id -> result.none { it.second == id } }?.forEach { result += 0 to it }
        for (match in noInspection.findAll(text)) {
            match.groupValues[1].split(',', ' ', '\t').map { it.trim().removeSuffix("-->") }.filter(::isSecurityId)
                .forEach { result += lineOf(text, match.range.first) to it }
        }
        return result.distinct()
    }

    private fun isSecurityId(id: String): Boolean = id in ids || id.equals("all", ignoreCase = true)

    private fun lineOf(text: String, offset: Int): Int = text.substring(0, offset).count { it == '\n' } + 1
}
