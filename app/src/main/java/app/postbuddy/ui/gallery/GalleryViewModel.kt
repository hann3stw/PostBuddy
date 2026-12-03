package app.postbuddy.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.data.db.PhotoEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** null = lädt noch. Ab Etappe 2 kommen hier die Scores pro Bild dazu. */
class GalleryViewModel(container: AppContainer) : ViewModel() {
    val photos: StateFlow<List<PhotoEntity>?> = container.database.photoDao().observeVisible()
        .map<List<PhotoEntity>, List<PhotoEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
