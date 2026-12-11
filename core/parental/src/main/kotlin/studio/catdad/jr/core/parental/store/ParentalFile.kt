package studio.catdad.jr.core.parental.store

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import studio.catdad.jr.core.parental.crypto.HashRecord
import studio.catdad.jr.core.parental.crypto.PinHasher
import studio.catdad.jr.core.parental.lockout.LockoutAnchor
import studio.catdad.jr.core.parental.lockout.LockoutSchedule
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64

/**
 * What `parental.pb` holds, as the store works with it. [pin] and [recovery] are both set or both null (no PIN).
 * The settings default to the safe side: the PIN is asked for every share and every import, and the pads never say
 * which key is which.
 */
internal data class ParentalState(
    val pin: HashRecord? = null,
    val recovery: HashRecord? = null,
    val failedAttempts: Int = 0,
    val lockout: LockoutAnchor? = null,
    val askPinForShare: Boolean = true,
    val askPinForImport: Boolean = true,
    val readPinKeysAloud: Boolean = false,
    /**
     * Read from a file whose counter or lockout failed its checks. Never written: when it loads such a file the store
     * keeps the PIN and starts the longest lockout from now ([ParentalStore]).
     */
    val attemptsDamaged: Boolean = false,
) {
    val hasPin: Boolean get() = pin != null && recovery != null

    override fun toString(): String =
        "ParentalState(hasPin=$hasPin, failedAttempts=$failedAttempts, lockout=$lockout, " +
            "askPinForShare=$askPinForShare, askPinForImport=$askPinForImport, readPinKeysAloud=$readPinKeysAloud, " +
            "attemptsDamaged=$attemptsDamaged)"

    companion object {
        /** No PIN, nothing counted, the safe defaults: an absent file, and what replaces a corrupt one. */
        val Empty: ParentalState = ParentalState()
    }
}

/**
 * The content of `parental.pb` (format version [FORMAT_VERSION]) as JSON, with the field names of the WP-C02 brief:
 *
 * ```
 * {"version":1,"schemeVersion":1,"iterations":600000,"salt":"<base64>","verifier":"<base64>",
 *  "recoverySchemeVersion":1,"recoveryIterations":600000,"recoverySalt":"<base64>","recoveryVerifier":"<base64>",
 *  "failedAttempts":0,"lockout":{"bootCount":12,"elapsedDeadline":…,"wallDeadline":…,"duration":30000},
 *  "askPinForShare":true,"askPinForImport":true,"readPinKeysAloud":false}
 * ```
 *
 * The recovery code has its own scheme and iteration count because an upgrade on login re-hashes only the secret that
 * was just entered. JSON rather than protobuf for the reasons of `features.pb` (no new dependency); the name stays
 * `parental.pb` as 00 §6.3 and the backup rules name it. This class is what is written; reading goes through
 * [parentalStateOf], which checks the three parts of the file differently.
 *
 * **Changing the format.** The reader ignores unknown keys, so a field whose loss would weaken anything needs a new
 * [FORMAT_VERSION]: an older reader then treats the file as corrupt, which means "PIN unset", never "unlocked". (A
 * field whose default is the safe side, like `readPinKeysAloud`, needs none.)
 */
@Serializable
internal data class StoredParental(
    @SerialName("version") val version: Int,
    @SerialName("schemeVersion") val schemeVersion: Int? = null,
    @SerialName("iterations") val iterations: Int? = null,
    @SerialName("salt") val salt: String? = null,
    @SerialName("verifier") val verifier: String? = null,
    @SerialName("recoverySchemeVersion") val recoverySchemeVersion: Int? = null,
    @SerialName("recoveryIterations") val recoveryIterations: Int? = null,
    @SerialName("recoverySalt") val recoverySalt: String? = null,
    @SerialName("recoveryVerifier") val recoveryVerifier: String? = null,
    @SerialName("failedAttempts") val failedAttempts: Int = 0,
    @SerialName("lockout") val lockout: StoredLockout? = null,
    @SerialName("askPinForShare") val askPinForShare: Boolean = true,
    @SerialName("askPinForImport") val askPinForImport: Boolean = true,
    @SerialName("readPinKeysAloud") val readPinKeysAloud: Boolean = false,
) {
    override fun toString(): String = "StoredParental(version=$version)"

    companion object {
        /** Version of this format; any other version is not understood (treated as corrupt). */
        const val FORMAT_VERSION: Int = 1

        /** Size cap when reading: a bigger file is corrupt. */
        const val MAX_FILE_BYTES: Int = 16 * 1024

        /** Highest failure count a file may hold (the schedule tops out long before). */
        const val MAX_FAILED_ATTEMPTS: Int = 1_000_000

        /** Bound for clock values in the file: far beyond any real clock, far from overflow. */
        const val MAX_CLOCK_VALUE: Long = 1L shl 61
    }
}

