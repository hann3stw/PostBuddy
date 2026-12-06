package app.postbuddy.posts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
 * Exportiert die Bilder eines Posts als 1080×1350-JPEGs (4:5, Instagram)
 * bzw. 1080×1920 (9:16, TikTok) in den App-Cache und teilt sie über einen
 * FileProvider. Die Originale bleiben unverändert.
 */
class PostExporter(private val context: Context) {

    private val dir get() = File(context.cacheDir, "share").apply { mkdirs() }

    /** @return Content-URIs der fertigen Bilder in Post-Reihenfolge */
    suspend fun export(postId: Long, photos: List<PostPhotoWithPhoto>): List<Uri> = withContext(Dispatchers.IO) {
        cleanUp()
        photos.sortedBy { it.position }.map { item ->
            val crop = SmartCrop.Rect(item.cropLeft, item.cropTop, item.cropRight, item.cropBottom)
            save(render(item, crop, PostRules.EXPORT_WIDTH, PostRules.EXPORT_HEIGHT), "postbuddy_${postId}_${item.position + 1}.jpg")
        }
    }

    /**
     * TikTok-Version: 1080×1920. [layouts] in Post-Reihenfolge (siehe
     * [TikTokFrame.layout]).
     */
    suspend fun exportTikTok(postId: Long, photos: List<PostPhotoWithPhoto>, layouts: List<TikTokFrame.Layout>): List<Uri> =
        withContext(Dispatchers.IO) {
            cleanUp()
            photos.sortedBy { it.position }.mapIndexed { i, item ->
                val bmp = when (val layout = layouts.getOrElse(i) { TikTokFrame.Layout.Blur }) {
                    is TikTokFrame.Layout.Fill -> render(item, layout.crop, TikTokFrame.EXPORT_WIDTH, TikTokFrame.EXPORT_HEIGHT)
                    TikTokFrame.Layout.Blur -> renderBlurred(item)
                }
                save(bmp, "postbuddy_tiktok_${postId}_${item.position + 1}.jpg")
            }
        }

