package studio.catdad.jr.core.parental

/**
 * What a parent PIN may be (00-shared-platform §6.2): [MIN_LENGTH]–[MAX_LENGTH] digits, [RECOMMENDED_LENGTH]
 * recommended. A trivial PIN ([isTrivial]) gets a warning, never a refusal.
 */
object PinRules {

    const val MIN_LENGTH: Int = 4
    const val MAX_LENGTH: Int = 8
    const val RECOMMENDED_LENGTH: Int = 6

    /** True for [MIN_LENGTH]–[MAX_LENGTH] ASCII digits. */
    fun isValid(pin: CharArray): Boolean = pin.size in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

    /**
     * True for a PIN that is easy to guess (00 §6.2): all the same digit (`1111`), an ascending or descending run
     * (`1234`, `98765`, also across 9→0 as in `7890`), or a year-like four digits (`19xx`, `20xx`). Only valid PINs are
     * judged; the answer never depends on anything but the digits.
     */
    fun isTrivial(pin: CharArray): Boolean {
        if (!isValid(pin)) return false
        return isAllSame(pin) || isRun(pin, step = 1) || isRun(pin, step = 9) || isYearLike(pin)
    }

    private fun isAllSame(pin: CharArray): Boolean = pin.all { it == pin[0] }

    /** Each digit is the previous one plus [step], modulo 10 (1: ascending, 9: descending). */
    private fun isRun(pin: CharArray, step: Int): Boolean {
        for (i in 1 until pin.size) {
            if ((pin[i - 1] - '0' + step) % 10 != pin[i] - '0') return false
        }
        return true
    }

    private fun isYearLike(pin: CharArray): Boolean =
        pin.size == 4 && ((pin[0] == '1' && pin[1] == '9') || (pin[0] == '2' && pin[1] == '0'))
}
