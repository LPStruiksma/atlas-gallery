#!/usr/bin/env python3
"""
Deterministic synthetic design-evidence frame generator for ALBUM-M1 (#1190 Spec rev 2 / #1261).

Renders 16 annotated S24+ (1080x2340 portrait, 2340x1080 landscape at 3x density) PNG frames
using local Chrome + Playwright, and emits machine-readable computed DOM geometry to geometry.json.

All frames are synthetic HTML/CSS renders using Quiet Frame v3 / One Atlas tokens and synthetic
geometric artwork only. No real media, no Android emulator, and no runtime claims.
"""

from __future__ import annotations

import base64
import html
import json
import math
import os
import shutil
from pathlib import Path
from typing import Any

from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parent
REPO_ROOT = ROOT.parents[2]
PNG_DIR = ROOT / "png"
GEOMETRY_PATH = ROOT / "geometry.json"

DENSITY = 3  # 1 dp = 3 px (S24+ 360x780 dp -> 1080x2340 px)

TOKENS: dict[str, dict[str, str]] = {
    "light": {
        "ground": "#FFFFFF",
        "surface": "#F2F3F8",
        "ink": "#0E1030",
        "ink_secondary": "#5A5F7A",
        "brand_fill": "#2639C9",
        "brand_text": "#2639C9",
        "on_brand": "#FFFFFF",
        "on_brand_secondary": "#DCE1FF",
        "viewer_ground": "#000000",
        "error": "#B3261E",
        "error_bg": "#FDECEB",
        "border": "#D6DAE8",
        "scrim": "rgba(14, 16, 48, 0.44)",
        "rail_bg": "#F7F8FC",
        "rail_card": "#FFFFFF",
        "rail_border": "#D8DCEB",
    },
    "dark": {
        "ground": "#000000",
        "surface": "#14152A",
        "ink": "#F2F3F8",
        "ink_secondary": "#9AA0B8",
        "brand_fill": "#3448E0",
        "brand_text": "#8C9BFF",
        "on_brand": "#FFFFFF",
        "on_brand_secondary": "#DCE1FF",
        "viewer_ground": "#000000",
        "error": "#FFB4AB",
        "error_bg": "#3B1214",
        "border": "#2A2D4A",
        "scrim": "rgba(0, 0, 0, 0.62)",
        "rail_bg": "#0B0C18",
        "rail_card": "#14152A",
        "rail_border": "#2A2D4A",
    },
}


def hex_to_rgb(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)


def rel_luminance(h: str) -> float:
    r, g, b = [c / 255.0 for c in hex_to_rgb(h)]

    def lin(c: float) -> float:
        return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4

    return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)


def contrast_ratio(fg: str, bg: str) -> float:
    l1, l2 = rel_luminance(fg), rel_luminance(bg)
    hi, lo = max(l1, l2), min(l1, l2)
    return round((hi + 0.05) / (lo + 0.05), 2)


def load_font_face_css() -> str:
    """Embed bundled Funnel Display & Funnel Sans TTFs if present in repo."""
    font_dir = REPO_ROOT / "app" / "src" / "main" / "res" / "font"
    css_parts: list[str] = []
    for fname, family in [
        ("funnel_display.ttf", "Funnel Display"),
        ("funnel_sans.ttf", "Funnel Sans"),
    ]:
        fpath = font_dir / fname
        if fpath.exists():
            b64 = base64.b64encode(fpath.read_bytes()).decode("ascii")
            css_parts.append(
                f"""
                @font-face {{
                  font-family: '{family}';
                  src: url(data:font/ttf;base64,{b64}) format('truetype');
                  font-weight: 100 900;
                  font-style: normal;
                }}
                """
            )
    return "\n".join(css_parts)


def art_svg(seed: int, w: int = 240, h: int = 160) -> str:
    """Synthetic geometric artwork inspired by AtlasTokens.SyntheticArt (zero real media)."""
    palettes = [
        ("#46686D", "#B6C4B4", "#2B4643", "#E8DFC8"),
        ("#3B4D7A", "#93A8D8", "#1F2A4D", "#E2E8F8"),
        ("#6C5B4B", "#D8C2A8", "#3E3228", "#F3E8D8"),
        ("#4D6A54", "#A8C6A2", "#283D2E", "#E3EFE0"),
        ("#5E4B6E", "#C4B1D6", "#31243D", "#EAE2F2"),
        ("#7A5248", "#E0B4A4", "#472B24", "#F7E4DC"),
    ]
    c1, c2, c3, c4 = palettes[seed % len(palettes)]
    sun_x = 45 + (seed * 37) % 150
    sun_y = 32 + (seed * 19) % 45
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" '
        f'width="100%" height="100%" preserveAspectRatio="xMidYMid slice">'
        f'<defs><linearGradient id="g{seed}" x1="0" y1="0" x2="0" y2="1">'
        f'<stop offset="0%" stop-color="{c4}"/><stop offset="100%" stop-color="{c2}"/>'
        f"</linearGradient></defs>"
        f'<rect width="{w}" height="{h}" fill="url(#g{seed})"/>'
        f'<circle cx="{sun_x}" cy="{sun_y}" r="22" fill="{c4}" opacity="0.9"/>'
        f'<path d="M0 {h} L{w*0.28:.0f} {h*0.48:.0f} L{w*0.58:.0f} {h*0.72:.0f} '
        f'L{w*0.85:.0f} {h*0.42:.0f} L{w} {h*0.68:.0f} L{w} {h} Z" fill="{c1}"/>'
        f'<path d="M0 {h} L{w*0.36:.0f} {h*0.66:.0f} L{w*0.74:.0f} {h*0.84:.0f} '
        f'L{w} {h*0.62:.0f} L{w} {h} Z" fill="{c3}" opacity="0.82"/>'
        f"</svg>"
    )


def icon_svg(name: str, color: str = "currentColor", size: int = 66) -> str:
    paths = {
        "back": '<path d="M15 18l-6-6 6-6" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>',
        "more": '<circle cx="12" cy="5" r="1.8" fill="currentColor"/><circle cx="12" cy="12" r="1.8" fill="currentColor"/><circle cx="12" cy="19" r="1.8" fill="currentColor"/>',
        "search": '<circle cx="11" cy="11" r="6.5" fill="none" stroke="currentColor" stroke-width="2.2"/><path d="M16 16l4.5 4.5" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/>',
        "view": '<rect x="3.5" y="4.5" width="7" height="7" rx="1.5" fill="none" stroke="currentColor" stroke-width="2"/><rect x="13.5" y="4.5" width="7" height="7" rx="1.5" fill="none" stroke="currentColor" stroke-width="2"/><rect x="3.5" y="14.5" width="7" height="5.5" rx="1.5" fill="none" stroke="currentColor" stroke-width="2"/><rect x="13.5" y="14.5" width="7" height="5.5" rx="1.5" fill="none" stroke="currentColor" stroke-width="2"/>',
        "heart": '<path d="M12 20.5s-7.5-4.8-9.2-9.2C1.6 8.2 3.8 5 7 5c2 0 3.6 1.1 5 2.8C13.4 6.1 15 5 17 5c3.2 0 5.4 3.2 4.2 6.3-1.7 4.4-9.2 9.2-9.2 9.2z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>',
        "edit": '<path d="M4 20h4l10.5-10.5a2 2 0 0 0-2.8-2.8L5.2 17.2 4 20z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>',
        "share": '<circle cx="18" cy="5" r="2.5" fill="none" stroke="currentColor" stroke-width="2"/><circle cx="6" cy="12" r="2.5" fill="none" stroke="currentColor" stroke-width="2"/><circle cx="18" cy="19" r="2.5" fill="none" stroke="currentColor" stroke-width="2"/><path d="M8.3 10.8l7.4-4.6M8.3 13.2l7.4 4.6" stroke="currentColor" stroke-width="2"/>',
        "trash": '<path d="M4 7h16M9 7V4.5h6V7M6.5 7l1 13h9l1-13" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
        "check_box": '<rect x="4" y="4" width="16" height="16" rx="4" fill="none" stroke="currentColor" stroke-width="2"/><path d="M8.5 12.2l2.4 2.4 4.8-5.2" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
        "folder_plus": '<path d="M3 7a2 2 0 0 1 2-2h4.2l2 2H19a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7z" fill="none" stroke="currentColor" stroke-width="2"/><path d="M12 10.5v5M9.5 13h5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>',
        "reorder": '<path d="M5 8h14M5 12h14M5 16h14" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/>',
        "rename": '<path d="M4 17.5V20h2.5L16.8 9.7l-2.5-2.5L4 17.5zM18.6 7.9a1.2 1.2 0 0 0 0-1.7l-1.8-1.8a1.2 1.2 0 0 0-1.7 0l-1.4 1.4 2.5 2.5 2.4-0.4z" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linejoin="round"/>',
        "image": '<rect x="3.5" y="4.5" width="17" height="15" rx="2.5" fill="none" stroke="currentColor" stroke-width="2"/><circle cx="9" cy="9.5" r="1.5" fill="currentColor"/><path d="M4.5 17l4.5-4.5 3.5 3.5 2.5-2.5 4.5 3.5" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"/>',
        "hide": '<path d="M3 12s3.5-6 9-6 9 6 9 6-3.5 6-9 6-9-6-9-6z" fill="none" stroke="currentColor" stroke-width="2"/><path d="M4 4l16 16" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>',
        "info": '<circle cx="12" cy="12" r="9" fill="none" stroke="currentColor" stroke-width="2"/><path d="M12 11v5M12 8h.01" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/>',
        "copy": '<rect x="8" y="8" width="11" height="11" rx="2" fill="none" stroke="currentColor" stroke-width="2"/><path d="M15 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v7a2 2 0 0 0 2 2h2" fill="none" stroke="currentColor" stroke-width="2"/>',
        "move": '<path d="M3 7a2 2 0 0 1 2-2h4.2l2 2H19a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7z" fill="none" stroke="currentColor" stroke-width="2"/><path d="M9 13h6M13 10.5L15.5 13 13 15.5" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>',
        "person": '<circle cx="12" cy="8.5" r="3.5" fill="none" stroke="currentColor" stroke-width="2"/><path d="M5 19.5c1.5-3.2 4.1-4.8 7-4.8s5.5 1.6 7 4.8" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>',
        "sparkle": '<path d="M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8L12 3z" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linejoin="round"/>',
        "shield": '<path d="M12 3l7 3v5.5c0 4.5-3 8.1-7 9.5-4-1.4-7-5-7-9.5V6l7-3z" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>',
    }
    return (
        f'<svg viewBox="0 0 24 24" width="{size}" height="{size}" '
        f'style="color:{color};flex-shrink:0;display:block">{paths.get(name, "")}</svg>'
    )


def focus_badge(num: int) -> str:
    return f'<span class="focus-badge" aria-hidden="true">{num}</span>'


class Focus:
    """Hands out TalkBack focus numbers in reading order.

    A counter that is off (background behind a modal menu, sheet or dialog) returns no
    badge, and the matching container carries data-inert so the geometry check can prove
    that background controls are excluded from focus while the modal is open.
    """

    def __init__(self, on: bool = True) -> None:
        self.n = 0
        self.on = on

    def b(self) -> str:
        if not self.on:
            return ""
        self.n += 1
        return focus_badge(self.n)


OFF = Focus(on=False)

# Android 14+ nonlinear font scaling table for fontScale 2.0, copied from AOSP
# frameworks/base core/java/android/content/res/FontScaleConverterFactory.java
# (scaleKey 2f). Sizes between points are linearly interpolated, as in FontScaleConverterImpl.
FONT_SCALE_2_FROM_SP = [8.0, 10.0, 12.0, 14.0, 18.0, 20.0, 24.0, 30.0, 100.0]
FONT_SCALE_2_TO_DP = [16.0, 20.0, 24.0, 26.0, 30.0, 34.0, 36.0, 38.0, 100.0]
FONT_SCALE_MAPPING = {
    "fontScale": 2.0,
    "source": "AOSP FontScaleConverterFactory scaleKey 2f table (Android 14+ nonlinear font scaling)",
    "fromSp": FONT_SCALE_2_FROM_SP,
    "toDp": FONT_SCALE_2_TO_DP,
    "interpolation": "piecewise linear between table points, as FontScaleConverterImpl",
    "appliesTo": "every text size and line height in the frame (sp)",
    "measured": False,
    "note": "Assumed mapping for a synthetic render. Not measured on a device; runtime untested.",
}


def sp_to_dp(sp: float, font_scale: float) -> float:
    if font_scale < 1.8:
        return sp * font_scale
    xs, ys = FONT_SCALE_2_FROM_SP, FONT_SCALE_2_TO_DP
    if sp <= xs[0]:
        return sp * (ys[0] / xs[0])
    for i in range(1, len(xs)):
        if sp <= xs[i]:
            t = (sp - xs[i - 1]) / (xs[i] - xs[i - 1])
            return ys[i - 1] + t * (ys[i] - ys[i - 1])
    return sp


IME_INSET_DP = 310
IME_LABEL = f"Assumed synthetic IME inset · {IME_INSET_DP} dp · runtime untested"


def esc(s: str) -> str:
    return html.escape(s)


def status_bar_html(theme: str, landscape: bool = False) -> str:
    if landscape:
        return """
        <div class="status-bar landscape-status" data-inset="status">
          <span>11:42</span>
          <span class="inset-tag">Top cutout/status inset · 24 dp</span>
          <span>5G · 92%</span>
        </div>
        """
    return """
    <div class="status-bar" data-inset="status">
      <span>11:42</span>
      <span class="inset-tag">Status inset · 36 dp</span>
      <span>5G · 92%</span>
    </div>
    """


def gesture_bar_html(landscape: bool = False) -> str:
    return """
    <div class="gesture-bar" data-inset="gesture">
      <div class="gesture-pill"></div>
      <span class="inset-tag gesture-tag">Gesture inset · 20 dp</span>
    </div>
    """


def inert_attr(inert: bool) -> str:
    return ' data-inert="true"' if inert else ""


def bottom_slab_html(fc: Focus, active: str = "collections", inert: bool = False) -> str:
    pic_cls = "slab-tab active" if active == "pictures" else "slab-tab"
    col_cls = "slab-tab active" if active == "collections" else "slab-tab"
    f = fc if not inert else OFF
    return f"""
    <div class="bottom-dock"{inert_attr(inert)}>
    <div class="slab-row">
      <div class="nav-slab" role="tablist">
        <button class="{pic_cls}" data-hit="true" data-label="Pictures">{f.b()}<span>Pictures</span></button>
        <button class="{col_cls}" data-hit="true" data-label="Collections">{f.b()}<span>Collections</span></button>
      </div>
      <button class="search-sphere" data-hit="true" data-label="Search">{f.b()}{icon_svg("search", "#FFFFFF", 64)}</button>
    </div>
    </div>
    """


