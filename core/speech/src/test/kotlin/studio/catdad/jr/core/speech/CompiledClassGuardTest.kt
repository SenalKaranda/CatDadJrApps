package studio.catdad.jr.core.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.testing.ClassFile
import studio.catdad.jr.core.testing.CompiledClasses
import studio.catdad.jr.core.testing.DiagnosticsCallGuard

/**
 * The speech rules, checked on this module's **compiled** classes, so that no spelling escapes (a fully qualified
 * name, an import alias, an inline function from elsewhere):
 *
 * - only AndroidTts.kt touches `android.speech.tts`, the package manager and `Settings`;
 * - of `TextToSpeech`, only what the offline-only design needs is called: never `setLanguage` (it picks the engine's
 *   voice for a locale, possibly a network one), `setEngineByPackageName`, `synthesizeToFile`, `addSpeech`,
 *   `addEarcon`, `playEarcon`, `playSilentUtterance` or the deprecated listeners;
 * - no `Bundle` is ever built, so nothing (no `KEY_FEATURE_NETWORK_SYNTHESIS`, no other feature) is ever put in the
 *   `speak` parameters;
 * - no logging of any kind (`android.util.Log`, `println`, `System.out`/`err`, DiagLog), so spoken text cannot be
 *   logged; no networking.
 */
class CompiledClassGuardTest {

    private val compiled: List<ClassFile> by lazy { CompiledClasses.of(KidSpeech::class.java, PACKAGE) }

    private fun hits(rule: (String) -> Boolean, except: (ClassFile) -> Boolean = { false }): List<String> =
        compiled.filterNot(except).flatMap { file -> file.all.filter(rule).map { "${file.name} (${file.sourceFile}): $it" } }

    @Test
    fun theCompiledClassesAreRead() {
        assertTrue("too few classes: ${compiled.size}", compiled.size >= 10)
        val adapter = compiled.filter { it.sourceFile == ADAPTER }.flatMap { it.members }.toSet()
        for (call in listOf("$TTS.<init>", "$TTS.speak", "$TTS.setVoice", "$TTS.shutdown", "android/content/pm/PackageManager.queryIntentServices")) {
            assertTrue("the scan sees $call in $ADAPTER", call in adapter)
        }
    }

    @Test
    fun onlyTheAdapterTouchesTheSpeechPlatform() {
        val outside = hits(::isPlatform) { it.sourceFile == ADAPTER }
        assertEquals("android.speech.tts, PackageManager or Settings outside $ADAPTER", emptyList<String>(), outside)
    }

    @Test
    fun onlyTheNeededTextToSpeechCallsAreMade() {
        val calls = compiled.flatMap { it.members }.filter { it.startsWith("$TTS.") }.toSet()
        assertEquals("TextToSpeech members other than the allowed ones", emptySet<String>(), calls - ALLOWED_TTS_CALLS)
    }

    @Test
    fun noSpeakParametersAreEverBuilt() {
        assertEquals(emptyList<String>(), hits({ it == "android/os/Bundle" || it.startsWith("android/os/Bundle.") }))
    }

    @Test
    fun noLoggingAndNoNetworking() {
        assertEquals(emptyList<String>(), hits({ ref -> LOGGING.any { ref == it || ref.startsWith("$it.") } }))
        assertEquals(emptyList<String>(), hits({ ref -> NETWORK.any { ref.startsWith(it) } }))
        // Nothing for the diagnostics guard to judge either: this module does not log at all.
        assertEquals(emptyList<Any>(), DiagnosticsCallGuard.check(compiled))
    }

    /** `android.speech.tts`, the package manager (and its nested classes) and `Settings` (and `Settings.Secure`). */
    private fun isPlatform(ref: String): Boolean =
        ref.startsWith("android/speech/tts/") ||
            PLATFORM_CLASSES.any { ref == it || ref.startsWith("$it.") || ref.startsWith("$it$") }

    private companion object {
        const val PACKAGE = "studio/catdad/jr/core/speech"
        const val ADAPTER = "AndroidTts.kt"
        const val TTS = "android/speech/tts/TextToSpeech"

        val PLATFORM_CLASSES = listOf("android/content/pm/PackageManager", "android/provider/Settings")

        val ALLOWED_TTS_CALLS = setOf(
            "<init>", "setOnUtteranceProgressListener", "getVoices", "getDefaultVoice", "setVoice", "setSpeechRate",
            "setAudioAttributes", "speak", "stop", "shutdown", "getMaxSpeechInputLength",
        ).map { "$TTS.$it" }.toSet()

        val LOGGING = listOf(
            "android/util/Log", "kotlin/io/ConsoleKt", "java/lang/System.out", "java/lang/System.err", "android/util/Slog",
            "android/util/EventLog", "java/lang/Throwable.printStackTrace", "studio/catdad/jr/core/diagnostics/DiagLog",
        )

        val NETWORK = listOf("java/net/", "javax/net/", "android/net/", "okhttp3/", "com/google/firebase/")
    }
}
