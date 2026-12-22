package app.postbuddy.analysis

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import app.postbuddy.data.db.PhotoAnalysisEntity
import app.postbuddy.data.db.PhotoEntity
import app.postbuddy.data.db.PhotoFaceEntity
import java.io.Closeable
import java.io.File

/**
 * Analysiert ein einzelnes Foto komplett on-device:
 *  1. verkleinert laden (≈1024 px, die Auflösung, in der Feeds Fotos zeigen)
 *  2. technische Messwerte (Schärfe, Belichtung, Rauschen, Farbe)
 *  3. Gesichter und geschlossene Augen (ML Kit)
 *  4. Bild-Embedding (MediaPipe) für Serien/Duplikate
 *  5. Gesichts-Embeddings (MobileFaceNet) für "Das bin ich"
 *  6. Motive (Tiere, Essen, Fahrzeuge …) für den Zuschnitt
 *
 * Hält die ML-Modelle geladen; pro Analyse-Lauf einmal erzeugen und am Ende schließen.
 */
class PhotoAnalyzer(context: Context) : Closeable {

    private val loader = ImageLoader(context.contentResolver)
    private val faces = FaceAnalyzer()
    private val embedder = EmbeddingExtractor(context)
    private val faceEmbedder = FaceEmbedder(context)
    /** Nur für den Zuschnitt: Lädt das Modell nicht, läuft die Analyse trotzdem (Zuschnitt dann mittig). */
    private val subjects = runCatching { SubjectDetector(context) }
        .onFailure { Log.e(TAG, "Motiverkennung nicht verfügbar", it) }
        .getOrNull()
    private val rawPreviews = RawPreviewStore(context)

    /** Analyse eines Fotos samt erkannter Gesichter. */
    class Result(val analysis: PhotoAnalysisEntity, val faces: List<PhotoFaceEntity>)

    suspend fun analyze(photo: PhotoEntity): Result {
        val image = loader.load(Uri.parse(photo.documentUri), photo.kind, ANALYSIS_SIDE)
        val bmp = image.bitmap
        try {
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            // Gesichter zuerst: ihre Position fließt in die Belichtungsmessung ein.
            val faceResult = faces.analyze(bmp)
            val faceStats = faceResult.stats
            val metrics = TechnicalMetrics.compute(pixels, bmp.width, bmp.height, faceStats.boxes)
            val embedding = embedder.embed(bmp)
            val score = TechnicalScoring.score(metrics, faceStats, image.fromRawPreview)
            if (image.fromRawPreview) rawPreviews.save(photo.id, bmp)

            val identityFaces = faceResult.identityFaces
            val faceEmbeddings = faceEmbedder.embed(bmp, identityFaces)
            val faceEntities = identityFaces.zip(faceEmbeddings) { f, e ->
                PhotoFaceEntity(
                    photoId = photo.id,
                    boxLeft = f.box.left,
                    boxTop = f.box.top,
                    boxRight = f.box.right,
                    boxBottom = f.box.bottom,
                    embedding = EmbeddingCodec.encode(e.embedding),
                    thumbnail = e.thumbnailJpeg,
                )
            }

            val analysis = PhotoAnalysisEntity(
                photoId = photo.id,
                analyzedAt = System.currentTimeMillis(),
                analyzerVersion = ANALYZER_VERSION,
                scoringVersion = TechnicalScoring.VERSION,
                capturedAt = image.capturedAt ?: photo.lastModified,
                width = image.originalWidth,
                height = image.originalHeight,
                edgeRatio = metrics.edgeRatio,
                sharpnessRaw = metrics.sharpness,
                sharpnessGlobalRaw = metrics.sharpnessGlobal,
                highlightsClipped = metrics.highlightsClipped,
                shadowsCrushed = metrics.shadowsCrushed,
                meanLuma = metrics.meanLuma,
                noiseSigma = metrics.noiseSigma,
                meanR = metrics.meanR,
                meanG = metrics.meanG,
                meanB = metrics.meanB,
                meanSaturation = metrics.meanSaturation,
                faceCount = faceStats.faceCount,
                closedEyesCount = faceStats.closedEyesCount,
                maxSmile = faceStats.maxSmile,
                largestFaceArea = faceStats.largestFaceArea,
                fromRawPreview = image.fromRawPreview,
                faceHighlightsClipped = metrics.faceHighlightsClipped,
                faceMeanLuma = metrics.faceMeanLuma,
                eyeOpenMin = faceStats.minEyeOpen,
                headPitch = faceStats.headPitch,
                subjects = findSubjects(bmp),
                sharpnessScore = score.sharpness,
                exposureScore = score.exposure,
                noiseScore = score.noise,
                technicalScore = score.total,
                flags = score.flags,
                embedding = EmbeddingCodec.encode(embedding),
                groupId = photo.id,
            )
            return Result(analysis, faceEntities)
        } finally {
            bmp.recycle()
        }
    }

    private fun findSubjects(bmp: Bitmap): String {
        val detector = subjects ?: return ""
        return try {
            SubjectFinder.encode(detector.detect(bmp))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Motiverkennung fehlgeschlagen", e)
            ""
        }
    }

    override fun close() {
        faces.close()
        embedder.close()
        faceEmbedder.close()
        subjects?.close()
    }

    companion object {
        private const val TAG = "PhotoAnalyzer"

        /**
         * Erhöhen, wenn sich Dekodierung, Modelle oder gespeicherte Rohwerte
         * ändern → bereits analysierte Fotos werden neu analysiert.
         *  1 – Erstversion
         *  2 – Kantenschärfe, Gesichtsbelichtung, Augen-Diagnose
         *  3 – Gesichts-Embeddings für "Das bin ich"
         *  4 – Gesichter: gerade Vorschaubilder, robustere Ausrichtung, ohne Profile
         *  5 – Motive für den Zuschnitt
         */
        const val ANALYZER_VERSION = 5
        const val ANALYSIS_SIDE = 1024
    }
}

/**
 * Android kann RAW-Dateien nicht direkt anzeigen. Deshalb speichern wir die
 * bei der Analyse gewonnene Vorschau als kleines JPEG im App-Speicher – nur
 * für die Galerie, nie im Fotoordner.
 */
class RawPreviewStore(context: Context) {
    private val dir = File(context.filesDir, "raw_previews").apply { mkdirs() }

    fun file(photoId: Long) = File(dir, "$photoId.jpg")

    fun save(photoId: Long, bmp: Bitmap) {
        val scale = PREVIEW_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        val small = if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        } else {
            bmp
        }
        file(photoId).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        if (small !== bmp) small.recycle()
    }

    private companion object {
        const val PREVIEW_SIDE = 640
    }
}
