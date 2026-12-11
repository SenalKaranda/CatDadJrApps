package studio.catdad.jr.core.parental.ui

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.sound.KidSound
import studio.catdad.jr.core.designsystem.sound.LocalKidSoundPlayer
import studio.catdad.jr.core.parental.PinRules
import studio.catdad.jr.core.parental.R
import studio.catdad.jr.core.parental.crypto.RecoveryCodes

/*
 * The PIN pad and the recovery-code pad (00-shared-platform §6.1, WP-C02): big keys, no system keyboard, no text
 * field. What was typed is shown as dots (PIN) or in slots (recovery code), and a screen reader hears only how many
 * were typed (a polite live region), never which. Each key plays the kit's tap sound and a light haptic.
 *
 * Owner decision (WP-C02): by default the character keys don't tell accessibility services which key they are either.
 * Their label is drawn, but the key's semantics replace it with a neutral description ("PIN key"), so TalkBack cannot
 * announce a typed PIN to a child nearby when a key is touched, focused or pressed. Delete, OK, Cancel and Forgot PIN
 * keep their names. A new recovery code on screen is not read out either (`RecoveryCodeText`). The parent's "Read PIN
 * keys aloud" setting ([LocalReadPinKeysAloud]) gives the keys their characters back and spells the code out, for
 * parents who use a screen reader.
 */

/**
 * Whether the pads' character keys say which character they are, and a new recovery code is spelled out ("Read PIN
 * keys aloud"). Every flow provides the parent's setting; anything that does not gets silent keys and a silent code.
 */
internal val LocalReadPinKeysAloud: ProvidableCompositionLocal<Boolean> = compositionLocalOf { false }

/** Smallest key: the parent area's 48 dp minimum touch target (00 §7.3). */
internal val MIN_KEY: Dp = 48.dp

/** Space between keys. */
internal val KEY_GAP: Dp = 8.dp

/** The dots of a typed PIN: one per digit, at least [PinRules.MIN_LENGTH] slots. Screen readers hear the count. */
@Composable
internal fun PinDots(length: Int, modifier: Modifier = Modifier) {
    val description = if (length == 0) {
        stringResource(R.string.parental_no_digits)
    } else {
        pluralStringResource(R.plurals.parental_digits_entered, length, length)
    }
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .height(32.dp)
            .clearAndSetSemantics {
                testTag = ParentalTestTags.PIN_DOTS
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            },
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(maxOf(length, PinRules.MIN_LENGTH)) { index ->
            val dot = Modifier.size(16.dp)
            Box(
                if (index < length) {
                    dot.background(colors.primary, CircleShape)
                } else {
                    dot.border(2.dp, colors.outline, CircleShape)
                },
            )
        }
    }
}

/**
 * The slots of a typed recovery code, `XXXX-XXXX-XXXX`: on one line where it fits, else one or two groups per line.
 * The slots grow with the font scale. The characters are visible (a typo costs an attempt), but a screen reader hears
 * only how many were typed: the slots and dashes have no semantics of their own (only a test tag each).
 */
