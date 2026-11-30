#!/usr/bin/env python3
"""Prepare exactly the SPEECH-0 FLEURS clips for runner-local desktop proof.

No network here. Full independently pinned parquet SHA-256 values are required;
the old README's prefixes are a cross-check, not sufficient integrity evidence.
Use a fresh ephemeral directory outside the checkout; never upload its contents.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import tempfile

from speech_bench import decode_wav, load_clips, normalize, sha256_file

BASELINE = Path(__file__).parent / "results" / "host_whisper-small.json"
PARQUET_REVISION = "168de341b3db6859a9bac1c50a2ef5e3b47647e0"
DATASET_REVISION = "70bb2e84b976b7e960aa89f1c648e09c59f894dd"
PREFIX = {"en": "6428a4d04d3aac29", "nl": "a89456e5219b9cd3"}
REF_WORDS = {"en": 653, "nl": 696}
ATTRIBUTION = "Google FLEURS, CC BY 4.0, https://huggingface.co/datasets/google/fleurs"


def verify_parquet(path: Path, expected: str, language: str) -> str:
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        raise ValueError(f"{language}: expected a full lowercase SHA-256 pin")
    if not expected.startswith(PREFIX[language]):
        raise ValueError(f"{language}: pin differs from SPEECH-0 parquet prefix: {expected}")
    actual = sha256_file(path)
    if actual != expected:
        raise ValueError(f"{language}: parquet SHA-256 mismatch: expected {expected}, got {actual}")
    return actual


def prepare(en: Path, nl: Path, en_sha: str, nl_sha: str, out: Path) -> dict:
    import numpy as np

    baseline = json.loads(BASELINE.read_text(encoding="utf-8"))
    dataset = baseline["dataset"]
    if dataset["revision"] != DATASET_REVISION or dataset["seed"] != "speech-0-v1":
        raise ValueError("Unexpected SPEECH-0 baseline identity")
    hashes = {
        "en": verify_parquet(en, en_sha, "en"),
        "nl": verify_parquet(nl, nl_sha, "nl"),
    }
    out = out.resolve()
    checkout = Path(__file__).resolve().parents[2]
    if out == checkout or checkout in out.parents:
        raise ValueError("Fixture output must be outside the repository checkout")
    if out.exists():
        raise FileExistsError(f"Fixture output already exists: {out}")
    out.parent.mkdir(parents=True, exist_ok=True)
    records, public = [], {}
    # Publish only a complete fixture set. Failure removes the staging directory.
    with tempfile.TemporaryDirectory(prefix="speech1-", dir=out.parent) as tmp:
        stage = Path(tmp) / "fixtures"
        stage.mkdir()
        for lang, path in (("en", en), ("nl", nl)):
            expected_ids = dataset["sample_ids"][lang]
            if len(expected_ids) != 30 or len(set(expected_ids)) != 30:
                raise ValueError(f"{lang}: baseline must contain 30 distinct clip IDs")
            clips = load_clips(str(path), None, 30, dataset["seed"], lang)
            actual_ids = [clip["id"] for clip in clips]
            if actual_ids != expected_ids:
                raise ValueError(f"{lang}: sample ID mismatch: expected {expected_ids}, got {actual_ids}")
            words = 0
            samples = 0
            for index, clip in enumerate(clips):
                ref_count = len(normalize(clip["ref"]))
                if not ref_count:
                    raise ValueError(f"{lang} {clip['id']}: empty normalized reference")
                words += ref_count
                pcm = decode_wav(clip["bytes"])
                if pcm.ndim != 1 or not 0 < len(pcm) <= 480000 or not np.isfinite(pcm).all():
                    raise ValueError(f"{lang} {clip['id']}: invalid single-window PCM shape {pcm.shape}")
                samples += len(pcm)
                file = f"{lang}-{index:02}.f32le"
                pcm.astype("<f4", copy=False).tofile(stage / file)
                records.append({
                    "id": clip["id"], "lang": lang, "pcm": file,
                    "samples": len(pcm), "pcm_sha256": sha256_file(stage / file),
                    "reference": clip["ref"],
                })
            if words != REF_WORDS[lang]:
                raise ValueError(f"{lang}: expected {REF_WORDS[lang]} reference words, got {words}")
            public[lang] = {
                "clips": len(clips), "ref_words": words, "samples": samples,
                "sample_ids": actual_ids, "parquet_sha256": hashes[lang],
            }
        (stage / "fixtures.json").write_text(json.dumps(records, ensure_ascii=False), encoding="utf-8")
        stage.rename(out)
    return {
        "schema": "speech1-fixtures/1", "attribution": ATTRIBUTION,
        "dataset_revision": DATASET_REVISION, "parquet_revision": PARQUET_REVISION,
        "seed": dataset["seed"], "sample_rate": 16000, "pcm": "mono float32 little endian",
        "languages": public,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--en-parquet", type=Path, required=True)
    parser.add_argument("--nl-parquet", type=Path, required=True)
    parser.add_argument("--en-sha256", required=True)
    parser.add_argument("--nl-sha256", required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    report = prepare(args.en_parquet, args.nl_parquet, args.en_sha256, args.nl_sha256, args.out)
    # Aggregate only; reference text and PCM stay in the ephemeral directory.
    print(json.dumps(report, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
