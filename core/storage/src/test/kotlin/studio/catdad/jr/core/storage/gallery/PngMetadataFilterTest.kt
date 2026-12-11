package studio.catdad.jr.core.storage.gallery

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import studio.catdad.jr.core.storage.testing.Images
import java.io.ByteArrayOutputStream

/** The PNG chunk filter behind "Save to Photos": pixels, colour and animation pass; metadata does not. */
class PngMetadataFilterTest {

    private fun filter(bytes: ByteArray, chunkSize: Int = bytes.size): ByteArray {
        val out = ByteArrayOutputStream()
        val filter = PngMetadataFilter(out)
        bytes.toList().chunked(chunkSize.coerceAtLeast(1)).forEach { part ->
            if (part.size == 1) filter.write(part[0].toInt()) else filter.write(part.toByteArray())
        }
        filter.finish()
        return out.toByteArray()
    }

    @Test
    fun `colour and animation chunks pass, metadata chunks are dropped, in any write sizes`() {
        val kept = listOf(
            Images.chunk("sRGB", byteArrayOf(0)),
            Images.chunk("gAMA", ByteArray(4)),
            Images.chunk("pHYs", ByteArray(9)),
            Images.chunk("acTL", ByteArray(8)),
            Images.chunk("fcTL", ByteArray(26)),
        )
        val dropped = listOf(
            Images.exifWithLocation(),
            Images.text("Author", "Emma"),
            Images.chunk("zTXt", "Title\u0000\u0000x".toByteArray()),
            Images.chunk("iTXt", "Name\u0000\u0000\u0000\u0000\u0000Emma".toByteArray()),
            Images.chunk("tIME", ByteArray(7)),
            Images.chunk("vpAg", ByteArray(9)),
        )
        val input = Images.png(4, 4, before = kept + dropped, after = listOf(Images.chunk("fdAT", ByteArray(8))))
        val expected = Images.png(4, 4, before = kept, after = listOf(Images.chunk("fdAT", ByteArray(8))))
        for (size in listOf(1, 3, 8, 13, 4096)) assertArrayEquals("write size $size", expected, filter(input, size))
        assertEquals(
            listOf("IHDR", "sRGB", "gAMA", "pHYs", "acTL", "fcTL", "IDAT", "fdAT", "IEND"),
            Images.chunkTypes(filter(input)),
        )
    }

    @Test
    fun `malformed streams fail`() {
        val png = Images.png(2, 2)
        val bad = listOf(
            ByteArray(0),
            "\u0089PNX\r\n\u001a\n".toByteArray(Charsets.ISO_8859_1) + png.copyOfRange(8, png.size), // bad signature
            Images.concat(Images.PNG_SIGNATURE, Images.chunk("IDAT", ByteArray(1)), png.copyOfRange(8, png.size)), // IHDR not first
            Images.concat(png.copyOf(33), Images.chunk("ab1d", ByteArray(1)), png.copyOfRange(33, png.size)), // bad type
            Images.concat(png.copyOf(33), Images.chunk("QQQQ", ByteArray(1)), png.copyOfRange(33, png.size)), // unknown critical
            png.copyOf(png.size - 1), // CRC of IEND cut
            png + byteArrayOf(0), // trailing byte
        )
        for (bytes in bad) assertThrows(PngMetadataFilter.NotAPngException::class.java) { filter(bytes) }
    }

    @Test
    fun `closing the filter does not close the target`() {
        var closed = false
        val target = object : ByteArrayOutputStream() {
            override fun close() {
                closed = true
            }
        }
        PngMetadataFilter(target).use { it.write(Images.png(1, 1)) }
        assertFalse(closed)
    }
}
