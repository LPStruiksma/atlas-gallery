#!/usr/bin/env bash
# Seat setup: lets a cloud seat (Claude cloud thread, Codex task, any Linux box with JDK 17+)
# compile ATLAS and run its JVM unit tests locally, so "run:android" compile and unit-test
# questions no longer need a CI round trip. Measured 2026-11-29 in a Claude cloud seat
# (4 vCPU, 15 GB, no /dev/kvm): SDK install about 1 minute, measurements in docs/testing/SEAT_LOCAL_BUILD.md.
#
# It does NOT provide an accelerated emulator: without /dev/kvm, emulator proof stays in CI.
#
# Usage (run it, never source it):
#   seat_env="$(bash scripts/dev/seat-android-setup.sh)" && eval "$seat_env" && gradle ...
# Capture first, then eval: a bare `eval "$(...)"` would hide a failed setup, because
# eval of empty output succeeds. Progress and errors go to stderr. On success the only
# stdout line is `export ANDROID_HOME=...`, so a failure leaves the calling shell untouched.
#
# What it changes outside the repository, and how to undo it:
#   1. The SDK directory ($ANDROID_HOME, default /opt/android-sdk): delete it, but only if this
#      script created it. An SDK that existed before and is shared with other work stays.
#   2. One Gradle init script, atlas-seat-central-mirror.gradle, in the Gradle user home
#      ($GRADLE_USER_HOME, default ~/.gradle) under init.d/: delete that one file.
#      An existing file of that name with other content is never overwritten.
#      Set ATLAS_SEAT_NO_MIRROR=1 to skip the init script.

if [[ "${BASH_SOURCE[0]}" != "$0" ]]; then
  echo "seat-android-setup: run this script, do not source it: seat_env=\"\$(bash scripts/dev/seat-android-setup.sh)\" && eval \"\$seat_env\"" >&2
  return 2
fi
set -euo pipefail

log() { echo "seat-android-setup: $*" >&2; }
die() { log "FAILED: $*"; exit 1; }

SDK="${ANDROID_HOME:-/opt/android-sdk}"
CLT_ZIP="commandlinetools-linux-13114758_latest.zip"
SDKMANAGER="$SDK/cmdline-tools/latest/bin/sdkmanager"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

if [ ! -x "$SDKMANAGER" ]; then
  log "installing Android command-line tools into $SDK"
  mkdir -p "$SDK/cmdline-tools" || die "cannot create $SDK/cmdline-tools"
  curl -fsSL -o "$tmp/clt.zip" "https://dl.google.com/android/repository/$CLT_ZIP" \
    || die "download of $CLT_ZIP failed (curl exit $?)"
  unzip -q "$tmp/clt.zip" -d "$tmp/clt" >&2 || die "unzip of $CLT_ZIP failed"
  rm -rf "$SDK/cmdline-tools/latest"
  mv "$tmp/clt/cmdline-tools" "$SDK/cmdline-tools/latest" || die "cannot move command-line tools into place"
fi

# Keep the full output of both sdkmanager steps and print it when one fails.
# `yes` always ends by SIGPIPE, so judge the pipeline by sdkmanager's own exit status.
set +e
yes 2>/dev/null | "$SDKMANAGER" --licenses >"$tmp/licenses.log" 2>&1
license_rc="${PIPESTATUS[1]}"
set -e
if [ "$license_rc" -ne 0 ]; then
  cat "$tmp/licenses.log" >&2
  die "sdkmanager --licenses failed; its full output is above"
fi
if ! "$SDKMANAGER" "platform-tools" "platforms;android-36" "build-tools;36.0.0" >"$tmp/packages.log" 2>&1; then
  cat "$tmp/packages.log" >&2
  die "sdkmanager package install failed; its full output is above"
fi

# Cloud seats share an egress address that Maven Central rate-limits (HTTP 429 seen 2026-11-29).
# Point Central at Google's mirror for this user only; the repository's own settings are untouched.
if [ "${ATLAS_SEAT_NO_MIRROR:-0}" != "1" ]; then
  init_dir="${GRADLE_USER_HOME:-$HOME/.gradle}/init.d"
  init_file="$init_dir/atlas-seat-central-mirror.gradle"
  cat > "$tmp/mirror.gradle" <<'GRADLE'
// Written by atlas-gallery scripts/dev/seat-android-setup.sh. Delete this file to undo.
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
  if [ -e "$init_file" ] && ! cmp -s "$init_file" "$tmp/mirror.gradle"; then
    log "kept existing $init_file (its content differs from this script's); Maven Central mirror NOT installed"
    log "remove or rename that file and run again, or set ATLAS_SEAT_NO_MIRROR=1 to silence this"
    exit 3
  fi
  if [ ! -e "$init_file" ]; then
    mkdir -p "$init_dir" || die "cannot create $init_dir"
    cp "$tmp/mirror.gradle" "$init_file" || die "cannot write $init_file"
    log "wrote $init_file"
  fi
fi

log "done. Next: gradle :app:testDebugUnitTest :app:assembleDebug --no-daemon   (CI uses Gradle 8.13 and JDK 17)"
printf 'export ANDROID_HOME=%q\n' "$SDK"
