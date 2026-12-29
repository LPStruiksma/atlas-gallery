package nl.atlas.gallery.featureeditor.save

import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXException

/**
 * EDIT-3 (#633): byte-level JPEG metadata steps of the editor save path. Pure JVM, no Android
 * types, so every rule here is unit-tested (`JpegMetadataTest`).
 *
 * - XMP: the source packet is carried over after removing the parts that describe the *old*
 *   file layout (Ultra HDR `hdrgm:`, the GContainer directory and motion-photo offsets). Those
 *   are rewritten for the new file, or dropped with it.
 * - Motion photos: the Google Motion Photo format (`GCamera:MotionPhoto` + a GContainer
 *   directory whose last item is the MP4) and its legacy `GCamera:MicroVideoOffset` form are
 *   recognised. A Samsung-only trailer (`MotionPhoto_Data`) is recognised but not rewritten.
 */
internal object JpegMetadata {
    private val xmpNamespace = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
    private val mpfNamespace = "MPF\u0000".toByteArray(Charsets.US_ASCII)
    private const val MAX_SEGMENT_PAYLOAD = 0xFFFF - 2

    /** One marker segment before the scan data: [payloadStart, end) excludes marker and length. */
    data class Segment(val marker: Int, val headerAt: Int, val payloadStart: Int, val end: Int)

    fun isJpeg(image: ByteArray): Boolean =
        image.size > 4 && u8(image, 0) == 0xFF && u8(image, 1) == 0xD8

    /** Marker segments from SOI up to (not including) the first SOS. */
    fun segments(image: ByteArray): List<Segment> {
        require(isJpeg(image)) { "Not a JPEG" }
        val out = ArrayList<Segment>()
        var at = 2
        while (at + 4 <= image.size && u8(image, at) == 0xFF) {
            val marker = u8(image, at + 1)
            if (marker == 0xDA || marker == 0xD9) break
            if (marker == 0xFF) { at++; continue } // fill byte
            val length = u16be(image, at + 2)
            require(length >= 2 && at + 2 + length <= image.size) { "Malformed JPEG segment" }
            out += Segment(marker, at, at + 4, at + 2 + length)
            at += 2 + length
        }
        return out
    }

    private fun xmpSegment(image: ByteArray): Segment? = segments(image).firstOrNull {
        it.marker == 0xE1 && it.end - it.payloadStart >= xmpNamespace.size &&
            startsWith(image, it.payloadStart, xmpNamespace)
    }

    /** The standard XMP packet of a JPEG, or null. */
    fun readXmp(image: ByteArray): String? = xmpSegment(image)?.let {
        String(image, it.payloadStart + xmpNamespace.size,
            it.end - it.payloadStart - xmpNamespace.size, Charsets.UTF_8)
    }

    /**
     * Replaces the existing XMP segment with [packet]. Returns null (caller keeps the original
     * bytes) when there is none, when it would not fit one segment, or when it sits after an MPF
     * segment: growing it there would shift the offsets MPF uses to find an Ultra HDR gainmap.
     */
    fun replaceXmp(image: ByteArray, packet: String): ByteArray? {
        if (!validPacket(packet)) return null
        val all = segments(image)
        val index = all.indexOfFirst {
            it.marker == 0xE1 && it.end - it.payloadStart >= xmpNamespace.size &&
                startsWith(image, it.payloadStart, xmpNamespace)
        }
        if (index < 0) return null
        val mpfBefore = all.subList(0, index).any {
            it.marker == 0xE2 && startsWith(image, it.payloadStart, mpfNamespace)
        }
        if (mpfBefore) return null
        val payload = xmpNamespace + packet.toByteArray(Charsets.UTF_8)
        if (payload.size > MAX_SEGMENT_PAYLOAD) return null
        val segment = all[index]
        val out = ByteArrayOutputStream(image.size + payload.size)
        out.write(image, 0, segment.headerAt)
        out.write(0xFF); out.write(0xE1)
        out.write((payload.size + 2) shr 8); out.write((payload.size + 2) and 0xFF)
        out.write(payload)
        out.write(image, segment.end, image.size - segment.end)
        return out.toByteArray()
    }

