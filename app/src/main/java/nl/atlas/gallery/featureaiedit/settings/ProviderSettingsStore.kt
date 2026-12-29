package nl.atlas.gallery.featureaiedit.settings

import android.content.Context
import android.content.SharedPreferences
import nl.atlas.gallery.featureaiedit.network.EditHttpAuth
import nl.atlas.gallery.featureaiedit.network.EditHttpConfig
import nl.atlas.gallery.featureaiedit.provider.hosted.fal.TransportFalExchange
import nl.atlas.gallery.featureaiedit.provider.selfhost.RunPodWire
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

/** Only service metadata is persisted here. Keys are stored separately in Keystore-backed vault. */
enum class ProviderAuthType {
    NONE, BEARER, CUSTOM_HEADER,

    /**
     * `Authorization: Key <key>`, fal.ai's documented scheme (#462). Only the fal preset uses it;
     * a custom server cannot pick it ([CUSTOM_SERVER]) and [ProviderSettingsStore.valid]
     * refuses it on any other kind.
     */
    KEY_SCHEME;

    companion object {
        /** What "Custom server" offers, in this order. */
        val CUSTOM_SERVER: List<ProviderAuthType> = listOf(NONE, BEARER, CUSTOM_HEADER)

        /** The scheme word [KEY_SCHEME] sends; the fal adapter sends the same word. */
        const val FAL_KEY_SCHEME = TransportFalExchange.AUTH_SCHEME
    }
}

/**
 * Result of the last user-initiated key check, shown as the service row's status.
 * [NO_CHECK]: the kind has no documented free, upload-free check (see [ProviderRegistry]).
 */
enum class KeyStatus { WORKS, UNCHECKED, REJECTED, NO_CHECK }

data class ProviderProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val authType: ProviderAuthType,
    val headerName: String = "X-Atlas-Token",
    /** AIE-19: profiles stored before #430 have no kind and read as ATLAS protocol. */
    val kind: ProviderKind = ProviderKind.ATLAS_PROTOCOL,
    /** Only for a kind that offers several models; null means the kind's default. */
    val modelId: String? = null,
    val keyStatus: KeyStatus = KeyStatus.UNCHECKED
) {
    fun transportConfig(): EditHttpConfig {
        val host = requireNotNull(URI(baseUrl).host).lowercase(Locale.ROOT)
        return EditHttpConfig(baseUrl, setOf(host))
    }

    fun authentication(vault: ProviderCredentialVault): EditHttpAuth? =
        authentication(vault.get(id))

    /**
     * fal only ever gets `Authorization: Key …` (#462), the scheme its adapter (#429) sends; a fal
     * profile stored with any other scheme fails closed rather than sending Bearer.
     */
    fun authentication(secret: String?): EditHttpAuth? = when {
        kind == ProviderKind.FAL && authType != ProviderAuthType.KEY_SCHEME -> null
        kind == ProviderKind.RUNPOD && authType != ProviderAuthType.BEARER -> null
        authType == ProviderAuthType.NONE -> EditHttpAuth.None
        secret == null -> null
        authType == ProviderAuthType.BEARER -> EditHttpAuth.Bearer(secret)
        authType == ProviderAuthType.KEY_SCHEME ->
            EditHttpAuth.Scheme(ProviderAuthType.FAL_KEY_SCHEME, secret)
        else -> EditHttpAuth.CustomHeader(headerName, secret)
    }

    override fun toString(): String = "ProviderProfile($id, $kind)"
}

/** A durable status write of [ProviderSettingsStore.replaceKey] failed at [step]. */
class KeyStatusWriteFailed(val id: String, val step: String) :
    IllegalStateException("Key status write failed at $step for service $id")

/** A stored service of a kind this build does not know: kept and shown, never used. */
data class UnavailableProfile(val id: String, val name: String)

class ProviderSettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences(
        "atlas_ai_edit_endpoints_v1", Context.MODE_PRIVATE)
    // The given context, so an isolated test context also isolates the vault directory.
    private val vault = ProviderCredentialVault(context)
    private val workflowRoot = File(context.noBackupFilesDir, "ai_edit_workflows")

    /** Every stored entry in storage order, including kinds this build does not know. */
    private fun entries(): List<JSONObject> = try {
        val data = JSONArray(preferences.getString("profiles", "[]") ?: "[]")
        buildList {
            for (n in 0 until data.length().coerceAtMost(MAX_PROFILES)) {
                data.optJSONObject(n)?.let { add(it) }
            }
        }
    } catch (_: Exception) { emptyList() }

    private fun decode(item: JSONObject): ProviderProfile? = try {
        val kindName = item.optString("kind", ProviderKind.ATLAS_PROTOCOL.name)
        val kind = ProviderKind.entries.firstOrNull { it.name == kindName }
        if (kind == null) null else ProviderProfile(
            item.getString("id"), item.getString("name"), item.getString("baseUrl"),
            ProviderAuthType.valueOf(item.getString("authType")),
            item.optString("headerName", "X-Atlas-Token"),
            kind,
            item.optString("modelId", "").ifBlank { null },
            KeyStatus.entries.firstOrNull { it.name == item.optString("keyStatus") }
                ?: KeyStatus.UNCHECKED
        ).takeIf { valid(it) }
    } catch (_: Exception) { null }

    private fun isUnknownKind(item: JSONObject): Boolean =
        item.has("kind") && ProviderKind.entries.none { it.name == item.optString("kind") }

    private fun encode(profile: ProviderProfile): JSONObject = JSONObject().apply {
        put("id", profile.id)
        put("name", profile.name)
        put("baseUrl", profile.baseUrl)
        put("authType", profile.authType.name)
        put("headerName", profile.headerName)
        put("kind", profile.kind.name)
        profile.modelId?.let { put("modelId", it) }
        put("keyStatus", profile.keyStatus.name)
    }

    fun profiles(): List<ProviderProfile> =
        entries().mapNotNull { decode(it) }.distinctBy { it.id }

    /** Entries whose kind is unknown to this build, so the user can see and remove them. */
    fun unavailableProfiles(): List<UnavailableProfile> = entries()
        .filter { isUnknownKind(it) }
        .mapNotNull { item ->
            val id = item.optString("id")
            val name = item.optString("name").trim()
            if (!id.matches(ID) || name.isBlank()) null
            else UnavailableProfile(id, name.take(80))
        }.distinctBy { it.id }

    fun defaultProvider(): ProviderProfile? {
        val selected = preferences.getString("defaultProviderId", null)
        return profiles().firstOrNull { it.id == selected }
    }

    fun defaultProviderId(): String? = defaultProvider()?.id

    /** Replaces a profile in place (keeping list order) or appends it. Unknown kinds survive. */
    fun save(profile: ProviderProfile) {
        preferences.edit().putString("profiles", profilesWith(profile)).apply()
    }

    private fun profilesWith(profile: ProviderProfile): String {
        require(valid(profile)) { "Invalid HTTPS provider configuration" }
        val current = entries()
        var replaced = false
        val json = JSONArray()
        for (item in current) {
            if (item.optString("id") == profile.id) {
                if (!replaced) json.put(encode(profile))
                replaced = true
            } else if (isUnknownKind(item) || decode(item) != null) {
                json.put(item)
            }
        }
        if (!replaced) json.put(encode(profile))
        require(json.length() <= MAX_PROFILES)
        return json.toString()
    }

    /**
     * Durable write for [replaceKey]: `commit()` (synchronous, reports failure) instead of
     * `apply()`. SharedPreferences updates its shared in-memory map even when `commit()`
     * returns false, so a failed write puts the previous list back (memory, and disk when it
     * can) before throwing: what the app shows then matches the last durable state. A failed
     * restore is attached to the thrown failure as suppressed. Tests may swap [commitEditor].
     */
    private fun saveDurably(profile: ProviderProfile, step: String) {
        val before = preferences.getString("profiles", "[]") ?: "[]"
        val editor = preferences.edit().putString("profiles", profilesWith(profile))
        if (commitEditor(editor)) return
        val failure = KeyStatusWriteFailed(profile.id, step)
        try {
            if (!commitEditor(preferences.edit().putString("profiles", before)))
                failure.addSuppressed(KeyStatusWriteFailed(profile.id, "$step-recovery"))
        } catch (recovery: Exception) { failure.addSuppressed(recovery) }
        throw failure
    }

    /** Seam for tests; production always commits synchronously. */
    @androidx.annotation.VisibleForTesting
    internal var commitEditor: (SharedPreferences.Editor) -> Boolean = { it.commit() }

    fun setKeyStatus(id: String, status: KeyStatus) {
        profiles().firstOrNull { it.id == id }?.let { save(it.copy(keyStatus = status)) }
    }

    /**
     * Change key (#1472): replaces a saved service's key in place. Id, name, address, auth,
     * model, list position and default stay as they are; only the key and its status change.
     *
     * Order, each metadata step a durable `commit()`:
     * 1. the status drops to UNCHECKED; if that write fails nothing else happens (old key and
     *    status stay) and [KeyStatusWriteFailed] is thrown, so a restart can never show the old
     *    key's result for the new key;
     * 2. [writeKey] (the vault's fsynced atomic replacement) commits the key; if it fails the old
     *    key is still stored, the old status is restored, and the original failure is rethrown
     *    (a failed restore attached as suppressed);
     * 3. [status] lands on the latest stored copy. If that write fails the new key stays with the
     *    durable "Not checked yet" and [KeyStatusWriteFailed] is thrown.
     * If the service was removed meanwhile it is never recreated: its new key is deleted.
     */
    fun replaceKey(id: String, status: KeyStatus, writeKey: () -> Unit): ProviderProfile {
        val current = profiles().firstOrNull { it.id == id }
            ?: throw IllegalStateException("Service $id is no longer saved")
        check(current.authType != ProviderAuthType.NONE) { "Service $id takes no key" }
        saveDurably(current.copy(keyStatus = KeyStatus.UNCHECKED), "reset")
        try {
            writeKey()
        } catch (failure: Exception) {
            try {
                profiles().firstOrNull { it.id == id }
                    ?.let { saveDurably(it.copy(keyStatus = current.keyStatus), "restore") }
            } catch (restore: Exception) { failure.addSuppressed(restore) }
            throw failure
        }
        val latest = profiles().firstOrNull { it.id == id }
        if (latest == null) {
            vault.delete(id)
            throw IllegalStateException("Service $id was removed during the key change")
        }
        val updated = latest.copy(keyStatus = status)
        saveDurably(updated, "final")
        return updated
    }

    fun setDefault(id: String) {
        require(profiles().any { it.id == id })
        preferences.edit().putString("defaultProviderId", id).apply()
    }

    /**
     * Removes a service and deletes its key from the vault at once. When it was the default,
     * the next eligible service in list order becomes the default. Returns that new default,
     * or null when the default did not change or no eligible service is left.
     */
    fun delete(id: String, eligible: (ProviderProfile) -> Boolean = { true }): ProviderProfile? {
        val wasDefault = preferences.getString("defaultProviderId", null) == id
        val json = JSONArray()
        for (item in entries()) {
            if (item.optString("id") == id) continue
            if (isUnknownKind(item) || decode(item) != null) json.put(item)
        }
        val editor = preferences.edit().putString("profiles", json.toString())
        if (wasDefault) editor.remove("defaultProviderId")
        editor.apply()
        vault.delete(id)
        deleteCustomWorkflow(id)
        if (!wasDefault) return null
        val next = profiles().firstOrNull(eligible) ?: return null
        setDefault(next.id)
        return next
    }

    private fun workflowFile(id: String): File {
        require(id.matches(ID))
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(id.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return File(workflowRoot, "$digest.json")
    }

    /** Stores a validated ComfyUI API-format workflow JSON for a custom RunPod profile. */
    @Synchronized fun saveCustomWorkflow(id: String, json: String) {
        val problem = RunPodWire.validateWorkflowTemplate(json)
        require(problem == null) { problem ?: "Invalid custom workflow" }
        val target = workflowFile(id)
        check(workflowRoot.isDirectory || workflowRoot.mkdirs())
        val temp = File.createTempFile(".wf-", ".tmp", workflowRoot)
        try {
            FileOutputStream(temp).use {
                it.write(json.toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            check(temp.renameTo(target)) { "Workflow store unavailable" }
        } finally {
            temp.delete()
        }
    }

    @Synchronized fun customWorkflow(id: String): String? {
        if (!id.matches(ID)) return null
        val file = workflowFile(id)
        if (!file.isFile || file.length() !in 1..1_000_000L) return null
        return try { file.readText(Charsets.UTF_8) } catch (_: Exception) { null }
    }

    @Synchronized fun deleteCustomWorkflow(id: String) {
        if (!id.matches(ID)) return
        val file = workflowFile(id)
        if (file.exists()) file.delete()
    }

    var keepLocationInUploads: Boolean
        get() = preferences.getBoolean("keepLocationInUploads", false)
        set(value) { preferences.edit().putBoolean("keepLocationInUploads", value).apply() }

    var firstUseAcknowledged: Boolean
        get() = preferences.getBoolean("firstUseAcknowledged", false)
        set(value) { preferences.edit().putBoolean("firstUseAcknowledged", value).apply() }

    companion object {
        const val MAX_PROFILES = 40
        private val ID = Regex("[A-Za-z0-9_-]{1,80}")

        /** Preset profiles validate host and scheme exactly as custom ones. */
        fun valid(profile: ProviderProfile): Boolean = try {
            val uri = URI(profile.baseUrl)
            val host = uri.host
            profile.id.matches(ID) &&
                profile.name.isNotBlank() && profile.name.length <= 80 &&
                profile.baseUrl.length <= 2048 && uri.scheme == "https" &&
                !host.isNullOrBlank() && uri.port in -1..65535 &&
                uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                uri.rawPath?.endsWith("/") == true && uri.normalize() == uri &&
                (profile.modelId == null || profile.modelId.matches(MODEL_ID)) &&
                (profile.authType != ProviderAuthType.KEY_SCHEME || profile.kind == ProviderKind.FAL) &&
                (profile.kind != ProviderKind.RUNPOD ||
                    (profile.authType == ProviderAuthType.BEARER &&
                        RunPodWire.endpointFromBase(profile.baseUrl) != null)) &&
                (profile.authType != ProviderAuthType.CUSTOM_HEADER ||
                    (profile.headerName.matches(Regex("[A-Za-z][A-Za-z0-9-]{0,63}")) &&
                        profile.headerName.lowercase(Locale.ROOT) !in
                            setOf("authorization", "host", "cookie", "content-length", "content-type",
                                "connection", "transfer-encoding", "proxy-authorization")))
        } catch (_: Exception) { false }

        private val MODEL_ID = Regex("[A-Za-z0-9._/-]{1,128}")
    }
}
