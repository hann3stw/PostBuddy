package app.postbuddy.posts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokFrameTest {

    private val full = SmartCrop.Rect(0f, 0f, 1f, 1f)

    @Test
    fun landscapeKeepsWholePhotoOnBlur() {
        assertEquals(TikTokFrame.Layout.Blur, TikTokFrame.layout(4000, 3000, full, emptyList()))
        assertEquals(TikTokFrame.Layout.Blur, TikTokFrame.layout(3000, 3000, full, emptyList()))
    }

    @Test
    fun portraitFillsNineBySixteenInsideInstagramCrop() {
        // 3:4-Hochformat, Instagram-Ausschnitt 4:5 (volle Breite).
        val ig = SmartCrop.crop(3000, 4000, PostRules.ASPECT, emptyList())
        val layout = TikTokFrame.layout(3000, 4000, ig, emptyList()) as TikTokFrame.Layout.Fill
        val c = layout.crop
        val ratio = (c.right - c.left) * 3000 / ((c.bottom - c.top) * 4000)
        assertEquals(TikTokFrame.ASPECT, ratio, 0.01f)
        assertTrue(c.left >= ig.left - 1e-4f && c.right <= ig.right + 1e-4f)
        assertTrue(c.top >= ig.top - 1e-4f && c.bottom <= ig.bottom + 1e-4f)
        // Gleiche Höhe wie der Instagram-Ausschnitt.
        assertEquals(ig.bottom - ig.top, c.bottom - c.top, 0.01f)
    }

    @Test
    fun portraitKeepsFaceAtTheEdgeInFrame() {
        val face = SmartCrop.Rect(0.05f, 0.3f, 0.2f, 0.4f)
        val layout = TikTokFrame.layout(3000, 4000, full, listOf(face)) as TikTokFrame.Layout.Fill
        assertTrue(layout.crop.left <= face.left + 1e-4f)
        assertTrue(layout.crop.right >= face.right - 1e-4f)
    }

    @Test
    fun zoomedInstagramCropIsRespected() {
        val zoomed = SmartCrop.Rect(0.5f, 0.5f, 0.9f, 0.875f) // 4:5 bei 3:4-Bild
        val c = (TikTokFrame.layout(3000, 4000, zoomed, emptyList()) as TikTokFrame.Layout.Fill).crop
        assertTrue(c.left >= 0.5f - 1e-4f && c.right <= 0.9f + 1e-4f)
    }

    @Test
    fun blurKeepsUniformImageUniform() {
        val px = IntArray(20 * 10) { 0xFF336699.toInt() }
        val out = TikTokFrame.blur(px, 20, 10, 3)
        assertTrue(out.all { it == 0xFF336699.toInt() })
    }

    @Test
    fun blurSpreadsASinglePoint() {
        val px = IntArray(21 * 21) { 0xFF000000.toInt() }
        px[10 * 21 + 10] = 0xFFFFFFFF.toInt()
        val out = TikTokFrame.blur(px, 21, 21, 2)
        val center = out[10 * 21 + 10] and 0xFF
        val near = out[10 * 21 + 12] and 0xFF
        assertTrue(center in 1..254)
        assertTrue(near in 1..center)
    }

    @Test
    fun shortTitlesStayAndLongOnesAreCutAtAWord() {
        assertEquals("Kurz und gut", TikTokFrame.shortenTitle("  Kurz   und gut "))
        val long = "Das ist ein ziemlich langer Titel, der eindeutig viel zu lang für TikTok ist und deshalb gekürzt wird"
        val short = TikTokFrame.shortenTitle(long)
        assertTrue(short.length <= TikTokFrame.TITLE_MAX_CHARS)
        assertTrue(short.endsWith("…"))
        assertTrue(long.startsWith(short.removeSuffix("…")))
    }
}
