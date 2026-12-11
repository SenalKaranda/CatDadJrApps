package studio.catdad.jr.core.storage.zip

import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/**
 * Writes a ZIP container that [SafeZipArchive] accepts, deterministically: the same entries in the same order give
 * the same bytes. Every header field is ours: fixed time and date (1980-01-01 00:00), no extra fields, no comments,
 * no data descriptors, no ZIP64, DOS host with no attributes, ASCII names that pass the reader's rules, and no
 * duplicates (ignoring case). Sizes and CRCs are patched into each local header after its data is written, so entries
 * stream without being held in memory.
 *
 * Write into the temp file of [studio.catdad.jr.core.storage.AtomicFiles.write]:
 * ```
 * atomicFiles.write(file, verify = { reopenAndCheck(it) }) { out ->
 *     ZipWriter(out.channel).apply {
 *         addBytes("mimetype", "image/openraster".toByteArray(), ZipMethod.STORED)
 *         add("stack.xml") { it.write(stackXml) }
 *         finish()
 *     }
 * }
 * ```
 * [channel] must be empty and at position 0; the writer never closes it. Entry names and sizes are the caller's own
 * data, so a bad name, a duplicate or more than [MAX_ENTRIES] entries throw [IllegalArgumentException] or
 * [IllegalStateException] (programming errors); disk errors throw [IOException].
 */
