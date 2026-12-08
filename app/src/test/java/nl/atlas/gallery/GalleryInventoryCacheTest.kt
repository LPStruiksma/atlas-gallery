package nl.atlas.gallery

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import nl.atlas.gallery.featureface.toDurableFaceKey
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invented metadata only; no Android provider or private media. */
class GalleryInventoryCacheTest {
    private val full = GalleryMediaGrant(true, true, false)
    private val selected = GalleryMediaGrant(false, false, true)
    private val none = GalleryMediaGrant(false, false, false)

    private fun record(id: Long, video: Boolean = false) = MediaRecord(
        id = id, uri = "content://media/external_primary/${if (video) "video" else "images"}/media/$id",
        name = "Invented $id.jpg", relativePath = "DCIM/SYNTHETIC-${id % 3}/",
        sizeBytes = id * 10, takenAtMillis = id * 1000, isVideo = video,
        durationMillis = if (video) 4200L else 0L, modifiedAtSeconds = id + 7,
        volumeName = if (id % 2 == 0L) "external_primary" else "1234-ABCD",
        providerVersion = if (id % 5 == 0L) null else "v$id".take(3),
        generationModified = id * 3, widthPixels = 4000, heightPixels = 3000,
        orientationDegrees = if (id % 4 == 0L) 90 else 0,
        isFavorite = id % 2 == 0L, favoriteKnown = id % 3 != 0L,
        dateSource = MediaDateSource.values()[(id % MediaDateSource.values().size).toInt()])

    private fun roundTrip(grant: GalleryMediaGrant, items: List<MediaRecord>) =
        ByteArrayOutputStream().also { GalleryInventoryCacheCodec.encode(it, grant, items) }
            .toByteArray()

