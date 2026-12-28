package app.postbuddy.ui.events

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.postbuddy.R
import app.postbuddy.data.db.inTikTokOrder
import app.postbuddy.posts.TikTokFrame
import app.postbuddy.ui.common.PbCard
import app.postbuddy.ui.common.SectionLabel
import app.postbuddy.ui.common.TikTokPhoto

/** Die Bilder der TikTok-Version, schmaler als bei Instagram (9:16 ist hoch). */
@Composable
fun TikTokPager(state: PostScreenState) {
    val photos = state.photos.inTikTokOrder()
    val pager = rememberPagerState { photos.size }
    Box {
        HorizontalPager(
            state = pager,
            contentPadding = PaddingValues(horizontal = 72.dp),
            pageSpacing = 8.dp,
        ) { page ->
            TikTokPhoto(
                photos[page].photo,
                state.tiktokFrames?.getOrNull(photos[page].position),
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
            )
        }
        Text(
            "${pager.currentPage + 1} / ${state.photos.size}",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 12.dp, end = 84.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Titel, Beschreibung und Hashtags der TikTok-Version. */
@Composable
fun TikTokTexts(state: PostScreenState, onCopy: (String) -> Unit, onRewrite: () -> Unit, onEdit: () -> Unit) {
    val post = state.post ?: return
    when {
        post.hasTikTokTexts -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val title = post.tiktokTitle.orEmpty()
            TextCard(
                label = stringResource(R.string.tiktok_title_label),
                counter = stringResource(R.string.tiktok_title_count, title.length, TikTokFrame.TITLE_MAX_CHARS),
                text = title,
                onCopy = { onCopy(title) },
            )
            TextCard(
                label = stringResource(R.string.tiktok_description_label),
                counter = null,
                text = state.tiktokDescriptionText,
                onCopy = { onCopy(state.tiktokDescriptionText) },
            )
            Row {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.text_edit)) }
                if (!post.postedOnTikTok && state.aiReady) {
                    TextButton(onClick = onRewrite) { Text(stringResource(R.string.post_caption_rewrite)) }
                }
            }
        }
        !post.wantsTikTokTexts -> NoTexts(aiReady = state.aiReady && !post.postedOnTikTok, onWrite = onEdit, onAi = onRewrite)
        !state.aiReady -> Column {
            Text(
                stringResource(R.string.post_caption_no_ai),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onEdit) { Text(stringResource(R.string.text_write_own)) }
        }
        post.tiktokError != null -> Column {
            Text(
                stringResource(R.string.tiktok_texts_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Row {
                TextButton(onClick = onRewrite) { Text(stringResource(R.string.post_caption_retry)) }
                TextButton(onClick = onEdit) { Text(stringResource(R.string.text_write_own)) }
            }
        }
        state.ratingPending -> Text(
            stringResource(R.string.post_caption_after_rating),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        else -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(if (post.hasCaptions || !post.wantsCaptions) R.string.tiktok_texts_pending else R.string.tiktok_texts_waiting),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TextCard(label: String, counter: String?, text: String, onCopy: () -> Unit) {
    PbCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionLabel(label)
                if (counter != null) {
                    Text(counter, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(onClick = onCopy) { Text(stringResource(R.string.tiktok_copy)) }
        }
        Spacer(Modifier.height(4.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
