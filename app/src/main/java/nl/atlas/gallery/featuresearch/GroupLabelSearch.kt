package nl.atlas.gallery.featuresearch

/**
 * #1756: "People in [group]" suggestions. A label is a relationship or group
 * the owner wrote ("Family", "University of Amsterdam"). It matches typed text
 * exactly the way a person name does (word prefix, accent- and case-insensitive,
 * leftover words such as a year stay as the remainder), so the two kinds of
 * suggestion behave the same. Nothing here is inferred from a face.
 *
 * [labels] must already be limited to the current photo grant by the caller
 * (`PersonGroupState.groupSuggestions` with the authorized person keys).
 */
data class GroupLabelMatch(val label: String, val remainder: String, val exact: Boolean)

fun matchGroupLabels(labels: List<String>, typed: String, limit: Int = 3): List<GroupLabelMatch> =
    matchPeopleByName(
        labels.filter { it.isNotBlank() }.distinctBy { plainSearchText(it) }.map { SearchPerson(it, it) },
        typed,
        limit
    ).map { GroupLabelMatch(it.person.name, it.remainder, it.exact) }
