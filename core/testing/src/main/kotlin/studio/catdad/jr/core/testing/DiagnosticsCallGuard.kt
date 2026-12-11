package studio.catdad.jr.core.testing

import studio.catdad.jr.classguard.ConstantCallCheck
import studio.catdad.jr.classguard.DiagnosticsCalls

/** A method whose arguments must be string constants at every call site (source: `build-logic/classguard`). */
typealias ConstantCall = studio.catdad.jr.classguard.ConstantCall

/** One call site of a [ConstantCall]: where it is, the constants it passes, and what is wrong with it (null: nothing). */
typealias CallSite = studio.catdad.jr.classguard.CallSite

/**
 * The compiled-class check behind 00-shared-platform §9.3 for every module that logs or records diagnostics events
 * (docs/build/README.md §3.6): `DiagLog.d/i/w/e(tag, message)` and `DiagnosticsEvent.define(code)` of :core:diagnostics
 * take **string constants only** (a literal or a `const val`), so nothing computed at run time (a message, a name, a
 * package name, a path, user text) can reach the log or an event code. Run it from a unit test of the module:
 *
 * ```
 * @Test fun diagnosticsCallsAreConstant() { DiagnosticsCallGuard.assertConstantArguments(MainActivity::class.java) }
 * ```
 *
 * It reads the module's compiled classes ([CompiledClasses.of]), so every spelling of a call is seen (an import alias,
 * a fully qualified name, an inlined function). A call fails when an argument is a variable, a parameter, a property,
 * a template or any expression; when another path can jump in between the constants and the call (`if (a) x else "c"`);
 * and when the method is taken as a reference (`DiagnosticsEvent::define`), whose arguments nobody can see. An event
 * code must also match [EVENT_CODE]. Calls in tests are not checked (only the classes next to the anchor).
 *
 * The check itself is `build-logic/classguard` (`ConstantCallCheck`, `DiagnosticsCalls`), which this module compiles and
 * `catdad.security` runs on every app variant's compiled classes (`catdadGuardCheck<Variant>`): an app cannot ship
 * without it, with or without a test that calls this.
 */
object DiagnosticsCallGuard {
    const val DIAG_LOG: String = DiagnosticsCalls.DIAG_LOG
    const val DIAGNOSTICS_EVENT: String = DiagnosticsCalls.DIAGNOSTICS_EVENT

    /** The event code format of :core:diagnostics (`LogFormat.EVENT_CODE`; its tests check that the two agree). */
    val EVENT_CODE: Regex = DiagnosticsCalls.EVENT_CODE

    /** DiagLog's four methods (tag, message) and DiagnosticsEvent.define (code), static or through the companion. */
    val CALLS: List<ConstantCall> = DiagnosticsCalls.CALLS

    /**
     * Checks the module that holds [anchor] (its classes under [packagePath], by default [anchor]'s package and below)
     * and fails with every call site that breaks the rule. Returns every call site found, for tests that count them.
     */
    fun assertConstantArguments(
        anchor: Class<*>,
        packagePath: String = anchor.name.substringBeforeLast('.', "").replace('.', '/'),
    ): List<CallSite> = assertConstantArguments(CompiledClasses.of(anchor, packagePath))

    /** [assertConstantArguments] for classes already read, against [calls]. */
    fun assertConstantArguments(classes: List<ClassFile>, calls: List<ConstantCall> = CALLS): List<CallSite> {
        val sites = check(classes, calls)
        val problems = sites.filter { it.problem != null }
        if (problems.isNotEmpty()) {
            throw AssertionError("${DiagnosticsCalls.RULE}:\n" + problems.joinToString("\n") { "  ${it.where}: ${it.problem}" })
        }
        return sites
    }

    /** Every call site of [calls] in [classes], each with its problem, if any. The definitions themselves are skipped. */
    fun check(classes: List<ClassFile>, calls: List<ConstantCall> = CALLS): List<CallSite> = ConstantCallCheck.check(classes, calls)
}
