package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.advanceVirtualTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** #577 TIDY-1A: resume journey on generated PNGs; never personal media. */
@RunWith(AndroidJUnit4::class)
class DeclutterResumeEvidenceTest {
    private val rule = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(rule)

    private val folder = "Pictures/ATLAS-Declutter-Resume/"

    private fun insert(name: String, color: Int): Uri {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val uri = requireNotNull(resolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, folder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        val bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            resolver.openOutputStream(uri)!!.use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null)
        return uri
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        rule.advanceVirtualTime(700)
        rule.waitForIdle()
        saveUiEvidence(name)
    }

    @Test fun resumeOffersFirstUnkeptPhotoPersistsKeepAndResetsOnlyAfterConfirm() {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val uris = listOf(
            insert("ATLAS_577_A.png", AndroidColor.rgb(33, 145, 192)),
            insert("ATLAS_577_B.png", AndroidColor.rgb(192, 120, 33)),
            insert("ATLAS_577_C.png", AndroidColor.rgb(90, 160, 70))
        )
        try {
            val deck = uris.mapIndexed { i, uri ->
                MediaRecord(577L + i, uri.toString(), "ATLAS_577_${'A' + i}.png", folder,
                    4096L, 577L + i, false, modifiedAtSeconds = 1L)
            }
            val store = InMemoryDeclutterKeepStore()
            val key = declutterScopeKey("album", folder, sort = "size")
            store.add(key, declutterKeepIdentity(deck[0]))
            store.add(key, declutterKeepIdentity(deck[1]))
            var dark by mutableStateOf(false)
            var fontScale by mutableStateOf(1f)
            var exited by mutableStateOf(false)
            rule.setContent {
                val base = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                    AtlasGalleryTheme(dark = dark) {
                        DeclutterScreen(folder, deck, onExit = { exited = true },
                            onTrashRequest = {}, scopeKey = key, keepStore = store)
                    }
                }
            }
            // ONE-14C (#1900): a full landing page, not a sheet over the deck.
            rule.onNodeWithTag("atlas-declutter-resume-landing").assertExists()
            rule.onNodeWithTag("atlas-declutter-resume-dialog").assertDoesNotExist()
            rule.onNodeWithTag("atlas-declutter-resume-count").assertTextEquals("2 of 3 reviewed")
            rule.onNodeWithTag("atlas-declutter-resume-total", useUnmergedTree = true).assertTextEquals("3")
            rule.onNodeWithTag("atlas-declutter-resume-title", useUnmergedTree = true).assertTextEquals("Keep or delete")
            // The hero is the photo Resume opens first.
            rule.onNodeWithTag("atlas-declutter-resume-hero").assertExists()
            for (tag in listOf("atlas-declutter-resume", "atlas-declutter-start-again",
                "atlas-declutter-not-now")) {
                rule.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp)
            }
            capture("one14c-1900-resumable-light-1x.png")
            rule.runOnIdle { dark = true }
            capture("one14c-1900-resumable-dark-1x.png")
            // 200%: the page scrolls, so every action is reachable without hiding another.
            rule.runOnIdle { fontScale = 2f }
            capture("one14c-1900-resumable-dark-2x.png")
            for (tag in listOf("atlas-declutter-resume", "atlas-declutter-start-again",
                "atlas-declutter-not-now")) {
                rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
                    .assertHasClickAction().assertHeightIsAtLeast(48.dp)
            }
            capture("one14c-1900-resumable-dark-2x-actions.png")
            rule.runOnIdle { dark = false }
            capture("one14c-1900-resumable-light-2x-actions.png")
            rule.runOnIdle { fontScale = 1f }

