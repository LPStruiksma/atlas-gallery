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


def bottom_slab_html(active: str = "collections", include_focus: bool = True) -> str:
    pic_cls = "slab-tab active" if active == "pictures" else "slab-tab"
    col_cls = "slab-tab active" if active == "collections" else "slab-tab"
    f_pic = focus_badge(7) if include_focus else ""
    f_col = focus_badge(8) if include_focus else ""
    f_src = focus_badge(9) if include_focus else ""
    return f"""
    <div class="slab-row">
      <div class="nav-slab" role="tablist">
        <button class="{pic_cls}" data-hit="true" data-label="Pictures">{f_pic}<span>Pictures</span></button>
        <button class="{col_cls}" data-hit="true" data-label="Collections">{f_col}<span>Collections</span></button>
      </div>
      <button class="search-sphere" data-hit="true" data-label="Search">{f_src}{icon_svg("search", "#FFFFFF", 64)}</button>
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
        keys = "".join(f'<div class="ime-key">{html.escape(k)}</div>' for k in r)
        rows_html += f'<div class="ime-row">{keys}</div>'
    return f"""
    <div class="ime-panel" data-inset="ime">
      <div class="ime-header">
        <span class="inset-tag">Android IME keyboard inset · 310 dp (runtime measured)</span>
      </div>
      {rows_html}
      <div class="ime-row">
        <div class="ime-key wide">?123</div>
        <div class="ime-key space">English</div>
        <div class="ime-key wide done">Done</div>
      </div>
    </div>
    """


def album_row_html(
    title: str,
    subtitle: str,
    seeds: list[int],
    badge: str | None = None,
    empty: bool = False,
    focus_num: int | None = None,
    highlight: bool = False,
) -> str:
    f_html = focus_badge(focus_num) if focus_num is not None else ""
    badge_html = f'<span class="volume-badge">{html.escape(badge)}</span>' if badge else ""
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
    <div class="album-row{hi_cls}" data-hit="true" data-label="Album {html.escape(title)}">
      <div class="album-row-head">
        <div class="album-title-wrap">
          {f_html}
          <span class="album-name">{html.escape(title)}</span>
          {badge_html}
        </div>
        <span class="album-meta">{html.escape(subtitle)}</span>
      </div>
      {strip}
    </div>
    """


def viewer_shell_html(
    *,
    font_scale: float = 1.0,
    landscape: bool = False,
    date_line: str = "14 November 2026",
    place_line: str = "Trips, Rotterdam",
    overlay_html: str = "",
    snackbar_html: str = "",
    show_more_focus: bool = True,
) -> str:
    f_back = focus_badge(1) if show_more_focus else ""
    f_more = focus_badge(2) if show_more_focus else ""
    f_fav = focus_badge(3) if show_more_focus else ""
    f_edit = focus_badge(4) if show_more_focus else ""
    f_share = focus_badge(5) if show_more_focus else ""
    f_del = focus_badge(6) if show_more_focus else ""
    filmstrip_items = ""
    for i in range(7):
        active_cls = " current" if i == 3 else ""
        sphere = '<div class="filmstrip-sphere"></div>' if i == 3 else ""
        filmstrip_items += (
            f'<div class="filmstrip-cell{active_cls}">{sphere}'
            f'<div class="filmstrip-thumb">{art_svg(i + 2, 120, 120)}</div></div>'
        )
    slab_cls = "viewer-slab font200" if font_scale >= 1.8 else "viewer-slab"
    root_cls = "viewer-root font200-viewer" if font_scale >= 1.8 else "viewer-root"
    if landscape:
        return f"""
        <div class="viewer-root landscape">
          <div class="viewer-media-bg">{art_svg(3, 1200, 620)}</div>
          <div class="viewer-top-scrim">
            <div class="viewer-top-bar">
              <button class="icon-btn on-dark" data-hit="true" data-label="Back">{f_back}{icon_svg("back", "#FFFFFF", 66)}</button>
              <div class="viewer-title-block">
                <div class="viewer-date">{html.escape(date_line)}</div>
                <div class="viewer-place">{html.escape(place_line)}</div>
              </div>
              <button class="icon-btn on-dark" data-hit="true" data-label="More options">{f_more}{icon_svg("more", "#FFFFFF", 66)}</button>
            </div>
          </div>
          {overlay_html}
          {snackbar_html}
          <div class="viewer-bottom-scrim landscape-bottom">
            <div class="{slab_cls}" role="toolbar">
              <button class="viewer-action" data-hit="true" data-label="Favourite">{f_fav}{icon_svg("heart", "#FFFFFF", 56)}<span>Favourite</span></button>
              <button class="viewer-action" data-hit="true" data-label="Edit">{f_edit}{icon_svg("edit", "#FFFFFF", 56)}<span>Edit</span></button>
              <button class="viewer-action" data-hit="true" data-label="Share">{f_share}{icon_svg("share", "#FFFFFF", 56)}<span>Share</span></button>
              <button class="viewer-action" data-hit="true" data-label="Delete">{f_del}{icon_svg("trash", "#FFFFFF", 56)}<span>Delete</span></button>
            </div>
          </div>
        </div>
        """
    return f"""
    <div class="{root_cls}">
      <div class="viewer-media-bg">{art_svg(3, 900, 1200)}</div>
      <div class="viewer-top-scrim">
        <div class="viewer-top-bar">
          <button class="icon-btn on-dark" data-hit="true" data-label="Back">{f_back}{icon_svg("back", "#FFFFFF", 66)}</button>
          <div class="viewer-title-block">
            <div class="viewer-date">{html.escape(date_line)}</div>
            <div class="viewer-place">{html.escape(place_line)}</div>
          </div>
          <button class="icon-btn on-dark" data-hit="true" data-label="More options">{f_more}{icon_svg("more", "#FFFFFF", 66)}</button>
        </div>
      </div>
      {overlay_html}
      <div class="viewer-bottom-scrim">
        {snackbar_html}
        <div class="filmstrip-bar">{filmstrip_items}</div>
        <div class="{slab_cls}" role="toolbar">
          <button class="viewer-action" data-hit="true" data-label="Favourite">{f_fav}{icon_svg("heart", "#FFFFFF", 58)}<span>Favourite</span></button>
          <button class="viewer-action" data-hit="true" data-label="Edit">{f_edit}{icon_svg("edit", "#FFFFFF", 58)}<span>Edit</span></button>
          <button class="viewer-action" data-hit="true" data-label="Share">{f_share}{icon_svg("share", "#FFFFFF", 58)}<span>Share</span></button>
          <button class="viewer-action" data-hit="true" data-label="Delete">{f_del}{icon_svg("trash", "#FFFFFF", 58)}<span>Delete</span></button>
        </div>
      </div>
    </div>
    """


