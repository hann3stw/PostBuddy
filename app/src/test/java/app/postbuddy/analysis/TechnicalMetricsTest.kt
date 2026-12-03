package app.postbuddy.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TechnicalMetricsTest {

    private val w = 512
    private val h = 384

    private fun gray(v: Int): Int {
        val c = v.coerceIn(0, 255)
        return (0xFF shl 24) or (c shl 16) or (c shl 8) or c
    }

    /** Detailreiches "Foto": Rauschen-freie Textur aus Rechtecken und Linien. */
    private fun texture(seed: Int = 1): IntArray {
        val rnd = Random(seed)
        val img = IntArray(w * h) { gray(128) }
        repeat(400) {
            val x0 = rnd.nextInt(w); val y0 = rnd.nextInt(h)
            val rw = 4 + rnd.nextInt(40); val rh = 4 + rnd.nextInt(40)
            val v = 30 + rnd.nextInt(190)
            for (y in y0 until minOf(h, y0 + rh)) for (x in x0 until minOf(w, x0 + rw)) img[y * w + x] = gray(v)
        }
        return img
    }

    /** Box-Blur mit Radius r (simuliert Fehlfokus/Verwacklung). */
    private fun blur(src: IntArray, r: Int): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0; var n = 0
            for (dy in -r..r) for (dx in -r..r) {
                val xx = (x + dx).coerceIn(0, w - 1); val yy = (y + dy).coerceIn(0, h - 1)
                s += src[yy * w + xx] and 0xFF; n++
            }
            out[y * w + x] = gray(s / n)
        }
        return out
    }

    private fun score(img: IntArray) = TechnicalMetrics.compute(img, w, h).let {
        it to TechnicalScoring.score(it, FaceStats.NONE, fromRawPreview = false)
    }

    @Test
    fun `scharfes Bild bekommt hohen, verwackeltes niedrigen Schaerfewert`() {
        val sharpImg = texture()
        val (mSharp, sSharp) = score(sharpImg)
        val (mBlur, sBlur) = score(blur(sharpImg, 4))
        assertTrue("Laplace scharf ${mSharp.sharpness} > unscharf ${mBlur.sharpness}", mSharp.sharpness > 5 * mBlur.sharpness)
        assertTrue("Schärfe-Score scharf=${sSharp.sharpness}", sSharp.sharpness > 0.8f)
        assertTrue("Schärfe-Score unscharf=${sBlur.sharpness}", sBlur.sharpness < 0.35f)
        assertTrue(TechFlags.has(sBlur.flags, TechFlags.BLURRY))
        assertFalse(TechFlags.has(sSharp.flags, TechFlags.BLURRY))
    }

    @Test
    fun `Portraet mit unscharfem Hintergrund gilt als scharf`() {
        // Nur ein Viertel des Bildes ist scharf (Motiv), der Rest stark weich.
        val sharpImg = texture()
        val img = blur(sharpImg, 6)
        for (y in h / 4 until h / 2) for (x in w / 4 until w / 2) img[y * w + x] = sharpImg[y * w + x]
        val (_, s) = score(img)
        assertFalse("Schärfe=${s.sharpness}", TechFlags.has(s.flags, TechFlags.BLURRY))
    }

    @Test
    fun `ausgefressenes Bild wird als ueberbelichtet erkannt`() {
        val img = texture().map { gray(((it and 0xFF) * 2.2).toInt()) }.toIntArray()
        val (m, s) = score(img)
        assertTrue("Lichter=${m.highlightsClipped}", m.highlightsClipped > 0.2f)
        assertTrue(TechFlags.has(s.flags, TechFlags.OVEREXPOSED))
        assertTrue("Belichtung=${s.exposure}", s.exposure < 0.4f)
    }

    @Test
    fun `sehr dunkles Bild wird als unterbelichtet erkannt`() {
        val img = texture().map { gray(((it and 0xFF) * 0.15).toInt()) }.toIntArray()
        val (_, s) = score(img)
        assertTrue(TechFlags.has(s.flags, TechFlags.UNDEREXPOSED))
    }

    @Test
    fun `normal belichtetes Bild hat volle Belichtungspunkte`() {
        val (_, s) = score(texture())
        assertEquals(1f, s.exposure, 0.05f)
    }

    @Test
    fun `Rauschschaetzung trifft bekanntes Rauschen ungefaehr`() {
        val rnd = java.util.Random(7)
        val clean = IntArray(w * h) { i -> gray(60 + (i % w) * 120 / w) } // weicher Verlauf
        val noisy = IntArray(w * h) { i -> gray(((clean[i] and 0xFF) + rnd.nextGaussian() * 8).toInt()) }
        val sigmaClean = TechnicalMetrics.compute(clean, w, h).noiseSigma
        val sigmaNoisy = TechnicalMetrics.compute(noisy, w, h).noiseSigma
        assertTrue("sauber=$sigmaClean", sigmaClean < 1f)
        assertEquals(8f, sigmaNoisy, 2.5f)
        val s = TechnicalScoring.score(TechnicalMetrics.compute(noisy, w, h), FaceStats.NONE, false)
        assertTrue(TechFlags.has(s.flags, TechFlags.NOISY))
    }

    @Test
    fun `geschlossene Augen halbieren den Gesamtwert`() {
        val m = TechnicalMetrics.compute(texture(), w, h)
        val open = TechnicalScoring.score(m, FaceStats(1, 0, 0.8f, 0.1f), false)
        val closed = TechnicalScoring.score(m, FaceStats(1, 1, 0.8f, 0.1f), false)
        assertEquals(open.total * 0.5f, closed.total, 0.001f)
        assertTrue(TechFlags.has(closed.flags, TechFlags.EYES_CLOSED))
    }
}
