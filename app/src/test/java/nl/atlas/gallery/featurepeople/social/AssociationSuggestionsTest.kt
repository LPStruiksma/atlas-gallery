package nl.atlas.gallery.featurepeople.social

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.random.Random
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** PEOPLE-GROUPS-2 (#2548): which association fits somebody, and above all when none does. Invented people. */
class AssociationSuggestionsTest {
    private val token = CoOccurrenceToken("epoch", "model", "1")

    /** One photo or video of these people; [frame] places somebody in a frame of a video. */
    private class Shot(val day: Int, val people: List<String>, val hour: Int = 12, val frames: Boolean = false, val dated: Boolean = true)

    private fun company(shots: List<Shot>, hidden: Set<String> = emptySet()): CompanyDays {
        val rows = shots.flatMapIndexed { i, shot ->
            shot.people.mapIndexed { n, person ->
                CoOccurrenceRow(token, person, "media-%05d".format(i), "r", if (shot.frames) CoOccurrenceMedia.VIDEO else CoOccurrenceMedia.PHOTO,
                    if (!shot.dated) null else LocalDateTime.of(2024, 1, 1, shot.hour, 0).plusDays(shot.day.toLong())
                        .toInstant(ZoneOffset.UTC).toEpochMilli(),
                    if (shot.frames) n * 1_000L else null, CoOccurrenceProvenance.MATCHED)
            }
        }
        val graph = CoOccurrenceGraph.build(CoOccurrenceSnapshot(token, rows))
        return (graph.company(token, ZoneOffset.UTC, hidden) as CoOccurrenceResult.Available).value
    }

    private fun groups(vararg of: Pair<String, String>) = PersonGroupState(of.groupBy({ it.first }, { it.second })
        .mapValues { PersonGroups(groups = it.value.toSet()) })

    private val rowing = groups("ann" to "Rowing", "bo" to "Rowing")

    @Test fun somebodyWhoIsAlwaysWithRowersIsOfferedRowing() {
        val seen = company(listOf(Shot(1, listOf("cas", "ann")), Shot(2, listOf("cas", "bo", "ann")),
            Shot(3, listOf("cas", "bo")), Shot(4, listOf("cas", "dee"))))
        assertEquals(listOf(AssociationSuggestion("Rowing", 3, 4, listOf("ann", "bo"))), AssociationSuggestions.of("cas", rowing, seen))
        assertEquals("not again", emptyList<AssociationSuggestion>(), AssociationSuggestions.of("cas", rowing, seen, setOf("rowing")))
        assertEquals("they have it", emptyList<AssociationSuggestion>(),
            AssociationSuggestions.of("cas", groups("ann" to "Rowing", "bo" to "Rowing", "cas" to "rowing"), seen))
    }

    @Test fun manyPhotosOfOneDayAreOneDay() {
        val party = List(40) { Shot(1, listOf("cas", if (it % 2 == 0) "ann" else "bo")) }
        assertEquals(1, company(party).of.getValue("cas").size)
        assertTrue(AssociationSuggestions.of("cas", rowing, company(party)).isEmpty())
        val night = company(listOf(Shot(1, listOf("cas", "ann"), hour = 23), Shot(2, listOf("cas", "bo"), hour = 2)))
        assertEquals("one night", listOf(setOf("ann", "bo")), night.of["cas"])
        val undated = company(List(9) { Shot(it, listOf("cas", "ann", "bo"), dated = false) })
        assertEquals("nobody knows how many days", 1, undated.of.getValue("cas").size)
    }

    @Test fun togetherInOneVideoCountsAlsoInDifferentFrames() =
        assertEquals(listOf(setOf("ann")), company(listOf(Shot(1, listOf("cas", "ann"), frames = true))).of["cas"])

    @Test fun theDaysAreThoseOfThePeopleInTheReason() {
        val club = groups("ann" to "Rowing", "bo" to "Rowing", "dee" to "Rowing")
        val two = List(2) { Shot(it, listOf("cas", "ann", "bo")) }
        assertEquals("one day with Dee is chance", emptyList<AssociationSuggestion>(),
            AssociationSuggestions.of("cas", club, company(two + Shot(2, listOf("cas", "dee")))))
        assertEquals(listOf(AssociationSuggestion("Rowing", 3, 4, listOf("ann", "bo"))),
            AssociationSuggestions.of("cas", club, company(two + Shot(2, listOf("cas", "ann")) + Shot(3, listOf("cas", "dee")))))
    }

    @Test fun aHiddenPhotoSaysNothing() {
        val shots = List(3) { Shot(it, listOf("cas", "ann", "bo")) }
        assertEquals(3, AssociationSuggestions.of("cas", rowing, company(shots)).single().days)
        assertEquals(2, company(shots, setOf("media-00001")).of.getValue("cas").size)
        assertTrue(AssociationSuggestions.of("cas", rowing, company(shots, setOf("media-00001"))).isEmpty())
    }

    @Test fun oneFriendInTheClubSaysNothingAboutSomebody() {
        val days = List(10) { Shot(it, listOf("cas", "ann")) } + Shot(11, listOf("cas", "bo"))
        assertTrue(AssociationSuggestions.of("cas", rowing, company(days)).isEmpty())
        assertTrue("nor a club of one", !AssociationSuggestions.possible(groups("ann" to "Rowing")))
        assertTrue(AssociationSuggestions.possible(rowing))
    }

    /** The partner and the child are on every photo. They are family; the people beside them need not be. */
    @Test fun thoseWhoAreAlwaysThereDoNotMakeEverybodyFamily() {
        val state = groups("partner" to "Family", "child" to "Family", "ann" to "Rowing", "bo" to "Rowing", "dee" to "Work", "eve" to "Work")
        val shots = (0 until 24).flatMap { day ->
            val there = listOf("partner", "child") + if (day % 2 == 0) listOf("ann", "bo", "cas") else listOf("dee", "eve")
            listOf(Shot(day, there), Shot(day, there.takeLast(2)))
        }
        assertEquals(listOf("Rowing"), AssociationSuggestions.of("cas", state, company(shots)).map { it.label })
    }

    /**
     * Made-up lives of four circles, with the owner, a partner and a child who are at [always] in ten
     * of it whoever is there, and one birthday with everybody mixed in every [mix] days. Partner and
     * child count as family; three of each circle have their association, the rest is asked about.
     */
    private fun lives(seeds: IntRange, always: Int, mix: Int): Triple<Int, Int, Double> {
        var offered = 0; var right = 0; var could = 0
        for (seed in seeds) {
            val random = Random(seed)
            val circles = mapOf("Family" to 9, "University" to 11, "Rowing" to 7, "Work" to 6)
                .mapValues { (name, size) -> List(size) { "$name-$it" } }
            val shots = ArrayList<Shot>()
            for (day in 0 until 160) {
                val mixed = random.nextInt(mix) == 0
                val from = if (mixed) circles.values.flatten() else circles.values.random(random)
                val there = from.shuffled(random).take(if (mixed) 10 else 3 + random.nextInt(4)) +
                    listOf("owner", "partner", "child").filter { random.nextInt(10) < always }
                repeat(8) { shots += Shot(day, there.shuffled(random).take(2 + random.nextInt(3))) }
            }
            val seen = company(shots)
            val known = circles.flatMap { (name, people) -> people.take(3).map { it to name } } +
                listOf("partner" to "University", "partner" to "Family", "child" to "Family")
            val state = groups(*known.toTypedArray())
            for ((name, people) in circles) for (person in people.drop(3)) {
                val got = AssociationSuggestions.of(person, state, seen)
                offered += got.size; right += got.count { it.label == name }
                if (seen.of[person].orEmpty().size >= 5) could++
            }
            offered += AssociationSuggestions.of("owner", state, seen).size
        }
        println("always $always, mixed 1 in $mix: offered $offered, right $right, of $could people")
        return Triple(offered, right, right.toDouble() / could)
    }

    @Test fun inMadeUpLivesNearlyEverySuggestionIsRightAndMostPeopleGetTheirs() {
        for ((always, mix) in listOf(0 to 12, 2 to 12, 3 to 12, 4 to 12, 7 to 12, 9 to 12, 7 to 5)) {
            val (offered, right, found) = lives(301..315, always, mix)
            assertTrue("always $always, mixed 1 in $mix: right $right of $offered", right >= offered * 0.97)
            assertTrue("always $always, mixed 1 in $mix: found $found", found >= 0.4)
        }
    }
}
