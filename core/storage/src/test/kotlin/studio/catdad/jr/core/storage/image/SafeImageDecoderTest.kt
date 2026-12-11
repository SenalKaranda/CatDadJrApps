package studio.catdad.jr.core.storage.image

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Gainmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.errorOrNull
import studio.catdad.jr.core.storage.testing.Images
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/** Hardened decoding (00 §8.3) with the real platform decoders (Robolectric native graphics). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SafeImageDecoderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val decoder = SafeImageDecoder(Dispatchers.Default)

    private fun decode(bytes: ByteArray, limits: ImageLimits = ImageLimits(), options: DecodeOptions = DecodeOptions()) =
        runBlocking { decoder.decode(bytes, limits, options) }

    private fun decodeFile(bytes: ByteArray, limits: ImageLimits = ImageLimits()) =
        runBlocking { decoder.decode(temp.newFile().apply { writeBytes(bytes) }, limits) }

    @Test
    fun `a PNG decodes to software ARGB_8888 sRGB pixels`() {
        val image = decode(Images.png(40, 30)).success()
        assertEquals(40, image.bitmap.width)
        assertEquals(30, image.bitmap.height)
        assertEquals(Bitmap.Config.ARGB_8888, image.bitmap.config)
        assertEquals(ColorSpace.get(ColorSpace.Named.SRGB), image.bitmap.colorSpace)
        assertEquals("image/png", image.mimeType)
        assertFalse(image.animated)
        assertFalse(image.bitmap.isMutable)
    }

    @Test
    fun `JPEG, WebP and files decode too`() {
        assertEquals("image/jpeg", decode(Images.jpeg(32, 16)).success().mimeType)
        val webp = ByteArrayOutputStream().also { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, it) }
        assertEquals("image/webp", decode(webp.toByteArray()).success().mimeType)
        assertEquals(16, decodeFile(Images.jpeg(32, 16)).success().bitmap.height)
    }

    @Test
    fun `a 16-bit PNG still gives ARGB_8888`() {
        val image = decode(Images.png(8, 8, bitDepth = 16, colorType = 2)).success()
        assertEquals(Bitmap.Config.ARGB_8888, image.bitmap.config)
        assertEquals(ColorSpace.get(ColorSpace.Named.SRGB), image.bitmap.colorSpace)
    }

    @Test
    fun `an animated GIF gives its first frame and says so`() {
        val image = decode(Images.animatedGif()).success()
        assertTrue(image.animated)
        assertEquals("image/gif", image.mimeType)
        assertEquals(1, image.bitmap.width)
    }

    @Test
    fun `large images are downscaled to the long edge, never upscaled`() {
        val image = decode(Images.png(400, 200), options = DecodeOptions(maxLongEdge = 100)).success()
        assertEquals(100, image.bitmap.width)
        assertEquals(50, image.bitmap.height)
        assertEquals(400, image.sourceWidth)
        assertEquals(200, image.sourceHeight)
        assertEquals(40, decode(Images.png(40, 30), options = DecodeOptions(maxLongEdge = 100)).success().bitmap.width)
    }

    @Test
    fun `target sizes keep the aspect ratio`() {
        assertEquals(1000 to 750, SafeImageDecoder.targetSize(4000, 3000, 1000))
        assertEquals(750 to 1000, SafeImageDecoder.targetSize(3000, 4000, 1000))
        assertEquals(1 to 100, SafeImageDecoder.targetSize(1, 10_000, 100))
        assertNull(SafeImageDecoder.targetSize(100, 100, 100))
        assertThrows(IllegalArgumentException::class.java) { DecodeOptions(maxLongEdge = 0) }
    }

    @Test
    fun `a caller that raises the header caps and forgets maxLongEdge still gets a bitmap within the pixel budget`() {
        // SketchPad accepts photo headers up to 16384 px. 8192 × 2100 is 17.2 MP: over the default 4096 × 4096 budget.
        val limits = ImageLimits(maxWidth = 16_384, maxHeight = 16_384)
        val image = decode(Images.grayPng(8192, 2100), limits).success()
        val pixels = image.bitmap.width.toLong() * image.bitmap.height
        assertTrue("$pixels pixels", pixels <= 4096L * 4096L)
        assertTrue("$pixels pixels", pixels > 4096L * 4096L * 9 / 10)
        assertEquals(8192.0 / 2100, image.bitmap.width.toDouble() / image.bitmap.height, 0.01)
        assertEquals(8192 to 2100, image.sourceWidth to image.sourceHeight)
        assertEquals(Bitmap.Config.ARGB_8888, image.bitmap.config)
        // The header caps are still checked first.
        decode(Images.pngHeaderOnly(16_385, 10), limits).assertRejected(Rejection.IMAGE_TOO_LARGE)
    }

    @Test
    fun `the pixel budget applies after maxLongEdge`() {
        val limits = ImageLimits(maxDecodedPixels = 10_000)
        fun size(options: DecodeOptions) = decode(Images.png(200, 100), limits, options).success().bitmap.let { it.width to it.height }
        assertEquals(141 to 70, size(DecodeOptions()))
        assertEquals(141 to 70, size(DecodeOptions(maxLongEdge = 150)))
        assertEquals(100 to 50, size(DecodeOptions(maxLongEdge = 100)))
        assertEquals(100 to 100, decode(Images.png(100, 100), ImageLimits(maxDecodedPixels = 10_000)).success().bitmap.let { it.width to it.height })
    }

    @Test
    fun `pixel budget sizes keep the aspect ratio and never reach zero`() {
        val budget = 4096L * 4096L
        assertEquals(4096 to 4096, SafeImageDecoder.fitPixels(4096, 4096, budget))
        assertEquals(4096 to 4096, SafeImageDecoder.fitPixels(16_384, 16_384, budget))
        assertEquals(141 to 70, SafeImageDecoder.fitPixels(200, 100, 10_000))
        assertEquals(100 to 1, SafeImageDecoder.fitPixels(16_384, 1, 100))
        assertEquals(1 to 100, SafeImageDecoder.fitPixels(1, 16_384, 100))
        assertEquals(1 to 1, SafeImageDecoder.fitPixels(16_384, 16_384, 1))
        for ((w, h) in listOf(16_384 to 16_383, 12_345 to 6_789, 4097 to 4096, 16_384 to 1_100, 1_100 to 16_384)) {
            val (fw, fh) = SafeImageDecoder.fitPixels(w, h, budget)
            assertTrue("$w x $h", fw.toLong() * fh <= budget)
            assertTrue("$w x $h", fw.toLong() * fh > budget * 99 / 100)
            assertEquals("$w x $h", w.toDouble() / h, fw.toDouble() / fh, 0.01 * w / h)
        }
        assertNull(SafeImageDecoder.decodeSize(4000, 3000, null, budget))
        assertEquals(1000 to 750, SafeImageDecoder.decodeSize(4000, 3000, 1000, budget))
        assertEquals(8192 to 2048, SafeImageDecoder.decodeSize(16_384, 4096, null, budget))
        assertThrows(IllegalArgumentException::class.java) { ImageLimits(maxDecodedPixels = 0) }
    }

    @Test
    fun `huge headers are refused before any pixel memory is allocated`() {
        decode(Images.pngHeaderOnly(100_000, 100_000)).assertRejected(Rejection.IMAGE_TOO_LARGE)
        decode(Images.pngHeaderOnly(100_000, 1)).assertRejected(Rejection.IMAGE_TOO_LARGE)
        decode(Images.pngHeaderOnly(1, 100_000)).assertRejected(Rejection.IMAGE_TOO_LARGE)
        decode(Images.jpegClaiming(65_000, 65_000)).assertRejected(Rejection.IMAGE_TOO_LARGE)
        // The caps are the app's: a small one refuses a normal image.
        decode(Images.png(200, 10), ImageLimits(maxWidth = 100, maxHeight = 100)).assertRejected(Rejection.IMAGE_TOO_LARGE)
        // Exactly at the cap is fine; a downscale does not lift the cap.
        decode(Images.png(100, 100), ImageLimits(maxWidth = 100, maxHeight = 100)).success()
        decode(Images.png(101, 10), ImageLimits(maxWidth = 100), DecodeOptions(maxLongEdge = 50)).assertRejected(Rejection.IMAGE_TOO_LARGE)
    }

    @Test
    fun `sources over 100 MB are refused before decoding`() {
        val sparse = temp.newFile("big.png")
        sparse.writeBytes(Images.png(4, 4))
        RandomAccessFile(sparse, "rw").use { it.setLength(100_000_001L) }
        runBlocking { decoder.decode(sparse) }.assertRejected(Rejection.IMAGE_SOURCE_TOO_LARGE)
        val png = Images.png(4, 4)
        decode(png, ImageLimits(maxSourceBytes = png.size - 1L)).assertRejected(Rejection.IMAGE_SOURCE_TOO_LARGE)
        decode(png, ImageLimits(maxSourceBytes = png.size.toLong())).success()
    }

    @Test
    fun `truncated PNG and JPEG are errors, not half-grey pictures`() {
        val png = Images.png(64, 64)
        decode(png.copyOf(png.size / 2)).assertRejected(Rejection.IMAGE_TRUNCATED)
        val jpeg = Images.jpeg(64, 64)
        decode(jpeg.copyOf(jpeg.size / 2)).assertRejected(Rejection.IMAGE_TRUNCATED)
        decodeFile(png.copyOf(png.size / 2)).assertRejected(Rejection.IMAGE_TRUNCATED)
    }

    @Test
    fun `garbage and damaged headers are corrupt`() {
        decode("definitely not an image".toByteArray()).assertRejected(Rejection.IMAGE_CORRUPT)
        decode(ByteArray(0)).assertRejected(Rejection.IMAGE_CORRUPT)
        decode(Images.PNG_SIGNATURE + ByteArray(40)).assertRejected(Rejection.IMAGE_CORRUPT)
        decode(Images.png(8, 8).copyOf(20)).let { result ->
            assertTrue(result.errorOrNull() in listOf(StorageError.Rejected(Rejection.IMAGE_CORRUPT), StorageError.Rejected(Rejection.IMAGE_TRUNCATED)))
        }
    }

    @Test
    fun `formats outside the allowlist are refused`() {
        decode(Images.bmp(4, 4)).assertRejected(Rejection.IMAGE_UNSUPPORTED)
        decode(Images.jpeg(4, 4), ImageLimits(allowedMimeTypes = setOf("image/png"))).assertRejected(Rejection.IMAGE_UNSUPPORTED)
    }

    @Test
    fun `missing files are not found and folders are corrupt`() {
        assertEquals(StorageError.NotFound, runBlocking { decoder.decode(File(temp.root, "nope.png")) }.errorOrNull())
        runBlocking { decoder.decode(temp.newFolder("folder.png")) }.assertRejected(Rejection.IMAGE_CORRUPT)
    }

    @Test
    fun `normalize converts to ARGB_8888 and drops a gain map`() {
        val f16 = Bitmap.createBitmap(4, 4, Bitmap.Config.RGBA_F16)
        val converted = SafeImageDecoder.normalize(f16, DecodeOptions())!!
        assertEquals(Bitmap.Config.ARGB_8888, converted.config)
        assertTrue(f16.isRecycled)

        val hdr = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        hdr.gainmap = Gainmap(Bitmap.createBitmap(2, 2, Bitmap.Config.ALPHA_8))
        assertTrue(hdr.hasGainmap())
        val plain = SafeImageDecoder.normalize(hdr, DecodeOptions())!!
        assertFalse(plain.hasGainmap())

        // For display only, the config is left alone.
        val display = Bitmap.createBitmap(4, 4, Bitmap.Config.RGB_565)
        assertEquals(Bitmap.Config.RGB_565, SafeImageDecoder.normalize(display, DecodeOptions(needPixels = false))!!.config)
    }

    @Test
    fun `bad limits are programming errors`() {
        assertThrows(IllegalArgumentException::class.java) { ImageLimits(maxSourceBytes = 0) }
        assertThrows(IllegalArgumentException::class.java) { ImageLimits(maxWidth = -1) }
    }
}
