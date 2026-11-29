#!/usr/bin/env python3
"""Decide whether a pull request needs the emulator suite.

Reads changed paths (one per line) on stdin and prints `ui=true` or `ui=false` for
$GITHUB_OUTPUT. Reasons go to stderr. Any doubt means `ui=true`: the suite runs.

ui=false only when every changed path is one of:
- documentation (`docs/**`, `changelog.d/**`, a root `*.md`), or outside the app and the
  workflow's trigger paths;
- JVM unit tests (`app/src/test/**`);
- app Kotlin/Java source under `app/src/main/` whose content at --rev has no Compose
  (`androidx.compose` or `@Composable`), i.e. the JVM-only case of EMULATOR_TESTS.md rule 7.
"""
import argparse
import subprocess
import sys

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
}
COMPOSE_MARKERS = ("androidx.compose", "@Composable")


def read_at(rev, path):
    try:
        return subprocess.run(["git", "show", f"{rev}:{path}"], check=True,
                              capture_output=True, text=True).stdout
    except (subprocess.CalledProcessError, UnicodeDecodeError):
        return None  # deleted, binary or unreadable: treated as needing the suite


def path_needs_ui(path, reader):
    if path in ALWAYS_UI_FILES or path.startswith(ALWAYS_UI_PREFIXES):
        return True, "build, resource, androidTest or emulator script path"
    if path.startswith("app/src/test/"):
        return False, "JVM unit test"
    if path.startswith("app/src/main/") and path.endswith((".kt", ".java")):
        text = reader(path)
        if text is None:
            return True, "source deleted or unreadable at the PR merge commit"
        if any(marker in text for marker in COMPOSE_MARKERS):
            return True, "source uses Compose"
        return False, "JVM-only source (no Compose)"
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
    paths = [line.strip() for line in sys.stdin if line.strip()]
    ui, reasons = decide(paths, lambda p: read_at(args.rev, p))
    for line in reasons:
        print(line, file=sys.stderr)
    print(f"ui={'true' if ui else 'false'}")


if __name__ == "__main__":
    main()
