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
