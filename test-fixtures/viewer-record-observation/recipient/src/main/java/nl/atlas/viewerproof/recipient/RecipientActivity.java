package nl.atlas.viewerproof.recipient;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.UUID;

/**
 * #1162 diagnostic-only recipient. Same package, component, theme, launch mode,
 * layout, Finish-button-to-finish() path and onDestroy marker rule as the pinned
 * #1161 recipient (9bfa425), with every media, clipboard, grant and intent-filter
 * path removed. It accepts only an explicit CONTROL launch from ATLAS with no
 * data, type, ClipData or grant flags. It has no provider, service, receiver,
 * permission or network code.
 *
 * mode=measured: the one measured instance. Its exact onDestroy(isFinishing)
 * stores its own instance id bound to the nonce.
 * mode=marker-read: the one separately counted post-window launch. Its UI receipt
 * reports the prior measured instance's persisted marker, never its own id.
 */
public final class RecipientActivity extends Activity {
    private static final String CONTROL = "nl.atlas.viewerproof.CONTROL";
    private static final String ATLAS = "nl.atlas.gallery";
    private static final int GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION
        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
    private final String instance = UUID.randomUUID().toString().replace("-", "");
    private SharedPreferences state;
    private TextView receipt;
    private boolean handled;
    private boolean bound;
    private boolean destroyedMarkerRequired;
    private String nonce = "-", mode = "-", marker = "-";

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        state = getSharedPreferences("one-observation", MODE_PRIVATE);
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
            fail("RECREATED");
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handled = true;
        fail("NEW_INTENT");
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused || handled) return;
        handled = true;
        try {
            noBroadPermission();
            Intent i = getIntent();
            if (CONTROL.equals(i.getAction())) handleControl(i);
            else fail("ACTION");
        } catch (Exception e) {
            fail(e instanceof ProofFailure ? ((ProofFailure) e).code :
                e instanceof SecurityException ? "SECURITY" : "CONDITION");
        }
    }

    private static final class ProofFailure extends RuntimeException {
        final String code;
        ProofFailure(String code) { this.code = code; }
    }

    private static void require(boolean valid, String code) {
        if (!valid) throw new ProofFailure(code);
    }

    private void noBroadPermission() throws Exception {
        String[] permissions = getPackageManager().getPackageInfo(
            getPackageName(), PackageManager.GET_PERMISSIONS).requestedPermissions;
        require(permissions == null || permissions.length == 0, "PERMISSION");
        for (String p : new String[] {
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.INTERNET"
        }) require(checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED, "PERMISSION");
    }

    private void handleControl(Intent i) {
        require(ATLAS.equals(getCallingPackage()) && i.getData() == null && i.getType() == null
            && i.getClipData() == null && (i.getFlags() & GRANTS) == 0, "CALLER");
        String n = i.getStringExtra("nonce");
        String m = i.getStringExtra("mode");
        require(n != null && n.matches("[a-f0-9]{32}\\.[a-f0-9]{32}"), "NONCE");
        require("measured".equals(m) || "marker-read".equals(m), "MODE");
        nonce = n;
        mode = m;
        bound = true;
        if ("measured".equals(mode)) {
            require(state.getAll().isEmpty(), "STATE");
            require(state.edit().putString("nonce", nonce).putString("measured", instance)
                .putString("stage", "measured").commit(), "COMMIT");
            destroyedMarkerRequired = true;
            emit("measured-ready");
            return;
        }
        require(nonce.equals(state.getString("nonce", null))
            && "measured".equals(state.getString("stage", null)), "STATE");
        String measured = state.getString("measured", null);
        require(measured != null && measured.matches("[a-f0-9]{32}") && !instance.equals(measured), "STATE");
        String destroyed = state.getString("destroyed", null);
        String destroyedNonce = state.getString("destroyedNonce", null);
        state.edit().clear().commit();
        if (destroyed == null) {
            emit("marker-missing");
            return;
        }
        require(destroyed.equals(measured) && nonce.equals(destroyedNonce), "MARKER_BINDING");
        marker = destroyed;
        emit("marker-present");
    }

    @Override protected void onDestroy() {
        // Only the measured instance's own finishing destruction records this marker.
        if (destroyedMarkerRequired && isFinishing() && nonce.equals(state.getString("nonce", null))
            && instance.equals(state.getString("measured", null))) {
            state.edit().putString("destroyed", instance).putString("destroyedNonce", nonce).commit();
        }
        super.onDestroy();
    }

    private void fail(String code) {
        destroyedMarkerRequired = false;
        state.edit().clear().commit();
        marker = "-";
        // Invalid caller input must not be echoed even into the fixture's UI.
        if (!bound) { nonce = "-"; mode = "-"; }
        emit("FAIL_" + code);
    }

    private void emit(String result) {
        receipt.setText(String.join("|", "ATLAS1162", nonce, mode, instance,
            Integer.toString(Process.myUid()), Integer.toString(Process.myPid()),
            Integer.toString(Build.VERSION.SDK_INT), result, marker));
    }
}
