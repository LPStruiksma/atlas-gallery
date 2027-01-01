package nl.atlas.gallery.featurenotes

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/** NOTE-1 (#2414): a memory is written on a photo in Details and found again in Search, in the real MainActivity. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PhotoNoteJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, ids from 1: every third photo is in Hills, the others in Harbour. */
    private val library = FakeMediaLibrary(List(9) {
        FakePicture("IMG_2414_$it.png", "Pictures/${if (it % 3 == 2) "ATLAS-Hills" else "ATLAS-Harbour"}/",
            1_790_000_000_000L - it * 86_400_000L, COLORS[it % COLORS.size])
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    /** In every test: what was written is in no log, and so in no diagnostics or crash record made of it. */
    @After fun nothingOfAMemoryIsLogged() {
        val told = ShadowLog.getLogs().filter { log ->
            SECRETS.any { it in log.msg.orEmpty() || it in log.throwable?.stackTraceToString().orEmpty() } }
        assertEquals("a memory in the log", emptyList<String>(), told.map { "${it.tag}: ${it.msg}" })
    }

    private fun store() = PhotoNoteStore(RuntimeEnvironment.getApplication())
    private fun stored(): List<String> = if (!database().exists()) emptyList() else store().use { it.notes().map { note -> note.text } }
    private fun database() = RuntimeEnvironment.getApplication().getDatabasePath(PhotoNoteStore.DATABASE_NAME)

    private fun open(id: Long) {
        app.waitFor("the library") { app.photos().size == 9 }
        app.tapPhoto(id)
        app.waitFor("Details") { app.exists("atlas-viewer-details") }
    }

    private fun shownMemory(): String? = compose.onAllNodes(hasTestTag("atlas-memory-text")).fetchSemanticsNodes()
        .singleOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    private fun awaitMemory(text: String?) = app.waitFor("the memory \"$text\"") {
        !app.exists("atlas-memory-field") && shownMemory() == text && (text != null) != app.exists("atlas-memory-add")
    }

    /** Opens the field for the photo on screen and types [text] over what is there. */
    private fun type(text: String) {
        app.waitFor("the way into the field") { app.exists("atlas-memory-add") || app.exists("atlas-memory-text") }
        app.tap(if (app.exists("atlas-memory-add")) "atlas-memory-add" else "atlas-memory-text")
        app.waitFor("the field") { app.exists("atlas-memory-field") }
        app.node("atlas-memory-field").assertIsFocused().performTextReplacement(text)
    }

    private fun write(text: String) {
        type(text)
        app.back()
        awaitMemory(text)
        app.waitFor("it is stored") { text in stored() }
    }

    private fun closeViewer() {
        app.back()
        app.waitFor("the photos") { !app.exists("atlas-viewer") && app.photos().isNotEmpty() }
    }

    private fun search(words: String) {
        app.tap("atlas-nav-search")
        app.tap("atlas-search-scope-library")
        app.waitFor("the search field") { app.exists("atlas-search-field") }
        app.node("atlas-search-field").performTextReplacement(words)
        app.node("atlas-search-field").performImeAction()
    }

    /** What the page takes from the bottom for a keyboard, as Android tells it; Robolectric draws none. */
    private fun keyboard(heightDp: Int) {
        compose.runOnUiThread {
            val density = compose.activity.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()
            val status = Insets.of(0, px(24), 0, 0)
            val navigation = Insets.of(0, 0, 0, px(24))
            val all = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), status)
                .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars(), status)
                .setInsets(WindowInsetsCompat.Type.navigationBars(), navigation)
                .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars(), navigation)
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px(heightDp)))
                .setVisible(WindowInsetsCompat.Type.ime(), heightDp > 0).build()
            val decor = compose.activity.window.decorView
            ViewCompat.setOnApplyWindowInsetsListener(decor) { view, _ -> ViewCompat.onApplyWindowInsets(view, all) }
            decor.requestApplyInsets()
        }
        app.frames(5)
    }

    @Test fun aMemoryIsWrittenChangedRemovedAndPutBack() {
        open(1)
        app.waitFor("Add memory") { app.exists("atlas-memory-add") }
        assertFalse("looking makes no database", database().exists())
        assertTrue("48 dp", app.node("atlas-memory-add").fetchSemanticsNode().size.height >=
            48 * compose.activity.resources.displayMetrics.density)
        write(SUNSET)
        // Another photo has its own, and the first keeps it.
        closeViewer()
        open(2)
        app.waitFor("nothing on another photo") { app.exists("atlas-memory-add") }
        closeViewer()
        open(1)
        awaitMemory(SUNSET)
        write(PANCAKES)
        assertEquals("changed, not added", listOf(PANCAKES), stored())
        // Emptied and left: it is gone, and one tap brings the same one back.
        type("")
        app.back()
        app.waitFor("Memory removed") { app.exists(hasText("Memory removed")) }
        awaitMemory(null)
        assertEquals(emptyList<String>(), stored())
        app.tap("atlas-memory-undo")
        awaitMemory(PANCAKES)
        assertEquals(listOf(PANCAKES), stored())
    }

    /** Looking at a memory, or opening the empty field and leaving it, changes nothing and says nothing. */
    @Test fun leavingWithoutTypingChangesNothing() {
        open(1)
        app.tap("atlas-memory-add")
        app.waitFor("the field") { app.exists("atlas-memory-field") }
        assertTrue(app.exists(hasText("What do you remember?")))
        app.back()
        awaitMemory(null)
        app.frames(20)
        assertTrue("the photo stays open", app.exists("atlas-viewer"))
        assertFalse(database().exists())
        assertFalse("no message", app.exists("atlas-selection-result"))
    }

    /** What is typed outlives a turned phone, and is stored when Atlas is left, before anything confirms it. */
    @Test fun theTypedTextStaysWhenThePhoneIsTurnedOrAtlasIsLeft() {
        open(1)
        type(SUNSET)
        app.recreate()
        app.waitFor("the field again") { app.exists("atlas-memory-field") }
        app.node("atlas-memory-field").assertTextEquals(SUNSET).assertIsFocused()
        app.leaveAndReturn { waitUntilStored(SUNSET) }
        app.waitFor("the field is still there") { app.exists("atlas-memory-field") }
        app.node("atlas-memory-field").performTextReplacement(PANCAKES)
        app.back()
        awaitMemory(PANCAKES)
        app.waitFor("one memory") { stored() == listOf(PANCAKES) }
    }

    private fun waitUntilStored(text: String) {
        val until = System.nanoTime() + 10_000_000_000L
        while (text !in stored()) {
            check(System.nanoTime() < until) { "not stored when Atlas was left: ${stored()}" }
            Thread.sleep(10)
        }
    }

    /** An emptied field may be the start of another sentence: a call in between removes nothing. */
    @Test fun aCallWhileTheFieldIsEmptyRemovesNothing() {
        open(1)
        write(SUNSET)
        type("")
        app.leaveAndReturn { Thread.sleep(200) }
        app.waitFor("the field is still there") { app.exists("atlas-memory-field") }
        assertEquals(listOf(SUNSET), stored())
    }

    /** The library is read again while typing, as when a photo arrives: the words and the field stay. */
    @Test fun aNewPhotoWhileTypingLeavesTheFieldOpen() {
        open(1)
        type(SUNSET)
        library.add(FakePicture("IMG_new.png", "Pictures/ATLAS-Harbour/", 1_790_000_100_000L))
        app.frames(200)
        app.node("atlas-memory-field").assertTextEquals(SUNSET).assertIsFocused()
        app.back()
        awaitMemory(SUNSET)
    }

    /** Closing the keyboard, a touch on the photo, and the grab bar are each the end of typing. */
    @Test fun everyWayOutKeepsTheText() {
        open(1)
        keyboard(300)
        type(SUNSET)
        keyboard(0)
        awaitMemory(SUNSET)
        keyboard(300)
        type(PANCAKES)
        compose.onAllNodes(hasTestTag("atlas-viewer")).onFirst()
            .performTouchInput { click(Offset(width / 2f, height * .15f)) }
        awaitMemory(PANCAKES)
        type(LONG)
        app.tap("atlas-viewer-sheet-handle")
        app.waitFor("the whole photo") { !app.exists("atlas-viewer-details") }
        app.waitFor("it is stored") { stored() == listOf(LONG) }
    }

    /** With the keyboard open the top of the photo and the typed line are both in sight. */
    @Test fun thePhotoAndTheTypedLineStayAboveTheKeyboard() {
        open(1)
        type(SUNSET)
        keyboard(340)
        val density = compose.activity.resources.displayMetrics.density
        val window = compose.activity.window.decorView.height
        val field = app.node("atlas-memory-field").fetchSemanticsNode().boundsInWindow
        assertTrue("the field ends at the keyboard: $field of $window", field.bottom <= window - 340 * density + 1)
        assertTrue("room for a few lines: $field", field.height >= 90 * density)
        assertTrue("the photo keeps its place above: $field", field.top >= 200 * density)
        app.frame("note-1-typing-keyboard")
    }

    @Test fun aLongMemoryShowsSixLinesAndMore() {
        open(1)
        write(LONG)
        val short = app.node("atlas-memory-text").fetchSemanticsNode().size.height
        app.frame("note-1-long")
        app.tap("atlas-memory-more")
        app.waitFor("all of it") { app.node("atlas-memory-text").fetchSemanticsNode().size.height > short }
        assertFalse(app.exists("atlas-memory-more"))
    }

    /** #2592: Details keeps its rows from photo to photo, but what was opened on one photo is not open on the next. */
    @Test fun aMemoryOpenedInFullIsNotOpenOnTheNextPhoto() {
        // The same words on both: only the photo tells them apart.
        open(2)
        write(LONG)
        closeViewer()
        open(1)
        write(LONG)
        app.tap("atlas-memory-more")
        app.waitFor("all of it") { !app.exists("atlas-memory-more") }
        app.node("atlas-viewer").performTouchInput {
            swipe(Offset(width * .9f, height * .2f), Offset(width * .1f, height * .2f), 200)
        }
        app.waitFor("the next photo's memory, in six lines") { app.exists("atlas-memory-more") }
    }

    @Test fun wordsFindTheMemoryUnderItsOwnHeading() {
        open(1)
        write(SUNSET)
        closeViewer()
        open(3)
        write(PANCAKES)
        closeViewer()
        // No photo has the word: the memory takes the place of "No results".
        search("Lighthouse")
        app.waitFor("the memory") { app.exists("atlas-memory-result") }
        assertTrue(app.exists("atlas-memory-heading"))
        assertFalse(app.exists(hasText("No results", substring = true)))
        assertEquals(1, compose.onAllNodes(hasTestTag("atlas-memory-result")).fetchSemanticsNodes().size)
        app.tap("atlas-memory-result")
        app.waitFor("its photo") { app.exists("atlas-viewer-details") }
        awaitMemory(SUNSET)
        app.back()
        app.waitFor("the search again") { !app.exists("atlas-viewer") && app.exists("atlas-memory-result") }
        // "hills" is a folder with photos and a word of a memory: both show.
        app.node("atlas-search-field").performTextReplacement("hills")
        app.waitFor("both") { app.photos().isNotEmpty() && app.exists("atlas-memory-result") }
        app.node("atlas-search-field").performTextReplacement("nothing of this")
        app.waitFor("neither") { !app.exists("atlas-memory-result") && app.exists(hasText("No results", substring = true)) }
    }

    /** A hidden photo keeps its memory, but Search does not tell of it; Unhide brings it back. */
    @Test fun aHiddenPhotosMemoryIsNotFound() {
        open(1)
        write(SUNSET)
        app.node("atlas-viewer-more").performScrollTo()
        app.tap("atlas-viewer-more")
        app.waitFor("Hide") { app.exists("atlas-viewer-hide") }
        app.node("atlas-viewer-hide").performScrollTo()
        app.tap("atlas-viewer-hide")
        app.waitFor("hidden") { app.exists("atlas-hidden-result") }
        closeViewer()
        search("Lighthouse")
        app.waitFor("nothing") { app.exists(hasText("No results", substring = true)) }
        app.frames(60)
        assertFalse(app.exists("atlas-memory-result"))
        assertEquals("the memory waits", listOf(SUNSET), stored())
    }

    /** Deleted by another app and put back: the memory waits, and is on the photo again. */
    @Test fun aDeletedPhotoGetsItsMemoryBack() {
        open(1)
        write(SUNSET)
        closeViewer()
        library.trash(1)
        app.waitFor("eight photos") { app.photos().size == 8 }
        search("Lighthouse")
        app.waitFor("nothing") { app.exists(hasText("No results", substring = true)) }
        assertEquals(listOf(SUNSET), stored())
        library.trash(1, trashed = false)
        app.waitFor("the memory") { app.exists("atlas-memory-result") }
        app.tap("atlas-memory-result")
        awaitMemory(SUNSET)
    }

    /** The store says when a photo is unknown; the person then chooses it from Search. */
    @Test fun anUnknownPhotoIsChosenByThePerson() {
        open(4)
        write(SUNSET)
        closeViewer()
        // Another picture was saved under its name: the store does not take that for the same photo.
        library.change(4) { null }
        library.add(FakePicture("IMG_2414_3.png", "Pictures/ATLAS-Harbour/", 1_600_000_000_000L, COLORS[1]))
        search("Lighthouse")
        app.waitFor("the memory without its photo") { app.exists("atlas-memory-unknown") }
        assertTrue(app.exists(hasText("Atlas can no longer tell which photo this belongs to")))
        app.frame("note-1-unknown")
        app.tap("atlas-memory-choose-photo")
        app.waitFor("the photos to choose from") { app.exists("atlas-face-reference-0") }
        app.frame("note-1-choose")
        assertTrue("the likely one comes first", app.exists(hasTestTag("atlas-face-reference-0") and
            hasContentDescription("Choose IMG_2414_3.png")))
        app.tap("atlas-face-reference-0")
        app.waitFor("it has a photo") { app.exists("atlas-memory-result") }
        app.tap("atlas-memory-result")
        awaitMemory(SUNSET)
    }

    /** Three memories and photos for one word: two show above the photos, the rest on asking. */
    @Test fun manyMemoriesLeaveRoomForThePhotos() {
        for (id in 1L..3L) {
            open(id)
            write("Harbour day $id")
            closeViewer()
        }
        search("harbour")
        app.waitFor("both") { app.photos().isNotEmpty() && results() == 2 }
        app.tap("atlas-memory-show-all")
        app.waitFor("all three") { results() == 3 && app.photos().isEmpty() }
        app.tap("atlas-memory-show-photos")
        app.waitFor("both again") { app.photos().isNotEmpty() && results() == 2 }
        // A chip counts for the memories too: none of these is a video.
        compose.onNode(hasText("Videos")).performClick()
        app.waitFor("no memory of a video") { results() == 0 }
    }

    private fun results() = compose.onAllNodes(hasTestTag("atlas-memory-result")).fetchSemanticsNodes().size

    /** A disk that is full, or any other refusal: the reason is in the log, and the words are back in the field. */
    @Test fun aMemoryThatCannotBeSavedIsNotLost() {
        open(1)
        app.waitFor("Add memory") { app.exists("atlas-memory-add") }
        // Something else has the store's name.
        assertTrue(database().mkdirs())
        type(SUNSET)
        app.back()
        app.waitFor("Memory not saved") { app.exists(hasText("Memory not saved")) }
        app.waitFor("the words are back") { app.exists("atlas-memory-field") }
        app.node("atlas-memory-field").assertTextEquals(SUNSET)
        assertTrue(ShadowLog.getLogsForTag(PhotoNoteStore.LOG_TAG).any { it.throwable != null })
        assertTrue(database().delete())
        app.back()
        awaitMemory(SUNSET)
        app.waitFor("it is stored") { stored() == listOf(SUNSET) }
    }

    /** On its side the sheet stands beside the photo: the field keeps the room above the keyboard. */
    @Test fun onItsSideTheTypedLineIsAboveTheKeyboard() {
        open(1)
        type(SUNSET)
        app.recreate { RuntimeEnvironment.setQualifiers("+land") }
        app.waitFor("the field again") { app.exists("atlas-memory-field") }
        keyboard(200)
        val density = compose.activity.resources.displayMetrics.density
        val field = app.node("atlas-memory-field").fetchSemanticsNode().boundsInWindow
        assertTrue("$field", field.height >= 48 * density &&
            field.bottom <= compose.activity.window.decorView.height - 200 * density + 1)
        app.frame("note-1-typing-landscape")
    }

    @Test fun frames() {
        open(1)
        app.waitFor("Add memory") { app.exists("atlas-memory-add") }
        app.framesInEveryLook("note-1-none") { app.waitFor("Add memory") { app.exists("atlas-memory-add") } }
        write(SUNSET)
        app.framesInEveryLook("note-1-short") { awaitMemory(SUNSET) }
        closeViewer()
        search("Lighthouse")
        app.waitFor("the memory") { app.exists("atlas-memory-result") }
        app.framesInEveryLook("note-1-search") { app.waitFor("the memory") { app.exists("atlas-memory-result") } }
        app.node("atlas-search-field").performTextReplacement("hills")
        app.waitFor("both") { app.photos().isNotEmpty() && app.exists("atlas-memory-result") }
        app.frame("note-1-search-both")
    }

    private companion object {
        val COLORS = listOf(0xFF2F7F86.toInt(), 0xFFB4553A.toInt(), 0xFF6B7F3A.toInt(), 0xFF3C4E8A.toInt())
        const val SUNSET = "Lighthouse walk with Noor, over the hills. We missed the last ferry and slept in the harbour office."
        const val PANCAKES = "Pancakes on the beach after the storm"
        val LONG = List(14) { "Line ${it + 1} of the long story about the summer at the lake." }.joinToString(" ")
        val SECRETS = listOf("Lighthouse walk", "Pancakes on the beach", "long story about")
    }
}
