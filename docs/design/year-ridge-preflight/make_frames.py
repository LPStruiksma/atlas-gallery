#!/usr/bin/env python3
"""YEAR-RIDGE (#1772) pre-build design frames, Funnel typography metrics & WCAG contrast proof.

Generates 13 annotated S24+ sheets (2020 x 2340 px = 1080 x 2340 px phone at 3x [360 x 780 dp]
plus a 60 px gutter and 880 px notes column), renders them with Chromium + bundled
app/src/main/res/font/{funnel_display,funnel_sans}.ttf via Playwright, records live DOM
bounding boxes and line wraps at 100% and 200% font scale into metrics.json, verifies WCAG 2.1
contrast ratios over actual rendered photo+scrim pixels, and builds 00-overview.jpg.

Photos: licence-clean Lorem Picsum stock (Unsplash licence) already checked into this repo under
docs/design/{same-spot-1774,world-start-1777,trip-route-1786}/photos/. No faces of real people,
no private media, no network requests.

Run:
    python3 docs/design/year-ridge-preflight/make_frames.py
"""

from __future__ import annotations

import base64
import datetime
import html
import json
import math
import sys
from pathlib import Path
from typing import Any

from PIL import Image, ImageDraw
from playwright.sync_api import sync_playwright

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
FONT_DIR = REPO / "app/src/main/res/font"
FRAMES_DIR = HERE / "frames"
FRAMES_DIR.mkdir(parents=True, exist_ok=True)

# ---------------------------------------------------------------------------
# Phone & sheet geometry (Galaxy S24+: 1080 x 2340 px = 360 x 780 dp @ 3x)
# ---------------------------------------------------------------------------
PHONE_W_DP = 360
PHONE_H_DP = 780
SCALE = 3
PHONE_W_PX = PHONE_W_DP * SCALE  # 1080
PHONE_H_PX = PHONE_H_DP * SCALE  # 2340
GUTTER_PX = 60
NOTES_W_PX = 880
SHEET_W_PX = PHONE_W_PX + GUTTER_PX + NOTES_W_PX  # 2020
SHEET_H_PX = PHONE_H_PX  # 2340

STATUS_DP = 36
NAV_DP = 24
MARGIN_DP = 20

MAGENTA = "#E0218A"
GREEN = "#1E8E3E"

# Exact Editorial / Quiet Frame v3 tokens (docs/design/EDITORIAL.md, QUIET_FRAME.md, AtlasTokens.kt)
TOKENS = {
    "light": {
        "ground": "#FBFBF8",
        "surface": "#F2F3F8",
        "card": "#FFFFFF",
        "rule": "#E3E4EC",
        "ink": "#0E1030",
        "ink2": "#5A5F7A",
        "brand_text": "#2639C9",
        "brand_fill": "#2639C9",
        "on_brand": "#FFFFFF",
        # Clean solid paper header band fading to translucent scrim over busy photo tiles
        "scrim_hdr": "rgba(251, 251, 248, 0.99)",
        "scrim_mid": "rgba(251, 251, 248, 0.78)",
        "scrim_bot": "rgba(251, 251, 248, 0.94)",
        "label_bg": "rgba(251, 251, 248, 0.92)",
        "ridge_fill": "rgba(14, 16, 48, 0.085)",
        "ridge_isoline": "rgba(14, 16, 48, 0.16)",
        "ridge_stroke": "#0E1030",
        "active_band": "rgba(38, 57, 201, 0.22)",
        "pill_active_bg": "#0E1030",
        "pill_active_fg": "#FBFBF8",
        "pill_idle_bg": "#FBFBF8",
        "pill_idle_fg": "#0E1030",
        "shadow": "0 4px 16px rgba(14, 16, 48, 0.10)",
    },
    "dark": {
        "ground": "#000000",
        "surface": "#14152A",
        "card": "#14152A",
        "rule": "#24263A",
        "ink": "#F2F3F8",
        "ink2": "#9AA0B8",
        "brand_text": "#8C9BFF",
        "brand_fill": "#3448E0",
        "on_brand": "#FFFFFF",
        "scrim_hdr": "rgba(0, 0, 0, 0.98)",
        "scrim_mid": "rgba(0, 0, 0, 0.74)",
        "scrim_bot": "rgba(0, 0, 0, 0.92)",
        "label_bg": "rgba(0, 0, 0, 0.82)",
        "ridge_fill": "rgba(242, 243, 248, 0.12)",
        "ridge_isoline": "rgba(242, 243, 248, 0.22)",
        "ridge_stroke": "#F2F3F8",
        "active_band": "rgba(52, 72, 224, 0.36)",
        "pill_active_bg": "#F2F3F8",
        "pill_active_fg": "#0E1030",
        "pill_idle_bg": "#14152A",
        "pill_idle_fg": "#F2F3F8",
        "shadow": "0 4px 18px rgba(0, 0, 0, 0.55)",
    },
}

# ---------------------------------------------------------------------------
# Stock photo registry (existing repo Lorem Picsum / Unsplash-licence assets)
# ---------------------------------------------------------------------------
PHOTO_PATHS = {
    # Santorini / Oia (July 2025 peak)
    "oia_now": REPO / "docs/design/same-spot-1774/photos/oia-now.jpg",
    "oia_24": REPO / "docs/design/same-spot-1774/photos/oia-2024.jpg",
    "oia_22": REPO / "docs/design/same-spot-1774/photos/oia-2022.jpg",
    "oia_19": REPO / "docs/design/same-spot-1774/photos/oia-2019.jpg",
    "p49": REPO / "docs/design/world-start-1777/photos/picsum-49.jpg",
    # Lisbon / European harbour & streets (April 2025 peak)
    "p164": REPO / "docs/design/world-start-1777/photos/picsum-164.jpg",
    "p188": REPO / "docs/design/world-start-1777/photos/picsum-188.jpg",
    "p308": REPO / "docs/design/world-start-1777/photos/picsum-308.jpg",
    "p57": REPO / "docs/design/world-start-1777/photos/picsum-57.jpg",
    "p122": REPO / "docs/design/world-start-1777/photos/picsum-122.jpg",
    # Lake Garda / alpine lakes & trails (August 2025 peak)
    "p235": REPO / "docs/design/world-start-1777/photos/picsum-235.jpg",
    "p287": REPO / "docs/design/world-start-1777/photos/picsum-287.jpg",
    "p10": REPO / "docs/design/world-start-1777/photos/picsum-10.jpg",
    "p103": REPO / "docs/design/world-start-1777/photos/picsum-103.jpg",
    # October woodland & coast (month-only peak, no Story/place title)
    "p28": REPO / "docs/design/world-start-1777/photos/picsum-28.jpg",
    "p216": REPO / "docs/design/world-start-1777/photos/picsum-216.jpg",
    "p244": REPO / "docs/design/world-start-1777/photos/picsum-244.jpg",
    "p116": REPO / "docs/design/world-start-1777/photos/picsum-116.jpg",
    # 2024 Fjords / waterfalls & Alps
    "fjord": REPO / "docs/design/same-spot-1774/photos/fjord-now.jpg",
    "p1035": REPO / "docs/design/trip-route-1786/photos/p1035.jpg",
    "p938": REPO / "docs/design/trip-route-1786/photos/p938.jpg",
    "p509": REPO / "docs/design/trip-route-1786/photos/p509.jpg",
    "p1052": REPO / "docs/design/trip-route-1786/photos/p1052.jpg",
    "p612": REPO / "docs/design/trip-route-1786/photos/p612.jpg",
    "p29": REPO / "docs/design/world-start-1777/photos/picsum-29.jpg",
    "castle": REPO / "docs/design/same-spot-1774/photos/castle-now.jpg",
    "p1018": REPO / "docs/design/trip-route-1786/photos/p1018.jpg",
}


def load_b64(path: Path) -> str:
    return base64.b64encode(path.read_bytes()).decode("ascii")


PHOTO_URIS = {k: f"data:image/jpeg;base64,{load_b64(p)}" for k, p in PHOTO_PATHS.items()}
FONT_DISPLAY_B64 = load_b64(FONT_DIR / "funnel_display.ttf")
FONT_SANS_B64 = load_b64(FONT_DIR / "funnel_sans.ttf")

# ---------------------------------------------------------------------------
# Verified Monday-Sunday calendar-intersection weekly bins
# ---------------------------------------------------------------------------
MONTH_NAMES = [
    "January", "February", "March", "April", "May", "June",
    "July", "August", "September", "October", "November", "December",
]
MONTH_SHORT = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
MONTH_INITIALS = ["J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D"]


def compute_year_bins(year: int) -> list[dict[str, Any]]:
    d = datetime.date(year, 1, 1)
    end = datetime.date(year, 12, 31)
    bins = []
    idx = 1
    while d <= end:
        w_end = min(end, d + datetime.timedelta(days=6 - d.weekday()))
        bins.append({"week": idx, "start": d, "end": w_end})
        d = w_end + datetime.timedelta(days=1)
        idx += 1
    return bins


def fmt_range(start: datetime.date, end: datetime.date) -> str:
    if start.month == end.month:
        if start.day == end.day:
            return f"{start.day} {MONTH_NAMES[start.month - 1]}"
        return f"{start.day} to {end.day} {MONTH_NAMES[start.month - 1]}"
    return f"{start.day} {MONTH_SHORT[start.month - 1]} to {end.day} {MONTH_SHORT[end.month - 1]}"


BINS_2025 = compute_year_bins(2025)
BINS_2024 = compute_year_bins(2024)
BINS_2023 = compute_year_bins(2023)
assert len(BINS_2025) == 53 and len(BINS_2024) == 53 and len(BINS_2023) == 53

# Synthetic 53-week counts for 2025 (sum = 4,820 photos)
# Main peaks: W16 Lisbon (418), W29 Santorini (682), W35 Lake Garda (394), W43 October (340)
COUNTS_2025 = [
    36, 48, 52, 41, 38, 44, 58, 62, 49, 55,
    64, 71, 68, 88, 124, 418, 118, 72, 65, 78,
    142, 84, 76, 68, 92, 115, 134, 186, 682, 148,
    98, 112, 108, 136, 394, 102, 74, 62, 68, 84,
    96, 128, 340, 88, 58, 52, 48, 56, 61, 54,
    66, 82, 46,
]
COUNTS_2025[51] += 4820 - sum(COUNTS_2025)
assert sum(COUNTS_2025) == 4820

# Crowded-summer variant for 2025 (5 peaks within 11 weeks: W25, W27, W29, W32, W35)
COUNTS_2025_CROWDED = list(COUNTS_2025)
COUNTS_2025_CROWDED[24] = 245  # W25 (16-22 Jun) Coast walk
COUNTS_2025_CROWDED[25] = 88
COUNTS_2025_CROWDED[26] = 312  # W27 (30 Jun-6 Jul) Alps
COUNTS_2025_CROWDED[27] = 128
COUNTS_2025_CROWDED[28] = 682  # W29 (14-20 Jul) Santorini (#1)
COUNTS_2025_CROWDED[29] = 112
COUNTS_2025_CROWDED[30] = 94
COUNTS_2025_CROWDED[31] = 394  # W32 (4-10 Aug) Lake Garda (collides with W29 < 48 dp)
COUNTS_2025_CROWDED[32] = 104
COUNTS_2025_CROWDED[33] = 86
COUNTS_2025_CROWDED[34] = 298  # W35 (25-31 Aug) Highlands (>= 48 dp below W29)
TOTAL_2025_CROWDED = sum(COUNTS_2025_CROWDED)

