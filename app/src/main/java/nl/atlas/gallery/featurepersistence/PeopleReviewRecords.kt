package nl.atlas.gallery.featurepersistence

import nl.atlas.gallery.featureface.FaceEyes
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.ConfirmedFaces
import nl.atlas.gallery.featurepeople.cluster.FacePair
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.MixedGroup
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.RejectedPerson
import nl.atlas.gallery.featurepeople.cluster.eachFace
import java.time.LocalDate

/**
 * D2-5c part 1 (#434): durable identity review, stored by [FaceIndexStore]
 * schema v3. A human-authored snapshot read under one permission epoch:
 * [clusters] carries the confirmed, cannot-link and rejected-person facts in
 * [FaceClusterState.reviews]; [names] are the reviewed person names.
 *
 * [generation] changes on every review commit and every cluster publication.
 * Use it as `PeopleClusterReviewState.sourceGeneration` and pass it back to
 * [FaceIndexStore.commitPeopleReview]: a commit computed from an older
 * snapshot is refused instead of overwriting newer clusters or facts.
 */
data class StoredPeopleReview(
    val generation: String,
    val clusters: FaceClusterState,
    val names: Map<PersonKey, String>,
    /** Named people hidden from People (#551); always a subset of [names]. */
    val hidden: Set<PersonKey> = emptySet(),
    /** YEARS-1 (#586): ignored people. May hold a key whose name a merge took away: its Undo brings both back. */
    val ignored: Set<PersonKey> = emptySet(),
    /** YEARS-1 (#586): birth dates the owner typed, with the same freedom as [ignored]. */
    val birthDates: Map<PersonKey, LocalDate> = emptyMap(),
    /** #2389: made from the review before it and the faces that came since, without reading the library. */
    val followed: Boolean = false,
    /** #2343: the faces that were ignored with their group without a name. */
    val ignoredFaces: Set<NativeFaceObservationId> = emptySet()
)

/** #2389: a review that was read before, to make the next one of. */
class EarlierPeopleReview(val generation: String, val clusters: FaceClusterState)

/** YEARS-1 (#586): one edit beside the review facts, with the generation it replaced. */
data class StoredPersonEdit(val previous: String, val generation: String)

/** #2343: a group without a name was ignored, or no longer is: [faces] are those of it that changed. */
data class StoredFacesEdit(val edit: StoredPersonEdit, val faces: Set<NativeFaceObservationId>)

/** YEARS-1 (#586): what [FaceIndexStore.servedPersonYears] reads for "Through the years". */
data class StoredPersonYears(val born: LocalDate?, val faces: List<StoredYearsFace>)

/** #2028: a face on a photo, whoever it is; [quality] is best-shot quality 0..1, null when not computed. */
internal class StoredPhotoFace(val box: IndexedFaceBox, val quality: Float?)

/** YEARS-1 (#586): one of a person's faces in a photo. */
data class StoredYearsFace(
    val media: IndexedMedia,
    /** Confirmed by the owner, or else added by the grouping above its floor. */
    val confirmed: Boolean,
    /** Best-shot quality 0..1, or null when it has not been computed. */
    val quality: Float?,
    val belowSizeFloor: Boolean,
    val box: IndexedFaceBox,
    /** #2344: both eyes, or null when they are not known. */
    val eyes: FaceEyes? = null,
    /** #2344: [eyes] come from a closer look, or there is nothing to be had from one. */
    val eyesSettled: Boolean = false,
    /** Only when it was asked for. */
    val uid: String? = null
)

/**
 * SWAP-L1 (#1531): the published faces of ONE person, as [FaceIndexStore.personFaces]
 * reads them without the whole-library cluster state. Face uids only, each list in uid order.
 */
data class StoredPersonFaces(
    /** Faces a person confirmed for this person. */
    val confirmed: List<String>,
    /** Faces grouping showed under this person on its own (#580), not confirmed for anyone. */
    val autoAdded: List<String>,
    /** Faces with a "not this person" decision for this person. */
    val rejected: Set<String>
)

/** Lightweight, persisted-table-backed People home entry; no vectors or cluster state. */
data class StoredPersonSummary(
    val name: String,
    val faceCount: Int,
    val coverFaceUid: String,
    val mediaCount: Int = 0,
    val firstAppearanceMs: Long? = null,
    val mostRecentAppearanceMs: Long? = null,
    val photoCount: Int = mediaCount,
    val videoCount: Int = 0
) {
    init {
        require(mediaCount >= 0 && photoCount >= 0 && videoCount >= 0 &&
            photoCount.toLong() + videoCount.toLong() == mediaCount.toLong())
    }
}

