# PRIV-5A — bounded Gradle checksum bootstrap evidence probe

Tracking: #1308; consumer #1240 (spec rev 2).

## Result

**Stopped after the one permitted concrete acquisition attempt.** The Android
command-line-tools download returned HTTP 403, so setup failed before Gradle
8.13 could be installed or invoked. The setup output was captured before the
environment was evaluated; evaluation was correctly not run. Consequently no
dependency was resolved, no candidate verification metadata or artifact
inventory exists, and no canonical-byte comparison could honestly be made.

This is failure evidence, not authenticated provenance evidence. Nothing in
this probe activates dependency verification or changes a build, workflow,
signing, release, or protected file. The requested standalone comparator was
not landed under `scripts/dev/` (the trusted apply boundary excludes it), and
was not created or run in disposable storage: the instruction to stop after a
failed setup/acquisition attempt took effect before artifacts existed. Thus
there is no comparator source or synthetic-mismatch result to report. Strategy
must arrange a new bounded seat attempt if that evidence remains required.

## Exact revision and disposable state

* Required and observed source HEAD:
  `90fd3fd3291f7b568fe194d00684a17fcabe11cc`.
* Observed parent/source-main revision:
  `0247b5abac593aafbbdc95c6afba9fd2b917f661`.
* Disposable detached checkout:
  `/tmp/priv5a-1308-seat-record.sQXiC7/checkout`.
* Disposable Android SDK:
  `/tmp/priv5a-1308-seat-record.sQXiC7/android-sdk`.
* Disposable Gradle user home/cache:
  `/tmp/priv5a-1308-seat-record.sQXiC7/gradle-home`.
* Raw seat record directory:
  `/tmp/priv5a-1308-seat-record.sQXiC7`. Its complete credential-free material
  relevant to the failure is reproduced below so the record does not depend on
  temporary-seat retention.
* `/dev/kvm`: absent. No emulator was started or claimed.

The live `LPStruiksma/autodev` rulebook requested by `AGENTS.md` could not be
retrieved in this environment. The exact attempted command and complete output
were:

```text
$ git clone -q --depth=1 https://github.com/LPStruiksma/autodev.git "$tmp"
fatal: unable to access 'https://github.com/LPStruiksma/autodev.git/': CONNECT tunnel failed, response 403
```

The repository-local `AGENTS.md` was read. No local copy of
`docs/agents/codex-wake.md`, `roles/dev.md`, `memory/INDEX.md`,
`docs/agents/standing-rules.md`, or `memory/tenant-atlas-native.md` was present.

## Pins and intended task union

The attempted runtime pin was JDK 17 (`JAVA_HOME` shown in the raw record).
The requested Gradle pin was 8.13; it was not installed or run because setup
failed first. Repository declarations target Java/Kotlin JVM 17, Android
compile/target SDK 36, build-tools 36.0.0, and Linux command-line tools
`commandlinetools-linux-13114758_latest.zip`.

Inventory of actual current workflow/setup Gradle task commands at the exact
revision (duplicate task sets retained where they operate on distinct trees):

```text
scripts/dev/seat-android-setup.sh:
  gradle :app:testDebugUnitTest :app:assembleDebug --no-daemon
.github/workflows/build-apk.yml:
  gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace
.github/workflows/media-probe-ci.yml:
  gradle :app:assembleDebug --no-daemon --stacktrace
.github/workflows/p0-cloud-g3.yml:
  gradle -p source-v3 :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
  gradle -p source-v4 :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
.github/workflows/baseline-profile.yml:
  gradle :app:assembleNonMinifiedRelease :baselineprofile:assembleNonMinifiedRelease --no-daemon --stacktrace
  gradle :app:generateBaselineProfile --no-daemon --stacktrace
.github/workflows/release-signed.yml:
  gradle :app:assembleRelease --no-daemon --stacktrace
scripts/owner_mac_release.sh:
  gradle :app:assembleRelease --no-daemon --stacktrace
scripts/ci_android_upgrade_emulator.sh (task shapes):
  gradle -p upgrade-baseline :app:assembleDebug --no-daemon --stacktrace
  gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon [--rerun-tasks] --stacktrace
  gradle :app:connectedDebugAndroidTest <shard arguments> --no-daemon --stacktrace
```

The planned metadata acquisition command, **not run**, would have used the
union covering Linux JVM/debug/androidTest, unsigned release, and
nonMinifiedRelease resolution:

```text
gradle --write-verification-metadata sha256 \
  :app:testDebugUnitTest \
  :app:assembleDebug \
  :app:assembleDebugAndroidTest \
  :app:assembleRelease \
  :app:assembleNonMinifiedRelease \
  :baselineprofile:assembleNonMinifiedRelease \
  --no-daemon --stacktrace
```

