package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * TIDY-1C (#944) on Android: a similar-photo deck on generated burst frames,
 * captured in light, dark and 200% text (compare side by side, quick flip,
 * filing panel), plus a real MediaStore Copy from the deck's filing flow on
 * test-owned files only. Nothing is moved, kept or trashed implicitly.
 */
@RunWith(AndroidJUnit4::class)
class DeclutterCompareFilingEvidenceTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun burst(): List<MediaRecord> {
        val dir = File(context.cacheDir, "atlas-declutter-944").apply { mkdirs() }
        return (0 until 4).map { index ->
            val file = File(dir, "tidy1c-$index.png")
            if (!file.exists()) {
                val image = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                canvas.drawColor(android.graphics.Color.HSVToColor(floatArrayOf(210f + index * 4f, .55f, .75f)))
                canvas.drawCircle(180f + index * 22f, 180f, 70f, Paint().apply { color = android.graphics.Color.WHITE })
                FileOutputStream(file).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                image.recycle()
            }
            MediaRecord(944L + index, Uri.fromFile(file).toString(), "TIDY1C burst $index",
                "DCIM/ATLAS-TEST/", 2_000L + index, 1_000L + index, false, modifiedAtSeconds = 1L,
                widthPixels = 480, heightPixels = 360)
        }
    }

    @Test fun compareAndFilingFramesInBothThemesAndLargeText() {
        val deck = burst()
        val albums = listOf("Family", "Travel", "Receipts", "Garden").mapIndexed { i, name ->
            AlbumSummary("Pictures/$name/", name, 4, 4, 0, deck[3 - i].uri, false, 100L - i,
                "external_primary", coverMedia = deck[3 - i])
        }
        val filed = mutableListOf<Pair<AlbumTransferMode, String>>()
        val store = InMemoryDeclutterKeepStore()
        val key = declutterScopeKey("photo-dna", "exact:tidy1c", "test", "source-order")
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        key(dark, fontScale) {
                            DeclutterScreen("Exact copies and similar photos", deck, onExit = {}, onTrashRequest = {},
                                scopeKey = key, keepStore = store, compareSimilar = true,
                                filing = DeclutterFilingHost(
                                    recentFor = { albums }, picked = null, busy = false, messageFor = { null },
                                    onMoreFolders = {}, onPickedShown = {},
                                    onFile = { _, mode, target -> filed += mode to target.relativePath }))
                        }
                    }
                }
            }
        }
        for ((isDark, scale) in listOf(false to 1f, true to 1f, false to 2f)) {
            compose.runOnIdle { dark = isDark; fontScale = scale }
            val suffix = (if (isDark) "dark" else "light") + if (scale > 1f) "-large" else ""
            compose.waitForNode(hasTestTag("atlas-declutter-compare-open"))
            compose.onNodeWithTag("atlas-declutter-compare-open").performClick()
            compose.waitForNode(hasTestTag("atlas-declutter-compare-pane-2"))
            compose.onNodeWithTag("atlas-declutter-compare-keep-selected").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithTag("atlas-declutter-compare-pane-1").performClick()
            compose.waitForNode(hasTestTag("atlas-declutter-compare-outcome"))
            saveUiEvidence("declutter-944-compare-$suffix.png") { compose.waitForIdle() }
            compose.onNodeWithTag("atlas-declutter-compare-flip-mode").performScrollTo().performClick()
            compose.waitForNode(hasTestTag("atlas-declutter-compare-flip"))
            saveUiEvidence("declutter-944-flip-$suffix.png") { compose.waitForIdle() }
            compose.onNodeWithTag("atlas-declutter-compare-cancel").performScrollTo().performClick()
            compose.onNodeWithTag("atlas-declutter-file-open").performClick()
            compose.waitForNode(hasTestTag("atlas-declutter-filing"))
            compose.onNodeWithTag("atlas-declutter-filing-copy").performScrollTo().assertIsNotEnabled()
            compose.onAllNodesWithTag("atlas-declutter-filing-folder")[1].performScrollTo().performClick()
            compose.onNodeWithTag("atlas-declutter-filing-copy").performScrollTo().assertIsEnabled()
            saveUiEvidence("declutter-944-filing-$suffix.png") { compose.waitForIdle() }
            compose.onNodeWithTag("atlas-declutter-filing-close").performScrollTo().performClick()
        }
        // Looking, flipping and choosing a folder decided and filed nothing.
        compose.waitForNode(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 0 of 4"))
        assertEquals(emptyList<Pair<AlbumTransferMode, String>>(), filed)
        assertEquals(emptySet<String>(), store.load(key))
    }

    @Test fun deckCopyFilesATestOwnedPhotoAndLeavesTheOriginal() {
        val resolver = context.contentResolver
        val word = "ATLASTIDYNINEFOURFOUR"
        val created = mutableListOf<Uri>()
        try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "${word}_burst.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/${word}_SRC/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val source = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            created += source
            val image = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
            requireNotNull(resolver.openOutputStream(source)).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            resolver.update(source, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val record = resolver.query(source, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)!!.use {
                it.moveToFirst()
                MediaRecord(it.getLong(0), source.toString(), "${word}_burst.png", "Pictures/${word}_SRC/",
                    it.getLong(1), 1L, false, modifiedAtSeconds = it.getLong(2), volumeName = "external_primary")
            }
            val target = AlbumTransferTarget("external_primary", "Pictures/${word}_DEST/", "${word}_DEST")
            var flow: DeclutterFilingFlow? = null
            compose.setContent {
                val scope = rememberCoroutineScope()
                flow = rememberDeclutterFilingFlow(scope, refresh = {}, retained = DeclutterFilingRetention()) { true }
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
            }
            compose.runOnIdle { flow!!.file(record, AlbumTransferMode.COPY, target, accessCurrent = true) }
            compose.waitUntil(10_000) { flow!!.message != null }
            assertTrue(flow!!.message!!, flow!!.message!!.startsWith("Copied 1 item to"))
            val copies = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(target.relativePath), null)!!.use { cursor ->
                buildList { while (cursor.moveToNext()) add(android.content.ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0))) }
            }
            created += copies
            assertEquals(1, copies.size)
            // The original is untouched and still where the deck saw it.
            resolver.query(source, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)!!.use {
                assertTrue(it.moveToFirst())
                assertEquals("Pictures/${word}_SRC/", it.getString(0))
            }
            // A Copy never changes where the Trash check looks for the card.
            assertEquals(emptyMap<String, DeclutterFiledLocation>(), flow!!.filedMoves)
        } finally {
            created.forEach { runCatching { resolver.delete(it, null, null) } }
        }
    }
}
