package nl.atlas.gallery.featureeditor.save

import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RecipeJson
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Properties

/**
 * Metadata is the single atomic commit point. Recipes and recipe bases are immutable,
 * content-addressed blobs; promotion never consumes the pending recipe. Revert bytes
 * are independent of recipe-base bytes (notably when a copy is edited in place).
 * An unresolved or corrupt journal is never replaced by a new transaction.
 */
internal class EditorSaveStore(private val root: File, private val beforeCommitMeta: () -> Unit = {}) {
    enum class Kind { IN_PLACE, COPY }
    enum class State { COMMITTED, WRITING, REVERTING, COPY_PENDING, COPY_DISCARDING, COPY_GONE, COPY_ABANDONED }

    data class Entry(
        val kind: Kind,
        val uri: String,
        val state: State,
        val originalSha: String,
        val savedSha: String,
        val pendingSha: String = "",
        val sourceUri: String? = null,
        val identity: String = "",
        val baseSha: String = "",
        val baseMime: String = "",
        val recipeSha: String = "",
        val nextBaseSha: String = "",
        val nextBaseMime: String = "",
        val nextRecipeSha: String = "",
        val previousKind: Kind? = null,
        val beforeWriteSha: String = "",
        val requestId: String = "",
        val copyName: String = "",
        val pendingName: String = "",
        val resultFormat: String = "",
        val resultClip: String = "",
        val resultHdr: String = "",
        val resultXmpCarried: Boolean = false,
    )

    fun dir(uri: String): File = File(root, sha256(uri.toByteArray(Charsets.UTF_8)))
    fun originalFile(uri: String): File = File(dir(uri), "original.bin")
    fun pendingFile(uri: String): File = File(dir(uri), "pending.bin")
    private fun blob(uri: String, kind: String, sha: String): File {
        require(sha.matches(Regex("[0-9a-f]{64}"))) { "Invalid journal digest" }
        return File(dir(uri), "$kind-$sha")
    }
    private fun putBlob(uri: String, kind: String, bytes: ByteArray): String {
        val sha = sha256(bytes)
        val f = blob(uri, kind, sha)
        if (!f.isFile || sha256(f.readBytes()) != sha) atomicWrite(f, bytes)
        return sha
    }
    private fun verified(file: File, sha: String): ByteArray =
        file.readBytes().also { check(sha256(it) == sha) { "Damaged editor journal" } }

    fun originalBytes(e: Entry): ByteArray = verified(originalFile(e.uri), e.originalSha)
    fun pendingBytes(e: Entry): ByteArray = verified(pendingFile(e.uri), e.pendingSha)
    fun baseFile(uri: String): File? {
        val e = entry(uri) ?: return null
        if (e.baseSha.isEmpty()) return null
        return blob(uri, "base", e.baseSha).also { verified(it, e.baseSha) }
    }
    fun entry(uri: String): Entry? {
        val meta = File(dir(uri), "meta.properties")
        if (!meta.exists()) return null
        val p = Properties().apply { meta.inputStream().use { load(it) } }
        check(p.getProperty("uri") == uri) { "Invalid journal URI" }
        fun get(key: String) = p.getProperty(key, "")
        return Entry(
            Kind.valueOf(get("kind")), uri, State.valueOf(get("state")),
            get("originalSha"), get("savedSha"), get("pendingSha"),
            get("sourceUri").ifEmpty { null }, get("identity"), get("baseSha"),
            get("baseMime"), get("recipeSha"), get("nextBaseSha"), get("nextBaseMime"),
            get("nextRecipeSha"), get("previousKind").takeIf { it.isNotEmpty() }?.let { Kind.valueOf(it) },
            get("beforeWriteSha"), get("requestId"), get("copyName"), get("pendingName"),
            get("resultFormat"), get("resultClip"), get("resultHdr"), get("resultXmpCarried") == "true",
        )
    }

