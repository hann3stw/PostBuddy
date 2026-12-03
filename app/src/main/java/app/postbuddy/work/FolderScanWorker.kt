package app.postbuddy.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.postbuddy.PostBuddyApp
import app.postbuddy.data.folder.FolderAccessException

/**
 * Leichter Job: gleicht den Fotoordner mit der Datenbank ab. Liest nur
 * Metadaten (Name, Größe, Datum), keine Bildinhalte – darum läuft er ohne
 * Lade-Bedingung. Die schwere Bildanalyse ist ein eigener Job (ab Etappe 2).
 */
class FolderScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as PostBuddyApp).container
        return try {
            val result = container.folderRepository.scanAll { found ->
                setProgress(workDataOf(KEY_FOUND to found))
            }
            Log.i(TAG, "Scan fertig: $result")
            // Gibt es etwas zu analysieren, die Analyse einplanen (je nach
            // Einstellung sofort oder beim nächsten Laden).
            if (container.analysisRepository.hasWork(container.aiService)) {
                container.workScheduler.requestAnalysis(manual = false)
            }
            Result.success(workDataOf(KEY_FOUND to result.found, KEY_ADDED to result.added))
        } catch (e: FolderAccessException) {
            // Kein Ordner oder Berechtigung entzogen: Wiederholen bringt nichts.
            Log.w(TAG, "Kein Ordnerzugriff: ${e.message}")
            Result.failure()
        } catch (e: Exception) {
            Log.e(TAG, "Scan fehlgeschlagen", e)
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_FOUND = "found"
        const val KEY_ADDED = "added"
        private const val TAG = "FolderScanWorker"
    }
}
