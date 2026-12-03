package app.postbuddy.analysis

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.tasks.await
import java.io.Closeable
import kotlin.math.max

/**
 * Gesichtserkennung mit ML Kit (gebündeltes Modell, läuft komplett offline).
 * Erkennt pro Gesicht, wie wahrscheinlich die Augen offen sind.
 */
class FaceAnalyzer : Closeable {

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(MIN_FACE_SIZE)
            .build(),
    )

    suspend fun analyze(bitmap: Bitmap): FaceStats {
        val faces = detector.process(InputImage.fromBitmap(bitmap, 0)).await()
        val imageArea = bitmap.width.toFloat() * bitmap.height
        // Nur Gesichter, die im Bild wirklich auffallen; kleine Gesichter im
        // Hintergrund (Passanten) sind unwichtig und unzuverlässig klassifiziert.
        val prominent = faces.filter { f ->
            f.boundingBox.width().toFloat() * f.boundingBox.height() / imageArea >= PROMINENT_AREA
        }
        if (prominent.isEmpty()) return FaceStats.NONE

        val closed = prominent.count { f ->
            val l = f.leftEyeOpenProbability
            val r = f.rightEyeOpenProbability
            // Beide Augen müssen erkannt sein; Mittelwert unter der Schwelle = zu.
            l != null && r != null && (l + r) / 2f < EYES_CLOSED_BELOW
        }
        val smile = prominent.mapNotNull { it.smilingProbability }.maxOrNull()
        val largest = prominent.maxOf { it.boundingBox.width().toFloat() * it.boundingBox.height() } / imageArea
        return FaceStats(prominent.size, closed, smile, max(0f, largest))
    }

    override fun close() = detector.close()

    private companion object {
        /** Mindestgröße relativ zur Bildbreite, die ML Kit überhaupt sucht. */
        const val MIN_FACE_SIZE = 0.05f
        /** Gesicht zählt ab 1 % der Bildfläche (ca. 10 % der Bildbreite). */
        const val PROMINENT_AREA = 0.01f
        const val EYES_CLOSED_BELOW = 0.3f
    }
}
