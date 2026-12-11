package nl.atlas.mediaprobe.receiver;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.util.Log;
import java.io.InputStream;
import java.security.MessageDigest;

public final class ReceiverActivity extends Activity {
    private String hash(Uri uri) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream stream = getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IllegalStateException("Null input stream: " + uri);
            byte[] buf = new byte[8192];
            int n;
            while ((n = stream.read(buf)) != -1) digest.update(buf, 0, n);
        }
        StringBuilder out = new StringBuilder();
        for (byte value : digest.digest()) out.append(String.format("%02x", value & 255));
        return out.toString();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent result = new Intent();
        result.putExtra("uid", Process.myUid());
        result.putExtra("targetSdk", getApplicationInfo().targetSdkVersion);
        try {
            ClipData clips = getIntent().getClipData();
            if (clips == null || clips.getItemCount() != 2) throw new AssertionError("Expected two delivered URIs");
            for (int i = 0; i < 2; i++) {
                Uri uri = clips.getItemAt(i).getUri();
                result.putExtra("uri" + i, uri.toString());
                result.putExtra("hash" + i, hash(uri));
            }
            Uri sentinel = Uri.parse(getIntent().getStringExtra("sentinel"));
            try {
                hash(sentinel);
                throw new AssertionError("Receiver unexpectedly read ungranted sentinel " + sentinel);
            } catch (SecurityException expected) {
                result.putExtra("denial", Log.getStackTraceString(expected));
            }
            setResult(RESULT_OK, result);
        } catch (Throwable failure) {
            result.putExtra("error", Log.getStackTraceString(failure));
            Log.e("AtlasMediaProbe", "receiver failed", failure);
            setResult(RESULT_CANCELED, result);
        } finally {
            finish();
        }
    }
}
