package studio.catdad.jr.core.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.storage.testing.assertQuarantined
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success
import java.io.File
import java.io.IOException
import java.lang.reflect.Modifier
import java.util.concurrent.Executors

/** Atomic writes with a verified `.bak`, and recovery on read (00 §8.4; WP-C04 acceptance: `.bak` fallback, both bad → quarantine). */
@RunWith(RobolectricTestRunner::class)
class AtomicFilesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val executor = Executors.newFixedThreadPool(2) { Thread(it, "storage-io") }
    private val io = executor.asCoroutineDispatcher()

    @After
    fun stop() {
        executor.shutdownNow()
    }

    private val quarantine by lazy { QuarantineStore(temp.newFolder("quarantine"), io) { 1_000L } }
    private val files by lazy { AtomicFiles(io, quarantine) }
    private val dir by lazy { temp.newFolder("doc") }
    private val doc by lazy { File(dir, "doc.json") }
    private val bak get() = AtomicFiles.backupOf(doc)

    /** A "format": good content is `v<number>`. */
    private val parse: (File) -> StorageResult<String> = { file ->
        val text = file.readText()
        if (Regex("v[0-9]+").matches(text)) StorageResult.Success(text) else rejected(Rejection.FILE_CORRUPT)
    }
    private val verify: (File) -> Boolean = { parse(it) is StorageResult.Success }

    private fun write(text: String, keepBackup: Boolean = true): StorageResult<Unit> =
        runBlocking { files.writeBytes(doc, text.toByteArray(), keepBackup, verify) }

    private fun read(): StorageResult<String> = runBlocking { files.read(doc, parse = parse) }

    private fun leftovers(): List<String> = dir.list()!!.filter { it.endsWith(".tmp") }

    @Test
    fun `writes keep the previous good version as bak`() {
        write("v1").success()
        assertEquals("v1", doc.readText())
        assertFalse(bak.exists())
        write("v2").success()
        assertEquals("v2", doc.readText())
        assertEquals("v1", bak.readText())
        write("v3").success()
        assertEquals("v3", doc.readText())
        assertEquals("v2", bak.readText())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `every write path needs a verify callback`() {
        // A default verify of { true } would let an unchecked, possibly broken file replace the last good .bak.
        // Kotlin compiles default arguments into a synthetic `<name>${'$'}default` method: no write function may have one.
        val methods = AtomicFiles::class.java.declaredMethods.filter { it.name.startsWith("write") }
        assertEquals(emptyList<String>(), methods.map { it.name }.filter { it.endsWith("${'$'}default") })
        // And no overload without one: write takes verify and writer, writeBytes takes verify.
        val public = methods.filter { Modifier.isPublic(it.modifiers) }
        assertEquals(setOf("write", "writeBytes"), public.map { it.name }.toSet())
        for (method in public) {
            val callbacks = method.parameterTypes.count { it == Function1::class.java }
            assertEquals(method.toString(), if (method.name == "write") 2 else 1, callbacks)
        }
    }

    @Test
    fun `a write that fails verification changes nothing`() {
        write("v1").success()
        write("v2").success()
        write("garbage").assertRejected(Rejection.WRITE_NOT_VERIFIED)
        runBlocking { files.writeBytes(doc, "v9".toByteArray()) { error("verifier crashed") } }.assertRejected(Rejection.WRITE_NOT_VERIFIED)
        assertEquals("v2", doc.readText())
        assertEquals("v1", bak.readText())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `a bad current version never replaces the good backup`() {
        write("v1").success()
        write("v2").success()
        doc.writeText("bit rot")
        write("v3").success()
        assertEquals("v3", doc.readText())
        assertEquals("v1", bak.readText())
    }

    @Test
    fun `without keepBackup an old backup is removed`() {
        write("v1").success()
        write("v2").success()
        write("v3", keepBackup = false).success()
        assertEquals("v3", doc.readText())
        assertFalse(bak.exists())
    }

    @Test
    fun `an IO error while writing leaves the old version and no temp file`() {
        write("v1").success()
        val result = runBlocking { files.write(doc, verify = verify) { out -> out.write("v2-partial".toByteArray()); throw IOException("disk full") } }
        assertEquals(StorageError.Io, result.errorOrNull())
        assertEquals("v1", doc.readText())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `a programming error in the writer propagates after cleanup`() {
        assertThrows(IllegalStateException::class.java) { runBlocking { files.write(doc, verify = verify) { error("bug") } } }
        assertEquals(emptyList<String>(), leftovers())
        assertFalse(doc.exists())
    }

    @Test
    fun `temp files of an interrupted write are removed by the next write`() {
        dir.mkdirs()
        val stale = File(dir, ".doc.json.0123456789abcdef.tmp").apply { writeText("half") }
        val unrelated = File(dir, ".other.json.0123456789abcdef.tmp").apply { writeText("keep") }
        write("v1").success()
        assertFalse(stale.exists())
        assertTrue(unrelated.exists())
    }

    @Test
    fun `read returns the primary`() {
        write("v1").success()
        write("v2").success()
        assertEquals("v2", read().success())
    }

    @Test
    fun `a bad primary falls back to the backup, which is restored`() {
        write("v1").success()
        write("v2").success()
        doc.writeText("torn write")
        assertEquals("v1", read().success())
        assertEquals("v1", doc.readText())
        assertEquals("v1", bak.readText())
        val items = runBlocking { quarantine.list() }
        assertEquals(1, items.size)
        assertEquals(Rejection.FILE_CORRUPT, items.single().reason)
        // "doc.json" is a name the app chose, not a generated or UUID-style one: it is not kept.
        assertEquals(listOf(QuarantineStore.ORIGINAL_NAME_NOT_KEPT), items.single().entries.map { it.originalName })
    }

    @Test
    fun `a missing primary falls back to the backup without quarantine`() {
        write("v1").success()
        write("v2").success()
        doc.delete()
        assertEquals("v1", read().success())
        assertEquals("v1", doc.readText())
        assertEquals(emptyList<QuarantineItem>(), runBlocking { quarantine.list() })
    }

    @Test
    fun `when primary and backup are both bad both are quarantined`() {
        write("v1").success()
        write("v2").success()
        doc.writeText("bad 1")
        bak.writeText("bad 2")
        val id = read().assertQuarantined(Rejection.FILE_CORRUPT)
        assertFalse(doc.exists())
        assertFalse(bak.exists())
        val item = runBlocking { quarantine.inspect(id) }!!
        assertEquals(QuarantineStore.ORIGIN_FILE, item.origin)
        assertEquals(listOf(QuarantineStore.ORIGINAL_NAME_NOT_KEPT, QuarantineStore.ORIGINAL_NAME_NOT_KEPT), item.entries.map { it.originalName })
        assertEquals(listOf(5L, 5L), item.entries.map { it.bytes })
    }

    @Test
    fun `a bad primary without a backup is quarantined`() {
        dir.mkdirs()
        doc.writeText("bad")
        read().assertQuarantined(Rejection.FILE_CORRUPT)
        assertFalse(doc.exists())
    }

    @Test
    fun `nothing stored is not found`() {
        assertEquals(StorageError.NotFound, read().errorOrNull())
    }

    @Test
    fun `IO errors while reading quarantine nothing`() {
        write("v1").success()
        val result = runBlocking { files.read<String>(doc) { throw IOException("busy") } }
        assertEquals(StorageError.Io, result.errorOrNull())
        assertTrue(doc.exists())
        assertEquals(emptyList<QuarantineItem>(), runBlocking { quarantine.list() })
    }

    @Test
    fun `a parser that throws counts as bad content`() {
        write("v1").success()
        runBlocking { files.read<String>(doc) { throw IllegalStateException("parser choked") } }.assertQuarantined(Rejection.FILE_CORRUPT)
    }

    @Test
    fun `every callback runs on the injected dispatcher`() {
        val threads = mutableSetOf<String>()
        // Coroutine debug mode (tests run with assertions on) appends " @coroutine#n" to thread names.
        fun thread() = Thread.currentThread().name.substringBefore(" @")
        runBlocking {
            files.write(doc, verify = { threads += thread(); true }) { threads += thread(); it.write("v1".toByteArray()) }
            files.read(doc) { threads += thread(); parse(it) }
        }
        assertEquals(setOf("storage-io"), threads)
        assertNotEquals("storage-io", thread())
    }

    @Test
    fun `concurrent writes to one file are serialised`() {
        runBlocking(Dispatchers.Default) {
            (1..20).map { n -> async { files.writeBytes(doc, "v$n".toByteArray(), verify = verify) } }.awaitAll().forEach { it.success() }
        }
        assertTrue(Regex("v[0-9]+").matches(doc.readText()))
        assertTrue(Regex("v[0-9]+").matches(bak.readText()))
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `delete removes the file, its backup and temp files`() {
        write("v1").success()
        write("v2").success()
        File(dir, ".doc.json.0123456789abcdef.tmp").writeText("half")
        runBlocking { files.delete(doc) }.success()
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }
}
