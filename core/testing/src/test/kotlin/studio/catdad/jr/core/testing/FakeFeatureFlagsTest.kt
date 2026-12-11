package studio.catdad.jr.core.testing

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureKey
import studio.catdad.jr.core.features.FeatureSettings
import studio.catdad.jr.core.testing.TestRegistry.Paint
import studio.catdad.jr.core.testing.TestRegistry.Stickers
import studio.catdad.jr.core.testing.TestRegistry.registry

/** The fake behaves like FeatureFlagsStore: same settings model, same two snapshots. */
class FakeFeatureFlagsTest {

    @Test
    fun `starts on the fail-safe LITTLE values, already loaded`() {
        val flags = FakeFeatureFlags(registry)
        assertEquals(AgePreset.LITTLE, flags.state.value.preset)
        assertTrue(flags.state.value.isLoaded)
        assertFalse(flags.isEnabled(Stickers))
        assertTrue(flags.isEnabled(CommonFeatures.Sounds))
    }

    @Test
    fun `set changes the state at once, switches to CUSTOM, and applied waits`() = runTest {
        val flags = FakeFeatureFlags.of(registry, AgePreset.GROWING)
        flags.set(Paint, false)
        assertEquals(AgePreset.CUSTOM, flags.state.value.preset)
        assertFalse(flags.state.value[Paint])
        assertTrue(flags.applied.value[Paint])
        assertTrue(flags.isEnabled(Paint))
        flags.applyPendingChanges()
        assertFalse(flags.isEnabled(Paint))
        assertEquals(flags.state.value, flags.applied.value)
    }

    @Test
    fun `the cascade both ways`() {
        val flags = FakeFeatureFlags.of(registry, AgePreset.GROWING)
        flags.setNow(CommonFeatures.Sounds, false)
        assertFalse(flags.state.value[Stickers])
        assertEquals(true, flags.settings.stored["test.stickers"])
        flags.setNow(CommonFeatures.Sounds, true)
        assertTrue(flags.state.value[Stickers])

        val little = FakeFeatureFlags(registry, FeatureSettings(AgePreset.LITTLE, AgePreset.LITTLE, mapOf("common.sounds" to false)))
        little.setNow(Stickers, true)
        assertTrue(little.state.value[CommonFeatures.Sounds])
        assertTrue(little.state.value[Stickers])
    }

    @Test
    fun `applyPreset overwrites, also the same preset again, and CUSTOM is refused`() {
        val flags = FakeFeatureFlags.of(registry, AgePreset.BIG_KID)
        flags.setNow(Paint, false)
        flags.applyPresetNow(AgePreset.BIG_KID)
        assertEquals(AgePreset.BIG_KID, flags.state.value.preset)
        assertTrue(flags.state.value[Paint])
        assertThrows(IllegalArgumentException::class.java) { flags.applyPresetNow(AgePreset.CUSTOM) }
    }

    @Test
    fun `an unregistered key is refused`() {
        val flags = FakeFeatureFlags(registry)
        assertThrows(IllegalArgumentException::class.java) { flags.setNow(CommonFeatures.Labels, true) }
        assertFalse(flags.isEnabled(CommonFeatures.Labels))
    }

    @Test
    fun `a change that changes nothing keeps the preset`() {
        val flags = FakeFeatureFlags.of(registry, AgePreset.GROWING)
        flags.setNow(Paint, true)
        assertEquals(AgePreset.GROWING, flags.state.value.preset)
    }

    @Test
    fun `allOn and allOnExcept, with the cascade`() {
        val all = FakeFeatureFlags.allOn(registry)
        assertEquals(setOf("common.sounds", "test.stickers", "test.paint"), all.state.value.enabledIds)
        val noSound = FakeFeatureFlags.allOnExcept(registry, CommonFeatures.Sounds)
        assertEquals(setOf("test.paint"), noSound.state.value.enabledIds)
        assertEquals(noSound.state.value, noSound.applied.value)
    }

    @Test
    fun `the reset notice stays through edits until it is dismissed, and awaitLoaded returns at once`() = runTest {
        val flags = FakeFeatureFlags(registry, FeatureSettings(AgePreset.LITTLE, AgePreset.LITTLE, emptyMap(), resetNotice = true))
        flags.awaitLoaded()
        assertTrue(flags.state.value.resetNotice)
        flags.setNow(Paint, true)
        assertTrue(flags.state.value.resetNotice)
        flags.dismissResetNotice()
        assertFalse(flags.state.value.resetNotice)
        assertFalse(flags.settings.resetNotice)
        assertTrue("the edit is kept", flags.state.value[Paint])
    }

    @Test
    fun `unknown ids survive edits`() {
        val flags = FakeFeatureFlags(registry, FeatureSettings(AgePreset.CUSTOM, AgePreset.GROWING, mapOf("old.thing" to true)))
        flags.setNow(Paint, false)
        flags.applyPresetNow(AgePreset.LITTLE)
        assertEquals(true, flags.settings.stored["old.thing"])
        assertFalse(flags.state.value[FeatureKey("old.thing", 1, 1, Stickers.group, Stickers.defaults)])
    }
}
