package nl.atlas.gallery

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import nl.atlas.gallery.ViewerImageActionHandoff.Action
import nl.atlas.gallery.ViewerImageActionHandoff.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** SHARE-1BC (#1127): outcome → Atlas dialog, popup placement, and source guards. */
class ViewerMoreMenuTest {
    @Test fun startedOrCopiedOrStaleShowNothing() {
        for (action in Action.entries) {
            assertNull(viewerImageActionError(action, Outcome.STARTED_UNCONFIRMED))
            assertNull(viewerImageActionError(action, Outcome.COPIED))
            assertNull(viewerImageActionError(action, Outcome.STALE))
        }
    }

    @Test fun wallpaperErrorsMatchTheDesignCopy() {
        assertEquals(ViewerImageActionError.WALLPAPER_NO_HANDLER,
            viewerImageActionError(Action.WALLPAPER, Outcome.MISSING_HANDLER))
        assertEquals(ViewerImageActionError.WALLPAPER_UNSUPPORTED,
            viewerImageActionError(Action.WALLPAPER, Outcome.UNSUPPORTED))
        assertEquals(ViewerImageActionError.WALLPAPER_UNSUPPORTED,
            viewerImageActionError(Action.WALLPAPER, Outcome.UNREADABLE))
        assertEquals("No app can set wallpaper", ViewerImageActionError.WALLPAPER_NO_HANDLER.title)
        assertEquals("Can't use this file as wallpaper", ViewerImageActionError.WALLPAPER_UNSUPPORTED.title)
    }

    @Test fun copyRevokedOnlyWhenNoWriteWasAttempted() {
        // Unreadable is decided before any write, so "not changed" is known.
        assertEquals(ViewerImageActionError.COPY_REVOKED,
            viewerImageActionError(Action.CLIPBOARD, Outcome.UNREADABLE))
        // A changed type, no service, or a write that threw: claim nothing.
        for (o in listOf(Outcome.UNSUPPORTED, Outcome.CLIPBOARD_UNAVAILABLE, Outcome.CLIPBOARD_UNCONFIRMED)) {
            assertEquals(o.name, ViewerImageActionError.COPY_UNCONFIRMED, viewerImageActionError(Action.CLIPBOARD, o))
        }
    }

    @Test fun unconfirmedCopyNeverClaimsUnchangedOrSuccess() {
        val body = ViewerImageActionError.COPY_UNCONFIRMED.body.lowercase()
        assertFalse(body.contains("not changed"))
        assertFalse(body.contains("unchanged"))
        assertTrue(body.contains("couldn't confirm"))
        for (e in ViewerImageActionError.entries) {
            assertFalse(e.name, e.title.lowercase().contains("wallpaper set"))
            assertFalse(e.name, e.body.lowercase().contains("copied.") && e != ViewerImageActionError.COPY_UNCONFIRMED)
        }
    }

    private val safe = IntRect(0, 100, 1080, 2200) // synthetic safe window, px
    private val position = ViewerMorePosition(safe, horizontalMarginPx = 22, verticalMarginPx = 135)

    @Test fun menuEndAlignsUnderMoreInsideTheSafeWindow() {
        val anchor = IntRect(900, 150, 1035, 285)
        val p = position.calculatePosition(anchor, IntSize(1080, 2340), LayoutDirection.Ltr, IntSize(600, 500))
        assertEquals(1035 - 600, p.x)
        assertEquals(285, p.y)
    }

    @Test fun menuKeepsEightDpFromEachSafeEdge() {
        val anchor = IntRect(1000, 150, 1080, 285)
        val p = position.calculatePosition(anchor, IntSize(1080, 2340), LayoutDirection.Ltr, IntSize(700, 500))
        assertEquals(1080 - 22 - 700, p.x)
        val left = position.calculatePosition(IntRect(0, 150, 50, 285), IntSize(1080, 2340), LayoutDirection.Rtl,
            IntSize(700, 500))
        assertEquals(22, left.x)
    }

    @Test fun tallMenuMovesUpToKeepFortyEightDpFromTheSafeBottom() {
        val anchor = IntRect(900, 150, 1035, 285)
        val p = position.calculatePosition(anchor, IntSize(1080, 2340), LayoutDirection.Ltr, IntSize(600, 1800))
        // Under the anchor it would end at 285 + 1800 = 2085 > 2200 - 135 = 2065, so it moves up to 265.
        assertEquals(2200 - 135 - 1800, p.y)
        assertTrue(p.y >= 100 + 135)
    }

    /** #142: More sits in the slab or the sheet, low on the screen; the menu opens above it. */
    @Test fun menuOpensAboveALowMoreButton() {
        val anchor = IntRect(900, 1900, 1035, 2050)
        val p = position.calculatePosition(anchor, IntSize(1080, 2340), LayoutDirection.Ltr, IntSize(600, 700))
        assertEquals(1900 - 700, p.y)
        // Fits on neither side: inside the safe window as before.
        val tall = position.calculatePosition(anchor, IntSize(1080, 2340), LayoutDirection.Ltr, IntSize(600, 1800))
        assertEquals(2200 - 135 - 1800, tall.y)
    }

    @Test fun menuTallerThanTheSafeWindowStartsAtTheTopMargin() {
        val anchor = IntRect(900, 150, 1035, 285)
        val p = position.calculatePosition(anchor, IntSize(1080, 2340), LayoutDirection.Ltr, IntSize(600, 2100))
        assertEquals(100 + 135, p.y)
    }

    /** Source guards on the viewer wiring: the order, the helper, no chooser, no logging. */
    @Test fun viewerWiringKeepsOrderAndUsesOnlyTheHelper() {
        val viewer = source("GalleryViewer.kt")
        val ai = viewer.indexOf("\"atlas-viewer-ai-edit\", \"Edit with AI\"")
        val swap = viewer.indexOf("\"atlas-viewer-swap-person\", \"Swap person\"")
        val print = viewer.indexOf("\"atlas-viewer-print\", \"Print\"")
        val wall = viewer.indexOf("\"atlas-viewer-set-wallpaper\", \"Set as wallpaper\"")
        val copy = viewer.indexOf("\"atlas-viewer-copy-image\", \"Copy image\"")
        assertTrue("$ai $swap $print $wall $copy", ai in 0 until swap && swap < print && print < wall && wall < copy)
        val menu = source("ViewerMoreMenu.kt")
        for (banned in listOf("createChooser", "ACTION_CHOOSER", "queryIntentActivities", "resolveActivity",
            "Log.", "println(", "getPrimaryClip", "primaryClip", "FLAG_GRANT_WRITE", "FLAG_ACTIVITY_NEW_TASK",
            "setPackage", "setComponent")) {
            assertFalse(banned, menu.contains(banned))
        }
        assertTrue(menu.contains("ViewerImageActionHandoff.launchWallpaper("))
        assertTrue(menu.contains("ViewerImageActionHandoff.copyToClipboard("))
    }

    private fun source(name: String): String {
        val candidates = listOf("src/main/java/nl/atlas/gallery/$name", "app/src/main/java/nl/atlas/gallery/$name")
        return candidates.map(::File).first { it.exists() }.readText()
    }
}
