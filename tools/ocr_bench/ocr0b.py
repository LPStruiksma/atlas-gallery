#!/usr/bin/env python3
"""Reproducible OCR-0B quantization, prefilter and projection helpers."""
from __future__ import annotations
import importlib.metadata as md
import traceback
import argparse, hashlib, json, os, platform, resource, statistics, time
from pathlib import Path
from io import BytesIO

BASE = Path(__file__).resolve().parents[2] / "docs/visual-search/results/ocr0a"

MODELS = {"ppocr_det": ("PaddlePaddle__PP-OCRv5_mobile_det_onnx", "inference.onnx"),
          "ppocr_rec": ("PaddlePaddle__latin_PP-OCRv5_mobile_rec_onnx", "inference.onnx"),
          "doctr_det": ("Felix92__onnxtr-db-mobilenet-v3-large", "model.onnx"),
          "doctr_rec": ("Felix92__onnxtr-crnn-mobilenet-v3-small", "model.onnx")}

def percentile(values, q):
    """Nearest-rank-down percentile (zero-based floor of q * (n - 1))."""
    return None if not values else sorted(values)[int(q * (len(values) - 1))]
def summary(values): return {"n": len(values), "median_ms": statistics.median(values) if values else None,
                             "p95_ms": percentile(values, .95)}
def sha256(path):
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""): h.update(block)
    return h.hexdigest()

def edge_score(path):
    from PIL import Image
    import numpy as np
    start = time.perf_counter()
    data = path.read_bytes()
    with Image.open(BytesIO(data)) as image:
        gray = np.asarray(image.convert("L").resize((64, 64)), dtype=np.float32)
    dx = gray[:, 2:] - gray[:, :-2]
    dy = gray[2:, :] - gray[:-2, :]
    gx = dx[:-2] + 2 * dx[1:-1] + dx[2:]
    gy = dy[:, :-2] + 2 * dy[:, 1:-1] + dy[:, 2:]
    return float(np.mean(np.hypot(gx, gy))), len(data), (time.perf_counter() - start) * 1000

def locked_rows(corpus):
    manifest = corpus / "manifest.jsonl"
    if sha256(manifest) != sha256(BASE / "corpus_manifest.jsonl"):
        raise ValueError("manifest differs from OCR-0A")
    rows = [json.loads(line) for line in manifest.read_text().splitlines()]
    for row in rows:
        if sha256(corpus / row["path"]) != row["image_sha256"]:
            raise ValueError(f"OCR-0A pixel file mismatch: {row['id']}")
    return rows

def select_threshold(rows, minimum_recall):
    positives = sorted(r["score"] for r in rows if r["text_positive"])
    if not positives: raise ValueError("development split has no text-positive samples")
    if not 0 <= minimum_recall <= 1: raise ValueError("minimum recall must be between zero and one")
    # A threshold is inclusive.  Restricting it to observed, distinct scores means a tied group is
    # either admitted in full or skipped in full; selecting between equal values could violate recall.
    eligible = [score for score in sorted(set(positives))
                if sum(value >= score for value in positives) / len(positives) >= minimum_recall]
    threshold = max(eligible)
    achieved = sum(value >= threshold for value in positives) / len(positives)
    if achieved < minimum_recall:  # defensive invariant, also protects future selection changes
        raise AssertionError("selected threshold does not meet development recall")
    return threshold

def slice_report(rows, threshold):
    groups = {"all": rows}
    for key in ("language", "kind"):
        for value in sorted({r[key] for r in rows if r["text_positive"]}):
            groups[f"{key}:{value}"] = [r for r in rows if r["text_positive"] and r[key] == value]
    for row in rows:
        if row["text_positive"]:
            groups.setdefault(f"{row['language']}:{row['kind']}", []).append(row)
            if row.get("low_contrast"):
                groups.setdefault("low_contrast", []).append(row)
    out = {}
    for name, items in groups.items():
        pos, neg = [r for r in items if r["text_positive"]], [r for r in items if not r["text_positive"]]
        false_skips = sum(r["score"] < threshold for r in pos)
        out[name] = {"samples": len(items), "text_positive": len(pos), "false_skips": false_skips,
                     "text_recall": None if not pos else (len(pos) - false_skips) / len(pos),
                     "no_text_pass": sum(r["score"] >= threshold for r in neg),
                     "no_text_skip": sum(r["score"] < threshold for r in neg)}
        if neg:
            for event in ("no_text_pass", "no_text_skip"):
                out[name][event + "_rate"] = out[name][event] / len(neg)
    return out

