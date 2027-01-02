package nl.atlas.gallery.featurepersistence

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import android.os.SystemClock
import android.util.Log
import java.time.LocalDate
import java.util.UUID
import java.nio.ByteBuffer
import java.nio.ByteOrder
import nl.atlas.gallery.featureface.CatalogueDeltaResult
import nl.atlas.gallery.featureface.StoredCatalogueRow
import nl.atlas.gallery.featureface.StoredFaceRow
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featureface.FaceEyes
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.UnknownFaceBox
import nl.atlas.gallery.featureface.FaceQualityBackfillFace
import nl.atlas.gallery.featureface.FaceQualityBackfillSource
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.ConfirmedFaces
import nl.atlas.gallery.featurepeople.cluster.FaceClusterDiagnostics
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.NewFacePlacement
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.PlacedFaces
import nl.atlas.gallery.featurepeople.identity.ReviewTally
import nl.atlas.gallery.featurepeople.identity.ReviewTap
import nl.atlas.gallery.featurepeople.identity.TapCount
import nl.atlas.gallery.featurepeople.showcase.FaceShot
import nl.atlas.gallery.featurepeople.social.SharedMedia
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.search.FaceSearchCorpus
import nl.atlas.gallery.featureface.search.PersonMatchInputs

/**
 * Private metadata-only face-discovery persistence; never People assignments.
 * This store deliberately has no compile dependency on P's not-yet-merged
 * featureface branch. I supplies the trivial FaceScanIndexPort adapter after
 * both branches are integrated. ALL calls belong on one background IO worker.
 */
/**
 * [contentSig] (#1765) is a digest of the content-oriented source fields only
 * (no MediaStore generation), null when the provider metadata is incomplete.
 * Equal signatures at a changed [revision] mean a metadata-only write.
 */
data class IndexedMedia(val key: String, val revision: String, val contentSig: String? = null)
data class IndexedFaceBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(listOf(left, top, right, bottom).all { it.isFinite() && it in 0f..1f })
        require(left < right && top < bottom)
    }
}
data class IndexedFaceLease(
    val media: IndexedMedia,
    val detectorVersion: String,
    val permissionEpoch: String,
    val token: String
)
/**
 * Native detector observation IDs are NOT imported face IDs or person identifiers.
 * [frameMs] (VS-V1b) is the keyframe time of a face in a video, null for a photo.
 */
data class IndexedFaceObservation(
    val nativeFaceUid: String, val box: IndexedFaceBox, val frameMs: Long? = null,
    val quality: FaceQuality? = null
) {
    init {
        require(nativeFaceUid.matches(Regex("[0-9a-f]{32}")))
        require(frameMs == null || frameMs >= 0)
    }
}
/** One observation's source, box and video position (null: photo), for a review crop; never an identity. */
data class IndexedFaceLocation(
    val media: IndexedMedia, val box: IndexedFaceBox, val frameMs: Long? = null
) {
    init { require(frameMs == null || frameMs >= 0) }
}

/** Opaque tokens and metadata-only rows streamed from one authorized People read. */
data class CoOccurrenceStoreToken(
    val permissionEpoch: String,
    val modelVersion: String,
    val reviewGeneration: String,
    val publicationServable: Boolean
)
data class CoOccurrenceStoreMember(
    val personKey: String,
    val mediaKey: String,
    val revision: String,
    val frameMs: Long?,
    val provenance: String
)
data class CoOccurrenceStoreFailure(
    val code: String,
    val stage: String,
    val detail: String,
    val membershipRows: Int? = null,
    val moments: Int? = null
)
sealed interface CoOccurrenceStoreProjection {
    data class Available(
        val token: CoOccurrenceStoreToken,
        val members: List<CoOccurrenceStoreMember>
    ) : CoOccurrenceStoreProjection
    data class Unavailable(val failure: CoOccurrenceStoreFailure) : CoOccurrenceStoreProjection
}
private val FACE_UID = Regex("[0-9a-f]{32}")
/**
 * #553: one face of one photo for the viewer's People row. [clusterAnchor] is
 * the published unknown cluster (null while a publication is pending or the
 * face is confirmed); [person]/[name] are the human-confirmed identity.
 */
data class IndexedPhotoFace(
    val nativeFaceUid: String,
    val box: IndexedFaceBox,
    val clusterAnchor: String?,
    val person: String?,
    val name: String?
)
data class IndexedFaceProgress(
    val pending: Int, val running: Int, val processed: Int,
    val failed: Int, val observations: Int
)

/** Counts of the last committed membership, including singletons. No vectors or identities. */
internal data class PublishedPeopleCounts(val faces: Int, val clusters: Int, val namedFaces: Int)

/** Grant-scoped review counters; never confirmed People identities. */
data class IndexedFaceReviewCounts(
    val totalDetections: Int,
    val awaitingReview: Int,
    val later: Int,
    val notAFace: Int
)
/**
 * Keyset cursor for the unknown-face inbox. [ordinal] is only a page position:
 * UI actions MUST address [IndexedFaceObservation.nativeFaceUid], never ordinal.
 * The epoch tag prevents a UI page cursor from a prior authorization being
 * replayed into a newly granted permission snapshot.
 */
data class IndexedFacePageCursor(
    val permissionEpoch: String, val mediaKey: String, val ordinal: Int
)
data class IndexedPendingFaceReview(
    val cursor: IndexedFacePageCursor,
    /** Current source revision to permit P's exact key+revision URI resolution. */
    val media: IndexedMedia,
    val observation: IndexedFaceObservation,
    /** Model/source-version fence required by U's DetectedFaceReviewKey. */
    val detectorVersion: String
)

/** A model bump invalidates all processed face vectors, even for identical source bytes. */
object FaceEmbeddingVersionFence {
    fun changed(previous: String?, incoming: String): Boolean {
        require(incoming.isNotBlank() && incoming.length <= 256 && '\u0000' !in incoming)
        return previous != incoming
    }
}

/** A model- and source-fenced, app-private vector, never a confirmed identity. */
class IndexedFaceEmbedding(val nativeFaceUid: String, val mediaRevision: String,
                           val modelVersion: String, vector: FloatArray) {
    private val saved = vector.copyOf()
    val vector: FloatArray get() = saved.copyOf()
}

/** Little-endian portable vector codec, independent of Android's SQLite runtime. */
object FaceEmbeddingVectorCodec {
    fun encode(vector: FloatArray): ByteArray {
        val unit = SFaceModel.l2Normalize(vector)
        return ByteBuffer.allocate(SFaceModel.DIMENSION * 4).order(ByteOrder.LITTLE_ENDIAN)
            .apply { unit.forEach { putFloat(it) } }.array()
    }
    fun decode(bytes: ByteArray): FloatArray {
        require(bytes.size == SFaceModel.DIMENSION * 4) { "Invalid SFace vector blob" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return SFaceModel.l2Normalize(FloatArray(SFaceModel.DIMENSION) { buffer.float })
    }
}

/**
 * Schema v1 remains separate from the imported confirmed-identity People DB.
 * Only app-private vectors and unknown-cluster memberships are added, never images,
 * absolute paths, inferred person IDs or media permissions. A unique full MediaStore key + revision is required.
 *
 * Schema v3 (D2-5c, #434) adds the native identity review: human-confirmed
 * face to person facts, cannot-link pairs, rejected suggestions and person
 * names. They are human decisions, never inferred; every face-keyed row
 * cascades with its embedding, so a source change, rescan or model bump
 * drops the facts about the old observations exactly as it drops their
 * membership, and reads stay behind the same permission-epoch gate.
 *
 * Video columns (VS-V1b, #468): `faces.frame_ms` (nullable keyframe time of
 * a face in a video; NULL for every photo face) and `catalog.skip_reason`
 * (nullable typed skip of a corrupt/DRM video). They are ADDITIVE, NULLABLE
 * columns detected by name on every open, deliberately without a
 * [SCHEMA_VERSION] bump: a build without them (a plain revert) opens the
 * same file at version 3 without an onDowngrade refusal, ignores both
 * columns, and its next snapshot prunes the video rows it cannot stage,
 * cascading only video faces. Photo faces, embeddings, memberships and
 * People review facts are never rewritten by adding or ignoring them.
 */
class FaceIndexStore(
    context: Context, private val maxCatalogMedia: Int = MAX_CATALOG_MEDIA,
    /** Pending faces placed per publication transaction (#508). */
    private val publicationFaceLimit: Int = MAX_PUBLICATION_FACES,
    /** Faces grouping takes; a library above it keeps its groups (#2360). Injected low in tests only. */
    private val faceLimit: Int = FaceClusterState.MAX_FACES,
    /** Rows in a part of [ReviewCopy], when not as many as it says itself. Injected low in tests only. */
    copyPartRows: Int? = null,
    /** The memory [FaceShelves] takes, for every single face too, when not what it takes itself. In tests only. */
    shelfMemory: ((Int) -> java.nio.ByteBuffer?)? = null
) : SQLiteOpenHelper(context, "atlas_face_discovery.db", null, SCHEMA_VERSION) {
    companion object {
        /**
         * #508: one publication places at most this many pending faces. Every
         * new face is compared with every cluster, so a publication of a
         * whole-library scan (a quarter of 300k faces at once) would be one
         * transaction of many minutes; a part stays inside one worker run.
         * A session-local committed seed keeps later split parts from re-reading
         * the full persisted membership; process restart rebuilds once.
         */
        const val MAX_PUBLICATION_FACES = 16_384
        /** #579: like Samsung, People shows an unnamed group from this many faces. */
        const val PEOPLE_HOME_MIN_GROUP = 3
        /** #579: unnamed groups People home reads at most (largest first). */
        const val PEOPLE_HOME_MAX_GROUPS = 500
        /** #2380: more new faces than this are not worth placing on their own. */
        internal const val MAX_NEW_FACES = 1_024
        /** Nor when they come near groups of more faces than this and than a quarter of the library. */
        private const val MIN_NEAR_FACES = 4_096
        /** Rows of a group read at a time, about 0.7 KB each: well inside one 2 MB cursor window. */
        private const val GROUP_PAGE = 2_000
        /** What grouping reads of a face, after a row number; [CLUSTER_SOURCE] leaves out what no publication places. */
        private const val CLUSTER_FACE = "e.face_uid,e.vector,f.media_key,f.frame_ms"
        private const val CLUSTER_SOURCE = """CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                AND c.revision=e.source_revision"""
        /** `pending` of a split publication: due at once, whatever the cadence. */
        internal const val PUBLICATION_CONTINUES = 1_000_000_000
        /** #233: bytes of the People Undo journal read into one cursor row. */
        internal const val UNDO_READ_BYTES = 512 * 1024
        // Limits runaway/corrupt clients without penalizing a 150k gallery.
        const val MAX_CATALOG_MEDIA = 500_000
        const val CO_OCCURRENCE_MAX_MOMENTS = 260_000
        const val CO_OCCURRENCE_MAX_MEMBERSHIP_ROWS = 1_000_000
        private const val CO_OCCURRENCE_PAGE = 2_000

        /**
         * The next faces of named, visible people in [table], in the order of its rows. What says that a face is
         * somebody is only what is present, processed and current, and not rejected by the owner.
         */
        internal fun coOccurrencePage(table: String) = """SELECT p.rowid,p.person_key,f.media_key,c.revision,f.frame_ms
            FROM $table p
            CROSS JOIN people_names n ON n.person_key=p.person_key
            CROSS JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?
            CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key
                AND c.state='processed' AND c.revision=e.source_revision
            WHERE p.rowid>?
              AND NOT EXISTS (SELECT 1 FROM people_hidden h WHERE h.person_key=p.person_key)
              AND NOT EXISTS (SELECT 1 FROM people_ignored i WHERE i.person_key=p.person_key)
              ${if (table == "people_confirmed") "" else "AND NOT EXISTS (SELECT 1 FROM people_confirmed pc WHERE pc.face_uid=p.face_uid)"}
              AND NOT EXISTS (SELECT 1 FROM face_reviews r WHERE r.media_key=f.media_key AND r.ordinal=f.ordinal
                    AND r.decision='NOT_A_FACE')
              AND NOT EXISTS (SELECT 1 FROM people_rejected pr
                    WHERE pr.face_uid=p.face_uid AND pr.person_key=p.person_key)
            ORDER BY p.rowid LIMIT ?"""
        /** Unchanged by VS-V1b's video columns on purpose; see the class comment. */
        const val SCHEMA_VERSION = 3
        /** Bound variables per [faceMedia] statement (SQLite's old limit is 999). */
        private const val FACE_MEDIA_CHUNK = 500
        private const val QUALITY_SCORE_COLUMN = "quality_score REAL CHECK(quality_score IS NULL OR (quality_score>=0 AND quality_score<=1))"
        private const val QUALITY_VERSION_COLUMN = "quality_version INTEGER CHECK(quality_version IS NULL OR quality_version>0)"
        private const val QUALITY_SIZE_COLUMN = "quality_below_size_floor INTEGER CHECK(quality_below_size_floor IS NULL OR quality_below_size_floor IN (0,1))"
        /** #2344: [FaceEyes.packed], or NULL: not known. In the face's own row, so that it goes with it. */
        private const val EYES_COLUMN = "eyes INTEGER"
        /** #2344: closer looks at the eyes that came to nothing so far; [EYES_LOOKS] once there is nothing more to look for. */
        private const val EYES_LOOKS_COLUMN = "eyes_looks INTEGER"
        /** #2344: a photo that cannot be read is tried this often, not for ever. */
        internal const val EYES_LOOKS = 3
        private const val FRAME_MS_COLUMN =
            "frame_ms INTEGER CHECK(frame_ms IS NULL OR frame_ms>=0)"
        private const val SKIP_REASON_COLUMN =
            "skip_reason TEXT CHECK(skip_reason IS NULL OR length(skip_reason) BETWEEN 1 AND 64)"
        private val SKIP_REASON = Regex("[A-Z][A-Z0-9_]{0,63}")
        /** #508: MediaStore capture time (ms) of a row; only orders the scan. */
        private const val TAKEN_MS_COLUMN = "taken_ms INTEGER"
        /**
         * #532: named people with present faces, mirroring buildClusterState's
         * processed/source/model eligibility (a confirmation alone does not
         * make a face present). CROSS JOIN pins the plan to start from the
         * names and walk indexes per confirmed face; without it SQLite drives
         * from `catalog` and scans every photo (~350 ms at 300k photos).
         * #580: the count adds the person's present faces grouping added on
         * its own (`people_matched`, one indexed lookup chain each); the
         * cover stays a confirmed face, so a person needs one to be listed.
         * Bound argument ?1: the active embedder model version.
         */
        /** HIDE-1 (#585): hidden keys bound per statement (SQLite's old limit is 999). */
        private const val HIDDEN_KEY_CHUNK = 400

        /**
         * Every present, processed, current-model face of a named person, as the
         * People home aggregate counts them. Bound argument ?1: embedder version.
         */
        private const val PERSON_FACE_ROWS = """
            SELECT p.person_key AS person_key,p.face_uid AS face_uid,
                c.media_key AS media_key,COALESCE(c.taken_ms,0) AS taken_ms,
                CASE WHEN f.frame_ms IS NOT NULL THEN 1 ELSE 0 END AS is_video,
                1 AS confirmed
            FROM people_confirmed p
            CROSS JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?1
            CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key
                AND c.state='processed' AND c.revision=e.source_revision
            UNION ALL
            SELECT pm.person_key,pm.face_uid,c.media_key,COALESCE(c.taken_ms,0),
                CASE WHEN f.frame_ms IS NOT NULL THEN 1 ELSE 0 END,0
            FROM people_matched pm
            CROSS JOIN embeddings e ON e.face_uid=pm.face_uid AND e.model_version=?1
            CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key
                AND c.state='processed' AND c.revision=e.source_revision"""

        private const val PEOPLE_HOME_SELECT = """SELECT n.person_key,n.name,
                COUNT(p.face_uid) + (SELECT COUNT(*) FROM people_matched pm
                    CROSS JOIN embeddings me ON me.face_uid=pm.face_uid AND me.model_version=?1
                    CROSS JOIN faces mf ON mf.face_uid=me.face_uid
                    CROSS JOIN catalog mc ON mc.media_key=mf.media_key AND mc.state='processed'
                        AND mc.revision=me.source_revision
                    WHERE pm.person_key=n.person_key),
                MIN(p.face_uid) /* non-null bootstrap; selection below replaces it */
            FROM people_names n
            CROSS JOIN people_confirmed p ON p.person_key=n.person_key
            CROSS JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?1
            CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                AND c.revision=e.source_revision
            WHERE NOT EXISTS (SELECT 1 FROM people_hidden h WHERE h.person_key=n.person_key)
                AND NOT EXISTS (SELECT 1 FROM people_ignored i WHERE i.person_key=n.person_key)
            GROUP BY n.person_key,n.name
            ORDER BY n.person_key"""

        /** Who is on People home: [PEOPLE_HOME_SELECT] but for who has a confirmed face, which [PeopleCounts] knows. */
        private const val PEOPLE_ON_HOME = """people_names n
            WHERE NOT EXISTS (SELECT 1 FROM people_hidden h WHERE h.person_key=n.person_key)
                AND NOT EXISTS (SELECT 1 FROM people_ignored i WHERE i.person_key=n.person_key)"""

        /** [PEOPLE_HOME_SELECT] from the rows of [PeopleCounts]. */
        private const val PEOPLE_COUNTED_HOME = """SELECT n.person_key,n.name,c.faces,c.confirmed_uid
            FROM people_count c CROSS JOIN $PEOPLE_ON_HOME
                AND n.person_key=c.person_key AND c.confirmed_uid IS NOT NULL"""

        /** Who a face belongs to: said by the user, or matched by the last publication. */
        private val PERSON_FACE_TABLES = listOf("people_confirmed", "people_matched")

        /** Faces [fillPeopleFaces] looks up in one transaction. */
        private const val PEOPLE_FACE_PART = 2_000

        /**
         * #571: unknown members, then confirmed faces. A confirmed face never
         * has a membership row; if a stale one existed, the confirmed branch
         * wins (the first branch skips it).
         */
        private const val PERSON_MATCH_ELIGIBLE = """
            CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                AND c.revision=e.source_revision
            WHERE NOT EXISTS (SELECT 1 FROM face_reviews r WHERE r.media_key=f.media_key
                AND r.ordinal=f.ordinal AND r.decision='NOT_A_FACE')"""
        private const val PERSON_MATCH_SELECT = """
            SELECT e.face_uid,e.vector,m.anchor_uid,NULL FROM cluster_members m
            CROSS JOIN embeddings e ON e.face_uid=m.face_uid AND e.model_version=?
            $PERSON_MATCH_ELIGIBLE
                AND NOT EXISTS (SELECT 1 FROM people_confirmed p WHERE p.face_uid=m.face_uid)
            UNION ALL
            SELECT e.face_uid,e.vector,NULL,p.person_key FROM people_confirmed p
            CROSS JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?
            $PERSON_MATCH_ELIGIBLE"""
    }
    init {
        require(maxCatalogMedia in 1..MAX_CATALOG_MEDIA)
        require(publicationFaceLimit in 1..MAX_PUBLICATION_FACES)
        require(faceLimit in 1..FaceClusterState.MAX_FACES)
        // #47: write-ahead log, so a read outside a transaction takes its own
        // connection and sees the last commit instead of waiting for the
        // scanner's write transaction. Journal mode only: no schema version
        // change, and a reverted build reopens the file in its own mode.
        setWriteAheadLoggingEnabled(true)
    }

    /**
     * D2-5p work meter (#419): SQL statements issued, rows read through
     * cursors, and rows written as SQLite total_changes() counts them. Filled
     * by [completeEmbeddings], cluster publication and [commitPeopleReview] only; test evidence,
     * not a product API.
     */
    data class Work(val statements: Int, val rowsRead: Long, val rowsWritten: Long)
    @Volatile var lastCompletionWork: Work? = null
        private set
    @Volatile var lastPublicationWork: Work? = null
        private set
    @Volatile var lastReviewWork: Work? = null
        private set
    /** #2380: what the last publication grouped, and why if that was every face. Numbers and fixed words only. */
    @Volatile var lastPublicationWay: String? = null
        private set
    private var meteredStatements = 0
    private var meteredRowsRead = 0L
    private fun totalChanges(db: SQLiteDatabase): Long =
        db.rawQuery("SELECT total_changes()", null).use { c ->
            check(c.moveToFirst()); c.getLong(0)
        }
    /** [totalChanges] without the row of [FaceCounts], which moves with every photo, also one without a face. */
    private fun changesBesidesCounts(db: SQLiteDatabase): Long = totalChanges(db) - faceCounts.moves(db)
    /** Rows the last statement itself changed, without what it cascaded to. */
    private fun lastChanges(db: SQLiteDatabase): Long =
        db.rawQuery("SELECT changes()", null).use { c ->
            check(c.moveToFirst()); c.getLong(0)
        }
    private inline fun <T> metered(db: SQLiteDatabase, record: (Work) -> Unit, block: () -> T): T {
        val statements = meteredStatements
        val read = meteredRowsRead
        val changes = totalChanges(db)
        val result = block()
        record(Work(meteredStatements - statements, meteredRowsRead - read,
            totalChanges(db) - changes))
        return result
    }
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }

    /**
     * A new SQLite helper connection is NOT evidence of a current Android
     * media permission grant. Never revive the last persisted scope after
     * process restart or helper reopen: only I's independently authorized,
     * new one-time permission epoch can publish catalog reads again.
     *
     * Keep catalog/faces/reviews privately for unchanged-source reconciliation.
     * Abort an interrupted staged inventory and revoke old in-flight leases.
     * This executes before the database can be returned to callers; a
     * read-only/corrupted DB must fail to open, not expose stale observations.
     */
    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        createClusterGeneration(db)
        createPeopleHidden(db)
        createPersonNotes(db)
        ensureVideoColumns(db)
        ensureQualityColumns(db)
        createPeopleHomeTables(db)
        createPeopleFaceTable(db)
        peopleCounts.create(db)
        faceCounts.create(db)
        createPeopleCoverTable(db)
        createAutoCoverTable(db)
        createClusterPolicyTable(db)
        createSameUnknownTable(db)
        createMixedGroupTable(db)
        createSplitTables(db)
        createReviewTallyTable(db)
        createPeopleUndoTable(db)
        createPeopleMatchedTable(db)
        faceSums.create(db)
        ignoredFaces.create(db)
        reviewCopy.create(db)
        createPersonMediaIndexes(db)
        createModelCarryTable(db)
        ensureDormantEpochColumn(db)
        db.beginTransaction()
        try {
            regroupOnPolicyChange(db)
            refillPeopleMatchedIfStale(db)
            db.delete("stage", null, null)
            // #31: the last published epoch is kept DORMANT, never readable.
            // Only reviveDormantEpoch() can make it readable again, and the host
            // calls that only after it has re-checked the live Android grant.
            db.execSQL("""UPDATE control SET dormant_epoch=COALESCE(active_epoch,
                dormant_epoch), active_epoch=NULL, staging_epoch=NULL,
                staged_count=0 WHERE singleton=1""")
            db.execSQL("""UPDATE catalog SET state=CASE WHEN attempts>=3 THEN
                'failed' ELSE 'queued' END, lease=NULL, lease_epoch=NULL,
                lease_deadline=NULL WHERE state='running'""")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE control(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1),
            active_epoch TEXT, staging_epoch TEXT, detector_version TEXT,
            embedder_version TEXT, staged_count INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("INSERT INTO control(singleton) VALUES(1)")
        // Epochs are single use, including across process/database reopen.
        db.execSQL("CREATE TABLE epoch_history(epoch TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("""CREATE TABLE catalog(
            media_key TEXT PRIMARY KEY NOT NULL,
            revision TEXT NOT NULL, detector_version TEXT NOT NULL,
            state TEXT NOT NULL CHECK(state IN ('queued','running','processed','failed')),
            attempts INTEGER NOT NULL DEFAULT 0,
            lease TEXT, lease_epoch TEXT, lease_deadline INTEGER,
            $SKIP_REASON_COLUMN)""")
        db.execSQL("CREATE INDEX catalog_queue ON catalog(state, media_key)")
        db.execSQL("CREATE INDEX catalog_deadline ON catalog(state, lease_deadline, media_key)")
        db.execSQL("""CREATE TABLE faces(
            media_key TEXT NOT NULL REFERENCES catalog(media_key) ON DELETE CASCADE,
            ordinal INTEGER NOT NULL,
            face_uid TEXT NOT NULL UNIQUE CHECK(length(face_uid)=32),
            l REAL NOT NULL, t REAL NOT NULL, r REAL NOT NULL, b REAL NOT NULL,
            $FRAME_MS_COLUMN,
            $QUALITY_SCORE_COLUMN, $QUALITY_VERSION_COLUMN, $QUALITY_SIZE_COLUMN,
            $EYES_COLUMN, $EYES_LOOKS_COLUMN,
            PRIMARY KEY(media_key, ordinal))""")
        db.execSQL("""CREATE TABLE face_reviews(
            media_key TEXT NOT NULL, ordinal INTEGER NOT NULL,
            decision TEXT NOT NULL CHECK(decision IN ('LATER','NOT_A_FACE')),
            PRIMARY KEY(media_key, ordinal),
            FOREIGN KEY(media_key, ordinal) REFERENCES faces(media_key, ordinal)
                ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE stage(media_key TEXT PRIMARY KEY NOT NULL,
            revision TEXT NOT NULL, $TAKEN_MS_COLUMN)""")
        createEmbeddingTables(db)
        createPeopleReviewTables(db)
        createPeopleCoverTable(db)
        createAutoCoverTable(db)
        createModelCarryTable(db)
    }
    /**
     * VS-V1b: add the nullable video columns to a v1..v3 file that lacks
     * them. Idempotent (detected by name), additive only, and it never
     * touches a row: existing faces read frame_ms NULL (a photo).
     */
    /** #31: additive and nullable, like the other late columns. */
    private fun ensureDormantEpochColumn(db: SQLiteDatabase) {
        val has = db.rawQuery("PRAGMA table_info(control)", null).use { c ->
            val name = c.getColumnIndexOrThrow("name")
            var found = false
            while (c.moveToNext()) if (c.getString(name) == "dormant_epoch") found = true
            found
        }
        if (!has) db.execSQL("ALTER TABLE control ADD COLUMN dormant_epoch TEXT")
    }

    private fun ensureVideoColumns(db: SQLiteDatabase) {
        fun has(table: String, column: String): Boolean =
            db.rawQuery("PRAGMA table_info($table)", null).use { c ->
                val name = c.getColumnIndexOrThrow("name")
                var found = false
                while (c.moveToNext()) if (c.getString(name) == column) found = true
                found
            }
        if (!has("faces", "frame_ms")) db.execSQL("ALTER TABLE faces ADD COLUMN $FRAME_MS_COLUMN")
        if (!has("catalog", "skip_reason"))
            db.execSQL("ALTER TABLE catalog ADD COLUMN $SKIP_REASON_COLUMN")
        check(has("faces", "frame_ms") && has("catalog", "skip_reason")) {
            "Face index video columns are missing"
        }
        // #508 newest-first scan: the same additive, nullable pattern. A build
        // without it ignores the column and the index (SQLite keeps the index
        // current for it); NULL sorts last, after every dated row.
        if (!has("catalog", "taken_ms")) db.execSQL("ALTER TABLE catalog ADD COLUMN $TAKEN_MS_COLUMN")
        if (!has("stage", "taken_ms")) db.execSQL("ALTER TABLE stage ADD COLUMN $TAKEN_MS_COLUMN")
        // #1765: additive and nullable. NULL = not verified yet (a pre-existing
        // row); commitSnapshot fills it only when the old revision still matches.
        if (!has("catalog", "content_sig")) db.execSQL("ALTER TABLE catalog ADD COLUMN content_sig TEXT")
        if (!has("stage", "content_sig")) db.execSQL("ALTER TABLE stage ADD COLUMN content_sig TEXT")
        db.execSQL("""CREATE INDEX IF NOT EXISTS catalog_newest
            ON catalog(state, taken_ms DESC, media_key)""")
        check(has("catalog", "taken_ms") && has("stage", "taken_ms")) {
            "Face index newest-first columns are missing"
        }
    }

    /** Compatible additive v3 upgrade; old scores remain NULL until a charging rescan. */
    private fun ensureQualityColumns(db: SQLiteDatabase) {
        val found = db.rawQuery("PRAGMA table_info(faces)", null).use { c ->
            val names = mutableSetOf<String>()
            val index = c.getColumnIndexOrThrow("name")
            while (c.moveToNext()) names += c.getString(index)
            names
        }
        if ("quality_score" !in found) db.execSQL("ALTER TABLE faces ADD COLUMN $QUALITY_SCORE_COLUMN")
        if ("quality_version" !in found) db.execSQL("ALTER TABLE faces ADD COLUMN $QUALITY_VERSION_COLUMN")
        if ("quality_below_size_floor" !in found) db.execSQL("ALTER TABLE faces ADD COLUMN $QUALITY_SIZE_COLUMN")
        // Index only the legacy rows that actually need maintenance; no per-scan cost.
        db.execSQL("CREATE INDEX IF NOT EXISTS face_quality_pending ON faces(media_key) WHERE quality_score IS NULL")
        // #2344: the same way, without an index: only the photos of a Story are ever looked for.
        if ("eyes" !in found) db.execSQL("ALTER TABLE faces ADD COLUMN $EYES_COLUMN")
        if ("eyes_looks" !in found) db.execSQL("ALTER TABLE faces ADD COLUMN $EYES_LOOKS_COLUMN")
    }

    private fun createClusterGeneration(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS cluster_generation(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1),
            dirty INTEGER NOT NULL CHECK(dirty IN (0,1)) DEFAULT 0,
            pending INTEGER NOT NULL DEFAULT 0,
            published INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("INSERT OR IGNORE INTO cluster_generation(singleton,dirty) VALUES(1,1)")
    }

    /**
     * #551 "Hide this person": the named people hidden from People. Like the
     * video columns it is ADDITIVE and created on every open without a
     * [SCHEMA_VERSION] bump, so a plain revert opens the same file and only
     * ignores it (every person shows again). Not face-keyed: a row lives as
     * long as the person's name; a commit keeps it a subset of the names.
     */
    private fun createPeopleHidden(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_hidden(
            person_key TEXT PRIMARY KEY NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256))""")
    }

    /**
     * YEARS-1 (#586): what the owner said about a person besides the name: "Ignore this person",
     * and the birth date they typed. ADDITIVE and created on every open without a
     * [SCHEMA_VERSION] bump, as `people_hidden` is: a plain revert ignores both tables. Keyed by
     * person, so a rescan or another model leaves them alone. A row may outlive its name (a merge
     * takes a name away, and its Undo brings it back); [forgetPersonNotes] keeps a new person from
     * inheriting it.
     */
    private fun createPersonNotes(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_ignored(
            person_key TEXT PRIMARY KEY NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_birth_dates(
            person_key TEXT PRIMARY KEY NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256),
            born TEXT NOT NULL CHECK(born GLOB '[1-9][0-9][0-9][0-9]-[0-1][0-9]-[0-3][0-9]'))""")
    }

    private fun ignoredPeople(db: SQLiteDatabase): Set<String> {
        meteredStatements++
        return db.rawQuery("SELECT person_key FROM people_ignored", null).use { c ->
            buildSet { while (c.moveToNext()) { meteredRowsRead++; add(c.getString(0)) } }
        }
    }

    private fun birthDates(db: SQLiteDatabase): Map<String, LocalDate> {
        meteredStatements++
        return db.rawQuery("SELECT person_key,born FROM people_birth_dates", null).use { c ->
            buildMap { while (c.moveToNext()) { meteredRowsRead++; put(c.getString(0), LocalDate.parse(c.getString(1))) } }
        }
    }

    private fun writeIgnored(db: SQLiteDatabase, person: String, ignored: Boolean) {
        if (ignored) check(db.insertWithOnConflict("people_ignored", null,
            ContentValues().apply { put("person_key", person) }, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
        else db.delete("people_ignored", "person_key=?", arrayOf(person))
    }

    private fun writeBirthDate(db: SQLiteDatabase, person: String, born: LocalDate?) {
        if (born == null) db.delete("people_birth_dates", "person_key=?", arrayOf(person))
        else check(db.insertWithOnConflict("people_birth_dates", null, ContentValues().apply {
            put("person_key", person); put("born", PeopleReviewRecords.bornText(born))
        }, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    /** [person] is somebody new under a key that was used before. */
    private fun forgetPersonNotes(db: SQLiteDatabase, person: String) {
        writeIgnored(db, person, false)
        writeBirthDate(db, person, null)
    }

    /** "Ignore this person" and "Stop ignoring this person". Null, with nothing written, as in [editPerson]. */
    fun setPersonIgnored(epoch: String, person: PersonKey, ignored: Boolean): StoredPersonEdit? =
        editPerson(epoch, person) { db -> writeIgnored(db, person.value, ignored) }

    /** The birth date the owner typed, or null to clear it. */
    fun setPersonBirthDate(epoch: String, person: PersonKey, born: LocalDate?): StoredPersonEdit? =
        editPerson(epoch, person) { db -> writeBirthDate(db, person.value, born) }

    /**
     * One small edit to a named person, beside the review facts. It moves the review generation, as
     * a cover edit does, so every reader follows. Null without a write for a replaced [epoch], a
     * publication that is not readable, or somebody who has no name (any more).
     */
    private fun editPerson(epoch: String, person: PersonKey, edit: (SQLiteDatabase) -> Unit): StoredPersonEdit? {
        validEpoch(epoch)
        return write { db ->
            val version = storedEmbedderVersion(db)
            if (currentEpoch(db) != epoch || version == null || !servable(db)) return@write null
            if (person !in personNames(db)) return@write null
            val revision = reviewRevision(db)
            edit(db)
            moveWithoutFaces(db, version, revision, person)
            StoredPersonEdit(PeopleReviewRecords.generation(revision),
                PeopleReviewRecords.generation(reviewRevision(db)))
        }
    }

    /**
     * #2343 "Ignore this person" for a group without a name, and back: [faces] are its faces. Back is the
     * whole group they are in now, with the new faces it took along. Gives back the faces that changed. Those
     * that went to somebody meanwhile stay as they are. Null, with nothing written, as in [editPerson] or when
     * nothing changes.
     */
    fun setFacesIgnored(epoch: String, faces: Collection<NativeFaceObservationId>, ignored: Boolean): StoredFacesEdit? {
        validEpoch(epoch)
        return write { db ->
            val version = storedEmbedderVersion(db)
            if (currentEpoch(db) != epoch || version == null || !servable(db)) return@write null
            val without = HashSet<String>()
            inParts(faces.mapTo(LinkedHashSet()) { it.localHex }) { marks, part ->
                val of = if (ignored) "m.face_uid IN ($marks)"
                    else "m.anchor_uid IN (SELECT anchor_uid FROM cluster_members WHERE face_uid IN ($marks))"
                db.rawQuery("""SELECT m.face_uid FROM cluster_members m WHERE $of
                    AND NOT EXISTS(SELECT 1 FROM people_matched p WHERE p.face_uid=m.face_uid)""", part).use { c ->
                    while (c.moveToNext()) without += c.getString(0)
                }
            }
            val already = ignoredFaces.faces(db).toSet()
            val changed = without.filterTo(HashSet()) { (it in already) != ignored }
            if (changed.isEmpty()) return@write null
            val revision = reviewRevision(db)
            ignoredFaces.set(db, changed, ignored)
            moveWithoutFaces(db, version, revision, null)
            StoredFacesEdit(StoredPersonEdit(PeopleReviewRecords.generation(revision),
                PeopleReviewRecords.generation(reviewRevision(db))), changed.mapTo(HashSet(), ::NativeFaceObservationId))
        }
    }

    /**
     * #2343: in how many photos and videos each ignored group without a name is, by its anchor, past
     * [hiddenMediaKeys]. Reads the faces of those groups. Null while [epoch] is not the served one.
     */
    internal fun ignoredGroupMedia(epoch: String, hiddenMediaKeys: Set<String> = emptySet()): Map<String, IgnoredGroupMedia>? =
        authorizedEmbeddingRead<Map<String, IgnoredGroupMedia>?>(epoch, null) { db, version ->
            if (servable(db)) ignoredFaces.media(db, version, hiddenMediaKeys) else null
        }

    /**
     * #48: model-change journal is app-private metadata, not a vector or media
     * backup. It is intentionally independent of faces so the old observation
     * can be deleted atomically while its confirmation waits for re-embedding.
     * No inferred matches: exact media revision, ordinal, frame and box.
     * A changed detector may restore membership only if it finds that same face.
     * Names remain in people_names even when no face can safely be restored.
     */
    private fun createModelCarryTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_model_carry(
            media_key TEXT NOT NULL, revision TEXT NOT NULL,
            detector_version TEXT NOT NULL, ordinal INTEGER NOT NULL,
            l REAL NOT NULL, t REAL NOT NULL, r REAL NOT NULL, b REAL NOT NULL,
            frame_ms INTEGER, person_key TEXT NOT NULL,
            PRIMARY KEY(media_key,ordinal))""")
    }

