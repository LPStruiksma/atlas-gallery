package nl.atlas.mediaprobe.producer;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.PendingIntent;
import android.app.UiAutomation;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * LIMIT-1A (#1290) isolated synthetic probe across API 30, 33, and 35:
 * - Phase 1: T/F/W request construction matrix (200..5000) on API 30/33 (API 35 carried from #1292).
 * - Phase 2: ACTION_SEND_MULTIPLE / ClipData transport boundary to independent receiver UID.
 * - Phase 3: Cross-UID native consent launch, approve/cancel, Move RELATIVE_PATH update,
 *            and independent MediaStore re-query on clean fixture state per mutating case.
 * - Phase 4: Actual Copy read/write/publish outcomes and independent verification.
 */
public final class Limit1AProbe extends Instrumentation {
    private static final String TAG = "AtlasLimit1A";
    private static final String SRC_REL_PATH = "Pictures/AtlasLimit1ASrc/";
    private static final String MOVE_DEST_REL_PATH = "Pictures/AtlasLimit1AMoveDest/";
    private static final String COPY_DEST_REL_PATH = "Pictures/AtlasLimit1ACopyDest/";

    private final List<Uri> allCreated = new ArrayList<Uri>();
    private ContentResolver resolver;
    private Context context;
    private byte[] photoBytes;
    private String photoHash;
    private String runNonce;
    private int cleanupAttempted = 0;
    private int cleanupDeleted = 0;
    private int cleanupFailed = 0;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    private void note(String line) {
        Log.i(TAG, line);
        Bundle status = new Bundle();
        status.putString("stream", "LIMIT1A " + line + "\n");
        sendStatus(2, status);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    private static String sha256(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b & 255));
        return sb.toString();
    }

    private String hashUri(Uri uri) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = resolver.openInputStream(uri)) {
            require(in != null, "null input stream for " + uri);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b & 255));
        return sb.toString();
    }

    private byte[] readAsset(String name) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = context.getAssets().open(name)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private Uri insertPhoto(String tag, String relPath) throws Exception {
        Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "L1A-" + runNonce + "-" + tag + ".jpg");
        cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath);
        cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(collection, cv);
        require(uri != null, "insert returned null for " + tag);
        allCreated.add(uri);
        try (OutputStream out = resolver.openOutputStream(uri)) {
            require(out != null, "null output stream for " + uri);
            out.write(photoBytes);
        }
        ContentValues pub = new ContentValues();
        pub.put(MediaStore.MediaColumns.IS_PENDING, 0);
        require(resolver.update(uri, pub, null, null) == 1, "publish failed for " + uri);
        return uri;
    }

    private List<Uri> insertBatch(String prefix, int count, String relPath) throws Exception {
        long t0 = SystemClock.elapsedRealtime();
        List<Uri> uris = new ArrayList<Uri>(count);
        for (int i = 0; i < count; i++) {
            uris.add(insertPhoto(prefix + "-" + i, relPath));
        }
        if (count > 0) {
            require(photoHash.equals(hashUri(uris.get(0))), "batch first hash mismatch");
            if (count > 1) {
                require(photoHash.equals(hashUri(uris.get(count - 1))), "batch last hash mismatch");
            }
        }
        note("fixture_insert prefix=" + prefix + " count=" + count + " ms=" + (SystemClock.elapsedRealtime() - t0));
        return uris;
    }

    private static final class QuerySummary {
        int found;
        int active;
        int trashed;
        int favorited;
        int pending;
        int ownerMatch;
        int inSrcPath;
        int inDestPath;
        int sizeMatch;
    }

    private QuerySummary queryExactUris(List<Uri> uris, String expectedDestPath) {
        QuerySummary summary = new QuerySummary();
        if (uris.isEmpty()) return summary;
        Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        String[] projection = new String[]{
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
            MediaStore.MediaColumns.IS_PENDING,
            MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.IS_FAVORITE,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE
        };
        Set<Long> seen = new HashSet<Long>(uris.size());
        int chunkSize = 200;
        for (int start = 0; start < uris.size(); start += chunkSize) {
            int end = Math.min(start + chunkSize, uris.size());
            StringBuilder sel = new StringBuilder(MediaStore.MediaColumns._ID + " IN (");
            String[] args = new String[end - start];
            for (int i = start; i < end; i++) {
                if (i > start) sel.append(',');
                sel.append('?');
                args[i - start] = String.valueOf(ContentUris.parseId(uris.get(i)));
            }
            sel.append(')');
            Bundle queryArgs = new Bundle();
            queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, sel.toString());
            queryArgs.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args);
            if (Build.VERSION.SDK_INT >= 30) {
                queryArgs.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
                queryArgs.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE);
            }
            try (Cursor c = resolver.query(collection, projection, queryArgs, null)) {
                if (c == null) continue;
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    if (!seen.add(id)) continue;
                    summary.found++;
                    String owner = c.getString(1);
                    int isPending = c.isNull(2) ? 0 : c.getInt(2);
                    int isTrashed = c.isNull(3) ? 0 : c.getInt(3);
                    int isFav = c.isNull(4) ? 0 : c.getInt(4);
                    String rel = c.getString(5);
                    long size = c.isNull(6) ? 0L : c.getLong(6);
                    if (context.getPackageName().equals(owner)) summary.ownerMatch++;
                    if (isPending == 1) summary.pending++;
                    if (isTrashed == 1) summary.trashed++;
                    if (isTrashed == 0 && isPending == 0) summary.active++;
                    if (isFav == 1) summary.favorited++;
                    if (SRC_REL_PATH.equals(rel)) summary.inSrcPath++;
                    if (expectedDestPath != null && expectedDestPath.equals(rel)) summary.inDestPath++;
                    if (size == photoBytes.length) summary.sizeMatch++;
                }
            }
        }
        return summary;
    }

    private void checkSentinelActive(Uri sentinel, String phase) throws Exception {
        List<Uri> one = new ArrayList<Uri>(1);
        one.add(sentinel);
        QuerySummary s = queryExactUris(one, null);
        require(s.found == 1 && s.active == 1 && s.trashed == 0 && s.favorited == 0 && s.inSrcPath == 1,
            "sentinel altered at " + phase + " found=" + s.found + " active=" + s.active +
                " trashed=" + s.trashed + " fav=" + s.favorited + " inSrc=" + s.inSrcPath);
        require(photoHash.equals(hashUri(sentinel)), "sentinel bytes altered at " + phase);
    }

    private void cleanupUris(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) return;
        Bundle deleteArgs = new Bundle();
        if (Build.VERSION.SDK_INT >= 30) {
            deleteArgs.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE);
            deleteArgs.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE);
        }
        for (int i = uris.size() - 1; i >= 0; i--) {
            Uri uri = uris.get(i);
            if (!allCreated.remove(uri)) continue;
            cleanupAttempted++;
            try {
                try {
                    context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Throwable ignored) {
                    // Best-effort revoke before delete.
                }
                int deleted = Build.VERSION.SDK_INT >= 30
                    ? resolver.delete(uri, deleteArgs)
                    : resolver.delete(uri, null, null);
                if (deleted == 0) {
                    ContentValues untrash = new ContentValues();
                    untrash.put(MediaStore.MediaColumns.IS_TRASHED, 0);
                    untrash.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    try {
                        resolver.update(uri, untrash, null, null);
                    } catch (Throwable ignored) {
                        // Fall through to delete attempt.
                    }
                    deleted = resolver.delete(uri, null, null);
                }
                if (deleted == 1) {
                    cleanupDeleted++;
                } else {
                    cleanupFailed++;
                    note("cleanup_failed uri=" + uri + " deleted=" + deleted);
                }
            } catch (Throwable t) {
                cleanupFailed++;
                note("cleanup_exception uri=" + uri + "\n" + Log.getStackTraceString(t));
            }
        }
    }

    private static long[] extractIds(List<Uri> uris) {
        long[] ids = new long[uris.size()];
        for (int i = 0; i < uris.size(); i++) ids[i] = ContentUris.parseId(uris.get(i));
        return ids;
    }

    private void runConstructionMatrix(List<Uri> pool, Uri sentinel) throws Exception {
        if (Build.VERSION.SDK_INT >= 35) {
            note("phase1_construction status=SKIPPED_CARRIED_FROM_1292_RUN_46371117678 api=" + Build.VERSION.SDK_INT);
            return;
        }
        int[] counts = new int[]{200, 201, 500, 501, 1000, 2000, 2001, 5000};
        for (int n : counts) {
            while (pool.size() < n) {
                pool.add(insertPhoto("p1-" + pool.size(), SRC_REL_PATH));
            }
            List<Uri> sub = new ArrayList<Uri>(pool.subList(0, n));
            constructOne("trash", n, sub);
            constructOne("favorite", n, sub);
            constructOne("write", n, sub);
            QuerySummary q = queryExactUris(sub, null);
            checkSentinelActive(sentinel, "phase1_n=" + n);
            note("phase1_postquery n=" + n + " found=" + q.found + " active=" + q.active +
                " trashed=" + q.trashed + " fav=" + q.favorited + " sentinel=active launch=NOT_LAUNCHED");
        }
    }

    private void constructOne(String op, int n, List<Uri> uris) {
        long t0 = SystemClock.elapsedRealtime();
        try {
            PendingIntent pending;
            if ("trash".equals(op)) {
                pending = MediaStore.createTrashRequest(resolver, uris, true);
            } else if ("favorite".equals(op)) {
                pending = MediaStore.createFavoriteRequest(resolver, uris, true);
            } else {
                pending = MediaStore.createWriteRequest(resolver, uris);
            }
            note("phase1_construct op=" + op + " n=" + n + " result=RETURNED creator=" +
                pending.getCreatorPackage() + " creatorUid=" + pending.getCreatorUid() +
                " ms=" + (SystemClock.elapsedRealtime() - t0) + " launch=NOT_LAUNCHED");
        } catch (Throwable t) {
            note("phase1_construct op=" + op + " n=" + n + " result=ERROR errorClass=" +
                t.getClass().getName() + " ms=" + (SystemClock.elapsedRealtime() - t0) +
                " launch=NOT_LAUNCHED\n" + Log.getStackTraceString(t));
        }
    }

    private boolean runSingleShareAttempt(final Limit1AHostActivity host, List<Uri> pool, int n,
            Uri sentinel, boolean includeExtraStream, String label) throws Exception {
        while (pool.size() < n) {
            pool.add(insertPhoto("share-" + pool.size(), SRC_REL_PATH));
        }
        final List<Uri> sub = new ArrayList<Uri>(pool.subList(0, n));
        long t0 = SystemClock.elapsedRealtime();
        runOnMainSync(new Runnable() {
            @Override public void run() {
                host.launchShare(sub, sentinel, photoHash, includeExtraStream);
            }
        });
        boolean finished = host.done.await(90, TimeUnit.SECONDS);
        long totalMs = SystemClock.elapsedRealtime() - t0;
        String mode = includeExtraStream ? "share" : "share-clipdata-only";
        if (!finished) {
            note("phase2_share label=" + label + " mode=" + mode + " n=" + n +
                " parcelBytes=" + host.lastParcelBytes + " outcome=TIMEOUT totalMs=" + totalMs);
            return false;
        }
        if (host.launchError != null) {
            note("phase2_share label=" + label + " mode=" + mode + " n=" + n +
                " parcelBytes=" + host.lastParcelBytes + " outcome=LAUNCH_ERROR errorClass=" +
                host.launchError.getClass().getName() + " totalMs=" + totalMs + "\n" +
                Log.getStackTraceString(host.launchError));
            return false;
        }
        Intent res = host.result;
        if (res == null) {
            note("phase2_share label=" + label + " mode=" + mode + " n=" + n +
                " parcelBytes=" + host.lastParcelBytes + " outcome=NULL_RESULT resultCode=" +
                host.resultCode + " totalMs=" + totalMs);
            return false;
        }
        String status = res.getStringExtra("status");
        int clipCount = res.getIntExtra("clipCount", -1);
        int extraCount = res.getIntExtra("extraStreamCount", -1);
        int readable = res.getIntExtra("readableCount", -1);
        int hashMatches = res.getIntExtra("hashMatchCount", -1);
        int receiverUid = res.getIntExtra("uid", -1);
        String sentinelDenial = res.getStringExtra("sentinelDenial");
        String firstErr = res.getStringExtra("firstReadError");
        String err = res.getStringExtra("error");
        boolean ok = "RECEIVED".equals(status) && clipCount == n &&
            (!includeExtraStream || extraCount == n) &&
            readable == n && hashMatches == n &&
            sentinelDenial != null && sentinelDenial.contains("SecurityException");
        note("phase2_share label=" + label + " mode=" + mode + " n=" + n +
            " parcelBytes=" + host.lastParcelBytes + " outcome=" + (ok ? "PASS" : "FAIL") +
            " status=" + status + " receiverUid=" + receiverUid +
            " clipCount=" + clipCount + " extraStreamCount=" + extraCount +
            " readable=" + readable + " hashMatches=" + hashMatches +
            " sentinelDenial=" + sentinelDenial + " totalMs=" + totalMs +
            (firstErr != null ? " firstReadError=" + firstErr : "") +
            (err != null ? "\n" + err : ""));
        for (Uri u : sub) {
            try {
                context.revokeUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {
                // Best-effort revoke between share attempts.
            }
        }
        return ok;
    }

    private void runShareBoundarySweep(Limit1AHostActivity host, List<Uri> pool, Uri sentinel) throws Exception {
        int[] coarse = new int[]{200, 500, 501, 750, 1000, 1500, 2000, 2500, 3000, 4000, 5000};
        int low = 0;
        int high = -1;
        for (int n : coarse) {
            boolean ok = runSingleShareAttempt(host, pool, n, sentinel, true, "coarse");
            if (ok) {
                low = n;
            } else {
                high = n;
                break;
            }
        }
        if (high > 0 && low > 0) {
            int lo = low;
            int hi = high;
            while (hi - lo > 1) {
                int mid = lo + (hi - lo) / 2;
                boolean ok = runSingleShareAttempt(host, pool, mid, sentinel, true, "bsearch");
                if (ok) {
                    lo = mid;
                } else {
                    hi = mid;
                }
            }
            note("phase2_share_boundary maxPass=" + lo + " firstFail=" + hi);
            for (int r = 1; r <= 2; r++) {
                runSingleShareAttempt(host, pool, lo, sentinel, true, "repeat_pass_" + r);
                runSingleShareAttempt(host, pool, hi, sentinel, true, "repeat_fail_" + r);
            }
            runSingleShareAttempt(host, pool, hi, sentinel, false, "clipdata_only_at_firstFail");
        } else if (high == -1 && low > 0) {
            note("phase2_share_boundary maxPass=" + low + " firstFail=NONE_UP_TO_" + low);
            runSingleShareAttempt(host, pool, low, sentinel, true, "repeat_pass_1");
        } else {
            note("phase2_share_boundary maxPass=0 firstFail=" + high);
        }
        checkSentinelActive(sentinel, "phase2_share_end");
    }

    private static void collectNodeInfo(AccessibilityNodeInfo node, List<String> texts, List<String> buttons) {
        if (node == null) return;
        CharSequence txt = node.getText();
        String viewId = node.getViewIdResourceName();
        if (txt != null && txt.length() > 0) {
            texts.add(txt.toString().replace('\n', ' '));
        }
        if (node.isClickable()) {
            buttons.add((viewId == null ? "no-id" : viewId) + ":" + (txt == null ? "" : txt.toString()));
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                collectNodeInfo(child, texts, buttons);
                child.recycle();
            }
        }
    }

    private static AccessibilityNodeInfo findConsentButton(AccessibilityNodeInfo root, boolean approve) {
        if (root == null) return null;
        String targetId = approve ? ":id/button1" : ":id/button2";
        AccessibilityNodeInfo byId = findByIdSuffix(root, targetId);
        if (byId != null) return byId;
        String[] labels = approve
            ? new String[]{"allow", "move to trash", "trash", "ok", "allow all"}
            : new String[]{"deny", "cancel", "don't allow", "dont allow"};
        return findByText(root, labels);
    }

    private static AccessibilityNodeInfo findByIdSuffix(AccessibilityNodeInfo node, String suffix) {
        if (node == null) return null;
        String id = node.getViewIdResourceName();
        if (id != null && id.endsWith(suffix) && node.isClickable() && node.isEnabled()) {
            return AccessibilityNodeInfo.obtain(node);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                AccessibilityNodeInfo hit = findByIdSuffix(child, suffix);
                child.recycle();
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private static AccessibilityNodeInfo findByText(AccessibilityNodeInfo node, String[] labels) {
        if (node == null) return null;
        CharSequence t = node.getText();
        if (t != null && node.isClickable() && node.isEnabled()) {
            String lower = t.toString().trim().toLowerCase(Locale.US);
            for (String label : labels) {
                if (lower.equals(label)) return AccessibilityNodeInfo.obtain(node);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                AccessibilityNodeInfo hit = findByText(child, labels);
                child.recycle();
                if (hit != null) return hit;
            }
        }
        return null;
    }

    private void runConsentCase(final Limit1AHostActivity host, final String op, int n,
            final boolean approve, Uri sentinel) throws Exception {
        final String destPath = ("move".equals(op) || "write".equals(op)) ? MOVE_DEST_REL_PATH : null;
        List<Uri> batch = insertBatch("c-" + op + "-" + (approve ? "ok" : "no") + "-" + n, n, SRC_REL_PATH);
        try {
            final long[] ids = extractIds(batch);
            long t0 = SystemClock.elapsedRealtime();
            runOnMainSync(new Runnable() {
                @Override public void run() {
                    host.launchConsent(op, ids, destPath);
                }
            });
            UiAutomation ui = getUiAutomation();
            boolean clicked = false;
            String dialogSummary = "NONE";
            long deadline = SystemClock.elapsedRealtime() + 25000L;
            while (SystemClock.elapsedRealtime() < deadline && host.done.getCount() > 0) {
                List<AccessibilityNodeInfo> roots = new ArrayList<AccessibilityNodeInfo>();
                List<AccessibilityWindowInfo> windows = ui.getWindows();
                if (windows != null) {
                    for (AccessibilityWindowInfo w : windows) {
                        AccessibilityNodeInfo r = w.getRoot();
                        if (r != null) roots.add(r);
                    }
                }
                AccessibilityNodeInfo activeRoot = ui.getRootInActiveWindow();
                if (activeRoot != null) roots.add(activeRoot);
                for (AccessibilityNodeInfo root : roots) {
                    try {
                        if (clicked) continue;
                        CharSequence pkgCs = root.getPackageName();
                        String pkg = pkgCs == null ? "" : pkgCs.toString();
                        if (pkg.equals("nl.atlas.mediaprobe.producer") ||
                                pkg.equals("nl.atlas.mediaprobe.receiver") ||
                                pkg.equals("com.android.systemui")) {
                            continue;
                        }
                        AccessibilityNodeInfo btn = findConsentButton(root, approve);
                        if (btn != null) {
                            List<String> texts = new ArrayList<String>();
                            List<String> buttons = new ArrayList<String>();
                            collectNodeInfo(root, texts, buttons);
                            dialogSummary = "pkg=" + pkg + " texts=" + texts + " buttons=" + buttons +
                                " clicked=" + btn.getViewIdResourceName() + ":" + btn.getText();
                            btn.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                            btn.recycle();
                            clicked = true;
                        }
                    } finally {
                        root.recycle();
                    }
                }
                if (clicked) break;
                SystemClock.sleep(200);
            }
            boolean finished = host.done.await(150, TimeUnit.SECONDS);
            long totalMs = SystemClock.elapsedRealtime() - t0;
            if (!finished) {
                StringBuilder dump = new StringBuilder();
                AccessibilityNodeInfo active = ui.getRootInActiveWindow();
                if (active != null) {
                    try {
                        List<String> texts = new ArrayList<String>();
                        List<String> buttons = new ArrayList<String>();
                        collectNodeInfo(active, texts, buttons);
                        dump.append("activePkg=").append(active.getPackageName())
                            .append(" texts=").append(texts).append(" buttons=").append(buttons);
                    } finally {
                        active.recycle();
                    }
                }
                note("phase3_consent op=" + op + " action=" + (approve ? "APPROVE" : "CANCEL") +
                    " n=" + n + " dialog=" + dialogSummary + " timeoutDump=[" + dump + "]" +
                    " outcome=TIMEOUT totalMs=" + totalMs);
                ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
                SystemClock.sleep(500);
                return;
            }
            Intent res = host.result;
            String status = res == null ? "NULL_RESULT" : res.getStringExtra("status");
            int consentCode = res == null ? Integer.MIN_VALUE : res.getIntExtra("consentResultCode", Integer.MIN_VALUE);
            long constructMs = res == null ? -1L : res.getLongExtra("constructMs", -1L);
            String creatorPkg = res == null ? null : res.getStringExtra("creatorPackage");
            int creatorUid = res == null ? -1 : res.getIntExtra("creatorUid", -1);
            String errClass = res == null ? null : res.getStringExtra("errorClass");
            String err = res == null ? null : res.getStringExtra("error");
            int moveUpdated = res == null ? -1 : res.getIntExtra("moveUpdatedCount", -1);
            int moveFailed = res == null ? -1 : res.getIntExtra("moveFailedCount", -1);
            long moveMs = res == null ? -1L : res.getLongExtra("moveMs", -1L);
            String moveErr = res == null ? null : res.getStringExtra("moveFirstError");
            String postCancelWrite = res == null ? null : res.getStringExtra("postCancelWrite");

            QuerySummary q = queryExactUris(batch, destPath);
            checkSentinelActive(sentinel, "phase3_" + op + "_" + (approve ? "ok" : "no") + "_" + n);
            note("phase3_consent op=" + op + " action=" + (approve ? "APPROVE" : "CANCEL") +
                " n=" + n + " status=" + status + " constructMs=" + constructMs +
                " creator=" + creatorPkg + " creatorUid=" + creatorUid +
                " dialogClicked=" + clicked + " dialog=[" + dialogSummary + "]" +
                " consentResultCode=" + consentCode + " totalMs=" + totalMs +
                " postQuery=[found=" + q.found + " active=" + q.active + " trashed=" + q.trashed +
                " fav=" + q.favorited + " inSrc=" + q.inSrcPath + " inDest=" + q.inDestPath +
                " ownerMatch=" + q.ownerMatch + " sizeMatch=" + q.sizeMatch + "]" +
                (moveUpdated >= 0 ? " move=[updated=" + moveUpdated + " failed=" + moveFailed + " ms=" + moveMs + "]" : "") +
                (postCancelWrite != null ? " postCancelWrite=" + postCancelWrite : "") +
                (errClass != null ? " errorClass=" + errClass : "") +
                (moveErr != null ? "\nmoveFirstError=" + moveErr : "") +
                (err != null ? "\n" + err : ""));
        } finally {
            cleanupUris(batch);
        }
    }

    private void runCopyCase(int n, Uri sentinel) throws Exception {
        List<Uri> src = insertBatch("copy-src-" + n, n, SRC_REL_PATH);
        List<Uri> dest = new ArrayList<Uri>(n);
        try {
            long t0 = SystemClock.elapsedRealtime();
            Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            int copied = 0;
            int failed = 0;
            String firstError = null;
            for (int i = 0; i < src.size(); i++) {
                Uri sourceUri = src.get(i);
                Uri created = null;
                try {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, "L1A-copy-" + runNonce + "-" + n + "-" + i + ".jpg");
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, COPY_DEST_REL_PATH);
                    cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    created = resolver.insert(collection, cv);
                    require(created != null, "copy insert null at " + i);
                    allCreated.add(created);
                    dest.add(created);
                    long total = 0L;
                    try (InputStream in = resolver.openInputStream(sourceUri);
                         OutputStream out = resolver.openOutputStream(created, "w")) {
                        require(in != null && out != null, "null stream at " + i);
                        byte[] buf = new byte[8192];
                        int read;
                        while ((read = in.read(buf)) != -1) {
                            out.write(buf, 0, read);
                            total += read;
                        }
                    }
                    require(total == photoBytes.length, "short copy " + total + " != " + photoBytes.length);
                    ContentValues pub = new ContentValues();
                    pub.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    require(resolver.update(created, pub, null, null) == 1, "copy publish failed at " + i);
                    copied++;
                } catch (Throwable t) {
                    failed++;
                    if (firstError == null) firstError = "index=" + i + " " + Log.getStackTraceString(t);
                }
            }
            long copyMs = SystemClock.elapsedRealtime() - t0;
            QuerySummary srcQ = queryExactUris(src, null);
            QuerySummary destQ = queryExactUris(dest, COPY_DEST_REL_PATH);
            boolean hashOk = !dest.isEmpty() && photoHash.equals(hashUri(dest.get(0))) &&
                photoHash.equals(hashUri(dest.get(dest.size() / 2))) &&
                photoHash.equals(hashUri(dest.get(dest.size() - 1)));
            checkSentinelActive(sentinel, "phase4_copy_" + n);
            note("phase4_copy n=" + n + " copied=" + copied + " failed=" + failed + " ms=" + copyMs +
                " srcQuery=[found=" + srcQ.found + " active=" + srcQ.active + " inSrc=" + srcQ.inSrcPath + "]" +
                " destQuery=[found=" + destQ.found + " active=" + destQ.active + " inDest=" + destQ.inDestPath +
                " sizeMatch=" + destQ.sizeMatch + "] sampleHashMatch=" + hashOk +
                (firstError != null ? "\nfirstError=" + firstError : ""));
        } finally {
            cleanupUris(dest);
            cleanupUris(src);
        }
    }

    @Override public void onStart() {
        Throwable fatal = null;
        Limit1AHostActivity host = null;
        List<Uri> sharedPool = new ArrayList<Uri>();
        List<Uri> sentinelList = new ArrayList<Uri>(1);
        try {
            context = getTargetContext();
            resolver = context.getContentResolver();
            runNonce = UUID.randomUUID().toString().substring(0, 8);
            photoBytes = readAsset("photo.jpg");
            photoHash = sha256(photoBytes);

            ApplicationInfo producer = context.getApplicationInfo();
            ApplicationInfo receiver = context.getPackageManager().getApplicationInfo("nl.atlas.mediaprobe.receiver", 0);
            ApplicationInfo atlas = context.getPackageManager().getApplicationInfo("nl.atlas.gallery", 0);
            note("env api=" + Build.VERSION.SDK_INT + " fingerprint=" + Build.FINGERPRINT +
                " product=" + Build.PRODUCT + " hardware=" + Build.HARDWARE +
                " producerUid=" + producer.uid + " producerTarget=" + producer.targetSdkVersion +
                " receiverUid=" + receiver.uid + " receiverTarget=" + receiver.targetSdkVersion +
                " atlasUid=" + atlas.uid + " atlasTarget=" + atlas.targetSdkVersion +
                " photoBytes=" + photoBytes.length + " photoSha256=" + photoHash);
            require(Process.myUid() == producer.uid && producer.uid != receiver.uid &&
                producer.uid != atlas.uid && receiver.uid != atlas.uid, "UID separation failed");

            Uri sentinel = insertPhoto("sentinel", SRC_REL_PATH);
            sentinelList.add(sentinel);
            checkSentinelActive(sentinel, "init");

            Intent launch = new Intent(context, Limit1AHostActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            host = (Limit1AHostActivity) startActivitySync(launch);

            // Phase 1: T/F/W request construction matrix (API 30 & 33; API 35 carried from #1292).
            runConstructionMatrix(sharedPool, sentinel);

            // Phase 2: ACTION_SEND_MULTIPLE / ClipData transport boundary to independent receiver.
            runShareBoundarySweep(host, sharedPool, sentinel);

            // Clean Phase 1/2 pool before mutating Phase 3 cases.
            cleanupUris(sharedPool);
            sharedPool.clear();

            // Phase 3: Cross-UID native consent cancel & approve + Move RELATIVE_PATH update.
            runConsentCase(host, "trash", 3, false, sentinel);
            runConsentCase(host, "favorite", 3, false, sentinel);
            runConsentCase(host, "write", 3, false, sentinel);

            int[] trashCounts = new int[]{3, 201, 501, 1000, 2000, 2001};
            for (int n : trashCounts) {
                runConsentCase(host, "trash", n, true, sentinel);
            }
            int[] favCounts = new int[]{3, 501, 1000, 2000, 2001};
            for (int n : favCounts) {
                runConsentCase(host, "favorite", n, true, sentinel);
            }
            int[] moveCounts = new int[]{3, 501, 1000, 2000, 2001};
            for (int n : moveCounts) {
                runConsentCase(host, "move", n, true, sentinel);
            }

            // Phase 4: Actual Copy read/write/publish outcomes.
            runCopyCase(3, sentinel);
            runCopyCase(501, sentinel);

            checkSentinelActive(sentinel, "final");
        } catch (Throwable t) {
            fatal = t;
            note("FATAL\n" + Log.getStackTraceString(t));
        } finally {
            if (host != null) {
                final Limit1AHostActivity h = host;
                try {
                    runOnMainSync(new Runnable() {
                        @Override public void run() { h.finish(); }
                    });
                } catch (Throwable t) {
                    note("host_finish_error\n" + Log.getStackTraceString(t));
                }
            }
            cleanupUris(sharedPool);
            cleanupUris(sentinelList);
            if (!allCreated.isEmpty()) {
                cleanupUris(new ArrayList<Uri>(allCreated));
            }
            note("cleanup_summary attempted=" + cleanupAttempted + " deleted=" + cleanupDeleted +
                " failed=" + cleanupFailed + " remainingTracked=" + allCreated.size());
            boolean pass = fatal == null && cleanupFailed == 0 && allCreated.isEmpty();
            Bundle out = new Bundle();
            out.putString("probe", pass ? "LIMIT1A_PROBE_PASS" : "LIMIT1A_PROBE_FAIL");
            finish(pass ? Activity.RESULT_OK : Activity.RESULT_CANCELED, out);
        }
    }
}
