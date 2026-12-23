package nl.atlas.gallery

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurecuration.PhotoDnaCopy
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** #1197: a real Activity journey with two similar photos and an unrelated third. */
@RunWith(AndroidJUnit4::class)
class PhotoDnaComparePairTest {
    private val fixtures = CompareFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(fixtures).around(compose)

    @Test fun compareOpensOnlyThePairLeftFirstAndBackReturnsToPair() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-header-more"))
        compose.waitForNode(hasTestTag("atlas-albums-menu-photo-dna"))
        compose.tap(hasTestTag("atlas-albums-menu-photo-dna"))
        compose.waitForNode(hasTestTag("photo-dna-list"))

        val pair = hasTestTag("photo-dna-visual-pair") and
            hasAnyDescendant(hasText(CompareFixtures.NEAR_SMALL)) and
            hasAnyDescendant(hasText(CompareFixtures.NEAR_LARGE))
        compose.waitForNode(pair, 60_000L)
        compose.onNodeWithTag("photo-dna-provenance-heading").assertDoesNotExist()
        compose.onNodeWithTag("photo-dna-list").performScrollToNode(pair)
        val small = compose.onNode(hasText(CompareFixtures.NEAR_SMALL) and hasAnyAncestor(pair))
            .fetchSemanticsNode().boundsInRoot
        val large = compose.onNode(hasText(CompareFixtures.NEAR_LARGE) and hasAnyAncestor(pair))
            .fetchSemanticsNode().boundsInRoot
        val left = if (small.center.x < large.center.x) CompareFixtures.NEAR_SMALL
            else CompareFixtures.NEAR_LARGE
        val right = if (left == CompareFixtures.NEAR_SMALL) CompareFixtures.NEAR_LARGE
            else CompareFixtures.NEAR_SMALL
        val compare = hasText(PhotoDnaCopy.COMPARE) and hasAnyAncestor(pair)
        compose.tap(compare)
        compose.waitForNode(hasTestTag("atlas-photo-counter") and hasText("1 of 2"))
        compose.waitForNode(hasContentDescription("Photo viewer: $left"))
        compose.showViewerFullScreen()
        compose.onNodeWithTag("atlas-thumbnail-0").assertIsSelected()
        compose.onNodeWithTag("atlas-thumbnail-1")
            .assert(hasContentDescription(right, substring = true))

        compose.onNodeWithTag("atlas-main-pager").performTouchInput { swipeLeft() }
        compose.waitForNode(hasTestTag("atlas-photo-counter") and hasText("2 of 2"))
        compose.waitForNode(hasContentDescription("Photo viewer: $right"))
        compose.onNodeWithTag("atlas-thumbnail-1").assertIsSelected()

        compose.tap(hasTestTag("atlas-back"))
        compose.waitForNode(hasTestTag("atlas-photo-dna-title"))
        compose.waitForNode(pair)
        compose.onNode(pair).assertIsDisplayed()
        compose.onNode(compare).assertIsDisplayed()
        compose.onNodeWithTag("atlas-photo-counter").assertDoesNotExist()
    }
}

/** Invented, locally drawn patterns only; never real photos. */
private class CompareFixtures : TestRule {
    companion object {
        const val NEAR_SMALL = "ATLAS_DNA_COMPARE_SMALL.png"
        const val NEAR_LARGE = "ATLAS_DNA_COMPARE_LARGE.jpg"
        const val UNRELATED = "ATLAS_DNA_COMPARE_UNRELATED.png"
    }
    private val inserted = mutableListOf<Uri>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                listOf(Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                }
                clearGalleryInventoryCacheForTest(context)
                try {
                    insert(NEAR_SMALL, "image/png", encode(160, 120, ::nearPattern,
                        Bitmap.CompressFormat.PNG))
                    insert(NEAR_LARGE, "image/jpeg", encode(320, 240, ::nearPattern,
                        Bitmap.CompressFormat.JPEG))
                    insert(UNRELATED, "image/png", encode(160, 120, ::otherPattern,
                        Bitmap.CompressFormat.PNG))
                    // #703: the scan sees exactly these three, whatever ran before.
                    assertLibraryIsExactly(context, listOf(NEAR_SMALL, NEAR_LARGE, UNRELATED))
                    base.evaluate()
                } finally {
                    inserted.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
                }
            }
        }

    private fun nearPattern(u: Double, v: Double) =
        128 + 90 * sin(2 * PI * (2.2 * u + 0.7 * v)) + 30 * cos(2 * PI * 1.6 * v)

    private fun otherPattern(u: Double, v: Double) =
        128 + 90 * sin(2 * PI * (0.5 * u - 2.5 * v)) + 30 * cos(2 * PI * 1.1 * u)

    private fun encode(
        width: Int, height: Int, pattern: (Double, Double) -> Double, format: Bitmap.CompressFormat
    ): ByteArray {
        val pixels = IntArray(width * height) { index ->
            val g = pattern((index % width + 0.5) / width, (index / width + 0.5) / height)
                .roundToInt().coerceIn(0, 255)
            (0xff shl 24) or (g shl 16) or (g shl 8) or (255 - g / 2)
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().also { check(bitmap.compress(format, 92, it)) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun insert(name: String, mime: String, bytes: ByteArray) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ATLAS-PhotoDna-Visual/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
            "Could not create synthetic Photo DNA fixture $name"
        }
        inserted += uri
        requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
        context.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null)
    }
}
