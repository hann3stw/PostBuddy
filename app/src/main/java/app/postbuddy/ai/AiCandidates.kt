package app.postbuddy.ai

/**
 * Welche Fotos das (langsame) Bild-Sprachmodell bewertet.
 *
 * - Jedes Einzelfoto, egal wie gut es technisch ist: Ein technisch schwaches,
 *   aber ästhetisch starkes Foto darf nicht vorher aussortiert werden.
 * - Aus Serien nur ein Bild (fast gleiche Burst-Fotos einzeln zu bewerten
 *   kostet viel Zeit und bringt wenig): das, das gerade als bestes der Serie
 *   angezeigt wird, sonst das technisch beste (mit "Das bin ich"-Bonus).
 * - Scheitert die Bewertung (z. B. abgebrochene Antwort), kommt das nächste
 *   Bild der Serie dran – höchstens [MAX_TRIES_PER_SERIES] Versuche.
 *
 * Reihenfolge: ein Ereignis nach dem anderen – das zuletzt geöffnete zuerst,
 * dann das neueste. So sind dessen Vorschläge früh fertig. Innerhalb eines
 * Ereignisses neueste Fotos zuerst.
 */
object AiCandidates {
    const val MAX_TRIES_PER_SERIES = 2

    data class Row(
        val photoId: Long,
        val groupId: Long,
        val technicalScore: Float,
        val capturedAt: Long,
        /** Bereits mit der aktuellen Prompt-Version bewertet (oder dabei gescheitert). */
        val done: Boolean,
        /** Du bist drauf ("Das bin ich"). */
        val hasMe: Boolean = false,
        /** Wird gerade als bestes Bild der Serie angezeigt. */
        val isGroupBest: Boolean = false,
        /** Erfolgreich bewertet (nicht gescheitert). */
        val rated: Boolean = done,
        val eventId: Long = 0,
        /** Wann das Ereignis zuletzt geöffnet wurde (0 = nie). */
        val eventOpenedAt: Long = 0,
        val eventCreatedAt: Long = 0,
    )

    /** [nextEventId] = Ereignis des nächsten Fotos, null = alles bewertet. */
    data class Selection(val pending: List<Long>, val done: Int, val nextEventId: Long? = null) {
        val total get() = pending.size + done
    }

    fun select(rows: List<Row>): Selection {
        val pending = ArrayList<Row>()
        var done = 0
        for (members in rows.groupBy { it.groupId }.values) {
            if (members.size == 1) {
                if (members[0].done) done++ else pending += members[0]
                continue
            }
            val failed = members.count { it.done && !it.rated }
            when {
                members.any { it.rated } || failed >= MAX_TRIES_PER_SERIES -> done++
                else -> {
                    val next = members.filter { !it.done }
                        .sortedWith(
                            compareByDescending<Row> { it.isGroupBest }
                                .thenByDescending { AiScoring.rankScore(it.technicalScore, it.hasMe) }
                                .thenByDescending { it.capturedAt },
                        )
                        .firstOrNull()
                    if (next == null) done++ else pending += next
                }
            }
        }
        pending.sortWith(
            compareByDescending<Row> { it.eventOpenedAt }
                .thenByDescending { it.eventCreatedAt }
                .thenByDescending { it.eventId }
                .thenByDescending { it.capturedAt },
        )
        return Selection(pending.map { it.photoId }, done, pending.firstOrNull()?.eventId)
    }
}
