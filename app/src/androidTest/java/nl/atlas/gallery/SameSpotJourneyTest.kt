package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import nl.atlas.gallery.featureplaces.ExifPhotoLocationReader
import nl.atlas.gallery.featureplaces.PhotoLocationRead
import nl.atlas.gallery.featureplaces.SameSpotResult
import nl.atlas.gallery.featureplaces.hasMediaLocationAccess
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * SAME-SPOT (#1774) on the real viewer at S24+ size, no network: the chrome
 * line and the Details section with three and two earlier visits, opening a
 * visit above the viewer and Back to the same Details, chrome hidden, zoom,
 * and a photo with no match. Licence-clean stock (Lorem Picsum, Unsplash
 * licence) in androidTest assets; earlier visits are crops of the same photo.
 * The host's layer stack is mirrored here the way MainActivity opens a visit:
 * a second GalleryViewer above the first, popped by its own Back.
 */
@RunWith(AndroidJUnit4::class)
class SameSpotLightJourneyTest : SameSpotJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class SameSpotDarkJourneyTest : SameSpotJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class SameSpotLargeTextJourneyTest : SameSpotJourney(dark = false, fontScale = 2f)

/**
 * The production reader on real files in the ordinary suite, where ATLAS does
 * not hold ACCESS_MEDIA_LOCATION (ViewerGpsRedactionTest asserts that): no
 * position is read at all, and the raw reason says why.
 */
@RunWith(AndroidJUnit4::class)
class SameSpotExifReaderDeniedTest {
    @get:Rule val fixtures = SameSpotMediaFixtures()

    @Test fun readerReadsNothingWithoutMediaLocationAccess() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("ordinary suite must run without location access", !hasMediaLocationAccess(context))
        val reader = ExifPhotoLocationReader(context)
        assertEquals(PhotoLocationRead.Unavailable("ACCESS_MEDIA_LOCATION not granted"),
            reader.read(fixtures.oiaNow))
    }
}

/**
 * Same reader with the grant, run only in the isolated #1460 location lane
 * (scripts/ci_android_upgrade_emulator.sh) after its explicit runtime request:
 * EXIF GPS is located through the original bytes, a photo without GPS is no
 * place, and 0,0 is never a place.
 */
@MediaLocationProbeOnly
@RunWith(AndroidJUnit4::class)
class GrantedSameSpotExifReaderTest {
    @get:Rule val fixtures = SameSpotMediaFixtures()

    @Test fun exifReaderReadsOnlyRealPositions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("isolated lane must hold location access", hasMediaLocationAccess(context))
        val reader = ExifPhotoLocationReader(context)
        val located = reader.read(fixtures.oiaNow)
        assertTrue("$located", located is PhotoLocationRead.Located)
        located as PhotoLocationRead.Located
        assertEquals(36.4618, located.coordinate.latitude, 1e-3)
        assertEquals(25.3753, located.coordinate.longitude, 1e-3)
        assertEquals(PhotoLocationRead.NoLocation, reader.read(fixtures.castleNow))
        assertEquals(PhotoLocationRead.NoLocation, reader.read(fixtures.nullIsland))
    }
}

abstract class SameSpotJourney(private val dark: Boolean, private val fontScale: Float) {
    private val fixtures = SameSpotMediaFixtures()
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    private val suffix get() = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"
    private var start by mutableStateOf("")
    private var layer by mutableStateOf<Pair<List<MediaRecord>, String>?>(null)

