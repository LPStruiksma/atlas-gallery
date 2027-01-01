#!/usr/bin/env python3
"""THROWAWAY (#2574, never a PR): the shipped start profile against one that names all of Atlas, on one emulator.

Both release APKs come from the same commit and get the same throwaway key. Order A-B-B-A-A-B-B-A. Every block
starts without anything Android learned (`cmd package compile --reset`); then the profile inside the APK is handed to
Android and the app is compiled by it, as the nightly round does. The first run of this script (53054929443) left that
out: both arms ran with nothing compiled. Every trial is a new process, so code that is not compiled is slow again in
each of them. Per trial: a cold start, opening a photo, eight swipes, Details, and three
flings of the grid. Numbers per step: main-thread work per drawn frame (gfxinfo framestats, input handling to
handover to the render thread), main-thread CPU time and the CPU time of the whole process.
Invented pictures only.
"""
import json
import math
import re
import statistics
import subprocess
import sys
import time

PKG = "nl.atlas.gallery"
ORDER = ["old", "new", "new", "old", "old", "new", "new", "old"]
TRIALS = 6
STEPS = ("open", "swipe", "details", "fling")
PREFS = f"/data/data/{PKG}/shared_prefs/atlas_perf.xml"
EVIDENCE = sys.argv[3]


def adb(*args, check=True, timeout=600):
    done = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)
    if check and done.returncode != 0:
        raise SystemExit(f"adb {' '.join(args)} exit={done.returncode}\n{done.stdout}\n{done.stderr}")
    return (done.stdout + (done.stderr if check is False else "")).replace("\r", "")


def sh(command, check=True):
    return adb("shell", command, check=check)


def picture(name):
    with open(f"{EVIDENCE}/{name}.png", "wb") as out:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=out, timeout=60)


def grid_samples():
    found = re.search(r'name="v\d+\.cold_start_ms">([^<]*)<', sh(f"cat {PREFS}", check=False))
    return [float(v) for v in found.group(1).split(",") if v] if found else []


def cpu_ms(pid):
    main = int(sh(f"cat /proc/{pid}/task/{pid}/schedstat").split()[0]) / 1e6
    whole = sh(f"cat /proc/{pid}/stat").rsplit(")", 1)[1].split()
    return main, (int(whole[11]) + int(whole[12])) * 10.0


def frames():
    out, header = [], None
    for line in sh(f"dumpsys gfxinfo {PKG} framestats").splitlines():
        cells = line.strip().rstrip(",").split(",")
        if cells[0] == "Flags":
            header = {name: i for i, name in enumerate(cells)}
        elif header and len(cells) == len(header) and cells[0].isdigit():
            if int(cells[0]) != 0:
                continue
            begun, handed = int(cells[header["HandleInputStart"]]), int(cells[header["SyncQueued"]])
            if begun > 0 and handed >= begun:
                out.append((handed - begun) / 1e6)
    return out


def start():
    text = sh(f"am start -W -n {PKG}/.MainActivity")
    if "LaunchState: COLD" not in text:
        raise SystemExit(f"not a cold start:\n{text}")
    return int(re.search(r"TotalTime: (\d+)", text).group(1))


