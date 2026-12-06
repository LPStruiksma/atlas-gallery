package nl.atlas.gallery.featureshare

import nl.atlas.gallery.featureshare.ShareDerivativeStore.BudgetLimit
import nl.atlas.gallery.featureshare.ShareDerivativeStore.CommitResult
import nl.atlas.gallery.featureshare.ShareDerivativeStore.StageResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * #1124 witness (a): boundary behaviour of the exact production store class with
 * an injected elapsed clock and boot identity. Synthetic bytes only.
 */
class ShareDerivativeStoreTest {
    private lateinit var root: File
    private var now = 1_000_000L
    private var boot: Int? = 7
    private val revoked = Collections.synchronizedList(mutableListOf<String>())

    @Before fun setUp() {
        root = Files.createTempDirectory("share-store").toFile()
    }

    @After fun tearDown() {
        root.deleteRecursively()
    }

    private fun store() = ShareDerivativeStore(root, { now }, { boot }, { revoked += it })

    private fun publish(store: ShareDerivativeStore, bytes: ByteArray = PNG, mime: String = "image/png"): String {
        val staged = store.stage(mime, bytes.size.toLong()) as StageResult.Staged
        assertNull(store.write(staged.stage, ByteArrayInputStream(bytes)))
        return (store.commit(staged.stage) as CommitResult.Published).token
    }

    private fun committedFiles() = File(root, "committed").listFiles()!!.map { it.name }.toSet()

    @Test fun publishesImmutableNeutralEntry() {
        val store = store()
        val token = publish(store)
        val entry = store.resolve(token)!!
        assertEquals("image/png", entry.mime)
        assertEquals("share.png", entry.displayName)
        assertEquals(PNG.size.toLong(), entry.size)
        assertTrue(entry.file.readBytes().contentEquals(PNG))
        // No token, source path or original name in any stored file name.
        assertTrue(committedFiles().all { Regex("[0-9a-f]{64}\\.(rec|bin|tok)").matches(it) })
        assertFalse(committedFiles().any { it.contains(token) })
    }

    @Test fun expiryBoundariesOnElapsedClock() {
        val publishedAt = now
        val token = publish(store())
        val deadline = publishedAt + ShareDerivativeStore.TTL_MS
        // Fresh store instances each read the persisted record, as after process recreation.
        now = deadline - 1
        assertNotNull(store().resolve(token))
        now = deadline
        assertNull(store().resolve(token))
        assertEquals(listOf(token), revoked.toList())
        assertTrue("expired entry removed by the read boundary", committedFiles().isEmpty())
        now = deadline + 1
        assertNull(store().resolve(token))
    }

    @Test fun deadlinePlusOneDeniesWithoutPriorCleanup() {
        val token = publish(store())
        now += ShareDerivativeStore.TTL_MS + 1
        assertEquals(3, committedFiles().size)
        assertNull(store().resolve(token))
        assertEquals(listOf(token), revoked.toList())
        assertTrue(committedFiles().isEmpty())
    }

    @Test fun persistedRecordCarriesExactDeadlineAndBoot() {
        val publishedAt = now
        val store = store()
        val token = publish(store)
        val record = store().persistedRecord(token)!!
        assertEquals(publishedAt, record.published)
        assertEquals(ShareDerivativeStore.TTL_MS, record.deadline - record.published)
        assertEquals(7, record.bootCount)
        assertEquals(ShareDerivativeStore.TTL_MS, store.nextDeadlineDelayMs())
    }

    @Test fun wallClockIndependenceAndElapsedRollbackFailsClosed() {
        val token = publish(store())
        now -= 1
        assertNull(store().resolve(token))
        assertEquals(listOf(token), revoked.toList())
    }

    @Test fun changedOrUnreadableBootInvalidates() {
        val a = publish(store())
        boot = 8
        assertNull(store().resolve(a))
        boot = 7
        val b = publish(store())
        boot = null
        assertNull(store().resolve(b))
        assertEquals(listOf(a, b), revoked.toList())
        assertTrue(committedFiles().isEmpty())
        // Unreadable boot also refuses new publication.
        val s = store()
        val st = s.stage("image/png", PNG.size.toLong()) as StageResult.Staged
        assertNull(s.write(st.stage, ByteArrayInputStream(PNG)))
        assertEquals(CommitResult.StorageFailure("boot-unavailable"), s.commit(st.stage))
    }

