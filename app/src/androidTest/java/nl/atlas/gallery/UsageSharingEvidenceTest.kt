package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.usageupload.UsageSharing
import nl.atlas.gallery.usageupload.UsageUploadPrivacy
import nl.atlas.gallery.usageupload.UsageUploadState
import nl.atlas.gallery.usageupload.UsageUploadStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * USAGE-2 (#2160): the daily upload and trace rows in Settings, in the brief's state matrix at the
 * S24+ size, then the two parts only a device has: the Keystore round trip and one real trace.
 * Callbacks of the renders are fakes; nothing is uploaded. Renders: scripts/ui-evidence.d/2160-usage-2.txt.
 */
@RunWith(AndroidJUnit4::class)
class UsageSharingEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var recordingUsage by mutableStateOf(false)
    private val upload = MutableStateFlow(UsageUploadState())
    private val trace = MutableStateFlow<OwnTraceState>(OwnTraceState.Idle)
    private val savedKeys = mutableListOf<String>()
    private var shares = 0

    private val sharing = UsageSharing(upload, trace,
        setUploadOn = { on -> upload.value = upload.value.copy(on = on, lastFailure = null) },
        saveKey = { key ->
            if (UsageUploadStore.normalizeKey(key) == null) "Not a GitHub key. Copy it again: letters, digits and _ only."
            else { savedKeys += key; upload.value = upload.value.copy(keySet = true); null }
        },
        removeKey = { upload.value = upload.value.copy(keySet = false); null },
        startTrace = { trace.value = OwnTraceState.Recording(android.os.SystemClock.elapsedRealtime() - 12_000) },
        stopTrace = { trace.value = OwnTraceState.Finishing },
        shareTrace = { _, _ -> shares++; null })

    private fun show() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
                        contentColor = MaterialTheme.colorScheme.onBackground) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                            AtlasSettingsScreen(
                                scanPhase = null, onPauseScan = null, onResumeScan = null,
                                visualIndexOn = null, showPhotoDetails = false,
                                versionName = "0.0.0-test", onVisualIndex = {},
                                onPeopleNumbers = {}, onPhotoDetails = {}, onImportV4 = {},
                                onLinkV4 = {}, onDiagnostics = {},
                                usageEnabled = recordingUsage, usageHasData = true,
                                onUsageEnabled = { recordingUsage = it }, usageSharing = sharing)
                        }
                    }
                }
            }
        }
        compose.waitForNode(hasTestTag("atlas-settings-advanced"))
        compose.tap(hasTestTag("atlas-settings-advanced"))
        compose.waitForNode(hasTestTag("atlas-settings-usage-upload"))
    }

    private fun shot(name: String, last: String = "atlas-settings-trace") {
        compose.onNodeWithTag("atlas-settings-usage-upload").performScrollTo()
        compose.onNodeWithTag(last).performScrollTo().assertIsDisplayed()
        compose.waitForIdle()
        val root = compose.onNodeWithTag("atlas-settings-screen").fetchSemanticsNode().boundsInRoot
        for (tag in listOf("atlas-settings-usage-upload", "atlas-settings-trace")) {
            val b = compose.onNodeWithTag(tag).fetchSemanticsNode().size
            assertTrue("$tag under 48 dp: $b", b.height >= 48f * compose.density.density - 1f)
            assertTrue("$tag wider than the screen: $b in $root", b.width <= root.width + 1f)
        }
        saveUiEvidence("usage-2-$name.png")
    }

    @Test fun uploadStates() {
        show()
        compose.onNodeWithTag("atlas-settings-usage-upload").assertIsOff()
        shot("off-light")

        // On without a key asks for it first; Cancel leaves the upload off.
        compose.tap(hasTestTag("atlas-settings-usage-upload"))
        compose.awaitThat("the key dialog") { compose.exists(hasTestTag("atlas-usage-key-field")) }
        compose.typeText(hasTestTag("atlas-usage-key-field"), "not a key", KeyboardAfter.Shown)
        compose.assertAboveKeyboard(hasTestTag("atlas-usage-key-save"))
        saveUiEvidence("usage-2-key-dialog-keyboard-light.png")
        compose.tap(hasTestTag("atlas-usage-key-save"))
        compose.waitForNode(hasText("Not a GitHub key. Copy it again: letters, digits and _ only."))
        compose.tap(hasTestTag("atlas-usage-key-cancel"))
        compose.awaitThat("the key dialog to close") { !compose.exists(hasTestTag("atlas-usage-key-field")) }
        compose.onNodeWithTag("atlas-settings-usage-upload").assertIsOff()
        assertTrue(savedKeys.isEmpty())

        // A saved key turns the upload on, and usage recording with it.
        compose.tap(hasTestTag("atlas-settings-usage-upload"))
        compose.awaitThat("the key dialog again") { compose.exists(hasTestTag("atlas-usage-key-field")) }
        compose.typeText(hasTestTag("atlas-usage-key-field"), "github_pat_SYNTHETIC0000000000")
        compose.tap(hasTestTag("atlas-usage-key-save"))
        compose.awaitThat("the upload to be on") { upload.value.on && !compose.exists(hasTestTag("atlas-usage-key-field")) }
        compose.onNodeWithTag("atlas-settings-usage-upload").assertIsOn()
        compose.runOnIdle { assertTrue("daily counts are recorded too", recordingUsage) }
        compose.onNodeWithTag("atlas-settings-usage-upload-status").performScrollTo()
            .assertTextContains("Waiting for Wi-Fi and charging")
        shot("on-waiting-light")

        compose.runOnIdle { upload.value = upload.value.copy(lastOkMs = 1_797_822_720_000L); dark = true }
        shot("on-last-upload-dark")
        compose.runOnIdle { upload.value = upload.value.copy(lastFailure = "HTTP 401 Bad credentials") }
        compose.onNodeWithTag("atlas-settings-usage-upload-status").performScrollTo()
            .assertTextContains("Upload failed: HTTP 401 Bad credentials")
        shot("failed-dark")
        compose.runOnIdle { fontScale = 2f }
        shot("failed-font200-dark")
        compose.runOnIdle { dark = false }
        shot("failed-font200-light")
    }

    @Test fun traceStates() {
        show()
        compose.tap(hasTestTag("atlas-settings-trace"))
        compose.awaitThat("the recording seconds") { compose.exists(hasText("Recording trace…", substring = true)) }
        shot("trace-recording-light", last = "atlas-settings-trace-stop")
        compose.tap(hasTestTag("atlas-settings-trace-stop"))
        compose.runOnIdle { assertEquals(OwnTraceState.Finishing, trace.value) }
        compose.runOnIdle { trace.value = OwnTraceState.Ready(File("trace-031204.perfetto-trace.gz")) }
        compose.awaitThat("the share sheet callback") { shares == 1 }
        shot("trace-ready-light", last = "atlas-settings-trace-share")
        compose.tap(hasTestTag("atlas-settings-trace-share")) { shares == 2 }
        compose.runOnIdle { trace.value = OwnTraceState.Failed("Android profiling error 2 (rate limit, this app)") }
        shot("trace-failed-light")
        compose.runOnIdle { trace.value = OwnTraceState.Unsupported; dark = true }
        shot("trace-unsupported-dark")
    }

    @Test fun keyRoundTripsThroughTheKeystoreAndNeverTouchesPlainStorage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = UsageUploadStore.get(context)
        val key = "github_pat_SYNTHETICKEY00000000"
        try {
            store.saveKey(key)
            assertEquals(key, store.key())
            assertTrue(store.state.value.keySet)
            assertFalse(store.diagnostics().contains(key))
            val holding = context.dataDir.walkTopDown().onEnter { it.name != "cache" && it.name != "code_cache" }
                .filter { it.isFile && it.length() < 1_000_000 }
                .filter { String(it.readBytes(), Charsets.ISO_8859_1).contains(key) }.toList()
            assertTrue("key in plain storage: $holding", holding.isEmpty())
        } finally { store.removeKey() }
        assertNull(store.key())
        assertFalse(store.state.value.keySet)
    }

    /** Android's own recorder on this device: the file is a trace, it opens, and it names no photo. */
    @Test fun recordsARealTraceOfThisProcess() {
        show()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        OwnTraceCapture.start(context)
        val started = android.os.SystemClock.elapsedRealtime()
        compose.awaitThat("three seconds of recording", timeoutMs = 10_000) {
            compose.runOnIdle { fontScale = if (fontScale == 1f) 1.1f else 1f }
            android.os.SystemClock.elapsedRealtime() - started > 3_000
        }
        OwnTraceCapture.stop()
        compose.awaitThat("the trace file", timeoutMs = 60_000) {
            OwnTraceCapture.state.value.let { it is OwnTraceState.Ready || it is OwnTraceState.Failed }
        }
        val end = OwnTraceCapture.state.value
        assertTrue("no trace: $end", end is OwnTraceState.Ready)
        val bytes = GZIPInputStream((end as OwnTraceState.Ready).file.inputStream()).use { it.readBytes() }
        android.util.Log.i("ATLAS_PERF", "own trace bytes=${bytes.size} gzip=${end.file.length()}")
        assertTrue("empty trace: ${bytes.size}", bytes.size > 1_000)
        assertNull(UsageUploadPrivacy.traceFinding(bytes))
    }
}
