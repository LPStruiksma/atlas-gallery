package nl.atlas.shareproof.recipient;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.json.JSONObject;

public final class RecipientActivity extends Activity {
    private static final String PUBLISHER = "nl.atlas.shareproof.publisher";
    private static final Uri EXPECTED = Uri.parse("content://nl.atlas.shareproof.publisher.proof/probe");
    private static final String PRODUCT = "nl.atlas.gallery";
    private static final String PRODUCT_CONTROL = PRODUCT + ".featureshare.ShareProofControlActivity";
    private static final String PRODUCT_PERMISSION = PRODUCT + ".shareproof.CONTROL";
    private static final String PRODUCT_MIME = "image/png";
    private static final String PRODUCT_DIGEST = "4258699ba0181027db1c32e7d9360339ccf87658015a24cd1424a0a5bd1b329c";
    private static final int PRODUCT_LENGTH = 69;
    private boolean productCase;
    private static final String COMMAND = "nl.atlas.shareproof.recipient.COMMAND";
    private static final int REQUEST = 17;
    private static final int COMMAND_REJECTED = 41;
    private static final int PUBLISHER_REJECTED = 42;
    private String grantInvocation;
    private static final int GRANT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION;
    private final String instance = UUID.randomUUID().toString();
    private final Set<String> seen = new HashSet<>();
    private String nonce, invocation, phase;
    private Uri retained;
    private boolean awaiting, ownerFinished, revokeCase, revoked, cancelCase, canceled, rebootCase;
    private String probeError;
    private int ownerTask;
    private static HolderActivity holder;
    private BroadcastReceiver receiver;

