package nl.atlas.gallery.testkit

import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import org.json.JSONObject

/**
 * Synthetic instrumentation diagnostics for #1040. These are sampled process
 * residency/swap/high-water and system pressure, not Java/native heap or live-object
 * measurements. Nothing here changes the benchmark or erase acceptance policy.
 */
internal class MemoryBoundaryObservation private constructor(private val test: String) {
    private val pid = Process.myPid()
    private val started = SystemClock.elapsedRealtime()

    enum class Boundary {
        entry, exit,
        before_source_alloc, after_source_alloc, after_source_encode, after_source_recycle,
        before_mask_alloc, after_mask_alloc, after_mask_encode, after_mask_recycle,
        before_provider, after_provider, before_submit, after_submit, before_await, after_await,
        before_output_decode, after_output_decode, before_verification, after_verification, completion
    }

    fun mark(boundary: Boundary, failure: Throwable? = null) {
        try {
            val record = record(
                pid, test, boundary, SystemClock.elapsedRealtime() - started, failure,
                onReadFailure = { path, error ->
                    reportFailure("Proc read failed for $path at $test ${boundary.name} pid=$pid", error)
                }
            ) { File(it).readLines() }
            Log.i(TAG, "$TAG $record")
        } catch (diagnosticFailure: Throwable) {
            // Diagnostics must not change the result or mask a test's original exception.
            // Keep the diagnostic failure itself visible separately from the v1 records.
            reportFailure("Memory observation failed at $test ${boundary.name} pid=$pid", diagnosticFailure)
        }
    }

    private fun reportFailure(message: String, failure: Throwable) {
        try {
            Log.e(TAG, message, failure)
        } catch (loggingFailure: Throwable) {
            try {
                System.err.println(message)
                failure.printStackTrace(System.err)
                loggingFailure.printStackTrace(System.err)
            } catch (_: Throwable) {
                // Neither logging channel is usable; preserve the original test result.
            }
        }
    }

