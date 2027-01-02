package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #1227 in the real MainActivity: the cover large on the page of a folder, a chosen cover that stays,
 * one menu for the page and the card, folders put in order by their handle, and hiding one with the way back.
 * Drawn landscapes only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class AlbumsInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(FOLDERS.flatMapIndexed { at, (name, photos) ->
        List(photos) { n -> picture(name, at * 20 + n) }
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    // ---- A chosen cover --------------------------------------------------------

    @Test fun aChosenCoverStaysAfterANewPhotoAndANewStart() {
        openFolder("Harbour")
        assertEquals("the newest photo, as on its card", "1", heroOpens())
        app.tap("atlas-album-hero-cover")
        app.waitFor("the photos to choose from") { app.exists("atlas-cover-choice") }
        compose.onAllNodes(hasTestTag("atlas-cover-choice"))[3].performClick()
        app.waitFor("the page again") { app.exists("atlas-album-hero") }
        val chosen = heroOpens()
        assertFalse("another photo", chosen == "1")

        library.add(picture("Harbour", 0).copy(name = "new.png", takenAtMillis = NOW + DAY))
        app.waitFor("the new photo") { app.photos().firstOrNull() == library.ids.last() }
        assertEquals("a new photo is no new cover", chosen, heroOpens())

        app.recreate()
        app.waitFor("the page after a new start") { app.exists("atlas-album-hero") }
        assertEquals(chosen, heroOpens())

        // The photo is gone: the folder has its newest one again, never an empty place.
        library.change(chosen.toLong()) { null }
        app.waitFor("without that photo") { chosen.toLong() !in app.photos() }
        assertEquals(library.ids.last().toString(), heroOpens())
    }

    @Test fun aFolderWithTwoPhotosHasNoLargeOne() {
        openFolder("Kitchen")
        app.awaitPhotos("both photos", listOf(61, 62))
        assertFalse(app.exists("atlas-album-hero"))
    }

    // ---- One menu --------------------------------------------------------------

    @Test fun theCardOffersWhatThePageOffers() {
        albums()
        app.hold(card("Harbour"))
        app.waitFor("the sheet of the card") { app.exists("atlas-folder-hide") }
        val onTheCard = offered()
        closeSheet()
        openFolder("Harbour")
        app.tap("atlas-header-more")
        app.waitFor("the menu of the page") { app.exists("atlas-folder-hide") }
        assertEquals(listOf("atlas-folder-rename", "atlas-cover-picker-open", "atlas-folder-hide",
            "atlas-album-pin-shortcut", "atlas-folder-delete"), onTheCard)
        // The page has the photos, so it can select and declutter them; the rest is the same, in the same order.
        assertEquals(onTheCard, offered() - setOf("atlas-folder-select", "atlas-open-declutter"))
        assertEquals("Select comes first", "atlas-folder-select", offered().first())
    }

    @Test fun selectOnThePageStartsASelection() {
        openFolder("Harbour")
        val places = app.places()
        app.tap("atlas-header-more")
        app.tap("atlas-folder-select")
        app.awaitSelection("Select items")
        assertEquals("no photo moves for the selection bar", places, app.places())
        assertFalse("the large photo does nothing now",
            SemanticsActions.OnClick in app.node("atlas-album-hero").fetchSemanticsNode().config)
        assertFalse("nor can it be changed", app.exists("atlas-album-hero-cover"))
        app.back()
        app.waitFor("the page again") { app.exists("atlas-album-hero") }
    }

    // ---- Hiding ----------------------------------------------------------------

    @Test fun aFolderHiddenFromItsPageComesBackWithUndoOrFromHidden() {
        openFolder("Hills")
        app.tap("atlas-header-more")
        app.tap("atlas-folder-hide")
        app.waitFor("Albums without it") { app.exists("atlas-album-grid") && names() == listOf("Harbour", "Market", "Kitchen") }
        compose.onNode(hasTestTag("atlas-selection-result-text") and hasText("Hills is hidden")).assertExists()
        app.tap("atlas-folder-hide-undo")
        app.waitFor("it is back") { "Hills" in names() }

        app.hold(card("Hills"))
        app.tap("atlas-folder-hide")
        app.waitFor("Albums without it") { "Hills" !in names() }
        app.node("atlas-header-back").performClick()
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
        openHidden()
        app.waitFor("its row") { app.exists("atlas-hidden-album") }
        compose.onNode(hasTestTag("atlas-hidden-album-show") and hasContentDescription("Show Hills again")).performClick()
        app.waitFor("no row is left") { !app.exists("atlas-hidden-album") }
        app.tap("atlas-hide-albums-open")
        app.waitFor("the page that hides several") { app.exists("atlas-hide-albums-grid") }
        app.back()
        app.waitFor("Hidden") { app.exists("atlas-hide-albums-open") }
        albums()
        app.waitFor("it is back") { "Hills" in names() }
    }

    @Test fun withEveryAlbumHiddenThePageSaysSoAndLeadsToHidden() {
        albums()
        for (name in listOf("Harbour", "Hills", "Market", "Kitchen")) {
            app.hold(card(name))
            app.tap("atlas-folder-hide")
            app.waitFor("$name is gone") { name !in names() }
        }
        app.waitFor("it says so") { app.exists(hasText("Every folder is hidden")) }
        // #2401: your own albums and Unsorted need no folder.
        app.waitFor("Unsorted stays") {
            app.exists(hasTestTag("atlas-albums-unsorted") and hasContentDescription("0 photos not in any album", substring = true)) ||
                app.exists(hasTestTag("atlas-albums-unsorted") and hasText("0 photos not in any album", substring = true))
        }
        assertTrue("and a new album can be made", app.exists("atlas-albums-section-albums"))
        frame("albums-1227-all-hidden")
        compose.onNode(hasText("Hidden") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).performClick()
        app.waitFor("three rows, the rest on the page of Hide albums") {
            compose.onAllNodes(hasTestTag("atlas-hidden-album")).fetchSemanticsNodes().size == 3
        }
        compose.onNode(hasTestTag("atlas-hide-albums-open") and hasText("4")).assertExists()
        frame("albums-1227-hidden")
    }

    // ---- Order -----------------------------------------------------------------

    @Test fun foldersAreReorderedByTheirHandle() {
        albums()
        assertEquals(listOf("Harbour", "Hills", "Market", "Kitchen"), names())
        app.tap("atlas-header-more")
        app.tap("atlas-albums-menu-reorder")
        app.waitFor("the rows") { app.exists("atlas-reorder-row") }
        compose.onNode(hasTestTag("atlas-reorder-handle") and hasContentDescription("Move Kitchen"))
            .fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Move up" }
            .let { moveUp -> compose.runOnIdle { moveUp.action() } }
        app.tap("atlas-reorder-done")
        app.waitFor("its new place") { names() == listOf("Harbour", "Hills", "Kitchen", "Market") }
        app.recreate()
        app.waitFor("and it stays") { names() == listOf("Harbour", "Hills", "Kitchen", "Market") }
    }

    @Test fun aFolderGoesWithItsHandle() {
        albums()
        app.tap("atlas-header-more")
        app.tap("atlas-albums-menu-reorder")
        app.waitFor("the rows") { app.exists("atlas-reorder-row") }
        val rows = compose.onAllNodes(hasTestTag("atlas-reorder-row")).fetchSemanticsNodes().map { it.positionInRoot.y }
        compose.onNode(hasTestTag("atlas-reorder-handle") and hasContentDescription("Move Harbour")).performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, (rows[2] - rows[0]) * 1.1f / 20), 16L) }
            up()
        }
        app.tap("atlas-reorder-done")
        app.waitFor("under the other two") { names() == listOf("Hills", "Market", "Harbour", "Kitchen") }
    }

    // ---- An album made in Atlas ------------------------------------------------

    @Test fun anAlbumMadeInAtlasHasItsMenuOnTheCardToo() {
        val model = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        app.waitFor("a scanned library") { model.publishedInventory.value.scanBoundGrant != null }
        val photos = model.publishedInventory.value.items.take(5)
        runBlocking { model.collections.edit { it.add(it.createList("Weekend", 1L).id, photos, 2L) } }
        albums()
        app.waitFor("its card") { app.exists("atlas-list-album-card") }
        app.hold(app.node("atlas-list-album-card"))
        app.waitFor("its sheet") { app.exists("atlas-list-album-delete") }
        app.node("atlas-list-album-rename").performClick()
        app.waitFor("the field for its name") { app.exists(hasText("Rename album")) }
        assertFalse("the sheet made way", app.exists("atlas-list-album-delete"))
        compose.onNode(hasSetTextAction()).performTextReplacement("Long weekend")
        compose.onNode(hasText("Save") and hasClickAction()).performClick()
        app.waitFor("its new name") { app.exists(hasTestTag("atlas-list-album-card") and hasContentDescription("Long weekend", substring = true)) }
        app.node("atlas-list-album-card").performSemanticsAction(SemanticsActions.OnClick)
        app.waitFor("its page, with the large photo") { app.exists("atlas-album-hero") }
        assertFalse("an album made in Atlas shows its newest photo", app.exists("atlas-album-hero-cover"))
        app.tap("atlas-header-more")
        app.waitFor("the same menu") { app.exists("atlas-list-album-rename") && app.exists("atlas-list-album-delete") }
        app.tap("atlas-list-album-select")
        app.awaitSelection("Select items")
    }

    // ---- Pictures for the reviewer ---------------------------------------------

    @Test fun picturesLight() = pictures("light", "+notnight", 1f)
    @Test fun picturesDark() = pictures("dark", "+night", 1f)
    @Test fun picturesAt200Percent() = pictures("font200", "+notnight", 2f)

    private fun pictures(look: String, night: String, font: Float) {
        app.recreate {
            RuntimeEnvironment.setQualifiers(night)
            RuntimeEnvironment.setFontScale(font)
        }
        albums()
        frame("albums-1227-overview-$look")
        app.tap("atlas-header-more")
        frame("albums-1227-menu-$look")
        app.tap("atlas-albums-menu-reorder")
        app.waitFor("the rows") { app.exists("atlas-reorder-row") }
        frame("albums-1227-reorder-$look")
        app.tap("atlas-reorder-done")
        albums()
        // At 200 % the middle of the first card lies under the navigation pill.
        app.node("atlas-album-grid")
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000f) }
        albums()
        app.hold(card("Harbour"))
        app.waitFor("the sheet of the card") { app.exists("atlas-folder-hide") }
        frame("albums-1227-card-$look")
        closeSheet()
        openFolder("Harbour")
        frame("albums-1227-folder-$look")
        app.tap("atlas-header-more")
        frame("albums-1227-folder-menu-$look")
        app.tap("atlas-folder-select")
        app.awaitSelection("Select items")
        frame("albums-1227-selecting-$look")
    }

    // ---- Steps -----------------------------------------------------------------

    private fun albums() {
        if (!app.exists("atlas-album-grid")) app.openCollection("albums", "atlas-album-grid")
        // With large text they start below the first screen, where the grid has no card for them yet.
        app.waitFor("the folders") {
            names().isNotEmpty() || runCatching {
                app.node("atlas-album-grid").performScrollToNode(hasTestTag("atlas-album-card"))
            }.isSuccess && names().isNotEmpty()
        }
        app.awaitStill("atlas-album-card".takeIf { names().size == 1 } ?: "atlas-album-grid")
    }

    private fun openFolder(name: String) {
        albums()
        card(name).performSemanticsAction(SemanticsActions.OnClick)
        app.waitFor("the page of $name") { app.exists(hasTestTag("atlas-header-title") and hasText(name)) && app.photos().isNotEmpty() }
        app.awaitPhotos("its photos stand still", app.photos())
    }

    private fun openHidden() {
        val row = hasTestTag("atlas-albums-hidden-row")
        app.node("atlas-collections-list").performScrollToNode(row)
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 3_000f) }
        compose.onNode(row).performClick()
    }

    private fun card(name: String) = compose.onNode(hasTestTag("atlas-album-card") and hasText(name, substring = true))

    private fun names(): List<String> = compose.onAllNodes(hasTestTag("atlas-album-card")).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { it.config[SemanticsProperties.ContentDescription].first().substringBefore(",") }

    /** What can be tapped in the menu or sheet that is open, from top to bottom. */
    private fun offered(): List<String> = compose.onAllNodes(SemanticsMatcher("an action of the folder") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag) in ACTIONS
    }).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.TestTag] }

    private fun closeSheet() {
        app.tap("one2-view-close")
        app.waitFor("the sheet is gone") { !app.exists("atlas-folder-hide") }
    }

    /** The id of the photo that the large one opens: its place among the photos of Harbour, newest first. */
    private fun heroOpens(): String {
        app.node("atlas-album-hero").performClick()
        app.waitFor("the viewer") { app.exists("atlas-photo-counter") }
        val at = app.node("atlas-photo-counter").fetchSemanticsNode().config[SemanticsProperties.Text]
            .joinToString("") { it.text }.substringBefore(" of ").toInt()
        app.back()
        app.waitFor("the page again") { !app.exists("atlas-viewer") && app.exists("atlas-album-hero") }
        return library.files.filterValues { it.folder == "Pictures/Harbour/" }.entries
            .sortedByDescending { it.value.takenAtMillis }[at - 1].key.toString()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun frame(name: String) {
        app.frames(20)
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex]
            .captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(name, file.length() > 0)
    }

    private companion object {
        const val NOW = 1_790_000_000_000L
        const val DAY = 86_400_000L
        /** In the order of their newest photo; Kitchen has too few for a large one. */
        val FOLDERS = listOf("Harbour" to 20, "Hills" to 20, "Market" to 20, "Kitchen" to 2)
        val ACTIONS = setOf("atlas-folder-select", "atlas-folder-rename", "atlas-cover-picker-open", "atlas-folder-hide",
            "atlas-album-pin-shortcut", "atlas-open-declutter", "atlas-folder-delete")

        fun picture(folder: String, n: Int) = FakePicture("%s_%03d.png".format(folder.lowercase(), n),
            "Pictures/$folder/", NOW - n * 6 * 3_600_000L, file = { landscape(n) })

        /** Sky, sun and two hills, other colours for each number. */
        fun landscape(n: Int): ByteArray = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).run {
                val canvas = Canvas(this)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                fun tone(hue: Float, s: Float, v: Float) = Color.HSVToColor(floatArrayOf((hue + 360f) % 360f, s, v))
                val hue = 190f + n * 37f % 170f
                paint.shader = LinearGradient(0f, 0f, 0f, 340f, tone(hue, .45f, .95f), tone(hue + 150f, .25f, .98f), Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, 640f, 480f, paint)
                paint.shader = null
                paint.color = 0xFFFFF3D0.toInt()
                canvas.drawCircle(120f + n * 97f % 400f, 150f, 42f, paint)
                for ((at, dark) in listOf(290f to .55f, 360f to .35f)) {
                    paint.color = tone(110f + n * 23f % 90f, .45f, dark)
                    canvas.drawPath(Path().apply {
                        moveTo(0f, at)
                        cubicTo(180f, at - 110f + n * 13f % 90f, 380f, at + 70f, 640f, at - 60f)
                        lineTo(640f, 480f); lineTo(0f, 480f); close()
                    }, paint)
                }
                compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }.toByteArray()
    }
}
