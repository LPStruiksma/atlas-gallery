package nl.atlas.gallery.featurepeople.groups

import java.util.Locale

/**
 * Owner-written labels. Person IDs are stable identity keys, never display names.
 * This pure reducer deliberately does not infer a relationship from photos.
 */
data class PersonGroups(
    val relationship: String? = null,
    val groups: Set<String> = emptySet()
) {
    init {
        require(relationship == null || validGroupLabel(relationship))
        require(groups.all(::validGroupLabel))
    }

    /** Relationship is also searchable as a label. */
    fun labels(): Set<String> = groups + listOfNotNull(relationship)
}

fun validGroupLabel(label: String): Boolean =
    label.isNotBlank() && label.length <= 160 &&
        label.none { Character.isISOControl(it) }

/** Keep user spelling, while avoiding accidental duplicate membership. */
fun PersonGroups.withGroup(label: String): PersonGroups {
    require(validGroupLabel(label))
    return copy(groups = groups + label)
}

data class PersonGroupState(val members: Map<String, PersonGroups> = emptyMap()) {
    fun edit(personKey: String, value: PersonGroups): PersonGroupChange {
        require(personKey.isNotBlank())
        val before = members[personKey]
        val next = if (value == PersonGroups()) members - personKey
            else members + (personKey to value)
        return PersonGroupChange(PersonGroupState(next), personKey, before)
    }

    fun merge(source: String, destination: String): PersonGroupState {
        require(source.isNotBlank() && destination.isNotBlank())
        if (source == destination) return this
        val from = members[source] ?: return this
        val to = members[destination] ?: PersonGroups()
        val combined = PersonGroups(
            relationship = to.relationship ?: from.relationship,
            groups = to.groups + from.groups +
                listOfNotNull(from.relationship).filter { to.relationship != null }
        )
        return copy(members = (members - source) + (destination to combined))
    }

    fun delete(personKey: String): PersonGroupState = copy(members = members - personKey)

    /** Search is over group labels, not face-recognition scores. */
    fun peopleIn(label: String, authorizedKeys: Set<String>): Set<String> =
        members.asSequence().filter { (key, memberships) ->
            key in authorizedKeys && memberships.labels().any { it.equals(label, ignoreCase = true) }
        }.map { it.key }.toSet()

    fun groupSuggestions(query: String, authorizedKeys: Set<String>): List<String> {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return emptyList()
        return members.asSequence().filter { it.key in authorizedKeys }
            .flatMap { it.value.labels().asSequence() }
            .distinct()
            .filter { it.lowercase(Locale.ROOT).contains(normalized) }
            .sortedWith(compareBy<String> { !it.lowercase(Locale.ROOT).startsWith(normalized) }
                .thenBy { it.lowercase(Locale.ROOT) })
            .toList()
    }
}

/** Undo holds the prior value rather than a stale complete map. */
data class PersonGroupChange(
    val after: PersonGroupState,
    val personKey: String,
    val previous: PersonGroups?
) {
    fun undo(current: PersonGroupState): PersonGroupState =
        current.copy(members = if (previous == null) current.members - personKey
            else current.members + (personKey to previous))
}