@Serializable
internal data class StoredLockout(
    @SerialName("bootCount") val bootCount: Int? = null,
    @SerialName("elapsedDeadline") val elapsedDeadline: Long,
    @SerialName("wallDeadline") val wallDeadline: Long,
    @SerialName("duration") val duration: Long,
)

/**
 * The state in [root], the parsed content of `parental.pb`. Its three parts are checked differently (WP-C02 review
 * H1), so that only a broken hash record can ever make a PIN unset:
 * - **Header and credentials** (`version`; the PIN's and the recovery code's scheme, iterations, salt and verifier):
 *   strict. Anything wrong (a missing or extra part, a wrong type, an unknown version or scheme, a size) is a
 *   [CorruptionException]: the store then reads "no PIN" (00 §6.6), never "unlocked". The recovery code is part of the
 *   credentials: a PIN without its recovery code is not a state the app has.
 * - **Attempts** (`failedAttempts`, `lockout`; every key required while a PIN is set): a value that fails its checks
 *   keeps the PIN and fails closed, as [ParentalState.attemptsDamaged]: the store starts the longest lockout from now.
 * - **Settings**: anything but a JSON `true` or `false` is the safe default (ask for the PIN; don't read keys aloud).
 *
 * Numbers must be JSON integers (no quotes, no fraction or exponent); booleans must be JSON booleans.
 */
internal fun parentalStateOf(root: JsonElement): ParentalState {
    if (root !is JsonObject) throw CorruptionException("parental.pb is not a parental file")
    if (root.integer("version")?.toIntOrNull() != StoredParental.FORMAT_VERSION) {
        throw CorruptionException("parental.pb has an unknown version")
    }
    val pin = root.record("schemeVersion", "iterations", "salt", "verifier")
    val recovery = root.record("recoverySchemeVersion", "recoveryIterations", "recoverySalt", "recoveryVerifier")
    if ((pin == null) != (recovery == null)) throw CorruptionException("parental.pb has only one of PIN and recovery code")
    val settings = ParentalState(
        askPinForShare = root.flag("askPinForShare") ?: true,
        askPinForImport = root.flag("askPinForImport") ?: true,
        readPinKeysAloud = root.flag("readPinKeysAloud") ?: false,
    )
    if (pin == null) return settings // no PIN: a counter or a lockout protects nothing
    val failures = root.integer("failedAttempts")?.toIntOrNull()?.takeIf { it in 0..StoredParental.MAX_FAILED_ATTEMPTS }
    val lockout = root.lockout()
    return settings.copy(
        pin = pin,
        recovery = recovery,
        failedAttempts = failures ?: 0,
        lockout = lockout?.anchor,
        attemptsDamaged = failures == null || lockout == null,
    )
}

internal fun ParentalState.toStored(): StoredParental {
    val encoder = Base64.getEncoder()
    return StoredParental(
        version = StoredParental.FORMAT_VERSION,
        schemeVersion = pin?.scheme,
        iterations = pin?.iterations,
        salt = pin?.let { encoder.encodeToString(it.salt()) },
        verifier = pin?.let { encoder.encodeToString(it.verifier()) },
        recoverySchemeVersion = recovery?.scheme,
        recoveryIterations = recovery?.iterations,
        recoverySalt = recovery?.let { encoder.encodeToString(it.salt()) },
        recoveryVerifier = recovery?.let { encoder.encodeToString(it.verifier()) },
        failedAttempts = failedAttempts,
        lockout = lockout?.let { StoredLockout(it.bootCount, it.elapsedDeadline, it.wallDeadline, it.duration) },
        askPinForShare = askPinForShare,
        askPinForImport = askPinForImport,
        readPinKeysAloud = readPinKeysAloud,
    )
}

/** A hash record: all four fields or none, a known scheme, a sane iteration count, exact salt and verifier sizes. */
private fun JsonObject.record(schemeKey: String, iterationsKey: String, saltKey: String, verifierKey: String): HashRecord? {
    if (listOf(schemeKey, iterationsKey, saltKey, verifierKey).all { isAbsent(it) }) return null
    val scheme = integer(schemeKey)?.toIntOrNull()
    val iterations = integer(iterationsKey)?.toIntOrNull()
    val salt = text(saltKey)
    val verifier = text(verifierKey)
    if (scheme == null || iterations == null || salt == null || verifier == null) {
        throw CorruptionException("parental.pb has an incomplete hash")
    }
    if (scheme != PinHasher.SCHEME_VERSION) throw CorruptionException("parental.pb has an unknown scheme")
    if (iterations !in 1..PinHasher.MAX_ITERATIONS) throw CorruptionException("parental.pb has an invalid iteration count")
    val saltBytes = decode(salt)
    val verifierBytes = decode(verifier)
    if (saltBytes.size != PinHasher.SALT_BYTES || verifierBytes.size != PinHasher.OUTPUT_BYTES) {
        throw CorruptionException("parental.pb has a hash of the wrong size")
    }
    return HashRecord(scheme, iterations, saltBytes, verifierBytes)
}

