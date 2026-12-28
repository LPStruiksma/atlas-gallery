package nl.atlas.gallery.featureshare

data class SharePhoto(val mediaKey: String, val personIds: Set<String>)

data class PersonShare(val personId: String, val mediaKeys: List<String>)

data class SharePlan(
    val perPerson: List<PersonShare>,
    val withoutReviewedPerson: List<String>,
)

object PerPersonSharePlan {
    fun plan(selection: List<SharePhoto>): SharePlan {
        val seenMediaKeys = HashSet<String>(selection.size)
        val mediaKeysByPerson = mutableMapOf<String, MutableList<String>>()
        val withoutReviewedPerson = mutableListOf<String>()

        for (photo in selection) {
            if (!seenMediaKeys.add(photo.mediaKey)) continue

            if (photo.personIds.isEmpty()) {
                withoutReviewedPerson += photo.mediaKey
            } else {
                for (personId in photo.personIds) {
                    mediaKeysByPerson.getOrPut(personId, ::mutableListOf) += photo.mediaKey
                }
            }
        }

        val perPerson = mediaKeysByPerson
            .map { (personId, mediaKeys) -> PersonShare(personId, mediaKeys) }
            .sortedWith(compareByDescending<PersonShare> { it.mediaKeys.size }.thenBy { it.personId })

        return SharePlan(perPerson, withoutReviewedPerson)
    }
}
