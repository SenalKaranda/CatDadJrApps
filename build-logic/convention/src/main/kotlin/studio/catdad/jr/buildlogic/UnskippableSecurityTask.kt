package studio.catdad.jr.buildlogic

import groovy.lang.Closure
import org.gradle.api.Action
import org.gradle.api.DefaultTask
import org.gradle.api.InvalidUserDataException
import org.gradle.api.Task
import org.gradle.api.provider.Property
import org.gradle.api.services.ServiceReference
import org.gradle.api.specs.Spec
import org.gradle.work.DisableCachingByDefault
import studio.catdad.jr.buildlogic.security.SecurityReport

/**
 * Base of the CatDad Jr security tasks: they cannot be switched off. A check that does not run would let
 * an unaudited build through (or leave a copy it verified earlier in place), so `enabled = false`,
 * `onlyIf`, and any change to the task's actions (`doFirst`, `doLast`, `actions`; WP-C01 re-review N1) are
 * refused here. Excluding the task with `-x` while something needs it, and actions added through Gradle's
 * internal API, are refused by [SecurityConventionPlugin]; a check that finished without completing its
 * audit fails the build through [SecurityLedger].
 */
@DisableCachingByDefault(because = "Security verification")
abstract class UnskippableSecurityTask : DefaultTask() {

    /** Records that the audit really ran to the end (see [SecurityLedger]). */
    @get:ServiceReference(SecurityLedger.NAME)
    abstract val ledger: Property<SecurityLedger>

    /** Call as the last statement of the task action, after the audit passed. */
    protected fun auditCompleted() {
        ledger.get().completed(path)
    }

    override fun setEnabled(enabled: Boolean) {
        if (!enabled) refuseToBeSkipped("enabled = false")
        super.setEnabled(enabled)
    }

    override fun onlyIf(spec: Spec<in Task>): Unit = refuseToBeSkipped("onlyIf")

    override fun onlyIf(onlyIfReason: String, spec: Spec<in Task>): Unit = refuseToBeSkipped("onlyIf")

    override fun onlyIf(onlyIfClosure: Closure<*>): Unit = refuseToBeSkipped("onlyIf")

    override fun setOnlyIf(spec: Spec<in Task>): Unit = refuseToBeSkipped("setOnlyIf")

    override fun setOnlyIf(onlyIfReason: String, spec: Spec<in Task>): Unit = refuseToBeSkipped("setOnlyIf")

    override fun setOnlyIf(onlyIfClosure: Closure<*>): Unit = refuseToBeSkipped("setOnlyIf")

    // An extra action can stop the audit (StopExecutionException) or replace it: none are allowed.

    override fun doFirst(action: Action<in Task>): Task = refuseToBeSkipped("doFirst")

    override fun doFirst(actionName: String, action: Action<in Task>): Task = refuseToBeSkipped("doFirst")

    override fun doFirst(action: Closure<*>): Task = refuseToBeSkipped("doFirst")

    override fun doLast(action: Action<in Task>): Task = refuseToBeSkipped("doLast")

    override fun doLast(actionName: String, action: Action<in Task>): Task = refuseToBeSkipped("doLast")

    override fun doLast(action: Closure<*>): Task = refuseToBeSkipped("doLast")

    override fun setActions(replacements: MutableList<Action<in Task>>): Unit = refuseToBeSkipped("actions = ...")

    /** A read-only view: `actions.clear()`, `actions.add(...)` and friends are refused. */
    override fun getActions(): MutableList<Action<in Task>> {
        val actions = super.getActions()
        return object : java.util.AbstractList<Action<in Task>>() {
            override val size: Int get() = actions.size
            override fun get(index: Int): Action<in Task> = actions[index]
            override fun add(index: Int, element: Action<in Task>): Unit = refuseToBeSkipped("actions.add")
            override fun set(index: Int, element: Action<in Task>): Action<in Task> = refuseToBeSkipped("actions.set")
            override fun removeAt(index: Int): Action<in Task> = refuseToBeSkipped("actions.remove")
            override fun clear(): Unit = refuseToBeSkipped("actions.clear")
            override fun removeRange(fromIndex: Int, toIndex: Int): Unit = refuseToBeSkipped("actions.remove")
        }
    }

    private fun refuseToBeSkipped(how: String): Nothing = throw InvalidUserDataException(
        "CatDad Jr security check: $path cannot be disabled or made conditional ($how), and its actions cannot be " +
            "changed. A check that does not run would let an unaudited build through (00-shared-platform §9.6).\n" +
            "Fix the finding, or declare an exception that a spec allows in catdadSecurity { } (${SecurityReport.DOCS}).\n" +
            "Never weaken a security check to make a build pass (docs/agents/SUBAGENT-BRIEFING.md §1.10).",
    )
}
