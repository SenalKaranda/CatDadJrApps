package studio.catdad.jr.core.diagnostics.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.catdad.jr.core.diagnostics.Diagnostics
import studio.catdad.jr.core.diagnostics.DiagnosticsEntry
import studio.catdad.jr.core.diagnostics.ExitNames
import studio.catdad.jr.core.diagnostics.PlainText
import studio.catdad.jr.core.diagnostics.R
import studio.catdad.jr.core.diagnostics.log.DiagnosticsLog
import studio.catdad.jr.core.parental.gate.GateReason
import studio.catdad.jr.core.parental.gate.ParentGate
import studio.catdad.jr.core.parental.ui.SecureActivityWindow
import studio.catdad.jr.core.parental.ui.SecureDialog
import studio.catdad.jr.core.storage.QuarantineItem
import studio.catdad.jr.core.storage.StorageError
import studio.catdad.jr.core.storage.StorageResult
import studio.catdad.jr.core.storage.rejection
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

/** Test tags of the diagnostics viewer. */
object DiagnosticsTestTags {
    /** The viewer's root: parent UI (every window must have FLAG_SECURE while it shows). */
    const val SCREEN: String = "diagnostics:screen"
    const val LIST: String = "diagnostics:list"
    const val COPY: String = "diagnostics:copy"
    const val CLEAR: String = "diagnostics:clear"
    const val LOG_EMPTY: String = "diagnostics:log-empty"
    const val QUARANTINE_EMPTY: String = "diagnostics:quarantine-empty"
    const val DELETE_ALL: String = "diagnostics:delete-all"
    const val STATUS: String = "diagnostics:status"
    const val DIALOG: String = "diagnostics:dialog"
    const val CONFIRM: String = "diagnostics:confirm"
    const val CANCEL: String = "diagnostics:cancel"

    fun entry(index: Int): String = "diagnostics:entry:$index"

    fun details(index: Int): String = "diagnostics:details:$index"

    fun item(index: Int): String = "diagnostics:item:$index"

    fun restore(index: Int): String = "diagnostics:restore:$index"

    fun delete(index: Int): String = "diagnostics:delete:$index"
}

/**
 * The parent's diagnostics viewer (00-shared-platform §6.7 item 9; WP-C06), for the parent area (WP-C08 puts it there,
 * inside `ParentArea`, and the app's `ParentGateHost` shows the PIN prompt that [gate] asks for):
 *
 * - the log, newest first: time, then the exception class, the exit reason or the event code; a crash opens and closes
 *   to show its chain and frames;
 * - "Copy diagnostics": after the PIN, every time ([GateReason.AppAction]: the clipboard is outside the app, 00 §6.5),
 *   [Diagnostics.plainText] onto the clipboard, nothing else. The parent decides where to paste it; nothing is sent
 *   anywhere. The clip is not marked `ClipDescription.EXTRA_IS_SENSITIVE`: it holds codes, class names
 *   and frames only (00 §9.3), and the system's clipboard preview (with its share chip) appears inside the PIN-gated
 *   parent area, in front of the parent who just copied it. On Android 13+ the system confirms the copy itself, so the
 *   viewer adds no message of its own;
 * - "Clear diagnostics" (after a confirmation): [Diagnostics.clear];
 * - the quarantine ([Diagnostics.quarantine], docs/build/README.md §3.3): each item's time, reason code, origin and size
 *   (never its file names), with Restore and Delete (after a confirmation), and Delete all (after a confirmation and the
 *   PIN, [GateReason.DeleteAll]: it may delete the child's damaged creations, a bulk delete, 00 §9.4). Restore puts the
 *   item at [restoreTarget]'s file, which must be a new generated `<uuid>` name; by default a new `<uuid>` (with the old
 *   UUID-style name's extension) in `filesDir`. An app passes the folder its documents live in, so that a restored
 *   document shows up again. A damaged diagnostics log (origin `diagnostics`) is not restored: there is nothing to retry.
 *
 * FLAG_SECURE is on the activity's window while the viewer shows ([SecureActivityWindow]), and the confirmations open
 * as [SecureDialog]s. It calls [Diagnostics.collect] when it opens, so the newest exits are shown.
 */
