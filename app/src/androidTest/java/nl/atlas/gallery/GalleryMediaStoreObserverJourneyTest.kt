package nl.atlas.gallery

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.decode.DataSource
import java.util.concurrent.ConcurrentLinkedQueue
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.gridReadProbe
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.testShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.util.concurrent.TimeUnit
import java.util.Collections
import nl.atlas.gallery.featuregrid.TimelineAnchorPublication
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import kotlin.math.abs

/**
 * PERF-10 (#139): real API35 MediaProvider + ContentObserver + ViewModel +
 * rendered Pictures timeline. All pictures are invented PNGs on an emulator;
 * this test refuses physical devices BEFORE the fixture rule writes anything.
 *
 * Do not replace this with a fake provider test: callbacks/flags, generation
 * selections, permission bits and async Compose publication are the contract.
 */
@RunWith(AndroidJUnit4::class)
class GalleryMediaStoreObserverJourneyTest {
    private val emulatorOnly = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue("PERF-10 writes disposable synthetic media only on API35 emulators",
                    Build.VERSION.SDK_INT == 35 &&
                        (Build.HARDWARE.contains("ranchu", true) ||
                            Build.HARDWARE.contains("goldfish", true)) &&
                        (Build.FINGERPRINT.contains("generic", true) ||
                            Build.PRODUCT.contains("sdk", true)))
                base.evaluate()
            }
        }
    }
    private val fixtures = observerFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(emulatorOnly)
        .around(S24DisplayRule()).around(PicturesTestStopRule("SMALL")).around(fixtures).around(compose)

    private val mediaTags = SemanticsMatcher("rendered timeline media tags") { node ->
        node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }
            ?.startsWith("atlas-timeline-media-") == true
    }

    @Test fun realInsertP50BurstDeleteBusyFollowupAndScrollAnchor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        val disposable = mutableListOf<Uri>()
        // Observe the provider's real URI/flag shape, not a mocked callback.
        // Store ONLY the flag bits and whether a URI identifies an exact row.
        val notifications = Collections.synchronizedList(mutableListOf<Pair<Int, Boolean>>())
        val trace = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                notifications += 0 to false
            }
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                notifications += 0 to (uri != null && galleryItemHintOrNull(uri) != null)
            }
            override fun onChange(selfChange: Boolean, uris: Collection<Uri>, flags: Int) {
                notifications += flags to uris.any { galleryItemHintOrNull(it) != null }
            }
        }
        resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, trace)
        try {
            compose.awaitThat("the 240 synthetic images published with full gallery access", timeoutMs = 90_000L) {
                val publication = vm.publishedInventory.value
                !vm.busy.value && !publication.fromCache &&
                    publication.observedGrant?.images == true &&
                    publication.observedGrant?.videos == true &&
                    publication.items.count { "_PERF10_BASE_" in it.name } >= 240
            }
            compose.sortNewestTakenFirst()
            compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(0)
            compose.waitForIdle()

            // Five independent insert-to-RENDERED samples; no JVM fake or
            // publication-only stopwatch masquerades as an on-screen result.
            val samples = ArrayList<Long>()
            repeat(5) { index ->
                val (uri, writtenAt) = insertPerf10Image(resolver, index)
                disposable += uri
                val id = ContentUris.parseId(uri)
                // MediaProvider may send a collection-wide callback instead of an
                // exact row change. The ViewModel then correctly falls back to
                // a full scan, whose publication has incremental=false. A tile
                // already on screen must not be ignored until another delta
                // happens (CI shard 0: runs 44419277477 and 44433328673).
                // Avoid reading Compose semantics until the provider has
                // actually published this item.
                compose.awaitThat("insert $index is in inventory and rendered",
                    timeoutMs = 12_000L) {
                    val pub = vm.publishedInventory.value
                    pub.items.any { it.id == id && !it.isVideo } &&
                        compose.exists(hasTestTag("atlas-timeline-media-$id"))
                }
                samples += TimeUnit.NANOSECONDS.toMillis(
                    SystemClock.elapsedRealtimeNanos() - writtenAt)
            }
            val medianMs = samples.sorted()[samples.size / 2]
            val observerTrace = synchronized(notifications) { notifications.toList() }
            val exactNotifications = observerTrace.count { it.second }
            Log.i("ATLAS_PERF10", "event=provider_observer callbacks=${observerTrace.size} " +
                "item_uris=$exactNotifications collection_or_unknown=${observerTrace.size - exactNotifications} " +
                "flags=${observerTrace.map { it.first }.distinct().sorted()}")
            assertTrue("API35 must notify at least one exact image URI for the delta path",
                exactNotifications > 0)
            Log.i("ATLAS_PERF10", "event=insert_to_rendered stop=SMALL samples_ms=$samples p50_ms=$medianMs")
            assertTrue("API35 SMALL insert-to-rendered p50=$medianMs ms, samples=$samples; target <=1000 ms",
                medianMs <= 1_000L)
            saveUiEvidence("perf10-top-insert.png")
            checkSmallReads(vm, resolver, disposable)

            // Exercise both a genuinely interior viewport and the bottom
            // boundary. The previous 72-image SMALL fixture clamped index 48
            // to the end, so it could not establish interior anchor behavior.
            fun anchorSnapshot(stage: String): Pair<Float, Float> {
                val pub = vm.publishedInventory.value
                val grid = compose.onNodeWithTag("atlas-timeline-grid").fetchSemanticsNode()
                val scroll = requireNotNull(grid.config.getOrElseNullable(
                    SemanticsProperties.VerticalScrollAxisRange) { null })
                val position = scroll.value()
                val maximum = scroll.maxValue()
                val visible = compose.onAllNodes(mediaTags).fetchSemanticsNodes().map { node ->
                    "${node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }}:${node.boundsInRoot}"
                }
                Log.i("ATLAS_PERF10", "event=anchor_snapshot stage=$stage epoch=${pub.epoch} " +
                    "items=${pub.items.size} incremental=${pub.incremental} grid=${grid.boundsInRoot} " +
                    "scroll=$position max=$maximum visible=$visible")
                return position to maximum
            }

            fun insertAboveAnchor(stage: String, index: Int, boundary: Boolean): Uri {
                compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(index)
                compose.waitForIdle()
                val (scroll, maxScroll) = anchorSnapshot("$stage-before")
                assertTrue("$stage must have actual backward runway: $scroll/$maxScroll", scroll > 1f)
                if (boundary) {
                    assertTrue("boundary must be at the actual end: $scroll/$maxScroll",
                        abs(maxScroll - scroll) <= 1f)
                } else {
                    assertTrue("interior must have actual forward runway: $scroll/$maxScroll",
                        maxScroll - scroll > 1f)
                }
                val anchoredTag = compose.onAllNodes(mediaTags).fetchSemanticsNodes()
                    .mapNotNull { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null } }
                    .first()
                val beforeY = compose.onNodeWithTag(anchoredTag)
                    .getUnclippedBoundsInRoot().top.value
                saveUiEvidence("perf10-$stage-before.png")
                val beforeEpoch = vm.publishedInventory.value.epoch
                val (uri, _) = insertPerf10Image(resolver, if (boundary) 101 else 100)
                disposable += uri
                val id = ContentUris.parseId(uri)
                compose.awaitThat("$stage insertion published incrementally", timeoutMs = 12_000L) {
                    val pub = vm.publishedInventory.value
                    pub.epoch > beforeEpoch && pub.incremental && pub.items.any { it.id == id }
                }
                // The old node can still exist while sorting/packing. Require
                // the actual mounted plan's publication, not just its tag.
                compose.awaitThat("$stage new timeline plan and same tile rendered", timeoutMs = 12_000L) {
                    val epoch = vm.publishedInventory.value.epoch
                    compose.exists(hasTestTag("atlas-timeline-grid") and
                        SemanticsMatcher.expectValue(TimelineAnchorPublication, epoch)) &&
                        compose.exists(hasTestTag(anchoredTag))
                }
                compose.waitForIdle()
                anchorSnapshot("$stage-after")
                val afterY = compose.onNodeWithTag(anchoredTag)
                    .getUnclippedBoundsInRoot().top.value
                assertTrue("$stage: an inserted top item moved scrolled anchor $anchoredTag by ${afterY - beforeY}dp",
                    abs(afterY - beforeY) <= 12f)
                saveUiEvidence("perf10-$stage-after.png")
                return uri
            }

            val scrolledUri = insertAboveAnchor("scrolled", 120, boundary = false)
            // The fixture spans months. At the end, inserting in the newest
            // month shifts older rows together with the content extent, so the
            // old bottom-area anchor remains attainable. Preserve its 12dp proof.
            insertAboveAnchor("boundary", vm.publishedInventory.value.items.lastIndex, boundary = true)

            // Real provider generation filters after 50 pending->visible
            // changes; the final inventory must contain every unique ID.
            val burst = (200 until 250).map { index ->
                insertPerf10Image(resolver, index).first.also(disposable::add)
            }
            val burstIds = burst.map(ContentUris::parseId).toSet()
            assertEquals(50, burstIds.size)
            compose.awaitThat("all 50 burst IDs published incrementally",
                timeoutMs = 30_000L) {
                val pub = vm.publishedInventory.value
                pub.incremental &&
                    pub.items.filter { !it.isVideo && it.id in burstIds }
                        .map { it.id }.toSet() == burstIds
            }
            Log.i("ATLAS_PERF10", "event=burst50 published=true count=50")

            // Deleted media is absent from generation queries; only an exact
            // item probe or the conservative full-scan fallback may remove it.
            val deletedId = ContentUris.parseId(scrolledUri)
            assertEquals(1, resolver.delete(scrolledUri, null, null))
            disposable.remove(scrolledUri)
            compose.awaitThat("deleted image removed from the inventory",
                timeoutMs = 12_000L) {
                vm.publishedInventory.value.items.none { it.id == deletedId && !it.isVideo }
            }

            // The new item and deletion must converge even when the owner
            // performs the resume check while no scan is active. The provider
            // may also have delivered a callback; either path is valid.
            val noObserverUri = insertPerf10Image(resolver, 301).first
            disposable += noObserverUri
            val noObserverId = ContentUris.parseId(noObserverUri)
            compose.awaitThat("new image appears before resumed check",
                timeoutMs = 12_000L) {
                vm.publishedInventory.value.items.any { it.id == noObserverId && !it.isVideo }
            }
            assertEquals(1, resolver.delete(noObserverUri, null, null))
            disposable.remove(noObserverUri)
            instrumentation.runOnMainSync { vm.refreshIfChanged() }
            compose.awaitThat("deleted image disappears after resumed freshness check",
                timeoutMs = 30_000L) {
                vm.publishedInventory.value.items.none { it.id == noObserverId && !it.isVideo }
            }

            // A provider callback overlapping a manual full scan must queue
            // a bounded authoritative follow-up (not be silently dropped).
            // Counted by finished scans: the follow-up finds nothing new and publishes nothing (#2280).
            val scanBefore = AtlasDiagnosticsRing.scans().lastOrNull()
            instrumentation.runOnMainSync {
                vm.refresh()
                // Issued on the main thread while the full scan owns busy;
                // a real MediaProvider collection notification has no row ID.
                resolver.notifyChange(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    null, ContentResolver.NOTIFY_UPDATE)
            }
            compose.awaitThat("observer callback during busy scan gets a follow-up",
                timeoutMs = 30_000L) {
                !vm.busy.value && AtlasDiagnosticsRing.scans()
                    .takeLastWhile { it !== scanBefore }.count { it.outcome == "SUCCESS" } >= 2
            }
            Log.i("ATLAS_PERF10", "event=busy_observer_followup published=true")
        } finally {
            resolver.unregisterContentObserver(trace)
            disposable.forEach { uri ->
                runCatching { resolver.delete(uri, null, null) }
            }
        }
    }

    private fun visibleTileIds(): List<Long> = compose.onAllNodes(mediaTags, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .sortedWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left }))
        .mapNotNull { it.config[SemanticsProperties.TestTag].removePrefix("atlas-timeline-media-").toLongOrNull() }
        .distinct()

    // Keep settling and shell I/O out of the five back-to-back latency samples.
    private fun checkSmallReads(vm: GalleryViewModel, resolver: ContentResolver, disposable: MutableList<Uri>) {
        val events = ConcurrentLinkedQueue<Pair<String, Long?>>()
        val stats = ThumbnailPipeline.stats
        gridReadProbe = { path, id, source ->
            events.add(path to id)
            if (source != null) events.add(source.name to id)
        }
        try {
            fun settle() {
                compose.waitForIdle()
                var count = events.size
                var last = SystemClock.uptimeMillis()
                compose.awaitThat("SMALL tile work quiet for 3 seconds", 60_000L) {
                    if (events.size != count) {
                        count = events.size
                        last = SystemClock.uptimeMillis()
                    }
                    SystemClock.uptimeMillis() - last >= 3_000L
                }
            }
            settle()
            val previous = ContentUris.parseId(disposable.last())
            // Both phases are measured before the first failure is thrown: one run tells all.
            val failures = mutableListOf<String>()
            fun expect(message: String, ok: Boolean) { if (!ok) failures += message }
            val newRed = 210 // Distinct from the five timed PNGs (red 0 through 4).
            for (phase in listOf("unchanged", "insert")) {
                val before = vm.publishedInventory.value
                val marker = "small_reads_start phase=$phase at=${SystemClock.elapsedRealtimeNanos()}"
                val disk = stats.diskHits.get()
                events.clear()
                val added = if (phase == "insert") {
                    val uri = insertPerf10Image(resolver, newRed) { Log.i("ATLAS_PERF10", marker) }.first
                    disposable += uri
                    ContentUris.parseId(uri)
                } else {
                    Log.i("ATLAS_PERF10", marker)
                    InstrumentationRegistry.getInstrumentation().runOnMainSync { vm.refresh() }
                    null
                }
                compose.awaitThat("SMALL $phase publication mounted", 12_000L) {
                    val pub = vm.publishedInventory.value
                    pub.epoch > before.epoch && compose.exists(hasTestTag("atlas-timeline-grid") and
                        SemanticsMatcher.expectValue(TimelineAnchorPublication, pub.epoch)) &&
                        (added == null || compose.exists(hasTestTag("atlas-timeline-media-$added")))
                }
                settle()
                val after = vm.publishedInventory.value
                val counts = events.groupingBy { it.first }.eachCount().withDefault { 0 }
                // CI prints ATLAS_PERF10 only. Carry the synthetic scan and provider
                // records into that stream. The marker excludes our PNG write.
                val log = testShell("logcat -d -v threadtime -s ATLAS_PERF10:I ATLAS_SCAN:I MediaProvider:V")
                assertTrue("missing logcat marker $marker", marker in log)
                val uid = Regex("Uid: *${android.os.Process.myUid()}\\b")
                val lines = log.substringAfter(marker).lineSequence().toList()
                val opens = lines.filter { "Open with lower FS" in it && uid.containsMatchIn(it) }
                lines.filter { "ATLAS_SCAN" in it || it in opens }.forEach { Log.i("ATLAS_PERF10", it) }
                Log.i("ATLAS_PERF10", "event=small_reads phase=$phase epoch=${after.epoch} " +
                    "incremental=${after.incremental} opens=${opens.size} " +
                    "prefetch_sharp=${counts.getValue("prefetch_sharp")} prefetch_micro=${counts.getValue("prefetch_micro")} " +
                    "neighbour_sharp=${counts.getValue("neighbour_sharp")} neighbour_micro=${counts.getValue("neighbour_micro")} " +
                    "visible=${counts.getValue("visible")} coil_memory=${counts.getValue(DataSource.MEMORY_CACHE.name)} " +
                    "coil_disk=${counts.getValue(DataSource.DISK.name)} micro_disk=${stats.diskHits.get() - disk}")
                val warmed = events.filter { (path, _) -> path.startsWith("prefetch_") || path.startsWith("neighbour_") }
                Log.i("ATLAS_PERF10", "event=small_reads_warmed phase=$phase tiles=$warmed " +
                    "on_screen=${visibleTileIds()}")
                if (added == null) {
                    // A delta appends its new rows and a full scan reads them newest first, so
                    // the raw lists may differ in order only (mergeGalleryMediaDelta).
                    val old = before.items.toSet()
                    val now = after.items.toSet()
                    expect("refresh changed the inventory: gone=${old - now}, new=${now - old}, " +
                        "sizes=${before.items.size}/${after.items.size}",
                        old == now && before.items.size == after.items.size)
                } else {
                    // The timed samples accept full-scan fallback. This separate
                    // measurement specifically needs the one-row delta path.
                    expect("missing changed=0 delta: ${lines.filter { "ATLAS_SCAN" in it }}",
                        lines.any { "ATLAS_SCAN" in it && "event=delta_published changed=0 " in it })
                    expect("the inserted tile did not load", ("visible" to added) in events)
                    for ((id, red) in listOf(added to newRed, previous to 4)) {
                        val pixels = compose.onNodeWithTag("atlas-timeline-media-$id").captureWhole().toPixelMap()
                        val center = pixels[pixels.width / 2, pixels.height / 2]
                        expect("wrong picture on tile $id: $center", abs(center.red * 255 - red) <= 3 &&
                            abs(center.green * 255 - 90) <= 3 && abs(center.blue * 255 - 150) <= 3)
                    }
                }
                val reread = events.filter { (path, id) -> path == DataSource.DISK.name && id != added }
                expect("unchanged sharp tiles read from disk on $phase: $reread", reread.isEmpty())
                // What is on screen, or was read before, stays in memory. The look-ahead may read a photo
                // beside the screen once: a row it had not reached, or the small copy of a tile that the
                // new photo pushed off the screen. The new photo is read for its tile and its small copy.
                val shown = visibleTileIds().toSet()
                val idOf = after.items.associate { it.name to it.id }
                val opened = opens.map { line -> line.substringAfterLast('/').substringBefore(". Uid") }
                    .groupingBy { idOf[it] ?: it }.eachCount()
                val beside = warmed.mapNotNull { it.second }.toSet() - shown
                val wrong = opened.filter { (id, times) -> if (id == added) times > 2 else id !in beside || times > 1 }
                expect("source opens on $phase that are not the new photo or one look-ahead: $wrong; all $opens; " +
                    "warmed $warmed; on screen $shown", wrong.isEmpty())
                if (added != null) expect("the new photo was not read: $opens", added in opened)
            }
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
        } finally {
            gridReadProbe = null
        }
    }
}

