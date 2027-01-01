package nl.atlas.gallery

import android.content.res.Configuration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-4 (#1213) in the real MainActivity: Settings has one header of its own, is where it was after
 * the pages it opens, and its theme and dates switches change the app. Synthetic pictures only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SettingsInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(12) {
        FakePicture("IMG_1213_$it.png", "Pictures/ATLAS-Harbour/", 1_790_000_000_000L - it * 86_400_000L)
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @After fun phoneTheme() = AtlasThemePreference.of(RuntimeEnvironment.getApplication()).choose(AtlasTheme.PHONE)

    private fun openSettings(page: String = "atlas-settings-screen") {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.tap("atlas-header-more")
        app.tap("atlas-library-status")
        app.waitFor(page) { app.exists(page) }
    }

    private fun row(tag: String) {
        app.waitFor(tag) { app.exists(tag) }
        app.node(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun scrolled(list: String) = app.node(list).fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun titles() = compose.onAllNodes(hasTestTag("atlas-header-title")).fetchSemanticsNodes()
        .map { node -> node.config[SemanticsProperties.Text].joinToString("") { it.text } }

    @Test fun settingsHasOneHeaderAndIsWhereItWasAfterThePagesItOpens() {
        openSettings()
        assertEquals(listOf("Settings"), titles())
        assertEquals(1, compose.onAllNodes(hasTestTag("atlas-header-back")).fetchSemanticsNodes().size)
        app.frame("one4-app-settings")

        row("atlas-settings-library-insights")
        app.waitFor("Library insights") { titles() == listOf("Library insights") }
        app.back()
        app.waitFor("Settings again") { app.exists("atlas-settings-screen") }

        row("atlas-settings-help")
        val main = "atlas-settings-screen"
        assertEquals("Settings' own header went with it", listOf("Help and diagnostics"), titles())
        row("atlas-settings-report")
        row("atlas-settings-diagnostics")
        app.waitFor("Library status") { titles() == listOf("Library status") }
        app.back()
        app.waitFor("the report again") { app.exists("atlas-settings-report-screen") }
        app.back()
        assertTrue(app.exists("atlas-settings-help-screen"))
        app.back()
        assertTrue("where its row is", scrolled(main) > 0f)
        app.back()
        app.waitFor("Pictures") { !app.exists(main) && app.photos().isNotEmpty() }
        openSettings()
        assertEquals("a new visit starts at the top", 0f, scrolled(main))
    }

    @Test fun hiddenOpensOverSettingsAndBackReturnsThere() {
        openSettings()
        row("atlas-settings-hidden")
        app.waitFor("Hidden") { !app.exists("atlas-settings-screen") && titles().isNotEmpty() }
        app.frame("one4-app-hidden")
        assertFalse(app.exists("atlas-collections-landing"))
        app.back()
        app.waitFor("Settings") { app.exists("atlas-settings-screen") }
        app.back()
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
    }

    @Test fun aPageSurvivesARotation() {
        openSettings()
        row("atlas-settings-gestures")
        app.recreate()
        app.waitFor("Gestures") { app.exists("atlas-gestures-screen") }
        app.back()
        app.waitFor("Settings") { app.exists("atlas-settings-screen") }
    }

    private fun lightBars() = compose.runOnIdle {
        WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).isAppearanceLightStatusBars
    }

    @Test fun theThemeChangesAtOnceStaysAndFollowsThePhoneAgain() {
        assertEquals(Configuration.UI_MODE_NIGHT_NO, compose.activity.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK)
        openSettings()
        assertTrue("dark icons on a light page", lightBars())
        row("atlas-settings-theme")
        app.tap("atlas-theme-dark")
        app.waitFor("light icons") { !lightBars() }
        app.waitFor("the choice in its row") {
            app.exists(hasTestTag("atlas-settings-theme") and hasText("Dark", substring = true)) }
        app.frame("one4-app-chosen-dark")
        app.recreate()
        app.waitFor("Settings, turned") { app.exists("atlas-settings-screen") }
        assertFalse("still dark", lightBars())
        row("atlas-settings-theme")
        app.tap("atlas-theme-phone")
        app.waitFor("as the phone") { lightBars() }
    }

    @Test fun withoutDatesPicturesIsAPlainGridAndWithThemItHasItsDaysBack() {
        openSettings()
        row("atlas-settings-show-dates")
        app.back()
        app.waitFor("a plain grid") { app.photos().isNotEmpty() && !app.exists("atlas-timeline-grid") }
        assertEquals("every photo is there", (1L..12L).toList(), app.photos())
        openSettings()
        row("atlas-settings-show-dates")
        app.back()
        app.waitFor("days") { app.photos().isNotEmpty() && app.exists("atlas-timeline-grid") }
    }

    /** The run itself goes to Pictures and opens Settings again at its end: the result must be there. */
    @Test fun settingsOpensAtTheSpeedTestThatIsStillGoingOn() {
        val finish = CompletableDeferred<Unit>()
        try {
            openSettings()
            row("atlas-settings-help")
            row("atlas-settings-speed")
            compose.runOnIdle {
                SpeedTestSession.start(CoroutineScope(Dispatchers.Main)) { progress, _ ->
                    progress(3, 17, "Read photo library"); finish.await(); "ATLAS speed test"
                }
            }
            repeat(3) { app.back() }
            openSettings("atlas-settings-speed-test-cancel")
            finish.complete(Unit)
            app.waitFor("the result") { app.exists("atlas-settings-speed-test-copy") }
            repeat(3) { app.back() }
            openSettings()
        } finally {
            SpeedTestSession.resetForTest()
        }
    }

    @Test fun photoAccessOpensAndroidsPageForAtlas() {
        openSettings()
        app.waitFor("its state") { app.exists(hasTestTag("atlas-settings-photo-access") and
            hasText("All photos and videos", substring = true)) }
        row("atlas-settings-photo-access")
        val opened = generateSequence { shadowOf(compose.activity).nextStartedActivity }.map { it.action to it.dataString }.toList()
        assertEquals(listOf(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS to
            "package:${compose.activity.packageName}"), opened)
    }
}
