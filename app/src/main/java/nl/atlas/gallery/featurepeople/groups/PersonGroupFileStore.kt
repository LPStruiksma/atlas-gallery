package nl.atlas.gallery.featurepeople.groups

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64

/**
 * App-private, versioned storage for owner-written relationships and group memberships.
 * The caller supplies a file within the app's private filesDir, never shared storage.
 * No names, face embeddings or media URIs are stored here.
 */
class PersonGroupFileStore(private val file: File) {
    companion object {
        fun inFilesDir(filesDir: File) =
            PersonGroupFileStore(filesDir.resolve("people/person-groups-v1.txt"))
    }

    fun read(): PersonGroupState {
        if (!file.exists()) return PersonGroupState()
        return PersonGroupCodec.decode(file.readText(StandardCharsets.UTF_8))
    }

    /** A failed write never deletes the existing file; the caller must surface the error. */
    fun write(state: PersonGroupState) = writeWhole(file, PersonGroupCodec.encode(state))

    /** What a change in People does to these labels, in a file beside them. */
    internal val journal = PersonGroupJournalFile(file.resolveSibling(file.nameWithoutExtension + "-journal.txt"))
}

/** Replace the prior snapshot atomically on filesystems supporting atomic rename. */
internal fun writeWhole(file: File, text: String) {
    val parent = file.absoluteFile.parentFile
        ?: throw IOException("Group file has no parent: ${file.path}")
    if (!parent.isDirectory && !parent.mkdirs()) {
        throw IOException("Cannot create private group directory: ${parent.path}")
    }
    val tmp = File.createTempFile(".person-groups-", ".tmp", parent)
    try {
        tmp.outputStream().use {
            it.write(text.toByteArray(StandardCharsets.UTF_8))
            it.fd.sync()
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}

/** Strict decoding: never turn a corrupt snapshot into an empty state and silently lose data. */
object PersonGroupCodec {
    private const val HEADER = "atlas-person-groups-v1"
    private const val END = "end\t"
    private const val NONE = "-"
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    private fun token(value: String): String =
        encoder.encodeToString(value.toByteArray(StandardCharsets.UTF_8))
    private fun untoken(value: String): String =
        String(decoder.decode(value), StandardCharsets.UTF_8)

    fun encode(state: PersonGroupState): String = buildString {
        append(HEADER).append('\n')
        for ((key, membership) in state.members.toSortedMap()) {
            require(key.isNotBlank() && key.none(Character::isISOControl)) {
                "Invalid person key for persistence"
            }
            append(token(key)).append('\t')
            append(membership.relationship?.let(::token) ?: NONE).append('\t')
            require(membership.groups.map(::groupLabelKey).distinct().size == membership.groups.size) {
                "Duplicate normalized group label for person key: $key"
            }
            append(membership.groups.size)
            for (group in membership.groups.sorted()) append('\t').append(token(group))
            append('\n')
        }
        append(END).append(state.members.size).append('\n')
    }

    fun decode(encoded: String): PersonGroupState {
        val lines = encoded.removeSuffix("\n").split('\n')
        require(lines.firstOrNull() == HEADER) { "Unsupported person-group file header" }
        val result = linkedMapOf<String, PersonGroups>()
        for ((index, line) in lines.drop(1).withIndex()) {
            if (index == lines.size - 2 && line.startsWith(END)) {
                val count = line.removePrefix(END)
                require(count == result.size.toString()) {
                    "Person-group count $count does not match ${result.size} entries"
                }
                return PersonGroupState(result)
            }
            require(line.isNotEmpty()) { "Empty person-group entry at line ${index + 2}" }
            try {
                val fields = line.split('\t')
                require(fields.size >= 3) { "Expected at least 3 tab-separated fields, got ${fields.size}" }
                val count = fields[2].toInt()
                require(count >= 0 && fields.size == count + 3) {
                    "Group count $count does not match ${fields.size - 3} group tokens"
                }
                val key = untoken(fields[0])
                require(key.isNotBlank() && key.none(Character::isISOControl)) {
                    "Invalid persisted person key"
                }
                val relation = if (fields[1] == NONE) null else untoken(fields[1])
                val groups = fields.drop(3).map(::untoken)
                require(groups.size == groups.toSet().size) { "Duplicate group label" }
                require(groups.map(::groupLabelKey).distinct().size == groups.size) {
                    "Duplicate normalized group label"
                }
                require(result.put(key, PersonGroups(relation, groups.toSet())) == null) {
                    "Duplicate person key"
                }
            } catch (e: RuntimeException) {
                throw IllegalArgumentException("Invalid person-group entry at line ${index + 2}: ${e.message}", e)
            }
        }
        throw IllegalArgumentException("Missing person-group end count")
    }
}