    private fun captureModelCarry(db: SQLiteDatabase) {
        db.execSQL("""INSERT OR REPLACE INTO people_model_carry
            (media_key,revision,detector_version,ordinal,l,t,r,b,frame_ms,person_key)
            SELECT f.media_key,c.revision,c.detector_version,f.ordinal,
                f.l,f.t,f.r,f.b,f.frame_ms,p.person_key
            FROM people_confirmed p
            JOIN faces f ON f.face_uid=p.face_uid
            JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
            JOIN embeddings e ON e.face_uid=f.face_uid AND e.source_revision=c.revision
            WHERE NOT EXISTS(SELECT 1 FROM people_model_carry pc
                WHERE pc.media_key=f.media_key AND pc.ordinal=f.ordinal)""")
    }

    /** Called only inside the current lease's atomic completion transaction. */
    private fun restoreModelCarry(db: SQLiteDatabase, lease: IndexedFaceLease,
                                  ordinal: Int, uid: String, box: IndexedFaceBox,
                                  frameMs: Long?) {
        // SQLite's rawQuery selectionArgs cannot safely represent a nullable
        // video timestamp: use two fixed SQL shapes, never interpolate content.
        // A person who was merged into another since (#1805) has no name any more;
        // a confirmation of nobody would refuse every later review commit.
        val sql = """SELECT person_key FROM people_model_carry
            WHERE media_key=? AND revision=? AND ordinal=?
                AND person_key IN (SELECT person_key FROM people_names)
                AND ABS(l - ?) < 0.000001 AND ABS(t - ?) < 0.000001
                AND ABS(r - ?) < 0.000001 AND ABS(b - ?) < 0.000001""" +
            if (frameMs == null) " AND frame_ms IS NULL" else " AND frame_ms=?"
        val args = arrayOf(lease.media.key, lease.media.revision,
            ordinal.toString(), box.left.toString(), box.top.toString(),
            box.right.toString(), box.bottom.toString())
        val person = db.rawQuery(sql, if (frameMs == null) args else args + frameMs.toString())
            .use { c -> if (c.moveToFirst()) c.getString(0) else null }
        if (person != null) {
            check(db.insertOrThrow("people_confirmed", null, ContentValues().apply {
                put("face_uid", uid); put("person_key", person)
            }) != -1L) { "Model carry confirmation was not saved" }
            // Counted at once (#1805), as in the live count.
            db.execSQL("""INSERT INTO people_face(person_key,media_key,face_uid,taken_ms,is_video,confirmed)
                SELECT ?,media_key,?,taken_ms,?,1 FROM catalog WHERE media_key=?""",
                arrayOf<Any>(person, uid, if (frameMs == null) 0 else 1, lease.media.key))
        }
    }

