package studio.catdad.jr.core.storage.image

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.storage.FileOps
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.ioFailure
import studio.catdad.jr.core.storage.notFound
import studio.catdad.jr.core.storage.rejected
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * What an image source may be (00 §8.3). Per app: SketchPad accepts photo headers up to 16384 px (its spec) and
 * downscales them with [DecodeOptions.maxLongEdge]; the default rejects anything wider or taller than 4096 px. Whatever
 * the header caps, the decoded bitmap never has more than [maxDecodedPixels] pixels.
 */
data class ImageLimits(
    /** Largest source in bytes; checked before decoding. 100 MB (decimal) by default. */
    val maxSourceBytes: Long = DEFAULT_MAX_SOURCE_BYTES,
    /** Widest image accepted, from the header, before any pixel memory is allocated. */
    val maxWidth: Int = DEFAULT_MAX_DIMENSION,
    /** Tallest image accepted, from the header, before any pixel memory is allocated. */
    val maxHeight: Int = DEFAULT_MAX_DIMENSION,
    /** Formats accepted, as the decoder sniffs them from the bytes (never from a file name or a provider's MIME type). */
    val allowedMimeTypes: Set<String> = DEFAULT_MIME_TYPES,
    /**
     * Most pixels in a decoded bitmap: 4096 × 4096 by default (64 MiB as ARGB_8888). After [DecodeOptions.maxLongEdge]
     * is applied, a larger image is downscaled to fit (aspect ratio kept), so a caller that raises [maxWidth] and
     * [maxHeight] (SketchPad: 16384) and forgets `maxLongEdge` still gets a bounded bitmap. The header caps are checked
     * first and still refuse anything wider or taller.
     */
    val maxDecodedPixels: Long = DEFAULT_MAX_DECODED_PIXELS,
) {
    init {
        require(maxSourceBytes > 0 && maxWidth > 0 && maxHeight > 0 && maxDecodedPixels > 0) { "limits must be positive" }
    }

    companion object {
        const val DEFAULT_MAX_SOURCE_BYTES: Long = 100_000_000L
        const val DEFAULT_MAX_DIMENSION: Int = 4096
        const val DEFAULT_MAX_DECODED_PIXELS: Long = 4096L * 4096L

        /**
         * Camera, screenshot and web formats. Not BMP, ICO, WBMP or camera RAW/DNG: no CatDad feature needs them, and
         * every format left out is decoder code an attacker cannot reach.
         */
        val DEFAULT_MIME_TYPES: Set<String> = setOf(
            "image/png", "image/jpeg", "image/webp", "image/gif", "image/heif", "image/heic", "image/avif",
        )
    }
}

/** How to decode. */
data class DecodeOptions(
    /** Downscale (aspect ratio kept, never upscaled) so that the longer edge is at most this; null keeps the size. */
    val maxLongEdge: Int? = null,
    /**
     * True (the default): software pixels in ARGB_8888 sRGB, readable and re-encodable (`ALLOCATOR_SOFTWARE`).
     * False: for display only; the platform may choose a hardware bitmap.
     */
    val needPixels: Boolean = true,
) {
    init {
        require(maxLongEdge == null || maxLongEdge > 0) { "maxLongEdge must be positive" }
    }
}

/** A decoded image. The caller owns [bitmap]. */
class DecodedImage(
    val bitmap: Bitmap,
    /** Width in the source's header (before downscaling). */
    val sourceWidth: Int,
    /** Height in the source's header (before downscaling). */
    val sourceHeight: Int,
    /** The format the decoder recognised. */
    val mimeType: String,
    /** True for an animated GIF, WebP, AVIF or HEIF sequence; [bitmap] is its first frame. */
    val animated: Boolean,
)

