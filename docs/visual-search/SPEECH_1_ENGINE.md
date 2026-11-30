# SPEECH-1 engine — implementation checkpoint

Unit: [#1268](https://github.com/LPStruiksma/atlas-gallery/issues/1268), specification rev 2.
Baseline: [SPEECH-0](SPEECH_0_FEASIBILITY.md). This is not yet a completed engine or a device measurement.

## PCM and window contract

The internal synchronous window engine consumes a one-pass sequence of finite 16 kHz mono float PCM chunks; chunk boundaries do not determine speech windows. Empty chunks are permitted. Windows are disjoint, at most 480,000 samples (30 s); the complete final partial window is decoded. One reusable window buffer and one copied decoder input bound PCM working storage independently of input length. Output storage scales with the number of segments.

The caller supplies English or Dutch. Nonempty trimmed decoder outputs are emitted in order with coarse integer millisecond window bounds (inclusive start, exclusive end rounded up to the next millisecond for a partial sample interval). These are not word/speech-token times. A word spanning a window boundary can be lost; a later alignment unit must address precise search jumps. Exact digital-zero windows are omitted without opening a decoder; no VAD or noisy-silence performance is claimed.

The decoder is opened lazily once per non-silent transcription and closed on success or failure. A source, PCM validation, model open, decode or close failure throws; the caller receives no partial list. The native model implementation must close partly opened resources itself when opening fails.

The log-mel implementation uses the SPEECH-0 400-point periodic Hann, 160-sample hop, 30-second right zero pad followed by reflect padding, 201 power bins, 80 mel bands, global log floor/clamp and band-major 80x3000 output. Its tests use synthetic filters and an independent direct DFT; actual artifact mel parity remains pending.

## Decoder implementation checkpoint

`WhisperByteDecoder` reverses the GPT-2 byte alphabet and joins bytes across token boundaries before UTF-8 decoding; special IDs are skipped. `WhisperGreedy` forces the caller's language, transcribe and no-timestamps prompt, applies generation-config suppression, and advances a single token on the cache branch. It chooses the lowest ID on a tie. A repeated four-token cycle or exhaustion of the 200-step budget fails the entire window rather than returning clipped text (SPEECH-0 observed zero repeat stops for small; actual parity must still be measured). Synthetic contract tests cover prompt, cache flag, suppression, UTF-8, EOS and failure cases.

`WhisperOrtDecoder` opens only caller-local graphs and JSON files, shares the encoder result within one window, keeps the first result for cross-attention KV and the latest result for self-attention KV, and closes superseded results and all remaining owned resources. Partial session-open errors close any opened sessions. ORT's process-global environment is not owned. The production adapter is authored against the existing SPEECH-0 merged graph interface; its actual graph shape, zero-sized KV input, JSON/tokenizer behavior, and cleanup have **not** been executed or verified. The model directory requires `tokenizer.json`, `generation_config.json`, `preprocessor_config.json`, and the two quantized graphs under `onnx/`. No model is downloaded by the engine.

## Evidence still required (not waived)

- Verify the authored ORT 1.23.2 adapter, byte-level tokenizer, suppression, forced-language greedy loop, and native cleanup with the actual selected artifact; fix any compile/runtime/parity failures. Explicitly decide and test real silence/no-speech policy; digital zeros alone are not proof for noisy silence. The standalone host harness will need a JVM `org.json` implementation, without modifying app Gradle.
- Read pinned upstream licence texts; original small conversion and tokenizer rights remain unresolved from SPEECH-0. If unverified, reproducibly export from pinned OpenAI small checkpoint with pinned exporter and quantization versions. Pin full revisions and SHA-256 of every graph, tokenizer, mel/config and FLEURS input; no model/audio in the APK or git. Do not treat card metadata as licence clearance.
- Use the exact 60 sample IDs in `tools/speech_bench/results/host_whisper-small.json` (30 per language; 653 EN and 696 NL reference words), same normalizer and greedy mode. Prepare runner-local ephemeral PCM/reference fixtures. Compare real Kotlin and Python on the same artifact; require EN WER <=7.8%, NL <=25.6%, same-artifact difference <=2 absolute points, no missing samples or substitute results.
- Standalone desktop ORT harness must compile these same production files, not a copy. Real inference, missing/corrupt models, repeatability and native resource release evidence; retained aggregate report with hashes, counts, WER, warmed RTF, model size, peak RSS and environment. No report transcripts or audio.
- New read-only path-scoped standard-runner workflow in its own protected commit; normal Android CI unchanged. One candidate PR, independent Review, Lukas-only merge after checks. No early owner request.
- Update the spoken-words row of ATLAS_VISION with actual evidence once proved; no completed capability claim yet. Device timing (#1242 extension or equivalent) precedes indexing/search. No scanner, extraction, index, UI or manifest change here.

Tests were authored but not executed by the connector seat. There is no exact-head real inference, licence or WER result yet.

## Host proof scaffold (not executed)

`tools/speech_bench/prepare_speech1_fixtures.py` reproduces the original seeded selection, checks all 60 IDs and 653/696 normalized reference words against the committed baseline, validates full independently supplied parquet SHA-256 pins (also cross-checking the older prefixes), and writes finite little-endian float32 PCM and references to a fresh directory outside the checkout. Only aggregate provenance is printed. The full parquet pins still need to be established from the pinned upstream artifacts, not computed from an unchecked download and treated as independent evidence.

`tools/speech_bench/jvm` is a standalone Gradle application compiling the four production feature files directly, with desktop ORT 1.23.2 and JVM org.json. The host runner warms each language, checks repeatability, and exercises the window engine with a borrowed warmed decoder; the outer scope owns actual native session closure. The companion `compare_host.py` verifies all five artifact hashes against supplied pins, runs the launcher via a captured hypothesis pipe (never invoke the launcher directly into CI logs), scores both implementations using the existing Python normalizer and the same PCM, and reports aggregate WER, timing, RSS and provenance. It enforces the specified ceilings and no more than two points Kotlin regression against the same artifact Python result. The host CLI/build and comparator have not yet been executed; additional actual missing/corrupt, silence and native cleanup proof is required.

Suggested runner commands after establishing the licensed artifact, full input pins and pinned dependencies (all paths under runner temp except sources):

```sh
python tools/speech_bench/prepare_speech1_fixtures.py --en-parquet "$EN_PQ" --nl-parquet "$NL_PQ" --en-sha256 "$EN_SHA" --nl-sha256 "$NL_SHA" --out "$RUNNER_TEMP/speech-fixtures" > "$RUNNER_TEMP/speech-fixtures-report.json"
gradle -p tools/speech_bench/jvm installDist --no-daemon
python tools/speech_bench/jvm/compare_host.py --model "$MODEL_DIR" --model-pins "$MODEL_PINS" --fixtures "$RUNNER_TEMP/speech-fixtures" --fixture-report "$RUNNER_TEMP/speech-fixtures-report.json" --launcher tools/speech_bench/jvm/build/install/speech1-host/bin/speech1-host --out "$RUNNER_TEMP/speech-proof.json"
```

Pinned conversion licence remains unresolved: the current ONNX community model card identifies the OpenAI source but does not state a licence, and the pinned conversion tree and FLEURS parquet metadata requests were inaccessible through this seat's web reader. The OpenAI small card shows Apache-2.0 metadata, not a pinned licence text. No licence clearance, full input pins, actual export or real inference is claimed. Next: verify pinned upstream licence texts and independent full hashes or complete reproducible export, add actual host failure/silence/cleanup checks, wire the isolated protected proof workflow and run exact-head proof; update vision only with measured evidence. No weakening of acceptance.

## Host smoke checks and unresolved provenance

The host launcher now exercises a missing encoder and a corrupt decoder after opening the valid encoder, using temporary symbolic links to the verified JSON and encoder files. Expected native ORT rejections retain their stack traces; unexpected success or other failure aborts proof. It subsequently opens the real model, tests repeatability as before, verifies empty and digital-zero input through the real factory, closes twice and checks that inference after close is rejected. The metadata reports these checks only after they run. These are authored checks, not executed results, and the close contract is not an independent native leak measurement. Noisy no-speech behavior remains unresolved.

A second provenance lookup found the English FLEURS parquet full SHA-256 `6428a4d04d3aac29e16b45e039bb1470a8bd7aa334cf92f7984c9c520d1f234d` at [a different upstream revision](https://huggingface.co/datasets/google/fleurs/blob/0b98f0538af50329c9b336824d7d697c594b9c26/en_us/test-00000-of-00001.parquet), matching the SPEECH-0 prefix but not independently establishing the selected conversion-revision identity. The pinned conversion and parquet API URLs remain inaccessible to this seat; the small conversion card still gives source attribution without a licence text. The English hash is a lead, not a substituted pin. The Dutch and remaining config/preprocessor full hashes and pinned source licence texts are not established. Do not fetch an unchecked artifact and bless its digest as an independent pin. Route Strategy to resolve source rights or package a reproducible export and execution path; no proof workflow, measured WER, or merge request is claimed.
