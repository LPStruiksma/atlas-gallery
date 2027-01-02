package nl.atlas.gallery

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import java.io.ByteArrayOutputStream
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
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

/** DNA-B1 (#1198) in the real MainActivity: one review, one of Android's questions per 200 files, and what Trash says. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class ClearDuplicatesInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private fun png(color: Int): ByteArray = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            .compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()
    private fun copies(name: String, count: Int, bytes: ByteArray, hearts: IntRange = IntRange.EMPTY) = List(count) {
        FakePicture("$name$it.png", "Pictures/ATLAS-Copies/", 1_760_000_000_000L + it * 60_000L,
            sizeBytes = bytes.size.toLong(), favourite = it in hearts, file = { bytes })
    }

    // 1 to 205: one photo. 206 to 209: another, of which 208 and 209 are favourites. 210 has no copy.
    private val red = png(Color.RED)
    private val blue = ByteArray(red.size + 9).also { png(Color.BLUE).copyInto(it, endIndex = minOf(red.size, png(Color.BLUE).size)) }
    private val library = FakeMediaLibrary(copies("red", 205, red) + copies("blue", 4, blue, hearts = 2..3) +
        FakePicture("alone.png", "Pictures/ATLAS-Copies/", 1_750_000_000_000L, sizeBytes = 900_000L))
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    private fun press(tag: String) = app.node(tag).performSemanticsAction(SemanticsActions.OnClick)
    private fun title() = compose.onAllNodes(hasTestTag("atlas-header-title")).fetchSemanticsNodes()
        .singleOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
    private fun awaitTitle(title: String) = app.waitFor(title) { title() == title && app.exists("photo-dna-clear-done") }
    private fun says(text: String) = app.exists(hasText(text, substring = true))
    private val trashQuestions get() = library.requests.filter { it.method == "create_trash_request" }.map { it.ids }

    private fun openReview() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.tap("atlas-nav-albums")
        app.waitFor("Collections") { app.exists("atlas-collections-list") }
        app.node("atlas-collections-list").performScrollToNode(hasTestTag("atlas-collections-clean-up"))
        press("atlas-collections-clean-up")
        app.waitFor("Clean up") { app.exists("atlas-clean-up") }
        app.waitFor("the copies") {
            if (app.exists("atlas-clean-up-start")) press("atlas-clean-up-start")
            app.node("atlas-clean-up-list").performScrollToNode(hasTestTag("atlas-clean-up-exact"))
            says(" extra copies, up to ")
        }
        press("atlas-clean-up-exact")
        app.waitFor("Exact copies") { app.exists(hasTestTag("photo-dna-clear-all") and isEnabled()) }
        assertTrue(app.exists("atlas-nav-albums"))
        press("photo-dna-clear-all")
        app.waitFor("the review") { app.exists(hasTestTag("photo-dna-clear-move") and isEnabled()) }
        assertFalse("its own two buttons take the place of the bar", app.exists("atlas-nav-albums"))
    }
    private fun move() = press("photo-dna-clear-move")
    private fun allow() { library.allow(); app.answerDialog(Activity.RESULT_OK) }

    @Test fun twoQuestionsMoveEveryCopyAndOneOfEachStays() {
        openReview()
        assertTrue(says("206 files go to Trash"))
        assertTrue(says("Keeps one of each, and 1 protected copy."))
        app.frame("dna-b1-app-review")
        assertTrue("looking asks nothing", trashQuestions.isEmpty())
        move()
        app.waitFor("the first question") { trashQuestions.size == 1 }
        allow()
        app.waitFor("the second question") { trashQuestions.size == 2 }
        app.frame("dna-b1-app-between")
        allow()
        awaitTitle("206 files in Trash")
        app.frame("dna-b1-app-complete")
        assertEquals(listOf(200, 6), trashQuestions.map { it.size })
        assertEquals(trashQuestions.flatten().toSet(), library.trashed.toSet())
        val left = library.files.values.map { it.name }
        assertEquals("$left", 4, left.size)
        assertEquals(1, left.count { it.startsWith("red") })
        assertTrue("both favourites stay: $left", "blue2.png" in left && "blue3.png" in left && "alone.png" in left)
        press("photo-dna-clear-done")
        app.waitFor("Exact copies of what is left") { !app.exists("photo-dna-clear") && app.exists("atlas-nav-albums") }
        app.back()
        app.waitFor("Clean up") { app.exists("atlas-clean-up") }
    }

    @Test fun aNoChangesNothingAndBackIsExactCopies() {
        openReview()
        move()
        app.answerDialog(Activity.RESULT_CANCELED)
        awaitTitle("Nothing moved")
        assertTrue(says("You cancelled when Android asked. All 206 files are still in Pictures."))
        assertTrue(library.trashed.isEmpty() && trashQuestions.size == 1)
        app.back()
        app.waitFor("Exact copies") { app.exists(hasTestTag("photo-dna-clear-all") and isEnabled()) }
        assertEquals("Exact copies", title())
    }

    @Test fun aChangeBetweenTheQuestionsEndsIt() {
        openReview()
        move()
        app.waitFor("the first question") { trashQuestions.size == 1 }
        val waiting = library.files.keys - trashQuestions[0].toSet() - 210L
        val changed = waiting.first { library.files.getValue(it).let { p -> p.name.startsWith("blue") && !p.favourite } }
        library.setFavourite(setOf(changed), true)
        allow()
        awaitTitle("200 of 206 in Trash")
        app.frame("dna-b1-app-changed")
        assertEquals("no second question", 1, trashQuestions.size)
        assertTrue(says("Atlas stopped before Android asked again."))
        assertEquals(200, library.trashed.size)
    }

    /** Android's Yes is not believed: nothing is in Trash. */
    @Test fun aYesThatMovedNothingIsNotASuccess() {
        openReview()
        move()
        app.answerDialog(Activity.RESULT_OK)
        awaitTitle("Nothing moved")
        assertTrue(says("Android left them in Pictures."))
        assertEquals(1, trashQuestions.size)
    }

    @Test fun aTurnedPhoneWhileAndroidAsksEndsIt() {
        openReview()
        move()
        app.waitFor("the first question") { trashQuestions.size == 1 }
        app.recreate()
        allow()
        app.waitFor("the app without what moved") { library.trashed.size == 200 }
        app.frames(20)
        assertEquals("no further question", 1, trashQuestions.size)
        assertFalse("the clear is over", app.exists("photo-dna-clear"))
    }

    /** Text at 200%: the bar floats over the page, and its end is still reached, upright and on its side. */
    @Test fun theEndOfThePageIsReachedWithLargeText() {
        openReview()
        press("photo-dna-clear-cancel")
        for ((name, look) in listOf("tall" to {}, "side" to { RuntimeEnvironment.setQualifiers("+w780dp-h360dp-land") })) {
            app.recreate { AppDriver.Look.FONT200.apply(); look() }
            app.waitFor("Exact copies, $name") { app.exists(hasTestTag("photo-dna-clear-all") and isEnabled()) }
            app.frame("dna-b1-app-200-$name-top")
            val last = hasTestTag("photo-dna-declutter-group")
            app.node("photo-dna-list").performScrollToNode(hasText("4 copies", substring = true))
            repeat(8) { app.node("photo-dna-list").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 5_000f) } }
            app.frame("dna-b1-app-200-$name-end")
            val button = compose.onAllNodes(last).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
            val bar = app.node("atlas-nav-albums").fetchSemanticsNode().boundsInRoot.top
            assertTrue("$name: the last button ends at $button, the bar starts at $bar", button <= bar)
            app.node("photo-dna-list").performScrollToNode(hasTestTag("photo-dna-clear-all"))
            press("photo-dna-clear-all")
            app.waitFor("the review, $name") { app.exists("photo-dna-clear-move") }
            app.frame("dna-b1-app-200-$name-review")
            press("photo-dna-clear-cancel")
        }
    }
}
