package studio.catdad.jr.core.diagnostics.log

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import studio.catdad.jr.core.diagnostics.CrashedThrowable
import studio.catdad.jr.core.diagnostics.DiagnosticsEntry
import studio.catdad.jr.core.diagnostics.capture.CrashFormat
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The log's format, version 1: JSON lines (UTF-8, each line ends with `\n`).
 *
 * - A log segment starts with a header line `{"v":1,"seg":<sequence>}`; the segment with the higher sequence is the
 *   newer one. Each further line is one entry.
 * - Crash (`"k":"c"`, written by the crash handler, `capture/CrashRecorder.kt`): `t` time, `id`, `x` the exceptions
 *   (`c` class name, `r` relation t/c/s, `d` depth, `f` frames, `o` frames not recorded, `m` frames in common), `tr`
 *   truncated.
 * - Exit (`"k":"x"`): `t` timestamp, `r` reason, `s` status, `i` importance (00 §9.3: those four only).
 * - Event (`"k":"e"`): `t` time of the latest, `c` code, `n` count.
 *
 * Every line read is checked strictly ([validate]): a class name, frame or code outside its character set, a value out of
 * range or a known kind with a missing field makes the line, and so the whole segment, invalid (`AtomicFiles` then
 * falls back to the `.bak` or quarantines the file). Class names and frames must also be what the recorder can write:
 * the name rules of `CrashFormat.classKind` apply again (a name the recorder hides is invalid, a library frame is its
 * class name only, an app frame is `class.method(location)`). Unknown keys are ignored and unknown kinds skipped, never
 * shown. Whatever a damaged or edited file holds, only these names and character sets can reach the viewer or the
 * copied text.
 */
internal object LogFormat {
    const val VERSION: Int = 1

    const val KIND_CRASH: String = "c"
    const val KIND_EXIT: String = "x"
    const val KIND_EVENT: String = "e"

    /** Event codes: constants such as `launcher.widget-bind-failed`; never a name, an id or a package name. */
    val EVENT_CODE: Regex = Regex("[a-z0-9][a-z0-9._-]{0,63}")

    /** The location of an app frame, as the recorder writes it: `Native Method`, or a file (or `?`) and a line. */
    private val LOCATION = Regex("Native Method|(Unknown Source|\\?|[A-Za-z0-9_$.-]{1,${CrashFormat.MAX_FILE_NAME}})(:[0-9]{1,10})?")
    private val ID = Regex("[0-9a-f]{16}")
    private val RELATIONS = mapOf(
        CrashFormat.THROWN to CrashedThrowable.Relation.Thrown,
        CrashFormat.CAUSE to CrashedThrowable.Relation.Cause,
        CrashFormat.SUPPRESSED to CrashedThrowable.Relation.Suppressed,
    )