    // Scan failures are not absence. Recovery can collect them and continue with valid neighbors;
    // indexless copy lookup fails closed because a damaged journal may own the requested ID.
    fun entries(onFailure: (File, String?, Exception) -> Unit = { _, _, failure -> throw failure }): List<Entry> {
        if (!root.exists()) return emptyList()
        val directories = root.listFiles()
        if (directories == null) {
            onFailure(root, null, java.io.IOException("Cannot list editor journals: " + root))
            return emptyList()
        }
        return directories.mapNotNull { d ->
            if (!d.name.matches(Regex("[0-9a-f]{64}"))) return@mapNotNull null
            val meta = File(d, "meta.properties")
            // No published metadata yet: preparation never reached its atomic commit point.
            if (!meta.exists()) return@mapNotNull null
            var uri: String? = null
            try {
                val recorded = Properties().apply { meta.inputStream().use { load(it) } }.getProperty("uri")
                check(!recorded.isNullOrBlank()) { "Missing journal URI" }
                check(dir(recorded) == d) { "Invalid journal URI for directory" }
                uri = recorded
                checkNotNull(entry(recorded)) { "Journal metadata disappeared during scan" }
            } catch (failure: Exception) {
                onFailure(d, uri, failure)
                null
            }
        }
    }

    fun recipe(uri: String): EditRecipe? {
        val e = entry(uri) ?: return null
        if (e.recipeSha.isEmpty()) return null
        return RecipeJson.decode(verified(blob(uri, "recipe", e.recipeSha), e.recipeSha).toString(Charsets.UTF_8))
    }

    fun prepareInPlace(
        uri: String, current: ByteArray, pending: ByteArray, recipe: EditRecipe,
        recipeBase: ByteArray? = null, baseMime: String = "image/jpeg", identity: String = "",
    ): Entry {
        val currentSha = sha256(current)
        val existing = entry(uri)
        check(existing == null || existing.state == State.COMMITTED) { "Unresolved editor transaction" }
        check(existing == null || existing.identity == identity) { "MediaStore identity changed" }
        val unchanged = existing?.savedSha == currentSha
        val keepOriginal = unchanged && existing?.kind == Kind.IN_PLACE
        val originalSha = if (keepOriginal) {
            originalBytes(existing!!)
            existing!!.originalSha
        } else {
            // Do not discard a previous record on an outside edit. Explicit resolution is required.
            check(existing == null || unchanged) { "Media changed outside Atlas" }
            atomicWrite(originalFile(uri), current)
            currentSha
        }
        val actualBase = recipeBase ?: if (unchanged) {
            baseFile(uri)?.readBytes() ?: current
        } else current
        val nextBase = putBlob(uri, "base", actualBase)
        val nextRecipe = putBlob(uri, "recipe", RecipeJson.encode(recipe).toByteArray(Charsets.UTF_8))
        atomicWrite(pendingFile(uri), pending)
        val old = existing ?: Entry(Kind.IN_PLACE, uri, State.COMMITTED, originalSha, "", identity = identity)
        val writing = old.copy(
            kind = Kind.IN_PLACE, state = State.WRITING, originalSha = originalSha,
            pendingSha = sha256(pending), beforeWriteSha = currentSha, nextBaseSha = nextBase,
            nextBaseMime = baseMime, nextRecipeSha = nextRecipe, previousKind = existing?.kind,
        )
        writeMeta(writing)
        return writing
    }

    fun verifyNext(e: Entry) {
        pendingBytes(e)
        verified(blob(e.uri, "base", e.nextBaseSha), e.nextBaseSha)
        RecipeJson.decode(verified(blob(e.uri, "recipe", e.nextRecipeSha), e.nextRecipeSha).toString(Charsets.UTF_8))
    }

    fun commitInPlace(uri: String) {
        val e = checkNotNull(entry(uri))
        if (e.state == State.COMMITTED) return
        check(e.state == State.WRITING)
        originalBytes(e)
        commit(e)
    }