@Composable
fun DiagnosticsScreen(
    diagnostics: Diagnostics,
    gate: ParentGate,
    modifier: Modifier = Modifier,
    restoreTarget: ((QuarantineItem) -> File?)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
) {
    SecureActivityWindow()
    val context = LocalContext.current
    val target = restoreTarget ?: remember(context) { defaultRestoreTarget(context.applicationContext.filesDir) }
    val clipLabel = stringResource(R.string.diag_clip_label)
    val scope = rememberCoroutineScope()

    var shown by remember(diagnostics) { mutableStateOf<Shown?>(null) }
    var reloads by remember(diagnostics) { mutableIntStateOf(0) }
    var busy by remember(diagnostics) { mutableStateOf(false) }
    var status by remember(diagnostics) { mutableStateOf<Status?>(null) }
    var confirm by remember(diagnostics) { mutableStateOf<Confirm?>(null) }
    var open by remember(diagnostics) { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(diagnostics, reloads) {
        if (reloads == 0) diagnostics.collect()
        shown = Shown(diagnostics.entries(), diagnostics.quarantine.list())
    }

    fun run(action: suspend () -> Status?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                status = action()
            } finally {
                busy = false
                reloads++
            }
        }
    }

    fun copy() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                // The clipboard is outside the app (whatever is in front next can read it): the PIN, every time,
                // also inside a parent session (00 §6.5), and nothing is put there without it.
                if (!gate.requirePin(GateReason.AppAction)) return@launch
                copyToClipboard(context, clipLabel, diagnostics.plainText())
            } finally {
                busy = false
            }
        }
    }

    Column(modifier.fillMaxSize().testTag(DiagnosticsTestTags.SCREEN), horizontalAlignment = Alignment.CenterHorizontally) {
        val data = shown
        LazyColumn(
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().weight(1f).testTag(DiagnosticsTestTags.LIST),
            contentPadding = contentPadding,
        ) {
            item(key = "intro") {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.diag_title),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        stringResource(R.string.diag_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = ::copy,
                            enabled = !busy && data != null,
                            modifier = Modifier.heightIn(min = MIN_TARGET).testTag(DiagnosticsTestTags.COPY),
                        ) { Text(stringResource(R.string.diag_copy)) }
                        OutlinedButton(
                            onClick = { confirm = Confirm.Clear },
                            enabled = !busy && data != null,
                            modifier = Modifier.heightIn(min = MIN_TARGET).testTag(DiagnosticsTestTags.CLEAR),
                        ) { Text(stringResource(R.string.diag_clear)) }
                    }
                }
            }
            item(key = "log-title") { SectionTitle(stringResource(R.string.diag_log_title)) }
            if (data != null && data.entries.isEmpty()) {
                item(key = "log-empty") { EmptyLine(stringResource(R.string.diag_log_empty), DiagnosticsTestTags.LOG_EMPTY) }
            }
            itemsIndexed(data?.entries.orEmpty(), key = { index, _ -> "entry-$index" }) { index, entry ->
                val key = entryKey(index, entry)
                EntryRow(index, entry, open = key in open, onToggle = { open = if (key in open) open - key else open + key })
                HorizontalDivider()
            }
            item(key = "quarantine-title") {
                Column(Modifier.fillMaxWidth()) {
                    SectionTitle(stringResource(R.string.diag_quarantine_title))
                    Text(
                        stringResource(R.string.diag_quarantine_intro),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (data != null && data.quarantined.isEmpty()) {
                item(key = "quarantine-empty") {
                    EmptyLine(stringResource(R.string.diag_quarantine_empty), DiagnosticsTestTags.QUARANTINE_EMPTY)
                }
            }
            itemsIndexed(data?.quarantined.orEmpty(), key = { index, _ -> "item-$index" }) { index, item ->
                QuarantineRow(
                    index = index,
                    item = item,
                    enabled = !busy,
                    canRestore = item.origin != DiagnosticsLog.ORIGIN,
                    onRestore = {
                        run {
                            val destination = target(item) ?: return@run Status.RestoreFailed(null)
                            when (val result = diagnostics.quarantine.restore(item.id, destination)) {
                                is StorageResult.Success -> Status.Restored
                                is StorageResult.Failure -> Status.RestoreFailed(failureCode(result.error))
                            }
                        }
                    },
                    onDelete = { confirm = Confirm.Delete(item) },
                )
                HorizontalDivider()
            }
            if (data != null && data.quarantined.isNotEmpty()) {
                item(key = "delete-all") {
                    OutlinedButton(
                        onClick = { confirm = Confirm.DeleteAll },
                        enabled = !busy,
                        modifier = Modifier.padding(top = 16.dp).heightIn(min = MIN_TARGET).testTag(DiagnosticsTestTags.DELETE_ALL),
                    ) { Text(stringResource(R.string.diag_delete_all)) }
                }
            }
        }
        Text(
            status?.let { statusText(it) }.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(DiagnosticsTestTags.STATUS),
        )
    }

    when (val asked = confirm) {
        null -> Unit
        Confirm.Clear -> ConfirmDialog(
            title = stringResource(R.string.diag_confirm_clear_title),
            text = stringResource(R.string.diag_confirm_clear_text),
            confirmLabel = stringResource(R.string.diag_confirm_clear),
            onConfirm = {
                confirm = null
                run { if (diagnostics.clear()) Status.Cleared else Status.ClearFailed }
                open = emptySet()
            },
            onDismiss = { confirm = null },
        )
        is Confirm.Delete -> ConfirmDialog(
            title = stringResource(R.string.diag_confirm_delete_title),
            text = stringResource(R.string.diag_confirm_delete_text),
            confirmLabel = stringResource(R.string.diag_delete),
            onConfirm = {
                confirm = null
                run { if (diagnostics.quarantine.delete(asked.item.id)) Status.Deleted else Status.DeleteFailed }
            },
            onDismiss = { confirm = null },
        )
        Confirm.DeleteAll -> ConfirmDialog(
            title = stringResource(R.string.diag_confirm_delete_all_title),
            text = stringResource(R.string.diag_confirm_delete_all_text),
            confirmLabel = stringResource(R.string.diag_delete_all),
            onConfirm = {
                confirm = null
                run {
                    if (gate.requirePin(GateReason.DeleteAll)) {
                        Status.DeletedAll(diagnostics.quarantine.deleteAll())
                    } else {
                        Status.NothingDeleted
                    }
                }
            },
            onDismiss = { confirm = null },
        )
    }
}

