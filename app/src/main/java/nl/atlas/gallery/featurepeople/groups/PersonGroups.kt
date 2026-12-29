package nl.atlas.gallery.featurepeople.groups

import nl.atlas.gallery.featuresearch.plainSearchText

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

/**
 * Case- and accent-insensitive identity of a label, the same folding Search uses:
 * "Université" and "universite" are one group, shown in the owner's own spelling.
 */
fun groupLabelKey(label: String): String = plainSearchText(label)

/** Union of label sets that keeps the first spelling of each label (earlier sets win). */
internal fun unionLabels(vararg sets: Iterable<String>): Set<String> {
    val seen = HashSet<String>()
    val out = LinkedHashSet<String>()
    for (set in sets) for (label in set) if (seen.add(groupLabelKey(label))) out.add(label)
    return out
}

fun validGroupLabel(label: String): Boolean =
    label.isNotBlank() && label.length <= 160 &&
        label.none { Character.isISOControl(it) }

/** Keep user spelling, while avoiding accidental duplicate membership. */
fun PersonGroups.withGroup(label: String): PersonGroups {
    require(validGroupLabel(label))
    return copy(groups = unionLabels(groups, listOf(label)))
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
        val keptRelationship = to.relationship ?: from.relationship
        val combined = PersonGroups(
            relationship = keptRelationship,
            groups = unionLabels(
                to.groups,
                from.groups,
                listOfNotNull(from.relationship).filter {
                    to.relationship != null && groupLabelKey(it) != groupLabelKey(to.relationship)
                }
            )
        )
        val remaining = members - source
        return copy(
            members = if (combined == PersonGroups()) remaining - destination
            else remaining + (destination to combined)
        )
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
    fun peopleIn(label: String, authorizedKeys: Set<String>): Set<String> {
        val requestedLabel = groupLabelKey(label)
        if (requestedLabel.isEmpty()) return emptySet()
        return members.asSequence().filter { (key, memberships) ->
            key in authorizedKeys &&
                memberships.labels().any { groupLabelKey(it) == requestedLabel }
        }.map { it.key }.toSet()
    }

    fun groupSuggestions(query: String, authorizedKeys: Set<String>): List<String> {
        val normalized = groupLabelKey(query)
        if (normalized.isEmpty()) return emptyList()
        return members.asSequence().filter { it.key in authorizedKeys }
            .flatMap { it.value.labels().asSequence() }
            .filter { groupLabelKey(it).contains(normalized) }
            .distinctBy { groupLabelKey(it) }
            .sortedWith(compareBy<String> { !groupLabelKey(it).startsWith(normalized) }
                .thenBy { groupLabelKey(it) })
            .toList()
    }
}

/**
 * Save a sheet edit against its opened snapshot, not against an unexamined
 * newer value. The host supplies its live, grant-authorized person roster at
 * commit time; a revoked or deleted identity must never be recreated.
 */
fun PersonGroupState.editIfUnchanged(
    personKey: String,
    opened: PersonGroups?,
    replacement: PersonGroups,
    currentAuthorizedPersonKeys: Set<String>
): PersonGroupChange? {
    if (personKey !in currentAuthorizedPersonKeys || members[personKey] != opened) return null
    return edit(personKey, replacement)
}

/** Undo holds the prior value rather than a stale complete map. */
data class PersonGroupChange(
    val after: PersonGroupState,
    val personKey: String,
    val previous: PersonGroups?
) {
    /**
     * Undo only the edit that this token represents. If another edit or a
     * committed lifecycle action changed this person since then, preserving
     * the newer value is safer than resurrecting an obsolete membership.
     * Other people's independently updated memberships are left untouched.
     */
    fun undo(
        current: PersonGroupState,
        currentAuthorizedPersonKeys: Set<String> = emptySet()
    ): PersonGroupState {
        // An Undo token proves the prior value, not that this person still
        // exists or remains authorized. Require a live roster for every
        // restoration, including a relationship-only edit that leaves an
        // entry in the membership map.
        if (personKey !in currentAuthorizedPersonKeys) return current
        // A later merge or delete may have removed the entry. In that case an
        // earlier edit token must not restore a person that no longer exists.
        // Removing the final label intentionally drops this entry. Its Undo
        // requires a current roster check; an old token alone is insufficient.
        if (current.members[personKey] != after.members[personKey]) return current
        return current.copy(members = if (previous == null) current.members - personKey
            else current.members + (personKey to previous))
    }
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
