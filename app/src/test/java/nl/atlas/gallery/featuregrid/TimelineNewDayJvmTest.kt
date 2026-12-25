package nl.atlas.gallery.featuregrid

import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * #2260: at midnight the host's day pulse ticks and the grid plans its rows
 * again, because "Today" becomes "Yesterday". The photos keep their places, so
 * the page must keep showing them while it plans: with 150,000 photos that took
 * long enough to see an empty page. A new time zone can move a photo to another
 * day, so there the old rows still go at once. Invented records only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimelineNewDayJvmTest {
    @get:Rule val compose = createComposeRule()
    private val originalZone: TimeZone = TimeZone.getDefault()

    @After fun restoreZone() = TimeZone.setDefault(originalZone)

    // 23:30Z and 22:30Z on 2026-12-21: one day in UTC, two in Amsterdam.
    private val photos = listOf("2026-12-21T23:30:00Z", "2026-12-21T22:30:00Z").mapIndexed { i, at ->
        MediaRecord(i.toLong(), "content://atlas.test/new-day/$i", "New day $i", "DCIM/ATLAS-TEST/",
            1_000L + i, Instant.parse(at).toEpochMilli(), isVideo = false,
            providerVersion = "synthetic-new-day", generationModified = 1L,
            widthPixels = 1500, heightPixels = 1000)
    }

    /** While closed, planning (off the main thread) waits at its first photo, like a huge library. */
    @Volatile private var gate = CountDownLatch(0)
    @Volatile private var planning = CountDownLatch(1)
    private val items = object : AbstractList<MediaRecord>() {
        override val size get() = photos.size
        override fun get(index: Int): MediaRecord {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                planning.countDown()
                check(gate.await(20, TimeUnit.SECONDS)) { "the test never let planning finish" }
            }
            return photos[index]
        }
    }
    private var pulse by mutableIntStateOf(0)
    @Volatile private var shown: GridTimelineIndex? = null

    private fun showGrid() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 2260L) {
                    Box(Modifier.size(360.dp, 640.dp)) {
                        AtlasTimelineGallery(items = items, sort = TimelineSort.NEWEST,
                            gridState = rememberLazyGridState(), relativeDayRevision = pulse,
                            onOpen = {}, modifier = Modifier.fillMaxSize(), viewKey = "new-day-jvm",
                            catalogueEpoch = 2260L, onDisplayedSlots = { shown = it?.timeline },
                            entryDensity = GridDensity.MEDIUM)
                    }
                }
            }
        }
        compose.waitUntil(20_000L) { shown != null }
        compose.waitForIdle()
        assertEquals("one shared day in UTC", 1, shown?.headers?.size)
    }

    /** Ticks the host's day pulse; [whilePlanning] runs before the new rows can be ready. */
    private fun tick(whilePlanning: (before: GridTimelineIndex) -> Unit) {
        val before = checkNotNull(shown)
        planning = CountDownLatch(1)
        gate = CountDownLatch(1)
        try {
            pulse++
            compose.waitUntil(20_000L) { planning.count == 0L }
            compose.waitForIdle()
            whilePlanning(before)
        } finally { gate.countDown() }
        compose.waitUntil(20_000L) { shown.let { it != null && it !== before } }
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-timeline-grid").assertExists()
    }

    @Test fun aNewDayKeepsThePhotosOnScreenWhileTheRowsArePlannedAgain() {
        showGrid()
        tick { before ->
            assertSame("the page lost its photos while planning", before, shown)
            compose.onNodeWithTag("atlas-timeline-grid").assertExists()
        }
        assertEquals(1, shown?.headers?.size)
    }

    /** Pictures' day rows only write their headings again: the rows stay the same rows. */
    @Test fun aNewDayKeepsTheDayRows() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        var planned = 0
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(360.dp, 640.dp)) {
                    AtlasRatioGallery(items = photos, aspectRatioOf = { 1.5f }, onOpen = {},
                        catalogueEpoch = 2260L, dayStop = GalleryZoomStop.LARGE, relativeDayRevision = pulse,
                        dateMillisOf = { it.takenAtMillis }, onLayoutReady = { planned++ })
                }
            }
        }
        compose.waitUntil(20_000L) { planned > 0 }
        compose.waitForIdle()
        val before = planned
        pulse++
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-ratio-media-0-photo").assertExists()
        assertEquals("planned again for a new day", before, planned)
    }

    @Test fun aNewTimeZoneStillDropsTheOldDaysAtOnce() {
        showGrid()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Amsterdam"))
        tick {
            assertNull("photos stayed under a day of the old zone", shown)
            compose.onNodeWithTag("atlas-timeline-grid").assertDoesNotExist()
        }
        assertEquals("each Amsterdam day has its own heading", 2, shown?.headers?.size)
    }
}
