package studio.catdad.jr.core.parental.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import studio.catdad.jr.core.designsystem.components.KidIcons
import studio.catdad.jr.core.parental.PinRules
import studio.catdad.jr.core.parental.R
import studio.catdad.jr.core.parental.crypto.RecoveryCodes
import studio.catdad.jr.core.parental.store.SecretKind

/*
 * The screens the flows are made of. Parent-facing: the parent theme's type scale, plain adult text, 48 dp targets.
 * Every screen fits portrait, landscape (the pad moves beside the text) and tablets (a centred column), and scrolls
 * when the window or the font scale leaves too little room.
 */

/** A full-window step with Back (or Cancel) at the top. Every PIN and setup screen is one ([ParentalTestTags.SCREEN]). */
@Composable
internal fun FlowFrame(
    onBack: (() -> Unit)?,
    backLabel: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(modifier.testTag(ParentalTestTags.SCREEN).fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    TextButton(onClick = onBack, modifier = Modifier.testTag(ParentalTestTags.NAV_BACK)) { Text(backLabel) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) { content() }
        }
    }
}

/** A scrolling, centred column of text and buttons (no pad). */
@Composable
internal fun FlowColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            content = content,
        )
    }
}

/** A step's title: a heading for screen readers. */
@Composable
internal fun FlowTitle(text: String) {
    Text(
        text,
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineSmall,
        textAlign = TextAlign.Center,
    )
}

/**
 * A screen with a pad: the title, what was typed, the answer line, then the keys. In a wide, low window the keys stand
 * beside the text; otherwise below it. [canType] and [canSubmit] are read again for every key, so a hardware keyboard
 * faster than a frame (a digit, then Enter at once) sees the state as it is.
 */
@Composable
internal fun PadScreen(
    title: String,
    buffer: SecretBuffer,
    kind: SecretKind,
    canType: () -> Boolean,
    canSubmit: () -> Boolean,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    backLabel: String,
    hint: String? = null,
    message: String? = null,
    messageIsError: Boolean = true,
    lockoutMillis: Long = 0,
    busyText: String? = null,
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    val isCode = kind == SecretKind.Recovery
    val focus = remember { FocusRequester() }
    val submit = { if (canSubmit()) onSubmit() }
    FlowFrame(
        onBack = onBack,
        backLabel = backLabel,
        modifier = Modifier.padKeys(buffer, isCode, canType, submit).focusRequester(focus).focusTarget(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val width = maxWidth
            val height = maxHeight
            val wide = width > height && width >= WIDE_MIN
            val header: @Composable ColumnScope.() -> Unit = {
                FlowTitle(title)
                if (hint != null) {
                    Text(hint, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }
                if (isCode) CodeSlots(buffer) else PinDots(buffer.length)
                MessageLine(message, messageIsError)
                if (lockoutMillis > 0) Countdown(lockoutMillis)
                if (busyText != null) Busy(busyText)
                footer()
            }
            if (wide) {
                val padHeight = height - EDGE * 2
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        Modifier.weight(1f, fill = false).widthIn(max = CONTENT_WIDTH).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = header,
                    )
                    Box(Modifier.verticalScroll(rememberScrollState()).padding(vertical = EDGE)) {
                        Pad(buffer, isCode, canType(), canSubmit(), submit, width / 2, padHeight)
                    }
                }
            } else {
                val padWidth = (width - 48.dp).coerceAtMost(CONTENT_WIDTH)
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = EDGE),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    HeaderThenPad(
                        viewportHeight = height - EDGE * 2,
                        header = {
                            Column(
                                Modifier.widthIn(max = CONTENT_WIDTH),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                content = header,
                            )
                        },
                        pad = { padHeight -> Pad(buffer, isCode, canType(), canSubmit(), submit, padWidth, padHeight) },
                    )
                }
            }
        }
    }
    LaunchedEffect(focus) {
        // So a hardware keyboard types into the pad at once. Nothing to do if the window has no focus yet.
        focus.requestFocus()
    }
}

