package studio.catdad.jr.core.diagnostics

import android.app.ApplicationExitInfo
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.diagnostics.capture.ExitRecord
import studio.catdad.jr.core.diagnostics.capture.SyncFiles
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.zip.CRC32

/**
 * Answers "N crashes within T since the last clean start" for the apps' safe modes (00 §13 WP-C06): the Launcher's
 * safe-mode home (04 §6.11: 3 crashes within 120 s) and SketchPad's crash-loop breaker (01 §6.11, WP-S25: 2 crashes
 * within 60 s). [CrashLoopPolicy] has both.
 *
 * - **What counts as a crash:** every uncaught exception the handler of [Diagnostics.install] sees (recorded before the
 *   process dies), and every exit of an earlier run with reason `REASON_CRASH_NATIVE` or `REASON_ANR` that
 *   [Diagnostics.collect] finds after the last clean start (no Java handler sees those). Await `collect()` at startup
 *   before asking, so that they are in.
 * - **Clean start:** [markCleanStart] forgets every crash so far. Call it once the app has run cleanly, e.g. after
 *   [CrashLoopPolicy.cleanAfterMillis] of uptime or the first good frame.
 * - **Age:** measured on the elapsed clock while the device has not rebooted since the crash (same boot count), on the
 *   wall clock otherwise. An age below zero (the wall clock was set back) counts as zero: the crash stays recent. With
 *   no boot count from the device, an elapsed clock that went on counts as the same boot (a reboot then makes crashes
 *   look newer, never older).
 * - **Storage:** `noBackupFilesDir/crashloop/state` (never backed up; 04 §8), a binary file of at most 354 bytes with
 *   a CRC, written synchronously (the crash handler cannot suspend). A damaged file reads as "no crash" and is replaced
 *   by the next write. At most [MAX_TRACKED] crashes are kept, the newest.
 *
 * The suspend functions run their file IO on the injected dispatcher. Nothing here throws on a damaged file.
 */
