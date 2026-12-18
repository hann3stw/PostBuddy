package app.postbuddy.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.data.db.PhotoWithAnalysis
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Ereignis für die Filter-Leiste der Galerie. */
data class GalleryEvent(val id: Long, val name: String, val photoCount: Int)

/** Galerie: pro Serie nur das beste Bild, sortierbar nach Datum oder Score, filterbar nach Ereignis. */
@OptIn(ExperimentalCoroutinesApi::class)
class GalleryViewModel(container: AppContainer) : ViewModel() {

    private val _sortByScore = MutableStateFlow(false)
    val sortByScore: StateFlow<Boolean> = _sortByScore.asStateFlow()

    private val _eventId = MutableStateFlow<Long?>(null)

    val events: StateFlow<List<GalleryEvent>> = container.database.eventDao().observeSummaries()
        .map { list -> list.map { GalleryEvent(it.id, it.name, it.photoCount) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Gewähltes Ereignis; null = alle (auch wenn das gewählte entfernt wurde). */
    val eventId: StateFlow<Long?> = combine(_eventId, events) { id, list -> id?.takeIf { list.any { e -> e.id == it } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** null = lädt noch. */
    val photos: StateFlow<List<PhotoWithAnalysis>?> = combine(_sortByScore, eventId) { sort, id -> sort to id }
        .flatMapLatest { (sort, id) -> container.database.analysisDao().observeGallery(sort, id) }
        .map<List<PhotoWithAnalysis>, List<PhotoWithAnalysis>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setSortByScore(value: Boolean) {
        _sortByScore.value = value
    }

    fun setEvent(id: Long?) {
        _eventId.value = id
    }
}
