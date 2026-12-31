package nl.atlas.gallery.featurepeople.groups

import java.io.File
import java.io.IOException
import java.util.Base64

/**
 * PEOPLE-GROUPS-2 (#2548): the associations the owner said no to, per person, so that Atlas does not offer
 * them again. Folded words, app-private, beside the associations themselves. Losing it costs one
 * more question, so a file that cannot be read is logged and started again.
 *
 * Every function blocks: never on the main thread. [file] null keeps it in memory.
 */
class DeclinedAssociations(private val file: File?, private val log: (String, Throwable) -> Unit = { _, _ -> }) {
    private var held: Map<String, Set<String>>? = null

    @Synchronized fun of(person: String): Set<String> = current()[person].orEmpty()

    @Synchronized fun add(person: String, labels: Collection<String>) {
        if (labels.isEmpty()) return
        write(current() + (person to of(person) + labels.map(::groupLabelKey)))
    }

    /** Whoever is gone, or new under a key that was used before. */
    @Synchronized fun forget(people: Set<String>) {
        if (current().keys.any(people::contains)) write(current() - people)
    }

    private fun current(): Map<String, Set<String>> = held ?: (try {
        file?.takeIf { it.exists() }?.readLines().orEmpty().let { lines ->
            require(lines.isEmpty() || lines.first() == HEADER) { "Unsupported header: ${lines.first()}" }
            lines.drop(1).filter { it.isNotEmpty() }.associate { line ->
                val fields = line.split('\t').map { String(Base64.getUrlDecoder().decode(it)) }
                fields.first() to fields.drop(1).toSet()
            }
        }
    } catch (error: Exception) {
        log("The declined associations cannot be read; Atlas may ask again", error)
        emptyMap()
    }).also { held = it }

    private fun write(next: Map<String, Set<String>>) {
        held = next
        if (file == null) return
        val part = File(file.path + ".part")
        try {
            file.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Cannot create ${it.path}") }
            part.writeText(next.toSortedMap().entries.joinToString("\n", "$HEADER\n", "\n") { (person, labels) ->
                (listOf(person) + labels.sorted()).joinToString("\t") { Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray()) }
            })
            if (!part.renameTo(file)) throw IOException("Cannot replace ${file.path}")
        } catch (error: Exception) {
            log("The declined associations cannot be saved; Atlas may ask again after a restart", error)
        } finally { part.delete() }
    }

    companion object {
        private const val HEADER = "atlas-association-declined-v1"
        fun inFilesDir(filesDir: File, log: (String, Throwable) -> Unit) =
            DeclinedAssociations(filesDir.resolve("people/association-declined-v1.txt"), log)
    }
}
