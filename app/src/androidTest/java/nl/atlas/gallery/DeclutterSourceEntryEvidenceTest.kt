package nl.atlas.gallery

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.time.Instant

private fun tagStartsWith(prefix: String) = SemanticsMatcher("testTag starts with $prefix") {
    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
}

/**
 * TIDY-1B (#942) component frames: the Pictures month header's Review action
 * in light, dark and 200% type. The header keeps its 42 dp planned height (no
 * timeline geometry change), only the Review label opens Declutter, and it
 * hands over exactly that month's items in display order. Invented files only.
 */
@RunWith(AndroidJUnit4::class)
class DeclutterSourceEntryEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private fun inventedPhotos(): List<MediaRecord> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "atlas-declutter-942").apply { mkdirs() }
        // Two months, newest first: 0..5 in November 2027, 6..11 in October 2027.
        val november = Instant.parse("2027-11-20T12:00:00Z").toEpochMilli()
        val october = Instant.parse("2027-10-20T12:00:00Z").toEpochMilli()
        return (0 until 12).map { index ->
            val file = File(dir, "tidy1b-$index.png")
            if (!file.exists()) {
                val image = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                Canvas(image).drawColor(AndroidColor.HSVToColor(
                    floatArrayOf((index * 53f) % 360f, .55f, .8f)))
                FileOutputStream(file).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                image.recycle()
            }
            val base = if (index < 6) november else october
            MediaRecord(942L + index, Uri.fromFile(file).toString(), "TIDY1B $index",
                "DCIM/ATLAS-TEST/", 2_000L + index, base - (index % 6) * 3_600_000L, false)
        }
    }

    @Test fun monthHeaderReviewKeepsGeometryAndHandsOverExactlyThatMonth() {
        val items = inventedPhotos()
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var handed: List<MediaRecord>? = null
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                            key(dark, fontScale) {
                                AtlasTimelineGallery(
                                    items = items,
                                    sort = TimelineSort.NEWEST,
                                    gridState = rememberLazyGridState(),
                                    onOpen = {},
                                    viewKey = "tidy1b-942",
                                    catalogueEpoch = 942L,
                                    entryDensity = GridDensity.SMALL,
                                    onDeclutterMonth = { _, monthItems -> handed = monthItems }
                                )
                            }
                        }
                    }
                }
            }
        }
        val review = tagStartsWith("atlas-timeline-declutter-header:MONTH:")
        compose.waitForNode(review)
        val headerTag = compose.onAllNodes(review)[0].fetchSemanticsNode()
            .config[SemanticsProperties.TestTag].removePrefix("atlas-timeline-declutter-")
        // Planned month rows keep their 42 dp height whether or not Review is offered.
        compose.onNodeWithTag("atlas-timeline-header-$headerTag").assertHeightIsEqualTo(42.dp)
        saveUiEvidence("declutter-942-month-header-light.png") { compose.waitForIdle() }
        compose.runOnIdle { dark = true }
        compose.waitForNode(review)
        saveUiEvidence("declutter-942-month-header-dark.png") { compose.waitForIdle() }
        compose.runOnIdle { dark = false; fontScale = 2f }
        compose.waitForNode(review)
        saveUiEvidence("declutter-942-month-header-large.png") { compose.waitForIdle() }
        compose.runOnIdle { fontScale = 1f }
        compose.waitForNode(review)

        // Tapping the month row itself (its title) never opens Declutter.
        compose.onNodeWithTag("atlas-timeline-header-$headerTag").performClick()
        compose.runOnIdle { assertEquals(null, handed) }

        compose.tap(tagStartsWith("atlas-timeline-declutter-$headerTag")) { handed != null }
        val expected = items.take(6).map { it.uri }
        compose.runOnIdle { assertEquals(expected, handed!!.map { it.uri }) }
    }
}

/**
 * TIDY-1B (#942) in the real Activity on owned PNGs: a Pictures month, Search
 * results and a Photo DNA exact family each open their own source-ordered
 * Declutter review; a Keep in one source is offered back by the Resume sheet
 * for that source only. Nothing is staged or trashed.
 */
@RunWith(AndroidJUnit4::class)
class DeclutterSourceEntryJourneyTest {
    private val fixtures = EntryFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(fixtures)
        .around(KeyboardRule(TestKeyboard.None)).around(compose)

    private fun systemBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun capture(name: String) = saveUiEvidence(name) { compose.waitForIdle() }

