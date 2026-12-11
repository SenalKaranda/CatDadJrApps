package studio.catdad.jr.core.storage.zip

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.errorOrNull
import studio.catdad.jr.core.storage.testing.ZipFixture
import studio.catdad.jr.core.storage.testing.ZipFixture.Companion.STORED
import studio.catdad.jr.core.storage.testing.ZipFixture.Companion.extraField
import studio.catdad.jr.core.storage.testing.ZipFixture.Companion.incompressible
import studio.catdad.jr.core.storage.testing.ZipFixture.Companion.zip
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success
import java.io.File
import java.io.IOException
import java.io.InputStream

/** The hardened ZIP reader against crafted archives (00 §8.3; WP-C04 acceptance: zip-slip, zip-bomb, duplicates, headers, truncation). */
@RunWith(RobolectricTestRunner::class)
class SafeZipArchiveTest {

    @get:Rule
    val temp = TemporaryFolder()

    /** Maps every name to a key built from it (test only: real formats list their names). */
    private val anyName = ZipEntryAllowlist { name -> name.lowercase().replace('/', '_') }

    private fun file(bytes: ByteArray): File = temp.newFile().apply { writeBytes(bytes) }

    private fun open(
        bytes: ByteArray,
        limits: ZipLimits = ZipLimits(),
        allowlist: ZipEntryAllowlist = anyName,
        unknown: UnknownEntries = UnknownEntries.REJECT,
    ): StorageResult<SafeZipArchive> = SafeZipArchive.open(file(bytes), allowlist, limits, unknown).also {
        (it as? StorageResult.Success)?.value?.let(closeLater::add)
    }

    private val closeLater = mutableListOf<SafeZipArchive>()

    @org.junit.After
    fun closeAll() = closeLater.forEach(SafeZipArchive::close)

    private fun rejects(expected: Rejection, limits: ZipLimits = ZipLimits(), block: ZipFixture.() -> Unit) {
        open(zip(block), limits).assertRejected(expected)
    }

    // ---- Valid archives --------------------------------------------------------------------------------------

    @Test
    fun `reads stored and deflated entries through their keys`() {
        val png = incompressible(3000)
        val archive = open(
            zip {
                entry("manifest.json", """{"a":1}""".toByteArray())
                entry("data/layer0.png", png) { method = STORED; versionNeeded = 10 }
            },
            allowlist = ZipEntryAllowlist.of("manifest.json" to "manifest", "data/layer0.png" to "layer-0"),
        ).success()
        assertEquals(listOf("manifest", "layer-0"), archive.keys)
        assertEquals("""{"a":1}""", archive.readBytes("manifest").success().decodeToString())
        assertArrayEquals(png, archive.readBytes("layer-0").success())
        assertEquals(3000L, archive.declaredSize("layer-0"))
    }

    @Test
    fun `an empty archive opens and has no entries`() {
        assertEquals(emptyList<String>(), open(zip { }).success().keys)
    }

    @Test
    fun `folder entries are checked but not delivered`() {
        val archive = open(zip { entry("data/", ByteArray(0)) { method = STORED; externalAttributes = 0x10 }; entry("data/a.txt", "x".toByteArray()) }).success()
        assertEquals(listOf("data_a.txt"), archive.keys)
    }

    @Test
    fun `extractAll writes only generated names`() {
        val dir = temp.newFolder("staging")
        val archive = open(
            zip { entry("data/layer0.png", "pixels".toByteArray()) },
            allowlist = ZipEntryAllowlist { name -> Regex("data/layer([0-9]{1,3})[.]png").matchEntire(name)?.let { "layer-${it.groupValues[1]}" } },
        ).success()
        val files = archive.extractAll(dir).success()
        assertEquals(setOf("layer-0"), files.keys)
        assertEquals(listOf("layer-0"), dir.list()!!.toList())
        assertEquals(listOf("staging"), temp.root.list()!!.filter { !it.startsWith("junit") })
        assertEquals("pixels", files.getValue("layer-0").readText())
    }

    // ---- Zip-slip: names ----------------------------------------------------------------------------------------

