package app.postbuddy.posts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CollageLayoutTest {
    @Test
    fun columnsGrowWithCount() {
        assertEquals(1, CollageLayout.columns(1))
        assertEquals(2, CollageLayout.columns(2))
        assertEquals(3, CollageLayout.columns(3))
        assertEquals(2, CollageLayout.columns(4))
        assertEquals(3, CollageLayout.columns(7))
        assertEquals(4, CollageLayout.columns(12))
        assertEquals(5, CollageLayout.columns(20))
    }

    @Test
    fun tilesInPostOrderRowByRow() {
        val l = CollageLayout.layout(5, 4f / 5f)
        assertEquals(5, l.tiles.size)
        // Erste Zeile: links nach rechts.
        assertTrue(l.tiles[0].left < l.tiles[1].left && l.tiles[1].left < l.tiles[2].left)
        assertEquals(l.tiles[0].top, l.tiles[2].top)
        // Zweite Zeile darunter.
        assertTrue(l.tiles[3].top > l.tiles[0].top)
    }

    @Test
    fun incompleteLastRowIsCentered() {
        val l = CollageLayout.layout(5, 4f / 5f)
        val last = l.tiles.takeLast(2)
        val leftMargin = last.first().left
        val rightMargin = l.width - (last.last().left + last.last().width)
        assertTrue(kotlin.math.abs(leftMargin - rightMargin) <= 1)
    }

    @Test
    fun tilesFitInsideAndKeepAspect() {
        for (n in 1..35) {
            val l = CollageLayout.layout(n, 9f / 16f)
            l.tiles.forEach {
                assertTrue(it.left >= 0 && it.left + it.width <= l.width)
                assertTrue(it.top >= 0 && it.top + it.height <= l.height)
                assertEquals(9f / 16f, it.width / it.height.toFloat(), 0.01f)
            }
        }
    }
}
