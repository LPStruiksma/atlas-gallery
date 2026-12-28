#!/usr/bin/env python3
"""NLS-5B: does the local query reader improve retrieval over the frozen NLS-5A baseline?

  run_retrieval.py --readings readings_eval.json --images-nls0 DIR --work-nls0 DIR --images-outfit DIR
      --work-outfit DIR --onnx-dir DIR --weights-dir DIR --out RESULT.json

Same slices, manifests, judgments, image vectors, int8 text tower, ordering contract and
paired bootstrap as NLS-5A (nls5/baseline/baseline.py). Methods, all fixed before any number was seen:

  plain          original text, int8 cosine                     (frozen baseline)
  nls2a          rule reader (nls2a.parse) + exact NLS-2A rerank (frozen baseline)
  reader_2a      reader count + negation instead of the rules, same NLS-2A rerank, same plain candidates
  scene          cosine with the reader's English scene phrase (changes candidate generation)
  fuse           mean of the original-text and scene-phrase cosines (changes candidate generation)
  fuse_2a        reader count + negation + NLS-2A rerank on fuse's top 100
  (outfit only)  fuse + crop_max, plain + crop_max: the reader-plus-crop ablation (crop_lever.py)

A query whose reader output failed validation uses its original text and the rule reader
(counted as fallback). Candidate recall (positives in the top 100 / top 50) is reported next
to every method because scene and fuse change which images the head contains.
"""
import argparse
import collections
import hashlib
import json
import os
import platform
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
NLS5 = os.path.dirname(HERE)
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(NLS5, "baseline"))
sys.path.insert(0, os.path.join(NLS5, "crops"))
import baseline as bl  # noqa: E402
import crop_lever as cl  # noqa: E402
import nls2a  # noqa: E402
import nls_bench as nb  # noqa: E402
import reader  # noqa: E402


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def semantics_for(reading, query):
    """Reader semantics when the reading is valid, else the rule reader's."""
    if reading is None:
        return nls2a.parse(query)
    k = reading["count_kind"]
    count = None if k == "none" else nls2a.Count(k, reading["count_value"] if k != "crowd" else 0)
    return nls2a.Semantics(count, reading["negated"])


def rerank_head(sl, order, s, sem, dets, models, neg_cache):
    """NLS-2A on the first 100 of `order` (semantic score s); tail untouched."""
    neg = None
    if sem.negated_clause:
        if sem.negated_clause not in neg_cache:
            neg_cache[sem.negated_clause] = models.encode([sem.negated_clause])[0]
        neg = bl_img @ neg_cache[sem.negated_clause]
    cands = []
    for i in order[:nls2a.TOP_K]:
        f, p = bl.people_counts(dets, i)
        cands.append(nls2a.Candidate(i, float(s[sl.index[i]]), f, p, None if neg is None else float(neg[sl.index[i]])))
    return [r.id for r in nls2a.rerank(sem, cands)] + order[nls2a.TOP_K:]


def candidate_recall(sl, rankings, ks=(50, 100)):
    rows = {}
    for q in sl.queries:
        pos = [i for i, k in sl.judged[q["id"]].items() if k == "pos"]
        if not pos:
            continue
        r = rankings[q["id"]]
        rows[q["id"]] = {f"r{k}": sum(i in set(r[:k]) for i in pos) / len(pos) for k in ks}
    return {f"r{k}": round(float(np.mean([v[f"r{k}"] for v in rows.values()])), 4) for k in ks}


