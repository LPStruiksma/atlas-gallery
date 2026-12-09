package nl.atlas.shareproof.publisher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.Binder;
import android.os.Process;
import java.io.FileOutputStream;
import java.io.IOException;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;

public final class FixtureProvider extends ContentProvider {
    static final Uri PROBE = Uri.parse("content://nl.atlas.shareproof.publisher.proof/probe");
    private static final Uri UNCOMMITTED = Uri.parse("content://nl.atlas.shareproof.publisher.proof/canceled");
    static final byte[] PAYLOAD = "atlas-share-proof-v1\n".getBytes(StandardCharsets.UTF_8);
    static final String MIME = "application/octet-stream";
    @Override public boolean onCreate() { return true; }
    private void check(Uri uri) {
        if (!PROBE.equals(uri)) throw new SecurityException("unknown synthetic resource");
    }
    private File payload(Uri uri) {
        if (UNCOMMITTED.equals(uri))
            return new File(getContext().getFilesDir(), "synthetic-cancel-committed");
        check(uri);
        return new File(getContext().getFilesDir(), "synthetic-payload");
    }
    // Private, bounded witness for synthetic MIME calls only. Never persist an URI,
    // a token, a caller-supplied identity or bytes. Capture Binder UID before I/O.
    private synchronized void mimeWitness(String method, Uri uri) {
        int callerUid = Binder.getCallingUid();
        int publisherPid = Process.myPid();
        String kind = PROBE.equals(uri) ? "live" : "other";
        File file = new File(getContext().getFilesDir(), "mime-witness");
        byte[] row = (method + " " + kind + " " + callerUid + " " + publisherPid + "\n")
                .getBytes(StandardCharsets.UTF_8);
        if (file.length() + row.length > 16384) throw new IllegalStateException("MIME witness bound");
        try (FileOutputStream stream = new FileOutputStream(file, true)) {
            stream.write(row);
            stream.getFD().sync();
        } catch (IOException e) {
            throw new IllegalStateException("MIME witness unavailable", e);
        }
    }
    @Override public String getType(Uri uri) {
        mimeWitness("full", uri);
        check(uri);
        return MIME;
    }
    @Override public String getTypeAnonymous(Uri uri) {
        mimeWitness("anonymous", uri);
        // No resource-existence or MIME disclosure on the anonymous path.
        return null;
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        File committed = payload(uri);
        if (selection != null || selectionArgs != null || sortOrder != null
                || projection == null || projection.length != 2
                || !OpenableColumns.DISPLAY_NAME.equals(projection[0])
                || !OpenableColumns.SIZE.equals(projection[1])) throw new SecurityException("projection");
        if (!committed.isFile()) throw new SecurityException("not committed");
        MatrixCursor c = new MatrixCursor(projection);
        c.addRow(new Object[]{"synthetic.bin", PAYLOAD.length});
        return c;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File committed = payload(uri);
        if (!"r".equals(mode)) throw new SecurityException("read only");
        if (!committed.isFile()) throw new SecurityException("not committed");
        return ParcelFileDescriptor.open(committed, ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new SecurityException("read only"); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new SecurityException("read only");
    }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new SecurityException("read only"); }
}
