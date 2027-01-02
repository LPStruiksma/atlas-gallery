package nl.atlas.gallery

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.WindowInsets as PlatformWindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.ComposeTestRule
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.sampleOnFrames
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurealbums.AlbumLoadIssue
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * DESIGN-6 #136: real production composables with synthetic UI state.
 * The Photos partial-access case uses five test-owned MediaStore PNGs; this is
 * not a MainActivity permission-flow test. Every screenshot uses the S24+
 * 1080x2340 display rule. No personal data.
 */
private data class Design6InsetEvidence(
    val layoutAtUptimeMs: Long,
    val windowBoundsPx: String,
    val statusBarsPx: String,
    val navigationBarsPx: String,
    val systemBarsPx: String,
    val displayCutoutPx: String,
    val safeDrawingDp: String,
    val composeStatusBarsDp: String,
    val composeNavigationBarsDp: String,
    val contentBoundsDp: String
)

private fun ComposeTestRule.captureInsetEvidence(
    stage: String,
    read: () -> Design6InsetEvidence?
) {
    awaitWindowSettled()
    waitForIdle()
    // Sample the correlated Compose layout evidence on two additional display
    // frames. The shared wait above establishes a bounded, outcome-based
    // two-frame match for system-window size, keyboard, bars and cutout insets.
    val samples = sampleOnFrames(frames = 2) {
        SystemClock.uptimeMillis() to read()
    }
    val evidence = samples.map { (frameAt, value) ->
        checkNotNull(value) { "Design6 inset evidence missing at $stage frame $frameAt" }
    }
    check(evidence.distinct().size == 1) {
        "Design6 inset/content evidence changed across frames at $stage: $evidence"
    }
    samples.forEachIndexed { index, (frameAt, value) ->
        Log.i("ATLAS_DESIGN6_907",
            "stage=$stage frame=$index frameAtUptimeMs=$frameAt layout=$value")
    }
}

