package app.postbuddy.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postbuddy.R
import app.postbuddy.posts.PostRules
import app.postbuddy.ui.common.appViewModel

/** Eigenen Post anlegen: Fotos in der gewünschten Reihenfolge antippen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewPostScreen(eventId: Long, onBack: () -> Unit, onCreated: (postId: Long) -> Unit) {
    val vm = appViewModel(key = "new_post_$eventId") { NewPostViewModel(it, eventId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val count = state.selected.size

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.new_post_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.Close, stringResource(R.string.dialog_cancel)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (count >= PostRules.INSTAGRAM_MAX_PHOTOS) {
                        Text(
                            stringResource(R.string.new_post_max, PostRules.INSTAGRAM_MAX_PHOTOS),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = { vm.create(onCreated) }, enabled = count > 0, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            if (count == 0) {
                                stringResource(R.string.new_post_create_empty)
                            } else {
                                pluralStringResource(R.plurals.new_post_create, count, count)
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.new_post_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.pending > 0) {
                        Text(
                            pluralStringResource(R.plurals.new_post_pending, state.pending, state.pending),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !state.bestFirst,
                            onClick = { vm.setBestFirst(false) },
                            label = { Text(stringResource(R.string.new_post_sort_time)) },
                        )
                        FilterChip(
                            selected = state.bestFirst,
                            onClick = { vm.setBestFirst(true) },
                            label = { Text(stringResource(R.string.gallery_sort_best)) },
                        )
                    }
                }
            }
            items(state.photos, key = { it.row.photo.id }) { p ->
                PickerCell(
                    p,
                    onPick = vm::toggle,
                    number = state.selected.indexOf(p.row.photo.id).takeIf { it >= 0 }?.plus(1),
                )
            }
        }
    }
}
