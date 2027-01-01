package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featureplaces.PlaceAtlas
import nl.atlas.gallery.featureplaces.PlaceAtlasTest
import nl.atlas.gallery.featureplaces.SameSpotCoordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PLACE-SEARCH (#2553) on the shipped list of places. Invented people and an invented library. */
class SearchPlacesTest {
    private class Visit(val count: Int, val lat: Double?, val lon: Double, val folder: String = "DCIM/Camera/")

    private val visits = linkedMapOf(
        "home" to Visit(40, 52.0907, 5.1214),
        "paris" to Visit(9, 48.8584, 2.2945),
        "amsterdam" to Visit(8, 52.3600, 4.8852),
        "nice" to Visit(5, 43.6959, 7.2712),
        "texel" to Visit(4, 53.0550, 4.7970),
        "zeist" to Visit(4, 52.0880, 5.2330),
        "paris, texas" to Visit(3, 33.6609, -95.5555),
        "best" to Visit(3, 51.5100, 5.3950),
        "new york" to Visit(3, 40.7580, -73.9855),
        "album" to Visit(6, null, 0.0, "Pictures/Paris 2015/"),
        "nowhere" to Visit(5, null, 0.0))
    private val library = ArrayList<MediaRecord>()
    private val rows = HashMap<String, Set<String>>()
    private val spots = HashMap<Long, SameSpotCoordinate>()
    init {
        visits.entries.forEach { (name, visit) ->
            rows[name] = (1..visit.count).mapTo(HashSet()) {
                val id = library.size + 1L
                library.add(MediaRecord(id, "content://$id", "IMG_$id.jpg", visit.folder, 1, id * 86_400_000, id % 5 == 0L))
                visit.lat?.let { lat -> spots[id] = SameSpotCoordinate.of(lat, visit.lon)!! }
                "content://$id"
            }
        }
    }
    private fun photos(vararg names: String) = names.flatMapTo(HashSet()) { rows.getValue(it) }

    private val places = SearchPlaces.of(library, PlaceAtlasTest.atlas) { spots[it.id] }
    private val people = SearchPeople(
        listOf(SearchPerson("p1", "Lotte de Vries"), SearchPerson("p2", "Nora"), SearchPerson("p3", "Paris Visser"), SearchPerson("p4", "Lotte Bakker")),
        PersonGroupState(mapOf("p1" to PersonGroups("Friend", setOf("University")), "p2" to PersonGroups("Mother", setOf("Family")))),
        places = places)

    private val noParis = SearchPeople(people.named.filter { it.key != "p3" }, places = places)

    /** What was read: people and groups, then places, then the words left. */
    private fun read(typed: String): String? = people.read(typed)?.let { read ->
        listOf((read.people.map { key -> people.named.first { it.key == key }.name } + read.groups.map(people::labelOf)).joinToString("+"),
            read.places.joinToString("+") { places.labelOf(it) + if (places.place(it)!!.kind == PlaceAtlas.Kind.TOWN) "" else "/" + places.place(it)!!.kind },
            read.text).joinToString("|")
    }
    private fun found(typed: String): Set<String> = noParis.read(typed)!!.places.single().let(places::photos)

    @Test fun myFamilyInParis() {
        assertEquals("Family|Paris|", read("my family in Paris"))
        assertEquals("University|Amsterdam|", read("university friends in Amsterdam"))
        assertEquals("Family|Paris|", read("mijn familie in Parijs"))
        assertEquals("Lotte|Paris|standing park", read("Lotte standing in Paris park").toString().replace("in ", ""))
        assertEquals("|Paris|beach 2019", read("photos in Paris at the beach 2019")?.replace("at the ", ""))
        assertEquals("Lotte de Vries|New York|", read("Lotte de Vries in New York"))
        assertEquals("|Amsterdam+Paris|", read("Amsterdam or in Paris")?.let { it.split("|").let { p -> "${p[0]}|${p[1].split("+").sorted().joinToString("+")}|${p[2]}" } })
    }

    @Test fun aPlaceIsItsTownRegionCountryAndIsland() {
        assertEquals(photos("paris", "album"), found("Paris"))
        assertEquals(photos("paris", "nice", "album"), found("in Frankrijk"))
        assertEquals(photos("paris", "nice", "album"), found("France"))
        assertEquals(photos("texel"), found("op Texel"))
        assertEquals("only one place is called Texel", 1, places.all.count { "texel" in it.spellings })
        assertEquals(photos("amsterdam", "texel"), found("Noord-Holland"))
        assertEquals(photos("amsterdam", "texel"), found("in noord holland"))
        assertTrue(found("Holland").containsAll(photos("home", "amsterdam", "texel", "zeist", "best")))
        assertEquals(photos("new york"), found("in New York"))
    }

    @Test fun theTownIsMeantRatherThanTheProvinceAroundIt() {
        assertEquals(photos("home"), found("Utrecht"))
        assertEquals("both can be chosen", listOf(PlaceAtlas.Kind.TOWN, PlaceAtlas.Kind.REGION),
            places.suggest("utrecht").map { it.place.kind })
        assertTrue(places.photos(places.suggest("utrecht")[1].place.id).containsAll(photos("home", "zeist")))
    }

    @Test fun theSecondNameSaysWhichOne() {
        assertEquals(photos("paris, texas"), found("Paris, Texas"))
        assertEquals("||Paris", listOf("", "", places.labelOf(noParis.read("Paris Texas")!!.places.single())).joinToString("|"))
        assertEquals(photos("paris", "album"), found("Paris France"))
        assertEquals(photos("paris", "album"), found("Parijs, Frankrijk"))
        assertEquals("Family|Paris|2019", read("family in Paris, France 2019"))
    }

    @Test fun anOrdinaryWordIsAPlaceOnlyWhereItCanBeNothingElse() {
        assertNull(read("nice weather"))
        assertNull(read("best photos"))
        assertEquals("Family||nice", read("nice family"))
        assertEquals("|Nice|", read("in Nice"))
        assertEquals("Family|Nice|2019", read("family in Nice 2019"))
        assertEquals("|Best|", read("photos from Best"))
        assertNull(read("in nice weather"))
        assertNull(read("the best"))
        assertEquals("offered while it is typed", listOf("Nice"), places.suggest("nice").map { it.place.label })
    }

    @Test fun aPersonGoesBeforeAPlaceUnlessItIsWhereSomebodyIs() {
        assertEquals("Paris Visser||", read("Paris Visser"))
        assertEquals("Paris Visser||", read("paris"))
        assertEquals("Lotte|Paris|", read("Lotte in Paris"))
        assertNull("nowhere without a photo", people.read("Berlin"))
        assertNull("without Paris is not Paris", people.read("beach without Amsterdam"))
    }

    @Test fun whileTyping() {
        assertEquals(listOf("Amsterdam"), places.suggest("ams").map { it.place.label })
        assertEquals("", places.suggest("in ams").first().remainder)
        assertEquals("my family", places.suggest("my family in ams").first().remainder)
        assertEquals("New York", places.suggest("new yo").first().place.label)
        assertEquals(emptyList<PlaceMatch>(), places.suggest("amsterdam", places.all.filter { it.label == "Amsterdam" }.mapTo(HashSet()) { it.id }))
        assertEquals(emptyList<PlaceMatch>(), places.suggest("berl"))
        assertEquals("North Holland, The Netherlands", places.suggest("amsterdam").first().place.detail)
        assertEquals("Country", places.suggest("frankrijk").first().place.detail)
    }

    @Test fun whereYouWereLatelyIsNotWhereYouLive() {
        assertEquals(listOf("Paris, France", "New York", "Best", "Paris, United States", "Zeist", "Texel"),
            places.lately.map { it.label + if (it.label == "Paris") ", " + it.within!!.substringAfterLast(", ") else "" })
    }

    @Test fun whatIsNotKnownIsSaid() {
        val berlin = setOf("place:2950159:Berlin")
        assertEquals("No photos with a location in Berlin", places.whyNone(berlin))
        assertNull(places.whyNone(people.read("Amsterdam")!!.places))
        assertEquals("Atlas may not see where photos were taken", SearchPlaces.unknown(PlacesKnown.NoAccess).whyNone(berlin))
        assertEquals(emptySet<String>(), places.photos(berlin.single()))
        assertTrue(isPlaceId(berlin.single()))
        assertFalse(isPlaceId("group:label:berlin") || isPlaceId("place:12:"))
        listOf("family in Paris", "zomer in Parijs", "around Utrecht").forEach { assertTrue(it, places.mayAskFor(it)) }
        listOf("a dog in the park", "Paris", "in 2019", "beach", "in").forEach { assertFalse(it, places.mayAskFor(it)) }
    }

    @Test fun thePlaceIsAlwaysBesideThePeople() {
        val nora = places.all.let { photos("paris").take(3).toSet() + photos("home").take(2) }
        val lotte = photos("paris").drop(3).take(2).toSet() + photos("nice").take(1)
        val map = mapOf("p1" to lotte, "p2" to nora)
        fun ask(facets: LocalSearchFacets) = searchWithFacets(library, emptyList(), facets,
            nativePersonUris = people.withPlacePhotos(map, facets)).mapTo(HashSet()) { it.uri }
        val paris = places.suggest("paris").first().place.id
        val nice = places.suggest("nice").first().place.id
        assertEquals(photos("paris").intersect(nora), ask(LocalSearchFacets(nativePersonKeys = setOf("p2"), placeIds = setOf(paris))))
        assertEquals((nora + lotte).intersect(photos("paris")), ask(LocalSearchFacets(nativePersonKeys = setOf("p1", "p2"),
            peopleMode = SearchPeopleMode.EITHER, placeIds = setOf(paris))))
        assertEquals(photos("paris", "album", "nice"), ask(LocalSearchFacets(placeIds = setOf(paris, nice))))
        assertEquals(emptySet<String>(), searchWithFacets(library, emptyList(), LocalSearchFacets(placeIds = setOf(paris))).toSet())
    }

    @Test fun aLargeLibraryIsRead() {
        val random = java.util.Random(7)
        val towns = List(400) { SameSpotCoordinate.of(36 + random.nextDouble() * 20, -5 + random.nextDouble() * 25)!! }
        val many = (1L..150_000L).map { MediaRecord(it, "content://m/$it", "a.jpg", "DCIM/", 1, it, false) }
        val start = System.nanoTime()
        val large = SearchPlaces.of(many, PlaceAtlasTest.atlas) { record ->
            towns[(record.id % 400).toInt()].let { SameSpotCoordinate.of(it.latitude + (record.id % 37) * 1e-3, it.longitude) } }
        val read = System.nanoTime()
        repeat(20) { large.suggest("my family in am"); large.claims(listOf("in", "amsterdam"), BooleanArray(2)) }
        val asked = System.nanoTime()
        println("150,000 photos: ${(read - start) / 1_000_000} ms, ${large.all.size} places, a letter ${(asked - read) / 20_000_000.0} ms")
        assertTrue((read - start) / 1_000_000 < 20_000)
    }
}
