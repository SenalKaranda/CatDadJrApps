package studio.catdad.jr.core.designsystem.theme

import android.provider.Settings
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import studio.catdad.jr.core.designsystem.motion.KidMotion
import studio.catdad.jr.core.designsystem.motion.LocalKidMotion
import studio.catdad.jr.core.designsystem.motion.MotionLevel
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.size.Handedness
import studio.catdad.jr.core.designsystem.size.LocalHandedness
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.size.UiSize
import studio.catdad.jr.core.designsystem.sound.AutomaticSpeechGate
import studio.catdad.jr.core.designsystem.sound.KidSoundPlayer
import studio.catdad.jr.core.designsystem.sound.LocalAutomaticSpeechGate
import studio.catdad.jr.core.designsystem.sound.LocalKidSoundPlayer
import studio.catdad.jr.core.designsystem.sound.NoAutomaticSpeech
import studio.catdad.jr.core.designsystem.sound.SilentSoundPlayer
import studio.catdad.jr.core.designsystem.testing.DsFeatures
import studio.catdad.jr.core.designsystem.testing.KidTestContent
import studio.catdad.jr.core.designsystem.testing.RecordingHaptics
import studio.catdad.jr.core.designsystem.testing.RecordingSounds
import studio.catdad.jr.core.features.AgePreset
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.FeatureFlags
import studio.catdad.jr.core.features.ProvideFeatures
import studio.catdad.jr.core.testing.FakeFeatureFlags

/** What `CatDadJrTheme` provides from the flags and the look settings (00-shared-platform §7.1–§7.6). */
@RunWith(RobolectricTestRunner::class)
class CatDadJrThemeTest {

    @get:Rule
    val compose = createComposeRule()

    private class Seen {
        lateinit var colors: ColorScheme
        lateinit var typography: Typography
        lateinit var uiSize: UiSize
        lateinit var handedness: Handedness
        lateinit var motion: KidMotion
        lateinit var sounds: KidSoundPlayer
        lateinit var speech: AutomaticSpeechGate
        lateinit var haptics: HapticFeedback
    }

    private var flags: FeatureFlags by mutableStateOf(DsFeatures.fullMotion())
    private var look by mutableStateOf(LookSettings.Default)
    private var systemDark by mutableStateOf(false)
    private var brand by mutableStateOf(AppBrand.SKETCHPAD)
    private val sounds = RecordingSounds()
    private val platformHaptics = RecordingHaptics()
    private val seen = Seen()

    private fun show() {
        compose.setContent {
            KidTestContent(flags, look, brand, sounds, platformHaptics, systemDark) {
                seen.colors = MaterialTheme.colorScheme
                seen.typography = MaterialTheme.typography
                seen.uiSize = LocalUiSize.current
                seen.handedness = LocalHandedness.current
                seen.motion = LocalKidMotion.current
                seen.sounds = LocalKidSoundPlayer.current
                seen.speech = LocalAutomaticSpeechGate.current
                seen.haptics = LocalHapticFeedback.current
            }
        }
        compose.waitForIdle()
    }

    private fun expect(expected: ColorScheme, message: String) {
        compose.waitForIdle()
        assertEquals(message, expected.primary, seen.colors.primary)
        assertEquals(message, expected.surface, seen.colors.surface)
        assertEquals(message, expected.onSurface, seen.colors.onSurface)
    }

    @Test
    fun `each app has its own Signature scheme`() {
        show()
        for (app in AppBrand.entries) {
            brand = app
            expect(KidColorSchemes.scheme(app, KidTheme.SIGNATURE), "$app")
        }
        assertEquals(4, AppBrand.entries.map { KidColorSchemes.scheme(it, KidTheme.SIGNATURE).primary }.toSet().size)
    }

    @Test
    fun `the child's theme applies only while the kid theme picker is on`() {
        look = LookSettings(parentTheme = KidTheme.OCEAN, kidTheme = KidTheme.CANDY)
        show()
        expect(KidColorSchemes.scheme(brand, KidTheme.CANDY), "picker on: the child's pick")
        flags = DsFeatures.allOnExcept(CommonFeatures.KidThemePicker)
        expect(KidColorSchemes.scheme(brand, KidTheme.OCEAN), "picker off: the parent's theme")
    }

    @Test
    fun `follow system maps Signature to its dark variant, and Night Sky is always dark`() {
        look = LookSettings(followSystem = true)
        systemDark = true
        show()
        expect(KidColorSchemes.scheme(brand, KidTheme.SIGNATURE, signatureDark = true), "follow system, dark")
        systemDark = false
        expect(KidColorSchemes.scheme(brand, KidTheme.SIGNATURE), "follow system, light")
        look = LookSettings(followSystem = false)
        systemDark = true
        expect(KidColorSchemes.scheme(brand, KidTheme.SIGNATURE), "not following: light although the system is dark")
        look = LookSettings(parentTheme = KidTheme.NIGHT_SKY)
        systemDark = false
        expect(KidColorSchemes.scheme(brand, KidTheme.NIGHT_SKY), "Night Sky")
        assertTrue(KidTheme.NIGHT_SKY.isDark)
    }