    @Test fun revokeDuringWriteNeverPublishesLateCache() {
        val dir = Files.createTempDirectory("atlas-cache-revoke-").toFile()
        try {
            val destination = java.io.File(dir, "inventory.bin")
            val cache = GalleryInventoryCacheFile(destination)
            val encoding = CountDownLatch(1)
            val release = CountDownLatch(1)
            val failure = AtomicReference<Throwable?>()
            val writer = Thread {
                try {
                    cache.write(full, listOf(record(1))) {
                        // Codec calls this while building its string table,
                        // after the writer has entered the serialized section.
                        encoding.countDown()
                        check(release.await(5, TimeUnit.SECONDS)) { "write never released" }
                    }
                } catch (t: Throwable) {
                    failure.set(t)
                }
            }
            writer.start()
            assertTrue("writer did not enter encode", encoding.await(5, TimeUnit.SECONDS))
            val revoker = Thread { cache.revoke() }
            revoker.start()
            // Wait for invalidation before releasing the paused writer:
            // this forces the precise late-write race rather than relying on scheduling.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!cache.isInvalidatedForTest() && System.nanoTime() < deadline) {
                Thread.yield()
            }
            assertTrue("revoke did not invalidate", cache.isInvalidatedForTest())
            release.countDown()
            writer.join(5_000)
            revoker.join(5_000)
            assertFalse("writer stuck", writer.isAlive)
            assertFalse("revoker stuck", revoker.isAlive)
            assertNull(failure.get())
            assertFalse(destination.exists())
            assertFalse(java.io.File(dir, "inventory.bin.tmp").exists())
            cache.write(full, listOf(record(2)))
            assertFalse("stale writer revived revoked cache", destination.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun queuedRevokeCleanupCannotEraseCacheAfterRestore() {
        val dir = Files.createTempDirectory("atlas-cache-regrant-").toFile()
        try {
            val destination = java.io.File(dir, "inventory.bin")
            val cache = GalleryInventoryCacheFile(destination)

            cache.write(full, listOf(record(1)))
            assertTrue(destination.isFile)
            // Simulate the UI revoking access and queuing a cleanup that has
            // not yet started on the IO dispatcher.
            cache.invalidate()
            assertNull(cache.read())

            // New permission arrives before that queued cleanup executes.
            cache.restore(full)
            assertFalse("old grant bytes survived restore", destination.exists())
            cache.write(full, listOf(record(2)))
            assertEquals(listOf(record(2)), cache.read()!!.items)

            // Execute the old revoke's delayed cleanup after the new write.
            cache.deleteIfRevoked()
            assertEquals("old cleanup erased new grant", listOf(record(2)), cache.read()!!.items)
            assertFalse(java.io.File(dir, "inventory.bin.tmp").exists())

            // A later revocation still removes the cache.
            cache.invalidate()
            cache.deleteIfRevoked()
            assertFalse(destination.exists())
            assertNull(cache.read())
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * #284: every cold start refreshes "for access change". Under the same,
     * never-revoked full grant that refresh must keep the trusted cache on
     * disk until the new scan overwrites it; otherwise a process killed while
     * the scan runs leaves background People work with no inventory.
     */
    @Test fun coldStartRefreshUnderTheSameFullGrantKeepsTheTrustedCache() {
        val dir = Files.createTempDirectory("atlas-cache-coldstart-").toFile()
        try {
            val destination = java.io.File(dir, "inventory.bin")
            val cache = GalleryInventoryCacheFile(destination)
            cache.write(full, listOf(record(1), record(2)))
            java.io.File(dir, "inventory.bin.tmp").writeText("half-written")

            cache.restore(full)
            assertTrue("cold start erased the trusted cache", destination.isFile)
            assertEquals(full, cache.read()!!.grant)
            assertEquals(listOf(record(1), record(2)), cache.read()!!.items)
            assertFalse("a stale temp file survived", java.io.File(dir, "inventory.bin.tmp").exists())

            // Images-only after full: the bytes stay, and the exact-grant
            // reader (background People) still refuses them by their grant.
            cache.restore(GalleryMediaGrant(true, false, false))
            assertEquals(full, cache.read()!!.grant)

            // A selected-photos scope may have changed its selection under
            // the same flags: never keep those bytes.
            cache.write(selected, listOf(record(3)))
            cache.restore(selected)
            assertFalse(destination.exists())

            // No access at all: nothing survives.
            cache.write(full, listOf(record(4)))
            cache.restore(GalleryMediaGrant(false, false, false))
            assertFalse(destination.exists())

            // Revoked generation: cleared even when the same grant returns.
            cache.write(full, listOf(record(5)))
            cache.invalidate()
            cache.restore(full)
            assertFalse(destination.exists())
            cache.write(full, listOf(record(6)))
            assertEquals(listOf(record(6)), cache.read()!!.items)
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * #435: building the wrapper and starting a restore touch no file (both run
     * on Main), and the old bytes are still gone before anything can read or
     * overwrite them, whichever of settle/read/write/delete runs first.
     */
    @Test fun beginRestoreDoesNoIoAndTheNextAccessSettlesIt() {
        val dir = Files.createTempDirectory("atlas-cache-deferred-").toFile()
        try {
            val destination = java.io.File(dir, "inventory.bin")
            var resolved = 0
            val cache = GalleryInventoryCacheFile { resolved++; destination }
            cache.invalidate()
            cache.beginRestore(selected)
            assertEquals("the file was resolved on the constructing thread", 0, resolved)

            cache.write(selected, listOf(record(1)))
            assertEquals(1, resolved)
            java.io.File(dir, "inventory.bin.tmp").writeText("half-written")

            // A selected scope clears the file: the read sees nothing.
            cache.beginRestore(selected)
            assertTrue("beginRestore deleted on the calling thread", destination.isFile)
            assertNull(cache.read())
            assertFalse(destination.exists())
            assertFalse(java.io.File(dir, "inventory.bin.tmp").exists())

            // A write after a pending clear lands, and is not erased by settle.
            cache.write(full, listOf(record(2)))
            cache.beginRestore(GalleryMediaGrant(false, false, false))
            cache.write(full, listOf(record(3)))
            cache.settle()
            assertEquals(listOf(record(3)), cache.read()!!.items)

            // Same full grant: the trusted bytes stay, only the temp file goes.
            java.io.File(dir, "inventory.bin.tmp").writeText("half-written")
            cache.beginRestore(full)
            cache.settle()
            assertEquals(listOf(record(3)), cache.read()!!.items)
            assertFalse(java.io.File(dir, "inventory.bin.tmp").exists())

            // A full-grant restore never downgrades a pending clear.
            cache.beginRestore(selected)
            cache.beginRestore(full)
            cache.deleteIfRevoked()
            assertFalse(destination.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun identicalSuccessfullyPersistedSnapshotSkipsRewriteButChangesPersist() {
        val dir = Files.createTempDirectory("atlas-cache-dedup-").toFile()
        try {
            val destination = java.io.File(dir, "inventory.bin")
            val cache = GalleryInventoryCacheFile(destination)
            val items = listOf(record(1), record(2))
            val checkpoint = GalleryMediaCheckpoint(
                mapOf("external_primary" to "version-1"), mapOf("external_primary" to 3L))
            val newerCheckpoint = GalleryMediaCheckpoint(
                mapOf("external_primary" to "version-1"), mapOf("external_primary" to 4L))
            cache.write(full, items, checkpoint)
            val bytes = destination.readBytes()
            assertEquals(1L, cache.successfulWritesForTest())
            cache.write(full, items.toList(), checkpoint)
            assertEquals(1L, cache.successfulWritesForTest())
            assertTrue(bytes.contentEquals(destination.readBytes()))
            cache.write(full, items, newerCheckpoint)
            assertEquals(2L, cache.successfulWritesForTest())
            assertEquals(newerCheckpoint, cache.read()!!.checkpoint)
            cache.write(full, items + record(3), newerCheckpoint)
            assertEquals(3L, cache.successfulWritesForTest())
            assertEquals(3, cache.read()!!.items.size)
            cache.write(GalleryMediaGrant(true, false, false), items, newerCheckpoint)
            assertEquals(4L, cache.successfulWritesForTest())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun failedOrClearedPersistenceNeverSuppressesRetry() {
        val dir = Files.createTempDirectory("atlas-cache-retry-").toFile()
        try {
            val destination = java.io.File(dir, "inventory.bin")
            val cache = GalleryInventoryCacheFile(destination)
            val items = listOf(record(1))
            cache.write(full, items) { throw IllegalStateException("synthetic write failure") }
            assertEquals(0L, cache.successfulWritesForTest())
            cache.write(full, items)
            assertEquals(1L, cache.successfulWritesForTest())
            cache.write(full, items) { throw AssertionError("equal snapshot must skip encoding") }
            assertEquals(1L, cache.successfulWritesForTest())
            cache.invalidate()
            cache.restore(full)
            cache.write(full, items)
            assertEquals(2L, cache.successfulWritesForTest())
            cache.restore(selected)
            cache.write(full, items)
            assertEquals(3L, cache.successfulWritesForTest())
        } finally {
            dir.deleteRecursively()
        }
    }


    /**
     * #1233 spec rev 2. CI prints real elapsed write times and bytes for a
     * synthetic 250,000-row list. The legacy baseline repeats exactly the old
     * encode + atomic rename on every publication. The optimized path uses the
     * production file wrapper; neither path uses real media or provider data.
     *
     * Nine publications: seed, unchanged cold scan, five successive one-row
     * deltas, and two checkpoint-only updates. Each persisted publication is
     * read back in order, and bytes are compared across both implementations.
     * Disk read assertions are outside the measured write duration.
     */
    @Test fun synthetic250kBeforeAfterWritesBytesTimingsAndPublicationOrdering() {
        val dir = Files.createTempDirectory("atlas-cache-250k-").toFile()
        try {
            val rows = (1L..250_000L).map { record(it) }
            val checkpoint10 = GalleryMediaCheckpoint(
                mapOf("external_primary" to "version-1"),
                mapOf("external_primary" to 10L))
            val checkpoint11 = GalleryMediaCheckpoint(
                mapOf("external_primary" to "version-1"),
                mapOf("external_primary" to 11L))
            val checkpoint12 = GalleryMediaCheckpoint(
                mapOf("external_primary" to "version-1"),
                mapOf("external_primary" to 12L))
            val publications = ArrayList<Pair<List<MediaRecord>, GalleryMediaCheckpoint>>()
            publications.add(rows to checkpoint10)
            publications.add(rows to checkpoint10) // unchanged cold scan
            var latest = rows
            for (delta in 1..5) {
                val changed = ArrayList(latest)
                val index = 249_995 + delta - 1
                changed[index] = changed[index].copy(
                    generationModified = 500_000L + delta)
                latest = changed
                publications.add(latest to checkpoint10)
            }
            publications.add(latest to checkpoint11)
            publications.add(latest to checkpoint12)

            data class Sample(val writes: Long, val bytes: Long, val nanos: Long)
            fun run(mode: String, optimized: Boolean): List<Sample> {
                val destination = java.io.File(dir, "$mode.bin")
                val cache = GalleryInventoryCacheFile(destination)
                val samples = ArrayList<Sample>()
                for ((step, publication) in publications.withIndex()) {
                    val (items, checkpoint) = publication
                    val before = cache.successfulWritesForTest()
                    val started = System.nanoTime()
                    if (optimized) {
                        cache.write(full, items, checkpoint)
                    } else {
                        // This is the pre-optimization unconditional write path,
                        // including the same codec, flush and rename semantics.
                        val temp = java.io.File(dir, "$mode.tmp")
                        temp.outputStream().use {
                            GalleryInventoryCacheCodec.encode(it, full, items,
                                checkpoint = checkpoint)
                        }
                        assertTrue("baseline atomic rename", temp.renameTo(destination))
                    }
                    val nanos = System.nanoTime() - started
                    val writes = if (optimized)
                        cache.successfulWritesForTest() - before else 1L
                    val bytes = if (writes > 0) destination.length() else 0L
                    val persisted = destination.inputStream().use {
                        GalleryInventoryCacheCodec.decode(it)!!
                    }
                    // Every publication must leave exactly its contents and
                    // checkpoint on disk, including the last changed row.
                    assertEquals("row count step $step", items.size, persisted.items.size)
                    assertEquals("last row step $step", items.last(), persisted.items.last())
                    assertEquals("checkpoint step $step", checkpoint, persisted.checkpoint)
                    assertEquals("first row step $step", items.first(), persisted.items.first())
                    println("PERF_CACHE_250K mode=$mode step=$step rows=250000 " +
                        "writes=$writes bytes=$bytes write_nanos=$nanos")
                    samples.add(Sample(writes, bytes, nanos))
                }
                return samples
            }
            val before = run("before", false)
            val after = run("after", true)
            assertEquals(9L, before.sumOf { it.writes })
            assertEquals(8L, after.sumOf { it.writes })
            assertEquals(0L, after[1].writes)
            assertEquals(0L, after[1].bytes)
            for (step in 2 until publications.size) {
                assertEquals("delta/checkpoint must persist at step $step",
                    1L, after[step].writes)
            }
            assertTrue(after.sumOf { it.bytes } < before.sumOf { it.bytes })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun everyFieldSurvivesRoundTrip() {
        val items = (1L..40L).map { record(it, video = it % 7 == 0L) } +
            record(41).copy(uri = "content://odd/uri/without-id")
        val decoded = GalleryInventoryCacheCodec.decode(
            ByteArrayInputStream(roundTrip(selected, items)))!!
        assertEquals(selected, decoded.grant)
        assertEquals(items, decoded.items)
    }

    @Test fun unknownOrientationPreservesRecordAndDurableFaceRevision() {
        for (video in listOf(false, true)) {
            val original = record(if (video) 74L else 72L, video = video)
                .copy(orientationDegrees = Int.MIN_VALUE)
            val decoded = GalleryInventoryCacheCodec.decode(
                ByteArrayInputStream(roundTrip(full, listOf(original))))!!.items.single()
            assertEquals(original, decoded)
            assertEquals(
                original.toFaceVisibleMedia(editorRevision = 0L).toDurableFaceKey(),
                decoded.toFaceVisibleMedia(editorRevision = 0L).toDurableFaceKey()
            )
            // The old 16-bit cache read unknown rotation as measured zero,
            // changing the source revision even though identity was unchanged.
            val measuredZero = original.copy(orientationDegrees = 0)
                .toFaceVisibleMedia(editorRevision = 0L).toDurableFaceKey()
            val unknown = original.toFaceVisibleMedia(editorRevision = 0L).toDurableFaceKey()
            assertEquals(unknown.canonicalMediaKey, measuredZero.canonicalMediaKey)
            assertFalse(unknown.sourceRevision == measuredZero.sourceRevision)
        }
    }

    @Test fun canonicalOrientationsRoundTrip() {
        val items = listOf(0, 90, 180, 270).mapIndexed { index, orientation ->
            record(101L + index).copy(orientationDegrees = orientation)
        }
        assertEquals(items, GalleryInventoryCacheCodec.decode(
            ByteArrayInputStream(roundTrip(full, items)))!!.items)
    }

    @Test fun oldVersionOneCacheIsRejected() {
        val bytes = roundTrip(full, listOf(record(1)))
        // Header: four-byte magic followed by four-byte big-endian codec version.
        bytes[4] = 0
        bytes[5] = 0
        bytes[6] = 0
        bytes[7] = 1
        assertNull(GalleryInventoryCacheCodec.decode(ByteArrayInputStream(bytes)))
    }

    @Test fun largeLibraryStaysCompact() {
        val items = (1L..20_000L).map { record(it) }
        val bytes = roundTrip(full, items)
        // Shared folders/volumes/URI prefixes are interned once.
        assertTrue("size ${bytes.size}", bytes.size < items.size * 100)
        assertEquals(items.size, GalleryInventoryCacheCodec.decode(
            ByteArrayInputStream(bytes))!!.items.size)
    }

    @Test fun truncatedOrForeignFilesAreIgnored() {
        val bytes = roundTrip(full, (1L..10L).map { record(it) })
        assertNull(GalleryInventoryCacheCodec.decode(
            ByteArrayInputStream(bytes.copyOf(bytes.size - 3))))
        assertNull(GalleryInventoryCacheCodec.decode(
            ByteArrayInputStream(bytes + byteArrayOf(1))))
        assertNull(GalleryInventoryCacheCodec.decode(ByteArrayInputStream(ByteArray(0))))
        assertNull(GalleryInventoryCacheCodec.decode(
            ByteArrayInputStream("not a cache".toByteArray())))
    }

    @Test fun cacheFillsOnlyTheInitialEmptyPublication() {
        val initial = GalleryPublishedInventory(0L, emptyList())
        assertTrue(mayShowCachedGalleryInventory(initial, full, false, full))
        assertTrue(mayShowCachedGalleryInventory(initial, selected, false, selected))
        // Never over a real scan, after revocation or without a live grant.
        val scanned = GalleryPublishedInventory(3L, listOf(record(1)), full)
        assertFalse(mayShowCachedGalleryInventory(scanned, full, false, full))
        assertFalse(mayShowCachedGalleryInventory(
            GalleryPublishedInventory(4L, emptyList(), full), full, false, full))
        assertFalse(mayShowCachedGalleryInventory(initial, full, true, full))
        assertFalse(mayShowCachedGalleryInventory(initial, none, false, full))
        // Switching between selected photos and full access waits for the scan.
        assertFalse(mayShowCachedGalleryInventory(initial, full, false, selected))
        assertFalse(mayShowCachedGalleryInventory(initial, selected, false, full))
        assertFalse(mayShowCachedGalleryInventory(initial, full, false, none))
    }

    @Test fun cachedSnapshotIsShownButNeverCountsAsAScanForTheGrant() {
        val items = listOf(record(1))
        val cached = GalleryPublishedInventory(0L, items, full, fromCache = true)
        assertTrue(cached.showable(full))
        assertTrue(cached.displayItems(full) === items)
        assertNull(cached.scanBoundGrant)
        assertFalse(cached.matchesGrantedScope(full))
        assertTrue(needsNewGrantBoundScan(full, cached.scanBoundGrant, null))
    }

    @Test fun staleOrNarrowerPublicationStaysOnScreenUntilRefreshLands() {
        val items = listOf(record(1), record(2))
        val old = GalleryPublishedInventory(7L, items, full)
        // #505: a re-picked or narrowed grant no longer blanks the gallery.
        assertTrue(old.displayItems(selected) === items)
        assertTrue(old.displayItems(GalleryMediaGrant(true, false, false)) === items)
        // Full access loss still empties it, and so do unbound placeholders.
        assertTrue(old.displayItems(none).isEmpty())
        assertTrue(GalleryPublishedInventory(8L, items).displayItems(full).isEmpty())
        assertTrue(GalleryPublishedInventory(9L, emptyList()).displayItems(full).isEmpty())
    }

    // #41: the phone's bug report has two fatal OutOfMemoryErrors in decode and
    // one in encode. The cache is an optimisation and must never end the app.
    @Test fun heapExhaustionWhileReadingMeansNoCacheNotACrash() {
        val dir = Files.createTempDirectory("atlas-cache-oom-read-").toFile()
        try {
            val cache = GalleryInventoryCacheFile(java.io.File(dir, "inventory.bin"))
            cache.write(full, listOf(record(1), record(2)))
            assertNull(cache.read { throw OutOfMemoryError("synthetic") })
            // The file is untouched: a later read with heap to spare succeeds.
            assertEquals(2, cache.read()?.items?.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun heapExhaustionWhileWritingKeepsThePreviousCache() {
        val dir = Files.createTempDirectory("atlas-cache-oom-write-").toFile()
        try {
            val destination = java.io.File(dir, "inventory.bin")
            val cache = GalleryInventoryCacheFile(destination)
            cache.write(full, listOf(record(1)))
            cache.write(full, listOf(record(1), record(2), record(3))) {
                throw OutOfMemoryError("synthetic")
            }
            assertEquals(1, cache.read()?.items?.size)
            assertFalse(java.io.File(dir, "inventory.bin.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun witnessDistinguishesReadOutcomesWithoutChangingNullableApi() {
        val dir = Files.createTempDirectory("atlas-cache-witness-").toFile()
        try {
            val file = java.io.File(dir, "inventory.bin")
            val cache = GalleryInventoryCacheFile(file)
            val events = mutableListOf<Triple<String, String, Throwable?>>()
            val sink = CacheReadDiagnostic { stage, outcome, error ->
                events.add(Triple(stage, outcome, error))
            }
            fun terminal(expected: String) {
                assertEquals(listOf(expected),
                    events.filter { it.first == "read" }.map { it.second })
                events.clear()
            }
            assertNull(cache.read(sink))
            terminal("not_file")
            cache.write(full, listOf(record(1)))
            assertEquals(cache.read(), cache.read(sink))
            terminal("hit")
            val good = file.readBytes()
            file.writeBytes(good.copyOf().also { it[0] = 0 })
            assertNull(cache.read(sink))
            terminal("invalid_header")
            file.writeBytes(good + byteArrayOf(1))
            assertNull(cache.read(sink))
            terminal("trailing_bytes")
            file.writeBytes(good.copyOf(good.size - 3))
            assertNull(cache.read(sink))
            assertTrue(events.any { it.first == "decode" && it.third is java.io.EOFException })
            terminal("decode_exception")
            file.writeBytes(good)
            val cancelled = java.util.concurrent.CancellationException("synthetic cancellation")
            assertTrue(runCatching { cache.read(sink) { throw cancelled } }.exceptionOrNull() === cancelled)
            terminal("cancelled")
            assertNull(cache.read(sink) { throw OutOfMemoryError("synthetic exhaustion") })
            terminal("out_of_memory")
            cache.invalidate()
            assertNull(cache.read(sink))
            terminal("revoked")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun witnessPreservesThrowingProviderAndFullExceptionObject() {
        val original = java.io.IOException("synthetic setup", IllegalStateException("synthetic cause"))
        original.addSuppressed(java.io.IOException("synthetic suppressed"))
        val cache = GalleryInventoryCacheFile { throw original }
        val events = mutableListOf<Triple<String, String, Throwable?>>()
        val sink = CacheReadDiagnostic { stage, outcome, error ->
            events.add(Triple(stage, outcome, error))
        }
        assertTrue(runCatching { cache.read() }.exceptionOrNull() === original)
        assertTrue(runCatching { cache.read(sink) }.exceptionOrNull() === original)
        val terminal = events.single { it.first == "read" }
        assertEquals("pre_open_exception", terminal.second)
        assertTrue(terminal.third === original)
        val trace = terminal.third!!.stackTraceToString()
        assertTrue(trace.contains("synthetic setup"))
        assertTrue(trace.contains("synthetic cause"))
        assertTrue(trace.contains("synthetic suppressed"))
        assertTrue(trace.contains("witnessPreservesThrowingProviderAndFullExceptionObject"))
        assertTrue(runCatching {
            cache.read(CacheReadDiagnostic { _, _, _ -> error("synthetic sink failure") })
        }.exceptionOrNull() === original)
    }

    @Test fun witnessDoesNotChangeDecoderFallbackOrSuccessfulReadWhenSinkFails() {
        val sink = CacheReadDiagnostic { _, _, _ -> throw OutOfMemoryError("synthetic diagnostic failure") }
        val good = roundTrip(full, listOf(record(1)))
        assertEquals(listOf(record(1)), GalleryInventoryCacheCodec.decode(
            ByteArrayInputStream(good), sink)?.items)
        assertNull(GalleryInventoryCacheCodec.decode(ByteArrayInputStream(byteArrayOf()), sink))
        val original = java.io.IOException("synthetic decoder failure")
        val errors = mutableListOf<Throwable>()
        val throwing = object : java.io.InputStream() {
            override fun read(): Int = throw original
        }
        assertNull(GalleryInventoryCacheCodec.decode(throwing,
            CacheReadDiagnostic { _, _, error -> if (error != null) errors.add(error) }))
        assertTrue(errors.single() === original)
    }

    @Test fun witnessRetainsDecodeAndCloseFailuresAndFinalFileOutcomeWins() {
        val dir = Files.createTempDirectory("atlas-cache-close-witness-").toFile()
        try {
            val file = java.io.File(dir, "inventory.bin")
            file.writeBytes(roundTrip(full, listOf(record(1))))
            val decodeError = java.io.IOException("synthetic decode")
            val closeError = java.io.IOException("synthetic close")
            val events = mutableListOf<Triple<String, String, Throwable?>>()
            val sink = CacheReadDiagnostic { stage, outcome, error ->
                events.add(Triple(stage, outcome, error))
            }
            val both = GalleryInventoryCacheFile(file) {
                object : java.io.InputStream() {
                    override fun read(): Int = throw decodeError
                    override fun close() { throw closeError }
                }
            }
            assertNull(both.read())
            assertNull(both.read(sink))
            assertTrue(events.any { it.first == "decode" && it.second == "decode_exception" && it.third === decodeError })
            assertEquals(Triple("read", "file_exception", closeError),
                events.single { it.first == "read" })
            events.clear()

            val hitThenClose = GalleryInventoryCacheFile(file) {
                object : java.io.FilterInputStream(ByteArrayInputStream(file.readBytes())) {
                    override fun close() { throw closeError }
                }
            }
            assertNull(hitThenClose.read(sink))
            assertTrue(events.any { it.first == "decode" && it.second == "hit" })
            assertEquals(Triple("read", "file_exception", closeError),
                events.single { it.first == "read" })
            events.clear()

            val openError = java.io.IOException("synthetic open")
            val openFails = GalleryInventoryCacheFile(file) { throw openError }
            assertNull(openFails.read())
            assertNull(openFails.read(sink))
            assertEquals(listOf(Triple("read", "file_exception", openError)), events)
        } finally {
            dir.deleteRecursively()
        }
    }
}
