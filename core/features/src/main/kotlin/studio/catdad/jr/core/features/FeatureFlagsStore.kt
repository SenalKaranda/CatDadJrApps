package studio.catdad.jr.core.features

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/**
 * The persisted [FeatureFlags] of an app (00-shared-platform §5.1): a DataStore file, `datastore/features.pb` in
 * the app's files directory (the standard DataStore location, `Context.dataStoreFile`). Android backup includes it
 * (harmless preferences, 00 §5.1, §8.8); the PIN material lives elsewhere.
 *
 * Create **one per process** (DataStore allows a single active instance per file) with [create], from the app's
 * composition root; Hilt takes this over later. All file IO runs on the injected IO dispatcher. It is a
 * single-process DataStore on purpose: `MultiProcessDataStoreFactory` needs `libdatastore_shared_counter.so`, which
 * the apps do not ship (00 §4, docs/build/README.md).
 *
 * **Loading.** Until the file has been read, both snapshots are the all-off placeholder ([FeatureSnapshot.isLoaded]
 * false). A read that fails with an IO error is retried, first after [FIRST_READ_RETRY_MS], doubling up to
 * [MAX_READ_RETRY_MS], for as long as it fails: the store never reports made-up values as loaded, so everything
 * stays off meanwhile. No file gives the LITTLE values. A corrupt or oversized file is replaced by the LITTLE values
 * with the reset notice; an unknown preset or format version gives the same (00 §5.1). See [StoredFeatures].
 *
 * **Order.** One queue holds every [set], [applyPreset], [dismissResetNotice] and [applyPendingChanges], in call
 * order; a single coroutine in the store's scope works through it after the first read. A call is queued before it
 * first suspends, and its caller going away (the parent panel leaving the screen) cannot cancel it. A failed write
 * never throws; [state] then keeps the values that are really on disk.
 */
class FeatureFlagsStore private constructor(
    private val dataStore: DataStore<StoredFeatures>,
    override val registry: FeatureRegistry,
    scope: CoroutineScope,
) : FeatureFlags {

    /** A queued call; [done] completes when it has taken effect. */
    private class Operation(val run: suspend () -> Unit) {
        val done = CompletableDeferred<Unit>()
    }

    /** Every call, in call order. Calls still queued when the store's scope ends fail with a CancellationException. */
    private val queue = Channel<Operation>(Channel.UNLIMITED) { it.done.cancel() }

    private val stateFlow = MutableStateFlow(FeatureSnapshot.NotLoaded)
    private val appliedFlow = MutableStateFlow(FeatureSnapshot.NotLoaded)

    override val state: StateFlow<FeatureSnapshot> = stateFlow.asStateFlow()
    override val applied: StateFlow<FeatureSnapshot> = appliedFlow.asStateFlow()

    init {
        scope.launch {
            try {
                val snapshot = load().resolve(registry)
                stateFlow.value = snapshot
                // Cold start: the stored values apply to the kid UI directly.
                appliedFlow.value = snapshot
                for (operation in queue) execute(operation)
            } finally {
                queue.cancel()
            }
        }
    }

    override suspend fun set(key: FeatureKey, enabled: Boolean) {
        registry.registered(key) // a key that is not registered is a programming error: throw in the caller
        enqueue { write { it.withFeature(registry, key, enabled) } }
    }

    override suspend fun applyPreset(preset: AgePreset) {
        require(preset.isNamed) { "applyPreset needs LITTLE, GROWING or BIG_KID; CUSTOM has no values to apply" }
        enqueue { write { it.withPreset(registry, preset) } }
    }

    override suspend fun dismissResetNotice() {
        enqueue { write { it.withoutResetNotice() } }
    }

    override suspend fun applyPendingChanges() {
        enqueue { appliedFlow.value = stateFlow.value }
    }

    /** Queues [run] at once (no suspension before that), then waits until it has taken effect. */
    private suspend fun enqueue(run: suspend () -> Unit) {
        val operation = Operation(run)
        val sent = queue.trySend(operation)
        if (sent.isFailure) throw CancellationException("FeatureFlagsStore is closed", sent.exceptionOrNull())
        operation.done.await()
    }

    private suspend fun execute(operation: Operation) {
        try {
            operation.run()
            operation.done.complete(Unit)
        } catch (e: CancellationException) {
            operation.done.cancel(e)
            throw e
        } catch (e: Exception) {
            // Not expected (IO errors are handled in write); the caller gets it, the queue goes on.
            operation.done.completeExceptionally(e)
        }
    }

    /**
     * Runs [change] on the stored settings and persists the result. A write that fails with an IO error changes
     * nothing (DataStore writes atomically), so [state] keeps what is on disk.
     */
    private suspend fun write(change: (FeatureSettings) -> FeatureSettings) {
        try {
            val written = dataStore.updateData { current ->
                val before = current.toSettings(registry)
                val after = change(before)
                if (after == before) current else after.toStored(registry)
            }
            stateFlow.value = written.toSettings(registry).resolve(registry)
        } catch (e: IOException) {
            // Nothing was written.
        }
    }

    /** The stored settings. An IO error is not a corrupt file: read again, with a capped backoff, until it works. */
    private suspend fun load(): FeatureSettings {
        var wait = FIRST_READ_RETRY_MS
        while (true) {
            try {
                return dataStore.data.first().toSettings(registry)
            } catch (e: IOException) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(MAX_READ_RETRY_MS)
            }
        }
    }

    companion object {
        /** The file name (00 §5.1). It lives in `filesDir/datastore/`, like every DataStore file. */
        const val FILE_NAME: String = "features.pb"

        /** First wait before the file is read again after an IO error; it doubles up to [MAX_READ_RETRY_MS]. */
        const val FIRST_READ_RETRY_MS: Long = 100

        /** Longest wait between two reads of a file that keeps failing with IO errors. */
        const val MAX_READ_RETRY_MS: Long = 2_000

        /**
         * Creates the app's store for [registry]. [scope] must live as long as the process (an application scope);
         * [ioDispatcher] runs all file IO (inject `Dispatchers.IO` from the composition root).
         */
        fun create(
            context: Context,
            registry: FeatureRegistry,
            scope: CoroutineScope,
            ioDispatcher: CoroutineDispatcher,
        ): FeatureFlagsStore {
            val appContext = context.applicationContext
            // Resolved lazily, on the IO dispatcher: filesDir may touch the disk.
            return create(registry, scope, ioDispatcher) { File(appContext.filesDir, "datastore/$FILE_NAME") }
        }

        internal fun create(
            registry: FeatureRegistry,
            scope: CoroutineScope,
            ioDispatcher: CoroutineDispatcher,
            produceFile: () -> File,
        ): FeatureFlagsStore {
            val storeScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]) + ioDispatcher)
            val dataStore = DataStoreFactory.create(
                serializer = StoredFeaturesSerializer,
                corruptionHandler = ReplaceFileCorruptionHandler { StoredFeatures.ResetFailSafe },
                scope = storeScope,
                produceFile = produceFile,
            )
            return FeatureFlagsStore(dataStore, registry, storeScope)
        }
    }
}
