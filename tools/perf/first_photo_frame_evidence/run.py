#!/usr/bin/env python3
"""First-stage capability inventory. No screenshot stream is a present ledger."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import traceback


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8")


class Recorder:
    def __init__(self, out):
        self.out = Path(out)
        self.out.mkdir(parents=True, exist_ok=True)
        self.records = []

    def command(self, name, argv, *, stdin_path=None):
        start = clocks()
        stdout = self.out / (name + ".stdout")
        stderr = self.out / (name + ".stderr")
        error = None
        code = None
        with stdout.open("wb") as o, stderr.open("wb") as e:
            try:
                data = stdin_path.read_bytes() if stdin_path is not None else None
                result = subprocess.run(argv, input=data, stdout=o, stderr=e, check=False, timeout=90)
                code = result.returncode
            except (OSError, subprocess.TimeoutExpired):
                error = traceback.format_exc()
                e.write(error.encode("utf-8"))
        row = {"name": name, "argv": [str(a) for a in argv],
               "start": start, "end": clocks(), "exit_code": code,
               "exception": error, "stdout": stdout.name, "stderr": stderr.name}
        if stdin_path is not None:
            row["stdin"] = stdin_path.name
        self.records.append(row)
        write_json(self.out / "commands.json", self.records)
        return row

    def file(self, name, source):
        dest = self.out / name
        try:
            shutil.copyfile(source, dest)
            return {"path": str(source), "artifact": name,
                    "sha256": hashlib.sha256(dest.read_bytes()).hexdigest()}
        except OSError:
            return {"path": str(source), "exception": traceback.format_exc()}


def clocks():
    return {"host_realtime_ns": time.time_ns(),
            "host_monotonic_ns": time.monotonic_ns(),
            "host_boottime_ns": time.clock_gettime_ns(time.CLOCK_BOOTTIME)}


def emulator_processes(out):
    """Actual running emulator arguments, not reconstructed action defaults."""
    processes = []
    for entry in sorted(Path("/proc").iterdir()):
        if not entry.name.isdecimal():
            continue
        try:
            executable = (entry / "exe").resolve(strict=True)
        except OSError:
            # Processes can disappear; the inventory concerns only emulator processes.
            continue
        if not (executable.name == "emulator" or executable.name.startswith("qemu-system-")):
            continue
        row = {"pid": int(entry.name), "executable": str(executable)}
        for source in ("cmdline", "maps"):
            try:
                data = (entry / source).read_bytes()
                filename = f"emulator-{entry.name}-{source}.raw"
                (out / filename).write_bytes(data)
                row[source] = filename
            except OSError:
                row[source] = {"exception": traceback.format_exc()}
        processes.append(row)
    write_json(out / "emulator-processes.json", processes)
    return processes


def probe(rec, sdk):
    emulator = str(sdk / "emulator" / "emulator")
    adb = str(sdk / "platform-tools" / "adb")
    for name, args in (
        ("emulator-version", ["-version"]),
        ("emulator-help", ["-help-all"]),
        ("emulator-gpu", ["-help-gpu"]),
        ("emulator-grpc", ["-help-grpc"]),
        ("emulator-debug-tags", ["-help-debug-tags"]),
        ("emulator-accel", ["-accel-check"]),
    ):
        rec.command(name, [emulator, *args])
    processes = emulator_processes(rec.out)
    files = []
    for path in sorted((sdk / "emulator").rglob("*.proto")):
        # Preserve exact protocol definitions, not an inference from names.
        relative = path.relative_to(sdk / "emulator").as_posix()
        target = "proto-" + hashlib.sha256(relative.encode()).hexdigest() + ".txt"
        files.append(rec.file(target, path))
    for name, path in (
        ("emulator-source.properties", sdk / "emulator/source.properties"),
        ("image-source.properties", sdk / "system-images/android-35/default/x86_64/source.properties"),
        ("image-package.xml", sdk / "system-images/android-35/default/x86_64/package.xml"),
    ):
        files.append(rec.file(name, path))
    write_json(rec.out / "installed-files.json", files)
    rec.command("emulator-file-inventory", ["find", str(sdk / "emulator"), "-type", "f"])
    rec.command("host-listeners", ["ss", "-lntp"])
    for name, args in (
        ("adb-devices", ["devices", "-l"]),
        ("guest-build", ["shell", "getprop"]),
        ("display-size", ["shell", "wm", "size"]),
        ("display-density", ["shell", "wm", "density"]),
        ("display-state", ["shell", "dumpsys", "display"]),
        ("surfaceflinger", ["shell", "dumpsys", "SurfaceFlinger"]),
        ("surfaceflinger-help", ["shell", "dumpsys", "SurfaceFlinger", "--help"]),
        ("surfaceflinger-layers", ["shell", "dumpsys", "SurfaceFlinger", "--list"]),
        ("perfetto-help", ["shell", "perfetto", "--help"]),
        ("perfetto-sources", ["shell", "perfetto", "--query"]),
        ("perfetto-sources-raw", ["shell", "perfetto", "--query-raw"]),
        ("console-help", ["emu", "help"]),
    ):
        rec.command(name, [adb, *args])
    # Independent guest clocks bracketed by host samples, NOT a join identity.
    for i in range(5):
        rec.command(f"clock-{i}", [adb, "shell", "cat /proc/uptime; date +%s.%N"])
    # Query actual trace availability with a short idle trace. This is neither
    # the app-start window nor evidence that the host has a frame callback.
    config = rec.out / "probe-trace.pbtxt"
    config.write_text(
        'buffers { size_kb: 16384 fill_policy: RING_BUFFER }\n'
        'duration_ms: 2000\n'
        'data_sources { config { name: "android.surfaceflinger.frametimeline" } }\n'
        'data_sources { config { name: "android.surfaceflinger.transactions" '
        'surfaceflinger_transactions_config { mode: MODE_ACTIVE } } }\n'
        'data_sources { config { name: "android.surfaceflinger.layers" '
        'surfaceflinger_layers_config { mode: MODE_ACTIVE '
        'trace_flags: TRACE_FLAG_BUFFERS trace_flags: TRACE_FLAG_COMPOSITION } } }\n',
        encoding="utf-8")
    # Perfetto cannot read a shell-pushed config in /data/local/tmp on API 35.
    remote = "/data/misc/perfetto-traces/atlas-host-frame-probe.pftrace"
    rec.command("trace-probe", [adb, "shell", "perfetto", "--txt", "-c", "-", "-o", remote],
                stdin_path=config)
    rec.command("trace-pull", [adb, "pull", remote, str(rec.out / "probe.pftrace")])
    return {"processes": len(processes), "installed_records": len(files)}


def report(mode, sha, observations=None):
    if mode == "capture":
        reason = "CAPTURE_ADAPTER_NOT_IMPLEMENTED"
    else:
        reason = "PROBE_ONLY_HOST_PRODUCER_AND_CROSS_DOMAIN_IDENTITY_UNVERIFIED"
    return {"schema_version": 1, "mode": mode, "diagnostic_sha": sha,
            "verdict": "INCOMPLETE", "reason_codes": [reason],
            "raw_records": ["commands.json", "emulator-processes.json", "installed-files.json"],
            "display_frames": [], "unmatched_host": [], "unmatched_guest": [],
            "observations": observations}


def main():
    mode = os.environ["EVIDENCE_MODE"]
    out = Path(os.environ["EVIDENCE_DIR"])
    sha = os.environ["DIAGNOSTIC_SHA"]
    rec = Recorder(out)
    result = report(mode, sha)
    try:
        if mode == "probe":
            result = report(mode, sha, probe(rec, Path(os.environ["ANDROID_HOME"])))
        elif mode == "capture":
            # Explicit first-stage stop. No fallback to screenrecord, sampled
            # PixelCopy, time/order joins or inferred frame completeness.
            print("CAPTURE_ADAPTER_NOT_IMPLEMENTED: inspect probe artifacts first", file=sys.stderr)
            return 2
        else:
            raise ValueError(f"Unsupported mode: {mode!r}")
        print("Probe collected; no presentation or no-flash claim")
        return 0
    except Exception:
        result["reason_codes"].append("PROBE_EXECUTION_EXCEPTION")
        result["exception"] = traceback.format_exc()
        print(result["exception"], file=sys.stderr)
        return 1
    finally:
        write_json(out / "report.json", result)


if __name__ == "__main__":
    sys.exit(main())
