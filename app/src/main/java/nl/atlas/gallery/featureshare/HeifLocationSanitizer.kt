package nl.atlas.gallery.featureshare

import java.nio.ByteBuffer
import nl.atlas.gallery.featureshare.ShareLocationSanitizer.OriginalLocation

/** Still HEIF only. Repack from image extents so deleted items, padding and old offsets cannot leak. */
internal object HeifLocationSanitizer {
    data class Copy(val bytes: ByteArray, val knowledge: OriginalLocation)
    private data class Item(val type: String, val hidden: Int)
    private data class Ref(val kind: String, val from: Int, val targets: List<Int>)
    private data class Span(val start: Int, val end: Int)
    private data class Graph(
        val primary: Int,
        val items: Map<Int, Item>,
        val refs: List<Ref>,
        val properties: List<Span>,
        val associations: Map<Int, List<Int>>,
        val locations: Map<Int, List<Span>>,
    )

    private class Reader(val data: ByteArray, val type: String, val start: Int, val end: Int) {
        var pos = start
        val left get() = end - pos

        fun number(width: Int): Int {
            require(width in 0..8 && width <= left) { "$type at $pos needs $width bytes, remaining $left" }
            var value = 0L
            repeat(width) {
                value = value * 256 + (data[pos++].toInt() and 255)
                require(value <= Int.MAX_VALUE) { "$type unsigned value exceeds Int range at $pos ($value)" }
            }
            return value.toInt()
        }

        fun code(): String {
            require(left >= 4) { "$type truncated fourcc at $pos, remaining $left" }
            return String(data, pos, 4, Charsets.ISO_8859_1).also { pos += 4 }
        }

        fun full(max: Int = 0, flags: Int = 0): Int {
            val version = number(1)
            val bits = number(3)
            require(version <= max && bits <= flags) { "$type at $start version=$version flags=$bits" }
            return version
        }

        fun done() = require(left == 0) { "$type has $left unexpected bytes at $pos" }

        fun boxes(allowed: Set<String>): List<Reader> = buildList {
            while (left > 0) {
                val at = pos
                val size = number(4)
                val kind = code()
                require(kind in allowed) { "$type unsupported box $kind at $at" }
                require(type != "ipco" || size >= 8) { "ipco $kind unsupported size=$size at $at" }
                val length = when (size) {
                    0 -> end - at
                    1 -> number(8)
                    else -> size
                }
                require(length in (pos - at)..(end - at)) {
                    "$type/$kind at $at length=$length exceeds bounds header=${pos - at} end=$end"
                }
                add(Reader(data, kind, pos, at + length))
                pos = at + length
            }
        }
    }

    private fun List<Reader>.one(type: String): Reader {
        val matches = filter { it.type == type }
        require(matches.size == 1) { "expected one $type box, found ${matches.size}" }
        return matches.single()
    }

    private fun Reader.items(verifying: Boolean): Map<Int, Item> {
        val count = number(if (full(1) == 0) 2 else 4)
        val entries = boxes(setOf("infe"))
        require(entries.size == count) { "iinf count=$count actual=${entries.size}" }
        val items = linkedMapOf<Int, Item>()
        for (entry in entries) with(entry) {
            val version = full(3, 1)
            require(version >= 2) { "infe version $version lacks item type at $start" }
            val id = number(if (version == 2) 2 else 4)
            val protection = number(2)
            val kind = code()
            require(id > 0 && id !in items && protection == 0) {
                "infe id=$id duplicate=${id in items} protection=$protection"
            }
            require(kind in setOf("hvc1", "grid", "Exif", "mime")) { "unsupported infe $id type $kind" }
            require(left > 0 && data[end - 1].toInt() == 0) { "unterminated infe $id at $pos" }
            if (verifying) require(left == 1) { "output infe $id has $left bytes of item name or extension data" }
            if (kind == "mime") {
                while (pos < end && data[pos++].toInt() != 0) Unit
                val at = pos
                while (pos < end && data[pos].toInt() != 0) pos++
                val mime = String(data, at, pos - at, Charsets.US_ASCII)
                require(mime in setOf("application/rdf+xml", "application/xml", "text/xml", "application/xmp+xml")) {
                    "infe $id unsupported metadata MIME type '$mime' at $at"
                }
            }
            // Drop entire metadata items, including private tags, nested previews and item names.
            items[id] = Item(kind, data[start + 3].toInt())
        }
        return items
    }

