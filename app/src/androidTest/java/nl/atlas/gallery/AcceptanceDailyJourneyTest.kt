package nl.atlas.gallery

import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/**
 * J1 (#2133, goal #97): the Atlas daily-use acceptance journey, written down in
 * docs/acceptance/daily-journey.md and run here as ONE test on the real
 * MainActivity (the whole AtlasApp scaffold, not a screen in a harness), at the
 * S24+ size, over synthetic MediaStore media only.
 *
 * It measures; it does not block. Every step is run in order and reported as one
 * JSON line {step, name, pass, reason} in `acceptance-daily-journey.jsonl` (pulled
 * by scripts/ci_ui_evidence.sh), then a last line `journey: atlas-daily passed N/M`.
 * A step the app cannot do yet fails with the exact error it hit; it is never
 * skipped. The test itself only fails when it cannot write its report, so a product
 * gap shows up as a failing step on the journey, not as a red emulator job.
 */
@RunWith(AndroidJUnit4::class)
class AcceptanceDailyJourneyTest {
    private val zone = ZoneId.systemDefault()

    // 160 invented photos, one per day. The first four are dated on today's
    // month/day in earlier years so the On this day story qualifies. Every third
    // photo lives in the "Beach" folder (the place search finds), the rest in "City".
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(LIBRARY) { 120 to 90 },
        folderOf = { step -> if (step % 3 == 0) BEACH else CITY },
        // The story photos carry their date in a camera-style name too: the emulator's
        // media scanner can drop DATE_TAKEN on a PNG without EXIF (as StoriesJourneyTest).
        nameOf = { step, _ ->
            if (step <= 4) "IMG_${onThisDay(step).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)}_10000$step.png"
            else "JOURNEYPIC_$step.png"
        },
        takenOf = { step, now ->
            if (step <= 4) onThisDay(step).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
            else now - step * 86_400_000L
        })
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(compose)

    /** Multiples of four years keep a Feb 29 run on a real leap day. */
    private fun onThisDay(step: Int): LocalDate = LocalDate.now(zone).minusYears(4L * step)

    private class Outcome(val step: Int, val name: String, val pass: Boolean, val reason: String)

    private val outcomes = mutableListOf<Outcome>()
    private val shots = mutableSetOf<String>()

    @Test fun atlasDailyJourney() {
        var gridMark: Long? = null // first visible tile after Back from the viewer (step 6)

        step(1, "Open the app to the photo grid") {
            compose.awaitThat("the Photos grid with a photo tile", 90_000L) {
                compose.exists(gridMatcher) && tiles().isNotEmpty()
            }
            compose.awaitWindowSettled()
            shot("acceptance-daily-grid")
        }
        step(2, "Scroll a large synthetic library") {
            val before = firstTile()
            repeat(6) {
                compose.onAllNodes(gridMatcher).onFirst().performTouchInput { swipeUp() }
                compose.waitForIdle()
            }
            compose.awaitThat("tiles after scrolling") { tiles().size >= 6 }
            check(firstTile() != before) {
                "the grid still starts at tile $before after six upward swipes over $LIBRARY photos"
            }
        }
        var opened = -1
        step(3, "Open a photo and swipe to the next") {
            val tile = tiles().first()
            compose.tap(tileMatcher(tile))
            compose.awaitThat("the viewer counter", 20_000L) { compose.exists(counter) }
            compose.awaitWindowSettled()
            opened = viewerIndex()
            compose.onNodeWithTag("atlas-main-pager").performTouchInput { swipeLeft() }
            compose.awaitThat("the viewer to move to the next photo", 10_000L) {
                viewerIndex() == opened + 1
            }
        }
        step(4, "Pinch to zoom the photo") {
            // The zoom pose is a test-only probe the real app does not publish, so the
            // observable is the viewer's own rule: a zoomed photo pans instead of paging.
            val before = viewerIndex()
            compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                pinch(center - Offset(40f, 0f), center - Offset(240f, 0f),
                    center + Offset(40f, 0f), center + Offset(240f, 0f), 400L)
            }
            compose.waitForIdle()
            compose.onNodeWithTag("atlas-main-pager").performTouchInput {
                swipeLeft(startX = right * .8f, endX = right * .6f, durationMillis = 200)
            }
            compose.waitForIdle()
            check(viewerIndex() == before) {
                "after a pinch out a short swipe still paged from photo ${before + 1} to " +
                    "${viewerIndex() + 1}: the photo did not zoom"
            }
        }
        step(5, "Share the photo") {
            compose.tap(hasTestTag("atlas-share-media"))
            val own = compose.activity.packageName
            val automation = interactiveUiAutomation()
            compose.awaitThat("the share sheet (a window of another app) or ATLAS's share sheet", 20_000L) {
                val roots = runCatching { automation.windows.mapNotNull { it.root } }
                    .getOrDefault(emptyList())
                roots.any { it.packageName?.toString() != own } ||
                    compose.exists(hasTestTag("atlas-share-location-sheet"))
            }
            automation.executeShellCommand("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS").close()
            compose.awaitThat("the viewer back after the share sheet", 20_000L) {
                compose.exists(counter)
            }
            if (compose.exists(hasTestTag("atlas-share-location-sheet"))) {
                compose.tap(hasTestTag("atlas-share-location-cancel"))
            }
        }
        step(6, "Back from the viewer lands on the grid") {
            back()
            compose.awaitThat("the grid with tiles after Back", 20_000L) {
                compose.exists(gridMatcher) && tiles().size >= 6
            }
            gridMark = firstTile()
        }
        step(7, "Open Collections and a story") {
            compose.tap(hasTestTag("atlas-nav-albums")) {
                compose.exists(hasTestTag("atlas-collections-landing"))
            }
            compose.tap(hasTestTag("atlas-header-more"))
            compose.awaitThat("the Stories menu entry") {
                compose.exists(hasTestTag("atlas-albums-menu-stories"))
            }
            compose.tap(hasTestTag("atlas-albums-menu-stories"))
            compose.awaitThat("the story grid", 60_000L) { compose.exists(hasTestTag("atlas-stories-grid")) }
            compose.tap(hasTestTag("atlas-story-on_this_day"))
            compose.awaitThat("the story player", 30_000L) { compose.exists(hasTestTag("atlas-story-player")) }
        }
        step(8, "Play the story and close it") {
            compose.awaitThat("a moment of the story playing") {
                compose.exists(hasContentDescription("Moment ", substring = true))
            }
            compose.tap(hasTestTag("atlas-story-next"))
            compose.awaitThat("the story to reach another moment", 10_000L) {
                compose.exists(hasContentDescription("Moment 2 of", substring = true))
            }
            compose.tap(hasTestTag("atlas-story-close"))
            compose.awaitThat("the story player to close", 15_000L) {
                !compose.exists(hasTestTag("atlas-story-player"))
            }
            compose.awaitWindowSettled()
            shot("acceptance-daily-story-close")
        }
        step(9, "Search by a place") {
            // The place is the album folder name the photos sit in.
            val beachIds = ids("%$BEACH%")
            check(beachIds.isNotEmpty()) { "the fixture library has no $BEACH photos" }
            compose.tap(hasTestTag("atlas-nav-search"))
            compose.typeText(hasTestTag("atlas-search-field"), "Beach", KeyboardAfter.Hidden)
            compose.awaitThat("search results that are all from the $BEACH folder", 30_000L) {
                val seen = tiles()
                seen.isNotEmpty() && seen.all { it in beachIds }
            }
        }
        step(10, "Return to the grid at the same position") {
            compose.tap(hasTestTag("atlas-nav-photos"))
            compose.awaitThat("the Photos grid again", 20_000L) {
                compose.exists(gridMatcher) && tiles().isNotEmpty()
            }
            compose.awaitWindowSettled()
            val mark = gridMark
            check(mark != null) { "step 6 never recorded the grid position" }
            check(firstTile() == mark) {
                "the grid starts at tile ${firstTile()} but started at $mark before the " +
                    "Collections and Search visits"
            }
        }

        report()
    }

    // ---- the step runner and the report ----

    private fun step(number: Int, name: String, body: () -> Unit) {
        val outcome = try {
            body()
            Outcome(number, name, true, "")
        } catch (e: Throwable) {
            // The full raw error: nothing is shortened or swapped for a label.
            Outcome(number, name, false, "${e.javaClass.name}: ${e.message}")
        }
        Log.i(TAG, "step ${outcome.step} ${if (outcome.pass) "PASS" else "FAIL"} ${outcome.name} ${outcome.reason}")
        outcomes += outcome
    }

    private fun report() {
        // Whatever the failures were, the two renders still exist.
        shot("acceptance-daily-grid")
        shot("acceptance-daily-story-close")
        val passed = outcomes.count { it.pass }
        val lines = outcomes.map {
            JSONObject().put("step", it.step).put("name", it.name).put("pass", it.pass)
                .put("reason", it.reason).toString()
        } + "journey: atlas-daily passed $passed/${outcomes.size}"
        writeUiEvidenceFile("acceptance-daily-journey.jsonl",
            (lines.joinToString("\n") + "\n").toByteArray())
        lines.forEach { Log.i(TAG, it) }
    }

    /** Saves a render once; a later call for the same name only fills it if no earlier step did. */
    private fun shot(name: String) {
        if (name in shots) return
        runCatching { saveUiEvidence("$name.png") }
            .onSuccess { shots += name }
            .onFailure { Log.w(TAG, "render $name failed: $it") }
    }

    // ---- reading the screen ----

    private val gridMatcher = hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-ratio-gallery") or
        hasTestTag("atlas-feature-grid")

    private val counter = hasTestTag("atlas-photo-counter")

    private fun tileMatcher(id: Long) = SemanticsMatcher("tile $id") { node ->
        tileId(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) == id
    }

    private fun tileId(tag: String): Long? = when {
        tag.startsWith("atlas-timeline-media-") -> tag.removePrefix("atlas-timeline-media-").toLongOrNull()
        tag.startsWith("atlas-grid-media-") -> tag.removePrefix("atlas-grid-media-").substringBefore('-').toLongOrNull()
        else -> null
    }

    /** Visible tile ids in reading order. */
    private fun tiles(): List<Long> = compose.onAllNodes(SemanticsMatcher("a media tile") {
        tileId(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) != null
    }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .sortedWith(compareBy({ it.boundsInRoot.top.toInt() / 8 }, { it.boundsInRoot.left }))
        .mapNotNull { tileId(it.config[SemanticsProperties.TestTag]) }.distinct()

    private fun firstTile(): Long? = tiles().firstOrNull()

    private fun viewerIndex(): Int = compose.onNodeWithTag("atlas-photo-counter")
        .fetchSemanticsNode().config[SemanticsProperties.Text]
        .joinToString("") { it.text }.substringBefore(" of ").trim().toInt() - 1

    /** MediaStore ids of the fixtures whose folder matches [pathLike]. */
    private fun ids(pathLike: String): Set<Long> {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val out = mutableSetOf<Long>()
        resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf(pathLike, "JOURNEYPIC_%"), null)?.use { c ->
            while (c.moveToNext()) out += c.getLong(0)
        }
        return out
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private companion object {
        const val TAG = "ATLAS_JOURNEY"
        const val LIBRARY = 160
        const val BEACH = "ATLAS-Journey-Beach"
        const val CITY = "ATLAS-Journey-City"
    }
}
