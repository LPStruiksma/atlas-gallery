# SPEECH-1 engine — implementation checkpoint

Unit: [#1268](https://github.com/LPStruiksma/atlas-gallery/issues/1268), specification rev 2.
Baseline: [SPEECH-0](SPEECH_0_FEASIBILITY.md). Provenance and own-export Python benchmark: [SPEECH-1P](SPEECH_1_PROVENANCE.md), merged in #1748. The Kotlin engine now has a host execution proof (below); it is still unwired and has no device measurement.

## PCM and window contract

The internal synchronous window engine consumes a one-pass sequence of finite 16 kHz mono float PCM chunks; chunk boundaries do not determine speech windows. Empty chunks are permitted. Windows are disjoint, at most 480,000 samples (30 s); the complete final partial window is decoded. One reusable window buffer and one copied decoder input bound PCM working storage independently of input length. Output storage scales with the number of segments.

The caller supplies English or Dutch. Nonempty trimmed decoder outputs are emitted in order with coarse integer millisecond window bounds (inclusive start, exclusive end rounded up to the next millisecond for a partial sample interval). These are not word/speech-token times. A word spanning a window boundary can be lost; a later alignment unit must address precise search jumps. Exact digital-zero windows are omitted without opening a decoder; no VAD or noisy-silence performance is claimed.

The decoder is opened lazily once per non-silent transcription and closed on success or failure. A source, PCM validation, model open, decode or close failure throws; the caller receives no partial list. The native model implementation must close partly opened resources itself when opening fails.

The log-mel implementation uses the SPEECH-0 400-point periodic Hann, 160-sample hop, 30-second right zero pad followed by reflect padding, 201 power bins, 80 mel bands, global log floor/clamp and band-major 80x3000 output. Its tests use synthetic filters and an independent direct DFT; actual artifact mel parity remains pending.

## Decoder implementation checkpoint

`WhisperByteDecoder` reverses the GPT-2 byte alphabet and joins bytes across token boundaries before UTF-8 decoding; special IDs are skipped. `WhisperGreedy` forces the caller's language, transcribe and no-timestamps prompt, applies generation-config suppression, and advances a single token on the cache branch. It chooses the lowest ID on a tie. A repeated four-token cycle or exhaustion of the 200-step budget fails the entire window rather than returning clipped text (SPEECH-0 observed zero repeat stops for small; actual parity must still be measured). Synthetic contract tests cover prompt, cache flag, suppression, UTF-8, EOS and failure cases.

`WhisperOrtDecoder` opens only caller-local graphs and JSON files, shares the encoder result within one window, keeps the first result for cross-attention KV and the latest result for self-attention KV, and closes superseded results and all remaining owned resources. Partial session-open errors close any opened sessions. ORT's process-global environment is not owned. The production adapter is authored against the existing SPEECH-0 merged graph interface; its actual graph shape, zero-sized KV input, JSON/tokenizer behavior, and cleanup have **not** been executed or verified. The model directory requires `tokenizer.json`, `generation_config.json`, `preprocessor_config.json`, and the two quantized graphs under `onnx/`. No model is downloaded by the engine.

## Verified provenance and selected proof artifact

[SPEECH-1P #1325](SPEECH_1_PROVENANCE.md) finished in merged PR [#1748](https://github.com/LPStruiksma/atlas-gallery/pull/1748). The pinned OpenAI Whisper-small weights and their MIT licence text, tokenizer, mel filters, configs and both FLEURS parquet files were verified independently. The third-party community decoder remains an **unlicensed-for-shipping reference**; do not silently substitute it. The selected engine proof candidate is the *own*, reproducible quantized OpenAI export from the ledger:

| Required local file | Independently verified SHA-256 |
| --- | --- |
| `onnx/encoder_model_quantized.onnx` | `a43a83f3c5361cd591cfa7c36f14b43cf7cb22f47a415cc14a8d557be800fa92` |
| `onnx/decoder_model_merged_quantized.onnx` | `9b969eb7f33bca9abdab5594490a5f5990bf29012c1fa5801a8cb8325256c287` |
| `tokenizer.json` | `27fc476bfe7f17299480be2273fc0608e4d5a99aba2ab5dec5374b4482d1a566` |
| `generation_config.json` | `71565b8ef50d0bf7a1193ed4bbed195b94e70c18894d81bba2f1233dcec3ab53` |
| `preprocessor_config.json` | `9b5cd03a36fbb8a627c64d98a5b5b126ead95a77720723944487311f0110b666` |

The decoder's merged-cache input/output names and shapes match the community graph, but Kotlin's graph execution and KV lifecycle on these bytes have **not** been run. The own-export Python reference (30 EN / 30 NL; 653 / 696 words) measured 5.67% EN and 23.56% NL micro WER, peak 2,685 MB RSS and host RTF 0.093 / 0.140. These numbers belong to the Python reference only, **not Kotlin**. The exporter is pinned with `PYTHONHASHSEED=0`; changing exporter seed can change the decoder file digest. The tested FLEURS parquet SHA-256 pins are EN `6428a4d04d3aac29e16b45e039bb1470a8bd7aa334cf92f7984c9c520d1f234d` and NL `a89456e5219b9cd311d1fedc9088a8fcaa4724c840de6db32df613a7968b15a1`, source revision `70bb2e84b976b7e960aa89f1c648e09c59f894dd`, byte-identical converted parquet revision `168de341b3db6859a9bac1c50a2ef5e3b47647e0`. Keep CC BY 4.0 FLEURS attribution.

## Evidence still required (not waived)

- Run the authored ORT 1.23.2 adapter, byte tokenizer, suppression, forced EN/NL greedy loop, and native cleanup on the **own-export** model, fixing any compile/runtime/parity failures. Prove real no-speech/noisy-silence semantics; exact digital zeros alone are insufficient.
- Prepare the exact 60 ephemeral runner-local fixture clips (30 per language, 653 EN/696 NL reference words), with their pinned input hashes and original selection, on the same own-export model. Run actual Kotlin and Python inference on the same PCM. Require Kotlin EN WER ≤7.8%, NL ≤25.6%, and same-artifact difference ≤2 absolute points, no missing samples, mock scores or Python-only success.
- Verify missing/corrupt graphs, repeatability, exception/close safety and native resources using actual model-backed host execution. Retain the aggregate report with complete failure diagnostics, model hashes and size, word counts, warmed RTF, peak RSS and environment; never upload fixture audio or transcripts.
- Add a new read-only path-scoped standard-runner proof workflow in its **own protected commit**, using fixed source revisions/verified hashes and exact-head execution. Do not edit the existing Android workflow or app Gradle. Normal exact-head Android checks and independent Review remain required, and Lukas merges this protected-path PR.
- Only after real Kotlin measurements, update the spoken-words row of `docs/product/ATLAS_VISION.md`. This engine has no wired app caller or device timing yet; SPEECH-2/3 still require separate device timing proof.

The Kotlin host run is recorded under "Kotlin host proof (executed)". No exact-head proof workflow result and no device measurement is claimed.

## Kotlin host proof (executed)

Run 2026-12-11 on a Claude cloud container (x86_64, 4 vCPU, 15.7 GB RAM, JDK 21, ORT 1.23.2) from the takeover branch of #1303, head before this doc commit as merged with `main`. Nothing was uploaded; weights, audio and transcripts stayed in temp storage outside Git.

1. Rebuilt the own export exactly as in [SPEECH-1P](SPEECH_1_PROVENANCE.md) (`PYTHONHASHSEED=0`, optimum 1.17.1, `quantize_dynamic` with the op types of the community `q8` block). Both quantised graphs came out **byte-identical** to the pins: encoder `a43a83f3…`, merged decoder `9b969eb7…`. This is a second, independent reproduction of the export.
2. `prepare_speech1_fixtures.py` accepted both pinned parquet digests and produced the same 60 clips (30 EN / 30 NL, 653 / 696 reference words).
3. `compare_host.py` ran the Kotlin launcher and the Python reference on the same PCM. `failures` is empty.

| | EN micro WER (S/D/I of 653) | NL micro WER (S/D/I of 696) | NL macro | Peak RSS |
|---|---|---|---|---|
| Kotlin | 5.51 % (28/3/5) | 22.56 % (116/17/24) | 23.99 % | 1116 MB |
| Python reference | 5.67 % | 23.56 % | 25.44 % | 829 MB |

Kotlin differs from the Python reference by -0.16 points EN and -1.00 point NL micro WER (fewer errors; EN 28/3/5 vs 28/4/5 S/D/I, NL 116/17/24 vs 119/17/28). Per-clip causes of the difference were not analysed (most likely small log-mel or numeric differences between the implementations); the direction is not a claim of better quality. Gates: EN ≤ 7.8 % pass, NL ≤ 25.6 % pass, same-artifact difference ≤ 2 points pass. Warmed host RTF (4 vCPU, not a phone): Kotlin EN 0.072 / NL 0.084. Aggregate report (counts, timings, hashes only): [`host_speech1_kotlin_own_export.json`](../../tools/speech_bench/results/host_speech1_kotlin_own_export.json). The host smoke checks (missing encoder, corrupt decoder after valid encoder, digital-zero input, idempotent close) all passed.

Local-run notes: the committed host build asks for a JDK 17 toolchain; the container only had JDK 21, so the run used a local, uncommitted toolchain edit. `compare_host.py` needs `/usr/bin/time` (GNU time).

Still not proven: noisy no-speech behaviour (only exact digital zeros were tested), native-leak measurement, a path-scoped proof workflow (protected path, needs Lukas), and any device timing or battery figure.

## Host proof scaffold

`tools/speech_bench/prepare_speech1_fixtures.py` reproduces the original seeded selection, checks all 60 IDs and 653/696 normalized reference words against the committed baseline, validates full independently supplied parquet SHA-256 pins (also cross-checking the older prefixes), and writes finite little-endian float32 PCM and references to a fresh directory outside the checkout. Only aggregate provenance is printed. The full parquet pins are established independently in the merged SPEECH-1P ledger, and must be supplied verbatim to fixture preparation.

`tools/speech_bench/jvm` is a standalone Gradle application compiling the four production feature files directly, with desktop ORT 1.23.2 and JVM org.json. The host runner warms each language, checks repeatability, and exercises the window engine with a borrowed warmed decoder; the outer scope owns actual native session closure. The companion `compare_host.py` verifies all five artifact hashes against supplied pins, runs the launcher via a captured hypothesis pipe (never invoke the launcher directly into CI logs), scores both implementations using the existing Python normalizer and the same PCM, and reports aggregate WER, timing, RSS and provenance. It enforces the specified ceilings and no more than two points Kotlin regression against the same artifact Python result. The host CLI/build and comparator have not yet been executed; additional actual missing/corrupt, silence and native cleanup proof is required.

Suggested runner commands using the verified own-export artifact, independent full input pins and pinned dependencies (all paths under runner temp except sources):

```sh
python tools/speech_bench/prepare_speech1_fixtures.py --en-parquet "$EN_PQ" --nl-parquet "$NL_PQ" --en-sha256 "$EN_SHA" --nl-sha256 "$NL_SHA" --out "$RUNNER_TEMP/speech-fixtures" > "$RUNNER_TEMP/speech-fixtures-report.json"
gradle -p tools/speech_bench/jvm installDist --no-daemon
python tools/speech_bench/jvm/compare_host.py --model "$MODEL_DIR" --model-pins "$MODEL_PINS" --fixtures "$RUNNER_TEMP/speech-fixtures" --fixture-report "$RUNNER_TEMP/speech-fixtures-report.json" --launcher tools/speech_bench/jvm/build/install/speech1-host/bin/speech1-host --out "$RUNNER_TEMP/speech-proof.json"
```

Provenance is resolved in merged [SPEECH-1P #1748](https://github.com/LPStruiksma/atlas-gallery/pull/1748): verified pinned upstream MIT licence text, full model/FLEURS digests and an executed reproducible own-export decoder, distinct from the community reference. The remaining blocker is **Kotlin execution proof**, not provenance: run exact-head ORT and same-artifact 60-clip EN/NL WER, inspect noisy-silence and native cleanup, create the isolated protected proof workflow, and update the vision only with actual Kotlin measurements. Kotlin inference and WER were executed on 2026-12-11 (below).

## Host smoke checks

The host launcher tests missing encoder and corrupt decoder after valid encoder opening, using temporary symbolic links. The expected ORT exceptions retain native diagnostics. It then tests repeatability, empty and digital-zero input, idempotent close and rejected inference after close. Executed 2026-12-11 (see below): all three smoke checks passed. A close contract alone is not measured native leak proof. Noisy no-speech remains unresolved. Follow the [merged provenance ledger](SPEECH_1_PROVENANCE.md) for all verified digests, pinned rights and own-export commands; the earlier community-conversion rights blocker is closed.
