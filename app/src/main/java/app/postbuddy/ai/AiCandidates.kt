package app.postbuddy.ai

/**
 * Welche Fotos das (langsame) Bild-Sprachmodell bewertet.
 *
 * - Jedes Einzelfoto, egal wie gut es technisch ist: Ein technisch schwaches,
 *   aber ästhetisch starkes Foto darf nicht vorher aussortiert werden.
 * - Aus Serien nur das technisch beste Bild (fast gleiche Burst-Fotos
 *   einzeln zu bewerten kostet viel Zeit und bringt wenig); Bilder mit dir
 *   bekommen dabei denselben Bonus wie beim Sortieren.
 *
 * Reihenfolge: neueste zuerst (die sind für den nächsten Post am wichtigsten).
 */
object AiCandidates {
    const val PER_SERIES = 1

    data class Row(
        val photoId: Long,
        val groupId: Long,
        val technicalScore: Float,
        val capturedAt: Long,
        /** Bereits mit der aktuellen Prompt-Version bewertet (oder dabei gescheitert). */
        val done: Boolean,
        /** Du bist drauf ("Das bin ich"). */
        val hasMe: Boolean = false,
    )

    data class Selection(val pending: List<Long>, val done: Int) {
        val total get() = pending.size + done
    }

    fun select(rows: List<Row>): Selection {
        val chosen = rows.groupBy { it.groupId }.values.flatMap { members ->
            members.sortedWith(compareByDescending<Row> { AiScoring.rankScore(it.technicalScore, it.hasMe) }.thenByDescending { it.capturedAt })
                .take(PER_SERIES)
        }
        val pending = chosen.filter { !it.done }.sortedByDescending { it.capturedAt }.map { it.photoId }
        return Selection(pending, chosen.count { it.done })
    }
}
