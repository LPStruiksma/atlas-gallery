#!/usr/bin/env python3
"""Check the VIDEO-1T2 pack (#1068).   python3 docs/design/video-580-target/verify.py --check

It reads the committed files, not the generator's memory, and fails when
  * a generated file differs from generate.py's output, or a board picture was not redrawn from its SVG;
  * a target is under 48 dp, overlaps another, or touches a gesture edge or the camera cutout
    (edges are taken from the #833 measurement itself; three-button navigation is checked too, against its own insets);
  * a target, control or mark enters the middle fifth of the picture, or a sheet covers the picture;
  * a board uses a colour outside the tokens, or the tokens differ from QUIET_FRAME.md and EDITORIAL.md;
  * a contrast is too low, the subject is hidden, a speed is missing or needs scrolling, or a link is dead.
Every run also plants one fault per layout and colour rule in a copy and fails if a rule misses its fault.
"""
import copy
import hashlib
import json
import re
import sys
import xml.etree.ElementTree as ET

sys.dont_write_bytecode = True
import generate as g    # noqa: E402

HERE = g.HERE
HIT = 48.0
MIDDLE = 0.2                    # the middle 20% x 20%, #142's image-centre rule
SVG = "{http://www.w3.org/2000/svg}"
ALLOWED = {c for theme in g.TOKENS.values() for c in theme.values()}


def measured_edges():
    """Strips the system owns, per board, in dp: side back swipes, all mandatory edges and the cutout (#833, px / 2.8125)."""
    frames = {f["key"]: f for f in json.loads((g.VIEWER / "gesture-833-input.json").read_text())["frames"]}
    out = {}
    for name, key in (("portrait", "video/portrait/shown"), ("landscape", "photo/landscape/shown"), ("narrow", "photo/landscape/shown")):
        f, k = frames[key], frames[key]["pixels_per_dp"]
        side, must = f["android_insets_px"]["systemGestures"], f["android_insets_px"]["mandatorySystemGestures"]
        out[name] = {"insets": [max(side[0], must[0]) / k, must[1] / k, max(side[2], must[2]) / k, must[3] / k],
                     "cutouts": [[v / k for v in c] for c in f["cutout_rects_px"]]}
    out["narrow"]["cutouts"] = [g.of(c) for c in g.approved(g.VIEWPORTS["narrow"])["viewport"]["cutouts"]]   # computed frame
    return out


def three_button_edges(name):
    vp = g.approved(name)["viewport"]
    return {"insets": vp["safe"], "cutouts": [g.of(c) for c in vp["cutouts"]]}


def check_screen(tag, m, edges, errors):
    (W, H), i = m["window"], edges["insets"]
    strips = {"left edge": [0, 0, i[0], H], "top edge": [0, 0, W, i[1]], "right edge": [W - i[2], 0, W, H], "bottom edge": [0, H - i[3], W, H]}
    strips.update({"camera cutout": c for c in edges["cutouts"]})
    T, V = m["targets"], m["visible"]
    names = list(T)
    for n, r in T.items():
        if r[2] - r[0] < HIT - .01 or r[3] - r[1] < HIT - .01:
            errors.append(f"{tag}: {n} is under 48 dp ({r[2] - r[0]:.1f} x {r[3] - r[1]:.1f})")
        errors += [f"{tag}: {n} touches the {s}" for s, z in strips.items() if g.overlap(r, z) > .1]
    errors += [f"{tag}: {a} overlaps {b}" for j, a in enumerate(names) for b in names[j + 1:] if g.overlap(T[a], T[b]) > .01]
    pic = m["picture"]
    area = pic if m["sheet"] else [0, 0, W, H]
    w, h = (area[2] - area[0]) * (1 - MIDDLE) / 2, (area[3] - area[1]) * (1 - MIDDLE) / 2
    middle = [area[0] + w, area[1] + h, area[2] - w, area[3] - h]
    for n in dict.fromkeys([*T, *V]):       # a control's target and its visible shape share a name: check both
        if any(g.overlap(part[n], middle) > .01 for part in (T, V) if n in part):
            errors.append(f"{tag}: {n} covers the middle of the picture")
    if m["sheet"] and any(g.overlap(r, pic) > .01 for r in [m["sheet"], *V.values()]):
        errors.append(f"{tag}: the picture is covered while the sheet is open")
    if g.seen(m)[1] < g.K["FEATURE_MIN_VISIBLE"]:
        errors.append(f"{tag}: the subject is hidden ({g.seen(m)[1]:.0%} free)")
    z = list(m["zones"].values())
    errors += [f"{tag}: double-tap zones overlap" for a, b in zip(z, z[1:]) if g.overlap(a, b) > .01]
    errors += [f"{tag}: a double-tap zone covers {n}" for n, r in T.items() if any(g.overlap(r, q) > .01 for q in z)]
    if "speeds" in m and ([s["text"] for s in m["speeds"]] != g.SPEEDS or not all(s["in_view"] for s in m["speeds"])):
        errors.append(f"{tag}: a speed is missing or needs scrolling")


