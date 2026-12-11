package studio.catdad.jr.core.designsystem.about

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.catdad.jr.core.designsystem.R
import studio.catdad.jr.core.designsystem.components.KidIcons

/** Test tags of the licences screen and the privacy statement. */
object LicencesTestTags {
    const val LIST: String = "licences:list"
    const val PRIVACY: String = "licences:privacy"

    fun notice(index: Int): String = "licences:notice:$index"

    fun text(index: Int): String = "licences:text:$index"
}

/**
 * The privacy statement (00-shared-platform §6.7, §7.7): "Nothing leaves this device. This app has no internet
 * access." Parent area. It is true by construction: the app has no INTERNET permission (`catdad.security` checks
 * every build).
 */
@Composable
fun PrivacyStatement(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.testTag(LicencesTestTags.PRIVACY),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(KidIcons.Lock, contentDescription = null, modifier = Modifier.size(28.dp))
            Column(Modifier.padding(start = 16.dp)) {
                Text(
                    stringResource(R.string.ds_privacy_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(R.string.ds_privacy_statement), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/**
 * The licences screen (00-shared-platform §7.7), below the About content in the parent area: the privacy statement,
 * then one row per notice. A row with a licence text opens and closes to show the full text.
 *
 * [notices]: `Licences.shared(rememberKidFonts())` plus the app's own.
 */
@Composable
fun LicencesScreen(
    notices: List<LicenceNotice>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
) {
    var open by rememberSaveable { mutableIntStateOf(-1) }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 720.dp).fillMaxSize().testTag(LicencesTestTags.LIST),
            contentPadding = contentPadding,
        ) {
            item(key = "privacy") {
                PrivacyStatement(Modifier.fillMaxWidth().padding(bottom = 24.dp))
            }
            item(key = "title") {
                Text(
                    stringResource(R.string.ds_licences_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
                )
            }
            itemsIndexed(notices, key = { index, _ -> index }) { index, notice ->
                NoticeRow(
                    index = index,
                    notice = notice,
                    open = open == index,
                    onToggle = { open = if (open == index) -1 else index },
                )
                if (index < notices.lastIndex) HorizontalDivider()
            }
        }
    }
}

@Composable
private fun NoticeRow(index: Int, notice: LicenceNotice, open: Boolean, onToggle: () -> Unit) {
    val hasText = notice.text != LicenceText.None
    val shown = stringResource(R.string.ds_licences_text_shown)
    val hidden = stringResource(R.string.ds_licences_text_hidden)
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .testTag(LicencesTestTags.notice(index))
                .heightIn(min = 48.dp)
                .then(
                    if (hasText) {
                        Modifier
                            .clickable(
                                role = Role.Button,
                                onClickLabel = stringResource(
                                    if (open) R.string.ds_licences_hide_text else R.string.ds_licences_show_text,
                                ),
                                onClick = onToggle,
                            )
                            .semantics { stateDescription = if (open) shown else hidden }
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 12.dp),
        ) {
            Text(notice.title, style = MaterialTheme.typography.titleMedium)
            Text(
                notice.kind.displayName,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                notice.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = open && hasText) {
            val context = LocalContext.current
            val missing = stringResource(R.string.ds_licences_text_missing)
            val text by produceState<String?>(initialValue = null, notice, missing) {
                value = withContext(Dispatchers.IO) { Licences.read(context, notice.text) } ?: missing
            }
            Text(
                text.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().testTag(LicencesTestTags.text(index)).padding(bottom = 16.dp),
            )
        }
    }
}
