package nl.atlas.gallery.featureaiedit

data class PhotoFace(
    val id: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val reviewedPersonId: String?,
)

data class StrangerProposal(
    val strangers: List<PhotoFace>,
    val reviewed: List<PhotoFace>,
)

object StrangerSelection {
    fun select(
        faces: List<PhotoFace>,
        minAreaFraction: Float = 0.0004f,
    ): StrangerProposal {
        val validFaces = faces.filter { it.hasValidBox() }
        val reviewed = validFaces.filter { it.reviewedPersonId != null }

        val candidates = validFaces.filter { face ->
            face.reviewedPersonId == null &&
                face.area >= minAreaFraction &&
                reviewed.none { reviewedFace -> face.overlapFractionOfSmaller(reviewedFace) > 0.6f }
        }

        val selected = candidates
            .withIndex()
            .sortedWith(compareByDescending<IndexedValue<PhotoFace>> { it.value.area }.thenBy { it.index })
            .take(MAX_STRANGERS)
            .mapTo(mutableSetOf()) { it.index }

        return StrangerProposal(
            strangers = candidates.filterIndexed { index, _ -> index in selected },
            reviewed = reviewed,
        )
    }

    private const val MAX_STRANGERS = 12

    private val PhotoFace.area: Float
        get() = (right - left) * (bottom - top)

    private fun PhotoFace.hasValidBox(): Boolean =
        left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
            left >= 0f && top >= 0f && right <= 1f && bottom <= 1f &&
            right > left && bottom > top && area > 0f

    private fun PhotoFace.overlapFractionOfSmaller(other: PhotoFace): Float {
        val overlapWidth = (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0f)
        val overlapHeight = (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0f)
        return overlapWidth * overlapHeight / minOf(area, other.area)
    }
}
