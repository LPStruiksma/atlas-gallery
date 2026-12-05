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
        assertTrue(committedFiles().all { Regex("[0-9a-f]{64}\\.(rec|bin)").matches(it) })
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
        assertEquals(2, committedFiles().size)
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
        assertTrue(revoked.isEmpty())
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
        assertEquals(2, committedFiles().size)
    }

    private companion object {
        // The fixed 1x1 synthetic PNG from docs/testing/SHARE_PROVIDER_PROOF.md.
        val PNG: ByteArray = java.util.Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQMgkDAAD4AJ3MaiF4AAAAAElFTkSuQmCC")
    }
}