            // Start again asks first (own copy, 48 dp targets); cancelling keeps every Keep.
            rule.onNodeWithTag("atlas-declutter-start-again").performClick()
            rule.onNodeWithTag("atlas-declutter-reset-confirm").assertHeightIsAtLeast(48.dp)
            rule.onNodeWithTag("atlas-declutter-reset-cancel").assertHeightIsAtLeast(48.dp)
            rule.onNodeWithText("Start this review again?").assertExists()
            rule.onNodeWithText("Your 2 kept photos here will come back for review. Nothing is deleted.")
                .assertExists()
            capture("one14c-1900-start-again-confirm-light-1x.png")
            rule.runOnIdle { dark = true }
            capture("one14c-1900-start-again-confirm-dark-1x.png")
            rule.runOnIdle { fontScale = 2f }
            capture("one14c-1900-start-again-confirm-dark-2x.png")
            rule.runOnIdle { fontScale = 1f }
            rule.onNodeWithTag("atlas-declutter-reset-cancel").performClick()
            assertEquals(2, store.load(key).size)
            // Cancel returns to the same landing, nothing changed.
            rule.onNodeWithTag("atlas-declutter-resume-landing").assertExists()
            rule.onNodeWithTag("atlas-declutter-resume-count").assertTextEquals("2 of 3 reviewed")
            rule.runOnIdle { dark = true }

            rule.onNodeWithTag("atlas-declutter-resume").performClick()
            rule.onNodeWithTag("atlas-declutter-progress").assertTextEquals("Reviewed 2 of 3")
            rule.onNodeWithText("ATLAS_577_C.png", substring = true).assertExists()
            capture("declutter-577-deck-dark.png")
            rule.runOnIdle { dark = false }
            capture("declutter-577-deck-light.png")

