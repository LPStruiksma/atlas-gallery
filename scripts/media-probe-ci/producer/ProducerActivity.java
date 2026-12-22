package nl.atlas.mediaprobe.producer;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import java.util.concurrent.CountDownLatch;

public final class ProducerActivity extends Activity {
    final CountDownLatch done = new CountDownLatch(1);
    volatile Intent result;
    volatile int resultCode;

    void deliver(Uri photo, Uri video, Uri sentinel) {
        Intent intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
        intent.setClassName("nl.atlas.mediaprobe.receiver", "nl.atlas.mediaprobe.receiver.ReceiverActivity");
        intent.setType("*/*");
        ClipData clips = ClipData.newRawUri("synthetic photo", photo);
        clips.addItem(new ClipData.Item(video));
        intent.setClipData(clips);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // A string is deliberately not a URI grant carrier.
        intent.putExtra("sentinel", sentinel.toString());
        startActivityForResult(intent, 1);
    }

    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        if (request == 1) {
            resultCode = code;
            result = data;
            done.countDown();
        }
    }
}
