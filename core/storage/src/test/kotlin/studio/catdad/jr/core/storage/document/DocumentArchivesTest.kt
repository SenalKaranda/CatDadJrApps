package studio.catdad.jr.core.storage.document

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.QuarantineEntry
import studio.catdad.jr.core.storage.QuarantineStore
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.errorOrNull
import studio.catdad.jr.core.storage.testing.ZipFixture
import studio.catdad.jr.core.storage.testing.assertQuarantined
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success
import studio.catdad.jr.core.storage.zip.ZipEntryAllowlist
import studio.catdad.jr.core.storage.zip.ZipMethod
import java.io.File
import java.io.RandomAccessFile

/** ZIP-form documents (00 §8.2, §8.3): manifest, `.bak` fallback, quarantine of unusable and unknown-major documents. */
@RunWith(RobolectricTestRunner::class)
class DocumentArchivesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val quarantineRoot by lazy { File(temp.root, "quarantine") }
    private val quarantine by lazy { QuarantineStore(quarantineRoot, Dispatchers.IO) { 1_000L } }
    private val archives by lazy { DocumentArchives(AtomicFiles(Dispatchers.IO, quarantine), quarantine) }
    private val docs by lazy { temp.newFolder("documents") }
    // A generated name, as the apps use: the quarantine keeps UUID-style names (and no other) for diagnostics.
    private val doc by lazy { File(docs, "0b6f4a52-5f43-4c1e-9d3a-2f7c8e1a9b40.cdpx") }
    private val bak by lazy { AtomicFiles.backupOf(doc) }

    private val format = DocumentFormat("pixelpad", currentVersion = 1)
    private val layout = ArchiveLayout(allowlist = ZipEntryAllowlist.of("pixels.bin" to "pixels.bin", "thumb.png" to "thumb.png"))

    private fun write(pixels: String, file: File = doc, manifest: DocumentManifest = format.newManifest("1.0.0", 5L)) =
        runBlocking {
            archives.write(file, format, layout) { zip ->
                zip.addBytes("manifest.json", format.encodeManifest(manifest))
                zip.addBytes("pixels.bin", pixels.toByteArray())
            }
        }

    private fun open(file: File = doc) = runBlocking { archives.open(file, format, layout) }

    private fun pixelsOf(result: StorageResult<OpenedDocument>): String =
        result.success().use { it.archive.readBytes("pixels.bin").success().decodeToString() }

    /** Writes [bytes] as a raw file, bypassing [AtomicFiles]. */
    private fun File.overwrite(bytes: ByteArray) = writeBytes(bytes)

    private fun File.truncate(size: Long) = RandomAccessFile(this, "rw").use { it.setLength(size) }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray =
        ZipFixture.zip { for ((name, data) in entries) entry(name, data) }

    private fun manifestBytes(formatVersion: Int, minReaderVersion: Int, id: String = "catdad.pixelpad") =
        """{"format":"$id","formatVersion":$formatVersion,"minReaderVersion":$minReaderVersion,"app":"9.0.0","created":1,"modified":2}"""
            .toByteArray()

    @Test
    fun `a written document opens with its manifest and payload`() {
        write("v1").success()
        open().success().use { opened ->
            assertEquals(format.newManifest("1.0.0", 5L), opened.manifest.manifest)
            assertEquals(listOf("manifest.json", "pixels.bin"), opened.archive.keys)
            assertEquals("v1", opened.archive.readBytes("pixels.bin").success().decodeToString())
        }
        assertFalse(bak.exists())
    }

    @Test
    fun `each save keeps the previous good version as bak`() {
        write("v1").success()
        write("v2").success()
        assertEquals("v2", pixelsOf(open()))
        assertEquals("v1", pixelsOf(open(bak)))
    }

    @Test
    fun `a save that does not verify changes nothing`() {
        write("v1").success()
        write("v2").success()
        val noManifest = runBlocking { archives.write(doc, format, layout) { it.addBytes("pixels.bin", "v3".toByteArray()) } }
        noManifest.assertRejected(Rejection.WRITE_NOT_VERIFIED)
        val unknownEntry = runBlocking {
            archives.write(doc, format, layout) { zip ->
                zip.addBytes("manifest.json", format.encodeManifest(format.newManifest("1.0.0", 5L)))
                zip.addBytes("notes.txt", "x".toByteArray())
            }
        }
        unknownEntry.assertRejected(Rejection.WRITE_NOT_VERIFIED)
        assertEquals("v2", pixelsOf(open()))
        assertEquals("v1", pixelsOf(open(bak)))
        assertEquals(setOf(doc.name, bak.name), docs.list()!!.toSet())
    }

    @Test
    fun `an OpenRaster-like layout keeps its manifest under catdad and mimetype first`() {
        val ora = File(docs, "drawing.ora")
        val sketch = DocumentFormat("sketchpad", currentVersion = 1)
        val oraLayout = ArchiveLayout(
            manifestEntry = "catdad/manifest.json",
            allowlist = ZipEntryAllowlist.of("mimetype" to "mimetype", "stack.xml" to "stack.xml", "data/layer0.png" to "layer0.png"),
        )
        runBlocking {
            archives.write(ora, sketch, oraLayout) { zip ->
                zip.addBytes("mimetype", "image/openraster".toByteArray(), ZipMethod.STORED)
                zip.addBytes("stack.xml", "<image/>".toByteArray())
                zip.addBytes("data/layer0.png", ByteArray(8))
                zip.addBytes("catdad/manifest.json", sketch.encodeManifest(sketch.newManifest("2.0.0", 7L)))
            }
        }.success()
        assertEquals("mimetypeimage/openraster", ora.readBytes().copyOfRange(30, 54).decodeToString())
        runBlocking { archives.open(ora, sketch, oraLayout) }.success().use { opened ->
            assertEquals("catdad.sketchpad", opened.manifest.manifest.format)
            assertEquals(setOf("mimetype", "stack.xml", "layer0.png", "manifest.json"), opened.archive.keys.toSet())
        }
    }

    @Test
    fun `a bad document falls back to its bak, which is restored, and the bad one is quarantined`() {
        write("v1").success()
        write("v2").success()
        doc.truncate(doc.length() / 2)

        assertEquals("v1", pixelsOf(open()))
        assertArrayEquals(bak.readBytes(), doc.readBytes())
        val item = runBlocking { quarantine.list() }.single()
        assertEquals(Rejection.ZIP_TRUNCATED, item.reason)
        assertEquals(QuarantineStore.ORIGIN_DOCUMENT, item.origin)
        assertEquals(listOf(doc.name), item.entries.map { it.originalName })
        // The restored primary opens on its own now.
        assertEquals("v1", pixelsOf(open()))
        assertEquals(1, runBlocking { quarantine.list() }.size)
    }

    @Test
    fun `a missing document falls back to its bak`() {
        write("v1").success()
        write("v2").success()
        assertTrue(doc.delete())
        assertEquals("v1", pixelsOf(open()))
        assertTrue(doc.exists())
        assertEquals(0, runBlocking { quarantine.list() }.size)
    }

    @Test
    fun `when document and bak are both bad both are quarantined`() {
        write("v1").success()
        write("v2").success()
        doc.truncate(10)
        bak.overwrite(zipOf("manifest.json" to manifestBytes(1, 1), "../evil.sh" to ByteArray(3)))

        val id = open().assertQuarantined(Rejection.ZIP_TRUNCATED)
        assertFalse(doc.exists())
        assertFalse(bak.exists())
        val item = runBlocking { quarantine.inspect(id) }!!
        assertEquals(listOf(doc.name, bak.name), item.entries.map { it.originalName })
        assertEquals(listOf(10L, File(quarantineRoot, "$id/item-1").length()), item.entries.map { it.bytes })
        assertTrue(File(quarantineRoot, "$id/reason.json").readText().contains("\"reason\":\"zip.truncated\""))
    }

    @Test
    fun `an unknown major version is quarantined with its bak, never answered with the bak`() {
        write("v1").success()
        write("v2").success()
        // A newer app wrote this document and says this version cannot read it.
        doc.overwrite(zipOf("manifest.json" to manifestBytes(formatVersion = 2, minReaderVersion = 2), "pixels.bin" to "v9".toByteArray()))

        val id = open().assertQuarantined(Rejection.VERSION_UNSUPPORTED)
        assertFalse(doc.exists())
        assertFalse(bak.exists())
        val item = runBlocking { quarantine.inspect(id) }!!
        assertEquals(Rejection.VERSION_UNSUPPORTED, item.reason)
        assertEquals(
            listOf(
                QuarantineEntry("item-0", false, doc.name, File(quarantineRoot, "$id/item-0").length(), 1),
                QuarantineEntry("item-1", false, bak.name, File(quarantineRoot, "$id/item-1").length(), 1),
            ),
            item.entries,
        )
        assertTrue(item.entries.all { it.bytes > 0 })
        assertTrue(File(quarantineRoot, "$id/reason.json").readText().contains("\"reason\":\"document.version-unsupported\""))
    }

    @Test
    fun `an unknown major in the bak is quarantined too`() {
        bak.overwrite(zipOf("manifest.json" to manifestBytes(formatVersion = 3, minReaderVersion = 2)))
        open().assertQuarantined(Rejection.VERSION_UNSUPPORTED)
        assertFalse(bak.exists())
    }

    @Test
    fun `a newer minor version opens and is flagged`() {
        doc.overwrite(zipOf("manifest.json" to manifestBytes(formatVersion = 2, minReaderVersion = 1), "pixels.bin" to "v9".toByteArray()))
        open().success().use { opened ->
            assertTrue(opened.manifest.fromNewerVersion)
            assertEquals("v9", opened.archive.readBytes("pixels.bin").success().decodeToString())
        }
    }

    @Test
    fun `missing, oversized, foreign and invalid manifests are quarantined with their reason`() {
        val cases = listOf(
            zipOf("pixels.bin" to ByteArray(4)) to Rejection.MANIFEST_MISSING,
            zipOf("manifest.json" to ZipFixture.incompressible(70_000)) to Rejection.MANIFEST_TOO_LARGE,
            zipOf("manifest.json" to manifestBytes(1, 1, id = "catdad.sketchpad")) to Rejection.FORMAT_MISMATCH,
            zipOf("manifest.json" to "{\"format\":".toByteArray()) to Rejection.MANIFEST_INVALID,
            zipOf("manifest.json" to manifestBytes(1, 1), "../../shared_prefs/x.xml" to ByteArray(1)) to Rejection.ZIP_ENTRY_NAME,
            zipOf("manifest.json" to manifestBytes(1, 1), "classes.dex" to ByteArray(1)) to Rejection.ZIP_UNEXPECTED_ENTRY,
            "not a zip".toByteArray() to Rejection.ZIP_NOT_ZIP,
        )
        for ((bytes, reason) in cases) {
            doc.overwrite(bytes)
            open().assertQuarantined(reason)
            assertFalse(doc.exists())
        }
        assertEquals(cases.size, runBlocking { quarantine.list() }.size)
    }

    @Test
    fun `a missing document is not found`() {
        assertEquals(StorageError.NotFound, open().errorOrNull())
    }

    @Test
    fun `payload problems found later quarantine the document and its bak`() {
        write("v1").success()
        write("v2").success()
        val item = runBlocking { archives.quarantine(doc, Rejection.IMAGE_CORRUPT) }.success()
        assertEquals(listOf(doc.name, bak.name), item.entries.map { it.originalName })
        assertEquals(emptyList<String>(), docs.list()!!.toList())
    }

    @Test
    fun `the writer is deterministic and refuses names the reader would refuse`() {
        write("same").success()
        val first = doc.readBytes()
        write("same", file = File(docs, "copy.cdpx")).success()
        assertArrayEquals(first, File(docs, "copy.cdpx").readBytes())

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { archives.write(doc, format, layout) { zip -> zip.addBytes("../evil", ByteArray(1)) } }
        }
        assertArrayEquals(first, doc.readBytes())
        assertEquals(setOf(doc.name, "copy.cdpx"), docs.list()!!.toSet())
    }
}
