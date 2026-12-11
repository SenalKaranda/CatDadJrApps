package studio.catdad.jr.core.diagnostics

import android.util.Log

/**
 * The only logger of CatDad Jr code (00 §9.3: release builds do not log; never user text, PINs, file contents or app
 * lists). A no-op unless the app is debuggable ([Diagnostics.install] switches it on for a debuggable app only), and
 * R8 removes every call to it from release builds (`consumer-rules.pro`), so even its constant strings are gone.
 *
 * **Constants only:** pass a constant tag and a constant message, never a variable, a string template, an exception or
 * its message. This module's tests enforce that for its own code (`SourceGuardTest`, `CompiledClassGuardTest`: every
 * call takes two `ldc` string constants); apps copy that guard. There is deliberately no overload that takes a
 * `Throwable`.
 */
object DiagLog {

    /** Set once by [Diagnostics.install]: true only in a debuggable app. */
    @Volatile
    internal var enabled: Boolean = false

    @JvmStatic
    fun d(tag: String, message: String) {
        if (enabled) Log.d(tag, message)
    }

    @JvmStatic
    fun i(tag: String, message: String) {
        if (enabled) Log.i(tag, message)
    }

    @JvmStatic
    fun w(tag: String, message: String) {
        if (enabled) Log.w(tag, message)
    }

    @JvmStatic
    fun e(tag: String, message: String) {
        if (enabled) Log.e(tag, message)
    }
}
