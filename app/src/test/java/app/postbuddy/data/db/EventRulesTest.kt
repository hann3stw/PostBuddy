package app.postbuddy.data.db

import app.postbuddy.posts.PostRulesConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventRulesTest {
    private val base = PostRulesConfig(minPhotos = 3, maxPhotos = 7, maxPosts = 3)
    private fun event(maxPosts: Int? = null, min: Int? = null, max: Int? = null) =
        EventEntity(treeUri = "content://x", name = "Test", createdAt = 0, maxPosts = maxPosts, minPhotos = min, maxPhotos = max)

    @Test
    fun noOwnValuesUsesDefault() {
        val e = event()
        assertFalse(e.hasOwnRules)
        assertEquals(base.sanitized(), e.rules(base))
    }

    @Test
    fun ownValuesOverrideOnlyThoseFields() {
        val r = event(maxPosts = 5, min = 4, max = 10).rules(base)
        assertEquals(5, r.maxPosts)
        assertEquals(4, r.minPhotos)
        assertEquals(10, r.maxPhotos)
        assertEquals(base.alternatives, r.alternatives)
        assertTrue(event(maxPosts = 5).hasOwnRules)
    }

    @Test
    fun valuesAreClamped() {
        val r = event(maxPosts = 50, min = 9, max = 2).rules(base)
        assertEquals(PostRulesConfig.MAX_POSTS_LIMIT, r.maxPosts)
        assertEquals(9, r.minPhotos)
        assertEquals(9, r.maxPhotos)
    }
}
