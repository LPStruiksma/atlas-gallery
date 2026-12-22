package nl.atlas.gallery.featureshare

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.zip.CRC32

/** Standalone, non-publishing still-image location sanitizer for #1514. */
class ShareLocationSanitizer(private val root: File) {
    data class Identity(
        val uri: String, val rowId: Long?, val size: Long?, val modified: Long?,
        val generation: Long?, val declaredMime: String?, val provenanceKnown: Boolean,
    )
    data class SourceRevision(val identity: Identity, val inputSha256: String)
    enum class OriginalLocation { PRESENT, ABSENT, UNKNOWN }
    enum class Format { JPEG, PNG, WEBP, HEIC, HEIF, UNKNOWN }
    fun interface Cancel { fun canceled(): Boolean }
    interface Source {
        fun identity(): Identity
        fun open(): InputStream
    }

    class VerifiedHandle internal constructor(val file: File) : Closeable {
        fun open(): InputStream = file.inputStream()
        override fun close() { file.delete() }
    }
    sealed interface Result {
        data class Verified(
            val mime: String, val size: Long, val sha256: String, val source: SourceRevision,
            val originalLocation: OriginalLocation, val handle: VerifiedHandle,
            val secondaryImageDropped: Boolean = false,
        ) : Result
        data class Declined(val format: Format, val reason: String) : Result
        data object Stale : Result
        data object Canceled : Result
        data object Oversize : Result
        data class Failed(val diagnostic: String) : Result
    }

