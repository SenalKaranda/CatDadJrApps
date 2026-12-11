package studio.catdad.jr.core.designsystem.settings

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.theme.KidTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The persisted [LookStore] of an app: a DataStore file, `datastore/look.pb` in the app's files directory.
 *
 * **Why its own file, not `features.pb`.** The kid mute button and the kid's theme are the child's choices: they
 * take effect at once and must never touch the parent's settings. The feature store does the opposite on purpose:
 * its values reach the kid UI only when the parent leaves the parent area (00 §5.2 rule 6), every edit switches the
 * age preset to Custom, and it only holds registered `FeatureKey`s. So the look settings get their own small file,
 * written the same way (JSON through kotlinx.serialization, hardened reader, single-process DataStore). Android
 * backup includes it: harmless preferences, like `features.pb` (00 §5.1, §8.8).
 *
 * Create **one per process** with [create]. A file that cannot be read is read again (capped backoff) while the
 * settings stay [LookSettings.NotLoaded] (silent); a corrupt file, or one with an unknown format version, gives the
 * defaults; unknown theme or size names fall back to the defaults field by field.
 */
class LookSettingsStore private constructor(
    private val dataStore: DataStore<StoredLook>,
    private val scope: CoroutineScope,
) : LookStore {

    private val state = MutableStateFlow(LookSettings.NotLoaded)
    private val loaded = CompletableDeferred<Unit>()
    private val writes = Mutex()

    override val settings: StateFlow<LookSettings> = state.asStateFlow()

    init {
        scope.launch {
            var wait = FIRST_READ_RETRY_MS
            while (true) {
                try {
                    state.value = dataStore.data.first().toSettings()
                    loaded.complete(Unit)
                    return@launch
                } catch (e: IOException) {
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(MAX_READ_RETRY_MS)
                }
            }
        }
    }

    override suspend fun update(change: (LookSettings) -> LookSettings) {
        loaded.await()
        // In the store's scope and not cancellable: a tap on the mute button is kept even if its screen goes away.
        withContext(scope.coroutineContext + NonCancellable) {
            writes.withLock {
                val next = change(state.value).copy(isLoaded = true)
                if (next == state.value) return@withLock
                state.value = next
                try {
                    dataStore.updateData { next.toStored() }
                } catch (e: IOException) {
                    // Not written: the change applies for this run only.
                }
            }
        }
    }

    companion object {
        /** The file name. It lives in `filesDir/datastore/`, like every DataStore file. */
        const val FILE_NAME: String = "look.pb"

        internal const val FIRST_READ_RETRY_MS: Long = 100
        internal const val MAX_READ_RETRY_MS: Long = 2_000

        /**
         * Creates the app's store. [scope] must live as long as the process; [ioDispatcher] runs all file IO (inject
         * `Dispatchers.IO` from the composition root).
         */
        fun create(context: Context, scope: CoroutineScope, ioDispatcher: CoroutineDispatcher): LookSettingsStore {
            val appContext = context.applicationContext
            return create(scope, ioDispatcher) { File(appContext.filesDir, "datastore/$FILE_NAME") }
        }

        internal fun create(scope: CoroutineScope, ioDispatcher: CoroutineDispatcher, produceFile: () -> File): LookSettingsStore {
            val storeScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) + ioDispatcher)
            val dataStore = DataStoreFactory.create(
                serializer = StoredLookSerializer,
                corruptionHandler = ReplaceFileCorruptionHandler { StoredLook.Default },
                scope = storeScope,
                produceFile = produceFile,
            )
            return LookSettingsStore(dataStore, storeScope)
        }
    }
}

/**
 * The content of `look.pb` (format version [FORMAT_VERSION]), as JSON:
 * `{"version":1,"parentTheme":"signature","kidTheme":"ocean","followSystem":false,"uiSize":"large","leftHanded":false,"muted":true}`.
 * Untrusted when read (a restored backup, another app version, a damaged file): see [StoredLookSerializer] and
 * [toSettings].
 */
@Serializable
internal data class StoredLook(
    @SerialName("version") val version: Int = FORMAT_VERSION,
    @SerialName("parentTheme") val parentTheme: String? = null,
    @SerialName("kidTheme") val kidTheme: String? = null,
    @SerialName("followSystem") val followSystem: Boolean = false,
    @SerialName("uiSize") val uiSize: String? = null,
    @SerialName("leftHanded") val leftHanded: Boolean = false,
    @SerialName("muted") val muted: Boolean = false,
) {
    companion object {
        const val FORMAT_VERSION: Int = 1

        /** Size cap when reading: a bigger file is treated as corrupt. */
        const val MAX_FILE_BYTES: Int = 4 * 1024

        val Default: StoredLook = StoredLook()
    }
}

/** The settings in this file. An unknown version means nothing in it can be trusted: the defaults. */
internal fun StoredLook.toSettings(): LookSettings {
    if (version != StoredLook.FORMAT_VERSION) return LookSettings.Default
    return LookSettings(
        parentTheme = KidTheme.fromStorageId(parentTheme) ?: KidTheme.SIGNATURE,
        kidTheme = KidTheme.fromStorageId(kidTheme),
        followSystem = followSystem,
        uiSize = UiSize.fromStorageId(uiSize),
        leftHanded = leftHanded,
        muted = muted,
    )
}

internal fun LookSettings.toStored(): StoredLook = StoredLook(
    version = StoredLook.FORMAT_VERSION,
    parentTheme = parentTheme.storageId,
    kidTheme = kidTheme?.storageId,
    followSystem = followSystem,
    uiSize = uiSize?.storageId,
    leftHanded = leftHanded,
    muted = muted,
)

/**
 * Reads and writes `look.pb`. Reading is hardened (00 §8.3): at most [StoredLook.MAX_FILE_BYTES], strict UTF-8,
 * strict JSON with unknown keys ignored, no polymorphism. Anything else is a [CorruptionException], which the
 * store's corruption handler turns into the defaults. Exception messages never contain file content.
 */
internal object StoredLookSerializer : Serializer<StoredLook> {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
        allowSpecialFloatingPointValues = false
        allowStructuredMapKeys = false
        coerceInputValues = false
    }

    override val defaultValue: StoredLook = StoredLook.Default

    override suspend fun readFrom(input: InputStream): StoredLook {
        val bytes = input.readAtMost(StoredLook.MAX_FILE_BYTES)
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            throw CorruptionException("look.pb is not UTF-8")
        }
        return try {
            json.decodeFromString(StoredLook.serializer(), text)
        } catch (e: SerializationException) {
            throw CorruptionException("look.pb is not a valid settings file")
        } catch (e: IllegalArgumentException) {
            throw CorruptionException("look.pb is not a valid settings file")
        } catch (e: StackOverflowError) {
            throw CorruptionException("look.pb is nested too deeply")
        }
    }

    override suspend fun writeTo(t: StoredLook, output: OutputStream) {
        output.write(json.encodeToString(StoredLook.serializer(), t).encodeToByteArray())
    }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        var total = 0
        while (true) {
            val read = read(buffer, 0, minOf(buffer.size, limit + 1 - total))
            if (read < 0) break
            total += read
            if (total > limit) throw CorruptionException("look.pb is larger than $limit bytes")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