def ime_keyboard_html() -> str:
    rows = [
        ["q", "w", "e", "r", "t", "y", "u", "i", "o", "p"],
        ["a", "s", "d", "f", "g", "h", "j", "k", "l"],
        ["⇧", "z", "x", "c", "v", "b", "n", "m", "⌫"],
    ]
    rows_html = ""
    for r in rows:
        keys = "".join(f'<div class="ime-key">{esc(k)}</div>' for k in r)
        rows_html += f'<div class="ime-row">{keys}</div>'
    return f"""
    <div class="ime-panel" data-inset="ime" data-ime-source="assumed-synthetic">
      <div class="ime-header">
        <span class="inset-tag" data-ime-label="true">{esc(IME_LABEL)}</span>
      </div>
      {rows_html}
      <div class="ime-row">
        <div class="ime-key wide">?123</div>
        <div class="ime-key space">English</div>
        <div class="ime-key wide done">Done</div>
      </div>
    </div>
    """


def snackbar_html(msg: str, fc: Focus, action: str | None = None, action_label: str | None = None, cls: str = "") -> str:
    btn = ""
    if action:
        btn = (
            f'<button class="snackbar-action" data-hit="true" data-label="{esc(action_label or action)}">'
            f"{fc.b()}<span>{esc(action)}</span></button>"
        )
    return (
        f'<div class="atlas-snackbar {cls}" role="status" aria-live="polite" data-snackbar="true">'
        f'<span class="snackbar-msg">{esc(msg)}</span>{btn}</div>'
    )


# Album rows: (title, subtitle, seeds, volume badge, empty)
ROW_CAMERA = ("Camera", "4.812 photos, Internal DCIM/Camera, system album", [0, 1, 2, 3], "Internal", False)
ROW_TRIPS = ("Trips", "42 photos, Internal DCIM/Trips", [2, 4, 5, 1], "Internal", False)
ROW_TRIPS_SD = ("Trips", "18 photos, SD card DCIM/Trips", [5, 0, 3, 2], "SD card", False)
ROW_SUMMER_EMPTY = ("Summer 2026", "0 photos, Internal Pictures/Summer 2026", [], "Empty", True)
ROW_SUMMER_ONE = ("Summer 2026", "1 photo, Internal Pictures/Summer 2026", [3], "Internal", False)


def album_row_html(row: tuple, fc: Focus, highlight: bool = False) -> str:
    title, subtitle, seeds, badge, empty = row
    badge_html = f'<span class="volume-badge">{esc(badge)}</span>' if badge else ""
    if empty:
        strip = '<div class="empty-strip-placeholder"><span>Empty album, 0 photos</span></div>'
    else:
        widths = [250, 175, 225, 190]
        tiles = "".join(
            f'<div class="strip-tile" style="width:{widths[i % len(widths)]}px">{art_svg(s)}</div>'
            for i, s in enumerate(seeds)
        )
        strip = f'<div class="strip-row">{tiles}</div>'
    hi_cls = " highlighted-row" if highlight else ""
    return f"""
    <div class="album-row{hi_cls}" data-hit="true" data-label="Album {esc(title)}, {esc(subtitle)}">
      <div class="album-row-head">
        <div class="album-title-wrap">
          {fc.b()}
          <span class="album-name">{esc(title)}</span>
          {badge_html}
        </div>
        <span class="album-meta">{esc(subtitle)}</span>
      </div>
      {strip}
    </div>
    """


def albums_list_html(
    fc: Focus,
    rows: list[tuple],
    *,
    inert: bool = False,
    dim: bool = False,
    more_active: bool = False,
    subtitle: str = "248 albums, 12.305 photos and 45 videos",
    fast_scroll: bool = True,
    snackbar: tuple | None = None,
    highlight: int | None = None,
) -> str:
    f = OFF if inert else fc
    more_cls = "icon-btn active-trigger" if more_active else "icon-btn"
    more_color = "var(--brand-text)" if more_active else "var(--ink)"
    # Badges are handed out in reading order: header first, then rows, then fast scroll.
    b_back, b_view, b_more = f.b(), f.b(), f.b()
    rows_html = "".join(album_row_html(r, f, highlight=(i == highlight)) for i, r in enumerate(rows))
    fast = (
        f'<div class="fast-scroll-sphere" data-hit="true" data-label="Fast scroll, letter T">{f.b()}<span>T</span></div>'
        '<div class="reach-arc" aria-hidden="true"><span>One-hand thumb reach zone</span></div>'
        if fast_scroll
        else ""
    )
    body = f"""
    <div class="screen-pad{' dimmed' if dim else ''}"{inert_attr(inert)}>
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{b_back}{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Albums</h1>
        </div>
        <div class="header-actions">
          <button class="icon-btn" data-hit="true" data-label="View options">{b_view}{icon_svg("view", "var(--ink)", 64)}</button>
          <button class="{more_cls}" data-hit="true" data-label="More options">{b_more}{icon_svg("more", more_color, 66)}</button>
        </div>
      </div>
      <div class="subtitle-line">{esc(subtitle)}</div>
      <div class="album-list">{rows_html}</div>
      {fast}
    </div>
    """
    if snackbar:
        msg, action, action_label = (list(snackbar) + [None, None])[:3]
        body += f'<div class="snackbar-dock above-slab"{inert_attr(inert)}>{snackbar_html(msg, f, action, action_label)}</div>'
    body += bottom_slab_html(f, "collections", inert=inert)
    return body


def album_page_html(
    fc: Focus,
    title: str,
    sub: str,
    *,
    tiles: int = 9,
    seed0: int = 1,
    inert: bool = False,
    dim: bool = False,
    more_active: bool = False,
    empty: bool = False,
    snackbar: tuple | None = None,
) -> str:
    f = OFF if inert else fc
    more_cls = "icon-btn active-trigger" if more_active else "icon-btn"
    more_color = "var(--brand-text)" if more_active else "var(--ink)"
    if empty:
        content = """
        <div class="empty-state-card">
          <div class="empty-state-title">This album is empty.</div>
          <div class="empty-state-body">Add photos from Pictures or from a photo's More menu.</div>
        </div>
        """
    else:
        grid = "".join(f'<div class="photo-tile">{art_svg(i + seed0, 220, 220)}</div>' for i in range(tiles))
        content = f'<div class="photo-grid-3">{grid}</div>'
    body = f"""
    <div class="screen-pad{' dimmed' if dim else ''}"{inert_attr(inert)}>
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{f.b()}{icon_svg("back", "var(--ink)", 66)}</button>
          <div class="page-title-stack">
            <h1 class="screen-title compact">{esc(title)}</h1>
            <div class="page-sub">{esc(sub)}</div>
          </div>
        </div>
        <div class="header-actions">
          <button class="icon-btn" data-hit="true" data-label="View options">{f.b()}{icon_svg("view", "var(--ink)", 64)}</button>
          <button class="{more_cls}" data-hit="true" data-label="More options">{f.b()}{icon_svg("more", more_color, 66)}</button>
        </div>
      </div>
      {content}
    </div>
    """
    if snackbar:
        msg, action, action_label = (list(snackbar) + [None, None])[:3]
        body += f'<div class="snackbar-dock above-slab"{inert_attr(inert)}>{snackbar_html(msg, f, action, action_label)}</div>'
    body += bottom_slab_html(f, "collections", inert=inert)
    return body


def menu_html(fc: Focus, items: list[tuple[str, str, str]], cls: str = "top-right", footer: str = "", dark_viewer: bool = False) -> str:
    """items: (label, icon, variant) where variant is '', 'danger' or 'accent'."""
    out = []
    for label, icon, variant in items:
        if dark_viewer:
            color = "#8C9BFF" if variant == "accent" else "#F2F3F8"
        else:
            color = {"danger": "var(--error)", "accent": "var(--brand-text)"}.get(variant, "var(--ink)")
        span_cls = ' class="brand-accent"' if variant == "accent" else ""
        item_cls = "menu-item danger" if variant == "danger" else "menu-item"
        out.append(
            f'<button class="{item_cls}" role="menuitem" data-hit="true" data-label="{esc(label)}">'
            f'{fc.b()}{icon_svg(icon, color, 56)}<span{span_cls}>{esc(label)}</span></button>'
        )
    foot = f'<div class="menu-footer" role="note">{esc(footer)}</div>' if footer else ""
    return f'<div class="menu-popover {cls}" role="menu" data-modal="true">{"".join(out)}{foot}</div>'


def name_dialog_html(
    fc: Focus,
    title: str,
    value: str,
    *,
    sub: str = "",
    error: str = "",
    helper: str = "",
    save_disabled: bool = False,
    ime: bool = False,
    extra_cls: str = "",
    label: str = "Album name",
) -> str:
    state = "error" if error else "focused"
    caret = "" if error else '<span class="caret"></span>'
    sub_html = f'<div class="dialog-sub">{esc(sub)}</div>' if sub else ""
    msg_html = (
        f'<div class="field-error" role="alert">{esc(error)}</div>'
        if error
        else (f'<div class="field-helper">{esc(helper)}</div>' if helper else "")
    )
    save_cls = "primary-btn disabled" if save_disabled else "primary-btn"
    save_label = "Save, disabled" if save_disabled else "Save"
    stage_cls = "dialog-stage above-ime" if ime else "dialog-stage centered"
    clear = ' data-ime-clear="true"' if ime else ""
    return f"""
    <div class="sheet-scrim"></div>
    <div class="{stage_cls}">
      <div class="atlas-dialog {extra_cls}" role="dialog" data-modal="true"{clear}>
        <div class="dialog-title">{esc(title)}</div>
        {sub_html}
        <label class="field-label">{esc(label)}</label>
        <div class="text-input {state}" data-hit="true" data-label="{esc(label)}, {esc(value)}">
          {fc.b()}<span>{esc(value)}</span>{caret}
        </div>
        {msg_html}
        <div class="dialog-actions wrap-actions">
          <button class="text-btn" data-hit="true" data-label="Cancel">{fc.b()}<span>Cancel</span></button>
          <button class="{save_cls}" data-hit="true" data-label="{save_label}">{fc.b()}<span>Save</span></button>
        </div>
      </div>
    </div>
    {ime_keyboard_html() if ime else ""}
    """


def os_dialog_html(fc: Focus, api: str, title: str, body: str, more: int) -> str:
    return f"""
    <div class="sheet-scrim"></div>
    <div class="dialog-stage centered">
      <div class="os-dialog-card" role="dialog" data-modal="true" data-os-dialog="true">
        <div class="os-provenance-strip">PROPOSED OS DIALOG ({esc(api)}) · SYSTEM-OWNED COPY, APPROXIMATED · RUNTIME UNTESTED</div>
        <div class="os-dialog-title">{esc(title)}</div>
        <div class="os-dialog-body">{esc(body)}</div>
        <div class="os-thumb-row">
          <div class="os-thumb">{art_svg(2, 100, 100)}</div>
          <div class="os-thumb">{art_svg(4, 100, 100)}</div>
          <div class="os-thumb">{art_svg(5, 100, 100)}</div>
          <div class="os-thumb more-count">+{more}</div>
        </div>
        <div class="os-actions">
          <button class="os-btn secondary" data-hit="true" data-label="Deny">{fc.b()}<span>Deny</span></button>
          <button class="os-btn primary" data-hit="true" data-label="Allow">{fc.b()}<span>Allow</span></button>
        </div>
      </div>
    </div>
    """


def viewer_shell_html(
    fc: Focus,
    *,
    inert: bool = False,
    font_scale: float = 1.0,
    landscape: bool = False,
    date_line: str = "14 November 2026",
    place_line: str = "Trips, Rotterdam",
    overlay_html: str = "",
    snackbar: tuple | None = None,
    art_seed: int = 3,
    current_index: int = 3,
) -> str:
    f = OFF if inert else fc
    filmstrip_items = ""
    for i in range(7):
        active_cls = " current" if i == current_index else ""
        sphere = '<div class="filmstrip-sphere"></div>' if i == current_index else ""
        filmstrip_items += (
            f'<div class="filmstrip-cell{active_cls}">{sphere}'
            f'<div class="filmstrip-thumb">{art_svg(i + 2, 120, 120)}</div></div>'
        )
    slab_cls = "viewer-slab font200" if font_scale >= 1.8 else "viewer-slab"
    root_cls = "viewer-root font200-viewer" if font_scale >= 1.8 else "viewer-root"
    top = f"""
      <div class="viewer-top-scrim"{inert_attr(inert)}>
        <div class="viewer-top-bar">
          <button class="icon-btn on-dark" data-hit="true" data-label="Back">{f.b()}{icon_svg("back", "#FFFFFF", 66)}</button>
          <div class="viewer-title-block">
            <div class="viewer-date">{esc(date_line)}</div>
            <div class="viewer-place">{esc(place_line)}</div>
          </div>
          <button class="icon-btn on-dark" data-hit="true" data-label="More options">{f.b()}{icon_svg("more", "#FFFFFF", 66)}</button>
        </div>
      </div>
    """
    snk = ""
    if snackbar:
        msg, action, action_label = (list(snackbar) + [None, None])[:3]
        snk = snackbar_html(msg, f, action, action_label, cls="landscape-snk" if landscape else "viewer-snk")
    icon_px = 56 if landscape else 58

    def slab() -> str:
        return "".join(
            f'<button class="viewer-action" data-hit="true" data-label="{name}">{f.b()}{icon_svg(icon, "#FFFFFF", icon_px)}<span>{name}</span></button>'
            for name, icon in (("Favourite", "heart"), ("Edit", "edit"), ("Share", "share"), ("Delete", "trash"))
        )

    if landscape:
        snk_html = f'<div{inert_attr(inert)}>{snk}</div>' if snk else ""
        return f"""
        <div class="viewer-root landscape">
          <div class="viewer-media-bg">{art_svg(art_seed, 1200, 620)}</div>
          {top}
          {snk_html}
          <div class="viewer-bottom-scrim landscape-bottom"{inert_attr(inert)}>
            <div class="{slab_cls}" role="toolbar">{slab()}</div>
          </div>
          {overlay_html}
        </div>
        """
    return f"""
    <div class="{root_cls}">
      <div class="viewer-media-bg">{art_svg(art_seed, 900, 1200)}</div>
      {top}
      <div class="viewer-bottom-scrim"{inert_attr(inert)}>
        {snk}
        <div class="filmstrip-bar">{filmstrip_items}</div>
        <div class="{slab_cls}" role="toolbar">{slab()}</div>
      </div>
      {overlay_html}
    </div>
    """


VIEWER_MORE_ITEMS = [
    ("Details", "info", ""),
    ("Add to album", "folder_plus", "accent"),
    ("Find this person", "person", ""),
    ("Find similar", "search", ""),
    ("Edit with AI", "sparkle", ""),
    ("Swap person", "person", ""),
    ("Set as wallpaper", "image", ""),
    ("Hide", "hide", ""),
]


