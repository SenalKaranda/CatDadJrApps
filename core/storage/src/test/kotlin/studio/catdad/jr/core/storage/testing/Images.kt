package studio.catdad.jr.core.storage.testing

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Random
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import javax.imageio.ImageIO

/** Hand-made image files for decoder tests: every byte is known, nothing comes from the network or the repo. */
object Images {

    val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** One PNG chunk: length, type, data, CRC-32 of type and data. */
    fun chunk(type: String, data: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        val crc = CRC32().apply { update(typeBytes); update(data) }.value
        return ByteBuffer.allocate(12 + data.size).putInt(data.size).put(typeBytes).put(data).putInt(crc.toInt()).array()
    }

    fun ihdr(width: Int, height: Int, bitDepth: Int = 8, colorType: Int = 6): ByteArray =
        chunk("IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put(bitDepth.toByte()).put(colorType.toByte()).put(0).put(0).put(0).array())

    fun zlib(data: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(data) } }.toByteArray()

    /**
     * A complete PNG: [width]×[height], [bitDepth] 8 or 16, [colorType] 2 (RGB) or 6 (RGBA), noise pixels from [seed]
     * (incompressible, so truncating the file cuts into the pixel data). [before] chunks go between IHDR and IDAT,
     * [after] chunks between IDAT and IEND.
     */
    fun png(
        width: Int,
        height: Int,
        bitDepth: Int = 8,
        colorType: Int = 6,
        seed: Long = 1,
        before: List<ByteArray> = emptyList(),
        after: List<ByteArray> = emptyList(),
    ): ByteArray {
        val channels = if (colorType == 6) 4 else 3
        val rowBytes = width * channels * bitDepth / 8
        val random = Random(seed)
        val raw = ByteArray(height * (rowBytes + 1))
        for (y in 0 until height) {
            val start = y * (rowBytes + 1)
            raw[start] = 0 // filter: none
            for (x in 1..rowBytes) raw[start + x] = random.nextInt(256).toByte()
            // Opaque alpha keeps the decoder on its plain path.
            if (colorType == 6) {
                val bytesPerChannel = bitDepth / 8
                for (px in 0 until width) {
                    for (b in 0 until bytesPerChannel) raw[start + 1 + px * 4 * bytesPerChannel + 3 * bytesPerChannel + b] = 0xFF.toByte()
                }
            }
        }
        return concat(PNG_SIGNATURE, ihdr(width, height, bitDepth, colorType), *before.toTypedArray(), chunk("IDAT", zlib(raw)), *after.toTypedArray(), chunk("IEND", ByteArray(0)))
    }

    /**
     * A complete black 8-bit greyscale PNG of [width]×[height]: cheap to build and tiny even for tens of megapixels
     * (the rows of zeros compress to almost nothing), for tests of what a large image decodes to.
     */
    fun grayPng(width: Int, height: Int): ByteArray {
        val idat = ByteArrayOutputStream().also { out ->
            DeflaterOutputStream(out).use { zip ->
                val row = ByteArray(width + 1) // filter byte 0, then black pixels
                repeat(height) { zip.write(row) }
            }
        }.toByteArray()
        return concat(PNG_SIGNATURE, ihdr(width, height, bitDepth = 8, colorType = 0), chunk("IDAT", idat), chunk("IEND", ByteArray(0)))
    }

    /** A PNG whose header claims [width]×[height] with almost no pixel data behind it. */
    fun pngHeaderOnly(width: Int, height: Int): ByteArray =
        concat(PNG_SIGNATURE, ihdr(width, height), chunk("IDAT", zlib(ByteArray(64))), chunk("IEND", ByteArray(0)))

    /** The types of the chunks of [png], in order. */
    fun chunkTypes(png: ByteArray): List<String> {
        val types = mutableListOf<String>()
        var p = 8
        while (p + 8 <= png.size) {
            val length = ByteBuffer.wrap(png, p, 4).int
            types += String(png, p + 4, 4, Charsets.ISO_8859_1)
            p += 12 + length
        }
        return types
    }

