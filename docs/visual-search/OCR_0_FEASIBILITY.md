# OCR-0: offline English/Dutch text-in-photo feasibility

Unit [#575](https://github.com/LPStruiksma/atlas-gallery/issues/575), Vision D [#101](https://github.com/LPStruiksma/atlas-gallery/issues/101), scene search [#94](https://github.com/LPStruiksma/atlas-gallery/issues/94), and search [#175](https://github.com/LPStruiksma/atlas-gallery/issues/175). Evidence captured 2026-11-20 (OCR-0M) and 2026-11-21 (OCR-0A measurements). This study did not access owner photos, credentials, or `eval/held-out/**`.

## Outcome: NO-GO for packaging ([OCR-0B evidence](#ocr-0b-measured-2026-12-22))

### OCR-0A measured, 2026-11-21

Both candidates ran **real offline ONNX inference** (detector + recognizer, CPU, 1 thread) over a deterministic 240-image EN/NL synthetic corpus ([#873](https://github.com/LPStruiksma/atlas-gallery/issues/873)). On that corpus both read clean printed text well and neither skipped a text image. The corpus is synthetic and clean-ish, so these numbers are an **upper bound for printed text, not real-photo accuracy**; real-photo accuracy and S24+ cost stay **NOT MEASURED**. Int8 size and prefilter recall were measured [later](#ocr-0b-measured-2026-12-22). Do not ship either candidate: no weight or dictionary clears the rights gate below, and a corpus of real photographs the project may redistribute does not exist.

Proceed to OCR-0B (quantization, stage latency, prefilter) only as a non-production benchmark. A GO still needs: acceptable accuracy on non-synthetic, rights-cleared images; no-text false positives acceptable (docTR 12/60 here); a written redistribution decision for every shipped file; and practical charging-only cost.

## Candidates and three-part licence gate

Every artifact is pinned to an immutable Hugging Face revision with SHA-256 and byte size in `tools/ocr_bench/fetch_models.py` and `docs/visual-search/results/ocr0a/run_manifest.json`. GitHub was unreachable from the benchmark host (HTTP 400/403), so **code licences are taken from the pinned PyPI wheels' own metadata**, not from a GitHub LICENSE file at a commit.

| Part | PP-OCR mobile (PaddlePaddle) | docTR via OnnxTR (Mindee weights, ONNX conversion by a third party) |
|---|---|---|
| Inference code | `rapidocr-onnxruntime==1.2.3` (wheel sha256 `c707d3a6…7819`) declares Apache-2.0; used only for DB post-processing and CTC decoding glue. Runtime `onnxruntime` 1.32.0: MIT | `onnxtr==0.9.0` (wheel sha256 `bb8a47af…a05`) declares Apache-2.0 |
| Detector weights | `PaddlePaddle/PP-OCRv5_mobile_det_onnx` @ `e6f4fa85…` `inference.onnx` 4,826,518 B, sha256 `a4319856…e61d`; model card metadata `license: apache-2.0` | `Felix92/onnxtr-db-mobilenet-v3-large` @ `21338515…` `model.onnx` 16,076,965 B, sha256 `4987e7bd…4c64`; card `license: apache-2.0` |
| Recognizer weights | `PaddlePaddle/latin_PP-OCRv5_mobile_rec_onnx` @ `89d3a50e…` `inference.onnx` 8,042,023 B, sha256 `78881130…1498`; card `license: apache-2.0` | `Felix92/onnxtr-crnn-mobilenet-v3-small` @ `96dcb282…` `model.onnx` 8,331,378 B, sha256 `bded4d49…3b33`; card `license: apache-2.0` |
| Dictionary / vocabulary | 836 Latin characters inside the recognizer's `inference.yml` (sha256 `0bbe9845…5c84`, same card and licence field). Includes Dutch diacritics (é ë ï ö ü ç) | `vocab` in `config.json` (sha256 `5d23566e…1747`): ASCII, `°£€¥¢฿` and French accents (àâéèêëîïôùûüç). **No ö, ä or ß** |
| Attribution | Apache-2.0 NOTICE text not shipped inside the ONNX files; attribution to PaddlePaddle/PaddleOCR needed | Attribution to Mindee docTR and the OnnxTR author needed |
| Redistribution conclusion | **NOT CLEARED.** The only grant is a card metadata field; the cards state no training-data provenance or per-artifact LICENSE file | **NOT CLEARED**, same reason, plus the ONNX files are a third party's conversion of Mindee weights |

“Apache-2.0 on a model card” is evidence, not clearance. Unknown permission is NOT CLEARED, so nothing is packaged (OCR-1 stays held). Clearing needs an owner/legal reading of the upstream training-data terms or a first-party Apache-2.0 LICENSE and NOTICE shipped with the weights.

## Corpus (rights provenance)

`tools/ocr_bench/gen_corpus.py` (recipe `ocr0a-synthetic-v1`, seed 873) renders original text written for this project with DejaVu Sans and Liberation fonts (system fonts, rendering their glyphs into generated images is permitted by those licences) using Pillow. No third-party pixels, owner media or `eval/held-out/**`. Images are not committed; the manifest with ground truth, split and per-image PNG hashes is `docs/visual-search/results/ocr0a/corpus_manifest.jsonl` (hashes depend on the Pillow build and fonts, the text/strata/split do not).

| Stratum | Images | Notes |
|---|---:|---|
| EN × screenshot / receipt / sign | 30 each | 10 dev, 20 test per cell; every fifth image low contrast (foreground pulled to ~38% of its distance from the background) |
| NL × screenshot / receipt / sign | 30 each | Dutch pool deliberately holds ë é ï ö ç, “ij”, comma decimals |
| No-text negatives | 60 | gradients, shapes, stripes, grids, noise and text-like line texture (hard negatives), 20 dev / 40 test |
| Total | 240 | 180 text-positive; handwriting (non-gating stretch) not generated |

## Results

Host: Intel Xeon @ 2.30 GHz, 4 logical CPUs, 15 GiB, Linux 6.18, Python 3.13, ONNX Runtime 1.32.0 `CPUExecutionProvider`, intra-op threads 1, 5 discarded warm-up images, one timed pass per image, images 460–900 px wide by 230–960 px high (PP-OCR detector limit side 960; docTR detector resizes to 1024×1024). Detection is forced on every image, so empty predictions are genuine detector or recognizer-score-filter outcomes: **there is no prefilter in this unit, so no unmeasured prefilter skips exist**. Score = pooled over text-positive images (edits and reference lengths summed; negatives never add insertions to CER/WER, they are counted as false text). Full files: `docs/visual-search/results/ocr0a/{ppocr,doctr}_{all,dev,test}.json`.

Locked **test split** (120 text-positive, 40 no-text):

| Candidate | CER | WER | False text on no-text | False skips on text | Median / p95 per image |
|---|---:|---:|---:|---:|---:|
| PP-OCRv5 mobile det + latin rec | 0.21% | 0.91% | 0/40 | 0/120 | 332 / 523 ms (all 240) |
| docTR DBNet MobileNetV3-L + CRNN MobileNetV3-S | 0.38% | 2.16% | 7/40 | 0/120 | 684 / 813 ms (all 240) |

Per language × kind on the test split (CER / WER %):

| Language × kind | PP-OCR | docTR |
|---|---:|---:|
| EN screenshot | 0.00 / 0.00 | 0.00 / 0.00 |
| EN receipt | 0.2 / 1.1 | 0.08 / 0.4 |
| EN sign | 0.00 / 0.00 | 1.4 / 5.1 |
| NL screenshot | 0.00 / 0.00 | 0.5 / 3.3 |
| NL receipt | 0.26 / 1.0 | 0.22 / 1.7 |
| NL sign | 2.0 / 7.3 | 3.5 / 20.0 |

Pooled by language (test): PP-OCR EN 0.11% / 0.67%, NL 0.31% / 1.17%; docTR EN 0.18% / 0.80%, NL 0.58% / 3.65%. Dev split and all-240 files are in the results folder; the same strata ranking holds.

What the errors are (all 33 imperfect docTR rows and 16 imperfect PP-OCR rows were inspected): both models read “Reïntegratie” as “Reintegratie”, so the ï is lost by both even though PP-OCR's dictionary contains it. docTR's recognizer vocabulary has no ö, so “coördinatie” can never be right (“coordinatie”, twice); it also drops or swaps accents elsewhere (“Naieve”, “Belgié”, “Financièle”), and adds stray `-`, `I` or doubled letters in several signs and receipts. PP-OCR's remaining errors are reading-order swaps on two-line Dutch signs (“Uitgang en Koffie gebak”, “Koffie een gebak”) and a stray trailing character on some receipt tokens (“250g g”). docTR's 12/60 false text (20%) comes from the 10 text-like `fine_lines` textures (7 hits) and the 9 `noise` images (5 hits); PP-OCR produced no false text on any negative style. An earlier revision of this unit clipped long sign text (“randdeur … houde”); the generator now shrinks the font until every ground-truth line fits and records `text_px` / `text_limit_px` per row, and the committed results come from the corrected corpus.

Per-stage latency (median, with the number of images in which the stage ran): PP-OCR detector 165.5 ms (240 of 240) and recognizer 162.1 ms (188 of 240; the recognizer does not run when the detector finds no box, and its internal score filter then empties 8 detector hits); docTR detector, including its 1024×1024 resize and post-processing, 656.5 ms (240 of 240) and recognizer 17.4 ms (240 of 240). A stage that did not execute is recorded as `null`, never as 0.

**Limits of this evidence.** Synthetic, clean, single-font-family renders; one seed; one timed pass; no handwriting, no real photographs, no rotated or perspective text beyond ±2.5°. A near-zero CER here says the pipeline is wired correctly and the strata are separable, not that scene-text accuracy on a phone gallery will be as good.

**Still NOT MEASURED:** real-photo accuracy; any S24+ number; handwriting. Int8 sizes, the prefilter and RSS are in [OCR-0B measured](#ocr-0b-measured-2026-12-22).

### Environment metadata

Captured 2026-11-21 UTC and stored with hashes, package versions and commands in `docs/visual-search/results/ocr0a/run_manifest.json`. Reproduce with `tools/ocr_bench/README.md`.

## Prefilter and S24+ projection

A 64×64 grayscale Sobel edge-density prefilter is cheap and passed its recall gate on the synthetic test split, but it skips too little to matter ([numbers](#ocr-0b-measured-2026-12-22)).

### OCR-0B measured, 2026-12-22

**Still NO-GO for packaging. Dynamic int8 is also a dead end for both candidates.** It shrinks the files by 72 to 73%, but on this host PP-OCR takes over twice as long and docTR nearly nine times as long, and the test character error rate goes from 0.21% to 17.1% for PP-OCR and from 0.38% to 0.8% for docTR. If OCR goes further, start from fp32 PP-OCR. The rights table above is unchanged and blocks shipping by itself.

[Aggregate run](../../tools/ocr_bench/run_0b_measured.json), from `tools/ocr_bench/run_0b.sh` on an otherwise idle 4-CPU Xeon at 2.10 GHz, one thread, one timed pass over 240 images after five warm-ups. Corpus and model hashes match OCR-0A, and both fp32 test scores reproduce OCR-0A exactly.

| Component | fp32 bytes | int8 bytes |
|---|---:|---:|
| PP-OCR detector | 4,826,518 | 1,388,053 |
| PP-OCR recognizer | 8,042,023 | 2,170,569 |
| docTR detector | 16,076,965 | 4,335,615 |
| docTR recognizer | 8,331,378 | 2,288,549 |

The PP-OCR recognizer keeps its weights in 330 `Constant` nodes, which `quantize_dynamic` ignores. The harness now lifts them to initializers first.

| Pipeline | Cold total ms | Warm total ms median / p95 | Detector ms median | Recognizer ms median | Peak RSS MiB | Test CER / WER | Text images read as empty |
|---|---:|---:|---:|---:|---:|---:|---:|
| PP-OCR fp32 | 1,619 | 436 / 642 | 192 | 218 | 509 | 0.21% / 0.91% | 0 of 120 |
| PP-OCR int8 | 2,521 | 983 / 1,997 | 359 | 743 | 541 | 17.10% / 29.62% | 6 of 120 |
| docTR fp32 | 1,742 | 872 / 1,168 | 833 | 21 | 1,144 | 0.38% / 2.16% | 0 of 120 |
| docTR int8 | 8,793 | 7,569 / 9,431 | 7,425 | 66 | 1,231 | 0.83% / 4.39% | 0 of 120 |

Cold is one model build plus one image. Dynamic int8 replaces convolutions with integer operators that are slow in this runtime, which would explain the timing; that cause is an inference, not a measurement. An ARM phone may rank them differently. Calibrated static quantization was not tried.

**Prefilter.** Threshold 10.82, chosen on the development split only. On the 160 test images it kept 120 of 120 text images, all 24 low-contrast ones included, so the 99% recall gate passes. It skipped only 8 of 40 images without text, at 4.6 ms per image on average, and read 9.7 MB over all 240 files. Three quarters of this corpus is text, so the skip rate says little about a real gallery.

**Charging-only scan of 150,000 photos**, from measured decode, filter and pipeline time, with the same assumed phone-to-host scale and 25% allowance as below. Hours before / after the allowance:

| Pipeline | 0.5× | 1× | 2× | RAM bound MiB |
|---|---:|---:|---:|---:|
| PP-OCR fp32 | 8.5 / 10.6 | 16.8 / 21.0 | 33.4 / 41.8 | 491 |
| PP-OCR int8 | 21.3 / 26.6 | 42.4 / 53.0 | 84.6 / 105.7 | 522 |
| docTR fp32 | 17.8 / 22.2 | 35.4 / 44.2 | 70.6 / 88.2 | 1,125 |
| docTR int8 | 152.4 / 190.5 | 304.6 / 380.8 | 609.0 / 761.3 | 1,212 |

These are scenarios, not phone measurements.

### OCR-0B retry

The same day's earlier attempt, from a host without network access. Its NOT MEASURED entries are superseded by the section above; its projection is the older estimate without decode or filter time.

**NO-GO for packaging, 2026-12-22.** Both detectors, both recognizers and both vocabularies remain **NOT CLEARED** under the asset table above. No new evidence clears the configs or notices either. The [retry manifest](../../tools/ocr_bench/run_0b.json) records DNS failures for PyPI and Hugging Face, missing Pillow, local checks and pending PR CI. For all four components, int8 conversion, output bytes and hashes, CPU session support and paired inference are **NOT MEASURED**. Unavailability says nothing about operator compatibility. Fresh cold/warm timing, decode, RSS and all filter results are **NOT MEASURED**. Keep the filter disabled.

The [aggregate](../../tools/ocr_bench/baseline_0b.json) uses the SHA-256-verified [OCR-0A logs and environment](results/ocr0a/run_manifest.json). Reproduce with `python3 -m tools.ocr_bench.baseline_0b`. This is a new aggregation of historical warm **fp32** measurements on 160 locked test inputs, one pass after five warmups, CPUExecutionProvider with one intra/inter-op thread. The recorded host manifest says 2.10 GHz, which supersedes the 2.30 GHz prose above.

| Candidate | Detector ms median / p95 | Recognizer ms median / p95 | Original pipeline ms median / p95 | Mean det + rec ms per input |
|---|---:|---:|---:|---:|
| PP-OCR | 166.7 / 391.0 (160) | 166.1 / 372.5 (125) | 331.9 / 507.4 | 183.72 + 138.14 |
| docTR | 657.0 / 764.2 (160) | 17.6 / 57.9 (160) | 684.1 / 813.0 | 666.73 + 34.55 |

Stage percentiles include only executed calls. For throughput, sum executed stage times and divide by all 160 inputs. The original PP-OCR pipeline timer surrounds the path-based engine call while docTR loads pages before its timer. Neither gives a separate decode measurement. The projection therefore uses only detector and recognizer times.

**Charging-only scenario.** Assume one serial worker, the synthetic test mix, all 150,000 photos admitted, no prefilter cost or savings. Active hours = `150000 × mean stage sum in ms × scale / 3600000`. Scale is assumed S24+ time divided by host time. Each cell gives hours before / after an illustrative 25% I/O and thermal allowance.

| Candidate | 0.5× | 1× | 2× |
|---|---:|---:|---:|
| PP-OCR | 6.7 / 8.4 | 13.4 / 16.8 | 26.8 / 33.5 |
| docTR | 14.6 / 18.3 | 29.2 / 36.5 | 58.4 / 73.0 |

Decode, initialization, indexing and charging interruptions are outside this baseline. The allowance cannot establish their cost. No phone performance, thermal behavior or energy was measured. For incremental peak RAM assume host peak RSS increase above pre-build high water plus one extra RGBA input buffer (`4 × width × height`, at most 2,764,800 bytes here). This assumes the same runtime footprint and bounded input dimensions. Full-resolution buffers, concurrency and Android allocator differences could increase it. Without RSS the aggregate leaves peak RAM null.

PP-OCR merits the first research rerun given its lower stage cost and fewer false positives. Before reconsidering packaging, repeat [the benchmark](../../tools/ocr_bench/run_0b.sh), compare int8 accuracy against fp32, verify real-photo performance on licensed data and resolve each asset grant. Revisit charging cost with measured decode and RSS. The filter must independently retain at least 99% of positives.

## Versioned storage, deletion and search integration

Key records by the existing stable media key, never a filesystem path:

```text
OcrText(mediaKey, modelId, modelVersion, schemaVersion, sourceRevision,
        languageHint, normalizedText, scannedAt, status)
OcrWord(mediaKey, modelVersion, ordinal, text, confidence,
        left, top, right, bottom)  # normalized [0,1], source orientation
```

Use a uniqueness fence `(mediaKey, modelVersion)` and transactional replace so partial output is invisible. `normalizedText` is a derived, rebuildable local search field; word boxes permit highlighting/copy without retaining crops. A model/schema change marks older rows stale and incrementally requeues them. Media deletion, permission revocation, hidden/private-boundary changes, volume removal and index reset synchronously delete text and boxes before search can return them. No OCR content enters logs, telemetry, backups by default, or a network service.

For [#175](https://github.com/LPStruiksma/atlas-gallery/issues/175), expose OCR as a separately labelled “Text in photos” field in the existing faceted index and join results by `mediaKey`; phrase/term matching must not masquerade as semantic understanding. For [#94](https://github.com/LPStruiksma/atlas-gallery/issues/94), OCR is bounded evidence for reranking or exact text constraints, not input that silently dominates visual similarity. Index rows must carry model version so explanations and deletion remain auditable.

## Bounded follow-ups

1. **OCR-0A (done, [#873](https://github.com/LPStruiksma/atlas-gallery/issues/873)):** exact pinned artifacts, 240-image synthetic corpus, real ONNX results for both candidates. Open: a real-photo, rights-cleared corpus and the artifact licence decision.
2. **OCR-0B (done, [#874](https://github.com/LPStruiksma/atlas-gallery/issues/874)):** int8 size, host cost, memory and prefilter recall measured. Dynamic int8 rejected.
3. **OCR-1 (only after GO):** package one model/dictionary as a split APK asset and prove offline initialization, notices and size budget. No scanner or UI.
4. **OCR-2 (separate unit):** charging-only, resumable scanner and transactional versioned store with deletion/revocation tests.
5. **OCR-3 / OCR-4 (separate design-gated units):** Search facet integration, then viewer select/copy with word-box overlays and accessibility review.

Handwriting remains a stretch result and cannot rescue poor printed-text performance. Each follow-up may terminate independently without admitting app code in this feasibility unit.

## Historical OCR-0B execution result (2026-11-21): REJECT / NOT MEASURED

The exact-head OCR-0B attempt could not acquire its benchmark-only Python dependencies: the pip
proxy returned `Tunnel connection failed: 403 Forbidden`, followed by `Could not find a version
that satisfies the requirement onnx==1.20.1 (from versions: none)`. Consequently all four separate
PP-OCR/docTR detector/recognizer int8 artifacts (hashes, bytes, graph loading and inference
validation), cold/warm decode/detector/recognizer/total CPU median/p95 and RSS are **NOT MEASURED**.
Scorer runtime was not substituted for inference timing. The live-main agent instructions were also
unavailable from this host (`curl: (22) The requested URL returned error: 403`); the repo-local plan
was followed and the failure is preserved in the OCR-0B run manifest.

The dependency failure also prevented regenerating OCR-0A pixels, so the development-only Sobel
threshold and independent locked-test EN/NL recall, false skips, no-text pass/skip, bytes and latency
are **NOT MEASURED**. The checked-in experiment selects the largest 64x64 grayscale Sobel threshold
meeting 99% recall using development positives only and emits the required test slices when the
pinned environment is available. It never equates an empty OCR prediction with a prefilter skip.

A charging-only 150,000-photo range is **NOT MEASURED** because measured stage costs, admission
fraction and RSS do not exist. When available, the script calculates 0.5x/1x/2x host-to-S24+ stage
scaling and a separate 25% I/O/thermal allowance; these are explicit assumptions, not phone,
energy or no-throttling measurements. Peak RAM is measured runtime RSS delta plus a decoded-image
buffer bound.

**Verdict: REJECT for compute feasibility in this environment, conditional on rerunning the exact
commands where pinned dependencies, models and generated corpus are available.** Packaging remains
an unconditional **NO-GO**: every detector, recognizer and dictionary right is **NOT CLEARED**. No
weights, dictionaries, binaries, generated pixels, owner photos, app or Gradle changes are included.
