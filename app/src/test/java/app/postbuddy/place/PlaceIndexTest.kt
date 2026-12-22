package app.postbuddy.place

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** Prüft die echte Ortsliste aus der APK an bekannten Punkten. */
class PlaceIndexTest {

    companion object {
        private val index by lazy { PlaceIndex.parse(File("src/main/assets/${PlaceIndex.ASSET}").readBytes()) }
    }

    private fun de(lat: Double, lon: Double) = index.find(lat, lon)?.let { PlaceNames.label(it, Locale.GERMAN) }
    private fun en(lat: Double, lon: Double) = index.find(lat, lon)?.let { PlaceNames.label(it, Locale.ENGLISH) }

    @Test
    fun `list is complete`() = assertTrue(index.size > 200_000)

    @Test
    fun `a district belongs to its city`() {
        assertEquals("München, Deutschland", de(48.1374, 11.5755)) // Marienplatz
        assertEquals("Berlin, Deutschland", de(52.4990, 13.4030)) // Kreuzberg
        assertEquals("Lissabon, Portugal", de(38.6916, -9.2160)) // Belém
        assertEquals("New York, Vereinigte Staaten", de(40.7580, -73.9855)) // Times Square
    }

    @Test
    fun `names follow the language`() {
        assertEquals("Munich, Germany", en(48.1374, 11.5755))
        assertEquals("Cologne, Germany", en(50.9413, 6.9583))
        assertEquals("Köln, Deutschland", de(50.9413, 6.9583))
        assertEquals("Venedig, Italien", de(45.4341, 12.3388))
    }

    @Test
    fun `small and remote places`() {
        assertTrue(de(47.5622, 13.6493)!!.contains("Hallstatt"))
        assertEquals("bei Grainau, Deutschland", de(47.4560, 10.9750)) // Eibsee
    }

    @Test
    fun `open sea and invalid coordinates have no place`() {
        assertNull(index.find(56.0, 3.0)) // Nordsee
        assertNull(index.find(0.0, -30.0)) // Atlantik
        assertNull(index.find(Double.NaN, 11.0))
        assertNull(index.find(95.0, 11.0))
    }

    @Test
    fun `the date line is no border`() {
        // Egwekinot (Tschukotka) liegt bei −179,12°, der Punkt knapp auf der anderen Seite.
        assertEquals(Place(null, "RU"), index.find(66.32, 179.99))
    }
}
