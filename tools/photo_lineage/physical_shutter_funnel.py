"""Offline research evaluation. No downloads, media writes or production changes.

A source page, per-file rights and independent-capture evidence must be verified
outside this runner; this manifest is an explicit human-curated attestation,
not a means to infer licenses, provenance or exposure identity from pixels.
"""
from __future__ import annotations

import argparse
from collections import Counter, defaultdict
from hashlib import sha256
import json
import platform
from pathlib import Path
import re
import stat
import subprocess
from tempfile import TemporaryDirectory
from time import perf_counter
import traceback
from urllib.parse import urlparse

import cv2
import numpy as np
from PIL import Image, __version__ as pillow_version

from .bounded_posting_query import PostingBudgetExceeded
from .crop_edit_funnel import CONDITIONS, TOP_K, VERDICTS, edit
from .matcher import compare_arrays, read_grayscale
from .retrieval import MAX_SIDE, index_folder, shortlist

VALID_LICENSES = {
    "CC BY 4.0": "https://creativecommons.org/licenses/by/4.0/",
    "CC BY-SA 4.0": "https://creativecommons.org/licenses/by-sa/4.0/",
    "CC0 1.0": "https://creativecommons.org/publicdomain/zero/1.0/",
}
SAFE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$")
SHA256 = re.compile(r"^[a-f0-9]{64}$")


def _failure(exc: Exception, phase: str, source: str = "cohort",
             condition: str = "all") -> dict:
    return {"phase": phase, "source": source, "condition": condition,
            "exception_type": type(exc).__name__, "message": str(exc),
            "arguments": repr(exc.args), "traceback": traceback.format_exc()}


def _revision() -> dict:
    try:
        p = subprocess.run(["git", "rev-parse", "HEAD"], capture_output=True,
                           text=True, check=True)
        return {"sha": p.stdout.strip(), "verified": True}
    except (OSError, subprocess.CalledProcessError) as exc:
        return {"sha": None, "verified": False, "diagnostic": {
            "exception_type": type(exc).__name__, "message": str(exc),
            "stdout": getattr(exc, "stdout", None),
            "stderr": getattr(exc, "stderr", None)}}


def _url(value: object, field: str) -> None:
    if not isinstance(value, str) or not value.startswith("https://"):
        raise ValueError(f"{field} requires an explicit HTTPS source page")
    parsed = urlparse(value)
    if not parsed.hostname or parsed.username or parsed.password or parsed.fragment:
        raise ValueError(f"{field} must be a plain HTTPS page URL")