    @Test
    fun `the UI size is the preset's default unless the parent chose one, and handedness follows the setting`() {
        flags = FakeFeatureFlags.of(DsFeatures.registry, AgePreset.GROWING)
        show()
        assertEquals(UiSize.MEDIUM, seen.uiSize)
        assertEquals(Handedness.RIGHT, seen.handedness)
        flags = FakeFeatureFlags.of(DsFeatures.registry, AgePreset.BIG_KID)
        compose.waitForIdle()
        assertEquals(UiSize.STANDARD, seen.uiSize)
        flags = FakeFeatureFlags.of(DsFeatures.registry, AgePreset.LITTLE)
        compose.waitForIdle()
        assertEquals(UiSize.LARGE, seen.uiSize)
        look = LookSettings(uiSize = UiSize.STANDARD, leftHanded = true)
        compose.waitForIdle()
        assertEquals(UiSize.STANDARD, seen.uiSize)
        assertEquals(Handedness.LEFT, seen.handedness)
    }

    @Test
    fun `motion is full by default and calm with common_calm_motion`() {
        show()
        assertEquals(MotionLevel.FULL, seen.motion.level)
        assertTrue(seen.motion.particles)
        assertEquals(0.9f, seen.motion.pressScale, 0f)
        flags = DsFeatures.allOn()
        compose.waitForIdle()
        assertEquals(MotionLevel.CALM, seen.motion.level)
        assertTrue(!seen.motion.particles)
        assertEquals("calm: no squish", 1f, seen.motion.pressScale, 0f)
        assertTrue("calm: a fade instead", seen.motion.pressAlpha < 1f)
    }

    @Test
    fun `animator scale 0 means no motion, whatever the flag says`() {
        val resolver = RuntimeEnvironment.getApplication().contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        show()
        assertEquals(MotionLevel.NONE, seen.motion.level)
        assertTrue(!seen.motion.particles)
        assertEquals(1f, seen.motion.pressScale, 0f)
        assertEquals(1f, seen.motion.pressAlpha, 0f)
        flags = DsFeatures.allOn()
        compose.waitForIdle()
        assertEquals("remove animations wins over calm", MotionLevel.NONE, seen.motion.level)
    }

    @Test
    fun `the motion levels`() {
        assertEquals(MotionLevel.FULL, MotionLevel.of(systemAnimationsRemoved = false, calmMotion = false))
        assertEquals(MotionLevel.CALM, MotionLevel.of(systemAnimationsRemoved = false, calmMotion = true))
        assertEquals(MotionLevel.NONE, MotionLevel.of(systemAnimationsRemoved = true, calmMotion = false))
        assertEquals(MotionLevel.NONE, MotionLevel.of(systemAnimationsRemoved = true, calmMotion = true))
        assertSame(KidMotion.of(MotionLevel.CALM), KidMotion.of(MotionLevel.CALM))
    }

    @Test
    fun `sounds and the speech gate come from the app's player`() {
        show()
        assertSame(sounds, seen.sounds)
        assertSame("KidSounds is the speech gate too", sounds, seen.speech)
    }

    @Test
    fun `outside the theme everything is on the safe side`() {
        lateinit var player: KidSoundPlayer
        lateinit var gate: AutomaticSpeechGate
        lateinit var size: UiSize
        compose.setContent {
            player = LocalKidSoundPlayer.current
            gate = LocalAutomaticSpeechGate.current
            size = LocalUiSize.current
        }
        compose.waitForIdle()
        assertSame(SilentSoundPlayer, player)
        assertSame(NoAutomaticSpeech, gate)
        assertEquals(UiSize.LARGE, size)
    }

    @Test
    fun `common_haptics off - LocalHapticFeedback does nothing, on - it is the platform's`() {
        show()
        seen.haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        assertEquals(listOf(HapticFeedbackType.Confirm), platformHaptics.performed)
        flags = DsFeatures.allOnExcept(CommonFeatures.Haptics)
        compose.waitForIdle()
        seen.haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        seen.haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        assertEquals("nothing more reached the platform", 1, platformHaptics.performed.size)
    }

    @Test
    fun `the parent theme is plain Material 3 in the app's Signature colours`() {
        lateinit var colors: ColorScheme
        lateinit var typography: Typography
        var dark by mutableStateOf(false)
        compose.setContent {
            ProvideFeatures(DsFeatures.fullMotion()) {
                CompositionLocalProvider(LocalHapticFeedback provides platformHaptics) {
                    CatDadJrParentTheme(AppBrand.NOTEPAD, systemDark = dark) {
                        colors = MaterialTheme.colorScheme
                        typography = MaterialTheme.typography
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(KidColorSchemes.parent(AppBrand.NOTEPAD, systemDark = false).primary, colors.primary)
        assertEquals(KidColorSchemes.scheme(AppBrand.NOTEPAD, KidTheme.SIGNATURE).primary, colors.primary)
        assertEquals(Typography().bodyMedium.fontSize, typography.bodyMedium.fontSize)
        assertEquals(Typography().labelSmall.fontSize, typography.labelSmall.fontSize)
        dark = true
        compose.waitForIdle()
        assertEquals(KidColorSchemes.scheme(AppBrand.NOTEPAD, KidTheme.SIGNATURE, signatureDark = true).primary, colors.primary)
    }
}
