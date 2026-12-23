"""Host-side regression for #997's external API 35 splash instrumentation.

Exercises the exact PNG analyzer embedded in the production emulator script with
synthetic Lapis frames; checks all six required screenshot names and raw platform
state capture. Synthetic data does not establish emulator/visual acceptance.
"""
from __future__ import annotations

from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import unittest
import zlib


HERE = Path(__file__).resolve().parent
SCRIPT = HERE / "ci_android_upgrade_emulator.sh"
DECLARED = HERE / "ui-evidence.d" / "997-splash-nav.txt"
PNG_MAGIC = bytes.fromhex("89504e470d0a1a0a")


def splash_png(*, light_glyph: bool) -> bytes:
    width, height = 240, 500
    rows = bytearray()
    for y in range(height):
        rows.append(0)  # PNG filter: None
        for x in range(width):
            colour = (38, 57, 201)
            # Retain the real validator's required centre white mark.
            if 95 <= x < 145 and 220 <= y < 280:
                colour = (255, 255, 255)
            # Deliberately sample distinct near-white and dark navigation glyphs.
            if 90 <= x < 130 and 476 <= y < 486:
                colour = (255, 255, 255) if light_glyph else (0, 0, 0)
            rows.extend(colour)

    def chunk(tag: bytes, data: bytes) -> bytes:
        return (struct.pack(">I", len(data)) + tag + data +
                struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    return (PNG_MAGIC +
            chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(bytes(rows))) +
            chunk(b"IEND", b""))


class SplashNavDiagnosticContract(unittest.TestCase):
    def test_six_unique_frames_are_declared(self):
        names = [line.strip() for line in DECLARED.read_text().splitlines()
                 if line.strip() and not line.startswith("#")]
        expected = [f"lapis997-nav-{mode}-{index}"
                    for mode in ("light", "dark") for index in range(1, 4)]
        self.assertEqual(names, expected)
        self.assertEqual(len(names), len(set(names)))

    def test_per_launch_capture_and_raw_state_are_retained(self):
        script = SCRIPT.read_text()
        self.assertIn('IMG_20010101_000000_lapis997-nav-$theme-$launch.png', script)
        self.assertIn('diag-997-splash-$theme-$launch.txt', script)
        self.assertIn('diag_full_1110 "$diag_file" "window state during cold start" adb shell dumpsys window', script)
        self.assertIn('diag_full_1110 "$diag_file" "navigation_mode" adb shell settings get secure navigation_mode', script)
        self.assertIn('diag_full_1110 "$diag_file" "navigation overlay list" adb shell cmd overlay list', script)
        self.assertIn('diag_full_1110 "$diag_file" "system night mode" adb shell cmd uimode night', script)
        self.assertIn('diag_full_1110 "$diag_file" "Android API" adb shell getprop ro.build.version.sdk', script)
        self.assertIn('echo "===== am start -W (exit_failed=$launch_failed) ====="', script)
        self.assertIn('selected_frame=%s metrics=%s', script)
        # #997 is diagnostic only: a dark navigation bar does not yet fail the U2 splash.
        self.assertIn('nav_glyphs=$nav_glyphs, non-blocking, #997', script)

    def test_png_metrics_distinguish_dark_and_light_glyphs(self):
        script = SCRIPT.read_text()
        marker = 'python3 - "$1" "$density" <<\'PY\'\n'
        self.assertIn(marker, script)
        analyzer = script.split(marker, 1)[1].split("\nPY\n", 1)[0]
        self.assertIn("nav_top6=", analyzer)
        self.assertIn("nav_dark=", analyzer)
        self.assertIn("nav_lapis=", analyzer)
        with tempfile.TemporaryDirectory() as tmp:
            image = Path(tmp) / "splash.png"
            for light in (False, True):
                with self.subTest(light=light):
                    image.write_bytes(splash_png(light_glyph=light))
                    proc = subprocess.run(
                        [sys.executable, "-c", analyzer, str(image), "160"],
                        capture_output=True, text=True, timeout=15)
                    self.assertEqual(proc.returncode, 0, proc.stderr)
                    fields = dict(re.findall(r"(\w+)=([^ ]+)", proc.stdout))
                    self.assertGreater(int(fields["nav_lapis"]), 0)
                    self.assertIn("#2639C9:", fields["nav_top6"])
                    self.assertGreater(int(fields["nav_light" if light else "nav_dark"]), 0)
                    self.assertEqual(int(fields["nav_glyphs"]), int(fields["nav_light"]))
                    self.assertGreaterEqual(int(fields["nav_glyphs"]), 40) if light else self.assertEqual(int(fields["nav_glyphs"]), 0)


if __name__ == "__main__":
    unittest.main()
