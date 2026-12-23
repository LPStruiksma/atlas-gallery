package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.graphics.asAndroidBitmap
import nl.atlas.gallery.testkit.captureWhole
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuremedia.AnimatedImageBadge
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/*
 * ANIM-1 (#1590) rendered proof on the real MainActivity at S24+ size, light and dark.
 * Synthetic MediaStore rows only (androidTest assets anim-1590/): a 4-frame GIF, a
 * single-frame GIF, a 4-frame animated WebP and one plain PNG. Checks the brief's state
 * matrix: a passive badge on the two animated items and none on the static GIF, the
 * filmstrip announcing "Animated image", viewer playback, and with remove-animations the
 * "Play animation" opt-in. Renders are declared in scripts/ui-evidence.d/1590-anim.txt.
 */

@RunWith(AndroidJUnit4::class)
class AnimatedImageLightEvidenceTest : AnimatedImageJourney(dark = false)

@RunWith(AndroidJUnit4::class)
class AnimatedImageDarkEvidenceTest : AnimatedImageJourney(dark = true)

@RunWith(AndroidJUnit4::class)
class AnimatedImageReducedMotionEvidenceTest {
    private val fixtures = AnimFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = true)).around(fixtures).around(compose)

    /** Remove-animations: the viewer shows the still and offers Play, which then plays. */
    @Test fun reducedMotionOffersPlay() = withAnimatorScale("0") {
        openViewer(compose, fixtures.animatedGif)
        val toggle = hasTestTag("atlas-animation-toggle")
        compose.awaitThat("the Play animation opt-in", 30_000L) {
            compose.exists(toggle and hasAnyDescendantText("Play animation"), useUnmergedTree = true)
        }
        compose.awaitScreenStill("anim-1590-reduced-play")
        // In the viewer chrome above the filmstrip: never under the system navigation bar.
        val button = compose.onNode(toggle, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val strip = compose.onNode(hasTestTag("atlas-filmstrip"), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        check(button.bottom <= strip.top) { "Play animation $button overlaps the filmstrip $strip" }
        check(button.height >= 48.dp) { "Play animation target $button is under 48 dp" }
        saveUiEvidence("anim-1590-reduced-motion-play-dark.png")
        val toggleBox = compose.onNode(toggle, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val playLabel = screenRegion(toggleBox)
        val image = compose.onNode(hasTestTag("atlas-animation-playing"), useUnmergedTree = true)
        val still = image.captureWhole().asAndroidBitmap()
        compose.tap(toggle) {
            compose.exists(toggle and hasAnyDescendantText("Pause animation"), useUnmergedTree = true)
        }
        // Proof of playback: the window's own frames of the GIF keep changing after Play.
        compose.awaitThat("the GIF to show a frame other than the paused still", 10_000L) {
            !image.captureWhole().asAndroidBitmap().sameAs(still)
        }
        compose.awaitThat("the GIF to advance again between two window frames", 10_000L) {
            val first = image.captureWhole().asAndroidBitmap()
            redrawResumedWindows()
            !image.captureWhole().asAndroidBitmap().sameAs(first)
        }
        // The display itself (what the evidence file records) must show the new label,
        // not a stale buffer of the Play state (review of 804d7963).
        compose.awaitThat("the screen to draw the Pause animation label", 10_000L) {
            redrawResumedWindows()
            !screenRegion(toggleBox).sameAs(playLabel)
        }
        saveUiEvidence("anim-1590-reduced-motion-pause-dark.png") {
            check(compose.exists(toggle and hasAnyDescendantText("Pause animation"), useUnmergedTree = true)) {
                "Pause animation label not shown at capture"
            }
            redrawResumedWindows()
        }
    }
}

/** The badge's own width rule: hidden below 44 dp, shown from 44 dp. */
@RunWith(AndroidJUnit4::class)
class AnimatedImageBadgeWidthTest {
    @get:Rule val compose = createComposeRule()

    @Test fun badgeIsAbsentBelow44Dp() {
        var width by mutableIntStateOf(43)
        compose.setContent { AnimatedImageBadge(availableWidthDp = width) }
        compose.waitForIdle()
        assertFalse("badge at 43 dp", compose.exists(hasTestTag("atlas-animated-image-badge")))
        compose.runOnIdle { width = 44 }
        compose.waitForIdle()
        assertTrue("badge at 44 dp", compose.exists(hasTestTag("atlas-animated-image-badge")))
    }
}

abstract class AnimatedImageJourney(private val dark: Boolean) {
    private val fixtures = AnimFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark)).around(fixtures).around(compose)
    private val theme get() = if (dark) "dark" else "light"

    @Test fun badgesFilmstripAndPlayback() {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        val badge = hasTestTag("atlas-animated-image-badge")
        fun tile(uri: Uri) = hasTestTag("atlas-timeline-media-${ContentUris.parseId(uri)}")
        listOf(fixtures.animatedGif, fixtures.staticGif, fixtures.animatedWebp, fixtures.photo)
            .forEach { compose.waitForNode(tile(it)) }
        compose.awaitThat("badges on the animated GIF and the animated WebP", 30_000L) {
            compose.exists(badge and hasAnyAncestor(tile(fixtures.animatedGif)), useUnmergedTree = true) &&
                compose.exists(badge and hasAnyAncestor(tile(fixtures.animatedWebp)), useUnmergedTree = true)
        }
        assertFalse("no badge on the single-frame GIF",
            compose.exists(badge and hasAnyAncestor(tile(fixtures.staticGif)), useUnmergedTree = true))
        assertFalse("no badge on the PNG",
            compose.exists(badge and hasAnyAncestor(tile(fixtures.photo)), useUnmergedTree = true))
        compose.awaitScreenStill("anim-1590-grid-$theme")
        saveUiEvidence("anim-1590-grid-$theme.png")

        openViewer(compose, fixtures.animatedGif)
        compose.awaitThat("the viewer to play the GIF", 30_000L) {
            compose.exists(hasTestTag("atlas-animation-playing"), useUnmergedTree = true)
        }
        compose.awaitThat("filmstrip items announced as animated images", 30_000L) {
            stripDescriptions().count { it.startsWith("Animated image ") } == 2
        }
        assertTrue("the static GIF is announced as a photo",
            stripDescriptions().any { it.startsWith("Photo ") && it.endsWith("anim-1590-static.gif") })
        compose.waitForIdle()
        saveUiEvidence("anim-1590-viewer-playing-$theme.png")
    }

    private fun stripDescriptions(): List<String> = compose.onAllNodes(SemanticsMatcher("strip item") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("atlas-thumbnail-") == true
    }).fetchSemanticsNodes().flatMap {
        it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }
}

