package nl.atlas.gallery.featurepersistence

import android.database.sqlite.SQLiteDatabase
import nl.atlas.gallery.featurepeople.social.SharedMedia

/**
 * #2548: the photos and videos that show two or more of the people the owner named, in one walk over `people_face`.
 *
 * Asked of the source tables this was a join over the whole library, sorted by picture. Android reads the answer
 * of a query in pieces of 2 MB and runs a sorted query again from the start for each of them: 18 times for 196,000
 * faces of people, which kept a phone busy for most of an hour. `people_face` has all of it in the order of its
 * key, so every page goes on where the last one ended and nothing is read twice.
 */
internal class PeopleTogether(private val statement: () -> Unit, private val row: () -> Unit, private val page: Int = PAGE) {

    /** Whoever is hidden or ignored is not in it, nor a face that is no face or not that person. */
    fun read(db: SQLiteDatabase): List<SharedMedia> {
        val people = all(db, """SELECT person_key,'' FROM people_names WHERE person_key NOT IN (SELECT person_key FROM people_hidden)
            AND person_key NOT IN (SELECT person_key FROM people_ignored)""").mapTo(HashSet()) { it.first }
        val noFaces = all(db, """SELECT f.face_uid,'' FROM face_reviews r JOIN faces f ON f.media_key=r.media_key
            AND f.ordinal=r.ordinal WHERE r.decision='NOT_A_FACE'""").mapTo(HashSet()) { it.first }
        val rejected = all(db, "SELECT face_uid,person_key FROM people_rejected").toHashSet()
        // Most pictures show one person, and say nothing: for those only who it is.
        val alone = HashMap<String, String>()
        val together = LinkedHashMap<String, Pair<Long?, MutableSet<String>>>()
        var person = ""; var media = ""; var face = ""
        do {
            var seen = 0
            statement()
            db.rawQuery(SELECT, arrayOf(person, media, face, "$page")).use { c ->
                while (c.moveToNext()) {
                    seen++; row()
                    // One text for all rows of a person.
                    c.getString(0).let { if (it != person) person = it }
                    media = c.getString(1)
                    face = c.getString(2)
                    if (person !in people || face in noFaces || (face to person) in rejected) continue
                    val company = together[media]
                    if (company != null) { company.second += person; continue }
                    val other = alone.put(media, person)
                    if (other != null && other != person) together[media] =
                        (if (c.isNull(3)) null else c.getLong(3).takeIf { it > 0 }) to linkedSetOf(other, person)
                }
            }
        } while (seen == page)
        return together.map { (key, company) -> SharedMedia(key, company.first, company.second) }
    }

    /** A short list: what the owner said about people and faces. */
    private fun all(db: SQLiteDatabase, sql: String): List<Pair<String, String>> {
        statement()
        return db.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) { row(); add(c.getString(0) to c.getString(1)) } } }
    }

    companion object {
        /** About 0.7 MB of answer. */
        const val PAGE = 4_096
        internal const val SELECT = """SELECT person_key,media_key,face_uid,taken_ms FROM people_face
            WHERE (person_key,media_key,face_uid)>(?,?,?) ORDER BY person_key,media_key,face_uid LIMIT ?"""
    }
}
