package app.postbuddy.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import app.postbuddy.AppContainer
import app.postbuddy.analysis.EmbeddingCodec
import app.postbuddy.analysis.FaceIdentity
import app.postbuddy.data.db.AnalysisState
import app.postbuddy.data.db.EventEntity
import app.postbuddy.data.folder.ImageKind
import app.postbuddy.data.db.PhotoAnalysisEntity
import app.postbuddy.data.db.PhotoEntity
import app.postbuddy.data.db.PhotoFaceEntity
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.sqrt
import kotlin.random.Random

/** Ein Ereignis mit künstlichen, fertig analysierten Fotos (ohne ML-Modelle). */
object TestData {

    suspend fun event(container: AppContainer, photos: Int, name: String = "Sommerfest", images: Boolean = false): Long {
        val db = container.database
        val eventId = db.eventDao().insert(EventEntity(treeUri = "content://test/$name", name = name, createdAt = 1L))
        // Zugriff auf den Ordner, wie nach der Auswahl im System-Dialog
        container.appContext.contentResolver.takePersistableUriPermission(
            Uri.parse("content://test/$name"), Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        val dir = File(container.appContext.cacheDir, "fotos").apply { mkdirs() }
        db.photoDao().insertAll(
            (1..photos).map { i ->
                val uri = if (images) Uri.fromFile(image(dir, i)).toString() else "content://test/$name/$i"
                PhotoEntity(
                    documentUri = uri, displayName = "IMG_%03d.jpg".format(i), mimeType = "image/jpeg",
                    kind = ImageKind.JPEG, sizeBytes = 1L, lastModified = i * 60_000L, discoveredAt = 1L,
                    analysisState = AnalysisState.DONE, eventId = eventId,
                )
            },
        )
        val random = Random(7)
        for (id in 1L..photos) {
            val score = 0.6f + (id % 37) / 100f
            db.analysisDao().upsert(
                PhotoAnalysisEntity(
                    photoId = id, analyzedAt = 1L, analyzerVersion = 5, scoringVersion = 1, capturedAt = id * 60_000L,
                    width = 4000, height = 3000, edgeRatio = 3f, sharpnessRaw = 100f, sharpnessGlobalRaw = 50f,
                    highlightsClipped = 0f, shadowsCrushed = 0f, meanLuma = 120f, noiseSigma = 1f,
                    meanR = 0.5f, meanG = 0.5f, meanB = 0.5f, meanSaturation = 0.4f, faceCount = 0, closedEyesCount = 0,
                    maxSmile = null, largestFaceArea = 0f, fromRawPreview = false, sharpnessScore = score,
                    exposureScore = score, noiseScore = score, technicalScore = score, flags = 0, finalScore = score,
                    embedding = EmbeddingCodec.encode(embedding(random)), groupId = id,
                ),
            )
        }
        return eventId
    }

    /** Künstliche Person: ein Einheitsvektor; [face] ist ein Foto davon (etwas verrauscht). */
    fun person(seed: Int): FloatArray = Random(seed).let { r -> FaceIdentity.normalize(FloatArray(128) { r.nextFloat() - 0.5f }) }

    fun face(person: FloatArray, seed: Int, noise: Float = 0.8f): FloatArray =
        person(seed + 1000).let { n -> FaceIdentity.normalize(FloatArray(person.size) { person[it] + noise * n[it] }) }

    suspend fun addFace(container: AppContainer, photoId: Long, embedding: FloatArray, left: Int = 0) {
        val bmp = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 160, 40 + left % 200)) }
        val jpeg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        container.database.analysisDao().insertFaces(
            listOf(PhotoFaceEntity(photoId = photoId, boxLeft = left, boxTop = 0, boxRight = left + 100, boxBottom = 100, embedding = EmbeddingCodec.encode(embedding), thumbnail = jpeg)),
        )
    }

    private fun embedding(random: Random): FloatArray {
        val v = FloatArray(64) { random.nextFloat() - 0.5f }
        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(v.size) { v[it] / norm }
    }

    private fun image(dir: File, i: Int): File {
        val bmp = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(Color.HSVToColor(floatArrayOf(i * 47f % 360f, 0.45f, 0.75f)))
            drawText("$i", 150f, 190f, Paint().apply { color = Color.WHITE; textSize = 120f })
        }
        return File(dir, "$i.png").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }
}
