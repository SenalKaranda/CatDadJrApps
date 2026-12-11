package studio.catdad.jr.core.speech

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.features.CommonFeatures
import studio.catdad.jr.core.speech.SpeechTestFeatures.LetterEcho
import studio.catdad.jr.core.speech.SpeechTestFeatures.ReadAloud
import java.util.Locale

/** The pure rules: which engines and voices may speak, and the app's speech features. Plain JVM tests. */
class SelectionTest {

    // ---- engines: system engines only (00 §13 WP-C07) ----

    private val google = EngineService("com.google.android.tts", priority = 0, applicationFlags = ApplicationInfo.FLAG_SYSTEM)
    private val samsungUpdated = EngineService(
        "com.samsung.SMT",
        priority = 0,
        applicationFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
    )
    private val downloaded = EngineService("com.example.cloudvoice", priority = 100, applicationFlags = ApplicationInfo.FLAG_INSTALLED)

    @Test
    fun aDownloadedEngineIsNeverChosenEvenAsTheDefault() {
        assertEquals(listOf(google.packageName), EngineSelection.systemEngines(listOf(downloaded, google), defaultEngine = downloaded.packageName))
        assertEquals(emptyList<String>(), EngineSelection.systemEngines(listOf(downloaded), defaultEngine = downloaded.packageName))
        assertEquals(emptyList<String>(), EngineSelection.systemEngines(emptyList(), defaultEngine = null))
    }