/**
 * The default [DiagnosticsScreen] restore target: a new `<uuid>` name in [filesDir], with the extension of the item's
 * old name when that was a UUID-style name with one (`<uuid>.cdpx` → `<new uuid>.cdpx`).
 */
internal fun defaultRestoreTarget(filesDir: File): (QuarantineItem) -> File? = { item ->
    val main = item.entries.firstOrNull { !it.originalName.endsWith(".bak") }
    val extension = main?.originalName?.let { UUID_NAME.matchEntire(it)?.groupValues?.get(1) }.orEmpty()
    File(filesDir, UUID.randomUUID().toString() + extension)
}

private val UUID_NAME = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}([.][a-z0-9]{1,8})?")

/** The parent area's minimum touch target (00 §7.3). */
private val MIN_TARGET = 48.dp

private class Shown(val entries: List<DiagnosticsEntry>, val quarantined: List<QuarantineItem>)

private sealed interface Confirm {
    data object Clear : Confirm

    data class Delete(val item: QuarantineItem) : Confirm

    data object DeleteAll : Confirm
}

private sealed interface Status {
    data object Cleared : Status

    data object ClearFailed : Status

    data object Restored : Status

    /** [code]: the failure's code ([studio.catdad.jr.core.storage.Rejection.code] or `io`, `not-found`), if any. */
    data class RestoreFailed(val code: String?) : Status

    data object Deleted : Status

    data object DeleteFailed : Status

    data class DeletedAll(val count: Int) : Status

    data object NothingDeleted : Status
}

private fun failureCode(error: StorageError): String = error.rejection?.code ?: when (error) {
    StorageError.NotFound -> "not-found"
    StorageError.Io -> "io"
    StorageError.Denied -> "denied"
    is StorageError.Rejected, is StorageError.Quarantined -> "unknown"
}

private fun entryKey(index: Int, entry: DiagnosticsEntry): String =
    if (entry is DiagnosticsEntry.Crash) "crash-" + entry.id else "entry-$index"

@Composable
private fun statusText(status: Status): String = when (status) {
    Status.Cleared -> stringResource(R.string.diag_status_cleared)
    Status.ClearFailed -> stringResource(R.string.diag_status_clear_failed)
    Status.Restored -> stringResource(R.string.diag_status_restored)
    is Status.RestoreFailed -> if (status.code == null) {
        stringResource(R.string.diag_status_restore_failed)
    } else {
        stringResource(R.string.diag_status_restore_failed_code, status.code)
    }
    Status.Deleted -> stringResource(R.string.diag_status_deleted)
    Status.DeleteFailed -> stringResource(R.string.diag_status_delete_failed)
    is Status.DeletedAll -> pluralStringResource(R.plurals.diag_status_deleted_all, status.count, status.count)
    Status.NothingDeleted -> stringResource(R.string.diag_status_nothing_deleted)
}

