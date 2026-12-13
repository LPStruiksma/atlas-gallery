#!/usr/bin/env python3
"""Run the JVM harness through a private pipe; report only aggregate evidence."""
import argparse
import json
import math
import re
from pathlib import Path
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from speech_bench import Whisper, aggregate, environment, score_pair, sha256_file

MODEL_FILES = ("onnx/encoder_model_quantized.onnx", "onnx/decoder_model_merged_quantized.onnx",
               "tokenizer.json", "generation_config.json", "preprocessor_config.json")
LIMITS = {"en": (653, .078), "nl": (696, .256)}


def validate_metadata(metadata):
    # The JVM host emits metadata only after its model-open rejection,
    # silence and native-close checks. A forged, skipped or malformed
    # terminal record must never look like completed proof.
    for key in ("model_failure_smoke", "digital_silence_smoke", "close_contract_smoke"):
        if metadata.get(key) != "passed":
            raise ValueError(f"JVM host smoke check missing or unsuccessful: {key}: {metadata.get(key)!r}")
    load = metadata.get("model_load_s")
    if type(load) not in (int, float) or not math.isfinite(load) or load <= 0:
        raise ValueError(f"Invalid JVM model load time: {load!r}")
    for key in ("java", "os", "arch"):
        if not isinstance(metadata.get(key), str) or not metadata[key].strip():
            raise ValueError(f"Missing JVM environment metadata: {key}")


