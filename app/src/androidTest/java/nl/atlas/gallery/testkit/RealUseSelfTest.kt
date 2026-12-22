package nl.atlas.gallery.testkit

import android.content.ComponentName
import android.content.pm.ActivityInfo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.SyntheticHeaderFixtures
import nl.atlas.gallery.waitForNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * REAL-USE-1 (#1925): proves the lifecycle and Back helpers of `RealUse.kt`
 * on the real MainActivity, because the debug test host (ComponentActivity)
 * declares configChanges and so never recreates on rotation. Four invented,
 * deleted-after-test MediaStore pictures only.
 */
@RunWith(AndroidJUnit4::class)
class RealUseSelfTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(4) { 120 to 90 },
        folderOf = { "ATLAS-RealUse-1925" },
        nameOf = { step, _ -> "IMG_REAL_USE_1925_$step.png" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(fixtures).around(compose)

    private val album = hasTestTag("atlas-album-card") and hasText("ATLAS-RealUse-1925", substring = true)

    private fun selected(tag: String) = hasTestTag(tag) and SemanticsMatcher.expectValue(
        androidx.compose.ui.semantics.SemanticsProperties.Selected, true)

    // The fact the rotation variant rests on: MainActivity handles no
    // orientation or size change itself, so the system recreates it.
    @Test fun mainActivityDeclaresNoConfigChangesForRotation() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val info = target.packageManager.getActivityInfo(
            ComponentName(target, MainActivity::class.java), 0)
        val handled = info.configChanges and (ActivityInfo.CONFIG_ORIENTATION or
            ActivityInfo.CONFIG_SCREEN_SIZE or ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE)
        assertEquals("MainActivity configChanges for rotation (0x${info.configChanges.toString(16)})", 0, handled)
    }

    @Test fun leaveAndReturnStopsAndRestartsTheSameActivity() {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        val trace = compose.leaveAndReturn(awayMs = 1_000L)
        assertTrue("same activity after Home and launcher: $trace", trace.sameInstance)
        assertTrue("onStop seen: $trace", trace.saw(androidx.test.runner.lifecycle.Stage.STOPPED))
        assertTrue("onStart seen: $trace", trace.saw(androidx.test.runner.lifecycle.Stage.STARTED))
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
    }

    @Test fun recreateByRotationGivesANewMainActivityAndPutsRotationBack() {
        val auto = testShell("settings get system accelerometer_rotation")
        val user = testShell("settings get system user_rotation")
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        val trace = compose.recreateMidTask(Recreate.ROTATION)
        assertFalse("a new activity after rotation: $trace", trace.sameInstance)
        assertEquals("accelerometer_rotation restored", auto, testShell("settings get system accelerometer_rotation"))
        assertEquals("user_rotation restored", user, testShell("settings get system user_rotation"))
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
    }

    @Test fun recreateWithDontKeepActivitiesGivesANewMainActivity() {
        val keep = testShell("settings get global always_finish_activities")
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        val trace = compose.recreateMidTask(Recreate.DONT_KEEP_ACTIVITIES)
        assertFalse("a new activity after Don't keep activities: $trace", trace.sameInstance)
        assertEquals("always_finish_activities restored", keep,
            testShell("settings get global always_finish_activities"))
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
    }

    // Collections → Albums → album, then real Back keys step by step; a wrong
    // expectation fails with the step and the chain.
    @Test fun backChainWalksBackThroughThePlacesAndNamesAWrongStop() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums"))
        compose.waitForNode(hasTestTag("atlas-collections-category-albums"))
        compose.tap(hasTestTag("atlas-collections-category-albums"))
        compose.waitForNode(album)
        compose.tap(album)
        compose.awaitThat("the album is open", 30_000L) { !compose.exists(album) &&
            compose.exists(hasText("ATLAS-RealUse-1925", substring = true)) }
        compose.backChain(
            BackStop("Albums", hasTestTag("atlas-album-grid"), album),
            BackStop("Collections", hasTestTag("atlas-collections-landing"))
        )
        try {
            compose.backChain(BackStop("a page that does not exist", hasTestTag("atlas-no-such-page-1925")),
                timeoutMs = 3_000L)
        } catch (expected: AssertionError) {
            val message = expected.message.orEmpty()
            assertTrue("names the step: $message", "Back 1 of 1" in message)
            assertTrue("names the chain: $message", "chain: a page that does not exist" in message)
            compose.awaitThat("Back from Collections lands on Pictures") {
                compose.exists(selected("atlas-nav-photos"))
            }
            return
        }
        fail("backChain accepted a page that does not exist")
    }
}
