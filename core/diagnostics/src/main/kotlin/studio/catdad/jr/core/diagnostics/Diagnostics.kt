package studio.catdad.jr.core.diagnostics

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.diagnostics.capture.CrashFormat
import studio.catdad.jr.core.diagnostics.capture.CrashHandler
import studio.catdad.jr.core.diagnostics.capture.CrashRecorder
import studio.catdad.jr.core.diagnostics.capture.ExitRecord
import studio.catdad.jr.core.diagnostics.capture.MAX_EXITS
import studio.catdad.jr.core.diagnostics.capture.PendingCrashes
import studio.catdad.jr.core.diagnostics.capture.systemExitReasons
import studio.catdad.jr.core.diagnostics.log.DiagnosticsLog
import studio.catdad.jr.core.diagnostics.log.DiagnosticsState
import studio.catdad.jr.core.diagnostics.log.LogFormat
import studio.catdad.jr.core.diagnostics.log.LogLine
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.QuarantineStore
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import kotlin.random.Random
import kotlin.system.exitProcess

/**
 * The app's local diagnostics (00-shared-platform §9.3, §6.7 item 9; WP-C06): the crash and exit log, the parent's
 * viewer ([studio.catdad.jr.core.diagnostics.ui.DiagnosticsScreen]) and the crash-loop detector ([crashLoop]).
 *
 * **What is recorded, and nothing else (00 §9.3, binding):**
 * - uncaught exceptions: the class names and stack frames of the exception and its causes and suppressed exceptions
 *   (`capture/CrashRecorder.kt` has the rules). Never the message, `toString()`, the localized message, a field of the
 *   exception or the thread's name: those often hold the child's text, file paths, queries or package names;
 * - process exits (`ApplicationExitInfo`): reason, status, importance and timestamp. Never `getDescription()`,
 *   `getTraceInputStream()` or the process name;
 * - events an app records with [recordEvent]: [DiagnosticsEvent]s, each defined once from a constant code.
 *
 * **Where:** `filesDir/diagnostics/` (outside every backup include of the app template; at most 256 KB with rotation)
 * and `noBackupFilesDir/crashloop/`. Nothing is sent anywhere: the log leaves the device only when the parent copies
 * it ([plainText], the viewer's "Copy diagnostics").
 *
 * **One per process**, created by [install] in `Application.onCreate`, before anything else can crash. Every suspend
 * function runs its IO on the dispatcher given to [install]; they never throw on damaged files.
 */
