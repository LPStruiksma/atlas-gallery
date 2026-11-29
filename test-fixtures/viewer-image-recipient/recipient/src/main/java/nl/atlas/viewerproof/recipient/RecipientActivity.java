package nl.atlas.viewerproof.recipient;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.security.MessageDigest;
import java.util.UUID;

/**
 * Test-only foreground recipient. An OS-authenticated ATLAS result caller may
 * prearm exactly one synthetic case; no provider, broadcast, shell receipt,
 * general reader, or access to non-armed URIs. Never display URI or image bytes.
 */
public final class RecipientActivity extends Activity {
    private static final String CONTROL = "nl.atlas.viewerproof.CONTROL";
    private static final String ATLAS = "nl.atlas.gallery";
    private static final int GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION
        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
    private static final int MAX_BYTES = 8192;
    private final String instance = UUID.randomUUID().toString().replace("-", "");
    private SharedPreferences state;
    private TextView receipt;
    private boolean handled;
    private boolean bound;
    private boolean destroyedMarkerRequired;
    private String nonce = "-", action = "-", phase = "-", marker = "-";
    private String mime = "-", digest = "-", sensitive = "-";
    private int length, flags;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = getSharedPreferences("one-case", MODE_PRIVATE);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(16, 16, 16, 16);
        receipt = new TextView(this);
        receipt.setTextIsSelectable(false);
        receipt.setText("Waiting for focus");
        layout.addView(receipt);
        Button done = new Button(this);
        done.setText("Finish proof");
        done.setAllCaps(false);
        done.setOnClickListener(v -> finish());
        layout.addView(done);
        setContentView(layout);
        if (saved != null) {
            handled = true;
            fail();
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handled = true;
        destroyedMarkerRequired = false;
        fail();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused || handled) return;
        handled = true;
        try {
            noBroadPermission();
            Intent i = getIntent();
            if (CONTROL.equals(i.getAction())) handleControl(i);
            else if (Intent.ACTION_ATTACH_DATA.equals(i.getAction())) handleAttach(i);
            else fail();
        } catch (Exception e) {
            // Exception messages can carry URI or clip contents. Never display them.
            fail(e instanceof ProofFailure ? ((ProofFailure)e).code :
                e instanceof SecurityException ? "SECURITY" :
                e instanceof java.io.FileNotFoundException ? "FILE_NOT_FOUND" : "CONDITION");
        }
    }

    private static final class ProofFailure extends RuntimeException {
        final String code;
        ProofFailure(String code) { this.code = code; }
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalStateException("proof condition");
    }

    private static String required(String value) {
        require(value != null);
        return value;
    }

    private void save(SharedPreferences.Editor editor) {
        require(editor.commit());
    }

    private void noBroadPermission() throws Exception {
        String[] permissions = getPackageManager().getPackageInfo(
            getPackageName(), PackageManager.GET_PERMISSIONS).requestedPermissions;
        require(permissions == null || permissions.length == 0);
        for (String p : new String[] {
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.INTERNET"
        }) require(checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED);
    }

    private static Uri canonical(String value) {
        require(value != null && value.matches("content://media/external_primary/images/media/[1-9][0-9]{0,18}"));
        Uri uri = Uri.parse(value);
        require(Long.parseLong(required(uri.getLastPathSegment())) > 0);
        return uri;
    }

    private void denyRead(Uri uri) throws Exception {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            throw new ProofFailure("UNEXPECTED_READ");
        } catch (SecurityException denied) {
            // Actual fresh open was refused; a null stream or missing file is not proof.
        }
    }

    private void denyWrite(Uri uri) throws Exception {
        try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(uri, "rw")) {
            throw new ProofFailure("UNEXPECTED_WRITE");
        } catch (SecurityException denied) {
            // No mutation is made even if open was unexpectedly allowed.
        }
    }

    private void denyPersist(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            throw new ProofFailure("UNEXPECTED_PERSIST");
        } catch (SecurityException denied) {
            // An unexpected grant is terminal, never revoked to turn the test green.
        }
    }

    private void readSelected(Uri uri) throws Exception {
        require(uri.equals(canonical(state.getString("selected", null))));
        require("image/png".equals(getContentResolver().getType(uri)));
        // Confirm this row has the synthetic case name, path and publisher identity
        // before opening. If the platform hides provenance, the proof fails closed.
        String[] projection = {
            MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME
        };
        try (Cursor c = getContentResolver().query(uri, projection, null, null, null)) {
            require(c != null && c.moveToFirst());
            require(("ATLAS1160-" + nonce + "-selected.png").equals(c.getString(0)));
            require("Pictures/ATLAS-1160-Test/".equals(c.getString(1)));
            if (!ATLAS.equals(c.getString(2))) throw new ProofFailure("PROVENANCE");
            require(!c.moveToNext());
        }
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[1024];
        int total = 0;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            require(in != null);
            int n;
            while ((n = in.read(buffer)) != -1) {
                require(n > 0 && total + n <= MAX_BYTES);
                sha.update(buffer, 0, n);
                total += n;
            }
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : sha.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        require(total == state.getInt("length", -1));
        require(hex.toString().equals(state.getString("digest", null)));
        mime = "image/png";
        length = total;
        digest = hex.toString();
    }

    private static void exactClip(ClipData clip, Uri expected) {
        require(clip != null && clip.getItemCount() == 1);
        ClipDescription desc = clip.getDescription();
        require(desc.getMimeTypeCount() == 1 && "image/png".equals(desc.getMimeType(0)));
        ClipData.Item item = clip.getItemAt(0);
        require(expected.equals(item.getUri()) && item.getIntent() == null &&
            item.getText() == null && item.getHtmlText() == null);
    }

    private void handleControl(Intent i) throws Exception {
        require(ATLAS.equals(getCallingPackage()) && i.getData() == null &&
            i.getType() == null && i.getClipData() == null && (i.getFlags() & GRANTS) == 0);
        nonce = required(i.getStringExtra("nonce"));
        action = required(i.getStringExtra("action"));
        phase = required(i.getStringExtra("phase"));
        require(nonce.matches("[a-f0-9]{32}\\.(Bcore|Bsetup|Bdefault|C)\\.[a-f0-9]{32}"));
        require("B".equals(action) || "C".equals(action));
        require(("C".equals(action)) == nonce.contains(".C."));
        Uri selected = canonical(i.getStringExtra("selected"));
        Uri sibling = canonical(i.getStringExtra("sibling"));
        require(!selected.equals(sibling));
        int expectedLength = i.getIntExtra("length", -1);
        String expectedDigest = required(i.getStringExtra("digest"));
        require(expectedLength > 0 && expectedLength <= MAX_BYTES && expectedDigest.matches("[a-f0-9]{64}"));

        require("prearm".equals(phase) || "revoked".equals(phase) ||
            ("C".equals(action) && ("clipboard".equals(phase) || "returned".equals(phase))));
        bound = true;
        if ("prearm".equals(phase)) {
            require(state.getAll().isEmpty());
            denyRead(selected);
            denyRead(sibling);
            save(state.edit().putString("nonce", nonce).putString("action", action)
                .putString("selected", selected.toString()).putString("sibling", sibling.toString())
                .putInt("length", expectedLength).putString("digest", expectedDigest)
                .putString("stage", "prearm"));
            emit("selected-denied,sibling-denied,no-broad");
            return;
        }

        require(nonce.equals(state.getString("nonce", null)) && action.equals(state.getString("action", null))
            && selected.toString().equals(state.getString("selected", null))
            && sibling.toString().equals(state.getString("sibling", null))
            && expectedLength == state.getInt("length", -1)
            && expectedDigest.equals(state.getString("digest", null)));
        String prior = state.getString("stage", "");
        if ("B".equals(action) && "revoked".equals(phase)) {
            require("attached".equals(prior));
            marker = required(state.getString("destroyed", null));
            require(marker.matches("[a-f0-9]{32}") && !instance.equals(marker) &&
                marker.equals(state.getString("bInstance", null)));
            // Only after the exact onDestroy marker is present is one fresh open made.
            denyRead(selected);
            save(state.edit().clear());
            emit("destroyed,selected-denied,no-broad");
        } else if ("C".equals(action) && "clipboard".equals(phase)) {
            require("prearm".equals(prior) && hasWindowFocus());
            denyRead(selected); // BEFORE getPrimaryClip: the clipboard service may grant on read.
            ClipboardManager manager = getSystemService(ClipboardManager.class);
            ClipData clip = manager.getPrimaryClip();
            exactClip(clip, selected);
            if (Build.VERSION.SDK_INT >= 33) {
                require(clip.getDescription().getExtras() != null &&
                    clip.getDescription().getExtras().getBoolean(ClipDescription.EXTRA_IS_SENSITIVE));
                sensitive = "true";
            }
            readSelected(selected);
            denyRead(sibling);
            denyWrite(selected);
            save(state.edit().putString("stage", "clipboard"));
            emit("preclip-denied,read,sibling-denied,write-denied,no-broad");
        } else if ("C".equals(action) && "returned".equals(phase)) {
            require("clipboard".equals(prior));
            readSelected(selected); // New FD; do not read the clipboard a second time.
            save(state.edit().putString("stage", "returned"));
            emit("fresh-read,no-broad");
        } else if ("C".equals(action) && "revoked".equals(phase)) {
            require("returned".equals(prior));
            denyRead(selected); // New FD after ATLAS cleared the clip.
            save(state.edit().clear());
            emit("selected-denied,no-broad");
        } else fail();
    }

    private void handleAttach(Intent i) throws Exception {
        nonce = required(state.getString("nonce", null));
        action = "B";
        phase = "attached";
        require(action.equals(state.getString("action", null)) && "prearm".equals(state.getString("stage", null)));
        Uri selected = canonical(state.getString("selected", null));
        Uri sibling = canonical(state.getString("sibling", null));
        bound = true;
        flags = i.getFlags() & GRANTS;
        require(flags == Intent.FLAG_GRANT_READ_URI_PERMISSION &&
            selected.equals(i.getData()) && "image/png".equals(i.getType()));
        exactClip(i.getClipData(), selected);
        readSelected(selected);
        denyRead(sibling);
        denyWrite(selected);
        denyPersist(selected);
        save(state.edit().putString("stage", "attached").putString("bInstance", instance));
        destroyedMarkerRequired = true;
        emit("read,sibling-denied,write-denied,persist-denied,no-broad");
    }

    @Override protected void onDestroy() {
        // Only this actual granted Activity's destruction can record this marker.
        if (destroyedMarkerRequired && isFinishing() && nonce.equals(state.getString("nonce", null))
            && instance.equals(state.getString("bInstance", null))) {
            state.edit().putString("destroyed", instance).commit();
        }
        super.onDestroy();
    }

    private void fail() { fail("CONDITION"); }

    private void fail(String code) {
        destroyedMarkerRequired = false;
        state.edit().clear().commit();
        mime = "-"; digest = "-"; length = 0; sensitive = "-"; marker = "-"; flags = 0;
        // Invalid caller input must not be echoed even into the fixture's UI.
        if (!bound) { nonce = "-"; action = "-"; phase = "-"; }
        emit("FAIL_" + code);
    }

    private void emit(String result) {
        receipt.setText(String.join("|", "ATLAS1160", nonce, action, phase, instance,
            Integer.toString(Process.myUid()), Integer.toString(Process.myPid()),
            Integer.toString(Build.VERSION.SDK_INT), result, mime, Integer.toString(flags),
            Integer.toString(length), digest, marker, sensitive));
    }
}
