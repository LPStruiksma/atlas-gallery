package nl.atlas.gallery

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import nl.atlas.gallery.featurecuration.CurationByteDigest
import nl.atlas.gallery.featurecuration.CurationVisualHash
import nl.atlas.gallery.featurecuration.PairsLook
import nl.atlas.gallery.featuredesign.CopiesCheck
import nl.atlas.gallery.featuredesign.CopiesPhase
import nl.atlas.gallery.featureinsights.computeLibraryInsights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ONE-7 (#1222): what Clean up says and what it goes through. Synthetic records only. */
class CleanUpTest {
    private val utc: ZoneId = ZoneOffset.UTC
    private fun at(date: String, hour: Int = 12) =
        LocalDate.parse(date).atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun record(id: Long, date: String? = "2026-11-15", folder: String = "DCIM/Camera/", size: Long = 64L,
        video: Boolean = false, volume: String = "external_primary", hour: Int = 12) = MediaRecord(
        id = id, uri = "content://media/$volume/${if (video) "video" else "images"}/media/$id", name = "item$id.jpg",
        relativePath = folder, sizeBytes = size, takenAtMillis = date?.let { at(it, hour) } ?: 0L, isVideo = video,
        modifiedAtSeconds = 1_700_000_000L, volumeName = volume)

    // ---------------------------------------------------------------- the two results

    private val tokens = PhotoDnaTokens("synthetic")
    /** Photos 1 to [same] are one file; the others are all different. */
    private fun result(photos: Int, same: Int, size: Long = 3_000_000L): PhotoDnaResult {
        val records = (1L..photos).map { record(it, size = size) }
        return planPhotoDna(records, tokens, hash = { photo ->
            CurationByteDigest((if (photo.id <= same) 1L else photo.id).toString(16).padStart(64, '0'), photo.sizeBytes)
        })
    }
    private fun PhotoDnaResult.look(photos: Int, decodes: Int) = apply {
        addVisualPairs(planPhotoDnaVisual((1L..photos).map { record(it, size = 3_000_000L) }, tokens, plan,
            PhotoDnaVisualCache(), decode = { CurationVisualHash(it.id * 0x0101010101010101L, informative = true) },
            stillAuthorized = { true }, budget = PhotoDnaVisualBudget(maxDecodes = decodes)))
    }

    private fun check(result: PhotoDnaResult?, running: Boolean = false, failed: Boolean = false,
        pairsFailed: Boolean = false, progress: PhotoDnaProgress? = null, wanted: Boolean? = true,
        settled: Boolean = true, photos: Boolean = true) =
        copiesCheck(settled, result, running, failed, pairsFailed, progress, wanted, photos)

    private fun lines(check: CopiesCheck) = check.copiesLine(Locale.UK) to check.pairsLine(Locale.UK)

    @Test fun nothingIsClaimedBeforeALook() {
        assertEquals("not known yet whether there was a look", null to null, lines(check(null, wanted = null)))
        check(null, wanted = false).let {
            assertEquals(CopiesPhase.UNSTARTED, it.phase)
            assertEquals("Not checked yet" to "Not checked yet", lines(it))
        }
        assertEquals("Checking copies…" to "Checking pairs…", lines(check(null)))
        // #2744: a library that is not there yet changes nothing about what there is to say or to do.
        for (wanted in listOf(null, false, true)) assertEquals("$wanted", check(null, wanted = wanted),
            check(result(6, same = 3), settled = false, wanted = wanted))
        check(null, failed = true, wanted = false).let {
            assertEquals(CopiesPhase.FAILED, it.phase)
            assertEquals("Check failed" to "Check failed", lines(it))
        }
    }

    @Test fun copiesAreSaidAsSoonAsTheyAreKnownAndPairsOnlyWhenTheirLookEnded() {
        val found = result(6, same = 3)
        check(null, running = true, progress = PhotoDnaProgress(1_200, 18_412)).let {
            assertEquals("the count stands where the first answer comes",
                "Checking 1,200 of 18,412 photos" to "Checking pairs…", lines(it))
        }
        check(found, running = true, progress = PhotoDnaProgress(2, 6)).let {
            assertEquals(CopiesPhase.RUNNING, it.phase)
            assertEquals("2 extra copies, up to 6.0 MB to free" to "Checking 2 of 6 photos", lines(it))
            assertEquals(1 / 3f, it.progress)
        }
        assertEquals("2 extra copies, up to 6.0 MB to free" to "Checking pairs…", lines(check(found, running = true)))
        assertEquals("the second look has not begun, but nothing is finished", CopiesPhase.RUNNING, check(found).phase)
        found.look(6, decodes = 100)
        check(found).let {
            assertEquals(CopiesPhase.DONE, it.phase)
            assertEquals(numbered(found.plan.visualPairs.size), lines(it).second)
        }
    }
    private fun numbered(pairs: Int) = if (pairs == 1) "1 pair" else "$pairs pairs"

    @Test fun aLookThatStoppedHalfWayOrFailedNeverReadsAsFinished() {
        val partial = result(6, same = 1).look(6, decodes = 2)
        check(partial, progress = PhotoDnaProgress(2, 6)).let {
            assertEquals(CopiesPhase.PARTIAL, it.phase)
            assertEquals("0 extra copies" to "0 pairs so far", lines(it))
        }
        check(partial, pairsFailed = true).let {
            assertEquals(CopiesPhase.FAILED, it.phase)
            assertEquals("the copies stand", "0 extra copies" to "Check failed", lines(it))
        }
        assertEquals("1 extra copy so far, up to 1.5 MB to free",
            CopiesCheck(CopiesPhase.DONE, extraCopies = 1, freeableBytes = 1_500_000L, moreCopies = true, pairs = 0)
                .copiesLine(Locale.UK))
    }

    @Test fun withVideosAloneThereAreNoPhotosToWaitForAndNoneAreCounted() = check(result(0, same = 0), photos = false).let {
        assertEquals(CopiesPhase.DONE, it.phase)
        assertEquals("0 extra copies" to "No access to photos", lines(it))
    }

    @Test fun somebodyWhoPickedPhotosHasPhotosToCompare() {
        fun grant(images: Boolean, videos: Boolean, selected: Boolean) = GalleryMediaGrant(images, videos, selected).somePhotos
        assertTrue(grant(images = false, videos = false, selected = true))
        assertTrue(grant(images = true, videos = false, selected = false))
        assertFalse("videos alone", grant(images = false, videos = true, selected = false))
    }

    @Test fun noPairsIsOnlySaidAfterEveryPhotoWasLookedAt() {
        fun look(result: PhotoDnaResult, running: Boolean = false, failed: Boolean = false, photos: Boolean = true) =
            pairsLook(result, running, failed, photos)
        val fresh = result(6, same = 1)
        assertEquals("the copies are there, the pairs are not", PairsLook.RUNNING, look(fresh))
        assertEquals(PairsLook.NO_PHOTOS, look(fresh, photos = false))
        assertEquals(PairsLook.PARTIAL, look(result(6, same = 1).look(6, decodes = 2)))
        val whole = result(6, same = 1).look(6, decodes = 100)
        assertEquals(PairsLook.DONE, look(whole))
        assertEquals(PairsLook.RUNNING, look(whole, running = true))
        assertEquals(PairsLook.FAILED, look(whole, running = true, failed = true))
    }

    @Test fun theTotalsAreThoseOfStorage() {
        val totals = computeLibraryInsights(listOf(record(1, size = 2_000_000_000L), record(2, size = 500_000_000L),
            record(3, size = 1_000_000_000L, video = true)), utc).totals()
        assertEquals("2 photos and 1 video", totals.countWords)
        assertEquals("2.5 GB in photos, 1.0 GB in videos", totals.storageLine(Locale.UK))
        assertEquals("3 files, 3.5 GB in total", totals.largestLine(Locale.UK))
        assertEquals("1.0 GB in videos",
            computeLibraryInsights(listOf(record(3, size = 1_000_000_000L, video = true)), utc).totals().storageLine(Locale.UK))
        computeLibraryInsights(emptyList(), utc).totals().let {
            assertTrue(it.empty)
            assertEquals("0 photos and 0 videos", it.countWords)
        }
    }

    // ---------------------------------------------------------------- one by one

    private val library = listOf(
        record(1, "2026-11-15"), record(2, "2026-11-02", video = true), record(3, "2026-10-01"),
        record(4, "2026-12-24", "Pictures/Harbour/"), record(5, "2026-11-20", "Pictures/Harbour/"),
        record(6, "2026-09-09", "Pictures/Harbour/", volume = "0123-4567"),
        record(7, null), record(8, "1999-01-31", "", hour = 23))

    @Test fun everyAlbumAndMonthIsListedNewestFirstWithWhatIsInIt() {
        val sources = cleanUpSources(library, utc, Locale.UK)
        assertEquals(listOf("Harbour: 2 photos", "Camera: 3 photos and 1 video", "Harbour: 1 photo"),
            sources.albums.map { "${it.title}: ${it.count}" })
        assertEquals("the photo on the card of each album is its newest", 4L, sources.albums.first().cover?.id)
        assertEquals(listOf("December 2026: 1 photo", "November 2026: 3 files", "October 2026: 1 photo",
            "September 2026: 1 photo", "January 1999: 1 photo", "Unknown date: 1 photo"),
            sources.months.map { "${it.title}: ${it.count}" })
        assertEquals("one key each", sources.albums.size + sources.months.size,
            (sources.albums + sources.months).map { it.key }.toSet().size)
        assertEquals(emptyList<Any>(), cleanUpSources(emptyList(), utc, Locale.UK).run { albums + months })
    }

    @Test fun aSourceOpensExactlyItsOwnPhotosInTheOrderOfItsPage() {
        val sources = cleanUpSources(library, utc, Locale.UK)
        fun ids(source: CleanUpSource, order: MediaSort = MediaSort.default) =
            cleanUpDeck(source, library, order, 1L, utc).source.map { it.id }
        assertEquals(listOf(listOf(4L, 5L), listOf(1L, 2L, 3L, 7L), listOf(6L)), sources.albums.map(::ids))
        assertEquals(listOf(listOf(4L), listOf(5L, 1L, 2L), listOf(3L), listOf(6L), listOf(8L), listOf(7L)),
            sources.months.map(::ids))
        assertEquals(listOf(2L, 1L, 5L),
            ids(sources.months[1], MediaSort(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING)))
        val album = cleanUpDeck(sources.albums.first(), library, MediaSort.default, 1L, utc)
        assertEquals(listOf("album", "external_primary:Pictures/Harbour/", "Pictures/Harbour/"),
            listOf(album.kind, album.id, album.label))
    }

    /** A look begun from a month in Pictures goes on from here, and the other way round. */
    @Test fun aMonthHasTheKeyOfItsHeaderInPictures() {
        val sorted = sortMedia(library, MediaSort.default, 1L)
        val headers = nl.atlas.gallery.featuregrid.buildGridTimelineIndex(sorted.size,
            { sorted[it].takenAtMillis }, { sorted[it].uri }, nl.atlas.gallery.featuregrid.TimelineSort.NEWEST,
            nl.atlas.gallery.featuregrid.GridDensity.MONTH, utc, Locale.UK).headers.map { it.header.stableKey }
        assertTrue("$headers", headers.all { it.startsWith("header:MONTH:") })
        assertEquals(headers.sorted(), cleanUpSources(library, utc, Locale.UK).months.map { it.key }.sorted())
    }

    // ---------------------------------------------------------------- the three photos

    @Test fun theStripShowsTheNewestPhotoOfEachOfThreeDays() {
        val burst = (20L..60L).map { record(it, "2026-12-24", hour = 20) }
        val other = listOf(record(61, "2026-12-25", video = true), record(62, "2026-12-20"), record(63, "2026-12-21"),
            record(64, "2026-12-01"), record(65, null))
        assertEquals(listOf(20L, 63L, 62L), newestOfThreeDays(burst + other, utc).map { it.id })
        assertEquals("fewer days, fewer photos", listOf(20L), newestOfThreeDays(burst, utc).map { it.id })
        assertNull(newestOfThreeDays(emptyList(), utc).firstOrNull())
        // Whether there will be three is said before, and means the same three.
        val libraries = listOf(burst + other, burst, emptyList(), other, other.drop(1), other.takeLast(3), burst.take(1) + other.take(2),
            listOf(record(70, "2026-12-20"), record(71, "2026-12-21"), record(72, "2026-12-20"), record(73, "2026-12-21")))
        for (library in libraries) assertEquals("${library.map { it.id }}",
            newestOfThreeDays(library, utc).size == 3, hasPhotosOfThreeDays(library, utc))
        assertEquals(setOf(true, false), libraries.map { hasPhotosOfThreeDays(it, utc) }.toSet())
    }
}
