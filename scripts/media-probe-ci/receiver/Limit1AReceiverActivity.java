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
import java.io.File;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import nl.atlas.mediaprobe.common.Limit1AFailureLog;

/**
 * Isolated LIMIT-1A (#1290) receiver for cross-UID consent, move, and
 * ACTION_SEND_MULTIPLE / ClipData transport boundary measurements.
 * Preserves every per-item failure and full stack trace in the raw artifact log
 * (limit1a-receiver-failures.log) and logcat, while echoing attemptId and
 * returning bounded result summaries pointing to the complete record.
 */
public final class Limit1AReceiverActivity extends Activity {
    private static final String TAG = "AtlasLimit1AReceiver";
    private static final String FAILURE_ARTIFACT_NAME = "limit1a-receiver-failures.log";
    private static final int REQ_CONSENT = 1290;

    private Limit1AFailureLog failureLog;
    private String pendingAttemptId;
    private String pendingOperation;
    private List<Uri> pendingUris;
    private String pendingDestPath;
    private long constructMs;
    private String creatorPackage;
    private int creatorUid;

    private Limit1AFailureLog getFailureLog() {
        if (failureLog == null) {
            File file = new File(getFilesDir(), FAILURE_ARTIFACT_NAME);
            failureLog = new Limit1AFailureLog(file, new Limit1AFailureLog.LineSink() {
                @Override public void emit(String line) {
                    Log.e(TAG, line);
                }
            });
            failureLog.ensureInitialized("receiver api=" + Build.VERSION.SDK_INT + " uid=" + Process.myUid());
        }
        return failureLog;
    }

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

    private Intent baseResult(String attemptId) {
        Intent result = new Intent();
        result.putExtra("uid", Process.myUid());
        result.putExtra("targetSdk", getApplicationInfo().targetSdkVersion);
        result.putExtra("api", Build.VERSION.SDK_INT);
        if (attemptId != null) {
            result.putExtra("attemptId", attemptId);
        }
        return result;
    }

