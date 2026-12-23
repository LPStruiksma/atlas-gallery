package nl.atlas.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.fetch.Fetcher
import coil3.request.ImageRequest
import coil3.request.Options
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.onMainThread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * PERF-KEY-1 (#1209), real MainActivity on invented photos: one new photo
 * arrives while Pictures is open. Before, every sharp tile on and around the
 * screen was read and decoded again; now only the new photo is.
 */
@RunWith(AndroidJUnit4::class)
class LibraryChangeKeepsPicturesJourneyTest {
    /** Atlas's own image loader and memory cache, with every picture it has to read written down. */
    private class Reads : ExternalResource() {
        val uris = ConcurrentLinkedQueue<String>()
        val lastAt = AtomicLong(SystemClock.uptimeMillis())
        private lateinit var own: ImageLoader

        override fun before() {
            own = SingletonImageLoader.get(InstrumentationRegistry.getInstrumentation().targetContext)
            SingletonImageLoader.setUnsafe(own.newBuilder().eventListener(object : EventListener() {
                override fun fetchStart(request: ImageRequest, fetcher: Fetcher, options: Options) {
                    uris += request.data.toString()
                    lastAt.set(SystemClock.uptimeMillis())
                }
            }).build())
        }

        override fun after() = SingletonImageLoader.setUnsafe(own)
    }

    private val fixtures = CreateFixtures(24)
    private val reads = Reads()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(reads).around(compose)

    @Test fun aNewPhotoIsTheOnlyPictureThatIsRead() {
        compose.awaitThat("the photos are on Pictures", 60_000L) {
            published().size >= fixtures.ids.size &&
                compose.exists(hasTestTag("atlas-timeline-media-${fixtures.ids.first()}"), useUnmergedTree = true)
        }
        awaitNoMoreReads("the first screen and the rows around it")
        val before = published().associateBy { it.uri }
        val decoded = reads.uris.toSet()
        // By id: the fixtures are inserted under "external", Atlas reads them under "external_primary".
        val fixtureIds = fixtures.ids.toSet()
        val shown = decoded.count { idOf(it) in fixtureIds }
        assertTrue("a screen of tiles was read: $shown of ${decoded.size}, such as ${decoded.take(2)}", shown >= 8)
        reads.uris.clear()

        val added = insertNewest()
        compose.awaitThat("the new photo is on Pictures", 60_000L) {
            published().any { it.id == added } &&
                compose.exists(hasTestTag("atlas-timeline-media-$added"), useUnmergedTree = true)
        }
        awaitNoMoreReads("the change")

        // A photo whose own file changed meanwhile rightly gets a new picture.
        val unchanged = published().filter { before[it.uri] == it }.map { it.uri }.toSet()
        val again = reads.uris.filter { it in decoded && it in unchanged }
        Log.i("ATLAS_KEY1", "event=one_photo_added pictures_in_memory=${decoded.size} read_again=${again.size}")
        InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
            putString("atlas_key1", "pictures_in_memory=${decoded.size} read_again=${again.size}")
        })
        assertTrue("the new photo $added was read: ${reads.uris}", reads.uris.any { idOf(it) == added })
        assertEquals("pictures of unchanged photos read again (of ${decoded.size}): $again", 0, again.size)
    }

    private fun published(): List<MediaRecord> = onMainThread {
        ViewModelProvider(compose.activity)[GalleryViewModel::class.java].publishedInventory.value.items
    }

    private fun idOf(uri: String): Long? = runCatching { ContentUris.parseId(Uri.parse(uri)) }.getOrNull()

    private fun awaitNoMoreReads(what: String) {
        reads.lastAt.set(SystemClock.uptimeMillis())
        compose.awaitThat("$what: no picture read for 3 s", 60_000L) {
            SystemClock.uptimeMillis() - reads.lastAt.get() > 3_000L
        }
        compose.waitForIdle()
    }

    /** One drawn photo a minute newer than the fixtures, in their folder, so their rule deletes it. */
    private fun insertNewest(): Long {
        val resolver = fixtures.context.contentResolver
        val taken = java.time.LocalDate.now().plusDays(3).atTime(12, 1)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_create_new.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, CreateFixtures.PATH)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        val bitmap = CreateFixtures.scene(25)
        try {
            requireNotNull(resolver.openOutputStream(uri)).use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it))
            }
        } finally {
            bitmap.recycle()
        }
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
        }, null, null)
        return ContentUris.parseId(uri)
    }
}
