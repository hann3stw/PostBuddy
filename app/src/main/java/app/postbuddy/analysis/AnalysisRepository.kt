package app.postbuddy.analysis

import androidx.room.withTransaction
import app.postbuddy.data.db.AnalysisCounts
import app.postbuddy.data.db.AnalysisState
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

    /** Zähler für die Startseite; reagiert auch auf Änderungen des Analyse-Zeitraums. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeCounts(): Flow<AnalysisCounts> = settings.settings
        .map { it.analysisWindowDays }
        .distinctUntilChanged()
        .flatMapLatest { days ->
            val cutoff = if (days <= 0) 0L else System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
            dao.observeCounts(cutoff)
        }

    suspend fun saveResult(result: PhotoAnalysisEntity) = database.withTransaction {
        dao.upsert(result)
        dao.setState(result.photoId, AnalysisState.DONE, null)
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
            database.withTransaction {
                for (a in batch) {
                    val s = TechnicalScoring.score(a.toRawMetrics(), a.toFaceStats(), a.fromRawPreview)
                    dao.updateScores(a.photoId, s.sharpness, s.exposure, s.noise, s.total, s.flags, TechnicalScoring.VERSION)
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
        val rows = dao.groupingRows()
        val assignments = SeriesGrouper.group(
            rows.map { SeriesGrouper.Input(it.photoId, it.capturedAt, EmbeddingCodec.decode(it.embedding), it.technicalScore) },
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
}
