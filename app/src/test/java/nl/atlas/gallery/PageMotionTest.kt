package nl.atlas.gallery

import nl.atlas.gallery.featuredesign.AtlasMotion
import org.junit.Assert.assertEquals
import org.junit.Test

/** FLOW-7A (#1592): which stack changes move, and the storyboard frames. Synthetic names only. */
class PageMotionTest {
    private val pictures = NavPageState()
    private val collections = NavPageState(tab = 1, collectionsLandingOpen = true)
    private val album = collections.copy(tab = 0, collectionsLandingOpen = false, album = "DCIM/Synthetic",
        albumVolume = "external_primary", albumReturnToAlbums = true)
    private val eps = 1e-4f

    @Test fun openingAPagePushesAndClosingItPops() {
        val root = navRootOf(collections)
        val opened = root.commit(album)
        assertEquals(PageMove.PUSH, pageMove(root, opened, reset = false))
        assertEquals(PageMove.POP, pageMove(opened, opened.popped()!!, reset = false))
    }

    @Test fun settingsOpenAndBackMove() {
        val root = navRootOf(pictures)
        val settings = root.commit(pictures.copy(settingsOpen = true))
        assertEquals(PageMove.PUSH, pageMove(root, settings, reset = false))
        assertEquals(PageMove.POP, pageMove(settings, settings.commit(pictures), reset = false))
    }

    @Test fun aSlabTapATabSwitchAndAnEditOfTheShownPageCut() {
        val opened = navRootOf(collections).commit(album)
        // Slab tap: a reset never animates, even though the stack got shallower.
        assertEquals(PageMove.NONE, pageMove(opened, navRootOf(pictures), reset = true))
        val root = navRootOf(pictures)
        assertEquals(PageMove.NONE, pageMove(root, root.commit(pictures.copy(tab = 3)), reset = false))
        val filtered = opened.commit(opened.state.copy(albumSelectedFilter = nl.atlas.gallery.featurealbums.AlbumMediaFilter.VIDEOS))
        assertEquals(PageMove.NONE, pageMove(opened, filtered, reset = false))
        assertEquals(PageMove.NONE, pageMove(opened, opened, reset = false))
    }

    @Test fun pushFramesFollowTheStoryboard() {
        val start = pushFrame(0f)
        assertEquals(0f, start.underX, eps); assertEquals(1f, start.underAlpha, eps)
        assertEquals(AtlasMotion.PAGE_OVER_SHIFT, start.overX, eps); assertEquals(0f, start.overAlpha, eps)
        val mid = pushFrame(0.5f)
        assertEquals(-0.015f, mid.underX, eps); assertEquals(0.8f, mid.underAlpha, eps)
        assertEquals(0.05f, mid.overX, eps); assertEquals(0.5f, mid.overAlpha, eps)
        val end = pushFrame(1f)
        assertEquals(-0.03f, end.underX, eps); assertEquals(0.6f, end.underAlpha, eps)
        assertEquals(0f, end.overX, eps); assertEquals(1f, end.overAlpha, eps)
    }

    @Test fun backIsTheExactReverseAndHalfAGestureMatchesTheBrief() {
        for (t in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) assertEquals(pushFrame(1f - t), popFrame(t))
        // #1592 rev 3: predictive Back at 50 % shows under x=-1.5 %, alpha .8; current x=+5 %, alpha .5.
        val half = popFrame(0.5f)
        assertEquals(-0.015f, half.underX, eps); assertEquals(0.8f, half.underAlpha, eps)
        assertEquals(0.05f, half.overX, eps); assertEquals(0.5f, half.overAlpha, eps)
    }

    @Test fun tokensMatchTheBrief() {
        assertEquals(300L, AtlasMotion.PAGE_PUSH_MS.toLong())
        assertEquals(250L, AtlasMotion.PAGE_POP_MS.toLong())
        // Emphasized easing ends exactly at 1 and is monotonic.
        var last = 0f
        for (i in 0..20) {
            val v = AtlasMotion.PageEase.transform(i / 20f)
            assert(v >= last - eps) { "ease not monotonic at $i: $v < $last" }
            last = v
        }
        assertEquals(1f, last, eps)
    }
}
