package studio.catdad.jr.core.storage

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Crash-safe files with a verified backup (00 §8.4).
 *
 * **Writing** ([write]): the new content goes to a temp file in the same folder, which is flushed, `fsync`ed and
 * closed, then checked by the caller's `verify` callback (re-read and validate). Only a verified file replaces the
 * old one: the previous version, if it passes `verify` too, is renamed to `<name>.bak`, and the temp file is renamed
 * to `<name>`, both atomic renames, then the folder is synced. After a crash at any point the folder holds a complete
 * old or new version, never a partial one. A file that fails `verify` is deleted and the old version and its `.bak`
 * stay untouched.
 *
 * `android.util.AtomicFile` and `androidx.core.util.AtomicFile` are not used: they rename an existing `.bak` back over
 * the primary when a write starts, so they cannot keep "the previous good version" while the new one is checked, and
 * they swallow `fsync` and rename failures.
 *
 * **Reading** ([read]): the primary is parsed; if it is missing or bad, the `.bak` is parsed. A good `.bak` is
 * returned and copied back to the primary (the bad primary goes to the quarantine). If both are bad, both are moved to
 * the [QuarantineStore] and the result is [StorageError.Quarantined]. IO errors are returned as [StorageError.Io] and
 * never quarantine anything.
 *
 * Every call runs on the injected [io] dispatcher (never on Main), and calls for the same file are serialised.
 */
