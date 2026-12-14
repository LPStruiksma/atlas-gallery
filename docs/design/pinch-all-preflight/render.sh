#!/bin/sh
# Render the PINCH-ALL frames: sh render.sh DIR
# Each SVG is wrapped in an HTML page that loads the app's Funnel fonts, then screenshot by headless Chromium
# at 2040 x 2340 and quantized to 256 colours (Floyd-Steinberg), as the TRASH-1 and ORG-LIVE frames.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
DIR=$(cd "$1" && pwd)
FONT="$HERE/../../../app/src/main/res/font"
for svg in "$DIR"/*.svg; do
  page="$DIR/.render.html"
  {
    printf '<html><head><style>@font-face{font-family:"Funnel Sans";src:url("file://%s/funnel_sans.ttf")}' "$FONT"
    printf '@font-face{font-family:"Funnel Display";src:url("file://%s/funnel_display.ttf")}body{margin:0}</style></head><body>' "$FONT"
    cat "$svg"
    printf '</body></html>'
  } > "$page"
  chromium --headless --disable-gpu --no-sandbox --hide-scrollbars --allow-file-access-from-files \
    --virtual-time-budget=3000 --window-size=2040,2340 --screenshot="${svg%.svg}.png" "file://$page" >/dev/null 2>&1
done
rm -f "$DIR/.render.html"
python3 - "$DIR" <<'EOF'
import os, sys
from PIL import Image
d = sys.argv[1]
for f in sorted(os.listdir(d)):
    if f.endswith(".png"):
        p = os.path.join(d, f)
        Image.open(p).convert("RGB").quantize(256, dither=Image.Dither.FLOYDSTEINBERG).save(p, optimize=True)
EOF
