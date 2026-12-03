package app.postbuddy.analysis

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.postbuddy.data.db.PhotoAnalysisEntity
import app.postbuddy.data.db.PhotoEntity
import java.io.Closeable
import java.io.File

/**
 * Analysiert ein einzelnes Foto komplett on-device:
 *  1. verkleinert laden (≈1024 px, die Auflösung, in der Feeds Fotos zeigen)
 *  2. technische Messwerte (Schärfe, Belichtung, Rauschen, Farbe)
 *  3. Gesichter und geschlossene Augen (ML Kit)
 *  4. Bild-Embedding (MediaPipe) für Serien/Duplikate
 *
 * Hält die ML-Modelle geladen; pro Analyse-Lauf einmal erzeugen und am Ende schließen.
 */
class PhotoAnalyzer(context: Context) : Closeable {

    private val loader = ImageLoader(context.contentResolver)
    private val faces = FaceAnalyzer()
    private val embedder = EmbeddingExtractor(context)
    private val rawPreviews = RawPreviewStore(context)

    suspend fun analyze(photo: PhotoEntity): PhotoAnalysisEntity {
        val image = loader.load(Uri.parse(photo.documentUri), photo.kind, ANALYSIS_SIDE)
        val bmp = image.bitmap
        try {
            val pixels = IntArray(bmp.width * bmp.height)
            bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            // Gesichter zuerst: ihre Position fließt in die Belichtungsmessung ein.
            val faceStats = faces.analyze(bmp)
            val metrics = TechnicalMetrics.compute(pixels, bmp.width, bmp.height, faceStats.boxes)
            val embedding = embedder.embed(bmp)
            val score = TechnicalScoring.score(metrics, faceStats, image.fromRawPreview)
            if (image.fromRawPreview) rawPreviews.save(photo.id, bmp)

            return PhotoAnalysisEntity(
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
                sharpnessScore = score.sharpness,
                exposureScore = score.exposure,
                noiseScore = score.noise,
                technicalScore = score.total,
                flags = score.flags,
                embedding = EmbeddingCodec.encode(embedding),
                groupId = photo.id,
            )
        } finally {
            bmp.recycle()
        }
    }

    override fun close() {
        faces.close()
        embedder.close()
    }

    companion object {
        /**
         * Erhöhen, wenn sich Dekodierung, Modelle oder gespeicherte Rohwerte
         * ändern → bereits analysierte Fotos werden neu analysiert.
         *  1 – Erstversion
         *  2 – Kantenschärfe, Gesichtsbelichtung, Augen-Diagnose
         */
        const val ANALYZER_VERSION = 2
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
