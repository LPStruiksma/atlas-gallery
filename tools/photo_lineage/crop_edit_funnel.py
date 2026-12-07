"""Offline, disposable crop/edit retrieval-to-verification experiment.

All images are procedural except optional, already-installed SHA-pinned CC0/public
sample images. Every edge is review-only; neither ranking nor geometry proves
a common shutter or permits grouping, keeping or deleting anything.
"""
from __future__ import annotations

import argparse
from collections import Counter, defaultdict
from hashlib import sha256
import json
import math
import platform
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from time import perf_counter
import traceback

import cv2
import numpy as np
from PIL import Image, __version__ as pillow_version

from .benchmark import textured
from .bounded_posting_query import PostingBudgetExceeded
from .matcher import compare_arrays, read_grayscale
from .public_domain_smoke import PINNED_PHOTOS, _bundled_root, _read_pinned_photo
from .retrieval import MAX_SIDE, index_folder, shortlist
from .same_scene_adversary import simulated_frame

FRACTIONS = (0.75, 0.42, 0.20)
CORNERS = ("northwest", "southeast")
CONTROLS = ("resize", "rotate", "tone", "jpeg")
CONDITIONS = tuple(
    (f"crop_{int(fraction * 100)}_{corner}_{mode}", fraction, corner, mode)
    for fraction in FRACTIONS for corner in CORNERS
    for mode in ("crop", "compound")
) + tuple((f"{mode}_only", 1.0, "none", mode) for mode in CONTROLS)
VERDICTS = ("candidate", "review", "unknown")
TOP_K = 20