    @Test fun visitsOpenAboveTheViewerAndBackRestoresDetails() {
        val f = fixtures
        val answers = mapOf(
            f.oiaNow.uri to SameSpotResult(f.oiaNow.uri, f.oiaVisits, f.oiaVisits),
            f.fjordNow.uri to SameSpotResult(f.fjordNow.uri, f.fjordVisits, f.fjordVisits))
        val port = ViewerSameSpot(MutableStateFlow(0L), find = { answers[it.uri] },
            openVisit = { result, visit ->
                val here = f.all.first { it.uri == result.currentUri }
                layer = (result.visits + here) to visit.uri
            })
        start = f.oiaNow.uri
        compose.setContent {
            AtlasEvidenceHarness(edgeToEdge = true, dark = dark) {
                Box(Modifier.fillMaxSize()) {
                    GalleryViewer(f.library, start, sameSpot = port, onBack = {})
                    layer?.let { (items, uri) ->
                        GalleryViewer(items, uri,
                            topLabel = { "Same spot" to sameSpotMonthLabel(it.takenAtMillis) },
                            onBack = { layer = null })
                    }
                }
            }
        }

        // 01: three earlier visits in the chrome, above the filmstrip.
        compose.waitForNode(hasTestTag("atlas-same-spot-chrome"))
        compose.onNodeWithText(SAME_SPOT_TITLE).assertIsDisplayed()
        for (i in 0..2) compose.onNodeWithTag("atlas-same-spot-chrome-visit-$i")
            .assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithTag("atlas-same-spot-chrome-visit-0")
            .assertContentDescriptionContains("earlier visit", substring = true)
        assertInsideRoot("atlas-same-spot-chrome")
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        saveUiEvidence("same-spot-1774-$suffix-viewer-3-visits.png")

        // 02: the words open Details, where the section sits under the date.
        compose.onNodeWithTag("atlas-same-spot-chrome-words").performClick()
        compose.waitForNode(hasTestTag("atlas-details-same-spot"))
        compose.onNodeWithTag("atlas-details-same-spot-title")
            .assertContentDescriptionEquals("$SAME_SPOT_TITLE, 3 visits")
        assertTrue("the chrome line hides while Details is open",
            !compose.exists(hasTestTag("atlas-same-spot-chrome")))
        val dateTop = compose.onNodeWithTag("atlas-details-capture-date").fetchSemanticsNode().boundsInRoot.top
        val sectionTop = compose.onNodeWithTag("atlas-details-same-spot").fetchSemanticsNode().boundsInRoot.top
        assertTrue("section below the date", sectionTop > dateTop)
        scrollDetailsTo("atlas-details-same-spot-visit-0")
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        saveUiEvidence("same-spot-1774-$suffix-details-3-visits.png")
        val scrolledTop = compose.onNodeWithTag("atlas-details-same-spot").fetchSemanticsNode().boundsInRoot.top

        // 07: a visit opens above, labelled "Same spot", with the visits in its strip.
        compose.onNodeWithTag("atlas-details-same-spot-visit-0").performClick()
        compose.waitForNode(hasTestTag("atlas-viewer-top-label"))
        val sameSpotLabel = hasTestTag("atlas-viewer-top-label") and hasText("Same spot", substring = true)
        compose.awaitThat("the visit viewer shows its Same spot label") {
            runCatching { compose.onNode(sameSpotLabel).assertIsDisplayed() }.isSuccess
        }
        compose.onAllNodesWithTag("atlas-same-spot-chrome").assertCountEquals(0)
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        saveUiEvidence("same-spot-1774-$suffix-visit-open.png")

        // 08: Back returns to the photo with Details open where it was.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.awaitThat("visit viewer closed") { !compose.exists(hasTestTag("atlas-viewer-top-label")) }
        compose.waitForNode(hasTestTag("atlas-details-same-spot"))
        assertEquals(scrolledTop,
            compose.onNodeWithTag("atlas-details-same-spot").fetchSemanticsNode().boundsInRoot.top, 2f)
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        saveUiEvidence("same-spot-1774-$suffix-back-restored.png")

        // 05: close Details, then one tap hides the chrome and the line with it.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.awaitThat("Details closed") { !compose.exists(hasTestTag("atlas-viewer-details")) }
        compose.waitForNode(hasTestTag("atlas-same-spot-chrome"))
        compose.onNodeWithTag("atlas-main-pager").performTouchInput { click(center) }
        compose.awaitThat("chrome hidden") { !compose.exists(hasTestTag("atlas-same-spot-chrome")) }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        saveUiEvidence("same-spot-1774-$suffix-chrome-hidden.png")
        compose.onNodeWithTag("atlas-main-pager").performTouchInput { click(center) }
        compose.waitForNode(hasTestTag("atlas-same-spot-chrome"))

        // 06: zoom removes the line; the rest of the chrome stays.
        compose.onNodeWithTag("atlas-main-pager").performTouchInput { doubleClick(center) }
        compose.awaitThat("zoomed: no same-spot line") { !compose.exists(hasTestTag("atlas-same-spot-chrome")) }
        compose.onNodeWithTag("atlas-viewer-top-chrome").assertExists()
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        saveUiEvidence("same-spot-1774-$suffix-zoomed.png")
        compose.onNodeWithTag("atlas-main-pager").performTouchInput { doubleClick(center) }
        compose.waitForNode(hasTestTag("atlas-same-spot-chrome"))

        // 03: two earlier visits.
        compose.runOnIdle { start = f.fjordNow.uri }
        compose.waitForNode(hasTestTag("atlas-same-spot-chrome-visit-1"))
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        compose.waitForNode(hasTestTag("atlas-details-same-spot"))
        compose.onNodeWithTag("atlas-details-same-spot-title")
            .assertContentDescriptionEquals("$SAME_SPOT_TITLE, 2 visits")
        scrollDetailsTo("atlas-details-same-spot-visit-1")
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        saveUiEvidence("same-spot-1774-$suffix-details-2-visits.png")
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.awaitThat("Details closed") { !compose.exists(hasTestTag("atlas-viewer-details")) }

        // 04: no match: no line, no section, ordinary Details.
        compose.runOnIdle { start = f.castleNow.uri }
        compose.waitForNode(hasTestTag("atlas-viewer-details-open"))
        compose.waitForIdle()
        compose.onAllNodesWithTag("atlas-same-spot-chrome").assertCountEquals(0)
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        compose.waitForNode(hasTestTag("atlas-details-capture-date"))
        compose.onAllNodesWithTag("atlas-details-same-spot").assertCountEquals(0)
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()
        saveUiEvidence("same-spot-1774-$suffix-no-match.png")
    }

