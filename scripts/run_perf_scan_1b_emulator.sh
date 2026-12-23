#!/usr/bin/env bash
# THROWAWAY (#1232, never a PR): borrows the opt-in single-emulator benchmark job
# to compare the release build without and with R8. See perf_release_ab.py.
set -euo pipefail
EVIDENCE="$PWD/ui-evidence/perf-scan-1b"
mkdir -p "$EVIDENCE"
[[ "${GITHUB_ACTIONS:-}" == "true" ]] || { echo "Refusing non-GitHub execution"; exit 1; }
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || { echo "Refusing non-emulator"; exit 1; }
printf 'candidate_sha=%s\n' "$(git rev-parse HEAD)" | tee "$EVIDENCE/identity.txt"
APKS="$RUNNER_TEMP/release-ab"; mkdir -p "$APKS"
keytool -genkeypair -keystore "$APKS/k.p12" -storetype PKCS12 -storepass throwaway -alias k \
  -keyalg RSA -keysize 2048 -validity 30 -dname CN=throwaway >/dev/null 2>&1
SIGN="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner"
for arm in off on; do
  r8=true; [[ "$arm" == on ]] || r8=false
  gradle --init-script "$PWD/scripts/ci/central-mirror.init.gradle" :app:assembleRelease "-PatlasR8=$r8" \
    --no-daemon --stacktrace >"$EVIDENCE/gradle-$arm.txt" 2>&1 || { cat "$EVIDENCE/gradle-$arm.txt"; exit 1; }
  "$SIGN" sign --ks "$APKS/k.p12" --ks-pass pass:throwaway --out "$APKS/$arm.apk" \
    app/build/outputs/apk/release/app-release-unsigned.apk
  rm app/build/outputs/apk/release/app-release-unsigned.apk
  python3 - "$APKS/$arm.apk" "$arm" <<'PY' | tee -a "$EVIDENCE/identity.txt"
import re, sys, zipfile
dex = [i for i in zipfile.ZipFile(sys.argv[1]).infolist() if re.fullmatch(r"classes\d*\.dex", i.filename)]
print(f"arm={sys.argv[2]} dex_files={len(dex)} dex_bytes={sum(i.file_size for i in dex)}")
PY
done
adb logcat -G 16M; adb root; adb wait-for-device
python3 -m venv "$RUNNER_TEMP/venv"; "$RUNNER_TEMP/venv/bin/pip" -q install pillow
"$RUNNER_TEMP/venv/bin/python" scripts/perf_release_ab_library.py "$RUNNER_TEMP/library.tar"
adb push "$RUNNER_TEMP/library.tar" /data/local/tmp/library.tar
adb shell 'mkdir -p /data/media/0/Pictures && cd /data/media/0/Pictures && tar -xf /data/local/tmp/library.tar &&
  rm /data/local/tmp/library.tar && chown -R media_rw:media_rw ATLAS-ReleaseAB && ls ATLAS-ReleaseAB | wc -l'
adb shell content call --uri content://media/ --method scan_volume --arg external_primary
python3 scripts/perf_release_ab.py "$APKS/off.apk" "$APKS/on.apk" 2>&1 | tee "$EVIDENCE/release-ab.txt"
