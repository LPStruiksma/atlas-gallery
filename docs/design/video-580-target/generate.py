#!/usr/bin/env python3
"""VIDEO-1T2 (#1068): boards and tables for playback speed, hold for 2x and double-tap seek.

    python3 docs/design/video-580-target/generate.py            # svg/*.svg, geometry.json, tables.md
    node docs/design/video-580-target/render.mjs                # boards/*.jpg, one per SVG
    python3 docs/design/video-580-target/verify.py --check

Every control of the viewer comes from the approved #142 pack: positions from its target-geometry.json,
the sheet from its own `sheet_layout` rule (needed for 640x360, which #142 did not draw with a sheet).
This file adds only what #580 adds: two marks, the speed rows, the gesture zones and the frame strip in a hold.
Python standard library only. `--glyphs <font.ttf>` refreshes funnel-glyphs.json and needs fontTools.
"""
import json
import pathlib
import sys

sys.dont_write_bytecode = True
HERE = pathlib.Path(__file__).resolve().parent
VIEWER = HERE.parent / "viewer-142-target"
sys.path.insert(0, str(VIEWER))
import generate_target as viewer  # noqa: E402  the approved #142 generator, used for its sheet rule and More order

APPROVED = json.loads((VIEWER / "target-geometry.json").read_text())
K = APPROVED["constants"]
GLYPHS = json.loads((HERE / "funnel-glyphs.json").read_text()) if (HERE / "funnel-glyphs.json").exists() else None

# Boards use the gesture-navigation viewports (measured in #833): the strictest edges. verify.py also runs the
# same rules on the three-button viewports, which are not drawn.
VIEWPORTS = {"portrait": "portrait-gesture", "landscape": "landscape-gesture",
             "narrow": "landscape-narrow-gesture-computed"}
THREE_BUTTON = {"portrait": "portrait-3button", "landscape": "landscape-3button",
                "narrow": "landscape-narrow-computed"}
STATES = ["playing", "hidden", "more", "speed-sheet", "hold-2x", "seek-back", "seek-forward", "frame-strip"]
SHEET_STATES = ("more", "speed-sheet")
NO_CONTROLS = ("hidden", "hold-2x", "seek-forward")   # states drawn without the viewer controls
FONTS = (1.0, 2.0)
SCENARIO = {1.0: "video-long", 2.0: "video-long-font200"}   # #142's stress case: a 1:23:45 video

# Unknown at Samsung, chosen for Atlas. Three rows of three: slower, around normal, faster.
SPEEDS = ["0.25×", "0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×", "3×", "4×"]
CURRENT_SPEED = "1×"
SIDE, MIDDLE = 0.35, 0.30       # double-tap zones, as shares of the width inside the gesture edges
SEEK_S, HOLD, MARK_MS = 10, "2×", 600
ROW_H, CELL_H = 56.0, 48.0      # sheet row and speed cell at 100% text
MARK_GLYPH = 22.0

# QUIET_FRAME.md and EDITORIAL.md (Editorial wins); verify.py compares these with both tables.
TOKENS = {
    "light": {"ground": "#FBFBF8", "rule": "#E3E4EC", "ink": "#0E1030", "ink-secondary": "#5A5F7A",
              "brand-text": "#2639C9", "brand-fill": "#2639C9", "on-brand": "#FFFFFF", "surface": "#F2F3F8"},
    "dark": {"ground": "#000000", "rule": "#24263A", "ink": "#F2F3F8", "ink-secondary": "#9AA0B8",
             "brand-text": "#8C9BFF", "brand-fill": "#3448E0", "on-brand": "#FFFFFF", "surface": "#14152A"},
}
D, L = TOKENS["dark"], TOKENS["light"]
BLACK = D["ground"]             # viewer ground, and the black behind text and the seek line

# Craft bar 2: the words match the picture (dusk at sea), in #142's boxes.
DATE, TIME, PLACE = "20 November 2026", "16:32", "Zandvoort"
ELAPSED, AFTER_BACK, DURATION = "0:33:30", "0:33:20", "1:23:45"


# ---------------------------------------------------------------- geometry
def n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def box(l, t, r, b):
    return [round(l, 2), round(t, 2), round(r, 2), round(b, 2)]


def of(d):
    return box(d["left"], d["top"], d["right"], d["bottom"])


def grow(r, x, y):
    return box(r[0] - x, r[1] - y, r[2] + x, r[3] + y)


def overlap(a, b):
    """Overlap area in square dp."""
    return max(0.0, min(a[2], b[2]) - max(a[0], b[0])) * max(0.0, min(a[3], b[3]) - max(a[1], b[1]))


def fit(aspect, into):
    """The picture, whole, centred in `into` (width / height = aspect)."""
    w = min(into[2] - into[0], (into[3] - into[1]) * aspect)
    cx, cy = (into[0] + into[2]) / 2, (into[1] + into[3]) / 2
    return box(cx - w / 2, cy - w / aspect / 2, cx + w / 2, cy + w / aspect / 2)


def text_w(text, sp, weight=400):
    g = GLYPHS["weights"][str(weight)]
    return sum(g[c][0] for c in text) * sp / GLYPHS["unitsPerEm"]


def approved(name):
    return next(v for v in APPROVED["viewports"] if v["viewport"]["name"] == name)


def subject(pic, boat=0.40):
    """The sailing boat's box in the picture, from the numbers `scene` draws it with."""
    w, h = pic[2] - pic[0], pic[3] - pic[1]
    u = min(w, h) * 0.30
    x, y = pic[0] + w * boat, pic[1] + h * 0.56 + h * 0.055
    return box(x - 0.42 * u, y - 1.18 * u, x + 0.42 * u, y + 0.02 * u)


def seek_mark(vp, side, f, top, bottom, middle_y):
    label = ("−" if side == "back" else "+") + f"{SEEK_S} s"
    w = max(64.0, text_w(label, 15 * f, 600) + 24)
    h = 8 + MARK_GLYPH + 2 + 22 * f + 8
    l, _, r, _ = vp["envelope"]
    width = vp["W"] - l - r
    cx = l + width * (SIDE / 2 if side == "back" else 1 - SIDE / 2)
    y = max(top + 8, min(middle_y - h / 2, bottom - 8 - h))
    return box(cx - w / 2, y, cx + w / 2, y + h), label


