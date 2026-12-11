package studio.catdad.jr.buildlogic

import org.gradle.api.DefaultTask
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

/**
 * `catdadSecurityReport`: runs every variant's security check, prints the per-variant reports and
 * writes them into one file. It only runs after all checks passed, so the printed report describes
 * a build that satisfies 00-shared-platform §9.6.
 */
@DisableCachingByDefault(because = "Prints a report")
abstract class CatdadSecurityReportTask : DefaultTask() {

    @get:Input
    abstract val projectPath: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val variantReports: ConfigurableFileCollection

    @get:OutputFile
    abstract val combinedReport: RegularFileProperty

    @TaskAction
    fun report() {
        val reports = variantReports.files.filter { it.isFile }.sortedBy { it.name }
        val text = if (reports.isEmpty()) {
            "CatDad Jr security report for ${projectPath.get()}: no checks are registered for this module.\n"
        } else {
            reports.joinToString(separator = "\n" + "=".repeat(100) + "\n") { it.readText() }
        }
        val target = combinedReport.get().asFile
        target.parentFile.mkdirs()
        target.writeText(text)
        logger.lifecycle(text.trimEnd())
        logger.lifecycle("Security report written to ${target.absolutePath}")
    }
}

/** Writes the CatDad base R8 rules (Log stripping, 00-shared-platform §9.3) into the build directory. */
@DisableCachingByDefault(because = "Writes one small constant file")
abstract class WriteR8BaseRulesTask : DefaultTask() {

    @get:Input
    abstract val rules: Property<String>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun write() {
        val target = outputFile.get().asFile
        target.parentFile.mkdirs()
        target.writeText(rules.get())
    }
}