private fun ComposeTestRule.sortNewestTakenFirst() {
    // SORT-0 (#176): newest first is Date taken + Newest first. SORT-UI
    // #1797: the key comes from the dropdown, the direction from the line.
    tap(hasTestTag("atlas-photos-sort"))
    awaitThat("Date taken in the sort dropdown", timeoutMs = 10_000L) {
        exists(hasTestTag("atlas-media-sort-date_created"))
    }
    tap(hasTestTag("atlas-media-sort-date_created"))
    awaitThat("sort dropdown closed", timeoutMs = 10_000L) {
        !exists(hasTestTag("atlas-photos-sort-menu"))
    }
    if (exists(hasTestTag("atlas-photos-sort-direction") and
            hasContentDescription("Oldest first", substring = true))) {
        tap(hasTestTag("atlas-photos-sort-direction"))
    }
    awaitThat("order line reads Newest first", timeoutMs = 10_000L) {
        exists(hasTestTag("atlas-photos-sort-direction") and
            hasContentDescription("Newest first", substring = true))
    }
}

/** Where the day rows are, in pixels: the header's height, the first heading's top and the scroll. */
private data class TopOfRows(val headerHeight: Float, val firstHeadingTop: Float, val scroll: Float)

private fun ComposeTestRule.topOfRows(): TopOfRows {
    val rows = onNodeWithTag("atlas-ratio-gallery").fetchSemanticsNode()
    return TopOfRows(
        onNodeWithTag("atlas-scrolling-header", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.height,
        // A row that is only prefetched is in the tree too, at the list's corner.
        onAllNodesWithTag("atlas-day-heading", useUnmergedTree = true).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced }.minOf { it.boundsInRoot.top },
        rows.config[SemanticsProperties.VerticalScrollAxisRange].value())
}