class CrashLoopDetector internal constructor(
    private val file: File,
    private val clock: DiagnosticsClock,
    private val io: CoroutineDispatcher,
) {
    private val lock = Any()

    /** The crashes recorded since the last clean start, youngest first, with their ages now. */
    suspend fun status(): CrashLoopStatus = withContext(io) {
        val state = synchronized(lock) { readState() }
        val now = Reading(clock.wallMillis(), clock.elapsedMillis(), clock.bootCount())
        CrashLoopStatus(state.marks.map { RecentCrash(ageOf(it, now), it.wall, it.kind) }.sortedBy { it.ageMillis })
    }

    /** How many crashes since the last clean start are at most [withinMillis] old. */
    suspend fun crashCount(withinMillis: Long): Int = status().count(withinMillis)

    /** True when at least [CrashLoopPolicy.crashes] crashes since the last clean start are within its window. */
    suspend fun isLooping(policy: CrashLoopPolicy): Boolean = status().isLooping(policy)

    /**
     * The app has run cleanly: every crash recorded so far is forgotten, and exits found later by
     * [Diagnostics.collect] count only if they happened after now. Returns false if the state could not be written.
     */
    suspend fun markCleanStart(): Boolean = withContext(io) {
        synchronized(lock) { writeState(State(cleanStartWall = clock.wallMillis(), marks = emptyList())) }
    }

    /** The crash handler's call: one more crash, now. Blocking, small; never throws an [IOException]. */
    internal fun recordCrashBlocking(kind: CrashKind): Boolean = synchronized(lock) {
        val state = readState()
        val mark = Mark(clock.wallMillis(), clock.elapsedMillis(), clock.bootCount(), kind)
        writeState(state.copy(marks = (state.marks + mark).takeLast(MAX_TRACKED)))
    }

    /**
     * [Diagnostics.collect]'s call: native crashes and ANRs among [exits] (new exits of earlier runs) that happened after
     * the last clean start count as crashes at their exit time. One already recorded is not recorded again.
     */
    internal fun recordExitsBlocking(exits: List<ExitRecord>): Boolean = synchronized(lock) {
        val state = readState()
        val added = exits.mapNotNull { exit -> kindOf(exit.reason)?.let { Mark(exit.timestamp, NO_ELAPSED, DiagnosticsClock.UNKNOWN_BOOT, it) } }
            .filter { mark -> mark.wall > state.cleanStartWall && state.marks.none { it.wall == mark.wall && it.kind == mark.kind } }
            .distinctBy { it.wall to it.kind }
            .sortedBy { it.wall }
        if (added.isEmpty()) return@synchronized true
        writeState(state.copy(marks = (state.marks + added).takeLast(MAX_TRACKED)))
    }

    private fun readState(): State {
        val bytes = try {
            if (!file.isFile) return State.EMPTY
            FileInputStream(file).use { input -> input.readNBytes(MAX_FILE_SIZE + 1) }
        } catch (e: IOException) {
            return State.EMPTY
        } catch (e: SecurityException) {
            return State.EMPTY
        }
        return decode(bytes) ?: State.EMPTY
    }

    private fun writeState(state: State): Boolean = try {
        SyncFiles.write(file, encode(state))
        true
    } catch (e: IOException) {
        false
    } catch (e: SecurityException) {
        false
    }

    internal data class Mark(val wall: Long, val elapsed: Long, val boot: Int, val kind: CrashKind)

    internal data class State(val cleanStartWall: Long, val marks: List<Mark>) {
        companion object {
            val EMPTY = State(cleanStartWall = Long.MIN_VALUE, marks = emptyList())
        }
    }

    private class Reading(val wall: Long, val elapsed: Long, val boot: Int)

    internal companion object {
        /** The most crashes kept: more than any policy asks for. */
        const val MAX_TRACKED = 16

        /** The directory in `noBackupFilesDir` and the file in it. */
        const val DIRECTORY_NAME = "crashloop"
        const val FILE_NAME = "state"

        private const val NO_ELAPSED = -1L
        private val MAGIC = byteArrayOf('C'.code.toByte(), 'D'.code.toByte(), 'C'.code.toByte(), 'L'.code.toByte())
        private const val VERSION = 1
        private const val HEADER_SIZE = 4 + 1 + 1 + 8
        private const val MARK_SIZE = 8 + 8 + 4 + 1
        private const val CRC_SIZE = 4
        const val MAX_FILE_SIZE = HEADER_SIZE + MAX_TRACKED * MARK_SIZE + CRC_SIZE

        private fun kindOf(reason: Int): CrashKind? = when (reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> CrashKind.Native
            ApplicationExitInfo.REASON_ANR -> CrashKind.NotResponding
            else -> null
        }

        private fun ageOf(mark: Mark, now: Reading): Long {
            val sameBoot = mark.elapsed >= 0 && mark.boot == now.boot && now.elapsed >= mark.elapsed
            val age = if (sameBoot) now.elapsed - mark.elapsed else now.wall - mark.wall
            return if (age < 0) 0 else age
        }

        fun encode(state: State): ByteArray {
            val bytes = ByteArrayOutputStream(HEADER_SIZE + state.marks.size * MARK_SIZE + CRC_SIZE)
            DataOutputStream(bytes).use { out ->
                out.write(MAGIC)
                out.writeByte(VERSION)
                out.writeByte(state.marks.size)
                out.writeLong(state.cleanStartWall)
                for (mark in state.marks) {
                    out.writeLong(mark.wall)
                    out.writeLong(mark.elapsed)
                    out.writeInt(mark.boot)
                    out.writeByte(mark.kind.code)
                }
                out.flush()
                val crc = CRC32().apply { update(bytes.toByteArray()) }
                out.writeInt(crc.value.toInt())
            }
            return bytes.toByteArray()
        }

        /** The state in [bytes], or null if they are not a whole, undamaged state of this version. */
        fun decode(bytes: ByteArray): State? {
            if (bytes.size < HEADER_SIZE + CRC_SIZE || bytes.size > MAX_FILE_SIZE) return null
            val body = bytes.size - CRC_SIZE
            val crc = CRC32().apply { update(bytes, 0, body) }
            val stored = DataInputStream(bytes.inputStream(body, CRC_SIZE)).readInt()
            if (crc.value.toInt() != stored) return null
            val input = DataInputStream(bytes.inputStream(0, body))
            val magic = ByteArray(MAGIC.size).also(input::readFully)
            if (!magic.contentEquals(MAGIC) || input.readUnsignedByte() != VERSION) return null
            val count = input.readUnsignedByte()
            if (count > MAX_TRACKED || body != HEADER_SIZE + count * MARK_SIZE) return null
            val cleanStartWall = input.readLong()
            val marks = List(count) {
                val wall = input.readLong()
                val elapsed = input.readLong()
                val boot = input.readInt()
                val kind = CrashKind.fromCode(input.readUnsignedByte()) ?: return null
                Mark(wall, elapsed, boot, kind)
            }
            return State(cleanStartWall, marks)
        }
    }
}

