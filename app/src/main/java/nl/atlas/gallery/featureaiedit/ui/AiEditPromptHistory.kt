package nl.atlas.gallery.featureaiedit.ui

import java.io.File
import java.io.IOException
import java.util.logging.Level
import java.util.logging.Logger
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64

internal const val AI_EDIT_PROMPT_HISTORY_FILE = "recent-prompts-v1"

/**
 * Only explicitly successful user-submitted prompts belong here. Caller supplies a file beneath
 * Context.noBackupFilesDir: prompts must never enter Android Auto Backup, preferences, telemetry,
 * provider configuration or the gallery catalog. No URIs, images, credentials or provider metadata.
 */
internal class AiEditPromptHistory(
    private val file: File,
    private val reportFailure: (String, Throwable) -> Unit = { operation, failure ->
        Logger.getLogger("AiEditPromptHistory").log(Level.WARNING, "Prompt history $operation failed", failure)
    }
) {
    private companion object {
        const val MAX_ENTRIES = 20
        const val MAX_PROMPT_CHARS = 16_384
        const val MAX_FILE_BYTES = 2_000_000L
    }

    fun entries(): List<String> = runCatching {
        if (!file.exists()) emptyList()
        else if (!file.isFile) throw IOException("Prompt history path is not a regular file")
        else if (file.length() > MAX_FILE_BYTES) emptyList()
        else file.readLines(Charsets.UTF_8).take(MAX_ENTRIES).mapIndexedNotNull { index, line ->
            runCatching {
                String(Base64.getUrlDecoder().decode(line), Charsets.UTF_8)
                    .takeIf { it.isNotBlank() && it.length <= MAX_PROMPT_CHARS }
            }.onFailure { reportFailure("decode line ${index + 1}", it) }.getOrNull()
        }.distinct()
    }.onFailure { reportFailure("read", it) }.getOrDefault(emptyList())

    fun record(prompt: String) {
        val value = prompt.trim().take(MAX_PROMPT_CHARS)
        if (value.isBlank()) return
        val next = (listOf(value) + entries().filterNot { it == value }).take(MAX_ENTRIES)
        val parent = file.parentFile ?: throw IOException("Prompt history directory is missing")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory)
            throw IOException("Could not create prompt history directory")
        val temporary = File(parent, file.name + ".tmp")
        try {
            temporary.writeText(next.joinToString("\n") {
                Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray(Charsets.UTF_8))
            } + "\n", Charsets.UTF_8)
            try {
                Files.move(temporary.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (failure: AtomicMoveNotSupportedException) {
                reportFailure("atomic move fallback", failure)
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

    fun clear(): Boolean {
        File(file.parentFile, file.name + ".tmp").delete()
        return !file.exists() || file.delete()
    }
}
