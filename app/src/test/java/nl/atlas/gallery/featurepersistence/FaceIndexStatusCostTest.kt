package nl.atlas.gallery.featurepersistence

import nl.atlas.gallery.PeoplePowerState
import nl.atlas.gallery.evaluateStatusGuards
import nl.atlas.gallery.featureface.FaceScanPhase
import nl.atlas.gallery.refreshPeopleDiscoveryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Locale

/**
 * PERF-STATUS-1 (#1218): proves status count caching, incremental write deltas,
 * single power() read per status(), single status() per binding refresh, and
 * before/after SQLite timings + statement counts at 250k catalog / 260k faces /
 * 5k reviews against the exact production SQL in [FaceStatusSql].
 *
 * Uses synthetic opaque media keys and normalized coordinates only.
 */
class FaceIndexStatusCostTest {

    /**
     * Persistent Python sqlite3 driver running the exact FaceIndexStore schema
     * and [FaceStatusSql] queries against real SQLite on JVM (Linux/CI).
     */
    private class RealSqliteSession : AutoCloseable {
        private val process: Process
        private val writer: BufferedWriter
        private val reader: BufferedReader

        init {
            val script = """
                import json, sqlite3, sys, time
                con = sqlite3.connect(":memory:")
                con.execute("PRAGMA foreign_keys=ON")
                con.executescript('''
                    CREATE TABLE control(
                        singleton INTEGER PRIMARY KEY CHECK(singleton=1),
                        active_epoch TEXT, staging_epoch TEXT, detector_version TEXT,
                        embedder_version TEXT, staged_count INTEGER NOT NULL DEFAULT 0);
                    INSERT INTO control(singleton) VALUES(1);
                    CREATE TABLE catalog(
                        media_key TEXT PRIMARY KEY NOT NULL,
                        revision TEXT NOT NULL, detector_version TEXT NOT NULL,
                        state TEXT NOT NULL CHECK(state IN ('queued','running','processed','failed')),
                        attempts INTEGER NOT NULL DEFAULT 0,
                        lease TEXT, lease_epoch TEXT, lease_deadline INTEGER,
                        skip_reason TEXT, taken_ms INTEGER);
                    CREATE INDEX catalog_queue ON catalog(state, media_key);
                    CREATE INDEX catalog_deadline ON catalog(state, lease_deadline, media_key);
                    CREATE TABLE faces(
                        media_key TEXT NOT NULL REFERENCES catalog(media_key) ON DELETE CASCADE,
                        ordinal INTEGER NOT NULL,
                        face_uid TEXT NOT NULL UNIQUE CHECK(length(face_uid)=32),
                        l REAL NOT NULL, t REAL NOT NULL, r REAL NOT NULL, b REAL NOT NULL,
                        PRIMARY KEY(media_key, ordinal));
                    CREATE TABLE face_reviews(
                        media_key TEXT NOT NULL, ordinal INTEGER NOT NULL,
                        decision TEXT NOT NULL CHECK(decision IN ('LATER','NOT_A_FACE')),
                        PRIMARY KEY(media_key, ordinal),
                        FOREIGN KEY(media_key, ordinal) REFERENCES faces(media_key, ordinal) ON DELETE CASCADE);
                ''')
                for line in sys.stdin:
                    req = json.loads(line)
                    op = req["op"]
                    if op == "exec":
                        with con:
                            cur = con.execute(req["sql"], req.get("args", []))
                        out = {"rowcount": cur.rowcount}
                    elif op == "query":
                        t0 = time.perf_counter()
                        row = con.execute(req["sql"], req.get("args", [])).fetchone()
                        ms = (time.perf_counter() - t0) * 1000.0
                        out = {"row": list(row) if row is not None else None, "ms": ms}
                    elif op == "seed_scale":
                        n_cat = req["catalog"]
                        n_proc = req["processed"]
                        n_queued = req["queued"]
                        n_failed = req["failed"]
                        n_faces = req["faces"]
                        n_reviews = req["reviews"]
                        epoch = req["epoch"]
                        with con:
                            con.execute("UPDATE control SET active_epoch=?, detector_version='det-1', embedder_version='emb-1' WHERE singleton=1", (epoch,))
                            def cat_gen():
                                for i in range(n_cat):
                                    if i < n_proc:
                                        st = 'processed'
                                    elif i < n_proc + n_queued:
                                        st = 'queued'
                                    elif i < n_proc + n_queued + n_failed:
                                        st = 'failed'
                                    else:
                                        st = 'running'
                                    yield (f"synthetic/media/{i:07d}", "rev-1", "det-1", st, 0, None, None, None, None, 1700000000000 + i)
                            con.executemany("INSERT INTO catalog VALUES(?,?,?,?,?,?,?,?,?,?)", cat_gen())
                            first_pass = min(n_proc, n_faces)
                            extra = n_faces - first_pass
                            con.executemany(
                                "INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b) VALUES(?,0,?,0.1,0.1,0.4,0.4)",
                                ((f"synthetic/media/{i:07d}", f"{i + 1:032x}") for i in range(first_pass))
                            )
                            if extra > 0:
                                con.executemany(
                                    "INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b) VALUES(?,1,?,0.5,0.1,0.8,0.4)",
                                    ((f"synthetic/media/{i:07d}", f"{first_pass + i + 1:032x}") for i in range(extra))
                                )
                            con.executemany(
                                "INSERT INTO face_reviews(media_key,ordinal,decision) VALUES(?,0,?)",
                                ((f"synthetic/media/{i:07d}", 'LATER' if i % 2 == 0 else 'NOT_A_FACE') for i in range(n_reviews))
                            )
                        out = {"ok": True}
                    else:
                        raise ValueError(f"Unknown op {op}")
                    sys.stdout.write(json.dumps(out) + "\n")
                    sys.stdout.flush()
            """.trimIndent()
            process = ProcessBuilder("python3", "-u", "-c", script)
                .redirectErrorStream(false)
                .start()
            writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
            reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
        }