@Composable
private fun rememberTimeFormatter(): DateTimeFormatter {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(locale).withZone(ZoneId.systemDefault())
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = 24.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
private fun EmptyLine(text: String, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag(tag),
    )
}

@Composable
private fun EntryRow(index: Int, entry: DiagnosticsEntry, open: Boolean, onToggle: () -> Unit) {
    val time = rememberTimeFormatter().format(Instant.ofEpochMilli(entry.timeMillis))
    val headline = when (entry) {
        is DiagnosticsEntry.Crash -> stringResource(R.string.diag_crash, entry.throwables.first().className)
        is DiagnosticsEntry.Exit -> stringResource(R.string.diag_exit, ExitNames.reason(entry.reason))
        is DiagnosticsEntry.Event -> stringResource(R.string.diag_event, entry.code)
    }
    val detail = when (entry) {
        is DiagnosticsEntry.Crash -> null
        is DiagnosticsEntry.Exit -> stringResource(R.string.diag_exit_detail, entry.status, ExitNames.importance(entry.importance))
        is DiagnosticsEntry.Event -> if (entry.count > 1) pluralStringResource(R.plurals.diag_event_count, entry.count, entry.count) else null
    }
    val crash = entry as? DiagnosticsEntry.Crash
    Column(Modifier.fillMaxWidth()) {
        val shownState = stringResource(R.string.diag_details_shown)
        val hiddenState = stringResource(R.string.diag_details_hidden)
        val toggleLabel = stringResource(if (open) R.string.diag_hide_details else R.string.diag_show_details)
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = MIN_TARGET)
                .then(
                    if (crash != null) {
                        Modifier
                            .clickable(role = Role.Button, onClickLabel = toggleLabel, onClick = onToggle)
                            .semantics { stateDescription = if (open) shownState else hiddenState }
                    } else {
                        Modifier
                    },
                )
                .testTag(DiagnosticsTestTags.entry(index))
                .padding(vertical = 12.dp),
        ) {
            Text(time, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(headline, style = MaterialTheme.typography.titleMedium)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (crash != null) {
            AnimatedVisibility(visible = open) {
                Text(
                    PlainText.chain(crash),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag(DiagnosticsTestTags.details(index)),
                )
            }
        }
    }
}

@Composable
private fun QuarantineRow(
    index: Int,
    item: QuarantineItem,
    enabled: Boolean,
    canRestore: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val time = rememberTimeFormatter().format(Instant.ofEpochMilli(item.quarantinedAtMillis))
    val files = item.entries.sumOf { it.files }
    Column(Modifier.fillMaxWidth().testTag(DiagnosticsTestTags.item(index)).padding(vertical = 12.dp)) {
        Text(time, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.diag_quarantine_reason, item.reasonCode), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(
                R.string.diag_quarantine_detail,
                item.origin,
                pluralStringResource(R.plurals.diag_files, files, files),
                Formatter.formatShortFileSize(context, item.totalBytes),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canRestore) {
                TextButton(
                    onClick = onRestore,
                    enabled = enabled,
                    modifier = Modifier.weight(1f, fill = false).heightIn(min = MIN_TARGET).testTag(DiagnosticsTestTags.restore(index)),
                ) { Text(stringResource(R.string.diag_restore)) }
            }
            TextButton(
                onClick = onDelete,
                enabled = enabled,
                modifier = Modifier.weight(1f, fill = false).heightIn(min = MIN_TARGET).testTag(DiagnosticsTestTags.delete(index)),
            ) { Text(stringResource(R.string.diag_delete)) }
        }
    }
}

/**
 * Puts [text] on the system clipboard. The viewer's one way out of the app (`DiagnosticsUiExitGuardTest` lists it), and
 * only ever called after the PIN ("Copy diagnostics").
 */
private fun copyToClipboard(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
private fun ConfirmDialog(title: String, text: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    SecureDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.testTag(DiagnosticsTestTags.DIALOG),
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 16.dp))
                Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.CenterEnd) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f, fill = false).heightIn(min = MIN_TARGET).testTag(DiagnosticsTestTags.CANCEL),
                        ) { Text(stringResource(R.string.diag_cancel)) }
                        TextButton(
                            onClick = onConfirm,
                            modifier = Modifier.weight(1f, fill = false).heightIn(min = MIN_TARGET).testTag(DiagnosticsTestTags.CONFIRM),
                        ) { Text(confirmLabel) }
                    }
                }
            }
        }
    }
}