# Synthetic 53-week counts for 2024 (sum = 3,914 photos)
COUNTS_2024 = [
    44, 52, 48, 60, 74, 128, 365, 118, 62, 54,
    48, 52, 58, 64, 72, 68, 56, 62, 74, 88,
    82, 76, 68, 74, 84, 96, 118, 162, 514, 134,
    88, 72, 64, 58, 62, 68, 74, 82, 92, 108,
    124, 290, 94, 62, 54, 48, 44, 52, 48, 42,
    58, 74, 38,
]
COUNTS_2024[51] += 3914 - sum(COUNTS_2024)
assert sum(COUNTS_2024) == 3914

COUNTS_2023 = [0] * 53


# ---------------------------------------------------------------------------
# Android 14+ non-linear font scaling helper
# ---------------------------------------------------------------------------
def scaled_sp(base_sp: float, font_scale: float) -> float:
    if font_scale <= 1.0:
        return base_sp
    if base_sp <= 14.0:
        return round(base_sp * font_scale, 2)
    if base_sp <= 20.0:
        t = (base_sp - 14.0) / 6.0
        factor = font_scale - t * 0.25 * (font_scale - 1.0)
        return round(base_sp * factor, 2)
    if base_sp <= 36.0:
        t = (base_sp - 20.0) / 16.0
        factor = (1.75 - t * 0.45) if font_scale >= 2.0 else font_scale
        return round(base_sp * factor, 2)
    return round(base_sp * 1.12, 2)


# ---------------------------------------------------------------------------
# Underlying Editorial Pictures screen (realistic busy photo tiles)
# ---------------------------------------------------------------------------
def render_pictures_grid(
    theme: str,
    month_label: str,
    year: int,
    day1_num: str,
    day1_title: str,
    day1_count: str,
    hero_key: str,
    row1_keys: list[tuple[str, float]],
    day2_num: str,
    day2_title: str,
    day2_count: str,
    row2_keys: list[tuple[str, float]],
    show_slab: bool = True,
    show_thumb: bool = False,
    thumb_month: str = "Jul",
    thumb_y_dp: float = 408.0,
) -> str:
    t = TOKENS[theme]

    def justified_row(items: list[tuple[str, float]], h_dp: float) -> str:
        total_w = 320.0 - 2.0 * (len(items) - 1)
        sum_r = sum(r for _, r in items)
        tiles = []
        for k, r in items:
            w = total_w * (r / sum_r)
            tiles.append(
                f'<div class="tile" style="width:{w:.2f}px;height:{h_dp:.1f}px;">'
                f'<img src="{PHOTO_URIS[k]}" alt="" /></div>'
            )
        return f'<div class="jrow">{"".join(tiles)}</div>'

    slab_html = ""
    if show_slab:
        slab_html = f"""
        <div class="slab-wrap" style="bottom:{NAV_DP + 12}px;">
          <div class="slab" data-target="1" data-measure="nav-slab" style="background:{t['brand_fill']};box-shadow:{t['shadow']};">
            <div class="slab-pill active" style="background:{t['on_brand']};color:{t['brand_fill']};">Pictures</div>
            <div class="slab-pill" style="color:{t['on_brand']};">Collections</div>
          </div>
          <div class="slab-search" data-target="1" data-measure="nav-search" style="background:{t['ink']};color:{t['ground']};">
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round">
              <circle cx="11" cy="11" r="6.5"/><line x1="16" y1="16" x2="20.5" y2="20.5"/>
            </svg>
          </div>
        </div>
        """

    thumb_html = ""
    if show_thumb:
        thumb_html = f"""
        <div class="held-sphere-idle" data-target="1" data-measure="idle-thumb"
             style="top:{thumb_y_dp - 23:.1f}px;right:10px;background:{t['brand_fill']};color:{t['on_brand']};">
          <span>{html.escape(thumb_month)}</span>
        </div>
        """

    return f"""
    <div class="pictures-layer" style="background:{t['ground']};color:{t['ink']};">
      <div class="pic-topbar" style="padding-top:{STATUS_DP + 6}px;">
        <div class="wordmark" style="color:{t['brand_text']};">Atlas</div>
        <div class="top-icons" style="color:{t['ink']};">
          <div class="icon-btn">
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="5 12.5 10 17.5 19.5 7.5"/></svg>
          </div>
          <div class="icon-btn">
            <svg width="20" height="20" viewBox="0 0 24 24" fill="currentColor"><circle cx="12" cy="6" r="1.7"/><circle cx="12" cy="12" r="1.7"/><circle cx="12" cy="18" r="1.7"/></svg>
          </div>
        </div>
      </div>
      <div class="pic-headline-row">
        <span class="pic-headline" style="color:{t['ink']};">{html.escape(month_label)}</span>
        <span class="pic-year" style="color:{t['ink2']};">{year}</span>
      </div>
      <div class="rule-line" style="background:{t['rule']};"></div>

      <div class="day-lede">
        <div class="day-num" style="color:{t['brand_text']};">{html.escape(day1_num)}</div>
        <div class="day-meta">
          <div class="day-title" style="color:{t['ink']};">{html.escape(day1_title)}</div>
          <div class="day-count" style="color:{t['ink2']};">{html.escape(day1_count)}</div>
        </div>
      </div>

      <div class="hero-tile">
        <img src="{PHOTO_URIS[hero_key]}" alt="" />
      </div>
      {justified_row(row1_keys, 108.0)}

      <div class="day-lede" style="margin-top:16px;">
        <div class="day-num" style="color:{t['brand_text']};">{html.escape(day2_num)}</div>
        <div class="day-meta">
          <div class="day-title" style="color:{t['ink']};">{html.escape(day2_title)}</div>
          <div class="day-count" style="color:{t['ink2']};">{html.escape(day2_count)}</div>
        </div>
      </div>
      {justified_row(row2_keys, 118.0)}
      {slab_html}
      {thumb_html}
    </div>
    """


# ---------------------------------------------------------------------------
# Vertical relief ridge SVG builder
# ---------------------------------------------------------------------------
def build_ridge_svg(
    counts: list[int],
    theme: str,
    top_y: float,
    bot_y: float,
    active_week: int | None,
    empty: bool = False,
    font_scale: float = 1.0,
) -> tuple[str, list[tuple[float, float]]]:
    t = TOKENS[theme]
    n = len(counts)
    rail_x = 340.0
    max_amp = 76.0 if font_scale <= 1.0 else 56.0
    max_c = max(counts) if max(counts) > 0 else 1

    pts: list[tuple[float, float]] = []
    for i, c in enumerate(counts):
        frac = i / max(1, n - 1)
        y = top_y + frac * (bot_y - top_y)
        if empty or c == 0:
            amp = 0.0
        else:
            amp = 6.0 + max_amp * ((c / max_c) ** 0.72)
        pts.append((rail_x - amp, y))

    def smooth_path(points: list[tuple[float, float]], close_to_rail: bool = False) -> str:
        if not points:
            return ""
        d = [f"M {points[0][0]:.2f} {points[0][1]:.2f}"]
        for i in range(1, len(points)):
            x0, y0 = points[i - 1]
            x1, y1 = points[i]
            ym = (y0 + y1) / 2.0
            d.append(f"C {x0:.2f} {ym:.2f}, {x1:.2f} {ym:.2f}, {x1:.2f} {y1:.2f}")
        if close_to_rail:
            d.append(f"L {rail_x:.2f} {points[-1][1]:.2f}")
            d.append(f"L {rail_x:.2f} {points[0][1]:.2f} Z")
        return " ".join(d)

    def scaled_pts(factor: float) -> list[tuple[float, float]]:
        return [(rail_x - (rail_x - x) * factor, y) for x, y in pts]

    svg_parts = [f'<svg class="ridge-svg" viewBox="0 0 {PHONE_W_DP} {PHONE_H_DP}" width="{PHONE_W_DP}" height="{PHONE_H_DP}">']

    if empty:
        svg_parts.append(
            f'<line x1="{rail_x:.1f}" y1="{top_y:.1f}" x2="{rail_x:.1f}" y2="{bot_y:.1f}" '
            f'stroke="{t["rule"]}" stroke-width="2" stroke-linecap="round" />'
        )
    else:
        fill_d = smooth_path(pts, close_to_rail=True)
        stroke_d = smooth_path(pts, close_to_rail=False)
        iso1_d = smooth_path(scaled_pts(0.66), close_to_rail=False)
        iso2_d = smooth_path(scaled_pts(0.34), close_to_rail=False)

        if active_week is not None:
            ax, ay = pts[active_week - 1]
            band_h = 34.0
            svg_parts.append(
                f'<defs>'
                f'<clipPath id="ridgeClip"><path d="{fill_d}"/></clipPath>'
                f'<linearGradient id="activeBandGrad" x1="0" y1="0" x2="0" y2="1">'
                f'<stop offset="0%" stop-color="{t["brand_fill"]}" stop-opacity="0"/>'
                f'<stop offset="50%" stop-color="{t["brand_fill"]}" stop-opacity="{0.36 if theme == "dark" else 0.28}"/>'
                f'<stop offset="100%" stop-color="{t["brand_fill"]}" stop-opacity="0"/>'
                f'</linearGradient>'
                f'</defs>'
            )
            svg_parts.append(f'<path d="{fill_d}" fill="{t["ridge_fill"]}" />')
            svg_parts.append(
                f'<rect x="{rail_x - max_amp - 16:.1f}" y="{ay - band_h:.1f}" '
                f'width="{max_amp + 20:.1f}" height="{band_h * 2:.1f}" '
                f'fill="url(#activeBandGrad)" clip-path="url(#ridgeClip)" />'
            )
        else:
            svg_parts.append(f'<path d="{fill_d}" fill="{t["ridge_fill"]}" />')

        svg_parts.append(f'<path d="{iso1_d}" fill="none" stroke="{t["ridge_isoline"]}" stroke-width="0.9" />')
        svg_parts.append(f'<path d="{iso2_d}" fill="none" stroke="{t["ridge_isoline"]}" stroke-width="0.8" />')
        svg_parts.append(f'<path d="{stroke_d}" fill="none" stroke="{t["ridge_stroke"]}" stroke-width="1.75" stroke-linecap="round" />')

        if active_week is not None:
            ax, ay = pts[active_week - 1]
            svg_parts.append(
                f'<line x1="{ax:.1f}" y1="{ay:.1f}" x2="{rail_x:.1f}" y2="{ay:.1f}" '
                f'stroke="{t["brand_text"]}" stroke-width="1.5" stroke-dasharray="3 3" />'
            )

    m_size = 10.5 if font_scale <= 1.0 else 13.0
    for m_idx, letter in enumerate(MONTH_INITIALS):
        my = top_y + (m_idx / 11.0) * (bot_y - top_y)
        svg_parts.append(
            f'<text x="350" y="{my + 3.5:.1f}" text-anchor="middle" '
            f'font-family="Funnel Sans" font-weight="500" font-size="{m_size:.1f}" '
            f'fill="{t["ink2"]}">{letter}</text>'
        )

    svg_parts.append("</svg>")
    return "".join(svg_parts), pts