/**
 * #579: an unnamed group of at least [FaceIndexStore.PEOPLE_HOME_MIN_GROUP]
 * faces, named by its anchor (smallest member) face, which is also its cover.
 */
data class StoredUnnamedGroup(val anchorUid: String, val faceCount: Int)

/** One permission-scoped, review-generation-scoped People home snapshot. */
data class StoredPeopleHome(
    val generation: String,
    val people: Map<PersonKey, StoredPersonSummary>,
    /** #579: largest first, then by anchor; at most [FaceIndexStore.PEOPLE_HOME_MAX_GROUPS]. */
    val unnamed: List<StoredUnnamedGroup> = emptyList()
)

/**
 * Pure (no SQLite) half of the v3 identity tables, shared by [FaceIndexStore]
 * and JVM tests: row shapes, validation and the row delta a commit writes.
 * Row keys are native observation hex IDs and opaque person keys only.
 */
object PeopleReviewRecords {
    const val MAX_NAME_LENGTH = 80

    /** YEARS-1 (#586): a birth date as it is stored and backed up, such as 2009-03-14. */
    fun bornText(date: LocalDate): String {
        require(validBorn(date)) { "Not a birth date: $date" }
        return date.toString()
    }

    fun validBorn(date: LocalDate): Boolean = date.year in 1900..9999

    /** Same rule as the review reducer: trimmed, 1..80 chars, no control chars. */
    fun validName(value: String): Boolean {
        val cleaned = value.trim()
        return cleaned.isNotEmpty() && cleaned.length <= MAX_NAME_LENGTH &&
            cleaned == value && value.none { Character.isISOControl(it) }
    }

    fun generation(revision: Long): String {
        require(revision >= 0)
        return "people-review:$revision"
    }

    /** Table rows for one set of facts; cannot-link pairs are stored ordered (a < b). */
    data class Rows(
        val confirmed: Map<String, String>,
        val cannotLink: Set<Pair<String, String>>,
        val rejected: Set<Pair<String, String>>,
        /** #580 "same person" answers for two unnamed groups, stored ordered (a < b). */
        val sameUnknown: Set<Pair<String, String>> = emptySet(),
        /** HUB-1A (#210) "not one person" groups: anchor face uid to membership fingerprint. */
        val mixedGroups: Set<Pair<String, String>> = emptySet(),
        /** SPLIT-2A (#233): face uid to the person an accepted split left it with, [NOBODY] or [UNSURE]. */
        val placed: Map<String, String> = emptyMap(),
        /** SPLIT-2A (#233): the [cannotLink] pairs an accepted split wrote itself. */
        val splitApart: Set<Pair<String, String>> = emptySet()
    )

    /** [Rows.placed] for a face in an unnamed group a split made. A person key is never blank. */
    const val NOBODY = ""
    /** [Rows.placed] for a face a split of an unnamed group left as Unsure. */
    const val UNSURE = " "

    /** Without [confirmed] those rows are left out: there may be 150,000 of them, and an answer is about a few. */
    fun rows(facts: ClusterReviewFacts, confirmed: Boolean = true): Rows = Rows(
        confirmed = if (!confirmed) emptyMap() else HashMap<String, String>(facts.confirmed.size * 2).also {
            facts.confirmed.eachFace { face, person -> it[face.localHex] = person.value }
        },
        cannotLink = facts.cannotLink.mapTo(HashSet()) { it.first.localHex to it.second.localHex },
        rejected = facts.rejectedPeople.mapTo(HashSet()) { it.observation.localHex to it.person.value },
        sameUnknown = facts.sameUnknown.mapTo(HashSet()) { it.first.localHex to it.second.localHex },
        mixedGroups = facts.mixedGroups.mapTo(HashSet()) { it.anchor.localHex to it.fingerprint },
        placed = facts.placed.entries.associate { (f, p) ->
            f.localHex to (p?.value ?: if (f in facts.unsure) UNSURE else NOBODY)
        },
        splitApart = facts.splitApart.mapTo(HashSet()) { it.first.localHex to it.second.localHex }
    )