class AtomicFiles(
    private val io: CoroutineDispatcher,
    private val quarantine: QuarantineStore,
) {

    private val locks = Array(LOCK_STRIPES) { Mutex() }

    /**
     * Writes [file] through [writer] (00 §8.4), keeping the previous good version as `<name>.bak`. [writer] gets the
     * temp file's stream; it may use its channel for positional writes (as
     * [studio.catdad.jr.core.storage.zip.ZipWriter] does) but must not close it.
     *
     * [verify] is required (there is no default): it re-reads a written file and returns true if it is good. It runs on
     * the temp file before the old version is touched, and on the current version to decide whether it may become the
     * backup, so it must accept every good version of the content (older format versions included). A verify that
     * always says yes would let an unchecked, possibly broken, file replace the last good `.bak`.
     *
     * Returns [StorageError.Rejected] with [Rejection.WRITE_NOT_VERIFIED] if [verify] said no or threw, and
     * [StorageError.Io] if the disk failed. Exceptions other than [IOException] thrown by [writer] are programming
     * errors: they propagate, after the temp file is deleted.
     */
    suspend fun write(
        file: File,
        verify: (File) -> Boolean,
        writer: (FileOutputStream) -> Unit,
    ): StorageResult<Unit> = write(file, keepBackup = true, verify = verify, writer = writer)

    /**
     * [write] with a choice: with [keepBackup] the previous good version stays as `<name>.bak`; without it, an old
     * `.bak` is deleted after the new version is in place. [verify] is required here too.
     */
    suspend fun write(
        file: File,
        keepBackup: Boolean,
        verify: (File) -> Boolean,
        writer: (FileOutputStream) -> Unit,
    ): StorageResult<Unit> = withContext(io) {
        lockFor(file).withLock { writeLocked(file, keepBackup, verify, writer) }
    }

    /** [write] with fixed bytes. [verify] is required. */
    suspend fun writeBytes(file: File, bytes: ByteArray, verify: (File) -> Boolean): StorageResult<Unit> =
        writeBytes(file, bytes, keepBackup = true, verify = verify)

    /** [write] with fixed bytes and a choice of [keepBackup]. [verify] is required. */
    suspend fun writeBytes(
        file: File,
        bytes: ByteArray,
        keepBackup: Boolean,
        verify: (File) -> Boolean,
    ): StorageResult<Unit> = write(file, keepBackup, verify) { it.write(bytes) }

    /**
     * Reads [file] with [parse], falling back to its `.bak` (see the class comment). [parse] returns
     * [StorageResult.Success] for good content and [StorageError.Rejected] for bad content; it must bound what it
     * reads. If it throws a [RuntimeException] or a [StackOverflowError], the file counts as bad
     * ([Rejection.FILE_CORRUPT]); an [IOException] counts as [StorageError.Io].
     *
     * [origin] tags the quarantine item ([QuarantineStore.ORIGIN_FILE] by default).
     */
    suspend fun <T> read(
        file: File,
        origin: String = QuarantineStore.ORIGIN_FILE,
        parse: (File) -> StorageResult<T>,
    ): StorageResult<T> = read(file, origin, parse, terminal = { false }, unreadable = null)

    /**
     * [read] for the document layer. A [terminal] rejection (an unknown major version) is never answered with the
     * other file: the primary and the backup are given up together. [unreadable], if set, replaces the default of
     * quarantining the bad files when nothing usable is left (a folder document quarantines the whole folder).
     */
    internal suspend fun <T> read(
        file: File,
        origin: String,
        parse: (File) -> StorageResult<T>,
        terminal: (Rejection) -> Boolean,
        unreadable: ((Rejection, List<File>) -> StorageResult<T>)?,
    ): StorageResult<T> = withContext(io) {
        lockFor(file).withLock { readLocked(file, origin, parse, terminal, unreadable) }
    }

    /**
     * Runs [block] on the IO dispatcher while holding [file]'s lock, the one its writes and reads take, so that
     * nothing reads or writes [file] meanwhile (the document layer quarantines under it).
     */
    internal suspend fun <T> withLock(file: File, block: () -> T): T = withContext(io) {
        lockFor(file).withLock { block() }
    }

    /** Deletes [file], its `.bak` and any temp files left next to it by an interrupted write. */
    suspend fun delete(file: File): StorageResult<Unit> = withContext(io) {
        lockFor(file).withLock {
            deleteStaleTemps(file)
            val ok = listOf(file, backupOf(file)).all { !FileOps.exists(it) || it.delete() }
            if (ok) StorageResult.Success(Unit) else ioFailure()
        }
    }

    private fun writeLocked(
        file: File,
        keepBackup: Boolean,
        verify: (File) -> Boolean,
        writer: (FileOutputStream) -> Unit,
    ): StorageResult<Unit> {
        deleteStaleTemps(file)
        val temp = try {
            FileOps.writeTemp(file, writer)
        } catch (e: IOException) {
            return ioFailure()
        }
        try {
            if (!verifySafely(verify, temp)) return rejected(Rejection.WRITE_NOT_VERIFIED)
            val backup = backupOf(file)
            // Only a good previous version becomes the backup; a bad one is simply replaced and the older .bak stays.
            val rotate = keepBackup && FileOps.isRegularFile(file) && verifySafely(verify, file)
            if (rotate) FileOps.moveAtomically(file, backup)
            try {
                FileOps.moveAtomically(temp, file)
            } catch (e: IOException) {
                if (rotate) {
                    try {
                        FileOps.moveAtomically(backup, file)
                    } catch (ignored: IOException) {
                        // The next read falls back to the backup.
                    }
                }
                throw e
            }
            if (!keepBackup && FileOps.exists(backup)) backup.delete()
            file.absoluteFile.parentFile?.let(FileOps::syncDirectory)
            return StorageResult.Success(Unit)
        } catch (e: IOException) {
            return ioFailure()
        } finally {
            if (FileOps.exists(temp)) temp.delete()
        }
    }

    private fun verifySafely(verify: (File) -> Boolean, file: File): Boolean = try {
        verify(file)
    } catch (e: IOException) {
        false
    } catch (e: RuntimeException) {
        false
    } catch (e: StackOverflowError) {
        false
    }

    private fun <T> readLocked(
        file: File,
        origin: String,
        parse: (File) -> StorageResult<T>,
        terminal: (Rejection) -> Boolean,
        unreadable: ((Rejection, List<File>) -> StorageResult<T>)?,
    ): StorageResult<T> {
        val backup = backupOf(file)
        val primary = attempt(file, parse)
        if (primary is Attempt.Good) return StorageResult.Success(primary.value)
        if (primary is Attempt.Failed) return StorageResult.Failure(primary.error)
        if (primary is Attempt.Bad && terminal(primary.reason)) {
            return giveUp(primary.reason, listOf(file, backup).filter(FileOps::exists), origin, unreadable)
        }

        val fallback = attempt(backup, parse)
        if (fallback is Attempt.Failed) return StorageResult.Failure(fallback.error)
        if (fallback is Attempt.Good) {
            if (primary is Attempt.Bad) quarantine.quarantineBlocking(primary.reason, origin, listOf(file))
            restore(from = backup, to = file)
            return StorageResult.Success(fallback.value)
        }
        if (primary is Attempt.Missing && fallback is Attempt.Missing) return notFound()

        val reason = when {
            fallback is Attempt.Bad && terminal(fallback.reason) -> fallback.reason
            primary is Attempt.Bad -> primary.reason
            else -> (fallback as Attempt.Bad).reason
        }
        val bad = buildList {
            if (primary is Attempt.Bad) add(file)
            if (fallback is Attempt.Bad) add(backup)
        }
        return giveUp(reason, bad, origin, unreadable)
    }

    /** Nothing usable is left: quarantine [files] (or let [unreadable] decide). */
    private fun <T> giveUp(
        reason: Rejection,
        files: List<File>,
        origin: String,
        unreadable: ((Rejection, List<File>) -> StorageResult<T>)?,
    ): StorageResult<T> {
        if (unreadable != null) return unreadable(reason, files)
        return when (val moved = quarantine.quarantineBlocking(reason, origin, files)) {
            is StorageResult.Success -> StorageResult.Failure(StorageError.Quarantined(reason, moved.value.id))
            is StorageResult.Failure -> rejected(reason)
        }
    }

    private fun <T> attempt(file: File, parse: (File) -> StorageResult<T>): Attempt<T> {
        if (!FileOps.exists(file)) return Attempt.Missing
        if (!FileOps.isRegularFile(file)) return Attempt.Bad(Rejection.FILE_CORRUPT)
        val result = try {
            parse(file)
        } catch (e: IOException) {
            return Attempt.Failed(StorageError.Io)
        } catch (e: RuntimeException) {
            return Attempt.Bad(Rejection.FILE_CORRUPT)
        } catch (e: StackOverflowError) {
            return Attempt.Bad(Rejection.FILE_CORRUPT)
        }
        return when (result) {
            is StorageResult.Success -> Attempt.Good(result.value)
            is StorageResult.Failure -> when (val error = result.error) {
                StorageError.Io, StorageError.Denied -> Attempt.Failed(error)
                StorageError.NotFound -> Attempt.Missing
                is StorageError.Rejected -> Attempt.Bad(error.reason)
                is StorageError.Quarantined -> Attempt.Bad(error.reason)
            }
        }
    }

    /** Copies the good [from] over [to] (temp, fsync, rename). Best effort: [from] stays either way. */
    private fun restore(from: File, to: File) {
        try {
            val temp = FileOps.writeTemp(to) { out -> from.inputStream().use { it.copyTo(out) } }
            try {
                FileOps.moveAtomically(temp, to)
                to.absoluteFile.parentFile?.let(FileOps::syncDirectory)
            } finally {
                if (FileOps.exists(temp)) temp.delete()
            }
        } catch (e: IOException) {
            // The next read falls back to the backup again.
        }
    }

    /** Temp files of [file] left by a write that was interrupted (process killed, power cut). */
    private fun deleteStaleTemps(file: File) {
        val dir = file.absoluteFile.parentFile ?: return
        val prefix = ".${file.name}."
        dir.list()
            ?.filter { it.startsWith(prefix) && it.endsWith(FileOps.TEMP_SUFFIX) && it.length == prefix.length + 16 + FileOps.TEMP_SUFFIX.length }
            ?.forEach { File(dir, it).delete() }
    }

    private fun lockFor(file: File): Mutex = locks[(file.absolutePath.hashCode() and Int.MAX_VALUE) % LOCK_STRIPES]

    private sealed interface Attempt<out T> {
        data class Good<T>(val value: T) : Attempt<T>
        data class Bad(val reason: Rejection) : Attempt<Nothing>
        data class Failed(val error: StorageError) : Attempt<Nothing>
        data object Missing : Attempt<Nothing>
    }

    companion object {
        /** Suffix of the previous good version. */
        const val BACKUP_SUFFIX: String = ".bak"

        private const val LOCK_STRIPES = 32

        /** The `.bak` file of [file]. */
        fun backupOf(file: File): File = File(file.path + BACKUP_SUFFIX)
    }
}
