package studio.catdad.jr.core.diagnostics.capture

import android.app.ActivityManager
import android.content.Context

/**
 * One process exit, as 00 §9.3 allows it to be kept: **reason, status, importance and timestamp only**. Nothing else
 * of an `ApplicationExitInfo` is ever read: not `getDescription()` (free text: package names, file paths, the
 * system's own wording), not `getTraceInputStream()` (an ANR trace or a native tombstone, full of memory and names), not
 * `getProcessName()`, the PIDs, UIDs, memory figures or the process-state summary.
 */
internal data class ExitRecord(val reason: Int, val status: Int, val importance: Int, val timestamp: Long)

/** The most exits read per start (the platform keeps a bounded history per package; these are the newest). */
internal const val MAX_EXITS = 16

/**
 * The exits the system keeps for this app's package, newest first, mapped to [ExitRecord] at once. This function is the
 * only code of the module that touches `ApplicationExitInfo`, and it reads its four allowed getters only
 * (CompiledClassGuardTest checks the compiled classes for any other member). An error asking the system reads as "no
 * exits".
 */
internal fun systemExitReasons(context: Context): () -> List<ExitRecord> {
    val appContext = context.applicationContext
    return {
        val manager = appContext.getSystemService(ActivityManager::class.java)
        val infos = try {
            manager?.getHistoricalProcessExitReasons(appContext.packageName, 0, MAX_EXITS)
        } catch (e: RuntimeException) {
            null // a binder or security error: no exits this time
        }
        infos.orEmpty().take(MAX_EXITS).map { info ->
            ExitRecord(reason = info.reason, status = info.status, importance = info.importance, timestamp = info.timestamp)
        }
    }
}