/** The device screen inside [box] (root px; the app draws edge to edge, so root = screen). */
private fun screenRegion(box: androidx.compose.ui.geometry.Rect): android.graphics.Bitmap {
    val shot = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) {
        "Screenshot acquisition failed"
    }
    try {
        val left = box.left.toInt().coerceIn(0, shot.width - 1)
        val top = box.top.toInt().coerceIn(0, shot.height - 1)
        val width = box.width.toInt().coerceIn(1, shot.width - left)
        val height = box.height.toInt().coerceIn(1, shot.height - top)
        return android.graphics.Bitmap.createBitmap(shot, left, top, width, height)
            .copy(android.graphics.Bitmap.Config.ARGB_8888, false)
    } finally {
        shot.recycle()
    }
}

private fun hasAnyDescendantText(text: String) =
    androidx.compose.ui.test.hasAnyDescendant(hasText(text))

private fun openViewer(
    compose: androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, MainActivity>,
    uri: Uri
) {
    compose.waitForNode(hasTestTag("atlas-nav-photos"))
    val tile = hasTestTag("atlas-timeline-media-${ContentUris.parseId(uri)}")
    compose.waitForNode(tile)
    compose.tap(tile) { compose.exists(hasTestTag("atlas-viewer")) }
    compose.showViewerFullScreen()
    compose.waitForNode(hasTestTag("atlas-filmstrip-ring"), useUnmergedTree = true)
    compose.waitForNode(hasTestTag("atlas-viewer-top-chrome"))
}

/** Synthetic rows, newest first: animated GIF, static GIF, animated WebP, PNG. */
private class AnimFixtures : TestRule {
    lateinit var animatedGif: Uri
    lateinit var staticGif: Uri
    lateinit var animatedWebp: Uri
    lateinit var photo: Uri
    private val created = mutableListOf<Uri>()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            val assets = instrumentation.context.assets
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName,
                Manifest.permission.READ_MEDIA_IMAGES)
            clearGalleryInventoryCacheForTest(context)
            try {
                val now = System.currentTimeMillis()
                fun asset(name: String) = assets.open("anim-1590/$name").use { it.readBytes() }
                animatedGif = insert(context, "anim-1590-animated.gif", "image/gif",
                    now - 60_000L, asset("anim.gif"))
                staticGif = insert(context, "anim-1590-static.gif", "image/gif",
                    now - 120_000L, asset("static.gif"))
                animatedWebp = insert(context, "anim-1590-animated.webp", "image/webp",
                    now - 180_000L, asset("anim.webp"))
                photo = insert(context, "anim-1590-photo.png", "image/png", now - 240_000L,
                    java.io.ByteArrayOutputStream().also { out ->
                        val bitmap = android.graphics.Bitmap.createBitmap(240, 240,
                            android.graphics.Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(android.graphics.Color.rgb(120, 160, 190))
                            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out))
                        } finally { bitmap.recycle() }
                    }.toByteArray())
                base.evaluate()
            } finally {
                created.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
            }
        }
    }

    private fun insert(context: Context, name: String, mime: String, taken: Long, bytes: ByteArray): Uri {
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-ANIM-1590/")
                put(MediaStore.MediaColumns.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })) { "Could not create synthetic fixture $name" }
        created += uri
        requireNotNull(resolver.openOutputStream(uri)) { "No output stream for $uri" }.use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
        }, null, null)
        return uri
    }
}
