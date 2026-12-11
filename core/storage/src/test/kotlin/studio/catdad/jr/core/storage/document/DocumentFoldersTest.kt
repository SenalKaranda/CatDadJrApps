package studio.catdad.jr.core.storage.document

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.QuarantineStore
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.errorOrNull
import studio.catdad.jr.core.storage.testing.assertQuarantined
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Folder-form documents (00 §8.2): manifest with `.bak`, whole-folder quarantine, safe relative paths. */
@RunWith(RobolectricTestRunner::class)
class DocumentFoldersTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val quarantineRoot by lazy { File(temp.root, "quarantine") }
    private val quarantine by lazy { QuarantineStore(quarantineRoot, Dispatchers.IO) { 1_000L } }
    private val atomicFiles by lazy { AtomicFiles(Dispatchers.IO, quarantine) }
    private val folders by lazy { DocumentFolders(atomicFiles, quarantine, Dispatchers.IO) }
    private val creations by lazy { temp.newFolder("creations") }
    private val folder by lazy { File(creations, "0b6f4a52-5f43-4c1e-9d3a-2f7c8e1a9b40").apply { mkdirs() } }
    private val manifestFile by lazy { File(folder, "manifest.json") }
    private val manifestBak by lazy { File(folder, "manifest.json.bak") }

    private val format = DocumentFormat("sketchpad", currentVersion = 1)

    private fun write(app: String) = runBlocking {
        folders.writeManifest(folder, format, format.newManifest(app, 5L), buildJsonObject { put("paperId", JsonPrimitive("dots")) })
    }

    private fun read() = runBlocking { folders.readManifest(folder, format) }

    @Test
    fun `a written manifest reads back with the format's own fields`() {
        File(folder, "layer0.png").writeBytes(ByteArray(4))
        write("1.0.0").success()
        val opened = read().success()
        assertEquals(format.newManifest("1.0.0", 5L), opened.manifest)
        assertEquals("dots", opened.json["paperId"]!!.jsonPrimitive.content)
        assertFalse(manifestBak.exists())
        write("1.0.1").success()
        assertEquals("1.0.1", read().success().manifest.app)
        assertTrue(manifestBak.readText().contains("\"app\":\"1.0.0\""))
    }

    @Test
    fun `a bad manifest falls back to its bak and only the bad file is quarantined`() {
        write("1.0.0").success()
        write("1.0.1").success()
        manifestFile.writeText("{\"format\":")

        assertEquals("1.0.0", read().success().manifest.app)
        assertTrue(folder.isDirectory)
        assertEquals(manifestBak.readText(), manifestFile.readText())
        val item = runBlocking { quarantine.list() }.single()
        assertEquals(Rejection.MANIFEST_INVALID, item.reason)
        assertEquals(listOf("manifest.json"), item.entries.map { it.originalName })
    }

    @Test
    fun `when manifest and bak are both bad the whole folder is quarantined`() {
        File(folder, "layer0.png").writeBytes(ByteArray(4))
        write("1.0.0").success()
        write("1.0.1").success()
        manifestFile.writeText("[]")
        manifestBak.writeBytes(byteArrayOf(0xC3.toByte()))

        val id = read().assertQuarantined(Rejection.MANIFEST_INVALID)
        assertFalse(folder.exists())
        val entry = runBlocking { quarantine.inspect(id) }!!.entries.single()
        assertTrue(entry.isDirectory)
        assertEquals(folder.name, entry.originalName)
        assertEquals(3, entry.files)
        assertEquals(
            setOf("layer0.png", "manifest.json", "manifest.json.bak"),
            File(quarantineRoot, "$id/item-0").list()!!.toSet(),
        )
    }

    @Test
    fun `an unknown major version quarantines the whole folder even with a good bak`() {
        write("1.0.0").success()
        write("1.0.1").success()
        manifestFile.writeText(
            """{"format":"catdad.sketchpad","formatVersion":2,"minReaderVersion":2,"app":"9.0.0","created":1,"modified":2}""",
        )
        read().assertQuarantined(Rejection.VERSION_UNSUPPORTED)
        assertFalse(folder.exists())
        assertEquals(listOf(Rejection.VERSION_UNSUPPORTED), runBlocking { quarantine.list() }.map { it.reason })
    }

    @Test
    fun `a folder without any manifest is MANIFEST_MISSING and nothing is moved`() {
        File(folder, "layer0.png").writeBytes(ByteArray(4))
        read().assertRejected(Rejection.MANIFEST_MISSING)
        assertTrue(File(folder, "layer0.png").isFile)

        // Not a document folder at all, such as the folder of all documents: nothing in it may be moved either.
        write("1.0.0").success()
        runBlocking { folders.readManifest(creations, format) }.assertRejected(Rejection.MANIFEST_MISSING)
        assertTrue(manifestFile.isFile)
        assertTrue(File(folder, "layer0.png").isFile)
        assertEquals(0, runBlocking { quarantine.list() }.size)
    }

    @Test
    fun `a broken folder that holds other documents keeps them, only its bad manifests are quarantined`() {
        write("1.0.0").success()
        write("1.0.1").success()
        val child = File(folder, "pages/one").apply { mkdirs() }
        File(child, "manifest.json").writeBytes(format.encodeManifest(format.newManifest("1.0.0", 5L)))
        File(child, "layer0.png").writeBytes(ByteArray(4))
        manifestFile.writeText("[]")
        manifestBak.writeBytes(byteArrayOf(0xC3.toByte()))

        val id = read().assertQuarantined(Rejection.MANIFEST_INVALID)
        assertTrue(File(child, "manifest.json").isFile)
        assertTrue(File(child, "layer0.png").isFile)
        assertFalse(manifestFile.exists())
        assertFalse(manifestBak.exists())
        assertEquals(listOf("manifest.json", "manifest.json.bak"), runBlocking { quarantine.inspect(id) }!!.entries.map { it.originalName })
        assertEquals("1.0.0", runBlocking { folders.readManifest(child, format) }.success().manifest.app)
    }

    @Test
    fun `payload quarantine never moves a folder that holds other documents`() {
        write("1.0.0").success()
        File(folder, "sub").mkdirs()
        File(folder, "sub/manifest.json.bak").writeText("{}")
        runBlocking { folders.quarantine(folder, Rejection.IMAGE_CORRUPT) }.assertRejected(Rejection.FOLDER_HOLDS_DOCUMENTS)
        runBlocking { folders.quarantine(creations, Rejection.IMAGE_CORRUPT) }.assertRejected(Rejection.FOLDER_HOLDS_DOCUMENTS)
        assertTrue(manifestFile.isFile)
        assertEquals(0, runBlocking { quarantine.list() }.size)
    }

    @Test
    fun `payload quarantine waits for a manifest write that is in progress`() {
        write("1.0.0").success()
        val verifying = CountDownLatch(1)
        val release = CountDownLatch(1)
        val bytes = format.encodeManifest(format.newManifest("1.0.1", 6L))
        runBlocking {
            val writing = async(Dispatchers.IO) {
                atomicFiles.write(manifestFile, verify = { verifying.countDown(); release.await(10, TimeUnit.SECONDS); true }) { it.write(bytes) }
            }
            assertTrue(verifying.await(10, TimeUnit.SECONDS))
            val moving = async(Dispatchers.IO) { folders.quarantine(folder, Rejection.IMAGE_CORRUPT) }
            delay(300)
            // The quarantine holds the manifest's lock: it cannot move the folder in the middle of the write.
            assertFalse(moving.isCompleted)
            assertTrue(folder.isDirectory)
            release.countDown()
            writing.await().success()
            moving.await().success()
        }
        assertFalse(folder.exists())
    }

    @Test
    fun `an oversized or non-file manifest is quarantined`() {
        manifestFile.writeText("{\"pad\":\"" + "x".repeat(70_000) + "\"}")
        read().assertQuarantined(Rejection.MANIFEST_TOO_LARGE)

        File(folder, "manifest.json").mkdirs()
        read().assertQuarantined(Rejection.FILE_CORRUPT)
        assertEquals(2, runBlocking { quarantine.list() }.size)
    }

    @Test
    fun `a missing folder or a file is not found and nothing is quarantined`() {
        assertEquals(StorageError.NotFound, runBlocking { folders.readManifest(File(creations, "nope"), format) }.errorOrNull())
        val file = File(creations, "file").apply { writeText("x") }
        assertEquals(StorageError.NotFound, runBlocking { folders.readManifest(file, format) }.errorOrNull())
        assertTrue(file.exists())
        assertEquals(0, runBlocking { quarantine.list() }.size)
    }

    @Test
    fun `payload problems quarantine the whole folder`() {
        write("1.0.0").success()
        val item = runBlocking { folders.quarantine(folder, Rejection.IMAGE_CORRUPT) }.success()
        assertFalse(folder.exists())
        assertEquals(Rejection.IMAGE_CORRUPT, item.reason)
        assertEquals(listOf(true), item.entries.map { it.isDirectory })
    }

    @Test
    fun `an invalid manifest is a programming error when writing`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { folders.writeManifest(folder, format, format.newManifest("", 5L)) }
        }
        assertFalse(manifestFile.exists())
    }

    @Test
    fun `resolve accepts plain relative paths inside the folder`() {
        for (path in listOf("layer0.png", "layers/0.png", "a/b/c/d.json", "Thumb_1.webp", "x-y.z")) {
            assertEquals(path, File(folder, path.replace('/', File.separatorChar)), folders.resolve(folder, path))
        }
    }

    @Test
    fun `resolve refuses traversal, absolute, odd and over-long paths`() {
        val bad = listOf(
            "", ".", "..", "../x", "a/../b", "a/./b", "a//b", "/abs", "a/", "C:\\x", "C:x", "a\\b", "..\\x", ".hidden",
            "a.", "a/b.", "-x", "_x", "a b", "a\u0000b", "caf\u00e9", "a/b/c/d/e", "x".repeat(129), ("a/".repeat(200) + "a"),
            "a:b", "a*b", "a?b", "a\nb",
        )
        for (path in bad) assertNull(path, folders.resolve(folder, path))
    }

    @Test
    fun `resolve refuses a symlink that leads out of the folder`() {
        val outside = temp.newFolder("outside")
        val link = File(folder, "link").toPath()
        val created = try {
            Files.createSymbolicLink(link, outside.toPath())
            true
        } catch (e: IOException) {
            false
        } catch (e: UnsupportedOperationException) {
            false
        }
        assumeTrue("this host cannot create symlinks", created)
        assertNull(folders.resolve(folder, "link/secret.txt"))
        assertNull(folders.resolve(folder, "link"))
        // A dangling link is refused too: what it points to could appear later.
        Files.createSymbolicLink(File(folder, "dangling").toPath(), File(temp.root, "not-yet").toPath())
        assertNull(folders.resolve(folder, "dangling/x.png"))
        assertNotNull(folders.resolve(folder, "plain.txt"))
    }

    @Test
    fun `resolve works before the folder exists`() {
        val fresh = File(creations, "0d1e")
        assertEquals(File(fresh, "layers" + File.separator + "0.png"), folders.resolve(fresh, "layers/0.png"))
        assertNull(folders.resolve(fresh, "../x.png"))
    }
}
