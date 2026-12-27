package app.postbuddy.analysis

import kotlin.math.sqrt

/**
 * Reine Rechenlogik für "Das bin ich" (ohne Android, daher unit-testbar):
 * Gesichter ausrichten, Gesichts-Embeddings vergleichen, gleiche Personen
 * gruppieren und erkennen, ob du auf einem Foto bist.
 *
 * Ein Gesichts-Embedding (MobileFaceNet, 128 Zahlen, L2-normalisiert)
 * beschreibt ein Gesicht so, dass Fotos derselben Person ähnliche Vektoren
 * haben. Ähnlichkeit = Kosinus (Skalarprodukt), −1..1.
 */
object FaceIdentity {

    /** Kantenlänge des ausgerichteten Gesichts, das MobileFaceNet erwartet. */
    const val ALIGNED_SIDE = 112

    /**
     * Zielpositionen (im 112×112-Bild) für linkes Auge, rechtes Auge, linken
     * und rechten Mundwinkel – jeweils aus Bildsicht. Die bekannten
     * ArcFace-Referenzpunkte, mit 25 % Rand verkleinert: so ist der ganze
     * Kopf im Bild, was bei MobileFaceNet in unseren Tests deutlich besser
     * trennte (gleiche Person 0,29–0,58 statt 0,14–0,56).
     */
    val REFERENCE: FloatArray = floatArrayOf(
        38.2946f, 51.6963f,
        73.5318f, 51.5014f,
        41.5493f, 92.3655f,
        70.7299f, 92.2041f,
    ).let { tight -> FloatArray(tight.size) { (tight[it] + 28f) * 112f / 168f } }

    /**
     * Grenze, ab der ein Gesicht als deins gilt (Kosinus zu deinem Profil). Sie
     * richtet sich nach deinen eigenen Fotos: [LIMIT_FACTOR] × typische
     * Ähnlichkeit deiner sichersten Treffer, zwischen [LIMIT_MIN] und [LIMIT_MAX].
     * Gemessen an 5.800 Gesichtern (LFW): Fest bei 0,33 galten 23 % völlig
     * fremder Gesichter als "du", so sind es rund 2 %.
     */
    const val LIMIT_MIN = 0.33f
    const val LIMIT_MAX = 0.50f
    private const val LIMIT_FACTOR = 0.7f
    private const val LIMIT_FACES = 10

    /** So viele Gesichter wiegt das ausgewählte Profil gegenüber jedem "Das bin ich" am Foto. */
    private const val PROFILE_WEIGHT = 10f

    /** Ab dieser Ähnlichkeit gehört ein Gesicht zur selben Person wie ein "Das bin ich nicht". */
    private const val SAME_STRANGER = 0.45f

    /** Ab dieser Ähnlichkeit ist es auf demselben Foto dasselbe Gesicht (nach einer Neu-Analyse). */
    const val SAME_FACE = 0.8f

    /**
     * Ab dieser Ähnlichkeit kommt ein Gesicht in eine vorhandene Gruppe. Gemessen
     * (LFW): Bei 0,38 waren 26 % der Gesichter in "deinen" Gruppen fremd, hier
     * noch 15 %. Noch strenger würde dich auf zu viele Gruppen verteilen.
     */
    const val CLUSTER_THRESHOLD = 0.46f

