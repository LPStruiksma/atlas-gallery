package nl.atlas.gallery.featurepeople.showcase

import nl.atlas.gallery.featureface.FaceQualityScorer
import nl.atlas.gallery.featureface.NativeFaceObservationId
import kotlin.math.sqrt

/** What the face index knows about one face besides its vector. A null or older score is unknown, not bad. */
class FaceShot(
    val face: NativeFaceObservationId,
    val mediaKey: String,
    val takenMs: Long?,
    val frameMs: Long?,
    score: Float?,
    scoreVersion: Int?,
    belowSizeFloor: Boolean?
) {
    /** How clear the face is to look at. A photo goes before an equally good video frame, both before a tiny face. */
    internal val clarity: Float = when {
        score == null || scoreVersion != FaceQualityScorer.VERSION || belowSizeFloor == null -> UNKNOWN
        belowSizeFloor -> score - 1f
        frameMs != null -> score - VIDEO
        else -> score
    }

    private companion object {
        const val UNKNOWN = -1f
        const val VIDEO = 0.1f
    }
}

/**
 * #170: which faces stand for a group when only a few of them fit. The first is a clear one that also
 * looks like the rest of the group, the next ones are clear and show something else: another photo,
 * another moment, another look. Grouping and naming never read this; it only decides what is drawn.
 *
 * Reads at most [MAX_SHOTS] rows and [MAX_VECTORS] vectors of one group, however large it is.
 */
object RepresentativeFaces {
    const val MAX_SHOTS = 2_000
    const val MAX_VECTORS = 96
    /** Photos this close together are one moment: a burst, or the same pose tried again. */
    const val MOMENT_MS = 10 * 60_000L

    /** Below this many faces none is called unlike the others. */
    private const val MIN_TO_COMPARE = 4
    private const val TYPICAL = 1f
    private const val DIFFERENT = 0.5f
    private const val SAME_MOMENT = 1f

    /**
     * Up to [count] of [faces], best first; the same answer for the same input. [avoid] is taken only
     * when nothing else is left (hidden photos). A face [shots] says nothing about is taken last.
     */
    fun choose(
        faces: List<NativeFaceObservationId>, count: Int, avoid: Set<String> = emptySet(),
        shots: (List<NativeFaceObservationId>) -> List<FaceShot>,
        vectors: (List<NativeFaceObservationId>) -> Map<NativeFaceObservationId, FloatArray>
    ): List<NativeFaceObservationId> {
        require(count > 0) { "Nothing to choose" }
        if (faces.size <= 1) return faces
        val known = shots(spread(faces, MAX_SHOTS)).distinctBy { it.face }
        val shown = known.filter { it.mediaKey !in avoid }
        val pool = clearestOfEachMoment(shown).take(MAX_VECTORS)
        val chosen = pick(pool, if (pool.size > 1) vectors(pool.map { it.face }) else emptyMap(), count).toMutableList()
        if (chosen.size < count) {
            val have = chosen.toHashSet()
            val avoided = known.filter { it.mediaKey in avoid }.mapTo(LinkedHashSet()) { it.face }
            val rest = (shown.map { it.face } + spread(faces, count + have.size + avoided.size).filter { it !in avoided } + avoided)
                .distinct().filter { it !in have }
            chosen += rest.take(count - chosen.size)
        }
        return chosen
    }

    /** All of [shots], the clearest face of every moment first, then the second of each, and so on. */
    fun clearestOfEachMoment(shots: List<FaceShot>): List<FaceShot> {
        val clearFirst = compareByDescending<FaceShot> { it.clarity }.thenBy { it.face.localHex }
        val turn = HashMap<FaceShot, Int>(shots.size * 2)
        val moments = momentsOf(shots)
        for (moment in shots.groupBy { moments.getValue(it) }.values)
            moment.sortedWith(clearFirst).forEachIndexed { index, shot -> turn[shot] = index }
        return shots.sortedWith(compareBy<FaceShot> { turn.getValue(it) }.then(clearFirst))
    }