    private fun commit(e: Entry) {
        verifyNext(e)
        beforeCommitMeta()
        writeMeta(e.copy(state = State.COMMITTED, savedSha = e.pendingSha, pendingSha = "",
            baseSha = e.nextBaseSha, baseMime = e.nextBaseMime, recipeSha = e.nextRecipeSha,
            nextBaseSha = "", nextBaseMime = "", nextRecipeSha = "", beforeWriteSha = "", previousKind = null))
        pendingFile(e.uri).delete()
    }

    fun abortPending(uri: String) {
        val e = entry(uri) ?: return
        if (e.state != State.WRITING) return
        if (e.previousKind == null) { clear(uri); return }
        writeMeta(e.copy(kind = e.previousKind, state = State.COMMITTED, pendingSha = "",
            nextBaseSha = "", nextBaseMime = "", nextRecipeSha = "", previousKind = null, beforeWriteSha = ""))
        pendingFile(uri).delete()
    }

    fun markReverting(uri: String, beforeWriteSha: String = checkNotNull(entry(uri)).savedSha) {
        val e = checkNotNull(entry(uri))
        check(e.kind == Kind.IN_PLACE && e.state == State.COMMITTED)
        originalBytes(e)
        writeMeta(e.copy(state = State.REVERTING, beforeWriteSha = beforeWriteSha))
    }

    fun abortRevert(uri: String) {
        val e = checkNotNull(entry(uri))
        check(e.state == State.REVERTING)
        writeMeta(e.copy(state = State.COMMITTED, beforeWriteSha = ""))
    }

    fun prepareCopy(
        uri: String, sourceUri: String, requestId: String, identity: String, copyName: String,
        recipeBase: ByteArray, baseMime: String, pending: ByteArray, recipe: EditRecipe,
        pendingName: String = "", resultFormat: String = "", resultClip: String = "",
        resultHdr: String = "", resultXmpCarried: Boolean = false,
    ) {
        check(entry(uri) == null && !copyGone(requestId) && copyAttempt(requestId) == null)
        val base = putBlob(uri, "base", recipeBase)
        val recipeSha = putBlob(uri, "recipe", RecipeJson.encode(recipe).toByteArray(Charsets.UTF_8))
        atomicWrite(pendingFile(uri), pending)
        writeMeta(Entry(Kind.COPY, uri, State.COPY_PENDING, "", "", sha256(pending),
            sourceUri, identity, nextBaseSha = base, nextBaseMime = baseMime,
            nextRecipeSha = recipeSha, requestId = requestId, copyName = copyName, pendingName = pendingName,
            resultFormat = resultFormat, resultClip = resultClip, resultHdr = resultHdr, resultXmpCarried = resultXmpCarried))
        ensureCopyIndex(checkNotNull(entry(uri)))
    }

    fun commitCopy(uri: String) {
        val e = checkNotNull(entry(uri))
        if (e.state == State.COMMITTED) return
        check(e.state == State.COPY_PENDING || e.state == State.COPY_DISCARDING)
        commit(e)
    }

    private fun requestFile(requestId: String): File =
        File(root, "copy-request-" + sha256(requestId.toByteArray(Charsets.UTF_8)))

    fun copyAttempt(requestId: String): Entry? {
        val index = requestFile(requestId)
        if (index.exists()) {
            val target = index.readText()
            if (target.startsWith(GONE_PREFIX)) return null
            val e = checkNotNull(entry(target)) { "Copy receipt missing; refusing duplicate" }
            check(e.requestId == requestId) { "Invalid copy receipt" }
            return e
        }
        // Crash before index publication: the record can be found, but nothing was published yet.
        val matches = entries().filter { it.requestId == requestId }
        check(matches.size <= 1) { "Ambiguous copy request" }
        return matches.singleOrNull()
    }

