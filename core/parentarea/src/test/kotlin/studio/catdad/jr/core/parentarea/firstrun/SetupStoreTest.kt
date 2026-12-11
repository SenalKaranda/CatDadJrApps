package studio.catdad.jr.core.parentarea.firstrun

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The setup marker (docs/build/README.md §3.8): only its own "complete" line reads as finished; everything else, and
 * everything that goes wrong, reads as not finished, so the kid UI stays away until a parent has finished the first run.
 */
class SetupStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun file(): File = File(File(folder.root, "setup"), "first-run")

    private fun store(file: File = file()): SetupStore = SetupStore.create(file, scope, Dispatchers.IO)

    private fun SetupStore.loaded(): SetupState = runBlocking { withTimeout(10_000) { state.first { it != SetupState.Loading } } }

    private fun write(text: String): File = file().apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    @Test
    fun aFreshInstallIsNotSetUp() {
        assertEquals(SetupState.Incomplete, store().loaded())
        assertFalse("reading writes nothing", file().exists())
    }

    @Test
    fun aStartThatCannotBeWrittenTakesTheOldMarkerAway() = runBlocking {
        // A finished setup on disk, and a marker that cannot be replaced (its temporary file's place is taken).
        write(SetupStore.COMPLETE)
        File(file().parentFile, file().name + ".tmp").apply {
            mkdirs()
            File(this, "in the way").writeText("x")
        }
        val store = store()
        assertEquals(SetupState.Complete, store.loaded())
        store.markStarted()
        assertEquals(SetupState.Incomplete, store.state.value)
        assertFalse("the old 'complete' is gone", file().exists())
        assertEquals("the next process does not believe the old marker", SetupState.Incomplete, store().loaded())
        // "Complete" that cannot be written leaves nothing behind that says so either.
        store.markComplete()
        assertEquals(SetupState.Complete, store.state.value)
        assertEquals(SetupState.Incomplete, store().loaded())
    }

    @Test
    fun finishingIsKeptAcrossProcesses() = runBlocking {
        val first = store()
        first.markStarted()
        assertEquals(SetupState.Incomplete, first.state.value)
        assertEquals(SetupStore.STARTED, file().readText())
        assertEquals("a first run that was started and not finished", SetupState.Incomplete, store().loaded())
        first.markComplete()
        assertEquals(SetupState.Complete, first.state.value)
        assertEquals(SetupStore.COMPLETE, file().readText())
        assertEquals(SetupState.Complete, store().loaded())
        assertEquals("no temporary file stays", listOf("first-run"), file().parentFile!!.list()!!.toList())
    }

    @Test
    fun startingAgainTakesTheFinishBack() = runBlocking {
        write(SetupStore.COMPLETE)
        val store = store()
        assertEquals(SetupState.Complete, store.loaded())
        store.markStarted()
        assertEquals(SetupState.Incomplete, store.state.value)
        assertEquals(SetupState.Incomplete, store().loaded())
    }

    @Test
    fun anythingButTheCompleteLineIsNotSetUp() {
        val contents = listOf(
            "", "complete", "true", "1", SetupStore.STARTED, SetupStore.COMPLETE + "d", "x" + SetupStore.COMPLETE,
            SetupStore.COMPLETE.uppercase(), "catdad-jr first-run v2 complete", SetupStore.COMPLETE + "\n" + SetupStore.COMPLETE,
            "\u0000".repeat(40), SetupStore.COMPLETE + " ".repeat(400),
        )
        for (content in contents) {
            write(content)
            assertEquals(content.take(40), SetupState.Incomplete, store().loaded())
        }
        // The line with the line break an editor adds is the line.
        write(SetupStore.COMPLETE + "\n")
        assertEquals(SetupState.Complete, store().loaded())
    }

    @Test
    fun aMarkerThatCannotBeReadIsNotSetUp() {
        // A folder where the file should be.
        file().mkdirs()
        assertEquals(SetupState.Incomplete, store().loaded())
    }

    @Test
    fun aMarkerThatCannotBeWrittenStillCountsForThisRunOnly() = runBlocking {
        // The marker's folder cannot be made: a file is in its place.
        folder.root.mkdirs()
        File(folder.root, "setup").writeText("in the way")
        val store = store()
        assertEquals(SetupState.Incomplete, store.loaded())
        store.markComplete()
        assertEquals("this run goes on", SetupState.Complete, store.state.value)
        assertEquals("the next one asks a parent again", SetupState.Incomplete, store().loaded())
    }

    @Test
    fun aWriteEndsEvenWhenItsCallerIsCancelled() = runBlocking {
        val store = store()
        store.loaded()
        val caller = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val job = caller.launch { store.markComplete() }
        caller.cancel()
        job.join()
        // Cancelled before it began or finished in spite of it: never half-way.
        val onDisk = if (file().exists()) file().readText() else null
        assertTrue("$onDisk", onDisk == null || onDisk == SetupStore.COMPLETE)
        if (onDisk != null) assertEquals(SetupState.Complete, store().loaded())
    }

    @Test
    fun theMarkerHoldsOneFixedLine() = runBlocking {
        val store = store()
        store.markComplete()
        assertEquals("catdad-jr first-run v1 complete", file().readText())
        store.markStarted()
        assertEquals("catdad-jr first-run v1 started", file().readText())
    }
}
