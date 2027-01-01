package nl.atlas.gallery

import android.app.ApplicationStartInfo
import android.content.Intent
import android.net.Uri
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #603: the kept library is read from the moment Android starts Atlas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EarlyLibraryTest {
    private val scope = CoroutineScope(Dispatchers.IO)
    private val library = KeptLibrary(emptySet(), null, null)

    @Test fun whoAsksFirstGetsItOnce() = runBlocking {
        EarlyLibrary.start(scope) { library }
        val early = EarlyLibrary.take()!!
        assertNull(EarlyLibrary.take())
        assertTrue(early.waitShortly(60_000))
        assertSame(library, early.libraryOrNull())
    }

    @Test fun mainDoesNotWaitLongForASlowDisk() = runBlocking {
        val disk = CompletableDeferred<KeptLibrary>()
        EarlyLibrary.start(scope) { disk.await() }
        val early = EarlyLibrary.take()!!
        assertFalse(early.waitShortly(20))
        disk.complete(library)
        assertSame(library, early.libraryOrNull())
    }

    @Test fun whatNobodyAsksForIsLetGo() {
        val stopped = CountDownLatch(1)
        EarlyLibrary.start(scope, unclaimedMs = 20) { try { awaitCancellation() } finally { stopped.countDown() } }
        assertTrue(stopped.await(60, TimeUnit.SECONDS))
        assertNull(EarlyLibrary.take())
    }

    @Test fun whoAskedAndLeftStopsTheReading() = runBlocking {
        val stopped = CountDownLatch(1)
        val reading = CompletableDeferred<Unit>()
        EarlyLibrary.start(scope) {
            try { reading.complete(Unit); awaitCancellation() } finally { stopped.countDown() }
        }
        val early = EarlyLibrary.take()!!
        reading.await()
        launch(start = CoroutineStart.UNDISPATCHED) { early.libraryOrNull() }.cancelAndJoin()
        assertTrue(stopped.await(60, TimeUnit.SECONDS))
    }

    @Test fun onlyAStartThatShowsTheLibraryReadsIt() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        fun shown(reason: Int, intent: Intent? = null) = showsTheLibrary(reason, intent)
        assertTrue(shown(ApplicationStartInfo.START_REASON_LAUNCHER, launcher))
        assertTrue(shown(ApplicationStartInfo.START_REASON_LAUNCHER_RECENTS, launcher))
        assertTrue("Android does not say what for", shown(ApplicationStartInfo.START_REASON_START_ACTIVITY))
        assertTrue("another app asks for a photo", shown(ApplicationStartInfo.START_REASON_START_ACTIVITY,
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*")))
        assertFalse("one photo of another app", shown(ApplicationStartInfo.START_REASON_START_ACTIVITY,
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://media/external/images/media/1"), "image/png")))
        assertFalse("the scan at night", shown(ApplicationStartInfo.START_REASON_JOB))
        assertFalse(shown(ApplicationStartInfo.START_REASON_BROADCAST))
    }

    @Test fun whatCannotBeReadIsNoLibrary() = runBlocking {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val broken = app.keptLibraryFile().apply { parentFile!!.mkdirs(); writeText("not a library") }
        val read = app.readKeptLibrary(GalleryInventoryCacheFile(broken))
        assertNull(read.kept)
        assertNull(read.opening)
        assertNotNull("the hidden photos are known all the same", read.hidden)
        assertEquals(emptySet<String>(), read.hidden)
    }
}
