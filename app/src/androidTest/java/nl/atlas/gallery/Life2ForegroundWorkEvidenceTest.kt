package nl.atlas.gallery

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.work.ManualPeopleScanScheduler
import nl.atlas.gallery.featureface.work.ManualPeopleScanWorker
import nl.atlas.gallery.featureface.work.ManualScanNotificationState
import nl.atlas.gallery.featureface.work.manualScanProgressLine
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.testShell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * LIFE-2 (#1794): S24+ rendered evidence for active user-initiated Scan now and
 * Run speed test rows (light, dark, 200% font, 48 dp Stop target, denied
 * notification notice) plus WorkRequest contract checks on Android.
 * Declared in scripts/ui-evidence.d/1794-life2-foreground.txt.
 */
@RunWith(AndroidJUnit4::class)
class Life2ForegroundUiEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @After fun cleanup() {
        SpeedTestSession.resetForTest()
    }

    @Test fun activeManualScanAndSpeedTestRenderWithStopAndDeniedNoticeAcrossThemesAnd200Font() {
        var dark by mutableStateOf(false)
        var fontScale by mutableFloatStateOf(1f)
        var showPeople by mutableStateOf(true)
        var notificationDenied by mutableStateOf(false)
        var manualStopped = false
        val releaseSpeed = CompletableDeferred<Unit>()
        val epoch = "synthetic-life2-1794"
        val locale = Locale.US

        compose.runOnIdle { SpeedTestSession.resetForTest() }
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                            if (showPeople) {
                                PeopleHomeScreen(
                                    state = PeopleHomeUiState(
                                        discovery = FaceDiscoveryUiState(
                                            phase = FaceDiscoveryPhase.SCANNING,
                                            processed = 12_340,
                                            eligible = 271_000,
                                            observedPermissionEpoch = epoch
                                        )
                                    ),
                                    currentPermissionEpoch = epoch,
                                    onOpenProfile = {},
                                    onScanNow = {},
                                    manualScanActive = true,
                                    manualScanStopping = false,
                                    manualNotificationDenied = notificationDenied,
                                    onStopManualScan = { manualStopped = true }
                                )
                            } else {
                                AtlasSettingsScreen(
                                    scanPhase = FaceDiscoveryPhase.SCANNING,
                                    onPauseScan = null,
                                    onResumeScan = null,
                                    visualIndexOn = null,
                                    showPhotoDetails = false,
                                    versionName = "synthetic",
                                    onVisualIndex = {},
                                    onPeopleNumbers = {},
                                    onPhotoDetails = {},
                                    onImportV4 = {},
                                    onLinkV4 = {},
                                    onDiagnostics = {},
                                    scanHasSavedOptIn = true,
                                    onScanNow = {},
                                    manualScanActive = true,
                                    manualScanStopping = false,
                                    manualScanProgress = manualScanProgressLine(12_340, 271_000, locale),
                                    manualNotificationDenied = notificationDenied,
                                    onStopManualScan = { manualStopped = true },
                                    onRunSpeedTest = { progress, _ ->
                                        progress(2, 17, "Read photo library")
                                        releaseSpeed.await()
                                        SpeedTestReport.HEADER + "\nTotal: 1.0 s\n"
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 1. People screen light & dark at 100%, then 200% font with denied notification.
        compose.runOnIdle { dark = false; fontScale = 1f; showPeople = true; notificationDenied = false }
        compose.awaitThat("People Stop shown") { compose.exists(hasTestTag("atlas-people-scan-stop")) }
        assertTrue(compose.onNodeWithTag("atlas-people-scan-stop").getUnclippedBoundsInRoot().let {
            it.bottom - it.top >= 47.dp
        })
        saveUiEvidence("life2-1794-people-scan-light.png")

        compose.runOnIdle { dark = true }
        compose.waitForIdle()
        saveUiEvidence("life2-1794-people-scan-dark.png")

        compose.runOnIdle { dark = false; fontScale = 2f; notificationDenied = true }
        compose.awaitThat("People denied notice shown") {
            compose.exists(hasTestTag("atlas-people-notification-denied"))
        }
        val stopBounds200 = compose.onNodeWithTag("atlas-people-scan-stop").getUnclippedBoundsInRoot()
        val statusBounds200 = compose.onNodeWithTag("atlas-people-status").getUnclippedBoundsInRoot()
        assertTrue("200% font Stop sits on its own line below wrapped status", stopBounds200.top >= statusBounds200.bottom - 2.dp)
        saveUiEvidence("life2-1794-people-scan-font200-light.png")

        // Verify tapping Stop triggers the callback.
        compose.tap(hasTestTag("atlas-people-scan-stop"))
        compose.runOnIdle { assertTrue(manualStopped) }

        // 2. Settings screen: start speed test, verify active manual scan + speed test Stop + denied notice.
        compose.runOnIdle { dark = false; fontScale = 1f; showPeople = false; notificationDenied = true }
        compose.awaitThat("Settings Scan now Stop shown") {
            compose.exists(hasTestTag("atlas-settings-scan-stop"))
        }
        compose.onNodeWithTag("atlas-settings-speed-test").performScrollTo()
        compose.tap(hasTestTag("atlas-settings-speed-test"))
        compose.awaitThat("Speed test Stop shown") {
            compose.exists(hasTestTag("atlas-settings-speed-test-cancel"))
        }
        compose.onNodeWithTag("atlas-settings-scan-now").performScrollTo()
        compose.waitForIdle()
        saveUiEvidence("life2-1794-settings-active-light.png")

        compose.runOnIdle { dark = true }
        compose.onNodeWithTag("atlas-settings-speed-test-cancel").performScrollTo()
        compose.waitForIdle()
        saveUiEvidence("life2-1794-settings-active-dark.png")

        compose.runOnIdle { fontScale = 2f }
        compose.onNodeWithTag("atlas-settings-speed-test-cancel").performScrollTo()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Stop").fetchSemanticsNodes().isNotEmpty())
        saveUiEvidence("life2-1794-settings-active-font200-dark.png")

        compose.runOnIdle { releaseSpeed.complete(Unit) }
        compose.awaitThat("Speed test finished") {
            compose.exists(hasTestTag("atlas-settings-speed-test-copy"))
        }

        // 3. Expedited WorkRequest assertions on Android runtime.
        assertTrue(ManualPeopleScanScheduler.request().workSpec.expedited)
        assertFalse(ManualPeopleScanScheduler.request().workSpec.constraints.requiresCharging())
        assertTrue(SpeedTestWorkScheduler.request().workSpec.expedited)
    }
}

/**
 * Shared System UI notification shade capture for LIFE-2 foreground workers,
 * matching [InstallNotificationJourney] (#1782) so teardown always collapses the shade.
 */
abstract class Life2NotificationShadeJourney(private val dark: Boolean) {
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(DisplayPrefsRule(dark, 1f))

    protected val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    protected val manager: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    protected fun postAndCapture(notificationId: Int, notification: android.app.Notification, filename: String, vararg texts: String) {
        testShell("pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}")
        check(manager.areNotificationsEnabled()) { "notifications still disabled after pm grant" }
        assertEquals("Lapis accent", ForegroundWorkSupport.accentColor, notification.color)
        manager.notify(notificationId, notification)
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (manager.activeNotifications.none { it.id == notificationId }) {
            check(SystemClock.uptimeMillis() < deadline) {
                "notification $notificationId never became active"
            }
            runCatching { interactiveUiAutomation().waitForIdle(100, 500) }
        }
        try {
            saveUiEvidence(filename) { awaitShadeText(*texts) }
        } finally {
            collapseShade()
            manager.cancel(notificationId)
        }
    }

    private companion object {
        const val TAG = "ATLAS_LIFE2_EVIDENCE"
        const val SYSTEM_UI = "com.android.systemui"
        const val REASK_MS = 2_000L

        data class SeenWindow(val type: Int, val title: String, val pkg: String, val bounds: Rect, val texts: List<String>)

        fun windows(): List<SeenWindow> {
            val out = mutableListOf<SeenWindow>()
            runCatching {
                interactiveUiAutomation().windows.forEach { w ->
                    val root = w.root
                    val texts = buildList { collect(root, this, 0) }
                    out += SeenWindow(
                        w.type, w.title?.toString() ?: "-", root?.packageName?.toString() ?: "?",
                        Rect().also { w.getBoundsInScreen(it) }, texts
                    )
                }
            }
            return out
        }

        fun shadeWindow(seen: List<SeenWindow>): SeenWindow? {
            val tallest = seen.maxOfOrNull { it.bounds.height() } ?: return null
            return seen.firstOrNull { w ->
                w.pkg == SYSTEM_UI && (
                    w.title.replace(" ", "").contains("notificationshade", ignoreCase = true) ||
                        (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && w.bounds.height() * 2 >= tallest)
                    )
            }
        }

        fun awaitShadeText(vararg texts: String) {
            val deadline = SystemClock.uptimeMillis() + 15_000L
            var asks = 0
            var lastAsk = 0L
            while (true) {
                if (asks == 0 || (shadeWindow(windows()) == null && SystemClock.uptimeMillis() - lastAsk >= REASK_MS)) {
                    testShell("cmd statusbar expand-notifications")
                    asks++
                    lastAsk = SystemClock.uptimeMillis()
                    runCatching { interactiveUiAutomation().waitForIdle(100, 1_000) }
                }
                val seen = windows()
                if (shadeWindow(seen) != null) {
                    val shadeTexts = seen.filter { it.pkg == SYSTEM_UI }.flatMap { it.texts }
                    if (texts.all { t -> shadeTexts.any { it.contains(t) } }) return
                }
                if (SystemClock.uptimeMillis() > deadline) {
                    error("LIFE-2 shade never showed ${texts.toList()} after $asks requests; windows=$seen")
                }
                runCatching { interactiveUiAutomation().waitForIdle(100, 1_000) }
            }
        }

        fun collapseShade() {
            val deadline = SystemClock.uptimeMillis() + 10_000L
            var asks = 0
            var lastAsk = 0L
            while (true) {
                if (asks == 0 || SystemClock.uptimeMillis() - lastAsk >= REASK_MS) {
                    testShell("cmd statusbar collapse")
                    asks++
                    lastAsk = SystemClock.uptimeMillis()
                }
                runCatching { interactiveUiAutomation().waitForIdle(100, 1_000) }
                if (shadeWindow(windows()) == null || SystemClock.uptimeMillis() > deadline) {
                    if (shadeWindow(windows()) != null) Log.w(TAG, "shade did not confirm collapse")
                    return
                }
            }
        }

        fun collect(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
            if (node == null || depth > 40) return
            node.text?.let { out += it.toString() }
            node.contentDescription?.let { out += it.toString() }
            for (i in 0 until node.childCount) collect(node.getChild(i), out, depth + 1)
        }
    }
}

@RunWith(AndroidJUnit4::class)
class Life2NotificationLightEvidenceTest : Life2NotificationShadeJourney(dark = false) {
    @Test fun manualScanNotificationShowsFindingFacesAndStopInShade() {
        val cancel = WorkManager.getInstance(context).createCancelPendingIntent(UUID.randomUUID())
        val notification = ManualPeopleScanWorker.buildNotification(
            context,
            ManualScanNotificationState(processed = 12_340, total = 271_000),
            cancel,
            Locale.US
        )
        postAndCapture(
            80320,
            notification,
            "life2-1794-shade-scan-light.png",
            "Finding faces", "12,340 of 271,000", "Stop"
        )
    }
}

@RunWith(AndroidJUnit4::class)
class Life2NotificationDarkEvidenceTest : Life2NotificationShadeJourney(dark = true) {
    @Test fun speedTestNotificationShowsStepAndStopInShade() {
        val cancel = WorkManager.getInstance(context).createCancelPendingIntent(UUID.randomUUID())
        val notification = SpeedTestWorker.buildNotification(
            context,
            SpeedTestNotificationState(step = 2, steps = 17),
            cancel
        )
        postAndCapture(
            80321,
            notification,
            "life2-1794-shade-speed-dark.png",
            "Running speed test", "Step 2 of 17", "Stop"
        )
    }
}
