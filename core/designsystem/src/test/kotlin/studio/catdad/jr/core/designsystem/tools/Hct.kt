package studio.catdad.jr.core.designsystem.tools

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Design-time colour maths for the scheme generator (00-shared-platform §7.1: tonal schemes are generated offline and
 * committed as code; the apps carry no colour library). Test sources only: nothing here ships.
 *
 * HCT as Material 3 defines it: hue and chroma from CAM16 (default sRGB viewing conditions: D65 white, adapting
 * luminance 200/π × 18.4 %, average surround, no discounting), tone = CIE L*. Written from the published CAM16 model
 * (Li et al., 2017) and checked against the well-known values for sRGB red, green and blue in HctTest.
 */

/** sRGB white point D65, Y = 100. */
private val WHITE = doubleArrayOf(95.047, 100.0, 108.883)

private val SRGB_TO_XYZ = arrayOf(
    doubleArrayOf(0.41233895, 0.35762064, 0.18051042),
    doubleArrayOf(0.2126, 0.7152, 0.0722),
    doubleArrayOf(0.01932141, 0.11916382, 0.95034478),
)
private val XYZ_TO_SRGB = arrayOf(
    doubleArrayOf(3.2413774792388685, -1.5376652402851851, -0.49885366846268053),
    doubleArrayOf(-0.9691452513005321, 1.8758853451067872, 0.04156585616912061),
    doubleArrayOf(0.05562093689691305, -0.20395524564742123, 1.0571799111220335),
)
private val XYZ_TO_CAM16 = arrayOf(
    doubleArrayOf(0.401288, 0.650173, -0.051461),
    doubleArrayOf(-0.250268, 1.204414, 0.045854),
    doubleArrayOf(-0.002079, 0.048952, 0.953127),
)
private val CAM16_TO_XYZ = arrayOf(
    doubleArrayOf(1.8620678, -1.0112547, 0.14918678),
    doubleArrayOf(0.38752654, 0.62144744, -0.00897398),
    doubleArrayOf(-0.01584150, -0.03412294, 1.0499644),
)

private fun Array<DoubleArray>.times(v: DoubleArray): DoubleArray =
    DoubleArray(3) { r -> this[r][0] * v[0] + this[r][1] * v[1] + this[r][2] * v[2] }

/** Linear 0..1 from an sRGB channel 0..255. */
internal fun linearized(channel: Int): Double {
    val c = channel / 255.0
    return if (c <= 0.040449936) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
}

/** sRGB channel 0..255 from linear 0..1 (clamped). */
internal fun delinearized(linear: Double): Int {
    val c = if (linear <= 0.0031308) linear * 12.92 else 1.055 * linear.pow(1 / 2.4) - 0.055
    return (c * 255.0).roundToInt().coerceIn(0, 255)
}

/** CIE Y (0..100) from L* (0..100). */
internal fun yFromLstar(lstar: Double): Double {
    val ft = (lstar + 16.0) / 116.0
    val e = 216.0 / 24389.0
    val kappa = 24389.0 / 27.0
    val ft3 = ft * ft * ft
    return 100.0 * if (ft3 > e) ft3 else (116.0 * ft - 16.0) / kappa
}

/** CIE L* (0..100) from Y (0..100). */
internal fun lstarFromY(y: Double): Double {
    val e = 216.0 / 24389.0
    val kappa = 24389.0 / 27.0
    val n = y / 100.0
    return if (n <= e) kappa * n else 116.0 * cbrt(n) - 16.0
}

/** L* of an sRGB colour (0xRRGGBB). */
internal fun lstarOf(rgb: Int): Double = lstarFromY(xyzOf(rgb)[1])

internal fun xyzOf(rgb: Int): DoubleArray =
    SRGB_TO_XYZ.times(doubleArrayOf(linearized(rgb shr 16 and 0xFF), linearized(rgb shr 8 and 0xFF), linearized(rgb and 0xFF)))
        .also { for (i in 0..2) it[i] *= 100.0 }

