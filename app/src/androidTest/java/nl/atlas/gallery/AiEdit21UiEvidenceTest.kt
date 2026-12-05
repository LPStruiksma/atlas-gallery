package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featureaiedit.engine.AiEditStateCopy
import nl.atlas.gallery.featureaiedit.preview.CompareViewportPlanner
import nl.atlas.gallery.featureaiedit.ui.AiEditActions
import nl.atlas.gallery.featureaiedit.ui.AiEditExtras
import nl.atlas.gallery.featureaiedit.ui.AiEditPhase
import nl.atlas.gallery.featureaiedit.ui.AiEditScreenContent
import nl.atlas.gallery.featureaiedit.ui.AiEditServiceChoice
import nl.atlas.gallery.featureaiedit.ui.AiEditUiState
import nl.atlas.gallery.featureaiedit.ui.AiEditViewerState
import nl.atlas.gallery.featureaiedit.ui.AiEditCompareViewer
import nl.atlas.gallery.featureaiedit.ui.AiEditPreviewDecoder
import java.util.concurrent.atomic.AtomicBoolean
import nl.atlas.gallery.featureaiedit.ui.AiEditWorkingCandidate
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * AIE-21 rev 5 (#433): compare, refine and save, A–F, in both phone themes on the synthetic
 * S24+ 1080×2340 display, plus keyboard, font 1.3, landscape, TalkBack semantics and real
 * gestures on the compare pane. Synthetic pixels only (large enough that zoom and the bounded
 * decoder matter); no provider, network or personal photo.
 */
@RunWith(AndroidJUnit4::class)
class AiEdit21UiEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val rules = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(compose)

    private val services = listOf(AiEditServiceChoice("FAL", "fal.ai", "Qwen Image Edit"))
    private fun candidate(id: String, parent: String?, prompt: String) = AiEditWorkingCandidate(
        id = id, fileName = "$id.png", parentId = parent, prompt = prompt, providerId = "fal",
        model = "fal-ai/qwen-image-edit-2511", modelVersion = "1")

    /** A synthetic scene: sky band, ground, grid lines and discs, so crops and zoom are visible. */
    private fun scene(name: String, width: Int, height: Int, sky: Int, ground: Int): Uri {
        val file = File(compose.activity.cacheDir, name)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(bitmap)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            c.drawColor(ground)
            p.color = sky
            c.drawRect(0f, 0f, width.toFloat(), height * .45f, p)
            p.color = Color.argb(150, 255, 255, 255)
            p.strokeWidth = width / 400f
            for (i in 1 until 16) {
                c.drawLine(width * i / 16f, 0f, width * i / 16f, height.toFloat(), p)
                c.drawLine(0f, height * i / 16f, width.toFloat(), height * i / 16f, p)
            }
            p.color = Color.rgb(240, 200, 60)
            c.drawCircle(width * .72f, height * .22f, height * .08f, p)
            p.color = Color.rgb(40, 70, 50)
            for (k in 0 until 5) c.drawCircle(width * (.12f + k * .18f), height * .7f, height * .07f, p)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { bitmap.recycle() }
        return Uri.fromFile(file)
    }

    private fun assertWithinBars(tag: String) {
        val decor = compose.activity.window.decorView
        val insets = ViewCompat.getRootWindowInsets(decor)
        val bars = insets?.getInsets(WindowInsetsCompat.Type.systemBars())
        val imeBottom = if (insets?.isVisible(WindowInsetsCompat.Type.ime()) == true)
            insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
        val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
        val safeBottom = decor.height - maxOf(bars?.bottom ?: 0, imeBottom)
        assertTrue("$tag top ${bounds.top} overlaps bars", bounds.top >= (bars?.top ?: 0) - 2f)
        assertTrue("$tag bottom ${bounds.bottom} exceeds $safeBottom", bounds.bottom <= safeBottom + 2f)
        assertTrue("$tag right ${bounds.right} exceeds window", bounds.right <= decor.width - (bars?.right ?: 0) + 2f)
    }

    private val keyboardTags = listOf("atlas-ai-edit-back", "atlas-ai-edit-title", "atlas-ai-edit-provider",
        "atlas-ai-edit-compare", "atlas-ai-edit-canvas", "atlas-ai-edit-prompt", "atlas-ai-edit-generate")

    // Node discovery uses the Compose test API off the UI thread. Geometry and both
    // inset sources are then read together in ONE main-thread callback, not a sum
    // of coordinates read on different clocks. This is an observer, not a new oracle.
    private fun keyboardSample(stage: String, composeInsets: () -> String) {
        val nodes = compose.onAllNodes(keyboardTags.map { hasTestTag(it) }.reduce { a, b -> a or b },
            useUnmergedTree = true).fetchSemanticsNodes()
        compose.runOnIdle {
            val uptime = android.os.SystemClock.uptimeMillis()
            val window = compose.activity.window
            val decor = window.decorView
            fun location(view: android.view.View): String {
                val screen = IntArray(2)
                val inWindow = IntArray(2)
                val visible = android.graphics.Rect()
                view.getLocationOnScreen(screen)
                view.getLocationInWindow(inWindow)
                view.getWindowVisibleDisplayFrame(visible)
                val insets = ViewCompat.getRootWindowInsets(view)
                return "class=${view.javaClass.name} screen=${screen.contentToString()} " +
                    "window=${inWindow.contentToString()} size=${view.width}x${view.height} " +
                    "visible=$visible attached=${view.isAttachedToWindow} focus=${view.hasWindowFocus()} " +
                    "ime=${insets?.getInsets(WindowInsetsCompat.Type.ime())} " +
                    "imeVisible=${insets?.isVisible(WindowInsetsCompat.Type.ime())} " +
                    "bars=${insets?.getInsets(WindowInsetsCompat.Type.systemBars())} " +
                    "cutout=${insets?.getInsets(WindowInsetsCompat.Type.displayCutout())}"
            }
            val attrs = window.attributes
            Log.i("ATLAS_EVIDENCE", "diag-1508 $stage uptime=$uptime decor ${location(decor)} " +
                "softInputMode=${attrs.softInputMode} flags=${attrs.flags} " +
                "layoutInDisplayCutoutMode=${attrs.layoutInDisplayCutoutMode} " +
                "systemUiVisibility=${decor.systemUiVisibility} statusColor=${window.statusBarColor} " +
                "navColor=${window.navigationBarColor} currentFocus=${window.currentFocus?.javaClass?.name} " +
                "composeInsets=${composeInsets()} nodes=${nodes.size}")
            for (node in nodes) {
                val root = (node.root as ViewRootForTest).view
                val tag = node.config.getOrNull(SemanticsProperties.TestTag)
                Log.i("ATLAS_EVIDENCE", "diag-1508 $stage uptime=$uptime tag=$tag " +
                    "positionInRoot=${node.positionInRoot} boundsInRoot=${node.boundsInRoot} " +
                    "boundsInWindow=${node.boundsInWindow} size=${node.size} " +
                    "focused=${node.config.getOrNull(SemanticsProperties.Focused)} root ${location(root)}")
            }
        }
    }

    // Raw full-device pixels deliberately bypass accepted-evidence validation.
    // Only synthetic test content, in a separate diag-* file; never a passing render.
    private fun keyboardDiagnosticFrame(stage: String): Bitmap {
        val bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) {
            "diag-1508 $stage: screenshot acquisition failed"
        }
        Log.i("ATLAS_EVIDENCE", "diag-1508 $stage frame uptime=${android.os.SystemClock.uptimeMillis()} " +
            "size=${bitmap.width}x${bitmap.height}")
        return bitmap
    }

    private fun writeKeyboardDiagnosticFrame(stage: String, bitmap: Bitmap) {
        try {
            val bytes = java.io.ByteArrayOutputStream().also {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                    "diag-1508 $stage: screenshot encoding failed"
                }
            }.toByteArray()
            writeUiEvidenceFile("diag-1508-$stage.png", bytes)
        } finally {
            bitmap.recycle()
        }
    }

    /** Compose root-relative bounds alone can pass while Android pans the whole window. */
    private fun assertKeyboardLayout() {
        val decor = compose.activity.window.decorView
        val insets = ViewCompat.getRootWindowInsets(decor)
        assertTrue("expected a visible IME", insets?.isVisible(WindowInsetsCompat.Type.ime()) == true)
        val ime = requireNotNull(insets).getInsets(WindowInsetsCompat.Type.ime()).bottom
        assertTrue("visible IME must have a positive inset: $ime", ime > 0)
        for (tag in keyboardTags) {
            val node = compose.onNodeWithTag(tag, useUnmergedTree = true)
                .assertFullyVisible().fetchSemanticsNode()
            val rootView = (node.root as ViewRootForTest).view
            val origin = IntArray(2)
            val visible = android.graphics.Rect()
            compose.runOnIdle {
                rootView.getLocationOnScreen(origin)
                rootView.getWindowVisibleDisplayFrame(visible)
            }
            val left = origin[0] + node.positionInRoot.x
            val top = origin[1] + node.positionInRoot.y
            val right = left + node.size.width
            val bottom = top + node.size.height
            val description = "$tag screen=($left,$top..$right,$bottom) visible=$visible ime=$ime " +
                "softInputMode=${compose.activity.window.attributes.softInputMode}"
            Log.i("ATLAS_EVIDENCE", "aie-21 keyboard $description")
            assertTrue(description, node.size.width > 0 && node.size.height > 0 &&
                left >= visible.left - 2f && top >= visible.top - 2f &&
                right <= visible.right + 2f && bottom <= visible.bottom + 2f)
            if (tag == "atlas-ai-edit-canvas") {
                val density = compose.activity.resources.displayMetrics.density
                assertTrue("$description; photo must be at least 160dp", node.size.height / density >= 160f)
            }
        }
        assertWithinBars("atlas-ai-edit-generate")
        compose.onNodeWithTag("atlas-ai-edit-suggestions").assertDoesNotExist()
        compose.onNodeWithTag("atlas-ai-edit-recent").assertDoesNotExist()
        compose.onNodeWithTag("atlas-ai-edit-cost-line").assertDoesNotExist()
    }

    private fun heightDp(tag: String): Float =
        compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow.height /
            compose.activity.resources.displayMetrics.density

    private fun assertTarget48(tag: String) {
        val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
        val d = compose.activity.resources.displayMetrics.density
        assertTrue("$tag is ${b.height / d} dp high", b.height / d >= 47.5f)
    }

    @Test fun initialRegionFailureInCompareShowsRetryAndRecovers() {
        val original = scene("aie21-retry-original.png", 640, 480, Color.BLUE, Color.GREEN)
        val edited = scene("aie21-retry-edited.png", 640, 480, Color.RED, Color.YELLOW)
        val viewer = AiEditViewerState().apply { startCompare() }
        val fail = AtomicBoolean(true)
        val decoder = AiEditPreviewDecoder(compose.activity.contentResolver)
        compose.setContent {
            AiEditCompareViewer(viewer, original, edited, "Result 1", false, {},
                modifier = Modifier.fillMaxSize(),
                decodeFrame = { uri, info, plan ->
                    if (uri == edited && fail.get()) null else decoder.decode(uri, info, plan)
                })
        }
        compose.waitUntil(15_000L) {
            compose.onAllNodes(hasTestTag("atlas-ai-edit-preview-retry")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.runOnIdle { assertTrue(!viewer.settled) }
        fail.set(false)
        compose.onNodeWithTag("atlas-ai-edit-preview-retry").performClick()
        compose.waitUntil(15_000L) { viewer.settled }
        compose.onNodeWithTag("atlas-ai-edit-canvas").assertExists()
        compose.onNodeWithTag("atlas-ai-edit-preview-retry").assertDoesNotExist()
    }

    @Test fun compareRefineAndSaveStatesInLightAndDark() {
        val original = scene("aie21-original.png", 3000, 2000, Color.rgb(120, 140, 170), Color.rgb(110, 100, 80))
        val results = listOf(
            scene("aie21-r1.png", 1536, 1024, Color.rgb(70, 130, 230), Color.rgb(110, 100, 80)),
            scene("aie21-r2.png", 1536, 1024, Color.rgb(250, 150, 90), Color.rgb(100, 110, 80)),
            scene("aie21-r3.png", 1536, 1024, Color.rgb(90, 200, 220), Color.rgb(90, 100, 90)),
            scene("aie21-r4.png", 1024, 1024, Color.rgb(160, 110, 220), Color.rgb(120, 100, 90))
        )
        val one = listOf(candidate("r1", null, "Brighten the sky"))
        val four = listOf(
            candidate("r1", null, "Brighten the sky"), candidate("r2", null, "Brighten the sky"),
            candidate("r3", "r2", "Make the sky a warm sunset"), candidate("r4", "r3", "Add a little haze"))
        val deep = four + listOf(candidate("r5", "r4", "Sharpen the trees"))
        fun uriOf(c: AiEditWorkingCandidate): Uri = results[(c.id.removePrefix("r").toInt() - 1) % results.size]

        val composing = AiEditUiState(phase = AiEditPhase.Composing, prompt = "",
            serviceName = "fal.ai", modelName = "Qwen Image Edit", providerId = "fal")
        val result1 = composing.copy(phase = AiEditPhase.Result, prompt = "Brighten the sky",
            candidates = one, selectedId = "r1", branchParentId = "r1")
        val result4 = composing.copy(phase = AiEditPhase.Result, prompt = "Add a little haze",
            candidates = four, selectedId = "r2", branchParentId = "r2")
        val resultDeep = result4.copy(candidates = deep, selectedId = "r5", branchParentId = "r5")
        val costLine = "About US\$0.03 per edit with fal.ai, Qwen Image Edit"

        var state by mutableStateOf(composing)
        var extras by mutableStateOf(AiEditExtras(services = services, costLine = costLine))
        var refineUri by mutableStateOf<Uri?>(null)
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        val viewer = AiEditViewerState()
        val calls = mutableListOf<String>()
        val actions = AiEditActions(
            onPromptChanged = { state = state.copy(prompt = it); calls += "prompt" },
            onGenerate = { calls += "generate" },
            onAccept = { calls += "accept" },
            onEditThisResult = { calls += "edit-this" },
            onStartOver = { calls += "start-over" },
            onSelectCandidate = { id -> state = state.copy(selectedId = id, branchParentId = id); calls += "select-$id" },
            onUndo = { calls += "undo" },
            onView = { calls += "view" },
            onHintSeen = { calls += "hint" }
        )
        var readComposeInsets: () -> String = { "not yet composed" }
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                val base = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                    val density = LocalDensity.current
                    val ime = WindowInsets.ime
                    val safe = WindowInsets.safeDrawing
                    SideEffect {
                        readComposeInsets = {
                            "imeBottom=${ime.getBottom(density)} safeTop=${safe.getTop(density)} " +
                                "safeBottom=${safe.getBottom(density)}"
                        }
                    }
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().testTag("atlas-ai-edit-host")) {
                            AiEditScreenContent(
                                state = state, extras = extras, originalUri = original,
                                selectedCandidateUri = state.selectedCandidate?.let(::uriOf),
                                candidateUri = { uriOf(it) }, actions = actions,
                                refineSourceUri = refineUri, viewer = viewer)
                        }
                    }
                }
            }
        }
        fun settle() {
            compose.waitForIdle()
            compose.waitUntil(15_000L) { viewer.settled }
            compose.waitForIdle()
        }
        fun shot(name: String, assertState: () -> Unit = {}) {
            settle()
            saveUiEvidence("aie-21-${if (dark) "dark" else "light"}-$name.png") {
                settle()
                assertState()
            }
        }
        fun set(s: AiEditUiState, e: AiEditExtras = AiEditExtras(services = services, costLine = costLine),
                refine: Uri? = null) {
            compose.runOnIdle {
                state = s; extras = e; refineUri = refine
                viewer.endCompare(); viewer.resetZoom(); viewer.holding = false; viewer.pinnedOriginal = false
            }
            compose.waitForIdle()
        }

        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme; fontScale = 1f }
            // A: composing, five static chips (two shown + More), Recent, Generate disabled.
            set(composing)
            compose.onNodeWithTag("atlas-ai-edit-suggestion-0").assertExists()
            compose.onNodeWithTag("atlas-ai-edit-suggestion-1").assertExists()
            assertTarget48("atlas-ai-edit-more-suggestions"); assertTarget48("atlas-ai-edit-recent")
            assertWithinBars("atlas-ai-edit-generate")
            shot("a-compose-empty")
            set(AiEditUiState(phase = AiEditPhase.Composing), AiEditExtras())
            compose.onNodeWithTag("atlas-ai-edit-connect").assertExists()
            compose.onNodeWithTag("atlas-ai-edit-suggestions").assertExists()
            shot("a-no-service")
            set(composing)
            compose.onNodeWithTag("atlas-ai-edit-more-suggestions").performClick()
            shot("a-more-suggestions")
            compose.onNodeWithTag("atlas-ai-edit-suggestion-sheet-3").performClick()
            compose.runOnIdle { assertEquals("Change sky", state.prompt) }
            set(composing.copy(prompt = "Change sky"))
            compose.onNodeWithTag("atlas-ai-edit-recent").performClick()
            shot("a-recent-empty")
            compose.onNodeWithTag("atlas-ai-edit-history-sheet").assertExists()
            compose.runOnIdle { extras = extras.copy(recentPrompts = listOf("Brighten the sky", "Remove object")) }
            compose.waitForIdle()
            shot("a-recent-list")
            // Close the dialog so it does not cover every later state.
            compose.onNode(hasText("Close") and hasClickAction()).performClick()
            compose.waitForIdle()
            compose.onAllNodesWithText("Recent prompts").assertCountEquals(0)
            set(composing)

            // C: one and four results; filmstrip ring + sphere; trail; Compare toggle.
            set(result1, AiEditExtras(services = services, showHoldHint = true))
            compose.onNodeWithTag("atlas-ai-edit-candidates").assertExists()
            compose.onNodeWithTag("atlas-ai-edit-compare-toggle").assertExists()
            assertTarget48("atlas-ai-edit-compare-toggle")
            assertWithinBars("atlas-ai-edit-accept")
            shot("c-result-one")
            set(result4, AiEditExtras(services = services, showHoldHint = false))
            compose.onNode(hasContentDescription("Result 2 of 4, selected")).assertExists()
            compose.onNodeWithTag("atlas-ai-edit-trail-r2").assertExists()
            shot("c-result-four-selected-2")
            compose.onNodeWithTag("atlas-ai-edit-candidate-r3").performClick()
            compose.waitForIdle()
            // Result 3's own lineage (Original › Result 2 › Result 3) and its own prompt.
            compose.onNodeWithTag("atlas-ai-edit-trail-r2").assertExists()
            compose.onNodeWithTag("atlas-ai-edit-trail-r3").assertExists()
            compose.onNode(hasContentDescription("Result 3 of 4, selected")).assertExists()
            shot("c-result-four-selected-3")
            set(resultDeep, AiEditExtras(services = services, showHoldHint = false))
            compose.onNodeWithTag("atlas-ai-edit-history").assertExists()
            shot("c-trail-deep")
            compose.onNodeWithTag("atlas-ai-edit-history").performClick()
            compose.onNodeWithTag("atlas-ai-edit-lineage-sheet").assertExists()
            shot("c-history-sheet")
            compose.onNodeWithTag("atlas-ai-edit-history-original").performClick()

            // D: split compare at 50 %, then 25 % zoomed, then hold-to-original.
            set(result4, AiEditExtras(services = services, showHoldHint = false))
            compose.onNodeWithTag("atlas-ai-edit-compare-toggle").performClick()
            compose.onNodeWithTag("atlas-ai-edit-divider").assertExists()
            compose.onNodeWithTag("atlas-ai-edit-label-original").assertExists()
            compose.onNodeWithTag("atlas-ai-edit-label-edited").assertExists()
            shot("d-compare-50")
            compose.runOnIdle {
                viewer.moveSplit(.25f)
                viewer.setView(nl.atlas.gallery.featureaiedit.ui.AiEditCompareMath.View(.62, .3, 2.5))
            }
            shot("d-compare-25-zoomed")
            assertTrue("decoded ${viewer.decodedBytes} bytes", viewer.decodedBytes in 1..CompareViewportPlanner.DEFAULT_COMBINED_PREVIEW_BYTES)
            Log.i("ATLAS_EVIDENCE", "aie-21 compare zoom 2.5 decoded bytes=${viewer.decodedBytes}")
            compose.runOnIdle { viewer.resetZoom(); viewer.holding = true }
            shot("d-hold-original")
            compose.runOnIdle { viewer.holding = false }

            // E: refine (Edit this result), saved with Undo, undoing, failed and removed outcomes.
            set(composing.copy(prompt = "Make the sky a warm sunset", candidates = four, selectedId = "r2",
                branchParentId = "r2"), refine = results[1])
            compose.onNodeWithTag("atlas-ai-edit-refining").assertExists()
            compose.onNodeWithTag("atlas-ai-edit-use-original").assertExists()
            shot("e-refine-result-2")
            set(composing.copy(phase = AiEditPhase.Generating, prompt = "Make the sky a warm sunset",
                candidates = four, selectedId = "r2", branchParentId = "r2", submitSent = true), refine = results[1])
            shot("e-refine-generating") {
                compose.onNodeWithTag("atlas-ai-edit-working").assertFullyVisible()
                compose.onNodeWithTag("atlas-ai-edit-cancel").assertFullyVisible()
                compose.onNodeWithTag("atlas-ai-edit-sphere").assertFullyVisible()
                compose.onNodeWithTag("atlas-ai-edit-generate").assertDoesNotExist()
                compose.onNodeWithTag("atlas-ai-edit-prompt").assertDoesNotExist()
                compose.onNodeWithTag("atlas-ai-edit-use-original").assertDoesNotExist()
                // Semantics can settle before the emulator has presented its new buffer.
                redrawResumedWindows()
                compose.awaitScreenStill("AIE-21 refine generating")
            }
            val saved = result4.copy(phase = AiEditPhase.Saved)
            set(saved, AiEditExtras(services = services, canUndo = true))
            assertTarget48("atlas-ai-edit-undo"); assertTarget48("atlas-ai-edit-view")
            assertWithinBars("atlas-ai-edit-done")
            shot("e-saved")
            set(saved, AiEditExtras(services = services, canUndo = true, undoing = true))
            shot("e-undoing")
            set(saved, AiEditExtras(services = services, canUndo = true, toast = AiEditStateCopy.UNDO_FAILED))
            compose.onNodeWithTag("atlas-ai-edit-view").assertExists()
            shot("e-undo-failed")
            set(result4, AiEditExtras(services = services, showHoldHint = false, toast = AiEditStateCopy.UNDO_REMOVED))
            shot("e-undo-removed")
        }

        // Callbacks: chips never Generate; Edit this result, Start over, Undo and View are explicit.
        compose.runOnIdle { calls.clear() }
        set(result4, AiEditExtras(services = services, showHoldHint = false))
        compose.onNodeWithTag("atlas-ai-edit-change").performClick()
        compose.onNodeWithTag("atlas-ai-edit-start-over").performClick()
        set(result4.copy(phase = AiEditPhase.Saved), AiEditExtras(services = services, canUndo = true))
        compose.onNodeWithTag("atlas-ai-edit-undo").performClick()
        compose.onNodeWithTag("atlas-ai-edit-view").performClick()
        set(composing)
        compose.onNodeWithTag("atlas-ai-edit-suggestion-0").performClick()
        compose.runOnIdle {
            assertTrue(calls.containsAll(listOf("edit-this", "start-over", "undo", "view", "prompt")))
            assertTrue("a chip must never generate", "generate" !in calls)
        }

        // Gestures on the real pane: divider drag, centre haptic once, double tap, pinch, hold.
        compose.runOnIdle { dark = false }
        set(result4, AiEditExtras(services = services, showHoldHint = false))
        compose.onNodeWithTag("atlas-ai-edit-compare-toggle").performClick()
        settle()
        val ticksBefore = viewer.centreTicks
        compose.onNodeWithTag("atlas-ai-edit-compare").performTouchInput {
            down(center)
            moveTo(Offset(width * .2f, centerY))
            moveTo(Offset(width * .8f, centerY))
            moveTo(Offset(width * .5f + 2f, centerY))
            moveTo(Offset(width * .5f - 2f, centerY))
            moveTo(Offset(width * .25f, centerY))
            up()
        }
        compose.runOnIdle {
            assertEquals(.25f, viewer.split, .02f)
            assertTrue("centre crossings tick, wiggles don't: ${viewer.centreTicks - ticksBefore}",
                viewer.centreTicks - ticksBefore in 1..2)
            assertEquals(1.0, viewer.zoom, 0.0)
        }
        compose.onNodeWithTag("atlas-ai-edit-compare").performTouchInput {
            doubleClick(Offset(width * .7f, height * .4f))
        }
        compose.runOnIdle { assertEquals(2.5, viewer.zoom, 1e-6) }
        compose.onNodeWithTag("atlas-ai-edit-zoom-reset").performClick()
        compose.onNodeWithTag("atlas-ai-edit-compare").performTouchInput {
            pinch(Offset(centerX - 60f, centerY + 200f), Offset(centerX - 300f, centerY + 200f),
                Offset(centerX + 60f, centerY + 200f), Offset(centerX + 300f, centerY + 200f))
        }
        compose.runOnIdle { assertTrue("pinch zoom ${viewer.zoom}", viewer.zoom > 1.5) }
        settle()
        assertTrue(viewer.decodedBytes <= CompareViewportPlanner.DEFAULT_COMBINED_PREVIEW_BYTES)
        compose.runOnIdle { viewer.resetZoom() }
        settle()
        fun rightPixel(): androidx.compose.ui.graphics.Color {
            val pixels = compose.onNodeWithTag("atlas-ai-edit-canvas", useUnmergedTree = true)
                .assertFullyVisible().captureWhole().toPixelMap()
            return pixels[(pixels.width * .78f).toInt(), (pixels.height * .52f).toInt()]
        }
        val splitPixel = rightPixel()
        compose.onNodeWithTag("atlas-ai-edit-compare").performTouchInput {
            down(Offset(width * .7f, height * .4f)); moveBy(Offset(1f, 0f), delayMillis = 400)
        }
        compose.runOnIdle {
            assertTrue("stationary press keeps compare active", viewer.compare && viewer.holding)
        }
        compose.onNodeWithTag("atlas-ai-edit-divider").assertDoesNotExist()
        compose.onNodeWithTag("atlas-ai-edit-label-edited").assertDoesNotExist()
        val heldPixel = rightPixel()
        assertTrue("hold must change the edited half's rendered pixel", heldPixel != splitPixel)
        compose.onNodeWithTag("atlas-ai-edit-compare").performTouchInput { up() }
        compose.runOnIdle {
            assertTrue(!viewer.holding && viewer.compare)
            assertEquals(.25f, viewer.split, .02f)
        }
        compose.onNodeWithTag("atlas-ai-edit-divider").assertExists()
        assertEquals(splitPixel, rightPixel())
        // Compare the held pixel with the same crop in full-original mode.
        compose.runOnIdle { viewer.endCompare(); viewer.pinnedOriginal = true }
        assertEquals(rightPixel(), heldPixel)
        compose.runOnIdle { viewer.pinnedOriginal = false }
        // A press that moves past slop never becomes a hold.
        compose.onNodeWithTag("atlas-ai-edit-compare").performTouchInput {
            down(Offset(width * .5f, height * .5f)); moveBy(Offset(80f, 0f)); moveBy(Offset(1f, 0f), delayMillis = 400)
        }
        compose.runOnIdle { assertTrue("moved press must not hold", !viewer.holding) }
        compose.onNodeWithTag("atlas-ai-edit-compare").performTouchInput { up() }

        // TalkBack: adjustable divider, zoom actions and a screen-reader path to candidates.
        compose.onNodeWithTag("atlas-ai-edit-compare-toggle").performClick()
        compose.waitForIdle()
        val divider = compose.onNodeWithTag("atlas-ai-edit-divider")
        val range = divider.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
        assertTrue("divider exposes an adjustable range", range != null)
        divider.performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
        compose.runOnIdle { assertEquals(.75f, viewer.split, .001f) }
        // The actions live on the viewer node inside the photo box.
        val viewerLabels = compose.onNode(hasContentDescription("Comparison of original and Result 2"))
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)?.map { it.label }.orEmpty()
        assertTrue("zoom and compare actions: $viewerLabels",
            viewerLabels.containsAll(listOf("Exit compare", "Zoom in")))
        compose.runOnIdle { viewer.endCompare() }

        // F + font 1.3: wrapped actions stay on screen, the photo keeps 160 dp.
        for (theme in listOf(false, true)) {
            compose.runOnIdle { dark = theme; fontScale = 1.3f }
            for ((name, s) in listOf("result-four" to result4, "saved" to result4.copy(phase = AiEditPhase.Saved))) {
                set(s, AiEditExtras(services = services, showHoldHint = false, canUndo = true))
                assertWithinBars(if (name == "saved") "atlas-ai-edit-done" else "atlas-ai-edit-accept")
                assertTrue("photo ${heightDp("atlas-ai-edit-compare")} dp at 1.3", heightDp("atlas-ai-edit-compare") >= 160f)
                shot("f-font13-$name")
            }
        }

        // B: paired bare and production system-bar setup, same font/theme/keyboard.
        // MainActivity.onCreate calls applyAtlasSystemBars; this is still a synthetic
        // ComponentActivity, not a claim of full production Activity equivalence.
        // Preserve the original bare accepted render names and assertions.
        val originalBars = compose.runOnIdle {
            val w = compose.activity.window
            val controller = androidx.core.view.WindowCompat.getInsetsController(w, w.decorView)
            Triple(w.statusBarColor to w.navigationBarColor,
                controller.isAppearanceLightStatusBars, controller.isAppearanceLightNavigationBars)
        }
        var keyboardFailure: Throwable? = null
        try {
            for (productionBars in listOf(false, true)) {
                for (theme in listOf(false, true)) {
                    val arm = "${if (productionBars) "production-bars" else "bare"}-${if (theme) "dark" else "light"}"
                    compose.runOnIdle {
                        dark = theme; fontScale = 1.3f
                        if (productionBars) applyAtlasSystemBars(compose.activity.window, theme)
                    }
                    set(composing.copy(prompt = "Make the sky a warm sunset and keep the trees, the people and the " +
                        "shadows exactly as they are, with a soft haze"))
                    var armFailure: Throwable? = null
                    try {
                        keyboardSample("$arm-before-tap", readComposeInsets)
                        compose.tap(hasTestTag("atlas-ai-edit-prompt"))
                        keyboardSample("$arm-after-tap", readComposeInsets)
                        compose.typeText(hasTestTag("atlas-ai-edit-prompt"), " please", KeyboardAfter.Shown)
                        keyboardSample("$arm-shown", readComposeInsets)
                        var look = 0
                        val checkLayout: () -> Unit = {
                            redrawResumedWindows()
                            compose.awaitScreenStill("AIE-21 long prompt with IME")
                            val stage = "$arm-settled-${++look}"
                            keyboardSample("$stage-before-frame", readComposeInsets)
                            val raw = keyboardDiagnosticFrame(stage)
                            var assertionFailure: Throwable? = null
                            try {
                                keyboardSample("$stage-after-frame", readComposeInsets)
                                assertKeyboardLayout()
                            } catch (failure: Throwable) {
                                assertionFailure = failure
                                throw failure
                            } finally {
                                try {
                                    writeKeyboardDiagnosticFrame(stage, raw)
                                } catch (captureFailure: Throwable) {
                                    Log.e("ATLAS_EVIDENCE", "diag-1508 $stage raw frame write failed", captureFailure)
                                    if (assertionFailure != null) assertionFailure.addSuppressed(captureFailure)
                                    else throw captureFailure
                                }
                            }
                        }
                        if (productionBars) {
                            settle()
                            checkLayout() // comparison pixels stay diagnostic only
                        } else {
                            shot("b-keyboard-long-prompt", checkLayout)
                        }
                    } catch (failure: Throwable) {
                        armFailure = failure
                        Log.e("ATLAS_EVIDENCE", "diag-1508 $arm failure", failure)
                        val previous = keyboardFailure
                        if (previous == null) keyboardFailure = failure
                        else previous.addSuppressed(failure)
                        // Only assertion failures can continue to the paired arm.
                        if (failure !is AssertionError) throw requireNotNull(keyboardFailure)
                    } finally {
                        try {
                            try {
                                keyboardSample("$arm-before-hide", readComposeInsets)
                            } finally {
                                compose.hideKeyboard()
                            }
                            keyboardSample("$arm-hidden", readComposeInsets)
                        } catch (cleanupFailure: Throwable) {
                            val previous = armFailure ?: keyboardFailure
                            if (previous != null) {
                                previous.addSuppressed(cleanupFailure)
                                throw requireNotNull(keyboardFailure)
                            }
                            throw cleanupFailure
                        }
                    }
                }
            }
        } finally {
            try {
                compose.runOnIdle {
                    val w = compose.activity.window
                    w.statusBarColor = originalBars.first.first
                    w.navigationBarColor = originalBars.first.second
                    androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).apply {
                        isAppearanceLightStatusBars = originalBars.second
                        isAppearanceLightNavigationBars = originalBars.third
                    }
                }
            } catch (restoreFailure: Throwable) {
                val previous = keyboardFailure
                if (previous != null) {
                    previous.addSuppressed(restoreFailure)
                    throw previous
                }
                throw restoreFailure
            }
        }
        // Keep the test red if any original or paired keyboard assertion failed.
        keyboardFailure?.let { throw it }

        // F: landscape puts the controls beside the photo.
        compose.runOnIdle { fontScale = 1f }
        try {
            rotateViewerEvidenceLandscape()
            compose.waitUntil(10_000L) {
                compose.onNodeWithTag("atlas-ai-edit-host").fetchSemanticsNode().boundsInRoot.let { it.width > it.height }
            }
            for (theme in listOf(false, true)) {
                compose.runOnIdle { dark = theme }
                set(result4, AiEditExtras(services = services, showHoldHint = false))
                compose.onNodeWithTag("atlas-ai-edit-controls").assertExists()
                assertWithinBars("atlas-ai-edit-accept")
                assertTrue("landscape photo ${heightDp("atlas-ai-edit-compare")} dp", heightDp("atlas-ai-edit-compare") >= 160f)
                shot("f-landscape-result")
                compose.onNodeWithTag("atlas-ai-edit-compare-toggle").performClick()
                shot("f-landscape-compare")
            }
        } finally {
            restoreViewerEvidencePortrait()
        }
        compose.waitUntil(10_000L) {
            compose.onNodeWithTag("atlas-ai-edit-host").fetchSemanticsNode().boundsInRoot.let { it.height > it.width }
        }
        for (name in listOf("aie21-original.png", "aie21-r1.png", "aie21-r2.png", "aie21-r3.png", "aie21-r4.png"))
            File(compose.activity.cacheDir, name).delete()
    }
}
