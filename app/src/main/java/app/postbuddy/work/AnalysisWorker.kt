package app.postbuddy.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.postbuddy.PostBuddyApp
import app.postbuddy.R
import app.postbuddy.analysis.PhotoAnalyzer
import app.postbuddy.analysis.UnsupportedImageException
import kotlinx.coroutines.CancellationException

/**
 * Schwerer Hintergrund-Job: analysiert alle wartenden Fotos (neueste zuerst).
 *
 * - Fortschritt wird pro Foto gespeichert. Wird der Job unterbrochen (Ladekabel
 *   ab, System beendet ihn), macht der nächste Lauf einfach weiter.
 * - Läuft möglichst als Vordergrund-Dienst mit Fortschritts-Benachrichtigung,
 *   damit Android ihn bei langen Läufen nicht nach 10 Minuten stoppt.
 * - Serien werden zwischendurch und am Ende neu berechnet.
 */
class AnalysisWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val container get() = (applicationContext as PostBuddyApp).container

    override suspend fun doWork(): Result {
        val repo = container.analysisRepository

        // Geänderte Bewertungsregeln? Dann Scores aus Rohwerten neu berechnen.
        val rescored = repo.rescoreOutdated()

        var total = repo.countPending()
        if (total == 0) {
            if (rescored > 0) repo.regroup()
            return Result.success()
        }
        tryStartForeground(0, total)

        var done = 0
        var sinceRegroup = 0
        val analyzer = try {
            PhotoAnalyzer(applicationContext)
        } catch (e: Throwable) {
            // z. B. Modell oder native Bibliothek lässt sich nicht laden → auf der
            // Startseite anzeigen, damit der Fehler gemeldet werden kann.
            Log.e(TAG, "Analyse-Modelle konnten nicht geladen werden", e)
            return Result.failure(workDataOf(KEY_ERROR to "${e::class.simpleName}: ${e.message}"))
        }
        try {
            while (!isStopped) {
                val batch = repo.nextPending(BATCH)
                if (batch.isEmpty()) break
                for (photo in batch) {
                    if (isStopped) break
                    try {
                        repo.saveResult(analyzer.analyze(photo))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: UnsupportedImageException) {
                        repo.markSkipped(photo.id, e.message ?: "nicht unterstützt")
                    } catch (e: SecurityException) {
                        // Ordnerzugriff entzogen: alle weiteren Fotos würden auch scheitern.
                        Log.w(TAG, "Kein Zugriff mehr", e)
                        return Result.failure(workDataOf(KEY_ERROR to "Kein Zugriff auf den Fotoordner"))
                    } catch (e: Throwable) {
                        // OutOfMemoryError eingeschlossen: ein kaputtes Foto darf den Lauf nicht beenden.
                        Log.e(TAG, "Analyse fehlgeschlagen: ${photo.displayName}", e)
                        repo.markFailed(photo.id, "${e::class.simpleName}: ${e.message}")
                    }
                    done++
                    // Während des Laufs neu hinzugekommene Fotos mitzählen.
                    total = maxOf(total, done + repo.countPending())
                    setProgress(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
                    updateForeground(done, total)
                    if (++sinceRegroup >= REGROUP_EVERY) {
                        repo.regroup()
                        sinceRegroup = 0
                    }
                }
            }
        } finally {
            analyzer.close()
        }
        repo.regroup()
        Log.i(TAG, "Analyse-Lauf beendet: $done Fotos")
        return Result.success()
    }

    // --- Benachrichtigung ----------------------------------------------------

    /** true, wenn der Job als Vordergrund-Dienst (mit Benachrichtigung) läuft. */
    private var isForeground = false
    private var lastNotificationAt = 0L

    private suspend fun tryStartForeground(done: Int, total: Int) {
        try {
            setForeground(foregroundInfo(done, total))
            isForeground = true
        } catch (e: Exception) {
            // Android 12+ erlaubt den Start eines Vordergrund-Dienstes aus dem
            // Hintergrund nicht immer. Dann läuft der Job normal weiter; wird er
            // nach 10 Minuten gestoppt, setzt der nächste Lauf fort.
            Log.i(TAG, "Kein Vordergrund-Dienst möglich: ${e.message}")
        }
    }

    /** Aktualisiert die Fortschritts-Benachrichtigung (höchstens einmal pro Sekunde). */
    private suspend fun updateForeground(done: Int, total: Int) {
        if (!isForeground) return
        val now = System.currentTimeMillis()
        if (now - lastNotificationAt < 1_000 && done < total) return
        lastNotificationAt = now
        try {
            setForeground(foregroundInfo(done, total))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Benachrichtigung nicht aktualisiert: ${e.message}")
        }
    }

    private fun foregroundInfo(done: Int, total: Int) = ForegroundInfo(
        NOTIFICATION_ID,
        buildNotification(done, total),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )

    private fun buildNotification(done: Int, total: Int): android.app.Notification {
        ensureChannel(applicationContext)
        val ctx = applicationContext
        return NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_auto_awesome)
            .setContentTitle(ctx.getString(R.string.analysis_notification_title))
            .setContentText(ctx.getString(R.string.analysis_notification_progress, done, total))
            .setProgress(total, done, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(
                0,
                ctx.getString(R.string.analysis_notification_stop),
                WorkManager.getInstance(ctx).createCancelPendingIntent(id),
            )
            .build()
    }

    companion object {
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        private const val TAG = "AnalysisWorker"
        private const val BATCH = 20
        // Serien zwischendurch neu berechnen, damit die Galerie schon während
        // langer Läufe gruppiert ist (lädt alle Embeddings → nicht zu oft).
        private const val REGROUP_EVERY = 250
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "analysis"

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.analysis_channel_name),
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        }
    }
}
