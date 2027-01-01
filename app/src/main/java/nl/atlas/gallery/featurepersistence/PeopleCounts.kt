package nl.atlas.gallery.featurepersistence

import android.database.sqlite.SQLiteDatabase

/**
 * #2392: what People home says about each person, counted once in `people_face` and kept: at 180,000 faces of
 * people that count took most of the page, and it was done for everybody after every answer about one of them.
 *
 * A row is about exactly the faces its person has in `people_face`: triggers drop it as soon as one of them
 * comes, goes or gets another date, by whatever statement or cascade. A person without a row is counted when
 * asked ([all]) and gets one from [keep]. Derived, additive and created on open.
 *
 * `cover_uid` is the automatic cover that was chosen from exactly these faces, null when it was not chosen
 * since the last one came or went.
 */
internal class PeopleCounts(private val statement: () -> Unit, private val row: () -> Unit) {

    class Count(
        val faces: Int, /** The first confirmed one; null when none is. */ val confirmed: String?,
        val media: Int, val firstMs: Long?, val lastMs: Long?, val photos: Int, val videos: Int
    )

    fun create(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS people_count(
            person_key TEXT PRIMARY KEY NOT NULL, faces INTEGER NOT NULL, confirmed_uid TEXT,
            media INTEGER NOT NULL, first_ms INTEGER, last_ms INTEGER,
            photos INTEGER NOT NULL, videos INTEGER NOT NULL, cover_uid TEXT) WITHOUT ROWID""")
        for ((name, event, rows) in listOf(Triple("came", "INSERT", listOf("NEW")), Triple("left", "DELETE", listOf("OLD")),
            Triple("moved", "UPDATE", listOf("OLD", "NEW"))))
            db.execSQL("CREATE TRIGGER IF NOT EXISTS people_count_$name AFTER $event ON people_face BEGIN " +
                rows.joinToString("") { "DELETE FROM people_count WHERE person_key=$it.person_key; " } + "END")
    }

    /** Everybody with a name and a face. */
    fun all(db: SQLiteDatabase): Map<String, Count> {
        val counts = HashMap<String, Count>()
        read(db, "SELECT $COLUMNS FROM people_count", null, counts)
        for (some in missing(db).chunked(PART)) read(db, counting(some.size), some.toTypedArray(), counts)
        return counts
    }

    /** Give everybody with a name and a face a row. */
    fun keep(db: SQLiteDatabase) {
        for (some in missing(db).chunked(PART)) {
            statement()
            db.execSQL("INSERT INTO people_count($COLUMNS) ${counting(some.size)}", some.toTypedArray<Any>())
        }
    }

    fun isKept(db: SQLiteDatabase): Boolean = missing(db).isEmpty()

    /** The covers of those of [people] that were chosen from exactly the faces they have now. */
    fun covers(db: SQLiteDatabase, people: Collection<String>): Map<String, String> = buildMap {
        for (some in people.chunked(PART)) {
            statement()
            db.rawQuery("""SELECT person_key,cover_uid FROM people_count
                WHERE cover_uid IS NOT NULL AND person_key IN (${marks(some.size)})""", some.toTypedArray()).use { c ->
                while (c.moveToNext()) { row(); put(c.getString(0), c.getString(1)) }
            }
        }
    }

    fun setCover(db: SQLiteDatabase, person: String, cover: String?) {
        statement()
        db.execSQL("UPDATE people_count SET cover_uid=? WHERE person_key=?", arrayOf<Any?>(cover, person))
    }

    private fun missing(db: SQLiteDatabase): List<String> {
        statement()
        return db.rawQuery("""SELECT n.person_key FROM people_names n
            WHERE NOT EXISTS(SELECT 1 FROM people_count c WHERE c.person_key=n.person_key)
                AND EXISTS(SELECT 1 FROM people_face f WHERE f.person_key=n.person_key)""", null).use { c ->
            buildList { while (c.moveToNext()) { row(); add(c.getString(0)) } }
        }
    }

    private fun read(db: SQLiteDatabase, sql: String, args: Array<String>?, into: HashMap<String, Count>) {
        statement()
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                row()
                into[c.getString(0)] = Count(c.getInt(1), c.getString(2), c.getInt(3),
                    if (c.isNull(4)) null else c.getLong(4), if (c.isNull(5)) null else c.getLong(5),
                    c.getInt(6), c.getInt(7))
            }
        }
    }

    private companion object {
        /** People asked for in one statement. */
        const val PART = 500
        const val COLUMNS = "person_key,faces,confirmed_uid,media,first_ms,last_ms,photos,videos"

        fun marks(size: Int) = List(size) { "?" }.joinToString(",")

        /** Several faces in one photo or video are that one photo or video. */
        fun counting(people: Int) = """SELECT person_key,SUM(faces),MIN(confirmed_uid),COUNT(*),
                MIN(NULLIF(taken_ms,0)),MAX(NULLIF(taken_ms,0)),SUM(is_video=0),SUM(is_video)
            FROM (
                SELECT person_key,media_key,COUNT(*) AS faces,
                    MIN(CASE WHEN confirmed=1 THEN face_uid END) AS confirmed_uid,
                    MAX(taken_ms) AS taken_ms,MAX(is_video) AS is_video
                FROM people_face WHERE person_key IN (${marks(people)}) GROUP BY person_key,media_key
            ) GROUP BY person_key"""
    }
}
