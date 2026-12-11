package studio.catdad.jr.core.storage.zip

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.storage.testing.ZipFixture.Companion.incompressible
import studio.catdad.jr.core.storage.testing.success
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/** The deterministic ZIP writer: output the hardened reader and java.util.zip both accept, with no fields we don't control. */
@RunWith(RobolectricTestRunner::class)
class ZipWriterTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val layer = incompressible(20_000)

    private fun write(file: File = temp.newFile(), block: ZipWriter.() -> Unit): File {
        FileOutputStream(file).use { out -> ZipWriter(out.channel).apply(block).finish() }
        return file
    }

    private fun ora(): ZipWriter.() -> Unit = {
        addBytes("mimetype", "image/openraster".toByteArray(), ZipMethod.STORED)
        addBytes("stack.xml", "<image/>".toByteArray())
        add("data/layer0.png", ZipMethod.STORED) { it.write(layer) }
        add("catdad/manifest.json") { out -> repeat(100) { out.write("""{"k":$it}""".toByteArray()) } }
    }

    @Test
    fun `the same entries give the same bytes`() {
        assertArrayEquals(write(block = ora()).readBytes(), write(block = ora()).readBytes())
    }

    @Test
    fun `the hardened reader accepts the output`() {
        val archive = SafeZipArchive.open(
            write(block = ora()),
            ZipEntryAllowlist.of(
                "mimetype" to "mimetype",
                "stack.xml" to "stack",
                "data/layer0.png" to "layer-0",
                "catdad/manifest.json" to "manifest",
            ),
        ).success()
        archive.use {
            assertEquals(listOf("mimetype", "stack", "layer-0", "manifest"), it.keys)
            assertArrayEquals(layer, it.readBytes("layer-0").success())
            assertEquals((0 until 100).joinToString("") { i -> """{"k":$i}""" }, it.readBytes("manifest").success().decodeToString())
        }
    }

    @Test
    fun `java util zip reads the output, with no extra fields and a fixed time`() {
        ZipFile(write(block = ora())).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(listOf("mimetype", "stack.xml", "data/layer0.png", "catdad/manifest.json"), entries.map { it.name })
            for (entry in entries) {
                assertNull(entry.extra)
                assertNull(entry.comment)
                assertEquals(1980, java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(entry.time), java.time.ZoneId.systemDefault()).year)
            }
            assertEquals("image/openraster", zip.getInputStream(zip.getEntry("mimetype")).readBytes().decodeToString())
            assertArrayEquals(layer, zip.getInputStream(zip.getEntry("data/layer0.png")).readBytes())
            assertNull(zip.comment)
        }
    }

    @Test
    fun `an OpenRaster mimetype is stored first, readable at a fixed offset`() {
        val bytes = write(block = ora()).readBytes()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x04034b50, header.getInt(0))
        assertEquals(0, header.getShort(8).toInt()) // method: stored
        assertEquals(0, header.getShort(28).toInt()) // no extra field
        assertEquals("mimetype", String(bytes, 30, 8))
        assertEquals("image/openraster", String(bytes, 38, 16))
    }

    @Test
    fun `bad or duplicate names are programming errors`() {
        for (name in listOf("../x", "/x", "a\\b", "C:/x", "a/", "", "a b")) {
            assertThrows(IllegalArgumentException::class.java) { write { addBytes(name, ByteArray(1)) } }
        }
        assertThrows(IllegalArgumentException::class.java) { write { addBytes("a.txt", ByteArray(1)); addBytes("A.TXT", ByteArray(1)) } }
        assertThrows(IllegalArgumentException::class.java) { write { addBytes("a", ByteArray(1)); addBytes("a/b", ByteArray(1)) } }
    }

    @Test
    fun `the channel must be empty`() {
        val file = temp.newFile().apply { writeBytes(ByteArray(3)) }
        FileOutputStream(file, true).use { out -> assertThrows(IllegalArgumentException::class.java) { ZipWriter(out.channel) } }
    }

    @Test
    fun `nothing can be added after finish`() {
        FileOutputStream(temp.newFile()).use { out ->
            val writer = ZipWriter(out.channel)
            writer.finish()
            assertThrows(IllegalStateException::class.java) { writer.addBytes("a", ByteArray(1)) }
        }
    }
}
