#!/usr/bin/env bash
# Run from the repository root in the benchmark venv. Use a fresh directory outside Git.
set -eu
work="$(mktemp -d)"
echo "OCR-0B working directory $work"
python3 -m pip freeze > "$work/packages.txt"
python3 -m tools.ocr_bench.gen_corpus "$work/corpus" --seed 873
python3 -m tools.ocr_bench.ocr0b prefilter "$work/corpus" "$work/filter.json" --minimum-recall .99
python3 tools/ocr_bench/fetch_models.py "$work/fp32"
python3 -m tools.ocr_bench.ocr0b quantize "$work/fp32" "$work/int8"
python3 - "$work" <<'PY'
import json, shutil, sys
from pathlib import Path
from tools.ocr_bench.ocr0b import MODELS, sha256

root = Path(sys.argv[1])
for row in json.loads((root / "int8/quantization.json").read_text())["result"]:
    if row["status"] != "SESSION_VALIDATED":
        continue
    name = row["component"]
    directory, filename = MODELS[name]
    source = root / "int8" / f"{name}.int8.onnx"
    if sha256(source) != row["int8_sha256"]:
        raise ValueError(f"Quantized file changed: {name}")
    target = root / "int8" / directory
    target.mkdir()
    for config in (root / "fp32" / directory).iterdir():
        if config.suffix in (".yml", ".json"):
            shutil.copyfile(config, target / config.name)
    shutil.copyfile(source, target / filename)
PY
failed=0
for precision in fp32 int8; do
    for candidate in ppocr doctr; do
        out="$work/$precision/$candidate"
        if ! python3 -m tools.ocr_bench.ocr0b benchmark "$candidate" "$work/corpus" "$work/$precision" \
                "$out.json" --threads 1 --warmup 5 --prefilter-results "$work/filter.json" ||
           ! python3 tools/ocr_bench/run_models.py "$candidate" "$work/corpus" "$work/$precision" "$out.jsonl" --threads 1 ||
           ! python3 -m tools.ocr_bench.evaluate "$work/corpus/manifest.jsonl" "$out.jsonl" --split test --output "$out-test.json"; then
            echo "$precision $candidate NOT MEASURED" >&2
            failed=1
        fi
    done
done
exit "$failed"
