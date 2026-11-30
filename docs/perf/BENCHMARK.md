# BENCH-RUN-1 — synthetic emulator benchmark

Tracking: [#1241](https://github.com/LPStruiksma/atlas-gallery/issues/1241) and [performance goal #119](https://github.com/LPStruiksma/atlas-gallery/issues/119).

**Implementation status:** report model and fixed artifact transport only; the action runner, host A1 join and repeatability proof are still outstanding. Nothing in this document is a measured baseline.

## Schema 1

The canonical pair is `atlas-benchmark.json` and `atlas-benchmark.txt`.
Both represent the same report. The JSON is authoritative for raw numeric samples and
the text is a deterministic paste table. The header carries the exact full commit,
app version code, catalog version, Android API, suite fixture version/size and repetitions.
Each row has a stable ID, source, unit and run count. Measured rows carry their own
fixture version/size, raw numeric samples and nearest-rank p50/p90/p95. The text
also shows sample count. Multiple frame intervals per repetition can contribute
to a frame row; a run count is not a frame count. A1 is explicitly HOST_A1, not
instrumented activity recreation. Its existing six-image fixture is reported separately
from the 2,000-image suite.

Catalog-unavailable actions are explicit with CATALOG_UNAVAILABLE. Only additional
counters may use COUNTER_NOT_INSTRUMENTED. A missing catalog-ready row, incomplete
repetition count or invalid sample cannot produce a complete report. The report
accepts no free-form labels or media identifiers; this restriction applies to the
synthetic measurement schema, not failure diagnostics. Keep raw errors in existing
job logs and the full diagnostic record.

Extra metrics cover thumbnail decodes (no change and one insert), People publication
milliseconds and staged row counts, frame timings and percentage over budget at
four and seven columns, person-scroll frames, and body/viewer recompositions.
Frame percent rows represent per-repetition percentage over the active refresh budget.
Uninstrumented counters remain explicit, never a manufactured zero.

## Transport and pending runner integration

The existing collector recognizes only the two fixed names in the shell-owned
evidence directory and copies them into the existing per-shard artifact. A half
pair, malformed JSON, empty text or failed copy fails collection. A shard without
either file remains valid for unrelated jobs. The PNG-only aggregate is unchanged.

The pending host integration must make shard 0 the only owner of the canonical pair,
require it on that shard, and verify that the other shards do not produce it. Invoke
the synthetic runner once in the existing emulator gate (not once per shard).
Use the actual validated A1 samples from the existing force-stop/completed-frame
lane; do not time Activity recreation or infer latency from am start. Preserve all
existing witness checks, distinct PIDs, failures and cleanup. The report model alone
cannot certify A1 provenance or actual runner implementation coverage. A bidirectional
JVM runner/catalog sync regression is still required.

## Repeatability proof (not yet run)

Use the existing emulator:run label flow, two **sequential** full exact-head runs.
Record both run and shard artifact links and paste comparable tables on #119.
For initial comparison, propose the following predeclared tolerances: measured
time percentiles differ by at most max(10 ms, 20% of the first run); frame
over-budget percentages by at most 2 percentage points; count metrics by at most
max(1 count, 10% of the first run). Keep fixture, app version, SHA, API and repetitions
identical. Report actual differences for every measured row; mark rows exceeding
tolerance non-repeatable, and unavailable rows not comparable. These thresholds
are proposals until the full suite's proof turn confirms them before any comparison.
No failed test retry counts as a measurement repeat. The optional 20k arm is separate
and may not endanger the default gate.

The shared [baseline](BASELINE.md) remains pending; #119 receives the first real
tables rather than backfilling the phone baseline with emulator results.