    /** [Rows.confirmed], where a person is one text however many faces are theirs (#2736). */
    class Confirmed(expected: Int) {
        internal val faces = ConfirmedFaces(expected)
        private val people = HashMap<String, String>()
        fun add(face: String, person: String) {
            faces[NativeFaceObservationId(face)] = PersonKey(people.getOrPut(person) { person })
        }
    }

    fun facts(rows: Rows): ClusterReviewFacts = facts(rows, Confirmed(rows.confirmed.size).also {
        for ((face, person) in rows.confirmed) it.add(face, person)
    })

    /** The facts of [rows], but the confirmed faces are [confirmed]. */
    fun facts(rows: Rows, confirmed: Confirmed): ClusterReviewFacts = ClusterReviewFacts(
        confirmed = confirmed.faces,
        cannotLink = rows.cannotLink.mapTo(HashSet()) { (a, b) ->
            FacePair.of(NativeFaceObservationId(a), NativeFaceObservationId(b))
        },
        rejectedPeople = rows.rejected.mapTo(HashSet()) { (f, p) ->
            RejectedPerson(NativeFaceObservationId(f), PersonKey(p))
        },
        sameUnknown = rows.sameUnknown.mapTo(HashSet()) { (a, b) ->
            FacePair.of(NativeFaceObservationId(a), NativeFaceObservationId(b))
        },
        mixedGroups = rows.mixedGroups.mapTo(HashSet()) { (anchor, fingerprint) ->
            MixedGroup(NativeFaceObservationId(anchor), fingerprint)
        },
        placed = rows.placed.entries.associate { (f, p) ->
            NativeFaceObservationId(f) to if (p.isBlank()) null else PersonKey(p)
        },
        unsure = rows.placed.filterValues { it == UNSURE }.keys.mapTo(HashSet(), ::NativeFaceObservationId),
        splitApart = rows.splitApart.mapTo(HashSet()) { (a, b) ->
            FacePair.of(NativeFaceObservationId(a), NativeFaceObservationId(b))
        }
    )

    /**
     * #580: rows of `people_matched` (face uid to person key) that [clusters]
     * implies: every face grouping showed under a named person on its own
     * ([FaceClusterState.matched]). The store keeps the table equal to this
     * after every publication and review commit.
     */
    fun matchedRows(clusters: FaceClusterState): Map<String, String> =
        clusters.matched.entries.associate { it.key.localHex to it.value.person.value }

    /** Rows to delete and to insert so that [old] becomes [new]; unchanged rows are kept. */
    class SetDelta<T>(val delete: List<T>, val insert: List<T>)
    fun <T> setDelta(old: Set<T>, new: Set<T>): SetDelta<T> =
        SetDelta(old.filter { it !in new }, new.filter { it !in old })

    /** Map rows: a changed value is a delete plus an insert of that key. */
    fun <K, V : Any> mapDelta(old: Map<K, V>, new: Map<K, V>): SetDelta<Pair<K, V>> {
        fun rows(of: Map<K, V>, other: Map<K, V>) =
            of.entries.mapNotNull { (key, value) -> if (other[key] == value) null else key to value }
        return SetDelta(rows(old, new), rows(new, old))
    }

    /**
     * Commit-time invariants the store checks before writing: valid names,
     * every confirmed person is named, and the unknown clusters plus the
     * confirmed faces account for every face in [clusters] exactly once.
     */
    fun requireConsistent(
        clusters: FaceClusterState, names: Map<PersonKey, String>,
        hidden: Set<PersonKey> = emptySet()
    ) {
        requireNames(clusters, names, hidden)
        val facts = clusters.reviews
        val confirmedPresent = facts.confirmed.keys.count { it in clusters }
        val membership = ClusterPublication.membership(clusters)
        require(membership.keys.none { NativeFaceObservationId(it) in facts.confirmed }) {
            "A confirmed face is still in an unknown cluster"
        }
        require(membership.size + confirmedPresent == clusters.faceCount) {
            "Unknown clusters and confirmed faces do not cover every face"
        }
    }

    /** The part of [requireConsistent] about who the faces are confirmed for. */
    fun requireNames(clusters: FaceClusterState, names: Map<PersonKey, String>, hidden: Set<PersonKey>) {
        require(names.size <= ClusterReviewFacts.MAX_FACTS) { "Too many person names" }
        require(names.keys.containsAll(hidden)) { "A hidden person must be named" }
        require(names.values.all(::validName)) { "Invalid reviewed person name" }
        require(clusters.reviews.confirmed.values.all { it in names }) {
            "A confirmed face belongs to an unnamed person"
        }
    }
}