    private static boolean id(String s) { return s != null && s.matches("[a-f0-9]{32}"); }
    private boolean command(Intent command, boolean initial) {
        String n = command.getStringExtra("caseNonce");
        String i = command.getStringExtra("invocationId");
        String p = command.getStringExtra("phase");
        if (!id(n) || !id(i) || command.getExtras() == null
                || !command.getExtras().keySet().equals(new java.util.HashSet<>(java.util.Arrays.asList("caseNonce", "invocationId", "phase")))
                || command.getData() != null || command.getClipData() != null
                || (command.getFlags() & GRANT_FLAGS) != 0 || awaiting) return false;
        if (initial ? !("grant".equals(p) || "send".equals(p) || "revoke-grant".equals(p) || "stage-uncommitted".equals(p) || "cold-ungranted".equals(p) || "product-grant".equals(p) || "product-revoke-grant".equals(p)
                || "product-stage-uncommitted".equals(p) || "product-reboot-grant".equals(p) || "product-reboot-probe".equals(p)) : !n.equals(nonce)
                || !new java.util.HashSet<>(java.util.Arrays.asList("reread", "post-kill", "status", "holder", "finish-owner", "deny", "finish-holder",
                        "publisher-reject-phase", "publisher-reject-extra", "publisher-reject-invocation",
                        "publisher-reject-replay", "publisher-reject-second-grant", "caller-control",
                        "revoke", "revoked-deny", "finish-revoked", "cancel-uncommitted", "canceled-post-kill", "finish-canceled", "direct-denials", "ungranted-mime")).contains(p)) return false;
        if (!initial && productCase && rebootCase) return false;
        if (!initial && productCase && !cancelCase) {
            if (revokeCase) {
                if (!("status".equals(p) || "revoke".equals(p) || "revoked-deny".equals(p)
                        || "finish-revoked".equals(p))) return false;
            } else if (!("reread".equals(p) || "post-kill".equals(p) || "status".equals(p)
                    || "holder".equals(p) || "finish-owner".equals(p) || "deny".equals(p)
                    || "finish-holder".equals(p) || "direct-denials".equals(p) || "ungranted-mime".equals(p))) return false;
        } else if (!initial && ("direct-denials".equals(p) || "ungranted-mime".equals(p))) return false;
        if (!initial && cancelCase != ("cancel-uncommitted".equals(p) || "canceled-post-kill".equals(p) || "finish-canceled".equals(p))) return false;
        if (!initial && cancelCase && (canceled != !"cancel-uncommitted".equals(p))) return false;
        if (!initial && ("revoke".equals(p) || "revoked-deny".equals(p) || "finish-revoked".equals(p))
                && !revokeCase) return false;
        if (!seen.add(i)) return false;
        if (initial) {
            productCase = p.startsWith("product-");
            revokeCase = "revoke-grant".equals(p) || "product-revoke-grant".equals(p);
            cancelCase = "stage-uncommitted".equals(p) || "product-stage-uncommitted".equals(p);
            rebootCase = "product-reboot-grant".equals(p) || "product-reboot-probe".equals(p);
        }
        nonce = n; invocation = i;
        switch (p) {
            case "product-grant": case "product-revoke-grant": case "product-reboot-grant": phase = "grant"; break;
            case "product-stage-uncommitted": phase = "stage-uncommitted"; break;
            case "product-reboot-probe": phase = "reboot-probe"; break;
            default: phase = p;
        }
        return true;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) { finish(); return; }
        ownerTask = getTaskId();
        Intent launch = getIntent();
        if (Intent.ACTION_SEND.equals(launch.getAction())) {
            // The explicit-delivery case is independent of the result-grant owner.
            // Exported only in this CI fixture: arbitrary callers cannot supply arbitrary
            // resources, and host acceptance independently requires the publisher grant record.
            String n = launch.getStringExtra("caseNonce");
            String i = launch.getStringExtra("invocationId");
            if (!id(n) || !id(i) || !"send".equals(launch.getStringExtra("phase"))
                    || launch.getExtras() == null
                    || !launch.getExtras().keySet().equals(new HashSet<>(java.util.Arrays.asList("caseNonce", "invocationId", "phase")))
                    || launch.getData() != null || !"application/octet-stream".equals(launch.getType())
                    || launch.getClipData() == null || launch.getClipData().getItemCount() != 1
                    || !EXPECTED.equals(launch.getClipData().getItemAt(0).getUri())
                    || (launch.getFlags() & GRANT_FLAGS) != Intent.FLAG_GRANT_READ_URI_PERMISSION) {
                finish(); return;
            }
            nonce = n; invocation = i; phase = "send";
            retained = launch.getClipData().getItemAt(0).getUri();
            read();
            return;
        }
        if (!command(launch, true)) { finish(); return; }
        if ("send".equals(phase)) { requestPublisher(); return; }
        if ("cold-ungranted".equals(phase)) { coldUngranted(); return; }
        if ("reboot-probe".equals(phase)) { rebootProbe(); return; }
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                // The fixture command protocol uses ordered shell broadcasts.
                if (!isOrderedBroadcast()) return;
                boolean accepted = false;
                try {
                    accepted = (retained != null || cancelCase) && COMMAND.equals(intent.getAction())
                            && command(intent, false);
                } catch (RuntimeException malformed) {
                    // Invalid extras cannot crash or replace the owner.
                }
                if (!accepted) {
                    setResultCode(COMMAND_REJECTED);
                    return;
                }
                switch (phase) {
                    case "holder":
                        if (ownerFinished || holder != null) { failure("InvalidPhase"); return; }
                        awaiting = true;
                        startActivity(new Intent(RecipientActivity.this, HolderActivity.class));
                        // Holder reports only after its own onResume, through the same process.
                        pendingOwner = RecipientActivity.this;
                        break;
                    case "finish-owner":
                        if (ownerFinished || !holderReady()) { failure("InvalidPhase"); return; }
                        finish();
                        break;
                    case "deny":
                        if (!ownerFinished || !holderReady()) { failure("InvalidPhase"); return; }
                        if (productCase) denyProductTerminal(); else denyRead();
                        break;
                    case "ungranted-mime":
                        if (!productCase || !ownerFinished || !holderReady()) { failure("InvalidPhase"); return; }
                        productUngrantedMime();
                        break;
                    case "finish-holder":
                        if (!ownerFinished || !holderReady()) { failure("InvalidPhase"); return; }
                        publish(null, null, null, null, true);
                        holder.finish();
                        getApplicationContext().unregisterReceiver(receiver);
                        receiver = null;
                        pendingOwner = null;
                        retained = null;
                        break;
                    default:
                        if (ownerFinished || holder != null) { failure("InvalidPhase"); return; }
                        if ("direct-denials".equals(phase)) {
                            productDirectDenials();
                        } else if ("cancel-uncommitted".equals(phase) || "canceled-post-kill".equals(phase)) {
                            requestPublisher();
                        } else if ("finish-canceled".equals(phase)) {
                            publish(null, null, null, null, true);
                            finish();
                        } else if ("revoked-deny".equals(phase) || "finish-revoked".equals(phase)) {
                            if (!revoked) { failure("InvalidPhase"); return; }
                            if ("revoked-deny".equals(phase)) {
                                if (productCase) denyProductTerminal(); else denyRead();
                            } else { publish(null, null, null, null, true); finish(); }
                        } else if ("revoke".equals(phase)) {
                            if (revoked) { failure("InvalidPhase"); return; }
                            requestPublisher();
                        } else if ("status".equals(phase) || "caller-control".equals(phase) || phase.startsWith("publisher-reject-")) requestPublisher(); else read();
                }
            }
        };
        IntentFilter filter = new IntentFilter(COMMAND);
        if (Build.VERSION.SDK_INT >= 33)
            getApplicationContext().registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        else getApplicationContext().registerReceiver(receiver, filter);
        requestPublisher();
    }

    private static RecipientActivity pendingOwner;
    private boolean holderReady() {
        return holder != null && holder.resumed && holder.getTaskId() == ownerTask;
    }

    public static final class HolderActivity extends Activity {
        private boolean resumed;
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            Intent intent = getIntent();
            if (state != null || pendingOwner == null || intent.getData() != null
                    || intent.getClipData() != null || intent.getExtras() != null
                    || (intent.getFlags() & GRANT_FLAGS) != 0
                    || getTaskId() != pendingOwner.ownerTask || holder != null) {
                finish(); return;
            }
            holder = this;
        }
        @Override protected void onResume() {
            super.onResume();
            resumed = true;
            RecipientActivity owner = pendingOwner;
            if (holder == this && owner != null && owner.awaiting && "holder".equals(owner.phase)) {
                owner.awaiting = false;
                owner.publish(null, null, null, null, true);
            }
        }
        @Override protected void onPause() { resumed = false; super.onPause(); }
        @Override protected void onDestroy() {
            if (holder == this) holder = null;
            super.onDestroy();
        }
    }

    @FunctionalInterface
    private interface DenialAttempt { void run() throws Exception; }
    private static void requireDenied(DenialAttempt attempt) throws Exception {
        try {
            attempt.run();
        } catch (SecurityException denied) {
            return;
        }
        throw new IllegalStateException("negative control permitted");
    }
    private void queryDenied(Uri uri) throws Exception {
        requireDenied(() -> {
            try (Cursor cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null) cursor.moveToFirst();
            }
        });
    }
    private void readDenied(Uri uri) throws Exception {
        requireDenied(() -> {
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                if (stream != null) stream.read();
            }
        });
    }
    private void explicitSendDenials() throws Exception {
        // Only fixed synthetic URI variants; the actual exact read grant is still held.
        for (String suffix : new String[]{"/other-token", "/unknown", "/probe/../probe", "/probe/"}) {
            Uri other = Uri.parse("content://nl.atlas.shareproof.publisher.proof" + suffix);
            queryDenied(other);
            readDenied(other);
        }
        requireDenied(() -> {
            try (android.os.ParcelFileDescriptor ignored =
                         getContentResolver().openFileDescriptor(retained, "w")) {
                // Acquiring even an unused writable descriptor is a failure.
            }
        });
    }

    // Only the canonical retained synthetic grant and fixed derived alternatives.
    // These are direct access denials, not provider-internal or MIME witnesses.
    private void productDirectDenials() {
        if (!productCase || !canonicalProductUri(retained)) { failure("InvalidPhase"); return; }
        String prefix = "content://nl.atlas.gallery.share/v1/";
        String token = retained.toString().substring(prefix.length());
        String other = token.equals("AAAAAAAAAAAAAAAAAAAAAA")
                ? "BAAAAAAAAAAAAAAAAAAAAA" : "AAAAAAAAAAAAAAAAAAAAAA";
        Uri[] alternatives = {Uri.parse(prefix + other), Uri.parse(prefix + token + "/"),
                Uri.parse(prefix + "../v1/" + token)};
        boolean denied = true;
        for (Uri alternative : alternatives) {
            try { queryDenied(alternative); } catch (Exception e) { denied = false; }
            try { readDenied(alternative); } catch (Exception e) { denied = false; }
        }
        try {
            requireDenied(() -> {
                try (android.os.ParcelFileDescriptor ignored =
                             getContentResolver().openFileDescriptor(retained, "w")) {
                    // Merely acquiring a writable descriptor is a failure.
                }
            });
        } catch (Exception e) { denied = false; }
        publish(null, null, null, denied ? "SecurityException" : "UnexpectedDirectDenialOutcome", true);
    }

    // Independent fresh-install control. No publisher Activity, grant or URI extra.
    // The first resolver operation in this recipient process is the fixed MIME call.
    private void coldUngranted() {
        String mime = null;
        String error = "SecurityException";
        try {
            mime = getContentResolver().getType(EXPECTED);
            if (Build.VERSION.SDK_INT >= 35) {
                String unknown = getContentResolver().getType(
                        Uri.parse("content://nl.atlas.shareproof.publisher.proof/unknown"));
                if (mime != null || unknown != null) error = "UnexpectedAnonymousMime";
            } else if (!"application/octet-stream".equals(mime)) {
                error = "UnexpectedLegacyMime";
            }
        } catch (Exception e) { error = "UnexpectedMimeOutcome"; }
        // Both actual access denials are required even if MIME unexpectedly succeeds.
        try { queryDenied(EXPECTED); } catch (Exception e) { error = "UnexpectedQueryOutcome"; }
        try { readDenied(EXPECTED); } catch (Exception e) { error = "UnexpectedReadOutcome"; }
        publish(mime, null, null, error, true);
    }

    // Only the original fixed URI in process memory; no URI passes to the holder.
    private void denyRead() {
        String mime = null;
        String error = null;
        boolean anonymousFailed = false;
        try {
            mime = getContentResolver().getType(retained);
            if (Build.VERSION.SDK_INT >= 35 && "deny".equals(phase)) {
                String unknown = getContentResolver().getType(
                        Uri.parse("content://nl.atlas.shareproof.publisher.proof/unknown"));
                anonymousFailed = mime != null || unknown != null;
            }
        } catch (Exception ignored) {
            anonymousFailed = Build.VERSION.SDK_INT >= 35 && "deny".equals(phase);
        }
        try (InputStream stream = getContentResolver().openInputStream(retained)) {
            if (stream != null) stream.read();
            error = "UnexpectedRead";
        } catch (Exception e) { error = e.getClass().getSimpleName(); }
        // A missing grant must deny the allowlisted metadata query as well as a real read.
        // Always attempt both independently, including if one unexpectedly succeeds.
        try { queryDenied(retained); } catch (Exception e) { error = "UnexpectedQueryOutcome"; }
        if (anonymousFailed) error = "UnexpectedAnonymousMime";
        publish(mime, null, null, error, true);
    }

    // Separate no-grant MIME control while the original URI is retained in
    // the same process, not in the URI-free holder's Intent.
    private void productUngrantedMime() {
        if (!canonicalProductUri(retained)) { failure("InvalidPhase"); return; }
        String prefix = "content://nl.atlas.gallery.share/v1/";
        String token = retained.toString().substring(prefix.length());
        String other = token.equals("AAAAAAAAAAAAAAAAAAAAAA")
                ? "BAAAAAAAAAAAAAAAAAAAAA" : "AAAAAAAAAAAAAAAAAAAAAA";
        boolean passed = true;
        try {
            String live = getContentResolver().getType(retained);
            passed = Build.VERSION.SDK_INT <= 33 ? PRODUCT_MIME.equals(live) : live == null;
        } catch (Exception e) { passed = false; }
        for (Uri alternative : new Uri[]{Uri.parse(prefix + other), Uri.parse(prefix + token + "/")}) {
            try {
                if (getContentResolver().getType(alternative) != null) passed = false;
            } catch (Exception e) { passed = false; }
        }
        publish(passed && Build.VERSION.SDK_INT <= 33 ? PRODUCT_MIME : null,
                null, null, passed ? null : "UnexpectedMimeOutcome", true);
    }

    // Terminal product proof is query/read only. MIME mediation is a separate
    // phase, not inferred from a missing URI grant.
    private void denyProductTerminal() {
        if (!canonicalProductUri(retained)) { failure("InvalidPhase"); return; }
        String error = "SecurityException";
        try { queryDenied(retained); } catch (Exception e) { error = "UnexpectedQueryOutcome"; }
        try { readDenied(retained); } catch (Exception e) { error = "UnexpectedReadOutcome"; }
        publish(null, null, null, error, true);
    }

    private File retentionFile() {
        return new File(getFilesDir(), "reboot-" + nonce + ".retained");
    }
    private void clearRetention() {
        File[] all = getFilesDir().listFiles();
        if (all != null) for (File f : all) if (f.getName().endsWith(".retained")) f.delete();
    }

    // After a real reboot: the same installed recipient probes the one URI it
    // retained for this case. No grant may exist; MIME must be a real null and
    // query/read must throw SecurityException. Then the control reports cleanup.
    private void rebootProbe() {
        String error = "SecurityException";
        try {
            File f = retentionFile();
            File[] all = getFilesDir().listFiles();
            int count = 0;
            if (all != null) for (File x : all) if (x.getName().endsWith(".retained")) count++;
            if (!f.isFile() || count != 1 || f.length() > 128) throw new IllegalStateException("retention");
            retained = Uri.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (!canonicalProductUri(retained)) throw new IllegalStateException("retention");
        } catch (Exception e) {
            clearRetention();
            failure("RetentionInvalid");
            finish();
            return;
        }
        if (checkUriPermission(retained, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) != android.content.pm.PackageManager.PERMISSION_DENIED)
            error = "UnexpectedGrant";
        try {
            if (getContentResolver().getType(retained) != null) error = "UnexpectedMime";
        } catch (Exception e) { error = "UnexpectedMimeOutcome"; }
        try { queryDenied(retained); } catch (Exception e) { error = "UnexpectedQueryOutcome"; }
        try { readDenied(retained); } catch (Exception e) { error = "UnexpectedReadOutcome"; }
        probeError = error;
        requestPublisher();
    }

    // Product mode has one fixed component and bounded phases, never a
    // caller-selected package, URI, payload or arbitrary phase. No raw URI is published.
    private static boolean canonicalProductUri(Uri uri) {
        if (uri == null) return false;
        String raw = uri.toString();
        String prefix = "content://nl.atlas.gallery.share/v1/";
        if (!raw.startsWith(prefix)) return false;
        String token = raw.substring(prefix.length());
        if (!token.matches("[A-Za-z0-9_-]{22}")) return false;
        int flags = android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING;
        try {
            byte[] decoded = android.util.Base64.decode(token, flags);
            return decoded.length == 16 && token.equals(android.util.Base64.encodeToString(decoded, flags));
        } catch (IllegalArgumentException malformed) { return false; }
    }

    private static boolean productUriControls() {
        String prefix = "content://nl.atlas.gallery.share/v1/";
        String good = "AAAAAAAAAAAAAAAAAAAAAA";
        return canonicalProductUri(Uri.parse(prefix + good))
                && !canonicalProductUri(Uri.parse(prefix + "AAAAAAAAAAAAAAAAAAAAAB"))
                && !canonicalProductUri(Uri.parse(prefix + good + "="))
                && !canonicalProductUri(Uri.parse(prefix + good + "?x=1"))
                && !canonicalProductUri(Uri.parse(prefix + good + "/"))
                && !canonicalProductUri(Uri.parse(prefix + "%41" + good.substring(1)))
                && !canonicalProductUri(Uri.parse("content://nl.atlas.gallery.share.other/v1/" + good));
    }

    private void requestPublisher() {
        awaiting = true;
        if (productCase) {
            if (!productUriControls()
                    || checkSelfPermission(PRODUCT_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    || getPackageManager().checkSignatures(getPackageName(), PRODUCT)
                        != android.content.pm.PackageManager.SIGNATURE_MATCH) {
                awaiting = false;
                failure("ProductControlPermissionInvalid");
                return;
            }
        }
        Intent request = new Intent().setComponent(productCase
                ? new ComponentName(PRODUCT, PRODUCT_CONTROL)
                : new ComponentName(PUBLISHER, PUBLISHER + ".FixtureActivity"));
        String publisherPhase = phase;
        String publisherInvocation = invocation;
        if ("grant".equals(phase)) grantInvocation = invocation;
        switch (phase) {
            case "publisher-reject-phase": publisherPhase = "invalid"; break;
            case "publisher-reject-extra":
                publisherPhase = "status"; request.putExtra("unexpected", "fixed"); break;
            case "publisher-reject-invocation":
                publisherPhase = "status"; publisherInvocation = "invalid"; break;
            case "publisher-reject-replay":
                publisherPhase = "grant"; publisherInvocation = grantInvocation; break;
            case "publisher-reject-second-grant": publisherPhase = "grant"; break;
        }
        request.putExtra("caseNonce", nonce).putExtra("invocationId", publisherInvocation).putExtra("phase", publisherPhase);
        startActivityForResult(request, REQUEST);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST || !awaiting) return;
        awaiting = false;
        if ("send".equals(phase)) {
            // Requester is never the delivery recipient and never publishes a read record.
            finish();
            return;
        }
        if (phase.startsWith("publisher-reject-")) {
            if (resultCode == PUBLISHER_REJECTED && data == null) failure("PublisherCommandRejected");
            else failure("UnexpectedPublisherOutcome");
            return;
        }
        if ("stage-uncommitted".equals(phase) || "cancel-uncommitted".equals(phase) || "canceled-post-kill".equals(phase)) {
            boolean stage = "stage-uncommitted".equals(phase);
            boolean emptySuccess = stage || "canceled-post-kill".equals(phase);
            if (emptySuccess ? resultCode != RESULT_OK || data == null || data.getData() != null
                    || data.getClipData() != null || (data.getFlags() & GRANT_FLAGS) != 0
                    : resultCode != RESULT_CANCELED || data != null) {
                failure("UnexpectedPublisherOutcome"); return;
            }
            try {
                // Product stages never carry a token; a fixed canonical token must deny.
                Uri uncommitted = Uri.parse(productCase
                        ? "content://nl.atlas.gallery.share/v1/AAAAAAAAAAAAAAAAAAAAAA"
                        : "content://nl.atlas.shareproof.publisher.proof/canceled");
                queryDenied(uncommitted);
                readDenied(uncommitted);
                canceled = !stage;
                failure("SecurityException");
            } catch (Exception e) { failure("UnexpectedUncommittedAccess"); }
            return;
        }
        if (resultCode != RESULT_OK || data == null) { failure("PublisherRejected"); return; }
        if (productCase) {
            if ("reboot-probe".equals(phase)) {
                String error = probeError;
                if (data.getData() != null || data.getClipData() != null || (data.getFlags() & GRANT_FLAGS) != 0)
                    error = "UnexpectedGrant";
                clearRetention();
                publish(null, null, null, error, true);
                finish();
                return;
            }
            if ("status".equals(phase) || "revoke".equals(phase)) {
                if (data.getData() != null || data.getClipData() != null || (data.getFlags() & GRANT_FLAGS) != 0) {
                    failure("UnexpectedGrant"); return;
                }
                if ("revoke".equals(phase)) revoked = true;
                publish(null, null, null, null, true);
                return;
            }
            if (!"grant".equals(phase) || !Intent.ACTION_SEND.equals(data.getAction())
                    || data.getData() != null || !PRODUCT_MIME.equals(data.getType())
                    || data.getClipData() == null || data.getClipData().getItemCount() != 1
                    || !canonicalProductUri(data.getClipData().getItemAt(0).getUri())
                    || (data.getFlags() & GRANT_FLAGS) != Intent.FLAG_GRANT_READ_URI_PERMISSION) {
                failure("InvalidGrant"); return;
            }
            retained = data.getClipData().getItemAt(0).getUri();
            if (checkUriPermission(retained, Process.myPid(), Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                failure("InvalidGrant"); return;
            }
            if (rebootCase) {
                // Reboot-only retention: this one received canonical URI, private to this
                // app and bound to this case, never in evidence, never regranted.
                try {
                    writePrivate(retentionFile(), retained.toString().getBytes(StandardCharsets.UTF_8));
                } catch (Exception e) { failure("RetentionFailed"); return; }
            }
            read();
            return;
        }
        if ("grant".equals(phase) || "revoke-grant".equals(phase)) {
            if (!Intent.ACTION_SEND.equals(data.getAction()) || data.getClipData() == null
                    || data.getClipData().getItemCount() != 1
                    || !EXPECTED.equals(data.getClipData().getItemAt(0).getUri())
                    || (data.getFlags() & GRANT_FLAGS) != Intent.FLAG_GRANT_READ_URI_PERMISSION) {
                failure("InvalidGrant"); return;
            }
            retained = data.getClipData().getItemAt(0).getUri();
            read();
        } else if ("status".equals(phase) || "caller-control".equals(phase) || "revoke".equals(phase)) {
            if (data.getData() != null || data.getClipData() != null || (data.getFlags() & GRANT_FLAGS) != 0) {
                failure("UnexpectedGrant"); return;
            }
            if ("revoke".equals(phase)) revoked = true;
            publish(null, null, null, null, true);
        }
    }

    private void read() {
        String mime = null;
        Integer length = null;
        String hash = null;
        String error = null;
        try {
            if (!(productCase ? canonicalProductUri(retained) : EXPECTED.equals(retained)))
                throw new SecurityException("wrong resource");
            mime = getContentResolver().getType(retained); // first resolver call of this invocation
            if (productCase && !PRODUCT_MIME.equals(mime)) throw new IllegalStateException("product MIME");
            if ("post-kill".equals(phase)) {
                // After the cold resolver call, independently exercise a direct
                // grant-bearing client transaction, with actual Binder UID evidence.
                try (android.content.ContentProviderClient client =
                             getContentResolver().acquireUnstableContentProviderClient(retained)) {
                    if (client == null || !(productCase ? PRODUCT_MIME : "application/octet-stream").equals(client.getType(retained)))
                        throw new IllegalStateException("direct MIME");
                }
            }
            try (Cursor cursor = getContentResolver().query(retained,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst() || cursor.getCount() != 1
                        || !(productCase ? "share.png" : "synthetic.bin").equals(cursor.getString(0))
                        || cursor.isNull(1) || cursor.getLong(1) != (productCase ? PRODUCT_LENGTH : 21)) throw new IllegalStateException("metadata");
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            int total = 0;
            try (InputStream stream = getContentResolver().openInputStream(retained)) {
                if (stream == null) throw new IllegalStateException("missing stream");
                byte[] buffer = new byte[128];
                int n;
                while ((n = stream.read(buffer)) != -1) {
                    total += n;
                    if (total > 128) throw new IllegalStateException("synthetic size bound");
                    digest.update(buffer, 0, n);
                }
            }
            length = total;
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) sb.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            hash = sb.toString();
            if (productCase && (total != PRODUCT_LENGTH || !PRODUCT_DIGEST.equals(hash)))
                throw new IllegalStateException("product synthetic payload mismatch");
            if ("send".equals(phase)) explicitSendDenials();
        } catch (Exception e) { error = e.getClass().getSimpleName(); }
        publish(mime, length, hash, error, true);
    }
    private void failure(String code) { publish(null, null, null, code, true); }
    private void publish(String mime, Integer length, String hash, String error, boolean released) {
        try {
            if (productCase && "grant".equals(phase) && error == null) {
                // Bind the retained result URI to this invocation without persisting the URI.
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                        (nonce + ":" + invocation + ":" + retained.toString()).getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder();
                for (byte b : digest) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
                writePrivate(new File(getFilesDir(), nonce + "-" + invocation + ".grant-witness"),
                        hex.toString().getBytes(StandardCharsets.UTF_8));
            }
            JSONObject record = new JSONObject();
            record.put("schemaVersion", 2).put("caseNonce", nonce).put("invocationId", invocation)
                    .put("phase", phase).put("api", Build.VERSION.SDK_INT)
                    .put("uid", Process.myUid()).put("pid", Process.myPid())
                    .put("taskId", ownerTask).put("activityInstanceId", instance)
                    .put("mime", mime == null ? JSONObject.NULL : mime)
                    .put("length", length == null ? JSONObject.NULL : length)
                    .put("sha256", hash == null ? JSONObject.NULL : hash)
                    .put("exceptionClass", error == null ? JSONObject.NULL : error)
                    .put("released", released).put("ownerFinished", ownerFinished);
            File target = new File(getFilesDir(), nonce + "-" + invocation + ".json");
            writePrivate(target, record.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception failure) { finish(); }
    }

    private void writePrivate(File target, byte[] bytes) throws Exception {
        if (target.exists()) throw new IllegalStateException("duplicate result");
        File tmp = File.createTempFile("proof-", ".tmp", getFilesDir());
        try {
            try (FileOutputStream stream = new FileOutputStream(tmp)) {
                stream.write(bytes); stream.getFD().sync();
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally { tmp.delete(); }
    }

    @Override protected void onDestroy() {
        // Only the intentional normal owner finish may retain the process receiver.
        if (isFinishing() && "finish-owner".equals(phase) && holderReady()) {
            ownerFinished = true;
            publish(null, null, null, null, true);
        } else if (receiver != null) {
            getApplicationContext().unregisterReceiver(receiver);
            receiver = null;
            pendingOwner = null;
        }
        super.onDestroy();
    }
}
