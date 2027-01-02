package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import nl.atlas.gallery.featurecuration.CurationAsset
import nl.atlas.gallery.featurecuration.CurationReviewPlan
import nl.atlas.gallery.featurecuration.PhotoDnaBulkPlan.StopCause
import nl.atlas.gallery.featurecuration.PhotoDnaChoices
import nl.atlas.gallery.featurecuration.PhotoDnaClearChecking
import nl.atlas.gallery.featurecuration.PhotoDnaClearChoice
import nl.atlas.gallery.featurecuration.PhotoDnaClearEnd
import nl.atlas.gallery.featurecuration.PhotoDnaClearOutcomePage
import nl.atlas.gallery.featurecuration.PhotoDnaClearReview
import nl.atlas.gallery.featurecuration.PhotoDnaClearStep
import nl.atlas.gallery.featurecuration.PhotoDnaPart
import nl.atlas.gallery.featurecuration.PhotoDnaReviewScreen
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasSystemBarIcons
import nl.atlas.gallery.featuregrid.awaitChoreographerFrames
import nl.atlas.gallery.testkit.ConfigurationRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.rootViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * DNA-B1 (#1198) with MediaStore and Android's own question: 30 pairs and one photo 205 times, of which
 * two copies have a heart. Two photos that look alike and one without a copy must never be asked about.
 * Invented, drawn images only, inserted by this app and deleted afterwards.
 */
@RunWith(AndroidJUnit4::class)
class PhotoDnaBulkDuplicatesJourneyTest {
    private val fixtures = BulkDuplicateFixtures()
    private val device = ConfigurationRule()
    private val rule = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(device).around(fixtures).around(rule)

    private fun press(tag: String) {
        rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }
    private fun shows(text: String) = rule.exists(hasText(text, substring = true))
    private fun title() = rule.onAllNodes(hasTestTag("atlas-header-title")).fetchSemanticsNodes()
        .singleOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    /** From Exact copies to the review; [files] go to Trash. */
    private fun openReview(files: Int) {
        rule.awaitThat("Exact copies with $files files to clear", timeoutMs = 90_000L) {
            rule.exists(hasTestTag("photo-dna-clear-all") and isEnabled()) && shows("$files extra copies")
        }
        press("photo-dna-clear-all")
        rule.awaitThat("the review of $files files", timeoutMs = 30_000L) {
            rule.exists(hasTestTag("photo-dna-clear-move") and isEnabled()) && shows("$files files go to Trash")
        }
    }
    private fun awaitOutcome(title: String) = rule.awaitThat("the outcome: $title", timeoutMs = 90_000L) {
        rule.exists(hasTestTag("photo-dna-clear-done")) && title() == title
    }
    /** What may go and what is in Trash now, and that nothing else moved and nothing is gone. */
    private fun inTrash(): Set<Long> {
        val trashed = fixtures.trashed()
        assertTrashedRows(fixtures.ids, trashed)
        assertTrue("only copies that may go: ${trashed - fixtures.mayGo}", fixtures.mayGo.containsAll(trashed))
        for (group in fixtures.groups) assertTrue("one of $group stays", group.any { it !in trashed })
        return trashed
    }

    @Test fun aNoMovesNothingAndTwoYesesMoveEveryCopy() {
        rule.openPhotoDna()
        openReview(ALL)
        rule.awaitWindowSettled()
        saveUiEvidence("dna-b1-1198-real-review.png")
        press("photo-dna-clear-move")
        rule.answerTrashQuestion(allow = false, frame = "dna-b1-1198-real-first-question.png")
        awaitOutcome("Nothing moved")
        assertTrue(shows("You cancelled when Android asked. All $ALL files are still in Pictures."))
        assertEquals(emptySet<Long>(), inTrash())
        rule.awaitWindowSettled()
        saveUiEvidence("dna-b1-1198-real-cancelled.png")
        press("photo-dna-clear-done")

        openReview(ALL)
        press("photo-dna-clear-move")
        rule.answerTrashQuestion(allow = true)
        rule.awaitThat("the check before the second question", timeoutMs = 90_000L) { title() == "200 of $ALL in Trash" }
        rule.answerTrashQuestion(allow = true, frame = "dna-b1-1198-real-second-question.png") {
            assertEquals("the first 200, before the second answer", 200, inTrash().size)
        }
        awaitOutcome("$ALL files in Trash")
        rule.awaitWindowSettled()
        saveUiEvidence("dna-b1-1198-real-complete.png")
        assertEquals(ALL, inTrash().size)
        press("photo-dna-clear-done")
        rule.awaitThat("Exact copies after it", timeoutMs = 90_000L) {
            !rule.exists(hasTestTag("photo-dna-clear")) && shows("Nothing to clear")
        }
        rule.awaitWindowSettled()
        saveUiEvidence("dna-b1-1198-real-after.png")
    }

    @Test fun aNoToTheSecondQuestionKeepsWhatMovedAndTheRestCanGoLater() {
        rule.openPhotoDna()
        openReview(ALL)
        press("photo-dna-clear-move")
        rule.answerTrashQuestion(allow = true)
        rule.awaitThat("the check before the second question", timeoutMs = 90_000L) { title() == "200 of $ALL in Trash" }
        rule.answerTrashQuestion(allow = false)
        awaitOutcome("200 of $ALL in Trash")
        assertTrue(shows("You cancelled the second time Android asked."))
        val first = inTrash()
        assertEquals(200, first.size)
        rule.awaitWindowSettled()
        saveUiEvidence("dna-b1-1198-real-second-cancel.png")
        press("photo-dna-clear-done")
        openReview(ALL - 200)
        press("photo-dna-clear-move")
        rule.answerTrashQuestion(allow = true)
        awaitOutcome("${ALL - 200} files in Trash")
        assertTrue(inTrash().containsAll(first))
        assertEquals(ALL, inTrash().size)
    }

    @Test fun aFileThatChangesBetweenTheQuestionsEndsIt() {
        rule.openPhotoDna()
        openReview(ALL)
        press("photo-dna-clear-move")
        // A pair is in the second round: the 203 copies of the large photo come first.
        rule.answerTrashQuestion(allow = true) { fixtures.addHeart(fixtures.groups.last().first()) }
        awaitOutcome("200 of $ALL in Trash")
        assertTrue(shows("Atlas stopped before Android asked again."))
        assertEquals(200, inTrash().size)
        rule.awaitWindowSettled()
        saveUiEvidence("dna-b1-1198-real-changed.png")
    }

    /** Text at 200%: the end of Exact copies under the bar, upright and on its side, and the open review. */
    @Test fun largeTextToTheEndOfThePageAndOnItsSide() {
        device.fontScale(2f)
        rule.awaitWindowSettled()
        rule.openPhotoDna()
        for (side in listOf(false, true)) {
            val name = if (side) "side" else "tall"
            if (side) {
                device.rotate(landscape = true)
                rule.awaitWindowSettled()
            }
            rule.awaitThat("Exact copies, $name", timeoutMs = 90_000L) {
                rule.exists(hasTestTag("photo-dna-list")) && rule.exists(hasTestTag("atlas-nav-albums")) &&
                    rule.exists(hasTestTag("photo-dna-exact-group"))
            }
            val list = rule.onNodeWithTag("photo-dna-list")
            list.performSemanticsAction(SemanticsActions.ScrollToIndex) { it(0) }
            rule.awaitThat("the button", timeoutMs = 90_000L) {
                rule.exists(hasTestTag("photo-dna-clear-all") and isEnabled()) }
            saveUiEvidence("dna-b1-1198-real-200-$name-top.png")
            // The last group, to its last pixel: the bar must not cover its two buttons for good.
            repeat(40) {
                list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 20_000f) }
                rule.waitForIdle()
            }
            saveUiEvidence("dna-b1-1198-real-200-$name-end.png")
            list.performSemanticsAction(SemanticsActions.ScrollToIndex) { it(0) }
            press("photo-dna-clear-all")
            rule.awaitThat("the review, $name", timeoutMs = 30_000L) { rule.exists(hasTestTag("photo-dna-clear-group")) }
            rule.onAllNodes(hasTestTag("photo-dna-clear-group"))[0].performSemanticsAction(SemanticsActions.OnClick)
            rule.onNodeWithTag("photo-dna-clear-list").performScrollToNode(hasTestTag("photo-dna-clear-open"))
            rule.awaitWindowSettled()
            saveUiEvidence("dna-b1-1198-real-200-$name-review.png")
            press("photo-dna-clear-cancel")
            rule.awaitThat("Exact copies again") { !rule.exists(hasTestTag("photo-dna-clear")) }
        }
        assertEquals(emptySet<Long>(), inTrash())
    }

    private companion object { const val ALL = 233 }
}

