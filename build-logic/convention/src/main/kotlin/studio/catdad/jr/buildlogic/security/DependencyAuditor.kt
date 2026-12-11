package studio.catdad.jr.buildlogic.security

import java.io.File

/** One component on a resolved runtime classpath, as plain data (no Gradle types). */
internal data class ClasspathComponent(
    val group: String,
    val name: String,
    val version: String,
    /** How the build reaches it, root first, e.g. `[project :sample, androidx.activity:activity:1.13.0]`. */
    val path: List<String>,
    /** Gradle project path when the component is a module of this build, else null. */
    val projectPath: String?,
) {
    val coordinates: String get() = "$group:$name"
    val display: String get() = if (projectPath != null) "project $projectPath ($coordinates)" else "$coordinates:$version"
}

/**
 * Which test code a variant's runtime classpath must not contain (WP-C03 security review L3).
 */
internal enum class TestCodeScope(val variantDescription: String) {
    /**
     * Library and JVM modules: they ship through an app, whose classpath is checked. (`:core:testing` is
     * itself such a library, made of test code.)
     */
    NONE("a library"),

    /**
     * Debuggable app and dynamic-feature variants: [SecurityPolicy.TEST_SUPPORT_PROJECT]. Test frameworks
     * there are caught by what they merge into the manifest (androidx.test's exported
     * `InstrumentationActivityInvoker$*` activities fail `manifest.exported-component`).
     */
    DEBUGGABLE_APP("a debuggable app variant"),

    /** Shipping app and dynamic-feature variants (not debuggable, or the release build type): every test family. */
    SHIPPING_APP("a shipping app variant"),
}

/**
 * Dependency deny-list on a resolved runtime classpath (00-shared-platform §9.6 check 3, plus
 * `androidx.security:security-crypto`, §9.3).
 *
 * Three tiers, see [SecurityPolicy]: hard rules (real Maven groups, never allowlistable), pattern
 * rules (loose text matches from the spec's list) and extended rules (other network / telemetry /
 * ads SDKs); the last two accept a per-module allowlist entry with a written reason. Before all of
 * them, test code ([TestCodeScope]): never allowlistable.
 */
internal object DependencyAuditor {

    private const val SPEC = "00-shared-platform §9.6(3), §9.5; SUBAGENT-BRIEFING §1.1, §1.3"

    private const val TEST_CODE_SPEC = "docs/build/README.md §3.1; 00-shared-platform §9.2, §9.5; WP-C03 security review L3"

    /** Prefix for allowlisting a local jar / directory dependency: `dependencies.allow("file:libs/foo.jar", ...)`. */
    const val FILE_PREFIX = "file:"

    /** The test-code rule [component] breaks in [scope], as a label, or null. */
    fun testCodeLabel(component: ClasspathComponent, scope: TestCodeScope): String? = when {
        scope == TestCodeScope.NONE -> null
        component.projectPath == SecurityPolicy.TEST_SUPPORT_PROJECT ->
            "the test-support module (fakes and test helpers; test configurations only)"
        scope == TestCodeScope.SHIPPING_APP ->
            SecurityPolicy.testFrameworkRules.firstOrNull { it.matches(component.group, component.name) }?.label
        else -> null
    }

    fun audit(
        components: List<ClasspathComponent>,
        unresolved: List<String>,
        fileDependencies: List<String>,
        allowlist: Allowlist,
        testCode: TestCodeScope,
    ): AuditResult {
        val out = AuditCollector()
        out.fact("runtime classpath: ${components.size} component(s)")

        for (component in components.sortedBy { it.display }) {
            val testLabel = testCodeLabel(component, testCode)
            if (testLabel != null) {
                out.violation(
                    rule = "dependency.test-code",
                    what = "Test code on the runtime classpath of ${testCode.variantDescription}: ${component.display} - $testLabel",
                    why = "Test frameworks and ${SecurityPolicy.TEST_SUPPORT_PROJECT} are for tests only. In an APK they " +
                        "bring exported test activities that any app can start (androidx.test's " +
                        "InstrumentationActivityInvoker), test permissions (REORDER_TASKS), and fakes such as " +
                        "FakeFeatureFlags that ignore the parent's settings. Reached through: " +
                        component.path.joinToString(" -> "),
                    fix = "Declare it with testImplementation or androidTestImplementation only (not implementation, api, " +
                        "debugImplementation or releaseImplementation), and remove whatever pulls it in (see the path " +
                        "above; `gradlew <module>:dependencyInsight --configuration <variant>RuntimeClasspath --dependency " +
                        "${component.name}` shows every path). This cannot be allowlisted.",
                    spec = TEST_CODE_SPEC,
                )
                continue
            }
            val hard = SecurityPolicy.hardDenyRules.firstOrNull { it.matches(component.group, component.name) }
            val soft = SecurityPolicy.patternDenyRules.firstOrNull { it.matches(component.group, component.name) }
                ?: SecurityPolicy.extendedDenyRules.firstOrNull { it.matches(component.group, component.name) }
            val allowedReason = allowlist.reason(AllowCategory.DEPENDENCY, component.coordinates)
            when {
                hard != null -> out.violation(
                    rule = "dependency.denied",
                    what = "Forbidden dependency on the runtime classpath: ${component.display} - ${hard.label}",
                    why = "The apps are fully offline, with no analytics, crash reporting, ads or Play Services " +
                        "(00 §1, §9.5). Reached through: ${component.path.joinToString(" -> ")}",
                    fix = "Remove the dependency that pulls it in (see the path above; " +
                        "`gradlew <module>:dependencyInsight --configuration <variant>RuntimeClasspath --dependency " +
                        "${component.name}` shows every path). This family cannot be allowlisted.",
                    spec = SPEC,
                )

                soft != null && allowedReason != null -> {
                    out.used(AllowCategory.DEPENDENCY, component.coordinates)
                    out.fact("  ${component.display}  [deny-list match \"${soft.id}\" allowlisted: $allowedReason]")
                }

                soft != null -> out.violation(
                    rule = "dependency.denied",
                    what = "Denied dependency on the runtime classpath: ${component.display} - ${soft.label}",
                    why = "It matches the dependency deny-list (network clients, telemetry, ads, billing). " +
                        "Reached through: ${component.path.joinToString(" -> ")}",
                    fix = "Remove the dependency that pulls it in. If the match is a false positive, or the " +
                        "dependency policy review in 00 §9.5 approved it (recorded in docs/licenses/dependencies.md): " +
                        "catdadSecurity { dependencies.allow(\"${component.coordinates}\", reason = \"<review reference>\") }",
                    spec = SPEC,
                )

                else -> out.fact("  ${component.display}")
            }
        }

        for (failure in unresolved.distinct().sorted()) {
            out.violation(
                rule = "dependency.unresolved",
                what = "Unresolved dependency on the runtime classpath: $failure",
                why = "A dependency that cannot be resolved cannot be audited against the deny-list.",
                fix = "Fix the coordinates or the version catalog entry (gradle/libs.versions.toml).",
                spec = SPEC,
            )
        }

        for (file in fileDependencies.distinct().sorted()) {
            val key = FILE_PREFIX + file
            val allowedReason = allowlist.reason(AllowCategory.DEPENDENCY, key)
            if (allowedReason != null) {
                out.used(AllowCategory.DEPENDENCY, key)
                out.fact("  local file dependency $file  [allowlisted: $allowedReason]")
            } else {
                out.violation(
                    rule = "dependency.local-file",
                    what = "Local file dependency on the runtime classpath: $file",
                    why = "Jars and directories added with files()/fileTree() have no coordinates: they bypass the " +
                        "version catalog, Gradle dependency verification and this deny-list.",
                    fix = "Depend on a pinned library from gradle/libs.versions.toml or on a project module instead. " +
                        "If a spec requires the file: catdadSecurity { dependencies.allow(\"$key\", reason = \"<spec section>\") }",
                    spec = SPEC,
                )
            }
        }
        return out.result()
    }

