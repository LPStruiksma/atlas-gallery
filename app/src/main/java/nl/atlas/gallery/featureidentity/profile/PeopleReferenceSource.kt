package nl.atlas.gallery.featureidentity.profile

import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceLocation
import nl.atlas.gallery.peopleReadTime

/*
 * IDS-4 (#472): read-only bridge from ATLAS People to identity profiles.
 * Reads use FaceIndexStore's active permission epoch and publication gates,
 * including the bounded WAL projection. Nothing here writes People state, copies a
 * People name, or re-derives an identity: People stays the only authority.
 */

/** People's human and engine facts, keyed by native face uid and opaque person key. */
data class PeopleFaceFacts(
    /** Faces a person confirmed: face uid -> person key. */
    val confirmed: Map<String, String>,
    /** Faces the engine added to a named person on its own (#580): face uid -> person key. */
    val autoAdded: Map<String, String>,
    /** "Not this person" decisions: (face uid, person key). */
    val rejected: Set<Pair<String, String>>
)

/** The narrow People read surface this unit needs; production is [FaceIndexStorePeopleReads]. */
interface PeopleFaceReads {
    fun activeEpoch(): String?
    /** Null while People is revoked, superseded or not yet published. */
    fun facts(epoch: String): PeopleFaceFacts?
    /**
     * SWAP-L1 (#1531): the facts about [person] only, same gate as [facts]. Every other
     * person's faces may be missing from the result, so use it only for [person]. The
     * default reads everything; production reads one person without the whole library.
     */
    fun personFacts(epoch: String, person: String): PeopleFaceFacts? = facts(epoch)
    /** Null selects the portable personFacts path on readers without a WAL snapshot. */
    fun referenceFaces(epoch: String, person: String, limit: Int): PeopleFacesRead? = null
    /** Null for an unknown face, a stale epoch, or a source not processed at its current revision. */
    fun location(epoch: String, faceUid: String): IndexedFaceLocation?
    /** True when the user said "not a face" for this observation. */
    fun notAFace(epoch: String, faceUid: String): Boolean
}

/** Adapter over the existing People store; read calls only. Call from an IO worker. */
class FaceIndexStorePeopleReads(private val store: FaceIndexStore) : PeopleFaceReads {
    override fun activeEpoch(): String? = peopleReadTime("references_epoch") { store.activeEpoch() }

    override fun facts(epoch: String): PeopleFaceFacts? {
        val review = store.peopleReview(epoch) ?: return null
        val clusters = review.clusters
        return PeopleFaceFacts(
            confirmed = clusters.reviews.confirmed.entries.associate { it.key.localHex to it.value.value },
            autoAdded = clusters.matched.entries.associate { it.key.localHex to it.value.person.value },
            rejected = clusters.reviews.rejectedPeople.mapTo(HashSet()) { it.observation.localHex to it.person.value }
        )
    }

    override fun personFacts(epoch: String, person: String): PeopleFaceFacts? {
        val faces = store.personFaces(epoch, PersonKey(person)) ?: return null
        return PeopleFaceFacts(
            confirmed = faces.confirmed.associateWith { person },
            autoAdded = faces.autoAdded.associateWith { person },
            rejected = faces.rejected.mapTo(HashSet()) { it to person }
        )
    }

    override fun referenceFaces(epoch: String, person: String, limit: Int): PeopleFacesRead? {
        if (android.os.Build.VERSION.SDK_INT < 35) return null
        val key = PersonKey(person)
        val db = store.readableDatabase
        // Keep the store's servability check and all candidate pages in one WAL
        // snapshot. The host checks the live grant again outside this transaction.
        peopleReadTime("references_begin") { db.beginTransactionReadOnly() }
        try {
            val generation = peopleReadTime("references_generation") { store.peopleReviewGeneration(epoch) }
            if (generation == null) return PeopleFacesRead.Unavailable
            return peopleReadTime("reference_faces") { candidates(db, epoch, key, limit) }
        } finally {
            db.endTransaction()
        }
    }

