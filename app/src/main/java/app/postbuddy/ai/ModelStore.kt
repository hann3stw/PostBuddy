package app.postbuddy.ai

import android.content.Context
import android.os.storage.StorageManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Ablage des Modells im privaten App-Speicher. Die Datei kommt per Download
 * (WLAN) oder wird vom Nutzer ausgewählt und hierher kopiert – LiteRT-LM
 * braucht einen echten Dateipfad.
 */
class ModelStore(context: Context) {
    private val dir = File(context.filesDir, "models")
    private val storage = context.getSystemService(StorageManager::class.java)

    val modelFile: File get() = File(dir, ModelSpec.FILE_NAME)
    /** Unfertiger Download/Import; wird beim Fortsetzen weiterverwendet. */
    val partFile: File get() = File(dir, ModelSpec.FILE_NAME + ".part")

    private val _installed = MutableStateFlow(modelFile.isFile)
    /** Ändert sich nach Download, Import und Löschen. */
    val installed: StateFlow<Boolean> = _installed.asStateFlow()

    fun isInstalled(): Boolean = modelFile.isFile

    fun installedSize(): Long = if (modelFile.isFile) modelFile.length() else 0L

    /** Freier Speicher für das Modell, samt Cache, den Android dafür räumen würde. */
    fun freeSpace(): Long = try {
        storage.getAllocatableBytes(storage.getUuidForPath(dir))
    } catch (e: IOException) {
        Log.w("ModelStore", "Freier Speicher unbekannt", e)
        Long.MAX_VALUE // Nicht unnötig blockieren; ein voller Speicher fällt beim Schreiben auf.
    }

    /** Lässt Android bei Bedarf Cache räumen. Klappt das nicht, fällt es beim Schreiben auf. */
    fun makeRoom(bytes: Long) {
        try {
            storage.allocateBytes(storage.getUuidForPath(dir), bytes)
        } catch (e: IOException) {
            Log.w("ModelStore", "Platz konnte nicht reserviert werden", e)
        }
    }

    fun ensureDir() {
        dir.mkdirs()
    }

    /** Fertige .part-Datei an ihren Platz verschieben. */
    fun commitPart() {
        modelFile.delete()
        if (!partFile.renameTo(modelFile)) throw IOException("Modelldatei konnte nicht gespeichert werden")
        refresh()
    }

    fun delete() {
        modelFile.delete()
        partFile.delete()
        refresh()
    }

    fun refresh() {
        _installed.value = modelFile.isFile
    }

    companion object {
        /** So viel soll nach der Übertragung frei bleiben, damit das Handy weiter normal läuft. */
        const val SPACE_RESERVE = 500L shl 20

        /** Wie viele Bytes für eine Datei von [needed] Bytes fehlen; 0 = es reicht. */
        fun missingSpace(needed: Long, free: Long): Long = if (free >= needed + SPACE_RESERVE) 0L else needed + SPACE_RESERVE - free

        fun sha256(file: File, onProgress: (Long) -> Unit = {}): String =
            file.inputStream().use { sha256(it, onProgress) }

        fun sha256(input: InputStream, onProgress: (Long) -> Unit = {}): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 20)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
                total += n
                onProgress(total)
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