    @Test fun overflowRefusesPublication() {
        now = Long.MAX_VALUE - 10
        val s = store()
        val st = s.stage("image/png", PNG.size.toLong()) as StageResult.Staged
        assertNull(s.write(st.stage, ByteArrayInputStream(PNG)))
        assertEquals(CommitResult.StorageFailure("deadline-overflow"), s.commit(st.stage))
        assertTrue(committedFiles().isEmpty())
    }

    @Test fun corruptMissingOrMismatchedRecordsFailClosed() {
        val s = store()
        val tokens = List(4) { publish(s) }
        val recs = File(root, "committed").listFiles()!!.filter { it.name.endsWith(".rec") }
        fun recOf(token: String) = recs.single { it.readText().contains("token=$token\n") }
        recOf(tokens[0]).writeText("garbage")
        recOf(tokens[1]).writeText(recOf(tokens[1]).readText().replace(Regex("deadline=\\d+"), "deadline=" + Long.MAX_VALUE))
        File(recOf(tokens[2]).path.removeSuffix(".rec") + ".bin").delete()
        File(recOf(tokens[3]).path.removeSuffix(".rec") + ".bin").appendBytes(byteArrayOf(1))
        for (t in tokens) assertNull(store().resolve(t))
        assertTrue(committedFiles().isEmpty())
        // Every requested token is revoked before its files go, even with an unreadable record.
        assertEquals(tokens.toSet(), revoked.toSet())
    }

    @Test fun canonicalTokensAndUrisOnly() {
        val token = publish(store())
        assertTrue(ShareDerivativeStore.isCanonicalToken(token))
        assertEquals(22, token.length)
        val auth = "nl.atlas.gallery.share"
        assertEquals(token, ShareDerivativeStore.tokenFromUri(auth, "content://$auth/v1/$token"))
        val bad = listOf(
            "content://$auth/v1/$token/", "content://$auth/v1/$token?x=1", "content://$auth/v1/$token#f",
            "content://$auth/v1/../v1/$token", "content://$auth/v1/%41${token.drop(1)}",
            "content://$auth/v2/$token", "content://$auth.other/v1/$token", "content://$auth/v1/",
            "content://$auth/v1/$token=", "content://$auth/V1/$token", "file://$auth/v1/$token",
            "content://$auth//v1/$token", "content://$auth/v1/${token}x",
        )
        for (raw in bad) assertNull(raw, ShareDerivativeStore.tokenFromUri(auth, raw))
        // Noncanonical padding bits: the last char of 16 bytes carries 4 unused bits.
        assertTrue(ShareDerivativeStore.isCanonicalToken("AAAAAAAAAAAAAAAAAAAAAA"))
        assertFalse(ShareDerivativeStore.isCanonicalToken("AAAAAAAAAAAAAAAAAAAAAB"))
        assertFalse(ShareDerivativeStore.isCanonicalToken("AAAAAAAAAAAAAAAAAAAAA="))
        assertFalse(ShareDerivativeStore.isCanonicalToken("AAAAAAAAAAAAAAAAAAAAA+"))
        assertNull(store().resolve("AAAAAAAAAAAAAAAAAAAAAA"))
        // An unknown canonical token is revoked (a no-op unless a stale grant exists);
        // noncanonical input never reaches the revoker.
        assertEquals(listOf("AAAAAAAAAAAAAAAAAAAAAA"), revoked.toList())
    }

    @Test fun tokensAreUniqueAndNeverReused() {
        val s = store()
        val tokens = List(32) { publish(s) }
        assertEquals(32, tokens.toSet().size)
    }

    @Test fun onlyStillImageAllowlist() {
        val s = store()
        for (mime in listOf("video/mp4", "image/gif", "IMAGE/PNG", "image/*", "application/octet-stream", "")) {
            assertEquals(mime, StageResult.Unsupported, s.stage(mime, 1))
        }
        assertEquals(0L, ShareDerivativeStore.MAX_VIDEO_BYTES)
        for (mime in ShareDerivativeStore.EXTENSIONS.keys) {
            val st = s.stage(mime, 1) as StageResult.Staged
            s.cancel(st.stage)
        }
    }