    /** Inserts [packet] as a new XMP segment after the leading APP0/APP1 block. */
    fun insertXmp(image: ByteArray, packet: String): ByteArray? {
        check(readXmp(image) == null) { "JPEG already carries XMP" }
        if (!validPacket(packet)) return null
        val payload = xmpNamespace + packet.toByteArray(Charsets.UTF_8)
        if (payload.size > MAX_SEGMENT_PAYLOAD) return null
        val all = segments(image)
        var insertAt = 2
        for (s in all) { if (s.marker == 0xE0 || s.marker == 0xE1) insertAt = s.end else break }
        val out = ByteArrayOutputStream(image.size + payload.size + 4)
        out.write(image, 0, insertAt)
        out.write(0xFF); out.write(0xE1)
        out.write((payload.size + 2) shr 8); out.write((payload.size + 2) and 0xFF)
        out.write(payload)
        out.write(image, insertAt, image.size - insertAt)
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- XMP carry-over

    private const val RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
    private const val XMLNS = "http://www.w3.org/2000/xmlns/"
    private const val HDR = "http://ns.adobe.com/hdr-gain-map/1.0/"
    private const val CAMERA = "http://ns.google.com/photos/1.0/camera/"
    private const val CONTAINER = "http://ns.google.com/photos/1.0/container/"
    private const val ITEM = "http://ns.google.com/photos/1.0/container/item/"
    private const val NOTE = "http://ns.adobe.com/xmp/note/"

    // String input (not a byte stream) makes the XML grammar's case-sensitive DOCTYPE token
    // unambiguous. Reject every DTD, disable expansion, and prohibit any external resolution.
    // Avoid parser-specific features that are absent on Android's JAXP implementation.
    private fun parse(packet: String): Document? = runCatching {
        require(!packet.contains("<!DOCTYPE") && !packet.contains("<!ENTITY"))
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw SAXException("External XML entities forbidden") }
        val doc = builder.parse(InputSource(StringReader(packet)))
        check(doc.doctype == null)
        doc
    }.getOrNull()

    private fun rdf(doc: Document): Element? {
        val list = doc.getElementsByTagNameNS(RDF, "RDF")
        return if (list.length == 1) list.item(0) as? Element else null
    }

    fun validPacket(packet: String): Boolean = parse(packet)?.let { rdf(it) != null } == true