    /**
     * Ähnlichkeitstransformation (Drehung, gleichmäßige Skalierung,
     * Verschiebung), die [src] möglichst genau auf [dst] abbildet
     * (kleinste Quadrate). Punkte als x,y-Paare.
     *
     * @return (a, b, tx, ty) mit  x' = a·x − b·y + tx,  y' = b·x + a·y + ty
     */
    fun similarity(src: FloatArray, dst: FloatArray): FloatArray {
        require(src.size == dst.size && src.size >= 4 && src.size % 2 == 0)
        val n = src.size / 2
        var mx = 0.0; var my = 0.0; var mu = 0.0; var mv = 0.0
        for (i in 0 until n) {
            mx += src[2 * i]; my += src[2 * i + 1]; mu += dst[2 * i]; mv += dst[2 * i + 1]
        }
        mx /= n; my /= n; mu /= n; mv /= n
        var sxx = 0.0; var num1 = 0.0; var num2 = 0.0
        for (i in 0 until n) {
            val x = src[2 * i] - mx; val y = src[2 * i + 1] - my
            val u = dst[2 * i] - mu; val v = dst[2 * i + 1] - mv
            sxx += x * x + y * y
            num1 += x * u + y * v
            num2 += x * v - y * u
        }
        if (sxx < 1e-9) return floatArrayOf(1f, 0f, (mu - mx).toFloat(), (mv - my).toFloat())
        val a = num1 / sxx
        val b = num2 / sxx
        val tx = mu - (a * mx - b * my)
        val ty = mv - (b * mx + a * my)
        return floatArrayOf(a.toFloat(), b.toFloat(), tx.toFloat(), ty.toFloat())
    }

    /**
     * Bringt vier Landmarken in die Reihenfolge von [REFERENCE]. ML Kit
     * benennt Augen aus Sicht der Person ("linkes Auge" liegt im Bild
     * rechts); statt uns darauf zu verlassen, prüfen wir die Orientierung:
     * Von Auge zu Auge und von den Augen zum Mund muss es wie bei der
     * Referenz "im Uhrzeigersinn" gehen, sonst werden links/rechts getauscht.
     *
     * Die Mundwinkel werden getrennt davon entlang der Augenachse sortiert,
     * damit eine abweichende Benennung nie ein gespiegeltes (und damit
     * verzerrtes) Gesicht ergibt.
     *
     * @param points Auge, Auge, Mundwinkel, Mundwinkel (je x,y), in beliebiger Seitenreihenfolge
     */
    fun orderLandmarks(points: FloatArray): FloatArray {
        require(points.size == 8)
        val ex = points[2] - points[0]; val ey = points[3] - points[1]
        val mx = (points[4] + points[6]) / 2f - (points[0] + points[2]) / 2f
        val my = (points[5] + points[7]) / 2f - (points[1] + points[3]) / 2f
        val cross = ex * my - ey * mx
        // Augen: so, dass es von Auge A über Auge B zum Mund "im Uhrzeigersinn" geht.
        val (a, b) = if (cross >= 0f) 0 to 2 else 2 to 0
        // Mundwinkel unabhängig davon nach ihrer Lage entlang der Augenachse.
        val ax = points[b] - points[a]; val ay = points[b + 1] - points[a + 1]
        val p4 = points[4] * ax + points[5] * ay
        val p6 = points[6] * ax + points[7] * ay
        val (c, d) = if (p4 <= p6) 4 to 6 else 6 to 4
        return floatArrayOf(
            points[a], points[a + 1], points[b], points[b + 1],
            points[c], points[c + 1], points[d], points[d + 1],
        )
    }