    /**
     * EXIF (a big-endian TIFF structure) with an `Artist` of "Emma" and a GPS IFD (latitude reference "N"): what a
     * camera or a phone writes into a photo, and what must never reach the gallery or app storage.
     */
    fun exifTiff(): ByteArray {
        val b = ByteBuffer.allocate(62)
        b.put("MM".toByteArray()).putShort(42).putInt(8) // TIFF header, IFD0 at 8
        b.putShort(2)
        b.putShort(0x013B).putShort(2).putInt(5).putInt(56) // Artist → "Emma" at 56
        b.putShort(0x8825.toShort()).putShort(4).putInt(1).putInt(38) // GPSInfo IFD at 38
        b.putInt(0) // no next IFD
        b.putShort(1)
        b.putShort(1).putShort(2).putInt(2).put('N'.code.toByte()).put(0).put(0).put(0) // GPSLatitudeRef "N"
        b.putInt(0)
        b.put("Emma".toByteArray()).put(0)
        return b.array()
    }

    /** A PNG `eXIf` chunk holding [exifTiff]. */
    fun exifWithLocation(): ByteArray = chunk("eXIf", exifTiff())

    /** [jpeg] with an APP1 `Exif` segment holding [exifTiff] right after SOI. */
    fun jpegWithExif(width: Int, height: Int): ByteArray {
        val jpeg = jpeg(width, height)
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + exifTiff()
        val segment = byteArrayOf(0xFF.toByte(), 0xE1.toByte()) + ByteBuffer.allocate(2).putShort((payload.size + 2).toShort()).array() + payload
        return concat(jpeg.copyOf(2), segment, jpeg.copyOfRange(2, jpeg.size))
    }

    fun text(keyword: String, value: String): ByteArray = chunk("tEXt", "$keyword\u0000$value".toByteArray(Charsets.ISO_8859_1))

    /** A baseline JPEG of noise, written by the JDK's encoder. */
    fun jpeg(width: Int, height: Int, seed: Long = 1): ByteArray = encode(noise(width, height, seed), "jpg")

    /** A BMP of noise (a format the default limits refuse). */
    fun bmp(width: Int, height: Int): ByteArray = encode(noise(width, height, 1), "bmp")

    /** [jpeg] with the frame header (SOF0) patched to claim [width]×[height]. */
    fun jpegClaiming(width: Int, height: Int): ByteArray {
        val bytes = jpeg(16, 16)
        for (i in 0 until bytes.size - 9) {
            if (bytes[i] == 0xFF.toByte() && bytes[i + 1] == 0xC0.toByte()) {
                ByteBuffer.wrap(bytes, i + 5, 4).putShort(height.toShort()).putShort(width.toShort())
                return bytes
            }
        }
        error("no SOF0 marker")
    }

    /** A two-frame 1×1 GIF89a animation (black, then white), looping. */
    fun animatedGif(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("GIF89a".toByteArray())
        out.write(byteArrayOf(1, 0, 1, 0, 0x80.toByte(), 0, 0)) // 1×1, 2-colour global table
        out.write(byteArrayOf(0, 0, 0, -1, -1, -1))
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0))
        for (frame in listOf(byteArrayOf(0x44, 0x01), byteArrayOf(0x4C, 0x01))) {
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0)) // 100 ms
            out.write(byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0)) // image descriptor 1×1
            out.write(byteArrayOf(2, 2) + frame + byteArrayOf(0)) // LZW min size 2: clear, index, end
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun noise(width: Int, height: Int, seed: Long): BufferedImage {
        val random = Random(seed)
        return BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).apply {
            for (y in 0 until height) for (x in 0 until width) setRGB(x, y, random.nextInt(0x1000000))
        }
    }

    private fun encode(image: BufferedImage, format: String): ByteArray =
        ByteArrayOutputStream().also { check(ImageIO.write(image, format, it)) { "no $format writer" } }.toByteArray()

    fun concat(vararg parts: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> parts.forEach(out::write) }.toByteArray()
}
