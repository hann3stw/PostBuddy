package app.postbuddy.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.ai.AiCandidates
import app.postbuddy.data.folder.ImageKind
import app.postbuddy.data.db.AnalysisCounts
import app.postbuddy.work.AnalysisRunState
import app.postbuddy.work.ScanState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Zustand des Ordners aus Sicht der Oberfläche. */
sealed interface FolderStatus {
    data object Loading : FolderStatus
    data object NotSelected : FolderStatus
    data class AccessLost(val name: String?) : FolderStatus
    data class Ready(val name: String?) : FolderStatus
}

data class HomeUiState(
    val folder: FolderStatus = FolderStatus.Loading,
    val jpegCount: Int = 0,
    val heicCount: Int = 0,
    val rawCount: Int = 0,
    val lastScanAt: Long? = null,
    val scan: ScanState = ScanState.Idle,
    val analysisCounts: AnalysisCounts = AnalysisCounts(0, 0, 0, 0, 0),
    val analysis: AnalysisRunState = AnalysisRunState.Idle,
    /** KI-Modell installiert (sonst Einrichtungs-Karte zeigen). */
    val modelInstalled: Boolean = true,
    /** Fortschritt der KI-Bewertung; null = KI aus oder Modell fehlt. */
    val ai: AiCandidates.Selection? = null,
) {
    val photoCount get() = jpegCount + heicCount + rawCount
}

class HomeViewModel(private val container: AppContainer) : ViewModel() {

    /** Wird erhöht, wenn die App wieder sichtbar wird (Berechtigung neu prüfen). */
    private val refreshTick = MutableStateFlow(0)

    private data class AnalysisInfo(
        val counts: AnalysisCounts,
        val state: AnalysisRunState,
        val modelInstalled: Boolean,
        val ai: AiCandidates.Selection?,
    )

    private val analysisInfo = combine(
        container.analysisRepository.observeCounts(),
        container.workScheduler.analysisState,
        container.modelStore.installed,
        container.analysisRepository.observeAiSelection(),
        container.settingsRepository.settings,
    ) { counts, state, installed, selection, settings ->
        AnalysisInfo(counts, state, installed, selection.takeIf { installed && settings.aiEnabled })
    }

    val uiState: StateFlow<HomeUiState> = combine(
        container.settingsRepository.settings,
        container.database.photoDao().observeKindCounts(),
        container.workScheduler.scanState,
        analysisInfo,
        refreshTick,
    ) { settings, counts, scan, info, _ ->
        val uri = settings.folderUri
        val folder = when {
            uri == null -> FolderStatus.NotSelected
            !container.folderRepository.hasAccess(uri) -> FolderStatus.AccessLost(settings.folderName)
            else -> FolderStatus.Ready(settings.folderName)
        }
        val byKind = counts.associate { it.kind to it.count }
        HomeUiState(
            folder = folder,
            jpegCount = byKind[ImageKind.JPEG] ?: 0,
            heicCount = byKind[ImageKind.HEIC] ?: 0,
            rawCount = byKind[ImageKind.RAW] ?: 0,
            lastScanAt = settings.lastScanAt,
            scan = scan,
            analysisCounts = info.counts,
            analysis = info.state,
            modelInstalled = info.modelInstalled,
            ai = info.ai,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun onFolderPicked(uri: Uri) = viewModelScope.launch {
        container.folderCoordinator.onFolderPicked(uri)
    }

    fun scanNow() = viewModelScope.launch { container.workScheduler.requestScan() }

    /** Analyse sofort starten, unabhängig vom Ladezustand. */
    fun analyzeNow() = viewModelScope.launch { container.workScheduler.requestAnalysis(manual = true) }

    fun onResume() {
        refreshTick.value++
    }
}