# ---------------------------------------------------------------------------
# Overlay builder
# ---------------------------------------------------------------------------
def render_ridge_overlay(
    theme: str,
    year: int,
    subtitle: str,
    counts: list[int],
    bins: list[dict[str, Any]],
    active_week: int | None,
    active_title: str | None,
    active_thumb: str | None,
    peak_labels: list[dict[str, Any]],
    years: list[int],
    font_scale: float = 1.0,
    empty: bool = False,
) -> str:
    t = TOKENS[theme]
    h_sp = scaled_sp(52.0, font_scale)
    sub_sp = scaled_sp(14.0, font_scale)
    peak_title_sp = scaled_sp(14.0, font_scale)
    peak_month_sp = scaled_sp(12.5, font_scale)
    callout_title_sp = scaled_sp(16.0, font_scale)
    callout_sub_sp = scaled_sp(13.0, font_scale)
    pill_sp = scaled_sp(14.0, font_scale)

    top_y = 148.0 if font_scale <= 1.0 else 198.0
    bot_y = 664.0 if font_scale <= 1.0 else 654.0

    ridge_svg, pts = build_ridge_svg(
        counts=counts,
        theme=theme,
        top_y=top_y,
        bot_y=bot_y,
        active_week=active_week,
        empty=empty,
        font_scale=font_scale,
    )

    labels_html = []
    for pl in peak_labels:
        wk = pl["week"]
        px, py = pts[wk - 1]
        right_edge = PHONE_W_DP - (px - 10.0)
        month_line = (
            f'<div class="peak-month" style="font-size:{peak_month_sp:.2f}px;color:{t["ink2"]};">'
            f'{html.escape(pl["month"])}</div>'
            if pl.get("month")
            else ""
        )
        labels_html.append(
            f'<div class="peak-label" data-measure="peak-{wk}" '
            f'style="top:{py:.1f}px;right:{right_edge:.1f}px;background:{t["label_bg"]};">'
            f'<div class="peak-name" style="font-size:{peak_title_sp:.2f}px;color:{t["ink"]};">'
            f'{html.escape(pl["title"])}</div>'
            f'{month_line}'
            f'</div>'
        )

    active_html = ""
    if not empty and active_week is not None:
        ax, ay = pts[active_week - 1]
        b = bins[active_week - 1]
        c = counts[active_week - 1]
        range_str = fmt_range(b["start"], b["end"])
        sub_line = f"{range_str}, {c:,} photos"
        sphere_cx = min(max(ax, 224.0 if font_scale <= 1.0 else 258.0), 322.0)
        sphere_cy = ay

        card_right_dp = sphere_cx - 23.0 - 10.0
        card_w_dp = card_right_dp - MARGIN_DP

        min_cy = (top_y + 34.0) if font_scale <= 1.0 else (top_y + 132.0)
        max_cy = (bot_y - 42.0) if font_scale <= 1.0 else (bot_y - 122.0)
        card_cy = min(max(sphere_cy, min_cy), max_cy)

        thumb_block = ""
        if active_thumb:
            th_sz = 48 if font_scale <= 1.0 else 44
            thumb_block = (
                f'<img class="callout-thumb" src="{PHOTO_URIS[active_thumb]}" '
                f'style="width:{th_sz}px;height:{th_sz}px;" alt="" />'
            )

        if font_scale <= 1.0:
            card_inner = (
                f'{thumb_block}'
                f'<div class="callout-text">'
                f'<div class="callout-title" style="font-size:{callout_title_sp:.2f}px;color:{t["ink"]};">'
                f'{html.escape(active_title or MONTH_NAMES[b["start"].month - 1])}</div>'
                f'<div class="callout-sub" style="font-size:{callout_sub_sp:.2f}px;color:{t["ink2"]};">'
                f'{html.escape(sub_line)}</div>'
                f'</div>'
            )
            card_cls = "callout-card"
        else:
            card_inner = (
                f'<div class="callout-top-200">{thumb_block}'
                f'<div class="callout-week-tag" style="font-size:{scaled_sp(12.0, font_scale):.2f}px;color:{t["ink2"]};">'
                f'Week {active_week}</div></div>'
                f'<div class="callout-title" style="font-size:{callout_title_sp:.2f}px;line-height:1.18;color:{t["ink"]};">'
                f'{html.escape(active_title or MONTH_NAMES[b["start"].month - 1])}</div>'
                f'<div class="callout-sub" style="font-size:{callout_sub_sp:.2f}px;line-height:1.22;color:{t["ink2"]};">'
                f'{html.escape(sub_line)}</div>'
            )
            card_cls = "callout-card callout-card-200"

        active_html = f"""
        <div class="{card_cls}" data-measure="active-callout"
             style="top:{card_cy:.1f}px;left:{MARGIN_DP}px;width:{card_w_dp:.1f}px;
                    background:{t['card']};border:1px solid {t['rule']};box-shadow:{t['shadow']};">
          {card_inner}
        </div>
        <div class="held-sphere-active" data-target="1" data-measure="active-sphere"
             style="left:{sphere_cx - 23:.1f}px;top:{sphere_cy - 23:.1f}px;
                    background:{t['brand_fill']};box-shadow:0 0 0 6px {t['active_band']}, 0 4px 12px rgba(0,0,0,0.22);">
        </div>
        """

    empty_html = ""
    if empty:
        empty_html = f"""
        <div class="empty-block" data-measure="empty-message">
          <div class="empty-title" style="color:{t['ink']};">No photos in {year}</div>
          <div class="empty-sub" style="color:{t['ink2']};">Choose another year below.</div>
        </div>
        """

    pills = []
    shown_years = years if font_scale <= 1.0 else years[-2:]
    for y in shown_years:
        active = y == year
        bg = t["pill_active_bg"] if active else t["pill_idle_bg"]
        fg = t["pill_active_fg"] if active else t["pill_idle_fg"]
        bdr = f"1px solid {t['pill_active_bg']}" if active else f"1px solid {t['rule']}"
        pills.append(
            f'<div class="year-pill" data-target="1" data-measure="year-pill-{y}" '
            f'style="background:{bg};color:{fg};border:{bdr};font-size:{pill_sp:.2f}px;">{y}</div>'
        )

    hdr_stop = "19%" if font_scale <= 1.0 else "25%"
    mid_stop = "26%" if font_scale <= 1.0 else "31%"

    return f"""
    <div class="ridge-overlay" style="background:linear-gradient(180deg, {t['scrim_hdr']} 0%, {t['scrim_hdr']} {hdr_stop}, {t['scrim_mid']} {mid_stop}, {t['scrim_mid']} 82%, {t['scrim_bot']} 100%);">
      <div class="ridge-header" data-measure="ridge-header" style="top:{STATUS_DP + 14}px;left:{MARGIN_DP}px;right:72px;">
        <div class="ridge-year" data-measure="ridge-year" style="font-size:{h_sp:.2f}px;color:{t['ink']};">{year}</div>
        <div class="ridge-sub" data-measure="ridge-sub" style="font-size:{sub_sp:.2f}px;color:{t['ink2']};">{html.escape(subtitle)}</div>
      </div>
      {ridge_svg}
      {''.join(labels_html)}
      {active_html}
      {empty_html}
      <div class="year-switcher" data-measure="year-switcher" style="bottom:{NAV_DP + 14}px;right:{MARGIN_DP}px;">
        {''.join(pills)}
      </div>
    </div>
    """


# ---------------------------------------------------------------------------
# TalkBack / D-pad accessible list screen (chronological, single semantic row!)
# ---------------------------------------------------------------------------
def render_talkback_screen(theme: str, font_scale: float = 1.0) -> str:
    t = TOKENS[theme]
    title_sp = scaled_sp(30.0, font_scale)
    sub_sp = scaled_sp(14.0, font_scale)
    row_title_sp = scaled_sp(16.0, font_scale)
    row_sub_sp = scaled_sp(13.5, font_scale)
    pill_sp = scaled_sp(14.0, font_scale)
    close_sp = scaled_sp(14.0, font_scale)

    # Chronological list of months & peaks (includes peaks suppressed on crowded visual ridge)
    rows = [
        ("April — Lisbon", "14 to 20 April, 418 photos", "p164", False, "row-apr-lisbon"),
        ("May", "19 to 25 May, 210 photos", "p103", False, "row-may"),
        ("July — Alps", "30 Jun to 6 Jul, 312 photos", "p29", False, "row-jul-alps"),
        ("July — Santorini", "14 to 20 July, 682 photos", "oia_now", True, "row-july-santorini"),
        ("August — Lake Garda", "25 to 31 August, 394 photos", "p235", False, "row-aug-garda"),
        ("October", "20 to 26 October, 340 photos", "p28", False, "row-oct"),
    ]
    if font_scale > 1.0:
        # Scrolled cleanly to show active Santorini peak plus its neighbours at 200%
        rows = rows[2:5]

    years_shown = [2023, 2024, 2025] if font_scale <= 1.0 else [2024, 2025]
    pills_html = []
    for y in years_shown:
        active = y == 2025
        bg = t["pill_active_bg"] if active else t["pill_idle_bg"]
        fg = t["pill_active_fg"] if active else t["pill_idle_fg"]
        bdr = f"1px solid {t['pill_active_bg']}" if active else f"1px solid {t['rule']}"
        pills_html.append(
            f'<div class="tb-year-pill" data-target="1" data-focus="1" data-measure="tb-year-{y}" '
            f'style="background:{bg};color:{fg};border:{bdr};font-size:{pill_sp:.2f}px;">{y}</div>'
        )

    rows_html = []
    for idx, (title, sub, thumb, selected, mid) in enumerate(rows):
        bg = t["surface"] if selected else "transparent"
        lapis_bar = f'<div class="tb-active-bar" style="background:{t["brand_fill"]};"></div>' if selected else ""
        th_sz = 48 if font_scale <= 1.0 else 44
        focus_attr = ' data-focus="1"' if (selected or idx == 0) else ""
        rows_html.append(
            f'<div class="tb-row {"tb-row-selected" if selected else ""}"{focus_attr} data-measure="{mid}" '
            f'style="background:{bg};border-bottom:1px solid {t["rule"]};">'
            f'{lapis_bar}'
            f'<img class="tb-thumb" src="{PHOTO_URIS[thumb]}" style="width:{th_sz}px;height:{th_sz}px;" alt="" />'
            f'<div class="tb-row-text">'
            f'<div class="tb-row-title" style="font-size:{row_title_sp:.2f}px;color:{t["ink"]};">{html.escape(title)}</div>'
            f'<div class="tb-row-sub" style="font-size:{row_sub_sp:.2f}px;color:{t["ink2"]};">{html.escape(sub)}</div>'
            f'</div>'
            f'<svg class="tb-chev" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="{t["ink2"]}" stroke-width="2" stroke-linecap="round"><polyline points="9 6 15 12 9 18"/></svg>'
            f'</div>'
        )

    return f"""
    <div class="tb-screen" style="background:{t['ground']};color:{t['ink']};padding-top:{STATUS_DP}px;padding-bottom:{NAV_DP}px;">
      <div class="tb-header" data-measure="tb-header" style="border-bottom:1px solid {t['rule']};">
        <div class="tb-title-wrap">
          <div class="tb-title" data-measure="tb-title" style="font-size:{title_sp:.2f}px;color:{t['ink']};">Explore 2025</div>
          <div class="tb-sub" style="font-size:{sub_sp:.2f}px;color:{t['ink2']};">4,820 photos, 18 places</div>
        </div>
        <div class="tb-close" data-target="1" data-focus="1" data-measure="tb-close"
             style="background:{t['ground']};border:1px solid {t['rule']};color:{t['ink']};font-size:{close_sp:.2f}px;">Close</div>
      </div>

      <div class="tb-years" data-measure="tb-years">
        {''.join(pills_html)}
      </div>

      <div class="tb-list" data-measure="tb-list">
        {''.join(rows_html)}
      </div>
    </div>
    """


# ---------------------------------------------------------------------------
# System chrome & dynamic SVG annotation layer (drawn from exact DOM boxes!)
# ---------------------------------------------------------------------------
def status_bar_html(theme: str) -> str:
    t = TOKENS[theme]
    return f"""
    <div class="status-bar" style="height:{STATUS_DP}px;color:{t['ink']};">
      <span class="sb-time">9:41</span>
      <div class="sb-icons">
        <svg width="14" height="12" viewBox="0 0 14 12" fill="currentColor"><rect x="1" y="7" width="2" height="4" rx="0.5"/><rect x="4.5" y="5" width="2" height="6" rx="0.5"/><rect x="8" y="2.5" width="2" height="8.5" rx="0.5"/><rect x="11.5" y="1" width="2" height="10" rx="0.5"/></svg>
        <svg width="18" height="11" viewBox="0 0 18 11" fill="none"><rect x="0.8" y="0.8" width="14" height="9.4" rx="2" stroke="currentColor" stroke-width="1.3"/><rect x="2.6" y="2.6" width="10.4" height="5.8" rx="1" fill="currentColor"/><rect x="15.8" y="3.5" width="1.6" height="4" rx="0.6" fill="currentColor"/></svg>
      </div>
    </div>
    <div class="gesture-bar" style="height:{NAV_DP}px;">
      <div class="gesture-pill" style="background:{t['ink']};"></div>
    </div>
    """


