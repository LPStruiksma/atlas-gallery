#!/usr/bin/env python3
"""DESIGN-8T #627 / DESIGN-8R3 #905: proposed Lapis Atlas (Quiet Frame v3) viewer target geometry.

One geometry model produces every number, table and SVG in this folder, so the
diagrams cannot drift from the tables. Run from anywhere:

    python3 docs/design/viewer-142-target/generate_target.py

Inputs (both MEASURED, current viewer only):
         measured-baseline.json  three-button #616 frames, copied from emulator artifacts by
                                 extract_baseline.py;
         gesture-833-input.json  gesture-navigation #833 frames (px), with provenance.
Outputs: target-geometry.json, tables.md, GESTURE_NAV.md, svg/*.svg and boards/*.svg (PROPOSED
         values). boards/*.png are rendered from boards/*.svg separately by render_boards.mjs
         (Playwright); this script does not write PNGs.
Units are dp unless named px. Origin is the window's top-left corner.
Everything the model *proposes* is a target, not an observation. Text widths
are estimates (see TEXT_EM) and must be re-measured on the implementation PR.
"""
import html
import json
import math
import pathlib
import re

HERE = pathlib.Path(__file__).resolve().parent
SVG_DIR = HERE / "svg"
BOARD_DIR = HERE / "boards"

# ---- Proposed constants (Quiet Frame v3 "Lapis Atlas", #654; each one is a target) ----
# Samsung parity governs WHAT the viewer can do (§1/§6 features), not where or how
# it looks (#654 OWNER_INTENT rule 1). Values v3 does not name are marked "v3 silent".
EDGE = 12.0          # visible chrome edge to safeDrawing edge (v3 silent; Atlas choice)
HIT = 48.0           # semantic hit size for icon actions (v3: touch targets >= 48 dp)
PAD = 4.0            # hit rectangle extends this far beyond the visible pill
TOP_PILL = 40.0      # visible top pill height / back pill diameter
GLYPH = 22.0         # icon artwork (v3 silent; v2 value carried until L2 sets icons)
ACTION_GAP = 8.0     # gap between adjacent bottom-pill hit rectangles
TILE_W, TILE_H, TILE_GAP = 44.0, 56.0, 4.0  # Atlas choice: 48 dp pitch = 48 dp touch cells (C1 resolved)
TILE_R = 8.0         # v3 strip-tile radius
CENTRE_SCALE = 1.0   # current item is marked by the ring alone, not by size
RING = 2.0           # v3: 2 dp white ring on the current item
KEYLINE = 1.0        # proposed 1 dp black keyline outside the white ring (C3)
STRIP_BAND = 4.0 + TILE_H + 4.0  # 64 dp touch band (ring-only selection, Lukas 2026-12-10)
STRIP_TO_PILL = 8.0  # visible pill top to strip band bottom
VIDEO_TO_STRIP = 12.0  # video row hit bottom to strip band top (>= 8 dp rule)
SEEK_MIN = 120.0     # narrowest seek hit before labels reflow
SCRIM_TAIL = 16.0    # scrim continues this far below the lowest top element
SCRIM_ALPHA = 0.35   # v2 full-width top scrim carried (v3 silent)
METADATA_SCRIM_ALPHA = 0.60  # C2: local black field behind metadata; >= 4.5:1 on white
METADATA_SCRIM_PAD_X = 8.0
METADATA_SCRIM_PAD_Y = 4.0
SLAB_FILL = (0x34, 0x48, 0xE0)  # v3 viewer slab, lapis brand-fill (dark state), solid field
SLAB_R = 24.0        # v3 slab radius
ON_BRAND = (0xFF, 0xFF, 0xFF)
PILL_FILL = (0x14, 0x15, 0x2A)  # top back/group pills: v3 mist (dark), Atlas choice
PILL_ALPHA = 0.80
INK = (0xF2, 0xF3, 0xF8)        # v3 ink (dark)
SEEK_PLAYED = (0x8C, 0x9B, 0xFF)  # played-seek line colour (brand-text, dark); unchanged 6.42:1 treatment
SEEK_BLACK = (0, 0, 0)
SEEK_LIGHT = (0xEC, 0xED, 0xF0)
SEEK_PAINT = {"played": (SEEK_PLAYED, 1), "unplayed": (SEEK_LIGHT, 0.6), "thumb": (SEEK_LIGHT, 1)}
FADE_MS = 200        # v3 motion "Lift", 200 ms
TEXT_EM = 0.58       # conservative mean advance per character (Funnel Sans), in em; estimate
DATE_SP, DATE_LH = 15.0, 22.0   # v3 body
PLACE_SP, PLACE_LH = 14.0, 20.0  # v3 secondary
TIME_SP, TIME_LH = 14.0, 20.0
ELAPSED = {"0:04": "0:01", "1:23:45": "0:33:30"}  # label at the 40% seek position
TILE_H_COMPACT = 40.0   # level-2 reflow: filmstrip peek (band 48 dp), same 44 dp tile width
FEATURE_MIN_VISIBLE = 0.60  # a scene feature is discernible when >= 60% of its box is not under chrome
FEATURES_REQUIRED = 4       # media proof passes with the subject + at least 3 of the other 5 features discernible
OCCLUDER_MIN_ALPHA = 0.60   # chrome drawn at >= 60% opacity counts as covering; the 35% top scrim does not
MAX_LEVEL = 2           # adaptive reflow ladder: 0 standard, 1 action rail, 2 rail + collapsed filmstrip
GRID = 1.0              # dp sampling step of the visibility measurement

SAMPLE = {
    "date": "20 November 2026 at 14:32",   # v3: no middle-dot meta strings
    "place_short": "Utrecht",
    "place_long": "Sint-Michielsgestel, Noord-Brabant",
}

TOP_ACTIONS = ["find-person", "find-similar", "details"]  # conditional; parity features, Atlas placement
MIN_STRIP_TILES = 3   # a filmstrip with fewer visible tiles is hidden rather than shown as a stub
CENTRE_ZONE_FRAC = 0.10  # image-centre keep-out: the middle 20% x 20% of the window (transport must stay clear)
ACTION_LABELS = {"share": "Share", "edit": "Edit", "save-frame": "Save frame", "add-to-album": "Add to album",
                 "delete": "Delete", "more": "More"}
# Real viewer supported contexts: GalleryViewer.kt offers SHARE, EDIT (eligible photos), DELETE, FAVOURITE and ADD_TO_ALBUM
# (when an album port exists) to mediaActionSet(MediaActionPlace.VIEWER, PHOTO | VIDEO); SAVE_FRAME exists for video.
# Order is MediaActionSet.kt's viewer order: Share, Edit (photo) / Save frame (video), Add to album, Delete; the rest go to More.
MORE_ACTIONS = {"photo": ["Favourite", "Find similar", "Details"], "video": ["Favourite", "Find similar", "Details"]}


def bottom_actions(video):
    """Visible quick actions in MediaActionSet order, then the always-present More."""
    return ["share", "save-frame" if video else "edit", "add-to-album", "delete", "more"]


def centre_zone(W, H):
    return rect(W * (0.5 - CENTRE_ZONE_FRAC), H * (0.5 - CENTRE_ZONE_FRAC),
                W * (0.5 + CENTRE_ZONE_FRAC), H * (0.5 + CENTRE_ZONE_FRAC))


def r2(v):
    return round(v + 0.0, 2)


def rect(l, t, r, b):
    return {"left": r2(l), "top": r2(t), "right": r2(r), "bottom": r2(b),
            "width": r2(r - l), "height": r2(b - t)}


def overlap(a, b):
    return a["left"] < b["right"] and b["left"] < a["right"] and a["top"] < b["bottom"] and b["top"] < a["bottom"]


def inter_area(a, b):
    w = min(a["right"], b["right"]) - max(a["left"], b["left"])
    h = min(a["bottom"], b["bottom"]) - max(a["top"], b["top"])
    return max(0.0, w) * max(0.0, h)


def text_w(text, sp, scale):
    return len(text) * TEXT_EM * sp * scale


