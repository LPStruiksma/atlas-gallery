#!/usr/bin/env python3
"""Decide whether a pull request needs the emulator suite.

Reads NUL-separated changed paths on stdin and prints `ui=true` or `ui=false` for
$GITHUB_OUTPUT. Reasons go to stderr. Any doubt means `ui=true`: the suite runs.

ui=false only when every changed path is outside the app and the workflow's
trigger paths, or confined to the JVM test source set (`app/src/test/**`).
Production-source isolation requires positive whole-diff/call-site evidence
under EMULATOR_TESTS.md rule 7. A path or absence of Compose cannot prove that,
so production changes conservatively run the suite automatically.
"""
import argparse
import os
import subprocess
import sys
import traceback

ALWAYS_UI_PREFIXES = (
    "app/src/androidTest/",
    "app/src/main/res/",
    "app/src/main/assets/",
    "gradle/",
    ".github/workflows/build-apk.yml",
    "scripts/ci_android_upgrade_emulator.sh",
    "scripts/ci_ui_evidence.sh",
    "scripts/ci_enable_kvm.sh",
    "scripts/ci_install_emulator_image.sh",
)
ALWAYS_UI_FILES = {
    "app/src/main/AndroidManifest.xml",
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle.properties",
    "app/build.gradle.kts",
    "app/proguard-rules.pro",
    ".github/workflows/review-emulator-trigger.yml",
    "scripts/ci_emulator_scope.py",
    "scripts/test_ci_emulator_scope.py",
    "scripts/ci_suite_partition.py",
    "scripts/ci_suite_weights.json",
    "scripts/test_ci_suite_partition.py",
    "scripts/ci_emulator_carry_forward.py",
    "scripts/test_ci_emulator_carry_forward.py",
    "scripts/ci_emulator_carry_plan.sh",
    "scripts/test_ci_emulator_carry_plan.py",
    "scripts/ci_emulator_main_merge.py",
    "scripts/test_ci_emulator_main_merge.py",
}


def read_at(rev, path):
    cmd = ["git", "show", f"{rev}:{path}"]
    try:
        result = subprocess.run(cmd, check=True, capture_output=True)
    except (subprocess.CalledProcessError, OSError) as exc:
        print(f"Source read failed: command={cmd!r}", file=sys.stderr)
        if isinstance(exc, subprocess.CalledProcessError):
            print(f"exit={exc.returncode}; stdout={exc.stdout!r}; stderr={exc.stderr!r}",
                  file=sys.stderr)
        traceback.print_exc(file=sys.stderr)
        return None
    try:
        return result.stdout.decode("utf-8")
    except UnicodeDecodeError:
        print(f"Source decode failed: command={cmd!r}; exit={result.returncode}; "
              f"stdout={result.stdout!r}; stderr={result.stderr!r}", file=sys.stderr)
        traceback.print_exc(file=sys.stderr)
        return None


def path_needs_ui(path, reader):
    if path in ALWAYS_UI_FILES or path.startswith(ALWAYS_UI_PREFIXES):
        return True, "build, resource, androidTest or emulator script path"
    if path.startswith("app/src/test/"):
        return False, "JVM unit test"
    if path.startswith("app/src/main/") and path.endswith((".kt", ".java")):
        text = reader(path)
        if text is None:
            return True, "source deleted or unreadable at the PR merge commit"
        return True, "production source: Android-runtime isolation not proven by path/content"
    if path.startswith("app/"):
        return True, "other app path"
    return False, "outside the app"


def decide(paths, reader):
    reasons = []
    ui = False
    for path in paths:
        need, why = path_needs_ui(path, reader)
        reasons.append(f"{'UI ' if need else 'skip'} {path}: {why}")
        ui = ui or need
    if not paths:
        reasons.append("no changed paths read: running the suite")
        ui = True
    return ui, reasons


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--rev", required=True)
    args = parser.parse_args()
    paths = [os.fsdecode(path) for path in sys.stdin.buffer.read().split(b"\0") if path]
    ui, reasons = decide(paths, lambda p: read_at(args.rev, p))
    for line in reasons:
        print(line, file=sys.stderr)
    print(f"ui={'true' if ui else 'false'}")


if __name__ == "__main__":
    main()
