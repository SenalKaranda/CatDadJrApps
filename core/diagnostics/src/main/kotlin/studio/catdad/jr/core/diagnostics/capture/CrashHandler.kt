package studio.catdad.jr.core.diagnostics.capture

import studio.catdad.jr.core.diagnostics.CrashKind
import studio.catdad.jr.core.diagnostics.CrashLoopDetector
import studio.catdad.jr.core.diagnostics.DiagnosticsClock
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference

/**
 * The default uncaught-exception handler that `Diagnostics.install` puts in front of the previous one (WP-C06 scope 1).
 *
 * For each uncaught exception it counts a crash for the [CrashLoopDetector], encodes the exception with [CrashRecorder]
 * (class names and frames only) and writes it to a pending record file in `filesDir/diagnostics/pending/`, which
 * `Diagnostics.collect()` moves into the log at the next start. All of it synchronously, on the crashing thread, with
 * no coroutine and no binder call. Then, **whatever happened while recording** (an exception, a full disk, an
 * `OutOfMemoryError`), it passes the exception on to [previous]: on Android the platform's handler, which reports the
 * crash and ends the process. Without a previous handler, [fallback] ends the process the same way.
 *
 * **Once per crash:** every handler of the process records under [PendingCrashes.LOCK] and skips an exception another
 * one of ours has already recorded. That matters when a library wrapped our handler and `Diagnostics.install` ran again:
 * the new handler cannot unwrap the library's, so it goes in front of it, and the old one, still inside the library's
 * chain, sees the same exception again (it would otherwise record it twice and count two crashes for one).
 *
 * The platform's own crash reporting is not ours to change: before any default handler runs, Android's logging
 * pre-handler writes the whole exception (message included) to logcat, and the platform's handler sends it to the
 * system (DropBox, the crash dialog). Neither leaves the device through this app. docs/build/README.md §3.6.
 */
internal class CrashHandler(
    val previous: Thread.UncaughtExceptionHandler?,
    private val recorder: CrashRecorder,
    private val pending: PendingCrashes,
    private val crashLoop: CrashLoopDetector,
    private val clock: DiagnosticsClock,
    private val fallback: Thread.UncaughtExceptionHandler,
    private val idBase: Long,
) : Thread.UncaughtExceptionHandler {

    private var sequence = 0L

    override fun uncaughtException(thread: Thread, error: Throwable) {
        try {
            synchronized(PendingCrashes.LOCK) { if (firstSight(error)) record(error) }
        } catch (ignored: Throwable) {
            // Recording is best effort; passing the exception on is not.
        } finally {
            (previous ?: fallback).uncaughtException(thread, error)
        }
    }

    private fun record(error: Throwable) {
        try {
            crashLoop.recordCrashBlocking(CrashKind.Uncaught)
        } catch (ignored: Throwable) {
            // The crash record below is still worth a try.
        }
        val id = idBase + sequence++
        val length = recorder.encode(error, clock.wallMillis(), id)
        pending.write(id, recorder.bytes(), length)
    }

    private companion object {
        /** The exceptions any handler of this process recorded lately, weakly held; under [PendingCrashes.LOCK]. */
        val recent = arrayOfNulls<WeakReference<Throwable>>(8)
        var next = 0

        /**
         * True the first time any of our handlers sees [error] (the same object; the last 8 are remembered). A process
         * goes on after an uncaught exception only if a handler in the chain swallowed it, so the same object again
         * is the same crash passed along the chain once more.
         */
        fun firstSight(error: Throwable): Boolean {
            for (seen in recent) if (seen?.get() === error) return false
            try {
                recent[next] = WeakReference(error)
                next = (next + 1) % recent.size
            } catch (e: OutOfMemoryError) {
                // Not remembered: another handler of ours in the chain may record it again, better than not at all.
            }
            return true
        }
    }
}

/**
 * Crash records waiting for `Diagnostics.collect()`: `pending/crash-<id>.json`, each one record line. At most
 * [MAX_PENDING] wait at a time (a crash at every start before `collect()` runs must not fill the disk); more are dropped.
 */
internal class PendingCrashes(val directory: File) {

    /**
     * Writes a record of [length] bytes; false when [MAX_PENDING] are already waiting. A temp file that a write cut off
     * by a killed process left is deleted first (only the handlers write here, under [LOCK]), so the folder never
     * holds more than [MAX_PENDING] records and one temp file. Throws an [IOException].
     */
    @Throws(IOException::class)
    fun write(id: Long, bytes: ByteArray, length: Int): Boolean {
        var waiting = 0
        directory.list()?.forEach { name ->
            if (isRecordName(name)) waiting++ else File(directory, name).delete()
        }
        if (waiting >= MAX_PENDING) return false
        SyncFiles.write(File(directory, fileName(id)), bytes, length)
        return true
    }

    /** The records waiting, oldest name first. */
    fun records(): List<File> = directory.listFiles().orEmpty().filter { isRecordName(it.name) }.sortedBy { it.name }

    /** Everything else in the folder: temp files of a write that was cut off, and anything that does not belong. */
    fun leftovers(): List<File> = directory.listFiles().orEmpty().filter { !isRecordName(it.name) }

    /** Deletes every file in the folder; true if none is left. */
    fun deleteAll(): Boolean {
        directory.listFiles().orEmpty().forEach { it.delete() }
        return directory.list().isNullOrEmpty()
    }

    companion object {
        /**
         * The lock of the pending folder, for the whole process: every crash handler records under it, and
         * `Diagnostics` takes it to delete in or clear the folder, so it never deletes the temp file of a record a crash
         * on another thread is writing right now. Held only for small synchronous file work, never across a suspension;
         * nothing else is locked inside it but the crash-loop state (the handler counts the crash there).
         */
        val LOCK: Any = Any()

        const val DIRECTORY_NAME: String = "pending"
        const val MAX_PENDING: Int = 4
        private const val PREFIX = "crash-"
        private const val SUFFIX = ".json"

        fun fileName(id: Long): String = PREFIX + java.lang.Long.toHexString(id).padStart(16, '0') + SUFFIX

        fun isRecordName(name: String): Boolean =
            name.length == PREFIX.length + 16 + SUFFIX.length && name.startsWith(PREFIX) && name.endsWith(SUFFIX) &&
                name.substring(PREFIX.length, PREFIX.length + 16).all { it in '0'..'9' || it in 'a'..'f' }
    }
}
