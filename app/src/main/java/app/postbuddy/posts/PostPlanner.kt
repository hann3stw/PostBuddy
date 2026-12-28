package app.postbuddy.posts

import android.util.Log
import androidx.room.withTransaction
import app.postbuddy.ai.AiParseException
import app.postbuddy.ai.AiScoring
import app.postbuddy.ai.AiService
import app.postbuddy.analysis.AnalysisRepository
import app.postbuddy.analysis.EmbeddingCodec
import app.postbuddy.ai.CaptionLanguage
import app.postbuddy.analysis.PhotoAnalyzer
import app.postbuddy.analysis.SubjectFinder
import app.postbuddy.place.PhotoMoment
import app.postbuddy.data.db.EventEntity
import app.postbuddy.data.db.EventPhotoRow
import app.postbuddy.data.db.PostPhotoWithPhoto
import app.postbuddy.data.db.FaceBoxRow
import app.postbuddy.data.db.Platform
import app.postbuddy.data.db.PlanRow
import app.postbuddy.data.db.PostEntity
import app.postbuddy.data.db.PostStatus
import app.postbuddy.data.db.RemovedPostEntity
import app.postbuddy.data.db.PostPhotoEntity
import app.postbuddy.data.db.PostBuddyDatabase
import app.postbuddy.data.settings.SettingsRepository
import app.postbuddy.learning.LearningRepository
import app.postbuddy.learning.TasteModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Baut die Post-Vorschläge der Ereignisse und lässt ihre Texte schreiben.
 *
 * - Sobald ein Ereignis technisch analysiert ist, gibt es vorläufige
 *   Vorschläge (ohne Texte). Sie bleiben stehen, bis die KI alle Fotos
 *   bewertet hat, und werden dann einmal durch die endgültigen ersetzt.
 * - Neu gebaut wird nur, wenn sich die Grundlage geändert hat (neue Fotos,
 *   neue Bewertungen, "Das bin ich", "Neue Vorschläge"). Captions bleiben
 *   erhalten, wenn ein Post gleich bleibt.
 * - Gepostete Posts bleiben unangetastet; ihre Fotos werden nicht erneut
 *   vorgeschlagen.
 * - Gelöschte Posts kommen nicht wieder. Löschen ändert die übrigen
 *   Vorschläge nicht.
 */
