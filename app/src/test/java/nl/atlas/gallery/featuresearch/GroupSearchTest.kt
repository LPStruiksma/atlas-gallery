package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** GROUPS-1C (#2519): first names, double names, roles and associations in the words of a search. */
class GroupSearchTest {
    private val vries = SearchPerson("p1", "Lotte de Vries")
    private val bakker = SearchPerson("p2", "Lotte Bakker")
    private val peters = SearchPerson("p3", "Lotte Marie Peters-Smit")
    private val annemarie = SearchPerson("p4", "Anne-Marie van den Berg")
    private val anne = SearchPerson("p5", "Anne Jansen")
    private val tom = SearchPerson("p6", "Tom de Vries")
    private val ingrid = SearchPerson("p7", "Ingrid Lotte")
    private val june = SearchPerson("p8", "June Bakker")
    private val paris = SearchPerson("p9", "Paris Visser")
    private val all = listOf(vries, bakker, peters, annemarie, anne, tom, ingrid, june, paris)
    private val roles = PersonGroupState(mapOf(
        annemarie.key to PersonGroups("Mother", setOf("Family")),
        tom.key to PersonGroups("Father", setOf("Family", "Work")),
        anne.key to PersonGroups("Sister", setOf("Family")),
        ingrid.key to PersonGroups("Wife", setOf("Rowing Club")),
        bakker.key to PersonGroups(null, setOf("University")),
        june.key to PersonGroups("Friend", setOf("University", "Rowing Club"))))
    private val search = SearchPeople(all, roles)

    private fun who(typed: String, people: SearchPeople = search): Set<String>? = people.read(typed)?.let { read ->
        read.people.map { key -> people.named.first { it.key == key }.name }.toSet() +
            read.groups.map { id -> people.labelOf(id) + people.group(id)!!.members.size }
    }
    private fun left(typed: String) = search.read(typed)?.text

    @Test fun aFirstNameIsEverybodyWhoseNameBeginsWithIt() {
        assertEquals(setOf("Lotte3"), who("Lotte standing in a park"))
        assertEquals("standing in a park", left("Lotte standing in a park"))
        assertEquals("not Ingrid Lotte, whose name only ends with it",
            listOf(bakker, vries, peters), search.group("group:name:lotte")!!.members)
        assertEquals(setOf("Lotte Bakker"), who("lotte bakker"))
        assertEquals(setOf("Lotte de Vries"), who("Lotte Vries 2019"))
        assertEquals("2019", left("Lotte Vries 2019"))
        assertEquals("one Tom", setOf("Tom de Vries"), who("Tom's birthday"))
        assertEquals("birthday", left("Tom's birthday"))
    }

    @Test fun aListOfPeopleIsSearchedByRoleAndAssociation() {
        val fam = setOf(annemarie.key, tom.key, anne.key)
        for (typed in listOf("fam", "Family", "my family")) assertEquals(typed, fam, search.withLabelLike(typed))
        assertEquals("the second word too", setOf(ingrid.key, june.key), search.withLabelLike("club"))
        assertEquals("another word for it", setOf(annemarie.key), search.withLabelLike("mum"))
        assertEquals("one letter says nothing", emptySet<String>(), search.withLabelLike("f"))
        assertEquals("nor does a part inside a word", emptySet<String>(), search.withLabelLike("mily"))
        assertEquals(setOf(tom.key), search.among(listOf(tom, bakker)).withLabelLike("family"))
    }

    @Test fun whatBelongsToSomebodyWhoIsChosenAlreadyStaysInTheWords() {
        val june = setOf(june.key)
        assertEquals("shoulders", left("on June's shoulders"))
        assertNull("the search asks for her already", search.read("on June\u2019s shoulders", june))
        assertEquals("somebody else is still read", setOf(tom.key), search.read("Tom on June's shoulders", june)!!.people)
        assertEquals("June's shoulders", search.read("Tom on June's shoulders", june)!!.text)
        assertEquals("her name alone adds nothing to look for", "2019", search.read("June Bakker 2019", june)!!.text)
    }

    @Test fun aSurnameIsEverybodyWhoHasIt() {
        assertEquals(setOf("Vries2"), who("vries"))
        assertEquals(setOf("de Vries2"), who("de vries"))
        assertEquals(setOf("Ingrid Lotte"), who("Ingrid"))
        assertEquals("a middle name finds somebody too", setOf("Lotte Marie Peters-Smit"), who("Peters"))
        assertEquals(setOf("Lotte Marie Peters-Smit"), who("lotte marie"))
        assertEquals(setOf("Lotte Marie Peters-Smit"), who("peters smit"))
    }

    @Test fun aDoubleNameIsFoundHoweverItIsJoined() {
        for (typed in listOf("Anne-Marie", "anne marie", "Annemarie", "Anne Marie van den Berg", "annemarie berg"))
            assertEquals(typed, setOf("Anne-Marie van den Berg"), who(typed))
        assertEquals("Anne begins both names", setOf("Anne2"), who("Anne"))
        assertNull("no word of a name", who("marieke"))
        assertNull("half a word is offered, never read", who("Lot in the park"))
    }

    @Test fun aFullNameIsThatOnePerson() {
        val people = SearchPeople(listOf(SearchPerson("a", "Eva Bos"), SearchPerson("b", "Eva Bos Kramer"), SearchPerson("c", "Eva")))
        assertEquals(setOf("Eva Bos"), who("eva bos", people))
        assertEquals("a first name alone is everybody, also with somebody who has no other",
            setOf("Eva3"), who("eva", people))
        val twins = SearchPeople(listOf(SearchPerson("a", "Eva Bos"), SearchPerson("b", "Eva Bos")))
        assertEquals(setOf("Eva Bos2"), who("eva bos", twins))
    }

    @Test fun aPlaceOrAThingIsNotAPerson() {
        assertNull(who("in Paris"))
        assertEquals(setOf("Lotte3"), who("Lotte in Paris"))
        assertEquals("Paris", left("Lotte in Paris"))
        assertEquals(setOf("Paris Visser"), who("Paris at the beach"))
        val rose = SearchPeople(listOf(SearchPerson("r", "Rose")))
        assertNull(who("a rose", rose))
        assertNull(who("the rose garden", rose))
        assertEquals(setOf("Rose"), who("rose", rose))
        assertNull("a month and its year", who("June 2019"))
        assertEquals(setOf("June Bakker"), who("June on the beach"))
        assertNull(who("without Lotte"))
        assertEquals(setOf("Lotte Bakker"), who("Lotte Bakker without Tom"))
        assertEquals("without Tom", left("Lotte Bakker without Tom"))
    }

    @Test fun aRoleAndAnAssociationAreReadInTwoLanguages() {
        assertEquals(setOf("Family3"), who("my family in Paris"))
        assertEquals("Paris", left("my family in Paris"))
        assertEquals(setOf("Family3"), who("mijn familie in Parijs"))
        for (typed in listOf("mom", "my mother", "mijn moeder", "mama")) assertEquals(typed, setOf("Mother1"), who(typed))
        assertEquals(setOf("Parents2"), who("my parents at the beach"))
        assertEquals("beach", left("my parents at the beach"))
        assertEquals(setOf("Wife1"), who("mijn vrouw op het strand"))
        assertEquals("strand", left("mijn vrouw op het strand"))
        assertNull("any woman", who("vrouw op een paard"))
        assertNull("any mother", who("a mother with a child"))
    }

    @Test fun friendsOfAnAssociationAreItsPeople() {
        for (typed in listOf("university friends in Amsterdam", "friends from university in Amsterdam",
            "universiteitsvrienden in Amsterdam", "vrienden van de universiteit in Amsterdam",
            "people in University in Amsterdam", "my uni friends in Amsterdam", "University in Amsterdam")) {
            assertEquals(typed, setOf("University2"), who(typed))
            assertEquals(typed, "Amsterdam", left(typed))
        }
        assertEquals(setOf("Rowing Club2"), who("rowing club 2019"))
        assertEquals("one word is enough for a long one", setOf("Rowing Club2"), who("my rowing friends"))
        assertNull("a thing", who("university building"))
        assertNull("a thing", who("work laptop"))
        assertEquals(setOf("Work1"), who("my work friends"))
    }

    @Test fun severalPeopleAreTogetherUnlessTheWordsSayOr() {
        val both = search.read("Lotte and Tom at the beach 2019")!!
        assertEquals(setOf("Lotte3", "Tom de Vries"), who("Lotte and Tom at the beach 2019"))
        assertFalse(both.either)
        assertEquals("beach 2019", both.text)
        assertTrue(search.read("Tom or Ingrid")!!.either)
        assertTrue(search.read("Tom of Ingrid")!!.either)
        assertFalse(search.read("Tom with Ingrid")!!.either)
        val videos = search.read("videos of my family")!!
        assertTrue(videos.videos)
        assertEquals("", videos.text)
        assertEquals("", left("show me all photos of Tom"))
        assertEquals(SearchMediaKind.VIDEOS, LocalSearchFacets(text = "videos of my family").withPeople(videos).kind)
    }

    @Test fun groupsAreOfferedWhileTyping() {
        fun offered(typed: String) = search.suggest(typed).map { it.group.title }
        assertEquals(listOf("Everyone called Lotte"), offered("lot"))
        assertEquals("standing in a park", search.suggest("lotte standing in a park").single().remainder)
        assertEquals(listOf("People in Family"), offered("fam"))
        assertEquals("", search.suggest("my fam").single().remainder)
        assertEquals(listOf("People in University"), offered("univ"))
        assertEquals("", search.suggest("university frie").single().remainder)
        assertEquals(listOf("Mother"), offered("mam"))
        assertEquals(listOf("Parents"), offered("paren"))
        assertEquals(listOf("Everyone called de Vries"), offered("vries"))
        assertEquals(listOf("Everyone called Anne"), offered("ann"))
        assertEquals("nothing for a small word", emptyList<String>(), offered("in the"))
        assertEquals(emptyList<String>(), search.suggest("fam", chosen = setOf("group:label:family")).map { it.group.title })
        assertEquals("Lotte Bakker, Lotte de Vries and Lotte Marie Peters-Smit", search.suggest("lotte").single().group.who)
    }

    @Test fun aPersonAndAnAssociationWithOneNameAreTwoChoices() {
        val people = SearchPeople(listOf(SearchPerson("a", "Ajax"), tom), PersonGroupState(mapOf(tom.key to PersonGroups(null, setOf("Ajax")))))
        assertEquals(listOf("People in Ajax"), people.suggest("aja").map { it.group.title })
        assertEquals(listOf("Ajax"), matchPeopleByName(people.named, "aja").map { it.person.name })
    }

    @Test fun aGroupFollowsItsPeopleAndIsNeverForgotten() {
        val id = search.read("my family")!!.groups.single()
        val hidden = SearchPeople(all - anne, roles)
        assertEquals("somebody who may not be shown is not in it", listOf(annemarie, tom), hidden.group(id)!!.members)
        val nobody = SearchPeople(all)
        assertNull(nobody.group(id))
        assertEquals("Family", nobody.labelOf(id))
        assertEquals("Nobody has Family as a role or association any more", nobody.whyNobody(setOf(id)))
        assertNull(search.whyNobody(setOf(id)))
        val reading = SearchPeople(all, null)
        assertFalse(reading.knows(id))
        assertNull(reading.whyNobody(setOf(id)))
        assertTrue("a first name needs no file", reading.knows("group:name:lotte"))
        assertEquals("Your roles and associations could not be read", SearchPeople(all, null, unreadable = true).whyNobody(setOf(id)))
    }

    @Test fun theirPhotosCountOnceAndTwoGroupsAreTwoConditions() {
        val media = (1L..5L).map { MediaRecord(it, "content://$it", "IMG_$it.jpg", "DCIM/", 1, 1, false) }
        fun uris(vararg n: Int) = n.map { "content://$it" }.toSet()
        val photos = mapOf(annemarie.key to uris(1, 2), tom.key to uris(2, 3), anne.key to uris(3),
            bakker.key to uris(3, 4), june.key to uris(5))
        fun found(facets: LocalSearchFacets) = searchWithFacets(media, emptyList(), facets,
            nativePersonUris = search.withGroupPhotos(photos, facets.groupIds)).map { it.id }
        val family = "group:label:family"
        val university = "group:label:university"
        assertEquals(listOf(1L, 2L, 3L), found(LocalSearchFacets(groupIds = setOf(family))))
        assertEquals(listOf(3L), found(LocalSearchFacets(groupIds = setOf(family, university))))
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), found(LocalSearchFacets(groupIds = setOf(family, university),
            peopleMode = SearchPeopleMode.EITHER)))
        assertEquals(listOf(2L), found(LocalSearchFacets(groupIds = setOf(family), nativePersonKeys = setOf(annemarie.key, tom.key))))
        assertEquals("a group of nobody finds nothing", emptyList<Long>(),
            found(LocalSearchFacets(groupIds = setOf("group:label:neighbours"))))
        assertEquals(setOf(annemarie.key, tom.key, anne.key), search.needed(LocalSearchFacets(groupIds = setOf(family))))
    }
}
