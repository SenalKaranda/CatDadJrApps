package studio.catdad.jr.core.designsystem.sound

import android.media.SoundPool
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import studio.catdad.jr.core.designsystem.settings.InMemoryLookStore
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.theme.KidTheme
import studio.catdad.jr.core.designsystem.tools.SoundGenerator
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureGuard
import studio.catdad.jr.core.features.FeatureKey

/**
 * Sound effects and the sound rule (00-shared-platform §5.4, §7.6): `common.sounds` off means no sound and nothing
 * loaded; the kid mute silences sound effects **and automatic speech**; the pool is lazy and released in onStop and
 * onDestroy.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class KidSoundsTest {

    private class FakePool : ClipPool {
        val played = ArrayList<KidSound>()
        var released = false

        override fun play(sound: KidSound) {
            check(!released) { "played on a released pool" }
            played += sound
        }

        override fun release() {
            released = true
        }
    }

    private class Flags(var soundsOn: Boolean = true) : FeatureGuard {
        val asked = ArrayList<FeatureKey>()

        override fun isEnabled(key: FeatureKey): Boolean {
            asked += key
            return key == CommonFeatures.Sounds && soundsOn
        }
    }

    private class Fixture(soundsOn: Boolean = true, look: LookSettings = LookSettings.Default) {
        val flags = Flags(soundsOn)
        val store = InMemoryLookStore(look)
        val pools = ArrayList<FakePool>()
        val sounds = KidSounds(flags, store) { FakePool().also { pools += it } }
        val played: List<KidSound> get() = pools.flatMap { it.played }
    }

    private class Owner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun `sounds on and not muted - clips play, and automatic speech is allowed`() {
        val f = Fixture()
        assertTrue(f.sounds.isAudible)
        assertTrue(f.sounds.isAutomaticSpeechAllowed())
        f.sounds.play(KidSound.TAP)
        f.sounds.play(KidSound.SAVE_CHIME)
        assertEquals(listOf(KidSound.TAP, KidSound.SAVE_CHIME), f.played)
        assertEquals("one pool for all clips", 1, f.pools.size)
        assertEquals("it asks for common.sounds and nothing else", setOf(CommonFeatures.Sounds), f.flags.asked.toSet())
    }

    @Test
    fun `muting silences sound effects and automatic speech, and unmuting brings both back`() {
        val f = Fixture()
        f.store.updateNow { it.copy(muted = true) }
        assertFalse(f.sounds.isAudible)
        assertFalse("the kid mute silences automatic speech", f.sounds.isAutomaticSpeechAllowed())
        for (sound in KidSound.entries) f.sounds.play(sound)
        assertEquals(emptyList<KidSound>(), f.played)
        assertTrue("muted: nothing is even loaded", f.pools.isEmpty())

        f.store.updateNow { it.copy(muted = false) }
        assertTrue(f.sounds.isAutomaticSpeechAllowed())
        f.sounds.play(KidSound.POP)
        assertEquals(listOf(KidSound.POP), f.played)
    }

    @Test
    fun `the gate signals when the mute changes, so that speech in progress can stop at once`() = runTest {
        // WP-C07 security review, LOW 3: :core:speech collects this and asks the gate again while it is speaking.
        val f = Fixture()
        var signals = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { f.sounds.changes.collect { signals++ } }
        assertEquals("once when collection starts", 1, signals)

        f.store.updateNow { it.copy(muted = true) }
        assertEquals("muted", 2, signals)
        assertFalse(f.sounds.isAutomaticSpeechAllowed())
        f.store.updateNow { it.copy(muted = true) }
        f.store.updateNow { it.copy(kidTheme = KidTheme.SIGNATURE, leftHanded = true) }
        assertEquals("no signal for the same mute or for another look setting", 2, signals)

        f.store.updateNow { it.copy(muted = false) }
        assertEquals("unmuted", 3, signals)
        assertTrue(f.sounds.isAutomaticSpeechAllowed())
    }

    @Test
    fun `the gate signals when the mute becomes known`() = runTest {
        val f = Fixture(look = LookSettings.NotLoaded)
        var signals = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { f.sounds.changes.collect { signals++ } }
        assertEquals(1, signals)
        assertFalse(f.sounds.isAutomaticSpeechAllowed())
        // The file was read: not muted. (InMemoryLookStore marks every update as loaded.)
        f.store.updateNow { it.copy(muted = false) }
        assertEquals(2, signals)
        assertTrue(f.sounds.isAutomaticSpeechAllowed())
    }

    @Test
    fun `a gate that does not say otherwise never signals`() = runTest {
        var signals = 0
        val plain = AutomaticSpeechGate { true }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { plain.changes.collect { signals++ } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { NoAutomaticSpeech.changes.collect { signals++ } }
        assertEquals(0, signals)
    }

    @Test
    fun `common_sounds off - no sound, no pool, no automatic speech, whatever the mute says`() {
        val f = Fixture(soundsOn = false)
        assertFalse(f.sounds.isAudible)
        assertFalse(f.sounds.isAutomaticSpeechAllowed())
        for (sound in KidSound.entries) f.sounds.play(sound)
        assertTrue(f.pools.isEmpty())
        assertFalse(f.sounds.hasPool)

        // The parent turns sounds on (applied when they leave the parent area): the next clip plays.
        f.flags.soundsOn = true
        f.sounds.play(KidSound.TAP)
        assertEquals(listOf(KidSound.TAP), f.played)
        // And off again: silent at once.
        f.flags.soundsOn = false
        f.sounds.play(KidSound.TAP)
        assertEquals(listOf(KidSound.TAP), f.played)
        assertFalse(f.sounds.isAutomaticSpeechAllowed())
    }

    @Test
    fun `before the look settings are loaded nothing plays and nothing is spoken`() {
        val f = Fixture(look = LookSettings.NotLoaded)
        assertFalse(f.sounds.isAudible)
        assertFalse(f.sounds.isAutomaticSpeechAllowed())
        f.sounds.play(KidSound.TAP)
        assertTrue(f.pools.isEmpty())
        // Even a "not muted" value does not count until it is the loaded one.
        val unloaded = Fixture(look = LookSettings(muted = false, isLoaded = false))
        assertFalse(unloaded.sounds.isAutomaticSpeechAllowed())
    }

    @Test
    fun `the pool is created lazily, by the first clip that may play`() {
        val f = Fixture()
        assertFalse(f.sounds.hasPool)
        assertTrue(f.pools.isEmpty())
        f.sounds.play(KidSound.TAP)
        assertTrue(f.sounds.hasPool)
    }

    @Test
    fun `the pool is released in onStop and in onDestroy, and the next clip makes a new one`() {
        val f = Fixture()
        val owner = Owner()
        owner.registry.addObserver(f.sounds)
        owner.registry.currentState = Lifecycle.State.RESUMED
        f.sounds.play(KidSound.TAP)
        assertFalse(f.pools[0].released)

        owner.registry.currentState = Lifecycle.State.CREATED // onPause, onStop
        assertTrue("released in onStop", f.pools[0].released)
        assertFalse(f.sounds.hasPool)

        owner.registry.currentState = Lifecycle.State.RESUMED
        f.sounds.play(KidSound.POP)
        assertEquals(2, f.pools.size)
        assertEquals(listOf(KidSound.POP), f.pools[1].played)

        // onDestroy alone releases too (KidSounds does not rely on onStop having run).
        f.sounds.onDestroy(owner)
        assertTrue("released in onDestroy", f.pools[1].released)
        f.sounds.release() // harmless when there is nothing to release
        owner.registry.currentState = Lifecycle.State.DESTROYED
        assertEquals(2, f.pools.size)
    }

    @Test
    fun `the real pool loads the six generated clips and plays a clip once it is loaded`() {
        val context = RuntimeEnvironment.getApplication()
        val clips = SoundPoolClips(context)
        val shadow = shadowOf(clips.pool)
        // Asked for before it is loaded: it plays when its load completes.
        clips.play(KidSound.POP)
        assertFalse(shadow.wasResourcePlayed(KidSound.POP.clip))
        shadow.notifyResourceLoaded(KidSound.POP.clip, true)
        assertTrue(shadow.wasResourcePlayed(KidSound.POP.clip))
        // Loaded already: it plays at once.
        shadow.notifyResourceLoaded(KidSound.TAP.clip, true)
        assertFalse(shadow.wasResourcePlayed(KidSound.TAP.clip))
        clips.play(KidSound.TAP)
        assertTrue(shadow.wasResourcePlayed(KidSound.TAP.clip))
        // A clip that failed to load never plays.
        shadow.notifyResourceLoaded(KidSound.ERROR_BOOP.clip, false)
        clips.play(KidSound.ERROR_BOOP)
        assertFalse(shadow.wasResourcePlayed(KidSound.ERROR_BOOP.clip))
        clips.release()
        clips.play(KidSound.TAP) // after release: nothing, no crash
        clips.release()
    }

    @Test
    fun `KidSounds_create builds a real pool only when a clip may play`() {
        val context = RuntimeEnvironment.getApplication()
        val flags = Flags(soundsOn = false)
        val sounds = KidSounds.create(context, flags, InMemoryLookStore())
        sounds.play(KidSound.TAP)
        assertFalse(sounds.hasPool)
        flags.soundsOn = true
        sounds.play(KidSound.TAP)
        assertTrue(sounds.hasPool)
        sounds.release()
        assertFalse(sounds.hasPool)
    }

    @Test
    fun `each category's resource is its generated clip`() {
        val resources = RuntimeEnvironment.getApplication().resources
        assertEquals(6, KidSound.entries.size)
        for (sound in KidSound.entries) {
            assertEquals(SoundGenerator.resourceName(sound), resources.getResourceEntryName(sound.clip))
            assertEquals("raw", resources.getResourceTypeName(sound.clip))
            val packaged = resources.openRawResource(sound.clip).use { it.readBytes() }
            assertArrayEquals("$sound", SoundGenerator.wav(sound), packaged)
        }
    }

    @Test
    fun `outside the theme sounds are silent and automatic speech is not allowed`() {
        SilentSoundPlayer.play(KidSound.TAP)
        assertFalse(NoAutomaticSpeech.isAutomaticSpeechAllowed())
    }
}
