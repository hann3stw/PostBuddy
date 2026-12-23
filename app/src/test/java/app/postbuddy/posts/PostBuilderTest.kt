package app.postbuddy.posts

import app.postbuddy.posts.PostBuilder.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt
import kotlin.random.Random

class PostBuilderTest {

    private val rnd = Random(3)

    private fun unit(v: FloatArray): FloatArray {
        val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(v.size) { v[it] / n }
    }

    private fun randomEmbedding() = unit(FloatArray(32) { rnd.nextFloat() - 0.5f })

    private fun cand(
        id: Long,
        score: Float = 0.7f,
        hook: Float = score,
        embedding: FloatArray = randomEmbedding(),
        color: FloatArray = floatArrayOf(0.5f, 0.5f, 0.5f, 0.3f),
        capturedAt: Long = 0,
    ) = Candidate(id, score, hook, score, embedding, color, capturedAt)

    @Test
    fun `many photos give several posts without shared photos`() {
        val photos = (1L..20L).map { cand(it, score = 0.5f + it / 50f) }
        val plan = PostBuilder.plan(photos)
        val mains = plan.filter { it.variant == 0 }
        assertEquals(3, mains.size)
        val all = mains.flatMap { it.photoIds }
        assertEquals("kein Foto in zwei Posts", all.size, all.toSet().size)
        for (p in mains) assertTrue(p.photoIds.size in PostRulesConfig().minPhotos..PostRulesConfig().maxPhotos)
    }

    @Test
    fun `few photos give one post`() {
        val plan = PostBuilder.plan((1L..5L).map { cand(it) })
        assertEquals(setOf(0), plan.map { it.slot }.toSet())
    }

    @Test
    fun `strongest hook comes first, second is different`() {
        val e = randomEmbedding()
        val photos = listOf(
            cand(1, hook = 0.9f, embedding = e),
            cand(2, hook = 0.85f, embedding = e.copyOf()), // fast gleich wie 1
            cand(3, hook = 0.6f),
            cand(4, hook = 0.5f),
            cand(5, hook = 0.4f),
        )
        val ordered = PostBuilder.order(photos).map { it.photoId }
        assertEquals(1L, ordered[0])
        assertEquals(3L, ordered[1])
        assertNotEquals("fast gleiche Bilder nicht nebeneinander", 2L, ordered[1])
    }

    @Test
    fun `near duplicates are not combined when there are enough others`() {
        val e = randomEmbedding()
        val photos = listOf(cand(1, 0.9f, embedding = e), cand(2, 0.88f, embedding = e.copyOf())) +
            (3L..8L).map { cand(it, 0.7f) }
        val main = PostBuilder.plan(photos).first { it.slot == 0 && it.variant == 0 }
        assertFalse(main.photoIds.containsAll(listOf(1L, 2L)))
    }

    @Test
    fun `color outliers are left out`() {
        val warm = floatArrayOf(0.7f, 0.5f, 0.3f, 0.4f)
        val photos = (1L..6L).map { cand(it, 0.7f, color = warm) } +
            cand(99, 0.72f, color = floatArrayOf(0.1f, 0.2f, 0.9f, 0.9f))
        val main = PostBuilder.plan(photos).first { it.variant == 0 }
        assertFalse(99L in main.photoIds)
    }

    @Test
    fun `alternatives differ from the suggestion`() {
        val photos = (1L..8L).map { cand(it, score = 0.5f + it / 30f, hook = 0.3f + it / 20f) }
        val variants = PostBuilder.plan(photos).filter { it.slot == 0 }
        assertTrue(variants.size >= 2)
        val main = variants[0]
        for (alt in variants.drop(1)) {
            assertTrue(alt.photoIds.first() != main.photoIds.first() || alt.photoIds.toSet() != main.photoIds.toSet())
        }
    }

    @Test
    fun `weak photos only fill up when needed`() {
        val photos = (1L..6L).map { cand(it, 0.8f) } + (7L..9L).map { cand(it, 0.2f) }
        val main = PostBuilder.plan(photos).first { it.variant == 0 }
        assertTrue(main.photoIds.none { it >= 7 })
        // Nur schwache Fotos: trotzdem ein Vorschlag.
        assertTrue(PostBuilder.plan((1L..3L).map { cand(it, 0.2f) }).isNotEmpty())
    }

