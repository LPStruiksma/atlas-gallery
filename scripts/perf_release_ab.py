#!/usr/bin/env python3
"""PERF-R8-1 (#1232): the release build without and with R8, on one emulator.

Both APKs come from the same commit and get the same throwaway key, so they
replace each other in place and use the same library, permissions and data.
Order A-B-B-A-A-B-B-A. In every block the Baseline Profile is installed and
compiled first, as Android does overnight on a phone. Numbers:
- cold start: `am start -W` TotalTime, and Atlas's own process start to cached
  Photos grid (`cold_start_ms` of the Performance page);
- fling: main-thread work per drawn frame (gfxinfo framestats, input handling
  to handover to the render thread) and main-thread CPU time per fling;
- memory after a start: dumpsys meminfo TOTAL PSS.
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
ORDER = ["off", "on", "on", "off", "off", "on", "on", "off"]
STARTS = 12
FLINGS = 8
PREFS = f"/data/data/{PKG}/shared_prefs/atlas_perf.xml"


def adb(*args, check=True, timeout=300):
    done = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)
    if check and done.returncode != 0:
        raise SystemExit(f"adb {' '.join(args)} exit={done.returncode}\n{done.stdout}\n{done.stderr}")
    return (done.stdout + (done.stderr if check is False else "")).replace("\r", "")


def sh(command, check=True):
    return adb("shell", command, check=check)


def samples(metric):
    text = sh(f"cat {PREFS}", check=False)
    found = re.search(rf'name="v\d+\.{metric}">([^<]*)<', text)
    return [float(v) for v in found.group(1).split(",") if v] if found else []


def main_thread_cpu_ms(pid):
    return int(sh(f"cat /proc/{pid}/task/{pid}/schedstat").split()[0]) / 1e6


def frames():
    """Main-thread work of each drawn frame since the last reset, in ms."""
    out, header = [], None
    for line in sh(f"dumpsys gfxinfo {PKG} framestats").splitlines():
        cells = line.strip().rstrip(",").split(",")
        if cells[0] == "Flags":
            header = {name: i for i, name in enumerate(cells)}
        elif header and len(cells) == len(header) and cells[0].isdigit():
            if int(cells[0]) != 0:
                continue  # first frame of a window, or one Android tells us to skip
            begun = int(cells[header["HandleInputStart"]])
            handed = int(cells[header["SyncQueued"]])
            if begun > 0 and handed >= begun:
                out.append((handed - begun) / 1e6)
    return out


def start():
    text = sh(f"am start -W -n {PKG}/.MainActivity")
    if "LaunchState: COLD" not in text:
        raise SystemExit(f"not a cold start:\n{text}")
    return int(re.search(r"TotalTime: (\d+)", text).group(1))


def block(index, arm, apks):
    adb("install", "-r", apks[arm], timeout=600)
    for permission in ("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"):
        sh(f"pm grant {PKG} android.permission.{permission}")
    sh(f"am force-stop {PKG}")
    start()
    time.sleep(12)  # the scan publishes and the catalogue cache is written
    profile = sh(f"am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE "
                 f"-n {PKG}/androidx.profileinstaller.ProfileInstallReceiver", check=False)
    time.sleep(2)
    sh("input keyevent KEYCODE_HOME")
    time.sleep(1)
    sh(f"am force-stop {PKG}")
    compiled = sh(f"cmd package compile -m speed-profile -f {PKG}", check=False)
    dexopt = [l.strip() for l in sh(f"dumpsys package dexopt | grep -A6 '\\[{PKG}\\]'", check=False).splitlines()]
    print(f"block={index} arm={arm} profile={' '.join(profile.split())} compile={compiled.strip()} dexopt={dexopt}", flush=True)
    sh(f"rm -f {PREFS} {PREFS}.bak")
    total, pss = [], []
    for i in range(STARTS):
        sh(f"am force-stop {PKG}")
        time.sleep(1)
        total.append(start())
        time.sleep(3)
        if i in (0, STARTS - 1):
            found = re.search(r"TOTAL PSS:\s+(\d+)", sh(f"dumpsys meminfo {PKG}"))
            pss.append(int(found.group(1)) / 1024 if found else None)
        sh("input keyevent KEYCODE_HOME")
        time.sleep(1)
    grid = samples("cold_start_ms")
    sh(f"am force-stop {PKG}")
    start()
    time.sleep(6)
    pid = sh(f"pidof {PKG}").strip()
    work, cpu = [], []
    for i in range(FLINGS):
        sh(f"dumpsys gfxinfo {PKG} reset")
        before = main_thread_cpu_ms(pid)
        sh("input swipe 540 1700 540 500 90")
        time.sleep(1.3)
        cpu.append(main_thread_cpu_ms(pid) - before)
        drawn = frames()
        if len(drawn) < 10:
            print(f"warning: fling {i} drew {len(drawn)} frames", flush=True)
        work.append(drawn)
    sh("input keyevent KEYCODE_HOME")
    time.sleep(1)
    crash = sh("logcat -b crash -d", check=False)
    if PKG in crash:
        raise SystemExit(f"crash in arm {arm}:\n{crash}")
    record = dict(block=index, arm=arm, total_ms=total, grid_ms=grid, pss_mb=pss,
                  fling_main_cpu_ms=cpu, fling_frame_work_ms=work)
    print("RAW " + json.dumps(record), flush=True)
    return record


def pct(values, p):
    ordered = sorted(values)
    return ordered[max(0, math.ceil(len(ordered) * p / 100) - 1)] if ordered else float("nan")


def summary(records):
    lines = ["| Metric | R8 off | R8 on | change |", "|---|---:|---:|---:|"]
    def row(name, read, fn, digits=0):
        off, on = (fn([v for r in records if r["arm"] == arm for v in read(r)]) for arm in ("off", "on"))
        lines.append(f"| {name} | {off:.{digits}f} | {on:.{digits}f} | {(on / off - 1) * 100:+.1f}% |" if off else
                     f"| {name} | {off:.{digits}f} | {on:.{digits}f} | |")
    for name, key in (("Launch to first frame", "total_ms"), ("Process start to cached grid", "grid_ms")):
        row(f"{name} p50 (ms)", lambda r: r[key], lambda v: pct(v, 50))
        row(f"{name} p95 (ms)", lambda r: r[key], lambda v: pct(v, 95))
    pooled = lambda r: [f for fling in r["fling_frame_work_ms"] for f in fling]
    for p in (50, 95, 99):
        row(f"Fling: main-thread work per frame p{p} (ms)", pooled, lambda v: pct(v, p), 1)
    row("Fling: frames over 16.7 ms of main-thread work (%)", pooled,
        lambda v: 100 * sum(f > 16.7 for f in v) / len(v), 1)
    row("Main-thread CPU per fling, median (ms)", lambda r: r["fling_main_cpu_ms"], statistics.median)
    row("Memory after a start, median PSS (MB)", lambda r: [v for v in r["pss_mb"] if v], statistics.median)
    lines.append("")
    lines.append("Per block, p50: " + "; ".join(
        f"{r['block']} {r['arm']} first {pct(r['total_ms'], 50):.0f} grid {pct(r['grid_ms'], 50):.0f} "
        f"frame {pct(pooled(r), 50):.1f} cpu {statistics.median(r['fling_main_cpu_ms']):.0f}" for r in records))
    lines.append("Samples: " + ", ".join(
        f"{arm} {sum(len(r['total_ms']) for r in records if r['arm'] == arm)} starts, "
        f"{sum(len(r['grid_ms']) for r in records if r['arm'] == arm)} grid times, "
        f"{sum(len(pooled(r)) for r in records if r['arm'] == arm)} fling frames" for arm in ("off", "on")))
    return "\n".join(lines)


if __name__ == "__main__":
    apks = {"off": sys.argv[1], "on": sys.argv[2]}
    records = []
    try:
        for index, arm in enumerate(ORDER, 1):
            records.append(block(index, arm, apks))
    finally:
        if {r["arm"] for r in records} == {"off", "on"}:
            print(summary(records), flush=True)
