package nl.atlas.gallery.featureaiedit.provider.selfhost

import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featureaiedit.provider.ResizePlan
import nl.atlas.gallery.featureaiedit.provider.hosted.EncodedImage
import nl.atlas.gallery.featureaiedit.provider.hosted.ImageProbe
import nl.atlas.gallery.featureaiedit.provider.hosted.SourceImageLoader
import org.junit.Assert.*
import org.junit.Test

class SelfHostedWireTest {
    @Test fun jsonEncodesEverySupportedRequestShape() {
        val value = linkedMapOf<String, Any?>(
            "text" to "quote\"\n", "boolean" to true, "long" to 4L,
            "int" to 3, "decimal" to 1.5, "list" to listOf(null, false)
        )

        assertEquals(
            "{\"text\":\"quote\\\"\\n\",\"boolean\":true,\"long\":4," +
                "\"int\":3,\"decimal\":1.5,\"list\":[null,false]}",
            SelfHostedWire.json(value)
        )
    }

    @Test fun jsonRejectsUnsupportedKeysValuesAndNonFiniteDecimals() {
        assertFails<IllegalArgumentException> { SelfHostedWire.json(mapOf(1 to "value")) }
        assertFails<IllegalStateException> { SelfHostedWire.json(byteArrayOf(1)) }
        assertFails<IllegalArgumentException> { SelfHostedWire.json(Double.NaN) }
        assertFails<IllegalArgumentException> { SelfHostedWire.json(Double.POSITIVE_INFINITY) }
    }

    @Test fun objectReplyDecodesObjectsAndLeavesUnknownFieldsAvailable() {
        val reply = SelfHostedWire.objectReply(
            """{"required":1,"unknown":{"future":true}}""".toByteArray()
        )

        assertEquals(1L, reply?.get("required"))
        assertEquals(mapOf("future" to true), reply?.get("unknown"))
    }

    @Test fun objectReplyReturnsNullForMissingFieldsWrongTypesEmptyAndMalformedBodies() {
        assertEquals(emptyMap<String, Any?>(), SelfHostedWire.objectReply("{}".toByteArray()))
        assertNull(SelfHostedWire.objectReply("[]".toByteArray()))
        assertNull(SelfHostedWire.objectReply("".toByteArray()))
        assertNull(SelfHostedWire.objectReply("{".toByteArray()))
    }

    @Test fun objectReplyDecodingFailuresReturnNullInsteadOfThrowing() {
        val tooDeep = "[".repeat(66) + "null" + "]".repeat(66)
        assertNull(SelfHostedWire.objectReply(tooDeep.toByteArray()))
        assertNull(SelfHostedWire.objectReply(byteArrayOf(0xc3.toByte(), 0x28)))
    }

    @Test fun mapRequiresAnObjectWithOnlyStringKeys() {
        assertEquals(mapOf("answer" to 42), SelfHostedWire.map(mapOf("answer" to 42)))
        assertNull(SelfHostedWire.map(mapOf(1 to "answer")))
        assertNull(SelfHostedWire.map(listOf("answer")))
        assertNull(SelfHostedWire.map(null))
    }

    @Test fun listRequiresAListButPreservesElementTypes() {
        val value = listOf("one", 2L, null)
        assertEquals(value, SelfHostedWire.list(value))
        assertNull(SelfHostedWire.list(mapOf("one" to 1)))
        assertNull(SelfHostedWire.list(null))
    }

    @Test fun intAcceptsIntegralNumbersOnlyWithinInclusiveBounds() {
        assertEquals(1, SelfHostedWire.int(1L, 1, 2))
        assertEquals(2, SelfHostedWire.int(2.0, 1, 2))
        assertNull(SelfHostedWire.int(1.5, 1, 2))
        assertNull(SelfHostedWire.int(0L, 1, 2))
        assertNull(SelfHostedWire.int("1", 1, 2))
    }

    @Test fun longAcceptsIntegralNumbersOnlyWithinInclusiveBounds() {
        assertEquals(Long.MAX_VALUE, SelfHostedWire.long(Long.MAX_VALUE, 1, Long.MAX_VALUE))
        assertEquals(7L, SelfHostedWire.long(7.0, 1, 10))
        assertNull(SelfHostedWire.long(7.1, 1, 10))
        assertNull(SelfHostedWire.long(11, 1, 10))
        assertNull(SelfHostedWire.long("7", 1, 10))
    }

    @Test fun decimalAcceptsOnlyFiniteNumbers() {
        assertEquals(2.0, SelfHostedWire.decimal(2L)!!, 0.0)
        assertEquals(2.5, SelfHostedWire.decimal(2.5)!!, 0.0)
        assertNull(SelfHostedWire.decimal(Double.NaN))
        assertNull(SelfHostedWire.decimal(Double.NEGATIVE_INFINITY))
        assertNull(SelfHostedWire.decimal("2.5"))
    }

