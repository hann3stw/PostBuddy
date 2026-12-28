package app.postbuddy.ui.events

import androidx.compose.material3.Slider
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.runtime.mutableFloatStateOf
import app.postbuddy.posts.PostRules
import app.postbuddy.posts.PostRulesConfig
import kotlin.math.roundToInt
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postbuddy.R
import app.postbuddy.data.db.PostEntity
import app.postbuddy.ui.common.CroppedPhoto
import app.postbuddy.ui.common.PbCard
import app.postbuddy.ui.common.SectionLabel
import app.postbuddy.ui.common.appViewModel
import app.postbuddy.ui.common.rememberFolderPicker
import app.postbuddy.ui.home.EventStatus
import app.postbuddy.work.AnalysisRunState
import app.postbuddy.work.ScanState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventScreen(eventId: Long, onBack: () -> Unit, onOpenPost: (Long) -> Unit, onNewPost: (eventId: Long) -> Unit) {
    val vm = appViewModel(key = "event_$eventId") { EventViewModel(it, eventId) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val pickFolder = rememberFolderPicker(vm::onFolderPicked)
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var editingRules by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<PostEntity?>(null) }
    val rules by vm.rules.collectAsStateWithLifecycle()

    LifecycleResumeEffect(Unit) {
        vm.onResume()
        onPauseOrDispose { }
    }

    val event = state.event
    if (state.loaded && event == null) {
        // Ereignis wurde entfernt.
        onBack()
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(event?.summary?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.detail_back))
                    }
                },
                actions = {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.event_rename)) },
                            onClick = { menu = false; renaming = true },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.event_rules)) },
                            onClick = { menu = false; editingRules = true },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.home_scan_now)) },
                            onClick = { menu = false; vm.rescan() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.event_remove)) },
                            onClick = { menu = false; removing = true },
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        if (event == null) return@Scaffold
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column {
                    Text(
                        pluralStringResource(R.plurals.home_photo_count, event.summary.photoCount, event.summary.photoCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    rules?.let { r ->
                        Text(
                            stringResource(
                                if (r.own) R.string.event_rules_summary_own else R.string.event_rules_summary,
                                r.maxPosts, r.minPhotos, r.maxPhotos,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (r.own) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { editingRules = true }.padding(vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    EventStatus(event, scanning = state.scan is ScanState.Running)
                    val running = state.analysis as? AnalysisRunState.Running
                    if (state.scan is ScanState.Running || (running != null && event.summary.pendingCount > 0)) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }

            if (event.accessLost) {
                item {
                    PbCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.folder_access_lost_title), style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.event_access_lost_body, event.summary.name),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = pickFolder) { Text(stringResource(R.string.event_choose_folder)) }
                    }
                }
            }

            if (event.summary.photoCount > 0) {
                item {
                    OutlinedButton(onClick = { onNewPost(eventId) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.new_post_button))
                    }
                }
            }

            if (state.own.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.event_own_title)) }
                items(state.own, key = { "own_${it.post.id}" }) { p ->
                    KeptCard(p, event.summary.provisional, state.aiReady, onOpen = { onOpenPost(p.post.id) }, onDelete = { deleting = p.post })
                }
            }

            if (state.edited.isNotEmpty()) {
                item {
                    SectionLabel(
                        stringResource(
                            if (state.edited.none { it.post.edited }) R.string.event_tiktok_title else R.string.event_edited_title,
                        ),
                    )
                }
                items(state.edited, key = { "edited_${it.post.id}" }) { p ->
                    KeptCard(p, event.summary.provisional, state.aiReady, onOpen = { onOpenPost(p.post.id) }, onDelete = { deleting = p.post })
                }
            }

            if (state.slots.isEmpty() && event.summary.removedCount > 0 && event.summary.pendingCount == 0) {
                item { AllDeleted(onNewSuggestions = { vm.newSuggestions() }) }
            } else if (state.slots.isEmpty() && state.edited.isEmpty()) {
                item { EmptySuggestions(event.summary.pendingCount, event.summary.photoCount, state.analysis, vm::analyzeNow) }
            } else {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel(stringResource(R.string.home_suggestions_title), Modifier.weight(1f))
                        TextButton(onClick = vm::newSuggestions) {
                            Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.event_new_suggestions))
                        }
                    }
                }
                if (event.summary.provisional && state.slots.isNotEmpty()) {
                    item {
                        ProvisionalCard(running = state.analysis is AnalysisRunState.Running, onAnalyzeNow = { vm.analyzeNow() })
                    }
                }
                items(state.slots, key = { "slot_${it.variants.first().post.id}" }) { slot ->
                    SlotCard(slot, event.summary.provisional, state.aiReady, onOpenPost, onDelete = { deleting = it })
                }
            }

            if (state.posted.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.event_posted_title), Modifier.padding(top = 8.dp)) }
                items(state.posted, key = { "posted_${it.post.id}" }) { p ->
                    PostedRow(p, onClick = { onOpenPost(p.post.id) }, onDelete = { deleting = p.post })
                }
            }
        }
    }

    // Wurden die Vorschläge inzwischen neu gebaut, geht es mit demselben Post weiter; ist er weg, schließt sich der Dialog.
    val toDelete = deleting?.let(state::current)
    LaunchedEffect(deleting, toDelete) { if (toDelete == null) deleting = null }
    toDelete?.let { post ->
        DeletePostDialog(
            post = post,
            canReplace = { vm.canReplace(post) },
            onDelete = { replace -> vm.deletePost(post, replace); deleting = null },
            onDismiss = { deleting = null },
        )
    }
    val r = rules
    if (editingRules && r != null) {
        EventRulesDialog(
            rules = r,
            onDismiss = { editingRules = false },
            onSave = { posts, min, max -> vm.setRules(posts, min, max); editingRules = false },
        )
    }
    if (renaming && event != null) {
        RenameDialog(event.summary.name, onDismiss = { renaming = false }, onConfirm = { vm.rename(it); renaming = false })
    }
    if (removing && event != null) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(stringResource(R.string.event_remove_title, event.summary.name)) },
            text = { Text(stringResource(R.string.event_remove_body)) },
            confirmButton = {
                TextButton(onClick = { removing = false; vm.remove(onBack) }) { Text(stringResource(R.string.event_remove)) }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

@Composable
private fun EmptySuggestions(pending: Int, photos: Int, analysis: AnalysisRunState, onAnalyzeNow: () -> Unit) {
    PbCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_auto_awesome),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = when {
                    photos == 0 -> stringResource(R.string.event_empty_no_photos)
                    pending > 0 -> stringResource(R.string.event_empty_analyzing)
                    else -> stringResource(R.string.event_empty_planning)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        if (photos > 0 && analysis !is AnalysisRunState.Running) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onAnalyzeNow) { Text(stringResource(R.string.analysis_start_now)) }
        }
    }
}

