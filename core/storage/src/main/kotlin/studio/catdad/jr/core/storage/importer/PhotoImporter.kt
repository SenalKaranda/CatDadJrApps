package studio.catdad.jr.core.storage.importer

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.storage.FileOps
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.SafeNames
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.denied
import studio.catdad.jr.core.storage.image.DecodeOptions
import studio.catdad.jr.core.storage.image.DecodedImage
import studio.catdad.jr.core.storage.image.ImageLimits
import studio.catdad.jr.core.storage.image.SafeImageDecoder
import studio.catdad.jr.core.storage.ioFailure
import studio.catdad.jr.core.storage.notFound
import studio.catdad.jr.core.storage.rejected
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/**
 * The parent gate in front of every photo import (00 §6.5, §8.7, §9.4). `:core:parental` (WP-C02) provides the
 * implementation: it shows the PIN gate unless the parent allowed imports without it, and returns true only if the
 * import may go ahead. It is asked before the picker opens ([PhotoPicker.request]) and again before any byte of the
 * picked item is read ([PhotoImporter.importTo], [PhotoImporter.decode]); an implementation may count an approval it
 * gave moments ago for the same import, so the parent is not asked twice.
 */
fun interface ImportGate {
    suspend fun approve(): Boolean
}

/**
 * The system Photo Picker (00 §8.7): `PickVisualMedia` for images only, which needs no `READ_MEDIA_*` permission and
 * gives a one-time read grant for the picked item.
 *
 * In Compose: `val pick = rememberLauncherForActivityResult(PhotoPicker.contract()) { uri -> uri?.let(viewModel::import) }`,
 * then, in a coroutine, `PhotoPicker.request(gate).getOrNull()?.let(pick::launch)`. Hand the URI to [PhotoImporter] at
 * once and do not keep it.
 *
 * **Feature gate:** the import button exists only while `common.import_photos` is on (`CommonFeatures.ImportPhotos`).
 * **Parent gate:** pass WP-C02's [ImportGate].
 */
object PhotoPicker {
    /** The Activity Result contract. */
    fun contract(): ActivityResultContracts.PickVisualMedia = ActivityResultContracts.PickVisualMedia()

    /**
     * Asks [gate], then returns the picker request (images only), or [StorageError.Denied] if the gate said no: then
     * do not open the picker.
     */
    suspend fun request(gate: ImportGate): StorageResult<PickVisualMediaRequest> {
        if (!gate.approve()) return denied()
        return StorageResult.Success(
            PickVisualMediaRequest.Builder().setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly).build(),
        )
    }
}

/** How an imported image is stored. */
sealed class ImportFormat(internal val extension: String) {
    /** Lossless PNG (drawings, pixel art sources). */
    data object Png : ImportFormat("png")

    /** Lossy WebP at [quality] 0–100 (photos; NotePad uses 85). */
    data class WebpLossy(val quality: Int) : ImportFormat("webp") {
        init {
            require(quality in 0..100) { "quality out of range" }
        }
    }

    /** Lossless WebP. */
    data object WebpLossless : ImportFormat("webp")
}

/** An imported image in app storage. */
data class ImportedImage(val file: File, val width: Int, val height: Int)

/**
 * Copies a picked image into app storage right away (00 §8.7), through the hardened decoder (00 §8.3).
 *
 * The picked content is copied to a private spool file (counting bytes, so [ImageLimits.maxSourceBytes] holds
 * whatever the provider claims), decoded with [SafeImageDecoder] (header caps before allocation, downscaled to
 * [DecodeOptions.maxLongEdge] and [ImageLimits.maxDecodedPixels]), re-encoded, and written atomically under a
 * generated name (`<uuid>.png` or `.webp`). Re-encoding drops EXIF and every other piece of metadata. The provider's
 * file name and MIME type are never read, the URI is never stored, and the grant is never made persistable. The spool
 * file is deleted in every case.
 *
 * Before anything is opened, the URI must be a `content://` URI (else [Rejection.IMPORT_URI_SCHEME]: a `file://` or
 * `android.resource://` URI could point at the app's own private files), and the [ImportGate] must approve (else
 * [StorageError.Denied]).
 */