        private fun send(json: String): String {
            writer.write(json)
            writer.newLine()
            writer.flush()
            return reader.readLine()
                ?: error("SQLite helper terminated: ${process.errorStream.bufferedReader().readText()}")
        }

        fun exec(sql: String, args: List<Any?> = emptyList()): Int {
            val resp = send("""{"op":"exec","sql":${q(sql)},"args":${arr(args)}}""")
            return intField(resp, "rowcount")
        }

        fun queryInts(sql: String, args: List<Any?> = emptyList()): Pair<List<Int>?, Double> {
            val resp = send("""{"op":"query","sql":${q(sql)},"args":${arr(args)}}""")
            val ms = doubleField(resp, "ms")
            val rowMatch = Regex(""""row":\s*(null|\[[^]]*])""").find(resp)
                ?: error("Unexpected response: $resp")
            val raw = rowMatch.groupValues[1]
            if (raw == "null") return null to ms
            val inner = raw.removePrefix("[").removeSuffix("]").trim()
            val ints = if (inner.isEmpty()) emptyList() else inner.split(",").map { it.trim().toInt() }
            return ints to ms
        }

        fun seedScale(
            epoch: String,
            catalog: Int,
            processed: Int,
            queued: Int,
            failed: Int,
            faces: Int,
            reviews: Int
        ) {
            val resp = send(
                """{"op":"seed_scale","epoch":${q(epoch)},"catalog":$catalog,""" +
                    """"processed":$processed,"queued":$queued,"failed":$failed,""" +
                    """"faces":$faces,"reviews":$reviews}"""
            )
            assertTrue("seedScale failed: $resp", resp.contains("\"ok\": true"))
        }

        fun fullScan(epoch: String): Triple<IndexedFaceStatusCounts?, Double, Double> {
            val (pRow, pMs) = queryInts(FaceStatusSql.FULL_SCAN_PROGRESS, listOf(epoch))
            val (rRow, rMs) = queryInts(FaceStatusSql.FULL_SCAN_REVIEW_COUNTS, listOf(epoch))
            if (pRow == null || rRow == null) return Triple(null, pMs, rMs)
            return Triple(
                IndexedFaceStatusCounts(
                    IndexedFaceProgress(pRow[0], pRow[1], pRow[2], pRow[3], pRow[4]),
                    IndexedFaceReviewCounts(rRow[0], rRow[1], rRow[2], rRow[3])
                ),
                pMs,
                rMs
            )
        }