    private void attachFailureRecordMetadata(Intent res, Limit1AFailureLog.AttemptRecorder recorder) {
        res.putExtra("failureRecordCount", recorder.getFailureCount());
        res.putExtra("failureRecordArtifact", FAILURE_ARTIFACT_NAME);
        res.putExtra("failureRecordPath", recorder.getFilePath());
        res.putExtra("failureRecordLogTag", TAG);
        if (recorder.getWriteError() != null) {
            res.putExtra("failureRecordWriteError", recorder.getWriteError());
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = getIntent();
        String mode = intent.getStringExtra("mode");
        String attemptId = intent.getStringExtra("attemptId");
        getFailureLog();
        if ("share".equals(mode) || "share-clipdata-only".equals(mode) || "selfcheck-share".equals(mode)) {
            handleShare(intent, mode, attemptId);
        } else if ("consent".equals(mode)) {
            handleConsent(intent, attemptId);
        } else if ("selfcheck-move".equals(mode)) {
            handleMoveSelfCheck(intent, attemptId);
        } else {
            Intent res = baseResult(attemptId);
            res.putExtra("status", "UNKNOWN_MODE");
            res.putExtra("error", "Unknown mode: " + mode);
            setResult(RESULT_CANCELED, res);
            finish();
        }
    }

    private void handleShare(final Intent intent, final String mode, final String attemptId) {
        final long start = SystemClock.elapsedRealtime();
        final long testDelayMs = intent.getLongExtra("testDelayMs", 0L);
        final String operation = "selfcheck-share".equals(mode) ? "share" : mode;
        new Thread(new Runnable() {
            @Override public void run() {
                if (testDelayMs > 0L) {
                    SystemClock.sleep(testDelayMs);
                }
                final Intent result = baseResult(attemptId);
                result.putExtra("mode", mode);
                Limit1AFailureLog.AttemptRecorder recorder =
                    getFailureLog().beginAttempt(attemptId, operation);
                try {
                    ClipData clips = intent.getClipData();
                    int clipCount = clips == null ? 0 : clips.getItemCount();
                    int extraStreamCount = -1;
                    if (intent.hasExtra(Intent.EXTRA_STREAM)) {
                        ArrayList<Uri> extraUris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                        extraStreamCount = extraUris == null ? 0 : extraUris.size();
                    }
                    String expectedHash = intent.getStringExtra("expectedHash");
                    List<Uri> itemsToRead = new ArrayList<Uri>(clipCount);
                    for (int i = 0; i < clipCount; i++) {
                        itemsToRead.add(clips.getItemAt(i).getUri());
                    }
                    String[] selfCheckExtraUris = intent.getStringArrayExtra("selfCheckExtraUris");
                    if (selfCheckExtraUris != null) {
                        for (String rawUri : selfCheckExtraUris) {
                            itemsToRead.add(rawUri == null ? null : Uri.parse(rawUri));
                        }
                    }

                    int readable = 0;
                    int hashMatches = 0;
                    int readFailed = 0;
                    int hashMismatches = 0;
                    for (int i = 0; i < itemsToRead.size(); i++) {
                        Uri uri = itemsToRead.get(i);
                        if (uri == null) {
                            readFailed++;
                            recorder.recordFailure(i, "null", "null_uri_in_clipdata", null);
                            continue;
                        }
                        try {
                            String actual = hash(uri);
                            readable++;
                            if (expectedHash != null && expectedHash.equals(actual)) {
                                hashMatches++;
                            } else {
                                hashMismatches++;
                                recorder.recordFailure(i, uri.toString(),
                                    "hash_mismatch expected=" + expectedHash + " actual=" + actual, null);
                            }
                        } catch (Throwable t) {
                            readFailed++;
                            recorder.recordFailure(i, uri.toString(), "share_read_exception", t);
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
                            sentinelDenial = "OTHER_EXCEPTION: " + Limit1AFailureLog.stackTraceOf(other);
                        }
                    }
                    result.putExtra("status", "RECEIVED");
                    result.putExtra("clipCount", clipCount);
                    result.putExtra("checkedItemCount", itemsToRead.size());
                    result.putExtra("extraStreamCount", extraStreamCount);
                    result.putExtra("readableCount", readable);
                    result.putExtra("hashMatchCount", hashMatches);
                    result.putExtra("readFailedCount", readFailed);
                    result.putExtra("hashMismatchCount", hashMismatches);
                    result.putExtra("sentinelDenial", sentinelDenial);
                    attachFailureRecordMetadata(result, recorder);
                    String bounded = recorder.boundedSummary(FAILURE_ARTIFACT_NAME, TAG);
                    if (bounded != null) {
                        result.putExtra("firstReadError", bounded);
                    }
                    result.putExtra("elapsedMs", SystemClock.elapsedRealtime() - start);
                } catch (Throwable failure) {
                    recorder.recordFailure(-1, "NONE", "share_receiver_outer_exception", failure);
                    result.putExtra("status", "RECEIVER_ERROR");
                    result.putExtra("error", Limit1AFailureLog.stackTraceOf(failure));
                    attachFailureRecordMetadata(result, recorder);
                    Log.e(TAG, "share receiver failed attemptId=" + attemptId, failure);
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

    private void executeMoveBatch(String attemptId, List<Uri> uris, String destPath, Intent res) {
        long m0 = SystemClock.elapsedRealtime();
        int updated = 0;
        int failed = 0;
        Limit1AFailureLog.AttemptRecorder recorder =
            getFailureLog().beginAttempt(attemptId, "move");
        ContentResolver resolver = getContentResolver();
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, destPath);
        for (int i = 0; i < uris.size(); i++) {
            Uri u = uris.get(i);
            try {
                int rows = resolver.update(u, cv, null, null);
                if (rows == 1) {
                    updated++;
                } else {
                    failed++;
                    recorder.recordFailure(i, String.valueOf(u),
                        "unexpected_update_rows rows=" + rows + " destPath=" + destPath, null);
                }
            } catch (Throwable t) {
                failed++;
                recorder.recordFailure(i, String.valueOf(u),
                    "move_update_exception destPath=" + destPath, t);
            }
        }
        res.putExtra("moveUpdatedCount", updated);
        res.putExtra("moveFailedCount", failed);
        res.putExtra("moveMs", SystemClock.elapsedRealtime() - m0);
        attachFailureRecordMetadata(res, recorder);
        String bounded = recorder.boundedSummary(FAILURE_ARTIFACT_NAME, TAG);
        if (bounded != null) {
            res.putExtra("moveFirstError", bounded);
        }
    }

    private void handleMoveSelfCheck(final Intent intent, final String attemptId) {
        final long[] ids = intent.getLongArrayExtra("ids");
        final String destPath = intent.getStringExtra("destPath");
        if (ids == null || destPath == null) {
            Intent res = baseResult(attemptId);
            res.putExtra("status", "INVALID_ARGS");
            res.putExtra("error", "Missing ids or destPath for selfcheck-move");
            setResult(RESULT_OK, res);
            finish();
            return;
        }
        final Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        final List<Uri> uris = new ArrayList<Uri>(ids.length);
        for (long id : ids) {
            uris.add(ContentUris.withAppendedId(collection, id));
        }
        new Thread(new Runnable() {
            @Override public void run() {
                final Intent res = baseResult(attemptId);
                res.putExtra("status", "SELFCHECK_MOVE_DONE");
                executeMoveBatch(attemptId, uris, destPath, res);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        setResult(RESULT_OK, res);
                        finish();
                    }
                });
            }
        }).start();
    }

    private void handleConsent(final Intent intent, final String attemptId) {
        pendingAttemptId = attemptId;
        pendingOperation = intent.getStringExtra("operation");
        pendingDestPath = intent.getStringExtra("destPath");
        final long[] ids = intent.getLongArrayExtra("ids");
        if (pendingOperation == null || ids == null) {
            Intent res = baseResult(attemptId);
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
                    Limit1AFailureLog.AttemptRecorder recorder =
                        getFailureLog().beginAttempt(attemptId, "consent-construct-" + pendingOperation);
                    recorder.recordFailure(-1, "count=" + uris.size(), "consent_construct_exception", t);
                    final Intent res = baseResult(attemptId);
                    res.putExtra("status", "CONSTRUCT_ERROR");
                    res.putExtra("constructMs", SystemClock.elapsedRealtime() - t0);
                    res.putExtra("errorClass", t.getClass().getName());
                    res.putExtra("error", Limit1AFailureLog.stackTraceOf(t));
                    attachFailureRecordMetadata(res, recorder);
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
                            Limit1AFailureLog.AttemptRecorder recorder =
                                getFailureLog().beginAttempt(attemptId, "consent-launch-" + pendingOperation);
                            recorder.recordFailure(-1, "count=" + uris.size(), "consent_launch_exception", t);
                            Intent res = baseResult(attemptId);
                            res.putExtra("status", "LAUNCH_ERROR");
                            res.putExtra("constructMs", constructMs);
                            res.putExtra("creatorPackage", creatorPackage);
                            res.putExtra("creatorUid", creatorUid);
                            res.putExtra("errorClass", t.getClass().getName());
                            res.putExtra("error", Limit1AFailureLog.stackTraceOf(t));
                            attachFailureRecordMetadata(res, recorder);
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
                final Intent res = baseResult(pendingAttemptId);
                res.putExtra("status", "CONSENT_RETURNED");
                res.putExtra("constructMs", constructMs);
                res.putExtra("creatorPackage", creatorPackage);
                res.putExtra("creatorUid", creatorUid);
                res.putExtra("consentResultCode", resultCode);
                if ("move".equals(pendingOperation) && resultCode == Activity.RESULT_OK && pendingDestPath != null) {
                    executeMoveBatch(pendingAttemptId, pendingUris, pendingDestPath, res);
                } else if ("write".equals(pendingOperation) && resultCode != Activity.RESULT_OK &&
                        pendingUris != null && !pendingUris.isEmpty() && pendingDestPath != null) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, pendingDestPath);
                    try {
                        int rows = getContentResolver().update(pendingUris.get(0), cv, null, null);
                        res.putExtra("postCancelWrite", "UNEXPECTED_UPDATE=" + rows);
                    } catch (SecurityException expected) {
                        res.putExtra("postCancelWrite", expected.getClass().getName() + ": " + expected.getMessage());
                    } catch (Throwable t) {
                        res.putExtra("postCancelWrite", Limit1AFailureLog.stackTraceOf(t));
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
