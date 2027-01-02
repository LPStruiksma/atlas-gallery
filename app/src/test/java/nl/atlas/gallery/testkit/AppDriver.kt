package nl.atlas.gallery.testkit

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.MainActivity
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowLog

/**
 * Hands and eyes for the real MainActivity in a JVM test (with [FakeMediaLibrary]): what is on
 * screen, the photos of the grid that shows, touches, turning the phone, and frames.
 * A wait that runs out prints the whole screen.
 */
@OptIn(ExperimentalRoborazziApi::class)
internal class AppDriver(private val compose: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>) {
    fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until)
                throw AssertionError("not reached in $millis ms: $what; on screen:\n${screen()}\n${appLog()}")
            frames(1)
        }
    }

    fun screen(): String = compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE)
    fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    fun exists(tag: String) = exists(hasTestTag(tag))
    fun node(tag: String): SemanticsNodeInteraction = compose.onNodeWithTag(tag)

    /** Collections is open: to the end of the page, where the nav pill covers no row, then its row Trash. */
    fun openTrashFromCollections() {
        node("atlas-collections-list").performScrollToNode(hasTestTag("atlas-albums-hidden-row"))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 3_000f) }
        node("atlas-collections-trash-row").performClick()
    }

    /** Taps once it is there and active: the pill is grey while a batch still checks what Android changed. */
    fun tap(tag: String) {
        waitFor("$tag, active") { exists(hasTestTag(tag) and isEnabled()) }
        node(tag).performClick()
    }

    /** The ids of the photos that the grid on screen has laid out, in reading order; the last may lie below the window. */
    fun photos(): List<Long> = tiles().map { it.first }
    /** Where each photo of the grid is on screen, by its id. */
    fun places(): Map<Long, Offset> = compose.onAllNodes(PHOTO, useUnmergedTree = true).fetchSemanticsNodes()
        .associate { node -> idOf(node.config[SemanticsProperties.TestTag])!! to node.boundsInRoot.topLeft }
    /** Those with the check mark. */
    fun chosen(): Set<Long> = tiles().filter { it.second }.mapTo(HashSet()) { it.first }

    private fun tiles(): List<Pair<Long, Boolean>> = compose.onAllNodes(PHOTO, useUnmergedTree = true).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { node -> idOf(node.config[SemanticsProperties.TestTag])!! to isSelected(node) }

    /**
     * Waits for exactly these photos, and until they stand still: a row that appears above the grid
     * a moment later moves the photos, and a press on a photo that moves is not a long press.
     */
    fun awaitPhotos(what: String, ids: List<Long>) = waitForStill("$what: $ids", PHOTO) { photos() == ids }
    /** The same for a page with its own tiles: until its [grid] is there and stands still. */
    fun awaitStill(grid: String) = waitForStill(grid, hasTestTag(grid)) { true }

    private fun waitForStill(what: String, places: SemanticsMatcher, reached: () -> Boolean) {
        var still = 0
        var last: List<Any> = emptyList()
        waitFor(what) {
            val now = compose.onAllNodes(places, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
            still = if (now == last && now.isNotEmpty()) still + 1 else 0
            last = now
            still >= 10 && reached()
        }
    }

    /** For result pages with their own tiles: the numbers behind [prefix], and whether each has the check mark. */
    fun tiles(prefix: String): Map<Int, Boolean> = compose.onAllNodes(SemanticsMatcher("tiles $prefix") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith(prefix) }, useUnmergedTree = true)
        .fetchSemanticsNodes().mapNotNull { node ->
            node.config[SemanticsProperties.TestTag].removePrefix(prefix).toIntOrNull()?.let { it to isSelected(node) }
        }.toMap()

    fun chosen(prefix: String): Set<Int> = tiles(prefix).filterValues { it }.keys

    /**
     * What each of those tiles says, by its number, in one look at the screen: a tile that is looked up
     * again by its number may have left in the meantime.
     */
    fun spoken(prefix: String): Map<Int, String> = compose.onAllNodes(SemanticsMatcher("tiles $prefix") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith(prefix) })
        .fetchSemanticsNodes().mapNotNull { node ->
            node.config[SemanticsProperties.TestTag].removePrefix(prefix).toIntOrNull()
                ?.let { it to node.config[SemanticsProperties.ContentDescription].first() }
        }.toMap()

    private fun isSelected(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Selected) == true

    fun photo(id: Long): SemanticsNodeInteraction = compose.onNode(SemanticsMatcher("photo $id") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.let(::idOf) == id }, useUnmergedTree = true)

    fun tapPhoto(id: Long) { photo(id).performClick() }
    fun holdPhoto(id: Long) = hold(photo(id))
    fun hold(tile: SemanticsNodeInteraction) { tile.performTouchInput { longClick() } }

    /** One finger: holds the first tile, moves over the others and lets go on the last. */
    fun dragOver(grid: String, tiles: List<SemanticsNodeInteraction>) {
        val at = tiles.map { it.fetchSemanticsNode().boundsInRoot.center }
        val origin = node(grid).fetchSemanticsNode().boundsInRoot.topLeft
        node(grid).performTouchInput {
            down(at.first() - origin)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveBy(Offset(1f, 1f))
            at.drop(1).forEach { moveTo(it - origin, delayMillis = 60L) }
            up()
        }
    }

    fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** The user leaves the app, does [meanwhile] in Settings, and comes back. */
    fun leaveAndReturn(meanwhile: () -> Unit) {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        meanwhile()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    /** Android makes the page anew, as for a rotation; [change] is what the phone looks like after it. */
    fun recreate(change: () -> Unit = {}) {
        carried = dialog()
        change()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
    }

    /** From Collections to [category], whose page has [landed] on it. */
    fun openCollection(category: String, landed: String) {
        tap("atlas-nav-albums")
        waitFor("Collections") { exists("atlas-collections-landing") }
        val card = hasTestTag("atlas-collections-category-$category")
        // Cards that come in later push this one down, even out of the list that is laid out, and it may
        // lie under the floating bar: bring it above the bar and tap until its page is there.
        waitFor(category) {
            if (!exists(landed)) {
                val list = node("atlas-collections-list").performScrollToNode(card)
                val place = compose.onAllNodes(card).fetchSemanticsNodes().singleOrNull() ?: return@waitFor false
                val under = place.positionInRoot.y + place.size.height -
                    node("atlas-nav-albums").fetchSemanticsNode().positionInRoot.y
                if (under > 0) list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, under) }
                compose.waitForIdle()
                if (!exists(card)) return@waitFor false
                // A touch waits for idle first, and cards that come in just then push this one out of the list.
                try { compose.onNode(card).performClick() } catch (gone: AssertionError) {
                    if (exists(card)) throw gone
                    return@waitFor false
                }
            }
            exists(landed)
        }
    }

    /** What the one selection bar says, such as "2 selected"; null while nothing is being selected. */
    fun selectionTitle(): String? = compose.onAllNodes(hasTestTag("atlas-selection-count")).fetchSemanticsNodes()
        .also { check(it.size <= 1) { "${it.size} selection bars" } }
        .singleOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString("") { it.text }

    /** Waits for the selection bar with [title] and the action pill; for null, that both are gone. */
    fun awaitSelection(title: String?) = waitFor("selection bar: $title") {
        selectionTitle() == title && exists("atlas-selection-pill") == (title != null)
    }

    /** What Android was asked to share, from the pill's Share. */
    fun sharedFromPill(): List<Uri> {
        tap("atlas-selection-share")
        val app = shadowOf(RuntimeEnvironment.getApplication())
        var chooser: Intent? = null
        waitFor("Android's share sheet") { chooser = app.nextStartedActivity ?: chooser; chooser != null }
        val send = checkNotNull(chooser!!.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)) { "$chooser" }
        return if (send.action == Intent.ACTION_SEND) listOf(send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!)
            else send.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    }

    private var answered: ShadowActivity.IntentSenderRequest? = null
    /** Opened before the phone was turned: Android answers the new activity. */
    private var carried: ShadowActivity.IntentSenderRequest? = null
    private fun dialog() = (shadowOf(compose.activity).lastIntentSenderRequest ?: carried)?.takeIf { it !== answered }

    /** Android's own dialog closes with [result], once the app has opened one that is not answered yet. */
    fun answerDialog(result: Int) {
        waitFor("a dialog of Android") { dialog() != null }
        compose.runOnUiThread {
            val asked = checkNotNull(dialog())
            answered = asked
            shadowOf(compose.activity).callOnActivityResult(asked.requestCode, result, null)
        }
        compose.waitForIdle()
    }

    /** The page as a frame for the reviewer: `<name>.png` in the evidence folder. */
    fun frame(name: String) {
        frames(3)
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        compose.onAllNodes(isRoot()).onFirst()
            .captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("${file.name} written", file.length() > 0)
    }

    /** The looks a reviewer asks for. */
    enum class Look(val label: String, private val night: String, private val font: Float) {
        LIGHT("light", "+notnight", 1f), DARK("dark", "+night", 1f), FONT200("font200", "+notnight", 2f);

        fun apply() {
            RuntimeEnvironment.setQualifiers(night)
            RuntimeEnvironment.setFontScale(font)
        }
    }

    /** This page in every [Look]; the app keeps its state in between, and [ready] says it is back. */
    fun framesInEveryLook(name: String, ready: () -> Unit) {
        for (look in Look.entries) {
            if (look != Look.LIGHT) {
                recreate(look::apply)
                ready()
            }
            frame("$name-${look.label}")
        }
        recreate(Look.LIGHT::apply)
        ready()
    }

    private companion object {
        val TAGS = Regex("atlas-(?:grid|timeline)-media-(\\d+)(?:-photo|-video)?")
        fun idOf(tag: String): Long? = TAGS.matchEntire(tag)?.groupValues?.get(1)?.toLong()
        val PHOTO = SemanticsMatcher("photo in a grid") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.let(::idOf) != null
        }
    }
}

/** What the app itself logged in this test, for a failure's message. */
internal fun appLog(): String = ShadowLog.getLogs().filter { it.tag.startsWith("ATLAS") }
    .joinToString("\n", "the app's log:\n") { "${it.tag}: ${it.msg}" + (it.throwable?.let { why -> " $why" } ?: "") }
