package studio.catdad.jr.core.diagnostics

/**
 * One entry of the diagnostics log ([Diagnostics.entries]). Entries hold codes, class names and code locations only
 * (00 §9.3): every text in them passed a strict character check when it was written and again when it was read, so a
 * name, a sentence, a path or a URL cannot be in one.
 */
sealed interface DiagnosticsEntry {
    /** When it happened (wall clock, milliseconds since the epoch). */
    val timeMillis: Long

    /**
     * An uncaught exception: the exception and its causes and suppressed exceptions, in the order
     * `Throwable.printStackTrace` prints them. Never a message.
     */
    data class Crash(
        override val timeMillis: Long,
        /** A random id of this record (16 hex digits), for de-duplication; it identifies nothing. */
        val id: String,
        val throwables: List<CrashedThrowable>,
        /** True when the chain went on beyond what was recorded (too many, too deep, a cycle, or the size cap). */
        val truncated: Boolean,
    ) : DiagnosticsEntry

    /** A process exit that `ApplicationExitInfo` reported: its four allowed fields (00 §9.3). */
    data class Exit(
        override val timeMillis: Long,
        /** `ApplicationExitInfo.REASON_*`. */
        val reason: Int,
        /** The exit status or signal number, as `ApplicationExitInfo.getStatus()` reports it. */
        val status: Int,
        /** `ActivityManager.RunningAppProcessInfo.IMPORTANCE_*` at the time of death. */
        val importance: Int,
    ) : DiagnosticsEntry

    /**
     * An event an app recorded with [Diagnostics.recordEvent]: the constant code of a [DiagnosticsEvent], such as
     * `launcher.widget-bind-failed`.
     * Repeats in a row are counted in one entry; [timeMillis] is the latest.
     */
    data class Event(override val timeMillis: Long, val code: String, val count: Int) : DiagnosticsEntry
}

/**
 * One exception of a [DiagnosticsEntry.Crash].
 *
 * - [className]: the exception's class, or `?` when it is not in a known code namespace (this app's, the platform's,
 *   AndroidX, Kotlin) or not a plain class name.
 * - [frames]: its own stack frames, top first. Frames of this app's code (and of R8-renamed code, which only the app's
 *   mapping file can read) are `class.method(File.kt:line)`; frames of the platform and libraries are their class name
 *   only; anything else is `?`.
 * - [framesNotRecorded]: frames left out by the per-exception cap or the record's size cap.
 * - [framesInCommon]: frames at the bottom shared with the exception that encloses it (`... n more`).
 */
data class CrashedThrowable(
    val className: String,
    val relation: Relation,
    /** Nesting level: 0 for the thrown exception and its causes, +1 for each level of suppressed exceptions. */
    val depth: Int,
    val frames: List<String>,
    val framesNotRecorded: Int,
    val framesInCommon: Int,
) {
    /** How it relates to the exception before it. */
    enum class Relation {
        /** The exception that reached the handler. */
        Thrown,

        /** The cause of the exception that encloses it. */
        Cause,

        /** Suppressed by the exception that encloses it (try-with-resources, `addSuppressed`). */
        Suppressed,
    }
}
