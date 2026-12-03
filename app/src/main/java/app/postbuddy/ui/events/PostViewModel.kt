package app.postbuddy.ui.events

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.data.db.PostEntity
import app.postbuddy.data.db.PostPhotoWithPhoto
import app.postbuddy.posts.PostCheck
import app.postbuddy.posts.PostRulesConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PostScreenState(
    val post: PostEntity? = null,
    val photos: List<PostPhotoWithPhoto> = emptyList(),
    /** KI an und Modell installiert (sonst gibt es keine Texte). */
    val aiReady: Boolean = true,
    /** Bilder werden gerade für Instagram vorbereitet. */
    val exporting: Boolean = false,
    val exportFailed: Boolean = false,
    val loaded: Boolean = false,
    val checks: List<PostCheck.Item> = emptyList(),
    val rules: PostRulesConfig = PostRulesConfig(),
) {
    val captions: List<String>
        get() = post?.let { listOfNotNull(it.captionShort, it.captionStory, it.captionFunny) }.orEmpty()

    val hashtags: List<String>
        get() = post?.hashtags?.split(' ')?.filter { it.isNotBlank() }.orEmpty()

    /** Was in die Zwischenablage kommt: gewählte Caption + Hashtags. */
    val shareText: String
        get() {
            val caption = captions.getOrNull(post?.chosenCaption ?: 0) ?: captions.firstOrNull().orEmpty()
            val tags = hashtags.joinToString(" ") { "#$it" }
            return listOf(caption, tags).filter { it.isNotBlank() }.joinToString("\n\n")
        }
}

class PostViewModel(private val container: AppContainer, private val postId: Long) : ViewModel() {

    private val busy = MutableStateFlow(false to false) // exporting, failed
    private val postDao get() = container.database.postDao()

    /** Post-Check, neu berechnet bei jeder Änderung am Post oder an den Regeln. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val checks = postDao.observe(postId).filterNotNull().map { it.eventId }.distinctUntilChanged()
        .flatMapLatest { eventId ->
            combine(
                postDao.observe(postId),
                postDao.observePhotosOf(postId),
                postDao.observeEventPhotos(eventId),
                container.postRules.rules,
            ) { post, photos, rows, _ ->
                if (post == null) emptyList() else container.postPlanner.check(post, photos, rows.associateBy { it.photo.id })
            }
        }

    val uiState: StateFlow<PostScreenState> = combine(
        combine(postDao.observe(postId), postDao.observePhotosOf(postId), ::Pair),
        container.settingsRepository.settings,
        container.modelStore.installed,
        busy,
        combine(checks, container.postRules.rules, ::Pair),
    ) { (post, photos), settings, installed, (exporting, failed), (checks, rules) ->
        PostScreenState(
            post = post,
            photos = photos,
            aiReady = settings.aiEnabled && installed,
            exporting = exporting,
            exportFailed = failed,
            loaded = true,
            checks = checks,
            rules = rules,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PostScreenState())

    fun chooseCaption(index: Int) = viewModelScope.launch { container.eventCoordinator.chooseCaption(postId, index) }

    fun rewriteCaptions() = viewModelScope.launch { container.eventCoordinator.rewriteCaptions(postId) }

    /** Bearbeitung verwerfen → wieder ein normaler Vorschlag (wird neu gebaut). */
    fun discardEdits() = viewModelScope.launch { container.postEditor.discard(postId) }

    fun setPosted(posted: Boolean) = viewModelScope.launch { container.eventCoordinator.setPosted(postId, posted) }

    /** Bilder in 1080×1350 exportieren; [onReady] bekommt die URIs zum Teilen. */
    fun export(onReady: (List<Uri>) -> Unit) = viewModelScope.launch {
        if (busy.value.first) return@launch
        busy.value = true to false
        val result = runCatching { container.postExporter.export(postId, postDao.photosOf(postId)) }
        busy.update { false to result.isFailure }
        result.getOrNull()?.takeIf { it.isNotEmpty() }?.let(onReady)
    }
}
