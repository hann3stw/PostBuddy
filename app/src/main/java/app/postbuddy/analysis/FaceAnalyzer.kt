package app.postbuddy.analysis

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.tasks.await
import java.io.Closeable
import kotlin.math.abs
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

        // Augen-offen-Wahrscheinlichkeit (Mittel beider Augen) pro Gesicht.
        val withEyes = prominent.mapNotNull { f ->
            val l = f.leftEyeOpenProbability
            val r = f.rightEyeOpenProbability
            if (l == null || r == null) null else f to (l + r) / 2f
        }
        // "Augen zu" nur, wenn ML Kit sich sicher sein kann: Gesicht frontal und
        // Blick nicht gesenkt. Wer aufs Handy oder in ein Buch schaut, hat
        // halb verdeckte Lider – das ist ein natürlicher Moment, kein Blinzeln.
        val closed = withEyes.count { (f, open) ->
            open < EYES_CLOSED_BELOW &&
                abs(f.headEulerAngleY) <= MAX_YAW &&
                f.headEulerAngleX >= MIN_PITCH
        }
        val weakest = withEyes.minByOrNull { it.second }
        val smile = prominent.mapNotNull { it.smilingProbability }.maxOrNull()
        val largest = prominent.maxOf { it.boundingBox.width().toFloat() * it.boundingBox.height() } / imageArea
        return FaceStats(
            faceCount = prominent.size,
            closedEyesCount = closed,
            maxSmile = smile,
            largestFaceArea = max(0f, largest),
            minEyeOpen = weakest?.second,
            headPitch = weakest?.first?.headEulerAngleX,
            boxes = prominent.map { f ->
                val b = f.boundingBox
                Box(b.left, b.top, b.right, b.bottom)
            },
        )
    }

    override fun close() = detector.close()

    private companion object {
        /** Mindestgröße relativ zur Bildbreite, die ML Kit überhaupt sucht. */
        const val MIN_FACE_SIZE = 0.05f
        /** Gesicht zählt ab 1 % der Bildfläche (ca. 10 % der Bildbreite). */
        const val PROMINENT_AREA = 0.01f
        /** Mittel beider Augen darunter = geschlossen (vorher 0,3 – zu empfindlich). */
        const val EYES_CLOSED_BELOW = 0.15f
        /** Kopf höchstens so weit seitlich gedreht (Grad), sonst unsicher. */
        const val MAX_YAW = 25f
        /** Kopf höchstens so weit gesenkt (Grad, ML Kit: negativ = nach unten). */
        const val MIN_PITCH = -10f
    }
}
