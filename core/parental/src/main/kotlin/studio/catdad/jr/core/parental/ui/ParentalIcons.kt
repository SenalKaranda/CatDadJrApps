package studio.catdad.jr.core.parental.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The PIN pad's own icon, in code like `KidIcons` (`material-icons-core` is not in the pinned Compose BOM). Path data:
 * Material Icons by Google ("Backspace"), Apache-2.0 (docs/licenses/dependencies.md lists Material Icons).
 */
internal object ParentalIcons {
    val Backspace: ImageVector by lazy(LazyThreadSafetyMode.PUBLICATION) {
        ImageVector.Builder("Backspace", 24.dp, 24.dp, 24f, 24f)
            .addPath(
                addPathNodes(
                    "M22,3H7c-0.69,0 -1.23,0.35 -1.59,0.88L0,12l5.41,8.11c0.36,0.53 0.9,0.89 1.59,0.89h15c1.1,0 2,-0.9 " +
                        "2,-2V5c0,-1.1 -0.9,-2 -2,-2zM19,15.59L17.59,17 14,13.41 10.41,17 9,15.59 12.59,12 9,8.41 " +
                        "10.41,7 14,10.59 17.59,7 19,8.41 15.41,12 19,15.59z",
                ),
                fill = SolidColor(Color.Black),
            )
            .build()
    }
}

/**
 * Test tags of the PIN and recovery screens, for the apps' own UI tests (WP-C08 drives the PIN pad with them). They
 * carry no secret: a key's tag names the key, never what was typed.
 */
object ParentalTestTags {
    /** Every PIN or setup screen (the prompt's, the first run's, Change PIN's, New recovery code's). */
    const val SCREEN: String = "parental:screen"

    /** The parent area (`ParentArea`'s content), while a session runs. */
    const val PARENT_AREA: String = "parental:parent_area"

    /** The dots that count the typed PIN digits. */
    const val PIN_DOTS: String = "parental:pin_dots"

    /** The slots of a typed recovery code. */
    const val CODE_SLOTS: String = "parental:code_slots"

    /** Delete the last digit or character. */
    const val KEY_DELETE: String = "parental:key_delete"

    /** OK: check or continue. */
    const val KEY_OK: String = "parental:key_ok"

    /** The answer line under the dots (wrong PIN, lockout, saved, …). */
    const val MESSAGE: String = "parental:message"

    /** The lockout countdown. */
    const val COUNTDOWN: String = "parental:countdown"

    /** "Forgot PIN?". */
    const val FORGOT_PIN: String = "parental:forgot_pin"

    /** Cancel or Back at the top of a PIN screen. */
    const val NAV_BACK: String = "parental:back"

    /** The shown recovery code. */
    const val RECOVERY_CODE: String = "parental:recovery_code"

    /** "I wrote it down". */
    const val CODE_WRITTEN: String = "parental:code_written"

    /** The main button of a step (Set a PIN, Done, Try again, …). */
    const val PRIMARY: String = "parental:primary"

    /** The second button of a step (Not now, Choose another, …). */
    const val SECONDARY: String = "parental:secondary"

    /**
     * The key for one digit or recovery-code character [c]. A test tag is not read out by screen readers, but Compose
     * hands it to an accessibility service that asks for it (extra data), so only a debuggable app tags the keys
     * (never a release app). The pad's fixed layout still gives a key away by its place: "Read PIN keys aloud" off
     * silences what screen readers announce, not what a service can infer.
     */
    fun key(c: Char): String = "parental:key_$c"

    /** Slot [index] (from 0) of a typed recovery code: a test tag only, never what it holds. */
    fun codeSlot(index: Int): String = "parental:code_slot_$index"
}
