package nl.atlas.mediaprobe.producer;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.provider.MediaStore;
import android.util.Log;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class Probe extends Instrumentation {
    private final StringBuilder record = new StringBuilder();
    private final List<Uri> created = new ArrayList<>();
    private ContentResolver resolver;
    private Context context;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    private void note(String value) {
        record.append(value).append('\n');
        Log.i("AtlasMediaProbe", value);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    private String hash(InputStream stream) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = stream) {
            require(in != null, "null input stream");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
        }
        StringBuilder out = new StringBuilder();
        for (byte value : digest.digest()) out.append(String.format("%02x", value & 255));
        return out.toString();
    }

    private Uri seed(boolean video, String name) throws Exception {
        Uri collection = video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, video ? "video/mp4" : "image/jpeg");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, video ? "Movies/AtlasProbe" : "Pictures/AtlasProbe");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(collection, values);
        require(uri != null, "insert failed: " + name);
        created.add(uri); // before any further operation, so failures still clean up
        note("inserted " + uri + " name=" + name);
        String asset = video ? "video.mp4" : "photo.jpg";
        try (InputStream input = context.getAssets().open(asset); OutputStream out = resolver.openOutputStream(uri)) {
            require(out != null, "null output stream " + uri);
            byte[] bytes = new byte[8192];
            int n;
            while ((n = input.read(bytes)) != -1) out.write(bytes, 0, n);
        }
        values.clear();
        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
        require(resolver.update(uri, values, null, null) == 1, "publish failed: " + uri);
        try (Cursor cursor = resolver.query(uri, new String[]{MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
                MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE}, null, null, null)) {
            require(cursor != null && cursor.moveToFirst(), "owner row missing: " + uri);
            note("owner=" + cursor.getString(0) + " name=" + cursor.getString(1) + " size=" + cursor.getLong(2));
            require(context.getPackageName().equals(cursor.getString(0)), "wrong owner: " + uri);
            require(cursor.getLong(2) > 0, "empty fixture " + uri);
        }
        String expected = hash(context.getAssets().open(asset));
        String actual = hash(resolver.openInputStream(uri));
        note("owner read " + uri + " sha256=" + actual);
        require(expected.equals(actual), "owner byte mismatch " + uri);
        return uri;
    }

    @Override public void onStart() {
        Throwable error = null;
        ProducerActivity activity = null;
        try {
            context = getTargetContext();
            resolver = context.getContentResolver();
            ApplicationInfo producer = context.getApplicationInfo();
            ApplicationInfo receiver = context.getPackageManager().getApplicationInfo("nl.atlas.mediaprobe.receiver", 0);
            ApplicationInfo atlas = context.getPackageManager().getApplicationInfo("nl.atlas.gallery", 0);
            note("api=" + Build.VERSION.SDK_INT + " fingerprint=" + Build.FINGERPRINT);
            note("producer uid=" + producer.uid + " target=" + producer.targetSdkVersion
                + " receiver uid=" + receiver.uid + " target=" + receiver.targetSdkVersion
                + " atlas uid=" + atlas.uid + " target=" + atlas.targetSdkVersion);
            require(Process.myUid() == producer.uid && producer.uid != receiver.uid &&
                producer.uid != atlas.uid && receiver.uid != atlas.uid, "UID separation failed");
            String prefix = "atlas-probe-" + java.util.UUID.randomUUID();
            Uri photo = seed(false, prefix + "-photo.jpg");
            Uri video = seed(true, prefix + "-video.mp4");
            Uri sentinel = seed(false, prefix + "-sentinel.jpg");
            Intent launch = new Intent(context, ProducerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = (ProducerActivity) startActivitySync(launch);
            ProducerActivity current = activity;
            runOnMainSync(() -> current.deliver(photo, video, sentinel));
            require(current.done.await(60, TimeUnit.SECONDS), "receiver activity result timed out");
            Intent result = current.result;
            require(result != null, "receiver returned no result");
            note("receiver result=" + result.getExtras());
            require(current.resultCode == Activity.RESULT_OK, "receiver failed: " + result.getStringExtra("error"));
            require(result.getIntExtra("uid", -1) == receiver.uid, "receiver process UID mismatch");
            require(result.getIntExtra("targetSdk", -1) == receiver.targetSdkVersion, "receiver target mismatch");
            Uri[] expected = {photo, video};
            for (int i = 0; i < expected.length; i++) {
                require(expected[i].toString().equals(result.getStringExtra("uri" + i)), "delivered URI mismatch");
                require(hash(resolver.openInputStream(expected[i])).equals(result.getStringExtra("hash" + i)), "receiver byte mismatch");
            }
            String denial = result.getStringExtra("denial");
            require(denial != null && !denial.isEmpty(), "missing denied control");
            note("ungranted sentinel denial: " + denial);
            note("sentinel still readable by owner: " + hash(resolver.openInputStream(sentinel)));
        } catch (Throwable failure) {
            error = failure;
            note(Log.getStackTraceString(failure));
        } finally {
            if (activity != null) {
                ProducerActivity current = activity;
                try { runOnMainSync(current::finish); }
                catch (Throwable failure) { note(Log.getStackTraceString(failure)); if (error == null) error = failure; }
            }
            for (Uri uri : created) {
                try {
                    context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    int deleted = resolver.delete(uri, null, null);
                    note("cleanup uri=" + uri + " deleted=" + deleted);
                    require(deleted == 1, "exact row cleanup failed: " + uri);
                    try (Cursor cursor = resolver.query(uri, new String[]{MediaStore.MediaColumns._ID}, null, null, null)) {
                        require(cursor != null && !cursor.moveToFirst(), "row still exists after cleanup " + uri);
                    }
                } catch (Throwable failure) {
                    note(Log.getStackTraceString(failure));
                    if (error == null) error = failure;
                }
            }
            Bundle output = new Bundle();
            output.putString("stream", record.toString());
            output.putString("probe", error == null ? "MEDIA_PROBE_PASS" : "MEDIA_PROBE_FAIL");
            finish(error == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, output);
        }
    }
}
