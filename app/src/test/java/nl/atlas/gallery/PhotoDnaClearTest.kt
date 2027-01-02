package nl.atlas.gallery

import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurecuration.CurationByteDigest
import nl.atlas.gallery.featurecuration.CurationExactGroup
import nl.atlas.gallery.featurecuration.CurationReviewPlan
import nl.atlas.gallery.featurecuration.PhotoDnaBulkPlan
import nl.atlas.gallery.featurecuration.PhotoDnaBulkPlan.StopCause
import nl.atlas.gallery.featurecuration.PhotoDnaClearEnd
import nl.atlas.gallery.featuretrash.TrashRowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** DNA-B1 (#1198): every check before a question to Android, and what is said after it. Invented records only. */
class PhotoDnaClearTest {
    private val grant = GalleryMediaGrant(images = true, videos = true, selected = false)
    private val asked = mutableListOf<List<String>>()
    private val log = mutableListOf<String>()

    private fun record(id: Long, bytes: Long) = MediaRecord(id = id, uri = "content://media/external/images/media/$id",
        name = "IMG_$id.jpg", relativePath = "DCIM/Camera/", sizeBytes = bytes, takenAtMillis = id * 1000L,
        isVideo = false, modifiedAtSeconds = 1_700_000_000L)

    /** A phone: [live] are its files, by number of their photo; a tap of Android's Yes moves them to Trash. */
    private inner class Phone(groups: List<Int>, alone: Int = 1) : PhotoDnaClearStore {
        val photo = HashMap<String, Int>()
        val source: List<MediaRecord>
        init {
            var id = 0L
            source = groups.flatMapIndexed { group, copies -> List(copies) {
                record(++id, 1_000L + group).also { photo[it.uri] = group } } } +
                List(alone) { record(++id, 9_000L + it).also { r -> photo[r.uri] = 900 + it } }
        }
        val live = LinkedHashMap(source.associateBy { it.uri })
        val trash = HashSet<String>()
        var extraRows = emptyList<PhotoDnaClearRow>()
        var kept = emptyMap<String, String>()
        var unreadable = emptySet<String>()
        var unreadablePlaces = emptySet<String>()
        var onHash: (Int) -> Unit = {}
        var reads = 0
        var lastLook: (List<MediaRecord>) -> Boolean = { true }
        var scope: PhotoDnaClearScope? = PhotoDnaClearScope(PhotoDnaTokens("1"), grant, source)

        fun uri(id: Int) = source[id - 1].uri
        fun change(id: Int, to: (MediaRecord) -> MediaRecord) { live[uri(id)] = to(live.getValue(uri(id))) }
        fun digest(uri: String) = photo.getValue(uri).toString(16).padStart(64, '0')

        override fun rows(reviewed: List<MediaRecord>) = reviewed.mapNotNull { was ->
            live[was.uri]?.let { PhotoDnaClearRow(it, was.uri in trash) } } + extraRows
        override fun hash(record: MediaRecord, checkCancelled: () -> Unit): CurationByteDigest? {
            onHash(++reads)
            return if (record.uri in unreadable) null else CurationByteDigest(digest(record.uri), record.sizeBytes)
        }
        override fun storedKeepers(groups: List<CurationExactGroup>) = kept
        override fun unchanged(reviewed: List<MediaRecord>) = lastLook(reviewed)
        override fun places(uris: List<String>) = uris.associateWith { when {
            it in unreadablePlaces -> TrashRowState.UNREADABLE
            it !in live -> TrashRowState.MISSING
            it in trash -> TrashRowState.TRASHED
            else -> TrashRowState.ACTIVE
        } }

        fun freeze(keepers: Map<Int, Int> = emptyMap(), leftOut: Set<Int> = emptySet()): PhotoDnaClearManifest {
            val plan = CurationReviewPlan.build("1", source.map { r ->
                photoDnaAsset(live.getValue(r.uri), CurationByteDigest(digest(r.uri), r.sizeBytes)) }, emptyList())
            return PhotoDnaClearManifest(PhotoDnaBulkPlan.freeze(plan,
                keepers.entries.associate { (group, id) -> digest(uri(id)).also { assertEquals(group, photo[uri(id)]) } to uri(id) },
                leftOut.mapTo(HashSet()) { uri(it) }), live.toMap(), scope!!)
        }
        fun check(manifest: PhotoDnaClearManifest, moved: Set<String> = emptySet()) =
            runBlocking { checkPhotoDnaClear(manifest, moved, this@Phone, { scope }) }
        fun clear(manifest: PhotoDnaClearManifest, answer: (Int, List<String>) -> PhotoDnaClearAnswer) = runBlocking {
            runPhotoDnaClear(manifest, this@Phone, check = { checkPhotoDnaClear(manifest, it, this@Phone, { scope }) },
                ask = { asked += it; answer(asked.size, it) }, onRound = { _, _ -> },
                log = { line, failure -> log += line + (failure?.let { " $it" } ?: "") })
        }
        fun yes(uris: List<String>): PhotoDnaClearAnswer {
            trash += uris
            // The app publishes its library again, without what left.
            scope = scope!!.copy(tokens = PhotoDnaTokens("${trash.size + 1}"), source = source.filter { it.uri !in trash })
            return PhotoDnaClearAnswer.Android(true, null)
        }
    }

    private fun stop(phone: Phone, manifest: PhotoDnaClearManifest, moved: Set<String> = emptySet()) =
        (phone.check(manifest, moved) as PhotoDnaClearCheck.Stop).let { it.cause to it.uri }

    @Test fun everythingMovesInRoundsOfTwoHundredAndEachKeptCopyStays() {
        val phone = Phone(List(30) { 2 } + 260)
        val done = phone.clear(phone.freeze()) { _, uris -> phone.yes(uris) }
        assertEquals(listOf(200, 89), asked.map { it.size })
        assertEquals("no file twice", 289, asked.flatten().toSet().size)
        assertEquals(PhotoDnaClearEnd.Complete, done.end)
        assertEquals(289, done.moved.size)
        val left = phone.source.filter { it.uri !in phone.trash }
        assertEquals("one of each, and the photo without a copy", 31 + 1, left.size)
        assertEquals((0..30).toSet() + 900, left.mapTo(HashSet()) { phone.photo[it.uri] })
    }

    @Test fun favouritesLeftOutAndTheChosenKeeperStay() {
        val phone = Phone(listOf(4, 3))
        phone.change(2) { it.copy(isFavorite = true, favoriteKnown = true) }
        // The heart makes 2 the suggested one; 3 is chosen in its place, and 2 stays too.
        val done = phone.clear(phone.freeze(mapOf(0 to 3), setOf(6))) { _, uris -> phone.yes(uris) }
        assertEquals(PhotoDnaClearEnd.Complete, done.end)
        assertEquals(setOf(phone.uri(1), phone.uri(4), phone.uri(7)), phone.trash)
    }

    @Test fun eachChangeStopsBeforeAndroidIsAsked() {
        val cases = mapOf<String, Pair<(Phone) -> Unit, Pair<StopCause, Int?>>>(
            "kept one gone" to ({ p: Phone -> p.live -= p.uri(1); Unit } to (StopCause.KEEPER_MISSING to 1)),
            "kept one changed" to ({ p: Phone -> p.change(1) { it.copy(modifiedAtSeconds = 5) } } to (StopCause.KEEPER_CHANGED to 1)),
            "kept one in Trash" to ({ p: Phone -> p.trash += p.uri(1); Unit } to (StopCause.KEEPER_MISSING to 1)),
            "copy gone" to ({ p: Phone -> p.live -= p.uri(2); Unit } to (StopCause.MEMBER_MISSING to 2)),
            "copy changed" to ({ p: Phone -> p.change(2) { it.copy(generationModified = 7) } } to (StopCause.REVISION_CHANGED to 2)),
            "new heart" to ({ p: Phone -> p.change(2) { it.copy(isFavorite = true, favoriteKnown = true, generationModified = 7) } }
                to (StopCause.COPY_PROTECTED to 2)),
            "kept elsewhere since" to ({ p: Phone -> p.kept = mapOf(p.digest(p.uri(2)) to p.uri(2)) } to (StopCause.COPY_PROTECTED to 2)),
            "other bytes" to ({ p: Phone -> p.photo[p.uri(2)] = 77; Unit } to (StopCause.DIGEST_CHANGED to 2)),
            "other bytes in the kept one" to ({ p: Phone -> p.photo[p.uri(1)] = 77; Unit } to (StopCause.KEEPER_CHANGED to 1)),
            "a left-out copy changed" to ({ p: Phone -> p.change(3) { it.copy(generationModified = 7) } } to (StopCause.REVISION_CHANGED to 3)),
            "unreadable" to ({ p: Phone -> p.unreadable = setOf(p.uri(2)) } to (StopCause.UNREADABLE to 2)),
            "one number twice" to ({ p: Phone -> p.extraRows = listOf(PhotoDnaClearRow(p.source[1], false)) } to
                (StopCause.DUPLICATE_LIVE_URI to 2)),
            "the last look" to ({ p: Phone -> p.lastLook = { part -> part.none { it.uri == p.uri(2) } } } to
                (StopCause.REVISION_CHANGED to 2)),
            "the last look at the kept one" to ({ p: Phone -> p.lastLook = { part -> part.none { it.uri == p.uri(1) } } } to
                (StopCause.KEEPER_CHANGED to 1)),
            "another library" to ({ p: Phone -> p.scope = p.scope!!.copy(tokens = PhotoDnaTokens("2")) } to (StopCause.SCOPE_CHANGED to null)),
            "other access" to ({ p: Phone -> p.scope = p.scope!!.copy(grant = grant.copy(videos = false)) } to (StopCause.SCOPE_CHANGED to null)),
            "no access" to ({ p: Phone -> p.scope = null } to (StopCause.SCOPE_CHANGED to null)))
        for ((name, case) in cases) {
            asked.clear()
            val phone = Phone(listOf(4))
            val manifest = phone.freeze(leftOut = setOf(3))
            case.first(phone)
            assertEquals(name, case.second.first to case.second.second?.let(phone::uri), stop(phone, manifest))
            val done = phone.clear(manifest) { _, uris -> phone.yes(uris) }
            assertTrue(name, asked.isEmpty() && done.moved.isEmpty() && done.end is PhotoDnaClearEnd.Check)
        }
    }

    /** Reading every byte takes minutes: what changes meanwhile counts too. */
    @Test fun aChangeWhileTheFilesAreReadStopsIt() {
        for ((change, cause) in listOf<Pair<(Phone) -> Unit, StopCause>>(
            { p: Phone -> p.change(1) { it.copy(modifiedAtSeconds = 9) } } to StopCause.KEEPER_CHANGED,
            { p: Phone -> p.live -= p.uri(2); Unit } to StopCause.MEMBER_MISSING,
            { p: Phone -> p.change(2) { it.copy(isFavorite = true, favoriteKnown = true) } } to StopCause.COPY_PROTECTED,
            { p: Phone -> p.scope = null } to StopCause.SCOPE_CHANGED)) {
            val phone = Phone(listOf(3))
            val manifest = phone.freeze()
            phone.onHash = { if (it == 3) change(phone) }
            assertEquals(cause, stop(phone, manifest).first)
        }
    }

    @Test fun aLaterRoundChecksEveryFileThatIsLeftAgain() {
        val phone = Phone(listOf(150, 150))
        val manifest = phone.freeze()
        val done = phone.clear(manifest) { _, uris ->
            phone.yes(uris).also {
                assertEquals("all of them before the first question", 300, phone.reads)
                // The kept copy of a group of which nothing waits anymore.
                phone.change(1) { it.copy(modifiedAtSeconds = 9) }
            }
        }
        assertEquals(1, asked.size)
        assertEquals(PhotoDnaClearEnd.Check(StopCause.KEEPER_CHANGED, phone.uri(1)), done.end)
        assertEquals(200, done.moved.size)
        assertEquals(phone.trash, done.moved)
        assertTrue(log.any { "modified" in it || "revision=" in it })
    }

    @Test fun theLibraryOfALaterRoundMayOnlyMissWhatMoved() {
        val phone = Phone(listOf(3), alone = 2)
        val was = phone.scope!!
        val moved = setOf(phone.uri(2))
        fun now(vararg ids: Int, tokens: String = "2") = was.copy(tokens = PhotoDnaTokens(tokens), source = ids.map { phone.source[it - 1] })
        assertNull("not published again yet", photoDnaClearScopeProblem(was, was, moved))
        assertNull(photoDnaClearScopeProblem(was, now(1, 3, 4, 5), moved))
        assertNull("still shows it", photoDnaClearScopeProblem(was, now(1, 2, 3, 4, 5), moved))
        assertEquals("Left the library: ${phone.uri(4)}", photoDnaClearScopeProblem(was, now(1, 3, 5), moved))
        val joined = now(1, 3, 4, 5).let { it.copy(source = it.source + record(99, 1)) }
        assertEquals("Joined the library: ${record(99, 1).uri}", photoDnaClearScopeProblem(was, joined, moved))
        assertTrue(photoDnaClearScopeProblem(was, now(1, 3, 4, 5).copy(grant = grant.copy(selected = true, images = false)), moved) != null)
        assertTrue("strict before anything moved", photoDnaClearScopeProblem(was, now(1, 2, 3, 4, 5), emptySet()) != null)
        // Somebody took it out of Trash again.
        assertEquals(StopCause.SCOPE_CHANGED to phone.uri(2), stop(phone, phone.freeze(), moved))
    }

    @Test fun aNoAtTheFirstQuestionChangesNothing() {
        val phone = Phone(listOf(3))
        val done = phone.clear(phone.freeze()) { _, _ -> PhotoDnaClearAnswer.Android(false, null) }
        assertEquals(1, asked.size)
        assertEquals(PhotoDnaClearEnd.No(1, null), done.end)
        assertTrue(done.allInPictures && done.moved.isEmpty() && done.uncertain.isEmpty())
    }

    @Test fun aNoAtTheSecondQuestionKeepsWhatMovedAndAsksNoMore() {
        val phone = Phone(listOf(500))
        val done = phone.clear(phone.freeze()) { number, uris ->
            if (number == 1) phone.yes(uris) else PhotoDnaClearAnswer.Android(false, null) }
        assertEquals(2, asked.size)
        assertEquals(PhotoDnaClearEnd.No(2, null), done.end)
        assertEquals(asked[0].toSet(), done.moved)
        assertFalse(done.allInPictures)
    }

    /** Android's answer is never taken for the result: Trash is. */
    @Test fun trashSaysWhatMovedWhateverAndroidAnswered() {
        val yes = PhotoDnaClearAnswer.Android(true, null)
        val no = PhotoDnaClearAnswer.Android(false, null)
        fun after(answer: PhotoDnaClearAnswer, change: (Phone, List<String>) -> Unit): Pair<Phone, PhotoDnaClearOutcome> {
            asked.clear()
            val phone = Phone(listOf(300))
            return phone to phone.clear(phone.freeze()) { _, uris -> change(phone, uris); answer }
                .also { assertEquals("no question after it", 1, asked.size) }
        }
        after(yes) { _, _ -> }.let { (_, done) ->
            assertEquals(PhotoDnaClearEnd.LeftInPictures, done.end); assertTrue(done.moved.isEmpty() && done.allInPictures) }
        after(yes) { p, uris -> p.trash += uris.drop(5) }.let { (_, done) ->
            assertEquals(PhotoDnaClearEnd.LeftInPictures, done.end); assertEquals(195, done.moved.size) }
        after(no) { p, uris -> p.trash += uris }.let { (_, done) ->
            assertEquals(PhotoDnaClearEnd.Mismatch, done.end); assertEquals(200, done.moved.size) }
        after(yes) { p, uris -> p.trash += uris; p.live -= uris[0]; p.unreadablePlaces = setOf(uris[1]) }.let { (_, done) ->
            assertEquals(PhotoDnaClearEnd.Uncertain, done.end)
            assertEquals(asked[0].take(2).toSet(), done.uncertain); assertEquals(198, done.moved.size) }
        after(PhotoDnaClearAnswer.Stopped) { _, _ -> }.let { (_, done) ->
            assertEquals(PhotoDnaClearEnd.Stopped(asking = true), done.end) }
    }

    @Test fun anErrorWhileAskingSaysWhereTheFilesAre() {
        val phone = Phone(listOf(3))
        val done = phone.clear(phone.freeze()) { _, _ -> throw IllegalStateException("No window") }
        assertEquals(PhotoDnaClearEnd.Failed("java.lang.IllegalStateException: No window"), done.end)
        assertTrue(done.allInPictures)
        assertTrue("the whole reason is in the log", log.any { "IllegalStateException: No window" in it })
    }
}