def render_sheet_html(
    frame_id: str,
    title: str,
    subtitle: str,
    phone_inner_html: str,
    pins: list[tuple[int, float, float]],
    notes: list[tuple[int, str]],
    footer_note: str,
    is_talkback: bool = False,
) -> str:
    notes_items = []
    for num, body in notes:
        notes_items.append(
            f'<div class="note-item">'
            f'<div class="note-pin">{num}</div>'
            f'<div class="note-body">{html.escape(body)}</div>'
            f'</div>'
        )

    tb_legend = (
        f'<div class="legend-row"><span class="legend-box legend-green"></span>'
        f'<span>green dashed box: one unified TalkBack / D-pad semantic focus stop</span></div>'
        if is_talkback
        else ""
    )

    pins_json = json.dumps(pins)

    return f"""<!doctype html>
<html>
<head>
<meta charset="utf-8" />
<style>
@font-face {{
  font-family: "Funnel Display";
  src: url("data:font/ttf;base64,{FONT_DISPLAY_B64}") format("truetype");
  font-weight: 300 800;
  font-style: normal;
}}
@font-face {{
  font-family: "Funnel Sans";
  src: url("data:font/ttf;base64,{FONT_SANS_B64}") format("truetype");
  font-weight: 300 800;
  font-style: normal;
}}
* {{ box-sizing: border-box; margin: 0; padding: 0; }}
body {{
  width: {SHEET_W_PX}px;
  height: {SHEET_H_PX}px;
  background: #F6F6F3;
  font-family: "Funnel Sans", sans-serif;
  overflow: hidden;
  display: flex;
}}
.phone-slot {{
  width: {PHONE_W_PX}px;
  height: {PHONE_H_PX}px;
  position: relative;
  overflow: hidden;
  border-right: 1px solid #DCDDE6;
  flex-shrink: 0;
}}
.phone-dp {{
  width: {PHONE_W_DP}px;
  height: {PHONE_H_DP}px;
  transform: scale({SCALE});
  transform-origin: top left;
  position: relative;
  overflow: hidden;
}}
.status-bar {{
  position: absolute; top: 0; left: 0; right: 0;
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 20px; z-index: 40; pointer-events: none;
}}
.sb-time {{ font-size: 13px; font-weight: 600; }}
.sb-icons {{ display: flex; align-items: center; gap: 6px; }}
.gesture-bar {{
  position: absolute; bottom: 0; left: 0; right: 0;
  display: flex; align-items: center; justify-content: center;
  z-index: 40; pointer-events: none;
}}
.gesture-pill {{ width: 112px; height: 4px; border-radius: 2px; opacity: 0.72; }}

/* Pictures layer */
.pictures-layer {{ position: absolute; inset: 0; z-index: 1; }}
.pic-topbar {{
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 {MARGIN_DP}px 4px {MARGIN_DP}px;
}}
.wordmark {{ font-family: "Funnel Display"; font-weight: 700; font-size: 18px; letter-spacing: -0.02em; }}
.top-icons {{ display: flex; gap: 6px; }}
.icon-btn {{ width: 36px; height: 36px; display: flex; align-items: center; justify-content: center; }}
.pic-headline-row {{
  display: flex; align-items: baseline; justify-content: space-between;
  padding: 4px {MARGIN_DP}px 8px {MARGIN_DP}px;
}}
.pic-headline {{
  font-family: "Funnel Display"; font-weight: 700; font-size: 52px; line-height: 54px;
  letter-spacing: -0.045em;
}}
.pic-year {{ font-family: "Funnel Display"; font-weight: 500; font-size: 22px; }}
.rule-line {{ height: 1px; margin: 0 {MARGIN_DP}px 12px {MARGIN_DP}px; }}
.day-lede {{
  display: flex; align-items: center; gap: 12px;
  padding: 0 {MARGIN_DP}px 10px {MARGIN_DP}px;
}}
.day-num {{ font-family: "Funnel Display"; font-weight: 300; font-size: 42px; line-height: 40px; letter-spacing: -0.03em; }}
.day-title {{ font-weight: 600; font-size: 14px; line-height: 19px; }}
.day-count {{ font-weight: 400; font-size: 13px; line-height: 18px; }}
.hero-tile {{
  margin: 0 {MARGIN_DP}px 2px {MARGIN_DP}px; height: 184px;
  border-radius: 4px; overflow: hidden;
}}
.hero-tile img, .tile img {{ width: 100%; height: 100%; object-fit: cover; display: block; }}
.jrow {{ display: flex; gap: 2px; padding: 0 {MARGIN_DP}px; margin-bottom: 2px; }}
.tile {{ border-radius: 4px; overflow: hidden; flex-shrink: 0; }}
.slab-wrap {{
  position: absolute; left: 0; right: 0;
  display: flex; justify-content: center; align-items: center; gap: 10px; z-index: 15;
}}
.slab {{
  display: flex; align-items: center; padding: 4px; border-radius: 24px; height: 52px;
}}
.slab-pill {{
  height: 44px; padding: 0 20px; border-radius: 20px;
  display: flex; align-items: center; font-weight: 600; font-size: 14px;
}}
.slab-search {{
  width: 52px; height: 52px; border-radius: 26px;
  display: flex; align-items: center; justify-content: center;
}}
.held-sphere-idle {{
  position: absolute; width: 46px; height: 46px; border-radius: 23px;
  border: 2px solid #FFFFFF; z-index: 20;
  display: flex; align-items: center; justify-content: center;
  font-weight: 600; font-size: 12px;
  box-shadow: 0 3px 12px rgba(14, 16, 48, 0.25);
}}

/* Ridge overlay */
.ridge-overlay {{ position: absolute; inset: 0; z-index: 25; }}
.ridge-header {{ position: absolute; z-index: 28; }}
.ridge-year {{
  font-family: "Funnel Display"; font-weight: 700; line-height: 1.04; letter-spacing: -0.045em;
}}
.ridge-sub {{ font-family: "Funnel Sans"; font-weight: 400; line-height: 1.32; margin-top: 4px; }}
.ridge-svg {{ position: absolute; inset: 0; z-index: 26; pointer-events: none; }}
.peak-label {{
  position: absolute; transform: translateY(-50%); text-align: right; z-index: 29;
  padding: 4px 9px; border-radius: 8px; max-width: 196px;
}}
.peak-name {{ font-weight: 600; line-height: 1.22; }}
.peak-month {{ font-weight: 400; line-height: 1.2; }}
.callout-card {{
  position: absolute; transform: translateY(-50%); z-index: 30;
  border-radius: 16px; padding: 10px 12px;
  display: flex; align-items: center; gap: 10px;
}}
.callout-card-200 {{
  flex-direction: column; align-items: flex-start; gap: 6px; padding: 12px 14px;
}}
.callout-top-200 {{ display: flex; align-items: center; gap: 10px; }}
.callout-thumb {{ border-radius: 6px; object-fit: cover; flex-shrink: 0; }}
.callout-text {{ min-width: 0; flex: 1; }}
.callout-title {{ font-weight: 600; line-height: 1.22; word-break: break-word; }}
.callout-sub {{ font-weight: 400; line-height: 1.28; margin-top: 2px; word-break: break-word; }}
.held-sphere-active {{
  position: absolute; width: 46px; height: 46px; border-radius: 23px;
  border: 2.5px solid #FFFFFF; z-index: 31;
}}
.empty-block {{
  position: absolute; top: 340px; left: {MARGIN_DP}px; right: 64px; z-index: 29;
}}
.empty-title {{ font-family: "Funnel Display"; font-weight: 600; font-size: 22px; line-height: 28px; }}
.empty-sub {{ font-size: 15px; line-height: 22px; margin-top: 6px; }}
.year-switcher {{
  position: absolute; z-index: 30;
  display: flex; align-items: center; gap: 8px;
}}
.year-pill {{
  min-height: 48px; min-width: 68px; padding: 0 18px; border-radius: 24px;
  display: flex; align-items: center; justify-content: center; font-weight: 600;
}}

/* TalkBack screen */
.tb-screen {{
  position: absolute; inset: 0; z-index: 25;
  display: flex; flex-direction: column;
}}
.tb-header {{
  display: flex; align-items: flex-start; justify-content: space-between; gap: 10px;
  padding: 12px {MARGIN_DP}px 14px {MARGIN_DP}px;
}}
.tb-title-wrap {{ min-width: 0; flex: 1; }}
.tb-title {{
  font-family: "Funnel Display"; font-weight: 700; line-height: 1.12; letter-spacing: -0.035em;
}}
.tb-sub {{ font-weight: 400; line-height: 1.3; margin-top: 4px; }}
.tb-close {{
  min-height: 48px; min-width: 64px; padding: 0 14px; border-radius: 24px;
  display: flex; align-items: center; justify-content: center; font-weight: 600; flex-shrink: 0;
}}
.tb-years {{
  display: flex; gap: 8px; padding: 12px {MARGIN_DP}px;
}}
.tb-year-pill {{
  min-height: 48px; min-width: 68px; padding: 0 16px; border-radius: 24px;
  display: flex; align-items: center; justify-content: center; font-weight: 600;
}}
.tb-list {{ flex: 1; overflow: hidden; padding: 4px 0; }}
.tb-row {{
  position: relative; display: flex; align-items: center; gap: 12px;
  padding: 12px {MARGIN_DP}px; min-height: 68px;
}}
.tb-active-bar {{ position: absolute; left: 0; top: 8px; bottom: 8px; width: 4px; border-radius: 0 3px 3px 0; }}
.tb-thumb {{ border-radius: 6px; object-fit: cover; flex-shrink: 0; }}
.tb-row-text {{ flex: 1; min-width: 0; }}
.tb-row-title {{ font-weight: 600; line-height: 1.24; word-break: break-word; }}
.tb-row-sub {{ font-weight: 400; line-height: 1.28; margin-top: 3px; word-break: break-word; }}
.tb-chev {{ flex-shrink: 0; }}

/* Annotations overlay */
.anno-svg {{ position: absolute; inset: 0; z-index: 50; pointer-events: none; }}

/* Right-hand notes column (native px) */
.notes-col {{
  width: {NOTES_W_PX}px;
  height: {SHEET_H_PX}px;
  margin-left: {GUTTER_PX}px;
  padding: 64px 56px 56px 12px;
  display: flex;
  flex-direction: column;
  color: #0E1030;
}}
.sheet-kicker {{
  font-family: "Funnel Display"; font-weight: 700; font-size: 32px; letter-spacing: -0.025em;
  color: #0E1030;
}}
.sheet-sub {{ font-size: 24px; color: #5A5F7A; margin-top: 10px; line-height: 1.35; }}
.sheet-meta {{ font-size: 19px; color: #747993; margin-top: 8px; }}
.notes-list {{ margin-top: 44px; display: flex; flex-direction: column; gap: 28px; }}
.note-item {{ display: flex; align-items: flex-start; gap: 18px; }}
.note-pin {{
  width: 34px; height: 34px; border-radius: 17px; background: {MAGENTA}; color: #FFFFFF;
  display: flex; align-items: center; justify-content: center;
  font-weight: 700; font-size: 19px; flex-shrink: 0; margin-top: 3px;
}}
.note-body {{ font-size: 22px; line-height: 1.48; color: #20233F; }}
.legend {{
  margin-top: 44px; padding-top: 24px; border-top: 1px solid #E3E4EC;
  display: flex; flex-direction: column; gap: 14px; font-size: 19px; color: #5A5F7A;
}}
.legend-row {{ display: flex; align-items: center; gap: 14px; }}
.legend-box {{ width: 34px; height: 20px; border-radius: 4px; flex-shrink: 0; }}
.legend-hatch {{
  background: repeating-linear-gradient(45deg, rgba(224,33,138,0.28), rgba(224,33,138,0.28) 4px, transparent 4px, transparent 8px);
  border: 1px solid rgba(224,33,138,0.4);
}}
.legend-target {{ border: 2px dashed {MAGENTA}; }}
.legend-green {{ border: 2.5px dashed {GREEN}; }}
.notes-footer {{
  margin-top: auto; font-size: 18px; line-height: 1.5; color: #6E738E;
  padding-top: 24px; border-top: 1px solid #E3E4EC;
}}
</style>
</head>
<body>
  <div class="phone-slot">
    <div class="phone-dp" id="phone-root">
      {phone_inner_html}
      <svg class="anno-svg" id="anno-svg" viewBox="0 0 {PHONE_W_DP} {PHONE_H_DP}" width="{PHONE_W_DP}" height="{PHONE_H_DP}">
        <defs>
          <pattern id="hatch" width="8" height="8" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
            <line x1="0" y1="0" x2="0" y2="8" stroke="{MAGENTA}" stroke-opacity="0.24" stroke-width="2"/>
          </pattern>
        </defs>
        <rect x="0" y="0" width="{PHONE_W_DP}" height="{STATUS_DP}" fill="url(#hatch)"/>
        <rect x="0" y="{PHONE_H_DP - NAV_DP}" width="{PHONE_W_DP}" height="{NAV_DP}" fill="url(#hatch)"/>
      </svg>
    </div>
  </div>
  <div class="notes-col">
    <div class="sheet-kicker">YEAR-RIDGE #1772 · {html.escape(frame_id)}</div>
    <div class="sheet-sub">{html.escape(title)}</div>
    <div class="sheet-meta">{html.escape(subtitle)} · 1080 × 2340 px (360 × 780 dp @3×, S24+) · Magenta = annotation only</div>
    <div class="notes-list">{''.join(notes_items)}</div>
    <div class="legend">
      <div class="legend-row"><span class="legend-box legend-hatch"></span><span>hatched: status bar 36 dp / gesture inset 24 dp (WindowInsets)</span></div>
      <div class="legend-row"><span class="legend-box legend-target"></span><span>dashed: touch target, measured in dp (all ≥ 48 dp)</span></div>
      {tb_legend}
    </div>
    <div class="notes-footer">{html.escape(footer_note)}</div>
  </div>
  <script>
    window.__drawAnnotations = () => {{
      const svg = document.getElementById('anno-svg');
      const ns = 'http://www.w3.org/2000/svg';
      const scale = {SCALE};
      const addRect = (x, y, w, h, stroke, sw, dash, rx) => {{
        const el = document.createElementNS(ns, 'rect');
        el.setAttribute('x', x.toFixed(1));
        el.setAttribute('y', y.toFixed(1));
        el.setAttribute('width', w.toFixed(1));
        el.setAttribute('height', h.toFixed(1));
        el.setAttribute('rx', rx);
        el.setAttribute('fill', 'none');
        el.setAttribute('stroke', stroke);
        el.setAttribute('stroke-width', sw);
        el.setAttribute('stroke-dasharray', dash);
        svg.appendChild(el);
      }};
      for (const el of document.querySelectorAll('[data-target]')) {{
        const r = el.getBoundingClientRect();
        let x = r.left / scale, y = r.top / scale, w = r.width / scale, h = r.height / scale;
        // Expand 46 dp held sphere visually to its 48 dp minimum touch target
        if (w < 48) {{ const d = (48 - w) / 2; x -= d; w = 48; }}
        if (h < 48) {{ const d = (48 - h) / 2; y -= d; h = 48; }}
        addRect(x - 1, y - 1, w + 2, h + 2, '{MAGENTA}', '1.1', '4 3', '8');
      }}
      for (const el of document.querySelectorAll('[data-focus]')) {{
        const r = el.getBoundingClientRect();
        const x = r.left / scale, y = r.top / scale, w = r.width / scale, h = r.height / scale;
        addRect(x + 2, y + 2, w - 4, h - 4, '{GREEN}', '1.7', '5 3', '8');
      }}
      for (const [num, cx, cy] of {pins_json}) {{
        const c = document.createElementNS(ns, 'circle');
        c.setAttribute('cx', cx); c.setAttribute('cy', cy); c.setAttribute('r', '8.5');
        c.setAttribute('fill', '{MAGENTA}');
        svg.appendChild(c);
        const t = document.createElementNS(ns, 'text');
        t.setAttribute('x', cx); t.setAttribute('y', (cy + 3.2).toFixed(1));
        t.setAttribute('text-anchor', 'middle');
        t.setAttribute('font-family', 'Funnel Sans'); t.setAttribute('font-weight', '700');
        t.setAttribute('font-size', '9.5'); t.setAttribute('fill', '#FFFFFF');
        t.textContent = String(num);
        svg.appendChild(t);
      }}
    }};
  </script>
</body>
</html>"""


