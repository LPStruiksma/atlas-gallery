#!/usr/bin/env bash
# Run only on a fresh isolated CI emulator, from the exact labelled PR head.
set -euo pipefail
[[ -n "$PROOF_HEAD" && "$PROOF_HEAD" == "$(git rev-parse HEAD)" ]]
[[ "$PROOF_API" =~ ^(29|33|35)$ ]]
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == "$PROOF_API" ]]
[[ -n "$RUNNER_TEMP" && "$GITHUB_ACTIONS" == true ]]
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(adb devices | awk '$2 == "device" {print $1}')" =~ ^emulator-[0-9]+$ ]]
work="$(mktemp -d "$RUNNER_TEMP/atlas1160.XXXXXXXX")"
evidence="$PWD/viewer-recipient-evidence"
mkdir -p "$evidence"
atlas=nl.atlas.gallery
fixture=nl.atlas.viewerproof.recipient
testpkg=nl.atlas.gallery.test
cleanup() {
  adb uninstall "$fixture" >/dev/null 2>&1 || true
  adb uninstall "$testpkg" >/dev/null 2>&1 || true
  adb uninstall "$atlas" >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap 'rm -rf "$work"' EXIT
# Refuse inherited apps; do not touch an already populated emulator.
for pkg in "$atlas" "$fixture" "$testpkg"; do
  if adb shell pm path "$pkg" | grep -q '^package:'; then
    echo "::error::Not a fresh recipient-proof emulator"
    exit 1
  fi
done
# Only after fresh-install admission may this script clean up its own packages.
trap cleanup EXIT
central="$PWD/scripts/ci/central-mirror.init.gradle"
[[ -f "$central" ]]
gradle() {
  command gradle --init-script "$central" \
    -Dorg.gradle.internal.network.retry.max.attempts=6 \
    -Dorg.gradle.internal.network.retry.initial.backOff=5000 "$@"
}
for key in ATLAS_STABLE_SIGNING_PATH ATLAS_STABLE_SIGNING_STORE_PASSWORD ATLAS_STABLE_SIGNING_KEY_ALIAS ATLAS_STABLE_SIGNING_KEY_PASSWORD; do
  [[ -z "${!key:-}" ]] || { echo "::error::Unexpected stable signing environment"; exit 1; }
done
gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon
gradle -p test-fixtures/viewer-image-recipient :recipient:assembleDebug --no-daemon
publisher_apk=app/build/outputs/apk/debug/app-debug.apk
test_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
unsigned_fixture=test-fixtures/viewer-image-recipient/recipient/build/outputs/apk/debug/recipient-debug.apk
signer="$ANDROID_HOME/build-tools/36.0.0/apksigner"
aapt="$ANDROID_HOME/build-tools/36.0.0/aapt"
# This throwaway key is independent from the runner's ATLAS debug key.
export PROOF_EPHEMERAL_PASSWORD="$(openssl rand -hex 24)"
keytool -genkeypair -keystore "$work/recipient.jks" -storetype PKCS12 \
  -storepass:env PROOF_EPHEMERAL_PASSWORD -keypass:env PROOF_EPHEMERAL_PASSWORD \
  -alias recipient -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=ATLAS synthetic recipient fixture' \
  >/dev/null 2>&1
"$signer" sign --ks "$work/recipient.jks" --ks-key-alias recipient \
  --ks-pass env:PROOF_EPHEMERAL_PASSWORD --key-pass env:PROOF_EPHEMERAL_PASSWORD \
  --out "$work/recipient.apk" "$unsigned_fixture"
unset PROOF_EPHEMERAL_PASSWORD
rm -f "$work/recipient.jks"
cert() {
  "$signer" verify --print-certs "$1" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'
}
publisher_cert="$(cert "$publisher_apk")"
recipient_cert="$(cert "$work/recipient.apk")"
[[ "$publisher_cert" =~ ^[a-f0-9]{64}$ && "$recipient_cert" =~ ^[a-f0-9]{64}$ && "$publisher_cert" != "$recipient_cert" ]]
# Inspect fixture manifest, including absence of shared UID, permissions and providers.
"$aapt" dump permissions "$work/recipient.apk" > "$work/permissions"
if grep -Eq 'uses-permission|permission:' "$work/permissions"; then
  echo "::error::Fixture declares permissions"; exit 1
fi
"$aapt" dump xmltree "$work/recipient.apk" AndroidManifest.xml > "$work/manifest"
if grep -Eq 'sharedUserId|E: provider|E: service|E: receiver|E: uses-permission' "$work/manifest"; then
  echo "::error::Unexpected fixture authority or component"; exit 1
fi
verify_installed() {
  local package="$1" built="$2" expected_cert="$3" installed path
  path="$(adb shell pm path "$package" | tr -d '\r')"
  [[ "$path" =~ ^package:/[^[:space:]]+\.apk$ ]]
  installed="$work/installed-$package.apk"
  adb pull "${path#package:}" "$installed" >/dev/null
  [[ "$(sha256sum "$built" | cut -d' ' -f1)" == "$(sha256sum "$installed" | cut -d' ' -f1)" ]]
  [[ "$(cert "$installed")" == "$expected_cert" ]]
  printf 'APK|%s|%s|%s|%s\n' "$PROOF_HEAD" "$package" "$(sha256sum "$built" | cut -d' ' -f1)" "$expected_cert" >> "$evidence/api-$PROOF_API.txt"
  rm -f "$installed"
}
adb install "$publisher_apk"
adb install "$test_apk"
verify_installed "$atlas" "$publisher_apk" "$publisher_cert"
verify_installed "$testpkg" "$test_apk" "$(cert "$test_apk")"
run="$(openssl rand -hex 16)"
install_fixture() {
  adb install "$work/recipient.apk"
  verify_installed "$fixture" "$work/recipient.apk" "$recipient_cert"
}
run_case() {
  local mode="$1" raw="$work/$1.raw"
  # Only test execution is shell-started; the test's foreground Activity invokes
  # the real public helper. Never print raw instrumentation or system dumps.
  local status=0
  adb shell am instrument -w -r -e atlasRecipientProof true \
      -e proofRun "$run" -e proofHead "$PROOF_HEAD" -e proofApi "$PROOF_API" \
      -e proofMode "$mode" -e publisherCert "$publisher_cert" -e recipientCert "$recipient_cert" \
      -e class nl.atlas.gallery.ViewerImageRecipientProofTest#actualRecipientProof \
      "$testpkg/androidx.test.runner.AndroidJUnitRunner" >"$raw" 2>&1 || status=$?
  python3 - "$raw" "$run" "$PROOF_HEAD" "$PROOF_API" "$mode" "$publisher_cert" "$recipient_cert" "$evidence/api-$PROOF_API.txt" "$status" <<'PY'
import re, sys
from pathlib import Path
raw, run, head, api, mode, atlas_cert, recipient_cert, output, status = sys.argv[1:]
lines = Path(raw).read_text(errors="replace").splitlines()
def require(value, reason):
    if not value:
        raise SystemExit("::error::recipient proof " + mode + ": " + reason)
terminal = [x.removeprefix("INSTRUMENTATION_STATUS: proofTerminal=") for x in lines
            if x.startswith("INSTRUMENTATION_STATUS: proofTerminal=")]
if len(terminal) == 1 and re.fullmatch(re.escape(run+"|"+head+"|"+mode+"|FAIL|")+r"[A-Za-z0-9_-]+", terminal[0]):
    with open(output, "a") as out:
        out.write("TERMINAL|" + terminal[0] + "\n")
    raise SystemExit("::error::recipient proof " + mode + " failed at " + terminal[0].split("|")[-1])
require(status == "0", "instrumentation process exit")
require(terminal == [run+"|"+head+"|"+mode+"|PASS"], "missing or duplicate PASS terminal")
require(sum(x.strip() == "OK (1 test)" for x in lines) == 1, "expected exactly one passing test")
require(sum(x.strip() == "INSTRUMENTATION_CODE: -1" for x in lines) == 1, "instrumentation exit")
require(not any("FAILURES!!!" in x or "INSTRUMENTATION_FAILED" in x or
                x.strip() in ("INSTRUMENTATION_STATUS_CODE: -3", "INSTRUMENTATION_STATUS_CODE: -4")
                for x in lines), "failure or skipped test")
records = [x.removeprefix("INSTRUMENTATION_STATUS: proof=").split("|") for x in lines
           if x.startswith("INSTRUMENTATION_STATUS: proof=")]
groups = {}
seen_instances = set()
for f in records:
    require(len(f) == 28 and f[0] == "ATLAS1160", "malformed receipt")
    require(re.fullmatch(re.escape(run)+r"\.(Bcore|Bsetup|Bdefault|C)\.[a-f0-9]{32}", f[1]), "nonce")
    require(re.fullmatch(r"[a-f0-9]{32}", f[4]) and f[4] not in seen_instances, "duplicate instance")
    seen_instances.add(f[4])
    require(f[7] == api and f[15:18] == [head, atlas_cert, recipient_cert], "head/api/cert")
    require(all(re.fullmatch(r"[1-9][0-9]*", f[i]) for i in [5,6,18,19]) and
            f[5] != f[18] and f[6] != f[19], "UID/PID")
    require(f[22:24] == ["nl.atlas.viewerproof.recipient","nl.atlas.gallery"] and f[24] == f[8], "package/expected result")
    require(re.fullmatch(r"[1-9][0-9]{0,3}", f[25]) and int(f[25]) <= 8192 and re.fullmatch(r"[a-f0-9]{64}", f[26]), "expected bytes")
    groups.setdefault(f[1], []).append(f)
cases = [n.split(".")[1] for n in groups]
require(len(cases) == len(set(cases)), "duplicate case")
expected = ["Bcore"] if mode == "B-core" else ["C"] if mode == "C" else ["Bsetup"]
routes = {"direct","resolver-once","resolver-always","resolver-no-always","resolver-auto","default"}
for nonce, rows in groups.items():
    case = nonce.split(".")[1]
    action = "C" if case == "C" else "B"
    stages = ["prearm","clipboard","returned","revoked"] if action == "C" else ["prearm","attached","revoked"]
    require([f[3] for f in rows] == stages and all(f[2] == action for f in rows), "phase order/count")
    require(len({f[5] for f in rows}) == 1 and len({f[18] for f in rows}) == 1, "UID changed")
    outcomes = ["selected-denied,sibling-denied,no-broad",
                "preclip-denied,read,sibling-denied,write-denied,no-broad",
                "fresh-read,no-broad","selected-denied,no-broad"] if action == "C" else [
                "selected-denied,sibling-denied,no-broad",
                "read,sibling-denied,write-denied,persist-denied,no-broad","destroyed,selected-denied,no-broad"]
    require([f[8] for f in rows] == outcomes, "outcome")
    require(len({tuple(f[25:27]) for f in rows}) == 1, "expected bytes changed")
    for f in rows:
        positive = f[3] in ("attached","clipboard","returned")
        require(f[9] == ("image/png" if positive else "-"), "MIME")
        require(f[10] == ("1" if f[3] == "attached" else "0"), "grant flags")
        require((re.fullmatch(r"[1-9][0-9]{0,3}", f[11]) and int(f[11]) <= 8192 and
                 re.fullmatch(r"[a-f0-9]{64}", f[12])) if positive else f[11:13] == ["0","-"], "bytes")
        require(not positive or f[11:13] == f[25:27], "expected/observed bytes")
        require(f[27] == ("STARTED_UNCONFIRMED" if f[3] == "attached" else "COPIED" if f[3] == "clipboard" else "-"), "helper outcome")
        require(f[14] == ("true" if f[3] == "clipboard" and int(api) >= 33 else "-"), "sensitive")
    if action == "B":
        route = rows[1][20]
        require(route in routes and rows[2][20] == route, "OS route")
        require(rows[2][13] == rows[1][4] and rows[0][13] == rows[1][13] == "-", "destroy marker")
        require(re.fullmatch(r"[0-9a-fA-F]+", rows[1][21]) and rows[2][21] == rows[1][21], "record identity")
        require(rows[0][20:22] == ["-","-"], "prearm route")
        if case == "Bsetup" and route == "resolver-always":
            expected.append("Bdefault")
        if case == "Bdefault":
            require(route == "default", "default not established")
        if case == "Bcore":
            require(route in {"direct","resolver-once","resolver-auto"}, "core route")
    else:
        require(rows[1][11:13] == rows[2][11:13] and all(f[13] == "-" and f[20:22] == ["-","-"] for f in rows), "C fresh-read binding")
require(cases == expected, "missing or unexpected case")
with open(output, "a") as out:
    for f in records:
        out.write("|".join(f)+"\n")
    out.write("TERMINAL|" + terminal[0] + "\n")
print("PASS: recipient proof " + mode + " (" + str(len(records)) + " verified phases)")
PY
  rm -f "$raw"
}
install_fixture
run_case B-core
adb uninstall "$fixture"
install_fixture
run_case B-default
adb uninstall "$fixture"
install_fixture
run_case C
# All subcases share the same run nonce, but each phase must carry a fresh
# Activity instance even across fixture reinstallation.
python3 - "$evidence/api-$PROOF_API.txt" <<'PY'
import sys
from pathlib import Path
rows = [line.split("|") for line in Path(sys.argv[1]).read_text().splitlines()
        if line.startswith("ATLAS1160|")]
ids = [r[4] for r in rows]
if len(ids) not in (10, 13) or len(set(ids)) != len(ids):
    raise SystemExit("::error::missing or reused cross-case instance")
PY
printf 'MATRIX_SLOT_PASS|%s|%s|%s\n' "$PROOF_HEAD" "$PROOF_API" "$run" >> "$evidence/api-$PROOF_API.txt"
