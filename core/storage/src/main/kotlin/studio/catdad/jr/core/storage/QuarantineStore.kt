package studio.catdad.jr.core.storage

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Bad content that this app will not use, kept for the parent's diagnostics area (00 §4, §8.2; WP-C06 shows it).
 *
 * Every item is a folder `filesDir/quarantine/<uuid>/` with the moved files or folders, renamed `item-0`, `item-1`, …,
 * and a small `reason.json`: the [Rejection.code], an origin tag, the time, and for each item its kind, whether it is
 * the `.bak` of another item, and its old name only if that is a name this module generates (`manifest.json`,
 * `manifest.json.bak`) or a UUID-style name (`<uuid>`, `<uuid>.<ext>`, either with `.bak`); any other name (one a
 * child or parent could have chosen) is stored as [ORIGINAL_NAME_NOT_KEPT]. Nothing is ever read from the
 * quarantined files themselves, and no exception message or user content is stored.
 *
 * Quarantined data is not deleted automatically: a document from a newer app version (`VERSION_UNSUPPORTED`) may be
 * readable after an update, and WP-C06 can put it back with [restore]. The parent deletes items in the diagnostics
 * area ([delete], [deleteAll]). The folder is outside every backup include (templates/app data_extraction_rules.xml)
 * and outside the FileProvider paths.
 *
 * All functions run their file IO on [io] and never throw on content. The one exception is a programming error, not
 * content: [restore] throws IllegalArgumentException if `destination` lies inside the quarantine folder.
 */
