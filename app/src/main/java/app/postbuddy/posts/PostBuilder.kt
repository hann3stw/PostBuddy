package app.postbuddy.posts

import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Stellt aus den Fotos eines Ereignisses mehrere Posts zusammen (reine
 * Logik, ohne Android, daher unit-testbar).
 *
 * 1. **Mehrere Posts:** Post 1 sind die Highlights des Ereignisses; weitere
 *    Posts bauen sich um ein eigenes starkes Startbild (z. B. Porträts,
 *    Details). Kein Foto steht in zwei Posts.
 * 2. **Alternativen:** Zu jedem Post bis zu zwei andere Versionen mit
 *    anderem Startbild und teils anderen Fotos.
 * 3. **Innerhalb eines Posts** (Post-Regeln): keine fast gleichen Bilder,
 *    einheitliche Farbstimmung, Abwechslung.
 * 4. **Reihenfolge:** stärkster Hook zuerst, zweitstärkster (aber anderer)
 *    Hook als Bild 2, ruhiger Abschluss am Ende, dazwischen Abwechslung.
 */
object PostBuilder {

    data class Candidate(
        val photoId: Long,
        /** Rang 0..1 (Gesamtwert inkl. "Das bin ich"-Bonus). */
        val score: Float,
        /** Hook-Stärke 0..1 (KI), ohne KI-Urteil = [score]. */
        val hook: Float,
        /** Ästhetik 0..1 (KI), ohne KI-Urteil = [score]. */
        val aesthetic: Float,
        val hasFaces: Boolean,
        /** L2-normalisiertes Bild-Embedding. */
        val embedding: FloatArray,
        /** Farbstimmung: mittleres R, G, B (0..1) und Sättigung (0..1). */
        val color: FloatArray,
    )

    data class PlannedPost(val slot: Int, val variant: Int, val photoIds: List<Long>)

    /** Bilder darüber gelten als "fast gleich" und werden stark abgewertet. */
    private const val REDUNDANT_SIM = 0.75f
    private const val REDUNDANCY_WEIGHT = 1.5f
    private const val COLOR_WEIGHT = 0.5f
    private const val THEME_WEIGHT = 0.25f
    /** Abwertung für Fotos, die schon in einer früheren Version dieses Posts sind. */
    private const val REUSE_PENALTY = 0.15f
    /** Weitere Bilder nur, solange sie mindestens so viel beitragen. */
    private const val MIN_GAIN = 0.4f

    fun plan(candidates: List<Candidate>, seed: Int = 0): List<PlannedPost> {
        if (candidates.isEmpty()) return emptyList()
        val all = if (seed == 0) candidates else perturb(candidates, seed)
        var good = all.filter { it.score >= PostRules.MIN_SCORE }
        if (good.size < PostRules.MIN_PHOTOS) good = all.sortedByDescending { it.score }.take(PostRules.MIN_PHOTOS)

        val n = good.size
        val postCount = when {
            n <= 8 -> 1
            n <= 14 -> 2
            else -> PostRules.MAX_POSTS
        }

        // --- Hauptvorschläge: nacheinander, ohne gemeinsame Fotos -------------
        val mains = ArrayList<List<Candidate>>()
        var remaining = good
        for (slot in 0 until postCount) {
            if (remaining.isEmpty()) break
            val reserve = PostRules.MIN_PHOTOS * (postCount - slot - 1)
            val maxSize = minOf(PostRules.MAX_PHOTOS, remaining.size - reserve).coerceAtLeast(1)
            val post = build(remaining, maxSize, themed = slot > 0, avoidSeeds = emptySet(), reused = emptySet())
            if (post.isEmpty()) break
            mains += post
            val used = post.map { it.photoId }.toSet()
            remaining = remaining.filter { it.photoId !in used }
        }

        // Übrige Fotos dem Post zuordnen, zu dessen Startbild sie am besten passen.
        val extras = mains.map { ArrayList<Candidate>() }
        for (c in remaining) {
            val best = mains.indices.maxBy { cosine(c.embedding, mains[it].first().embedding) }
            extras[best] += c
        }

        val result = ArrayList<PlannedPost>()
        mains.forEachIndexed { slot, main ->
            val variants = mutableListOf(main)
            val pool = main + extras[slot]
            repeat(PostRules.ALTERNATIVES) {
                val seeds = variants.map { order(it).first().photoId }.toSet()
                val reused = variants.flatMap { v -> v.map { it.photoId } }.toSet()
                val alt = build(pool, main.size.coerceAtLeast(minOf(PostRules.MIN_PHOTOS, pool.size)), themed = slot > 0, avoidSeeds = seeds, reused = reused)
                val altIds = alt.map { it.photoId }.toSet()
                val altFirst = alt.firstOrNull()?.let { order(alt).first().photoId }
                val isNew = alt.isNotEmpty() && variants.none { v ->
                    v.map { it.photoId }.toSet() == altIds && order(v).first().photoId == altFirst
                }
                if (isNew) variants += alt
            }
            variants.forEachIndexed { variant, photos ->
                result += PlannedPost(slot, variant, order(photos).map { it.photoId })
            }
        }
        return result
    }

