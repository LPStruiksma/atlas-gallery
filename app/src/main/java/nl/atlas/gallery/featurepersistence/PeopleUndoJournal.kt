package nl.atlas.gallery.featurepersistence

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.ConfirmedFaces
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.MixedGroupMarks
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.withOnlyMixedGroupsChanged
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction

/** Exact committed write identity, not a closure or a UI message identity. */
data class PeopleUndoToken(val epoch: String, val generation: String, val id: String)

/** A changed key records both its prior and committed values; null means absent. */
data class PeopleUndoMapDelta(
    val before: Map<String, String?>, val after: Map<String, String?>
) {
    companion object { val NONE = PeopleUndoMapDelta(emptyMap(), emptyMap()) }
}
data class PeopleUndoSetDelta<T>(
    val removed: Set<T>, val added: Set<T>
) {
    val empty: Boolean get() = removed.isEmpty() && added.isEmpty()
}

/**
 * The metadata that CHANGED in a single committed People review operation.
 * No embeddings, media keys, images, or whole-library snapshot is persisted.
 */
data class PeopleUndoDelta(
    val confirmed: PeopleUndoMapDelta,
    val cannotLink: PeopleUndoSetDelta<Pair<String, String>>,
    val rejected: PeopleUndoSetDelta<Pair<String, String>>,
    val sameUnknown: PeopleUndoSetDelta<Pair<String, String>>,
    val mixedGroups: PeopleUndoSetDelta<Pair<String, String>>,
    val names: PeopleUndoMapDelta,
    val hidden: PeopleUndoSetDelta<String>,
    /** SPLIT-2A (#233): where an accepted split left faces nobody confirmed. */
    val placed: PeopleUndoMapDelta = PeopleUndoMapDelta.NONE,
    /**
     * SPLIT-2A (#233): the group anchor of each face whose group changed, for
     * a split or a change to what a split left. Grouping again from the facts
     * would not give those groups back. Empty with [groupsRecorded]: no group
     * changed, so they stay as they are.
     */
    val groups: PeopleUndoMapDelta = PeopleUndoMapDelta.NONE,
    /** Person key to the chosen cover face that this write dropped (COVER-3). */
    val covers: Map<String, String> = emptyMap(),
    /** SPLIT-2A (#233): which of the [cannotLink] facts an accepted split wrote itself. */
    val splitApart: PeopleUndoSetDelta<Pair<String, String>> = PeopleUndoSetDelta(emptySet(), emptySet()),
    /** The ignored faces that this write gave to somebody with a name (#2343). */
    val ignored: Set<String> = emptySet()
) {
    /**
     * Whether [PeopleUndoJournal.capture] looked at the groups: it does for a
     * change to what a split left, also when that moves no face to another
     * group. [covers] say nothing about it: any change can drop a cover.
     */
    internal val groupsRecorded: Boolean get() = placed.before.isNotEmpty() ||
        groups.before.isNotEmpty() || !splitApart.empty

    /** The lowest version of the journal that holds this. */
    internal val version: Int get() = when {
        ignored.isNotEmpty() -> 3
        groupsRecorded || covers.isNotEmpty() -> 2
        else -> 1
    }
}

/**
 * Pure half of the durable inverse. The SQLite writer stores this delta with
 * the operation id and resulting generation in the SAME transaction as the
 * mutation. A newer mutation, publication, permission change or an Undo
 * advances the fence or replaces the journal, so an old token cannot replay.
 */
object PeopleUndoJournal {
    fun supported(action: PeopleReviewAction): Boolean = when (action) {
        is PeopleReviewAction.SplitPerson, is PeopleReviewAction.UnassignFace,
        is PeopleReviewAction.SetPersonHidden, is PeopleReviewAction.NameCluster,
        is PeopleReviewAction.RenamePerson, is PeopleReviewAction.AcceptSplit -> true
        else -> false // No misleading Undo for a mutation without a proved inverse.
    }

    /**
     * SPLIT-2A (#233): giving faces to a person has a proved inverse only when
     * it changes what an accepted split left, for then [capture] records the
     * exact groups as well. A plain one stays without an Undo.
     */
    private fun supportedAfterSplit(action: PeopleReviewAction): Boolean =
        action is PeopleReviewAction.AssignCluster || action is PeopleReviewAction.MergePeople ||
            action is PeopleReviewAction.ReassignFace

    private fun mapChange(before: Map<String, String>, after: Map<String, String>): PeopleUndoMapDelta {
        val changed = (before.keys + after.keys).filterTo(LinkedHashSet()) { before[it] != after[it] }
        return PeopleUndoMapDelta(changed.associateWith { before[it] },
            changed.associateWith { after[it] })
    }

    private fun confirmedChange(before: ClusterReviewFacts, after: ClusterReviewFacts): PeopleUndoMapDelta {
        val changed = LinkedHashSet<NativeFaceObservationId>()
        ConfirmedFaces.of(before.confirmed).eachOtherThan(after.confirmed) { face, _ -> changed += face }
        ConfirmedFaces.of(after.confirmed).eachOtherThan(before.confirmed) { face, _ -> changed += face }
        return PeopleUndoMapDelta(changed.associate { it.localHex to before.confirmed[it]?.value },
            changed.associate { it.localHex to after.confirmed[it]?.value })
    }