def project_150k(prefilter_ms, pass_fraction, det_ms, rec_ms, rss_delta_mb, decoded_mb=4.0):
    ranges = {}
    for scale in (.5, 1.0, 2.0):
        seconds = 150000 * (prefilter_ms + pass_fraction * scale * (det_ms + rec_ms)) / 1000
        ranges[str(scale)] = {"hours": seconds / 3600, "hours_with_25pct_overhead": seconds * 1.25 / 3600}
    return {"photos": 150000, "charging_only": True, "host_to_s24_plus_scale": [.5, 1., 2.],
            "assumption": "phone stage time = host stage time x scale; no energy or throttling claim",
            "times": ranges, "peak_ram_bound_mb": None if rss_delta_mb is None else rss_delta_mb + decoded_mb}

def _rss_mb():
    value = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    return value / (1024 * 1024 if platform.system() == "Darwin" else 1024)

def benchmark(candidate, corpus, models, threads=1, warmup=5, runner_builder=None, decoder=None, pf=None):
    """Measure the existing OCR inference runner; unavailable runtime pieces stay NOT MEASURED."""
    manifest = [json.loads(x) for x in (corpus / "manifest.jsonl").read_text().splitlines() if x.strip()]
    if not manifest: raise ValueError("corpus manifest is empty")
    try:
        if runner_builder is None:
            from tools.ocr_bench.run_models import build_doctr, build_ppocr
            runner_builder = build_ppocr if candidate == "ppocr" else build_doctr
        rss_before, build_start = _rss_mb(), time.perf_counter()
        runner = runner_builder(models, threads)
        decoder = decoder or runner.decode
        build_ms = (time.perf_counter() - build_start) * 1000
        def measured(row):
            path = str(corpus / row["path"])
            start = time.perf_counter(); image = decoder(path); decode_ms = (time.perf_counter() - start) * 1000
            if image is None:
                raise ValueError(f"Decode failed: {path}")
            words, det_ms, rec_ms, inference_ms = runner(image)
            return {"decode_ms": decode_ms, "detector_ms": det_ms, "recognizer_ms": rec_ms,
                    "total_ms": decode_ms + inference_ms, "text_found": bool(words)}
        first = measured(manifest[0])
        cold_peak = _rss_mb()
        cold = {key: summary(([build_ms + first[key]] if key == "total_ms" else [first[key]])
                             if first[key] is not None else [])
                for key in ("decode_ms", "detector_ms", "recognizer_ms", "total_ms")}
        for row in manifest[1:1 + warmup]: measured(row)
        samples = [measured(row) for row in manifest]
        warm = {key: summary([row[key] for row in samples if row[key] is not None])
                for key in ("decode_ms", "detector_ms", "recognizer_ms", "total_ms")}
        peak = _rss_mb()
        result = {"status": "MEASURED", "candidate": candidate, "threads": threads,
                "provider": "CPUExecutionProvider", "inter_op_threads": 1,
                "build_ms": build_ms, "timed_passes": 1,
                "image_sizes": sorted({(r["width"], r["height"]) for r in manifest if "width" in r}),
                "warmup_images_discarded": min(warmup, max(0, len(manifest) - 1)),
                "percentile_convention": "zero-based nearest-rank-down: floor(q * (n - 1))",
                "cold": cold, "warm": warm, "rss": {"before_mb": rss_before,
                "cold_peak_mb": cold_peak, "peak_mb": peak, "delta_mb": max(0, peak - rss_before)}}
        if pf is not None:
            enabled = pf["recall_gate_passed"]
            admitted = set(pf["test_admitted_ids"])
            test = [sample for row, sample in zip(manifest, samples)
                    if row["split"] == "test" and (not enabled or row["id"] in admitted)]
            if test and all(any(r[k] is not None for r in test) for k in ("detector_ms", "recognizer_ms")):
                # The filter decodes independently. Charge a second decode for each admitted input.
                decode = statistics.mean(r["decode_ms"] for r in test)
                pipeline = statistics.mean(r["total_ms"] - r["decode_ms"] for r in test)
                result["projection_150000"] = project_150k(
                    pf["test_mean_ms"] if enabled else 0, pf["test_pass_fraction"] if enabled else 1,
                    decode, pipeline, result["rss"]["delta_mb"],
                    max(r["width"] * r["height"] for r in manifest) * 4 / 2**20)
                result["projection_150000"]["prefilter_enabled"] = enabled
            else:
                result["projection_150000"] = {"status": "NOT MEASURED",
                                               "reason": "missing admitted inference stages"}
        return result
    except Exception as exc:
        traceback.print_exc()
        return {"status": "NOT MEASURED", "candidate": candidate,
                "reason": f"{type(exc).__name__}: {exc}"}