    fun sanitize(source: Source, cancel: Cancel = Cancel { false }): Result {
        var input: File? = null
        var output: File? = null
        try {
            cleanupOrphans()
            val before = source.identity()
            if (!verifiable(before)) return Result.Declined(Format.UNKNOWN, "source identity/provenance is unavailable")
            root.mkdirs()
            input = File(root, "work-${UUID.randomUUID()}.input")
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            source.open().use { src -> input.outputStream().use { dst ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (cancel.canceled()) throw CancellationException()
                    val n = src.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    count += n
                    if (count > MAX_BYTES) return Result.Oversize
                    digest.update(buf, 0, n); dst.write(buf, 0, n)
                }
            } }
            if (before.size != count) return Result.Failed("short read/size mismatch: expected=${before.size} actual=$count")
            val after = source.identity()
            if (before != after) return Result.Stale
            if (cancel.canceled()) return Result.Canceled
            val bytes = input.readBytes()
            val format = sniff(bytes)
            val transformed = when (format) {
                Format.PNG -> sanitizePng(bytes)
                Format.WEBP -> sanitizeWebp(bytes)
                Format.JPEG -> JpegLocationSanitizer.clean(bytes).let {
                    Transform("image/jpeg", it.bytes, it.knowledge, it.secondaryImageDropped)
                }
                Format.HEIC, Format.HEIF -> try {
                    val copy = HeifLocationSanitizer.sanitize(bytes)
                    Transform(if (format == Format.HEIC) "image/heic" else "image/heif", copy.bytes, copy.knowledge)
                } catch (e: IllegalArgumentException) {
                    return Result.Declined(format, e.stackTraceToString())
                }
                Format.UNKNOWN -> return Result.Declined(format, "unrecognized container signature")
            }
            val isHeif = format == Format.HEIC || format == Format.HEIF
            val mimeMatches = if (isHeif) before.declaredMime in setOf("image/heic", "image/heif")
                else transformed.mime == before.declaredMime
            if (!mimeMatches) {
                return Result.Declined(format, "declared MIME does not match bytes: declared=${before.declaredMime} sniffed=${transformed.mime}")
            }
            // HEIF verifies the rebuilt graph and image bytes against the original before returning.
            if (!isHeif) verify(transformed.bytes, format)
            if (cancel.canceled()) return Result.Canceled
            output = File(root, "verified-${UUID.randomUUID()}.bin")
            output.writeBytes(transformed.bytes)
            output.setReadOnly()
            val outDigest = sha256(transformed.bytes)
            val revision = SourceRevision(before, hex(digest.digest()))
            val handle = VerifiedHandle(output)
            output = null
            return Result.Verified(transformed.mime, transformed.bytes.size.toLong(), outDigest, revision, transformed.knowledge, handle, transformed.secondaryImageDropped)
        } catch (e: JpegLocationSanitizer.Invalid) {
            return Result.Declined(Format.JPEG, e.stackTraceToString())
        } catch (_: CancellationException) {
            return Result.Canceled
        } catch (t: Throwable) {
            return Result.Failed("${t.javaClass.name}: ${t.message}\n${t.stackTraceToString()}")
        } finally {
            input?.delete(); output?.delete()
        }
    }

    private data class Transform(val mime: String, val bytes: ByteArray, val knowledge: OriginalLocation, val secondaryImageDropped: Boolean = false)
    private fun sanitizePng(b: ByteArray): Transform {
        val chunks = pngChunks(b)
        if (chunks.first().type != "IHDR" || chunks.last().type != "IEND") error("invalid PNG ordering")
        val unsafe = setOf("eXIf", "tEXt", "zTXt", "iTXt")
        val known = chunks.any { it.type in unsafe }
        val kept = chunks.filter { it.type !in unsafe && it.type in PNG_SAFE }
        if (kept.none { it.type == "IDAT" }) error("PNG has no image data")
        return Transform("image/png", PNG_SIG + kept.flatMap { it.raw.asIterable() }.toByteArray(), if (known) OriginalLocation.PRESENT else OriginalLocation.UNKNOWN)
    }

    private fun sanitizeWebp(b: ByteArray): Transform {
        val chunks = webpChunks(b)
        if (chunks.any { it.first == "ANIM" || it.first == "ANMF" }) error("animated WebP is unsupported")
        if (chunks.count { it.first == "VP8 " || it.first == "VP8L" } != 1) error("WebP must contain one still payload")
        val removed = chunks.any { it.first == "EXIF" || it.first == "XMP " }
        val kept = chunks.filter { it.first in setOf("VP8 ", "VP8L", "ICCP", "ALPH") }
        val body = kept.flatMap { it.second.asIterable() }.toByteArray()
        val out = "RIFF".ascii() + le32(body.size + 4) + "WEBP".ascii() + body
        return Transform("image/webp", out, if (removed) OriginalLocation.PRESENT else OriginalLocation.UNKNOWN)
    }

    private data class PngChunk(val type: String, val raw: ByteArray)
    private fun pngChunks(b: ByteArray): List<PngChunk> {
        require(b.size >= 20 && b.copyOfRange(0, 8).contentEquals(PNG_SIG))
        val out = mutableListOf<PngChunk>(); var p = 8
        while (p < b.size) {
            require(p + 12 <= b.size); val n = be32(b, p); require(n >= 0 && p + 12L + n <= b.size)
            val end = p + 12 + n; val type = String(b, p + 4, 4, Charsets.US_ASCII)
            val crc = CRC32().apply { update(b, p + 4, n + 4) }.value.toInt()
            require(crc == be32(b, p + 8 + n)); out += PngChunk(type, b.copyOfRange(p, end)); p = end
            if (type == "IEND") { require(p == b.size); break }
        }
        return out
    }

    private fun webpChunks(b: ByteArray): List<Pair<String, ByteArray>> {
        require(b.size >= 20 && String(b, 0, 4) == "RIFF" && String(b, 8, 4) == "WEBP")
        require(le32(b, 4) + 8 == b.size); val out = mutableListOf<Pair<String, ByteArray>>(); var p = 12
        while (p < b.size) { require(p + 8 <= b.size); val n = le32(b, p + 4); require(n >= 0 && p + 8L + n + (n and 1) <= b.size)
            val end = p + 8 + n + (n and 1); out += String(b, p, 4) to b.copyOfRange(p, end); p = end }
        return out
    }

    /** Independent acceptance walk: only explicitly safe carriers may remain. */
    private fun verify(b: ByteArray, format: Format) {
        when (format) {
            Format.PNG -> require(pngChunks(b).all { it.type in PNG_SAFE })
            Format.WEBP -> require(webpChunks(b).all { it.first in setOf("VP8 ", "VP8L", "ICCP", "ALPH") })
            Format.JPEG -> JpegLocationSanitizer.verify(b)
            else -> error("not verifiable")
        }
    }
    private fun cleanupOrphans() { root.listFiles()?.filter { it.name.startsWith("work-") }?.forEach(File::delete) }
    private fun verifiable(i: Identity) = i.uri.isNotBlank() && i.rowId != null && i.size != null && i.size in 1..MAX_BYTES && i.modified != null && i.declaredMime != null && i.provenanceKnown
    private fun sniff(b: ByteArray): Format = when {
        b.size >= 8 && b.copyOfRange(0, 8).contentEquals(PNG_SIG) -> Format.PNG
        b.size >= 12 && String(b, 0, 4) == "RIFF" && String(b, 8, 4) == "WEBP" -> Format.WEBP
        b.size >= 3 && b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() -> Format.JPEG
        b.size >= 12 && String(b, 4, 4) == "ftyp" -> when (String(b, 8, 4)) {
            "heic", "heix" -> Format.HEIC
            "heif", "mif1" -> Format.HEIF
            else -> Format.UNKNOWN
        }
        else -> Format.UNKNOWN
    }
    companion object {
        const val MAX_BYTES = 67_108_864L
        private val PNG_SIG = byteArrayOf(137.toByte(),80,78,71,13,10,26,10)
        private val PNG_SAFE = setOf("IHDR", "PLTE", "IDAT", "IEND", "iCCP", "sRGB", "gAMA", "cHRM", "pHYs", "tRNS")
        private fun String.ascii() = toByteArray(Charsets.US_ASCII)
        private fun be32(b: ByteArray, p: Int) = (b[p].toInt() and 255 shl 24) or (b[p+1].toInt() and 255 shl 16) or (b[p+2].toInt() and 255 shl 8) or (b[p+3].toInt() and 255)
        private fun le32(b: ByteArray, p: Int) = (b[p].toInt() and 255) or (b[p+1].toInt() and 255 shl 8) or (b[p+2].toInt() and 255 shl 16) or (b[p+3].toInt() and 255 shl 24)
        private fun le32(n: Int) = byteArrayOf(n.toByte(), (n ushr 8).toByte(), (n ushr 16).toByte(), (n ushr 24).toByte())
        private fun sha256(b: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(b))
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
