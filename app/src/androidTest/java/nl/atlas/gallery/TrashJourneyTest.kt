package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.graphics.Color as UiColor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashOp
import nl.atlas.gallery.featuretrash.TrashPlan
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.featuretrash.TrashScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * TRASH-1 (#1188) synthetic emulator journey. Only Atlas-owned synthetic rows
 * (a photo, a "video"-collection row and an active sentinel) are created and all
 * are removed afterwards. Native consent approval is NOT driven here (Android's
 * dialog cannot be approved from a test without UiAutomator); this test proves
 * cancel for both consent types, provider-side revalidation and the Trash states.
 * Physical-device behaviour and other-app ownership remain unverified.
 */
@RunWith(AndroidJUnit4::class)
class TrashJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val created = mutableListOf<Uri>()
    private val nonce = UUID.randomUUID().toString().take(8)

    @Before fun emulatorApi30Only() {
        assumeTrue("Synthetic Trash journey is emulator only",
            Build.HARDWARE.contains("ranchu", true) || Build.HARDWARE.contains("goldfish", true))
        assumeTrue("Trash screen needs API 30+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
    }

    @After fun cleanup() {
        created.forEach { runCatching { resolver.delete(it, null, null) } }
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
        Thread.sleep(1_100) // DATE_EXPIRES has second resolution
        setTrashed(newer, true)

        val load = repo.load()
        assertTrue("got $load", load is TrashLoad.Items)
        val uris = (load as TrashLoad.Items).items.map { it.uri }
        assertFalse("active sentinel listed", sentinel.toString() in uris)
        val ours = uris.filter { it == older.toString() || it == newer.toString() }
        assertEquals(listOf(newer.toString(), older.toString()), ours)
        load.items.filter { it.uri in ours }.forEach {
            assertTrue("expiry ${it.expiresAtSeconds}", it.expiresAtSeconds == null || it.expiresAtSeconds!! > 0)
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

        // Both consent requests can be built for the exact frozen set (not launched here).
        repo.request(TrashOp.RESTORE, listOf(newer.toString())).cancelSafely()
        repo.request(TrashOp.DELETE_FOREVER, listOf(newer.toString())).cancelSafely()

        // A >2,000 plan is split, each batch needs its own consent, nothing dropped.
        val big = TrashPlan.freeze((1L..2_345L).map { "content://media/external/images/media/$it" } +
            newer.toString() + newer.toString())
        assertEquals(listOf(2_000, 346), TrashPlan.batches(big).map { it.size })
    }

    private fun android.app.PendingIntent.cancelSafely() = runCatching { cancel() }

    private fun setScreen() = compose.setContent {
        TrashScreen(onClose = {}, onChanged = {},
            tileRenderer = { _, m -> androidx.compose.foundation.layout.Box(m.background(UiColor(0xFF2639C9))) },
            previewRenderer = { _, m -> androidx.compose.foundation.layout.Box(m.background(UiColor(0xFF2639C9))) })
    }

    private fun cancelNativeDialog() {
        // Wait for Android's consent dialog, then press Back on it (cancel).
        Thread.sleep(2_000)
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("input keyevent KEYCODE_BACK").close()
    }

    @Test fun gridSelectionPreviewAndCancelledConsentKeepEverythingInTrash() {
        val sentinel = insertPhoto("sentinel")
        val a = insertPhoto("a")
        val b = insertPhoto("b")
        setTrashed(a, true); setTrashed(b, true)
        setScreen()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("atlas-trash-tile").fetchSemanticsNodes().isNotEmpty() }
        val count = compose.onAllNodesWithTag("atlas-trash-tile").fetchSemanticsNodes().size
        compose.onNodeWithText(TrashPlan.emptyLabel(count)).assertIsDisplayed()

        // Preview and safe back.
        compose.onAllNodesWithTag("atlas-trash-tile")[0].performClick()
        compose.onNodeWithTag("atlas-trash-preview").assertIsDisplayed()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("atlas-trash-grid").assertIsDisplayed()

        // Selection: held sphere, count in the head, Restore and Delete forever.
        compose.onAllNodesWithTag("atlas-trash-tile")[0].performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithTag("atlas-trash-actions").assertIsDisplayed()

        // Restore consent cancelled.
        compose.onNodeWithTag("atlas-trash-restore").performClick()
        cancelNativeDialog()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("atlas-trash-message").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Cancelled. Everything is still in Trash.").assertIsDisplayed()

        // Delete-forever consent cancelled (Empty, frozen at the tap).
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("atlas-trash-empty-action").performClick()
        cancelNativeDialog()
        compose.waitForIdle()
        Thread.sleep(1_000)
        compose.onNodeWithText("Cancelled. Everything is still in Trash.").assertIsDisplayed()

        val states = TrashRepository(context).states(listOf(a.toString(), b.toString(), sentinel.toString()))
        assertEquals(TrashRowState.TRASHED, states[a.toString()])
        assertEquals(TrashRowState.TRASHED, states[b.toString()])
        assertEquals(TrashRowState.ACTIVE, states[sentinel.toString()])
        compose.onAllNodesWithTag("atlas-trash-tile").assertCountEquals(count)
    }
}