        fun seedQuery(epoch: String): Pair<IndexedFaceStatusCounts?, Double> {
            val (row, ms) = queryInts(FaceStatusSql.SEED_STATUS_COUNTS, listOf(epoch))
            if (row == null) return null to ms
            val progress = IndexedFaceProgress(row[0], row[1], row[2], row[3], row[4])
            val total = row[5]
            val later = row[6]
            val notAFace = row[7]
            val counts = IndexedFaceReviewCounts(total, total - later - notAFace, later, notAFace)
            return IndexedFaceStatusCounts(progress, counts) to ms
        }

        override fun close() {
            runCatching { writer.close() }
            runCatching { reader.close() }
            process.destroy()
        }

        private fun q(s: String): String = buildString(s.length + 2) {
            append('"')
            for (ch in s) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
            append('"')
        }

        private fun arr(items: List<Any?>): String = items.joinToString(",", "[", "]") { item ->
            when (item) {
                null -> "null"
                is Number, is Boolean -> item.toString()
                else -> q(item.toString())
            }
        }

        private fun intField(json: String, key: String): Int =
            Regex(""""$key":\s*(-?\d+)""").find(json)?.groupValues?.get(1)?.toInt()
                ?: error("Missing int $key in $json")

        private fun doubleField(json: String, key: String): Double =
            Regex(""""$key":\s*(-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""").find(json)?.groupValues?.get(1)?.toDouble()
                ?: error("Missing double $key in $json")
    }

    private fun pythonSqliteAvailable(): Boolean = runCatching {
        val proc = ProcessBuilder("python3", "-c", "import sqlite3; print(sqlite3.sqlite_version)").start()
        proc.waitFor() == 0
    }.getOrDefault(false)