    @Test
    fun `zip-slip names are rejected`() {
        val evil = listOf(
            "../evil.txt",
            "a/../../evil.txt",
            "..",
            ".",
            "./a.txt",
            "a/./b.txt",
            "a//b.txt",
            "/etc/passwd",
            "/abs.txt",
            "C:\\evil.txt",
            "C:/evil.txt",
            "C:evil.txt",
            "\\evil.txt",
            "a\\..\\..\\evil.txt",
            "..\\evil.txt",
            "evil\u0000.txt",
            "evil.txt\u0000.png",
            "a b.txt",
            "tab\t.txt",
            "line\n.txt",
            "...",
            "a/.../b.txt",
        )
        for (name in evil) {
            open(zip { entry(name, "x".toByteArray()) }).assertRejected(Rejection.ZIP_ENTRY_NAME)
        }
    }

    @Test
    fun `non-ASCII and over-long names are rejected`() {
        open(zip { entry("é.txt", "x".toByteArray()) { nameBytes = "é.txt".toByteArray(Charsets.UTF_8); flags = 0x0800 } })
            .assertRejected(Rejection.ZIP_ENTRY_NAME)
        open(zip { entry("a".repeat(256), "x".toByteArray()) }).assertRejected(Rejection.ZIP_ENTRY_NAME)
        open(zip { entry((1..9).joinToString("/") { "d$it" }, "x".toByteArray()) }).assertRejected(Rejection.ZIP_ENTRY_NAME)
        open(zip { entry("", "x".toByteArray()) }).assertRejected(Rejection.ZIP_ENTRY_NAME)
    }