def validate(manifest: dict, stage: Path, *, require_physical: bool = True) -> list[dict]:
    """Fail closed before decoding pixels. No filenames/EXIF-derived truth."""
    if not isinstance(manifest, dict) or manifest.get("schema") != "atlas-physical-shutter-v1":
        raise ValueError("Unsupported physical shutter manifest schema")
    cohort = manifest.get("cohort")
    if not isinstance(cohort, str) or not SAFE_ID.fullmatch(cohort):
        raise ValueError("Missing or invalid cohort ID")
    if require_physical and cohort == "synthetic_test_only":
        raise ValueError("Synthetic test fixtures cannot be physical evidence")
    records, splits = manifest.get("records"), manifest.get("split")
    if not isinstance(records, list) or not 2 <= len(records) <= 16:
        raise ValueError("Physical shutter cohort must stage 2..16 declared files")
    if not isinstance(splits, dict) or len(splits) < 2:
        raise ValueError("Predeclared scene-held-out development/evaluation splits required")
    if set(splits.values()) != {"development", "evaluation"}:
        raise ValueError("Must predeclare both development and evaluation scene partitions")
    if any(not isinstance(s, str) or not SAFE_ID.fullmatch(s) for s in splits):
        raise ValueError("Invalid scene split key")
    if stage.is_symlink() or not stage.is_dir():
        raise ValueError("Staging directory must exist and not be a symlink")
    stage = stage.resolve(strict=True)
    ids, exposures, scene_exposures, paths, validated = set(), set(), set(), set(), []
    for row in records:
        if not isinstance(row, dict):
            raise ValueError("Manifest record must be an object")
        for key in ("id", "scene_id", "exposure_id"):
            if not isinstance(row.get(key), str) or not SAFE_ID.fullmatch(row[key]):
                raise ValueError(f"Unverified or malformed {key} in manifest record")
        ident, scene, exposure = row["id"], row["scene_id"], row["exposure_id"]
        if scene not in splits:
            raise ValueError(f"Missing predeclared scene split for {scene}")
        if ident in ids or exposure in exposures or (scene, exposure) in scene_exposures:
            raise ValueError(f"Duplicate source or exposure identity: {ident}/{exposure}")
        ids.add(ident)
        exposures.add(exposure)
        scene_exposures.add((scene, exposure))
        if row.get("rights_verified") is not True:
            raise ValueError(f"Per-file license not independently verified: {ident}")
        if row.get("exposure_verified") is not True:
            raise ValueError(f"Independent shutter identity not verified: {ident}")
        if not isinstance(row.get("capture_evidence"), str) or not row["capture_evidence"].strip():
            raise ValueError(f"Missing per-exposure independent capture evidence: {ident}")
        for key in ("source_page", "license_url"):
            _url(row.get(key), key)
        if row.get("license") not in VALID_LICENSES or row["license_url"] != VALID_LICENSES[row["license"]]:
            raise ValueError(f"Unsupported/mismatched explicit image license for {ident}")
        if not isinstance(row.get("attribution"), str) or not row["attribution"].strip():
            raise ValueError(f"Missing image attribution for {ident}")
        if not isinstance(row.get("sha256"), str) or not SHA256.fullmatch(row["sha256"]):
            raise ValueError(f"Missing pinned file checksum for {ident}")
        filename = row.get("path")
        if not isinstance(filename, str) or not filename or "\\" in filename:
            raise ValueError(f"Invalid staged relative path for {ident}")
        relative = Path(filename)
        if relative.is_absolute() or ".." in relative.parts or not relative.parts:
            raise ValueError(f"Staged file escapes source root: {filename}")
        p = stage / relative
        if p.is_symlink() or not p.is_file() or not stat.S_ISREG(p.stat().st_mode):
            raise ValueError(f"Staged source file missing/unsafe: {filename}")
        resolved = p.resolve(strict=True)
        if stage not in resolved.parents or resolved in paths:
            raise ValueError(f"Duplicate or escaped staged source: {filename}")
        paths.add(resolved)
        actual = sha256(resolved.read_bytes()).hexdigest()
        if actual != row["sha256"]:
            raise ValueError(f"Staged source checksum mismatch for {ident}: expected {row['sha256']}, got {actual}")
        validated.append(dict(row, _resolved=resolved))
    if {splits[r["scene_id"]] for r in validated} != {"development", "evaluation"}:
        raise ValueError("Both predeclared scene partitions must contain staged exposures")
    counts = Counter(r["scene_id"] for r in validated)
    if max(counts.values()) < 2:
        raise ValueError("No explicitly verified same-scene independent-exposure pair")
    return validated


def _summarize(cases: list[dict]) -> dict:
    buckets = {k: defaultdict(Counter) for k in
               ("condition", "source", "scene", "exposure", "truth_class", "cohort", "split")}
    for row in cases:
        for name, field in (("condition", "condition"), ("source", "source"),
                            ("scene", "scene"), ("exposure", "exposure"),
                            ("truth_class", "truth"), ("cohort", "cohort"),
                            ("split", "split")):
            c = buckets[name][row[field]]
            c["attempted"] += 1
            c["status_" + row["status"]] += 1
            if row["status"] != "complete":
                continue
            c["completed"] += 1
            if row["truth"] == "derived":
                c["derived_completed"] += 1
                rank = row["target_rank"]
                for k in (1, 5, 20):
                    c[f"rank_{k}"] += rank is not None and rank <= k
                c["retrieval_miss"] += rank is None
                if rank is not None:
                    verdict = row["target_verdict"]
                    c["verifier_" + verdict] += 1
                    c["verifier_abstention"] += verdict == "unknown"
            else:
                c["negative_completed"] += 1
                c["negative_review_offers"] += row["review_offers"]
                c["negative_queries_with_offer"] += row["review_offers"] > 0
                for verdict in VERDICTS:
                    c["negative_" + verdict] += row["verdicts"][verdict]
    return {name: {key: dict(sorted(count.items())) for key, count in sorted(values.items())}
            for name, values in buckets.items()}


