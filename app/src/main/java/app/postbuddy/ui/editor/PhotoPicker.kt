package app.postbuddy.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.postbuddy.R
import app.postbuddy.ai.AiScoring
import app.postbuddy.posts.PostBuilder
import app.postbuddy.ui.common.SectionLabel
import app.postbuddy.ui.common.formatScore
import app.postbuddy.ui.common.imageModel
import coil3.compose.AsyncImage

/** Ab dieser Ähnlichkeit (Bild-Embedding) gilt ein Foto als passende Alternative. */
private const val SIMILAR_FOR_SWAP = 0.6f
private const val MAX_SIMILAR = 9

/**
 * Foto auswählen (Tauschen oder Hinzufügen). Alle Fotos des Ereignisses,
 * beim Tauschen passende Alternativen (gleiche Serie, ähnliches Motiv) oben.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoPicker(
    photos: List<PickerPhoto>,
    /** Beim Tauschen: das bisherige Foto (für "passend"). null = Hinzufügen. */
    replacing: PickerPhoto?,
    onPick: (Long) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val similar = remember(photos, replacing) {
        if (replacing == null) {
            emptyList()
        } else {
            photos.asSequence()
                .filter { it.row.photo.id != replacing.row.photo.id && it.use != PhotoUse.ThisPost }
                .map { it to if (it.row.groupId == replacing.row.groupId) 2f else PostBuilder.cosine(it.embedding, replacing.embedding) }
                .filter { it.second >= SIMILAR_FOR_SWAP }
                .sortedByDescending { it.second + AiScoring.rankScore(it.first.row.finalScore, it.first.row.hasMe) }
                .take(MAX_SIMILAR)
                .map { it.first }
                .toList()
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (replacing == null) R.string.picker_add_title else R.string.picker_swap_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, stringResource(R.string.dialog_cancel)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (similar.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel(stringResource(R.string.picker_similar), Modifier.padding(4.dp)) }
                items(similar, key = { "s_${it.row.photo.id}" }) { PickerCell(it, onPick) }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionLabel(stringResource(R.string.picker_all), Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp))
                }
            }
            items(photos, key = { "a_${it.row.photo.id}" }) { PickerCell(it, onPick) }
        }
    }
}

/** @param number Platz im neuen Post (Mehrfachauswahl); null = nicht ausgewählt */
@Composable
internal fun PickerCell(p: PickerPhoto, onPick: (Long) -> Unit, number: Int? = null) {
    val context = LocalContext.current
    val inPost = p.use == PhotoUse.ThisPost
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(PICKER_ASPECT)
            .clip(RoundedCornerShape(8.dp))
            .then(
                when {
                    number != null -> Modifier.border(4.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                    p.row.hasMe -> Modifier.border(2.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(8.dp))
                    else -> Modifier
                },
            )
            .alpha(if (inPost) 0.35f else 1f)
            .clickable(enabled = !inPost) { onPick(p.row.photo.id) },
    ) {
        AsyncImage(
            model = imageModel(context, p.row.photo),
            contentDescription = p.row.photo.displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
        Text(
            formatScore(p.row.finalScore),
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(4.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        if (number != null) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(26.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("$number", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
        val label = when (val u = p.use) {
            PhotoUse.ThisPost -> stringResource(R.string.picker_in_post)
            PhotoUse.Posted -> stringResource(R.string.picker_posted)
            PhotoUse.OtherEdited -> stringResource(R.string.picker_other_edited)
            PhotoUse.Own -> stringResource(R.string.post_title_own)
            is PhotoUse.Suggestion -> stringResource(R.string.post_title, u.slot + 1)
            null -> null
        }
        if (label != null) {
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }
    }
}

private const val PICKER_ASPECT = 4f / 5f
