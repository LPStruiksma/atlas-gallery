# NLS-5B: local query reader vs rules

Unit [#1311](https://github.com/LPStruiksma/atlas-gallery/issues/1311), parent [#1264](https://github.com/LPStruiksma/atlas-gallery/issues/1264), goal [#94](https://github.com/LPStruiksma/atlas-gallery/issues/94). Frozen inputs: NLS-5A ([#1310](https://github.com/LPStruiksma/atlas-gallery/issues/1310), rerun [#1367](https://github.com/LPStruiksma/atlas-gallery/issues/1367)). Host-only research: nothing here ships in the APK, no weights, personal media, cloud inference or paid compute. Measured on a 4 vCPU, 15 GB Claude cloud container (Python 3.13, llama-cpp-python 0.3.38, ONNX Runtime 1.31.1), 2026-12-21.

**Verdict: drop the reader as designed; do not build it.** A 1.7B reader's count and negation facets add nothing over the deterministic rules (NLS-2A parse): in all four slice/language cells the paired P@10 change of "reader facets instead of rules" is within ±0.02 and no interval excludes zero. Its English scene phrase lifts Dutch retrieval over plain text (outfit NL P@10 +0.057, interval excludes zero; NLS-0 NL R@50 +0.075) but that is the same ground NLS-2A already covers, and reader plus NLS-2A is not distinguishable from NLS-2A alone anywhere (and is worse on NLS-0 EN nDCG@10, -0.032, interval excludes zero). The cost is a new runtime, a ~1.1 GB model download path and about 3 to 7 s of query time on the S24+ (estimate). The one lead worth a cheap follow-up is Dutch-to-English phrasing of the query, which needs no 1.7B model and is **unmeasured** here.

## What ran

| Item | Value |
|---|---|
| Model | Qwen3 1.7B Q8_0 GGUF, [`model_pins.json`](results/nls5/query_reader/model_pins.json): export repo commit `90862c4b…`, SHA-256 `061b54da…` checked equal to the published digest; base checkpoint commit `70d244cc…`; both repos Apache-2.0 in metadata and the licence files were read (Apache License 2.0 text). Not gated. |
| Runtime | `llama-cpp-python` 0.3.38 (MIT), built from source on the host; numpy, diskcache, Jinja2, typing_extensions as pinned in `model_pins.json`. |
| Why one model | SmolLM3 was not run. One admitted candidate gave a clear first verdict and the same reader would need to clear the same bar; SmolLM3 stays **unmeasured**. |
| Access | The earlier Codex stop (`preflight.json`, `CONNECT tunnel failed, response 403`) did not apply on this host: `huggingface.co`, `storage.googleapis.com` and the Open Images bucket answered; `cdn-lfs.hf.co` still returned 403 but the file came through the xet CDN redirect. |
| Baseline | Rebuilt cold on this host from the pinned sources: `nls0_rankings.json` and `outfit_rankings.json` are byte-identical to the frozen files (SHA-256 `1dd3676a…`, `430661fa…`), so every number below is scored against the same frozen baseline. |
| Decoding | Temperature 0, seed 0, grammar-constrained JSON ([`reader.SCHEMA`](../../tools/visual_search_bench/nls5/query_reader/reader.py)), 4 shots (8 examples EN/NL), instruction and examples frozen; prompt SHA-256 in each readings file. The two-iteration dev log (`readings/dev_iteration*.json`) shows the only prompt change tried (a "group words are count none" line) did not fix the dev miss, so iteration 1 was kept. |

## Reader contract

Per request the model returns `scene` (English visual phrase without the excluded thing), `count_kind`/`count_value`, `negated` (English) plus `negation_span` (words copied from the request), `clothing` (closed list of 31 garments and accessories), `place`, `action`. [`reader.validate`](../../tools/visual_search_bench/nls5/query_reader/reader.py) accepts a facet only on evidence: JSON and schema valid, count in range, negation span is a substring of the request **and** the request has a negation cue (EN/NL), garments in the list, and the scene must not still name the excluded thing. A failed output falls back to the original text and the rule reader; a dropped facet is named in `notes`, never swallowed. `date` was left out of the schema: neither slice has date ground truth, so it is **not evaluable** here. Facets that cannot be checked against Open Images (colour, action, place) are carried in the scene phrase only and are **not evaluable** as separate facets.

## Parser fidelity (hand-written gold, disjoint from the benchmark queries)

Gold is synthetic and written before any output was seen: 4 shot pairs, 4 dev pairs (prompt iteration), 12 held-out pairs scored once after the freeze. Dutch is Dev-written (native check welcome). Small n: read as direction, not precision. Full numbers and raw outputs: [`reader_summary.json`](results/nls5/query_reader/reader_summary.json), [`readings/`](results/nls5/query_reader/readings/).

| Held-out, 24 requests (12 EN, 12 NL) | Reader | Rule reader (`nls2a.parse`) |
|---|---|---|
| Valid output | 23 / 24 | n/a |
| Count exact (kind and value) | 19 / 23 valid | 18 / 24 |
| Negation present or absent correct | 21 / 23 valid | 23 / 24 |
| Negation phrase correct | 3 / 5 | 3 / 3 (EN only; the rule keeps the Dutch noun) |
| Clothing set exact | 19 / 23 valid (precision and recall 0.85) | no clothing facet |

Failures worth knowing: the model sometimes copies the wrong-language span from its examples (twice on the held-out set; the validator dropped the negation, so the rule reader's correct negation was lost on those requests), put "a street without cars" into the scene (caught, fell back), and invented a negation for "Iemand met een bril op." on the benchmark (validator: no cue, dropped). Over all 136 benchmark requests 0 fell back and 2 facets were dropped. Counts are no better than the rules: "children" became exactly 1 on dev (iteration 1).

## Retrieval (macro over queries; same manifests, judgments, ordering and bootstrap as NLS-5A)

Methods were fixed before any number was seen. `scene` and `fuse` change which images the head contains, so candidate recall (positives in the top 100) is reported with them and the fixed-head methods keep the plain pool.

* `plain`, `nls2a`: frozen baseline.
* `reader_2a`: reader count and negation in place of the rules, same plain top-100 and rerank.
* `scene`: cosine with the reader's scene phrase. `fuse`: mean of original-text and scene-phrase cosines. `fuse_2a`: reader count/negation rerank on fuse's top 100.
* Outfit only, `crop_max` on top (the dropped NLS-5A lever): `plain_crop`, `fuse_crop`.

| Slice | Lang | Method | P@10 | R@50 | nDCG@10 | HN error | Cand. recall@100 |
|---|---|---|---|---|---|---|---|
| NLS-0 | EN | plain | 0.4848 | 0.5923 | 0.5185 | 0.2726 | 0.591 |
| | | nls2a | 0.5212 | 0.6001 | 0.5611 | 0.2744 | 0.591 |
| | | reader_2a | 0.5030 | 0.5983 | 0.5441 | 0.2789 | 0.591 |
| | | scene | 0.4727 | 0.5929 | 0.5131 | 0.2752 | 0.584 |
| | | fuse | 0.4727 | 0.5930 | 0.5095 | 0.2741 | 0.598 |
| | | fuse_2a | 0.4970 | 0.6013 | 0.5296 | 0.2801 | 0.598 |
| NLS-0 | NL | plain | 0.4273 | 0.5018 | 0.4548 | 0.3184 | 0.491 |
| | | nls2a | 0.4394 | 0.5212 | 0.4585 | 0.3152 | 0.491 |
| | | reader_2a | 0.4273 | 0.5197 | 0.4562 | 0.3185 | 0.491 |
| | | scene | 0.4485 | 0.5618 | 0.4883 | 0.2872 | 0.574 |
| | | fuse | 0.4394 | 0.5771 | 0.4786 | 0.2937 | 0.554 |
| | | fuse_2a | 0.4455 | 0.5778 | 0.4914 | 0.2956 | 0.554 |
| Outfit | EN | plain | 0.7971 | 0.4259 | 0.7936 | 0.3344 | 0.504 |
| | | nls2a | 0.8171 | 0.4320 | 0.8272 | 0.3284 | 0.504 |
| | | reader_2a | 0.8229 | 0.4359 | 0.8268 | 0.3254 | 0.504 |
| | | scene | 0.7829 | 0.4248 | 0.7846 | 0.3343 | 0.514 |
| | | fuse | 0.7914 | 0.4283 | 0.7940 | 0.3336 | 0.512 |
| | | fuse_2a | 0.8257 | 0.4396 | 0.8354 | 0.3243 | 0.512 |
| | | plain_crop | 0.7771 | 0.4296 | 0.7775 | 0.3338 | 0.504 |
| | | fuse_crop | 0.7800 | 0.4349 | 0.7858 | 0.3319 | 0.512 |
| Outfit | NL | plain | 0.7200 | 0.3844 | 0.7223 | 0.3574 | 0.445 |
| | | nls2a | 0.7714 | 0.3994 | 0.7833 | 0.3501 | 0.445 |
| | | reader_2a | 0.7714 | 0.4036 | 0.7808 | 0.3471 | 0.445 |
| | | scene | 0.7114 | 0.3956 | 0.7129 | 0.3623 | 0.460 |
| | | fuse | 0.7771 | 0.4049 | 0.7778 | 0.3507 | 0.475 |
| | | fuse_2a | 0.7886 | 0.4171 | 0.8048 | 0.3412 | 0.475 |
| | | plain_crop | 0.7000 | 0.3901 | 0.7036 | 0.3560 | 0.445 |
| | | fuse_crop | 0.7429 | 0.4072 | 0.7468 | 0.3500 | 0.475 |

`plain_crop` reproduces the NLS-5A crop numbers exactly (0.7771 EN, 0.7000 NL). Hard-negative error with denominators by query kind and language is in `retrieval.json` (`runs.*.macro.hn_err_by_kind`); on Outfit nearly every hard negative has one crux kind, so the split is thin.

Paired P@10 delta with 95% bootstrap interval over queries (seed 5, 10,000 resamples), improved / regressed / equal queries, and the nDCG@10 delta:

| Slice | Lang | Comparison | P@10 delta [95%] | Imp/Reg/Eq | nDCG@10 delta [95%] |
|---|---|---|---|---|---|
| NLS-0 | EN | reader_2a vs nls2a | -0.018 [-0.042, +0.003] | 1/4/28 | -0.017 [-0.047, +0.009] |
| NLS-0 | EN | fuse vs plain | -0.012 [-0.033, +0.009] | 3/8/22 | -0.009 [-0.025, +0.007] |
| NLS-0 | EN | fuse_2a vs nls2a | -0.024 [-0.051, +0.003] | 4/9/20 | -0.032 [-0.063, -0.002] |
| NLS-0 | NL | reader_2a vs nls2a | -0.012 [-0.033, +0.003] | 1/3/29 | -0.002 [-0.024, +0.019] |
| NLS-0 | NL | scene vs plain | +0.021 [-0.042, +0.088] | 15/10/8 | +0.034 [-0.034, +0.102] |
| NLS-0 | NL | fuse vs plain | +0.012 [-0.024, +0.051] | 9/7/17 | +0.024 [-0.011, +0.062] |
| NLS-0 | NL | fuse_2a vs nls2a | +0.006 [-0.036, +0.058] | 7/9/17 | +0.033 [-0.010, +0.084] |
| Outfit | EN | reader_2a vs nls2a | +0.006 [-0.014, +0.029] | 2/1/32 | -0.000 [-0.022, +0.019] |
| Outfit | EN | fuse vs plain | -0.006 [-0.026, +0.014] | 5/6/24 | +0.000 [-0.015, +0.015] |
| Outfit | EN | fuse_2a vs nls2a | +0.009 [-0.020, +0.043] | 5/4/26 | +0.008 [-0.020, +0.037] |
| Outfit | NL | reader_2a vs nls2a | +0.000 [-0.017, +0.017] | 2/2/31 | -0.003 [-0.014, +0.009] |
| Outfit | NL | fuse vs plain | +0.057 [+0.014, +0.100] | 16/7/12 | +0.056 [+0.013, +0.100] |
| Outfit | NL | fuse_2a vs nls2a | +0.017 [-0.017, +0.054] | 11/8/16 | +0.021 [-0.013, +0.056] |
| Outfit | EN | fuse_crop vs plain_crop | +0.003 [-0.017, +0.020] | 5/3/27 | +0.008 [-0.006, +0.023] |
| Outfit | NL | fuse_crop vs plain_crop | +0.043 [+0.003, +0.086] | 17/8/10 | +0.043 [+0.007, +0.082] |
| Outfit | NL | fuse_crop vs fuse | -0.034 [-0.069, -0.003] | 3/10/22 | -0.031 [-0.067, -0.000] |

All paired rows (including `*_vs_plain`, `fuse_2a vs fuse`) are in `retrieval.json`.

## Reading

* **Standalone reader.** Count and negation from the model are not better than the regexes (fidelity above) and do not beat them in retrieval. Where it differs from the rules it is as likely to lose a correct rule negation (EN "with no people": the model copied a span from another language and the validator dropped it, so the NLS-2A negation did not fire, P@10 0.5 to 0.2 on that query) as to add something.
* **A scene phrase cannot negate.** For "church with no people" the scene is "the inside of a church"; SigLIP still ranks the people shots high (hard negatives in the top 10: 0.8, same as plain). Only the NLS-2A rerank moves them, so the reader can only matter through count and negation, where it is not better than the rules.
* **Dutch.** The English scene phrase does help Dutch queries, mostly through candidate recall (NLS-0 NL R@100 0.49 to 0.55 to 0.57, outfit NL 0.445 to 0.475). Over NLS-2A the gain disappears into the noise. NLS-0 and Outfit share one SigLIP 2 text tower that is already multilingual, so the remaining Dutch gap is small.
* **Reader plus crop.** The crop lever stays dropped: `fuse_crop` beats `plain_crop` in Dutch only by recovering the fuse gain, and is below `fuse` itself (-0.034 [-0.069, -0.003]). (An earlier draft also scored crop on top of the NLS-2A order; it is the same set as `fuse_crop`, because `crop_max` re-orders the whole pool, so it was removed rather than reported twice.)
* **Candidate generation.** `scene` and `fuse` change the pool (recall columns); a fixed-head reader like `reader_2a` cannot, by construction.

## Cost, model size and licence

* Host (4 vCPU, 2 threads, shared host): median 7.7 s, p90 15.4 s, max 26.1 s per request; median 812 prompt tokens, 56 generated. Host timings include no prefix cache and contention with a parallel image job, so treat them as an upper bound.
* **S24+ estimate, not a measurement.** Assumptions: int4 weights about 1.1 GB, about 1.6 GB RAM, decode 9 to 18 tokens/s ([LLM-0](LLM_0_FEASIBILITY.md)), the fixed 800-token prompt KV-cached so only the request is prefilled: median 3.1 to 6.2 s, p90 3.4 to 6.9 s per search. **No indexing cost**: this is query time only and must not be costed per photo. A new inference runtime dependency and a model download path are each owner decisions (protected Gradle file; OD-1 does not cover language models).
* No claim about device speed, quality of the scene phrases as captions, or Dutch quality beyond the two benchmark slices.

## Limitations

Single prompt, single model, greedy decode (n=68 queries per language; intervals above show how little it can resolve). Only two benchmark queries contain a negation (`no_people_church`, `beach_no_people`), so negation gains are **not evaluable** here beyond that; colour, action and place facets have no ground truth in Open Images; Dutch is Dev-written; gold facets are small and synthetic; the host is a cloud VM, not a phone. A larger model or a tuned prompt could do better; this run shows a naive 1.7B reader does not clear the rules.

## Reproduce

```bash
tools/visual_search_bench/nls5/baseline/run_nls5a.sh        # once: NLS-5A cache and frozen baseline (about 90 min cold)
tools/visual_search_bench/nls5/query_reader/run_nls5b.sh    # about 40 min
python3 -m unittest discover -s tools/visual_search_bench/nls5/query_reader
```

Results: `docs/visual-search/results/nls5/query_reader/` (`retrieval.json`, `reader_summary.json`, `model_pins.json`, `readings/` with every raw model output and validator note; `preflight.json` is the earlier Codex stop, kept as history). Nothing here runs in CI beyond the offline unit tests; no media, weights or personal data are committed.
