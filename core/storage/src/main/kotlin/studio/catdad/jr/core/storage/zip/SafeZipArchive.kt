package studio.catdad.jr.core.storage.zip

import studio.catdad.jr.core.storage.FileOps
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.SafeNames
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.ioFailure
import studio.catdad.jr.core.storage.notFound
import studio.catdad.jr.core.storage.rejected
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * A ZIP container from an untrusted source, checked before anything is inflated (00 §8.3).
 *
 * [open] reads only the end record, the central directory and the local headers, and rejects the archive unless all
 * of this holds:
 * - one unambiguous end record at the end of the file; no ZIP64, no multi-disk archive;
 * - at most [ZipLimits.maxEntries] entries, counted before the central directory is parsed;
 * - every entry name is relative and made of `A-Z a-z 0-9 . _ -` segments: no absolute path, `..`, backslash, drive
 *   letter, NUL or other control character ([ZipNames]); no two names equal ignoring case, and no name both a file and
 *   a folder;
 * - no symlink, device, pipe or socket entries (Unix mode or DOS attributes); folders are empty;
 * - only stored and deflated entries; no encryption, no data descriptors, no ZIP64 or Unicode-path extra fields;
 * - every local header matches its central-directory record (versions, flags, method, time, CRC, sizes, name);
 * - the entries are contiguous from offset 0 and the central directory follows the last one: no prefix, gap, overlap
 *   or trailing data (this defeats overlapping-entry zip bombs and polyglot files);
 * - every entry is in the caller's [ZipEntryAllowlist] ([UnknownEntries.REJECT]) or is skipped and never inflated
 *   ([UnknownEntries.SKIP]);
 * - the declared sizes respect the per-entry, total and ratio caps.
 *
 * Reading then counts the bytes actually inflated and never trusts a header: output stops at the declared size (a
 * header that under-declares is a [Rejection.ZIP_SIZE_MISMATCH] as soon as one byte more comes out), at the caller's
 * cap, at the archive's total cap and at the ratio cap; the CRC and the exact sizes are checked at the end of every
 * entry. Nothing is ever written to a path built from an entry name: [extractAll] uses the allowlist keys.
 *
 * Not thread-safe; every call blocks, so use it on an IO dispatcher and [close] it when done. Failures are typed
 * [StorageResult]s with content-free [Rejection] codes; nothing throws on content.
 */
