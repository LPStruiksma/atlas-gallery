package nl.atlas.gallery.featurepersistence

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceSum
import nl.atlas.gallery.featurepeople.cluster.GroupSums
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.PersonMatcher
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * #2380: one [FaceSum] per unnamed group and per person with enough confirmed faces, so that a new face can
 * be compared with all of them without reading theirs. Only called inside a transaction of [FaceIndexStore].
 *
 * Derived like `people_home`, additive and created on open. A sum is made of faces, so it does not outlive
 * one of them: when a face leaves its group or person, by whatever statement or cascade, triggers drop the
 * sum it was in. So a stored sum never holds a face that is gone, though one may lack a face that came.
 *
 * `people_sum_generation` holds the review revision at which the library was last at rest: grouped under
 * these rules with every sum as its faces are. A publication and a review commit leave it so; a face or a
 * confirmation that comes, moves or goes in any other way ends it, and so does any other new revision.
 */
internal class PeopleFaceSums(private val statement: () -> Unit, private val row: () -> Unit) {

    fun create(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_group_sum(
            anchor_uid TEXT PRIMARY KEY NOT NULL, $COLUMNS)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_person_sum(
            person_key TEXT PRIMARY KEY NOT NULL, $COLUMNS)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_sum_generation(
            singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision INTEGER, rules TEXT)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS people_group_size ON people_group_sum(faces DESC,anchor_uid)")
        db.execSQL("INSERT OR IGNORE INTO people_sum_generation(singleton) VALUES(1)")
        val unrest = "UPDATE people_sum_generation SET revision=NULL WHERE revision IS NOT NULL;"
        for ((table, owner) in OWNER) {
            val rows = ROWS.getValue(table)
            db.execSQL("""CREATE TRIGGER IF NOT EXISTS ${table}_left AFTER DELETE ON $rows BEGIN
                DELETE FROM $table WHERE $owner=OLD.$owner; $unrest END""")
            // Before: a row that replaces the one of its face takes that away without a delete trigger.
            db.execSQL("""CREATE TRIGGER IF NOT EXISTS ${table}_moved BEFORE INSERT ON $rows BEGIN
                DELETE FROM $table WHERE $owner=(SELECT $owner FROM $rows WHERE face_uid=NEW.face_uid);
                $unrest END""")
        }
    }

    /** The grouping rules and the model the sums are made with. */
    private fun rules(version: String) = "${ClusterPolicy.DEFAULT.fingerprint};e=$version"

    fun atRest(db: SQLiteDatabase, version: String, revision: Long): Boolean {
        statement()
        return db.rawQuery("SELECT 1 FROM people_sum_generation WHERE revision=? AND rules=?",
            arrayOf(revision.toString(), rules(version))).use { it.moveToFirst() }
    }

    fun markAtRest(db: SQLiteDatabase, version: String, revision: Long) {
        statement()
        db.execSQL("UPDATE people_sum_generation SET revision=?,rules=? WHERE singleton=1",
            arrayOf<Any>(revision, rules(version)))
    }

    /** The review moves from [revision] to the next one, and no face, group or person with it. */
    fun stayAtRest(db: SQLiteDatabase, revision: Long) {
        statement()
        db.execSQL("UPDATE people_sum_generation SET revision=? WHERE singleton=1 AND revision=?",
            arrayOf<Any>(revision + 1, revision))
    }

    fun groups(db: SQLiteDatabase): GroupSums {
        statement()
        val count = db.compileStatement("SELECT COUNT(*) FROM people_group_sum").use { it.simpleQueryForLong() }
        return GroupSums(count.toInt(), SFaceModel.DIMENSION).also { groups ->
            eachGroup(db) { anchor, c -> groups.add(anchor, sum(c, 2)) }
        }
    }

    /** Of at least [least] faces, the largest first, then by anchor. Only true at rest. */
    fun largest(db: SQLiteDatabase, least: Int, limit: Int): List<StoredUnnamedGroup> {
        statement()
        return db.rawQuery("""SELECT anchor_uid,faces FROM people_group_sum WHERE faces>=$least
            ORDER BY faces DESC,anchor_uid LIMIT $limit""", null).use { c ->
            buildList { while (c.moveToNext()) { row(); add(StoredUnnamedGroup(c.getString(0), c.getInt(1))) } }
        }
    }

    fun people(db: SQLiteDatabase): Map<PersonKey, FaceSum> {
        statement()
        return db.rawQuery("SELECT person_key,faces,crowd,vector FROM people_person_sum", null).use { c ->
            buildMap { while (c.moveToNext()) { row(); put(PersonKey(c.getString(0)), sum(c, 1)) } }
        }
    }

