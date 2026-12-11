package studio.catdad.jr.core.diagnostics.log

import studio.catdad.jr.core.diagnostics.DiagLog
import studio.catdad.jr.core.diagnostics.capture.CrashFormat
import studio.catdad.jr.core.diagnostics.capture.PendingCrashes
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import java.io.File
import java.io.FileInputStream

/**
 * The log's two segments, `log-0.jsonl` and `log-1.jsonl` in `filesDir/diagnostics/`, written through [AtomicFiles]
 * (temp file, fsync, verify, rename; the previous good version stays as `.bak`).
 *
 * **Rotation** (WP-C06 scope 2): new lines go to the newer segment while it stays within [SEGMENT_CAPACITY] bytes; a
 * line that does not fit starts a new segment in the other file, which drops that file's lines, the oldest of the log.
 * So the log keeps between one and two segments of the newest entries, and the folder never holds more than
 * [MAX_FOLDER_BYTES] (`DiagnosticsLogTest.theBudgetFitsIn256KbAtEveryMoment` and the tests after it).
 *
 * **Damage** (scope 2: never fatal): a segment that fails [LogFormat]'s checks falls back to its `.bak`; when both are
 * bad `AtomicFiles` moves them to the quarantine (origin [ORIGIN]), where the parent sees them, and the segment counts
 * as empty. An IO error leaves everything as it is and the call reports failure.
 *
 * Not thread-safe: `Diagnostics` calls it under its mutex, from its IO dispatcher.
 */
internal class DiagnosticsLog(private val directory: File, private val files: AtomicFiles) {

    private class Segment(val slot: Int, val sequence: Long, val lines: List<Line>, val bytes: Int)

    /** A checked line and its encoding. */
    class Line(val line: LogLine, val encoded: String)

    /** Both slots as last read or written (null: an empty slot); null when not loaded or after a failure. */
    private var cache: Array<Segment?>? = null

    /** Whether this process has deleted the temp files earlier processes left in the folder ([sweepStaleTemps]). */
    private var swept = false

    fun segmentFile(slot: Int): File = File(directory, "$SEGMENT_PREFIX$slot$SEGMENT_SUFFIX")

    /** Every line, oldest first; null if a segment could not be read. */
    suspend fun lines(): List<LogLine>? {
        val segments = load() ?: return null
        return ordered(segments).flatMap { segment -> segment.lines.map { it.line } }
    }

    /** The newest line, or null when the log is empty or could not be read. */
    suspend fun last(): LogLine? = load()?.let(::newest)?.lines?.lastOrNull()?.line

    /** Appends [lines] (each must pass [LogFormat.validate]), rotating as needed. False if nothing was written. */
    suspend fun append(lines: List<LogLine>): Boolean {
        if (lines.isEmpty()) return true
        val segments = load() ?: return false
        val added = lines.map { Line(it, LogFormat.encode(it)) }
        val current = newest(segments)
        if (current != null && current.bytes + added.sumOf(::sizeOf) <= APPEND_LIMIT) {
            return write(segments, current.slot, current.sequence, current.lines + added)
        }
        val slot = if (current == null) 0 else 1 - current.slot
        val sequence = (current?.sequence ?: -1L) + 1
        // A batch larger than a segment keeps its newest lines.
        var kept: List<Line> = added
        while (kept.isNotEmpty() && segmentSize(sequence, kept) > APPEND_LIMIT) kept = kept.drop(1)
        return write(segments, slot, sequence, kept)
    }

    /**
     * Replaces the newest line with [line] (a repeated event's new count). Appends instead if the log is empty or the
     * segment would not fit ([REPLACE_SLACK] keeps room for a longer count).
     */
    suspend fun replaceLast(line: LogLine): Boolean {
        val segments = load() ?: return false
        val current = newest(segments)
        if (current == null || current.lines.isEmpty()) return append(listOf(line))
        val lines = current.lines.dropLast(1) + Line(line, LogFormat.encode(line))
        if (segmentSize(current.sequence, lines) > SEGMENT_CAPACITY) return append(listOf(line))
        return write(segments, current.slot, current.sequence, lines)
    }

    /** Deletes both segments with their `.bak` and temp files. */
    suspend fun clear(): Boolean {
        sweepStaleTemps()
        var ok = true
        for (slot in 0 until SLOTS) if (files.delete(segmentFile(slot)) !is StorageResult.Success) ok = false
        cache = if (ok) arrayOfNulls(SLOTS) else null
        return ok
    }

    private suspend fun load(): Array<Segment?>? {
        sweepStaleTemps()
        cache?.let { return it }
        val loaded = arrayOfNulls<Segment>(SLOTS)
        for (slot in 0 until SLOTS) {
            when (val result = files.read(segmentFile(slot), ORIGIN) { parse(it, slot) }) {
                is StorageResult.Success -> loaded[slot] = result.value
                is StorageResult.Failure -> when (result.error) {
                    StorageError.NotFound -> Unit
                    // Both copies were bad: quarantined (or, if that failed, left to be replaced). The slot is empty.
                    is StorageError.Quarantined, is StorageError.Rejected -> DiagLog.w(TAG, "a damaged log segment was set aside")
                    StorageError.Io, StorageError.Denied -> return null
                }
            }
        }
        cache = loaded
        return loaded
    }