/** Invented, locally drawn images only; never real photos. */
private class BulkDuplicateFixtures : TestRule {
    private val uris = mutableListOf<Uri>()
    /** The photo with 205 copies first, then the pairs. */
    val groups = mutableListOf<List<Long>>()
    private var hearts = emptySet<Long>()
    val ids: Set<Long> get() = uris.mapTo(HashSet()) { ContentUris.parseId(it) }
    val mayGo: Set<Long> get() = groups.flatten().toSet() - hearts
    private val resolver get() = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val target = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
            clearGalleryInventoryCacheForTest(target)
            try {
                val large = png(0, 480, 360)
                groups += List(205) { insert("ATLAS_1198_large_${it.toString().padStart(3, '0')}.png", large) }
                hearts = groups[0].take(2).onEach(::addHeart).toSet()
                repeat(30) { pair ->
                    val bytes = png(pair + 1, 120, 90)
                    groups += List(2) { insert("ATLAS_1198_pair_${pair}_$it.png", bytes) }
                }
                // Alike, not the same bytes; and one of its own.
                insert("ATLAS_1198_alike_0.png", png(40, 200, 150))
                insert("ATLAS_1198_alike_1.png", png(40, 202, 150))
                insert("ATLAS_1198_alone.png", png(41, 90, 120))
                base.evaluate()
            } finally {
                uris.forEach { runCatching { resolver.delete(it, null, null) } }
            }
        }
    }

    fun addHeart(id: Long) = check(resolver.update(ContentUris.withAppendedId(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), ContentValues().apply {
        put(MediaStore.MediaColumns.IS_FAVORITE, 1) }, null, null) == 1) { "no heart on $id" }

    fun trashed(): Set<Long> = nl.atlas.gallery.featuretrash.TrashRepository(
        InstrumentationRegistry.getInstrumentation().targetContext).states(uris.map(Uri::toString))
        .filterValues { it == nl.atlas.gallery.featuretrash.TrashRowState.TRASHED }
        .keys.mapTo(HashSet()) { ContentUris.parseId(Uri.parse(it)) }

    private fun png(seed: Int, width: Int, height: Int): ByteArray = drawnPhoto(seed, width, height).let { bitmap ->
        ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
            .also { bitmap.recycle() }
    }

    private fun insert(name: String, bytes: ByteArray): Long {
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-DNA-1198/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "Could not create synthetic fixture $name" }
        uris += uri
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
        return ContentUris.parseId(uri)
    }
}