private fun observerFixtures() = SyntheticHeaderFixtures(
    sizes = List(240) { 48 to 48 },
    nameOf = { step, taken -> datedPngName(taken, "PERF10_BASE_$step") }
)

/** A tiny invented PNG. Timing starts AFTER IS_PENDING becomes visible. */
internal fun insertPerf10Image(
    resolver: ContentResolver, index: Int, beforePublish: () -> Unit = {}
): Pair<Uri, Long> {
    val taken = System.currentTimeMillis() + index * 1_000L
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME,
            datedPngName(taken, "PERF10_SYNTH_${SystemClock.elapsedRealtimeNanos()}_$index"))
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ATLAS-PERF10-Disposable/")
        put(MediaStore.Images.Media.DATE_TAKEN, taken)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = requireNotNull(resolver.insert(
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
    try {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(index % 255, 90, 150))
            requireNotNull(resolver.openOutputStream(uri)).use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            }
        } finally {
            bitmap.recycle()
        }
        beforePublish()
        assertEquals(1, resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null))
        return uri to SystemClock.elapsedRealtimeNanos()
    } catch (error: Throwable) {
        runCatching { resolver.delete(uri, null, null) }
        throw error
    }
}

/**
 * PERF-10 (#139) insert-to-rendered target on the Pictures stop users open by
 * default since #1439: MEDIUM real-shape day rows. Five invented PNGs, each
 * timed from IS_PENDING=0 until its ratio tile is in the composed gallery.
 */