    /**
     * #579: the fingerprint of the [ClusterPolicy] the published membership
     * was made with. Additive and idempotent like `people_home`, so it is
     * created on open for files from before it, without a schema bump.
     */
    private fun createClusterPolicyTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS cluster_policy(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1),
            fingerprint TEXT CHECK(fingerprint IS NULL OR length(fingerprint) BETWEEN 1 AND 256))""")
        db.execSQL("INSERT OR IGNORE INTO cluster_policy(singleton) VALUES(1)")
        // #579: People home counts unnamed groups by anchor; additive, rows unchanged.
        db.execSQL("""CREATE INDEX IF NOT EXISTS cluster_members_anchor
            ON cluster_members(anchor_uid)""")
    }

    private fun storedPolicyFingerprint(db: SQLiteDatabase): String? =
        db.rawQuery("SELECT fingerprint FROM cluster_policy WHERE singleton=1", null)
            .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
    private fun hasMembership(db: SQLiteDatabase): Boolean =
        db.rawQuery("SELECT 1 FROM cluster_members LIMIT 1", null).use { it.moveToFirst() }

    /**
     * #75: whether [epoch] is readable and holds published face groups. With
     * a null [peopleHome] that means "not readable yet" (a regroup or the
     * #580 refill), never "nobody": the first scan before any publication
     * has no membership.
     */
    fun hasPublishedMembership(epoch: String): Boolean =
        authorizedEmbeddingRead(epoch, false) { db, _ -> hasMembership(db) }

    /**
     * #579: membership published under other grouping rules must be
     * regrouped under [ClusterPolicy.DEFAULT]. Opening only marks the
     * generation dirty (cluster reads return null, as during a scan) and
     * writes no row; the next publication drops the old membership and
     * regroups every stored face from its stored vector, inside its own
     * transaction (see [regroupIfPolicyChanged]). No rescan.
     */
    private fun regroupOnPolicyChange(db: SQLiteDatabase) {
        // Every file published before #579 used SFACE_CONSERVATIVE, the only
        // policy that had shipped: record it, so the file is compared with
        // the rules it was really grouped under.
        if (storedPolicyFingerprint(db) == null) {
            db.execSQL("UPDATE cluster_policy SET fingerprint=? WHERE singleton=1",
                arrayOf(ClusterPolicy.SFACE_CONSERVATIVE.fingerprint))
        }
        if (storedPolicyFingerprint(db) == ClusterPolicy.DEFAULT.fingerprint) return
        if (hasMembership(db)) db.execSQL("UPDATE cluster_generation SET dirty=1 WHERE singleton=1")
    }

    /**
     * Inside a publication: if the stored membership was made under other
     * rules, delete it so every unconfirmed face is pending again (placed in
     * parts like a scan's), and record the current fingerprint. Review facts
     * (names, confirmations, "not the same person", rejections) are never
     * touched, and clustering never overrides them.
     */
    private fun regroupIfPolicyChanged(db: SQLiteDatabase) {
        val current = ClusterPolicy.DEFAULT.fingerprint
        if (storedPolicyFingerprint(db) == current) return
        meteredStatements += 2
        db.delete("cluster_members", null, null)
        ignoredFaces.groupedAnew(db)
        db.execSQL("UPDATE cluster_policy SET fingerprint=? WHERE singleton=1", arrayOf(current))
    }

    private fun createEmbeddingTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS embeddings(
            face_uid TEXT PRIMARY KEY NOT NULL REFERENCES faces(face_uid) ON DELETE CASCADE,
            source_revision TEXT NOT NULL, model_version TEXT NOT NULL,
            vector BLOB NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS cluster_members(
            face_uid TEXT PRIMARY KEY NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            anchor_uid TEXT NOT NULL)""")
        createClusterGeneration(db)
    }

    /**
     * v3 identity review. Face-keyed rows reference `embeddings`, so they
     * cascade with the observation (source change, rescan, model bump).
     * Person names are not face-keyed: a model bump retains them (#48). `people_review_generation` changes on every
     * review commit and cluster publication (see [StoredPeopleReview]).
     */
    private fun createPeopleReviewTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_names(
            person_key TEXT PRIMARY KEY NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256),
            name TEXT NOT NULL CHECK(length(name) BETWEEN 1 AND 80))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_confirmed(
            face_uid TEXT PRIMARY KEY NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            person_key TEXT NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256))""")
        db.execSQL("""CREATE INDEX IF NOT EXISTS people_confirmed_person
            ON people_confirmed(person_key)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_cannot_link(
            face_a TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            face_b TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            CHECK(face_a < face_b), PRIMARY KEY(face_a, face_b))""")
        // Foreign-key cascades look children up by face_b too.
        db.execSQL("""CREATE INDEX IF NOT EXISTS people_cannot_link_b
            ON people_cannot_link(face_b)""")
        createSameUnknownTable(db)
        createMixedGroupTable(db)
        createSplitTables(db)
        createReviewTallyTable(db)
        createPeopleMatchedTable(db)
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_rejected(
            face_uid TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            person_key TEXT NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256),
            PRIMARY KEY(face_uid, person_key))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_review_generation(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1),
            revision INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("INSERT OR IGNORE INTO people_review_generation(singleton) VALUES(1)")
        createPeopleHomeTables(db)
        createPeopleUndoTable(db)
    }


    /**
     * COVER-3: user-authored profile face selection. The source fingerprint
     * survives a face-UID/model/detector replacement when the source revision,
     * ordinal, frame and exact face box still match, unlike a foreign key to embeddings.
     * Never expose these media keys in a backup; only the opaque face UID.
     * A selected face is displayed solely after live grant, model, source and
     * CURRENT person-membership checks.
     */
    private fun createPeopleCoverTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_cover_override(
            person_key TEXT PRIMARY KEY NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256),
            face_uid TEXT NOT NULL CHECK(length(face_uid)=32),
            media_key TEXT NOT NULL, source_revision TEXT NOT NULL,
            detector_version TEXT NOT NULL, ordinal INTEGER NOT NULL,
            l REAL NOT NULL, t REAL NOT NULL, r REAL NOT NULL, b REAL NOT NULL,
            frame_ms INTEGER)""")
    }


    /**
     * COVER-2 automatic winner is derived, not a user choice. The winner is
     * persisted to keep hysteresis stable across process death and publications.
     * No FK to embeddings: old hints are ignored unless they remain live members.
     * COVER-3 manual override facts are never rewritten here.
     */
    private fun createAutoCoverTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_auto_cover(
            person_key TEXT PRIMARY KEY NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256),
            face_uid TEXT NOT NULL CHECK(length(face_uid)=32))""")
    }

    /**
     * Current-model, current-source and published members of [person] only, in
     * no particular order: one lookup per face from `people_face` while that is
     * current (#1805), else a lookup chain per face. [only]: those of these faces, while it is current.
     */
    private fun autoCoverCandidates(
        db: SQLiteDatabase, version: String, person: String, only: Collection<String>? = null
    ): List<BestShotCandidate> {
        val quality = "f.quality_score,f.quality_version,f.quality_below_size_floor,f.frame_ms"
        val eligible = """EXISTS (SELECT 1 FROM people_names n WHERE n.person_key=p.person_key)
            AND NOT EXISTS (SELECT 1 FROM face_reviews r WHERE r.media_key=f.media_key
                AND r.ordinal=f.ordinal AND r.decision='NOT_A_FACE')"""
        val results = ArrayList<BestShotCandidate>()
        fun read(sql: String, args: Array<String>) {
            meteredStatements++
            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    meteredRowsRead++
                    results += BestShotCandidate(c.getString(0),
                        if (c.isNull(1)) null else c.getFloat(1),
                        if (c.isNull(2)) null else c.getInt(2),
                        if (c.isNull(3)) null else c.getInt(3) != 0,
                        if (c.isNull(4)) null else c.getLong(4))
                }
            }
        }
        if (only != null) inParts(only) { marks, part ->
            // The plus: look the faces up, do not go through everything this person has.
            read("""SELECT p.face_uid,$quality FROM people_face p
                CROSS JOIN faces f ON f.face_uid=p.face_uid
                WHERE p.face_uid IN ($marks) AND +p.person_key=? AND $eligible""", part + person)
        } else if (peopleFacesCurrent(db)) read("""SELECT p.face_uid,$quality FROM people_face p
            CROSS JOIN faces f ON f.face_uid=p.face_uid
            WHERE p.person_key=? AND $eligible""", arrayOf(person))
        else for (table in PERSON_FACE_TABLES)
            read("""SELECT p.face_uid,$quality FROM $table p
                CROSS JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?
                CROSS JOIN faces f ON f.face_uid=e.face_uid
                CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                    AND c.revision=e.source_revision
                WHERE p.person_key=? AND $eligible""", arrayOf(version, person))
        return results
    }

    private fun autoCoverHint(db: SQLiteDatabase, person: String): String? =
        db.rawQuery("SELECT face_uid FROM people_auto_cover WHERE person_key=?",
            arrayOf(person)).use { if (it.moveToFirst()) it.getString(0) else null }

    /**
     * A publication or review refreshes all named people, one at a time: one
     * sorted read of everybody's faces was run again for every 2 MB of rows
     * (#1805, 14 s per review on a library of 272,000). A quality-only backfill
     * refreshes just its affected people.
     *
     * [chosen] (#2392): the covers that were chosen from all faces their people had before [new] came. No face
     * of then takes such a cover's place, or it would have, so it is compared with the new ones alone.
     */
    private fun refreshAutomaticCovers(
        db: SQLiteDatabase, version: String, only: Set<String>? = null,
        chosen: Map<String, String> = emptyMap(), new: Set<String> = emptySet()
    ) {
        if (only != null && only.isEmpty()) return
        // Hidden named people are absent from people_home but still need their
        // ranked automatic winner refreshed on publication and review writes.
        val people = only ?: db.rawQuery("SELECT person_key FROM people_names", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }
        for (person in people) {
            val prior = autoCoverHint(db, person)
            val some = prior?.takeIf { it == chosen[person] }
                ?.let { autoCoverCandidates(db, version, person, only = new + it) }
                ?.takeIf { few -> few.any { it.faceUid == prior } }
            val selected = BestShotSelector.choose(some ?: autoCoverCandidates(db, version, person), prior)?.faceUid
            peopleCounts.setCover(db, person, selected)
            when {
                selected == null -> db.delete("people_auto_cover", "person_key=?", arrayOf(person))
                selected != prior -> {
                    val inserted = db.insertWithOnConflict("people_auto_cover", null,
                        ContentValues().apply {
                            put("person_key", person); put("face_uid", selected)
                        }, SQLiteDatabase.CONFLICT_REPLACE)
                    check(inserted != -1L) { "Automatic People cover could not be persisted" }
                }
            }
            if (selected != null) {
                db.execSQL("""UPDATE people_home SET cover_uid=?
                    WHERE person_key=? AND cover_uid<>?""",
                    arrayOf(selected, person, selected))
            }
        }
        if (only == null) db.execSQL("""DELETE FROM people_auto_cover
            WHERE NOT EXISTS (SELECT 1 FROM people_names n
                WHERE n.person_key=people_auto_cover.person_key)""")
    }

    /** Read-only live fallback after cascading face removal invalidates a generation. */
    private fun liveAutomaticCover(db: SQLiteDatabase, version: String, person: String): String? =
        BestShotSelector.choose(autoCoverCandidates(db, version, person),
            autoCoverHint(db, person))?.faceUid

    /** Exact source/face geometry plus current confirmed or published matched membership. */
    private fun resolvedPersonCover(db: SQLiteDatabase, version: String, person: String): String? =
        db.rawQuery("""SELECT f.face_uid FROM people_cover_override o
            JOIN faces f ON f.media_key=o.media_key AND f.ordinal=o.ordinal
                AND ABS(f.l-o.l)<0.000001 AND ABS(f.t-o.t)<0.000001
                AND ABS(f.r-o.r)<0.000001 AND ABS(f.b-o.b)<0.000001
                AND f.frame_ms IS o.frame_ms
            JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                AND c.revision=o.source_revision
            JOIN embeddings e ON e.face_uid=f.face_uid AND e.model_version=?
                AND e.source_revision=c.revision
            WHERE o.person_key=? AND EXISTS(
                SELECT 1 FROM people_names n WHERE n.person_key=o.person_key)
                AND (
                    EXISTS(SELECT 1 FROM people_confirmed pc
                        WHERE pc.face_uid=f.face_uid AND pc.person_key=o.person_key)
                    OR EXISTS(SELECT 1 FROM people_matched pm
                        WHERE pm.face_uid=f.face_uid AND pm.person_key=o.person_key))
            LIMIT 1""", arrayOf(version, person)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    /**
     * Store only a face that belongs to this named person *now*. No stale
     * chooser, permission epoch or face ID can attach an unrelated portrait.
     * The fingerprint intentionally outlives an embedding/model UID change.
     */
    private fun storePersonCover(db: SQLiteDatabase, version: String,
                                 person: String, uid: String): Boolean {
        if (!uid.matches(FACE_UID)) return false
        val values = db.rawQuery("""SELECT f.media_key,c.revision,c.detector_version,
                f.ordinal,f.l,f.t,f.r,f.b,f.frame_ms
            FROM faces f JOIN embeddings e ON e.face_uid=f.face_uid AND e.model_version=?
            JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                AND c.revision=e.source_revision
            WHERE f.face_uid=? AND EXISTS(SELECT 1 FROM people_names n
                    WHERE n.person_key=?)
                AND (EXISTS(SELECT 1 FROM people_confirmed pc
                    WHERE pc.face_uid=f.face_uid AND pc.person_key=?)
                OR EXISTS(SELECT 1 FROM people_matched pm
                    WHERE pm.face_uid=f.face_uid AND pm.person_key=?))""",
            arrayOf(version, uid, person, person, person)).use { c ->
            if (!c.moveToFirst()) null else ContentValues().apply {
                put("person_key", person); put("face_uid", uid)
                put("media_key", c.getString(0)); put("source_revision", c.getString(1))
                put("detector_version", c.getString(2)); put("ordinal", c.getInt(3))
                put("l", c.getDouble(4)); put("t", c.getDouble(5))
                put("r", c.getDouble(6)); put("b", c.getDouble(7))
                if (c.isNull(8)) putNull("frame_ms") else put("frame_ms", c.getLong(8))
            }
        } ?: return false
        return db.insertWithOnConflict("people_cover_override", null, values,
            SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    /** A chosen cover whose photo is [media]: only a publication may find its face gone. */
    private fun coverWaitsFor(db: SQLiteDatabase, media: IndexedMedia): Boolean {
        meteredStatements++
        return db.rawQuery("SELECT 1 FROM people_cover_override WHERE media_key=? LIMIT 1",
            arrayOf(media.key)).use { it.moveToFirst() }
    }

    /** The review moves on from [revision] for something said about [person], or a group, that changes nobody's faces. */
    private fun moveWithoutFaces(db: SQLiteDatabase, version: String, revision: Long, person: PersonKey?) {
        val homeStands = peopleHomeRevision(db) == revision && peopleFacesCurrent(db)
        bumpReviewRevision(db, revision, groupsStand = true)
        if (homeStands) changePeopleHome(db, version, emptySet(), setOfNotNull(person?.value)) else refreshPeopleHome(db, version)
        markMatchedCurrent(db)
    }

    /** Drop choices once membership is authoritative; not during a model rescan. */
    private fun reconcilePersonCovers(db: SQLiteDatabase, version: String,
                                      pruneMissing: Boolean) {
        val people = db.rawQuery("SELECT person_key FROM people_cover_override", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        for (person in people) {
            val uid = resolvedPersonCover(db, version, person)
            if (uid == null) {
                // Retain the choice during a same-source detector/model rescan;
                // only matching geometry and current membership can restore it.
                val sourcePending = db.rawQuery("""SELECT 1 FROM people_cover_override o
                    JOIN catalog c ON c.media_key=o.media_key
                        AND c.revision=o.source_revision
                    WHERE o.person_key=? AND c.state IN ('queued','running') LIMIT 1""",
                    arrayOf(person)).use { it.moveToFirst() }
                if (pruneMissing && !sourcePending)
                    db.delete("people_cover_override", "person_key=?", arrayOf(person))
            } else {
                db.execSQL("""UPDATE people_cover_override SET face_uid=?
                    WHERE person_key=? AND face_uid<>?""", arrayOf(uid, person, uid))
            }
        }
    }

    /** Person key to the chosen cover face, as stored. */
    private fun coverChoices(db: SQLiteDatabase): Map<String, String> =
        db.rawQuery("SELECT person_key,face_uid FROM people_cover_override", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
        }

    /** Grant-gated current selection. A missing or removed face is automatic. */
    fun personCoverOverride(epoch: String, person: PersonKey): String? =
        authorizedEmbeddingRead(epoch, null) { db, version ->
            if (!servable(db)) null else resolvedPersonCover(db, version, person.value)
        }

    /**
     * Current canonical portrait for a named person, including one hidden from
     * People home. The manual choice wins; fallback reranks only currently
     * processed, model/source-matched published members under the live grant.
     */
    fun personDisplayCover(epoch: String, person: PersonKey): String? =
        authorizedEmbeddingRead(epoch, null) { db, version ->
            if (!servable(db)) null else
                resolvedPersonCover(db, version, person.value)
                    ?: liveAutomaticCover(db, version, person.value)
        }

    /**
     * Hidden rows are not in People home. Resolve their manual/automatic covers
     * in one authorized transaction, and never expose a visible person or an
     * unprocessed/stale member through this separate Hidden list projection.
     */
    fun hiddenPersonCovers(epoch: String): Map<PersonKey, String> = leftOutCovers(epoch, ::hiddenPeople)

    /** As [hiddenPersonCovers], for the Ignored people list (#586). */
    fun ignoredPersonCovers(epoch: String): Map<PersonKey, String> = leftOutCovers(epoch, ::ignoredPeople)

    private fun leftOutCovers(epoch: String, people: (SQLiteDatabase) -> Set<String>): Map<PersonKey, String> =
        authorizedEmbeddingRead(epoch, emptyMap<PersonKey, String>()) { db, version ->
            if (!servable(db)) emptyMap() else buildMap {
                for (person in people(db)) {
                    val cover = resolvedPersonCover(db, version, person)
                        ?: liveAutomaticCover(db, version, person)
                    if (cover != null) put(PersonKey(person), cover)
                }
            }
        }

    /** Returns false without mutation for a stale grant, face or person. */
    fun setPersonCoverOverride(epoch: String, person: PersonKey, faceUid: String?): Boolean {
        validEpoch(epoch)
        if (faceUid != null && !faceUid.matches(FACE_UID)) return false
        return write { db ->
            val version = storedEmbedderVersion(db)
            if (currentEpoch(db) != epoch || version == null || !servable(db)) return@write false
            if (faceUid == null) {
                db.delete("people_cover_override", "person_key=?", arrayOf(person.value))
            } else if (!storePersonCover(db, version, person.value, faceUid)) return@write false
            moveWithoutFaces(db, version, reviewRevision(db), person)
            true
        }
    }

    /**
     * #580: a "yes" to "same person?" between two unnamed groups, kept as one
     * face of each. Additive and idempotent like `people_home`, so it is also
     * created on open for files from before it, without a schema bump; an
     * older build ignores the table.
     */
    private fun createSameUnknownTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_same_unknown(
            face_a TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            face_b TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            CHECK(face_a < face_b), PRIMARY KEY(face_a, face_b))""")
        db.execSQL("""CREATE INDEX IF NOT EXISTS people_same_unknown_b
            ON people_same_unknown(face_b)""")
    }

    /**
     * HUB-1A (#210): a "not one person" answer for an unnamed group, kept as
     * its anchor face and the SHA-256 fingerprint of its exact membership
     * ([MixedGroup]). The anchor cascades with its embedding like every other
     * face-keyed fact, so a source change, rescan or model bump drops it.
     * Additive and created on open like `people_same_unknown`, without a
     * [SCHEMA_VERSION] bump: a build without it (a plain revert) opens the
     * same file and ignores the table.
     */
    private fun createMixedGroupTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_mixed_group(
            anchor_uid TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            fingerprint TEXT NOT NULL CHECK(length(fingerprint)=64
                AND fingerprint NOT GLOB '*[^0-9a-f]*'),
            PRIMARY KEY(anchor_uid, fingerprint))""")
    }

    /**
     * SPLIT-2A (#233): where an accepted split left a face nobody confirmed
     * ([ClusterReviewFacts.placed]): the person it stays shown with,
     * [PeopleReviewRecords.NOBODY] or [PeopleReviewRecords.UNSURE]. Without it
     * a split would not survive the next publication, because
     * `people_matched` is worked out anew each time. `people_split_apart`
     * names the `people_cannot_link` rows a split wrote itself
     * ([ClusterReviewFacts.splitApart]).
     * Additive and created on open like `people_mixed_group`, without a
     * [SCHEMA_VERSION] bump; an older build ignores both tables.
     */
    private fun createSplitTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_split_placed(
            face_uid TEXT PRIMARY KEY NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            person_key TEXT NOT NULL CHECK(length(person_key) <= 256))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_split_apart(
            face_a TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            face_b TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            CHECK(face_a < face_b), PRIMARY KEY(face_a, face_b))""")
        db.execSQL("""CREATE INDEX IF NOT EXISTS people_split_apart_b
            ON people_split_apart(face_b)""")
    }

    /**
     * #580: the faces grouping shows under a named person on its own
     * ([FaceClusterState.matched]), so readers need no cluster state. Derived
     * like `cluster_members`: written in the same transaction as membership
     * by every publication and review commit, read back before commit, and
     * always equal to the state's matches. A matched face keeps its own
     * membership row anchored on itself, and the row references it, so
     * dropping membership (regroup, model bump, source change, rescan)
     * drops the match with it. `people_matched_generation` holds the review
     * revision the rows were written at; any other value (a file from before
     * the table, or one an older build wrote to) is refilled at the next
     * publication, see [refillPeopleMatchedIfStale]. Additive and created on
     * open like `people_same_unknown`; an older build ignores both tables.
     */
    private fun createPeopleMatchedTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_matched(
            face_uid TEXT PRIMARY KEY NOT NULL REFERENCES cluster_members(face_uid) ON DELETE CASCADE,
            person_key TEXT NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256))""")
        db.execSQL("""CREATE INDEX IF NOT EXISTS people_matched_person
            ON people_matched(person_key)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_matched_generation(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision INTEGER)""")
        db.execSQL("INSERT OR IGNORE INTO people_matched_generation(singleton) VALUES(1)")
    }

    /**
     * PERF-11: optional index for person-linked face-to-media traversal.
     * Created on existing v3 files without changing review facts.
     */
    private fun createPersonMediaIndexes(db: SQLiteDatabase) {
        db.execSQL("""CREATE INDEX IF NOT EXISTS faces_by_uid_media
            ON faces(face_uid,media_key)""")
    }

    /**
     * #580: rows of `people_matched` written at another review revision than
     * the current one (a file from before the table, or a revision an older
     * build committed) may not equal the published matches. Mark the
     * generation dirty with a publication part due, so the host publishes at
     * once from stored vectors (see [regroupPending]); that publication
     * places no face anew and rewrites the rows. Writes no membership row.
     */
    private fun refillPeopleMatchedIfStale(db: SQLiteDatabase) {
        val written = db.rawQuery("SELECT revision FROM people_matched_generation WHERE singleton=1",
            null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        if (written == reviewRevision(db) || !hasMembership(db)) return
        db.execSQL("""UPDATE cluster_generation SET dirty=1,
            pending=MAX(pending,$PUBLICATION_CONTINUES) WHERE singleton=1""")
    }

    private fun matchedRows(db: SQLiteDatabase): Map<String, String> {
        meteredStatements++
        return db.rawQuery("SELECT face_uid,person_key FROM people_matched", null).use { c ->
            val rows = HashMap<String, String>(maxOf(16, c.count * 2))
            while (c.moveToNext()) { meteredRowsRead++; rows[c.getString(0)] = c.getString(1) }
            rows
        }
    }

    /**
     * Make `people_matched` equal [expected], after membership is written in
     * the same transaction (a row needs its face's membership row). Only rows
     * that differ are written; the table is read back before commit. Returns the faces of those rows.
     */
    private fun writeMatched(db: SQLiteDatabase, expected: Map<String, String>): Set<String> {
        val delta = PeopleReviewRecords.mapDelta(matchedRows(db), expected)
        for ((face, _) in delta.delete) {
            meteredStatements++
            db.delete("people_matched", "face_uid=?", arrayOf(face))
        }
        for ((face, person) in delta.insert) {
            meteredStatements++
            db.insertOrThrow("people_matched", null, ContentValues().apply {
                put("face_uid", face); put("person_key", person)
            })
        }
        check(matchedRows(db) == expected) { "People matches were not persisted" }
        return (delta.delete + delta.insert).mapTo(HashSet()) { it.first }
    }

    /** Reconcile only changed person matches between two committed parts. Returns the faces of those rows. */
    private fun writeMatchedDelta(db: SQLiteDatabase, old: Map<String, String>,
                                  expected: Map<String, String>): Set<String> {
        val delta = PeopleReviewRecords.mapDelta(old, expected)
        for ((face, _) in delta.delete) {
            meteredStatements++
            db.delete("people_matched", "face_uid=?", arrayOf(face))
        }
        for ((face, person) in delta.insert) {
            meteredStatements++
            db.insertOrThrow("people_matched", null, ContentValues().apply {
                put("face_uid", face); put("person_key", person)
            })
        }
        check(holds(db, "people_matched", "person_key", delta.delete.toMap(), delta.insert.toMap())) {
            "People matches were not persisted"
        }
        return (delta.delete + delta.insert).mapTo(HashSet()) { it.first }
    }

    /** Record that `people_matched` is current for the revision [db] now holds. */
    private fun markMatchedCurrent(db: SQLiteDatabase) {
        meteredStatements++
        db.execSQL("UPDATE people_matched_generation SET revision=? WHERE singleton=1",
            arrayOf<Any>(reviewRevision(db)))
    }

    /**
     * #580: how many review taps of each kind were committed and how many
     * faces they covered (see [ReviewTap]). Counts only, keyed by kind, so
     * nothing here refers to a face or a person. Additive and created on open
     * like `people_same_unknown`; an older build ignores the table.
     */
    private fun createReviewTallyTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_review_tally(
            kind TEXT PRIMARY KEY NOT NULL CHECK(length(kind) BETWEEN 1 AND 32),
            taps INTEGER NOT NULL DEFAULT 0 CHECK(taps >= 0),
            faces INTEGER NOT NULL DEFAULT 0 CHECK(faces >= 0))""")
    }

    /** Single-operation journal, metadata only, additive on legacy databases. */
    private fun createPeopleUndoTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_undo_journal(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1),
            epoch TEXT NOT NULL, generation TEXT NOT NULL,
            operation_id TEXT NOT NULL, operation TEXT NOT NULL,
            delta BLOB NOT NULL, tally_kind TEXT, tally_faces INTEGER)""")
    }

    /**
     * Read a resumable inverse under the active permission and current
     * revision, including after the host snapshot cache was reconstructed.
     * A stale row is not exposed and is replaced on the next accepted write.
     */
    fun peopleUndo(epoch: String): StoredPeopleUndo? =
        authorizedEmbeddingRead(epoch, null) { db, _ ->
            if (!servable(db)) return@authorizedEmbeddingRead null
            val generation = PeopleReviewRecords.generation(reviewRevision(db))
            db.rawQuery("""SELECT epoch,generation,operation_id,operation,length(delta),
                tally_kind,tally_faces FROM people_undo_journal WHERE singleton=1""", null)
                .use { cursor ->
                    if (!cursor.moveToFirst() || cursor.getString(0) != epoch ||
                        cursor.getString(1) != generation) return@authorizedEmbeddingRead null
                    val kind = if (cursor.isNull(5)) null
                        else ReviewTap.ofKey(cursor.getString(5))
                            ?: throw IllegalStateException("Unknown People Undo tally kind: " + cursor.getString(5))
                    val tally = kind?.let { ReviewTally(it, cursor.getInt(6)) }
                    StoredPeopleUndo(PeopleUndoToken(epoch, generation, cursor.getString(2)),
                        cursor.getString(3), PeopleUndoJournal.decode(undoBytes(db, cursor.getInt(4))), tally)
                }
        }

    /**
     * The journal's bytes in parts: a cursor row holds at most 2 MB, and the
     * Undo of a split of many thousand faces is larger than that (#233).
     */
    private fun undoBytes(db: SQLiteDatabase, length: Int): ByteArray {
        val bytes = ByteArray(length)
        var at = 0
        while (at < length) {
            val part = db.rawQuery("""SELECT substr(delta,${at + 1},$UNDO_READ_BYTES)
                FROM people_undo_journal WHERE singleton=1""", null).use {
                check(it.moveToFirst()) { "People Undo journal disappeared while it was read" }
                it.getBlob(0)
            }
            check(part.isNotEmpty()) { "People Undo journal ended at $at of $length bytes" }
            part.copyInto(bytes, at)
            at += part.size
        }
        return bytes
    }

    /** The next commit replaces the only journal row, atomically with the write. */
    private fun persistPeopleUndo(db: SQLiteDatabase, epoch: String, generation: String,
                                  pending: PendingPeopleUndo?) {
        db.delete("people_undo_journal", null, null)
        if (pending == null) return
        val row = ContentValues().apply {
            put("singleton", 1)
            put("epoch", epoch)
            put("generation", generation)
            put("operation_id", pending.id)
            put("operation", pending.operation)
            put("delta", PeopleUndoJournal.encode(pending.delta))
            if (pending.tally == null) {
                putNull("tally_kind"); putNull("tally_faces")
            } else {
                put("tally_kind", pending.tally.tap.key)
                put("tally_faces", pending.tally.faces)
            }
        }
        check(db.insertOrThrow("people_undo_journal", null, row) != -1L) {
            "People Undo journal was not saved"
        }
    }

    /**
     * #532 People home summary: derived, rebuilt with every review-generation
     * bump; `revision` NULL until the first rebuild (the read then runs the
     * query live). Additive and idempotent, so also created on open for files
     * from before it; holds nothing `people_names` and the facts don't hold.
     */
    private fun createPeopleHomeTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_home(
            person_key TEXT PRIMARY KEY NOT NULL CHECK(length(person_key) BETWEEN 1 AND 256),
            name TEXT NOT NULL CHECK(length(name) BETWEEN 1 AND 80),
            face_count INTEGER NOT NULL CHECK(face_count>0),
            cover_uid TEXT NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_home_generation(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision INTEGER)""")
        db.execSQL("INSERT OR IGNORE INTO people_home_generation(singleton) VALUES(1)")
    }

    /**
     * #1805: one row per face of a named or matched person, with what People
     * home counts: its media, capture time and whether it is a video frame.
     * Counting from the source tables looks every face up in three of them,
     * 12.6 s for the first People open on a library of 272,000.
     *
     * Derived like `people_home`, additive and idempotent, and exact while
     * `people_face_generation` holds the current review revision: every change
     * of who is who calls [syncPeopleFaces] in its own transaction, a
     * confirmation that comes back with a rescanned photo brings its row
     * ([restoreModelCarry]), a face that goes takes its row along, and
     * [redatePeopleFaces] follows capture times.
     * Kept in the order it is counted in, so counting needs no sort.
     */
    private fun createPeopleFaceTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_face(
            person_key TEXT NOT NULL, media_key TEXT NOT NULL,
            face_uid TEXT NOT NULL REFERENCES embeddings(face_uid) ON DELETE CASCADE,
            taken_ms INTEGER, is_video INTEGER NOT NULL, confirmed INTEGER NOT NULL,
            PRIMARY KEY(person_key,media_key,face_uid)) WITHOUT ROWID""")
        db.execSQL("""CREATE UNIQUE INDEX IF NOT EXISTS people_face_uid
            ON people_face(face_uid)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_face_generation(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision INTEGER)""")
        db.execSQL("INSERT OR IGNORE INTO people_face_generation(singleton) VALUES(1)")
    }

    private fun peopleFacesRevision(db: SQLiteDatabase): Long? {
        meteredStatements++
        return db.rawQuery("SELECT revision FROM people_face_generation WHERE singleton=1", null)
            .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }

    /** True when `people_face` holds exactly the People of the current review revision. */
    private fun peopleFacesCurrent(db: SQLiteDatabase): Boolean =
        peopleFacesRevision(db) == reviewRevision(db)

    private fun markPeopleFacesCurrent(db: SQLiteDatabase) {
        meteredStatements++
        db.execSQL("UPDATE people_face_generation SET revision=? WHERE singleton=1",
            arrayOf<Any>(reviewRevision(db)))
    }

    /**
     * Make `people_face` equal the confirmed and matched faces [db] holds now
     * and mark it current. Call after those rows and the review revision are
     * written, in the same transaction. Rows of this revision or the one before
     * it are [kept], so only the ones that differ are written. Any other rows
     * may miss what an older version of the app changed since, and are replaced.
     */
    private fun syncPeopleFaces(
        db: SQLiteDatabase, version: String,
        kept: Boolean = peopleFacesRevision(db).let { it != null && reviewRevision(db) - it in 0L..1L }
    ) {
        meteredStatements++
        db.execSQL("DELETE FROM people_face" + if (!kept) "" else """ WHERE NOT EXISTS(
                SELECT 1 FROM people_confirmed p WHERE p.face_uid=people_face.face_uid
                    AND p.person_key=people_face.person_key AND people_face.confirmed=1)
            AND NOT EXISTS(
                SELECT 1 FROM people_matched pm WHERE pm.face_uid=people_face.face_uid
                    AND pm.person_key=people_face.person_key AND people_face.confirmed=0)""")
        for (table in PERSON_FACE_TABLES) addPeopleFaces(db, version, table)
        markPeopleFacesCurrent(db)
    }

    /** The rows [table] has and `people_face` lacks, for face uids after [after] up to [through], or [only] these. */
    private fun addPeopleFaces(
        db: SQLiteDatabase, version: String, table: String, after: String = "", through: String? = null,
        only: Array<String> = emptyArray()
    ) {
        meteredStatements++
        db.execSQL("""INSERT INTO people_face(person_key,media_key,face_uid,taken_ms,is_video,confirmed)
            SELECT p.person_key,c.media_key,p.face_uid,c.taken_ms,f.frame_ms IS NOT NULL,
                ${if (table == "people_confirmed") 1 else 0}
            FROM $table p
            CROSS JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?
            CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key
                AND c.state='processed' AND c.revision=e.source_revision
            WHERE p.face_uid>? AND ${if (through == null) "" else "p.face_uid<=? AND"}
                ${if (only.isEmpty()) "" else "p.face_uid IN (${only.joinToString(",") { "?" }}) AND"}
                NOT EXISTS(SELECT 1 FROM people_face x WHERE x.face_uid=p.face_uid)
            ORDER BY p.person_key,c.media_key,p.face_uid""",
            (listOfNotNull(version, after, through) + only).toTypedArray())
    }

    /** Follow capture times that changed in the catalogue. */
    private fun redatePeopleFaces(db: SQLiteDatabase) = db.execSQL("""UPDATE people_face
        SET taken_ms=(SELECT c.taken_ms FROM catalog c WHERE c.media_key=people_face.media_key)
        WHERE taken_ms IS NOT
            (SELECT c.taken_ms FROM catalog c WHERE c.media_key=people_face.media_key)""")

    /** #1805: a published catalogue whose `people_face` or `people_count` rows [fillPeopleFaces] must still write. */
    fun peopleFacesPending(epoch: String): Boolean = authorizedEmbeddingRead(epoch, false) { db, _ ->
        servable(db) && !(peopleFacesCurrent(db) && peopleCounts.isKept(db))
    }

    /**
     * #1805: write `people_face` for a published catalogue that has no current
     * rows (a file from before the table, or one an older build wrote to).
     * Until then [peopleHome] counts live. In parts, so an answer, a scan or
     * an opt-out waits for one part and not for the whole library; when one of
     * those got here first or [epoch] is over, the rest is left. True when it
     * was completed now. Call from IO.
     */
    fun fillPeopleFaces(epoch: String, partSize: Int = PEOPLE_FACE_PART): Boolean {
        validEpoch(epoch)
        require(partSize > 0)
        fun due(db: SQLiteDatabase): String? = storedEmbedderVersion(db)?.takeIf {
            currentEpoch(db) == epoch && servable(db) && !peopleFacesCurrent(db)
        }
        val fill = write { db ->
            if (due(db) == null) {
                if (currentEpoch(db) == epoch && servable(db) && peopleFacesCurrent(db)) peopleCounts.keep(db)
                return@write false // Not `return`, which would take the counts back.
            }
            db.delete("people_face", null, null)
            db.execSQL("UPDATE people_face_generation SET revision=NULL WHERE singleton=1")
            true
        }
        if (!fill) return false
        for (table in PERSON_FACE_TABLES) {
            var after: String? = ""
            while (after != null) after = write { db ->
                val version = due(db) ?: return false
                val from = requireNotNull(after)
                val through = db.rawQuery("""SELECT face_uid FROM $table WHERE face_uid>?
                    ORDER BY face_uid LIMIT 1 OFFSET ?""", arrayOf(from, (partSize - 1).toString()))
                    .use { if (it.moveToFirst()) it.getString(0) else null }
                addPeopleFaces(db, version, table, from, through)
                through
            }
        }
        return write { db ->
            val version = due(db) ?: return false
            // Whatever changed between the parts, compared once more.
            syncPeopleFaces(db, version, kept = true)
            peopleCounts.keep(db)
            true
        }
    }

    /** Additive only: each step adds tables or columns, never drops data. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion !in 1..2 || newVersion != SCHEMA_VERSION)
            throw SQLiteException("Unsupported face index upgrade; never wipe confirmed People")
        if (oldVersion == 1) {
            db.execSQL("ALTER TABLE control ADD COLUMN embedder_version TEXT")
            createEmbeddingTables(db)
        }
        createPeopleReviewTables(db)
        ensureVideoColumns(db)
        ensureQualityColumns(db)
    }
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw SQLiteException("Unsupported face index downgrade; no table reset")
    }

    private inline fun <T> write(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block(db)
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }

    private fun validEpoch(epoch: String) =
        require(epoch.isNotBlank() && epoch.length <= 256 && '\u0000' !in epoch)
    private fun validVersion(version: String) =
        require(version.isNotBlank() && version.length <= 256 && '\u0000' !in version)
    private fun validMedia(media: IndexedMedia) {
        require(media.key.isNotBlank() && media.key.length <= 1024 &&
            !media.key.startsWith("/") && '\u0000' !in media.key &&
            !media.key.contains("/storage/emulated/")) { "Media identity must not be a raw file path" }
        require(media.revision.isNotBlank() && media.revision.length <= 256 &&
            '\u0000' !in media.revision) { "Missing or invalid source revision" }
        require(media.contentSig == null || (media.contentSig.isNotBlank() &&
            media.contentSig.length <= 256 && '\u0000' !in media.contentSig)) {
            "Invalid content signature"
        }
    }
    private fun currentEpoch(db: SQLiteDatabase): String? =
        db.also { meteredStatements++ }.rawQuery("SELECT active_epoch FROM control WHERE singleton=1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    private fun stagedEpoch(db: SQLiteDatabase): String? =
        db.rawQuery("SELECT staging_epoch FROM control WHERE singleton=1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    /**
     * Call SYNCHRONOUSLY on permission uncertainty/revocation, even when no
     * new permission epoch can be minted yet. Stale workers lose the right to
     * complete, and every read becomes invisible in the same DB transaction.
     * The caller still must cancel its worker and recheck actual Android grants.
     */
    fun invalidatePermissionScope() {
        invalidatePublicationSeed()
        write { db ->
            db.delete("stage", null, null)
            db.execSQL("""UPDATE control SET active_epoch=NULL,
                staging_epoch=NULL, dormant_epoch=NULL, staged_count=0 WHERE singleton=1""")
        }
    }

    /**
     * #31: makes the epoch that was active when this database was last
     * opened readable again, and returns it; null when there is none, or a
     * snapshot is staging or active. The CALLER must first confirm that the
     * live Android grant equals the grant that epoch was published under.
     * Any invalidation or new snapshot drops the dormant epoch for good.
     */
    /** #31: the readable epoch now, if any. */
    fun activeEpoch(): String? = currentEpoch(readableDatabase)

    fun reviveDormantEpoch(): String? = write { db ->
        val (active, staging, dormant) = db.rawQuery(
            "SELECT active_epoch, staging_epoch, dormant_epoch FROM control WHERE singleton=1",
            null).use { c ->
            check(c.moveToFirst()); Triple(c.getString(0), c.getString(1), c.getString(2))
        }
        if (active != null || staging != null || dormant == null) return@write null
        db.execSQL("UPDATE control SET active_epoch=?, dormant_epoch=NULL WHERE singleton=1",
            arrayOf(dormant))
        dormant
    }

    /**
     * Cleanup for a FAILED or CANCELLED scan that owns [epoch], NOT a grant
     * revocation. An older publisher's finally block must never hide a newer
     * permission epoch or its staged/committed catalogue.
     *
     * Compare and clear under ONE SQLite writer transaction; returning false
     * means the caller has lost ownership and MUST NOT retry unconditionally.
     * On actual Android grant loss use invalidatePermissionScope() instead.
     */
    fun invalidateSnapshotIfCurrent(epoch: String): Boolean {
        validEpoch(epoch)
        return write { db ->
            val owned = db.rawQuery("""SELECT 1 FROM control WHERE singleton=1
                AND (active_epoch=? OR staging_epoch=?)""", arrayOf(epoch,epoch))
                .use { it.moveToFirst() }
            if (!owned) return@write false
            db.delete("stage", null, null)
            db.execSQL("""UPDATE control SET active_epoch=NULL,
                staging_epoch=NULL, dormant_epoch=NULL, staged_count=0 WHERE singleton=1""")
            true
        }
    }

    /**
     * MUST be called immediately when permission visibility becomes uncertain:
     * active observations become unreadable before any new catalog is staged.
     */
    fun beginSnapshot(epoch: String, keepActiveReadable: Boolean = false) {
        validEpoch(epoch)
        val accepted = write { db ->
            // A delayed worker may outlive a newer permission epoch. Replaying
            // its already-used token must NOT revoke a newer active/staged
            // snapshot. Only an ABA replay of the currently active/staging
            // token is fail-closed: hide its own stale visibility before throw.
            val used = db.rawQuery("SELECT 1 FROM epoch_history WHERE epoch=?",
                arrayOf(epoch)).use { it.moveToFirst() }
            if (used) {
                if (currentEpoch(db) == epoch || stagedEpoch(db) == epoch) {
                    db.delete("stage", null, null)
                    db.execSQL("""UPDATE control SET active_epoch=NULL,
                        staging_epoch=NULL, dormant_epoch=NULL, staged_count=0
                        WHERE singleton=1""")
                }
                return@write false
            }
            // A genuinely new token invalidates all earlier grant visibility
            // in the same SQLite transaction that starts the new snapshot.
            // #31: unless the caller has just re-checked that the Android
            // grant is unchanged, then the published catalogue stays readable
            // until commitSnapshot replaces it in one transaction. Staging
            // writes only the stage table, never the catalogue it serves.
            db.delete("stage", null, null)
            if (keepActiveReadable) {
                db.execSQL("""UPDATE control SET staging_epoch=NULL, dormant_epoch=NULL,
                    staged_count=0 WHERE singleton=1""")
            } else {
                db.execSQL("""UPDATE control SET active_epoch=NULL,
                    staging_epoch=NULL, dormant_epoch=NULL, staged_count=0 WHERE singleton=1""")
            }
            db.insertOrThrow("epoch_history", null,
                ContentValues().apply { put("epoch", epoch) })
            db.execSQL("UPDATE control SET staging_epoch=?, staged_count=0 WHERE singleton=1",
                arrayOf(epoch))
            true
        }
        require(accepted) { "Permission epoch already used; new epoch required" }
    }

    /**
     * An inconsistent batch aborts the WHOLE staged snapshot, never a partial publish.
     * [takenAtMillis] (#508), parallel to [rows], orders the scan newest first;
     * without it the rows sort after every dated row.
     */
    fun stageBatch(epoch: String, rows: List<IndexedMedia>, takenAtMillis: LongArray? = null) {
        validEpoch(epoch)
        val validInput = rows.size <= 1024 && runCatching {
            rows.forEach(::validMedia)
        }.isSuccess && (takenAtMillis == null || takenAtMillis.size == rows.size)
        val accepted = write { db ->
            require(stagedEpoch(db) == epoch) { "Stale or unstarted permission snapshot" }
            val currentCount = db.rawQuery(
                "SELECT staged_count FROM control WHERE singleton=1", null
            ).use { c -> check(c.moveToFirst()); c.getInt(0) }
            var totalCount = currentCount
            var consistent = validInput
            // Compile once for the batch. Binding every column also handles undated rows
            // without a ContentValues, SQL string and statement wrapper per photo.
            if (consistent) db.compileStatement(
                "INSERT OR IGNORE INTO stage(media_key,revision,content_sig,taken_ms) VALUES(?,?,?,?)"
            ).use { insert ->
                for ((index, media) in rows.withIndex()) {
                    insert.bindString(1, media.key)
                    insert.bindString(2, media.revision)
                    if (media.contentSig == null) insert.bindNull(3) else insert.bindString(3, media.contentSig)
                    if (takenAtMillis == null) insert.bindNull(4) else insert.bindLong(4, takenAtMillis[index])
                    if (insert.executeInsert() == -1L) {
                        val previous = db.rawQuery(
                            "SELECT revision FROM stage WHERE media_key=?", arrayOf(media.key)
                        ).use { c -> check(c.moveToFirst()); c.getString(0) }
                        if (previous != media.revision) { consistent = false; break }
                    } else {
                        totalCount++
                        if (totalCount > maxCatalogMedia) {
                            consistent = false
                            break
                        }
                    }
                }
            }
            if (!consistent) {
                db.delete("stage", null, null)
                db.execSQL("UPDATE control SET staging_epoch=NULL, staged_count=0 WHERE singleton=1")
            } else {
                db.execSQL("UPDATE control SET staged_count=? WHERE singleton=1",
                    arrayOf(totalCount))
            }
            consistent
        }
        require(accepted) { "Invalid or conflicting staged media; fresh permission epoch required" }
    }

    /** Prune inaccessible assets, invalidate changed sources, then publish atomically. */
    fun commitSnapshot(epoch: String, detectorVersion: String,
                       embedderVersion: String = SFaceModel.EMBEDDER_VERSION) {
        validEpoch(epoch); validVersion(detectorVersion); validVersion(embedderVersion)
        invalidatePublicationSeed()
        write { db ->
            require(stagedEpoch(db) == epoch) { "Staged permission snapshot is stale" }
            val priorModel = db.rawQuery(
                "SELECT embedder_version FROM control WHERE singleton=1", null
            ).use { c -> check(c.moveToFirst()); c.getString(0) }
            carryMetadataOnlyRevisions(db)
            // #543, #1211: rows the pruning statements below change in any
            // table but the catalogue itself. SQLite counts cascaded rows too,
            // so zero means no face went and membership is exactly as published.
            val beforePrune = changesBesidesCounts(db)
            var catalogueChanges = 0L
            val modelChanged = FaceEmbeddingVersionFence.changed(priorModel, embedderVersion)
            if (modelChanged) {
                // #48: journal only completed prior-model confirmations before
                // marking photos queued; captureModelCarry requires processed
                // catalog rows with a matching source embedding revision.
                // Both original face rows and confirmations still exist here.
                captureModelCarry(db)
                ignoredFaces.groupedAnew(db)
                // Model/alignment bump or v1 migration: force re-embed before displaying clusters.
                db.execSQL("""UPDATE catalog SET state='queued', attempts=0, skip_reason=NULL,
                    lease=NULL, lease_epoch=NULL, lease_deadline=NULL""")
                db.delete("faces", null, null) // cascades embeddings, memberships, facts
                db.delete("people_home", null, null)
                db.execSQL("UPDATE people_home_generation SET revision=NULL WHERE singleton=1")
            }
            db.execSQL("""DELETE FROM catalog WHERE NOT EXISTS
                (SELECT 1 FROM stage WHERE stage.media_key=catalog.media_key)""")
            catalogueChanges += lastChanges(db)
            // Only a detector transition needs a carry journal. An unchanged
            // grant must leave the published review generation stable (#39/#543).
            if (!modelChanged) {
                val detectorChanged = db.rawQuery(
                    """SELECT 1 FROM catalog c JOIN stage s ON s.media_key=c.media_key
                        WHERE c.detector_version!=? AND c.revision=s.revision
                        LIMIT 1""", arrayOf(detectorVersion)
                ).use { it.moveToFirst() }
                if (detectorChanged) { captureModelCarry(db); ignoredFaces.groupedAnew(db) }
            }
            // Changed media or detector invalidates all prior boxes/review decisions.
            db.execSQL("""UPDATE catalog SET
                revision=(SELECT revision FROM stage WHERE stage.media_key=catalog.media_key),
                content_sig=(SELECT content_sig FROM stage WHERE stage.media_key=catalog.media_key),
                detector_version=?, state='queued', attempts=0, skip_reason=NULL,
                lease=NULL, lease_epoch=NULL, lease_deadline=NULL
                WHERE EXISTS (SELECT 1 FROM stage WHERE stage.media_key=catalog.media_key)
                AND (revision != (SELECT revision FROM stage
                      WHERE stage.media_key=catalog.media_key) OR detector_version != ?)""",
                arrayOf(detectorVersion, detectorVersion))
            catalogueChanges += lastChanges(db)
            db.execSQL("""DELETE FROM faces WHERE media_key IN
                (SELECT media_key FROM catalog WHERE state!='processed')""")
            // A new detector may recover the exact same face geometry and person;
            // a deleted or revised source must never inherit the choice.
            db.execSQL("""DELETE FROM people_model_carry WHERE NOT EXISTS
                (SELECT 1 FROM catalog c WHERE c.media_key=people_model_carry.media_key
                    AND c.revision=people_model_carry.revision)""")
            db.execSQL("""DELETE FROM people_cover_override WHERE NOT EXISTS
                (SELECT 1 FROM catalog c WHERE c.media_key=people_cover_override.media_key
                    AND c.revision=people_cover_override.source_revision)""")
            val pruned = modelChanged || changesBesidesCounts(db) - beforePrune != catalogueChanges
            db.execSQL("""DELETE FROM people_ignored_face WHERE NOT EXISTS
                (SELECT 1 FROM catalog c WHERE c.media_key=people_ignored_face.media_key
                    AND c.revision=people_ignored_face.revision)""")
            // Even identical media may have an in-flight old-epoch lease.
            db.execSQL("""UPDATE catalog SET state='queued',
                attempts=MAX(0, attempts-1),
                lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE state='running'""")
            db.execSQL("""INSERT INTO catalog(media_key,revision,detector_version,state,taken_ms,content_sig)
                SELECT s.media_key,s.revision,?,'queued',s.taken_ms,s.content_sig FROM stage s
                WHERE NOT EXISTS(SELECT 1 FROM catalog c WHERE c.media_key=s.media_key)""",
                arrayOf(detectorVersion))
            // #508: keep the newest-first order current; only changed rows are written.
            db.execSQL("""UPDATE catalog SET taken_ms=(SELECT s.taken_ms FROM stage s
                    WHERE s.media_key=catalog.media_key)
                WHERE taken_ms IS NOT (SELECT s.taken_ms FROM stage s
                    WHERE s.media_key=catalog.media_key)""")
            if (lastChanges(db) > 0) redatePeopleFaces(db)
            // Snapshot reconciliation can cascade-delete embedding rows. Never
            // publish an old membership generation after a source/model change:
            // any prune that dropped a face or a decision on one (removed
            // photo, changed revision or detector, model bump) invalidates the
            // generation. A reconciliation that dropped none keeps it as it was
            // (#543): new photos are only queued, a photo without faces takes
            // nothing with it (#1211), and a restart's fresh epoch then shows
            // People at once instead of waiting for a full cluster rebuild.
            // #39: the last publication stays readable while dirty, minus the
            // pruned faces, under a new review revision (see [servable]).
            if (pruned) {
                db.execSQL("UPDATE cluster_generation SET dirty=1 WHERE singleton=1")
                retirePublishedRevision(db)
            }
            // Bulk SQLite changes can be silently ignored by triggers.
            // Never authorize partial keys, stale source/model metadata or
            // unreleased leases under a newly published permission epoch.
            val expectedCount = db.rawQuery(
                "SELECT staged_count FROM control WHERE singleton=1",null
            ).use { c -> check(c.moveToFirst()); c.getInt(0) }
            val actualCount = db.rawQuery(
                "SELECT COUNT(*) FROM catalog",null
            ).use { c -> check(c.moveToFirst()); c.getInt(0) }
            check(actualCount == expectedCount) {
                "Face catalog publication missed staged rows or retained inaccessible media"
            }
            // Equal row counts are NOT proof of equal membership: a
            // suppressed DELETE of an inaccessible key plus a suppressed
            // INSERT of a newly authorized key can cancel each other out.
            // Both directions are required before granting visibility.
            val missingOrStale = db.rawQuery(
                """SELECT 1 FROM stage s LEFT JOIN catalog c ON c.media_key=s.media_key
                    WHERE c.media_key IS NULL OR c.revision!=s.revision
                       OR c.detector_version!=? OR c.state='running'
                       OR c.lease IS NOT NULL OR c.lease_epoch IS NOT NULL
                       OR c.lease_deadline IS NOT NULL LIMIT 1""",
                arrayOf(detectorVersion)
            ).use { it.moveToFirst() }
            check(!missingOrStale) {
                "Face catalog publication missed or changed a staged media identity"
            }
            val inaccessibleRetained = db.rawQuery(
                """SELECT 1 FROM catalog c LEFT JOIN stage s ON s.media_key=c.media_key
                    WHERE s.media_key IS NULL LIMIT 1""",null
            ).use { it.moveToFirst() }
            check(!inaccessibleRetained) {
                "Face catalog publication retained inaccessible media"
            }
            db.delete("stage", null, null)
            db.execSQL("""UPDATE control SET active_epoch=?, staging_epoch=NULL,
                detector_version=?, embedder_version=?, staged_count=0 WHERE singleton=1""",
                arrayOf(epoch,detectorVersion,embedderVersion))
        }
    }

    /** Rolls [commitChanges] back; the message is the raw condition that did not hold. */
    private class ChangesRefused(reason: String) : RuntimeException(reason)

    /**
     * #1211: publishes [epoch] by writing only what differs from the catalogue
     * [previousEpoch] holds: [changed] media (new, or with another revision or
     * capture time, parallel to [takenAtMillis]) and [goneKeys]. The result is
     * the catalogue [beginSnapshot], [stageBatch] and [commitSnapshot] would
     * make of the whole inventory, in one transaction, without staging it.
     * Every other row must already be right, so this refuses, and writes
     * nothing, unless [previousEpoch] is the readable catalogue, was made by
     * the same detector and embedder, and ends up with [catalogueRows] rows.
     */
    internal fun commitChanges(
        previousEpoch: String, epoch: String, detectorVersion: String,
        changed: List<IndexedMedia>, takenAtMillis: LongArray, goneKeys: List<String>,
        catalogueRows: Int, embedderVersion: String = SFaceModel.EMBEDDER_VERSION
    ): CatalogueDeltaResult {
        validEpoch(previousEpoch); validEpoch(epoch)
        validVersion(detectorVersion); validVersion(embedderVersion)
        require(changed.size == takenAtMillis.size) { "Capture times do not match the changed media" }
        invalidatePublicationSeed()
        return try {
            write { db ->
                changeRefusal(db, previousEpoch, epoch, detectorVersion, embedderVersion,
                    changed, catalogueRows)?.let { throw ChangesRefused(it) }
                val beforePrune = changesBesidesCounts(db)
                var catalogueChanges = 0L
                // One statement per row, so a trigger that swallows a change is seen here.
                fun one(sql: String, vararg args: Any?) {
                    val rows = db.compileStatement(sql).use { statement ->
                        bind(statement, args); statement.executeUpdateDelete()
                    }
                    if (rows != 1) throw ChangesRefused("$rows rows changed instead of 1: $sql")
                    catalogueChanges++
                }
                for (key in goneKeys) {
                    one("DELETE FROM catalog WHERE media_key=?", key)
                    dropFaceDecisions(db, key, null)
                }
                val added = ArrayList<Int>()
                val redated = ArrayList<Int>()
                for ((index, media) in changed.withIndex()) {
                    val stored = db.rawQuery("""SELECT revision,detector_version,content_sig,taken_ms
                        FROM catalog WHERE media_key=?""", arrayOf(media.key)).use { c ->
                        if (!c.moveToFirst()) null
                        else StoredRow(c.getString(0), c.getString(1), c.getString(2),
                            if (c.isNull(3)) null else c.getLong(3))
                    }
                    if (stored == null) { added += index; continue }
                    if (stored.detector != detectorVersion)
                        throw ChangesRefused("a stored row was made by detector ${stored.detector}")
                    when {
                        stored.revision == media.revision ->
                            // Verified unchanged: as in [carryMetadataOnlyRevisions].
                            if (stored.contentSig == null && media.contentSig != null) one(
                                "UPDATE catalog SET content_sig=? WHERE media_key=?",
                                media.contentSig, media.key)
                        stored.contentSig != null && stored.contentSig == media.contentSig -> {
                            // #1765: the same pixels under a new MediaStore generation.
                            val args = arrayOf(media.revision, media.key, stored.revision)
                            val before = totalChanges(db)
                            db.execSQL("""UPDATE embeddings SET source_revision=? WHERE face_uid IN
                                (SELECT face_uid FROM faces WHERE media_key=?) AND source_revision=?""", args)
                            for (table in listOf("people_model_carry", "people_ignored_face"))
                                db.execSQL("UPDATE $table SET revision=? WHERE media_key=? AND revision=?", args)
                            db.execSQL("""UPDATE people_cover_override SET source_revision=?
                                WHERE media_key=? AND source_revision=?""", args)
                            // Carried, not pruned: the faces stay as they were published.
                            catalogueChanges += totalChanges(db) - before
                            one("UPDATE catalog SET revision=? WHERE media_key=?",
                                media.revision, media.key)
                        }
                        else -> {
                            one("""UPDATE catalog SET revision=?, content_sig=?, state='queued',
                                attempts=0, skip_reason=NULL, lease=NULL, lease_epoch=NULL,
                                lease_deadline=NULL WHERE media_key=?""",
                                media.revision, media.contentSig, media.key)
                            db.delete("faces", "media_key=?", arrayOf(media.key))
                            dropFaceDecisions(db, media.key, media.revision)
                        }
                    }
                    if (stored.takenMs != takenAtMillis[index]) redated += index
                }
                val pruned = changesBesidesCounts(db) - beforePrune != catalogueChanges
                // Even identical media may have an in-flight old-epoch lease.
                db.execSQL("""UPDATE catalog SET state='queued', attempts=MAX(0, attempts-1),
                    lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE state='running'""")
                for (index in redated) {
                    one("UPDATE catalog SET taken_ms=? WHERE media_key=?",
                        takenAtMillis[index], changed[index].key)
                    db.execSQL("""UPDATE people_face SET taken_ms=? WHERE face_uid IN
                        (SELECT face_uid FROM faces WHERE media_key=?)""",
                        arrayOf<Any>(takenAtMillis[index], changed[index].key))
                }
                if (added.isNotEmpty()) db.compileStatement("""INSERT INTO catalog(media_key,revision,
                    detector_version,state,taken_ms,content_sig) VALUES(?,?,?,'queued',?,?)""").use { insert ->
                    for (index in added) {
                        val media = changed[index]
                        bind(insert, arrayOf<Any?>(media.key, media.revision, detectorVersion,
                            takenAtMillis[index], media.contentSig))
                        if (insert.executeInsert() == -1L) throw ChangesRefused("a new row was not inserted")
                    }
                }
                if (pruned) {
                    db.execSQL("UPDATE cluster_generation SET dirty=1 WHERE singleton=1")
                    retirePublishedRevision(db)
                }
                // The rows this did not touch are only right if the catalogue was
                // the one the caller compared with: the count must come out equal.
                val rows = db.compileStatement("SELECT COUNT(*) FROM catalog").use { it.simpleQueryForLong() }
                if (rows != catalogueRows.toLong())
                    throw ChangesRefused("the catalogue holds $rows rows, not $catalogueRows")
                val leased = db.compileStatement("SELECT EXISTS(SELECT 1 FROM catalog WHERE state='running')")
                    .use { it.simpleQueryForLong() }
                if (leased != 0L) throw ChangesRefused("an old lease was not released")
                db.insertOrThrow("epoch_history", null, ContentValues().apply { put("epoch", epoch) })
                db.execSQL("""UPDATE control SET active_epoch=?, dormant_epoch=NULL
                    WHERE singleton=1""", arrayOf(epoch))
                check(currentEpoch(db) == epoch) { "Changed face catalogue was not published" }
            }
            CatalogueDeltaResult.Committed
        } catch (refused: ChangesRefused) {
            CatalogueDeltaResult.Refused(refused.message.orEmpty())
        }
    }

    /**
     * #2375: up to [StoredCatalogueRow.PAGE] rows of the readable catalogue [epoch] after
     * [afterRow], in the order they lie on disk; null when it is another one.
     * By row number: Android reads a long cursor again from its first row for
     * every 2 MB of it.
     */
    internal fun storedCatalogue(epoch: String, afterRow: Long): List<StoredFaceRow>? {
        val db = readableDatabase
        if (currentEpoch(db) != epoch) return null
        return db.rawQuery("""SELECT rowid,media_key,revision,content_sig IS NOT NULL,taken_ms FROM catalog
            WHERE rowid>? ORDER BY rowid LIMIT ${StoredCatalogueRow.PAGE}""", arrayOf(afterRow.toString())).use { c ->
            List(c.count) {
                c.moveToNext()
                StoredFaceRow(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3) != 0,
                    if (c.isNull(4)) null else c.getLong(4))
            }
        }
    }

    private class StoredRow(
        val revision: String, val detector: String, val contentSig: String?, val takenMs: Long?)

    /** Why [commitChanges] may not build on what the store holds; null when it may. */
    private fun changeRefusal(
        db: SQLiteDatabase, previousEpoch: String, epoch: String, detectorVersion: String,
        embedderVersion: String, changed: List<IndexedMedia>, catalogueRows: Int
    ): String? {
        val control = db.rawQuery("""SELECT active_epoch,staging_epoch,detector_version,embedder_version
            FROM control WHERE singleton=1""", null).use { c ->
            check(c.moveToFirst()); List(4) { c.getString(it) }
        }
        val used = db.rawQuery("SELECT 1 FROM epoch_history WHERE epoch=?", arrayOf(epoch))
            .use { it.moveToFirst() }
        return when {
            control[0] != previousEpoch -> "the readable epoch is ${control[0]}, not $previousEpoch"
            control[1] != null -> "epoch ${control[1]} is staging"
            control[2] != detectorVersion -> "the catalogue was made by detector ${control[2]}"
            control[3] != embedderVersion -> "the catalogue was made by embedder ${control[3]}"
            used -> "epoch $epoch was used before"
            catalogueRows > maxCatalogMedia -> "$catalogueRows rows is above the limit of $maxCatalogMedia"
            else -> try { changed.forEach(::validMedia); null }
                catch (invalid: IllegalArgumentException) { "a changed row is not valid: ${invalid.message}" }
        }
    }

    /** Journalled and chosen faces of a source that is gone (null), or no longer at [revision]. */
    private fun dropFaceDecisions(db: SQLiteDatabase, key: String, revision: String?) {
        val args = if (revision == null) arrayOf(key) else arrayOf(key, revision)
        fun other(column: String) = "media_key=?" + if (revision == null) "" else " AND $column!=?"
        for (table in listOf("people_model_carry", "people_ignored_face")) db.delete(table, other("revision"), args)
        db.delete("people_cover_override", other("source_revision"), args)
    }

    private fun bind(statement: android.database.sqlite.SQLiteStatement, args: Array<out Any?>) =
        args.forEachIndexed { i, value ->
            when (value) {
                null -> statement.bindNull(i + 1)
                is Long -> statement.bindLong(i + 1, value)
                else -> statement.bindString(i + 1, value.toString())
            }
        }

    /**
     * #1765: a favourite, rename or move rewrites the MediaStore row and so
     * its generation, which the opaque [IndexedMedia.revision] includes. When
     * the stored and the staged content signatures are equal (size, modified
     * second, dimensions, orientation, editor revision all unchanged) the
     * pixels are treated as unchanged: every row that carries the old revision
     * moves to the new one in this same transaction, so faces, memberships and
     * owner decisions stay. A real edit changes a content field, so it does
     * not match and is invalidated below as before. A row without a stored
     * signature (written by an older build) never carries; it gets its
     * signature only while its revision still matches, which verifies it.
     */
    private fun carryMetadataOnlyRevisions(db: SQLiteDatabase) {
        val carried = """c.content_sig IS NOT NULL AND c.content_sig=s.content_sig
            AND c.revision!=s.revision"""
        // Nothing to carry on an ordinary refresh: one indexed look, no table scans.
        val any = db.rawQuery("""SELECT 1 FROM catalog c JOIN stage s ON s.media_key=c.media_key
            WHERE $carried LIMIT 1""", null).use { it.moveToFirst() }
        if (any) {
            db.execSQL("""UPDATE embeddings SET source_revision=(
                    SELECT s.revision FROM faces f JOIN catalog c ON c.media_key=f.media_key
                    JOIN stage s ON s.media_key=c.media_key
                    WHERE f.face_uid=embeddings.face_uid AND $carried)
                WHERE EXISTS (SELECT 1 FROM faces f
                    JOIN catalog c ON c.media_key=f.media_key
                    JOIN stage s ON s.media_key=c.media_key
                    WHERE f.face_uid=embeddings.face_uid AND $carried
                    AND embeddings.source_revision=c.revision)""")
            for (table in listOf("people_model_carry", "people_ignored_face")) db.execSQL("""UPDATE $table SET revision=(
                    SELECT s.revision FROM catalog c JOIN stage s ON s.media_key=c.media_key
                    WHERE c.media_key=$table.media_key AND $carried)
                WHERE EXISTS (SELECT 1 FROM catalog c JOIN stage s ON s.media_key=c.media_key
                    WHERE c.media_key=$table.media_key AND $carried
                    AND $table.revision=c.revision)""")
            db.execSQL("""UPDATE people_cover_override SET source_revision=(
                    SELECT s.revision FROM catalog c JOIN stage s ON s.media_key=c.media_key
                    WHERE c.media_key=people_cover_override.media_key AND $carried)
                WHERE EXISTS (SELECT 1 FROM catalog c JOIN stage s ON s.media_key=c.media_key
                    WHERE c.media_key=people_cover_override.media_key AND $carried
                    AND people_cover_override.source_revision=c.revision)""")
            db.execSQL("""UPDATE catalog SET revision=(
                    SELECT s.revision FROM stage s WHERE s.media_key=catalog.media_key)
                WHERE content_sig IS NOT NULL AND EXISTS (SELECT 1 FROM stage s
                    WHERE s.media_key=catalog.media_key
                    AND s.content_sig=catalog.content_sig AND s.revision!=catalog.revision)""")
        }
        // Verified unchanged (same revision): record the signature so the
        // next metadata-only write can carry. This is the v1 -> sig upgrade.
        db.execSQL("""UPDATE catalog SET content_sig=(
                SELECT s.content_sig FROM stage s WHERE s.media_key=catalog.media_key)
            WHERE content_sig IS NULL AND EXISTS (SELECT 1 FROM stage s
                WHERE s.media_key=catalog.media_key AND s.revision=catalog.revision
                AND s.content_sig IS NOT NULL)""")
    }

    /** Call once after taking exclusive worker ownership on process restart. */
    fun recoverInterrupted() {
        write { db ->
            db.execSQL("""UPDATE catalog SET
                state=CASE WHEN attempts>=3 THEN 'failed' ELSE 'queued' END,
                lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE state='running'""")
        }
    }

    /** Monotonic elapsed-time deadline; stale/rebooted leases recover on startup. */
    fun claim(epoch: String, nowMillis: Long = SystemClock.elapsedRealtime(),
              leaseMillis: Long = 30_000): IndexedFaceLease? {
        validEpoch(epoch)
        require(nowMillis in 0..(Long.MAX_VALUE - 300_000) && leaseMillis in 1..300_000) { "Invalid lease deadline" }
        return write { db ->
            if (currentEpoch(db) != epoch) return@write null
            db.execSQL("""UPDATE catalog SET state='failed', lease=NULL,
                lease_epoch=NULL, lease_deadline=NULL WHERE state='running'
                AND attempts>=3 AND lease_deadline<?""", arrayOf(nowMillis))
            // Separate index-friendly probes; don't sort the entire 400k-item
            // catalog by an expression on every new photo claim. #508: newest
            // photo first (catalog_newest), so People is useful early.
            fun first(sql: String, args: Array<String>? = null): Triple<String,String,String>? =
                db.rawQuery(sql, args).use { c ->
                    if (c.moveToFirst())
                        Triple(c.getString(0), c.getString(1), c.getString(2))
                    else null
                }
            val row = first("""SELECT media_key,revision,detector_version FROM catalog
                WHERE state='queued' ORDER BY taken_ms DESC, media_key LIMIT 1""")
                ?: first("""SELECT media_key,revision,detector_version FROM catalog
                    WHERE state='running' AND attempts<3 AND lease_deadline<?
                    ORDER BY lease_deadline,media_key LIMIT 1""",
                    arrayOf(nowMillis.toString()))
                ?: return@write null
            val token = UUID.randomUUID().toString()
            db.execSQL("""UPDATE catalog SET state='running', attempts=attempts+1,
                lease=?,lease_epoch=?,lease_deadline=? WHERE media_key=?""",
                // Explicit element type: Kotlin 2.4 rejects reifying the
                // inferred Comparable<*> & Serializable intersection.
                arrayOf<Any>(token,epoch,nowMillis+leaseMillis,row.first))
            val claimed = IndexedFaceLease(
                IndexedMedia(row.first,row.second),row.third,epoch,token)
            // A silently ignored UPDATE must not hand P a fake reservation
            // for which no durable matching token actually exists.
            check(matches(db,claimed)) { "Face scan lease was not persisted" }
            claimed
        }
    }

    private fun matches(db: SQLiteDatabase, lease: IndexedFaceLease): Boolean =
        db.also { meteredStatements++ }.rawQuery("""SELECT 1 FROM catalog WHERE media_key=? AND revision=?
            AND detector_version=? AND state='running'
            AND lease=? AND lease_epoch=?""",
            arrayOf(lease.media.key,lease.media.revision,lease.detectorVersion,
                lease.token,lease.permissionEpoch)).use { it.moveToFirst() }

    /**
     * All-or-nothing face observation replacement, only for exact current
     * permission epoch, source revision, model version and opaque lease.
     */
    fun complete(lease: IndexedFaceLease, boxes: List<IndexedFaceBox>,
                 frameMs: List<Long?> = emptyList(),
                 qualityScores: List<FaceQuality?> = emptyList()): Boolean {
        require(boxes.size <= 32) { "Unbounded face detector output" }
        requireFrames(boxes.size, frameMs)
        requireQuality(boxes.size, qualityScores)
        validEpoch(lease.permissionEpoch); validVersion(lease.detectorVersion)
        validMedia(lease.media)
        return write { db ->
            if (currentEpoch(db) != lease.permissionEpoch || !matches(db, lease))
                return@write false
            // #39: a removed face retires the review snapshots that held it.
            if (db.delete("faces","media_key=?",arrayOf(lease.media.key)) > 0)
                retirePublishedRevision(db)
            // Box-only completion may cascade an earlier embedding or cluster.
            db.execSQL("UPDATE cluster_generation SET dirty=1 WHERE singleton=1")
            boxes.forEachIndexed { index, b ->
                db.insertOrThrow("faces",null,ContentValues().apply {
                    put("media_key",lease.media.key);put("ordinal",index)
                    // Generated independently; cannot collide with imported numeric face_id.
                    put("face_uid", UUID.randomUUID().toString().replace("-", ""))
                    put("l",b.left.toDouble());put("t",b.top.toDouble())
                    put("r",b.right.toDouble());put("b",b.bottom.toDouble())
                    putFrame(this, frameMs, index)
                    putQuality(this, qualityScores, index)
                })
            }
            ignoredFaces.found(db, lease.media)
            db.execSQL("""UPDATE catalog SET state='processed',
                lease=NULL,lease_epoch=NULL,lease_deadline=NULL WHERE media_key=?""",
                arrayOf(lease.media.key))
            val recorded = db.rawQuery("""SELECT 1 FROM catalog
                WHERE media_key=? AND revision=? AND detector_version=?
                AND state='processed' AND lease IS NULL
                AND lease_epoch IS NULL AND lease_deadline IS NULL""",
                arrayOf(lease.media.key,lease.media.revision,lease.detectorVersion)
            ).use { it.moveToFirst() }
            // If the state update was ignored, roll back the new rectangles
            // as well. An uncommitted detector result is never "processed".
            check(recorded) { "Face completion state was not persisted" }
            true
        }
    }


    /**
     * One lease commits boxes, source/model-tagged vectors and cluster memberships
     * atomically. Neither a stale permission nor an old embedding model can finish.
     */
    fun completeEmbeddings(
        lease: IndexedFaceLease, boxes: List<IndexedFaceBox>,
        vectors: List<FloatArray>, embedderVersion: String,
        frameMs: List<Long?> = emptyList(),
        qualityScores: List<FaceQuality?> = emptyList(),
        eyes: List<FaceEyes?> = emptyList()
    ): Boolean {
        invalidatePublicationSeed()
        require(boxes.size <= 32 && boxes.size == vectors.size) { "Embedding/box count mismatch" }
        requireFrames(boxes.size, frameMs)
        requireQuality(boxes.size, qualityScores)
        require(eyes.isEmpty() || eyes.size == boxes.size) { "Eyes/box count mismatch" }
        validEpoch(lease.permissionEpoch); validVersion(lease.detectorVersion)
        validVersion(embedderVersion); validMedia(lease.media)
        val encoded = vectors.map(FaceEmbeddingVectorCodec::encode)
        return write { db -> metered(db, { lastCompletionWork = it }) {
            if (currentEpoch(db) != lease.permissionEpoch || !matches(db, lease) ||
                storedEmbedderVersion(db) != embedderVersion) return@metered false
            meteredStatements++
            // #39: a removed face retires the review snapshots that held it.
            val removed = db.delete("faces", "media_key=?", arrayOf(lease.media.key)) > 0
            if (removed) retirePublishedRevision(db)
            boxes.forEachIndexed { ordinal, box ->
                val uid = UUID.randomUUID().toString().replace("-", "")
                meteredStatements += 2
                db.insertOrThrow("faces", null, ContentValues().apply {
                    put("media_key", lease.media.key); put("ordinal", ordinal)
                    put("face_uid", uid)
                    put("l", box.left.toDouble()); put("t", box.top.toDouble())
                    put("r", box.right.toDouble()); put("b", box.bottom.toDouble())
                    putFrame(this, frameMs, ordinal)
                    putQuality(this, qualityScores, ordinal)
                    put("eyes", eyes.getOrNull(ordinal)?.packed())
                })
                db.insertOrThrow("embeddings", null, ContentValues().apply {
                    put("face_uid", uid); put("source_revision", lease.media.revision)
                    put("model_version", embedderVersion); put("vector", encoded[ordinal])
                })
                restoreModelCarry(db, lease, ordinal, uid, box, frameMs.getOrNull(ordinal))
            }
            // Rescanned media cannot claim an old decision again.
            db.delete("people_model_carry", "media_key=?", arrayOf(lease.media.key))
            ignoredFaces.found(db, lease.media)
            // D2-5p: never read or rewrite other photos' clusters here; the
            // work above and below is bounded by this photo's (<=32) faces.
            // Until a batch publishes, clusterState is unavailable.
            meteredStatements += 2
            if (removed || boxes.isNotEmpty() || coverWaitsFor(db, lease.media)) {
                db.execSQL("""UPDATE cluster_generation
                    SET dirty=1, pending=pending+1 WHERE singleton=1""")
                val pendingRecorded = db.rawQuery("""SELECT pending,dirty
                    FROM cluster_generation WHERE singleton=1""",null).use { c ->
                    check(c.moveToFirst()); c.getInt(0)>0 && c.getInt(1)==1
                }
                check(pendingRecorded) { "Cluster dirtiness was not persisted" }
            } else {
                // #2380: a photo that brings no face and takes none away leaves the
                // groups as published. It only counts towards a publication that is due.
                db.execSQL("""UPDATE cluster_generation
                    SET pending=pending+1 WHERE singleton=1 AND dirty=1""")
            }
            meteredStatements += 2
            db.execSQL("""UPDATE catalog SET state='processed', lease=NULL,
                lease_epoch=NULL, lease_deadline=NULL WHERE media_key=?""",
                arrayOf(lease.media.key))
            val recorded = db.rawQuery("""SELECT 1 FROM catalog
                WHERE media_key=? AND revision=? AND detector_version=?
                AND state='processed' AND lease IS NULL AND lease_epoch IS NULL
                AND lease_deadline IS NULL""",
                arrayOf(lease.media.key, lease.media.revision, lease.detectorVersion)
            ).use { it.moveToFirst() }
            check(recorded) { "Embedded scan completion was not persisted" }
            true
        } }
    }

    /**
     * COVER-0b: one existing processed media source with NULL quality, carrying
     * only the source-key/box/frame and already-stored face uid. The active
     * embedding version and revision must match; neither old-model vectors
     * nor inaccessible/stale catalog rows may enter maintenance.
     *
     * The keyset cursor lets a batch skip undecodable or unmatched sources
     * without repeatedly decoding the same source in a tight WorkManager loop.
     */
    fun pendingQualitySource(epoch: String, afterMediaKey: String? = null): FaceQualityBackfillSource? =
        authorizedEmbeddingRead(epoch, null) { db, embedderVersion ->
            val suffix = if (afterMediaKey == null) "" else " AND f.media_key > ?"
            val args = if (afterMediaKey == null) arrayOf(embedderVersion)
                else arrayOf(embedderVersion, afterMediaKey)
            val header = db.rawQuery("""SELECT f.media_key,c.revision,c.detector_version
                FROM faces f JOIN catalog c ON c.media_key=f.media_key
                JOIN embeddings e ON e.face_uid=f.face_uid AND e.source_revision=c.revision
                WHERE f.quality_score IS NULL AND c.state='processed'
                AND e.model_version=?$suffix
                ORDER BY f.media_key,f.ordinal LIMIT 1""", args).use { cursor ->
                if (!cursor.moveToFirst()) null else Triple(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2))
            } ?: return@authorizedEmbeddingRead null
            val faces = db.rawQuery("""SELECT f.face_uid,f.l,f.t,f.r,f.b,f.frame_ms
                FROM faces f JOIN embeddings e ON e.face_uid=f.face_uid
                WHERE f.media_key=? AND f.quality_score IS NULL
                AND e.source_revision=? AND e.model_version=?
                ORDER BY f.ordinal LIMIT 32""",
                arrayOf(header.first, header.second, embedderVersion)).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(FaceQualityBackfillFace(
                        cursor.getString(0),
                        UnknownFaceBox(cursor.getFloat(1), cursor.getFloat(2),
                            cursor.getFloat(3), cursor.getFloat(4)),
                        if (cursor.isNull(5)) null else cursor.getLong(5)))
                }
            }
            if (faces.isEmpty()) null else FaceQualityBackfillSource(
                FaceMediaKey(header.first, header.second), header.third, embedderVersion, faces)
        }

    /**
     * Single short SQLite transaction: a re-grant, changed source, new model,
     * or a competing scan defeats this write. Never replace a known score and
     * never update vectors, clustering, review decisions or identity rows.
     */
    fun backfillQualityIfNull(
        epoch: String, source: FaceQualityBackfillSource, scores: Map<String, FaceQuality>
    ): Int {
        validEpoch(epoch)
        require(scores.keys.all { uid -> source.faces.any { it.uid == uid } })
        if (scores.isEmpty()) return 0
        return write { db ->
            if (currentEpoch(db) != epoch ||
                storedEmbedderVersion(db) != source.embedderVersion) return@write 0
            val stillCurrent = db.rawQuery("""SELECT 1 FROM catalog
                WHERE media_key=? AND revision=? AND detector_version=?
                AND state='processed'""",
                arrayOf(source.media.canonicalMediaKey, source.media.sourceRevision,
                    source.detectorVersion)).use { it.moveToFirst() }
            if (!stillCurrent) return@write 0
            var written = 0
            val affected = LinkedHashSet<String>()
            for ((uid, quality) in scores) {
                val values = ContentValues().apply {
                    put("quality_score", quality.score.toDouble())
                    put("quality_version", quality.qualityVersion)
                    put("quality_below_size_floor", if (quality.belowSizeFloor) 1 else 0)
                }
                val updated = db.update("faces", values,
                    """face_uid=? AND media_key=? AND quality_score IS NULL
                    AND EXISTS(SELECT 1 FROM embeddings e WHERE e.face_uid=faces.face_uid
                        AND e.source_revision=? AND e.model_version=?)""",
                    arrayOf(uid, source.media.canonicalMediaKey,
                        source.media.sourceRevision, source.embedderVersion))
                written += updated
                if (updated > 0) affected += peopleOf(db, uid)
            }
            // Identity revision is unchanged by this backfill. Update cached
            // home covers in the very same transaction, limited to its people.
            refreshAutomaticCovers(db, source.embedderVersion, affected,
                peopleCounts.covers(db, affected).filterValues { it !in scores }, scores.keys)
            written
        }
    }

    /** Empty: every face is a photo face. Else one non-negative time (or null) per box. */
    private fun requireFrames(boxes: Int, frameMs: List<Long?>) =
        require((frameMs.isEmpty() || frameMs.size == boxes) &&
            frameMs.all { it == null || it >= 0 }) { "Invalid video frame positions" }
    private fun requireQuality(boxes: Int, qualityScores: List<FaceQuality?>) =
        require(qualityScores.isEmpty() || qualityScores.size == boxes) { "Quality/box count mismatch" }

    private fun putQuality(values: ContentValues, qualityScores: List<FaceQuality?>, ordinal: Int) {
        val q = qualityScores.getOrNull(ordinal)
        if (q == null) {
            values.putNull("quality_score")
            values.putNull("quality_version")
            values.putNull("quality_below_size_floor")
        } else {
            values.put("quality_score", q.score.toDouble())
            values.put("quality_version", q.qualityVersion)
            values.put("quality_below_size_floor", if (q.belowSizeFloor) 1 else 0)
        }
    }

    private fun putFrame(values: ContentValues, frameMs: List<Long?>, ordinal: Int) {
        val at = frameMs.getOrNull(ordinal)
        if (at == null) values.putNull("frame_ms") else values.put("frame_ms", at)
    }

    private fun storedEmbedderVersion(db: SQLiteDatabase): String? =
        db.also { meteredStatements++ }.rawQuery("SELECT embedder_version FROM control WHERE singleton=1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    /**
     * The first [limit] faces that no publication has placed yet, in the order of their uids.
     * Within the caller's single SQLite snapshot, seek in face UID order. An unbounded
     * Android cursor can redo the join and vector sort on every window refill. CROSS
     * JOIN keeps the embeddings primary key as the driving index for each short page.
     * Check membership first so published faces are skipped before looking
     * up their media. The algorithm still receives one ordered batch across pages.
     */
    private fun pendingFaces(db: SQLiteDatabase, version: String, limit: Int): MutableList<FaceEmbedding> {
        val pending = ArrayList<FaceEmbedding>()
        val prior = sharedFaces.prior(version)
        val sql = """SELECT e.face_uid,e.vector,f.media_key,f.frame_ms
            FROM embeddings e
            LEFT JOIN cluster_members m ON m.face_uid=e.face_uid
            CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                AND c.revision=e.source_revision
            WHERE e.face_uid>? AND e.model_version=? AND m.face_uid IS NULL AND NOT EXISTS
                (SELECT 1 FROM people_confirmed p WHERE p.face_uid=e.face_uid)
            ORDER BY e.face_uid LIMIT ?"""
        var after = ""
        var remaining = limit
        while (remaining > 0) {
            val pageSize = minOf(256, remaining)
            var seen = 0
            meteredStatements++
            db.rawQuery(sql, arrayOf(after, version, pageSize.toString())).use { c ->
                while (c.moveToNext()) {
                    meteredRowsRead++
                    val uid = c.getString(0)
                    val frame = ClusterFrameKey.of(c.getString(2), if (c.isNull(3)) null else c.getLong(3))
                    pending += SharedClusterFaces.reuse(prior, uid, frame)
                        ?: ClusterPolicy.DEFAULT.embedding(NativeFaceObservationId(uid),
                            version, FaceEmbeddingVectorCodec.decode(c.getBlob(1)), frame)
                    after = uid
                    seen++
                }
            }
            if (seen < pageSize) break
            remaining -= seen
        }
        return pending
    }

    private fun count(db: SQLiteDatabase, table: String): Int {
        meteredStatements++
        return db.compileStatement("SELECT COUNT(*) FROM $table").use { it.simpleQueryForLong() }.toInt()
    }

    /** How many faces [pendingFaces] would give without a limit; for the report above the limit only. */
    private fun countPendingFaces(db: SQLiteDatabase, version: String): Int {
        meteredStatements++
        return db.rawQuery("""SELECT COUNT(*) FROM embeddings e
            LEFT JOIN cluster_members m ON m.face_uid=e.face_uid
            CROSS JOIN faces f ON f.face_uid=e.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                AND c.revision=e.source_revision
            WHERE e.model_version=? AND m.face_uid IS NULL AND NOT EXISTS
                (SELECT 1 FROM people_confirmed p WHERE p.face_uid=e.face_uid)""", arrayOf(version)).use {
            check(it.moveToFirst()); it.getInt(0)
        }
    }

    /**
     * Restore the entire review or only the last committed seed for publication.
     * #2349: one at a time. A page's read next to a publication's decoded every
     * vector a second time (about 85 MB at 338k faces); after a short wait it
     * finds the other one's faces in [sharedFaces] instead. Both hold only their
     * own read snapshot while they wait, and nothing here takes another lock.
     */
    private fun buildClusterState(db: SQLiteDatabase, version: String, onlyMaterialized: Boolean = false,
                                  before: FaceClusterState? = null): FaceClusterState =
        synchronized(sharedFaces) { buildClusterStateLocked(db, version, onlyMaterialized, before) }

    private fun buildClusterStateLocked(db: SQLiteDatabase, version: String, onlyMaterialized: Boolean,
                                        before: FaceClusterState?): FaceClusterState {
        val facts = reviewFacts(db)
        val library = libraryRead.read(db, version, all = !onlyMaterialized, facts.confirmed.keys,
            sharedFaces.prior(version, before)?.values)
        // With the answers: a publication groups the faces that wait for it by them (#2389).
        if (library.all.isEmpty()) return FaceClusterer.update(FaceClusterState.empty(
            version, SFaceModel.DIMENSION, ClusterPolicy.DEFAULT), reviews = facts)
        val atRest = library.plain && matchedCurrent(db) && faceSums.atRest(db, version, reviewRevision(db))
        val state = (if (atRest) FaceClusterer.restoreAtRest(version, ClusterPolicy.DEFAULT, library.all,
            library.groups, library.matched, facts)?.also {
                storedReview = StoredReview(it, PeopleReviewRecords.generation(reviewRevision(db)))
            } else null)
            ?: FaceClusterer.restore(version, ClusterPolicy.DEFAULT, library.all,
                library.groups.map { group -> group.map { it.observation } } +
                    library.matched.map { listOf(it.first.observation) }, facts)
        // #2736: the faces are here to stay, so the answers about them need no text of their own.
        (facts.confirmed as? ConfirmedFaces)?.shareKeysWith(state.faces)
        return state.also(sharedFaces::remember)
    }

    private val placements = PlacementLog()
    private var pendingPlacement: PlacementLog.Step? = null

    private val reviewCopy = ReviewCopy({ meteredStatements++ }, copyPartRows)
    private val libraryRead = LibraryRead({ meteredStatements++ }, { meteredRowsRead++ }, copy = reviewCopy,
        shelves = if (shelfMemory == null) FaceShelves() else FaceShelves(1, shelfMemory))

    /** #2389: whether the last whole read of the library had its faces from [fillReviewCopy]. For diagnostics. */
    val libraryReadCopied: Boolean get() = libraryRead.copied

    /**
     * #2389: makes a few of the parts that the packed copy for the next whole read lacks, the first ones from
     * [from] on. Where to go on, or null when it is complete or [epoch] is not the one that is served. The copy
     * is of use from the first part on, so nothing has to wait for it, and an answer waits for one call at most.
     * Call from IO.
     */
    internal fun fillReviewCopy(epoch: String, from: ReviewCopy.Place = ReviewCopy.Place()): ReviewCopy.Place? {
        validEpoch(epoch)
        return write { db ->
            val version = storedEmbedderVersion(db)
            if (version == null || currentEpoch(db) != epoch || !servable(db)) null
            else reviewCopy.fill(db, version, from)
        }
    }

    private val sharedFaces = SharedClusterFaces()
    private val faceSums = PeopleFaceSums({ meteredStatements++ }, { meteredRowsRead++ })
    private val ignoredFaces = IgnoredFaces({ meteredStatements++ }, { meteredRowsRead++ })
    private val peopleCounts = PeopleCounts({ meteredStatements++ }, { meteredRowsRead++ })
    private val faceCounts = FaceCounts({ meteredStatements++ }, { meteredRowsRead++ })

    /**
     * #1576: strong only while this helper is actively publishing a split
     * generation. A weak embedding cache cannot carry state over GC. These
     * tokens describe the last committed SQLite publication (including the
     * review revision), never a speculative in-transaction result.
     */
    private data class PublicationSeed(
        val epoch: String, val model: String, val revision: Long,
        val published: Int, val sqliteChanges: Long, val state: FaceClusterState
    )
    private var publicationSeed: PublicationSeed? = null
    private var pendingPublicationSeed: PublicationSeed? = null
    private var pendingFinishedPublication: FaceClusterState? = null
    /** Whether [pendingFinishedPublication] is worth a line in the log. */
    private var pendingFinishedReport = false

    /** Membership edits not made by this publication invalidate its seed. */
    private fun invalidatePublicationSeed() {
        publicationSeed = null
        pendingPublicationSeed = null
    }

    /** A stale seed is not admissible after a review, face removal or re-open. */
    private fun cachedPublicationSeed(epoch: String, version: String,
                                      gen: Generation, revision: Long,
                                      sqliteChanges: Long): PublicationSeed? =
        publicationSeed?.takeIf {
            it.epoch == epoch && it.model == version && it.revision == revision &&
                it.published == gen.published && it.sqliteChanges == sqliteChanges &&
                gen.dirty && it.state.policy.fingerprint == ClusterPolicy.DEFAULT.fingerprint
        }

    private fun reviewRows(db: SQLiteDatabase, confirmed: Boolean = true): PeopleReviewRecords.Rows {
        fun pairs(sql: String): Set<Pair<String, String>> {
            meteredStatements++
            return db.rawQuery(sql, null).use { c ->
                val out = HashSet<Pair<String, String>>(maxOf(16, c.count * 2))
                while (c.moveToNext()) { meteredRowsRead++; out += c.getString(0) to c.getString(1) }
                out
            }
        }
        val named = if (!confirmed) emptyMap()
            else pairs("SELECT face_uid,person_key FROM people_confirmed").toMap()
        return PeopleReviewRecords.Rows(named,
            pairs("SELECT face_a,face_b FROM people_cannot_link"),
            pairs("SELECT face_uid,person_key FROM people_rejected"),
            pairs("SELECT face_a,face_b FROM people_same_unknown"),
            pairs("SELECT anchor_uid,fingerprint FROM people_mixed_group"),
            pairs("SELECT face_uid,person_key FROM people_split_placed").toMap(),
            pairs("SELECT face_a,face_b FROM people_split_apart"))
    }
    private fun reviewFacts(db: SQLiteDatabase): ClusterReviewFacts {
        val rows = reviewRows(db, confirmed = false)
        meteredStatements++
        val confirmed = db.rawQuery("SELECT face_uid,person_key FROM people_confirmed", null).use { c ->
            PeopleReviewRecords.Confirmed(c.count).also {
                while (c.moveToNext()) { meteredRowsRead++; it.add(c.getString(0), c.getString(1)) }
            }
        }
        return PeopleReviewRecords.facts(rows, confirmed).let {
            if (it == ClusterReviewFacts.NONE) ClusterReviewFacts.NONE else it
        }
    }
    private fun personNames(db: SQLiteDatabase): Map<PersonKey, String> {
        meteredStatements++
        return db.rawQuery("SELECT person_key,name FROM people_names", null).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    meteredRowsRead++
                    put(PersonKey(c.getString(0)), c.getString(1))
                }
            }
        }
    }
    private fun hiddenPeople(db: SQLiteDatabase): Set<String> {
        meteredStatements++
        return db.rawQuery("SELECT person_key FROM people_hidden", null).use { c ->
            buildSet { while (c.moveToNext()) { meteredRowsRead++; add(c.getString(0)) } }
        }
    }
    private fun reviewRevision(db: SQLiteDatabase): Long {
        meteredStatements++
        return db.rawQuery("SELECT revision FROM people_review_generation WHERE singleton=1",
            null).use { c -> check(c.moveToFirst()); c.getLong(0) }
    }
    /**
     * Any change to published clusters or facts invalidates older review snapshots.
     * [groupsStand]: this one is about names, covers or notes, not about faces (#2380).
     */
    private fun bumpReviewRevision(db: SQLiteDatabase, from: Long, groupsStand: Boolean = false) {
        if (groupsStand) faceSums.stayAtRest(db, from)
        meteredStatements++
        db.execSQL("UPDATE people_review_generation SET revision=? WHERE singleton=1",
            arrayOf<Any>(from + 1))
        check(reviewRevision(db) == from + 1) {
            "People review generation was not advanced"
        }
    }

    /**
     * True when `cluster_members` holds exactly [expected], streamed so a
     * whole-library check holds no second copy of the rows (#508).
     */
    private fun membershipMatches(db: SQLiteDatabase, expected: Map<String, String>): Boolean {
        meteredStatements++
        var rows = 0
        db.rawQuery("SELECT face_uid,anchor_uid FROM cluster_members", null).use { c ->
            while (c.moveToNext()) {
                meteredRowsRead++
                if (expected[c.getString(0)] != c.getString(1)) return false
                rows++
            }
        }
        return rows == expected.size
    }

    /**
     * True while a publication was split (#508) and more pending faces wait
     * for the next part. The worker then keeps running after a drained queue.
     */
    fun clusterPublicationContinues(epoch: String): Boolean {
        validEpoch(epoch)
        val db = readableDatabase
        if (currentEpoch(db) != epoch) return false
        val gen = generation(db)
        return gen.dirty && gen.pending >= PUBLICATION_CONTINUES
    }

    /**
     * Epoch-fenced, read-only dirty/pending aggregate for diagnostics.
     * Do not change the publication gate or read any identity rows.
     */
    fun clusterGenerationDiagnostics(epoch: String): Pair<Boolean, Int>? {
        validEpoch(epoch)
        val db = readableDatabase
        if (currentEpoch(db) != epoch) return null
        val state = generation(db)
        return state.dirty to state.pending.coerceAtLeast(0)
    }

    /**
     * #580: true while membership published under other grouping rules waits
     * to be regrouped (see [regroupOnPolicyChange]). That publication needs
     * no photo and no model, only the stored vectors, so a host may run it at
     * once with [materializeClusters] instead of waiting for the next scan.
     */
    fun regroupPending(epoch: String): Boolean {
        validEpoch(epoch)
        val db = readableDatabase
        if (currentEpoch(db) != epoch) return false
        val gen = generation(db)
        if (!gen.dirty) return false
        // A part of a split publication is waiting (a regroup the process did
        // not live to finish has already recorded the new fingerprint): the
        // rest is placed from stored vectors all the same.
        if (gen.pending >= PUBLICATION_CONTINUES) return true
        return hasMembership(db) &&
            storedPolicyFingerprint(db) != ClusterPolicy.DEFAULT.fingerprint
    }

    /** Every `cluster_members` row, valid or stale. */
    private fun membershipRows(db: SQLiteDatabase,
                               canonical: FaceClusterState? = null): Map<String, String> {
        meteredStatements++
        // OOM fix: with [canonical], uids it holds reuse its strings instead of
        // two fresh strings per row (about 36 MB at 263k faces).
        fun uid(raw: String): String {
            val faces = canonical?.faces ?: return raw
            val id = try { NativeFaceObservationId(raw) } catch (_: IllegalArgumentException) { return raw }
            return faces[id]?.observation?.localHex ?: raw
        }
        return db.rawQuery("SELECT face_uid,anchor_uid FROM cluster_members", null).use { c ->
            val rows = HashMap<String, String>(maxOf(16, c.count * 2))
            while (c.moveToNext()) {
                meteredRowsRead++
                rows[uid(c.getString(0))] = uid(c.getString(1))
            }
            rows
        }
    }

    private class Generation(val dirty: Boolean, val pending: Int, val published: Int)
    private fun generation(db: SQLiteDatabase): Generation {
        meteredStatements++
        return db.rawQuery("""SELECT dirty,pending,published FROM cluster_generation
            WHERE singleton=1""", null).use { c ->
            check(c.moveToFirst()); Generation(c.getInt(0) != 0, c.getInt(1), c.getInt(2))
        }
    }

    /**
     * Keep the epoch check, active embedder model and vector cursor inside one
     * SQLite transaction. A concurrent permission revocation or newer snapshot
     * must wait for this read to finish; if revocation wins first, no data is read.
     * A check in a separate statement without the transaction would be TOCTOU.
     */
    private inline fun <T> authorizedEmbeddingRead(
        epoch: String, denied: T, read: (SQLiteDatabase, String) -> T
    ): T {
        validEpoch(epoch)
        val db = readableDatabase
        // #1546: a read-only transaction (API 35+) takes its own WAL reader
        // connection, so a People read sees the last commit at once instead
        // of queueing for the primary connection behind a publication part
        // that holds the writer for minutes on a 263k-face library (the
        // owner's 0.9.2 OOM was raised while waiting here). Same snapshot
        // guarantee: the epoch check and the rows still share one transaction.
        if (Build.VERSION.SDK_INT >= 35) db.beginTransactionReadOnly()
        else db.beginTransactionNonExclusive()
        try {
            val version = db.rawQuery("""SELECT embedder_version FROM control
                WHERE singleton=1 AND active_epoch=?""", arrayOf(epoch)).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: return denied
            return read(db, version)
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Publish cluster membership now, if the generation is dirty. Full-library
     * reads happen only here, never in [completeEmbeddings]; callers pace it
     * with [publishClustersIfDue]. A durable dirty flag denies every cluster
     * read until this transaction commits, also after process death.
     *
     * Seed = the last published membership (path dependence of FaceClusterer
     * is kept), plus every pending face in ONE update; see [ClusterPublication]
     * for the accepted batching deviation. Only changed rows are written.
     */
    fun materializeClusters(epoch: String): Boolean {
        validEpoch(epoch)
        return publishCommitted(epoch, force = true, scanFinished = true)
            .also { logFinishedPublication() }
    }

    /** The state of the last library-sized publication that placed every pending face. */
    @Volatile private var finishedPublication: FaceClusterState? = null

    /**
     * #579: one aggregates-only `ATLAS_FACE` line (see [FaceClusterDiagnostics])
     * after a publication that left nothing pending, outside the writer
     * transaction. Bounded CPU, but seconds in a large library, so only when the
     * publication placed a large share of it (#2380). Never throws into the scan.
     */
    private fun logFinishedPublication() {
        val state = finishedPublication ?: return
        finishedPublication = null
        try {
            Log.i("ATLAS_FACE", FaceClusterDiagnostics.of(state).logLine())
        } catch (e: RuntimeException) {
            Log.w("ATLAS_FACE", "people_clusters diagnostic failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Per-photo hook for the scanner: publishes only when
     * [ClusterPublicationCadence] says so (or [scanFinished]); otherwise one
     * constant-cost read. Returns true when membership was published now.
     */
    fun publishClustersIfDue(epoch: String, scanFinished: Boolean): Boolean {
        validEpoch(epoch)
        return publishCommitted(epoch, force = false, scanFinished = scanFinished)
            .also { logFinishedPublication() }
    }

    private fun publishCommitted(epoch: String, force: Boolean,
                                 scanFinished: Boolean): Boolean {
        pendingPublicationSeed = null
        pendingFinishedPublication = null
        pendingPlacement = null
        return try {
            val published = write { db -> publish(db, epoch, force, scanFinished) }
            if (published) {
                // Commit has completed. No other writer can interleave with
                // this helper's synchronous handoff under the same store lock.
                publicationSeed = pendingPublicationSeed
                pendingPlacement?.let(placements::add)
                if (pendingFinishedReport) pendingFinishedPublication?.let { finishedPublication = it }
                (pendingFinishedPublication ?: pendingPublicationSeed?.state)
                    ?.let(sharedFaces::remember)
            }
            published
        } catch (e: Throwable) {
            publicationSeed = null
            throw e
        } finally {
            pendingPublicationSeed = null
            pendingFinishedPublication = null
        }
    }

    private fun publish(db: SQLiteDatabase, epoch: String, force: Boolean,
                        scanFinished: Boolean): Boolean =
        metered(db, { lastPublicationWork = it }) {
            if (currentEpoch(db) != epoch) return@metered false
            val version = storedEmbedderVersion(db) ?: return@metered false
            val gen = generation(db)
            if (!gen.dirty) return@metered force
            if (!force && !ClusterPublicationCadence.due(gen.dirty, gen.pending,
                    gen.published, scanFinished)) return@metered false
            regroupIfPolicyChanged(db)
            val revision = reviewRevision(db)
            val cached = cachedPublicationSeed(epoch, version, gen, revision, totalChanges(db))
            if (cached == null) publicationSeed = null
            val whole = if (cached != null) "a further part"
                else placeNewFaces(db, version, gen, revision, scanFinished) ?: return@metered true
            lastPublicationWay = "all faces: $whole"
            // #2360: above the limit nothing new is placed and the groups stay as they are, so grouping does
            // not throw at every publication. At most one face more than the room is read, so this is cheap.
            // Counted, not [Generation.published]: that still has the faces of photos that went since.
            val members = count(db, "cluster_members")
            val named = count(db, "people_confirmed")
            val room = faceLimit - members - named
            val part = minOf(publicationFaceLimit, maxOf(room, 0))
            // One extra face determines whether a further publication part is due.
            val pending = pendingFaces(db, version, part + 1)
            if (pending.isNotEmpty() && pending.size > room) {
                val faces = members + named + countPendingFaces(db, version)
                lastPublicationWay = "no new faces placed: $faces faces, over the limit of $faceLimit"
                if (matchedCurrent(db)) {
                    // The new faces wait, but no further part does: a host would run that one again at once, for ever.
                    meteredStatements++
                    db.execSQL("UPDATE cluster_generation SET pending=0 WHERE singleton=1")
                    return@metered true
                }
                // Nobody can read the groups until this is written, so they are published as they are.
                pending.clear()
            }
            val seed = cached?.state
                ?: buildClusterState(db, version, onlyMaterialized = true)
            val more = pending.size > part
            if (more) pending.removeAt(pending.size - 1)
            val state = ClusterPublication.publish(seed, pending)
            // #2349: read only now, so the grouping above does not run next to 338k more map entries.
            val old = cached?.let { ClusterPublication.membership(it.state) }
                ?: membershipRows(db, canonical = seed)
            val expected = ClusterPublication.membership(state)
            val confirmedFaces = state.reviews.confirmed.keys.count { it in state }
            check(expected.size + confirmedFaces == state.faceCount) {
                "Cluster publication lost members"
            }
            // One transaction: a reader never sees a partial generation and a
            // failing statement rolls everything back, dirty flag included.
            val delta = ClusterPublication.delta(old, expected)
            for (face in delta.delete) {
                meteredStatements++
                db.delete("cluster_members", "face_uid=?", arrayOf(face))
            }
            for ((face, anchor) in delta.upsert) {
                meteredStatements++
                db.insertWithOnConflict("cluster_members", null, ContentValues().apply {
                    put("face_uid", face); put("anchor_uid", anchor)
                }, SQLiteDatabase.CONFLICT_REPLACE).also {
                    check(it != -1L) { "Cluster publication write failed" }
                }
            }
            if (cached == null) {
                check(membershipMatches(db, expected)) {
                    "Cluster publication changed membership or anchor"
                }
            } else {
                // Prior membership was validated at the committed previous part.
                // Changed rows are verified individually before this part commits.
                for ((face, anchor) in delta.upsert) {
                    meteredStatements++
                    check(db.rawQuery("SELECT anchor_uid FROM cluster_members WHERE face_uid=?",
                        arrayOf(face)).use { it.moveToFirst() && it.getString(0) == anchor }) {
                        "Cluster publication changed membership or anchor"
                    }
                }
                for (face in delta.delete) {
                    meteredStatements++
                    check(!db.rawQuery("SELECT 1 FROM cluster_members WHERE face_uid=?",
                        arrayOf(face)).use { it.moveToFirst() }) {
                        "Cluster publication changed membership or anchor"
                    }
                }
            }
            val matched = PeopleReviewRecords.matchedRows(state)
            if (cached == null) writeMatched(db, matched)
            else writeMatchedDelta(db,
                PeopleReviewRecords.matchedRows(cached.state), matched)
            writeMixedGroups(db, PeopleReviewRecords.rows(state.reviews).mixedGroups)
            ignoredFaces.settle(db, pending.size, last = !more) { it !in old }
            closeGeneration(db, more, expected.size)
            bumpReviewRevision(db, reviewRevision(db))
            refreshPeopleHome(db, version)
            reconcilePersonCovers(db, version, pruneMissing = scanFinished && !more)
            markMatchedCurrent(db)
            if (!more) {
                faceSums.write(db, state)
                faceSums.markAtRest(db, version, reviewRevision(db))
            }
            // The state is installed after the SQLite transaction succeeds;
            // otherwise the old or speculative seed must not survive. Its number of
            // changes is that of this connection: outside a transaction another one of
            // the write-ahead pool answers, which has made none (#2383).
            pendingPublicationSeed = if (more) PublicationSeed(epoch, version, revision + 1,
                expected.size, totalChanges(db), state) else null
            if (!more) {
                pendingFinishedPublication = state
                pendingFinishedReport = cached != null ||
                    ClusterPublicationCadence.placedMuch(pending.size, state.faceCount)
            }
            true
        }

    /** The fence of a publication: nothing waits any more, or the next part does. */
    private fun closeGeneration(db: SQLiteDatabase, more: Boolean, published: Int) {
        meteredStatements += 2
        val (dirty, due) = if (more) 1 to PUBLICATION_CONTINUES else 0 to 0
        db.execSQL("""UPDATE cluster_generation SET dirty=?,pending=?,published=?
            WHERE singleton=1""", arrayOf<Any>(dirty, due, published))
        val clean = db.rawQuery("""SELECT dirty,pending,published FROM cluster_generation
            WHERE singleton=1""",null).use { c ->
            check(c.moveToFirst())
            c.getInt(0)==dirty && c.getInt(1)==due && c.getInt(2)==published
        }
        check(clean) { "Cluster publication fence was not cleared" }
    }

    /**
     * #2380: the publication of a few new faces in a library that is otherwise as the last one left it. It
     * writes what [publish] would, and reads only the groups that a new face may join and what they may then
     * be joined with; see [NewFacePlacement] for why that is the same. When it is not such a library, or a
     * stored sum does not fit its group, nothing is written and this says why: every face is grouped again.
     */
    private fun placeNewFaces(
        db: SQLiteDatabase, version: String, gen: Generation, revision: Long, scanFinished: Boolean
    ): String? {
        if (!faceSums.atRest(db, version, revision)) return "faces went or were never summed"
        if (!matchedCurrent(db)) return "matches are out of date"
        // Never more than one part of a publication: in parts, borderline faces can end up elsewhere.
        val limit = minOf(MAX_NEW_FACES, publicationFaceLimit)
        val new = newFaces(db, version, limit) ?: return "over $limit new ones"
        meteredStatements++
        val named = db.compileStatement("SELECT COUNT(*) FROM people_confirmed").use { it.simpleQueryForLong() }
        val faces = gen.published + named.toInt() + new.size
        // So large a share is worth the full way, which also reports on the whole grouping in the log.
        if (ClusterPublicationCadence.placedMuch(new.size, faces)) return "${new.size} of $faces are new"
        if (faces > faceLimit) return "$faces are over the limit"
        val facts = PeopleReviewRecords.facts(reviewRows(db, confirmed = false))
        val limitNear = maxOf(MIN_NEAR_FACES, faces / ClusterPublicationCadence.GROWTH_DIVISOR)
        var near = 0
        var misfit: String? = null
        val placed = NewFacePlacement.place(version, ClusterPolicy.DEFAULT, SFaceModel.DIMENSION,
            faceSums.groups(db), faceSums.people(db), facts, new) { anchor, summed ->
            near += summed
            val read = if (near > limitNear) emptyList() else groupFaces(db, version, anchor)
            if (near > limitNear) misfit = "new ones come near more than $limitNear of $faces"
            else if (read.size != summed) misfit = "a group summed over $summed faces has ${read.size}"
            read.takeIf { misfit == null }
        } ?: return misfit ?: "new ones reached further than ${NewFacePlacement.MAX_ROUNDS} rounds"

        val before = ClusterPublication.membership(placed.before)
        val after = ClusterPublication.membership(placed.after)
        val delta = ClusterPublication.delta(before, after)
        check(delta.delete.isEmpty() && after.size == before.size + new.size) { "New faces lost members" }
        for ((face, anchor) in delta.upsert) {
            meteredStatements += 2
            check(db.insertWithOnConflict("cluster_members", null, ContentValues().apply {
                put("face_uid", face); put("anchor_uid", anchor)
            }, SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "New face membership write failed" }
            check(db.rawQuery("SELECT anchor_uid FROM cluster_members WHERE face_uid=?",
                arrayOf(face)).use { it.moveToFirst() && it.getString(0) == anchor }) {
                "New face membership was not persisted"
            }
        }
        val matched = PeopleReviewRecords.matchedRows(placed.after)
        writeMatchedDelta(db, emptyMap(), matched)
        if (placed.after.reviews.mixedGroups != facts.mixedGroups)
            writeMixedGroups(db, PeopleReviewRecords.rows(placed.after.reviews).mixedGroups)
        val fresh = new.mapTo(HashSet()) { it.observation.localHex }
        ignoredFaces.settle(db, new.size, last = true, fresh::contains)
        faceSums.writeSome(db, placed.after, delta.upsert.keys.mapNotNullTo(HashSet()) { before[it] } +
            delta.upsert.values)
        closeGeneration(db, more = false, published = gen.published + new.size)
        val homeStands = peopleHomeRevision(db) == revision && peopleFacesCurrent(db)
        bumpReviewRevision(db, revision)
        if (homeStands) addToPeopleHome(db, version, matched) else refreshPeopleHome(db, version)
        reconcilePersonCovers(db, version, pruneMissing = scanFinished)
        markMatchedCurrent(db)
        faceSums.markAtRest(db, version, reviewRevision(db))
        pendingPlacement = PlacedFaces.of(placed)?.let { PlacementLog.Step(version,
            PeopleReviewRecords.generation(revision), PeopleReviewRecords.generation(reviewRevision(db)), it) }
        lastPublicationWay = "${new.size} new faces, next to ${placed.before.unknownClusters.size} groups"
        return null
    }

    /**
     * The faces no publication has placed yet, in uid order, or null when they are more than [limit].
     * Which ones they are is told by the indexes alone, without looking up the others (#2380).
     */
    private fun newFaces(db: SQLiteDatabase, version: String, limit: Int): List<FaceEmbedding>? {
        val uids = ArrayList<String>()
        meteredStatements++
        db.rawQuery("""SELECT e.face_uid FROM embeddings e
            WHERE NOT EXISTS(SELECT 1 FROM cluster_members m WHERE m.face_uid=e.face_uid)
                AND NOT EXISTS(SELECT 1 FROM people_confirmed p WHERE p.face_uid=e.face_uid)
            ORDER BY e.face_uid LIMIT ${limit + 1}""", null).use { c ->
            while (c.moveToNext()) { meteredRowsRead++; uids += c.getString(0) }
        }
        if (uids.size > limit) return null
        val faces = ArrayList<FaceEmbedding>(uids.size)
        for (uid in uids) readFaces(db, version, faces,
            "SELECT 0,$CLUSTER_FACE FROM embeddings e $CLUSTER_SOURCE WHERE e.model_version=? AND e.face_uid=?", uid)
        return faces
    }

    /** The faces of the group [anchor], by row number: a group can fill more than one cursor window. */
    private fun groupFaces(db: SQLiteDatabase, version: String, anchor: String): List<FaceEmbedding> {
        val faces = ArrayList<FaceEmbedding>()
        var after = 0L
        while (true) {
            val before = faces.size
            after = readFaces(db, version, faces, """SELECT m.rowid,$CLUSTER_FACE FROM cluster_members m
                CROSS JOIN embeddings e ON e.face_uid=m.face_uid $CLUSTER_SOURCE
                WHERE e.model_version=? AND m.anchor_uid=? AND m.rowid>$after
                ORDER BY m.rowid LIMIT $GROUP_PAGE""", anchor)
            if (faces.size - before < GROUP_PAGE) return faces
        }
    }

    /** Adds the faces of [sql] to [into]; the number in the last row's first column. */
    private fun readFaces(
        db: SQLiteDatabase, version: String, into: MutableList<FaceEmbedding>, sql: String, owner: String
    ): Long {
        meteredStatements++
        var last = 0L
        db.rawQuery(sql, arrayOf(version, owner)).use { c ->
            while (c.moveToNext()) {
                meteredRowsRead++
                last = c.getLong(0)
                val frame = ClusterFrameKey.of(c.getString(3), if (c.isNull(4)) null else c.getLong(4))
                into += ClusterPolicy.DEFAULT.embedding(NativeFaceObservationId(c.getString(1)), version,
                    FaceEmbeddingVectorCodec.decode(c.getBlob(2)), frame)
            }
        }
        return last
    }

    /**
     * HUB-1B (#211): a publication re-states "not one person" facts for the
     * groups that carried them ([ClusterPublication.publish]), in its own
     * transaction, so a reader never sees new membership with old marks.
     */
    private fun writeMixedGroups(db: SQLiteDatabase, rows: Set<Pair<String, String>>) {
        val delta = PeopleReviewRecords.setDelta(reviewRows(db).mixedGroups, rows)
        for ((anchor, fingerprint) in delta.delete) {
            meteredStatements++
            db.delete("people_mixed_group", "anchor_uid=? AND fingerprint=?",
                arrayOf(anchor, fingerprint))
        }
        for ((anchor, fingerprint) in delta.insert) {
            meteredStatements++
            db.insertOrThrow("people_mixed_group", null, ContentValues().apply {
                put("anchor_uid", anchor); put("fingerprint", fingerprint)
            })
        }
        check(reviewRows(db).mixedGroups == rows) { "Cluster publication lost mixed groups" }
    }

    /**
     * Never show incomplete cluster membership, including after a restart:
     * only a whole publication, never a half-written one. #39: while new faces
     * wait, the last publication without them.
     */
    fun clusterState(epoch: String): FaceClusterState? = peopleReview(epoch)?.clusters

    private fun clusterGenerationClean(db: SQLiteDatabase): Boolean =
        db.rawQuery("SELECT dirty FROM cluster_generation WHERE singleton=1", null).use { c ->
            check(c.moveToFirst()); c.getInt(0) == 0
        }

    /**
     * #39: true when `people_matched` was written at the current review
     * revision, i.e. a publication or review commit ran and nothing since
     * left its rows stale (see [refillPeopleMatchedIfStale]).
     */
    private fun matchedCurrent(db: SQLiteDatabase): Boolean {
        meteredStatements++
        val written = db.rawQuery("SELECT revision FROM people_matched_generation WHERE singleton=1",
            null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        return written == reviewRevision(db)
    }

    /**
     * #39: whether the last published People data may be read and reviewed.
     * A dirty generation only means new faces wait for the next publication
     * (or a regroup is due): published membership, names and facts stay as
     * the last publication or commit left them, minus faces that were since
     * removed, and every removal moves the review revision on
     * ([retirePublishedRevision]), so an older snapshot cannot commit. Not
     * servable before the first publication or while `people_matched` waits
     * for its refill (those rows may name the wrong person).
     *
     * #1546: between the parts of a split publication (#508) the last
     * committed part is served. Each part is one transaction that writes its
     * membership, `people_matched` and the People home together and moves the
     * review revision on, so it is as consistent as a whole publication; it
     * only lacks the faces that later parts place. On a 263k-face library a
     * regroup takes 14+ parts, often across process deaths, and hiding People
     * until the last one left People and Swap person empty for hours.
     */
    private fun servable(db: SQLiteDatabase): Boolean {
        val gen = generation(db)
        return !gen.dirty || matchedCurrent(db)
    }

    /**
     * #39: faces were removed from the published People data (their rows
     * cascaded away). Move the review revision on, so a snapshot that still
     * holds them is refused at commit, and keep `people_matched` marked
     * current: it lost only the removed faces' rows, and so did `people_face`
     * (#1805), which [peopleHome] counts from. `people_home` keeps the old
     * revision: its counts wait for the next refresh.
     * Nothing to do while the published data is not servable anyway. When no
     * published face is left (every photo edited, a model change), nothing
     * is marked current: People waits for the rescan's publication rather
     * than showing an empty publication as "No people".
     */
    private fun retirePublishedRevision(db: SQLiteDatabase) {
        if (!matchedCurrent(db)) return
        val counted = peopleFacesCurrent(db)
        bumpReviewRevision(db, reviewRevision(db))
        if (counted) markPeopleFacesCurrent(db)
        meteredStatements++
        val anyPublished = db.rawQuery("""SELECT EXISTS(SELECT 1 FROM cluster_members)
            OR EXISTS(SELECT 1 FROM people_confirmed)""", null).use { c ->
            check(c.moveToFirst()); c.getInt(0) != 0
        }
        if (anyPublished) markMatchedCurrent(db)
    }

    /**
     * Same epoch and publication gates as peopleReview. Count the committed rows directly:
     * ClusterPublication.membership gives every automatic match its own singleton anchor.
     * Subtract those anchors before adding the distinct named people. Pending embeddings
     * have no membership and do not belong to this snapshot.
     */
    internal fun publishedPeopleCounts(epoch: String): PublishedPeopleCounts? =
        authorizedEmbeddingRead(epoch, null) { db, _ ->
            if (!servable(db)) return@authorizedEmbeddingRead null
            db.rawQuery("""SELECT
                (SELECT COUNT(*) FROM cluster_members),
                (SELECT COUNT(*) FROM people_confirmed),
                (SELECT COUNT(*) FROM people_matched),
                (SELECT COUNT(*) FROM (SELECT DISTINCT anchor_uid FROM cluster_members)),
                (SELECT COUNT(*) FROM (SELECT person_key FROM people_confirmed
                    UNION SELECT person_key FROM people_matched))""", null).use { c ->
                check(c.moveToFirst())
                val confirmed = c.getInt(1)
                val matched = c.getInt(2)
                PublishedPeopleCounts(c.getInt(0) + confirmed, c.getInt(3) - matched + c.getInt(4),
                    confirmed + matched)
            }
        }

    /**
     * Published clusters with the durable review facts and names, read in one
     * epoch-gated transaction. Null while revoked, superseded or unpublished.
     * #39: while new faces wait for publication, the last published clusters
     * (pending faces left out, as a publication seeds from them).
     * [before]: what an earlier call gave, if still at hand (#2389). When only small publications came
     * after it, theirs is all that is looked at; otherwise its vectors at least are not read again.
     */
    fun peopleReview(epoch: String, before: EarlierPeopleReview? = null): StoredPeopleReview? =
        authorizedEmbeddingRead(epoch, null) { db, version ->
            val clean = clusterGenerationClean(db)
            if (!servable(db)) null
            else {
                val names = personNames(db)
                val revision = reviewRevision(db)
                val generation = PeopleReviewRecords.generation(revision)
                // At rest: since the last placement no face went, which moves no generation by itself.
                val followed = before?.takeIf { faceSums.atRest(db, version, revision) }
                    ?.let { placements.follow(it, version, generation) }?.also {
                        sharedFaces.remember(it)
                        storedReview = StoredReview(it, generation)
                    }
                StoredPeopleReview(generation,
                    followed ?: buildClusterState(db, version, onlyMaterialized = !clean, before?.clusters), names,
                    // A name dropped outside a commit never leaves a dangling hide.
                    hiddenPeople(db).mapTo(HashSet()) { PersonKey(it) }.filterTo(HashSet()) {
                        it in names
                    }, ignoredPeople(db).mapTo(HashSet()) { PersonKey(it) },
                    birthDates(db).mapKeys { PersonKey(it.key) }, followed != null,
                    ignoredFaces.faces(db).mapTo(HashSet(), ::NativeFaceObservationId))
            }
        }

    /**
     * The name of [person] under [epoch], gated like [peopleReview] but
     * without building the whole cluster state (face search shows one name).
     */
    fun personName(epoch: String, person: PersonKey): String? =
        authorizedEmbeddingRead(epoch, null) { db, _ ->
            if (!servable(db)) null
            else db.also { meteredStatements++ }.rawQuery(
                "SELECT name FROM people_names WHERE person_key=?", arrayOf(person.value)
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }

    /**
     * #62: one epoch-checked, consistent snapshot of only human-authored
     * People metadata. Never select a media key, URI, pathname or vector.
     *
     * Known limit (#233): `people_split_placed` and `people_split_apart` are
     * not in it. After a restore onto a fresh index the names, "not this
     * person" and "not the same person" answers of a split are back, but faces
     * it left without confirming them are placed by likeness again, and its
     * "not the same person" facts count as any other: final.
     */
    fun exportNativeNamesSnapshot(epoch: String): NativePeopleNamesSnapshot? =
        authorizedEmbeddingRead(epoch, null) { db, _ ->
            if (!clusterGenerationClean(db)) return@authorizedEmbeddingRead null
            fun pairs(sql: String): Set<Pair<String, String>> =
                db.rawQuery(sql, null).use { cursor ->
                    buildSet {
                        while (cursor.moveToNext()) {
                            add(cursor.getString(0) to cursor.getString(1))
                        }
                    }
                }
            val names = personNames(db).entries.associate { it.key.value to it.value }
            val faceDecisions = db.rawQuery(
                """SELECT f.face_uid,r.decision FROM face_reviews r
                    JOIN faces f ON f.media_key=r.media_key AND f.ordinal=r.ordinal
                    JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'""", null
            ).use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1))
                }
            }
            NativePeopleNamesSnapshot(names, hiddenPeople(db),
                pairs("SELECT face_uid,person_key FROM people_confirmed").toMap(),
                pairs("SELECT face_a,face_b FROM people_cannot_link"),
                pairs("SELECT face_uid,person_key FROM people_rejected"),
                pairs("SELECT face_a,face_b FROM people_same_unknown"),
                faceDecisions,
                names.keys.associateWith { resolvedPersonCover(db,
                    storedEmbedderVersion(db) ?: "", it) }.mapNotNull { (person, face) ->
                    face?.let { person to it }
                }.toMap(),
                pairs("SELECT anchor_uid,fingerprint FROM people_mixed_group"),
                ignored = ignoredPeople(db).filterTo(HashSet()) { it in names },
                birthDates = birthDates(db).filterKeys { it in names },
                ignoredFaces = ignoredFaces.faces(db).toSet())
        }

    /**
     * Non-destructive import: only keys already in the active native index
     * qualify. Missing identities/faces, or conflicting confirmations, are
     * counted and skipped. All writes share one SQLite transaction and epoch
     * check. A new identity fact forces a cluster publication from local
     * vectors; no media is ever read as part of import.
     *
     * "This is that person" beats "not that person" and "not the same person",
     * whichever side holds it (#233): two such facts together would block every
     * later split of the person and make faces leave their page. A restored
     * confirmation is the owner's newest act and an import cannot ask, so
     * unlike a review action it also ends such an answer given by hand.
     */
    fun importNativeNamesSnapshot(
        epoch: String, incoming: NativePeopleNamesSnapshot
    ): NativePeopleNamesImportResult {
        validEpoch(epoch)
        // Revalidate before touching SQLite, including type/size/key bounds.
        NativePeopleNamesBackupCodec.encode(incoming)
        return write { db ->
            val version = storedEmbedderVersion(db) ?: error("People model unavailable")
            require(currentEpoch(db) == epoch &&
                clusterGenerationClean(db)) { "People index changed; reopen the backup" }
            fun strings(sql: String, args: Array<String>? = null): Set<String> =
                db.rawQuery(sql, args).use { cursor ->
                    buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
                }
            val people = strings("SELECT person_key FROM people_names") +
                strings("SELECT DISTINCT person_key FROM people_confirmed")
            val faces = strings("""SELECT e.face_uid FROM embeddings e
                JOIN faces f ON f.face_uid=e.face_uid
                JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                    AND c.revision=e.source_revision
                WHERE e.model_version=?""", arrayOf(version))
            val observations = strings("""SELECT f.face_uid FROM faces f
                JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'""")
            var applied = 0
            var skipped = 0
            var reGroup = false
            val named = personNames(db)
            for ((key, name) in incoming.names) {
                if (key !in people) { skipped++; continue }
                if (PersonKey(key) !in named) forgetPersonNotes(db, key)
                check(db.insertWithOnConflict("people_names", null,
                    ContentValues().apply { put("person_key", key); put("name", name) },
                    SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                applied++
            }
            for (key in incoming.hidden) {
                if (key !in people || key !in incoming.names) { skipped++; continue }
                check(db.insertWithOnConflict("people_hidden", null,
                    ContentValues().apply { put("person_key", key) },
                    SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                applied++
            }
            for (key in incoming.ignored) {
                if (key !in people) { skipped++; continue }
                writeIgnored(db, key, true)
                applied++
            }
            for ((key, born) in incoming.birthDates) {
                if (key !in people) { skipped++; continue }
                writeBirthDate(db, key, born)
                applied++
            }
            val old = reviewRows(db)
            val mergedConfirmed = old.confirmed.toMutableMap()
            val restored = HashMap<String, String>()
            for ((face, person) in incoming.confirmed) {
                val current = mergedConfirmed[face]
                if (face !in faces || person !in people ||
                    (current != null && current != person)) {
                    skipped++; continue
                }
                if (current == null) {
                    check(db.insertOrThrow("people_confirmed", null,
                        ContentValues().apply {
                            put("face_uid", face); put("person_key", person)
                        }) != -1L)
                    db.delete("cluster_members", "face_uid=?", arrayOf(face))
                    mergedConfirmed[face] = person
                    restored[face] = person
                    reGroup = true
                }
                applied++
            }
            // Confirmed for them, or left with them by a split (#233).
            fun personOf(face: String): String? =
                mergedConfirmed[face] ?: old.placed[face]?.takeIf { it.isNotBlank() }
            /** "Not the same person" about a confirmed face of a person and another face of theirs. */
            fun contradicts(first: String, second: String): Boolean =
                (first in mergedConfirmed || second in mergedConfirmed) &&
                    personOf(first) == personOf(second)
            for ((face, person) in restored) {
                if ((face to person) in old.rejected)
                    db.delete("people_rejected", "face_uid=? AND person_key=?", arrayOf(face, person))
                if (face in old.placed)
                    db.delete("people_split_placed", "face_uid=?", arrayOf(face))
            }
            if (restored.isNotEmpty()) for ((first, second) in old.cannotLink) {
                if (first !in restored && second !in restored || !contradicts(first, second)) continue
                for (table in listOf("people_split_apart", "people_cannot_link"))
                    db.delete(table, "face_a=? AND face_b=?", arrayOf(first, second))
            }
            fun addPairs(table: String, a: String, b: String,
                         incomingPairs: Set<Pair<String, String>>) {
                for ((first, second) in incomingPairs) {
                    val valid = first in faces && second in faces &&
                        // The two contradictory pair kinds must never coexist.
                        !(table == "people_same_unknown" &&
                            db.rawQuery("""SELECT 1 FROM people_cannot_link
                                WHERE face_a=? AND face_b=?""",
                                arrayOf(first, second)).use { it.moveToFirst() }) &&
                        !(table == "people_cannot_link" &&
                            db.rawQuery("""SELECT 1 FROM people_same_unknown
                                WHERE face_a=? AND face_b=?""",
                                arrayOf(first, second)).use { it.moveToFirst() }) &&
                        !(table == "people_cannot_link" && contradicts(first, second))
                    if (!valid) { skipped++; continue }
                    val count = db.insertWithOnConflict(table, null,
                        ContentValues().apply { put(a, first); put(b, second) },
                        SQLiteDatabase.CONFLICT_REPLACE)
                    check(count != -1L)
                    applied++
                    reGroup = true
                }
            }
            addPairs("people_cannot_link", "face_a", "face_b", incoming.cannotLink)
            for ((face, person) in incoming.rejected) {
                if (face !in faces || person !in people || personOf(face) == person) {
                    skipped++; continue
                }
                check(db.insertWithOnConflict("people_rejected", null,
                    ContentValues().apply {
                        put("face_uid", face); put("person_key", person)
                    }, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                applied++
                reGroup = true
            }
            addPairs("people_same_unknown", "face_a", "face_b", incoming.sameUnknown)
            for ((face, decision) in incoming.faceDecisions) {
                if (face !in observations || face in mergedConfirmed) {
                    skipped++; continue
                }
                val target = db.rawQuery("""SELECT media_key,ordinal FROM faces
                    WHERE face_uid=?""", arrayOf(face)).use { cursor ->
                    if (cursor.moveToFirst())
                        cursor.getString(0) to cursor.getInt(1) else null
                }
                if (target == null) { skipped++; continue }
                check(db.insertWithOnConflict("face_reviews", null,
                    ContentValues().apply {
                        put("media_key", target.first); put("ordinal", target.second)
                        put("decision", decision)
                    }, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                applied++
            }
            // #2343: of somebody with a name it says nothing, here or in the backup.
            val ignorable = incoming.ignoredFaces.filterTo(HashSet()) {
                it in faces && it !in mergedConfirmed
            }
            ignoredFaces.set(db, ignorable, true)
            ignoredFaces.leaveNamed(db)
            applied += ignorable.size
            skipped += incoming.ignoredFaces.size - ignorable.size
            for ((person, uid) in incoming.coverOverrides) {
                if (storePersonCover(db, version, person, uid)) applied++ else skipped++
            }
            // HUB-1A (#210): only for an anchor face of the current model;
            // a fact never regroups, so it needs no publication.
            val oldMixed = reviewRows(db).mixedGroups
            for ((anchor, fingerprint) in incoming.mixedGroups) {
                if (anchor !in faces) { skipped++; continue }
                if ((anchor to fingerprint) !in oldMixed) {
                    db.insertOrThrow("people_mixed_group", null, ContentValues().apply {
                        put("anchor_uid", anchor); put("fingerprint", fingerprint)
                    })
                }
                applied++
            }
            if (applied > 0) {
                bumpReviewRevision(db, reviewRevision(db))
                if (reGroup) {
                    db.execSQL("""UPDATE cluster_generation SET dirty=1,
                        pending=MAX(pending,$PUBLICATION_CONTINUES)
                        WHERE singleton=1""")
                } else {
                    refreshPeopleHome(db, version)
                    reconcilePersonCovers(db, version, pruneMissing = true)
                    markMatchedCurrent(db)
                }
            }
            NativePeopleNamesImportResult(applied, skipped)
        }
    }

    /**
     * People home (#532): named identities that still own a present,
     * processed, current-model face, with their face count, a stable cover
     * face, and how many photos and videos they are in and from when to when.
     * No vector is decoded and no cluster state is built.
     *
     * Counted in `people_face` (#1805), one row per face of a person, which
     * every publication and review commit brings up to date in its own
     * transaction and a removed face leaves by itself, so the read touches no
     * other face row. Covers come from `people_home`, which [refreshPeopleHome]
     * rewrites with every review-generation bump; after a removal
     * ([retirePublishedRevision]) only a person whose cover went looks for
     * another. A new face counts nowhere here until a publication.
     * Without current rows (a file from before #1805, until [fillPeopleFaces])
     * the same is counted live. Generation and rows share this authorized
     * transaction. #39: served while new faces wait for publication (see
     * [servable]), so People never empties during a scan.
     */
    fun peopleHome(
        epoch: String,
        /** HIDE-1 (#585): canonical media keys of hidden items; counts and covers skip them. */
        hiddenMediaKeys: Set<String> = emptySet()
    ): StoredPeopleHome? =
        authorizedEmbeddingRead(epoch, null) { db, version ->
            if (!servable(db)) return@authorizedEmbeddingRead null
            val revision = reviewRevision(db)
            val built = peopleHomeRevision(db)
            val counted = peopleFacesCurrent(db)
            val people = namedPeople(db, version, built == revision, counted)
            // #579: unnamed groups. Published membership never holds a
            // confirmed face, so each row here is an unknown face.
            if (hiddenMediaKeys.isEmpty()) {
                StoredPeopleHome(PeopleReviewRecords.generation(revision), people,
                    unnamedHome(db, version, PEOPLE_HOME_MAX_GROUPS))
            } else {
                val (visiblePeople, visibleUnnamed) =
                    withoutHiddenMedia(db, version, people, hiddenMediaKeys, counted)
                StoredPeopleHome(PeopleReviewRecords.generation(revision), visiblePeople,
                    visibleUnnamed)
            }
        }

    /**
     * The named people on People home. [homeCurrent]: `people_home` is of this
     * revision, so its names, face counts and covers stand; else they are
     * worked out here. [counted]: read `people_face` (#1805), not a lookup
     * chain per face of every person.
     */
    private fun namedPeople(
        db: SQLiteDatabase, version: String, homeCurrent: Boolean, counted: Boolean
    ): LinkedHashMap<PersonKey, StoredPersonSummary> {
        // The cover of an older revision counts while its face is still this person's, so
        // not every face is looked at again; a better one waits for the next refresh.
        val covers = HashMap<String, String>()
        if (counted && !homeCurrent) {
            meteredStatements++
            db.rawQuery("""SELECT h.person_key,h.cover_uid FROM people_home h
                WHERE EXISTS(SELECT 1 FROM people_face x WHERE x.face_uid=h.cover_uid
                        AND x.person_key=h.person_key)
                    AND NOT EXISTS(SELECT 1 FROM faces f JOIN face_reviews r ON r.media_key=f.media_key
                        AND r.ordinal=f.ordinal AND r.decision='NOT_A_FACE'
                        WHERE f.face_uid=h.cover_uid)""", null).use { c ->
                while (c.moveToNext()) { meteredRowsRead++; covers[c.getString(0)] = c.getString(1) }
            }
        }
        val people = LinkedHashMap<PersonKey, StoredPersonSummary>()
        val counts = if (counted) peopleCounts.all(db) else emptyMap()
        fun add(person: PersonKey, name: String, faces: Int, cover: () -> String) {
            people[person] = StoredPersonSummary(name, faces, resolvedPersonCover(db, version, person.value) ?: cover())
        }
        meteredStatements++
        if (counted && !homeCurrent) db.rawQuery("SELECT n.person_key,n.name FROM $PEOPLE_ON_HOME ORDER BY n.person_key",
            null).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val count = counts[key] ?: continue
                val confirmed = count.confirmed ?: continue
                add(PersonKey(key), c.getString(1), count.faces) {
                    covers[key] ?: liveAutomaticCover(db, version, key) ?: confirmed
                }
            }
        } else (if (homeCurrent) db.rawQuery("""SELECT person_key,name,
                face_count,cover_uid FROM people_home ORDER BY person_key""", null)
            else db.rawQuery(PEOPLE_HOME_SELECT, arrayOf(version))).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val cover = c.getString(3)
                add(PersonKey(key), c.getString(1), c.getInt(2)) {
                    if (homeCurrent) cover else liveAutomaticCover(db, version, key) ?: cover
                }
            }
        }
        if (counted) {
            for ((key, count) in counts) {
                val person = PersonKey(key)
                val summary = people[person] ?: continue // not a visible named person
                people[person] = summary.copy(mediaCount = count.media, firstAppearanceMs = count.firstMs,
                    mostRecentAppearanceMs = count.lastMs, photoCount = count.photos, videoCount = count.videos)
            }
            return people
        }
        // PERF-11: aggregate distinct person-media pairs in one SQL pass.
        // Do not issue one query per person (500 round trips for a 500-person
        // screen). The result keeps model/revision and epoch fences; only
        // people in the grant-scoped summary are exposed to the UI.
        meteredStatements++
        db.rawQuery("""SELECT person_key,COUNT(*),
                MIN(NULLIF(taken_ms,0)),MAX(NULLIF(taken_ms,0)),
                COALESCE(SUM(CASE WHEN is_video=0 THEN 1 ELSE 0 END),0),
                COALESCE(SUM(is_video),0)
            FROM (
                SELECT person_key,media_key,MAX(taken_ms) AS taken_ms,
                    MAX(is_video) AS is_video
                FROM ($PERSON_FACE_ROWS) GROUP BY person_key,media_key
            ) GROUP BY person_key""", arrayOf(version)).use { cursor ->
            while (cursor.moveToNext()) {
                val person = PersonKey(cursor.getString(0))
                val summary = people[person] ?: continue // not a visible named person
                val total = cursor.getInt(1)
                val photos = cursor.getInt(4)
                val videos = cursor.getInt(5)
                check(photos.toLong() + videos.toLong() == total.toLong())
                people[person] = summary.copy(
                    mediaCount = total,
                    firstAppearanceMs = if (cursor.isNull(2)) null else cursor.getLong(2),
                    mostRecentAppearanceMs = if (cursor.isNull(3)) null else cursor.getLong(3),
                    photoCount = photos, videoCount = videos
                )
            }
        }
        return people
    }

    /** The largest groups that are not ignored. While the library is at rest their sums know how many faces they have (#2392). */
    private fun unnamedHome(db: SQLiteDatabase, version: String, limit: Int): List<StoredUnnamedGroup> {
        val ignored = ignoredFaces.groups(db)
        val groups = largestGroups(db, version, limit + ignored.size)
        return if (ignored.isEmpty()) groups else groups.filter { it.anchorUid !in ignored }.take(limit)
    }

    private fun largestGroups(db: SQLiteDatabase, version: String, limit: Int): List<StoredUnnamedGroup> {
        if (faceSums.atRest(db, version, reviewRevision(db))) return faceSums.largest(db, PEOPLE_HOME_MIN_GROUP, limit)
        val unnamed = ArrayList<StoredUnnamedGroup>()
        meteredStatements++
        db.rawQuery("""SELECT anchor_uid,COUNT(*) AS n FROM cluster_members
            GROUP BY anchor_uid HAVING n>=$PEOPLE_HOME_MIN_GROUP
            ORDER BY n DESC, anchor_uid LIMIT $limit""", null).use { c ->
            while (c.moveToNext()) unnamed += StoredUnnamedGroup(c.getString(0), c.getInt(1))
        }
        return unnamed
    }

    /**
     * Recount only affected people, batching both media and person keys.
     * [counted]: `people_face` is current (#1805), so no other face is looked up.
     */
    private fun withoutHiddenMedia(
        db: SQLiteDatabase, version: String,
        people: LinkedHashMap<PersonKey, StoredPersonSummary>,
        hidden: Set<String>, counted: Boolean
    ): Pair<LinkedHashMap<PersonKey, StoredPersonSummary>, List<StoredUnnamedGroup>> {
        val impacted = HashSet<String>()
        val hiddenMembers = HashMap<String, Int>()
        val hiddenAnchors = HashSet<String>()
        for (chunk in hidden.chunked(HIDDEN_KEY_CHUNK)) {
            val plain = chunk.indices.joinToString(",") { "?" }
            val marks = chunk.indices.joinToString(",") { "?${it + 2}" }
            meteredStatements++
            (if (counted) db.rawQuery("""SELECT DISTINCT x.person_key FROM faces f
                JOIN people_face x ON x.face_uid=f.face_uid WHERE f.media_key IN ($plain)""",
                chunk.toTypedArray())
            else db.rawQuery("SELECT DISTINCT person_key FROM ($PERSON_FACE_ROWS) " +
                "WHERE media_key IN ($marks)", arrayOf(version, *chunk.toTypedArray()))).use { c ->
                while (c.moveToNext()) impacted += c.getString(0)
            }
            meteredStatements++
            db.rawQuery("""SELECT m.anchor_uid,COUNT(*) FROM cluster_members m
                JOIN faces f ON f.face_uid=m.face_uid WHERE f.media_key IN ($plain)
                GROUP BY m.anchor_uid""", chunk.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    hiddenMembers.merge(c.getString(0), c.getInt(1), Int::plus)
                }
            }
            meteredStatements++
            db.rawQuery("""SELECT DISTINCT m.anchor_uid FROM cluster_members m
                JOIN faces f ON f.face_uid=m.anchor_uid WHERE f.media_key IN ($plain)""",
                chunk.toTypedArray()).use { c ->
                while (c.moveToNext()) hiddenAnchors += c.getString(0)
            }
        }
        for (chunk in impacted.chunked(HIDDEN_KEY_CHUNK)) {
            val plain = chunk.indices.joinToString(",") { "?" }
            val marks = chunk.indices.joinToString(",") { "?${it + 2}" }
            meteredStatements++
            (if (counted) db.rawQuery("""SELECT person_key,face_uid,media_key,
                    COALESCE(taken_ms,0),is_video,confirmed
                FROM people_face WHERE person_key IN ($plain) ORDER BY person_key""",
                chunk.toTypedArray())
            else db.rawQuery("""SELECT person_key,face_uid,media_key,taken_ms,is_video,confirmed
                FROM ($PERSON_FACE_ROWS) WHERE person_key IN ($marks) ORDER BY person_key""",
                arrayOf(version, *chunk.toTypedArray()))).use { c ->
                val faces = ArrayList<PeopleHomeHidden.PersonFace>()
                var hasRow = c.moveToFirst()
                while (hasRow) {
                    val person = PersonKey(c.getString(0))
                    do {
                        faces += PeopleHomeHidden.PersonFace(c.getString(1), c.getString(2),
                            c.getLong(3), c.getInt(4) == 1, c.getInt(5) == 1)
                        hasRow = c.moveToNext()
                    } while (hasRow && c.getString(0) == person.value)
                    val summary = people[person]
                    if (summary != null) {
                        val visible = PeopleHomeHidden.summarize(summary, faces, hidden)
                        if (visible == null) people.remove(person) else people[person] = visible
                    }
                    faces.clear()
                }
            }
        }
        // Only affected groups can drop in rank. Fetch enough replacements
        // before applying the home limit to the visible counts.
        val unnamed = unnamedHome(db, version, PEOPLE_HOME_MAX_GROUPS + hiddenMembers.size)
        val visible = PeopleHomeHidden.unnamed(unnamed, hiddenMembers, hiddenAnchors)
            .sortedWith(compareByDescending<StoredUnnamedGroup> { it.faceCount }.thenBy { it.anchorUid })
            .take(PEOPLE_HOME_MAX_GROUPS)
        return people to visible
    }

    /**
     * Rewrite `people_home` for the revision [db] now holds. Called inside the
     * writer transaction right after each [bumpReviewRevision], so a reader
     * never sees a summary that disagrees with its generation. The faces are
     * counted in `people_face` (#1805), brought up to date first.
     */
    private fun refreshPeopleHome(db: SQLiteDatabase, version: String) {
        syncPeopleFaces(db, version)
        peopleCounts.keep(db)
        meteredStatements += 2
        db.delete("people_home", null, null)
        db.execSQL("INSERT INTO people_home(person_key,name,face_count,cover_uid) $PEOPLE_COUNTED_HOME")
        refreshAutomaticCovers(db, version)
        markPeopleHomeCurrent(db)
    }

    /** As [refreshPeopleHome], when all that is new since the home before are the faces [matched] to a person. */
    private fun addToPeopleHome(db: SQLiteDatabase, version: String, matched: Map<String, String>) {
        val people = matched.values.toSet()
        val chosen = peopleCounts.covers(db, people)
        inParts(matched.keys) { _, faces -> addPeopleFaces(db, version, "people_matched", only = faces) }
        markPeopleFacesCurrent(db)
        refreshPeopleHomeOf(db, version, people, chosen, matched.keys)
        markPeopleHomeCurrent(db)
    }

    /**
     * #2392: as [refreshPeopleHome], when nothing changed since the home before but which of [faces] are
     * somebody's, and [people]: who they were or are, and who was named, renamed, hidden or shown.
     */
    private fun changePeopleHome(db: SQLiteDatabase, version: String, faces: Set<String>, people: Set<String>) {
        val chosen = peopleCounts.covers(db, people)
        inParts(faces) { marks, part ->
            meteredStatements++
            db.execSQL("DELETE FROM people_face WHERE face_uid IN ($marks)", part)
            for (table in PERSON_FACE_TABLES) addPeopleFaces(db, version, table, only = part)
        }
        markPeopleFacesCurrent(db)
        refreshPeopleHomeOf(db, version, people, chosen, faces)
        markPeopleHomeCurrent(db)
    }

    /** [chosen] and [new] as for [refreshAutomaticCovers]. */
    private fun refreshPeopleHomeOf(db: SQLiteDatabase, version: String, people: Set<String>,
                                    chosen: Map<String, String> = emptyMap(), new: Set<String> = emptySet()) {
        peopleCounts.keep(db)
        for (person in people) {
            meteredStatements += 2
            db.delete("people_home", "person_key=?", arrayOf(person))
            db.execSQL("INSERT INTO people_home(person_key,name,face_count,cover_uid) $PEOPLE_COUNTED_HOME " +
                "AND c.person_key=?", arrayOf<Any>(person))
        }
        refreshAutomaticCovers(db, version, people, chosen, new)
    }

    /**
     * What the owner says about a face, such as that it is none, can change the cover of its person. At once
     * (#2380): a publication of new faces does not come past everybody any more.
     */
    private fun refreshCoversOf(db: SQLiteDatabase, face: String) {
        val version = storedEmbedderVersion(db) ?: return
        val people = peopleOf(db, face)
        if (peopleFacesCurrent(db) && peopleHomeRevision(db) == reviewRevision(db))
            refreshPeopleHomeOf(db, version, people)
        else refreshAutomaticCovers(db, version, people)
    }

    /** Who [face] is confirmed for or matched to. */
    private fun peopleOf(db: SQLiteDatabase, face: String): Set<String> =
        db.rawQuery("""SELECT person_key FROM people_confirmed WHERE face_uid=?
            UNION SELECT person_key FROM people_matched WHERE face_uid=?""", arrayOf(face, face)).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }

    private fun peopleHomeRevision(db: SQLiteDatabase): Long? {
        meteredStatements++
        return db.rawQuery("SELECT revision FROM people_home_generation WHERE singleton=1",
            null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }

    private fun markPeopleHomeCurrent(db: SQLiteDatabase) {
        meteredStatements++
        db.execSQL("UPDATE people_home_generation SET revision=? WHERE singleton=1",
            arrayOf<Any>(reviewRevision(db)))
    }

    /**
     * Persist one review command's result atomically: the facts in
     * [clusters].reviews, [names] and the unknown membership of [clusters],
     * which the reducer computed from the snapshot named [expectedGeneration].
     * Returns the new generation, or null (nothing written) when the epoch is
     * no longer active, the model changed, published data is not servable
     * (see [servable]), or any publication, face removal or other review
     * committed since that snapshot. Only rows
     * that differ are written; every table is read back before commit.
     * [tally] (#580) is counted in the same transaction, so a refused or
     * rolled-back commit counts nothing; an undo also takes the undone tap
     * off its kind. With [pendingUndo] the chosen covers this commit drops are
     * added to the Undo journal; an Undo hands them back as [restoredCovers].
     * A face that goes to somebody with a name is ignored no longer (#2343); an
     * Undo hands those that were back as [restoredIgnored].
     * [from] (#2392): the state the command was given on. When that is what the
     * rows still say, only the rows in which [clusters] differs are touched.
     */
    fun commitPeopleReview(
        epoch: String, expectedGeneration: String,
        clusters: FaceClusterState, names: Map<PersonKey, String>,
        hidden: Set<PersonKey> = emptySet(),
        tally: ReviewTally? = null,
        pendingUndo: PendingPeopleUndo? = null,
        requiredUndoId: String? = null,
        restoredCovers: Map<String, String> = emptyMap(),
        from: FaceClusterState? = null,
        restoredIgnored: Set<String> = emptySet()
    ): String? {
        require(requiredUndoId == null || pendingUndo == null) {
            "Undo cannot create another Undo token"
        }
        validEpoch(epoch)
        PeopleReviewRecords.requireNames(clusters, names, hidden)
        val change = from?.takeIf { storedReview?.isOf(it, expectedGeneration) == true }
            ?.let { ReviewChange.between(it, clusters) }
        fun everyRow(): Map<String, String> {
            PeopleReviewRecords.requireConsistent(clusters, names, hidden)
            return ClusterPublication.membership(clusters)
        }
        val everyMember = if (change == null) everyRow() else null
        val hiddenRows = hidden.mapTo(HashSet()) { it.value }
        // #2736: an answer that [change] tells of needs no list of every confirmed face, unless it cannot be used.
        val knownRows = PeopleReviewRecords.rows(clusters.reviews, confirmed = change == null)
        val nameRows = names.entries.associate { it.key.value to it.value }
        val committed = write { db -> metered(db, { lastReviewWork = it }) {
            // #39: allowed while new faces wait for publication; the
            // snapshot leaves them out and the commit writes no row for them.
            if (currentEpoch(db) != epoch ||
                storedEmbedderVersion(db) != clusters.modelVersion ||
                !servable(db)) return@write null
            val revision = reviewRevision(db)
            if (PeopleReviewRecords.generation(revision) != expectedGeneration) return@write null
            val atRest = faceSums.atRest(db, clusters.modelVersion, revision)
            if (requiredUndoId != null) {
                val stillCurrent = db.rawQuery("""SELECT 1 FROM people_undo_journal
                    WHERE singleton=1 AND epoch=? AND generation=? AND operation_id=?""",
                    arrayOf(epoch, expectedGeneration, requiredUndoId)).use { it.moveToFirst() }
                if (!stillCurrent) return@write null
            }
            // What was at rest then and is now has not been touched: the rows are those of [from].
            val part = change?.takeIf { atRest }
            val newRows = if (part == null && change != null) PeopleReviewRecords.rows(clusters.reviews) else knownRows
            val old = reviewRows(db, confirmed = part == null)
            fun pairDelta(table: String, a: String, b: String,
                          delta: PeopleReviewRecords.SetDelta<Pair<String, String>>) {
                for ((x, y) in delta.delete)
                    db.delete(table, "$a=? AND $b=?", arrayOf(x, y))
                for ((x, y) in delta.insert)
                    db.insertOrThrow(table, null, ContentValues().apply { put(a, x); put(b, y) })
            }
            pairDelta("people_confirmed", "face_uid", "person_key",
                PeopleReviewRecords.mapDelta(part?.confirmedBefore ?: old.confirmed,
                    part?.confirmedAfter ?: newRows.confirmed))
            pairDelta("people_cannot_link", "face_a", "face_b",
                PeopleReviewRecords.setDelta(old.cannotLink, newRows.cannotLink))
            pairDelta("people_rejected", "face_uid", "person_key",
                PeopleReviewRecords.setDelta(old.rejected, newRows.rejected))
            pairDelta("people_same_unknown", "face_a", "face_b",
                PeopleReviewRecords.setDelta(old.sameUnknown, newRows.sameUnknown))
            pairDelta("people_mixed_group", "anchor_uid", "fingerprint",
                PeopleReviewRecords.setDelta(old.mixedGroups, newRows.mixedGroups))
            pairDelta("people_split_placed", "face_uid", "person_key",
                PeopleReviewRecords.mapDelta(old.placed, newRows.placed))
            pairDelta("people_split_apart", "face_a", "face_b",
                PeopleReviewRecords.setDelta(old.splitApart, newRows.splitApart))
            val oldNames = personNames(db).entries.associate { it.key.value to it.value }
            val nameDelta = PeopleReviewRecords.mapDelta(oldNames, nameRows)
            pairDelta("people_names", "person_key", "name", nameDelta)
            // An Undo brings a name back with what was said about that person.
            if (requiredUndoId == null && tally?.tap != ReviewTap.UNDONE)
                for (person in nameRows.keys - oldNames.keys) forgetPersonNotes(db, person)
            val hiddenDelta = PeopleReviewRecords.setDelta(hiddenPeople(db), hiddenRows)
            for (person in hiddenDelta.delete)
                db.delete("people_hidden", "person_key=?", arrayOf(person))
            for (person in hiddenDelta.insert)
                db.insertOrThrow("people_hidden", null,
                    ContentValues().apply { put("person_key", person) })
            val membership = if (part != null) null else everyMember ?: everyRow()
            val oldMembership = part?.membersBefore ?: membershipRows(db, canonical = clusters)
            val memberDelta = ClusterPublication.delta(oldMembership, part?.membersAfter ?: membership!!)
            for (face in memberDelta.delete)
                db.delete("cluster_members", "face_uid=?", arrayOf(face))
            for ((face, anchor) in memberDelta.upsert)
                check(db.insertWithOnConflict("cluster_members", null, ContentValues().apply {
                    put("face_uid", face); put("anchor_uid", anchor)
                }, SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "Review membership write failed" }
            // A suppressed write must roll the whole review back, not half-apply it.
            check(if (part == null) reviewRows(db) == newRows
                else reviewRows(db, confirmed = false) == newRows &&
                    holds(db, "people_confirmed", "person_key", part.confirmedBefore, part.confirmedAfter)) {
                "Review facts were not persisted"
            }
            check(personNames(db).entries.associate { it.key.value to it.value } == nameRows) {
                "Person names were not persisted"
            }
            // #2349: compared row by row. A third full map of the rows here ended 0.42.3 out of memory.
            check(if (part == null) membershipMatches(db, membership!!)
                else holds(db, "cluster_members", "anchor_uid", part.membersBefore, part.membersAfter)) {
                "Review membership was not persisted"
            }
            val rematched = if (part == null) writeMatched(db, PeopleReviewRecords.matchedRows(clusters))
                else writeMatchedDelta(db, part.matchedBefore, part.matchedAfter)
            check(hiddenPeople(db) == hiddenRows) { "Hidden people were not persisted" }
            ignoredFaces.set(db, restoredIgnored, true)
            ignoredFaces.leaveNamed(db)
            db.execSQL("UPDATE cluster_generation SET published=? WHERE singleton=1", arrayOf<Any>(
                membership?.size ?: (generation(db).published + part!!.membersAfter.size - part.membersBefore.size)))
            val homeStands = part != null && peopleHomeRevision(db) == revision && peopleFacesCurrent(db)
            bumpReviewRevision(db, revision)
            if (homeStands) changePeopleHome(db, clusters.modelVersion, part!!.facesOfPeople, part.people +
                (nameDelta.delete + nameDelta.insert).map { it.first } + hiddenDelta.delete + hiddenDelta.insert)
            else refreshPeopleHome(db, clusters.modelVersion)
            // Only a face that is that person's again is accepted as its cover.
            for ((person, uid) in restoredCovers)
                storePersonCover(db, clusters.modelVersion, person, uid)
            val chosenCovers = if (pendingUndo == null) emptyMap() else coverChoices(db)
            reconcilePersonCovers(db, clusters.modelVersion, pruneMissing = true)
            markMatchedCurrent(db)
            if (atRest) {
                // #2380: the groups that faces left or came to; the others are as they were. A face alone
                // keeps its row when it comes from a person or goes to one, so those count too.
                val moved = memberDelta.delete + memberDelta.upsert.keys
                faceSums.writeSome(db, clusters, moved.mapNotNullTo(HashSet()) { oldMembership[it] } +
                    memberDelta.upsert.values + rematched)
                faceSums.writePeople(db, clusters, part?.people)
                faceSums.markAtRest(db, clusters.modelVersion, revision + 1)
            }
            if (tally != null) {
                db.execSQL("INSERT OR IGNORE INTO people_review_tally(kind) VALUES(?)",
                    arrayOf<Any>(tally.tap.key))
                db.execSQL("""UPDATE people_review_tally SET taps=taps+1, faces=faces+?
                    WHERE kind=?""", arrayOf<Any>(tally.faces, tally.tap.key))
                // An undo takes the undone tap off its kind, never below zero.
                tally.undoes?.let { undone ->
                    db.execSQL("""UPDATE people_review_tally SET taps=MAX(taps-1,0),
                        faces=MAX(faces-?,0) WHERE kind=?""",
                        arrayOf<Any>(undone.faces, undone.tap.key))
                }
            }
            val committedGeneration = PeopleReviewRecords.generation(revision + 1)
            @Suppress("NAME_SHADOWING")
            val pendingUndo = pendingUndo?.let {
                it.copy(delta = it.delta.copy(covers = chosenCovers - coverChoices(db).keys))
            }
            persistPeopleUndo(db, epoch, committedGeneration, pendingUndo)
            invalidatePublicationSeed()
            committedGeneration
        } }
        if (committed != null) storedReview = StoredReview(clusters, committed)
        return committed
    }

    /** #2392: a state that is what the rows say at a generation, for as long as the library is at rest. */
    private class StoredReview(state: FaceClusterState, val generation: String) {
        private val state = java.lang.ref.WeakReference(state)
        fun isOf(state: FaceClusterState, generation: String) =
            this.generation == generation && this.state.get() === state
    }
    @Volatile private var storedReview: StoredReview? = null

    /** True when [table] has the rows of [after], and none for the other faces of [before]. */
    private fun holds(db: SQLiteDatabase, table: String, column: String,
                      before: Map<String, String>, after: Map<String, String>): Boolean {
        val found = HashMap<String, String>(after.size * 2)
        inParts(before.keys + after.keys) { marks, faces ->
            meteredStatements++
            db.rawQuery("SELECT face_uid,$column FROM $table WHERE face_uid IN ($marks)", faces).use { c ->
                while (c.moveToNext()) { meteredRowsRead++; found[c.getString(0)] = c.getString(1) }
            }
        }
        return found == after
    }

    /** [work] gets the marks for a list in SQL, and as many faces: at most 500 at a time. */
    private inline fun inParts(faces: Collection<String>, work: (String, Array<String>) -> Unit) {
        for (part in faces.chunked(500)) work(part.joinToString(",") { "?" }, part.toTypedArray())
    }

    /**
     * #580: the committed review taps per kind, under the active epoch. Null
     * while revoked or superseded. A kind this build does not know is left out.
     */
    fun peopleReviewTally(epoch: String): Map<ReviewTap, TapCount>? =
        authorizedEmbeddingRead(epoch, null) { db, _ ->
            val counts = LinkedHashMap<ReviewTap, TapCount>()
            db.rawQuery("SELECT kind,taps,faces FROM people_review_tally ORDER BY kind", null)
                .use { c ->
                    while (c.moveToNext()) {
                        val tap = ReviewTap.ofKey(c.getString(0)) ?: continue
                        counts[tap] = TapCount(c.getLong(1), c.getLong(2))
                    }
                }
            counts
        }

    /**
     * The current review generation alone: one cheap read, so a host can tell
     * whether its cached [peopleReview] snapshot is still current without
     * rebuilding clusters. Null while revoked, superseded or unpublished.
     */
    fun peopleReviewGeneration(epoch: String): String? =
        authorizedEmbeddingRead(epoch, null) { db, _ ->
            if (!servable(db)) null
            else PeopleReviewRecords.generation(reviewRevision(db))
        }

    private val together = PeopleTogether({ meteredStatements++ }, { meteredRowsRead++ })

    /**
     * #2548: every photo and video with two or more of the people the owner named, see [PeopleTogether]. Null while
     * People cannot say: [epoch] is not served, or `people_face` is still to be written ([peopleFacesPending]).
     * Blocking; IO only.
     */
    internal fun peopleTogether(epoch: String): List<SharedMedia>? = authorizedEmbeddingRead(epoch, null) { db, _ ->
        if (servable(db) && peopleFacesCurrent(db)) together.read(db) else null
    }

    /**
     * PEOPLE-CO-2: a bounded metadata-only projection of named published membership.
     * The epoch, model, servable publication, review generation and membership cursor
     * share one read transaction. No URI, name, vector or face UID leaves SQLite.
     *
     * Set [includeRows] false for the adapter's final cheap token revalidation.
     * Blocking; call from the host's IO worker only.
     */
    fun coOccurrenceProjection(
        epoch: String, includeRows: Boolean = true,
        maxMoments: Int = CO_OCCURRENCE_MAX_MOMENTS,
        maxMembershipRows: Int = CO_OCCURRENCE_MAX_MEMBERSHIP_ROWS
    ): CoOccurrenceStoreProjection {
        require(maxMoments > 0 && maxMembershipRows > 0) { "Co-occurrence limits must be positive" }
        fun unavailable(
            code: String, stage: String, detail: String,
            rows: Int? = null, moments: Int? = null
        ) = CoOccurrenceStoreProjection.Unavailable(
            CoOccurrenceStoreFailure(code, stage, detail, rows, moments)
        )
        try {
            validEpoch(epoch)
        } catch (error: IllegalArgumentException) {
            val trace = java.io.StringWriter().also { error.printStackTrace(java.io.PrintWriter(it)) }.toString()
            val detail = "Invalid permission epoch for People projection: ${error.message ?: "no message"}\n$trace"
            Log.w("ATLAS_CO_OCCURRENCE",
                "projection_refused code=AUTHORIZATION_EPOCH stage=store-authorization " +
                    "detail=${error.message ?: "no message"}")
            return unavailable("AUTHORIZATION_EPOCH", "store-authorization", detail)
        }
        var diagnosticRows = 0
        var diagnosticMoments = 0
        return try {
            authorizedEmbeddingRead(epoch,
                unavailable("AUTHORIZATION_EPOCH", "store-authorization",
                    "The requested permission epoch is not active in the face index store.")
            ) { db, version ->
                val publicationServable = servable(db)
                val token = CoOccurrenceStoreToken(
                    epoch, version, PeopleReviewRecords.generation(reviewRevision(db)),
                    publicationServable
                )
                when {
                    !publicationServable && includeRows -> unavailable(
                        "PUBLICATION_NOT_SERVABLE", "store-publication",
                        "The published People membership is not servable: its matched assignment generation is pending."
                    )
                    !includeRows -> CoOccurrenceStoreProjection.Available(token, emptyList())
                    else -> {
                        val rows = ArrayList<CoOccurrenceStoreMember>()
                        var memberCount = 0
                        var momentCount = 0
                        var previousMedia: String? = null
                        var previousFrame: Long? = null
                        var previousSet = false
                        var limitFailure: CoOccurrenceStoreFailure? = null
                        // Page after page in the order of the rows, and sorted here: Android reads an answer in
                        // pieces of 2 MB, and runs a query that sorts the library again for each of them.
                        for ((table, provenance) in listOf("people_confirmed" to "CONFIRMED", "people_matched" to "MATCHED")) {
                            var after = 0L
                            do {
                                var seen = 0
                                meteredStatements++
                                db.rawQuery(coOccurrencePage(table), arrayOf(version, "$after", "$CO_OCCURRENCE_PAGE")).use { c ->
                                    while (c.moveToNext()) {
                                        seen++
                                        meteredRowsRead++
                                        after = c.getLong(0)
                                        rows += CoOccurrenceStoreMember(c.getString(1), c.getString(2), c.getString(3),
                                            if (c.isNull(4)) null else c.getLong(4), provenance)
                                    }
                                }
                            } while (seen == CO_OCCURRENCE_PAGE && rows.size <= maxMembershipRows)
                        }
                        rows.sortWith(compareBy({ it.mediaKey }, { it.frameMs }, { it.personKey }))
                        for (member in rows) {
                            memberCount++
                            diagnosticRows = memberCount
                            if (memberCount > maxMembershipRows) {
                                limitFailure = CoOccurrenceStoreFailure(
                                    "MEMBERSHIP_ROW_CAP", "store-projection-cursor",
                                    "Published membership projection exceeded " +
                                        "$maxMembershipRows rows; no rows were truncated.",
                                    memberCount, momentCount
                                )
                                break
                            }
                            if (!previousSet || member.mediaKey != previousMedia || member.frameMs != previousFrame) {
                                momentCount++
                                diagnosticMoments = momentCount
                                previousMedia = member.mediaKey
                                previousFrame = member.frameMs
                                previousSet = true
                                if (momentCount > maxMoments) {
                                    limitFailure = CoOccurrenceStoreFailure(
                                        "MOMENT_CAP", "store-projection-cursor",
                                        "Published membership projection exceeded " +
                                            "$maxMoments distinct media/frame moments; no rows were truncated.",
                                        memberCount, momentCount
                                    )
                                    break
                                }
                            }
                        }
                        val refused = limitFailure
                        if (refused != null) {
                            Log.w("ATLAS_CO_OCCURRENCE",
                                "projection_refused code=${refused.code} stage=${refused.stage} " +
                                    "membership_rows=${refused.membershipRows} moments=${refused.moments} " +
                                    "detail=${refused.detail}")
                            CoOccurrenceStoreProjection.Unavailable(refused)
                        } else {
                            CoOccurrenceStoreProjection.Available(token, rows)
                        }
                    }
                }
            }
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (error: Exception) {
            val trace = java.io.StringWriter().also { error.printStackTrace(java.io.PrintWriter(it)) }.toString()
            val detail = "Authorized People projection failed: ${error.javaClass.name}: " +
                "${error.message ?: "no message"}\n$trace"
            Log.e("ATLAS_CO_OCCURRENCE",
                "projection_failed code=PROJECTION_FAILURE stage=store-projection " +
                    "detail=${error.javaClass.name}: ${error.message ?: "no message"}", error)
            unavailable("PROJECTION_FAILURE", "store-projection", detail,
                diagnosticRows, diagnosticMoments)
        }
    }


    /**
     * Source keys of the processed photos that hold a face of [person] under
     * the active epoch and model: a confirmed face, or (#580) one grouping
     * showed under the person on its own (`people_matched`, as of the last
     * publication). Ordered by key, at most [limit]. Keys only: the host
     * resolves each one against its current grant before anything is shown.
     * Empty while revoked or superseded.
     */
    fun personMedia(epoch: String, person: PersonKey,
                    limit: Int = 50_000): List<IndexedMedia> =
        servedPersonMedia(epoch, person, limit).orEmpty()

    /** [personMedia], but null while [epoch] is not the served one: "not readable" is not "no photos". */
    internal fun servedPersonMedia(epoch: String, person: PersonKey,
                                   limit: Int = 50_000): List<IndexedMedia>? {
        require(limit in 1..200_000) { "Person album limit must be 1..200000" }
        return authorizedEmbeddingRead<List<IndexedMedia>?>(epoch, null) { db, version ->
            meteredStatements++
            db.rawQuery("""SELECT media_key,revision FROM (
                    SELECT c.media_key,c.revision FROM people_confirmed p
                    JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?1
                    JOIN faces f ON f.face_uid=p.face_uid
                    JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                        AND c.revision=e.source_revision
                    WHERE p.person_key=?2
                    UNION
                    SELECT c.media_key,c.revision FROM people_matched pm
                    JOIN embeddings e ON e.face_uid=pm.face_uid AND e.model_version=?1
                    JOIN faces f ON f.face_uid=pm.face_uid
                    JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                        AND c.revision=e.source_revision
                    WHERE pm.person_key=?2)
                ORDER BY media_key LIMIT ?3""",
                arrayOf(version, person.value, limit.toString())).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        meteredRowsRead++
                        add(IndexedMedia(c.getString(0), c.getString(1)))
                    }
                }
            }
        }
    }

    /**
     * PEOPLE-FILTER-1 (#2528): which named people have a face in each processed photo or video,
     * by the same published faces as [servedPersonMedia]; hidden and ignored people are left out.
     * With [on], only the media that hold a face of that person are read. Null while [epoch] is
     * not the served one. Keys only: the host resolves each one against its current grant.
     */
    internal fun servedNamedPeople(epoch: String, on: PersonKey? = null): Map<IndexedMedia, Set<String>>? =
        authorizedEmbeddingRead<Map<IndexedMedia, Set<String>>?>(epoch, null) { db, version ->
            meteredStatements++
            // The join order is fixed: one person's page starts at their own few photos.
            fun members(table: String) = "SELECT q.person_key,c.media_key,c.revision FROM " +
                (if (on == null) "$table q CROSS JOIN faces f ON f.face_uid=q.face_uid"
                else "(SELECT own.media_key FROM people_confirmed p JOIN faces own ON own.face_uid=p.face_uid " +
                    "WHERE p.person_key=?2 UNION SELECT own.media_key FROM people_matched p " +
                    "JOIN faces own ON own.face_uid=p.face_uid WHERE p.person_key=?2) m " +
                    "CROSS JOIN faces f ON f.media_key=m.media_key CROSS JOIN $table q ON q.face_uid=f.face_uid") +
                """ JOIN people_names n ON n.person_key=q.person_key
                    JOIN embeddings e ON e.face_uid=f.face_uid AND e.model_version=?1
                    JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                        AND c.revision=e.source_revision
                    WHERE NOT EXISTS (SELECT 1 FROM people_hidden h WHERE h.person_key=q.person_key)
                        AND NOT EXISTS (SELECT 1 FROM people_ignored i WHERE i.person_key=q.person_key)"""
            val out = HashMap<IndexedMedia, MutableSet<String>>()
            // One text per person, however many photos they are on.
            val keys = HashMap<String, String>()
            db.rawQuery(members("people_confirmed") + " UNION ALL " + members("people_matched"),
                listOfNotNull(version, on?.value).toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    meteredRowsRead++
                    val person = c.getString(0)
                    out.getOrPut(IndexedMedia(c.getString(1), c.getString(2))) { HashSet(4) }
                        .add(keys.getOrPut(person) { person })
                }
            }
            out
        }

    /**
     * YEARS-1 (#586): the faces of [person] in photos, with what picks and lines up the photos of
     * "Through the years". The same published faces as [servedPersonMedia] (a "Same person?"
     * question is not one of them), without video frames, and the birth date the owner typed.
     * Null while [epoch] is not the served one. [uids]: with what [storeStoryEyes] needs to find a face again.
     */
    internal fun servedPersonYears(epoch: String, person: PersonKey, limit: Int = 200_000,
                                   uids: Boolean = false): StoredPersonYears? =
        authorizedEmbeddingRead<StoredPersonYears?>(epoch, null) { db, version ->
            meteredStatements += 2
            val born = db.rawQuery("SELECT born FROM people_birth_dates WHERE person_key=?",
                arrayOf(person.value)).use { c -> if (c.moveToFirst()) LocalDate.parse(c.getString(0)) else null }
            StoredPersonYears(born, db.rawQuery("""SELECT c.media_key,c.revision,p.confirmed,f.quality_score,
                    f.quality_below_size_floor,f.l,f.t,f.r,f.b,f.eyes,f.eyes_looks${if (uids) ",f.face_uid" else ""}
                FROM (SELECT face_uid,1 AS confirmed FROM people_confirmed WHERE person_key=?2
                    UNION ALL SELECT face_uid,0 FROM people_matched WHERE person_key=?2) p
                CROSS JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?1
                CROSS JOIN faces f ON f.face_uid=p.face_uid AND f.frame_ms IS NULL
                CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                    AND c.revision=e.source_revision
                LIMIT ?3""", arrayOf(version, person.value, limit.toString())).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        meteredRowsRead++
                        add(StoredYearsFace(IndexedMedia(c.getString(0), c.getString(1)),
                            confirmed = c.getInt(2) == 1,
                            quality = if (c.isNull(3)) null else c.getFloat(3),
                            belowSizeFloor = c.getInt(4) == 1,
                            box = IndexedFaceBox(c.getFloat(5), c.getFloat(6), c.getFloat(7), c.getFloat(8)),
                            eyes = if (c.isNull(9)) null else FaceEyes.unpacked(c.getLong(9)),
                            eyesSettled = c.getInt(10) >= EYES_LOOKS,
                            uid = if (uids) c.getString(11) else null))
                    }
                }
            })
        }

    /**
     * #2344: what a closer look said about the eyes of [face], which [servedPersonYears] read as one of
     * [person]'s. Null [eyes] leave what a scan stored. [settled]: there is nothing more to look for;
     * otherwise this was one of [EYES_LOOKS] tries.
     *
     * One short transaction that writes nothing once anything is no longer as it was read: the grant,
     * the photo, the model, the face, whose face it is, or whether the owner still wants to see them.
     * Nothing else of the face changes, so People and its covers stay as they are.
     */
    internal fun storeStoryEyes(epoch: String, person: PersonKey, face: StoredYearsFace,
                                eyes: FaceEyes?, settled: Boolean): Boolean {
        validEpoch(epoch); validMedia(face.media)
        val uid = requireNotNull(face.uid) { "This face was read without its uid" }
        return write { db ->
            val version = storedEmbedderVersion(db)
            if (currentEpoch(db) != epoch || version == null) return@write false
            meteredStatements++
            db.compileStatement("""UPDATE faces SET eyes=COALESCE(?1,eyes),
                    eyes_looks=CASE WHEN ?2=1 THEN $EYES_LOOKS ELSE COALESCE(eyes_looks,0)+1 END
                WHERE face_uid=?3 AND media_key=?4 AND frame_ms IS NULL
                AND EXISTS(SELECT 1 FROM catalog c JOIN embeddings e ON e.source_revision=c.revision
                    WHERE c.media_key=faces.media_key AND c.state='processed' AND c.revision=?5
                    AND e.face_uid=faces.face_uid AND e.model_version=?6)
                AND (EXISTS(SELECT 1 FROM people_confirmed p WHERE p.face_uid=faces.face_uid AND p.person_key=?7)
                    OR EXISTS(SELECT 1 FROM people_matched m WHERE m.face_uid=faces.face_uid AND m.person_key=?7))
                AND EXISTS(SELECT 1 FROM people_names n WHERE n.person_key=?7)
                AND NOT EXISTS(SELECT 1 FROM people_hidden h WHERE h.person_key=?7)
                AND NOT EXISTS(SELECT 1 FROM people_ignored i WHERE i.person_key=?7)""").use { update ->
                if (eyes == null) update.bindNull(1) else update.bindLong(1, eyes.packed())
                update.bindLong(2, if (settled) 1 else 0)
                listOf(uid, face.media.key, face.media.revision, version, person.value)
                    .forEachIndexed { at, value -> update.bindString(at + 3, value) }
                update.executeUpdateDelete() > 0
            }
        }
    }

    /**
     * PERF-11: bounded keyset traversal of a person's published media.
     * Unlike a large eager personMedia() read, each call materializes only
     * [pageSize] keys. The epoch, embedder, processed-source and person
     * membership gates match personMedia exactly. The continuation is the
     * last returned opaque media key (exclusive) and is never a URI grant.
     *
     * This is a store-level building block; UI paging and frame measurements
     * are separate integration work. Call from an IO worker only.
     */
    fun personMediaPage(
        epoch: String, person: PersonKey,
        afterMediaKey: String? = null, pageSize: Int = 96
    ): List<IndexedMedia> {
        require(pageSize in 1..512) { "Person page size must be 1..512" }
        require(afterMediaKey == null || (afterMediaKey.isNotBlank() &&
            afterMediaKey.length <= 1024 && '\u0000' !in afterMediaKey)) {
            "Invalid person page cursor"
        }
        return authorizedEmbeddingRead(epoch, emptyList()) { db, version ->
            meteredStatements++
            db.rawQuery("""SELECT media_key,revision FROM (
                    SELECT c.media_key,c.revision FROM people_confirmed p
                    CROSS JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?1
                    CROSS JOIN faces f ON f.face_uid=p.face_uid
                    CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                        AND c.revision=e.source_revision
                    WHERE p.person_key=?2 AND (?3='' OR c.media_key>?3)
                    UNION
                    SELECT c.media_key,c.revision FROM people_matched pm
                    CROSS JOIN embeddings e ON e.face_uid=pm.face_uid AND e.model_version=?1
                    CROSS JOIN faces f ON f.face_uid=pm.face_uid
                    CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                        AND c.revision=e.source_revision
                    WHERE pm.person_key=?2 AND (?3='' OR c.media_key>?3))
                ORDER BY media_key LIMIT ?4""",
                arrayOf(version, person.value, afterMediaKey ?: "", pageSize.toString())).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        meteredRowsRead++
                        add(IndexedMedia(c.getString(0), c.getString(1)))
                    }
                }
            }
        }
    }

    /**
     * SWAP-L1 (#1531): the published faces of [person] under [epoch], gated
     * like [peopleReview] (null while revoked, superseded or not servable),
     * without building the whole-library cluster state. Swap person needs at
     * most a few faces of one person; [peopleReview] reads every face of a
     * 263k-face library for that (132 s on the API 35 emulator, #1546
     * witness). Confirmed and auto-added faces follow the same model and
     * processed-source fences as [personMedia]. Under [servable] the
     * `people_matched` rows are current (see [servable]). Call from IO.
     */
    fun personFaces(epoch: String, person: PersonKey): StoredPersonFaces? =
        authorizedEmbeddingRead(epoch, null) { db, version ->
            if (!servable(db)) return@authorizedEmbeddingRead null
            fun uids(sql: String, args: Array<String>): List<String> {
                meteredStatements++
                return db.rawQuery(sql, args).use { c ->
                    buildList { while (c.moveToNext()) { meteredRowsRead++; add(c.getString(0)) } }
                }
            }
            val confirmed = uids("""SELECT p.face_uid FROM people_confirmed p
                JOIN embeddings e ON e.face_uid=p.face_uid AND e.model_version=?1
                JOIN faces f ON f.face_uid=p.face_uid
                JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                    AND c.revision=e.source_revision
                WHERE p.person_key=?2 ORDER BY p.face_uid""", arrayOf(version, person.value))
            val auto = uids("""SELECT pm.face_uid FROM people_matched pm
                JOIN embeddings e ON e.face_uid=pm.face_uid AND e.model_version=?1
                JOIN faces f ON f.face_uid=pm.face_uid
                JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                    AND c.revision=e.source_revision
                WHERE pm.person_key=?2
                    AND NOT EXISTS (SELECT 1 FROM people_confirmed p WHERE p.face_uid=pm.face_uid)
                ORDER BY pm.face_uid""", arrayOf(version, person.value))
            val rejected = uids("SELECT face_uid FROM people_rejected WHERE person_key=?1",
                arrayOf(person.value)).toHashSet()
            StoredPersonFaces(confirmed, auto, rejected)
        }

    /**
     * #551 person page: the processed photo or video that holds each of
     * [faces] (native face UIDs) under the active epoch and model, keyed by
     * face UID. A face whose media is not processed at the embedding's source
     * revision is left out. Keys only: the host resolves each one against its
     * current grant before anything is shown. Empty while revoked or superseded.
     */
    fun faceMedia(epoch: String, faces: Collection<String>): Map<String, IndexedMedia> =
        servedFaceMedia(epoch, faces).orEmpty()

    /** [faceMedia], but null while [epoch] is not the served one: "not readable" is not "no photos". */
    internal fun servedFaceMedia(epoch: String, faces: Collection<String>): Map<String, IndexedMedia>? {
        require(faces.size <= FaceClusterState.MAX_FACES) { "Too many faces for one person page" }
        if (faces.isEmpty()) return emptyMap()
        return authorizedEmbeddingRead<Map<String, IndexedMedia>?>(epoch, null) { db, version ->
            val out = HashMap<String, IndexedMedia>(faces.size * 2)
            for (chunk in faces.distinct().chunked(FACE_MEDIA_CHUNK)) {
                meteredStatements++
                val marks = chunk.joinToString(",") { "?" }
                db.rawQuery("""SELECT f.face_uid,c.media_key,c.revision FROM faces f
                    JOIN embeddings e ON e.face_uid=f.face_uid AND e.model_version=?
                    JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                        AND c.revision=e.source_revision
                    WHERE f.face_uid IN ($marks)""",
                    (listOf(version) + chunk).toTypedArray()).use { c ->
                    while (c.moveToNext()) {
                        meteredRowsRead++
                        out[c.getString(0)] = IndexedMedia(c.getString(1), c.getString(2))
                    }
                }
            }
            out
        }
    }

    /**
     * #2028: the faces on each of [photos] that is still at that revision, with where they are and how good
     * their picture is. Null while [epoch] is not the served one. Blocking; IO only.
     */
    internal fun servedPhotoFaces(epoch: String, photos: Collection<IndexedMedia>): Map<IndexedMedia, List<StoredPhotoFace>>? =
        authorizedEmbeddingRead<Map<IndexedMedia, List<StoredPhotoFace>>?>(epoch, null) { db, version ->
            val wanted = photos.associateBy { it.key }
            val out = HashMap<IndexedMedia, MutableList<StoredPhotoFace>>()
            for (chunk in wanted.keys.chunked(FACE_MEDIA_CHUNK)) {
                meteredStatements++
                db.rawQuery("""SELECT c.media_key,c.revision,f.l,f.t,f.r,f.b,f.quality_score FROM catalog c
                    CROSS JOIN faces f ON f.media_key=c.media_key AND f.frame_ms IS NULL
                    CROSS JOIN embeddings e ON e.face_uid=f.face_uid AND e.model_version=?
                        AND e.source_revision=c.revision
                    WHERE c.state='processed' AND c.media_key IN (${chunk.joinToString(",") { "?" }})""",
                    (listOf(version) + chunk).toTypedArray()).use { c ->
                    while (c.moveToNext()) {
                        meteredRowsRead++
                        val photo = wanted.getValue(c.getString(0))
                        if (photo.revision != c.getString(1)) continue
                        out.getOrPut(photo) { ArrayList() }.add(StoredPhotoFace(
                            IndexedFaceBox(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5)),
                            if (c.isNull(6)) null else c.getFloat(6)))
                    }
                }
            }
            out
        }

    /** Search needs only a count. Keep the epoch, revision and model check in one read. */
    internal fun embeddingCount(epoch: String, key: String, revision: String): Int {
        validEpoch(epoch)
        return readableDatabase.rawQuery("""SELECT COUNT(*) FROM control p
            JOIN catalog c ON c.media_key=? AND c.revision=? AND c.state='processed'
            JOIN faces f ON f.media_key=c.media_key
            JOIN embeddings e ON e.face_uid=f.face_uid AND e.source_revision=c.revision
                AND e.model_version=p.embedder_version
            WHERE p.singleton=1 AND p.active_epoch=?""", arrayOf(key, revision, epoch)).use { c ->
            check(c.moveToFirst())
            c.getInt(0)
        }
    }

    /** Return only vectors matching a processed media revision and active model. */
    fun embeddingRecords(epoch: String, key: String): List<IndexedFaceEmbedding> =
        authorizedEmbeddingRead(epoch, emptyList()) { db, version ->
            db.rawQuery("""SELECT e.face_uid,e.source_revision,e.model_version,e.vector
                FROM embeddings e
                JOIN faces f ON f.face_uid=e.face_uid
                JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                    AND c.revision=e.source_revision
                JOIN control p ON p.singleton=1 AND p.active_epoch=?
                    AND p.embedder_version=e.model_version
                WHERE f.media_key=? AND e.model_version=? ORDER BY f.ordinal""",
                arrayOf(epoch, key, version)
            ).use { c ->
                buildList {
                    while (c.moveToNext()) add(IndexedFaceEmbedding(
                        c.getString(0), c.getString(1), c.getString(2),
                        FaceEmbeddingVectorCodec.decode(c.getBlob(3))))
                }
            }
        }

    /**
     * VS-F1 (#468), #64: read the current model's corpus in bounded keyset
     * pages inside ONE epoch-gated transaction ([authorizedEmbeddingRead]).
     * The count and every page see the same SQLite snapshot: a revoked grant,
     * replaced model, edited source or changed review cannot mix generations.
     *
     * Only processed, exact-revision faces other than NOT_A_FACE are present.
     * Cluster anchors are suppressed during partial publication. The packed
     * corpus is the only retained vector representation; no result-set-sized
     * cursor window or collection of decoded FloatArrays is materialised.
     */
    fun faceSearchCorpus(epoch: String): FaceSearchCorpus? =
        authorizedEmbeddingRead(epoch, null) { db, version ->
            val published = clusterGenerationClean(db)
            val facts = reviewFacts(db)
            meteredStatements++
            // Count just the eligible keys (not vectors), to allocate the
            // packed arrays once instead of doubling and then copying them.
            val expected = db.rawQuery("""SELECT COUNT(*) FROM embeddings e
                JOIN faces f ON f.face_uid=e.face_uid
                JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                    AND c.revision=e.source_revision
                LEFT JOIN face_reviews r ON r.media_key=f.media_key AND r.ordinal=f.ordinal
                WHERE e.model_version=? AND (r.decision IS NULL OR r.decision<>'NOT_A_FACE')""",
                arrayOf(version)).use { c ->
                check(c.moveToFirst()) { "Missing corpus count" }
                c.getInt(0)
            }
            require(expected <= FaceSearchCorpus.MAX_FACES) { "Face search corpus limit reached" }
            val builder = FaceSearchCorpus.Builder(version, expected)
            val pageSize = 256
            var afterFaceUid = ""
            var loaded = 0
            do {
                var pageRows = 0
                meteredStatements++
                db.rawQuery("""SELECT e.face_uid,e.vector,c.media_key,c.revision,
                        f.l,f.t,f.r,f.b,m.anchor_uid,f.frame_ms
                    FROM embeddings e
                    JOIN faces f ON f.face_uid=e.face_uid
                    JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                        AND c.revision=e.source_revision
                    LEFT JOIN cluster_members m ON m.face_uid=e.face_uid
                    LEFT JOIN face_reviews r ON r.media_key=f.media_key AND r.ordinal=f.ordinal
                    WHERE e.face_uid>? AND e.model_version=?
                        AND (r.decision IS NULL OR r.decision<>'NOT_A_FACE')
                    ORDER BY e.face_uid LIMIT ?""",
                    arrayOf(afterFaceUid, version, pageSize.toString())).use { c ->
                    while (c.moveToNext()) {
                        meteredRowsRead++
                        val uid = c.getString(0)
                        builder.add(NativeFaceObservationId(uid),
                            IndexedMedia(c.getString(2), c.getString(3)),
                            IndexedFaceBox(c.getFloat(4), c.getFloat(5), c.getFloat(6), c.getFloat(7)),
                            if (!published || c.isNull(8)) null
                                else NativeFaceObservationId(c.getString(8)),
                            FaceEmbeddingVectorCodec.decode(c.getBlob(1)),
                            if (c.isNull(9)) null else c.getLong(9))
                        afterFaceUid = uid
                        pageRows++
                        loaded++
                    }
                }
            } while (pageRows == pageSize)
            check(loaded == expected) { "Corpus changed during snapshot read" }
            builder.build(facts, published)
        }

    /**
     * #571 "Same person?" inputs for the current review generation: every
     * published unknown-cluster member and every confirmed face that is
     * present, processed, of the current model and not reviewed NOT_A_FACE,
     * with its vector, plus the review facts. Null while revoked, superseded
     * or not servable, like [peopleHome].
     *
     * Cheap on purpose: it drives from `cluster_members` and
     * `people_confirmed` (pinned with CROSS JOIN, see [PEOPLE_HOME_SELECT]),
     * never scans faces that are in neither, and never restores or rebuilds
     * cluster state; `PersonMatchSuggester` does the arithmetic off this read.
     */
    fun personMatchInputs(epoch: String): PersonMatchInputs? =
        authorizedEmbeddingRead(epoch, null) { db, version ->
            if (!servable(db)) return@authorizedEmbeddingRead null
            val builder = PersonMatchInputs.Builder(
                PeopleReviewRecords.generation(reviewRevision(db)), version, reviewFacts(db))
            meteredStatements++
            db.rawQuery(PERSON_MATCH_SELECT, arrayOf(version, version)).use { c ->
                while (c.moveToNext()) {
                    meteredRowsRead++
                    builder.add(NativeFaceObservationId(c.getString(0)),
                        FaceEmbeddingVectorCodec.decode(c.getBlob(1)),
                        if (c.isNull(2)) null else NativeFaceObservationId(c.getString(2)),
                        if (c.isNull(3)) null else PersonKey(c.getString(3)))
                }
            }
            builder.build()
        }

    /** Revoked/stale worker may release only its OWN token without spending retry. */
    fun release(lease: IndexedFaceLease): Boolean = write { db ->
        if (!matches(db,lease)) return@write false
        db.execSQL("""UPDATE catalog SET state='queued', attempts=MAX(0,attempts-1),
            lease=NULL,lease_epoch=NULL,lease_deadline=NULL WHERE media_key=?""",
            arrayOf(lease.media.key))
        true
    }

    /** A bad decoder/detector consumes up to three retries, never marks processed. */
    fun fail(lease: IndexedFaceLease): Boolean = write { db ->
        if (currentEpoch(db)!=lease.permissionEpoch || !matches(db,lease))
            return@write false
        db.execSQL("""UPDATE catalog SET state=
            CASE WHEN attempts>=3 THEN 'failed' ELSE 'queued' END,
            lease=NULL,lease_epoch=NULL,lease_deadline=NULL WHERE media_key=?""",
            arrayOf(lease.media.key))
        true
    }

    /**
     * VS-V1b: a typed, terminal skip (corrupt or DRM video, no decodable
     * keyframe). Unlike [fail] it spends every retry at once and records why;
     * only a new source revision or model (commitSnapshot) queues it again.
     * Same exact epoch + lease rule as [complete]; never marks it processed.
     */
    fun skip(lease: IndexedFaceLease, reason: String): Boolean {
        require(reason.matches(SKIP_REASON)) { "Invalid skip reason" }
        return write { db ->
            if (currentEpoch(db) != lease.permissionEpoch || !matches(db, lease))
                return@write false
            db.execSQL("""UPDATE catalog SET state='failed', attempts=MAX(attempts,3),
                skip_reason=?, lease=NULL, lease_epoch=NULL, lease_deadline=NULL
                WHERE media_key=?""", arrayOf(reason, lease.media.key))
            val recorded = db.rawQuery("""SELECT 1 FROM catalog WHERE media_key=?
                AND revision=? AND state='failed' AND skip_reason=? AND lease IS NULL""",
                arrayOf(lease.media.key, lease.media.revision, reason)).use { it.moveToFirst() }
            check(recorded) { "Face source skip was not persisted" }
            true
        }
    }

    /** Typed skip reason of [key] under the active [epoch]; null for none or a stale epoch. */
    fun skipReason(epoch: String, key: String): String? {
        validEpoch(epoch)
        return readableDatabase.rawQuery("""SELECT m.skip_reason FROM catalog m
            JOIN control c ON c.singleton=1 AND c.active_epoch=?
            WHERE m.media_key=?""", arrayOf(epoch, key)).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
    }

    /** Scope gate and aggregate counts execute as ONE SQLite read statement. */
    fun progress(epoch: String): IndexedFaceProgress? {
        validEpoch(epoch)
        return faceCounts.read(readableDatabase, epoch)?.run {
            IndexedFaceProgress(queued, running, processed, failed, faces)
        }
    }

    /**
     * How many faces wait in Unknown, without those that were answered already or ignored. An old epoch returns null,
     * never a cached or stale person's count. [IndexedFaceProgress.observations] remains the raw total.
     */
    fun reviewCounts(epoch: String): IndexedFaceReviewCounts? {
        validEpoch(epoch)
        val db = readableDatabase
        val leftOut = ignoredFaces.unanswered(db)
        return faceCounts.read(db, epoch)?.run {
            IndexedFaceReviewCounts(shown, maxOf(0, shown - later - rejected - leftOut), later, rejected)
        }
    }

    /**
     * Read a bounded, deterministic page of *unreviewed* native detections.
     * Source authorization is checked by JOINing active_epoch in the very
     * same SELECT; the UI must additionally discard old pages immediately on
     * real Android grant loss and call invalidatePermissionScope().
     *
     * Ordinal is solely a stable keyset page position. Save LATER/NOT_A_FACE
     * against the opaque nativeFaceUid with reviewObservation(), never against
     * a possibly reused ordinal or a confirmed imported identity.
     *
     * A new snapshot owns a fresh one-time epoch. A cursor from a prior epoch
     * cannot silently skip records in the newly authorized review inbox.
     */
    /**
     * The read model exposes BOTH parts of P's FaceMediaKey. The hashed key
     * alone is insufficient to locate the exact authorized source revision.
     * P's FaceAuthorizedMediaDirectory must recheck the current Android grant,
     * provider snapshot, and full key+revision before yielding any URI.
     */
    fun pendingFaceReviewPage(
        epoch: String,
        after: IndexedFacePageCursor? = null,
        limit: Int = 64
    ): List<IndexedPendingFaceReview> {
        validEpoch(epoch)
        require(limit in 1..128) { "Unknown-face page limit must be 1..128" }
        require(after == null || (after.permissionEpoch == epoch &&
            after.mediaKey.isNotBlank() && after.mediaKey.length <= 1024 &&
            '\u0000' !in after.mediaKey && after.ordinal >= 0)) {
            "Stale or invalid native-face page cursor"
        }
        val startKey = after?.mediaKey ?: ""
        val startOrdinal = after?.ordinal ?: -1
        return readableDatabase.rawQuery(
            """SELECT f.media_key,m.revision,m.detector_version,f.ordinal,f.face_uid,f.l,f.t,f.r,f.b,
                    f.frame_ms
                FROM faces f
                JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
                JOIN control c ON c.singleton=1 AND c.active_epoch=?
                LEFT JOIN face_reviews r ON r.media_key=f.media_key AND r.ordinal=f.ordinal
                WHERE r.decision IS NULL AND f.face_uid NOT IN (${IgnoredFaces.LEFT_OUT}) AND
                    (f.media_key,f.ordinal)>(?,?)
                ORDER BY f.media_key,f.ordinal LIMIT ?""",
            arrayOf(epoch, startKey, startOrdinal.toString(), limit.toString())
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val key = c.getString(0)
                    val media = IndexedMedia(key,c.getString(1))
                    val detectorVersion = c.getString(2)
                    val cursor = IndexedFacePageCursor(epoch,key,c.getInt(3))
                    val observation = IndexedFaceObservation(c.getString(4),
                        IndexedFaceBox(c.getFloat(5),c.getFloat(6),c.getFloat(7),c.getFloat(8)),
                        if (c.isNull(9)) null else c.getLong(9))
                    add(IndexedPendingFaceReview(cursor,media,observation,detectorVersion))
                }
            }
        }
    }

    /** Never return boxes from an old permission epoch or unprocessed source. */
    fun observationRecords(epoch: String, key: String): List<IndexedFaceObservation> {
        validEpoch(epoch)
        return readableDatabase.rawQuery("""SELECT f.face_uid,f.l,f.t,f.r,f.b,f.frame_ms,f.quality_score,
                    f.quality_version,f.quality_below_size_floor FROM faces f
            JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
            JOIN control c ON c.singleton=1 AND c.active_epoch=?
            WHERE f.media_key=? ORDER BY f.ordinal""", arrayOf(epoch,key)).use { c ->
                buildList { while (c.moveToNext())
                    add(IndexedFaceObservation(c.getString(0), IndexedFaceBox(
                        c.getFloat(1),c.getFloat(2),c.getFloat(3),c.getFloat(4)),
                        if (c.isNull(5)) null else c.getLong(5),
                        if (c.isNull(6) || c.isNull(7)) null else FaceQuality(
                            c.getFloat(6), c.getInt(7), !c.isNull(8) && c.getInt(8) != 0))) }
        }
    }

    /** Grant-scoped, nullable quality read. A legacy observation has no score. */
    fun qualityRecords(epoch: String, key: String): List<FaceQuality?> =
        observationRecords(epoch, key).map { it.quality }

    /** Compatibility projection for the earlier P box-only index contract. */
    fun observations(epoch: String, key: String): List<IndexedFaceBox> =
        observationRecords(epoch, key).map { it.box }

    /**
     * Read-only: where one observation sits, for a review face crop (#438).
     * Only a face of a processed source under the active [epoch]; the caller
     * must still resolve [IndexedFaceLocation.media] through the live grant
     * (key AND revision) before reading any pixels. Null for an unknown UID,
     * a stale epoch or a source that is not processed at its current revision.
     */
    fun faceLocation(epoch: String, nativeFaceUid: String): IndexedFaceLocation? {
        validEpoch(epoch)
        if (!nativeFaceUid.matches(FACE_UID)) return null
        return readableDatabase.rawQuery("""SELECT f.media_key,m.revision,f.l,f.t,f.r,f.b,f.frame_ms
            FROM faces f
            JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
            JOIN control c ON c.singleton=1 AND c.active_epoch=?
            WHERE f.face_uid=?""", arrayOf(epoch, nativeFaceUid)).use { c ->
                if (!c.moveToFirst()) null
                else IndexedFaceLocation(IndexedMedia(c.getString(0), c.getString(1)),
                    IndexedFaceBox(c.getFloat(2), c.getFloat(3), c.getFloat(4), c.getFloat(5)),
                    if (c.isNull(6)) null else c.getLong(6))
        }
    }

    /** [faceLocation] of each of [faces] that is on a photo and that the owner did not call "not a face", in few reads. */
    internal fun photoFaceLocations(epoch: String, faces: List<String>): Map<String, IndexedFaceLocation> {
        validEpoch(epoch)
        val at = HashMap<String, IndexedFaceLocation>(faces.size * 2)
        for (part in faces.filter { it.matches(FACE_UID) }.chunked(FACE_MEDIA_CHUNK)) {
            meteredStatements++
            readableDatabase.rawQuery("""SELECT f.face_uid,f.media_key,m.revision,f.l,f.t,f.r,f.b FROM faces f
                JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
                JOIN control c ON c.singleton=1 AND c.active_epoch=?
                WHERE f.face_uid IN (${part.joinToString(",") { "?" }}) AND f.frame_ms IS NULL AND NOT EXISTS(
                    SELECT 1 FROM face_reviews r WHERE r.media_key=f.media_key AND r.ordinal=f.ordinal
                        AND r.decision='NOT_A_FACE')""", arrayOf(epoch, *part.toTypedArray())).use { c ->
                while (c.moveToNext()) {
                    meteredRowsRead++
                    at[c.getString(0)] = IndexedFaceLocation(IndexedMedia(c.getString(1), c.getString(2)),
                        IndexedFaceBox(c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6)))
                }
            }
        }
        return at
    }

    /**
     * #170: what is known of [faces] for choosing which of them to show, without their vectors. Leaves
     * out a face marked "not a face", one that is gone, and everything once [epoch] is not the active
     * one. One short read per part, so a scan that writes meanwhile never waits for this.
     */
    fun faceShots(epoch: String, faces: List<NativeFaceObservationId>): List<FaceShot> {
        validEpoch(epoch)
        val shots = ArrayList<FaceShot>(faces.size)
        for (part in faces.chunked(HIDDEN_KEY_CHUNK)) readableDatabase.rawQuery(
            """SELECT f.face_uid,f.media_key,m.taken_ms,f.frame_ms,f.quality_score,f.quality_version,
                f.quality_below_size_floor FROM faces f
            JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
            JOIN control c ON c.singleton=1 AND c.active_epoch=?
            WHERE f.face_uid IN (${part.joinToString(",") { "?" }}) AND NOT EXISTS(
                SELECT 1 FROM face_reviews r WHERE r.media_key=f.media_key AND r.ordinal=f.ordinal
                    AND r.decision='NOT_A_FACE')""",
            arrayOf(epoch, *part.map { it.localHex }.toTypedArray())).use { c ->
            while (c.moveToNext()) shots += FaceShot(
                NativeFaceObservationId(c.getString(0)), c.getString(1),
                if (c.isNull(2)) null else c.getLong(2), if (c.isNull(3)) null else c.getLong(3),
                if (c.isNull(4)) null else c.getFloat(4), if (c.isNull(5)) null else c.getInt(5),
                if (c.isNull(6)) null else c.getInt(6) != 0)
        }
        return shots
    }

    /** #170: the current model's vectors of a few [faces]; nothing once [epoch] is not the active one. */
    fun faceVectors(epoch: String, faces: List<NativeFaceObservationId>): Map<NativeFaceObservationId, FloatArray> {
        validEpoch(epoch)
        require(faces.size <= HIDDEN_KEY_CHUNK) { "Too many vectors at once" }
        if (faces.isEmpty()) return emptyMap()
        return readableDatabase.rawQuery("""SELECT e.face_uid,e.vector FROM embeddings e
            JOIN control c ON c.singleton=1 AND c.active_epoch=? AND c.embedder_version=e.model_version
            WHERE e.face_uid IN (${faces.joinToString(",") { "?" }})""",
            arrayOf(epoch, *faces.map { it.localHex }.toTypedArray())).use { c ->
            buildMap { while (c.moveToNext())
                put(NativeFaceObservationId(c.getString(0)), FaceEmbeddingVectorCodec.decode(c.getBlob(1))) }
        }
    }

    /** #170: up to [most] faces of the published unnamed group [anchor], in the order of their random ids. */
    fun groupFaces(epoch: String, anchor: NativeFaceObservationId, most: Int): List<NativeFaceObservationId> {
        validEpoch(epoch)
        return readableDatabase.rawQuery("""SELECT m.face_uid FROM cluster_members m
            JOIN control c ON c.singleton=1 AND c.active_epoch=?
            WHERE m.anchor_uid=? ORDER BY m.face_uid LIMIT $most""", arrayOf(epoch, anchor.localHex)).use { c ->
            buildList { while (c.moveToNext()) add(NativeFaceObservationId(c.getString(0))) }
        }
    }

    /** #170: whether [face] is still in the published unnamed group [anchor]. */
    fun inGroup(epoch: String, face: NativeFaceObservationId, anchor: NativeFaceObservationId): Boolean {
        validEpoch(epoch)
        return readableDatabase.rawQuery("""SELECT 1 FROM cluster_members m
            JOIN control c ON c.singleton=1 AND c.active_epoch=?
            WHERE m.face_uid=? AND m.anchor_uid=?""", arrayOf(epoch, face.localHex, anchor.localHex))
            .use { it.moveToFirst() }
    }

    /** Undo must prove that a previously persisted decision is really gone. */
    private fun clearReview(db: SQLiteDatabase, key: String, ordinal: Int): Boolean {
        val args = arrayOf(key, ordinal.toString())
        db.delete("face_reviews", "media_key=? AND ordinal=?", args)
        // RAISE(IGNORE) on a BEFORE DELETE trigger returns 0 rather than
        // throwing. A formerly saved LATER/NOT_A_FACE must not appear undone
        // while the row actually persists. Missing already-clear rows are
        // naturally idempotent.
        return db.rawQuery("""SELECT 1 FROM face_reviews
            WHERE media_key=? AND ordinal=? LIMIT 1""", args
        ).use { !it.moveToFirst() }
    }

    /**
     * UI-facing review must name the actual native observation UUID, never
     * trust a bare ordinal reused after a detector/source revision change.
     */
    fun reviewObservation(epoch: String, nativeFaceUid: String, decision: String): Boolean {
        validEpoch(epoch)
        require(nativeFaceUid.matches(Regex("[0-9a-f]{32}")))
        require(decision in listOf("UNREVIEWED", "LATER", "NOT_A_FACE"))
        return write { db ->
            val target = db.rawQuery("""SELECT f.media_key,f.ordinal FROM faces f
                JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
                JOIN control c ON c.singleton=1 AND c.active_epoch=?
                WHERE f.face_uid=?""", arrayOf(epoch, nativeFaceUid)).use { c ->
                    if (c.moveToFirst()) c.getString(0) to c.getInt(1) else null
                } ?: return@write false
            if (decision == "UNREVIEWED") {
                if (!clearReview(db,target.first,target.second)) return@write false
            } else {
                val inserted = db.insertWithOnConflict("face_reviews", null, ContentValues().apply {
                    put("media_key", target.first)
                    put("ordinal", target.second)
                    put("decision", decision)
                }, SQLiteDatabase.CONFLICT_REPLACE)
                if (inserted == -1L) return@write false
            }
            refreshCoversOf(db, nativeFaceUid)
            true
        }
    }

    /** Permission gate and observation-ID match occur in the SAME SQLite query. */
    fun reviewObservationState(epoch: String, nativeFaceUid: String): String? {
        validEpoch(epoch)
        require(nativeFaceUid.matches(Regex("[0-9a-f]{32}")))
        return readableDatabase.rawQuery("""SELECT COALESCE(r.decision,'UNREVIEWED')
            FROM faces f
            JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
            JOIN control c ON c.singleton=1 AND c.active_epoch=?
            LEFT JOIN face_reviews r ON r.media_key=f.media_key AND r.ordinal=f.ordinal
            WHERE f.face_uid=?""", arrayOf(epoch, nativeFaceUid)).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
    }

    /** Only unknown-face review; NEVER cross-image identity inference. */
    fun review(epoch: String, key: String, ordinal: Int, decision: String): Boolean {
        validEpoch(epoch)
        require(decision in listOf("UNREVIEWED","LATER","NOT_A_FACE"))
        return write { db ->
            if (currentEpoch(db)!=epoch) return@write false
            val isPresent = db.rawQuery("""SELECT 1 FROM faces f
                JOIN catalog m ON m.media_key=f.media_key AND m.state='processed'
                WHERE f.media_key=? AND f.ordinal=?""",
                arrayOf(key,ordinal.toString())).use { it.moveToFirst() }
            if (!isPresent) return@write false
            if (decision=="UNREVIEWED") {
                if (!clearReview(db,key,ordinal)) return@write false
            } else {
                val inserted = db.insertWithOnConflict("face_reviews",null,ContentValues().apply {
                    put("media_key",key);put("ordinal",ordinal);put("decision",decision)
                },SQLiteDatabase.CONFLICT_REPLACE)
                if (inserted == -1L) return@write false
            }
            db.rawQuery("SELECT face_uid FROM faces WHERE media_key=? AND ordinal=?",
                arrayOf(key, ordinal.toString())).use { if (it.moveToFirst()) it.getString(0) else null }
                ?.let { refreshCoversOf(db, it) }
            true
        }
    }

    fun reviewState(epoch: String, key: String, ordinal: Int): String? {
        validEpoch(epoch)
        return readableDatabase.rawQuery("""SELECT COALESCE(r.decision,'UNREVIEWED')
            FROM control p
            JOIN faces f ON p.singleton=1 AND p.active_epoch=?
            JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
            LEFT JOIN face_reviews r ON r.media_key=f.media_key AND r.ordinal=f.ordinal
            WHERE f.media_key=? AND f.ordinal=?""",
            arrayOf(epoch,key,ordinal.toString())).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
    }

    /**
     * #553, read-only and cheap: the faces of ONE photo ([key] at [revision])
     * with their confirmed or matched (#580) person and name, or published
     * unknown cluster, in
     * one epoch-gated transaction. It walks the faces primary key of that
     * photo only (a handful of rows, plus a primary-key lookup each); it
     * never triggers a scan or builds cluster state. Photos only (no video
     * keyframes); faces reviewed NOT_A_FACE are left out. Empty while revoked,
     * superseded, at another revision or not yet processed.
     */
    fun photoFaces(
        epoch: String, key: String, revision: String,
        /** #1802: a video's faces are stored per keyframe (frame_ms set). */
        includeVideoFrames: Boolean = false
    ): List<IndexedPhotoFace> = servedPhotoFaces(epoch, key, revision, includeVideoFrames).orEmpty()

    /** [photoFaces], but null while [epoch] is not the served one: "not readable" is not "no faces". */
    internal fun servedPhotoFaces(
        epoch: String, key: String, revision: String, includeVideoFrames: Boolean = false
    ): List<IndexedPhotoFace>? =
        authorizedEmbeddingRead<List<IndexedPhotoFace>?>(epoch, null) { db, version ->
            val published = clusterGenerationClean(db)
            db.rawQuery("""SELECT f.face_uid,f.l,f.t,f.r,f.b,m.anchor_uid,p.person_key,n.name,
                    pm.person_key,mn.name
                FROM faces f
                JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
                    AND c.revision=?
                JOIN embeddings e ON e.face_uid=f.face_uid AND e.model_version=?
                    AND e.source_revision=c.revision
                LEFT JOIN cluster_members m ON m.face_uid=f.face_uid
                LEFT JOIN people_confirmed p ON p.face_uid=f.face_uid
                LEFT JOIN people_names n ON n.person_key=p.person_key
                LEFT JOIN people_matched pm ON pm.face_uid=f.face_uid
                LEFT JOIN people_names mn ON mn.person_key=pm.person_key
                LEFT JOIN face_reviews r ON r.media_key=f.media_key AND r.ordinal=f.ordinal
                WHERE f.media_key=? AND (f.frame_ms IS NULL OR ?='1')
                    AND (r.decision IS NULL OR r.decision<>'NOT_A_FACE')
                ORDER BY f.ordinal""", arrayOf(revision, version, key,
                    if (includeVideoFrames) "1" else "0")).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        // #580: a face grouping showed under a named person on
                        // its own reads as that person, from the last
                        // publication (kept with its membership row, so it
                        // never outlives it); a confirmed person wins.
                        val matched = c.isNull(6) && !c.isNull(8)
                        add(IndexedPhotoFace(
                            c.getString(0),
                            IndexedFaceBox(c.getFloat(1), c.getFloat(2), c.getFloat(3), c.getFloat(4)),
                            if (!published || matched || c.isNull(5)) null else c.getString(5),
                            if (matched) c.getString(8) else if (c.isNull(6)) null else c.getString(6),
                            if (matched) { if (c.isNull(9)) null else c.getString(9) }
                            else if (c.isNull(7)) null else c.getString(7)))
                    }
                }
            }
        }

    /**
     * #1802: whether the face scan has looked at this medium at [revision]
     * (processed or failed). False while it is queued, running or not in the
     * catalogue yet, so Details can say "People not checked yet" instead of
     * showing nothing. Null when the scope is not readable.
     */
    fun mediaChecked(epoch: String, key: String, revision: String): Boolean? =
        authorizedEmbeddingRead<Boolean?>(epoch, null) { db, _ ->
            db.rawQuery("""SELECT 1 FROM catalog WHERE media_key=? AND revision=?
                AND state IN ('processed','failed') LIMIT 1""", arrayOf(key, revision))
                .use { it.moveToFirst() }
        }
}
