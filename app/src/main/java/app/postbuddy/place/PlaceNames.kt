package app.postbuddy.place

import java.util.Locale

/**
 * Anzeigenamen für Orte. GeoNames führt Städte unter einem Namen (meist dem
 * englischen); hier stehen die üblichen deutschen bzw. englischen Namen.
 * Ländernamen kommen aus dem System.
 */
object PlaceNames {

    private val GERMAN = mapOf(
        "DE|Munich" to "München", "DE|Nuremberg" to "Nürnberg", "AT|Vienna" to "Wien",
        "IT|Rome" to "Rom", "IT|Milan" to "Mailand", "IT|Venice" to "Venedig", "IT|Florence" to "Florenz",
        "IT|Naples" to "Neapel", "IT|Genoa" to "Genua", "IT|Bolzano" to "Bozen", "IT|Merano" to "Meran",
        "IT|Bressanone" to "Brixen", "IT|Siracusa" to "Syrakus", "IT|Trento" to "Trient", "IT|Trieste" to "Triest",
        "IT|Vipiteno" to "Sterzing", "IT|Brunico" to "Bruneck", "IT|Caldaro sulla Strada del Vino" to "Kaltern",
        "PT|Lisbon" to "Lissabon", "ES|Zaragoza" to "Saragossa", "FR|Strasbourg" to "Straßburg", "FR|Nice" to "Nizza",
        "CH|Geneva" to "Genf", "CZ|Prague" to "Prag", "CZ|Karlovy Vary" to "Karlsbad", "CZ|Brno" to "Brünn",
        "CZ|České Budějovice" to "Budweis", "CZ|Mariánské Lázně" to "Marienbad",
        "PL|Warsaw" to "Warschau", "PL|Gdańsk" to "Danzig", "PL|Kraków" to "Krakau", "PL|Wrocław" to "Breslau",
        "PL|Poznań" to "Posen", "PL|Szczecin" to "Stettin",
        "DK|Copenhagen" to "Kopenhagen", "SE|Gothenburg" to "Göteborg",
        "BE|Brussels" to "Brüssel", "BE|Brugge" to "Brügge", "BE|Antwerp" to "Antwerpen", "BE|Liège" to "Lüttich",
        "BE|Ostend" to "Ostende", "NL|The Hague" to "Den Haag",
        "GR|Athens" to "Athen", "GR|Corfu" to "Korfu", "RU|Moscow" to "Moskau", "RU|Saint Petersburg" to "Sankt Petersburg",
        "RO|Bucharest" to "Bukarest", "RS|Belgrade" to "Belgrad", "CN|Beijing" to "Peking", "HK|Hong Kong" to "Hongkong",
        "JP|Tokyo" to "Tokio", "SG|Singapore" to "Singapur", "EG|Cairo" to "Kairo", "MA|Marrakesh" to "Marrakesch",
        "MA|Tangier" to "Tanger", "CU|Havana" to "Havanna", "MX|Mexico City" to "Mexiko-Stadt", "IN|New Delhi" to "Neu-Delhi",
        "VN|Ho Chi Minh City" to "Ho-Chi-Minh-Stadt", "LU|Luxembourg" to "Luxemburg", "CY|Nicosia" to "Nikosia",
        "ZA|Cape Town" to "Kapstadt", "VA|Vatican City" to "Vatikanstadt", "GE|Tbilisi" to "Tiflis", "AM|Yerevan" to "Eriwan",
    )

    private val ENGLISH = mapOf(
        "DE|Köln" to "Cologne", "DE|Hannover" to "Hanover", "CH|Zürich" to "Zurich", "CH|Luzern" to "Lucerne",
        "BE|Brugge" to "Bruges", "BE|Gent" to "Ghent", "PL|Kraków" to "Krakow", "PL|Gdańsk" to "Gdansk",
        "ES|Sevilla" to "Seville", "IS|Reykjavík" to "Reykjavik", "MA|Fes" to "Fez", "IT|Siracusa" to "Syracuse",
    )

    /** In beiden Sprachen üblicher als der GeoNames-Name. */
    private val COMMON = mapOf(
        "US|New York City" to "New York", "GR|Irákleion" to "Heraklion", "GR|Thessaloníki" to "Thessaloniki",
        "DK|Århus" to "Aarhus", "TR|İzmir" to "Izmir",
    )

    fun city(name: String, country: String, locale: Locale): String {
        val key = "$country|$name"
        return (if (locale.language == "de") GERMAN[key] else ENGLISH[key]) ?: COMMON[key] ?: name
    }

    fun country(code: String, locale: Locale): String =
        runCatching { Locale.Builder().setRegion(code).build().getDisplayCountry(locale) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: code

    /** Nur der Ort, z. B. "Lissabon" oder "bei Grainau"; ohne Ort das Land. */
    fun short(place: Place, locale: Locale): String {
        val name = place.name ?: return country(place.country, locale)
        val city = city(name, place.country, locale)
        return if (place.near) (if (locale.language == "de") "bei " else "near ") + city else city
    }

    /** Mit Land, z. B. "Lissabon, Portugal". */
    fun label(place: Place, locale: Locale): String {
        val short = short(place, locale)
        val country = country(place.country, locale)
        return if (short == country) country else "$short, $country"
    }
}
