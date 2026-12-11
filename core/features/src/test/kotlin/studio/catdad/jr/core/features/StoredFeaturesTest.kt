package studio.catdad.jr.core.features

import androidx.datastore.core.CorruptionException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** The `features.pb` format and its hardened reader (00-shared-platform §5.1, §8.3). */
class StoredFeaturesTest {

    private val registry = TestFeatures.registry

    private suspend fun read(text: String): StoredFeatures = read(text.encodeToByteArray())

    private suspend fun read(bytes: ByteArray): StoredFeatures = StoredFeaturesSerializer.readFrom(ByteArrayInputStream(bytes))

    private suspend fun write(stored: StoredFeatures): String {
        val out = ByteArrayOutputStream()
        StoredFeaturesSerializer.writeTo(stored, out)
        return out.toByteArray().decodeToString()
    }

    private fun corrupt(text: String): CorruptionException = corrupt(text.encodeToByteArray())

    private fun corrupt(bytes: ByteArray): CorruptionException = assertThrows(CorruptionException::class.java) {
        kotlinx.coroutines.runBlocking { read(bytes) }
    }

    @Test
    fun `the file is versioned JSON and round-trips`() = runTest {
        val settings = FeatureSettings.of(registry, AgePreset.GROWING).withFeature(registry, TestFeatures.Other, true)
        val text = write(settings.toStored(registry))
        assertEquals(
            """{"version":1,"preset":"custom","basePreset":"growing","flags":""" +
                """{"test.base":true,"test.middle":true,"test.other":true,"test.top":true},"resetNotice":false}""",
            text,
        )
        assertEquals(settings, read(text).toSettings(registry))
    }

    @Test
    fun `the fail-safe content is LITTLE with nothing stored, and a corrupt file is replaced with the notice`() = runTest {
        assertEquals(
            """{"version":1,"preset":"little","basePreset":"little","flags":{},"resetNotice":false}""",
            write(StoredFeatures.FailSafe),
        )
        assertEquals(FeatureSettings.Default, StoredFeatures.FailSafe.toSettings(registry))
        assertEquals(StoredFeatures.FailSafe, StoredFeaturesSerializer.defaultValue)

        assertEquals(
            """{"version":1,"preset":"little","basePreset":"little","flags":{},"resetNotice":true}""",
            write(StoredFeatures.ResetFailSafe),
        )
        val reset = StoredFeatures.ResetFailSafe.toSettings(registry)
        assertTrue(reset.resetNotice)
        assertEquals(FeatureSettings.Default, reset.withoutResetNotice())
    }

    @Test
    fun `the reset notice round-trips, and a file from before the notice existed has none`() = runTest {
        val settings = FeatureSettings(AgePreset.GROWING, AgePreset.GROWING, emptyMap(), resetNotice = true)
        assertEquals(settings, read(write(settings.toStored(registry))).toSettings(registry))
        assertFalse(read("""{"version":1,"preset":"growing","flags":{}}""").toSettings(registry).resetNotice)
        corrupt("""{"version":1,"preset":"growing","flags":{},"resetNotice":"yes"}""")
    }

    @Test
    fun `an unknown preset gives the LITTLE values and the reset notice, and keeps unregistered ids`() = runTest {
        val stored = read("""{"version":1,"preset":"teenager","flags":{"test.other":true,"old.thing":true}}""")
        val settings = stored.toSettings(registry)
        assertEquals(AgePreset.LITTLE, settings.preset)
        assertEquals(mapOf("old.thing" to true), settings.stored)
        assertTrue(settings.resetNotice)
        assertEquals(FeatureSettings.Default.resolve(registry), settings.withoutResetNotice().resolve(registry))
    }

    @Test
    fun `an unknown format version gives the LITTLE values and the reset notice`() = runTest {
        val stored = read("""{"version":2,"preset":"big_kid","flags":{"test.other":true}}""")
        assertEquals(FeatureSettings(AgePreset.LITTLE, AgePreset.LITTLE, emptyMap(), resetNotice = true), stored.toSettings(registry))
    }

    @Test
    fun `a named preset whose stored values are not the preset's is labelled CUSTOM, on that preset`() = runTest {
        // The review's example, with the common flags: Little does not allow sharing.
        val common = TestFeatures.common
        val shared = read("""{"version":1,"preset":"little","flags":{"common.share":true}}""").toSettings(common)
        assertEquals(AgePreset.CUSTOM, shared.preset)
        assertEquals(AgePreset.LITTLE, shared.basePreset)
        assertTrue("the stored value is kept", shared.resolve(common)[CommonFeatures.Share])
        assertFalse(shared.resetNotice)

        val other = read("""{"version":1,"preset":"growing","basePreset":"big_kid","flags":{"test.other":true}}""").toSettings(registry)
        assertEquals(AgePreset.CUSTOM, other.preset)
        assertEquals(AgePreset.GROWING, other.basePreset)

        // Values that are the preset's keep its name: some keys stored, none stored, unregistered ids.
        for (flags in listOf("""{"test.other":false,"test.middle":true}""", "{}", """{"old.thing":true}""")) {
            val settings = read("""{"version":1,"preset":"little","flags":$flags}""").toSettings(registry)
            assertEquals(flags, AgePreset.LITTLE, settings.preset)
        }
        // What applyPreset writes is always the preset's.
        for (preset in AgePreset.named) {
            assertEquals(preset, FeatureSettings.of(common, preset).toStored(common).toSettings(common).preset)
        }
    }

