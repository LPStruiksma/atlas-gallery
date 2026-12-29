package nl.atlas.gallery

import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * TIPS-1 (#1650 item 4) on the real viewer with an invented local H.264 clip: a video page
 * offers its own frame-strip cue first and never the photo-only double-tap zoom cue. The
 * cue sits in the viewer's shared slot above the transport, with its static glyph.
 */
@RunWith(AndroidJUnit4::class)
class GestureTipsVideoTest {
    private val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    @Test fun videoPageOffersTheFrameStripCueNotZoom() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val video = File.createTempFile("tips-1650-", ".mp4", context.cacheDir)
        val prefs = context.getSharedPreferences("atlas-gesture-tips-video-test", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            ViewerVideoChromeJourneyTest().encodeSolidColourVideo(video)
            val items = listOf(MediaRecord(1650L, Uri.fromFile(video).toString(), "Invented clip",
                "DCIM/ATLAS-SYNTHETIC/", video.length(), 0L, true))
            val session = GestureTipSession(GestureTips(prefs))
            session.tips.foreground(SystemClock.elapsedRealtime() - 61_000L)
            session.startMs = session.tips.sessionStartedAt
            val kinds = viewerTipKinds(focusedIsVideo = true)
            compose.setContent {
                AtlasGalleryTheme(dark = true) {
                    Box(Modifier.fillMaxSize()) {
                        GalleryViewer(items, items[0].uri, onBack = {},
                            onGesturePerformed = session::complete,
                            tipOverlay = { slot ->
                                GestureTipHost(session, candidates = { kinds }, blocked = { false },
                                    messages = remember { SelectionResultMessages() }, modifier = slot)
                            })
                    }
                }
            }
            compose.waitForNode(hasTestTag("atlas-gesture-tip-text") and
                hasText(gestureTipCopy(GestureTips.Kind.VIDEO_SCRUB)!!), 30_000L, useUnmergedTree = true)
            compose.onAllNodes(hasTestTag("atlas-gesture-tip-glyph"), useUnmergedTree = true).assertCountEquals(1)
            compose.onAllNodes(hasText(gestureTipCopy(GestureTips.Kind.VIEWER_ZOOM)!!)).assertCountEquals(0)
            compose.waitForIdle()
            saveUiEvidence("tips-1650-video.png")
            compose.waitUntil(10_000L) { prefs.getBoolean("shown_VIDEO_SCRUB", false) }
            assertEquals(false, prefs.getBoolean("shown_VIEWER_ZOOM", false))
        } finally {
            prefs.edit().clear().commit()
            video.delete()
        }
    }
}