    private fun Reader.localReferences(): Int {
        val dref = boxes(setOf("dref")).one("dref")
        dref.full()
        val count = dref.number(4)
        val entries = dref.boxes(setOf("url "))
        require(entries.size == count) { "dref count=$count actual=${entries.size}" }
        for (entry in entries) {
            entry.full(flags = 1)
            require(data[entry.start + 3].toInt() == 1) { "external dref url at ${entry.start}" }
            entry.done()
        }
        return count
    }

    private fun Reader.locations(
        items: Set<Int>, media: List<Reader>, inline: Reader?, localReferences: Int,
    ): Map<Int, List<Span>> {
        val version = full(2)
        val sizes = number(2)
        val offset = sizes ushr 12
        val length = (sizes ushr 8) and 15
        val base = (sizes ushr 4) and 15
        val index = sizes and 15
        require(listOf(offset, length, base, index).all { it == 0 || it == 4 || it == 8 } &&
            (version > 0 || index == 0)) { "iloc version=$version unsupported field sizes ${sizes.toString(16)}" }
        val width = if (version == 2) 4 else 2
        val result = mutableMapOf<Int, List<Span>>()
        repeat(number(width)) {
            val id = number(width)
            val method = if (version == 0) 0 else number(2)
            val reference = number(2)
            val local = reference == 0 || (method == 0 && reference <= localReferences)
            require(id in items && id !in result && local && (method == 0 || method == 1 && inline != null)) {
                "iloc item=$id known=${id in items} duplicate=${id in result} method=$method idat=${inline != null} data_reference_index=$reference"
            }
            val origin = number(base).toLong() + if (method == 1) inline!!.start else 0
            val count = number(2)
            require(count > 0 && length > 0) { "iloc item=$id extent_count=$count length_size=$length" }
            result[id] = List(count) {
                val idx = number(index)
                val at = origin + number(offset)
                val size = number(length)
                val limit = at + size
                val valid = if (method == 1) limit <= inline!!.end else media.any { at >= it.start && limit <= it.end }
                require(idx == 0 && size > 0 && valid) {
                    "iloc item=$id extent=$it index=$idx method=$method invalid range [$at,$limit)"
                }
                Span(at.toInt(), limit.toInt())
            }
        }
        done()
        require(result.keys == items) { "iloc missing items ${items - result.keys}" }
        var previous = 0
        for (span in result.values.flatten().sortedBy { it.start }) {
            require(span.start >= previous) { "iloc overlap $span with preceding extent ending at $previous" }
            previous = span.end
        }
        return result
    }

    private fun Reader.references(items: Map<Int, Item>): List<Ref> {
        val width = if (full(1) == 0) 2 else 4
        return boxes(setOf("dimg", "thmb", "cdsc", "auxl")).map { ref ->
            val from = ref.number(width)
            val targets = List(ref.number(2)) { ref.number(width) }
            ref.done()
            require(from in items && targets.isNotEmpty() && targets.all { it in items && it != from }) {
                "iref ${ref.type} invalid item reference $from -> $targets"
            }
            Ref(ref.type, from, targets)
        }
    }

    private fun Reader.iccProfile(verifying: Boolean): Int {
        val origin = pos
        val available = left
        require(available >= 132) { "invalid ICC header at $origin length=$available" }
        val size = number(4)
        require(size in 132..available && (!verifying || size == available) &&
            String(data, origin + 36, 4, Charsets.US_ASCII) == "acsp") {
            "invalid ICC header at $origin declared=$size length=$available"
        }
        pos = origin + 128
        val count = number(4)
        require(count <= (size - 132) / 12) { "ICC tag count=$count exceeds profile at $origin" }
        repeat(count) {
            val tag = code()
            val offset = number(4)
            val length = number(4)
            require(tag != "XMP " && offset >= 132 + count * 12 && length in 8..(size - offset)) {
                "unsupported ICC tag '$tag' offset=$offset length=$length at $origin"
            }
        }
        return origin + size
    }

