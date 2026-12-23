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
 * 4. **Gelöschte Posts** kommen beim nächsten Bau nicht wieder ([Removed]).
 * 5. **Reihenfolge:** stärkster Hook zuerst, zweitstärkster (aber anderer)
 *    Hook als Bild 2, ruhiger Abschluss am Ende, dazwischen in der
 *    Reihenfolge der Aufnahme (der Abend kommt nicht vor dem Mittag).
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
        /** L2-normalisiertes Bild-Embedding. */
        val embedding: FloatArray,
        /** Farbstimmung: mittleres R, G, B (0..1) und Sättigung (0..1). */
        val color: FloatArray,
        /** Aufnahmezeit (epoch millis) für die Reihenfolge. */
        val capturedAt: Long = 0L,
    )

    data class PlannedPost(val slot: Int, val variant: Int, val photoIds: List<Long>)

    /** Ein von dir gelöschter Post: kommt so nicht wieder. */
    data class Removed(
        val photoIds: Set<Long>,
        /** true = ein anderer Vorschlag tritt an seine Stelle, false = es rückt nichts nach. */
        val replaced: Boolean,
        /** War schon bearbeitet oder gepostet. */
        val wasKept: Boolean = false,
    )

    /**
     * Wie viele Vorschläge es geben soll.
     * @param build so viele Posts zusammenstellen (null = nach Menge der guten Fotos)
     * @param limit davon höchstens so viele behalten (weniger nach dem Löschen)
     */
    data class Quota(val build: Int?, val limit: Int)

    /**
     * @param ownNumber eigene Anzahl Posts für das Ereignis (null = Standard)
     * @param kept bearbeitete und gepostete Posts; sie zählen bei eigener Anzahl mit
     */
    fun quota(ownNumber: Int?, defaultMax: Int, kept: Int, removed: List<Removed>): Quota {
        val gone = removed.filter { !it.replaced }
        val goneKept = gone.count { it.wasKept }
        val goneSuggestions = gone.size - goneKept
        if (ownNumber == null) return Quota(null, (defaultMax - goneSuggestions).coerceAtLeast(0))
        // Ein weiterer Vorschlag bleibt immer – außer du hast ihn gelöscht.
        val wanted = (ownNumber - kept - goneKept).coerceAtLeast(1)
        // Gelöschte bearbeitete Posts mitbauen: Sie fallen in plan() wieder heraus.
        return Quota(wanted + goneKept, (wanted - goneSuggestions).coerceAtLeast(0))
    }

    /** Bilder darüber gelten als "fast gleich" und werden stark abgewertet. */
    private const val REDUNDANT_SIM = PostRules.SIMILAR
    private const val REDUNDANCY_WEIGHT = 1.5f
    private const val COLOR_WEIGHT = 0.5f
    private const val THEME_WEIGHT = 0.25f
    /** Abwertung für Fotos, die schon in einer früheren Version dieses Posts sind. */
    private const val REUSE_PENALTY = 0.15f
    /** Weitere Bilder nur, solange sie mindestens so viel beitragen. */
    private const val MIN_GAIN = 0.4f
    /** Ab diesem Anteil gleicher Fotos gilt ein neu gebauter Post als der gelöschte. */
    private const val SAME_POST_SHARE = 0.5f

    /**
     * @param exactPosts null = Anzahl nach Menge der guten Fotos (höchstens
     *   maxPosts). Sonst genau so viele Posts, solange die Fotos für die
     *   Mindestzahl pro Post reichen – dann eben mit weniger Bildern pro Post.
     * @param removed gelöschte Posts, älteste zuerst: Sie fallen heraus oder
     *   werden ersetzt, die übrigen Posts bleiben dabei gleich.
     * @param limit höchstens so viele Posts behalten (siehe [quota])
     */
    fun plan(
        candidates: List<Candidate>,
        seed: Int = 0,
        rules: PostRulesConfig = PostRulesConfig(),
        exactPosts: Int? = null,
        removed: List<Removed> = emptyList(),
        limit: Int = Int.MAX_VALUE,
    ): List<PlannedPost> {
        if (candidates.isEmpty()) return emptyList()
        val r = rules.sanitized()
        val all = if (seed == 0) candidates else perturb(candidates, seed)
        var good = all.filter { it.score >= r.minScore }

        // Ein Post pro angefangene (maxPhotos + 1) Fotos: 7 Bilder → bis 8 Fotos ein Post,
        // bis 16 zwei, darüber drei – höchstens maxPosts.
        val postCount = if (exactPosts == null) {
            ((good.size + r.maxPhotos) / (r.maxPhotos + 1)).coerceIn(1, r.maxPosts)
        } else {
            exactPosts.coerceAtMost(all.size / r.minPhotos).coerceAtLeast(1)
        }
        // Zu wenige Fotos über dem Mindestwert → die nächstbesten dazunehmen.
        val needed = if (exactPosts == null) r.minPhotos else postCount * r.minPhotos
        if (good.size < needed) good = all.sortedByDescending { it.score }.take(needed)

        // --- Hauptvorschläge: nacheinander, ohne gemeinsame Fotos -------------
        val mains = ArrayList<List<Candidate>>()
        var remaining = good
        for (slot in 0 until postCount) {
            if (remaining.isEmpty()) break
            val reserve = r.minPhotos * (postCount - slot - 1)
            // Bei fester Anzahl gleichmäßig verteilen, sonst wären die ersten Posts voll und die letzten knapp.
            val fairShare = if (exactPosts == null) r.maxPhotos else ceilDiv(remaining.size, postCount - slot)
            val maxSize = minOf(r.maxPhotos, fairShare, remaining.size - reserve).coerceAtLeast(1)
            val post = build(remaining, maxSize, themed = slot > 0, avoidSeeds = emptySet(), reused = emptySet(), rules = r)
            if (post.isEmpty()) break
            mains += post
            val used = post.map { it.photoId }.toSet()
            remaining = remaining.filter { it.photoId !in used }
        }

        // --- Gelöschte Posts nicht wiederbringen -------------------------------
        val rejected = HashSet<Long>()
        for (gone in removed) {
            rejected += gone.photoIds
            val same = mains.indices.maxByOrNull { share(mains[it], gone.photoIds) } ?: break
            if (share(mains[same], gone.photoIds) < SAME_POST_SHARE) continue
            val others = mains.filterIndexed { i, _ -> i != same }.flatMap { p -> p.map { it.photoId } }.toSet()
            val other = if (gone.replaced) substitute(good, others, rejected, r) else null
            if (other != null) mains[same] = other else mains.removeAt(same)
        }
        while (mains.size > limit) mains.removeAt(mains.lastIndex)
        if (mains.isEmpty()) return emptyList()
        val inMains = mains.flatMap { p -> p.map { it.photoId } }.toSet()

        // Übrige Fotos dem Post zuordnen, zu dessen Startbild sie am besten passen.
        val extras = mains.map { ArrayList<Candidate>() }
        for (c in good) {
            if (c.photoId in inMains || c.photoId in rejected) continue
            val best = mains.indices.maxBy { cosine(c.embedding, mains[it].first().embedding) }
            extras[best] += c
        }

        val result = ArrayList<PlannedPost>()
        mains.forEachIndexed { slot, main ->
            val variants = mutableListOf(main)
            val pool = main + extras[slot]
            repeat(r.alternatives) {
                val seeds = variants.map { order(it, r).first().photoId }.toSet()
                val reused = variants.flatMap { v -> v.map { it.photoId } }.toSet()
                val alt = build(
                    pool, main.size.coerceAtLeast(minOf(r.minPhotos, pool.size)),
                    themed = slot > 0, avoidSeeds = seeds, reused = reused, rules = r,
                )
                val altIds = alt.map { it.photoId }.toSet()
                val altFirst = alt.firstOrNull()?.let { order(alt, r).first().photoId }
                val isNew = alt.isNotEmpty() && variants.none { v ->
                    v.map { it.photoId }.toSet() == altIds && order(v, r).first().photoId == altFirst
                }
                if (isNew) variants += alt
            }
            variants.forEachIndexed { variant, photos ->
                result += PlannedPost(slot, variant, order(photos, r).map { it.photoId })
            }
        }
        return result
    }

    /**
     * Ersatz für einen gelöschten Post, in Post-Reihenfolge. null = zu wenig
     * andere gute Fotos übrig.
     * @param used Fotos der übrigen Vorschläge
     * @param rejected Fotos des gelöschten Posts (und früher gelöschter)
     */
    fun replacement(
        candidates: List<Candidate>,
        used: Set<Long>,
        rejected: Set<Long>,
        seed: Int = 0,
        rules: PostRulesConfig = PostRulesConfig(),
    ): List<Long>? {
        val r = rules.sanitized()
        val all = if (seed == 0) candidates else perturb(candidates, seed)
        return substitute(all.filter { it.score >= r.minScore }, used, rejected, r)?.let { post -> order(post, r).map { it.photoId } }
    }

    /** Höchstens die Hälfte der Bilder darf aus gelöschten Posts stammen, sonst wäre es kein neuer Vorschlag. */
    private fun substitute(good: List<Candidate>, used: Set<Long>, rejected: Set<Long>, r: PostRulesConfig): List<Candidate>? {
        val (old, fresh) = good.filter { it.photoId !in used }.partition { it.photoId in rejected }
        val missing = (r.minPhotos - fresh.size).coerceIn(0, fresh.size)
        val pool = fresh + old.sortedByDescending { it.score }.take(missing)
        if (pool.size < r.minPhotos) return null
        return build(pool, r.maxPhotos, themed = true, avoidSeeds = emptySet(), reused = emptySet(), rules = r)
    }

    private fun share(post: List<Candidate>, photoIds: Set<Long>): Float =
        if (post.isEmpty()) 0f else post.count { it.photoId in photoIds } / post.size.toFloat()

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
        rules: PostRulesConfig,
    ): List<Candidate> {
        val colorWeight = if (rules.consistentColors) COLOR_WEIGHT else 0f
        val hookWeight = if (rules.hookFirst) 0.6f else 0f
        // Startbild: starker Hook, das passt aber auch farblich zum Ereignis
        // (sonst bliebe ein Ausreißer allein mit unpassenden Bildern).
        val poolColor = mean(pool.map { it.color })
        val seed = pool.filter { it.photoId !in avoidSeeds }
            .maxByOrNull {
                hookWeight * it.hook + (1f - hookWeight) * it.score - colorWeight * distance(it.color, poolColor) -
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
                if (rules.avoidSimilar) g -= REDUNDANCY_WEIGHT * max(0f, redundancy - REDUNDANT_SIM)
                g -= colorWeight * distance(c.color, meanColor)
                if (c.photoId in reused) g -= REUSE_PENALTY
                c to g
            }.maxBy { it.second }
            if (chosen.size >= rules.minPhotos && gain < MIN_GAIN) break
            chosen += best
            rest -= best
        }
        return chosen
    }

    /**
     * Erzählreihenfolge: Bild 1 = stärkster Hook, Bild 2 = zweitstärkster
     * Hook, der anders aussieht, letztes Bild = ruhiger Abschluss (schön,
     * aber wenig Hook). Dazwischen nach Aufnahmezeit; nur zwei sehr ähnliche
     * Bilder nebeneinander werden getrennt.
     */
    fun order(photos: List<Candidate>, rules: PostRulesConfig = PostRulesConfig()): List<Candidate> {
        if (photos.size <= 1) return photos
        val rest = photos.toMutableList()
        val first = if (rules.hookFirst) {
            rest.maxWith(compareBy<Candidate> { it.hook }.thenBy { it.score })
        } else {
            rest.maxBy { it.score }
        }
        rest -= first
        val second = rest.filter { cosine(it.embedding, first.embedding) < REDUNDANT_SIM }
            .maxByOrNull { it.hook }
            ?: rest.minBy { cosine(it.embedding, first.embedding) }
        rest -= second
        val last = if (rules.calmEnding && rest.size >= 2) rest.maxBy { it.aesthetic - 0.5f * it.hook }.also { rest -= it } else null

        val middle = ArrayList<Candidate>()
        rest.sortBy { it.capturedAt }
        var prev = second
        while (rest.isNotEmpty()) {
            val next = rest.firstOrNull { cosine(it.embedding, prev.embedding) < REDUNDANT_SIM } ?: rest.first()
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

    private fun ceilDiv(a: Int, b: Int) = (a + b - 1) / b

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