    @Test fun cachedCountsMatchFullScanAfterEveryWriteKind() {
        assumeTrue("python3 sqlite3 required for SQL parity check", pythonSqliteAvailable())
        RealSqliteSession().use { db ->
            val cache = FaceStatusCountCache()
            val epochA = "epoch-A"
            val epochB = "epoch-B"

            fun readCached(epoch: String): IndexedFaceStatusCounts? =
                cache.read(epoch) { db.seedQuery(epoch).first }

            fun assertParity(label: String, epoch: String) {
                val readsBefore = cache.sqlReads
                val cached = readCached(epoch)
                val full = db.fullScan(epoch).first
                assertEquals("$label: cached != full-scan", full, cached)
                // A second read with no intervening write runs zero SQL statements.
                val readsAfterFirst = cache.sqlReads
                assertEquals("$label: repeat read", full, readCached(epoch))
                if (cached != null) {
                    assertEquals("$label: warm read must issue 0 SQL statements", readsAfterFirst, cache.sqlReads)
                }
                assertTrue("$label: at most 1 cold seed read", readsAfterFirst - readsBefore <= 1L)
            }

            // 1. Seed initial active epoch with 6 queued photos.
            db.exec("UPDATE control SET active_epoch=?, detector_version='det-1', embedder_version='emb-1' WHERE singleton=1", listOf(epochA))
            for (i in 0 until 6) {
                db.exec("INSERT INTO catalog(media_key,revision,detector_version,state,attempts) VALUES(?,?,?,'queued',0)",
                    listOf("synthetic/media/p$i", "rev-1", "det-1"))
            }
            cache.invalidate()
            assertParity("initial seed", epochA)
            // Stale epoch while epochA is cached must return null with 0 SQL reads.
            val beforeStale = cache.sqlReads
            assertNull(readCached("epoch-stale"))
            assertEquals("stale epoch against warm cache uses 0 SQL", beforeStale, cache.sqlReads)

            // 2. Claim p0 from queued -> running.
            val inv1 = cache.beginDeltaWrite()
            db.exec("UPDATE catalog SET state='running', attempts=1, lease='t0', lease_epoch=?, lease_deadline=1000 WHERE media_key='synthetic/media/p0'", listOf(epochA))
            cache.endDeltaWrite(inv1, committed = true, delta = FaceStatusDelta.claim(epochA, expiredFailed = 0, fromQueued = true))
            val readsAfterClaim = cache.sqlReads
            assertParity("after claim p0", epochA)
            assertEquals("delta write must not force re-seed", readsAfterClaim, cache.sqlReads)

            // 3. Complete p0 with 2 faces -> processed.
            val inv2 = cache.beginDeltaWrite()
            db.exec("INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b) VALUES('synthetic/media/p0',0,?,0.1,0.1,0.4,0.4)", listOf("0".repeat(31) + "1"))
            db.exec("INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b) VALUES('synthetic/media/p0',1,?,0.5,0.1,0.8,0.4)", listOf("0".repeat(31) + "2"))
            db.exec("UPDATE catalog SET state='processed', lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE media_key='synthetic/media/p0'")
            cache.endDeltaWrite(inv2, committed = true, delta = FaceStatusDelta.complete(epochA, deletedFaces = 0, addedFaces = 2))
            assertParity("after complete p0 (2 faces)", epochA)

            // 4. Claim + complete p1 with 0 faces.
            val inv3 = cache.beginDeltaWrite()
            db.exec("UPDATE catalog SET state='running', attempts=1, lease='t1', lease_epoch=?, lease_deadline=1000 WHERE media_key='synthetic/media/p1'", listOf(epochA))
            cache.endDeltaWrite(inv3, committed = true, delta = FaceStatusDelta.claim(epochA, expiredFailed = 0, fromQueued = true))
            val inv4 = cache.beginDeltaWrite()
            db.exec("UPDATE catalog SET state='processed', lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE media_key='synthetic/media/p1'")
            cache.endDeltaWrite(inv4, committed = true, delta = FaceStatusDelta.complete(epochA, deletedFaces = 0, addedFaces = 0))
            assertParity("after complete p1 (0 faces)", epochA)

            // 5. Claim p2 -> fail (attempts=1 -> back to queued), reclaim & fail twice -> exhausted failed.
            for (attempt in 1..3) {
                val invC = cache.beginDeltaWrite()
                db.exec("UPDATE catalog SET state='running', attempts=?, lease='t2', lease_epoch=?, lease_deadline=1000 WHERE media_key='synthetic/media/p2'", listOf(attempt, epochA))
                cache.endDeltaWrite(invC, committed = true, delta = FaceStatusDelta.claim(epochA, expiredFailed = 0, fromQueued = true))
                val invF = cache.beginDeltaWrite()
                val nextState = if (attempt >= 3) "failed" else "queued"
                db.exec("UPDATE catalog SET state=?, lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE media_key='synthetic/media/p2'", listOf(nextState))
                cache.endDeltaWrite(invF, committed = true, delta = FaceStatusDelta.fail(epochA, exhausted = attempt >= 3))
                assertParity("after fail p2 attempt=$attempt", epochA)
            }

            // 6. Claim p3 -> skip -> failed.
            val invSkipC = cache.beginDeltaWrite()
            db.exec("UPDATE catalog SET state='running', attempts=1, lease='t3', lease_epoch=?, lease_deadline=1000 WHERE media_key='synthetic/media/p3'", listOf(epochA))
            cache.endDeltaWrite(invSkipC, committed = true, delta = FaceStatusDelta.claim(epochA, expiredFailed = 0, fromQueued = true))
            val invSkip = cache.beginDeltaWrite()
            db.exec("UPDATE catalog SET state='failed', attempts=3, skip_reason='CORRUPT_VIDEO', lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE media_key='synthetic/media/p3'")
            cache.endDeltaWrite(invSkip, committed = true, delta = FaceStatusDelta.skip(epochA))
            assertParity("after skip p3", epochA)

            // 7. Claim p4 -> release -> back to queued.
            val invRelC = cache.beginDeltaWrite()
            db.exec("UPDATE catalog SET state='running', attempts=1, lease='t4', lease_epoch=?, lease_deadline=1000 WHERE media_key='synthetic/media/p4'", listOf(epochA))
            cache.endDeltaWrite(invRelC, committed = true, delta = FaceStatusDelta.claim(epochA, expiredFailed = 0, fromQueued = true))
            val invRel = cache.beginDeltaWrite()
            db.exec("UPDATE catalog SET state='queued', attempts=0, lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE media_key='synthetic/media/p4'")
            cache.endDeltaWrite(invRel, committed = true, delta = FaceStatusDelta.release(epochA))
            assertParity("after release p4", epochA)

            // 8. Claim expires stale running row (attempts=3) while claiming p5 from queued.
            val invExpSetup = cache.beginDeltaWrite()
            db.exec("UPDATE catalog SET state='running', attempts=3, lease='t4x', lease_epoch=?, lease_deadline=500 WHERE media_key='synthetic/media/p4'", listOf(epochA))
            cache.endDeltaWrite(invExpSetup, committed = true, delta = FaceStatusDelta.claim(epochA, expiredFailed = 0, fromQueued = true))
            val invExpClaim = cache.beginDeltaWrite()
            val expiredCount = db.exec("UPDATE catalog SET state='failed', lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE state='running' AND attempts>=3 AND lease_deadline<1000")
            db.exec("UPDATE catalog SET state='running', attempts=1, lease='t5', lease_epoch=?, lease_deadline=2000 WHERE media_key='synthetic/media/p5'", listOf(epochA))
            cache.endDeltaWrite(invExpClaim, committed = true, delta = FaceStatusDelta.claim(epochA, expiredFailed = expiredCount, fromQueued = true))
            assertParity("after claim expiring stale p4 and claiming p5", epochA)

            // 9. Rolled-back delta write (committed=false) must NOT perturb cached counts.
            val invRollback = cache.beginDeltaWrite()
            cache.endDeltaWrite(invRollback, committed = false, delta = FaceStatusDelta.skip(epochA))
            assertParity("after rolled-back write", epochA)

            // 10. Review decisions on p0's two faces: LATER, NOT_A_FACE, idempotent, change, undo.
            val transitions = listOf(
                Triple(0, null, "LATER"),
                Triple(0, "LATER", "LATER"),
                Triple(1, null, "NOT_A_FACE"),
                Triple(0, "LATER", "NOT_A_FACE"),
                Triple(0, "NOT_A_FACE", null),
                Triple(0, null, null),
                Triple(1, "NOT_A_FACE", "LATER")
            )
            for ((ordinal, oldDec, newDec) in transitions) {
                val invR = cache.beginDeltaWrite()
                if (newDec == null) {
                    db.exec("DELETE FROM face_reviews WHERE media_key='synthetic/media/p0' AND ordinal=?", listOf(ordinal))
                } else {
                    db.exec("INSERT OR REPLACE INTO face_reviews(media_key,ordinal,decision) VALUES('synthetic/media/p0',?,?)", listOf(ordinal, newDec))
                }
                cache.endDeltaWrite(invR, committed = true, delta = FaceStatusDelta.review(epochA, oldDec, newDec))
                assertParity("after review ordinal=$ordinal $oldDec->$newDec", epochA)
            }
            // Verify zero extra SQL reads occurred across steps 2..10!
            assertEquals("all per-row delta writes stayed warm with 0 extra SQL reads", readsAfterClaim, cache.sqlReads)

            // 11. Epoch swap (commitSnapshot): prune p0 (cascades faces+reviews), add p6, switch to epochB.
            cache.beginInvalidatingWrite()
            db.exec("DELETE FROM catalog WHERE media_key='synthetic/media/p0'")
            db.exec("UPDATE catalog SET state='queued', lease=NULL, lease_epoch=NULL, lease_deadline=NULL WHERE state='running'")
            db.exec("INSERT INTO catalog(media_key,revision,detector_version,state,attempts) VALUES('synthetic/media/p6','rev-1','det-1','queued',0)")
            db.exec("UPDATE control SET active_epoch=? WHERE singleton=1", listOf(epochB))
            cache.endInvalidatingWrite()
            assertNull("old epoch must return null after epoch swap", readCached(epochA))
            assertParity("after epoch swap to epochB", epochB)
            assertNull("old epoch returns null from warm epochB cache", readCached(epochA))

            // 12. Permission invalidation clears active_epoch and hides counts immediately.
            cache.beginInvalidatingWrite()
            db.exec("UPDATE control SET active_epoch=NULL WHERE singleton=1")
            cache.endInvalidatingWrite()
            assertNull("revoked epochB must return null", readCached(epochB))
            assertNull("revoked epochB full scan is null", db.fullScan(epochB).first)
        }
    }