class PostPlanner(
    private val database: PostBuddyDatabase,
    private val settings: SettingsRepository,
    private val analysis: AnalysisRepository,
    private val ai: AiService,
    private val rules: PostRulesStore,
    private val learning: LearningRepository,
) {
    private val postDao get() = database.postDao()
    private val eventDao get() = database.eventDao()
    /** Worker und Oberfläche können gleichzeitig planen wollen. */
    private val lock = Mutex()

    /** Alle fertig analysierten Ereignisse planen. @return Anzahl neu geplanter Ereignisse */
    suspend fun planAll(platform: Platform = Platform.INSTAGRAM): Int = lock.withLock {
        withContext(Dispatchers.Default) { planAllLocked(platform) }
    }

    private suspend fun planAllLocked(platform: Platform): Int {
        val s = settings.current()
        val aiPending = aiPending()
        // Sprache geändert → Texte der offenen Vorschläge neu schreiben lassen.
        postDao.clearCaptionsNotIn(s.captionLanguage.code)
        postDao.clearTikTokTextsNotIn(s.captionLanguage.code)
        val taste = learning.taste()
        var planned = 0
        for (event in eventDao.all()) {
            if (analysis.countPendingForEvent(event.id) > 0) continue
            val rows = postDao.planRows(event.id, platform)
            val provisional = rows.any { it.photoId in aiPending }
            // Fertige Vorschläge bleiben, bis alle Fotos neu bewertet sind.
            if (provisional && event.planSignature != null && !event.provisional) continue
            if (plan(event, rows, platform, taste, provisional)) planned++
        }
        return planned
    }

    /** Fotos, die die KI noch bewertet (leer ohne KI-Modell). */
    private suspend fun aiPending(): Set<Long> =
        if (settings.current().aiEnabled && ai.store.isInstalled()) analysis.aiSelection().pending.toSet() else emptySet()

    private suspend fun plan(
        event: EventEntity,
        rows: List<PlanRow>,
        platform: Platform,
        taste: TasteModel,
        provisional: Boolean,
    ): Boolean {
        val pool = rows.pool()
        val signature = signature(event, rows, taste, provisional)
        if (signature == event.planSignature) return false

        val candidates = pool.map { it.toCandidate(taste) }
        val eventRules = event.rules(rules.current())
        val removed = removed(event.id)
        val quota = PostBuilder.quota(event.maxPosts, eventRules.maxPosts, postDao.countKept(event.id, platform), removed)
        val planned = PostBuilder.plan(candidates, event.planSeed, eventRules, quota.build, removed, quota.limit)
        val faces = postDao.faceBoxes(planned.flatMap { it.photoIds }.distinct()).groupBy { it.photoId }
        val rowById = pool.associateBy { it.photoId }
        val now = System.currentTimeMillis()

        database.withTransaction {
            // Fertige Captions gleich gebliebener Posts weiterverwenden.
            val oldPosts = postDao.suggested(event.id, platform)
            val oldTexts = oldPosts.filter { it.hasCaptions }.associateBy { it.signature }
            val oldTikTok = oldPosts.filter { it.hasTikTokTexts }.associateBy { it.signature }
            postDao.deleteSuggested(event.id, platform)
            for (p in planned) {
                val sig = textSignature(event.name, p.photoIds)
                val old = oldTexts[sig]
                val oldTt = oldTikTok[sig]
                val id = postDao.insertPost(
                    PostEntity(
                        eventId = event.id,
                        platform = platform,
                        slot = p.slot,
                        variant = p.variant,
                        createdAt = now,
                        signature = sig,
                        captionShort = old?.captionShort,
                        captionStory = old?.captionStory,
                        captionFunny = old?.captionFunny,
                        hashtags = old?.hashtags,
                        music = old?.music,
                        captionLanguage = old?.captionLanguage,
                        chosenCaption = old?.chosenCaption ?: 0,
                        tiktokTitle = oldTt?.tiktokTitle,
                        tiktokDescription = oldTt?.tiktokDescription,
                        tiktokHashtags = oldTt?.tiktokHashtags,
                        tiktokLanguage = oldTt?.tiktokLanguage,
                    ),
                )
                postDao.insertPhotos(
                    p.photoIds.mapIndexed { i, photoId ->
                        val row = rowById.getValue(photoId)
                        val crop = SmartCrop.crop(
                            row.width, row.height, PostRules.ASPECT,
                            faceRects(row.width, row.height, faces[photoId].orEmpty()),
                            SubjectFinder.decode(row.subjects),
                        )
                        PostPhotoEntity(id, i, photoId, crop.left, crop.top, crop.right, crop.bottom)
                    },
                )
            }
            eventDao.setPlanned(event.id, signature, provisional)
        }
        Log.i(TAG, "Ereignis ${event.id}: ${planned.size} Vorschläge${if (provisional) " (vorläufig)" else ""}")
        return true
    }

    private suspend fun removed(eventId: Long): List<PostBuilder.Removed> = postDao.removed(eventId).map { r ->
        PostBuilder.Removed(r.photoIds.split(',').mapNotNull { it.toLongOrNull() }.toSet(), r.replaced, r.wasKept)
    }

    // --- Löschen --------------------------------------------------------------------

    /**
     * Der Post, den man gerade sieht. Wurden die Vorschläge inzwischen neu gebaut,
     * hat derselbe Vorschlag (gleiche Fotos) eine neue Nummer.
     */
    private suspend fun find(postId: Long, shown: PostEntity?): PostEntity? = postDao.get(postId)
        ?: shown?.let { s -> postDao.suggested(s.eventId, s.platform).firstOrNull { !it.own && it.signature == s.signature } }

    /** Lässt sich der Post durch einen neuen Vorschlag ersetzen (genug andere gute Fotos)? */
    suspend fun canReplace(postId: Long, shown: PostEntity? = null): Boolean = lock.withLock {
        withContext(Dispatchers.Default) {
            val post = find(postId, shown)
            val event = post?.let { eventDao.get(it.eventId) }
            event != null && findReplacement(event, post, learning.taste()) != null
        }
    }

    /**
     * Löscht einen Post – einen Vorschlag samt seinen Alternativen. Die
     * übrigen Vorschläge bleiben genau so, wie sie sind.
     * @param replace einen neuen Vorschlag an seine Stelle setzen
     * @param shown der Post, wie er angezeigt wurde (siehe [find])
     * @return false, wenn es dafür nicht genug Fotos gibt (dann bleibt alles, wie es ist)
     */
    suspend fun delete(postId: Long, replace: Boolean, shown: PostEntity? = null): Boolean = lock.withLock {
        withContext(Dispatchers.Default) {
            val post = find(postId, shown) ?: return@withContext true
            val event = eventDao.get(post.eventId) ?: return@withContext true
            val upToDate = currentSignature(event, post.platform) == event.planSignature
            val taste = learning.taste()
            val replacement = if (replace) findReplacement(event, post, taste) ?: return@withContext false else null
            val isSuggestion = post.isPlainSuggestion

            database.withTransaction {
                val doomed = withAlternatives(post)
                val photoIds = doomed.flatMap { d -> postDao.rawPhotos(d.id).map { it.photoId } }.distinct()
                doomed.forEach { postDao.delete(it.id) }
                if (!post.own) {
                    postDao.insertRemoved(
                        RemovedPostEntity(
                            eventId = event.id,
                            photoIds = photoIds.joinToString(","),
                            wasKept = !isSuggestion,
                            replaced = replacement != null,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
                if (replacement != null) {
                    val slot = if (isSuggestion) post.slot else nextSlot(event.id, post.platform)
                    insertPost(
                        PostEntity(
                            eventId = event.id,
                            platform = post.platform,
                            slot = slot,
                            variant = 0,
                            createdAt = System.currentTimeMillis(),
                            signature = textSignature(event.name, replacement),
                        ),
                        replacement,
                    )
                } else if (isSuggestion) {
                    postDao.closeSlot(event.id, post.platform, post.slot)
                }
            }
            // Wieder freie Fotos sind kein Grund, die übrigen Vorschläge neu zu bauen.
            if (upToDate) eventDao.setPlanSignature(event.id, currentSignature(event, post.platform))
            Log.i(TAG, "Post $postId gelöscht${if (replacement != null) " und ersetzt" else ""}")
            true
        }
    }

    /** Speichert einen Post mit automatisch zugeschnittenen Fotos (in einer Transaktion aufrufen). */
    suspend fun insertPost(post: PostEntity, photoIds: List<Long>): Long {
        val id = postDao.insertPost(post)
        postDao.insertPhotos(
            photoIds.mapIndexed { i, photoId ->
                val c = autoCrop(photoId)
                PostPhotoEntity(id, i, photoId, c.left, c.top, c.right, c.bottom)
            },
        )
        return id
    }

    private suspend fun findReplacement(event: EventEntity, post: PostEntity, taste: TasteModel): List<Long>? {
        if (post.own || post.status == PostStatus.POSTED || post.postedOnTikTok) return null
        val candidates = postDao.planRows(event.id, post.platform).pool().map { it.toCandidate(taste) }
        val doomed = withAlternatives(post)
        val rejected = removed(event.id).flatMap { it.photoIds } + doomed.flatMap { d -> postDao.rawPhotos(d.id).map { it.photoId } }
        val doomedIds = doomed.map { it.id }.toSet()
        val others = postDao.suggested(event.id, post.platform).filter { !it.kept && it.id !in doomedIds }
        val photos = others.associateWith { o -> postDao.rawPhotos(o.id).map { it.photoId } }
        // Am liebsten Fotos, die auch in keiner Alternative stecken.
        val inAny = photos.values.flatten().toSet()
        val inMain = photos.filterKeys { it.variant == 0 }.values.flatten().toSet()
        val eventRules = event.rules(rules.current())
        return PostBuilder.replacement(candidates, inAny, rejected.toSet(), event.planSeed, eventRules)
            ?: PostBuilder.replacement(candidates, inMain, rejected.toSet(), event.planSeed, eventRules)
    }

    private val PostEntity.isPlainSuggestion get() = status == PostStatus.SUGGESTED && !kept

    private suspend fun withAlternatives(post: PostEntity): List<PostEntity> =
        if (post.isPlainSuggestion) postDao.slotPosts(post.eventId, post.platform, post.slot) else listOf(post)

    private suspend fun nextSlot(eventId: Long, platform: Platform): Int =
        postDao.suggested(eventId, platform).filter { !it.kept }.maxOfOrNull { it.slot + 1 } ?: 0

    /**
     * Schreibt die Texte eines Posts mit dem Sprachmodell (muss in einer
     * offenen [AiService.Session] laufen, die der Aufrufer hält).
     */
    suspend fun writeCaptions(session: AiService.Session, post: PostEntity) {
        if (postDao.get(post.id) == null) return // inzwischen gelöscht
        val language = settings.current().captionLanguage
        val (infos, moment) = photoInfos(post.id, language)
        if (infos.isEmpty()) {
            postDao.setCaptionError(post.id, "Keine Fotos")
            return
        }
        val eventName = eventDao.get(post.eventId)?.name.orEmpty()
        val r = rules.current()
        val style = learning.instagramStyle(excludePostId = post.id)
        val prompt = PostPrompt.user(eventName, infos, language, r, style, moment)
        val texts = try {
            PostPrompt.parse(session.generateText(PostPrompt.SYSTEM, prompt, PostPrompt.SCHEMA), r.maxHashtags)
        } catch (e: AiParseException) {
            // Wie bei der Bildbewertung: ohne erzwungenes Schema noch einmal.
            Log.w(TAG, "Post-Texte unlesbar, zweiter Versuch ohne Schema: ${e.message}")
            PostPrompt.parse(session.generateText(PostPrompt.SYSTEM, prompt, PostPrompt.SCHEMA, noSchema = true), r.maxHashtags)
        }
        postDao.setCaptions(
            post.id, texts.short, texts.story, texts.funny, texts.hashtags.joinToString(" "), texts.music, language.code,
        )
        // Meistgewählte Caption-Art vorauswählen (eine eigene Fassung bleibt gewählt).
        val preferred = style.preferredKind
        if (preferred != null && post.chosenCaption == 0) postDao.chooseCaption(post.id, preferred)
    }

    suspend fun postsWithoutCaptions(): List<PostEntity> = postDao.withoutCaptions()

    /** Titel, Beschreibung und Hashtags der TikTok-Version (in offener Session). */
    suspend fun writeTikTokTexts(session: AiService.Session, post: PostEntity) {
        if (postDao.get(post.id) == null) return // inzwischen gelöscht
        val language = settings.current().captionLanguage
        val (infos, moment) = photoInfos(post.id, language)
        if (infos.isEmpty()) {
            postDao.setTikTokError(post.id, "Keine Fotos")
            return
        }
        val eventName = eventDao.get(post.eventId)?.name.orEmpty()
        val r = rules.current()
        val prompt = TikTokPrompt.user(eventName, infos, language, r, learning.tiktokStyle(excludePostId = post.id), moment)
        val texts = try {
            TikTokPrompt.parse(session.generateText(TikTokPrompt.SYSTEM, prompt, TikTokPrompt.SCHEMA), r.maxHashtags)
        } catch (e: AiParseException) {
            Log.w(TAG, "TikTok-Texte unlesbar, zweiter Versuch ohne Schema: ${e.message}")
            TikTokPrompt.parse(session.generateText(TikTokPrompt.SYSTEM, prompt, TikTokPrompt.SCHEMA, noSchema = true), r.maxHashtags)
        }
        postDao.setTikTokTexts(post.id, texts.title, texts.description, texts.hashtags.joinToString(" "), language.code)
    }

    suspend fun postsWithoutTikTokTexts(): List<PostEntity> = postDao.withoutTikTokTexts()

    suspend fun markTikTokFailed(post: PostEntity, error: Throwable) =
        postDao.setTikTokError(post.id, "${error::class.simpleName}: ${error.message}".take(300))

    /** Die Bilder eines Posts, wie das Sprachmodell sie sieht, dazu Datum und Orte. */
    private suspend fun photoInfos(postId: Long, language: CaptionLanguage): Pair<List<PostPhotoInfo>, String> {
        val photos = postDao.photosOf(postId)
        val ids = photos.map { it.photo.id }
        val ai = analysis.aiFor(ids).associateBy { it.photoId }
        val meta = database.photoMetaDao().forPhotos(ids).associateBy { it.photoId }
        val usePlace = settings.current().usePlace
        val moments = ids.map { id ->
            val m = meta[id]
            PhotoMoment(PhotoMoment.parse(m?.takenLocal), m?.toPlace()?.takeIf { usePlace })
        }
        val names = Locale.forLanguageTag(language.code)
        val perPhoto = PhotoMoment.perPhoto(moments, names)
        val infos = ids.mapIndexed { i, id ->
            // Aus Serien bewertet die KI nur ein Bild; seine Notizen passen auch zu den fast gleichen.
            val a = ai[id]?.takeIf { it.ok } ?: database.analysisDao().aiOfSeries(id)
            PostPhotoInfo(
                subject = a?.subject.orEmpty(),
                tags = a?.tags?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
                note = a?.let { it.details.ifBlank { it.caption } }.orEmpty(),
                moment = perPhoto[i],
            )
        }
        return infos to PhotoMoment.summary(moments, names)
    }

    /**
     * 9:16-Ausschnitt jedes Bilds (in Post-Reihenfolge) für Vorschau und
     * Export: der eigene TikTok-Ausschnitt oder der automatische.
     */
    suspend fun tiktokFrames(photos: List<PostPhotoWithPhoto>): List<SmartCrop.Rect> {
        val sorted = photos.sortedBy { it.position }
        val faces = postDao.faceBoxes(sorted.map { it.photo.id }.distinct()).groupBy { it.photoId }
        return sorted.map { p ->
            p.tiktokCrop() ?: autoTikTok(p, faces[p.photo.id].orEmpty())
        }
    }

    /** Automatischer 9:16-Ausschnitt eines Post-Bilds (aus seinem Instagram-Ausschnitt). */
    suspend fun autoTikTokCrop(item: PostPhotoWithPhoto): SmartCrop.Rect =
        autoTikTok(item, postDao.faceBoxes(listOf(item.photo.id)))

    private suspend fun autoTikTok(p: PostPhotoWithPhoto, boxes: List<FaceBoxRow>): SmartCrop.Rect {
        val size = postDao.photoFrame(p.photo.id) ?: return SmartCrop.Rect(0f, 0f, 1f, 1f)
        return TikTokFrame.layout(
            size.width,
            size.height,
            SmartCrop.Rect(p.cropLeft, p.cropTop, p.cropRight, p.cropBottom),
            faceRects(size.width, size.height, boxes),
            SubjectFinder.decode(size.subjects),
        )
    }

    private fun PostPhotoWithPhoto.tiktokCrop(): SmartCrop.Rect? {
        val l = ttLeft ?: return null
        val t = ttTop ?: return null
        val r = ttRight ?: return null
        val b = ttBottom ?: return null
        return SmartCrop.Rect(l, t, r, b)
    }

    suspend fun markCaptionFailed(post: PostEntity, error: Throwable) =
        postDao.setCaptionError(post.id, "${error::class.simpleName}: ${error.message}".take(300))

    // --- Hilfen -----------------------------------------------------------------

    /** Fotos, aus denen Vorschläge entstehen dürfen. */
    private fun List<PlanRow>.pool() = filter { it.isGroupBest && !it.posted }

    private suspend fun currentSignature(event: EventEntity, platform: Platform): String {
        val rows = postDao.planRows(event.id, platform)
        val aiPending = aiPending()
        return signature(event, rows, learning.taste(), provisional = rows.any { it.photoId in aiPending })
    }

    /** Ändert sich etwas davon, werden die Vorschläge neu gebaut. */
    private fun signature(event: EventEntity, rows: List<PlanRow>, taste: TasteModel, provisional: Boolean): String {
        if (provisional) return provisionalSignature(event, rows)
        val pool = rows.pool()
        val parts = pool.sortedBy { it.photoId }.joinToString(";") {
            "${it.photoId}:${(it.finalScore * 100).roundToInt()}:${it.hook?.roundToInt() ?: -1}:${if (it.hasMe) 1 else 0}"
        }
        return "v${PostRules.VERSION}|t${taste.version}|${event.maxPosts}|${event.rules(rules.current()).hashCode()}|${event.planSeed}|${event.name}|${parts.hashCode()}|${pool.size}"
    }

    /** Hängt nicht von den Noten ab: Vorläufige Vorschläge sollen nicht mit jedem bewerteten Foto springen. */
    private fun provisionalSignature(event: EventEntity, rows: List<PlanRow>): String {
        val ids = rows.filter { !it.posted }.map { it.photoId }.sorted()
        return "vorläufig|v${PostRules.VERSION}|${event.maxPosts}|${event.rules(rules.current()).hashCode()}|${event.planSeed}|${ids.hashCode()}|${ids.size}"
    }

    /**
     * Erkennt gleich gebliebene Posts wieder, damit ihre Texte erhalten
     * bleiben. Nach dem Umbenennen des Ereignisses oder mit einer neuen
     * Prompt-Version werden sie neu geschrieben.
     */
    fun textSignature(eventName: String, photoIds: List<Long>) =
        "t${PostPrompt.VERSION}:${eventName.hashCode()}:" + photoIds.joinToString(",")

    private fun PlanRow.toCandidate(taste: TasteModel): PostBuilder.Candidate {
        val vector = EmbeddingCodec.decode(embedding)
        // Persönlicher Geschmack (Etappe 6) verschiebt ähnlich gute Fotos.
        val rank = AiScoring.rankScore(finalScore, hasMe) + taste.boost(vector, excludePhotoId = photoId)
        return PostBuilder.Candidate(
            photoId = photoId,
            score = rank,
            hook = hook?.let { it / 10f } ?: rank,
            aesthetic = aesthetic?.let { it / 10f } ?: rank,
            embedding = vector,
            color = floatArrayOf(meanR / 255f, meanG / 255f, meanB / 255f, meanSaturation),
            capturedAt = capturedAt,
        )
    }

    /**
     * Post-Check für einen Post: [rows] sind die analysierten Fotos des
     * Ereignisses (für Hook, Embedding, Farbe und Größe).
     */
    suspend fun check(
        post: PostEntity,
        photos: List<PostPhotoWithPhoto>,
        rows: Map<Long, EventPhotoRow>,
    ): List<PostCheck.Item> {
        val faces = postDao.faceBoxes(photos.map { it.photo.id }).groupBy { it.photoId }
        val checkPhotos = photos.sortedBy { it.position }.mapNotNull { p ->
            val row = rows[p.photo.id] ?: return@mapNotNull null
            PostCheck.Photo(
                hook = row.hook,
                embedding = EmbeddingCodec.decode(row.embedding),
                color = floatArrayOf(row.meanR / 255f, row.meanG / 255f, row.meanB / 255f, row.meanSaturation),
                crop = SmartCrop.Rect(p.cropLeft, p.cropTop, p.cropRight, p.cropBottom),
                faces = faceRects(row.width, row.height, faces[p.photo.id].orEmpty()),
                widthPx = row.width,
            )
        }
        val caption = post.chosenCaptionText?.takeIf { post.hasCaptions || post.captionCustom != null }
        val tags = post.hashtags?.split(' ')?.filter { it.isNotBlank() }?.takeIf { post.hasCaptions }
        val eventRules = eventDao.get(post.eventId)?.rules(rules.current()) ?: rules.current()
        return PostCheck.check(checkPhotos, caption, tags, eventRules)
    }

    /** Automatischer 4:5-Zuschnitt eines Fotos (wie bei den Vorschlägen). */
    suspend fun autoCrop(photoId: Long): SmartCrop.Rect {
        val size = postDao.photoFrame(photoId) ?: return SmartCrop.Rect(0f, 0f, 1f, 1f)
        return SmartCrop.crop(
            size.width, size.height, PostRules.ASPECT,
            faces(photoId, size.width, size.height),
            SubjectFinder.decode(size.subjects),
        )
    }

    /** Gesichter eines Fotos normiert 0..1 (für Zuschnitt und Post-Check). */
    suspend fun faces(photoId: Long, width: Int, height: Int): List<SmartCrop.Rect> =
        faceRects(width, height, postDao.faceBoxes(listOf(photoId)))

    /** Gesichter vom Analysebild (lange Seite ≈1024 px) auf 0..1 umrechnen. */
    fun faceRects(width: Int, height: Int, boxes: List<FaceBoxRow>): List<SmartCrop.Rect> {
        if (width <= 0 || height <= 0) return emptyList()
        val scale = minOf(1f, PhotoAnalyzer.ANALYSIS_SIDE.toFloat() / max(width, height))
        val w = (width * scale).roundToInt().coerceAtLeast(1).toFloat()
        val h = (height * scale).roundToInt().coerceAtLeast(1).toFloat()
        return boxes.map { b ->
            SmartCrop.Rect(
                (b.left / w).coerceIn(0f, 1f),
                (b.top / h).coerceIn(0f, 1f),
                (b.right / w).coerceIn(0f, 1f),
                (b.bottom / h).coerceIn(0f, 1f),
            )
        }
    }

    private companion object {
        const val TAG = "PostPlanner"
    }
}
