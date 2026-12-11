package studio.catdad.jr.core.designsystem.sound

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.designsystem.tools.Regenerate
import studio.catdad.jr.core.designsystem.tools.SoundGenerator
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * The bundled clips (00-shared-platform §7.6) are exactly what the in-repo generator writes: original, synthesized,
 * 16-bit mono PCM WAV, six categories, under 300 KB in all.
 */
class GeneratedSoundsTest {

    private val rawDir = File(Regenerate.moduleDir, "src/main/res/raw")

    private fun file(sound: KidSound) = File(rawDir, SoundGenerator.fileName(sound))

    @Test
    fun `the committed clips are the generator's output`() {
        for (sound in KidSound.entries) {
            val expected = SoundGenerator.wav(sound)
            if (Regenerate.requested) file(sound).writeBytes(expected)
            assertTrue("${file(sound)} is missing: run with -Pcatdad.regenerate=true", file(sound).isFile)
            assertArrayEquals(
                "${file(sound).name} differs from SoundGenerator: run with -Pcatdad.regenerate=true and commit the result",
                expected,
                file(sound).readBytes(),
            )
        }
    }

    @Test
    fun `the generator is deterministic`() {
        for (sound in KidSound.entries) assertArrayEquals(sound.name, SoundGenerator.wav(sound), SoundGenerator.wav(sound))
    }

    @Test
    fun `there is one clip per category and nothing else, at most ten clips, under 300 KB in all`() {
        val clips = rawDir.listFiles { f -> f.name.startsWith("ds_sfx_") }.orEmpty().map { it.name }.toSet()
        assertEquals(KidSound.entries.map(SoundGenerator::fileName).toSet(), clips)
        assertEquals(
            setOf("TAP", "TOOL_SELECT", "POP", "SAVE_CHIME", "UNDO_WHOOSH", "ERROR_BOOP"),
            KidSound.entries.map { it.name }.toSet(),
        )
        assertTrue("at most ten clips per app", clips.size <= 10)
        val audio = rawDir.listFiles { f -> f.extension in setOf("wav", "ogg", "mp3", "flac", "m4a") }.orEmpty()
        assertEquals("every audio file in res/raw is a generated clip", clips, audio.map { it.name }.toSet())
        val total = audio.sumOf { it.length() }
        assertTrue("clips take $total bytes; the limit is 300 KB", total < 300 * 1024)
    }

    @Test
    fun `every clip is a 16-bit mono PCM WAV that starts and ends in silence and never clips`() {
        for (sound in KidSound.entries) {
            val bytes = SoundGenerator.wav(sound)
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun tag(at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
            assertEquals("RIFF", tag(0))
            assertEquals(bytes.size - 8, header.getInt(4))
            assertEquals("WAVE", tag(8))
            assertEquals("fmt ", tag(12))
            assertEquals("PCM", 1, header.getShort(20).toInt())
            assertEquals("mono", 1, header.getShort(22).toInt())
            assertEquals(SoundGenerator.SAMPLE_RATE, header.getInt(24))
            assertEquals("16 bit", 16, header.getShort(34).toInt())
            assertEquals("data", tag(36))
            assertEquals(bytes.size - SoundGenerator.HEADER_BYTES, header.getInt(40))

            val count = (bytes.size - SoundGenerator.HEADER_BYTES) / 2
            val samples = ShortArray(count) { header.getShort(SoundGenerator.HEADER_BYTES + 2 * it) }
            val seconds = count.toDouble() / SoundGenerator.SAMPLE_RATE
            assertTrue("$sound lasts $seconds s: a short effect", seconds in 0.03..0.8)
            assertEquals("$sound starts in silence", 0, samples.first().toInt())
            assertTrue("$sound ends in silence", abs(samples.last().toInt()) < 400)
            val peak = samples.maxOf { abs(it.toInt()) }
            val expectedPeak = (SoundGenerator.PEAK * Short.MAX_VALUE).toInt()
            assertTrue("$sound peaks at $peak, expected about $expectedPeak", peak in (expectedPeak - 2)..(expectedPeak + 2))
        }
    }
}
