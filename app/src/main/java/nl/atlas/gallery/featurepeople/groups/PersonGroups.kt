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
        val from = members[source] ?: return copy(members = members - source)
        val to = members[destination] ?: PersonGroups()
        val combined = PersonGroups(
            relationship = to.relationship ?: from.relationship,
            groups = to.groups + from.groups +
                listOfNotNull(from.relationship).filter { to.relationship != null }
        )
        return copy(members = (members - source) + (destination to combined))
    }

    fun delete(personKey: String): PersonGroupState = copy(members = members - personKey)

    /** Resolve matching members to a deduplicated union of grant-authorized media URIs.
     * Missing or stale person entries never authorize media on their own.
     */
    fun authorizedGroupMediaUris(
        label: String,
        currentAuthorizedPersonKeys: Set<String>,
        authorizedMediaUrisByPerson: Map<String, Set<String>>,
        currentAuthorizedMediaUris: Set<String>
    ): Set<String> = peopleIn(label, currentAuthorizedPersonKeys)
        .asSequence()
        .flatMap { authorizedMediaUrisByPerson[it].orEmpty().asSequence() }
        .filter { it in currentAuthorizedMediaUris }
        .toSet()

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
            .filter { it.lowercase(Locale.ROOT).contains(normalized) }
            .distinctBy { it.lowercase(Locale.ROOT) }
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

/**
 * A group facet is deliberately only a person-key selector. The media host must
 * resolve every key against its current permission epoch and current authorized
 * media roster; these keys are never photo authorization by themselves.
 */
data class PersonGroupSelection(val label: String, val personKeys: Set<String>)

fun PersonGroupState.selectGroup(
    label: String,
    currentAuthorizedPersonKeys: Set<String>
): PersonGroupSelection = PersonGroupSelection(
    label = label,
    personKeys = peopleIn(label, currentAuthorizedPersonKeys)
)

/**
 * Reconcile a committed People review edit with a separate group state. This
 * intentionally requires a successful committed action from the host, never a
 * speculative UI tap. For an Undo, the host supplies the exact prior snapshot.
 */
sealed interface PersonGroupLifecycle {
    data class Merge(val sourceKey: String, val targetKey: String) : PersonGroupLifecycle
    data class Delete(val personKey: String) : PersonGroupLifecycle
    data class Restore(val previous: PersonGroupState) : PersonGroupLifecycle
}

fun PersonGroupState.afterCommittedLifecycle(action: PersonGroupLifecycle): PersonGroupState =
    when (action) {
        is PersonGroupLifecycle.Merge -> merge(action.sourceKey, action.targetKey)
        is PersonGroupLifecycle.Delete -> delete(action.personKey)
        is PersonGroupLifecycle.Restore -> action.previous
    }
