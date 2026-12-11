package studio.catdad.jr.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.SoundEffectOnInteraction
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.motion.KidMotion
import studio.catdad.jr.core.designsystem.motion.LocalKidMotion
import studio.catdad.jr.core.designsystem.motion.MotionLevel
import studio.catdad.jr.core.designsystem.motion.rememberSystemAnimationsRemoved
import studio.catdad.jr.core.designsystem.settings.LookSettings
import studio.catdad.jr.core.designsystem.size.LocalHandedness
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.AutomaticSpeechGate
import studio.catdad.jr.core.designsystem.sound.KidSoundPlayer
import studio.catdad.jr.core.designsystem.sound.LocalAutomaticSpeechGate
import studio.catdad.jr.core.designsystem.sound.LocalKidSoundPlayer
import studio.catdad.jr.core.designsystem.sound.NoAutomaticSpeech
import studio.catdad.jr.core.designsystem.sound.SilentSoundPlayer
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.features.LocalFeatures

/**
 * The "Playful Expressive" theme of the kid UI (00-shared-platform §7), on Material 3 Expressive
 * ([MaterialExpressiveTheme]). Put it around every kid-facing screen, inside `ProvideFeatures`:
 *
 * ```
 * ProvideFeatures(flags) {
 *     val look by lookStore.settings.collectAsState()
 *     CatDadJrTheme(AppBrand.SKETCHPAD, look, sounds = kidSounds) { … }
 * }
 * ```
 *
 * From the parent's flags and [look] it provides:
 * - the colour scheme: the child's theme while `common.kid_theme_picker` is on, else the parent's; "Follow system"
 *   maps Signature to its dark variant while [systemDark];
 * - the kid typography (nothing below 20 sp) in the bundled fonts, or the system font while none is bundled;
 * - the UI size ([LocalUiSize]: the parent's choice, else the default of the age preset) and the handedness
 *   ([LocalHandedness]);
 * - the motion level ([LocalKidMotion]): none when the system's "Remove animations" is on, calm with
 *   `common.calm_motion`, else full, also for Material's own components;
 * - sounds ([LocalKidSoundPlayer]) and the gate for automatic speech ([LocalAutomaticSpeechGate]); the platform's
 *   own click sound is switched off inside, so the kid mute button mutes everything (00 §2.1);
 * - haptics: [LocalHapticFeedback] does nothing while `common.haptics` is off. When it is on, the platform decides
 *   (it honours the system's touch-feedback setting).
 *
 * [sounds] is the app's `KidSounds`; when it is also an [AutomaticSpeechGate] (as `KidSounds` is), it is the
 * [speechGate] too.
 */
@Composable
fun CatDadJrTheme(
    brand: AppBrand,
    look: LookSettings,
    sounds: KidSoundPlayer = SilentSoundPlayer,
    speechGate: AutomaticSpeechGate = sounds as? AutomaticSpeechGate ?: NoAutomaticSpeech,
    systemDark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val features = LocalFeatures.current
    val theme = look.theme(kidMayChoose = features[CommonFeatures.KidThemePicker])
    val colorScheme = KidColorSchemes.resolve(brand, theme, look.followSystem, systemDark)
    val motion = KidMotion.of(
        MotionLevel.of(
            systemAnimationsRemoved = rememberSystemAnimationsRemoved(),
            calmMotion = features[CommonFeatures.CalmMotion],
        ),
    )
    val fonts = rememberKidFonts()
    val typography = remember(fonts) { KidTypography.kid(fonts) }
    val platformHaptics = LocalHapticFeedback.current
    val haptics = if (features[CommonFeatures.Haptics]) platformHaptics else NoHaptics

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = motion.materialScheme,
        shapes = KidShapes,
        typography = typography,
    ) {
        CompositionLocalProvider(
            LocalUiSize provides look.uiSize(features.preset),
            LocalHandedness provides look.handedness,
            LocalKidMotion provides motion,
            LocalKidSoundPlayer provides sounds,
            LocalAutomaticSpeechGate provides speechGate,
            LocalHapticFeedback provides haptics,
        ) {
            SoundEffectOnInteraction(false, content)
        }
    }
}

/**
 * The theme of the parent area (00-shared-platform §6.7): an ordinary adult Material 3 screen. The app's Signature
 * colours, light or dark with the system; the standard Material type scale and motion; standard 48 dp targets. The
 * platform's click sound is off here too, so the app never makes a sound the parent's master switch does not govern.
 */
@Composable
fun CatDadJrParentTheme(
    brand: AppBrand,
    systemDark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val fonts = rememberKidFonts()
    val typography = remember(fonts) { KidTypography.parent(fonts) }
    MaterialTheme(colorScheme = KidColorSchemes.parent(brand, systemDark), typography = typography) {
        SoundEffectOnInteraction(false, content)
    }
}

/** The app's bundled fonts ([KidFonts.load]), or the system fallback while none is bundled. */
@Composable
fun rememberKidFonts(): KidFonts {
    val context = LocalContext.current
    return remember(context) { KidFonts.load(context.applicationContext.assets) }
}

/** Bold, rounded corners for the kid UI (00 §1: "bold rounded shapes"). */
internal val KidShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

/** `common.haptics` off: no vibration at all, from our components or from Material's. */
internal object NoHaptics : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}
