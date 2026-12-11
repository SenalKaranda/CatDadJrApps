package studio.catdad.jr.core.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success
import java.io.File

/** The quarantine store for the parent diagnostics area (00 §4, §8.2): moves, lists, inspects and deletes, never reads content. */
@RunWith(RobolectricTestRunner::class)
class QuarantineStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private var now = 1_000L
    private val root by lazy { File(temp.root, "quarantine") }
    private val store by lazy { QuarantineStore(root, Dispatchers.IO) { now } }

    private fun quarantine(reason: Rejection, items: List<File>) =
        runBlocking { store.quarantine(reason, QuarantineStore.ORIGIN_DOCUMENT, items) }.success()

    private fun restore(id: String, destination: File) = runBlocking { store.restore(id, destination) }

    @Test
    fun `quarantine moves files and folders into quarantine uuid with a reason file`() {
        val file = temp.newFile("$DOC_A.cdpx").apply { writeText("Emma's secret drawing notes") }
        val folder = temp.newFolder(DOC_B).apply { File(this, "layer.png").writeBytes(ByteArray(10)); File(this, "doc.json").writeText("{}") }
        val item = runBlocking { store.quarantine(Rejection.VERSION_UNSUPPORTED, QuarantineStore.ORIGIN_DOCUMENT, listOf(file, folder)) }.success()

        assertFalse(file.exists())
        assertFalse(folder.exists())
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(item.id))
        val dir = File(root, item.id)
        assertEquals(setOf("item-0", "item-1", "reason.json"), dir.list()!!.toSet())
        assertEquals(Rejection.VERSION_UNSUPPORTED, item.reason)
        assertEquals("document.version-unsupported", item.reasonCode)
        assertEquals(QuarantineStore.ORIGIN_DOCUMENT, item.origin)
        assertEquals(1_000L, item.quarantinedAtMillis)
        assertEquals(
            listOf(
                QuarantineEntry("item-0", isDirectory = false, originalName = "$DOC_A.cdpx", bytes = 27, files = 1),
                QuarantineEntry("item-1", isDirectory = true, originalName = DOC_B, bytes = 12, files = 2),
            ),
            item.entries,
        )
        assertEquals(39L, item.totalBytes)
        // The reason file is small and holds codes and generated names only, never content.
        val reason = File(dir, "reason.json").readText()
        assertFalse(reason.contains("Emma"))
        assertEquals(
            """{"version":1,"reason":"document.version-unsupported","origin":"document","at":1000,"items":""" +
                """[{"name":"item-0","directory":false,"original":"$DOC_A.cdpx","backup":false},""" +
                """{"name":"item-1","directory":true,"original":"$DOC_B","backup":false}]}""",
            reason,
        )
    }

    @Test
    fun `names that are not generated names are not recorded`() {
        val file = temp.newFile("Emma Smith.png")
        val item = runBlocking { store.quarantine(Rejection.IMAGE_CORRUPT, QuarantineStore.ORIGIN_IMPORT, listOf(file)) }.success()
        assertEquals(QuarantineStore.ORIGINAL_NAME_NOT_KEPT, item.entries.single().originalName)
        assertFalse(File(root, "${item.id}/reason.json").readText().contains("Emma"))
    }

    @Test
    fun `only generated and UUID-style names are kept, never a name a person could have chosen`() {
        val kept = listOf("manifest.json", "manifest.json.bak", DOC_A, "$DOC_A.cdpx", "$DOC_B.json.bak")
        val keptDir = temp.newFolder("kept")
        val keptItem = quarantine(Rejection.FILE_CORRUPT, kept.map { File(keptDir, it).apply { writeText("x") } })
        assertEquals(kept, keptItem.entries.map { it.originalName })

        // Simple names pass the module's key rule but may be a child's words; odd UUID forms are not generated ones.
        val notKept = listOf(
            "emma-birthday.json", "settings.json", "doc.cdpx", "unicorn", "Emma Smith.png", DOC_A.uppercase(),
            "$DOC_A.cdpx.tmp", "$DOC_A.verylongext", "$DOC_A-copy.cdpx", "x$DOC_A",
        )
        val notKeptDir = temp.newFolder("not-kept")
        val notKeptItem = quarantine(Rejection.FILE_CORRUPT, notKept.map { File(notKeptDir, it).apply { writeText("x") } })
        assertEquals(notKept.map { QuarantineStore.ORIGINAL_NAME_NOT_KEPT }, notKeptItem.entries.map { it.originalName })
        val reason = File(root, "${notKeptItem.id}/reason.json").readText()
        for (word in listOf("emma", "Emma", "settings", "cdpx", "unicorn", "copy", DOC_A.take(8), DOC_A.take(8).uppercase())) {
            assertFalse(word, reason.contains(word))
        }

        // A reason file that names something else (edited, or from a bug) is not believed either.
        File(root, "${notKeptItem.id}/reason.json").writeText(
            """{"version":1,"reason":"file.corrupt","origin":"file","at":1,"items":[{"name":"item-0","directory":false,"original":"emma-birthday.json"}]}""",
        )
        assertEquals(QuarantineStore.ORIGINAL_NAME_NOT_KEPT, runBlocking { store.inspect(notKeptItem.id) }!!.entries.first().originalName)
    }

    @Test
    fun `restore puts a document and its backup back under a new name, never over anything`() {
        val docs = temp.newFolder("docs")
        val file = File(docs, "$DOC_A.cdpx").apply { writeText("v2") }
        val bak = AtomicFiles.backupOf(file).apply { writeText("v1") }
        val item = quarantine(Rejection.VERSION_UNSUPPORTED, listOf(file, bak))

        // Taken names: nothing moves.
        val taken = File(docs, "taken.cdpx").apply { writeText("other") }
        restore(item.id, taken).assertRejected(Rejection.QUARANTINE_RESTORE_TARGET_EXISTS)
        assertEquals("other", taken.readText())
        val takenBak = AtomicFiles.backupOf(File(docs, "half.cdpx")).apply { writeText("other") }
        restore(item.id, File(docs, "half.cdpx")).assertRejected(Rejection.QUARANTINE_RESTORE_TARGET_EXISTS)
        assertEquals("other", takenBak.readText())
        assertFalse(File(docs, "half.cdpx").exists())
        // Ids that are not items.
        for (id in listOf("not-a-uuid", "../../docs", "", DOC_B)) {
            assertEquals(id, StorageError.NotFound, restore(id, File(docs, "new.cdpx")).errorOrNull())
        }
        assertEquals(2, runBlocking { store.inspect(item.id) }!!.entries.size)

        val target = File(docs, "restored/$DOC_B.cdpx")
        restore(item.id, target).success()
        assertEquals("v2", target.readText())
        assertEquals("v1", AtomicFiles.backupOf(target).readText())
        assertNull(runBlocking { store.inspect(item.id) })
        assertFalse(File(root, item.id).exists())
    }

    @Test
    fun `restore handles a folder or a lone backup and refuses items with no single place`() {
        val docs = temp.newFolder("docs")
        val folder = File(docs, DOC_A).apply { mkdirs(); File(this, "manifest.json").writeText("{}") }
        val folderItem = quarantine(Rejection.VERSION_UNSUPPORTED, listOf(folder))
        restore(folderItem.id, File(docs, DOC_B)).success()
        assertEquals("{}", File(docs, "$DOC_B/manifest.json").readText())

        val lone = File(docs, "lone.json")
        AtomicFiles.backupOf(lone).writeText("v1")
        val loneItem = quarantine(Rejection.FILE_CORRUPT, listOf(lone, AtomicFiles.backupOf(lone)))
        restore(loneItem.id, File(docs, "back.json")).success()
        assertFalse(File(docs, "back.json").exists())
        assertEquals("v1", File(docs, "back.json.bak").readText())

        val two = listOf(File(docs, "a.png"), File(docs, "b.png")).onEach { it.writeText("x") }
        val twoItem = quarantine(Rejection.IMAGE_CORRUPT, two)
        restore(twoItem.id, File(docs, "c.png")).assertRejected(Rejection.QUARANTINE_RESTORE_UNSUPPORTED)
        assertFalse(File(docs, "c.png").exists())
        assertEquals(2, runBlocking { store.inspect(twoItem.id) }!!.entries.size)

        // Without its reason file a file and its backup can no longer be told apart: refused, nothing moves.
        val pair = File(docs, "pair.json").apply { writeText("v2") }
        AtomicFiles.backupOf(pair).writeText("v1")
        val pairItem = quarantine(Rejection.FILE_CORRUPT, listOf(pair, AtomicFiles.backupOf(pair)))
        File(root, "${pairItem.id}/reason.json").delete()
        restore(pairItem.id, File(docs, "pair2.json")).assertRejected(Rejection.QUARANTINE_RESTORE_UNSUPPORTED)

        // A destination inside the store is a programming error.
        assertThrows(IllegalArgumentException::class.java) { restore(pairItem.id, File(root, "x.json")) }
    }

    @Test
    fun `list is newest first and inspect finds one item`() {
        val first = runBlocking { store.quarantine(Rejection.FILE_CORRUPT, "file", listOf(temp.newFile())) }.success()
        now = 2_000L
        val second = runBlocking { store.quarantine(Rejection.ZIP_LAYOUT, "document", listOf(temp.newFile())) }.success()
        assertEquals(listOf(second.id, first.id), runBlocking { store.list() }.map { it.id })
        assertEquals(first, runBlocking { store.inspect(first.id) })
        assertNull(runBlocking { store.inspect("not-a-uuid") })
        assertNull(runBlocking { store.inspect("../../shared_prefs") })
    }

    @Test
    fun `delete and deleteAll remove items, and only items`() {
        val a = runBlocking { store.quarantine(Rejection.FILE_CORRUPT, "file", listOf(temp.newFile())) }.success()
        runBlocking { store.quarantine(Rejection.FILE_CORRUPT, "file", listOf(temp.newFile())) }.success()
        val outside = temp.newFile("keep.txt")
        assertFalse(runBlocking { store.delete("../keep.txt") })
        assertTrue(outside.exists())
        assertTrue(runBlocking { store.delete(a.id) })
        assertEquals(1, runBlocking { store.list() }.size)
        assertEquals(1, runBlocking { store.deleteAll() })
        assertEquals(emptyList<QuarantineItem>(), runBlocking { store.list() })
    }

    @Test
    fun `a damaged reason file gives an unknown reason, the item stays listed`() {
        val item = runBlocking { store.quarantine(Rejection.FILE_CORRUPT, "file", listOf(temp.newFile())) }.success()
        File(root, "${item.id}/reason.json").writeText("{ not json")
        val listed = runBlocking { store.list() }.single()
        assertEquals(QuarantineStore.REASON_UNKNOWN, listed.reasonCode)
        assertNull(listed.reason)
        assertEquals(1, listed.entries.size)
    }

    @Test
    fun `invalid origin tags are stored as unknown`() {
        val item = runBlocking { store.quarantine(Rejection.FILE_CORRUPT, "Emma's photo", listOf(temp.newFile())) }.success()
        assertEquals(QuarantineStore.ORIGIN_UNKNOWN, item.origin)
    }

    @Test
    fun `nothing to move is not found`() {
        val result = runBlocking { store.quarantine(Rejection.FILE_CORRUPT, "file", listOf(File(temp.root, "gone"))) }
        assertEquals(StorageError.NotFound, result.errorOrNull())
        assertEquals(emptyList<QuarantineItem>(), runBlocking { store.list() })
    }

    @Test
    fun `the app store lives in filesDir quarantine`() {
        val context = RuntimeEnvironment.getApplication()
        val store = QuarantineStore.create(context, Dispatchers.IO)
        val file = File(context.filesDir, "doc.json").apply { writeText("x") }
        val item = runBlocking { store.quarantine(Rejection.FILE_CORRUPT, "file", listOf(file)) }.success()
        assertTrue(File(context.filesDir, "quarantine/${item.id}/item-0").isFile)
    }

    private companion object {
        const val DOC_A = "0b6f4a52-5f43-4c1e-9d3a-2f7c8e1a9b40"
        const val DOC_B = "7d1e2c3b-4a59-4f6e-8b7c-9d0e1f2a3b4c"
    }
}
