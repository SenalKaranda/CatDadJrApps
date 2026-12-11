package studio.catdad.jr.buildlogic.security

/**
 * One failed security rule. Every violation says what is wrong, why it matters, how to fix it and
 * where the spec says so, so the build failure is actionable on its own.
 */
internal data class Violation(
    /** Stable rule id, e.g. `manifest.forbidden-permission`. Tests and docs refer to these. */
    val rule: String,
    val what: String,
    val why: String,
    val fix: String,
    val spec: String,
)

/** Result of one auditor: the violations plus human-readable facts for the security report. */
internal data class AuditResult(
    val violations: List<Violation>,
    val facts: List<String>,
    /** Allowlist entries that were actually needed, as `category:name`. */
    val usedAllowlistEntries: Set<String> = emptySet(),
) {
    operator fun plus(other: AuditResult): AuditResult =
        AuditResult(violations + other.violations, facts + other.facts, usedAllowlistEntries + other.usedAllowlistEntries)

    companion object {
        val EMPTY = AuditResult(emptyList(), emptyList())
    }
}

/** Collects violations, report facts and allowlist usage while an auditor runs. */
internal class AuditCollector {
    private val violations = mutableListOf<Violation>()
    private val facts = mutableListOf<String>()
    private val used = linkedSetOf<String>()

    fun violation(rule: String, what: String, why: String, fix: String, spec: String) {
        violations += Violation(rule, what, why, fix, spec)
    }

    fun fact(line: String) {
        facts += line
    }

    fun used(category: AllowCategory, name: String) {
        used += category.key(name)
    }

    fun result(): AuditResult = AuditResult(violations.toList(), facts.toList(), used.toSet())
}

/** The kinds of per-module exceptions a module may declare in `catdadSecurity { }`. */
internal enum class AllowCategory(val dslName: String) {
    PERMISSION("permissions"),
    EXPORTED_COMPONENT("exportedComponents"),
    PROVIDER("providers"),
    STARTUP_INITIALIZER("startupInitializers"),
    DECLARED_PERMISSION("declaredPermissions"),
    DEPENDENCY("dependencies"),
    UNMINIFIED_BUILD_TYPE("unminifiedBuildTypes"),

    /** `<queries>` entries (package visibility), in the text form of [QueryInfo.entry]. */
    QUERY("queries"),
    ;

    fun key(name: String): String = "$dslName:$name"
}

/** The allowlist in effect for one variant: category -> (name -> reason). */
internal class Allowlist(private val entries: Map<AllowCategory, Map<String, String>>) {
    fun reason(category: AllowCategory, name: String): String? = entries[category]?.get(name)

    fun all(): List<Triple<AllowCategory, String, String>> =
        entries.flatMap { (category, names) -> names.map { (name, reason) -> Triple(category, name, reason) } }

    companion object {
        val NONE = Allowlist(emptyMap())
    }
}
