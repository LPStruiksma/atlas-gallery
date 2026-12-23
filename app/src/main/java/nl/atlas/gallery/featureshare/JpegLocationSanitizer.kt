package nl.atlas.gallery.featureshare

import nl.atlas.gallery.featureshare.ShareLocationSanitizer.OriginalLocation
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object JpegLocationSanitizer {
    class Invalid(message: String) : Exception(message)
    data class Copy(val bytes: ByteArray, val knowledge: OriginalLocation, val secondaryImageDropped: Boolean)

    private fun ByteArray.u(p: Int) = this[p].toInt() and 255
    private fun ByteArray.matches(start: Int, end: Int, text: String) =
        end - start >= text.length && text.indices.all { u(start + it) == text[it].code }

    private const val EXIF = "Exif\u0000\u0000"

    // Only fixed-size rendering headers, without thumbnails or arbitrary trailing metadata.
    private fun rendering(b: ByteArray, marker: Int, p: Int, end: Int) = when (marker) {
        0xe0 -> end - p == 14 && b.matches(p, end, "JFIF\u0000") && b.u(end - 2) == 0 && b.u(end - 1) == 0
        0xee -> end - p == 12 && b.matches(p, end, "Adobe")
        else -> false
    }

    fun clean(input: ByteArray): Copy {
        val out = ByteBuffer.allocate(input.size)
        var from = 0
        var location = OriginalLocation.UNKNOWN
        var secondary = false
        val end = walk(input) { marker, start, p, limit ->
            if (!rendering(input, marker, p, limit)) {
                out.put(input, from, start - from)
                from = limit
                when {
                    marker == 0xe1 && input.matches(p, limit, EXIF) -> {
                        val tiff = Tiff(input.copyOfRange(p + EXIF.length, limit))
                        val clean = tiff.rebuild()
                        if (tiff.location) location = OriginalLocation.PRESENT
                        out.put(input, start, p + EXIF.length - start).put(clean)
                    }
                    marker == 0xe1 && input.matches(p, limit, "Exif") ->
                        throw Invalid("JPEG malformed EXIF identifier at $p, APP1 ends at $limit")
                    marker == 0xe2 && input.matches(p, limit, "MPF\u0000") -> secondary = true
                    marker == 0xe1 || marker == 0xed -> location = OriginalLocation.PRESENT
                }
            }
        }
        out.put(input, from, end - from)
        if (end < input.size) secondary = true
        val bytes = if (out.hasRemaining()) out.array().copyOf(out.position()) else out.array()
        return Copy(bytes, location, secondary)
    }

    // Reparse the actual output, rejecting even unreferenced bytes in EXIF padding.
    fun verify(bytes: ByteArray) {
        val end = walk(bytes) { marker, start, p, limit ->
            if (marker == 0xe1 && bytes.matches(p, limit, EXIF)) {
                Tiff(bytes.copyOfRange(p + EXIF.length, limit)).verify()
            } else if (!rendering(bytes, marker, p, limit)) {
                throw Invalid("JPEG retains metadata marker FF${marker.toString(16)} at $start")
            }
        }
        if (end != bytes.size) throw Invalid("JPEG retains ${bytes.size - end} bytes after EOI at $end")
    }

    // Visit APPn and COM even between progressive scans. Stuffed FF and restart markers
    // are part of the compressed data. Stop at the primary EOI regardless of MP offsets.
    private fun walk(b: ByteArray, metadata: (Int, Int, Int, Int) -> Unit): Int {
        if (b.size < 2 || b.u(0) != 255 || b.u(1) != 0xd8) throw Invalid("JPEG missing SOI at 0")
        var pos = 2
        var frame = false
        var scanned = false
        var entropy = false
        var scanStart = -1
        while (pos < b.size) {
            val start = pos
            if (b.u(pos++) != 255) {
                if (entropy) continue
                throw Invalid("JPEG expected marker at $start, found ${b.u(start)}")
            }
            while (pos < b.size && b.u(pos) == 255) pos++
            if (pos == b.size) throw Invalid("JPEG truncated marker at $start before EOI")
            val marker = b.u(pos++)
            if (entropy && (marker == 0 || marker in 0xd0..0xd7)) continue
            if (entropy && start == scanStart) throw Invalid("JPEG empty scan at $start")
            entropy = false
            val context = "JPEG FF${marker.toString(16)} at $start"
            if (marker == 0xd9) {
                if (!scanned) throw Invalid("$context EOI before SOS")
                return pos
            }
            if (pos + 2 > b.size) throw Invalid("$context truncated length")
            val length = b.u(pos) * 256 + b.u(pos + 1)
            val limit = pos + length
            if (length < 2 || limit > b.size) throw Invalid("$context invalid length $length for size ${b.size}")
            val p = pos + 2
            when (marker) {
                in 0xe0..0xef, 0xfe -> metadata(marker, start, p, limit)
                in 0xc0..0xc2 -> {
                    if (frame || length < 11 || length != 8 + 3 * b.u(p + 5))
                        throw Invalid("$context duplicate or malformed SOF length $length")
                    frame = true
                }
                0xda -> {
                    if (!frame || length < 8 || length != 6 + 2 * b.u(p))
                        throw Invalid("$context invalid SOS length $length or missing SOF (frame=$frame)")
                    scanned = true
                    scanStart = limit
                    entropy = true
                }
                0xc4, 0xdb -> {
                    var table = p
                    do {
                        if (table >= limit) throw Invalid("$context missing table at $table")
                        val info = b.u(table++)
                        if ((info and 15) > 3 || (info ushr 4) > 1) throw Invalid("$context invalid table selector $info")
                        if (marker == 0xdb) {
                            table += if (info < 16) 64 else 128
                        } else {
                            if (table + 16 > limit) throw Invalid("$context truncated Huffman counts at $table")
                            val symbols = (table until table + 16).sumOf { b.u(it) }
                            if (symbols !in 1..256) throw Invalid("$context invalid Huffman symbol count $symbols")
                            table += 16 + symbols
                        }
                        if (table > limit) throw Invalid("$context table ends at $table beyond segment end $limit")
                    } while (table < limit)
                }
                0xdd -> if (length != 4) throw Invalid("$context invalid DRI length $length")
                else -> throw Invalid("$context unexpected or unsupported marker")
            }
            pos = limit
        }
        throw Invalid("JPEG missing EOI at $pos")
    }

    // Keep offsets stable but copy only live values into zeroed storage. Compact each
    // directory, leaving no GPS entry, thumbnail chain, private MakerNote or stale data.
    private class Tiff(private val data: ByteArray) {
        private val src = ByteBuffer.wrap(data)
        private val dst = ByteBuffer.allocate(data.size)
        private val used = BooleanArray(data.size)
        var location = false

        private fun short(p: Int) = src.getShort(p).toInt() and 65535
        private fun claim(p: Int, size: Int, what: String) {
            if (p < 0 || p > data.size - size) throw Invalid("EXIF $what offset $p length $size outside TIFF size ${data.size}")
            for (i in p until p + size) {
                if (used[i]) throw Invalid("EXIF $what overlaps another TIFF field at $i")
                used[i] = true
            }
        }

        private fun header() {
            claim(0, 8, "header")
            val order = when (short(0)) {
                0x4949 -> ByteOrder.LITTLE_ENDIAN
                0x4d4d -> ByteOrder.BIG_ENDIAN
                else -> throw Invalid("EXIF invalid byte order ${short(0)}")
            }
            src.order(order)
            dst.order(order)
            if (short(2) != 42) throw Invalid("EXIF invalid TIFF magic ${short(2)}")
        }

        fun rebuild(): ByteArray {
            header()
            dst.put(data, 0, 8)
            directory(src.getInt(4), 0)
            return dst.array()
        }

        // A separate acceptance pass checks the directory graph and all unclaimed
        // bytes directly. It shares bounds and type decoding, never the copy decisions.
        fun verify() {
            header()
            verifyDirectory(src.getInt(4), 0)
            for (p in data.indices) {
                if (!used[p] && data[p].toInt() != 0) throw Invalid("EXIF unreferenced data at TIFF offset $p")
            }
        }

        private fun verifyDirectory(offset: Int, kind: Int) {
            entries(offset, kind) { entry, tag, type, n, size, value, field ->
                when {
                    tag == GPS -> throw Invalid("EXIF retains GPS pointer in $field")
                    (kind == 0 && tag == PHOTO) || (kind == PHOTO && tag == INTEROP) -> {
                        if (type != 4 || n != 1) throw Invalid("EXIF malformed pointer in $field")
                        verifyDirectory(value, tag)
                    }
                    tag == 0x0112 -> if (type != 3 || n != 1 || short(entry + 8) !in 1..8)
                        throw Invalid("EXIF invalid orientation in $field")
                    !standard(tag, kind) -> throw Invalid("EXIF retains unsafe $field")
                }
                for (i in size until 4) {
                    if (data[entry + 8 + i].toInt() != 0) throw Invalid("EXIF nonzero padding in $field")
                }
            }
            val next = src.getInt(offset + 2 + short(offset) * 12)
            if (next != 0) throw Invalid("EXIF IFD at $offset retains next directory $next")
        }

        private fun entries(
            offset: Int, kind: Int,
            visit: (Int, Int, Int, Int, Int, Int, String) -> Unit,
        ) {
            val label = "IFD ${kind.toString(16)} at $offset"
            claim(offset, 2, label)
            val count = short(offset)
            claim(offset + 2, 12 * count + 4, label)
            val tags = mutableSetOf<Int>()
            repeat(count) { index ->
                val entry = offset + 2 + index * 12
                val tag = short(entry)
                val field = "$label tag ${tag.toString(16)} at $entry"
                if (!tags.add(tag)) throw Invalid("EXIF duplicate $field")
                val type = short(entry + 2)
                val n = src.getInt(entry + 4)
                val width = when (type) {
                    1, 2, 6, 7 -> 1
                    3, 8 -> 2
                    4, 9, 11 -> 4
                    5, 10, 12 -> 8
                    else -> throw Invalid("EXIF $field invalid type $type")
                }
                if (n < 0 || n > data.size / width) throw Invalid("EXIF $field invalid count $n for type $type")
                val size = n * width
                val value = src.getInt(entry + 8)
                if (size > 4) claim(value, size, field)
                visit(entry, tag, type, n, size, value, field)
            }
        }

        private fun directory(offset: Int, kind: Int) {
            var kept = 0
            entries(offset, kind) { entry, tag, type, n, size, value, field ->
                if (kind == GPS) return@entries
                when (tag) {
                    GPS, PHOTO, INTEROP -> {
                        if (type != 4 || n != 1 || (tag == PHOTO && kind != 0) || (tag == INTEROP && kind != PHOTO))
                            throw Invalid("EXIF $field invalid IFD pointer type=$type count=$n value=$value")
                        directory(value, tag)
                        if (tag == GPS) {
                            location = true
                            return@entries
                        }
                    }
                    0x02bc, 0x83bb, 0x8649 -> { // embedded XMP, IPTC and Photoshop
                        location = true
                        return@entries
                    }
                    0x0112 -> if (type != 3 || n != 1 || short(entry + 8) !in 1..8)
                        throw Invalid("EXIF $field invalid orientation type=$type count=$n value=${short(entry + 8)}")
                    else -> if (!standard(tag, kind)) return@entries
                }
                val target = offset + 2 + 12 * kept++
                data.copyInto(dst.array(), target, entry, entry + 8 + minOf(size, 4))
                if (size > 4) data.copyInto(dst.array(), value, value, value + size)
            }
            if (kind != GPS) dst.putShort(offset, kept.toShort())
        }

        // Standard descriptive and capture fields. Exclude opaque nested containers,
        // vendor extensions and offsets into image data outside the retained graph.
        private fun standard(tag: Int, kind: Int): Boolean = when (tag) {
            1, 2, in 0x1000..0x1002 -> kind == INTEROP
            in 0x0100..0x0103, 0x0106, in 0x010d..0x0110, 0x0115, 0x011a, 0x011b, 0x011c,
            0x0128, 0x012d, 0x0131, 0x0132, 0x013b, 0x013e, 0x013f, in 0x0211..0x0214,
            0x8298, 0x829a, 0x829d, 0x8822, 0x8824, 0x8827, 0x8828, in 0x8830..0x8835,
            0x9000, 0x9003, 0x9004, in 0x9010..0x9012, 0x9101, 0x9102, in 0x9201..0x920a,
            0x9214, 0x9286, in 0x9290..0x9292, in 0x9400..0x9405, in 0xa000..0xa004,
            0xa20b, 0xa20c, in 0xa20e..0xa210, 0xa214, 0xa215, 0xa217, in 0xa300..0xa302,
            in 0xa401..0xa40c, 0xa420, in 0xa430..0xa435, 0xa460, 0xa461, 0xa462, 0xa500 -> true
            else -> false
        }

        companion object {
            const val GPS = 0x8825
            const val PHOTO = 0x8769
            const val INTEROP = 0xa005
        }
    }
}
