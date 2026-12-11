package studio.catdad.jr.core.storage

/**
 * The outcome of every operation in this module (00-shared-platform §4: every decode and parse path returns a typed
 * result, and nothing throws on user content).
 *
 * A [Failure] says what happened in [StorageError]: nothing there ([StorageError.NotFound]), a transient disk or
 * resolver problem ([StorageError.Io]), input that broke a rule ([StorageError.Rejected]), bad content that was moved
 * to the quarantine store ([StorageError.Quarantined]), or a parent gate that said no ([StorageError.Denied]).
 * Kid-facing UI shows the same friendly "couldn't open this one" card for every failure; the parent's diagnostics area
 * shows [Rejection.code] and the quarantine items.
 */
sealed interface StorageResult<out T> {

    /** It worked. */
    data class Success<out T>(val value: T) : StorageResult<T>

    /** It did not work; [error] says why, without any content. */
    data class Failure(val error: StorageError) : StorageResult<Nothing>
}

/** Why an operation failed. Never carries user content: only codes and generated ids. */
sealed interface StorageError {

    /** Nothing is stored there: no file, no backup, no entry. */
    data object NotFound : StorageError

    /**
     * Reading or writing failed (disk full, file busy, resolver gone). Nothing was judged and nothing was moved, so
     * trying again later may work.
     */
    data object Io : StorageError

    /** The input broke a rule (00 §8.3) and was refused. Nothing was changed. */
    data class Rejected(val reason: Rejection) : StorageError

    /** The content was bad and has been moved to the quarantine store as the item with id [itemId]. */
    data class Quarantined(val reason: Rejection, val itemId: String) : StorageError

    /**
     * A parent gate said no (the [studio.catdad.jr.core.storage.importer.ImportGate] of a photo import). Nothing was
     * opened, read or written.
     */
    data object Denied : StorageError
}

/**
 * Why untrusted input (or a request about stored content) was refused. [code] is stable and content-free: it is what
 * diagnostics and quarantine reason files store.
 */
enum class Rejection(val code: String) {
    // ZIP containers (00 §8.3).
    /** Not a ZIP file (no end-of-central-directory record). */
    ZIP_NOT_ZIP("zip.not-zip"),

    /** A ZIP file that ends too early. */
    ZIP_TRUNCATED("zip.truncated"),

    /** A ZIP feature this reader never accepts: ZIP64, multiple disks, encryption, data descriptors, other methods. */
    ZIP_UNSUPPORTED("zip.unsupported"),

    /** The archive file is larger than [studio.catdad.jr.core.storage.zip.ZipLimits.maxArchiveBytes]. */
    ZIP_ARCHIVE_TOO_LARGE("zip.archive-too-large"),

    /** More entries than [studio.catdad.jr.core.storage.zip.ZipLimits.maxEntries]. */
    ZIP_TOO_MANY_ENTRIES("zip.too-many-entries"),

    /** An entry name that could escape a folder or confuse a file system: absolute, `..`, `\`, drive letter, NUL. */
    ZIP_ENTRY_NAME("zip.entry-name"),

    /** Two entries with the same name (ignoring case), or a name that is both a file and a folder. */
    ZIP_DUPLICATE_ENTRY("zip.duplicate-entry"),

    /** A symlink, device, pipe or socket entry. */
    ZIP_SPECIAL_ENTRY("zip.special-entry"),

    /** The central directory and a local header disagree. */
    ZIP_HEADER_MISMATCH("zip.header-mismatch"),

    /** Entries overlap, leave gaps, or there is data before, between or after them. */
    ZIP_LAYOUT("zip.layout"),

    /** An entry is larger than its cap. */
    ZIP_ENTRY_TOO_LARGE("zip.entry-too-large"),

    /** The entries together are larger than the total cap. */
    ZIP_TOTAL_TOO_LARGE("zip.total-too-large"),

    /** An entry inflates more than the compression-ratio cap allows. */
    ZIP_COMPRESSION_RATIO("zip.compression-ratio"),

    /** An entry inflates to a size other than its header says (a header-size lie). */
    ZIP_SIZE_MISMATCH("zip.size-mismatch"),

    /** An entry's CRC-32 is wrong. */
    ZIP_CRC_MISMATCH("zip.crc-mismatch"),

    /** An entry's compressed data is broken. */
    ZIP_CORRUPT_DATA("zip.corrupt-data"),

    /** An entry the format does not have (not in the caller's allowlist). */
    ZIP_UNEXPECTED_ENTRY("zip.unexpected-entry"),

    /** An entry the format needs is not there. */
    ZIP_MISSING_ENTRY("zip.missing-entry"),