/**
 * The header, then the pad sized to the height left under it in the window ([viewportHeight]): the PIN keys grow to
 * fill what is left (between [MIN_KEY] and their cap), so the whole pad shows without scrolling wherever 48 dp keys
 * fit. Inside a vertical scroll: when even those don't fit (a short window, a large font), the screen scrolls.
 */
@Composable
private fun HeaderThenPad(
    viewportHeight: Dp,
    header: @Composable () -> Unit,
    pad: @Composable (padHeight: Dp) -> Unit,
) {
    SubcomposeLayout { constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val headers = subcompose(HeaderSlot.Header, header).map { it.measure(loose) }
        val headerHeight = headers.sumOf { it.height }
        val gap = PAD_GAP.roundToPx()
        val left = (viewportHeight.roundToPx() - headerHeight - gap).coerceAtLeast(0)
        val pads = subcompose(HeaderSlot.Pad) { pad(left.toDp()) }.map { it.measure(loose) }
        val width = (headers + pads).maxOfOrNull { it.width }?.coerceIn(constraints.minWidth, constraints.maxWidth)
            ?: constraints.minWidth
        val height = headerHeight + gap + pads.sumOf { it.height }
        layout(width, height) {
            var y = 0
            for (placeable in headers + pads) {
                placeable.placeRelative((width - placeable.width) / 2, y)
                y += placeable.height
                if (placeable === headers.lastOrNull()) y += gap
            }
        }
    }
}

private enum class HeaderSlot { Header, Pad }

private val PAD_GAP = 16.dp

@Composable
private fun Pad(
    buffer: SecretBuffer,
    isCode: Boolean,
    canType: Boolean,
    canSubmit: Boolean,
    onSubmit: () -> Unit,
    width: Dp,
    height: Dp,
) {
    if (isCode) {
        RecoveryCodePad(buffer, canType, canSubmit, onSubmit, width)
    } else {
        val byWidth = (width - KEY_GAP * 2) / 3
        val byHeight = (height - KEY_GAP * 3) / 4
        PinPad(buffer, canType, canSubmit, onSubmit, minOf(byWidth, byHeight).coerceIn(MIN_KEY, MAX_PIN_KEY))
    }
}

