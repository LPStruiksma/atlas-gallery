# PRIV-5A-R · Frozen bootstrap evidence

**Incomplete.** Gradle succeeded. The hosted probe failed its completion check.
No hashes are accepted here. The XML and comparator are inert evidence under
`docs/testing/`. Do not install the XML or rerun the probe.

- [Source main](https://github.com/LPStruiksma/atlas-gallery/commit/e099b593335c9a4e9c135585379334bb5143e466) `e099b593335c9a4e9c135585379334bb5143e466`
- [Carrier #1449](https://github.com/LPStruiksma/atlas-gallery/pull/1449) head `8b845a0bcd0bd761b55472694abf198e731c7817` ([original source](https://github.com/LPStruiksma/atlas-gallery/blob/8b845a0bcd0bd761b55472694abf198e731c7817/scripts/dev/priv5_provenance_probe.py))
- [Run 47365939013](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47365939013) · [Job 145155609798](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47365939013/job/145155609798) · [Artifact 15857642771](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47365939013/artifacts/15857642771) expires 2027-03-04T15:32:26Z.

| Preserved file | SHA-256 of exact bytes |
| --- | --- |
| `priv5-bootstrap-evidence.zip` | `a2a5d54600a1ee7609767ed0429a62dca10bf8afbadc086085d5363debd22fa1` |
| `priv5-candidate-verification-metadata.xml` | `a454a273b9219cb26b25f0de6207053161ce7176910932ae9af44a3bc9aad281` |
| `priv5_provenance_probe.py` | `2c535b21fe62b083cefa9dd43057639c9c5f01a3344fa8cf0c9e584243c06126` |

The downloaded ZIP is unchanged (1,029,289 bytes, 15 files, CRCs checked).
Inspection found build and synthetic test evidence only. Signing references in
`source.txt` are variable names. No credentials or private content were found.
The XML is copied from `atlas-gallery/atlas-gallery/gradle/verification-metadata.xml`
inside the ZIP. All other member names below are relative to `_temp/priv5-evidence/`.

## What ran

`source.txt`, `sdk.log`, `gradle-setup.log`, `java.log` and `python.log` record setup.
`probe.log` preserves the commands, version output, tests and summary.
The probe reused `gradle.log` for the build after printing the version.
`gradle.log` ends with a successful build in 16m 1s. `tasks.json` records exit 0.

| Requested task | Recorded outcome |
| --- | --- |
| `:app:testDebugUnitTest` | executed (three task headers in one invocation) |
| `:app:assembleDebug` | executed |
| `:app:assembleDebugAndroidTest` | executed |
| `:app:assembleRelease` | executed |
| `:app:assembleNonMinifiedRelease` | executed |
| `:baselineprofile:assembleNonMinifiedRelease` | executed |

`probe.log` lines 1–5 record all five synthetic checks with expected outcomes.
A wrong digest gave `mismatch`. Missing digest and bytes, malformed digest,
and noncanonical final URL each gave `unverified`. Missing digest with matching
fallback bytes gave `match`. These fixtures are separate from the candidate counts.

Neither `:app:connectedDebugAndroidTest` nor `:app:generateBaselineProfile` ran.
Device-time UTP, runner and profile dependencies remain unproven.

## Read-only reconciliation

`candidate-sha256.txt` records the XML digest. `summary.json` and
`provenance.jsonl` report **1,301 match / 0 mismatch / 48 unverified** across
1,349 entries. Matches comprise 445 modules, 377 POMs, 374 JARs and 105 AARs.
The 48 rows have empty `observed` arrays. Each row retains candidate hashes and
the full `attempts` array with URLs, final URLs, modes, statuses and raw errors.

### 46 rows with only HTTP 404

`metadata_rows` reads the XML artifact name. `compare` passes it directly to
`artifact_path` under the component version. It never reads a variant's
`files[].url`. Each row below has six `<HTTPError 404: 'Not Found'>` results
for the digest and bytes at Google Maven, Central and the Gradle Plugin Portal.

The path discrepancy explains why these requests missed the downloads in
`gradle.log`. For 42 AARs and two Roborazzi JVM JARs the download uses
`<module>-<version>.<extension>` in the same directory. The candidate uses
a logical name, sometimes ending in `-release`. For the two Guava JARs the
filename agrees but the download directory changes.

- Row 697 points to the JRE file under `33.3.1-android`. Gradle downloaded it
  under `33.3.1-jre`. Row 698 there has the same candidate digest and matched.
  Only the JRE coordinate has that cache key. Row 695 is the separate Android JAR.
- Row 700 points to the Android file under `33.7.2-jre`. Its cache key uses
  that version, while Gradle downloaded it under `33.7.2-android`.

All 46 have a matched same-coordinate module. The archive contains paths and
download records, without the descriptor bodies or variant selection trace.
These observations support a variant URL explanation but cannot authenticate
the mapping or transfer a match across coordinates.

Line numbers are one-based. The first column indexes `provenance.jsonl`.
The last indexes `gradle.log` downloads for the candidate POM, module and
corresponding binary respectively, including the sibling downloads above.

| Row | Candidate group:module:version | XML name | POM / module / binary |
| ---: | --- | --- | --- |
| 49 | androidx.benchmark:benchmark-traceprocessor-android:1.5.0 | benchmark-traceprocessor.aar | 2838 / 2839 / 3106 |
| 63 | androidx.compose.animation:animation-android:1.11.2 | animation.aar | 5106 / 5107 / 5633 |
| 68 | androidx.compose.animation:animation-core-android:1.11.2 | animation-core.aar | 5148 / 5149 / 5632 |
| 77 | androidx.compose.foundation:foundation-android:1.11.2 | foundation.aar | 5055 / 5056 / 5645 |
| 84 | androidx.compose.foundation:foundation-layout-android:1.11.2 | foundation-layout.aar | 5114 / 5115 / 5640 |
| 89 | androidx.compose.material:material-icons-core-android:1.7.8 | material-icons-core-release.aar | 4625 / 4626 / 5272 |
| 94 | androidx.compose.material:material-icons-extended-android:1.7.8 | material-icons-extended-release.aar | 3043 / 3044 / 5269 |
| 99 | androidx.compose.material:material-ripple-android:1.11.0 | material-ripple.aar | 4627 / 4628 / 5627 |
| 104 | androidx.compose.material3:material3-android:1.4.0 | material3.aar | 3045 / 3046 / 5262 |
| 111 | androidx.compose.runtime:runtime-android:1.11.2 | runtime.aar | 5146 / 5147 / 5727 |
| 116 | androidx.compose.runtime:runtime-annotation-android:1.11.2 | runtime-annotation.aar | 5168 / 5169 / 5724 |
| 127 | androidx.compose.runtime:runtime-retain-android:1.11.2 | runtime-retain.aar | 5118 / 5119 / 5730 |
| 135 | androidx.compose.runtime:runtime-saveable-android:1.11.2 | runtime-saveable.aar | 5162 / 5163 / 5737 |
| 143 | androidx.compose.ui:ui-android:1.11.2 | ui.aar | 5120 / 5121 / 6065 |
| 148 | androidx.compose.ui:ui-geometry-android:1.11.2 | ui-geometry.aar | 5150 / 5151 / 5660 |
| 155 | androidx.compose.ui:ui-graphics-android:1.11.2 | ui-graphics.aar | 5152 / 5153 / 5653 |
| 164 | androidx.compose.ui:ui-test-android:1.11.2 | ui-test.aar | 8705 / 8706 / 8728 |
| 169 | androidx.compose.ui:ui-test-junit4-android:1.11.2 | ui-test-junit4.aar | 8695 / 8696 / 8722 |
| 177 | androidx.compose.ui:ui-text-android:1.11.2 | ui-text.aar | 5142 / 5143 / 5672 |
| 184 | androidx.compose.ui:ui-unit-android:1.11.2 | ui-unit.aar | 5154 / 5155 / 5648 |
| 191 | androidx.compose.ui:ui-util-android:1.11.2 | ui-util.aar | 5144 / 5145 / 5667 |
| 281 | androidx.lifecycle:lifecycle-runtime-android:2.9.4 | lifecycle-runtime-release.aar | 4654 / 4655 / 6058 |
| 286 | androidx.lifecycle:lifecycle-runtime-compose-android:2.9.4 | lifecycle-runtime-compose-release.aar | 4642 / 4643 / 6059 |
| 297 | androidx.lifecycle:lifecycle-runtime-ktx-android:2.9.4 | lifecycle-runtime-ktx.aar | 5041 / 5042 / 5742 |
| 307 | androidx.lifecycle:lifecycle-viewmodel-android:2.9.4 | lifecycle-viewmodel-release.aar | 5047 / 5048 / 5699 |
| 312 | androidx.lifecycle:lifecycle-viewmodel-compose-android:2.9.4 | lifecycle-viewmodel-compose-release.aar | 5049 / 5050 / 6060 |
| 326 | androidx.lifecycle:lifecycle-viewmodel-savedstate-android:2.9.4 | lifecycle-viewmodel-savedstate-release.aar | 5051 / 5052 / 5769 |
| 374 | androidx.room:room-runtime-android:2.7.0 | room-runtime-release.aar | 4603 / 4604 / 6092 |
| 384 | androidx.savedstate:savedstate-android:1.4.0 | savedstate.aar | 5166 / 5167 / 5709 |
| 390 | androidx.savedstate:savedstate-compose-android:1.4.0 | savedstate-compose.aar | 5122 / 5123 / 5719 |
| 404 | androidx.sqlite:sqlite-android:2.5.0 | sqlite-release.aar | 5029 / 5030 / 6143 |
| 407 | androidx.sqlite:sqlite-framework-android:2.5.0 | sqlite-framework-release.aar | 5031 / 5032 / 6138 |
| 456 | androidx.test.uiautomator:uiautomator-shell-android:2.4.0 | uiautomator-shell.aar | 2871 / 2872 / 3126 |
| 488 | androidx.window:window-core-android:1.5.0 | window-core.aar | 4681 / 4682 / 5811 |
| 697 | com.google.guava:guava:33.3.1-android | guava-33.3.1-jre.jar | 4043 / 4047 / 767 |
| 700 | com.google.guava:guava:33.7.2-jre | guava-33.7.2-android.jar | 8587 / 8591 / 16255 |
| 804 | io.coil-kt.coil3:coil-android:3.5.0 | coil.aar | 4343 / 4344 / 5240 |
| 807 | io.coil-kt.coil3:coil-compose-android:3.5.0 | coil-compose.aar | 2990 / 2991 / 5231 |
| 810 | io.coil-kt.coil3:coil-compose-core-android:3.5.0 | coil-compose-core.aar | 4347 / 4348 / 5243 |
| 817 | io.coil-kt.coil3:coil-core-android:3.5.0 | coil-core.aar | 3096 / 3097 / 5244 |
| 831 | io.github.takahirom.roborazzi:roborazzi-core-android:1.79.0 | roborazzi-core.aar | 8630 / 8631 / 8707 |
| 833 | io.github.takahirom.roborazzi:roborazzi-core-jvm:1.79.0 | roborazzi-core-jvm.jar | 569 / 570 / 698 |
| 838 | io.github.takahirom.roborazzi:roborazzi-painter-jvm:1.79.0 | roborazzi-painter-jvm.jar | 8626 / 8627 / 16560 |
| 941 | me.saket.telephoto:annotations-android:0.19.0 | annotations-release.aar | 12353 / 12354 / 12390 |
| 944 | me.saket.telephoto:sub-sampling-image-android:0.19.0 | sub-sampling-image-release.aar | 12317 / 12318 / 12399 |
| 947 | me.saket.telephoto:zoomable-android:0.19.0 | zoomable-release.aar | 12336 / 12337 / 12355 |

### Two Kotlin redirects

| Row | Coordinate | Central download line in `gradle.log` |
| ---: | --- | ---: |
| 1112 | org.jetbrains.kotlin:kotlin-compiler-embeddable:2.4.0 | 20939 |
| 1114 | org.jetbrains.kotlin:kotlin-compiler-embeddable:2.4.10 | 4478 |

For each version V the file is `kotlin-compiler-embeddable-V.jar`.
Both rows record 404, 404, 404, 301, 404, 301 in order. All three digest
requests and Google's byte request returned 404. Central and Portal byte
requests hit `CanonicalRedirect`'s refusal at
`https://github.com/JetBrains/kotlin/releases/download/vV/kotlin-compiler-embeddable-V.jar`.
The exact `Noncanonical redirect` exceptions are in attempts 4 and 6 of each
JSONL row. GitHub remains outside `HOSTS`. Neither redirect proves the bytes.

### 441 POMs outside the XML

`resolved-cache-files.txt` lists 1,789 paths. Drop only the cache digest
directory and compare (group, module, version, filename) with the XML.
The 441 extra keys are listed verbatim in `cache-files-not-in-candidate.txt`
(lines 1–441, one distinct coordinate per line) and in `summary.json`.
The reverse difference is Guava row 697 alone.

For each listed path, convert dots in the group to slashes and remove the
cache digest directory. That suffix and its `.module` counterpart each occur
once as downloads in `gradle.log`, POM first (292 Google, 149 Central).
Every coordinate has a matched module in the XML. Grouping XML entries by
these exact coordinates gives 191 with only the module, 111 with one AAR,
138 with one JAR and one with two JARs, each alongside the module where present.
These are **paired descriptors with unresolved verification requirements**.
The order is consistent with POM discovery followed by Gradle module metadata.
It cannot establish which POM fields or redirection markers Gradle consumed,
or whether strict verification requires each POM. No comparator attempt
exists for these omitted POMs. Cache directory names supply no trusted SHA-256.

### Mac coverage

`mac-classifiers.jsonl` line 1 retains listings for
`com.android.tools.build:aapt2:8.13.2-14304508`. Lines 2–8 record only 404s
for seven architecture-specific guesses. Line 9 records one canonical byte
and published digest match for `aapt2-8.13.2-14304508-osx.jar`, separate
from the XML counts. Neither arm64 nor x86_64 support is established.
No Mac execution or absence of other published variants follows from this scan.

## Proposed follow-up only

Keep [#1308](https://github.com/LPStruiksma/atlas-gallery/issues/1308) and
[#1240](https://github.com/LPStruiksma/atlas-gallery/issues/1240) held.
Only [#1458](https://github.com/LPStruiksma/atlas-gallery/issues/1458) concerns preservation.
Require independent Review of the durable copies and applicable exact-head CI.
Close #1449 unmerged only after independently reviewed preservation is durable.

No fresh acquisition until Strategy packages a distinct reviewed operation.

1. Limit variant work to the 46 rows above. Independently authenticate canonical
   module metadata, bind component, selected attributes and file name to the
   declared URL, and validate resolved paths and redirect hops against approved
   origins. Require explicit evidence for each Guava sibling. Compare independently
   authenticated published digests or separately obtained canonical bytes with the
   candidate, retaining every attempt. Leave ambiguous or conflicting results open.
2. Seek independently authenticated publisher evidence for just the two Kotlin
   JARs within existing trust boundaries. Stop unresolved if unavailable.
3. For the 441 pairs, trace descriptor choice and strict verification behavior
   per coordinate in isolation. Authenticate required POM bytes independently.
   Document evidence for any exclusions and retain unknowns.
4. Separately establish AAPT2 payload architectures and native execution on
   arm64 and x86_64 Macs. Track device-test and profile execution dependencies
   separately. None of these checks authorizes activation.