    /** A number per moment. A photo without a date is a moment of its own, and so is every video. */
    private fun momentsOf(shots: List<FaceShot>): Map<FaceShot, Int> {
        val result = HashMap<FaceShot, Int>(shots.size * 2)
        val byMedia = shots.groupBy { it.mediaKey }.values
            .sortedWith(compareBy({ it.first().takenMs?.takeIf { ms -> ms > 0 } ?: Long.MIN_VALUE }, { it.first().mediaKey }))
        var moment = -1
        var last: Long? = null
        for (media in byMedia) {
            val taken = media.first().takenMs?.takeIf { it > 0 }
            val before = last
            if (taken == null || before == null || taken - before > MOMENT_MS) moment++
            last = taken
            for (shot in media) result[shot] = moment
        }
        return result
    }

    private fun pick(
        pool: List<FaceShot>, vectors: Map<NativeFaceObservationId, FloatArray>, count: Int
    ): List<NativeFaceObservationId> {
        val units = HashMap<NativeFaceObservationId, FloatArray>()
        for (shot in pool) vectors[shot.face]?.let(::unit)?.let { units[shot.face] = it }
        if (units.size < 2) return pool.take(count).map { it.face }
        val typical = typicality(units)
        val moments = momentsOf(pool)
        // The quarter that looks least like the rest waits: a stranger's face, a hand before it, a blur.
        val floor = if (typical.size < MIN_TO_COMPARE) Float.NEGATIVE_INFINITY
            else typical.values.sorted()[typical.size / 4]
        val (like, unlike) = pool.partition { (typical[it.face] ?: Float.NEGATIVE_INFINITY) >= floor }
        val chosen = ArrayList<FaceShot>(count)
        for (candidates in listOf(like, unlike)) {
            val left = candidates.toMutableList()
            while (chosen.size < count && left.isNotEmpty()) {
                val next = left.maxWith(compareBy<FaceShot> { shot ->
                    val own = units[shot.face]
                    val closest = if (own == null) 0f
                        else chosen.maxOfOrNull { units[it.face]?.let { other -> dot(own, other) } ?: 0f } ?: 0f
                    shot.clarity + TYPICAL * (typical[shot.face] ?: 0f) - DIFFERENT * closest -
                        if (chosen.any { moments[it] == moments[shot] }) SAME_MOMENT else 0f
                }.thenByDescending { it.face.localHex })
                chosen += next
                left -= next
            }
        }
        return chosen.map { it.face }
    }

    /** How much each face looks like its group: the cosine to the middle of the faces that belong together. */
    private fun typicality(units: Map<NativeFaceObservationId, FloatArray>): Map<NativeFaceObservationId, Float> {
        fun toMiddle(of: Collection<FloatArray>): Map<NativeFaceObservationId, Float> {
            val middle = FloatArray(units.values.first().size)
            for (vector in of) for (i in middle.indices) middle[i] += vector[i]
            val direction = unit(middle) ?: return units.mapValues { 0f }
            return units.mapValues { dot(it.value, direction) }
        }
        val all = toMiddle(units.values)
        if (units.size < MIN_TO_COMPARE) return all
        // Once more without the faces that pulled the middle away.
        val floor = all.values.sorted()[units.size / 4]
        return toMiddle(units.filterKeys { all.getValue(it) >= floor }.values)
    }

    private fun unit(vector: FloatArray): FloatArray? {
        val length = sqrt(dot(vector, vector))
        return if (length > 0f && length.isFinite()) FloatArray(vector.size) { vector[it] / length } else null
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    private fun spread(faces: List<NativeFaceObservationId>, most: Int): List<NativeFaceObservationId> =
        if (faces.size <= most) faces else List(most) { faces[(it.toLong() * faces.size / most).toInt()] }
}