private fun decode(text: String): ByteArray = try {
    Base64.getDecoder().decode(text)
} catch (e: IllegalArgumentException) {
    throw CorruptionException("parental.pb has invalid Base64")
}

/** A lockout member that passed its checks: [anchor] is null for "no lockout" (`"lockout":null`). */
private class LockoutField(val anchor: LockoutAnchor?)

/** The `lockout` member, or null when it is missing or fails a check (the caller fails closed). */
private fun JsonObject.lockout(): LockoutField? {
    val value = this["lockout"] ?: return null
    if (value is JsonNull) return LockoutField(null)
    if (value !is JsonObject) return null
    val bootCount = if (value.isAbsent("bootCount")) null else value.integer("bootCount")?.toIntOrNull() ?: return null
    val elapsedDeadline = value.integer("elapsedDeadline")?.toLongOrNull() ?: return null
    val wallDeadline = value.integer("wallDeadline")?.toLongOrNull() ?: return null
    val duration = value.integer("duration")?.toLongOrNull() ?: return null
    val max = StoredParental.MAX_CLOCK_VALUE
    val valid = duration in 1..LockoutSchedule.MAX_LOCKOUT_MILLIS &&
        elapsedDeadline in duration..max &&
        wallDeadline in -max..max &&
        (bootCount == null || bootCount >= 0)
    return if (valid) LockoutField(LockoutAnchor(bootCount, elapsedDeadline, wallDeadline, duration)) else null
}

private fun JsonObject.isAbsent(key: String): Boolean = this[key].let { it == null || it is JsonNull }

/** The member [key] when it is a JSON integer literal (its text), else null. */
private fun JsonObject.integer(key: String): String? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value is JsonNull || value.isString) return null
    return value.content.takeIf { INTEGER.matches(it) }
}

/** The member [key] when it is a JSON boolean, else null (missing, a string, a number, anything else). */
private fun JsonObject.flag(key: String): Boolean? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value is JsonNull || value.isString) return null
    return when (value.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

/** The member [key] when it is a JSON string, else null. */
private fun JsonObject.text(key: String): String? {
    val value = this[key] as? JsonPrimitive ?: return null
    return if (value.isString) value.content else null
}

/** A JSON integer: an optional minus, then 0 or digits without a leading zero. */
private val INTEGER = Regex("-?(0|[1-9][0-9]*)")

/**
 * Reads and writes `parental.pb` for DataStore. Reading is hardened like every reader of a file we did not just write
 * (00 §8.3): at most [StoredParental.MAX_FILE_BYTES], strict UTF-8, strict JSON, no polymorphism, every field checked
 * ([parentalStateOf]). A file that is not that, or whose header or hash records fail a check, is a
 * [CorruptionException]; the store's corruption handler replaces the file with [ParentalState.Empty], so the PIN is
 * unset (00 §6.6) and never unlocked. Exception messages never contain file content.
 */
internal object ParentalFileSerializer : Serializer<ParentalState> {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
        allowSpecialFloatingPointValues = false
        allowStructuredMapKeys = false
        coerceInputValues = false
    }

    override val defaultValue: ParentalState = ParentalState.Empty

    override suspend fun readFrom(input: InputStream): ParentalState {
        val bytes = input.readAtMost(StoredParental.MAX_FILE_BYTES)
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            throw CorruptionException("parental.pb is not UTF-8")
        }
        val root = try {
            json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw CorruptionException("parental.pb is not a valid parental file")
        } catch (e: IllegalArgumentException) {
            throw CorruptionException("parental.pb is not a valid parental file")
        } catch (e: StackOverflowError) {
            throw CorruptionException("parental.pb is nested too deeply")
        }
        return parentalStateOf(root)
    }

    override suspend fun writeTo(t: ParentalState, output: OutputStream) {
        output.write(json.encodeToString(StoredParental.serializer(), t.toStored()).encodeToByteArray())
    }

    /** All bytes of the stream, or a [CorruptionException] as soon as there are more than [limit]. */
    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4 * 1024)
        var total = 0
        while (true) {
            val read = read(buffer, 0, minOf(buffer.size, limit + 1 - total))
            if (read < 0) break
            total += read
            if (total > limit) throw CorruptionException("parental.pb is larger than $limit bytes")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
