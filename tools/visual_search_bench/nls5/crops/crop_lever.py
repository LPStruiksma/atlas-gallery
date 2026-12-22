#!/usr/bin/env python3
"""NLS-5A: does a per-person crop embedding help outfit queries?

Lever, fixed before any number was seen (no tuning on judgments, no weights):
for every gallery image take the k=2 largest detected bodies (MediaPipe person boxes, YuNet
faces expanded to an upper body; nb.crops, as NLS-0), embed each crop with the same shipped
SigLIP 2 int8 image tower, and compare with the same int8 text vector.

Both candidates re-order ONLY the baseline's plain-cosine top 100, the same pool as the
baseline and as NLS-2A; the tail stays untouched and nothing is filtered:
  crop_max   score = max(full-image cosine, best crop cosine)   (NLS-0's crop term, weight 1)
  crop_mean  score = mean(full-image cosine, best crop cosine) for images with a crop,
             the full-image cosine otherwise
Diagnostics: share of positives in the pool (recall ceiling for any re-order of the top 100),
share of positives with at least one crop (detector coverage), crops per image, host timing.

  crop_lever.py --images DIR --work DIR --onnx-dir DIR --weights-dir DIR --out RESULT.json
Needs nls5/baseline/ (shared baseline) and a prior run_baseline.py --slice outfit for people.json.
"""
import argparse
import collections
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(os.path.dirname(HERE), "baseline"))
import baseline as bl  # noqa: E402
import nls_bench as nb  # noqa: E402

POOL = 100
CROPS_PER_IMAGE = 2


def crop_vectors(sl, dets, models, work):
    """Crop embeddings, owner image per crop, and host seconds per crop (0 when cached)."""
    vec_path, own_path = os.path.join(work, "crops_int8.npy"), os.path.join(work, "crops_owners.json")
    if os.path.exists(vec_path) and os.path.exists(own_path):
        return np.load(vec_path), json.load(open(own_path)), 0.0
    items, owners = [], []
    for i, p in zip(sl.gallery, sl.paths):
        for c in nb.crops(p, dets[i], CROPS_PER_IMAGE):
            items.append(c)
            owners.append(i)
    t0 = time.time()
    vec = nb.embed_images(nb.session(nb.shipped_image_model(), models.threads), items, vec_path)
    secs = (time.time() - t0) / max(1, len(items))
    json.dump(owners, open(own_path, "w"))
    return vec, owners, secs


