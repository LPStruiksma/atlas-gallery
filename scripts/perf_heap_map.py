#!/usr/bin/env python3
"""THROWAWAY (never a PR): what Atlas holds on the Java heap with a large library, as Android's own heap dumps.

The debug build, one emulator, invented pictures only. A dump after a forced collection at rest on every page,
first with an empty library and then with the large one. The dumps are read elsewhere.
"""
import re
import subprocess
import sys
import time

PKG = "nl.atlas.gallery"
OUT = sys.argv[1]


def adb(*args, check=True, timeout=900):
    done = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)
    if check and done.returncode != 0:
        raise SystemExit(f"adb {' '.join(args)} exit={done.returncode}\n{done.stdout}\n{done.stderr}")
    return (done.stdout + (done.stderr if check is False else "")).replace("\r", "")


def sh(command, check=True):
    return adb("shell", command, check=check)


def picture(name):
    with open(f"{OUT}/{name}.png", "wb") as out:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=out, timeout=60)


def nodes():
    for _ in range(4):
        answer = sh("uiautomator dump /data/local/tmp/ui.xml", check=False)
        if "dumped to" in answer:
            break
        print(f"uiautomator: {answer.strip()}", flush=True)
        time.sleep(3)
    found = []
    for node in re.findall(r"<node [^>]*>", sh("cat /data/local/tmp/ui.xml", check=False)):
        words = " | ".join(w for w in re.findall(r'(?:text|content-desc)="([^"]*)"', node) if w)
        x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', node).groups())
        if words:
            found.append((words, (x1 + x2) // 2, (y1 + y2) // 2))
    return found


def tap(words, lowest=False):
    there = nodes()
    hits = [n for n in there if re.search(words, n[0])]
    if not hits:
        print(f"nothing says {words!r}; on screen: {[n[0][:60] for n in there]}", flush=True)
        return False
    hit = max(hits, key=lambda n: n[2]) if lowest else hits[0]
    print(f"tap {hit}", flush=True)
    sh(f"input tap {hit[1]} {hit[2]}")
    time.sleep(3)
    return True


def dump(name):
    picture(name)
    print(f"== {name}\n" + sh(f"dumpsys meminfo {PKG}", check=False), flush=True)
    print(sh(f"am dumpheap -g {PKG} /data/local/tmp/{name}.hprof", check=False).strip(), flush=True)
    size = -1
    for _ in range(120):
        now = int((sh(f"stat -c %s /data/local/tmp/{name}.hprof", check=False).strip().split() or ["0"])[0] or 0)
        if now == size and now > 1_000_000:
            break
        size = now
        time.sleep(3)
    adb("pull", f"/data/local/tmp/{name}.hprof", f"{OUT}/{name}.hprof")
    sh(f"rm /data/local/tmp/{name}.hprof")
    subprocess.run(["gzip", "-1", "-f", f"{OUT}/{name}.hprof"], check=True)


def start(rows):
    sh("logcat -c")
    print(sh(f"am start -W -n {PKG}/.MainActivity"), flush=True)
    began = time.time()
    while time.time() - began < 900:
        log = sh("logcat -d -s ATLAS_SCAN", check=False)
        done = [l for l in log.splitlines() if "outcome=SUCCESS" in l]
        if done and (rows == 0 or any(int(m) >= rows for l in done for m in re.findall(r"rows=(\d+)", l))):
            print("\n".join(log.splitlines()[-12:]), flush=True)
            return
        time.sleep(5)
    print("no scan in 900 s:\n" + sh("logcat -d -t 400", check=False), flush=True)


def round_trip(tag):
    time.sleep(30)
    dump(f"{tag}-1-pictures")
    if tag == "empty":
        return
    for _ in range(4):
        sh("input swipe 540 1700 540 500 90")
        time.sleep(1.2)
    sh("input tap 540 1100")
    time.sleep(3)
    for _ in range(5):
        sh("input swipe 900 1200 150 1200 120")
        time.sleep(1)
    dump(f"{tag}-2-viewer")
    sh("input keyevent KEYCODE_BACK")
    time.sleep(2)
    if tap(r"^(Albums|Collections)", lowest=True):
        time.sleep(90)
        dump(f"{tag}-3-albums")
    if tap(r"^Search", lowest=True) or tap(r"Search"):
        time.sleep(10)
        sh("input text 2019")
        time.sleep(20)
        dump(f"{tag}-4-search")
        sh("input keyevent KEYCODE_BACK")
        sh("input keyevent KEYCODE_BACK")
        time.sleep(3)
    if tap(r"^Pictures", lowest=True):
        time.sleep(20)
    dump(f"{tag}-5-back")


if __name__ == "__main__":
    for permission in ("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"):
        sh(f"pm grant {PKG} android.permission.{permission}")
    tag = sys.argv[2]
    start(int(sys.argv[3]))
    round_trip(tag)
    sh(f"am force-stop {PKG}")