    private fun scrollDetailsTo(tag: String) {
        runCatching { compose.onNodeWithTag("atlas-details-content").performScrollToNode(hasTestTag(tag)) }
        compose.waitForIdle()
    }

    private fun assertInsideRoot(tag: String) {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        assertTrue("$tag $node inside $root", node.left >= root.left - 1 && node.right <= root.right + 1 &&
            node.bottom <= root.bottom + 1)
    }
}

/** Own JPEGs in MediaStore with synthetic EXIF GPS; removed after each test. */
class SameSpotMediaFixtures : TestRule {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val inserted = mutableListOf<Uri>()
    private val zone = ZoneId.systemDefault()
    lateinit var oiaNow: MediaRecord; lateinit var oiaVisits: List<MediaRecord>
    lateinit var fjordNow: MediaRecord; lateinit var fjordVisits: List<MediaRecord>
    lateinit var castleNow: MediaRecord; lateinit var nullIsland: MediaRecord
    lateinit var all: List<MediaRecord>
    /** What the viewer pages through: the three "now" photos. */
    lateinit var library: List<MediaRecord>

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            // Location access is never granted here: the ordinary suite stays denied,
            // and the isolated #1460 lane owns the only location grant.
            runCatching { automation.grantRuntimePermission(context.packageName, Manifest.permission.READ_MEDIA_IMAGES) }
            try {
                val oia = 36.4618 to 25.3753
                val fjord = 58.9864 to 6.1904
                oiaNow = insert("oia-now", at(2026, 12, 5, 18, 42), oia)
                oiaVisits = listOf(insert("oia-2019", at(2019, 8, 14), oia),
                    insert("oia-2022", at(2022, 5, 3), oia), insert("oia-2024", at(2024, 9, 29), oia))
                fjordNow = insert("fjord-now", at(2026, 8, 9, 11, 5), fjord)
                fjordVisits = listOf(insert("fjord-2021", at(2021, 7, 17), fjord),
                    insert("fjord-2023", at(2023, 6, 2), fjord))
                castleNow = insert("castle-now", at(2026, 8, 21, 16, 20), null)
                nullIsland = insert("castle-now", at(2026, 8, 22), 0.0 to 0.0, name = "SAMESPOT_NULL.jpg")
                library = listOf(oiaNow, fjordNow, castleNow)
                all = library + oiaVisits + fjordVisits
                base.evaluate()
            } finally {
                inserted.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
            }
        }
    }

    /** Degrees as the EXIF "d/1,m/1,s/10000" rational triple (platform ExifInterface has no setLatLong). */
    private fun exifDms(value: Double): String {
        val abs = kotlin.math.abs(value)
        val degrees = abs.toInt()
        val minutesFull = (abs - degrees) * 60.0
        val minutes = minutesFull.toInt()
        val seconds = Math.round((minutesFull - minutes) * 60.0 * 10_000.0)
        return "$degrees/1,$minutes/1,$seconds/10000"
    }

    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0) =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun insert(asset: String, taken: Long, gps: Pair<Double, Double>?,
                       name: String = "SAMESPOT_${asset.uppercase().replace('-', '_')}.jpg"): MediaRecord {
        val temp = File.createTempFile("same-spot", ".jpg", context.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("same-spot/$asset.jpg").use { input -> temp.outputStream().use { input.copyTo(it) } }
            if (gps != null) ExifInterface(temp.absolutePath).apply {
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, exifDms(gps.first))
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, if (gps.first >= 0) "N" else "S")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE, exifDms(gps.second))
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, if (gps.second >= 0) "E" else "W")
                saveAttributes()
            }
            val data = temp.readBytes()
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ATLAS-SameSpot-Fixture/")
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            inserted += uri
            requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(data) }
            check(context.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null) == 1)
            return MediaRecord(id = ContentUris.parseId(uri), uri = uri.toString(), name = name,
                relativePath = "Pictures/ATLAS-SameSpot-Fixture/", sizeBytes = data.size.toLong(),
                takenAtMillis = taken, isVideo = false, modifiedAtSeconds = taken / 1000,
                widthPixels = 900, heightPixels = 600)
        } finally {
            temp.delete()
        }
    }
}