/** Hills under a sky, another view for each [seed]. */
private fun drawnPhoto(seed: Int, width: Int, height: Int): Bitmap =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        val hue = seed * 47f % 360f
        canvas.drawColor(Color.HSVToColor(floatArrayOf(hue, .35f, .95f)))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.HSVToColor(floatArrayOf(hue + 40f, .2f, 1f))
        canvas.drawCircle(width * (.2f + seed % 5 * .15f), height * .3f, height * .12f, paint)
        repeat(3) { hill ->
            paint.color = Color.HSVToColor(floatArrayOf((hue + 150f) % 360f, .55f, .75f - hill * .2f))
            canvas.drawCircle(width * ((seed * 7 + hill * 13) % 20) / 20f, height * (1.25f + hill * .12f), height * .8f, paint)
        }
    }

/** Every state the unit names, as the app draws it, with drawn photos and invented names. */
/** Until the last frame stands on the screen, a screenshot shows the state before it. */
private fun ComposeTestRule.awaitDrawn() {
    waitForIdle()
    val drawn = CountDownLatch(1)
    val root = rootViews().first()
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
        root.viewTreeObserver.registerFrameCommitCallback { drawn.countDown() }
        root.invalidate()
    }
    assertTrue("the state is drawn", drawn.await(10, TimeUnit.SECONDS))
    awaitChoreographerFrames(3)
}

