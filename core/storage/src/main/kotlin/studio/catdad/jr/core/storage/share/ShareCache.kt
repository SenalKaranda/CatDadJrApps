package studio.catdad.jr.core.storage.share

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.storage.FileOps
import studio.catdad.jr.core.storage.SafeNames
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.ioFailure
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * The share export folder `cacheDir/share/` (00 §8.1, §8.6), the only folder the FileProvider exposes
 * (`res/xml/file_paths.xml`: `<cache-path name="share" path="share/"/>`).
 *
 * Every export gets its own random folder: `cacheDir/share/<32 hex>/<generated name>`. Cleanup follows the spec:
 * - **cold start:** everything in `share/` is deleted, once per process, before this instance writes or cleans
 *   anything else ([clearOnColdStart]; it also runs by itself on first use);
 * - **every `onStart`:** exports older than [MAX_AGE_MILLIS] (10 min) are deleted ([deleteExpired], wired by
 *   [lifecycleObserver]);
 * - **never right after the share sheet returns:** the receiving app may read the URI later, so nothing here deletes
 *   an export because a share finished.
 *
 * Make one instance per process (a singleton in the app's composition root): a new instance means a cold start.
 */
class ShareCache internal constructor(
    private val root: File,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
) {
    private val coldStart = Mutex()
    private var coldStartDone = false

    /**
     * Deletes everything in `share/` (00 §8.1 "on cold start clear all"). Runs once per instance; later calls return at
     * once. Call it from `Application.onCreate` (in the app scope); [write] and [deleteExpired] wait for it anyway.
     */
    suspend fun clearOnColdStart() {
        coldStart.withLock {
            if (coldStartDone) return
            withContext(io) {
                root.list()?.forEach { FileOps.deleteRecursively(File(root, it)) }
            }
            coldStartDone = true
        }
    }

    /**
     * Deletes the exports older than [MAX_AGE_MILLIS] (by their write time on [clock]), with their folders. Returns how
     * many export folders were deleted. Exports younger than that are never touched.
     */
    suspend fun deleteExpired(): Int {
        clearOnColdStart()
        return withContext(io) {
            val now = clock()
            var deleted = 0
            for (name in root.list().orEmpty()) {
                val dir = File(root, name)
                if (!FileOps.isDirectory(dir)) {
                    if (FileOps.deleteRecursively(dir)) deleted++
                    continue
                }
                val newest = dir.listFiles().orEmpty().maxOfOrNull { it.lastModified() } ?: dir.lastModified()
                if (now - newest > MAX_AGE_MILLIS && FileOps.deleteRecursively(dir)) deleted++
            }
            deleted
        }
    }

    /**
     * Writes a new export named [fileName] (a generated name, see [ShareFormat.fileName]) through [write], atomically:
     * a receiving app can never see a partial file. Returns the file. An [IOException] from [write] is
     * [studio.catdad.jr.core.storage.StorageError.Io]; other exceptions propagate. Either way nothing is left behind.
     */
    suspend fun write(fileName: String, write: (OutputStream) -> Unit): StorageResult<File> {
        require(SafeNames.isShareFileName(fileName)) { "invalid share file name" }
        clearOnColdStart()
        return withContext(io) {
            val dir = File(root, SafeNames.randomHex(16))
            val target = File(dir, fileName)
            var written = false
            try {
                val temp = FileOps.writeTemp(target) { out -> write(out) }
                try {
                    FileOps.moveAtomically(temp, target)
                } finally {
                    if (FileOps.exists(temp)) temp.delete()
                }
                target.setLastModified(clock())
                written = true
                StorageResult.Success(target)
            } catch (e: IOException) {
                ioFailure()
            } finally {
                if (!written) FileOps.deleteRecursively(dir)
            }
        }
    }

    /**
     * An observer for the app's single activity (`lifecycle.addObserver(shareCache.lifecycleObserver(lifecycleScope))`):
     * every `onStart` launches [deleteExpired] in [scope].
     */
    fun lifecycleObserver(scope: CoroutineScope): DefaultLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            scope.launch { deleteExpired() }
        }
    }

    companion object {
        /** The folder in `cacheDir`; must match `res/xml/file_paths.xml`. */
        const val DIRECTORY_NAME: String = "share"

        /** Exports older than this are deleted on the next `onStart` (00 §8.1). */
        const val MAX_AGE_MILLIS: Long = 10 * 60 * 1000L

        /** The app's share cache. Create one per process and pass `Dispatchers.IO` as [io]. */
        fun create(context: Context, io: CoroutineDispatcher): ShareCache =
            ShareCache(File(context.applicationContext.cacheDir, DIRECTORY_NAME), io, System::currentTimeMillis)
    }
}