    // Versioned documents (00 §8.2).
    /** No `manifest.json`. */
    MANIFEST_MISSING("document.manifest-missing"),

    /**
     * `manifest.json` is not valid: not UTF-8, not JSON, a key that appears twice in one object, a field missing, of
     * the wrong type or out of range.
     */
    MANIFEST_INVALID("document.manifest-invalid"),

    /** `manifest.json` is larger than the format's cap. */
    MANIFEST_TOO_LARGE("document.manifest-too-large"),

    /** The manifest's `format` is not this app's `catdad.<app>`. */
    FORMAT_MISMATCH("document.format-mismatch"),

    /** Written by a newer app version that this one cannot read (`minReaderVersion` above what it supports). */
    VERSION_UNSUPPORTED("document.version-unsupported"),

    /** A forward migration failed. */
    MIGRATION_FAILED("document.migration-failed"),

    /**
     * The folder holds other documents (a sub-folder with its own `manifest.json`), so it is never moved to the
     * quarantine as a whole. Nothing was moved.
     */
    FOLDER_HOLDS_DOCUMENTS("document.folder-holds-documents"),

    // The quarantine store.
    /** Something already exists where a quarantined item would be restored (or at its `.bak`). Nothing was moved. */
    QUARANTINE_RESTORE_TARGET_EXISTS("quarantine.restore-target-exists"),

    /**
     * The quarantined item is not one file or folder with at most one backup (or its reason file is gone and it holds
     * more than one entry), so there is no single place to put it back. Nothing was moved.
     */
    QUARANTINE_RESTORE_UNSUPPORTED("quarantine.restore-unsupported"),

    // Files.
    /** A file's content did not pass its reader's checks. */
    FILE_CORRUPT("file.corrupt"),

    /** A new version of a file did not pass its check after writing, so it was not used. */
    WRITE_NOT_VERIFIED("file.write-not-verified"),

    // Images (00 §8.3).
    /** The image file is larger than the source cap (100 MB by default). */
    IMAGE_SOURCE_TOO_LARGE("image.source-too-large"),

    /** The image header says it is wider or taller than the cap (4096 by default). */
    IMAGE_TOO_LARGE("image.too-large"),

    /** Not one of the image formats that are allowed. */
    IMAGE_UNSUPPORTED("image.unsupported-format"),

    /** The image data ends too early. */
    IMAGE_TRUNCATED("image.truncated"),

    /** The image data is broken. */
    IMAGE_CORRUPT("image.corrupt"),

    /** Encoding an image failed, or the encoder's output was not a complete PNG. */
    IMAGE_ENCODE_FAILED("image.encode-failed"),

    // Imports (00 §8.7).
    /** The picked item is not a `content://` URI; a `file://`, `android.resource://` or any other URI is never opened. */
    IMPORT_URI_SCHEME("import.uri-scheme"),
    ;

    companion object {
        /** The rejection with [code], or null for a code this version does not know. */
        fun fromCode(code: String): Rejection? = entries.firstOrNull { it.code == code }
    }
}

/** The value of a [StorageResult.Success], or null. */
fun <T> StorageResult<T>.getOrNull(): T? = (this as? StorageResult.Success)?.value

/** The error of a [StorageResult.Failure], or null. */
fun StorageResult<*>.errorOrNull(): StorageError? = (this as? StorageResult.Failure)?.error

/** Maps the value of a [StorageResult.Success]; a failure stays as it is. */
inline fun <T, R> StorageResult<T>.map(transform: (T) -> R): StorageResult<R> = when (this) {
    is StorageResult.Success -> StorageResult.Success(transform(value))
    is StorageResult.Failure -> this
}

/** Chains another operation after a [StorageResult.Success]; a failure stays as it is. */
inline fun <T, R> StorageResult<T>.flatMap(transform: (T) -> StorageResult<R>): StorageResult<R> = when (this) {
    is StorageResult.Success -> transform(value)
    is StorageResult.Failure -> this
}

/** The rejection behind a [StorageError.Rejected] or [StorageError.Quarantined], or null. */
val StorageError.rejection: Rejection?
    get() = when (this) {
        is StorageError.Rejected -> reason
        is StorageError.Quarantined -> reason
        StorageError.Io, StorageError.NotFound, StorageError.Denied -> null
    }

internal fun <T> rejected(reason: Rejection): StorageResult<T> = StorageResult.Failure(StorageError.Rejected(reason))

internal fun <T> ioFailure(): StorageResult<T> = StorageResult.Failure(StorageError.Io)

internal fun <T> notFound(): StorageResult<T> = StorageResult.Failure(StorageError.NotFound)

internal fun <T> denied(): StorageResult<T> = StorageResult.Failure(StorageError.Denied)
