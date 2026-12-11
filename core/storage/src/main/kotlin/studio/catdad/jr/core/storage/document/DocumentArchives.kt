package studio.catdad.jr.core.storage.document

import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.QuarantineItem
import studio.catdad.jr.core.storage.QuarantineStore
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.rejected
import studio.catdad.jr.core.storage.zip.SafeZipArchive
import studio.catdad.jr.core.storage.zip.UnknownEntries
import studio.catdad.jr.core.storage.zip.ZipEntryAllowlist
import studio.catdad.jr.core.storage.zip.ZipLimits
import studio.catdad.jr.core.storage.zip.ZipWriter
import java.io.Closeable
import java.io.File

/**
 * Where a ZIP document keeps its manifest and which payload entries it may have (the format's spec).
 * The manifest entry is always allowed, under the key [MANIFEST_KEY]; [allowlist] maps the payload entries and must not
 * use that key.
 */
class ArchiveLayout(
    /** The manifest's entry name: `manifest.json` (PixelPad `.cdpx`) or `catdad/manifest.json` (SketchPad `.ora`). */
    val manifestEntry: String = DEFAULT_MANIFEST_ENTRY,
    val allowlist: ZipEntryAllowlist,
    val limits: ZipLimits = ZipLimits(),
    val unknownEntries: UnknownEntries = UnknownEntries.REJECT,
) {
    internal val combined = ZipEntryAllowlist { name -> if (name == manifestEntry) MANIFEST_KEY else allowlist.keyFor(name) }

    companion object {
        const val DEFAULT_MANIFEST_ENTRY: String = "manifest.json"

        /** The key of the manifest entry in [OpenedDocument.archive]. */
        const val MANIFEST_KEY: String = "manifest.json"
    }
}

/** An open ZIP document: its checked manifest and the checked archive. Close it when done. */
class OpenedDocument internal constructor(
    val manifest: OpenedManifest,
    /** Read the payload with the allowlist keys; every read is capped and checked (see [SafeZipArchive]). */
    val archive: SafeZipArchive,
) : Closeable {
    override fun close() = archive.close()
}

/**
 * ZIP-form documents (00 §8.2): PixelPad's `.cdpx` working files and every app's interchange files. Opening checks the
 * whole container ([SafeZipArchive]) and the manifest ([DocumentFormat.parseManifest]), with the `.bak` fallback of
 * [AtomicFiles]: a bad document falls back to its previous good version, and when neither is usable both are
 * quarantined (`filesDir/quarantine/<uuid>/` with a reason file) and the result is [StorageError.Quarantined]. An
 * unknown major version is never answered with the `.bak`: both files go to the quarantine together.
 *
 * Writing is atomic with a verified `.bak` ([AtomicFiles.write]); verification reopens the new file with the same
 * checks and reads its manifest.
 *
 * Problems the app finds later in the payload (a layer PNG that does not decode) are reported with [quarantine] after
 * the document is closed.
 */
class DocumentArchives(
    private val atomicFiles: AtomicFiles,
    private val quarantine: QuarantineStore,
) {

    /** Opens [file] as a [format] document laid out as [layout]. The caller closes a successful result. */
    suspend fun open(file: File, format: DocumentFormat, layout: ArchiveLayout): StorageResult<OpenedDocument> =
        atomicFiles.read(
            file = file,
            origin = QuarantineStore.ORIGIN_DOCUMENT,
            parse = { openChecked(it, format, layout) },
            terminal = { it == Rejection.VERSION_UNSUPPORTED },
            unreadable = null,
        )

    /**
     * Writes [file] atomically, keeping the previous good version as `.bak` unless [keepBackup] is false. [entries]
     * adds every entry, the manifest included (`zip.addBytes(layout.manifestEntry, format.encodeManifest(...))`), in
     * the order the format needs (an OpenRaster `mimetype` first). The new file must pass [open]'s checks before it
     * replaces the old one; otherwise the result is [Rejection.WRITE_NOT_VERIFIED].
     */
    suspend fun write(
        file: File,
        format: DocumentFormat,
        layout: ArchiveLayout,
        keepBackup: Boolean = true,
        entries: (ZipWriter) -> Unit,
    ): StorageResult<Unit> = atomicFiles.write(
        file = file,
        keepBackup = keepBackup,
        verify = { written -> openChecked(written, format, layout).also { (it as? StorageResult.Success)?.value?.close() } is StorageResult.Success },
    ) { out ->
        val zip = ZipWriter(out.channel)
        entries(zip)
        zip.finish()
    }

    /**
     * Moves [file] and its `.bak` to the quarantine (for problems found in the payload), under the file's lock so that
     * no read or write of it runs meanwhile. Close the document first.
     */
    suspend fun quarantine(file: File, reason: Rejection): StorageResult<QuarantineItem> = atomicFiles.withLock(file) {
        quarantine.quarantineBlocking(reason, QuarantineStore.ORIGIN_DOCUMENT, listOf(file, AtomicFiles.backupOf(file)))
    }

    private fun openChecked(file: File, format: DocumentFormat, layout: ArchiveLayout): StorageResult<OpenedDocument> {
        val archive = when (val opened = SafeZipArchive.open(file, layout.combined, layout.limits, layout.unknownEntries)) {
            is StorageResult.Success -> opened.value
            is StorageResult.Failure -> return opened
        }
        var keep = false
        try {
            if (ArchiveLayout.MANIFEST_KEY !in archive) return rejected(Rejection.MANIFEST_MISSING)
            val bytes = when (val read = archive.readBytes(ArchiveLayout.MANIFEST_KEY, format.maxManifestBytes)) {
                is StorageResult.Success -> read.value
                is StorageResult.Failure -> {
                    val error = read.error
                    return if (error is StorageError.Rejected && error.reason == Rejection.ZIP_ENTRY_TOO_LARGE) {
                        rejected(Rejection.MANIFEST_TOO_LARGE)
                    } else {
                        read
                    }
                }
            }
            return when (val manifest = format.parseManifest(bytes)) {
                is StorageResult.Success -> {
                    keep = true
                    StorageResult.Success(OpenedDocument(manifest.value, archive))
                }
                is StorageResult.Failure -> manifest
            }
        } finally {
            if (!keep) archive.close()
        }
    }
}
