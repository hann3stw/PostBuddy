package app.postbuddy.place

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Wann und wo ein Foto entstand (Ortszeit; beides kann fehlen). */
data class PhotoMoment(val time: LocalDateTime?, val place: Place?) {

    /** Tageszeit auf Englisch (die Prompts sind englisch). */
    val timeOfDay: String?
        get() = when (time?.hour) {
            null -> null
            in 5..10 -> "morning"
            in 11..13 -> "midday"
            in 14..16 -> "afternoon"
            in 17..20 -> "evening"
            else -> "night"
        }

    companion object {
        private val EXIF = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.US)

        /** EXIF-Zeit "2026:08:15 18:42:10" → Ortszeit; leere und unsinnige Werte → null. */
        fun localTime(raw: String?): LocalDateTime? =
            runCatching { LocalDateTime.parse(raw.orEmpty().trim().take(19), EXIF) }.getOrNull()
                ?.takeIf { it.year >= 1990 }
                ?.truncatedTo(ChronoUnit.MINUTES)

        /** Gespeicherte Ortszeit. */
        fun parse(text: String?): LocalDateTime? = text?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

        /**
         * Die häufigsten Orte, gleich häufige in Post-Reihenfolge. "bei X" und
         * "X" zählen als ein Ort; nur das Land steht da, wenn es sonst nichts gibt.
         */
        fun places(moments: List<PhotoMoment>, max: Int = MAX_PLACES): List<Place> {
            val groups = moments.mapNotNull { it.place }.groupBy { it.name to it.country }.values
            val named = groups.filter { it.first().name != null }
            return named.ifEmpty { groups.toList() }.sortedByDescending { it.size }.take(max)
                .map { same -> same.first().copy(near = same.all { it.near }) }
        }

        /**
         * Datum und Orte aller Bilder eines Posts als Zeilen für den Prompt.
         * [names] = Sprache der Ortsnamen (wie die Caption).
         */
        fun summary(moments: List<PhotoMoment>, names: Locale): String {
            val lines = ArrayList<String>()
            val days = moments.mapNotNull { it.time?.toLocalDate() }
            if (days.isNotEmpty()) lines += "When: " + period(days.min(), days.max())
            val places = places(moments)
            if (places.isNotEmpty()) lines += "Where: " + places.joinToString("; ") { forPrompt(it, names) }
            return lines.joinToString("\n")
        }

        /** Hinweise zu jedem Bild, z. B. "evening, Sintra" – der Ort nur, wenn es mehrere gibt. */
        fun perPhoto(moments: List<PhotoMoment>, names: Locale): List<String> {
            val severalPlaces = moments.mapNotNull { it.place?.name }.distinct().size > 1
            return moments.map { m ->
                listOfNotNull(
                    m.timeOfDay,
                    m.place?.takeIf { severalPlaces && it.name != null }?.let { forPrompt(it, names, withCountry = false) },
                ).joinToString(", ")
            }
        }

        private fun forPrompt(place: Place, names: Locale, withCountry: Boolean = true): String {
            val inside = place.copy(near = false)
            val text = if (withCountry) PlaceNames.label(inside, names) else PlaceNames.short(inside, names)
            return if (place.near && place.name != null) "near $text" else text
        }

        private fun period(first: LocalDate, last: LocalDate): String {
            fun f(pattern: String, d: LocalDate) = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(d)
            return when {
                first == last -> f("EEEE, d MMMM yyyy", first)
                ChronoUnit.DAYS.between(first, last) <= 31 -> "${f("d MMMM", first)} to ${f("d MMMM yyyy", last)}"
                else -> "${f("MMMM yyyy", first)} to ${f("MMMM yyyy", last)}"
            }
        }

        private const val MAX_PLACES = 3
    }
}