    @Test
    fun `CUSTOM without a usable base preset falls back to LITTLE as the base`() = runTest {
        for (base in listOf(null, "custom", "nonsense")) {
            val json = if (base == null) {
                """{"version":1,"preset":"custom","flags":{"test.other":true}}"""
            } else {
                """{"version":1,"preset":"custom","basePreset":"$base","flags":{"test.other":true}}"""
            }
            val settings = read(json).toSettings(registry)
            assertEquals(AgePreset.CUSTOM, settings.preset)
            assertEquals(AgePreset.LITTLE, settings.basePreset)
            assertEquals(mapOf("test.other" to true), settings.stored)
        }
    }

    @Test
    fun `a named preset ignores a stale base preset`() = runTest {
        val settings = read("""{"version":1,"preset":"growing","basePreset":"big_kid","flags":{}}""").toSettings(registry)
        assertEquals(AgePreset.GROWING, settings.preset)
        assertEquals(AgePreset.GROWING, settings.basePreset)
    }

    @Test
    fun `unknown JSON keys are ignored`() = runTest {
        val stored = read("""{"version":1,"preset":"growing","flags":{},"future":{"x":[1,2,3]}}""")
        assertEquals("growing", stored.preset)
    }

    @Test
    fun `unregistered ids are written back, registered ones always fit`() {
        val unknown = (0 until StoredFeatures.MAX_ENTRIES).associate { "old.k$it" to true }
        val settings = FeatureSettings(AgePreset.CUSTOM, AgePreset.GROWING, unknown + ("test.base" to false))
        val stored = settings.toStored(registry)
        assertEquals(StoredFeatures.MAX_ENTRIES, stored.flags.size)
        assertEquals(false, stored.flags["test.base"])
        assertEquals("growing", stored.basePreset)
    }

    @Test
    fun `ids the reader would refuse are never written`() {
        val settings = FeatureSettings(AgePreset.CUSTOM, AgePreset.LITTLE, mapOf("Bad Id" to true, "test.other" to true))
        assertEquals(mapOf("test.other" to true), settings.toStored(registry).flags)
    }

    @Test
    fun `a file over the size cap is corrupt`() {
        val padding = " ".repeat(StoredFeatures.MAX_FILE_BYTES)
        corrupt("""{"version":1,"preset":"growing","flags":{}}$padding""")
        // Exactly at the cap is still read.
        val exact = """{"version":1,"preset":"growing","flags":{}}"""
        val atCap = exact + " ".repeat(StoredFeatures.MAX_FILE_BYTES - exact.length)
        assertEquals(StoredFeatures.MAX_FILE_BYTES, atCap.length)
        kotlinx.coroutines.runBlocking { assertEquals("growing", read(atCap).preset) }
    }

    @Test
    fun `too many entries is corrupt`() {
        val flags = (0..StoredFeatures.MAX_ENTRIES).joinToString(",") { "\"old.k$it\":true" }
        corrupt("""{"version":1,"preset":"growing","flags":{$flags}}""")
    }

    @Test
    fun `an invalid id in the file is corrupt`() {
        corrupt("""{"version":1,"preset":"growing","flags":{"NOT VALID":true}}""")
        corrupt("""{"version":1,"preset":"growing","flags":{"a.${"b".repeat(FeatureIds.MAX_LENGTH)}":true}}""")
    }

    @Test
    fun `anything that is not the format is corrupt, and the message never echoes the content`() {
        val secret = "s3cr3t-content"
        val cases = listOf(
            "",
            "not json $secret",
            "[1,2,3]",
            """{"version":1,"preset":"growing"}""", // flags missing
            """{"preset":"growing","flags":{}}""", // version missing
            """{"version":"one","preset":"growing","flags":{}}""",
            """{"version":1,"preset":"growing","flags":{"test.base":"$secret"}}""",
            """{"version":1,"preset":"growing","flags":{"test.base":null}}""",
            """{"version":1,"preset":null,"flags":{}}""",
            """{"version":1,"preset":"growing","flags":[]}""",
            """{"version":1,"preset":"growing","flags":{}} trailing $secret""",
            """{version:1,preset:growing,flags:{}}""", // lenient JSON is refused
            "{" + "\"a\":[".repeat(5000) + "]".repeat(5000) + "}",
        )
        for (text in cases) {
            val error = corrupt(text)
            assertFalse(error.message.orEmpty(), secret in error.message.orEmpty())
        }
    }

    @Test
    fun `invalid UTF-8 is corrupt`() {
        val bytes = """{"version":1,"preset":"growing","flags":{}}""".encodeToByteArray().copyOf() + byteArrayOf(0xC3.toByte(), 0x28)
        corrupt(bytes)
    }

    @Test
    fun `a byte order mark or other padding before the JSON is corrupt`() {
        corrupt(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + """{"version":1,"preset":"growing","flags":{}}""".encodeToByteArray())
    }

    @Test
    fun `the reader accepts what the writer writes for every preset`() = runTest {
        for (preset in AgePreset.named) {
            val settings = FeatureSettings.of(registry, preset)
            val text = write(settings.toStored(registry))
            assertTrue(text, text.startsWith("""{"version":1,"""))
            assertEquals(settings, read(text).toSettings(registry))
        }
    }
}
