package studio.catdad.jr.core.storage.share

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.errorOrNull
import studio.catdad.jr.core.storage.testing.success
import java.io.File
import java.io.IOException

/** The share export folder and its cleanup rules (00 §8.1, §8.6), with an injected clock. */
@RunWith(RobolectricTestRunner::class)
class ShareCacheTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val root by lazy { File(temp.root, "share") }
    private var now = 1_000_000L

    /** A new instance is a new process: a cold start. */
    private fun coldStart() = ShareCache(root, Dispatchers.IO) { now }

    private fun ShareCache.export(name: String = "SketchPad_20261208_093005.png", text: String = "png") =
        runBlocking { write(name) { it.write(text.toByteArray()) } }.success()

    private val owner = object : LifecycleOwner {
        override val lifecycle: Lifecycle get() = error("not used")
    }

    /** What the activity's `onStart` does through [ShareCache.lifecycleObserver]. */
    private fun ShareCache.onStart() = runBlocking { lifecycleObserver(this).onStart(owner) }

    @Test
    fun `each export gets its own random folder and keeps its generated name`() {
        val cache = coldStart()
        val a = cache.export(text = "first")
        val b = cache.export(text = "second")
        assertEquals("SketchPad_20261208_093005.png", a.name)
        assertEquals(root, a.parentFile!!.parentFile)
        assertTrue(Regex("[0-9a-f]{32}").matches(a.parentFile!!.name))
        assertTrue(a.parentFile != b.parentFile)
        assertEquals("first", a.readText())
        assertEquals("second", b.readText())
        assertEquals(now, a.lastModified())
        assertEquals(listOf("SketchPad_20261208_093005.png"), a.parentFile!!.list()!!.toList()) // no temp file left
    }

    @Test
    fun `a cold start clears everything in share, once`() {
        File(root, "0123456789abcdef0123456789abcdef").mkdirs()
        File(root, "0123456789abcdef0123456789abcdef/SketchPad_20261207_101010.png").writeText("old")
        File(root, "stray.txt").writeText("x")
        val cache = coldStart()
        runBlocking { cache.clearOnColdStart() }
        assertEquals(emptyList<String>(), root.list()!!.toList())

        val export = cache.export()
        runBlocking { cache.clearOnColdStart() }
        assertTrue("a second call in the same process deletes nothing", export.exists())

        // The next process starts with an empty folder again, even if it only writes.
        val next = coldStart()
        next.export(text = "new")
        assertFalse(export.exists())
        assertEquals(1, root.list()!!.size)
    }

    @Test
    fun `onStart deletes exports older than 10 minutes and keeps younger ones`() {
        val cache = coldStart()
        val t0 = now
        val old = cache.export(text = "old")
        now = t0 + 5 * 60_000L
        val young = cache.export(text = "young")

        now = t0 + ShareCache.MAX_AGE_MILLIS
        cache.onStart()
        assertTrue("exactly 10 minutes is not older than 10 minutes", old.exists())

        now = t0 + ShareCache.MAX_AGE_MILLIS + 1
        cache.onStart()
        assertFalse(old.exists())
        assertFalse(old.parentFile!!.exists())
        assertTrue(young.exists())

        now = t0 + 5 * 60_000L + ShareCache.MAX_AGE_MILLIS + 1
        assertEquals(1, runBlocking { cache.deleteExpired() })
        assertFalse(young.exists())
        assertEquals(emptyList<String>(), root.list()!!.toList())
    }

    @Test
    fun `nothing is deleted when the share sheet returns`() {
        val cache = coldStart()
        val export = cache.export()
        // The activity comes back to the front right after the chooser: onStart runs, the export is young.
        now += 1_000L
        cache.onStart()
        now += 60_000L
        cache.onStart()
        assertTrue(export.exists())
        assertEquals("png", export.readText())
    }

    @Test
    fun `stray files in share go on the next sweep`() {
        val cache = coldStart()
        runBlocking { cache.clearOnColdStart() }
        root.mkdirs()
        File(root, "stray.bin").writeText("x")
        assertEquals(1, runBlocking { cache.deleteExpired() })
        assertFalse(File(root, "stray.bin").exists())
    }

    @Test
    fun `a failing writer leaves nothing behind`() {
        val cache = coldStart()
        val failed = runBlocking { cache.write("SketchPad_20261208_093005.png") { throw IOException("full") } }
        assertEquals(StorageError.Io, failed.errorOrNull())
        assertEquals(emptyList<String>(), root.list()!!.toList())
        assertThrows(IllegalStateException::class.java) {
            runBlocking { cache.write("SketchPad_20261208_093005.png") { throw IllegalStateException("bug") } }
        }
        assertEquals(emptyList<String>(), root.list()!!.toList())
    }

    @Test
    fun `only generated names are accepted`() {
        val cache = coldStart()
        for (name in listOf("../x.png", "Emma Smith.png", "a.PNG", ".png", "x", "a/b.png", "a\\b.png", "SketchPad_1.png.exe ")) {
            assertThrows(name, IllegalArgumentException::class.java) { runBlocking { cache.write(name) { } } }
        }
        assertFalse(root.exists() && root.list()!!.isNotEmpty())
    }

    @Test
    fun `the app's cache lives in cacheDir share`() {
        val context = RuntimeEnvironment.getApplication()
        val export = ShareCache.create(context, Dispatchers.IO).export()
        assertEquals(File(context.cacheDir, "share").canonicalFile, export.parentFile!!.parentFile!!.canonicalFile)
    }
}