    @Test fun concurrentWriteFencesPreventStaleColdSeedCaching() {
        val cache = FaceStatusCountCache()
        val stale = IndexedFaceStatusCounts(
            IndexedFaceProgress(10, 0, 0, 0, 0),
            IndexedFaceReviewCounts(0, 0, 0, 0)
        )
        val fresh = IndexedFaceStatusCounts(
            IndexedFaceProgress(9, 1, 0, 0, 0),
            IndexedFaceReviewCounts(0, 0, 0, 0)
        )

        // Interleaving 1: a delta write commits while a cold read is in flight.
        val readResult = cache.read("epoch-1") {
            val inv = cache.beginDeltaWrite()
            cache.endDeltaWrite(inv, committed = true, delta = FaceStatusDelta.claim("epoch-1", 0, fromQueued = true))
            stale
        }
        assertEquals(stale, readResult)
        // Because writeGeneration moved during the read, stale MUST NOT have been cached.
        assertEquals(fresh, cache.read("epoch-1") { fresh })
        assertEquals(2L, cache.sqlReads)

        // Interleaving 2: an invalidating write runs while a cold read is in flight.
        cache.invalidate()
        val preRevoke = cache.read("epoch-1") {
            cache.beginInvalidatingWrite()
            cache.endInvalidatingWrite()
            fresh
        }
        assertEquals(fresh, preRevoke)
        // Must still miss and query again (returning null after revocation).
        assertNull(cache.read("epoch-1") { null })

        // Defensive guard: impossible negative delta evicts cache rather than serving negative numbers.
        assertEquals(fresh, cache.read("epoch-2") { fresh })
        val invNeg = cache.beginDeltaWrite()
        cache.endDeltaWrite(invNeg, committed = true, delta = FaceStatusDelta(epoch = "epoch-2", dProcessed = -5))
        val readsBefore = cache.sqlReads
        assertEquals(fresh, cache.read("epoch-2") { fresh })
        assertEquals("negative delta must evict cache and force re-seed", readsBefore + 1L, cache.sqlReads)
    }

