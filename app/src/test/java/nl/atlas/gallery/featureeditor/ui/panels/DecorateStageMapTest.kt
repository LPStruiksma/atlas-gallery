package nl.atlas.gallery.featureeditor.ui.panels

import androidx.compose.ui.geometry.Offset
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.FoldedRecipe
import nl.atlas.gallery.featureeditor.engine.NormRect
import nl.atlas.gallery.featureeditor.engine.Point2
import nl.atlas.gallery.featureeditor.overlay.DecorationCodec
import nl.atlas.gallery.featureeditor.overlay.EmojiLayer
import nl.atlas.gallery.featureeditor.overlay.DecorationPlacement
import nl.atlas.gallery.featureeditor.overlay.StrokeMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** EDIT-16 (#917): the Decorate stage follows the recipe geometry, and reorder batches fold right. */
class DecorateStageMapTest {
    private val photo = EditRecipe(4000, 3000)

    private fun assertPoint(expected: Point2, actual: Point2) {
        assertEquals("x", expected.x, actual.x, 1e-6)
        assertEquals("y", expected.y, actual.y, 1e-6)
    }

    @Test fun identityRecipeMapsSourceOntoStage() {
        val map = DecorateStageMap.of(photo)
        assertEquals(4000, map.outputWidth); assertEquals(3000, map.outputHeight)
        assertPoint(Point2(0.3, 0.7), map.toOutput(Point2(0.3, 0.7)))
    }

    @Test fun leftHalfCropPutsTheSourceQuarterInTheStageMiddle() {
        val map = DecorateStageMap.of(photo.copy(operations = listOf(EditOperation.Crop("c", NormRect(0.0, 0.0, 0.5, 1.0)))))
        assertEquals(2000, map.outputWidth); assertEquals(3000, map.outputHeight)
        assertPoint(Point2(0.5, 0.5), map.toOutput(Point2(0.25, 0.5)))
        assertPoint(Point2(0.25, 0.5), map.toSource(Point2(0.5, 0.5)))
    }

    @Test fun quarterTurnSwapsTheStageAndRoundTrips() {
        val map = DecorateStageMap.of(photo.copy(operations = listOf(EditOperation.Rotate90("r", 1))))
        assertEquals(3000, map.outputWidth); assertEquals(4000, map.outputHeight)
        val p = Point2(0.2, 0.9)
        assertPoint(p, map.toSource(map.toOutput(p)))
        // A horizontal line on the stage is a vertical line in the source after a quarter turn.
        val a = map.toSource(Point2(0.2, 0.5)); val b = map.toSource(Point2(0.8, 0.5))
        assertEquals(a.x, b.x, 1e-6)
    }

    @Test fun strokeFromSourcePointsKeepsItsCentre() {
        val s = DecorateEdits.stroke("layer-1", StrokeMode.PEN, 0, 0.01,
            listOf(Offset(0.25f, 0.2f), Offset(0.25f, 0.8f)), 4000, 3000)
        assertEquals(0.25, s.placement.centerX, 1e-6)
        assertEquals(0.5, s.placement.centerY, 1e-6)
    }

    @Test fun reorderForwardSwapsTwoLayersInOneBatch() {
        var h = EditHistory.start(photo)
        listOf("a", "b", "c").forEach { n ->
            h = h.apply(EditOperation.OverlayAdd("add-$n",
                DecorationCodec.encode(EmojiLayer(DecorationPlacement("layer-$n", 0.5, 0.5), "x", 0.1))))
        }
        val ops = DecorateEdits.reorder(h, "layer-a", forward = true)
        ops.forEach { h = h.apply(it) }
        assertEquals(listOf("layer-b", "layer-a", "layer-c"), FoldedRecipe.of(h.current).overlays.map { it.layerId })
        assertEquals(emptyList<EditOperation>(), DecorateEdits.reorder(h, "layer-c", forward = true))
    }
}
