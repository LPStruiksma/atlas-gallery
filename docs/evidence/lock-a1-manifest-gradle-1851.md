# LOCK-A1 · Manifest/Gradle consequence classification audit (2026-12-11)

Work item: [atlas-gallery#1851](https://github.com/LPStruiksma/atlas-gallery/issues/1851). Owner approved the *narrowing principle* at [autodev#2229](https://github.com/LPStruiksma/autodev/issues/2229#issuecomment-7604222934), **not** any specific protected config merge. This is a proof of the current gate and a negative readiness finding, not a proposal to remove it.

## Trusted-main source and current effective gate

Reviewed `LPStruiksma/autodev` **main**:

- [bin/autodev-protected-paths.mjs](https://github.com/LPStruiksma/autodev/blob/main/bin/autodev-protected-paths.mjs) `classify()` computes an `explicit` set from `unconditionalHumanOnlyPaths`, `promotion.humanMergePaths`, `authority.forbiddenPaths` and platform floors. An explicit hit wins over a `semanticAuthoritySensitivePaths` hit, producing `PATH_PROTECTED`.
- Its `judgeSemantic()` dispatches only `.autodev/project.json`, `.github/workflows/*.yml` and `.github/actions/**` to consequence rules. All other semantic paths produce `HUMAN_MERGE` with rule `semantic-path-without-consequence-rule`.
- [src/software/promotion/authority-sensitive-change.mjs](https://github.com/LPStruiksma/autodev/blob/main/src/software/promotion/authority-sensitive-change.mjs) handles project-manifest authority mutations, not Android manifest or Gradle semantics. [bin/autodev-merge-join-check.mjs](https://github.com/LPStruiksma/autodev/blob/main/bin/autodev-merge-join-check.mjs) governs the actual merge; standalone tests cannot substitute for its exact-base/head verdict.

The live [ATLAS tenant config](https://github.com/LPStruiksma/atlas-gallery/blob/main/.autodev/project.json) includes **both** `app/build.gradle.kts` and `app/src/main/AndroidManifest.xml` in `unconditionalHumanOnlyPaths`, `semanticAuthoritySensitivePaths`, `promotion.humanMergePaths`, `promotion.authoritySensitivePaths` and `evaluationCanaryFrozenPaths`. The simultaneous semantic listing **does not** create a routine exception. Removing the unconditional and promotion entries alone would *not* yield a trustworthy routine classifier: these paths would enter the unsupported semantic branch and still require human merge.

## Immutable synthetic consequence matrix

The [additive regression](../../test/additive-regressions/lock-a1-manifest-gradle-1851.mjs) asserts the **real policy** in the repository and records immutable before/after examples. Desired outcomes below are **requirements for a future, independently tested classifier**; they are *not* claims of current classification or executable semantic proof.

| Synthetic change | Desired consequence | Current effective gate |
| --- | --- | --- |
| App icon reference in Android manifest | routine, when truly resource-only | PATH_PROTECTED |
| New `uses-permission` | owner merge | PATH_PROTECTED |
| `android:exported` false → true | owner merge | PATH_PROTECTED |
| Resource/build-feature-only Gradle setting | routine if proven behavior-neutral | PATH_PROTECTED |
| `testImplementation` only | routine if resolved to test scope | PATH_PROTECTED |
| Release `signingConfig` selection | owner merge | PATH_PROTECTED |
| New production HTTP client `implementation` | owner merge | PATH_PROTECTED |
| Unknown sensitive manifest directive | evidence required, never silent routine | PATH_PROTECTED |

A reliable classifier must parse and compare **actual base/head Android manifest and Gradle Kotlin DSL consequences**, including application manifest merger inputs and resolved configurations; a keyword/regex check alone would miss aliases, plugins, indirect values, product flavors and exported defaults. It must distinguish production vs test configurations, effective component export and permissions, release signer/identity and production network access, with unknown-sensitive inputs returning evidence required. It must integrate into trusted **AutoDev main**'s protected-path checker and exact-head join, not a tenant-side self-attestation. End-to-end positive and noisy-input tests against that implementation are **missing**.

## Boundaries left unchanged

No edit was made to `.autodev/project.json` or platform rules. The regression explicitly checks preservation of:

- `candidateHardWriteDenied` (including `.github/**`, `.autodev/**` and `eval/held-out/**`), `candidateHardReadDenied`, `evaluationCanaryFrozenPaths`;
- `tenantLocalNarrowing.candidateExecutionBoundary=narrow-only` and `platformHardFloorOverride=forbidden`;
- release signer paths, credential restrictions, independent Review, CI requirement, and no direct protected branch write.

## Verdict and follow-on

**NOT PROVEN — keep both unconditional manifest/Gradle locks.** The current classifier correctly protects all eight categories but cannot differentiate safe routine cases. The synthetic matrix is a regression against accidental permission widening and a specification for the *missing* enforcement; it is not the positive green/owner-gated semantic split requested for lock removal. A follow-on AutoDev classifier unit and its exact-head CI must demonstrate that split before Strategy considers the separate, owner-merged ATLAS config PR. Never weaken candidate execution boundaries or evaluation freeze as collateral changes.

Verification: test is automatically discovered by `autodev-ci.yml`'s `node --test test/additive-regressions/*.mjs` glob; exact-head CI status must be read from the resulting PR. No local Node or Gradle commands were run by this ChatGPT seat.
