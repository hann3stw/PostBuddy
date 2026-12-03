package app.postbuddy.data.folder

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import app.postbuddy.data.db.PhotoEntity
import app.postbuddy.data.db.PostBuddyDatabase
import app.postbuddy.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ergebnis eines Ordner-Scans. */
data class ScanResult(val found: Int, val added: Int, val changed: Int, val missing: Int)

/** Der Zugriff auf den gewählten Ordner ist (nicht mehr) erlaubt. */
class FolderAccessException(message: String) : Exception(message)

/**
 * Kapselt den gesamten Zugriff auf den Fotoordner über das Storage Access
 * Framework (SAF).
 *
 * Wichtig: PostBuddy fordert ausschließlich LESE-Rechte an. Damit ist
 * technisch ausgeschlossen, dass Originale verändert oder gelöscht werden.
 */
class PhotoFolderRepository(
    private val context: Context,
    private val settings: SettingsRepository,
    private val database: PostBuddyDatabase,
) {
    private val resolver get() = context.contentResolver
    private val photoDao get() = database.photoDao()

    /**
     * Übernimmt einen frisch über ACTION_OPEN_DOCUMENT_TREE gewählten Ordner:
     * sichert die Berechtigung dauerhaft (über Neustarts hinweg), gibt die
     * Berechtigung des vorherigen Ordners frei und speichert die Auswahl.
     */
    suspend fun selectFolder(treeUri: Uri) = withContext(Dispatchers.IO) {
        resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val previous = settings.current().folderUri
        if (previous != null && previous != treeUri) {
            runCatching {
                resolver.releasePersistableUriPermission(previous, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        settings.setFolder(treeUri, displayNameOf(treeUri))
    }

    /** Prüft, ob Android uns noch Lesezugriff auf den Ordner gewährt. */
    fun hasAccess(treeUri: Uri): Boolean =
        resolver.persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission }

    private fun displayNameOf(treeUri: Uri): String? =
        runCatching { DocumentFile.fromTreeUri(context, treeUri)?.name }.getOrNull()

    /**
     * Durchsucht den Ordner nach Bildern und gleicht das Ergebnis mit der
     * Datenbank ab:
     *  - neue Dateien → einfügen (Analyse-Status PENDING)
     *  - geänderte Dateien (Größe/Datum) → erneut analysieren lassen
     *  - verschwundene Dateien → als "missing" markieren (nicht löschen)
     *
     * @param onProgress wird regelmäßig mit der Zahl bisher gefundener Bilder aufgerufen.
     */
    suspend fun scan(onProgress: suspend (found: Int) -> Unit = {}): ScanResult = withContext(Dispatchers.IO) {
        val current = settings.current()
        val treeUri = current.folderUri ?: throw FolderAccessException("Kein Ordner gewählt")
        if (!hasAccess(treeUri)) throw FolderAccessException("Keine Berechtigung für $treeUri")

        val files = listImages(treeUri, current.includeSubfolders, onProgress)
        val now = System.currentTimeMillis()
        // Erster Scan nach der Ordnerwahl = Altbestand (wird nur im
        // eingestellten Zeitraum analysiert). Alles danach ist "neu".
        val isInitialImport = current.lastScanAt == null

        var added = 0
        var changed = 0
        var missing = 0
        database.withTransaction {
            val index = photoDao.loadIndex().associateBy { it.documentUri }
            val seen = HashSet<String>(files.size)
            val toInsert = ArrayList<PhotoEntity>()
            val reappeared = ArrayList<Long>()

            for (f in files) {
                seen += f.documentUri
                val row = index[f.documentUri]
                when {
                    row == null -> toInsert += PhotoEntity(
                        documentUri = f.documentUri,
                        displayName = f.displayName,
                        mimeType = f.mimeType,
                        kind = f.kind,
                        sizeBytes = f.sizeBytes,
                        lastModified = f.lastModified,
                        discoveredAt = now,
                        initialImport = isInitialImport,
                    )
                    row.sizeBytes != f.sizeBytes || row.lastModified != f.lastModified -> {
                        // Bearbeitet (z. B. in der Galerie-App) → neu analysieren.
                        photoDao.markChanged(row.id, f.sizeBytes, f.lastModified)
                        changed++
                    }
                    row.missing -> reappeared += row.id
                }
            }
            if (toInsert.isNotEmpty()) photoDao.insertAll(toInsert)
            added = toInsert.size
            if (reappeared.isNotEmpty()) photoDao.setMissing(reappeared, missing = false)

            val gone = index.values.filter { !it.missing && it.documentUri !in seen }.map { it.id }
            gone.chunked(500).forEach { photoDao.setMissing(it, missing = true) }
            missing = gone.size
        }
        settings.setLastScanAt(now)
        ScanResult(found = files.size, added = added, changed = changed, missing = missing)
    }

    private data class FoundFile(
        val documentUri: String,
        val displayName: String,
        val mimeType: String,
        val kind: ImageKind,
        val sizeBytes: Long,
        val lastModified: Long,
    )

    /**
     * Listet Bilder direkt über DocumentsContract-Queries. Das ist um ein
     * Vielfaches schneller als DocumentFile.listFiles(), weil alle Metadaten
     * mit einer einzigen Abfrage pro Ordner kommen.
     */
    private suspend fun listImages(
        treeUri: Uri,
        includeSubfolders: Boolean,
        onProgress: suspend (Int) -> Unit,
    ): List<FoundFile> {
        val result = ArrayList<FoundFile>()
        val pending = ArrayDeque<String>()
        pending += DocumentsContract.getTreeDocumentId(treeUri)
        var visitedFolders = 0

        while (pending.isNotEmpty() && visitedFolders < MAX_FOLDERS) {
            val parentId = pending.removeFirst()
            visitedFolders++
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            val cursor = try {
                resolver.query(childrenUri, PROJECTION, null, null, null)
            } catch (e: SecurityException) {
                throw FolderAccessException(e.message ?: "SecurityException")
            }
            cursor?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2).orEmpty()
                    // Versteckte Dateien/Ordner (.thumbnails, .trashed-…) ignorieren.
                    if (name.startsWith(".")) continue
                    if (mime == Document.MIME_TYPE_DIR) {
                        if (includeSubfolders) pending += docId
                        continue
                    }
                    val kind = ImageKind.detect(name, mime) ?: continue
                    result += FoundFile(
                        documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString(),
                        displayName = name,
                        mimeType = mime,
                        kind = kind,
                        sizeBytes = if (c.isNull(3)) 0L else c.getLong(3),
                        lastModified = if (c.isNull(4)) 0L else c.getLong(4),
                    )
                    if (result.size % PROGRESS_EVERY == 0) onProgress(result.size)
                }
            }
        }
        onProgress(result.size)
        return result
    }

    private companion object {
        val PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
            Document.COLUMN_LAST_MODIFIED,
        )
        const val PROGRESS_EVERY = 50
        /** Schutz gegen versehentlich gewählte Riesen-Ordner (z. B. ganzer Speicher). */
        const val MAX_FOLDERS = 2_000
    }
}
