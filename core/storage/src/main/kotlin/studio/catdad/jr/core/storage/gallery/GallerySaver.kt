package studio.catdad.jr.core.storage.gallery

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.SafeNames
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.ioFailure
import studio.catdad.jr.core.storage.rejected
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.time.Clock

/**
 * "Save to Photos" (00 §8.5): inserts a PNG into the shared Pictures collection through MediaStore, which needs no
 * storage permission.
 *
 * The row is inserted at `Pictures/CatDad <App>/` with `IS_PENDING = 1`, the PNG is written, then `IS_PENDING` is set
 * to 0 so the image appears. If anything fails, the pending row is deleted. The file name is
 * `<App>_<yyyyMMdd_HHmmss>.png` (local time); the only other columns are the MIME type, the folder and `DATE_TAKEN`
 * (now). The PNG passes through [PngMetadataFilter], so no EXIF (and so no location), text or time chunk reaches the
 * gallery, whatever the encoder wrote.
 *
 * **Feature gate:** callers show "Save to Photos" only while `common.save_to_gallery` is on
 * (`CommonFeatures.SaveToGallery` in `:core:features`) and check it again before calling; this class does not know
 * about features.
 */
class GallerySaver internal constructor(
    private val resolver: ContentResolver,
    private val appName: String,
    private val io: CoroutineDispatcher,
    private val clock: Clock,
    private val collection: Uri,
) {
    init {
        require(SafeNames.isAppName(appName)) { "invalid app name" }
    }

    /** `Pictures/CatDad <App>/`. */
    val relativePath: String = "${Environment.DIRECTORY_PICTURES}/CatDad $appName/"

    /** Saves [bitmap] as a PNG. Returns the new image's content URI. */
    suspend fun savePng(bitmap: Bitmap): StorageResult<Uri> = savePng { out ->
        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException()
    }

    /**
     * Saves the PNG that [encode] writes (for example PixelPad's own `PngWriter` or an APNG). Its output must be a
     * complete PNG; anything else is [Rejection.IMAGE_ENCODE_FAILED]. An [IOException] from [encode] is
     * [studio.catdad.jr.core.storage.StorageError.Io]; other exceptions propagate after the pending row is deleted.
     */
    suspend fun savePng(encode: (OutputStream) -> Unit): StorageResult<Uri> = withContext(io) {
        val now = clock.instant()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, SafeNames.timestamped(appName, now, clock.zone, "png"))
            put(MediaStore.MediaColumns.MIME_TYPE, MIME_PNG)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.DATE_TAKEN, now.toEpochMilli())
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(collection, values)
        } catch (e: RuntimeException) {
            null
        } ?: return@withContext ioFailure()
        var published = false
        try {
            val result = write(uri, encode)
            if (result is StorageResult.Success) published = true
            result
        } finally {
            if (!published) deletePending(uri)
        }
    }

    private fun write(uri: Uri, encode: (OutputStream) -> Unit): StorageResult<Uri> {
        val stream = try {
            resolver.openOutputStream(uri, "w")
        } catch (e: IOException) {
            null
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalStateException) {
            null // the media provider went away
        } ?: return ioFailure()
        try {
            stream.use { raw ->
                val buffered = BufferedOutputStream(raw)
                val filter = PngMetadataFilter(buffered)
                encode(filter)
                filter.finish()
                buffered.flush()
            }
        } catch (e: PngMetadataFilter.NotAPngException) {
            return rejected(Rejection.IMAGE_ENCODE_FAILED)
        } catch (e: IOException) {
            return ioFailure()
        }
        val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        val updated = try {
            resolver.update(uri, published, null, null)
        } catch (e: RuntimeException) {
            0
        }
        return if (updated > 0) StorageResult.Success(uri) else ioFailure()
    }

    private fun deletePending(uri: Uri) {
        try {
            resolver.delete(uri, null, null)
        } catch (e: RuntimeException) {
            // MediaStore removes abandoned pending items itself after a while.
        }
    }

    companion object {
        private const val MIME_PNG = "image/png"

        /**
         * The saver for app [appName] (letters and digits, e.g. `SketchPad`): images go to `Pictures/CatDad <appName>/`.
         * Pass `Dispatchers.IO` as [io]; PNG encoding streams straight into MediaStore on it.
         */
        fun create(context: Context, appName: String, io: CoroutineDispatcher, clock: Clock = Clock.systemDefaultZone()): GallerySaver =
            GallerySaver(
                resolver = context.applicationContext.contentResolver,
                appName = appName,
                io = io,
                clock = clock,
                collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            )
    }
}
