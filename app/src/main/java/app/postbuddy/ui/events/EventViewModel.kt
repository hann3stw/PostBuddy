package app.postbuddy.ui.events

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.data.db.EventSummary
import app.postbuddy.data.db.PostEntity
import app.postbuddy.data.db.PostPhotoWithPhoto
import app.postbuddy.data.db.PostStatus
import app.postbuddy.ui.home.EventItem
import app.postbuddy.work.AnalysisRunState
import app.postbuddy.work.ScanState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Ein Post samt Bildern (in Reihenfolge). */
data class PostUi(val post: PostEntity, val photos: List<PostPhotoWithPhoto>)

/** Ein Vorschlag (Post 1, 2 …) mit seinen Versionen: [0] = Vorschlag, dann Alternativen. */
data class SlotUi(val slot: Int, val variants: List<PostUi>)

data class EventUiState(
    /** null = lädt noch oder gelöscht. */
    val event: EventItem? = null,
    val slots: List<SlotUi> = emptyList(),
    /** Selbst angelegte Posts (noch nicht auf Instagram gepostet). */
    val own: List<PostUi> = emptyList(),
    /** Im Editor geänderte oder auf TikTok gepostete Posts (bleiben beim Neubau erhalten). */
    val edited: List<PostUi> = emptyList(),
    val posted: List<PostUi> = emptyList(),
    /** Alle Posts des Ereignisses, wie sie gerade gespeichert sind. */
    val allPosts: List<PostEntity> = emptyList(),
    val scan: ScanState = ScanState.Idle,
    val analysis: AnalysisRunState = AnalysisRunState.Idle,
    val loaded: Boolean = false,
    /** KI an und Modell installiert (sonst gibt es keine Texte). */
    val aiReady: Boolean = true,
) {
    /**
     * Der aktuelle Stand eines vorhin gezeigten Posts. Ein Neubau der Vorschläge
     * legt sie neu an; einer mit denselben Fotos gilt weiter als derselbe.
     * null = gibt es nicht mehr.
     */
    fun current(post: PostEntity): PostEntity? =
        allPosts.firstOrNull { it.id == post.id } ?: allPosts.firstOrNull { it.signature == post.signature && it.own == post.own }
}

/** Anzahl Posts und Fotos pro Post: wirksame Werte und Standard aus den Post-Regeln. */
data class EventRulesUi(
    val own: Boolean,
    val maxPosts: Int,
    val minPhotos: Int,
    val maxPhotos: Int,
    val defaultMaxPosts: Int,
    val defaultMinPhotos: Int,
    val defaultMaxPhotos: Int,
)

class EventViewModel(private val container: AppContainer, private val eventId: Long) : ViewModel() {

    init {
        // Dieses Ereignis kommt in der Analyse zuerst dran.
        viewModelScope.launch { container.eventCoordinator.onEventOpened(eventId) }
    }

    val rules: StateFlow<EventRulesUi?> = combine(
        container.database.eventDao().observe(eventId),
        container.postRules.rules,
    ) { event, base ->
        event?.let {
            val r = it.rules(base)
            EventRulesUi(it.hasOwnRules, r.maxPosts, r.minPhotos, r.maxPhotos, base.maxPosts, base.minPhotos, base.maxPhotos)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Eigene Werte speichern; null = wieder den Standard verwenden. */
    fun setRules(maxPosts: Int?, minPhotos: Int?, maxPhotos: Int?) = viewModelScope.launch {
        container.eventCoordinator.setEventRules(eventId, maxPosts, minPhotos, maxPhotos)
    }

    private val refreshTick = MutableStateFlow(0)
    private val postDao get() = container.database.postDao()

    private val summary = combine(container.database.eventDao().observeSummaries(), refreshTick) { list, _ ->
        list.firstOrNull { it.id == eventId }
    }

    private val posts = combine(postDao.observeForEvent(eventId), postDao.observePhotosForEvent(eventId)) { posts, photos ->
        val byPost = photos.groupBy { it.postId }
        posts.map { PostUi(it, byPost[it.id].orEmpty().sortedBy { p -> p.position }) }
    }

    val uiState: StateFlow<EventUiState> = combine(
        summary,
        posts,
        container.workScheduler.scanState,
        container.workScheduler.analysisState,
        combine(container.settingsRepository.settings, container.modelStore.installed) { s, installed -> s.aiEnabled && installed },
    ) { summary, posts, scan, analysis, aiReady ->
        EventUiState(
            event = summary?.let { toItem(it) },
            allPosts = posts.map { it.post },
            own = posts.filter { it.post.status == PostStatus.SUGGESTED && it.post.own && it.photos.isNotEmpty() }
                .sortedByDescending { it.post.createdAt },
            edited = posts.filter { it.post.status == PostStatus.SUGGESTED && it.post.kept && !it.post.own && it.photos.isNotEmpty() },
            slots = posts.filter { it.post.status == PostStatus.SUGGESTED && !it.post.kept && it.photos.isNotEmpty() }
                .groupBy { it.post.slot }
                .toSortedMap()
                .map { (slot, list) -> SlotUi(slot, list.sortedBy { it.post.variant }) },
            posted = posts.filter { it.post.status == PostStatus.POSTED }
                .sortedByDescending { it.post.postedAt ?: 0L },
            scan = scan,
            analysis = analysis,
            loaded = true,
            aiReady = aiReady,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventUiState())

    private suspend fun toItem(e: EventSummary): EventItem {
        val cover = e.coverId?.let { container.database.eventDao().photos(listOf(it)).firstOrNull() }
        return EventItem(e, cover, accessLost = !container.folderRepository.hasAccess(Uri.parse(e.treeUri)))
    }

    fun newSuggestions() = viewModelScope.launch { container.eventCoordinator.newSuggestions(eventId) }

    suspend fun canReplace(post: PostEntity): Boolean = container.eventCoordinator.canReplacePost(post.id, post)

    fun deletePost(post: PostEntity, replace: Boolean) =
        viewModelScope.launch { container.eventCoordinator.deletePost(post.id, replace, post) }

    fun rename(name: String) = viewModelScope.launch { container.eventCoordinator.renameEvent(eventId, name) }

    fun remove(onDone: () -> Unit) = viewModelScope.launch {
        container.eventCoordinator.removeEvent(eventId)
        onDone()
    }

    fun rescan() = viewModelScope.launch { container.eventCoordinator.rescan() }

    /** Zugriff verloren → Ordner erneut wählen (gleicher Ordner = gleiches Ereignis). */
    fun onFolderPicked(uri: Uri) = viewModelScope.launch {
        container.eventCoordinator.onEventFolderPicked(uri)
        refreshTick.value++
    }

    fun analyzeNow() = viewModelScope.launch { container.workScheduler.requestAnalysis(manual = true) }

    fun onResume() {
        refreshTick.value++
    }
}