    fun normalize(v: FloatArray): FloatArray {
        var s = 0.0
        for (x in v) s += x * x
        val n = sqrt(s).toFloat()
        return if (n < 1e-12f) v.copyOf() else FloatArray(v.size) { v[it] / n }
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /** Normierter Mittelwert mehrerer (normierter) Embeddings. */
    fun centroid(vectors: List<FloatArray>): FloatArray? {
        if (vectors.isEmpty()) return null
        val sum = FloatArray(vectors.first().size)
        for (v in vectors) for (i in sum.indices) sum[i] += v[i]
        return normalize(sum)
    }

    /**
     * Welche dieser Gesichter bist du? Am besten alle Gesichter auf einmal
     * übergeben: Grenze und Korrekturen richten sich nach dem ganzen Bestand.
     *
     * @param profile Mittelwert der Gesichter, die du unter "Das bin ich" ausgewählt hast
     * @param yes am Foto bestätigte Gesichter – sie verfeinern das Profil
     * @param no am Foto abgelehnte Gesichter – wer ihnen ähnlicher ist als dir, bist du nicht
     */
    fun recognize(
        faces: List<FloatArray>,
        profile: FloatArray?,
        yes: List<FloatArray> = emptyList(),
        no: List<FloatArray> = emptyList(),
    ): BooleanArray {
        val me = refine(profile, yes) ?: return BooleanArray(faces.size)
        val toMe = FloatArray(faces.size) { cosine(faces[it], me) }
        val limit = limit(toMe)
        val result = BooleanArray(faces.size) { toMe[it] >= limit }
        for (example in no) {
            // Ein einzelnes Gegenbeispiel ist wackelig: Erst die übrigen Gesichter
            // derselben Person dazunehmen, dann mit deren Mittelwert vergleichen.
            val stranger = centroid(
                faces.filterIndexed { i, f -> cosine(f, example).let { it >= SAME_STRANGER && it > toMe[i] } } + listOf(example),
            ) ?: continue
            for (i in faces.indices) {
                if (!result[i]) continue
                val toStranger = cosine(faces[i], stranger)
                if (toStranger >= LIMIT_MIN && toStranger > toMe[i]) result[i] = false
            }
        }
        return result
    }

    private fun refine(profile: FloatArray?, yes: List<FloatArray>): FloatArray? {
        if (profile == null || yes.isEmpty()) return profile ?: centroid(yes)
        val sum = FloatArray(profile.size) { i -> profile[i] * PROFILE_WEIGHT }
        for (v in yes) for (i in sum.indices) sum[i] += v[i]
        return normalize(sum)
    }

    private fun limit(toMe: FloatArray): Float {
        val best = toMe.filter { it >= LIMIT_MIN }.sortedDescending().take(LIMIT_FACES)
        if (best.isEmpty()) return LIMIT_MIN
        return (LIMIT_FACTOR * best[best.size / 2]).coerceIn(LIMIT_MIN, LIMIT_MAX)
    }

    /** Ein Gesicht für das Gruppieren. */
    data class Face(val id: Long, val photoId: Long, val sizePx: Int, val embedding: FloatArray)

    /** Eine Gruppe vermutlich gleicher Gesichter. */
    data class Cluster(
        /** Gesichter, typischste (= dem Gruppenmittel ähnlichste) zuerst. */
        val faceIds: List<Long>,
        /** Anzahl verschiedener Fotos. */
        val photoCount: Int,
        val centroid: FloatArray,
    )

    /**
     * Gruppiert Gesichter nach Person: Jedes Gesicht (große zuerst) kommt
     * zur ähnlichsten Gruppe, wenn deren Mittelwert nah genug ist, sonst
     * gründet es eine neue. Lieber eine Person auf zwei Gruppen verteilt
     * (du tippst beide an) als zwei Personen in einer Gruppe.
     *
     * @return Gruppen nach Anzahl Fotos absteigend
     */
    fun cluster(faces: List<Face>, threshold: Float = CLUSTER_THRESHOLD): List<Cluster> {
        class Acc(first: Face) {
            val members = mutableListOf(first)
            val sum = first.embedding.copyOf()
            var mean = normalize(sum)
            fun add(f: Face) {
                members += f
                for (i in sum.indices) sum[i] += f.embedding[i]
                mean = normalize(sum)
            }
        }
        val groups = mutableListOf<Acc>()
        for (f in faces.sortedByDescending { it.sizePx }) {
            var best: Acc? = null
            var bestSim = threshold
            for (g in groups) {
                val s = cosine(f.embedding, g.mean)
                if (s >= bestSim) { bestSim = s; best = g }
            }
            if (best != null) best.add(f) else groups += Acc(f)
        }
        return groups
            .map { g ->
                val typical = g.members.sortedByDescending { cosine(it.embedding, g.mean) }
                Cluster(typical.map { it.id }, g.members.map { it.photoId }.distinct().size, g.mean)
            }
            .sortedWith(compareByDescending<Cluster> { it.photoCount }.thenByDescending { it.faceIds.size })
    }
}
