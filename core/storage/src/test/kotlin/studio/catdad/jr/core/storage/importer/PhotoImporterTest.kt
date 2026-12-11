package studio.catdad.jr.core.storage.importer

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.errorOrNull
import studio.catdad.jr.core.storage.image.DecodeOptions
import studio.catdad.jr.core.storage.image.ImageLimits
import studio.catdad.jr.core.storage.image.SafeImageDecoder
import studio.catdad.jr.core.storage.testing.Images
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Photo Picker import (00 §8.7): copied in at once through the safe decoder, generated names, nothing kept. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoImporterTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val context = RuntimeEnvironment.getApplication()
    private val resolver = context.contentResolver
    private val shadow = shadowOf(resolver)
    private val decoder = SafeImageDecoder(Dispatchers.Default)
    private val spool by lazy { File(temp.root, "import") }
    private val creations by lazy { File(temp.root, "creations") }
    private val importer by lazy { PhotoImporter(resolver, spool, Dispatchers.IO, Dispatchers.Default, decoder) }

    private fun picked(n: Int, name: String = "$n") = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/$name")

    private fun pick(bytes: ByteArray, uri: Uri = picked(1)): Uri = uri.also { shadow.registerInputStream(it, ByteArrayInputStream(bytes)) }

    private val allow = ImportGate { true }

    private fun import(
        uri: Uri,
        format: ImportFormat = ImportFormat.Png,
        limits: ImageLimits = ImageLimits(),
        options: DecodeOptions = DecodeOptions(),
        gate: ImportGate = allow,
    ) = runBlocking { importer.importTo(uri, creations, gate, format, limits, options) }

    /** A gate that answers [answer] and counts how often it was asked. */
    private class CountingGate(private val answer: Boolean) : ImportGate {
        var asked = 0

        override suspend fun approve(): Boolean {
            asked++
            return answer
        }
    }

    private fun leftovers() = spool.list().orEmpty().toList()

    @Test
    fun `a picked photo is copied in at once, downscaled, without EXIF, under a generated name`() {
        val uri = pick(Images.jpegWithExif(400, 200))
        val imported = import(uri, ImportFormat.WebpLossy(85), options = DecodeOptions(maxLongEdge = 100)).success()

        assertEquals(creations, imported.file.parentFile)
        assertTrue(imported.file.name, Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}[.]webp").matches(imported.file.name))
        assertEquals(100 to 50, imported.width to imported.height)
        val reopened = decoder.decodeBlocking(imported.file, ImageLimits(), DecodeOptions()).success()
        assertEquals("image/webp", reopened.mimeType)
        assertEquals(100 to 50, reopened.bitmap.width to reopened.bitmap.height)
        val bytes = String(imported.file.readBytes(), Charsets.ISO_8859_1)
        assertFalse(bytes.contains("Exif"))
        assertFalse(bytes.contains("EXIF"))
        assertFalse(bytes.contains("Emma"))
        assertEquals(emptyList<String>(), leftovers())
        assertEquals(listOf(imported.file.name), creations.list()!!.toList())
    }

    @Test
    fun `PNG imports keep the pixels and drop every metadata chunk`() {
        val png = Images.png(16, 8, before = listOf(Images.exifWithLocation(), Images.text("Author", "Emma")))
        val imported = import(pick(png)).success()
        assertTrue(imported.file.name.endsWith(".png"))
        val types = Images.chunkTypes(imported.file.readBytes())
        assertTrue(types.toString(), types.none { it in setOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME") })
        val original = decoder.decodeBlocking(png, ImageLimits(), DecodeOptions()).success().bitmap
        val stored = decoder.decodeBlocking(imported.file, ImageLimits(), DecodeOptions()).success().bitmap
        assertTrue(original.sameAs(stored))
    }

    @Test
    fun `the grant is never persisted and the provider's name and type are never asked`() {
        val uri = pick(Images.png(4, 4))
        val provider = RecordingProvider()
        ShadowContentResolver.registerProviderInternal(uri.authority, provider)
        import(uri).success()
        assertEquals(emptyList<String>(), provider.calls)
        assertTrue(resolver.persistedUriPermissions.isEmpty())
    }

    @Test
    fun `a name or type in the URI changes nothing`() {
        // The content is a BMP whatever the URI says: refused by the sniffed format.
        pick(Images.bmp(4, 4), picked(2, "photo.png")).let { import(it) }.assertRejected(Rejection.IMAGE_UNSUPPORTED)
        // A hostile name in the URI never becomes a file name.
        val imported = import(pick(Images.png(2, 2), picked(3, "..%2F..%2Fshared_prefs%2Fparental.xml"))).success()
        assertEquals(creations, imported.file.parentFile)
        assertTrue(imported.file.name.endsWith(".png"))
    }

    @Test
    fun `sources over the cap are refused while copying, whatever the provider claims`() {
        val uri = pick(Images.png(64, 64))
        import(uri, limits = ImageLimits(maxSourceBytes = 1_000)).assertRejected(Rejection.IMAGE_SOURCE_TOO_LARGE)
        assertEquals(emptyList<String>(), leftovers())
        assertFalse(creations.exists() && creations.list()!!.isNotEmpty())
    }

    @Test
    fun `bad picks are typed errors and leave nothing behind`() {
        val jpeg = Images.jpeg(64, 64)
        import(pick(jpeg.copyOf(jpeg.size / 2), picked(1))).assertRejected(Rejection.IMAGE_TRUNCATED)
        import(pick(Images.pngHeaderOnly(100_000, 100_000), picked(2))).assertRejected(Rejection.IMAGE_TOO_LARGE)
        import(pick("hello".toByteArray(), picked(3))).assertRejected(Rejection.IMAGE_CORRUPT)
        assertEquals(emptyList<String>(), leftovers())
        assertFalse(creations.exists() && creations.list()!!.isNotEmpty())
    }

    @Test
    fun `a failing or vanished provider is a typed error, never a crash`() {
        val failing = picked(1)
        shadow.registerInputStream(failing, object : InputStream() {
            override fun read(): Int = throw IOException("gone")
        })
        assertEquals(StorageError.Io, import(failing).errorOrNull())

        val revoked = picked(2)
        shadow.registerInputStreamSupplier(revoked) { throw SecurityException("grant revoked") }
        assertEquals(StorageError.NotFound, import(revoked).errorOrNull())

        val crashing = picked(3)
        shadow.registerInputStream(crashing, object : InputStream() {
            override fun read(): Int = throw IllegalStateException("provider died")
        })
        assertEquals(StorageError.Io, import(crashing).errorOrNull())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `spool files left by a dead process are removed on first use`() {
        spool.mkdirs()
        File(spool, "0123456789abcdef0123456789abcdef.spool").writeText("old")
        import(pick(Images.png(2, 2))).success()
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `decode gives the pixels for in-memory use`() {
        val image = runBlocking { importer.decode(pick(Images.jpeg(300, 100)), allow, options = DecodeOptions(maxLongEdge = 30)) }.success()
        assertEquals(30 to 10, image.bitmap.width to image.bitmap.height)
        assertEquals(300, image.sourceWidth)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `the picker asks the system Photo Picker for images only`() {
        val intent = PhotoPicker.contract().createIntent(context, runBlocking { PhotoPicker.request(allow) }.success())
        assertEquals(MediaStore.ACTION_PICK_IMAGES, intent.action)
        assertEquals("image/*", intent.type)
    }

    @Test
    fun `the parent gate is asked before the picker opens and again before any byte is read`() {
        val no = CountingGate(false)
        assertEquals(StorageError.Denied, runBlocking { PhotoPicker.request(no) }.errorOrNull())
        assertEquals(1, no.asked)
        val yes = CountingGate(true)
        runBlocking { PhotoPicker.request(yes) }.success()
        assertEquals(1, yes.asked)

        // Denied at import time: the provider is never opened and nothing is written.
        var opened = 0
        val uri = picked(1)
        shadow.registerInputStreamSupplier(uri) { opened++; ByteArrayInputStream(Images.png(4, 4)) }
        assertEquals(StorageError.Denied, import(uri, gate = no).errorOrNull())
        assertEquals(StorageError.Denied, runBlocking { importer.decode(uri, no) }.errorOrNull())
        assertEquals(3, no.asked)
        assertEquals(0, opened)
        assertEquals(emptyList<String>(), leftovers())
        assertFalse(creations.exists() && creations.list()!!.isNotEmpty())

        // Approved: asked once per import, then the bytes are read.
        import(uri, gate = yes).success()
        assertEquals(2, yes.asked)
        assertEquals(1, opened)
    }

    @Test
    fun `only content URIs are opened`() {
        // A file:// URI could name the app's own private files (the parental settings); ContentResolver opens it itself.
        val appFile = temp.newFile("parental.png").apply { writeBytes(Images.png(4, 4)) }
        val gate = CountingGate(true)
        val refused = listOf(
            Uri.fromFile(appFile),
            Uri.parse("android.resource://${context.packageName}/drawable/icon"),
            Uri.parse("CONTENT://media/picker/0/com.android.providers.media.photopicker/media/1"),
            Uri.parse("media/picker/0/1"),
        )
        for (uri in refused) {
            import(uri, gate = gate).assertRejected(Rejection.IMPORT_URI_SCHEME)
            runBlocking { importer.decode(uri, gate) }.assertRejected(Rejection.IMPORT_URI_SCHEME)
        }
        // Refused before anything happens: no gate, no spool, no file.
        assertEquals(0, gate.asked)
        assertEquals(emptyList<String>(), leftovers())
        assertFalse(creations.exists() && creations.list()!!.isNotEmpty())
        assertTrue(appFile.isFile)
    }

    @Test
    fun `the app's importer spools in cacheDir import`() {
        val importer = PhotoImporter.create(context, Dispatchers.IO, Dispatchers.Default)
        val imported = runBlocking { importer.importTo(pick(Images.png(2, 2)), creations, allow) }.success()
        assertTrue(imported.file.isFile)
        assertEquals(emptyList<String>(), File(context.cacheDir, PhotoImporter.SPOOL_DIRECTORY_NAME).list().orEmpty().toList())
    }

    /** Records every call an importer might make to learn the picked item's name or type. */
    private class RecordingProvider : ContentProvider() {
        val calls = mutableListOf<String>()

        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
            calls += "query"
            return null
        }

        override fun getType(uri: Uri): String? {
            calls += "getType"
            return "image/png"
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            calls += "insert"
            return null
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            calls += "delete"
            return 0
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            calls += "update"
            return 0
        }
    }
}
