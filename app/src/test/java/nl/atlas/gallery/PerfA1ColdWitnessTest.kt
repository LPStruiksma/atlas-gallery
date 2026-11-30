package nl.atlas.gallery

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class PerfA1ColdWitnessTest {
    @Test fun firstEligibleDrawIsIndependentOfPublicationOrderAndOnlyRecordedOnce() {
        for (cachedFirst in listOf(true, false)) {
            val events = mutableListOf<Triple<String, String, Throwable?>>()
            val witness = ColdLaunchWitness { stage, outcome, error ->
                events.add(Triple(stage, outcome, error))
            }
            val read = witness.claimCacheRead()!!
            assertNull(witness.claimCacheRead())
            if (cachedFirst) {
                read.observe("read", "hit", null)
                witness.cachePublication("published")
                witness.firstDraw(true)
                witness.freshPublication()
            } else {
                witness.freshPublication()
                witness.firstDraw(false)
                read.observe("read", "hit", null)
                witness.cachePublication("skipped_ineligible")
            }
            witness.firstDraw(!cachedFirst)
            assertEquals(listOf(if (cachedFirst) "cache" else "fresh"),
                events.filter { it.first == "first_draw" }.map { it.second })
            assertEquals(if (cachedFirst)
                listOf("read", "cache_publication", "first_draw", "fresh_publication")
                else listOf("fresh_publication", "first_draw", "read", "cache_publication"),
                events.map { it.first })
        }
    }

    @Test fun ioHitDiscardedOnDispatcherReturnIsNotAMissingReadOrPublication() = runBlocking {
        val events = mutableListOf<Pair<String, String>>()
        val witness = ColdLaunchWitness { stage, outcome, _ ->
            synchronized(events) { events.add(stage to outcome) }
        }
        val read = witness.claimCacheRead()!!
        val load = launch {
            val owner = coroutineContext[Job]!!
            try {
                withContext(Dispatchers.IO) {
                    read.observe("read", "hit", null)
                    owner.cancel()
                    "completed IO"
                }
                witness.cachePublication("published")
            } catch (cancelled: java.util.concurrent.CancellationException) {
                witness.repositoryFailure("cancelled", cancelled)
                witness.cachePublication("skipped_cancelled")
                throw cancelled
            }
        }
        load.join()
        assertTrue(load.isCancelled)
        assertEquals(listOf("read" to "hit", "repository" to "cancelled",
            "cache_publication" to "skipped_cancelled"), events)
    }

    @Test fun absentReadDoesNotInventACompletionAndSinkFailureDoesNotEscape() {
        val events = mutableListOf<Pair<String, String>>()
        val witness = ColdLaunchWitness { stage, outcome, _ ->
            events.add(stage to outcome)
            throw OutOfMemoryError("synthetic diagnostic failure")
        }
        witness.claimCacheRead()
        witness.repositoryFailure("cancelled", java.util.concurrent.CancellationException())
        witness.cachePublication("skipped_cancelled")
        witness.freshPublication()
        witness.firstDraw(false)
        assertEquals(listOf("repository" to "cancelled", "cache_publication" to "skipped_cancelled",
            "fresh_publication" to "published", "first_draw" to "fresh"), events)
    }

    @Test fun fullExceptionTraceSurvivesTransportChunking() {
        val cause = IllegalStateException("synthetic cause")
        val failure = java.io.IOException("synthetic message " + "x".repeat(9000), cause)
        failure.addSuppressed(java.io.IOException("synthetic suppressed"))
        val chunks = coldWitnessTraceChunks(failure)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 2000 })
        val restored = String(java.util.Base64.getDecoder().decode(chunks.joinToString("")), Charsets.UTF_8)
        assertEquals(failure.stackTraceToString(), restored)
    }
}
