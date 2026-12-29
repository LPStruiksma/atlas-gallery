package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SAVED-1A (#2363): pure search-engine proofs for leaving out folders
 * ([LocalSearchFacets.excludedAlbumLocations]) and native People
 * ([LocalSearchFacets.excludedNativePersonKeys]). Synthetic fixtures only.
 */
class ExcludeFacetsTest {
    private fun photo(
        id: Long,
        folder: String,
        name: String = "photo_$id.jpg",
        volume: String = "external_primary",
        video: Boolean = false
    ) = MediaRecord(
        id = id,
        uri = "content://media/$volume/${if (video) "video" else "images"}/media/$id",
        name = name,
        relativePath = folder,
        sizeBytes = 100L,
        takenAtMillis = 1_000L + id,
        isVideo = video,
        volumeName = volume
    )

    private val camera = photo(1, "DCIM/Camera/", "holiday_cam.jpg", volume = "external_primary")
    private val beach = photo(2, "Pictures/Beach/", "holiday_beach.jpg", volume = "external_primary")
    private val waPrimary = photo(3, "WhatsApp/Media/", "holiday_wa.jpg", volume = "external_primary")
    private val waSdcard = photo(4, "WhatsApp/Media/", "holiday_wa_sd.jpg", volume = "sdcard")
    private val downloads = photo(5, "Download/", "notes.jpg", volume = "external_primary")
    private val catalog = listOf(camera, beach, waPrimary, waSdcard, downloads)

    @Test
    fun folderLeftOutDropsOnlyThatVolumeAndKeepsOtherVolume() {
        val filters = LocalSearchFacets(
            excludedAlbumLocations = setOf(SearchAlbumLocation("external_primary", "WhatsApp/Media/"))
        )
        val result = searchWithFacets(
            media = catalog,
            people = emptyList(),
            filters = filters,
            mediaVolumeOf = { it.volumeName }
        )
        assertEquals(listOf(camera, beach, waSdcard, downloads), result)

        // Missing volume provenance fails closed for the matching relativePath so an
        // excluded folder's photo never leaks, while unrelated folders still show.
        val noVolumeResult = searchWithFacets(
            media = catalog,
            people = emptyList(),
            filters = filters
        )
        assertEquals(listOf(camera, beach, downloads), noVolumeResult)
    }

    @Test
    fun sameFolderIncludedAndLeftOutDropsItBecauseLeavingOutAlwaysWins() {
        val waLoc = SearchAlbumLocation("external_primary", "WhatsApp/Media/")
        val beachLoc = SearchAlbumLocation("external_primary", "Pictures/Beach/")

        // Same folder both included and left out -> empty.
        assertTrue(
            searchWithFacets(
                media = catalog,
                people = emptyList(),
                filters = LocalSearchFacets(
                    albumLocations = setOf(waLoc),
                    excludedAlbumLocations = setOf(waLoc)
                ),
                mediaVolumeOf = { it.volumeName }
            ).isEmpty()
        )

        // Two folders included, one of them left out -> only the remaining folder.
        assertEquals(
            listOf(beach),
            searchWithFacets(
                media = catalog,
                people = emptyList(),
                filters = LocalSearchFacets(
                    albumLocations = setOf(beachLoc, waLoc),
                    excludedAlbumLocations = setOf(waLoc)
                ),
                mediaVolumeOf = { it.volumeName }
            )
        )

        // Legacy all-volumes path included, one volume left out -> only the other volume stays.
        assertEquals(
            listOf(waSdcard),
            searchWithFacets(
                media = catalog,
                people = emptyList(),
                filters = LocalSearchFacets(
                    albumPaths = setOf("WhatsApp/Media/"),
                    excludedAlbumLocations = setOf(waLoc)
                ),
                mediaVolumeOf = { it.volumeName }
            )
        )
    }

    @Test
    fun personLeftOutBesideIncludedWorksInTogetherAndEitherModes() {
        val milaOnly = photo(11, "DCIM/Camera/")
        val daanOnly = photo(12, "DCIM/Camera/")
        val milaAndDaan = photo(13, "DCIM/Camera/")
        val boOnly = photo(14, "DCIM/Camera/")
        val boAndDaan = photo(15, "DCIM/Camera/")
        val milaAndBo = photo(16, "DCIM/Camera/")
        val allThree = photo(17, "DCIM/Camera/")
        val nobody = photo(18, "DCIM/Camera/")
        val library = listOf(milaOnly, daanOnly, milaAndDaan, boOnly, boAndDaan, milaAndBo, allThree, nobody)
        val uris = mapOf(
            "person-mila" to setOf(milaOnly.uri, milaAndDaan.uri, milaAndBo.uri, allThree.uri),
            "person-daan" to setOf(daanOnly.uri, milaAndDaan.uri, boAndDaan.uri, allThree.uri),
            "person-bo" to setOf(boOnly.uri, boAndDaan.uri, milaAndBo.uri, allThree.uri)
        )

        // Together: Mila, but not Daan.
        assertEquals(
            listOf(milaOnly, milaAndBo),
            searchWithFacets(
                media = library,
                people = emptyList(),
                filters = LocalSearchFacets(
                    nativePersonKeys = setOf("person-mila"),
                    peopleMode = SearchPeopleMode.TOGETHER,
                    excludedNativePersonKeys = setOf("person-daan")
                ),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            )
        )

        // Together: Mila and Bo, but not Daan.
        assertEquals(
            listOf(milaAndBo),
            searchWithFacets(
                media = library,
                people = emptyList(),
                filters = LocalSearchFacets(
                    nativePersonKeys = setOf("person-mila", "person-bo"),
                    peopleMode = SearchPeopleMode.TOGETHER,
                    excludedNativePersonKeys = setOf("person-daan")
                ),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            )
        )

        // Either: Mila or Bo, but not Daan.
        assertEquals(
            listOf(milaOnly, boOnly, milaAndBo),
            searchWithFacets(
                media = library,
                people = emptyList(),
                filters = LocalSearchFacets(
                    nativePersonKeys = setOf("person-mila", "person-bo"),
                    peopleMode = SearchPeopleMode.EITHER,
                    excludedNativePersonKeys = setOf("person-daan")
                ),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            )
        )

        // Leaving out wins over including in Together and in Either.
        assertTrue(
            searchWithFacets(
                media = library,
                people = emptyList(),
                filters = LocalSearchFacets(
                    nativePersonKeys = setOf("person-daan"),
                    excludedNativePersonKeys = setOf("person-daan")
                ),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            ).isEmpty()
        )
        assertEquals(
            listOf(milaOnly, milaAndBo),
            searchWithFacets(
                media = library,
                people = emptyList(),
                filters = LocalSearchFacets(
                    nativePersonKeys = setOf("person-mila", "person-daan"),
                    peopleMode = SearchPeopleMode.EITHER,
                    excludedNativePersonKeys = setOf("person-daan")
                ),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            )
        )

        // Multiple left-out people drop any photo showing any of them.
        assertEquals(
            listOf(milaOnly),
            searchWithFacets(
                media = library,
                people = emptyList(),
                filters = LocalSearchFacets(
                    nativePersonKeys = setOf("person-mila"),
                    excludedNativePersonKeys = setOf("person-daan", "person-bo")
                ),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            )
        )

        // Left-out people do not count toward the Together/Either switch.
        val oneInOneOut = LocalSearchFacets(
            nativePersonKeys = setOf("person-mila"),
            excludedNativePersonKeys = setOf("person-daan")
        )
        assertEquals(1, oneInOneOut.pickedPeopleCount())
        assertFalse(oneInOneOut.offersPeopleModeSwitch())
        assertEquals(SearchPeopleMode.TOGETHER, oneInOneOut.copy(peopleMode = SearchPeopleMode.EITHER).normalizedPeopleMode().peopleMode)
    }

    @Test
    fun unknownLeftOutPersonKeyGivesNoResultsAndNeverLeaks() {
        val uris = mapOf("person-mila" to setOf(camera.uri, beach.uri))

        // Only a left-out unknown person -> empty.
        assertTrue(
            searchWithFacets(
                media = catalog,
                people = emptyList(),
                filters = LocalSearchFacets(excludedNativePersonKeys = setOf("person-gone")),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            ).isEmpty()
        )

        // Known included person + unknown left-out person -> empty.
        assertTrue(
            searchWithFacets(
                media = catalog,
                people = emptyList(),
                filters = LocalSearchFacets(
                    nativePersonKeys = setOf("person-mila"),
                    excludedNativePersonKeys = setOf("person-gone")
                ),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            ).isEmpty()
        )

        // Known left-out person with zero photos in this grant -> shows everything else.
        assertEquals(
            catalog,
            searchWithFacets(
                media = catalog,
                people = emptyList(),
                filters = LocalSearchFacets(excludedNativePersonKeys = setOf("person-empty")),
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = mapOf("person-empty" to emptySet())
            )
        )
    }

    @Test
    fun onlyLeftOutPartsIsActiveFilterShowsEverythingElseAndClearsCleanly() {
        val waLoc = SearchAlbumLocation("external_primary", "WhatsApp/Media/")
        val uris = mapOf("person-daan" to setOf(beach.uri, downloads.uri))

        val onlyFolder = LocalSearchFacets(excludedAlbumLocations = setOf(waLoc))
        assertTrue(onlyFolder.hasActiveFilterFacets())
        assertEquals(
            listOf(camera, beach, waSdcard, downloads),
            searchWithFacets(catalog, emptyList(), onlyFolder, mediaVolumeOf = { it.volumeName })
        )
        val clearedFolder = onlyFolder.copy(text = "holiday").clearFiltersKeepingQuery()
        assertFalse(clearedFolder.hasActiveFilterFacets())
        assertEquals(LocalSearchFacets(text = "holiday"), clearedFolder)
        assertEquals(
            listOf(camera, beach, waPrimary, waSdcard),
            searchWithFacets(catalog, emptyList(), clearedFolder, mediaVolumeOf = { it.volumeName })
        )

        val onlyPerson = LocalSearchFacets(excludedNativePersonKeys = setOf("person-daan"))
        assertTrue(onlyPerson.hasActiveFilterFacets())
        assertEquals(
            listOf(camera, waPrimary, waSdcard),
            searchWithFacets(catalog, emptyList(), onlyPerson, mediaVolumeOf = { it.volumeName }, nativePersonUris = uris)
        )
        val clearedPerson = onlyPerson.copy(text = "holiday").clearFiltersKeepingQuery()
        assertFalse(clearedPerson.hasActiveFilterFacets())
        assertTrue(clearedPerson.excludedNativePersonKeys.isEmpty())
        assertTrue(clearedPerson.excludedAlbumLocations.isEmpty())
        assertEquals("holiday", clearedPerson.text)

        // Combining lexical search with a left-out folder drops only the excluded folder's match.
        assertEquals(
            listOf(camera, beach, waSdcard),
            searchWithFacets(
                catalog,
                emptyList(),
                LocalSearchFacets(text = "holiday", excludedAlbumLocations = setOf(waLoc)),
                mediaVolumeOf = { it.volumeName }
            )
        )

        // Clearing the date filter preserves left-out folders and people.
        val withDate = LocalSearchFacets(
            dateWindow = SearchDateWindow(1_000L, 2_000L),
            excludedAlbumLocations = setOf(waLoc),
            excludedNativePersonKeys = setOf("person-daan")
        )
        assertEquals(setOf(waLoc), withDate.clearDateFilter().excludedAlbumLocations)
        assertEquals(setOf("person-daan"), withDate.clearDateFilter().excludedNativePersonKeys)
    }
}
