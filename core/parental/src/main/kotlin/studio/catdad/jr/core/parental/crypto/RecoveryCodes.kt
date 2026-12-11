package studio.catdad.jr.core.parental.crypto

import java.security.SecureRandom

/**
 * The recovery code (00-shared-platform §6.2 step 3, §6.6): [LENGTH] characters of the RFC 4648 Base32 alphabet
 * (`A`–`Z`, `2`–`7`; 60 bits) from `SecureRandom`, shown grouped as `XXXX-XXXX-XXXX` and stored only as a hash, with the
 * PIN's scheme ([PinHasher]).
 *
 * Typed input is case-insensitive and dashes and spaces are ignored ([normalize]). A code is a `CharArray` everywhere;
 * whoever holds one zeroes it.
 */
internal object RecoveryCodes {

    /** Characters in a code. */
    const val LENGTH: Int = 12

    /** Characters per displayed group. */
    const val GROUP: Int = 4

    /** RFC 4648 Base32: no 0, 1, 8 or 9, so nothing is confused with O, I or B. */
    const val ALPHABET: String = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** A new code. */
    fun generate(random: SecureRandom): CharArray = CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] }

    /** Whether [c] is a code character (upper case). */
    fun isCodeChar(c: Char): Boolean = ALPHABET.indexOf(c) >= 0

    /**
     * The code in [input]: ASCII letters upper-cased, `-` and spaces dropped. Null unless exactly [LENGTH] code
     * characters remain and nothing else was there. [input] is not changed; the result is a new array to zero.
     */
    fun normalize(input: CharArray): CharArray? {
        val out = CharArray(LENGTH)
        var count = 0
        for (c in input) {
            if (c == '-' || c == ' ') continue
            val upper = if (c in 'a'..'z') c - ('a' - 'A') else c
            if (!isCodeChar(upper) || count == LENGTH) {
                out.fill('\u0000')
                return null
            }
            out[count++] = upper
        }
        if (count != LENGTH) {
            out.fill('\u0000')
            return null
        }
        return out
    }

    /**
     * [code] grouped for display, `XXXX-XXXX-XXXX`. A `String` cannot be zeroed, so only the screen that shows the code
     * once calls this, and only while it is shown.
     */
    fun grouped(code: CharArray): String = buildString(LENGTH + LENGTH / GROUP) {
        code.forEachIndexed { index, c ->
            if (index > 0 && index % GROUP == 0) append('-')
            append(c)
        }
    }
}
