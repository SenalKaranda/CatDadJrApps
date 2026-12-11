package studio.catdad.jr.core.storage.document

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.StrictJson
import studio.catdad.jr.core.storage.decodeUtf8Strictly
import studio.catdad.jr.core.storage.rejected

/**
 * The fields every CatDad document carries in `manifest.json` (00 §8.2):
 * `{ "format": "catdad.<app>", "formatVersion": 1, "minReaderVersion": 1, "app": "<versionName>", "created": …, "modified": … }`.
 *
 * [created] and [modified] are wall-clock milliseconds since the epoch (UTC). A format may add its own fields to the
 * same JSON object ([OpenedManifest.json], the `extra` of [DocumentFormat.encodeManifest]).
 */
data class DocumentManifest(
    val format: String,
    val formatVersion: Int,
    val minReaderVersion: Int,
    val app: String,
    val created: Long,
    val modified: Long,
)

/**
 * A forward migration step of a format: upgrades the whole manifest object from [fromVersion] to `fromVersion + 1`
 * (00 §8.2), or returns null if it cannot. The reader then sets `formatVersion` to `fromVersion + 1` and checks the
 * result again. It must not throw on content; an exception counts as a failed migration ([Rejection.MIGRATION_FAILED],
 * and the document is quarantined). Payload files that change between versions are migrated by the app after
 * opening, using [OpenedManifest.storedVersion].
 */
fun interface DocumentMigration {
    fun migrate(fromVersion: Int, manifest: JsonObject): JsonObject?
}

/**
 * One app's document format: id `catdad.<app>` and the version this build writes and reads ([currentVersion]).
 *
 * Reading ([parseManifest]):
 * - `format` must be exactly [id], else [Rejection.FORMAT_MISMATCH];
 * - `minReaderVersion` above [currentVersion] is an unknown major: [Rejection.VERSION_UNSUPPORTED], and the document
 *   layer quarantines the document (never its `.bak` instead: that would lose the newer content on the next save);
 * - an older `formatVersion` runs [migration] step by step up to [currentVersion];
 * - a newer `formatVersion` that this version may still read (`minReaderVersion` ≤ [currentVersion]) opens with
 *   [OpenedManifest.fromNewerVersion]: fields this version does not know are in [OpenedManifest.json], and an app
 *   that saves such a document must keep them or ask before downgrading it.
 *
 * The manifest is read with a size cap ([maxManifestBytes]), strict UTF-8 and strict JSON (00 §8.3). A key that appears
 * twice in one object (anywhere in the manifest, also written with different escapes) is [Rejection.MANIFEST_INVALID]:
 * JSON readers disagree on which copy wins, so such a file could mean one thing here and another elsewhere.
 */
