# SPEECH-1P: pinned Whisper/FLEURS provenance

Unit [#1325](https://github.com/LPStruiksma/atlas-gallery/issues/1325) for SPEECH-1 [#1268](https://github.com/LPStruiksma/atlas-gallery/issues/1268) / [#1303](https://github.com/LPStruiksma/atlas-gallery/pull/1303). Docs only: no weights, audio, transcripts or engine code enter Git.

Status (2026-12-09): **digests verified** for every artifact SPEECH-0 used; **licences read** from pinned texts. The community ONNX conversion carries no licence text of its own (see "Rights"), so an **own export from OpenAI's MIT weights was executed and verified** (see "Own export (executed)"). Its encoder is byte-identical to the community encoder; its decoder reproduces byte-for-byte with a fixed hash seed and passes the SPEECH-0 gates.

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
- Shipping the int8 ONNX files in the app: use the **own export** below. Its bytes derive only from OpenAI's MIT release, so the shipped files carry OpenAI's licence and nothing else. Ship the OpenAI MIT notice (copyright line and permission notice from the `LICENSE` above) with the model.
- The community conversion stays the SPEECH-0 benchmark reference only.

## Own export (executed)

Run 2026-12-09 on a Claude cloud container (x86_64, 4 vCPU, 15.7 GB RAM, Linux 6.18) with public HTTPS to `huggingface.co`. All inputs and outputs stayed in `/tmp`, outside Git; nothing was uploaded.

### 1. Input: `openai/whisper-small` @ `973afd24965f72e36ca33b3055d56a652f456b4d`

Downloaded with `curl -sSfL https://huggingface.co/openai/whisper-small/resolve/973afd2…/<file>` and checked against `GET /api/models/openai/whisper-small/tree/973afd2…` (LFS: `sha256 == lfs.oid`; others: `git hash-object == oid`). All 11 matched.

| File | Bytes | SHA-256 | Upstream id |
|---|---:|---|---|
| `model.safetensors` | 966,995,080 | `1d7734884874f1a1513ed9aa760a4f8e97aaa02fd6d93a3a85d27b2ae9ca596b` | LFS oid identical |
| `config.json` | 1,967 | `e6a2b489da1b5aed65a8eb8d1e7466fa867ad5643a8bc138ba708bd56b2875c4` | blob `113bb3efe3a7396f2ea629eef12637bd8085238d` |
| `generation_config.json` | 3,868 | `71565b8ef50d0bf7a1193ed4bbed195b94e70c18894d81bba2f1233dcec3ab53` | blob `d3823179a367fa912e3b911b3d2e71ab2a028290` |
| `tokenizer.json` | 2,480,466 | `27fc476bfe7f17299480be2273fc0608e4d5a99aba2ab5dec5374b4482d1a566` | blob `1e95340ff836fad1b5932e800fb7b8c5e6d78a74` |
| `tokenizer_config.json` | 282,683 | `2a4c4281cf9f51ac6ccc406fdc711a087afe6530f671fa7b80953edc498275ce` | blob `d13b786c04765fb1a06492b53587752cd67665ea` |
| `preprocessor_config.json` | 184,990 | `9b5cd03a36fbb8a627c64d98a5b5b126ead95a77720723944487311f0110b666` | blob `c2048dfa9fd94a052e62e908d2c4dfb18534b4d2` |
| `vocab.json` | 835,550 | `8f680bba319e01a653d2e8a5dbc17a9157179e0576e6ce74ce0c06356c6e24f9` | blob `d7016e21da8776c8a9d577d0f559600f09a240eb` |
| `merges.txt` | 493,869 | `2df2990a395e35e8dfbc7511e08c12d56018d8d04691e0133e5d63b21e154dc6` | blob `6038932a2a1f09a66991b1c2adae0d14066fa29e` |
| `added_tokens.json` | 34,604 | `9715fd2243b6f06a5858b5e32950d2853f73dd5bc201aafcf76f5082a2d8acd1` | blob `e3d256c988462aa153dcabe2aa38b8e9b436c06f` |
| `special_tokens_map.json` | 2,194 | `e67ae3a0aaa99abcd9f187138e12db1f65c16a14761c50ef10eef2c174a7a691` | blob `bf69932dca4b3719b59fdd8f6cc1978109509f6c` |
| `normalizer.json` | 52,666 | `bf1c507dc8724ca9cf9903640dacfb69dae2f00edee4f21ceba106a7392f26dd` | blob `dd6ae819ad738ac1a546e9f9282ef325c33b9ea0` |

`generation_config.json` differs from the community copy only in `transformers_version` (`4.31.0.dev0` vs `4.38.2`) and the community's extra `trust_remote_code: false`; every decoding field (suppress lists, start/no-timestamps tokens, language and task ids) is identical. The run used OpenAI's file unchanged.

### 2. Export environment (exact)

Python 3.11.18, installed with `uv pip install --extra-index-url https://download.pytorch.org/whl/cpu`:
`torch==2.2.2+cpu`, `transformers==4.38.2`, `optimum[exporters]==1.17.1`, `onnx==1.16.2`, `onnxruntime==1.23.2`, `numpy==1.26.4`, `tokenizers==0.15.2`, `safetensors==0.8.0`, `huggingface-hub==0.36.2`, `protobuf==7.36.2`.

```bash
PYTHONHASHSEED=0 optimum-cli export onnx --model <local folder with the 11 files> \
  --task automatic-speech-recognition-with-past out/
```

`--model` is the verified local folder, so no other revision can be fetched. Optimum's own validation passed every output except one tolerance note: encoder `last_hidden_state` max abs diff 0.00218 vs atol 0.001 (fp32 export vs PyTorch; the WER below is the acceptance test).

### 3. Quantisation (onnxruntime 1.23.2, `quantize_dynamic`)

Settings are the community's `quantize_config.json` `q8` block, the one its `*_quantized.onnx` files used:

```python
quantize_dynamic(f"out/{name}.onnx", f"onnx/{name}_quantized.onnx",
    op_types_to_quantize=q8["per_model_config"][name]["op_types"],
    weight_type=QuantType.QUInt8 if name == "encoder_model" else QuantType.QInt8,
    per_channel=False, reduce_range=False,
    extra_options=dict(EnableSubgraph=True, MatMulConstBOnly=True))
# name in ("encoder_model", "decoder_model_merged")
```

### 4. Output digests

| File | Bytes | SHA-256 |
|---|---:|---|
| `onnx/encoder_model_quantized.onnx` | 92,326,160 | `a43a83f3c5361cd591cfa7c36f14b43cf7cb22f47a415cc14a8d557be800fa92` |
| `onnx/decoder_model_merged_quantized.onnx` | 196,583,930 | `9b969eb7f33bca9abdab5594490a5f5990bf29012c1fa5801a8cb8325256c287` |
| `tokenizer.json`, `generation_config.json` | as in step 1 | OpenAI files, unchanged |

Reproducibility, measured:

- **Encoder:** byte-identical across four exports and **byte-identical to the community encoder** (`a43a83f…`, table above). Independent confirmation that the community encoder is a plain derivative of OpenAI's weights.
- **Decoder:** two exports with `PYTHONHASHSEED=0` gave identical bytes (`9b969eb…`). Without a fixed seed the bytes vary (`80ebdcb8…`, `86649786…` seen) because optimum's decoder merge names shared initializers in Python set order. A graph comparison showed those variants are identical up to initializer renaming: same 537 initializer payloads, same 5,997 nodes, ops, attributes and wiring. So the seed fixes names, not maths.
- **Decoder vs community** (`ec07c3cb…`, 156,750,845 bytes): same 51 inputs and 49 outputs, names and shapes (engine-compatible). Ours is 39.8 MB larger because it keeps a separate int8 `proj_out` matrix (768×51865) where the community graph reuses the embedding table. Accuracy and speed below.

### 5. Same-artifact acceptance (`tools/speech_bench`, same 60 IDs, seed `speech-0-v1`)

Harness venv: Python 3.13.18, `numpy==2.5.3`, `onnxruntime==1.23.2`, `tokenizers==0.23.3`, `pyarrow==26.0.1`, `soundfile==0.14.0` (as SPEECH-0). FLEURS parquet and mel bank verified against the ledger above. Full report (counts and timings only): [`tools/speech_bench/results/host_whisper-small-own-export.json`](../../tools/speech_bench/results/host_whisper-small-own-export.json).

| Artifact | EN micro WER (S/D/I of 653) | NL micro WER (S/D/I of 696) | NL macro | RTF EN / NL | Peak RSS |
|---|---|---|---|---|---|
| Community, SPEECH-0 committed | 5.82 % (29/4/5) | 23.56 % (122/16/26) | 25.13 % | 0.189 / 0.290 | — |
| Community, rerun on this host | 5.82 % (29/4/5) | 23.56 % (122/16/26) | 25.13 % | 0.166 / 0.247 | 2,819 MB |
| **Own export (`9b969eb…`)** | **5.67 % (28/4/5)** | **23.56 % (119/17/28)** | 25.44 % | 0.093 / 0.140 | 2,685 MB |

- Gates: EN ≤ 7.8 % **pass**; NL ≤ 25.6 % **pass**; regression ≤ 2 points vs the pinned conversion **pass** (EN −0.15, NL micro 0.00, NL macro +0.31).
- The community rerun reproduced the committed SPEECH-0 counts exactly, so the host and harness are equivalent to SPEECH-0.
- The unseeded own variant (`80ebdcb8…`) gave the same per-clip counts on all 60 clips as `9b969eb…`.
- RTF is lower mainly because the output projection is now an int8 MatMul; RTF is host-dependent and not a gate.
- 19 of 60 clips differ from the community conversion by a word or two either way; no loop-guard stops.

Not done here (belongs to the engine PR #1303): Kotlin on-device parity on these bytes, and shipping. Weights, audio and transcripts were never committed; the temporary folder is deleted after this run.