    @Test fun monthSearchAndPhotoDnaEachOpenTheirOwnReviewAndResume() {
        // 1. Pictures month (the fixture opens Pictures at Small thumbnails, month rows).
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        val review = tagStartsWith("atlas-timeline-declutter-header:MONTH:")
        compose.waitForNode(review)
        capture("declutter-942-month-entry-light.png")
        compose.tap(review) { compose.exists(hasTestTag("atlas-declutter-progress")) }
        compose.waitForNode(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 0 of", substring = true))
        capture("declutter-942-month-deck-light.png")
        compose.onNodeWithTag("atlas-declutter-keep").performClick()
        compose.waitForNode(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 1 of", substring = true))
        systemBack()
        compose.waitForNode(review)

        // Same month again: the Resume landing (ONE-14C #1900) offers the one saved Keep.
        compose.tap(review) { compose.exists(hasTestTag("atlas-declutter-resume-landing")) }
        compose.waitForNode(hasTestTag("atlas-declutter-resume-count") and hasText("1 of", substring = true))
        capture("declutter-942-month-resume-light.png")
        compose.onNodeWithTag("atlas-declutter-not-now").performScrollTo().performClick()
        compose.waitForNode(review)

        // 2. Search results: exactly the five owned files, a fresh source (no resume).
        compose.openGlobalSearch()
        compose.waitForNode(hasTestTag("atlas-search-field"))
        compose.typeText(hasTestTag("atlas-search-field"), EntryFixtures.WORD)
        compose.waitForNode(hasTestTag("atlas-search-declutter"))
        capture("declutter-942-search-entry-light.png")
        compose.tap(hasTestTag("atlas-search-declutter")) {
            compose.exists(hasTestTag("atlas-declutter-progress"))
        }
        compose.waitForNode(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 0 of 5"))
        compose.onNodeWithTag("atlas-declutter-resume-landing").assertDoesNotExist()
        capture("declutter-942-search-deck-light.png")
        systemBack()
        compose.waitForNode(hasTestTag("atlas-search-field"))

        // 3. Photo DNA exact family: its three members, again a fresh source.
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        compose.waitForNode(hasTestTag("atlas-header-more"))
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.waitForNode(hasTestTag("atlas-albums-menu-photo-dna"))
        compose.onNodeWithTag("atlas-albums-menu-photo-dna").performClick()
        compose.waitForNode(hasText("3 copies", substring = true))
        compose.waitForNode(hasTestTag("photo-dna-declutter-group"))
        capture("declutter-942-dna-entry-light.png")
        compose.tap(hasTestTag("photo-dna-declutter-group")) {
            compose.exists(hasTestTag("atlas-declutter-progress"))
        }
        compose.waitForNode(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 0 of 3"))
        compose.onNodeWithTag("atlas-declutter-resume-landing").assertDoesNotExist()
        capture("declutter-942-dna-deck-light.png")
        systemBack()
        compose.waitForNode(hasTestTag("photo-dna-declutter-group"))
        assertTrue("no owned file was trashed", fixtures.allStillPresent())
    }

    /** Sets aside the first [count] own photos of the open review and keeps every other card before them. */
    private fun setAsideOwnPhotos(count: Int): Set<Long> {
        val own = hasText("${EntryFixtures.WORD}_", substring = true)
        val chosen = mutableSetOf<Long>()
        var cards = 0
        while (chosen.size < count) {
            check(cards++ < 300) { "Only ${chosen.size} own photos in the first 300 cards" }
            compose.awaitWindowSettled()
            if (!compose.exists(own)) {
                compose.onNodeWithTag("atlas-declutter-keep").performClick()
                compose.waitForIdle()
                continue
            }
            val text = compose.onNode(own).fetchSemanticsNode()
                .config[SemanticsProperties.Text].joinToString(" ") { it.text }
            chosen += fixtures.ids.entries.single { text.startsWith(it.key) }.value
            compose.tap(hasTestTag("atlas-declutter-discard")) {
                compose.exists(hasText("Review staged (${chosen.size})"))
            }
        }
        compose.tap(hasTestTag("atlas-declutter-review")) { compose.exists(hasTestTag("atlas-declutter-trash")) }
        compose.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete $count")
        assertTrashedRows(fixtures.ids.values.toSet(), emptySet())
        return chosen
    }

    /** Approves the batch: exactly [chosen] is in Trash and the review closes onto [origin], the page it came from. */
    private fun approve(chosen: Set<Long>, origin: SemanticsMatcher) {
        compose.answerTrashConsent(allow = true)
        compose.awaitThat("the review closes after its last batch", timeoutMs = 30_000L) {
            !compose.exists(hasTestTag("atlas-declutter-surface"))
        }
        compose.waitForNode(origin)
        assertTrashedRows(fixtures.ids.values.toSet(), chosen)
    }

    @Test fun trashFromAMonthReviewReturnsToPictures() {
        val review = tagStartsWith("atlas-timeline-declutter-header:MONTH:")
        compose.waitForNode(review)
        compose.tap(review) { compose.exists(hasTestTag("atlas-declutter-progress")) }
        approve(setAsideOwnPhotos(2), hasTestTag("atlas-nav-photos") and isSelected())
    }

    @Test fun trashFromASearchReviewKeepsEverythingOnCancelAndReturnsToSearch() {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        compose.openGlobalSearch()
        compose.waitForNode(hasTestTag("atlas-search-field"))
        compose.typeText(hasTestTag("atlas-search-field"), EntryFixtures.WORD)
        compose.waitForNode(hasTestTag("atlas-search-declutter"))
        compose.tap(hasTestTag("atlas-search-declutter")) { compose.exists(hasTestTag("atlas-declutter-progress")) }
        val chosen = setAsideOwnPhotos(2)

        compose.answerTrashConsent(allow = false)
        compose.onNodeWithTag("atlas-declutter-trash").assertTextContains("Delete 2").assertIsEnabled()
        compose.onNodeWithText("2 set aside").assertExists()
        assertTrashedRows(fixtures.ids.values.toSet(), emptySet())

        // The page only: a library change still empties the words themselves (KEEP-2, #2266).
        approve(chosen, hasTestTag("atlas-nav-search") and isSelected())
        compose.waitForNode(hasTestTag("atlas-search-field"))
    }

    @Test fun trashFromAPhotoDnaReviewReturnsToPhotoDna() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        compose.waitForNode(hasTestTag("atlas-header-more"))
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.waitForNode(hasTestTag("atlas-albums-menu-photo-dna"))
        compose.onNodeWithTag("atlas-albums-menu-photo-dna").performClick()
        compose.waitForNode(hasText("3 copies", substring = true))
        compose.waitForNode(hasTestTag("photo-dna-declutter-group"))
        compose.tap(hasTestTag("photo-dna-declutter-group")) {
            compose.exists(hasTestTag("atlas-declutter-progress"))
        }
        approve(setAsideOwnPhotos(1), hasTestTag("atlas-photo-dna-back"))
    }
}

/** Invented, locally drawn PNGs only; Pictures opens at Small thumbnails (month rows). */
private class EntryFixtures : TestRule {
    companion object { const val WORD = "ATLASDECLNINEFOURTWO" }
    private val inserted = mutableListOf<Uri>()
    /** MediaStore row of each inserted file, by name. */
    val ids = linkedMapOf<String, Long>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val densityPrefs get() =
        context.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE)

    fun allStillPresent(): Boolean = inserted.all { uri ->
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID),
            null, null, null)?.use { it.moveToFirst() } == true
    }

    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                listOf(Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                }
                // Earlier evidence screenshots can be byte-identical and form their own
                // Photo DNA groups; hide them for this test only.
                val hidden = hideUiEvidence()
                clearGalleryInventoryCacheForTest(context)
                val hadDensity = densityPrefs.contains("photos")
                val oldDensity = densityPrefs.getInt("photos", GridDensity.MEDIUM.columns)
                densityPrefs.edit().putInt("photos", GridDensity.SMALL.columns).commit()
                context.getSharedPreferences("atlas_declutter_keeps", Context.MODE_PRIVATE)
                    .edit().clear().commit()
                try {
                    val same = png(120, 90, AndroidColor.rgb(40, 90, 160))
                    listOf("A", "B", "C").forEach { insert("${WORD}_DNA_$it.png", same) }
                    insert("${WORD}_X.png", png(120, 90, AndroidColor.rgb(200, 120, 40)))
                    insert("${WORD}_Y.png", png(90, 120, AndroidColor.rgb(60, 170, 80)))
                    base.evaluate()
                } finally {
                    inserted.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
                    setPending(hidden, false)
                    densityPrefs.edit().apply {
                        if (hadDensity) putInt("photos", oldDensity) else remove("photos")
                    }.commit()
                    context.getSharedPreferences("atlas_declutter_keeps", Context.MODE_PRIVATE)
                        .edit().clear().commit()
                }
            }
        }

    private fun hideUiEvidence(): List<Uri> {
        val found = mutableListOf<Uri>()
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("Pictures/ATLAS-UI-Evidence/%"), null)?.use { cursor ->
            while (cursor.moveToNext()) {
                found += android.content.ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0))
            }
        }
        setPending(found, true)
        return found
    }

    private fun setPending(uris: List<Uri>, pending: Boolean) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, if (pending) 1 else 0)
        }
        uris.forEach { runCatching { context.contentResolver.update(it, values, null, null) } }
    }

    private fun png(width: Int, height: Int, color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return try {
            ByteArrayOutputStream().also {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private fun insert(name: String, bytes: ByteArray): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$WORD/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
            "Could not create synthetic Declutter fixture $name"
        }
        inserted += uri
        ids[name] = android.content.ContentUris.parseId(uri)
        requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
        context.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null)
        return uri
    }
}
