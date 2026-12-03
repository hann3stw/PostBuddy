package app.postbuddy.posts

/**
 * Post-Regeln für Instagram (Etappe 4a: als Konstanten; ab 4b aus einer
 * editierbaren post_rules.json).
 */
object PostRules {
    /** Bilder pro Karussell: Standard 3–7, Instagram erlaubt bis 20. */
    const val MIN_PHOTOS = 3
    const val MAX_PHOTOS = 7

    /** Höchstens so viele eigenständige Posts pro Ereignis. */
    const val MAX_POSTS = 3

    /** Alternativen pro Post (zusätzlich zum Vorschlag). */
    const val ALTERNATIVES = 2

    /** Fotos darunter (Rang 0..1) kommen nur in einen Post, wenn es sonst zu wenige gibt. */
    const val MIN_SCORE = 0.45f

    /** Format 4:5 (Breite / Höhe), exportiert als 1080 × 1350. */
    const val ASPECT = 4f / 5f
    const val EXPORT_WIDTH = 1080
    const val EXPORT_HEIGHT = 1350

    /** Hashtags: hartes Instagram-Limit 5, Standard 3–5. */
    const val MIN_HASHTAGS = 3
    const val MAX_HASHTAGS = 5

    /** Bei Änderungen an der Planung erhöhen → Vorschläge werden neu gebaut. */
    const val VERSION = 1
}
