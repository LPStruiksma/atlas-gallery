#!/usr/bin/env python3
"""NLS-5A baseline: plain int8 cosine and the exact NLS-2A contract on both slices.

  run_baseline.py --slice nls0|outfit --images DIR --work DIR --onnx-dir DIR --weights-dir DIR \
      --out docs/visual-search/results/nls5/baseline/<slice>.json
Writes the results JSON and, next to it, <slice>_rankings.json: the frozen top 100 of
every query / language / method, which later levers load instead of rebuilding an index.
"""
import argparse
import hashlib
import json
import os
import platform
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import baseline as bl  # noqa: E402
import nls_bench as nb  # noqa: E402


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--slice", required=True, choices=sorted(bl.SLICES))
    ap.add_argument("--images", required=True)
    ap.add_argument("--work", required=True)
    ap.add_argument("--onnx-dir", required=True)
    ap.add_argument("--weights-dir", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    t0 = time.time()
    sl = bl.Slice(a.slice, a.images, a.work)
    models = bl.Models(a.onnx_dir, a.weights_dir)
    img = models.image_vectors(sl)
    t_img = time.time() - t0
    dets = nb.detect_people(sl.paths, os.path.join(a.work, "people.json"))
    qv = bl.query_vectors(models, sl)
    result = {"slice": a.slice, "gallery": len(sl.gallery), "queries": len(sl.queries), "rerank_k": 100,
              "image_embedding_seconds_incl_cache": round(t_img, 1), "runs": {}}
    frozen = {}
    for lang in bl.LANGS:
        rankings = {"plain": bl.plain_scores(sl, img, qv[lang])}
        rankings["nls2a"], parsed = bl.nls2a_rankings(sl, img, qv[lang], lang, dets, models)
        result.setdefault("nls2a_parsed", {})[lang] = parsed
        for method, rk in rankings.items():
            per, macro = bl.evaluate(sl, rk)
            result["runs"][f"{method}/{lang}"] = {"macro": macro, "by_category": bl.macro_by(sl, per, "cat"),
                                                   "per_query": bl.trim(per)}
            frozen[f"{method}/{lang}"] = {q: r[:100] for q, r in rk.items()}
            print(method, lang, macro, flush=True)
        per_p, _ = bl.evaluate(sl, rankings["plain"])
        per_n, _ = bl.evaluate(sl, rankings["nls2a"])
        result["runs"][f"nls2a_vs_plain/{lang}"] = bl.paired(per_p, per_n)
    # shuffled-query control: chance level for this gallery
    rng = np.random.default_rng(5)
    for lang in bl.LANGS:
        ctl = bl.plain_scores(sl, img, qv[lang][rng.permutation(len(sl.queries))])
        result["runs"][f"control_shuffled/{lang}"] = {"macro": bl.evaluate(sl, ctl)[1]}
    result["signals"] = {"images_with_face": sum(1 for d in dets.values() if d["faces"]),
                         "images_with_person_box": sum(1 for d in dets.values() if d["persons"]),
                         "detected_images": len(dets)}
    cfg = bl.SLICES[a.slice]
    result["pins"] = {
        "queries_sha256": sha(cfg["queries"]), "judgments_sha256": sha(cfg["judgments"]),
        "manifest_sha256": sha(cfg["manifest"]), "licensed_gallery_sha256": sha(os.path.join(a.work, "licensed.csv")),
        "shipped_image_model_sha256": nb.SHIPPED_SHA,
        "text_int8_onnx_sha256": sha(os.path.join(a.onnx_dir, "siglip2_b16_224_text.int8.onnx")),
        "gemma_tokenizer_sha256": sha(os.path.join(a.weights_dir, "gemma_tokenizer.model")),
        "siglip2_weights_sha256": sha(os.path.join(a.weights_dir, "siglip2_b16_224.npz")),
        "img_int8_npy_sha256": sha(os.path.join(a.work, "img_int8.npy")),
        "people_json_sha256": sha(os.path.join(a.work, "people.json")),
        "python": platform.python_version(), "numpy": np.__version__,
    }
    try:
        import onnxruntime
        result["pins"]["onnxruntime"] = onnxruntime.__version__
    except ImportError:
        pass
    os.makedirs(os.path.dirname(a.out), exist_ok=True)
    with open(a.out, "w") as f:
        json.dump(result, f, indent=1, ensure_ascii=False)
    rk_path = a.out[:-5] + "_rankings.json"
    with open(rk_path, "w") as f:
        json.dump(frozen, f, separators=(",", ":"))
    print("wrote", a.out, rk_path, "total seconds", round(time.time() - t0))


if __name__ == "__main__":
    main()