def details_html(
    fc: Focus,
    name: str,
    *,
    inert: bool = False,
    snackbar: tuple | None = None,
) -> str:
    f = OFF if inert else fc
    body = f"""
    <div class="screen-pad"{inert_attr(inert)}>
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{f.b()}{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title compact">Details</h1>
        </div>
      </div>
      <div class="details-card">
        <div class="details-row">
          <div>
            <div class="details-label">File name</div>
            <div class="details-value">{esc(name)}</div>
            <div class="details-sub">Internal DCIM/Trips, 4.2 MB, 4000 × 3000</div>
          </div>
          <button class="secondary-pill-btn" data-hit="true" data-label="Rename file">{f.b()}{icon_svg("rename", "var(--brand-text)", 50)}<span>Rename</span></button>
        </div>
      </div>
      <div class="details-card">
        <div class="details-label">Taken</div>
        <div class="details-value small">14 November 2026, 17:42</div>
        <div class="details-label">Place</div>
        <div class="details-value small">Rotterdam</div>
      </div>
    </div>
    """
    if snackbar:
        msg, action, action_label = (list(snackbar) + [None, None])[:3]
        body += f'<div class="snackbar-dock bottom-only"{inert_attr(inert)}>{snackbar_html(msg, f, action, action_label)}</div>'
    return body


def file_rename_dialog_html(fc: Focus, value: str, *, error: str = "", save_disabled: bool = False) -> str:
    state = "error" if error else "focused"
    caret = "" if error else '<span class="caret"></span>'
    msg = (
        f'<div class="field-error" role="alert">{esc(error)}</div>'
        if error
        else '<div class="field-helper">The .jpg ending stays the same.</div>'
    )
    save_cls = "primary-btn disabled" if save_disabled else "primary-btn"
    save_label = "Save, disabled" if save_disabled else "Save"
    return f"""
    <div class="sheet-scrim"></div>
    <div class="dialog-stage centered">
      <div class="atlas-dialog" role="dialog" data-modal="true">
        <div class="dialog-title">Rename file</div>
        <label class="field-label">File name</label>
        <div class="rename-split-field">
          <div class="text-input {state} grow" data-hit="true" data-label="File name, {esc(value)}, ending .jpg">
            {fc.b()}<span>{esc(value)}</span>{caret}
          </div>
          <div class="ext-lock" aria-hidden="true">.jpg</div>
        </div>
        {msg}
        <div class="dialog-actions">
          <button class="text-btn" data-hit="true" data-label="Cancel">{fc.b()}<span>Cancel</span></button>
          <button class="{save_cls}" data-hit="true" data-label="{save_label}">{fc.b()}<span>Save</span></button>
        </div>
      </div>
    </div>
    """


def frame(
    fid: str,
    slug: str,
    title: str,
    theme: str,
    body: str,
    *,
    states: list[str],
    notes: str,
    spec_ref: str,
    focus_note: str = "",
    sequence: str = "",
    font_scale: float = 1.0,
    landscape: bool = False,
    os_dialog: bool = False,
    viewer: bool = False,
) -> dict[str, Any]:
    return {
        "id": fid,
        "slug": slug,
        "title": title,
        "theme": theme,
        "font_scale": font_scale,
        "landscape": landscape,
        "os_dialog": os_dialog,
        "viewer": viewer,
        "spec_ref": spec_ref,
        "sequence": sequence,
        "states": states,
        "focus_note": focus_note,
        "notes": notes,
        "body": body,
    }


MENU_FOCUS_NOTE = (
    "Menu open: focus moves into the menu and stays there; the screen behind is excluded. "
    "Back or a tap outside closes it and returns focus to More options."
)
DIALOG_FOCUS_NOTE = (
    "Dialog open: focus starts in the dialog and stays there; the screen behind is excluded. "
    "Cancel or Back returns focus to the control that opened it."
)
OS_FOCUS_NOTE = (
    "System dialog: Android owns its focus order and copy; numbers show the expected order only. "
    "Atlas controls behind it are excluded."
)