    // Property spans include the fourcc and validated payload. Recompute the size on write.
    private fun Reader.property(verifying: Boolean): Span {
        val expected = when (type) {
            "ispe" -> 12
            "irot", "imir" -> 1
            "clap" -> 32
            "pasp" -> 8
            "clli" -> 4
            "mdcv" -> 24
            "pixi" -> { full(); 5 + number(1) }
            "colr" -> {
                when (val profile = code()) {
                    "nclx" -> 11
                    "prof", "rICC" -> return Span(start - 4, iccProfile(verifying))
                    else -> throw IllegalArgumentException("opaque colr profile $profile at $start")
                }
            }
            "hvcC" -> {
                require(left >= 23) { "hvcC at $start truncated length=$left" }
                pos += 22
                repeat(number(1)) {
                    val kind = number(1) and 63
                    require(kind in 32..34) { "hvcC unsupported NAL type $kind at $pos" }
                    repeat(number(2)) {
                        val size = number(2)
                        require(size in 2..left && ((data[pos].toInt() and 126) shr 1) == kind) {
                            "hvcC invalid NAL type=$kind length=$size at $pos"
                        }
                        pos += size
                    }
                }
                done()
                end - start
            }
            else -> error("unexpected property $type")
        }
        require(end - start == expected) { "$type at $start expected $expected bytes, got ${end - start}" }
        return Span(start - 4, end)
    }

    private fun Reader.associations(ids: Set<Int>, count: Int): Map<Int, List<Int>> {
        val width = if (full(1, 1) == 0) 2 else 4
        val wide = data[start + 3].toInt() == 1
        val result = linkedMapOf<Int, List<Int>>()
        repeat(number(4)) {
            val id = number(width)
            require(id in ids && id !in result) { "ipma unknown or duplicate item $id at $pos" }
            result[id] = List(number(1)) {
                val value = if (wide) number(2) else number(1).let { (it and 127) or ((it and 128) shl 8) }
                require((value and 32767) <= count) { "ipma item $id association $value exceeds $count properties" }
                value
            }
        }
        done()
        return result
    }

    private fun parse(bytes: ByteArray, verifying: Boolean): Graph {
        val top = Reader(bytes, "HEIF", 0, bytes.size).boxes(setOf("ftyp", "meta", "mdat", "free", "skip", "sefd"))
        val trailers = top.filter { it.type == "sefd" }
        require(trailers.size <= 1) { "HEIF duplicate sefd count=${trailers.size}" }
        trailers.firstOrNull()?.let {
            require(it == top.last()) { "HEIF sefd must be last, payload at ${it.start}" }
        }
        val brands = top.one("ftyp")
        require(top.first() == brands && brands.left >= 8 && brands.left % 4 == 0) {
            "invalid ftyp position=${brands.start} length=${brands.left}"
        }
        val meta = top.one("meta")
        meta.full()
        val children = meta.boxes(setOf("hdlr", "pitm", "iinf", "iloc", "iref", "iprp", "idat", "dinf", "free"))
        for ((type, entries) in children.groupBy { it.type }) {
            require(type == "free" || entries.size == 1) { "meta duplicate $type count=${entries.size}" }
        }
        val handler = children.one("hdlr")
        handler.full()
        handler.number(4)
        val kind = handler.code()
        require(kind == "pict" && handler.left >= 12) { "hdlr type=$kind remaining=${handler.left}" }
        val pitm = children.one("pitm")
        val primary = pitm.number(if (pitm.full(1) == 0) 2 else 4)
        pitm.done()
        val items = children.one("iinf").items(verifying)
        val images = items.filterValues { it.type == "grid" || it.type == "hvc1" }
        require(primary in images) { "pitm $primary does not name an image" }
        val media = top.filter { it.type == "mdat" }
        val localReferences = children.find { it.type == "dinf" }?.localReferences() ?: 0
        val locations = children.one("iloc").locations(items.keys, media, children.find { it.type == "idat" }, localReferences)
        val refs = children.find { it.type == "iref" }?.references(items).orEmpty()
        for (ref in refs) {
            require(ref.targets.all { it in images } && (ref.from in images) == (ref.kind != "cdsc")) {
                "iref incompatible item types for $ref"
            }
        }
        val iprp = children.one("iprp").boxes(setOf("ipco", "ipma"))
        val properties = iprp.one("ipco").boxes(setOf("ispe", "pixi", "hvcC", "irot", "imir",
            "colr", "clap", "pasp", "clli", "mdcv")).map { it.property(verifying) }
        val associations = iprp.one("ipma").associations(items.keys, properties.size)
        if (verifying) {
            require(brands.left == 16 && handler.left == 13 && bytes[handler.end - 1].toInt() == 0) {
                "output ftyp length=${brands.left} hdlr trailing length=${handler.left}"
            }
            require(items == images) { "metadata items survived: ${items.keys - images.keys}" }
            require(top.map { it.type } == listOf("ftyp", "mdat", "meta") &&
                children.none { it.type == "free" || it.type == "idat" || it.type == "dinf" }) { "unexpected output storage boxes" }
            var cursor = media.single().start
            for ((id, spans) in locations) {
                require(spans.size == 1 && spans.single().start == cursor) { "output iloc item=$id expected offset=$cursor got $spans" }
                cursor = spans.single().end
            }
            require(cursor == media.single().end) { "unclaimed mdat bytes after $cursor" }
        }
        return Graph(primary, items, refs, properties, associations, locations)
    }