    private fun candidates(
        db: android.database.sqlite.SQLiteDatabase, epoch: String, key: PersonKey, limit: Int
    ): PeopleFacesRead {
        val out = ArrayList<PeopleFaceCandidate>()
        // Sort just membership keys. Only probe embeddings and locations for
        // as many pages as we need, including replacements for excluded rows.
        for (basis in PeopleFaceBasis.entries) {
            val confirmed = basis == PeopleFaceBasis.CONFIRMED
            val table = if (confirmed) "people_confirmed" else "people_matched"
            val excludeConfirmed = if (confirmed) "" else
                "AND NOT EXISTS (SELECT 1 FROM people_confirmed p WHERE p.face_uid=m.face_uid)"
            db.rawQuery("""SELECT m.face_uid FROM $table m WHERE m.person_key=?1
                $excludeConfirmed
                AND NOT EXISTS (SELECT 1 FROM people_rejected r
                    WHERE r.face_uid=m.face_uid AND r.person_key=?1)
                ORDER BY m.face_uid""", arrayOf(key.value)).use { ids ->
                while (out.size < limit) {
                    val page = ArrayList<String>()
                    val size = (limit - out.size).coerceIn(32, 500)
                    while (page.size < size && ids.moveToNext()) page.add(ids.getString(0))
                    if (page.isEmpty()) break
                    val marks = page.joinToString(",") { "?" }
                    db.rawQuery("""SELECT f.face_uid,f.media_key,c.revision,f.l,f.t,f.r,f.b
                        FROM faces f
                        CROSS JOIN embeddings e ON e.face_uid=f.face_uid
                        CROSS JOIN catalog c ON c.media_key=f.media_key
                        CROSS JOIN control a ON a.singleton=1 AND a.active_epoch=?
                        WHERE f.face_uid IN ($marks) AND f.frame_ms IS NULL
                        AND e.model_version=a.embedder_version AND c.state='processed'
                        AND c.revision=e.source_revision
                        AND NOT EXISTS (SELECT 1 FROM face_reviews r WHERE r.media_key=f.media_key
                            AND r.ordinal=f.ordinal AND r.decision='NOT_A_FACE')
                        ORDER BY f.face_uid""", arrayOf(epoch, *page.toTypedArray())).use { c ->
                        while (out.size < limit && c.moveToNext()) {
                            out += PeopleFaceCandidate(c.getString(0), c.getString(1), c.getString(2),
                                ReferenceFaceBox(c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6)), basis)
                        }
                    }
                }
            }
            if (out.size == limit) break
        }
        return PeopleFacesRead.Faces(out)
    }

    override fun location(epoch: String, faceUid: String): IndexedFaceLocation? =
        store.faceLocation(epoch, faceUid)

    override fun notAFace(epoch: String, faceUid: String): Boolean =
        store.reviewObservationState(epoch, faceUid) == "NOT_A_FACE"
}

/** How People holds a face of the person. */
enum class PeopleFaceBasis { CONFIRMED, AUTO_ADDED }

/** One of a person's faces as People holds it now; becomes a reference only when the user keeps it. */
data class PeopleFaceCandidate(
    val faceUid: String,
    val mediaKey: String,
    val revision: String,
    val box: ReferenceFaceBox,
    val basis: PeopleFaceBasis
) {
    fun toDraft(origin: ReferenceOrigin = ReferenceOrigin.SUGGESTED_FROM_PEOPLE): IdentityReferenceDraft {
        require(origin != ReferenceOrigin.MANUAL) { "A People face is not a manual reference" }
        return IdentityReferenceDraft(mediaKey, revision, box, landmarks = null, origin = origin, peopleFaceUid = faceUid)
    }
}

sealed interface PeopleFacesRead {
    /** People is not readable now (no grant, superseded, not yet published). Nothing is inferred. */
    data object Unavailable : PeopleFacesRead
    data class Faces(val faces: List<PeopleFaceCandidate>) : PeopleFacesRead
}

/** Result of checking one stored reference against its source. */
sealed interface ReferenceCheck {
    data object Fresh : ReferenceCheck
    /** The source cannot be checked now (People revoked, media out of scope): change nothing. */
    data object Unknown : ReferenceCheck
    data class Stale(val reason: StaleReason) : ReferenceCheck
}

/** What the media layer says about a manual reference's photo. */
enum class MediaPresence { PRESENT, REVISED, GONE, UNKNOWN }

/**
 * Checks a manual reference's photo by its canonical key and revision.
 * The host wires this to its media grant; UNKNOWN never marks anything stale.
 */
fun interface ReferenceMediaProbe {
    fun presence(mediaKey: String, revision: String): MediaPresence
}

/** Pure selection rules, shared by [PeopleReferenceSource] and JVM tests. */
object PeopleReferenceRules {
    /**
     * Face uids People holds for [person]: confirmed first, then auto-added,
     * each in face-uid order. A face with a "not this person" decision for
     * [person] is left out even if a stale row still names it.
     */
    fun eligibleFaces(facts: PeopleFaceFacts, person: String): List<Pair<String, PeopleFaceBasis>> {
        fun rejected(uid: String) = (uid to person) in facts.rejected
        val confirmed = facts.confirmed.filter { it.value == person && !rejected(it.key) }.keys.sorted()
        val auto = facts.autoAdded.filter { it.value == person && it.key !in facts.confirmed && !rejected(it.key) }
            .keys.sorted()
        return confirmed.map { it to PeopleFaceBasis.CONFIRMED } + auto.map { it to PeopleFaceBasis.AUTO_ADDED }
    }