    @Test fun evaluateStatusGuardsReadsPowerOnceAcrossAllModes() {
        fun checkMode(
            label: String,
            powerState: PeoplePowerState,
            optedIn: Boolean = true,
            paused: Boolean = false,
            grantCurrent: Boolean = true,
            manualActive: Boolean = false,
            foregroundVisible: Boolean = true,
            rememberedWait: String? = null,
            pending: Boolean = true
        ): nl.atlas.gallery.StatusGuardSnapshot {
            var reads = 0
            val snap = evaluateStatusGuards(
                epoch = "epoch-1",
                liveEpoch = "epoch-1",
                optedIn = optedIn,
                paused = paused,
                photoGrantCurrent = grantCurrent,
                manualForegroundActive = manualActive,
                foregroundVisible = foregroundVisible,
                rememberedWait = rememberedWait,
                pending = pending,
                readPower = { reads++; powerState }
            )
            assertEquals("$label: power() must be read exactly once", 1, reads)
            return snap
        }

        // Unplugged background pending: previously called power() 2x (conditions + !charging).
        val unplugged = checkMode(
            "unplugged pending",
            PeoplePowerState(charging = false, batteryNotLow = true, storageNotLow = true, batteryPercent = 80, thermalStatus = 0)
        )
        assertEquals(FaceScanPhase.CHARGER_REQUIRED, unplugged.hold)
        assertEquals("Waiting for charging · use Scan now while unplugged", unplugged.note)

        // Unplugged with remembered thermal wait that cleared (cooled): previously called power() 3x.
        val cooled = checkMode(
            "unplugged cooled rememberedWait",
            PeoplePowerState(charging = false, batteryNotLow = true, storageNotLow = true, batteryPercent = 80, thermalStatus = 0),
            rememberedWait = "Waiting for phone to cool"
        )
        assertTrue(cooled.clearRememberedWait)
        assertEquals("Waiting for charging · use Scan now while unplugged", cooled.note)

        // Unplugged with remembered thermal wait still active: previously called power() 3x.
        val stillWarm = checkMode(
            "unplugged warm rememberedWait",
            PeoplePowerState(charging = false, batteryNotLow = true, storageNotLow = true, batteryPercent = 80, thermalStatus = 2),
            rememberedWait = "Waiting for phone to cool"
        )
        assertFalse(stillWarm.clearRememberedWait)
        assertEquals("Waiting for phone to cool", stillWarm.note)

        // Foreground manual scan active, low battery: previously called power() 2x.
        val manualLow = checkMode(
            "manual foreground low battery",
            PeoplePowerState(charging = false, batteryNotLow = true, storageNotLow = true, batteryPercent = 25, thermalStatus = 0),
            manualActive = true
        )
        assertNotNull(manualLow.manualWait)
        assertEquals(manualLow.manualWait, manualLow.note)

        // Permission revoked: 1 power read, early exit with PERMISSION_REQUIRED.
        val revoked = checkMode(
            "permission revoked",
            PeoplePowerState(charging = true, batteryNotLow = true, storageNotLow = true, batteryPercent = 90, thermalStatus = 0),
            grantCurrent = false
        )
        assertEquals(FaceScanPhase.PERMISSION_REQUIRED, revoked.hold)
        assertNull(revoked.note)

        // Charging pending: 1 power read, no hold, no note.
        val charging = checkMode(
            "charging pending",
            PeoplePowerState(charging = true, batteryNotLow = true, storageNotLow = true, batteryPercent = 90, thermalStatus = 0)
        )
        assertNull(charging.hold)
        assertNull(charging.note)
    }

