#!/usr/bin/env bash
# Reproduce NLS-5B (#1311) on a workstation (not in CI): local query reader vs the frozen NLS-5A baseline.
# Needs: the NLS-5A cache (run ../baseline/run_nls5a.sh once, or set VS_CACHE to it), about 2 GB for the model,
# a C/C++ toolchain + cmake to build llama-cpp-python, network access to huggingface.co. About 40 min on 4 CPUs.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
R="$(cd "$HERE/../../../.." && pwd)/docs/visual-search/results/nls5/query_reader"
C="${VS_CACHE:-$HOME/.cache/atlas-vs}"
L="${NLS5B_DIR:-$HOME/.cache/atlas-nls5b}"
mkdir -p "$L" "$R/readings"

# 1. Pinned model (see results/nls5/query_reader/model_pins.json): commit-pinned URL, SHA-256 checked before use.
GGUF="$L/qwen3-1.7b-q8_0.gguf"
SHA=061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a
[ -f "$GGUF" ] || curl -fsSL -o "$GGUF" \
  https://huggingface.co/Qwen/Qwen3-1.7B-GGUF/resolve/90862c4b9d2787eaed51d12237eafdfe7c5f6077/Qwen3-1.7B-Q8_0.gguf
echo "$SHA  $GGUF" | sha256sum -c --quiet

# 2. Runtime venv (llama-cpp-python 0.3.38, MIT, built from source).
[ -x "$L/venv/bin/python" ] || { python3 -m venv "$L/venv"; "$L/venv/bin/pip" install -q llama-cpp-python==0.3.38; }
python3 -m unittest discover -s "$HERE" -p 'test_*.py'

# 3. Reader outputs. Prompt is frozen in reader.py; dev stage only logs, fidelity is scored once, eval = the 68 benchmark queries x EN/NL.
for stage in dev fidelity eval; do
  "$L/venv/bin/python" "$HERE/run_reader.py" --gguf "$GGUF" --stage $stage --threads 4 --out "$L/readings_$stage.json"
done

# 4. Retrieval against the frozen baseline (needs the NLS-5A cache venv: numpy, onnxruntime, opencv, torch).
"$C/venv/bin/python" -I "$HERE/run_retrieval.py" --readings "$L/readings_eval.json" \
  --images-nls0 "$C/nls0_images" --work-nls0 "$C/nls0_work" --images-outfit "$C/outfit_images" --work-outfit "$C/outfit_work" \
  --onnx-dir "$C/onnx" --weights-dir "$C/models" --out "$R/retrieval.json"
python3 "$HERE/summarise_reader.py" --dev "$L/readings_dev.json" --fidelity "$L/readings_fidelity.json" \
  --eval "$L/readings_eval.json" --out "$R/reader_summary.json"
cp "$L/readings_fidelity.json" "$R/readings/heldout_fidelity.json"
cp "$L/readings_eval.json" "$R/readings/benchmark_queries.json"
echo "results: $R"