def build_frame_specs() -> list[dict[str, Any]]:
    """Return all 16 frame definitions covering ALBUM-M1 Spec rev 2 + #1261."""
    frames: list[dict[str, Any]] = []

    # F01: Albums More (large library, volume disambiguation, reach arc, insets, 48dp, focus)
    f01_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{focus_badge(1)}{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Albums</h1>
        </div>
        <div class="header-actions">
          <button class="icon-btn" data-hit="true" data-label="View options">{focus_badge(2)}{icon_svg("view", "var(--ink)", 64)}</button>
          <button class="icon-btn active-trigger" data-hit="true" data-label="More options">{focus_badge(3)}{icon_svg("more", "var(--brand-text)", 66)}</button>
        </div>
      </div>
      <div class="subtitle-line">248 albums, 12.305 photos and 45 videos</div>
      <div class="album-list">
        {album_row_html("Camera", "4.812 photos, System", [0, 1, 2, 3], badge="Internal", focus_num=4)}
        {album_row_html("Trips", "42 photos, DCIM/Trips", [2, 4, 5, 1], badge="Internal", focus_num=5)}
        {album_row_html("Trips", "18 photos, DCIM/Trips", [5, 0, 3, 2], badge="SD card", focus_num=6)}
        {album_row_html("Summer 2026", "0 photos, Created in Atlas", [], badge="Empty", empty=True)}
      </div>
      <div class="fast-scroll-sphere" data-hit="true" data-label="Fast scroll T"><span>T</span></div>
      <div class="reach-arc" aria-hidden="true"><span>One-hand thumb reach zone</span></div>
    </div>
    <div class="menu-popover top-right" role="menu">
      <button class="menu-item" data-hit="true" data-label="Select">{icon_svg("check_box", "var(--ink)", 58)}<span>Select</span></button>
      <button class="menu-item" data-hit="true" data-label="New album">{icon_svg("folder_plus", "var(--brand-text)", 58)}<span class="brand-accent">New album</span></button>
      <button class="menu-item" data-hit="true" data-label="Reorder albums">{icon_svg("reorder", "var(--ink)", 58)}<span>Reorder albums</span></button>
    </div>
    <div class="bottom-dock">{bottom_slab_html("collections", include_focus=True)}</div>
    """
    frames.append({
        "id": "F01",
        "slug": "F01-albums-more-light-100",
        "title": "Albums More menu, large library & volume disambiguation",
        "theme": "light",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · ONE-10 #1227 · Albums More (Select / New album / Reorder albums)",
        "states": ["Albums More open", "Large library (248 albums)", "Same-name folders on Internal vs SD card", "Durable empty album visible", "Fast-scroll sphere + one-hand reach arc"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 View sheet (48×48 dp)",
            "3 More options — expanded (48×48 dp)",
            "4 Camera album row (system)",
            "5 Trips (Internal · DCIM/Trips)",
            "6 Trips (SD card · DCIM/Trips)",
            "7–9 Bottom slab (Pictures, Collections, Search sphere)",
        ],
        "notes": "More follows ONE-10 order (Select, New album, Reorder albums). No Settings or Hide albums in More. Physical albums bind to concrete volume + normalized relative path.",
        "body": f01_body,
    })

    # F02: Empty & Loading states (Dark 100%)
    f02_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{focus_badge(1)}{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Albums</h1>
        </div>
        <div class="header-actions">
          <button class="icon-btn" data-hit="true" data-label="More options">{focus_badge(2)}{icon_svg("more", "var(--ink)", 66)}</button>
        </div>
      </div>

      <div class="state-section-label">State A: Empty library (AtlasEmptyState)</div>
      <div class="empty-state-card">
        <div class="empty-state-title">No albums yet.</div>
        <div class="empty-state-body">Create an album or add photos from Pictures to organise them here.</div>
        <button class="primary-btn" data-hit="true" data-label="New album">{focus_badge(3)}<span>New album</span></button>
      </div>

      <div class="state-section-label">State B: Loading library (Quiet Frame held-sphere arc)</div>
      <div class="loading-state-card">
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
    <div class="bottom-dock">{bottom_slab_html("collections", include_focus=False)}</div>
    """
    frames.append({
        "id": "F02",
        "slug": "F02-albums-empty-loading-dark-100",
        "title": "Albums Empty state & Loading state",
        "theme": "dark",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · Quiet Frame v3 Empty & Loading · ONE-12",
        "states": ["AtlasEmptyState (one sentence + New album CTA)", "Quiet Frame held-sphere arc loader", "No decorative grid or blocking banner"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 More options (48×48 dp)",
            "3 New album primary button (min 48 dp)",
        ],
        "notes": "Follows Quiet Frame v3: Empty state gives one plain sentence and one next step; Loading shows the held sphere climbing an arc beside a plain count. Cuts immediately under Remove animations.",
        "body": f02_body,
    })

    # F03: Inside physical album More menu (Light 100%)
    f03_grid = "".join(
        f'<div class="photo-tile">{art_svg(i + 1, 220, 220)}</div>' for i in range(9)
    )
    f03_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{focus_badge(1)}{icon_svg("back", "var(--ink)", 66)}</button>
          <div class="page-title-stack">
            <h1 class="screen-title compact">Trips</h1>
            <div class="page-sub">42 photos, Internal DCIM/Trips</div>
          </div>
        </div>
        <div class="header-actions">
          <button class="icon-btn" data-hit="true" data-label="View options">{focus_badge(2)}{icon_svg("view", "var(--ink)", 64)}</button>
          <button class="icon-btn active-trigger" data-hit="true" data-label="More options">{focus_badge(3)}{icon_svg("more", "var(--brand-text)", 66)}</button>
        </div>
      </div>
      <div class="photo-grid-3">{f03_grid}</div>
    </div>
    <div class="menu-popover top-right" role="menu">
      <button class="menu-item" data-hit="true" data-label="Select">{focus_badge(4)}{icon_svg("check_box", "var(--ink)", 58)}<span>Select</span></button>
      <button class="menu-item" data-hit="true" data-label="Rename">{focus_badge(5)}{icon_svg("rename", "var(--ink)", 58)}<span>Rename</span></button>
      <button class="menu-item" data-hit="true" data-label="Change cover photo">{focus_badge(6)}{icon_svg("image", "var(--ink)", 58)}<span>Change cover photo</span></button>
      <button class="menu-item" data-hit="true" data-label="Hide album">{focus_badge(7)}{icon_svg("hide", "var(--ink)", 58)}<span>Hide album</span></button>
      <button class="menu-item danger" data-hit="true" data-label="Delete album">{focus_badge(8)}{icon_svg("trash", "var(--error)", 58)}<span>Delete album</span></button>
    </div>
    """
    frames.append({
        "id": "F03",
        "slug": "F03-album-more-physical-light-100",
        "title": "Physical album More menu (eligible actions)",
        "theme": "light",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · ONE-10 #1227 · Per-album More menu",
        "states": ["Inside eligible physical album (Internal · DCIM/Trips)", "More menu: Select, Rename, Change cover photo, Hide album, Delete album", "Exact ONE-10 ordering and vocabulary"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 View options (48×48 dp)",
            "3 More options — expanded (48×48 dp)",
            "4–8 Menu items (each ≥ 48 dp height)",
        ],
        "notes": "Physical album identified by volume + normalized relative path. Delete album triggers Android createTrashRequest directly (no extra Atlas confirm dialog).",
        "body": f03_body,
    })

    # F04: Long-press hold sheet twin (Dark 100%)
    f04_body = f"""
    <div class="screen-pad dimmed">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Albums</h1>
        </div>
        <div class="header-actions">
          <button class="icon-btn" data-hit="true" data-label="More options">{icon_svg("more", "var(--ink)", 66)}</button>
        </div>
      </div>
      <div class="album-list">
        {album_row_html("Camera", "4.812 photos, System", [0, 1, 2, 3], badge="Internal")}
        {album_row_html("Trips", "42 photos, DCIM/Trips", [2, 4, 5, 1], badge="Internal", highlight=True)}
      </div>
    </div>
    <div class="sheet-scrim"></div>
    <div class="bottom-sheet" role="dialog">
      <div class="sheet-handle"></div>
      <div class="sheet-head">
        <div class="sheet-title">Trips</div>
        <div class="sheet-sub">42 photos in Internal storage (DCIM/Trips). Shortcut twin of album More.</div>
      </div>
      <div class="sheet-list">
        <button class="sheet-item" data-hit="true" data-label="Select">{focus_badge(1)}{icon_svg("check_box", "var(--ink)", 58)}<span>Select</span></button>
        <button class="sheet-item" data-hit="true" data-label="Rename">{focus_badge(2)}{icon_svg("rename", "var(--ink)", 58)}<span>Rename</span></button>
        <button class="sheet-item" data-hit="true" data-label="Change cover photo">{focus_badge(3)}{icon_svg("image", "var(--ink)", 58)}<span>Change cover photo</span></button>
        <button class="sheet-item" data-hit="true" data-label="Hide album">{focus_badge(4)}{icon_svg("hide", "var(--ink)", 58)}<span>Hide album</span></button>
        <button class="sheet-item danger" data-hit="true" data-label="Delete album">{focus_badge(5)}{icon_svg("trash", "var(--error)", 58)}<span>Delete album</span></button>
      </div>
    </div>
    """
    frames.append({
        "id": "F04",
        "slug": "F04-album-hold-sheet-dark-100",
        "title": "Album card long-press sheet (visible twin of More)",
        "theme": "dark",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · ONE-10 #1227 · Long-press shortcut twin",
        "states": ["Long-press sheet on Trips album card", "Exact same 5 actions as per-album More (F03)", "Shortcut only — never the sole entry point"],
        "focus_order": [
            "1 Select (≥ 52 dp)",
            "2 Rename (≥ 52 dp)",
            "3 Change cover photo (≥ 52 dp)",
            "4 Hide album (≥ 52 dp)",
            "5 Delete album (≥ 52 dp)",
        ],
        "notes": "Matches ONE_ATLAS house rule 'Gestures: every hold has a visible button or menu twin'. Action availability mirrors F03 eligibility rules.",
        "body": f04_body,
    })

    # F05: Protected / system / virtual / incomplete scopes (Light 100%)
    f05_grid = "".join(
        f'<div class="photo-tile">{art_svg(i + 3, 220, 220)}</div>' for i in range(6)
    )
    f05_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{focus_badge(1)}{icon_svg("back", "var(--ink)", 66)}</button>
          <div class="page-title-stack">
            <h1 class="screen-title compact">Camera</h1>
            <div class="page-sub">4.812 photos, System album</div>
          </div>
        </div>
        <div class="header-actions">
          <button class="icon-btn active-trigger" data-hit="true" data-label="More options">{focus_badge(2)}{icon_svg("more", "var(--brand-text)", 66)}</button>
        </div>
      </div>

      <div class="photo-grid-3">{f05_grid}</div>

      <div class="scope-banner">
        {icon_svg("shield", "var(--brand-text)", 56)}
        <div class="scope-banner-text">
          <strong>Protected system scope</strong>
          <span>System albums (Camera, Screenshots, Downloads) and virtual or incomplete scopes cannot be renamed or deleted as a whole album.</span>
        </div>
      </div>

      <div class="scope-matrix-card">
        <div class="scope-card-title">Scope availability contract (Spec rev 2)</div>
        <div class="scope-row"><span>System (Camera, Screenshots, Downloads)</span><span class="scope-pill">No Rename / Delete</span></div>
        <div class="scope-row"><span>Virtual (Favourites, Recent, Videos)</span><span class="scope-pill">No Rename / Delete</span></div>
        <div class="scope-row"><span>Hidden/excluded items or Limited access</span><span class="scope-pill">No whole-album mutation</span></div>
        <div class="scope-row"><span>Android 10 (API 29) populated album</span><span class="scope-pill">No batch rename / trash</span></div>
      </div>
    </div>
    <div class="menu-popover top-right" role="menu">
      <button class="menu-item" data-hit="true" data-label="Select">{focus_badge(3)}{icon_svg("check_box", "var(--ink)", 58)}<span>Select</span></button>
      <button class="menu-item" data-hit="true" data-label="Change cover photo">{focus_badge(4)}{icon_svg("image", "var(--ink)", 58)}<span>Change cover photo</span></button>
      <button class="menu-item" data-hit="true" data-label="Hide album">{focus_badge(5)}{icon_svg("hide", "var(--ink)", 58)}<span>Hide album</span></button>
    </div>
    """
    frames.append({
        "id": "F05",
        "slug": "F05-album-scopes-protected-light-100",
        "title": "Protected, system, virtual & incomplete scopes",
        "theme": "light",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · Scope eligibility & API 29 / limited access guard",
        "states": ["System album (Camera): Rename and Delete album omitted", "Clear scope notice for system/virtual/hidden/limited access", "API 29 populated batch rename/trash unavailable (no permanent fallback)"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 More options — expanded (48×48 dp)",
            "3 Select (≥ 48 dp)",
            "4 Change cover photo (≥ 48 dp)",
            "5 Hide album (≥ 48 dp)",
        ],
        "notes": "Unsafe whole-album actions are absent rather than misleadingly enabled. Hidden/excluded membership or stale selection stops and refreshes instead of silently expanding scope.",
        "body": f05_body,
    })

    # F06: New album dialog with keyboard (IME) open (Light 100%)
    f06_body = f"""
    <div class="screen-pad dimmed">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Albums</h1>
        </div>
      </div>
      <div class="album-list">
        {album_row_html("Camera", "4.812 photos, System", [0, 1, 2, 3], badge="Internal")}
      </div>
    </div>
    <div class="sheet-scrim"></div>
    <div class="dialog-stage above-ime">
      <div class="atlas-dialog" role="dialog" data-ime-clear="true">
        <div class="dialog-title">New album</div>
        <div class="dialog-sub">Creates an empty album in Internal storage (Pictures/Summer 2026). It stays visible across restarts and works in Add to album.</div>
        <label class="field-label">Album name</label>
        <div class="text-input focused" data-hit="true" data-label="Album name input">
          {focus_badge(1)}<span>Summer 2026</span><span class="caret"></span>
        </div>
        <div class="field-helper">One folder name, with no slashes or duplicates</div>
        <div class="dialog-actions">
          <button class="text-btn" data-hit="true" data-label="Cancel">{focus_badge(2)}<span>Cancel</span></button>
          <button class="primary-btn" data-hit="true" data-label="Save">{focus_badge(3)}<span>Save</span></button>
        </div>
      </div>
    </div>
    {ime_keyboard_html()}
    """
    frames.append({
        "id": "F06",
        "slug": "F06-new-album-dialog-ime-light-100",
        "title": "New album dialog with keyboard (IME) open",
        "theme": "light",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · One name dialog pattern · Empty album creation",
        "states": ["New album dialog (Cancel / Save)", "Keyboard (IME 310 dp) open", "Dialog clears IME with zero overlap", "Durable empty album persistence note"],
        "focus_order": [
            "1 Album name text field (≥ 52 dp)",
            "2 Cancel button (≥ 48 dp)",
            "3 Save primary button (≥ 48 dp)",
        ],
        "notes": "One shared name dialog pattern for New album and Rename. Saving creates a durable local empty-album identity (volume + normalized path), with no fake media or orphan rows.",
        "body": f06_body,
    })

    # F07: Rename / New album validation errors + empty album lifecycle (Dark 100%)
    f07_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Validation states</h1>
        </div>
      </div>

      <div class="state-section-label">Case A: Duplicate album name (collision rejected, no merge)</div>
      <div class="atlas-dialog inline-dialog">
        <div class="dialog-title">Rename album</div>
        <div class="text-input error" data-hit="true" data-label="Duplicate album name input">
          {focus_badge(1)}<span>Camera</span>
        </div>
        <div class="field-error">An album named “Camera” already exists on Internal storage. Choose a different name.</div>
        <div class="dialog-actions">
          <button class="text-btn" data-hit="true" data-label="Cancel">{focus_badge(2)}<span>Cancel</span></button>
          <button class="primary-btn disabled" data-hit="true" data-label="Save disabled">{focus_badge(3)}<span>Save</span></button>
        </div>
      </div>

      <div class="state-section-label">Case B: Invalid folder component (path separator rejected)</div>
      <div class="atlas-dialog inline-dialog">
        <div class="dialog-title">New album</div>
        <div class="text-input error" data-hit="true" data-label="Invalid album name input">
          {focus_badge(4)}<span>Trips/2026</span>
        </div>
        <div class="field-error">Album names cannot contain “/” or path separators.</div>
        <div class="dialog-actions">
          <button class="text-btn" data-hit="true" data-label="Cancel"><span>Cancel</span></button>
          <button class="primary-btn disabled" data-hit="true" data-label="Save disabled"><span>Save</span></button>
        </div>
      </div>

      <div class="lifecycle-note">
        <strong>Empty-album lifecycle:</strong> Empty albums can be renamed or deleted in the local registry with zero media mutation; first Copy/Move reconciles into the physical folder with no duplicate.
      </div>
    </div>
    """
    frames.append({
        "id": "F07",
        "slug": "F07-rename-validation-dark-100",
        "title": "Duplicate & invalid name validation + empty lifecycle",
        "theme": "dark",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · Name validation, collision rejection & empty lifecycle",
        "states": ["Duplicate name collision rejected (no merge/overwrite)", "Invalid path character ('/') rejected inline", "Save disabled until valid", "Empty-album registry-only rename/delete & first-media reconciliation"],
        "focus_order": [
            "1 Duplicate input with error announcement",
            "2 Cancel (≥ 48 dp)",
            "3 Save — disabled (≥ 48 dp)",
            "4 Invalid input with error announcement",
        ],
        "notes": "Rejects existing destination/filename collisions on the same volume and parent path. Cancel leaves the original album unchanged.",
        "body": f07_body,
    })

    # F08: Populated Rename dialog at 200% font scale with IME open (Light 200%)
    f08_body = f"""
    <div class="screen-pad dimmed">
      <div class="top-header">
        <div class="header-left">
          <h1 class="screen-title">Trips</h1>
        </div>
      </div>
    </div>
    <div class="sheet-scrim"></div>
    <div class="dialog-stage above-ime">
      <div class="atlas-dialog font200-dialog" role="dialog" data-ime-clear="true">
        <div class="dialog-title">Rename album</div>
        <div class="dialog-sub">Android will ask to update 42 photos in Internal storage.</div>
        <div class="text-input focused" data-hit="true" data-label="Rename input at 200 percent">
          {focus_badge(1)}<span>Summer 2026</span><span class="caret"></span>
        </div>
        <div class="dialog-actions wrap-actions">
          <button class="text-btn" data-hit="true" data-label="Cancel">{focus_badge(2)}<span>Cancel</span></button>
          <button class="primary-btn" data-hit="true" data-label="Save">{focus_badge(3)}<span>Save</span></button>
        </div>
      </div>
    </div>
    {ime_keyboard_html()}
    """
    frames.append({
        "id": "F08",
        "slug": "F08-rename-ime-font200-light",
        "title": "Populated Rename dialog at 200% font with keyboard open",
        "theme": "light",
        "font_scale": 2.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · 200% font scale + IME clearance · Populated rename",
        "states": ["200% font scale (body 2×, title 1.45×)", "Keyboard (IME 310 dp) open", "No text truncation or button overlap", "Directly proceeds to Android consent on Save (no extra confirm)"],
        "focus_order": [
            "1 Album name input (≥ 56 dp)",
            "2 Cancel button (≥ 52 dp)",
            "3 Save button (≥ 52 dp)",
        ],
        "notes": "Verifies worst-case 200% accessibility text with the 310 dp IME open on 360×780 dp S24+ portrait. Dialog stays completely above the keyboard.",
        "body": f08_body,
    })

    # F09: Conceptual Android System Write Consent (createWriteRequest) (Dark 100%)
    f09_body = f"""
    <div class="screen-pad dimmed">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{icon_svg("back", "var(--ink)", 66)}</button>
          <div class="page-title-stack">
            <h1 class="screen-title compact">Trips</h1>
            <div class="page-sub">42 photos, Internal DCIM/Trips</div>
          </div>
        </div>
      </div>
      <div class="photo-grid-3">{"".join(f'<div class="photo-tile">{art_svg(i, 220, 220)}</div>' for i in range(6))}</div>
    </div>
    <div class="sheet-scrim"></div>
    <div class="dialog-stage centered">
      <div class="os-dialog-card" role="dialog">
        <div class="os-provenance-strip">PROPOSED OS DIALOG (createWriteRequest) — RUNTIME UNTESTED</div>
        <div class="os-dialog-title">Allow Atlas to modify 42 photos?</div>
        <div class="os-dialog-body">Exact deduplicated URI plan bound to Internal storage DCIM/Trips to DCIM/Summer 2026. Revalidated before consent; cap at most 2,000 items.</div>
        <div class="os-thumb-row">
          <div class="os-thumb">{art_svg(1, 100, 100)}</div>
          <div class="os-thumb">{art_svg(2, 100, 100)}</div>
          <div class="os-thumb">{art_svg(3, 100, 100)}</div>
          <div class="os-thumb more-count">+39</div>
        </div>
        <div class="os-actions">
          <button class="os-btn secondary" data-hit="true" data-label="Deny Android consent">{focus_badge(1)}<span>Deny</span></button>
          <button class="os-btn primary" data-hit="true" data-label="Allow Android consent">{focus_badge(2)}<span>Allow</span></button>
        </div>
      </div>
    </div>
    """
    frames.append({
        "id": "F09",
        "slug": "F09-android-write-consent-dark-100",
        "title": "Conceptual Android write consent (createWriteRequest)",
        "theme": "dark",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": True,
        "spec_ref": "Spec rev 2 · API 30+ createWriteRequest · No duplicate Atlas confirm",
        "states": ["PROPOSED OS DIALOG (not drawn by Atlas)", "Exact deduplicated count (42 photos)", "No extra Atlas confirmation before OS prompt", "Activity recreation recovers verified state without reissuing stale consent"],
        "focus_order": [
            "1 Deny (OS button, ≥ 48 dp)",
            "2 Allow (OS button, ≥ 48 dp)",
        ],
        "notes": "Conceptual representation only: actual dialog chrome is rendered by Android MediaStore on API 30+. No writes happen before Allow succeeds.",
        "body": f09_body,
    })

    # F10: Denied consent, Over-cap & Partial failure recovery (Light 100%)
    f10_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{focus_badge(1)}{icon_svg("back", "var(--ink)", 66)}</button>
          <div class="page-title-stack">
            <h1 class="screen-title compact">Summer 2026</h1>
            <div class="page-sub">39 photos moved, 3 stayed in Trips</div>
          </div>
        </div>
      </div>
      <div class="photo-grid-3">{"".join(f'<div class="photo-tile">{art_svg(i + 2, 220, 220)}</div>' for i in range(6))}</div>

      <div class="recovery-cards">
        <div class="recovery-card">
          <div class="recovery-label">Denied consent outcome</div>
          <div class="snackbar-preview">
            <span>Rename cancelled. All 42 photos stayed in Trips.</span>
          </div>
        </div>
        <div class="recovery-card">
          <div class="recovery-label">Over-cap (&gt; 2,000 exact URIs) outcome</div>
          <div class="snackbar-preview">
            <span>This album has 2,410 items. Android allows up to 2,000 per request; no photos were changed.</span>
          </div>
        </div>
      </div>
    </div>
    <div class="snackbar-dock above-slab">
      <div class="atlas-snackbar" role="status">
        <span class="snackbar-msg">Moved 39 of 42 photos to Summer 2026. 3 could not be moved.</span>
        <button class="snackbar-action" data-hit="true" data-label="Retry 3 unmoved photos">{focus_badge(2)}<span>Retry 3</span></button>
      </div>
    </div>
    <div class="bottom-dock">{bottom_slab_html("collections", include_focus=False)}</div>
    """
    frames.append({
        "id": "F10",
        "slug": "F10-consent-denied-partial-light-100",
        "title": "Partial failure recovery, denied consent & over-cap feedback",
        "theme": "light",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · Non-transactional RELATIVE_PATH verification & retry",
        "states": ["Honest partial-failure snackbar above slab ('Moved 39 of 42…' + Retry 3)", "Denied consent leaves all items at source", "Over-cap (>2,000 URIs) refuses silent truncation/chunking", "Retry targets only still-unmoved items after fresh validation"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 Retry 3 snackbar action (≥ 48 dp)",
        ],
        "notes": "Shared snackbar sits above the bottom slab (no toast, no extra error screen). Verifies real per-item destination and readability rather than claiming a transaction.",
        "body": f10_body,
    })

    # F11: Delete to Trash (Conceptual OS createTrashRequest + Undo snackbar) (Dark 100%)
    f11_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{focus_badge(1)}{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title">Albums</h1>
        </div>
      </div>
      <div class="album-list compact-list">
        {album_row_html("Camera", "4.812 photos, System", [0, 1, 2, 3], badge="Internal")}
      </div>

      <div class="state-section-label">Step 1: Conceptual Android Trash consent (no extra Atlas confirm)</div>
      <div class="os-dialog-card inline-os">
        <div class="os-provenance-strip">PROPOSED OS DIALOG (createTrashRequest) — RUNTIME UNTESTED</div>
        <div class="os-dialog-title">Allow Atlas to move 42 photos to Trash?</div>
        <div class="os-dialog-body">Items remain recoverable in Trash (#1188). No permanent deletion fallback on API 29 or denied consent.</div>
        <div class="os-actions">
          <button class="os-btn secondary" data-hit="true" data-label="Deny Trash">{focus_badge(2)}<span>Deny</span></button>
          <button class="os-btn primary" data-hit="true" data-label="Allow Trash">{focus_badge(3)}<span>Allow</span></button>
        </div>
      </div>
    </div>

    <div class="snackbar-dock above-slab">
      <div class="atlas-snackbar" role="status">
        <span class="snackbar-msg">Moved 42 photos to Trash.</span>
        <button class="snackbar-action" data-hit="true" data-label="Undo move to Trash">{focus_badge(4)}<span>Undo</span></button>
      </div>
    </div>
    <div class="bottom-dock">{bottom_slab_html("collections", include_focus=False)}</div>
    """
    frames.append({
        "id": "F11",
        "slug": "F11-delete-trash-consent-undo-dark-100",
        "title": "Delete album to Trash: OS consent & Undo snackbar",
        "theme": "dark",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": True,
        "spec_ref": "Spec rev 2 · createTrashRequest + Undo / #1188 Trash restore",
        "states": ["PROPOSED OS DIALOG (createTrashRequest) with exact count (42)", "Zero extra Atlas confirmation before OS prompt", "Post-delete snackbar above slab with Undo", "No permanent deletion fallback; links #1188 Trash recovery"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 Deny (OS button, ≥ 48 dp)",
            "3 Allow (OS button, ≥ 48 dp)",
            "4 Undo snackbar action (≥ 48 dp)",
        ],
        "notes": "Requeries actual trashed flags after OS result before reporting count. Never mutates unrelated or hidden items.",
        "body": f11_body,
    })

    # F12: Viewer More -> Add to album -> Copy / Move sheet (Dark 100%)
    f12_overlay = f"""
    <div class="menu-popover viewer-more-menu" role="menu">
      <button class="menu-item" data-hit="true" data-label="Details">{icon_svg("info", "#F2F3F8", 54)}<span>Details</span></button>
      <button class="menu-item selected-item" data-hit="true" data-label="Add to album">{focus_badge(7)}{icon_svg("folder_plus", "#8C9BFF", 54)}<span class="brand-accent">Add to album</span></button>
      <button class="menu-item" data-hit="true" data-label="Find this person">{icon_svg("person", "#F2F3F8", 54)}<span>Find this person</span></button>
      <button class="menu-item" data-hit="true" data-label="Find similar">{icon_svg("search", "#F2F3F8", 54)}<span>Find similar</span></button>
      <button class="menu-item" data-hit="true" data-label="Edit with AI">{icon_svg("sparkle", "#F2F3F8", 54)}<span>Edit with AI</span></button>
      <button class="menu-item" data-hit="true" data-label="Swap person">{icon_svg("person", "#F2F3F8", 54)}<span>Swap person</span></button>
      <button class="menu-item" data-hit="true" data-label="Set as wallpaper">{icon_svg("image", "#F2F3F8", 54)}<span>Set as wallpaper</span></button>
      <button class="menu-item" data-hit="true" data-label="Hide">{icon_svg("hide", "#F2F3F8", 54)}<span>Hide</span></button>
    </div>
    <div class="copy-move-callout" role="dialog">
      <div class="callout-title">Step 2: Add to album sheet</div>
      <div class="callout-row">
        <button class="sheet-choice" data-hit="true" data-label="Copy to album">{focus_badge(8)}{icon_svg("copy", "#8C9BFF", 54)}<div><strong>Copy</strong><span>Keep original here</span></div></button>
        <button class="sheet-choice" data-hit="true" data-label="Move to album">{focus_badge(9)}{icon_svg("move", "#8C9BFF", 54)}<div><strong>Move</strong><span>Remove from this album</span></div></button>
      </div>
    </div>
    """
    f12_body = viewer_shell_html(overlay_html=f12_overlay)
    frames.append({
        "id": "F12",
        "slug": "F12-viewer-more-add-to-album-dark-100",
        "title": "Viewer More → Add to album → Copy or Move",
        "theme": "dark",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · ONE-8 #1224 · #584 / #142 coordination",
        "states": ["Viewer #000000 ground & #3448E0 lapis slab (Favourite, Edit, Share, Delete)", "Filmstrip with #8C9BFF sphere + 2 dp white ring", "Viewer More in exact ONE-8 #1224 order", "Add to album → Copy / Move choice sheet"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 More options — expanded (48×48 dp)",
            "3–6 Slab: Favourite, Edit, Share, Delete (≥ 48 dp)",
            "7 Add to album menu item (≥ 48 dp)",
            "8–9 Copy / Move sheet choices (≥ 56 dp)",
        ],
        "notes": "Uses One Atlas vocabulary ('Add to album', then Copy or Move). Retains every other More action in #1224 order and coordinates with #584/#142.",
        "body": f12_body,
    })

    # F13: Viewer Album Picker + Cancel / Same album / Collision / Failure / Last item (Light 100%)
    f13_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Cancel picker">{focus_badge(1)}{icon_svg("back", "var(--ink)", 66)}</button>
          <div class="page-title-stack">
            <h1 class="screen-title compact">Move to album</h1>
            <div class="page-sub">1 photo selected, IMG_4021.jpg</div>
          </div>
        </div>
        <div class="header-actions">
          <button class="text-btn compact-btn" data-hit="true" data-label="New album">{focus_badge(2)}<span>New album</span></button>
        </div>
      </div>

      <div class="picker-list">
        <button class="picker-row current-album" data-hit="true" data-label="Current album Trips">
          <div class="picker-thumb">{art_svg(2, 120, 120)}</div>
          <div class="picker-info">
            <div class="picker-name">Trips <span class="volume-badge">Current album</span></div>
            <div class="picker-sub">42 photos, Internal DCIM/Trips</div>
          </div>
          {focus_badge(3)}
        </button>
        <button class="picker-row" data-hit="true" data-label="Destination Summer 2026 empty">
          <div class="picker-thumb empty-thumb">0</div>
          <div class="picker-info">
            <div class="picker-name">Summer 2026 <span class="volume-badge">Empty</span></div>
            <div class="picker-sub">0 photos, Internal Pictures/Summer 2026</div>
          </div>
          {focus_badge(4)}
        </button>
        <button class="picker-row" data-hit="true" data-label="Destination Trips SD card">
          <div class="picker-thumb">{art_svg(5, 120, 120)}</div>
          <div class="picker-info">
            <div class="picker-name">Trips <span class="volume-badge">SD card</span></div>
            <div class="picker-sub">18 photos, SD card DCIM/Trips</div>
          </div>
          {focus_badge(5)}
        </button>
      </div>

      <div class="outcome-matrix">
        <div class="scope-card-title">Viewer return &amp; edge-case outcomes (Spec rev 2)</div>
        <div class="outcome-item"><strong>Cancel:</strong> Returns to IMG_4021.jpg unchanged.</div>
        <div class="outcome-item"><strong>Same album:</strong> No-op snackbar “Already in Trips. Nothing was changed.”</div>
        <div class="outcome-item"><strong>Collision:</strong> No overwrite; saved as “IMG_4021 (1).jpg” per transfer policy.</div>
        <div class="outcome-item"><strong>Failure:</strong> Original preserved; “Could not move photo. Original stayed in Trips.”</div>
        <div class="outcome-item"><strong>Last item moved:</strong> Deterministic return to empty source album (or previous surviving photo).</div>
      </div>
    </div>
    """
    frames.append({
        "id": "F13",
        "slug": "F13-viewer-picker-outcomes-light-100",
        "title": "Album picker & Copy/Move edge outcomes",
        "theme": "light",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · Viewer picker contract, empty destination & last-item nav",
        "states": ["Existing picker with durable empty album as valid destination", "Cancel leaves current photo", "Same-album no-op", "Non-destructive collision naming", "Failure preserves source", "Last-item moved returns safely"],
        "focus_order": [
            "1 Back / Cancel (48×48 dp)",
            "2 New album shortcut (≥ 48 dp)",
            "3 Trips — Current album (≥ 64 dp row)",
            "4 Summer 2026 — Empty album (≥ 64 dp row)",
            "5 Trips — SD card (≥ 64 dp row)",
        ],
        "notes": "Operates on the exact current URI. On Copy, viewer stays on the same item; on Move, advances to next surviving item, previous if last, or safe empty-album return.",
        "body": f13_body,
    })

    # F14: Details single-file rename (DISPLAY_NAME) — dialog, success & error (Dark 100%)
    f14_body = f"""
    <div class="screen-pad">
      <div class="top-header">
        <div class="header-left">
          <button class="icon-btn" data-hit="true" data-label="Back">{focus_badge(1)}{icon_svg("back", "var(--ink)", 66)}</button>
          <h1 class="screen-title compact">Details</h1>
        </div>
      </div>

      <div class="details-card">
        <div class="details-row">
          <div>
            <div class="details-label">File name</div>
            <div class="details-value">IMG_4021.jpg</div>
            <div class="details-sub">Internal DCIM/Trips, 4.2 MB, 4000 × 3000</div>
          </div>
          <button class="secondary-pill-btn" data-hit="true" data-label="Rename file">{focus_badge(2)}{icon_svg("rename", "var(--brand-text)", 50)}<span>Rename</span></button>
        </div>
      </div>

      <div class="state-section-label">Single-file rename dialog (extension preserved)</div>
      <div class="atlas-dialog inline-dialog">
        <div class="dialog-title">Rename file</div>
        <div class="rename-split-field">
          <div class="text-input focused grow" data-hit="true" data-label="Base file name">
            {focus_badge(3)}<span>sunset_harbour</span><span class="caret"></span>
          </div>
          <div class="ext-lock" aria-label="Locked extension">.jpg</div>
        </div>
        <div class="field-helper">Extension “.jpg” is preserved. API 30+ write consent runs if needed.</div>
        <div class="dialog-actions">
          <button class="text-btn" data-hit="true" data-label="Cancel rename">{focus_badge(4)}<span>Cancel</span></button>
          <button class="primary-btn" data-hit="true" data-label="Save file name">{focus_badge(5)}<span>Save</span></button>
        </div>
      </div>

      <div class="recovery-cards">
        <div class="recovery-card">
          <div class="recovery-label">Success (stable viewer identity, Details refreshed)</div>
          <div class="snackbar-preview success-snk"><span>Renamed to sunset_harbour.jpg.</span></div>
        </div>
        <div class="recovery-card">
          <div class="recovery-label">Collision / error (original IMG_4021.jpg unchanged)</div>
          <div class="snackbar-preview error-snk"><span>A file named sunset_harbour.jpg already exists in Trips. Original was not changed.</span></div>
        </div>
      </div>
    </div>
    """
    frames.append({
        "id": "F14",
        "slug": "F14-details-file-rename-dark-100",
        "title": "Details single-file rename (DISPLAY_NAME) — success & error",
        "theme": "dark",
        "font_scale": 1.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · Details DISPLAY_NAME rename · Preserved extension",
        "states": ["Details Rename entry (no new permanent viewer action)", "Editable base name + locked '.jpg' extension", "Success snackbar with stable viewer identity", "Collision / error preserves original file"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 Rename button in Details (≥ 48 dp)",
            "3 Base filename field (≥ 52 dp)",
            "4 Cancel (≥ 48 dp)",
            "5 Save (≥ 48 dp)",
        ],
        "notes": "Edits DISPLAY_NAME with extension/MIME type preserved, rejects invalid components and collisions, verifies actual name and readability after consent/write.",
        "body": f14_body,
    })

    # F15: Viewer at 200% font scale (portrait, Dark 200%)
    f15_body = viewer_shell_html(
        font_scale=2.0,
        date_line="14 November 2026",
        place_line="Trips, Rotterdam Harbour",
        snackbar_html='<div class="atlas-snackbar viewer-snk"><span class="snackbar-msg">Copied to Summer 2026.</span></div>',
    )
    frames.append({
        "id": "F15",
        "slug": "F15-viewer-slab-font200-dark",
        "title": "Viewer named slab & top chrome at 200% font scale",
        "theme": "dark",
        "font_scale": 2.0,
        "landscape": False,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · ONE-8 #1224 · 200% accessibility font check",
        "states": ["Viewer at 200% font scale", "All four named slab actions (Favourite, Edit, Share, Delete) visible without dropping labels", "Snackbar sits above filmstrip/slab", "Top date/place wraps without colliding with Back/More"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 More options (48×48 dp)",
            "3–6 Slab actions: Favourite, Edit, Share, Delete (≥ 48 dp)",
        ],
        "notes": "Meets ONE-8 #1224 accessibility rule: names do not drop or truncate at 200% font scale; the slab scales cleanly to keep all four labels legible.",
        "body": f15_body,
    })

    # F16: Rotated Viewer (Landscape 2340x1080 / 780x360 dp, Dark 100%)
    f16_overlay = f"""
    <div class="menu-popover landscape-more-menu" role="menu">
      <button class="menu-item" data-hit="true" data-label="Details">{icon_svg("info", "#F2F3F8", 50)}<span>Details</span></button>
      <button class="menu-item selected-item" data-hit="true" data-label="Add to album">{focus_badge(7)}{icon_svg("folder_plus", "#8C9BFF", 50)}<span class="brand-accent">Add to album</span></button>
      <button class="menu-item" data-hit="true" data-label="Edit with AI">{icon_svg("sparkle", "#F2F3F8", 50)}<span>Edit with AI</span></button>
      <button class="menu-item" data-hit="true" data-label="Hide">{icon_svg("hide", "#F2F3F8", 50)}<span>Hide</span></button>
    </div>
    """
    f16_body = viewer_shell_html(
        landscape=True,
        overlay_html=f16_overlay,
        snackbar_html='<div class="atlas-snackbar landscape-snk"><span class="snackbar-msg">Moved to Summer 2026.</span></div>',
    )
    frames.append({
        "id": "F16",
        "slug": "F16-viewer-rotated-landscape-dark-100",
        "title": "Rotated Viewer (landscape 2340×1080) with More → Add to album",
        "theme": "dark",
        "font_scale": 1.0,
        "landscape": True,
        "os_dialog": False,
        "spec_ref": "Spec rev 2 · Rotated viewer · S24+ 2340×1080 (780×360 dp)",
        "states": ["Landscape 2340×1080 px (780×360 dp @ 3×)", "Top bar + More menu clear display cutout/insets", "Bottom #3448E0 slab keeps all 4 named actions ≥ 48 dp", "Snackbar sits clear of slab and More menu"],
        "focus_order": [
            "1 Back (48×48 dp)",
            "2 More options — expanded (48×48 dp)",
            "3–6 Slab: Favourite, Edit, Share, Delete (≥ 48 dp)",
            "7 Add to album menu item (≥ 48 dp)",
        ],
        "notes": "Proves viewer chrome, More → Add to album, snackbar, and named bottom slab stay non-overlapping in S24+ landscape orientation.",
        "body": f16_body,
    })

    return frames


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
    focus_li = "".join(f"<li>{html.escape(f)}</li>" for f in spec["focus_order"])

    return f"""
    <aside class="anno-rail {'landscape-rail' if landscape else ''}">
      <div class="anno-card">
        {prov_badge}
        <div class="anno-id">{spec["id"]} · {theme.upper()} · {scale_str} FONT</div>
        <h2 class="anno-title">{html.escape(spec["title"])}</h2>
        <div class="anno-meta">{html.escape(spec["spec_ref"])}</div>
        <div class="anno-meta">Viewport: {vp_str}</div>
      </div>

      <div class="anno-card">
        <div class="anno-head">Covered States</div>
        <ul class="anno-list">{states_li}</ul>
      </div>

      <div class="anno-card">
        <div class="anno-head">TalkBack Focus &amp; 48 dp Targets</div>
        <ul class="anno-list">{focus_li}</ul>
      </div>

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

    # Type scale at 3x density (1 sp = 3 px)
    title_px = round(38 * DENSITY * (1.45 if fs >= 1.8 else 1.0))
    title_lh = round(44 * DENSITY * (1.45 if fs >= 1.8 else 1.0))
    compact_title_px = round(28 * DENSITY * (1.35 if fs >= 1.8 else 1.0))
    sec_px = round(18 * DENSITY * (1.5 if fs >= 1.8 else 1.0))
    body_px = round(15 * DENSITY * fs)
    body_lh = round(22 * DENSITY * fs)
    sub_px = round(14 * DENSITY * (1.65 if fs >= 1.8 else 1.0))
    sub_lh = round(20 * DENSITY * (1.65 if fs >= 1.8 else 1.0))
    nav_px = round(14 * DENSITY * (1.45 if fs >= 1.8 else 1.0))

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
  padding: 0 46px;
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
  font-size: {round(24 * DENSITY * (1.35 if fs >= 1.8 else 1.0))}px;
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
  font-size: {round(16 * DENSITY * (1.45 if fs >= 1.8 else 1.0))}px;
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
  font-size: {round(13 * DENSITY * (1.55 if fs >= 1.8 else 1.0))}px;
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
</style>
</head>
<body>
  <div class="plate">
    <div class="phone-frame {'viewer-frame' if spec['id'] in ('F12', 'F15', 'F16') else ''}" data-frame-id="{spec['id']}">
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
    for candidate in ("/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/chromium-browser"):
        if os.path.exists(candidate):
            return candidate
    return shutil.which("google-chrome") or shutil.which("chromium")


def main() -> None:
    PNG_DIR.mkdir(parents=True, exist_ok=True)
    font_css = load_font_face_css()
    specs = build_frame_specs()
    chrome_path = find_chrome()

    geometry_report: dict[str, Any] = {
        "schemaVersion": 1,
        "unit": "LPStruiksma/atlas-gallery#1261",
        "parentSpec": "LPStruiksma/atlas-gallery#1190 (Spec rev 2)",
        "provenance": "synthetic-html-playwright-chrome",
        "runtimeTested": False,
        "density": DENSITY,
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

            plate = page.locator(".plate")
            out_png = PNG_DIR / f"{spec['slug']}.png"
            plate.screenshot(path=str(out_png))

            metrics = page.evaluate(
                """() => {
                  const frame = document.querySelector('.phone-frame');
                  const fr = frame.getBoundingClientRect();
                  const hits = Array.from(frame.querySelectorAll('[data-hit="true"]')).map(el => {
                    const r = el.getBoundingClientRect();
                    return {
                      label: el.getAttribute('data-label') || el.innerText.trim().slice(0, 40),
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
                  const status = frame.querySelector('[data-inset="status"]');
                  const gesture = frame.querySelector('[data-inset="gesture"]');
                  const plateBox = document.querySelector('.plate').getBoundingClientRect();
                  return {
                    plateWidth: Math.round(plateBox.width),
                    plateHeight: Math.round(plateBox.height),
                    phoneWidth: Math.round(fr.width),
                    phoneHeight: Math.round(fr.height),
                    statusInsetPx: status ? Math.round(status.getBoundingClientRect().height) : 0,
                    gestureInsetPx: gesture ? Math.round(gesture.getBoundingClientRect().height) : 0,
                    imeHeightPx: ime ? Math.round(ime.getBoundingClientRect().height) : 0,
                    imeClearancePx,
                    hitTargets: hits,
                  };
                }"""
            )

            geometry_report["frames"].append({
                "id": spec["id"],
                "slug": spec["slug"],
                "png": f"png/{spec['slug']}.png",
                "title": spec["title"],
                "theme": spec["theme"],
                "fontScale": spec["font_scale"],
                "landscape": landscape,
                "includesProposedOsDialog": spec["os_dialog"],
                "specRef": spec["spec_ref"],
                "states": spec["states"],
                **metrics,
            })
            print(f"Rendered {out_png.name} ({metrics['plateWidth']}x{metrics['plateHeight']} px, phone {metrics['phoneWidth']}x{metrics['phoneHeight']} px, {len(metrics['hitTargets'])} hit targets)")

        browser.close()

    GEOMETRY_PATH.write_text(json.dumps(geometry_report, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {GEOMETRY_PATH} ({len(geometry_report['frames'])} frames)")


if __name__ == "__main__":
    main()
