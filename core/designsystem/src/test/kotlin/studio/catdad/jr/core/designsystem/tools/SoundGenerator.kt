package studio.catdad.jr.core.designsystem.tools

import studio.catdad.jr.core.designsystem.sound.KidSound
import java.io.ByteArrayOutputStream

/**
 * The six sound effects (00-shared-platform §7.6), synthesized here: sine tones, pitch sweeps and filtered noise from
 * a fixed-seed generator. Nothing is recorded, sampled or downloaded (`docs/licenses/sounds.md`).
 *
 * Deterministic on every JVM and platform: only `StrictMath` (bit-exact by specification) and integer arithmetic.
 * The clips in `src/main/res/raw/` are this generator's output; `GeneratedSoundsTest` checks that on every run, and
 * `-Pcatdad.regenerate=true` rewrites them.
 *
 * Format: WAV, 16-bit mono PCM, 22 050 Hz. Short UI sounds have nothing above 8 kHz that matters, and the six clips
 * stay near 60 KB in all (the limit per app is 300 KB).
 */
internal object SoundGenerator {
    const val SAMPLE_RATE: Int = 22_050

    /** The loudest sample of any clip, of full scale: headroom, so several clips can overlap without clipping. */
    const val PEAK: Double = 0.6

    /** `res/raw` name of [sound]'s clip, without the extension. */
    fun resourceName(sound: KidSound): String = "ds_sfx_" + sound.name.lowercase()

    fun fileName(sound: KidSound): String = resourceName(sound) + ".wav"

    /** The WAV file of [sound]. */
    fun wav(sound: KidSound): ByteArray = toWav(samples(sound))

    /** The samples of [sound], in -1.0 … 1.0, peak-normalized to [PEAK] with short fades at both ends. */
    fun samples(sound: KidSound): DoubleArray {
        val raw = when (sound) {
            KidSound.TAP -> tap()
            KidSound.TOOL_SELECT -> toolSelect()
            KidSound.POP -> pop()
            KidSound.SAVE_CHIME -> saveChime()
            KidSound.UNDO_WHOOSH -> undoWhoosh()
            KidSound.ERROR_BOOP -> errorBoop()
        }
        return finish(raw)
    }

    // ---- the six clips ----

    /** A soft, short "tick": one damped tone. */
    private fun tap(): DoubleArray = render(0.055) { t ->
        decay(t, 0.012) * (sine(760.0, t) + 0.25 * sine(1520.0, t))
    }

    /** Two quick rising notes: "picked". */
    private fun toolSelect(): DoubleArray = render(0.13) { t ->
        note(t, start = 0.0, frequency = 659.26, halfLife = 0.03) + note(t, start = 0.05, frequency = 987.77, halfLife = 0.035)
    }

    /** A bubble pop: a fast upward sweep that dies quickly. */
    private fun pop(): DoubleArray {
        var phase = 0.0
        return render(0.1) { t ->
            val frequency = 280.0 + 900.0 * (1.0 - StrictMath.exp(-t / 0.02))
            phase += TWO_PI * frequency / SAMPLE_RATE
            decay(t, 0.02) * StrictMath.sin(phase)
        }
    }

    /** "Saved!": a small bell arpeggio, C6 E6 G6. */
    private fun saveChime(): DoubleArray = render(0.62) { t ->
        bell(t, 0.0, 1046.50) + bell(t, 0.09, 1318.51) + bell(t, 0.18, 1567.98)
    }

    /** Undo / redo: a breath of noise swept downwards through a resonant filter. */
    private fun undoWhoosh(): DoubleArray {
        val noise = Noise(seed = 0x5EED_CA7L)
        var low = 0.0
        var band = 0.0
        val seconds = 0.26
        return render(seconds) { t ->
            val progress = t / seconds
            val cutoff = 2600.0 * StrictMath.pow(0.2, progress) // 2600 Hz down to 520 Hz
            val f = 2.0 * StrictMath.sin(Math.PI * cutoff / SAMPLE_RATE)
            // A state-variable filter; the band-pass output is the whoosh.
            low += f * band
            val high = noise.next() - low - 0.5 * band
            band += f * high
            val swell = StrictMath.sin(Math.PI * StrictMath.pow(progress, 0.6)) // quick in, slow out
            swell * swell * band
        }
    }

    /** "That did not work": two low, round notes going down. Gentle, never a buzzer. */
    private fun errorBoop(): DoubleArray = render(0.3) { t ->
        boop(t, 0.0, 329.63) + boop(t, 0.12, 246.94)
    }

