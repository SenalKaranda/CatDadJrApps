package studio.catdad.jr.core.storage.gallery

import java.io.IOException
import java.io.OutputStream

/**
 * Passes a PNG through to [target], keeping only the chunks that describe pixels and dropping every metadata chunk:
 * `eXIf` (EXIF, which can hold a location), `tEXt`/`zTXt`/`iTXt` (text, which can hold a name), `tIME` and any other
 * ancillary chunk not listed in [KEPT]. APNG animation chunks are kept.
 *
 * It also checks the stream's shape: the PNG signature, `IHDR` first, well-formed chunk headers, and nothing after
 * `IEND`. [finish] fails unless `IEND` was seen. A critical chunk it does not know fails at once (it cannot be dropped
 * without breaking the image). Failures throw [NotAPngException]. Closing this stream does not close [target].
 */
internal class PngMetadataFilter(private val target: OutputStream) : OutputStream() {

    private val header = ByteArray(8)
    private var headerFill = 0
    private var signatureDone = false
    private var chunkCount = 0
    private var remaining = 0L
    private var keep = false
    private var ended = false

    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException()
        var p = off
        val end = off + len
        while (p < end) {
            if (remaining > 0) {
                // Chunk data plus its CRC.
                val n = minOf(remaining, (end - p).toLong()).toInt()
                if (keep) target.write(b, p, n)
                remaining -= n
                p += n
                continue
            }
            if (ended) throw NotAPngException()
            header[headerFill++] = b[p++]
            if (headerFill < 8) continue
            headerFill = 0
            if (!signatureDone) {
                if (!header.contentEquals(SIGNATURE)) throw NotAPngException()
                signatureDone = true
                target.write(SIGNATURE)
                continue
            }
            startChunk()
        }
    }

    private fun startChunk() {
        val length = ((header[0].toLong() and 0xFF) shl 24) or ((header[1].toLong() and 0xFF) shl 16) or
            ((header[2].toLong() and 0xFF) shl 8) or (header[3].toLong() and 0xFF)
        if (length > MAX_CHUNK_LENGTH) throw NotAPngException()
        val type = String(header, 4, 4, Charsets.ISO_8859_1)
        if (!type.all { it in 'A'..'Z' || it in 'a'..'z' }) throw NotAPngException()
        if (chunkCount == 0 && type != "IHDR") throw NotAPngException()
        chunkCount++
        val critical = type[0].isUpperCase()
        keep = type in KEPT
        if (critical && !keep) throw NotAPngException()
        if (keep) target.write(header, 0, 8)
        remaining = length + 4
        if (type == "IEND") ended = true
    }

    /** Fails unless the PNG was complete (ended with `IEND`, nothing after it). Flushes [target]. */
    fun finish() {
        if (!ended || remaining != 0L || headerFill != 0) throw NotAPngException()
        target.flush()
    }

    override fun flush() = target.flush()

    override fun close() = Unit

    /** The encoder's output was not a well-formed PNG. No message: it never carries content. */
    class NotAPngException : IOException()

    companion object {
        private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private const val MAX_CHUNK_LENGTH = 0x7FFF_FFFFL

        /** Pixel data, colour and animation: everything a viewer needs, nothing about who, where or when. */
        val KEPT: Set<String> = setOf(
            "IHDR", "PLTE", "IDAT", "IEND",
            "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "cICP", "mDCV", "cLLI", "bKGD", "pHYs",
            "acTL", "fcTL", "fdAT",
        )
    }
}
