package studio.catdad.jr.core.designsystem.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.theme.KidTheme
import java.io.File

/** `look.pb`: the persisted theme, UI size, handedness and kid mute (00-shared-platform §7.1, §7.3, §7.6). */
@RunWith(RobolectricTestRunner::class)
class LookSettingsStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun file(): File = File(folder.root, "datastore/look.pb")

    private suspend fun TestScope.withStore(block: suspend (LookSettingsStore) -> Unit) {
        val job = Job()
        val store = LookSettingsStore.create(CoroutineScope(job), StandardTestDispatcher(testScheduler)) { file() }
        try {
            block(store)
        } finally {
            job.cancelAndJoin()
        }
    }

    private suspend fun LookSettingsStore.loaded(): LookSettings = settings.first { it.isLoaded }

    private fun write(text: String) {
        file().parentFile!!.mkdirs()
        file().writeText(text)
    }

    @Test
    fun `before the file is read the settings are not loaded and muted`() = runTest {
        write("""{"version":1,"muted":false}""")
        withStore { store ->
            assertEquals(LookSettings.NotLoaded, store.settings.value)
            assertTrue(store.settings.value.muted)
            assertFalse(store.settings.value.isLoaded)
            assertFalse(store.loaded().muted)
        }
    }

    @Test
    fun `no file gives the defaults and creates no file`() = runTest {
        withStore { store -> assertEquals(LookSettings.Default, store.loaded()) }
        assertFalse(file().exists())
    }

    @Test
    fun `the kid mute is persisted across a restart`() = runTest {
        withStore { store ->
            store.loaded()
            store.setMuted(true)
            assertTrue("it applies at once", store.settings.value.muted)
        }
        assertTrue("\"muted\":true" in file().readText())
        withStore { store -> assertTrue(store.loaded().muted) }
        withStore { store ->
            store.setMuted(false)
            assertFalse(store.settings.value.muted)
        }
        withStore { store -> assertFalse(store.loaded().muted) }
    }

    @Test
    fun `every setting round-trips`() = runTest {
        val expected = LookSettings(
            parentTheme = KidTheme.JUNGLE,
            kidTheme = KidTheme.NIGHT_SKY,
            followSystem = true,
            uiSize = UiSize.STANDARD,
            leftHanded = true,
            muted = true,
        )
        withStore { store ->
            store.setParentTheme(KidTheme.JUNGLE)
            store.setKidTheme(KidTheme.NIGHT_SKY)
            store.setFollowSystem(true)
            store.setUiSize(UiSize.STANDARD)
            store.setLeftHanded(true)
            store.setMuted(true)
            assertEquals(expected, store.settings.value)
        }
        withStore { store -> assertEquals(expected, store.loaded()) }
    }

    @Test
    fun `the parent's theme clears the child's pick, and a null size follows the preset again`() = runTest {
        withStore { store ->
            store.setKidTheme(KidTheme.CANDY)
            store.setUiSize(UiSize.MEDIUM)
            store.setParentTheme(KidTheme.OCEAN)
            store.setUiSize(null)
            assertEquals(LookSettings(parentTheme = KidTheme.OCEAN), store.settings.value)
            assertEquals(KidTheme.OCEAN, store.settings.value.theme(kidMayChoose = true))
        }
    }

    @Test
    fun `update waits for the first read, so it never overwrites stored settings with defaults`() = runTest {
        write("""{"version":1,"parentTheme":"sunset","leftHanded":true}""")
        withStore { store ->
            // Called at once, while the store has not read its file yet.
            assertFalse(store.settings.value.isLoaded)
            launch { store.setMuted(true) }.join()
            assertEquals(LookSettings(parentTheme = KidTheme.SUNSET, leftHanded = true, muted = true), store.settings.value)
        }
        withStore { store ->
            assertEquals(LookSettings(parentTheme = KidTheme.SUNSET, leftHanded = true, muted = true), store.loaded())
        }
    }

    @Test
    fun `a corrupt, oversized or non-UTF-8 file gives the defaults`() = runTest {
        for (content in listOf("not json", "{\"version\":1,", "[1,2,3]", "{\"version\":\"one\"}", "x".repeat(StoredLook.MAX_FILE_BYTES + 1))) {
            write(content)
            withStore { store -> assertEquals(content.take(20), LookSettings.Default, store.loaded()) }
            file().delete()
        }
        file().parentFile!!.mkdirs()
        file().writeBytes(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte()))
        withStore { store -> assertEquals(LookSettings.Default, store.loaded()) }
    }

    @Test
    fun `unknown names fall back field by field, unknown keys are ignored, and another version gives the defaults`() = runTest {
        write("""{"version":1,"parentTheme":"volcano","kidTheme":"ocean","uiSize":"gigantic","leftHanded":true,"future":{"a":1}}""")
        withStore { store ->
            assertEquals(LookSettings(parentTheme = KidTheme.SIGNATURE, kidTheme = KidTheme.OCEAN, uiSize = null, leftHanded = true), store.loaded())
        }
        write("""{"version":2,"parentTheme":"ocean","muted":true}""")
        withStore { store -> assertEquals(LookSettings.Default, store.loaded()) }
    }

    @Test
    fun `theme storage ids are stable`() {
        assertEquals(listOf("signature", "ocean", "jungle", "candy", "sunset", "night_sky"), KidTheme.entries.map { it.storageId })
        for (theme in KidTheme.entries) assertEquals(theme, KidTheme.fromStorageId(theme.storageId))
    }

    @Test
    fun `the kid's theme counts only while the kid may choose`() {
        val look = LookSettings(parentTheme = KidTheme.OCEAN, kidTheme = KidTheme.CANDY)
        assertEquals(KidTheme.CANDY, look.theme(kidMayChoose = true))
        assertEquals(KidTheme.OCEAN, look.theme(kidMayChoose = false))
        assertEquals(KidTheme.OCEAN, look.copy(kidTheme = null).theme(kidMayChoose = true))
    }

    @Test
    fun `the in-memory store behaves like a loaded store`() = runTest {
        val store = InMemoryLookStore()
        assertEquals(LookSettings.Default, store.settings.value)
        store.setMuted(true)
        assertTrue(store.settings.value.muted)
        val notLoaded = InMemoryLookStore(LookSettings.NotLoaded)
        notLoaded.updateNow { it.copy(muted = false) }
        assertTrue(notLoaded.settings.value.isLoaded)
    }
}