    @Test
    fun `new suggestions differ`() {
        val photos = (1L..12L).map { cand(it, score = 0.6f + (it % 4) / 20f) }
        val a = PostBuilder.plan(photos, seed = 0).filter { it.variant == 0 }.map { it.photoIds }
        val b = PostBuilder.plan(photos, seed = 1).filter { it.variant == 0 }.map { it.photoIds }
        assertNotEquals(a, b)
    }

    @Test
    fun `rules limit photos per post and alternatives`() {
        val photos = (1L..30L).map { cand(it, score = 0.5f + it / 100f) }
        val rules = PostRulesConfig(minPhotos = 2, maxPhotos = 4, maxPosts = 2, alternatives = 0)
        val plan = PostBuilder.plan(photos, rules = rules)
        assertEquals(2, plan.size)
        assertTrue(plan.all { it.variant == 0 && it.photoIds.size in 2..4 })
    }

    private fun mains(plan: List<PostBuilder.PlannedPost>) = plan.filter { it.variant == 0 }.map { it.photoIds }

    @Test
    fun `an own number of posts really applies`() {
        val photos = (1L..20L).map { cand(it, score = 0.5f + it / 50f) }
        val posts = mains(PostBuilder.plan(photos, exactPosts = 5))
        assertEquals(5, posts.size)
        assertTrue(posts.all { it.size in 3..4 })
        assertEquals("kein Foto in zwei Posts", posts.flatten().size, posts.flatten().toSet().size)
        // Auch weniger als nach Menge üblich.
        assertEquals(1, mains(PostBuilder.plan(photos, exactPosts = 1)).size)
    }

    @Test
    fun `an own number uses weaker photos before giving up`() {
        val photos = (1L..6L).map { cand(it, 0.8f) } + (7L..15L).map { cand(it, 0.2f) }
        assertEquals(5, mains(PostBuilder.plan(photos, exactPosts = 5)).size)
        // Zu wenige Fotos: so viele Posts, wie mit der Mindestzahl möglich sind.
        assertEquals(3, mains(PostBuilder.plan((1L..10L).map { cand(it) }, exactPosts = 5)).size)
        assertEquals(1, mains(PostBuilder.plan((1L..2L).map { cand(it) }, exactPosts = 5)).size)
    }

    @Test
    fun `the middle follows the time taken`() {
        val photos = listOf(
            cand(1, hook = 0.9f, capturedAt = 50),
            cand(2, hook = 0.8f, capturedAt = 40),
            cand(3, hook = 0.5f, capturedAt = 30),
            cand(4, hook = 0.5f, capturedAt = 10),
            cand(5, hook = 0.5f, capturedAt = 20),
            cand(6, score = 0.95f, hook = 0.1f, capturedAt = 5),
        )
        assertEquals(listOf(1L, 2L, 4L, 5L, 3L, 6L), PostBuilder.order(photos).map { it.photoId })
    }

    @Test
    fun `without hook first the best photo leads`() {
        val photos = listOf(cand(1, score = 0.9f, hook = 0.2f), cand(2, score = 0.5f, hook = 0.95f), cand(3, score = 0.6f))
        val ordered = PostBuilder.order(photos, PostRulesConfig(hookFirst = false)).map { it.photoId }
        assertEquals(1L, ordered[0])
    }

    // --- Gelöschte Posts --------------------------------------------------------

    private fun mainIds(plan: List<PostBuilder.PlannedPost>) = plan.filter { it.variant == 0 }.map { it.photoIds }

    private fun allIds(plan: List<PostBuilder.PlannedPost>, slot: Int) =
        plan.filter { it.slot == slot }.flatMap { it.photoIds }.toSet()

    @Test
    fun `a deleted post does not come back and the others stay the same`() {
        val photos = (1L..60L).map { cand(it, score = 0.5f + it / 200f) }
        val before = PostBuilder.plan(photos)
        assertEquals(3, mainIds(before).size)
        for (slot in 0..2) {
            val removed = listOf(PostBuilder.Removed(allIds(before, slot), replaced = false))
            val quota = PostBuilder.quota(null, 3, 0, removed)
            val after = PostBuilder.plan(photos, removed = removed, exactPosts = quota.build, limit = quota.limit)
            assertEquals(mainIds(before).filterIndexed { i, _ -> i != slot }, mainIds(after))
            assertEquals("Nummern ohne Lücke", listOf(0, 1), after.map { it.slot }.distinct())
            assertTrue("auch nicht als Alternative", after.none { p -> p.photoIds.any { it in allIds(before, slot) } })
        }
    }