    /** Alte Exporte aufräumen (Instagram/TikTok haben sie längst gelesen). */
    private fun cleanUp() {
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > CACHE_MAX_AGE_MS) it.delete() }
    }

    private fun save(bmp: Bitmap, name: String): Uri {
        val file = File(dir, name)
        try {
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        } finally {
            bmp.recycle()
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    }

    /** Lädt nur so groß wie nötig und schneidet auf genau [outW]×[outH] zu. */
    private fun render(item: PostPhotoWithPhoto, crop: SmartCrop.Rect, outW: Int, outH: Int): Bitmap {
        val cropped = runCatching { decode(Uri.parse(item.photo.documentUri), crop, outW, outH) }.getOrNull()
            ?: decodeFromRawPreview(item, crop)
        return scaleTo(cropped, outW, outH)
    }

    /**
     * Ganzes Foto mittig auf 1080×1920, oben und unten eine abgedunkelte,
     * stark weichgezeichnete Version desselben Fotos.
     */
    private fun renderBlurred(item: PostPhotoWithPhoto): Bitmap {
        val outW = TikTokFrame.EXPORT_WIDTH
        val outH = TikTokFrame.EXPORT_HEIGHT
        val full = render(item, FULL, 0, 0).let { b ->
            // Vordergrund: so groß, dass er die Breite bzw. Höhe füllt.
            val s = minOf(outW.toFloat() / b.width, outH.toFloat() / b.height)
            scaleTo(b, max(1, (b.width * s).roundToInt()), max(1, (b.height * s).roundToInt()))
        }
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        // Hintergrund: 9:16-Mitte des Fotos, klein weichgezeichnet und hochskaliert.
        val bgW = BLUR_WIDTH
        val bgH = (BLUR_WIDTH / TikTokFrame.ASPECT).roundToInt()
        val coverScale = max(bgW.toFloat() / full.width, bgH.toFloat() / full.height)
        val srcW = (bgW / coverScale).roundToInt().coerceIn(1, full.width)
        val srcH = (bgH / coverScale).roundToInt().coerceIn(1, full.height)
        val srcL = (full.width - srcW) / 2
        val srcT = (full.height - srcH) / 2
        val small = Bitmap.createBitmap(bgW, bgH, Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(full, Rect(srcL, srcT, srcL + srcW, srcT + srcH), Rect(0, 0, bgW, bgH), paint)
        val px = IntArray(bgW * bgH)
        small.getPixels(px, 0, bgW, 0, 0, bgW, bgH)
        small.setPixels(TikTokFrame.blur(px, bgW, bgH, BLUR_RADIUS), 0, bgW, 0, 0, bgW, bgH)
        canvas.drawBitmap(small, null, Rect(0, 0, outW, outH), paint)
        small.recycle()
        canvas.drawColor(Color.argb(BACKDROP_DIM, 0, 0, 0))
        val left = (outW - full.width) / 2
        val top = (outH - full.height) / 2
        canvas.drawBitmap(full, left.toFloat(), top.toFloat(), paint)
        full.recycle()
        return out
    }

    /** Skaliert auf genau [w]×[h] (gibt [src] zurück, wenn es schon passt); [w] = 0 → unverändert. */
    private fun scaleTo(src: Bitmap, w: Int, h: Int): Bitmap {
        if (w <= 0 || h <= 0 || (src.width == w && src.height == h)) return src
        val out = Bitmap.createScaledBitmap(src, w, h, true)
        if (out !== src) src.recycle()
        return out
    }

    /** @param outW, outH Zielgröße; 0 = höchstens [MAX_FULL_SIDE] auf der langen Seite */
    private fun decode(uri: Uri, crop: SmartCrop.Rect, outW: Int, outH: Int): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            // Größe nach EXIF-Drehung – dieselbe Grundlage wie der Zuschnitt.
            val w = info.size.width
            val h = info.size.height
            val cropW = (crop.right - crop.left) * w
            val cropH = (crop.bottom - crop.top) * h
            val scale = if (outW > 0 && outH > 0) {
                minOf(1f, max(outW / cropW, outH / cropH))
            } else {
                minOf(1f, MAX_FULL_SIDE / max(cropW, cropH))
            }
            val tw = max(1, (w * scale).roundToInt())
            val th = max(1, (h * scale).roundToInt())
            if (scale < 1f) decoder.setTargetSize(tw, th)
            decoder.crop = cropRect(crop, tw, th)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }

    /** RAW, das Android nicht selbst lesen kann: die bei der Analyse gespeicherte Vorschau. */
    private fun decodeFromRawPreview(item: PostPhotoWithPhoto, crop: SmartCrop.Rect): Bitmap {
        val file = RawPreviewStore(context).file(item.photo.id)
        val full = BitmapFactory.decodeFile(file.path) ?: error("Bild nicht lesbar: ${item.photo.displayName}")
        val r = cropRect(crop, full.width, full.height)
        val out = Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height())
        if (out !== full) full.recycle()
        return out
    }

    private fun cropRect(crop: SmartCrop.Rect, w: Int, h: Int): Rect {
        val l = (crop.left * w).roundToInt().coerceIn(0, w - 1)
        val t = (crop.top * h).roundToInt().coerceIn(0, h - 1)
        val r = (crop.right * w).roundToInt().coerceIn(l + 1, w)
        val b = (crop.bottom * h).roundToInt().coerceIn(t + 1, h)
        return Rect(l, t, r, b)
    }

    companion object {
        const val INSTAGRAM_PACKAGE = "com.instagram.android"
        /** TikTok (international) und die asiatische Ausgabe. */
        val TIKTOK_PACKAGES = listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")
        private const val JPEG_QUALITY = 95
        private const val CACHE_MAX_AGE_MS = 24L * 60 * 60 * 1000
        private val FULL = SmartCrop.Rect(0f, 0f, 1f, 1f)
        /** Ganzes Foto für den TikTok-Vordergrund: lange Seite höchstens so groß. */
        private const val MAX_FULL_SIDE = 1920f
        /** Breite des weichgezeichneten Hintergrunds vor dem Hochskalieren. */
        private const val BLUR_WIDTH = 108
        private const val BLUR_RADIUS = 6
        /** Abdunkeln des Hintergrunds (0..255). */
        private const val BACKDROP_DIM = 70

        fun isInstagramInstalled(context: Context): Boolean = isInstalled(context, INSTAGRAM_PACKAGE)

        fun tiktokPackage(context: Context): String? = TIKTOK_PACKAGES.firstOrNull { isInstalled(context, it) }

        private fun isInstalled(context: Context, pkg: String): Boolean =
            runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

        /** Text in die Zwischenablage (Instagram und TikTok übernehmen geteilten Text nicht). */
        fun copyCaption(context: Context, text: String, label: String = "Caption") {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        }

        /**
         * Teilt die 9:16-Bilder an TikTok (dort Foto-Modus oder Video wählen);
         * ohne TikTok öffnet sich die normale Teilen-Auswahl.
         */
        fun tiktokShareIntent(context: Context, uris: List<Uri>): Intent {
            val send = sendIntent(uris, null)
            return tiktokPackage(context)?.let { send.setPackage(it) } ?: Intent.createChooser(send, null)
        }

        private fun sendIntent(uris: List<Uri>, text: String?): Intent =
            Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
                type = "image/jpeg"
                if (uris.size == 1) {
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                } else {
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                }
                if (text != null) putExtra(Intent.EXTRA_TEXT, text)
                clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

        /**
         * Teilt die Bilder direkt an Instagram (Feed/Karussell); ohne Instagram
         * öffnet sich die normale Teilen-Auswahl.
         */
        fun shareIntent(context: Context, uris: List<Uri>, caption: String): Intent {
            val send = sendIntent(uris, caption)
            return if (isInstagramInstalled(context)) {
                send.setPackage(INSTAGRAM_PACKAGE)
            } else {
                Intent.createChooser(send, null)
            }
        }

    }
}
