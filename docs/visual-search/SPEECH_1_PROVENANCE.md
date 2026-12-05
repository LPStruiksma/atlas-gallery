# SPEECH-1P: pinned Whisper/FLEURS provenance

Status: **blocked negative verification result**. This record does not establish artifact identity, licence scope, rights, or dependency completion.

## Scope available to this run

The requested issue #1325 body was not available in the local checkout. Its complete acceptance contract therefore could not be read or safely reconstructed. The trigger supplied these candidate pins, which are recorded without treating them as verified:

- ONNX conversion: `onnx-community/whisper-small@36050c46d777d46dc4b5f43f6d90574fc38f8732`.
- FLEURS source: `google/fleurs@70bb2e84b976b7e960aa89f1c648e09c59f894dd`.
- FLEURS parquet conversion: `168de341b3db6859a9bac1c50a2ef5e3b47647e0`, paths `en_us/test/0000.parquet` and `nl_nl/test/0000.parquet`.
- OpenAI tiny preprocessor: `openai/whisper-tiny@169d4a4341b33bc18d8881c4b69c2e104e1cc0af`, path `preprocessor_config.json`.
- Previously recorded expected SHA-256 prefixes: English parquet `6428a4d04d3aac29`, Dutch parquet `a89456e5219b9cd3`, and preprocessor `9b5cd03a36fbb8a6`.

The live `LPStruiksma/autodev` `main` rule files also could not be fetched: the public raw GitHub request returned HTTP 403. The checked-out `AGENTS.md`, `.autodev/project.json`, local speech-benchmark README and result, and feasibility report were read, but they are not substitutes for the unavailable live rules or issue body.

## Required first network probe

Before downloading any artifact, the run made one read-only metadata request against an exact pinned object path:

```text
URL: https://huggingface.co/onnx-community/whisper-small/resolve/36050c46d777d46dc4b5f43f6d90574fc38f8732/onnx/encoder_model_quantized.onnx
Command: curl --fail --silent --show-error --location --head 'https://huggingface.co/onnx-community/whisper-small/resolve/36050c46d777d46dc4b5f43f6d90574fc38f8732/onnx/encoder_model_quantized.onnx'
Environment: non-interactive Codex container; working directory /workspace/atlas-gallery; Linux; UTC; request routed by the environment's HTTP egress proxy (Envoy response).
Result (complete safe output):
HTTP/1.1 403 Forbidden
content-length: 9
content-type: text/plain
date: Mon, 30 Nov 2026 11:56:46 GMT
server: envoy
connection: close

curl: (22) The requested URL returned error: 403
```

Per the acceptance instruction, verification stopped after this network failure. There was no retry, connector-reader fallback, artifact download, or substitution. No downloaded bytes were retained or added to Git.

## Negative evidence ledger for Strategy

| Requirement | Result | What remains necessary |
|---|---|---|
| Complete #1325 acceptance contract | **Unavailable** | Read the actual issue body and apply every acceptance item before claiming completion. |
| Immutable upstream object identity | **Unproven** | From a network-capable host, resolve each exact revision and path; retain immutable response identity plus Git blob identity or independent LFS object SHA-256 as applicable. |
| Downloaded-byte identity | **Unproven** | Download each required object to temporary storage outside Git and record its full local SHA-256, size, upstream object identity, and agreement with any original full digest. Prefixes alone are insufficient. |
| Whisper encoder and merged decoder | **Unproven** | Verify both quantized ONNX files at conversion revision `36050c46d777d46dc4b5f43f6d90574fc38f8732`; compare full byte digests independently with the locally reported encoder `a43a83f3c5361cd591cfa7c36f14b43cf7cb22f47a415cc14a8d557be800fa92` and decoder `ec07c3cbb64172c39791e26ee870a65ac22b458c36722bfe2776b3dbf741e0c9`. |
| Tokenizer | **Unproven** | Verify `tokenizer.json` at the same conversion revision, including full local SHA-256 and upstream identity; compare with the locally reported digest `27fc476bfe7f17299480be2273fc0608e4d5a99aba2ab5dec5374b4482d1a566`. |
| Model, tokenizer, preprocessor, and generation configuration | **Unproven** | Fetch and inspect every exact configuration named by #1325 at its specified revision. Verify bytes and record the exact decoding/configuration fields; do not infer one artifact's configuration from another. |
| Preprocessor | **Unproven** | Verify `openai/whisper-tiny@169d4a4341b33bc18d8881c4b69c2e104e1cc0af/preprocessor_config.json`, its full SHA-256 and upstream identity; confirm, rather than assume, the expected prefix `9b5cd03a36fbb8a6`. |
| FLEURS English parquet | **Unproven** | Verify `google/fleurs@168de341b3db6859a9bac1c50a2ef5e3b47647e0/en_us/test/0000.parquet`, its independent upstream identity and full local SHA-256; confirm the prefix `6428a4d04d3aac29`. |
| FLEURS Dutch parquet | **Unproven** | Verify `google/fleurs@168de341b3db6859a9bac1c50a2ef5e3b47647e0/nl_nl/test/0000.parquet`, its independent upstream identity and full local SHA-256; confirm the prefix `a89456e5219b9cd3`. |
| Parquet-to-source provenance | **Unproven** | Establish how parquet conversion revision `168de341b3db6859a9bac1c50a2ef5e3b47647e0` maps both files to FLEURS source revision `70bb2e84b976b7e960aa89f1c648e09c59f894dd`; a dataset-card assertion is not byte provenance. |
| Whisper weights licence and notices | **Unproven** | Inspect the actual licence and notice texts pinned with the original OpenAI weights and establish their scope. A model-card licence field is not sufficient. |
| Converter rights and notices | **Unproven** | Inspect licence/notice texts at the exact ONNX conversion revision and determine whether they cover converter code and emitted artifacts. Do not infer rights from the upstream model card. |
| Tokenizer rights and notices | **Unproven** | Identify the tokenizer's upstream/export origin and inspect the governing pinned licence/notice text. Do not assume the conversion repository's model metadata covers it. |
| FLEURS corpus licence and attribution | **Unproven** | Inspect the licence text and dataset provenance at the exact source revision, identify attribution obligations and verify that they cover the two corpus objects used. |
| Unknown-rights fallback | **Not executed** | If conversion or tokenizer rights remain unknown, create an own-export path from exactly pinned upstream OpenAI inputs using an exactly pinned exporter/toolchain, then verify emitted bytes and retain all required upstream notices. This is an alternative, not evidence for the current conversion. |

Strategy must keep SPEECH-1P open. A later network-capable verification should replace this negative ledger only with reproducible evidence for every row; no rights or digest claim may be promoted from the existing model cards, result JSON, prefixes, or this blocked run.
