package studio.catdad.jr.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import studio.catdad.jr.buildlogic.security.Allowlist
import studio.catdad.jr.buildlogic.security.GuardAuditor
import studio.catdad.jr.buildlogic.security.ManifestParser
import studio.catdad.jr.buildlogic.security.ReportSection
import studio.catdad.jr.buildlogic.security.SecurityReport

/**
 * `catdadGuardCheck<Variant>` (app modules): the guards every app ships, checked by the build ([GuardAuditor];
 * 00-shared-platform §9.3, §13 WP-C08). It reads **every class that ships with the variant** (AGP's class artifact of
 * scope `ALL`: the module's own Kotlin and Java output, the classes of the project's other modules it depends on, and
 * its external libraries', in folders and jars) and fails when a `DiagLog` or `DiagnosticsEvent.define` call passes
 * anything but string constants, when there is no class at all, when a class jar it was given is missing, when the
 * app's entry activity (from the merged
 * manifest) is not among the classes read, and when the module has no `AppGuardsTest.kt` that runs the parent-UI
 * guards.
 *
 * Its inputs are set by the plugin and locked ([SecurityConventionPlugin]): a build script cannot point it at other
 * classes or another manifest.
 *
 * `catdadSecurityCheck` (so `check`) depends on it, and so does packaging (`package<Variant>`,
 * `package<Variant>Bundle`): no APK or bundle is made from classes it did not pass. Like every CatDad check it cannot
 * be disabled or excluded ([UnskippableSecurityTask], [SecurityConventionPlugin]).
 */
@DisableCachingByDefault(because = "Security verification")
abstract class CatdadGuardCheckTask : UnskippableSecurityTask() {

    @get:Input
    abstract val projectPath: Property<String>

    @get:Input
    abstract val variantName: Property<String>

    /** The variant's class folders (AGP: `ScopedArtifact.CLASSES`, scope `ALL`). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classDirectories: ListProperty<Directory>

    /** The variant's class jars: the `R` jar, the project's other modules, the external libraries. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val classJars: ListProperty<RegularFile>

    /** The variant's merged manifest (the one `catdadSecurityCheck<Variant>` verified): it names the entry activity. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    /** Every `AppGuardsTest.kt` under the module's `src/test`. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val guardTests: ConfigurableFileCollection

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun check() {
        val directories = classDirectories.get().map { it.asFile }
        val jars = classJars.get().map { it.asFile }
        // One class at a time: with its libraries an app ships tens of thousands.
        val shipped = GuardAuditor.readClasses(GuardAuditor.classesIn(directories, jars))
        val manifest = mergedManifest.get().asFile.inputStream().use(ManifestParser::parse)
        val tests = guardTests.files.filter { it.isFile }.sortedBy { it.path }.map { it.name to it.readText() }
        val sections = listOf(
            ReportSection("The class jars of the variant are all there", GuardAuditor.auditClassJars(jars)),
            ReportSection("Diagnostics calls (string constants only) in every class that ships with the variant", shipped.result),
            ReportSection("The classes read are the app's (its entry activity is among them)", GuardAuditor.auditLaunchers(manifest, shipped.names)),
            ReportSection("The app's guard test", GuardAuditor.auditGuardTests(tests)),
        )
        val variant = "${variantName.get()}, guards"
        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        report.writeText(SecurityReport.render(projectPath.get(), variant, CatdadSecurityCheckTask.KIND_APPLICATION, sections, Allowlist.NONE))
        val violations = sections.flatMap { it.result.violations }
        if (violations.isNotEmpty()) {
            throw GradleException(SecurityReport.failureMessage(projectPath.get(), variant, violations, report.absolutePath))
        }
        auditCompleted()
    }
}
