# BENCH-RUN-1 — synthetic emulator benchmark

Tracking: [#1241](https://github.com/LPStruiksma/atlas-gallery/issues/1241) and [performance goal #119](https://github.com/LPStruiksma/atlas-gallery/issues/119).

**Implementation status:** report model, fixed artifact transport, partial instrumented runner bindings and a discovered AndroidJUnitRunner entry point are present. Exact-head Android compilation and emulator execution remain unverified; host A1 join and repeatability proof are still outstanding. Nothing in this document is a measured baseline.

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
from the 2,000-item suite.

Catalog-unavailable actions are explicit with CATALOG_UNAVAILABLE. Only additional
counters may use COUNTER_NOT_INSTRUMENTED. A missing catalog-ready row, incomplete
repetition count or invalid sample cannot produce a complete report. The report
accepts no free-form labels or media identifiers; this restriction applies to the
synthetic measurement schema, not failure diagnostics. Keep raw errors in existing
job logs and the full diagnostic record.

Extra metrics cover thumbnail decodes (no change and one insert), People publication
milliseconds and staged row counts, frame timings and percentage over budget at
four and seven columns, person-scroll frames, and body/viewer recompositions.
Frame percent rows represent per-repetition skipped-vsync percentage (interval greater than 1.5 active refresh periods, matching PERF-A2A rather than render-duration timing).
Uninstrumented counters remain explicit, never a manufactured zero.

## Transport and pending A1 host integration

The existing collector recognizes only the two fixed names in the shell-owned
evidence directory and copies them into the existing per-shard artifact. A half
pair, malformed JSON, empty text or failed copy fails collection. A shard without
either file remains valid for unrelated jobs. The PNG-only aggregate is unchanged.

The discovered `BenchmarkInstrumentedSuiteTest` is guarded by the instrumentation runner's `shardIndex=0` argument and writes no report. It connects the same owned fixture and isolated People rules before `MainActivity`, waits for the authoritative grant-scoped publication, seeds the named person from exact owned photo IDs, and invokes every non-A1 `CONTRACT_READY` binding for five repetitions with caller resets plus five seven-column captures. It logs partial rows only. Confirm in emulator CI that the runner assigns and executes this class on shard 0; a non-zero shard skips it. The pending host integration must make shard 0 the only owner of the canonical pair,
require it on that shard, and verify that the other shards do not produce it. Invoke
the synthetic runner once in the existing emulator gate (not once per shard).
Use the actual validated A1 samples from the existing force-stop/completed-frame
lane; do not time Activity recreation or infer latency from am start. Preserve all
existing witness checks, distinct PIDs, failures and cleanup. The report model alone
cannot certify A1 provenance or actual runner implementation coverage. The pure runner coverage validator rejects missing, stale and duplicate bindings, with JVM negative tests. A JVM source regression compares actual Android map registration keys against the catalog in both directions. Runtime coverage must also be checked before measuring.

## Partial runner checkpoint

The draft has an emulator-only fixture rule (1,999 synthetic PNGs and one generated red/blue H.264 clip, version 1)
and actual Compose control bindings for A2/A3/A4/A7/A9/A10/A11/A12/A14/A15/A16/A20/A22.
The benchmark-specific fixture rule now captures the exact returned insert IDs on the primary external volume; its publication helper waits for a non-cache, non-busy inventory with both grants and every owned ID, then validates the full fixture contract. Use the same rule instance outside the activity rule; IDs are available only during its evaluation. The runner selects adjacent photos from the full NEWEST-sorted publication, not a filtered list that could conceal an intervening video or foreign row; it checks exact photo/video names and paths and rejects ambiguous numeric IDs. The caller must restore NEWEST order, unhidden fixtures and the correct start state before each repetition.
The measured interval includes the action and its UI completion/idle, not fixture
insertion or the next repetition's setup. The runner uses the catalog's pre-
and postcondition contract and discards failed samples. No report is emitted.

A9/A10/A11 require a caller-owned named synthetic person with more than 30 known fixture media IDs; visible person/search results are checked against that set. A benchmark-specific People rule now installs an isolated host/database inside the emulator-only fixture rule, stages the actual grant publication, seeds one confirmed synthetic face per owned PNG (no video or unrelated row), pauses scanning and checks the named home entry and exact grant-resolved URI membership. It must wrap the Activity rule; seed it off-main after the authoritative publication and use the returned NamedPerson. The rule and video fixture preserve primary failures with cleanup failures suppressed. None of these paths has been run yet. A2 at four columns and A10 person scroll now capture real-uptime injected gestures and Choreographer intervals, with pooled raw interval and per-run percentage rows. The caller must enforce matching fixture membership, stable starting layouts and five repetitions. These bindings have not run yet.

A14 checks playback progress and actual blue display pixels (the interval includes the deliberate two-second playback). The seven-column capture verifies density and synthetic tile advancement; both need caller reset and runtime validation.

The non-A1 orchestrator checks runtime registry coverage, resets before every action through a caller-supplied callback, and invokes the seven-column capture once per repetition. Extra rows require all three measured frame series and explicitly mark the six remaining counters unavailable. JVM regressions cover adjacency, foreign intervening rows, missing/ambiguous ownership and missing/duplicate/wrong-count frame rows. No canonical output is written. Still required: exact-head Android compilation, execution of the discovered suite on shard 0, validation of fixture cleanup and every action reset on the emulator, actual runner coverage/People/video/scroll behavior, the existing process-cold A1 join and exclusive canonical artifact ownership.
Do not invoke or publish the partial suite as a completed run.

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
