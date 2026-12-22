package app.postbuddy.place

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.util.Locale

class PhotoMomentTest {

    private val lisbon = Place("Lisbon", "PT")
    private val sintra = Place("Sintra", "PT")

    private fun moment(time: String?, place: Place?) = PhotoMoment(time?.let(LocalDateTime::parse), place)

    @Test
    fun `exif time is read, nonsense is ignored`() {
        assertEquals("2026-08-15T18:42", PhotoMoment.localTime("2026:08:15 18:42:10").toString())
        assertNull(PhotoMoment.localTime("0000:00:00 00:00:00"))
        assertNull(PhotoMoment.localTime("1970:01:01 00:00:00"))
        assertNull(PhotoMoment.localTime("    "))
        assertNull(PhotoMoment.localTime(null))
    }

    @Test
    fun `stored time survives a round trip`() {
        val t = PhotoMoment.localTime("2026:08:15 18:00:00")
        assertEquals(t, PhotoMoment.parse(t.toString()))
    }

    @Test
    fun `summary names the day and the place`() {
        val list = listOf(moment("2026-08-15T10:00", lisbon), moment("2026-08-15T21:30", lisbon))
        assertEquals("When: Saturday, 15 August 2026\nWhere: Lissabon, Portugal", PhotoMoment.summary(list, Locale.GERMAN))
        // Ein Ort → nicht bei jedem Bild wiederholen.
        assertEquals(listOf("morning", "night"), PhotoMoment.perPhoto(list, Locale.GERMAN))
    }

    @Test
    fun `several days and places`() {
        val list = listOf(
            moment("2026-08-12T12:00", sintra), moment("2026-08-14T18:00", lisbon), moment(null, lisbon), moment(null, null),
        )
        assertEquals("When: 12 August to 14 August 2026\nWhere: Lisbon, Portugal; Sintra, Portugal", PhotoMoment.summary(list, Locale.ENGLISH))
        assertEquals(listOf("midday, Sintra", "evening, Lisbon", "Lisbon", ""), PhotoMoment.perPhoto(list, Locale.ENGLISH))
    }

    @Test
    fun `near and in the same town count as one place`() {
        val list = listOf(moment(null, sintra.copy(near = true)), moment(null, sintra), moment(null, Place(null, "PT")))
        assertEquals(listOf(sintra), PhotoMoment.places(list))
        assertEquals("Where: near Sintra, Portugal", PhotoMoment.summary(list.take(1), Locale.ENGLISH))
    }

    @Test
    fun `nothing known gives an empty summary`() {
        assertEquals("", PhotoMoment.summary(listOf(moment(null, null)), Locale.GERMAN))
    }
}
