package nl.atlas.gallery.featurenotes

import android.os.Looper
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What Details read from the store before a memory came into it never takes that memory off the screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoMemoriesReadTest {
    /** Runs its turns only when told. */
    private class ByHand : CoroutineDispatcher() {
        private val turns = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { synchronized(turns) { turns += block } }
        fun run() { while (true) (synchronized(turns) { turns.removeFirstOrNull() } ?: return).run() }
    }

    private val photo = MediaRecord(1L, "content://media/external/images/media/1", "1.png", "Pictures/", 10L, 1_000L, false)
    private val store = ByHand()
    private val screen = ByHand()
    private val memories = PhotoMemories(RuntimeEnvironment.getApplication(), MutableStateFlow(
        GalleryPublishedInventory(1L, listOf(photo), GalleryMediaGrant(images = true, videos = true, selected = false))), store)

    @After fun close() { memories.close(); store.run() }

    private fun read() = CoroutineScope(screen).launch { memories.read(photo) }
    private fun shown() = memories.of(photo)?.map { it.text }

    @Test fun anAnswerFromBeforeTheWriteIsNotShownAfterIt() {
        memories.write(photo, place = 1)
        memories.draft!!.field.edit { append("Sunset") }
        read()
        screen.run()
        store.run() // Read: there is no memory yet. The answer waits for the screen's turn.
        memories.finish(memories.draft!!)
        assertEquals(listOf("Sunset"), shown())
        store.run()
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS) // Written.
        assertEquals(1, memories.revision)
        screen.run()
        assertEquals(listOf("Sunset"), shown())
    }
}
