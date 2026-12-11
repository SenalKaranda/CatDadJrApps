package studio.catdad.jr.core.designsystem.testing

import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowKeyCharacterMap

/**
 * A device's key character map in one respect Robolectric's lacks: a chord with Ctrl or Meta types no character
 * (generic.kcm has no `ctrl` or `meta` behaviour for letters, so `KeyEvent.getUnicodeChar()` is 0). Robolectric's map
 * ignores those modifiers and types the letter, so Ctrl+A would insert an "a" instead of reaching Compose's key
 * commands. Tests of hardware shortcuts use this shadow (`@Config(shadows = [DeviceKeyCharacterMap::class])`) so they
 * see what a device does.
 */
@Implements(KeyCharacterMap::class)
class DeviceKeyCharacterMap : ShadowKeyCharacterMap() {
    companion object {
        private const val CHORD = KeyEvent.META_CTRL_MASK or KeyEvent.META_META_MASK

        /** Replaces `nativeGetCharacter` (named apart so it does not clash with the inherited static of the same name). */
        @JvmStatic
        @Implementation(methodName = "nativeGetCharacter")
        fun deviceGetCharacter(ptr: Long, keyCode: Int, metaState: Int): Char =
            if (metaState and CHORD != 0) Char(0) else ShadowKeyCharacterMap.nativeGetCharacter(ptr, keyCode, metaState)
    }
}
