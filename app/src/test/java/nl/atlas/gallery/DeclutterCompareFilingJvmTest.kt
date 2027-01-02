package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.io.FileOutputStream
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurecuration.compare.CompareQualityHint
import nl.atlas.gallery.featurecuration.compare.CompareQualityAdvisor
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TIDY-1C (#944) on the JVM: compare from a similar-photo deck (selection,
 * shared zoom reset, no-suggestion fallback, Keep selected / Keep both through
 * the deck) and filing (pick a folder, then Move or Copy; More folders opens
 * the chooser; nothing files and nothing is kept implicitly). Also writes
 * light/dark, 100% and 200% text renders to app/build/outputs/roborazzi/.
 * Synthetic gradient files only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class DeclutterCompareFilingJvmTest {
    @get:Rule val compose = createComposeRule()

    private val folder = "Pictures/ATLAS-SYNTHETIC/"
    private val deck: List<MediaRecord> by lazy {
        val dir = File(System.getProperty("java.io.tmpdir"), "atlas-tidy1c").apply { mkdirs() }
        val hues = listOf(210f, 205f, 30f, 120f)
        hues.mapIndexed { index, hue ->
            val file = File(dir, "tidy1c-$index.png")
            val image = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            val paint = Paint().apply {
                shader = LinearGradient(0f, 0f, 400f, 300f,
                    android.graphics.Color.HSVToColor(floatArrayOf(hue, .55f, .9f)),
                    android.graphics.Color.HSVToColor(floatArrayOf((hue + 40f) % 360f, .7f, .35f)),
                    Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, 400f, 300f, paint)
            // A "subject" that shifts a little per burst frame, like a real similar group.
            canvas.drawCircle(150f + index * 18f, 150f, 60f, Paint().apply { color = android.graphics.Color.WHITE })
            FileOutputStream(file).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            MediaRecord(944L + index, Uri.fromFile(file).toString(), "ATLAS_SYNTHETIC_BURST_$index.png", folder,
                1_800_000L + index, 944L + index, false, modifiedAtSeconds = 1L,
                widthPixels = 400, heightPixels = 300)
        }
    }
    private val key = declutterScopeKey("photo-dna", "exact:synthetic", "current Photo DNA grant", "source-order")
    private val albums: List<AlbumSummary> by lazy {
        listOf("Family", "Travel", "Receipts", "Garden").mapIndexed { i, name ->
            AlbumSummary("Pictures/$name/", name, 10, 10, 0, deck[3 - i].uri, false, 100L - i,
                "external_primary", coverMedia = deck[3 - i])
        }
    }

    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)

    private fun show(
        keepStore: DeclutterKeepStore,
        compareSimilar: Boolean = true,
        advisor: CompareQualityAdvisor? = null,
        filing: DeclutterFilingHost? = null
    ) {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        key(dark, fontScale) {
                            if (advisor == null) DeclutterScreen(folder, deck, onExit = {}, onTrashRequest = {},
                                scopeKey = key, keepStore = keepStore, compareSimilar = compareSimilar,
                                filing = filing)
                            else DeclutterScreen(folder, deck, onExit = {}, onTrashRequest = {},
                                scopeKey = key, keepStore = keepStore, compareSimilar = compareSimilar,
                                compareAdvisor = advisor, filing = filing)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        file.delete()
        compose.onRoot().captureRoboImage(file.path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.length() > 0)
    }

    private fun kept(store: DeclutterKeepStore) = store.load(key)

    @Test fun keepSelectedKeepsOnlyTheTappedPhotoAndSetsAsideTheOther() {
        val store = InMemoryDeclutterKeepStore()
        show(store)
        compose.onNodeWithTag("atlas-declutter-compare-open").performClick()
        compose.onNodeWithTag("atlas-declutter-compare-pane-1").assertExists()
        compose.onNodeWithTag("atlas-declutter-compare-pane-2").assertExists()
        // No calibrated score ships: the explicit no-suggestion state, no badge.
        // The advisor's exact reason is shown, not a generic label.
        compose.onNodeWithTag("atlas-declutter-compare-no-suggestion")
            .assertTextContains("No suggestion (quality score not calibrated)", substring = true)
        compose.onNodeWithTag("atlas-declutter-compare-suggested-badge").assertDoesNotExist()
        compose.onNodeWithTag("atlas-declutter-compare-keep-selected").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("atlas-declutter-compare-pane-2").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("atlas-declutter-compare-outcome").performScrollTo()
            .assertTextContains("Keeps 1, sets aside 1", substring = true)
        compose.onNodeWithTag("atlas-declutter-compare-keep-selected").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("atlas-declutter-compare").assertDoesNotExist()
        compose.onNodeWithTag("atlas-declutter-progress").assertTextContains("Reviewed 2 of 4")
        compose.onNodeWithTag("atlas-declutter-review").assertTextContains("Review set aside (1)")
        assertEquals(setOf(declutterKeepIdentity(deck[1])), kept(store))
        // Undo returns the kept card to review and removes its saved Keep.
        compose.onNodeWithTag("atlas-declutter-undo").performClick()
        assertEquals(emptySet<String>(), kept(store))
    }

    @Test fun keepBothKeepsEveryComparedPhotoAndCancelDecidesNothing() {
        val store = InMemoryDeclutterKeepStore()
        show(store)
        compose.onNodeWithTag("atlas-declutter-compare-open").performClick()
        compose.onNodeWithTag("atlas-declutter-compare-cancel").performScrollTo().performClick()
        compose.onNodeWithTag("atlas-declutter-progress").assertTextContains("Reviewed 0 of 4")
        assertEquals(emptySet<String>(), kept(store))
        compose.onNodeWithTag("atlas-declutter-compare-open").performClick()
        compose.onNodeWithTag("atlas-declutter-compare-add").performScrollTo().performClick()
        compose.onNodeWithTag("atlas-declutter-compare-pane-3").assertExists()
        compose.onNodeWithTag("atlas-declutter-compare-keep-all").performScrollTo()
            .assertTextContains("Keep all 3").performClick()
        compose.onNodeWithTag("atlas-declutter-progress").assertTextContains("Reviewed 3 of 4")
        assertEquals(deck.take(3).map(::declutterKeepIdentity).toSet(), kept(store))
        // One card left: no compare offered with nothing to compare it with.
        compose.onNodeWithTag("atlas-declutter-compare-open").assertDoesNotExist()
    }

    @Test fun zoomIsSharedAndResetReturnsToTheWholePhotos() {
        show(InMemoryDeclutterKeepStore())
        compose.onNodeWithTag("atlas-declutter-compare-open").performClick()
        compose.onNodeWithTag("atlas-declutter-compare-reset").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("atlas-declutter-compare-pane-1").performTouchInput { doubleClick() }
        compose.onNodeWithTag("atlas-declutter-compare-reset").performScrollTo().assertIsEnabled()
        // Flip keeps the same zoom; Next walks the compared photos in order.
        compose.onNodeWithTag("atlas-declutter-compare-flip-mode").performScrollTo().performClick()
        compose.onNodeWithTag("atlas-declutter-compare-flip").performScrollTo()
            .assertTextContains("Next, 1 of 2").performClick()
        compose.onNodeWithTag("atlas-declutter-compare-flip").assertTextContains("Next, 2 of 2")
        compose.onNodeWithTag("atlas-declutter-compare-pane-2").assertExists()
        compose.onNodeWithTag("atlas-declutter-compare-pane-1").assertDoesNotExist()
        compose.onNodeWithTag("atlas-declutter-compare-reset").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("atlas-declutter-compare-reset").assertIsNotEnabled()
        // Nothing was decided by zooming or flipping.
        compose.onNodeWithTag("atlas-declutter-compare-cancel").performScrollTo().performClick()
        compose.onNodeWithTag("atlas-declutter-progress").assertTextContains("Reviewed 0 of 4")
    }

    @Test fun suggestionAppearsOnlyFromACalibratedAdvisorAndNeverPreselects() {
        show(InMemoryDeclutterKeepStore(), advisor = { uris -> CompareQualityHint.Suggest(uris[1], "sharper") })
        compose.onNodeWithTag("atlas-declutter-compare-open").performClick()
        compose.onNodeWithTag("atlas-declutter-compare-suggestion").assertTextContains("Suggested: photo 2, sharper")
        compose.onNodeWithTag("atlas-declutter-compare-suggested-badge", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("atlas-declutter-compare-keep-selected").performScrollTo().assertIsNotEnabled()
    }

    @Test fun compareIsOfferedOnlyForASimilarPhotoSource() {
        show(InMemoryDeclutterKeepStore(), compareSimilar = false)
        compose.onNodeWithTag("atlas-declutter-card").assertExists()
        compose.onNodeWithTag("atlas-declutter-compare-open").assertDoesNotExist()
    }

    private class FakeFiling {
        var picked by mutableStateOf<AlbumTransferTarget?>(null)
        var moreOpened = 0
        val filed = mutableListOf<Triple<String, AlbumTransferMode, String>>()
        fun host(albums: List<AlbumSummary>?) = DeclutterFilingHost(
            recentFor = { albums }, picked = picked, busy = false, messageFor = { null },
            onMoreFolders = { moreOpened++ }, onPickedShown = { picked = null },
            onFile = { media, mode, target -> filed += Triple(media.uri, mode, target.relativePath) })
    }

    @Test fun filingNeedsAFolderAndAnExplicitMoveOrCopyAndNeverDecidesTheCard() {
        val store = InMemoryDeclutterKeepStore()
        val fake = FakeFiling()
        var host by mutableStateOf(fake.host(albums))
        compose.setContent {
            AtlasGalleryTheme(dark = false) {
                DeclutterScreen(folder, deck, onExit = {}, onTrashRequest = {}, scopeKey = key,
                    keepStore = store, compareSimilar = true, filing = host)
            }
        }
        compose.onNodeWithTag("atlas-declutter-file-open").performClick()
        compose.onNodeWithTag("atlas-declutter-filing").assertExists()
        assertEquals(4, compose.onAllNodesWithTag("atlas-declutter-filing-folder").fetchSemanticsNodes().size)
        compose.onNodeWithTag("atlas-declutter-filing-move").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("atlas-declutter-filing-copy").performScrollTo().assertIsNotEnabled()
        // More folders only opens the chooser.
        compose.onNodeWithTag("atlas-declutter-filing-more").performScrollTo().performClick()
        assertEquals(1, fake.moreOpened)
        assertEquals(emptyList<Any>(), fake.filed)
        // Choosing a folder still files nothing; Copy does.
        compose.onAllNodesWithTag("atlas-declutter-filing-folder")[1].performClick()
        assertEquals(emptyList<Any>(), fake.filed)
        compose.onNodeWithTag("atlas-declutter-filing-copy").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf(Triple(deck[0].uri, AlbumTransferMode.COPY, "Pictures/Travel/")), fake.filed)
        // A folder from the chooser becomes the choice; Move files there.
        fake.picked = AlbumTransferTarget("external_primary", "Pictures/New one/", "New one")
        host = fake.host(albums)
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-declutter-filing-chosen").performScrollTo().assertTextContains("Chosen: New one")
        compose.onNodeWithTag("atlas-declutter-filing-move").performScrollTo().performClick()
        assertEquals(Triple(deck[0].uri, AlbumTransferMode.MOVE, "Pictures/New one/"), fake.filed.last())
        // The card is still undecided and nothing was kept or staged.
        compose.onNodeWithTag("atlas-declutter-filing-close").performClick()
        compose.onNodeWithTag("atlas-declutter-progress").assertTextContains("Reviewed 0 of 4")
        compose.onNodeWithTag("atlas-declutter-review").assertTextContains("Review set aside (0)")
        assertEquals(emptySet<String>(), kept(store))
    }

    @Test fun aRecreatedFlowKeepsThePendingMoveAndTheDeckMoves() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val retained = DeclutterFilingRetention()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val store = nl.atlas.gallery.featureorganization.InMemoryRecentFolderStore()
        val plan = nl.atlas.gallery.featureorganization.planAlbumTransfer(AlbumTransferMode.MOVE,
            AlbumTransferTarget("external", "Pictures/Travel/", "Travel"), listOf(deck[0]), emptySet())
        retained.pendingMove = plan
        retained.busy = true
        retained.filedMoves = mapOf(deck[1].uri to DeclutterFiledLocation("Pictures/Family/", deck[1].name))
        // The Activity is recreated: a new flow over the same retained state.
        val recreated = DeclutterFilingFlow(context, scope, store, retained)
        assertEquals(plan, recreated.pendingMove)
        assertTrue(recreated.busy)
        assertEquals("Pictures/Family/", deck[1].atFiledLocation(recreated.filedMoves).relativePath)
        // Android's answer is a cancel: nothing moves, busy clears, the reason is said.
        recreated.onMoveConsent(android.app.Activity.RESULT_CANCELED, deckOpen = true)
        assertEquals(null, retained.pendingMove)
        assertEquals(false, recreated.busy)
        assertEquals("Move cancelled. Your photo is still in the same folder.", recreated.message)
    }

    @Test fun rendersCompareAndFilingInBothThemesAtNormalAndLargeText() {
        val fake = FakeFiling()
        show(InMemoryDeclutterKeepStore(), filing = fake.host(albums))
        for (scale in listOf(1f, 2f)) for (isDark in listOf(false, true)) {
            // A new theme or text size rebuilds the deck from its first card.
            compose.runOnIdle { dark = isDark; fontScale = scale }
            compose.waitForIdle()
            val suffix = "${if (isDark) "dark" else "light"}-${scale.toInt()}x"
            capture("tidy1c-deck-$suffix")
            compose.onNodeWithTag("atlas-declutter-compare-open").performClick()
            compose.onNodeWithTag("atlas-declutter-compare-pane-1").performClick()
            compose.mainClock.advanceTimeBy(500)
            capture("tidy1c-compare-$suffix")
            compose.onNodeWithTag("atlas-declutter-compare-flip-mode").performScrollTo().performClick()
            capture("tidy1c-compare-flip-$suffix")
            compose.onNodeWithTag("atlas-declutter-compare-cancel").performScrollTo().performClick()
            compose.onNodeWithTag("atlas-declutter-file-open").performClick()
            compose.onAllNodesWithTag("atlas-declutter-filing-folder")[1].performScrollTo().performClick()
            capture("tidy1c-filing-$suffix")
            compose.onNodeWithTag("atlas-declutter-filing-close").performScrollTo().performClick()
        }
    }
}
