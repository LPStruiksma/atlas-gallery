#!/usr/bin/env bash
# Seat setup: lets a cloud seat (Claude cloud thread, Codex task, any Linux box with JDK 17+)
# compile ATLAS and run its JVM unit tests locally, so "run:android" compile and unit-test
# questions no longer need a CI round trip. Measured 2026-11-29 in a Claude cloud seat
# (4 vCPU, 15 GB, no /dev/kvm): SDK install about 1 minute, measurements in docs/testing/SEAT_LOCAL_BUILD.md.
#
# It does NOT provide an accelerated emulator: without /dev/kvm, emulator proof stays in CI.
# Usage:  source scripts/dev/seat-android-setup.sh   (exports ANDROID_HOME for this shell)
set -euo pipefail

SDK="${ANDROID_HOME:-/opt/android-sdk}"
CLT_ZIP="commandlinetools-linux-13114758_latest.zip"

if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  mkdir -p "$SDK/cmdline-tools"
  tmp="$(mktemp -d)"
  curl -fsSL -o "$tmp/clt.zip" "https://dl.google.com/android/repository/$CLT_ZIP"
  unzip -q "$tmp/clt.zip" -d "$SDK/cmdline-tools"
  mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm -rf "$tmp"
fi
yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --licenses >/dev/null 2>&1 || true
"$SDK/cmdline-tools/latest/bin/sdkmanager" "platform-tools" "platforms;android-36" "build-tools;36.0.0" >/dev/null

# Cloud seats share an egress address that Maven Central rate-limits (HTTP 429 seen 2026-11-29).
# Point Central at Google's mirror for this user only; the repository's own settings are untouched.
mkdir -p "$HOME/.gradle/init.d"
cat > "$HOME/.gradle/init.d/central-mirror.gradle" <<'GRADLE'
def mirror = 'https://maven-central.storage-download.googleapis.com/maven2/'
def swap = { repos ->
  repos.all { repo ->
    if (repo instanceof MavenArtifactRepository &&
        repo.url.toString().startsWith('https://repo.maven.apache.org/maven2')) {
      repo.url = mirror
    }
  }
}
beforeSettings { settings ->
  swap(settings.pluginManagement.repositories)
  swap(settings.dependencyResolutionManagement.repositories)
}
GRADLE

export ANDROID_HOME="$SDK"
echo "ANDROID_HOME=$ANDROID_HOME"
echo "Next: gradle :app:testDebugUnitTest :app:assembleDebug --no-daemon   (CI uses Gradle 8.13 and JDK 17)"
