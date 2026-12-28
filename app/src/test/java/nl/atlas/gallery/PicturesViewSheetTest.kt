package nl.atlas.gallery

import nl.atlas.gallery.featuredesign.AtlasViewChoice
import nl.atlas.gallery.featuregrid.GalleryZoomStop
import nl.atlas.gallery.featuregrid.GalleryZoomStop.LARGE
import nl.atlas.gallery.featuregrid.GalleryZoomStop.MEDIUM
import nl.atlas.gallery.featuregrid.GalleryZoomStop.MONTH
import nl.atlas.gallery.featuregrid.GalleryZoomStop.ORIGINAL
import nl.atlas.gallery.featuregrid.GalleryZoomStop.SMALL
import nl.atlas.gallery.featuregrid.GalleryZoomStop.YEAR
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featureorganization.MessageLaneSide
import nl.atlas.gallery.featureorganization.oneMessageLaneLoser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ONE-2 (#1210) Phase B: every legal Pictures layout and what each View choice does from it. */
class PicturesViewSheetTest {
    private fun timeline(density: GridDensity, dateSort: Boolean = true) = PicturesViewState(
        ratioRows = false, ratioFromTimeline = true, ratioDayStop = ORIGINAL,
        timelineEnabled = true, squareDensity = density, dateSort = dateSort)
    private fun plain(density: GridDensity) = timeline(density).copy(timelineEnabled = false)
    private fun dayRows(stop: GalleryZoomStop) = timeline(GridDensity.SMALL)
        .copy(ratioRows = true, ratioDayStop = stop)
    private fun plainOriginal() = plain(GridDensity.LARGE).copy(ratioRows = true, ratioFromTimeline = false)

    private fun sections(state: PicturesViewState) = picturesViewSections(state, {}, {})
    private fun tags(state: PicturesViewState) = sections(state).flatMap { s -> s.choices.map { it.id } }
    private fun selected(state: PicturesViewState) = sections(state).flatMap { it.choices }
        .filterIsInstance<AtlasViewChoice.Radio>().filter { it.selected }.map { it.id }

    @Test fun timelineOffersAllSixStopsAndPlainFour() {
        assertEquals(listOf(ORIGINAL, LARGE, MEDIUM, SMALL, MONTH, YEAR), timeline(GridDensity.SMALL).stops)
        assertEquals(listOf(ORIGINAL, LARGE, MEDIUM, SMALL), plain(GridDensity.SMALL).stops)
        assertEquals(listOf(ORIGINAL, LARGE, MEDIUM, SMALL), plainOriginal().stops)
        assertEquals(GalleryZoomStop.entries, dayRows(LARGE).stops)
        assertEquals(listOf("Original proportions", "Large", "Medium", "Small", "Months", "Years"),
            GalleryZoomStop.entries.map(::picturesStopLabel))
    }

    @Test fun exactlyOneStopIsSelectedAndItIsTheOneOnScreen() {
        assertEquals(listOf("atlas-view-small"), selected(timeline(GridDensity.SMALL)))
        assertEquals(listOf("atlas-view-year"), selected(timeline(GridDensity.YEAR)))
        assertEquals(listOf("atlas-view-medium"), selected(timeline(GridDensity.MEDIUM)))
        assertEquals(listOf("atlas-view-large"), selected(dayRows(LARGE)))
        assertEquals(listOf("atlas-view-original"), selected(dayRows(ORIGINAL)))
        assertEquals(listOf("atlas-view-original"), selected(plainOriginal()))
        assertEquals(listOf("atlas-view-large"), selected(plain(GridDensity.LARGE)))
        // The plain grid clamps a month/year preference to small (AtlasFeatureGrid.classic).
        assertEquals(listOf("atlas-view-small"), selected(plain(GridDensity.YEAR)))
    }

    @Test fun timelineDayStopsEnterTheRealShapeRowsAndOverviewsStaySquare() {
        val from = timeline(GridDensity.SMALL)
        assertEquals(PicturesViewMove.RatioRows(ORIGINAL, true), from.moveFor(ORIGINAL))
        assertEquals(PicturesViewMove.RatioRows(LARGE, true), from.moveFor(LARGE))
        assertEquals(PicturesViewMove.RatioRows(MEDIUM, true), from.moveFor(MEDIUM))
        assertNull("reselect does nothing", from.moveFor(SMALL))
        assertEquals(PicturesViewMove.Square(GridDensity.MONTH, true), from.moveFor(MONTH))
        assertEquals(PicturesViewMove.Square(GridDensity.YEAR, true), from.moveFor(YEAR))
        // From the day rows: another day stop, or out to the square overviews.
        assertEquals(PicturesViewMove.RatioRows(MEDIUM, true), dayRows(LARGE).moveFor(MEDIUM))
        assertNull(dayRows(LARGE).moveFor(LARGE))
        assertEquals(PicturesViewMove.Square(GridDensity.SMALL, true), dayRows(LARGE).moveFor(SMALL))
    }

    @Test fun plainKeepsSquareSizesAndOriginalIsTheUncroppedRows() {
        val from = plain(GridDensity.MEDIUM)
        assertEquals(PicturesViewMove.RatioRows(ORIGINAL, false), from.moveFor(ORIGINAL))
        assertEquals(PicturesViewMove.Square(GridDensity.LARGE, false), from.moveFor(LARGE))
        assertNull(from.moveFor(MEDIUM))
        assertEquals(PicturesViewMove.Square(GridDensity.SMALL, false), from.moveFor(SMALL))
        assertNull(plainOriginal().moveFor(ORIGINAL))
        assertEquals(PicturesViewMove.Square(GridDensity.LARGE, false), plainOriginal().moveFor(LARGE))
    }

    @Test(expected = IllegalArgumentException::class)
    fun plainNeverOffersAMonthOverview() { plain(GridDensity.SMALL).moveFor(MONTH) }

    @Test fun legacySquareLargeStaysAsItIsUntilRealShapesIsChosen() {
        val legacy = timeline(GridDensity.LARGE)
        assertTrue(legacy.squareDayStop)
        assertEquals(listOf("atlas-view-large"), selected(legacy))
        assertNull("reselecting Large keeps the restored square tiles", legacy.moveFor(LARGE))
        var moved: PicturesViewMove? = null
        val realShapes = picturesViewSections(legacy, { moved = it }, {}).flatMap { it.choices }
            .single { it.id == "atlas-view-real-shapes" } as AtlasViewChoice.Command
        assertEquals("Real shapes, no cropping", realShapes.label)
        realShapes.onClick()
        assertEquals(PicturesViewMove.RatioRows(LARGE, true), moved)
        // Nowhere else: small tiles, overviews, day rows and the plain grid have no same-size twin.
        for (state in listOf(timeline(GridDensity.SMALL), timeline(GridDensity.YEAR), dayRows(LARGE),
                plain(GridDensity.LARGE), plainOriginal())) {
            assertFalse(state.toString(), "atlas-view-real-shapes" in tags(state))
        }
    }

    @Test fun datesSwitchOnlyOnSquareGridsAndSaysWhatItDoes() {
        var toggled = 0
        val on = picturesViewSections(timeline(GridDensity.SMALL), {}, { toggled++ })
            .flatMap { it.choices }.single { it.id == "atlas-timeline-toggle" } as AtlasViewChoice.Toggle
        assertEquals("Show dates", on.label)
        assertTrue(on.checked)
        on.onChange(false)
        assertEquals(1, toggled)
        val off = sections(plain(GridDensity.SMALL)).flatMap { it.choices }
            .single { it.id == "atlas-timeline-toggle" } as AtlasViewChoice.Toggle
        assertFalse(off.checked)
        // A size or name sort has no date headers: the same switch says what it really changes.
        assertEquals("Timeline layout", (sections(timeline(GridDensity.SMALL, dateSort = false))
            .flatMap { it.choices }.single { it.id == "atlas-timeline-toggle" } as AtlasViewChoice.Toggle).label)
        // In the real-shape rows the size choice already says where you go; no second claim.
        assertFalse("atlas-timeline-toggle" in tags(dayRows(MEDIUM)))
        assertFalse("atlas-timeline-toggle" in tags(plainOriginal()))
    }

    @Test fun oneMessageLaneKeepsOnlyTheNewerMessage() {
        assertNull(oneMessageLaneLoser(selectionIsNew = false, hiddenIsNew = false))
        assertEquals(MessageLaneSide.HIDDEN, oneMessageLaneLoser(selectionIsNew = true, hiddenIsNew = false))
        assertEquals(MessageLaneSide.SELECTION, oneMessageLaneLoser(selectionIsNew = false, hiddenIsNew = true))
        // Same frame: Hide's line wins, since only it can carry Undo.
        assertEquals(MessageLaneSide.SELECTION, oneMessageLaneLoser(selectionIsNew = true, hiddenIsNew = true))
    }
}
