package nl.atlas.gallery.featuresharedalbums.adapter

import android.content.ContentResolver
import android.net.Uri
import nl.atlas.gallery.featuresharedalbums.Diagnostic
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Collections

internal class SelectionFailure(val diagnostic: Diagnostic) :
    IllegalStateException(diagnostic.toString())

internal class SelectedStream(val reference: String, val mime: String, val input: InputStream,
                              val sensitive: Set<String> = emptySet())
internal fun interface SelectedReader {
    fun read(reference: String): SelectedStream
}

private fun selectionError(reference: String, error: Exception, sensitive: Set<String>, offset: Long) =
    SelectionFailure(Diagnostic.from(mapOf("reference" to reference, "offset" to offset.toString(),
        "reason" to (error.message ?: error.javaClass.name), "trace" to error.stackTraceToString()), sensitive))

internal class ResolverSelectedReader(
    private val resolver: ContentResolver,
    selected: Map<String, Uri>
) : SelectedReader {
    private val selected = selected.toMap()

    override fun read(reference: String): SelectedStream {
        val uri = selected[reference] ?: throw IOException("Selected reference is not registered")
        val sensitive = setOf(uri.toString(), uri.path.orEmpty(), uri.encodedPath.orEmpty(), uri.query.orEmpty())
        try {
            if (uri.scheme != ContentResolver.SCHEME_CONTENT)
                throw IOException("Selected reference is not a content URI")
            val mime = resolver.getType(uri) ?: throw IOException("Selected content has no MIME type")
            val input = resolver.openInputStream(uri) ?: throw IOException("Content resolver returned no readable stream")
            return SelectedStream(reference, mime, input, sensitive)
        } catch (error: Exception) {
            throw selectionError(reference, error, sensitive, 0)
        }
    }
}

private const val PIECE = 64 * 1024
private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
internal fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this).hex()

internal class SelectedContent(private val reader: SelectedReader) {
    internal class Binding(entries: List<Entry>) {
        val entries: List<Entry> = Collections.unmodifiableList(entries.toList())
    }
    internal class Entry(val reference: String, val mime: String, val length: Long, val digest: String,
                         pieces: List<String>) {
        private val hashes = pieces.toList()
        fun matches(index: Int, hash: String) = hashes.getOrNull(index) == hash
    }

    fun submit(references: List<String>): Binding {
        if (references.isEmpty() || references.distinct().size != references.size ||
            references.any { !it.matches(Regex("[a-zA-Z0-9._~-]{1,128}")) })
            throw SelectionFailure(Diagnostic.from(mapOf("reason" to "Expected distinct opaque selected references"), emptySet()))
        return Binding(references.map { scan(it) })
    }

    fun verify(binding: Binding) {
        binding.entries.forEach { scan(it.reference, it) }
    }

    // Verify complete submission pieces before copying into a possibly unrelated
    // provider grid. No byte from a failed piece can reach the send callback.
    fun transfer(entry: Entry, grid: Int, received: List<LongRange>, send: (Long, ByteArray) -> Unit) {
        var offset = 0L
        var filled = 0
        var chunk: ByteArray? = null
        val ranges = received.iterator()
        var range = if (ranges.hasNext()) ranges.next() else null
        scan(entry.reference, entry) { piece, count ->
            var start = 0
            while (start < count) {
                val length = minOf(grid.toLong(), entry.length - offset).toInt()
                val n = minOf(length - filled, count - start)
                if (range?.contains(offset) != true) {
                    val bytes = chunk ?: ByteArray(length).also { chunk = it }
                    piece.copyInto(bytes, filled, start, start + n)
                    if (filled + n == length) send(offset, bytes)
                }
                filled += n
                start += n
                if (filled == length) {
                    offset += length
                    filled = 0
                    chunk = null
                    if (offset > (range?.last ?: Long.MAX_VALUE))
                        range = if (ranges.hasNext()) ranges.next() else null
                }
            }
        }
    }

    private fun scan(reference: String, expected: Entry? = null,
                     consume: (ByteArray, Int) -> Unit = { _, _ -> }): Entry {
        var offset = 0L
        var sensitive = emptySet<String>()
        try {
            val source = reader.read(reference)
            sensitive = source.sensitive
            return source.input.use { input ->
                require(source.reference == reference) { "Selected reader substituted a reference" }
                require(source.mime in setOf("image/png", "image/jpeg", "video/mp4")) { "Unsupported MIME: ${source.mime}" }
                require(expected == null || source.mime == expected.mime) { "Selected MIME changed to ${source.mime}" }
                val whole = MessageDigest.getInstance("SHA-256")
                val piece = MessageDigest.getInstance("SHA-256")
                val hashes = mutableListOf<String>()
                val buffer = ByteArray(PIECE)
                val owned = ByteArray(PIECE)
                while (true) {
                    var n = 0
                    while (n < buffer.size) {
                        val read = input.read(buffer, n, buffer.size - n)
                        if (read < 0) break
                        if (read == 0) throw IOException("Selected stream made no progress")
                        n += read
                    }
                    if (n == 0) break
                    // The reader has seen buffer. Hash and release only our own snapshot.
                    buffer.copyInto(owned, endIndex = n)
                    whole.update(owned, 0, n)
                    piece.update(owned, 0, n)
                    val hash = piece.digest().hex()
                    if (expected == null) hashes.add(hash)
                    else require(expected.matches((offset / PIECE).toInt(), hash)) { "Selected content or length changed" }
                    consume(owned, n)
                    offset += n
                }
                require(offset > 0) { "Selected content is empty" }
                val digest = whole.digest().hex()
                require(expected == null || (offset == expected.length && digest == expected.digest)) {
                    "Selected content or length changed, read $offset bytes"
                }
                expected ?: Entry(reference, source.mime, offset, digest, hashes)
            }
        } catch (stop: TransferStopped) {
            throw stop
        } catch (error: SelectionFailure) {
            val fields = error.diagnostic.entries.toMap() + ("reference" to reference)
            throw SelectionFailure(Diagnostic.from(fields, sensitive))
        } catch (error: Exception) {
            throw selectionError(reference, error, sensitive, offset)
        }
    }
}