def run(manifest_path: Path, *, require_physical: bool = True,
        algorithm: str = "orb", max_posting_visits: int = 50000,
        max_distinct_documents: int = 1000) -> dict:
    if algorithm not in ("orb", "sift", "akaze") or type(max_posting_visits) is not int or not 1 <= max_posting_visits <= 10_000_000 or type(max_distinct_documents) is not int or not 1 <= max_distinct_documents <= 1_000_000:
        raise ValueError("Unsupported matcher algorithm or posting/document budget")
    manifest_path = Path(manifest_path)
    report = {
        "policy": "Research-only review offers, not shutter equality or keeper/delete permission",
        "status": "unavailable", "physical_cohort_executed": False,
        "owner_media_accessed_or_modified": False, "production_index_or_matcher_modified": False,
        "source_exposure_equivalence_proven_by_geometry": False,
        "population_or_android_validated": False, "cases": [], "summary": {},
        "index_diagnostic": None, "index_bytes": None, "stage_latency_ms": {},
        "failure_records": [], "temporary_files_removed": True,
        "staged_sources_unchanged": None,
        "environment": {"python": platform.python_version(), "system": platform.platform(),
                        "opencv": cv2.__version__, "numpy": np.__version__,
                        "pillow": pillow_version, "code_revision": _revision()},
        "parameters": {"top_k": TOP_K, "algorithm": algorithm,
                       "max_posting_visits": max_posting_visits,
                       "max_distinct_documents": max_distinct_documents,
                       "conditions": [c[0] for c in CONDITIONS]},
    }
    started = perf_counter()
    try:
        if manifest_path.is_symlink():
            raise ValueError("Manifest symlink refused")
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        sources = validate(manifest, manifest_path.parent, require_physical=require_physical)
        report["cohort"] = manifest["cohort"]
        report["scene_split"] = manifest["split"]
        report["sources"] = [{key: value for key, value in source.items() if key != "_resolved"}
                             for source in sources]
    except Exception as exc:
        report["failure_records"].append(_failure(exc, "rights_and_provenance_admission"))
        report["stage_latency_ms"]["total"] = round((perf_counter() - started) * 1000, 3)
        return report
    original = {s["id"]: sha256(s["_resolved"].read_bytes()).hexdigest() for s in sources}
    with TemporaryDirectory(prefix="atlas-physical-shutter-research-") as work:
        root = Path(work).resolve()
        staged, queries = root / "index_sources", root / "queries"
        staged.mkdir()
        queries.mkdir()
        normalized = {}
        try:
            for source in sources:
                gray = read_grayscale(source["_resolved"], MAX_SIDE)
                if min(gray.shape) < 256:
                    raise ValueError(f"Source smaller than 256px: {source['id']}")
                side = min(gray.shape)
                y = (gray.shape[0] - side) // 2
                x = (gray.shape[1] - side) // 2
                square = gray[y:y + side, x:x + side].copy()
                if side != 288:
                    square = cv2.resize(square, (288, 288), interpolation=cv2.INTER_AREA)
                target = staged / (source["id"] + ".png")
                Image.fromarray(square).save(target)
                normalized[source["id"]] = (square, target)
            index_start = perf_counter()
            db = root / "experiment.sqlite"
            built = index_folder(staged, db, limit=len(sources))
            report["stage_latency_ms"]["index"] = round((perf_counter() - index_start) * 1000, 3)
            report["index_diagnostic"] = built
            report["index_bytes"] = db.stat().st_size if db.is_file() else 0
            if built["errors"] or built["total_cached"] != len(sources) or built["new_or_updated"] != len(sources):
                raise ValueError(f"Incomplete disposable SQLite index: {built!r}")
            rank_ms, verify_ms = 0.0, 0.0
            by_path = {str(normalized[s["id"]][1]): s for s in sources}
            # Query every independent shutter once per indexed source. An
            # unrelated control is a single query against other-scene records.
            unrelated = next((s for s in sources
                              if s["scene_id"] != sources[0]["scene_id"]), None)
            for source in sources:
                pixels, target = normalized[source["id"]]
                planned = [(c[0], "derived", edit(pixels, c), source)
                           for c in CONDITIONS]
                planned.append(("other_shutter_" + source["id"],
                                "independent_same_scene", pixels, source))
                if source["id"] == sources[0]["id"] and unrelated is not None:
                    planned.append(("unrelated_scene_" + unrelated["id"],
                                    "unrelated_scene", normalized[unrelated["id"]][0],
                                    unrelated))
                for i, (condition, truth, query_pixels, queried) in enumerate(planned):
                    case = {"cohort": manifest["cohort"], "source": source["id"],
                            "scene": source["scene_id"], "exposure": source["exposure_id"],
                            "split": manifest["split"][source["scene_id"]],
                            "query_source": queried["id"],
                            "query_exposure": queried["exposure_id"],
                            "condition": condition, "truth": truth, "status": "incomplete"}
                    report["cases"].append(case)
                    query = queries / f"{source['id']}_{i}.png"
                    phase = "query_prepare"
                    try:
                        Image.fromarray(query_pixels).save(query)
                        phase = "shortlist"
                        t = perf_counter()
                        hits = shortlist(query, db, top_k=TOP_K,
                                         max_posting_visits=max_posting_visits,
                                         max_distinct_documents=max_distinct_documents)
                        rank_ms += (perf_counter() - t) * 1000
                        if type(hits) is not list or len(hits) > TOP_K or len({getattr(h, "path", None) for h in hits}) != len(hits) or any(type(getattr(h, "path", None)) is not str for h in hits):
                            raise ValueError("Malformed shortlist paths, uniqueness or size")
                        phase = "verification"
                        t = perf_counter()
                        if truth == "derived":
                            paths = [h.path for h in hits]
                            rank = paths.index(str(target)) + 1 if str(target) in paths else None
                            verdict, reason = None, None
                            if rank is not None:
                                evidence = compare_arrays(pixels, query_pixels, algorithm=algorithm)
                                verdict, reason = evidence.verdict, evidence.reason
                                if verdict not in VERDICTS:
                                    raise ValueError(f"Unexpected verifier verdict {verdict!r}")
                            case.update(target_rank=rank, target_verdict=verdict,
                                        verifier_reason=reason)
                        else:
                            tally, offers = Counter(), []
                            candidates = []
                            for hit in hits:
                                matching = by_path.get(hit.path)
                                if matching is None:
                                    raise ValueError(f"Unexpected indexed document {hit.path}")
                                # The query is indexed, but cannot be its own
                                # independent-shutter or unrelated-scene negative.
                                if matching["id"] == queried["id"] or matching["exposure_id"] == queried["exposure_id"]:
                                    continue
                                same_scene = matching["scene_id"] == queried["scene_id"]
                                if truth == "independent_same_scene" and not same_scene:
                                    continue
                                if truth == "unrelated_scene" and same_scene:
                                    continue
                                candidates.append(matching)
                            for matching in candidates:
                                evidence = compare_arrays(normalized[matching["id"]][0],
                                                          query_pixels, algorithm=algorithm)
                                if evidence.verdict not in VERDICTS:
                                    raise ValueError(f"Unexpected verifier verdict {evidence.verdict!r}")
                                tally[evidence.verdict] += 1
                                if evidence.verdict != "unknown":
                                    offers.append({"indexed_source": matching["id"],
                                                   "indexed_exposure": matching["exposure_id"],
                                                   "query_source": queried["id"],
                                                   "query_exposure": queried["exposure_id"],
                                                   "same_scene": matching["scene_id"] == queried["scene_id"],
                                                   "same_exposure_proven": False,
                                                   "verdict": evidence.verdict,
                                                   "geometry_reason": evidence.reason})
                            case.update(verdicts={k: tally[k] for k in VERDICTS},
                                        review_offers=len(offers), offers=offers,
                                        retrieved_candidates=len(candidates))
                        verify_ms += (perf_counter() - t) * 1000
                        case["status"] = "complete"
                    except PostingBudgetExceeded as exc:
                        case["status"] = "budget"
                        record = _failure(exc, phase, source["id"], condition)
                        report["failure_records"].append(record)
                        case["diagnostic"] = record
                    except Exception as exc:
                        case["status"] = "invalid"
                        record = _failure(exc, phase, source["id"], condition)
                        report["failure_records"].append(record)
                        case["diagnostic"] = record
            report["stage_latency_ms"]["shortlist_total"] = round(rank_ms, 3)
            report["stage_latency_ms"]["verification_total"] = round(verify_ms, 3)
            report["status"] = "complete" if all(c["status"] == "complete" for c in report["cases"]) else "incomplete"
            report["physical_cohort_executed"] = require_physical and report["status"] == "complete"
        except Exception as exc:
            report["status"] = "incomplete"
            report["failure_records"].append(_failure(exc, "index_or_prepare"))
        finally:
            report["staged_sources_unchanged"] = all(
                sha256(s["_resolved"].read_bytes()).hexdigest() == original[s["id"]]
                for s in sources)
    report["summary"] = _summarize(report["cases"])
    report["stage_latency_ms"]["total"] = round((perf_counter() - started) * 1000, 3)
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--algorithm", choices=("orb", "sift", "akaze"), default="orb")
    parser.add_argument("--max-posting-visits", type=int, default=50000)
    parser.add_argument("--max-distinct-documents", type=int, default=1000)
    args = parser.parse_args()
    print(json.dumps(run(args.manifest, algorithm=args.algorithm,
                         max_posting_visits=args.max_posting_visits,
                         max_distinct_documents=args.max_distinct_documents),
                     indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