def build(viewport, state, f):
    """One screen: every rectangle in dp. `targets` take touches, `visible` cover the picture (60% opaque or more)."""
    src = approved(viewport)
    vp, W, H = src["viewport"], src["viewport"]["W"], src["viewport"]["H"]
    e = src["scenarios"][SCENARIO[f]]["layout"]["elements"]
    l, t, r, b = vp["envelope"]
    aspect = 9 / 16 if H > W else 16 / 9
    pic = fit(aspect, [0, 0, W, H])
    m = {"window": [W, H], "picture": pic, "targets": {}, "visible": {}, "marks": {}, "zones": {}, "sheet": None}
    T, V = m["targets"], m["visible"]

    # The top pill without "Find this person": the app offers that on photos only.
    top = {"back": of(e["back"]["hit"]), "find-similar": of(e["top-find-similar"]["hit"]),
           "details": of(e["top-details"]["hit"])}
    group = box(top["find-similar"][0] + K["PAD"], e["top-group"]["visible"]["top"],
                e["top-group"]["visible"]["right"], e["top-group"]["visible"]["bottom"])
    lab = [grow(of(e[k]["box"]), 4, 0) for k in ("video-elapsed", "video-duration")]
    strip = e.get("filmstrip")
    low = [e["video-play"]["hit"]["top"], lab[0][1]] + ([strip["band"]["top"]] if strip else [])
    field = grow(of(e["metadata"]["box"]), K["METADATA_SCRIM_PAD_X"], K["METADATA_SCRIM_PAD_Y"])
    bounds = (max(top["back"][3], field[3]), min(low))      # free height between the controls when shown

    def zones(y0, y1):
        x = [l, l + (W - l - r) * SIDE, l + (W - l - r) * (SIDE + MIDDLE), W - r]
        for i, name in enumerate(("back-10-s", "zoom", "forward-10-s")):
            m["zones"][name] = box(x[i], y0, x[i + 1], y1)

    if state in SHEET_STATES:
        sheet_state(m, vp, state, f, aspect)
        return m
    if state in NO_CONTROLS:
        zones(t, H - b)
    else:
        zones(top["back"][3] + 8, min(low) - 8)
        T.update(top)
        V["back"], V["top-pill"], V["date"] = of(e["back"]["visible"]), group, field
        for a in ("share", "save-frame", "add-to-album", "delete", "more"):
            T[a] = of(e["action-" + a]["hit"])
        V["slab"] = of(e["action-pill"]["visible"])
        T["play-pause"], V["play-pause"] = of(e["video-play"]["hit"]), of(e["video-play"]["visible"])
        V["elapsed"], V["duration"] = lab
        seek = e["video-seek"]
        if state == "frame-strip":
            home = "filmstrip" if strip else "seek bar"
            band = of(strip["band"]) if strip else of(seek["hit"])
            th = K["TILE_H"] if strip else 40.0
            tw = round(K["TILE_W"] * th / K["TILE_H"], 2)
            cy = (band[1] + band[3]) / 2
            T["frame-strip"] = band
            V["frame-strip"] = box(band[0], cy - th / 2 - 3, band[2], cy + th / 2 + 3)
            m["frames"] = {"home": home, "tile": [tw, th], "line_x": round((band[0] + band[2]) / 2, 2)}
        if state != "frame-strip" or strip:
            T["seek"], V["seek"] = of(seek["hit"]), of(seek["backing"])
        if strip and state != "frame-strip":
            for i, tile in enumerate(strip["tiles"]):
                T[f"tile-{i}"], V[f"tile-{i}"] = of(tile["hit"]), of(tile.get("ring") or tile["visible"])
    if state == "hold-2x":
        h = max(K["TOP_PILL"], 22 * f + 8)
        w = 14 + MARK_GLYPH + 6 + text_w(HOLD, 15 * f, 600) + 16
        m["marks"]["hold"] = {"box": box(W / 2 - w / 2, t + 8, W / 2 + w / 2, t + 8 + h), "text": HOLD}
    if state.startswith("seek-"):
        r_, label = seek_mark(vp, state[5:], f, *bounds, H / 2)
        m["marks"]["seek"] = {"box": r_, "text": label}
    for name, mark in m["marks"].items():
        V["mark-" + name] = mark["box"]
    return m