    @Test fun simulatedBatchWithBoundUiCostsAtMostOneStatusAndPowerReadPerChange() {
        val epoch = "epoch-batch"
        val cache = FaceStatusCountCache()
        val initial = IndexedFaceStatusCounts(
            IndexedFaceProgress(pending = 250_000, running = 0, processed = 0, failed = 0, observations = 0),
            IndexedFaceReviewCounts(totalDetections = 0, awaitingReview = 0, later = 0, notAFace = 0)
        )
        // Cold seed once after publication (1 SQL read).
        assertEquals(initial, cache.read(epoch) { initial })
        assertEquals(1L, cache.sqlReads)

        var statusCalls = 0
        var powerReads = 0
        var publishNoOps = 0
        val powerState = PeoplePowerState(
            charging = false, batteryNotLow = true, storageNotLow = true,
            batteryPercent = 75, thermalStatus = 0
        )

        fun boundUiRefresh(): IndexedFaceStatusCounts {
            return refreshPeopleDiscoveryStatus(
                publish = { publishNoOps++ },
                readStatus = {
                    statusCalls++
                    val counts = requireNotNull(cache.read(epoch) { error("Warm cache must not re-query SQL") })
                    evaluateStatusGuards(
                        epoch = epoch,
                        liveEpoch = epoch,
                        optedIn = true,
                        paused = false,
                        photoGrantCurrent = true,
                        manualForegroundActive = true,
                        foregroundVisible = true,
                        rememberedWait = null,
                        pending = counts.progress.pending + counts.progress.running > 0,
                        readPower = { powerReads++; powerState }
                    )
                    counts
                }
            )
        }

        // Simulate 1 batch of 8 photos with 4 host change notifications:
        // (1) acquire() -> changed()
        boundUiRefresh()
        // Process 8 photos: 6 complete (10 faces), 1 fail (retry), 1 skip.
        repeat(6) { idx ->
            val faces = if (idx < 4) 2 else 1
            val invC = cache.beginDeltaWrite()
            cache.endDeltaWrite(invC, true, FaceStatusDelta.claim(epoch, 0, fromQueued = true))
            val invDone = cache.beginDeltaWrite()
            cache.endDeltaWrite(invDone, true, FaceStatusDelta.complete(epoch, deletedFaces = 0, addedFaces = faces))
        }
        run {
            val invC = cache.beginDeltaWrite()
            cache.endDeltaWrite(invC, true, FaceStatusDelta.claim(epoch, 0, fromQueued = true))
            val invF = cache.beginDeltaWrite()
            cache.endDeltaWrite(invF, true, FaceStatusDelta.fail(epoch, exhausted = false))
        }
        run {
            val invC = cache.beginDeltaWrite()
            cache.endDeltaWrite(invC, true, FaceStatusDelta.claim(epoch, 0, fromQueued = true))
            val invS = cache.beginDeltaWrite()
            cache.endDeltaWrite(invS, true, FaceStatusDelta.skip(epoch))
        }
        // (2) grouping start -> changed()
        boundUiRefresh()
        // (3) grouping end -> changed()
        boundUiRefresh()
        // (4) afterBatch/close -> changed()
        val after = boundUiRefresh()

        assertEquals("4 host changes => 4 status() calls (1 per change, down from 8)", 4, statusCalls)
        assertEquals("4 status() calls => 4 power() reads (1 per status, down from up to 24)", 4, powerReads)
        assertEquals("4 binding refreshes => 4 fast-path publish checks", 4, publishNoOps)
        assertEquals("0 SQL status reads during the entire 8-photo batch + 4 UI refreshes", 1L, cache.sqlReads)
        assertEquals(IndexedFaceProgress(249_993, 0, 6, 1, 10), after.progress)
        assertEquals(IndexedFaceReviewCounts(10, 10, 0, 0), after.reviewCounts)
    }

