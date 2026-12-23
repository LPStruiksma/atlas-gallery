package nl.atlas.gallery

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Random
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuretrash.TrashItem
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.featuretrash.TrashScreen
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * SORT-1T (#2139): Trash sorts like Pictures. On real MediaStore rows that this
 * test makes, trashes and removes: pick Size, leave Trash, reopen, still Size;
 * then restore the largest photo through Android's own dialog in that order.
 * The states of [TrashSortLooks] run here in the light look and in the classes
 * below in dark and at 200% font. Evidence: ui-evidence/trash-2139-*.png.
 */
@RunWith(AndroidJUnit4::class)
class TrashSortJourneyTest : TrashSortLooks(dark = false, fontScale = 1f) {
    private val resolver = context.contentResolver
    private val created = mutableListOf<Uri>()
    private val nonce = UUID.randomUUID().toString().take(8)

    @After fun removeOwnRows() {
        created.forEach { uri ->
            runCatching { resolver.delete(uri, null, null) }
                .onFailure { android.util.Log.w("AtlasTrash", "cleanup $uri", it) }
        }
    }

    /** A 3:2 PNG of random pixels, so a wider photo is also a larger file. */
    private fun insertPhoto(label: String, width: Int): Uri {
        val uri = requireNotNull(resolver.insert(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName(label))
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-Trash2139/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        created += uri
        val height = width * 2 / 3
        val random = Random(width.toLong())
        val pixels = IntArray(width * height) { random.nextInt() or (0xFF shl 24) }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        try {
            requireNotNull(resolver.openOutputStream(uri)).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "PNG of $label was not written" }
            }
        } finally {
            bitmap.recycle()
        }
        assertEquals(1, resolver.update(uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null))
        return uri
    }

    private fun displayName(label: String) = "TRASH2139-$nonce-$label.png"

    private fun trash(uri: Uri) {
        check(uri in created)
        assertEquals(1, resolver.update(uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null, null))
    }

    /** The real query, narrowed to this test's own rows (a CI emulator may hold others). */
    private fun ownTrash(): TrashLoad = when (val load = TrashRepository(context).load()) {
        is TrashLoad.Items -> TrashLoad.Items(
            load.items.filter { item -> created.any { it.toString() == item.uri } }, load.limited)
        else -> load
    }

    private val Uri.rowId get() = requireNotNull(lastPathSegment).toLong()

    @Test fun sizeOrderSurvivesLeavingTrashAndRestoresInIt() {
        val sentinel = insertPhoto("sentinel", 60)
        val small = insertPhoto("b", 60)
        val large = insertPhoto("c", 300)
        val medium = insertPhoto("a", 150)
        val bytes = listOf(small, large, medium).associateWith { uri ->
            requireNotNull(resolver.openFileDescriptor(uri, "r")).use { it.statSize }
        }
        listOf(small, large, medium).forEach(::trash)

        // What the sort keys compare, as the real provider reports it for a trashed row.
        val load = ownTrash()
        assertTrue("got $load", load is TrashLoad.Items)
        val items = (load as TrashLoad.Items).items.associateBy { it.uri }
        assertEquals("$load", 3, items.size)
        for ((uri, label) in listOf(small to "b", large to "c", medium to "a")) {
            val item = items.getValue(uri.toString())
            assertEquals("$item", bytes.getValue(uri), item.sizeBytes)
            assertEquals("$item", displayName(label), item.name)
            assertTrue("$item", item.takenAtMillis > 0L && item.modifiedAtSeconds > 0L)
        }

        val bySize = listOf(large, medium, small).map { it.rowId }
        show { withContext(Dispatchers.IO) { ownTrash() } }
        awaitTiles("the three trashed photos") { it.size == 3 }
        assertLine("Days left, most first")
        pick("size")
        awaitTiles("Size, largest first: $bySize") { it == bySize }
        assertLine("Size, largest first")

        // Leave with Back, as a person does, and open Trash again.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("Trash to close") { !compose.exists(hasTestTag("atlas-trash")) }
        compose.runOnIdle { open = true }
        awaitTiles("still Size after reopening: $bySize") { it == bySize }
        assertLine("Size, largest first")
        // On disk, so a new process reads the same choice.
        val stored = File(context.dataDir, "shared_prefs/$MEDIA_SORT_PREFS.xml")
        compose.awaitThat("the choice in $stored") {
            stored.exists() && stored.readText().contains("name=\"trash.key\">SIZE<")
        }
        saveUiEvidence("trash-2139-reopened-$look.png")

        // Restore the first photo of this order; the others stay, in the same order.
        compose.onNode(hasTestTag(tileTag(large.rowId)), useUnmergedTree = true)
            .performTouchInput { longClick() }
        compose.awaitThat("1 selected") { compose.exists(hasText("1 selected")) }
        compose.tap(hasTestTag("atlas-trash-restore"))
        allowConsent("restore")
        compose.awaitThat("Trash to say: 1 restored.", 30_000L) {
            compose.exists(hasTestTag("atlas-trash-message") and hasText("1 restored."))
        }
        awaitTiles("the other two, still by size") { it == bySize.drop(1) }
        assertLine("Size, largest first")
        saveUiEvidence("trash-2139-restored-$look.png")
        val states = TrashRepository(context).states(listOf(large, medium, small, sentinel).map { it.toString() })
        assertEquals("$states", TrashRowState.ACTIVE, states[large.toString()])
        assertEquals("$states", TrashRowState.TRASHED, states[medium.toString()])
        assertEquals("$states", TrashRowState.TRASHED, states[small.toString()])
        assertEquals("$states", TrashRowState.ACTIVE, states[sentinel.toString()])
    }

    /** Presses Allow in MediaProvider's own dialog, never another app's button. */
    private fun allowConsent(action: String) {
        fun allowButton(): AccessibilityNodeInfo? {
            clearSystemAnrDialogs()
            val automation = interactiveUiAutomation()
            return (automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow))
                .filter { it.packageName?.toString()?.startsWith("com.android.providers.media") == true }
                .flatMap { it.findAccessibilityNodeInfosByText("Allow") }
                .filter { node ->
                    val label = node.text?.toString()?.trim().orEmpty()
                    label.equals("Allow", true) || label.startsWith("Allow ", true)
                }
                .firstNotNullOfOrNull { node ->
                    generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }
                }
        }
        compose.awaitThat("Android's $action consent dialog", 60_000L) {
            val allow = allowButton() ?: return@awaitThat false
            check(allow.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Allow refused for $action: $allow" }
            true
        }
        compose.awaitThat("Android's $action dialog to close") { allowButton() == null }
    }
}

