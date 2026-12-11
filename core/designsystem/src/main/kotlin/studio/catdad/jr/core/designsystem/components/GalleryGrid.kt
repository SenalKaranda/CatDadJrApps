package studio.catdad.jr.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import studio.catdad.jr.core.designsystem.internal.pressFeedback
import studio.catdad.jr.core.designsystem.internal.rememberKidPress
import studio.catdad.jr.core.designsystem.size.LocalUiSize
import studio.catdad.jr.core.designsystem.sound.KidSound

/**
 * The gallery of a creative app (00-shared-platform §7.4): big thumbnail cards, with the big "+" card for a new
 * creation **first**. Cards are squares at least 1.75 × the primary control size wide, as many per row as fit, so
 * the grid works on phones, tablets and in split screen.
 *
 * - [newDescription] and [itemDescription] are the content descriptions ("New drawing", "Drawing 3"): a thumbnail
 *   says nothing to a screen reader. Whatever [thumbnail] composes is decorative and hidden from it.
 * - Only what is near the viewport is composed (a lazy grid): decode thumbnails off the main thread.
 * - Each card is a button: tap opens. Per-item actions (delete, share) belong to the opened creation, or to
 *   feature-gated controls the app puts there, not to a hidden long-press.
 */
@Composable
fun <T> GalleryGrid(
    items: List<T>,
    key: (T) -> Any,
    itemDescription: (T) -> String,
    onOpen: (T) -> Unit,
    onNew: () -> Unit,
    newDescription: String,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    contentPadding: PaddingValues = PaddingValues(LocalUiSize.current.spacing),
    thumbnail: @Composable (T) -> Unit,
) {
    val uiSize = LocalUiSize.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = uiSize.primary * CARD_FACTOR),
        modifier = modifier,
        state = state,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(uiSize.spacing),
        verticalArrangement = Arrangement.spacedBy(uiSize.spacing),
    ) {
        item(key = NEW_CARD_KEY, contentType = "new") {
            GalleryCard(newDescription, onNew, KidSound.POP, Modifier.testTag(KidTestTags.GALLERY_NEW)) {
                val colors = MaterialTheme.colorScheme
                Box(Modifier.fillMaxSize().background(colors.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(KidIcons.Add, contentDescription = null, modifier = Modifier.size(uiSize.primary), tint = colors.onPrimaryContainer)
                }
            }
        }
        items(items, key = key, contentType = { "item" }) { item ->
            GalleryCard(itemDescription(item), { onOpen(item) }, KidSound.TAP, Modifier.testTag(KidTestTags.GALLERY_ITEM)) {
                Box(Modifier.fillMaxSize().clearAndSetSemantics { }) { thumbnail(item) }
            }
        }
    }
}

@Composable
private fun GalleryCard(
    description: String,
    onClick: () -> Unit,
    sound: KidSound,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val press = rememberKidPress(onClick = onClick, role = Role.Button, sound = sound, haptic = HapticFeedbackType.ContextClick)
    val shape = MaterialTheme.shapes.large
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .then(press.clickable)
            .pressFeedback(press.feedback)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
            .border(2.dp, MaterialTheme.colorScheme.outline, shape),
    ) {
        content()
    }
}

private const val CARD_FACTOR = 1.75f
private const val NEW_CARD_KEY = "studio.catdad.jr.core.designsystem.gallery.new"
