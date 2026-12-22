package app.postbuddy.place

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Ein Ort. [name] wie in GeoNames (für die Anzeige siehe [PlaceNames]), null = nur das Land ist bekannt. */
data class Place(
    val name: String?,
    /** Ländercode, z. B. "PT". */
    val country: String,
    /** true = in der Nähe von [name], nicht darin. */
    val near: Boolean = false,
)

/**
 * Findet zu GPS-Koordinaten den Ort – ohne Internet, mit einer Ortsliste in
 * der APK (GeoNames, Orte ab 500 Einwohnern; erzeugt mit tools/build_places.py).
 *
 * Regel: Liegt der Punkt in einer Stadt, zählt die größte (Kreuzberg →
 * Berlin). Wie weit eine Stadt reicht, ergibt sich aus der Einwohnerzahl.
 * Sonst der nächste Ort: bis 3 km "in", bis 20 km "bei".
 */
class PlaceIndex private constructor(
    /** Tausendstel Grad ab −90, aufsteigend. */
    private val lat: IntArray,
    /** Tausendstel Grad ab −180. */
    private val lon: IntArray,
    private val population: ByteArray,
    private val country: ByteArray,
    private val nameStart: IntArray,
    private val names: ByteArray,
    private val countries: List<String>,
) {
    val size get() = lat.size

    fun find(latitude: Double, longitude: Double): Place? {
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        val scale = KM_PER_DEGREE * cos(latitude * PI / 180)
        val centerLat = (latitude + 90) * 1000
        val band = (MAX_COUNTRY_KM / KM_PER_DEGREE * 1000).roundToInt()

        var city = -1
        var cityPopulation = -1
        var closest = -1
        var closestScore = Double.MAX_VALUE
        var closestKm = 0.0
        var i = lowerBound(centerLat.roundToInt() - band)
        while (i < lat.size && lat[i] <= centerLat + band) {
            val dy = (lat[i] - centerLat) / 1000 * KM_PER_DEGREE
            var degrees = lon[i] / 1000.0 - 180 - longitude
            if (degrees > 180) degrees -= 360 else if (degrees < -180) degrees += 360
            val km = hypot(dy, degrees * scale)
            if (km <= MAX_COUNTRY_KM) {
                val p = population[i].toInt() and 0xFF
                val radius = radiusKm(p)
                if (km <= radius.coerceIn(MIN_RADIUS_KM, MAX_RADIUS_KM) && p > cityPopulation) {
                    city = i
                    cityPopulation = p
                }
                // Bekanntere Orte dürfen etwas weiter weg sein als ein Weiler.
                val score = km / (1 + radius)
                if (score < closestScore) {
                    closest = i
                    closestScore = score
                    closestKm = km
                }
            }
            i++
        }
        return when {
            city >= 0 -> Place(name(city), countryOf(city))
            closest < 0 -> null
            closestKm <= MAX_NEAR_KM -> Place(name(closest), countryOf(closest), near = closestKm > IN_KM)
            else -> Place(null, countryOf(closest))
        }
    }

    private fun name(i: Int) = String(names, nameStart[i], nameStart[i + 1] - nameStart[i], Charsets.UTF_8)

    private fun countryOf(i: Int) = countries[country[i].toInt() and 0xFF]

    private fun lowerBound(value: Int): Int {
        var lo = 0
        var hi = lat.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (lat[mid] < value) lo = mid + 1 else hi = mid
        }
        return lo
    }

    companion object {
        const val ASSET = "places/places.bin"
        private const val KM_PER_DEGREE = 111.2
        /** Typische Einwohner pro km² einer Stadt. */
        private const val DENSITY = 2500.0
        private const val MIN_RADIUS_KM = 1.5
        private const val MAX_RADIUS_KM = 35.0
        private const val IN_KM = 3.0
        private const val MAX_NEAR_KM = 20.0
        /** Weiter weg (offenes Meer) gilt auch das Land nicht mehr. */
        private const val MAX_COUNTRY_KM = 50.0

        /** Einwohner sind als 10·log2(n + 1) gespeichert. */
        private fun radiusKm(population: Int): Double = sqrt((2.0.pow(population / 10.0) - 1) / (PI * DENSITY))

        /** Liest das Format von tools/build_places.py. */
        fun parse(bytes: ByteArray): PlaceIndex {
            val b = ByteBuffer.wrap(bytes)
            val magic = ByteArray(4).also(b::get)
            require(String(magic, Charsets.US_ASCII) == "PBPL" && b.get().toInt() == 1) { "Unbekannte Ortsliste" }
            val n = b.getInt()
            val countries = List(b.getInt()) { String(byteArrayOf(b.get(), b.get()), Charsets.US_ASCII) }
            val lat = IntArray(n)
            var previous = 0
            for (i in 0 until n) {
                // Abstand zum vorigen Breitengrad, 7 Bit pro Byte.
                var shift = 0
                var delta = 0
                while (true) {
                    val x = b.get().toInt()
                    delta = delta or ((x and 0x7F) shl shift)
                    if (x and 0x80 == 0) break
                    shift += 7
                }
                previous += delta
                lat[i] = previous
            }
            val lon = IntArray(n) {
                ((b.get().toInt() and 0xFF) shl 16) or ((b.get().toInt() and 0xFF) shl 8) or (b.get().toInt() and 0xFF)
            }
            val population = ByteArray(n).also(b::get)
            val country = ByteArray(n).also(b::get)
            val nameStart = IntArray(n + 1)
            for (i in 0 until n) nameStart[i + 1] = nameStart[i] + (b.get().toInt() and 0xFF)
            val names = ByteArray(nameStart[n]).also(b::get)
            return PlaceIndex(lat, lon, population, country, nameStart, names, countries)
        }
    }
}
