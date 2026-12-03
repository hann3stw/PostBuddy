package app.postbuddy.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.postbuddy.PostBuddyApp

/**
 * Wird von Android gestartet, sobald sich etwas in der Medien-Datenbank
 * (MediaStore) ändert – also typischerweise, wenn ein neues Foto gespeichert
 * wurde. Der Job selbst ist winzig: Er stößt einen Ordner-Scan an und
 * "scharfschaltet" sich danach erneut, denn Content-URI-Trigger gelten
 * immer nur für eine Auslösung.
 */
class MediaChangeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val scheduler = (applicationContext as PostBuddyApp).container.workScheduler
        scheduler.requestScan()
        scheduler.armMediaTrigger(rearm = true)
        return Result.success()
    }
}
