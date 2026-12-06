package nl.atlas.gallery.featureshare

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

/**
 * #1124 CI-only proof control (shareProof build type only; never in debug,
 * release or nonMinifiedRelease). Drives the actual production
 * [ShareDerivativeProvider]/[ShareDerivativeStore] with one fixed synthetic PNG
 * for the synthetic recipient's fixed phase protocol
 * (docs/testing/SHARE_PROVIDER_PROOF.md). Accepts no URI, file, bytes,
 * component or free-form phase: only `caseNonce`, `invocationId` and a fixed
 * phase, from the exact same-signature recipient package. No clock, record or
 * store hook: publication, expiry and cleanup are the production code paths.
 *
 * Private evidence written to filesDir, read by the host through run-as:
 * `<nonce>-<invocation>.json` (publisher record schema v1) and, for a grant,
 * `<nonce>-<invocation>.expiry` (elapsed bracket + persisted record fields;
 * never the token or a path).
 */
class ShareProofControlActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            handle(savedInstanceState == null)
        } catch (failure: Exception) {
            recordFailure(failure)
            setResult(RESULT_CANCELED)
        } finally {
            finish()
        }
    }

    /**
     * Full proof-control failure record (phase, ids, exception, stack, store
     * failures) appended to `files/proof-control-failures.log` and the log; the
     * host harness copies both into failure-diagnostics.json. The token is never
     * in it (store failures already replace it).
     */
    private fun recordFailure(failure: Exception) {
        val stack = java.io.StringWriter().also { failure.printStackTrace(java.io.PrintWriter(it)) }.toString()
        val storeFailures = try {
            val (kept, dropped) = ShareDerivativeProvider.store(this).failures()
            kept.joinToString("\n") + "\nstore failures dropped: $dropped"
        } catch (e: Exception) {
            "store failures unavailable: " + e
        }
        val text = "elapsed=${SystemClock.elapsedRealtime()} phase=${intent.getStringExtra("phase")} " +
            "caseNonce=${intent.getStringExtra("caseNonce")} invocationId=${intent.getStringExtra("invocationId")}\n" +
            stack + storeFailures + "\n---\n"
        android.util.Log.e("AtlasShareProof", text)
        try {
            FileOutputStream(File(filesDir, "proof-control-failures.log"), true).use { it.write(text.toByteArray()) }
        } catch (e: java.io.IOException) {
            android.util.Log.e("AtlasShareProof", "failure log write failed", e)
        }
    }

    private fun handle(fresh: Boolean) {
        val command = intent
        val extras = command.extras
        val nonce = command.getStringExtra("caseNonce")
        val invocation = command.getStringExtra("invocationId")
        val phase = command.getStringExtra("phase")
        val valid = fresh && extras != null &&
            extras.keySet() == setOf("caseNonce", "invocationId", "phase") &&
            ID.matches(nonce.orEmpty()) && ID.matches(invocation.orEmpty()) &&
            command.data == null && command.clipData == null && command.action == null &&
            (command.flags and GRANT_FLAGS) == 0 && phase in PHASES
        if (!valid) {
            setResult(COMMAND_REJECTED)
            return
        }
        val caller = callingPackage
        if (caller != RECIPIENT ||
            packageManager.checkSignatures(packageName, caller) != PackageManager.SIGNATURE_MATCH
        ) {
            val self = caller == packageName
            setResult(if (self) CALLER_REJECTED else COMMAND_REJECTED)
            return
        }
        nonce!!; invocation!!; phase!!
        val output = File(filesDir, "$nonce-$invocation.json")
        if (output.exists()) {
            setResult(COMMAND_REJECTED)
            return
        }
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val count = prefs.getInt("grant-$nonce", 0)
        val store = ShareDerivativeProvider.store(this)
        when (phase) {
            "grant" -> {
                if (count != 0 || prefs.contains("token-$nonce") || prefs.contains("cancel-$nonce")) {
                    setResult(COMMAND_REJECTED)
                    return
                }
                // Genuine elapsed samples bracketing the normal production publication.
                val before = SystemClock.elapsedRealtime()
                val published = ShareDerivativeProvider.publish(
                    this, MIME, PNG.size.toLong(), ByteArrayInputStream(PNG),
                )
                val after = SystemClock.elapsedRealtime()
                if (published !is ShareDerivativeProvider.Companion.PublishResult.Published) {
                    throw IllegalStateException("publish: $published")
                }
                val token = published.uri.lastPathSegment!!
                val persisted = store.persistedRecord(token) ?: throw IllegalStateException("record missing")
                if (!prefs.edit().putInt("grant-$nonce", 1).putString("token-$nonce", token).commit()) {
                    throw IllegalStateException("case state commit")
                }
                atomic(
                    File(filesDir, "$nonce-$invocation.expiry"),
                    JSONObject()
                        .put("elapsedBefore", before)
                        .put("elapsedAfter", after)
                        .put("published", persisted.published)
                        .put("deadline", persisted.deadline)
                        .put("bootCount", persisted.bootCount)
                        .put("caseKeySha256", key(token))
                        .toString().toByteArray(),
                )
                writeRecord(output, nonce, invocation, phase, caller, "ok", 1)
                val response = Intent(Intent.ACTION_SEND)
                    .setType(MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                response.clipData = ClipData.newRawUri("", published.uri)
                setResult(RESULT_OK, response)
            }
            "status" -> {
                if (count != 1) {
                    setResult(COMMAND_REJECTED)
                    return
                }
                writeRecord(output, nonce, invocation, phase, caller, "ok", 1)
                setResult(RESULT_OK, Intent())
            }
            "revoke" -> {
                val token = prefs.getString("token-$nonce", null)
                if (count != 1 || token == null || prefs.getBoolean("revoked-$nonce", false)) {
                    setResult(COMMAND_REJECTED)
                    return
                }
                // Resource-wide two-argument revocation of this case's exact URI
                // (includes Activity-result owners); never package-specific.
                revokeUriPermission(ShareDerivativeProvider.uriFor(this, token), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (!prefs.edit().putBoolean("revoked-$nonce", true).commit()) {
                    throw IllegalStateException("revoke state commit")
                }
                writeRecord(output, nonce, invocation, phase, caller, "revoked", 1)
                setResult(RESULT_OK, Intent())
            }
            "reboot-probe" -> {
                val token = prefs.getString("token-$nonce", null)
                if (count != 1 || token == null) {
                    setResult(COMMAND_REJECTED)
                    return
                }
                // Provider-owned cleanup on the new boot; the eligibility
                // predicate alone decides. No record rewrite, no explicit revoke.
                store.cleanup()
                val dir = File(cacheDir, "atlas-share-v1/committed")
                val gone = store.resolve(token) == null &&
                    listOf(".rec", ".bin", ".tok").none { File(dir, key(token) + it).exists() }
                prefs.edit().remove("token-$nonce").commit()
                writeRecord(output, nonce, invocation, phase, caller, if (gone) "reboot-invalidated" else "reboot-entry-remained", 1)
                setResult(RESULT_OK, Intent())
            }
            "stage-uncommitted", "cancel-uncommitted", "canceled-post-kill" -> cancelCase(store, prefs, output, nonce, invocation, phase, caller, count)
        }
    }

    // Two fixed synthetic stages: A is explicitly canceled, B is abandoned in the
    // process. After an external kill the recreated store must have removed both,
    // with the committed set unchanged and nothing granted.
    private fun cancelCase(
        store: ShareDerivativeStore,
        prefs: android.content.SharedPreferences,
        output: File,
        nonce: String,
        invocation: String,
        phase: String,
        caller: String,
        count: Int,
    ) {
        val state = prefs.getInt("cancel-$nonce", 0)
        val staging = File(cacheDir, "atlas-share-v1/staging")
        val committedDir = File(cacheDir, "atlas-share-v1/committed")
        fun parts() = staging.listFiles()?.count { it.name.endsWith(".part") } ?: -1
        fun committed() = committedDir.listFiles()?.map { it.name }?.sorted()?.joinToString(",") ?: "?"
        val ok = count == 0 && when (phase) {
            "stage-uncommitted" -> state == 0 && pending.isEmpty()
            "cancel-uncommitted" -> state == 1 && pending.size == 2
            else -> state == 2 && pending.isEmpty()
        }
        if (!ok) {
            setResult(COMMAND_REJECTED)
            return
        }
        when (phase) {
            "stage-uncommitted" -> {
                store.cleanup()
                val before = committed()
                repeat(2) {
                    val staged = store.stage(MIME, PNG.size.toLong()) as? ShareDerivativeStore.StageResult.Staged
                        ?: throw IllegalStateException("stage refused")
                    store.write(staged.stage, ByteArrayInputStream(PNG))?.let { throw IllegalStateException(it) }
                    pending += staged.stage
                }
                if (parts() != 2 || committed() != before) throw IllegalStateException("uncommitted state")
                if (!prefs.edit().putInt("cancel-$nonce", 1).putString("committed-$nonce", before).commit()) {
                    throw IllegalStateException("cancel state commit")
                }
                writeRecord(output, nonce, invocation, phase, caller, "staged-uncommitted", 0)
                setResult(RESULT_OK, Intent())
            }
            "cancel-uncommitted" -> {
                store.cancel(pending.removeAt(0))
                if (parts() != 1 || committed() != prefs.getString("committed-$nonce", null)) {
                    throw IllegalStateException("cancel state")
                }
                if (!prefs.edit().putInt("cancel-$nonce", 2).commit()) throw IllegalStateException("cancel state commit")
                writeRecord(output, nonce, invocation, phase, caller, "canceled-uncommitted", 0)
                setResult(RESULT_CANCELED)
            }
            else -> {
                // New process: the store's recovery removes the abandoned stage.
                store.cleanup()
                if (parts() != 0 || committed() != prefs.getString("committed-$nonce", null)) {
                    throw IllegalStateException("reconstructed state")
                }
                writeRecord(output, nonce, invocation, phase, caller, "canceled-reconstructed", 0)
                setResult(RESULT_OK, Intent())
            }
        }
    }

    private fun writeRecord(output: File, nonce: String, invocation: String, phase: String, caller: String, outcome: String, count: Int) {
        val record = JSONObject()
            .put("schemaVersion", 1).put("caseNonce", nonce).put("invocationId", invocation)
            .put("phase", phase).put("api", Build.VERSION.SDK_INT)
            .put("publisherUid", Process.myUid()).put("publisherPid", Process.myPid())
            .put("verifiedCallerPackage", caller).put("outcome", outcome)
            .put("grantIssuedCount", count)
        atomic(output, record.toString().toByteArray())
    }

    private fun atomic(dest: File, bytes: ByteArray) {
        val tmp = File.createTempFile("proof-", ".tmp", filesDir)
        try {
            FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
            check(!dest.exists()) { "duplicate output" }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
    }

    private companion object {
        const val RECIPIENT = "nl.atlas.shareproof.recipient"
        const val PREFS = "share-proof-control"
        const val MIME = "image/png"
        const val COMMAND_REJECTED = 42
        const val CALLER_REJECTED = 43
        val ID = Regex("[a-f0-9]{32}")
        val PHASES = setOf("grant", "status", "revoke", "reboot-probe", "stage-uncommitted", "cancel-uncommitted", "canceled-post-kill")
        const val GRANT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        val pending = mutableListOf<ShareDerivativeStore.Stage>()

        // The fixed synthetic PNG of docs/testing/SHARE_PROVIDER_PROOF.md (69 bytes).
        val PNG: ByteArray = Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQMgkDAAD4AJ3MaiF4AAAAAElFTkSuQmCC")

        fun key(token: String): String = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.US_ASCII)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
