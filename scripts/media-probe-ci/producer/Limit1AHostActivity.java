package nl.atlas.mediaprobe.producer;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Parcel;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;
import nl.atlas.mediaprobe.common.Limit1AAttemptTracker;
import nl.atlas.mediaprobe.common.Limit1AAttemptTracker.Attempt;
import nl.atlas.mediaprobe.common.Limit1AAttemptTracker.CallbackDisposition;
import nl.atlas.mediaprobe.common.Limit1AFailureLog;

/**
 * Isolated host activity for LIMIT-1A (#1290) cross-UID launches.
 * Every launch allocates a unique requestCode and attemptId via Limit1AAttemptTracker
 * so timed-out/retired attempts and late callbacks can never contaminate later launches.
 */
public final class Limit1AHostActivity extends Activity {
    private static final String TAG = "AtlasLimit1AHost";

    private final Limit1AAttemptTracker<Intent> tracker = new Limit1AAttemptTracker<Intent>(2000);

    Attempt<Intent> launchShare(List<Uri> uris, Uri sentinel, String expectedHash,
            boolean includeExtraStream, String label, long testDelayMs) {
        return launchShareInternal(uris, null, false, sentinel, expectedHash,
            includeExtraStream ? "share" : "share-clipdata-only",
            includeExtraStream, label, testDelayMs);
    }

    Attempt<Intent> launchShareSelfCheck(List<Uri> grantedUris, List<Uri> ungrantedUris,
            boolean appendNullClipItem, Uri sentinel, String expectedHash, String label) {
        return launchShareInternal(grantedUris, ungrantedUris, appendNullClipItem, sentinel,
            expectedHash, "selfcheck-share", true, label, 0L);
    }

    private Attempt<Intent> launchShareInternal(List<Uri> uris, List<Uri> ungrantedUris,
            boolean appendNullClipItem, Uri sentinel, String expectedHash,
            String mode, boolean includeExtraStream, String label, long testDelayMs) {
        Attempt<Intent> attempt = tracker.beginAttempt(mode, label);
        try {
            Intent intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
            intent.setClassName("nl.atlas.mediaprobe.receiver", "nl.atlas.mediaprobe.receiver.Limit1AReceiverActivity");
            intent.setType("image/jpeg");
            intent.putExtra("mode", mode);
            intent.putExtra("attemptId", attempt.attemptId);
            intent.putExtra("expectedHash", expectedHash);
            if (sentinel != null) {
                intent.putExtra("sentinel", sentinel.toString());
            }
            if (testDelayMs > 0L) {
                intent.putExtra("testDelayMs", testDelayMs);
            }
            if (ungrantedUris != null && !ungrantedUris.isEmpty()) {
                String[] raw = new String[ungrantedUris.size()];
                for (int i = 0; i < ungrantedUris.size(); i++) {
                    raw[i] = ungrantedUris.get(i).toString();
                }
                intent.putExtra("selfCheckExtraUris", raw);
            }
            if (includeExtraStream && uris != null) {
                intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<Uri>(uris));
            }
            if (uris != null && !uris.isEmpty()) {
                ClipData clips = ClipData.newRawUri(null, uris.get(0));
                for (int i = 1; i < uris.size(); i++) {
                    clips.addItem(new ClipData.Item(uris.get(i)));
                }
                if (appendNullClipItem) {
                    clips.addItem(new ClipData.Item("null-uri-selfcheck"));
                }
                intent.setClipData(clips);
            } else if (appendNullClipItem) {
                intent.setClipData(ClipData.newPlainText(null, "null-uri-selfcheck"));
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Parcel parcel = Parcel.obtain();
            try {
                intent.writeToParcel(parcel, 0);
                tracker.recordParcelBytes(attempt, parcel.dataSize());
            } finally {
                parcel.recycle();
            }
            startActivityForResult(intent, attempt.requestCode);
        } catch (Throwable t) {
            tracker.onLaunchError(attempt, t);
        }
        return attempt;
    }

    Attempt<Intent> launchConsent(String operation, long[] ids, String destPath, String label) {
        Attempt<Intent> attempt = tracker.beginAttempt("consent-" + operation, label);
        try {
            Intent intent = new Intent();
            intent.setClassName("nl.atlas.mediaprobe.receiver", "nl.atlas.mediaprobe.receiver.Limit1AReceiverActivity");
            intent.putExtra("mode", "consent");
            intent.putExtra("attemptId", attempt.attemptId);
            intent.putExtra("operation", operation);
            intent.putExtra("ids", ids);
            if (destPath != null) intent.putExtra("destPath", destPath);
            startActivityForResult(intent, attempt.requestCode);
        } catch (Throwable t) {
            tracker.onLaunchError(attempt, t);
        }
        return attempt;
    }

    Attempt<Intent> launchMoveSelfCheck(long[] ids, String destPath, String label) {
        Attempt<Intent> attempt = tracker.beginAttempt("selfcheck-move", label);
        try {
            Intent intent = new Intent();
            intent.setClassName("nl.atlas.mediaprobe.receiver", "nl.atlas.mediaprobe.receiver.Limit1AReceiverActivity");
            intent.putExtra("mode", "selfcheck-move");
            intent.putExtra("attemptId", attempt.attemptId);
            intent.putExtra("ids", ids);
            if (destPath != null) intent.putExtra("destPath", destPath);
            startActivityForResult(intent, attempt.requestCode);
        } catch (Throwable t) {
            tracker.onLaunchError(attempt, t);
        }
        return attempt;
    }

    boolean retireTimedOutAttempt(Attempt<Intent> attempt, boolean finishChildActivity) {
        boolean retired = tracker.retireIfActive(attempt);
        if (retired && finishChildActivity) {
            try {
                finishActivity(attempt.requestCode);
            } catch (Throwable t) {
                Log.w(TAG, "finishActivity failed for retired attempt=" + attempt.attemptId +
                    " requestCode=" + attempt.requestCode + "\n" + Limit1AFailureLog.stackTraceOf(t));
            }
        }
        return retired;
    }

    List<String> getIgnoredCallbackEvents() {
        return tracker.getIgnoredCallbackEvents();
    }

    int getRetiredCount() {
        return tracker.getRetiredCount();
    }

    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        String echoedAttemptId = data == null ? null : data.getStringExtra("attemptId");
        CallbackDisposition disposition = tracker.deliverResult(request, code, data, echoedAttemptId);
        if (disposition != CallbackDisposition.ACCEPTED) {
            String event = tracker.getLatestIgnoredCallbackEvent();
            if (event != null) {
                Log.w(TAG, event);
            }
        }
    }
}