/** Alle Vorschläge gelöscht: Neue kommen erst auf Wunsch. */
@Composable
private fun AllDeleted(onNewSuggestions: () -> Unit) {
    PbCard {
        Text(
            stringResource(R.string.event_all_deleted),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onNewSuggestions) { Text(stringResource(R.string.event_new_suggestions)) }
    }
}

/** Titelzeile einer Post-Karte mit Löschen-Knopf. */
@Composable
private fun PostCardTitle(title: String, onDelete: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        DeleteButton(onDelete)
    }
}

@Composable
private fun DeleteButton(onDelete: () -> Unit) {
    IconButton(onClick = onDelete) {
        Icon(
            Icons.Filled.Delete,
            contentDescription = stringResource(R.string.post_delete),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Vorschläge nur nach Technik: werden besser, sobald die KI alle Fotos bewertet hat. */
@Composable
fun ProvisionalCard(running: Boolean, onAnalyzeNow: (() -> Unit)?) {
    PbCard {
        Text(stringResource(R.string.provisional_title), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(if (running || onAnalyzeNow == null) R.string.provisional_body else R.string.provisional_body_waiting),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!running && onAnalyzeNow != null) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onAnalyzeNow) { Text(stringResource(R.string.analysis_start_now)) }
        }
    }
}

/** Ein Vorschlag mit Umschalter Vorschlag / Alternative 1 / Alternative 2. */
@Composable
private fun SlotCard(
    slot: SlotUi,
    provisional: Boolean,
    aiReady: Boolean,
    onOpenPost: (Long) -> Unit,
    onDelete: (PostEntity) -> Unit,
) {
    var selected by rememberSaveable(slot.variants.first().post.id) { mutableIntStateOf(0) }
    val current = slot.variants.getOrElse(selected) { slot.variants.first() }
    PbCard {
        PostCardTitle(stringResource(R.string.post_title, slot.slot + 1), onDelete = { onDelete(current.post) })
        Text(
            pluralStringResource(R.plurals.post_photo_count, current.photos.size, current.photos.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (slot.variants.size > 1) {
            Spacer(Modifier.height(8.dp))
            // Bricht um, statt den Text im letzten Chip zu zerteilen (Handy-Breite: 384 dp).
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                slot.variants.forEachIndexed { i, _ ->
                    FilterChip(
                        selected = i == selected,
                        onClick = { selected = i },
                        label = {
                            Text(
                                if (i == 0) stringResource(R.string.post_variant_main) else stringResource(R.string.post_variant_alt, i),
                            )
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(current.photos, key = { "${it.postId}_${it.position}" }) { p ->
                CroppedPhoto(
                    p,
                    Modifier
                        .width(if (p.position == 0) 120.dp else 88.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenPost(current.post.id) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        CaptionPreview(current, provisional, aiReady)
        Spacer(Modifier.height(12.dp))
        Button(onClick = { onOpenPost(current.post.id) }) { Text(stringResource(R.string.post_open)) }
    }
}

/** Selbst angelegter, bearbeiteter oder auf TikTok geposteter Post. */
@Composable
private fun KeptCard(p: PostUi, provisional: Boolean, aiReady: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    PbCard {
        PostCardTitle(
            stringResource(
                when {
                    p.post.own -> R.string.post_title_own
                    p.post.edited -> R.string.post_title_edited
                    else -> R.string.post_title_tiktok
                },
            ),
            onDelete,
        )
        if (p.post.edited && p.post.postedOnTikTok) {
            Text(stringResource(R.string.post_title_tiktok), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        }
        Text(
            pluralStringResource(R.plurals.post_photo_count, p.photos.size, p.photos.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(p.photos, key = { "${it.postId}_${it.position}" }) { photo ->
                CroppedPhoto(
                    photo,
                    Modifier
                        .width(if (photo.position == 0) 120.dp else 88.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpen),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        CaptionPreview(p, provisional, aiReady)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onOpen) { Text(stringResource(R.string.post_open)) }
    }
}

@Composable
private fun CaptionPreview(p: PostUi, provisional: Boolean, aiReady: Boolean) {
    val post = p.post
    val text = when {
        post.hasCaptions || post.captionCustom != null -> post.chosenCaptionText.orEmpty()
        !post.wantsCaptions -> stringResource(R.string.post_no_texts)
        !aiReady -> stringResource(R.string.post_caption_no_ai)
        post.captionError != null -> stringResource(R.string.post_caption_failed)
        provisional -> stringResource(R.string.post_caption_after_rating)
        else -> stringResource(R.string.post_caption_pending)
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (post.hasCaptions || post.captionCustom != null) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PostedRow(p: PostUi, onClick: () -> Unit, onDelete: () -> Unit) {
    PbCard(Modifier.clip(MaterialTheme.shapes.large).clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            p.photos.firstOrNull()?.let {
                CroppedPhoto(it, Modifier.width(56.dp).clip(RoundedCornerShape(8.dp)))
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    pluralStringResource(R.plurals.post_photo_count, p.photos.size, p.photos.size),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (p.post.postedOnTikTok) {
                    Text(
                        stringResource(R.string.post_title_tiktok),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                p.post.postedAt?.let {
                    Text(
                        stringResource(
                            R.string.post_posted_at,
                            DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            DeleteButton(onDelete)
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.event_rename)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.event_rename_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** Anzahl Posts und Fotos pro Post nur für dieses Ereignis. */
@Composable
private fun EventRulesDialog(rules: EventRulesUi, onDismiss: () -> Unit, onSave: (Int?, Int?, Int?) -> Unit) {
    var own by rememberSaveable { mutableStateOf(rules.own) }
    var posts by rememberSaveable { mutableFloatStateOf(rules.maxPosts.toFloat()) }
    var minPhotos by rememberSaveable { mutableFloatStateOf(rules.minPhotos.toFloat()) }
    var maxPhotos by rememberSaveable { mutableFloatStateOf(rules.maxPhotos.toFloat()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.event_rules)) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.event_rules_own), style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(
                                R.string.event_rules_default,
                                rules.defaultMaxPosts, rules.defaultMinPhotos, rules.defaultMaxPhotos,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = own,
                        onCheckedChange = {
                            own = it
                            if (!it) {
                                posts = rules.defaultMaxPosts.toFloat()
                                minPhotos = rules.defaultMinPhotos.toFloat()
                                maxPhotos = rules.defaultMaxPhotos.toFloat()
                            }
                        },
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row {
                    Text(stringResource(R.string.rules_max_posts), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text("${posts.roundToInt()}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
                }
                Slider(
                    value = posts,
                    onValueChange = { posts = it },
                    enabled = own,
                    valueRange = 1f..PostRulesConfig.MAX_POSTS_LIMIT.toFloat(),
                    steps = PostRulesConfig.MAX_POSTS_LIMIT - 2,
                )
                Row {
                    Text(stringResource(R.string.rules_photos), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(
                        stringResource(R.string.rules_photos_value, minPhotos.roundToInt(), maxPhotos.roundToInt()),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                RangeSlider(
                    value = minPhotos..maxPhotos,
                    onValueChange = { minPhotos = it.start; maxPhotos = it.endInclusive },
                    enabled = own,
                    valueRange = 1f..PostRules.INSTAGRAM_MAX_PHOTOS.toFloat(),
                    steps = PostRules.INSTAGRAM_MAX_PHOTOS - 2,
                )
                Text(
                    stringResource(R.string.event_rules_hint, minPhotos.roundToInt()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (own) onSave(posts.roundToInt(), minPhotos.roundToInt(), maxPhotos.roundToInt())
                    else onSave(null, null, null)
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
