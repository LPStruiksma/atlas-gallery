# WHOLE-1 — bounded same-session attire/body evidence

**Decision (updated 2026-12-13, [#735](https://github.com/LPStruiksma/atlas-gallery/issues/735)): bundled-model on-device aggregate measurement (`AttireEvidenceSource` merged dormant).** The earlier separate person re-ID checkpoint + curated same-event cohort route remains **NO-GO** (kept below and in `WHOLE_PERSON_L1_ADMISSION_OPTIONS.md` as the record of that route). Neither a new checkpoint nor an external cohort is needed:

- **Models are already bundled in the APK (Apache-2.0):** MediaPipe person detector + BlazePose (`app/src/main/assets/models/blazepose/SOURCE.md`) and the SigLIP 2 B/16 224 int8 image embedder (`app/src/main/assets/models/siglip2/SOURCE.md`). Nothing is downloaded.
- **Ground truth already exists on the owner's phone:** confirmed People names (`people_confirmed`, excluding auto-added `people_matched` faces) supply same-person and different-person same-session pairs locally.
- **Aggregate-only measurement:** Export diagnostics (`AtlasDiagnosticsCapture.kt`) runs the opt-in measurement locally and appends one `whole1:` aggregate line — never names, People IDs, face UIDs, filenames, paths, crops or vectors.

## Bundled-model attire package and `whole1:` measurement

Package `nl.atlas.gallery.featurepeople.attire` implements:

1. **Session gate (`AttireSessionGate`):** two faces qualify only when both capture times are known (real capture provenance `TAKEN` / `FILENAME_TIMESTAMP`, never filesystem fallback), on the same local calendar day, at most 3 hours apart, and from different photos (same photo/frame is always a veto).
2. **Torso crops (`TorsoCropGeometry`):**
   - **Crop (a) (`GEOMETRIC_A`):** geometric box below the face box (width `2.2×` face width, `0.15×` face height below chin, height `2.2×` face height), clamped to the image.
   - **Crop (b) (`BLAZEPOSE_LANDMARKS_B` / `PERSON_BOX_UPPER_B`):** the MediaPipe person box containing the face, refined to the upper body via BlazePose shoulder/hip landmarks (`11, 12, 23, 24`) when found, falling back to the upper-body slice of that containing person box when landmarks are unavailable.
3. **Three signals (`AttireSignals`, `AttirePhotoEvaluator`):**
   - **S1:** model-free HSV colour + CS-LBP/edge texture histogram Bhattacharyya similarity on crop (a).
   - **S2:** SigLIP 2 embedding cosine on crop (a).
   - **S3:** SigLIP 2 embedding cosine on crop (b).
4. **Dormant `AttireEvidenceSource : EvidenceSource`:** returns `EvidenceReading(ATTIRE, support)` (or `veto = true` on same-photo/frame) for face-proposed `GroupPair`s only. Merged **dormant** (not wired into `SamePersonQueueScreen` or `PeopleDiscoveryHost`).

### Reading the `whole1:` line

Export diagnostics samples at most 3,000 same-session pairs of **confirmed** faces (`people_confirmed` only, 5-minute time budget) and appends:

```text
whole1: v=1 pos=<n> neg=<n> hard_pos=<n> | S1 auc=<0..1|na> S2 auc=<0..1|na> S3 auc=<0..1|na> | at neg-1%: S1 rescued=<k>/<hard_pos> S2 rescued=<k>/<hard_pos> S3 rescued=<k>/<hard_pos> | crop_b_found=<found>/<total> | ms p50/p95 S1 <p50>/<p95> S2 <p50>/<p95> S3 <p50>/<p95> | stop=<exact reason>
```

- `pos`: same confirmed person, different photos, same session.
- `neg`: different confirmed people, different photos, same session (co-occurring people — the hard-negative case).
- `hard_pos`: subset of `pos` whose `FaceMetric.SFACE` crowd-corrected face cosine is below the current question floor (`SamePersonHypothesis.MEAN_PAIR_FLOOR = 0.30`).
- `auc`: exact ROC AUC (Mann-Whitney U, 0.5 tie credit) over scored `pos` vs `neg` pairs for each signal.
- `at neg-1%: ... rescued=<k>/<hard_pos>`: count of `hard_pos` pairs whose attire score strictly beats the 99th percentile of negative pairs for that signal (missing `crop_b` on a hard positive counts as not rescued).
- `crop_b_found=<found>/<total>`: unique faces where crop (b) succeeded out of evaluated faces.
- `ms p50/p95`: per-crop median and 95th-percentile runtime in milliseconds for S1, S2 and S3.
- `stop=<exact reason>`: `ok` (only when zero decode/evaluation failures occurred), `time_budget_300s` (including `time_budget_300s:sampling_budget_exceeded(...)` if the shared 5-minute deadline expires during DB read or sampling), `no_photo_access`, `people_not_opted_in`, `no_face_db`, `no_confirmed_faces`, `no_qualifying_pairs`, `grant_changed`, `partial_decode_failures(...)` (reported alongside surviving aggregate results whenever any sampled photo fails to decode or evaluate), or the exact model/DB/decode exception reason (never a generic label). Full failure records (every failure's exception class, untruncated UTF-8 message, stack trace, and state, omitting only embedded private paths/URIs) are written to `files/diagnostics/whole1-last-failure.txt` and logged under `ATLAS_WHOLE1`, with `[full=files/diagnostics/whole1-last-failure.txt]` (and `[truncated <N>c; full=...]` when shortened) printed on the `whole1:` line.

### Go/no-go rule (applied to the owner's `whole1:` line)

Wire the best signal into `SamePersonHypotheses` question ranking (follow-up unit **WHOLE-2**) **only if**, on the owner's real-library `whole1:` line:

- **AUC ≥ 0.80** for that signal,
- **rescued ≥ 15%** of `hard_pos` at the `neg-1%` point, and
- **p95 ≤ 150 ms** per crop.

Otherwise record **NO-GO** with the measured numbers and keep `AttireEvidenceSource` dormant.

## Product boundary

Whole-person evidence may only rerank or veto a `Same person?` question already
proposed by the face layer. It cannot originate a pair, assign a People ID,
confirm a hypothesis, or merge identities. Positive use is limited to captures
on the same calendar day, no more than three hours apart, in the same declared
event and camera cohort. Missing/ambiguous timestamps, different events or
cameras, known outfit changes, uniforms, co-occurrence and failed detections
abstain. Repeated same-frame detections are a veto, not positive evidence.

This follows the existing `EvidenceSource` contract: a future scanner could
return a versioned `EvidenceReading(ATTIRE|BODY, support)` only while evaluating
an existing face-proposed `GroupPair`. Deletion or consent withdrawal must
delete cached vectors; model/preprocessing version changes must invalidate them.
Content boundaries must be checked before crop decoding, and timestamps must
retain provenance rather than silently falling back to file time. No score may
bypass human confirmation. False confidence is expected for uniforms, family
wardrobes and repeated clothing.

## Earlier separate re-ID checkpoint admission audit (kept NO-GO)

The table separates repository code, released weights and training/evaluation
data rights. A repository licence does not license a checkpoint or its data.

| Candidate | Pinned public source and published contract | Code / weights / data | Conversion and ORT 1.23.2 CPU | Admission |
| --- | --- | --- | --- | --- |
| Torchreid OSNet x0.25 MSMT17 | `kaiyangzhou/osnet` release repository revision `01af85e82a9db4f3a4f6ed3a72ed9150bd416d04`; recorded checkpoint SHA-256 `cf55163d78fc44c62c82f85ab62d39f10438679b5abe8c698ae08cfa84aa6e18`; RGB 256×128, ImageNet mean/std, 256-D embedding | Code: MIT. Weight grant: not independently established. MSMT17 rights/consent for this gallery purpose: not established. The exact bytes may be staged privately only after approval; never deserialize an unverified `.pth`. | Trusted conversion must occur in an isolated, pinned toolchain after byte and rights approval, export a static `1×3×256×128` float ONNX graph, and compare reference embeddings. No approved conversion or ORT 1.23.2 run exists. | **NOT ADMITTED** |
| Intel `person-reidentification-retail-0287` | `openvinotoolkit/open_model_zoo@af810de42bcf460a18610481f639dcdc86249e69`; manifest blob `66bd141ab025c72eac575c0491a32a83b546e60f`; advertised BGR/NCHW `1×3×256×128`, 256-D output. The manifest records a 3,571,437-byte ONNX artifact named `person-reidentification-retail-0267.onnx` with SHA-384 `c650c97722d597efd65fe041d67e17658d776c45d56736b817264ec544d8a9b5a5e8cdc1a0920cc2aada61151c1a9191`. | Repository/model manifest: Apache-2.0. Independent checkpoint-training dataset, consent and downstream gallery-purpose review: unresolved. Stage only from the manifest route after legal approval and verify SHA-384 before locally deriving the required SHA-256. | An ONNX route is published, but the filename mismatch requires graph identity/tensor inspection. Actual ORT 1.23.2 CPU load, numerical parity and timing: **NOT MEASURED**. | **NOT ADMITTED** |
| FastReID BoT(R50), Market-1501 | `JDAI-CV/fast-reid@c9bc3ceb2f7a6438b62fb515ea3df6d1e999e95d`; official model-zoo/config source objects are pinned in `FASTREID_SOURCE_ADMISSION.md`; published input 256×128. Release asset `market_bot_R50.pth` has no independently authenticated immutable digest in the audit. | Code: Apache-2.0. Weight licence, ImageNet initialization terms, Market-1501 data rights/consent and redistribution: unresolved. | No trusted checkpoint, safe conversion, static tensor/output contract, parity result or ORT 1.23.2 CPU measurement. R50 is retained only as a research ceiling. | **NOT ADMITTED** |

No tool in this change downloads a checkpoint. The optional audit accepts only
a user-staged, regular, non-linked file of at most 128 MiB, checks an exact
caller-provided SHA-256 and a separate local approval text containing both the
digest and `APPROVED FOR LOCAL EVALUATION`, requires exactly ONNX Runtime
1.23.2 with the CPU provider, then inspects a single float NCHW input/output.
Timing is opt-in and uses an all-zero synthetic tensor; it is not accuracy or
media preprocessing evidence.

## Private same-event evaluation manifest

The JSON manifest stays outside the repository. It must be assembled from
consented or specifically licensed material and human-verified labels; a face
model prediction is not ground truth. Use opaque pair/queue/event/camera tokens only:
no names, People IDs, file names, media paths, images or embeddings. Maintain a
separate private provenance ledger covering consent, retention and deletion.

Freeze thresholds on validation events, then evaluate once on disjoint test
events. The private curator must attest that persons, events and cameras do not
cross those splits. Include different-person similar-clothing pairs (especially
co-occurring people and uniforms), rear/small/occluded true pairs, outfit
changes, failed person detections and explicit abstentions. Camera mismatch is
excluded in WHOLE-1 rather than interpreted as appearance evidence.

Minimal evaluation document (`pairs` may contain more records with the same
fields):

```json
{
  "schema": "atlas-whole-person-l1-eval-v2",
  "rights": "consented",
  "human_verified": true,
  "pairs": [{
    "pair_id": "opaque-001", "queue_id": "queue-a",
    "label": "match", "visibility": "rear", "face_proposed": true,
    "face_score": 0.61, "score": 0.81, "captured_a": "2026-01-02T10:00:00Z",
    "captured_b": "2026-01-02T12:00:00Z", "event_a": "event-a",
    "event_b": "event-a", "camera_a": "camera-a", "camera_b": "camera-a",
    "same_frame": false, "shared_uniform": false,
    "outfit_change": false, "detection_ok": true
  }]
}
```

Run with a threshold already frozen on the disjoint validation split:

```sh
python tools/identity_fusion/attire/evaluate_whole1.py \
  --manifest /authorized/private/test-manifest.json --threshold 0.73 --budget 10
```

The aggregate-only evaluator compares **two top-K rankings of exactly the same
face-proposed pairs** in each opaque `queue_id` and event/camera cohort. Freeze
`--threshold` and `--budget` on disjoint validation events before the test.
The baseline sorts `face_score` descending; the augmented ranking sorts
`(face_score + score)/2` when attire `score >= threshold`, otherwise the
unchanged `face_score`. Both use `pair_id` as a deterministic tie-break and the
same maximum question budget per queue. `score` is an already-computed attire
similarity, not a model run. A pair without `face_proposed` must have null
`face_score`; it cannot enter either ranking, even with high attire similarity.
`visibility` is `clear`, `rear`, `small` or `occluded`, for denominator-explicit
stratified recall. Curators must keep competing pair hypotheses in the same
queue; otherwise a top-K comparison is not representative of the real workflow.

The report distinguishes face-proposal coverage, face-only budgeted recall,
attire-reranked budgeted recall, true-pair rank improvement/worsening, wrong-
person question rate (`wrong selected questions / face-proposed eligible
nonmatches`), question precision, Wilson intervals and stratified recall. Its
counts are disjoint: `input = eligible_match + eligible_nonmatch + abstained`;
`cohort_match` includes no-face proposals in the recall denominator. Safety-
ineligible rows are excluded from that denominator. Ranking uplift is possible
only within existing face-proposed pairs, not as new identity pairs.
`actual_identity_false_merges` is zero by evaluator policy, **not** an observed
model error rate. Synthetic fixture metrics do not establish real-world quality;
licence, label, split and provenance attestations remain unverified by the tool.

Optional local graph admission (the rights file is private and is not committed):

```sh
python tools/identity_fusion/attire/audit_ort_admission.py \
  --model /authorized/staging/model.onnx --sha256 "$SHA256" \
  --rights-file /authorized/staging/approval.txt --runs 100
```

## Results and decision gates

| Evidence | Result |
| --- | --- |
| Licensed same-event evaluation cohort and split sizes | **NOT MEASURED** |
| Face-only recall; augmented rear/small/occluded question recall | **NOT MEASURED** |
| Wrong-person question rate, precision and uncertainty | **NOT MEASURED** |
| Candidate ranking lift | **NOT MEASURED** |
| Model size and host/phone CPU crop p50/p95 | **NOT MEASURED** |
| Preprocessing wall time and phone thermal/memory behavior | **NOT MEASURED** |

Remain **NO-GO** until one exact model has separately approved weights and data
rights, a safe reproducible ONNX conversion (or publisher ONNX) with numerical
parity, successful 1.23.2 CPU admission, and disjoint-event private evaluation.
A later **CONDITIONAL** app unit may implement only the question-scoped evidence
adapter after thresholds and vetoes are frozen. Any scanner/cache integration,
UI explanation and deletion/invalidation behavior should be separate reviewed
units. Automatic merging remains out of scope.

## Reproducibility

```sh
python tools/identity_fusion/attire/test_whole1.py
python -m unittest discover -s tools/identity_fusion/attire -p 'test_*.py'
python -m unittest discover -s tools/identity_fusion -p 'test_*.py'
```

The `__init__.py` package marker enables the existing V5 synthetic-evidence
GitHub Actions test discovery to include these tests on the exact PR head.
These commands require only Python's standard library. Actual graph admission
additionally requires locally installed `numpy` and exactly
`onnxruntime==1.23.2`; absent approved model/rights inputs, it is intentionally
not run and real inference remains **NOT MEASURED**.
