# Building and unit-testing ATLAS inside a cloud seat

Measured 2026-11-29 in a Claude cloud seat (4 vCPU, 15 GB RAM, no `/dev/kvm`). Before this, seats assumed Android work could only be proven by CI.

```bash
# about 1 minute: installs the SDK under /opt/android-sdk and exports ANDROID_HOME.
# Capture first, then eval, so a failed setup stops the chain (a bare eval "$(...)" would hide it).
seat_env="$(bash scripts/dev/seat-android-setup.sh)" && eval "$seat_env" && \
gradle :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

| Step | Result |
|---|---|
| SDK command-line tools, platform 36, build-tools 36.0.0 | about 1 minute |
| First `:app:testDebugUnitTest :app:assembleDebug` (cold caches) | 8.5 minutes, debug APK built |
| JVM unit tests | 2,631 of 2,632 pass; `TimelineTimeZoneAdversarialTest` fails on a JDK newer than CI's 17 because Dutch month abbreviations differ ("jan." vs "jan") |
| One test class again (warm) | about 35 s |

What this is good for: compile errors, unit-test failures and fast iteration before pushing, so a PR needs fewer CI rounds. What it is not: exact-head CI stays the merge gate, and emulator proof stays in CI.

Known limits:
- Maven Central answers HTTP 429 to the seats' shared address. The setup script points Central at Google's mirror through one Gradle init script, `atlas-seat-central-mirror.gradle`, in the Gradle user home (`$GRADLE_USER_HOME`, default `~/.gradle`); the repository's own settings are untouched. It never overwrites an existing file of that name with other content (it stops with exit 3 and says so), and `ATLAS_SEAT_NO_MIRROR=1` skips it. Robolectric downloads need the same mirror: add `-Drobolectric.dependency.repo.url=https://maven-central.storage-download.googleapis.com/maven2`.
- Undo: delete that one init file, and the SDK directory if this script created it (leave an SDK that existed before or is shared). Nothing else outside the repository is changed.
- The script runs as its own process. A failed download or SDK step prints the tool's full output and exports nothing. Offline tests: `python3 -m unittest discover -s tests -p 'test_seat_android_setup.py' -v`.
- No `/dev/kvm`. The emulator does boot with forced software CPU emulation (`ANDROID_I_WANT_MY_TCG=yes`, API 30 ATD image: boot about 6 minutes, APK install 72 s, the app starts and its UI tree is readable), but that is too slow for the instrumented suite and screenshots of the Compose surface came out black. Treat it as a last-resort behaviour check, not as proof.
- The seat's JDK may be newer than CI's 17.
