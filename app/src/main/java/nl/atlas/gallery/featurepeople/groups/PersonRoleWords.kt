package nl.atlas.gallery.featurepeople.groups

/**
 * #1756: the words Atlas offers for who somebody is to the owner (their one role) and for what they
 * belong to (any number of associations). Only offers: the owner's own words count just as much.
 */
object PersonRoleWords {
    const val FAMILY = "Family"
    private val FAMILY_ROLES = listOf("Mother", "Father", "Sister", "Brother", "Daughter", "Son",
        "Grandmother", "Grandfather", "Aunt", "Uncle", "Cousin")
    val ROLES = listOf("Partner", "Wife", "Husband") + FAMILY_ROLES + listOf("Friend", "Colleague")
    val ASSOCIATIONS = listOf(FAMILY, "Friends", "Work")

    private val familyKeys = FAMILY_ROLES.mapTo(HashSet(), ::groupLabelKey)

    /** Roles that belong to the family by themselves. A partner may be known from anywhere, so not they. */
    fun isFamily(role: String?): Boolean = role != null && groupLabelKey(role) in familyKeys
}

/** The roles to offer: the owner's own words first, then the usual ones. */
fun PersonGroupState.rolesOffered(): List<String> {
    val usual = PersonRoleWords.ROLES.mapTo(HashSet(), ::groupLabelKey)
    return byUse(members.values.mapNotNull { it.relationship }).filter { groupLabelKey(it) !in usual } + PersonRoleWords.ROLES
}

/** The associations to offer: the ones in use, most used first, then the usual ones. */
fun PersonGroupState.associationsOffered(): List<String> =
    unionLabels(byUse(members.values.flatMap { it.groups }), PersonRoleWords.ASSOCIATIONS).toList()

private fun byUse(labels: List<String>): List<String> = labels.groupBy(::groupLabelKey).entries
    .sortedWith(compareByDescending<Map.Entry<String, List<String>>> { it.value.size }.thenBy { it.key })
    .map { it.value.first() }