    private fun ByteBuffer.box(type: String, body: ByteBuffer.() -> Unit) {
        val at = position()
        putInt(0)
        put(type.toByteArray())
        body()
        putInt(at, position() - at)
    }

    private fun rebuild(source: ByteArray, graph: Graph): ByteArray {
        val images = graph.items.filterValues { it.type == "hvc1" || it.type == "grid" }
        val refs = graph.refs.filter { it.from in images }
        val associations = graph.associations.filterKeys { it in images }
        val payload = images.keys.sumOf { id -> graph.locations.getValue(id).sumOf { it.end - it.start } }
        // Fixed-width version 2 iloc and version 3 infe allow the original 32-bit item IDs.
        val size = 24L + 8 + payload + 12 + 33 + 16 + 16 + images.size * 23L +
            18 + images.size * 18L + (if (refs.isEmpty()) 0 else 12) +
            refs.sumOf { 14L + 4L * it.targets.size } + 16 +
            graph.properties.sumOf { 4 + it.end - it.start } + 16 + associations.values.sumOf { 5L + 2L * it.size }
        require(size <= ShareLocationSanitizer.MAX_BYTES) { "rebuilt HEIF size=$size exceeds ${ShareLocationSanitizer.MAX_BYTES}" }
        val out = ByteBuffer.allocate(size.toInt())
        val extents = linkedMapOf<Int, Span>()
        out.box("ftyp") {
            put(source, 8, 4)
            putInt(0)
            put("mif1".toByteArray())
            put(if (String(source, 8, 4) == "heix") "heix".toByteArray() else "heic".toByteArray())
        }
        out.box("mdat") {
            for (id in images.keys) {
                val start = position()
                for (span in graph.locations.getValue(id)) put(source, span.start, span.end - span.start)
                extents[id] = Span(start, position())
            }
        }
        out.box("meta") {
            putInt(0)
            box("hdlr") { putLong(0); put("pict".toByteArray()); put(ByteArray(13)) }
            box("pitm") { putInt(1 shl 24); putInt(graph.primary) }
            box("iinf") {
                putInt(1 shl 24)
                putInt(images.size)
                for ((id, item) in images) box("infe") {
                    putInt((3 shl 24) or item.hidden)
                    putInt(id)
                    putShort(0)
                    put(item.type.toByteArray())
                    put(0)
                }
            }
            box("iloc") {
                putInt(2 shl 24)
                putShort(0x4400)
                putInt(images.size)
                for ((id, span) in extents) {
                    putInt(id)
                    putInt(0)
                    putShort(1)
                    putInt(span.start)
                    putInt(span.end - span.start)
                }
            }
            if (refs.isNotEmpty()) box("iref") {
                putInt(1 shl 24)
                for (ref in refs) box(ref.kind) {
                    putInt(ref.from)
                    putShort(ref.targets.size.toShort())
                    for (target in ref.targets) putInt(target)
                }
            }
            box("iprp") {
                box("ipco") {
                    for (span in graph.properties) {
                        putInt(4 + span.end - span.start)
                        put(source, span.start, span.end - span.start)
                    }
                }
                box("ipma") {
                    putInt((1 shl 24) or 1)
                    putInt(associations.size)
                    for ((id, values) in associations) {
                        putInt(id)
                        put(values.size.toByte())
                        for (value in values) putShort(value.toShort())
                    }
                }
            }
        }
        require(!out.hasRemaining()) { "HEIF writer left ${out.remaining()} unfilled bytes" }
        return out.array()
    }

