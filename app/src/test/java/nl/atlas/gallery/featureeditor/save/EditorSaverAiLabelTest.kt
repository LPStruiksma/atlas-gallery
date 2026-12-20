package nl.atlas.gallery.featureeditor.save

import android.graphics.Bitmap
import nl.atlas.gallery.featureaiedit.save.AiEditImageFormat
import nl.atlas.gallery.featureaiedit.save.AiEditXmp
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.NormRect
import nl.atlas.gallery.featureeditor.engine.PatchSpace
import nl.atlas.gallery.featureeditor.engine.PatchTool
import nl.atlas.gallery.featureeditor.tools.ai.AiToolHost
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class EditorSaverAiLabelTest {
    @Test fun sharedSaveEncoderLabelsOnlyCommittedAiPatchesAndKeepsSourceXmp() {
        val saver = EditorSaver(RuntimeEnvironment.getApplication())
        val host = AiToolHost("session", "source") { "operation" }
        val patch = EditOperation.RasterPatch("ai", PatchTool.FACE_SWAP, "a".repeat(64), NormRect.FULL, 8, 8,
            space = PatchSpace.OUTPUT)
        val history = EditHistory.start(EditRecipe(8, 8)).apply(patch)
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val source = ByteArrayOutputStream().apply { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, this) }
        val rated = JpegMetadata.insertXmp(source.toByteArray(), JpegMetadata.packet(
            """<rdf:Description xmlns:xmp="http://ns.adobe.com/xap/1.0/" xmp:Rating="4"/>"""))!!
        val jpeg = AiEditImageFormat.JPEG
        fun plain(state: EditHistory) = saver.encode(source.toByteArray(), jpeg.mimeType,
            EditedImageSource.sdr(bitmap), state.committed, jpeg, keepLocation = true, aiTools = host)
        val labelled = plain(history)
        assertEquals(AiEditXmp.packet, JpegMetadata.readXmp(labelled.bytes))
        assertFalse(labelled.xmpCarried)
        assertNull(JpegMetadata.readXmp(plain(history.undo()).bytes))
        for (format in AiEditImageFormat.entries) {
            fun packet(state: EditHistory): String {
                val encoded = saver.encode(rated, "image/jpeg", EditedImageSource.sdr(bitmap), state.committed,
                    format, keepLocation = true, aiTools = host)
                return AiEditXmp.read(encoded.bytes, format)!!.also { assertTrue(it.contains("Rating")) }
            }
            val live = packet(history)
            assertTrue(live.contains(AiEditXmp.DIGITAL_SOURCE_TYPE))
            assertTrue(live.contains(AiEditXmp.CREATOR_TOOL))
            val undone = packet(history.undo())
            assertFalse(undone.contains(AiEditXmp.DIGITAL_SOURCE_TYPE))
            assertFalse(undone.contains(AiEditXmp.CREATOR_TOOL))
        }
    }
}
