package app.postbuddy.analysis

import kotlin.math.log10

/** Ergebnis der Gesichtserkennung, nur "prominente" Gesichter zählen. */
data class FaceStats(
    val faceCount: Int,
    /** Gesichter mit (wahrscheinlich) geschlossenen Augen. */
    val closedEyesCount: Int,
    /** Höchste Lächel-Wahrscheinlichkeit 0..1, oder null ohne Gesicht. */
    val maxSmile: Float?,
    /** Flächenanteil des größten Gesichts am Bild, 0..1. */
    val largestFaceArea: Float,
) {
    companion object {
        val NONE = FaceStats(0, 0, null, 0f)
    }
}

/** Kennzeichen für Auffälligkeiten (Bitmaske, in der Datenbank als Int gespeichert). */
object TechFlags {
    const val BLURRY = 1
    const val OVEREXPOSED = 2
    const val UNDEREXPOSED = 4
    const val NOISY = 8
    const val EYES_CLOSED = 16
    /** Bei RAW wurde die eingebettete Vorschau analysiert. */
    const val RAW_PREVIEW = 32

    fun has(flags: Int, flag: Int) = flags and flag != 0
}

data class TechnicalScore(
    val sharpness: Float,
    val exposure: Float,
    val noise: Float,
    /** Gesamtwert 0..1. */
    val total: Float,
    val flags: Int,
)

/**
 * Macht aus Rohmesswerten Scores von 0..1.
 *
 * Alle Schwellen sind Startwerte für Bilder mit ca. 1024 px Kantenlänge
 * (ungefähr die Auflösung, in der Instagram/TikTok Fotos zeigen). Wird hier
 * etwas geändert, [VERSION] erhöhen: Dann werden alle gespeicherten Scores aus
 * den Rohwerten neu berechnet, ohne die Bilder erneut zu laden.
 */
object TechnicalScoring {
    const val VERSION = 1

    // Schärfe: Laplace-Varianz, logarithmisch zwischen diesen Werten auf 0..1
    private const val SHARP_LOW = 20f
    private const val SHARP_HIGH = 400f
    private const val BLURRY_BELOW = 0.35f

    // Rauschen: Sigma in Helligkeitsstufen
    private const val NOISE_LOW = 2.5f
    private const val NOISE_HIGH = 10f
    private const val NOISY_ABOVE = 7f

    // Gewichtung des Gesamtwerts
    private const val W_SHARP = 0.45f
    private const val W_EXPOSURE = 0.35f
    private const val W_NOISE = 0.20f
    /** Faktor bei geschlossenen Augen: deutlicher Abzug, aber kein Totalausschluss. */
    private const val EYES_CLOSED_FACTOR = 0.5f

    fun score(m: RawMetrics, faces: FaceStats, fromRawPreview: Boolean): TechnicalScore {
        var flags = 0

        val sharp = ((log10(m.sharpness.coerceAtLeast(1f)) - log10(SHARP_LOW)) /
            (log10(SHARP_HIGH) - log10(SHARP_LOW))).coerceIn(0f, 1f)
        if (sharp < BLURRY_BELOW) flags = flags or TechFlags.BLURRY

        // Belichtung: Abzüge für ausgefressene Lichter, abgesoffene Tiefen und
        // eine insgesamt zu dunkle/helle Aufnahme. Dunkle Bilder werden milder
        // bewertet als helle, weil Low-Key oft gewollt ist.
        val highlightPenalty = smoothstep(0.02f, 0.20f, m.highlightsClipped)
        val shadowPenalty = 0.8f * smoothstep(0.05f, 0.35f, m.shadowsCrushed)
        val meanPenalty = when {
            m.meanLuma < 50f -> (50f - m.meanLuma) / 50f * 0.6f
            m.meanLuma > 210f -> (m.meanLuma - 210f) / 45f * 0.6f
            else -> 0f
        }
        val exposure = (1f - (highlightPenalty + shadowPenalty + meanPenalty)).coerceIn(0f, 1f)
        if (highlightPenalty > 0.5f || m.meanLuma > 210f) flags = flags or TechFlags.OVEREXPOSED
        if (shadowPenalty > 0.4f || m.meanLuma < 50f) flags = flags or TechFlags.UNDEREXPOSED

        val noise = 1f - smoothstep(NOISE_LOW, NOISE_HIGH, m.noiseSigma)
        if (m.noiseSigma > NOISY_ABOVE) flags = flags or TechFlags.NOISY

        var total = W_SHARP * sharp + W_EXPOSURE * exposure + W_NOISE * noise
        if (faces.closedEyesCount > 0) {
            total *= EYES_CLOSED_FACTOR
            flags = flags or TechFlags.EYES_CLOSED
        }
        if (fromRawPreview) flags = flags or TechFlags.RAW_PREVIEW

        return TechnicalScore(sharp, exposure, noise, total.coerceIn(0f, 1f), flags)
    }

    /** Weicher Übergang von 0 (x ≤ a) nach 1 (x ≥ b). */
    internal fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
