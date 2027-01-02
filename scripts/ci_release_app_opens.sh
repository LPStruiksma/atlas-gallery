#!/usr/bin/env bash
# #2420: opens every main page of the RELEASE app on the running emulator. Every other check runs the
# debug app, which D8 packs differently: 0.48.9 passed them all and crashed for everybody who opened
# Collections. Takes an unsigned release APK, signs it with a key made here and thrown away, and
# leaves the emulator without Atlas.
set -euo pipefail

UNSIGNED="${1:?usage: ci_release_app_opens.sh <app-release-unsigned.apk>}"
PACKAGE=nl.atlas.gallery
BT="$ANDROID_HOME/build-tools/36.0.0"
EVIDENCE="${ATLAS_RELEASE_EVIDENCE:-ui-evidence}"
WAIT_SECONDS="${ATLAS_RELEASE_WAIT:-60}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$EVIDENCE"

[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == "1" || "$(adb shell getprop ro.boot.qemu | tr -d '\r')" == "1" ]] || {
  echo "::error::The release app check runs on an emulator only"; exit 1; }

keytool -genkeypair -keystore "$WORK/key.p12" -storetype PKCS12 -storepass throwaway -alias throwaway \
  -keyalg RSA -keysize 2048 -validity 2 -dname CN=throwaway 2>&1
"$BT/zipalign" -f -p 4 "$UNSIGNED" "$WORK/aligned.apk"
"$BT/apksigner" sign --ks "$WORK/key.p12" --ks-pass pass:throwaway --out "$WORK/release.apk" "$WORK/aligned.apk"
rm "$WORK/aligned.apk"

fail() {
  echo "::error::The release app: $1"
  adb logcat -d -b crash -v threadtime 2>&1 | tee "$EVIDENCE/release-app-crash.txt"
  adb logcat -d -v threadtime > "$EVIDENCE/release-app-logcat.txt" 2>&1 || true
  adb exec-out screencap -p > "$EVIDENCE/release-app-failed.png" || true
  [[ ! -f "$WORK/screen.xml" ]] || cp "$WORK/screen.xml" "$EVIDENCE/release-app-screen.xml"
  exit 1
}

screen() {
  : > "$WORK/screen.xml"
  adb shell uiautomator dump /data/local/tmp/atlas-release.xml > "$WORK/dump.txt" 2>&1 || return 0
  adb shell cat /data/local/tmp/atlas-release.xml > "$WORK/screen.xml" 2> /dev/null || true
}

# place <words> [clear]: the middle of the lowest thing on screen that has or says exactly these words.
# With "clear" only where the floating bar does not lie over it.
place() {
  python3 - "$WORK/screen.xml" "$1" "${2:-}" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    nodes = list(ET.parse(sys.argv[1]).iter("node"))
except ET.ParseError:
    sys.exit(0)
found = [tuple(map(int, re.findall(r"\d+", n.get("bounds")))) for n in nodes
         if n.get("package") == "nl.atlas.gallery" and sys.argv[2] in (n.get("text"), n.get("content-desc"))]
if found and sys.argv[3]:
    low = max(int(re.findall(r"\d+", n.get("bounds"))[3]) for n in nodes if n.get("bounds"))
    found = [box for box in found if box[3] < low * 0.78]
if found:
    l, t, r, b = max(found, key=lambda box: box[1])
    print((l + r) // 2, (t + b) // 2)
PY
}

# see <words> <what it is>: waits for them; a crash meanwhile fails at once.
AT=""
see() {
  local until=$((SECONDS + WAIT_SECONDS))
  while :; do
    if adb logcat -d -b crash 2>/dev/null | grep -q "Process: $PACKAGE,"; then fail "crashed before $2 showed"; fi
    screen
    AT="$(place "$1")"
    [[ -z "$AT" ]] || return 0
    (( SECONDS < until )) || fail "could not reach $2 within $WAIT_SECONDS s (missing '$1')"
    sleep 1
  done
}

# reach <words> <what it is>: the same for a row that may stand further down the page.
reach() {
  local until=$((SECONDS + WAIT_SECONDS)) size width height
  size="$(adb shell wm size | tr -d '\r' | grep -oE '[0-9]+x[0-9]+' | tail -1)"
  width="${size%x*}"; height="${size#*x}"
  while :; do
    if adb logcat -d -b crash 2>/dev/null | grep -q "Process: $PACKAGE,"; then fail "crashed before $2 showed"; fi
    screen
    AT="$(place "$1" clear)"
    [[ -z "$AT" ]] || return 0
    (( SECONDS < until )) || fail "could not reach $2 within $WAIT_SECONDS s (missing '$1')"
    adb shell input swipe $((width / 2)) $((height * 6 / 10)) $((width / 2)) $((height * 4 / 10)) 600
    sleep 1
  done
}

# open <what to tap> <what then shows> <name>
open() {
  see "$1" "$3"
  # shellcheck disable=SC2086
  adb shell input tap $AT
  see "$2" "$3"
  echo "PASS: the release app shows $3"
}

PHOTO_NAME="release-check.png"
CAMERA_DIR="/storage/emulated/0/DCIM/Camera"  # guard: allow-public
PHOTO_PATH="$CAMERA_DIR/$PHOTO_NAME"
PREP_START=$SECONDS
adb shell mkdir -p "$CAMERA_DIR"
adb shell screencap -p "$PHOTO_PATH"
adb shell content call --uri content://media/ --method scan_file --arg "$PHOTO_PATH"
PREP_SECONDS=$((SECONDS - PREP_START))

adb uninstall "$PACKAGE" > /dev/null 2>&1 || true
adb install -g "$WORK/release.apk"
adb logcat -b all -c || true
adb shell am start -W -n "$PACKAGE/.MainActivity"
see "Sort: Date taken, newest first" "Pictures"
echo "PASS: the release app shows Pictures"
open "Collections" "Settings" "Collections"
adb exec-out screencap -p > "$EVIDENCE/release-app-collections.png"
reach "People and pets" "the row of People"
open "People and pets" "People" "People"
open "Search" "Search" "Search"
open "Pictures" "Sort: Date taken, newest first" "Pictures again"

OPEN_START=$SECONDS
open "$PHOTO_NAME" "Photo viewer: $PHOTO_NAME" "Photo"
adb shell input keyevent KEYCODE_BACK
see "Sort: Date taken, newest first" "Pictures after Photo"
open "Collections" "Settings" "Collections for Stories"
reach "Stories" "the row of Stories"
open "Stories" "Back to gallery" "Stories"
open "Back to gallery" "Settings" "Collections after Stories"
open "Settings" "People and search" "Settings"
ADDED_SECONDS=$((PREP_SECONDS + SECONDS - OPEN_START))
echo "Release app added pages time: ${ADDED_SECONDS}s"

sleep 2
if adb logcat -d -b crash | grep -q "Process: $PACKAGE,"; then fail "crashed after the last page"; fi
adb uninstall "$PACKAGE"
adb shell rm -f "$PHOTO_PATH" || true