    @Test
    fun `a slip name hidden in the local header is a header mismatch`() {
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("aa/b.txt", "x".toByteArray()) { localNameBytes = "../b.txt".toByteArray() } }
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("b.txt", "x".toByteArray()) { localNameBytes = "../../b.txt".toByteArray() } }
    }

    @Test
    fun `symlink and special entries are rejected`() {
        val unix = 3 shl 8 or 20
        rejects(Rejection.ZIP_SPECIAL_ENTRY) {
            entry("link", "/etc/passwd".toByteArray()) { method = STORED; versionMadeBy = unix; externalAttributes = 0xA1FFL shl 16 }
        }
        rejects(Rejection.ZIP_SPECIAL_ENTRY) { entry("dev", ByteArray(0)) { method = STORED; versionMadeBy = unix; externalAttributes = 0x21B6L shl 16 } }
        rejects(Rejection.ZIP_SPECIAL_ENTRY) { entry("fifo", ByteArray(0)) { method = STORED; versionMadeBy = unix; externalAttributes = 0x11B6L shl 16 } }
        rejects(Rejection.ZIP_SPECIAL_ENTRY) { entry("sock", ByteArray(0)) { method = STORED; versionMadeBy = unix; externalAttributes = 0xC1B6L shl 16 } }
        // A symlink even when the host byte claims DOS.
        rejects(Rejection.ZIP_SPECIAL_ENTRY) { entry("link2", "x".toByteArray()) { externalAttributes = 0xA1FFL shl 16 } }
        // DOS volume label and device attributes.
        rejects(Rejection.ZIP_SPECIAL_ENTRY) { entry("label", ByteArray(0)) { externalAttributes = 0x08 } }
        // A file name with folder attributes, and a folder with content.
        rejects(Rejection.ZIP_SPECIAL_ENTRY) { entry("notadir", "x".toByteArray()) { externalAttributes = 0x10 } }
        rejects(Rejection.ZIP_SPECIAL_ENTRY) { entry("dir/", "x".toByteArray()) { method = STORED } }
        // A regular Unix file is fine.
        open(zip { entry("ok.txt", "x".toByteArray()) { versionMadeBy = unix; externalAttributes = 0x81A4L shl 16 } }).success()
    }

    // ---- Duplicates --------------------------------------------------------------------------------------------

    @Test
    fun `duplicate names are rejected, also ignoring case`() {
        rejects(Rejection.ZIP_DUPLICATE_ENTRY) { entry("a.txt", "1".toByteArray()); entry("a.txt", "2".toByteArray()) }
        rejects(Rejection.ZIP_DUPLICATE_ENTRY) { entry("A.txt", "1".toByteArray()); entry("a.txt", "2".toByteArray()) }
        rejects(Rejection.ZIP_DUPLICATE_ENTRY) { entry("Data/x.png", "1".toByteArray()); entry("data/X.PNG", "2".toByteArray()) }
    }

    @Test
    fun `a name that is both a file and a folder is rejected`() {
        rejects(Rejection.ZIP_DUPLICATE_ENTRY) { entry("a", "1".toByteArray()); entry("a/b.txt", "2".toByteArray()) }
        rejects(Rejection.ZIP_DUPLICATE_ENTRY) { entry("a/b.txt", "1".toByteArray()); entry("A", "2".toByteArray()) }
        rejects(Rejection.ZIP_DUPLICATE_ENTRY) { entry("a/", ByteArray(0)) { method = STORED }; entry("a/", ByteArray(0)) { method = STORED } }
    }

    @Test
    fun `two names mapped to one key are rejected`() {
        val allowlist = ZipEntryAllowlist { if (it.endsWith(".png")) "layer" else null }
        open(zip { entry("a.png", "1".toByteArray()); entry("b.png", "2".toByteArray()) }, allowlist = allowlist)
            .assertRejected(Rejection.ZIP_DUPLICATE_ENTRY)
    }

    // ---- Zip bombs -------------------------------------------------------------------------------------------

    @Test
    fun `a high compression ratio is rejected before inflating`() {
        val zeros = ByteArray(2 * 1024 * 1024)
        rejects(Rejection.ZIP_COMPRESSION_RATIO) { entry("bomb.bin", zeros) }
        // Formats whose spec replaces the ratio cap with exact per-entry caps (PixelPad .cdpx) can turn it off.
        val archive = open(zip { entry("cel.bin", zeros) }, ZipLimits(maxCompressionRatio = null)).success()
        assertEquals(zeros.size, archive.readBytes("cel.bin").success().size)
    }

    @Test
    fun `small entries are exempt from the ratio cap`() {
        open(zip { entry("blank.json", ByteArray(60 * 1024)) }).success().readBytes("blank.json").success()
    }

    @Test
    fun `an entry over the per-entry cap is rejected before inflating`() {
        rejects(Rejection.ZIP_ENTRY_TOO_LARGE, ZipLimits(maxEntryBytes = 1000)) { entry("big.bin", incompressible(1001)) }
    }

    @Test
    fun `entries over the total cap are rejected before inflating`() {
        rejects(Rejection.ZIP_TOTAL_TOO_LARGE, ZipLimits(maxEntryBytes = 1000, maxTotalBytes = 2500)) {
            entry("a.bin", incompressible(1000, 1))
            entry("b.bin", incompressible(1000, 2))
            entry("c.bin", incompressible(1000, 3))
        }
    }

    @Test
    fun `the total cap counts the bytes actually inflated, re-reads included`() {
        val archive = open(
            zip { entry("a.bin", incompressible(1000, 1)); entry("b.bin", incompressible(1000, 2)) },
            ZipLimits(maxEntryBytes = 1000, maxTotalBytes = 2500),
        ).success()
        archive.readBytes("a.bin").success()
        archive.readBytes("b.bin").success()
        archive.readBytes("a.bin").assertRejected(Rejection.ZIP_TOTAL_TOO_LARGE)
    }

    @Test
    fun `too many entries are rejected before the central directory is parsed`() {
        rejects(Rejection.ZIP_TOO_MANY_ENTRIES) { repeat(513) { entry("e$it.txt", "x".toByteArray()) } }
        // The count comes from the end record: a lying count with a short directory is caught by the layout.
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()); endEntryCount = 2 }
        open(zip { repeat(512) { entry("e$it.txt", "x".toByteArray()) } }).success()
    }

    @Test
    fun `a header that under-declares the size stops output at the declared size`() {
        val real = ByteArray(1024 * 1024) { 7 }
        val archive = open(zip { entry("lie.bin", real) { size = 1000 } }, ZipLimits(maxCompressionRatio = null)).success()
        var delivered = 0L
        val result = archive.read("lie.bin") { stream ->
            val buffer = ByteArray(64 * 1024)
            try {
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    delivered += n
                }
            } catch (e: IOException) {
                // The consumer swallows the error: the result must still be a failure.
            }
            "consumer finished"
        }
        result.assertRejected(Rejection.ZIP_SIZE_MISMATCH)
        assertTrue("delivered $delivered bytes", delivered <= 1000)
    }

    @Test
    fun `a header that over-declares the size is rejected at the end`() {
        val archive = open(zip { entry("short.bin", incompressible(1000)) { size = 2000 } }).success()
        archive.readBytes("short.bin").assertRejected(Rejection.ZIP_SIZE_MISMATCH)
    }

    @Test
    fun `a stored entry whose sizes differ is rejected`() {
        rejects(Rejection.ZIP_SIZE_MISMATCH) { entry("s.bin", incompressible(100)) { method = STORED; size = 200; localSize = 200 } }
    }

    @Test
    fun `a caller cap below the declared size is rejected before inflating`() {
        val archive = open(zip { entry("a.bin", incompressible(100)) }).success()
        archive.readBytes("a.bin", maxBytes = 99).assertRejected(Rejection.ZIP_ENTRY_TOO_LARGE)
        assertEquals(100, archive.readBytes("a.bin", maxBytes = 100).success().size)
    }

    @Test
    fun `an archive over the size cap is rejected`() {
        rejects(Rejection.ZIP_ARCHIVE_TOO_LARGE, ZipLimits(maxArchiveBytes = 200)) { entry("a.bin", incompressible(300)) }
    }

    // ---- Central directory and local headers ----------------------------------------------------------------

    @Test
    fun `local headers that disagree with the central directory are rejected`() {
        val data = "hello".toByteArray()
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("a.txt", data) { localCrc = 1 } }
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("a.txt", data) { localSize = 4 } }
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("a.txt", data) { localCompressedSize = 3 } }
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("a.txt", data) { localMethod = STORED } }
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("a.txt", data) { localFlags = 0x0002 } }
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("a.txt", data) { localTime = 1 } }
        rejects(Rejection.ZIP_HEADER_MISMATCH) { entry("a.txt", data) { localNameBytes = "b.txt".toByteArray() } }
    }

    @Test
    fun `overlapping entries are rejected`() {
        // Two central records for the same local data (the classic overlapping-file zip bomb).
        rejects(Rejection.ZIP_LAYOUT) {
            entry("a.txt", "hello".toByteArray())
            entry("b.txt", "hello".toByteArray()) { centralOffset = 0 }
        }
    }

    @Test
    fun `data before, between or after the entries is rejected`() {
        rejects(Rejection.ZIP_LAYOUT) { prefix = "MZ polyglot".toByteArray(); entry("a.txt", "x".toByteArray()) }
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()) { after = ByteArray(5) }; entry("b.txt", "y".toByteArray()) }
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()) { after = ByteArray(5) } }
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()); beforeEnd = ByteArray(3) }
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()); trailer = "appended".toByteArray() }
        // A local entry that the central directory leaves out.
        rejects(Rejection.ZIP_LAYOUT) { entry("hidden.txt", "x".toByteArray()) { inCentralDirectory = false }; entry("a.txt", "y".toByteArray()) }
    }

    @Test
    fun `a central directory offset or size that does not fit is rejected`() {
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()); endCentralOffset = 1 }
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()); endCentralSize = 10 }
    }

    @Test
    fun `an ambiguous end record is rejected`() {
        // The comment holds a second end record whose own comment also reaches the end of the file.
        val fakeEnd = byteArrayOf(0x50, 0x4b, 0x05, 0x06) + ByteArray(16) + byteArrayOf(0, 0)
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()); comment = fakeEnd }
    }

    // ---- Truncated and broken archives ------------------------------------------------------------------------

    @Test
    fun `truncated archives are rejected`() {
        val whole = zip { entry("a.bin", incompressible(5000)); entry("b.bin", incompressible(5000, 2)) }
        for (length in listOf(10, 100, whole.size / 2, whole.size - 1)) {
            open(whole.copyOf(length)).assertRejected(Rejection.ZIP_TRUNCATED)
        }
    }

    @Test
    fun `truncated deflate data is rejected while reading`() {
        val full = ZipFixture.deflate(incompressible(10_000))
        val archive = open(zip { entry("a.bin", incompressible(10_000)) { raw = full.copyOf(full.size / 2) } }).success()
        archive.readBytes("a.bin").assertRejected(Rejection.ZIP_TRUNCATED)
    }

    @Test
    fun `garbage after the deflate stream inside an entry is rejected`() {
        val data = "hello hello hello".toByteArray()
        val archive = open(zip { entry("a.txt", data) { raw = ZipFixture.deflate(data) + ByteArray(4) } }).success()
        archive.readBytes("a.txt").assertRejected(Rejection.ZIP_CORRUPT_DATA)
    }

    @Test
    fun `broken deflate data is rejected while reading`() {
        val archive = open(zip { entry("a.bin", ByteArray(100)) { raw = ByteArray(40) { 0xFF.toByte() } } }).success()
        archive.readBytes("a.bin").assertRejected(Rejection.ZIP_CORRUPT_DATA)
    }

    @Test
    fun `a wrong CRC is rejected, even if the consumer stops early`() {
        val archive = open(zip { entry("a.txt", "hello".toByteArray()) { crc = 1234 } }).success()
        archive.readBytes("a.txt").assertRejected(Rejection.ZIP_CRC_MISMATCH)
        archive.read("a.txt") { it.read() }.assertRejected(Rejection.ZIP_CRC_MISMATCH)
    }

    @Test
    fun `a consumer that closes the stream early is safe and the entry is still checked`() {
        // A parser that stops at its end marker and closes the stream (`use`), leaving bytes after the marker, on a
        // deflated entry that is larger than the reader's 16 KiB buffer.
        val data = incompressible(40 * 1024) + "IEND".toByteArray() + incompressible(24 * 1024, seed = 2)
        val parser: (InputStream) -> Int = { input ->
            input.use { stream ->
                var count = 0
                var last = 0
                while (true) {
                    val b = stream.read()
                    if (b < 0) break
                    count++
                    last = (last shl 8) or b
                    if (last == 0x49454E44) break // "IEND"
                }
                count
            }
        }
        val archive = open(
            zip {
                entry("good.bin", data)
                entry("bad-crc.bin", data) { crc = 1234 }
                entry("bad-size.bin", data) { size = data.size - 1L }
            },
            ZipLimits(maxCompressionRatio = null),
        ).success()
        assertTrue(ZipFixture.deflate(data).size > 16 * 1024)

        assertEquals(40 * 1024 + 4, archive.read("good.bin", block = parser).success())
        // The rest is read after the close, so a wrong CRC or size is found all the same.
        archive.read("bad-crc.bin", block = parser).assertRejected(Rejection.ZIP_CRC_MISMATCH)
        archive.read("bad-size.bin", block = parser).assertRejected(Rejection.ZIP_SIZE_MISMATCH)
        // The archive still works afterwards.
        assertArrayEquals(data, archive.readBytes("good.bin").success())
        // A stream kept past its block fails with an IOException, not the ended inflater's NullPointerException.
        val kept = archive.read("good.bin") { it }.success()
        assertThrows(IOException::class.java) { kept.read() }
    }

    @Test
    fun `files that are not ZIP archives are rejected`() {
        open(ByteArray(0)).assertRejected(Rejection.ZIP_NOT_ZIP)
        open("just some text, long enough to have an end record".toByteArray()).assertRejected(Rejection.ZIP_NOT_ZIP)
        open(incompressible(4096)).assertRejected(Rejection.ZIP_NOT_ZIP)
    }

    @Test
    fun `a missing file is not found, a folder is not a ZIP`() {
        assertEquals(StorageError.NotFound, SafeZipArchive.open(File(temp.root, "nope.zip"), anyName).errorOrNull())
        SafeZipArchive.open(temp.newFolder(), anyName).assertRejected(Rejection.ZIP_NOT_ZIP)
    }

    // ---- Unsupported features -------------------------------------------------------------------------------

    @Test
    fun `encryption, data descriptors, other methods and ZIP64 are rejected`() {
        val data = "x".toByteArray()
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { flags = 0x0001 } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { flags = 0x0008 } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { flags = 0x0040 } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { method = 12; raw = data } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { versionNeeded = 45 } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { extra = extraField(0x0001, ByteArray(16)) } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { localExtra = extraField(0x0001, ByteArray(16)) } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { extra = extraField(0x7075, byteArrayOf(1, 0, 0, 0, 0) + "../x".toByteArray()) } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { extra = extraField(0x9901, ByteArray(7)) } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { size = 0xFFFF_FFFFL } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data) { diskStart = 1 } }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data); endDisk = 1 }
        rejects(Rejection.ZIP_UNSUPPORTED) { entry("a.txt", data); endEntryCount = 1; endEntriesOnDisk = 2 }
    }

    @Test
    fun `malformed extra fields are rejected, harmless ones are ignored`() {
        rejects(Rejection.ZIP_LAYOUT) { entry("a.txt", "x".toByteArray()) { extra = byteArrayOf(0x55, 0x54, 9, 0) } }
        open(zip { entry("a.txt", "x".toByteArray()) { extra = extraField(0x5455, ByteArray(5)); localExtra = extraField(0x5455, ByteArray(9)) } })
            .success().readBytes("a.txt").success()
    }

    // ---- Allowlist ----------------------------------------------------------------------------------------------

    @Test
    fun `entries outside the allowlist are rejected by default`() {
        val allowlist = ZipEntryAllowlist.of("manifest.json" to "manifest")
        open(zip { entry("manifest.json", "{}".toByteArray()); entry("payload.exe", "MZ".toByteArray()) }, allowlist = allowlist)
            .assertRejected(Rejection.ZIP_UNEXPECTED_ENTRY)
    }

    @Test
    fun `skipped entries are checked but never inflated`() {
        val allowlist = ZipEntryAllowlist.of("manifest.json" to "manifest")
        val archive = open(
            zip {
                entry("manifest.json", "{}".toByteArray())
                // Would break every cap if it were read: a 1000:1 bomb with a lying header.
                entry("extra/bomb.bin", ByteArray(4 * 1024 * 1024)) { size = 10 }
            },
            allowlist = allowlist,
            unknown = UnknownEntries.SKIP,
        ).success()
        assertEquals(listOf("manifest"), archive.keys)
        assertFalse("extra_bomb.bin" in archive)
        // Skipped entries still get every name and layout check.
        open(zip { entry("manifest.json", "{}".toByteArray()); entry("../x", "y".toByteArray()) }, allowlist = allowlist, unknown = UnknownEntries.SKIP)
            .assertRejected(Rejection.ZIP_ENTRY_NAME)
    }

    @Test
    fun `invalid keys from the allowlist reject the archive instead of crashing`() {
        open(zip { entry("a.txt", "x".toByteArray()) }, allowlist = ZipEntryAllowlist { "../$it" }).assertRejected(Rejection.ZIP_ENTRY_NAME)
        open(zip { entry("a.txt", "x".toByteArray()) }, allowlist = ZipEntryAllowlist { error("boom") }).assertRejected(Rejection.ZIP_ENTRY_NAME)
    }

    @Test
    fun `a missing entry is a typed failure`() {
        open(zip { entry("a.txt", "x".toByteArray()) }).success().readBytes("nope").assertRejected(Rejection.ZIP_MISSING_ENTRY)
    }

    @Test
    fun `the allowlist helper refuses bad names and keys`() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { ZipEntryAllowlist.of("../a" to "a") }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { ZipEntryAllowlist.of("a" to "A") }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { ZipEntryAllowlist.of("a" to "k", "b" to "k") }
    }
}