/** The fixed viewing conditions of HCT. */
private object View {
    const val C = 0.69
    const val NC = 1.0
    val n: Double = yFromLstar(50.0) / WHITE[1]
    val z: Double = 1.48 + sqrt(n)
    val nbb: Double = 0.725 / n.pow(0.2)
    val ncb: Double = nbb
    val fl: Double
    val flRoot: Double
    val rgbD: DoubleArray
    val aw: Double

    init {
        val adaptingLuminance = 200.0 / PI * yFromLstar(50.0) / 100.0
        val f = 1.0
        val d = (f * (1.0 - 1.0 / 3.6 * exp((-adaptingLuminance - 42.0) / 92.0))).coerceIn(0.0, 1.0)
        val rgbW = XYZ_TO_CAM16.times(WHITE)
        rgbD = DoubleArray(3) { d * (100.0 / rgbW[it]) + 1.0 - d }
        val k = 1.0 / (5.0 * adaptingLuminance + 1.0)
        val k4 = k * k * k * k
        val k4F = 1.0 - k4
        fl = k4 * adaptingLuminance + 0.1 * k4F * k4F * cbrt(5.0 * adaptingLuminance)
        flRoot = fl.pow(0.25)
        val rgbA = DoubleArray(3) {
            val factor = (fl * rgbD[it] * rgbW[it] / 100.0).pow(0.42)
            400.0 * factor / (factor + 27.13)
        }
        aw = (2.0 * rgbA[0] + rgbA[1] + 0.05 * rgbA[2]) * nbb
    }
}

/** A colour in CAM16: lightness [j], [chroma], [hue] in degrees. */
internal class Cam16(val j: Double, val chroma: Double, val hue: Double) {
    companion object {
        fun of(rgb: Int): Cam16 = ofXyz(xyzOf(rgb))

        fun ofXyz(xyz: DoubleArray): Cam16 {
            val cone = XYZ_TO_CAM16.times(xyz)
            val adapted = DoubleArray(3) {
                val d = View.rgbD[it] * cone[it]
                val af = (View.fl * abs(d) / 100.0).pow(0.42)
                sign(d) * 400.0 * af / (af + 27.13)
            }
            val (rA, gA, bA) = adapted
            val a = (11.0 * rA - 12.0 * gA + bA) / 11.0
            val b = (rA + gA - 2.0 * bA) / 9.0
            val u = (20.0 * rA + 20.0 * gA + 21.0 * bA) / 20.0
            val p2 = (40.0 * rA + 20.0 * gA + bA) / 20.0
            val hue = (Math.toDegrees(atan2(b, a)) + 360.0) % 360.0
            val ac = p2 * View.nbb
            val j = 100.0 * (ac / View.aw).pow(View.C * View.z)
            val huePrime = if (hue < 20.14) hue + 360.0 else hue
            val eHue = 0.25 * (cos(Math.toRadians(huePrime) + 2.0) + 3.8)
            val p1 = 50000.0 / 13.0 * eHue * View.NC * View.ncb
            val t = p1 * hypot(a, b) / (u + 0.305)
            val alpha = t.pow(0.9) * (1.64 - 0.29.pow(View.n)).pow(0.73)
            return Cam16(j, alpha * sqrt(j / 100.0), hue)
        }

        /** XYZ (Y = 0..100) of the colour with lightness [j], [chroma] and [hue]; it may lie outside sRGB. */
        fun toXyz(j: Double, chroma: Double, hue: Double): DoubleArray {
            val alpha = if (chroma == 0.0 || j == 0.0) 0.0 else chroma / sqrt(j / 100.0)
            val t = (alpha / (1.64 - 0.29.pow(View.n)).pow(0.73)).pow(1.0 / 0.9)
            val hRad = Math.toRadians(hue)
            val eHue = 0.25 * (cos(hRad + 2.0) + 3.8)
            val ac = View.aw * (j / 100.0).pow(1.0 / View.C / View.z)
            val p1 = eHue * (50000.0 / 13.0) * View.NC * View.ncb
            val p2 = ac / View.nbb
            val hSin = sin(hRad)
            val hCos = cos(hRad)
            val gamma = 23.0 * (p2 + 0.305) * t / (23.0 * p1 + 11.0 * t * hCos + 108.0 * t * hSin)
            val a = gamma * hCos
            val b = gamma * hSin
            val adapted = doubleArrayOf(
                (460.0 * p2 + 451.0 * a + 288.0 * b) / 1403.0,
                (460.0 * p2 - 891.0 * a - 261.0 * b) / 1403.0,
                (460.0 * p2 - 220.0 * a - 6300.0 * b) / 1403.0,
            )
            val cone = DoubleArray(3) {
                val base = (27.13 * abs(adapted[it]) / (400.0 - abs(adapted[it]))).coerceAtLeast(0.0)
                sign(adapted[it]) * (100.0 / View.fl) * base.pow(1.0 / 0.42) / View.rgbD[it]
            }
            return CAM16_TO_XYZ.times(cone)
        }
    }
}