@RunWith(AndroidJUnit4::class)
class GalleryMediaStoreObserverDefaultStopJourneyTest {
    private val emulatorOnly = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue("PERF-10 writes disposable synthetic media only on API35 emulators",
                    Build.VERSION.SDK_INT == 35 &&
                        (Build.HARDWARE.contains("ranchu", true) ||
                            Build.HARDWARE.contains("goldfish", true)) &&
                        (Build.FINGERPRINT.contains("generic", true) ||
                            Build.PRODUCT.contains("sdk", true)))
                base.evaluate()
            }
        }
    }
    private val fixtures = observerFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(emulatorOnly)
        .around(S24DisplayRule()).around(PicturesTestStopRule("MEDIUM")).around(fixtures).around(compose)

    @Test fun realInsertP50OnDefaultMediumRows() {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        val disposable = mutableListOf<Uri>()
        try {
            compose.awaitThat("the 240 synthetic images published with full gallery access", timeoutMs = 90_000L) {
                val publication = vm.publishedInventory.value
                !vm.busy.value && !publication.fromCache &&
                    publication.observedGrant?.images == true &&
                    publication.observedGrant?.videos == true &&
                    publication.items.count { "_PERF10_BASE_" in it.name } >= 240
            }
            compose.sortNewestTakenFirst()
            compose.awaitThat("MEDIUM real-shape rows", timeoutMs = 20_000L) {
                compose.onAllNodesWithTag("atlas-ratio-gallery").fetchSemanticsNodes().any {
                    it.config.getOrElseNullable(SemanticsProperties.StateDescription) { null } ==
                        "Medium rows, real shape"
                }
            }
            compose.onNodeWithTag("atlas-ratio-gallery").performScrollToIndex(0)
            compose.waitForIdle()
            val top = compose.topOfRows()
            Log.i("ATLAS_PERF10", "event=top_before stop=MEDIUM $top")
            assertEquals("the rows are at their very top: $top", 0f, top.scroll, 0f)
            val samples = ArrayList<Long>()
            repeat(5) { index ->
                val (uri, writtenAt) = insertPerf10Image(resolver, index)
                disposable += uri
                val id = ContentUris.parseId(uri)
                compose.awaitThat("insert $index is in inventory and rendered in MEDIUM rows",
                    timeoutMs = 12_000L) {
                    vm.publishedInventory.value.items.any { it.id == id && !it.isVideo } &&
                        compose.exists(hasTestTag("atlas-ratio-media-$id-photo"))
                }
                samples += TimeUnit.NANOSECONDS.toMillis(SystemClock.elapsedRealtimeNanos() - writtenAt)
                // #1681: at the top the page stays at the top: the large header open, the first heading under it.
                compose.waitForIdle()
                val after = compose.topOfRows()
                Log.i("ATLAS_PERF10", "event=top_after stop=MEDIUM insert=$index $after")
                assertEquals("a new photo moved the page (insert $index)", top, after)
            }
            val medianMs = samples.sorted()[samples.size / 2]
            Log.i("ATLAS_PERF10", "event=insert_to_rendered stop=MEDIUM samples_ms=$samples p50_ms=$medianMs")
            assertTrue("API35 MEDIUM insert-to-rendered p50=$medianMs ms, samples=$samples; target <=1000 ms",
                medianMs <= 1_000L)
        } finally {
            disposable.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
        }
    }
}
