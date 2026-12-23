package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.GridTileRecompositionProbe
import nl.atlas.gallery.LocalGalleryPublicationEpoch
import nl.atlas.gallery.LocalGridTileRecompositionProbe
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.SharedPhotoOrigins
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.microThumbnailMemoryKey
import nl.atlas.gallery.gridTileMicroMemoryKey
import nl.atlas.gallery.presentationCacheKeyOrNull
import nl.atlas.gallery.presentationCacheKeyPrefixOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * JVM Compose proofs for PERF-GRID-3 (#1216):
 * 1. Paired before/after fast-scroll recomposition counts on [MediaPreview]/[GridTilePreview].
 * 2. Click-time `onPlaced` window bounds published to [SharedPhotoOrigins].
 * 3. Lazy semantics labels preserve exact TalkBack OnClick/OnLongClick/Selected/Role contracts.
 * 4. Derived micro-thumbnail cache key matches [microThumbnailMemoryKey] bit-for-bit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PerfGrid3TileWorkTest {

    @get:Rule val compose = createComposeRule()

    @After fun resetGlobalPipelineState() {
        ThumbnailPipeline.fastScroll.value = false
        ThumbnailPipeline.probe = null
        MicroThumbnails.applyGrant(images = false, videos = false, selected = false)
        SharedPhotoOrigins.clear()
    }

    private fun syntheticPhoto(id: Long, dayOffset: Long = 0L) = MediaRecord(
        id = id,
        uri = "content://media/external/images/media/$id",
        name = "Synthetic_$id.jpg",
        relativePath = "Pictures/ATLAS-TEST/",
        sizeBytes = 1024L,
        takenAtMillis = 1_760_000_000_000L - dayOffset * 86_400_000L - id * 1_000L,
        isVideo = false,
        modifiedAtSeconds = 1_760_000_000L,
        providerVersion = "synth-v1",
        generationModified = 42L,
        widthPixels = 800,
        heightPixels = 600
    )

    @Test fun gridTileMicroMemoryKeyMatchesMicroThumbnailMemoryKeyExactly() {
        val valid = syntheticPhoto(101)
        val sharpKey = valid.presentationCacheKeyOrNull(requestedPixels = 400, grantGeneration = 7L)
        assertNotNull(sharpKey)
        assertEquals(
            microThumbnailMemoryKey(valid, 7L),
            gridTileMicroMemoryKey(valid.presentationCacheKeyPrefixOrNull(7L, mediaUri = valid.uri))
        )

        val unversioned = valid.copy(providerVersion = null)
        assertNull(unversioned.presentationCacheKeyOrNull(400, 7L))
        assertNull(gridTileMicroMemoryKey(unversioned.presentationCacheKeyPrefixOrNull(7L, mediaUri = unversioned.uri)))
        assertEquals(
            microThumbnailMemoryKey(unversioned, 7L),
            gridTileMicroMemoryKey(unversioned.presentationCacheKeyPrefixOrNull(7L, mediaUri = unversioned.uri))
        )
    }

    @Test fun pairedFastScrollTransitionsEliminateAlreadySharpTileRecompositions() {
        MicroThumbnails.applyGrant(images = true, videos = true, selected = false)
        val initialTiles = (1L..8L).map { syntheticPhoto(it) }
        val waitingTiles = (9L..12L).map { syntheticPhoto(it) }
        val timelineItems = (1L..160L).map { syntheticPhoto(it, dayOffset = it / 28L) }

        val counts = ConcurrentHashMap<Long, AtomicInteger>()
        var mode by mutableStateOf("mixed")
        var legacyMode by mutableStateOf(true)
        var armKey by mutableStateOf(0)
        var showWaiting by mutableStateOf(false)
        var gridDensity by mutableStateOf(GridDensity.MEDIUM)

        compose.setContent {
            MaterialTheme {
                val probe = GridTileRecompositionProbe(legacyFastScrollRead = legacyMode) { id ->
                    counts.computeIfAbsent(id) { AtomicInteger() }.incrementAndGet()
                }
                CompositionLocalProvider(
                    LocalGalleryPublicationEpoch provides 3L,
                    LocalGridTileRecompositionProbe provides probe
                ) {
                    key(mode, legacyMode, gridDensity, armKey) {
                        if (mode == "mixed") {
                            Column(Modifier.fillMaxSize()) {
                                Row {
                                    for (media in initialTiles) {
                                        MediaPreview(
                                            media = media,
                                            modifier = Modifier.size(48.dp),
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
                                                modifier = Modifier.size(48.dp),
                                                scale = ContentScale.Crop,
                                                pixels = 256,
                                                gridTile = true,
                                                mediaUri = media.uri
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Box(Modifier.size(360.dp, 780.dp)) {
                                AtlasTimelineGallery(
                                    items = timelineItems,
                                    sort = TimelineSort.NEWEST,
                                    gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
                                    onOpen = {},
                                    modifier = Modifier.fillMaxSize(),
                                    viewKey = "perf-grid-3-jvm-${gridDensity.columns}-$armKey",
                                    catalogueEpoch = 3L,
                                    entryDensity = gridDensity
                                )
                            }
                        }
                    }
                }
            }
        }

        fun runMixedArm(legacy: Boolean): Triple<Int, Map<Long, Int>, Int> {
            compose.runOnIdle {
                ThumbnailPipeline.fastScroll.value = false
                showWaiting = false
                counts.clear()
                mode = "mixed"
                legacyMode = legacy
                armKey += 1
            }
            compose.waitForIdle()
            assertEquals("all 8 initial tiles must compose once", 8, counts.size)

            // 1. Fast scroll STARTS (false -> true): initial tiles are already sharp.
            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = true }
            compose.waitForIdle()
            val startRecompositions = counts.values.sumOf { it.get() }

            // 2. While fast scroll is active, 4 new tiles enter (waiting for sharp layer).
            compose.runOnIdle { showWaiting = true }
            compose.waitForIdle()
            counts.clear()

            // 3. Fast scroll ENDS (true -> false): only the 4 waiting tiles change.
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = false }
            compose.waitForIdle()
            val endByTile = counts.mapValues { it.value.get() }

            // 4. Second fast scroll STARTS (false -> true): all 12 tiles are now sharp.
            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = true }
            compose.waitForIdle()
            val secondStartRecompositions = counts.values.sumOf { it.get() }
            return Triple(startRecompositions, endByTile, secondStartRecompositions)
        }

        val (legacyStart, legacyEnd, legacySecondStart) = runMixedArm(legacy = true)
        val (candStart, candEnd, candSecondStart) = runMixedArm(legacy = false)

        // Legacy recomposed every visible tile on every fastScroll flip.
        assertEquals("legacy fast-scroll start recomposed all 8 visible tiles", 8, legacyStart)
        assertEquals("legacy fast-scroll end recomposed all 12 visible tiles", 12, legacyEnd.size)
        assertEquals("legacy second fast-scroll start recomposed all 12 tiles", 12, legacySecondStart)

        // Candidate recomposes 0 already-sharp tiles on start and only the 4 waiting tiles on end.
        assertEquals("candidate fast-scroll start must recompose 0 already-sharp tiles", 0, candStart)
        val candAlreadySharpOnEnd = initialTiles.sumOf { candEnd[it.id] ?: 0 }
        val candWaitingOnEnd = waitingTiles.count { (candEnd[it.id] ?: 0) >= 1 }
        assertEquals("candidate fast-scroll end must not recompose already-sharp tiles", 0, candAlreadySharpOnEnd)
        assertEquals("candidate fast-scroll end must wake all 4 waiting tiles", 4, candWaitingOnEnd)
        assertEquals("candidate second fast-scroll start must recompose 0 tiles", 0, candSecondStart)

        // Also verify full AtlasTimelineGallery at 4 and 7 columns.
        fun runTimelineArm(targetDensity: GridDensity, legacy: Boolean): Triple<Int, Int, Int> {
            compose.runOnIdle {
                ThumbnailPipeline.fastScroll.value = false
                counts.clear()
                mode = "timeline"
                gridDensity = targetDensity
                legacyMode = legacy
                armKey += 1
            }
            compose.waitUntil(5_000) {
                compose.onAllNodes(
                    androidx.compose.ui.test.hasTestTag("atlas-timeline-media-1")
                ).fetchSemanticsNodes().isNotEmpty() && counts.isNotEmpty()
            }
            compose.waitForIdle()
            val visible = counts.size

            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = true }
            compose.waitForIdle()
            val startCount = counts.values.sumOf { it.get() }

            counts.clear()
            compose.runOnIdle { ThumbnailPipeline.fastScroll.value = false }
            compose.waitForIdle()
            val endCount = counts.values.sumOf { it.get() }
            return Triple(visible, startCount, endCount)
        }

        val (vis4Legacy, start4Legacy, end4Legacy) = runTimelineArm(GridDensity.MEDIUM, legacy = true)
        val (vis4Cand, start4Cand, end4Cand) = runTimelineArm(GridDensity.MEDIUM, legacy = false)
        val (vis7Legacy, start7Legacy, end7Legacy) = runTimelineArm(GridDensity.SMALL, legacy = true)
        val (vis7Cand, start7Cand, end7Cand) = runTimelineArm(GridDensity.SMALL, legacy = false)

        println("PERF-GRID-3 JVM timeline 4col: legacy(vis=$vis4Legacy, start=$start4Legacy, end=$end4Legacy) vs candidate(vis=$vis4Cand, start=$start4Cand, end=$end4Cand)")
        println("PERF-GRID-3 JVM timeline 7col: legacy(vis=$vis7Legacy, start=$start7Legacy, end=$end7Legacy) vs candidate(vis=$vis7Cand, start=$start7Cand, end=$end7Cand)")

        assertTrue("4-col legacy must recompose visible tiles on fast-scroll start/end",
            vis4Legacy > 0 && start4Legacy >= vis4Legacy && end4Legacy >= vis4Legacy)
        assertEquals("4-col candidate start recompositions", 0, start4Cand)
        assertEquals("4-col candidate end recompositions for already-sharp tiles", 0, end4Cand)

        assertTrue("7-col legacy must recompose more visible tiles than 4-col",
            vis7Legacy > vis4Legacy && start7Legacy >= vis7Legacy && end7Legacy >= vis7Legacy)
        assertEquals("7-col candidate start recompositions", 0, start7Cand)
        assertEquals("7-col candidate end recompositions for already-sharp tiles", 0, end7Cand)
    }

    @Test fun timelineTileClickPublishesOnPlacedWindowBoundsAndPreservesTalkBackLabels() {
        val photos = listOf(syntheticPhoto(201, dayOffset = 0), syntheticPhoto(202, dayOffset = 1))
        var opened: MediaRecord? = null
        var selection by mutableStateOf<Set<String>?>(null)
        var toggled: MediaRecord? = null

        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 9L) {
                    Box(Modifier.size(360.dp, 640.dp)) {
                        AtlasTimelineGallery(
                            items = photos,
                            sort = TimelineSort.NEWEST,
                            gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
                            onOpen = { opened = it },
                            modifier = Modifier.fillMaxSize(),
                            viewKey = "perf-grid-3-timeline-test",
                            catalogueEpoch = 9L,
                            selectedMediaUris = selection,
                            onSelectionChange = { selection = it },
                            onMediaToggle = { toggled = it }
                        )
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodes(
                androidx.compose.ui.test.hasTestTag("atlas-timeline-media-201")
            ).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        val tileNode = compose.onNodeWithTag("atlas-timeline-media-201")
        val nodeBefore = tileNode.fetchSemanticsNode()
        assertEquals("Open Synthetic_201.jpg", nodeBefore.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals("Select Synthetic_201.jpg", nodeBefore.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        val expectedBounds = nodeBefore.boundsInWindow
        assertTrue("tile bounds must be non-empty: $expectedBounds", expectedBounds.width > 0f && expectedBounds.height > 0f)

        // Touch click opens photo and offers onPlaced-derived window bounds.
        SharedPhotoOrigins.clear()
        tileNode.performClick()
        compose.waitForIdle()
        assertEquals(201L, opened?.id)
        val offered = SharedPhotoOrigins.take(photos[0].uri, 9L)
        assertNotNull("SharedPhotoOrigins must receive click-time bounds from onPlaced", offered)
        assertEquals(expectedBounds, offered?.bounds)

        // TalkBack OnLongClick starts selection mode.
        tileNode.performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        assertEquals(setOf(photos[0].uri), selection)

        // In selection mode, tile switches label to "Select …" and exposes Selected state.
        val selectingNode = tileNode.fetchSemanticsNode()
        assertEquals("Select Synthetic_201.jpg", selectingNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(true, selectingNode.config.getOrNull(SemanticsProperties.Selected))
        assertNull(selectingNode.config.getOrNull(SemanticsActions.OnLongClick))

        // TalkBack OnClick invokes toggle while selecting.
        tileNode.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(201L, toggled?.id)

        // Header exposes Role.Checkbox, Selected, and Deselect/Select label in selection mode.
        val headerNodes = compose.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher("timeline header") {
                it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("atlas-timeline-header-") == true
            }
        ).fetchSemanticsNodes()
        assertTrue("expected timeline headers", headerNodes.isNotEmpty())
        val firstHeader = headerNodes.first()
        assertEquals(Role.Checkbox, firstHeader.config.getOrNull(SemanticsProperties.Role))
        val headerLabel = firstHeader.config.getOrNull(SemanticsActions.OnClick)?.label.orEmpty()
        assertTrue(
            "expected Select/Deselect header label, got '$headerLabel'",
            headerLabel.startsWith("Deselect ") || headerLabel.startsWith("Select ")
        )
    }

    @Test fun featureGridTileClickPublishesOnPlacedWindowBoundsAndPreservesTalkBackLabels() {
        val photos = listOf(syntheticPhoto(301), syntheticPhoto(302))
        var opened: MediaRecord? = null
        var selection by mutableStateOf<Set<String>?>(null)

        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 11L) {
                    Box(Modifier.size(360.dp, 640.dp)) {
                        AtlasFeatureGrid(
                            items = photos,
                            state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
                            busy = false,
                            onOpen = { opened = it },
                            modifier = Modifier.fillMaxSize(),
                            viewKey = "perf-grid-3-feature-test",
                            catalogueEpoch = 11L,
                            selectedMediaUris = selection,
                            onSelectionChange = { selection = it },
                            onMediaToggle = {}
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val tileNode = compose.onNodeWithTag("atlas-grid-media-301-photo")
        val node = tileNode.fetchSemanticsNode()
        assertEquals("Open Synthetic_301.jpg", node.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals("Select Synthetic_301.jpg", node.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        val expectedBounds = node.boundsInWindow

        SharedPhotoOrigins.clear()
        tileNode.performClick()
        compose.waitForIdle()
        assertEquals(301L, opened?.id)
        val offered = SharedPhotoOrigins.take(photos[0].uri, 11L)
        assertNotNull("AtlasFeatureGrid must publish click-time window bounds", offered)
        assertEquals(expectedBounds, offered?.bounds)

        selection = setOf(photos[0].uri)
        compose.waitForIdle()
        val selectingNode = tileNode.fetchSemanticsNode()
        assertEquals("Select Synthetic_301.jpg", selectingNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(true, selectingNode.config.getOrNull(SemanticsProperties.Selected))
    }

    @Test fun ratioGalleryPreservesTalkBackLabelsAndClickBehavior() {
        val photos = listOf(syntheticPhoto(401), syntheticPhoto(402))
        var opened: MediaRecord? = null
        var selection by mutableStateOf<Set<String>?>(null)

        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGalleryPublicationEpoch provides 13L) {
                    Box(Modifier.size(360.dp, 640.dp)) {
                        AtlasRatioGallery(
                            items = photos,
                            aspectRatioOf = { 4f / 3f },
                            onOpen = { opened = it },
                            modifier = Modifier.fillMaxSize(),
                            catalogueEpoch = 13L,
                            selectedMediaUris = selection,
                            onSelectionChange = { selection = it },
                            onMediaToggle = {}
                        )
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodes(
                androidx.compose.ui.test.hasTestTag("atlas-ratio-media-401-photo")
            ).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()

        val tileNode = compose.onNodeWithTag("atlas-ratio-media-401-photo")
        val node = tileNode.fetchSemanticsNode()
        assertEquals("Open Synthetic_401.jpg", node.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals("Select Synthetic_401.jpg", node.config.getOrNull(SemanticsActions.OnLongClick)?.label)

        tileNode.performClick()
        compose.waitForIdle()
        assertEquals(401L, opened?.id)

        selection = setOf(photos[0].uri)
        compose.waitForIdle()
        val selectingNode = tileNode.fetchSemanticsNode()
        assertEquals("Select Synthetic_401.jpg", selectingNode.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(true, selectingNode.config.getOrNull(SemanticsProperties.Selected))
    }
}