    /**
     * Baut einen Post: startet mit dem stärksten Hook (außer [avoidSeeds])
     * und fügt Fotos hinzu, solange sie genug beitragen.
     */
    private fun build(
        pool: List<Candidate>,
        maxSize: Int,
        themed: Boolean,
        avoidSeeds: Set<Long>,
        reused: Set<Long>,
    ): List<Candidate> {
        // Startbild: starker Hook, das passt aber auch farblich zum Ereignis
        // (sonst bliebe ein Ausreißer allein mit unpassenden Bildern).
        val poolColor = mean(pool.map { it.color })
        val seed = pool.filter { it.photoId !in avoidSeeds }
            .maxByOrNull {
                0.6f * it.hook + 0.4f * it.score - COLOR_WEIGHT * distance(it.color, poolColor) -
                    if (it.photoId in reused) REUSE_PENALTY else 0f
            }
            ?: return emptyList()
        val chosen = mutableListOf(seed)
        val rest = pool.filter { it.photoId != seed.photoId }.toMutableList()
        while (chosen.size < maxSize && rest.isNotEmpty()) {
            val meanColor = mean(chosen.map { it.color })
            val (best, gain) = rest.map { c ->
                val redundancy = chosen.maxOf { cosine(c.embedding, it.embedding) }
                var g = c.score
                if (themed) g += THEME_WEIGHT * cosine(c.embedding, seed.embedding)
                g -= REDUNDANCY_WEIGHT * max(0f, redundancy - REDUNDANT_SIM)
                g -= COLOR_WEIGHT * distance(c.color, meanColor)
                if (c.photoId in reused) g -= REUSE_PENALTY
                c to g
            }.maxBy { it.second }
            if (chosen.size >= PostRules.MIN_PHOTOS && gain < MIN_GAIN) break
            chosen += best
            rest -= best
        }
        return chosen
    }

    /**
     * Erzählreihenfolge: Bild 1 = stärkster Hook, Bild 2 = zweitstärkster
     * Hook, der anders aussieht, letztes Bild = ruhiger Abschluss (schön,
     * aber wenig Hook), dazwischen abwechselnd mit/ohne Menschen und nie zwei
     * sehr ähnliche Bilder nebeneinander.
     */
    fun order(photos: List<Candidate>): List<Candidate> {
        if (photos.size <= 1) return photos
        val rest = photos.toMutableList()
        val first = rest.maxWith(compareBy<Candidate> { it.hook }.thenBy { it.score })
        rest -= first
        val second = rest.filter { cosine(it.embedding, first.embedding) < REDUNDANT_SIM }
            .maxByOrNull { it.hook }
            ?: rest.minBy { cosine(it.embedding, first.embedding) }
        rest -= second
        val last = if (rest.size >= 2) rest.maxBy { it.aesthetic - 0.5f * it.hook }.also { rest -= it } else null

        val middle = ArrayList<Candidate>()
        var prev = second
        while (rest.isNotEmpty()) {
            val next = rest.maxBy { c ->
                c.score - 0.5f * cosine(c.embedding, prev.embedding) + if (c.hasFaces != prev.hasFaces) 0.1f else 0f
            }
            middle += next
            rest -= next
            prev = next
        }
        return listOf(first, second) + middle + listOfNotNull(last)
    }

    /** "Neue Vorschläge": Werte leicht verrauschen → andere, aber weiterhin gute Auswahl. */
    private fun perturb(candidates: List<Candidate>, seed: Int): List<Candidate> {
        val rnd = Random(seed)
        return candidates.map {
            it.copy(
                score = it.score + (rnd.nextFloat() - 0.5f) * 0.12f,
                hook = it.hook + (rnd.nextFloat() - 0.5f) * 0.3f,
            )
        }
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    private fun mean(vectors: List<FloatArray>): FloatArray {
        val m = FloatArray(vectors.first().size)
        for (v in vectors) for (i in m.indices) m[i] += v[i] / vectors.size
        return m
    }

    private fun distance(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += (a[i] - b[i]) * (a[i] - b[i])
        return sqrt(s)
    }
}
