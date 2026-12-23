package nl.atlas.gallery

import org.junit.Assert.*
import org.junit.Test

class GestureTipsTest {
    private class InMemoryPreferences : android.content.SharedPreferences {
        private val data = mutableMapOf<String, Any>()
        override fun getAll(): MutableMap<String, *> = data
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): android.content.SharedPreferences.Editor = object : android.content.SharedPreferences.Editor {
            private val writes = mutableMapOf<String, Any?>()
            override fun putString(key: String?, value: String?) = apply { writes[key!!] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { writes[key!!] = values }
            override fun putInt(key: String?, value: Int) = apply { writes[key!!] = value }
            override fun putLong(key: String?, value: Long) = apply { writes[key!!] = value }
            override fun putFloat(key: String?, value: Float) = apply { writes[key!!] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { writes[key!!] = value }
            override fun remove(key: String?) = apply { writes[key!!] = null }
            override fun clear() = apply { data.clear(); writes.clear() }
            override fun commit(): Boolean { writes.forEach { (key,value) -> if(value==null) data.remove(key) else data[key]=value }; return true }
            override fun apply() { commit() }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    @Test fun delayedDisplayAndSessionQuota() {
        val tips = GestureTips(InMemoryPreferences())
        tips.foreground(100L)
        val grid = GestureTips.Kind.GRID_SIZE
        val viewer = GestureTips.Kind.VIEWER_DETAILS
        assertFalse(tips.eligible(grid, 60_099L, true))
        assertFalse(tips.eligible(grid, 60_100L, false))
        assertFalse(tips.eligible(grid, 60_100L, true, obstructed = true))
        assertTrue(tips.rendered(grid, 60_100L, true))
        assertFalse(tips.eligible(viewer, 65_000L, true))
        tips.background()
        assertFalse(tips.eligible(viewer, 130_000L, true))
        tips.foreground(130_000L)
        assertFalse(tips.eligible(grid, 200_000L, true))
        assertTrue(tips.eligible(viewer, 200_000L, true))
    }

    @Test fun gestureCompletionAndReset() {
        val tips = GestureTips(InMemoryPreferences())
        tips.foreground(0L)
        val kind = GestureTips.Kind.VIDEO_SCRUB
        assertTrue(tips.rendered(kind, 60_000L, true))
        tips.resetShown()
        assertFalse(tips.eligible(kind, 61_000L, true))
        tips.background()
        tips.foreground(80_000L)
        assertTrue(tips.eligible(kind, 141_000L, true))
        tips.performed(kind)
        tips.background()
        tips.foreground(160_000L)
        assertFalse(tips.eligible(kind, 240_000L, true))
        tips.resetShown()
        tips.background()
        tips.foreground(260_000L)
        assertFalse(tips.eligible(kind, 340_000L, true))
    }

    /** #1650 item 3: the path main never covered: reset in a session that has shown nothing. */
    @Test fun resetBeforeAnyCueInThisSessionWaitsForTheNextSession() {
        val prefs = InMemoryPreferences()
        val earlier = GestureTips(prefs)
        earlier.foreground(0L)
        assertTrue(earlier.rendered(GestureTips.Kind.GRID_SIZE, 60_000L, true))
        earlier.background()
        // A later session: nothing shown yet, and the grid tip is already history.
        val tips = GestureTips(prefs)
        tips.foreground(0L)
        tips.resetShown()
        assertTrue(tips.resetPending)
        // Same session: the shown cue must not come straight back.
        assertFalse(tips.eligible(GestureTips.Kind.GRID_SIZE, 120_000L, true))
        tips.background()
        tips.foreground(200_000L)
        assertFalse(tips.resetPending)
        assertTrue(tips.eligible(GestureTips.Kind.GRID_SIZE, 260_000L, true))
    }

    @Test fun resetKeepsCompletedGesturesSuppressed() {
        val tips = GestureTips(InMemoryPreferences())
        tips.foreground(0L)
        tips.performed(GestureTips.Kind.VIEWER_ZOOM)
        assertTrue(tips.rendered(GestureTips.Kind.VIEWER_CLOSE, 60_000L, true))
        tips.resetShown()
        tips.background()
        tips.foreground(100_000L)
        assertFalse(tips.eligible(GestureTips.Kind.VIEWER_ZOOM, 200_000L, true))
        assertTrue(tips.eligible(GestureTips.Kind.VIEWER_CLOSE, 200_000L, true))
    }

    /** A rotation recreates the activity and calls foreground again: same session, same quota. */
    @Test fun foregroundInsideASessionKeepsItsQuotaAndClock() {
        val prefs = InMemoryPreferences()
        val session = GestureTips.Session()
        val before = GestureTips(prefs, session)
        before.foreground(0L)
        assertTrue(before.rendered(GestureTips.Kind.GRID_SIZE, 60_000L, true))
        before.resetShown()
        val after = GestureTips(prefs, session)
        after.foreground(70_000L)
        assertEquals(0L, after.sessionStartedAt)
        assertFalse(after.eligible(GestureTips.Kind.VIEWER_CLOSE, 130_000L, true))
        assertFalse(after.eligible(GestureTips.Kind.GRID_SIZE, 130_000L, true))
        assertTrue(after.resetPending)
    }

    /** #1650 item 4: a video page never offers double-tap zoom and puts its seek tip first. */
    @Test fun viewerCandidatesFollowTheFocusedPage() {
        assertEquals(GestureTips.Kind.VIDEO_SCRUB, viewerTipKinds(true).first())
        assertFalse(GestureTips.Kind.VIEWER_ZOOM in viewerTipKinds(true))
        assertFalse(GestureTips.Kind.VIDEO_SCRUB in viewerTipKinds(false))
        assertTrue(GestureTips.Kind.VIEWER_ZOOM in viewerTipKinds(false))
        assertTrue(viewerTipKinds(null).isEmpty())
    }

    /** #1650 item 1: every offered tip has screen-reader copy naming a real control; reorder stays reference-only. */
    @Test fun screenReaderCopyNamesTheAlternative() {
        for (kind in GestureTips.Kind.entries) {
            val copy = tipCopyFor(kind, screenReader = true)
            if (kind == GestureTips.Kind.ALBUM_REORDER) assertNull(copy)
            else {
                assertNotNull("$kind has no screen-reader copy", copy)
                assertNotEquals(gestureTipCopy(kind), copy)
                assertNotNull("$kind has no glyph", gestureTipGlyph(kind))
            }
        }
        assertTrue(tipCopyFor(GestureTips.Kind.GRID_SIZE, true)!!.contains(nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION))
        assertTrue(tipCopyFor(GestureTips.Kind.GRID_SIZE, true)!!.contains(nl.atlas.gallery.featuregrid.SMALLER_TILES_ACTION))
        assertTrue(tipCopyFor(GestureTips.Kind.ORIGINAL_PROPORTIONS, true)!!
            .contains(nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION))
        assertTrue(tipCopyFor(GestureTips.Kind.VIEWER_ZOOM, true)!!.contains("Zoom in"))
        assertTrue(tipCopyFor(GestureTips.Kind.VIEWER_DETAILS, true)!!.contains("Photo or video details"))
    }

    @Test fun shownAndPerformedSurviveARestart() {
        val prefs = InMemoryPreferences()
        val first = GestureTips(prefs)
        first.foreground(0L)
        assertTrue(first.rendered(GestureTips.Kind.GRID_SIZE, 60_000L, true))
        first.performed(GestureTips.Kind.VIEWER_ZOOM)
        // A new process reads the same store: nothing shown or performed comes back.
        val second = GestureTips(prefs)
        second.foreground(0L)
        assertFalse(second.eligible(GestureTips.Kind.GRID_SIZE, 120_000L, true))
        assertFalse(second.eligible(GestureTips.Kind.VIEWER_ZOOM, 120_000L, true))
        assertTrue(second.eligible(GestureTips.Kind.CLEAN_UP, 120_000L, true))
    }

    @Test fun nothingIsConsumedWithoutARenderedCue() {
        val tips = GestureTips(InMemoryPreferences())
        tips.foreground(0L)
        // Choosing a candidate (enqueueing) must not mark it shown.
        assertEquals(GestureTips.Kind.GRID_SIZE, tips.choose(
            listOf(GestureTips.Kind.GRID_SIZE, GestureTips.Kind.ORIGINAL_PROPORTIONS), 60_000L, true))
        assertEquals(GestureTips.Kind.GRID_SIZE, tips.choose(
            listOf(GestureTips.Kind.GRID_SIZE), 61_000L, true))
        // A rejected render (obstructed) consumes nothing either.
        assertFalse(tips.rendered(GestureTips.Kind.GRID_SIZE, 62_000L, true, obstructed = true))
        assertTrue(tips.eligible(GestureTips.Kind.GRID_SIZE, 63_000L, true))
    }

    @Test fun backgroundingMidSessionOffersNothingUntilTheNextForeground() {
        val tips = GestureTips(InMemoryPreferences())
        tips.foreground(0L)
        tips.background()
        assertFalse(tips.eligible(GestureTips.Kind.GRID_SIZE, 90_000L, true))
    }
}

class GestureTipFitTest {
    @Test fun twoLinesFitOneThirdOfTheSpace() {
        assertTrue(nl.atlas.gallery.featureorganization.gestureTipFits(1, 150, 2000))
        assertTrue(nl.atlas.gallery.featureorganization.gestureTipFits(2, 300, 2000))
        assertFalse(nl.atlas.gallery.featureorganization.gestureTipFits(3, 300, 2000))
        // Landscape: a short space above the viewer slab cannot take a tall cue.
        assertFalse(nl.atlas.gallery.featureorganization.gestureTipFits(2, 320, 600))
        assertFalse(nl.atlas.gallery.featureorganization.gestureTipFits(0, 10, 2000))
    }
}
