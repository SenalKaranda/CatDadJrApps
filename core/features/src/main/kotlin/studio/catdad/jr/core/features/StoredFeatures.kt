package studio.catdad.jr.core.features

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The content of `features.pb` (format version [FORMAT_VERSION]), as JSON:
 *
 * ```
 * {"version":1,"preset":"custom","basePreset":"growing","flags":{"common.labels":true,"sample.stickers":false},"resetNotice":false}
 * ```
 *
 * JSON rather than protobuf: `kotlinx-serialization-json` is already pinned and verified (no new dependency, no
 * new supply-chain surface), its API is stable while kotlinx's ProtoBuf format is still experimental, and a few
 * hundred bytes need no compact encoding. The file name stays `features.pb` as 00 §5.1 names it.
 *
 * Everything in here is untrusted when it is read (a restored backup, a file from another app version, a damaged
 * file), so [StoredFeaturesSerializer] checks it all; [toSettings] maps it to [FeatureSettings] fail-safe.
 *
 * **Changing the format.** The reader ignores unknown keys, so an older app version silently drops a field it
 * does not know. A new field that restricts anything (turns a feature off, narrows what a child may do) must
 * therefore bump [FORMAT_VERSION]: an older reader then falls back to the LITTLE values instead of ignoring the
 * restriction. Only fields whose loss is harmless, like [resetNotice], may be added without a bump.
 */
@Serializable
internal data class StoredFeatures(
    @SerialName("version") val version: Int,
    @SerialName("preset") val preset: String,
    @SerialName("basePreset") val basePreset: String? = null,
    @SerialName("flags") val flags: Map<String, Boolean>,
    /** The parent panel shows the "settings were reset" notice until the parent dismisses it. */
    @SerialName("resetNotice") val resetNotice: Boolean = false,
) {
    companion object {
        /**
         * Version of this format. A file with any other version is not understood: it gives the LITTLE values and
         * the reset notice. Bump it for any new field that restricts something (see the class comment).
         */
        const val FORMAT_VERSION: Int = 1

        /** Size cap when reading: a bigger file is treated as corrupt. */
        const val MAX_FILE_BYTES: Int = 64 * 1024

        /** Most entries in [flags]: registered and unregistered ids together. */
        const val MAX_ENTRIES: Int = 512

        /** What an absent file means: LITTLE, nothing stored, no notice (a first run is not a reset). */
        val FailSafe: StoredFeatures = StoredFeatures(
            version = FORMAT_VERSION,
            preset = AgePreset.LITTLE.storageId,
            basePreset = AgePreset.LITTLE.storageId,
            flags = emptyMap(),
        )

        /** What replaces a corrupt file: the fail-safe content, with the reset notice for the parent. */
        val ResetFailSafe: StoredFeatures = FailSafe.copy(resetNotice = true)
    }
}

/**
 * The [FeatureSettings] in this file, judged fail-safe:
 * - a [StoredFeatures.version] other than [StoredFeatures.FORMAT_VERSION]: nothing in it can be interpreted, so
 *   LITTLE with nothing stored, and the reset notice;
 * - an unknown preset: the LITTLE values for every registered feature (unregistered ids are kept), and the reset
 *   notice;
 * - CUSTOM with a missing or unknown base preset: base preset LITTLE;
 * - a named preset whose stored values are not all that preset's (a hand-edited or restored file, or an app
 *   update that changed the preset's defaults): the values are kept and labelled CUSTOM, with that preset as the
 *   base, so the parent panel never shows a preset name for values that are not the preset's.
 */