    /** Generated serializers only; nothing lenient; unknown keys dropped (never shown); nulls and defaults left out. */
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = false
        isLenient = false
        allowSpecialFloatingPointValues = false
        allowStructuredMapKeys = false
        coerceInputValues = false
        prettyPrint = false
    }

    fun encode(line: LogLine): String = json.encodeToString(LogLine.serializer(), line)

    fun header(sequence: Long): String = json.encodeToString(SegmentHeader.serializer(), SegmentHeader(VERSION, sequence))

    /** One line, or null if it is not a JSON object of this shape. */
    fun decode(text: String): LogLine? = decodeOrNull(text) { json.decodeFromString(LogLine.serializer(), it) }

    fun decodeHeader(text: String): SegmentHeader? = decodeOrNull(text) { json.decodeFromString(SegmentHeader.serializer(), it) }

    fun encodeState(state: DiagnosticsState): String = json.encodeToString(DiagnosticsState.serializer(), state)

    fun decodeState(text: String): DiagnosticsState? = decodeOrNull(text) { json.decodeFromString(DiagnosticsState.serializer(), it) }

    private inline fun <T> decodeOrNull(text: String, decode: (String) -> T): T? = try {
        decode(text)
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    /** What a line holds after the checks. */
    sealed interface Checked {
        data class Valid(val entry: DiagnosticsEntry) : Checked
        data object UnknownKind : Checked
        data object Invalid : Checked
    }

    fun validate(line: LogLine): Checked {
        val entry = when (line.kind) {
            KIND_CRASH -> crash(line)
            KIND_EXIT -> exit(line)
            KIND_EVENT -> event(line)
            else -> return Checked.UnknownKind
        }
        return if (entry == null) Checked.Invalid else Checked.Valid(entry)
    }

    private fun crash(line: LogLine): DiagnosticsEntry.Crash? {
        val id = line.id?.takeIf(ID::matches) ?: return null
        val throwables = line.throwables ?: return null
        if (line.time < 0 || throwables.isEmpty() || throwables.size > CrashFormat.MAX_THROWABLES) return null
        val checked = throwables.map { throwable(it) ?: return null }
        if (checked.first().relation != CrashedThrowable.Relation.Thrown) return null
        return DiagnosticsEntry.Crash(line.time, id, checked, line.truncated ?: false)
    }

    private fun throwable(line: ThrowableLine): CrashedThrowable? {
        if (!isRecordedClassName(line.className)) return null
        val relation = RELATIONS[line.relation] ?: return null
        if (line.depth !in 0..CrashFormat.MAX_DEPTH || line.omitted < 0 || line.common < 0) return null
        if (line.frames.size > CrashFormat.MAX_FRAMES || !line.frames.all(::isRecordedFrame)) return null
        return CrashedThrowable(line.className, relation, line.depth, line.frames, line.omitted, line.common)
    }

    /** An exception's class name as the recorder writes it: `?`, or a name its rules keep. */
    private fun isRecordedClassName(name: String): Boolean =
        name == CrashFormat.HIDDEN || CrashFormat.classKind(name) != CrashFormat.KIND_HIDDEN

    /**
     * A frame as the recorder writes it: `?`; a library class name alone; or an app frame `class.method(location)`
     * (the method may be `?`). A hidden class name, a library frame with a method or an app frame without one is not.
     */
    private fun isRecordedFrame(frame: String): Boolean {
        if (frame == CrashFormat.HIDDEN) return true
        val open = frame.indexOf('(')
        if (open < 0) return CrashFormat.classKind(frame) == CrashFormat.KIND_LIBRARY
        if (!frame.endsWith(')')) return false
        val dot = frame.lastIndexOf('.', open)
        if (dot <= 0) return false
        val className = frame.substring(0, dot)
        val method = frame.substring(dot + 1, open)
        return CrashFormat.classKind(className) == CrashFormat.KIND_APP &&
            (method == CrashFormat.HIDDEN || CrashFormat.isAllowed(method, CrashFormat.NAME_METHOD, CrashFormat.MAX_METHOD_NAME)) &&
            LOCATION.matches(frame.substring(open + 1, frame.length - 1))
    }

    private fun exit(line: LogLine): DiagnosticsEntry.Exit? {
        val reason = line.reason ?: return null
        val status = line.status ?: return null
        val importance = line.importance ?: return null
        if (line.time < 0 || reason < 0) return null
        return DiagnosticsEntry.Exit(line.time, reason, status, importance)
    }

    private fun event(line: LogLine): DiagnosticsEntry.Event? {
        val code = line.code?.takeIf(EVENT_CODE::matches) ?: return null
        val count = line.count ?: return null
        if (line.time < 0 || count < 1) return null
        return DiagnosticsEntry.Event(line.time, code, count)
    }

    fun exitLine(time: Long, reason: Int, status: Int, importance: Int): LogLine =
        LogLine(kind = KIND_EXIT, time = time.coerceAtLeast(0), reason = reason, status = status, importance = importance)

    fun eventLine(time: Long, code: String, count: Int): LogLine =
        LogLine(kind = KIND_EVENT, time = time.coerceAtLeast(0), code = code, count = count)

    /** [bytes] as UTF-8, or null if they are not valid UTF-8 (no replacement characters). */
    fun decodeUtf8Strictly(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }
}

/** One line of the log (see [LogFormat]); a flat shape, so that one serializer reads every kind. */
@Serializable
internal data class LogLine(
    @SerialName("k") val kind: String,
    @SerialName("t") val time: Long,
    @SerialName("id") val id: String? = null,
    @SerialName("x") val throwables: List<ThrowableLine>? = null,
    @SerialName("tr") val truncated: Boolean? = null,
    @SerialName("r") val reason: Int? = null,
    @SerialName("s") val status: Int? = null,
    @SerialName("i") val importance: Int? = null,
    @SerialName("c") val code: String? = null,
    @SerialName("n") val count: Int? = null,
)

/** One exception of a crash line. */
@Serializable
internal data class ThrowableLine(
    @SerialName("c") val className: String,
    @SerialName("r") val relation: String,
    @SerialName("d") val depth: Int,
    @SerialName("f") val frames: List<String>,
    @SerialName("o") val omitted: Int,
    @SerialName("m") val common: Int,
)

/** The first line of a segment. */
@Serializable
internal data class SegmentHeader(
    @SerialName("v") val version: Int,
    @SerialName("seg") val sequence: Long,
)

/**
 * `diagnostics/state.json`: the timestamps of the exits the system reported at the last collection, so that none is
 * recorded twice, also after "Clear diagnostics" (which keeps this file).
 */
@Serializable
internal data class DiagnosticsState(
    @SerialName("v") val version: Int,
    @SerialName("seen") val seenExits: List<Long>,
)