def main():
    import numpy as np
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--model", type=Path, required=True)
    p.add_argument("--fixtures", type=Path, required=True)
    p.add_argument("--launcher", type=Path, required=True)
    p.add_argument("--model-pins", type=Path, required=True,
                   help="JSON with independently pinned revision and full sha256 map under files")
    p.add_argument("--fixture-report", type=Path, required=True)
    p.add_argument("--out", type=Path, required=True)
    a = p.parse_args()
    pins = json.loads(a.model_pins.read_text())
    revision = pins.get("revision")
    if not isinstance(revision, str) or not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ValueError(f"Invalid pinned model revision: {revision!r}")
    expected_files = pins.get("files")
    if not isinstance(expected_files, dict) or set(expected_files) != set(MODEL_FILES):
        raise ValueError(f"Invalid model pin file set: {expected_files!r}")
    for name in MODEL_FILES:
        digest = expected_files[name]
        if not isinstance(digest, str) or not re.fullmatch(r"[0-9a-f]{64}", digest):
            raise ValueError(f"Invalid model SHA-256 pin for {name}: {digest!r}")
    actual = {name: sha256_file(a.model / name) for name in MODEL_FILES}
    if actual != pins["files"]:
        raise ValueError(f"Model identity mismatch: expected {pins['files']}, got {actual}")
    fixture_report = json.loads(a.fixture_report.read_text())
    entries = json.loads((a.fixtures / "fixtures.json").read_text())
    lookup = {(e["lang"], e["id"]): e for e in entries}
    for lang, (words, _) in LIMITS.items():
        ids = sorted(e["id"] for e in entries if e["lang"] == lang)
        if len(ids) != 30 or len(set(ids)) != 30 or ids != fixture_report["languages"][lang]["sample_ids"]:
            raise ValueError(f"{lang}: wrong fixture identity: {ids}")
        if sum(score_pair(e["reference"], "")["ref_words"] for e in entries if e["lang"] == lang) != words:
            raise ValueError(f"{lang}: wrong reference word count")
    if len(entries) != 60 or len(lookup) != 60:
        raise ValueError("Expected 60 distinct clips")
    # Verify the bytes consumed by the JVM before trusting any Kotlin score.
    # Python checks again before its own inference; a bad fixture must not run
    # unchecked through the JVM. The entry filenames come from fixture JSON,
    # so reject paths outside the ephemeral fixture directory.
    for entry in entries:
        name = entry["pcm"]
        if not re.fullmatch(r"(en|nl)-[0-9]{2}\.f32le", name):
            raise ValueError(f"Invalid PCM fixture filename: {name}")
        path = a.fixtures / name
        if sha256_file(path) != entry["pcm_sha256"]:
            raise ValueError(f"PCM hash mismatch before JVM inference: {entry['id']}")
        # A digest only proves identity, not that the JVM receives valid float PCM.
        # Check the documented one-window contract before native inference starts.
        count = entry["samples"]
        if not isinstance(count, int) or isinstance(count, bool) or not 1 <= count <= 480000:
            raise ValueError(f"Invalid PCM sample count before JVM inference: {entry['id']}")
        audio = np.fromfile(path, dtype="<f4")
        if len(audio) != count or not np.isfinite(audio).all():
            raise ValueError(f"Invalid PCM samples before JVM inference: {entry['id']}")
    # GNU time captures peak resident memory separately from hypotheses.
    # stderr is inherited for full native diagnostics; stdout is never logged.
    import tempfile
    with tempfile.TemporaryDirectory(prefix="speech1-rss-") as tmp:
        rss = Path(tmp) / "rss"
        process = subprocess.Popen(
            ["/usr/bin/time", "-f", "%M", "-o", str(rss), str(a.launcher.resolve()),
             str(a.model.resolve()), str(a.fixtures.resolve())],
            stdout=subprocess.PIPE, text=True, encoding="utf-8")
        kotlin, seen, metadata = [], set(), None
        try:
            for line in process.stdout:
                try:
                    row = json.loads(line)
                except json.JSONDecodeError as error:
                    # Preserve the specific parse error, while withholding the raw
                    # hypothesis/transport line (which may contain benchmark text).
                    raise RuntimeError(f"Invalid host hypothesis protocol: {error}") from error
                if not isinstance(row, dict):
                    raise ValueError(f"Host record must be a JSON object, got {type(row).__name__}")
                kind = row.get("kind")
                if kind == "metadata":
                    if metadata is not None:
                        raise ValueError("Duplicate host metadata")
                    if seen != set(lookup):
                        raise ValueError(f"Host metadata arrived before all clips: {set(lookup) - seen}")
                    metadata = row
                    continue
                if kind != "clip":
                    raise ValueError(f"Unexpected host protocol record kind: {kind!r}")
                if metadata is not None:
                    raise ValueError("Host clip arrived after terminal metadata")
                key = (row["lang"], row["id"])
                if key not in lookup or key in seen:
                    raise ValueError(f"Unexpected or duplicate clip: {key}")
                entry = lookup[key]
                if (type(row["samples"]) is not int or row["samples"] != entry["samples"]
                        or type(row["wall_s"]) not in (int, float)
                        or not math.isfinite(row["wall_s"]) or row["wall_s"] <= 0):
                    raise ValueError(f"Invalid host timing or length: {key}")
                if not isinstance(row.get("hypothesis"), str):
                    raise ValueError(f"Host hypothesis is not text: {key}")
                kotlin.append({"lang": key[0], "id": key[1], "audio_s": entry["samples"] / 16000,
                               "wall_s": row["wall_s"], **score_pair(entry["reference"], row["hypothesis"])})
                seen.add(key)
        finally:
            process.stdout.close()
            if sys.exc_info()[0] is not None:
                process.kill()
            status = process.wait()
        if status != 0:
            raise RuntimeError(f"JVM inference exited {status}")
        if seen != set(lookup) or metadata is None:
            raise ValueError(f"Missing JVM clips: {set(lookup) - seen}")
        validate_metadata(metadata)
        # GNU time reports peak RSS in KiB. Reject empty, malformed or
        # impossible measurements rather than publishing a false proof value.
        try:
            peak_rss_kib = int(rss.read_text().strip())
        except ValueError as error:
            raise ValueError(f"Invalid JVM peak RSS measurement: {error}") from error
        if peak_rss_kib <= 0:
            raise ValueError(f"Invalid JVM peak RSS measurement: {peak_rss_kib} KiB")
        kotlin_rss = peak_rss_kib / 1024

    pre = json.loads((a.model / "preprocessor_config.json").read_text())
    python = Whisper(str(a.model), MODEL_FILES[0], MODEL_FILES[1],
                     np.array(pre["mel_filters"], dtype="float32"), 4)
    def pcm(entry):
        path = a.fixtures / entry["pcm"]
        if sha256_file(path) != entry["pcm_sha256"]:
            raise ValueError(f"PCM hash mismatch: {entry['id']}")
        audio = np.fromfile(path, dtype="<f4")
        if len(audio) != entry["samples"] or not np.isfinite(audio).all():
            raise ValueError(f"Invalid PCM: {entry['id']}")
        return audio
    for lang in LIMITS:
        python.transcribe_audio(pcm(next(e for e in entries if e["lang"] == lang)), lang)
    observations = []
    for entry in entries:
        audio = pcm(entry)
        start = time.perf_counter()
        hypothesis = python.transcribe_audio(audio, entry["lang"])
        elapsed = time.perf_counter() - start
        observations.append({"lang": entry["lang"], "id": entry["id"], "audio_s": len(audio) / 16000,
                             "wall_s": elapsed, **score_pair(entry["reference"], hypothesis)})
    import resource
    kr, pr = aggregate(kotlin), aggregate(observations)
    failures = []
    for lang, (words, limit) in LIMITS.items():
        # Use raw counts, not rounded report ratios, for acceptance.
        def wer(row):
            return (row["substitutions"] + row["deletions"] + row["insertions"]) / words
        k, q = wer(kr[lang]), wer(pr[lang])
        if kr[lang]["ref_words"] != words or pr[lang]["ref_words"] != words:
            failures.append(f"{lang}: wrong word count")
        if k > limit:
            failures.append(f"{lang}: Kotlin WER {k:.6f} exceeds ceiling {limit:.6f} (Python {q:.6f})")
        if abs(k - q) > .02:
            failures.append(f"{lang}: absolute Kotlin/Python WER drift {abs(k - q):.6f} > 0.020000 (Kotlin {k:.6f}, Python {q:.6f})")
    if python.loop_stops:
        failures.append(f"Python loop guard stops: {python.loop_stops}")
    report = {"schema": "speech1-host-proof/1", "model": {"revision": pins["revision"], "files": actual,
              "bytes": sum((a.model / name).stat().st_size for name in MODEL_FILES)},
              "fixtures": fixture_report, "kotlin": {"results": kr, "peak_rss_mb": kotlin_rss,
              "environment": metadata}, "python": {"results": pr, "model_load_s": python.load_s,
              "peak_rss_mb": resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024,
              "environment": environment()}, "failures": failures}
    a.out.write_text(json.dumps(report, indent=2, sort_keys=True))
    print(json.dumps(report, indent=2, sort_keys=True))
    if failures:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
