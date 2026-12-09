# SPEECH-1P: pinned Whisper/FLEURS provenance

Unit [#1325](https://github.com/LPStruiksma/atlas-gallery/issues/1325) for SPEECH-1 [#1268](https://github.com/LPStruiksma/atlas-gallery/issues/1268) / [#1303](https://github.com/LPStruiksma/atlas-gallery/pull/1303). Docs only: no weights, audio, transcripts or engine code enter Git.

Status (2026-12-09): **digests verified** for every artifact SPEECH-0 used; **licences read** from pinned texts. One rights gap remains: the community ONNX conversion repository carries no licence text of its own (see "Rights"). An own-export recipe that removes that gap is given at the end.

## How this was checked

Run 2026-12-09 from a cloud container with public HTTPS to `huggingface.co`, `github.com` and `raw.githubusercontent.com`. Downloads went to temporary storage outside Git and were deleted afterwards.

1. **Upstream identity, independent of downloaded bytes.** `GET https://huggingface.co/api/{models|datasets}/<repo>/tree/<revision>[/<path>]` returns, per file, the Git blob id (`oid`) and, for LFS files, the LFS object id, which is the SHA-256 of the file content (`lfs.oid`).
2. **Downloaded bytes.** `curl -sSfL https://huggingface.co/<repo>/resolve/<revision>/<path>`, then `sha256sum` and `git hash-object` (Git blob SHA-1) on the bytes.
3. Every row below matched on both: LFS files by `sha256 == lfs.oid`, small (non-LFS) files by `git hash-object == oid`.

## Digest ledger

### Model: `onnx-community/whisper-small` @ `36050c46d777d46dc4b5f43f6d90574fc38f8732` (base_model `openai/whisper-small`, library `transformers.js`)

| Path | Bytes | SHA-256 (downloaded) | Upstream id | SPEECH-0 record |
|---|---:|---|---|---|
| `onnx/encoder_model_quantized.onnx` | 92,326,160 | `a43a83f3c5361cd591cfa7c36f14b43cf7cb22f47a415cc14a8d557be800fa92` | LFS oid identical | identical (`host_whisper-small.json`) |
| `onnx/decoder_model_merged_quantized.onnx` | 156,750,845 | `ec07c3cbb64172c39791e26ee870a65ac22b458c36722bfe2776b3dbf741e0c9` | LFS oid identical | identical |
| `tokenizer.json` | 2,480,466 | `27fc476bfe7f17299480be2273fc0608e4d5a99aba2ab5dec5374b4482d1a566` | blob `1e95340ff836fad1b5932e800fb7b8c5e6d78a74` | identical |
| `generation_config.json` | 3,893 | `f538b28220c6a6d6f1af1458d4141cacb4ef4963df3de98a19490440c412ddf0` | blob `703dc78ee83e87fca3ace72170253cdfe4cd2d13` | not recorded before (now pinned) |
| `config.json` | 2,227 | `457854d452f17661e197d74aee12b8e74fb75ba30ebfaa7426d0d61ea1e08a18` | blob `b0447377b1ade057f991a6a0870d2a91de762f7f` | not recorded before |
| `quantize_config.json` | 10,126 | `6e0e27f293a5c17ff2ca8046f06079c0120aa2ede6456faac8ec4b3203471a55` | blob `dce20a7a4c0260823a4ee78104e723ebbe1b474b` | not recorded before |
| `tokenizer_config.json` | 282,683 | `2a4c4281cf9f51ac6ccc406fdc711a087afe6530f671fa7b80953edc498275ce` | blob `d13b786c04765fb1a06492b53587752cd67665ea` | not recorded before |
| `preprocessor_config.json` (community, no mel bank) | 339 | `a6a76d28c93edb273669eb9e0b0636a2bddbb1272c3261e47b7ca6dfdbac1b8d` | blob `91876762a536a746d268353c5cba57286e76b058` | **not used** (see Preprocessor) |
| `README.md` | 533 | `32beef908082737f4f48dc6cdbbf7774667a7e48740ce6bf0f686d37e4cfab81` | blob `4dc6ce2168aaa7f688f0f5b17d49b1e66d89f815` | — |

Recorded decoding fields from `generation_config.json`: `decoder_start_token_id` 50258, `no_timestamps_token_id` 50363, `begin_suppress_tokens` [220, 50257], `max_length` 448, `is_multilingual` true, `transformers_version` 4.38.2. `config.json` names `_name_or_path` `openai/whisper-small`. `quantize_config.json`: the files SPEECH-0 used are the `quantized` variants (encoder `QUInt8`, merged decoder `QInt8`, `per_channel` false, `reduce_range` false).

### Preprocessor (mel filter bank): `openai/whisper-tiny` @ `169d4a4341b33bc18d8881c4b69c2e104e1cc0af`, `preprocessor_config.json`

| Bytes | SHA-256 | Upstream blob | SPEECH-0 prefix |
|---:|---|---|---|
| 184,990 | `9b5cd03a36fbb8a627c64d98a5b5b126ead95a77720723944487311f0110b666` | `c2048dfa9fd94a052e62e908d2c4dfb18534b4d2` | `9b5cd03a36fbb8a6` matches |

Selection, stated explicitly: SPEECH-0 took the 80×201 `mel_filters` bank from **OpenAI's own** `whisper-tiny` config, not the community `preprocessor_config.json` (which has no bank). It is the same file as OpenAI's `whisper-small` config: `openai/whisper-small` @ `973afd24965f72e36ca33b3055d56a652f456b4d` lists `preprocessor_config.json` with the identical blob `c2048dfa9fd94a052e62e908d2c4dfb18534b4d2`. Parameters: 80 bands, `n_fft` 400, `hop_length` 160, 16 kHz, 30 s chunks.

Tokenizer cross-check: `openai/whisper-small` @ `973afd2…` lists `tokenizer.json` with blob `1e95340ff836fad1b5932e800fb7b8c5e6d78a74`, identical to the community file. The tokenizer is OpenAI's, unchanged.

### Corpus: FLEURS test split

| Path | Bytes | SHA-256 (downloaded) | SPEECH-0 prefix |
|---|---:|---|---|
| `google/fleurs` @ `168de341b3db6859a9bac1c50a2ef5e3b47647e0` (`refs/convert/parquet`) `en_us/test/0000.parquet` | 401,722,686 | `6428a4d04d3aac29e16b45e039bb1470a8bd7aa334cf92f7984c9c520d1f234d` | `6428a4d04d3aac29` matches |
| same, `nl_nl/test/0000.parquet` | 216,860,601 | `a89456e5219b9cd311d1fedc9088a8fcaa4724c840de6db32df613a7968b15a1` | `a89456e5219b9cd3` matches |

**Parquet-to-source provenance, by object identity:** the source revision SPEECH-0 recorded, `google/fleurs` @ `70bb2e84b976b7e960aa89f1c648e09c59f894dd` (main, "Convert dataset to Parquet (#31)", 2026-05-15 09:35Z), itself contains `parquet-data/en_us/test-00000-of-00001.parquet` and `parquet-data/nl_nl/test-00000-of-00001.parquet` with LFS oids **identical** to the two digests above (same byte counts). So the conversion-branch files (single commit `168de34…`, "Update parquet files", 09:49Z the same day) are byte-identical to the files at the recorded source revision. No dataset-card assertion is relied on.

## Rights

Licence texts read at pinned revisions; card metadata is listed only as a secondary signal.

| Component | Governing text | Finding |
|---|---|---|
| Whisper weights and code (OpenAI) | `openai/whisper` @ `86098128c0b4f24f0e2aa2994de830614b474227` `LICENSE` (blob `d25552598bb9c5400612159ed4bab92ce12a5ce5`): "MIT License, Copyright (c) 2022 OpenAI". The same repo's README: "Whisper's code and model weights are released under the MIT License." | MIT: use, modification, redistribution allowed; keep the copyright and permission notice. HF card `openai/whisper-small` @ `973afd2…` says `license: apache-2.0` (also permissive). |
| Tokenizer | Byte-identical to `openai/whisper-small`'s `tokenizer.json` (blob above). | Covered by the OpenAI release above. |
| Mel filter bank | Byte-identical to OpenAI's own `whisper-small` / `whisper-tiny` `preprocessor_config.json`. | Covered by the OpenAI release above. |
| ONNX conversion + int8 quantisation (`onnx-community/whisper-small`) | The repository at `36050c4…` has **no LICENSE file and no `license` field** in its card; its README only says it is `openai/whisper-small` "with ONNX weights to be compatible with Transformers.js". | **Gap.** Upstream MIT permits third-party derivatives, but this repository states no terms of its own for its conversion output. Not inferred here. |
| FLEURS corpus (`google/fleurs`) | Card at `70bb2e8…` declares `license: cc-by-4.0`; body text: "All datasets are licensed under the Creative Commons license (CC-BY)". | CC BY 4.0: attribution required (Conneau et al., "FLEURS: Few-shot Learning Evaluation of Universal Representations of Speech", 2022, plus licence link). Used only as host benchmark input; nothing redistributed. |

## What this means for SPEECH-1 (#1303)

- Benchmark use (host, nothing shipped): fully pinned and verified; the SPEECH-0 numbers can be reproduced bit-for-bit from the ledger above.
- Shipping the int8 ONNX files in the app: the clean path is an **own export** from OpenAI's MIT weights, so the shipped bytes carry only OpenAI's licence. Recipe for the parent Dev (not executed here):
  1. Input: `openai/whisper-small` @ `973afd24965f72e36ca33b3055d56a652f456b4d`, `model.safetensors` (966,995,080 bytes, LFS SHA-256 `1d7734884874f1a1513ed9aa760a4f8e97aaa02fd6d93a3a85d27b2ae9ca596b`), plus its `config.json`, `generation_config.json`, `tokenizer.json`, `preprocessor_config.json`.
  2. Export with pinned `optimum[exporters]` + `transformers` 4.38.2 + `onnxruntime` 1.23.2: download the step-1 files at that revision into a local folder and verify their ids, then `optimum-cli export onnx --model <local folder> --task automatic-speech-recognition-with-past out/` (merged decoder), so the exporter cannot pick up a newer revision.
  3. Quantise with `onnxruntime.quantization.quantize_dynamic`, matching `quantize_config.json` above (encoder `QUInt8`, decoder `QInt8`, `per_channel=False`, `reduce_range=False`, same op types).
  4. Re-run the SPEECH-0 harness (`tools/speech_bench`, same 60 IDs, seed `speech-0-v1`) and accept only within the existing gates (WER ≤ 7.8 % EN / ≤ 25.6 % NL, ≤ 2-point regression vs this pinned conversion); record the new SHA-256s here.
  5. Ship the OpenAI MIT notice with the model.
- Alternatively, Strategy can accept the community conversion as an MIT derivative; that is a judgment call this ledger does not make.
