package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1756: a picked group is a union over its members, resolved under the current grant. */
class GroupFacetSearchTest {
    private fun photo(id: Long, folder: String = "DCIM/Camera/") =
        MediaRecord(id, "content://media/external/images/media/$id", "IMG_$id.jpg", folder, 100, 0L, false)

    private val media = (1L..5L).map { photo(it) }
    private val state = PersonGroupState(mapOf(
        "ann" to PersonGroups("Partner", setOf("University")),
        "bob" to PersonGroups(groups = setOf("University")),
        "cy" to PersonGroups("Family")
    ))
    private val urisByPerson = mapOf(
        "ann" to setOf(media[0].uri, media[1].uri),
        "bob" to setOf(media[1].uri, media[2].uri),
        "cy" to setOf(media[3].uri)
    )

    private fun groupUris(label: String, authorized: Set<String>, current: Set<String> = media.map { it.uri }.toSet()) =
        mapOf(label to state.authorizedGroupMediaUris(label, authorized, urisByPerson, current))

    private fun search(filters: LocalSearchFacets, groupUris: Map<String, Set<String>>) =
        searchWithFacets(media, emptyList(), filters, mediaVolumeOf = { it.volumeName },
            groupMediaUris = groupUris).map { it.id }

    @Test fun groupResultIsTheDeduplicatedUnionOfItsAuthorizedMembers() {
        val f = LocalSearchFacets(groupLabels = setOf("University"))
        assertEquals(listOf(1L, 2L, 3L), search(f, groupUris("University", setOf("ann", "bob", "cy"))))
        // Access to bob revoked: his photos leave the group result.
        assertEquals(listOf(1L, 2L), search(f, groupUris("University", setOf("ann", "cy"))))
        assertTrue(search(f, groupUris("University", emptySet())).isEmpty())
    }

    @Test fun relationshipIsSearchableLikeAGroup() {
        val f = LocalSearchFacets(groupLabels = setOf("Family"))
        assertEquals(listOf(4L), search(f, groupUris("Family", setOf("cy"))))
    }

    @Test fun unresolvedGroupFailsClosedAndTextStillNarrows() {
        assertTrue(search(LocalSearchFacets(groupLabels = setOf("University")), emptyMap()).isEmpty())
        val f = LocalSearchFacets(text = "IMG_3", groupLabels = setOf("University"))
        assertEquals(listOf(3L), search(f, groupUris("University", setOf("ann", "bob"))))
    }

    @Test fun twoGroupsMeanBoth() {
        val uris = groupUris("University", setOf("ann", "bob", "cy")) +
            groupUris("Partner", setOf("ann", "bob", "cy"))
        assertEquals(listOf(1L, 2L), search(LocalSearchFacets(groupLabels = setOf("University", "Partner")), uris))
    }

    @Test fun groupCountsAsAnActiveFilterAndClearingDropsIt() {
        val f = LocalSearchFacets(text = "x", groupLabels = setOf("University"))
        assertTrue(f.hasActiveFilterFacets())
        val cleared = f.clearFiltersKeepingQuery()
        assertFalse(cleared.hasActiveFilterFacets())
        assertEquals("x", cleared.text)
    }
}

class GroupLabelSearchTest {
    private val labels = listOf("Family", "University of Amsterdam", "Université de Paris", "family")

    @Test fun wordPrefixAccentAndCaseInsensitive() {
        assertEquals(listOf("Université de Paris", "University of Amsterdam"),
            matchGroupLabels(labels, "univ").map { it.label })
        assertEquals(listOf("Université de Paris"), matchGroupLabels(labels, "UNIVERSITE").map { it.label })
        assertEquals(listOf("University of Amsterdam"), matchGroupLabels(labels, "amst").map { it.label })
    }

    @Test fun caseOnlyDuplicatesCollapseAndRemainderKeepsTheYear() {
        val match = matchGroupLabels(labels, "fam 2019").single()
        assertEquals("Family", match.label)
        assertEquals("2019", match.remainder)
    }

    @Test fun noTypedTextOrNoMatchOffersNothing() {
        assertTrue(matchGroupLabels(labels, "").isEmpty())
        assertTrue(matchGroupLabels(labels, "zzz").isEmpty())
        assertTrue(matchGroupLabels(emptyList(), "fam").isEmpty())
    }

    @Test fun pickedGroupIsPartOfTheRecentSearchLabel() {
        val f = LocalSearchFacets(text = "2019", groupLabels = setOf("Family"))
        assertEquals("Family 2019", personSearchLabel(emptyList(), f))
    }
}
