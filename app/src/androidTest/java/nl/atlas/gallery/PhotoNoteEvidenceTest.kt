package nl.atlas.gallery

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurenotes.PhotoNoteStore
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * NOTE-1 (#2414), the real MainActivity at Galaxy S24+ size with a real keyboard: a memory is typed on a
 * photo in Details, closing the keyboard keeps it, Search finds it, and Undo brings back a removed one.
 * Light, dark, and 200% text; invented pictures and words.
 */
@RunWith(AndroidJUnit4::class)
class PhotoNoteLightEvidenceTest : PhotoNoteEvidence(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class PhotoNoteDarkEvidenceTest : PhotoNoteEvidence(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class PhotoNoteFont200EvidenceTest : PhotoNoteEvidence(dark = false, fontScale = 2f)

abstract class PhotoNoteEvidence(dark: Boolean, fontScale: Float) {
    private val look = if (fontScale > 1f) "font200" else if (dark) "dark" else "light"
    private val fixtures = DetailsFolderFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val noMemories = object : ExternalResource() {
        override fun before() = clear()
        override fun after() = clear()
        private fun clear() = store().use { store -> store.notes().forEach { store.clear(it.id) } }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(noMemories).around(compose)

    private fun store() = PhotoNoteStore(InstrumentationRegistry.getInstrumentation().targetContext)
    private fun stored() = store().use { store -> store.notes().map { it.text } }

    private fun shown(tag: String) = compose.awaitThat(tag, 60_000L) { compose.exists(hasTestTag(tag)) }
    private fun save(name: String) {
        compose.waitForIdle()
        saveUiEvidence("photo-note-$look-$name.png")
    }

    @Test fun aMemoryIsTypedFoundRemovedAndPutBack() {
        val photo = fixtures.folderIds.first()
        shown("atlas-timeline-media-${fixtures.otherIds.last()}")
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-$photo"))
        compose.tap(hasTestTag("atlas-timeline-media-$photo"))
        compose.openViewerDetails()
        shown("atlas-memory-add")
        save("none")

        compose.tap(hasTestTag("atlas-memory-add"))
        shown("atlas-memory-field")
        compose.typeText(hasTestTag("atlas-memory-field"), MEMORY, KeyboardAfter.Shown)
        save("typing")
        // Nothing confirms it: the keyboard that is put away ends the typing, and the photo stays open.
        compose.hideKeyboard()
        shown("atlas-memory-text")
        assertTrue(compose.exists(hasTestTag("atlas-viewer-details")))
        compose.awaitThat("the memory in the store") { stored() == listOf(MEMORY) }
        save("written")

        back()
        compose.awaitThat("Pictures again") { !compose.exists(hasTestTag("atlas-viewer")) }
        compose.tap(hasTestTag("atlas-nav-search"))
        compose.tap(hasTestTag("atlas-search-scope-library"))
        shown("atlas-search-field")
        compose.typeText(hasTestTag("atlas-search-field"), "lighthouse", KeyboardAfter.Shown)
        compose.hideKeyboard()
        shown("atlas-memory-result")
        save("found")
        compose.tap(hasTestTag("atlas-memory-result"))
        shown("atlas-memory-text")

        compose.tap(hasTestTag("atlas-memory-text"))
        shown("atlas-memory-field")
        compose.onNodeWithTag("atlas-memory-field").performTextClearance()
        compose.hideKeyboard()
        compose.awaitThat("Memory removed") { compose.exists(hasText("Memory removed")) }
        save("removed")
        assertEquals(emptyList<String>(), stored())
        compose.tap(hasTestTag("atlas-memory-undo"))
        shown("atlas-memory-text")
        assertEquals(listOf(MEMORY), stored())
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private companion object {
        const val MEMORY = "Lighthouse walk with Noor. We missed the last ferry and slept in the harbour office."
    }
}