def walk(node, picture=False):
    """Every element outside the picture layer."""
    layer = node.get("data-layer")
    picture = True if layer == "picture" else False if layer else picture
    if not picture:
        yield node
    for child in node:
        yield from walk(child, picture)


def check_board(name, text, data, errors):
    root = ET.fromstring(text)
    for el in walk(root):
        for a in ("fill", "stroke", "stop-color"):
            c = el.get(a)
            if c and c != "none" and not c.startswith("url(") and c not in ALLOWED:
                errors.append(f"{name}: colour {c} is not a token")
        if el.get("style"):
            errors.append(f"{name}: inline style hides colours from this check")
    want, got = set(), set()
    v, state = name.split("/")[1].removesuffix(".svg").split("-", 1)
    for f in ["100%"] if state == "hidden" else ["100%", "200%"]:
        want |= {(f"{v}/{state}/{f}", t) for t in (("light", "dark") if state in g.SHEET_STATES else ("dark",))}
    for frame in root.iter(SVG + "g"):
        if frame.get("data-frame"):
            got.add((frame.get("data-frame"), frame.get("data-theme")))
            drawn = {r.get("data-target"): [float(r.get(k)) for k in ("x", "y", "width", "height")]
                     for r in frame.iter(SVG + "rect") if r.get("data-target")}
            T = data["viewports"][v]["states"][state][frame.get("data-frame").split("/")[2]]["targets"]
            if set(T) != set(drawn) or any(abs(a - b) > .02 for k, r in T.items() for a, b in
                                           zip(drawn[k], (r[0], r[1], r[2] - r[0], r[3] - r[1]))):
                errors.append(f"{name}: drawn targets differ from geometry.json")
    if want != got:
        errors.append(f"{name}: frames missing or extra: {sorted(want ^ got)}")


def check_tokens(errors):
    doc = {"light": {}, "dark": {}}
    for file in ("QUIET_FRAME.md", "EDITORIAL.md"):         # Editorial is read last and wins
        path = HERE.parent / file
        if not path.exists():
            errors.append(f"token source {file} is missing")
            continue
        for key, a, b in re.findall(r"^\| ([a-z /-]+?)(?: \([^|]*\))? \| `(#[0-9A-F]{6})`[^|]*\| `(#[0-9A-F]{6})`", path.read_text(), re.M):
            doc["light"][key.strip()], doc["dark"][key.strip()] = a, b
    doc = {t: {**c, "surface": c.get("surface / mist", c.get("surface"))} for t, c in doc.items()}
    for theme, colours in g.TOKENS.items():
        errors += [f"token {theme} {k} is {v}, the design files say {doc[theme].get(k)}" for k, v in colours.items() if doc[theme].get(k) != v]


def check_files(files, errors):
    for name, body in files.items():
        path = HERE / name
        if not path.exists() or path.read_text() != body:
            errors.append(f"generated drift: {name}")
    for folder, end in (("svg", ".svg"), ("boards", ".jpg")):
        want = {n.split("/")[1].replace(".svg", end) for n in files if n.startswith("svg/")}
        have = {p.name for p in (HERE / folder).glob("*")}
        errors += [f"{folder}/{n}: missing or not generated" for n in sorted(want ^ have)]
    for pic in sorted((HERE / "boards").glob("*.jpg")):
        svg = HERE / "svg" / (pic.stem + ".svg")
        if svg.exists() and hashlib.sha256(svg.read_bytes()).hexdigest().encode() not in pic.read_bytes()[:120]:
            errors.append(f"boards/{pic.name}: not redrawn after its SVG changed (run render.mjs)")


