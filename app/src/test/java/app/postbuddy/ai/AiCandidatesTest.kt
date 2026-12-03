package app.postbuddy.ai

import app.postbuddy.ai.AiCandidates.Row
import org.junit.Assert.assertEquals
import org.junit.Test

class AiCandidatesTest {

    @Test
    fun `Einzelfotos werden immer bewertet, auch technisch schwache`() {
        val sel = AiCandidates.select(
            listOf(Row(1, 1, 0.1f, 100, false), Row(2, 2, 0.9f, 200, false)),
        )
        assertEquals(listOf(2L, 1L), sel.pending) // neueste zuerst
    }

    @Test
    fun `aus Serien nur das technisch beste`() {
        val series = (1L..10L).map { Row(it, 1, it / 10f, it, false) }
        val sel = AiCandidates.select(series)
        assertEquals(listOf(10L), sel.pending)
        assertEquals(1, sel.total)
    }

    @Test
    fun `bereits bewertete zaehlen als erledigt`() {
        val rows = listOf(Row(1, 1, 0.9f, 1, true), Row(2, 2, 0.8f, 2, false), Row(3, 3, 0.5f, 3, true))
        val sel = AiCandidates.select(rows)
        assertEquals(listOf(2L), sel.pending)
        assertEquals(2, sel.done)
        assertEquals(3, sel.total)
    }

    @Test
    fun `in a series the photo with me is rated first`() {
        val rows = listOf(Row(1, 1, 0.80f, 1, false), Row(2, 1, 0.75f, 2, false, hasMe = true))
        assertEquals(listOf(2L), AiCandidates.select(rows).pending)
    }
}
