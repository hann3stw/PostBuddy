package app.postbuddy.analysis

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Rohe technische Messwerte eines Bildes. Sie werden unverändert gespeichert;
 * die Scores (0..1) berechnet [TechnicalScoring] daraus. So lassen sich die
 * Schwellenwerte später neu kalibrieren, ohne jedes Bild neu zu dekodieren.
 */
data class RawMetrics(
    /** Laplace-Varianz der schärfsten Bildbereiche (höher = schärfer). */
    val sharpness: Float,
    /** Laplace-Varianz über das ganze Bild (nur zur Info). */
    val sharpnessGlobal: Float,
    /** Anteil ausgefressener Pixel (Helligkeit ≥ 250), 0..1. */
    val highlightsClipped: Float,
    /** Anteil abgesoffener Pixel (Helligkeit ≤ 5), 0..1. */
    val shadowsCrushed: Float,
    /** Mittlere Helligkeit 0..255. */
    val meanLuma: Float,
    /** Geschätzte Standardabweichung des Bildrauschens (Helligkeitsstufen). */
    val noiseSigma: Float,
    /** Mittlere Farbe 0..1 – für die einheitliche Farbstimmung eines Posts (Etappe 4). */
    val meanR: Float,
    val meanG: Float,
    val meanB: Float,
    /** Mittlere Sättigung 0..1. */
    val meanSaturation: Float,
)

/**
 * Berechnet [RawMetrics] aus ARGB-Pixeln (wie von Bitmap.getPixels geliefert).
 * Reines Kotlin ohne Android-Abhängigkeiten.
 */
object TechnicalMetrics {

    /** Rasterteilung für die lokale Schärfe (Motiv darf scharf, Hintergrund unscharf sein). */
    private const val GRID = 4
    /** Mittelwert der so vielen schärfsten Kacheln ergibt den Schärfewert. */
    private const val TOP_TILES = 3

    fun compute(pixels: IntArray, width: Int, height: Int): RawMetrics {
        require(pixels.size >= width * height && width >= 8 && height >= 8) { "Bild zu klein" }
        val n = width * height
        val luma = FloatArray(n)
        val histogram = IntArray(256)
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumSat = 0.0

        for (i in 0 until n) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = 0.299f * r + 0.587f * g + 0.114f * b
            luma[i] = y
            histogram[y.toInt().coerceIn(0, 255)]++
            sumR += r
            sumG += g
            sumB += b
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            sumSat += if (mx == 0) 0.0 else (mx - mn).toDouble() / mx
        }

        val (sharpTop, sharpGlobal) = laplacianSharpness(luma, width, height)
        return RawMetrics(
            sharpness = sharpTop,
            sharpnessGlobal = sharpGlobal,
            highlightsClipped = (250..255).sumOf { histogram[it] }.toFloat() / n,
            shadowsCrushed = (0..5).sumOf { histogram[it] }.toFloat() / n,
            meanLuma = luma.average().toFloat(),
            noiseSigma = estimateNoise(luma, width, height),
            meanR = (sumR / n / 255.0).toFloat(),
            meanG = (sumG / n / 255.0).toFloat(),
            meanB = (sumB / n / 255.0).toFloat(),
            meanSaturation = (sumSat / n).toFloat(),
        )
    }

    /**
     * Schärfe = Varianz des Laplace-Filters (Kernel 0 1 0 / 1 -4 1 / 0 1 0).
     * Unscharfe Bilder haben kaum Kanten → geringe Varianz. Weil bei Porträts
     * nur das Motiv scharf ist, zählen die schärfsten Kacheln eines 4×4-Rasters.
     */
    internal fun laplacianSharpness(luma: FloatArray, w: Int, h: Int): Pair<Float, Float> {
        val tileSum = DoubleArray(GRID * GRID)
        val tileSq = DoubleArray(GRID * GRID)
        val tileCount = IntArray(GRID * GRID)
        var gSum = 0.0
        var gSq = 0.0
        var gCount = 0

        for (y in 1 until h - 1) {
            val ty = min(GRID - 1, y * GRID / h)
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                val lap = (luma[i - 1] + luma[i + 1] + luma[i - w] + luma[i + w] - 4f * luma[i]).toDouble()
                val t = ty * GRID + min(GRID - 1, x * GRID / w)
                tileSum[t] += lap
                tileSq[t] += lap * lap
                tileCount[t]++
                gSum += lap
                gSq += lap * lap
                gCount++
            }
        }
        val tileVar = (0 until GRID * GRID).filter { tileCount[it] > 0 }.map {
            val mean = tileSum[it] / tileCount[it]
            tileSq[it] / tileCount[it] - mean * mean
        }.sortedDescending()
        val top = tileVar.take(TOP_TILES).average()
        val gMean = gSum / gCount
        return top.toFloat() to (gSq / gCount - gMean * gMean).toFloat()
    }

    /**
     * Rauschschätzung nach Immerkær (1996): Faltung mit einem Kernel, der
     * Bildstrukturen weitgehend auslöscht und vor allem Rauschen übrig lässt.
     * Starke Kanten (oberste 10 % der Gradienten) werden ausgeklammert, damit
     * Details nicht als Rauschen zählen.
     */
    internal fun estimateNoise(luma: FloatArray, w: Int, h: Int): Float {
        val count = (w - 2) * (h - 2)
        val grad = FloatArray(count)
        val resp = FloatArray(count)
        var k = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val a = luma[i - w - 1]; val b = luma[i - w]; val c = luma[i - w + 1]
                val d = luma[i - 1]; val e = luma[i]; val f = luma[i + 1]
                val g = luma[i + w - 1]; val hh = luma[i + w]; val ii = luma[i + w + 1]
                // Sobel-Gradient (Betragssumme reicht als Kantenmaß)
                val gx = (c + 2 * f + ii) - (a + 2 * d + g)
                val gy = (g + 2 * hh + ii) - (a + 2 * b + c)
                grad[k] = abs(gx) + abs(gy)
                // Immerkær-Kernel: 1 -2 1 / -2 4 -2 / 1 -2 1
                resp[k] = abs(a - 2 * b + c - 2 * d + 4 * e - 2 * f + g - 2 * hh + ii)
                k++
            }
        }
        val edgeThreshold = percentile(grad, 0.90f)
        var sum = 0.0
        var used = 0
        for (j in 0 until count) {
            if (grad[j] <= edgeThreshold) {
                sum += resp[j]
                used++
            }
        }
        if (used == 0) return 0f
        return (sqrt(Math.PI / 2.0) * sum / (6.0 * used)).toFloat()
    }

    /** Näherungsweises Perzentil über ein Histogramm (schnell, ohne Sortieren). */
    private fun percentile(values: FloatArray, p: Float): Float {
        var maxV = 0f
        for (v in values) if (v > maxV) maxV = v
        if (maxV == 0f) return 0f
        val bins = 1024
        val hist = IntArray(bins)
        for (v in values) hist[min(bins - 1, (v / maxV * (bins - 1)).toInt())]++
        val target = (values.size * p).toInt()
        var acc = 0
        for (bIdx in 0 until bins) {
            acc += hist[bIdx]
            if (acc >= target) return (bIdx + 1).toFloat() / bins * maxV
        }
        return maxV
    }
}
