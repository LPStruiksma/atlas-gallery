package nl.atlas.gallery

import android.Manifest
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureaiedit.settings.ProviderProfile
import nl.atlas.gallery.featureaiedit.settings.ProviderRegistry
import nl.atlas.gallery.featureaiedit.settings.ProviderSettingsStore
import nl.atlas.gallery.perf.threadAllocatedBytes
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PERF-MAIN-1 (#1225): finding one photo by its address in the library no longer builds an address
 * per photo. Every answer must be the one of the old expression, written out here. Invented rows only.
 */
class MembershipLookupPerfTest {
    private val images = "content://media/external_primary/images/media/"
    private val videos = "content://media/external_primary/video/media/"

    private fun row(id: Long, uri: String = images + id, video: Boolean = false, volume: String = "external_primary") =
        MediaRecord(id = id, uri = uri, name = "synthetic-$id", relativePath = "DCIM/Synthetic/", sizeBytes = 1_000L,
            takenAtMillis = id * 1_000L, isVideo = video, volumeName = volume)

    @Test fun everyAnswerIsTheOneOfTheOldExpression() {
        val rows = listOf(
            row(1), row(12), row(112), row(0), row(Long.MAX_VALUE),
            row(12, videos + 12, video = true), // the same number in the other table
            row(12, "content://media/sd_card/images/media/12", volume = "sd_card"),
            row(12), row(12, video = true), // the same address twice, once as a video
            // Addresses a record keeps whole, because they do not end in its own number.
            row(7, images + "007"), row(7, images + "8"), row(-3, images + "-3"), row(5, "content://other/item"),
            row(6, "6"), row(9, images), row(4, images + "4?x=4"), row(3, ""),
            row(99, images + 1), row(8, "content://Aa/8"), row(8, "content://BB/8", video = true),
            row(1, "AaAa"), row(2, "BBBB")
        )
        val asked = rows.map { it.uri } + listOf(images + "2", images + "012", images + "+12", images + "12/", images + "1 ",
            videos + "1", "12", "/12", "x$images" + "12", images.dropLast(1) + "12", images + "9223372036854775808",
            images + "99999999999999999999", "content://media/usb/images/media/12", "nothing", "AaBB", images + "১২")
        for (list in listOf(rows, rows.reversed(), emptyList())) {
            val index = MediaMembershipIndex(list)
            for (uri in asked) {
                assertSame(uri, list.firstWithUri(uri), index.firstWithUri(uri))
                assertSame(uri, list.firstWithUri(uri) { !it.isVideo }, index.firstWithUri(uri, stillOnly = true))
                assertEquals(uri, list.holdsUri(uri), index.holdsUri(uri))
                assertSame(uri, list.firstOrNull { it.uri == uri }, list.firstWithUri(uri))
                assertSame(uri, list.firstOrNull { it.uri == uri && !it.isVideo }, list.firstWithUri(uri) { !it.isVideo })
                assertEquals(uri, list.any { it.uri == uri }, list.holdsUri(uri))
                assertEquals(uri, list.any { it.uri == uri && it.volumeName == "sd_card" },
                    list.holdsUri(uri) { it.volumeName == "sd_card" })
                assertEquals(uri, list.indexOfFirst { it.uri == uri }, list.indexOfUri(uri))
            }
        }
    }

    @Test fun hashesMatchWholeAddressesAtEveryDecimalLength() {
        var n = 1L
        repeat(19) {
            for (id in listOf(n - 1, n, n + 1, Long.MAX_VALUE / n)) {
                val record = row(id)
                assertEquals(record.uri.hashCode(), record.uriHashCodeWithoutAllocation())
            }
            if (it < 18) n *= 10
        }
    }

    @Test fun firstUseAndRefreshReadRowsOnlyOnWorkerAndRejectLateResults() = runBlocking {
        val caller = Thread.currentThread()
        val rows = listOf(row(1), row(2))
        class Source : AbstractList<MediaRecord>() {
            var reads = 0
            override val size get() = rows.size
            override fun get(index: Int): MediaRecord {
                check(Thread.currentThread() !== caller)
                reads++
                return rows[index]
            }
        }
        val original = Source()
        val replacement = Source()
        assertEquals(1, membershipSources(original, original).size)
        assertEquals(2, membershipSources(replacement, original).size)
        assertSame(replacement, membershipSources(replacement, null).single())
        val release = CompletableDeferred<Unit>()
        val late = async { buildMediaMembership(original).also { release.await() } }
        val fresh = buildMediaMembership(replacement)
        release.complete(Unit)
        val old = late.await()
        assertSame(null, old.currentOrNull(replacement))
        assertSame(null, fresh.currentOrNull(original))
        assertSame(fresh, fresh.currentOrNull(replacement))
        repeat(10_000) {
            assertSame(rows.last(), fresh.firstWithUri(images + 2, stillOnly = true))
            assertTrue(!fresh.holdsUri(videos + 2))
        }
        assertEquals(2, original.reads)
        assertEquals(2, replacement.reads)
    }

    @Test fun aLibraryOf250kIsReadWithoutAStringPerPhoto() {
        val library = (1L..250_000L).map { row(it) }
        fun report(label: String, batch: Int = 1, operation: () -> Unit): Long {
            fun sample(): Pair<Long, Long> {
                val a0 = threadAllocatedBytes()
                val t = System.nanoTime()
                repeat(batch) { operation() }
                val ns = System.nanoTime() - t
                val a1 = threadAllocatedBytes()
                return ns / batch to (if (a0 != null && a1 != null) (a1 - a0) / batch else -1L)
            }
            repeat(5) { sample() }
            val runs = List(RUNS) { sample() }
            val ns = runs.map { it.first }.sorted()[RUNS / 2]
            val bytes = runs.map { it.second }.sorted()[RUNS / 2]
            println("PERF-MAIN-1 $label JVM n=$RUNS p50=$ns ns alloc=$bytes B")
            return bytes
        }
        for (size in listOf(1_000, 25_000, library.size)) {
            val rows = library.subList(0, size)
            var built: MediaMembershipIndex? = null
            report("$size build") { built = MediaMembershipIndex(rows) }
            val index = checkNotNull(built)
            println("PERF-MAIN-1 $size retained table: ${index.slotCount} record references")
            for ((name, uri, there) in listOf(Triple("last", images + size, true), Triple("absent", videos + 5, false))) {
                if (size == library.size) report("$size $name original") {
                    assertEquals(there, rows.any { it.uri == uri })
                }
                val scan = report("$size $name scan") { assertEquals(there, rows.holdsUri(uri)) }
                val lookup = report("$size $name indexed", 10_000) { assertEquals(there, index.holdsUri(uri)) }
                assertTrue("$name scan allocated $scan B", scan < 10_000)
                assertTrue("$name lookup allocated $lookup B", lookup < 1_000)
            }
        }
    }

    private companion object { const val RUNS = 9 }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class EditorMembershipRefreshJvmTest {
    private fun picture(id: Long) = ChangingPicture(id, "IMG_$id.png", "Pictures/Atlas/", 1_790_000_000_000L + id * 1_000L)
    private val library = ChangingMediaLibrary(List(20_000) { picture(it + 1L) })
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @Test fun aiEditStaysOpen() = checkRefresh("atlas-viewer-ai-edit", "atlas-ai-edit-screen")

    @Test fun swapPersonStaysOpen() = checkRefresh("atlas-viewer-swap-person", "swap-person-flow")

    private val unavailable = hasText("The selected photo is not currently accessible.")
    private val back = hasText("Back to gallery")

    private fun present(matcher: SemanticsMatcher) = compose.onAllNodes(matcher, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag))
        .fetchSemanticsNodes(atLeastOneRootRequired = false).any { it.boundsInRoot.height > 0f }

    private fun openEditor(action: String, screen: String) {
        val tiles = compose.onAllNodes(SemanticsMatcher("a grid photo") {
            it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }, useUnmergedTree = true)
        compose.waitUntil(90_000L) { tiles.fetchSemanticsNodes().isNotEmpty() }
        tiles[0].performTouchInput { click() }
        for (tag in listOf("atlas-viewer-more", action)) {
            compose.waitUntil(90_000L) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        }
        compose.waitUntil(90_000L) { shown(screen) }
        compose.waitForIdle()
    }

    @Test fun aiEditRestoresWithoutFlashingUnavailable() {
        // The prompt field needs a configured service. No credential or generation request.
        val preset = ProviderRegistry.GEMINI_PRESET
        ProviderSettingsStore(compose.activity.application).save(ProviderProfile("synthetic", preset.title,
            preset.baseUrl!!, preset.authType, preset.headerName, preset.kind))
        val screen = "atlas-ai-edit-screen"
        openEditor("atlas-viewer-ai-edit", screen)
        val prompt = "Brighten the sky"
        val field = hasTestTag("atlas-ai-edit-prompt")
        compose.waitUntil(90_000L) { present(field) }
        compose.onNode(field, useUnmergedTree = true).performTextReplacement(prompt)
        assertTrue(present(field and hasText(prompt)))
        checkRecreation(screen)
        assertTrue(present(field and hasText(prompt)))
    }

    @Test fun swapPersonRestoresWithoutFlashingUnavailable() {
        val screen = "swap-person-flow"
        openEditor("atlas-viewer-swap-person", screen)
        checkRecreation(screen)
    }

    private fun checkRecreation(screen: String) {
        compose.mainClock.autoAdvance = false
        try {
            repeat(3) { round ->
                compose.activityRule.scenario.recreate()
                val deadline = System.nanoTime() + 90_000_000_000L
                var frame = 0
                while (true) {
                    val where = "$screen recreation ${round + 1}, frame $frame"
                    assertTrue("Unavailable at $where", !present(unavailable))
                    assertTrue("Back to gallery at $where", !present(back))
                    if (shown(screen)) break
                    check(System.nanoTime() < deadline) { "Editor did not return at $where" }
                    compose.mainClock.advanceTimeByFrame()
                    shadowOf(Looper.getMainLooper()).idle()
                    frame++
                    Thread.sleep(2)
                }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun aiEditRejectsRemovedPhoto() = checkRemoval("atlas-viewer-ai-edit", "atlas-ai-edit-screen")

    @Test fun swapPersonRejectsRemovedPhoto() = checkRemoval("atlas-viewer-swap-person", "swap-person-flow")

    private fun checkRemoval(action: String, screen: String) {
        openEditor(action, screen)
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        library.pictures = listOf(picture(20_001L))
        compose.runOnUiThread { vm.refresh() }
        compose.waitUntil(90_000L) { present(unavailable) && present(back) && !shown(screen) }
    }

    @Test fun aiEditRejectsLostGrant() = checkLostGrant("atlas-viewer-ai-edit", "atlas-ai-edit-screen")

    @Test fun swapPersonRejectsLostGrant() = checkLostGrant("atlas-viewer-swap-person", "swap-person-flow")

    private fun checkLostGrant(action: String, screen: String) {
        openEditor(action, screen)
        shadowOf(compose.activity.application).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        compose.activityRule.scenario.recreate()
        compose.waitUntil(90_000L) { present(unavailable) && present(back) && !shown(screen) }
    }

    private fun checkRefresh(action: String, screen: String) {
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        openEditor(action, screen)
        compose.mainClock.autoAdvance = false
        try {
            repeat(3) { round ->
                val epoch = vm.publishedInventory.value.epoch
                library.pictures = listOf(picture(library.pictures.size + 1L)) + library.pictures
                compose.runOnUiThread { vm.refresh() }
                val deadline = System.nanoTime() + 90_000_000_000L
                while (vm.publishedInventory.value.epoch == epoch) {
                    check(System.nanoTime() < deadline) { "Library refresh timed out" }
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(1)
                }
                val until = System.nanoTime() + 1_500_000_000L
                var frame = 0
                while (System.nanoTime() < until) {
                    compose.mainClock.advanceTimeByFrame()
                    shadowOf(Looper.getMainLooper()).idle()
                    assertTrue("Missing $screen after arrival ${round + 1}, frame $frame", shown(screen))
                    frame++
                    Thread.sleep(2)
                }
                assertEquals(library.pictures.size, vm.publishedInventory.value.items.size)
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