def lift_constants(model):
    """Turn Constant-node weights into initializers, in place, and return how many were lifted.

    The PP-OCR recognizer stores every weight in a Constant node, often behind an Identity.
    quantize_dynamic reads initializers only, so without this it converts nothing.
    """
    graph, nodes, renamed = model.graph, [], {}
    outputs = {value.name for value in graph.output}
    lifted = 0
    for node in graph.node:
        value = next((a.t for a in node.attribute if a.name == "value"), None)
        if node.op_type == "Constant" and value is not None and node.output[0] not in outputs:
            tensor = graph.initializer.add()
            tensor.CopyFrom(value)
            tensor.name = node.output[0]
            renamed[tensor.name] = tensor.name
            lifted += 1
        elif node.op_type == "Identity" and node.input[0] in renamed and node.output[0] not in outputs:
            renamed[node.output[0]] = renamed[node.input[0]]
        else:
            for i, name in enumerate(node.input):
                node.input[i] = renamed.get(name, name)
            nodes.append(node)
    if lifted:
        del graph.node[:]
        graph.node.extend(nodes)
        # Before IR 4 every initializer also had to be a graph input.
        model.ir_version = max(model.ir_version, 4)
    return lifted

def quantize(models, output):
    from onnx import TensorProto, load, save
    from tools.ocr_bench.fetch_models import ARTIFACTS
    from onnxruntime import InferenceSession
    from onnxruntime.quantization import QuantType, quantize_dynamic
    output.mkdir(parents=True, exist_ok=True); results = []
    for name, parts in MODELS.items():
        source, target = models.joinpath(*parts), output / f"{name}.int8.onnx"
        row = {"component": name, "method": "onnxruntime.quantize_dynamic/QInt8", "source": str(source)}
        try:
            expected = next(digest for repo, _, file, _, digest in ARTIFACTS
                            if (repo.replace("/", "__"), file) == parts)
            row.update(fp32_bytes=source.stat().st_size, fp32_sha256=sha256(source))
            if row["fp32_sha256"] != expected:
                raise ValueError(f"Expected OCR-0A SHA-256 {expected}")
            readable, graph = source, load(str(source))
            if not graph.graph.initializer:
                row["constants_lifted"] = lift_constants(graph)
                readable = output / f"{name}.lifted.onnx"
                save(graph, str(readable))
            quantize_dynamic(str(readable), str(target), weight_type=QuantType.QInt8)
            row.update(int8_bytes=target.stat().st_size, int8_sha256=sha256(target))
            model = load(str(target))
            row["opset"] = next(x.version for x in model.opset_import if x.domain in ("", "ai.onnx"))
            row["int8_initializers"] = sum(x.data_type == TensorProto.INT8 for x in model.graph.initializer)
            if not row["int8_initializers"]:
                raise ValueError("No signed int8 initializers produced")
            session = InferenceSession(str(target), providers=["CPUExecutionProvider"])
            row.update(status="SESSION_VALIDATED", providers=session.get_providers())
        except Exception as exc:
            traceback.print_exc()
            row.update({"status": "NOT MEASURED", "error": f"{type(exc).__name__}: {exc}"})
        results.append(row)
    return results

