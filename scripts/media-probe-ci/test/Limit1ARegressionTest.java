package nl.atlas.mediaprobe.test;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import nl.atlas.mediaprobe.common.Limit1AAttemptTracker;
import nl.atlas.mediaprobe.common.Limit1AAttemptTracker.Attempt;
import nl.atlas.mediaprobe.common.Limit1AAttemptTracker.CallbackDisposition;
import nl.atlas.mediaprobe.common.Limit1AAttemptTracker.State;
import nl.atlas.mediaprobe.common.Limit1AFailureLog;

/**
 * Focused JVM regression suite for LIMIT-1A (#1290 / PR #1366):
 * 1. Multiple distinct per-item failures across Copy, Share, and Move retain every
 *    item's index, URI, error class, message, and full stack trace in the raw record
 *    and line sink, while bounded Intent summaries explicitly point to the complete record.
 * 2. Timed-out Share/Consent attempts are uniquely correlated and retired so late or
 *    mismatched callbacks never complete or contaminate a subsequent attempt.
 */
public final class Limit1ARegressionTest {
    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static String syntheticMediaUri(int id) {
        return "content://media/external_primary/images/media/" + id; // guard: allow-public
    }

    private static void testMultiFailureRetentionAcrossCopyShareMove() throws Exception {
        File tmpDir = Files.createTempDirectory("limit1a-fail-test-").toFile();
        try {
            File rawFile = new File(tmpDir, "limit1a-failures.log");
            final List<String> sinkLines = new ArrayList<String>();
            Limit1AFailureLog log = new Limit1AFailureLog(rawFile, new Limit1AFailureLog.LineSink() {
                @Override public void emit(String line) {
                    sinkLines.add(line);
                }
            });
            log.ensureInitialized("test-run");

            // Simulate 4 distinct failures in a Share batch (null URI, hash mismatch, SecurityException + FileNotFoundException).
            Limit1AFailureLog.AttemptRecorder shareRec = log.beginAttempt("share-2001", "share");
            shareRec.recordFailure(0, "null", "null_uri_in_clipdata", null);
            shareRec.recordFailure(2, syntheticMediaUri(102),
                "hash_mismatch expected=aaa actual=bbb", null);
            shareRec.recordFailure(5, syntheticMediaUri(105),
                "share_read_exception", new SecurityException("Permission Denial: synthetic sentinel 105"));
            shareRec.recordFailure(7, syntheticMediaUri(107),
                "share_read_exception", new FileNotFoundException("Missing synthetic row 107"));

            require(shareRec.getFailureCount() == 4, "Expected 4 share failures, got " + shareRec.getFailureCount());
            String shareSummary = shareRec.boundedSummary("limit1a-receiver-failures.log", "AtlasLimit1AReceiver");
            require(shareSummary != null, "Expected bounded share summary");
            require(shareSummary.contains("BOUNDED_SUMMARY showing=1_of_4"), "Summary must mark bounded 1_of_4: " + shareSummary);
            require(shareSummary.contains("fullRecordArtifact=limit1a-receiver-failures.log"), "Summary must name artifact: " + shareSummary);
            require(shareSummary.contains("attemptId=share-2001"), "Summary must include attemptId: " + shareSummary);
            require(shareSummary.contains("devicePath=" + rawFile.getAbsolutePath()), "Summary must include devicePath: " + shareSummary);

            // Simulate 3 distinct failures in a Move batch (rows=0, SecurityException, IllegalStateException with cause).
            Limit1AFailureLog.AttemptRecorder moveRec = log.beginAttempt("consent-2002", "move");
            moveRec.recordFailure(1, syntheticMediaUri(201),
                "unexpected_update_rows rows=0 destPath=Pictures/AtlasLimit1AMoveDest/", null);
            moveRec.recordFailure(3, syntheticMediaUri(203),
                "move_update_exception destPath=Pictures/AtlasLimit1AMoveDest/",
                new SecurityException("Move denied for synthetic row 203"));
            moveRec.recordFailure(4, syntheticMediaUri(204),
                "move_update_exception destPath=Pictures/AtlasLimit1AMoveDest/",
                new IllegalStateException("Outer move failure 204", new IOException("Inner provider I/O cause 204")));

            require(moveRec.getFailureCount() == 3, "Expected 3 move failures, got " + moveRec.getFailureCount());
            String moveSummary = moveRec.boundedSummary("limit1a-receiver-failures.log", "AtlasLimit1AReceiver");
            require(moveSummary != null && moveSummary.contains("BOUNDED_SUMMARY showing=1_of_3"),
                "Unexpected move summary: " + moveSummary);

            // Simulate 25 distinct failures in a Copy batch with long messages to prove raw record is unbounded while summary stays bounded.
            Limit1AFailureLog.AttemptRecorder copyRec = log.beginAttempt("copy-501", "copy");
            StringBuilder longDetail = new StringBuilder();
            for (int k = 0; k < 200; k++) longDetail.append("extra_context_").append(k).append(';');
            for (int i = 0; i < 25; i++) {
                copyRec.recordFailure(i, syntheticMediaUri(300 + i),
                    "destUri=" + syntheticMediaUri(400 + i),
                    new IOException("Copy failure #" + i + " " + (i == 0 ? longDetail.toString() : "distinct-copy-err-" + i)));
            }
            require(copyRec.getFailureCount() == 25, "Expected 25 copy failures");
            String copySummary = copyRec.boundedSummary("limit1a-producer-failures.log", "AtlasLimit1A");
            require(copySummary != null && copySummary.length() <= 1024,
                "Bounded copy summary must stay <= 1024 chars, got " + (copySummary == null ? -1 : copySummary.length()));
            require(copySummary.contains("BOUNDED_SUMMARY showing=1_of_25"), "Unexpected copy summary: " + copySummary);
            require(copySummary.contains("fullRecordArtifact=limit1a-producer-failures.log"), "Missing copy artifact pointer");

            // Verify raw artifact file contains EVERY distinct failure and full stack traces (including causes).
            String rawContent = new String(Files.readAllBytes(rawFile.toPath()), StandardCharsets.UTF_8);
            require(rawContent.contains("null_uri_in_clipdata"), "Missing Share failure #0");
            require(rawContent.contains("hash_mismatch expected=aaa actual=bbb"), "Missing Share failure #2");
            require(rawContent.contains("Permission Denial: synthetic sentinel 105"), "Missing Share failure #5");
            require(rawContent.contains("Missing synthetic row 107"), "Missing Share failure #7");
            require(rawContent.contains("unexpected_update_rows rows=0"), "Missing Move failure #1");
            require(rawContent.contains("Move denied for synthetic row 203"), "Missing Move failure #3");
            require(rawContent.contains("Outer move failure 204"), "Missing Move failure #4 outer");
            require(rawContent.contains("Inner provider I/O cause 204"), "Missing Move failure #4 inner cause");
            require(rawContent.contains("Caused by: java.io.IOException: Inner provider I/O cause 204"),
                "Missing full causal stack trace in raw record");
            for (int i = 1; i < 25; i++) {
                require(rawContent.contains("distinct-copy-err-" + i), "Missing Copy failure #" + i);
                require(rawContent.contains("uri=" + syntheticMediaUri(300 + i)),
                    "Missing Copy URI #" + i);
            }
            require(rawContent.contains("Limit1ARegressionTest.testMultiFailureRetentionAcrossCopyShareMove"),
                "Raw file must retain stack trace frames");
            require(!sinkLines.isEmpty(), "Line sink must receive every failure line");
            require(log.getWriteError() == null, "Expected no write error: " + log.getWriteError());

            // Verify file write failure is surfaced, never silently swallowed.
            File unwritable = tmpDir; // Opening a directory as a FileOutputStream throws IOException.
            final List<String> errSink = new ArrayList<String>();
            Limit1AFailureLog brokenLog = new Limit1AFailureLog(unwritable, new Limit1AFailureLog.LineSink() {
                @Override public void emit(String line) {
                    errSink.add(line);
                }
            });
            Limit1AFailureLog.AttemptRecorder brokenRec = brokenLog.beginAttempt("broken-1", "copy");
            brokenRec.recordFailure(0, syntheticMediaUri(1), "test", new RuntimeException("boom"));
            require(brokenLog.getWriteError() != null && brokenLog.getWriteError().contains("Exception"),
                "File write error must be preserved, not swallowed");
            require(!errSink.isEmpty(), "File write error and failure record must still reach line sink");
        } finally {
            File[] files = tmpDir.listFiles();
            if (files != null) {
                for (File f : files) f.delete();
            }
            tmpDir.delete();
        }
    }