    private fun <T> setChange(before: Set<T>, after: Set<T>): PeopleUndoSetDelta<T> =
        PeopleUndoSetDelta(before - after, after - before)

    fun capture(
        before: PeopleClusterReviewState, after: PeopleClusterReviewState,
        action: PeopleReviewAction
    ): PeopleUndoDelta? {
        val old = before.clusters.reviews
        val new = after.clusters.reviews
        val splitChanged = old.placed != new.placed || old.unsure != new.unsure ||
            old.splitApart != new.splitApart
        if (!supported(action) && !(splitChanged && supportedAfterSplit(action)) ||
            before.permissionEpoch != after.permissionEpoch) return null
        val a = PeopleReviewRecords.rows(old, confirmed = false)
        val b = PeopleReviewRecords.rows(new, confirmed = false)
        val groups = if (action is PeopleReviewAction.AcceptSplit || splitChanged)
            mapChange(ClusterPublication.membership(before.clusters),
                ClusterPublication.membership(after.clusters))
            else PeopleUndoMapDelta.NONE
        return PeopleUndoDelta(
            confirmedChange(old, new),
            setChange(a.cannotLink, b.cannotLink),
            setChange(a.rejected, b.rejected),
            setChange(a.sameUnknown, b.sameUnknown),
            setChange(a.mixedGroups, b.mixedGroups),
            mapChange(before.names.mapKeys { it.key.value },
                after.names.mapKeys { it.key.value }),
            setChange(before.hidden.mapTo(HashSet()) { it.value },
                after.hidden.mapTo(HashSet()) { it.value }),
            mapChange(a.placed, b.placed), groups, splitApart = setChange(a.splitApart, b.splitApart),
            ignored = (before.ignoredFaces - after.ignoredFaces).mapTo(HashSet()) { it.localHex }
        )
    }

    private fun restoreMap(current: Map<String, String>, delta: PeopleUndoMapDelta): Map<String, String>? {
        if (delta.before.keys != delta.after.keys) return null
        if (delta.after.any { (key, value) -> current[key] != value }) return null
        return current.toMutableMap().apply {
            for ((key, value) in delta.before) {
                if (value == null) remove(key) else put(key, value)
            }
        }
    }

    private fun <T> restoreSet(current: Set<T>, delta: PeopleUndoSetDelta<T>): Set<T>? {
        if (!current.containsAll(delta.added) || delta.removed.any { it in current }) return null
        return (current - delta.added) + delta.removed
    }

    /** Null is a truthful refusal; never replace a newer snapshot with old state. */
    fun restore(current: PeopleClusterReviewState, delta: PeopleUndoDelta): PeopleClusterReviewState? {
        val rows = PeopleReviewRecords.rows(current.clusters.reviews)
        val confirmed = restoreMap(rows.confirmed, delta.confirmed) ?: return null
        val cannotLink = restoreSet(rows.cannotLink, delta.cannotLink) ?: return null
        val rejected = restoreSet(rows.rejected, delta.rejected) ?: return null
        val same = restoreSet(rows.sameUnknown, delta.sameUnknown) ?: return null
        val mixed = restoreSet(rows.mixedGroups, delta.mixedGroups) ?: return null
        val names = restoreMap(current.names.mapKeys { it.key.value }, delta.names)
            ?: return null
        val hidden = restoreSet(current.hidden.mapTo(HashSet()) { it.value }, delta.hidden)
            ?: return null
        val placed = restoreMap(rows.placed, delta.placed) ?: return null
        val splitApart = restoreSet(rows.splitApart, delta.splitApart) ?: return null
        val restoredRows = PeopleReviewRecords.Rows(confirmed, cannotLink, rejected, same, mixed, placed,
            splitApart)
        val restoredFacts = PeopleReviewRecords.facts(restoredRows)
        val priorFacts = current.clusters.reviews
        val clusters = when {
            delta.groupsRecorded -> {
                val members = restoreMap(ClusterPublication.membership(current.clusters), delta.groups)
                    ?: return null
                // The recorded groups with the recorded facts, "not one person"
                // marks included: nothing is grouped or carried again.
                FaceClusterer.restore(current.clusters.modelVersion, current.clusters.policy,
                    current.clusters.faces.values,
                    members.entries.groupBy({ it.value }, { NativeFaceObservationId(it.key) }).values,
                    restoredFacts)
            }
            restoredFacts == priorFacts -> current.clusters
            restoredFacts.copy(mixedGroups = priorFacts.mixedGroups) == priorFacts ->
                current.clusters.withOnlyMixedGroupsChanged(restoredFacts)
            else -> MixedGroupMarks.carry(current.clusters,
                FaceClusterer.update(current.clusters, reviews = restoredFacts))
        }
        val restored = current.copy(clusters = clusters,
            names = names.mapKeys { PersonKey(it.key) },
            hidden = hidden.mapTo(HashSet()) { PersonKey(it) },
            ignoredFaces = current.ignoredFaces + delta.ignored.map(::NativeFaceObservationId),
            undoHistory = emptyList())
        PeopleReviewRecords.requireNames(restored.clusters, restored.names, restored.hidden)
        return restored
    }

