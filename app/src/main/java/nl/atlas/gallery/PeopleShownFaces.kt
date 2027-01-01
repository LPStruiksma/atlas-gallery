package nl.atlas.gallery

import android.database.SQLException
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.showcase.RepresentativeFaces
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.SamePersonQueueItem
import nl.atlas.gallery.featurepeopleui.samePersonSideFaces
import nl.atlas.gallery.featurepersistence.FaceIndexStore

/**
 * #170: which faces a screen draws for a group when only a few fit ([RepresentativeFaces]), kept in
 * memory so the same group shows the same faces. Ids only, no pictures; whether a face may still be
 * drawn is decided where its picture is read. Without the index's answer the order stays as it was.
 */
internal class PeopleShownFaces(
    private val store: FaceIndexStore,
    private val current: (epoch: String) -> Boolean,
    /** Media the owner has hidden, a new set after each change; null while that is not known yet. */
    private val hidden: () -> Set<String>?
) {
    private data class Key(
        val size: Int, val first: NativeFaceObservationId, val last: NativeFaceObservationId, val all: Int, val count: Int
    )
    private class Chosen(val faces: List<NativeFaceObservationId>, val hidden: Set<String>?)
    private class Kept<K : Any> : LinkedHashMap<K, Chosen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Chosen>?) = size > KEPT
    }
    private val samples = Kept<Key>()
    private val groups = Kept<NativeFaceObservationId>()

    private fun key(faces: List<NativeFaceObservationId>, count: Int) =
        Key(faces.size, faces.first(), faces.last(), faces.hashCode(), count)

    private fun <K : Any> kept(of: Kept<K>, key: K): List<NativeFaceObservationId>? = synchronized(this) { of[key] }
        ?.takeIf { it.hidden === hidden() }?.faces

    /** What [choose] answers, when it is known already. */
    fun ready(faces: List<NativeFaceObservationId>, count: Int): List<NativeFaceObservationId>? =
        if (faces.size <= 1) faces else kept(samples, key(faces, count))

    /** The [count] of [faces] to show, best first. Blocking; IO only. */
    fun choose(epoch: String, faces: List<NativeFaceObservationId>, count: Int): List<NativeFaceObservationId> {
        ready(faces, count)?.let { return it }
        val without = hidden()
        val chosen = read { RepresentativeFaces.choose(faces, count, without.orEmpty(),
            { store.faceShots(epoch, it) }, { store.faceVectors(epoch, it) }) }
            ?: return RepresentativeFaces.choose(faces, count, shots = { emptyList() }, vectors = { emptyMap() })
        if (current(epoch)) synchronized(this) { samples[key(faces, count)] = Chosen(chosen, without) }
        return chosen
    }

    /** All of [faces], the clearest of each moment first; hidden photos and what the index leaves out come last. Blocking; IO only. */
    fun all(epoch: String, faces: List<NativeFaceObservationId>): List<NativeFaceObservationId> {
        val without = hidden().orEmpty()
        val order = read {
            val (last, first) = store.faceShots(epoch, faces).partition { it.mediaKey in without }
            (RepresentativeFaces.clearestOfEachMoment(first) + RepresentativeFaces.clearestOfEachMoment(last)).map { it.face }
        } ?: return faces
        return (order + faces).distinct()
    }

    fun groupReady(anchor: NativeFaceObservationId): NativeFaceObservationId? = kept(groups, anchor)?.first()

    /**
     * The one face for the published unnamed group [anchor], never one of a hidden photo. It stays the
     * same for as long as it is in the group. Blocking; IO only.
     */
    fun group(epoch: String, anchor: NativeFaceObservationId): NativeFaceObservationId {
        val without = hidden() ?: return anchor
        return read {
            groupReady(anchor)?.takeIf { store.inGroup(epoch, it, anchor) }?.let { return it }
            val faces = store.groupFaces(epoch, anchor, RepresentativeFaces.MAX_SHOTS)
            if (faces.isEmpty()) return anchor
            val chosen = RepresentativeFaces.choose(faces, 1, without,
                { store.faceShots(epoch, it) }, { store.faceVectors(epoch, it) })
            if (current(epoch)) synchronized(this) { groups[anchor] = Chosen(chosen, without) }
            chosen.first()
        } ?: anchor
    }

    /** [item] with the clear faces of both its sides in [state]. Blocking; IO only. */
    fun question(epoch: String, state: PeopleClusterReviewState, item: SamePersonQueueItem): SamePersonQueueItem {
        val (subject, other) = samePersonSideFaces(state, item) ?: return item
        return item.copy(subjectSamples = choose(epoch, subject, item.subjectSamples.size),
            otherSamples = choose(epoch, other, item.otherSamples.size))
    }

    @Synchronized fun clear() { samples.clear(); groups.clear() }

    /** A picture less well chosen is no reason to show none: the caller goes on without the index. */
    private inline fun <T : Any> read(from: () -> T): T? = try {
        from()
    } catch (failed: SQLException) {
        Log.w("ATLAS_PEOPLE", "event=shown_faces_not_read", failed)
        null
    }

    private companion object {
        const val KEPT = 128
    }
}

