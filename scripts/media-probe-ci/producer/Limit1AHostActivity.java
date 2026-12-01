package nl.atlas.mediaprobe.producer;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Parcel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Isolated host activity for LIMIT-1A (#1290) cross-UID launches.
 */
public final class Limit1AHostActivity extends Activity {
    private static final int REQ_LIMIT1A = 1291;

    volatile CountDownLatch done;
    volatile Intent result;
    volatile int resultCode;
    volatile Throwable launchError;
    volatile int lastParcelBytes;

    void reset() {
        done = new CountDownLatch(1);
        result = null;
        resultCode = 0;
        launchError = null;
        lastParcelBytes = -1;
    }

    void launchShare(List<Uri> uris, Uri sentinel, String expectedHash, boolean includeExtraStream) {
        reset();
        try {
            Intent intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
            intent.setClassName("nl.atlas.mediaprobe.receiver", "nl.atlas.mediaprobe.receiver.Limit1AReceiverActivity");
            intent.setType("image/jpeg");
            intent.putExtra("mode", includeExtraStream ? "share" : "share-clipdata-only");
            intent.putExtra("expectedHash", expectedHash);
            intent.putExtra("sentinel", sentinel.toString());
            if (includeExtraStream) {
                intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<Uri>(uris));
            }
            if (!uris.isEmpty()) {
                ClipData clips = ClipData.newRawUri(null, uris.get(0));
                for (int i = 1; i < uris.size(); i++) {
                    clips.addItem(new ClipData.Item(uris.get(i)));
                }
                intent.setClipData(clips);
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Parcel parcel = Parcel.obtain();
            try {
                intent.writeToParcel(parcel, 0);
                lastParcelBytes = parcel.dataSize();
            } finally {
                parcel.recycle();
            }
            startActivityForResult(intent, REQ_LIMIT1A);
        } catch (Throwable t) {
            launchError = t;
            done.countDown();
        }
    }

    void launchConsent(String operation, long[] ids, String destPath) {
        reset();
        try {
            Intent intent = new Intent();
            intent.setClassName("nl.atlas.mediaprobe.receiver", "nl.atlas.mediaprobe.receiver.Limit1AReceiverActivity");
            intent.putExtra("mode", "consent");
            intent.putExtra("operation", operation);
            intent.putExtra("ids", ids);
            if (destPath != null) intent.putExtra("destPath", destPath);
            startActivityForResult(intent, REQ_LIMIT1A);
        } catch (Throwable t) {
            launchError = t;
            done.countDown();
        }
    }

    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        if (request == REQ_LIMIT1A) {
            resultCode = code;
            result = data;
            CountDownLatch latch = done;
            if (latch != null) latch.countDown();
        }
    }
}