    @Test
    fun `a replaced post makes room for a different one`() {
        val photos = (1L..60L).map { cand(it, score = 0.5f + it / 200f) }
        val before = PostBuilder.plan(photos)
        val gone = allIds(before, 1)
        val others = mainIds(before).filterIndexed { i, _ -> i != 1 }
        val direct = PostBuilder.replacement(photos, others.flatten().toSet(), gone)
        assertTrue(direct != null && direct.size >= PostRulesConfig().minPhotos)
        assertTrue(direct!!.none { it in gone || it in others.flatten() })

        // Später neu gebaut: wieder drei Posts, der gelöschte ist nicht dabei.
        val removed = listOf(PostBuilder.Removed(gone, replaced = true))
        val quota = PostBuilder.quota(null, 3, 0, removed)
        val after = mainIds(PostBuilder.plan(photos, removed = removed, exactPosts = quota.build, limit = quota.limit))
        assertEquals(3, after.size)
        assertEquals(others, after.filterIndexed { i, _ -> i != 1 })
        assertEquals(direct, after[1])

        // Auch den Ersatz gelöscht: Dann fällt genau er weg.
        val both = removed + PostBuilder.Removed(direct.toSet(), replaced = false)
        val q = PostBuilder.quota(null, 3, 0, both)
        assertEquals(others, mainIds(PostBuilder.plan(photos, removed = both, exactPosts = q.build, limit = q.limit)))
    }

    @Test
    fun `no replacement without enough other good photos`() {
        val good = (1L..5L).map { cand(it) }
        val weak = (6L..20L).map { cand(it, score = 0.2f) }
        assertEquals(null, PostBuilder.replacement(good + weak, emptySet(), setOf(1L, 2L, 3L, 4L)))
        // Zwei neue Fotos: höchstens die Hälfte darf vom gelöschten Post kommen.
        val mixed = PostBuilder.replacement(good, emptySet(), setOf(1L, 2L, 3L))!!
        assertEquals(3, mixed.size)
        assertEquals(1, mixed.count { it <= 3L })
    }

    @Test
    fun `deleting everything leaves nothing`() {
        val photos = (1L..60L).map { cand(it, score = 0.5f + it / 200f) }
        val before = PostBuilder.plan(photos)
        val removed = (0..2).map { PostBuilder.Removed(allIds(before, it), replaced = false) }
        val quota = PostBuilder.quota(null, 3, 0, removed)
        assertEquals(0, quota.limit)
        assertTrue(PostBuilder.plan(photos, removed = removed, exactPosts = quota.build, limit = quota.limit).isEmpty())
    }

    @Test
    fun `quota counts kept and deleted posts`() {
        fun gone(kept: Boolean, replaced: Boolean = false) = PostBuilder.Removed(setOf(1L), replaced, kept)
        // Eigene Anzahl 5, einer bearbeitet → vier Vorschläge.
        assertEquals(PostBuilder.Quota(4, 4), PostBuilder.quota(5, 3, 1, emptyList()))
        // Einen Vorschlag gelöscht → es rückt nichts nach.
        assertEquals(PostBuilder.Quota(5, 4), PostBuilder.quota(5, 3, 0, listOf(gone(kept = false))))
        // Den bearbeiteten gelöscht → es bleiben die vier übrigen.
        assertEquals(PostBuilder.Quota(5, 4), PostBuilder.quota(5, 3, 0, listOf(gone(kept = true))))
        // Ersetzt → es bleiben fünf.
        assertEquals(PostBuilder.Quota(5, 5), PostBuilder.quota(5, 3, 0, listOf(gone(kept = false, replaced = true))))
        // Alles gepostet: Ein weiterer Vorschlag bleibt, bis auch er gelöscht ist.
        assertEquals(1, PostBuilder.quota(5, 3, 5, emptyList()).limit)
        assertEquals(0, PostBuilder.quota(5, 3, 5, listOf(gone(kept = false))).limit)
    }
}