def prefilter(corpus, minimum_recall):
    manifest = locked_rows(corpus)
    def measure(split):
        rows = []
        for item in manifest:
            if item["split"] == split:
                score, size, elapsed = edge_score(corpus / item["path"])
                rows.append({**item, "text_positive": item["kind"] != "no_text", "score": score,
                             "bytes_read": size, "latency_ms": elapsed})
        return rows
    dev = measure("dev")
    threshold = select_threshold(dev, minimum_recall)
    test = measure("test")
    report = slice_report(test, threshold)
    return {"algorithm": "64x64 grayscale 3x3 Sobel mean magnitude",
            "threshold_selection": f"largest dev-only threshold with recall >= {minimum_recall}",
            "threshold": threshold, "dev": slice_report(dev, threshold), "test": report,
            "recall_gate_passed": report["all"]["text_recall"] >= max(.99, minimum_recall),
            "test_mean_ms": statistics.mean(r["latency_ms"] for r in test),
            "test_admitted_ids": [r["id"] for r in test if r["score"] >= threshold],
            "test_pass_fraction": sum(r["score"] >= threshold for r in test) / len(test),
            "test_bytes_read": sum(r["bytes_read"] for r in test),
            "test_latency": summary([r["latency_ms"] for r in test]),
            "bytes_read": sum(r["bytes_read"] for r in dev + test),
            "latency": summary([r["latency_ms"] for r in dev + test])}

def main():
    parser = argparse.ArgumentParser(); sub = parser.add_subparsers(dest="command", required=True)
    q = sub.add_parser("quantize"); q.add_argument("models", type=Path); q.add_argument("output", type=Path)
    p = sub.add_parser("prefilter"); p.add_argument("corpus", type=Path); p.add_argument("output", type=Path); p.add_argument("--minimum-recall", type=float, default=.99)
    b = sub.add_parser("benchmark"); b.add_argument("candidate", choices=("ppocr", "doctr")); b.add_argument("corpus", type=Path); b.add_argument("models", type=Path); b.add_argument("output", type=Path); b.add_argument("--threads", type=int, default=1); b.add_argument("--warmup", type=int, default=5); b.add_argument("--prefilter-results", type=Path)
    args = parser.parse_args()
    if args.command == "quantize": result = quantize(args.models, args.output)
    elif args.command == "prefilter": result = prefilter(args.corpus, args.minimum_recall)
    else:
        locked_rows(args.corpus)
        pf = json.loads(args.prefilter_results.read_text())["result"] if args.prefilter_results else None
        result = benchmark(args.candidate, args.corpus, args.models, args.threads, args.warmup, pf=pf)
        result["models"] = {name: sha256(args.models.joinpath(*parts))
                            for name, parts in MODELS.items() if name.startswith(args.candidate)
                            and args.models.joinpath(*parts).is_file()}
    destination = args.output / "quantization.json" if args.command == "quantize" else args.output
    destination.parent.mkdir(parents=True, exist_ok=True)
    env = {"python": platform.python_version(), "platform": platform.platform(), "cpu_count": os.cpu_count(),
           "packages": {}}
    for package in ("onnx", "onnxruntime", "numpy", "opencv-python", "rapidocr-onnxruntime",
                    "onnxtr", "pillow", "pyyaml"):
        try:
            env["packages"][package] = md.version(package)
        except md.PackageNotFoundError:
            env["packages"][package] = None
    destination.write_text(json.dumps({"environment": env, "result": result}, indent=2) + "\n")
    if args.command == "benchmark" and result["status"] != "MEASURED":
        raise SystemExit(result["reason"])
if __name__ == "__main__": main()
