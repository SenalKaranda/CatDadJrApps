package studio.catdad.jr.core.diagnostics

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import studio.catdad.jr.core.storage.QuarantineItem
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The platform's names for exit reasons and process importance, as constants (`ApplicationExitInfo.REASON_*`,
 * `RunningAppProcessInfo.IMPORTANCE_*`, checked against android.jar 37.1). An unknown value is shown as its number.
 */
internal object ExitNames {

    fun reason(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_UNKNOWN -> "UNKNOWN"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
        else -> "REASON_$reason"
    }

    fun importance(importance: Int): String = when (importance) {
        RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "FOREGROUND"
        RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "FOREGROUND_SERVICE"
        RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "VISIBLE"
        RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "PERCEPTIBLE"
        RunningAppProcessInfo.IMPORTANCE_SERVICE -> "SERVICE"
        RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING -> "TOP_SLEEPING"
        RunningAppProcessInfo.IMPORTANCE_CANT_SAVE_STATE -> "CANT_SAVE_STATE"
        RunningAppProcessInfo.IMPORTANCE_CACHED -> "CACHED"
        IMPORTANCE_EMPTY -> "EMPTY"
        RunningAppProcessInfo.IMPORTANCE_GONE -> "GONE"
        else -> "IMPORTANCE_$importance"
    }

    /** `RunningAppProcessInfo.IMPORTANCE_EMPTY` (deprecated in the SDK, still reported). */
    private const val IMPORTANCE_EMPTY = 500
}

/**
 * The text of "Copy diagnostics" ([Diagnostics.plainText]): English, UTC times, one block per entry in the order
 * `printStackTrace` would print a chain (without its messages). It is made only of the entries' checked fields, the
 * quarantine items' codes, times and sizes (never their ids or file names), the app version and the API level.
 */
internal object PlainText {

    private val TIME: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC)

    fun time(millis: Long): String = TIME.format(Instant.ofEpochMilli(millis))

    fun format(entries: List<DiagnosticsEntry>, quarantined: List<QuarantineItem>, appVersion: String?, apiLevel: Int): String =
        buildString {
            append("CatDad Jr diagnostics\n")
            append("App version: ").append(appVersion ?: "?").append('\n')
            append("Android API level: ").append(apiLevel).append('\n')
            append("Times are UTC. Exception messages are never recorded.\n")
            append('\n')
            append("Log: ").append(entries.size).append(if (entries.size == 1) " entry" else " entries")
            append(", newest first\n")
            for (entry in entries) entry(entry)
            append('\n')
            append("Quarantine: ").append(quarantined.size).append(if (quarantined.size == 1) " item" else " items").append('\n')
            for (item in quarantined) {
                append("- ").append(time(item.quarantinedAtMillis)).append(' ').append(item.reasonCode)
                append(" (from ").append(item.origin).append("), ")
                val files = item.entries.sumOf { it.files }
                append(files).append(if (files == 1) " file, " else " files, ")
                append(item.totalBytes).append(" bytes\n")
            }
        }

    private fun StringBuilder.entry(entry: DiagnosticsEntry) {
        append("- ").append(time(entry.timeMillis)).append(' ')
        when (entry) {
            is DiagnosticsEntry.Crash -> {
                append("crash\n")
                chain(entry, indent = "  ")
            }
            is DiagnosticsEntry.Exit -> {
                append("exit ").append(ExitNames.reason(entry.reason))
                append(", status ").append(entry.status)
                append(", importance ").append(ExitNames.importance(entry.importance)).append('\n')
            }
            is DiagnosticsEntry.Event -> {
                append("event ").append(entry.code)
                if (entry.count > 1) append(" x").append(entry.count)
                append('\n')
            }
        }
    }

    /** A crash's exceptions and frames, as the viewer shows them when the crash is opened. */
    fun chain(crash: DiagnosticsEntry.Crash): String = buildString { chain(crash, indent = "") }

    private fun StringBuilder.chain(crash: DiagnosticsEntry.Crash, indent: String) {
        for (throwable in crash.throwables) throwable(throwable, indent + "    ".repeat(throwable.depth))
        if (crash.truncated) append(indent).append("(the rest of the chain was not recorded)\n")
    }

    private fun StringBuilder.throwable(throwable: CrashedThrowable, indent: String) {
        append(indent)
        when (throwable.relation) {
            CrashedThrowable.Relation.Thrown -> Unit
            CrashedThrowable.Relation.Cause -> append("Caused by: ")
            CrashedThrowable.Relation.Suppressed -> append("Suppressed: ")
        }
        append(throwable.className).append('\n')
        for (frame in throwable.frames) append(indent).append("    at ").append(frame).append('\n')
        if (throwable.framesNotRecorded > 0) {
            append(indent).append("    ... ").append(throwable.framesNotRecorded).append(" frames not recorded\n")
        }
        if (throwable.framesInCommon > 0) append(indent).append("    ... ").append(throwable.framesInCommon).append(" more\n")
    }
}