    // Check the contiguous output independently of the source extent layout. In particular,
    // a HEVC SEI unit can carry user data even when the item table contains only images.
    private fun verifyPayloads(copy: ByteArray, graph: Graph) {
        val dependencies = graph.refs.filter { it.kind == "dimg" }.groupBy { it.from }
        for ((id, item) in graph.items) {
            val span = graph.locations.getValue(id).single()
            val payload = Reader(copy, "${item.type} item $id", span.start, span.end)
            val links = dependencies[id].orEmpty()
            if (item.type == "grid") {
                val version = payload.number(1)
                val flags = payload.number(1)
                val tiles = (payload.number(1) + 1) * (payload.number(1) + 1)
                require(version == 0 && flags in 0..1 && payload.left == 4 + flags * 4) {
                    "grid $id version=$version flags=$flags dimension bytes=${payload.left}"
                }
                require(links.size == 1 && links.single().targets.size == tiles &&
                    links.single().targets.all { graph.items.getValue(it).type == "hvc1" }) {
                    "grid $id expected $tiles coded tiles, found $links"
                }
                continue
            }
            require(links.isEmpty()) { "coded item $id has derived image references $links" }
            val configs = graph.associations[id].orEmpty().map { it and 32767 }.filter { it > 0 }
                .map { graph.properties[it - 1] }
                .filter { String(copy, it.start, 4, Charsets.US_ASCII) == "hvcC" }
            require(configs.size == 1) { "hvc1 item $id has ${configs.size} hvcC configurations" }
            val width = (copy[configs.single().start + 4 + 21].toInt() and 3) + 1
            var hasSlice = false
            while (payload.left > 0) {
                val size = payload.number(width)
                require(size in 2..payload.left) {
                    "hvc1 item $id invalid NAL length=$size at ${payload.pos} remaining=${payload.left}"
                }
                val kind = (copy[payload.pos].toInt() and 126) shr 1
                require(kind in 0..9 || kind in 16..21 || kind in 32..37) {
                    "hvc1 item $id unsupported NAL type $kind at ${payload.pos}"
                }
                if (kind < 32) hasSlice = true
                payload.pos += size
            }
            require(hasSlice) { "hvc1 item $id has no coded slice" }
        }
    }

    private fun verify(source: ByteArray, before: Graph, copy: ByteArray) {
        val after = parse(copy, verifying = true)
        verifyPayloads(copy, after)
        val images = before.items.filterValues { it.type !in setOf("Exif", "mime") }
        require(after.primary == before.primary && after.items == images) { "changed HEIF primary or image item table" }
        require(after.refs == before.refs.filter { it.kind != "cdsc" }) { "changed HEIF image references" }
        require(after.associations == before.associations.filterKeys { it in images }) { "changed HEIF property associations" }
        require(after.properties.size == before.properties.size) { "changed ipco property count" }

        fun compare(label: String, spans: List<Span>, result: Span) {
            var next = result.start
            for (span in spans) for (i in span.start until span.end) {
                require(next < result.end && source[i] == copy[next]) { "$label differs at input=$i output=$next" }
                next++
            }
            require(next == result.end) { "$label unexpected trailing bytes at $next" }
        }
        before.properties.forEachIndexed { index, span ->
            compare("ipco property ${index + 1}", listOf(span), after.properties[index])
        }
        for (id in images.keys) {
            compare("image $id", before.locations.getValue(id), after.locations.getValue(id).single())
        }
    }

    fun sanitize(source: ByteArray): Copy {
        val graph = parse(source, verifying = false)
        val copy = rebuild(source, graph)
        verify(source, graph, copy)
        val removed = graph.items.values.any { it.type == "Exif" || it.type == "mime" }
        return Copy(copy, if (removed) OriginalLocation.PRESENT else OriginalLocation.UNKNOWN)
    }
}