@RunWith(AndroidJUnit4::class)
class TrashSortDarkJourneyTest : TrashSortLooks(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class TrashSortLightFont200JourneyTest : TrashSortLooks(dark = false, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class TrashSortDarkFont200JourneyTest : TrashSortLooks(dark = true, fontScale = 2f)

/** The unit's states in one look, on injected items: names, sizes, dates and colours are invented. */
abstract class TrashSortLooks(private val dark: Boolean, private val fontScale: Float) {
    protected val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    protected val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    protected val look = (if (dark) "dark" else "light") + if (fontScale == 2f) "-font200" else ""
    protected var open by mutableStateOf(true)

    @Before fun api30Only() {
        assumeTrue("Trash screen needs API 30+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
    }

    /** All tests of a shard share the app's files: start and leave Trash on its default order. */
    @Before @After fun forgetTrashOrder() {
        assertTrue("trash.* cleared", context.applicationContext
            .getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)
            .edit().remove("trash.key").remove("trash.direction").commit())
    }

    protected fun show(refreshSignal: () -> Any? = { null }, load: suspend () -> TrashLoad) =
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                if (open) TrashScreen(onClose = { open = false }, onChanged = {}, onChooseMore = {},
                    refreshSignal = refreshSignal(), loader = load,
                    tileRenderer = { item, modifier ->
                        Box(modifier.testTag(tileTag(item.id))
                            .background(Color.hsv(item.id * 47 % 360f, 0.35f, 0.72f)))
                    },
                    previewRenderer = { _, modifier -> Box(modifier.background(Color(0xFF2639C9))) })
            }
        }

    protected fun tileTag(id: Long) = "trash-2139-tile-$id"

    /** Tile ids as read on screen: row by row, left to right. */
    private fun tiles(): List<Long> = compose.onAllNodes(SemanticsMatcher("a Trash tile's picture") {
        it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(tileTag(0).dropLast(1)) == true
    }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { it.config[SemanticsProperties.TestTag].substringAfterLast('-').toLong() }

    protected fun awaitTiles(what: String, accept: (List<Long>) -> Boolean) {
        var seen = emptyList<Long>()
        try {
            compose.awaitThat(what, 30_000L) { tiles().also { seen = it }.let(accept) }
        } catch (timeout: AssertionError) {
            throw AssertionError("tiles on screen were $seen; ${timeout.message}", timeout)
        }
    }

    protected fun assertLine(text: String) {
        compose.onNodeWithTag("atlas-photos-sort").assertContentDescriptionEquals("Sort: $text")
    }

    private fun openMenu() {
        compose.tap(hasTestTag("atlas-photos-sort"))
        compose.awaitThat("the order menu with Days left and Random") {
            compose.exists(hasTestTag("atlas-media-sort-days_left")) &&
                compose.exists(hasTestTag("atlas-media-sort-random"))
        }
    }

    private fun choose(key: String) {
        compose.tap(hasTestTag("atlas-media-sort-$key"))
        compose.awaitThat("the order menu to close") { !compose.exists(hasTestTag("atlas-photos-sort-menu")) }
    }

    protected fun pick(key: String) { openMenu(); choose(key) }

    private fun shot(state: String) {
        compose.waitForIdle()
        saveUiEvidence("trash-2139-$state-$look.png")
    }

    @Test fun ordersMenuLimitedAndEmpty() {
        val now = System.currentTimeMillis() / 1000L
        val items = (1L..14L).map { id ->
            val video = id % 5 == 0L
            TrashItem("content://media/external_primary/${if (video) "video" else "images"}/media/$id", id, video,
                expiresAtSeconds = now + (if (id <= 6) 29 else if (id <= 11) 12 else 3) * 86_400L - 600L,
                width = if (id % 3 == 1L) 3000 else 4000, height = if (id % 3 == 1L) 4000 else 3000,
                durationMs = if (video) 38_000L else null, sizeBytes = (id * 7 % 15 + 1) * 350_000L,
                name = "IMG_$id.jpg", takenAtMillis = (now - id * 86_400L) * 1_000L, modifiedAtSeconds = now - id)
        }
        var load by mutableStateOf<TrashLoad>(TrashLoad.Items(items, limited = false))
        show(refreshSignal = { load }) { load }

        awaitTiles("Days left, first item first") { it.firstOrNull() == items.first().id }
        assertLine("Days left, most first")
        assertTrue("expiry sections", compose.exists(hasTestTag("atlas-trash-section")))
        shot("days-left")

        openMenu()
        compose.onNodeWithTag("atlas-media-sort-days_left").assertIsSelected()
        shot("menu")

        choose("size")
        awaitTiles("largest first") { it.firstOrNull() == items.maxBy { item -> item.sizeBytes }.id }
        assertLine("Size, largest first")
        assertTrue("no section headers in a flat order", !compose.exists(hasTestTag("atlas-trash-section")))
        shot("size")

        pick("file_name")
        compose.tap(hasTestTag("atlas-photos-sort-direction"))
        awaitTiles("IMG_1 first") { it.firstOrNull() == 1L }
        assertLine("File name, A to Z")
        shot("name")

        compose.runOnIdle { load = TrashLoad.Items(items.take(6), limited = true) }
        compose.awaitThat("the limited access line") { compose.exists(hasTestTag("atlas-trash-limited")) }
        shot("limited")

        compose.runOnIdle { load = TrashLoad.Empty }
        compose.awaitThat("an empty Trash") { compose.exists(hasTestTag("atlas-trash-empty")) }
        assertTrue("nothing to sort", !compose.exists(hasTestTag("atlas-photos-sort")))
        shot("empty")
    }
}
