package studio.catdad.jr.core.parental.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * Characters typed on a PIN or recovery-code pad: a `CharArray`, never a `String`, zeroed by [clear], [backspace] and
 * whoever takes a [copy]. Only the length is observable state; it is never saved (no `rememberSaveable`, no Bundle).
 */
@Stable
internal class SecretBuffer(val capacity: Int) {

    private val chars = CharArray(capacity)

    /** How many characters are typed. */
    var length: Int by mutableIntStateOf(0)
        private set

    val isFull: Boolean get() = length >= capacity

    /** Adds [c]; false when the buffer is full. */
    fun append(c: Char): Boolean {
        if (length >= capacity) return false
        chars[length] = c
        length++
        return true
    }

    fun backspace() {
        if (length == 0) return
        length--
        chars[length] = ZERO
    }

    /** Zeroes everything. */
    fun clear() {
        chars.fill(ZERO)
        length = 0
    }

    /** A copy of the typed characters for one use; the caller zeroes it. */
    fun copy(): CharArray = chars.copyOf(length)

    /** The character at [index] (for a recovery-code display; never for a PIN). */
    fun charAt(index: Int): Char = chars[index]

    override fun toString(): String = "SecretBuffer(length=$length)"

    private companion object {
        const val ZERO = '\u0000'
    }
}

/** Whether [a] and [b] hold the same characters, looking at every character (no early exit). */
internal fun sameChars(a: CharArray, b: CharArray): Boolean {
    var difference = a.size xor b.size
    for (i in 0 until minOf(a.size, b.size)) difference = difference or (a[i].code xor b[i].code)
    return difference == 0
}