def run_slice(name, images, work, a, models, readings, out):
    global bl_img
    sl = bl.Slice(name, images, work)
    img = bl_img = models.image_vectors(sl)
    dets = nb.detect_people(sl.paths, os.path.join(work, "people.json"))
    qv = bl.query_vectors(models, sl)
    neg_cache = {}
    crops = None
    if name == "outfit":
        cvec, owners, _ = cl.crop_vectors(sl, dets, models, work)
        by = collections.defaultdict(list)
        for o, v in zip(owners, cvec):
            by[o].append(v)
        crops = {k: np.stack(v) for k, v in by.items()}
    for lang in bl.LANGS:
        rows = {r["id"]: r for r in readings if r["lang"] == lang}
        reads = {q["id"]: rows[f"{name}/{q['id']}"]["reading"] for q in sl.queries}
        scene_text = [reads[q["id"]]["scene"] if reads[q["id"]] else q[lang] for q in sl.queries]
        vs = models.encode(scene_text)
        vo = qv[lang]
        vf = (vo + vs) / 2          # mean of the two cosines (cosine is linear in the query vector)
        rk = {"plain": bl.plain_scores(sl, img, vo)}
        rk["nls2a"], _ = bl.nls2a_rankings(sl, img, vo, lang, dets, models)
        rk["reader_2a"], rk["scene"], rk["fuse"], rk["fuse_2a"] = {}, {}, {}, {}
        for q, o, s_, f_ in zip(sl.queries, vo, vs, vf):
            sem = semantics_for(reads[q["id"]], q[lang])
            so, ss, sf = img @ o, img @ s_, img @ f_
            plain = rk["plain"][q["id"]]
            rk["scene"][q["id"]] = bl.plain_order(sl, ss)
            rk["fuse"][q["id"]] = bl.plain_order(sl, sf)
            rk["reader_2a"][q["id"]] = rerank_head(sl, plain, so, sem, dets, models, neg_cache)
            rk["fuse_2a"][q["id"]] = rerank_head(sl, rk["fuse"][q["id"]], sf, sem, dets, models, neg_cache)
        if crops is not None:
            rk["plain_crop"] = {q["id"]: cl.fuse(sl, rk["plain"][q["id"]], img @ o, o, crops, "crop_max")
                                for q, o in zip(sl.queries, vo)}
            rk["fuse_crop"] = {q["id"]: cl.fuse(sl, rk["fuse"][q["id"]], img @ f_, f_, crops, "crop_max")
                               for q, f_ in zip(sl.queries, vf)}
        pers = {}
        for m, r in rk.items():
            per, macro = bl.evaluate(sl, r)
            pers[m] = per
            out["runs"][f"{name}/{m}/{lang}"] = {"macro": macro, "candidate_recall": candidate_recall(sl, r),
                                                 "by_category": bl.macro_by(sl, per, "cat"),
                                                 "per_query": bl.trim(per)}
            print(name, m, lang, {k: macro[k] for k in ("p10", "r50", "ndcg10", "hn_err")},
                  out["runs"][f"{name}/{m}/{lang}"]["candidate_recall"], flush=True)
        for m, ref in (("reader_2a", "nls2a"), ("scene", "plain"), ("fuse", "plain"), ("fuse_2a", "plain"),
                       ("fuse_2a", "nls2a"), ("fuse_2a", "fuse"), ("fuse_crop", "plain_crop"), ("fuse_crop", "fuse"),
                       ("plain_crop", "plain"), ("fuse_2a_crop", "fuse_2a")):
            if m in pers and ref in pers:
                out["runs"][f"{name}/{m}_vs_{ref}/{lang}"] = bl.paired(pers[ref], pers[m])
        # which queries the reader changed, and what it said (no personal data: benchmark queries only)
        out["reader_vs_rules"][f"{name}/{lang}"] = {
            q["id"]: {"valid": reads[q["id"]] is not None,
                      "rule": {"count": (lambda c: None if c is None else [c.kind, c.value])(nls2a.parse(q[lang]).count),
                               "negated": nls2a.parse(q[lang]).negated_clause},
                      "reader": None if reads[q["id"]] is None else
                      {"count": reader.to_rule_count(reads[q["id"]]), "negated": reads[q["id"]]["negated"],
                       "scene": reads[q["id"]]["scene"], "clothing": reads[q["id"]]["clothing"]}}
            for q in sl.queries}
        # invalid-output share
        out["fallback"][f"{name}/{lang}"] = {"queries": len(sl.queries),
                                              "fallback_to_original": sum(v is None for v in reads.values())}
    out["pins"][name] = {"queries_sha256": sha(bl.SLICES[name]["queries"]),
                         "judgments_sha256": sha(bl.SLICES[name]["judgments"]),
                         "manifest_sha256": sha(bl.SLICES[name]["manifest"]),
                         "licensed_gallery_sha256": sha(os.path.join(work, "licensed.csv")),
                         "img_int8_npy_sha256": sha(os.path.join(work, "img_int8.npy")),
                         "people_json_sha256": sha(os.path.join(work, "people.json"))}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--readings", required=True)
    ap.add_argument("--images-nls0", required=True)
    ap.add_argument("--work-nls0", required=True)
    ap.add_argument("--images-outfit", required=True)
    ap.add_argument("--work-outfit", required=True)
    ap.add_argument("--onnx-dir", required=True)
    ap.add_argument("--weights-dir", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    rd = json.load(open(a.readings, encoding="utf-8"))
    models = bl.Models(a.onnx_dir, a.weights_dir)
    out = {"unit": "NLS-5B", "issue": 1311, "readings_sha256": sha(a.readings), "reader_model_file": rd["model_file"],
           "reader_prompt_sha256": rd["prompt_sha256"], "runs": {}, "reader_vs_rules": {}, "fallback": {}, "pins": {}}
    run_slice("nls0", a.images_nls0, a.work_nls0, a, models, rd["rows"], out)
    run_slice("outfit", a.images_outfit, a.work_outfit, a, models, rd["rows"], out)
    out["pins"].update({"text_int8_onnx_sha256": sha(os.path.join(a.onnx_dir, "siglip2_b16_224_text.int8.onnx")),
                        "gemma_tokenizer_sha256": sha(os.path.join(a.weights_dir, "gemma_tokenizer.model")),
                        "shipped_image_model_sha256": nb.SHIPPED_SHA, "python": platform.python_version(),
                        "numpy": np.__version__})
    os.makedirs(os.path.dirname(a.out), exist_ok=True)
    json.dump(out, open(a.out, "w"), indent=1, ensure_ascii=False)
    print("wrote", a.out)


if __name__ == "__main__":
    main()