It was intentionally not attempted with the unrelated installed Gradle 8.14.4
after the pinned setup failed. No `gradle/verification-metadata.xml` was
created, staged, or activated.

## macOS classifier variants and canonical attempts

The exact variants declared by both owner macOS scripts are:

| Item | Apple Silicon / arm64 | Intel / x64 |
|---|---|---|
| Temurin JDK 17.0.13+11 | `OpenJDK17U-jdk_aarch64_mac_hotspot_17.0.13_11.tar.gz` | `OpenJDK17U-jdk_x64_mac_hotspot_17.0.13_11.tar.gz` |
| Android command-line tools 16111833 | `commandlinetools-mac_arm64-16111833_latest.zip` | `commandlinetools-mac_x86_64-16111833_latest.zip` |
| API 35 Google APIs system image ABI | `arm64-v8a` | `x86_64` |

The application itself retains native `arm64-v8a` and `x86_64` ABIs. No macOS
classifier was resolved on this Linux seat. No canonical request was attempted
for these variants because the bounded attempt stopped at Linux setup failure.
In particular, the setup script's Google-hosted Maven Central mirror was never
installed and no mirror byte was treated as independent proof. There are no
published x64/arm64 digests, comparisons, mismatches, or errors to invent.

## Candidate inventory and comparison record

| Artifact / variant / descriptor | Resolution source | Candidate SHA-256 | Independent canonical source | Result / error |
|---|---|---|---|---|
| Linux Android command-line tools `commandlinetools-linux-13114758_latest.zip` | `https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip` | none (download failed; no bytes retained) | not reached | HTTP 403 from `curl -fsSL`; setup exit 1 |
| Gradle/module/plugin artifacts for the task union | Google Maven, Maven Central, Gradle Plugin Portal as declared | none | not reached | no Gradle invocation; no resolved artifacts or descriptors |
| macOS JDK/CLT/system-image variants listed above | not attempted on Linux | none | not reached | bounded attempt had already stopped |

Because the candidate set is empty, an independent comparator could not compare
candidate bytes against Google Maven, Maven Central, or Plugin Portal bytes.
Synthetic mismatch detection was also not run after the stop condition. This
absence is an execution limitation, not a passing provenance result.

## Complete raw acquisition record

Command construction (shell variables expanded in the manifest):

```text
command: git worktree add --detach /tmp/priv5a-1308-seat-record.sQXiC7/checkout 90fd3fd3291f7b568fe194d00684a17fcabe11cc
checkout_head: 90fd3fd3291f7b568fe194d00684a17fcabe11cc
source_head: 90fd3fd3291f7b568fe194d00684a17fcabe11cc
java_home: /root/.local/share/mise/installs/java/17.0.2
java_version:
openjdk version "17.0.2" 2022-01-18
OpenJDK Runtime Environment (build 17.0.2+8-86)
OpenJDK 64-Bit Server VM (build 17.0.2+8-86, mixed mode, sharing)
setup_command: seat_env="$(bash scripts/dev/seat-android-setup.sh)"; setup_rc=$?; if [ "$setup_rc" -eq 0 ]; then eval "$seat_env"; fi
setup_rc: 1
eval_rc: NOT_RUN
```

Detached-worktree command output (checkout progress omitted only because it is
non-diagnostic terminal progress; the exact terminal result is retained):

```text
Preparing worktree (detached HEAD 90fd3fd)
HEAD is now at 90fd3fd PRIV-5A: prepare evidence-only Codex carrier (#1308)
```

Setup standard output was empty. Complete setup standard error:

```text
seat-android-setup: installing Android command-line tools into /tmp/priv5a-1308-seat-record.sQXiC7/android-sdk
curl: (22) The requested URL returned error: 403
seat-android-setup: FAILED: download of commandlinetools-linux-13114758_latest.zip failed (curl exit 22)
```

## Execution-time items still missing

* All resolved component descriptors and artifact SHA-256 candidates for the
  task union.
* Independent canonical bytes or published digests and comparison rows for
  Google Maven, Maven Central, and the Gradle Plugin Portal.
* A disposable comparator's complete source plus passing equal-byte and failing
  synthetic-mismatch executions.
* Published/canonical x64 and arm64 macOS classifier verification.
* UTP runtime components that resolve only when connected Android tests execute.
* API 35 device execution and `:app:connectedDebugAndroidTest` dependencies.
* Baseline-profile capture-time dependencies from
  `:app:generateBaselineProfile` on a connected device.
* Any emulator evidence; `/dev/kvm` was absent.

The probe therefore returns to Strategy with the exact HTTP 403 limitation. It
must not be used to approve verification metadata or claim dependency
provenance.