    private suspend fun write(segments: Array<Segment?>, slot: Int, sequence: Long, lines: List<Line>): Boolean {
        val text = StringBuilder(segmentSize(sequence, lines))
        text.append(LogFormat.header(sequence)).append('\n')
        for (line in lines) text.append(line.encoded).append('\n')
        val bytes = text.toString().toByteArray(Charsets.UTF_8)
        val result = files.writeBytes(segmentFile(slot), bytes, keepBackup = true, verify = ::verifies)
        if (result !is StorageResult.Success) {
            cache = null
            return false
        }
        segments[slot] = Segment(slot, sequence, lines, bytes.size)
        cache = segments
        return true
    }

    /**
     * Deletes the temp files `AtomicFiles` left in the folder (`.<name>.<16 hex>.tmp`, next to the segments and
     * `state.json`) when a process was killed while writing one. A write deletes the old temps of its own file first,
     * but a read that copies a `.bak` back over its missing file does not, so a process killed during that copy, start
     * after start, would leave one more temp each time. Done once per process, before its first read or clear of the
     * log: under `Diagnostics`' mutex, which `Diagnostics.collect` takes to read the log before `state.json`, so no write
     * or copy of this folder is under way. From then on each file has at most one temp file ([MAX_FOLDER_BYTES]).
     */
    private fun sweepStaleTemps() {
        if (swept) return
        swept = true
        directory.listFiles().orEmpty().filter { it.isFile && STALE_TEMP.matches(it.name) }.forEach { it.delete() }
    }

    private fun verifies(file: File): Boolean = parse(file, slot = -1, keepLines = false) is StorageResult.Success

    /** Reads and checks a segment file; [keepLines] false only checks it (the lines are not kept). */
    private fun parse(file: File, slot: Int, keepLines: Boolean = true): StorageResult<Segment> {
        val bytes = FileInputStream(file).use { it.readNBytes(SEGMENT_CAPACITY + 1) }
        if (bytes.size > SEGMENT_CAPACITY) return corrupt()
        val text = LogFormat.decodeUtf8Strictly(bytes) ?: return corrupt()
        if (!text.endsWith('\n')) return corrupt()
        val raw = text.substring(0, text.length - 1).split('\n')
        val header = LogFormat.decodeHeader(raw.first()) ?: return corrupt()
        if (header.version != LogFormat.VERSION || header.sequence < 0) return corrupt()
        val lines = ArrayList<Line>(raw.size - 1)
        for (index in 1 until raw.size) {
            val line = LogFormat.decode(raw[index]) ?: return corrupt()
            when (LogFormat.validate(line)) {
                // Re-encoded: a key this version does not know is dropped from the file at the next write.
                is LogFormat.Checked.Valid -> if (keepLines) lines += Line(line, LogFormat.encode(line))
                LogFormat.Checked.UnknownKind -> Unit // a kind this version does not know: skipped, never shown
                LogFormat.Checked.Invalid -> return corrupt()
            }
        }
        return StorageResult.Success(Segment(slot, header.sequence, lines, segmentSize(header.sequence, lines)))
    }

    private fun corrupt(): StorageResult<Segment> = StorageResult.Failure(StorageError.Rejected(Rejection.FILE_CORRUPT))

    private fun ordered(segments: Array<Segment?>): List<Segment> =
        segments.filterNotNull().sortedWith(compareBy<Segment>({ it.sequence }, { it.slot }))

    private fun newest(segments: Array<Segment?>): Segment? = ordered(segments).lastOrNull()

    companion object {
        /** The quarantine's origin tag for damaged diagnostics files. */
        const val ORIGIN: String = "diagnostics"

        const val SLOTS: Int = 2
        const val SEGMENT_PREFIX: String = "log-"
        const val SEGMENT_SUFFIX: String = ".jsonl"

        /** Bytes of one segment file, at most. */
        const val SEGMENT_CAPACITY: Int = 28 * 1024

        /** Room kept free by appends, so that replacing the newest line (a longer count, a later time) always fits. */
        const val REPLACE_SLACK: Int = 32
        const val APPEND_LIMIT: Int = SEGMENT_CAPACITY - REPLACE_SLACK

        /** Bytes of `state.json`, at most. */
        const val STATE_CAPACITY: Int = 2 * 1024

        /**
         * The most the diagnostics folder can hold at any moment, below the 256 KB of 00 §9.3
         * (`DiagnosticsLogTest.theBudgetFitsIn256KbAtEveryMoment`). `AtomicFiles` keeps at most three files of each
         * segment there (the segment, its `.bak`, and one temp file: a write first deletes the temp files a cut-off
         * write left, a read that copies the `.bak` back does so only while the segment itself is gone, and each process
         * deletes the temp files earlier ones left before it first reads, [sweepStaleTemps]); the same holds for
         * `state.json`. The pending crash records are at most [PendingCrashes.MAX_PENDING] plus one temp file (a record
         * write deletes leftovers first).
         */
        const val MAX_FOLDER_BYTES: Int = 3 * SLOTS * SEGMENT_CAPACITY +
            (PendingCrashes.MAX_PENDING + 1) * CrashFormat.RECORD_CAPACITY +
            3 * STATE_CAPACITY

        private const val TAG = "CatDadDiagnostics"

        /** An `AtomicFiles` temp file: `.<name>.<16 lowercase hex>.tmp` (`DiagnosticsLogTest` checks the real name). */
        val STALE_TEMP: Regex = Regex("""\..+\.[0-9a-f]{16}\.tmp""")

        private fun sizeOf(line: Line): Int = line.encoded.length + 1

        private fun segmentSize(sequence: Long, lines: List<Line>): Int =
            LogFormat.header(sequence).length + 1 + lines.sumOf(::sizeOf)
    }
}