def _logo(gray: np.ndarray) -> np.ndarray:
    out = gray.copy()
    cv2.putText(out, "ATLAS", (max(4, out.shape[1] // 7), out.shape[0] // 2),
                cv2.FONT_HERSHEY_SIMPLEX, 0.7, 240, 2, cv2.LINE_AA)
    return out


def _jpeg(gray: np.ndarray) -> np.ndarray:
    encoded_ok, encoded = cv2.imencode(
        ".jpg", gray, [cv2.IMWRITE_JPEG_QUALITY, 58])
    if not encoded_ok:
        raise ValueError("OpenCV JPEG encoding failed")
    decoded = cv2.imdecode(encoded, cv2.IMREAD_GRAYSCALE)
    if decoded is None:
        raise ValueError("OpenCV JPEG decoding failed")
    return decoded


def edit(gray: np.ndarray, condition: tuple) -> np.ndarray:
    """Predeclared off-center area crops and isolated/compound controls."""
    name, fraction, corner, mode = condition
    if (type(gray) is not np.ndarray or gray.dtype != np.uint8
            or gray.ndim != 2 or min(gray.shape) < 256 or max(gray.shape) > 360
            or condition not in CONDITIONS):
        raise ValueError(f"Unsupported crop/edit input or condition {name}")
    h, w = gray.shape
    out = gray.copy()
    if corner != "none":
        scale = math.sqrt(fraction)
        crop_h, crop_w = max(48, round(h * scale)), max(48, round(w * scale))
        y = 0 if corner == "northwest" else h - crop_h
        x = 0 if corner == "northwest" else w - crop_w
        out = out[y:y + crop_h, x:x + crop_w].copy()
    if mode in ("resize", "compound"):
        out = cv2.resize(out, (max(64, round(out.shape[1] * 1.3)),
                               max(64, round(out.shape[0] * 1.3))),
                         interpolation=cv2.INTER_LINEAR)
    if mode in ("rotate", "compound"):
        hh, ww = out.shape
        matrix = cv2.getRotationMatrix2D((ww / 2, hh / 2), 27.0, 1.0)
        out = cv2.warpAffine(out, matrix, (ww, hh),
                             borderMode=cv2.BORDER_CONSTANT, borderValue=127)
    if mode in ("tone", "compound"):
        out = np.uint8(np.clip(255 * np.power(out.astype(np.float32) / 255, 0.72),
                               0, 255))
    if mode in ("jpeg", "compound"):
        out = _jpeg(out)
    return out


def _failure(exc: Exception, *, phase: str, source: str, condition: str) -> dict:
    """Retain the full original non-sensitive failure, never a generic code."""
    return {"phase": phase, "source": source, "condition": condition,
            "exception_type": type(exc).__name__, "message": str(exc),
            "arguments": repr(exc.args), "traceback": traceback.format_exc()}


def _revision() -> dict:
    try:
        proc = subprocess.run(["git", "rev-parse", "HEAD"], capture_output=True,
                              text=True, check=True)
        return {"sha": proc.stdout.strip(), "verified": True}
    except (OSError, subprocess.CalledProcessError) as exc:
        return {"sha": None, "verified": False,
                "diagnostic": {"type": type(exc).__name__, "message": str(exc),
                               "stdout": getattr(exc, "stdout", None),
                               "stderr": getattr(exc, "stderr", None)}}


def _summarize(cases: list[dict]) -> dict:
    buckets = {"condition": defaultdict(Counter), "source": defaultdict(Counter),
               "scene": defaultdict(Counter), "cohort": defaultdict(Counter),
               "truth_class": defaultdict(Counter)}
    for case in cases:
        for dimension in buckets:
            key = case[{"condition": "condition", "source": "source",
                        "scene": "scene", "cohort": "cohort",
                        "truth_class": "truth"}[dimension]]
            counter = buckets[dimension][key]
            counter["attempted"] += 1
            status = case["status"]
            counter[f"status_{status}"] += 1
            if status != "complete":
                continue
            counter["completed"] += 1
            if case["truth"] == "derived":
                counter["derived_completed"] += 1
                rank = case["target_rank"]
                counter["rank_1"] += rank is not None and rank <= 1
                counter["rank_5"] += rank is not None and rank <= 5
                counter["rank_20"] += rank is not None and rank <= 20
                counter["retrieval_miss"] += rank is None
                if rank is not None:
                    verdict = case["target_verdict"]
                    counter[f"verifier_{verdict}"] += 1
                    counter["verifier_abstention"] += verdict == "unknown"
            else:
                counter["negative_completed"] += 1
                counter["negative_review_offers"] += case["review_offers"]
                counter["negative_queries_with_offer"] += case["review_offers"] > 0
                for verdict in VERDICTS:
                    counter[f"negative_{verdict}"] += case["verdicts"][verdict]
    return {dimension: {key: dict(sorted(counter.items()))
                        for key, counter in sorted(group.items())}
            for dimension, group in buckets.items()}


def run(*, scenes: int = 2, families: int = 2, distractors: int = 4,
        size: int = 288, algorithm: str = "orb", public: bool = False,
        max_posting_visits: int = 50000,
        max_distinct_documents: int = 1000) -> dict:
    """Execute real SQLite retrieval and OpenCV verification on temporary files."""
    if (type(scenes) is not int or not 1 <= scenes <= 3
            or type(families) is not int or not 1 <= families <= 3
            or type(distractors) is not int or not 0 <= distractors <= 12
            or type(size) is not int or not 256 <= size <= 360
            or type(algorithm) is not str or algorithm not in ("orb", "sift", "akaze")
            or type(public) is not bool
            or type(max_posting_visits) is not int
            or not 1 <= max_posting_visits <= 10_000_000
            or type(max_distinct_documents) is not int
            or not 1 <= max_distinct_documents <= 1_000_000):
        raise ValueError("Unsupported experiment input; no partial evaluation")

    report = {
        "policy": "Research-only review offers; never auto-group, keep or delete",
        "truth_classes": ["derived", "separate_simulated_frame", "unrelated_scene"],
        "source_exposure_equivalence_proven": False,
        "genuine_independent_camera_exposures": 0,
        "population_or_150k_recall_validated": False,
        "android_runtime_validated": False,
        "owner_media_accessed_or_modified": False,
        "production_cache_or_matcher_modified": False,
        "parameters": {"scenes": scenes, "families": families, "distractors": distractors,
                       "size": size, "algorithm": algorithm, "public_requested": public,
                       "top_k": TOP_K, "max_posting_visits": max_posting_visits,
                       "max_distinct_documents": max_distinct_documents},
        "conditions": [name for name, *_ in CONDITIONS],
        "environment": {"python": platform.python_version(),
                        "system": platform.platform(),
                        "opencv": cv2.__version__, "numpy": np.__version__,
                        "pillow": pillow_version, "code_revision": _revision()},
        "public_cohort": {"requested": public, "available": False,
                          "pins_and_licenses": {}, "unavailable_diagnostic": None},
        "cases": [], "index_diagnostic": None,
        "failure_records": [], "index_bytes": None, "stage_latency_ms": {},
    }
    start = perf_counter()
    with TemporaryDirectory(prefix="atlas-crop-edit-research-") as directory:
        root = Path(directory).resolve()
        sources_dir, queries_dir = root / "sources", root / "queries"
        sources_dir.mkdir()
        queries_dir.mkdir()
        images: list[dict] = []
        for family in range(families):
            for scene in range(scenes):
                seed = 101 + family * 1009 + scene * 71
                backdrop = _logo(textured(seed, size=size))
                original = simulated_frame(backdrop, scene_seed=seed, frame_number=0,
                                           foreground_mode="moving")
                separate = simulated_frame(backdrop, scene_seed=seed, frame_number=1,
                                           foreground_mode="moving")
                if np.array_equal(original, separate):
                    raise ValueError("Distinct simulated time steps have identical pixels")
                images.append({"cohort": "synthetic", "source": f"family_{family}_scene_{scene}",
                               "scene": f"synthetic_{family}_{scene}",
                               "original": original, "separate": separate,
                               "unrelated": _logo(textured(50000 + seed, size=size))})

        if public:
            try:
                public_root = _bundled_root()
                loaded = []
                for name, (filename, pin, license_note) in sorted(PINNED_PHOTOS.items()):
                    original = _read_pinned_photo(public_root / filename, pin)
                    height, width = original.shape
                    # Match the predeclared square crop sweep's 256px minimum
                    # without stretching aspect ratios or altering pinned files.
                    side = min(height, width)
                    top, left = (height - side) // 2, (width - side) // 2
                    original = original[top:top + side, left:left + side].copy()
                    if side != size:
                        original = cv2.resize(original, (size, size),
                                              interpolation=cv2.INTER_AREA)
                    loaded.append({"cohort": "pinned_public", "source": name,
                                   "scene": f"public_{name}", "original": original,
                                   "separate": None, "unrelated": None})
                    report["public_cohort"]["pins_and_licenses"][name] = {
                        "sha256": pin, "license": license_note}
                images.extend(loaded)
                report["public_cohort"]["available"] = True
            except Exception as exc:
                report["public_cohort"]["pins_and_licenses"] = {}
                report["public_cohort"]["unavailable_diagnostic"] = _failure(
                    exc, phase="pinned_public_load", source="public_cohort", condition="all")
                report["failure_records"].append(
                    report["public_cohort"]["unavailable_diagnostic"])

        original_hashes = {}
        for entry in images:
            image_path = sources_dir / (entry["cohort"] + "_" + entry["source"] + ".png")
            Image.fromarray(entry["original"]).save(image_path)
            entry["path"] = image_path
            original_hashes[image_path] = sha256(image_path.read_bytes()).hexdigest()
        for i in range(distractors):
            Image.fromarray(_logo(textured(90000 + i, size=size))).save(
                sources_dir / f"distractor_{i:02d}.png")
        count = len(images) + distractors
        indexed_start = perf_counter()
        try:
            built = index_folder(sources_dir, root / "experiment.sqlite", limit=count)
        except Exception as exc:
            built = {"errors": [_failure(exc, phase="index", source="all",
                                         condition="all")],
                     "total_cached": 0, "new_or_updated": 0}
        report["stage_latency_ms"]["index"] = round(
            (perf_counter() - indexed_start) * 1000, 3)
        report["index_diagnostic"] = built
        db = root / "experiment.sqlite"
        report["index_bytes"] = db.stat().st_size if db.is_file() else 0
        if built["errors"] or built["total_cached"] != count or built["new_or_updated"] != count:
            report["status"] = "incomplete"
            report["failure_records"].append({
                "phase": "index", "reason": "Incomplete disposable SQLite index",
                "expected": count, "actual": built})
        else:
            report["status"] = "complete"
            query_ms, verify_ms = 0.0, 0.0
            for entry in images:
                planned = [(condition[0], "derived", edit(entry["original"], condition))
                           for condition in CONDITIONS]
                if entry["separate"] is not None:
                    planned.append(("separate_time_step", "separate_simulated_frame",
                                    entry["separate"]))
                    planned.append(("unrelated_shared_logo", "unrelated_scene",
                                    entry["unrelated"]))
                for i, (condition, truth, pixels) in enumerate(planned):
                    query = queries_dir / f"{entry['cohort']}_{entry['source']}_{i}.png"
                    Image.fromarray(pixels).save(query)
                    case = {"cohort": entry["cohort"], "source": entry["source"],
                            "scene": entry["scene"], "condition": condition,
                            "truth": truth, "status": "incomplete"}
                    report["cases"].append(case)
                    phase = "shortlist"
                    try:
                        t = perf_counter()
                        hits = shortlist(
                            query, db, top_k=TOP_K,
                            max_posting_visits=max_posting_visits,
                            max_distinct_documents=max_distinct_documents)
                        query_ms += (perf_counter() - t) * 1000
                        if (type(hits) is not list or len(hits) > TOP_K
                                or any(type(getattr(hit, "path", None)) is not str for hit in hits)
                                or len({hit.path for hit in hits}) != len(hits)):
                            raise ValueError("Malformed shortlist: missing/duplicate paths or invalid size")
                        paths = [hit.path for hit in hits]
                        phase = "verification"
                        t = perf_counter()
                        if truth == "derived":
                            target = str(entry["path"])
                            rank = paths.index(target) + 1 if target in paths else None
                            verdict, reason = None, None
                            if rank is not None:
                                evidence = compare_arrays(entry["original"], pixels,
                                                          algorithm=algorithm)
                                verdict, reason = evidence.verdict, evidence.reason
                                if verdict not in VERDICTS:
                                    raise ValueError(f"Unsupported verifier verdict {verdict!r}")
                            case.update(target_rank=rank, target_verdict=verdict,
                                        verifier_reason=reason)
                        else:
                            tally = Counter()
                            offered = []
                            for hit in hits:
                                matched = next((item for item in images
                                                if str(item["path"]) == hit.path), None)
                                candidate_pixels = (matched["original"] if matched is not None
                                                    else read_grayscale(hit.path, MAX_SIDE))
                                evidence = compare_arrays(candidate_pixels, pixels,
                                                          algorithm=algorithm)
                                if evidence.verdict not in VERDICTS:
                                    raise ValueError(
                                        f"Unsupported negative verifier verdict {evidence.verdict!r}")
                                tally[evidence.verdict] += 1
                                if evidence.verdict != "unknown":
                                    offered.append({"indexed_source": Path(hit.path).name,
                                                    "verdict": evidence.verdict,
                                                    "reason": evidence.reason})
                            case.update(verdicts={v: tally[v] for v in VERDICTS},
                                        review_offers=len(offered),
                                        offers=offered, retrieved_candidates=len(hits))
                        verify_ms += (perf_counter() - t) * 1000
                        case["status"] = "complete"
                    except PostingBudgetExceeded as exc:
                        case["status"] = "budget"
                        diagnostic = _failure(exc, phase=phase, source=entry["source"],
                                              condition=condition)
                        report["failure_records"].append(diagnostic)
                        case["diagnostic"] = diagnostic
                    except Exception as exc:
                        case["status"] = "invalid"
                        diagnostic = _failure(exc, phase=phase, source=entry["source"],
                                              condition=condition)
                        report["failure_records"].append(diagnostic)
                        case["diagnostic"] = diagnostic
            report["stage_latency_ms"]["shortlist_total"] = round(query_ms, 3)
            report["stage_latency_ms"]["verification_total"] = round(verify_ms, 3)
        for path, digest in original_hashes.items():
            if sha256(path.read_bytes()).hexdigest() != digest:
                raise ValueError(f"Experiment source mutated in disposable workspace: {path.name}")
        report["temporary_generated_sources_unchanged"] = True
    report["temporary_files_removed"] = True
    report["stage_latency_ms"]["total"] = round((perf_counter() - start) * 1000, 3)
    report["summary"] = _summarize(report["cases"])
    report["limitations"] = (
        "Constructed derivation truth is synthetic; distinct simulated time steps "
        "are not independently captured shutter events. Pinned public images, when "
        "available, are selected examples and lack physical same-scene negatives. "
        "Rank denominators count completed derived queries only; aborted budget, "
        "invalid and incomplete cases are never counted as retrieval misses. "
        "No calibrated precision/recall, 150k gallery, Android latency or keeper/delete authority.")
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--scenes", type=int, default=2)
    parser.add_argument("--families", type=int, default=2)
    parser.add_argument("--distractors", type=int, default=4)
    parser.add_argument("--size", type=int, default=288)
    parser.add_argument("--algorithm", choices=("orb", "sift", "akaze"), default="orb")
    parser.add_argument("--public", action="store_true")
    parser.add_argument("--max-posting-visits", type=int, default=50000)
    parser.add_argument("--max-distinct-documents", type=int, default=1000)
    args = parser.parse_args()
    print(json.dumps(run(scenes=args.scenes, families=args.families,
                         distractors=args.distractors, size=args.size,
                         algorithm=args.algorithm, public=args.public,
                         max_posting_visits=args.max_posting_visits,
                         max_distinct_documents=args.max_distinct_documents),
                     indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
