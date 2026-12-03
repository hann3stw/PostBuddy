package app.postbuddy.posts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import androidx.core.content.FileProvider
import app.postbuddy.analysis.RawPreviewStore
import app.postbuddy.data.db.PostPhotoWithPhoto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Exportiert die Bilder eines Posts als 1080×1350-JPEGs (4:5) in den
 * App-Cache und teilt sie über einen FileProvider. Die Originale bleiben
 * unverändert.
 */
class PostExporter(private val context: Context) {

    private val dir get() = File(context.cacheDir, "share").apply { mkdirs() }

    /** @return Content-URIs der fertigen Bilder in Post-Reihenfolge */
    suspend fun export(postId: Long, photos: List<PostPhotoWithPhoto>): List<Uri> = withContext(Dispatchers.IO) {
        // Alte Exporte aufräumen (Instagram hat sie längst gelesen).
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > CACHE_MAX_AGE_MS) it.delete() }
        photos.sortedBy { it.position }.map { item ->
            val bmp = render(item)
            val file = File(dir, "postbuddy_${postId}_${item.position + 1}.jpg")
            try {
                file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            } finally {
                bmp.recycle()
            }
            FileProvider.getUriForFile(context, "${context.packageName}.share", file)
        }
    }

    /** Lädt nur so groß wie nötig und schneidet auf genau 1080×1350 zu. */
    private fun render(item: PostPhotoWithPhoto): Bitmap {
        val cropped = runCatching { decodeCropped(Uri.parse(item.photo.documentUri), item) }.getOrNull()
            ?: decodeFromRawPreview(item)
        if (cropped.width == PostRules.EXPORT_WIDTH && cropped.height == PostRules.EXPORT_HEIGHT) return cropped
        val out = Bitmap.createScaledBitmap(cropped, PostRules.EXPORT_WIDTH, PostRules.EXPORT_HEIGHT, true)
        if (out !== cropped) cropped.recycle()
        return out
    }

    private fun decodeCropped(uri: Uri, item: PostPhotoWithPhoto): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Größe nach EXIF-Drehung – dieselbe Grundlage wie der Zuschnitt.
            val w = info.size.width
            val h = info.size.height
            val cropW = (item.cropRight - item.cropLeft) * w
            val cropH = (item.cropBottom - item.cropTop) * h
            val scale = minOf(1f, max(PostRules.EXPORT_WIDTH / cropW, PostRules.EXPORT_HEIGHT / cropH))
            val tw = max(1, (w * scale).roundToInt())
            val th = max(1, (h * scale).roundToInt())
            if (scale < 1f) decoder.setTargetSize(tw, th)
            decoder.crop = cropRect(item, tw, th)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    /** RAW, das Android nicht selbst lesen kann: die bei der Analyse gespeicherte Vorschau. */
    private fun decodeFromRawPreview(item: PostPhotoWithPhoto): Bitmap {
        val file = RawPreviewStore(context).file(item.photo.id)
        val full = BitmapFactory.decodeFile(file.path) ?: error("Bild nicht lesbar: ${item.photo.displayName}")
        val r = cropRect(item, full.width, full.height)
        val out = Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height())
        if (out !== full) full.recycle()
        return out
    }

    private fun cropRect(item: PostPhotoWithPhoto, w: Int, h: Int): Rect {
        val l = (item.cropLeft * w).roundToInt().coerceIn(0, w - 1)
        val t = (item.cropTop * h).roundToInt().coerceIn(0, h - 1)
        val r = (item.cropRight * w).roundToInt().coerceIn(l + 1, w)
        val b = (item.cropBottom * h).roundToInt().coerceIn(t + 1, h)
        return Rect(l, t, r, b)
    }

    companion object {
        const val INSTAGRAM_PACKAGE = "com.instagram.android"
        private const val JPEG_QUALITY = 95
        private const val CACHE_MAX_AGE_MS = 24L * 60 * 60 * 1000

        fun isInstagramInstalled(context: Context): Boolean =
            runCatching { context.packageManager.getPackageInfo(INSTAGRAM_PACKAGE, 0) }.isSuccess

        /** Caption + Hashtags in die Zwischenablage (Instagram übernimmt geteilten Text nicht). */
        fun copyCaption(context: Context, text: String) {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("Caption", text))
        }

        /**
         * Teilt die Bilder direkt an Instagram (Feed/Karussell); ohne Instagram
         * öffnet sich die normale Teilen-Auswahl.
         */
        fun shareIntent(context: Context, uris: List<Uri>, caption: String): Intent {
            val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/jpeg"
                if (uris.size == 1) {
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                } else {
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                }
                putExtra(Intent.EXTRA_TEXT, caption)
                clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return if (isInstagramInstalled(context)) {
                send.setPackage(INSTAGRAM_PACKAGE)
            } else {
                Intent.createChooser(send, null)
            }
        }

    }
}
