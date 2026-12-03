package app.postbuddy.domain

import android.net.Uri
import app.postbuddy.analysis.AnalysisRepository
import app.postbuddy.data.folder.PhotoFolderRepository
import app.postbuddy.data.settings.SettingsRepository
import app.postbuddy.work.WorkScheduler

/**
 * Verbindet Ordnerauswahl, Einstellungen und Hintergrund-Jobs (Scan und
 * Analyse), damit die ViewModels diese Abläufe nicht duplizieren.
 */
class FolderCoordinator(
    private val settings: SettingsRepository,
    private val folderRepository: PhotoFolderRepository,
    private val scheduler: WorkScheduler,
    private val analysisRepository: AnalysisRepository,
) {
    /** Neuer Ordner gewählt → Berechtigung sichern, Überwachung starten, sofort scannen. */
    suspend fun onFolderPicked(uri: Uri) {
        folderRepository.selectFolder(uri)
        scheduler.ensureBackgroundWatching()
        scheduler.requestScan()
    }

    /** App kommt in den Vordergrund → Überwachung sicherstellen und kurz nachsehen. */
    suspend fun onAppForeground() {
        val uri = settings.current().folderUri ?: return
        if (!folderRepository.hasAccess(uri)) return
        // Nach einem Update mit verbesserter Analyse: alte Ergebnisse neu einreihen.
        // Der anschließende Scan plant dann die Analyse ein.
        analysisRepository.requeueOutdated()
        scheduler.ensureBackgroundWatching()
        scheduler.requestScan()
    }

    suspend fun setIncludeSubfolders(value: Boolean) {
        settings.setIncludeSubfolders(value)
        scheduler.requestScan()
    }

    /** Anderer Zeitraum für den Altbestand → evtl. kommen Fotos in die Warteschlange. */
    suspend fun setAnalysisWindowDays(days: Int) {
        settings.setAnalysisWindowDays(days)
        scheduler.requestAnalysis(manual = false)
    }

    /** Akku-Einstellung geändert → wartenden Analyse-Job mit neuer Bedingung einplanen. */
    suspend fun setHeavyWorkOnlyWhileCharging(value: Boolean) {
        settings.setHeavyWorkOnlyWhileCharging(value)
        scheduler.requestAnalysis(manual = false)
    }
}