    @Test fun synthetic250kScaleParityAndTimingBenchmark() {
        assumeTrue("python3 sqlite3 required for 250k benchmark", pythonSqliteAvailable())
        RealSqliteSession().use { db ->
            val epoch = "epoch-250k"
            db.seedScale(
                epoch = epoch,
                catalog = 250_000,
                processed = 200_000,
                queued = 49_000,
                failed = 999,
                faces = 260_000,
                reviews = 5_000
            )
            // BEFORE: full-scan progress + reviewCounts (2 SQLite scans per status(), 8 status() per batch = 16 scans).
            val (beforeCounts, beforeProgressMs, beforeReviewMs) = db.fullScan(epoch)
            assertNotNull(beforeCounts)
            assertEquals(IndexedFaceProgress(49_000, 1, 200_000, 999, 260_000), beforeCounts!!.progress)
            assertEquals(IndexedFaceReviewCounts(260_000, 255_000, 2_500, 2_500), beforeCounts.reviewCounts)

            // AFTER: cold seed (1 SQLite statement) + warm cached status() reads (0 SQLite statements).
            val cache = FaceStatusCountCache()
            var coldSeedMs = 0.0
            val seeded = cache.read(epoch) {
                val (counts, ms) = db.seedQuery(epoch)
                coldSeedMs = ms
                counts
            }
            assertEquals("cold seed must equal full-scan counts at 250k/260k/5k", beforeCounts, seeded)
            assertEquals(1L, cache.sqlReads)

            // Simulate 8-photo batch deltas + 4 UI status() reads (warm path).
            val warmStartNs = System.nanoTime()
            repeat(8) { idx ->
                val invC = cache.beginDeltaWrite()
                cache.endDeltaWrite(invC, true, FaceStatusDelta.claim(epoch, 0, fromQueued = true))
                val invDone = cache.beginDeltaWrite()
                cache.endDeltaWrite(invDone, true, FaceStatusDelta.complete(epoch, 0, if (idx % 2 == 0) 2 else 1))
            }
            repeat(4) {
                val read = cache.read(epoch) { error("warm batch read must not hit SQL") }
                assertNotNull(read)
            }
            val warmBatchMs = (System.nanoTime() - warmStartNs) / 1_000_000.0
            assertEquals("warm batch must add 0 SQL statements after cold seed", 1L, cache.sqlReads)

            val beforeBatchEstMs = (beforeProgressMs + beforeReviewMs) * 8.0
            println(
                String.format(
                    Locale.US,
                    "PERF-STATUS-1 250k/260k/5k: BEFORE progress=%.2fms reviewCounts=%.2fms " +
                        "(1 status=%.2fms, 2 SQL scans; 1 batch/8 status=%.2fms, 16 SQL scans) | " +
                        "AFTER coldSeed=%.2fms (1 SQL), warm 8-photo batch + 4 status=%.3fms (0 SQL status reads)",
                    beforeProgressMs,
                    beforeReviewMs,
                    beforeProgressMs + beforeReviewMs,
                    beforeBatchEstMs,
                    coldSeedMs,
                    warmBatchMs
                )
            )
            assertTrue("warm batch must be far faster than a single old status scan", warmBatchMs < beforeProgressMs + beforeReviewMs)
        }
    }
}
