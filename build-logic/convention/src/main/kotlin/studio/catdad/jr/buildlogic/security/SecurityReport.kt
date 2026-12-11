package studio.catdad.jr.buildlogic.security

/** One titled block of a variant's security report. */
internal class ReportSection(val title: String, val result: AuditResult)

/** Renders the per-variant report file and the build failure message. Pure functions. */
internal object SecurityReport {

    const val DOCS = "docs/build/README.md"

    private const val DO_NOT_WEAKEN =
        "Never weaken or bypass this check to make a build pass (${SecurityPolicy.BRIEFING} §1.10): fix the cause " +
            "or report it. Exceptions that a spec allows are declared per module in catdadSecurity { }: see $DOCS."

    /** Violations for allowlist entries that nothing needed: allowlists must not outlive their reason. */
    fun unusedAllowlistEntries(allowlist: Allowlist, used: Set<String>): AuditResult {
        val out = AuditCollector()
        for ((category, name, reason) in allowlist.all()) {
            if (category.key(name) in used) continue
            out.violation(
                rule = "allowlist.unused",
                what = "Unused allowlist entry: catdadSecurity { ${category.dslName}.allow(\"$name\", …) } (reason given: $reason)",
                why = "Nothing in this variant needs the exception. Stale allowlist entries would silently permit " +
                    "the item if it ever came back.",
                fix = "Delete the entry from the module's build file. If only debuggable builds need it, use " +
                    "${category.dslName}.allowInDebuggableBuilds(...).",
                spec = "00-shared-platform §9.6; $DOCS",
            )
        }
        return out.result()
    }

    fun render(projectPath: String, variant: String, kind: String, sections: List<ReportSection>, allowlist: Allowlist): String {
        val violations = sections.flatMap { it.result.violations }
        return buildString {
            appendLine("CatDad Jr security report for $projectPath ($variant, $kind module)")
            appendLine("Checks: ${SecurityPolicy.SPEC} §9.1, §9.2, §9.6. How to read and fix: $DOCS")
            appendLine("Result: " + if (violations.isEmpty()) "PASS" else "FAIL, ${violations.size} violation(s)")
            for (section in sections) {
                appendLine()
                appendLine("[${section.title}]")
                section.result.facts.forEach { appendLine(it) }
                if (section.result.facts.isEmpty() && section.result.violations.isEmpty()) appendLine("(nothing to report)")
                if (section.result.violations.isNotEmpty()) appendLine("-> ${section.result.violations.size} violation(s), listed below")
            }
            appendLine()
            appendLine("[allowlist in effect]")
            val entries = allowlist.all()
            if (entries.isEmpty()) appendLine("(none)")
            entries.forEach { (category, name, reason) -> appendLine("${category.dslName}: $name (reason: $reason)") }
            if (violations.isNotEmpty()) {
                appendLine()
                appendLine("[violations]")
                append(renderViolations(violations))
            }
        }
    }

    fun failureMessage(projectPath: String, variant: String, violations: List<Violation>, reportPath: String): String =
        buildString {
            appendLine("CatDad Jr security check FAILED for $projectPath ($variant): ${violations.size} violation(s).")
            appendLine()
            append(renderViolations(violations))
            appendLine()
            appendLine("Full report: $reportPath")
            append(DO_NOT_WEAKEN)
        }

    private fun renderViolations(violations: List<Violation>): String = buildString {
        violations.forEachIndexed { index, violation ->
            appendLine("${index + 1}. [${violation.rule}] ${violation.what}")
            appendLine("   Why:  ${violation.why.indentContinuation()}")
            appendLine("   Fix:  ${violation.fix.indentContinuation()}")
            appendLine("   Spec: ${violation.spec}")
        }
    }

    private fun String.indentContinuation(): String = lines().joinToString("\n         ")
}