class Diagnostics internal constructor(
    private val directory: File,
    /** The crash-loop detector of the apps' safe modes (Launcher, SketchPad). */
    val crashLoop: CrashLoopDetector,
    /** The app's quarantine (docs/build/README.md §3.3): the viewer lists, restores and deletes its items. */
    val quarantine: QuarantineStore,
    private val files: AtomicFiles,
    private val io: CoroutineDispatcher,
    private val clock: DiagnosticsClock,
    private val exitReasons: () -> List<ExitRecord>,
    private val appVersion: () -> String?,
    /** Reads one crash record line; replaced only by tests (a parser that fails in a way nobody expected). */
    private val decodeRecord: (String) -> LogLine? = LogFormat::decode,
) {
    private val mutex = Mutex()
    private val log = DiagnosticsLog(directory, files)
    internal val pending = PendingCrashes(File(directory, PendingCrashes.DIRECTORY_NAME))
    private val stateFile = File(directory, STATE_FILE_NAME)

    /**
     * Makes this the process's default uncaught-exception handler, in front of the current one (re-installing replaces
     * an earlier [Diagnostics]' handler instead of stacking on it; one a library wrapped stays in the library's chain,
     * and each crash is still recorded once, see [CrashHandler]).
     */
    internal fun installHandler(fallback: Thread.UncaughtExceptionHandler, idBase: Long = Random.nextLong()): CrashHandler =
        synchronized(INSTALL_LOCK) {
            val current = Thread.getDefaultUncaughtExceptionHandler()
            val previous = if (current is CrashHandler) current.previous else current
            CrashHandler(previous, CrashRecorder(), pending, crashLoop, clock, fallback, idBase)
                .also(Thread::setDefaultUncaughtExceptionHandler)
        }

    /**
     * Brings the log up to date; call it once at startup from a background scope (and await it before asking
     * [crashLoop] whether the app is looping). It moves the crash records the handler left in earlier runs into the log,
     * and records the process exits the system reports that were not seen before (reason, status, importance, timestamp
     * only); native crashes and ANRs among them also count for [crashLoop]. Damaged records are dropped. Returns false
     * if the log could not be written (nothing is lost then: the next call tries again).
     */
    suspend fun collect(): Boolean = mutex.withLock { withContext(io) { collectLocked() } }

    /**
     * Every entry of the log, newest first (by time; entries of the same time, the one recorded last first). Empty if
     * the log cannot be read.
     */
    suspend fun entries(): List<DiagnosticsEntry> = mutex.withLock {
        withContext(io) {
            log.lines().orEmpty().mapNotNull { (LogFormat.validate(it) as? LogFormat.Checked.Valid)?.entry }
                .asReversed()
                .sortedByDescending { it.timeMillis }
        }
    }

    /**
     * Records [event], one of the app's constant [DiagnosticsEvent]s (defined once with [DiagnosticsEvent.define] from a
     * string literal; there is no way to record a plain string, README §3.6). The same event again right after counts
     * up in one entry. Returns false for a code outside the format (nothing is recorded) or when the log could not be
     * written.
     */
    suspend fun recordEvent(event: DiagnosticsEvent): Boolean {
        val code = event.code
        if (!LogFormat.EVENT_CODE.matches(code)) return false
        return mutex.withLock {
            withContext(io) {
                val now = clock.wallMillis()
                val last = log.last()
                val count = last?.count
                if (last != null && last.kind == LogFormat.KIND_EVENT && last.code == code && count != null && count < Int.MAX_VALUE) {
                    log.replaceLast(LogFormat.eventLine(now, code, count + 1))
                } else {
                    log.append(listOf(LogFormat.eventLine(now, code, 1)))
                }
            }
        }
    }

    /**
     * "Clear diagnostics": deletes the log and the crash records still waiting. The quarantine, the crash-loop state and
     * the list of exits already seen stay (so cleared exits do not come back). True if everything is gone.
     */
    suspend fun clear(): Boolean = mutex.withLock {
        withContext(io) {
            val logCleared = log.clear()
            val pendingCleared = synchronized(PendingCrashes.LOCK) { pending.deleteAll() }
            logCleared && pendingCleared
        }
    }

    /**
     * "Copy diagnostics": the log and the quarantine list as plain text (English, UTC times), with the app version and
     * the Android API level. It holds what the entries hold and nothing else: no device name, no id, no file name.
     */
    suspend fun plainText(): String {
        val entries = entries()
        val quarantined = quarantine.list()
        val version = withContext(io) { appVersion() }
        return PlainText.format(entries, quarantined, version, Build.VERSION.SDK_INT)
    }

    private suspend fun collectLocked(): Boolean {
        // The log first: its first read of the process also sweeps the folder's stale temp files, state.json's too.
        val existing = log.lines() ?: return false
        // A record appears whole (renamed into place), so reading the folder needs no lock; deleting in it does, below.
        val records = readPending()
        val seen = readSeenExits()
        val exits = if (seen == null) emptyList() else readExits()
        val loggedIds = existing.mapNotNullTo(HashSet()) { it.id }
        val loggedExits = existing.filter { it.kind == LogFormat.KIND_EXIT }.mapTo(HashSet(), ::exitKey)
        val freshExits = exits.filter { seen != null && it.timestamp !in seen }
        val crashLines = records.map { it.second }.filter { it.id !in loggedIds }.distinctBy { it.id }
        val exitLines = freshExits.map { LogFormat.exitLine(it.timestamp, it.reason, it.status, it.importance) }
            .filter { exitKey(it) !in loggedExits }
        val lines = (crashLines + exitLines).sortedBy { it.time }
        if (lines.isNotEmpty() && !log.append(lines)) return false
        // Under the crash handler's lock: a crash on another thread may be writing a record now, and its temp file is no
        // leftover. While the lock is held no write is under way, so what is left is a temp file of a write that was cut
        // off (a killed process), or anything else that does not belong there.
        synchronized(PendingCrashes.LOCK) {
            records.forEach { it.first.delete() }
            pending.leftovers().forEach { it.delete() }
        }
        if (seen != null && exits.isNotEmpty()) {
            val reported = exits.map { it.timestamp }.distinct()
            if (reported.toSet() != seen) writeSeenExits(reported)
        }
        crashLoop.recordExitsBlocking(freshExits)
        return true
    }

    /**
     * The waiting crash records that pass the checks; damaged ones are deleted, unreadable ones (IO) stay for later.
     * Whatever a record holds, reading it never throws: a parser failure of any kind ([recordLine]) drops the record.
     */
    private fun readPending(): List<Pair<File, LogLine>> = pending.records().mapNotNull { file ->
        val bytes = try {
            FileInputStream(file).use { it.readNBytes(CrashFormat.RECORD_CAPACITY + 1) }
        } catch (e: IOException) {
            return@mapNotNull null
        }
        val line = recordLine(bytes)
        if (line == null) file.delete()
        line?.let { file to it }
    }

    private fun recordLine(bytes: ByteArray): LogLine? = try {
        if (bytes.size > CrashFormat.RECORD_CAPACITY) return null
        val text = LogFormat.decodeUtf8Strictly(bytes) ?: return null
        if (text.indexOf('\n') != text.length - 1) return null
        val line = decodeRecord(text.substring(0, text.length - 1)) ?: return null
        line.takeIf { it.kind == LogFormat.KIND_CRASH && LogFormat.validate(it) is LogFormat.Checked.Valid }
    } catch (e: RuntimeException) {
        null // a parser bug or a shape nobody expected: the record is dropped, collect() goes on
    } catch (e: StackOverflowError) {
        null // nesting deeper than the parser's stack
    }

    private fun readExits(): List<ExitRecord> = try {
        exitReasons().take(MAX_EXITS)
    } catch (e: RuntimeException) {
        emptyList()
    }

    /** The exit timestamps seen last time; empty if none or damaged (set aside), null if the file could not be read. */
    private suspend fun readSeenExits(): Set<Long>? =
        when (val result = files.read(stateFile, DiagnosticsLog.ORIGIN, ::parseState)) {
            is StorageResult.Success -> result.value
            is StorageResult.Failure -> when (result.error) {
                StorageError.Io, StorageError.Denied -> null
                else -> emptySet()
            }
        }

    private suspend fun writeSeenExits(timestamps: List<Long>): Boolean {
        val state = DiagnosticsState(STATE_VERSION, timestamps.take(MAX_SEEN))
        val bytes = LogFormat.encodeState(state).toByteArray(Charsets.UTF_8)
        val verify = { file: File -> parseState(file) is StorageResult.Success }
        return files.writeBytes(stateFile, bytes, keepBackup = true, verify = verify) is StorageResult.Success
    }

    private fun parseState(file: File): StorageResult<Set<Long>> {
        val bytes = FileInputStream(file).use { it.readNBytes(DiagnosticsLog.STATE_CAPACITY + 1) }
        val state = bytes.takeIf { it.size <= DiagnosticsLog.STATE_CAPACITY }
            ?.let(LogFormat::decodeUtf8Strictly)
            ?.let(LogFormat::decodeState)
            ?.takeIf { it.version == STATE_VERSION && it.seenExits.size <= MAX_SEEN }
            ?: return StorageResult.Failure(StorageError.Rejected(Rejection.FILE_CORRUPT))
        return StorageResult.Success(state.seenExits.toSet())
    }

    private data class ExitKey(val time: Long, val reason: Int?, val status: Int?, val importance: Int?)

    private fun exitKey(line: LogLine) = ExitKey(line.time, line.reason, line.status, line.importance)

    companion object {
        /** The log's folder in `filesDir`. The app template's backup rules include nothing in it (`BackupRulesTest`). */
        const val DIRECTORY_NAME: String = "diagnostics"

        /** 00 §9.3: the most the diagnostics may take on disk. */
        const val MAX_TOTAL_BYTES: Int = 256_000

        private const val STATE_FILE_NAME = "state.json"
        private const val STATE_VERSION = 1
        private const val MAX_SEEN = 32

        private val INSTALL_LOCK = Any()
        private val VERSION_NAME = Regex("[A-Za-z0-9._+-]{1,32}")

        /**
         * Creates the process's diagnostics and installs its uncaught-exception handler in front of the current one.
         * Call it once, first thing in `Application.onCreate`, with the process's [AtomicFiles] and [QuarantineStore]
         * (README §3.3) and `Dispatchers.IO`; then call [collect] from a background scope. It touches no file itself
         * (only the folders' paths). [DiagLog] logs only if the app is debuggable.
         */
        fun install(context: Context, files: AtomicFiles, quarantine: QuarantineStore, io: CoroutineDispatcher): Diagnostics {
            val app = context.applicationContext
            DiagLog.enabled = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
            val clock = DiagnosticsClock.system(app)
            val crashLoopFile = File(File(app.noBackupFilesDir, CrashLoopDetector.DIRECTORY_NAME), CrashLoopDetector.FILE_NAME)
            val diagnostics = Diagnostics(
                directory = File(app.filesDir, DIRECTORY_NAME),
                crashLoop = CrashLoopDetector(crashLoopFile, clock, io),
                quarantine = quarantine,
                files = files,
                io = io,
                clock = clock,
                exitReasons = systemExitReasons(app),
                appVersion = { appVersionOf(app) },
            )
            diagnostics.installHandler(EndProcess)
            return diagnostics
        }

        /** "1.2.0 (12)": the version name if it is a plain version string, and the version code. */
        private fun appVersionOf(context: Context): String? = try {
            val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            val name = info.versionName?.takeIf(VERSION_NAME::matches) ?: "?"
            "$name (${info.longVersionCode})"
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }
}

/** Without a previous handler (never so on Android, whose runtime installs one): end the process as the platform does. */
private object EndProcess : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, error: Throwable) {
        Process.killProcess(Process.myPid())
        exitProcess(EXIT_STATUS)
    }

    private const val EXIT_STATUS = 10
}