@RunWith(AndroidJUnit4::class)
class Design6QuietStatesEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun albumsEmptyDeniedAndRetryAreRenderedInBothThemes() {
        var dark by mutableStateOf(false)
        var issue by mutableStateOf<AlbumLoadIssue?>(null)
        var loading by mutableStateOf(false)
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)) {
                        AtlasAlbumsScreen(
                            albums = emptyList(),
                            sort = AlbumSort.RECENT, onSort = {},
                            onOpenAlbum = {},
                            mediaFilter = AlbumMediaFilter.ALL,
                            onMediaFilterChange = {},
                            isLoading = loading,
                            loadIssue = issue,
                            onOpenLibraryStatus = {},
                            onRetry = {})
                    }
                }
            }
        }
        for (theme in listOf(false, true)) {
            val mode = if (theme) "dark" else "light"
            compose.runOnIdle { dark = theme; issue = null; loading = false }
            compose.waitForIdle()
            compose.onNodeWithText("No albums yet").assertIsDisplayed()
            compose.onNodeWithTag("atlas-empty-action").assertDoesNotExist()
            assertQuietTitleCentred()
            saveUiEvidence("albums-136-empty-$mode.png")

            compose.runOnIdle { issue = AlbumLoadIssue.ACCESS_NOT_GRANTED }
            compose.waitForIdle()
            compose.onNodeWithText("Albums need photo access").assertIsDisplayed()
            // Centered content must remain visible in the bounded viewport.
            compose.onNodeWithText("Open settings").assertIsDisplayed()
            saveUiEvidence("albums-136-denied-$mode.png")

            compose.runOnIdle { issue = AlbumLoadIssue.READ_FAILED }
            compose.waitForIdle()
            compose.onNodeWithText("Couldn’t load albums").assertIsDisplayed()
            compose.onNodeWithText("Try again").assertIsDisplayed()
            saveUiEvidence("albums-136-error-$mode.png")

            // State 7: a load shows nothing for 300 ms, then one quiet line.
            compose.mainClock.autoAdvance = false
            compose.runOnIdle { issue = null; loading = true }
            compose.mainClock.advanceTimeBy(100L)
            compose.onNodeWithTag("atlas-quiet-loading").assertExists()
            compose.onNodeWithTag("atlas-quiet-loading-line").assertDoesNotExist()
            compose.mainClock.autoAdvance = true
            compose.waitUntil(5_000L) {
                compose.onAllNodesWithTag("atlas-quiet-loading-line")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Loading albums…").assertIsDisplayed()
            val header = compose.onNodeWithText("Albums").getBoundsInRoot()
            saveUiEvidence("albums-136-loading-$mode.png")

            // The load resolves to empty: the header does not move.
            compose.runOnIdle { loading = false }
            compose.waitForIdle()
            compose.onNodeWithText("No albums yet").assertIsDisplayed()
            val after = compose.onNodeWithText("Albums").getBoundsInRoot()
            assertEquals(header.top.value, after.top.value, 1f)
            saveUiEvidence("albums-136-loading-resolved-$mode.png")
        }
    }

    /** The shared quiet title sits in the horizontal centre of the screen. */
    private fun assertQuietTitleCentred() {
        val root = compose.onRoot().getBoundsInRoot()
        val title = compose.onNodeWithTag("atlas-quiet-title").getBoundsInRoot()
        assertEquals(((root.left + root.right) / 2).value,
            ((title.left + title.right) / 2).value, 1f)
    }

    @Test fun peopleNotScannedRestoringAndScanningAreRenderedInBothThemes() {
        var dark by mutableStateOf(false)
        var phase by mutableStateOf(FaceDiscoveryPhase.READY)
        var restoring by mutableStateOf(false)
        val epoch = "synthetic-design-6-grant"
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)) {
                        PeopleHomeScreen(
                            state = PeopleHomeUiState(
                                discovery = FaceDiscoveryUiState(
                                    phase = phase,
                                    processed = if (phase == FaceDiscoveryPhase.SCANNING) 3 else 0,
                                    eligible = if (phase == FaceDiscoveryPhase.SCANNING) 10 else 0,
                                    observedPermissionEpoch = epoch)),
                            currentPermissionEpoch = epoch,
                            restoring = restoring,
                            onOpenProfile = {},
                            onStartDiscovery = {})
                    }
                }
            }
        }
        for (theme in listOf(false, true)) {
            val mode = if (theme) "dark" else "light"
            compose.runOnIdle {
                dark = theme; phase = FaceDiscoveryPhase.READY; restoring = false
            }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-people-empty").assertIsDisplayed()
            compose.onNodeWithText("No people").assertIsDisplayed()
            saveUiEvidence("people-136-not-scanned-$mode.png")

            compose.runOnIdle { restoring = true }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-people-restoring").assertIsDisplayed()
            compose.onNodeWithTag("atlas-people-restoring-arc").assertExists()
            compose.onNodeWithText("Restoring people").assertIsDisplayed()
            compose.onNodeWithTag("atlas-people-empty").assertDoesNotExist()
            compose.onNodeWithText("Group faces into people").assertDoesNotExist()
            saveUiEvidence("people-136-restoring-$mode.png")

            // Restoration stays a separate truthful status when a scan is also
            // independently active; it never borrows the scanner's count.
            compose.runOnIdle { phase = FaceDiscoveryPhase.SCANNING }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-people-progress-line").assertExists()
            compose.onNodeWithTag("atlas-people-restoring").assertIsDisplayed()
            compose.onNodeWithText("Restoring people").assertIsDisplayed()
            saveUiEvidence("people-136-restoring-scanning-$mode.png")

            compose.runOnIdle {
                restoring = false
                phase = FaceDiscoveryPhase.SCANNING
            }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-people-progress").assertExists()
            // A thin progress line, no spinner wall; the centre just waits.
            compose.onNodeWithText("No people yet").assertExists()
            compose.onNodeWithText("Group faces into people").assertDoesNotExist()
            saveUiEvidence("people-136-scanning-$mode.png")

            compose.runOnIdle { phase = FaceDiscoveryPhase.FINISHED }
            compose.waitForIdle()
            compose.onNodeWithText("No people found").assertIsDisplayed()
            saveUiEvidence("people-136-no-faces-$mode.png")
        }
    }

    /** Invented records only: these URIs name no MediaStore row on the emulator. */
    private fun inventedMedia(count: Int, base: Long) = (0 until count).map { i ->
        MediaRecord(i.toLong(), "content://media/external/images/media/${base + i}",
            "Fictional frame ${i + 1}", "DCIM/ATLAS-TEST/", 100,
            1_700_000_000_000L - i * 3_600_000L, isVideo = false)
    }

    @Test fun photosEmptyAndPermissionAreRenderedInBothThemes() {
        var dark by mutableStateOf(false)
        var denied by mutableStateOf(false)
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)) {
                        if (denied) {
                            // Same arguments as MainActivity's Photos permission state.
                            AtlasEmptyState(
                                title = "Photos need access",
                                actionLabel = "Allow access",
                                onAction = {},
                                modifier = Modifier.testTag("atlas-photos-permission"))
                        } else {
                            AtlasTimelineGallery(
                                items = emptyList(),
                                sort = TimelineSort.NEWEST,
                                gridState = rememberLazyGridState(),
                                onOpen = {},
                                viewKey = "photos-136-empty")
                        }
                    }
                }
            }
        }
        for (theme in listOf(false, true)) {
            val mode = if (theme) "dark" else "light"
            compose.runOnIdle { dark = theme; denied = false }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-timeline-empty").assertExists()
            compose.onNodeWithText("No photos yet").assertIsDisplayed()
            saveUiEvidence("photos-136-empty-$mode.png")

            compose.runOnIdle { denied = true }
            compose.waitForIdle()
            compose.onNodeWithText("Photos need access").assertExists()
            compose.onNodeWithTag("atlas-empty-action").assertExists()
            compose.onNodeWithText("Allow access").assertExists()
            saveUiEvidence("photos-136-denied-$mode.png")
        }
    }

    @Test fun photosQuietLineHoldsTheContentAreaWhenMediaArrives() {
        var dark by mutableStateOf(false)
        var items by mutableStateOf<List<MediaRecord>>(emptyList())
        var insetEvidence by mutableStateOf<Design6InsetEvidence?>(null)
        val invented = inventedMedia(24, 913_600_000L)
        compose.setContent {
            val density = LocalDensity.current
            val densityScale = density.density
            val layoutDirection = LocalLayoutDirection.current
            val view = LocalView.current
            val safeDrawing = WindowInsets.safeDrawing
            val statusBars = WindowInsets.statusBars
            val navigationBars = WindowInsets.navigationBars
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)) {
                        AtlasTimelineGallery(
                            items = items,
                            sort = TimelineSort.NEWEST,
                            gridState = rememberLazyGridState(),
                            onOpen = {},
                            modifier = Modifier.fillMaxSize().testTag("photos-136-area")
                                .onGloballyPositioned { coordinates ->
                                    val root = view.rootView
                                    val windowLocation = IntArray(2)
                                    root.getLocationOnScreen(windowLocation)
                                    val platformInsets = view.rootWindowInsets
                                    val statusPx = platformInsets?.getInsets(
                                        PlatformWindowInsets.Type.statusBars())
                                    val navigationPx = platformInsets?.getInsets(
                                        PlatformWindowInsets.Type.navigationBars())
                                    val systemPx = platformInsets?.getInsets(
                                        PlatformWindowInsets.Type.systemBars())
                                    val cutoutPx = platformInsets?.getInsets(
                                        PlatformWindowInsets.Type.displayCutout())
                                    val bounds = coordinates.boundsInRoot()
                                    insetEvidence = Design6InsetEvidence(
                                        layoutAtUptimeMs = SystemClock.uptimeMillis(),
                                        windowBoundsPx = "${windowLocation[0]},${windowLocation[1]} ${root.width}x${root.height}",
                                        statusBarsPx = statusPx?.toString() ?: "unavailable",
                                        navigationBarsPx = navigationPx?.toString() ?: "unavailable",
                                        systemBarsPx = systemPx?.toString() ?: "unavailable",
                                        displayCutoutPx = cutoutPx?.toString() ?: "unavailable",
                                        safeDrawingDp = "${safeDrawing.getLeft(density, layoutDirection) / densityScale},${safeDrawing.getTop(density) / densityScale},${safeDrawing.getRight(density, layoutDirection) / densityScale},${safeDrawing.getBottom(density) / densityScale}",
                                        composeStatusBarsDp = "${statusBars.getLeft(density, layoutDirection) / densityScale},${statusBars.getTop(density) / densityScale},${statusBars.getRight(density, layoutDirection) / densityScale},${statusBars.getBottom(density) / densityScale}",
                                        composeNavigationBarsDp = "${navigationBars.getLeft(density, layoutDirection) / densityScale},${navigationBars.getTop(density) / densityScale},${navigationBars.getRight(density, layoutDirection) / densityScale},${navigationBars.getBottom(density) / densityScale}",
                                        contentBoundsDp = "${bounds.left / densityScale},${bounds.top / densityScale},${bounds.right / densityScale},${bounds.bottom / densityScale}"
                                    )
                                },
                            viewKey = "photos-136-jump")
                    }
                }
            }
        }
        val tolerance = 1f // dp; keep the acceptance invariant strict.
        for (theme in listOf(false, true)) {
            val mode = if (theme) "dark" else "light"
            // Reset to the quiet line in the current theme before measuring the
            // state immediately preceding the next theme change.
            compose.runOnIdle { items = emptyList() }
            compose.waitForIdle()
            compose.captureInsetEvidence("before-theme-$mode") { insetEvidence }

            compose.runOnIdle { dark = theme }
            compose.captureInsetEvidence("after-theme-before-media-$mode") { insetEvidence }
            val area = compose.onNodeWithTag("photos-136-area").getBoundsInRoot()
            val line = compose.onNodeWithTag("atlas-timeline-empty").getBoundsInRoot()
            // The quiet line sits at the centre of the measured content area.
            assertEquals(((area.top + area.bottom) / 2).value,
                ((line.top + line.bottom) / 2).value, 1f)
            assertEquals(((area.left + area.right) / 2).value,
                ((line.left + line.right) / 2).value, 1f)
            saveUiEvidence("photos-136-jump-before-$mode.png")

            compose.runOnIdle { items = invented }
            compose.waitUntil(30_000L) {
                compose.onAllNodesWithTag("atlas-timeline-grid")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-timeline-empty").assertDoesNotExist()
            compose.captureInsetEvidence("after-media-$mode") { insetEvidence }
            val loaded = compose.onNodeWithTag("photos-136-area").getBoundsInRoot()
            // Content arrives in the same box: nothing above or around it moved.
            assertTrue("content area moved: $area -> $loaded",
                kotlin.math.abs((loaded.top - area.top).value) <= tolerance &&
                    kotlin.math.abs((loaded.bottom - area.bottom).value) <= tolerance)
            saveUiEvidence("photos-136-jump-after-$mode.png")
        }
    }

    /**
     * State 1c: with Android's "selected photos" access the grid shows just the
     * selected photos. ATLAS adds no banner, label or prompt above them; changing
     * the selection is left to Android Settings. Invented records only.
     */
    @Test fun photosPartialAccessShowsTheSelectionWithNoBanner() {
        var dark by mutableStateOf(false)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val hadImagePermission = target.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) ==
            PackageManager.PERMISSION_GRANTED
        val fixtures = seedDesign6PhotosFixtures(target)
        try {
            // This test checks a selected-media UI state, not Android's permission
            // picker. Grant only the read permission needed to open our own rows.
            if (!hadImagePermission) {
                instrumentation.uiAutomation.grantRuntimePermission(
                    target.packageName, Manifest.permission.READ_MEDIA_IMAGES)
            }
            val selected = fixtures.records
            compose.setContent {
                Design6SystemBars(dark)
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing)) {
                            AtlasTimelineGallery(
                                items = selected,
                                sort = TimelineSort.NEWEST,
                                gridState = rememberLazyGridState(),
                                onOpen = {},
                                viewKey = "photos-136-partial")
                        }
                    }
                }
            }
            for (theme in listOf(false, true)) {
                val mode = if (theme) "dark" else "light"
                compose.runOnIdle { dark = theme }
                val gridShown = {
                    compose.waitUntil(30_000L) {
                        compose.onAllNodesWithTag("atlas-timeline-grid")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    // Require every provider-backed media tile, not merely the
                    // surrounding grid, before taking the evidence screenshot.
                    selected.forEach { media ->
                        compose.waitUntil(30_000L) {
                            compose.onAllNodesWithTag("atlas-timeline-media-${media.id}")
                                .fetchSemanticsNodes().isNotEmpty()
                        }
                    }
                    compose.waitForIdle()
                }
                gridShown()
                compose.onNodeWithTag("atlas-timeline-empty").assertDoesNotExist()
                compose.onNodeWithTag("atlas-quiet-title").assertDoesNotExist()
                for (banner in listOf("selected", "access", "Allow", "Manage", "more photos")) {
                    assertTrue("partial access shows a banner: $banner",
                        compose.onAllNodesWithText(banner, substring = true, ignoreCase = true)
                            .fetchSemanticsNodes().isEmpty())
                }
                saveUiEvidence("photos-136-partial-access-$mode.png", gridShown)
            }
        } finally {
            try {
                deleteDesign6PhotosFixtures(target, fixtures.uris)
            } finally {
                if (!hadImagePermission) {
                    instrumentation.uiAutomation.revokeRuntimePermission(
                        target.packageName, Manifest.permission.READ_MEDIA_IMAGES)
                }
            }
        }
    }

    private data class Design6PhotosFixtures(
        val records: List<MediaRecord>,
        val uris: List<Uri>
    )

    /** Five locally drawn PNGs; each MediaRecord names its real provider row. */
    private fun seedDesign6PhotosFixtures(target: Context): Design6PhotosFixtures {
        val resolver = target.contentResolver
        val uris = mutableListOf<Uri>()
        try {
            repeat(5) { index ->
                val bitmap = Bitmap.createBitmap(180, 120, Bitmap.Config.ARGB_8888)
                try {
                    val pixels = IntArray(180 * 120) { pixel ->
                        val x = pixel % 180
                        val y = pixel / 180
                        val band = (x / 30 + y / 30 + index) % 3
                        when (band) {
                            0 -> Color.rgb(28 + index * 24, 76 + y % 100, 150 + x % 90)
                            1 -> Color.rgb(190 - index * 18, 42 + x % 110, 50 + y % 120)
                            else -> Color.rgb(36 + y % 100, 150 + index * 16, 48 + x % 120)
                        }
                    }
                    bitmap.setPixels(pixels, 0, 180, 0, 0, 180, 120)
                    val bytes = ByteArrayOutputStream().use { output ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                            "Could not encode synthetic Design6 PNG #${index + 1}"
                        }
                        output.toByteArray()
                    }
                    val name = "ATLAS_Design6_1625_${index + 1}.png"
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-Design6-1625/")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                        put(MediaStore.Images.Media.DATE_TAKEN, 1_700_000_000_000L - index * 3_600_000L)
                    }
                    val uri = requireNotNull(resolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
                        "MediaStore insert returned null for synthetic Design6 row $name"
                    }
                    uris += uri // own the row before writing, so even a write failure cleans it
                    requireNotNull(resolver.openOutputStream(uri)) {
                        "MediaStore output stream was null for $uri"
                    }.use { it.write(bytes) }
                    val published = resolver.update(uri, ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }, null, null)
                    check(published == 1) {
                        "Publishing synthetic Design6 row failed: uri=$uri updated=$published"
                    }
                } finally {
                    bitmap.recycle()
                }
            }

            val records = uris.map { uri ->
                val columns = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.Images.Media.DATE_TAKEN,
                    MediaStore.MediaColumns.DATE_MODIFIED
                )
                val cursor = requireNotNull(resolver.query(uri, columns, null, null, null)) {
                    "MediaStore metadata query returned null for synthetic Design6 row $uri"
                }
                cursor.use {
                    check(it.moveToFirst()) { "Inserted synthetic Design6 row was not queryable: $uri" }
                    val record = MediaRecord(
                        id = it.getLong(0),
                        uri = uri.toString(),
                        name = it.getString(1),
                        relativePath = it.getString(2),
                        sizeBytes = it.getLong(3),
                        takenAtMillis = it.getLong(4),
                        isVideo = false,
                        modifiedAtSeconds = it.getLong(5)
                    )
                    // Decode through the exact content URI that AtlasTimelineGallery
                    // will consume, so a valid MediaStore row alone is insufficient.
                    val decoded = requireNotNull(resolver.openInputStream(uri)) {
                        "MediaStore input stream was null for $uri"
                    }.use { input ->
                        requireNotNull(BitmapFactory.decodeStream(input)) {
                            "Synthetic MediaStore PNG did not decode: $uri"
                        }
                    }
                    try {
                        check(decoded.width == 180 && decoded.height == 120) {
                            "Unexpected synthetic PNG dimensions for $uri: ${decoded.width}x${decoded.height}"
                        }
                    } finally {
                        decoded.recycle()
                    }
                    record
                }
            }
            check(records.size == 5 && records.map { it.uri }.toSet().size == 5) {
                "Design6 must seed five distinct MediaStore-backed PNG records; got ${records.size}"
            }
            return Design6PhotosFixtures(records, uris.toList())
        } catch (failure: Throwable) {
            uris.forEach { uri ->
                runCatching { resolver.delete(uri, null, null) }.onFailure(failure::addSuppressed)
            }
            throw failure
        }
    }

    /** Delete only the five exact URIs owned by this test, then prove they are absent. */
    private fun deleteDesign6PhotosFixtures(target: Context, uris: List<Uri>) {
        val resolver = target.contentResolver
        val cleanupFailures = mutableListOf<Throwable>()
        uris.forEach { uri ->
            try {
                val deleted = resolver.delete(uri, null, null)
                assertEquals("failed to delete synthetic MediaStore fixture $uri", 1, deleted)
                val cursor = requireNotNull(resolver.query(uri,
                    arrayOf(MediaStore.MediaColumns._ID), null, null, null)) {
                    "MediaStore cleanup verification query returned null for $uri"
                }
                cursor.use {
                    assertEquals("fixture cleanup left a MediaStore row: $uri", 0, it.count)
                }
            } catch (failure: Throwable) {
                cleanupFailures += failure
            }
        }
        if (cleanupFailures.isNotEmpty()) {
            val failure = AssertionError(
                "Synthetic Design6 MediaStore cleanup failed for ${cleanupFailures.size} URI(s)")
            cleanupFailures.forEach(failure::addSuppressed)
            throw failure
        }
    }

    @Test fun viewerDecodeErrorIsNamedAndNeighbourSwipeStillWorks() {
        var dark by mutableStateOf(false)
        val invented = inventedMedia(3, 913_610_000L)
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    GalleryViewer(invented, invented[0].uri, onBack = {})
                }
            }
        }
        fun awaitDecodeError() = compose.waitUntil(15_000L) {
            compose.onAllNodesWithTag("atlas-viewer-decode-error", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        for ((theme, next) in listOf(false to "2 of 3", true to "3 of 3")) {
            val mode = if (theme) "dark" else "light"
            compose.runOnIdle { dark = theme }
            awaitDecodeError()
            compose.waitForIdle()
            compose.onNodeWithText("Can’t open photo", useUnmergedTree = true).assertExists()
            saveUiEvidence("viewer-136-decode-error-$mode.png")

            // The failed page must not trap the user: a swipe still pages on.
            compose.onNodeWithTag("atlas-main-pager").performTouchInput { swipeLeft() }
            compose.waitUntil(10_000L) {
                compose.onAllNodesWithText(next).fetchSemanticsNodes().isNotEmpty()
            }
            awaitDecodeError()
        }
    }
}

/**
 * DESIGN-6 evidence: the app's own system bars for the theme under test
 * ([applyAtlasSystemBars]: page colour behind the bars, icon ink that reads on
 * it), so a route rendered on its own shows a legible status bar (#570 review).
 */
@androidx.compose.runtime.Composable
internal fun Design6SystemBars(dark: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        var context = view.context
        while (context is android.content.ContextWrapper && context !is android.app.Activity) {
            context = context.baseContext
        }
        (context as? android.app.Activity)?.let { applyAtlasSystemBars(it.window, dark) }
    }
}