    @Test
    fun systemAndUpdatedSystemEnginesQualify() {
        assertTrue(EngineSelection.isSystemApp(ApplicationInfo.FLAG_SYSTEM))
        assertTrue(EngineSelection.isSystemApp(ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
        assertFalse(EngineSelection.isSystemApp(0))
        assertFalse(EngineSelection.isSystemApp(ApplicationInfo.FLAG_INSTALLED or ApplicationInfo.FLAG_HAS_CODE))
        assertEquals(
            listOf(google.packageName, samsungUpdated.packageName),
            EngineSelection.systemEngines(listOf(samsungUpdated, google), defaultEngine = null),
        )
    }

    @Test
    fun theUsersDefaultSystemEngineComesFirstThenPriority() {
        assertEquals(
            listOf(samsungUpdated.packageName, google.packageName),
            EngineSelection.systemEngines(listOf(google, samsungUpdated), defaultEngine = samsungUpdated.packageName),
        )
        val preferred = google.copy(packageName = "com.vendor.tts", priority = 5)
        assertEquals(
            listOf(preferred.packageName, google.packageName),
            EngineSelection.systemEngines(listOf(google, preferred), defaultEngine = null),
        )
    }

    @Test
    fun aPackageWithTwoTtsServicesIsNotAnEngine() {
        // TextToSpeech binds a package only if exactly one TTS service resolves in it; otherwise it falls back.
        assertEquals(listOf(google.packageName), EngineSelection.systemEngines(listOf(samsungUpdated, samsungUpdated, google), defaultEngine = null))
    }

    // WP-C07 security review, MEDIUM 1: TextToSpeech falls back to the user's default engine.
    @Test
    fun aDownloadedDefaultEngineIsOneThatIsInstalledAndNotPartOfTheSystemImage() {
        val all = listOf(google, samsungUpdated, downloaded)
        assertTrue(EngineSelection.isDownloadedDefault(all, defaultEngine = downloaded.packageName))
        assertTrue("with no system engine at all, too", EngineSelection.isDownloadedDefault(listOf(downloaded), defaultEngine = downloaded.packageName))
        // Stricter than TextToSpeech, which accepts a default only with exactly one TTS service: any service counts.
        assertTrue(EngineSelection.isDownloadedDefault(listOf(google, downloaded, downloaded), defaultEngine = downloaded.packageName))
        val mixed = downloaded.copy(applicationFlags = ApplicationInfo.FLAG_SYSTEM)
        assertTrue("one service of the package without the system flags is enough", EngineSelection.isDownloadedDefault(listOf(mixed, downloaded), defaultEngine = downloaded.packageName))

        assertFalse("a system engine as the default", EngineSelection.isDownloadedDefault(all, defaultEngine = google.packageName))
        assertFalse("an updated system engine as the default", EngineSelection.isDownloadedDefault(all, defaultEngine = samsungUpdated.packageName))
        assertFalse("no default set", EngineSelection.isDownloadedDefault(all, defaultEngine = null))
        assertFalse("an empty setting", EngineSelection.isDownloadedDefault(all, defaultEngine = ""))
        assertFalse("a default that is not an installed engine", EngineSelection.isDownloadedDefault(all, defaultEngine = "com.example.uninstalled"))
        assertFalse("package names are compared exactly", EngineSelection.isDownloadedDefault(all, defaultEngine = downloaded.packageName.uppercase()))
        assertFalse(EngineSelection.isDownloadedDefault(emptyList(), defaultEngine = downloaded.packageName))
    }

    // ---- voices: offline only (00 §13 WP-C07) ----

    private val english = VoiceLocales(Locale.ENGLISH, listOf(Locale.US))

    @Test
    fun onlyInstalledVoicesThatNeedNoNetworkAreOffline() {
        assertTrue(VoiceSelection.isOffline(Voices.EnUsLocal))
        assertFalse(VoiceSelection.isOffline(Voices.EnUsNetwork))
        assertFalse(VoiceSelection.isOffline(Voices.EnUsNotInstalled))
        assertFalse(VoiceSelection.isOffline(Voices.EnUsNetworkSynthesis))
    }

    @Test
    fun aNetworkVoiceIsNeverChosen() {
        val onlyNetwork = listOf(Voices.EnUsNetwork, Voices.EnUsNotInstalled, Voices.EnUsNetworkSynthesis)
        assertNull(VoiceSelection.choose(onlyNetwork, engineDefault = Voices.EnUsNetwork, locales = english))
        // Even the best-rated network voice loses to a plain offline one.
        val better = Voices.EnUsNetwork.copy(quality = 500, latency = 100)
        val plain = Voices.EnGbLocal.copy(quality = 100, latency = 500)
        assertEquals(plain, VoiceSelection.choose(listOf(better, plain), engineDefault = better, locales = english))
    }

    @Test
    fun theVoiceMustSpeakTheAppsLanguage() {
        assertNull(VoiceSelection.choose(listOf(Voices.FrFrLocal), engineDefault = Voices.FrFrLocal, locales = english))
        // A French device still hears the English strings in an English voice.
        val frenchDevice = VoiceLocales(Locale.ENGLISH, listOf(Locale.FRANCE))
        assertEquals(Voices.EnUsLocal, VoiceSelection.choose(listOf(Voices.FrFrLocal, Voices.EnUsLocal), engineDefault = null, locales = frenchDevice))
        // Three-letter and legacy codes count as the same language.
        assertTrue(VoiceSelection.sameLanguage(Locale.forLanguageTag("eng"), Locale.ENGLISH))
        assertTrue(VoiceSelection.sameLanguage(Locale.forLanguageTag("iw"), Locale.forLanguageTag("he")))
        assertFalse(VoiceSelection.sameLanguage(Locale.ROOT, Locale.ENGLISH))
    }

    @Test
    fun theEnginesOfflineDefaultVoiceIsPreferred() {
        val voices = listOf(Voices.EnUsLocal.copy(quality = 500), Voices.EnGbLocal)
        assertEquals(Voices.EnGbLocal, VoiceSelection.choose(voices, engineDefault = Voices.EnGbLocal, locales = english))
    }

    @Test
    fun otherwiseTheDevicesCountryThenQualityThenLatency() {
        val british = VoiceLocales(Locale.ENGLISH, listOf(Locale.UK, Locale.US))
        assertEquals(Voices.EnGbLocal, VoiceSelection.choose(listOf(Voices.EnUsLocal, Voices.EnGbLocal), engineDefault = null, locales = british))
        val fast = Voices.EnUsLocal.copy(name = "fast", latency = 100)
        val good = Voices.EnUsLocal.copy(name = "good", quality = 500, latency = 400)
        assertEquals(good, VoiceSelection.choose(listOf(fast, good), engineDefault = null, locales = english))
        assertEquals(fast, VoiceSelection.choose(listOf(fast, good.copy(quality = 400)), engineDefault = null, locales = english))
        // The text locale's own country wins over the device's (values-en-rGB strings: a British voice).
        val britishText = VoiceLocales(Locale.UK, listOf(Locale.US))
        assertEquals(Voices.EnGbLocal, VoiceSelection.choose(listOf(Voices.EnUsLocal, Voices.EnGbLocal), engineDefault = null, locales = britishText))
    }

    // ---- the app's speech features ----

    @Test
    fun spokenLabelsAreAlwaysAutomaticSpeech() {
        val features = SpeechFeatures(automatic = setOf(LetterEcho), requested = setOf(ReadAloud))
        assertEquals(setOf(CommonFeatures.SpokenLabels, LetterEcho), features.automatic)
        assertEquals(setOf(ReadAloud), features.requested)
        assertEquals(setOf(CommonFeatures.SpokenLabels), SpeechFeatures().all)
    }

    @Test
    fun aFlagIsOneKindOfSpeechAndSoundsIsNoSpeechFeature() {
        assertThrows(IllegalArgumentException::class.java) { SpeechFeatures(automatic = setOf(ReadAloud), requested = setOf(ReadAloud)) }
        assertThrows(IllegalArgumentException::class.java) { SpeechFeatures(requested = setOf(CommonFeatures.SpokenLabels)) }
        assertThrows(IllegalArgumentException::class.java) { SpeechFeatures(automatic = setOf(CommonFeatures.Sounds)) }
        assertThrows(IllegalArgumentException::class.java) { SpeechFeatures(requested = setOf(CommonFeatures.Sounds)) }
    }

    @Test
    fun theRateIsClampedToAKidFriendlyRange() {
        assertEquals(0.6f, SpeechEngine.clampRate(0.1f))
        assertEquals(1.2f, SpeechEngine.clampRate(4f))
        assertEquals(0.85f, SpeechEngine.clampRate(0.85f))
        assertEquals(1.0f, SpeechEngine.clampRate(Float.NaN))
        assertEquals(0.6f, SpeechEngine.clampRate(Float.NEGATIVE_INFINITY))
        assertEquals(1.2f, NoSpeech.setRate(Float.POSITIVE_INFINITY))
    }

    @Test
    fun noSpeechNeverSpeaks() {
        assertFalse(NoSpeech.speakLabel("Stamps"))
        assertFalse(NoSpeech.echoLetter('a', LetterEcho))
        var done = false
        assertFalse(NoSpeech.readAloud("Hello", ReadAloud) { done = true })
        assertFalse(done)
        assertEquals(SpeechAvailability.Off, NoSpeech.availability.value)
    }

    @Test
    fun theParentHintIsForProblemsOnly() {
        assertEquals(
            setOf(
                SpeechAvailability.NoEngine,
                SpeechAvailability.NoOfflineVoice,
                SpeechAvailability.Failed,
                SpeechAvailability.NonSystemDefault,
            ),
            SpeechAvailability.entries.filter { it.needsParentHint }.toSet(),
        )
    }
}
