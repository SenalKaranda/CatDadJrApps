package studio.catdad.jr.core.diagnostics

/**
 * An event an app records with [Diagnostics.recordEvent] (00-shared-platform §9.3: codes only, never a name, an id, a
 * package name, a path or anything a person typed). Events are **defined once, from a constant**, and kept:
 *
 * ```
 * object LauncherEvents {
 *     val OemFailure = DiagnosticsEvent.define("launcher.oem-failure")
 * }
 * ...
 * diagnostics.recordEvent(LauncherEvents.OemFailure)
 * ```
 *
 * There is no public constructor and no way to record a plain string, so a code cannot be built from run-time values
 * at the call that records it. [define]'s argument must itself be a string literal or a `const val`: never a template
 * (`"launcher.launch-failed.$pkg"`), a variable or an expression. `DiagnosticsCallGuard` of :core:testing checks that on
 * the compiled classes of every module that defines events (docs/build/README.md §3.6), with this module's own tests as
 * the first user.
 */
class DiagnosticsEvent private constructor(
    /** The code: `a-z 0-9 . _ -`, at most 64, starting with a letter or digit, e.g. `launcher.widget-bind-failed`. */
    val code: String,
) {
    override fun equals(other: Any?): Boolean = other is DiagnosticsEvent && other.code == code

    override fun hashCode(): Int = code.hashCode()

    override fun toString(): String = "DiagnosticsEvent($code)"

    companion object {
        /**
         * The event with the constant [code]. Call it once per event, with a string literal or a `const val`, and keep
         * the result (an `object`'s `val`). A code outside the format makes an event that [Diagnostics.recordEvent]
         * refuses (it returns false; nothing is recorded); the compiled-class guard reports it at test time.
         */
        @JvmStatic
        fun define(code: String): DiagnosticsEvent = DiagnosticsEvent(code)
    }
}
