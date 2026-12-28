package nl.atlas.gallery

import android.accessibilityservice.AccessibilityService
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as UiColor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashOp
import nl.atlas.gallery.featuretrash.TrashPlan
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.featuretrash.TrashScreen
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID

/**
 * TRASH-1 (#1188) synthetic emulator journey. Only Atlas-owned synthetic rows
 * (photos and an active sentinel) are created and all are removed afterwards.
 * It drives Android's own MediaProvider consent both ways (Deny/Back and Allow),
 * so the counts on screen come from the provider requery, not from the dialog:
 * cancelled restore and Empty leave everything trashed; an allowed restore makes
 * the row active again; an allowed Delete forever removes it. The active sentinel
 * is never touched. Evidence: ui-evidence/trash-1188-*.png (S24+ portrait, light).
 * Other-app ownership, grant transitions and physical devices remain unverified.
 */
@RunWith(AndroidJUnit4::class)
class TrashJourneyTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val created = mutableListOf<Uri>()
    private val nonce = UUID.randomUUID().toString().take(8)

    @Before fun api30Only() {
        assumeTrue("Trash screen needs API 30+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
    }

    @After fun cleanup() {
        created.forEach { uri ->
            // A row deleted forever by the test is already gone; anything else must clean up.
            runCatching { resolver.delete(uri, null, null) }
                .onFailure { android.util.Log.w("AtlasTrash", "cleanup $uri", it) }
        }
    }

    private fun insertPhoto(label: String): Uri {
        val uri = requireNotNull(resolver.insert(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "TRASH1188-$nonce-$label.png")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-Trash1188/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        created += uri
        requireNotNull(resolver.openOutputStream(uri)).use { out ->
            val bmp = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.rgb(38, 57, 201))
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return uri
    }

    private fun setTrashed(uri: Uri, trashed: Boolean) {
        check(uri in created)
        assertEquals(1, resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0)
        }, null, null))
    }

    @Test fun repositoryListsOnlyTrashedRowsNewestFirstAndRevalidates() {
        val repo = TrashRepository(context)
        val sentinel = insertPhoto("sentinel")
        val older = insertPhoto("older")
        val newer = insertPhoto("newer")
        setTrashed(older, true)
        setTrashed(newer, true)

        val load = repo.load()
        assertTrue("got $load", load is TrashLoad.Items)
        val uris = (load as TrashLoad.Items).items.map { it.uri }
        assertFalse("active sentinel listed", sentinel.toString() in uris)
        // Newest trashed first: a later DATE_EXPIRES, or the same second and the later _ID.
        val ours = uris.filter { it == older.toString() || it == newer.toString() }
        assertEquals(listOf(newer.toString(), older.toString()), ours)
        load.items.filter { it.uri in ours }.forEach {
            assertTrue("expiry ${it.expiresAtSeconds}", (it.expiresAtSeconds ?: 1L) > 0)
        }

        // External restore between selection and action: the row is no longer submittable.
        setTrashed(older, false)
        val states = repo.states(listOf(older.toString(), newer.toString(), sentinel.toString(),
            "content://media/external/images/media/999999999"))
        assertEquals(TrashRowState.ACTIVE, states[older.toString()])
        assertEquals(TrashRowState.TRASHED, states[newer.toString()])
        assertEquals(TrashRowState.ACTIVE, states[sentinel.toString()])
        assertEquals(TrashRowState.MISSING, states["content://media/external/images/media/999999999"])
        assertEquals(listOf(newer.toString()),
            TrashPlan.submittable(listOf(older.toString(), newer.toString(), sentinel.toString()), states))

        // A >2,000 plan is split, each batch needs its own consent, nothing dropped.
        val big = TrashPlan.freeze((1L..2_345L).map { "content://media/external/images/media/$it" } +
            newer.toString() + newer.toString())
        assertEquals(listOf(2_000, 346), TrashPlan.batches(big).map { it.size })
    }

    private fun setScreen() = compose.setContent {
        AtlasGalleryTheme(dark = false) {
            // Real provider rows, narrowed to this test's own (a CI emulator may hold others).
            TrashScreen(onClose = {}, onChanged = {},
                loader = {
                    when (val l = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        TrashRepository(context).load()
                    }) {
                        is TrashLoad.Items -> TrashLoad.Items(
                            l.items.filter { item -> created.any { it.toString() == item.uri } }, l.limited)
                        else -> l
                    }
                },
                tileRenderer = { _, m -> Box(m.background(UiColor(0xFF2639C9))) },
                previewRenderer = { _, m -> Box(m.background(UiColor(0xFF2639C9))) })
        }
    }

    private fun tiles() = compose.onAllNodesWithTag("atlas-trash-tile").fetchSemanticsNodes().size

    private fun evidence(state: String) = saveUiEvidence("trash-1188-light-$state.png")

    /** Android's MediaProvider consent window, once it is on screen. */
    private fun consentRoot(): AccessibilityNodeInfo? {
        clearSystemAnrDialogs()
        val automation = interactiveUiAutomation()
        val roots = runCatching { automation.windows.mapNotNull { it.root } }.getOrDefault(emptyList()) +
            listOfNotNull(runCatching { automation.rootInActiveWindow }.getOrNull())
        return roots.firstOrNull {
            it.packageName?.toString()?.startsWith("com.android.providers.media") == true &&
                button(it) { label -> label.equals("Allow", true) || label.startsWith("Allow ", true) } != null
        }
    }

    private fun awaitConsent(what: String): AccessibilityNodeInfo {
        var root: AccessibilityNodeInfo? = null
        compose.awaitThat("Android's $what consent dialog", 60_000L) { consentRoot()?.also { root = it } != null }
        return root!!
    }

    private fun deny(root: AccessibilityNodeInfo) {
        val deny = button(root) { it.equals("Deny", true) || it.equals("Cancel", true) }
        if (deny == null || !deny.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            // Back on Android's dialog is the same RESULT_CANCELED.
            interactiveUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        compose.awaitThat("the consent dialog to close") { consentRoot() == null }
    }

    private fun allow(root: AccessibilityNodeInfo) {
        val allow = requireNotNull(button(root) { it.equals("Allow", true) || it.startsWith("Allow ", true) }) {
            "MediaProvider consent has no Allow button; texts=${texts(root)}"
        }
        check(allow.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Allow click refused; texts=${texts(root)}" }
        compose.awaitThat("the consent dialog to close") { consentRoot() == null }
    }

    private fun awaitMessage(text: String) = compose.awaitThat("Trash to say: $text", 30_000L) {
        compose.exists(hasTestTag("atlas-trash-message") and hasText(text))
    }

    @Test fun cancelledConsentKeepsEverythingAndAllowedConsentIsCountedFromTheProvider() {
        val sentinel = insertPhoto("sentinel")
        val a = insertPhoto("a")
        val b = insertPhoto("b")
        setTrashed(a, true); setTrashed(b, true)
        setScreen()
        compose.awaitThat("the two trashed tiles") { tiles() == 2 }
        val count = 2
        compose.awaitThat("Empty names the visible count") {
            compose.exists(hasTestTag("atlas-trash-empty-action") and hasText(TrashPlan.emptyLabel(count)))
        }
        evidence("few")

        // Preview and safe back (two tiles: open the first).
        compose.onAllNodesWithTag("atlas-trash-tile")[0].performTouchInput { click() }
        compose.awaitThat("the preview") { compose.exists(hasTestTag("atlas-trash-preview")) }
        evidence("preview")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("the grid after Back") { compose.exists(hasTestTag("atlas-trash-grid")) }

        // Selection: cross, count in the head, Restore and Delete forever.
        compose.onAllNodesWithTag("atlas-trash-tile")[0].performTouchInput { longClick() }
        compose.awaitThat("1 selected") { compose.exists(hasText("1 selected")) }
        compose.awaitThat("the selection bar") { compose.exists(hasTestTag("atlas-trash-actions")) }
        evidence("selected")

        // Restore consent cancelled.
        compose.tap(hasTestTag("atlas-trash-restore"))
        val restoreDialog = awaitConsent("restore")
        evidence("restore-consent")
        deny(restoreDialog)
        awaitMessage("Cancelled. Everything is still in Trash.")

        // Empty, frozen at the tap, cancelled at Android's delete consent.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitThat("selection cleared") { !compose.exists(hasTestTag("atlas-trash-actions")) }
        compose.tap(hasTestTag("atlas-trash-empty-action"))
        val emptyDialog = awaitConsent("delete forever")
        evidence("empty-consent")
        deny(emptyDialog)
        awaitMessage("Cancelled. Everything is still in Trash.")
        evidence("cancelled")
        var states = TrashRepository(context).states(listOf(a.toString(), b.toString(), sentinel.toString()))
        assertEquals(TrashRowState.TRASHED, states[a.toString()])
        assertEquals(TrashRowState.TRASHED, states[b.toString()])
        assertEquals(TrashRowState.ACTIVE, states[sentinel.toString()])
        assertEquals(count, tiles())

        // Allowed restore of one item: the provider says it is active again.
        compose.onAllNodesWithTag("atlas-trash-tile")[0].performTouchInput { longClick() }
        compose.awaitThat("1 selected") { compose.exists(hasText("1 selected")) }
        compose.tap(hasTestTag("atlas-trash-restore"))
        allow(awaitConsent("restore"))
        awaitMessage("1 restored.")
        compose.awaitThat("one tile fewer") { tiles() == count - 1 }
        evidence("restored")
        states = TrashRepository(context).states(listOf(a.toString(), b.toString(), sentinel.toString()))
        val restored = listOf(a, b).single { states[it.toString()] == TrashRowState.ACTIVE }
        val left = listOf(a, b).single { it != restored }
        assertEquals(TrashRowState.TRASHED, states[left.toString()])
        assertEquals(TrashRowState.ACTIVE, states[sentinel.toString()])

        // Allowed Delete forever from the preview: the provider no longer has the row.
        compose.awaitThat("the remaining tile") { tiles() == count - 1 }
        compose.tap(hasTestTag("atlas-trash-tile")) { compose.exists(hasTestTag("atlas-trash-preview")) }
        compose.tap(hasTestTag("atlas-trash-preview-delete"))
        allow(awaitConsent("delete forever"))
        compose.awaitThat("the deleted row to leave the grid", 30_000L) {
            compose.exists(hasTestTag("atlas-trash-message")) && tiles() == 0
        }
        evidence("deleted")
        val after = TrashRepository(context).states(listOf(left.toString(), sentinel.toString()))
        assertEquals(TrashRowState.MISSING, after[left.toString()])
        assertEquals(TrashRowState.ACTIVE, after[sentinel.toString()])
    }

    private fun button(root: AccessibilityNodeInfo, accept: (String) -> Boolean): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 30) return null
            val label = node.text?.toString()?.trim()
            if (label != null && accept(label)) {
                generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }?.let { return it }
            }
            return (0 until node.childCount).firstNotNullOfOrNull { walk(node.getChild(it), depth + 1) }
        }
        return walk(root, 0)
    }

    private fun texts(node: AccessibilityNodeInfo?, out: MutableSet<String> = LinkedHashSet(),
        depth: Int = 0): Set<String> {
        if (node == null || depth > 30 || out.size > 60) return out
        listOfNotNull(node.text, node.contentDescription).map { it.toString().trim().take(80) }
            .filter { it.isNotEmpty() }.forEach { out += it }
        for (i in 0 until node.childCount) texts(node.getChild(i), out, depth + 1)
        return out
    }
}