# ---- Colour maths for the legibility checks ----
def lin(c):
    c = c / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def lum(rgb):
    r, g, b = (lin(x) for x in rgb)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    la, lb = sorted((lum(a), lum(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def over(top, alpha, bottom):
    return tuple(round(alpha * t + (1 - alpha) * u) for t, u in zip(top, bottom))


def hex_colour(rgb):
    return "#%02X%02X%02X" % rgb


def seek_geometry(track, fraction):
    """The opaque backing and outer thumb are also the media proof bounds."""
    left, right = track["left"], track["right"]
    x, y = r2(left + (right - left) * fraction), r2(track["top"] + 2)
    return {"fraction": fraction, "backing": rect(left - 2, y - 4, right + 2, y + 4),
            "played": rect(left, y - 2, x, y + 2) if fraction > 0 else None,
            "unplayed": rect(x, y - 1, right, y + 1) if fraction < 1 else None,
            "thumb": rect(x - 8, y - 8, x + 8, y + 8)}


def seek_svg(out, seek):
    for part in ("backing", "played", "unplayed"):
        box = seek[part]
        if box is None:
            continue
        colour, alpha = SEEK_PAINT.get(part, (SEEK_BLACK, 1))
        out(f'<rect x="{box["left"]}" y="{box["top"]}" width="{box["width"]}" height="{box["height"]}" '
            f'rx="{box["height"] / 2}" fill="{hex_colour(colour)}" opacity="{alpha}"/>')
    thumb = seek["thumb"]
    for radius, (colour, alpha) in ((8, (SEEK_BLACK, 1)), (6, SEEK_PAINT["thumb"])):
        out(f'<circle cx="{r2(thumb["left"] + 8)}" cy="{r2(thumb["top"] + 8)}" r="{radius}" '
            f'fill="{hex_colour(colour)}" opacity="{alpha}"/>')


def glyph_svg(out, h, name=""):
    """Icon fixture: a 22 dp outlined square (the named action is in the legend), or three dots for More."""
    cx, cy = (h["left"] + h["right"]) / 2, (h["top"] + h["bottom"]) / 2
    if name == "more":
        for dx in (-7, 0, 7):
            out(f'<circle cx="{r2(cx + dx)}" cy="{r2(cy)}" r="2.2" fill="#ECEDF0"/>')
        return
    out(f'<rect x="{r2(cx - GLYPH / 2)}" y="{r2(cy - GLYPH / 2)}" width="{GLYPH}" height="{GLYPH}" rx="5" '
        f'fill="none" stroke="#ECEDF0" stroke-width="1.6"/>')


def seek_contrast():
    rows = []
    for part, (colour, alpha) in SEEK_PAINT.items():
        composite = over(colour, alpha, SEEK_BLACK)
        ratio = contrast(composite, SEEK_BLACK)
        assert ratio >= 3, (part, ratio)
        rows.append({"part": part, "fill": hex_colour(colour), "alpha": alpha,
                     "adjacent": hex_colour(SEEK_BLACK), "composite": hex_colour(composite), "ratio": r2(ratio)})
    return rows


def selected_marks(out, ring):
    """Draw C3's 1 dp external black keyline, then the 2 dp white ring (the only selection mark)."""
    # A 1 dp centred stroke on a path offset 0.5 dp from the ring is exactly a
    # 1 dp band outside it (inner stroke edge meets the ring boundary).
    out(f'<rect x="{r2(ring["left"] - KEYLINE / 2)}" y="{r2(ring["top"] - KEYLINE / 2)}" '
        f'width="{r2(ring["width"] + KEYLINE)}" height="{r2(ring["height"] + KEYLINE)}" '
        f'rx="{TILE_R + RING + KEYLINE / 2}" fill="none" stroke="#000" stroke-width="{KEYLINE}"/>')
    out(f'<rect x="{ring["left"] + RING / 2}" y="{ring["top"] + RING / 2}" '
        f'width="{ring["width"] - RING}" height="{ring["height"] - RING}" '
        f'rx="{TILE_R + 1}" fill="none" stroke="#FFF" stroke-width="{RING}"/>')


def fit_text(text, sp, scale, width):
    """Truncate with an ellipsis until the 0.58 em estimate fits `width` dp."""
    if text_w(text, sp, scale) <= width:
        return text
    for n in range(len(text) - 1, 0, -1):
        cand = text[:n].rstrip() + "…"
        if text_w(cand, sp, scale) <= width:
            return cand
    return "…"


THUMB_FILLS = ("#FFFFFF", "#000000")  # C3: synthetic white / black thumbnail extremes


def thumb_fill(index, current, tone):
    """White/black alternating neighbours; the selected tile follows the photo tone."""
    if current:
        return THUMB_FILLS[0] if tone == "bright" else THUMB_FILLS[1]
    return THUMB_FILLS[index % 2]


def metadata_svg(out, element):
    """Draw the actual sample metadata, never a placeholder rectangle."""
    m = element["box"]
    pad_x, pad_y = METADATA_SCRIM_PAD_X, METADATA_SCRIM_PAD_Y
    out(f'<rect x="{r2(m["left"] - pad_x)}" y="{r2(m["top"] - pad_y)}" '
        f'width="{r2(m["width"] + 2 * pad_x)}" height="{r2(m["height"] + 2 * pad_y)}" '
        f'rx="6" fill="#000" opacity="{METADATA_SCRIM_ALPHA}"/>')
    cx = (m["left"] + m["right"]) / 2
    f = element.get("font", 1.0)
    dsp, psp = DATE_SP * f, PLACE_SP * f
    avail = m["width"]
    if "2-lines" in element["mode"]:
        out(f'<text x="{r2(cx)}" y="{r2(m["top"] + dsp)}" text-anchor="middle" '
            f'fill="{hex_colour(INK)}" font-size="{r2(dsp)}">{html.escape(fit_text(SAMPLE["date"], DATE_SP, f, avail))}</text>')
        out(f'<text x="{r2(cx)}" y="{r2(m["top"] + DATE_LH * f + psp)}" text-anchor="middle" '
            f'fill="{hex_colour(INK)}" font-size="{r2(psp)}">{html.escape(fit_text(element["display_place"], PLACE_SP, f, avail))}</text>')
    else:
        place = element["display_place"]
        text = SAMPLE["date"] + ((" in " + place) if place else "")
        if text_w(text, DATE_SP, f) > avail:
            text = SAMPLE["date"] + (" in …" if place else "")
        text = fit_text(text, DATE_SP, f, avail)
        out(f'<text x="{r2(cx)}" y="{r2(m["top"] + dsp)}" text-anchor="middle" '
            f'fill="{hex_colour(INK)}" font-size="{r2(dsp)}">{html.escape(text)}</text>')


def video_label_svg(out, element):
    """Actual elapsed/duration text at TIME_SP x font on a 60% local scrim, centred in its box."""
    b, f = element["box"], element.get("font", 1.0)
    out(f'<rect x="{r2(b["left"] - 4)}" y="{r2(b["top"])}" width="{r2(b["width"] + 8)}" height="{r2(b["height"])}" '
        f'rx="4" fill="#000" opacity="{METADATA_SCRIM_ALPHA}"/>')
    out(f'<text x="{r2((b["left"] + b["right"]) / 2)}" y="{r2((b["top"] + b["bottom"]) / 2 + TIME_SP * f * 0.35)}" '
        f'text-anchor="middle" fill="{hex_colour(INK)}" font-size="{r2(TIME_SP * f)}">{html.escape(element["text"])}</text>')


# Scene features: bounding boxes derived from the very numbers the scene is drawn with, so the
# visibility measurement and the picture cannot drift apart. (x0, y0, x1, y1) as fractions of W, H.
SCENE_FEATURES = {
    "ridge-west": (.10, .40, .26, .54),
    "ridge-east": (.56, .44, .72, .54),
    "lighthouse": (.455, .24, .505, .62),   # tower + red cap; the scene's subject
    "sailboat-west": (.22, .52, .29, .68),
    "sailboat-east": (.68, .52, .75, .68),
}
SUBJECT = "lighthouse"


def scene_features(W, H):
    """Feature name -> rect (dp) for a W x H synthetic scene; the sun is round, so it uses its disc box."""
    feats = {k: rect(W * a, H * b, W * c, H * d) for k, (a, b, c, d) in SCENE_FEATURES.items()}
    r = min(W, H) * .07
    feats["sun"] = rect(W * .78 - r, H * .22 - r, W * .78 + r, H * .22 + r)
    return dict(sorted(feats.items()))


def synthetic_media_svg(out, W, H, video=False, tone="bright"):
    """A deterministic, fully synthetic landscape; its features are listed in SCENE_FEATURES."""
    sky = "#F5F7FF" if tone == "bright" else "#101A33"
    ridge = "#6D86B5" if tone == "bright" else "#26375C"
    water = "#8CC8E8" if tone == "bright" else "#122943"
    out(f'<rect width="{W}" height="{H}" fill="{sky}"/>')
    out(f'<path d="M0 {r2(H*.54)} L{r2(W*.18)} {r2(H*.28)} L{r2(W*.34)} {r2(H*.52)} '
        f'L{r2(W*.56)} {r2(H*.20)} L{r2(W*.78)} {r2(H*.50)} L{W} {r2(H*.31)} V{H} H0 Z" fill="{ridge}"/>')
    out(f'<rect y="{r2(H*.58)}" width="{W}" height="{r2(H*.42)}" fill="{water}"/>')
    out(f'<circle cx="{r2(W*.78)}" cy="{r2(H*.22)}" r="{r2(min(W,H)*.07)}" fill="#FFD35A"/>')
    # Lighthouse + two sailboats.
    out(f'<rect x="{r2(W*.47)}" y="{r2(H*.30)}" width="{r2(W*.035)}" height="{r2(H*.32)}" fill="#F6F0E8"/>')
    out(f'<path d="M{r2(W*.455)} {r2(H*.31)} L{r2(W*.505)} {r2(H*.31)} L{r2(W*.48)} {r2(H*.24)} Z" fill="#C43A47"/>')
    for xf in (.22, .68):
        out(f'<path d="M{r2(W*xf)} {r2(H*.68)} l0 {r2(-H*.16)} l{r2(W*.07)} {r2(H*.16)} Z" fill="#FFF" opacity=".92"/>')
    if video:
        out(f'<rect x="{r2(W*.02)}" y="{r2(H*.48)}" width="{r2(W*.22)}" height="18" rx="9" fill="#000" opacity=".65"/>')
        out(f'<text x="{r2(W*.13)}" y="{r2(H*.48 + 12)}" text-anchor="middle" font-size="{min(10, int(W*.022))}" fill="#FFF">SYNTHETIC VIDEO</text>')


# ---- Viewports ----
def load_baseline():
    return json.loads((HERE / "measured-baseline.json").read_text())


def envelope_of(safe, gestures, mandatory, mode):
    """Interactive-safe envelope (dp L/T/R/B): safeDrawing grown to clear every system-owned gesture region.

    Under gesture navigation the target keeps ALL primary controls and drags (back, top actions, play, seek,
    filmstrip, action slab) outside the side back-gesture zones and all four mandatory-gesture edges instead of
    asking the system to exclude them: an exclusion request is best-effort (the system may cap or ignore it),
    so nothing here relies on one. Three-button mode has no gesture zones; the envelope is safeDrawing.
    """
    if mode != "2" or not gestures:
        return list(safe)
    m = mandatory or [0, 0, 0, 0]
    return [r2(max(safe[0], gestures[0], m[0])), r2(max(safe[1], m[1])),
            r2(max(safe[2], gestures[2], m[2])), r2(max(safe[3], m[3]))]


def viewport_from_frame(name, frame, source, kind):
    win = frame["window_px"]
    ppd = frame["pixels_per_dp"]
    safe = frame["insets_dp"]["compose_safeDrawing"]
    cut = [rect(c["left"] / ppd, c["top"] / ppd, c["right"] / ppd, c["bottom"] / ppd)
           for c in frame.get("cutout_rectangles_px") or []]
    ins = frame["insets_dp"]
    vp = {
        "name": name, "kind": kind, "source": source,
        "W": r2(win["width"] / ppd), "H": r2(win["height"] / ppd),
        "safe": safe, "cutouts": cut,
        "status": ins.get("compose_statusBars"), "nav": ins.get("compose_navigationBars"),
        "gestures": ins.get("android_systemGestures"),
        "mandatory": ins.get("android_mandatorySystemGestures"),
        "navigation_mode": frame.get("navigation_mode"), "rotation": frame.get("rotation"),
    }
    vp["envelope"] = envelope_of(vp["safe"], vp["gestures"], vp["mandatory"], vp["navigation_mode"])
    return vp


def load_gesture_input():
    return json.loads((HERE / "gesture-833-input.json").read_text())


def viewport_from_gesture_frame(name, frame, source, kind="measured"):
    """MEASURED #833 frame (px, 2.8125 px/dp) -> viewport in dp. px -> dp is COMPUTED."""
    ppd = frame["pixels_per_dp"]
    ins = frame["android_insets_px"]

    def dp(v):
        return [r2(x / ppd) for x in v]
    cut = [rect(c[0] / ppd, c[1] / ppd, c[2] / ppd, c[3] / ppd) for c in frame["cutout_rects_px"]]
    vp = {"name": name, "kind": kind, "source": source,
          "W": r2(frame["window_px"][0] / ppd), "H": r2(frame["window_px"][1] / ppd),
          "safe": dp(frame["compose_safeDrawing_px"]), "cutouts": cut,
          "status": dp(ins["statusBars"]), "nav": dp(ins["navigationBars"]),
          "gestures": dp(ins["systemGestures"]), "mandatory": dp(ins["mandatorySystemGestures"]),
          "navigation_mode": frame["navigation_mode"], "rotation": frame["rotation"]}
    vp["envelope"] = envelope_of(vp["safe"], vp["gestures"], vp["mandatory"], vp["navigation_mode"])
    return vp


def viewports(base):
    fr = base["frames"]
    vps = []
    vps.append(viewport_from_frame("portrait-3button", fr["photo/bright/dark/portrait/shown"],
                                   "MEASURED photo/bright/dark/portrait/shown", "measured"))
    vps.append(viewport_from_frame("landscape-3button", fr["photo/bright/dark/landscape/shown"],
                                   "MEASURED photo/bright/dark/landscape/shown", "measured"))
    gin = {f["key"]: f for f in load_gesture_input()["frames"]}
    gp = viewport_from_gesture_frame("portrait-gesture", gin["photo/portrait/shown"],
                                     "MEASURED #833 photo/portrait/shown (run 44869342120)")
    gl = viewport_from_gesture_frame("landscape-gesture", gin["photo/landscape/shown"],
                                     "MEASURED #833 photo/landscape/shown, rotation 1 (run 44869342120)")
    vps += [gp, gl]
    # Narrow rotated landscape: a COMPUTED stress case (no device measured it).
    # Same measured insets as the 832x384 frame on a 640 x 360 dp window, the
    # smallest common phone landscape, so the target proves it still fits.
    l3 = vps[1]
    narrow_cut = [rect(0, 180 - 20.44, 44.44, 180 + 20.44)]
    vps.append({**l3, "name": "landscape-narrow-computed", "kind": "computed",
                "source": "COMPUTED: landscape-3button insets on 640x360 dp", "W": 640.0, "H": 360.0,
                "cutouts": narrow_cut})
    vps.append({**gl, "name": "landscape-narrow-gesture-computed", "kind": "computed",
                "source": "COMPUTED: landscape-gesture (#833 rotation 1) insets on 640x360 dp", "W": 640.0, "H": 360.0,
                "cutouts": narrow_cut})
    return vps


# ---- Target layout ----
def layout(vp, *, font=1.0, top_n=3, place="place_short", video=False, duration="0:04",
           chrome=True, date=True, level=0, fraction=0.4):
    """One layout. `level` is the adaptive reflow rung (see plan()): 0 standard; 1 moves the four actions
    from the bottom slab to a right-edge rail; 2 also collapses the filmstrip to a 48 dp peek band."""
    W, H = vp["W"], vp["H"]
    sl, st, sr, sb = vp["envelope"]   # interactive-safe: safeDrawing grown to clear system-owned gesture zones
    els = {}
    notes = []
    if not chrome:
        return {"elements": {}, "notes": ["Chrome hidden: media only; status and navigation bars hidden with it."],
                "free_media_band": None, "level": 0}
    # Top row
    # visible pill top = st + 8, so the 48 dp hit starts at st + 4
    back_hit = rect(sl + EDGE - PAD, st + 4, sl + EDGE - PAD + HIT, st + 4 + HIT)
    els["back"] = {"hit": back_hit, "visible": rect(back_hit["left"] + PAD, back_hit["top"] + PAD,
                                                    back_hit["right"] - PAD, back_hit["bottom"] - PAD)}
    group_right = W - sr - EDGE + PAD
    group_left = group_right - HIT * top_n
    actions = TOP_ACTIONS[-top_n:]
    for i, name in enumerate(actions):
        h = rect(group_left + i * HIT, st + 4, group_left + (i + 1) * HIT, st + 4 + HIT)
        els["top-" + name] = {"hit": h}
    els["top-group"] = {"visible": rect(group_left + PAD, st + 8, group_right - PAD, st + 8 + TOP_PILL)}
    row_bottom = st + 4 + HIT
    # Metadata
    lowest_top = row_bottom
    if date:
        slot_half = min(W / 2 - (back_hit["right"] + 8), (group_left - 8) - W / 2)
        slot_w = max(0.0, 2 * slot_half)
        one_line = SAMPLE["date"] + ((" in " + SAMPLE[place]) if place else "")
        w1 = text_w(one_line, DATE_SP, font)
        h1 = DATE_LH * font
        wd = text_w(SAMPLE["date"], DATE_SP, font)
        wp = text_w(SAMPLE[place], PLACE_SP, font) if place else 0.0
        h2 = (DATE_LH + (PLACE_LH if place else 0)) * font
        if w1 <= slot_w and h1 <= HIT:
            mode, mw, mh, top = "inline-1-line", w1, h1, st + 4 + (HIT - h1) / 2
        elif place and wd <= slot_w and wp <= slot_w and h2 <= HIT:
            mode, mw, mh, top = "inline-2-lines", max(wd, wp), h2, st + 4 + (HIT - h2) / 2
        elif W > H and h1 <= HIT:
            # Landscape is height-starved and width-rich: never add a second row;
            # keep one centred line and ellipsize the place first (fallback F2).
            mode, mw, mh, top = "inline-1-line-ellipsized", min(w1, slot_w), h1, st + 4 + (HIT - h1) / 2
            if w1 > slot_w:
                notes.append(f"landscape metadata ellipsized inline at {r2(slot_w)} dp (estimate {r2(w1)} dp)")
        else:
            full_w = W - sl - sr - 2 * EDGE
            if w1 <= full_w:
                mode, mw, mh = "below-row-1-line", w1, h1
            else:
                mode, mw, mh = "below-row-2-lines", min(full_w, max(wd, wp)), h2
            top = row_bottom + 4
            slot_w = full_w
            if max(wd, wp) > full_w:
                notes.append(f"metadata ellipsized at {r2(full_w)} dp (estimate {r2(max(wd, wp))} dp)")
        mw = min(mw, slot_w)
        cx = W / 2 if mode.startswith("inline") else (sl + W - sr) / 2
        els["metadata"] = {"box": rect(cx - mw / 2, top, cx + mw / 2, top + mh), "mode": mode,
                           "slot_width": r2(slot_w), "display_place": SAMPLE[place] if place else "", "font": font}
        lowest_top = max(lowest_top, top + mh)
    els["scrim"] = {"box": rect(0, 0, W, lowest_top + SCRIM_TAIL), "alpha": SCRIM_ALPHA}
    # Actions: MediaActionSet order for the viewer (Share, Edit or Save frame, Add to album, Delete) + always-present More
    bact = bottom_actions(video)
    n_act = len(bact)
    pill_w = n_act * HIT + (n_act - 1) * ACTION_GAP + 2 * PAD
    pill_h = HIT + 2 * PAD
    landscape = W > H
    tile_h = TILE_H if level < 2 else TILE_H_COMPACT
    strip_band = 4.0 + tile_h + 4.0

    def action_hits(x0, y0, step_x, step_y):
        for i, name in enumerate(bact):
            x, y = x0 + i * step_x, y0 + i * step_y
            els["action-" + name] = {"hit": rect(x, y, x + HIT, y + HIT)}

    def make_strip(band, right_limit):
        cyb = band["bottom"] - 4.0 - tile_h / 2
        pitch = TILE_W + TILE_GAP
        cw, ch = TILE_W * CENTRE_SCALE, tile_h * CENTRE_SCALE
        ccx = (sl + right_limit) / 2
        tiles = [{"visible": rect(ccx - cw / 2, cyb - ch / 2, ccx + cw / 2, cyb + ch / 2), "current": True,
                  "ring": rect(ccx - cw / 2 - RING, cyb - ch / 2 - RING, ccx + cw / 2 + RING, cyb + ch / 2 + RING)}]
        # neighbour tiles at TILE_GAP until the band edge; each hit cell (visible + gap/2 per side) stays inside the band
        x_r = ccx + cw / 2 + TILE_GAP
        x_l = ccx - cw / 2 - TILE_GAP
        while x_r + TILE_W + TILE_GAP / 2 <= band["right"]:
            tiles.append({"visible": rect(x_r, cyb - tile_h / 2, x_r + TILE_W, cyb + tile_h / 2)})
            x_r += pitch
        while x_l - TILE_W - TILE_GAP / 2 >= band["left"]:
            tiles.append({"visible": rect(x_l - TILE_W, cyb - tile_h / 2, x_l, cyb + tile_h / 2)})
            x_l -= pitch
        # Hit cells: contiguous, non-overlapping, one per tile; centre cell = its visible width + gaps
        for t in tiles:
            v = t["visible"]
            t["hit"] = rect(v["left"] - TILE_GAP / 2, band["top"], v["right"] + TILE_GAP / 2, band["bottom"])
        return {"band": band, "tiles": tiles, "visible_tiles": len(tiles)}

    def make_video(row_bottom, right_limit):
        row = rect(sl, row_bottom - HIT, right_limit, row_bottom)
        play = rect(sl + EDGE - PAD, row["top"], sl + EDGE - PAD + HIT, row["bottom"])
        ew = text_w(duration, TIME_SP, font)  # elapsed label sized for the longest value
        dw = ew
        el = rect(play["right"] + 4, row["top"] + (HIT - TIME_LH * font) / 2,
                  play["right"] + 4 + ew, row["top"] + (HIT + TIME_LH * font) / 2)
        du = rect(right_limit - EDGE - dw, el["top"], right_limit - EDGE, el["bottom"])
        seek = rect(el["right"] + 8, row["top"], du["left"] - 8, row["bottom"])
        mode = "labels-inline"
        if seek["width"] < SEEK_MIN or TIME_LH * font > HIT:
            mode = "labels-above"
            lab_h = TIME_LH * font
            row = rect(sl, row["top"] - lab_h - 4, right_limit, row["bottom"])
            el = rect(sl + EDGE, row["top"], sl + EDGE + ew, row["top"] + lab_h)
            du = rect(right_limit - EDGE - dw, row["top"], right_limit - EDGE, row["top"] + lab_h)
            play = rect(play["left"], row["bottom"] - HIT, play["right"], row["bottom"])
            seek = rect(play["right"] + 8, row["bottom"] - HIT, right_limit - EDGE + PAD, row["bottom"])
            notes.append(f"video time labels move above the seek bar (font {font}, {duration})")
        els["video-row"] = {"box": row, "mode": mode}
        els["video-play"] = {"hit": play, "visible": rect(play["left"] + PAD, play["top"] + PAD,
                                                          play["right"] - PAD, play["bottom"] - PAD)}
        els["video-seek"] = {"hit": seek,
                             # 8 dp track inset: the 16 dp thumb stays inside the hit at 0% and 100%
                             "track": rect(seek["left"] + 8, (seek["top"] + seek["bottom"]) / 2 - 2,
                                           seek["right"] - 8, (seek["top"] + seek["bottom"]) / 2 + 2),
                             "thumb_at_start": rect(seek["left"], (seek["top"] + seek["bottom"]) / 2 - 8,
                                                    seek["left"] + 16, (seek["top"] + seek["bottom"]) / 2 + 8),
                             "thumb_at_end": rect(seek["right"] - 16, (seek["top"] + seek["bottom"]) / 2 - 8,
                                                  seek["right"], (seek["top"] + seek["bottom"]) / 2 + 8)}
        control = els["video-seek"]
        control.update(seek_geometry(control["track"], fraction))
        if fraction in (0, 1):
            assert control["thumb"] == control["thumb_at_start" if fraction == 0 else "thumb_at_end"]
        elapsed = {0: "0:00:00" if duration.count(":") == 2 else "0:00",
                   0.4: ELAPSED[duration], 1: duration}[fraction]
        els["video-elapsed"] = {"box": el, "text": elapsed, "font": font}
        els["video-duration"] = {"box": du, "text": duration, "font": font}
        return row

    if landscape:
        # Landscape: transport (video) or filmstrip (photo) and the action slab share ONE bottom band, side by side.
        pill_bottom = H - sb - EDGE
        pill = rect(W - sr - EDGE - pill_w, pill_bottom - pill_h, W - sr - EDGE, pill_bottom)
        els["action-pill"] = {"visible": pill}
        action_hits(pill["left"] + PAD, pill["top"] + PAD, HIT + ACTION_GAP, 0)
        right_limit = pill["left"] - 8
        centre = centre_zone(W, H)
        bottoms = [pill["top"]]
        band_bottom = pill_bottom
        if video:
            row = make_video(pill_bottom - PAD, right_limit)
            bottoms.append(row["top"])
            band_bottom = row["top"] - VIDEO_TO_STRIP
        band = rect(sl, band_bottom - strip_band, right_limit, band_bottom)
        strip = make_strip(band, right_limit)
        why = None
        if level >= 1:
            why = "reflow level 1"
        elif strip["visible_tiles"] < MIN_STRIP_TILES:
            why = f"only {strip['visible_tiles']} tiles fit beside the slab"
        elif band["top"] < centre["bottom"]:
            why = f"strip band would reach the image-centre zone (top {r2(band['top'])} < {r2(centre['bottom'])} dp)"
        elif band["top"] < els["scrim"]["box"]["bottom"] + 8:
            why = "no clear band under the top chrome"
        if why:
            notes.append(f"filmstrip hidden: {why}; slab and {'transport' if video else 'nothing else'} stay in the bottom band")
            level = 1
        else:
            els["filmstrip"] = strip
            bottoms.append(band["top"])
            if video:
                els["video-gap-to-strip"] = r2(els["video-row"]["box"]["top"] - band["bottom"])
        bottom_top = min(bottoms)
        layout_mode = "side-by-side" + (", strip visible" if "filmstrip" in els else ", strip hidden")
        notes.append(f"landscape: {layout_mode} in one bottom band (slab {fmt_r(pill)})")
    else:
        layout_mode = "stacked"
        if level == 0:
            cx = (sl + W - sr) / 2
            pill = rect(cx - pill_w / 2, H - sb - EDGE - pill_h, cx + pill_w / 2, H - sb - EDGE)
            els["action-pill"] = {"visible": pill}
            action_hits(pill["left"] + PAD, pill["top"] + PAD, HIT + ACTION_GAP, 0)
            strip_bottom = pill["top"] - STRIP_TO_PILL
            right_limit = W - sr
        else:
            rail_h = n_act * HIT + (n_act - 1) * ACTION_GAP + 2 * PAD
            rail = rect(W - sr - EDGE - pill_h, H - sb - EDGE - rail_h, W - sr - EDGE, H - sb - EDGE)
            els["action-pill"] = {"visible": rail, "orientation": "rail"}
            action_hits(rail["left"] + PAD, rail["top"] + PAD, 0, HIT + ACTION_GAP)
            right_limit = rail["left"] - 8
            strip_bottom = H - sb - EDGE
            notes.append(f"level {level}: actions move to a right-edge rail (hits x {r2(rail['left'] + PAD)}-"
                         f"{r2(rail['left'] + PAD + HIT)} dp)")
        band = rect(sl, strip_bottom - strip_band, right_limit, strip_bottom)
        if level >= 2:
            notes.append(f"level 2: filmstrip collapses to a {r2(strip_band)} dp peek band, tiles {TILE_W:g}x{tile_h:g} dp")
        els["filmstrip"] = make_strip(band, right_limit)
        bottom_top = band["top"]
        if video:
            row = make_video(band["top"] - VIDEO_TO_STRIP, right_limit)
            els["video-gap-to-strip"] = r2(band["top"] - row["bottom"])
            bottom_top = row["top"]
    free = bottom_top - els["scrim"]["box"]["bottom"]
    media_proof = media_proof_for(vp, els, free)
    return {"elements": els, "notes": notes, "free_media_band": r2(free), "level": level, "layout_mode": layout_mode,
            "actions": bact,
            "top_chrome_bottom": r2(lowest_top), "bottom_chrome_top": r2(bottom_top),
            "primary_media_proof": media_proof}


def occluders(els):
    """Rects of chrome that visibly covers media (>= OCCLUDER_MIN_ALPHA). The 35% top scrim dims, it does not cover."""
    rs = []
    for name in ("back", "top-group", "action-pill"):
        v = els.get(name, {}).get("visible")
        if v:
            rs.append(v)   # pills are 80% / solid fills
    m = els.get("metadata")
    if m:
        b = m["box"]   # 60% local scrim padded 8 x 4
        rs.append(rect(b["left"] - METADATA_SCRIM_PAD_X, b["top"] - METADATA_SCRIM_PAD_Y,
                       b["right"] + METADATA_SCRIM_PAD_X, b["bottom"] + METADATA_SCRIM_PAD_Y))
    fs = els.get("filmstrip")
    if fs:
        for t in fs["tiles"]:
            rs.append(t.get("ring") or t["visible"])
    if "video-play" in els:
        rs.append(els["video-play"]["visible"])
        seek = els["video-seek"]
        rs.extend((seek["backing"], seek["thumb"]))
        for k in ("video-elapsed", "video-duration"):
            b = els[k]["box"]
            rs.append(rect(b["left"] - 4, b["top"], b["right"] + 4, b["bottom"]))   # 60% local label scrim
    return rs


def feature_visibility(W, H, rects, step=GRID):
    """Feature -> fraction of its box NOT under any covering rect, sampled on a `step` dp grid (cell centres)."""
    out = {}
    for name, f in scene_features(W, H).items():
        total = covered = 0
        y = f["top"] + step / 2
        while y < f["bottom"]:
            x = f["left"] + step / 2
            while x < f["right"]:
                total += 1
                if any(r["left"] <= x < r["right"] and r["top"] <= y < r["bottom"] for r in rects):
                    covered += 1
                x += step
            y += step
        out[name] = (1 - covered / total) if total else 0.0   # unrounded: verdicts use this, displays round it
    return out


def media_proof_for(vp, els, free):
    W, H = vp["W"], vp["H"]
    sl, st, sr, sb = vp["envelope"]
    raw = feature_visibility(W, H, occluders(els))
    ok = {k: v >= FEATURE_MIN_VISIBLE for k, v in raw.items()}
    vis = {k: r2(v) for k, v in raw.items()}   # display only
    n = sum(ok.values())
    return {"unobstructed_width": r2(W - sl - sr), "unobstructed_height": r2(free),
            "unobstructed_area": r2(max(0, W - sl - sr) * max(0, free)),
            "feature_visibility": vis, "discernible_features": n, "feature_count": len(vis),
            "threshold": FEATURE_MIN_VISIBLE, "required": FEATURES_REQUIRED, "subject_visible": ok[SUBJECT],
            "pass": ok[SUBJECT] and n >= FEATURES_REQUIRED, "chrome": "shown"}


def plan(vp, **kw):
    """Adaptive layout: the first reflow rung whose media proof passes (subject + FEATURES_REQUIRED features).

    If no rung passes, the rung with the most discernible features is returned with pass=False, so the failure
    stays visible in every table; no outcome is forced to PASS. Hidden chrome has no rungs.
    """
    if not kw.get("chrome", True):
        return layout(vp, **kw)
    tried, best = [], None
    for level in range(2 if vp["W"] > vp["H"] else MAX_LEVEL + 1):   # landscape: side-by-side band, strip shown or hidden
        lay = layout(vp, level=level, **kw)
        mp = lay["primary_media_proof"]
        tried.append({"level": level, "features": mp["discernible_features"], "subject": mp["subject_visible"],
                      "min_visible": min(mp["feature_visibility"].values()), "pass": mp["pass"]})
        key = (mp["pass"], mp["subject_visible"], mp["discernible_features"])
        if best is None or key > best[0]:
            best = (key, lay)
        if mp["pass"]:
            break
    lay = best[1]
    lay["ladder"] = tried
    return lay


def hits(lay):
    out = []
    for name, el in lay["elements"].items():
        if isinstance(el, dict) and "hit" in el:
            out.append((name, el["hit"]))
    fs = lay["elements"].get("filmstrip")
    if fs:
        for i, t in enumerate(fs["tiles"]):
            out.append((f"tile-{i}", t["hit"]))
    return out


def system_zones(vp):
    """Every system-owned region (dp) a control must stay out of: side back zones, all four mandatory edges."""
    W, H = vp["W"], vp["H"]
    z = {}
    g, m = vp.get("gestures"), vp.get("mandatory")
    if vp.get("navigation_mode") == "2" and g:
        z["back-gesture-left"] = rect(0, 0, g[0], H)
        z["back-gesture-right"] = rect(W - g[2], 0, W, H)
    if m:
        if m[0] > 0:
            z["mandatory-left"] = rect(0, 0, m[0], H)
        if m[1] > 0:
            z["mandatory-top"] = rect(0, 0, W, m[1])
        if m[2] > 0:
            z["mandatory-right"] = rect(W - m[2], 0, W, H)
        if m[3] > 0:
            z["mandatory-bottom"] = rect(0, H - m[3], W, H)
    return z


def checks(vp, lay):
    W, H = vp["W"], vp["H"]
    sl, st, sr, sb = vp["safe"]
    safe = rect(sl, st, W - sr, H - sb)
    env = vp["envelope"]
    envr = rect(env[0], env[1], W - env[2], H - env[3])
    hs = hits(lay)
    assert all(min(h["width"], h["height"]) >= HIT for _, h in hs), hs
    res = {"collisions": [], "outside_safe": [], "outside_envelope": [], "in_cutout": [], "under_44": [],
           "gesture_side_overlap": [], "in_mandatory_zone": [], "in_system_zone": []}
    for i in range(len(hs)):
        for j in range(i + 1, len(hs)):
            if overlap(hs[i][1], hs[j][1]):
                res["collisions"].append(f"{hs[i][0]} x {hs[j][0]}")
    zones = system_zones(vp)
    for name, h in hs:
        if h["left"] < safe["left"] - 0.01 or h["top"] < safe["top"] - 0.01 or \
                h["right"] > safe["right"] + 0.01 or h["bottom"] > safe["bottom"] + 0.01:
            res["outside_safe"].append(name)
        if h["left"] < envr["left"] - 0.01 or h["top"] < envr["top"] - 0.01 or \
                h["right"] > envr["right"] + 0.01 or h["bottom"] > envr["bottom"] + 0.01:
            res["outside_envelope"].append(name)
        for c in vp["cutouts"]:
            if overlap(h, c):
                res["in_cutout"].append(name)
        if h["width"] < 44 or h["height"] < 44:
            res["under_44"].append(f"{name} {h['width']}x{h['height']}")
        for zname, z in zones.items():
            a = inter_area(h, z)
            if a > 0.01:
                res["in_system_zone"].append(f"{name} x {zname} {r2(a)} dp2")
                (res["gesture_side_overlap"] if zname.startswith("back-gesture") else res["in_mandatory_zone"]).append(
                    f"{name} {r2(a)} dp2" if zname.startswith("back-gesture") else name)
    # tiles under 44 are summarised, not listed one by one
    tiles_small = [x for x in res["under_44"] if x.startswith("tile-")]
    res["under_44"] = [x for x in res["under_44"] if not x.startswith("tile-")]
    if tiles_small:
        res["under_44"].append(f"{len(tiles_small)} filmstrip tile cells")
    # Layout-appropriate checks: only what the VISIBLE layout contains is asserted; absent parts are reported as such.
    els_ = lay["elements"]
    video_gap = els_.get("video-gap-to-strip")
    res["strip_visible"] = "filmstrip" in els_
    res["video_gap_ok"] = None if video_gap is None else video_gap >= 8       # only when strip and transport are both shown
    centre = centre_zone(W, H)
    res["centre_overlap"] = [n for n, h in hs if inter_area(h, centre) > 0.01]  # no control hit in the image-centre zone
    res["layout_mode"] = lay.get("layout_mode")
    res["band_gap_ok"] = None
    if lay.get("layout_mode", "").startswith("side-by-side"):
        left_edges = [h["right"] for n, h in hs if n.startswith(("video-", "tile-"))]
        slab_left = min(h["left"] for n, h in hs if n.startswith("action-"))
        res["band_gap"] = r2(slab_left - max(left_edges)) if left_edges else None
        res["band_gap_ok"] = True if not left_edges else slab_left - max(left_edges) >= 8
        slab_bottom = els_["action-pill"]["visible"]["bottom"]
        low = [h["bottom"] for n, h in hs if n.startswith(("video-", "tile-"))]
        res["band_one_row"] = (abs(max(low) - slab_bottom) <= PAD + 0.01) if low else True   # lowest left element shares the slab's row
    # seek endpoints: the 16 dp thumb at 0% / 100% must stay inside the seek hit and outside system zones
    seek = lay["elements"].get("video-seek")
    res["seek_endpoints_ok"] = None
    if seek:
        res["seek_endpoints_ok"] = all(
            seek["hit"]["top"] <= seek[k]["top"] and seek[k]["bottom"] <= seek["hit"]["bottom"]
            and seek["hit"]["left"] - 0.01 <= seek[k]["left"] and seek[k]["right"] <= seek["hit"]["right"] + 0.01
            and all(inter_area(seek[k], z) <= 0.01 for z in zones.values())
            for k in ("thumb_at_start", "thumb_at_end", "thumb", "backing"))
    # safe-edge clearance of visible pills
    clear = {}
    for name in ("back", "top-group", "action-pill"):
        v = lay["elements"].get(name, {}).get("visible")
        if v:
            clear[name] = {"left": r2(v["left"] - safe["left"]), "top": r2(v["top"] - safe["top"]),
                           "right": r2(safe["right"] - v["right"]), "bottom": r2(safe["bottom"] - v["bottom"])}
    res["visible_clearance"] = clear
    return res


# ---- SVG ----
def svg_layout(vp, lay, title, subtitle, legend_rows, theme="dark", photo="bright", video=False):
    W, H = vp["W"], vp["H"]
    sl, st, sr, sb = vp["safe"]
    side = 430
    vw, vh = W + side + 24, max(H, 560) + 70
    slab = "#%02X%02X%02X" % SLAB_FILL
    o = []
    a = o.append
    a(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {r2(vw)} {r2(vh)}" '
      f'font-family="Inter, Arial, sans-serif" font-size="8">')
    a(f'<title>{title}</title>')
    a(f'<rect width="{r2(vw)}" height="{r2(vh)}" fill="#FFFFFF"/>')
    a(f'<text x="8" y="16" font-size="12" font-weight="600" fill="#111318">{title}</text>')
    a(f'<text x="8" y="30" font-size="8.5" fill="#4A4F59">{subtitle}</text>')
    a('<g transform="translate(8,44)">')
    # true-scale deterministic media (the viewport group has no scale transform)
    a(f'<rect width="{W}" height="{H}" fill="#000000"/>')
    synthetic_media_svg(a, W, H, video=video, tone=photo)
    els = lay["elements"]
    if "scrim" in els:
        s = els["scrim"]["box"]
        a(f'<rect x="0" y="0" width="{W}" height="{s["bottom"]}" fill="#000" opacity="{SCRIM_ALPHA}"/>')
    # system areas
    if vp.get("status") and vp["status"][1] > 0:
        a(f'<rect x="0" y="0" width="{W}" height="{vp["status"][1]}" fill="#6E7BFF" opacity="0.25"/>')
    nav = vp.get("nav") or [0, 0, 0, 0]
    if nav[3] > 0:
        a(f'<rect x="0" y="{r2(H - nav[3])}" width="{W}" height="{nav[3]}" fill="#6E7BFF" opacity="0.25"/>')
    if nav[2] > 0:
        a(f'<rect x="{r2(W - nav[2])}" y="0" width="{nav[2]}" height="{H}" fill="#6E7BFF" opacity="0.25"/>')
    if nav[0] > 0:
        a(f'<rect x="0" y="0" width="{nav[0]}" height="{H}" fill="#6E7BFF" opacity="0.25"/>')
    for z in system_zones(vp).values():
        a(f'<rect x="{z["left"]}" y="{z["top"]}" width="{z["width"]}" height="{z["height"]}" fill="url(#hatch)" opacity="0.45"/>')
    e = vp["envelope"]
    if e != list(vp["safe"]):
        a(f'<rect x="{e[0]}" y="{e[1]}" width="{r2(W - e[0] - e[2])}" height="{r2(H - e[1] - e[3])}" fill="none" '
          f'stroke="#BF5AF2" stroke-width="1.2"/>')
    for c in vp["cutouts"]:
        a(f'<rect x="{c["left"]}" y="{c["top"]}" width="{c["width"]}" height="{c["height"]}" fill="#FF3B30" opacity="0.55"/>')
    a(f'<rect x="{sl}" y="{st}" width="{r2(W - sl - sr)}" height="{r2(H - st - sb)}" fill="none" '
      f'stroke="#00C2A8" stroke-width="1" stroke-dasharray="4 3"/>')
    pill = "#%02X%02X%02X" % PILL_FILL

    def vis_pill(v, rx=None):
        rr = v["height"] / 2 if rx is None else rx
        a(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" rx="{r2(rr)}" '
          f'fill="{pill}" opacity="{PILL_ALPHA}"/>')

    def hit_rect(h, colour="#FF2D55"):
        a(f'<rect x="{h["left"]}" y="{h["top"]}" width="{h["width"]}" height="{h["height"]}" fill="none" '
          f'stroke="{colour}" stroke-width="0.8" stroke-dasharray="2 1.5"/>')

    def glyph(h, name=""):
        glyph_svg(a, h, name)

    if "back" in els:
        vis_pill(els["back"]["visible"])
        glyph(els["back"]["hit"])
        hit_rect(els["back"]["hit"])
    if "top-group" in els:
        vis_pill(els["top-group"]["visible"])
        for n in TOP_ACTIONS:
            if "top-" + n in els:
                glyph(els["top-" + n]["hit"])
                hit_rect(els["top-" + n]["hit"])
    if "metadata" in els:
        m = els["metadata"]["box"]
        a(f'<rect x="{m["left"]}" y="{m["top"]}" width="{m["width"]}" height="{m["height"]}" fill="#FFFFFF" '
          f'opacity="0.18" stroke="#FFD60A" stroke-width="0.8"/>')
        metadata_svg(a, els["metadata"])
    if "filmstrip" in els:
        fs = els["filmstrip"]
        b = fs["band"]
        a(f'<rect x="{b["left"]}" y="{b["top"]}" width="{b["width"]}" height="{b["height"]}" fill="none" '
          f'stroke="#FF9F0A" stroke-width="0.8" stroke-dasharray="3 2"/>')
        for i, t in enumerate(fs["tiles"]):
            v = t["visible"]
            a(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" rx="{TILE_R}" '
              f'fill="{thumb_fill(i, t.get("current"), photo)}"/>')
            if t.get("current"):
                selected_marks(a, t["ring"])
    if "action-pill" in els:
        v = els["action-pill"]["visible"]
        a(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" rx="{SLAB_R}" fill="{slab}"/>')
        for n in lay["actions"]:
            glyph(els["action-" + n]["hit"], n)
            hit_rect(els["action-" + n]["hit"])
    if "video-row" in els:
        pv = els["video-play"]
        vis_pill(pv["visible"])
        glyph(pv["hit"])
        hit_rect(pv["hit"])
        seek_svg(a, els["video-seek"])
        hit_rect(els["video-seek"]["hit"])
        for k in ("video-elapsed", "video-duration"):
            bx = els[k]["box"]
            a(f'<rect x="{bx["left"]}" y="{bx["top"]}" width="{bx["width"]}" height="{bx["height"]}" fill="none" '
              f'stroke="#FFD60A" stroke-width="0.6"/>')
            video_label_svg(a, els[k])
        if "video-gap-to-strip" in els:   # only a visible strip has a gap to check
            fb, rb_ = els["filmstrip"]["band"], els["video-row"]["box"]
            y0_, y1_ = ((fb["bottom"], rb_["top"]) if W > H else (rb_["bottom"], fb["top"]))
            x = W - sr - 4 if W <= H else rb_["right"] - 6
            a(f'<line x1="{r2(x)}" y1="{r2(y0_)}" x2="{r2(x)}" y2="{r2(y1_)}" stroke="#30D158" stroke-width="1.2"/>')
            a(f'<text x="{r2(x - 3)}" y="{r2((y0_ + y1_) / 2 + 3)}" text-anchor="end" fill="#30D158" font-size="7">'
              f'{r2(y1_ - y0_)} dp ≥ 8</text>')
    a('</g>')
    a('<defs><pattern id="hatch" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">'
      '<line x1="0" y1="0" x2="0" y2="6" stroke="#FF9F0A" stroke-width="2"/></pattern></defs>')
    # legend / dimensions column
    x0 = W + 24
    y = 52
    a(f'<g font-size="8" fill="#111318">')
    key = [("#00C2A8", "safeDrawing (measured)"), ("#6E7BFF", "status / navigation bars (measured)"),
           ("#FF3B30", "display cutout (measured)"), ("#FF2D55", "semantic hit rect (proposed)"),
           ("#FF9F0A", "filmstrip touch band (proposed)"), ("#FFD60A", "text box (proposed, estimate)"),
           ("#BF5AF2", "interactive-safe envelope (computed)"), ("#FF9F0A", "hatch = system gesture zones (measured)")]
    for colour, label in key:
        a(f'<rect x="{x0}" y="{y - 7}" width="9" height="9" fill="{colour}" opacity="0.8"/>'
          f'<text x="{x0 + 14}" y="{y}">{label}</text>')
        y += 13
    y += 6
    for row in legend_rows:
        a(f'<text x="{x0}" y="{y}">{html.escape(row)}</text>')
        y += 11.5
    a('</g></svg>')
    return "\n".join(o) + "\n"


def fmt_r(r):
    return f'{r["left"]:.1f},{r["top"]:.1f} → {r["right"]:.1f},{r["bottom"]:.1f} ({r["width"]:.1f}×{r["height"]:.1f})'


def legend_for(vp, lay, chk):
    els = lay["elements"]
    rows = [f'Viewport {vp["W"]}×{vp["H"]} dp · {vp["source"]}',
            f'safeDrawing L/T/R/B {vp["safe"]} dp · nav mode {vp.get("navigation_mode")}']
    if vp.get("gestures"):
        rows.append(f'systemGestures {vp["gestures"]} · mandatory {vp.get("mandatory")}')
    if vp["envelope"] != list(vp["safe"]):
        rows.append(f'interactive-safe envelope (COMPUTED) {vp["envelope"]}')
    rows.append(f'reflow level {lay.get("level", 0)} (portrait: 0 slab · 1 action rail · 2 rail + peek strip; landscape: 0 strip shown · 1 strip hidden)')
    rows.append("— proposed (dp, window coordinates) —")
    for name in ["back", "top-group", "metadata", "filmstrip", "action-pill", "video-row"]:
        if name not in els:
            continue
        el = els[name]
        box = el.get("visible") or el.get("box") or el.get("band")
        label = name + (f' [{el["mode"]}]' if "mode" in el else "")
        rows.append(f'{label}: {fmt_r(box)}')
    rows.append(f'back hit {fmt_r(els["back"]["hit"])}')
    rows.append("actions (MediaActionSet order): " + ", ".join(ACTION_LABELS[n] for n in lay["actions"]))
    rows.append(f'share hit {fmt_r(els["action-share"]["hit"])}')
    rows.append(f'more hit {fmt_r(els["action-more"]["hit"])}')
    rows.append(f'layout: {lay.get("layout_mode")}')
    if "video-seek" in els:
        rows.append(f'seek hit {fmt_r(els["video-seek"]["hit"])}')
        gap = els.get("video-gap-to-strip")
        rows.append(f'video row ↔ strip gap {gap} dp (rule ≥ 8)' if gap is not None else "strip hidden: no strip gap to check")
    rows.append(f'free media band between chrome: {lay["free_media_band"]} dp')
    mp = lay["primary_media_proof"]
    rows.append(f'scene features discernible: {mp["discernible_features"]}/{mp["feature_count"]} '
                f'(subject {"✓" if mp["subject_visible"] else "✗"}; need {mp["required"]} of {mp["feature_count"]} incl. subject) → {"PASS" if mp["pass"] else "FAIL"}')
    rows.append("— checks —")
    rows.append(f'hit collisions: {len(chk["collisions"]) or "none"}')
    rows.append(f'hits outside safeDrawing: {", ".join(chk["outside_safe"]) or "none"}')
    rows.append(f'hits outside envelope: {", ".join(chk["outside_envelope"]) or "none"}')
    rows.append(f'hits over cutout: {", ".join(chk["in_cutout"]) or "none"}')
    rows.append(f'hits < 44 dp: {"; ".join(chk["under_44"]) or "none"}')
    rows.append(f'hits in any system zone: {len(chk["in_system_zone"]) or "none"}')
    for n, c in chk["visible_clearance"].items():
        rows.append(f'{n} clearance to safe edge L{c["left"]} T{c["top"]} R{c["right"]} B{c["bottom"]}')
    return rows


SCENARIOS = [
    # name, layout kwargs
    ("photo", {}),
    ("photo-font200", {"font": 2.0}),
    ("photo-font200-longplace", {"font": 2.0, "place": "place_long"}),
    ("photo-no-place", {"place": None}),
    ("photo-no-date", {"date": False}),
    ("photo-1-top-action", {"top_n": 1}),
    ("video-short", {"video": True, "duration": "0:04"}),
    ("video-long", {"video": True, "duration": "1:23:45"}),
    ("video-long-font200", {"video": True, "duration": "1:23:45", "font": 2.0}),
    ("hidden", {"chrome": False}),
]


def legibility():
    rows = []
    white = (255, 255, 255)
    black = (0, 0, 0)
    for bg_name, bg in (("bright photo (white worst case)", white), ("dark photo (black)", black)):
        scrim = over(black, SCRIM_ALPHA, bg)
        pill_on = over(PILL_FILL, PILL_ALPHA, bg)
        rows.append({"background": bg_name,
                     "metadata_text_on_35pct_scrim": r2(contrast(INK, scrim)),
                     "metadata_text_on_60pct_local_scrim": r2(contrast(INK, over(black, 0.60, bg))),
                     "icon_on_top_pill": r2(contrast(INK, pill_on)),
                     "icon_on_lapis_slab": r2(contrast(ON_BRAND, SLAB_FILL)),
                     "slab_vs_background": r2(contrast(SLAB_FILL, bg)),
                     "white_ring_vs_background": r2(contrast(white, bg)),
                     "ring_with_black_keyline_vs_background": r2(max(contrast(white, bg), contrast(black, bg)))})
    return rows


# ---- State matrix and interaction model (target concepts) ----
STATES = [
    # label, layout kwargs, photo tone, theme, overlay note
    ("light · white photo", {}, "bright", "light", "actual metadata · 60% local scrim"),
    ("dark · white photo", {}, "bright", "dark", "actual metadata · 60% local scrim"),
    ("light · black photo", {}, "dark", "light", "actual metadata · selected keylines"),
    ("dark · black photo", {}, "dark", "dark", "actual metadata · selected keylines"),
    ("light · white video", {"video": True}, "bright", "light", "shown playback + seek + strip"),
    ("dark · white video", {"video": True}, "bright", "dark", "shown playback + seek + strip"),
    ("light · black video", {"video": True}, "dark", "light", "shown playback + seek + strip"),
    ("dark · black video", {"video": True}, "dark", "dark", "shown playback + seek + strip"),
    ("chrome + system bars hidden", {"chrome": False}, "bright", "dark", "context only; shown proof above"),
    ("no place", {"place": None}, "bright", "dark", "date · time only"),
    ("no date and place", {"date": False}, "bright", "dark", "no metadata row, no placeholder"),
    ("200% font, long place", {"font": 2.0, "place": "place_long"}, "bright", "dark", "2 lines below row"),
    ("video short 0:04 · playing", {"video": True}, "dark", "dark", "pause glyph; seek 40%"),
    ("video long 1:23:45", {"video": True, "duration": "1:23:45"}, "dark", "dark", "labels sized for h:mm:ss"),
    ("video seek start (0%)", {"video": True, "fraction": 0.0}, "dark", "dark", "thumb inside hit, 8 dp inset"),
    ("video seek end (100%)", {"video": True, "fraction": 1.0}, "dark", "dark", "thumb inside hit, 8 dp inset"),
    ("video 200% font long", {"video": True, "duration": "1:23:45", "font": 2.0}, "dark", "dark", "labels above bar"),
    ("pending (decode not ready)", {"_state": "pending"}, "none", "dark", "strip thumb as placeholder; chrome shown"),
    ("unavailable / error", {"_state": "error"}, "none", "dark", "glyph only; back + details live"),
    ("long filmstrip (30+)", {"_long": True}, "bright", "dark", "virtualized; fade at band ends"),
    ("one-handed reach zones", {"_reach": True}, "bright", "dark", "bottom third = thumb zone"),
]


def mini(vp, kw, tone, theme, x0, y0, scale, label, note, lay=None):
    if lay is None:
        lay = plan(vp, **{key: v for key, v in kw.items() if not key.startswith("_")})
    W, H = vp["W"], vp["H"]
    slab = "#%02X%02X%02X" % SLAB_FILL
    o = [f'<g transform="translate({r2(x0)},{r2(y0)}) scale({scale})">',
         f'<rect width="{W}" height="{H}" fill="#000"/>']
    if tone != "none":
        synthetic_media_svg(o.append, W, H, video=kw.get("video", False), tone=tone)
    st = kw.get("_state")
    if st:
        cx, cy = W / 2, H / 2
        if st == "pending":
            o.append(f'<rect x="{r2(cx - 60)}" y="{r2(cy - 80)}" width="120" height="160" fill="#3A3D45" opacity="0.8"/>')
        o.append(f'<rect x="{r2(cx - 11)}" y="{r2(cy - 11)}" width="22" height="22" rx="5" fill="none" stroke="#B4B8C1" stroke-width="1.6"/>')
    els = lay["elements"]
    if "scrim" in els:
        o.append(f'<rect width="{W}" height="{els["scrim"]["box"]["bottom"]}" fill="#000" opacity="{SCRIM_ALPHA}"/>')
    pill = "#%02X%02X%02X" % PILL_FILL
    for name in ("back", "top-group"):
        if name in els:
            v = els[name]["visible"]
            o.append(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" '
                     f'rx="{r2(v["height"] / 2)}" fill="{pill}" opacity="{PILL_ALPHA}"/>')
    if "action-pill" in els:
        v = els["action-pill"]["visible"]
        o.append(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" rx="{SLAB_R}" fill="{slab}"/>')
    for n in lay["actions"] if "action-pill" in els else []:
        glyph_svg(o.append, els["action-" + n]["hit"], n)
    if st == "error" and "action-pill" in els:
        for n in [x for x in lay["actions"] if x not in ("delete", "more")]:
            h = els["action-" + n]["hit"]
            o.append(f'<line x1="{h["left"] + 10}" y1="{h["top"] + 10}" x2="{h["right"] - 10}" y2="{h["bottom"] - 10}" stroke="#9A9EA8" stroke-width="2"/>')
    if "metadata" in els:
        metadata_svg(o.append, els["metadata"])
    if "filmstrip" in els:
        for i, t in enumerate(els["filmstrip"]["tiles"]):
            v = t["visible"]
            o.append(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" rx="{TILE_R}" fill="{thumb_fill(i, t.get("current"), tone)}"/>')
            if t.get("current"):
                selected_marks(o.append, t["ring"])
        if kw.get("_long"):
            b = els["filmstrip"]["band"]
            o.append(f'<rect x="{b["left"]}" y="{b["top"]}" width="24" height="{b["height"]}" fill="#000" opacity="0.6"/>')
            o.append(f'<rect x="{r2(b["right"] - 24)}" y="{b["top"]}" width="24" height="{b["height"]}" fill="#000" opacity="0.6"/>')
    if "video-seek" in els:
        seek_svg(o.append, els["video-seek"])
        for k in ("video-elapsed", "video-duration"):
            video_label_svg(o.append, els[k])
        pv = els["video-play"]["visible"]
        o.append(f'<circle cx="{r2((pv["left"] + pv["right"]) / 2)}" cy="{r2((pv["top"] + pv["bottom"]) / 2)}" r="20" fill="{pill}" opacity="{PILL_ALPHA}"/>')
    if kw.get("_reach"):
        o.append(f'<rect y="{r2(H * 2 / 3)}" width="{W}" height="{r2(H / 3)}" fill="#30D158" opacity="0.30"/>')
        o.append(f'<rect y="{r2(H / 3)}" width="{W}" height="{r2(H / 3)}" fill="#FFD60A" opacity="0.22"/>')
        o.append(f'<rect width="{W}" height="{r2(H / 3)}" fill="#FF453A" opacity="0.22"/>')
    o.append('</g>')
    o.append(f'<text x="{r2(x0)}" y="{r2(y0 + H * scale + 11)}" font-size="8.5" font-weight="600" fill="#111318">{label}</text>')
    o.append(f'<text x="{r2(x0)}" y="{r2(y0 + H * scale + 21)}" font-size="7.5" fill="#4A4F59">{note}</text>')
    return o


def states_svg(vp):
    scale = 0.3
    cw, chh = vp["W"] * scale + 26, vp["H"] * scale + 34
    cols = 4
    rows = math.ceil(len(STATES) / cols)
    vw, vh = cols * cw + 16, rows * chh + 50
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {r2(vw)} {r2(vh)}" font-family="Inter, Arial, sans-serif">',
         f'<title>PROPOSED target state matrix — {vp["name"]}</title>',
         f'<rect width="{r2(vw)}" height="{r2(vh)}" fill="#FFFFFF"/>',
         f'<text x="8" y="16" font-size="12" font-weight="600" fill="#111318">PROPOSED Lapis Atlas viewer states — {vp["name"]} (target concept, not captures)</text>',
         f'<text x="8" y="30" font-size="8.5" fill="#4A4F59">Geometry from generate_target.py; insets from {vp["source"]}. Viewer ground is black in both themes; slab and ring are the same in both.</text>']
    for i, (label, kw, tone, theme, note) in enumerate(STATES):
        x = 8 + (i % cols) * cw
        y = 42 + (i // cols) * chh
        o += mini(vp, kw, tone, theme, x, y, scale, label, note)
    o.append('</svg>')
    return "\n".join(o) + "\n"


def interaction_svg(vp):
    lay = plan(vp, video=True)
    els = lay["elements"]
    W, H = vp["W"], vp["H"]
    gesture = vp.get("navigation_mode") == "2"
    zones = system_zones(vp)
    pscale = 0.42
    text_w_ = 400
    lines = interaction_lines(vp, lay)
    vw = W + 24 + text_w_ + W * pscale + 32
    vh = max(H + 60, 44 + len(lines) * 12 + 20)
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {r2(vw)} {r2(vh)}" font-family="Inter, Arial, sans-serif" font-size="8">',
         f'<title>PROPOSED gesture priority and TalkBack order — {vp["name"]}</title>',
         f'<rect width="{r2(vw)}" height="{r2(vh)}" fill="#FFFFFF"/>',
         f'<text x="8" y="16" font-size="12" font-weight="600" fill="#111318">PROPOSED gesture priority and TalkBack order — {vp["name"]}, video, chrome shown (left) and hidden (right)</text>',
         '<g transform="translate(8,30)">', f'<rect width="{W}" height="{H}" fill="#1C1C1E"/>']
    # system-owned zones: MEASURED in gesture viewports; a 24 dp side PLACEHOLDER in three-button mode (nothing measured)
    if gesture:
        for zname, z in zones.items():
            o.append(f'<rect x="{z["left"]}" y="{z["top"]}" width="{z["width"]}" height="{z["height"]}" fill="#FF453A" opacity="0.30" stroke="#FF453A"/>')
    else:
        for z in (rect(0, 0, 24, H), rect(W - 24, 0, W, H)):
            o.append(f'<rect x="{z["left"]}" y="{z["top"]}" width="{z["width"]}" height="{z["height"]}" fill="#FF453A" opacity="0.18" stroke="#FF453A" stroke-dasharray="3 2"/>')
    e = vp["envelope"]
    o.append(f'<rect x="{e[0]}" y="{e[1]}" width="{r2(W - e[0] - e[2])}" height="{r2(H - e[1] - e[3])}" fill="none" stroke="#BF5AF2" stroke-width="1.2"/>')
    seek = els["video-seek"]["hit"]
    strip = els["filmstrip"]["band"] if "filmstrip" in els else None   # hidden in the narrow landscape band
    bands = [("2 seek drag", seek, "#BF5AF2")] + ([("3 strip drag / tap", strip, "#FF9F0A")] if strip else [])
    strip_top = strip["top"] if strip else els["video-row"]["box"]["top"]
    for name in ["back", "top-find-person", "top-find-similar", "top-details", "video-play",
                 "action-share", "action-edit", "action-save-frame", "action-add-to-album", "action-delete", "action-more"]:
        if name in els:
            bands.append(("4 buttons", els[name]["hit"], "#0A84FF"))
    for label, r, col in bands:
        o.append(f'<rect x="{r["left"]}" y="{r["top"]}" width="{r["width"]}" height="{r["height"]}" fill="{col}" opacity="0.35" stroke="{col}"/>')
    seek_svg(o.append, els["video-seek"])
    # seek endpoint thumbs (0% and 100%): both stay inside the seek hit and outside every system zone
    for k in ("thumb_at_start", "thumb_at_end"):
        t = els["video-seek"][k]
        o.append(f'<rect x="{t["left"]}" y="{t["top"]}" width="{t["width"]}" height="{t["height"]}" rx="8" fill="none" stroke="#FFFFFF" stroke-width="1"/>')
    # Interaction boards are a render path too: retain the real selected mark
    # rather than implying selection only through the orange touch band.
    for i, tile in enumerate(els.get("filmstrip", {}).get("tiles", [])):
        v = tile["visible"]
        o.append(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" rx="{TILE_R}" fill="{thumb_fill(i, tile.get("current"), "bright")}"/>')
        if tile.get("current"):
            selected_marks(o.append, tile["ring"])
    metadata_svg(o.append, els["metadata"])
    o.append(f'<text x="{r2(W / 2)}" y="{r2((strip_top + els["scrim"]["box"]["bottom"]) / 2)}" text-anchor="middle" fill="#ECEDF0" font-size="10">5 media: tap · double-tap · pinch · swipe</text>')
    order = ["back", "metadata", "top-find-person", "top-find-similar", "top-details", "media", "video-play",
             "video-seek", "filmstrip", "action-share", "action-save-frame", "action-add-to-album", "action-delete",
             "action-more"]
    n = 0
    mid = (strip_top + els["scrim"]["box"]["bottom"]) / 2
    for name in order:
        if name == "media":
            cx, cy = W / 2, mid + 14
        elif name == "filmstrip":
            if not strip:
                continue
            cx, cy = (strip["left"] + strip["right"]) / 2, strip["top"] + 6
        elif name in els:
            box = els[name].get("hit") or els[name].get("box")
            cx, cy = (box["left"] + box["right"]) / 2, box["top"] + 6
        else:
            continue
        n += 1
        o.append(f'<circle cx="{r2(cx)}" cy="{r2(cy)}" r="6" fill="#FFFFFF" stroke="#111318"/>'
                 f'<text x="{r2(cx)}" y="{r2(cy + 3)}" text-anchor="middle" font-size="7" font-weight="700">{n}</text>')
    o.append('</g>')
    x0 = W + 24
    for i, t in enumerate(lines):
        o.append(f'<text x="{x0}" y="{44 + i * 12}" fill="#111318">{html.escape(t)}</text>')
    # separate hidden-chrome state panel: media only, system-owned zones still apply
    px, py = x0 + text_w_ + 8, 36
    hid = mini(vp, {"chrome": False}, "bright", "dark", px, py, pscale, "Chrome hidden (state B)",
               "media only; zones below are unchanged")
    o += hid
    for z in zones.values():
        o.append(f'<rect x="{r2(px + z["left"] * pscale)}" y="{r2(py + z["top"] * pscale)}" width="{r2(z["width"] * pscale)}" '
                 f'height="{r2(z["height"] * pscale)}" fill="#FF453A" opacity="0.30"/>')
    o.append('</svg>')
    return "\n".join(o) + "\n"


def interaction_lines(vp, lay):
    els = lay["elements"]
    gesture = vp.get("navigation_mode") == "2"
    g = vp.get("gestures") or [24, 0, 24, 0]
    m = vp.get("mandatory") or [0, 0, 0, 0]
    strip, seek = els.get("filmstrip", {}).get("band"), els["video-seek"]["hit"]
    lines = ["Gesture priority (highest wins where regions overlap):"]
    if gesture:
        lines += [f"1  System-owned zones (MEASURED #833, dp): back-gesture L {g[0]} / R {g[2]}; mandatory",
                  f"   top {m[1]}, bottom {m[3]}, sides {m[0]} / {m[2]}. Red bands. System Back / home / bar reveal",
                  "   always win there. The target never asks for an exclusion: an exclusion request is",
                  "   best-effort (the system may cap or ignore it), so nothing relies on one.",
                  f"   Every control and drag sits inside the COMPUTED envelope (purple) L{vp['envelope'][0]} "
                  f"T{vp['envelope'][1]} R{vp['envelope'][2]} B{vp['envelope'][3]} dp:",
                  "   back, top actions, play, seek (both thumb endpoints), strip band, slab/rail."]
    else:
        lines += ["1  System edge zones: none in three-button mode (nothing measured); the dashed red bands are",
                  "   a 24 dp PLACEHOLDER. If the user turns gesture navigation on, the *-gesture viewports",
                  "   govern: they use the same rules with MEASURED zones. No exclusion request is relied on."]
    lines += ["2  Seek drag: touch-down in the seek hit band consumes the gesture; no chrome toggle, no pager",
              "   swipe; holding swaps the strip band for frame thumbnails (VIEW:V16-V18, UNVERIFIED).",
              "3  Strip drag: horizontal slop inside the band scrubs; tap = nearest tile centre. Consumed;",
              "   never toggles chrome. The band ends at the envelope, so an edge swipe is never a scrub.",
              "4  Buttons: 48 hit rects; a press that slides off cancels.",
              "5  Media: single tap toggles chrome + system bars (200 ms Lift, waits out the double-tap",
              "   timeout); double-tap zoom x2.31; pinch; horizontal = pager; swipe up = Details; swipe down",
              "   = close (unzoomed only).", "",
              "Outcome per gesture (chrome shown / hidden; target behaviour is PROPOSED, never measured):"]
    if gesture:
        lines += ["- Edge swipe inward from L or R: system Back (viewer closes). Hidden: same.",
                  "- Swipe up from the bottom edge: system home. Hidden: same; bars may reveal first.",
                  "- Swipe down from the top edge: system status-bar shade. Same in both states.",
                  "- Tap on a 48 dp control: its action (shown only). Hidden: tap anywhere shows chrome.",
                  "- Inner drags (seek, strip): scrub; cannot start in a system zone (outside the envelope).",
                  "- Seek at 0% / 100%: thumb stays inside the seek hit and outside every zone (checked)."]
    else:
        lines += ["- Three-button mode: Back/home are buttons in the bar below the app; no edge swipe exists.",
                  "- Tap on a 48 dp control: its action (shown only). Hidden: tap anywhere shows chrome.",
                  "- Inner drags (seek, strip): scrub; seek endpoints stay inside the seek hit (checked)."]
    lines += ["",
              "TalkBack order (numbers on the left):",
              "1 Back · 2 date · time · place (one node) · 3-5 top actions (only those shown)",
              "· 6 media (\"Photo N of M: <title>\", state: controls shown/hidden)",
              "· 7 play/pause · 8 seek (adjustable, value = elapsed of duration)",
              "· 9 filmstrip (collection; current tile selected; custom actions",
              "  previous/next) · 10-14 Share, Save frame (video) or Edit (photo), Add to album,",
              "  Delete, More (opens Favourite, Find similar, Details).",
              "Hidden chrome: only the media node + system back remain; a TalkBack",
              "double-tap on media shows chrome again. Spoken output is NOT_CAPTURED."]
    return lines


def reach_rows(vp):
    lay = plan(vp, video=True)
    els = lay["elements"]
    H = vp["H"]
    rows = []
    for name in ["back", "top-details", "video-play", "video-seek", "action-share", "action-save-frame",
                 "action-add-to-album", "action-delete", "action-more"]:
        if name not in els:
            continue
        h = els[name]["hit"]
        cy = (h["top"] + h["bottom"]) / 2
        zone = "easy (bottom third)" if cy >= H * 2 / 3 else ("ok (middle)" if cy >= H / 3 else "stretch (top third)")
        rows.append((name, r2(cy), zone))
    return rows


BOARD_SCENARIOS = ("video-long-font200",)   # the C1 boards: long video at 200% font, chrome shown
SHEET_VIEWPORTS = ("portrait-gesture", "landscape-gesture")   # S24+ portrait 384×832 and rotated landscape 832×384
BOARD_VIEWPORTS = ("landscape-3button", "landscape-narrow-computed", "landscape-gesture",
                   "landscape-narrow-gesture-computed", "portrait-gesture")


def board_svg(vp, kw, tone, lay):
    """True-scale (1 dp = 1 px) composed viewer render, no annotation: what the PNG boards are made from."""
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{vp["W"]:g}" height="{vp["H"]:g}" '
         f'viewBox="0 0 {vp["W"]:g} {vp["H"]:g}" font-family="Inter, Arial, sans-serif">',
         f'<title>Composed {vp["name"]} {tone} media, chrome shown</title>']
    o += mini(vp, kw, tone, "dark", 0, 0, 1.0, "", "", lay)[:-2]   # drop the two caption <text> lines
    o.append("</svg>")
    return "\n".join(o) + "\n"


def layout_negative_controls():
    """The layout checks must be able to say no: mutate a passing landscape layout and expect each check to fire."""
    import copy
    vp = next(v for v in VPS_CACHE if v["name"] == "landscape-gesture")
    base = plan(vp, video=True, duration="1:23:45", font=2.0)
    assert not (lambda c: c["collisions"] or c["centre_overlap"])(checks(vp, base))
    rows = []
    lay = copy.deepcopy(base)
    lay["elements"]["action-share"]["hit"] = dict(lay["elements"]["video-seek"]["hit"])
    rows.append(("slab Share hit moved onto the seek hit", "hit collision", bool(checks(vp, lay)["collisions"])))
    lay = copy.deepcopy(base)
    seek = lay["elements"]["video-seek"]["hit"]
    lay["elements"]["video-seek"]["hit"] = rect(seek["left"], vp["H"] / 2 - 24, seek["right"], vp["H"] / 2 + 24)
    rows.append(("seek hit moved to the image centre", "image-centre overlap", bool(checks(vp, lay)["centre_overlap"])))
    lay = copy.deepcopy(base)
    ph_ = lay["elements"]["video-play"]["hit"]
    lay["elements"]["video-play"]["hit"] = rect(ph_["left"], ph_["top"], ph_["left"] + 40, ph_["bottom"])
    try:
        checks(vp, lay)
        fired = False
    except AssertionError:
        fired = True
    rows.append(("play hit shrunk to 40 dp", "48 dp semantic-size assertion", fired))
    lay = copy.deepcopy(base)
    pill = lay["elements"]["action-pill"]["visible"]
    for n in lay["actions"]:
        h = lay["elements"]["action-" + n]["hit"]
        lay["elements"]["action-" + n]["hit"] = rect(h["left"] - 150, h["top"], h["right"] - 150, h["bottom"])
    c = checks(vp, lay)
    rows.append(("slab slid 150 dp toward the transport", "side-by-side gap < 8 dp or collision", c["band_gap_ok"] is False or bool(c["collisions"])))
    assert all(r[2] for r in rows), rows
    return [{"case": a, "check": b, "fired": c_} for a, b, c_ in rows]


def negative_controls():
    """Fail cases for the media proof: the measurement must be able to say no."""
    W, H = 832.0, 384.0
    feats = scene_features(W, H)
    none = feature_visibility(W, H, [])
    subject_hidden = feature_visibility(W, H, [feats[SUBJECT]])
    all_hidden = feature_visibility(W, H, [rect(0, 0, W, H)])
    band_hidden = feature_visibility(W, H, [rect(0, 70, W, 330)])

    def verdict(vis):
        n = sum(v >= FEATURE_MIN_VISIBLE for v in vis.values())
        return {"features": n, "subject": vis[SUBJECT] >= FEATURE_MIN_VISIBLE,
                "pass": vis[SUBJECT] >= FEATURE_MIN_VISIBLE and n >= FEATURES_REQUIRED}
    rows = [("no chrome (reference)", verdict(none)), ("only the subject covered", verdict(subject_hidden)),
            ("whole middle band covered by chrome", verdict(band_hidden)), ("all media covered", verdict(all_hidden))]
    assert rows[0][1]["pass"] and not any(r[1]["pass"] for r in rows[1:]), rows
    return [{"case": c, **v} for c, v in rows]


# ---- DESIGN-8R5: Editorial details sheet, drag to full screen, ring-only selection boards ----
THEMES = {
    "light": {"ground": (0xFB, 0xFB, 0xF8), "ink": (0x0E, 0x10, 0x30), "ink2": (0x5A, 0x5F, 0x7A),
              "brand": (0x26, 0x39, 0xC9), "rule": (0xE3, 0xE4, 0xEC), "page": "#FFFFFF", "note": "#111318"},
    "dark": {"ground": (0, 0, 0), "ink": (0xF2, 0xF3, 0xF8), "ink2": (0x9A, 0xA0, 0xB8),
             "brand": (0x8C, 0x9B, 0xFF), "rule": (0x24, 0x26, 0x3A), "page": "#15161A", "note": "#E6E7EC"},
}
SHEET_R = 24.0            # sheet top corner radius (v3 slab radius carried)
SHEET_MARGIN = 20.0       # Editorial §3 side margin; controls also clear the system back zones
DATE_SHEET_SP, DATE_SHEET_LH = 12.5, 16.0   # Editorial §5: date and time, brand-text, 12.5 sp
HEAD_SP, HEAD_LH = 32.0, 36.0               # Editorial §5: place as a 32 sp headline
PEOPLE_SP, PEOPLE_LH = 12.0, 16.0
MORE_SP, MORE_LH = 14.0, 20.0
ACTION_LABEL_SP = 12.0
LABELLED_ROW_MAX_FONT = 1.3   # above this, named actions become a vertical list of full-width rows
HEAD_MAX_LINES = 3
HEAD_FONT_CAP = 1.3           # the 32 sp headline scales with the user font only up to 130% (41.6 sp); other text scales fully
PHOTO_ASPECT = 2 / 3          # synthetic 3:2 photo (height / width)
SHEET_FONTS = (1.0, 2.0)
SHEET_DATA = {
    "full": {"date": "20 November 2026", "time": "14:32", "place": "Utrecht",
             "people": ["Anna", "Bram", "Sanne"], "more": True, "file": "IMG_20261120_143211.jpg"},
    "long": {"date": "20 November 2026", "time": "14:32", "place": "Sint-Michielsgestel, Noord-Brabant",
             "people": ["Charlotte-Marie", "Bram", "Sanne van der Heijden"], "more": True, "file": "IMG_20261120_143211.jpg"},
    "no-place": {"date": "20 November 2026", "time": "14:32", "place": None, "people": ["Anna", "Bram"], "more": True,
                 "file": "IMG_20261120_143211.jpg"},
    "no-people": {"date": "20 November 2026", "time": "14:32", "place": "Utrecht", "people": [], "more": True,
                  "file": "IMG_20261120_143211.jpg"},
    "no-date": {"date": None, "time": None, "place": "Utrecht", "people": ["Anna"], "more": True, "file": "IMG_20261120_143211.jpg"},
    "none": {"date": None, "time": None, "place": None, "people": [], "more": False, "file": "IMG_20261120_143211.jpg"},
}
FALLBACK_RULES = {
    "no-place": "headline = the date; the time line stays brand-text above it",
    "no-people": "People row is omitted: no placeholder, no prompt (Find person stays in the top group)",
    "no-date": "date and time line omitted; the place stays the headline",
    "none": "headline = file name (always known); no People, no More from this evening",
}


def wrap(text, sp, scale, width, max_lines):
    """Greedy word wrap on the 0.58 em estimate; the last allowed line ends in an ellipsis when text remains."""
    lines, cur = [], ""
    for wi, word in enumerate(text.split(" ")):
        for pi, part in enumerate(re.split(r"(?<=-)", word)):   # break at spaces and after hyphens
            part = part or ""
            sep = " " if (pi == 0 and wi > 0) else ""
            cand = cur + sep + part
            if not cur or text_w(cand, sp, scale) <= width:
                cur = cand
            else:
                lines.append(cur)
                cur = part
    lines.append(cur)
    truncated = False
    if len(lines) > max_lines:
        lines, truncated = lines[:max_lines], True
        lines[-1] = fit_text(lines[-1] + "…", sp, scale, width)
    lines = [fit_text(x, sp, scale, width) for x in lines]
    return lines, truncated


def sheet_layout(vp, font, data):
    """Details-sheet geometry (dp, window coordinates, scroll offset 0). Everything here is PROPOSED; text widths are estimates."""
    W, H = vp["W"], vp["H"]
    el, et, er, eb = vp["envelope"]
    land = W > H
    sw = max(300.0, min(360.0, round(0.42 * W))) if land else W
    x0 = W - sw if land else 0.0
    y_ph = et + 4 + HIT + 4                       # photo starts below the top control row: chrome never covers the image
    if land:
        area = rect(el, y_ph, x0 - EDGE, H - eb)
    else:
        area = rect(0, y_ph, W, y_ph + W * PHOTO_ASPECT)
    pw = min(area["width"], area["height"] / PHOTO_ASPECT)
    ph = pw * PHOTO_ASPECT
    cx_ = (area["left"] + area["right"]) / 2
    cy_ = (area["top"] + area["bottom"]) / 2 if land else area["top"] + ph / 2
    photo = rect(cx_ - pw / 2, cy_ - ph / 2, cx_ + pw / 2, cy_ + ph / 2)
    sheet = rect(x0, 0 if land else photo["bottom"] + 12, W, H)
    left = x0 + SHEET_MARGIN if land else max(SHEET_MARGIN, el)
    right = W - max(SHEET_MARGIN, er)
    width = right - left
    view_bottom = H - eb                          # reachable bottom: above the mandatory bottom gesture edge
    out = {"photo": photo, "sheet": sheet, "left": left, "right": right, "font": font, "view_bottom": view_bottom,
           "items": [], "hits": [], "notes": []}
    items, hits_ = out["items"], out["hits"]
    y = sheet["top"] + (et if land else 0.0)
    handle = rect((left + right) / 2 - 48, y, (left + right) / 2 + 48, y + HIT)
    hits_.append(("sheet-handle", handle))
    items.append({"kind": "handle", "box": handle})
    y += HIT
    if data["date"]:
        txt = data["date"] + " at " + data["time"] if data["place"] else data["time"]
        lh = DATE_SHEET_LH * font
        items.append({"kind": "date", "n": 3, "text": txt, "box": rect(left, y, right, y + lh), "sp": DATE_SHEET_SP * font,
                      "lines": wrap(txt, DATE_SHEET_SP, font, width, 2)[0]})
        items[-1]["box"] = rect(left, y, right, y + lh * len(items[-1]["lines"]))
        y = items[-1]["box"]["bottom"] + 4
    head = data["place"] or data["date"] or data["file"]
    hf = min(font, HEAD_FONT_CAP)
    lines, trunc = wrap(head, HEAD_SP, hf, width, HEAD_MAX_LINES)
    items.append({"kind": "headline", "n": 4, "lines": lines, "truncated": trunc, "sp": HEAD_SP * hf,
                  "lh": HEAD_LH * hf, "box": rect(left, y, right, y + HEAD_LH * hf * len(lines)),
                  "source": "place" if data["place"] else ("date" if data["date"] else "file name")})
    y = items[-1]["box"]["bottom"] + 16
    if data["people"]:
        cells, x, row_y, row_h = [], left, y, 0.0
        for name in data["people"]:
            label = fit_text(name, PEOPLE_SP, font, 120.0)
            cw = max(64.0, min(128.0, text_w(label, PEOPLE_SP, font) + 8))
            ch = HIT + 4 + PEOPLE_LH * font
            if x + cw > right + 0.01 and x > left:
                x, row_y = left, row_y + row_h + 8
                row_h = 0.0
            hit = rect(x, row_y, x + cw, row_y + ch)
            cells.append({"name": label, "hit": hit})
            hits_.append((f"person-{len(cells)}", hit))
            x += cw + 8
            row_h = max(row_h, ch)
        items.append({"kind": "people", "n": 5, "cells": cells, "box": rect(left, y, right, row_y + row_h)})
        y = row_y + row_h + 16
    names = [ACTION_LABELS[n] for n in bottom_actions(False)]
    acts = []
    if font <= LABELLED_ROW_MAX_FONT:
        cw = width / len(names)
        lab = [wrap(n, ACTION_LABEL_SP, font, cw - 4, 2)[0] for n in names]
        ch = HIT + 4 + DATE_SHEET_LH * font * max(len(x) for x in lab)
        for i, n in enumerate(names):
            hit = rect(left + i * cw, y, left + (i + 1) * cw, y + ch)
            acts.append({"name": n, "hit": hit, "label": lab[i]})
            hits_.append((f"action-{bottom_actions(False)[i]}", hit))
        mode, y_end = "labelled-row", y + ch
    else:
        rh = max(56.0, 20.0 * font + 16.0)
        for i, n in enumerate(names):
            hit = rect(left, y + i * rh, right, y + (i + 1) * rh)
            acts.append({"name": n, "hit": hit, "label": [n]})
            hits_.append((f"action-{bottom_actions(False)[i]}", hit))
        mode, y_end = "named-list", y + rh * len(names)
    items.append({"kind": "actions", "n": 6, "mode": mode, "cells": acts, "box": rect(left, y, right, y_end)})
    y = y_end + 16
    if data["more"]:
        tl = wrap("More from this evening", MORE_SP, font, width, 2)[0]
        title = rect(left, y, right, y + MORE_LH * font * len(tl))
        y = title["bottom"] + 8
        thumbs, x = [], left
        for i in range(3):
            t = rect(x, y, x + 72, y + 72)
            thumbs.append(t)
            hits_.append((f"more-from-{i + 1}", t))
            x += 80
        items.append({"kind": "more", "n": 7, "lines": tl, "title": title, "thumbs": thumbs, "box": rect(left, title["top"], right, y + 72)})
        y += 72 + 16
    out["content_bottom"] = r2(y - 16 + eb + 8)    # scroll end padding: clear of the mandatory bottom edge
    out["scroll_extent"] = r2(max(0.0, out["content_bottom"] - H))
    out["overflow"] = out["scroll_extent"] > 0
    # top row over black (above the photo): back + conditional top group, same fixtures as the full-screen chrome
    pr = (x0 - EDGE) if land else W - er
    back = rect(el + EDGE - PAD, et + 4, el + EDGE - PAD + HIT, et + 4 + HIT)
    gl = pr - EDGE + PAD - HIT * len(TOP_ACTIONS) if land else W - er - EDGE + PAD - HIT * len(TOP_ACTIONS)
    top = [(f"top-{n}", rect(gl + i * HIT, et + 4, gl + (i + 1) * HIT, et + 4 + HIT)) for i, n in enumerate(TOP_ACTIONS)]
    out["back"], out["top_group"] = back, rect(gl + PAD, et + 8, gl + HIT * len(TOP_ACTIONS) - PAD, et + 8 + TOP_PILL)
    hits_.append(("back", back))
    hits_.extend(top)
    return out


def sheet_checks(vp, lay):
    W, H = vp["W"], vp["H"]
    env = vp["envelope"]
    envr = rect(env[0], env[1], W - env[2], H - env[3])
    zones = system_zones(vp)
    reach, clipped, res = [], [], {"under_48": [], "outside_envelope": [], "in_system_zone": [], "collisions": [], "in_cutout": []}
    for n, h in lay["hits"]:
        if h["bottom"] > lay["view_bottom"] + 0.01:
            clipped.append(n)   # below the reachable edge until the sheet scrolls; judged once scrolled into view
            continue
        reach.append((n, h))
        if min(h["width"], h["height"]) < HIT - 0.01:
            res["under_48"].append(f"{n} {h['width']}x{h['height']}")
        if h["left"] < envr["left"] - 0.01 or h["right"] > envr["right"] + 0.01 or h["top"] < envr["top"] - 0.01 or h["bottom"] > envr["bottom"] + 0.01:
            res["outside_envelope"].append(n)
        res["in_system_zone"] += [f"{n} x {z}" for z, zr in zones.items() if inter_area(h, zr) > 0.01]
        res["in_cutout"] += [n for c in vp["cutouts"] if overlap(h, c)]
    for i in range(len(reach)):
        for j in range(i + 1, len(reach)):
            if overlap(reach[i][1], reach[j][1]):
                res["collisions"].append(f"{reach[i][0]} x {reach[j][0]}")
    chrome = [lay["back"], lay["top_group"]]
    ph = lay["photo"]
    res["photo_occlusion"] = r2(sum(inter_area(c, ph) for c in chrome) / (ph["width"] * ph["height"]))
    res["below_reach"] = clipped
    res["reachable"] = len(reach)
    res["ok"] = not any(res[k] for k in ("under_48", "outside_envelope", "in_system_zone", "collisions", "in_cutout"))
    return res


def sheet_contrast():
    rows = []
    for tname, t in THEMES.items():
        g = t["ground"]
        rows.append({"theme": tname, "ground": hex_colour(g), "date_brand_text": r2(contrast(t["brand"], g)),
                     "headline_ink": r2(contrast(t["ink"], g)), "secondary_ink": r2(contrast(t["ink2"], g)),
                     "rule_vs_ground": r2(contrast(t["rule"], g))})
        assert min(rows[-1][k] for k in ("date_brand_text", "headline_ink", "secondary_ink")) >= 4.5, rows[-1]
    return rows


def tl(ln, sp):
    """textLength pins the drawn width to the 0.58 em estimate, so a fallback face cannot overflow the measured slot."""
    return f' textLength="{r2(text_w(ln, sp, 1.0))}" lengthAdjust="spacingAndGlyphs"' if ln else ""


def tone_hex(t):
    return "#%02X%02X%02X" % t


def draw_sheet_frame(o, vp, theme, lay, data, p=0.0, clip_id="sc"):
    """Frame at 1 dp = 1 px, origin top-left. `p` = drag progress: 0 sheet shown, 1 hidden (photo grows to full screen)."""
    W, H = vp["W"], vp["H"]
    t = THEMES[theme]
    ph, sh = lay["photo"], lay["sheet"]
    full = rect(0, 0, W, W * PHOTO_ASPECT) if W <= H else rect(0, 0, W, H)
    if W <= H:
        full = rect(0, (H - W * PHOTO_ASPECT) / 2, W, (H + W * PHOTO_ASPECT) / 2)
    else:
        fw = min(W, H / PHOTO_ASPECT)
        full = rect((W - fw) / 2, (H - fw * PHOTO_ASPECT) / 2, (W + fw) / 2, (H + fw * PHOTO_ASPECT) / 2)
    L = lambda a, b: a + (b - a) * p
    box = rect(L(ph["left"], full["left"]), L(ph["top"], full["top"]), L(ph["right"], full["right"]), L(ph["bottom"], full["bottom"]))
    o.append(f'<rect width="{W:g}" height="{H:g}" fill="#000"/>')
    o.append(f'<g transform="translate({r2(box["left"])},{r2(box["top"])})">')
    synthetic_media_svg(o.append, r2(box["width"]), r2(box["height"]), tone="bright" if theme == "light" else "dark")
    o.append('</g>')
    dy = (H - sh["top"]) * p
    sx, sy, sw_, shh = sh["left"], sh["top"] + dy, sh["width"], sh["height"] - dy
    o.append(f'<clipPath id="{clip_id}"><rect x="{r2(sx)}" y="{r2(sy)}" width="{r2(sw_)}" height="{r2(max(0.0, H - sy))}" rx="{SHEET_R}"/></clipPath>')
    o.append(f'<g clip-path="url(#{clip_id})"><rect x="{r2(sx)}" y="{r2(sy)}" width="{r2(sw_)}" height="{r2(H - sy + SHEET_R)}" fill="{tone_hex(t["ground"])}"/>')
    o.append(f'<line x1="{r2(sx)}" y1="{r2(sy + 0.5)}" x2="{r2(sx + sw_)}" y2="{r2(sy + 0.5)}" stroke="{tone_hex(t["rule"])}" stroke-width="1"/>')
    ink, ink2, brand = tone_hex(t["ink"]), tone_hex(t["ink2"]), tone_hex(t["brand"])
    o.append(f'<g transform="translate(0,{r2(dy)})">')
    for it in lay["items"]:
        b = it["box"]
        if it["kind"] == "handle":
            cx = (b["left"] + b["right"]) / 2
            o.append(f'<rect x="{r2(cx - 18)}" y="{r2(b["top"] + 22)}" width="36" height="4" rx="2" fill="{ink2}"/>')
        elif it["kind"] == "date":
            for i, ln in enumerate(it["lines"]):
                o.append(f'<text x="{r2(b["left"])}" y="{r2(b["top"] + DATE_SHEET_LH * lay["font"] * i + it["sp"] * 0.85)}" font-size="{r2(it["sp"])}"{tl(ln, it["sp"])} fill="{brand}">{html.escape(ln)}</text>')
        elif it["kind"] == "headline":
            for i, ln in enumerate(it["lines"]):
                o.append(f'<text x="{r2(b["left"])}" y="{r2(b["top"] + it["lh"] * i + it["sp"] * 0.82)}" font-size="{r2(it["sp"])}"{tl(ln, it["sp"])} font-weight="700" fill="{ink}">{html.escape(ln)}</text>')
        elif it["kind"] == "people":
            for i, c in enumerate(it["cells"]):
                h = c["hit"]
                tone = ("#8A9BB5", "#B58A9B", "#9BB58A")[i % 3]
                o.append(f'<rect x="{r2(h["left"])}" y="{r2(h["top"])}" width="48" height="48" rx="4" fill="{tone}"/>')
                o.append(f'<text x="{r2(h["left"] + 24)}" y="{r2(h["top"] + 30)}" text-anchor="middle" font-size="18" font-weight="600" fill="#FFF">{html.escape(c["name"][:1])}</text>')
                o.append(f'<text x="{r2(h["left"])}" y="{r2(h["top"] + 48 + 4 + PEOPLE_SP * lay["font"] * 0.85)}" font-size="{r2(PEOPLE_SP * lay["font"])}"{tl(c["name"], PEOPLE_SP * lay["font"])} fill="{ink2}">{html.escape(c["name"])}</text>')
        elif it["kind"] == "actions":
            for i, c in enumerate(it["cells"]):
                h = c["hit"]
                if it["mode"] == "labelled-row":
                    cx = (h["left"] + h["right"]) / 2
                    glyph_svg_ink(o, rect(cx - 24, h["top"], cx + 24, h["top"] + 48), c["name"], ink)
                    for j, ln in enumerate(c["label"]):
                        o.append(f'<text x="{r2(cx)}" y="{r2(h["top"] + 48 + 4 + ACTION_LABEL_SP * lay["font"] * 0.85 + DATE_SHEET_LH * lay["font"] * j)}" text-anchor="middle" font-size="{r2(ACTION_LABEL_SP * lay["font"])}" fill="{ink}">{html.escape(ln)}</text>')
                else:
                    glyph_svg_ink(o, rect(h["left"], h["top"] + (h["height"] - 48) / 2, h["left"] + 48, h["top"] + (h["height"] + 48) / 2), c["name"], ink)
                    o.append(f'<text x="{r2(h["left"] + 60)}" y="{r2(h["top"] + h["height"] / 2 + 14 * lay["font"] * 0.35)}" font-size="{r2(14 * lay["font"])}" fill="{ink}">{html.escape(c["name"])}</text>')
                    o.append(f'<line x1="{r2(h["left"])}" y1="{r2(h["bottom"] - 0.5)}" x2="{r2(h["right"])}" y2="{r2(h["bottom"] - 0.5)}" stroke="{tone_hex(t["rule"])}"/>')
        elif it["kind"] == "more":
            for i, ln in enumerate(it["lines"]):
                o.append(f'<text x="{r2(it["title"]["left"])}" y="{r2(it["title"]["top"] + MORE_LH * lay["font"] * i + MORE_SP * lay["font"] * 0.85)}" font-size="{r2(MORE_SP * lay["font"])}"{tl(ln, MORE_SP * lay["font"])} font-weight="600" fill="{ink2}">{html.escape(ln)}</text>')
            for i, tr in enumerate(it["thumbs"]):
                o.append(f'<g transform="translate({r2(tr["left"])},{r2(tr["top"])})"><clipPath id="{clip_id}t{i}"><rect width="72" height="72" rx="4"/></clipPath>'
                         f'<g clip-path="url(#{clip_id}t{i})"><g transform="translate({-i * 40},0)">')
                synthetic_media_svg(o.append, 216, 72, tone="bright" if (i + (theme == "light")) % 2 == 0 else "dark")
                o.append('</g></g></g>')
    o.append('</g></g>')
    # scroll fade at the reachable bottom when the sheet overflows
    if lay["overflow"] and p == 0:
        o.append(f'<linearGradient id="{clip_id}f" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{tone_hex(t["ground"])}" stop-opacity="0"/>'
                 f'<stop offset="1" stop-color="{tone_hex(t["ground"])}" stop-opacity="1"/></linearGradient>')
        o.append(f'<rect x="{r2(sx)}" y="{r2(lay["view_bottom"] - 40)}" width="{r2(sw_)}" height="{r2(H - lay["view_bottom"] + 40)}" fill="url(#{clip_id}f)"/>')
    # top row over black: back, conditional top group
    pill = "#%02X%02X%02X" % PILL_FILL
    for v in (rect(lay["back"]["left"] + PAD, lay["back"]["top"] + PAD, lay["back"]["right"] - PAD, lay["back"]["bottom"] - PAD), lay["top_group"]):
        o.append(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" rx="{r2(v["height"] / 2)}" fill="{pill}" opacity="{PILL_ALPHA}"/>')
    for n, h in lay["hits"]:
        if n == "back" or n.startswith("top-"):
            glyph_svg(o.append, h, "")
    return box


def glyph_svg_ink(o, h, name, ink):
    cx, cy = (h["left"] + h["right"]) / 2, (h["top"] + h["bottom"]) / 2
    if name == "More":
        for dx in (-7, 0, 7):
            o.append(f'<circle cx="{r2(cx + dx)}" cy="{r2(cy)}" r="2.2" fill="{ink}"/>')
        return
    o.append(f'<rect x="{r2(cx - GLYPH / 2)}" y="{r2(cy - GLYPH / 2)}" width="{GLYPH}" height="{GLYPH}" rx="5" fill="none" stroke="{ink}" stroke-width="1.6"/>')


def badge(o, x, y, n):
    o.append(f'<circle cx="{r2(x)}" cy="{r2(y)}" r="7" fill="#FFD60A" stroke="#000" stroke-width="0.8"/>'
             f'<text x="{r2(x)}" y="{r2(y + 3.5)}" text-anchor="middle" font-size="10" font-weight="700" fill="#000">{n}</text>')


def board_page(vw, vh, title, theme, body_fn):
    t = THEMES[theme]
    vw, vh = math.ceil(vw), math.ceil(vh)   # render_librsvg.py needs integer intrinsic sizes
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{r2(vw):g}" height="{r2(vh):g}" viewBox="0 0 {r2(vw):g} {r2(vh):g}" font-family="Inter, Arial, sans-serif">',
         f'<title>{html.escape(title)}</title>', f'<rect width="{r2(vw):g}" height="{r2(vh):g}" fill="{t["page"]}"/>']
    body_fn(o)
    o.append('</svg>')
    return "\n".join(o) + "\n"


def note_lines(o, x, y, lines, colour, size=11, lh=14.0, head_colour=None):
    for ln in lines:
        head = ln.startswith("#")
        txt = ln[1:] if head else ln
        o.append(f'<text x="{r2(x)}" y="{r2(y)}" font-size="{size + (1 if head else 0)}" font-weight="{700 if head else 400}" '
                 f'fill="{(head_colour or colour) if head else colour}">{html.escape(txt)}</text>')
        y += lh + (3 if head else 0)
    return y


TAG_LINES = ["Tags: PROPOSED = target metric from this generator; ESTIMATED = text width at",
             "0.58 em (re-measure on the build PR); MEASURED = inset or cutout copied from a",
             "runtime frame of the CURRENT viewer; COMPUTED = derived here. Nothing on this",
             "board is a runtime capture of the target."]
TAGS = " ".join(TAG_LINES)


def sheet_notes(vp, lay, chk, font, data_key, data):
    W, H = vp["W"], vp["H"]
    ph = lay["photo"]
    hd = next(i for i in lay["items"] if i["kind"] == "headline")
    ac = next(i for i in lay["items"] if i["kind"] == "actions")
    L = [f'#{vp["name"]} {W:g}×{H:g} dp · sheet visible · font {font * 100:.0f}% · data "{data_key}"',
         f'MEASURED insets {vp["safe"]} · envelope (COMPUTED) {vp["envelope"]}',
         f'PROPOSED photo {fmt_r(ph)} (3:2, below the top row: chrome covers {chk["photo_occlusion"]:.0%} of it)',
         f'PROPOSED sheet {fmt_r(lay["sheet"])} · radius {SHEET_R:g} · ground per theme',
         f'ESTIMATED content height {lay["content_bottom"] - lay["sheet"]["top"]:.0f} dp · scroll extent {lay["scroll_extent"]:.0f} dp' +
         (" (sheet scrolls; fade at the reachable edge)" if lay["overflow"] else " (fits, no scroll)"),
         "#Numbered parts (top to bottom)",
         f'1 Back 48 dp · top group (conditional, fixture) · 2 handle = "Hide details" button, hit {fmt_r(lay["hits"][0][1])}',
         f'3 date and time 12.5 sp × {font:g} brand-text: ' + (data["date"] and (data["date"] + (" at " + data["time"] if data["place"] else "")) or "omitted (no date)"),
         f'4 headline 32 sp × {min(font, HEAD_FONT_CAP):g} (capped at {HEAD_FONT_CAP:g}), {len(hd["lines"])} line(s){", last line ellipsized" if hd["truncated"] or hd["lines"][-1].endswith("…") else ""}, from {hd["source"]}',
         f'5 people: {", ".join(data["people"]) or "omitted (none known)"} · 48 dp portrait + name; 64–128 dp cells',
         f'6 actions ({ac["mode"]}) in MediaActionSet order: ' + " · ".join(ACTION_LABELS[n] for n in bottom_actions(False)),
         "   photo context; video swaps Edit for Save frame. More opens Favourite, Find similar, Details.",
         "   Each cell ≥ 48 dp; More is always present and has the accessible name \"More\".",
         "7 More from this evening: 3 real neighbours, 72 dp tiles (only when the library has them)",
         "#Checks (COMPUTED, hits reachable above the bottom gesture edge)",
         f'hits ≥ 48 dp: {"✓" if not chk["under_48"] else "✗ " + str(chk["under_48"])} · outside envelope: {len(chk["outside_envelope"]) or "none"} · system zones: {len(chk["in_system_zone"]) or "none"}',
         f'collisions: {len(chk["collisions"]) or "none"} · over cutout: {len(chk["in_cutout"]) or "none"} · below reach until scrolled: {len(chk["below_reach"])}']
    if chk["below_reach"]:
        L.append("   " + ", ".join(chk["below_reach"][:3]) + (" …" if len(chk["below_reach"]) > 3 else ""))
    return L


ARBITRATION = [
    "#Gesture arbitration (PROPOSED; highest first)",
    "1 System zones: side back, bottom home, top shade always win; nothing here asks for an exclusion.",
    "2 Seek drag (video, full screen): consumes the drag; never moves the sheet or pager.",
    "3 Filmstrip drag/tap (full screen): scrubs; never toggles chrome.",
    "4 Buttons ≥ 48 dp: press that slides off cancels.",
    "5 Sheet scroll: vertical drag inside the sheet scrolls it; at the top edge it does not dismiss.",
    "6 Handle: drag down or tap = hide details (button twin of the photo drag).",
    "7 Photo (sheet visible): drag up hides the sheet; horizontal swipe = pager; pinch zoom; single tap",
    "   toggles the top row only (sheet is not chrome). Photo (full screen): tap toggles all chrome;",
    "   swipe up shows details; swipe down closes the viewer (unzoomed). OPEN for preflight: one",
    "   direction means hide in one state and show in the other; the Details button is the unambiguous twin.",
]
MOTION = [
    "#Reduced motion (system Remove animations / animator scale 0)",
    "Sheet follows the finger during the drag (direct manipulation, not animation). On release it snaps",
    "in 0 ms instead of the 200 ms Lift slide; photo resize and slab appearance are a 100 ms crossfade or",
    "instant; no parallax or overshoot. Chrome toggle fade 200 ms → 0 ms. TalkBack announces",
    "\"Details hidden\" / \"Details shown\" either way. Same end states, same hit rects.",
]
RETURN = [
    "#Back and return to details (PROPOSED; ONE-8 owns production placement)",
    "Back (sheet visible or hidden): closes the viewer to the page under it; the sheet is a state, not a",
    "layer, so Back never needs two presses. Return to details: swipe up on the photo, the Details button",
    "(48 dp, top group), or TalkBack action \"Show details\" on the media node. Sheet drag state survives",
    "rotation and pager changes (details stay visible across photos, as the Details layer does today).",
]


def sheet_board(vp, theme, font, key):
    data = SHEET_DATA[key]
    lay = sheet_layout(vp, font, data)
    chk = sheet_checks(vp, lay)
    assert chk["ok"] and chk["photo_occlusion"] == 0, (vp["name"], theme, font, key, chk)
    W, H = vp["W"], vp["H"]
    notes = sheet_notes(vp, lay, chk, font, key, data) + [""] + ARBITRATION + [""] + MOTION + [""] + TAG_LINES
    nw = 660.0
    vw, vh = W + 36 + nw, max(H + 24, len(notes) * 15 + 40)

    def body(o):
        o.append(f'<g transform="translate(12,12)">')
        draw_sheet_frame(o, vp, theme, lay, data, clip_id="sc")
        for it in lay["items"]:
            if "n" in it and it["box"]["top"] < lay["view_bottom"] - 8:
                badge(o, it["box"]["left"] - 10, it["box"]["top"] + 8, it["n"])
        badge(o, lay["back"]["left"] + 4, lay["back"]["top"] + 4, 1)
        badge(o, lay["hits"][0][1]["left"] + 10, lay["hits"][0][1]["top"] + 8, 2)
        o.append(f'<rect width="{W:g}" height="{H:g}" fill="none" stroke="#FF2D55" stroke-width="1"/></g>')
        note_lines(o, W + 28, 28, notes,
                   THEMES[theme]["note"], size=10.5, lh=13.5, head_colour="#8C9BFF" if theme == "dark" else "#2639C9")
    return board_page(vw, vh, f"Editorial details sheet visible, {vp['name']}, {theme}, font {font * 100:.0f}%, {key}", theme, body), lay, chk


def fallback_board(vp, theme):
    W, H = vp["W"], vp["H"]
    scale = 0.5
    cols = 2 if W > H else 4
    keys = ["no-place", "no-people", "no-date", "none"]
    cw, chh = W * scale + 16, H * scale + 66
    rows = math.ceil(len(keys) / cols)
    vw, vh = cols * cw + 16, rows * chh + 40 + 4 * 14
    res = {}

    def body(o):
        note_lines(o, 12, 20, [f"#Missing-data fallbacks, {vp['name']}, {theme}, 100% font, half scale (PROPOSED rules; synthetic content)"],
                   THEMES[theme]["note"], size=11)
        for i, k in enumerate(keys):
            x, y = 12 + (i % cols) * cw, 32 + (i // cols) * chh
            lay = sheet_layout(vp, 1.0, SHEET_DATA[k])
            chk = sheet_checks(vp, lay)
            assert chk["ok"], (k, chk)
            res[k] = chk
            o.append(f'<g transform="translate({r2(x)},{r2(y)}) scale({scale})">')
            draw_sheet_frame(o, vp, theme, lay, SHEET_DATA[k], clip_id=f"fb{i}")
            o.append('</g>')
            o.append(f'<text x="{r2(x)}" y="{r2(y + H * scale + 13)}" font-size="10.5" font-weight="700" fill="{THEMES[theme]["note"]}">{k}</text>')
            for j, ln in enumerate(wrap(FALLBACK_RULES[k], 9.5, 1.0, W * scale + 8, 3)[0]):
                o.append(f'<text x="{r2(x)}" y="{r2(y + H * scale + 26 + 11 * j)}" font-size="9.5" fill="{THEMES[theme]["note"]}">{html.escape(ln)}</text>')
        note_lines(o, 12, rows * chh + 48, TAG_LINES, THEMES[theme]["note"], size=9.5, lh=12)
    return board_page(vw, vh + 8, f"Missing-data fallbacks {vp['name']} {theme}", theme, body), res


def drag_board(vp, theme):
    """Full-screen state at 1 dp = 1 px plus the sheet-visible and mid-drag frames at half scale."""
    W, H = vp["W"], vp["H"]
    kw = {"video": False}
    lay_fs = plan(vp, **kw)
    chk_fs = checks(vp, lay_fs)
    assert not any(chk_fs[k] for k in ("collisions", "outside_envelope", "in_cutout", "in_system_zone", "centre_overlap")), chk_fs
    slay = sheet_layout(vp, 1.0, SHEET_DATA["full"])
    scale = 0.5
    tw = 660.0
    notes = ([f"#Drag to full screen, {vp['name']}, {theme}: left half-scale frames, right 1:1 result",
              "A sheet visible → B mid-drag 50% → C full screen (chrome shown). Same photo throughout.",
              f'C actions, MediaActionSet order: ' + " · ".join(ACTION_LABELS[n] for n in lay_fs["actions"]),
              f'C layout: {lay_fs["layout_mode"]}; reflow level {lay_fs["level"]}; subject (lighthouse) visible {lay_fs["primary_media_proof"]["feature_visibility"][SUBJECT]:.0%}',
              f'C hit checks: collisions {len(chk_fs["collisions"]) or "none"}, outside envelope none, system zones none, centre zone clear',
              ""] + RETURN + [""] + ARBITRATION[:6] + [""] + MOTION[:4] + [""] + TAG_LINES)
    left_w = W * scale + 24
    vw = 12 + left_w + W + 24 + tw
    vh = max(H + 24, 2 * (H * scale + 40) + 40, len(notes) * 15 + 30)

    def body(o):
        t = THEMES[theme]
        o.append(f'<g transform="translate(12,12) scale({scale})">')
        data = SHEET_DATA["full"]
        draw_sheet_frame(o, vp, theme, slay, data, p=0.0, clip_id="dA")
        o.append('</g>')
        o.append(f'<text x="12" y="{r2(12 + H * scale + 14)}" font-size="11" font-weight="700" fill="{t["note"]}">A sheet visible</text>')
        y2 = 12 + H * scale + 34
        o.append(f'<g transform="translate(12,{r2(y2)}) scale({scale})">')
        draw_sheet_frame(o, vp, theme, slay, data, p=0.5, clip_id="dB")
        o.append(f'<circle cx="{r2(W * 0.5)}" cy="{r2(H * 0.45)}" r="18" fill="#FFD60A" opacity="0.6"/></g>')
        o.append(f'<text x="12" y="{r2(y2 + H * scale + 14)}" font-size="11" font-weight="700" fill="{t["note"]}">B finger down, progress 50% (sheet follows)</text>')
        o.append(f'<g transform="translate({r2(12 + left_w)},12)">')
        o.extend(mini(vp, kw, "bright" if theme == "light" else "dark", theme, 0, 0, 1.0, "", "", lay_fs)[:-2])
        o.append(f'<rect width="{W:g}" height="{H:g}" fill="none" stroke="#FF2D55" stroke-width="1"/></g>')
        o.append(f'<text x="{r2(12 + left_w)}" y="{r2(12 + H + 14)}" font-size="11" font-weight="700" fill="{t["note"]}">C full screen, chrome shown (1:1)</text>')
        note_lines(o, 12 + left_w + W + 20, 28, notes, t["note"], size=10.5, lh=13.5, head_colour="#8C9BFF" if theme == "dark" else "#2639C9")
    return board_page(vw, vh + 20, f"Drag to full screen {vp['name']} {theme}", theme, body), lay_fs, chk_fs


def selection_board(tone):
    """Ring-only selection at 1 dp = 1 px on bright or dark content, plus a 4x crop of the selected tile."""
    vp = next(v for v in VPS_CACHE if v["name"] == "portrait-gesture")
    lay = plan(vp, video=False)
    fs = lay["elements"]["filmstrip"]
    band = fs["band"]
    bg = "#FFFFFF" if tone == "bright" else "#000000"
    cur = next(t for t in fs["tiles"] if t.get("current"))
    w, h = band["width"], band["height"]
    ring = cur["ring"]
    vw, vh = math.ceil(max(w, 500) + 24), math.ceil(h + 24 + 4 * h + 140)
    bgc = (255, 255, 255) if tone == "bright" else (0, 0, 0)
    best = max(contrast((255, 255, 255), bgc), contrast((0, 0, 0), bgc))
    page = "#15161A" if tone == "dark" else "#FFFFFF"
    note = "#E6E7EC" if tone == "dark" else "#111318"
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{r2(vw):g}" height="{r2(vh):g}" viewBox="0 0 {r2(vw):g} {r2(vh):g}" font-family="Inter, Arial, sans-serif">',
         f'<title>Ring-only filmstrip selection on {tone} content at actual scale</title>', f'<rect width="{r2(vw):g}" height="{r2(vh):g}" fill="{page}"/>',
         f'<text x="12" y="18" font-size="12" font-weight="700" fill="{note}">Ring-only selection on {tone} content: 1 dp = 1 px (top), 4× crop (below)</text>']

    def strip(scale_, ox, oy, clip=None):
        g = [f'<g transform="translate({ox},{oy}) scale({scale_})">']
        if clip:
            g.append(f'<clipPath id="k{tone}"><rect x="{clip[0]}" y="{clip[1]}" width="{clip[2]}" height="{clip[3]}"/></clipPath><g clip-path="url(#k{tone})">')
        g.append(f'<rect x="0" y="0" width="{w}" height="{h}" fill="{bg}"/>')
        g.append(f'<g transform="translate({-band["left"]},{-band["top"]})">')
        for i, t in enumerate(fs["tiles"]):
            v = t["visible"]
            g.append(f'<rect x="{v["left"]}" y="{v["top"]}" width="{v["width"]}" height="{v["height"]}" rx="{TILE_R}" fill="{thumb_fill(i, t.get("current"), tone)}"/>')
            if t.get("current"):
                selected_marks(g.append, t["ring"])
        g.append('</g>')
        if clip:
            g.append('</g>')
        g.append('</g>')
        return g
    o += strip(1, 12, 30)
    cx = ring["left"] - band["left"] + ring["width"] / 2
    o += strip(4, 12 - (cx - 40) * 4, 30 + h + 20, clip=(cx - 40, 0, 80, h))
    ty = 30 + h + 20 + h * 4 + 22
    o += [f'<text x="12" y="{ty}" font-size="11" fill="{note}">Selected {fmt_r(cur["visible"])}: 2 dp white ring + 1 dp black keyline.</text>',
          f'<text x="12" y="{ty + 15}" font-size="11" fill="{note}">Neighbours alternate white/black; the selected tile follows the photo tone.</text>',
          f'<text x="12" y="{ty + 30}" font-size="11" fill="{note}">Ring or keyline vs this background: {best:.2f}:1 (COMPUTED; white ring alone {contrast((255,255,255), bgc):.2f}:1).</text>',
          f'<text x="12" y="{ty + 45}" font-size="10" fill="{note}">{"White neighbours vanish on white content by design: worst case." if tone == "bright" else "Black neighbours vanish on black content by design: worst case."}</text>',
          f'<text x="12" y="{ty + 60}" font-size="10" fill="{note}">PROPOSED geometry from generate_target.py; not a runtime capture.</text></svg>']
    return "\n".join(o) + "\n"


VPS_CACHE = []


def main():
    base = load_baseline()
    vps = viewports(base)
    SVG_DIR.mkdir(exist_ok=True)
    BOARD_DIR.mkdir(exist_ok=True)
    controls = negative_controls()
    VPS_CACHE[:] = vps
    layout_controls = layout_negative_controls()
    out = {"constants": {k: v for k, v in globals().items() if k.isupper() and isinstance(v, (int, float))},
           "sample_text": SAMPLE, "viewports": [], "legibility": legibility(), "seek_contrast": seek_contrast(), "negative_controls": controls, "layout_negative_controls": layout_controls,
           "scene_features": {k: list(v) for k, v in SCENE_FEATURES.items()},
           "sheet_contrast": sheet_contrast(), "sheet": []}
    for vp in vps:
        entry = {"viewport": {k: vp[k] for k in ("name", "kind", "source", "W", "H", "safe", "envelope", "status", "nav",
                                                  "gestures", "mandatory", "navigation_mode", "rotation", "cutouts")},
                 "scenarios": {}}
        for sname, kw in SCENARIOS:
            lay = plan(vp, **kw)
            chk = checks(vp, lay) if kw.get("chrome", True) else {}
            entry["scenarios"][sname] = {"layout": lay, "checks": chk}
        out["viewports"].append(entry)
        # Diagrams: the main photo and video variants per viewport
        for sname in ("photo", "video-long-font200", "photo-font200-longplace"):
            kw = dict(SCENARIOS)[sname]
            lay = plan(vp, **kw)
            chk = checks(vp, lay)
            title = f'PROPOSED Lapis Atlas viewer target — {vp["name"]} — {sname}'
            sub = ("Target concept, NOT a runtime capture. Insets/cutout copied from the measured frame named "
                   "below; every other rectangle is proposed.")
            svg = svg_layout(vp, lay, title, sub, legend_for(vp, lay, chk),
                             video=kw.get("video", False))
            (SVG_DIR / f'{vp["name"]}--{sname}.svg').write_text(svg)
        (SVG_DIR / f'{vp["name"]}--states.svg').write_text(states_svg(vp))
        (SVG_DIR / f'{vp["name"]}--interaction.svg').write_text(interaction_svg(vp))
        if vp["name"] in BOARD_VIEWPORTS:
            for sname in BOARD_SCENARIOS:
                entry["boards"] = []
                for fraction, suffix in ((0, "--seek0"), (0.4, ""), (1, "--seek100")):
                    kw = dict(dict(SCENARIOS)[sname], fraction=fraction)
                    lay = plan(vp, **kw)
                    els = lay["elements"]
                    proof = lay["primary_media_proof"]
                    chk = checks(vp, lay)
                    assert proof["pass"] and chk["seek_endpoints_ok"] and chk["video_gap_ok"] in (None, True) and not chk["centre_overlap"]
                    assert (chk["video_gap_ok"] is None) == ("filmstrip" not in els) and chk["band_gap_ok"] in (None, True)
                    assert not any(chk[k] for k in ("collisions", "outside_envelope", "in_cutout", "in_system_zone")), chk
                    stem = f'{vp["name"]}--{sname}{suffix}'
                    entry["boards"].append({"stem": stem, "seek": els["video-seek"], "level": lay["level"],
                                            "elapsed": els["video-elapsed"]["text"], "media": proof})
                    for tone in ("bright", "dark"):
                        (BOARD_DIR / f'{stem}--{tone}.svg').write_text(board_svg(vp, kw, tone, lay))
        entry["reach"] = reach_rows(vp)
    for vname in SHEET_VIEWPORTS:
        vp = next(v for v in vps if v["name"] == vname)
        for theme in THEMES:
            for font, key, stem in ((1.0, "full", "sheet"), (2.0, "long", "sheet-font200-long")):
                svg, lay, chk = sheet_board(vp, theme, font, key)
                (BOARD_DIR / f"{vname}--{stem}--{theme}.svg").write_text(svg)
                head = next(i for i in lay["items"] if i["kind"] == "headline")
                act = next(i for i in lay["items"] if i["kind"] == "actions")
                out["sheet"].append({"board": f"{vname}--{stem}--{theme}", "viewport": vname, "theme": theme, "font": font,
                                     "data": key, "photo": lay["photo"], "sheet": lay["sheet"],
                                     "content_height": r2(lay["content_bottom"] - lay["sheet"]["top"]),
                                     "scroll_extent": lay["scroll_extent"], "headline_lines": len(head["lines"]),
                                     "headline_truncated": head["truncated"], "action_mode": act["mode"],
                                     "hits": {n: h for n, h in lay["hits"]}, "checks": chk})
            svg, res = fallback_board(vp, theme)
            (BOARD_DIR / f"{vname}--fallbacks--{theme}.svg").write_text(svg)
            out["sheet"].append({"board": f"{vname}--fallbacks--{theme}", "viewport": vname, "theme": theme, "font": 1.0,
                                 "data": "fallbacks", "checks": {k: v["ok"] for k, v in res.items()}})
            svg, lay_fs, chk_fs = drag_board(vp, theme)
            (BOARD_DIR / f"{vname}--drag-to-full-screen--{theme}.svg").write_text(svg)
            out["sheet"].append({"board": f"{vname}--drag-to-full-screen--{theme}", "viewport": vname, "theme": theme,
                                 "font": 1.0, "data": "full-screen result", "layout_mode": lay_fs["layout_mode"],
                                 "actions": lay_fs["actions"], "subject": lay_fs["primary_media_proof"]["feature_visibility"][SUBJECT]})
    for tone in ("bright", "dark"):
        (BOARD_DIR / f"selection-ring--{tone}.svg").write_text(selection_board(tone))
    (HERE / "target-geometry.json").write_text(json.dumps(out, ensure_ascii=False) + "\n")
    write_tables(base, out)
    write_gesture_page(base, out)
    print("ok:", len(vps), "viewports,", len(SCENARIOS), "scenarios each")


def gesture_regions_dp(viewport_name):
    """Current-viewer semantic regions of the #833 frame behind a gesture viewport, px -> dp (COMPUTED)."""
    key = {"portrait-gesture": "photo/portrait/shown", "landscape-gesture": "photo/landscape/shown"}.get(viewport_name)
    if not key:
        return {}
    f = next(x for x in load_gesture_input()["frames"] if x["key"] == key)
    ppd = f["pixels_per_dp"]
    return {k: (rect(v[0] / ppd, v[1] / ppd, v[2] / ppd, v[3] / ppd) if isinstance(v, list) else v)
            for k, v in f["current_viewer_regions_px"].items()}


def write_tables(base, out):
    L = []
    a = L.append
    a("<!-- Generated by generate_target.py from measured-baseline.json; do not edit by hand. -->")
    a("")
    a("### T1. Measured insets per viewport (copied from emulator reports)")
    a("")
    a("| Viewport | Source frame | Window dp | nav mode | rotation | safeDrawing L/T/R/B | interactive-safe envelope (COMPUTED) | status | navigation | cutout rects (dp) | systemGestures | mandatory |")
    a("|---|---|---|---|---|---|---|---|---|---|---|---|")
    for e in out["viewports"]:
        v = e["viewport"]
        cuts = "; ".join(fmt_r(c) for c in v["cutouts"]) or "none"
        a(f'| {v["name"]} | {v["source"]} | {v["W"]}×{v["H"]} | {v["navigation_mode"]} | {v["rotation"]} | '
          f'{v["safe"]} | {v["envelope"]} | {v["status"]} | {v["nav"]} | {cuts} | {v["gestures"] or "NOT_RECORDED (#616 schema)"} | '
          f'{v["mandatory"] or "NOT_RECORDED"} |')
    a("")
    a("### T2. Measured current vs proposed target (photo, chrome shown, 100% font)")
    a("")
    a("| Viewport | Element | Measured current (semantic bounds, dp) | Proposed visible (dp) | Proposed hit (dp) | ≥44 |")
    a("|---|---|---|---|---|---|")
    fmap = {"portrait-3button": "photo/bright/dark/portrait/shown",
            "landscape-3button": "photo/bright/dark/landscape/shown"}
    pairs = [("back", "atlas-back"), ("top-details", "atlas-viewer-details-open"),
             ("action-share", "atlas-share-media"), ("action-edit", "atlas-edit-photo"),
             ("action-delete", "atlas-viewer-trash"),
             ("filmstrip", "atlas-filmstrip"), ("tile-0", "atlas-thumbnail-0")]
    for e in out["viewports"]:
        v = e["viewport"]
        els = e["scenarios"]["photo"]["layout"]["elements"]
        frame = base["frames"].get(fmap.get(v["name"], ""), {})
        gframe = gesture_regions_dp(v["name"])
        for el, tag in pairs:
            m = frame.get("regions_dp", {}).get(tag) if frame else gframe.get(tag)
            mtxt = fmt_r(m) if isinstance(m, dict) else (m or "— (computed viewport)")
            if el == "filmstrip":
                pv, ph = fmt_r(els["filmstrip"]["band"]), "band = touch region"
                ok = "band ✓"
            elif el == "tile-0":
                t = els["filmstrip"]["tiles"][0]
                pv, ph = fmt_r(t["visible"]), fmt_r(t["hit"])
                ok = "✓" if t["hit"]["width"] >= 48 and t["hit"]["height"] >= 48 else "✗"
            else:
                pv = fmt_r(els[el]["visible"]) if "visible" in els[el] else ("inside top pill" if el.startswith("top-") else "inside action pill")
                ph = fmt_r(els[el]["hit"])
                ok = "✓" if els[el]["hit"]["width"] >= 44 and els[el]["hit"]["height"] >= 44 else "✗"
            a(f'| {v["name"]} | {el} | {mtxt} | {pv} | {ph} | {ok} |')
    a("")
    a("### T3. Per-scenario checks (every viewport × scenario)")
    a("")
    a("| Viewport | Scenario | Reflow level | Metadata mode | Unobstructed media W×H / area dp² | Scene features (subject; need subject + ≥ 3 others = 4 of 6) | Video gap to strip dp (≥8) | Hit collisions | Outside safe | Outside envelope | Over cutout | <44 dp (non-tile) | Over back-gesture zone | In mandatory zone | Seek endpoints in hit, clear of zones | Notes |")
    a("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
    for e in out["viewports"]:
        v = e["viewport"]
        for sname, s in e["scenarios"].items():
            lay, chk = s["layout"], s["checks"]
            if not chk:
                a(f'| {v["name"]} | {sname} | — | — | full screen | context only | — | — | — | — | — | — | — | — | — | {"; ".join(lay["notes"])} |')
                continue
            md = lay["elements"].get("metadata", {}).get("mode", "none (no date)")
            vg = lay["elements"].get("video-gap-to-strip", "—")
            mp = lay["primary_media_proof"]
            media = f'{mp["unobstructed_width"]}×{mp["unobstructed_height"]} / {mp["unobstructed_area"]}'
            non_tile = [x for x in chk["under_44"] if "tile" not in x]
            feat = (f'{mp["discernible_features"]}/{mp["feature_count"]} ({"subject ✓" if mp["subject_visible"] else "subject ✗"}) '
                    f'{"PASS" if mp["pass"] else "**FAIL**"}')
            seek_ok = {None: "—", True: "✓", False: "**✗**"}[chk["seek_endpoints_ok"]]
            a(f'| {v["name"]} | {sname} | {lay["level"]} | {md} | {media} | {feat} | {vg} | '
              f'{len(chk["collisions"]) or "0"} | {", ".join(chk["outside_safe"]) or "0"} | '
              f'{", ".join(chk["outside_envelope"]) or "0"} | '
              f'{", ".join(chk["in_cutout"]) or "0"} | {", ".join(non_tile) or "0"} | '
              f'{len(chk["gesture_side_overlap"]) if v["navigation_mode"] == "2" else "n/a (3-button)"} | '
              f'{", ".join(chk["in_mandatory_zone"]) or "0"} | {seek_ok} | {"; ".join(lay["notes"]) or ""} |')
    a("")
    a("### T6. Media-dominance proof (chrome shown; per scene feature, fraction of its box not under chrome)")
    a("")
    a(f"A feature is *discernible* when at least **{int(FEATURE_MIN_VISIBLE * 100)}%** of its box is not under chrome that covers "
      f"at least {int(OCCLUDER_MIN_ALPHA * 100)}% (pills, slab/rail, filmstrip tiles with the selection ring, the 60% metadata and label fields, "
      "play, 8 dp seek backing with 16 dp thumb). The 35% top scrim dims but does not count as covering. Visibility is sampled on a "
      f"{GRID:g} dp grid inside each feature box, boxes come from the same numbers that draw the scene. The proof "
      f"**passes** when the subject (lighthouse) is discernible and so are at least **{FEATURES_REQUIRED - 1} of the other 5** features (**{FEATURES_REQUIRED} of 6 in total**, subject included); otherwise the "
      "generator tries the next reflow rung (level 1 action rail, level 2 rail + 48 dp peek filmstrip) and, if none passes, "
      "reports the best rung as **FAIL**. Hidden chrome is context only and never counts.")
    a("")
    names = sorted(next(iter(out["viewports"][0]["scenarios"].values()))["layout"]["primary_media_proof"]["feature_visibility"])
    a("| Viewport | Scenario | Level | " + " | ".join(names) + " | Result |")
    a("|---|---|---|" + "---|" * len(names) + "---|")
    for e in out["viewports"]:
        for sname in ("photo", "photo-font200-longplace", "video-long", "video-long-font200"):
            lay = e["scenarios"][sname]["layout"]
            mp = lay["primary_media_proof"]
            cells = " | ".join(f'{mp["feature_visibility"][n] * 100:.0f}%' for n in names)
            tried = "; ".join(f'L{t["level"]} {t["features"]}/6{"" if t["subject"] else " no subject"}' for t in lay.get("ladder", []))
            a(f'| {e["viewport"]["name"]} | {sname} | {lay["level"]} | {cells} | '
              f'{mp["discernible_features"]}/6 {"PASS" if mp["pass"] else "**FAIL**"} (ladder {tried}) |')
    a("")
    a("Negative controls (832×384 scene, same measurement): the proof can fail.")
    a("")
    a("| Case | Features | Subject | Result |")
    a("|---|---|---|---|")
    for c in out["negative_controls"]:
        a(f'| {c["case"]} | {c["features"]}/6 | {"✓" if c["subject"] else "✗"} | {"PASS" if c["pass"] else "FAIL (expected)"} |')
    a("")
    a("### T5. One-handed reach (video, chrome shown; centre y of each hit)")
    a("")
    a("| Viewport | Control | Centre y dp | Zone |")
    a("|---|---|---|---|")
    for e in out["viewports"]:
        for name, cy, zone in e["reach"]:
            a(f'| {e["viewport"]["name"]} | {name} | {cy} | {zone} |')
    a("")
    a("### T4. Legibility (WCAG contrast ratios, computed)")
    a("")
    a("Explicit IEC sRGB linearization: `c/12.92` at `c <= 0.04045`, otherwise `((c+0.055)/1.055)^2.4`; luminance uses 0.2126/0.7152/0.0722. Selected-mark contrast is the stronger visible member of each adjacent fill/keyline pair; worst cases are reported below.")
    a("")
    a("| Background | Ink on 35% scrim | Ink on 60% local scrim | Icon on top pill | White icon on lapis slab | Slab vs photo | White ring vs photo | Ring + black keyline |")
    a("|---|---|---|---|---|---|---|---|")
    for row in out["legibility"]:
        a(f'| {row["background"]} | {row["metadata_text_on_35pct_scrim"]} | {row["metadata_text_on_60pct_local_scrim"]} | '
          f'{row["icon_on_top_pill"]} | {row["icon_on_lapis_slab"]} | {row["slab_vs_background"]} | '
          f'{row["white_ring_vs_background"]} | {row["ring_with_black_keyline_vs_background"]} |')
    a("")
    a(f'Worst metadata contrast on the required 60% local scrim: **{min(r["metadata_text_on_60pct_local_scrim"] for r in out["legibility"])}:1** (PASS ≥ 4.5:1). Worst selected ring/keyline: **{min(r["ring_with_black_keyline_vs_background"] for r in out["legibility"])}:1**.')
    a("")
    a("### Seek on bright and dark media")
    a("")
    a("The opaque black backing and thumb rim separate every fill from the scene and each other. "
      "For each sRGB channel use round(α × fill + (1 − α) × black), then T4 luminance and (L + 0.05) / 0.05. "
      "Ratios apply to the solid interiors, excluding antialiased edges.")
    a("")
    a("| Part | Fill | α | Adjacent | Composite | Contrast (≥3:1) |")
    a("|---|---|---|---|---|---|")
    for row in out["seek_contrast"]:
        a('| {part} | {fill} | {alpha} | {adjacent} | {composite} | {ratio}:1 |'.format(**row))
    a("")
    a("All boards use 48 dp minimum hits and a 12 dp video-to-strip gap. Segment lengths run to the thumb centre. A dash means the segment is absent.")
    a("")
    a("| Long video 200% | Seek | Elapsed | Played / unplayed dp | Level | Subject visible | Features | Boards |")
    a("|---|---|---|---|---|---|---|---|")
    for entry in out["viewports"]:
        for board in entry.get("boards", []):
            seek, mp = board["seek"], board["media"]
            widths = " / ".join(str(seek[k]["width"]) if seek[k] else "—" for k in ("played", "unplayed"))
            links = " · ".join(f'[{tone}](boards/{board["stem"]}--{tone}.png)' for tone in ("bright", "dark"))
            a(f'| {entry["viewport"]["name"]} | {seek["fraction"]:.0%} | {board["elapsed"]} | {widths} | '
              f'{board["level"]} | {mp["feature_visibility"][SUBJECT]:.0%} | {mp["discernible_features"]}/6 | {links} |')
    a("")
    a("### T3b. Visible-layout checks (replaces the unconditional stacked-strip gap rule)")
    a("")
    a("A check applies only to parts the layout actually shows. **Stacked** (portrait): the 12 dp video-row ↔ strip gap must be ≥ 8 dp. "
      "**Side-by-side** (landscape, one bottom band): the slab sits right of the transport or strip with a horizontal gap ≥ 8 dp, and "
      f"transport and strip stay out of the image-centre zone (the middle {int(CENTRE_ZONE_FRAC * 200)}% × {int(CENTRE_ZONE_FRAC * 200)}% of the window). "
      "When the strip would reach the centre zone, fit fewer than 3 tiles or leave no clear band under the top chrome it is **hidden**, "
      "and no strip gap is asserted. Subject occlusion is 1 − visibility of the lighthouse box under 60%+ chrome (COMPUTED, 1 dp grid).")
    a("")
    a("| Viewport | Scenario | Layout | Strip | Video ↔ strip gap dp (≥8) | Left cluster ↔ slab gap dp (≥8) | Centre-zone overlaps | Same bottom row | Subject occluded | Features | Collisions |")
    a("|---|---|---|---|---|---|---|---|---|---|---|")
    for e in out["viewports"]:
        for sname in ("photo", "photo-font200-longplace", "video-long", "video-long-font200"):
            lay, chk = e["scenarios"][sname]["layout"], e["scenarios"][sname]["checks"]
            mp = lay["primary_media_proof"]
            vg = lay["elements"].get("video-gap-to-strip")
            vgt = "n/a (no video)" if "video-seek" not in lay["elements"] else (f"{vg} ✓" if vg is not None and vg >= 8 else "n/a (strip hidden)")
            bg = chk.get("band_gap")
            row = {None: "n/a", True: "✓", False: "**✗**"}[chk.get("band_one_row")] if "band_one_row" in chk else "n/a (stacked)"
            a(f'| {e["viewport"]["name"]} | {sname} | {chk["layout_mode"]} | {"shown" if chk["strip_visible"] else "hidden"} | {vgt} | '
              f'{(str(bg) + " ✓") if bg is not None and chk["band_gap_ok"] else ("n/a (stacked)" if bg is None else "**✗**")} | '
              f'{", ".join(chk["centre_overlap"]) or "none"} | {row} | {1 - mp["feature_visibility"][SUBJECT]:.0%} | '
              f'{mp["discernible_features"]}/6 | {len(chk["collisions"]) or "0"} |')
    a("")
    a("Negative controls for these layout checks (mutated copies of the 832×384 gesture long-video 200% layout; each check must fire):")
    a("")
    a("| Mutation | Check | Fired |")
    a("|---|---|---|")
    for c in out["layout_negative_controls"]:
        a(f'| {c["case"]} | {c["check"]} | {"✓ fired" if c["fired"] else "**✗ did not fire**"} |')
    a("")
    a("### T7. Editorial details sheet and drag to full screen (PROPOSED metrics, ESTIMATED text widths)")
    a("")
    a("Sheet geometry, wrapped text lines and hits come from `sheet_layout()`. The photo sits below the top control row, so chrome covers 0% of it. "
      "Hits count as reachable when they end above the bottom mandatory-gesture edge; the rest scroll into view. No runtime observation backs any number here.")
    a("")
    a("| Board | Font | Data | Photo dp | Sheet dp | Content dp (est.) | Scroll extent dp | Headline lines | Actions | Reachable hits | Below reach (scroll) | <48 | Outside envelope | System zones | Collisions | Photo occluded |")
    a("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
    for r in out["sheet"]:
        if "hits" not in r:
            continue
        c = r["checks"]
        a(f'| [{r["board"]}](boards/{r["board"]}.png) | {r["font"] * 100:.0f}% | {r["data"]} | {fmt_r(r["photo"])} | {fmt_r(r["sheet"])} | '
          f'{r["content_height"]} | {r["scroll_extent"]} | {r["headline_lines"]}{"+…" if r["headline_truncated"] else ""} | {r["action_mode"]} | '
          f'{c["reachable"]} | {len(c["below_reach"])} | {len(c["under_48"]) or "0"} | {len(c["outside_envelope"]) or "0"} | '
          f'{len(c["in_system_zone"]) or "0"} | {len(c["collisions"]) or "0"} | {c["photo_occlusion"]:.0%} |')
    a("")
    a("| Other sheet boards | Result |")
    a("|---|---|")
    for r in out["sheet"]:
        if r["data"] == "fallbacks":
            a(f'| [{r["board"]}](boards/{r["board"]}.png) | no-place, no-people, no-date and none all pass the same hit checks: {all(r["checks"].values())} |')
        elif "hits" not in r:
            a(f'| [{r["board"]}](boards/{r["board"]}.png) | full screen {r["layout_mode"]}; actions {", ".join(ACTION_LABELS[n] for n in r["actions"])}; lighthouse {r["subject"]:.0%} visible |')
    a("")
    a("**Sheet text contrast (COMPUTED, WCAG, ≥ 4.5:1 asserted):**")
    a("")
    a("| Theme | Ground | 12.5 sp date/time (brand-text) | Headline ink | Secondary ink | Rule line vs ground (non-text) |")
    a("|---|---|---|---|---|---|")
    for c in out["sheet_contrast"]:
        a(f'| {c["theme"]} | {c["ground"]} | {c["date_brand_text"]}:1 | {c["headline_ink"]}:1 | {c["secondary_ink"]}:1 | {c["rule_vs_ground"]}:1 |')
    a("")
    a("### Ring-only selection at actual scale")
    a("")
    a("[bright](boards/selection-ring--bright.png) · [dark](boards/selection-ring--dark.png): 1 dp = 1 px strip and a 4× crop; "
      "the selected tile has a 2 dp white ring and a 1 dp black keyline and nothing above it. Contrast of the stronger of ring or keyline is in T4 (21.00:1 on both extremes).")
    a("")
    (HERE / "tables.md").write_text("\n".join(L) + "\n")


def write_gesture_page(base, out):
    gin = load_gesture_input()
    prov = gin["provenance"]
    vps = {e["viewport"]["name"]: e for e in out["viewports"]}
    L = ["# Gesture navigation: measured insets and target checks (#905 / #833)", "",
         "<!-- Generated by generate_target.py from gesture-833-input.json and measured-baseline.json; do not edit by hand. -->", ""]
    a = L.append
    a("## Provenance and classification")
    a("")
    a(f'Source: [`gesture-833-input.json`](gesture-833-input.json), copied from the isolated #{prov["issue"]} gesture proof '
      f'([report]({prov["report_url"]}), git blob `{prov["report_git_blob_sha"]}`), '
      f'[run {prov["run_id"]}](https://github.com/LPStruiksma/atlas-gallery/actions/runs/{prov["run_id"]}), '
      f'evidence head `{prov["head_sha"]}`. Environment: {prov["environment"]}.')
    a("")
    a("| Tag | Meaning here |")
    a("|---|---|")
    a("| **MEASURED** | Insets, cutout and current-viewer semantic bounds of the *current* viewer (`GalleryViewer`) in the #833 frames, `navigation_mode=2`, in px at 2.8125 px/dp. |")
    a("| **COMPUTED** | px → dp, the interactive-safe envelope (below), every check and verdict in this folder. |")
    a("| **PROPOSED** | Every target rectangle, reflow rung and interaction rule. Never measured. |")
    a("")
    a("The three-button baseline (#616, `navigation_mode=0`) is unchanged and still the source of the `*-3button` viewports. "
      "The #833 frames are an independent second measurement of the same S24 display rule (1080×2340 px, 450 dpi); nothing is "
      "transplanted from one to the other. Origins agree (window top-left, px). Left/right system Back zones come from "
      "`systemGestures`, not from `mandatorySystemGestures` (which has no side value), as recorded in the input.")
    a("")
    a("## Measured (current viewer)")
    a("")
    a("| Frame key | rotation | window px | systemGestures L/T/R/B px | mandatorySystemGestures px | safeDrawing px | cutout px |")
    a("|---|---|---|---|---|---|---|")
    for f in gin["frames"]:
        i = f["android_insets_px"]
        a(f'| `{f["key"]}` | {f["rotation"]} | {f["window_px"][0]}×{f["window_px"][1]} | {i["systemGestures"]} | '
          f'{i["mandatorySystemGestures"]} | {f["compose_safeDrawing_px"]} | {f["cutout_rects_px"]} |')
    a("")
    a("The same in dp (÷ 2.8125, COMPUTED) is in [tables.md T1](tables.md) for the two frames the generator renders "
      "(`portrait-gesture`, `landscape-gesture`). The `photo/portrait/hidden` and `video/portrait/*` frames repeat the "
      "portrait gesture values: in the measured portrait frames hiding chrome removes the status and navigation bars from "
      "safeDrawing but **not** the gesture or mandatory regions. Rotation 1 hidden was not captured.")
    a("")
    a("## Interactive-safe envelope (COMPUTED, drives the target)")
    a("")
    a("The target never asks the system to exclude an edge. Every primary control and every drag (back, top actions, "
      "play, seek including both thumb endpoints, the filmstrip band, the slab or rail) stays inside "
      "`max(safeDrawing, systemGestures side, mandatory edge)` on all four edges, and outside the cutout:")
    a("")
    a("| Viewport | safeDrawing L/T/R/B dp | envelope L/T/R/B dp |")
    a("|---|---|---|")
    for name in ("portrait-gesture", "landscape-gesture", "landscape-narrow-gesture-computed"):
        v = vps[name]["viewport"]
        a(f'| {name} | {v["safe"]} | {v["envelope"]} |')
    a("")
    a("## Target on the gesture insets")
    a("")
    a("| Viewport | Scenario | Reflow level | Free media band | Scene features | Video gap (≥8) | Hit collisions | Outside envelope | Over cutout | In any system zone | Seek endpoints OK |")
    a("|---|---|---|---|---|---|---|---|---|---|---|")
    for name in ("portrait-gesture", "landscape-gesture", "landscape-narrow-gesture-computed"):
        for sname, s_ in vps[name]["scenarios"].items():
            chk = s_["checks"]
            if not chk:
                continue
            lay = s_["layout"]
            mp = lay["primary_media_proof"]
            seek_ok = {None: "—", True: "✓", False: "**✗**"}[chk["seek_endpoints_ok"]]
            a(f'| {name} | {sname} | {lay["level"]} | {lay["free_media_band"]} | '
              f'{mp["discernible_features"]}/6 {"PASS" if mp["pass"] else "**FAIL**"} | '
              f'{lay["elements"].get("video-gap-to-strip", "—")} | {len(chk["collisions"])} | '
              f'{", ".join(chk["outside_envelope"]) or "0"} | {", ".join(chk["in_cutout"]) or "0"} | '
              f'{"; ".join(chk["in_system_zone"]) or "0"} | {seek_ok} |')
    a("")
    a("Reading the system-zone column: **0** means no semantic hit rectangle intersects a side back-gesture zone or any "
      "of the four mandatory-gesture edges in that frame, so back, home, status-shade and bar-reveal gestures cannot "
      "collide with a control or a drag, and no exclusion request is relied on. Back sits at "
      "x = envelope-left + 8 dp (portrait 37.9 dp), clear of the 29.9 dp back zone; the top row starts below the "
      "55.8 dp mandatory-top edge in portrait.")
    a("")
    a("Diagrams: `svg/portrait-gesture--*.svg`, `svg/landscape-gesture--*.svg`, `svg/landscape-narrow-gesture-computed--*.svg`; "
      "composed 1 dp = 1 px boards for the C1 case in [`boards/`](boards/).")
    a("")
    a("## Still UNKNOWN or unverified (downstream exact-head implementation gates)")
    a("")
    a("- **Physical Galaxy S24+** and One UI gesture settings (gesture hint on/off, sensitivity, 3rd-party launchers): "
      "UNKNOWN. The #833 frames come from a GitHub-hosted API 35 emulator with the S24 display rule.")
    a("- **Target gesture safety, home/back/drag behaviour:** UNVERIFIED. Measurements describe the *current* viewer; "
      "the target is a model. The implementation must capture the real viewer under gesture navigation, portrait and rotation 1, "
      "with taps and drags exercised at the envelope edges.")
    a("- **Rotation 270** (cutout on the right): no frame exists; the model is inset-driven but not drawn. UNKNOWN.")
    a("- **Spoken TalkBack** output: NOT_CAPTURED.")
    a("- **Long video and codec-error runtime, loading and error frames:** NOT_CAPTURED; the long-duration boards are synthetic static evidence.")
    a("- **640×360 dp narrow landscape** with gesture navigation (`landscape-narrow-gesture-computed`) is COMPUTED from the 832×384 insets: no device measured it.")
    a("- Text widths use a 0.58 em estimate; the implementation must measure real text.")
    (HERE / "GESTURE_NAV.md").write_text("\n".join(L) + "\n")


if __name__ == "__main__":
    main()
