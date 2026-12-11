package studio.catdad.jr.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import studio.catdad.jr.buildlogic.security.Allowlist
import studio.catdad.jr.buildlogic.security.AuditCollector
import studio.catdad.jr.buildlogic.security.AuditResult
import studio.catdad.jr.buildlogic.security.R8Policy
import studio.catdad.jr.buildlogic.security.R8RulesAuditor
import studio.catdad.jr.buildlogic.security.ReportSection
import studio.catdad.jr.buildlogic.security.SecurityReport
import java.io.IOException

/**
 * The post-R8 backstop of the R8 audit (WP-C01-fix2): R8's printed configuration
 * (`build/outputs/mapping/<variant>/configuration.txt`, AGP's `R8_MAPPING_CONFIGURATION`) holds every rule R8 used for
 * the variant, from every source: the module's rule files, AGP's default rules, the CatDad base rules, the consumer
 * rules of every library and module on the classpath, the rules AGP generates from the module's own classes
 * (`META-INF/proguard`) and from resources. It is audited with the same policy as the rule files that
 * [CatdadSecurityCheckTask] reads before R8 ([R8Policy]), so a source that check cannot see is still caught.
 *
 * `minify<Variant>WithR8` is finalized by this task, and packaging (`package<Variant>`, `package<Variant>Bundle`,
 * `bundle<Variant>Aar`) depends on it: nothing is packaged from R8 output whose configuration failed or was not
 * audited. A minified variant without the printed configuration fails. Like every CatDad check it cannot be disabled
 * or excluded ([UnskippableSecurityTask], [SecurityConventionPlugin]).
 */
@DisableCachingByDefault(because = "Security verification")
abstract class CatdadR8CheckTask : UnskippableSecurityTask() {

    @get:Input
    abstract val projectPath: Property<String>

    @get:Input
    abstract val variantName: Property<String>

    /** `application` or `library`, for the report header. */
    @get:Input
    abstract val moduleKind: Property<String>

    /** R8's printed configuration for the variant: exactly one file, which must exist. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val printedConfiguration: ConfigurableFileCollection

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun check() {
        val variant = "${variantName.get()}, after R8"
        val result = audit()
        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        val sections = listOf(ReportSection("R8 configuration (every rule R8 used for this variant)", result))
        report.writeText(SecurityReport.render(projectPath.get(), variant, moduleKind.get(), sections, Allowlist.NONE))
        if (result.violations.isNotEmpty()) {
            throw GradleException(SecurityReport.failureMessage(projectPath.get(), variant, result.violations, report.absolutePath))
        }
        auditCompleted()
    }

    private fun audit(): AuditResult {
        val out = AuditCollector()
        fun missing(what: String) = out.violation(
            rule = "r8.configuration-missing",
            what = what,
            why = "R8's printed configuration is the only complete list of the rules R8 used. Without it, rules from a " +
                "source that the check before R8 cannot read (rules generated from the module's own classes, say) would " +
                "reach the release unaudited.",
            fix = "Do not delete or redirect build/outputs/mapping/<variant>/configuration.txt, and do not change " +
                "minify<Variant>WithR8. Build again from a clean state (./gradlew clean).",
            spec = R8Policy.SPEC,
        )
        val files = printedConfiguration.files.toList()
        val file = files.singleOrNull()
        when {
            file == null -> missing("R8 left no single printed configuration for this variant (found ${files.size}: $files).")
            !file.isFile -> missing("${file.path} does not exist after R8 ran.")
            file.length() > MAX_CONFIGURATION_BYTES -> missing("${file.path} is larger than $MAX_CONFIGURATION_BYTES bytes.")
            else -> {
                val text = try {
                    file.readBytes().toString(Charsets.UTF_8)
                } catch (e: IOException) {
                    missing("${file.path} cannot be read: ${e.message}")
                    return out.result()
                }
                out.fact("R8 configuration: ${file.path}")
                out.fact("every rule R8 used, in order (line in that file, source, rule, verdict):")
                return out.result() + R8RulesAuditor.auditPrintedConfiguration("R8 configuration", text).result
            }
        }
        return out.result()
    }

    internal companion object {
        /** Far above any real configuration (a few hundred KB for a large app); larger fails instead of being skipped. */
        const val MAX_CONFIGURATION_BYTES = 64L shl 20
    }
}