class QuarantineStore internal constructor(
    private val root: File,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
) {

    /**
     * Moves [items] (files or folders, which must exist and be on the same file system as the store, as `filesDir` and
     * `cacheDir` are) into a new quarantine item. [origin] is a short tag such as [ORIGIN_DOCUMENT]; tags that are not
     * 1–32 characters `a-z 0-9 . _ -` are stored as `unknown`.
     *
     * Returns the new item, or [StorageError.Io] if nothing could be moved. Items that could be moved stay in the
     * quarantine even if a later one fails.
     */
    suspend fun quarantine(reason: Rejection, origin: String, items: List<File>): StorageResult<QuarantineItem> =
        withContext(io) { quarantineBlocking(reason, origin, items) }

    internal fun quarantineBlocking(reason: Rejection, origin: String, items: List<File>): StorageResult<QuarantineItem> {
        val present = items.filter(FileOps::exists)
        if (present.isEmpty()) return notFound()
        val id = UUID.randomUUID().toString()
        val dir = File(root, id)
        try {
            FileOps.ensureDirectory(dir)
        } catch (e: IOException) {
            return ioFailure()
        }
        val records = mutableListOf<StoredItem>()
        for ((index, item) in present.withIndex()) {
            val name = "item-$index"
            val isDirectory = FileOps.isDirectory(item)
            // The `.bak` of another file in this request (even one that was not there to move): restore puts it back
            // next to that file.
            val isBackup = items.any { other -> other !== item && AtomicFiles.backupOf(other) == item }
            try {
                FileOps.move(item, File(dir, name))
            } catch (e: IOException) {
                continue
            } catch (e: SecurityException) {
                continue
            }
            records += StoredItem(name = name, directory = isDirectory, original = keptName(item.name), backup = isBackup)
        }
        if (records.isEmpty()) {
            FileOps.deleteRecursively(dir)
            return ioFailure()
        }
        val stored = StoredReason(
            version = REASON_FORMAT_VERSION,
            reason = reason.code,
            origin = origin.takeIf(::isOriginTag) ?: ORIGIN_UNKNOWN,
            at = clock(),
            items = records,
        )
        try {
            val temp = FileOps.writeTemp(File(dir, REASON_FILE_NAME)) { out ->
                out.write(StrictJson.encodeToString(StoredReason.serializer(), stored).encodeToByteArray())
            }
            FileOps.moveAtomically(temp, File(dir, REASON_FILE_NAME))
            FileOps.syncDirectory(dir)
        } catch (e: IOException) {
            // The item stays listed, with reason "unknown"; the bad content is out of the way, which is what matters.
        }
        FileOps.syncDirectory(root)
        return StorageResult.Success(describe(id, dir))
    }

    /** Every item, newest first. */
    suspend fun list(): List<QuarantineItem> = withContext(io) {
        val ids = root.list()?.filter(::isItemId).orEmpty()
        ids.map { describe(it, File(root, it)) }.sortedByDescending { it.quarantinedAtMillis }
    }

    /** The item with [id], or null if there is none. */
    suspend fun inspect(id: String): QuarantineItem? = withContext(io) {
        if (!isItemId(id)) return@withContext null
        val dir = File(root, id)
        if (FileOps.isDirectory(dir)) describe(id, dir) else null
    }

    /**
     * Puts the item with [id] back (WP-C06: "try again" after an app update, for example for a
     * [Rejection.VERSION_UNSUPPORTED] document): its file or folder becomes [destination] and its backup, if it has
     * one, `destination.bak`. Then the item is gone from the store. Pick a new name nothing else writes meanwhile
     * (such as a new `<uuid>` in the app's documents folder) on the same file system as the store; its parent folder is
     * created if needed, and nothing is ever overwritten.
     *
     * Returns [StorageError.NotFound] if there is no item [id] (or it is empty),
     * [Rejection.QUARANTINE_RESTORE_TARGET_EXISTS] if [destination] or its `.bak` exists,
     * [Rejection.QUARANTINE_RESTORE_UNSUPPORTED] if the item is not one file or folder with at most one backup, and
     * [StorageError.Io] if moving failed; then whatever was moved is moved back and the item stays.
     *
     * @throws IllegalArgumentException if [destination] is inside the quarantine folder (a programming error).
     */
    suspend fun restore(id: String, destination: File): StorageResult<Unit> = withContext(io) {
        restoreBlocking(id, destination)
    }

    private fun restoreBlocking(id: String, destination: File): StorageResult<Unit> {
        require(!isInside(destination, root)) { "destination inside the quarantine" }
        if (!isItemId(id)) return notFound()
        val dir = File(root, id)
        if (!FileOps.isDirectory(dir)) return notFound()
        val names = entryNames(dir)
        if (names.isEmpty()) return notFound()
        val records = readReason(File(dir, REASON_FILE_NAME))?.items.orEmpty()
        val backups = names.filter { name -> records.any { it.name == name && it.backup } }
        val mains = names - backups.toSet()
        // Without a reason file every entry counts as a main one, so an item of a file and its backup is refused then.
        if (mains.size > 1 || backups.size > 1) return rejected(Rejection.QUARANTINE_RESTORE_UNSUPPORTED)
        val backupTarget = AtomicFiles.backupOf(destination)
        if (FileOps.exists(destination) || FileOps.exists(backupTarget)) {
            return rejected(Rejection.QUARANTINE_RESTORE_TARGET_EXISTS)
        }
        val parent = destination.absoluteFile.parentFile
        try {
            parent?.let(FileOps::ensureDirectory)
        } catch (e: IOException) {
            return ioFailure()
        }
        val moves = mains.map { File(dir, it) to destination } + backups.map { File(dir, it) to backupTarget }
        val done = mutableListOf<Pair<File, File>>()
        for ((from, to) in moves) {
            try {
                FileOps.move(from, to)
                done += from to to
            } catch (e: IOException) {
                moveBack(done)
                return ioFailure()
            } catch (e: SecurityException) {
                moveBack(done)
                return ioFailure()
            }
        }
        parent?.let(FileOps::syncDirectory)
        FileOps.deleteRecursively(dir) // the reason file and the empty item folder
        FileOps.syncDirectory(root)
        return StorageResult.Success(Unit)
    }

    /** Undoes the [done] moves of a restore that failed half-way. Best effort: what cannot be moved back stays put. */
    private fun moveBack(done: List<Pair<File, File>>) {
        for ((from, to) in done.asReversed()) {
            try {
                FileOps.move(to, from)
            } catch (e: IOException) {
                // It stays at the destination; the item lists what is left.
            } catch (e: SecurityException) {
                // As above.
            }
        }
    }

    /** Deletes the item with [id]. True if it is gone afterwards. */
    suspend fun delete(id: String): Boolean = withContext(io) {
        if (!isItemId(id)) return@withContext false
        FileOps.deleteRecursively(File(root, id))
    }

    /** Deletes every item. Returns how many could be deleted. */
    suspend fun deleteAll(): Int = withContext(io) {
        root.list()?.filter(::isItemId).orEmpty().count { FileOps.deleteRecursively(File(root, it)) }
    }

    /** The `item-<n>` entries of an item folder, in moving order. */
    private fun entryNames(dir: File): List<String> =
        dir.list()
            ?.filter { it != REASON_FILE_NAME && ITEM_NAME.matches(it) }
            .orEmpty()
            .sortedBy { it.removePrefix("item-").toInt() }

    private fun describe(id: String, dir: File): QuarantineItem {
        val stored = readReason(File(dir, REASON_FILE_NAME))
        val names = entryNames(dir)
        val entries = names.map { name ->
            val file = File(dir, name)
            val (bytes, files) = FileOps.measure(file, MAX_FILES_COUNTED)
            val record = stored?.items?.firstOrNull { it.name == name }
            QuarantineEntry(
                name = name,
                isDirectory = FileOps.isDirectory(file),
                originalName = record?.original?.takeIf(::isKeptName) ?: ORIGINAL_NAME_NOT_KEPT,
                bytes = bytes,
                files = files,
            )
        }
        val reasonCode = stored?.reason?.takeIf { Rejection.fromCode(it) != null } ?: REASON_UNKNOWN
        return QuarantineItem(
            id = id,
            reason = Rejection.fromCode(reasonCode),
            reasonCode = reasonCode,
            origin = stored?.origin?.takeIf(::isOriginTag) ?: ORIGIN_UNKNOWN,
            quarantinedAtMillis = stored?.at ?: dir.lastModified(),
            entries = entries,
        )
    }

    private fun readReason(file: File): StoredReason? {
        val bytes = try {
            if (!FileOps.isRegularFile(file)) return null
            FileOps.readAtMost(file, MAX_REASON_BYTES)
        } catch (e: IOException) {
            null
        } ?: return null
        val text = decodeUtf8Strictly(bytes) ?: return null
        return try {
            StrictJson.decodeFromString(StoredReason.serializer(), text).takeIf { it.version == REASON_FORMAT_VERSION }
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: StackOverflowError) {
            null
        }
    }

    @Serializable
    private data class StoredReason(
        @SerialName("version") val version: Int,
        @SerialName("reason") val reason: String,
        @SerialName("origin") val origin: String,
        @SerialName("at") val at: Long,
        @SerialName("items") val items: List<StoredItem>,
    )

    @Serializable
    private data class StoredItem(
        @SerialName("name") val name: String,
        @SerialName("directory") val directory: Boolean,
        @SerialName("original") val original: String? = null,
        @SerialName("backup") val backup: Boolean = false,
    )

    companion object {
        /** The store's folder in `filesDir`. */
        const val DIRECTORY_NAME: String = "quarantine"

        /** The reason file in every item folder. */
        const val REASON_FILE_NAME: String = "reason.json"

        /** Origin tag: a versioned document (folder or ZIP). */
        const val ORIGIN_DOCUMENT: String = "document"

        /** Origin tag: a single file read through [AtomicFiles]. */
        const val ORIGIN_FILE: String = "file"

        /** Origin tag: an import (Photo Picker, a file the parent picked). */
        const val ORIGIN_IMPORT: String = "import"

        /** Stored when an origin tag is not valid. */
        const val ORIGIN_UNKNOWN: String = "unknown"

        /** [QuarantineItem.reasonCode] when the reason file is missing, damaged or from another version. */
        const val REASON_UNKNOWN: String = "unknown"

        /**
         * [QuarantineEntry.originalName] (and what `reason.json` stores) when the old name is not one that may be kept:
         * not a name this module generates and not UUID-style. Never a valid kept name, so it cannot be confused with one.
         */
        const val ORIGINAL_NAME_NOT_KEPT: String = "not-kept"

        private const val REASON_FORMAT_VERSION = 1
        private const val MAX_REASON_BYTES = 16 * 1024
        private const val MAX_FILES_COUNTED = 10_000
        private val ORIGIN = Regex("[a-z0-9][a-z0-9._-]{0,31}")
        private val ITEM_NAME = Regex("item-[0-9]{1,4}")
        private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
        private val UUID_FORM = Regex(UUID_PATTERN)

        /**
         * Old names that may be kept: the manifest names this module generates, and UUID-style names (a lower-case
         * UUID, optionally with one short extension), each optionally with `.bak`. No other name: those could have
         * been chosen by a person (a drawing's title) and are user content.
         */
        private val KEPT_NAME = Regex(
            "(" + Regex.escape(MANIFEST_NAME) + "|" + UUID_PATTERN + "([.][a-z0-9]{1,8})?)" +
                "(" + Regex.escape(AtomicFiles.BACKUP_SUFFIX) + ")?",
        )

        /** `DocumentFolders.MANIFEST_FILE_NAME` (this file does not depend on the document layer). */
        private const val MANIFEST_NAME = "manifest.json"

        private fun isOriginTag(value: String) = ORIGIN.matches(value)

        private fun isItemId(value: String) = UUID_FORM.matches(value)

        private fun isKeptName(value: String) = KEPT_NAME.matches(value)

        private fun keptName(value: String) = value.takeIf(::isKeptName) ?: ORIGINAL_NAME_NOT_KEPT

        private fun isInside(file: File, dir: File): Boolean =
            file.toPath().toAbsolutePath().normalize().startsWith(dir.toPath().toAbsolutePath().normalize())

        /**
         * The app's store in `filesDir/quarantine/`. Create one per process (a singleton in the app's composition root)
         * and pass `Dispatchers.IO` as [io].
         */
        fun create(context: Context, io: CoroutineDispatcher): QuarantineStore {
            val appContext = context.applicationContext
            return QuarantineStore(File(appContext.filesDir, DIRECTORY_NAME), io, System::currentTimeMillis)
        }
    }
}