private class ClearStates {
    private val bitmaps = HashMap<String, androidx.compose.ui.graphics.ImageBitmap>()
    private val photo: @Composable (CurationAsset, Modifier) -> Unit = { asset, modifier ->
        val name = asset.uri.substringAfterLast('/').substringBefore('~')
        Image(bitmaps.getOrPut(name) { drawnPhoto(name.toInt(), 480, 360).asImageBitmap() }, null,
            modifier.clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
    }
    private fun group(key: Char, photo: Int, name: String, copies: Int, bytes: Long, hearts: Int = 0) = List(copies) {
        CurationAsset("content://media/$photo~${it + 100}", "r1", bytes, if (it == 0) "$name.png" else "$name ($it).png",
            key.toString().repeat(64), "r1", favorite = it < hearts) }
    private val hills = group('a', 3, "Hills", 41, 4_400_000L, hearts = 2)
    private val lake = group('b', 8, "Lake", 3, 4_100_000L)
    private val dunes = group('c', 12, "Dunes", 207, 4_300_000L)
    private val meadow = group('d', 17, "Meadow", 2, 3_000_000L, hearts = 2)
    private val plan = CurationReviewPlan.build("e", hills + lake + dunes + meadow, emptyList())
    private val single = CurationReviewPlan.build("e", lake, emptyList())
    private val photos = listOf(dunes[0], hills[0], lake[0])

    @Composable
    private fun Copies(plan: CurationReviewPlan, limited: Boolean = false) = PhotoDnaReviewScreen(plan, photo,
        onReviewRequested = {}, onComparePair = {}, onDeclutterSource = { _, _ -> }, onKeeperChosen = { _, _ -> },
        choices = remember { PhotoDnaChoices() }, part = PhotoDnaPart.EXACT, onBack = {}, moreCopies = limited,
        limited = limited, onClearAll = {})
    @Composable
    private fun Review(plan: CurationReviewPlan = this.plan, change: PhotoDnaClearChoice.() -> Unit = {}) =
        PhotoDnaClearReview(plan, remember { PhotoDnaClearChoice().apply { start(plan, emptyMap()); change() } },
            soFar = false, current = true, asks = true, photo, photo, {}, {})
    @Composable
    private fun Outcome(moved: Int, end: PhotoDnaClearEnd, uncertain: Int = 0, file: CurationAsset? = null) =
        PhotoDnaClearOutcomePage(PhotoDnaClearStep.Outcome(247, moved, uncertain, end, file, moved == 0, photos,
            listOf(lake[0]), listOf(hills[0], lake[0])), photo, {}, {})
    @Composable
    private fun Checking(moved: Int, checked: Int) = PhotoDnaClearChecking(PhotoDnaClearStep.Checking(247, moved, photos,
        minOf(200, 247 - moved), 251 - moved, asks = true), checked, photo, {})

    val all: Map<String, @Composable () -> Unit> = linkedMapOf(
        "populated" to { Copies(plan) },
        "single" to { Copies(single) },
        "limited" to { Copies(single, limited = true) },
        "empty" to { Copies(CurationReviewPlan.build("e", emptyList(), emptyList())) },
        "protected" to { Copies(CurationReviewPlan.build("e", meadow, emptyList())) },
        "collapsed" to { Review() },
        "expanded" to { Review { toggle(dunes[0].sha256!!) } },
        "keeper" to { Review { toggle(dunes[0].sha256!!); keep(dunes[0].sha256!!, dunes[1].uri) } },
        "left-out" to { Review { toggle(dunes[0].sha256!!); select(dunes[1].uri, false) } },
        "all-left-out" to { Review(single) { toggle(lake[0].sha256!!); lake.forEach { select(it.uri, false) } } },
        "checking" to { Checking(0, 140) },
        "between" to { Checking(200, 20) },
        "cancelled-first" to { Outcome(0, PhotoDnaClearEnd.No(1, null)) },
        "cancelled-second" to { Outcome(200, PhotoDnaClearEnd.No(2, null)) },
        "failed-first" to { Outcome(0, PhotoDnaClearEnd.Check(StopCause.REVISION_CHANGED, lake[1].uri), file = lake[1]) },
        "failed-later" to { Outcome(200, PhotoDnaClearEnd.Check(StopCause.KEEPER_CHANGED, lake[0].uri), file = lake[0]) },
        "uncertain" to { Outcome(182, PhotoDnaClearEnd.Uncertain, uncertain = 18) },
        "complete" to { Outcome(247, PhotoDnaClearEnd.Complete) })

    var shown by mutableStateOf("populated")
    var dark by mutableStateOf(false)
    var scale by mutableStateOf(1f)

    @Composable
    fun Show() {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
            AtlasSystemBarIcons(dark)
            AtlasGalleryTheme(dark = dark) {
                // The root of MainActivity: without its content colour the Back arrow is black on black.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) { key(shown) { all.getValue(shown)() } }
                }
            }
        }
    }
}

