package studio.catdad.jr.core.features

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.features.TestFeatures.Base
import studio.catdad.jr.core.features.TestFeatures.Middle
import studio.catdad.jr.core.features.TestFeatures.Other
import studio.catdad.jr.core.features.TestFeatures.Top
import studio.catdad.jr.core.features.TestFeatures.key
import studio.catdad.jr.core.features.TestFeatures.values
import java.io.File

/** The persisted store: fail-safe reads, immediate persistence, the applied snapshot (00-shared-platform §5.1, §5.2). */
@RunWith(RobolectricTestRunner::class)
class FeatureFlagsStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val registry = TestFeatures.registry

    private fun file(): File = File(folder.root, "datastore/features.pb")

    /** Opens a store on [file], runs [block], then closes the store (DataStore allows one open store per file). */
    private suspend fun TestScope.withStore(
        file: File = file(),
        registry: FeatureRegistry = this@FeatureFlagsStoreTest.registry,
        block: suspend (FeatureFlagsStore) -> Unit,
    ) {
        val job = Job()
        val store = FeatureFlagsStore.create(registry, CoroutineScope(job), StandardTestDispatcher(testScheduler)) { file }
        try {
            block(store)
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun FeatureFlagsStore.loaded(): FeatureSnapshot = state.first { it.isLoaded }

    private fun on(vararg ids: String): Map<String, Boolean> = registry.keys.associate { it.id to (it.id in ids) }

    private val little = on() // base off, so middle and top are off too
    private val growing = on("test.base", "test.middle", "test.top")
    private val bigKid = on("test.base", "test.other")

    @Test
    fun `no file gives the LITTLE values, in both snapshots, and creates no file`() = runTest {
        withStore { store ->
            val snapshot = store.loaded()
            assertEquals(AgePreset.LITTLE, snapshot.preset)
            assertEquals(little, snapshot.values(registry))
            assertEquals(snapshot, store.applied.value)
            assertFalse(store.isEnabled(Other))
            assertFalse("a first run is not a reset", snapshot.resetNotice)
        }
        assertFalse(file().exists())
    }

    @Test
    fun `before the file is read every feature is off, also those that LITTLE turns on, and awaitLoaded waits`() = runTest {
        // The review's probe (M1): the parent turned these two off; LITTLE would turn them on.
        val common = TestFeatures.common
        file().parentFile!!.mkdirs()
        file().writeText(
            """{"version":1,"preset":"custom","basePreset":"little","flags":{"common.save_to_gallery":false,"common.sounds":false}}""",
        )
        withStore(registry = common) { store ->
            assertFalse(store.isEnabled(CommonFeatures.SaveToGallery))
            assertFalse(store.isEnabled(CommonFeatures.Sounds))
            for (snapshot in listOf(store.state.value, store.applied.value)) {
                assertFalse(snapshot.isLoaded)
                assertEquals(emptySet<String>(), snapshot.enabledIds)
                for (key in common.keys) assertFalse(key.id, snapshot[key] || snapshot.isEnabled(key))
            }

            store.awaitLoaded()
            assertTrue(store.applied.value.isLoaded)
            assertFalse(store.isEnabled(CommonFeatures.SaveToGallery))
            assertFalse(store.isEnabled(CommonFeatures.Sounds))
            assertFalse("needs sounds", store.isEnabled(CommonFeatures.SpokenLabels))
            assertTrue("LITTLE's default, not stored", store.isEnabled(CommonFeatures.KidThemePicker))
        }
    }

    @Test
    fun `a corrupt file gives the LITTLE values and the reset notice, which stays until it is dismissed`() = runTest {
        file().parentFile!!.mkdirs()
        file().writeText("this is not a feature file")
        withStore { store ->
            val snapshot = store.loaded()
            assertEquals(little, snapshot.values(registry))
            assertTrue(snapshot.resetNotice)
            assertTrue(store.applied.value.resetNotice)
            // Replaced at once by the fail-safe content, with the notice.
            assertTrue(file().readText(), "\"resetNotice\":true" in file().readText())
            store.set(Other, true)
            assertTrue(store.state.value[Other])
            assertTrue("edits keep the notice", store.state.value.resetNotice)
        }
        assertTrue(file().readText().startsWith("""{"version":1,"preset":"custom","basePreset":"little""""))
        withStore { store ->
            assertTrue("it survives a restart", store.loaded().resetNotice)
            store.dismissResetNotice()
            assertFalse(store.state.value.resetNotice)
            assertTrue("dismissing changes nothing else", store.state.value[Other])
        }
        assertTrue(file().readText(), "\"resetNotice\":false" in file().readText())
        withStore { store -> assertFalse(store.loaded().resetNotice) }
    }

    @Test
    fun `an oversized file gives the LITTLE values and the reset notice`() = runTest {
        file().parentFile!!.mkdirs()
        file().writeText("""{"version":1,"preset":"big_kid","flags":{}}""" + " ".repeat(StoredFeatures.MAX_FILE_BYTES))
        withStore { store ->
            val snapshot = store.loaded()
            assertEquals(little, snapshot.values(registry))
            assertTrue(snapshot.resetNotice)
        }
    }

    @Test
    fun `an unknown preset gives the LITTLE values and the reset notice, and unregistered ids survive the next write`() = runTest {
        file().parentFile!!.mkdirs()
        file().writeText("""{"version":1,"preset":"teen","flags":{"test.other":true,"old.feature":true}}""")
        withStore { store ->
            val snapshot = store.loaded()
            assertEquals(AgePreset.LITTLE, snapshot.preset)
            assertEquals(little, snapshot.values(registry))
            assertTrue(snapshot.resetNotice)
            store.set(Base, true)
        }
        val text = file().readText()
        assertTrue(text, "\"old.feature\":true" in text)
        assertTrue(text, "\"resetNotice\":true" in text)
    }

    @Test
    fun `an unknown format version gives the LITTLE values and the reset notice, and is replaced on the next write`() = runTest {
        val newer = """{"version":7,"preset":"big_kid","flags":{"test.other":true}}"""
        file().parentFile!!.mkdirs()
        file().writeText(newer)
        withStore { store ->
            val snapshot = store.loaded()
            assertEquals(little, snapshot.values(registry))
            assertTrue(snapshot.resetNotice)
            assertEquals("not rewritten by reading it", newer, file().readText())
            store.dismissResetNotice()
            assertFalse(store.state.value.resetNotice)
        }
        assertEquals("""{"version":1,"preset":"little","basePreset":"little","flags":{},"resetNotice":false}""", file().readText())
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `a read error is retried with a capped backoff, everything stays off, and calls wait until it works`() = runTest {
        // A directory where the file should be: every read fails with an IOException (not a corrupt file).
        file().mkdirs()
        val common = TestFeatures.common
        withStore(registry = common) { store ->
            val edit = async { store.set(CommonFeatures.Labels, true) }
            val apply = async { store.applyPendingChanges() }
            advanceTimeBy(60_000)
            runCurrent()
            assertFalse("never loaded with made-up values", store.state.value.isLoaded)
            assertFalse(store.applied.value.isLoaded)
            assertFalse("LITTLE would turn sounds on", store.isEnabled(CommonFeatures.Sounds))
            assertFalse(edit.isCompleted)
            assertFalse(apply.isCompleted)

            // The error clears (now there is simply no file). The next read comes within the capped wait.
            assertTrue(file().delete())
            advanceTimeBy(FeatureFlagsStore.MAX_READ_RETRY_MS + 1)
            runCurrent()
            assertTrue(store.applied.value.isLoaded)
            edit.await()
            apply.await()
            assertTrue("LITTLE, now really read", store.isEnabled(CommonFeatures.Sounds))
            assertTrue("the queued edit, then the queued apply", store.isEnabled(CommonFeatures.Labels))
            assertFalse(store.state.value.resetNotice)
        }
        assertTrue(file().isFile)
    }

    @Test
    fun `a write that fails with an IO error throws nothing and leaves the state as it is on disk`() = runTest {
        withStore { store ->
            store.applyPreset(AgePreset.GROWING)
            // Writing fails from now on: DataStore writes a temporary file next to features.pb, and a non-empty
            // directory in its place can be neither written nor deleted.
            val blocker = File(file().path + ".tmp")
            assertTrue(blocker.mkdirs())
            File(blocker, "keep").writeText("blocks the temporary file")
            store.set(Other, true)
            assertFalse(store.state.value[Other])
            store.applyPreset(AgePreset.BIG_KID)
            assertEquals(growing, store.state.value.values(registry))
            store.applyPendingChanges()
            assertEquals(growing, store.applied.value.values(registry))
        }
    }

    @Test
    fun `a named preset whose stored values are not the preset's loads as CUSTOM on that base`() = runTest {
        file().parentFile!!.mkdirs()
        file().writeText("""{"version":1,"preset":"big_kid","flags":{"test.other":false}}""")
        withStore { store ->
            val snapshot = store.loaded()
            assertEquals(AgePreset.CUSTOM, snapshot.preset)
            assertEquals(on("test.base"), snapshot.values(registry)) // BIG_KID's defaults, other off as stored
            store.set(Top, true)
        }
        assertTrue(file().readText(), file().readText().startsWith("""{"version":1,"preset":"custom","basePreset":"big_kid""""))
    }

    @Test
    fun `set persists at once, switches to CUSTOM, and the applied snapshot waits for applyPendingChanges`() = runTest {
        withStore { store ->
            store.applyPreset(AgePreset.GROWING)
            store.applyPendingChanges()
            assertEquals(growing, store.applied.value.values(registry))

            store.set(Other, true)
            // The parent's state shows the edit, and it is on disk ...
            assertEquals(AgePreset.CUSTOM, store.state.value.preset)
            assertTrue(store.state.value[Other])
            assertTrue(file().readText(), file().readText().contains("\"test.other\":true"))
            // ... but the kid-facing snapshot has not moved.
            assertEquals(AgePreset.GROWING, store.applied.value.preset)
            assertFalse(store.applied.value[Other])
            assertFalse(store.isEnabled(Other))

            store.applyPendingChanges()
            assertEquals(store.state.value, store.applied.value)
            assertTrue(store.isEnabled(Other))
        }
    }

    @Test
    fun `a cold start loads the stored values straight into the applied snapshot`() = runTest {
        withStore { store ->
            store.applyPreset(AgePreset.BIG_KID)
            store.set(Top, true) // pulls in middle
            // Never applied: the process dies here.
        }
        withStore { store ->
            val snapshot = store.loaded()
            assertEquals(snapshot, store.applied.value)
            assertEquals(AgePreset.CUSTOM, snapshot.preset)
            assertEquals(on("test.base", "test.middle", "test.top", "test.other"), snapshot.values(registry))
        }
    }

    @Test
    fun `the cascade, through the store`() = runTest {
        withStore { store ->
            store.applyPreset(AgePreset.GROWING)
            store.set(Base, false)
            assertEquals(on(), store.state.value.values(registry))
            store.set(Base, true)
            assertEquals(growing, store.state.value.values(registry))

            store.applyPreset(AgePreset.LITTLE)
            store.set(Top, true)
            assertEquals(growing, store.state.value.values(registry))
        }
    }

    @Test
    fun `applyPreset overwrites a custom choice, and the same preset can be applied again`() = runTest {
        withStore { store ->
            store.applyPreset(AgePreset.BIG_KID)
            assertEquals(bigKid, store.state.value.values(registry))
            store.set(Other, false)
            store.set(Middle, true)
            assertEquals(AgePreset.CUSTOM, store.state.value.preset)

            store.applyPreset(AgePreset.BIG_KID)
            assertEquals(AgePreset.BIG_KID, store.state.value.preset)
            assertEquals(bigKid, store.state.value.values(registry))
        }
    }

    @Test
    fun `newly registered keys take the current preset's default, also while CUSTOM`() = runTest {
        val v1 = FeatureRegistry.build {
            feature(Base)
            feature(Other)
        }
        val newKey = key("test.new", defaults = presetDefaults(little = false, growing = true, bigKid = false))
        val v2 = FeatureRegistry.build {
            feature(Base)
            feature(Other)
            feature(newKey)
        }
        withStore(registry = v1) { store ->
            store.applyPreset(AgePreset.GROWING)
            store.set(Other, true) // CUSTOM, base GROWING (persisted)
        }
        assertTrue(file().readText(), "\"basePreset\":\"growing\"" in file().readText())
        withStore(registry = v2) { store ->
            val snapshot = store.loaded()
            assertEquals(AgePreset.CUSTOM, snapshot.preset)
            assertTrue(snapshot[newKey]) // GROWING's default
            assertTrue(snapshot[Other])
        }
    }

    @Test
    fun `ids an app update no longer registers are kept in the file but ignored`() = runTest {
        val v2 = FeatureRegistry.build { feature(Other) }
        withStore { store ->
            store.applyPreset(AgePreset.GROWING)
        }
        withStore(registry = v2) { store ->
            val snapshot = store.loaded()
            assertEquals(setOf<String>(), snapshot.enabledIds)
            store.set(Other, true)
            store.applyPreset(AgePreset.BIG_KID)
        }
        val text = file().readText()
        for (id in listOf("test.base", "test.middle", "test.top")) assertTrue(text, "\"$id\":" in text)
        withStore { store ->
            // Back on the old registry, the kept values are used again.
            assertEquals(on("test.base", "test.middle", "test.top", "test.other"), store.loaded().values(registry))
        }
    }

    @Test
    fun `calls on a store whose scope has ended fail instead of hanging`() = runTest {
        val job = Job()
        val store = FeatureFlagsStore.create(registry, CoroutineScope(job), StandardTestDispatcher(testScheduler)) { file() }
        store.awaitLoaded()
        job.cancelAndJoin()
        val error = runCatching { store.set(Other, true) }.exceptionOrNull()
        assertTrue("$error", error is kotlinx.coroutines.CancellationException)
    }

    @Test
    fun `programming errors still throw`() = runTest {
        withStore { store ->
            store.loaded()
            val unregistered = runCatching { store.set(key("test.missing"), true) }.exceptionOrNull()
            assertTrue("$unregistered", unregistered is IllegalArgumentException)
            val custom = runCatching { store.applyPreset(AgePreset.CUSTOM) }.exceptionOrNull()
            assertTrue("$custom", custom is IllegalArgumentException)
        }
    }

    @Test
    fun `a set that changes nothing writes nothing and keeps the preset`() = runTest {
        withStore { store ->
            store.applyPreset(AgePreset.GROWING)
            val before = file().readText()
            store.set(Base, true)
            assertEquals(AgePreset.GROWING, store.state.value.preset)
            assertEquals(before, file().readText())
        }
    }

    @Test
    fun `the file lives in the standard DataStore location`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val job = Job()
        val store = FeatureFlagsStore.create(context, registry, CoroutineScope(job), StandardTestDispatcher(testScheduler))
        try {
            store.applyPreset(AgePreset.BIG_KID)
        } finally {
            job.cancelAndJoin()
        }
        val expected = File(context.filesDir, "datastore/features.pb")
        assertTrue(expected.isFile)
        assertNotEquals(0L, expected.length())
        assertTrue(expected.readText().startsWith("""{"version":1,"preset":"big_kid""""))
    }
}
