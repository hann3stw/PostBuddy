package app.postbuddy.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.analysis.EmbeddingCodec
import app.postbuddy.posts.PostRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NewPostState(
    val photos: List<PickerPhoto> = emptyList(),
    /** Foto-IDs in der Reihenfolge des Antippens = Reihenfolge im Post. */
    val selected: List<Long> = emptyList(),
    /** Beste zuerst statt nach Aufnahmezeit. */
    val bestFirst: Boolean = false,
    /** Fotos, die noch technisch geprüft werden und deshalb fehlen. */
    val pending: Int = 0,
    val loaded: Boolean = false,
)

/** Eigenen Post anlegen: Fotos eines Ereignisses auswählen. */
class NewPostViewModel(private val container: AppContainer, private val eventId: Long) : ViewModel() {

    private val postDao get() = container.database.postDao()
    private val selected = MutableStateFlow<List<Long>>(emptyList())
    private val bestFirst = MutableStateFlow(false)
    private var creating = false

    /** Beste zuerst (so liefert sie die Datenbank). */
    private val photos = combine(
        postDao.observeEventPhotos(eventId),
        postDao.observeForEvent(eventId),
        postDao.observePhotosForEvent(eventId),
    ) { rows, posts, used ->
        val uses = photoUses(posts, used)
        rows.map { PickerPhoto(it, uses[it.photo.id], EmbeddingCodec.decode(it.embedding)) }
    }

    private val pending = container.database.eventDao().observeSummaries()
        .map { list -> list.firstOrNull { it.id == eventId }?.pendingCount ?: 0 }

    val state: StateFlow<NewPostState> = combine(photos, selected, bestFirst, pending) { photos, selected, best, pending ->
        val ids = photos.map { it.row.photo.id }.toSet()
        NewPostState(
            photos = if (best) photos else photos.sortedBy { it.row.capturedAt },
            selected = selected.filter { it in ids },
            bestFirst = best,
            pending = pending,
            loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NewPostState())

    fun toggle(photoId: Long) = selected.update {
        when {
            photoId in it -> it - photoId
            it.size >= PostRules.INSTAGRAM_MAX_PHOTOS -> it
            else -> it + photoId
        }
    }

    fun setBestFirst(value: Boolean) {
        bestFirst.value = value
    }

    fun create(onCreated: (Long) -> Unit) {
        val ids = state.value.selected
        if (creating || ids.isEmpty()) return
        creating = true
        viewModelScope.launch {
            val id = container.postEditor.create(eventId, ids)
            if (id != null) onCreated(id) else creating = false
        }
    }
}