    @Test fun codeAcceptsTheWireGrammarAndUsesTheTypedFallback() {
        assertEquals("RATE_LIMIT-2", SelfHostedWire.code("RATE_LIMIT-2"))
        assertEquals("PROVIDER_REJECTED", SelfHostedWire.code("2_RATE_LIMIT"))
        assertEquals("PROVIDER_REJECTED", SelfHostedWire.code("A".repeat(65)))
        assertEquals("PROVIDER_REJECTED", SelfHostedWire.code(null))
    }

    @Test fun safeIdAcceptsOnlyBoundedOpaqueIdentifiers() {
        assertEquals("job_1-result", SelfHostedWire.safeId("job_1-result"))
        assertNull(SelfHostedWire.safeId(""))
        assertNull(SelfHostedWire.safeId("has/slash"))
        assertNull(SelfHostedWire.safeId("a".repeat(81)))
        assertNull(SelfHostedWire.safeId(42))
    }

    @Test fun secureBaseRequiresOneAllowlistedNormalizedHttpsDirectory() {
        assertTrue(SelfHostedWire.secureBase("https://example.test/api/", setOf("EXAMPLE.TEST")))
        assertFalse(SelfHostedWire.secureBase("http://example.test/api/", setOf("example.test")))
        assertFalse(SelfHostedWire.secureBase("https://user@example.test/api/", setOf("example.test")))
        assertFalse(SelfHostedWire.secureBase("https://example.test/api", setOf("example.test")))
        assertFalse(SelfHostedWire.secureBase("https://example.test/a/../api/", setOf("example.test")))
        assertFalse(SelfHostedWire.secureBase("https://example.test/api/?q=1", setOf("example.test")))
        assertFalse(SelfHostedWire.secureBase("not a URI", setOf("example.test")))
        assertFalse(SelfHostedWire.secureBase("https://example.test/api/", setOf("example.test", "other.test")))
    }

    @Test fun selectedReturnsOnlyMatchingPngBytesFromTheProvidedLoader() {
        val image = EditImage("fixture", 2, 3, ImageFormat.PNG)
        val encoded = EncodedImage(png(2, 3), ImageFormat.PNG)
        var loaded: Pair<EditImage, ResizePlan>? = null
        val loader = SourceImageLoader { actualImage, plan ->
            loaded = actualImage to plan
            encoded
        }

        assertSame(encoded, SelfHostedWire.selected(loader, image, ResizePlan.Keep))
        assertEquals(image to ResizePlan.Keep, loaded)
        assertNull(SelfHostedWire.selected(SourceImageLoader { _, _ -> null }, image, ResizePlan.Keep))
    }

    @Test fun selectedChecksDownscaleDimensionsFormatContentAndSizeLimit() {
        val image = EditImage("fixture", 20, 30, ImageFormat.PNG)
        val resize = ResizePlan.Downscale(2, 3)
        fun selected(encoded: EncodedImage) = SelfHostedWire.selected(
            SourceImageLoader { _, _ -> encoded }, image, resize
        )

        assertNotNull(selected(EncodedImage(png(2, 3), ImageFormat.PNG)))
        assertNull(selected(EncodedImage(png(20, 30), ImageFormat.PNG)))
        assertNull(selected(EncodedImage(png(2, 3), ImageFormat.JPEG)))
        assertNull(selected(EncodedImage(ByteArray(33), ImageFormat.PNG)))

        val aboveLimit = png(2, 3, 12_000_001)
        assertNull(selected(EncodedImage(aboveLimit, ImageFormat.PNG)))
    }

    @Test fun validResultRequiresExactShapeFormatAndPixelBound() {
        val probe = ImageProbe.Probe(ImageFormat.JPEG, 4, 5)
        assertTrue(SelfHostedWire.validResult(probe, ImageFormat.JPEG, 4, 5, 20))
        assertFalse(SelfHostedWire.validResult(null, ImageFormat.JPEG, 4, 5, 20))
        assertFalse(SelfHostedWire.validResult(probe, ImageFormat.PNG, 4, 5, 20))
        assertFalse(SelfHostedWire.validResult(probe, ImageFormat.JPEG, 5, 4, 20))
        assertFalse(SelfHostedWire.validResult(probe, ImageFormat.JPEG, 4, 5, 19))
    }

    private fun png(width: Int, height: Int, size: Int = 33): ByteArray = ByteArray(size).also {
        byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
            .copyInto(it)
        byteArrayOf(0x49, 0x48, 0x44, 0x52).copyInto(it, 12)
        writeBigEndian(it, 16, width)
        writeBigEndian(it, 20, height)
    }

    private fun writeBigEndian(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 24).toByte()
        bytes[offset + 1] = (value ushr 16).toByte()
        bytes[offset + 2] = (value ushr 8).toByte()
        bytes[offset + 3] = value.toByte()
    }

    private inline fun <reified T : Throwable> assertFails(action: () -> Unit) {
        try {
            action()
            fail("Expected ${T::class.java.simpleName}")
        } catch (error: Throwable) {
            if (error !is T) throw error
        }
    }
}
