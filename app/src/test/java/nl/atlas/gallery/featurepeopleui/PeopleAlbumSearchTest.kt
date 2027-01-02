package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchDateWindow
import nl.atlas.gallery.featuresearch.searchWithFacets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FIND-COMBO-3 (#1920): the People tab under an album chip holds exactly the
 * people present in the chip-filtered photo set. The expected side asks the
 * shared matcher for each person on their own: "photos in these albums with
 * this person". Synthetic data only.
 */
class PeopleAlbumSearchTest {
    private fun photo(id: Long, folder: String, video: Boolean = false, volume: String = "external") = MediaRecord(id,
        "content://media/$volume/${if (video) "video" else "images"}/media/$id", "p$id", folder, id * 1_000L, 42, video,
        volumeName = volume)

    private fun album(path: String, volume: String = "external") = SearchAlbumLocation(volume, path)

    private fun expected(
        media: List<MediaRecord>, people: List<PersonEntry>, named: Map<String, Set<String>>, chips: LocalSearchFacets
    ): PeoplePresent {
        fun someone(facets: LocalSearchFacets) = searchWithFacets(media, people, facets,
            nativePersonUris = named, mediaVolumeOf = { it.volumeName }).isNotEmpty()
        return PeoplePresent(
            people.filter { someone(chips.copy(confirmedPersonIds = setOf(it.id))) }.mapTo(HashSet()) { it.id },
            named.keys.filterTo(HashSet()) { someone(chips.copy(nativePersonKeys = setOf(it))) })
    }

    @Test fun anAlbumChipKeepsExactlyThePeopleInItsPhotos() {
        val harbour = listOf(photo(1, "Pictures/Harbour/"), photo(2, "Pictures/Harbour/"),
            photo(3, "Pictures/Harbour/", video = true))
        val hills = listOf(photo(4, "Pictures/Hills/"), photo(5, "Pictures/Hills/"))
        val people = listOf(
            PersonEntry(1L, "Mila", setOf(harbour[0].absolutePath, hills[0].absolutePath)),
            PersonEntry(2L, "Daan", setOf(hills[1].absolutePath)),
            PersonEntry(3L, "Only a video", setOf(harbour[2].absolutePath)))
        // Ten photos, the last of them in Harbour: the tab's strip of four would not show it.
        val ada = (10L..18L).map { photo(it, "Pictures/Hills/") }
        val media = ada + harbour + hills
        val named = mapOf("ada" to (ada.map { it.uri } + harbour[1].uri).toSet(), "bo" to setOf(hills[0].uri),
            "clip" to setOf(harbour[2].uri), "gone" to setOf("content://media/external/images/media/404"))
        val index = buildPeoplePhotoIndex(media, people, named)
        val chips = LocalSearchFacets(albumLocations = setOf(album("Pictures/Harbour/")))
        assertEquals(PeoplePresent(setOf(1L), setOf("ada", "clip")), index.present(chips))
        assertEquals(expected(media, people, named, chips), index.present(chips))
        val both = chips.copy(albumLocations = chips.albumLocations + album("Pictures/Hills/"))
        assertEquals(expected(media, people, named, both), index.present(both))
        val dated = chips.copy(dateWindow = SearchDateWindow(2_000L, 3_000L))
        assertEquals(expected(media, people, named, dated), index.present(dated))
        assertEquals("without chips everyone with a photo here", setOf("ada", "bo", "clip"),
            index.present(LocalSearchFacets()).named)
    }

    @Test fun aReviewedPathCountsByTheMatchersOwnRules() {
        val clean = photo(1, "Pictures/Twin/")
        val twinA = photo(2, "Pictures/Twin/")
        val twinB = photo(3, "Pictures/Twin/").copy(name = twinA.name)
        val card = photo(4, "Pictures/Twin/", volume = "1234-5678")
        val media = listOf(clean, twinA, twinB, card)
        val people = listOf(PersonEntry(1L, "Twice claimed", setOf(twinA.absolutePath)),
            PersonEntry(2L, "On the card", setOf(card.absolutePath)), PersonEntry(3L, "Clean", setOf(clean.absolutePath)))
        val chips = LocalSearchFacets(albumLocations = setOf(album("Pictures/Twin/"), album("Pictures/Twin/", "1234-5678")))
        val present = buildPeoplePhotoIndex(media, people, emptyMap()).present(chips)
        assertEquals(PeoplePresent(setOf(3L), emptySet()), present)
        assertEquals(expected(media, people, emptyMap(), chips), present)
        // A roster with a doubled id proves nothing about anyone in it.
        val doubled = people + PersonEntry(3L, "Clean again", setOf(clean.absolutePath))
        assertEquals(PeoplePresent(emptySet(), emptySet()),
            buildPeoplePhotoIndex(media, doubled, emptyMap()).present(chips))
        assertEquals(emptySet<Long>(), expected(media, doubled, emptyMap(), chips).imported)
    }

    @Test fun onlyAlbumsThatShowSomebodyAreOfferedWithHowManyPeople() {
        val media = listOf(photo(1, "Pictures/Harbour/"), photo(2, "Pictures/Harbour/"), photo(3, "Pictures/Harvest/"))
        val index = buildPeoplePhotoIndex(media, listOf(PersonEntry(1L, "Mila", setOf(media[0].absolutePath))),
            mapOf("ada" to setOf(media[0].uri, media[1].uri)))
        val offered = index.suggestions("har", LocalSearchFacets()).single()
        assertEquals("Pictures/Harbour/", offered.source.albumRelativePath)
        assertEquals(2, offered.inside!!.people)
        assertTrue(index.suggestions("har", LocalSearchFacets(albumLocations = setOf(album("Pictures/Harbour/")))).isEmpty())
    }

    @Test fun anAlbumOffersThePeopleItsChipShowsNextToADateChip() {
        val media = listOf(photo(1, "Pictures/Harbour/"), photo(2, "Pictures/Harbour/"), photo(3, "Pictures/Harvest/"))
            .map { it.copy(takenAtMillis = it.id * 1_000L) }
        val index = buildPeoplePhotoIndex(media, emptyList(),
            mapOf("ada" to setOf(media[0].uri), "bo" to setOf(media[1].uri), "cas" to setOf(media[2].uri)))
        val dated = LocalSearchFacets(dateWindow = SearchDateWindow(2_000L, 3_000L))
        val offered = index.suggestions("har", dated).single()
        assertEquals("Harvest has nobody in that time", "Pictures/Harbour/", offered.source.albumRelativePath)
        assertEquals(1, offered.inside!!.people)
        val second = index.suggestions("har", LocalSearchFacets(albumLocations = setOf(album("Pictures/Harbour/")))).single()
        assertEquals("albums add up", 1, second.inside!!.people)
        assertEquals("Pictures/Harvest/", second.source.albumRelativePath)
    }

    @Test fun peopleNarrowingEqualsThePeopleInTheChipFilteredPhotosAt150k() {
        val media = (1L..150_000L).map { photo(it, "Pictures/Album${it % 400}/", video = it % 23 == 0L) }
        // Deterministic spread: some people in one album, some in many, some in none of the chosen ones.
        val people = (1L..30L).map { id -> PersonEntry(id, "Person $id",
            (0L until 40L * id).map { media[((it * 7_919L * id + id) % media.size).toInt()].absolutePath }.toSet()) } +
            PersonEntry(31L, "One album", setOf(media[4].absolutePath, media[404].absolutePath))
        val named = (1..30).associate { n -> "key-$n" to
            (0 until 30 * n).map { media[(it * 104_729L % (media.size / n)).toInt()].uri }.toSet() } +
            ("one-album" to setOf(media[9].uri, media[409].uri)) + ("nobody" to emptySet())
        val start = System.nanoTime()
        val index = buildPeoplePhotoIndex(media, people, named)
        val built = System.nanoTime()
        val chipSets = listOf(setOf(5), setOf(10), setOf(5, 10, 399), setOf(77)).map { albums ->
            LocalSearchFacets(albumLocations = albums.mapTo(HashSet()) { album("Pictures/Album$it/") })
        }
        val answers = chipSets.map { index.present(it) }
        val answered = System.nanoTime()
        index.suggestions("album12", LocalSearchFacets())
        val suggested = System.nanoTime()
        // Informational only: no machine-specific cutoff (R-CHECKS earn their keep).
        println("People album index 150k: build ${(built - start) / 1_000_000} ms, ${chipSets.size} chip sets " +
            "${(answered - built) / 1_000_000} ms, suggestions ${(suggested - answered) / 1_000_000} ms")
        chipSets.zip(answers).forEach { (chips, answer) -> assertEquals(expected(media, people, named, chips), answer) }
        // media[4] is id 5: Album5. media[9] is id 10: Album10.
        assertTrue(31L in answers[0].imported && 31L !in answers[1].imported)
        assertTrue("one-album" in answers[1].named && "one-album" !in answers[0].named)
        assertTrue(answers.none { "nobody" in it.named })
        assertTrue("the chips leave some people out", answers.any { it.imported.size < people.size })
    }
}
