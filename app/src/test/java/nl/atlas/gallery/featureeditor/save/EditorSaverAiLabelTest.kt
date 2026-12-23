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
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayOutputStream
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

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

    /** XMP allows a property once per packet; Adobe's reader rejects the packet on a second one. */
    private fun values(packet: String, namespace: String, name: String): List<String> {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(InputSource(StringReader(packet)))
        val all = doc.getElementsByTagName("*")
        return (0 until all.length).map { all.item(it) as Element }.flatMap { el ->
            listOfNotNull(
                el.getAttributeNS(namespace, name).takeIf { el.hasAttributeNS(namespace, name) },
                el.textContent.takeIf { el.namespaceURI == namespace && el.localName == name })
        }
    }

    @Test fun theLabelReplacesTheSourcesOwnToolAndSourceTypeAndKeepsTheRest() {
        val saver = EditorSaver(RuntimeEnvironment.getApplication())
        val host = AiToolHost("session", "source") { "operation" }
        val patch = EditOperation.RasterPatch("ai", PatchTool.FACE_SWAP, "a".repeat(64), NormRect.FULL, 8, 8,
            space = PatchSpace.OUTPUT)
        val edited = EditHistory.start(EditRecipe(8, 8)).apply(patch)
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val plain = ByteArrayOutputStream().apply { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, this) }.toByteArray()
        val xmp = "http://ns.adobe.com/xap/1.0/"
        val iptc = "http://iptc.org/std/Iptc4xmpExt/2008-02-29/"
        fun source(body: String) = JpegMetadata.insertXmp(plain, JpegMetadata.packet(body))!!
        val attributes = source("""<rdf:Description xmlns:xmp="$xmp" xmp:Rating="4" xmp:CreatorTool="Adobe Lightroom 9.0"/>""")
        // Another prefix, element form, and the label split over two descriptions.
        val elements = source("""<rdf:Description xmlns:x1="$xmp"><x1:CreatorTool>Adobe Lightroom 9.0</x1:CreatorTool>""" +
            """<x1:Rating>4</x1:Rating></rdf:Description><rdf:Description xmlns:e1="$iptc">""" +
            """<e1:DigitalSourceType>http://cv.iptc.org/newscodes/digitalsourcetype/digitalCapture</e1:DigitalSourceType>""" +
            """</rdf:Description>""")
        fun save(bytes: ByteArray, mime: String, state: EditHistory, format: AiEditImageFormat) = saver.encode(
            bytes, mime, EditedImageSource.sdr(bitmap), state.committed, format, keepLocation = true, aiTools = host).bytes

        for (format in AiEditImageFormat.entries) {
            // The third source is a photo ATLAS already labelled: an AI edit of an AI edit.
            val again = save(attributes, "image/jpeg", edited, format)
            for ((bytes, mime) in listOf(attributes to "image/jpeg", elements to "image/jpeg", again to format.mimeType)) {
                val packet = AiEditXmp.read(save(bytes, mime, edited, format), format)!!
                assertEquals(listOf(AiEditXmp.CREATOR_TOOL), values(packet, xmp, "CreatorTool"))
                assertEquals(listOf(AiEditXmp.DIGITAL_SOURCE_TYPE), values(packet, iptc, "DigitalSourceType"))
                assertEquals(listOf("4"), values(packet, xmp, "Rating"))
            }
            // Without an AI patch the source keeps its own tool.
            val unlabelled = AiEditXmp.read(save(attributes, "image/jpeg", edited.undo(), format), format)!!
            assertEquals(listOf("Adobe Lightroom 9.0"), values(unlabelled, xmp, "CreatorTool"))
        }
    }
}
