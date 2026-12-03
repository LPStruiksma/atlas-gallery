#!/usr/bin/env bash
# Reproduce NLS-5A (#1310) end to end on a workstation (not in CI): the shared retrieval
# baseline on NLS-0's 33 queries, the outfit slice, the exact NLS-2A scoring, and the
# per-person crop lever. Cache under $VS_CACHE (default ~/.cache/atlas-vs), outside the repo.
# Needs ~12 GB disk, Python 3.11+, 4 CPUs (about 90 minutes cold), and network access to
# storage.googleapis.com and open-images-dataset.s3.amazonaws.com. Run from anywhere.
#   NLS5_REBUILD_SLICE=1 rebuilds the outfit manifest/judgments from the annotations (must not change).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
B="$(dirname "$(dirname "$HERE")")"                 # tools/visual_search_bench
R="$(dirname "$(dirname "$B")")/docs/visual-search/results/nls5"
C="${VS_CACHE:-$HOME/.cache/atlas-vs}"
mkdir -p "$C"/{models,onnx,data,nls0_images,nls0_work,outfit_images,outfit_work} "$R/baseline" "$R/crops"

if [ ! -x "$C/venv/bin/python" ]; then
  python3 -m venv "$C/venv"
  "$C/venv/bin/pip" install -q -r "$B/requirements.txt"
fi
PY="$C/venv/bin/python -I"

fetch() { # url dest [sha256]
  [ -f "$2" ] || { curl -fsSL -o "$2.part" "$1" && mv "$2.part" "$2"; }
  [ -z "${3:-}" ] || echo "$3  $2" | sha256sum -c --quiet
}
for k in siglip2_b16_224 gemma_tokenizer; do
  read -r url sha < <($PY -c "import json;d=json.load(open('$B/models.json'))['$k'];print(d['url'],d['sha256'])")
  fetch "$url" "$C/models/$(basename "$url")" "$sha"
done
OI=https://storage.googleapis.com/openimages
for u in v7/oidv7-class-descriptions.csv \
         v7/oidv7-val-annotations-human-imagelabels.csv v5/validation-annotations-bbox.csv \
         2018_04/validation/validation-images-with-rotation.csv \
         v7/oidv7-test-annotations-human-imagelabels.csv v5/test-annotations-bbox.csv \
         2018_04/test/test-images-with-rotation.csv 2018_04/train/train-images-boxable-with-rotation.csv; do
  fetch "$OI/$u" "$C/data/$(basename "$u")"
done

# 0. Offline tests of the NLS-2A port.
$PY -m unittest discover -s "$HERE" -p 'test_*.py'

# 1. Text tower (PyTorch port -> ONNX int8) as in NLS-0. The image tower is the shipped asset (its hash is pinned in run_baseline.py).
[ -f "$C/onnx/siglip2_b16_224_text.int8.onnx" ] || $PY "$B/text_tower.py" --weights-dir "$C/models" --out-dir "$C/onnx"

# 2. Slices: NLS-0 as committed; outfit slice from the Open Images annotations.
if [ "${NLS5_REBUILD_SLICE:-0}" = 1 ]; then
  $PY "$B/nls5/crops/build_outfit_slice.py" --oi-dir "$C/data" --out-dir "$C/outfit_rebuilt"
  cmp "$C/outfit_rebuilt/outfit_manifest.csv" "$B/nls5/crops/data/outfit_manifest.csv"
  cmp "$C/outfit_rebuilt/outfit_judgments.csv" "$B/nls5/crops/data/outfit_judgments.csv"
fi
$PY "$B/fetch_images.py" --manifest "$B/data/nls0_manifest.csv" \
  --metadata "$C/data/train-images-boxable-with-rotation.csv" \
  --metadata "$C/data/validation-images-with-rotation.csv" --metadata "$C/data/test-images-with-rotation.csv" \
  --cache "$C/nls0_images" --out "$C/nls0_work/licensed.csv"
$PY "$B/fetch_images.py" --manifest "$B/nls5/crops/data/outfit_manifest.csv" \
  --metadata "$C/data/validation-images-with-rotation.csv" --metadata "$C/data/test-images-with-rotation.csv" \
  --cache "$C/outfit_images" --out "$C/outfit_work/licensed.csv"

# 3. Baseline: plain int8 cosine and exact NLS-2A, both slices, EN and NL.
for s in nls0 outfit; do
  $PY "$HERE/run_baseline.py" --slice $s --images "$C/${s}_images" --work "$C/${s}_work" \
    --onnx-dir "$C/onnx" --weights-dir "$C/models" --out "$R/baseline/$s.json"
done

# 4. Crop lever on the outfit slice, same candidate pool as the baseline.
$PY "$B/nls5/crops/crop_lever.py" --images "$C/outfit_images" --work "$C/outfit_work" \
  --onnx-dir "$C/onnx" --weights-dir "$C/models" --out "$R/crops/outfit_crops.json"
echo "results: $R"