def check_words(errors):
    readme, rules = ((HERE / f).read_text() for f in ("README.md", "behavior.md"))
    for name, text in (("README.md", readme), ("behavior.md", rules), ("tables.md", (HERE / "tables.md").read_text())):
        for link in re.findall(r"\]\((?!https?:|#)([^)#]+)", text):
            if not (HERE / link).exists():
                errors.append(f"{name}: dead link {link}")
    for name, text in (("README.md", readme), ("behavior.md", rules)):
        if ", ".join(g.SPEEDS) not in text or "unknown at Samsung, chosen for Atlas" not in text:
            errors.append(f"{name}: the speed set or its 'unknown at Samsung, chosen for Atlas' label is missing")
    errors += [f"README.md: board {v}-{s} is not linked" for v in g.VIEWPORTS for s in g.STATES if f"boards/{v}-{s}.jpg" not in readme]


def planted_faults(data, svg, edges):
    """One deliberate fault per rule, each in its own copy. Returns [(fault, caught)]."""
    def screen(v, state, change):
        m = copy.deepcopy(data["viewports"][v]["states"][state]["100%"])
        change(m)
        errors = []
        check_screen("planted", m, edges[v], errors)
        return errors

    def put(kind, name, rect):
        return lambda m: m[kind].__setitem__(name, rect)

    t = lambda v: data["viewports"][v]["states"]["playing"]["100%"]["targets"]
    p, s = t("portrait")["play-pause"], t("landscape")["seek"]
    painted = []
    check_board("svg/portrait-playing.svg", svg.replace(g.D["brand-fill"], "#3D5AFE"), data, painted)
    return [(what, any(word in e for e in errors)) for what, word, errors in (
        ("Pause made 40 dp wide", "under 48 dp", screen("portrait", "playing", put("targets", "play-pause", [p[0], p[1], p[0] + 40, p[3]]))),
        ("Share moved onto the seek bar", "overlaps", screen("landscape", "playing", put("targets", "share", [s[0], s[1], s[0] + 48, s[3]]))),
        ("Back moved to the left edge", "touches the left edge", screen("portrait", "playing", put("targets", "back", [8, 60, 56, 108]))),
        ("Pause moved to the middle", "covers the middle", screen("landscape", "playing", put("targets", "play-pause", [392, 168, 440, 216]))),
        ("2× mark moved to the middle", "covers the middle", screen("narrow", "hold-2x", put("visible", "mark-hold", [280, 160, 360, 200]))),
        ("slab in an old blue", "is not a token", painted))]


def main():
    errors, files, edges = [], g.outputs(), measured_edges()
    check_files(files, errors)
    count = screens = 0
    try:
        data = json.loads((HERE / "geometry.json").read_text())
        for v, x in data["viewports"].items():
            for state in g.STATES:
                screens += 1
                for f, m in x["states"][state].items():
                    count += len(m["targets"])
                    check_screen(f"{v}/{state}/{f}", m, edges[v], errors)
        for name in files:
            if name.startswith("svg/") and (HERE / name).exists():
                check_board(name, (HERE / name).read_text(), data, errors)
        faults = planted_faults(data, (HERE / "svg/portrait-playing.svg").read_text(), edges)
        errors += [f"planted fault not caught: {what}" for what, caught in faults if not caught]
    except (OSError, KeyError, ValueError, ET.ParseError) as e:
        errors.append(f"cannot read the committed boards or geometry: {type(e).__name__}: {e}")
    for v, name in g.THREE_BUTTON.items():
        for state in g.STATES:
            for f in g.FONTS:
                check_screen(f"three-button {v}/{state}/{f:.0%}", g.build(name, state, f), three_button_edges(name), errors)
    check_tokens(errors)
    errors += [f"contrast: {w} is {r}:1, needs {low}:1" for w, _, _, r, low in g.contrasts() if r < low]
    check_words(errors)
    if errors:
        print("\n".join(f"FAIL: {e}" for e in errors))
        return 1
    print(f"PASS: {len(files)} generated files byte-exact; {screens} viewport-states; {count} targets at 100% and 200% text; "
          f"the same states clear with three-button navigation; {len(g.contrasts())} contrasts; {len(faults)} of {len(faults)} planted faults caught")
    return 0


if __name__ == "__main__":
    sys.exit(main())
