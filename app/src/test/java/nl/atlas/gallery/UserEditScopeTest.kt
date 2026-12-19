package nl.atlas.gallery

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

/** The stores here are fakes: they suspend until the route is already gone. */
class UserEditScopeTest {
    private fun confirmedWriteSurvivesBack(label: String) = runBlocking {
        val route = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val edits = UserEditScope(Dispatchers.Unconfined, Dispatchers.Unconfined)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<Unit>()
        var storeWrites = 0
        val job = edits.submit(label, {
            entered.complete(Unit)
            release.await()
            storeWrites++
            true
        }, completed = { accepted ->
            assertTrue(accepted)
            completed.complete(Unit)
        })
        entered.await()
        route.coroutineContext[Job]!!.cancel()
        release.complete(Unit)
        completed.await()
        job.join()
        assertEquals(1, storeWrites)
        assertFalse(job.isCancelled)
        edits.close()
    }

    @Test fun mergeSurvivesBack() = confirmedWriteSurvivesBack("People merge")
    @Test fun renameSurvivesBack() = confirmedWriteSurvivesBack("People rename")
    @Test fun coverChoiceSurvivesBack() = confirmedWriteSurvivesBack("Person cover")
    @Test fun automaticCoverSurvivesBack() = confirmedWriteSurvivesBack("Automatic person cover")
    @Test fun faceReviewDecisionSurvivesBack() = confirmedWriteSurvivesBack("People decision")
    @Test fun clusterReviewSurvivesBack() = confirmedWriteSurvivesBack("People cluster review")
    @Test fun declutterKeepSurvivesBack() = confirmedWriteSurvivesBack("Declutter Keep")
    @Test fun frameSaveSurvivesBack() = confirmedWriteSurvivesBack("Save video frame")

    @Test fun screenReadStillCancelsOnBack() = runBlocking {
        val screen = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val running = screen.launch { CompletableDeferred<Unit>().await() }
        screen.coroutineContext[Job]!!.cancel()
        running.join()
        assertTrue(running.isCancelled)
    }

    @Test fun rawFailureIsReportedAfterRouteCloses() = runBlocking {
        val messages = mutableListOf<String>()
        val edits = UserEditScope(Dispatchers.Unconfined, Dispatchers.Unconfined, messages::add)
        val done = CompletableDeferred<Unit>()
        val job = edits.submit<Unit>("Declutter Keep", {
            throw IllegalStateException("disk refused keeper")
        }, failed = { done.complete(Unit) })
        done.await()
        job.join()
        assertEquals(1, messages.size)
        assertTrue(messages.single().contains("java.lang.IllegalStateException: disk refused keeper"))
        edits.close()
    }
}