class ZipWriter(
    private val channel: FileChannel,
    private val level: Int = Deflater.DEFAULT_COMPRESSION,
) {
    private val sink = Sink(channel)
    private val paths = ZipPathSet()
    private val written = ArrayList<Written>()
    private var finished = false

    init {
        require(channel.position() == 0L && channel.size() == 0L) { "channel must be empty" }
        require(level == Deflater.DEFAULT_COMPRESSION || level in Deflater.NO_COMPRESSION..Deflater.BEST_COMPRESSION) {
            "invalid level"
        }
    }

    /** Adds the entry [name]; [write] writes its content to a stream that must not be kept (closing it is harmless). */
    @Throws(IOException::class)
    fun add(name: String, method: ZipMethod = ZipMethod.DEFLATED, write: (OutputStream) -> Unit) {
        check(!finished) { "already finished" }
        require(ZipNames.isFileName(name, NAME_LIMITS)) { "invalid entry name" }
        require(paths.add(name)) { "duplicate entry name" }
        check(written.size < MAX_ENTRIES) { "too many entries" }
        val nameBytes = name.toByteArray(Charsets.US_ASCII)
        val methodCode = if (method == ZipMethod.STORED) METHOD_STORED else METHOD_DEFLATED
        val offset = sink.position
        sink.write(localHeader(methodCode, 0, 0, 0, nameBytes))
        val dataStart = sink.position
        val crc = CRC32()
        var size = 0L
        if (method == ZipMethod.STORED) {
            write(CountingStream(sink, crc) { size += it })
        } else {
            val deflater = Deflater(level, true)
            try {
                val deflating = DeflaterOutputStream(Unclosable(sink), deflater, BUFFER_SIZE)
                write(CountingStream(deflating, crc) { size += it })
                deflating.finish()
            } finally {
                deflater.end()
            }
        }
        val compressedSize = sink.position - dataStart
        check(size <= MAX_SIZE && compressedSize <= MAX_SIZE && sink.position <= MAX_SIZE) { "entry too large for ZIP without ZIP64" }
        sink.patch(offset, localHeader(methodCode, crc.value, compressedSize, size, nameBytes))
        written += Written(nameBytes, methodCode, crc.value, compressedSize, size, offset)
    }

    /** Adds the entry [name] with [bytes] as its content. */
    @Throws(IOException::class)
    fun addBytes(name: String, bytes: ByteArray, method: ZipMethod = ZipMethod.DEFLATED) {
        add(name, method) { it.write(bytes) }
    }

    /** Writes the central directory and the end record. Nothing can be added afterwards. */
    @Throws(IOException::class)
    fun finish() {
        check(!finished) { "already finished" }
        finished = true
        val centralStart = sink.position
        for (entry in written) sink.write(centralHeader(entry))
        val centralSize = sink.position - centralStart
        check(sink.position <= MAX_SIZE) { "archive too large for ZIP without ZIP64" }
        val end = buffer(22)
            .putInt(SIG_END)
            .putShort(0).putShort(0)
            .putShort(written.size.toShort()).putShort(written.size.toShort())
            .putInt(centralSize.toInt()).putInt(centralStart.toInt())
            .putShort(0)
        sink.write(end.array())
        sink.flush()
    }

    private fun localHeader(method: Int, crc: Long, compressedSize: Long, size: Long, name: ByteArray): ByteArray =
        buffer(30 + name.size)
            .putInt(SIG_LOCAL)
            .putShort(versionNeeded(method).toShort())
            .putShort(0)
            .putShort(method.toShort())
            .putShort(DOS_TIME.toShort())
            .putShort(DOS_DATE.toShort())
            .putInt(crc.toInt())
            .putInt(compressedSize.toInt())
            .putInt(size.toInt())
            .putShort(name.size.toShort())
            .putShort(0)
            .put(name)
            .array()

    private fun centralHeader(entry: Written): ByteArray =
        buffer(46 + entry.name.size)
            .putInt(SIG_CENTRAL)
            .putShort(VERSION_MADE_BY.toShort())
            .putShort(versionNeeded(entry.method).toShort())
            .putShort(0)
            .putShort(entry.method.toShort())
            .putShort(DOS_TIME.toShort())
            .putShort(DOS_DATE.toShort())
            .putInt(entry.crc.toInt())
            .putInt(entry.compressedSize.toInt())
            .putInt(entry.size.toInt())
            .putShort(entry.name.size.toShort())
            .putShort(0)
            .putShort(0)
            .putShort(0)
            .putShort(0)
            .putInt(0)
            .putInt(entry.offset.toInt())
            .put(entry.name)
            .array()

    private class Written(
        val name: ByteArray,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val size: Long,
        val offset: Long,
    )

    /** Buffered, position-tracking output to the channel, with positional patches of earlier bytes. */
    private class Sink(private val channel: FileChannel) : OutputStream() {
        private val buffer = ByteArray(BUFFER_SIZE)
        private var used = 0
        var position = 0L
            private set

        override fun write(b: Int) {
            if (used == buffer.size) flush()
            buffer[used++] = b.toByte()
            position++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len >= buffer.size) {
                flush()
                writeFully(ByteBuffer.wrap(b, off, len))
            } else {
                if (len > buffer.size - used) flush()
                System.arraycopy(b, off, buffer, used, len)
                used += len
            }
            position += len
        }

        override fun flush() {
            if (used > 0) writeFully(ByteBuffer.wrap(buffer, 0, used))
            used = 0
        }

        fun patch(at: Long, bytes: ByteArray) {
            flush()
            val data = ByteBuffer.wrap(bytes)
            var p = at
            while (data.hasRemaining()) p += channel.write(data, p)
        }

        private fun writeFully(data: ByteBuffer) {
            while (data.hasRemaining()) channel.write(data)
        }
    }

    /** Counts and checksums the uncompressed bytes on their way to [target]. Closing it does nothing. */
    private class CountingStream(
        private val target: OutputStream,
        private val crc: CRC32,
        private val count: (Int) -> Unit,
    ) : OutputStream() {
        override fun write(b: Int) {
            crc.update(b)
            count(1)
            target.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            crc.update(b, off, len)
            count(len)
            target.write(b, off, len)
        }

        override fun close() = Unit
    }

    private class Unclosable(private val target: OutputStream) : OutputStream() {
        override fun write(b: Int) = target.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = target.write(b, off, len)
        override fun close() = Unit
    }

    companion object {
        /** Most entries in one archive (no ZIP64). */
        const val MAX_ENTRIES: Int = 0xFFFE

        private const val MAX_SIZE = 0xFFFF_FFFEL
        private const val SIG_LOCAL = 0x04034b50
        private const val SIG_CENTRAL = 0x02014b50
        private const val SIG_END = 0x06054b50
        private const val METHOD_STORED = 0
        private const val METHOD_DEFLATED = 8
        private const val VERSION_MADE_BY = 20 // MS-DOS host, ZIP 2.0: no Unix modes, so never a symlink.
        private const val DOS_TIME = 0 // 00:00:00
        private const val DOS_DATE = (0 shl 9) or (1 shl 5) or 1 // 1980-01-01
        private const val BUFFER_SIZE = 64 * 1024
        private val NAME_LIMITS = ZipLimits()

        private fun versionNeeded(method: Int) = if (method == METHOD_STORED) 10 else 20

        private fun buffer(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    }
}