class PhotoImporter internal constructor(
    private val resolver: ContentResolver,
    private val spoolDir: File,
    private val io: CoroutineDispatcher,
    private val compute: CoroutineDispatcher,
    private val decoder: SafeImageDecoder,
) {
    private val spoolCleanup = Mutex()
    private var spoolCleaned = false

    /**
     * Imports the image at [uri] into [directory] (created if missing) as [format], if [gate] approves. Returns the new
     * file and its size in pixels.
     */
    suspend fun importTo(
        uri: Uri,
        directory: File,
        gate: ImportGate,
        format: ImportFormat = ImportFormat.Png,
        limits: ImageLimits = ImageLimits(),
        options: DecodeOptions = DecodeOptions(),
    ): StorageResult<ImportedImage> {
        val image = when (val decoded = decode(uri, gate, limits, options.copy(needPixels = true))) {
            is StorageResult.Success -> decoded.value
            is StorageResult.Failure -> return decoded
        }
        val bitmap = image.bitmap
        val width = bitmap.width
        val height = bitmap.height
        val encoded = try {
            withContext(compute) {
                val out = ByteArrayOutputStream()
                if (bitmap.compress(compressFormat(format), quality(format), out)) out.toByteArray() else null
            }
        } finally {
            bitmap.recycle()
        } ?: return rejected(Rejection.IMAGE_ENCODE_FAILED)
        return withContext(io) {
            val target = File(directory, "${UUID.randomUUID()}.${format.extension}")
            try {
                val temp = FileOps.writeTemp(target) { out -> out.write(encoded) }
                try {
                    FileOps.moveAtomically(temp, target)
                } finally {
                    if (FileOps.exists(temp)) temp.delete()
                }
                FileOps.syncDirectory(directory)
                StorageResult.Success(ImportedImage(target, width, height))
            } catch (e: IOException) {
                ioFailure()
            }
        }
    }

    /**
     * Decodes the image at [uri] into memory (for callers that process pixels themselves, such as PixelPad's photo
     * pixelate), if [gate] approves. The caller owns the bitmap.
     */
    suspend fun decode(
        uri: Uri,
        gate: ImportGate,
        limits: ImageLimits = ImageLimits(),
        options: DecodeOptions = DecodeOptions(),
    ): StorageResult<DecodedImage> {
        // Nothing is opened for any other scheme: ContentResolver would open file:// and android.resource:// itself.
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return rejected(Rejection.IMPORT_URI_SCHEME)
        if (!gate.approve()) return denied()
        cleanSpoolOnce()
        val spool = File(spoolDir, "${SafeNames.randomHex(16)}.spool")
        try {
            when (val copied = withContext(io) { spool(uri, spool, limits.maxSourceBytes) }) {
                is StorageResult.Success -> Unit
                is StorageResult.Failure -> return copied
            }
            return withContext(compute) { decoder.decodeBlocking(spool, limits, options) }
        } finally {
            withContext(NonCancellable + io) { spool.delete() }
        }
    }

    /**
     * Copies the picked content into [target], stopping as soon as it is larger than [maxBytes]. The provider is
     * another process: whatever it throws becomes a typed error (00 §4), never a crash.
     */
    private fun spool(uri: Uri, target: File, maxBytes: Long): StorageResult<Unit> {
        val input: InputStream = try {
            resolver.openInputStream(uri)
        } catch (e: FileNotFoundException) {
            null
        } catch (e: RuntimeException) {
            null // SecurityException (the grant is gone), IllegalArgumentException / IllegalStateException (bad URI, dead provider)
        } ?: return notFound()
        try {
            FileOps.ensureDirectory(spoolDir)
            var total = 0L
            input.use { source ->
                target.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) return rejected(Rejection.IMAGE_SOURCE_TOO_LARGE)
                        out.write(buffer, 0, n)
                    }
                }
            }
            return StorageResult.Success(Unit)
        } catch (e: IOException) {
            return ioFailure()
        } catch (e: SecurityException) {
            return notFound()
        } catch (e: RuntimeException) {
            return ioFailure() // the provider failed while streaming
        }
    }

    /** Spool files left by a process that died during an import. */
    private suspend fun cleanSpoolOnce() {
        spoolCleanup.withLock {
            if (spoolCleaned) return
            withContext(io) { spoolDir.list()?.forEach { File(spoolDir, it).delete() } }
            spoolCleaned = true
        }
    }

    private fun compressFormat(format: ImportFormat): Bitmap.CompressFormat = when (format) {
        ImportFormat.Png -> Bitmap.CompressFormat.PNG
        is ImportFormat.WebpLossy -> Bitmap.CompressFormat.WEBP_LOSSY
        ImportFormat.WebpLossless -> Bitmap.CompressFormat.WEBP_LOSSLESS
    }

    private fun quality(format: ImportFormat): Int = when (format) {
        is ImportFormat.WebpLossy -> format.quality
        ImportFormat.Png, ImportFormat.WebpLossless -> 100
    }

    companion object {
        /** The spool folder in `cacheDir` (never exposed by the FileProvider, which only exposes `share/`). */
        const val SPOOL_DIRECTORY_NAME: String = "import"

        /**
         * The app's importer. Create one per process; pass `Dispatchers.IO` as [io] and `Dispatchers.Default` as
         * [compute] (decoding and encoding).
         */
        fun create(context: Context, io: CoroutineDispatcher, compute: CoroutineDispatcher): PhotoImporter {
            val appContext = context.applicationContext
            return PhotoImporter(
                resolver = appContext.contentResolver,
                spoolDir = File(appContext.cacheDir, SPOOL_DIRECTORY_NAME),
                io = io,
                compute = compute,
                decoder = SafeImageDecoder(compute),
            )
        }
    }
}
