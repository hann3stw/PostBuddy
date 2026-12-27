package app.postbuddy.analysis

import androidx.room.withTransaction
import app.postbuddy.ai.AiCandidates
import app.postbuddy.ai.AiPrompt
import app.postbuddy.ai.AiScoring
import app.postbuddy.ai.AiService
import app.postbuddy.data.db.AiCandidateRow
import app.postbuddy.data.db.AnalysisCounts
import app.postbuddy.data.db.PhotoAiEntity
import app.postbuddy.data.db.AnalysisState
import app.postbuddy.data.db.MeLabelEntity
import app.postbuddy.data.db.PhotoFaceRow
import app.postbuddy.data.db.PhotoAnalysisEntity
import app.postbuddy.data.db.PhotoEntity
import app.postbuddy.data.db.PostBuddyDatabase
import app.postbuddy.data.settings.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/** Datenzugriff rund um die Analyse: Warteschlange, Ergebnisse, Serien. */
class AnalysisRepository(
    private val database: PostBuddyDatabase,
    private val settings: SettingsRepository,
) {
    private val dao get() = database.analysisDao()

    private suspend fun cutoff() = settings.current().analysisCutoff()

    suspend fun nextPending(limit: Int): List<PhotoEntity> = dao.nextPending(cutoff(), limit)

    suspend fun countPending(): Int = dao.countPending(cutoff())

    /** Noch nicht technisch analysierte Fotos eines Ereignisses. */
    suspend fun countPendingForEvent(eventId: Long): Int = dao.countPendingForEvent(eventId, cutoff())

    suspend fun aiFor(photoIds: List<Long>): List<PhotoAiEntity> =
        if (photoIds.isEmpty()) emptyList() else dao.aiFor(photoIds)

    /** Gibt es technische Analyse oder (mit installiertem Modell) KI-Bewertung zu tun? */
    suspend fun hasWork(ai: AiService): Boolean {
        if (countPending() > 0) return true
        if (!settings.current().aiEnabled || !ai.store.isInstalled()) return false
        return aiSelection().pending.isNotEmpty() || database.postDao().countWithoutCaptions() > 0 ||
            database.postDao().countWithoutTikTokTexts() > 0
    }

    /** Zähler für die Startseite; reagiert auch auf Änderungen des Analyse-Zeitraums. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeCounts(): Flow<AnalysisCounts> = settings.settings
        .map { it.analysisWindowDays }
        .distinctUntilChanged()
        .flatMapLatest { days ->
            val cutoff = if (days <= 0) 0L else System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
            dao.observeCounts(cutoff)
        }

    suspend fun saveResult(result: PhotoAnalyzer.Result) {
        val analysis = result.analysis
        database.withTransaction {
            // Ein vorhandenes KI-Urteil bleibt gültig und fließt in den Gesamtwert ein.
            val ai = dao.ai(analysis.photoId)
            dao.upsert(
                analysis.copy(
                    finalScore = AiScoring.finalScore(analysis.technicalScore, ai?.scores()),
                    // Ob du drauf bist, bestimmt applyIdentity beim nächsten regroup().
                    hasMe = dao.hasMe(analysis.photoId) ?: false,
                ),
            )
            dao.deleteFaces(analysis.photoId)
            if (result.faces.isNotEmpty()) dao.insertFaces(result.faces)
            dao.setState(analysis.photoId, AnalysisState.DONE, null)
        }
    }

    suspend fun markFailed(photoId: Long, error: String) = dao.setState(photoId, AnalysisState.FAILED, error.take(500))

    suspend fun markSkipped(photoId: Long, reason: String) = dao.setState(photoId, AnalysisState.SKIPPED, reason.take(500))

    suspend fun retryFailed(): Int = dao.retryFailed()

    /** Fotos, die mit einer älteren Analyse-Pipeline bewertet wurden, neu einreihen. */
    suspend fun requeueOutdated(): Int = dao.requeueOutdated(PhotoAnalyzer.ANALYZER_VERSION)

    /**
     * Wurden die Bewertungsregeln geändert ([TechnicalScoring.VERSION]),
     * werden die Scores aus den gespeicherten Rohwerten neu berechnet –
     * schnell, ohne ein einziges Bild erneut zu laden.
     * @return Anzahl neu bewerteter Fotos
     */
    suspend fun rescoreOutdated(): Int {
        var total = 0
        while (true) {
            val batch = dao.outdatedScores(TechnicalScoring.VERSION, 200)
            if (batch.isEmpty()) break
            val ai = dao.aiFor(batch.map { it.photoId }).associateBy { it.photoId }
            database.withTransaction {
                for (a in batch) {
                    val s = TechnicalScoring.score(a.toRawMetrics(), a.toFaceStats(), a.fromRawPreview)
                    val final = AiScoring.finalScore(s.total, ai[a.photoId]?.scores())
                    dao.updateScores(a.photoId, s.sharpness, s.exposure, s.noise, s.total, s.flags, TechnicalScoring.VERSION, final)
                }
            }
            total += batch.size
        }
        return total
    }

    /**
     * Berechnet alle Serien neu und schreibt nur geänderte Zuordnungen.
     * Bei einigen tausend Fotos dauert das wenige Sekunden.
     */
    suspend fun regroup() {
        applyIdentity()
        val rows = dao.groupingRows()
        val assignments = SeriesGrouper.group(
            rows.map { SeriesGrouper.Input(
                    it.photoId,
                    it.capturedAt,
                    EmbeddingCodec.decode(it.embedding),
                    AiScoring.rankScore(it.finalScore, it.hasMe),
                    it.rated,
                ) },
        )
        database.withTransaction {
            for (row in rows) {
                val a = assignments[row.photoId] ?: continue
                if (a.groupId != row.groupId || a.isBest != row.isGroupBest || a.groupSize != row.groupSize) {
                    dao.setGroup(row.photoId, a.groupId, a.isBest, a.groupSize)
                }
            }
        }
    }

    // --- KI-Bewertung (Etappe 3) ----------------------------------------------

    /** Noch nicht bewertete KI-Kandidaten, geöffnetes Ereignis zuerst (siehe [AiCandidates]). */
    suspend fun aiSelection(): AiCandidates.Selection =
        AiCandidates.select(dao.aiCandidateRows(cutoff(), AiPrompt.VERSION).map { it.toRow() })

    /** Fortschritt der KI-Bewertung für die Oberfläche. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAiSelection(): Flow<AiCandidates.Selection> = settings.settings
        .map { it.analysisWindowDays }
        .distinctUntilChanged()
        .flatMapLatest { days ->
            val cutoff = if (days <= 0) 0L else System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
            dao.observeAiCandidateRows(cutoff, AiPrompt.VERSION)
        }
        .map { rows -> AiCandidates.select(rows.map { it.toRow() }) }

    fun observeFailedAiCount(): Flow<Int> = dao.observeFailedAiCount()

    suspend fun photo(photoId: Long): PhotoEntity? = dao.photo(photoId)

    /** Das bisher am besten bewertete Foto (für den Modell-Test). */
    suspend fun bestPhoto(): PhotoEntity? = dao.bestPhoto()

    /** KI-Urteil speichern und den Gesamtwert des Fotos neu berechnen. */
    suspend fun saveAi(ai: PhotoAiEntity) = database.withTransaction {
        dao.upsertAi(ai)
        val technical = dao.technicalScore(ai.photoId) ?: return@withTransaction
        dao.setFinalScore(ai.photoId, AiScoring.finalScore(technical, ai.scores()))
    }

    /** Gescheiterte KI-Bewertungen erneut versuchen. */
    suspend fun retryFailedAi(): Int = dao.deleteFailedAi()

    /**
     * Nach einem Update mit robusterer KI-Auswertung: gescheiterte Bewertungen
     * einmalig automatisch neu versuchen. @return Anzahl neu eingereihter Fotos
     */
    suspend fun retryFailedAiAfterUpdate(): Int {
        if (settings.aiFailureRetry() >= AI_FAILURE_RETRY_VERSION) return 0
        val n = dao.deleteFailedAi()
        settings.setAiFailureRetry(AI_FAILURE_RETRY_VERSION)
        return n
    }

    // --- "Das bin ich" ------------------------------------------------------------

    /** Alle Gesichter, nach Person gruppiert (größte Gruppen zuerst). */
    suspend fun faceClusters(): List<FaceIdentity.Cluster> {
        val faces = dao.faceEmbeddings()
            .sortedByDescending { it.sizePx }
            .take(MAX_FACES_TO_CLUSTER)
            .map { FaceIdentity.Face(it.id, it.photoId, it.sizePx, EmbeddingCodec.decode(it.embedding)) }
        return FaceIdentity.cluster(faces)
    }

    suspend fun faceThumbnails(ids: List<Long>): Map<Long, ByteArray> =
        ids.chunked(500).flatMap { dao.faceThumbnails(it) }.associate { it.id to it.thumbnail }

    fun observeFaceCount(): Flow<Int> = dao.observeFaceCount()

    fun observeMeCount(): Flow<Int> = dao.observeMeCount()

    /**
     * Merkt sich, welche Gesichter du bist (Mittelwert ihrer Embeddings), und
     * markiert alle Fotos neu. null = zurücksetzen, auch deine Korrekturen am Foto.
     * @return Anzahl Fotos mit dir
     */
    suspend fun setMe(faceIds: Set<Long>?): Int {
        if (faceIds == null) {
            dao.deleteMeLabels()
            settings.setMeEmbedding(null)
        } else {
            val chosen = dao.faceEmbeddings().filter { it.id in faceIds }.map { it.photoId to EmbeddingCodec.decode(it.embedding) }
            // Was du am Foto abgelehnt hast, gehört auch dann nicht ins Profil, wenn es in deiner Gruppe steckt.
            val labels = decodedLabels()
            settings.setMeEmbedding(
                FaceIdentity.centroid(chosen.filter { (photo, face) -> labels.decide(photo, face) != false }.map { it.second }),
            )
        }
        regroup()
        return dao.photosWithMe().size
    }

    /** Weiß die App schon etwas über dich – ausgewählte Gesichter oder Korrekturen am Foto? */
    suspend fun knowsMe(): Boolean = settings.current().meEmbedding != null || dao.hasMeLabels()

    /** Als deins erkannte Gesichter (für die Vorauswahl). */
    suspend fun myFaceIds(): Set<Long> = dao.faceEmbeddings().filter { it.isMe }.map { it.id }.toSet()

    fun observeFaces(photoId: Long): Flow<List<PhotoFaceRow>> = dao.observeFaces(photoId)

    fun observeMarkedWithoutFace(photoId: Long): Flow<Boolean> = dao.observeMarkedWithoutFace(photoId)

    /**
     * Korrektur am Foto: Dieses Gesicht bist du ([isMe]) oder nicht. Gilt sofort
     * für dieses Foto; ähnliche Gesichter auf anderen Fotos werden neu geprüft.
     * @return Anzahl anderer Fotos, bei denen sich dadurch etwas geändert hat
     */
    suspend fun markFace(faceId: Long, isMe: Boolean): Int {
        val face = dao.face(faceId) ?: return 0
        val vector = EmbeddingCodec.decode(face.embedding)
        val before = dao.photosWithMe().toSet()
        database.withTransaction {
            decodedLabels().filter { it.sameFace(face.photoId, vector) }.forEach { dao.deleteMeLabel(it.id) }
            dao.insertMeLabel(MeLabelEntity(photoId = face.photoId, embedding = face.embedding, isMe = isMe, createdAt = System.currentTimeMillis()))
        }
        // Noch gar nicht eingerichtet: Dieses Gesicht ist der Anfang deines Profils.
        if (isMe && settings.current().meEmbedding == null) settings.setMeEmbedding(vector)
        regroup()
        return changedPhotos(before, except = face.photoId)
    }

    /** "Ich bin drauf", obwohl kein Gesicht zu erkennen ist – oder das wieder zurücknehmen. */
    suspend fun markWithoutFace(photoId: Long, onPhoto: Boolean) {
        database.withTransaction {
            dao.deleteMarkWithoutFace(photoId)
            if (onPhoto) {
                dao.insertMeLabel(MeLabelEntity(photoId = photoId, embedding = null, isMe = true, createdAt = System.currentTimeMillis()))
            }
        }
        regroup()
    }

    private suspend fun changedPhotos(before: Set<Long>, except: Long): Int {
        val after = dao.photosWithMe().toSet()
        return ((before - after) + (after - before) - except).size
    }

    private class Label(val id: Long, val photoId: Long?, val face: FloatArray?, val isMe: Boolean) {
        fun sameFace(photo: Long, vector: FloatArray) =
            photoId == photo && face != null && FaceIdentity.cosine(face, vector) >= FaceIdentity.SAME_FACE
    }

    private suspend fun decodedLabels(): List<Label> =
        dao.meLabels().map { l -> Label(l.id, l.photoId, l.embedding?.let(EmbeddingCodec::decode), l.isMe) }

    /** Was du zu diesem Gesicht gesagt hast; null = nichts. */
    private fun List<Label>.decide(photo: Long, vector: FloatArray): Boolean? = lastOrNull { it.sameFace(photo, vector) }?.isMe

    /**
     * Bestimmt aus den gespeicherten Gesichtern, wo du drauf bist: Deine
     * Korrekturen gelten immer, alles andere entscheidet [FaceIdentity.recognize].
     */
    private suspend fun applyIdentity() {
        val profile = settings.current().meVector()
        database.withTransaction {
            val labels = decodedLabels()
            val rows = dao.faceEmbeddings()
            val vectors = rows.map { EmbeddingCodec.decode(it.embedding) }
            val recognized = FaceIdentity.recognize(
                vectors,
                profile,
                yes = labels.filter { it.isMe }.mapNotNull { it.face },
                no = labels.filter { !it.isMe }.mapNotNull { it.face },
            )
            val byPhoto = labels.groupBy { it.photoId }
            val withMe = labels.filter { it.isMe && it.face == null }.mapNotNull { it.photoId }.toMutableSet()
            for ((i, row) in rows.withIndex()) {
                val isMe = byPhoto[row.photoId]?.decide(row.photoId, vectors[i]) ?: recognized[i]
                if (isMe) withMe += row.photoId
                if (isMe != row.isMe) dao.setFaceIsMe(row.id, isMe)
            }
            val before = dao.photosWithMe().toSet()
            for (id in before - withMe) dao.setHasMe(id, false)
            for (id in withMe - before) dao.setHasMe(id, true)
        }
    }

    /**
     * Nach einem Update mit besserer Wiedererkennung einmalig alle Fotos neu prüfen.
     * @return true, wenn neu geprüft wurde
     */
    suspend fun refreshIdentityAfterUpdate(): Boolean {
        if (settings.identityVersion() >= IDENTITY_VERSION) return false
        regroup()
        settings.setIdentityVersion(IDENTITY_VERSION)
        return true
    }

    private fun AiCandidateRow.toRow() = AiCandidates.Row(
        photoId, groupId, technicalScore, capturedAt, done, hasMe, isGroupBest, rated,
        eventId ?: 0, eventOpenedAt, eventCreatedAt,
    )

    private fun PhotoAiEntity.scores(): AiScoring.AiScores? =
        if (!ok) null else AiScoring.AiScores(aesthetic, composition, light, moment, flawsIntentional)

    private fun PhotoAnalysisEntity.toRawMetrics() = RawMetrics(
        edgeRatio = edgeRatio,
        sharpness = sharpnessRaw,
        sharpnessGlobal = sharpnessGlobalRaw,
        highlightsClipped = highlightsClipped,
        shadowsCrushed = shadowsCrushed,
        meanLuma = meanLuma,
        noiseSigma = noiseSigma,
        meanR = meanR,
        meanG = meanG,
        meanB = meanB,
        meanSaturation = meanSaturation,
        faceHighlightsClipped = faceHighlightsClipped,
        faceMeanLuma = faceMeanLuma,
    )

    private fun PhotoAnalysisEntity.toFaceStats() =
        FaceStats(faceCount, closedEyesCount, maxSmile, largestFaceArea, eyeOpenMin, headPitch)

    private companion object {
        /** Obergrenze fürs Gruppieren (die größten, also verlässlichsten Gesichter). */
        const val MAX_FACES_TO_CLUSTER = 4000

        /** Erhöhen, wenn eine neue Version Fehlschläge der KI-Auswertung behebt. */
        const val AI_FAILURE_RETRY_VERSION = 1

        /** Erhöhen, wenn sich [FaceIdentity.recognize] ändert. */
        const val IDENTITY_VERSION = 1
    }
}
