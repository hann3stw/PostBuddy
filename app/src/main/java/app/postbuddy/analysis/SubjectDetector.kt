package app.postbuddy.analysis

import android.content.Context
import android.graphics.Bitmap
import app.postbuddy.posts.SmartCrop
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import java.io.Closeable

/**
 * Findet Motive (Personen, Tiere, Essen, Fahrzeuge …) mit MediaPipe
 * (EfficientDet-Lite0, in der APK), damit der automatische Zuschnitt sie im
 * Bild behält. Gebäude und Landschaften kennt das Modell nicht.
 */
class SubjectDetector(context: Context) : Closeable {

    private val detector: ObjectDetector = ObjectDetector.createFromOptions(
        context,
        ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(
                BaseOptions.builder()
                    .setModelAssetPath(MODEL_ASSET)
                    .setDelegate(Delegate.CPU)
                    .build(),
            )
            .setRunningMode(RunningMode.IMAGE)
            .setMaxResults(10)
            .setScoreThreshold(SubjectFinder.MIN_SCORE)
            .build(),
    )

    fun detect(bitmap: Bitmap): List<SmartCrop.Rect> {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val found = detector.detect(BitmapImageBuilder(bitmap).build()).detections().mapNotNull { d ->
            val category = d.categories().firstOrNull() ?: return@mapNotNull null
            val b = d.boundingBox()
            SubjectFinder.Detection(
                category.categoryName().orEmpty(),
                category.score(),
                SmartCrop.Rect(
                    (b.left / w).coerceIn(0f, 1f),
                    (b.top / h).coerceIn(0f, 1f),
                    (b.right / w).coerceIn(0f, 1f),
                    (b.bottom / h).coerceIn(0f, 1f),
                ),
            )
        }
        return SubjectFinder.subjects(found)
    }

    override fun close() = detector.close()

    private companion object {
        const val MODEL_ASSET = "models/efficientdet_lite0.tflite"
    }
}
