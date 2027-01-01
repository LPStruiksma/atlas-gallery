package nl.atlas.gallery.featureplaces

import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.perf.threadAllocatedBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SAME-SPOT (#1774): positions are read on the phone, cached, and dropped when access goes. */
class SameSpotServiceTest {
    private val zone = ZoneId.of("Europe/Amsterdam")
    private fun at(y: Int, m: Int, d: Int) =
        LocalDateTime.of(y, m, d, 12, 0).atZone(zone).toInstant().toEpochMilli()
    private fun record(id: Long, taken: Long, video: Boolean = false, size: Long = 100L + id) = MediaRecord(
        id = id, uri = "content://media/external/images/media/$id", name = "IMG_$id.jpg",
        relativePath = "DCIM/Camera/", sizeBytes = size, takenAtMillis = taken, isVideo = video,
        modifiedAtSeconds = 1L, generationModified = 1L)

    private val oia = SameSpotCoordinate.of(36.4618, 25.3753)!!
    private val now = record(1, at(2026, 12, 5))
    private val v2019 = record(2, at(2019, 8, 14))
    private val v2022 = record(3, at(2022, 5, 3))
    private val elsewhere = record(4, at(2020, 1, 1))
    private val video = record(5, at(2018, 1, 1), video = true)
    private val library = listOf(now, v2019, v2022, elsewhere, video)

    private class FakeReader(val answers: MutableMap<Long, PhotoLocationRead>) : PhotoLocationReader {
        val reads = mutableListOf<Long>()
        override fun read(record: MediaRecord): PhotoLocationRead {
            reads += record.id
            return answers[record.id] ?: PhotoLocationRead.NoLocation
        }
    }

    private fun answers() = mutableMapOf<Long, PhotoLocationRead>(
        1L to PhotoLocationRead.Located(oia), 2L to PhotoLocationRead.Located(oia),
        3L to PhotoLocationRead.Located(SameSpotCoordinate.of(36.4620, 25.3755)!!),
        4L to PhotoLocationRead.Located(SameSpotCoordinate.of(52.37, 4.90)!!))

    private fun tempFile(): File = Files.createTempDirectory("same-spot").toFile().resolve("locations.bin")

    private fun service(reader: PhotoLocationReader, file: File, access: () -> Boolean = { true }) =
        SameSpotService(reader, PhotoLocationIndex(file), access,
            scope = CoroutineScope(Dispatchers.Unconfined), zone = { zone })

    @Test fun findsEarlierVisitsFromTheLibrary() = runBlocking {
        val reader = FakeReader(answers())
        val spot = service(reader, tempFile())
        spot.prepare(library)
        val result = spot.find(now, library)!!
        assertEquals(now.uri, result.currentUri)
        assertEquals(listOf(v2019, v2022), result.visits)
        assertEquals(listOf(v2019, v2022), result.shown)
        assertFalse("videos are never read", reader.reads.contains(5L))
    }

    @Test fun videosAreReadAfterAllPhotosAndOnlySearchHearsOfThem() = runBlocking {
        val photos = FakeReader(answers())
        val order = ArrayList<LocationReading?>()
        lateinit var spot: SameSpotService
        val videos = PhotoLocationReader { order += spot.reading.value; PhotoLocationRead.Located(oia) }
        spot = SameSpotService(photos, PhotoLocationIndex(tempFile()), { true },
            scope = CoroutineScope(Dispatchers.Unconfined), zone = { zone }, videos = videos)
        spot.prepare(listOf(video) + library.filter { !it.isVideo })
        assertEquals(listOf(1L, 2L, 3L, 4L), photos.reads)
        assertEquals("while it reads it says how far it is", listOf(LocationReading(0, 5)), order)
        assertNull("nothing left to read", spot.reading.value)
        assertEquals(oia.latitude, spot.knownPlace(video)!!.latitude, 1e-9)
        assertNull(spot.knownLocation(video))
        assertFalse("a video is no visit", video in spot.find(now, library)!!.visits)
    }

    @Test fun positionsAreCachedPerFileRevisionAndSurviveARestart() = runBlocking {
        val file = tempFile()
        val first = FakeReader(answers())
        service(first, file).apply { prepare(library) }
        assertTrue(file.isFile)
        val second = FakeReader(answers())
        val again = service(second, file)
        again.prepare(library)
        assertEquals(listOf(v2019, v2022), again.find(now, library)!!.visits)
        assertTrue("nothing re-read after a restart", second.reads.isEmpty())
        // An edited file (new generation) is read again.
        val edited = MediaRecord(id = 2, uri = v2019.uri, name = v2019.name, relativePath = v2019.relativePath,
            sizeBytes = v2019.sizeBytes, takenAtMillis = v2019.takenAtMillis, isVideo = false,
            modifiedAtSeconds = 9L, generationModified = 9L)
        again.find(now, listOf(now, edited))
        val third = FakeReader(answers())
        service(third, file).apply { prepare(listOf(now, edited)) }
        assertEquals(listOf(2L), third.reads)
    }

    @Test fun redactedPositionsMatchNothing() = runBlocking {
        // Without ACCESS_MEDIA_LOCATION Android zeroes GPS: the reader sees no place.
        val redacted = FakeReader(mutableMapOf())
        val spot = service(redacted, tempFile())
        spot.prepare(library)
        assertNull(spot.find(now, library))
    }

    @Test fun unavailableReadsAreNotCachedAndTriedAgain() = runBlocking {
        val file = tempFile()
        val flaky = FakeReader(answers().apply { put(2L, PhotoLocationRead.Unavailable("IOException: busy")) })
        val spot = service(flaky, file)
        spot.prepare(library)
        assertEquals(listOf(v2022), spot.find(now, library)!!.visits)
        val fixed = FakeReader(answers())
        val later = service(fixed, file)
        later.prepare(library)
        assertEquals(listOf(2L), fixed.reads)
        assertEquals(listOf(v2019, v2022), later.find(now, library)!!.visits)
    }

    @Test fun revokedAccessDropsEveryStoredPositionAndAnswersNothing() = runBlocking {
        val file = tempFile()
        var granted = true
        val spot = service(FakeReader(answers()), file) { granted }
        spot.prepare(library)
        assertEquals(2, spot.find(now, library)!!.visits.size)
        granted = false
        assertNull(spot.find(now, library))
        assertFalse("stored positions are deleted", file.exists())
        spot.prepare(library)
        assertFalse(file.exists())
    }

    @Test fun aPhotoWithoutPositionShowsNothing() = runBlocking {
        val spot = service(FakeReader(answers().apply { remove(1L) }), tempFile())
        spot.prepare(library)
        assertNull(spot.find(now, library))
        assertNull("videos never get a same-spot answer", spot.find(video, library))
    }

    @Test fun visitsOnlyComeFromPositionsReadSoFar() = runBlocking {
        // Before the background read reaches a photo, it is simply not a visit yet.
        val spot = service(FakeReader(answers()), tempFile())
        assertNull(spot.find(now, library))
        spot.prepare(library)
        assertEquals(2, spot.find(now, library)!!.visits.size)
    }

    /** TRIP-ROUTE (#1786): a library asked for while a fill runs is read once that fill completes. */
    @Test fun prepareIfIdleQueuesTheNewestLibraryUntilTheRunningFillEnds() = runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        val reads = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val reader = object : PhotoLocationReader {
            override fun read(record: MediaRecord): PhotoLocationRead {
                if (record.id == 1L) gate.await()
                reads += record.id
                return PhotoLocationRead.Located(oia)
            }
        }
        val spot = SameSpotService(reader, PhotoLocationIndex(tempFile()), { true },
            scope = CoroutineScope(Dispatchers.Default), zone = { zone })
        val first = listOf(now)
        val added = record(9, at(2025, 3, 1))
        spot.prepareIfIdle(first)
        spot.prepareIfIdle(listOf(now, added))   // first fill still running: queued, not dropped
        gate.countDown()
        val deadline = System.currentTimeMillis() + 5_000
        while (spot.knownLocation(added) == null && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(oia, spot.knownLocation(added))
        assertEquals(1, reads.count { it == 1L })
    }

    /** #2592: leaving out the photos taken elsewhere first changes no answer. */
    @Test fun anyLibraryGetsTheAnswerOfEveryPhotoLookedAt() = runBlocking {
        val random = Random(2592)
        repeat(300) {
            val spots = List(3) { SameSpotCoordinate.of(36.46 + random.nextDouble() * 0.004, 25.37 + random.nextDouble() * 0.004)!! }
            val photos = List(40) { record(1L + it, at(2015 + random.nextInt(11), 1 + random.nextInt(12), 1 + random.nextInt(28)),
                video = random.nextInt(8) == 0, size = 100L + random.nextInt(30)) }
            val places = photos.associate { photo -> photo.id to when (random.nextInt(5)) {
                0 -> PhotoLocationRead.NoLocation
                1 -> PhotoLocationRead.Located(SameSpotCoordinate.of(-36.46, 25.37)!!)
                else -> PhotoLocationRead.Located(spots.random(random))
            } }
            val spot = service(FakeReader(places.toMutableMap()), tempFile())
            spot.prepare(photos)
            // Edited since it was read: not known any more.
            val library = photos.map { if (random.nextInt(9) == 0) it.copy(generationModified = 5L) else it }
            for (current in photos.take(8)) {
                val here = (places.getValue(current.id) as? PhotoLocationRead.Located)?.coordinate
                val expected = if (current.isVideo) null else SameSpotFinder.find(current.id, current.takenAtMillis, here,
                    library.filter { !it.isVideo && it.generationModified == 1L }.map {
                        SameSpotCandidate(it.id, it.takenAtMillis, (places.getValue(it.id) as? PhotoLocationRead.Located)?.coordinate,
                            identity = SameSpotService.identityOf(it))
                    }, zone, currentIdentity = SameSpotService.identityOf(current))
                val answer = spot.find(current, library)
                assertEquals(expected?.all?.map { it.id }, answer?.visits?.map { it.id })
                assertEquals(expected?.shown?.map { it.id }, answer?.shown?.map { it.id })
            }
        }
    }

    /** #2592: asked after every swipe, so a library far from here costs no object per photo. */
    @Test fun photosTakenElsewhereCostNoObjectEach() {
        val index = PhotoLocationIndex(null)
        val far = List(60_000) { record(it + 1L, at(2020, 1, 1)) }
        far.forEachIndexed { i, photo -> index.store(photo, if (i % 3 == 0) PhotoLocationRead.NoLocation
            else PhotoLocationRead.Located(SameSpotCoordinate.of(52.0 + i % 100 * 0.01, 4.90)!!)) }
        assertEquals(0, index.near(oia).size)
        val before = threadAllocatedBytes() ?: return
        assertEquals(0, index.near(oia).size)
        val used = threadAllocatedBytes()!! - before
        assertTrue("$used bytes", used < 10_000)
    }

    /** #2592: every save writes the whole file, so a first fill of a large library may not save every 400 photos. */
    @Test fun aLongFillSavesWhenTheFileIsASixteenthBehind() {
        val file = tempFile()
        val index = PhotoLocationIndex(file)
        val place = PhotoLocationRead.Located(oia)
        fun read(ids: LongRange, generation: Long) = ids.forEach {
            index.store(record(it, at(2020, 1, 1)).copy(generationModified = generation), place)
        }
        fun known(generation: Long) = PhotoLocationIndex(file).run {
            load(); (1L..1_700L).count { knows(record(it, at(2020, 1, 1)).copy(generationModified = generation)) }
        }
        read(1L..1_600L, 1L); index.saveWhenBehind()
        assertEquals(1_600, known(1L))
        read(1_601L..1_650L, 1L); index.saveWhenBehind()
        assertEquals("fifty are not worth a whole file", 1_600, known(1L))
        // Photos read again after they changed add no entry, and are saved as well.
        read(1L..200L, 2L); index.saveWhenBehind()
        assertEquals(200, known(2L)); assertEquals(1_450, known(1L))
        read(201L..210L, 2L); index.save()
        assertEquals("the end of a fill saves everything", 210, known(2L))
    }
}
