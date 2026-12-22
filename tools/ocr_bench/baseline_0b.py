"""Re-aggregate OCR-0A's measured fp32 test rows without OCR dependencies."""
import json

from tools.ocr_bench.ocr0b import BASE, project_150k, sha256, summary


def verified(path, digest):
    if sha256(path) != digest:
        raise ValueError(f"OCR-0A digest mismatch: {path}")
    return [json.loads(line) for line in path.read_text().splitlines()]


def baseline():
    source = json.loads((BASE / "run_manifest.json").read_text())
    corpus = verified(BASE / "corpus_manifest.jsonl", source["corpus"]["manifest_sha256"])
    result = {"source": "docs/visual-search/results/ocr0a/run_manifest.json",
              "scope": "historical fp32 warm test, detector + recognizer only, no filter",
              "max_rgba_bytes": max(r["width"] * r["height"] * 4 for r in corpus)}
    for candidate, metadata in source["latency"].items():
        predictions = verified(BASE / f"{candidate}_predictions.jsonl", metadata["predictions_sha256"])
        if [r["id"] for r in predictions] != [r["id"] for r in corpus]:
            raise ValueError(f"{candidate} prediction order differs from OCR-0A")
        rows = [p for r, p in zip(corpus, predictions) if r["split"] == "test"]
        stages = {}
        for key in ("detector_ms", "recognizer_ms"):
            times = [r[key] for r in rows if r[key] is not None]
            stages[key] = {**summary(times), "mean_per_input_ms": sum(times) / len(rows)}
        result[candidate] = {
            "stages": stages,
            "original_pipeline_ms": summary([r["latency_ms"] for r in rows]),
            "projection": project_150k(0, 1, stages["detector_ms"]["mean_per_input_ms"],
                                       stages["recognizer_ms"]["mean_per_input_ms"], None)}
    return result


if __name__ == "__main__":
    print(json.dumps(baseline(), indent=2))
