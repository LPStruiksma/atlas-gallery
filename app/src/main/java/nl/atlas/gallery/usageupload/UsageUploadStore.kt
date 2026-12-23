package nl.atlas.gallery.usageupload

import android.content.Context
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import nl.atlas.gallery.featureaiedit.settings.ProviderCredentialVault

/** What Settings shows about the daily upload. */
internal data class UsageUploadState(
    val on: Boolean = false,
    val keySet: Boolean = false,
    val lastOkMs: Long? = null,
    /** The real reason of the newest failure, for example "HTTP 401 Bad credentials". */
    val lastFailure: String? = null
)

/**
 * USAGE-2 (#2160): the switch, what was already sent and the whole record of every failure since
 * the last good upload. Off until the owner turns it on. The upload key is in the Keystore-backed
 * [ProviderCredentialVault], never here.
 */
internal class UsageUploadStore private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("atlas_usage_upload", Context.MODE_PRIVATE)
    private val vault = ProviderCredentialVault(app)
    private val root = File(app.noBackupFilesDir, "usage-upload")
    private val failures = File(root, "failures.txt")
    private val traces = File(root, "traces")
    private val mutable = MutableStateFlow(read())
    val state: StateFlow<UsageUploadState> = mutable.asStateFlow()

    private fun read() = UsageUploadState(
        on = prefs.getBoolean(ON, false),
        keySet = prefs.getBoolean(KEY_SET, false),
        lastOkMs = prefs.getLong(LAST_OK, 0L).takeIf { it > 0L },
        lastFailure = prefs.getString(LAST_FAILURE, null))

    private inline fun edit(change: android.content.SharedPreferences.Editor.() -> Unit) {
        synchronized(this) {
            prefs.edit().apply(change).apply()
            mutable.value = read()
        }
    }

    fun setOn(on: Boolean) {
        edit { putBoolean(ON, on); remove(LAST_FAILURE) }
        // Off means nothing waits to leave the phone.
        if (!on) traces.deleteRecursively()
    }

    /** Blocking: Keystore and disk. */
    fun saveKey(key: String) { vault.put(KEY_ID, key); edit { putBoolean(KEY_SET, true); remove(LAST_FAILURE) } }
    fun removeKey() { vault.delete(KEY_ID); edit { putBoolean(KEY_SET, false) } }
    fun key(): String? = vault.get(KEY_ID)

    /** First local day (yyyymmdd) the next usage file holds: the last sent day may have been partial. */
    var usageFrom: Int
        get() = prefs.getInt(USAGE_FROM, 0)
        set(value) = edit { putInt(USAGE_FROM, value) }
    var speedTestSentMs: Long
        get() = prefs.getLong(SPEED_SENT, 0L)
        set(value) = edit { putLong(SPEED_SENT, value) }

    fun uploaded(nowMs: Long) {
        failures.delete()
        edit { putLong(LAST_OK, nowMs); remove(LAST_FAILURE) }
    }

    fun failed(summary: String, record: String, nowMs: Long) {
        try {
            root.mkdirs()
            failures.appendText("${Instant.ofEpochMilli(nowMs)} $summary\n${record.trimEnd()}\n\n")
        } finally {
            edit { putString(LAST_FAILURE, summary) }
        }
    }

    fun queueTrace(name: String, gzip: ByteArray) {
        check(traces.isDirectory || traces.mkdirs()) { "Cannot create ${traces.path}" }
        val pending = File(root, "$name.pending")
        pending.writeBytes(gzip)
        check(pending.renameTo(File(traces, name))) { "Cannot queue $name" }
    }
    fun queuedTraces(): List<File> = traces.listFiles()?.sortedBy { it.name }.orEmpty()

    /**
     * Appended to the diagnostics text: state and whole failure records. They come from GitHub's
     * reply and Atlas's own files; the client has already taken the key out.
     */
    fun diagnostics(): String = buildString {
        val s = state.value
        append("Usage upload: ").append(if (s.on) "on" else "off")
            .append(", key ").append(if (s.keySet) "set" else "not set")
            .append(", last upload epoch ms ").append(s.lastOkMs ?: "none").append('\n')
        if (failures.isFile) append("Usage upload failures since then\n")
            .append(failures.readText())
    }

    companion object {
        private const val ON = "on"
        private const val KEY_SET = "key_set"
        private const val LAST_OK = "last_ok_ms"
        private const val LAST_FAILURE = "last_failure"
        private const val USAGE_FROM = "usage_from_ymd"
        private const val SPEED_SENT = "speed_test_sent_ms"
        private const val KEY_ID = "usage-upload"

        @Volatile private var instance: UsageUploadStore? = null
        fun get(context: Context): UsageUploadStore = instance ?: synchronized(this) {
            instance ?: UsageUploadStore(context).also { instance = it }
        }

        /** GitHub tokens are letters, digits and underscores; anything else is a wrong paste. */
        fun normalizeKey(pasted: String): String? =
            pasted.trim().takeIf { Regex("[A-Za-z0-9_]{20,255}").matches(it) }
    }
}
