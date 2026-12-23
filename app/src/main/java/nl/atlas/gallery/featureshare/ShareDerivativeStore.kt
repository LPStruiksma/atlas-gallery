package nl.atlas.gallery.featureshare

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.FileVisitResult
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * #1124 SHARE-1A-P: private store behind [ShareDerivativeProvider].
 *
 * Holds immutable, already-sanitized still-image derivatives that ATLAS itself
 * publishes for a share. The store is not a sanitizer: callers must pass bytes
 * they have independently verified (consumer #1123). It never sees, copies or
 * names an original. Pure Kotlin (no Android types) so the JVM tests exercise the
 * exact class the provider uses; the clock, boot identity and revocation are
 * injected by the provider.
 *
 * Lifetime: a hard [TTL_MS] from atomic publication, measured only on the
 * elapsed-realtime clock of the boot that published it. A changed or unreadable
 * boot identity, elapsed time below the publication sample, a corrupt or
 * missing record, or arithmetic overflow all make an entry ineligible. There is
 * no wall-clock fallback. [resolve] is the single eligibility predicate used by
 * every provider data and MIME path, so expiry denies a fresh read even before
 * cleanup has removed the files.
 *
 * Layout under [root] (an app-private cache subtree):
 *  - `staging/<stage id>.part`: bytes being written; never resolvable.
 *  - `committed/<sha256(token)>.tok`: the token alone, kept so an entry whose
 *    record is lost or corrupt can still be revoked before its files go.
 *  - `committed/<sha256(token)>.bin`: the derivative bytes.
 *  - `committed/<sha256(token)>.rec`: the record; its atomic rename is publication.
 * File names carry a digest of the token, never the token, a source path or an
 * original name.
 *
 * No symlinks: [root], `staging` and `committed` must be real directories and
 * every payload, record and token file a regular file, checked without following
 * links. A link anywhere in the layout fails closed (storage failure, entry
 * ineligible); cleanup deletes a stray link itself, never its target.
 *
 * Quota: an admitted stage keeps its reservation until its writer has returned
 * and its part file is gone. Bytes of files that could not be deleted keep
 * counting toward [MAX_TOTAL_BYTES] until a later cleanup removes them.
 *
 * Revocation: an entry is revoked only under its own token (key-verified) before
 * its files are deleted. A failed revocation keeps the files for a retry. Every
 * failure is kept as a [Failure] (operation, reason, exception class, message,
 * stack, token text replaced) and passed to the failure listener.
 */
class ShareDerivativeStore(
    private val root: File,
    private val clock: ElapsedClock,
    private val boot: BootIdentity,
    private val revoker: (token: String) -> Unit,
    private val random: SecureRandom = SecureRandom(),
    private val failureListener: (Failure) -> Unit = {},
    /** Reads attributes without following links (injectable so tests can force a stat error). */
    private val attributeReader: (Path) -> BasicFileAttributes = { path ->
        Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    },
) {
    fun interface ElapsedClock { fun elapsedRealtimeMs(): Long }

    /** The persisted boot identity (`Settings.Global.BOOT_COUNT`), or null if unreadable. */
    fun interface BootIdentity { fun bootCount(): Int? }

    enum class BudgetLimit { COUNT, BYTES }

    sealed interface StageResult {
        class Staged(val stage: Stage) : StageResult
        /** The combined count or byte cap is full. No eviction, no partial entry. */
        data class BudgetExhausted(val limit: BudgetLimit) : StageResult
        /** The single image is larger than [MAX_ITEM_BYTES] (or empty). */
        data object Oversize : StageResult
        /** Not an allowlisted still-image container type (video is unsupported). */
        data object Unsupported : StageResult
        data class StorageFailure(val reason: String) : StageResult
    }

    sealed interface CommitResult {
        class Published(val token: String, val mime: String, val size: Long) : CommitResult
        data class StorageFailure(val reason: String) : CommitResult
    }

    /**
     * One admitted, uncommitted stage. Only this process's publisher holds it; the
     * store accepts only the exact instance it admitted (identity, not value).
     * No `internal` members: Kotlin mangles those per variant, which would break
     * the debug/shareProof class-equivalence proof.
     */
    class Stage(val id: String, val mime: String, val size: Long)

    /** A committed, currently eligible entry. */
    class Entry(
        val token: String,
        val mime: String,
        val size: Long,
        val bootCount: Int,
        val publishedElapsedMs: Long,
        val deadlineElapsedMs: Long,
        val file: File,
    ) {
        val displayName: String get() = "share." + EXTENSIONS.getValue(mime)
    }

    /** One full failure record. The token text never appears in it. */
    class Failure(
        val operation: String,
        val reason: String,
        val exceptionClass: String?,
        val message: String?,
        val stack: String?,
    ) {
        override fun toString(): String =
            "share-store $operation: $reason" + (exceptionClass?.let { " ($it: $message)" } ?: "") +
                (stack?.let { "\n$it" } ?: "")
    }

    private val lock = Any()
    private val staging = File(root, "staging")
    private val committed = File(root, "committed")
    private val stages = LinkedHashMap<String, Stage>()
    private val written = HashSet<String>()
    private val writing = HashSet<String>()
    private val cancelRequested = HashSet<String>()
    /** Key to token for every entry this process published. */
    private val issued = HashMap<String, String>()
    private val failures = ArrayDeque<Failure>()
    private var droppedFailures = 0
    private var recovered = false
    /** Something could not be revoked, deleted or measured; cleanup must run again. */
    private var retryPending = false

    /** Admits one still image of [size] bytes and type [mime] under the quota. */
    fun stage(mime: String, size: Long): StageResult = synchronized(lock) {
        val ext = EXTENSIONS[mime] ?: return StageResult.Unsupported
        if (ext.isEmpty()) return StageResult.Unsupported
        if (size <= 0 || size > MAX_ITEM_BYTES) return StageResult.Oversize
        val failure = recoverLocked() ?: cleanupLocked()
        if (failure != null) return StageResult.StorageFailure(failure)
        val usage = usageLocked() ?: return StageResult.StorageFailure("usage-unknown")
        if (usage.count + 1 > MAX_ENTRIES) return StageResult.BudgetExhausted(BudgetLimit.COUNT)
        if (usage.bytes + size > MAX_TOTAL_BYTES) return StageResult.BudgetExhausted(BudgetLimit.BYTES)
        val id = hex(ByteArray(16).also(random::nextBytes))
        val stage = Stage(id, mime, size)
        stages[id] = stage
        StageResult.Staged(stage)
    }

    /**
     * Writes exactly [Stage.size] bytes from [source] into the stage. Reading
     * stops at size + 1 so an oversized source cannot exceed the reservation.
     * Returns null on success, otherwise the failure reason (the stage is then canceled).
     */
    fun write(stage: Stage, source: InputStream): String? {
        synchronized(lock) {
            if (stages[stage.id] !== stage || stage.id in written || stage.id in writing ||
                stage.id in cancelRequested
            ) {
                return "stage-invalid"
            }
            layoutLocked()?.let { return it }
            // The reservation stays held until this writer returns (see cancel).
            writing += stage.id
        }
        val part = File(staging, stage.id + ".part")
        var reason: String? = null
        var fatal: Throwable? = null
        try {
            var total = 0L
            // CREATE_NEW never follows or reuses an existing name (link or file).
            FileChannel.open(part.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (synchronized(lock) { stage.id in cancelRequested }) break
                    val n = source.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > stage.size) break
                    val chunk = ByteBuffer.wrap(buffer, 0, n)
                    while (chunk.hasRemaining()) out.write(chunk)
                }
                out.force(true)
            }
            if (total != stage.size) reason = "size-mismatch"
        } catch (e: Throwable) {
            // Any exception from the channel or the supplied stream ends this
            // writer; the stage is always finalized below.
            synchronized(lock) { failLocked("write", "write-failed", e) }
            reason = "write-failed:" + e.javaClass.simpleName + ":" + e.message
            if (e !is Exception) fatal = e
        }
        synchronized(lock) {
            writing -= stage.id
            if ((stage.id in cancelRequested || stages[stage.id] !== stage) && fatal == null &&
                (reason == null || reason == "size-mismatch")
            ) {
                reason = "stage-canceled"
            }
            if (reason != null) {
                cancelRequested -= stage.id
                if (deleteLocked(part, "write-abandon")) close(stage) else retainLocked(stage)
            } else {
                written += stage.id
            }
        }
        fatal?.let { throw it }
        return reason
    }

    /** Atomically publishes a fully written stage under a fresh random token. */
    fun commit(stage: Stage): CommitResult = synchronized(lock) {
        if (stages[stage.id] !== stage || stage.id !in written) {
            return CommitResult.StorageFailure("stage-invalid")
        }
        val part = File(staging, stage.id + ".part")
        fun abandon(reason: String): CommitResult {
            if (deleteLocked(part, "commit-abandon")) close(stage) else retainLocked(stage)
            return CommitResult.StorageFailure(reason)
        }
        layoutLocked()?.let { return abandon(it) }
        if (regularSize(part) != stage.size) return abandon("stage-missing")
        val bootCount = boot.bootCount() ?: return abandon("boot-unavailable")
        val published = clock.elapsedRealtimeMs()
        if (published < 0) return abandon("clock-invalid")
        val deadline = try {
            Math.addExact(published, TTL_MS)
        } catch (e: ArithmeticException) {
            return abandon("deadline-overflow")
        }
        var token: String? = null
        for (attempt in 0 until 4) {
            val candidate = ENCODER.encodeToString(ByteArray(TOKEN_BYTES).also(random::nextBytes))
            val key = key(candidate)
            // Reject duplicates without overwriting; never reuse a token.
            if (key in issued || listOf("rec", "bin", "tok").any { exists(File(committed, "$key.$it")) }) continue
            token = candidate
            break
        }
        if (token == null) return abandon("token-collision")
        val key = key(token)
        issued[key] = token
        val tok = File(committed, "$key.tok")
        val bin = File(committed, "$key.bin")
        val rec = File(committed, "$key.rec")
        val tmp = File(committed, "$key.rec.tmp")
        val record = Record(token, stage.mime, stage.size, bootCount, published, deadline)
        try {
            writeNew(tok, token + "\n")
            if (!part.renameTo(bin)) throw IOException("publish move failed")
            writeNew(tmp, record.encode())
            if (!tmp.renameTo(rec)) throw IOException("record rename failed")
        } catch (e: IOException) {
            failLocked("commit", "publish-failed", e, token)
            // Nothing was handed out yet, so there is no grant to revoke.
            for (f in listOf(tmp, rec, bin, tok)) deleteLocked(f, "commit-rollback")
            issued.remove(key)
            return abandon("publish-failed:" + e.javaClass.simpleName + ":" + scrub(e.message, token))
        }
        close(stage)
        CommitResult.Published(token, stage.mime, stage.size)
    }

    /**
     * Cancels an uncommitted stage; it never becomes resolvable. A stage whose
     * writer is still running keeps its reservation until that writer returns
     * and its part file is deleted.
     */
    fun cancel(stage: Stage) {
        synchronized(lock) {
            if (stages[stage.id] !== stage) return
            if (stage.id in writing) {
                cancelRequested += stage.id
                return
            }
            if (deleteLocked(File(staging, stage.id + ".part"), "cancel")) close(stage) else retainLocked(stage)
        }
    }

    /**
     * The single eligibility predicate for every read and MIME path. Reads and
     * validates the persisted record on each call. An ineligible committed
     * entry is revoked and removed before this returns null.
     */
    fun resolve(token: String): Entry? = synchronized(lock) {
        if (!isCanonicalToken(token)) return null
        if (recoverLocked() != null) return null
        if (layoutLocked() != null) return null
        val key = key(token)
        val rec = File(committed, "$key.rec")
        val bin = File(committed, "$key.bin")
        val tok = File(committed, "$key.tok")
        if (!exists(rec) && !exists(bin) && !exists(tok)) {
            // Nothing stored under this key. Provider callers reach here only
            // with an exact grant (or as ATLAS / legacy mediated getType), so a
            // grant for a token whose files are gone (for example after all of
            // its metadata was lost) is revoked now. Revoking an ungranted URI
            // is a no-op.
            if (!revokeLocked(token)) retryPending = true
            return null
        }
        val record = readRecord(rec)
        val entry = record?.takeIf { it.token == token }?.let { eligible(it, bin, boot.bootCount(), clock.elapsedRealtimeMs()) }
        if (entry == null) {
            // The requested token is the one whose key names these files; a
            // record copied from another entry never redirects revocation.
            removeLocked(key, token)
        }
        entry
    }

    /** Removes every ineligible committed entry and abandoned stage. Returns the number removed. */
    fun cleanup(): Int = synchronized(lock) {
        val before = committedKeys()?.size ?: 0
        retryPending = false
        val failure = recoverLocked() ?: cleanupLocked()
        if (failure != null) {
            retryPending = true
            failLocked("cleanup", failure, null)
            return 0
        }
        before - (committedKeys()?.size ?: 0)
    }

    /** Failure records kept so far (oldest first) and how many older ones were dropped. */
    fun failures(): Pair<List<Failure>, Int> = synchronized(lock) { failures.toList() to droppedFailures }

    /** Records a failure from outside the store (provider background tasks, open). */
    fun reportFailure(operation: String, reason: String, error: Throwable?) =
        synchronized(lock) { failLocked(operation, reason, error) }

    /** Milliseconds until the earliest committed deadline, or null if none. */
    /**
     * Milliseconds until cleanup must run next: the earliest committed deadline,
     * or [RETRY_DELAY_MS] while anything awaits a retry (a failed revocation,
     * deletion or measurement, a stray, or an entry without a readable record),
     * whichever is sooner. Null only when nothing is stored and nothing is pending.
     */
    fun nextDeadlineDelayMs(): Long? = synchronized(lock) {
        if (layoutLocked() != null) return RETRY_DELAY_MS
        val now = clock.elapsedRealtimeMs()
        val keys = committedKeys() ?: return RETRY_DELAY_MS
        val records = keys.map { readRecord(File(committed, "$it.rec")) }
        val deadline = records.mapNotNull { it?.deadline }.minOrNull()?.let { (it - now).coerceAtLeast(0) }
        val strays = (committed.listFiles()?.any { KEY_FILE.matchEntire(it.name) == null } ?: true) ||
            (staging.listFiles()?.any { it.name.removeSuffix(".part") !in stages } ?: true)
        val pending = retryPending || strays || records.any { it == null }
        if (pending) minOf(deadline ?: RETRY_DELAY_MS, RETRY_DELAY_MS) else deadline
    }

    /** True while a retry is pending (see [nextDeadlineDelayMs]). */
    fun retryPending(): Boolean = synchronized(lock) { retryPending }

    /** Persisted publication evidence for a committed token, read back from disk. */
    fun persistedRecord(token: String): Record? = synchronized(lock) {
        if (!isCanonicalToken(token) || layoutLocked() != null) return null
        readRecord(File(committed, key(token) + ".rec"))?.takeIf { it.token == token }
    }

    /** Count of committed records plus active stages, for diagnostics and tests. */
    fun entryCount(): Int = synchronized(lock) { (committedKeys()?.size ?: 0) + stages.size }

    class Record(
        val token: String,
        val mime: String,
        val size: Long,
        val bootCount: Int,
        val published: Long,
        val deadline: Long,
    ) {
        fun encode(): String = listOf(
            HEADER, "token=$token", "mime=$mime", "size=$size", "boot=$bootCount",
            "published=$published", "deadline=$deadline",
        ).joinToString("\n", postfix = "\n")
    }

    private fun close(stage: Stage) {
        stages.remove(stage.id)
        written -= stage.id
    }

    // A part that could not be deleted: release the stage, but its file keeps
    // counting toward the byte cap (usageLocked) until cleanup deletes it.
    private fun retainLocked(stage: Stage) = close(stage)

    private class Usage(val count: Int, val bytes: Long)

    private fun eligible(record: Record, bin: File, currentBoot: Int?, now: Long): Entry? {
        if (currentBoot == null || currentBoot != record.bootCount) return null
        if (record.published < 0 || now < record.published) return null
        val expected = try {
            Math.addExact(record.published, TTL_MS)
        } catch (e: ArithmeticException) {
            return null
        }
        if (record.deadline != expected || now >= record.deadline) return null
        if (regularSize(bin) != record.size) return null
        // The token file must be a regular file too (never a link).
        if (regularSize(File(bin.path.removeSuffix(".bin") + ".tok")) == null) return null
        return Entry(record.token, record.mime, record.size, record.bootCount, record.published, record.deadline, bin)
    }

    // Root, staging and committed must be real directories, never links.
    private fun layoutLocked(): String? {
        for (dir in listOf(root, staging, committed)) {
            val attrs = attributes(dir)
            when {
                attrs == null -> if (!dir.mkdirs() || attributes(dir)?.isDirectory != true) {
                    return "storage-unavailable"
                }
                attrs.isSymbolicLink -> return "storage-symlink"
                !attrs.isDirectory -> return "storage-not-directory"
            }
        }
        return null
    }

    // Startup and post-recreation recovery: abandoned stages never resolve.
    private fun recoverLocked(): String? {
        if (recovered) return null
        layoutLocked()?.let { return it }
        val parts = staging.listFiles() ?: return "storage-unreadable"
        // An undeletable part is recorded and keeps counting toward the byte cap
        // (usageLocked); cleanup retries it. It never blocks the store.
        for (f in parts) deleteLocked(f, "recover")
        recovered = true
        return null
    }

    private fun cleanupLocked(): String? {
        layoutLocked()?.let { return it }
        val active = stages.keys.map { "$it.part" }.toSet()
        val parts = staging.listFiles() ?: return "storage-unreadable"
        for (f in parts) if (f.name !in active) deleteLocked(f, "cleanup-stage")
        val names = committed.listFiles()?.map { it.name } ?: return "storage-unreadable"
        val currentBoot = boot.bootCount()
        val now = clock.elapsedRealtimeMs()
        val keys = names.mapNotNull { name -> KEY_FILE.matchEntire(name)?.groupValues?.get(1) }.toSet()
        for (name in names) {
            // Anything else in our own subtree (temp records, strays, links) is removed.
            if (KEY_FILE.matchEntire(name) == null) deleteLocked(File(committed, name), "cleanup-stray")
        }
        for (key in keys) {
            val record = readRecord(File(committed, "$key.rec"))
            val valid = record != null && key(record.token) == key &&
                eligible(record, File(committed, "$key.bin"), currentBoot, now) != null
            if (!valid) removeLocked(key, tokenForKey(key, record))
        }
        return null
    }

    // Only a token whose digest is this key: the record's, this process's own
    // issue map, or the token file. Never another entry's token.
    private fun tokenForKey(key: String, record: Record?): String? {
        record?.token?.takeIf { key(it) == key }?.let { return it }
        issued[key]?.let { return it }
        val tok = File(committed, "$key.tok")
        if (regularSize(tok) !in 23L..64L) return null
        val text = try {
            tok.readText(Charsets.US_ASCII)
        } catch (e: IOException) {
            failLocked("token-read", "token-unreadable", e)
            return null
        }
        return text.removeSuffix("\n").takeIf { isCanonicalToken(it) && key(it) == key }
    }

    /** Revokes, then deletes. Returns false if anything remains for a retry. */
    private fun removeLocked(key: String, token: String?): Boolean {
        if (token == null || key(token) != key) {
            // No key-verified token survives (record, token file and this
            // process's map all lost): no grant can be targeted now. The files
            // go, the read boundary keeps denying, and a later access with the
            // exact token revokes that grant (resolve). Recorded, never guessed.
            failLocked("revoke", "revoke-unrecoverable: no key-verified token", null)
        } else if (!revokeLocked(token)) {
            retryPending = true
            return false
        }
        var ok = true
        // The token file goes last, so a partial removal can still be revoked.
        for (ext in listOf("bin", "rec", "tok")) if (!deleteLocked(File(committed, "$key.$ext"), "remove")) ok = false
        if (ok) issued.remove(key) else retryPending = true
        return ok
    }

    // Resource-wide revocation of one exact token; a failure is recorded.
    private fun revokeLocked(token: String): Boolean = try {
        revoker(token)
        true
    } catch (e: Exception) {
        failLocked("revoke", "revoke-failed: files kept for retry", e, token)
        false
    }

    private fun usageLocked(): Usage? {
        val keys = committedKeys() ?: return null
        var bytes = stages.values.sumOf { it.size }
        // Undeleted parts of released stages and strays still occupy the cache.
        // Any size that cannot be determined makes usage unknown (no admission).
        val active = stages.keys.map { "$it.part" }.toSet()
        val parts = staging.listFiles() ?: return null
        for (f in parts) if (f.name !in active) bytes += storedSize(f) ?: return null
        for (f in committed.listFiles() ?: return null) {
            // Per-entry record/token files are tiny metadata; strays count in full.
            if (KEY_FILE.matchEntire(f.name) == null) bytes += storedSize(f) ?: return null
        }
        for (key in keys) {
            val size = readRecord(File(committed, "$key.rec"))?.size ?: 0L
            bytes += maxOf(size, storedSize(File(committed, "$key.bin")) ?: return null)
        }
        return Usage(keys.size + stages.size, bytes)
    }

    private fun committedKeys(): Set<String>? =
        committed.listFiles()?.mapNotNull { KEY_FILE.matchEntire(it.name)?.groupValues?.get(1) }?.toSet()

    private fun readRecord(rec: File): Record? {
        val recSize = regularSize(rec) ?: return null
        val text = try {
            if (recSize > 1024) return null
            rec.readText(Charsets.UTF_8)
        } catch (e: IOException) {
            failLocked("record-read", "record-unreadable", e)
            return null
        }
        val lines = text.split("\n")
        if (lines.size != 8 || lines[0] != HEADER || lines[7] != "") return null
        val values = HashMap<String, String>()
        val order = listOf("token", "mime", "size", "boot", "published", "deadline")
        for ((i, name) in order.withIndex()) {
            val prefix = "$name="
            if (!lines[i + 1].startsWith(prefix)) return null
            values[name] = lines[i + 1].substring(prefix.length)
        }
        val token = values.getValue("token").takeIf(::isCanonicalToken) ?: return null
        val mime = values.getValue("mime").takeIf { EXTENSIONS[it].orEmpty().isNotEmpty() } ?: return null
        val size = values.getValue("size").toStrictLong()?.takeIf { it in 1..MAX_ITEM_BYTES } ?: return null
        val bootCount = values.getValue("boot").toStrictLong()?.takeIf { it in 0..Int.MAX_VALUE }?.toInt() ?: return null
        val published = values.getValue("published").toStrictLong() ?: return null
        val deadline = values.getValue("deadline").toStrictLong() ?: return null
        return Record(token, mime, size, bootCount, published, deadline)
    }

    private fun writeNew(file: File, text: String) {
        deleteLocked(file, "write-replace")
        FileChannel.open(file.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
            val bytes = ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8))
            while (bytes.hasRemaining()) out.write(bytes)
            out.force(true)
        }
    }

    /** Deletes a file or link itself (never a link target). True if it is gone. */
    private fun deleteLocked(file: File, operation: String): Boolean {
        when (val st = stat(file)) {
            is Stat.Missing -> return true
            is Stat.Unknown -> {
                failLocked(operation, "stat-failed: kept and counted as unknown, retried by cleanup", st.error)
                retryPending = true
                return false
            }
            is Stat.Present -> Unit
        }
        return try {
            Files.delete(file.toPath())
            true
        } catch (e: NoSuchFileException) {
            true
        } catch (e: IOException) {
            retryPending = true
            failLocked(operation, "delete-failed: kept and counted, retried by cleanup", e)
            false
        }
    }

    private sealed interface Stat {
        object Missing : Stat
        class Present(val attrs: BasicFileAttributes) : Stat
        class Unknown(val error: IOException) : Stat
    }

    /** No-follow stat: only NoSuchFileException means absent; any other error is unknown. */
    private fun stat(file: File): Stat = try {
        Stat.Present(attributeReader(file.toPath()))
    } catch (e: NoSuchFileException) {
        Stat.Missing
    } catch (e: IOException) {
        Stat.Unknown(e)
    }

    /** Attributes, or null when absent or unknown (an unknown stat is recorded). */
    private fun attributes(file: File): BasicFileAttributes? = when (val st = stat(file)) {
        is Stat.Present -> st.attrs
        is Stat.Missing -> null
        is Stat.Unknown -> {
            failLocked("stat", "stat-failed: treated as ineligible", st.error)
            retryPending = true
            null
        }
    }

    /** Present or unknown: never assume an unstatable name is absent. */
    private fun exists(file: File): Boolean = stat(file) !is Stat.Missing

    /** Size of a regular file, never following a link; null for anything else or unknown. */
    private fun regularSize(file: File): Long? = attributes(file)?.takeIf { it.isRegularFile }?.size()

    /**
     * Bytes a directory entry occupies for the quota, or null if unknown. A link
     * counts its own size; a directory (never created by the store) counts every
     * regular file inside it, walked without following links.
     */
    private fun storedSize(file: File): Long? {
        val attrs = when (val st = stat(file)) {
            is Stat.Missing -> return 0L
            is Stat.Unknown -> {
                failLocked("usage", "stat-failed: usage unknown", st.error)
                retryPending = true
                return null
            }
            is Stat.Present -> st.attrs
        }
        if (!attrs.isDirectory) return attrs.size()
        var total = attrs.size()
        return try {
            Files.walkFileTree(file.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(path: Path, a: BasicFileAttributes): FileVisitResult {
                    total += a.size()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(path: Path, exc: IOException): FileVisitResult = throw exc
            })
            total
        } catch (e: IOException) {
            failLocked("usage", "walk-failed: usage unknown", e)
            retryPending = true
            null
        }
    }

    private fun failLocked(operation: String, reason: String, error: Throwable?, token: String? = null) {
        val stack = error?.let { e -> StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString() }
        val failure = Failure(
            operation, scrub(reason, token) ?: reason, error?.javaClass?.name, scrub(error?.message, token), scrub(stack, token),
        )
        failures.addLast(failure)
        while (failures.size > MAX_FAILURES) {
            failures.removeFirst()
            droppedFailures++
        }
        try {
            failureListener(failure)
        } catch (e: Exception) {
            // The record stays in failures(); a listener cannot block cleanup.
        }
    }

    companion object {
        /** Hard lifetime from atomic publication: 24 hours on the publishing boot. */
        const val TTL_MS = 86_400_000L
        const val MAX_ENTRIES = 64
        const val MAX_ITEM_BYTES = 67_108_864L
        const val MAX_TOTAL_BYTES = 268_435_456L
        /** Still images only in this unit; video derivatives are unsupported (max size 0). */
        const val MAX_VIDEO_BYTES = 0L
        const val TOKEN_BYTES = 16
        private const val HEADER = "atlas-share-record-v1"
        private val KEY_FILE = Regex("([0-9a-f]{64})\\.(rec|bin|tok)")
        private const val MAX_FAILURES = 64
        /** Retry cadence for retained cleanup failures, independent of deadlines. */
        const val RETRY_DELAY_MS = 60_000L
        private val TOKEN_SHAPE = Regex("[A-Za-z0-9_-]{22}")
        private val ENCODER = Base64.getUrlEncoder().withoutPadding()

        /**
         * Fixed MIME-to-extension allowlist of container types. Allowlisting a
         * container is not a claim that its sanitization is supported: the
         * consumer must prove each type before enabling it.
         */
        val EXTENSIONS: Map<String, String> = mapOf(
            "image/jpeg" to "jpg",
            "image/png" to "png",
            "image/webp" to "webp",
            "image/heic" to "heic",
            "image/heif" to "heif",
        )

        /** 16 random bytes as canonical unpadded base64url: decode/re-encode equality. */
        fun isCanonicalToken(token: String): Boolean {
            if (!TOKEN_SHAPE.matches(token)) return false
            val bytes = try {
                Base64.getUrlDecoder().decode(token)
            } catch (e: IllegalArgumentException) {
                return false
            }
            return bytes.size == TOKEN_BYTES && ENCODER.encodeToString(bytes) == token
        }

        /**
         * The token of the only accepted URI shape, `content://<authority>/v1/<token>`,
         * compared on the raw string so encoded aliases, queries, fragments, extra
         * segments, traversal and other authorities never match.
         */
        fun tokenFromUri(authority: String, raw: String): String? {
            val prefix = "content://$authority/v1/"
            if (!raw.startsWith(prefix)) return null
            val token = raw.substring(prefix.length)
            return token.takeIf(::isCanonicalToken)
        }

        private fun key(token: String): String =
            hex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.US_ASCII)))

        private fun scrub(text: String?, token: String?): String? =
            if (text == null || token == null) text else text.replace(token, "[token]")

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

        private fun String.toStrictLong(): Long? =
            if (Regex("0|-?[1-9][0-9]{0,18}").matches(this)) toLongOrNull() else null
    }
}