    /**
     * Local files among the resolved runtime artifacts (WP-C01 review H3): a `files()` jar of ANY module on
     * the classpath, not only the ones this module declares. One entry per component; the key is the path
     * relative to this module, or to the root project, as `dependencies.allow("file:<key>")` takes it.
     */
    fun localFileKeys(artifacts: List<ClasspathArtifact>): List<String> =
        artifacts.filter { it.localFile }
            .groupBy { it.component }
            .map { (component, group) -> group.firstNotNullOfOrNull { it.fileKey } ?: component }
            .distinct()
            .sorted()

    /**
     * Content scan of every runtime artifact (WP-C01 review M2, L3): denied class-path families inside the
     * archive, archives that cannot be scanned, and global options in the consumer R8 rules they ship.
     */
    fun auditContent(artifacts: List<ClasspathArtifact>, scans: Map<File, ArchiveScan>, allowlist: Allowlist): AuditResult {
        val out = AuditCollector()
        var result = AuditResult.EMPTY
        var scanned = 0
        var ruleFiles = 0
        for (artifact in artifacts.distinctBy { it.file }.sortedBy { it.component }) {
            val scan = scans[artifact.file] ?: continue
            scanned++
            for (problem in scan.problems) {
                out.violation(
                    rule = "dependency.unscannable",
                    what = "A runtime classpath archive could not be scanned: $problem (${artifact.component})",
                    why = "What cannot be scanned cannot be shown to be free of network, telemetry and ads code. " +
                        "Oversized, deeply nested or malformed archives are refused on purpose (zip bombs, hidden entries).",
                    fix = "Remove the dependency, or replace it with a well-formed release from gradle/libs.versions.toml. " +
                        "This cannot be allowlisted.",
                    spec = SPEC,
                )
            }
            for (hit in scan.hits) {
                val allowedReason = artifact.coordinates?.takeUnless { hit.rule.hard }
                    ?.let { allowlist.reason(AllowCategory.DEPENDENCY, it) }
                if (allowedReason != null) {
                    out.used(AllowCategory.DEPENDENCY, artifact.coordinates!!)
                    out.fact("  ${artifact.component}: contains ${hit.entry}  [content match \"${hit.rule.id}\" allowlisted: $allowedReason]")
                    continue
                }
                out.violation(
                    rule = "dependency.denied-content",
                    what = "${hit.rule.label} code inside a runtime classpath archive: ${hit.entry} in ${artifact.component} " +
                        "(${artifact.file.name})",
                    why = "The classes of a denied family are on the classpath under other coordinates: shaded, vendored " +
                        "or added as a local file (00 §1, §9.5). They would be compiled into the app.",
                    fix = "Remove the archive or the dependency that brings it. " + if (hit.rule.hard) {
                        "This family can never be allowlisted, also not with a file: entry."
                    } else {
                        "Only if the 00 §9.5 review approved this exact module: catdadSecurity { dependencies.allow(" +
                            "\"<group:name>\", reason = \"<review reference>\") }; a file: entry does not exempt content."
                    },
                    spec = SPEC,
                )
            }
            for ((label, text) in scan.consumerRules) {
                ruleFiles++
                result = result + R8RulesAuditor.audit("consumer rules $label", text)
            }
        }
        out.fact("content scan: $scanned archive(s), $ruleFiles consumer R8 rule file(s)")
        return out.result() + result
    }
}
