package studio.catdad.jr.core.storage.share

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.storage.StorageError
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** The share flow (00 §8.6): parent gate first, generated name, explicit read grant only, nothing else. */
@RunWith(RobolectricTestRunner::class)
class SharerTest {

    private val context = RuntimeEnvironment.getApplication()
    private val root = File(context.cacheDir, ShareCache.DIRECTORY_NAME)
    private val cache = ShareCache(root, Dispatchers.IO) { 1_000L }
    private val clock = Clock.fixed(Instant.parse("2026-12-08T09:30:05Z"), ZoneOffset.UTC)
    private val authority = ShareUriProvider.authority(context)

    /** What the FileProvider returns for `cacheDir/share/...` (its real mapping needs a '/' host, see FileProviderTest). */
    private val uris = ShareUriProvider { file ->
        require(file.parentFile!!.parentFile == root) { "outside share/" }
        Uri.Builder().scheme("content").authority(authority).appendPath("share").appendPath(file.parentFile!!.name).appendPath(file.name).build()
    }
    private val sharer = Sharer(cache, "SketchPad", clock, uris)

    private fun prepare(format: ShareFormat = ShareFormat.PNG, gate: ShareGate = ShareGate { true }, write: (java.io.OutputStream) -> Unit = { it.write(1) }) =
        runBlocking { sharer.prepare(format, gate, chooserTitle = "Share", write = write) }

    private fun exports(): List<File> = root.walkTopDown().filter { it.isFile }.toList()

    @Test
    fun `a denied gate writes nothing`() {
        var wrote = false
        assertEquals(ShareOutcome.Denied, prepare(gate = { false }) { wrote = true })
        assertFalse(wrote)
        assertEquals(emptyList<File>(), exports())
    }

    @Test
    fun `the gate is asked before anything is written`() {
        val events = mutableListOf<String>()
        prepare(gate = { events += "gate"; true }) { events += "write" }
        assertEquals(listOf("gate", "write"), events)
    }

    @Test
    fun `the chooser wraps ACTION_SEND with the stream, ClipData and a read grant only`() {
        val chooser = (prepare() as ShareOutcome.Ready).chooser
        val file = exports().single()
        val uri = Uri.parse("content://$authority/share/${file.parentFile!!.name}/SketchPad_20261208_093005.png")

        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, chooser.flags)
        assertEquals(uri, chooser.clipData!!.getItemAt(0).uri)
        assertEquals("Share", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE).toString())
        assertFalse(chooser.hasExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER)) // no PendingIntent / IntentSender

        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/png", send.type)
        assertEquals(uri, send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(setOf(Intent.EXTRA_STREAM), send.extras!!.keySet())
        assertEquals(1, send.clipData!!.itemCount)
        assertEquals(uri, send.clipData!!.getItemAt(0).uri)
        assertEquals("image/png", send.clipData!!.description.getMimeType(0))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
        assertNull(send.data)
        assertNull(send.component)
        assertNull(send.`package`)
    }

    @Test
    fun `each format has its MIME type and extension, and no user text in the name`() {
        for (format in ShareFormat.entries) {
            val send = (prepare(format) as ShareOutcome.Ready).chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
            assertEquals(format.mimeType, send.type)
            val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
            assertEquals("SketchPad_20261208_093005.${format.extension}", uri.lastPathSegment)
        }
        assertEquals(listOf("image/png", "image/gif", "image/webp", "application/zip"), ShareFormat.entries.map { it.mimeType })
    }

    @Test
    fun `a failed export is a failure without a chooser or a file`() {
        assertEquals(ShareOutcome.Failed(StorageError.Io), prepare { throw IOException("full") })
        assertEquals(emptyList<File>(), exports())
    }

    @Test
    fun `a file the provider will not serve is removed, never shared`() {
        val refusing = Sharer(cache, "SketchPad", clock) { throw IllegalArgumentException("Failed to find configured root") }
        assertEquals(ShareOutcome.Failed(StorageError.Io), runBlocking { refusing.prepare(ShareFormat.PNG, { true }) { it.write(1) } })
        assertEquals(emptyList<File>(), exports())
    }

    @Test
    fun `share intents never carry write, persistable or prefix grants`() {
        val uri = Uri.parse("content://$authority/share/x/y.png")
        val send = ShareIntents.send(uri, "image/png")
        val forbidden = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        assertEquals(0, send.flags and forbidden)
        assertEquals(0, ShareIntents.chooser(uri, "image/png", null).flags and forbidden)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun `the app name must be a plain name`() {
        assertThrows(IllegalArgumentException::class.java) { Sharer(cache, "Emma's", clock, uris) }
        assertThrows(IllegalArgumentException::class.java) { Sharer(cache, "", clock, uris) }
    }
}