/** One quarantined item, for the parent's diagnostics area. Holds no content: codes, generated names and sizes only. */
data class QuarantineItem(
    /** The item's id (a UUID), for [QuarantineStore.inspect], [QuarantineStore.restore] and [QuarantineStore.delete]. */
    val id: String,
    /** Why it was quarantined, or null if [reasonCode] is unknown to this app version. */
    val reason: Rejection?,
    /** The stored [Rejection.code], or [QuarantineStore.REASON_UNKNOWN]. */
    val reasonCode: String,
    /** Where it came from: [QuarantineStore.ORIGIN_DOCUMENT], [QuarantineStore.ORIGIN_FILE], … */
    val origin: String,
    /** When it was quarantined (wall clock, milliseconds since the epoch). */
    val quarantinedAtMillis: Long,
    /** The moved files and folders. */
    val entries: List<QuarantineEntry>,
) {
    /** Bytes in all entries. */
    val totalBytes: Long get() = entries.sumOf { it.bytes }
}

/** A file or folder in a [QuarantineItem]. */
data class QuarantineEntry(
    /** `item-<n>`: the name it has in the quarantine. */
    val name: String,
    val isDirectory: Boolean,
    /**
     * Its old name if that is one this module generates (`manifest.json`, `manifest.json.bak`) or a UUID-style name
     * (`<uuid>`, `<uuid>.cdpx`, `<uuid>.json.bak`, …); any other name is [QuarantineStore.ORIGINAL_NAME_NOT_KEPT].
     */
    val originalName: String,
    /** Its size; for a folder, the size of the files in it (up to 10 000 files are counted). */
    val bytes: Long,
    /** 1 for a file; for a folder, the number of files in it (up to 10 000). */
    val files: Int,
)
