package app.postbuddy.ai

/**
 * Verrechnet technische Qualität und KI-Urteil zum Gesamtwert (0..1), nach
 * dem Galerie und Serien sortieren.
 *
 * Das KI-Urteil zählt deutlich mehr als die Technik: Ein leicht unscharfes,
 * aber starkes Foto soll ein technisch sauberes, langweiliges schlagen.
 * Hält das Modell die Mängel für gewollt (Bewegungsunschärfe, Silhouette,
 * Film-Look), zählt die Technik fast gar nicht mehr.
 */
object AiScoring {
    const val TECH_WEIGHT = 0.3f
    const val TECH_WEIGHT_INTENTIONAL = 0.1f

    /** Bildqualität laut Modell, 0..1 (Hook zählt nicht: der ist für die Post-Reihenfolge). */
    fun quality(aesthetic: Float, composition: Float, light: Float, moment: Float): Float {
        val avg = 0.35f * aesthetic + 0.2f * composition + 0.15f * light + 0.3f * moment
        return ((avg - 1f) / 9f).coerceIn(0f, 1f)
    }

    fun finalScore(technical: Float, ai: AiScores?): Float {
        if (ai == null) return technical
        val q = quality(ai.aesthetic, ai.composition, ai.light, ai.moment)
        val w = if (ai.flawsIntentional) TECH_WEIGHT_INTENTIONAL else TECH_WEIGHT
        return (w * technical + (1f - w) * q).coerceIn(0f, 1f)
    }

    /** Die für den Gesamtwert nötigen KI-Noten (1..10). */
    data class AiScores(
        val aesthetic: Float,
        val composition: Float,
        val light: Float,
        val moment: Float,
        val flawsIntentional: Boolean,
    )
}
