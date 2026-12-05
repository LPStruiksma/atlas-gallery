package nl.atlas.gallery.featureshare

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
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
 *  - `committed/<sha256(token)>.bin`: the derivative bytes.
 *  - `committed/<sha256(token)>.rec`: the record; its atomic rename is publication.
 * File names carry a digest of the token, never the token, a source path or an
 * original name.
 */
class ShareDerivativeStore(
    private val root: File,
    private val clock: ElapsedClock,
    private val boot: BootIdentity,
    private val revoker: (token: String) -> Unit,
    private val random: SecureRandom = SecureRandom(),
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

    private val lock = Any()
    private val staging = File(root, "staging")
    private val committed = File(root, "committed")
    private val stages = LinkedHashMap<String, Stage>()
    private val written = HashSet<String>()
    private val issued = HashSet<String>()
    private var recovered = false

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
            if (stages[stage.id] !== stage || stage.id in written) return "stage-invalid"
        }
        val part = File(staging, stage.id + ".part")
        val reason = try {
            var total = 0L
            FileOutputStream(part).use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > stage.size) break
                    out.write(buffer, 0, n)
                }
                out.fd.sync()
            }
            if (total != stage.size) "size-mismatch" else null
        } catch (e: IOException) {
            "write-failed:" + e.javaClass.simpleName + ":" + e.message
        }
        if (reason != null) {
            cancel(stage)
            return reason
        }
        synchronized(lock) {
            if (stages[stage.id] !== stage) {
                part.delete()
                return "stage-invalid"
            }
            written += stage.id
        }
        return null
    }

    /** Atomically publishes a fully written stage under a fresh random token. */
    fun commit(stage: Stage): CommitResult = synchronized(lock) {
        if (stages[stage.id] !== stage || stage.id !in written) {
            return CommitResult.StorageFailure("stage-invalid")
        }
        val part = File(staging, stage.id + ".part")
        fun abandon(reason: String): CommitResult {
            close(stage)
            part.delete()
            return CommitResult.StorageFailure(reason)
        }
        if (!part.isFile || part.length() != stage.size) return abandon("stage-missing")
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
            if (key in issued || File(committed, "$key.rec").exists() || File(committed, "$key.bin").exists()) continue
            token = candidate
            break
        }
        if (token == null) return abandon("token-collision")
        val key = key(token)
        issued += key
        val bin = File(committed, "$key.bin")
        val rec = File(committed, "$key.rec")
        val tmp = File(committed, "$key.rec.tmp")
        val record = Record(token, stage.mime, stage.size, bootCount, published, deadline)
        try {
            if (!part.renameTo(bin)) return abandon("publish-move-failed")
            FileOutputStream(tmp).use { out ->
                out.write(record.encode().toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (!tmp.renameTo(rec)) throw IOException("record rename failed")
        } catch (e: IOException) {
            tmp.delete()
            rec.delete()
            bin.delete()
            return abandon("publish-failed:" + e.javaClass.simpleName + ":" + e.message)
        }
        close(stage)
        CommitResult.Published(token, stage.mime, stage.size)
    }

    /** Cancels an uncommitted stage; it never becomes resolvable. */
    fun cancel(stage: Stage) {
        synchronized(lock) {
            if (stages[stage.id] !== stage) return
            close(stage)
            File(staging, stage.id + ".part").delete()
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
        val key = key(token)
        val rec = File(committed, "$key.rec")
        val bin = File(committed, "$key.bin")
        if (!rec.exists() && !bin.exists()) return null
        val record = readRecord(rec)
        val entry = record?.takeIf { it.token == token }?.let { eligible(it, bin, boot.bootCount(), clock.elapsedRealtimeMs()) }
        if (entry == null) {
            removeLocked(key, record?.token ?: token)
        }
        entry
    }

    /** Removes every ineligible committed entry and abandoned stage. Returns the number removed. */
    fun cleanup(): Int = synchronized(lock) {
        val before = committedKeys()?.size ?: 0
        val failure = recoverLocked() ?: cleanupLocked()
        if (failure != null) return 0
        before - (committedKeys()?.size ?: 0)
    }

    /** Milliseconds until the earliest committed deadline, or null if none. */
    fun nextDeadlineDelayMs(): Long? = synchronized(lock) {
        val now = clock.elapsedRealtimeMs()
        committedKeys()?.mapNotNull { readRecord(File(committed, "$it.rec"))?.deadline }
            ?.minOrNull()?.let { (it - now).coerceAtLeast(0) }
    }

    /** Persisted publication evidence for a committed token, read back from disk. */
    fun persistedRecord(token: String): Record? = synchronized(lock) {
        if (!isCanonicalToken(token)) return null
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
        if (!bin.isFile || bin.length() != record.size) return null
        return Entry(record.token, record.mime, record.size, record.bootCount, record.published, record.deadline, bin)
    }

    // Startup and post-recreation recovery: abandoned stages never resolve.
    private fun recoverLocked(): String? {
        if (recovered) return null
        if (!(staging.isDirectory || staging.mkdirs()) || !(committed.isDirectory || committed.mkdirs())) {
            return "storage-unavailable"
        }
        val parts = staging.listFiles() ?: return "storage-unreadable"
        for (f in parts) if (!f.delete()) return "stage-cleanup-failed"
        recovered = true
        return null
    }

    private fun cleanupLocked(): String? {
        val active = stages.keys.map { "$it.part" }.toSet()
        val parts = staging.listFiles() ?: return "storage-unreadable"
        for (f in parts) if (f.name !in active) f.delete()
        val names = committed.listFiles()?.map { it.name } ?: return "storage-unreadable"
        val currentBoot = boot.bootCount()
        val now = clock.elapsedRealtimeMs()
        val keys = names.mapNotNull { name -> KEY_FILE.matchEntire(name)?.groupValues?.get(1) }.toSet()
        for (name in names) {
            // Anything else in our own subtree (temp records, strays) is removed.
            if (KEY_FILE.matchEntire(name) == null) File(committed, name).delete()
        }
        for (key in keys) {
            val record = readRecord(File(committed, "$key.rec"))
            val valid = record != null && key(record.token) == key &&
                eligible(record, File(committed, "$key.bin"), currentBoot, now) != null
            if (!valid) removeLocked(key, record?.token)
        }
        return null
    }

    private fun removeLocked(key: String, token: String?) {
        // Revoke before the bytes go, so no grant outlives the entry.
        if (token != null && isCanonicalToken(token)) runCatching { revoker(token) }
        File(committed, "$key.rec").delete()
        File(committed, "$key.bin").delete()
    }

    private fun usageLocked(): Usage? {
        val keys = committedKeys() ?: return null
        var bytes = stages.values.sumOf { it.size }
        for (key in keys) {
            val record = readRecord(File(committed, "$key.rec")) ?: return null
            bytes += maxOf(record.size, File(committed, "$key.bin").length())
        }
        return Usage(keys.size + stages.size, bytes)
    }

    private fun committedKeys(): Set<String>? =
        committed.listFiles()?.mapNotNull { KEY_FILE.matchEntire(it.name)?.groupValues?.get(1) }?.toSet()

    private fun readRecord(rec: File): Record? {
        val text = try {
            if (!rec.isFile || rec.length() > 1024) return null
            rec.readText(Charsets.UTF_8)
        } catch (e: IOException) {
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
        private val KEY_FILE = Regex("([0-9a-f]{64})\\.(?:rec|bin)")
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

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

        private fun String.toStrictLong(): Long? =
            if (Regex("0|-?[1-9][0-9]{0,18}").matches(this)) toLongOrNull() else null
    }
}
