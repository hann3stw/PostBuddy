package app.postbuddy.work

import android.content.Context
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Duration

/** Zustand des Ordner-Scans für die Oberfläche. */
sealed interface ScanState {
    data object Idle : ScanState
    data class Running(val found: Int) : ScanState
    data object Failed : ScanState
}

/**
 * Plant alle Hintergrund-Jobs. Neue Fotos werden auf drei Wegen erkannt:
 *
 * 1. **Medien-Trigger** (sofort): Android meldet Änderungen am MediaStore,
 *    z. B. ein neues Kamerafoto → [MediaChangeWorker] → Scan.
 * 2. **Periodischer Scan** (stündlich): Sicherheitsnetz, falls ein Ordner
 *    nicht im MediaStore indiziert ist (z. B. manche SD-Karten/Cloud-Ordner).
 * 3. **App-Start / manuell**: "Jetzt prüfen".
 */
class WorkScheduler(context: Context) {

    private val workManager = WorkManager.getInstance(context)

    /** Beobachtet den laufenden/letzten Scan. */
    val scanState: Flow<ScanState> = workManager.getWorkInfosForUniqueWorkFlow(SCAN_NOW).map { infos ->
        val running = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
        when {
            running != null -> ScanState.Running(running.progress.getInt(FolderScanWorker.KEY_FOUND, 0))
            infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED } ->
                ScanState.Running(0)
            // Ein fehlgeschlagener Scan wird beim nächsten requestScan() ersetzt (REPLACE).
            infos.any { it.state == WorkInfo.State.FAILED } -> ScanState.Failed
            else -> ScanState.Idle
        }
    }

    /**
     * Fordert einen Scan an. Läuft gerade einer, wird genau EIN weiterer
     * dahinter eingereiht (damit Fotos, die während des Scans gespeichert
     * wurden, nicht verloren gehen). Wartet bereits einer, passiert nichts.
     */
    suspend fun requestScan() {
        val infos = workManager.getWorkInfosForUniqueWorkFlow(SCAN_NOW).first()
        val alreadyWaiting = infos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        if (alreadyWaiting) return
        workManager.enqueueUniqueWork(
            SCAN_NOW,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<FolderScanWorker>().build(),
        )
    }

    /** Richtet die dauerhafte Hintergrund-Überwachung ein (idempotent). */
    fun ensureBackgroundWatching() {
        workManager.enqueueUniquePeriodicWork(
            SCAN_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<FolderScanWorker>(Duration.ofHours(1)).build(),
        )
        armMediaTrigger(rearm = false)
    }

    /**
     * Content-URI-Trigger auf den MediaStore. Ein solcher Trigger feuert nur
     * einmal; [MediaChangeWorker] ruft diese Funktion deshalb nach jeder
     * Auslösung mit rearm = true erneut auf (APPEND, damit sich der laufende
     * Job nicht selbst abbricht).
     */
    fun armMediaTrigger(rearm: Boolean) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(Duration.ofSeconds(5))
            .setTriggerContentMaxDelay(Duration.ofMinutes(1))
            .build()
        workManager.enqueueUniqueWork(
            MEDIA_TRIGGER,
            if (rearm) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<MediaChangeWorker>().setConstraints(constraints).build(),
        )
    }

    private companion object {
        const val SCAN_NOW = "scan-now"
        const val SCAN_PERIODIC = "scan-periodic"
        const val MEDIA_TRIGGER = "media-trigger"
    }
}
