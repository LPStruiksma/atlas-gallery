package nl.atlas.gallery

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuretrash.TrashRepository
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.testkit.BackStop
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.backChain
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.keyboardInsetPx
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * SELECT-2 (#1187): results of a search in the whole library select as Photos does, in the real
 * MainActivity over invented photos in MediaStore. What the JVM tests (SearchSelectionJvmTest)
 * cannot show is here: the real keyboard leaves on a long press, Android's share sheet gets exactly
 * the chosen photos, and Android's own consent changes exactly those.
 *
 * The test keyboard is a low one, so that the first row of results stands above it.
 */
abstract class SearchSelectionJourney(dark: Boolean, fontScale: Float, private val look: String) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val target = instrumentation.targetContext
    protected val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain
        .outerRule(KeyboardRule(TestKeyboard.Fixed, fixedHeightPx = 420))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark, fontScale))
        .around(SyntheticHeaderFixtures(sizes = List(HARBOUR + HILLS) { 120 to 90 },
            folderOf = { step -> if (step <= HARBOUR) "ATLAS-$WORD" else "ATLAS-Hills1187" },
            nameOf = { step, taken -> datedPngName(taken, "SELECT_1187_$step") }))
        .around(compose)

    /** Types the album's name for the whole library; its photos, and only those, in the order on screen. */
    protected fun search(keyboard: KeyboardAfter): List<Long> {
        val album = harbour()
        assertEquals("invented photos in MediaStore", HARBOUR, album.size)
        compose.openGlobalSearch()
        compose.typeText(FIELD, WORD, keyboard)
        compose.awaitThat("the photos $album of $WORD and nothing else", WAIT_MS) { results().toSet() == album }
        // A row that still appears above the results moves them, and a moving photo takes no long press.
        compose.awaitScreenStill("the results of $WORD")
        return results().also { assertEquals("the results after the page came to rest", album, it.toSet()) }
    }

    protected fun hold(id: Long) = compose.onNodeWithTag(tile(id)).performTouchInput { longClick() }

    /** The bar's count, the pill, and the check marks on exactly these photos. */
    protected fun awaitChosen(ids: List<Long>) {
        compose.awaitThat("${ids.size} selected, with the pill") {
            compose.exists(hasTestTag("atlas-selection-count") and hasText("${ids.size} selected")) &&
                compose.exists(hasTestTag("atlas-selection-bottom-bar"))
        }
        compose.awaitThat("check marks on $ids") { results(selectedOnly = true) == ids }
    }

    protected fun evidence(state: String) {
        compose.awaitScreenStill("select-1187-$state-$look")
        saveUiEvidence("select-1187-$state-$look.png")
    }

    /** The results on screen in reading order. */
    protected fun results(selectedOnly: Boolean = false): List<Long> = compose.onAllNodes(TILE, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .filter { it.layoutInfo.isPlaced }
        .filter { !selectedOnly || it.config.getOrNull(SemanticsProperties.Selected) == true }
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { idOf(it.config[SemanticsProperties.TestTag])!! }

    /** The invented photos of the album that is searched for. */
    private fun harbour(): Set<Long> = buildSet {
        target.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf("Pictures/ATLAS-$WORD/"), null)?.use { while (it.moveToNext()) add(it.getLong(0)) }
    }

    protected fun uri(id: Long): Uri =
        ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    /** The photos of [ids] that MediaStore itself calls favourites. */
    protected fun favourites(ids: List<Long>): List<Long> = ids.filter { id ->
        target.contentResolver.query(uri(id), arrayOf(MediaStore.MediaColumns.IS_FAVORITE), null, null, null)
            ?.use { it.moveToFirst() && it.getInt(0) == 1 } == true
    }

    /** The photos of [ids] that MediaStore itself calls trashed. */
    protected fun trashed(ids: List<Long>): List<Long> {
        val states = TrashRepository(target).states(ids.map { uri(it).toString() })
        return ids.filter { states[uri(it).toString()] == TrashRowState.TRASHED }
    }

    /** What Share hands to Android's chooser; the chooser itself is answered with "cancelled". */
    protected fun sharedFromPill(): List<Long> {
        var shared: Intent? = null
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER) return null
                shared = intent
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            compose.tap(hasTestTag("atlas-selection-share"))
            compose.awaitThat("Android's share sheet to be asked for", WAIT_MS) { shared != null }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        @Suppress("DEPRECATION")
        val send = requireNotNull(shared!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)) { "$shared" }
        assertEquals(Intent.ACTION_SEND_MULTIPLE, send.action)
        @Suppress("DEPRECATION")
        return send.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty().map(ContentUris::parseId)
    }

    /** Presses Allow in Android's own dialog until MediaStore reports [done]; the press itself waits for nothing. */
    protected fun allowUntil(what: String, done: () -> Boolean) {
        compose.awaitThat("$what after Android's Allow", WAIT_MS) {
            if (done()) return@awaitThat true
            clearSystemAnrDialogs()
            val automation = interactiveUiAutomation()
            (automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow))
                .filter { it.packageName?.toString()?.startsWith("com.android.providers.media") == true }
                .firstNotNullOfOrNull(::allowButton)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            done()
        }
        compose.awaitWindowSettled()
        compose.awaitThat("the selection to end") { !compose.exists(hasTestTag("atlas-selection-bottom-bar")) }
    }

    private fun allowButton(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        val label = node.text?.toString()?.trim().orEmpty()
        if (label.equals("Allow", true) || label.startsWith("Allow ", true)) {
            generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }?.let { return it }
        }
        return (0 until node.childCount).firstNotNullOfOrNull { allowButton(node.getChild(it)) }
    }

    protected companion object {
        const val WORD = "Harbour1187"
        const val HARBOUR = 6
        const val HILLS = 3
        const val WAIT_MS = 60_000L
        val FIELD = hasTestTag("atlas-search-field")
        private val TAG = Regex("atlas-grid-media-(\\d+)-photo")
        private fun idOf(tag: String): Long? = TAG.matchEntire(tag)?.groupValues?.get(1)?.toLong()
        private val TILE = SemanticsMatcher("a result") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.let(::idOf) != null
        }
        fun tile(id: Long) = "atlas-grid-media-$id-photo"
    }
}

