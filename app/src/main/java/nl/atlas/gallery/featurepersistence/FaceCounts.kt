package nl.atlas.gallery.featurepersistence

import android.database.sqlite.SQLiteDatabase

/**
 * #1218: how far the scan is and how many faces wait for an answer, kept in one row. Scan progress and People
 * ask for it at every change, and counting went through the indexes of the whole catalogue and of all faces.
 *
 * Triggers move the row along in the transaction of the change itself, whatever statement or cascade it is,
 * so it is exact at every commit and after every rollback. Derived, additive and created on open: counted
 * once, when a database has no such row yet.
 */
internal class FaceCounts(private val statement: () -> Unit, private val row: () -> Unit) {

    class Count(
        /** Photos and videos by state. */ val queued: Int, val running: Int, val processed: Int, val failed: Int,
        /** All faces, and those on a processed photo with the answers they have. */
        val faces: Int, val shown: Int, val later: Int, val rejected: Int
    )

    fun create(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS face_count(singleton INTEGER PRIMARY KEY CHECK(singleton=1),
            ${ALL.joinToString(",") { "$it INTEGER NOT NULL" }}, moves INTEGER NOT NULL)""")
        for ((name, sql) in TRIGGERS) db.execSQL("CREATE TRIGGER IF NOT EXISTS face_count_$name $sql END")
        // One statement: what changes meanwhile comes before it or after it.
        db.execSQL("INSERT INTO face_count SELECT 1,$COUNTED,0 WHERE NOT EXISTS(SELECT 1 FROM face_count)")
    }

    /** Null when [epoch] may not be read. */
    fun read(db: SQLiteDatabase, epoch: String): Count? {
        statement()
        return db.rawQuery("""SELECT ${ALL.joinToString(",")} FROM control c JOIN face_count USING(singleton)
            WHERE c.singleton=1 AND c.active_epoch=?""", arrayOf(epoch)).use { c ->
            if (!c.moveToFirst()) return null
            row()
            Count(c.getInt(0), c.getInt(1), c.getInt(2), c.getInt(3), c.getInt(4), c.getInt(5), c.getInt(6), c.getInt(7))
        }
    }

    /** How often the row moved: what SQLite's `total_changes()` counts on top of the changes themselves. */
    fun moves(db: SQLiteDatabase): Long {
        statement()
        return db.compileStatement("SELECT moves FROM face_count").use { it.simpleQueryForLong() }
    }

    internal companion object {
        private val STATES = listOf("queued", "running", "processed", "failed")
        private val ANSWERS = mapOf("later" to "LATER", "rejected" to "NOT_A_FACE")
        private val ALL = STATES + "faces" + "shown" + ANSWERS.keys

        /** The same numbers counted from the rows themselves, in the order of [Count]. */
        val COUNTED = (STATES.map { "(SELECT COUNT(*) FROM catalog WHERE state='$it')" } +
            "(SELECT COUNT(*) FROM faces)" +
            """(SELECT COUNT(*) FROM faces)-(SELECT COUNT(*) FROM catalog m JOIN faces f ON f.media_key=m.media_key
                WHERE m.state IN ('queued','running','failed'))""" +
            ANSWERS.values.map { """(SELECT COUNT(*) FROM face_reviews r CROSS JOIN catalog m
                ON m.media_key=r.media_key AND m.state='processed' WHERE r.decision='$it')""" }).joinToString(",")

        private fun update(changes: List<String>) = "UPDATE face_count SET ${changes.joinToString(",")},moves=moves+1;"

        /** The faces of a photo and their answers join or leave those that are shown. */
        private fun ofPhoto(sign: String, photo: String) =
            listOf("shown=shown$sign(SELECT COUNT(*) FROM faces WHERE media_key=$photo.media_key)") + ANSWERS.map { (name, answer) ->
                "$name=$name$sign(SELECT COUNT(*) FROM face_reviews WHERE media_key=$photo.media_key AND decision='$answer')" }

        private fun isShown(of: String) = "EXISTS(SELECT 1 FROM catalog WHERE media_key=$of.media_key AND state='processed')"

        private fun answer(sign: String, of: String) =
            update(ANSWERS.map { (name, answer) -> "$name=$name$sign($of.decision='$answer' AND ${isShown(of)})" })

        private val TRIGGERS = mapOf(
            "photo_came" to "AFTER INSERT ON catalog BEGIN ${update(STATES.map { "$it=$it+(NEW.state='$it')" })}",
            // Before: its faces go after it, and then there is no photo left to say that they were shown.
            "photo_left" to """BEFORE DELETE ON catalog BEGIN ${update(STATES.map { "$it=$it-(OLD.state='$it')" })}
                ${update(ofPhoto("-", "OLD")).dropLast(1)} WHERE OLD.state='processed';""",
            "photo_state" to """AFTER UPDATE OF state ON catalog WHEN OLD.state!=NEW.state BEGIN
                ${update(STATES.map { "$it=$it+(NEW.state='$it')-(OLD.state='$it')" })}
                ${update(ofPhoto("+", "NEW")).dropLast(1)} WHERE NEW.state='processed';
                ${update(ofPhoto("-", "OLD")).dropLast(1)} WHERE OLD.state='processed';""",
            "face_came" to "AFTER INSERT ON faces BEGIN ${update(listOf("faces=faces+1", "shown=shown+${isShown("NEW")}"))}",
            "face_left" to "AFTER DELETE ON faces BEGIN ${update(listOf("faces=faces-1", "shown=shown-${isShown("OLD")}"))}",
            // An answer that replaces another takes it away without a delete trigger.
            "answer_comes" to """BEFORE INSERT ON face_reviews BEGIN
                DELETE FROM face_reviews WHERE media_key=NEW.media_key AND ordinal=NEW.ordinal;""",
            "answer_came" to "AFTER INSERT ON face_reviews BEGIN ${answer("+", "NEW")}",
            "answer_left" to "AFTER DELETE ON face_reviews BEGIN ${answer("-", "OLD")}",
            "answer_changed" to "AFTER UPDATE OF decision ON face_reviews BEGIN ${answer("-", "OLD")} ${answer("+", "NEW")}"
        )
    }
}
