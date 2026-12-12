package nl.atlas.gallery.featuresharedalbums.adapter

import android.content.ContentResolver
import android.net.Uri
import nl.atlas.gallery.featuresharedalbums.Diagnostic
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest

internal class SelectionFailure(val diagnostic: Diagnostic) :
    IllegalStateException(diagnostic.toString())

internal class SelectedBytes(val reference: String, val mime: String, val bytes: ByteArray) {
    override fun toString() = "SelectedBytes"
}
internal fun interface SelectedReader {
    fun read(reference: String): SelectedBytes
}

internal class ResolverSelectedReader(
    private val resolver: ContentResolver,
    selected: Map<String, Uri>
) : SelectedReader {
    private val selected = selected.toMap()

    override fun read(reference: String): SelectedBytes {
        val uri = selected[reference] ?: throw failure("Selected reference is not registered")
        if (uri.scheme != ContentResolver.SCHEME_CONTENT)
            throw failure("Selected reference is not a content URI")
        try {
            val mime = resolver.getType(uri) ?: throw IOException("Selected content has no MIME type")
            // Actual resolver open enforces effective Android access, including
            // app-owned content that needs no separate temporary grant.
            val bytes = resolver.openInputStream(uri)?.use { stream ->
                val result = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    // Match the merged synthetic provider's 8 MiB per-item limit.
                    if (result.size() + n > 8 * 1024 * 1024)
                        throw IOException("Selected content exceeds provider per-item capacity")
                    result.write(buffer, 0, n)
                }
                result.toByteArray()
            } ?: throw IOException("Content resolver returned no readable stream")
            return SelectedBytes(reference, mime, bytes)
        } catch (error: Exception) {
            throw SelectionFailure(Diagnostic.from(mapOf(
                "reason" to (error.message ?: error.javaClass.name),
                "trace" to error.stackTraceToString()
            ), setOf(uri.toString(), uri.path.orEmpty())))
        }
    }
}

private fun failure(reason: String) =
    SelectionFailure(Diagnostic.from(mapOf("reason" to reason), emptySet()))

internal class SelectedContent(private val reader: SelectedReader) {
    internal class Binding internal constructor(internal val entries: List<Entry>)
    internal class Entry internal constructor(val reference: String, val mime: String, val digest: ByteArray)

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun read(reference: String): SelectedBytes {
        val selected = reader.read(reference)
        if (selected.reference != reference) throw failure("Selected reader substituted a reference")
        if (selected.mime !in setOf("image/png", "image/jpeg", "video/mp4"))
            throw failure("Selected MIME type is unsupported by the current synthetic provider: " + selected.mime)
        if (selected.bytes.isEmpty()) throw failure("Selected content is empty")
        return selected
    }

    fun submit(references: List<String>): Binding {
        if (references.isEmpty() || references.distinct().size != references.size ||
            references.any { it.isBlank() }) throw failure("Selection must contain distinct nonempty references")
        return Binding(references.map { reference ->
            val selected = read(reference)
            Entry(reference, selected.mime, digest(selected.bytes))
        })
    }

    // Read every selected reference again before producing any transport payload.
    // Changed bytes cannot silently become a different canonical command on retry.
    fun transfer(binding: Binding): List<SelectedBytes> = binding.entries.map { entry ->
        val selected = read(entry.reference)
        if (selected.mime != entry.mime || !digest(selected.bytes).contentEquals(entry.digest))
            throw failure("Selected content changed between submission and transfer")
        selected
    }
}
