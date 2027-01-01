package nl.atlas.gallery

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.LocalDate
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureidentity.install.InstallFailure
import nl.atlas.gallery.featureidentity.install.InstallState
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.usageupload.UsageSharing
import nl.atlas.gallery.usageupload.UsageUploadState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ONE-4 (#1213): the pages of Settings, one level of Back each, and what their rows say and do. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SettingsPagesJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val state = AtlasSettingsState()
    private var scan by mutableStateOf<FaceDiscoveryUiState?>(FaceDiscoveryUiState(
        FaceDiscoveryPhase.SCANNING, eligible = 12_305, processed = 7_140))
    private var visual by mutableStateOf<VisualIndexStatus?>(VisualIndexStatus(true, true, 11_020, 12_305))
    private var visualOn by mutableStateOf<Boolean?>(true)
    private var swap by mutableStateOf<InstallState>(InstallState.NotInstalled)
    private var access by mutableStateOf(true)
    private var recording by mutableStateOf(true)
    private val upload = MutableStateFlow(UsageUploadState())
    private val sharing = UsageSharing(upload, MutableStateFlow(OwnTraceState.Idle),
        { upload.value = upload.value.copy(on = it) },
        { if (it.startsWith("github_pat_")) { upload.value = upload.value.copy(keySet = true); null } else "Not a key" },
        { upload.value = UsageUploadState(); null }, {}, {}, { _, _ -> null })

    @After fun reset() {
        SpeedTestSession.resetForTest()
        AtlasThemePreference.of(RuntimeEnvironment.getApplication()).choose(AtlasTheme.PHONE)
    }

    @Composable private fun Pages(state: AtlasSettingsState, dark: Boolean = false, font: Float = 1f) {
        AtlasGalleryTheme(dark = dark) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground) {
                    AtlasSettingsScreen(
                        scan = scan, onPauseScan = { calls += "pause" }, onResumeScan = { calls += "resume" },
                        onStartScan = { calls += "start" }, scanPhotoAccess = access, scanHasSavedOptIn = true,
                        visualIndexOn = visualOn, visualStatus = visual, versionName = "0.49.15",
                        onVisualIndex = { calls += "visual $it" }, onDeleteVisualIndex = { calls += "delete index" },
                        onDiagnostics = { calls += "status" }, state = state, onClose = { calls += "close" },
                        photoAccess = "All photos and videos", onPhotoAccess = { calls += "access" },
                        onLibraryInsights = { calls += "storage" }, onHidden = { calls += "hidden" },
                        onScanNow = { calls += "scan now" }.takeIf { access },
                        showDates = true, onShowDates = { calls += "dates $it" },
                        swapPerson = SwapPersonSetup(swap, 590_000_000L, { calls += "download" }, { calls += "cancel" }),
                        searchHistoryOn = true,
                        changelog = AtlasChangelog(listOf(AtlasChangelog.Release("0.49.15", 4915,
                            LocalDate.of(2026, 12, 30), listOf(AtlasChangelog.Group("feature", "New",
                                listOf("Settings has six groups, and a page for help and diagnostics.")),
                                AtlasChangelog.Group("fix", "Fixed", listOf("A long name no longer cuts the row.")))))),
                        peopleNumbers = { back -> PeopleNumbersPage(null, loaded = true, onBack = back) },
                        photoDetails = photoDetailsContent(120, 9, 1, mapOf(), java.util.Locale.UK),
                        onReadDiagnostics = { "ATLAS diagnostics\nversion 0.49.15\n" + "line of the report\n".repeat(60) },
                        onReadLastCrash = { "java.lang.IllegalStateException: synthetic\n" + "    at Atlas.line(Atlas.kt)\n".repeat(40) },
                        onRunSpeedTest = { _, _ -> "report" },
                        usageEnabled = recording, onUsageEnabled = { recording = it; calls += "record $it" },
                        usageHasData = false, usageSharing = sharing)
                }
            }
        }
    }

    private fun show(font: Float = 1f, dark: Boolean = false) = compose.setContent { Pages(state, dark, font) }
    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }
    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
    private fun value(tag: String) = compose.onNodeWithTag("$tag-value", useUnmergedTree = true)
    private fun switch(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.ToggleableState)

    @Test fun everyPageOpensFromItsRowAndBackIsOneLevel() {
        show()
        val paths = mapOf(
            SettingsPlace.BACK_UP_NAMES to listOf("atlas-settings-backup-names"),
            SettingsPlace.GESTURES to listOf("atlas-settings-gestures"),
            SettingsPlace.AI_EDIT to listOf("atlas-settings-ai-edit-open"),
            SettingsPlace.SWAP_PERSON to listOf("atlas-settings-swap-person"),
            SettingsPlace.WHATS_NEW to listOf("atlas-settings-whats-new"),
            SettingsPlace.HELP to listOf("atlas-settings-help"),
            SettingsPlace.REPORT to listOf("atlas-settings-help", "atlas-settings-report"),
            SettingsPlace.LAST_CRASH to listOf("atlas-settings-help", "atlas-settings-last-crash"),
            SettingsPlace.SPEED to listOf("atlas-settings-help", "atlas-settings-speed"),
            SettingsPlace.UPLOAD_KEY to listOf("atlas-settings-help", "atlas-settings-usage-upload"),
            SettingsPlace.PEOPLE_NUMBERS to listOf("atlas-settings-help", "atlas-people-numbers-open"),
            SettingsPlace.MISSING_DETAILS to listOf("atlas-settings-help", "atlas-people-details"))
        assertEquals("every page is in the list", SettingsPlace.entries.toSet() - SettingsPlace.MAIN, paths.keys)
        for ((place, rows) in paths) {
            rows.forEach(::tap)
            assertEquals(place, state.place)
            assertFalse("$place replaces Settings", exists("atlas-settings-screen"))
            repeat(rows.size) { back() }
            assertEquals("Back from $place", SettingsPlace.MAIN, state.place)
            assertTrue(exists("atlas-settings-screen"))
        }
        assertEquals("no page closed Settings itself", emptyList<String>(), calls)
        compose.onNodeWithTag("atlas-header-back").performClick()
        assertEquals(listOf("close"), calls)
    }

    @Test fun bothLongPagesKeepTheirPlaceAndANewVisitStartsAtTheTop() {
        show()
        tap("atlas-settings-help")
        val main = state.mainScroll.value
        assertTrue("Settings was scrolled", main > 0)
        tap("atlas-people-numbers-open")
        val help = state.helpScroll.value
        back()
        assertEquals(help, state.helpScroll.value)
        back()
        assertEquals(main, state.mainScroll.value)
        // The name of the page stands in the bar now that the headline has passed.
        compose.onNodeWithTag("atlas-header-title").assertTextEquals("Settings")
        compose.runOnIdle { state.reset() }
        compose.waitForIdle()
        assertEquals(0, state.mainScroll.value)
    }

    @Test fun thePageAndItsPlaceSurviveANewProcess() {
        val restore = StateRestorationTester(compose)
        var held: AtlasSettingsState? = null
        restore.setContent { Pages(rememberAtlasSettingsState().also { held = it }) }
        tap("atlas-settings-help")
        val main = held!!.mainScroll.value
        tap("atlas-settings-last-crash")
        restore.emulateSavedInstanceStateRestore()
        assertTrue(exists("atlas-settings-last-crash-text"))
        back()
        assertTrue(exists("atlas-settings-help-screen"))
        back()
        assertEquals(main, held!!.mainScroll.value)
    }

    @Test fun theFaceSwitchStartsPausesAndGoesOn() {
        show()
        val row = "atlas-settings-face-scanning"
        value(row).assertTextEquals("Finding faces, 7,140 of 12,305")
        for ((phase, on, call) in listOf(
            Triple(FaceDiscoveryPhase.READY, false, "start"),
            Triple(FaceDiscoveryPhase.PAUSED, false, "resume"),
            Triple(FaceDiscoveryPhase.QUEUED, true, "pause"),
            Triple(FaceDiscoveryPhase.WAITING_FOR_CHARGER, true, "pause"),
            Triple(FaceDiscoveryPhase.FINISHED, true, "pause"),
            Triple(FaceDiscoveryPhase.FAILED, false, "start"))) {
            scan = FaceDiscoveryUiState(phase)
            compose.waitForIdle()
            assertEquals("$phase", if (on) ToggleableState.On else ToggleableState.Off, switch(row))
            calls.clear()
            tap(row)
            assertEquals("$phase", listOf(call), calls)
        }
        // Nothing to switch yet: it shows the saved choice.
        scan = null
        compose.waitForIdle()
        assertEquals(ToggleableState.On, switch(row))
        compose.onNodeWithTag(row).assertIsNotEnabled()
        value(row).assertTextEquals("Restoring…")
        access = false
        compose.waitForIdle()
        compose.onNodeWithTag(row).assertIsNotEnabled()
        value(row).assertTextEquals("Needs photo access")
        compose.onNodeWithTag("atlas-settings-scan-now").assertIsNotEnabled()
        value("atlas-settings-scan-now").assertTextEquals("Needs photo access")
    }

    @Test fun theVisualSwitchAsksForGroupingFirstAndOffersToDelete() {
        show()
        val row = "atlas-people-visual-index"
        value(row).assertTextEquals("Building, 11,020 of 12,305")
        assertFalse(exists("atlas-visual-index-delete"))
        tap(row)
        assertEquals(listOf("visual false"), calls)
        visualOn = false
        visual = VisualIndexStatus(false, true, mayDelete = true)
        compose.waitForIdle()
        tap("atlas-visual-index-delete")
        assertEquals("delete index", calls.last())
        visual = VisualIndexStatus(false, false)
        scan = FaceDiscoveryUiState(FaceDiscoveryPhase.READY)
        compose.waitForIdle()
        compose.onNodeWithTag(row).assertIsNotEnabled()
        value(row).assertTextEquals("Turn on Group faces into people first.")
    }

    @Test fun withoutAKeyTheUploadSwitchAsksForOneFirst() {
        show()
        state.open(SettingsPlace.HELP)
        compose.waitForIdle()
        tap("atlas-settings-usage-upload")
        tap("atlas-usage-key-save")
        compose.onNodeWithTag("atlas-usage-key-message", useUnmergedTree = true).assertTextEquals("Not a key")
        tap("atlas-usage-key-cancel")
        assertFalse("Cancel leaves it off", upload.value.on)
        tap("atlas-settings-usage-upload")
        compose.onNodeWithTag("atlas-usage-key-field").performTextInput("github_pat_SYNTHETIC0000000000")
        tap("atlas-usage-key-save")
        assertTrue(upload.value.on && upload.value.keySet)
        assertEquals(SettingsPlace.HELP, state.place)
        value("atlas-settings-usage-upload-key").assertTextEquals("Set")
    }

    /** Recording may be off while the upload stays on: only turning the upload on records again. */
    @Test fun aNewKeyLeavesRecordingAsItIs() {
        recording = false
        show()
        state.open(SettingsPlace.HELP)
        compose.waitForIdle()
        tap("atlas-settings-usage-upload")
        fun save(key: String) {
            compose.onNodeWithTag("atlas-usage-key-field").performTextInput(key)
            tap("atlas-usage-key-save")
        }
        save("github_pat_SYNTHETIC0000000000")
        assertEquals("the upload needs something to send", listOf("record true"), calls)
        recording = false
        calls.clear()
        compose.waitForIdle()
        tap("atlas-settings-usage-upload-key")
        save("github_pat_SYNTHETIC1111111111")
        assertEquals(SettingsPlace.HELP, state.place)
        assertTrue(upload.value.on)
        assertEquals(emptyList<String>(), calls)
        assertFalse(recording)
    }

    @Test fun swapPersonSaysWhereItsDownloadIs() {
        show()
        val row = "atlas-settings-swap-person"
        value(row).assertTextEquals("Not downloaded")
        tap(row)
        tap("atlas-settings-swap-download")
        assertEquals(listOf("download"), calls)
        swap = InstallState.Downloading(120_000_000L, 590_000_000L)
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-settings-swap-state").assertTextContains("Downloading, ", substring = true)
        tap("atlas-settings-swap-cancel")
        assertEquals("cancel", calls.last())
        for (reason in InstallFailure.entries) {
            swap = InstallState.Failed(reason)
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-settings-swap-download-problem", useUnmergedTree = true)
                .assertTextEquals(swapPersonProblem(reason))
        }
        swap = InstallState.Installed
        back()
        value(row).assertTextEquals("Ready")
        swap = InstallState.Blocked
        compose.waitForIdle()
        assertFalse(exists(row))
    }

    @Test fun nothingIsCutAtDoubleTextSize() {
        show(font = 2f)
        for (place in SettingsPlace.entries - SettingsPlace.AI_EDIT) {
            compose.runOnIdle { state.open(place) }
            compose.waitForIdle()
            val cut = compose.onAllNodes(androidx.compose.ui.test.hasText("", substring = true), useUnmergedTree = true)
                .fetchSemanticsNodes().mapNotNull { node ->
                    val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                    layouts.singleOrNull()?.takeIf { layout ->
                        layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized)
                    }?.layoutInput?.text?.text
                }
            assertEquals("cut on $place", emptyList<String>(), cut)
        }
    }

    // --- Pictures for the reviewer: the whole window, so a sheet is in it too.

    private fun shot(name: String) {
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "one4-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }

    private fun shots(look: String, font: Float = 1f, dark: Boolean = false) {
        show(font, dark)
        shot("main-top-$look")
        compose.onNodeWithTag("atlas-settings-video-autoplay").performScrollTo()
        shot("main-middle-$look")
        tap("atlas-settings-theme")
        shot("theme-$look")
        compose.onNodeWithTag("one2-view-close").performClick()
        compose.onNodeWithTag("atlas-settings-help").performScrollTo()
        shot("main-end-$look")
        for (place in SettingsPlace.entries - SettingsPlace.MAIN - SettingsPlace.AI_EDIT) {
            compose.runOnIdle { state.open(place) }
            shot("${place.name.lowercase().replace('_', '-')}-$look")
        }
        compose.runOnIdle { state.open(SettingsPlace.HELP) }
        compose.onNodeWithTag("atlas-settings-how-people-works").performScrollTo()
        shot("help-end-$look")
    }

    @Test fun picturesLight() = shots("light")
    @Test fun picturesDark() = shots("dark", dark = true)
    @Test fun picturesLargeText() = shots("font200", font = 2f)
    @Test @Config(qualifiers = "w780dp-h360dp-land-480dpi") fun pictureLandscape() {
        show()
        shot("main-top-landscape")
    }
}
