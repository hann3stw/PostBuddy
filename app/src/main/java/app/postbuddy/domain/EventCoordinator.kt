package app.postbuddy.domain

import android.net.Uri
import app.postbuddy.analysis.AnalysisRepository
import app.postbuddy.data.db.PostBuddyDatabase
import app.postbuddy.data.db.PostEntity
import app.postbuddy.data.db.PostStatus
import app.postbuddy.posts.PostPlanner
import app.postbuddy.data.folder.PhotoFolderRepository
import app.postbuddy.data.settings.SettingsRepository
import app.postbuddy.work.WorkScheduler

/**
 * Verbindet Ereignis-Ordner, Einstellungen und Hintergrund-Jobs (Scan,
 * Analyse, Post-Planung), damit die ViewModels diese Abläufe nicht
 * duplizieren.
 */
class EventCoordinator(
    private val settings: SettingsRepository,
    private val folderRepository: PhotoFolderRepository,
    private val scheduler: WorkScheduler,
    private val analysisRepository: AnalysisRepository,
    private val database: PostBuddyDatabase,
    private val planner: PostPlanner,
) {
    /** Neuer Ereignis-Ordner gewählt → Ereignis anlegen, Überwachung starten, sofort scannen. */
    suspend fun onEventFolderPicked(uri: Uri): Long {
        val id = folderRepository.addEvent(uri)
        scheduler.ensureBackgroundWatching()
        scheduler.requestScan()
        return id
    }

    suspend fun removeEvent(eventId: Long) {
        folderRepository.removeEvent(eventId)
        analysisRepository.regroup()
    }

    suspend fun renameEvent(eventId: Long, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        database.eventDao().rename(eventId, trimmed)
        // Der Name fließt in die Captions ein → neu schreiben lassen.
        database.eventDao().setPlanSignature(eventId, null)
        replan()
    }

    /** Ereignis geöffnet → seine Fotos kommen in der Analyse zuerst dran (auch in einem laufenden Job). */
    suspend fun onEventOpened(eventId: Long) = database.eventDao().setOpened(eventId, System.currentTimeMillis())

    /** Eigene Anzahl Posts / Fotos pro Post für ein Ereignis (null = Standard). */
    suspend fun setEventRules(eventId: Long, maxPosts: Int?, minPhotos: Int?, maxPhotos: Int?) {
        // Neue Anzahl eingestellt → gelöschte Posts ziehen davon nichts mehr ab.
        if (database.eventDao().get(eventId)?.maxPosts != maxPosts) database.postDao().clearRemoved(eventId)
        database.eventDao().setRules(eventId, maxPosts, minPhotos, maxPhotos)
        replan()
    }

    /** Lässt sich der Post durch einen neuen Vorschlag ersetzen? */
    suspend fun canReplacePost(postId: Long, shown: PostEntity? = null): Boolean = planner.canReplace(postId, shown)

    /** Post löschen; mit [replace] tritt ein neuer Vorschlag an seine Stelle. */
    suspend fun deletePost(postId: Long, replace: Boolean, shown: PostEntity? = null): Boolean {
        val done = planner.delete(postId, replace, shown)
        if (done && replace) scheduler.requestAnalysis(manual = true)
        return done
    }

    /** "Neue Vorschläge": andere Auswahl, neue Captions – sofort. Gelöschte Posts zählen nicht mehr. */
    suspend fun newSuggestions(eventId: Long) {
        database.postDao().clearRemoved(eventId)
        database.eventDao().bumpSeed(eventId)
        replan()
    }

    /**
     * Post als gepostet markieren (oder zurücknehmen). Seine Fotos werden
     * danach nicht mehr vorgeschlagen → übrige Vorschläge neu bauen.
     */
    suspend fun setPosted(postId: Long, posted: Boolean) {
        database.postDao().setStatus(
            postId,
            if (posted) PostStatus.POSTED else PostStatus.SUGGESTED,
            if (posted) System.currentTimeMillis() else null,
        )
        replan()
    }

    /**
     * Korrektur am Foto: Dieses Gesicht bist du – oder nicht. Fotos mit dir zählen
     * mehr, deshalb werden offene Vorschläge danach neu gebaut.
     * @return Anzahl anderer Fotos, bei denen sich dadurch etwas geändert hat
     */
    suspend fun markFace(faceId: Long, isMe: Boolean): Int {
        val others = analysisRepository.markFace(faceId, isMe)
        replanQuietly()
        return others
    }

    /** "Ich bin drauf", obwohl kein Gesicht zu erkennen ist (oder zurücknehmen). */
    suspend fun markWithoutFace(photoId: Long, onPhoto: Boolean) {
        analysisRepository.markWithoutFace(photoId, onPhoto)
        replanQuietly()
    }

    /** Neu bauen, aber die KI nicht sofort anwerfen: Meist folgen gleich weitere Korrekturen. */
    private suspend fun replanQuietly() {
        planner.planAll()
        scheduler.requestAnalysis(manual = false)
    }

    suspend fun chooseCaption(postId: Long, index: Int) = database.postDao().chooseCaption(postId, index)

    /**
     * Auf TikTok gepostet (oder zurücknehmen). Der Post bleibt danach erhalten,
     * seine Fotos werden nicht mehr anderweitig vorgeschlagen.
     */
    suspend fun setTikTokPosted(postId: Long, posted: Boolean) {
        database.postDao().setTikTokPosted(postId, if (posted) System.currentTimeMillis() else null)
        replan()
    }

    /** TikTok-Texte eines Posts neu schreiben lassen. */
    suspend fun rewriteTikTokTexts(postId: Long) {
        database.postDao().clearTikTokTexts(postId)
        database.postDao().requestTikTokTexts(postId)
        scheduler.requestAnalysis(manual = true)
    }

    /** Texte eines Posts neu schreiben lassen. */
    suspend fun rewriteCaptions(postId: Long) {
        database.postDao().clearCaptions(postId)
        database.postDao().requestCaptions(postId)
        scheduler.requestAnalysis(manual = true)
    }

    /** Vorschläge sofort neu bauen (schnell), Texte schreibt der Hintergrund-Job. */
    suspend fun replan() {
        planner.planAll()
        scheduler.requestAnalysis(manual = true)
    }

    /** App kommt in den Vordergrund → Überwachung sicherstellen und kurz nachsehen. */
    suspend fun onAppForeground() {
        folderRepository.migrateLegacyFolder()
        if (database.eventDao().count() == 0) return
        // Nach einem Update mit verbesserter Analyse: alte Ergebnisse neu einreihen.
        // Der anschließende Scan plant dann die Analyse ein.
        analysisRepository.requeueOutdated()
        if (analysisRepository.retryFailedAiAfterUpdate() > 0) scheduler.requestAnalysis(manual = false)
        if (analysisRepository.refreshIdentityAfterUpdate()) planner.planAll()
        scheduler.ensureBackgroundWatching()
        scheduler.requestScan()
    }

    suspend fun rescan() = scheduler.requestScan()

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