class DocumentFormat(
    app: String,
    val currentVersion: Int,
    val maxManifestBytes: Int = DEFAULT_MAX_MANIFEST_BYTES,
    private val migration: DocumentMigration? = null,
) {
    /** `catdad.<app>`. */
    val id: String = "catdad.$app"

    init {
        require(APP_ID.matches(app)) { "invalid app id" }
        require(currentVersion >= 1) { "currentVersion must be at least 1" }
        require(maxManifestBytes in 64..MAX_MANIFEST_BYTES) { "maxManifestBytes out of range" }
    }

    /** The manifest of a new document written by app version [appVersion] at [nowMillis]. */
    fun newManifest(appVersion: String, nowMillis: Long, minReaderVersion: Int = currentVersion): DocumentManifest =
        DocumentManifest(id, currentVersion, minReaderVersion, appVersion, nowMillis, nowMillis)

    /**
     * `manifest.json` bytes for [manifest] plus the format's own [extra] fields (which must not use the six core
     * names). Throws [IllegalArgumentException] if [manifest] is not valid for this format or the result is larger
     * than [maxManifestBytes]: both are the app's own data, so that is a programming error.
     */
    fun encodeManifest(manifest: DocumentManifest, extra: JsonObject = EMPTY): ByteArray {
        require(manifest.format == id && isValid(manifest) && manifest.minReaderVersion <= currentVersion) {
            "invalid manifest"
        }
        require(extra.keys.none { it in CORE_KEYS }) { "extra fields must not replace core fields" }
        val json = buildJsonObject {
            put(KEY_FORMAT, JsonPrimitive(manifest.format))
            put(KEY_FORMAT_VERSION, JsonPrimitive(manifest.formatVersion))
            put(KEY_MIN_READER_VERSION, JsonPrimitive(manifest.minReaderVersion))
            put(KEY_APP, JsonPrimitive(manifest.app))
            put(KEY_CREATED, JsonPrimitive(manifest.created))
            put(KEY_MODIFIED, JsonPrimitive(manifest.modified))
            for ((key, value) in extra) put(key, value)
        }
        val bytes = StrictJson.encodeToString(JsonObject.serializer(), json).encodeToByteArray()
        require(bytes.size <= maxManifestBytes) { "manifest larger than maxManifestBytes" }
        return bytes
    }

    /** Checks `manifest.json` [bytes] (see the class comment). Never throws on content. */
    fun parseManifest(bytes: ByteArray): StorageResult<OpenedManifest> {
        if (bytes.size > maxManifestBytes) return rejected(Rejection.MANIFEST_TOO_LARGE)
        val text = decodeUtf8Strictly(bytes) ?: return rejected(Rejection.MANIFEST_INVALID)
        val root = try {
            StrictJson.parseToJsonElement(text)
        } catch (e: SerializationException) {
            return rejected(Rejection.MANIFEST_INVALID)
        } catch (e: IllegalArgumentException) {
            return rejected(Rejection.MANIFEST_INVALID)
        } catch (e: StackOverflowError) {
            return rejected(Rejection.MANIFEST_INVALID)
        }
        if (hasDuplicateKeys(text, root)) return rejected(Rejection.MANIFEST_INVALID)
        val stored = root as? JsonObject ?: return rejected(Rejection.MANIFEST_INVALID)

        // The three fields that every version keeps, checked first: a newer major may change everything else.
        val format = stored.string(KEY_FORMAT) ?: return rejected(Rejection.MANIFEST_INVALID)
        if (format != id) return rejected(Rejection.FORMAT_MISMATCH)
        val formatVersion = stored.int(KEY_FORMAT_VERSION) ?: return rejected(Rejection.MANIFEST_INVALID)
        val minReaderVersion = stored.int(KEY_MIN_READER_VERSION) ?: return rejected(Rejection.MANIFEST_INVALID)
        if (formatVersion < 1 || minReaderVersion < 1 || minReaderVersion > formatVersion) {
            return rejected(Rejection.MANIFEST_INVALID)
        }
        if (minReaderVersion > currentVersion) return rejected(Rejection.VERSION_UNSUPPORTED)

        var json = stored
        var manifest = core(json) ?: return rejected(Rejection.MANIFEST_INVALID)
        while (manifest.formatVersion < currentVersion) {
            val from = manifest.formatVersion
            val next = try {
                migration?.migrate(from, json)
            } catch (e: RuntimeException) {
                null
            } catch (e: StackOverflowError) {
                null
            } ?: return rejected(Rejection.MIGRATION_FAILED)
            json = JsonObject(next + (KEY_FORMAT_VERSION to JsonPrimitive(from + 1)))
            manifest = core(json)
                ?.takeIf { it.format == id && it.minReaderVersion <= currentVersion }
                ?: return rejected(Rejection.MIGRATION_FAILED)
        }
        return StorageResult.Success(
            OpenedManifest(
                manifest = manifest,
                json = json,
                storedVersion = formatVersion,
                fromNewerVersion = formatVersion > currentVersion,
            ),
        )
    }

    /** The six core fields of [json] with their exact JSON types and ranges, or null. */
    private fun core(json: JsonObject): DocumentManifest? {
        val manifest = DocumentManifest(
            format = json.string(KEY_FORMAT) ?: return null,
            formatVersion = json.int(KEY_FORMAT_VERSION) ?: return null,
            minReaderVersion = json.int(KEY_MIN_READER_VERSION) ?: return null,
            app = json.string(KEY_APP) ?: return null,
            created = json.long(KEY_CREATED) ?: return null,
            modified = json.long(KEY_MODIFIED) ?: return null,
        )
        return manifest.takeIf(::isValid)
    }

    private fun isValid(manifest: DocumentManifest): Boolean =
        manifest.formatVersion >= 1 && manifest.minReaderVersion >= 1 &&
            manifest.minReaderVersion <= manifest.formatVersion &&
            manifest.app.length in 1..MAX_APP_LENGTH && manifest.app.all { it.code in 0x20..0x7E } &&
            manifest.created in 0..MAX_TIME_MILLIS && manifest.modified in 0..MAX_TIME_MILLIS

    companion object {
        /** Default cap of `manifest.json`. SketchPad and PixelPad raise it to 256 KiB, as their specs say. */
        const val DEFAULT_MAX_MANIFEST_BYTES: Int = 64 * 1024

        private const val MAX_MANIFEST_BYTES = 4 * 1024 * 1024
        private const val MAX_APP_LENGTH = 64
        private const val MAX_TIME_MILLIS = 253_402_300_799_999L // 9999-12-31T23:59:59.999Z
        private val APP_ID = Regex("[a-z][a-z0-9_]{0,31}")
        private val EMPTY = JsonObject(emptyMap())

        private const val KEY_FORMAT = "format"
        private const val KEY_FORMAT_VERSION = "formatVersion"
        private const val KEY_MIN_READER_VERSION = "minReaderVersion"
        private const val KEY_APP = "app"
        private const val KEY_CREATED = "created"
        private const val KEY_MODIFIED = "modified"
        private val CORE_KEYS = setOf(KEY_FORMAT, KEY_FORMAT_VERSION, KEY_MIN_READER_VERSION, KEY_APP, KEY_CREATED, KEY_MODIFIED)

        private fun JsonObject.string(key: String): String? =
            (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun JsonObject.int(key: String): Int? =
            (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.let { INTEGER.matchEntire(it) }?.value?.toIntOrNull()

        private fun JsonObject.long(key: String): Long? =
            (get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.content?.let { INTEGER.matchEntire(it) }?.value?.toLongOrNull()

        private val INTEGER = Regex("-?[0-9]{1,19}")

        /**
         * True if an object in [text] has a key twice. [root] is [text] as the JSON reader parsed it, which keeps one
         * copy of a repeated key: so the text has more keys than the parsed objects exactly when a key repeats (also
         * when the copies are escaped differently). [text] must be the valid JSON that [root] came from. Both walks are
         * iterative, so a deeply nested manifest cannot overflow the stack.
         */
        private fun hasDuplicateKeys(text: String, root: JsonElement): Boolean = keysInText(text) != keysInTree(root)

        /** The number of object keys in the valid JSON [text]: the strings right after `{` or after `,` in an object. */
        private fun keysInText(text: String): Long {
            val inObject = ArrayDeque<Boolean>()
            var expectKey = false
            var keys = 0L
            var i = 0
            while (i < text.length) {
                when (text[i]) {
                    '{' -> {
                        inObject.addLast(true)
                        expectKey = true
                    }
                    '[' -> {
                        inObject.addLast(false)
                        expectKey = false
                    }
                    '}', ']' -> {
                        inObject.removeLastOrNull()
                        expectKey = false
                    }
                    ',' -> expectKey = inObject.lastOrNull() == true
                    '"' -> {
                        if (expectKey) keys++
                        expectKey = false
                        i++
                        while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1
                    }
                }
                i++
            }
            return keys
        }

        /** The number of entries in all objects of [root]. */
        private fun keysInTree(root: JsonElement): Long {
            var keys = 0L
            val pending = ArrayDeque<JsonElement>().apply { addLast(root) }
            while (pending.isNotEmpty()) {
                when (val element = pending.removeLast()) {
                    is JsonObject -> {
                        keys += element.size
                        pending.addAll(element.values)
                    }
                    is JsonArray -> pending.addAll(element)
                    else -> Unit
                }
            }
            return keys
        }
    }
}

/** A checked (and, if needed, migrated) manifest. */
data class OpenedManifest(
    /** The core fields, after migrations. */
    val manifest: DocumentManifest,
    /** The whole manifest object after migrations: the format reads its own fields from here. */
    val json: JsonObject,
    /** `formatVersion` as stored in the document, before migrations. */
    val storedVersion: Int,
    /** Written by a newer app version whose changes this version may read (see [DocumentFormat]). */
    val fromNewerVersion: Boolean,
) {
    /** True if migrations ran: the app should migrate its payload and save the document in the current version. */
    val migrated: Boolean get() = storedVersion < manifest.formatVersion
}
