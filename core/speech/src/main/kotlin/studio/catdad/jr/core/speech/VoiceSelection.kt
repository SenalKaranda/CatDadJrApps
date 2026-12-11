package studio.catdad.jr.core.speech

import android.speech.tts.TextToSpeech
import java.util.Locale
import java.util.MissingResourceException

/**
 * Which voice speaks (00-shared-platform §13 WP-C07: "offline voices only"). Pure, so that the rule is tested on its
 * own.
 *
 * A voice may speak only if it works without the network and is installed: `Voice.isNetworkConnectionRequired()` is
 * false, and its features list neither `KEY_FEATURE_NOT_INSTALLED` (selecting it would make the engine download it)
 * nor `KEY_FEATURE_NETWORK_SYNTHESIS` (it may synthesise on a server). A network voice is never selected, whatever
 * else is missing: then speech stays silent and [SpeechAvailability.NoOfflineVoice] tells the parent area.
 *
 * It must also speak the language of the app's text. Among those voices: the engine's default voice (the parent's
 * choice in the system settings) if it is one of them; otherwise the country of the app's text locale or of the
 * device's locales for that language, in order (an en-GB device gets the British voice); then the best quality, the
 * lowest latency, and the name, so the choice is stable.
 */
internal object VoiceSelection {

    /** True if [voice] works without the network and is installed. */
    // KEY_FEATURE_NETWORK_SYNTHESIS is deprecated since API 21 (isNetworkConnectionRequired replaced it), but a voice
    // that still advertises it may synthesise on a server: refused too.
    @Suppress("DEPRECATION")
    fun isOffline(voice: VoiceInfo): Boolean =
        !voice.requiresNetwork &&
            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features &&
            TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS !in voice.features

    /** The voice to use, or null if no offline voice speaks the app's language. */
    fun choose(voices: Collection<VoiceInfo>, engineDefault: VoiceInfo?, locales: VoiceLocales): VoiceInfo? {
        val usable = voices.filter { isOffline(it) && sameLanguage(it.locale, locales.text) }
        if (usable.isEmpty()) return null
        if (engineDefault != null) usable.firstOrNull { it.name == engineDefault.name }?.let { return it }
        val countries = (listOf(locales.text) + locales.device.filter { sameLanguage(it, locales.text) })
            .map(::countryKey).filter(String::isNotEmpty).distinct()
        return usable.minWith(
            compareBy<VoiceInfo> { voice -> countries.indexOf(countryKey(voice.locale)).let { if (it < 0) Int.MAX_VALUE else it } }
                .thenByDescending { it.quality }
                .thenBy { it.latency }
                .thenBy { it.name },
        )
    }

    /** Same language: by the two-letter code, or by the three-letter one (engines may use either; "iw" is "he"). */
    fun sameLanguage(a: Locale, b: Locale): Boolean =
        a.language.isNotEmpty() && b.language.isNotEmpty() &&
            (a.language.equals(b.language, ignoreCase = true) || languageKey(a) == languageKey(b))

    private fun languageKey(locale: Locale): String =
        try {
            locale.isO3Language
        } catch (_: MissingResourceException) {
            locale.language
        }.lowercase(Locale.ROOT)

    private fun countryKey(locale: Locale): String =
        try {
            locale.isO3Country
        } catch (_: MissingResourceException) {
            locale.country
        }.uppercase(Locale.ROOT)
}
