package nl.atlas.mediaprobe.common;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/**
 * Attempt-scoped callback correlator and retirement state machine for LIMIT-1A (#1290)
 * cross-UID Activity launches (Share and Consent). Each launch receives a unique
 * requestCode and attemptId so late callbacks from timed-out/retired attempts or
 * mismatched attemptIds can never complete or contaminate a subsequent attempt.
 */
public final class Limit1AAttemptTracker<T> {
    public enum State {
        ACTIVE,
        COMPLETED,
        LAUNCH_ERROR,
        TIMED_OUT_RETIRED
    }

    public enum CallbackDisposition {
        ACCEPTED,
        IGNORED_UNKNOWN_REQUEST_CODE,
        IGNORED_RETIRED,
        IGNORED_ALREADY_SETTLED,
        IGNORED_ATTEMPT_ID_MISMATCH
    }

    public static final class Attempt<T> {
        public final int requestCode;
        public final String attemptId;
        public final String label;
        public final CountDownLatch done = new CountDownLatch(1);

        private State state = State.ACTIVE;
        private int resultCode = 0;
        private T resultData = null;
        private Throwable launchError = null;
        private int parcelBytes = -1;

        private Attempt(int requestCode, String attemptId, String label) {
            this.requestCode = requestCode;
            this.attemptId = attemptId;
            this.label = label;
        }

        public State getState() {
            return state;
        }

        public int getResultCode() {
            return resultCode;
        }

        public T getResultData() {
            return resultData;
        }

        public Throwable getLaunchError() {
            return launchError;
        }

        public int getParcelBytes() {
            return parcelBytes;
        }
    }

    private final Map<Integer, Attempt<T>> attemptsByRequestCode = new HashMap<Integer, Attempt<T>>();
    private final List<String> ignoredCallbackEvents = new ArrayList<String>();
    private int nextRequestCode;
    private int retiredCount = 0;

    public Limit1AAttemptTracker() {
        this(2000);
    }

    public Limit1AAttemptTracker(int firstRequestCode) {
        if (firstRequestCode < 1 || firstRequestCode > 60000) {
            throw new IllegalArgumentException("Invalid firstRequestCode: " + firstRequestCode);
        }
        this.nextRequestCode = firstRequestCode;
    }

    public synchronized Attempt<T> beginAttempt(String prefix, String label) {
        int req = nextRequestCode++;
        if (req > 65535) {
            throw new IllegalStateException("Request code space exhausted at " + req);
        }
        String safePrefix = (prefix == null || prefix.isEmpty()) ? "attempt" : prefix;
        String id = safePrefix + "-" + req;
        Attempt<T> attempt = new Attempt<T>(req, id, label == null ? "" : label);
        attemptsByRequestCode.put(req, attempt);
        return attempt;
    }

    public synchronized void recordParcelBytes(Attempt<T> attempt, int bytes) {
        if (attempt != null) {
            attempt.parcelBytes = bytes;
        }
    }

    public synchronized void onLaunchError(Attempt<T> attempt, Throwable error) {
        if (attempt == null) return;
        if (attempt.state == State.ACTIVE) {
            attempt.launchError = error;
            attempt.state = State.LAUNCH_ERROR;
            attempt.done.countDown();
        }
    }

    /**
     * Atomically retires an active attempt after its wait timeout elapses.
     * Returns true if this call retired the attempt; returns false if the attempt
     * had already completed or failed before retirement.
     */
    public synchronized boolean retireIfActive(Attempt<T> attempt) {
        if (attempt == null) return false;
        if (attempt.state == State.ACTIVE) {
            attempt.state = State.TIMED_OUT_RETIRED;
            retiredCount++;
            return true;
        }
        return false;
    }

    public synchronized CallbackDisposition deliverResult(int requestCode, int resultCode,
            T data, String echoedAttemptId) {
        Attempt<T> target = attemptsByRequestCode.get(requestCode);
        if (target == null) {
            ignoredCallbackEvents.add(
                "late_callback_ignored reason=UNKNOWN_REQUEST_CODE requestCode=" + requestCode +
                " resultCode=" + resultCode + " echoedAttemptId=" + echoedAttemptId +
                " hasData=" + (data != null));
            return CallbackDisposition.IGNORED_UNKNOWN_REQUEST_CODE;
        }
        if (target.state == State.TIMED_OUT_RETIRED) {
            ignoredCallbackEvents.add(
                "late_callback_ignored reason=LATE_CALLBACK_RETIRED_ATTEMPT requestCode=" + requestCode +
                " expectedAttemptId=" + target.attemptId + " label=" + target.label +
                " echoedAttemptId=" + echoedAttemptId + " resultCode=" + resultCode +
                " hasData=" + (data != null));
            return CallbackDisposition.IGNORED_RETIRED;
        }
        if (target.state != State.ACTIVE) {
            ignoredCallbackEvents.add(
                "late_callback_ignored reason=DUPLICATE_CALLBACK_SETTLED_ATTEMPT requestCode=" + requestCode +
                " expectedAttemptId=" + target.attemptId + " state=" + target.state +
                " echoedAttemptId=" + echoedAttemptId + " resultCode=" + resultCode +
                " hasData=" + (data != null));
            return CallbackDisposition.IGNORED_ALREADY_SETTLED;
        }
        if (data != null && (echoedAttemptId == null || !target.attemptId.equals(echoedAttemptId))) {
            ignoredCallbackEvents.add(
                "late_callback_ignored reason=ATTEMPT_ID_MISMATCH requestCode=" + requestCode +
                " expectedAttemptId=" + target.attemptId + " label=" + target.label +
                " echoedAttemptId=" + echoedAttemptId + " resultCode=" + resultCode +
                " hasData=true");
            return CallbackDisposition.IGNORED_ATTEMPT_ID_MISMATCH;
        }
        target.resultCode = resultCode;
        target.resultData = data;
        target.state = State.COMPLETED;
        target.done.countDown();
        return CallbackDisposition.ACCEPTED;
    }

    public synchronized int getRetiredCount() {
        return retiredCount;
    }

    public synchronized List<String> getIgnoredCallbackEvents() {
        return new ArrayList<String>(ignoredCallbackEvents);
    }

    public synchronized String getLatestIgnoredCallbackEvent() {
        if (ignoredCallbackEvents.isEmpty()) return null;
        return ignoredCallbackEvents.get(ignoredCallbackEvents.size() - 1);
    }
}