@RunWith(AndroidJUnit4::class)
class PhotoDnaClearStatesEvidenceTest {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(rule)

    @Test fun everyStateInBothThemesAndAtTwiceTheText() {
        val states = ClearStates()
        rule.setContent { states.Show() }
        rule.awaitWindowSettled()
        for (name in states.all.keys) for ((dark, scale) in listOf(false to 1f, true to 1f, false to 2f)) {
            rule.runOnIdle { states.shown = name; states.dark = dark; states.scale = scale }
            rule.waitForIdle()
            val page = if (name in COPIES) "photo-dna-list" else "photo-dna-clear"
            if (name != "empty") assertTrue("$name is shown", rule.exists(hasTestTag(page)))
            assertFalse("its own bar only in the review", name in COPIES && rule.exists(hasTestTag("photo-dna-clear-bar")))
            rule.awaitDrawn()
            saveUiEvidence("dna-b1-1198-$name-${if (dark) "dark" else "light"}-${scale.toInt()}x.png")
        }
    }

    private companion object { val COPIES = setOf("populated", "single", "limited", "empty", "protected") }
}

@RunWith(AndroidJUnit4::class)
class PhotoDnaClearSideEvidenceTest {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule(landscape = true)).around(rule)

    @Test fun onItsSideAtTwiceTheText() {
        val states = ClearStates().apply { scale = 2f }
        rule.setContent { states.Show() }
        rule.awaitWindowSettled()
        for (name in listOf("collapsed", "expanded", "checking", "failed-later", "uncertain", "complete")) {
            rule.runOnIdle { states.shown = name; states.dark = name == "uncertain" }
            rule.waitForIdle()
            assertTrue("$name keeps its bar", rule.exists(hasTestTag("photo-dna-clear-bar")))
            rule.awaitDrawn()
            saveUiEvidence("dna-b1-1198-side-$name-2x.png")
        }
    }
}
