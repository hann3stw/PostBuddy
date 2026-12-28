package app.postbuddy.domain

import androidx.room.withTransaction
import app.postbuddy.data.db.Platform
import app.postbuddy.data.db.PostBuddyDatabase
import app.postbuddy.data.db.PostEntity
import app.postbuddy.data.db.PostPhotoEntity
import app.postbuddy.data.db.PostStatus
import app.postbuddy.learning.FeedbackSource
import app.postbuddy.learning.LearningRepository
import app.postbuddy.posts.PostPlanner
import app.postbuddy.posts.PostRules
import app.postbuddy.posts.SmartCrop
import app.postbuddy.posts.TikTokFrame
import app.postbuddy.work.WorkScheduler

/**
 * Änderungen an einem Post im Editor: Reihenfolge, Fotos tauschen,
 * hinzufügen, entfernen, Zuschnitt. Ein geänderter Post wird als
 * "bearbeitet" markiert und beim Neubau der Vorschläge nicht überschrieben.
 * Was veröffentlicht ist, ändert sich nicht mehr (siehe [PostEntity.photosFixed]).
 */
class PostEditor(
    private val database: PostBuddyDatabase,
    private val planner: PostPlanner,
    private val scheduler: WorkScheduler,
    private val learning: LearningRepository,
) {
    private val postDao get() = database.postDao()

    /**
     * Eigener Post aus ausgewählten Fotos, in dieser Reihenfolge und ohne
     * Texte. Die Vorschläge der KI bleiben davon unberührt.
     */
    suspend fun create(eventId: Long, photoIds: List<Long>): Long? {
        val ids = photoIds.distinct().take(PostRules.INSTAGRAM_MAX_PHOTOS)
        val event = database.eventDao().get(eventId) ?: return null
        if (ids.isEmpty()) return null
        return database.withTransaction {
            planner.insertPost(
                PostEntity(
                    eventId = eventId,
                    platform = Platform.INSTAGRAM,
                    slot = 0,
                    variant = 0,
                    createdAt = System.currentTimeMillis(),
                    signature = planner.textSignature(event.name, ids),
                    edited = true,
                    own = true,
                ),
                ids,
            )
        }
    }

    /**
     * Gelernt (Etappe 6). Eigene Posts zählen erst, wenn du sie postest: Sonst
     * würde jede Änderung daran die Vorschläge der KI neu mischen.
     */
    private suspend fun learn(postId: Long, photoId: Long, source: FeedbackSource) {
        if (postDao.get(postId)?.own != true) learning.record(photoId, source)
    }

    /**
     * Neue Reihenfolge (Foto-IDs); Zuschnitte wandern mit. Sie gilt für beide
     * Plattformen – außer eine ist schon gepostet: Dann behält diese ihre.
     */
    suspend fun reorder(postId: Long, photoIds: List<Long>, platform: Platform): Boolean {
        val published = postDao.get(postId)?.photosFixed == true
        return edit(postId, { !it.postedOn(platform) }) { photos ->
            // Sicherheitsnetz: nichts verlieren, falls die Liste nicht passt.
            val order = photoIds.filter { id -> photos.any { it.photoId == id } }
                .let { known -> known + photos.map { it.photoId }.filter { it !in known } }
            if (published && platform == Platform.TIKTOK) {
                photos.map { it.copy(ttPosition = order.indexOf(it.photoId)) }
            } else {
                photos.sortedBy { order.indexOf(it.photoId) }
                    .map { it.copy(ttPosition = if (published) it.ttPosition ?: it.position else null) }
            }
        }
    }

    suspend fun swap(postId: Long, position: Int, newPhotoId: Long) {
        val crop = planner.autoCrop(newPhotoId)
        var oldPhotoId: Long? = null
        val changed = edit(postId, { !it.photosFixed }) { photos ->
            if (photos.any { it.photoId == newPhotoId }) return@edit photos
            photos.map {
                if (it.position == position) {
                    oldPhotoId = it.photoId
                    // Neues Foto: eigener TikTok-Ausschnitt gilt nicht mehr.
                    it.copy(photoId = newPhotoId, ttLeft = null, ttTop = null, ttRight = null, ttBottom = null).withCrop(crop)
                } else {
                    it
                }
            }
        }
        if (changed) {
            // Das gewählte Foto bevorzugt, das ersetzte weniger.
            learn(postId, newPhotoId, FeedbackSource.SWAPPED_IN)
            oldPhotoId?.let { learn(postId, it, FeedbackSource.SWAPPED_OUT) }
        }
    }

    suspend fun add(postId: Long, photoId: Long) {
        val crop = planner.autoCrop(photoId)
        val changed = edit(postId, { !it.photosFixed }) { photos ->
            if (photos.any { it.photoId == photoId }) photos else photos + PostPhotoEntity(
                postId, 0, photoId, 0f, 0f, 1f, 1f,
                ttPosition = photos.mapNotNull { it.ttPosition }.maxOrNull()?.plus(1), // ans Ende
            ).withCrop(crop)
        }
        if (changed) learn(postId, photoId, FeedbackSource.ADDED)
    }

    suspend fun remove(postId: Long, position: Int) {
        var removed: Long? = null
        val changed = edit(postId, { !it.photosFixed }) { photos ->
            if (photos.size <= 1) {
                photos
            } else {
                removed = photos.firstOrNull { it.position == position }?.photoId
                photos.filter { it.position != position }
            }
        }
        if (changed) removed?.let { learn(postId, it, FeedbackSource.REMOVED) }
    }

    suspend fun setCrop(postId: Long, position: Int, crop: SmartCrop.Rect): Boolean {
        // Der automatische TikTok-Ausschnitt folgt dem von Instagram. Ist die
        // TikTok-Version schon gepostet, bleibt er so, wie er veröffentlicht wurde.
        val published = if (postDao.get(postId)?.postedOnTikTok == true) {
            planner.tiktokFrames(postDao.photosOf(postId)).getOrNull(position)
        } else {
            null
        }
        return edit(postId, { !it.postedOn(Platform.INSTAGRAM) }) { photos ->
            photos.map { p ->
                when {
                    p.position != position -> p
                    published != null -> p.withTikTokCrop(published).withCrop(crop)
                    else -> p.withCrop(crop)
                }
            }
        }
    }

    suspend fun autoCrop(photoId: Long): SmartCrop.Rect = planner.autoCrop(photoId)

    /** Eigener 9:16-Ausschnitt für TikTok; null = wieder automatisch. */
    suspend fun setTikTokCrop(postId: Long, position: Int, crop: SmartCrop.Rect?) =
        edit(postId, { !it.postedOn(Platform.TIKTOK) }) { photos ->
            photos.map { if (it.position == position) it.withTikTokCrop(crop) else it }
        }

    /** Automatischer 9:16-Ausschnitt eines Post-Bilds. */
    suspend fun autoTikTokCrop(postId: Long, position: Int): SmartCrop.Rect {
        val item = postDao.photosOf(postId).firstOrNull { it.position == position } ?: return SmartCrop.Rect(0f, 0f, 1f, 1f)
        return planner.autoTikTokCrop(item)
    }

    /**
     * Editor verlassen: Hat sich die Foto-Auswahl geändert, werden die Texte
     * neu geschrieben (deine eigenen bleiben). Die übrigen Vorschläge werden
     * ohne die Fotos dieses Posts neu gebaut.
     */
    suspend fun finish(postId: Long, photosBefore: Set<Long>) {
        val post = postDao.get(postId) ?: return
        if (!post.edited) return
        val now = postDao.rawPhotos(postId).map { it.photoId }
        if (now.toSet() != photosBefore) {
            postDao.clearCaptions(postId)
            if (!post.postedOnTikTok && post.tiktokEditedAt == null) postDao.clearTikTokTexts(postId)
        }
        val eventName = database.eventDao().get(post.eventId)?.name.orEmpty()
        postDao.setSignature(postId, planner.textSignature(eventName, now))
        planner.planAll()
        // Eigener Post ohne KI-Texte: nichts zu tun für die KI.
        if (!post.own || post.captionsRequested || post.tiktokRequested) scheduler.requestAnalysis(manual = true)
    }

    /** Bearbeitung verwerfen: Der Post wird wieder ein normaler Vorschlag und neu gebaut. */
    suspend fun discard(postId: Long) {
        postDao.setEdited(postId, false)
        planner.planAll()
        scheduler.requestAnalysis(manual = true)
    }

    /**
     * @param allowed darf der Post in seinem jetzigen Zustand so geändert werden?
     * @return true, wenn sich etwas geändert hat
     */
    private suspend fun edit(
        postId: Long,
        allowed: (PostEntity) -> Boolean,
        change: (List<PostPhotoEntity>) -> List<PostPhotoEntity>,
    ): Boolean =
        database.withTransaction {
            if (postDao.get(postId)?.let(allowed) != true) return@withTransaction false
            val photos = postDao.rawPhotos(postId)
            val changed = change(photos).mapIndexed { i, p -> p.copy(postId = postId, position = i) }
            if (changed == photos) return@withTransaction false
            postDao.replacePhotos(postId, changed)
            postDao.setEdited(postId, true)
            true
        }

    // --- Eigene Texte (Etappe 6) ------------------------------------------------

    /** Eigene Instagram-Caption; der Post bleibt danach erhalten. */
    suspend fun setCustomCaption(postId: Long, text: String) {
        val t = text.trim()
        if (t.isEmpty()) {
            postDao.clearCustomCaption(postId)
        } else {
            keep(postId) { postDao.setCustomCaption(postId, t, System.currentTimeMillis()) }
        }
    }

    /** Eigene Hashtags (Instagram), Eingabe mit oder ohne #. */
    suspend fun setHashtags(postId: Long, raw: String) {
        keep(postId) { postDao.setHashtags(postId, cleanTags(raw), System.currentTimeMillis()) }
    }

    /** Eigene TikTok-Texte; der Post bleibt danach erhalten. */
    suspend fun setTikTokTexts(postId: Long, title: String, description: String, hashtags: String) {
        keep(postId) {
            postDao.setTikTokTextsEdited(
                postId,
                TikTokFrame.shortenTitle(title),
                description.trim(),
                cleanTags(hashtags),
                System.currentTimeMillis(),
            )
        }
    }

    /**
     * Texte speichern und den Post behalten. War er bisher ein Vorschlag, werden
     * die übrigen ohne seine Fotos neu gebaut – sonst blieben seine Alternativen
     * mit denselben Fotos stehen.
     */
    private suspend fun keep(postId: Long, save: suspend () -> Unit) {
        val post = postDao.get(postId) ?: return
        save()
        postDao.setEdited(postId, true)
        if (post.status == PostStatus.SUGGESTED && !post.kept) {
            planner.planAll()
            scheduler.requestAnalysis(manual = true)
        }
    }

    private fun cleanTags(raw: String): String = raw
        .split(' ', ',', '\n')
        .map { it.trim().removePrefix("#").filter { c -> c.isLetterOrDigit() || c == '_' } }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .take(MAX_OWN_HASHTAGS)
        .joinToString(" ")

    private companion object {
        /** Eigene Hashtags: Instagram erlaubt höchstens so viele. */
        const val MAX_OWN_HASHTAGS = PostRules.INSTAGRAM_MAX_HASHTAGS
    }

    private fun PostPhotoEntity.withTikTokCrop(r: SmartCrop.Rect?) =
        copy(ttLeft = r?.left, ttTop = r?.top, ttRight = r?.right, ttBottom = r?.bottom)

    private fun PostPhotoEntity.withCrop(r: SmartCrop.Rect) =
        copy(cropLeft = r.left, cropTop = r.top, cropRight = r.right, cropBottom = r.bottom)
}