def photo_place():
    """The middle of the photo nearest to the middle of the screen, on the page Atlas opens with."""
    for _ in range(3):
        answer = sh("uiautomator dump /data/local/tmp/ui.xml", check=False)
        if "dumped to" in answer:
            break
        print(f"uiautomator: {answer.strip()}", flush=True)
    xml = sh("cat /data/local/tmp/ui.xml", check=False)
    places = []
    for node in re.findall(r"<node [^>]*>", xml):
        if "ATLAS_AB_" in node:
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            places.append(((x1 + x2) // 2, (y1 + y2) // 2))
    if not places:
        picture("no-photo")
        print("warning: no photo by name on the first page, tapping a fixed place:\n" + xml, flush=True)
        return 270, 1100
    return min(places, key=lambda p: abs(p[0] - 540) + abs(p[1] - 1200))


def measured(pid, act, settle):
    sh(f"dumpsys gfxinfo {PKG} reset")
    main, whole = cpu_ms(pid)
    act()
    time.sleep(settle)
    main_after, whole_after = cpu_ms(pid)
    return dict(main=main_after - main, whole=whole_after - whole, frames=frames())


def trial(place, proof):
    sh(f"am force-stop {PKG}")
    time.sleep(1)
    total = start()
    time.sleep(4)
    pid = sh(f"pidof {PKG}").strip()
    out = {"open": [measured(pid, lambda: sh(f"input tap {place[0]} {place[1]}"), 1.5)]}
    if proof: picture(f"{proof}-open")
    out["swipe"] = [measured(pid, lambda: sh("input swipe 900 700 150 700 120"), 1.0) for _ in range(8)]
    if proof: picture(f"{proof}-swiped")
    out["details"] = [measured(pid, lambda: sh("input swipe 540 1700 540 700 200"), 1.5)]
    if proof: picture(f"{proof}-details")
    sh("input keyevent KEYCODE_BACK")
    time.sleep(1)
    if proof: picture(f"{proof}-back-1")
    sh("input keyevent KEYCODE_BACK")
    time.sleep(1.5)
    if proof: picture(f"{proof}-back-2")
    if PKG not in sh("dumpsys activity activities | grep -m1 topResumedActivity", check=False):
        # One Back closed Details and the photo together, the second one left Atlas.
        sh(f"am start -n {PKG}/.MainActivity")
        time.sleep(2)
    out["fling"] = [measured(pid, lambda: sh("input swipe 540 1700 540 500 90"), 1.3) for _ in range(3)]
    if proof: picture(f"{proof}-flung")
    sh("input keyevent KEYCODE_HOME")
    time.sleep(1)
    return total, out


def block(index, arm, apks):
    began = time.time()
    adb("install", "-r", apks[arm])
    installed = time.time() - began
    for permission in ("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"):
        sh(f"pm grant {PKG} android.permission.{permission}")
    sh(f"am force-stop {PKG}")
    start()
    time.sleep(15)  # the scan publishes and the saved list is written
    place = photo_place()
    sh("input keyevent KEYCODE_HOME")
    time.sleep(1)
    sh(f"am force-stop {PKG}")
    began = time.time()
    answer = sh(f"cmd package compile --reset {PKG}", check=False).strip()
    given = sh("am broadcast --include-stopped-packages -a androidx.profileinstaller.action.INSTALL_PROFILE "
               f"{PKG}/androidx.profileinstaller.ProfileInstallReceiver", check=False).split()
    sh(f"am force-stop {PKG}")
    began = time.time()
    answer += " | " + " ".join(given) + " | " + sh(f"cmd package compile -f -m speed-profile {PKG}", check=False).strip()
    compiling = time.time() - began
    dexopt = [l.strip() for l in sh(f"dumpsys package dexopt | grep -A6 '\\[{PKG}\\]'", check=False).splitlines()]
    apk = sh(f"pm path {PKG}").splitlines()[0].replace("package:", "")
    files = sh(f"ls -l {apk.rsplit('/', 1)[0]}/oat/*/", check=False)
    print(f"block={index} arm={arm} install_s={installed:.1f} reset={answer} reset_s={compiling:.1f} place={place}\n"
          f"  dexopt={dexopt}\n  files={files.split()}", flush=True)
    if "status=speed-profile" not in str(dexopt[:3]):
        raise SystemExit("not compiled by the profile, so there is nothing to compare")
    sh(f"rm -f {PREFS} {PREFS}.bak")
    totals, steps, pss = [], [], []
    for i in range(TRIALS):
        total, out = trial(place, f"block{index}-{arm}" if i == 0 and index <= 2 else None)
        totals.append(total)
        steps.append(out)
        found = re.search(r"TOTAL PSS:\s+(\d+)", sh(f"dumpsys meminfo {PKG}"))
        pss.append(int(found.group(1)) / 1024 if found else None)
    crash = sh("logcat -b crash -d", check=False)
    if PKG in crash:
        raise SystemExit(f"crash in arm {arm}:\n{crash}")
    record = dict(block=index, arm=arm, total_ms=totals, grid_ms=grid_samples(), pss_mb=pss, compile_s=compiling,
                  steps=steps)
    print("RAW " + json.dumps(record), flush=True)
    return record


def pct(values, p):
    ordered = sorted(values)
    return ordered[max(0, math.ceil(len(ordered) * p / 100) - 1)] if ordered else float("nan")


def pooled(record, step):
    return [f for t in record["steps"] for m in t[step] for f in m["frames"]]


def per_trial(record, step, key):
    return [sum(m[key] for m in t[step]) for t in record["steps"]]


def summary(records):
    lines = ["| Metric | shipped profile | all of Atlas | change |", "|---|---:|---:|---:|"]

    def row(name, read, fn, digits=0):
        old, new = (fn([v for r in records if r["arm"] == arm for v in read(r)]) for arm in ("old", "new"))
        change = f"{(new / old - 1) * 100:+.1f}%" if old else ""
        lines.append(f"| {name} | {old:.{digits}f} | {new:.{digits}f} | {change} |")
    for name, key in (("Launch to first frame", "total_ms"), ("Process start to cached grid", "grid_ms")):
        row(f"{name} p50 (ms)", lambda r: r[key], lambda v: pct(v, 50))
        row(f"{name} p95 (ms)", lambda r: r[key], lambda v: pct(v, 95))
    for step in STEPS:
        row(f"{step}: main-thread CPU per trial, median (ms)", lambda r: per_trial(r, step, "main"), statistics.median)
        row(f"{step}: CPU of the whole process per trial, median (ms)", lambda r: per_trial(r, step, "whole"), statistics.median)
        for p in (50, 95):
            row(f"{step}: main-thread work per frame p{p} (ms)", lambda r: pooled(r, step), lambda v: pct(v, p), 1)
        row(f"{step}: frames over 16.7 ms of main-thread work (%)", lambda r: pooled(r, step),
            lambda v: 100 * sum(f > 16.7 for f in v) / len(v) if v else float("nan"), 1)
    row("Compiling after an update, median (s)", lambda r: [r["compile_s"]], statistics.median, 1)
    row("Memory after a trial, median PSS (MB)", lambda r: [v for v in r["pss_mb"] if v], statistics.median)
    lines.append("")
    for r in records:
        lines.append(f"block {r['block']} {r['arm']}: first {pct(r['total_ms'], 50):.0f} grid {pct(r['grid_ms'], 50):.0f} "
                     + " ".join(f"{s} cpu {statistics.median(per_trial(r, s, 'main')):.0f} p95 {pct(pooled(r, s), 95):.1f} n={len(pooled(r, s))}"
                                for s in STEPS))
    return "\n".join(lines)


if __name__ == "__main__":
    apks = {"old": sys.argv[1], "new": sys.argv[2]}
    records = []
    try:
        for index, arm in enumerate(ORDER, 1):
            records.append(block(index, arm, apks))
    finally:
        if {r["arm"] for r in records} == {"old", "new"}:
            print(summary(records), flush=True)