class SafeZipArchive private constructor(
    private val channel: FileChannel,
    private val limits: ZipLimits,
    private val entriesByKey: Map<String, Entry>,
) : Closeable {

    /** The keys of the allowed entries, in archive order. */
    val keys: List<String> = entriesByKey.keys.toList()

    private var inflatedTotal = 0L
    private var closed = false

    /** True if the archive has the entry with [key]. */
    operator fun contains(key: String): Boolean = key in entriesByKey

    /** The size the headers declare for [key]: already within the caps, and enforced while reading. */
    fun declaredSize(key: String): Long? = entriesByKey[key]?.uncompressedSize

    /** The whole entry [key], if it is at most [maxBytes]. */
    fun readBytes(key: String, maxBytes: Int = minOf(limits.maxEntryBytes, Int.MAX_VALUE - 8L).toInt()): StorageResult<ByteArray> {
        val entry = entriesByKey[key] ?: return rejected(Rejection.ZIP_MISSING_ENTRY)
        if (entry.uncompressedSize > maxBytes) return rejected(Rejection.ZIP_ENTRY_TOO_LARGE)
        return read(key, maxBytes.toLong()) { stream ->
            val bytes = ByteArray(entry.uncompressedSize.toInt())
            var filled = 0
            while (filled < bytes.size) {
                val n = stream.read(bytes, filled, bytes.size - filled)
                if (n < 0) break
                filled += n
            }
            bytes
        }
    }

    /** Copies the entry [key] to [out] (which stays open); returns the byte count. */
    fun copyTo(key: String, out: OutputStream, maxBytes: Long = limits.maxEntryBytes): StorageResult<Long> =
        read(key, maxBytes) { stream -> stream.copyTo(out) }

    /**
     * Runs [block] on a stream of the entry [key], with at most [maxBytes] of output. After [block] returns, the rest
     * of the entry is read too, so the sizes and the CRC are always checked: a violation anywhere (also one that
     * [block] caught) gives a [StorageResult.Failure], never the block's value. [block] may stop early and may close
     * the stream (closing it is harmless: the archive owns it and still reads the rest); it must not keep it. An
     * [IOException] from [block] that is not a violation is [StorageError.Io][studio.catdad.jr.core.storage.StorageError.Io];
     * other exceptions from [block] propagate, unless a violation was found first.
     */
    fun <T> read(key: String, maxBytes: Long = limits.maxEntryBytes, block: (InputStream) -> T): StorageResult<T> {
        check(!closed) { "archive is closed" }
        val entry = entriesByKey[key] ?: return rejected(Rejection.ZIP_MISSING_ENTRY)
        if (entry.uncompressedSize > maxBytes) return rejected(Rejection.ZIP_ENTRY_TOO_LARGE)
        val stream = EntryStream(entry, maxBytes)
        try {
            val value = try {
                block(stream)
            } catch (e: IOException) {
                return stream.violation?.let { rejected(it) } ?: ioFailure()
            } catch (e: Exception) {
                // A parser may turn the violation it hit into its own exception: the violation is the answer.
                stream.violation?.let { return rejected(it) }
                throw e
            }
            try {
                stream.drain()
            } catch (e: IOException) {
                return stream.violation?.let { rejected(it) } ?: ioFailure()
            } catch (e: RuntimeException) {
                // Only this reader runs here, on untrusted bytes: whatever breaks is the entry's fault, never a crash.
                return rejected(stream.violation ?: Rejection.ZIP_CORRUPT_DATA)
            }
            stream.violation?.let { return rejected(it) }
            return StorageResult.Success(value)
        } finally {
            stream.release()
        }
    }

    /**
     * Writes every allowed entry to `directory/<key>` (never a name from the archive) and returns the files by key.
     * [directory] must exist and should be an empty staging folder of the caller's; on failure everything written so
     * far is deleted.
     */
    fun extractAll(directory: File): StorageResult<Map<String, File>> {
        val written = LinkedHashMap<String, File>()
        var ok = false
        try {
            for (key in keys) {
                val target = File(directory, key)
                if (FileOps.exists(target)) return rejected(Rejection.ZIP_DUPLICATE_ENTRY)
                val result = try {
                    target.outputStream().use { out -> copyTo(key, out) }
                } catch (e: IOException) {
                    return ioFailure()
                } finally {
                    written[key] = target
                }
                if (result is StorageResult.Failure) return result
            }
            ok = true
            return StorageResult.Success(written.toMap())
        } finally {
            if (!ok) written.values.forEach { it.delete() }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        channel.close()
    }

    internal class Entry(
        val name: String,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val dataOffset: Long,
    )

    /**
     * One entry's bytes, with every cap enforced on the bytes actually produced. Closing it does nothing: [read] owns
     * it, reads what the consumer left ([drain]) and frees the inflater afterwards ([release]).
     */
    private inner class EntryStream(private val entry: Entry, maxBytes: Long) : InputStream() {
        private val cap = minOf(maxBytes, entry.uncompressedSize)
        private val inflater: Inflater? = if (entry.method == METHOD_DEFLATED) Inflater(true) else null
        private val end = entry.dataOffset + entry.compressedSize
        private var position = entry.dataOffset
        private val input = ByteArray(BUFFER_SIZE)
        private val crc = CRC32()
        private var produced = 0L
        private var fedDummyByte = false
        private var atEnd = false
        private var released = false
        var violation: Rejection? = null
            private set

        override fun read(): Int {
            val one = ByteArray(1)
            while (true) {
                val n = read(one, 0, 1)
                if (n < 0) return -1
                if (n == 1) return one[0].toInt() and 0xFF
            }
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException()
            // A stream kept past its block: an IOException, never the ended inflater's NullPointerException.
            if (released) throw IOException("entry stream used after its block")
            violation?.let { throw ZipViolation(it) }
            if (atEnd) return -1
            if (len == 0) return 0
            // Never produce more than one byte past the cap: that byte proves the header lied or the cap is hit.
            val allowed = minOf(len.toLong(), cap - produced + 1).toInt()
            val n = if (inflater == null) readStored(b, off, allowed) else readDeflated(inflater, b, off, allowed)
            if (n < 0) {
                finish()
                return -1
            }
            produced += n
            inflatedTotal += n
            if (produced > entry.uncompressedSize) fail(Rejection.ZIP_SIZE_MISMATCH)
            if (produced > cap) fail(Rejection.ZIP_ENTRY_TOO_LARGE)
            if (inflatedTotal > limits.maxTotalBytes) fail(Rejection.ZIP_TOTAL_TOO_LARGE)
            val ratio = limits.maxCompressionRatio
            if (inflater != null && ratio != null && produced > limits.ratioGraceBytes &&
                produced > entry.compressedSize * ratio
            ) {
                fail(Rejection.ZIP_COMPRESSION_RATIO)
            }
            crc.update(b, off, n)
            return n
        }

        private fun readStored(b: ByteArray, off: Int, len: Int): Int {
            val remaining = end - position
            if (remaining <= 0) return -1
            val n = channel.read(ByteBuffer.wrap(b, off, minOf(len.toLong(), remaining).toInt()), position)
            if (n <= 0) fail(Rejection.ZIP_TRUNCATED)
            position += n
            return n
        }

        private fun readDeflated(inflater: Inflater, b: ByteArray, off: Int, len: Int): Int {
            while (true) {
                val n = try {
                    inflater.inflate(b, off, len)
                } catch (e: DataFormatException) {
                    fail(Rejection.ZIP_CORRUPT_DATA)
                }
                if (n > 0) return n
                if (inflater.finished()) return -1
                if (inflater.needsDictionary()) fail(Rejection.ZIP_CORRUPT_DATA)
                if (!inflater.needsInput()) fail(Rejection.ZIP_CORRUPT_DATA)
                val remaining = end - position
                when {
                    remaining > 0 -> {
                        val n2 = channel.read(ByteBuffer.wrap(input, 0, minOf(input.size.toLong(), remaining).toInt()), position)
                        if (n2 <= 0) fail(Rejection.ZIP_TRUNCATED)
                        position += n2
                        inflater.setInput(input, 0, n2)
                    }
                    // zlib may need one extra byte to finish a raw deflate stream, as java.util.zip.ZipFile knows;
                    // finish() then checks that it was not consumed.
                    !fedDummyByte -> {
                        fedDummyByte = true
                        inflater.setInput(ByteArray(1))
                    }
                    else -> fail(Rejection.ZIP_TRUNCATED)
                }
            }
        }

        private fun finish() {
            if (inflater != null) {
                val consumed = inflater.bytesRead
                if (consumed < entry.compressedSize) fail(Rejection.ZIP_CORRUPT_DATA)
                if (consumed > entry.compressedSize) fail(Rejection.ZIP_TRUNCATED)
            } else if (position != end) {
                fail(Rejection.ZIP_TRUNCATED)
            }
            if (produced != entry.uncompressedSize) fail(Rejection.ZIP_SIZE_MISMATCH)
            if (crc.value != entry.crc) fail(Rejection.ZIP_CRC_MISMATCH)
            atEnd = true
        }

        /** Reads what the consumer left, so that sizes and CRC are always checked. */
        fun drain() {
            if (violation != null || atEnd) return
            val scratch = ByteArray(BUFFER_SIZE)
            while (true) {
                if (read(scratch, 0, scratch.size) < 0) return
            }
        }

        private fun fail(reason: Rejection): Nothing {
            violation = reason
            throw ZipViolation(reason)
        }

        /** A consumer that closes early (`use { }`, a parser that stops at its end marker) must not end the inflater. */
        override fun close() = Unit

        /** Frees the inflater; called by [read] once the entry is fully checked. Later reads throw [IOException]. */
        fun release() {
            if (released) return
            released = true
            inflater?.end()
        }
    }

    /** A rule broken while reading an entry. An [IOException] so that stream consumers pass it on; no message. */
    private class ZipViolation(val reason: Rejection) : IOException()

    /** A rule broken while opening. No message, no stack trace: it never leaves this file. */
    private class Reject(val reason: Rejection) : Exception(null, null, false, false)

    companion object {
        private const val SIG_LOCAL = 0x04034b50
        private const val SIG_CENTRAL = 0x02014b50
        private const val SIG_END = 0x06054b50
        private const val SIG_ZIP64_LOCATOR = 0x07064b50
        private const val END_SIZE = 22
        private const val CENTRAL_SIZE = 46
        private const val LOCAL_SIZE = 30
        private const val ZIP64_LOCATOR_SIZE = 20
        private const val METHOD_STORED = 0
        private const val METHOD_DEFLATED = 8
        private const val MAX_VERSION_NEEDED = 20

        /** General-purpose flag bits that may be set: deflate options (1, 2) and UTF-8 names (11). */
        private const val ALLOWED_FLAGS = 0x0002 or 0x0004 or 0x0800

        /** Extra fields that would change sizes, names or encryption for other readers: ZIP64, Unicode path, AES, strong encryption. */
        private val FORBIDDEN_EXTRA_IDS = setOf(0x0001, 0x7075, 0x9901, 0x0017)

        private const val UNIX_TYPE_MASK = 0xF000
        private const val UNIX_REGULAR = 0x8000
        private const val UNIX_DIRECTORY = 0x4000
        private const val DOS_DIRECTORY = 0x10
        private const val DOS_VOLUME_LABEL = 0x08
        private const val DOS_DEVICE = 0x40
        private const val BUFFER_SIZE = 16 * 1024

        /**
         * Opens [file] and checks it (see the class comment). [allowlist] maps the format's entry names to keys;
         * [unknownEntries] says what happens to other entries. The caller must [close] a successful result.
         */
        fun open(
            file: File,
            allowlist: ZipEntryAllowlist,
            limits: ZipLimits = ZipLimits(),
            unknownEntries: UnknownEntries = UnknownEntries.REJECT,
        ): StorageResult<SafeZipArchive> {
            if (!FileOps.exists(file)) return notFound()
            if (!FileOps.isRegularFile(file)) return rejected(Rejection.ZIP_NOT_ZIP)
            val channel = try {
                FileChannel.open(file.toPath(), StandardOpenOption.READ)
            } catch (e: IOException) {
                return ioFailure()
            }
            var opened = false
            try {
                val entries = Parser(channel, limits).parse(allowlist, unknownEntries)
                opened = true
                return StorageResult.Success(SafeZipArchive(channel, limits, entries))
            } catch (e: Reject) {
                return rejected(e.reason)
            } catch (e: IOException) {
                return ioFailure()
            } finally {
                if (!opened) channel.close()
            }
        }

        private class Central(
            val name: String,
            val nameBytes: ByteArray,
            val versionNeeded: Int,
            val flags: Int,
            val method: Int,
            val time: Int,
            val date: Int,
            val crc: Long,
            val compressedSize: Long,
            val uncompressedSize: Long,
            val localOffset: Long,
            val isFolder: Boolean,
        ) {
            /** Set by the layout check: where the entry's data starts. */
            var dataOffset: Long = -1
        }

        private class Parser(private val channel: FileChannel, private val limits: ZipLimits) {
            private val size = channel.size()

            fun parse(allowlist: ZipEntryAllowlist, unknownEntries: UnknownEntries): Map<String, Entry> {
                if (size > limits.maxArchiveBytes) throw Reject(Rejection.ZIP_ARCHIVE_TOO_LARGE)
                val endPos = findEnd()
                val end = readAt(endPos, END_SIZE)
                val disk = end.u16(4)
                val centralDisk = end.u16(6)
                val entriesOnDisk = end.u16(8)
                val entryCount = end.u16(10)
                val centralSize = end.u32(12)
                val centralOffset = end.u32(16)
                if (disk == 0xFFFF || centralDisk == 0xFFFF || entriesOnDisk == 0xFFFF || entryCount == 0xFFFF ||
                    centralSize == 0xFFFF_FFFFL || centralOffset == 0xFFFF_FFFFL
                ) {
                    throw Reject(Rejection.ZIP_UNSUPPORTED)
                }
                if (disk != 0 || centralDisk != 0 || entriesOnDisk != entryCount) throw Reject(Rejection.ZIP_UNSUPPORTED)
                if (endPos >= ZIP64_LOCATOR_SIZE && readAt(endPos - ZIP64_LOCATOR_SIZE, 4).int == SIG_ZIP64_LOCATOR) {
                    throw Reject(Rejection.ZIP_UNSUPPORTED)
                }
                if (entryCount > limits.maxEntries) throw Reject(Rejection.ZIP_TOO_MANY_ENTRIES)
                if (centralOffset + centralSize != endPos) throw Reject(Rejection.ZIP_LAYOUT)
                val maxCentral = entryCount.toLong() *
                    (CENTRAL_SIZE + limits.maxNameBytes + limits.maxExtraFieldBytes + limits.maxCommentBytes)
                if (centralSize > maxCentral) throw Reject(Rejection.ZIP_LAYOUT)

                val records = parseCentral(readAt(centralOffset, centralSize.toInt()), entryCount)
                checkLayout(records, centralOffset)
                return mapEntries(records, allowlist, unknownEntries)
            }

            /** The one end-of-central-directory record whose comment reaches exactly to the end of the file. */
            private fun findEnd(): Long {
                if (size < END_SIZE) throw Reject(notZipOrTruncated())
                val tailLength = minOf(size, (END_SIZE + limits.maxCommentBytes).toLong()).toInt()
                val tailStart = size - tailLength
                val tail = readAt(tailStart, tailLength)
                var found = -1L
                var sawSignature = false
                for (i in tailLength - END_SIZE downTo 0) {
                    if (tail.getInt(i) != SIG_END) continue
                    sawSignature = true
                    val commentLength = tail.getShort(i + 20).toInt() and 0xFFFF
                    if (i + END_SIZE + commentLength != tailLength) continue
                    if (found >= 0) throw Reject(Rejection.ZIP_LAYOUT)
                    found = tailStart + i
                }
                // An end record that does not reach the end of the file means data was appended after it.
                if (found < 0) throw Reject(if (sawSignature) Rejection.ZIP_LAYOUT else notZipOrTruncated())
                return found
            }

            /** A file that starts like a ZIP but has no end record was cut off. */
            private fun notZipOrTruncated(): Rejection =
                if (size >= 4 && readAt(0, 4).int == SIG_LOCAL) Rejection.ZIP_TRUNCATED else Rejection.ZIP_NOT_ZIP

            private fun parseCentral(cd: ByteBuffer, count: Int): List<Central> {
                val paths = ZipPathSet()
                val records = ArrayList<Central>(count)
                var p = 0
                repeat(count) {
                    if (p + CENTRAL_SIZE > cd.limit() || cd.getInt(p) != SIG_CENTRAL) throw Reject(Rejection.ZIP_LAYOUT)
                    val versionNeeded = cd.u16(p + 6)
                    val flags = cd.u16(p + 8)
                    val method = cd.u16(p + 10)
                    val time = cd.u16(p + 12)
                    val date = cd.u16(p + 14)
                    val crc = cd.u32(p + 16)
                    val compressedSize = cd.u32(p + 20)
                    val uncompressedSize = cd.u32(p + 24)
                    val nameLength = cd.u16(p + 28)
                    val extraLength = cd.u16(p + 30)
                    val commentLength = cd.u16(p + 32)
                    val diskStart = cd.u16(p + 34)
                    val external = cd.u32(p + 38)
                    val localOffset = cd.u32(p + 42)
                    val recordEnd = p.toLong() + CENTRAL_SIZE + nameLength + extraLength + commentLength
                    if (recordEnd > cd.limit()) throw Reject(Rejection.ZIP_LAYOUT)
                    val nameBytes = cd.bytes(p + CENTRAL_SIZE, nameLength)
                    val extra = cd.bytes(p + CENTRAL_SIZE + nameLength, extraLength)
                    p = recordEnd.toInt()

                    if (compressedSize == 0xFFFF_FFFFL || uncompressedSize == 0xFFFF_FFFFL ||
                        localOffset == 0xFFFF_FFFFL || diskStart != 0
                    ) {
                        throw Reject(Rejection.ZIP_UNSUPPORTED)
                    }
                    checkFlagsAndMethod(versionNeeded, flags, method)
                    if (extraLength > limits.maxExtraFieldBytes || commentLength > limits.maxCommentBytes) {
                        throw Reject(Rejection.ZIP_UNSUPPORTED)
                    }
                    checkExtra(extra)
                    val name = ZipNames.decode(nameBytes, limits) ?: throw Reject(Rejection.ZIP_ENTRY_NAME)
                    val isFolder = name.endsWith("/")
                    checkType(external, isFolder, uncompressedSize)
                    if (method == METHOD_STORED && compressedSize != uncompressedSize) throw Reject(Rejection.ZIP_SIZE_MISMATCH)
                    if (!paths.add(name)) throw Reject(Rejection.ZIP_DUPLICATE_ENTRY)
                    records += Central(
                        name, nameBytes, versionNeeded, flags, method, time, date, crc,
                        compressedSize, uncompressedSize, localOffset, isFolder,
                    )
                }
                if (p != cd.limit()) throw Reject(Rejection.ZIP_LAYOUT)
                return records
            }

            private fun checkFlagsAndMethod(versionNeeded: Int, flags: Int, method: Int) {
                if (flags and ALLOWED_FLAGS.inv() != 0) throw Reject(Rejection.ZIP_UNSUPPORTED)
                if (method != METHOD_STORED && method != METHOD_DEFLATED) throw Reject(Rejection.ZIP_UNSUPPORTED)
                if (versionNeeded > MAX_VERSION_NEEDED) throw Reject(Rejection.ZIP_UNSUPPORTED)
            }

            /** Extra fields must be well formed and none may change how other readers see the entry. */
            private fun checkExtra(extra: ByteArray) {
                val buffer = ByteBuffer.wrap(extra).order(ByteOrder.LITTLE_ENDIAN)
                var p = 0
                while (p < extra.size) {
                    if (p + 4 > extra.size) throw Reject(Rejection.ZIP_LAYOUT)
                    val id = buffer.u16(p)
                    val length = buffer.u16(p + 2)
                    if (p + 4 + length > extra.size) throw Reject(Rejection.ZIP_LAYOUT)
                    if (id in FORBIDDEN_EXTRA_IDS) throw Reject(Rejection.ZIP_UNSUPPORTED)
                    p += 4 + length
                }
            }

            /** Regular files and empty folders only; the attributes must agree with the name. */
            private fun checkType(external: Long, isFolder: Boolean, uncompressedSize: Long) {
                val unixMode = ((external ushr 16) and 0xFFFF).toInt()
                val unixType = unixMode and UNIX_TYPE_MASK
                if (unixType != 0 && unixType != UNIX_REGULAR && unixType != UNIX_DIRECTORY) {
                    throw Reject(Rejection.ZIP_SPECIAL_ENTRY)
                }
                val dos = (external and 0xFF).toInt()
                if (dos and (DOS_VOLUME_LABEL or DOS_DEVICE) != 0) throw Reject(Rejection.ZIP_SPECIAL_ENTRY)
                val saysFolder = unixType == UNIX_DIRECTORY || dos and DOS_DIRECTORY != 0
                val saysFile = unixType == UNIX_REGULAR
                if (isFolder && (saysFile || uncompressedSize != 0L)) throw Reject(Rejection.ZIP_SPECIAL_ENTRY)
                if (!isFolder && saysFolder) throw Reject(Rejection.ZIP_SPECIAL_ENTRY)
            }

            /** Local headers match the central directory; entries are contiguous from 0 up to the central directory. */
            private fun checkLayout(records: List<Central>, centralOffset: Long) {
                var expected = 0L
                for (record in records) {
                    if (record.localOffset != expected) throw Reject(Rejection.ZIP_LAYOUT)
                    val local = readAt(record.localOffset, LOCAL_SIZE)
                    if (local.getInt(0) != SIG_LOCAL) throw Reject(Rejection.ZIP_HEADER_MISMATCH)
                    val nameLength = local.u16(26)
                    val extraLength = local.u16(28)
                    if (local.u16(4) != record.versionNeeded || local.u16(6) != record.flags ||
                        local.u16(8) != record.method || local.u16(10) != record.time || local.u16(12) != record.date ||
                        local.u32(14) != record.crc || local.u32(18) != record.compressedSize ||
                        local.u32(22) != record.uncompressedSize || nameLength != record.nameBytes.size
                    ) {
                        throw Reject(Rejection.ZIP_HEADER_MISMATCH)
                    }
                    if (extraLength > limits.maxExtraFieldBytes) throw Reject(Rejection.ZIP_UNSUPPORTED)
                    val nameAndExtra = readAt(record.localOffset + LOCAL_SIZE, nameLength + extraLength)
                    if (!nameAndExtra.bytes(0, nameLength).contentEquals(record.nameBytes)) {
                        throw Reject(Rejection.ZIP_HEADER_MISMATCH)
                    }
                    checkExtra(nameAndExtra.bytes(nameLength, extraLength))
                    val dataOffset = record.localOffset + LOCAL_SIZE + nameLength + extraLength
                    expected = dataOffset + record.compressedSize
                    if (expected > centralOffset) throw Reject(Rejection.ZIP_LAYOUT)
                    record.dataOffset = dataOffset
                }
                if (expected != centralOffset) throw Reject(Rejection.ZIP_LAYOUT)
            }

            private fun mapEntries(
                records: List<Central>,
                allowlist: ZipEntryAllowlist,
                unknownEntries: UnknownEntries,
            ): Map<String, Entry> {
                val entries = LinkedHashMap<String, Entry>()
                var declaredTotal = 0L
                for (record in records) {
                    if (record.isFolder) continue
                    val key = try {
                        allowlist.keyFor(record.name)
                    } catch (e: RuntimeException) {
                        throw Reject(Rejection.ZIP_ENTRY_NAME)
                    }
                    if (key == null) {
                        if (unknownEntries == UnknownEntries.REJECT) throw Reject(Rejection.ZIP_UNEXPECTED_ENTRY)
                        continue
                    }
                    if (!SafeNames.isKey(key)) throw Reject(Rejection.ZIP_ENTRY_NAME)
                    if (key in entries) throw Reject(Rejection.ZIP_DUPLICATE_ENTRY)
                    if (record.uncompressedSize > limits.maxEntryBytes) throw Reject(Rejection.ZIP_ENTRY_TOO_LARGE)
                    val ratio = limits.maxCompressionRatio
                    if (ratio != null && record.method == METHOD_DEFLATED && record.uncompressedSize > limits.ratioGraceBytes &&
                        record.uncompressedSize > record.compressedSize * ratio
                    ) {
                        throw Reject(Rejection.ZIP_COMPRESSION_RATIO)
                    }
                    declaredTotal += record.uncompressedSize
                    if (declaredTotal > limits.maxTotalBytes) throw Reject(Rejection.ZIP_TOTAL_TOO_LARGE)
                    entries[key] = Entry(
                        name = record.name,
                        method = record.method,
                        crc = record.crc,
                        compressedSize = record.compressedSize,
                        uncompressedSize = record.uncompressedSize,
                        dataOffset = record.dataOffset,
                    )
                }
                return entries
            }

            /** Exactly [length] bytes at [position], or a [Reject] if the file ends first. */
            private fun readAt(position: Long, length: Int): ByteBuffer {
                if (position < 0 || length < 0 || position + length > size) throw Reject(Rejection.ZIP_TRUNCATED)
                val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
                var at = position
                while (buffer.hasRemaining()) {
                    val n = channel.read(buffer, at)
                    if (n < 0) throw Reject(Rejection.ZIP_TRUNCATED)
                    at += n
                }
                buffer.flip()
                return buffer.order(ByteOrder.LITTLE_ENDIAN)
            }
        }

        private fun ByteBuffer.u16(index: Int): Int = getShort(index).toInt() and 0xFFFF

        private fun ByteBuffer.u32(index: Int): Long = getInt(index).toLong() and 0xFFFF_FFFFL

        private fun ByteBuffer.bytes(index: Int, length: Int): ByteArray {
            val out = ByteArray(length)
            for (i in 0 until length) out[i] = get(index + i)
            return out
        }
    }
}
