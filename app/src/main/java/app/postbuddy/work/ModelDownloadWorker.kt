package app.postbuddy.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import android.text.format.Formatter
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.postbuddy.PostBuddyApp
import app.postbuddy.R
import app.postbuddy.ai.ModelSpec
import app.postbuddy.ai.ModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Holt das KI-Modell (≈ 2,6 GB) auf das Gerät – entweder per Download
 * (nur WLAN, setzt nach Abbrüchen fort) oder als Kopie einer vom Nutzer
 * gewählten Datei ([KEY_SOURCE_URI]).
 *
 * Downloads werden vor der Installation per Größe und SHA-256 geprüft.
 */
class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val container get() = (applicationContext as PostBuddyApp).container
    private val store: ModelStore get() = container.modelStore

    override suspend fun doWork(): Result {
        store.ensureDir()
        tryStartForeground()
        val source = inputData.getString(KEY_SOURCE_URI)?.let(Uri::parse)
        return try {
            if (source != null) importFrom(source) else download()
            store.commitPart()
            Log.i(TAG, "Modell installiert (${store.installedSize()} Bytes)")
            // Jetzt kann die KI-Bewertung loslegen (je nach Akku-Einstellung).
            container.workScheduler.requestAnalysis(manual = false)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: VerificationException) {
            Log.e(TAG, "Prüfung fehlgeschlagen", e)
            store.partFile.delete()
            Result.failure(workDataOf(KEY_ERROR to e.message))
        } catch (e: NoSpaceException) {
            Log.w(TAG, "Zu wenig Speicherplatz", e)
            Result.failure(workDataOf(KEY_ERROR to e.message))
        } catch (e: IOException) {
            Log.w(TAG, "Übertragung unterbrochen", e)
            // Speicher voll: Wiederholen bringt nichts, solange niemand Platz schafft.
            if ((e.cause as? ErrnoException)?.errno == OsConstants.ENOSPC) {
                return Result.failure(workDataOf(KEY_ERROR to text(R.string.model_error_disk_full)))
            }
            if (source == null && runAttemptCount < MAX_ATTEMPTS) {
                Result.retry() // Netzwerk weg o. Ä.: WorkManager versucht es später weiter.
            } else {
                Result.failure(
                    workDataOf(KEY_ERROR to text(if (source != null) R.string.model_error_unreadable else R.string.model_error_network)),
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Modell konnte nicht geladen werden", e)
            Result.failure(workDataOf(KEY_ERROR to "${e::class.simpleName}: ${e.message}"))
        }
    }

    // --- Download ------------------------------------------------------------

    private suspend fun download() = withContext(Dispatchers.IO) {
        val part = store.partFile
        var have = if (part.isFile) part.length() else 0L
        if (have > ModelSpec.SIZE_BYTES) {
            part.delete()
            have = 0L
        }
        if (have < ModelSpec.SIZE_BYTES) {
            requireSpace(ModelSpec.SIZE_BYTES - have)
            val conn = open(URL(ModelSpec.URL), have)
            try {
                val append = when (conn.responseCode) {
                    HttpURLConnection.HTTP_PARTIAL -> true
                    HttpURLConnection.HTTP_OK -> false // Server ignoriert Range → von vorn
                    416 -> true // Range nicht erfüllbar: Datei ist schon komplett
                    else -> throw IOException("HTTP ${conn.responseCode}")
                }
                if (conn.responseCode != 416) {
                    if (!append) have = 0L
                    conn.inputStream.use { input ->
                        FileOutputStream(part, append).use { out -> copy(input, out, have, ModelSpec.SIZE_BYTES) }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
        verify()
    }

    /** Öffnet die Verbindung und folgt Weiterleitungen (zum Download-Server) selbst. */
    private fun open(start: URL, offset: Long): HttpURLConnection {
        var url = start
        repeat(MAX_REDIRECTS) {
            val conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("User-Agent", "PostBuddy-Android")
            if (offset > 0) conn.setRequestProperty("Range", "bytes=$offset-")
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location") ?: throw IOException("Weiterleitung ohne Ziel")
                conn.disconnect()
                url = URL(url, location)
            } else {
                return conn
            }
        }
        throw IOException("Zu viele Weiterleitungen")
    }

    private suspend fun verify() {
        val part = store.partFile
        if (part.length() != ModelSpec.SIZE_BYTES) {
            throw VerificationException(text(R.string.model_error_size))
        }
        report(STAGE_VERIFY, 0, part.length())
        var lastReport = 0L
        val sha = ModelStore.sha256(part) { done ->
            if (done - lastReport > REPORT_STEP) {
                lastReport = done
                reportBlocking(STAGE_VERIFY, done, part.length())
            }
        }
        if (!sha.equals(ModelSpec.SHA256, ignoreCase = true)) {
            throw VerificationException(text(R.string.model_error_checksum))
        }
    }

    // --- Import einer ausgewählten Datei --------------------------------------

    private suspend fun importFrom(uri: Uri) = withContext(Dispatchers.IO) {
        val resolver = applicationContext.contentResolver
        val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        store.partFile.delete()
        if (size > 0) requireSpace(size)
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(store.partFile, false).use { out -> copy(input, out, 0L, size) }
        } ?: throw FileNotFoundException("keine Daten")
        // Unbekannte Dateien (andere Modell-Variante) nicht ablehnen; ob sie
        // funktionieren, zeigt der Modell-Test. Nur offensichtlich Falsches abfangen.
        if (store.partFile.length() < MIN_MODEL_BYTES) {
            throw VerificationException(text(R.string.model_error_too_small))
        }
        runCatching { resolver.releasePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    // --- gemeinsam -----------------------------------------------------------

    private fun text(id: Int, vararg args: Any): String = applicationContext.getString(id, *args)

    /** Bricht vor der Übertragung ab, wenn der Platz nicht reicht. */
    private fun requireSpace(bytes: Long) {
        val missing = ModelStore.missingSpace(bytes, store.freeSpace())
        if (missing > 0) {
            throw NoSpaceException(text(R.string.model_error_space, Formatter.formatShortFileSize(applicationContext, missing)))
        }
        store.makeRoom(bytes)
    }

    private suspend fun copy(input: InputStream, out: FileOutputStream, start: Long, total: Long) {
        val buf = ByteArray(1 shl 16)
        var done = start
        var lastReport = 0L
        while (true) {
            if (isStopped) throw CancellationException("gestoppt")
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            if (done - lastReport > REPORT_STEP) {
                lastReport = done
                report(STAGE_TRANSFER, done, total)
            }
        }
        out.fd.sync()
    }

    private suspend fun report(stage: Int, done: Long, total: Long) {
        setProgress(workDataOf(KEY_STAGE to stage, KEY_BYTES to done, KEY_TOTAL to total))
        if (isForeground) {
            runCatching { setForeground(foregroundInfo(stage, done, total)) }
        }
    }

    private fun reportBlocking(stage: Int, done: Long, total: Long) {
        setProgressAsync(workDataOf(KEY_STAGE to stage, KEY_BYTES to done, KEY_TOTAL to total))
        if (isForeground) setForegroundAsync(foregroundInfo(stage, done, total))
    }

    private var isForeground = false

    private suspend fun tryStartForeground() {
        try {
            setForeground(foregroundInfo(STAGE_TRANSFER, 0, 0))
            isForeground = true
        } catch (e: Exception) {
            Log.i(TAG, "Kein Vordergrund-Dienst möglich: ${e.message}")
        }
    }

    private fun foregroundInfo(stage: Int, done: Long, total: Long): ForegroundInfo {
        val ctx = applicationContext
        ensureChannel(ctx)
        val percent = if (total > 0) (done * 100 / total).toInt() else 0
        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_auto_awesome)
            .setContentTitle(ctx.getString(R.string.model_notification_title))
            .setContentText(
                ctx.getString(
                    if (stage == STAGE_VERIFY) R.string.model_verifying else R.string.model_notification_progress,
                    percent,
                ),
            )
            .setProgress(100, percent, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, ctx.getString(R.string.model_cancel), WorkManager.getInstance(ctx).createCancelPendingIntent(id))
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private class NoSpaceException(message: String) : Exception(message)
    private class VerificationException(message: String) : Exception(message)

    companion object {
        const val KEY_SOURCE_URI = "source_uri"
        const val KEY_STAGE = "stage"
        const val KEY_BYTES = "bytes"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        const val STAGE_TRANSFER = 0
        const val STAGE_VERIFY = 1
        private const val TAG = "ModelDownload"
        private const val MAX_REDIRECTS = 5
        private const val MAX_ATTEMPTS = 20
        private const val REPORT_STEP = 8L shl 20 // alle 8 MB
        private const val MIN_MODEL_BYTES = 100L shl 20
        private const val NOTIFICATION_ID = 1002
        private const val CHANNEL_ID = "model"

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, context.getString(R.string.model_channel_name), NotificationManager.IMPORTANCE_LOW),
                )
            }
        }
    }
}
