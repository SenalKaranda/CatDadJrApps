package studio.catdad.jr.core.storage.testing

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Builds raw ZIP bytes with control over every header field, so tests can craft the hostile archives of 00 §8.3
 * (zip-slip names, bombs, header lies, overlapping entries, mismatched headers) without any archive tool.
 * By default it writes a valid archive with the same fields [studio.catdad.jr.core.storage.zip.ZipWriter] uses.
 */
class ZipFixture {

    class Entry(val name: String, val data: ByteArray) {
        var nameBytes: ByteArray = name.toByteArray(Charsets.ISO_8859_1)
        var localNameBytes: ByteArray? = null
        var method: Int = DEFLATED
        var localMethod: Int? = null
        var flags: Int = 0
        var localFlags: Int? = null
        var versionMadeBy: Int = 20
        var versionNeeded: Int = 20
        var externalAttributes: Long = 0
        var extra: ByteArray = ByteArray(0)
        var localExtra: ByteArray = ByteArray(0)
        var comment: ByteArray = ByteArray(0)

        /** Raw bytes stored as the entry's data; by default [data] deflated or stored. */
        var raw: ByteArray? = null
        var crc: Long? = null
        var localCrc: Long? = null
        var compressedSize: Long? = null
        var localCompressedSize: Long? = null
        var size: Long? = null
        var localSize: Long? = null
        var time: Int = 0
        var localTime: Int? = null
        var diskStart: Int = 0
        var inCentralDirectory: Boolean = true

        /** Replaces the local-header offset written in the central directory. */
        var centralOffset: Long? = null

        /** Bytes written right after this entry's data (a gap). */
        var after: ByteArray = ByteArray(0)

        internal fun rawData(): ByteArray = raw ?: if (method == STORED) data else deflate(data)
    }

    val entries = mutableListOf<Entry>()
    var prefix: ByteArray = ByteArray(0)
    var trailer: ByteArray = ByteArray(0)
    var comment: ByteArray = ByteArray(0)
    var endEntryCount: Int? = null
    var endEntriesOnDisk: Int? = null
    var endDisk: Int = 0
    var endCentralSize: Long? = null
    var endCentralOffset: Long? = null

    /** Bytes inserted between the central directory and the end record. */
    var beforeEnd: ByteArray = ByteArray(0)

    fun entry(name: String, data: ByteArray, block: Entry.() -> Unit = {}): Entry =
        Entry(name, data).apply(block).also { entries += it }

    fun build(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(prefix)
        val offsets = mutableListOf<Long>()
        for (e in entries) {
            val raw = e.rawData()
            val crc = e.crc ?: crc32(e.data)
            val compressedSize = e.compressedSize ?: raw.size.toLong()
            val size = e.size ?: e.data.size.toLong()
            val localName = e.localNameBytes ?: e.nameBytes
            offsets += out.size().toLong()
            out.write(
                le(30 + localName.size + e.localExtra.size)
                    .putInt(0x04034b50)
                    .putShort(e.versionNeeded.toShort())
                    .putShort((e.localFlags ?: e.flags).toShort())
                    .putShort((e.localMethod ?: e.method).toShort())
                    .putShort((e.localTime ?: e.time).toShort())
                    .putShort(DOS_DATE.toShort())
                    .putInt((e.localCrc ?: crc).toInt())
                    .putInt((e.localCompressedSize ?: compressedSize).toInt())
                    .putInt((e.localSize ?: size).toInt())
                    .putShort(localName.size.toShort())
                    .putShort(e.localExtra.size.toShort())
                    .put(localName)
                    .put(e.localExtra)
                    .array(),
            )
            out.write(raw)
            out.write(e.after)
        }
        val centralStart = out.size().toLong()
        var centralCount = 0
        for ((i, e) in entries.withIndex()) {
            if (!e.inCentralDirectory) continue
            centralCount++
            val raw = e.rawData()
            out.write(
                le(46 + e.nameBytes.size + e.extra.size + e.comment.size)
                    .putInt(0x02014b50)
                    .putShort(e.versionMadeBy.toShort())
                    .putShort(e.versionNeeded.toShort())
                    .putShort(e.flags.toShort())
                    .putShort(e.method.toShort())
                    .putShort(e.time.toShort())
                    .putShort(DOS_DATE.toShort())
                    .putInt((e.crc ?: crc32(e.data)).toInt())
                    .putInt((e.compressedSize ?: raw.size.toLong()).toInt())
                    .putInt((e.size ?: e.data.size.toLong()).toInt())
                    .putShort(e.nameBytes.size.toShort())
                    .putShort(e.extra.size.toShort())
                    .putShort(e.comment.size.toShort())
                    .putShort(e.diskStart.toShort())
                    .putShort(0)
                    .putInt(e.externalAttributes.toInt())
                    .putInt((e.centralOffset ?: offsets[i]).toInt())
                    .put(e.nameBytes)
                    .put(e.extra)
                    .put(e.comment)
                    .array(),
            )
        }
        val centralSize = out.size() - centralStart
        out.write(beforeEnd)
        out.write(
            le(22 + comment.size)
                .putInt(0x06054b50)
                .putShort(endDisk.toShort())
                .putShort(0)
                .putShort((endEntriesOnDisk ?: endEntryCount ?: centralCount).toShort())
                .putShort((endEntryCount ?: centralCount).toShort())
                .putInt((endCentralSize ?: centralSize).toInt())
                .putInt((endCentralOffset ?: centralStart).toInt())
                .putShort(comment.size.toShort())
                .put(comment)
                .array(),
        )
        out.write(trailer)
        return out.toByteArray()
    }

    companion object {
        const val STORED = 0
        const val DEFLATED = 8
        private const val DOS_DATE = 0x21

        fun zip(block: ZipFixture.() -> Unit): ByteArray = ZipFixture().apply(block).build()

        fun crc32(data: ByteArray): Long = CRC32().apply { update(data) }.value

        fun deflate(data: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
            try {
                deflater.setInput(data)
                deflater.finish()
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (!deflater.finished()) {
                    val n = deflater.deflate(buffer)
                    out.write(buffer, 0, n)
                }
                return out.toByteArray()
            } finally {
                deflater.end()
            }
        }

        /** An extra field record. */
        fun extraField(id: Int, data: ByteArray = ByteArray(4)): ByteArray =
            le(4 + data.size).putShort(id.toShort()).putShort(data.size.toShort()).put(data).array()

        /** Bytes that do not compress (a fixed pseudo-random sequence). */
        fun incompressible(size: Int, seed: Long = 1): ByteArray = java.util.Random(seed).let { r -> ByteArray(size).also(r::nextBytes) }

        private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    }
}
