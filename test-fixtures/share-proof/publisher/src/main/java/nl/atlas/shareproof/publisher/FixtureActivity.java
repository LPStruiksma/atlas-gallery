package nl.atlas.shareproof.publisher;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Build;
import android.os.Process;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import org.json.JSONObject;

public final class FixtureActivity extends Activity {
    private static final int COMMAND_REJECTED = 42;
    private static final int CALLER_REJECTED = 43;
    private static final int SELF_CALL = 18;
    private String controlNonce, controlInvocation;
    private boolean callerControlPending;
    private static final String RECIPIENT = "nl.atlas.shareproof.recipient";
    private static boolean id(String s) { return s != null && s.matches("[a-f0-9]{32}"); }

    // Only the two fixed synthetic outputs can be committed; no caller-supplied path or bytes.
    private void atomic(File dest, byte[] bytes) throws Exception {
        File tmp = File.createTempFile("proof-", ".tmp", getFilesDir());
        try {
            try (FileOutputStream stream = new FileOutputStream(tmp)) {
                stream.write(bytes); stream.getFD().sync();
            }
            if (dest.exists()) throw new IllegalStateException("duplicate output");
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally { tmp.delete(); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != SELF_CALL || !callerControlPending) return;
        callerControlPending = false;
        try {
            if (resultCode != CALLER_REJECTED || data != null
                    || getPreferences(MODE_PRIVATE).getInt("grant-" + controlNonce, 0) != 1)
                throw new IllegalStateException("unexpected caller outcome");
            JSONObject record = new JSONObject();
            record.put("schemaVersion", 1).put("caseNonce", controlNonce).put("invocationId", controlInvocation)
                    .put("phase", "caller-control").put("api", Build.VERSION.SDK_INT)
                    .put("publisherUid", Process.myUid()).put("publisherPid", Process.myPid())
                    .put("verifiedCallerPackage", RECIPIENT).put("outcome", "caller-rejected")
                    .put("grantIssuedCount", 1);
            atomic(new File(getFilesDir(), controlNonce + "-" + controlInvocation + ".json"),
                    record.toString().getBytes(StandardCharsets.UTF_8));
            setResult(RESULT_OK, new Intent());
        } catch (Exception failure) {
            setResult(RESULT_CANCELED);
        } finally { finish(); }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent command = getIntent();
        String nonce = command.getStringExtra("caseNonce");
        String invocation = command.getStringExtra("invocationId");
        String phase = command.getStringExtra("phase");
        String caller = getCallingPackage();
        boolean valid = id(nonce) && id(invocation) && command.getExtras() != null
                && command.getExtras().keySet().equals(new java.util.HashSet<>(java.util.Arrays.asList("caseNonce", "invocationId", "phase")))
                && command.getData() == null && command.getClipData() == null
                && (command.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)) == 0;
        if (!valid) {
            setResult(COMMAND_REJECTED); finish(); return;
        }
        if (!RECIPIENT.equals(caller)
                || getPackageManager().checkSignatures(getPackageName(), caller)
                        != PackageManager.SIGNATURE_MATCH) {
            // The dedicated witness is emitted only for an observed same-signature
            // self caller, not for null/unknown caller identity.
            boolean self = getPackageName().equals(caller)
                    && getPackageManager().checkSignatures(getPackageName(), caller)
                            == PackageManager.SIGNATURE_MATCH;
            setResult(self ? CALLER_REJECTED : COMMAND_REJECTED);
            finish(); return;
        }
        // Only the authorized recipient can request this fixed negative control.
        // The nested Activity is the same signature-gated component, but its
        // actual calling package is the publisher, not the recipient.
        if ("caller-control".equals(phase)) {
            try {
                if (getPreferences(MODE_PRIVATE).getInt("grant-" + nonce, 0) != 1
                        || new File(getFilesDir(), nonce + "-" + invocation + ".json").exists()) {
                    setResult(COMMAND_REJECTED); finish(); return;
                }
                controlNonce = nonce;
                controlInvocation = invocation;
                callerControlPending = true;
                Intent nested = new Intent(this, FixtureActivity.class)
                        .putExtra("caseNonce", nonce)
                        .putExtra("invocationId", java.util.UUID.randomUUID().toString().replace("-", ""))
                        .putExtra("phase", "status");
                startActivityForResult(nested, SELF_CALL);
            } catch (Exception failure) {
                setResult(RESULT_CANCELED); finish();
            }
            return;
        }
        try {
            int count = getPreferences(MODE_PRIVATE).getInt("grant-" + nonce, 0);
            File output = new File(getFilesDir(), nonce + "-" + invocation + ".json");
            if ("stage-uncommitted".equals(phase) || "cancel-uncommitted".equals(phase)
                    || "canceled-post-kill".equals(phase)) {
                boolean stage = "stage-uncommitted".equals(phase);
                boolean reconstructed = "canceled-post-kill".equals(phase);
                File staged = new File(getFilesDir(), "synthetic-cancel-staged");
                File committed = new File(getFilesDir(), "synthetic-cancel-committed");
                String key = "cancel-state-" + nonce;
                int cancelState = getPreferences(MODE_PRIVATE).getInt(key, 0);
                if (output.exists() || count != 0 || committed.exists()
                        || (stage ? cancelState != 0 || staged.exists()
                                  : reconstructed ? cancelState != 2 || staged.exists()
                                  : cancelState != 1 || !staged.isFile())) {
                    setResult(COMMAND_REJECTED); return;
                }
                if (stage) atomic(staged, FixtureProvider.PAYLOAD);
                else if (!reconstructed && !staged.delete()) throw new IllegalStateException("cancel deletion failed");
                if (committed.exists() || (stage ? !staged.isFile() : staged.exists())
                        || (!reconstructed && !getPreferences(MODE_PRIVATE).edit().putInt(key, stage ? 1 : 2).commit()))
                    throw new IllegalStateException("uncommitted state");
                JSONObject record = new JSONObject();
                record.put("schemaVersion", 1).put("caseNonce", nonce).put("invocationId", invocation)
                        .put("phase", phase).put("api", Build.VERSION.SDK_INT)
                        .put("publisherUid", Process.myUid()).put("publisherPid", Process.myPid())
                        .put("verifiedCallerPackage", caller)
                        .put("outcome", stage ? "staged-uncommitted" : reconstructed ? "canceled-reconstructed" : "canceled-uncommitted")
                        .put("grantIssuedCount", count);
                atomic(output, record.toString().getBytes(StandardCharsets.UTF_8));
                if (stage || reconstructed) setResult(RESULT_OK, new Intent());
                else setResult(RESULT_CANCELED);
                return;
            }
            boolean grant = "grant".equals(phase) || "send".equals(phase) || "revoke-grant".equals(phase);
            boolean revoke = "revoke".equals(phase);
            if (output.exists() || (grant && count != 0)
                    || (!grant && (!(revoke || "status".equals(phase)) || count != 1))
                    || (revoke && (!getPreferences(MODE_PRIVATE).getBoolean("revoke-case-" + nonce, false)
                            || getPreferences(MODE_PRIVATE).getBoolean("revoked-" + nonce, false)))) {
                setResult(COMMAND_REJECTED); return;
            }
            Intent response = new Intent();
            if (grant) {
                File payload = new File(getFilesDir(), "synthetic-payload");
                if ("grant".equals(phase)) atomic(payload, FixtureProvider.PAYLOAD);
                else if (!payload.isFile()) throw new IllegalStateException("missing committed fixture");
                if (!getPreferences(MODE_PRIVATE).edit().putInt("grant-" + nonce, 1)
                        .putBoolean("revoke-case-" + nonce, "revoke-grant".equals(phase)).commit())
                    throw new IllegalStateException("grant count commit");
                count = 1;
                response.setAction(Intent.ACTION_SEND);
                response.setClipData(ClipData.newRawUri("synthetic", FixtureProvider.PROBE));
                response.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else if (revoke) {
                // Activity-result grants are owner-bound, not package-explicit grants.
                // The isolated fixture host checks this authority has only the exact recipient grant.
                // Revoke the fixed resource (including owners), without deleting the payload.
                revokeUriPermission(FixtureProvider.PROBE, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if (!getPreferences(MODE_PRIVATE).edit().putBoolean("revoked-" + nonce, true).commit())
                    throw new IllegalStateException("revoke state commit");
            }
            JSONObject record = new JSONObject();
            record.put("schemaVersion", 1).put("caseNonce", nonce).put("invocationId", invocation)
                    .put("phase", phase).put("api", Build.VERSION.SDK_INT)
                    .put("publisherUid", Process.myUid()).put("publisherPid", Process.myPid())
                    .put("verifiedCallerPackage", caller).put("outcome", revoke ? "revoked" : "ok")
                    .put("grantIssuedCount", count);
            atomic(output, record.toString().getBytes(StandardCharsets.UTF_8));
            if ("send".equals(phase)) {
                // A new explicit Activity launch, not an Activity result grant.
                response.setComponent(new android.content.ComponentName(RECIPIENT, RECIPIENT + ".RecipientActivity"));
                response.setType(FixtureProvider.MIME);
                response.putExtra("caseNonce", nonce).putExtra("invocationId", invocation).putExtra("phase", phase);
                startActivity(response);
                setResult(RESULT_OK);
            } else setResult(RESULT_OK, response);
        } catch (Exception failure) {
            setResult(RESULT_CANCELED);
        } finally { finish(); }
    }
}
