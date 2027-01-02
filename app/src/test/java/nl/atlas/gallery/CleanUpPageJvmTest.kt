package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import java.io.File
import java.util.Locale
import nl.atlas.gallery.featurecuration.CurationAsset
import nl.atlas.gallery.featurecuration.CurationPairEvidence
import nl.atlas.gallery.featurecuration.CurationPairKind
import nl.atlas.gallery.featurecuration.CurationReviewPlan
import nl.atlas.gallery.featurecuration.PairsLook
import nl.atlas.gallery.featurecuration.PhotoDnaPart
import nl.atlas.gallery.featurecuration.PhotoDnaReviewScreen
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.CleanUpActions
import nl.atlas.gallery.featuredesign.CleanUpPage
import nl.atlas.gallery.featuredesign.CleanUpSourceList
import nl.atlas.gallery.featuredesign.CleanUpState
import nl.atlas.gallery.featuredesign.CleanUpTotals
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CopiesCheck
import nl.atlas.gallery.featuredesign.CopiesPhase
import nl.atlas.gallery.featureinsights.InsightsRow
import nl.atlas.gallery.featureinsights.InsightsScope
import nl.atlas.gallery.featureinsights.InsightsType
import nl.atlas.gallery.featureinsights.InsightsUiState
import nl.atlas.gallery.featureinsights.LibraryInsights
import nl.atlas.gallery.featureinsights.LibraryInsightsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-7 (#1222): Clean up, its choice of an album or month, and Storage, in every state. Licensed
 * stock photos of docs/design/org-live and synthetic numbers only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class CleanUpPageJvmTest {
    private val files = File("../docs/design/org-live/photos").listFiles()!!.filter { it.extension == "jpg" }
        .sortedBy { it.name }
    private val bitmaps = HashMap<Long, ImageBitmap>()
    private fun photo(name: String): MediaRecord {
        val id = files.indexOfFirst { it.nameWithoutExtension == name } + 1L
        check(id > 0) { "no stock photo $name in ${files.map { it.name }}" }
        return MediaRecord(id, "content://media/external/images/media/$id", "Synthetic_$id", "DCIM/Camera/",
            3_000_000L, 1_763_000_000_000L, false)
    }
    private val preview: @Composable (MediaRecord, Modifier) -> Unit = { media, modifier ->
        Image(bitmaps.getOrPut(media.id) { BitmapFactory.decodeFile(files[media.id.toInt() - 1].path).asImageBitmap() },
            null, modifier, contentScale = ContentScale.Crop)
    }

    private val totals = CleanUpTotals(18_412, 64_200_000_000L, 377, 28_600_000_000L, 50, 21_400_000_000L)
    private val done = CopiesCheck(CopiesPhase.DONE, 1_204, 3_800_000_000L, false, 86, 18_412, 18_412)
    private val opened = mutableListOf<String>()
    private fun actions() = CleanUpActions(
        onBack = { opened += "back" }, onPart = { opened += it.name }, onLargest = { opened += "largest" },
        onOneByOne = { opened += "one by one" }, onStorage = { opened += "storage" },
        onStartCheck = { opened += "start" }, onContinueCheck = { opened += "continue" },
        onRetryTotals = { opened += "totals" }, onManageAccess = { opened += "manage" },
        onAllowAccess = { opened += "allow" })

    @Composable
    private fun Page(check: CopiesCheck = done, totals: CleanUpTotals? = this.totals, totalsFailed: Boolean = false,
        totalsCurrent: Boolean = true, access: CollectionAccess = CollectionAccess.FULL, from: Int = 0) =
        // The photos come with the sizes, as they do in the app.
        CleanUpPage(CleanUpState(access, totals, check, totalsFailed, if (totals == null) emptyList() else three, totalsCurrent),
            actions(), rememberLazyListState(from), preview = preview)

    private fun render(name: String, scales: List<Float> = listOf(1f), content: @Composable () -> Unit) {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            for (scale in scales) {
                val pair = jvmScreenshot("one7-1222-$name-${(scale * 100).toInt()}") {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        Box(Modifier.statusBarsPadding()) { content() }
                    }
                }
                assertTrue(pair.light.length() > 0 && pair.dark.length() > 0)
            }
        } finally {
            Locale.setDefault(was)
        }
    }

    private val both = listOf(1f, 2f)
    @Test fun picturesWhenChecked() = render("checked", both) { Page() }
    @Test fun picturesBeforeTheFirstLook() = render("not-checked", both) { Page(CopiesCheck(CopiesPhase.UNSTARTED)) }
    private val looking = CopiesCheck(CopiesPhase.RUNNING, 1_204, 3_800_000_000L, checked = 6_240, total = 18_412)
    @Test fun picturesWhileItLooks() = render("checking", both) { Page(looking) }
    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun picturesWhileItLooksOnItsSide() = render("checking-side") { Page(looking) }
    @Test fun picturesOnTheWayIn() = render("opening") { Page(CopiesCheck(CopiesPhase.RUNNING), totals = null) }
    @Test fun picturesBeforeTheFirstCopiesAreKnown() = render("counting") {
        Page(CopiesCheck(CopiesPhase.RUNNING, checked = 6_240, total = 18_412)) }
    @Test fun picturesHalfWay() = render("half-way") {
        Page(done.copy(phase = CopiesPhase.PARTIAL, pairs = 41, checked = 12_000)) }
    @Test fun picturesWhenTheLookFailed() = render("check-failed") { Page(CopiesCheck(CopiesPhase.FAILED)) }
    @Test fun picturesWhileItAddsUp() = render("adding-up") { Page(CopiesCheck(CopiesPhase.WAITING), totals = null) }
    @Test fun picturesWhenTheSizesFailed() = render("sizes-failed") { Page(totals = null, totalsFailed = true) }
    @Test fun picturesWhenOnlyEarlierSizesAreKnown() = render("sizes-last-known") {
        Page(totalsFailed = true, totalsCurrent = false) }
    @Test fun picturesWithSomePhotosAllowed() = render("some-photos") {
        Page(CopiesCheck(CopiesPhase.UNSTARTED), CleanUpTotals(24, 90_000_000L, 0, 0L, 24, 90_000_000L),
            access = CollectionAccess.PARTIAL) }
    @Test fun picturesWithoutAccess() = render("no-access") {
        Page(CopiesCheck(CopiesPhase.WAITING), totals = null, access = CollectionAccess.OFF) }
    @Test fun picturesOfAnEmptyLibrary() = render("empty") { Page(totals = CleanUpTotals(0, 0L, 0, 0L, 0, 0L)) }
    @Config(sdk = [35], qualifiers = "w780dp-h360dp-land-480dpi")
    @Test fun picturesOnItsSide() = render("side") { Page() }

    private fun album(title: String, count: String, cover: String) = CleanUpSource(
        nl.atlas.gallery.featurealbums.AlbumRoute("Pictures/$title/", nl.atlas.gallery.featurealbums.AlbumMediaFilter.ALL,
            "external_primary"), null, title, count, photo(cover))
    private fun month(title: String, count: String) = CleanUpSource(null, "header:MONTH:$title", title, count)
    private val sources = CleanUpSources(
        listOf(album("Camera", "8,412 photos and 377 videos", "santorini"), album("Coastal weekend", "84 photos", "s-coast"),
            album("WhatsApp Images", "1,510 photos", "bo"), album("Screenshots", "1,032 photos", "s-arches")),
        listOf(month("December 2026", "212 files"), month("November 2026", "341 photos"), month("October 2026", "96 files")))
    @Test fun picturesOfTheChoice() = render("sources", both) { CleanUpSourceList(sources, {}, {}, preview = preview) }

    private fun row(scope: InsightsScope, label: String, bytes: Long, count: Int, videos: Int = 0) =
        InsightsRow(scope, label, (scope as? InsightsScope.Folder)?.relativePath, bytes, count, videos)
    private fun folder(name: String, bytes: Long, count: Int, videos: Int = 0) =
        row(InsightsScope.Folder("external_primary", "DCIM/$name/"), name, bytes, count, videos)
    private val storage = LibraryInsights(92_800_000_000L, 18_789, (19 * 60 + 24) * 60_000L, true,
        listOf(folder("Camera", 71_000_000_000L, 9_020, 300), folder("WhatsApp Video", 9_400_000_000L, 77, 77),
            folder("Coastal weekend", 640_000_000L, 84), folder("Screenshots", 410_000_000L, 1_032)),
        listOf(row(InsightsScope.Type(InsightsType.PHOTOS), "Photos", 64_200_000_000L, 18_412),
            row(InsightsScope.Type(InsightsType.VIDEOS), "Videos", 28_600_000_000L, 377, 377)),
        listOf(row(InsightsScope.Year(2026), "2026", 41_000_000_000L, 6_100, 120),
            row(InsightsScope.Year(2025), "2025", 30_000_000_000L, 5_200, 90)))
    @Composable private fun Storage(state: InsightsUiState) = LibraryInsightsScreen(state, {}, {}, {}, locale = Locale.UK)
    @Test fun picturesOfStorage() = render("storage", both) { Storage(InsightsUiState.Ready(storage)) }
    @Test fun picturesOfStorageThatFailed() = render("storage-last-known") { Storage(InsightsUiState.Failed(storage)) }

    @get:Rule val compose = createComposeRule()
    private fun show(content: @Composable () -> Unit) = compose.setContent { AtlasGalleryTheme(dark = false) { content() } }
    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun press(tag: String) {
        compose.onNodeWithTag("atlas-clean-up-list").performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
    }

    @Test fun fiveRowsOpenFivePlacesAndNoneDeletes() {
        show { Page() }
        listOf("exact", "similar", "largest", "one-by-one", "storage").forEach { press("atlas-clean-up-$it") }
        compose.onNodeWithTag("atlas-header-back").performClick()
        assertEquals(listOf(PhotoDnaPart.EXACT.name, PhotoDnaPart.SIMILAR.name, "largest", "one by one", "storage", "back"),
            opened)
    }

    /** TalkBack hears the total in words, and every row as one button with its result. */
    @Test fun whatTalkBackHears() {
        show { Page() }
        val total = compose.onNode(androidx.compose.ui.test.hasContentDescription("92.8 gigabytes, 18,412 photos and 377 videos"))
            .fetchSemanticsNode()
        assertTrue(total.config.getOrNull(SemanticsProperties.Heading) != null)
        compose.onNodeWithTag("atlas-clean-up-list").performScrollToNode(hasTestTag("atlas-clean-up-exact"))
        val exact = compose.onNodeWithTag("atlas-clean-up-exact").fetchSemanticsNode().config
        assertEquals(androidx.compose.ui.semantics.Role.Button, exact[SemanticsProperties.Role])
        assertEquals(listOf("Exact copies", "1,204 extra copies, up to 3.8 GB to free"),
            exact[SemanticsProperties.Text].map { it.text })
    }

    @Test fun theOneActionFollowsTheLook() {
        show { Page(CopiesCheck(CopiesPhase.UNSTARTED)) }
        press("atlas-clean-up-start")
        assertEquals(listOf("start"), opened)
        assertTrue("the photos come when there is an answer", !exists("atlas-clean-up-strip"))
    }

    // ---------------------------------------------------------------- #2744: the rows stay under the finger

    private val three = listOf("s-coast", "s-fjord", "sanne").map(::photo)
    private val page = mutableStateOf(CleanUpState(CollectionAccess.FULL, null, CopiesCheck(CopiesPhase.WAITING)))

    /** A visit after an earlier look, as it comes in: the sizes and the photos, a count, the copies, the pairs. */
    private fun visit(access: CollectionAccess = CollectionAccess.FULL, strip: List<MediaRecord> = three,
        start: CopiesCheck = CopiesCheck(CopiesPhase.WAITING), end: CopiesCheck = done) = listOf(
        "opening" to CleanUpState(access, null, start, stripComes = strip.size == 3),
        "adding up" to CleanUpState(access, null, CopiesCheck(CopiesPhase.RUNNING), stripComes = strip.size == 3),
        "added up" to CleanUpState(access, totals, CopiesCheck(CopiesPhase.RUNNING), strip = strip),
        "counting" to CleanUpState(access, totals, CopiesCheck(CopiesPhase.RUNNING, checked = 6_240, total = 18_412), strip = strip),
        "copies" to CleanUpState(access, totals, done.copy(phase = CopiesPhase.RUNNING, pairs = 0, checked = 17_999), strip = strip),
        "the end" to CleanUpState(access, totals, end, strip = strip))

    private val rows = listOf("exact", "similar", "largest", "one-by-one", "storage")
    private fun tops() = rows.associateWith { compose.onNodeWithTag("atlas-clean-up-$it").fetchSemanticsNode().boundsInRoot }

    /** The same page and the same list, never scrolled: every row stands where it stood in the first of [states]. */
    private fun staysPut(states: List<Pair<String, CleanUpState>>, scale: Float = 1f) {
        page.value = states.first().second
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                CleanUpPage(page.value, actions(), rememberLazyListState(), preview = preview)
            }
        }
        val before = tops()
        for ((name, state) in states) {
            compose.runOnIdle { page.value = state }
            compose.waitForIdle()
            assertEquals(name, before, tops())
        }
        // Where Storage was when the page opened, without looking for it again.
        compose.onRoot().performTouchInput { click(before.getValue("storage").center) }
        assertEquals(listOf("storage"), opened)
    }

    @Test fun theRowsStayFromTheFirstFrameToTheAnswer() = staysPut(visit())
    @Test fun soTheyDoWhenTheLookStopsHalfWay() =
        staysPut(visit(end = done.copy(phase = CopiesPhase.PARTIAL, pairs = 41, checked = 12_000)))
    @Test fun soTheyDoWhenTheLookFails() =
        staysPut(visit(end = CopiesCheck(CopiesPhase.FAILED, checked = 6_240, total = 18_412)))
    @Test fun soTheyDoWhenTheFirstLookIsStarted() =
        staysPut(visit(start = CopiesCheck(CopiesPhase.UNSTARTED)))
    @Test fun soTheyDoWithoutRoomForPhotosToShow() = staysPut(visit(strip = three.take(2)))
    @Test fun soTheyDoWithSomePhotosAllowed() = staysPut(visit(access = CollectionAccess.PARTIAL, strip = emptyList()))
    @Config(sdk = [35], qualifiers = "w360dp-h2000dp-480dpi")
    @Test fun soTheyDoInLargeLetters() = staysPut(visit(), scale = 2f)
    @Config(sdk = [35], qualifiers = "w780dp-h900dp-land-480dpi")
    @Test fun soTheyDoInAWideWindow() = staysPut(visit())

    /** The button is there before the sizes are, so it pushes nothing away when it can be pressed. */
    @Test fun theFirstButtonIsThereFromTheStart() = staysPut(listOf(
        "opening" to CleanUpState(CollectionAccess.FULL, null, CopiesCheck(CopiesPhase.UNSTARTED)),
        "added up" to CleanUpState(CollectionAccess.FULL, totals, CopiesCheck(CopiesPhase.UNSTARTED), strip = three)))

    @Test fun theCountStandsInTheRowThatWaitsForItsAnswer() {
        show { CleanUpPage(page.value, actions(), rememberLazyListState(), preview = preview) }
        fun lineOf(row: String) = compose.onNodeWithTag("atlas-clean-up-$row").fetchSemanticsNode().config
        fun texts(row: String) = lineOf(row)[SemanticsProperties.Text].map { it.text }
        val states = visit().toMap()
        compose.runOnIdle { page.value = states.getValue("added up") }
        assertEquals(listOf("Exact copies", "Checking copies…"), texts("exact"))
        compose.onNodeWithTag("atlas-clean-up-checking", useUnmergedTree = true).assertExists()
        assertTrue("said once, for there is no count", lineOf("exact").getOrNull(SemanticsProperties.LiveRegion) != null)
        compose.runOnIdle { page.value = states.getValue("counting") }
        assertEquals(listOf("Exact copies", "Checking 6,240 of 18,412 photos"), texts("exact"))
        assertTrue("one stop for TalkBack, the whole row", compose.onNodeWithTag("atlas-clean-up-exact")
            .fetchSemanticsNode().children.isEmpty())
        assertTrue("a growing count is not read out", lineOf("exact").getOrNull(SemanticsProperties.LiveRegion) == null)
        compose.runOnIdle { page.value = states.getValue("copies") }
        assertEquals(listOf("Exact copies", "1,204 extra copies, up to 3.8 GB to free"), texts("exact"))
        assertEquals(listOf("Similar photos", "Checking 17,999 of 18,412 photos"), texts("similar"))
        compose.runOnIdle { page.value = states.getValue("the end") }
        assertEquals(listOf("Similar photos", "86 pairs"), texts("similar"))
        compose.onNodeWithTag("atlas-clean-up-checking", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun someAccessOffersMoreAndStillWorks() {
        show { Page(access = CollectionAccess.PARTIAL) }
        press("atlas-clean-up-manage-access")
        press("atlas-clean-up-storage")
        assertEquals(listOf("manage", "storage"), opened)
    }

    @Test fun theLargestFilesOpenOnlyOnceTheyAreKnown() {
        show { Page(totals = null, totalsFailed = true) }
        compose.onNodeWithTag("atlas-clean-up-list").performScrollToNode(hasTestTag("atlas-clean-up-largest"))
        compose.onNodeWithTag("atlas-clean-up-largest").assertIsNotEnabled()
        press("atlas-clean-up-totals-retry")
        press("atlas-clean-up-storage")
        assertEquals(listOf("totals", "storage"), opened)
    }

    @Test fun sizesOfAnEarlierLibrarySaySoAndTheirLargestFilesStayShut() {
        show { Page(totalsFailed = true, totalsCurrent = false) }
        compose.onNodeWithTag("atlas-clean-up-totals-failed")
            .assertTextEquals("Atlas couldn't add up the sizes. These are the last known numbers.")
        assertTrue("the numbers stay",
            compose.onAllNodes(hasTestTag("atlas-clean-up-total-size"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        press("atlas-clean-up-totals-retry")
        compose.onNodeWithTag("atlas-clean-up-list").performScrollToNode(hasTestTag("atlas-clean-up-largest"))
        compose.onNodeWithTag("atlas-clean-up-largest").assertIsNotEnabled()
        press("atlas-clean-up-storage")
        assertEquals(listOf("totals", "storage"), opened)
    }

    private fun said(part: PhotoDnaPart?, look: PairsLook, moreCopies: Boolean = false): List<String> {
        shown.value = Triple(part, look, moreCopies)
        compose.waitForIdle()
        return compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .map { node -> node.config[SemanticsProperties.Text].joinToString("") { it.text } }
            .filter { it != part?.title }
    }
    private val shown = mutableStateOf<Triple<PhotoDnaPart?, PairsLook, Boolean>>(Triple(null, PairsLook.DONE, false))

    @Test fun aPageWithNothingOnItSaysWhetherTheLookIsOver() {
        val plan = planPhotoDna(emptyList(), PhotoDnaTokens("synthetic"), hash = { null }).plan
        show {
            val (part, look, more) = shown.value
            PhotoDnaReviewScreen(plan, { _, _ -> }, {}, {},
                part = part, pairsLook = look, moreCopies = more)
        }
        val similar = PhotoDnaPart.SIMILAR
        assertEquals(listOf("No similar photos"), said(similar, PairsLook.DONE))
        assertEquals(listOf("No similar photos so far"), said(similar, PairsLook.PARTIAL))
        assertEquals(listOf("Checking pairs…"), said(similar, PairsLook.RUNNING))
        assertEquals(listOf("Atlas couldn't check for pairs."), said(similar, PairsLook.FAILED))
        assertEquals(listOf("No access to photos"), said(similar, PairsLook.NO_PHOTOS))
        assertEquals(listOf("No exact copies"), said(PhotoDnaPart.EXACT, PairsLook.RUNNING))
        assertEquals(listOf("No exact copies so far"), said(PhotoDnaPart.EXACT, PairsLook.DONE, moreCopies = true))
    }

    /** One group or a few pairs are not all there is either, as long as the look is not over. */
    @Test fun aPageWithSomethingOnItSaysSoToo() {
        fun file(i: Int, digest: Char? = null) = CurationAsset("content://synthetic/so-far/$i", "r1", 1_000L, "Lake $i.jpg",
            digest?.toString()?.repeat(64), digest?.let { "r1" })
        val copies = CurationReviewPlan.build("e", listOf(file(1, 'a'), file(2, 'a')), emptyList())
        val pairs = CurationReviewPlan.build("e", listOf(file(3), file(4)), listOf(CurationPairEvidence(
            file(3).uri, file(4).uri, CurationPairKind.GEOMETRIC_CANDIDATE, "e", "r1", "r1")))
        show {
            val (part, look, more) = shown.value
            PhotoDnaReviewScreen(if (part == PhotoDnaPart.EXACT) copies else pairs, { _, _ -> }, {}, {},
                part = part, pairsLook = look, moreCopies = more)
        }
        fun count(part: PhotoDnaPart, look: PairsLook, more: Boolean = false) =
            said(part, look, more).filter { it.startsWith("1 ") && "extra copy" !in it }
        assertEquals(listOf("1 group so far"), count(PhotoDnaPart.EXACT, PairsLook.DONE, more = true))
        assertEquals("one group is its own count", emptyList<String>(), count(PhotoDnaPart.EXACT, PairsLook.DONE))
        assertEquals(listOf("1 pair so far"), count(PhotoDnaPart.SIMILAR, PairsLook.PARTIAL))
        assertEquals(emptyList<String>(), count(PhotoDnaPart.SIMILAR, PairsLook.DONE))
    }

    @Test fun anEmptyLibraryOffersNoToolsAndNoAccessOnlyAccess() {
        show { Page(totals = CleanUpTotals(0, 0L, 0, 0L, 0, 0L)) }
        assertTrue(exists("atlas-clean-up-empty") && !exists("atlas-clean-up-exact") && !exists("atlas-clean-up-strip"))
    }

    @Test fun withoutAccessThereIsOneButton() {
        show { Page(CopiesCheck(CopiesPhase.WAITING), totals = null, access = CollectionAccess.OFF) }
        compose.onNodeWithTag("atlas-clean-up-allow-access").performClick()
        assertEquals(listOf("allow"), opened)
        assertTrue(!exists("atlas-clean-up-exact") && !exists("atlas-clean-up-total-size"))
    }

    @Test fun anAlbumAndAMonthAreChosenWithOneTap() {
        val chosen = mutableListOf<String>()
        show { CleanUpSourceList(sources, { chosen += it.key }, { chosen += "close" }, preview = preview) }
        for (name in listOf("Coastal weekend", "October 2026")) {
            val row = hasTestTag("atlas-clean-up-source") and hasText(name)
            compose.onNodeWithTag("atlas-clean-up-sources-list").performScrollToNode(row)
            compose.onNode(row).performClick()
        }
        compose.onNodeWithTag("atlas-clean-up-sources-close").performClick()
        assertEquals(listOf("external_primary:Pictures/Coastal weekend/", "header:MONTH:October 2026", "close"), chosen)
    }
}
