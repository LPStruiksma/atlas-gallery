package nl.atlas.gallery.featurepersistence

import android.database.sqlite.SQLiteDatabase
import nl.atlas.gallery.featurepeople.cluster.IgnoredGroupMarks

/**
 * #2343: the faces that were ignored with their group, a group without a name. [IgnoredGroupMarks] says
 * which groups are ignored by them. Only called inside a transaction of [FaceIndexStore].
 *
 * One row per face, by what does not change when it is read again: its photo, its place there and the moment
 * of a video. No picture and no numbers of the face. The id of a face is another one after every scan, so
 * [found] looks the faces of a photo up again when it has been read, also by another model.
 *
 * Additive and created on open, as `people_ignored`: an older app leaves it alone and shows every group.
 */
internal class IgnoredFaces(private val statement: () -> Unit, private val row: () -> Unit) {

    fun create(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_ignored_face(
            media_key TEXT NOT NULL, revision TEXT NOT NULL, ordinal INTEGER NOT NULL,
            l REAL NOT NULL, t REAL NOT NULL, r REAL NOT NULL, b REAL NOT NULL, frame_ms INTEGER,
            PRIMARY KEY(media_key,ordinal))""")
        // Has its one row while the faces that were there before are read or grouped anew: see [settle].
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_ignored_anew(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1))""")
    }

    private fun any(db: SQLiteDatabase, sql: String, vararg args: String): Boolean {
        statement()
        return db.rawQuery(sql, args).use { it.moveToFirst() }
    }

    fun isEmpty(db: SQLiteDatabase): Boolean = !any(db, "SELECT 1 FROM people_ignored_face LIMIT 1")

    private fun texts(db: SQLiteDatabase, sql: String, vararg args: String): List<String> {
        statement()
        return db.rawQuery(sql, args).use { c ->
            buildList { while (c.moveToNext()) { row(); add(c.getString(0)) } }
        }
    }

    /** The ignored faces that are in the index now. */
    fun faces(db: SQLiteDatabase): List<String> = texts(db, "SELECT f.face_uid FROM $FACES")

    /** The anchors of the ignored groups. */
    fun groups(db: SQLiteDatabase): Set<String> = texts(db, GROUPS).toHashSet()

    /** How many of the faces nobody is asked about ([LEFT_OUT]) have no answer. */
    fun unanswered(db: SQLiteDatabase): Int {
        if (isEmpty(db)) return 0
        statement()
        return db.compileStatement("""SELECT COUNT(*) FROM ($LEFT_OUT) o CROSS JOIN faces f ON f.face_uid=o.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed' WHERE NOT EXISTS(
                SELECT 1 FROM face_reviews r WHERE r.media_key=f.media_key AND r.ordinal=f.ordinal)""")
            .use { it.simpleQueryForLong() }.toInt()
    }

    /** In how many photos and videos each ignored group is, by its anchor. What is in [hidden] does not count. */
    fun media(db: SQLiteDatabase, model: String, hidden: Set<String>): Map<String, IgnoredGroupMedia> {
        statement()
        return db.rawQuery(MEDIA, arrayOf(model)).use { c ->
            val out = HashMap<String, IgnoredGroupMedia>()
            while (c.moveToNext()) {
                row()
                if (c.getString(1) in hidden) continue
                val video = c.getInt(2)
                out.merge(c.getString(0), IgnoredGroupMedia(1 - video, video)) { a, b ->
                    IgnoredGroupMedia(a.photos + b.photos, a.videos + b.videos)
                }
            }
            out
        }
    }

    /** Ignores [faces], which are in the index, or no longer does. */
    fun set(db: SQLiteDatabase, faces: Collection<String>, ignored: Boolean) {
        for (face in faces) {
            statement()
            db.execSQL(if (ignored) """INSERT OR REPLACE INTO people_ignored_face
                    SELECT f.media_key,c.revision,f.ordinal,f.l,f.t,f.r,f.b,f.frame_ms
                    FROM faces f JOIN catalog c ON c.media_key=f.media_key WHERE f.face_uid=?"""
                else """DELETE FROM people_ignored_face WHERE (media_key,ordinal) IN
                    (SELECT media_key,ordinal FROM faces WHERE face_uid=?)""", arrayOf(face))
        }
    }

    /** A face of somebody with a name is not ignored. */
    fun leaveNamed(db: SQLiteDatabase) {
        if (isEmpty(db)) return
        statement()
        db.execSQL(LEAVE_NAMED)
    }

    private class Place(val ordinal: Int, val l: Double, val t: Double, val r: Double, val b: Double, val frameMs: Long?) {
        /** The part two boxes share of what they cover together; 0 at another moment of a video. */
        fun shares(other: Place): Double {
            if (frameMs != other.frameMs) return 0.0
            val both = maxOf(0.0, minOf(r, other.r) - maxOf(l, other.l)) * maxOf(0.0, minOf(b, other.b) - maxOf(t, other.t))
            return both / ((r - l) * (b - t) + (other.r - other.l) * (other.b - other.t) - both)
        }
    }

    private fun places(db: SQLiteDatabase, table: String, media: String): List<Place> {
        statement()
        return db.rawQuery("SELECT ordinal,l,t,r,b,frame_ms FROM $table WHERE media_key=? ORDER BY ordinal",
            arrayOf(media)).use { c ->
            buildList {
                while (c.moveToNext()) {
                    row()
                    add(Place(c.getInt(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getDouble(4),
                        if (c.isNull(5)) null else c.getLong(5)))
                }
            }
        }
    }

    /**
     * The faces of the photo [media] were read again. The ones at the places of its ignored faces are those
     * faces, whatever they are called now; a place with no face any more is let go.
     */
    fun found(db: SQLiteDatabase, media: IndexedMedia) {
        val before = places(db, "people_ignored_face", media.key)
        if (before.isEmpty()) return
        val now = places(db, "faces", media.key)
        val same = before.flatMap { old -> now.map { Triple(old, it, old.shares(it)) } }
            .filter { it.third >= SAME_PLACE }.sortedByDescending { it.third }
        val matched = HashSet<Int>()
        val again = LinkedHashSet<Int>()
        for ((old, face) in same) {
            if (old.ordinal !in matched && face.ordinal !in again) { matched += old.ordinal; again += face.ordinal }
        }
        statement()
        db.delete("people_ignored_face", "media_key=?", arrayOf(media.key))
        for (ordinal in again) {
            statement()
            db.execSQL("""INSERT INTO people_ignored_face SELECT f.media_key,?,f.ordinal,f.l,f.t,f.r,f.b,f.frame_ms
                FROM faces f WHERE f.media_key=? AND f.ordinal=?""",
                arrayOf<Any>(media.revision, media.key, ordinal))
        }
    }

    /** Every face is about to be read or grouped again. */
    fun groupedAnew(db: SQLiteDatabase) {
        if (isEmpty(db)) return
        statement()
        db.execSQL("INSERT OR IGNORE INTO people_ignored_anew VALUES(1)")
    }

    /**
     * After a publication of [count] new faces, told apart by [isNew]: an ignored group takes the new faces
     * that came to it along, and a face of somebody with a name is ignored no longer. Goes by the ignored
     * faces and the groups they are in, never by all faces.
     *
     * While everything is read or grouped again, the new faces are mostly old ones that may belong to somebody
     * who is shown, and a group has only some of its faces. So nobody is taken along until all are there, and
     * then a whole group goes by how many of its faces are ignored ones. [last]: this was the last part.
     */
    fun settle(db: SQLiteDatabase, count: Int, last: Boolean, isNew: (String) -> Boolean) {
        if (isEmpty(db)) return
        leaveNamed(db)
        val anew = any(db, "SELECT 1 FROM people_ignored_anew")
        if (anew && (!last || any(db, "SELECT 1 FROM catalog WHERE state IN ('queued','running') LIMIT 1"))) return
        if (anew) {
            statement()
            db.execSQL("DELETE FROM people_ignored_anew")
        } else if (count == 0) return
        statement()
        val ignored = db.rawQuery("SELECT m.anchor_uid,COUNT(*) FROM $MEMBERS GROUP BY m.anchor_uid", null).use { c ->
            buildMap { while (c.moveToNext()) { row(); put(c.getString(0), c.getInt(1)) } }
        }
        for ((anchor, of) in ignored) {
            statement()
            val size = db.compileStatement("SELECT COUNT(*) FROM cluster_members WHERE anchor_uid=?").use {
                it.bindString(1, anchor)
                it.simpleQueryForLong().toInt()
            }
            if (size == of || !IgnoredGroupMarks.takesAlong(of, if (anew) size else maxOf(of, size - count))) continue
            val others = texts(db, "SELECT face_uid FROM cluster_members WHERE anchor_uid=?", anchor) -
                texts(db, "SELECT m.face_uid FROM $MEMBERS WHERE m.anchor_uid=?", anchor).toSet()
            val along = if (anew) others else others.filter(isNew)
            if (IgnoredGroupMarks.takesAlong(of, if (anew) size else size - along.size)) set(db, along, true)
        }
    }

    internal companion object {
        /** From here on a face that was found again is at the place of the one before. */
        private const val SAME_PLACE = 0.5

        /** The ignored faces that are in the index, read from the ignored ones. */
        const val FACES = """people_ignored_face i CROSS JOIN faces f ON f.media_key=i.media_key
            AND f.ordinal=i.ordinal AND f.l=i.l AND f.t=i.t AND f.r=i.r AND f.b=i.b AND f.frame_ms IS i.frame_ms"""
        const val MEMBERS = "$FACES CROSS JOIN cluster_members m ON m.face_uid=f.face_uid"

        /** [IgnoredGroupMarks.isIgnored] in SQL. */
        const val GROUPS = """SELECT m.anchor_uid FROM $MEMBERS GROUP BY m.anchor_uid
            HAVING COUNT(*)*2>(SELECT COUNT(*) FROM cluster_members a WHERE a.anchor_uid=m.anchor_uid)"""

        const val LEAVE_NAMED = """DELETE FROM people_ignored_face WHERE EXISTS(SELECT 1 FROM faces f
            WHERE f.media_key=people_ignored_face.media_key AND f.ordinal=people_ignored_face.ordinal
                AND (EXISTS(SELECT 1 FROM people_confirmed p WHERE p.face_uid=f.face_uid)
                    OR EXISTS(SELECT 1 FROM people_matched p WHERE p.face_uid=f.face_uid)))"""

        /** The faces of the ignored groups, and the ignored faces that no publication has put in a group yet. */
        const val LEFT_OUT = """SELECT g.face_uid FROM cluster_members g WHERE g.anchor_uid IN ($GROUPS)
            UNION ALL SELECT f.face_uid FROM $FACES
                WHERE NOT EXISTS(SELECT 1 FROM cluster_members g WHERE g.face_uid=f.face_uid)"""

        /** The photos and videos of the ignored groups: the anchor, the key, and whether it is a video. */
        const val MEDIA = """SELECT m.anchor_uid,f.media_key,MAX(f.frame_ms IS NOT NULL) FROM cluster_members m
            CROSS JOIN faces f ON f.face_uid=m.face_uid
            CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
            CROSS JOIN embeddings e ON e.face_uid=f.face_uid AND e.model_version=? AND e.source_revision=c.revision
            WHERE m.anchor_uid IN ($GROUPS) GROUP BY m.anchor_uid,f.media_key"""
    }
}

/** #2343: what an ignored group without a name is in. */
internal data class IgnoredGroupMedia(val photos: Int, val videos: Int)
