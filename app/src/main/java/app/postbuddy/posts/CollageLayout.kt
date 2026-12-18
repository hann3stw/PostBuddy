package app.postbuddy.posts

import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Raster für die Collage "Freunden zeigen": alle Bilder eines Posts in
 * Post-Reihenfolge (zeilenweise von links nach rechts), eine unvollständige
 * letzte Zeile wird mittig gesetzt.
 */
object CollageLayout {
    data class Tile(val left: Int, val top: Int, val width: Int, val height: Int)

    data class Layout(val width: Int, val height: Int, val columns: Int, val tiles: List<Tile>)

    /** Spalten je nach Bildzahl: wenige Bilder groß, viele kompakt. */
    fun columns(count: Int): Int = when {
        count <= 1 -> 1
        count == 2 || count == 4 -> 2
        count <= 9 -> 3
        count <= 16 -> 4
        else -> 5
    }

    /**
     * @param aspect Breite / Höhe eines Bildes (4:5 für Instagram, 9:16 für TikTok)
     * @param width Gesamtbreite; ab 4 Spalten wird sie vergrößert, damit die Bilder erkennbar bleiben
     */
    fun layout(count: Int, aspect: Float, width: Int = BASE_WIDTH, gap: Int = GAP): Layout {
        val n = count.coerceAtLeast(0)
        val cols = columns(n)
        val w = if (cols >= 4) WIDE_WIDTH else width
        val rows = if (n == 0) 0 else ceil(n / cols.toFloat()).toInt()
        val tileW = (w - gap * (cols + 1)) / cols
        val tileH = (tileW / aspect).roundToInt()
        val tiles = (0 until n).map { i ->
            val row = i / cols
            val col = i % cols
            val inRow = if (row == rows - 1) n - row * cols else cols
            // Unvollständige letzte Zeile mittig.
            val rowWidth = inRow * tileW + (inRow - 1) * gap
            val start = (w - rowWidth) / 2
            Tile(start + col * (tileW + gap), gap + row * (tileH + gap), tileW, tileH)
        }
        val height = if (rows == 0) gap * 2 else gap + rows * (tileH + gap)
        return Layout(w, height, cols, tiles)
    }

    const val BASE_WIDTH = 1080
    const val WIDE_WIDTH = 1440
    const val GAP = 12
}