internal fun StoredFeatures.toSettings(registry: FeatureRegistry): FeatureSettings {
    if (version != StoredFeatures.FORMAT_VERSION) {
        return FeatureSettings(AgePreset.LITTLE, AgePreset.LITTLE, emptyMap(), resetNotice = true)
    }
    val named = AgePreset.fromStorageId(preset)
        ?: return FeatureSettings(
            preset = AgePreset.LITTLE,
            basePreset = AgePreset.LITTLE,
            stored = flags.filterKeys { registry.find(it) == null },
            resetNotice = true,
        )
    val base = if (named.isNamed) named else AgePreset.fromStorageId(basePreset)?.takeIf { it.isNamed } ?: AgePreset.LITTLE
    val label = if (named.isNamed && !hasValuesOf(named, registry)) AgePreset.CUSTOM else named
    return FeatureSettings(label, base, flags, resetNotice)
}

/** True when every registered feature with a stored value has the default of the named [preset]. */
private fun StoredFeatures.hasValuesOf(preset: AgePreset, registry: FeatureRegistry): Boolean =
    registry.keys.all { key ->
        val stored = flags[key.id]
        stored == null || stored == registry.defaultOf(key, preset)
    }

/**
 * The file content for [FeatureSettings]. Registered ids always fit; unregistered ids are kept as long as the
 * file stays within [StoredFeatures.MAX_ENTRIES] (only a hostile or broken file could get near it), and ids that
 * the reader would refuse are never written.
 */
internal fun FeatureSettings.toStored(registry: FeatureRegistry): StoredFeatures {
    val valid = stored.filterKeys(FeatureIds::isValid)
    val registered = valid.filterKeys { registry.find(it) != null }
    val unregistered = valid.filterKeys { registry.find(it) == null }.toSortedMap()
    val room = (StoredFeatures.MAX_ENTRIES - registered.size).coerceAtLeast(0)
    val flags = (registered + unregistered.entries.take(room).associate { it.key to it.value }).toSortedMap()
    return StoredFeatures(
        version = StoredFeatures.FORMAT_VERSION,
        preset = preset.storageId,
        basePreset = basePreset.storageId,
        flags = flags,
        resetNotice = resetNotice,
    )
}

/**
 * Reads and writes `features.pb` for DataStore. Reading is hardened (00 §8.3): at most
 * [StoredFeatures.MAX_FILE_BYTES], strict UTF-8, strict JSON with unknown keys ignored, no polymorphism, at most
 * [StoredFeatures.MAX_ENTRIES] entries, every id valid. Anything else is a [CorruptionException], which the store's
 * corruption handler turns into the fail-safe defaults. Exception messages never contain file content.
 */
internal object StoredFeaturesSerializer : Serializer<StoredFeatures> {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
        allowSpecialFloatingPointValues = false
        allowStructuredMapKeys = false
        coerceInputValues = false
    }

    override val defaultValue: StoredFeatures = StoredFeatures.FailSafe

    override suspend fun readFrom(input: InputStream): StoredFeatures {
        val bytes = input.readAtMost(StoredFeatures.MAX_FILE_BYTES)
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            throw CorruptionException("features.pb is not UTF-8")
        }
        val stored = try {
            json.decodeFromString(StoredFeatures.serializer(), text)
        } catch (e: SerializationException) {
            throw CorruptionException("features.pb is not a valid feature file")
        } catch (e: IllegalArgumentException) {
            throw CorruptionException("features.pb is not a valid feature file")
        } catch (e: StackOverflowError) {
            throw CorruptionException("features.pb is nested too deeply")
        }
        if (stored.flags.size > StoredFeatures.MAX_ENTRIES) {
            throw CorruptionException("features.pb has more than ${StoredFeatures.MAX_ENTRIES} entries")
        }
        if (!stored.flags.keys.all(FeatureIds::isValid)) throw CorruptionException("features.pb has an invalid feature id")
        return stored
    }

    override suspend fun writeTo(t: StoredFeatures, output: OutputStream) {
        output.write(json.encodeToString(StoredFeatures.serializer(), t).encodeToByteArray())
    }

    /** All bytes of the stream, or a [CorruptionException] as soon as there are more than [limit]. */
    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = read(buffer, 0, minOf(buffer.size, limit + 1 - total))
            if (read < 0) break
            total += read
            if (total > limit) throw CorruptionException("features.pb is larger than $limit bytes")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