/**
 * Hardened image decoding (00 §8.3): `ImageDecoder` with an `OnHeaderDecodedListener` that rejects a format outside
 * [ImageLimits.allowedMimeTypes] or a header wider or taller than the cap before any pixel memory is allocated, and
 * sets a target size that keeps the bitmap within [DecodeOptions.maxLongEdge] and [ImageLimits.maxDecodedPixels];
 * sources larger than [ImageLimits.maxSourceBytes] are rejected before decoding. Truncated data is an error, not a
 * half-grey picture. Animated images give their first frame. HDR and wide-gamut images are converted to sRGB, a
 * gain map (Ultra HDR) is dropped, and with [DecodeOptions.needPixels] the result is always ARGB_8888 (16-bit
 * sources would otherwise give RGBA_F16).
 *
 * Decoding is heavy bitmap work: inject `Dispatchers.Default` as [dispatcher] (00 §4).
 */
class SafeImageDecoder(private val dispatcher: CoroutineDispatcher) {

    /** Decodes the image in [file]. */
    suspend fun decode(
        file: File,
        limits: ImageLimits = ImageLimits(),
        options: DecodeOptions = DecodeOptions(),
    ): StorageResult<DecodedImage> = withContext(dispatcher) { decodeBlocking(file, limits, options) }

    /** Decodes the image in [bytes]. */
    suspend fun decode(
        bytes: ByteArray,
        limits: ImageLimits = ImageLimits(),
        options: DecodeOptions = DecodeOptions(),
    ): StorageResult<DecodedImage> = withContext(dispatcher) { decodeBlocking(bytes, limits, options) }

    /** [decode] on the calling thread, for callers that are already on a background dispatcher. */
    fun decodeBlocking(file: File, limits: ImageLimits, options: DecodeOptions): StorageResult<DecodedImage> {
        if (!FileOps.exists(file)) return notFound()
        if (!FileOps.isRegularFile(file)) return rejected(Rejection.IMAGE_CORRUPT)
        if (file.length() > limits.maxSourceBytes) return rejected(Rejection.IMAGE_SOURCE_TOO_LARGE)
        return decodeSource(ImageDecoder.createSource(file), limits, options)
    }

