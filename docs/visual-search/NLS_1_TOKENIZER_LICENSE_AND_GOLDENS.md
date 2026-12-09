# NLS-1B: tokenizer licence and offline goldens

Status: **offline goldens verified (2026-11-22); APK redistribution permission unresolved**. Do not package or redistribute the tokenizer in an APK.

## Approved non-bundled delivery (2026-11-21)

Following the [first-party object audit](https://github.com/LPStruiksma/atlas-gallery/issues/898#issuecomment-7062369113) and [Lukas's decision](https://github.com/LPStruiksma/atlas-gallery/issues/898#issuecomment-7067261537), the Android runtime will fetch the exact pinned Google-hosted tokenizer on first use, verify its SHA-256 before use and cache it locally; this separate implementation belongs to [#238](https://github.com/LPStruiksma/atlas-gallery/issues/238). **Downloading on demand is not evidence of permission to redistribute this object inside an APK.** This NLS-1B unit generates offline token IDs from independently hash-verified bytes without committing the binary. A future `status: verified` fixture means tokenizer provenance and token-ID generation were verified, not that any redistribution licence was granted.

## Exact-byte evidence

The pinned object is `https://storage.googleapis.com/big_vision/gemma_tokenizer.model`, with expected SHA-256 `6969e64047744a44bb3abfb5c50f8de0f7ed8b571d5444426ef931f651d1a0ef` in `tools/visual_search_bench/models.json`.

On 2026-11-20 the evidence environment's proxy rejected the CONNECT request (HTTP 403), so that seat could not hash the bytes; two later ChatGPT/Codex environments also could not resolve the host. On 2026-11-22 a Claude cloud seat downloaded the object to a temporary directory outside Git: `curl -L` returned **HTTP 200**, **4,241,111 bytes**, `sha256sum` = `6969e64047744a44bb3abfb5c50f8de0f7ed8b571d5444426ef931f651d1a0ef`, matching the pin. Tool versions: Python 3.12, SentencePiece 0.2.3. The loaded model reports vocab size 256000, BOS=2, EOS=1, PAD=0, UNK=3. The tokenizer binary remains outside Git.

Three facts are kept separate: (1) **object provenance** is verified by the digest above; (2) **vector parity** is the committed golden file, generated from those bytes; (3) **APK redistribution permission is unresolved**.

## First-party terms and APK conclusion

Google's current [Gemma Terms of Use](https://ai.google.dev/gemma/terms/) allow distribution of the Gemma models named in their appendix, subject to Section 3's downstream-use restrictions, agreement-copy, modification-notice, and `Notice`-file requirements. However, Section 1.1(c) defines “Gemma” as the listed machine-learning language models, trained weights, and parameters; it does **not** identify this separately hosted `big_vision/gemma_tokenizer.model` object, its SHA-256, or tokenizer files generally.

The first-party [big_vision README](https://github.com/google-research/big_vision/blob/0127fb6b337ee2a27bf4e54dea79cff176527356/README.md#license) states that repository contents and models are Apache-2.0 licensed, and the first-party [SigLIP 2 README](https://github.com/google-research/big_vision/blob/0127fb6b337ee2a27bf4e54dea79cff176527356/big_vision/configs/proj/image_text/README_siglip2.md) directs users to a Gemma tokenizer. Neither source attaches terms to the exact separately hosted object or its digest. 

Therefore the general repository licence is insufficient proof for this separate object, and the Gemma terms cannot safely be presumed to cover it. **Inclusion of these tokenizer bytes in an APK is not presently proven permitted.** Obtain a first-party statement that expressly covers this exact object/digest (and comply with its conditions) before packaging it.

## Offline contract regression tests

The generator implements the same **ASCII-only** normalization as NLS-0's `text_tower.ascii_lower` (the default `tf.strings.lower` behavior). Non-ASCII uppercase letters such as `É` are not lowercased. This matters for byte-identical token IDs across the text tower and offline goldens.

Run the dependency-free mock-backed regression tests without downloading the model:

```sh
python3 tools/visual_search_bench/nls1_tokenizer_golden.py --self-test
```

The tests check EN/NL ASCII case folding, Unicode preservation, no automatic BOS/EOS injection, empty input, 64-ID sticky EOS/truncation, padding, and validation rejection of corrupted vectors. These tests alone do **not** establish real SentencePiece token IDs; the committed golden file does.

## Golden vectors

`tools/visual_search_bench/data/nls1_tokenizer_goldens.json` (`status: verified`) holds **223 cases** generated with SentencePiece 0.2.3 from the hash-verified bytes: the 6 base contract cases, all 66 NLS-0 English and Dutch queries from `tools/visual_search_bench/data/nls0_queries.json`, and 151 additional cases covering EN/NL photo-search queries, accents and diacritics (NFC/NFD and non-ASCII uppercase), emoji (single, ZWJ, flags, skin tones, keycaps), digits and dates, punctuation and special/user-defined literals, mixed case, whitespace runs (including 31/32/33-space runs, tabs, newlines, NBSP, ZWSP), 63/64/65-token truncation boundaries, very long inputs, and byte-fallback/non-Latin scripts. Each has 64 IDs, right-padded with PAD=0. Verification means tokenizer provenance and token-ID generation, not a redistribution licence.

The offline generator enforces the pinned digest before loading the model. To regenerate or check, with the bytes stored outside the checkout and SentencePiece 0.2.3 installed outside application dependencies:

```sh
python3 tools/visual_search_bench/nls1_tokenizer_golden.py --generate --model /outside/git/gemma_tokenizer.model
python3 tools/visual_search_bench/nls1_tokenizer_golden.py --check --model /outside/git/gemma_tokenizer.model
```

## Pure-Kotlin JVM encoder and parity (NLS-1E-K, #1262)

`app/src/main/java/nl/atlas/gallery/featurevisual/nls/tokenizer/GemmaSentencePiece.kt` implements a dependency-free SentencePiece BPE encoder for the pinned Gemma model using a hand-written protobuf reader and compact primitive arrays (flat UTF-8 piece byte pool, offset/length/score arrays, open-addressing hash table for the 255,495 `NORMAL` pieces, 256-entry `<0x00>..<0xFF>` byte-fallback table, and a compact byte trie for the 245 `USER_DEFINED` pieces). On load it verifies the pinned byte size (4,241,111 bytes), SHA-256 digest, `model_type=BPE`, `vocab_size=256000`, special token IDs (`PAD=0`, `EOS=1`, `BOS=2`, `UNK=3`), `byte_fallback=true`, and `NormalizerSpec` (`identity`, empty `precompiled_charsmap`, `add_dummy_prefix=false`, `remove_extra_whitespaces=false`, `escape_whitespaces=true`), rejecting mismatches with the raw reason.

`app/src/test/java/nl/atlas/gallery/featurevisual/nls/tokenizer/GemmaSentencePieceTest.kt` downloads the pinned model into the build temp directory (verifying SHA-256; reporting `SKIPPED` with the full raw error if unavailable) and checks every golden case token-for-token.

- **Historical parity result (2026-11-30, OpenJDK 21 JVM, superseded PR #1289):** **225/225** golden cases matched token-for-token (not skipped), as reported by the original Dev seat. The current 223-case corpus removes two optional contact-shaped fixtures flagged by the public-text guard; every retained case and token vector is unchanged. Exact-head non-skipped JVM parity for this revision is recorded below.
- **Historical JVM speed (same [original Dev handoff](https://github.com/LPStruiksma/atlas-gallery/issues/1262#issuecomment-7270267178), 1,000 timed iterations after 200-iteration warmup; not a current CI measurement):**
  - Model load from file: **145.3 ms**
  - Short NLS-0 query (`"A woman in a red dress sitting down."`, padded to 64 IDs): **8.1 µs** median
  - Full 64-token truncated query (`truncate_sticky_eos`): **534.9 µs** median, **915.5 µs** p95, **537.8 µs** mean

- **Current parity result (2026-11-30, exact-head CI, measured implementation head `719e6f0ebbafb91443c040e78f7acb45aa5862be`, [run 46419998939](https://github.com/LPStruiksma/atlas-gallery/actions/runs/46419998939/job/141852406142)):** `allGoldenCasesMatchSentencePieceTokenForToken` PASSED, not skipped, and all six named `GemmaSentencePieceTest` methods passed. Raw line: `GemmaSentencePiece JVM parity PASSED: 223/223 cases matched; load=43.2ms; 64-token query median=194.6us p95=303.7us mean=207.2us; short NLS-0 query median=9.4us`. This docs-only follow-up commit is not itself a measured head.
- **Current JVM speed (same run, CI runner):** model load **43.2 ms**; short NLS-0 query **9.4 µs** median; full 64-token truncated query **194.6 µs** median, **303.7 µs** p95, **207.2 µs** mean. The historical figures above came from a different machine and the earlier 225-case corpus; they are kept for provenance only.

Acceptance required a named, non-skipped exact-head JVM test result with the `GemmaSentencePiece JVM parity PASSED: 223/223` line (including timing); the run above provides it. A green build without that evidence is not parity proof. The test emits the full raw download failure before reporting SKIPPED; the CI logging companion surfaces that output as well.