/** The answer line: always there (so nothing jumps), announced politely when it changes. */
@Composable
internal fun MessageLine(message: String?, isError: Boolean = true) {
    Text(
        message.orEmpty(),
        modifier = Modifier
            .heightIn(min = 24.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(ParentalTestTags.MESSAGE),
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
}

/** "You can try again in m:ss". Not a live region: it changes every second. */
@Composable
private fun Countdown(millis: Long) {
    Text(
        stringResource(R.string.parental_locked_out, formatCountdown(millis)),
        modifier = Modifier.testTag(ParentalTestTags.COUNTDOWN),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** `m:ss`, rounded up: the pad opens when it shows 0:00. */
internal fun formatCountdown(millis: Long): String {
    val seconds = ((millis.coerceAtLeast(0) + 999) / 1000)
    return "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')
}

/** The text of a [FlowMessage]. */
@Composable
internal fun messageText(message: FlowMessage?): String? = when (message) {
    null -> null
    is FlowMessage.WrongPin -> pluralStringResource(
        R.plurals.parental_wrong_pin_free_left,
        message.freeAttemptsLeft,
        message.freeAttemptsLeft,
    )
    FlowMessage.WrongPinWait -> stringResource(R.string.parental_wrong_pin_wait)
    FlowMessage.WrongCode -> stringResource(R.string.parental_wrong_code)
    FlowMessage.WrongCodeWait -> stringResource(R.string.parental_wrong_code_wait)
    FlowMessage.Error -> stringResource(R.string.parental_error)
    FlowMessage.NotSet -> stringResource(R.string.parental_not_set)
    FlowMessage.PinChanged -> stringResource(R.string.parental_pin_changed_enter)
    FlowMessage.SaveFailed -> stringResource(R.string.parental_save_failed)
}

private fun FlowMessage?.isError(): Boolean = this != FlowMessage.PinChanged

/** Typing an existing PIN or recovery code, with the lockout countdown (00 §6.4). */
@Composable
internal fun SecretEntryScreen(
    title: String,
    entry: SecretEntry,
    onBack: () -> Unit,
    backLabel: String,
    hint: String? = null,
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    LockoutTicker(entry)
    PadScreen(
        title = title,
        buffer = entry.buffer,
        kind = entry.kind,
        canType = { entry.canType },
        canSubmit = { entry.canSubmit },
        onSubmit = entry::submit,
        onBack = onBack,
        backLabel = backLabel,
        hint = hint,
        message = messageText(entry.message),
        messageIsError = entry.message.isError(),
        lockoutMillis = entry.lockoutMillis,
        busyText = if (entry.checking) stringResource(R.string.parental_checking) else null,
        footer = footer,
    )
}

/** Asks the store for the lockout when the screen opens, then once a second while one runs. */
@Composable
private fun LockoutTicker(entry: SecretEntry) {
    LaunchedEffect(entry) { entry.refreshLockout() }
    if (entry.isLockedOut) {
        LaunchedEffect(entry) {
            while (entry.isLockedOut) {
                // Wake when the shown second changes.
                delay((entry.lockoutMillis - 1) % 1000 + 1)
                entry.refreshLockout()
            }
        }
    }
}

/** Choosing a new PIN: choose, the easy-to-guess warning, then the same PIN again. */
@Composable
internal fun NewPinScreen(
    title: String,
    entry: NewPinEntry,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    backLabel: String,
    saving: Boolean = false,
    message: FlowMessage? = null,
) {
    when (entry.stage) {
        NewPinEntry.Stage.Choose -> PadScreen(
            title = title,
            buffer = entry.first,
            kind = SecretKind.Pin,
            canType = { !saving },
            canSubmit = { !saving && entry.first.length >= PinRules.MIN_LENGTH },
            onSubmit = entry::submitFirst,
            onBack = onBack,
            backLabel = backLabel,
            hint = stringResource(R.string.parental_set_hint),
            message = if (entry.mismatch) stringResource(R.string.parental_mismatch) else messageText(message),
        )
        NewPinEntry.Stage.Trivial -> TrivialPinWarning(entry, onBack, backLabel)
        NewPinEntry.Stage.Confirm -> PadScreen(
            title = stringResource(R.string.parental_confirm_title),
            buffer = entry.second,
            kind = SecretKind.Pin,
            canType = { !saving },
            canSubmit = { !saving && entry.second.length >= PinRules.MIN_LENGTH },
            onSubmit = onConfirm,
            onBack = onBack,
            backLabel = backLabel,
            message = messageText(message),
            busyText = if (saving) stringResource(R.string.parental_saving) else null,
        )
    }
}

/** 00 §6.2: an easy PIN gets a warning, never a refusal. */
@Composable
private fun TrivialPinWarning(entry: NewPinEntry, onBack: () -> Unit, backLabel: String) {
    FlowFrame(onBack = onBack, backLabel = backLabel) {
        FlowColumn {
            Icon(KidIcons.Lock, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
            FlowTitle(stringResource(R.string.parental_trivial_title))
            Text(
                stringResource(R.string.parental_trivial_text),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Button(onClick = entry::chooseAnother, modifier = Modifier.testTag(ParentalTestTags.PRIMARY)) {
                Text(stringResource(R.string.parental_trivial_change))
            }
            TextButton(onClick = entry::keepTrivial, modifier = Modifier.testTag(ParentalTestTags.SECONDARY)) {
                Text(stringResource(R.string.parental_trivial_keep))
            }
        }
    }
}

/**
 * A new recovery code (00 §6.2 step 3): shown once, grouped, to be written down; never copied (no copy button, no
 * selectable text, so no clipboard and no clipboard overlay). Done needs "I wrote it down".
 */
@Composable
internal fun RecoveryCodeScreen(
    text: String,
    display: CodeDisplay,
    saving: Boolean,
    message: FlowMessage?,
    onDone: () -> Unit,
    onBack: () -> Unit,
    backLabel: String,
) {
    FlowFrame(onBack = onBack, backLabel = backLabel) {
        FlowColumn {
            FlowTitle(stringResource(R.string.parental_code_title))
            Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            val code = display.code
            if (code != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.large,
                ) {
                    RecoveryCodeText(code, Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
                }
            }
            Text(
                stringResource(R.string.parental_code_activates),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Row(
                Modifier
                    .testTag(ParentalTestTags.CODE_WRITTEN)
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = display.written,
                        enabled = !saving,
                        role = Role.Checkbox,
                        onValueChange = { display.written = it },
                    )
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = display.written, onCheckedChange = null, enabled = !saving)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.parental_code_written), style = MaterialTheme.typography.bodyLarge)
            }
            MessageLine(messageText(message))
            Button(
                onClick = onDone,
                enabled = display.written && !saving,
                modifier = Modifier.testTag(ParentalTestTags.PRIMARY),
            ) {
                Text(stringResource(R.string.parental_done))
            }
            if (saving) Busy(stringResource(R.string.parental_saving))
        }
    }
}

/**
 * The code itself, large and monospaced. Owner decision (WP-C02), the pads' rule ([LocalReadPinKeysAloud]): by default
 * a screen reader hears only that a code is on screen ([R.string.parental_code_shown]); the drawn text has no semantics,
 * so no character of the code is in the accessibility tree. With "Read PIN keys aloud" on (chosen before setup, too) it
 * hears the code spelled out character by character, group by group, so a parent who cannot see the screen can write it
 * down.
 */
@Composable
private fun RecoveryCodeText(code: CharArray, modifier: Modifier = Modifier) {
    val readAloud = LocalReadPinKeysAloud.current
    val shown = remember(code) { RecoveryCodes.grouped(code) }
    val said = if (readAloud) {
        remember(code) { code.toList().chunked(RecoveryCodes.GROUP).joinToString(", ") { group -> group.joinToString(" ") } }
    } else {
        stringResource(R.string.parental_code_shown)
    }
    Text(
        shown,
        modifier = modifier
            .testTag(ParentalTestTags.RECOVERY_CODE)
            // Outside the text's own semantics (Text puts them after this modifier), so clearing drops the code.
            .then(
                if (readAloud) {
                    Modifier.semantics { contentDescription = said }
                } else {
                    Modifier.clearAndSetSemantics { contentDescription = said }
                },
            ),
        style = MaterialTheme.typography.headlineMedium,
        fontFamily = FontFamily.Monospace,
        letterSpacing = 2.sp,
        textAlign = TextAlign.Center,
    )
}

/** A result with one button. */
@Composable
internal fun ResultScreen(text: String, onDone: () -> Unit) {
    FlowFrame(onBack = null, backLabel = "") {
        FlowColumn {
            Icon(KidIcons.Check, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                text,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Button(onClick = onDone, modifier = Modifier.testTag(ParentalTestTags.PRIMARY)) {
                Text(stringResource(R.string.parental_done))
            }
        }
    }
}

/** While `parental.pb` is read. */
@Composable
internal fun LoadingScreen(onBack: () -> Unit, backLabel: String) {
    FlowFrame(onBack = onBack, backLabel = backLabel) {
        FlowColumn {
            Busy(stringResource(R.string.parental_checking))
        }
    }
}

/** Widest text column (tablets). */
internal val CONTENT_WIDTH: Dp = 480.dp

private val WIDE_MIN = 480.dp
private val EDGE = 16.dp
private val MAX_PIN_KEY = 80.dp
