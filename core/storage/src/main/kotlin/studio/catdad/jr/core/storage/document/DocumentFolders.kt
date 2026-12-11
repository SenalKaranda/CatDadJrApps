package studio.catdad.jr.core.storage.document

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.FileOps
import studio.catdad.jr.core.storage.QuarantineItem
import studio.catdad.jr.core.storage.QuarantineStore
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.notFound
import studio.catdad.jr.core.storage.rejected
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Folder-form documents (00 §8.2): a per-document folder such as `filesDir/creations/<uuid>/` of atomically written
 * files (SketchPad's working bundle), with `manifest.json` (and its `.bak`) in it.
 *
 * [readManifest] checks the manifest with the `.bak` fallback of [AtomicFiles]. If neither is usable, or the version
 * is an unknown major, the **whole folder** is quarantined: a bundle with a broken manifest is not a document. That
 * happens under the manifest's lock (no read or write of it runs meanwhile) and never to a folder that holds other
 * documents (a sub-folder with its own `manifest.json`): then only the bad manifest files are quarantined. A folder
 * with no manifest at all is [Rejection.MANIFEST_MISSING] and nothing is moved: it may be a bundle that is still being
 * created, or not a document folder at all.
 *
 * The app writes its payload files with [AtomicFiles] itself and opens them only through [resolve], which accepts only
 * plain relative names that stay inside the folder (names read from the app's own JSON are untrusted too).
 */
class DocumentFolders(
    private val atomicFiles: AtomicFiles,
    private val quarantine: QuarantineStore,
    private val io: CoroutineDispatcher,
) {

    /** Reads and checks `folder/manifest.json` for [format]; see the class comment. */
    suspend fun readManifest(folder: File, format: DocumentFormat): StorageResult<OpenedManifest> {
        val isFolder = withContext(io) { FileOps.isDirectory(folder) }
        if (!isFolder) return notFound()
        val result = atomicFiles.read(
            file = File(folder, MANIFEST_FILE_NAME),
            origin = QuarantineStore.ORIGIN_DOCUMENT,
            parse = { file -> parse(file, format) },
            terminal = { it == Rejection.VERSION_UNSUPPORTED },
            // Runs under the manifest's lock.
            unreadable = { reason, badFiles -> giveUp(folder, reason, badFiles) },
        )
        // No manifest and no backup: never finished, or not a document folder at all. Nothing is moved.
        if (result is StorageResult.Failure && result.error == StorageError.NotFound) {
            return rejected(Rejection.MANIFEST_MISSING)
        }
        return result
    }

    /**
     * Writes `folder/manifest.json` atomically (the previous good one stays as `.bak`). [extra] holds the format's own
     * manifest fields. The new file is re-read and checked before it replaces the old one.
     */
    suspend fun writeManifest(
        folder: File,
        format: DocumentFormat,
        manifest: DocumentManifest,
        extra: JsonObject = JsonObject(emptyMap()),
    ): StorageResult<Unit> {
        val bytes = format.encodeManifest(manifest, extra)
        return atomicFiles.write(
            file = File(folder, MANIFEST_FILE_NAME),
            verify = { written -> parse(written, format) is StorageResult.Success },
        ) { out -> out.write(bytes) }
    }

    /**
     * Moves the whole [folder] to the quarantine (for problems the app finds in the payload), under its manifest's
     * lock. A folder that holds other documents (a sub-folder with its own `manifest.json`) is never moved:
     * [Rejection.FOLDER_HOLDS_DOCUMENTS], and nothing changes.
     */
    suspend fun quarantine(folder: File, reason: Rejection): StorageResult<QuarantineItem> =
        atomicFiles.withLock(File(folder, MANIFEST_FILE_NAME)) {
            if (holdsDocuments(folder)) {
                rejected(Rejection.FOLDER_HOLDS_DOCUMENTS)
            } else {
                quarantine.quarantineBlocking(reason, QuarantineStore.ORIGIN_DOCUMENT, listOf(folder))
            }
        }

    /**
     * The file at [relativePath] inside [folder], or null if the path is not a plain relative path: 1–4 `/`-separated
     * segments of `A-Z a-z 0-9 . _ -` that start with a letter or digit and do not end with a dot, and the result,
     * symlinks resolved, stays inside the folder (a dangling symlink on the way is refused too). Blocks (it resolves
     * real paths): call it on an IO dispatcher.
     */
    fun resolve(folder: File, relativePath: String): File? {
        if (relativePath.length > MAX_RELATIVE_PATH) return null
        val segments = relativePath.split('/')
        if (segments.size > MAX_DEPTH || !segments.all { SEGMENT.matches(it) && !it.endsWith(".") }) return null
        val file = File(folder, segments.joinToString(File.separator))
        return try {
            val base = realPath(folder.toPath())
            val target = realPath(file.toPath())
            if (target != base && target.startsWith(base)) file else null
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            null
        }
    }

    /**
     * [path] with every symlink resolved: the real path of its deepest existing part (`toRealPath`, which follows
     * links on every platform and fails on a dangling one) plus the names that do not exist yet.
     */
    private fun realPath(path: Path): Path {
        var existing = path.toAbsolutePath().normalize()
        val missing = ArrayDeque<Path>()
        while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            missing.addFirst(existing.fileName ?: throw IOException())
            existing = existing.parent ?: throw IOException()
        }
        return missing.fold(existing.toRealPath()) { real, name -> real.resolve(name) }
    }

    private fun parse(file: File, format: DocumentFormat): StorageResult<OpenedManifest> {
        val bytes = FileOps.readAtMost(file, format.maxManifestBytes) ?: return rejected(Rejection.MANIFEST_TOO_LARGE)
        return format.parseManifest(bytes)
    }

    /**
     * Neither manifest is usable (called under the manifest's lock): the whole folder goes to the quarantine, unless it
     * holds other documents; then only [badFiles] (the broken manifest and backup) go.
     */
    private fun giveUp(folder: File, reason: Rejection, badFiles: List<File>): StorageResult<OpenedManifest> {
        val items = if (holdsDocuments(folder)) badFiles else listOf(folder)
        return when (val moved = quarantine.quarantineBlocking(reason, QuarantineStore.ORIGIN_DOCUMENT, items)) {
            is StorageResult.Success -> StorageResult.Failure(StorageError.Quarantined(reason, moved.value.id))
            is StorageResult.Failure -> rejected(reason)
        }
    }

    /**
     * True if a folder below [folder] has a manifest (or its backup) of its own, or if that cannot be ruled out: the
     * walk does not follow symlinks and gives up (answering true) past [MAX_SCAN_ENTRIES] entries or on an error.
     */
    private fun holdsDocuments(folder: File): Boolean {
        val root = folder.toPath()
        var found = false
        var seen = 0
        return try {
            Files.walkFileTree(
                root,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult = next()

                    override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                        val name = path.fileName?.toString()
                        if (path.parent != root && (name == MANIFEST_FILE_NAME || name == MANIFEST_BACKUP_NAME)) {
                            found = true
                            return FileVisitResult.TERMINATE
                        }
                        return next()
                    }

                    override fun visitFileFailed(path: Path, exc: IOException): FileVisitResult {
                        found = true
                        return FileVisitResult.TERMINATE
                    }

                    private fun next(): FileVisitResult {
                        if (++seen > MAX_SCAN_ENTRIES) {
                            found = true
                            return FileVisitResult.TERMINATE
                        }
                        return FileVisitResult.CONTINUE
                    }
                },
            )
            found
        } catch (e: IOException) {
            true
        } catch (e: SecurityException) {
            true
        }
    }

    companion object {
        /** The manifest's file name in a document folder. */
        const val MANIFEST_FILE_NAME: String = "manifest.json"

        private val MANIFEST_BACKUP_NAME = MANIFEST_FILE_NAME + AtomicFiles.BACKUP_SUFFIX
        private const val MAX_DEPTH = 4
        private const val MAX_RELATIVE_PATH = 512
        private const val MAX_SCAN_ENTRIES = 10_000
        private val SEGMENT = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
    }
}
