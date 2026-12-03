package app.postbuddy.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postbuddy.AppContainer
import app.postbuddy.data.db.AnalysisCounts
import app.postbuddy.data.settings.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    /** null = lädt noch. */
    val settings: StateFlow<AppSettings?> = container.settingsRepository.settings
        .map<AppSettings, AppSettings?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val rules = container.postRules.rules

    /** Gibt es noch den früheren allgemeinen Fotoordner? Nur dann zählt der Analyse-Zeitraum. */
    val hasLegacyFolder: StateFlow<Boolean> = container.database.eventDao().observeHasLegacy()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setIncludeSubfolders(value: Boolean) = viewModelScope.launch {
        container.eventCoordinator.setIncludeSubfolders(value)
    }

    fun setHeavyWorkOnlyWhileCharging(value: Boolean) = viewModelScope.launch {
        container.eventCoordinator.setHeavyWorkOnlyWhileCharging(value)
    }

    val analysisCounts: StateFlow<AnalysisCounts?> = container.analysisRepository.observeCounts()
        .map<AnalysisCounts, AnalysisCounts?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setAnalysisWindowDays(days: Int) = viewModelScope.launch {
        container.eventCoordinator.setAnalysisWindowDays(days)
    }

    /** Fehlgeschlagene Fotos zurück in die Warteschlange und Analyse anstoßen. */
    fun retryFailed() = viewModelScope.launch {
        if (container.analysisRepository.retryFailed() > 0) {
            container.workScheduler.requestAnalysis(manual = true)
        }
    }
}