    @Test fun exactPerItemByteLimit() {
        val s = store()
        assertEquals(StageResult.Oversize, s.stage("image/png", 0))
        assertEquals(StageResult.Oversize, s.stage("image/png", ShareDerivativeStore.MAX_ITEM_BYTES + 1))
        assertTrue(s.stage("image/png", ShareDerivativeStore.MAX_ITEM_BYTES) is StageResult.Staged)
    }

    @Test fun exactAggregateByteLimitIncludingReservations() {
        val s = store()
        val stages = List(4) { s.stage("image/jpeg", ShareDerivativeStore.MAX_ITEM_BYTES) as StageResult.Staged }
        assertEquals(ShareDerivativeStore.MAX_TOTAL_BYTES, stages.sumOf { it.stage.size })
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", 1))
        s.cancel(stages[0].stage)
        assertTrue(s.stage("image/png", 1) is StageResult.Staged)
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", ShareDerivativeStore.MAX_ITEM_BYTES))
    }

    @Test fun committedBytesCountTowardAggregate() {
        val s = store()
        val tokens = List(2) { publish(s) }
        val left = ShareDerivativeStore.MAX_TOTAL_BYTES - 2L * PNG.size
        val big = List(3) { s.stage("image/jpeg", ShareDerivativeStore.MAX_ITEM_BYTES) as StageResult.Staged }
        val rest = left - 3 * ShareDerivativeStore.MAX_ITEM_BYTES
        assertTrue(s.stage("image/jpeg", rest) is StageResult.Staged)
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", 1))
        // No eviction: valid committed entries stay resolvable.
        for (t in tokens) assertNotNull(s.resolve(t))
        assertEquals(3, big.size)
    }

