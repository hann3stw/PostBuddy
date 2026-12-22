package app.postbuddy.analysis

import app.postbuddy.posts.SmartCrop
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Wählt aus den erkannten Gegenständen eines Fotos die Motive aus, auf die
 * zugeschnitten wird (reine Logik, daher unit-testbar).
 *
 * Wichtig ist, was groß, sicher erkannt und nicht ganz am Rand ist. Möbel und
 * Tische zählen nicht: Sie füllen oft das halbe Bild, sind aber nur Unterlage.
 */
object SubjectFinder {

    /** [box] normiert 0..1. */
    data class Detection(val label: String, val score: Float, val box: SmartCrop.Rect)

    const val MIN_SCORE = 0.35f
    const val MAX_SUBJECTS = 4

    /** Weitere Motive nur, wenn sie mindestens so wichtig sind wie dieser Anteil des wichtigsten. */
    private const val SECONDARY = 0.5f
    private val BACKGROUND = setOf("dining table", "bed", "couch", "chair", "bench")

    /** Motive, wichtigstes zuerst; leer = nichts Eindeutiges erkannt. */
    fun subjects(detections: List<Detection>): List<SmartCrop.Rect> {
        val rated = detections
            .filter { it.score >= MIN_SCORE && it.label !in BACKGROUND && it.box.right > it.box.left && it.box.bottom > it.box.top }
            .map { it to importance(it) }
            .sortedByDescending { it.second }
        val best = rated.firstOrNull()?.second ?: return emptyList()
        return rated.filter { it.second >= SECONDARY * best }.take(MAX_SUBJECTS).map { it.first.box }
    }

    private fun importance(d: Detection): Float {
        val b = d.box
        val area = (b.right - b.left) * (b.bottom - b.top)
        val center = (b.left + b.right) / 2f
        return d.score * sqrt(area) * (1f - 0.5f * abs(center - 0.5f))
    }

    // --- Ablage in der Datenbank ("l,t,r,b;l,t,r,b", Promille) ---------------

    fun encode(subjects: List<SmartCrop.Rect>): String = subjects.joinToString(";") { r ->
        listOf(r.left, r.top, r.right, r.bottom).joinToString(",") { (it.coerceIn(0f, 1f) * 1000).toInt().toString() }
    }

    fun decode(text: String?): List<SmartCrop.Rect> = text.orEmpty().split(';').mapNotNull { part ->
        val v = part.split(',').mapNotNull { it.toIntOrNull() }
        if (v.size == 4) SmartCrop.Rect(v[0] / 1000f, v[1] / 1000f, v[2] / 1000f, v[3] / 1000f) else null
    }
}
