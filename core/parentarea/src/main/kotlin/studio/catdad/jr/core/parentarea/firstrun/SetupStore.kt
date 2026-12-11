package studio.catdad.jr.core.parentarea.firstrun

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** How far the first run got on this device ([SetupStore]). */
enum class SetupState {
    /** The marker has not been read yet. Nothing is decided: no kid UI, no setup step. */
    Loading,

    /**
     * The first run is not finished: never started, stopped half-way (the app was killed between the PIN and the age
     * band), or the marker is missing or unreadable. Fail closed: the kid UI stays away until a parent finishes it.
     */
    Incomplete,

    /** A parent finished the first run on this device (00-shared-platform §6.2 steps 1–5). */
    Complete,
}

/**
 * The one thing the first run persists besides what its steps save themselves (the PIN and the recovery code in
 * `parental.pb`, the preset in `features.pb`, the UI size in `look.pb`): **whether it was finished**. Without it, an app
 * killed right after the PIN was saved would start the kid UI next time with no age band chosen and the app's own
 * setup step skipped.
 *
 * The marker is `noBackupFilesDir/setup/first-run` (one line of fixed text). It is never backed up or transferred: it
 * says "a parent finished setting up **this** device", like the PIN it belongs to, which cannot move either (00 §6.6).
 * After a restore or a transfer the PIN is unset and the first run starts again whatever the marker says, so nothing
 * is lost by leaving it behind. It holds no secret and nothing about the child; a PIN or a recovery code is never
 * written here, in saved state or anywhere outside `:core:parental`.
 *
 * Create one per process. Missing, unreadable or unknown content reads as [SetupState.Incomplete].
 */
class SetupStore private constructor(
    private val file: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val stateFlow = MutableStateFlow(SetupState.Loading)
    private val writes = Mutex()

    /** [SetupState.Loading] until the marker has been read. */
    val state: StateFlow<SetupState> = stateFlow.asStateFlow()

    init {
        scope.launch {
            val read = withContext(io) { read() }
            // A write that finished first wins: it is newer than what was on disk.
            stateFlow.compareAndSet(SetupState.Loading, read)
        }
    }

    /** The first run begins (again): whatever was finished before no longer counts. */
    suspend fun markStarted() = write(SetupState.Incomplete)

    /** A parent finished the first run. */
    suspend fun markComplete() = write(SetupState.Complete)

    /**
     * Writes [next] and shows it. A marker that cannot be written still applies for this run: next time it reads as
     * [SetupState.Incomplete] and a parent finishes the setup again (with the PIN). That holds for "started" too: when
     * it cannot be written, the old marker is deleted ([persist]).
     */
    private suspend fun write(next: SetupState) {
        state.first { it != SetupState.Loading }
        // In the store's scope and not cancellable: the screen that asked may be gone before the write ends.
        withContext(scope.coroutineContext + NonCancellable) {
            writes.withLock {
                withContext(io) { persist(next) }
                stateFlow.value = next
            }
        }
    }

    private fun read(): SetupState = try {
        if (file.isFile && file.length() <= MAX_BYTES && file.readText(Charsets.US_ASCII).trim() == COMPLETE) {
            SetupState.Complete
        } else {
            SetupState.Incomplete
        }
    } catch (e: IOException) {
        SetupState.Incomplete
    } catch (e: SecurityException) {
        SetupState.Incomplete
    }

    private fun persist(next: SetupState) {
        val written = try {
            val dir = file.parentFile ?: return
            dir.mkdirs()
            val temp = File(dir, file.name + ".tmp")
            temp.writeText(if (next == SetupState.Complete) COMPLETE else STARTED, Charsets.US_ASCII)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (e: IOException) {
            false
        } catch (e: SecurityException) {
            false
        }
        // "Started" that could not be written must not leave an older "complete" on disk, which the next process
        // would believe: without the marker the setup reads as not finished (fail closed). "Complete" that could not
        // be written needs nothing: what is on disk is at most "started". See write().
        if (!written && next != SetupState.Complete) {
            try {
                file.delete()
            } catch (e: SecurityException) {
                // Nothing more to try; this run still shows the setup.
            }
        }
    }

    companion object {
        /** The folder in `noBackupFilesDir` and the file in it. */
        const val DIRECTORY_NAME: String = "setup"
        const val FILE_NAME: String = "first-run"

        internal const val COMPLETE: String = "catdad-jr first-run v1 complete"
        internal const val STARTED: String = "catdad-jr first-run v1 started"
        private const val MAX_BYTES: Long = 256

        /**
         * The app's setup marker. [scope] must live as long as the process; [io] runs the file IO (`Dispatchers.IO`).
         */
        fun create(context: Context, scope: CoroutineScope, io: CoroutineDispatcher): SetupStore =
            create(File(File(context.applicationContext.noBackupFilesDir, DIRECTORY_NAME), FILE_NAME), scope, io)

        /** For tests: an explicit file. */
        internal fun create(file: File, scope: CoroutineScope, io: CoroutineDispatcher): SetupStore = SetupStore(file, scope, io)
    }
}
