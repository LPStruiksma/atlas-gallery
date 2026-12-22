#!/usr/bin/env python3
"""NLS-5B: parser fidelity, validator tallies, host latency and S24+ cost assumptions from the raw readings.

  summarise_reader.py --dev dev.json --fidelity fidelity.json --eval eval.json --out reader_summary.json
Standard library only. Host numbers are cloud-VM CPU numbers; the S24+ block is arithmetic from stated
assumptions (LLM_0_FEASIBILITY.md), not a measurement. The reader is a QUERY-time cost, not a per-photo cost.
"""
import argparse
import collections
import json
import os
import statistics
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "baseline"))
import nls2a  # noqa: E402


def rule_fid(rows):
    """The deterministic rule reader (nls2a.parse) scored on the same hand-written gold, same rows."""
    out = {}
    for lang in ("en", "nl", "all"):
        rs = [r for r in rows if lang in ("all", r["lang"])]
        cnt = pres = ph = phd = 0
        for r in rs:
            g = r["gold"] if "gold" in r else None
            sem = nls2a.parse(r["text"])
            kind, value = GOLD[r["id"]]["count"]
            got = ("none", 0) if sem.count is None else (sem.count.kind, sem.count.value)
            cnt += got == (kind, value)
            gn = GOLD[r["id"]]["negated"]
            pres += (sem.negated_clause is not None) == (gn is not None)
            if gn is not None and r["lang"] == "en":
                phd += 1
                ph += sem.negated_clause is not None and gn in sem.negated_clause
        out[lang] = {"queries": len(rs), "count_exact": cnt, "negation_presence_correct": pres,
                     "negation_phrase_correct_en_only": ph, "negation_phrase_denominator_en_only": phd}
    return out


GOLD = {}


def tally(rows):
    n = collections.Counter()
    for r in rows:
        n["valid" if r["reading"] else "fallback_to_original"] += 1
        for x in r["notes"]:
            n[x.split(":")[0]] += 1
    return dict(n)


def fid(rows):
    out = {}
    for lang in ("en", "nl", "all"):
        rs = [r for r in rows if lang in ("all", r["lang"])]
        v = [r["fidelity"] for r in rs if r["fidelity"]["valid"]]
        neg = [f["negation_phrase"] for f in v if f["negation_phrase"] is not None]
        hits, pred, gold = (sum(f[k] for f in v) for k in ("clothing_hits", "clothing_pred", "clothing_gold"))
        out[lang] = {"queries": len(rs), "valid_output": len(v),
                     "count_exact": sum(f["count"] for f in v), "count_denominator": len(v),
                     "negation_presence_correct": sum(f["negation_presence"] for f in v),
                     "negation_phrase_correct": sum(bool(x) for x in neg), "negation_phrase_denominator": len(neg),
                     "clothing_set_exact": sum(f["clothing_exact"] for f in v),
                     "clothing_precision": round(hits / pred, 3) if pred else None,
                     "clothing_recall": round(hits / gold, 3) if gold else None}
    return out


def main():
    ap = argparse.ArgumentParser()
    for k in ("dev", "fidelity", "eval", "out"):
        ap.add_argument("--" + k, required=True)
    a = ap.parse_args()
    facets = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "facets.json"), encoding="utf-8"))
    for k in ("dev", "fidelity"):
        for p in facets[k]:
            GOLD[p["id"]] = p["gold"]
    dev, fi, ev = (json.load(open(p, encoding="utf-8")) for p in (a.dev, a.fidelity, a.eval))
    secs = sorted(r["seconds"] for r in ev["rows"])
    gen = sorted(r["completion_tokens"] for r in ev["rows"])
    pt = [r["prompt_tokens"] for r in ev["rows"]]
    med_gen, p90_gen = statistics.median(gen), gen[int(0.9 * len(gen)) - 1]
    out = {
        "model": {"file": ev["model_file"], "prompt_sha256": ev["prompt_sha256"], "decoding": ev["decoding"],
                  "host": ev["host"]},
        "dev_fidelity": fid(dev["rows"]), "heldout_fidelity": fid(fi["rows"]),
        "rule_reader_dev": rule_fid(dev["rows"]), "rule_reader_heldout": rule_fid(fi["rows"]),
        "validator_tally": {"dev": tally(dev["rows"]), "heldout": tally(fi["rows"]), "benchmark_queries": tally(ev["rows"])},
        "host_latency_seconds_per_query": {"median": round(statistics.median(secs), 2), "p90": secs[int(0.9 * len(secs)) - 1],
                                           "max": secs[-1], "note": "4 vCPU cloud VM, 2 threads, other jobs sharing the host for part of the run"},
        "tokens": {"prompt_median": statistics.median(pt), "generated_median": med_gen, "generated_p90": p90_gen},
        "s24plus_query_cost_estimate": {
            "kind": "ESTIMATE, not a device measurement; per search request, never per photo",
            "assumptions": ["Qwen3 1.7B at int4 is about 1.1 GB of weights and 1.6 GB of RAM (LLM_0_FEASIBILITY.md)",
                            "decode 9-18 tokens/s on the S24+ CPU (memory-bandwidth bound, LLM_0_FEASIBILITY.md)",
                            "the fixed 800-token instruction and examples are KV-cached; only the request (about 20 tokens) is prefilled",
                            "no runtime for this model ships in the app: a new inference dependency and a model download path would each need an owner decision"],
            "decode_seconds_median_reader": [round(med_gen / 18, 1), round(med_gen / 9, 1)],
            "decode_seconds_p90_reader": [round(p90_gen / 18, 1), round(p90_gen / 9, 1)],
            "extra_ram_gb": 1.6, "weights_gb_int4": 1.1,
            "indexing_cost": "none (query-time only); the photo index is unchanged"},
    }
    json.dump(out, open(a.out, "w"), indent=1, ensure_ascii=False)
    print(json.dumps(out, indent=1, ensure_ascii=False))


if __name__ == "__main__":
    main()