    // ---- building blocks ----

    private const val TWO_PI = 2.0 * Math.PI

    private inline fun render(seconds: Double, sample: (t: Double) -> Double): DoubleArray {
        val count = StrictMath.round(seconds * SAMPLE_RATE).toInt()
        return DoubleArray(count) { i -> sample(i.toDouble() / SAMPLE_RATE) }
    }

    private fun sine(frequency: Double, t: Double): Double = StrictMath.sin(TWO_PI * frequency * t)

    /** An exponential decay that halves every [halfLife] seconds. */
    private fun decay(t: Double, halfLife: Double): Double = if (t < 0.0) 0.0 else StrictMath.pow(0.5, t / halfLife)

    private fun note(t: Double, start: Double, frequency: Double, halfLife: Double): Double {
        val local = t - start
        if (local < 0.0) return 0.0
        return attack(local) * decay(local, halfLife) * (sine(frequency, local) + 0.2 * sine(2.0 * frequency, local))
    }

    private fun bell(t: Double, start: Double, frequency: Double): Double {
        val local = t - start
        if (local < 0.0) return 0.0
        val body = sine(frequency, local) * decay(local, 0.09)
        val shimmer = 0.35 * sine(2.0 * frequency, local) * decay(local, 0.05) + 0.12 * sine(3.01 * frequency, local) * decay(local, 0.03)
        return attack(local) * (body + shimmer)
    }

    private fun boop(t: Double, start: Double, frequency: Double): Double {
        val local = t - start
        if (local < 0.0) return 0.0
        return attack(local) * decay(local, 0.05) * (sine(frequency, local) + 0.3 * sine(2.0 * frequency, local))
    }

    /** A 3 ms linear attack, so a note that starts inside a clip does not click. */
    private fun attack(local: Double): Double = if (local >= ATTACK_SECONDS) 1.0 else local / ATTACK_SECONDS

    private const val ATTACK_SECONDS = 0.003
    private const val FADE_SECONDS = 0.004

    /** White noise in -1.0 … 1.0 from a 48-bit linear congruential generator (the constants of java.util.Random). */
    private class Noise(seed: Long) {
        private var state = (seed xor 0x5DEECE66DL) and MASK

        fun next(): Double {
            state = (state * 0x5DEECE66DL + 0xBL) and MASK
            return ((state ushr 24).toInt() - (1 shl 23)).toDouble() / (1 shl 23)
        }

        private companion object {
            const val MASK = (1L shl 48) - 1
        }
    }

    /** Fades both ends to silence and scales the loudest sample to [PEAK]. */
    private fun finish(raw: DoubleArray): DoubleArray {
        val fade = (FADE_SECONDS * SAMPLE_RATE).toInt()
        val out = raw.copyOf()
        for (i in 0 until minOf(fade, out.size)) {
            val gain = i.toDouble() / fade
            out[i] *= gain
            out[out.lastIndex - i] *= gain
        }
        var peak = 0.0
        for (value in out) peak = maxOf(peak, StrictMath.abs(value))
        check(peak > 0.0) { "a silent clip" }
        val scale = PEAK / peak
        for (i in out.indices) out[i] *= scale
        return out
    }

    /** A canonical 44-byte-header WAV file: RIFF, "fmt " (PCM, mono, 16 bit), "data". */
    fun toWav(samples: DoubleArray): ByteArray {
        val dataBytes = samples.size * 2
        val out = ByteArrayOutputStream(HEADER_BYTES + dataBytes)
        fun ascii(text: String) = out.write(text.toByteArray(Charsets.US_ASCII))
        fun int32(value: Int) = repeat(4) { out.write((value ushr (8 * it)) and 0xFF) }
        fun int16(value: Int) = repeat(2) { out.write((value ushr (8 * it)) and 0xFF) }
        ascii("RIFF"); int32(HEADER_BYTES - 8 + dataBytes); ascii("WAVE")
        ascii("fmt "); int32(16); int16(1); int16(1); int32(SAMPLE_RATE); int32(SAMPLE_RATE * 2); int16(2); int16(16)
        ascii("data"); int32(dataBytes)
        for (sample in samples) int16(StrictMath.round(sample * Short.MAX_VALUE).toInt())
        return out.toByteArray()
    }

    const val HEADER_BYTES: Int = 44
}