    private static void testLateCallbackIsolationAndAttemptCorrelation() {
        Limit1AAttemptTracker<String> tracker = new Limit1AAttemptTracker<String>(2000);

        // Attempt 1 starts, times out, and is retired.
        Attempt<String> attempt1 = tracker.beginAttempt("share", "bsearch_n2000");
        require(attempt1.requestCode == 2000, "Expected req 2000");
        require("share-2000".equals(attempt1.attemptId), "Expected share-2000");
        require(tracker.retireIfActive(attempt1), "Attempt 1 must transition ACTIVE -> TIMED_OUT_RETIRED");
        require(attempt1.getState() == State.TIMED_OUT_RETIRED, "Attempt 1 state must be TIMED_OUT_RETIRED");
        require(attempt1.done.getCount() == 1, "Retiring must not fabricate a completed latch");

        // Attempt 2 starts with a distinct requestCode and attemptId.
        Attempt<String> attempt2 = tracker.beginAttempt("share", "bsearch_n1750");
        require(attempt2.requestCode == 2001, "Expected distinct req 2001");
        require("share-2001".equals(attempt2.attemptId), "Expected distinct share-2001");

        // Late callback from retired Attempt 1 arrives while Attempt 2 is in flight.
        CallbackDisposition d1 = tracker.deliverResult(attempt1.requestCode, -1, "STALE_RESULT_N2000", attempt1.attemptId);
        require(d1 == CallbackDisposition.IGNORED_RETIRED, "Expected IGNORED_RETIRED, got " + d1);
        require(attempt2.getState() == State.ACTIVE, "Attempt 2 must remain ACTIVE after late Attempt 1 callback");
        require(attempt2.done.getCount() == 1, "Attempt 2 latch must NOT be counted down by late Attempt 1 callback");
        require(attempt2.getResultData() == null, "Attempt 2 data must remain null");

        // Even a late null-data callback (RESULT_CANCELED) for retired Attempt 1 must be ignored.
        CallbackDisposition d1Null = tracker.deliverResult(attempt1.requestCode, 0, null, null);
        require(d1Null == CallbackDisposition.IGNORED_RETIRED, "Expected IGNORED_RETIRED for stale null result");
        require(attempt2.getState() == State.ACTIVE && attempt2.done.getCount() == 1,
            "Attempt 2 must still be ACTIVE after stale null callback");

        // A rogue non-null callback on Attempt 2's requestCode carrying Attempt 1's attemptId must be rejected.
        CallbackDisposition dMismatch = tracker.deliverResult(attempt2.requestCode, -1, "WRONG_ID_PAYLOAD", attempt1.attemptId);
        require(dMismatch == CallbackDisposition.IGNORED_ATTEMPT_ID_MISMATCH,
            "Expected IGNORED_ATTEMPT_ID_MISMATCH, got " + dMismatch);
        require(attempt2.getState() == State.ACTIVE && attempt2.done.getCount() == 1,
            "Mismatched attemptId must not complete Attempt 2");

        // Attempt 2's own matching callback arrives and completes Attempt 2 cleanly.
        CallbackDisposition d2 = tracker.deliverResult(attempt2.requestCode, -1, "REAL_RESULT_N1750", attempt2.attemptId);
        require(d2 == CallbackDisposition.ACCEPTED, "Expected ACCEPTED for Attempt 2");
        require(attempt2.getState() == State.COMPLETED, "Attempt 2 must be COMPLETED");
        require(attempt2.done.getCount() == 0, "Attempt 2 latch must be released");
        require("REAL_RESULT_N1750".equals(attempt2.getResultData()), "Attempt 2 must keep its own payload");
        require(attempt2.getResultCode() == -1, "Attempt 2 resultCode must be -1");

        // Duplicate callback on already-completed Attempt 2 must be ignored without overwriting result.
        CallbackDisposition dDup = tracker.deliverResult(attempt2.requestCode, 0, "DUP_OVERWRITE", attempt2.attemptId);
        require(dDup == CallbackDisposition.IGNORED_ALREADY_SETTLED, "Expected IGNORED_ALREADY_SETTLED");
        require("REAL_RESULT_N1750".equals(attempt2.getResultData()), "Duplicate callback must not overwrite Attempt 2");

        // Race: if Attempt 2 already completed, retireIfActive must return false.
        require(!tracker.retireIfActive(attempt2), "retireIfActive on completed attempt must return false");

        // Attempt 3 receives an ActivityTaskManager TransactionTooLargeException RESULT_CANCELED (data=null).
        Attempt<String> attempt3 = tracker.beginAttempt("share", "bsearch_n2500");
        CallbackDisposition d3 = tracker.deliverResult(attempt3.requestCode, 0, null, null);
        require(d3 == CallbackDisposition.ACCEPTED, "Null-data RESULT_CANCELED for active attempt must be ACCEPTED");
        require(attempt3.getState() == State.COMPLETED && attempt3.getResultCode() == 0 && attempt3.getResultData() == null,
            "Attempt 3 must record RESULT_CANCELED with null data");

        // Unknown requestCode is ignored and logged.
        CallbackDisposition dUnknown = tracker.deliverResult(9999, -1, "UNKNOWN", "share-9999");
        require(dUnknown == CallbackDisposition.IGNORED_UNKNOWN_REQUEST_CODE, "Expected IGNORED_UNKNOWN_REQUEST_CODE");

        List<String> events = tracker.getIgnoredCallbackEvents();
        require(events.size() == 5, "Expected 5 raw ignored-callback events, got " + events.size() + ": " + events);
        require(events.get(0).contains("LATE_CALLBACK_RETIRED_ATTEMPT") && events.get(0).contains("share-2000"),
            "Missing retired-attempt event detail: " + events.get(0));
        require(events.get(2).contains("ATTEMPT_ID_MISMATCH") && events.get(2).contains("expectedAttemptId=share-2001"),
            "Missing mismatch event detail: " + events.get(2));
        require(tracker.getRetiredCount() == 1, "Expected retiredCount=1, got " + tracker.getRetiredCount());
    }

    public static void main(String[] args) throws Exception {
        testMultiFailureRetentionAcrossCopyShareMove();
        testLateCallbackIsolationAndAttemptCorrelation();
        System.out.println("LIMIT1A_REGRESSION_TESTS_PASS");
    }
}