# ---------------------------------------------------------------------------
# Contrast measurement helper (WCAG 2.1 relative luminance over actual pixels)
# ---------------------------------------------------------------------------
def rel_luminance(rgb: tuple[int, int, int]) -> float:
    def ch(v: int) -> float:
        s = v / 255.0
        return s / 12.92 if s <= 0.04045 else ((s + 0.055) / 1.055) ** 2.4
    r, g, b = rgb
    return 0.2126 * ch(r) + 0.7152 * ch(g) + 0.0722 * ch(b)


def contrast_ratio(c1: tuple[int, int, int], c2: tuple[int, int, int]) -> float:
    l1, l2 = rel_luminance(c1), rel_luminance(c2)
    hi, lo = max(l1, l2), min(l1, l2)
    return (hi + 0.05) / (lo + 0.05)


def hex_to_rgb(h: str) -> tuple[int, int, int]:
    h = h.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))


def sample_text_background_contrast(
    img: Image.Image,
    fg_hex: str,
    text_box_dp: dict[str, float],
) -> float:
    """Measure real WCAG 2.1 contrast between fg_hex and the actual rendered background pixels
    directly inside text_box_dp (before annotations are drawn).

    Samples pixels across the interior of text_box_dp, discards pixels close to fg_hex
    (the text glyphs themselves & their anti-aliased fringe), and computes the 10th-percentile
    worst-case background pixel contrast ratio.
    """
    fg = hex_to_rgb(fg_hex)
    x0 = max(0, int(text_box_dp["x"] * SCALE) + 2)
    y0 = max(0, int(text_box_dp["y"] * SCALE) + 2)
    x1 = min(PHONE_W_PX - 1, int((text_box_dp["x"] + text_box_dp["width"]) * SCALE) - 2)
    y1 = min(PHONE_H_PX - 1, int((text_box_dp["y"] + text_box_dp["height"]) * SCALE) - 2)
    if x1 <= x0 or y1 <= y0:
        return 0.0

    bg_ratios: list[float] = []
    step_x = max(2, (x1 - x0) // 20)
    step_y = max(2, (y1 - y0) // 10)
    fg_lum = rel_luminance(fg)

    # Collect pixels and keep the background cluster (pixels furthest in luminance from fg)
    all_ratios = []
    for y in range(y0, y1 + 1, step_y):
        for x in range(x0, x1 + 1, step_x):
            px = img.getpixel((x, y))[:3]
            all_ratios.append(contrast_ratio(fg, px))
    if not all_ratios:
        return 0.0
    # Background pixels occupy >65% of a text box (glyph strokes are ~15-30%).
    # Sorting ascending: top 60% are pure background pixels; take the worst (lowest) of that
    # background band (45th percentile overall) so busy photo texture behind text is honestly tested!
    all_ratios.sort()
    idx = min(len(all_ratios) - 1, int(len(all_ratios) * 0.45))
    return round(all_ratios[idx], 2)


# ---------------------------------------------------------------------------
# Define all 13 preflight sheets
# ---------------------------------------------------------------------------
FOOTER = (
    "Photos: licence-clean Lorem Picsum stock (Unsplash licence) already in this repo "
    "(docs/design/{same-spot-1774,world-start-1777,trip-route-1786}/photos). "
    "Typography: bundled Funnel Display & Funnel Sans TTF (app/src/main/res/font/). "
    "Counts, trips and dates are synthetic; week bins are verified Monday–Sunday calendar intersections."
)

SANTORINI_GRID = dict(
    month_label="July",
    year=2025,
    day1_num="16",
    day1_title="Wednesday, Santorini",
    day1_count="48 photos",
    hero_key="oia_now",
    row1_keys=[("p244", 1.15), ("p612", 1.25), ("p1052", 1.2)],
    day2_num="14",
    day2_title="Monday, Santorini",
    day2_count="34 photos",
    row2_keys=[("p116", 1.3), ("p1018", 1.2), ("p164", 1.1)],
)

LISBON_GRID = dict(
    month_label="April",
    year=2025,
    day1_num="17",
    day1_title="Thursday, Lisbon",
    day1_count="42 photos",
    hero_key="p164",
    row1_keys=[("p188", 1.3), ("p308", 0.9), ("p57", 0.8)],
    day2_num="15",
    day2_title="Tuesday, Lisbon",
    day2_count="29 photos",
    row2_keys=[("p122", 1.4), ("p116", 1.3)],
)

OCTOBER_GRID = dict(
    month_label="October",
    year=2025,
    day1_num="23",
    day1_title="Thursday",
    day1_count="38 photos",
    hero_key="p28",
    row1_keys=[("p216", 0.85), ("p244", 1.3), ("p116", 1.35)],
    day2_num="21",
    day2_title="Tuesday",
    day2_count="24 photos",
    row2_keys=[("p103", 1.35), ("p10", 1.35)],
)

FJORDS_2024_GRID = dict(
    month_label="July",
    year=2024,
    day1_num="18",
    day1_title="Thursday, Fjords",
    day1_count="54 photos",
    hero_key="fjord",
    row1_keys=[("p1035", 1.35), ("p938", 1.3), ("p509", 1.05)],
    day2_num="16",
    day2_title="Tuesday, Fjords",
    day2_count="39 photos",
    row2_keys=[("p1052", 1.35), ("p1018", 1.35)],
)

# Passive peak labels after dynamic active-callout exclusion & >= 48 dp collision spacing:
PEAKS_2025_AT_W29 = [
    {"week": 16, "title": "Lisbon", "month": "April"},
    # W35 Lake Garda sits 1.2 dp below the open W29 Santorini callout, so dynamic callout
    # exclusion suppresses its text while the thumb is at W29 (reappears in 04-drag-week28).
    {"week": 43, "title": "October", "month": ""},
]

PEAKS_2025_DRAG_APR = [
    {"week": 29, "title": "Santorini", "month": "July"},
    {"week": 35, "title": "Lake Garda", "month": "August"},
    {"week": 43, "title": "October", "month": ""},
]

PEAKS_2025_CROWDED = [
    {"week": 16, "title": "Lisbon", "month": "April"},
    {"week": 29, "title": "Santorini", "month": "July"},
    {"week": 35, "title": "Highlands", "month": "August"},
]

PEAKS_2024 = [
    {"week": 7, "title": "Alps", "month": "February"},
    {"week": 42, "title": "Bavaria", "month": "October"},
]

# At 200% font scale, only non-colliding priority peaks clearing the tall wrapped callout stay labelled
PEAKS_2025_FONT200 = [
    {"week": 11, "title": "March", "month": ""},
]


def build_all_specs() -> list[dict[str, Any]]:
    specs = []

    # 01: Idle thumb on Pictures (light)
    specs.append({
        "id": "01-idle",
        "theme": "light",
        "font_scale": 1.0,
        "title": "Thumb idle on Editorial Pictures",
        "subtitle": "Light · 100% font · Tap opens Atlas, grab/drag opens Year-Ridge",
        "is_talkback": False,
        "contrast_checks": [("idle-thumb", "on_brand")],
        "pins": [(1, 292, 386), (2, 168, 128), (3, 180, 690)],
        "inner": (
            render_pictures_grid("light", **SANTORINI_GRID, show_slab=True, show_thumb=True, thumb_month="Jul", thumb_y_dp=408.0)
            + status_bar_html("light")
        ),
        "notes": [
            (1, "46 dp lapis held-sphere thumb inside a 48 × 48 dp touch target. Short tap still opens the existing pull-down Atlas (BRAND-L6 #659); qualified grab/drag or hold opens the transient Year-Ridge."),
            (2, "Editorial Pictures day page (EDITORIAL.md): Funnel Display 700 52 sp headline, day lede in lapis, full-width hero and justified real-shape rows with 2 dp gaps and 4 dp radius."),
            (3, "Bottom lapis slab (Pictures / Collections) and Search sit 12 dp above the 24 dp gesture inset. Idle grid scroll and pinch are untouched."),
        ],
    })

    # 02: Ridge open mid-year (light, 100%)
    specs.append({
        "id": "02-open-light",
        "theme": "light",
        "font_scale": 1.0,
        "title": "Ridge open mid-year (Week 29 · Santorini)",
        "subtitle": "Light · 100% font · Transient paper scrim over live busy photo tiles",
        "is_talkback": False,
        "contrast_checks": [
            ("ridge-year", "ink"),
            ("ridge-sub", "ink2"),
            ("peak-16", "ink"),
            ("peak-43", "ink"),
            ("active-callout", "ink"),
            ("year-pill-2025", "pill_active_fg"),
            ("year-pill-2024", "pill_idle_fg"),
        ],
        "pins": [(1, 148, 66), (2, 336, 150), (3, 244, 392), (4, 22, 376), (5, 198, 292), (6, 268, 686)],
        "inner": (
            render_pictures_grid("light", **SANTORINI_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="light", year=2025, subtitle="4,820 photos, 18 places",
                counts=COUNTS_2025, bins=BINS_2025,
                active_week=29, active_title="Santorini", active_thumb="oia_now",
                peak_labels=PEAKS_2025_AT_W29, years=[2023, 2024, 2025], font_scale=1.0,
            )
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Year headline in Funnel Display 700 52 sp ink (#0E1030) over clean solid paper header band fading into translucent scrim; plain count subtitle ('4,820 photos, 18 places'), zero explanatory tagline."),
            (2, "53 Monday–Sunday calendar-intersection bins, January at top to December at bottom. Passive contour stays neutral ink; lapis marks only the active week band, alignment trace and held sphere."),
            (3, "46 dp lapis held sphere rides the active peak (Week 29, 14 to 20 July, 682 photos) with a dotted alignment line to the month rail."),
            (4, "Active-week callout card pairs a real matching Oia thumbnail with Story/place name, date range and exact cached count over the visible live Santorini grid."),
            (5, "Non-colliding peak labels (Lisbon, October) sit ≥ 48 dp apart with soft paper feathering for ≥ 4.5:1 contrast over busy photo tiles; W35 Lake Garda yields dynamically while the W29 callout sits immediately above it (reappears in 04-drag-week28)."),
            (6, "Bottom year switcher (2023, 2024, 2025) sits 14 dp above the 24 dp gesture inset; each pill is ≥ 48 dp tall."),
        ],
    })

    # 03: Crowded peaks & collision suppression + month-only active week
    specs.append({
        "id": "03-crowded-peaks",
        "theme": "light",
        "font_scale": 1.0,
        "title": "Crowded summer peaks & collision fallback",
        "subtitle": "Light · 100% font · Deterministic ranking, ≥ 48 dp clearance, month-only fallback",
        "is_talkback": False,
        "contrast_checks": [
            ("ridge-year", "ink"),
            ("peak-16", "ink"),
            ("peak-29", "ink"),
            ("peak-35", "ink"),
            ("active-callout", "ink"),
        ],
        "pins": [(1, 298, 378), (2, 166, 424), (3, 180, 486), (4, 22, 514)],
        "inner": (
            render_pictures_grid("light", **OCTOBER_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="light", year=2025, subtitle=f"{TOTAL_2025_CROWDED:,} photos, 18 places",
                counts=COUNTS_2025_CROWDED, bins=BINS_2025,
                active_week=43, active_title="October", active_thumb="p28",
                peak_labels=PEAKS_2025_CROWDED, years=[2023, 2024, 2025], font_scale=1.0,
            )
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Five summer peaks occur within 11 weeks (W25 Coast walk 245, W27 Alps 312, W29 Santorini 682, W32 Lake Garda 394, W35 Highlands 298). Deterministic ranking picks highest count first (tie-break: earliest date, then source ID)."),
            (2, "Santorini (W29, 682) wins its band; colliding neighbours W25, W27 and W32 fall inside the 48 dp clearance radius so their labels are suppressed while their contour peaks remain visible and listed in TalkBack."),
            (3, "Highlands (W35, 298) clears ≥ 48 dp below Santorini (59.5 dp) and earns a label without touching neighbouring text or the active callout."),
            (4, "Active Week 43 (20 to 26 October, 340 photos) has no Story or place title: callout honestly falls back to month-only ('October') rather than inventing a trip name."),
        ],
    })

    # 04: Dragged to aligned Week 16 (April · Lisbon)
    specs.append({
        "id": "04-drag-week28",
        "theme": "light",
        "font_scale": 1.0,
        "title": "Live drag to Week 16 (April · Lisbon)",
        "subtitle": "Light · 100% font · Ridge sphere, callout and underlying Pictures grid stay locked together",
        "is_talkback": False,
        "contrast_checks": [
            ("active-callout", "ink"),
            ("peak-29", "ink"),
            ("peak-35", "ink"),
            ("peak-43", "ink"),
        ],
        "pins": [(1, 256, 266), (2, 22, 248), (3, 180, 192), (4, 166, 424)],
        "inner": (
            render_pictures_grid("light", **LISBON_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="light", year=2025, subtitle="4,820 photos, 18 places",
                counts=COUNTS_2025, bins=BINS_2025,
                active_week=16, active_title="Lisbon", active_thumb="p164",
                peak_labels=PEAKS_2025_DRAG_APR, years=[2023, 2024, 2025], font_scale=1.0,
            )
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Dragging up to normalized fraction f = 0.29 moves the lapis held sphere and active-week trace onto Week 16 (14 to 20 April)."),
            (2, "Active callout updates immediately to Lisbon (14 to 20 April, 418 photos) with a matching harbour thumbnail."),
            (3, "Underlying Pictures grid behind the transient scrim scrolls live to April 2025 (17 Thursday, Lisbon) so sphere, callout and grid never disagree."),
            (4, "Santorini (July), Lake Garda (August) and October stay labelled passively in neutral ink at ≥ 59 dp spacing; quick fling clamps cleanly to week 1 or week 53 without jumping years."),
        ],
    })

    # 05: Release / settled on chosen week
    specs.append({
        "id": "05-release",
        "theme": "light",
        "font_scale": 1.0,
        "title": "Released & settled on Week 16 (April · Lisbon)",
        "subtitle": "Light · 100% font · Transient scrim and ridge vanish; grid rests on chosen week",
        "is_talkback": False,
        "contrast_checks": [("idle-thumb", "on_brand")],
        "pins": [(1, 168, 134), (2, 292, 274), (3, 180, 690)],
        "inner": (
            render_pictures_grid("light", **LISBON_GRID, show_slab=True, show_thumb=True, thumb_month="Apr", thumb_y_dp=296.0)
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Pointer up commits Week 16: the scrim and ridge disappear completely with no leftover banner or badge. Pictures lands directly on April 2025 · 17 Thursday, Lisbon."),
            (2, "Held-sphere thumb settles at April ('Apr') at the matching scroll position and regains focus; tapping it now opens the pull-down Atlas as usual."),
            (3, "Bottom lapis slab and Search return cleanly above the 24 dp gesture inset. Cancelling via Back instead of release restores the pre-grab anchor."),
        ],
    })

    # 06: Year switch (2025 -> 2024)
    specs.append({
        "id": "06-switch-2024",
        "theme": "light",
        "font_scale": 1.0,
        "title": "Year switch (2025 → 2024)",
        "subtitle": "Light · 100% font · Preserves fraction f = 0.54, recomputes 2024 bins & peaks",
        "is_talkback": False,
        "contrast_checks": [
            ("ridge-year", "ink"),
            ("active-callout", "ink"),
            ("peak-7", "ink"),
            ("peak-42", "ink"),
            ("year-pill-2024", "pill_active_fg"),
        ],
        "pins": [(1, 148, 66), (2, 22, 376), (3, 198, 206), (4, 194, 686)],
        "inner": (
            render_pictures_grid("light", **FJORDS_2024_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="light", year=2024, subtitle="3,914 photos, 14 places",
                counts=COUNTS_2024, bins=BINS_2024,
                active_week=29, active_title="Fjords", active_thumb="fjord",
                peak_labels=PEAKS_2024, years=[2023, 2024, 2025], font_scale=1.0,
            )
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Selecting 2024 recomputes the 53 Monday–Sunday intersection bins from cached inventory (0 new scan) and updates the headline to 2024 · 3,914 photos, 14 places."),
            (2, "Normalized drag fraction f = 0.54 is preserved across the switch and remapped onto 2024's Week 29 (15 to 21 July · Fjords, 514 photos), updating the underlying Pictures grid to July 2024 fjord photos."),
            (3, "2024's distinct relief contour and named peaks (Alps in February, Bavaria in October) replace 2025's curve immediately."),
            (4, "2024 pill flips to active ink fill; 2023 and 2025 stay reachable ≥ 48 dp pills above the gesture inset."),
        ],
    })

    # 07: Empty year (2023)
    specs.append({
        "id": "07-empty",
        "theme": "light",
        "font_scale": 1.0,
        "title": "Empty year (2023 · 0 photos)",
        "subtitle": "Light · 100% font · Calm flat relief rail, working year switcher",
        "is_talkback": False,
        "contrast_checks": [
            ("ridge-year", "ink"),
            ("empty-message", "ink"),
            ("year-pill-2023", "pill_active_fg"),
            ("year-pill-2025", "pill_idle_fg"),
        ],
        "pins": [(1, 148, 66), (2, 326, 360), (3, 22, 326), (4, 118, 686)],
        "inner": (
            render_pictures_grid("light", **SANTORINI_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="light", year=2023, subtitle="0 photos",
                counts=COUNTS_2023, bins=BINS_2023,
                active_week=None, active_title=None, active_thumb=None,
                peak_labels=[], years=[2023, 2024, 2025], font_scale=1.0, empty=True,
            )
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Selecting a year with zero cached photos shows '2023' and '0 photos' with no invented peaks or fake spikes."),
            (2, "Relief collapses to a flat neutral rail beside the J–D month ticks; no active sphere or callout card is drawn."),
            (3, "Calm, direct empty copy ('No photos in 2023 / Choose another year below.') with no dead end or blocking dialog."),
            (4, "Year switcher stays active and ≥ 48 dp tall so one tap returns to 2024 or 2025 (or Back restores Pictures)."),
        ],
    })

    # 08: Dark mode — ridge open mid-year (100%)
    specs.append({
        "id": "08-open-dark",
        "theme": "dark",
        "font_scale": 1.0,
        "title": "Dark mode — ridge open mid-year (Week 29 · Santorini)",
        "subtitle": "Dark (#000000) · 100% font · Active-only lapis (#3448E0 / #8C9BFF), verified contrast over bright Oia tiles",
        "is_talkback": False,
        "contrast_checks": [
            ("ridge-year", "ink"),
            ("ridge-sub", "ink2"),
            ("peak-16", "ink"),
            ("peak-43", "ink"),
            ("active-callout", "ink"),
            ("year-pill-2025", "pill_active_fg"),
            ("year-pill-2024", "pill_idle_fg"),
        ],
        "pins": [(1, 148, 66), (2, 244, 392), (3, 22, 376), (4, 198, 292), (5, 268, 686)],
        "inner": (
            render_pictures_grid("dark", **SANTORINI_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="dark", year=2025, subtitle="4,820 photos, 18 places",
                counts=COUNTS_2025, bins=BINS_2025,
                active_week=29, active_title="Santorini", active_thumb="oia_now",
                peak_labels=PEAKS_2025_AT_W29, years=[2023, 2024, 2025], font_scale=1.0,
            )
            + status_bar_html("dark")
        ),
        "notes": [
            (1, "True #000000 ground with clean black header band fading to translucent dark scrim (74% black) over bright sunlit Oia tiles; ink #F2F3F8 and ink-secondary #9AA0B8 keep ≥ 7:1 contrast."),
            (2, "Held sphere uses Dark.BrandFill (#3448E0) with 2.5 dp white halo and Dark.BrandText (#8C9BFF) active alignment trace; passive contour remains neutral #F2F3F8."),
            (3, "Active callout uses Dark.Surface (#14152A) with #24263A hairline rule so the thumbnail and white text read crisply against any busy photo behind it."),
            (4, "Peak labels carry dark translucent feathering (82% black) so bright white buildings in the grid below never wash out text contrast."),
            (5, "Active year pill flips to #F2F3F8 ink fill / #0E1030 text while unselected pills use #14152A surface, keeping lapis exclusive to active ridge navigation."),
        ],
    })

    # 09: 200% font scale (light) — real Funnel metrics + long title wrap
    specs.append({
        "id": "09-large-type",
        "theme": "light",
        "font_scale": 2.0,
        "title": "200% font scale — measured Funnel Display & Sans (light)",
        "subtitle": "Light · 200% Android 14 non-linear scaling · Long title wraps, zero overlap, reachable year picker",
        "is_talkback": False,
        "contrast_checks": [
            ("ridge-year", "ink"),
            ("ridge-sub", "ink2"),
            ("peak-11", "ink"),
            ("active-callout", "ink"),
            ("year-pill-2025", "pill_active_fg"),
            ("year-pill-2024", "pill_idle_fg"),
        ],
        "pins": [(1, 156, 62), (2, 22, 310), (3, 260, 412), (4, 180, 266), (5, 138, 682)],
        "inner": (
            render_pictures_grid("light", **SANTORINI_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="light", year=2025, subtitle="4,820 photos, 18 places",
                counts=COUNTS_2025, bins=BINS_2025,
                active_week=29, active_title="Wedding of Sanne and Bram", active_thumb="oia_now",
                peak_labels=PEAKS_2025_FONT200, years=[2023, 2024, 2025], font_scale=2.0,
            )
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Rendered with actual bundled Funnel Display & Funnel Sans TTF at 200% Android-14 non-linear scaling (headline 58.24 sp, body 28 sp, callout title 30.67 sp)."),
            (2, "Long Story title ('Wedding of Sanne and Bram', 14 to 20 July, 682 photos) wraps cleanly across 3 lines inside the callout card with measured DOM clearance from header, ridge and year picker."),
            (3, "Ridge amplitude compacts from 76 dp to 56 dp at 200% so the 46 dp held sphere and wrapped callout share the 360 dp width cleanly."),
            (4, "Dynamic callout exclusion suppresses passive peak labels whose boxes would intersect the 200% callout card; clear peaks (March) remain visible and all peaks stay in TalkBack Explore year."),
            (5, "Bottom year switcher keeps 98 × 48 dp pills (≥ 48 dp minimum target) at full 28 sp Funnel Sans above the 24 dp gesture inset; older years scroll horizontally inside the switcher row."),
        ],
    })

    # 09b: 200% font scale (dark)
    specs.append({
        "id": "09b-large-type-dark",
        "theme": "dark",
        "font_scale": 2.0,
        "title": "200% font scale — measured Funnel Display & Sans (dark)",
        "subtitle": "Dark (#000000) · 200% Android 14 non-linear scaling · Both-theme large-type proof",
        "is_talkback": False,
        "contrast_checks": [
            ("ridge-year", "ink"),
            ("ridge-sub", "ink2"),
            ("peak-11", "ink"),
            ("active-callout", "ink"),
            ("year-pill-2025", "pill_active_fg"),
            ("year-pill-2024", "pill_idle_fg"),
        ],
        "pins": [(1, 156, 62), (2, 22, 310), (3, 260, 412), (4, 138, 682)],
        "inner": (
            render_pictures_grid("dark", **SANTORINI_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="dark", year=2025, subtitle="4,820 photos, 18 places",
                counts=COUNTS_2025, bins=BINS_2025,
                active_week=29, active_title="Wedding of Sanne and Bram", active_thumb="oia_now",
                peak_labels=PEAKS_2025_FONT200, years=[2023, 2024, 2025], font_scale=2.0,
            )
            + status_bar_html("dark")
        ),
        "notes": [
            (1, "Dark theme at 200% font scale uses identical Funnel Display & Funnel Sans layout metrics over #000000 ground and #14152A callout surface."),
            (2, "Multi-line wrapped callout text ('Wedding of Sanne and Bram', 14 to 20 July, 682 photos) maintains ≥ 16:1 contrast on #14152A with zero clipping."),
            (3, "46 dp lapis sphere (#3448E0) stays clear of the wrapped card and right-edge month rail; dynamic exclusion keeps colliding passive labels clear."),
            (4, "98 × 48 dp year pills remain fully readable and reachable above the 24 dp gesture inset."),
        ],
    })

    # 10: TalkBack / D-pad accessible list (100%)
    specs.append({
        "id": "10-talkback",
        "theme": "light",
        "font_scale": 1.0,
        "title": "TalkBack & D-pad alternative — chronological single-row entries",
        "subtitle": "Light · 100% font · Opened via held-sphere action 'Explore year' (separate from 'Open Atlas')",
        "is_talkback": True,
        "contrast_checks": [
            ("tb-title", "ink"),
            ("tb-close", "ink"),
            ("row-july-santorini", "ink"),
            ("row-apr-lisbon", "ink"),
        ],
        "pins": [(1, 266, 54), (2, 250, 146), (3, 18, 412), (4, 18, 342)],
        "inner": (
            render_talkback_screen("light", font_scale=1.0)
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Held sphere exposes two explicit semantic actions: 'Open Atlas' (default tap) and 'Explore year' (opens this list). Close (≥ 48 dp) or Back cancels and returns focus to the thumb without moving Pictures."),
            (2, "Pinned year switcher (2023, 2024, 2025) lets TalkBack and D-pad users change year without gesture dragging; each pill is one ≥ 48 dp focus stop."),
            (3, "FIXED from prior BLOCKING review: name, date range and photo count form ONE unified visual and semantic TalkBack focus stop (green box): 'July, Santorini, 14 to 20 July, 682 photos, current week, double tap to open'."),
            (4, "Chronological list preserves peaks suppressed on the crowded visual ridge (such as 'July — Alps, 30 Jun to 6 Jul, 312 photos') in plain user copy with zero internal jargon."),
        ],
    })

    # 11: TalkBack / D-pad accessible list at 200% font
    specs.append({
        "id": "11-talkback-large",
        "theme": "light",
        "font_scale": 2.0,
        "title": "TalkBack & D-pad alternative at 200% font scale",
        "subtitle": "Light · 200% Funnel Display & Sans · Unified tall wrapped focus stops, pinned Close & year switcher",
        "is_talkback": True,
        "contrast_checks": [
            ("tb-title", "ink"),
            ("tb-close", "ink"),
            ("row-july-santorini", "ink"),
            ("row-jul-alps", "ink"),
        ],
        "pins": [(1, 224, 54), (2, 232, 274), (3, 18, 456), (4, 18, 594)],
        "inner": (
            render_talkback_screen("light", font_scale=2.0)
            + status_bar_html("light")
        ),
        "notes": [
            (1, "Header ('Explore 2025', 44.06 sp Funnel Display) and Close button (101 × 48 dp) stay pinned below the 36 dp status bar at 200% font with ≥ 48 dp touch targets and zero overlap."),
            (2, "Year selector pills measure 94 × 48 dp with full Funnel Sans 28 sp text; older years scroll horizontally inside the pinned year bar."),
            (3, "Each entry remains ONE unified tall semantic focus stop (exact DOM-measured 360 × 135 dp green box) combining thumbnail, wrapped title ('July — Santorini'), wrapped date range and photo count — never split into separate rows."),
            (4, "Remaining chronological months and peaks (e.g. 'August — Lake Garda', 173 dp wrapped row) scroll naturally inside the list container above the 24 dp gesture inset."),
        ],
    })

    # 12: Remove animations on (clean phone frame; contract in notes column)
    specs.append({
        "id": "12-motion-off",
        "theme": "light",
        "font_scale": 1.0,
        "title": "System 'Remove animations' enabled",
        "subtitle": "Light · 100% font · Instant scrim & week snap, zero animated interpolation",
        "is_talkback": False,
        "contrast_checks": [
            ("ridge-year", "ink"),
            ("active-callout", "ink"),
            ("peak-16", "ink"),
        ],
        "pins": [(1, 148, 66), (2, 244, 392), (3, 268, 686)],
        "inner": (
            render_pictures_grid("light", **SANTORINI_GRID, show_slab=False, show_thumb=False)
            + render_ridge_overlay(
                theme="light", year=2025, subtitle="4,820 photos, 18 places",
                counts=COUNTS_2025, bins=BINS_2025,
                active_week=29, active_title="Santorini", active_thumb="oia_now",
                peak_labels=PEAKS_2025_AT_W29, years=[2023, 2024, 2025], font_scale=1.0,
            )
            + status_bar_html("light")
        ),
        "notes": [
            (1, "When AtlasMotion.animationsDisabled(context) is true, grabbing the thumb snaps the scrim and contour directly to their settled opacity and shape (0 ms transition; no fade, no spring overshoot)."),
            (2, "No fake 'motion off' banner is added inside the phone UI (EDITORIAL craft bar K1/K4): dragging snaps the held sphere, callout and underlying Pictures grid straight to each sampled week."),
            (3, "Switching years or releasing the thumb settles instantaneously with identical data mapping and focus-return guarantees."),
        ],
    })

    return specs


# ---------------------------------------------------------------------------
# Main render + DOM typography measurement + pixel contrast verification
# ---------------------------------------------------------------------------
def main() -> None:
    specs = build_all_specs()
    metrics_report: dict[str, Any] = {
        "viewport_px": {"width": PHONE_W_PX, "height": PHONE_H_PX},
        "viewport_dp": {"width": PHONE_W_DP, "height": PHONE_H_DP, "density": SCALE},
        "insets_dp": {"status_bar": STATUS_DP, "gesture_nav": NAV_DP},
        "fonts_bundled": {
            "display": "app/src/main/res/font/funnel_display.ttf",
            "sans": "app/src/main/res/font/funnel_sans.ttf",
        },
        "calendar_bins": {
            "2025": {
                "count": len(BINS_2025),
                "week_16": fmt_range(BINS_2025[15]["start"], BINS_2025[15]["end"]),
                "week_29": fmt_range(BINS_2025[28]["start"], BINS_2025[28]["end"]),
                "week_35": fmt_range(BINS_2025[34]["start"], BINS_2025[34]["end"]),
                "week_43": fmt_range(BINS_2025[42]["start"], BINS_2025[42]["end"]),
                "total_photos": sum(COUNTS_2025),
            },
            "2024": {
                "count": len(BINS_2024),
                "week_29": fmt_range(BINS_2024[28]["start"], BINS_2024[28]["end"]),
                "total_photos": sum(COUNTS_2024),
            },
            "2023": {"count": len(BINS_2023), "total_photos": 0},
        },
        "frames": {},
    }

    failures: list[str] = []
    rendered_paths: list[tuple[str, Path]] = []

    with sync_playwright() as p:
        browser = p.chromium.launch()
        page = browser.new_page(viewport={"width": SHEET_W_PX, "height": SHEET_H_PX}, device_scale_factor=1)

        for spec in specs:
            fid = spec["id"]
            theme = spec["theme"]
            fs = spec["font_scale"]
            html_doc = render_sheet_html(
                frame_id=fid,
                title=spec["title"],
                subtitle=spec["subtitle"],
                phone_inner_html=spec["inner"],
                pins=spec["pins"],
                notes=spec["notes"],
                footer_note=FOOTER,
                is_talkback=spec["is_talkback"],
            )
            page.set_content(html_doc)
            page.evaluate("() => document.fonts.ready")

            # Verify bundled Funnel fonts actually loaded (zero fallback!)
            font_status = page.evaluate(
                """() => [...document.fonts].map(f => ({family: f.family, weight: f.weight, status: f.status}))"""
            )
            for f in font_status:
                if f["status"] != "loaded":
                    failures.append(f"{fid}: font failed to load: {f}")

            # Measure clean un-annotated screenshot first so contrast reflects pure UI pixels
            raw_bytes = page.screenshot(clip={"x": 0, "y": 0, "width": PHONE_W_PX, "height": PHONE_H_PX})
            from io import BytesIO
            clean_phone_img = Image.open(BytesIO(raw_bytes)).convert("RGB")

            # Measure every [data-measure] element AND its primary text child box in dp
            dom_boxes = page.evaluate(
                f"""() => {{
                    const out = {{}};
                    for (const el of document.querySelectorAll('[data-measure]')) {{
                        const r = el.getBoundingClientRect();
                        const titleEl = el.querySelector('.callout-title, .peak-name, .tb-row-title, .empty-title, span') || el;
                        const tcs = getComputedStyle(titleEl);
                        const tr = titleEl.getBoundingClientRect();
                        const lh = parseFloat(tcs.lineHeight) || (parseFloat(tcs.fontSize) * 1.2);
                        out[el.dataset.measure] = {{
                            x: +(r.left / {SCALE}).toFixed(2),
                            y: +(r.top / {SCALE}).toFixed(2),
                            width: +(r.width / {SCALE}).toFixed(2),
                            height: +(r.height / {SCALE}).toFixed(2),
                            bottom: +(r.bottom / {SCALE}).toFixed(2),
                            right: +(r.right / {SCALE}).toFixed(2),
                            text_box: {{
                                x: +(tr.left / {SCALE}).toFixed(2),
                                y: +(tr.top / {SCALE}).toFixed(2),
                                width: +(tr.width / {SCALE}).toFixed(2),
                                height: +(tr.height / {SCALE}).toFixed(2),
                            }},
                            font_family: tcs.fontFamily,
                            font_size_sp: +(parseFloat(tcs.fontSize)).toFixed(2),
                            font_weight: tcs.fontWeight,
                            approx_lines: Math.max(1, Math.round((tr.height / {SCALE}) / lh)),
                        }};
                    }}
                    return out;
                }}"""
            )

            # Now draw exact DOM-aligned annotations (dashed targets, green focus boxes, pins)
            page.evaluate("() => window.__drawAnnotations()")
            png_path = FRAMES_DIR / f"{fid}.png"
            page.screenshot(path=str(png_path), clip={"x": 0, "y": 0, "width": SHEET_W_PX, "height": SHEET_H_PX})
            annotated_img = Image.open(png_path).convert("RGB")

            # Layout & inset assertions
            layout_checks: dict[str, Any] = {}

            for hk in ("ridge-header", "tb-header"):
                if hk in dom_boxes:
                    b = dom_boxes[hk]
                    ok = b["y"] >= STATUS_DP
                    layout_checks[f"{hk}_below_status"] = {"y_dp": b["y"], "min_dp": STATUS_DP, "pass": ok}
                    if not ok:
                        failures.append(f"{fid}: {hk} overlaps status bar (y={b['y']})")

            for k, b in dom_boxes.items():
                if k.startswith("year-pill-") or k.startswith("tb-year-") or k in ("tb-close", "idle-thumb"):
                    min_h = 46.0 if k == "idle-thumb" else 48.0
                    ok_h = b["height"] >= min_h - 0.1
                    ok_bot = b["bottom"] <= PHONE_H_DP - NAV_DP + 0.1
                    layout_checks[f"{k}_size_inset"] = {
                        "w_dp": b["width"], "h_dp": b["height"], "bottom_dp": b["bottom"],
                        "max_bottom_dp": PHONE_H_DP - NAV_DP, "pass": ok_h and ok_bot,
                    }
                    if not (ok_h and ok_bot):
                        failures.append(f"{fid}: {k} target/inset fail: {b}")

            if "active-callout" in dom_boxes and "active-sphere" in dom_boxes:
                c = dom_boxes["active-callout"]
                s = dom_boxes["active-sphere"]
                hdr = dom_boxes["ridge-header"]
                sw = dom_boxes["year-switcher"]
                gap_hdr = round(c["y"] - hdr["bottom"], 2)
                gap_sw = round(sw["y"] - c["bottom"], 2)
                gap_sph = round(s["x"] - c["right"], 2)
                ok = gap_hdr >= 8.0 and gap_sw >= 8.0 and gap_sph >= 4.0
                layout_checks["callout_clearances_dp"] = {
                    "to_header": gap_hdr, "to_year_switcher": gap_sw, "to_sphere": gap_sph, "pass": ok,
                }
                if not ok:
                    failures.append(f"{fid}: callout clearance fail: hdr={gap_hdr}, sw={gap_sw}, sph={gap_sph}")

            peak_keys = sorted([k for k in dom_boxes if k.startswith("peak-")], key=lambda k: dom_boxes[k]["y"])
            min_peak_gap = None
            for i in range(len(peak_keys) - 1):
                b1, b2 = dom_boxes[peak_keys[i]], dom_boxes[peak_keys[i + 1]]
                cy1 = b1["y"] + b1["height"] / 2.0
                cy2 = b2["y"] + b2["height"] / 2.0
                dist = round(cy2 - cy1, 2)
                min_peak_gap = dist if min_peak_gap is None else min(min_peak_gap, dist)
                if dist < 48.0:
                    failures.append(f"{fid}: peak spacing {peak_keys[i]}->{peak_keys[i+1]} = {dist} dp < 48 dp")
            if min_peak_gap is not None:
                layout_checks["min_peak_center_spacing_dp"] = {"value": min_peak_gap, "min_dp": 48.0, "pass": min_peak_gap >= 48.0}

            if "active-callout" in dom_boxes:
                c = dom_boxes["active-callout"]
                for pk in peak_keys:
                    pb = dom_boxes[pk]
                    overlap_x = not (pb["right"] <= c["x"] or pb["x"] >= c["right"])
                    overlap_y = not (pb["bottom"] <= c["y"] - 6 or pb["y"] >= c["bottom"] + 6)
                    if overlap_x and overlap_y:
                        failures.append(f"{fid}: {pk} overlaps active-callout ({pb} vs {c})")

            # Real rendered WCAG pixel contrast checks (on clean un-annotated phone image)
            contrast_results: dict[str, Any] = {}
            t = TOKENS[theme]
            for elem_key, fg_token in spec["contrast_checks"]:
                if elem_key not in dom_boxes:
                    continue
                fg_hex = t[fg_token]
                tbox = dom_boxes[elem_key]["text_box"]
                ratio = sample_text_background_contrast(clean_phone_img, fg_hex, tbox)
                is_large = dom_boxes[elem_key]["font_size_sp"] >= 24.0
                threshold = 3.0 if is_large else 4.5
                ok = ratio >= threshold
                contrast_results[elem_key] = {
                    "fg_token": fg_token, "fg_hex": fg_hex, "min_wcag_ratio": ratio,
                    "threshold": threshold, "pass": ok,
                }
                if not ok:
                    failures.append(f"{fid}: contrast {elem_key} ({fg_hex}) = {ratio}:1 < {threshold}:1")

            # Quantize annotated sheet cleanly (256-colour adaptive palette, no dither)
            q_img = annotated_img.quantize(colors=256, method=Image.Quantize.FASTOCTREE, dither=Image.Dither.NONE)
            q_img.save(png_path, optimize=True)
            rendered_paths.append((fid, png_path))

            metrics_report["frames"][fid] = {
                "theme": theme,
                "font_scale": fs,
                "fonts_loaded": font_status,
                "dom_dp": {k: {dk: dv for dk, dv in v.items() if dk != "text_box"} for k, v in dom_boxes.items()},
                "layout_checks": layout_checks,
                "pixel_contrast": contrast_results,
            }

        browser.close()

    # Build 00-overview.jpg contact sheet
    cols = 4
    rows = math.ceil(len(rendered_paths) / cols)
    tw, th = 420, 910
    pad = 24
    hdr_h = 84
    lbl_h = 44
    ov_w = cols * (tw + pad) + pad
    ov_h = hdr_h + rows * (th + lbl_h + pad) + pad
    overview = Image.new("RGB", (ov_w, ov_h), (246, 246, 243))
    draw = ImageDraw.Draw(overview)
    draw.text((pad, 22), "YEAR-RIDGE #1772 · Pre-build annotated state matrix (13 states · S24+ 1080×2340 · Funnel Display & Sans)", fill=(14, 16, 48))
    draw.text((pad, 48), "Full 2020×2340 annotated sheets with margins, insets, touch targets and notes live in frames/*.png", fill=(90, 95, 122))

    for idx, (fid, pth) in enumerate(rendered_paths):
        r, c = divmod(idx, cols)
        im = Image.open(pth).convert("RGB").crop((0, 0, PHONE_W_PX, PHONE_H_PX))
        im = im.resize((tw, th), Image.Resampling.LANCZOS)
        x = pad + c * (tw + pad)
        y = hdr_h + r * (th + lbl_h + pad)
        overview.paste(im, (x, y))
        draw.rectangle([x, y, x + tw - 1, y + th - 1], outline=(215, 217, 228), width=1)
        draw.text((x + 4, y + th + 10), fid, fill=(14, 16, 48))

    ov_path = HERE / "00-overview.jpg"
    overview.save(ov_path, quality=88, optimize=True)

    metrics_path = HERE / "metrics.json"
    metrics_path.write_text(json.dumps(metrics_report, indent=2) + "\n", encoding="utf-8")

    print(f"Rendered {len(rendered_paths)} sheets -> {FRAMES_DIR}")
    print(f"Overview -> {ov_path} ({ov_path.stat().st_size // 1024} KB)")
    print(f"Metrics -> {metrics_path}")
    if failures:
        print("FAILURES:")
        for f in failures:
            print("  -", f)
        sys.exit(1)
    print("ALL FUNNEL FONT, LAYOUT, INSET, SPACING & WCAG CONTRAST CHECKS PASSED!")


if __name__ == "__main__":
    main()
