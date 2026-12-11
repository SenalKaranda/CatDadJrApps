package studio.catdad.jr.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Provider
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.build.event.BuildEventsListenerRegistry
import org.gradle.tooling.events.FinishEvent
import org.gradle.tooling.events.OperationCompletionListener
import org.gradle.tooling.events.task.TaskFailureResult
import org.gradle.tooling.events.task.TaskFinishEvent
import org.gradle.tooling.events.task.TaskSkippedResult
import org.gradle.tooling.events.task.TaskSuccessResult
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Defence in depth for the CatDad Jr security tasks (WP-C01 re-review N1). Every guarded task tells the
 * ledger when its audit ran to the end ([UnskippableSecurityTask.auditCompleted]); the ledger listens to
 * task completion and fails the build when a guarded task
 *  - was skipped,
 *  - did work (or had no actions while its inputs changed) without completing its audit: an action that
 *    stopped it (`StopExecutionException`) or replaced it, added through Gradle's internal API after the
 *    graph check,
 *  - or reported UP-TO-DATE without its report.
 * The files of that task (its report, and the package it should have audited) are deleted, so the next
 * build cannot reuse them. Works with the configuration cache (build service + build event listener).
 */
abstract class SecurityLedger : BuildService<SecurityLedger.Params>, OperationCompletionListener {

    interface Params : BuildServiceParameters {
        /** Task path -> its report file, then further files to delete when the audit did not complete. */
        val guarded: MapProperty<String, List<String>>
    }

    private val completed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun completed(taskPath: String) {
        completed += taskPath
    }

    override fun onFinish(event: FinishEvent) {
        if (event !is TaskFinishEvent) return
        val path = event.descriptor.taskPath
        val files = parameters.guarded.get()[path] ?: return
        val problem = when (val result = event.result) {
            is TaskFailureResult -> null
            is TaskSkippedResult -> "it was skipped (${result.skipMessage})"
            is TaskSuccessResult -> when {
                path in completed -> null
                result.isUpToDate && files.firstOrNull()?.let { File(it).isFile } == true -> null
                result.isUpToDate -> "it reported UP-TO-DATE without a report"
                else -> "it finished without completing its audit: an action stopped or replaced it"
            }
            else -> "it finished with an unknown result"
        } ?: return
        files.forEach { File(it).deleteRecursively() }
        throw GradleException(
            "CatDad Jr security check FAILED: $path did not audit the build ($problem). Its report and the package " +
                "it guards were deleted: ${files.joinToString()}.\n" +
                "Something in the build changed how the check runs (00-shared-platform §9.6). Remove it, then run " +
                "./gradlew clean and build again.\n" +
                "Never weaken a security check to make a build pass (docs/agents/SUBAGENT-BRIEFING.md §1.10).",
        )
    }

    companion object {
        const val NAME = "catdadSecurityLedger"

        /** Registers the service and its task-completion listener once per build (from `catdad.root`). */
        fun register(project: Project, registry: BuildEventsListenerRegistry) {
            val service = project.gradle.sharedServices.registerIfAbsent(NAME, SecurityLedger::class.java) {}
            registry.onTaskCompletion(service)
        }

        /** Declares [taskPath] as guarded; [files] = its report, then what to delete if it did not complete. */
        fun guard(project: Project, taskPath: String, files: Provider<List<String>>) {
            val registration = project.gradle.sharedServices.registrations.findByName(NAME)
                ?: throw GradleException("${RootGuardPlugin.ID} did not register $NAME; apply it to the root project.")
            (registration.parameters as Params).guarded.put(taskPath, files)
        }
    }
}
