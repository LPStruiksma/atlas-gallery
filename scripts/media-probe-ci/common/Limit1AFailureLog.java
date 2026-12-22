package nl.atlas.mediaprobe.common;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Append-only raw diagnostic log for LIMIT-1A (#1290) per-item failures across
 * Copy, Move, and Share. Every failed item and its full stack trace are written
 * verbatim to the raw artifact file and emitted line-by-line to the configured
 * sink; transport-bounded Intent summaries point explicitly to this complete record.
 */
public final class Limit1AFailureLog {
    private static final int MAX_BOUNDED_PREVIEW_CHARS = 1024;
    private static final Object FILE_LOCK = new Object();
    private static final AtomicInteger RECORD_SEQ = new AtomicInteger(0);

    public interface LineSink {
        void emit(String line);
    }

    private final File file;
    private final LineSink sink;
    private volatile String writeError;

    public Limit1AFailureLog(File file, LineSink sink) {
        this.file = file;
        this.sink = sink;
    }

    public String getFilePath() {
        return file == null ? "null" : file.getAbsolutePath();
    }

    public String getWriteError() {
        return writeError;
    }

    public static String stackTraceOf(Throwable error) {
        if (error == null) return null;
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        error.printStackTrace(pw);
        pw.flush();
        return sw.toString();
    }

    public void ensureInitialized(String headerLine) {
        synchronized (FILE_LOCK) {
            if (file == null) {
                recordWriteFailure(new IllegalStateException("Failure log file is null"));
                return;
            }
            if (!file.exists()) {
                appendBlock("# " + headerLine + "\n", false);
            }
        }
    }

    public AttemptRecorder beginAttempt(String attemptId, String operation) {
        return new AttemptRecorder(this, attemptId, operation);
    }

    private int appendRecord(String attemptId, String operation, int itemIndex,
            String uri, String detail, Throwable error) {
        int seq = RECORD_SEQ.incrementAndGet();
        String errorClass = error == null ? "NONE" : error.getClass().getName();
        String errorMessage = error == null ? "NONE" : String.valueOf(error.getMessage());
        String stackTrace = stackTraceOf(error);

        StringBuilder block = new StringBuilder();
        block.append("=== FAILURE_RECORD #").append(seq).append(" ===\n");
        block.append("attemptId=").append(attemptId == null ? "null" : attemptId).append('\n');
        block.append("operation=").append(operation == null ? "null" : operation).append('\n');
        block.append("itemIndex=").append(itemIndex).append('\n');
        block.append("uri=").append(uri == null ? "null" : uri).append('\n');
        block.append("detail=").append(detail == null ? "NONE" : detail).append('\n');
        block.append("errorClass=").append(errorClass).append('\n');
        block.append("errorMessage=").append(errorMessage).append('\n');
        if (stackTrace != null) {
            block.append("stackTrace:\n");
            block.append(stackTrace);
            if (!stackTrace.endsWith("\n")) block.append('\n');
        }
        block.append("=== END_FAILURE_RECORD #").append(seq).append(" ===\n");

        appendBlock(block.toString(), true);
        return seq;
    }

    private void appendBlock(String text, boolean emitToSink) {
        synchronized (FILE_LOCK) {
            if (file == null) {
                recordWriteFailure(new IllegalStateException("Failure log file is null"));
            } else {
                File parent = file.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
                    recordWriteFailure(new IllegalStateException("Failed to create parent dir: " + parent));
                } else {
                    try (OutputStreamWriter writer = new OutputStreamWriter(
                            new FileOutputStream(file, true), StandardCharsets.UTF_8)) {
                        writer.write(text);
                        writer.flush();
                    } catch (Throwable ioe) {
                        recordWriteFailure(ioe);
                    }
                }
            }
            if (emitToSink && sink != null) {
                emitLines(text);
            }
        }
    }

    private void recordWriteFailure(Throwable ioe) {
        String trace = stackTraceOf(ioe);
        if (writeError == null) {
            writeError = trace;
        } else {
            writeError = writeError + "\n--- subsequent write error ---\n" + trace;
        }
        if (sink != null) {
            emitLines("FAILURE_LOG_WRITE_ERROR path=" + getFilePath() + "\n" + trace);
        }
    }

    private void emitLines(String text) {
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            sink.emit(line);
        }
    }

    public static final class AttemptRecorder {
        private final Limit1AFailureLog log;
        private final String attemptId;
        private final String operation;
        private int failureCount = 0;
        private int firstRecordSeq = -1;
        private String firstItemSummary = null;

        private AttemptRecorder(Limit1AFailureLog log, String attemptId, String operation) {
            this.log = log;
            this.attemptId = attemptId;
            this.operation = operation;
        }

        public int recordFailure(int itemIndex, String uri, String detail, Throwable error) {
            int seq = log.appendRecord(attemptId, operation, itemIndex, uri, detail, error);
            failureCount++;
            if (firstItemSummary == null) {
                firstRecordSeq = seq;
                String cls = error == null ? "NONE" : error.getClass().getName();
                String msg = error == null ? "NONE" : String.valueOf(error.getMessage());
                firstItemSummary = "record=#" + seq + " index=" + itemIndex +
                    " uri=" + (uri == null ? "null" : uri) +
                    " errorClass=" + cls +
                    " detail=" + (detail == null ? "NONE" : detail) +
                    " message=" + sanitizeSingleLine(msg);
            }
            return seq;
        }

        public int getFailureCount() {
            return failureCount;
        }

        public int getFirstRecordSeq() {
            return firstRecordSeq;
        }

        public String getFilePath() {
            return log.getFilePath();
        }

        public String getWriteError() {
            return log.getWriteError();
        }

        public String boundedSummary(String artifactName, String logTag) {
            if (failureCount == 0) return null;
            String header = "BOUNDED_SUMMARY showing=1_of_" + failureCount +
                " fullRecordArtifact=" + artifactName +
                " devicePath=" + log.getFilePath() +
                " logTag=" + logTag +
                " attemptId=" + attemptId +
                " operation=" + operation +
                " firstFailure=[";
            String suffix = "]";
            int remaining = MAX_BOUNDED_PREVIEW_CHARS - header.length() - suffix.length();
            String preview = firstItemSummary == null ? "" : firstItemSummary;
            if (remaining < 32) {
                remaining = 32;
            }
            if (preview.length() > remaining) {
                String cutMarker = "...(bounded_copy;full_record_in_" + artifactName + ")";
                int keep = Math.max(0, remaining - cutMarker.length());
                preview = preview.substring(0, keep) + cutMarker;
            }
            return header + preview + suffix;
        }

        private static String sanitizeSingleLine(String value) {
            if (value == null) return "null";
            return value.replace('\r', ' ').replace('\n', ' ');
        }
    }
}
