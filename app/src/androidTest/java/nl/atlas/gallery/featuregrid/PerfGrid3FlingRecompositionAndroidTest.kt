package nl.atlas.gallery.featuregrid

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.GridTileRecompositionProbe
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.LocalGridTileRecompositionProbe
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.SharedPhotoOrigins
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Instrumented Android Compose proofs for PERF-GRID-3 (#1216):
 * - Paired before/after visible-tile recomposition counts across fast-scroll start and end
 *   at 4 and 7 columns in [AtlasTimelineGallery] plus mixed already-sharp + waiting tiles.
 * - Click-time `onPlaced` window bounds published to [SharedPhotoOrigins] and preserved
 *   TalkBack labels on [AtlasTimelineGallery] and [AtlasFeatureGrid].
 *
 * Synthetic metadata only; no real photos, no sleeps. Logs one JSON line under `ATLAS_SCALE`.
 */
@RunWith(AndroidJUnit4::class)
class PerfGrid3FlingRecompositionAndroidTest {

    @get:Rule val compose = createComposeRule()

    @After fun cleanup() {
        ThumbnailPipeline.fastScroll.value = false
        ThumbnailPipeline.probe = null
        MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
        SharedPhotoOrigins.clear()
    }

    private fun syntheticPhoto(id: Long, dayOffset: Long = 0L) = MediaRecord(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "Synthetic_$id.jpg",
        relativePath = "Pictures/ATLAS-PERF-GRID-3/",
        sizeBytes = 2048L,
        takenAtMillis = 1_760_000_000_000L - dayOffset * 86_400_000L - id * 1_000L,
        isVideo = false,
        modifiedAtSeconds = 1_760_000_000L,
        providerVersion = "synth-v1",
        generationModified = 77L,
        widthPixels = 800,
        heightPixels = 600
    )

    @Test fun pairedFastScrollRecompositionCountsDropToWaitingTilesOnly() {
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        val timelineItems = (1L..160L).map { syntheticPhoto(it, dayOffset = it / 28L) }
        val initialTiles = (1001L..1008L).map { syntheticPhoto(it) }
        val waitingTiles = (1009L..1012L).map { syntheticPhoto(it) }

        var mode by mutableStateOf("grid")
        var density by mutableStateOf(GridDensity.MEDIUM)
        var legacy by mutableStateOf(true)
        var armKey by mutableStateOf(0)
        var showWaiting by mutableStateOf(false)
        val counts = ConcurrentHashMap<Long, AtomicInteger>()

        compose.setContent {
            MaterialTheme {
                val probe = GridTileRecompositionProbe(legacyFastScrollRead = legacy) { id ->
                    counts.computeIfAbsent(id) { AtomicInteger() }.incrementAndGet()
                }
                CompositionLocalProvider(
                    LocalGalleryPublicationEpoch provides 5L,
                    LocalGridTileRecompositionProbe provides probe
                ) {
                    key(mode, density, legacy, armKey) {
                        if (mode == "grid") {
                            AtlasTimelineGallery(
                                items = timelineItems,
                                sort = TimelineSort.NEWEST,
                                gridState = rememberLazyGridState(),
                                onOpen = {},
                                modifier = Modifier.fillMaxSize(),
                                viewKey = "perf-grid-3-${density.columns}-$armKey",
                                catalogueEpoch = 5L,
                                entryDensity = density
                            )
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                Row {
                                    for (media in initialTiles) {
                                        MediaPreview(
                                            media = media,
                                            modifier = Modifier.size(40.dp),
                                            scale = ContentScale.Crop,
                                            pixels = 256,
                                            gridTile = true,
                                            mediaUri = media.uri
                                        )
                                    }
                                }
                                if (showWaiting) {
                                    Row {
                                        for (media in waitingTiles) {
                                            MediaPreview(
                                                media = media,
                                                modifier = Modifier.size(40.dp),
                                                scale = ContentScale.Crop,
                                                pixels = 256,
                                                gridTile = true,
                                                mediaUri = media.uri
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        fun measureGridArm(targetDensity: GridDensity, legacyMode: Boolean): JSONObject {
            compose.runOnIdle {
                ThumbnailPipeline.fastScroll.value = false
                counts.clear()
                mode = "grid"
                density = targetDensity
                legacy = legacyMode
                armKey += 1
            }
            compose.awaitThat("timeline tiles composed (${targetDensity.columns} cols)") {
                compose.exists(hasTestTag("atlas-timeline-media-1")) && counts.isNotEmpty()
            }
            compose.waitForIdle()
            val visibleTiles = counts.size

            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = true }
            compose.waitForIdle()
            val startRecompositions = counts.values.sumOf { it.get() }

            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = false }
            compose.waitForIdle()
            val endRecompositions = counts.values.sumOf { it.get() }

            return JSONObject()
                .put("columns", targetDensity.columns)
                .put("visible_tiles", visibleTiles)
                .put("fast_scroll_start_recompositions", startRecompositions)
                .put("fast_scroll_end_recompositions", endRecompositions)
        }

        val legacy4 = measureGridArm(GridDensity.MEDIUM, legacyMode = true)
        val cand4 = measureGridArm(GridDensity.MEDIUM, legacyMode = false)
        val legacy7 = measureGridArm(GridDensity.SMALL, legacyMode = true)
        val cand7 = measureGridArm(GridDensity.SMALL, legacyMode = false)

        fun measureMixedArm(legacyMode: Boolean): JSONObject {
            compose.runOnIdle {
                ThumbnailPipeline.fastScroll.value = false
                showWaiting = false
                counts.clear()
                mode = "mixed"
                legacy = legacyMode
                armKey += 1
            }
            compose.waitForIdle()
            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = true }
            compose.waitForIdle()
            val startCount = counts.values.sumOf { it.get() }

            compose.runOnIdle { showWaiting = true }
            compose.waitForIdle()
            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = false }
            compose.waitForIdle()
            val endAlreadySharp = initialTiles.sumOf { counts[it.id]?.get() ?: 0 }
            val endWaiting = waitingTiles.count { (counts[it.id]?.get() ?: 0) >= 1 }

            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = true }
            compose.waitForIdle()
            val secondStartCount = counts.values.sumOf { it.get() }

            return JSONObject()
                .put("start_recompositions", startCount)
                .put("end_already_sharp_recompositions", endAlreadySharp)
                .put("end_waiting_tiles_woken", endWaiting)
                .put("second_start_recompositions", secondStartCount)
        }

        val legacyMixed = measureMixedArm(legacyMode = true)
        val candMixed = measureMixedArm(legacyMode = false)

        val report = JSONObject()
            .put("unit", "PERF-GRID-3-1216")
            .put("legacy_4col", legacy4)
            .put("candidate_4col", cand4)
            .put("legacy_7col", legacy7)
            .put("candidate_7col", cand7)
            .put("legacy_mixed_8sharp_4waiting", legacyMixed)
            .put("candidate_mixed_8sharp_4waiting", candMixed)
        Log.i("ATLAS_SCALE", "PERF-GRID-3 $report")

        assertTrue("4-col baseline must observe visible tiles: $legacy4",
            legacy4.getInt("visible_tiles") > 0 &&
                legacy4.getInt("fast_scroll_start_recompositions") >= legacy4.getInt("visible_tiles"))
        assertEquals("4-col candidate fast-scroll start recompositions",
            0, cand4.getInt("fast_scroll_start_recompositions"))
        assertEquals("4-col candidate fast-scroll end recompositions for already-sharp tiles",
            0, cand4.getInt("fast_scroll_end_recompositions"))

        assertTrue("7-col baseline must observe visible tiles: $legacy7",
            legacy7.getInt("visible_tiles") > legacy4.getInt("visible_tiles") &&
                legacy7.getInt("fast_scroll_start_recompositions") >= legacy7.getInt("visible_tiles"))
        assertEquals("7-col candidate fast-scroll start recompositions",
            0, cand7.getInt("fast_scroll_start_recompositions"))
        assertEquals("7-col candidate fast-scroll end recompositions for already-sharp tiles",
            0, cand7.getInt("fast_scroll_end_recompositions"))

        assertEquals(8, legacyMixed.getInt("start_recompositions"))
        assertEquals(8, legacyMixed.getInt("end_already_sharp_recompositions"))
        assertEquals(4, legacyMixed.getInt("end_waiting_tiles_woken"))
        assertEquals(12, legacyMixed.getInt("second_start_recompositions"))

        assertEquals(0, candMixed.getInt("start_recompositions"))
        assertEquals(0, candMixed.getInt("end_already_sharp_recompositions"))
        assertEquals(4, candMixed.getInt("end_waiting_tiles_woken"))
        assertEquals(0, candMixed.getInt("second_start_recompositions"))
    }

    @Test fun timelineAndFeatureGridTapPublishesOnPlacedBoundsAndLazyTalkBackLabels() {
        val photos = listOf(syntheticPhoto(501, dayOffset = 0), syntheticPhoto(502, dayOffset = 1))
        var showTimeline by mutableStateOf(true)
        var selection by mutableStateOf<Set<String>?>(null)
        var openedId by mutableStateOf<Long?>(null)
        var toggledId by mutableStateOf<Long?>(null)

        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 19L) {
                    if (showTimeline) {
                        AtlasTimelineGallery(
                            items = photos,
                            sort = TimelineSort.NEWEST,
                            gridState = rememberLazyGridState(),
                            onOpen = { openedId = it.id },
                            modifier = Modifier.fillMaxSize(),
                            viewKey = "perf-grid-3-tap-timeline",
                            catalogueEpoch = 19L,
                            selectedMediaUris = selection,
                            onSelectionChange = { selection = it },
                            onMediaToggle = { toggledId = it.id }
                        )
                    } else {
                        AtlasFeatureGrid(
                            items = photos,
                            state = rememberLazyGridState(),
                            busy = false,
                            onOpen = { openedId = it.id },
                            modifier = Modifier.fillMaxSize(),
                            viewKey = "perf-grid-3-tap-feature",
                            catalogueEpoch = 19L,
                            selectedMediaUris = selection,
                            onSelectionChange = { selection = it },
                            onMediaToggle = { toggledId = it.id }
                        )
                    }
                }
            }
        }

        val timelineMatcher = hasTestTag("atlas-timeline-media-501")
        compose.awaitThat("timeline tile 501 visible") { compose.exists(timelineMatcher) }
        val timelineNode = compose.onNodeWithTag("atlas-timeline-media-501").fetchSemanticsNode()
        assertEquals("Open Synthetic_501.jpg", timelineNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals("Select Synthetic_501.jpg", timelineNode.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        val expectedTimelineBounds = timelineNode.boundsInWindow

        SharedPhotoOrigins.clear()
        compose.tap(timelineMatcher)
        compose.waitForIdle()
        assertEquals(501L, openedId)
        val timelineOrigin = SharedPhotoOrigins.take(photos[0].uri, 19L)
        assertNotNull("timeline tap must publish onPlaced window bounds", timelineOrigin)
        assertEquals(expectedTimelineBounds, timelineOrigin?.bounds)

        // Selection mode TalkBack contract.
        compose.onNodeWithTag("atlas-timeline-media-501").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertEquals(setOf(photos[0].uri), selection)
        val selectedNode = compose.onNodeWithTag("atlas-timeline-media-501").fetchSemanticsNode()
        assertEquals("Select Synthetic_501.jpg", selectedNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(true, selectedNode.config.getOrNull(SemanticsProperties.Selected))
        compose.onNodeWithTag("atlas-timeline-media-501").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(501L, toggledId)

        // Switch to AtlasFeatureGrid and verify its click-time onPlaced bounds + labels.
        compose.runOnIdle {
            selection = null
            openedId = null
            showTimeline = false
        }
        val featureMatcher = hasTestTag("atlas-grid-media-501-photo")
        compose.awaitThat("feature grid tile 501 visible") { compose.exists(featureMatcher) }
        val featureNode = compose.onNodeWithTag("atlas-grid-media-501-photo").fetchSemanticsNode()
        assertEquals("Open Synthetic_501.jpg", featureNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        val expectedFeatureBounds = featureNode.boundsInWindow

        SharedPhotoOrigins.clear()
        compose.tap(featureMatcher)
        compose.waitForIdle()
        assertEquals(501L, openedId)
        val featureOrigin = SharedPhotoOrigins.take(photos[0].uri, 19L)
        assertNotNull("feature grid tap must publish onPlaced window bounds", featureOrigin)
        assertEquals(expectedFeatureBounds, featureOrigin?.bounds)
    }
}
