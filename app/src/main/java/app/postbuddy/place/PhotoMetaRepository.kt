package app.postbuddy.place

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import app.postbuddy.data.db.PhotoEntity
import app.postbuddy.data.db.PhotoMetaEntity
import app.postbuddy.data.db.PostBuddyDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Liest Aufnahmezeit und Ort aus den Fotos (nur die EXIF-Daten, nicht das
 * Bild – wenige Millisekunden pro Foto) und bestimmt den Ortsnamen offline.
 */
class PhotoMetaRepository(private val context: Context, private val database: PostBuddyDatabase) {

    private val dao get() = database.photoMetaDao()
    private val lock = Mutex()

    /** Alle noch nicht gelesenen Fotos einlesen. @return Anzahl */
    suspend fun readMissing(): Int = lock.withLock {
        withContext(Dispatchers.IO) {
            var count = 0
            // Die Ortsliste (≈ 4 MB) nur laden, wenn sie gebraucht wird, und danach wieder freigeben.
            val places by lazy { context.assets.open(PlaceIndex.ASSET).use { PlaceIndex.parse(it.readBytes()) } }
            while (true) {
                currentCoroutineContext().ensureActive()
                val batch = dao.missing(VERSION, BATCH)
                if (batch.isEmpty()) break
                try {
                    dao.upsert(batch.map { read(it) { lat, lon -> places.find(lat, lon) } })
                } catch (e: SecurityException) {
                    Log.w(TAG, "Kein Zugriff auf den Fotoordner", e)
                    break
                }
                count += batch.size
            }
            if (count > 0) Log.i(TAG, "Zeit und Ort gelesen: $count Fotos")
            count
        }
    }

    private fun read(photo: PhotoEntity, find: (Double, Double) -> Place?): PhotoMetaEntity {
        val empty = PhotoMetaEntity(photo.id, VERSION)
        return try {
            val exif = context.contentResolver.openFileDescriptor(Uri.parse(photo.documentUri), "r")
                ?.use { ExifInterface(it.fileDescriptor) } ?: return empty
            val taken = PhotoMoment.localTime(
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME),
            )
            // 0/0 schreiben manche Kameras, wenn sie den Ort nicht kennen.
            val position = exif.latLong?.takeIf { it[0] != 0.0 || it[1] != 0.0 }
            val place = position?.let { find(it[0], it[1]) }
            empty.copy(
                takenLocal = taken?.toString(),
                latitude = position?.get(0),
                longitude = position?.get(1),
                place = place?.name,
                country = place?.country,
                near = place?.near ?: false,
            )
        } catch (e: SecurityException) {
            // Ordnerzugriff verloren: nichts speichern, nach dem erneuten Wählen des Ordners nochmal lesen.
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "EXIF nicht lesbar: ${photo.displayName}", e)
            empty
        }
    }

    companion object {
        private const val TAG = "PhotoMeta"
        private const val BATCH = 100

        /** Erhöhen, wenn mehr gelesen wird → alle Fotos werden neu eingelesen. */
        const val VERSION = 1
    }
}