    /** Is [faceUid] still the person's face in People? */
    fun stillHeld(facts: PeopleFaceFacts, person: String, faceUid: String): Boolean =
        (faceUid to person) !in facts.rejected &&
            (facts.confirmed[faceUid] == person || (faceUid !in facts.confirmed && facts.autoAdded[faceUid] == person))

    /** Staleness of a People face from its current location; null location means People lost the face. */
    fun peopleFaceCheck(
        reference: IdentityReference, location: IndexedFaceLocation?, heldByPerson: Boolean?
    ): ReferenceCheck = when {
        location == null -> ReferenceCheck.Stale(StaleReason.FACE_GONE)
        location.media.key != reference.mediaKey -> ReferenceCheck.Stale(StaleReason.FACE_GONE)
        location.media.revision != reference.revision -> ReferenceCheck.Stale(StaleReason.MEDIA_REVISED)
        heldByPerson == false -> ReferenceCheck.Stale(StaleReason.LEFT_PERSON)
        else -> ReferenceCheck.Fresh
    }

    fun mediaCheck(presence: MediaPresence): ReferenceCheck = when (presence) {
        MediaPresence.PRESENT -> ReferenceCheck.Fresh
        MediaPresence.REVISED -> ReferenceCheck.Stale(StaleReason.MEDIA_REVISED)
        MediaPresence.GONE -> ReferenceCheck.Stale(StaleReason.MEDIA_GONE)
        MediaPresence.UNKNOWN -> ReferenceCheck.Unknown
    }
}

/**
 * Reads a People person's faces for a profile and checks stored references.
 * Read-only by construction: it only holds a [PeopleFaceReads].
 */
class PeopleReferenceSource(private val reads: PeopleFaceReads) {

    /**
     * Up to [limit] of [person]'s photo faces: confirmed ones first, then
     * ones the engine added on its own. Rejected, taken-out and "not a face"
     * observations are excluded; video keyframes are left out (a reference
     * is a still photo). Blocking; IO only.
     */
    fun faces(person: String, limit: Int = 200): PeopleFacesRead {
        require(IdentityProfileRules.validPersonKey(person)) { "Invalid person key" }
        require(limit in 1..2_000) { "Limit must be 1..2000" }
        val epoch = reads.activeEpoch() ?: return PeopleFacesRead.Unavailable
        reads.referenceFaces(epoch, person, limit)?.let {
            return if (reads.activeEpoch() == epoch) it else PeopleFacesRead.Unavailable
        }
        // SWAP-L1 (#1531): one person's rows, never the whole-library cluster state.
        val facts = reads.personFacts(epoch, person) ?: return PeopleFacesRead.Unavailable
        val out = ArrayList<PeopleFaceCandidate>()
        for ((uid, basis) in PeopleReferenceRules.eligibleFaces(facts, person)) {
            if (out.size >= limit) break
            val location = reads.location(epoch, uid) ?: continue
            if (location.frameMs != null) continue
            if (reads.notAFace(epoch, uid)) continue
            val b = location.box
            out += PeopleFaceCandidate(uid, location.media.key, location.media.revision,
                ReferenceFaceBox(b.left, b.top, b.right, b.bottom), basis)
        }
        // A re-read: if the grant moved while we read, report nothing rather than a mix.
        if (reads.activeEpoch() != epoch) return PeopleFacesRead.Unavailable
        return PeopleFacesRead.Faces(out)
    }

    /**
     * Checks every reference of [profile]. People-face references are checked
     * against People (face still there, same revision and, for a People
     * suggestion, still the linked person's); others go to [media]. Unknown
     * results change nothing.
     */
    fun check(profile: IdentityProfile, media: ReferenceMediaProbe): Map<String, ReferenceCheck> {
        val epoch = reads.activeEpoch()
        val facts = epoch?.let { reads.facts(it) }
        val out = LinkedHashMap<String, ReferenceCheck>()
        for (variant in profile.variants) for (reference in variant.references) {
            val uid = reference.peopleFaceUid
            out[reference.id] = if (uid != null) {
                if (epoch == null || facts == null) ReferenceCheck.Unknown
                else {
                    // Only a People suggestion depends on People's membership; a face
                    // the user picked themselves only has to still exist.
                    val person = profile.peoplePersonKey
                    val held = if (reference.origin == ReferenceOrigin.SUGGESTED_FROM_PEOPLE && person != null)
                        PeopleReferenceRules.stillHeld(facts, person, uid) else null
                    PeopleReferenceRules.peopleFaceCheck(reference, reads.location(epoch, uid), held)
                }
            } else PeopleReferenceRules.mediaCheck(media.presence(reference.mediaKey, reference.revision))
        }
        if (epoch != null && reads.activeEpoch() != epoch) {
            return out.mapValues { (_, v) -> if (v is ReferenceCheck.Stale) ReferenceCheck.Unknown else v }
        }
        return out
    }
}