    /**
     * Versioned binary metadata journal; DataInputStream works in Android and
     * JVM tests. Version 2 is version 1 followed by [PeopleUndoDelta.placed],
     * [PeopleUndoDelta.groups], [PeopleUndoDelta.covers] and
     * [PeopleUndoDelta.splitApart], and version 3 is version 2 followed by
     * [PeopleUndoDelta.ignored]. A delta without those is still written as
     * version 1, which an older build can read.
     */
    fun encode(delta: PeopleUndoDelta): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            val version = delta.version
            out.writeInt(version)
            fun map(value: PeopleUndoMapDelta) {
                out.writeInt(value.before.size)
                for (key in value.before.keys.sorted()) {
                    out.writeUTF(key)
                    for (v in listOf(value.before[key], value.after[key])) {
                        out.writeBoolean(v != null)
                        if (v != null) out.writeUTF(v)
                    }
                }
            }
            fun <T> set(value: PeopleUndoSetDelta<T>, write: (T) -> Unit) {
                out.writeInt(value.removed.size)
                value.removed.forEach(write)
                out.writeInt(value.added.size)
                value.added.forEach(write)
            }
            fun pairs(value: PeopleUndoSetDelta<Pair<String, String>>) =
                set(PeopleUndoSetDelta(value.removed.sortedWith(compareBy({ it.first }, { it.second })).toSet(),
                    value.added.sortedWith(compareBy({ it.first }, { it.second })).toSet())) {
                    out.writeUTF(it.first); out.writeUTF(it.second)
                }
            map(delta.confirmed)
            pairs(delta.cannotLink)
            pairs(delta.rejected)
            pairs(delta.sameUnknown)
            pairs(delta.mixedGroups)
            map(delta.names)
            set(delta.hidden) { out.writeUTF(it) }
            if (version >= 2) {
                map(delta.placed)
                map(delta.groups)
                map(PeopleUndoMapDelta(delta.covers, emptyMap()))
                pairs(delta.splitApart)
            }
            if (version >= 3) set(PeopleUndoSetDelta(delta.ignored, emptySet())) { out.writeUTF(it) }
        }
    }.toByteArray()

    fun decode(encoded: ByteArray): PeopleUndoDelta = DataInputStream(
        ByteArrayInputStream(encoded)).use { input ->
        val version = input.readInt()
        require(version in 1..3) { "Unsupported People Undo journal version $version" }
        fun count(): Int = input.readInt().also { require(it >= 0) { "Negative People Undo journal count" } }
        fun map(): PeopleUndoMapDelta {
            val before = LinkedHashMap<String, String?>()
            val after = LinkedHashMap<String, String?>()
            repeat(count()) {
                val key = input.readUTF()
                fun value(): String? = if (input.readBoolean()) input.readUTF() else null
                require(key !in before) { "Duplicate People Undo map key" }
                before[key] = value()
                after[key] = value()
            }
            return PeopleUndoMapDelta(before, after)
        }
        fun <T> set(read: () -> T): PeopleUndoSetDelta<T> {
            val removed = buildSet { repeat(count()) { add(read()) } }
            val added = buildSet { repeat(count()) { add(read()) } }
            require((removed intersect added).isEmpty()) { "Contradictory People Undo set" }
            return PeopleUndoSetDelta(removed, added)
        }
        fun pairs(): PeopleUndoSetDelta<Pair<String, String>> =
            set { input.readUTF() to input.readUTF() }
        val delta = try {
            val first = PeopleUndoDelta(map(), pairs(), pairs(), pairs(), pairs(), map(),
                set { input.readUTF() })
            val second = if (version == 1) first else first.copy(placed = map(), groups = map(),
                covers = map().before.mapValues { requireNotNull(it.value) { "People Undo cover without a face" } },
                splitApart = pairs())
            if (version < 3) second else second.copy(ignored = set { input.readUTF() }.removed)
        } catch (error: EOFException) {
            throw IllegalArgumentException("Truncated People Undo journal, version $version", error)
        }
        require(input.read() == -1) { "Trailing People Undo journal bytes" }
        delta
    }
}


/** One token is persisted for one accepted, reversible mutation only. */
data class PendingPeopleUndo(
    val id: String,
    val operation: String,
    val delta: PeopleUndoDelta,
    val tally: nl.atlas.gallery.featurepeople.identity.ReviewTally?
)

data class StoredPeopleUndo(
    val token: PeopleUndoToken,
    val operation: String,
    val delta: PeopleUndoDelta,
    val tally: nl.atlas.gallery.featurepeople.identity.ReviewTally?
)