/** Hue, chroma, tone (HCT) to sRGB, the way a tonal palette needs it. */
internal object Hct {
    private const val GAMUT_EPSILON = 1e-4

    /**
     * The sRGB colour (0xRRGGBB) with CAM16 hue [hue], L* = [tone], and chroma [chroma] or, when sRGB cannot show
     * that much chroma at this hue and tone, the highest chroma it can.
     */
    fun toRgb(hue: Double, chroma: Double, tone: Double): Int {
        if (tone <= 0.0) return 0x000000
        if (tone >= 100.0) return 0xFFFFFF
        val h = ((hue % 360.0) + 360.0) % 360.0
        solve(h, chroma, tone)?.let { return it }
        // Out of gamut: the highest chroma that fits, by bisection (chroma 0 is a grey, which always fits).
        var low = 0.0
        var high = chroma
        var best = solve(h, 0.0, tone) ?: grey(tone)
        while (high - low > 0.01) {
            val mid = (low + high) / 2.0
            val rgb = solve(h, mid, tone)
            if (rgb != null) {
                best = rgb
                low = mid
            } else {
                high = mid
            }
        }
        return best
    }

    /** The colour with exactly this hue, chroma and tone, or null if it is outside sRGB. */
    private fun solve(hue: Double, chroma: Double, tone: Double): Int? {
        val targetY = yFromLstar(tone)
        // Y grows with J at a fixed hue and chroma: bisect J.
        var low = 0.0
        var high = 100.0
        var xyz = DoubleArray(3)
        repeat(60) {
            val mid = (low + high) / 2.0
            xyz = Cam16.toXyz(mid, chroma, hue)
            if (xyz[1] < targetY) low = mid else high = mid
        }
        if (xyz.any { it.isNaN() } || abs(xyz[1] - targetY) > 0.01) return null
        val linear = XYZ_TO_SRGB.times(doubleArrayOf(xyz[0] / 100.0, xyz[1] / 100.0, xyz[2] / 100.0))
        if (linear.any { it < -GAMUT_EPSILON || it > 1.0 + GAMUT_EPSILON }) return null
        return (delinearized(linear[0]) shl 16) or (delinearized(linear[1]) shl 8) or delinearized(linear[2])
    }

    private fun grey(tone: Double): Int {
        val channel = delinearized(yFromLstar(tone) / 100.0)
        return (channel shl 16) or (channel shl 8) or channel
    }
}

/** WCAG 2.x contrast ratio of two sRGB colours (0xRRGGBB): 1..21. */
internal fun contrastRatio(a: Int, b: Int): Double {
    val la = xyzOf(a)[1] / 100.0
    val lb = xyzOf(b)[1] / 100.0
    return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
}
