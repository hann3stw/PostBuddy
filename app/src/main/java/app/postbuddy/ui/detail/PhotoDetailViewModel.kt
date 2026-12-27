package app.postbuddy.ui.detail

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.data.db.PhotoAiEntity
import app.postbuddy.data.db.PhotoAnalysisEntity
import app.postbuddy.data.db.PhotoEntity
import app.postbuddy.data.db.PhotoMetaEntity
import app.postbuddy.data.db.PhotoWithAnalysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Ein Gesicht auf dem Foto, zum Korrigieren von "Du bist drauf". */
data class FaceUi(val id: Long, val image: ImageBitmap?, val isMe: Boolean)

/** Korrektur gespeichert; bei so vielen anderen Fotos hat sich dadurch etwas geändert. */
data class CorrectionResult(val otherPhotos: Int)

data class MeOnPhotoState(
    val faces: List<FaceUi> = emptyList(),
    /** Von Hand "Ich bin drauf", ohne erkennbares Gesicht. */
    val markedWithoutFace: Boolean = false,
    /** Unter "Das bin ich" eingerichtet. */
    val configured: Boolean = false,
    val saving: Boolean = false,
    val result: CorrectionResult? = null,
)

data class PhotoDetailState(
    val loading: Boolean = true,
    val photo: PhotoEntity? = null,
    val analysis: PhotoAnalysisEntity? = null,
    /** Urteil des KI-Modells (Etappe 3), falls vorhanden. */
    val ai: PhotoAiEntity? = null,
    /** Alle Bilder der Serie (bestes zuerst); leer bei Einzelbildern. */
    val series: List<PhotoWithAnalysis> = emptyList(),
    /** KI-Modell installiert und eingeschaltet (für die Erklärung, warum ein Urteil fehlt). */
    /** Aufnahmezeit und Ort aus dem Foto; null = noch nicht gelesen. */
    val meta: PhotoMetaEntity? = null,
    val aiAvailable: Boolean = true,
    val modelInstalled: Boolean = true,
)

@OptIn(ExperimentalCoroutinesApi::class)
class PhotoDetailViewModel(private val container: AppContainer, private val photoId: Long) : ViewModel() {
    private val dao = container.database.analysisDao()

    private val analysis = dao.observeAnalysis(photoId)

    private val series = analysis
        .map { a -> a?.takeIf { it.groupSize > 1 }?.groupId }
        .distinctUntilChanged()
        .flatMapLatest { groupId -> if (groupId == null) flowOf(emptyList()) else dao.observeSeries(groupId) }

    private val aiAvailability = combine(
        container.modelStore.installed,
        container.settingsRepository.settings.map { it.aiEnabled }.distinctUntilChanged(),
    ) { installed, enabled -> installed to enabled }

    val state: StateFlow<PhotoDetailState> = combine(
        dao.observePhoto(photoId),
        analysis,
        series,
        combine(dao.observeAi(photoId), container.database.photoMetaDao().observe(photoId), ::Pair),
        aiAvailability,
    ) { p, a, s, (ai, meta), (installed, enabled) ->
        PhotoDetailState(
            loading = false, photo = p, analysis = a, ai = ai, series = s, meta = meta,
            aiAvailable = installed && enabled, modelInstalled = installed,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PhotoDetailState())

    private val saving = MutableStateFlow(false)
    private val result = MutableStateFlow<CorrectionResult?>(null)

    private val faces = container.analysisRepository.observeFaces(photoId).distinctUntilChanged().map { rows ->
        rows.map { FaceUi(it.id, BitmapFactory.decodeByteArray(it.thumbnail, 0, it.thumbnail.size)?.asImageBitmap(), it.isMe) }
    }.flowOn(Dispatchers.Default)

    val me: StateFlow<MeOnPhotoState> = combine(
        faces,
        container.analysisRepository.observeMarkedWithoutFace(photoId),
        container.settingsRepository.settings.map { it.meEmbedding != null }.distinctUntilChanged(),
        saving,
        result,
        ::MeOnPhotoState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MeOnPhotoState())

    fun markFace(faceId: Long, isMe: Boolean) = correct { container.eventCoordinator.markFace(faceId, isMe) }

    fun markWithoutFace(onPhoto: Boolean) = correct {
        container.eventCoordinator.markWithoutFace(photoId, onPhoto)
        0
    }

    /** Läuft zu Ende, auch wenn man den Bildschirm schon verlässt. */
    private fun correct(change: suspend () -> Int) {
        if (!saving.compareAndSet(expect = false, update = true)) return
        result.value = null
        container.appScope.launch {
            try {
                result.value = CorrectionResult(change())
            } finally {
                saving.value = false
            }
        }
    }
}