/** The whole journey, light theme. */
@RunWith(AndroidJUnit4::class)
class SearchSelectionJourneyTest : SearchSelectionJourney(dark = false, fontScale = 1f, look = "light") {
    @Test fun aResultSelectsWhileTypingAndIsSharedAndBackEndsTheSelectionFirst() {
        val ids = search(KeyboardAfter.Shown)
        compose.assertAboveKeyboard(hasTestTag(tile(ids[1])))
        hold(ids[1])
        awaitChosen(listOf(ids[1]))
        compose.awaitThat("the keyboard to leave") { compose.keyboardInsetPx() == 0 }
        evidence("journey-one")

        compose.tap(hasTestTag(tile(ids[0])))
        compose.tap(hasTestTag(tile(ids[3])))
        val three = listOf(ids[0], ids[1], ids[3])
        awaitChosen(three)
        evidence("journey-three")

        compose.activityRule.scenario.recreate()
        compose.awaitWindowSettled()
        awaitChosen(three)
        assertEquals("shared", three.toSet(), sharedFromPill().toSet())
        compose.awaitWindowSettled()
        awaitChosen(three)

        compose.tap(hasTestTag("atlas-selection-all"))
        awaitChosen(ids)
        evidence("journey-all")

        compose.backChain(
            BackStop("the search with its words", FIELD and hasText(WORD), hasTestTag(tile(ids[0]))),
            BackStop("Pictures", hasTestTag("atlas-timeline-grid")))
    }

    @Test fun favouriteChangesExactlyTheChosenResults() {
        assumeTrue("Android asks per photo from API 30", Build.VERSION.SDK_INT >= 30)
        val ids = search(KeyboardAfter.Hidden)
        val three = chooseThree(ids)
        compose.tap(hasTestTag("atlas-selection-more"))
        compose.waitForNode(hasTestTag("atlas-selection-more-favourite"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasTestTag("atlas-selection-more-favourite"), useUnmergedTree = true)
        allowUntil("three favourites") { favourites(ids).size == three.size }
        assertEquals("favourites", three, favourites(ids))
    }

    @Test fun trashTakesExactlyTheChosenResults() {
        assumeTrue("Android has a trash from API 30", Build.VERSION.SDK_INT >= 30)
        val ids = search(KeyboardAfter.Hidden)
        val three = chooseThree(ids)
        compose.tap(hasTestTag("atlas-selection-trash"))
        allowUntil("three photos in the trash") { trashed(ids).size == three.size }
        assertEquals("in the trash", three, trashed(ids))
    }

    private fun chooseThree(ids: List<Long>): List<Long> {
        hold(ids[0])
        awaitChosen(listOf(ids[0]))
        compose.tap(hasTestTag(tile(ids[2])))
        compose.tap(hasTestTag(tile(ids[4])))
        return listOf(ids[0], ids[2], ids[4]).also(::awaitChosen)
    }
}

/** One result and all results selected, for the frames only. */
abstract class SearchSelectionLook(dark: Boolean, fontScale: Float, look: String) :
    SearchSelectionJourney(dark, fontScale, look) {
    @Test fun oneAndAllSelected() {
        val ids = search(KeyboardAfter.Hidden)
        hold(ids[1])
        awaitChosen(listOf(ids[1]))
        evidence("journey-one")
        compose.tap(hasTestTag("atlas-selection-all"))
        awaitChosen(ids)
        evidence("journey-all")
    }
}

@RunWith(AndroidJUnit4::class)
class SearchSelectionDarkJourneyTest : SearchSelectionLook(dark = true, fontScale = 1f, look = "dark")

@RunWith(AndroidJUnit4::class)
class SearchSelectionFont200JourneyTest : SearchSelectionLook(dark = false, fontScale = 2f, look = "font200")