    @Test fun count64And65IndependentOfByteCap() {
        val s = store()
        val tokens = List(60) { publish(s) }
        val stages = List(4) { s.stage("image/png", 1) as StageResult.Staged }
        assertEquals(64, s.entryCount())
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.COUNT), s.stage("image/png", 1))
        for (t in tokens) assertNotNull(s.resolve(t))
        assertTrue(revoked.isEmpty())
        // A canceled stage frees its slot; an expired entry frees its slot without evicting valid ones.
        s.cancel(stages[0].stage)
        assertTrue(s.stage("image/png", 1) is StageResult.Staged)
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.COUNT), s.stage("image/png", 1))
        now += ShareDerivativeStore.TTL_MS
        assertTrue(s.stage("image/png", 1) is StageResult.Staged)
        assertEquals(60, revoked.size)
    }

    @Test fun concurrentAdmissionsNeverExceedCount() {
        val s = store()
        val pool = Executors.newFixedThreadPool(16)
        val start = CountDownLatch(1)
        val results = Collections.synchronizedList(mutableListOf<StageResult>())
        repeat(200) { pool.execute { start.await(); results += s.stage("image/png", 1) } }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertEquals(64, results.count { it is StageResult.Staged })
        assertEquals(136, results.count { it == StageResult.BudgetExhausted(BudgetLimit.COUNT) })
    }

    @Test fun failedCanceledAndAbandonedStagesNeverResolve() {
        val s = store()
        val short = s.stage("image/png", PNG.size.toLong() + 1) as StageResult.Staged
        assertEquals("size-mismatch", s.write(short.stage, ByteArrayInputStream(PNG)))
        assertEquals(CommitResult.StorageFailure("stage-invalid"), s.commit(short.stage))
        val long = s.stage("image/png", PNG.size.toLong() - 1) as StageResult.Staged
        assertEquals("size-mismatch", s.write(long.stage, ByteArrayInputStream(PNG)))
        val canceled = s.stage("image/png", PNG.size.toLong()) as StageResult.Staged
        assertNull(s.write(canceled.stage, ByteArrayInputStream(PNG)))
        s.cancel(canceled.stage)
        assertEquals(CommitResult.StorageFailure("stage-invalid"), s.commit(canceled.stage))
        assertTrue(committedFiles().isEmpty())
        // Abandoned (process died before commit): removed when a new instance recovers.
        val abandoned = s.stage("image/png", PNG.size.toLong()) as StageResult.Staged
        assertNull(s.write(abandoned.stage, ByteArrayInputStream(PNG)))
        assertEquals(1, File(root, "staging").listFiles()!!.size)
        val recreated = store()
        assertEquals(0, recreated.cleanup())
        assertEquals(0, File(root, "staging").listFiles()!!.size)
        assertEquals(0, recreated.entryCount())
        assertTrue(committedFiles().isEmpty())
    }

    @Test fun sameBootRecreationKeepsValidEntriesAndCleanupRevokesExpired() {
        val keep = publish(store())
        now += 10
        val expire = publish(store())
        now += ShareDerivativeStore.TTL_MS - 5
        val recreated = store()
        assertEquals(1, recreated.cleanup())
        assertEquals(listOf(keep), revoked.toList())
        assertNotNull(recreated.resolve(expire))
        assertNull(recreated.resolve(keep))
    }

    @Test fun strayFilesInOwnSubtreeAreRemoved() {
        publish(store())
        File(root, "committed/notes.txt").writeText("x")
        File(root, "committed/" + "0".repeat(64) + ".rec.tmp").writeText("x")
        store().cleanup()
        assertEquals(3, committedFiles().size)
    }

    // --- Review 7432871926 finding 1: no symlinks anywhere in the layout. ---

    @Test fun ordinaryFilePositiveControl() {
        val s = store()
        val token = publish(s)
        val entry = s.resolve(token)!!
        assertTrue(Files.isRegularFile(entry.file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue(entry.file.readBytes().contentEquals(PNG))
        assertTrue(revoked.isEmpty())
    }

    @Test fun symlinkSubstitutedPayloadIsIneligibleAndTargetUntouched() {
        val s = store()
        val token = publish(s)
        val bin = s.resolve(token)!!.file
        val outside = Files.createTempFile("share-outside", ".bin").toFile()
        try {
            val secret = ByteArray(PNG.size) { 0x5a }
            outside.writeBytes(secret)
            bin.delete()
            Files.createSymbolicLink(bin.toPath(), outside.toPath())
            assertEquals(PNG.size.toLong(), outside.length())
            assertNull(store().resolve(token))
            assertEquals(listOf(token), revoked.toList())
            assertFalse("link removed", Files.exists(bin.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
            assertTrue("target never deleted", outside.readBytes().contentEquals(secret))
        } finally {
            outside.delete()
        }
    }

    @Test fun symlinkedRecordOrTokenFileIsNotRead() {
        val s = store()
        val token = publish(s)
        val committed = File(root, "committed")
        val rec = committed.listFiles()!!.single { it.name.endsWith(".rec") }
        val copy = Files.createTempFile("share-rec", ".rec").toFile()
        try {
            copy.writeBytes(rec.readBytes())
            rec.delete()
            Files.createSymbolicLink(rec.toPath(), copy.toPath())
            assertNull(store().resolve(token))
            assertTrue(copy.exists())
            assertTrue(committedFiles().isEmpty())
        } finally {
            copy.delete()
        }
    }

    @Test fun symlinkedCommittedOrStagingDirectoryFailsClosed() {
        for (dir in listOf("committed", "staging")) {
            tearDown(); setUp(); revoked.clear()
            val s = store()
            val token = publish(s)
            val elsewhere = Files.createTempDirectory("share-elsewhere").toFile()
            try {
                val real = File(root, dir)
                File(elsewhere, "keep.bin").writeBytes(PNG)
                real.copyRecursively(elsewhere, overwrite = true)
                real.deleteRecursively()
                Files.createSymbolicLink(real.toPath(), elsewhere.toPath())
                val fresh = store()
                assertNull(fresh.resolve(token))
                assertEquals(StageResult.StorageFailure("storage-symlink"), fresh.stage("image/png", 10))
                assertEquals(0, fresh.cleanup())
                assertTrue("nothing deleted through the link", File(elsewhere, "keep.bin").exists())
                assertEquals(elsewhere.listFiles()!!.size, elsewhere.listFiles()!!.size)
            } finally {
                File(root, dir).delete()
                elsewhere.deleteRecursively()
            }
        }
    }

    // --- Finding 2: reservations held until the writer returns. ---

    @Test fun cancelDuringWriteKeepsReservationAtFullQuota() {
        val s = store()
        val big = ShareDerivativeStore.MAX_ITEM_BYTES
        val stages = List(4) { (s.stage("image/png", big) as StageResult.Staged).stage }
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", 1))
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocking = object : java.io.InputStream() {
            var sent = false
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (!sent) { sent = true; b[off] = 1; return 1 }
                reading.countDown()
                release.await(10, TimeUnit.SECONDS)
                b[off] = 2
                return 1
            }
        }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val result = pool.submit<String?> { s.write(stages[0], blocking) }
            assertTrue(reading.await(10, TimeUnit.SECONDS))
            // Overlapping write of the same stage is rejected.
            assertEquals("stage-invalid", s.write(stages[0], ByteArrayInputStream(PNG)))
            s.cancel(stages[0])
            // The writer is still running: its reservation still counts.
            assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", 1))
            assertTrue(File(root, "staging/${stages[0].id}.part").exists())
            release.countDown()
            assertEquals("stage-canceled", result.get(10, TimeUnit.SECONDS))
            assertFalse(File(root, "staging/${stages[0].id}.part").exists())
            // Released only now, and exactly once.
            assertTrue(s.stage("image/png", big) is StageResult.Staged)
            assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", 1))
            assertEquals(CommitResult.StorageFailure("stage-invalid"), s.commit(stages[0]))
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun undeletableOrphanIsRecordedCountedAndRetried() {
        val s = store()
        // A non-empty directory cannot be deleted by Files.delete, even as root.
        val orphan = File(root, "staging/orphan.part").apply { mkdirs() }
        File(orphan, "inner").writeBytes(PNG)
        val orphanBytes = Files.readAttributes(orphan.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java,
            java.nio.file.LinkOption.NOFOLLOW_LINKS).size()
        assertEquals(0, s.cleanup())
        assertTrue(orphan.exists())
        val (kept, _) = s.failures()
        val failure = kept.first()
        assertEquals("recover", failure.operation)
        assertTrue(failure.reason.startsWith("delete-failed"))
        assertEquals("java.nio.file.DirectoryNotEmptyException", failure.exceptionClass)
        assertNotNull(failure.stack)
        // The undeleted bytes still occupy the aggregate cap.
        val max = ShareDerivativeStore.MAX_TOTAL_BYTES
        val item = ShareDerivativeStore.MAX_ITEM_BYTES
        repeat(3) { assertTrue(s.stage("image/png", item) is StageResult.Staged) }
        val last = max - 3 * item - orphanBytes - PNG.size
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", last + 1))
        assertTrue(s.stage("image/png", last) is StageResult.Staged)
        // Retry: once deletable, cleanup removes it.
        File(orphan, "inner").delete()
        s.cleanup()
        assertFalse(orphan.exists())
    }

    // --- Finding 3: revocation only under the entry's own verified token. ---

    @Test fun copiedRecordNeverRevokesAnotherLiveEntry() {
        val s = store()
        val a = publish(s)
        val b = publish(s)
        val committed = File(root, "committed")
        val recs = committed.listFiles()!!.filter { it.name.endsWith(".rec") }
        val recA = recs.single { it.readText().contains("token=$a\n") }
        val recB = recs.single { it.readText().contains("token=$b\n") }
        recA.writeBytes(recB.readBytes())
        assertNull(s.resolve(a))
        assertEquals(listOf(a), revoked.toList())
        assertNotNull(s.resolve(b))
        // Same through background cleanup in a fresh process.
        revoked.clear()
        val c = publish(s)
        val recC = committed.listFiles()!!.single { it.name.endsWith(".rec") && it.readText().contains("token=$c\n") }
        recC.writeBytes(recB.readBytes())
        store().cleanup()
        assertEquals(listOf(c), revoked.toList())
        assertNotNull(store().resolve(b))
    }

    @Test fun cleanupBeforeReadRevokesMissingOrCorruptRecordFromTokenFile() {
        val s = store()
        val missing = publish(s)
        val corrupt = publish(s)
        val committed = File(root, "committed")
        fun rec(t: String) = committed.listFiles()!!.single { it.name.endsWith(".rec") && it.readText().contains("token=$t\n") }
        rec(corrupt).writeText("garbage")
        rec(missing).delete()
        // A fresh store (process recreation) has no in-memory map: the token files carry it.
        store().cleanup()
        assertEquals(setOf(missing, corrupt), revoked.toSet())
        assertTrue(committedFiles().isEmpty())
    }

    @Test fun noVerifiedTokenIsRecordedNotGuessed() {
        val s = store()
        val token = publish(s)
        File(root, "committed").listFiles()!!.filter { it.name.endsWith(".rec") || it.name.endsWith(".tok") }
            .forEach { it.writeText("garbage") }
        val fresh = store()
        fresh.cleanup()
        assertTrue(revoked.isEmpty())
        assertTrue(committedFiles().isEmpty())
        assertTrue(fresh.failures().first.any { it.reason.startsWith("revoke-unrecoverable") })
        assertNull(fresh.resolve(token))
    }

    // --- Finding 4: full failure records; failed revocation keeps files for retry. ---

    @Test fun failedRevocationIsRecordedAndRetried() {
        val token = publish(store())
        now += ShareDerivativeStore.TTL_MS
        val listened = mutableListOf<ShareDerivativeStore.Failure>()
        val failing = ShareDerivativeStore(root, { now }, { boot }, {
            throw SecurityException("revoke refused for content://x/v1/$it")
        }, failureListener = { listened += it })
        assertNull(failing.resolve(token))
        assertEquals(3, committedFiles().size)
        val failure = failing.failures().first.single()
        assertEquals(listOf(failure), listened)
        assertEquals("revoke", failure.operation)
        assertEquals("java.lang.SecurityException", failure.exceptionClass)
        assertTrue(failure.message!!.contains("[token]"))
        assertFalse(failure.toString().contains(token))
        assertTrue(failure.stack!!.contains("failedRevocationIsRecordedAndRetried"))
        assertEquals(0, failing.cleanup())
        assertEquals(3, committedFiles().size)
        // Retry with a working revoker removes it.
        assertEquals(1, store().cleanup())
        assertEquals(listOf(token), revoked.toList())
        assertTrue(committedFiles().isEmpty())
    }

    // --- Review 7434204333 ---

    @Test fun unknownStatIsNotAbsenceAndBlocksAdmission() {
        val s0 = store()
        val token = publish(s0)
        val stray = File(root, "staging/stray.part").apply { writeBytes(PNG) }
        val failing = ShareDerivativeStore(root, { now }, { boot }, { revoked += it }, attributeReader = { path ->
            if (path.fileName.toString() == "stray.part") throw java.nio.file.AccessDeniedException(path.toString())
            Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes::class.java,
                java.nio.file.LinkOption.NOFOLLOW_LINKS)
        })
        // Not deleted, not counted as zero: usage is unknown, so no admission.
        assertEquals(StageResult.StorageFailure("usage-unknown"), failing.stage("image/png", 10))
        assertTrue(stray.exists())
        assertTrue(failing.retryPending())
        assertEquals(ShareDerivativeStore.RETRY_DELAY_MS, failing.nextDeadlineDelayMs())
        val failure = failing.failures().first.first { it.reason.startsWith("stat-failed") }
        assertEquals("java.nio.file.AccessDeniedException", failure.exceptionClass)
        assertNotNull(failure.stack)
        // Valid entries stay readable; a working stat lets cleanup proceed.
        assertNotNull(failing.resolve(token))
        store().cleanup()
        assertFalse(stray.exists())
    }

    @Test fun undeletableOrphanCountsItsContents() {
        val s = store()
        val orphan = File(root, "staging/orphan.part").apply { mkdirs() }
        val inner = ByteArray(5_000) { 7 }
        File(orphan, "inner").writeBytes(inner)
        s.cleanup()
        assertTrue(orphan.exists())
        val dirSize = Files.readAttributes(orphan.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java,
            java.nio.file.LinkOption.NOFOLLOW_LINKS).size()
        val item = ShareDerivativeStore.MAX_ITEM_BYTES
        repeat(3) { assertTrue(s.stage("image/png", item) is StageResult.Staged) }
        val last = ShareDerivativeStore.MAX_TOTAL_BYTES - 3 * item - dirSize - inner.size
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", last + 1))
        assertTrue(s.stage("image/png", last) is StageResult.Staged)
    }

    @Test fun throwingSourceFinalizesTheStage() {
        val s = store()
        val big = ShareDerivativeStore.MAX_ITEM_BYTES
        val stages = List(4) { (s.stage("image/png", big) as StageResult.Staged).stage }
        val throwing = object : java.io.InputStream() {
            override fun read(): Int = throw IllegalStateException("source broke")
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw IllegalStateException("source broke")
        }
        val reason = s.write(stages[0], throwing)!!
        assertTrue(reason, reason.startsWith("write-failed:IllegalStateException:source broke"))
        assertFalse(File(root, "staging/${stages[0].id}.part").exists())
        val failure = s.failures().first.single { it.operation == "write" }
        assertEquals("java.lang.IllegalStateException", failure.exceptionClass)
        // The reservation is released: exactly one new full item fits again.
        assertTrue(s.stage("image/png", big) is StageResult.Staged)
        assertEquals(StageResult.BudgetExhausted(BudgetLimit.BYTES), s.stage("image/png", 1))
        assertEquals("stage-invalid", s.write(stages[0], ByteArrayInputStream(PNG)))
    }

    @Test fun corruptRecordRevokeFailureIsRetriedOnCadence() {
        val token = publish(store())
        File(root, "committed").listFiles()!!.single { it.name.endsWith(".rec") }.writeText("garbage")
        var fail = true
        val s = ShareDerivativeStore(root, { now }, { boot }, {
            if (fail) throw SecurityException("busy") else revoked += it
        })
        assertEquals(0, s.cleanup())
        assertEquals(3, committedFiles().size) // all kept for retry
        // No parseable record and no live deadline: retry cadence still scheduled.
        assertEquals(ShareDerivativeStore.RETRY_DELAY_MS, s.nextDeadlineDelayMs())
        fail = false
        assertEquals(1, s.cleanup()) // the scheduled retry
        assertEquals(listOf(token), revoked.toList())
        assertTrue(committedFiles().isEmpty())
        assertNull(s.nextDeadlineDelayMs())
    }

    @Test fun allMetadataLostThenKnownTokenReadRevokes() {
        val token = publish(store())
        File(root, "committed").listFiles()!!.filter { it.name.endsWith(".rec") || it.name.endsWith(".tok") }
            .forEach { it.writeText("garbage") }
        store().cleanup()
        assertTrue(revoked.isEmpty())
        assertTrue(committedFiles().isEmpty())
        // A grant holder later presents the exact token: that grant is revoked.
        assertNull(store().resolve(token))
        assertEquals(listOf(token), revoked.toList())
    }

    @Test fun symlinkedTokenFileOnlyMakesEntryIneligible() {
        val s = store()
        val healthy = publish(s)
        val token = publish(s)
        val tok = File(root, "committed").listFiles()!!
            .single { it.name.endsWith(".tok") && it.readText().trim() == token }
        val copy = Files.createTempFile("share-tok", ".tok").toFile()
        try {
            copy.writeText(token + "\n")
            tok.delete()
            Files.createSymbolicLink(tok.toPath(), copy.toPath())
            assertNull(store().resolve(token))
            assertTrue(revoked.contains(token))
            assertTrue("link target untouched", copy.exists())
            assertNotNull("healthy ordinary entry still resolves", store().resolve(healthy))
        } finally {
            copy.delete()
        }
    }

    private companion object {
        // The fixed 1x1 synthetic PNG from docs/testing/SHARE_PROVIDER_PROOF.md.
        val PNG: ByteArray = java.util.Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQMgkDAAD4AJ3MaiF4AAAAAElFTkSuQmCC")
    }
}
