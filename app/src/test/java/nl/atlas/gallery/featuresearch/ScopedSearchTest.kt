package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScopedSearchTest {
    @Test fun namesAreAccentInsensitiveAndContainMatches() {
        assertTrue(scopedNameMatches("Jóse de Vries", "jose"))
        assertTrue(scopedNameMatches("Jóse de Vries", "VRIE"))
        assertFalse(scopedNameMatches("Jóse de Vries", "someone else"))
        assertFalse(scopedNameMatches("", "jose"))
    }

    @Test fun namesRetainIncomingSortAndHideUnnamed() {
        val ordered = listOf("Zoë", "", "José", "Anna")
        assertEquals(listOf("José"), scopedNamedMatches(ordered, "jos") { it })
        assertEquals(listOf("Zoë", "José"), scopedNamedMatches(ordered, "e") { it })
        assertSame(ordered, scopedNamedMatches(ordered, "") { it })
    }

    private fun photo(id: Long, folder: String, name: String) =
        MediaRecord(id, "content://media/external/images/media/$id", name, folder, 100, 42, false)

    @Test fun scopeAndAlbumOrPersonOrKindIntersectWithoutWidening() {
        val holidayOne = photo(201, "Pictures/Holiday/", "one.jpg")
        val holidayTwo = photo(202, "Pictures/Holiday/", "two.jpg")
        val winter = photo(203, "Pictures/Winter/", "three.jpg")
        val unrelated = photo(204, "Pictures/Other/", "four.jpg")
        val screen = listOf(holidayOne, holidayTwo, winter)
        val library = screen + unrelated
        val alice = PersonEntry(1L, "Alice", setOf(holidayOne.absolutePath))
        val bob = PersonEntry(2L, "Bob", setOf(winter.absolutePath))
        val filters = LocalSearchFacets(
            albumPaths = setOf("Pictures/Holiday/", "Pictures/Winter/"),
            anyConfirmedPersonIds = setOf(1L, 2L),
            kind = SearchMediaKind.PHOTOS
        )
        assertEquals(listOf(holidayOne, winter),
            scopedMediaMatches(screen, library, listOf(alice, bob), "",
                facets = filters))
        assertEquals(listOf(holidayOne),
            scopedMediaMatches(screen, library, listOf(alice, bob), "",
                facets = filters.copy(albumPaths = setOf("Pictures/Holiday/"))))
        assertEquals(screen,
            scopedMediaMatches(screen, library, listOf(alice, bob), ""))
        assertTrue(scopedMediaMatches(screen, library, listOf(alice, bob), "",
            facets = filters.copy(categoryIds = setOf("not-yet-indexed"))).isEmpty())
    }

    @Test fun selectedPeopleTogetherAndEitherHaveDifferentResultsWithinTheSameScope() {
        val shared = photo(301, "Pictures/Holiday/", "shared.jpg")
        val aliceOnly = photo(302, "Pictures/Holiday/", "alice.jpg")
        val bobOnly = photo(303, "Pictures/Winter/", "bob.jpg")
        val outside = photo(304, "Pictures/Holiday/", "outside.jpg")
        val screen = listOf(shared, aliceOnly, bobOnly)
        val people = listOf(
            PersonEntry(1L, "Alice", setOf(shared.absolutePath, aliceOnly.absolutePath)),
            PersonEntry(2L, "Bob", setOf(shared.absolutePath, bobOnly.absolutePath))
        )
        val together = LocalSearchFacets(confirmedPersonIds = setOf(1L, 2L))
        val either = LocalSearchFacets(anyConfirmedPersonIds = setOf(1L, 2L))
        assertEquals(listOf(shared), scopedMediaMatches(screen, screen + outside,
            people, "", facets = together))
        assertEquals(screen, scopedMediaMatches(screen, screen + outside,
            people, "", facets = either))
        assertEquals(listOf(shared, aliceOnly), scopedMediaMatches(screen,
            screen + outside, people, "",
            facets = either.copy(albumPaths = setOf("Pictures/Holiday/"))))
        assertEquals(listOf(shared), scopedMediaMatches(screen, screen + outside,
            people, "", facets = together.copy(
                albumPaths = setOf("Pictures/Holiday/"))))
    }

    @Test fun unrecognizedPeopleAndNotYetIndexedGroupsNeverWidenAScope() {
        val record = photo(401, "Pictures/Shared/", "one.jpg")
        val screen = listOf(record)
        val alice = PersonEntry(1L, "Alice", setOf(record.absolutePath))
        assertTrue(scopedMediaMatches(screen, screen, listOf(alice), "",
            facets = LocalSearchFacets(anyConfirmedPersonIds = setOf(1L, 999L))).isEmpty())
        assertTrue(scopedMediaMatches(screen, screen, listOf(alice), "",
            facets = LocalSearchFacets(groupIds = setOf("pending-group"))).isEmpty())
        assertTrue(scopedMediaMatches(screen, screen, listOf(alice), "",
            facets = LocalSearchFacets(anyNativePersonKeys = setOf("unknown-key"))).isEmpty())
    }

    @Test fun dateAndMediaKindChipsIntersectCurrentScreenAndKeepSourceOrder() {
        val early = photo(501, "Pictures/Holiday/", "early.jpg")
        val matching = photo(502, "Pictures/Holiday/", "matching.jpg")
        val late = photo(503, "Pictures/Holiday/", "late.jpg")
        val outside = photo(504, "Pictures/Holiday/", "outside.jpg")
        val people = listOf(PersonEntry(1L, "Alice",
            setOf(early.absolutePath, matching.absolutePath, late.absolutePath)))
        val screen = listOf(late, matching, early)
        val filters = LocalSearchFacets(
            albumPaths = setOf("Pictures/Holiday/"),
            confirmedPersonIds = setOf(1L),
            kind = SearchMediaKind.PHOTOS,
            dateWindow = SearchDateWindow(1L, 200L)
        )
        assertEquals(screen, scopedMediaMatches(screen, screen + outside,
            people, "", facets = filters))
        assertEquals(screen, scopedMediaMatches(screen, screen + outside,
            people, "", facets = filters.clearDateFilter()))
    }

    @Test fun largeScopedAlbumFacetPreservesSourceBoundaryAndStableOrder() {
        // A 150k-row synthetic library proves membership and order algebra.
        // CI timing can be tracked separately without a machine-specific cutoff.
        val screen = (1L..150_000L).map { id ->
            photo(id, if (id % 3L == 0L) "Pictures/Holiday/" else "Pictures/Other/",
                "photo-$id.jpg")
        }
        val libraryOnly = photo(150_001L, "Pictures/Holiday/", "outside.jpg")
        val filtered = scopedMediaMatches(
            screen, screen + libraryOnly, emptyList(), "",
            facets = LocalSearchFacets(albumPaths = setOf("Pictures/Holiday/"))
        )
        assertEquals(50_000, filtered.size)
        assertEquals(screen.filter { it.relativePath == "Pictures/Holiday/" }, filtered)
        assertFalse(filtered.contains(libraryOnly))
        // The live search-box text (4th argument) is authoritative, not facets.text.
        assertEquals(listOf(libraryOnly), scopedMediaMatches(
            screen, screen + libraryOnly, emptyList(), "outside",
            scope = AtlasSearchScope.LIBRARY,
            facets = LocalSearchFacets(albumPaths = setOf("Pictures/Holiday/"))
        ))
    }

    @Test fun albumLocationChipNeedsAnExactAuthorizedProviderVolume() {
        val primary = photo(701, "Pictures/Holiday/", "primary.jpg")
        val secondary = photo(702, "Pictures/Holiday/", "secondary.jpg")
        val otherFolder = photo(703, "Pictures/Other/", "other.jpg")
        val outside = photo(704, "Pictures/Holiday/", "outside.jpg")
        val screen = listOf(secondary, otherFolder, primary)
        val library = screen + outside
        val volumes = mapOf(
            primary.uri to "external_primary",
            secondary.uri to "external_secondary",
            otherFolder.uri to "external_primary",
            outside.uri to "external_primary"
        )
        val filters = LocalSearchFacets(albumLocations = setOf(
            SearchAlbumLocation("external_primary", "Pictures/Holiday/")
        ))
        val volumeOf: (MediaRecord) -> String? = { volumes[it.uri] }

        // Folder text alone cannot make a secondary-volume item match.
        assertEquals(listOf(primary), scopedMediaMatches(
            screen, library, emptyList(), "",
            facets = filters, mediaVolumeOf = volumeOf
        ))
        // A missing provider identity fails closed rather than widening.
        assertEquals(emptyList<MediaRecord>(), scopedMediaMatches(
            screen, library, emptyList(), "",
            facets = filters, mediaVolumeOf = { null }
        ))
        // Even a valid album match cannot escape the current screen.
        assertEquals(listOf(primary, outside), scopedMediaMatches(
            screen, library, emptyList(), "",
            scope = AtlasSearchScope.LIBRARY,
            facets = filters, mediaVolumeOf = volumeOf
        ))
    }

    @Test fun combinedPeopleAlbumAndDateFiltersKeepOnlyTheSharedPhoto() {
        val both = photo(801, "Pictures/Holiday/", "shared.jpg")
        val aliceOnly = photo(802, "Pictures/Holiday/", "alice.jpg")
        val bobOnly = photo(803, "Pictures/Holiday/", "bob.jpg")
        val wrongAlbum = photo(804, "Pictures/Other/", "shared-elsewhere.jpg")
        val outside = photo(805, "Pictures/Holiday/", "outside.jpg")
        val screen = listOf(bobOnly, wrongAlbum, both, aliceOnly)
        val library = screen + outside
        val alice = PersonEntry(1L, "Alice", setOf(
            both.absolutePath, aliceOnly.absolutePath, wrongAlbum.absolutePath))
        val bob = PersonEntry(2L, "Bob", setOf(
            both.absolutePath, bobOnly.absolutePath, wrongAlbum.absolutePath))
        val base = LocalSearchFacets(
            confirmedPersonIds = setOf(1L, 2L),
            albumPaths = setOf("Pictures/Holiday/"),
            dateWindow = SearchDateWindow(1L, 200L)
        )

        // Together means the intersection of both verified identities.
        assertEquals(listOf(both), scopedMediaMatches(
            screen, library, listOf(alice, bob), "", facets = base))
        // Either widens only the selected People dimension, not the album or screen.
        assertEquals(listOf(bobOnly, both, aliceOnly), scopedMediaMatches(
            screen, library, listOf(alice, bob), "",
            facets = base.copy(
                confirmedPersonIds = emptySet(),
                anyConfirmedPersonIds = setOf(1L, 2L)
            )))
        // Removing the date chip does not erase the album or People choices.
        assertEquals(listOf(both), scopedMediaMatches(
            screen, library, listOf(alice, bob), "",
            facets = base.clearDateFilter()))
    }

    @Test fun liveSearchBoxTextIsNotLostWhenChipSnapshotHasOlderText() {
        val first = photo(901, "Pictures/Holiday/", "first.jpg")
        val second = photo(902, "Pictures/Holiday/", "second.jpg")
        val outside = photo(903, "Pictures/Other/", "second-outside.jpg")
        val screen = listOf(first, second, outside)
        val chips = LocalSearchFacets(text = "first",
            albumPaths = setOf("Pictures/Holiday/"))
        assertEquals(listOf(second), scopedMediaMatches(
            screen, screen, emptyList(), "second", facets = chips))
        assertEquals(listOf(first, second), scopedMediaMatches(
            screen, screen, emptyList(), "", facets = chips))
        assertEquals(emptyList<MediaRecord>(), scopedMediaMatches(
            screen, screen, emptyList(), "not-present", facets = chips))
    }

    @Test fun eitherPeopleUnionRemainsCancellableForLargeReviewedRosters() {
        val people = (1L..128L).map { id ->
            PersonEntry(id, "Person $id", (1L..512L).map { item ->
                "/storage/emulated/0/Pictures/group-$id/photo-$item.jpg"
            }.toSet())
        }
        val screen = listOf(photo(1001, "Pictures/Holiday/", "holiday.jpg"))
        var checkpoints = 0
        val matching = scopedMediaMatches(
            screen, screen, people, "",
            facets = LocalSearchFacets(anyConfirmedPersonIds = people.map { it.id }.toSet()),
            cancellationCheckpoint = { checkpoints++ }
        )
        assertTrue(matching.isEmpty())
        assertTrue("OR-selected People union should honor worker cancellation", checkpoints > 128)
    }

    @Test fun eitherNativePeopleAreUnionedWithinAlbumAndScreenScope() {
        val both = photo(1101, "Pictures/Holiday/", "both.jpg")
        val alice = photo(1102, "Pictures/Holiday/", "alice.jpg")
        val bob = photo(1103, "Pictures/Holiday/", "bob.jpg")
        val wrongAlbum = photo(1104, "Pictures/Other/", "outside-album.jpg")
        val outsideScreen = photo(1105, "Pictures/Holiday/", "outside-screen.jpg")
        val screen = listOf(bob, both, alice, wrongAlbum)
        val native = mapOf(
            "alice" to setOf(both.uri, alice.uri, outsideScreen.uri),
            "bob" to setOf(both.uri, bob.uri)
        )
        val filters = LocalSearchFacets(
            anyNativePersonKeys = setOf("alice", "bob"),
            albumPaths = setOf("Pictures/Holiday/")
        )
        assertEquals(listOf(bob, both, alice), scopedMediaMatches(
            screen, screen + outsideScreen, emptyList(), "",
            facets = filters, nativePersonUris = native
        ))
        assertEquals(listOf(both), scopedMediaMatches(
            screen, screen + outsideScreen, emptyList(), "",
            facets = filters.copy(
                anyNativePersonKeys = emptySet(),
                nativePersonKeys = setOf("alice", "bob")
            ), nativePersonUris = native
        ))
        assertTrue(scopedMediaMatches(screen, screen, emptyList(), "",
            facets = filters.copy(anyNativePersonKeys = setOf("alice", "missing")),
            nativePersonUris = native).isEmpty())
    }

    @Test fun reviewedAndNativeEitherPeopleShareOneOrWithoutCrossCatalogAnd() {
        val reviewedOnly = photo(1201, "Pictures/Holiday/", "reviewed.jpg")
        val nativeOnly = photo(1202, "Pictures/Holiday/", "native.jpg")
        val both = photo(1203, "Pictures/Holiday/", "both.jpg")
        val otherAlbum = photo(1204, "Pictures/Other/", "other.jpg")
        val outsideScreen = photo(1205, "Pictures/Holiday/", "outside.jpg")
        val screen = listOf(nativeOnly, otherAlbum, reviewedOnly, both)
        val library = screen + outsideScreen
        val reviewed = PersonEntry(21L, "Reviewed", setOf(
            reviewedOnly.absolutePath, both.absolutePath))
        val native = mapOf("native-person" to setOf(
            nativeOnly.uri, both.uri, outsideScreen.uri))
        val filters = LocalSearchFacets(
            anyConfirmedPersonIds = setOf(21L),
            anyNativePersonKeys = setOf("native-person"),
            albumPaths = setOf("Pictures/Holiday/")
        )
        // Either includes matches from both identity catalogs while retaining scope.
        assertEquals(listOf(nativeOnly, reviewedOnly, both), scopedMediaMatches(
            screen, library, listOf(reviewed), "", facets = filters,
            nativePersonUris = native))
        // Requiring the reviewed person in Together mode still intersects.
        assertEquals(listOf(both), scopedMediaMatches(
            screen, library, listOf(reviewed), "",
            facets = filters.copy(
                anyConfirmedPersonIds = emptySet(),
                confirmedPersonIds = setOf(21L)
            ), nativePersonUris = native))
        // An unknown selection is not silently discarded.
        assertTrue(scopedMediaMatches(screen, library, listOf(reviewed), "",
            facets = filters.copy(anyNativePersonKeys = setOf("missing")),
            nativePersonUris = native).isEmpty())
    }

    @Test fun eitherPeopleNeverAttributeReviewedPathsFromNonPrimaryOrVideoRows() {
        val reviewedPhoto = photo(1301, "Pictures/Holiday/", "primary.jpg")
        val secondaryPhoto = photo(1302, "Pictures/Holiday/", "secondary.jpg")
        val video = MediaRecord(1303, "content://media/external/video/media/1303",
            "clip.mp4", "Pictures/Holiday/", 100, 42, true)
        val outside = photo(1304, "Pictures/Holiday/", "outside.jpg")
        val screen = listOf(secondaryPhoto, video, reviewedPhoto)
        val reviewed = PersonEntry(31L, "Alex", setOf(
            reviewedPhoto.absolutePath, secondaryPhoto.absolutePath, video.absolutePath,
            outside.absolutePath))
        // These fixture URIs live in the legacy "external" collection, so the
        // provider volume must be the matching legacy alias to be attributable.
        val volumes = mapOf(
            reviewedPhoto.uri to "external",
            secondaryPhoto.uri to "external_secondary",
            video.uri to "external",
            outside.uri to "external"
        )
        val filters = LocalSearchFacets(anyConfirmedPersonIds = setOf(31L))
        assertEquals(listOf(reviewedPhoto), scopedMediaMatches(
            screen, screen + outside, listOf(reviewed), "", facets = filters,
            mediaVolumeOf = { volumes[it.uri] }))
    }

    @Test fun removingEitherPersonChipRetainsOtherFacetsAndScope() {
        val alice = photo(1401, "Pictures/Holiday/", "alice.jpg")
        val bob = photo(1402, "Pictures/Holiday/", "bob.jpg")
        val otherAlbum = photo(1403, "Pictures/Other/", "other.jpg")
        val outside = photo(1404, "Pictures/Holiday/", "outside.jpg")
        val screen = listOf(bob, otherAlbum, alice)
        val roster = listOf(
            PersonEntry(41L, "Alice", setOf(alice.absolutePath)),
            PersonEntry(42L, "Bob", setOf(bob.absolutePath))
        )
        val filters = LocalSearchFacets(
            anyConfirmedPersonIds = setOf(41L, 42L),
            albumPaths = setOf("Pictures/Holiday/"),
            kind = SearchMediaKind.PHOTOS
        )
        assertEquals(listOf(bob, alice), scopedMediaMatches(
            screen, screen + outside, roster, "", facets = filters))
        assertEquals(listOf(alice), scopedMediaMatches(
            screen, screen + outside, roster, "",
            facets = filters.copy(anyConfirmedPersonIds = setOf(41L))))
        assertEquals(listOf(bob, alice), scopedMediaMatches(
            screen, screen + outside, roster, "",
            facets = filters.copy(anyConfirmedPersonIds = emptySet())))
    }

    @Test fun unknownNativeSelectionDoesNotExpandIntoLibraryResults() {
        val screenItem = photo(601, "Pictures/Shared/", "screen.jpg")
        val libraryItem = photo(602, "Pictures/Shared/", "library.jpg")
        val filters = LocalSearchFacets(anyNativePersonKeys = setOf("missing"))
        assertTrue(scopedMediaMatches(listOf(screenItem),
            listOf(screenItem, libraryItem), emptyList(), "",
            facets = filters).isEmpty())
    }

    @Test fun mixedNativeAndReviewedEitherPeopleRespectAlbumKindAndScreenScope() {
        val reviewedPhoto = photo(1501, "Pictures/Holiday/", "reviewed.jpg")
        val nativePhoto = photo(1502, "Pictures/Holiday/", "native.jpg")
        val otherAlbum = photo(1503, "Pictures/Winter/", "other-album.jpg")
        val outsideScreen = photo(1504, "Pictures/Holiday/", "outside.jpg")
        val clip = MediaRecord(1505, "content://media/external/video/media/1505",
            "clip.mp4", "Pictures/Holiday/", 100, 42, true)
        val screen = listOf(nativePhoto, otherAlbum, reviewedPhoto, clip)
        val roster = listOf(PersonEntry(51L, "Reviewed",
            setOf(reviewedPhoto.absolutePath, otherAlbum.absolutePath)))
        val native = mapOf("native-person" to setOf(
            nativePhoto.uri, outsideScreen.uri, clip.uri))
        val filters = LocalSearchFacets(
            anyConfirmedPersonIds = setOf(51L),
            anyNativePersonKeys = setOf("native-person"),
            albumPaths = setOf("Pictures/Holiday/"),
            kind = SearchMediaKind.PHOTOS
        )

        assertEquals(listOf(nativePhoto, reviewedPhoto), scopedMediaMatches(
            screen, screen + outsideScreen, roster, "", facets = filters,
            nativePersonUris = native))
        // Removing the reviewed chip keeps native selection, album, kind and scope.
        assertEquals(listOf(nativePhoto), scopedMediaMatches(
            screen, screen + outsideScreen, roster, "",
            facets = filters.copy(anyConfirmedPersonIds = emptySet()),
            nativePersonUris = native))
        // Removing the native chip must not bring back other albums or videos.
        assertEquals(listOf(reviewedPhoto), scopedMediaMatches(
            screen, screen + outsideScreen, roster, "",
            facets = filters.copy(anyNativePersonKeys = emptySet()),
            nativePersonUris = native))
    }


    @Test fun quickScreenshotFacetStillIntersectsCombinedAlbumAndPeopleChips() {
        val screenshot = photo(1601, "Pictures/Screenshots/", "capture.jpg")
        val regular = photo(1602, "Pictures/Holiday/", "holiday.jpg")
        val outside = photo(1603, "Pictures/Screenshots/", "outside.jpg")
        val screen = listOf(regular, screenshot)
        val people = listOf(PersonEntry(61L, "Alice",
            setOf(screenshot.absolutePath, regular.absolutePath, outside.absolutePath)))
        val facets = LocalSearchFacets(
            quickFacet = SearchQuickFacet.SCREENSHOTS,
            anyConfirmedPersonIds = setOf(61L),
            albumPaths = setOf("Pictures/Screenshots/", "Pictures/Holiday/")
        )
        assertEquals(listOf(screenshot), scopedMediaMatches(
            screen, screen + outside, people, "", facets = facets))
        assertEquals(listOf(regular, screenshot), scopedMediaMatches(
            screen, screen + outside, people, "",
            facets = facets.copy(quickFacet = null)))
    }

    @Test fun manyNativeEitherPeopleRemainCancellableAndBoundToTheScreen() {
        val inScope = photo(1801, "Pictures/Holiday/", "allowed.jpg")
        val unrelated = photo(1802, "Pictures/Other/", "unrelated.jpg")
        val outsideScreen = photo(1803, "Pictures/Holiday/", "outside.jpg")
        val native = (1..128).associate { id ->
            "native-$id" to (if (id == 128) setOf(inScope.uri, outsideScreen.uri)
                else (1..512).map { index ->
                    "content://media/external/images/media/${id * 1000 + index}"
                }.toSet())
        }
        var checkpoints = 0
        val facets = LocalSearchFacets(
            anyNativePersonKeys = native.keys,
            albumPaths = setOf("Pictures/Holiday/")
        )
        assertEquals(listOf(inScope), scopedMediaMatches(
            listOf(unrelated, inScope), listOf(unrelated, inScope, outsideScreen),
            emptyList(), "", facets = facets, nativePersonUris = native,
            cancellationCheckpoint = { checkpoints++ }))
        assertTrue("native union must be cancellable during construction",
            checkpoints > 128)
        assertTrue(scopedMediaMatches(listOf(inScope), listOf(inScope),
            emptyList(), "", facets = facets.copy(
                anyNativePersonKeys = native.keys + "not-in-grant"),
            nativePersonUris = native).isEmpty())
    }

    @Test fun largestFilesWithoutCallerFloorMustNotBecomeUnfilteredResults() {
        val item = photo(1701, "Pictures/Holiday/", "big.jpg")
        val facets = LocalSearchFacets(quickFacet = SearchQuickFacet.LARGEST_FILES)
        assertTrue(scopedMediaMatches(listOf(item), listOf(item),
            emptyList(), "", facets = facets).isEmpty())
    }

    @Test fun scopedSnapshotRejectsChangedSourceAndPermission() {
        val screen = arrayListOf<MediaRecord>()
        val library = arrayListOf<MediaRecord>()
        val people = arrayListOf<PersonEntry>()
        val snapshot = ScopedMediaSearchSnapshot(screen, library, people, "epoch-1", "2019",
            AtlasSearchScope.THIS_SCREEN, screen)
        assertSame(screen, currentScopedMediaSearchOrNull(snapshot, screen, library,
            people, "epoch-1", "2019", AtlasSearchScope.THIS_SCREEN))
        assertEquals(null, currentScopedMediaSearchOrNull(snapshot, screen, library,
            people, "epoch-2", "2019", AtlasSearchScope.THIS_SCREEN))
        assertEquals(null, currentScopedMediaSearchOrNull(snapshot, screen, library,
            people, "epoch-1", "2019", AtlasSearchScope.LIBRARY))
        assertEquals(null, currentScopedMediaSearchOrNull(snapshot,
            arrayListOf<MediaRecord>(), library, people, "epoch-1", "2019",
            AtlasSearchScope.THIS_SCREEN))
    }

    @Test fun eitherNativePersonWithNoAuthorizedPhotosYieldsNothing() {
        val a = photo(1501, "Pictures/Holiday/", "a.jpg")
        assertTrue(scopedMediaMatches(listOf(a), listOf(a), emptyList(), "",
            facets = LocalSearchFacets(anyNativePersonKeys = setOf("alice")),
            nativePersonUris = mapOf("alice" to emptySet())).isEmpty())
    }
}
