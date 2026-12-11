package studio.catdad.jr.core.storage.gallery

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import studio.catdad.jr.core.storage.Rejection
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.errorOrNull
import studio.catdad.jr.core.storage.testing.Images
import studio.catdad.jr.core.storage.testing.assertRejected
import studio.catdad.jr.core.storage.testing.success
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** "Save to Photos" through MediaStore (00 §8.5), against Robolectric's ContentResolver. */
@Suppress("DEPRECATION") // ShadowContentResolver's statement lists: still the way to see what was sent
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GallerySaverTest {

    private val resolver: ContentResolver = RuntimeEnvironment.getApplication().contentResolver
    private val shadow: ShadowContentResolver = shadowOf(resolver)
    private val collection: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val row: Uri = rowUri(1) // what the shadow's insert returns first
    private val instant = Instant.parse("2026-12-08T09:30:05Z")
    private val clock = Clock.fixed(instant, ZoneId.of("Asia/Tokyo"))
    private val saver = GallerySaver(resolver, "SketchPad", Dispatchers.IO, clock, collection)

    /** The shadow's n-th insert returns `<collection>/n`. */
    private fun rowUri(n: Int): Uri = Uri.parse("$collection/$n")

    private fun saved(n: Int = 1): ByteArrayOutputStream = ByteArrayOutputStream().also { shadow.registerOutputStream(rowUri(n), it) }

    @Test
    fun `a PNG is inserted pending, written, then published`() {
        val out = saved()
        val png = Images.png(8, 8)
        assertEquals(row, runBlocking { saver.savePng { it.write(png) } }.success())

        val insert = shadow.insertStatements.single()
        assertEquals(collection, insert.uri)
        val values = insert.contentValues
        assertEquals(
            setOf(
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.IS_PENDING,
            ),
            values.keySet(),
        )
        assertEquals("SketchPad_20261208_183005.png", values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)) // local time
        assertEquals("image/png", values.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertEquals("Pictures/CatDad SketchPad/", values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals(instant.toEpochMilli(), values.getAsLong(MediaStore.MediaColumns.DATE_TAKEN))
        assertEquals(1, values.getAsInteger(MediaStore.MediaColumns.IS_PENDING))

        val update = shadow.updateStatements.single()
        assertEquals(row, update.uri)
        assertEquals(setOf(MediaStore.MediaColumns.IS_PENDING), update.contentValues.keySet())
        assertEquals(0, update.contentValues.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
        assertTrue(shadow.deletedUris.isEmpty())
        assertArrayEquals(png, out.toByteArray())
    }

    @Test
    fun `a bitmap is saved as a PNG`() {
        val out = saved()
        runBlocking { saver.savePng(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)) }.success()
        val types = Images.chunkTypes(out.toByteArray())
        assertEquals("IHDR", types.first())
        assertEquals("IEND", types.last())
        assertTrue(types.none { it in setOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME") })
    }

    @Test
    fun `no EXIF, location, text or time reaches the gallery`() {
        val out = saved()
        val png = Images.png(
            8, 8,
            before = listOf(Images.exifWithLocation(), Images.text("Author", "Emma"), Images.chunk("tIME", ByteArray(7))),
            after = listOf(Images.text("Comment", "Emma's drawing")),
        )
        runBlocking { saver.savePng { it.write(png) } }.success()
        val written = out.toByteArray()
        assertEquals(listOf("IHDR", "IDAT", "IEND"), Images.chunkTypes(written))
        assertFalse(String(written, Charsets.ISO_8859_1).contains("Emma"))
        assertArrayEquals(Images.png(8, 8), written)
    }

    @Test
    fun `a failing encoder leaves no pending row behind`() {
        saved()
        val result = runBlocking { saver.savePng { throw IOException("disk full") } }
        assertEquals(StorageError.Io, result.errorOrNull())
        assertEquals(1, shadow.insertStatements.size)
        assertEquals(listOf(row), shadow.deletedUris)
        assertTrue(shadow.updateStatements.isEmpty())
    }

    @Test
    fun `output that is not a complete PNG is refused and removed`() {
        val png = Images.png(8, 8)
        val bad = listOf(
            "GIF89a".toByteArray(),
            png.copyOf(png.size - 12), // no IEND
            png + png, // data after IEND
            Images.concat(png.copyOf(33), Images.chunk("ZZZZ", ByteArray(1)), png.copyOfRange(33, png.size)), // unknown critical chunk
            ByteArray(0),
        )
        bad.indices.forEach { saved(it + 1) }
        for (bytes in bad) runBlocking { saver.savePng { it.write(bytes) } }.assertRejected(Rejection.IMAGE_ENCODE_FAILED)
        assertEquals(bad.indices.map { rowUri(it + 1) }, shadow.deletedUris)
        assertTrue(shadow.updateStatements.isEmpty())
    }

    @Test
    fun `a stream that cannot be opened leaves no pending row behind`() {
        shadow.registerOutputStreamSupplier(rowUri(1)) { throw FileNotFoundException("gone") }
        shadow.registerOutputStreamSupplier(rowUri(2)) { throw SecurityException("no access") }
        repeat(2) { assertEquals(StorageError.Io, runBlocking { saver.savePng { it.write(Images.png(2, 2)) } }.errorOrNull()) }
        assertEquals(listOf(rowUri(1), rowUri(2)), shadow.deletedUris)
        assertTrue(shadow.updateStatements.isEmpty())
    }

    @Test
    fun `programming errors propagate after the pending row is removed`() {
        saved()
        assertThrows(IllegalStateException::class.java) {
            runBlocking { saver.savePng { _: OutputStream -> throw IllegalStateException("bug") } }
        }
        assertEquals(listOf(row), shadow.deletedUris)
    }

    @Test
    fun `the app name must be a plain name`() {
        assertThrows(IllegalArgumentException::class.java) { GallerySaver(resolver, "../Sketch", Dispatchers.IO, clock, collection) }
        assertThrows(IllegalArgumentException::class.java) { GallerySaver(resolver, "Emma Smith", Dispatchers.IO, clock, collection) }
        assertEquals("Pictures/CatDad PixelPad/", GallerySaver.create(RuntimeEnvironment.getApplication(), "PixelPad", Dispatchers.IO).relativePath)
    }
}