@Composable
internal fun CodeSlots(buffer: SecretBuffer, modifier: Modifier = Modifier) {
    val length = buffer.length
    val description = pluralStringResource(R.plurals.parental_recovery_entered, length, length, RecoveryCodes.LENGTH)
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace)
    // Monospaced: every code character is as wide as this one.
    val glyph = rememberTextMeasurer().measure("W", style).size
    val slot = with(LocalDensity.current) {
        DpSize(
            width = (glyph.width.toDp() + 6.dp).coerceAtLeast(MIN_SLOT_WIDTH),
            height = (glyph.height.toDp() + 8.dp).coerceAtLeast(MIN_SLOT_HEIGHT),
        )
    }
    BoxWithConstraints(
        modifier.semantics {
            testTag = ParentalTestTags.CODE_SLOTS
            contentDescription = description
            liveRegion = LiveRegionMode.Polite
        },
        contentAlignment = Alignment.Center,
    ) {
        val groups = RecoveryCodes.LENGTH / RecoveryCodes.GROUP
        val perLine = (groups downTo 1).firstOrNull { codeLineWidth(it, slot.width) <= maxWidth } ?: 1
        Column(verticalArrangement = Arrangement.spacedBy(SLOT_GAP * 2), horizontalAlignment = Alignment.CenterHorizontally) {
            for (line in (0 until groups).chunked(perLine)) {
                Row(horizontalArrangement = Arrangement.spacedBy(SLOT_GAP), verticalAlignment = Alignment.CenterVertically) {
                    for (group in line) {
                        if (group != line.first()) {
                            Box(
                                Modifier
                                    .clearAndSetSemantics {}
                                    .size(width = DASH_WIDTH, height = 2.dp)
                                    .background(colors.onSurfaceVariant, RoundedCornerShape(1.dp)),
                            )
                        }
                        for (index in group * RecoveryCodes.GROUP until (group + 1) * RecoveryCodes.GROUP) {
                            Box(
                                Modifier
                                    .clearAndSetSemantics { testTag = ParentalTestTags.codeSlot(index) }
                                    .size(slot)
                                    .border(
                                        width = 1.dp,
                                        color = if (index == length) colors.primary else colors.outlineVariant,
                                        shape = RoundedCornerShape(4.dp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (index < length) Text(padLabel(buffer.charAt(index)), style = style)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val MIN_SLOT_WIDTH = 20.dp
private val MIN_SLOT_HEIGHT = 36.dp
private val SLOT_GAP = 4.dp
private val DASH_WIDTH = 8.dp

/** Every character a pad can type. */
private const val PAD_CHARS: String = "0123456789" + RecoveryCodes.ALPHABET

/** One shared label per pad character: drawing a typed character never makes a new `String` of it (none can be zeroed). */
private val PAD_LABELS: Array<String> = Array(PAD_CHARS.length) { PAD_CHARS[it].toString() }

/** The shared label of [c] ("" for anything a pad cannot type). */
internal fun padLabel(c: Char): String = PAD_CHARS.indexOf(c).let { if (it >= 0) PAD_LABELS[it] else "" }

/** How wide a line of [groups] code groups is, with a dash between groups. */
internal fun codeLineWidth(groups: Int, slotWidth: Dp): Dp {
    val slots = groups * RecoveryCodes.GROUP
    val dashes = groups - 1
    return slotWidth * slots + DASH_WIDTH * dashes + SLOT_GAP * (slots + dashes - 1)
}

/**
 * The PIN keys, 1–9, then Delete, 0 and OK, each [keySize] square (at least [MIN_KEY]). Typing is the buffer's: a
 * full buffer takes no more digits.
 */
@Composable
internal fun PinPad(
    buffer: SecretBuffer,
    canType: Boolean,
    canSubmit: Boolean,
    onSubmit: () -> Unit,
    keySize: Dp,
    modifier: Modifier = Modifier,
) {
    val size = keySize.coerceAtLeast(MIN_KEY)
    val typing = canType && !buffer.isFull
    val neutral = stringResource(R.string.parental_key_pin)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(KEY_GAP), horizontalAlignment = Alignment.CenterHorizontally) {
        for (row in listOf("123", "456", "789")) {
            Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                for (digit in row) CharKey(digit, neutral, typing, size, size) { buffer.append(digit) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
            DeleteKey(canType && buffer.length > 0, size, size) { buffer.backspace() }
            CharKey('0', neutral, typing, size, size) { buffer.append('0') }
            OkKey(canSubmit, size, size, onSubmit)
        }
    }
}

/** The recovery-code keys (the Base32 alphabet), then Delete and OK; as many columns as fit [maxWidth]. */
@Composable
internal fun RecoveryCodePad(
    buffer: SecretBuffer,
    canType: Boolean,
    canSubmit: Boolean,
    onSubmit: () -> Unit,
    maxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val columns = CODE_COLUMNS.firstOrNull { keyWidth(maxWidth, it) >= MIN_KEY } ?: CODE_COLUMNS.last()
    val width = keyWidth(maxWidth, columns).coerceIn(MIN_KEY, MAX_CODE_KEY)
    val height = width.coerceAtMost(56.dp)
    val typing = canType && !buffer.isFull
    val neutral = stringResource(R.string.parental_key_code)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(KEY_GAP), horizontalAlignment = Alignment.CenterHorizontally) {
        for (row in RecoveryCodes.ALPHABET.chunked(columns)) {
            Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                for (c in row) CharKey(c, neutral, typing, width, height) { buffer.append(c) }
            }
        }
        val actionWidth = (width * columns + KEY_GAP * (columns - 1) - KEY_GAP) / 2
        Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
            DeleteKey(canType && buffer.length > 0, actionWidth, height) { buffer.backspace() }
            OkKey(canSubmit, actionWidth, height, onSubmit)
        }
    }
}

private val CODE_COLUMNS = listOf(8, 6, 5, 4)
private val MAX_CODE_KEY = 64.dp

private fun keyWidth(maxWidth: Dp, columns: Int): Dp = (maxWidth - KEY_GAP * (columns - 1)) / columns

/**
 * A digit or code-character key. Unless the parent turned on "Read PIN keys aloud", the key's semantics replace its
 * content's ([PadKey]'s `description`): it says only [neutral] ("PIN key"), and no accessibility service is told
 * which key it is (content description, text and state all leave the character out, and the label is no node of its
 * own). With it on, the label is the key's content, as on any button.
 *
 * Its test tag names its character, and Compose hands every test tag to an accessibility service that asks for it (as
 * extra data), so only a debuggable app (tests, development builds) tags it; a release app never is debuggable.
 */
@Composable
private fun CharKey(c: Char, neutral: String, enabled: Boolean, width: Dp, height: Dp, onClick: () -> Unit) {
    val readAloud = LocalReadPinKeysAloud.current
    val tag = if (LocalContext.current.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) ParentalTestTags.key(c) else null
    PadKey(onClick, enabled, tag, width, height, description = if (readAloud) null else neutral) {
        Text(
            padLabel(c),
            style = if (height >= 64.dp) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
        )
    }
}

@Composable
private fun DeleteKey(enabled: Boolean, width: Dp, height: Dp, onClick: () -> Unit) {
    PadKey(onClick, enabled, ParentalTestTags.KEY_DELETE, width, height) {
        Icon(ParentalIcons.Backspace, contentDescription = stringResource(R.string.parental_key_delete))
    }
}

@Composable
private fun OkKey(enabled: Boolean, width: Dp, height: Dp, onClick: () -> Unit) {
    PadKey(onClick, enabled, ParentalTestTags.KEY_OK, width, height, filled = true) {
        Text(stringResource(R.string.parental_key_ok), style = MaterialTheme.typography.titleLarge)
    }
}

/**
 * One key: the kit's tap sound and a light haptic, a button for screen readers, dimmed when it can't be used. A
 * screen reader names it by its content, or by [description] alone when given: then the content's semantics are
 * cleared (Compose hands a merging node's children to accessibility services as nodes of their own, so a label left
 * in place would still be read out, and a description beside it would not).
 */
@Composable
private fun PadKey(
    onClick: () -> Unit,
    enabled: Boolean,
    tag: String?,
    width: Dp,
    height: Dp,
    filled: Boolean = false,
    description: String? = null,
    content: @Composable () -> Unit,
) {
    val sounds = LocalKidSoundPlayer.current
    val haptics = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    val container = if (filled) colors.primary else colors.surfaceContainerHighest
    val contentColor = if (filled) colors.onPrimary else colors.onSurface
    Box(
        modifier = Modifier
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .width(width)
            .height(height)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .clip(RoundedCornerShape(percent = 30))
            .background(container)
            .clickable(enabled = enabled, role = Role.Button) {
                sounds.play(KidSound.TAP)
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            }
            // Inside the clickable: clearing drops what comes after it in the chain (and the content), never the
            // button's role and click action before it.
            .then(if (description != null) Modifier.clearAndSetSemantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
    }
}

private const val DISABLED_ALPHA = 0.38f

/**
 * A hardware keyboard on the pad: digits (or code characters), Backspace / Delete, Enter. Put it on the screen's
 * focus target; keys that a focused button handles itself (Enter on a key) never get here.
 */
internal fun Modifier.padKeys(
    buffer: SecretBuffer,
    isCode: Boolean,
    canType: () -> Boolean,
    onSubmit: () -> Unit,
): Modifier = onKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
        return@onKeyEvent false
    }
    when (event.key) {
        Key.Backspace, Key.Delete -> {
            if (canType()) buffer.backspace()
            true
        }
        Key.Enter, Key.NumPadEnter -> {
            onSubmit()
            true
        }
        else -> {
            val c = padChar(event.utf16CodePoint, isCode) ?: return@onKeyEvent false
            if (canType()) buffer.append(c)
            true
        }
    }
}

/** The pad character a typed code point stands for, or null. */
internal fun padChar(codePoint: Int, isCode: Boolean): Char? {
    if (codePoint !in 0..0xFFFF) return null
    val c = codePoint.toChar()
    if (!isCode) return if (c in '0'..'9') c else null
    val upper = if (c in 'a'..'z') c - ('a' - 'A') else c
    return if (RecoveryCodes.isCodeChar(upper)) upper else null
}