def fuse(sl, base_rank, s, v, crops_by_img, mode):
    """New ranking for one query: reorder the top POOL by `mode`, keep the tail."""
    head = base_rank[:POOL]
    score = {}
    for i in head:
        full = float(s[sl.index[i]])
        c = crops_by_img.get(i)
        if c is None:
            score[i] = full
            continue
        best = float((c @ v).max())  # best crop cosine with THIS query
        score[i] = max(full, best) if mode == "crop_max" else 0.5 * (full + best)
    return sorted(head, key=lambda i: (-score[i], i)) + base_rank[POOL:]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--images", required=True)
    ap.add_argument("--work", required=True)
    ap.add_argument("--onnx-dir", required=True)
    ap.add_argument("--weights-dir", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    sl = bl.Slice("outfit", a.images, a.work)
    models = bl.Models(a.onnx_dir, a.weights_dir)
    img = models.image_vectors(sl)
    dets = json.load(open(os.path.join(a.work, "people.json")))
    cvec, owners, secs_per_crop = crop_vectors(sl, dets, models, a.work)
    by_img = collections.defaultdict(list)
    for o, v in zip(owners, cvec):
        by_img[o].append(v)
    by_img = {k: np.stack(v) for k, v in by_img.items()}
    qv = bl.query_vectors(models, sl)

    res = {"slice": "outfit", "gallery": len(sl.gallery), "queries": len(sl.queries), "pool": POOL,
           "levers": {"crop_max": "max(full, best crop) in the plain top 100", "crop_mean": "mean(full, best crop) when a crop exists"},
           "coverage": {"images_with_crop": len(by_img), "crops": int(len(cvec)),
                        "crops_per_image_mean": round(len(cvec) / len(sl.gallery), 3),
                        "host_seconds_per_crop": round(secs_per_crop, 4), "crops_per_image_cap": CROPS_PER_IMAGE},
           "runs": {}}
    cov, ceil = [], []
    for lang in bl.LANGS:
        base_rank = bl.plain_scores(sl, img, qv[lang])
        rankings = {"plain": base_rank}
        for mode in ("crop_max", "crop_mean"):
            rankings[mode] = {q["id"]: fuse(sl, base_rank[q["id"]], img @ v, v, by_img, mode) for q, v in zip(sl.queries, qv[lang])}
        pers = {}
        for m, rk in rankings.items():
            per, macro = bl.evaluate(sl, rk)
            pers[m] = per
            res["runs"][f"{m}/{lang}"] = {"macro": macro, "by_category": bl.macro_by(sl, per, "cat"), "per_query": bl.trim(per)}
            print(m, lang, {k: macro[k] for k in ("p10", "r50", "ndcg10", "hn_err", "queries")}, flush=True)
        for m in ("crop_max", "crop_mean"):
            res["runs"][f"{m}_vs_plain/{lang}"] = bl.paired(pers["plain"], pers[m])
        # recall ceiling and coverage, per query, over the judged positives
        rows = {}
        for q in sl.queries:
            pos = [i for i, k in sl.judged[q["id"]].items() if k == "pos"]
            inpool = set(base_rank[q["id"]][:POOL])
            rows[q["id"]] = {"positives": len(pos), "in_pool": sum(i in inpool for i in pos),
                             "with_crop": sum(i in by_img for i in pos),
                             "in_pool_with_crop": sum(i in inpool and i in by_img for i in pos)}
        tp = sum(r["positives"] for r in rows.values())
        res["runs"][f"ceiling_coverage/{lang}"] = {
            "positives": tp,
            "share_in_pool": round(sum(r["in_pool"] for r in rows.values()) / tp, 4),
            "share_with_crop": round(sum(r["with_crop"] for r in rows.values()) / tp, 4),
            "share_in_pool_with_crop": round(sum(r["in_pool_with_crop"] for r in rows.values()) / tp, 4),
            "per_query": rows}
    # hard negatives with a crop vs without, for the same denominator note
    hn = [i for q in sl.queries for i, k in sl.judged[q["id"]].items() if k == "hn"]
    res["coverage"]["hard_negative_judgments_with_crop"] = round(sum(i in by_img for i in hn) / max(1, len(hn)), 4)
    mean_crops = res["coverage"]["crops_per_image_mean"]
    res["indexing_estimate_s24plus_150k"] = {
        "assumptions": "VS_S0_MODEL_SPIKE: 60-150 ms per 224px SigLIP 2 B/16 int8 image on the S24+ big cores, "
                       "crops cost the same as a full image, person detector and YuNet already run for the index, "
                       "crop count = measured mean per image on this slice. Not a device measurement.",
        "extra_crops_150k": int(round(mean_crops * 150000)),
        "extra_hours_low": round(mean_crops * 150000 * 0.060 / 3600, 1),
        "extra_hours_high": round(mean_crops * 150000 * 0.150 / 3600, 1),
        "extra_index_mb_int8_768d": round(mean_crops * 150000 * 768 / 1e6, 1)}
    os.makedirs(os.path.dirname(a.out), exist_ok=True)
    json.dump(res, open(a.out, "w"), indent=1, ensure_ascii=False)
    json.dump({f"{m}/{lang}": {q: r[:POOL] for q, r in rk.items()} for lang in bl.LANGS
               for m, rk in [("plain", bl.plain_scores(sl, img, qv[lang]))]}, open(a.out[:-5] + "_plain_top100.json", "w"), separators=(",", ":"))
    print("wrote", a.out)


if __name__ == "__main__":
    main()