            // 200% type on the real deck: progress line and both primary actions stay
            // displayed, clickable, 48 dp tall, and in reading order (Stage left of Keep,
            // both below the progress line) so focus reaches them without scrolling.
            rule.runOnIdle { fontScale = 2f }
            rule.waitForIdle()
            val progressTop = rule.onNodeWithTag("atlas-declutter-progress")
                .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            val stage = rule.onNodeWithTag("atlas-declutter-discard")
                .assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp)
            val keep = rule.onNodeWithTag("atlas-declutter-keep")
                .assertIsDisplayed().assertHasClickAction().assertHeightIsAtLeast(48.dp)
            val stageBox = stage.fetchSemanticsNode().boundsInRoot
            val keepBox = keep.fetchSemanticsNode().boundsInRoot
            assertTrue("stage before keep", stageBox.left < keepBox.left || stageBox.top < keepBox.top)
            assertTrue("actions below progress", stageBox.top > progressTop && keepBox.top > progressTop)
            capture("declutter-577-deck-large.png")
            rule.runOnIdle { fontScale = 1f }

            // Keep is saved at once; a stage never is. The last Keep ends on the
            // completed-source state, not the generic folder page.
            rule.onNodeWithTag("atlas-declutter-keep").performClick()
            assertEquals(3, store.load(key).size)
            rule.onNodeWithTag("atlas-declutter-complete").assertExists()
            rule.onNodeWithText("All 3 items reviewed.").assertExists()
            rule.onNodeWithText("Folder review complete").assertDoesNotExist()
            rule.onNodeWithTag("atlas-declutter-undo").assertDoesNotExist()
            rule.onNodeWithTag("atlas-declutter-complete-back").assertHeightIsAtLeast(48.dp)
            rule.onNodeWithTag("atlas-declutter-complete-restart").assertHeightIsAtLeast(48.dp)
            // The active review keeps its own header (brief: review header unchanged).
            rule.onNodeWithTag("atlas-header-title").assertTextEquals("Keep or delete, one by one")
            capture("one14c-1900-completed-active-light-1x.png")
            // Restart still needs its confirmation; cancelling keeps every Keep.
            rule.onNodeWithTag("atlas-declutter-complete-restart").performClick()
            rule.onNodeWithTag("atlas-declutter-reset-dialog").assertExists()
            rule.onNodeWithTag("atlas-declutter-reset-cancel").performClick()
            assertEquals(3, store.load(key).size)
            // Confirmed restart clears this source and returns to the first photo.
            rule.onNodeWithTag("atlas-declutter-complete-restart").performClick()
            rule.onNodeWithTag("atlas-declutter-reset-confirm").performClick()
            assertEquals(0, store.load(key).size)
            rule.onNodeWithTag("atlas-declutter-progress").assertTextEquals("Reviewed 0 of 3")
        } finally {
            uris.forEach { resolver.delete(it, null, null) }
        }
    }
    private fun fakeDeck(count: Int) = (1..count).map { i ->
        MediaRecord(900L + i, "content://media/external/images/media/${900 + i}",
            "ATLAS_577_FAKE_$i.png", folder, 2048L, 900L + i, false, modifiedAtSeconds = 1L)
    }

    @Test fun keepingEveryPhotoOfAFreshReviewEndsOnAllReviewed() {
        val deck = fakeDeck(2)
        val store = InMemoryDeclutterKeepStore()
        val key = declutterScopeKey("album", folder, sort = "size")
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                DeclutterScreen(folder, deck, onExit = {}, onTrashRequest = {},
                    scopeKey = key, keepStore = store)
            }
        }
        rule.onNodeWithTag("atlas-declutter-keep").performClick()
        rule.onNodeWithTag("atlas-declutter-complete").assertDoesNotExist()
        rule.onNodeWithTag("atlas-declutter-keep").performClick()
        rule.onNodeWithTag("atlas-declutter-complete").assertExists()
        rule.onNodeWithText("All 2 items reviewed.").assertExists()
        assertEquals(2, store.load(key).size)
    }

    @Test fun everyItemKeptShowsAllReviewedAndNeverOffersAMissingResume() {
        val deck = fakeDeck(3)
        val store = InMemoryDeclutterKeepStore()
        val key = declutterScopeKey("album", folder, sort = "size")
        deck.forEach { store.add(key, declutterKeepIdentity(it)) }
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        var exited by mutableStateOf(false)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    DeclutterScreen(folder, deck, onExit = { exited = true },
                        onTrashRequest = {}, scopeKey = key, keepStore = store)
                }
            }
        }
        rule.onNodeWithTag("atlas-declutter-complete").assertExists()
        rule.onNodeWithText("All 3 items reviewed.").assertExists()
        rule.onNodeWithTag("atlas-declutter-resume-landing").assertDoesNotExist()
        // ONE-14C: one name per concept, plain Back.
        rule.onNodeWithTag("atlas-header-title").assertTextEquals("Keep or delete")
        rule.onNodeWithContentDescription("Back").assertExists()
        rule.onNodeWithTag("atlas-declutter-complete-back").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("atlas-declutter-complete-restart").assertHeightIsAtLeast(48.dp)
        capture("one14c-1900-completed-light-1x.png")
        rule.runOnIdle { dark = true }
        capture("one14c-1900-completed-dark-1x.png")
        rule.runOnIdle { fontScale = 2f }
        rule.onNodeWithTag("atlas-declutter-complete-back").assertIsDisplayed()
        rule.onNodeWithTag("atlas-declutter-complete-restart").assertIsDisplayed()
        capture("one14c-1900-completed-dark-2x.png")
        rule.runOnIdle { dark = false }
        capture("one14c-1900-completed-light-2x.png")
        rule.runOnIdle { fontScale = 1f }

        // No automatic reset: restart needs its confirmation, and cancelling keeps the Keeps.
        rule.onNodeWithTag("atlas-declutter-complete-restart").performClick()
        rule.onNodeWithTag("atlas-declutter-reset-dialog").assertExists()
        rule.onNodeWithTag("atlas-declutter-reset-cancel").performClick()
        assertEquals(3, store.load(key).size)
        rule.onNodeWithTag("atlas-declutter-complete").assertExists()

        rule.onNodeWithTag("atlas-declutter-complete-back").performClick()
        rule.runOnIdle { assertTrue(exited) }
        assertEquals(3, store.load(key).size)
    }

    @Test fun keepsPersistInPrivatePreferencesAcrossRemountsPerAlbumAndStageNeverDoes() {
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("atlas_declutter_keeps_test_577", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val keyA = declutterScopeKey("album", "Pictures/AlbumA/", sort = "size")
            val keyB = declutterScopeKey("album", "Pictures/AlbumB/", sort = "size")
            val deckA = fakeDeck(3)
            val deckB = fakeDeck(2).map {
                MediaRecord(it.id + 100, it.uri + "b", it.name + "B", "Pictures/AlbumB/",
                    it.sizeBytes, it.takenAtMillis, false, modifiedAtSeconds = 1L)
            }
            // Album B has one saved Keep from an earlier session.
            SharedPreferencesDeclutterKeepStore(prefs).add(keyB, declutterKeepIdentity(deckB[0]))

            var generation by mutableStateOf(0)
            var showB by mutableStateOf(false)
            rule.setContent {
                // A new store object per mount: nothing survives in memory, only in preferences.
                key(generation, showB) {
                    val store = SharedPreferencesDeclutterKeepStore(prefs)
                    AtlasGalleryTheme(dark = false) {
                        if (showB) DeclutterScreen("Pictures/AlbumB/", deckB, onExit = {},
                            onTrashRequest = {}, scopeKey = keyB, keepStore = store)
                        else DeclutterScreen("Pictures/AlbumA/", deckA, onExit = {},
                            onTrashRequest = {}, scopeKey = keyA, keepStore = store)
                    }
                }
            }
            // First open of A has no saved Keeps: straight to review. Keep one, stage one.
            rule.onNodeWithTag("atlas-declutter-resume-landing").assertDoesNotExist()
            rule.onNodeWithTag("atlas-declutter-keep").performClick()
            rule.onNodeWithTag("atlas-declutter-discard").performClick()
            val fresh = SharedPreferencesDeclutterKeepStore(prefs)
            assertEquals(setOf(declutterKeepIdentity(deckA[0])), fresh.load(keyA))
            assertEquals(setOf(declutterKeepIdentity(deckB[0])), fresh.load(keyB))

            // Destroy and remount Declutter: the Keep is offered back, the stage is not.
            rule.runOnIdle { generation++ }
            rule.onNodeWithText("1 of 3 reviewed").assertExists()
            rule.onNodeWithTag("atlas-declutter-resume").performClick()
            rule.onNodeWithTag("atlas-declutter-progress").assertTextEquals("Reviewed 1 of 3")
            rule.onNodeWithText("ATLAS_577_FAKE_2.png", substring = true).assertExists()

            // Album B is its own source: its saved Keep is offered there, then A's
            // confirmed reset must leave it untouched.
            rule.runOnIdle { showB = true }
            rule.onNodeWithText("1 of 2 reviewed").assertExists()
            rule.runOnIdle { showB = false }
            rule.onNodeWithText("1 of 3 reviewed").assertExists()
            rule.onNodeWithTag("atlas-declutter-start-again").performClick()
            rule.onNodeWithTag("atlas-declutter-reset-confirm").performClick()
            val after = SharedPreferencesDeclutterKeepStore(prefs)
            assertEquals(emptySet<String>(), after.load(keyA))
            assertEquals(setOf(declutterKeepIdentity(deckB[0])), after.load(keyB))
        } finally {
            prefs.edit().clear().commit()
        }
    }

    /** ONE-14C (#1900): fresh source opens straight on the deck, never a landing. */
    @Test fun freshSourceGoesStraightToTheDeck() {
        val deck = fakeDeck(3)
        val store = InMemoryDeclutterKeepStore()
        val key = declutterScopeKey("album", folder, sort = "size")
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    DeclutterScreen(folder, deck, onExit = {}, onTrashRequest = {},
                        scopeKey = key, keepStore = store)
                }
            }
        }
        rule.onNodeWithTag("atlas-declutter-resume-landing").assertDoesNotExist()
        rule.onNodeWithTag("atlas-declutter-progress").assertTextEquals("Reviewed 0 of 3")
        for ((night, scale) in listOf(false to 1f, true to 1f, false to 2f, true to 2f)) {
            rule.runOnIdle { dark = night; fontScale = scale }
            capture("one14c-1900-fresh-${if (night) "dark" else "light"}-${scale.toInt()}x.png")
        }
    }

    /** ONE-14C: Not now, header Back and system Back all leave without touching Keeps. */
    @Test fun landingNotNowAndBackLeaveWithoutChangingKeeps() {
        val deck = fakeDeck(3)
        val store = InMemoryDeclutterKeepStore()
        val key = declutterScopeKey("album", folder, sort = "size")
        store.add(key, declutterKeepIdentity(deck[0]))
        var exits by mutableStateOf(0)
        var dispatcher: androidx.activity.OnBackPressedDispatcher? = null
        rule.setContent {
            dispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
                ?.onBackPressedDispatcher
            AtlasGalleryTheme(dark = false) {
                DeclutterScreen(folder, deck, onExit = { exits++ }, onTrashRequest = {},
                    scopeKey = key, keepStore = store)
            }
        }
        rule.onNodeWithTag("atlas-declutter-not-now").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, exits) }
        rule.onNodeWithContentDescription("Back").performClick()
        rule.runOnIdle { assertEquals(2, exits) }
        rule.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
        rule.runOnIdle { assertEquals(3, exits) }
        assertEquals(setOf(declutterKeepIdentity(deck[0])), store.load(key))
    }

    /**
     * ONE-14C catalogue changed: a kept item left the source and a new one
     * arrived. Counts come from DeclutterProgress (only live Keeps count), the
     * landing never offers the removed photo, and Resume lands on the first
     * live unkept item, exactly as the old sheet did.
     */
    @Test fun catalogueChangedLandingCountsOnlyLiveKeepsAndResumesOnALivePhoto() {
        val before = fakeDeck(4)
        val store = InMemoryDeclutterKeepStore()
        val key = declutterScopeKey("album", folder, sort = "size")
        // Kept: item 1 (stays) and item 2 (removed below).
        store.add(key, declutterKeepIdentity(before[0]))
        store.add(key, declutterKeepIdentity(before[1]))
        val added = MediaRecord(999L, "content://media/external/images/media/999",
            "ATLAS_577_NEW.png", folder, 2048L, 999L, false, modifiedAtSeconds = 1L)
        val after = listOf(before[0], before[2], before[3], added)
        var dark by mutableStateOf(false)
        var fontScale by mutableStateOf(1f)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    DeclutterScreen(folder, after, onExit = {}, onTrashRequest = {},
                        scopeKey = key, keepStore = store)
                }
            }
        }
        rule.onNodeWithTag("atlas-declutter-resume-count").assertTextEquals("1 of 4 reviewed")
        rule.onNodeWithTag("atlas-declutter-resume-total", useUnmergedTree = true).assertTextEquals("4")
        for ((night, scale) in listOf(false to 1f, true to 1f, false to 2f, true to 2f)) {
            rule.runOnIdle { dark = night; fontScale = scale }
            capture("one14c-1900-catalogue-changed-${if (night) "dark" else "light"}-${scale.toInt()}x.png")
        }
        rule.runOnIdle { dark = false; fontScale = 1f }
        rule.onNodeWithTag("atlas-declutter-resume").performScrollTo().performClick()
        rule.onNodeWithTag("atlas-declutter-progress").assertTextEquals("Reviewed 1 of 4")
        rule.onNodeWithText("ATLAS_577_FAKE_3.png", substring = true).assertExists()
        // Frozen deck: a Keep moves on to the next live item, order unchanged.
        rule.onNodeWithTag("atlas-declutter-keep").performClick()
        rule.onNodeWithText("ATLAS_577_FAKE_4.png", substring = true).assertExists()
        rule.onNodeWithTag("atlas-declutter-keep").performClick()
        rule.onNodeWithText("ATLAS_577_NEW.png", substring = true).assertExists()
        assertTrue(declutterKeepIdentity(before[1]) in store.load(key))
    }

    /** ONE-14C large: a 10k source opens the landing with exact counts. */
    @Test fun tenThousandItemSourceOpensTheLanding() {
        val deck = (1..10_000).map { i ->
            MediaRecord(20_000L + i, "content://media/external/images/media/${20_000 + i}",
                "ATLAS_1900_BIG_$i.png", folder, 2048L, 20_000L + i, false, modifiedAtSeconds = 1L)
        }
        val store = InMemoryDeclutterKeepStore()
        val key = declutterScopeKey("album", folder, sort = "size")
        deck.take(6_400).forEach { store.add(key, declutterKeepIdentity(it)) }
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                DeclutterScreen(folder, deck, onExit = {}, onTrashRequest = {},
                    scopeKey = key, keepStore = store)
            }
        }
        rule.onNodeWithTag("atlas-declutter-resume-count").assertTextEquals("6400 of 10000 reviewed")
        capture("one14c-1900-large-10k-light-1x.png")
        rule.onNodeWithTag("atlas-declutter-resume").performScrollTo().performClick()
        rule.onNodeWithTag("atlas-declutter-progress").assertTextEquals("Reviewed 6400 of 10000")
        rule.onNodeWithText("ATLAS_1900_BIG_6401.png", substring = true).assertExists()
    }
}