def sheet_state(m, vp, state, f, aspect):
    """More, in #142's sheet place: below the picture in portrait, on the right in landscape. The picture stays whole."""
    lay = viewer.sheet_layout(vp, f, viewer.SHEET_DATA["none"])
    m["picture"] = fit(aspect, of(lay["photo"]))
    m["sheet"] = of(lay["sheet"])
    hits = dict(lay["hits"])
    T, V = m["targets"], m["visible"]
    T["back"], T["find-similar"], T["details"] = (of(hits[k]) for k in ("back", "top-find-similar", "top-details"))
    T["sheet-handle"] = of(hits["sheet-handle"])
    V["back"] = grow(T["back"], -K["PAD"], -K["PAD"])
    V["top-pill"] = box(T["find-similar"][0] + K["PAD"], lay["top_group"]["top"], lay["top_group"]["right"],
                        lay["top_group"]["bottom"])
    left, right, end, y = lay["left"], lay["right"], lay["view_bottom"], T["sheet-handle"][3]
    line = 20 * f
    # At 200% text in the 300 dp sheet an icon and "Playback speed" do not fit on one line: the icons give way, not the name.
    indent = m["indent"] = 36 if 36 + text_w("Playback speed", 15 * f, 600) + 26 <= right - left else 0
    rows = m["rows"] = []

    def row(key, name, value=None):
        nonlocal y
        room = right - left - indent - 26 - (text_w(value, 14 * f) + 12 if value else 0)
        two = value is not None and text_w(name, 15 * f, 600 if key == "playback-speed" else 400) > room
        h = max(ROW_H, line * 2 + 7 if two else line + 16)
        rows.append({"key": key, "text": name, "value": value, "two_lines": two, "box": box(left, y, right, y + h)})
        y += h

    row("playback-speed", "Playback speed", CURRENT_SPEED if state == "more" else None)
    if state == "speed-sheet":
        w, h = (right - left) / 3, max(CELL_H, line + 16)
        m["speeds"] = [{"text": s, "box": box(left + i % 3 * w, y + i // 3 * h, left + (i % 3 + 1) * w, y + (i // 3 + 1) * h)}
                       for i, s in enumerate(SPEEDS)]
        y += 3 * h + 4
    for name in viewer.MORE_ACTIONS["video"]:
        row(name.lower().replace(" ", "-"), name)
    for item in rows + m.get("speeds", []):
        key = item.get("key") or "speed-" + item["text"]
        item["in_view"] = item["box"][3] <= end + 0.01
        if item["in_view"]:
            T["row-" + key if "key" in item else key] = item["box"]
    m["reach"], m["scroll"] = round(end, 2), round(max(0.0, y - end), 2)
    if m["scroll"]:     # today's More cue (ViewerMoreScrollCue), slimmer: the thumb is as long as the part in view; takes no touch
        top, x, track = T["sheet-handle"][3] + 8, right + 9, end - T["sheet-handle"][3] - 16
        thumb = track * (end - top + 8) / (y - top + 8)
        m["cue"] = {"track": box(x - 1, top, x + 1, top + track), "thumb": box(x - 1.5, top, x + 1.5, top + thumb)}


def model():
    out = {"schema": "atlas-video580-target/2",
           "source": "../viewer-142-target/target-geometry.json (approved #142 target)",
           "units": "dp, [left, top, right, bottom], origin top left of the window",
           "status": {"measured": "gesture edges and cutouts (#833, emulator)", "proposed": "every other number",
                      "unknown_until_android": ["Funnel Sans line breaks on a phone", "sound and smoothness at 3x and 4x",
                                                "spoken TalkBack", "real S24+ gesture edges"]},
           "speeds": {"values": SPEEDS, "source": "unknown at Samsung, chosen for Atlas"},
           "zones": {"side": SIDE, "middle": MIDDLE, "seek_s": SEEK_S, "mark_ms": MARK_MS}, "viewports": {}}
    for v, src in VIEWPORTS.items():
        vp = approved(src)["viewport"]
        out["viewports"][v] = {"approved_viewport": src, "edges": vp["envelope"], "cutouts": [of(c) for c in vp["cutouts"]],
                               "states": {s: {f"{f:.0%}": build(src, s, f) for f in FONTS} for s in STATES}}
    return out


# ---------------------------------------------------------------- colour
def rgb(h):
    return tuple(int(h[i:i + 2], 16) for i in (1, 3, 5))


def contrast(a, b):
    """WCAG ratio; #142's own colour functions."""
    return round(viewer.contrast(a, b), 2)


WHITE = (255, 255, 255)


def contrasts():
    """(what, ink, on, ratio, minimum). Over the picture the worst case is a white frame of video."""
    over = viewer.over
    dark_field = over(rgb(BLACK), K["METADATA_SCRIM_ALPHA"], WHITE)
    pill = over(rgb(D["surface"]), K["PILL_ALPHA"], WHITE)
    rows = [("date, place, elapsed and total time", D["ink"], "60% black over white video", rgb(D["ink"]), dark_field, 4.5),
            ("2× and 10 s marks", D["ink"], "80% dark surface over white video", rgb(D["ink"]), pill, 4.5),
            ("Back, Find similar, Details, Pause icons", D["ink"], "80% dark surface over white video", rgb(D["ink"]), pill, 3),
            ("action icons", D["on-brand"], "slab, brand-fill dark", WHITE, rgb(D["brand-fill"]), 3),
            ("seek line, played", D["brand-text"], "its black backing", rgb(D["brand-text"]), rgb(BLACK), 3),
            ("seek line, still to play", D["ink"] + " at 60%", "its black backing", over(rgb(D["ink"]), 0.6, rgb(BLACK)), rgb(BLACK), 3),
            ("seek thumb", D["ink"], "its black rim", rgb(D["ink"]), rgb(BLACK), 3),
            ("frame strip line and ring", D["on-brand"], "its black keyline", WHITE, rgb(BLACK), 3)]
    for name, c in TOKENS.items():
        rows += [(f"sheet text, {name}", c["ink"], "ground", rgb(c["ink"]), rgb(c["ground"]), 4.5),
                 (f"current speed in the More row, {name}", c["ink-secondary"], "ground", rgb(c["ink-secondary"]), rgb(c["ground"]), 4.5),
                 (f"chosen speed, {name}", c["on-brand"], "brand-fill", rgb(c["on-brand"]), rgb(c["brand-fill"]), 4.5)]
    return [(what, ink, on, contrast(a, b), low) for what, ink, on, a, b, low in rows]


def seen(m):
    """(share of the picture, share of the boat) that no control or mark covers, sampled every 2 dp."""
    def share(area):
        free = total = 0
        y = area[1] + 1
        while y < area[3]:
            x = area[0] + 1
            while x < area[2]:
                total += 1
                free += not any(v[0] <= x < v[2] and v[1] <= y < v[3] for v in m["visible"].values())
                x += 2
            y += 2
        return round(free / total, 2)
    return share(m["picture"]), share(subject(m["picture"]))


# ---------------------------------------------------------------- drawing
ICONS = {   # own line icons on a 24 grid; "." prefix = filled
    "back": "M14.5 5.5 8 12l6.5 6.5",
    "find-similar": "M20 9.8V6.5A1.5 1.5 0 0 0 18.5 5h-13A1.5 1.5 0 0 0 4 6.5v11A1.5 1.5 0 0 0 5.5 19H10M15.4 11.9a3.5 3.5 0 1 0 0 7 3.5 3.5 0 0 0 0-7M18 18l3 3",
    "details": "M12 3.8a8.2 8.2 0 1 0 0 16.4 8.2 8.2 0 0 0 0-16.4M12 11.2v5M12 7.9v.1",
    "share": "M17.5 3.2a2.4 2.4 0 1 0 0 4.8 2.4 2.4 0 0 0 0-4.8M6.5 9.6a2.4 2.4 0 1 0 0 4.8 2.4 2.4 0 0 0 0-4.8M17.5 16a2.4 2.4 0 1 0 0 4.8 2.4 2.4 0 0 0 0-4.8M8.6 10.8l6.8-4M8.6 13.2l6.8 4",
    "save-frame": "M13 4.5H6A1.5 1.5 0 0 0 4.5 6v12A1.5 1.5 0 0 0 6 19.5h12a1.5 1.5 0 0 0 1.5-1.5v-7M18 3v6M15 6h6M7.2 16.2l3-3.8 2.3 2.7 1.7-1.9 2.6 3",
    "add-to-album": "M8.5 4.5h9A1.5 1.5 0 0 1 19 6v9a1.5 1.5 0 0 1-1.5 1.5h-9A1.5 1.5 0 0 1 7 15V6a1.5 1.5 0 0 1 1.5-1.5M4 8.5V18a1.5 1.5 0 0 0 1.5 1.5H15M13 7.6v5.8M10.1 10.5h5.8",
    "delete": "M5 7h14M9.5 7V5.2a.7.7 0 0 1 .7-.7h3.6a.7.7 0 0 1 .7.7V7M6.8 7l.8 11.1A1.5 1.5 0 0 0 9.1 19.5h5.8a1.5 1.5 0 0 0 1.5-1.4L17.2 7M10.3 10.6v5.3M13.7 10.6v5.3",
    "more": ".M5.4 10.3a1.7 1.7 0 1 0 0 3.4 1.7 1.7 0 0 0 0-3.4M12 10.3a1.7 1.7 0 1 0 0 3.4 1.7 1.7 0 0 0 0-3.4M18.6 10.3a1.7 1.7 0 1 0 0 3.4 1.7 1.7 0 0 0 0-3.4",
    "pause": ".M8 5.8h1.8a.9.9 0 0 1 .9.9v10.6a.9.9 0 0 1-.9.9H8a.9.9 0 0 1-.9-.9V6.7a.9.9 0 0 1 .9-.9M14.2 5.8H16a.9.9 0 0 1 .9.9v10.6a.9.9 0 0 1-.9.9h-1.8a.9.9 0 0 1-.9-.9V6.7a.9.9 0 0 1 .9-.9",
    "play": ".M8.2 6.4v11.2a.9.9 0 0 0 1.4.75l8.3-5.6a.9.9 0 0 0 0-1.5L9.6 5.65a.9.9 0 0 0-1.4.75",
    "faster": ".M4 7.2v9.6a.7.7 0 0 0 1.1.58l6.7-4.8a.7.7 0 0 0 0-1.16L5.1 6.62A.7.7 0 0 0 4 7.2M12.6 7.2v9.6a.7.7 0 0 0 1.1.58l6.7-4.8a.7.7 0 0 0 0-1.16l-6.7-4.8a.7.7 0 0 0-1.1.58",
    "seek-forward": "M6 6.5l5.5 5.5L6 17.5M12.5 6.5 18 12l-5.5 5.5",
    "seek-back": "M18 6.5 12.5 12l5.5 5.5M11.5 6.5 6 12l5.5 5.5",
    "playback-speed": "M6.2 18.3a8.3 8.3 0 1 1 11.6 0M12 13.4l3.6-4.2M12 12.2a1.2 1.2 0 1 0 0 2.4 1.2 1.2 0 0 0 0-2.4",
    "favourite": "M12 19.3S4.2 14.9 4.2 9.4A4.1 4.1 0 0 1 12 7.6a4.1 4.1 0 0 1 7.8 1.8c0 5.5-7.8 9.9-7.8 9.9",
    "open": "M7.5 10l4.5 4.5 4.5-4.5", "close": "M7.5 14.5 12 10l4.5 4.5",
}


class Board:
    """An SVG page. Funnel Sans is drawn as outlines, so the page looks the same without the font installed."""

    def __init__(self):
        self.o, self.glyphs, self.defs = [], {}, []

    def __call__(self, s):
        self.o.append(s)

    def text(self, x, y, s, sp, fill, weight=400, anchor="start", room=None):
        w = text_w(s, sp, weight)
        if room is not None and w > room + 0.01:
            raise ValueError(f"text does not fit: {s!r} needs {w:.1f} dp, has {room:.1f}")
        x -= {"start": 0, "middle": w / 2, "end": w}[anchor]
        out, pen = [], 0
        for c in s:
            adv, path = GLYPHS["weights"][str(weight)][c]
            if path:
                gid = f"g{weight}-{ord(c):x}"
                self.glyphs[gid] = path
                out.append(f'<use href="#{gid}" x="{pen}"/>')
            pen += adv
        k = sp / GLYPHS["unitsPerEm"]
        self(f'<g aria-label="{s}" fill="{fill}" transform="translate({n(x)} {n(y)}) scale({k:.5f} {-k:.5f})">{"".join(out)}</g>')
        return w

    def rect(self, r, fill, radius=0.0, alpha=1.0, extra=""):
        self(f'<rect x="{n(r[0])}" y="{n(r[1])}" width="{n(r[2] - r[0])}" height="{n(r[3] - r[1])}"'
             + (f' rx="{n(radius)}"' if radius else "") + f' fill="{fill}"' + (f' fill-opacity="{n(alpha)}"' if alpha < 1 else "")
             + extra + "/>")

    def icon(self, name, r, colour, size=K["GLYPH"]):
        d, cx, cy, k = ICONS[name], (r[0] + r[2]) / 2, (r[1] + r[3]) / 2, size / 24
        paint = (f'fill="{colour}"' if d[0] == "." else
                 f'fill="none" stroke="{colour}" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"')
        self(f'<path d="{d.lstrip(".")}" {paint} transform="translate({n(cx - size / 2)} {n(cy - size / 2)}) scale({k:.4f})"/>')

    def done(self, w, h, title):
        glyphs = "".join(f'<path id="{k}" d="{p}"/>' for k, p in sorted(self.glyphs.items()))
        return "\n".join([f'<svg xmlns="http://www.w3.org/2000/svg" width="{n(w)}" height="{n(h)}" viewBox="0 0 {n(w)} {n(h)}">',
                          f"<title>{title}</title>", f'<defs>{glyphs}{"".join(self.defs)}</defs>', *self.o, "</svg>"]) + "\n"


def scene(p, w, h, boat=0.40):
    """The synthetic video: a sailing boat at dusk, drawn from gradients and noise. Its colours are picture, not UI."""
    hy, m = h * 0.56, min(w, h)
    sx, sy, u, bx, by = w * 0.70, hy - h * 0.045, m * 0.30, w * boat, hy + h * 0.055

    def grad(i, stops, kind="linearGradient", at='x1="0" y1="0" x2="0" y2="1"'):
        return f'<{kind} id="{p}{i}" {at}>' + "".join(
            f'<stop offset="{o}" stop-color="{c}"' + (f' stop-opacity="{a}"' if a < 1 else "") + "/>" for o, c, a in stops) + f"</{kind}>"

    def blur(i, s, pad):
        return f'<filter id="{p}{i}" x="-{pad}" y="-{pad}" width="{1 + 2 * pad}" height="{1 + 2 * pad}"><feGaussianBlur stdDeviation="{n(s)}"/></filter>'

    def noise(i, fx, fy, octaves, seed, matrix, tail=""):
        return (f'<filter id="{p}{i}" x="0" y="0" width="1" height="1"><feTurbulence type="fractalNoise" baseFrequency="{fx / w:.4f} {fy / h:.4f}" '
                f'numOctaves="{octaves}" seed="{seed}"/><feColorMatrix values="{matrix}"/>{tail}</filter>')

    def sail(flip):
        q = lambda x, y: f"{n(bx + x * u)} {n(by - flip * y * u)}"
        return (f'<path d="M{q(.02, 1.16)}C{q(.2, .78)} {q(.3, .45)} {q(.36, .15)}L{q(.03, .13)}Z" fill="#F1DCC6"/>'
                f'<path d="M{q(.02, 1.16)}C{q(.2, .78)} {q(.3, .45)} {q(.36, .15)}L{q(.25, .145)}C{q(.19, .45)} {q(.12, .8)} {q(.02, 1.16)}Z" fill="#CFAE9C"/>'
                f'<path d="M{q(-.02, 1.02)}C{q(-.12, .62)} {q(-.24, .34)} {q(-.38, .12)}L{q(-.03, .14)}Z" fill="#DDBFAB"/>'
                f'<path d="M{q(-.006, 1.18)}L{q(.012, 1.18)}L{q(.014, .05)}L{q(-.012, .05)}Z" fill="#2A2C44"/>'
                f'<path d="M{q(-.42, .1)}C{q(-.2, .075)} {q(.2, .07)} {q(.42, .105)}C{q(.38, .02)} {q(.33, -.01)} {q(.3, -.012)}L{q(-.26, -.012)}C{q(-.34, 0)} {q(-.39, .05)} {q(-.42, .1)}Z" fill="#1C2138"/>')

    ww, hh, sea = n(w), n(h), f'y="{n(hy)}" width="{n(w)}" height="{n(h - hy)}"'
    glint = m * 0.075
    return "".join([
        "<defs>", grad("s", [(0, "#2C3A5C", 1), (.38, "#6F7796", 1), (.72, "#C79A8A", 1), (1, "#F0C08E", 1)]),
        grad("w", [(0, "#C39A8C", 1), (.18, "#7F7F98", 1), (.55, "#3D4B6B", 1), (1, "#18233C", 1)]),
        grad("g", [(0, "#FFF1CF", 1), (.12, "#FFE0A8", .85), (.45, "#F6B878", .28), (1, "#F0B080", 0)], "radialGradient", ""),
        grad("t", [(0, "#FFE3B4", .95), (.5, "#F7BE86", .55), (1, "#F0B080", 0)]),
        grad("v", [(.55, "#060A18", 0), (1, "#060A18", .5)], "radialGradient", 'r=".75"'),
        noise("c", 1.5, 6, 5, 7, "0 0 0 0 1  0 0 0 0 .84  0 0 0 0 .76  2 0 0 0 -.9", f'<feGaussianBlur stdDeviation="{n(m * .006)}"/>'),
        noise("r", 4.5, 46, 3, 11, "0 0 0 0 .06  0 0 0 0 .1  0 0 0 0 .2  0 3.2 0 0 -1.5"),
        f'<filter id="{p}l" x="0" y="0" width="1" height="1"><feTurbulence type="fractalNoise" baseFrequency="{9 / w:.4f} {80 / h:.4f}" numOctaves="2" seed="23"/>'
        f'<feColorMatrix values="0 0 0 0 1  0 0 0 0 1  0 0 0 0 1  0 0 5.5 0 -2.6" result="k"/><feGaussianBlur in="SourceGraphic" stdDeviation="{n(glint * .45)} 1"/>'
        '<feComposite in2="k" operator="in"/></filter>',
        blur("a", m * .0016, .2), blur("b", m * .012, .3), "</defs>",
        f'<rect width="{ww}" height="{n(hy + 1)}" fill="url(#{p}s)"/><rect width="{ww}" height="{n(hy)}" filter="url(#{p}c)" opacity=".5"/>',
        f'<circle cx="{n(sx)}" cy="{n(sy)}" r="{n(m * .55)}" fill="url(#{p}g)"/><circle cx="{n(sx)}" cy="{n(sy)}" r="{n(m * .036)}" fill="#FFF6E0"/>',
        f'<path d="M0 {n(hy)}V{n(hy - h * .04)}C{n(w * .06)} {n(hy - h * .052)} {n(w * .12)} {n(hy - h * .046)} {n(w * .18)} {n(hy - h * .034)}'
        f'S{n(w * .36)} {n(hy - h * .01)} {n(w * .42)} {n(hy)}Z" fill="#565A78" filter="url(#{p}a)"/>',
        f'<rect {sea} fill="url(#{p}w)"/><rect {sea} filter="url(#{p}r)" opacity=".5"/>',
        f'<g filter="url(#{p}l)"><rect {sea} fill-opacity="0"/><path d="M{n(sx - glint * .5)} {n(hy)}H{n(sx + glint * .5)}L{n(sx + glint * 2.2)} {hh}H{n(sx - glint * 2.2)}Z" fill="url(#{p}t)"/></g>',
        f'<g opacity=".34" filter="url(#{p}b)">{sail(-1)}</g><g filter="url(#{p}a)">{sail(1)}</g>',
        f'<rect width="{ww}" height="{hh}" fill="url(#{p}v)"/>'])


def still(p, w, h, boat):
    """A strip-size still of the same video, without noise."""
    hy, u, bx = h * .56, w * .5, w * boat
    q = lambda x, y: f"{n(bx + x * u)} {n(hy + h * .06 - y * u)}"
    return (f'<rect width="{n(w)}" height="{n(h)}" fill="url(#{p}s)"/><circle cx="{n(w * .74)}" cy="{n(hy - 3)}" r="{n(w * .5)}" fill="url(#{p}g)"/>'
            f'<rect y="{n(hy)}" width="{n(w)}" height="{n(h - hy)}" fill="url(#{p}w)"/>'
            f'<path d="M{q(.02, 1.16)}L{q(.36, .15)}L{q(-.38, .13)}Z" fill="#EBD3BE"/><path d="M{q(-.42, .1)}H{n(bx + .42 * u)}L{q(.3, -.02)}H{n(bx - .26 * u)}Z" fill="#1C2138"/>')


NEIGHBOURS = [  # the other filmstrip items, as plain gradients: beach, snow, wood, night
    ("#A9C6DD", "#E6E3D6", "#D9C29B", "#C7A877"), ("#C9D5E2", "#EEF1F4", "#A9B8C6", "#74889C"),
    ("#59694A", "#8C9A5E", "#3F5136", "#22301F"), ("#0D1426", "#26324E", "#4A4256", "#141A2C")]


def neighbours():
    return "".join(f'<linearGradient id="near{i}" x1="0" y1="0" x2=".15" y2="1">' + "".join(
        f'<stop offset="{o}" stop-color="{c}"/>' for o, c in zip((0, .52, .58, 1), stops)) + "</linearGradient>" for i, stops in enumerate(NEIGHBOURS))


def when(room, f, two_lines):
    """Date, time and place in #142's box: whole words that fit, never cut with dots."""
    if two_lines:
        a, b_ = f"{DATE} at {TIME}", PLACE
        return (a, b_) if text_w(a, 15 * f) <= room else (DATE, f"{TIME} in {PLACE}")
    for s in (f"{DATE} at {TIME} in {PLACE}", f"{DATE} at {TIME}", DATE):
        if text_w(s, 15 * f) <= room:
            return (s,)
    raise ValueError("date does not fit")


def screen(B, uid, viewport, state, f, theme, m):
    """One phone screen at 1 dp = 1 unit. Layers: picture, ui (tokens only), targets (what takes a touch)."""
    (W, H), V, T = m["window"], m["visible"], m["targets"]
    src = approved(viewport)
    e = src["scenarios"][SCENARIO[f]]["layout"]["elements"]
    c = TOKENS[theme] if m["sheet"] else D
    controls = bool(V) and "slab" in V
    B.rect([0, 0, W, H], BLACK)
    pic = m["picture"]
    full = fit((pic[2] - pic[0]) / (pic[3] - pic[1]), [0, 0, W, H])
    B(f'<g data-layer="picture"><use href="#clip" transform="translate({n(pic[0])} {n(pic[1])}) scale({(pic[2] - pic[0]) / (full[2] - full[0]):.4f})"/></g>')
    B('<g data-layer="ui">')
    if controls:
        s = e["scrim"]["box"]
        B(f'<rect width="{n(W)}" height="{n(s["height"])}" fill="url(#shade)"/>')
    if state not in ("hidden", "seek-forward"):
        status(B, m, D["on-brand"])
    if m["sheet"]:
        sheet(B, uid, m, c, f)
    for k, icons in (("back", ["back"]), ("top-pill", ["find-similar", "details"])):
        if k in V:
            B.rect(V[k], D["surface"], (V[k][3] - V[k][1]) / 2, K["PILL_ALPHA"])
            for i in icons:
                B.icon(i, T[i], D["ink"])
    if controls:
        d = V["date"]
        B.rect(d, BLACK, 6, K["METADATA_SCRIM_ALPHA"])
        lines = when(d[2] - d[0] - 8, f, "2-lines" in e["metadata"]["mode"])
        top = e["metadata"]["box"]["top"] + (0 if len(lines) == 2 else (e["metadata"]["box"]["height"] - 22 * f) / 2)
        for i, s in enumerate(lines):
            B.text((d[0] + d[2]) / 2, top + 22 * f * i + 16 * f, s, (15 if i == 0 else 14) * f, D["ink"], anchor="middle")
        B.rect(V["play-pause"], D["surface"], 20, K["PILL_ALPHA"])
        B.icon("play" if state == "frame-strip" else "pause", T["play-pause"], D["ink"])
        now = AFTER_BACK if state == "seek-back" else ELAPSED
        for k, s in (("elapsed", now), ("duration", DURATION)):
            B.rect(V[k], BLACK, 4, K["METADATA_SCRIM_ALPHA"])
            B.text((V[k][0] + V[k][2]) / 2, (V[k][1] + V[k][3]) / 2 + 14 * f * .34, s, 14 * f, D["ink"], anchor="middle", room=V[k][2] - V[k][0])
        if "seek" in T:
            seek_bar(B, e["video-seek"])
        if "frame-strip" in T:
            frame_strip(B, uid, m)
        elif "filmstrip" in e:
            film_strip(B, uid, e["filmstrip"])
        B.rect(V["slab"], D["brand-fill"], K["SLAB_R"])
        for a in ("share", "save-frame", "add-to-album", "delete", "more"):
            B.icon(a, T[a], D["on-brand"])
    for name, mark in m["marks"].items():
        r, s = mark["box"], mark["text"]
        B.rect(r, D["surface"], min(22, (r[3] - r[1]) / 2), K["PILL_ALPHA"])
        if name == "hold":
            cy = (r[1] + r[3]) / 2
            B.icon("faster", [r[0] + 14, cy - 11, r[0] + 14 + MARK_GLYPH, cy + 11], D["ink"], 20)
            B.text(r[0] + 14 + MARK_GLYPH + 6, cy + 15 * f * .34, s, 15 * f, D["ink"], 600)
        else:
            cx = (r[0] + r[2]) / 2
            B.icon(state, [cx - 11, r[1] + 8, cx + 11, r[1] + 8 + MARK_GLYPH], D["ink"])
            B.text(cx, r[1] + 8 + MARK_GLYPH + 2 + 16.5 * f, s, 15 * f, D["ink"], 600, "middle", r[2] - r[0])
    B("</g>")
    B('<g data-layer="targets">' + "".join(
        f'<rect data-target="{k}" x="{n(r[0])}" y="{n(r[1])}" width="{n(r[2] - r[0])}" height="{n(r[3] - r[1])}" fill="none"/>'
        for k, r in T.items()) + "</g>")


def status(B, m, colour):
    """Android's own clock, battery and gesture line, so the boards read as a phone. Not part of the design."""
    (W, H) = m["window"]
    x, y = (28, 30) if H > W else (56, 17)
    B('<g data-part="android">')
    B.text(x, y, "16:41", 13, colour, 600)
    r = W - x
    B(f'<path d="M{n(r - 22)} {n(y - 9.5)}h17a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2h-17a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2" fill="none" stroke="{colour}" stroke-width="1.2"/>')
    B.rect([r - 22, y - 7.5, r - 9, y - 2.5], colour, 1)
    if not (m["sheet"] and W / 2 - 54 < m["sheet"][0] < W / 2 + 54):
        B.rect([W / 2 - 54, H - 12, W / 2 + 54, H - 8], colour, 2)
    B("</g>")


def seek_bar(B, s):
    """#142's accepted seek treatment: black backing, 4 dp played, 2 dp still to play, rimmed thumb."""
    for part, colour, alpha in (("backing", BLACK, 1), ("played", D["brand-text"], 1), ("unplayed", D["ink"], .6)):
        r = of(s[part])
        B.rect(r, colour, (r[3] - r[1]) / 2, alpha)
    t = s["thumb"]
    for radius, colour in ((8, BLACK), (6, D["ink"])):
        B(f'<circle cx="{n(t["left"] + 8)}" cy="{n(t["top"] + 8)}" r="{radius}" fill="{colour}"/>')


def film_strip(B, uid, strip):
    for i, tile in enumerate(strip["tiles"]):
        v = of(tile["visible"])
        w, h = v[2] - v[0], v[3] - v[1]
        B(f'<g data-layer="picture" clip-path="url(#{uid}tile)" transform="translate({n(v[0])} {n(v[1])})">'
          + (still("clip", w, h, .40) if tile.get("current") else f'<rect width="{n(w)}" height="{n(h)}" fill="url(#near{i % 4})"/>') + "</g>")
        if tile.get("current"):
            r = of(tile["ring"])
            B(f'<rect x="{n(r[0] - .5)}" y="{n(r[1] - .5)}" width="{n(r[2] - r[0] + 1)}" height="{n(r[3] - r[1] + 1)}" rx="10.5" fill="none" stroke="{BLACK}"/>'
              f'<rect x="{n(r[0] + 1)}" y="{n(r[1] + 1)}" width="{n(r[2] - r[0] - 2)}" height="{n(r[3] - r[1] - 2)}" rx="9" fill="none" stroke="{D["on-brand"]}" stroke-width="2"/>')


def frame_strip(B, uid, m):
    """The video's own frames slide under a fixed line. The run is longer than its place, so its ring runs off both ends."""
    v, (tw, th), x = m["visible"]["frame-strip"], m["frames"]["tile"], m["frames"]["line_x"]
    B.defs.append(f'<clipPath id="{uid}run"><rect x="{n(v[0])}" y="{n(v[1])}" width="{n(v[2] - v[0])}" height="{n(v[3] - v[1])}" rx="{n(K["TILE_R"])}"/></clipPath>')
    B(f'<g clip-path="url(#{uid}run)">')
    B.rect(v, BLACK)
    first = x - tw * 10.4                    # 33:30 of 1:23:45 is 40% into 26 frames
    B('<g data-layer="picture">')
    for i in range(26):
        left = first + i * tw
        if v[0] - tw < left < v[2]:
            B(f'<svg x="{n(left)}" y="{n(v[1] + 3)}" width="{n(tw)}" height="{n(th)}">{still("clip", tw, th, .40 + .07 * (i - 10.4))}</svg>')
    B("</g>")
    for y in (v[1] + 1, v[3] - 3):
        B.rect([v[0], y, v[2], y + 2], D["on-brand"])
    B("</g>")
    cy = (v[1] + v[3]) / 2
    B.rect([x - 2, cy - th / 2 - 4, x + 2, cy + th / 2 + 4], BLACK, 2)
    B.rect([x - 1, cy - th / 2 - 4, x + 1, cy + th / 2 + 4], D["on-brand"], 1)


def sheet(B, uid, m, c, f):
    s, (W, H) = m["sheet"], m["window"]
    r = K["SHEET_R"]
    corner = (f'M{n(s[0])} {n(H)}V{n(s[1] + r)}a{n(r)} {n(r)} 0 0 1 {n(r)} {n(-r)}H{n(W - r)}a{n(r)} {n(r)} 0 0 1 {n(r)} {n(r)}V{n(H)}Z' if H > W else
              f'M{n(W)} 0H{n(s[0] + r)}a{n(r)} {n(r)} 0 0 0 {n(-r)} {n(r)}V{n(H - r)}a{n(r)} {n(r)} 0 0 0 {n(r)} {n(r)}H{n(W)}Z')
    B.defs.append(f'<clipPath id="{uid}sheet"><path d="{corner}"/></clipPath>')
    B(f'<path d="{corner}" fill="{c["ground"]}" stroke="{c["rule"]}"/>')
    B(f'<g clip-path="url(#{uid}sheet)">')
    h = m["targets"]["sheet-handle"]
    B.rect([(h[0] + h[2]) / 2 - 18, h[1] + 22, (h[0] + h[2]) / 2 + 18, h[1] + 26], c["ink-secondary"], 2)
    pad = m["indent"]
    for row in m["rows"]:
        l, t, right, b = row["box"]
        speed = row["key"] == "playback-speed"
        base = t + (4 if row["two_lines"] else (b - t - 20 * f) / 2) + 14.8 * f
        mid = base - 5 * f
        if pad:
            B.icon(row["key"], [l, mid - 11, l + 22, mid + 11], c["ink"])
        B.text(l + pad, base, row["text"], 15 * f, c["ink"], 600 if speed else 400, room=right - l - pad - (26 if speed else 0))
        if speed:
            B.icon("open" if row["value"] else "close", [right - 22, mid - 11, right, mid + 11], c["ink-secondary"], 20)
            if row["value"]:
                if row["two_lines"]:
                    B.text(l + pad, base + 20 * f, row["value"], 14 * f, c["ink-secondary"])
                else:
                    B.text(right - 26, base, row["value"], 14 * f, c["ink-secondary"], anchor="end")
        else:
            B.rect([l, t, right, t + 1], c["rule"])
    for cell in m.get("speeds", []):
        l, t, right, b = cell["box"]
        cx, base, s_ = (l + right) / 2, (t + b) / 2 + 15 * f * .34, cell["text"]
        on = s_ == CURRENT_SPEED
        if on:
            w = min(right - l - 4, max(64, text_w(s_, 15 * f, 600) + 32))
            B.rect([cx - w / 2, t + 4, cx + w / 2, b - 4], c["brand-fill"], (b - t - 8) / 2)
        B.text(cx, base, s_, 15 * f, c["on-brand"] if on else c["ink"], 600 if on else 400, "middle", right - l - 4)
    if m["scroll"]:
        end = m["reach"]
        gid = f"{uid}fade"
        B.defs.append(f'<linearGradient id="{gid}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{c["ground"]}" stop-opacity="0"/>'
                      f'<stop offset="1" stop-color="{c["ground"]}"/></linearGradient>')
        last = max(i["box"][3] for i in m["rows"] + m.get("speeds", []) if i["in_view"])
        y0 = max(last, end - 16)
        B(f'<rect x="{n(s[0])}" y="{n(y0)}" width="{n(W - s[0])}" height="{n(max(1, end - y0))}" fill="url(#{gid})"/>')
        B.rect([s[0], max(y0, end), W, H], c["ground"])
        B.rect(m["cue"]["track"], c["rule"], 1)
        B.rect(m["cue"]["thumb"], c["ink-secondary"], 1.5)
    status(B, m, c["ink"])
    B("</g>")


CAPTIONS = {
    "playing": ("Playing, controls shown", "Nothing new on screen. Speed waits behind More."),
    "hidden": ("Playing, controls hidden", "Only the video, at every text size. The three gestures work here too."),
    "more": ("More", "Playback speed is the first row and names the speed in use. The video keeps playing."),
    "speed-sheet": ("Playback speed", "The row unfolds in place. A choice applies at once and closes the sheet."),
    "hold-2x": ("2× while held", "The controls fade while you hold and return on release."),
    "seek-back": ("Double-tap left", "Ten seconds back, never before the start."),
    "seek-forward": ("Double-tap right, controls hidden", "Ten seconds forward. The controls stay hidden."),
    "frame-strip": ("Frame strip, held", None),
}
STRIP_CAPTION = {"filmstrip": "Hold the centred video tile and it opens into its frames.",
                 "seek bar": "No filmstrip fits here: hold the seek bar for the frames."}
NAMES = {"portrait": "Portrait", "landscape": "Landscape", "narrow": "Narrow landscape"}


def wrap(s, sp, room):
    lines = [""]
    for word in s.split(" "):
        cand = (lines[-1] + " " + word).strip()
        if text_w(cand, sp) <= room:
            lines[-1] = cand
        else:
            lines.append(word)
    return lines


def board(v, state, data):
    """One page: the state at 100% and 200% text, in light and dark where a themed surface shows."""
    viewport = VIEWPORTS[v]
    states = data["viewports"][v]["states"][state]
    W, H = states["100%"]["window"]
    if state in SHEET_STATES:
        frames = [(f"{t.capitalize()}, {f:.0%} text", f, t) for t in ("light", "dark") for f in FONTS]
    elif state == "hidden":
        frames = [("100% and 200% text", 1.0, "dark")]
    else:
        frames = [(f"{f:.0%} text", f, "dark") for f in FONTS]
    cols = len(frames) if H > W else (2 if len(frames) == 4 else 1)
    M, gap = 32, 32
    pw = 2 * M + cols * W + (cols - 1) * gap
    title, note = CAPTIONS[state]
    note = note or STRIP_CAPTION[states["100%"]["frames"]["home"]]
    lines = wrap(f"{NAMES[v]}, {W:g} × {H:g} dp. {note}", 14, pw - 2 * M)
    head = 72 + 20 * len(lines)
    rows = -(-len(frames) // cols)
    ph = head + rows * (H + 24) + (rows - 1) * gap + M
    B = Board()
    full = fit(9 / 16 if H > W else 16 / 9, [0, 0, W, H])
    size = full[2] - full[0], full[3] - full[1]
    B.defs.append(f'<g data-layer="picture"><clipPath id="edge"><rect width="{n(size[0])}" height="{n(size[1])}"/></clipPath>'
                  f'<g id="clip" clip-path="url(#edge)">{scene("clip", *size)}</g>{neighbours()}</g>')
    B.defs.append(f'<linearGradient id="shade" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{BLACK}" stop-opacity=".5"/><stop offset="1" stop-color="{BLACK}" stop-opacity="0"/></linearGradient>')
    B.rect([0, 0, pw, ph], L["surface"])
    B.text(M, 48, title, 22, L["ink"], 600, room=pw - 2 * M)
    for i, s in enumerate(lines):
        B.text(M, 74 + 20 * i, s, 14, L["ink-secondary"])
    for i, (label, f, theme) in enumerate(frames):
        x, y = M + i % cols * (W + gap), head + i // cols * (H + 24 + gap)
        uid = f"f{i}"
        B.defs.append(f'<clipPath id="{uid}"><rect width="{n(W)}" height="{n(H)}" rx="28"/></clipPath>'
                      f'<clipPath id="{uid}tile"><rect width="{n(K["TILE_W"])}" height="{n(K["TILE_H"])}" rx="{n(K["TILE_R"])}"/></clipPath>')
        B.text(x, y + 12, label, 13, L["ink"], 600)
        B(f'<g data-frame="{v}/{state}/{f:.0%}" data-theme="{theme}" transform="translate({n(x)} {n(y + 24)})" clip-path="url(#{uid})">')
        screen(B, uid, viewport, state, f, theme, states[f"{f:.0%}"])
        B("</g>")
        if theme == "light":
            B(f'<rect x="{n(x - .5)}" y="{n(y + 23.5)}" width="{n(W + 1)}" height="{n(H + 1)}" rx="28.5" fill="none" stroke="{L["rule"]}"/>')
    return B.done(pw, ph, f"{NAMES[v]} {W:g} × {H:g} dp: {title}. Proposed, not a screenshot.")


# ---------------------------------------------------------------- tables
def tables(data):
    d = lambda r: f"{n(r[0])}, {n(r[1])} to {n(r[2])}, {n(r[3])} ({n(r[2] - r[0])} × {n(r[3] - r[1])})"
    o = ["<!-- Generated by generate.py; do not edit by hand. -->", "# Numbers behind the boards", "",
         "All sizes in dp, as left, top to right, bottom (width × height). Everything is **proposed** unless a line says measured. "
         "The controls come from [#142's approved geometry](../viewer-142-target/target-geometry.json); this pack adds the marks, the speed rows, the zones and the frames.", "",
         "## 1. Edges", "",
         "**Measured** on the #833 emulator (API 35, 1080 × 2340 px, gesture navigation), not on a physical S24+. 640 × 360 is computed from the rotated frame. No target may touch these edges or the camera cutout.", "",
         "| Board | Window | Left | Top | Right | Bottom |", "|---|---|---|---|---|---|"]
    for v, x in data["viewports"].items():
        W, H = x["states"]["playing"]["100%"]["window"]
        o.append(f"| {NAMES[v]} | {W:g} × {H:g} | " + " | ".join(n(q) for q in x["edges"]) + " |")
    o += ["", "## 2. What takes a touch", "",
          "The first table is the approved viewer, unchanged. Double-tap back, double-tap forward and hidden controls add no target."]
    for v, x in data["viewports"].items():
        S = x["states"]
        a, b_ = (S["playing"][k]["targets"] for k in ("100%", "200%"))
        o += ["", f"### {NAMES[v]}", "", "| Playing | 100% text | 200% text |", "|---|---|---|"]
        tiles = [k for k in a if k.startswith("tile-")]
        o += [f"| {k} | {d(a[k])} | {'same' if a[k] == b_[k] else d(b_[k])} |" for k in a if k not in tiles]
        if tiles:
            o.append(f"| filmstrip tiles | {len(tiles)} of {n(a['tile-0'][2] - a['tile-0'][0])} × {n(a['tile-0'][3] - a['tile-0'][1])}, side by side | same |")
        o += ["", "| Added in a state | 100% text | 200% text |", "|---|---|---|"]
        for s, names in (("more", None), ("speed-sheet", None), ("frame-strip", ["frame-strip"])):
            p, q = (S[s][k]["targets"] for k in ("100%", "200%"))
            for k in names or [k for k in dict.fromkeys([*p, *q]) if k not in ("back", "find-similar", "details")]:
                cell = lambda t: d(t[k]) if k in t else "after scrolling"
                o.append(f"| {s}: {k} | {cell(p)} | {'same' if p.get(k) == q.get(k) else cell(q)} |")
    o += ["", "## 3. Marks", "",
          f"A mark takes no touch, has no name for TalkBack and never enters the middle fifth of the picture. The 2× mark lasts as long as the hold; the {SEEK_S} s mark lasts {MARK_MS} ms.", "",
          "| Board | Mark | 100% text | 200% text |", "|---|---|---|---|"]
    for v, x in data["viewports"].items():
        for s, k in (("hold-2x", "hold"), ("seek-back", "seek"), ("seek-forward", "seek")):
            p, q = (x["states"][s][z]["marks"][k] for z in ("100%", "200%"))
            o.append(f"| {NAMES[v]} | {p['text']} | {d(p['box'])} | {d(q['box'])} |")
    o += ["", "## 4. Double-tap zones", "",
          f"{SIDE:.0%} of the width inside the edges on each side, {MIDDLE:.0%} in the middle. Unknown at Samsung, chosen for Atlas; the {SEEK_S} s step and its clamping are Samsung's (`VIEW:V18`). "
          "With the controls hidden the zones use the full height inside the edges.", "",
          "| Board | Text | Back 10 s | Zoom | Forward 10 s |", "|---|---|---|---|---|"]
    for v, x in data["viewports"].items():
        for k in ("100%", "200%"):
            z = x["states"]["playing"][k]["zones"]
            o.append(f"| {NAMES[v]}, controls shown | {k} | " + " | ".join(d(r) for r in z.values()) + " |")
        z = x["states"]["hidden"]["100%"]["zones"]
        o.append(f"| {NAMES[v]}, controls hidden | both | " + " | ".join(d(r) for r in z.values()) + " |")
    o += ["", "## 5. Speed choices", "", "| Choice | Row | Known at Samsung? |", "|---|---|---|"]
    o += [f"| {s} | {('slower', 'around normal', 'faster')[i // 3]} | unknown at Samsung, chosen for Atlas |" for i, s in enumerate(SPEEDS)]
    o += [f"| {HOLD} while held | not in the sheet | unknown at Samsung, chosen for Atlas |",
          "", "## 6. Contrast", "", "Computed from the tokens. Text needs 4.5:1, icons and lines 3:1. Over the video the worst case is a white frame.", "",
          "| What | Colour | On | Ratio | Needs |", "|---|---|---|---|---|"]
    o += [f"| {w} | `{i[:7]}`{i[7:]} | {on} | {r}:1 | {low}:1 |" for w, i, on, r, low in contrasts()]
    o += ["", "## 7. How much of the picture stays free", "",
          "Share of the video and of its subject (the boat) that no control or mark covers. #142 calls a subject recognisable from 60%.", "",
          "| Board | State | Video free, 100% / 200% | Boat free, 100% / 200% |", "|---|---|---|---|"]
    for v, x in data["viewports"].items():
        for s in STATES:
            p, q = (seen(x["states"][s][k]) for k in ("100%", "200%"))
            o.append(f"| {NAMES[v]} | {s} | {p[0]:.0%} / {q[0]:.0%} | {p[1]:.0%} / {q[1]:.0%} |")
    return "\n".join(o) + "\n"


def outputs():
    data = model()
    files = {f"svg/{v}-{s}.svg": board(v, s, data) for v in VIEWPORTS for s in STATES}
    files["geometry.json"] = json.dumps(data, ensure_ascii=False, separators=(",", ":")).replace('"viewports"', '\n"viewports"').replace('},"', '},\n"') + "\n"
    files["tables.md"] = tables(data)
    return files


def extract_glyphs(font):
    """Funnel Sans (SIL OFL 1.1) outlines at the two weights the boards use."""
    import hashlib
    from fontTools.pens.svgPathPen import SVGPathPen
    from fontTools.ttLib import TTFont
    from fontTools.varLib.instancer import instantiateVariableFont
    chars = "".join(chr(c) for c in range(32, 127) if chr(c) not in '"<>&') + "×−…"
    out = {"font": "Funnel Sans, app/src/main/res/font/funnel_sans.ttf", "license": "SIL OFL 1.1, app/src/main/res/raw/funnel_sans_ofl.txt",
           "sha256": hashlib.sha256(pathlib.Path(font).read_bytes()).hexdigest(), "unitsPerEm": TTFont(font)["head"].unitsPerEm, "weights": {}}
    for weight in (400, 600):
        f = instantiateVariableFont(TTFont(font), {"wght": weight})
        gs, cmap, w = f.getGlyphSet(), f.getBestCmap(), {}
        for ch in chars:
            pen = SVGPathPen(gs, ntos=lambda v: str(round(v)))
            gs[cmap[ord(ch)]].draw(pen)
            w[ch] = [round(gs[cmap[ord(ch)]].width), pen.getCommands()]
        out["weights"][str(weight)] = w
    body = json.dumps(out, ensure_ascii=False, separators=(",", ":")).replace('],"', '],\n"')
    (HERE / "funnel-glyphs.json").write_text(body + "\n")


if __name__ == "__main__":
    if sys.argv[1:2] == ["--glyphs"]:
        extract_glyphs(sys.argv[2])
        print("wrote funnel-glyphs.json; run generate.py again")
        sys.exit()
    (HERE / "svg").mkdir(exist_ok=True)
    files = outputs()
    for old in (HERE / "svg").glob("*.svg"):
        if f"svg/{old.name}" not in files:
            old.unlink()
    for name, body in files.items():
        (HERE / name).write_text(body)
    print(f"wrote {len(files)} files: {len(files) - 2} boards, geometry.json, tables.md")