/**
 * [faces] with the [count] clearest and most typical first, or null until they are chosen, so a face
 * is never swapped for a better one on screen. While [group] is the same and has not lost one of the
 * faces shown, they stay.
 */
@Composable
internal fun rememberClearFaces(
    host: PeopleDiscoveryHost, epoch: String?, group: Any, faces: List<NativeFaceObservationId>, count: Int
): List<NativeFaceObservationId>? {
    var chosen by remember(group) { mutableStateOf(host.shownFaces.ready(faces, count)) }
    LaunchedEffect(group, faces, epoch) {
        if (chosen?.let { it.size == minOf(count, faces.size) && faces.containsAll(it) } == true) return@LaunchedEffect
        chosen = host.shownFaces.ready(faces, count) ?: if (epoch == null) null
            else withContext(Dispatchers.IO) { host.shownFaces.choose(epoch, faces, count) }
    }
    val first = chosen ?: return null
    return remember(first, faces) {
        val inGroup = faces.toHashSet()
        val shown = first.filterTo(LinkedHashSet()) { it in inGroup }
        shown.toList() + faces.filter { it !in shown }
    }
}

/** [faces] in [PeopleShownFaces.all]'s order; null until it is known. New faces of [group] join at the end. */
@Composable
internal fun rememberAllFaces(
    host: PeopleDiscoveryHost, epoch: String?, group: Any, faces: List<NativeFaceObservationId>
): List<NativeFaceObservationId>? {
    var order by remember(group) { mutableStateOf<List<NativeFaceObservationId>?>(null) }
    LaunchedEffect(group, epoch) {
        if (order == null && epoch != null)
            order = withContext(Dispatchers.IO) { host.shownFaces.all(epoch, faces) }
    }
    val known = order ?: return null
    return remember(known, faces) {
        val left = faces.toCollection(LinkedHashSet())
        known.filter(left::remove) + left
    }
}

/** The face to draw for the unnamed group [anchor]; null until it is known. */
@Composable
internal fun rememberGroupFace(
    host: PeopleDiscoveryHost, epoch: String?, anchor: NativeFaceObservationId
): NativeFaceObservationId? {
    val version by host.changes.collectAsState()
    var face by remember(anchor) { mutableStateOf(host.shownFaces.groupReady(anchor)) }
    LaunchedEffect(anchor, epoch, version) {
        if (epoch != null) face = withContext(Dispatchers.IO) { host.shownFaces.group(epoch, anchor) }
    }
    return face
}

/** [PersonFaceImage] for an unnamed group: one of its clear faces instead of the one it is filed under. */
@Composable
internal fun GroupFaceImage(host: PeopleDiscoveryHost, epoch: String?, anchor: NativeFaceObservationId) =
    PersonFaceImage(host, epoch, rememberGroupFace(host, epoch, anchor))

/** True around a portrait whose face id says which unnamed group it is, not which face to draw. */
internal val LocalPortraitOfGroup = staticCompositionLocalOf { false }