    fun ensureCopyIndex(e: Entry) {
        check(e.requestId.isNotBlank())
        val index = requestFile(e.requestId)
        if (index.exists()) check(index.readText() == e.uri) { "Copy request already bound" }
        else atomicWrite(index, e.uri.toByteArray(Charsets.UTF_8))
    }

    /** The caller has verified the exact owned pending row, before any provider deletion. */
    fun beginCopyDiscard(e: Entry): Entry {
        val current = checkNotNull(entry(e.uri))
        check(current == e && current.kind == Kind.COPY)
        check(current.state == State.COPY_PENDING || current.state == State.COPY_DISCARDING)
        ensureCopyIndex(current)
        if (current.state == State.COPY_DISCARDING) return current
        return current.copy(state = State.COPY_DISCARDING).also(::writeMeta)
    }

    /** Called only after delete returned one; no empty query can stand in for that witness. */
    fun recordCopyDeleted(e: Entry) {
        val current = checkNotNull(entry(e.uri))
        check(current == e && current.state == State.COPY_DISCARDING)
        writeMeta(current.copy(state = State.COPY_GONE))
    }

    fun copyGone(requestId: String): Boolean {
        val index = requestFile(requestId)
        return index.exists() && index.readText().startsWith(GONE_PREFIX)
    }

    /** Keep a terminal request tombstone before removing the per-URI entry/payload. */
    fun finishCopyGone(e: Entry) {
        val current = checkNotNull(entry(e.uri))
        check(current == e && current.state == State.COPY_GONE)
        val index = requestFile(e.requestId)
        val tombstone = GONE_PREFIX + e.uri
        if (index.exists()) check(index.readText() in setOf(e.uri, tombstone))
        atomicWrite(index, tombstone.toByteArray(Charsets.UTF_8))
        clear(e.uri)
    }

    /** Explicitly stop an unresolved intent, without assuming its row is absent or deleting it. */
    fun abandonCopy(e: Entry) {
        val current = checkNotNull(entry(e.uri))
        check(current == e && current.kind == Kind.COPY)
        check(current.state == State.COPY_PENDING || current.state == State.COPY_DISCARDING ||
            current.state == State.COPY_ABANDONED)
        ensureCopyIndex(current)
        writeMeta(current.copy(state = State.COPY_ABANDONED))
    }

    fun clear(uri: String) {
        val active = dir(uri)
        if (!active.exists()) return
        val removed = File(root, ".discard-" + java.util.UUID.randomUUID())
        Files.move(active.toPath(), removed.toPath(), StandardCopyOption.ATOMIC_MOVE)
        removed.deleteRecursively()
    }

    private fun writeMeta(e: Entry) {
        val p = Properties()
        mapOf("kind" to e.kind.name, "uri" to e.uri, "state" to e.state.name,
            "originalSha" to e.originalSha, "savedSha" to e.savedSha, "pendingSha" to e.pendingSha,
            "sourceUri" to e.sourceUri.orEmpty(), "identity" to e.identity, "baseSha" to e.baseSha,
            "baseMime" to e.baseMime, "recipeSha" to e.recipeSha, "nextBaseSha" to e.nextBaseSha,
            "nextBaseMime" to e.nextBaseMime, "nextRecipeSha" to e.nextRecipeSha,
            "previousKind" to e.previousKind?.name.orEmpty(), "beforeWriteSha" to e.beforeWriteSha,
            "requestId" to e.requestId, "copyName" to e.copyName, "pendingName" to e.pendingName,
            "resultFormat" to e.resultFormat, "resultClip" to e.resultClip, "resultHdr" to e.resultHdr,
            "resultXmpCarried" to e.resultXmpCarried.toString()
        ).forEach { (k, v) -> p.setProperty(k, v) }
        val out = java.io.ByteArrayOutputStream()
        p.store(out, null)
        atomicWrite(File(dir(e.uri), "meta.properties"), out.toByteArray())
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use { out -> out.write(bytes); out.fd.sync() }
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private const val GONE_PREFIX = "gone:"
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