def build_frame_specs() -> list[dict[str, Any]]:
    """Return every ALBUM-M1 state frame (Spec rev 2 + #1261), one state per phone."""
    fr: list[dict[str, Any]] = []
    big_rows = [ROW_CAMERA, ROW_TRIPS, ROW_TRIPS_SD, ROW_SUMMER_EMPTY]

    # ---- Albums list --------------------------------------------------------------
    fc = Focus()
    body = albums_list_html(OFF, big_rows, inert=True, more_active=True) + menu_html(
        fc, [("Select", "check_box", ""), ("New album", "folder_plus", "accent"), ("Reorder albums", "reorder", "")]
    )
    fr.append(frame(
        "F01", "F01-albums-more-light-100", "Albums More open (large library)", "light", body,
        spec_ref="Spec rev 2 · ONE-10 #1227 · Albums More: Select, New album, Reorder albums",
        sequence="Albums · menu state (closed state is F01B)",
        states=["Albums More open: Select, New album, Reorder albums", "Large library (248 albums)",
                "Same-name folders: Trips on Internal and Trips on SD card", "Durable empty album Summer 2026 listed"],
        focus_note=MENU_FOCUS_NOTE,
        notes="More follows ONE-10 order. No Settings or Hide albums here. Physical albums bind to concrete volume plus normalised relative path, never the display label.",
    ))

    fc = Focus()
    body = albums_list_html(fc, big_rows)
    fr.append(frame(
        "F01B", "F01B-albums-list-light-100", "Albums list, menu closed (focus order and reach)", "light", body,
        spec_ref="Spec rev 2 · ONE-10 #1227 · Albums list",
        sequence="Albums · closed state",
        states=["Albums list with More closed", "Volume badges tell same-name folders apart", "Empty album shown as a durable row",
                "Fast-scroll sphere and one-hand reach arc"],
        focus_note="Reading order top to bottom: header, album rows, fast scroll, then the bottom slab. Photo strips inside a row are part of the row.",
        notes="Every visible control is numbered. The reach arc is an annotation, not UI.",
    ))

    fc = Focus()
    body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{fc.b()}{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Albums</h1>
        </div>
        <div class="header-actions">
          <button class="icon-btn" data-hit="true" data-label="More options">{fc.b()}{icon_svg("more", "var(--ink)", 66)}</button>
        </div>
      </div>
      <div class="empty-state-card">
        <div class="empty-state-title">No albums yet.</div>
        <div class="empty-state-body">Create an album or add photos from Pictures to organise them here.</div>
        <button class="primary-btn" data-hit="true" data-label="New album">{fc.b()}<span>New album</span></button>
      </div>
    </div>
    {bottom_slab_html(fc)}
    """
    fr.append(frame(
        "F02", "F02-albums-empty-dark-100", "Albums empty library", "dark", body,
        spec_ref="Spec rev 2 · Quiet Frame v3 empty state",
        sequence="Albums · empty (loading is F02B)",
        states=["AtlasEmptyState: one sentence plus New album"],
        notes="Quiet Frame v3: an empty state gives one plain sentence and one next step.",
    ))

    fc = Focus()
    body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{fc.b()}{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Albums</h1>
        </div>
        <div class="header-actions">
          <button class="icon-btn" data-hit="true" data-label="More options">{fc.b()}{icon_svg("more", "var(--ink)", 66)}</button>
        </div>
      </div>
      <div class="loading-state-card" role="status" aria-live="polite">
        <div class="arc-loader" aria-hidden="true">
          <svg viewBox="0 0 120 72" width="144" height="86">
            <path d="M16 58 A48 48 0 0 1 104 58" fill="none" stroke="#2A2D4A" stroke-width="6" stroke-linecap="round"/>
            <path d="M16 58 A48 48 0 0 1 78 15" fill="none" stroke="#8C9BFF" stroke-width="6" stroke-linecap="round"/>
            <circle cx="78" cy="15" r="10" fill="#3448E0" stroke="#FFFFFF" stroke-width="3"/>
          </svg>
        </div>
        <div class="loading-text">
          <div class="loading-title">Loading albums</div>
          <div class="loading-sub">Reading 248 folders on this phone</div>
        </div>
      </div>
    </div>
    {bottom_slab_html(fc)}
    """
    fr.append(frame(
        "F02B", "F02B-albums-loading-dark-100", "Albums loading", "dark", body,
        spec_ref="Spec rev 2 · Quiet Frame v3 loading state",
        sequence="Albums · loading",
        states=["Held-sphere arc beside a plain count", "Status announced politely, no blocking banner"],
        notes="Cuts immediately under Remove animations.",
    ))

    # ---- Per-album More, hold twin, scopes -----------------------------------------
    album_items = [("Select", "check_box", ""), ("Rename", "rename", ""), ("Change cover photo", "image", ""),
                   ("Hide album", "hide", ""), ("Delete album", "trash", "danger")]
    fc = Focus()
    body = album_page_html(OFF, "Trips", "42 photos, Internal DCIM/Trips", inert=True, more_active=True) + menu_html(fc, album_items)
    fr.append(frame(
        "F03", "F03-album-more-physical-light-100", "Physical album More (eligible actions)", "light", body,
        spec_ref="Spec rev 2 · ONE-10 #1227 · Per-album More",
        sequence="Album Trips · menu state",
        states=["Inside eligible physical album (Internal DCIM/Trips)", "Select, Rename, Change cover photo, Hide album, Delete album"],
        focus_note=MENU_FOCUS_NOTE,
        notes="Delete album goes straight to Android's trash consent (F11), with no extra Atlas confirmation.",
    ))

    fc = Focus()
    sheet_items = "".join(
        f'<button class="sheet-item{" danger" if v == "danger" else ""}" data-hit="true" data-label="{esc(lbl)}">'
        f'{fc.b()}{icon_svg(ic, "var(--error)" if v == "danger" else "var(--ink)", 58)}<span>{esc(lbl)}</span></button>'
        for lbl, ic, v in album_items
    )
    body = albums_list_html(OFF, [ROW_CAMERA, ROW_TRIPS], inert=True, dim=True, fast_scroll=False, highlight=1) + f"""
    <div class="sheet-scrim"></div>
    <div class="bottom-sheet" role="dialog" data-modal="true">
      <div class="sheet-handle"></div>
      <div class="sheet-head">
        <div class="sheet-title">Trips</div>
        <div class="sheet-sub">42 photos, Internal DCIM/Trips</div>
      </div>
      <div class="sheet-list">{sheet_items}</div>
    </div>
    """
    fr.append(frame(
        "F04", "F04-album-hold-sheet-dark-100", "Album long-press sheet (twin of album More)", "dark", body,
        spec_ref="Spec rev 2 · ONE-10 #1227 · Hold shortcut twin",
        sequence="Albums · hold sheet on Trips",
        states=["Long-press on the Trips card", "Same five actions as album More (F03)", "Shortcut only, never the sole entry"],
        focus_note="Sheet open: focus moves into the sheet; the list behind is excluded. Back closes it and returns focus to the Trips card.",
        notes="ONE_ATLAS house rule: every hold has a visible button or menu twin.",
    ))

    fc = Focus()
    body = album_page_html(OFF, "Camera", "4.812 photos, Internal DCIM/Camera", inert=True, more_active=True, seed0=3) + menu_html(
        fc, [("Select", "check_box", ""), ("Change cover photo", "image", ""), ("Hide album", "hide", "")],
        footer="Camera is a system album, so Rename and Delete album aren't available here.",
    )
    fr.append(frame(
        "F05", "F05-album-scopes-protected-light-100", "System album: unsafe actions absent", "light", body,
        spec_ref="Spec rev 2 · Scope eligibility",
        sequence="Album Camera · menu state",
        states=["System album Camera: Rename and Delete album left out", "Plain reason shown inside the menu",
                "Same system rule for Screenshots and Downloads", "Other unavailable scopes, each with its own reason: virtual F05B, incomplete access F05C, Android 10 F05D"],
        focus_note=MENU_FOCUS_NOTE + " The reason line is read after the last action.",
        notes="Unsafe whole-album actions are absent rather than disabled. A stale or changed selection stops and refreshes instead of silently widening scope; API 29 never falls back to permanent deletion.",
    ))

    fc = Focus()
    body = album_page_html(OFF, "Favourites", "312 photos from 41 folders", inert=True, more_active=True, seed0=4) + menu_html(
        fc, [("Select", "check_box", "")],
        footer="Favourites gathers photos from many folders, so it can't be renamed, deleted or hidden as one album.",
    )
    fr.append(frame(
        "F05B", "F05B-album-scopes-virtual-dark-100", "Virtual album: only Select", "dark", body,
        spec_ref="Spec rev 2 · Scope eligibility · virtual albums",
        sequence="Album Favourites · menu state",
        states=["Virtual album Favourites (same rule for Recent and Videos)", "Rename, Change cover photo, Hide album and Delete album left out",
                "Reason names why: photos come from many folders"],
        focus_note=MENU_FOCUS_NOTE + " The reason line is read after the last action.",
        notes="A virtual album has no single volume and relative path, so no whole-album mutation can bind to it. Select still lets the person act on chosen photos.",
    ))

    fc = Focus()
    body = album_page_html(OFF, "Holiday", "27 of 31 photos shown, Internal DCIM/Holiday", inert=True, more_active=True, seed0=1) + menu_html(
        fc, [("Select", "check_box", ""), ("Change cover photo", "image", ""), ("Hide album", "hide", "")],
        footer="4 photos in this folder are hidden or outside Atlas's access, so Rename and Delete album aren't available.",
    )
    fr.append(frame(
        "F05C", "F05C-album-scopes-incomplete-light-100", "Physical album with incomplete access", "light", body,
        spec_ref="Spec rev 2 · Hidden/excluded membership and limited access",
        sequence="Album Holiday · menu state",
        states=["Normal-looking physical album, Internal DCIM/Holiday", "Header shows 27 of 31: not every item is visible to Atlas",
                "Rename and Delete album left out, reason differs from the system-album reason (F05)"],
        focus_note=MENU_FOCUS_NOTE + " The reason line is read after the last action.",
        notes="Covers hidden or excluded members and Android limited photo access. A whole-album rename or trash would touch items the person cannot see, so it is not offered; Select on the visible items still works.",
    ))

    fc = Focus()
    body = album_page_html(OFF, "Trips", "42 photos, Internal DCIM/Trips", inert=True, more_active=True) + menu_html(
        fc, [("Select", "check_box", ""), ("Change cover photo", "image", ""), ("Hide album", "hide", "")],
        footer="On Android 10, Atlas can't rename or delete a whole album that has photos in it. Copying photos still works.",
    )
    fr.append(frame(
        "F05D", "F05D-album-scopes-api29-light-100", "Android 10 (API 29): populated album", "light", body,
        spec_ref="Spec rev 2 · API 29 unavailable paths, no permanent fallback",
        sequence="Album Trips on Android 10 · menu state",
        states=["Same eligible album as F03, on API 29", "Rename and Delete album left out", "Copy still offered elsewhere; empty-album rename and delete still work (F07C, F07D)"],
        focus_note=MENU_FOCUS_NOTE + " The reason line is read after the last action.",
        notes="API 29 has no batch write or trash request, so Atlas never falls back to permanent deletion or per-file prompts.",
    ))

    # ---- New album / validation / empty lifecycle -----------------------------------
    fc = Focus()
    body = albums_list_html(OFF, [ROW_CAMERA], inert=True, dim=True, fast_scroll=False) + name_dialog_html(
        fc, "New album", "Summer 2026", sub="Saved in Internal storage, Pictures/Summer 2026.",
        helper="One folder name, no slashes.", ime=True,
    )
    fr.append(frame(
        "F06", "F06-new-album-dialog-ime-light-100", "New album dialog with keyboard open", "light", body,
        spec_ref="Spec rev 2 · One name dialog · Empty album creation",
        sequence="New album · typing",
        states=["New album dialog (Cancel / Save)", f"Keyboard open: assumed synthetic {IME_INSET_DP} dp inset, runtime untested",
                "Dialog clears the keyboard"],
        focus_note=DIALOG_FOCUS_NOTE,
        notes="Saving stores a durable empty-album identity (volume plus Pictures/<name>) with no fake media; it survives relaunch and appears in Add to album.",
    ))

    fc = Focus()
    body = album_page_html(OFF, "Trips", "42 photos, Internal DCIM/Trips", inert=True, dim=True) + name_dialog_html(
        fc, "Rename album", "Camera", error="An album with this name already exists", save_disabled=True,
    )
    fr.append(frame(
        "F07", "F07-rename-duplicate-dark-100", "Rename rejected: duplicate name", "dark", body,
        spec_ref="Spec rev 2 · Name validation, no merge or overwrite",
        sequence="Rename album Trips · duplicate",
        states=["Rename Trips to an existing DCIM/Camera name", "Inline error, Save disabled", "No merge, overwrite or provider auto-rename"],
        focus_note=DIALOG_FOCUS_NOTE + " The error is announced when it appears.",
        notes="Collision check is case-insensitive on the same volume and parent path. Cancel leaves Trips unchanged. Error copy reuses albumNameProblemText.",
    ))

    fc = Focus()
    body = albums_list_html(OFF, [ROW_CAMERA, ROW_TRIPS], inert=True, dim=True, fast_scroll=False) + name_dialog_html(
        fc, "New album", "Trips/2026", error='Names can\'t contain / \\ : * ? " < > |', save_disabled=True,
    )
    fr.append(frame(
        "F07B", "F07B-new-album-invalid-dark-100", "New album rejected: invalid character", "dark", body,
        spec_ref="Spec rev 2 · One folder component",
        sequence="New album · invalid name",
        states=["Path separator rejected inline", "Save disabled until the name is valid"],
        focus_note=DIALOG_FOCUS_NOTE,
        notes="Same dialog pattern as Rename. Error copy reuses albumNameProblemText.",
    ))

    fc = Focus()
    body = album_page_html(OFF, "Summer 2026", "0 photos, Internal Pictures/Summer 2026", inert=True, dim=True, empty=True) + name_dialog_html(
        fc, "Rename album", "Summer trip", sub="This album is empty, so only its name in Atlas changes.",
    )
    fr.append(frame(
        "F07C", "F07C-empty-album-rename-dark-100", "Empty album rename (no Android consent)", "dark", body,
        spec_ref="Spec rev 2 · Empty album lifecycle",
        sequence="Empty album Summer 2026 · rename",
        states=["Rename on an empty album", "Registry-only change, no media touched, no Android consent"],
        focus_note=DIALOG_FOCUS_NOTE,
        notes="Empty rename updates the local registry entry only; duplicate and invalid names use the same errors as F07 and F07B.",
    ))

    fc = Focus()
    body = albums_list_html(fc, [ROW_CAMERA, ROW_TRIPS, ROW_TRIPS_SD], snackbar=("Deleted empty album Summer 2026.",))
    fr.append(frame(
        "F07D", "F07D-empty-album-deleted-dark-100", "Empty album deleted", "dark", body,
        spec_ref="Spec rev 2 · Empty album lifecycle",
        sequence="Empty album Summer 2026 · after Delete album",
        states=["Summer 2026 gone from Albums", "Shared snackbar above the slab, no Android consent"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Registry entry removed and remembered as deleted, so a refresh never brings the placeholder back.",
    ))

    fc = Focus()
    body = albums_list_html(fc, [ROW_CAMERA, ROW_TRIPS, ROW_TRIPS_SD, ROW_SUMMER_ONE])
    fr.append(frame(
        "F07E", "F07E-first-transfer-reconciled-light-100", "Empty album after its first photo", "light", body,
        spec_ref="Spec rev 2 · First-media reconciliation",
        sequence="Empty album Summer 2026 · after first Copy",
        states=["One Summer 2026 row with 1 photo", "No leftover empty placeholder or duplicate row"],
        notes="The first real media in Pictures/Summer 2026 replaces the placeholder with the physical album identity.",
    ))

    # ---- Populated rename -----------------------------------------------------------
    fc = Focus()
    body = album_page_html(OFF, "Trips", "42 photos, Internal DCIM/Trips", inert=True, dim=True) + name_dialog_html(
        fc, "Rename album", "Summer 2026", sub="Android will ask to update 42 photos in Internal storage.",
        ime=True, extra_cls="font200-dialog",
    )
    fr.append(frame(
        "F08", "F08-rename-ime-font200-light", "Populated Rename at 200% font with keyboard open", "light", body,
        font_scale=2.0,
        spec_ref="Spec rev 2 · 200% font + keyboard · Populated rename",
        sequence="Rename album Trips · typing",
        states=["Font scale 200% via the AOSP nonlinear table (assumed, not measured)",
                f"Keyboard open: assumed synthetic {IME_INSET_DP} dp inset, runtime untested",
                "No truncation or overlap", "Save goes straight to Android consent (F09)"],
        focus_note=DIALOG_FOCUS_NOTE,
        notes="Text sizes follow Android 14+ nonlinear scaling (large text grows less than 2×). Runtime layout at 200% is untested.",
    ))

    fc = Focus()
    body = album_page_html(OFF, "Trips", "42 photos, Internal DCIM/Trips", inert=True, dim=True, seed0=0) + os_dialog_html(
        fc, "createWriteRequest", "Allow Atlas to modify these 42 items?", "Atlas wants to change where these photos are saved.", 39,
    )
    fr.append(frame(
        "F09", "F09-android-write-consent-dark-100", "Android write consent for Rename (proposed)", "dark", body,
        os_dialog=True,
        spec_ref="Spec rev 2 · API 30+ createWriteRequest · no duplicate Atlas confirm",
        sequence="Rename album Trips · Android consent",
        states=["Proposed OS dialog, copy is Android's (approximated)", "Count 42 = exact deduplicated URIs"],
        focus_note=OS_FOCUS_NOTE,
        notes="App contract: the consent is bound to an immutable plan (Internal DCIM/Trips to DCIM/Summer 2026, 42 exact URIs, at most 2,000), requeried before consent. No write happens before Allow. Activity recreation never reissues stale consent.",
    ))

    fc = Focus()
    body = album_page_html(fc, "Summer 2026", "39 photos, Internal DCIM/Summer 2026",
                           snackbar=("Moved 39 of 42 photos. 3 stayed in Trips.", "Retry 3", "Retry the 3 photos still in Trips"))
    fr.append(frame(
        "F10", "F10-rename-partial-verified-light-100", "Rename partly done: verified failures", "light", body,
        spec_ref="Spec rev 2 · Verified per-item outcome · Retry",
        sequence="Rename album Trips · result: partial",
        states=["39 verified at destination, 3 verified still at source", "Retry 3 targets only still-unmoved items after fresh validation and consent"],
        notes="Per-item destination and readability are verified; no transaction is claimed. Failed items stay readable in Trips.",
    ))

    fc = Focus()
    body = album_page_html(fc, "Summer 2026", "41 photos, Internal DCIM/Summer 2026",
                           snackbar=("Moved 41 of 42 photos. 1 couldn't be confirmed.", "Check", "Check the unconfirmed photo again"))
    fr.append(frame(
        "F10B", "F10B-rename-partial-unknown-light-100", "Rename partly done: unknown outcome", "light", body,
        spec_ref="Spec rev 2 · Unknown outcome reported separately",
        sequence="Rename album Trips · result: unknown",
        states=["41 verified moved, 1 unknown (e.g. after activity recreation)", "Unknown is never counted as moved or failed"],
        notes="Check requeries the provider for that item and reports what Android shows; it never reissues consent or guesses.",
    ))

    fc = Focus()
    body = album_page_html(fc, "Trips", "42 photos, Internal DCIM/Trips", snackbar=("Rename cancelled. Nothing was changed.",))
    fr.append(frame(
        "F10C", "F10C-rename-denied-light-100", "Rename after Android consent denied", "light", body,
        spec_ref="Spec rev 2 · Denied consent",
        sequence="Rename album Trips · result: Deny",
        states=["Back on Trips with all 42 photos", "No writes before consent"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Deny leaves the album name, path and every item unchanged.",
    ))

    fc = Focus()
    body = album_page_html(fc, "Big batch", "2.410 photos, Internal DCIM/Big batch", seed0=2,
                           snackbar=("Android allows 2,000 photos per request. This album has 2,410, so nothing was changed.",))
    fr.append(frame(
        "F10D", "F10D-rename-over-cap-light-100", "Rename refused: over the 2,000 cap", "light", body,
        spec_ref="Spec rev 2 · At most 2,000 exact URIs, no silent chunking",
        sequence="Rename album Big batch · Save tapped",
        states=["Refused before Android consent", "No silent truncation or chunking"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="The cap check runs on the deduplicated plan before any consent request.",
    ))

    # ---- Delete album to Trash ------------------------------------------------------
    fc = Focus()
    body = album_page_html(OFF, "Trips", "42 photos, Internal DCIM/Trips", inert=True, dim=True) + os_dialog_html(
        fc, "createTrashRequest", "Allow Atlas to move these 42 items to trash?", "Items in trash can be restored.", 39,
    )
    fr.append(frame(
        "F11", "F11-delete-trash-consent-dark-100", "Delete album Trips: Android trash consent (proposed)", "dark", body,
        os_dialog=True,
        spec_ref="Spec rev 2 · createTrashRequest · #1188 Trash restore",
        sequence="Delete album Trips · 1 of 3: before consent",
        states=["Eligible album shown behind: Trips, 42 photos, Internal DCIM/Trips", "Proposed OS dialog, copy is Android's (approximated)",
                "No Atlas confirmation before it, no permanent fallback"],
        focus_note=OS_FOCUS_NOTE,
        notes="App contract: exact eligible URI set of Internal DCIM/Trips only; protected albums such as Camera never reach this (F05). Nothing changes before Allow.",
    ))

    fc = Focus()
    body = albums_list_html(fc, [ROW_CAMERA, ROW_TRIPS_SD, ROW_SUMMER_EMPTY], subtitle="247 albums, 12.263 photos and 45 videos",
                            snackbar=("Moved 42 photos from Trips to Trash.", "Undo", "Undo, restore 42 photos to Trips"))
    fr.append(frame(
        "F11B", "F11B-delete-trash-done-dark-100", "Delete album Trips: after Allow", "dark", body,
        spec_ref="Spec rev 2 · Requeried trashed count · Undo",
        sequence="Delete album Trips · 2 of 3: after consent",
        states=["Trips (Internal) gone; Camera and Trips (SD card) kept", "Count from requeried trashed flags", "Undo in the shared snackbar"],
        notes="Undo uses the existing restore path and puts the 42 items back in Internal DCIM/Trips. Trash recovery inside Atlas is #1188. Unrelated or hidden items are never touched.",
    ))

    fc = Focus()
    body = albums_list_html(fc, big_rows, snackbar=("Restored 42 photos to Trips.",))
    fr.append(frame(
        "F11C", "F11C-delete-trash-undone-dark-100", "Delete album Trips: after Undo", "dark", body,
        spec_ref="Spec rev 2 · Undo restore destination",
        sequence="Delete album Trips · 3 of 3: after Undo",
        states=["Trips (Internal DCIM/Trips) back with 42 photos", "Restore destination named in the snackbar"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Restore result is requeried, as for trash; a partial restore reports its real count.",
    ))

    fc = Focus()
    body = album_page_html(fc, "Trips", "42 photos, Internal DCIM/Trips", snackbar=("Delete cancelled. Nothing was moved to Trash.",))
    fr.append(frame(
        "F11D", "F11D-delete-trash-denied-dark-100", "Delete album Trips: after Deny", "dark", body,
        spec_ref="Spec rev 2 · Denied trash consent",
        sequence="Delete album Trips · result: Deny",
        states=["Back on Trips with all 42 photos", "Album still listed, nothing trashed"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Deny changes nothing; there is no Atlas retry prompt and no permanent-delete fallback.",
    ))

    fc = Focus()
    body = album_page_html(fc, "Trips", "3 photos, Internal DCIM/Trips", tiles=3,
                           snackbar=("Moved 39 of 42 photos to Trash. 3 stayed in Trips.", "Undo", "Undo, restore the 39 trashed photos to Trips"))
    fr.append(frame(
        "F11E", "F11E-delete-trash-partial-dark-100", "Delete album Trips: partly trashed", "dark", body,
        spec_ref="Spec rev 2 · Requeried trashed flags, partial outcome",
        sequence="Delete album Trips · result: partial",
        states=["Requery finds 39 trashed, 3 not", "Trips survives with its 3 remaining photos", "Undo covers only the 39 actually trashed"],
        notes="Counts come from the IS_TRASHED requery, never from the request size. The album is removed from Albums only when every item is verified trashed (F11B).",
    ))

    fc = Focus()
    body = albums_list_html(fc, [ROW_CAMERA, ("Trips", "40 photos, Internal DCIM/Trips", [2, 4, 5, 1], "Internal", False), ROW_TRIPS_SD, ROW_SUMMER_EMPTY],
                            subtitle="248 albums, 12.303 photos and 45 videos",
                            snackbar=("Restored 40 of 42 photos to Trips. 2 are still in Trash.", "Retry 2", "Retry restoring the 2 photos still in Trash"))
    fr.append(frame(
        "F11F", "F11F-delete-trash-restore-partial-dark-100", "Delete album Trips: Undo partly restored", "dark", body,
        spec_ref="Spec rev 2 · Undo restore, partial outcome",
        sequence="Delete album Trips · after Undo: partial",
        states=["Requery finds 40 restored, 2 still trashed", "Trips back with 40 photos", "Retry targets only the 2 still in Trash"],
        notes="Restore uses the existing path; anything left in Trash stays recoverable there (#1188).",
    ))

    # ---- Viewer Add to album --------------------------------------------------------
    fc = Focus()
    body = viewer_shell_html(OFF, inert=True) + menu_html(fc, VIEWER_MORE_ITEMS, cls="viewer-more-menu", dark_viewer=True)
    fr.append(frame(
        "F12", "F12-viewer-more-open-dark-100", "Viewer More open (full #1224 menu)", "dark", body, viewer=True,
        spec_ref="Spec rev 2 · ONE-8 #1224 order · #584 / #142",
        sequence="Viewer · More open",
        states=["All eight #1224 actions in order: Details, Add to album, Find this person, Find similar, Edit with AI, Swap person, Set as wallpaper, Hide",
                "Same photo fixture as F12B, F13B to F13F, F16 and F16B"],
        focus_note=MENU_FOCUS_NOTE,
        notes="Add to album is the only new entry; every other action keeps its #1224 place. Closed viewer focus order is F13B.",
    ))

    fc = Focus()
    body = viewer_shell_html(OFF, inert=True) + f"""
    <div class="sheet-scrim"></div>
    <div class="bottom-sheet" role="dialog" data-modal="true">
      <div class="sheet-handle"></div>
      <div class="sheet-head">
        <div class="sheet-title">Add to album</div>
        <div class="sheet-sub">IMG_4021.jpg, now in Trips</div>
      </div>
      <div class="sheet-list">
        <button class="sheet-item" data-hit="true" data-label="Copy, keep it in Trips too">{fc.b()}{icon_svg("copy", "var(--brand-text)", 58)}<span>Copy<small>Keep it in Trips too</small></span></button>
        <button class="sheet-item" data-hit="true" data-label="Move, take it out of Trips">{fc.b()}{icon_svg("move", "var(--brand-text)", 58)}<span>Move<small>Take it out of Trips</small></span></button>
        <button class="text-btn sheet-cancel" data-hit="true" data-label="Cancel">{fc.b()}<span>Cancel</span></button>
      </div>
    </div>
    """
    fr.append(frame(
        "F12B", "F12B-viewer-add-to-album-choice-dark-100", "Add to album: Copy or Move", "dark", body, viewer=True,
        spec_ref="Spec rev 2 · One Atlas: Add to album, then Copy or Move",
        sequence="Viewer · after Add to album",
        states=["Menu closed, choice sheet open", "Copy and Move with plain consequences", "Cancel returns to the photo"],
        focus_note="Sheet open: focus moves into the sheet; the viewer behind is excluded. Cancel or Back returns focus to More options.",
        notes="Both choices open the existing album picker (F13) on the exact current URI.",
    ))

    fc = Focus()
    body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Cancel, back to photo">{fc.b()}{icon_svg("back", "var(--ink)", 66)}</button>
          <div class="page-title-stack">
            <h1 class="screen-title compact">Move to album</h1>
            <div class="page-sub">IMG_4021.jpg, now in Trips</div>
          </div>
        </div>
        <div class="header-actions">
          <button class="text-btn compact-btn" data-hit="true" data-label="New album">{fc.b()}<span>New album</span></button>
        </div>
      </div>
      <div class="picker-list">
        <button class="picker-row current-album" data-hit="true" data-label="Trips, current album">
          {fc.b()}
          <div class="picker-thumb">{art_svg(2, 120, 120)}</div>
          <div class="picker-info">
            <div class="picker-name">Trips <span class="volume-badge">Current album</span></div>
            <div class="picker-sub">42 photos, Internal DCIM/Trips</div>
          </div>
        </button>
        <button class="picker-row" data-hit="true" data-label="Summer 2026, empty album">
          {fc.b()}
          <div class="picker-thumb empty-thumb">0</div>
          <div class="picker-info">
            <div class="picker-name">Summer 2026 <span class="volume-badge">Empty</span></div>
            <div class="picker-sub">0 photos, Internal Pictures/Summer 2026</div>
          </div>
        </button>
        <button class="picker-row" data-hit="true" data-label="Trips, SD card">
          {fc.b()}
          <div class="picker-thumb">{art_svg(5, 120, 120)}</div>
          <div class="picker-info">
            <div class="picker-name">Trips <span class="volume-badge">SD card</span></div>
            <div class="picker-sub">18 photos, SD card DCIM/Trips</div>
          </div>
        </button>
      </div>
    </div>
    """
    fr.append(frame(
        "F13", "F13-viewer-picker-light-100", "Album picker (existing picker)", "light", body,
        spec_ref="Spec rev 2 · Existing picker, empty destination",
        sequence="Viewer · Move · picker",
        states=["Durable empty album is a valid destination", "Same-name albums told apart by volume", "Current album marked"],
        focus_note="Reading order: Cancel, New album, then albums top to bottom.",
        notes="Outcomes, each on its real screen: Cancel F13B, same album F13C, name clash F13D, failure F13E, last item F13F, only item F13G.",
    ))

    fc = Focus()
    fr.append(frame(
        "F13B", "F13B-viewer-picker-cancelled-dark-100", "Picker cancelled: same photo, unchanged", "dark",
        viewer_shell_html(fc), viewer=True,
        spec_ref="Spec rev 2 · Cancel leaves current photo",
        sequence="Viewer · Move · result: Cancel",
        states=["Back on IMG_4021.jpg in Trips", "No snackbar, nothing changed"],
        focus_note="Closed viewer reading order: Back, More options, then the slab.",
        notes="Cancel never writes and keeps the filmstrip position.",
    ))

    fc = Focus()
    fr.append(frame(
        "F13C", "F13C-viewer-same-album-dark-100", "Picked the current album: no-op", "dark",
        viewer_shell_html(fc, snackbar=("Already in Trips. Nothing was changed.",)), viewer=True,
        spec_ref="Spec rev 2 · Same-album no-op",
        sequence="Viewer · Move · result: same album",
        states=["Same photo shown", "Shared snackbar above filmstrip and slab"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Same volume and relative path is a no-op; no consent is requested.",
    ))

    fc = Focus()
    fr.append(frame(
        "F13D", "F13D-viewer-copy-name-clash-dark-100", "Copy with a name clash: saved under a new name", "dark",
        viewer_shell_html(fc, snackbar=("Copied to Trips (SD card) as IMG_4021(1).jpg.",)), viewer=True,
        spec_ref="Spec rev 2 · Collision naming per existing transfer policy",
        sequence="Viewer · Copy · result: name clash",
        states=["Copy stays on the same photo", "No overwrite; new name shown"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Naming follows freeDisplayName in AlbumTransferPlan.kt (IMG.jpg becomes IMG(1).jpg). The copy counts only once it is published and verified.",
    ))

    fc = Focus()
    fr.append(frame(
        "F13E", "F13E-viewer-move-failed-dark-100", "Move failed: original kept", "dark",
        viewer_shell_html(fc, snackbar=("Couldn't move IMG_4021.jpg. It's still in Trips.", "Retry", "Retry move")), viewer=True,
        spec_ref="Spec rev 2 · Failure preserves source",
        sequence="Viewer · Move · result: failure",
        states=["Same photo shown, still in Trips", "Retry in the shared snackbar"],
        notes="Retry revalidates and asks Android again if needed.",
    ))

    fc = Focus()
    fr.append(frame(
        "F13F", "F13F-viewer-last-item-moved-dark-100", "Moved the last photo in order: previous photo shown", "dark",
        viewer_shell_html(fc, snackbar=("Moved to Summer 2026.",), date_line="12 November 2026", place_line="Trips, Delft",
                          art_seed=5, current_index=6), viewer=True,
        spec_ref="Spec rev 2 · Move navigation",
        sequence="Viewer · Move · result: last in order",
        states=["Moved photo was last in Trips order", "Viewer shows the previous surviving photo"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Move keeps the item if still in source scope, else next surviving item, previous if it was last, else F13G.",
    ))

    fc = Focus()
    fr.append(frame(
        "F13G", "F13G-album-emptied-by-move-light-100", "Moved the only photo: back to the empty album", "light",
        album_page_html(fc, "Trips", "0 photos, Internal DCIM/Trips", empty=True, snackbar=("Moved to Summer 2026. Trips is now empty.",)),
        spec_ref="Spec rev 2 · Safe return to empty source",
        sequence="Viewer · Move · result: only item",
        states=["Viewer closed safely", "Empty source album with plain empty state"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Focus lands on Back of the album page.",
    ))

    # ---- Details file rename --------------------------------------------------------
    fc = Focus()
    fr.append(frame(
        "F14", "F14-details-file-rename-dark-100", "Details: Rename file dialog", "dark",
        details_html(OFF, "IMG_4021.jpg", inert=True) + file_rename_dialog_html(fc, "sunset_harbour"),
        spec_ref="Spec rev 2 · DISPLAY_NAME rename · ending kept",
        sequence="Details rename · typing",
        states=["Entry in Details, no new permanent viewer action", "Base name editable, .jpg locked"],
        focus_note=DIALOG_FOCUS_NOTE,
        notes="Edits DISPLAY_NAME only; extension and type preserved. API 30+ write consent runs when needed.",
    ))

    fc = Focus()
    fr.append(frame(
        "F14B", "F14B-details-file-renamed-dark-100", "Details: renamed", "dark",
        details_html(fc, "sunset_harbour.jpg", snackbar=("Renamed to sunset_harbour.jpg.",)),
        spec_ref="Spec rev 2 · Verified new name",
        sequence="Details rename · result: success",
        states=["Details refreshed with the verified name", "Same item identity in the viewer"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Name and readability are re-read from the provider before reporting success.",
    ))

    fc = Focus()
    fr.append(frame(
        "F14C", "F14C-details-file-name-clash-dark-100", "Details: name already used", "dark",
        details_html(OFF, "IMG_4021.jpg", inert=True) + file_rename_dialog_html(
            fc, "sunset_harbour", error="A file with this name already exists in Trips", save_disabled=True),
        spec_ref="Spec rev 2 · Reject collision",
        sequence="Details rename · name clash",
        states=["Inline error, Save disabled", "Original IMG_4021.jpg untouched"],
        focus_note=DIALOG_FOCUS_NOTE + " The error is announced when it appears.",
        notes="Single-file rename never auto-numbers; the person picks another name.",
    ))

    fc = Focus()
    fr.append(frame(
        "F14D", "F14D-details-file-rename-failed-dark-100", "Details: rename failed", "dark",
        details_html(fc, "IMG_4021.jpg", snackbar=("Couldn't rename. IMG_4021.jpg is unchanged.", "Retry", "Retry rename")),
        spec_ref="Spec rev 2 · Failure keeps original",
        sequence="Details rename · result: failure",
        states=["Original name shown", "Retry in the shared snackbar"],
        notes="Shown only after the provider confirms the original name is intact.",
    ))

    fc = Focus()
    fr.append(frame(
        "F14E", "F14E-details-file-rename-unknown-dark-100", "Details: rename result unknown", "dark",
        details_html(fc, "IMG_4021.jpg", snackbar=("Couldn't confirm the rename. Showing the name Android reports now.",)),
        spec_ref="Spec rev 2 · Unknown provider outcome",
        sequence="Details rename · result: unknown",
        states=["Name re-read from Android, not assumed", "Unknown reported honestly"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="No guess either way; Details shows whatever the provider returns.",
    ))

    # ---- 200% and rotation ----------------------------------------------------------
    fc = Focus()
    fr.append(frame(
        "F15", "F15-viewer-slab-font200-dark", "Viewer at 200% font", "dark",
        viewer_shell_html(fc, font_scale=2.0, place_line="Trips, Rotterdam Harbour", snackbar=("Copied to Summer 2026.",)),
        viewer=True, font_scale=2.0,
        spec_ref="Spec rev 2 · ONE-8 #1224 · 200% font",
        sequence="Viewer · after Copy",
        states=["Font scale 200% via the AOSP nonlinear table (assumed, not measured)",
                "All four slab names kept (slab wraps to two rows)", "Snackbar above filmstrip and slab"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Names wrap or the slab grows; labels are never dropped. Runtime layout at 200% is untested.",
    ))

    def landscape_menu(fc: Focus, scrolled: bool) -> str:
        items = menu_html(fc, VIEWER_MORE_ITEMS, cls="landscape-more-menu-inner", dark_viewer=True)
        items = items.replace(' role="menu" data-modal="true"', "")
        pos = "end" if scrolled else "start"
        return (
            f'<div class="menu-popover landscape-more-menu" role="menu" data-modal="true" data-scroll="true">'
            f'<div class="menu-scroll {pos}">{items}</div>'
            f'<div class="scroll-thumb {pos}" aria-hidden="true"></div></div>'
        )

    fc = Focus()
    fr.append(frame(
        "F16", "F16-viewer-rotated-more-top-dark-100", "Rotated viewer: More open, top of list", "dark",
        viewer_shell_html(OFF, inert=True, landscape=True) + landscape_menu(fc, False),
        landscape=True, viewer=True,
        spec_ref="Spec rev 2 · Rotated viewer · S24+ 2340×1080 (780×360 dp)",
        sequence="Rotated viewer · More open, scrolled to top",
        states=["Same photo as F12: all eight #1224 actions present", "Menu scrolls because 780×360 dp cannot show eight 48 dp rows at once",
                "Items below the fold are reachable by scroll and TalkBack (see F16B)"],
        focus_note=MENU_FOCUS_NOTE + " TalkBack scrolls the list as focus moves past the edge.",
        notes="Menu stays clear of the cutout/status and gesture insets.",
    ))

    fc = Focus()
    fr.append(frame(
        "F16B", "F16B-viewer-rotated-more-end-dark-100", "Rotated viewer: More open, scrolled to end", "dark",
        viewer_shell_html(OFF, inert=True, landscape=True) + landscape_menu(fc, True),
        landscape=True, viewer=True,
        spec_ref="Spec rev 2 · Rotated viewer reach",
        sequence="Rotated viewer · More open, scrolled to end",
        states=["Swap person, Set as wallpaper and Hide reached by scrolling", "Scroll thumb shows position"],
        focus_note=MENU_FOCUS_NOTE,
        notes="Same eligibility fixture as F12; nothing is dropped for the landscape layout.",
    ))

    fc = Focus()
    fr.append(frame(
        "F16C", "F16C-viewer-rotated-copied-dark-100", "Rotated viewer: after Copy", "dark",
        viewer_shell_html(fc, landscape=True, snackbar=("Copied to Summer 2026.",)),
        landscape=True, viewer=True,
        spec_ref="Spec rev 2 · Rotated viewer feedback",
        sequence="Rotated viewer · after Copy",
        states=["Shared snackbar clear of the slab", "Named slab keeps all four actions"],
        focus_note="Snackbar without an action is announced, not focused.",
        notes="Insets read at runtime on device; shown values are synthetic.",
    ))

    return fr


def render_annotation_rail(spec: dict[str, Any], tok: dict[str, str]) -> str:
    theme = spec["theme"]
    landscape = spec["landscape"]
    vp_str = "2340 × 1080 px (780 × 360 dp @ 3×)" if landscape else "1080 × 2340 px (360 × 780 dp @ 3×)"
    scale_str = f"{int(spec['font_scale'] * 100)}%"
    prov_badge = (
        '<div class="prov-badge os">SYNTHETIC FRAME · INCLUDES PROPOSED OS DIALOG (RUNTIME UNTESTED)</div>'
        if spec["os_dialog"]
        else '<div class="prov-badge syn">SYNTHETIC DESIGN FRAME · RUNTIME UNTESTED</div>'
    )
    swatches = [
        ("ground", tok["ground"], tok["ink"], tok["ground"]),
        ("surface", tok["surface"], tok["ink"], tok["surface"]),
        ("brand-fill", tok["brand_fill"], tok["on_brand"], tok["brand_fill"]),
        ("brand-text", tok["brand_text"], tok["brand_text"], tok["ground"]),
    ]
    swatch_html = "".join(
        f'<div class="swatch-row">'
        f'<span class="swatch-dot" style="background:{dot_hex};border-color:{tok["border"]}"></span>'
        f'<span class="swatch-name">{name}</span>'
        f'<span class="swatch-hex">{dot_hex}</span>'
        f'<span class="swatch-cr">{contrast_ratio(fg, bg)}:1</span>'
        f"</div>"
        for name, dot_hex, fg, bg in swatches
    )
    states_li = "".join(f"<li>{html.escape(s)}</li>" for s in spec["states"])
    seq = f'<div class="anno-seq">{html.escape(spec["sequence"])}</div>' if spec.get("sequence") else ""
    focus_note = f'<div class="anno-note">{html.escape(spec["focus_note"])}</div>' if spec.get("focus_note") else ""
    font_card = ""
    if spec["font_scale"] >= 1.8:
        pairs = ", ".join(
            f"{int(a)}→{b:g}" for a, b in zip(FONT_SCALE_2_FROM_SP, FONT_SCALE_2_TO_DP) if a <= 30
        )
        font_card = f"""
      <div class="anno-card">
        <div class="anno-head">200% font mapping (assumed)</div>
        <div class="anno-note first">AOSP FontScaleConverterFactory 2.0 table, sp→dp: {pairs}. Interpolated between points. Not measured on a device; runtime untested.</div>
      </div>"""
    ime_card = ""
    if "ime-panel" in spec["body"]:
        ime_card = f"""
      <div class="anno-card">
        <div class="anno-head">Keyboard inset (assumed)</div>
        <div class="anno-note first">{IME_INSET_DP} dp is a fixed synthetic inset, not a runtime measurement. Real IME height varies by keyboard and font scale and is read from WindowInsets on device.</div>
      </div>"""

    return f"""
    <aside class="anno-rail {'landscape-rail' if landscape else ''}">
      <div class="anno-card">
        {prov_badge}
        <div class="anno-id">{spec["id"]} · {theme.upper()} · {scale_str} FONT</div>
        <h2 class="anno-title">{html.escape(spec["title"])}</h2>
        {seq}
        <div class="anno-meta">{html.escape(spec["spec_ref"])}</div>
        <div class="anno-meta">Viewport: {vp_str}</div>
      </div>

      <div class="anno-card">
        <div class="anno-head">Covered States</div>
        <ul class="anno-list">{states_li}</ul>
      </div>

      <div class="anno-card">
        <div class="anno-head">TalkBack Focus &amp; 48 dp Targets</div>
        <ol class="anno-list focus-list" id="focus-list"></ol>
        <div class="anno-note" id="excluded-note"></div>
        {focus_note}
      </div>
      {font_card}
      {ime_card}
      <div class="anno-card">
        <div class="anno-head">Quiet Frame v3 Tokens (WCAG 2.1)</div>
        <div class="swatch-grid">{swatch_html}</div>
        <div class="anno-note">{html.escape(spec["notes"])}</div>
      </div>
    </aside>
    """


def build_html_document(spec: dict[str, Any], font_css: str) -> str:
    theme = spec["theme"]
    tok = TOKENS[theme]
    fs = spec["font_scale"]
    landscape = spec["landscape"]
    phone_w = 2340 if landscape else 1080
    phone_h = 1080 if landscape else 2340

    # Type scale at 3x density. Every sp size goes through sp_to_dp (AOSP nonlinear table at 200%).
    def sp(v: float) -> int:
        return round(sp_to_dp(v, fs) * DENSITY)

    title_px = sp(38)
    title_lh = sp(44)
    compact_title_px = sp(28)
    sec_px = sp(18)
    body_px = sp(15)
    body_lh = sp(22)
    sub_px = sp(14)
    sub_lh = sp(20)
    nav_px = sp(14)

    rail_html = render_annotation_rail(spec, tok)

    return f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<title>{spec["id"]} — {html.escape(spec["title"])}</title>
<style>
{font_css}
:root {{
  --ground: {tok["ground"]};
  --surface: {tok["surface"]};
  --ink: {tok["ink"]};
  --ink-secondary: {tok["ink_secondary"]};
  --brand-fill: {tok["brand_fill"]};
  --brand-text: {tok["brand_text"]};
  --on-brand: {tok["on_brand"]};
  --on-brand-sec: {tok["on_brand_secondary"]};
  --error: {tok["error"]};
  --error-bg: {tok["error_bg"]};
  --border: {tok["border"]};
  --scrim: {tok["scrim"]};
  --rail-bg: {tok["rail_bg"]};
  --rail-card: {tok["rail_card"]};
  --rail-border: {tok["rail_border"]};
}}
* {{ box-sizing: border-box; margin: 0; padding: 0; }}
body {{
  background: var(--rail-bg);
  color: var(--ink);
  font-family: 'Funnel Sans', 'Inter', system-ui, -apple-system, sans-serif;
  display: inline-block;
  padding: 40px;
}}
.plate {{
  display: flex;
  flex-direction: {'column' if landscape else 'row'};
  gap: 40px;
  align-items: flex-start;
}}
.phone-frame {{
  width: {phone_w}px;
  height: {phone_h}px;
  background: var(--ground);
  position: relative;
  overflow: hidden;
  border-radius: 72px;
  border: 4px solid var(--border);
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.22);
  flex-shrink: 0;
}}
.status-bar {{
  position: absolute;
  top: 0; left: 0; right: 0;
  height: 108px;
  padding: 0 48px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 36px;
  font-weight: 600;
  z-index: 60;
  border-bottom: 2px dashed rgba(140, 155, 255, 0.45);
  color: var(--ink);
}}
.status-bar.landscape-status {{
  height: 72px;
  font-size: 30px;
  color: #FFFFFF;
}}
.viewer-frame .status-bar {{
  color: #FFFFFF;
}}
.inset-tag {{
  font-size: 24px;
  font-weight: 600;
  padding: 6px 16px;
  border-radius: 999px;
  background: rgba(38, 57, 201, 0.16);
  color: var(--brand-text);
  letter-spacing: 0.01em;
}}
.viewer-frame .inset-tag {{
  background: rgba(140, 155, 255, 0.22);
  color: #DCE1FF;
}}
.gesture-bar {{
  position: absolute;
  bottom: 0; left: 0; right: 0;
  height: 60px;
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 60;
  border-top: 2px dashed rgba(140, 155, 255, 0.45);
}}
.gesture-pill {{
  width: 320px;
  height: 14px;
  border-radius: 999px;
  background: var(--ink-secondary);
  opacity: 0.55;
}}
.gesture-tag {{
  position: absolute;
  right: 36px;
  font-size: 22px;
}}
.screen-pad {{
  position: absolute;
  top: 108px;
  bottom: 60px;
  left: 0;
  right: 0;
  padding: 24px 48px 36px;
  display: flex;
  flex-direction: column;
  gap: 28px;
}}
.screen-pad.dimmed {{
  opacity: 0.42;
}}
.top-header {{
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  min-height: 156px;
}}
.header-left {{
  display: flex;
  align-items: center;
  gap: 20px;
  min-width: 0;
  flex: 1;
}}
.header-actions {{
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
}}
.screen-title {{
  font-family: 'Funnel Display', 'Funnel Sans', sans-serif;
  font-size: {title_px}px;
  line-height: {title_lh}px;
  font-weight: 700;
  letter-spacing: -0.03em;
  color: var(--brand-text);
}}
.screen-title.compact {{
  font-size: {compact_title_px}px;
  line-height: {round(compact_title_px * 1.18)}px;
}}
.page-title-stack {{
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}}
.page-sub, .subtitle-line {{
  font-size: {sub_px}px;
  line-height: {sub_lh}px;
  color: var(--ink-secondary);
}}
.icon-btn {{
  min-width: 144px;
  min-height: 144px;
  border-radius: 999px;
  border: none;
  background: transparent;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  position: relative;
  color: var(--ink);
}}
.icon-btn.active-trigger {{
  background: var(--surface);
}}
.icon-btn.on-dark {{
  color: #FFFFFF;
}}
.focus-badge {{
  position: absolute;
  top: 6px;
  left: 6px;
  width: 42px;
  height: 42px;
  border-radius: 999px;
  background: #FF6B00;
  color: #FFFFFF;
  font-size: 24px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 2px 8px rgba(0,0,0,0.3);
  z-index: 15;
}}
.album-list {{
  display: flex;
  flex-direction: column;
  gap: 28px;
}}
.album-row {{
  background: var(--surface);
  border-radius: 66px;
  padding: 30px 32px;
  min-height: 168px;
  display: flex;
  flex-direction: column;
  gap: 20px;
  position: relative;
}}
.album-row.highlighted-row {{
  outline: 6px solid var(--brand-fill);
}}
.album-row-head {{
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16px;
}}
.album-title-wrap {{
  display: flex;
  align-items: center;
  gap: 16px;
  position: relative;
  padding-left: 48px;
}}
.album-name {{
  font-size: {sec_px}px;
  font-weight: 600;
  color: var(--ink);
}}
.album-meta {{
  font-size: {sub_px}px;
  color: var(--ink-secondary);
}}
.volume-badge {{
  font-size: 30px;
  font-weight: 600;
  padding: 6px 18px;
  border-radius: 999px;
  background: var(--ground);
  color: var(--brand-text);
  border: 2px solid var(--border);
}}
.strip-row {{
  display: flex;
  gap: 6px;
  height: 170px;
  overflow: hidden;
  border-radius: 24px;
}}
.strip-tile {{
  height: 100%;
  border-radius: 24px;
  overflow: hidden;
  flex-shrink: 0;
}}
.empty-strip-placeholder {{
  height: 112px;
  border-radius: 24px;
  border: 3px dashed var(--border);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: {sub_px}px;
  color: var(--ink-secondary);
}}
.fast-scroll-sphere {{
  position: absolute;
  right: 28px;
  top: 640px;
  width: 144px;
  height: 144px;
  border-radius: 999px;
  background: var(--brand-fill);
  color: #FFFFFF;
  font-size: 46px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 6px solid #FFFFFF;
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.25);
}}
.reach-arc {{
  position: absolute;
  right: -120px;
  bottom: 180px;
  width: 820px;
  height: 820px;
  border-radius: 999px;
  border: 4px dashed rgba(38, 57, 201, 0.42);
  pointer-events: none;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding-top: 28px;
}}
.reach-arc span {{
  font-size: 26px;
  font-weight: 600;
  background: var(--ground);
  color: var(--brand-text);
  padding: 6px 18px;
  border-radius: 999px;
}}
.bottom-dock {{
  position: absolute;
  left: 0; right: 0;
  bottom: 84px;
  display: flex;
  justify-content: center;
  z-index: 30;
}}
.slab-row {{
  display: flex;
  align-items: center;
  gap: 28px;
}}
.nav-slab {{
  background: var(--brand-fill);
  border-radius: 72px;
  padding: 16px;
  display: flex;
  align-items: center;
  gap: 14px;
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.22);
}}
.slab-tab {{
  min-height: 144px;
  padding: 0 {46 if fs < 1.8 else 20}px;
  border-radius: 60px;
  border: none;
  background: transparent;
  color: var(--on-brand-sec);
  font-family: inherit;
  font-size: {nav_px}px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  position: relative;
}}
.slab-tab.active {{
  background: #FFFFFF;
  color: #2639C9;
}}
.search-sphere {{
  width: 168px;
  height: 168px;
  border-radius: 999px;
  border: none;
  background: var(--brand-fill);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  position: relative;
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.22);
}}
.menu-popover {{
  position: absolute;
  background: var(--surface);
  border: 3px solid var(--border);
  border-radius: 56px;
  padding: 20px;
  min-width: 560px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.28);
  z-index: 45;
}}
.menu-popover.top-right {{
  top: 292px;
  right: 48px;
}}
.menu-popover.viewer-more-menu {{
  top: 250px;
  right: 44px;
  background: #14152A;
  border-color: #2A2D4A;
  min-width: 590px;
}}
.menu-popover.landscape-more-menu {{
  top: 196px;
  right: 48px;
  background: #14152A;
  border-color: #2A2D4A;
  min-width: 520px;
}}
.menu-item {{
  min-height: 144px;
  padding: 0 32px;
  border-radius: 36px;
  border: none;
  background: transparent;
  color: var(--ink);
  font-family: inherit;
  font-size: {body_px}px;
  font-weight: 500;
  display: flex;
  align-items: center;
  gap: 28px;
  text-align: left;
  position: relative;
}}
.viewer-more-menu .menu-item, .landscape-more-menu .menu-item {{
  color: #F2F3F8;
  min-height: 144px;
}}
.menu-item.selected-item {{
  background: rgba(140, 155, 255, 0.16);
}}
.menu-item.danger {{
  color: var(--error);
}}
.brand-accent {{
  color: var(--brand-text);
  font-weight: 600;
}}
.photo-grid-3 {{
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}}
.photo-tile {{
  aspect-ratio: 1 / 1;
  border-radius: 18px;
  overflow: hidden;
}}
.sheet-scrim {{
  position: absolute;
  inset: 0;
  background: var(--scrim);
  z-index: 35;
}}
.bottom-sheet {{
  position: absolute;
  left: 0; right: 0; bottom: 60px;
  background: var(--surface);
  border-top-left-radius: 72px;
  border-top-right-radius: 72px;
  padding: 28px 48px 44px;
  z-index: 45;
  display: flex;
  flex-direction: column;
  gap: 24px;
  border-top: 3px solid var(--border);
}}
.sheet-handle {{
  width: 120px;
  height: 12px;
  border-radius: 999px;
  background: var(--ink-secondary);
  opacity: 0.45;
  align-self: center;
}}
.sheet-title {{
  font-size: {sec_px}px;
  font-weight: 600;
  color: var(--ink);
}}
.sheet-sub {{
  font-size: {sub_px}px;
  color: var(--ink-secondary);
  margin-top: 8px;
}}
.sheet-list {{
  display: flex;
  flex-direction: column;
  gap: 10px;
}}
.sheet-item {{
  min-height: 156px;
  padding: 0 28px;
  border-radius: 40px;
  border: none;
  background: var(--ground);
  color: var(--ink);
  font-family: inherit;
  font-size: {body_px}px;
  font-weight: 500;
  display: flex;
  align-items: center;
  gap: 28px;
  position: relative;
}}
.sheet-item.danger {{
  color: var(--error);
}}
.scope-banner {{
  background: var(--surface);
  border: 3px solid var(--border);
  border-radius: 48px;
  padding: 28px 32px;
  display: flex;
  align-items: flex-start;
  gap: 24px;
}}
.scope-banner-text {{
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: {sub_px}px;
  line-height: {sub_lh}px;
  color: var(--ink-secondary);
}}
.scope-banner-text strong {{
  color: var(--ink);
  font-size: {body_px}px;
}}
.scope-matrix-card, .outcome-matrix {{
  background: var(--surface);
  border-radius: 48px;
  padding: 28px 32px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  border: 2px solid var(--border);
}}
.scope-card-title {{
  font-size: {sec_px}px;
  font-weight: 600;
  color: var(--brand-text);
}}
.scope-row {{
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  font-size: {sub_px}px;
  color: var(--ink);
  padding-top: 10px;
  border-top: 2px solid var(--border);
}}
.scope-pill {{
  font-size: 30px;
  font-weight: 600;
  padding: 8px 20px;
  border-radius: 999px;
  background: var(--ground);
  color: var(--ink-secondary);
  white-space: nowrap;
}}
.state-section-label {{
  font-size: 34px;
  font-weight: 600;
  color: var(--brand-text);
  margin-top: 8px;
}}
.empty-state-card, .loading-state-card {{
  background: var(--surface);
  border-radius: 66px;
  padding: 48px 44px;
  display: flex;
  flex-direction: column;
  gap: 24px;
  align-items: flex-start;
  border: 2px solid var(--border);
}}
.loading-state-card {{
  flex-direction: row;
  align-items: center;
  gap: 36px;
}}
.empty-state-title, .loading-title {{
  font-size: {sec_px}px;
  font-weight: 600;
  color: var(--ink);
}}
.empty-state-body, .loading-sub {{
  font-size: {body_px}px;
  line-height: {body_lh}px;
  color: var(--ink-secondary);
}}
.primary-btn {{
  min-height: 144px;
  min-width: 240px;
  padding: 0 48px;
  border-radius: 72px;
  border: none;
  background: var(--brand-fill);
  color: var(--on-brand);
  font-family: inherit;
  font-size: {nav_px}px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  position: relative;
}}
.primary-btn.disabled {{
  opacity: 0.45;
}}
.text-btn {{
  min-height: 144px;
  min-width: 200px;
  padding: 0 36px;
  border-radius: 72px;
  border: none;
  background: transparent;
  color: var(--brand-text);
  font-family: inherit;
  font-size: {nav_px}px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  position: relative;
}}
.text-btn.compact-btn {{
  min-width: 180px;
  padding: 0 28px;
  background: var(--surface);
}}
.dialog-stage {{
  position: absolute;
  left: 48px;
  right: 48px;
  z-index: 48;
  display: flex;
  justify-content: center;
}}
.dialog-stage.above-ime {{
  bottom: 970px;
}}
.dialog-stage.centered {{
  top: 50%;
  transform: translateY(-50%);
}}
.atlas-dialog {{
  width: 100%;
  background: var(--surface);
  border: 3px solid var(--border);
  border-radius: 66px;
  padding: 44px;
  display: flex;
  flex-direction: column;
  gap: 24px;
  box-shadow: 0 24px 64px rgba(0, 0, 0, 0.34);
}}
.atlas-dialog.inline-dialog {{
  box-shadow: none;
  padding: 36px 40px;
  gap: 18px;
}}
.atlas-dialog.font200-dialog {{
  padding: 36px 40px;
  gap: 20px;
}}
.dialog-title {{
  font-family: 'Funnel Display', 'Funnel Sans', sans-serif;
  font-size: {sp(24)}px;
  font-weight: 700;
  color: var(--ink);
}}
.dialog-sub {{
  font-size: {sub_px}px;
  line-height: {sub_lh}px;
  color: var(--ink-secondary);
}}
.field-label {{
  font-size: {sub_px}px;
  font-weight: 600;
  color: var(--ink);
}}
.text-input {{
  min-height: 156px;
  border-radius: 40px;
  background: var(--ground);
  border: 4px solid var(--border);
  padding: 20px 32px;
  font-size: {body_px}px;
  line-height: {body_lh}px;
  color: var(--ink);
  display: flex;
  align-items: center;
  position: relative;
}}
.text-input.focused {{
  border-color: var(--brand-fill);
}}
.text-input.error {{
  border-color: var(--error);
  background: var(--error-bg);
}}
.caret {{
  display: inline-block;
  width: 5px;
  height: {round(body_px * 1.1)}px;
  background: var(--brand-text);
  margin-left: 6px;
}}
.field-helper {{
  font-size: {sub_px}px;
  color: var(--ink-secondary);
}}
.field-error {{
  font-size: {sub_px}px;
  line-height: {sub_lh}px;
  font-weight: 600;
  color: var(--error);
}}
.dialog-actions {{
  display: flex;
  justify-content: flex-end;
  gap: 20px;
  margin-top: 8px;
}}
.dialog-actions.wrap-actions {{
  flex-wrap: wrap;
}}
.ime-panel {{
  position: absolute;
  left: 0; right: 0; bottom: 0;
  height: 930px;
  background: #1B1D2B;
  color: #E4E7F5;
  padding: 24px 20px 76px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  z-index: 50;
  border-top: 4px dashed #8C9BFF;
}}
.ime-header {{
  display: flex;
  justify-content: center;
}}
.ime-panel .inset-tag {{
  background: rgba(140, 155, 255, 0.22);
  color: #DCE1FF;
}}
.ime-row {{
  display: flex;
  gap: 12px;
  justify-content: center;
}}
.ime-key {{
  flex: 1;
  max-width: 96px;
  height: 132px;
  border-radius: 22px;
  background: #2C2F45;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 42px;
  font-weight: 500;
}}
.ime-key.wide {{
  max-width: 200px;
  font-size: 34px;
}}
.ime-key.space {{
  max-width: 480px;
  font-size: 34px;
}}
.ime-key.done {{
  background: #3448E0;
  color: #FFFFFF;
  font-weight: 600;
}}
.lifecycle-note {{
  background: var(--surface);
  border-left: 10px solid var(--brand-fill);
  border-radius: 28px;
  padding: 26px 32px;
  font-size: {sub_px}px;
  line-height: {sub_lh}px;
  color: var(--ink);
}}
.os-dialog-card {{
  width: 100%;
  background: #1E2028;
  color: #F2F3F8;
  border: 4px dashed #FFB74D;
  border-radius: 56px;
  padding: 40px;
  display: flex;
  flex-direction: column;
  gap: 24px;
  box-shadow: 0 24px 64px rgba(0, 0, 0, 0.5);
}}
.os-dialog-card.inline-os {{
  box-shadow: none;
  padding: 36px;
}}
.os-provenance-strip {{
  font-size: 26px;
  font-weight: 700;
  letter-spacing: 0.03em;
  color: #1E1400;
  background: #FFB74D;
  padding: 10px 20px;
  border-radius: 20px;
  align-self: flex-start;
}}
.os-dialog-title {{
  font-size: 54px;
  font-weight: 600;
  color: #FFFFFF;
}}
.os-dialog-body {{
  font-size: 38px;
  line-height: 54px;
  color: #C7CBE0;
}}
.os-thumb-row {{
  display: flex;
  gap: 14px;
}}
.os-thumb {{
  width: 132px;
  height: 132px;
  border-radius: 22px;
  overflow: hidden;
}}
.os-thumb.more-count {{
  background: #2C2F45;
  color: #FFFFFF;
  font-size: 38px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}}
.os-actions {{
  display: flex;
  justify-content: flex-end;
  gap: 20px;
}}
.os-btn {{
  min-height: 144px;
  min-width: 220px;
  padding: 0 40px;
  border-radius: 72px;
  border: none;
  font-family: inherit;
  font-size: 40px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  position: relative;
}}
.os-btn.secondary {{
  background: #2C2F45;
  color: #F2F3F8;
}}
.os-btn.primary {{
  background: #8C9BFF;
  color: #0E1030;
}}
.snackbar-dock.above-slab {{
  position: absolute;
  left: 40px;
  right: 40px;
  bottom: 280px;
  z-index: 40;
}}
.atlas-snackbar {{
  background: #14152A;
  color: #F2F3F8;
  border: 2px solid #2A2D4A;
  border-radius: 44px;
  padding: 20px 28px 20px 36px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.28);
}}
.snackbar-msg {{
  font-size: {sub_px}px;
  line-height: {sub_lh}px;
  color: #F2F3F8;
}}
.snackbar-action {{
  min-height: 144px;
  min-width: 180px;
  padding: 0 32px;
  border-radius: 72px;
  border: none;
  background: rgba(140, 155, 255, 0.16);
  color: #8C9BFF;
  font-family: inherit;
  font-size: {nav_px}px;
  font-weight: 600;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  position: relative;
}}
.recovery-cards {{
  display: flex;
  flex-direction: column;
  gap: 18px;
}}
.recovery-card {{
  background: var(--surface);
  border-radius: 40px;
  padding: 24px 28px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  border: 2px solid var(--border);
}}
.recovery-label {{
  font-size: 32px;
  font-weight: 600;
  color: var(--brand-text);
}}
.snackbar-preview {{
  background: #14152A;
  color: #F2F3F8;
  border-radius: 28px;
  padding: 20px 26px;
  font-size: 36px;
  line-height: 50px;
}}
.snackbar-preview.success-snk {{
  border-left: 10px solid #8C9BFF;
}}
.snackbar-preview.error-snk {{
  background: var(--error-bg);
  color: var(--error);
  border-left: 10px solid var(--error);
}}
.viewer-root {{
  position: absolute;
  inset: 0;
  background: #000000;
  color: #FFFFFF;
}}
.viewer-media-bg {{
  position: absolute;
  top: 260px;
  left: 0;
  right: 0;
  bottom: 520px;
}}
.viewer-root.font200-viewer .viewer-media-bg {{
  top: 380px;
  bottom: 660px;
}}
.viewer-root.landscape .viewer-media-bg {{
  top: 90px;
  bottom: 90px;
  left: 220px;
  right: 220px;
}}
.viewer-top-scrim {{
  position: absolute;
  top: 108px;
  left: 0; right: 0;
  padding: 16px 32px 32px;
  background: linear-gradient(180deg, rgba(0,0,0,0.92) 0%, rgba(0,0,0,0.72) 72%, rgba(0,0,0,0) 100%);
  z-index: 25;
}}
.viewer-root.landscape .viewer-top-scrim {{
  top: 72px;
  padding: 8px 48px 16px;
}}
.viewer-top-bar {{
  display: flex;
  align-items: center;
  gap: 16px;
}}
.viewer-title-block {{
  flex: 1;
  min-width: 0;
}}
.viewer-date {{
  font-size: {sp(16)}px;
  font-weight: 600;
  color: #FFFFFF;
}}
.viewer-place {{
  font-size: {sub_px}px;
  color: #DCE1FF;
}}
.viewer-bottom-scrim {{
  position: absolute;
  left: 0; right: 0;
  bottom: 60px;
  padding: 24px 36px 24px;
  background: linear-gradient(0deg, rgba(0,0,0,0.92) 0%, rgba(0,0,0,0.68) 70%, rgba(0,0,0,0) 100%);
  display: flex;
  flex-direction: column;
  gap: 24px;
  align-items: center;
  z-index: 25;
}}
.viewer-bottom-scrim.landscape-bottom {{
  bottom: 60px;
  padding: 16px 48px 16px;
}}
.filmstrip-bar {{
  display: flex;
  align-items: flex-end;
  gap: 14px;
  padding-top: 28px;
}}
.filmstrip-cell {{
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
}}
.filmstrip-sphere {{
  width: 22px;
  height: 22px;
  border-radius: 999px;
  background: #8C9BFF;
  margin-bottom: 10px;
}}
.filmstrip-thumb {{
  width: 112px;
  height: 112px;
  border-radius: 20px;
  overflow: hidden;
  opacity: 0.72;
}}
.filmstrip-cell.current .filmstrip-thumb {{
  opacity: 1;
  border: 6px solid #FFFFFF;
}}
.viewer-slab {{
  width: 100%;
  max-width: 980px;
  background: #3448E0;
  border-radius: 72px;
  padding: 16px 20px;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
}}
.viewer-slab.font200 {{
  grid-template-columns: repeat(2, 1fr);
  border-radius: 56px;
  padding: 20px;
  gap: 14px;
}}
.viewer-action {{
  min-height: 152px;
  border-radius: 48px;
  border: none;
  background: transparent;
  color: #FFFFFF;
  font-family: inherit;
  font-size: {sp(13)}px;
  font-weight: 600;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  position: relative;
  padding: 12px 8px;
}}
.viewer-snk {{
  width: 100%;
  max-width: 980px;
}}
.landscape-snk {{
  position: absolute;
  left: 60px;
  bottom: 290px;
  max-width: 780px;
  z-index: 35;
}}
.copy-move-callout {{
  position: absolute;
  left: 44px;
  right: 44px;
  bottom: 480px;
  background: #14152A;
  border: 4px solid #8C9BFF;
  border-radius: 56px;
  padding: 28px 32px;
  z-index: 46;
  display: flex;
  flex-direction: column;
  gap: 20px;
  box-shadow: 0 20px 56px rgba(0,0,0,0.55);
}}
.callout-title {{
  font-size: 38px;
  font-weight: 600;
  color: #8C9BFF;
}}
.callout-row {{
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 20px;
}}
.sheet-choice {{
  min-height: 168px;
  border-radius: 40px;
  border: 2px solid #2A2D4A;
  background: #000000;
  color: #F2F3F8;
  font-family: inherit;
  padding: 20px 24px;
  display: flex;
  align-items: center;
  gap: 20px;
  text-align: left;
  position: relative;
}}
.sheet-choice strong {{
  display: block;
  font-size: 42px;
  color: #FFFFFF;
}}
.sheet-choice span {{
  display: block;
  font-size: 30px;
  color: #9AA0B8;
}}
.picker-list {{
  display: flex;
  flex-direction: column;
  gap: 18px;
}}
.picker-row {{
  min-height: 192px;
  background: var(--surface);
  border: 2px solid var(--border);
  border-radius: 48px;
  padding: 24px 28px;
  display: flex;
  align-items: center;
  gap: 28px;
  text-align: left;
  font-family: inherit;
  color: var(--ink);
  position: relative;
}}
.picker-row.current-album {{
  border-color: var(--brand-fill);
}}
.picker-thumb {{
  width: 140px;
  height: 140px;
  border-radius: 28px;
  overflow: hidden;
  flex-shrink: 0;
}}
.picker-thumb.empty-thumb {{
  background: var(--ground);
  border: 3px dashed var(--border);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 46px;
  font-weight: 700;
  color: var(--ink-secondary);
}}
.picker-info {{
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
}}
.picker-name {{
  font-size: {sec_px}px;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 14px;
}}
.picker-sub {{
  font-size: {sub_px}px;
  color: var(--ink-secondary);
}}
.outcome-item {{
  font-size: {sub_px}px;
  line-height: {sub_lh}px;
  color: var(--ink);
  padding-top: 10px;
  border-top: 2px solid var(--border);
}}
.details-card {{
  background: var(--surface);
  border-radius: 52px;
  padding: 32px 36px;
  border: 2px solid var(--border);
}}
.details-row {{
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
}}
.details-label {{
  font-size: 32px;
  color: var(--ink-secondary);
}}
.details-value {{
  font-size: 48px;
  font-weight: 600;
  color: var(--ink);
  margin: 4px 0;
}}
.details-sub {{
  font-size: 32px;
  color: var(--ink-secondary);
}}
.secondary-pill-btn {{
  min-height: 144px;
  padding: 0 32px;
  border-radius: 72px;
  border: 2px solid var(--border);
  background: var(--ground);
  color: var(--brand-text);
  font-family: inherit;
  font-size: 38px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  gap: 14px;
  position: relative;
  flex-shrink: 0;
}}
.rename-split-field {{
  display: flex;
  align-items: stretch;
  gap: 16px;
}}
.text-input.grow {{
  flex: 1;
}}
.ext-lock {{
  min-width: 170px;
  border-radius: 40px;
  background: var(--ground);
  border: 3px dashed var(--border);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 44px;
  font-weight: 600;
  color: var(--ink-secondary);
}}
/* Annotation rail */
.anno-rail {{
  width: 540px;
  display: flex;
  flex-direction: column;
  gap: 24px;
}}
.anno-rail.landscape-rail {{
  width: 2340px;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 24px;
}}
.anno-card {{
  background: var(--rail-card);
  border: 2px solid var(--rail-border);
  border-radius: 36px;
  padding: 28px 30px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}}
.prov-badge {{
  font-size: 20px;
  font-weight: 700;
  letter-spacing: 0.03em;
  padding: 10px 16px;
  border-radius: 16px;
}}
.prov-badge.syn {{
  background: rgba(38, 57, 201, 0.14);
  color: var(--brand-text);
}}
.prov-badge.os {{
  background: #FFB74D;
  color: #1E1400;
}}
.anno-id {{
  font-size: 24px;
  font-weight: 700;
  color: var(--brand-text);
}}
.anno-title {{
  font-family: 'Funnel Display', 'Funnel Sans', sans-serif;
  font-size: 34px;
  line-height: 42px;
  font-weight: 700;
  color: var(--ink);
}}
.anno-meta {{
  font-size: 22px;
  line-height: 30px;
  color: var(--ink-secondary);
}}
.anno-head {{
  font-size: 24px;
  font-weight: 700;
  color: var(--ink);
  text-transform: uppercase;
  letter-spacing: 0.04em;
}}
.anno-list {{
  padding-left: 26px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  font-size: 22px;
  line-height: 30px;
  color: var(--ink);
}}
.swatch-grid {{
  display: flex;
  flex-direction: column;
  gap: 10px;
}}
.swatch-row {{
  display: grid;
  grid-template-columns: 32px 1fr auto auto;
  align-items: center;
  gap: 12px;
  font-size: 21px;
}}
.swatch-dot {{
  width: 28px;
  height: 28px;
  border-radius: 8px;
  border: 2px solid;
}}
.swatch-name {{ font-weight: 600; color: var(--ink); }}
.swatch-hex {{ color: var(--ink-secondary); font-family: monospace; }}
.swatch-cr {{ font-weight: 700; color: var(--brand-text); }}
.anno-note {{
  font-size: 21px;
  line-height: 29px;
  color: var(--ink-secondary);
  margin-top: 6px;
  padding-top: 12px;
  border-top: 2px solid var(--rail-border);
}}
.menu-footer {{
  padding: 18px 32px 12px;
  font-size: {sub_px}px;
  line-height: {sub_lh}px;
  color: var(--ink-secondary);
  border-top: 2px solid var(--border);
  max-width: 640px;
}}
.menu-popover.landscape-more-menu {{
  top: 84px;
  bottom: 76px;
  right: 60px;
  padding: 20px 40px 20px 20px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}}
.menu-scroll {{
  display: flex;
  flex-direction: column;
  height: 100%;
  overflow: hidden;
}}
.menu-scroll.start {{ justify-content: flex-start; }}
.menu-scroll.end {{ justify-content: flex-end; }}
.menu-popover.landscape-more-menu-inner {{
  position: static;
  border: none;
  box-shadow: none;
  padding: 0;
  background: transparent;
  min-width: 0;
  flex-shrink: 0;
}}
.scroll-thumb {{
  position: absolute;
  right: 14px;
  width: 10px;
  height: 46%;
  border-radius: 999px;
  background: #8C9BFF;
  opacity: 0.8;
}}
.scroll-thumb.start {{ top: 24px; }}
.scroll-thumb.end {{ bottom: 24px; }}
.snackbar-dock.bottom-only {{
  position: absolute;
  left: 40px;
  right: 40px;
  bottom: 96px;
  z-index: 40;
}}
.details-value.small {{
  font-size: {sub_px}px;
  margin-bottom: 18px;
}}
.sheet-item > span {{
  text-align: left;
}}
.sheet-item span small {{
  display: block;
  font-size: {sub_px}px;
  color: var(--ink-secondary);
  font-weight: 400;
}}
.sheet-cancel {{
  align-self: flex-end;
}}
.anno-seq {{
  font-size: 24px;
  font-weight: 700;
  color: var(--ink);
  padding: 8px 14px;
  border-radius: 12px;
  background: var(--rail-bg);
  border: 2px solid var(--rail-border);
}}
.anno-note.first {{
  margin-top: 0;
  padding-top: 0;
  border-top: none;
}}
.focus-list li.clipped {{
  color: var(--ink-secondary);
}}
</style>
</head>
<body>
  <div class="plate">
    <div class="phone-frame {'viewer-frame' if spec['viewer'] else ''}" data-frame-id="{spec['id']}">
      {status_bar_html(theme, landscape=landscape)}
      {spec["body"]}
      {gesture_bar_html(landscape=landscape)}
    </div>
    {rail_html}
  </div>
</body>
</html>
"""


def find_chrome() -> str | None:
    env_path = os.environ.get("CHROME_PATH")
    if env_path and os.path.exists(env_path):
        return env_path
    for candidate in ("/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/chromium-browser", "/opt/pw-browsers/chromium"):
        if os.path.exists(candidate):
            return candidate
    return shutil.which("google-chrome") or shutil.which("chromium")


COLLECT_JS = """() => {
  const frame = document.querySelector('.phone-frame');
  const fr = frame.getBoundingClientRect();
  const hits = Array.from(frame.querySelectorAll('[data-hit="true"]')).map(el => {
    const r = el.getBoundingClientRect();
    const badge = el.querySelector('.focus-badge');
    const scroller = el.closest('[data-scroll="true"]');
    let clipped = false;
    if (scroller) {
      const sr = scroller.getBoundingClientRect();
      clipped = r.top < sr.top - 1 || r.bottom > sr.bottom + 1;
    }
    return {
      label: el.getAttribute('data-label') || el.innerText.trim().slice(0, 40),
      focus: badge ? parseInt(badge.textContent, 10) : null,
      inert: !!el.closest('[data-inert="true"]'),
      inModal: !!el.closest('[data-modal="true"]'),
      clipped,
      x: Math.round(r.left - fr.left),
      y: Math.round(r.top - fr.top),
      width: Math.round(r.width),
      height: Math.round(r.height),
      widthDp: Math.round((r.width / 3) * 10) / 10,
      heightDp: Math.round((r.height / 3) * 10) / 10,
      insideFrame: (
        r.left >= fr.left - 2 &&
        r.right <= fr.right + 2 &&
        r.top >= fr.top - 2 &&
        r.bottom <= fr.bottom + 2
      ),
    };
  });
  const ime = frame.querySelector('[data-inset="ime"]');
  const imeClearEl = frame.querySelector('[data-ime-clear="true"]');
  let imeClearancePx = null;
  if (ime && imeClearEl) {
    imeClearancePx = Math.round(ime.getBoundingClientRect().top - imeClearEl.getBoundingClientRect().bottom);
  }
  const imeLabelEl = frame.querySelector('[data-ime-label="true"]');
  const status = frame.querySelector('[data-inset="status"]');
  const gesture = frame.querySelector('[data-inset="gesture"]');

  // Fill the rail's focus list from the rendered targets, so the annotation cannot drift.
  const list = document.getElementById('focus-list');
  const focused = hits.filter(h => h.focus !== null).sort((a, b) => a.focus - b.focus);
  list.innerHTML = '';
  for (const h of focused) {
    const li = document.createElement('li');
    li.value = h.focus;
    li.textContent = `${h.label} (${Math.round(h.widthDp)}×${Math.round(h.heightDp)} dp)` + (h.clipped ? ', scroll to reach' : '');
    if (h.clipped) li.className = 'clipped';
    list.appendChild(li);
  }
  const excluded = hits.filter(h => h.inert).length;
  document.getElementById('excluded-note').textContent = excluded
    ? `${excluded} controls behind the open ${frame.querySelector('[data-os-dialog]') ? 'system dialog' : 'menu, sheet or dialog'} are excluded from focus.`
    : 'No modal open: every visible control is in the focus order.';

  const plateBox = document.querySelector('.plate').getBoundingClientRect();
  return {
    plateWidth: Math.round(plateBox.width),
    plateHeight: Math.round(plateBox.height),
    phoneWidth: Math.round(fr.width),
    phoneHeight: Math.round(fr.height),
    statusInsetPx: status ? Math.round(status.getBoundingClientRect().height) : 0,
    gestureInsetPx: gesture ? Math.round(gesture.getBoundingClientRect().height) : 0,
    imeHeightPx: ime ? Math.round(ime.getBoundingClientRect().height) : 0,
    imeInsetSource: ime ? ime.getAttribute('data-ime-source') : null,
    imeLabel: imeLabelEl ? imeLabelEl.textContent : null,
    imeClearancePx,
    modalCount: frame.querySelectorAll('[data-modal="true"]').length,
    snackbarCount: frame.querySelectorAll('[data-snackbar="true"]').length,
    hitTargets: hits,
  };
}"""


def main() -> None:
    PNG_DIR.mkdir(parents=True, exist_ok=True)
    font_css = load_font_face_css()
    specs = build_frame_specs()
    chrome_path = find_chrome()

    geometry_report: dict[str, Any] = {
        "schemaVersion": 2,
        "unit": "LPStruiksma/atlas-gallery#1261",
        "parentSpec": "LPStruiksma/atlas-gallery#1190 (Spec rev 2)",
        "provenance": "synthetic-html-playwright-chrome",
        "runtimeTested": False,
        "density": DENSITY,
        "imeInsetDp": IME_INSET_DP,
        "imeInsetSource": "assumed-synthetic",
        "fontScaleMapping": FONT_SCALE_MAPPING,
        "tokens": {
            theme: {
                "ground_ink_contrast": contrast_ratio(t["ink"], t["ground"]),
                "ground_ink_secondary_contrast": contrast_ratio(t["ink_secondary"], t["ground"]),
                "surface_ink_contrast": contrast_ratio(t["ink"], t["surface"]),
                "brand_fill_on_brand_contrast": contrast_ratio(t["on_brand"], t["brand_fill"]),
                "ground_brand_text_contrast": contrast_ratio(t["brand_text"], t["ground"]),
                "error_on_error_bg_contrast": contrast_ratio(t["error"], t["error_bg"]),
            }
            for theme, t in TOKENS.items()
        },
        "frames": [],
    }

    wanted = {f"{spec['slug']}.png" for spec in specs}
    for stale in PNG_DIR.glob("*.png"):
        if stale.name not in wanted:
            stale.unlink()
            print(f"Removed stale {stale.name}")

    with sync_playwright() as p:
        launch_kwargs: dict[str, Any] = {"headless": True, "args": ["--no-sandbox"]}
        if chrome_path:
            launch_kwargs["executable_path"] = chrome_path
        browser = p.chromium.launch(**launch_kwargs)
        context = browser.new_context(device_scale_factor=1)
        page = context.new_page()

        for spec in specs:
            landscape = spec["landscape"]
            vp_w = 2460 if landscape else 1740
            vp_h = 1700 if landscape else 2480
            page.set_viewport_size({"width": vp_w, "height": vp_h})
            html_doc = build_html_document(spec, font_css)
            page.set_content(html_doc, wait_until="load")
            page.evaluate("() => document.fonts.ready")
            metrics = page.evaluate(COLLECT_JS)

            plate = page.locator(".plate")
            out_png = PNG_DIR / f"{spec['slug']}.png"
            plate.screenshot(path=str(out_png))

            geometry_report["frames"].append({
                "id": spec["id"],
                "slug": spec["slug"],
                "png": f"png/{spec['slug']}.png",
                "title": spec["title"],
                "sequence": spec["sequence"],
                "theme": spec["theme"],
                "fontScale": spec["font_scale"],
                "landscape": landscape,
                "includesProposedOsDialog": spec["os_dialog"],
                "specRef": spec["spec_ref"],
                "states": spec["states"],
                **metrics,
            })
            focus_n = sum(1 for h in metrics["hitTargets"] if h["focus"] is not None)
            print(f"Rendered {out_png.name} ({metrics['plateWidth']}x{metrics['plateHeight']} px, "
                  f"{len(metrics['hitTargets'])} targets, {focus_n} in focus order)")

        browser.close()

    GEOMETRY_PATH.write_text(json.dumps(geometry_report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Wrote {GEOMETRY_PATH} ({len(geometry_report['frames'])} frames)")


if __name__ == "__main__":
    main()