    companion object {
        private const val TAG = "ATLAS_MEM"
        private const val STATUS = "/proc/self/status"
        private const val MEMINFO = "/proc/meminfo"
        private val statusFields = listOf("VmRSS", "VmSwap", "VmHWM")
        private val meminfoFields = listOf("MemAvailable", "SwapFree")
        private val kb = Regex("""\s*(\d+)\s+kB\s*""")

        fun observe(test: String, body: (MemoryBoundaryObservation) -> Unit) {
            val observation = MemoryBoundaryObservation(test)
            observation.mark(Boundary.entry)
            var failure: Throwable? = null
            try {
                body(observation)
            } catch (original: Throwable) {
                failure = original
                throw original
            } finally {
                observation.mark(Boundary.exit, failure)
            }
        }

        private fun record(
            pid: Int, test: String, boundary: Boundary, elapsedMs: Long,
            failure: Throwable?, onReadFailure: (String, Throwable) -> Unit,
            read: (String) -> List<String>
        ): JSONObject {
            val missing = JSONObject()
            val event = JSONObject()
                .put("v", 1)
                .put("pid", pid)
                .put("test", test)
                .put("boundary", boundary.name)
                .put("outcome", if (failure == null) "ok" else "exception")
                .put("elapsed_ms", elapsedMs)
                .put("missing", missing)
            if (failure != null) {
                event.put("exception", JSONObject()
                    .put("class", failure.javaClass.name)
                    .put("message", failure.message ?: JSONObject.NULL))
            }

            fun absent(field: String, reason: String) {
                event.put("${field}_kB", JSONObject.NULL)
                missing.put("${field}_kB", reason)
            }

            fun metrics(path: String, fields: List<String>) {
                val lines = try {
                    read(path)
                } catch (error: Exception) {
                    // Keep the full throwable in raw logs; the v1 JSON retains its exact
                    // missing-field reason and remains one record per boundary.
                    onReadFailure(path, error)
                    for (field in fields) absent(field, error.toString())
                    return
                }
                for (field in fields) {
                    val matches = lines.filter { it.substringBefore(':') == field }
                    if (matches.isEmpty()) {
                        absent(field, "$path: missing field $field")
                        continue
                    }
                    if (matches.size != 1) {
                        absent(field, "$path: duplicate field $field: ${matches.joinToString("\n")}")
                        continue
                    }
                    val line = matches.single()
                    val value = kb.matchEntire(line.substringAfter(':', ""))?.groupValues?.get(1)?.toLongOrNull()
                    if (value == null) {
                        absent(field, "$path: malformed field $field: $line")
                    } else {
                        event.put("${field}_kB", value)
                    }
                }
            }
            metrics(STATUS, statusFields)
            metrics(MEMINFO, meminfoFields)
            return event
        }

        /**
         * Small synthetic contract regression invoked by the existing model-integrity test:
         * no added scheduled test, proc access, model work, or instrumentation invocation.
         */
        fun assertV1Contract() {
            val test = "synthetic.Class#method"
            val cause = IllegalArgumentException("proc read cause")
            val suppressed = java.io.IOException("proc read cleanup failure")
            val raw = java.io.IOException("denied: \"quoted\"\nsecond line", cause)
                .apply { addSuppressed(suppressed) }
            val original = IllegalStateException("original \"failure\"\nmessage")
            val reported = mutableListOf<Pair<String, Throwable>>()
            val capture: (String, Throwable) -> Unit = { path, error -> reported.add(path to error) }
            val parsed = JSONObject(record(42, test, Boundary.exit, 17L, original, capture) { path ->
                when (path) {
                    STATUS -> listOf("VmRSS: 123 kB", "VmSwap: not-a-number kB", "VmHWM: 456 kB")
                    MEMINFO -> throw raw
                    else -> error("unexpected proc path $path")
                }
            }.toString())
            check(parsed.keys().asSequence().toSet() == setOf(
                "v", "pid", "test", "boundary", "outcome", "elapsed_ms", "VmRSS_kB",
                "VmSwap_kB", "VmHWM_kB", "MemAvailable_kB", "SwapFree_kB", "missing", "exception"
            ))
            check(parsed.get("v") == 1 && parsed.get("pid") == 42 && parsed.getString("test") == test)
            check(parsed.getString("boundary") == "exit" && parsed.getString("outcome") == "exception")
            check(parsed.get("elapsed_ms") is Number && parsed.getLong("elapsed_ms") == 17L)
            check(parsed.get("VmRSS_kB") is Number && parsed.getLong("VmRSS_kB") == 123L)
            check(parsed.get("VmHWM_kB") is Number && parsed.getLong("VmHWM_kB") == 456L)
            val missing = parsed.getJSONObject("missing")
            check(missing.keys().asSequence().toSet() == setOf("VmSwap_kB", "MemAvailable_kB", "SwapFree_kB"))
            for (field in listOf("VmSwap_kB", "MemAvailable_kB", "SwapFree_kB")) check(parsed.isNull(field))
            check(missing.getString("VmSwap_kB") == "$STATUS: malformed field VmSwap: VmSwap: not-a-number kB")
            check(missing.getString("MemAvailable_kB") == raw.toString())
            check(missing.getString("SwapFree_kB") == raw.toString())
            // The raw diagnostic sink gets the very same throwable once per failed read,
            // not a reconstructed exception or a string that discards its trace.
            check(reported.size == 1 && reported.single().first == MEMINFO)
            val reportedError = reported.single().second
            check(reportedError === raw && reportedError.cause === cause)
            check(reportedError.suppressed.single() === suppressed)
            check(reportedError.stackTrace.contentEquals(raw.stackTrace))
            check(parsed.getJSONObject("exception").getString("class") == original.javaClass.name)
            check(parsed.getJSONObject("exception").getString("message") == original.message)

            val ok = JSONObject(record(42, test, Boundary.entry, 0L, null, capture) { path ->
                when (path) {
                    STATUS -> listOf("VmRSS: 0 kB", "VmSwap: 1 kB", "VmSwap: 2 kB")
                    MEMINFO -> listOf("MemAvailable: 999 kB", "SwapFree: 0 kB")
                    else -> error("unexpected proc path $path")
                }
            }.toString())
            check(ok.getString("outcome") == "ok" && !ok.has("exception"))
            check(reported.size == 1)
            check(ok.getLong("VmRSS_kB") == 0L && ok.getLong("SwapFree_kB") == 0L)
            check(ok.getLong("MemAvailable_kB") == 999L)
            check(ok.isNull("VmHWM_kB") && ok.isNull("VmSwap_kB"))
            val okMissing = ok.getJSONObject("missing")
            check(okMissing.keys().asSequence().toSet() == setOf("VmHWM_kB", "VmSwap_kB"))
            check(okMissing.getString("VmHWM_kB") == "$STATUS: missing field VmHWM")
            check(okMissing.getString("VmSwap_kB") == "$STATUS: duplicate field VmSwap: VmSwap: 1 kB\nVmSwap: 2 kB")
            check(Boundary.values().map { it.name } == listOf(
                "entry", "exit", "before_source_alloc", "after_source_alloc", "after_source_encode",
                "after_source_recycle", "before_mask_alloc", "after_mask_alloc", "after_mask_encode",
                "after_mask_recycle", "before_provider", "after_provider", "before_submit", "after_submit",
                "before_await", "after_await", "before_output_decode", "after_output_decode",
                "before_verification", "after_verification", "completion"
            ))
        }
    }
}
