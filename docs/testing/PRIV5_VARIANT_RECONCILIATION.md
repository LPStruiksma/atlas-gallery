# PRIV-5A-V · Variant reconciliation of the 46 HTTP-404 rows

Supplements the immutable [bootstrap preservation report](PRIV5_BOOTSTRAP_EVIDENCE.md)
for [#1308](https://github.com/LPStruiksma/atlas-gallery/issues/1308) (Refs only).
Evidence only. No hash is accepted into any verification metadata, verification
stays off, [#1240](https://github.com/LPStruiksma/atlas-gallery/issues/1240) stays held.
Gradle generation, the archived comparator, the hosted job and any workflow were not rerun.

| Artifact | SHA-256 |
| --- | --- |
| `priv5-variant-evidence.zip` (durable archive) | `8b2c0008c36911998d165a92db67e6d8942d8ecd71ab8d03f1a422d2c5680adb` |
| `priv5-bootstrap-evidence.zip` (frozen, verified before use) | `a2a5d54600a1ee7609767ed0429a62dca10bf8afbadc086085d5363debd22fa1` |
| `priv5-candidate-verification-metadata.xml` (frozen, verified) | `a454a273b9219cb26b25f0de6207053161ce7176910932ae9af44a3bc9aad281` |
| `priv5_provenance_probe.py` (frozen comparator, verified) | `2c535b21fe62b083cefa9dd43057639c9c5f01a3344fa8cf0c9e584243c06126` |

Run source: atlas-gallery `main` `c9c4eb3d4bceaee2b3cdbd2c14e4f0b12261e0e9`, Python 3.14.4, Linux x86_64,
credential-free, no proxy, no Gradle cache. Hosts: only `probe.HOSTS`
(`dl.google.com`, `repo.maven.apache.org`, `repo1.maven.org`, `plugins.gradle.org`); no new origin, no mirror.

## Operation

`python3 -I docs/testing/priv5_variant_reconciliation.py acquire <dir>`, then `pack <dir> <zip>`.
1. Verify the three frozen hashes; read `provenance.jsonl` (one-based row index) and check
   it row-for-row against the XML.
2. Row set = rows with status unverified and every attempt HTTP 404: **46 rows (42 AAR, 4 JAR)**,
   each with a matched same-coordinate `.module` row. Kotlin rows 1112 and 1114 carry 301s and are outside it.
3. Fetch the `.module` from the canonical roots; it counts only if its bytes equal the frozen matched module hash.
4. Bind coordinate and XML name to `variants[].files[]` (`name`, `url`, `sha256`) and variant attributes.
   One logical name bound to one identical (url, sha256) in several variants is one binding; differing
   url/digest, or no variant naming it, is unresolved. A component that is a Gradle published-at redirect
   to the root module (`component.url` = `../../<root>/<ver>/<root>-<ver>.module`) is accepted and noted
   (this is how every `*-android` module is published); any other component identity is refused.
5. Resolve the declared url inside `<root>/<group path>/<module>/` only. `../<other version>/<file>` is a recorded
   sibling-version binding; anything above, into another module, off-host, encoded or deeper is a path escape (unresolved).
   Every redirect hop and the final URL must be canonical before credit.
6. Digest order: (a) module `files[].sha256`; (b) independently retrieved canonical bytes when the module has none;
   (c) same-origin `.sha256` sidecar as a recorded extra. Any disagreement is unresolved with both values.
7. Compare with the frozen candidate: match / mismatch / unresolved.

## Result

| Result | Rows |
| --- | ---: |
| match | 46 |
| mismatch | 0 |
| unresolved | 0 |

- 44 rows (all AARs and the two Roborazzi JARs) decide by the module's own `files[].sha256`; the sidecar, where served, agreed.
- Guava rows **697** and **700** carry no module digest. Descriptor evidence: row 697 is bound in
  `jreApiElements`/`jreRuntimeElements` to `../33.3.1-jre/guava-33.3.1-jre.jar`; row 700 in
  `androidApiElements`/`androidRuntimeElements` to `../33.7.2-android/guava-33.7.2-android.jar`. Both are
  recorded as sibling-version bindings and settled by canonical bytes, which equal the frozen candidate.
- 12 module requests to `dl.google.com` returned 404 (Central coordinates) before the right host answered; no 429 occurred this run.
  Every attempt, status, redirect chain and error is in `transcript.jsonl`.

Against the original inventory (1,301 match / 0 mismatch / 48 unverified), these 46 rows are
**reconciled as evidence**: 1,347 matched, 0 mismatched, 2 unverified remain (the Kotlin rows). This is
evidence for Review, not provenance acceptance.

## Archive (`priv5-variant-evidence.zip`)

`report.jsonl` (one row per `provenance.jsonl` index: coordinate, XML name, variants, declared url, resolved url,
redirect chain, module hash check, digest source, result, reason), `transcript.jsonl` (all requests),
`run.json` (commands, versions, source SHA, roots, frozen hashes), `acquisition-transcript.log`,
`modules/` and `binaries/` (byte-exact), `sidecars/`.

Offline re-check without refetching: `python3 -I docs/testing/priv5_variant_reconciliation.py verify docs/testing/priv5-variant-evidence.zip`
re-authenticates every module against the frozen XML hash, re-derives each binding and result from archived bytes (0 discrepancies recorded).

## Still unresolved, no provenance acceptance

- Kotlin compiler rows 1112 and 1114 (noncanonical GitHub redirects).
- The 441 cache-only POM verification requirements.
- AAPT2 Mac architecture coverage (arm64 / x86_64).
- Device-time UTP, runner and baseline-profile dependencies.

## Dependency-pin drift (separate from the frozen source)

Frozen source main `e099b593` → `c9c4eb3d`: `build.gradle.kts` and `app/build.gradle.kts` changed (+92/−5), but none of the
changed lines is a dependency or plugin version. No pin drift found in the root, app, baselineprofile or settings files.
The candidate XML was generated before those edits; a fresh generation would be a separate operation.

## Proof

`node --test test/additive-regressions/priv5-variant-reconciliation-1308.mjs` runs 30 offline fixtures through the real code
(valid alias, Guava sibling, ambiguous, absent, descriptor and binary mismatch, malformed, missing evidence, path escape,
noncanonical redirect, 429 fallback, sidecar disagreement, offline tamper detection), re-derives the row set from the frozen
ZIP, and runs the offline archive re-check. Independent Review of the evidence is still required.
