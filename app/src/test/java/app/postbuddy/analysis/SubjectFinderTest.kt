package app.postbuddy.analysis

import app.postbuddy.analysis.SubjectFinder.Detection
import app.postbuddy.posts.SmartCrop.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubjectFinderTest {

    private val dog = Rect(0.6f, 0.4f, 0.8f, 0.8f)

    @Test
    fun `furniture and unsure finds do not count`() {
        val found = SubjectFinder.subjects(
            listOf(
                Detection("dining table", 0.9f, Rect(0f, 0.3f, 1f, 1f)),
                Detection("bird", 0.2f, Rect(0.1f, 0.1f, 0.3f, 0.3f)),
                Detection("dog", 0.6f, dog),
            ),
        )
        assertEquals(listOf(dog), found)
    }

    @Test
    fun `small things in the background are left out`() {
        val found = SubjectFinder.subjects(
            listOf(Detection("person", 0.5f, Rect(0.02f, 0.4f, 0.05f, 0.5f)), Detection("dog", 0.8f, dog)),
        )
        assertEquals(listOf(dog), found)
    }

    @Test
    fun `boxes survive storing`() {
        val boxes = listOf(dog, Rect(0f, 0f, 1f, 1f))
        val read = SubjectFinder.decode(SubjectFinder.encode(boxes))
        assertEquals(2, read.size)
        assertEquals(dog.left, read[0].left, 0.002f)
        assertEquals(1f, read[1].bottom, 0.002f)
        assertTrue(SubjectFinder.decode("").isEmpty() && SubjectFinder.decode(null).isEmpty() && SubjectFinder.decode("x,1").isEmpty())
    }
}