/** How a crash ended a run. */
enum class CrashKind(internal val code: Int) {
    /** An uncaught Java or Kotlin exception (the handler saw it). */
    Uncaught(1),

    /** A native crash (`ApplicationExitInfo.REASON_CRASH_NATIVE` of an earlier run). */
    Native(2),

    /** The app stopped responding and was killed (`ApplicationExitInfo.REASON_ANR` of an earlier run). */
    NotResponding(3),
    ;

    internal companion object {
        fun fromCode(code: Int): CrashKind? = entries.firstOrNull { it.code == code }
    }
}

/**
 * When a run of crashes counts as a crash loop: at least [crashes] crashes since the last clean start, each at most
 * [withinMillis] old. [cleanAfterMillis] is how long the app should run cleanly before it calls
 * [CrashLoopDetector.markCleanStart] (the app schedules that call; nothing here starts a timer).
 */
data class CrashLoopPolicy(val crashes: Int, val withinMillis: Long, val cleanAfterMillis: Long) {
    init {
        require(crashes >= 1) { "crashes must be at least 1" }
        require(withinMillis > 0) { "withinMillis must be positive" }
        require(cleanAfterMillis >= 0) { "cleanAfterMillis must not be negative" }
    }

    companion object {
        /** The Launcher's safe-mode home (04 §6.11): 3 crashes within 120 s; 30 s of healthy uptime is a clean start. */
        val Launcher: CrashLoopPolicy = CrashLoopPolicy(crashes = 3, withinMillis = 120_000, cleanAfterMillis = 30_000)

        /**
         * SketchPad's crash-loop breaker (01 §6.11, WP-S25): 2 crashes within 60 s of opening the same picture. The
         * per-picture part (which picture was open) is WP-S25's: it records the picture before opening it and compares
         * with [RecentCrash.wallTimeMillis]; a picture open for 60 s without a crash is a clean start.
         */
        val SketchPad: CrashLoopPolicy = CrashLoopPolicy(crashes = 2, withinMillis = 60_000, cleanAfterMillis = 60_000)
    }
}

/** The crashes since the last clean start, youngest first ([CrashLoopDetector.status]). */
data class CrashLoopStatus(val crashes: List<RecentCrash>) {
    /** How many are at most [withinMillis] old. */
    fun count(withinMillis: Long): Int = crashes.count { it.ageMillis <= withinMillis }

    /** True when [policy] sees a crash loop. */
    fun isLooping(policy: CrashLoopPolicy): Boolean = count(policy.withinMillis) >= policy.crashes
}

/** One crash: its age now (never negative), when it happened on the wall clock, and how the run ended. */
data class RecentCrash(val ageMillis: Long, val wallTimeMillis: Long, val kind: CrashKind)
