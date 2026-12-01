package nl.atlas.mediaprobe.receiver;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * Isolated LIMIT-1A (#1290) receiver for cross-UID consent, move, and
 * ACTION_SEND_MULTIPLE / ClipData transport boundary measurements.
 */
public final class Limit1AReceiverActivity extends Activity {
    private static final String TAG = "AtlasLimit1AReceiver";
    private static final int REQ_CONSENT = 1290;

    private String pendingOperation;
    private List<Uri> pendingUris;
    private String pendingDestPath;
    private long constructMs;
    private String creatorPackage;
    private int creatorUid;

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

    private Intent baseResult() {
        Intent result = new Intent();
        result.putExtra("uid", Process.myUid());
        result.putExtra("targetSdk", getApplicationInfo().targetSdkVersion);
        result.putExtra("api", Build.VERSION.SDK_INT);
        return result;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = getIntent();
        String mode = intent.getStringExtra("mode");
        if ("share".equals(mode) || "share-clipdata-only".equals(mode)) {
            handleShare(intent, mode);
        } else if ("consent".equals(mode)) {
            handleConsent(intent);
        } else {
            Intent res = baseResult();
            res.putExtra("status", "UNKNOWN_MODE");
            res.putExtra("error", "Unknown mode: " + mode);
            setResult(RESULT_CANCELED, res);
            finish();
        }
    }

    private void handleShare(final Intent intent, final String mode) {
        final long start = SystemClock.elapsedRealtime();
        new Thread(new Runnable() {
            @Override public void run() {
                final Intent result = baseResult();
                result.putExtra("mode", mode);
                try {
                    ClipData clips = intent.getClipData();
                    int clipCount = clips == null ? 0 : clips.getItemCount();
                    int extraStreamCount = -1;
                    if (intent.hasExtra(Intent.EXTRA_STREAM)) {
                        ArrayList<Uri> extraUris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                        extraStreamCount = extraUris == null ? 0 : extraUris.size();
                    }
                    String expectedHash = intent.getStringExtra("expectedHash");
                    int readable = 0;
                    int hashMatches = 0;
                    String firstReadError = null;
                    for (int i = 0; i < clipCount; i++) {
                        Uri uri = clips.getItemAt(i).getUri();
                        if (uri == null) {
                            if (firstReadError == null) firstReadError = "index=" + i + " null uri";
                            continue;
                        }
                        try {
                            String actual = hash(uri);
                            readable++;
                            if (expectedHash != null && expectedHash.equals(actual)) {
                                hashMatches++;
                            } else if (firstReadError == null) {
                                firstReadError = "index=" + i + " hash mismatch actual=" + actual;
                            }
                        } catch (Throwable t) {
                            if (firstReadError == null) {
                                firstReadError = "index=" + i + " uri=" + uri + " " + Log.getStackTraceString(t);
                            }
                        }
                    }
                    String sentinelStr = intent.getStringExtra("sentinel");
                    String sentinelDenial = "NOT_CHECKED";
                    if (sentinelStr != null) {
                        Uri sentinel = Uri.parse(sentinelStr);
                        try {
                            hash(sentinel);
                            sentinelDenial = "UNEXPECTED_READ";
                        } catch (SecurityException expected) {
                            sentinelDenial = expected.getClass().getName() + ": " + expected.getMessage();
                        } catch (Throwable other) {
                            sentinelDenial = "OTHER_EXCEPTION: " + Log.getStackTraceString(other);
                        }
                    }
                    result.putExtra("status", "RECEIVED");
                    result.putExtra("clipCount", clipCount);
                    result.putExtra("extraStreamCount", extraStreamCount);
                    result.putExtra("readableCount", readable);
                    result.putExtra("hashMatchCount", hashMatches);
                    result.putExtra("sentinelDenial", sentinelDenial);
                    if (firstReadError != null) result.putExtra("firstReadError", firstReadError);
                    result.putExtra("elapsedMs", SystemClock.elapsedRealtime() - start);
                } catch (Throwable failure) {
                    result.putExtra("status", "RECEIVER_ERROR");
                    result.putExtra("error", Log.getStackTraceString(failure));
                    Log.e(TAG, "share receiver failed", failure);
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        setResult(RESULT_OK, result);
                        finish();
                    }
                });
            }
        }).start();
    }

    private void handleConsent(final Intent intent) {
        pendingOperation = intent.getStringExtra("operation");
        pendingDestPath = intent.getStringExtra("destPath");
        final long[] ids = intent.getLongArrayExtra("ids");
        if (pendingOperation == null || ids == null) {
            Intent res = baseResult();
            res.putExtra("status", "INVALID_ARGS");
            res.putExtra("error", "Missing operation or ids");
            setResult(RESULT_OK, res);
            finish();
            return;
        }
        final Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        final List<Uri> uris = new ArrayList<Uri>(ids.length);
        for (long id : ids) {
            uris.add(ContentUris.withAppendedId(collection, id));
        }
        pendingUris = uris;

        new Thread(new Runnable() {
            @Override public void run() {
                long t0 = SystemClock.elapsedRealtime();
                final android.app.PendingIntent pending;
                try {
                    ContentResolver resolver = getContentResolver();
                    if ("trash".equals(pendingOperation)) {
                        pending = MediaStore.createTrashRequest(resolver, uris, true);
                    } else if ("favorite".equals(pendingOperation)) {
                        pending = MediaStore.createFavoriteRequest(resolver, uris, true);
                    } else if ("write".equals(pendingOperation) || "move".equals(pendingOperation)) {
                        pending = MediaStore.createWriteRequest(resolver, uris);
                    } else {
                        throw new IllegalArgumentException("Unknown operation: " + pendingOperation);
                    }
                    constructMs = SystemClock.elapsedRealtime() - t0;
                    creatorPackage = pending.getCreatorPackage();
                    creatorUid = pending.getCreatorUid();
                } catch (final Throwable t) {
                    final Intent res = baseResult();
                    res.putExtra("status", "CONSTRUCT_ERROR");
                    res.putExtra("constructMs", SystemClock.elapsedRealtime() - t0);
                    res.putExtra("errorClass", t.getClass().getName());
                    res.putExtra("error", Log.getStackTraceString(t));
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            setResult(RESULT_OK, res);
                            finish();
                        }
                    });
                    return;
                }

                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try {
                            startIntentSenderForResult(pending.getIntentSender(), REQ_CONSENT, null, 0, 0, 0);
                        } catch (Throwable t) {
                            Intent res = baseResult();
                            res.putExtra("status", "LAUNCH_ERROR");
                            res.putExtra("constructMs", constructMs);
                            res.putExtra("creatorPackage", creatorPackage);
                            res.putExtra("creatorUid", creatorUid);
                            res.putExtra("errorClass", t.getClass().getName());
                            res.putExtra("error", Log.getStackTraceString(t));
                            setResult(RESULT_OK, res);
                            finish();
                        }
                    }
                });
            }
        }).start();
    }

    @Override protected void onActivityResult(int requestCode, final int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CONSENT) return;
        new Thread(new Runnable() {
            @Override public void run() {
                final Intent res = baseResult();
                res.putExtra("status", "CONSENT_RETURNED");
                res.putExtra("constructMs", constructMs);
                res.putExtra("creatorPackage", creatorPackage);
                res.putExtra("creatorUid", creatorUid);
                res.putExtra("consentResultCode", resultCode);
                if ("move".equals(pendingOperation) && resultCode == Activity.RESULT_OK && pendingDestPath != null) {
                    long m0 = SystemClock.elapsedRealtime();
                    int updated = 0;
                    int failed = 0;
                    String firstError = null;
                    ContentResolver resolver = getContentResolver();
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, pendingDestPath);
                    for (int i = 0; i < pendingUris.size(); i++) {
                        Uri u = pendingUris.get(i);
                        try {
                            int rows = resolver.update(u, cv, null, null);
                            if (rows == 1) {
                                updated++;
                            } else {
                                failed++;
                                if (firstError == null) firstError = "index=" + i + " uri=" + u + " rows=" + rows;
                            }
                        } catch (Throwable t) {
                            failed++;
                            if (firstError == null) {
                                firstError = "index=" + i + " uri=" + u + " " + Log.getStackTraceString(t);
                            }
                        }
                    }
                    res.putExtra("moveUpdatedCount", updated);
                    res.putExtra("moveFailedCount", failed);
                    res.putExtra("moveMs", SystemClock.elapsedRealtime() - m0);
                    if (firstError != null) res.putExtra("moveFirstError", firstError);
                } else if ("write".equals(pendingOperation) && resultCode != Activity.RESULT_OK &&
                        pendingUris != null && !pendingUris.isEmpty() && pendingDestPath != null) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, pendingDestPath);
                    try {
                        int rows = getContentResolver().update(pendingUris.get(0), cv, null, null);
                        res.putExtra("postCancelWrite", "UNEXPECTED_UPDATE=" + rows);
                    } catch (Throwable t) {
                        res.putExtra("postCancelWrite", t.getClass().getName() + ": " + t.getMessage());
                    }
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        setResult(RESULT_OK, res);
                        finish();
                    }
                });
            }
        }).start();
    }
}