    private fun xml(node: Node): String = StringWriter().also { out ->
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes")
            setOutputProperty(OutputKeys.INDENT, "no")
        }.transform(DOMSource(node), StreamResult(out))
    }.toString()

    private fun elements(parent: Node): List<Element> =
        (0 until parent.childNodes.length).mapNotNull { parent.childNodes.item(it) as? Element }

    private fun layout(node: Node): Boolean = when (node.namespaceURI) {
        HDR, CONTAINER, ITEM -> true
        CAMERA -> node.localName.startsWith("MotionPhoto") || node.localName.startsWith("MicroVideo")
        NOTE -> node.localName == "HasExtendedXMP"
        else -> false
    }

    // Match expanded names, not producer-chosen prefixes. Preserve non-location EXIF/XMP.
    private fun location(node: Node): Boolean =
        node.namespaceURI == "http://ns.adobe.com/exif/1.0/" && node.localName.startsWith("GPS")

    private fun stripLayout(element: Element, keepLocation: Boolean) {
        val attrs = element.attributes
        for (i in attrs.length - 1 downTo 0) {
            val attr = attrs.item(i)
            if (layout(attr) || !keepLocation && location(attr)) element.removeAttributeNode(attr as org.w3c.dom.Attr)
        }
        for (child in elements(element)) {
            if (layout(child) || !keepLocation && location(child)) element.removeChild(child)
            else stripLayout(child, keepLocation)
        }
    }

    /** Null for malformed/unsafe XML; no malformed packet is reported as carried. */
    fun sanitizeForCarry(packet: String, keepLocation: Boolean = true): String? = runCatching {
        val doc = parse(packet) ?: return null
        val root = rdf(doc) ?: return null
        stripLayout(root, keepLocation)
        xml(doc).takeIf(::validPacket)
    }.getOrNull()

    private const val XMP_BASIC = "http://ns.adobe.com/xap/1.0/"
    private const val IPTC_EXT = "http://iptc.org/std/Iptc4xmpExt/2008-02-29/"

    /**
     * Drops the two properties the AI label sets ([AiEditXmp]) from every description, as an
     * attribute or a child element: XMP allows a property once per packet, and strict readers
     * reject the whole packet on a second one. Null when [packet] cannot be parsed.
     */
    fun withoutAiLabelProperties(packet: String): String? = runCatching {
        val doc = parse(packet) ?: return null
        val root = rdf(doc) ?: return null
        for (description in elements(root)) {
            for ((namespace, name) in listOf(XMP_BASIC to "CreatorTool", IPTC_EXT to "DigitalSourceType")) {
                description.removeAttributeNS(namespace, name)
                elements(description).filter { it.namespaceURI == namespace && it.localName == name }
                    .forEach { description.removeChild(it) }
            }
        }
        xml(doc).takeIf(::validPacket)
    }.getOrNull()

    /** Clone RDF children with their inherited namespace bindings before detaching them. */
    fun descriptions(sourcePacket: String): String? = runCatching {
        val doc = parse(sourcePacket) ?: return null
        val root = rdf(doc) ?: return null
        elements(root).joinToString("") { element ->
            val clone = element.cloneNode(true) as Element
            var ancestor: Node? = element.parentNode
            while (ancestor is Element) {
                val attrs = ancestor.attributes
                for (i in 0 until attrs.length) {
                    val attr = attrs.item(i)
                    if (attr.namespaceURI == XMLNS && !clone.hasAttributeNS(XMLNS, attr.localName))
                        clone.setAttributeNS(XMLNS, attr.nodeName, attr.nodeValue)
                }
                ancestor = ancestor.parentNode
            }
            xml(clone)
        }.takeIf { it.isNotBlank() && validPacket(packet(it)) }
    }.getOrNull()

    /** A minimal packet holding [body] (already-formed `rdf:Description` elements). */
    fun packet(body: String): String = buildString {
        append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>")
        append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">")
        append("<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">")
        append(body)
        append("</rdf:RDF></x:xmpmeta><?xpacket end=\"w\"?>")
    }

    /** Append well-formed detached RDF children to the encoder packet. */
    fun appendDescriptions(target: String, body: String): String? = runCatching {
        val targetDoc = parse(target) ?: return null
        val targetRdf = rdf(targetDoc) ?: return null
        val sourceDoc = parse(packet(body)) ?: return null
        val sourceRdf = rdf(sourceDoc) ?: return null
        for (child in elements(sourceRdf)) targetRdf.appendChild(targetDoc.importNode(child, true))
        xml(targetDoc).takeIf(::validPacket)
    }.getOrNull()

    // ---------------------------------------------------------------- Motion photos

    sealed class Motion {
        object None : Motion()
        /** The clip is the last [length] bytes of the file. */
        data class Clip(val length: Int, val presentationTimestampUs: Long) : Motion()
        data class Unsupported(val reason: String) : Motion()
    }

    private fun property(doc: Document, namespace: String, name: String): String? {
        val all = doc.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i) as Element
            if (el.hasAttributeNS(namespace, name)) return el.getAttributeNS(namespace, name)
            if (el.namespaceURI == namespace && el.localName == name) return el.textContent.trim()
        }
        return null
    }

    /** Motion layout is identified by expanded names, not producer-chosen prefixes. */
    fun motion(image: ByteArray): Motion {
        val xmp = readXmp(image)
        val doc = xmp?.let(::parse)
        if (doc != null && property(doc, CAMERA, "MotionPhoto") == "1") {
            val items = doc.getElementsByTagNameNS(CONTAINER, "Item")
            val video = (0 until items.length).map { items.item(it) as Element }.lastOrNull()
                ?: return Motion.Unsupported("motion flag without a container item")
            if (video.getAttributeNS(ITEM, "Semantic") != "MotionPhoto")
                return Motion.Unsupported("motion clip is not the last item")
            val padding = video.getAttributeNS(ITEM, "Padding").toIntOrNull() ?: 0
            if (padding != 0) return Motion.Unsupported("padded motion clip")
            val length = video.getAttributeNS(ITEM, "Length").toIntOrNull()
                ?: return Motion.Unsupported("motion clip without a length")
            return clipAt(image, length, property(doc, CAMERA, "MotionPhotoPresentationTimestampUs")?.toLongOrNull() ?: -1L)
        }
        if (doc != null && property(doc, CAMERA, "MicroVideo") == "1") {
            val length = property(doc, CAMERA, "MicroVideoOffset")?.toIntOrNull()
                ?: return Motion.Unsupported("micro video without offset")
            return clipAt(image, length, property(doc, CAMERA, "MotionPhotoPresentationTimestampUs")?.toLongOrNull() ?: -1L)
        }
        if (xmp != null && doc == null && (xmp.contains("MotionPhoto") || xmp.contains("MicroVideo")))
            return Motion.Unsupported("invalid motion XMP")
        if (indexOf(image, "MotionPhoto_Data".toByteArray(Charsets.US_ASCII)) >= 0)
            return Motion.Unsupported("Samsung motion trailer")
        return Motion.None
    }

    private fun clipAt(image: ByteArray, length: Int, timestampUs: Long): Motion {
        if (length <= 8 || length >= image.size) return Motion.Unsupported("clip length out of range")
        val start = image.size - length
        if (!startsWith(image, start + 4, "ftyp".toByteArray(Charsets.US_ASCII)))
            return Motion.Unsupported("clip does not start with an MP4 ftyp box")
        return Motion.Clip(length, timestampUs)
    }

    /** Descriptor for an appended clip of [length] bytes, as a stand-alone `rdf:Description`. */
    fun motionDescription(length: Int, timestampUs: Long, withDirectory: Boolean): String = buildString {
        append("<rdf:Description rdf:about=\"\"")
        append(" xmlns:GCamera=\"http://ns.google.com/photos/1.0/camera/\"")
        if (withDirectory) {
            append(" xmlns:Container=\"http://ns.google.com/photos/1.0/container/\"")
            append(" xmlns:Item=\"http://ns.google.com/photos/1.0/container/item/\"")
        }
        append(" GCamera:MotionPhoto=\"1\" GCamera:MotionPhotoVersion=\"1\"")
        append(" GCamera:MotionPhotoPresentationTimestampUs=\"").append(timestampUs).append('"')
        if (!withDirectory) { append("/>"); return@buildString }
        append("><Container:Directory><rdf:Seq>")
        append("<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"image/jpeg\"")
        append(" Item:Semantic=\"Primary\" Item:Length=\"0\" Item:Padding=\"0\"/></rdf:li>")
        append(motionItem(length))
        append("</rdf:Seq></Container:Directory></rdf:Description>")
    }

    private fun motionItem(length: Int) =
        "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"video/mp4\"" +
            " Item:Semantic=\"MotionPhoto\" Item:Length=\"$length\" Item:Padding=\"0\"/></rdf:li>"

    /**
     * Adds a motion clip of [length] bytes to an encoder-written packet (an Ultra HDR file
     * already lists Primary and GainMap in its own directory). Returns null when the packet has
     * a directory this code does not recognise, so the caller drops the clip instead of writing
     * two directories.
     */
    fun addMotionToPacket(target: String, length: Int, timestampUs: Long): String? = runCatching {
        val doc = parse(target) ?: return null
        val root = rdf(doc) ?: return null
        val directories = doc.getElementsByTagNameNS(CONTAINER, "Directory")
        if (directories.length == 0)
            return appendDescriptions(target, motionDescription(length, timestampUs, withDirectory = true))
        if (directories.length != 1) return null
        val dir = directories.item(0) as Element
        val seq = elements(dir).singleOrNull { it.namespaceURI == RDF && it.localName == "Seq" }
            ?: return null
        val li = doc.createElementNS(RDF, "rdf:li")
        li.setAttributeNS(XMLNS, "xmlns:rdf", RDF)
        li.setAttributeNS(RDF, "rdf:parseType", "Resource")
        val item = doc.createElementNS(CONTAINER, "Container:Item")
        item.setAttributeNS(XMLNS, "xmlns:Container", CONTAINER)
        item.setAttributeNS(XMLNS, "xmlns:Item", ITEM)
        item.setAttributeNS(ITEM, "Item:Mime", "video/mp4")
        item.setAttributeNS(ITEM, "Item:Semantic", "MotionPhoto")
        item.setAttributeNS(ITEM, "Item:Length", length.toString())
        item.setAttributeNS(ITEM, "Item:Padding", "0")
        li.appendChild(item)
        seq.appendChild(li)
        val extra = rdf(parse(packet(motionDescription(length, timestampUs, withDirectory = false))) ?: return null)
            ?: return null
        for (child in elements(extra)) root.appendChild(doc.importNode(child, true))
        xml(doc).takeIf(::validPacket)
    }.getOrNull()

    // ---------------------------------------------------------------- bytes

    private fun u8(b: ByteArray, at: Int) = b[at].toInt() and 0xFF
    private fun u16be(b: ByteArray, at: Int) = (u8(b, at) shl 8) or u8(b, at + 1)
    private fun startsWith(b: ByteArray, at: Int, prefix: ByteArray): Boolean =
        at >= 0 && at + prefix.size <= b.size && prefix.indices.all { b[at + it] == prefix[it] }
    private fun indexOf(b: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..b.size - needle.size) {
            for (j in needle.indices) if (b[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}
