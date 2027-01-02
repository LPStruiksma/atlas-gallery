#!/usr/bin/env python3
"""NLS-5A shared retrieval baseline: the fixed interface later levers score against.

One place that loads a benchmark slice (NLS-0's 33 queries, or the NLS-5A outfit
slice), the pinned shipped SigLIP 2 int8 image vectors, the int8 text tower, the
people detections, and exposes:

  Slice            gallery, queries, judgments (pos / hn / neg) and hard-negative cruxes
  plain_scores     plain int8-image x int8-text cosine, one row per query
  nls2a_scores     the exact NLS-2A contract (nls2a.py) applied to that cosine's top 100
  evaluate         P@10, R@50, nDCG@10, AP, hard-negative error and denominators
  paired           paired per-query deltas with a seeded bootstrap interval

Ordering contract everywhere: score descending, then ImageID ascending; the NLS-2A
returned-list order (reranked head, untouched tail) is turned into scores by
position, so no later global sort can undo it. Nothing here reads a personal photo.
"""
import collections
import csv
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
BENCH = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, BENCH)
sys.path.insert(0, HERE)
import nls_bench as nb  # noqa: E402
import nls2a  # noqa: E402
import text_tower as tt  # noqa: E402

LANGS = ("en", "nl")
SLICES = {
    "nls0": dict(queries=os.path.join(BENCH, "data", "nls0_queries.json"),
                 judgments=os.path.join(BENCH, "data", "nls0_judgments.csv"),
                 manifest=os.path.join(BENCH, "data", "nls0_manifest.csv")),
    "outfit": dict(queries=os.path.join(BENCH, "nls5", "crops", "outfit_queries.json"),
                   judgments=os.path.join(BENCH, "nls5", "crops", "data", "outfit_judgments.csv"),
                   manifest=os.path.join(BENCH, "nls5", "crops", "data", "outfit_manifest.csv")),
}


class Slice:
    def __init__(self, name, images, work):
        cfg = SLICES[name]
        self.name, self.images, self.work = name, images, work
        self.queries = json.load(open(cfg["queries"], encoding="utf-8"))["queries"]
        # licensed.csv: manifest rows whose CC BY 2.0 licence fetch_images.py re-checked and fetched
        self.gallery = [r["ImageID"] for r in csv.DictReader(open(os.path.join(work, "licensed.csv")))]
        self.index = {i: k for k, i in enumerate(self.gallery)}
        self.judged = collections.defaultdict(dict)
        self.cruxes = collections.defaultdict(dict)
        for r in csv.DictReader(open(cfg["judgments"])):
            if r["ImageID"] in self.index:
                self.judged[r["QueryID"]][r["ImageID"]] = r["Kind"]
                if r["Kind"] == "hn":
                    self.cruxes[r["QueryID"]][r["ImageID"]] = r["Crux"]
        self.paths = [os.path.join(images, i + ".jpg") for i in self.gallery]


class Models:
    """The shipped int8 image tower and the int8 text tower, with disk caches under `work`."""

    def __init__(self, onnx_dir, weights_dir, threads=None):
        self.threads = threads or os.cpu_count()
        self.tok = tt.Tokenizer(os.path.join(weights_dir, "gemma_tokenizer.model"))
        self.text = nb.session(os.path.join(onnx_dir, "siglip2_b16_224_text.int8.onnx"), self.threads)

    def encode(self, texts):
        return self.text.run(None, {"tokens": self.tok(texts)})[0]

    def image_vectors(self, sl):
        from PIL import Image
        cache = os.path.join(sl.work, "img_int8.npy")
        loaders = [lambda p=p: Image.open(p) for p in sl.paths]
        return nb.embed_images(nb.session(nb.shipped_image_model(), self.threads), loaders, cache)


def query_vectors(models, sl):
    return {lang: models.encode([q[lang] for q in sl.queries]) for lang in LANGS}


def order_to_scores(order):
    """Ranked ImageID list -> scores that sort back to that list (no tie left)."""
    n = len(order)
    return {i: float(n - k) for k, i in enumerate(order)}


