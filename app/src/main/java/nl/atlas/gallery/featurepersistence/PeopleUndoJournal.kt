package nl.atlas.gallery.featurepersistence

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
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
)
data class PeopleUndoSetDelta<T>(
    val removed: Set<T>, val added: Set<T>
)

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
    val hidden: PeopleUndoSetDelta<String>
)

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
        is PeopleReviewAction.RenamePerson, is PeopleReviewAction.MergeGroups -> true
        else -> false // No misleading Undo for a mutation without a proved inverse.
    }

    private fun mapChange(before: Map<String, String>, after: Map<String, String>): PeopleUndoMapDelta {
        val changed = (before.keys + after.keys).filterTo(LinkedHashSet()) { before[it] != after[it] }
        return PeopleUndoMapDelta(changed.associateWith { before[it] },
            changed.associateWith { after[it] })
    }

    private fun <T> setChange(before: Set<T>, after: Set<T>): PeopleUndoSetDelta<T> =
        PeopleUndoSetDelta(before - after, after - before)

    fun capture(
        before: PeopleClusterReviewState, after: PeopleClusterReviewState,
        action: PeopleReviewAction
    ): PeopleUndoDelta? {
        if (!supported(action) || before.permissionEpoch != after.permissionEpoch) return null
        val a = PeopleReviewRecords.rows(before.clusters.reviews)
        val b = PeopleReviewRecords.rows(after.clusters.reviews)
        return PeopleUndoDelta(
            mapChange(a.confirmed, b.confirmed),
            setChange(a.cannotLink, b.cannotLink),
            setChange(a.rejected, b.rejected),
            setChange(a.sameUnknown, b.sameUnknown),
            setChange(a.mixedGroups, b.mixedGroups),
            mapChange(before.names.mapKeys { it.key.value },
                after.names.mapKeys { it.key.value }),
            setChange(before.hidden.mapTo(HashSet()) { it.value },
                after.hidden.mapTo(HashSet()) { it.value })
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
        val restoredRows = PeopleReviewRecords.Rows(confirmed, cannotLink, rejected, same, mixed)
        val restoredFacts = PeopleReviewRecords.facts(restoredRows)
        val priorFacts = current.clusters.reviews
        val clusters = when {
            restoredFacts == priorFacts -> current.clusters
            restoredFacts.copy(mixedGroups = priorFacts.mixedGroups) == priorFacts ->
                current.clusters.withOnlyMixedGroupsChanged(restoredFacts)
            else -> MixedGroupMarks.carry(current.clusters,
                FaceClusterer.update(current.clusters, reviews = restoredFacts))
        }
        val restored = current.copy(clusters = clusters,
            names = names.mapKeys { PersonKey(it.key) },
            hidden = hidden.mapTo(HashSet()) { PersonKey(it) }, undoHistory = emptyList())
        PeopleReviewRecords.requireConsistent(restored.clusters, restored.names, restored.hidden)
        return restored
    }

    /** Versioned binary metadata journal; DataInputStream works in Android and JVM tests. */
    fun encode(delta: PeopleUndoDelta): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(1)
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
        }
    }.toByteArray()

    fun decode(encoded: ByteArray): PeopleUndoDelta = DataInputStream(
        ByteArrayInputStream(encoded)).use { input ->
        require(input.readInt() == 1) { "Unsupported People Undo journal version" }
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
        val delta = PeopleUndoDelta(map(), pairs(), pairs(), pairs(), pairs(), map(),
            set { input.readUTF() })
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