    /**
     * By row number: Android reads a long cursor again from its first row for every 2 MB of it.
     * [each] gets the anchor and the cursor, with the sum from column 2.
     */
    private fun eachGroup(db: SQLiteDatabase, each: (String, Cursor) -> Unit) {
        var after = 0L
        while (true) {
            var rows = 0
            statement()
            db.rawQuery("""SELECT rowid,anchor_uid,faces,crowd,vector FROM people_group_sum
                WHERE rowid>? ORDER BY rowid LIMIT $PAGE""", arrayOf(after.toString())).use { c ->
                while (c.moveToNext()) {
                    row()
                    rows++
                    after = c.getLong(0)
                    each(c.getString(1), c)
                }
            }
            if (rows < PAGE) return
        }
    }

    /** Make every sum that of [state], whatever was stored. Writes only the ones that differ. */
    fun write(db: SQLiteDatabase, state: FaceClusterState) {
        val groupOf = HashMap<String, UnknownFaceCluster>(state.unknownClusters.size * 2)
        for (group in state.unknownClusters) groupOf[group.id.anchor.localHex] = group
        val gone = ArrayList<String>()
        val changed = ArrayList<UnknownFaceCluster>()
        eachGroup(db) { anchor, c ->
            val group = groupOf.remove(anchor)
            if (group == null) gone += anchor
            else if (!same(sum(c, 2), sumOf(state, group))) changed += group
        }
        for (anchor in gone) drop(db, GROUPS, anchor)
        for (group in changed) put(db, GROUPS, group.id.anchor.localHex, sumOf(state, group))
        for (group in groupOf.values) put(db, GROUPS, group.id.anchor.localHex, sumOf(state, group))
        writePeople(db, state)
    }

    /** As [write], when only the groups with [anchors], before or after, are not what they were. */
    fun writeSome(db: SQLiteDatabase, state: FaceClusterState, anchors: Set<String>) {
        val left = anchors.toHashSet()
        for (group in state.unknownClusters) {
            if (left.remove(group.id.anchor.localHex))
                put(db, GROUPS, group.id.anchor.localHex, sumOf(state, group))
        }
        for (anchor in left) drop(db, GROUPS, anchor)
    }

    /** [only]: the people whose confirmed faces may not be what they were; null for all. */
    fun writePeople(db: SQLiteDatabase, state: FaceClusterState, only: Set<String>? = null) {
        if (only?.isEmpty() == true) return
        val asked = only?.mapTo(HashSet(), ::PersonKey)
        val stored = people(db).filterKeys { asked == null || it in asked }
        val examples = PersonMatcher.examples(state.faces, state.reviews, state.dimension, asked)
        for (person in stored.keys - examples.keys) drop(db, PEOPLE, person.value)
        for ((person, sum) in examples) {
            if (stored[person]?.let { same(it, sum) } != true) put(db, PEOPLE, person.value, sum)
        }
    }

    private fun sumOf(state: FaceClusterState, group: UnknownFaceCluster): FaceSum =
        FaceSum.of(group.members.map { state.faces.getValue(it) }, state.dimension)

    private fun same(a: FaceSum, b: FaceSum) =
        a.faces == b.faces && a.crowd == b.crowd && a.vector.contentEquals(b.vector)

    private fun put(db: SQLiteDatabase, table: String, owner: String, sum: FaceSum) {
        statement()
        val bytes = ByteBuffer.allocate(sum.vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (x in sum.vector) bytes.putFloat(x)
        db.execSQL("INSERT OR REPLACE INTO $table(${OWNER.getValue(table)},faces,crowd,vector) VALUES(?,?,?,?)",
            arrayOf<Any>(owner, sum.faces, sum.crowd.toDouble(), bytes.array()))
    }

    private fun drop(db: SQLiteDatabase, table: String, owner: String) {
        statement()
        db.execSQL("DELETE FROM $table WHERE ${OWNER.getValue(table)}=?", arrayOf<Any>(owner))
    }

    private fun sum(c: Cursor, at: Int): FaceSum {
        val bytes = c.getBlob(at + 2)
        check(bytes.size == SFaceModel.DIMENSION * 4) { "A sum of faces is ${bytes.size} bytes long" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FaceSum(FloatArray(SFaceModel.DIMENSION) { buffer.float }, c.getDouble(at + 1).toFloat(), c.getInt(at))
    }

    private companion object {
        const val GROUPS = "people_group_sum"
        const val PEOPLE = "people_person_sum"
        val OWNER = mapOf(GROUPS to "anchor_uid", PEOPLE to "person_key")
        /** One row per face, with its owner. */
        val ROWS = mapOf(GROUPS to "cluster_members", PEOPLE to "people_confirmed")
        const val COLUMNS = "faces INTEGER NOT NULL, crowd REAL NOT NULL, vector BLOB NOT NULL"
        /** Rows of about 0.6 KB: well inside one 2 MB window. */
        const val PAGE = 2_000
    }
}
