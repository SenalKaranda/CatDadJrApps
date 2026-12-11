package studio.catdad.jr.core.speech

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The app's [SpeechEngine] in the kid UI. Outside [ProvideSpeech] it is [NoSpeech], which never speaks (previews,
 * screenshot tests, a screen composed on its own).
 */
val LocalSpeech: ProvidableCompositionLocal<SpeechEngine> = staticCompositionLocalOf { NoSpeech }

/**
 * Provides [speech] (the app's [KidSpeech]) to [content]. The app wraps its kid UI once, inside `ProvideFeatures`
 * and `CatDadJrTheme` (docs/build/README.md §3.7).
 */
@Composable
fun ProvideSpeech(speech: SpeechEngine, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSpeech provides speech, content = content)
}

/**
 * Speaks [label] through [LocalSpeech]: the long-press hook of the kit's buttons and swatches, for example
 * `KidToolButton(…, onSpeakLabel = rememberLabelSpeaker(label))`, `KidIconButton(…, onSpeakLabel = …)`,
 * `KidColorSwatch(…, onSpeakName = rememberLabelSpeaker(name))`. The kit offers the long-press only while
 * `common.spoken_labels` is on and asks the theme's `AutomaticSpeechGate` first; [SpeechEngine.speakLabel] checks
 * both again. For `KidTextField(onSpeakLabel = …)`, which passes the text, use `LocalSpeech.current::speakLabel`.
 */
@Composable
fun rememberLabelSpeaker(label: String): () -> Unit {
    val speech = LocalSpeech.current
    return remember(speech, label) { { speech.speakLabel(label) } }
}
