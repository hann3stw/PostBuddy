package app.postbuddy.analysis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import org.tensorflow.lite.Interpreter
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Gesichts-Embeddings mit MobileFaceNet (LiteRT, ~4 MB, in der APK,
 * Apache 2.0). Jedes Gesicht wird anhand von Augen und Mundwinkeln auf
 * 112×112 Pixel ausgerichtet; das Modell liefert dann 128 Zahlen, die die
 * Person beschreiben (nicht das Foto).
 *
 * Das Modell nimmt zwei Gesichter pro Aufruf (Eingänge img1/img2,
 * NCHW, RGB 0..1) und gibt zwei Embeddings zurück.
 */
class FaceEmbedder(context: Context) : Closeable {

    private val interpreter: Interpreter = Interpreter(
        loadModel(context),
        Interpreter.Options().setNumThreads(2),
    )
    private val inputs = Array(2) {
        ByteBuffer.allocateDirect(4 * 3 * SIDE * SIDE).order(ByteOrder.nativeOrder())
    }
    private val output = Array(2) { FloatArray(EMBEDDING_SIZE) }
    private val pixels = IntArray(SIDE * SIDE)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** Ein ausgerichtetes Gesicht samt Vorschaubild (JPEG) und Embedding. */
    class Result(val embedding: FloatArray, val thumbnailJpeg: ByteArray)

    /**
     * @param landmarks pro Gesicht 8 Werte (Augen, Mundwinkel), siehe [FaceIdentity.orderLandmarks]
     */
    fun embed(source: Bitmap, landmarks: List<FloatArray>): List<Result> {
        if (landmarks.isEmpty()) return emptyList()
        val aligned = landmarks.map { align(source, FaceIdentity.orderLandmarks(it)) }
        try {
            val results = ArrayList<Result>(aligned.size)
            for (start in aligned.indices step 2) {
                val a = aligned[start]
                val b = aligned.getOrElse(start + 1) { a }
                fill(inputs[0], a)
                fill(inputs[1], b)
                interpreter.runForMultipleInputsOutputs(
                    arrayOf<Any>(inputs[0], inputs[1]),
                    mapOf(0 to output),
                )
                results += Result(FaceIdentity.normalize(output[0]), jpeg(a))
                if (start + 1 < aligned.size) results += Result(FaceIdentity.normalize(output[1]), jpeg(b))
            }
            return results
        } finally {
            aligned.forEach { it.recycle() }
        }
    }

    private fun align(source: Bitmap, points: FloatArray): Bitmap {
        val (a, b, tx, ty) = FaceIdentity.similarity(points, FaceIdentity.REFERENCE).toList()
        val m = Matrix().apply { setValues(floatArrayOf(a, -b, tx, b, a, ty, 0f, 0f, 1f)) }
        val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.BLACK)
            drawBitmap(source, m, paint)
        }
        return out
    }

    /** RGB 0..1, Kanäle nacheinander (NCHW); Normalisierung macht das Modell selbst. */
    private fun fill(buffer: ByteBuffer, face: Bitmap) {
        face.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        buffer.rewind()
        val fb = buffer.asFloatBuffer()
        val plane = SIDE * SIDE
        for (i in 0 until plane) {
            val p = pixels[i]
            fb.put(i, ((p shr 16) and 0xFF) / 255f)
            fb.put(plane + i, ((p shr 8) and 0xFF) / 255f)
            fb.put(2 * plane + i, (p and 0xFF) / 255f)
        }
        buffer.rewind()
    }

    private fun jpeg(face: Bitmap): ByteArray =
        ByteArrayOutputStream(6_000).use { face.compress(Bitmap.CompressFormat.JPEG, 85, it); it.toByteArray() }

    override fun close() = interpreter.close()

    companion object {
        const val MODEL_ASSET = "models/mobile_facenet.tflite"
        const val EMBEDDING_SIZE = 128
        private const val SIDE = FaceIdentity.ALIGNED_SIDE

        private fun loadModel(context: Context): ByteBuffer =
            context.assets.openFd(MODEL_ASSET).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { ch ->
                    ch.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
    }
}
