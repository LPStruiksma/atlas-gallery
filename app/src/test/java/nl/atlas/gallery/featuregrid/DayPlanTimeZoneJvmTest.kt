package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.MediaRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

/**
 * HABIT-1 (review on #1825): Pictures' day rows group photos by local day in
 * the zone they were planned in. After a time-zone change the host's day pulse
 * ticks, and the shown day plan must be re-planned in the new zone: two photos
 * that shared a day in UTC fall on two days in Amsterdam, so they must no
 * longer sit under one heading (where selecting the heading would also select
 * the other day's photo). Invented records only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class DayPlanTimeZoneJvmTest {
    @get:Rule val compose = createComposeRule()
    private val originalZone: TimeZone = TimeZone.getDefault()

    @After fun restoreZone() = TimeZone.setDefault(originalZone)

    // 22:30Z and 23:30Z on 2026-12-21: one day in UTC; 23:30 on the 21st and
    // 00:30 on the 22nd in Amsterdam (UTC+1).
    private val items = listOf("2026-12-21T23:30:00Z", "2026-12-21T22:30:00Z").mapIndexed { i, at ->
        MediaRecord(i.toLong(), "content://atlas.test/habit1-zone/$i", "Zone $i", "DCIM/ATLAS-TEST/",
            1_000L + i, Instant.parse(at).toEpochMilli(), isVideo = false,
            providerVersion = "synthetic-habit1", generationModified = 1L,
            widthPixels = 1500, heightPixels = 1000)
    }

    @Test fun aTimeZoneChangeThatSplitsADayRePlansTheDayRows() {
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of("UTC")))
        var revision by mutableIntStateOf(0)
        var layout: RatioLayout? = null
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 1825L) {
                    AtlasRatioGallery(items = items, aspectRatioOf = { 1.5f },
                        onOpen = {}, modifier = Modifier.fillMaxSize(), state = rememberLazyListState(),
                        relativeDayRevision = revision, onLayoutReady = { layout = it },
                        catalogueEpoch = 1825L, onCompactGridRequested = {},
                        dayStop = GalleryZoomStop.LARGE, onDayStopChange = {},
                        dateMillisOf = { it.takenAtMillis })
                }
            }
        }
        fun dayHeadings() = layout?.rows?.count { it.headerPx > 0 }
        compose.waitUntil(20_000L) { dayHeadings() != null }
        assertEquals("one shared day in UTC", 1, dayHeadings())

        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of("Europe/Amsterdam")))
        revision = 1 // ACTION_TIMEZONE_CHANGED reaches the host's day pulse
        compose.waitUntil(20_000L) { dayHeadings() == 2 }
        val plan = checkNotNull(layout)
        val days = plan.rows.indices.filter { plan.rows[it].headerPx > 0 }
            .map { plan.dayMediaRange(it).toList() }
        assertEquals("each Amsterdam day holds only its own photo", listOf(listOf(0), listOf(1)), days)
    }
}
