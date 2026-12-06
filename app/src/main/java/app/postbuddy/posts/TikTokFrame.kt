package app.postbuddy.posts

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Wie ein Foto im 9:16-Hochformat von TikTok erscheint.
 *
 * - Hochformat-Fotos füllen das Bild ([Layout.Fill]). Der Ausschnitt liegt
 *   innerhalb des Instagram-Ausschnitts, so bleiben Zoom und Verschiebung
 *   aus dem Editor erhalten; Gesichter bleiben im Bild.
 * - Querformat- und fast quadratische Fotos bleiben ganz sichtbar, oben und
 *   unten füllt eine unscharfe Version des Fotos ([Layout.Blur]).
 */
object TikTokFrame {

    const val ASPECT = 9f / 16f
    const val EXPORT_WIDTH = 1080
    const val EXPORT_HEIGHT = 1920

    /** Ab diesem Seitenverhältnis (Breite / Höhe) bleibt das ganze Foto sichtbar. */
    const val BLUR_FROM_RATIO = 0.8f

    /** Hinweis im Post: TikTok zeigt höchstens so viele Fotos. */
    const val MAX_PHOTOS = 35

    /** TikTok-Titel für Foto-Posts. */
    const val TITLE_MAX_CHARS = 90

    sealed interface Layout {
        /** Ausschnitt (normiert) füllt das 9:16-Bild. */
        data class Fill(val crop: SmartCrop.Rect) : Layout

        /** Das ganze Foto mittig, darum herum unscharfer Hintergrund. */
        data object Blur : Layout
    }

    /**
     * @param width, height Bildgröße nach EXIF-Drehung
     * @param instagram 4:5-Ausschnitt des Posts (normiert)
     * @param faces Gesichter, normiert 0..1
     */
    fun layout(width: Int, height: Int, instagram: SmartCrop.Rect, faces: List<SmartCrop.Rect>): Layout {
        if (width <= 0 || height <= 0) return Layout.Blur
        if (width.toFloat() / height >= BLUR_FROM_RATIO) return Layout.Blur
        val cw = (instagram.right - instagram.left).coerceIn(0.01f, 1f)
        val ch = (instagram.bottom - instagram.top).coerceIn(0.01f, 1f)
        val regionW = max(1, (cw * width).roundToInt())
        val regionH = max(1, (ch * height).roundToInt())
        // Gesichter in Koordinaten des Instagram-Ausschnitts (nur, was darin liegt).
        val inside = faces.mapNotNull { f ->
            val l = ((f.left - instagram.left) / cw).coerceIn(0f, 1f)
            val t = ((f.top - instagram.top) / ch).coerceIn(0f, 1f)
            val r = ((f.right - instagram.left) / cw).coerceIn(0f, 1f)
            val b = ((f.bottom - instagram.top) / ch).coerceIn(0f, 1f)
            if (r - l > 0.001f && b - t > 0.001f) SmartCrop.Rect(l, t, r, b) else null
        }
        val sub = SmartCrop.crop(regionW, regionH, ASPECT, inside)
        return Layout.Fill(
            SmartCrop.Rect(
                instagram.left + sub.left * cw,
                instagram.top + sub.top * ch,
                instagram.left + sub.right * cw,
                instagram.top + sub.bottom * ch,
            ),
        )
    }

    /**
     * Weichzeichnen (dreifacher Box-Blur, horizontal und vertikal) für den
     * Hintergrund. Arbeitet auf einem kleinen Bild, das danach hochskaliert wird.
     */
    fun blur(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
        if (radius < 1 || width < 2 || height < 2) return pixels.copyOf()
        var src = pixels.copyOf()
        var tmp = IntArray(src.size)
        repeat(3) {
            boxPass(src, tmp, width, height, radius, horizontal = true)
            boxPass(tmp, src, width, height, radius, horizontal = false)
        }
        return src
    }

    private fun boxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val div = 2 * r + 1
        for (line in 0 until lines) {
            fun idx(i: Int): Int {
                val c = i.coerceIn(0, len - 1)
                return if (horizontal) line * w + c else c * w + line
            }
            var a = 0; var red = 0; var g = 0; var b = 0
            for (i in -r..r) {
                val p = src[idx(i)]
                a += p ushr 24; red += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
            }
            for (i in 0 until len) {
                dst[idx(i)] = ((a / div) shl 24) or ((red / div) shl 16) or ((g / div) shl 8) or (b / div)
                val out = src[idx(i - r)]
                val inn = src[idx(i + r + 1)]
                a += (inn ushr 24) - (out ushr 24)
                red += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    /** Titel auf [TITLE_MAX_CHARS] kürzen, möglichst an einer Wortgrenze. */
    fun shortenTitle(title: String): String {
        val t = title.trim().replace(Regex("\\s+"), " ")
        if (t.length <= TITLE_MAX_CHARS) return t
        val cut = t.take(TITLE_MAX_CHARS - 1)
        val space = cut.lastIndexOf(' ')
        return (if (space >= TITLE_MAX_CHARS / 2) cut.take(space) else cut).trimEnd(',', ';', ':', ' ', '-') + "…"
    }
}