    /** [decode] on the calling thread, for callers that are already on a background dispatcher. */
    fun decodeBlocking(bytes: ByteArray, limits: ImageLimits, options: DecodeOptions): StorageResult<DecodedImage> {
        if (bytes.size > limits.maxSourceBytes) return rejected(Rejection.IMAGE_SOURCE_TOO_LARGE)
        return decodeSource(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), limits, options)
    }

    private fun decodeSource(source: ImageDecoder.Source, limits: ImageLimits, options: DecodeOptions): StorageResult<DecodedImage> {
        var header: Header? = null
        val decoded = try {
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                val mimeType = info.mimeType
                if (mimeType !in limits.allowedMimeTypes) throw Refused(Rejection.IMAGE_UNSUPPORTED)
                if (width <= 0 || height <= 0) throw Refused(Rejection.IMAGE_CORRUPT)
                if (width > limits.maxWidth || height > limits.maxHeight) throw Refused(Rejection.IMAGE_TOO_LARGE)
                header = Header(width, height, mimeType, info.isAnimated)
                decoder.allocator = if (options.needPixels) ImageDecoder.ALLOCATOR_SOFTWARE else ImageDecoder.ALLOCATOR_DEFAULT
                decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
                decoder.isMutableRequired = false
                decoder.isUnpremultipliedRequired = false
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                // Without this, an incomplete image decodes "successfully" with the missing part blank.
                decoder.setOnPartialImageListener { false }
                decodeSize(width, height, options.maxLongEdge, limits.maxDecodedPixels)?.let { (w, h) -> decoder.setTargetSize(w, h) }
            }
        } catch (e: Refused) {
            return rejected(e.reason)
        } catch (e: ImageDecoder.DecodeException) {
            return when (e.error) {
                // Truncated means a recognised image whose data ends early. Skia also reports "incomplete" for any
                // input under 32 bytes that matches no format: that is not an image at all.
                ImageDecoder.DecodeException.SOURCE_INCOMPLETE ->
                    rejected(if (header != null) Rejection.IMAGE_TRUNCATED else Rejection.IMAGE_CORRUPT)
                ImageDecoder.DecodeException.SOURCE_EXCEPTION -> ioFailure()
                else -> rejected(Rejection.IMAGE_CORRUPT)
            }
        } catch (e: IOException) {
            return ioFailure()
        } catch (e: OutOfMemoryError) {
            return rejected(Rejection.IMAGE_TOO_LARGE)
        } catch (e: RuntimeException) {
            // Native decoders report some damaged data as runtime exceptions; never crash on an image (00 §4).
            return rejected(Rejection.IMAGE_CORRUPT)
        }
        val found = header ?: run {
            decoded.recycle()
            return rejected(Rejection.IMAGE_CORRUPT)
        }
        val bitmap = normalize(decoded, options) ?: return rejected(Rejection.IMAGE_CORRUPT)
        return StorageResult.Success(DecodedImage(bitmap, found.width, found.height, found.mimeType, found.animated))
    }

    private class Header(val width: Int, val height: Int, val mimeType: String, val animated: Boolean)

    /** Thrown from the header listener to stop before allocation. No message, no stack trace. */
    private class Refused(val reason: Rejection) : RuntimeException(null, null, false, false)

    internal companion object {
        /**
         * The size to decode [width]×[height] at: within [maxLongEdge] (if set), then within [maxPixels], aspect kept
         * and never upscaled; null if the image already fits both.
         */
        fun decodeSize(width: Int, height: Int, maxLongEdge: Int?, maxPixels: Long): Pair<Int, Int>? {
            val (w, h) = maxLongEdge?.let { targetSize(width, height, it) } ?: (width to height)
            val fitted = fitPixels(w, h, maxPixels)
            return fitted.takeIf { it != (width to height) }
        }

        /** [width]×[height] scaled down (aspect kept, at least 1×1) to at most [maxPixels] pixels. */
        fun fitPixels(width: Int, height: Int, maxPixels: Long): Pair<Int, Int> {
            if (width.toLong() * height <= maxPixels) return width to height
            val scale = sqrt(maxPixels.toDouble() / (width.toDouble() * height))
            var w = floor(width * scale).toLong().coerceIn(1L, width.toLong())
            var h = floor(height * scale).toLong().coerceIn(1L, height.toLong())
            // Rounding, or a side held at 1 px by an extreme aspect ratio, can leave it a little over: shrink the
            // other side.
            if (w * h > maxPixels) w = (maxPixels / h).coerceAtLeast(1L)
            if (w * h > maxPixels) h = (maxPixels / w).coerceAtLeast(1L)
            return w.toInt() to h.toInt()
        }

        /** The size that fits [width]×[height] into [maxLongEdge] (aspect kept), or null if it already fits. */
        fun targetSize(width: Int, height: Int, maxLongEdge: Int): Pair<Int, Int>? {
            val longest = maxOf(width, height)
            if (longest <= maxLongEdge) return null
            val w = ((width.toLong() * maxLongEdge + longest / 2) / longest).toInt().coerceAtLeast(1)
            val h = ((height.toLong() * maxLongEdge + longest / 2) / longest).toInt().coerceAtLeast(1)
            return w to h
        }

        /**
         * ARGB_8888 when pixels are needed (16-bit and HDR sources decode as RGBA_F16), and no gain map (an Ultra HDR
         * extra that would follow the picture into exports). Recycles [bitmap] when it is replaced.
         */
        fun normalize(bitmap: Bitmap, options: DecodeOptions): Bitmap? {
            var result = bitmap
            if (options.needPixels && result.config != Bitmap.Config.ARGB_8888) {
                val copy = try {
                    result.copy(Bitmap.Config.ARGB_8888, false)
                } catch (e: OutOfMemoryError) {
                    null
                } catch (e: RuntimeException) {
                    null
                }
                result.recycle()
                result = copy ?: return null
            }
            if (result.hasGainmap()) result.gainmap = null
            return result
        }
    }
}
