#!/usr/bin/env python3
"""NLS-5B: run the local query reader (llama.cpp, grammar-constrained JSON) and store every raw output.

  run_reader.py --gguf MODEL.gguf --stage dev|fidelity|eval --out readings.json [--prompt-version N]

dev       the dev pairs only (prompt iteration; shots are never scored)
fidelity  the held-out fidelity pairs (run once, after the prompt is frozen)
eval      all NLS-0 and outfit queries, EN and NL (the retrieval benchmark inputs)
Raw model text, validator notes, validated reading and host timing are all kept per query.
Needs `llama-cpp-python` (MIT); never run in CI.
"""
import argparse
import json
import os
import platform
import time

import reader

HERE = os.path.dirname(os.path.abspath(__file__))
BENCH = os.path.dirname(os.path.dirname(HERE))


def load_shots():
    d = json.load(open(os.path.join(HERE, "data", "facets.json"), encoding="utf-8"))
    shots = []
    for s in d["shots"]:
        for lang in ("en", "nl"):
            r = reader.reading_from_gold(s["gold"], s["scene"])
            r["negation_span"] = s["span_" + lang]
            shots.append({"text": s[lang], "reading": r})
    # interleave EN/NL pairs so neither language is last
    shots = [shots[i] for i in (0, 3, 4, 7, 2, 5, 6, 1)]
    return d, shots


def items(stage):
    d, _ = load_shots()
    if stage in ("dev", "fidelity"):
        return [{"id": p["id"], "lang": lang, "text": p[lang], "gold": p["gold"]}
                for p in d[stage] for lang in ("en", "nl")]
    out = []
    for name, path in (("nls0", os.path.join(BENCH, "data", "nls0_queries.json")),
                       ("outfit", os.path.join(BENCH, "nls5", "crops", "outfit_queries.json"))):
        for q in json.load(open(path, encoding="utf-8"))["queries"]:
            for lang in ("en", "nl"):
                out.append({"id": f"{name}/{q['id']}", "lang": lang, "text": q[lang], "gold": None})
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--gguf", required=True)
    ap.add_argument("--stage", required=True, choices=("dev", "fidelity", "eval"))
    ap.add_argument("--out", required=True)
    ap.add_argument("--threads", type=int, default=4)
    ap.add_argument("--limit", type=int)
    a = ap.parse_args()
    from llama_cpp import Llama, LlamaGrammar
    _, shots = load_shots()
    llm = Llama(model_path=a.gguf, n_ctx=3072, n_threads=a.threads, verbose=False, seed=0)
    grammar = LlamaGrammar.from_json_schema(json.dumps(reader.SCHEMA))
    rows = []
    for it in items(a.stage)[: a.limit]:
        t0 = time.perf_counter()
        r = llm(reader.build_prompt(shots, it["text"]), max_tokens=260, temperature=0.0, grammar=grammar,
                stop=["\n\n", "Request:"])
        dt = time.perf_counter() - t0
        raw = r["choices"][0]["text"]
        reading, notes = reader.validate(it["text"], raw)
        row = {"id": it["id"], "lang": it["lang"], "text": it["text"], "raw": raw, "notes": notes,
               "reading": reading, "seconds": round(dt, 3), "prompt_tokens": r["usage"]["prompt_tokens"],
               "completion_tokens": r["usage"]["completion_tokens"]}
        if it["gold"] is not None:
            row["fidelity"] = reader.fidelity(reading, it["gold"])
        rows.append(row)
        print(it["id"], it["lang"], round(dt, 1), json.dumps(reading, ensure_ascii=False), notes, flush=True)
    json.dump({"stage": a.stage, "model_file": os.path.basename(a.gguf),
               "prompt_sha256": __import__("hashlib").sha256(reader.build_prompt(shots, "").encode()).hexdigest(),
               "decoding": "temperature 0, seed 0, grammar-constrained JSON (reader.SCHEMA)",
               "host": f"{platform.machine()}, {a.threads} threads, llama-cpp-python "
                       f"{__import__('llama_cpp').__version__}", "rows": rows},
              open(a.out, "w"), indent=1, ensure_ascii=False)


if __name__ == "__main__":
    main()