def plain_order(sl, scores):
    """Full ranking for one query: score descending, then ImageID ascending."""
    return sorted(sl.gallery, key=lambda i: (-float(scores[sl.index[i]]), i))


def plain_scores(sl, img, qvec):
    """dict query id -> ranked ImageID list, plain cosine."""
    return {q["id"]: plain_order(sl, img @ v) for q, v in zip(sl.queries, qvec)}


def people_counts(dets, i):
    d = dets[i]
    return len(d["faces"]), len(d["persons"])


def nls2a_rankings(sl, img, qvec, lang, dets, models):
    """dict query id -> ranked ImageID list after the exact NLS-2A contract on the top 100.

    Faces and persons come from the cached YuNet / MediaPipe detections; every gallery image
    was detected, so a count of 0 is an observed zero. The negated clause is encoded with the
    same int8 text tower and compared with the same int8 image vectors.
    """
    out, parsed = {}, {}
    for q, v in zip(sl.queries, qvec):
        sem = nls2a.parse(q[lang])
        parsed[q["id"]] = {"count": None if sem.count is None else [sem.count.kind, sem.count.value],
                           "negated": sem.negated_clause}
        s = img @ v
        base = plain_order(sl, s)
        neg = None
        if sem.negated_clause:
            neg = img @ models.encode([sem.negated_clause])[0]
        cands = []
        for i in base[:nls2a.TOP_K]:
            f, p = people_counts(dets, i)
            cands.append(nls2a.Candidate(i, float(s[sl.index[i]]), f, p,
                                         None if neg is None else float(neg[sl.index[i]])))
        head = [r.id for r in nls2a.rerank(sem, cands)]
        out[q["id"]] = head + base[nls2a.TOP_K:]
    return out, parsed


# ---------------------------------------------------------------- evaluation

def evaluate(sl, rankings):
    """rankings: dict query id -> ranked ImageID list. Returns (per-query, macro)."""
    per = {}
    for q in sl.queries:
        per[q["id"]] = nb.query_metrics(order_to_scores(rankings[q["id"]]), sl.judged[q["id"]], sl.cruxes[q["id"]])
    return per, nb.macro(per)


def macro_by(sl, per, key):
    groups = collections.defaultdict(dict)
    for q in sl.queries:
        groups[q.get(key, "")][q["id"]] = per[q["id"]]
    return {k: nb.macro(v) for k, v in sorted(groups.items())}


def trim(per):
    return {k: ({kk: (round(vv, 4) if isinstance(vv, float) else vv) for kk, vv in m.items() if kk != "hn_err_by_kind"}
                if m else None) for k, m in per.items()}


def paired(per_base, per_cand, metrics=("p10", "r50", "ndcg10", "hn_err"), boot=10000, seed=5):
    """Paired per-query deltas (candidate - baseline) with a seeded bootstrap 95% interval over queries."""
    ids = [k for k in per_base if per_base[k] and per_cand.get(k)]
    rng = np.random.default_rng(seed)
    out = {"queries": len(ids)}
    for m in metrics:
        pairs = [(per_base[k][m], per_cand[k][m]) for k in ids if per_base[k][m] is not None and per_cand[k][m] is not None]
        d = np.array([c - b for b, c in pairs])
        if not len(d):
            continue
        means = d[rng.integers(0, len(d), (boot, len(d)))].mean(axis=1)
        lo, hi = np.percentile(means, [2.5, 97.5])
        better = (d < 0) if m == "hn_err" else (d > 0)
        worse = (d > 0) if m == "hn_err" else (d < 0)
        out[m] = {"base": round(float(np.mean([b for b, _ in pairs])), 4), "cand": round(float(np.mean([c for _, c in pairs])), 4),
                  "delta": round(float(d.mean()), 4), "ci95": [round(float(lo), 4), round(float(hi), 4)],
                  "improved": int(better.sum()), "regressed": int(worse.sum()), "equal": int((d == 0).sum()), "n": len(d)}
    return out
