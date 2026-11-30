#!/usr/bin/env python3
"""
Synthetic S24+ (1080 x 2340 px, 384 x 832 dp @ 2.8125 px/dp) preflight state-frame
generator for DNA-B1 (#1259, parent #1198).

Uses Quiet Frame v3 tokens and ONE_ATLAS patterns. Produces real PNG renders via
installed Google Chrome + Playwright. Synthetic vector scenes only (no real media).
"""

from pathlib import Path
from playwright.sync_api import sync_playwright

OUT_DIR = Path(__file__).resolve().parent

# S24+ profile: 1080 x 2340 px = 384 x 832 dp (1 dp = 2.8125 px)
DP = 2.8125

CSS_BASE = f"""
* {{ box-sizing: border-box; margin: 0; padding: 0; }}
html, body {{
  width: 1080px;
  height: 2340px;
  overflow: hidden;
  font-family: 'Funnel Sans', 'Inter', 'Roboto', system-ui, -apple-system, sans-serif;
  -webkit-font-smoothing: antialiased;
}}
.phone {{
  position: relative;
  width: 1080px;
  height: 2340px;
  display: flex;
  flex-direction: column;
  background: var(--ground);
  color: var(--ink);
}}
.light {{
  --ground: #FFFFFF;
  --surface: #F2F3F8;
  --ink: #0E1030;
  --ink-secondary: #5A5F7A;
  --brand-fill: #2639C9;
  --brand-text: #2639C9;
  --on-brand: #FFFFFF;
  --on-brand-secondary: #DCE1FF;
  --border: rgba(14, 16, 48, 0.10);
  --scrim: rgba(14, 16, 48, 0.48);
  --warn-bg: #FFF4E5;
  --warn-ink: #663C00;
  --warn-border: #D97706;
  --anno: #B42318;
  --anno-bg: rgba(255, 255, 255, 0.92);
}}
.dark {{
  --ground: #000000;
  --surface: #14152A;
  --ink: #F2F3F8;
  --ink-secondary: #9AA0B8;
  --brand-fill: #3448E0;
  --brand-text: #8C9BFF;
  --on-brand: #FFFFFF;
  --on-brand-secondary: #DCE1FF;
  --border: rgba(242, 243, 248, 0.14);
  --scrim: rgba(0, 0, 0, 0.72);
  --warn-bg: #2A1D08;
  --warn-ink: #FFD89B;
  --warn-border: #F59E0B;
  --anno: #FF8A80;
  --anno-bg: rgba(20, 21, 42, 0.94);
}}

/* Insets */
.status-bar {{
  height: 101px; /* 36dp */
  padding: 28px 48px 0 48px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 34px;
  font-weight: 600;
  color: var(--ink);
  flex-shrink: 0;
  border-bottom: 2px dashed rgba(180, 35, 24, 0.35);
}}
.nav-inset {{
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 68px; /* 24dp */
  display: flex;
  align-items: center;
  justify-content: center;
  border-top: 2px dashed rgba(180, 35, 24, 0.35);
  pointer-events: none;
  z-index: 40;
}}
.nav-pill {{
  width: 320px;
  height: 12px;
  border-radius: 6px;
  background: var(--ink);
  opacity: 0.38;
}}
.side-zone-left, .side-zone-right {{
  position: absolute;
  top: 101px;
  bottom: 68px;
  width: 68px; /* 24dp edge back-gesture zone */
  pointer-events: none;
  z-index: 35;
}}
.side-zone-left {{
  left: 0;
  border-right: 2px dashed rgba(180, 35, 24, 0.22);
}}
.side-zone-right {{
  right: 0;
  border-left: 2px dashed rgba(180, 35, 24, 0.22);
}}

/* Header */
.top-bar {{
  display: flex;
  align-items: center;
  gap: 20px;
  padding: 18px 24px 18px 16px;
  min-height: 156px;
  flex-shrink: 0;
}}
.icon-btn-48 {{
  width: 135px;  /* 48dp */
  height: 135px; /* 48dp */
  border-radius: 68px;
  display: flex;
  align-items: center;
  justify-content: center;
  position: relative;
  flex-shrink: 0;
}}
.title-display {{
  font-family: 'Funnel Display', 'Funnel Sans', sans-serif;
  font-size: 76px;
  font-weight: 700;
  letter-spacing: -0.03em;
  color: var(--brand-text);
  line-height: 1.1;
}}
.subtitle {{
  font-size: 38px;
  color: var(--ink-secondary);
  margin-top: 6px;
}}

/* Main content */
.content {{
  flex: 1;
  padding: 12px 44px 90px 44px;
  display: flex;
  flex-direction: column;
  gap: 32px;
  overflow: hidden;
}}

/* Primary bulk action */
.bulk-btn {{
  min-height: 146px; /* > 48dp (135px) */
  width: 100%;
  border-radius: 68px;
  background: var(--brand-fill);
  color: var(--on-brand);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px 40px;
  font-size: 42px;
  font-weight: 600;
  text-align: center;
  line-height: 1.25;
  position: relative;
}}
.bulk-btn.disabled {{
  background: var(--surface);
  color: var(--ink-secondary);
  border: 2px solid var(--border);
}}

/* Cards & groups */
.section-head {{
  font-size: 48px;
  font-weight: 600;
  color: var(--ink);
}}
.card {{
  background: var(--surface);
  border-radius: 62px; /* ~22dp */
  padding: 34px;
  display: flex;
  flex-direction: column;
  gap: 24px;
  border: 2px solid var(--border);
}}
.card-head {{
  font-size: 42px;
  font-weight: 600;
  color: var(--ink);
}}
.card-sub {{
  font-size: 36px;
  color: var(--ink-secondary);
  line-height: 1.35;
}}
.thumbs-row {{
  display: flex;
  gap: 24px;
}}
.thumb-col {{
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}}
.thumb-box {{
  position: relative;
  width: 100%;
  height: 290px;
  border-radius: 22px; /* 8dp */
  overflow: hidden;
  border: 2px solid var(--border);
}}
.thumb-box svg {{
  width: 100%;
  height: 100%;
  display: block;
}}
.sphere-target {{
  position: absolute;
  top: 0;
  right: 0;
  width: 135px;  /* 48dp target */
  height: 135px; /* 48dp target */
  display: flex;
  align-items: center;
  justify-content: center;
}}
.sphere-selected {{
  width: 68px;
  height: 68px;
  border-radius: 34px;
  background: var(--brand-fill);
  border: 6px solid #FFFFFF; /* 2dp white halo */
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 4px 12px rgba(0,0,0,0.35);
}}
.sphere-unselected {{
  width: 68px;
  height: 68px;
  border-radius: 34px;
  background: rgba(14, 16, 48, 0.35);
  border: 6px solid #FFFFFF;
}}
.sphere-disabled {{
  width: 68px;
  height: 68px;
  border-radius: 34px;
  background: rgba(90, 95, 122, 0.35);
  border: 5px dashed rgba(255, 255, 255, 0.75);
}}
.badge-keep {{
  position: absolute;
  left: 16px;
  bottom: 16px;
  background: var(--brand-fill);
  color: var(--on-brand);
  font-size: 32px;
  font-weight: 600;
  padding: 10px 24px;
  border-radius: 28px;
}}
.badge-protected {{
  position: absolute;
  left: 16px;
  bottom: 16px;
  background: rgba(14, 16, 48, 0.82);
  color: #FFFFFF;
  font-size: 30px;
  font-weight: 600;
  padding: 10px 22px;
  border-radius: 28px;
  border: 2px solid rgba(255,255,255,0.4);
}}
.caption-btn {{
  min-height: 135px; /* 48dp touch target for Keep tap */
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 8px 12px;
  border-radius: 20px;
  background: rgba(38, 57, 201, 0.06);
}}
.dark .caption-btn {{
  background: rgba(140, 155, 255, 0.10);
}}
.cap-title {{
  font-size: 34px;
  font-weight: 600;
  color: var(--ink);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}}
.cap-meta {{
  font-size: 30px;
  color: var(--ink-secondary);
}}

/* Secondary button */
.btn-secondary {{
  min-height: 135px; /* 48dp */
  border-radius: 68px;
  border: 2px solid var(--border);
  background: transparent;
  color: var(--brand-text);
  font-size: 40px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 18px 36px;
}}

/* Confirmation sheet / dialog (bottom-anchored for one-hand reach) */
.scrim {{
  position: absolute;
  inset: 0;
  background: var(--scrim);
  z-index: 20;
}}
.bottom-sheet {{
  position: absolute;
  left: 32px;
  right: 32px;
  bottom: 96px; /* above 68px nav inset */
  background: var(--ground);
  border-radius: 68px; /* 24dp */
  padding: 48px 44px;
  z-index: 30;
  display: flex;
  flex-direction: column;
  gap: 28px;
  box-shadow: 0 24px 64px rgba(0, 0, 0, 0.35);
  border: 2px solid var(--border);
}}
.sheet-actions {{
  display: flex;
  gap: 24px;
  margin-top: 12px;
}}
.sheet-actions > * {{
  flex: 1;
}}

/* System-owned boundary */
.os-boundary {{
  border: 5px dashed var(--warn-border);
  background: var(--warn-bg);
  color: var(--warn-ink);
  border-radius: 48px;
  padding: 42px;
  display: flex;
  flex-direction: column;
  gap: 20px;
}}
.os-tag {{
  font-size: 32px;
  font-weight: 700;
  letter-spacing: 0.04em;
  text-transform: uppercase;
}}

/* Held sphere loading arc */
.loading-row {{
  display: flex;
  align-items: center;
  gap: 28px;
  padding: 36px;
  background: var(--surface);
  border-radius: 48px;
  border: 2px solid var(--border);
}}

/* Annotations */
.anno-badge {{
  position: absolute;
  background: var(--anno-bg);
  color: var(--anno);
  border: 2px solid var(--anno);
  border-radius: 16px;
  padding: 8px 16px;
  font-size: 26px;
  font-weight: 700;
  z-index: 50;
  pointer-events: none;
  box-shadow: 0 4px 12px rgba(0,0,0,0.18);
}}
.target-ring {{
  outline: 3px dashed var(--anno);
  outline-offset: -3px;
}}
.thumb-reach-zone {{
  position: absolute;
  left: 0;
  right: 0;
  bottom: 68px;
  height: 1120px;
  border-top: 3px dashed rgba(38, 57, 201, 0.45);
  background: linear-gradient(to top, rgba(38, 57, 201, 0.05), transparent);
  pointer-events: none;
  z-index: 15;
}}
"""


def svg_scene(variant: int) -> str:
    palettes = [
        ("#C9D6FF", "#2639C9", "#8C9BFF", "#0E1030"),
        ("#DCE1FF", "#3448E0", "#5A5F7A", "#14152A"),
        ("#E6ECFF", "#1D2B9A", "#7C8BFF", "#0E1030"),
    ]
    sky, hill1, sun, hill2 = palettes[variant % len(palettes)]
    return f"""
    <svg viewBox="0 0 300 260" preserveAspectRatio="xMidYMid slice" xmlns="http://www.w3.org/2000/svg">
      <rect width="300" height="260" fill="{sky}"/>
      <circle cx="220" cy="68" r="34" fill="{sun}"/>
      <path d="M0 190 Q75 110 160 165 T300 140 L300 260 L0 260 Z" fill="{hill1}" opacity="0.85"/>
      <path d="M0 215 Q110 155 210 205 T300 185 L300 260 L0 260 Z" fill="{hill2}" opacity="0.9"/>
    </svg>
    """


def status_bar(time_str="12:30") -> str:
    return f"""
    <div class="status-bar">
      <span>{time_str}</span>
      <span>S24+ · 1080×2340 (384×832 dp) · 5G 100%</span>
    </div>
    """


def nav_insets(show_labels=True) -> str:
    lbl = ""
    if show_labels:
        lbl = """
        <div class="anno-badge" style="top: 108px; right: 24px;">Top inset: 36dp (101px)</div>
        <div class="anno-badge" style="bottom: 76px; right: 24px;">Nav inset: 24dp (68px) · Side back: 24dp</div>
        """
    return f"""
    <div class="side-zone-left"></div>
    <div class="side-zone-right"></div>
    <div class="nav-inset"><div class="nav-pill"></div></div>
    {lbl}
    """


def back_icon() -> str:
    return """<svg width="64" height="64" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M19 12H5"/><path d="M12 19l-7-7 7-7"/></svg>"""


def check_icon() -> str:
    return """<svg width="38" height="38" viewBox="0 0 24 24" fill="none" stroke="#FFFFFF" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"/></svg>"""


def held_sphere_arc() -> str:
    return """
    <svg width="110" height="110" viewBox="0 0 110 110" xmlns="http://www.w3.org/2000/svg">
      <path d="M 18 82 A 42 42 0 0 1 92 38" fill="none" stroke="var(--brand-text)" stroke-width="8" stroke-linecap="round" opacity="0.35"/>
      <path d="M 18 82 A 42 42 0 0 1 68 20" fill="none" stroke="var(--brand-fill)" stroke-width="8" stroke-linecap="round"/>
      <circle cx="68" cy="20" r="14" fill="var(--brand-fill)" stroke="#FFFFFF" stroke-width="4"/>
    </svg>
    """


def wrap_html(theme: str, body_html: str) -> str:
    return f"""<!doctype html>
<html>
<head><meta charset="utf-8"><style>{CSS_BASE}</style></head>
<body>
  <div class="phone {theme}">
    {body_html}
  </div>
</body>
</html>"""


def frame_01_header_light() -> str:
    return wrap_html("light", f"""
    {status_bar()}
    <div class="top-bar">
      <div class="icon-btn-48 target-ring">{back_icon()}</div>
      <div>
        <div class="title-display">Exact copies</div>
        <div class="subtitle">Photo DNA · Light · 100% font</div>
      </div>
    </div>
    <div class="anno-badge" style="top: 238px; left: 24px;">48dp target (135×135px)</div>

    <div class="content">
      <div class="bulk-btn target-ring">Clear all duplicates (248 files, 612 MB)</div>
      <div class="card-sub" style="margin-top:-6px;">
        Eligible unprotected non-keeper copies only · estimated bytes, not freed storage.
      </div>

      <div class="section-head">Duplicates · 62 groups</div>

      <div class="card">
        <div class="card-head">3 copies · up to 4.8 MB to free</div>
        <div class="card-sub">Protected favourite stays even if you pick another copy to keep.</div>
        <div class="thumbs-row">
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(0)}
              <div class="sphere-target target-ring"><div class="sphere-disabled"></div></div>
              <div class="badge-keep">Keep</div>
            </div>
            <div class="caption-btn target-ring">
              <div class="cap-title">IMG_4102.jpg</div>
              <div class="cap-meta">Keeping · 2.4 MB</div>
            </div>
          </div>
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(0)}
              <div class="sphere-target target-ring"><div class="sphere-disabled"></div></div>
              <div class="badge-protected">Favourite</div>
            </div>
            <div class="caption-btn target-ring">
              <div class="cap-title">IMG_4102_fav.jpg</div>
              <div class="cap-meta">Protected · 2.4 MB</div>
            </div>
          </div>
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(0)}
              <div class="sphere-target target-ring"><div class="sphere-selected">{check_icon()}</div></div>
            </div>
            <div class="caption-btn target-ring">
              <div class="cap-title">IMG_4102(1).jpg</div>
              <div class="cap-meta">Eligible · 2.4 MB</div>
            </div>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-head">248 copies · burst group (&gt;200 cap)</div>
        <div class="card-sub">1 keeper + 247 eligible copies · split into 2 OS rounds of ≤200.</div>
        <div class="thumbs-row">
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(1)}
              <div class="badge-keep">Keep</div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">BURST_001.jpg</div>
              <div class="cap-meta">Keeper · 2.5 MB</div>
            </div>
          </div>
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(1)}
              <div class="sphere-target"><div class="sphere-selected">{check_icon()}</div></div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">BURST_002.jpg</div>
              <div class="cap-meta">Eligible · 2.5 MB</div>
            </div>
          </div>
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(1)}
              <div class="sphere-target"><div class="sphere-selected">{check_icon()}</div></div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">+245 more</div>
              <div class="cap-meta">Eligible copies</div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="anno-badge" style="top: 418px; right: 56px;">≥48dp primary CTA · review total ≠ 200 cap</div>
    <div class="anno-badge" style="top: 1320px; right: 56px;">48dp sphere target · 2dp white halo</div>
    {nav_insets()}
    """)


def frame_02_header_dark() -> str:
    return wrap_html("dark", f"""
    {status_bar()}
    <div class="top-bar">
      <div class="icon-btn-48">{back_icon()}</div>
      <div>
        <div class="title-display">Exact copies</div>
        <div class="subtitle">Photo DNA · Dark · 100% font</div>
      </div>
    </div>

    <div class="content">
      <div class="bulk-btn">Clear all duplicates (248 files, 612 MB)</div>
      <div class="card-sub" style="margin-top:-18px;">
        Quiet Frame v3 dark tokens: #000000 ground, #14152A surface, #3448E0 fill, #8C9BFF title.
      </div>

      <div class="section-head">Duplicates · 62 groups</div>

      <div class="card">
        <div class="card-head">3 copies · up to 4.8 MB to free</div>
        <div class="card-sub">Tap any caption to change keeper; protected copies stay untouched.</div>
        <div class="thumbs-row">
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(2)}
              <div class="sphere-target"><div class="sphere-disabled"></div></div>
              <div class="badge-keep">Keep</div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">COAST_09.jpg</div>
              <div class="cap-meta">Keeping · 2.4 MB</div>
            </div>
          </div>
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(2)}
              <div class="sphere-target"><div class="sphere-disabled"></div></div>
              <div class="badge-protected">People</div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">COAST_09_p.jpg</div>
              <div class="cap-meta">Protected · 2.4 MB</div>
            </div>
          </div>
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(2)}
              <div class="sphere-target"><div class="sphere-selected">{check_icon()}</div></div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">COAST_09(1).jpg</div>
              <div class="cap-meta">Eligible · 2.4 MB</div>
            </div>
          </div>
        </div>
      </div>

      <div class="card">
        <div class="card-head">Similar photos · 4 pairs (excluded)</div>
        <div class="card-sub">Visual pairs are never included in bulk exact-duplicate Trash.</div>
      </div>
    </div>
    {nav_insets()}
    """)


def frame_03_all_protected() -> str:
    return wrap_html("light", f"""
    {status_bar()}
    <div class="top-bar">
      <div class="icon-btn-48">{back_icon()}</div>
      <div>
        <div class="title-display">Exact copies</div>
        <div class="subtitle">All-protected / zero eligible state</div>
      </div>
    </div>

    <div class="content">
      <div class="bulk-btn disabled">No eligible duplicates to clear</div>

      <div class="card">
        <div class="card-head">All duplicates are protected or kept</div>
        <div class="card-sub">
          2 exact groups found, but every non-keeper copy is a favourite, people-protected, or in a protected folder. Nothing is eligible to move to Trash.
        </div>
      </div>

      <div class="section-head">Duplicates · 2 groups</div>

      <div class="card">
        <div class="card-head">3 copies · 0 KB eligible</div>
        <div class="card-sub">More than one copy remains when protected copies are present.</div>
        <div class="thumbs-row">
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(0)}
              <div class="badge-keep">Keep</div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">FAM_01.jpg</div>
              <div class="cap-meta">User kept</div>
            </div>
          </div>
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(0)}
              <div class="badge-protected">Favourite</div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">FAM_01_fav.jpg</div>
              <div class="cap-meta">Protected</div>
            </div>
          </div>
          <div class="thumb-col">
            <div class="thumb-box">
              {svg_scene(0)}
              <div class="badge-protected">Folder</div>
            </div>
            <div class="caption-btn">
              <div class="cap-title">FAM_01_sec.jpg</div>
              <div class="cap-meta">Protected</div>
            </div>
          </div>
        </div>
      </div>
    </div>
    <div class="anno-badge" style="top: 390px; right: 56px;">Zero eligible → no bulk Trash launch</div>
    {nav_insets()}
    """)


def frame_04_review_before_consent() -> str:
    return wrap_html("light", f"""
    {status_bar()}
    <div class="top-bar" style="opacity:0.45;">
      <div class="icon-btn-48">{back_icon()}</div>
      <div>
        <div class="title-display">Exact copies</div>
        <div class="subtitle">Background dimmed behind confirmation</div>
      </div>
    </div>

    <div class="content" style="opacity:0.35;">
      <div class="bulk-btn">Clear all duplicates (248 files, 612 MB)</div>
      <div class="card"><div class="card-head">62 groups · manifest frozen</div></div>
    </div>

    <div class="scrim"></div>
    <div class="thumb-reach-zone"></div>
    <div class="anno-badge" style="bottom: 1200px; left: 48px;">One-hand thumb reach zone (bottom half of S24+)</div>

    <div class="bottom-sheet">
      <div class="title-display" style="font-size: 60px;">Clear all duplicates</div>
      <div class="card-head" style="font-weight: 500;">
        Keeps one of each. 248 files go to Trash (~612 MB estimated).
      </div>
      <div class="card-sub">
        • Protected copies in 3 groups will stay.<br/>
        • Review total: <strong>248 files</strong> · Android consent cap: <strong>200 per request</strong> (2 rounds).<br/>
        • Recoverable Android Trash only; Back or Cancel before first consent changes nothing.
      </div>
      <div class="sheet-actions">
        <div class="btn-secondary target-ring">Cancel</div>
        <div class="bulk-btn target-ring">Move to Trash</div>
      </div>
    </div>
    <div class="anno-badge" style="bottom: 860px; right: 48px;">48dp+ Cancel / Move to Trash</div>
    {nav_insets()}
    """)


def frame_05_loading_and_os_boundary() -> str:
    return wrap_html("light", f"""
    {status_bar()}
    <div class="top-bar">
      <div class="icon-btn-48">{back_icon()}</div>
      <div>
        <div class="title-display">Exact copies</div>
        <div class="subtitle">IO verification &amp; OS consent boundary</div>
      </div>
    </div>

    <div class="content">
      <div class="loading-row">
        <div style="flex-shrink: 0;">{held_sphere_arc()}</div>
        <div>
          <div class="card-head">Checking the selected files again…</div>
          <div class="card-sub">
            Verifying full-byte SHA-256, keeper survival, scope epoch and protection flags on IO. All selection and review controls are disabled.
          </div>
        </div>
      </div>

      <div class="os-boundary">
        <div class="os-tag">System-Owned Boundary · Not Drawn by Atlas</div>
        <div class="card-head" style="color: var(--warn-ink);">
          Android MediaStore.createTrashRequest (Round 1 of 2)
        </div>
        <div class="card-sub" style="color: var(--warn-ink);">
          • Receives at most <strong>200</strong> distinct verified URIs per request (here: 200 of 248).<br/>
          • Android OS renders and owns the system Trash dialog, its wording, and Back/Deny.<br/>
          • Atlas binds the activity result to the active manifest + round ID; exit or restart aborts further rounds.
        </div>
      </div>

      <div class="card">
        <div class="card-head">What happens on Back or Deny?</div>
        <div class="card-sub">
          • Before Round 1 consent: zero changes.<br/>
          • After Round 1 succeeds, before Round 2 consent: Round 1 stays in Trash; Round 2 is not launched; Atlas queries MediaStore and reports verified counts.
        </div>
      </div>
    </div>
    {nav_insets()}
    """)


def frame_06_outcomes_dark() -> str:
    return wrap_html("dark", f"""
    {status_bar()}
    <div class="top-bar">
      <div class="icon-btn-48">{back_icon()}</div>
      <div>
        <div class="title-display">Exact copies</div>
        <div class="subtitle">Multi-round progress, stops &amp; unknown outcomes</div>
      </div>
    </div>

    <div class="content" style="gap: 26px;">
      <div class="card">
        <div class="card-head" style="color: var(--brand-text);">1. Between rounds (Round 1 verified)</div>
        <div class="card-head">Moving 200 of 248 to Trash</div>
        <div class="card-sub">
          200 confirmed in MediaStore Trash. Re-verifying remaining 48 URIs and keeper before Round 2 OS consent.
        </div>
      </div>

      <div class="card">
        <div class="card-head" style="color: var(--brand-text);">2. First cancellation (before Round 1 consent)</div>
        <div class="card-head">Stopped. Nothing was moved to Trash.</div>
        <div class="card-sub">
          Zero files changed. Review queue closed safely; user can Back out or start a new selection.
        </div>
      </div>

      <div class="card">
        <div class="card-head" style="color: var(--brand-text);">3. Later cancel or verification failure (after Round 1)</div>
        <div class="card-head">Stopped. 200 moved, 48 remaining</div>
        <div class="card-sub">
          Verified via MediaStore Trash query. Round 2 was not launched; earlier moves stay in recoverable Trash (no silent rollback).
        </div>
      </div>

      <div class="card" style="border-color: var(--warn-border);">
        <div class="card-head" style="color: var(--warn-ink);">4. Unobservable / partial MediaStore state</div>
        <div class="card-head">Stopped. 200 moved, 48 unknown</div>
        <div class="card-sub">
          MediaStore could not confirm the remaining 48 items. Not counted as success; no automatic next round. Check Trash before trying again.
        </div>
      </div>
    </div>
    {nav_insets()}
    """)


def frame_07_completion_200pct() -> str:
    return wrap_html("light", f"""
    {status_bar()}
    <div class="top-bar" style="min-height: 210px;">
      <div class="icon-btn-48">{back_icon()}</div>
      <div>
        <div class="title-display" style="font-size: 76px;">Exact copies</div>
        <div class="subtitle" style="font-size: 48px;">200% font scale · Completion</div>
      </div>
    </div>

    <div class="content" style="gap: 36px;">
      <div class="card" style="border-color: var(--brand-fill); border-width: 4px;">
        <div class="card-head" style="font-size: 64px; color: var(--brand-text);">
          Moved 248 files to Trash
        </div>
        <div class="card-sub" style="font-size: 52px; line-height: 1.3;">
          Verified in MediaStore across 2 rounds. Keepers and protected copies remain untouched.
        </div>
        <div class="bulk-btn target-ring" style="font-size: 54px; min-height: 168px;">
          Done
        </div>
      </div>

      <div class="card">
        <div class="card-head" style="font-size: 58px;">
          3 protected groups remain
        </div>
        <div class="card-sub" style="font-size: 50px; line-height: 1.3;">
          Protected copies were skipped automatically.
        </div>
      </div>
    </div>
    <div class="anno-badge" style="bottom: 148px; left: 48px;">200% font: no clipping, ≥48dp targets preserved</div>
    {nav_insets()}
    """)


FRAMES = [
    ("01-header-light-100.png", frame_01_header_light),
    ("02-header-dark-100.png", frame_02_header_dark),
    ("03-all-protected-empty.png", frame_03_all_protected),
    ("04-review-before-consent-light.png", frame_04_review_before_consent),
    ("05-loading-and-os-boundary.png", frame_05_loading_and_os_boundary),
    ("06-round-progress-and-outcomes.png", frame_06_outcomes_dark),
    ("07-completion-and-200pct-font.png", frame_07_completion_200pct),
]


def main() -> None:
    with sync_playwright() as p:
        browser = p.chromium.launch(
            executable_path="/usr/bin/google-chrome",
            args=["--no-sandbox", "--disable-gpu"],
        )
        page = browser.new_page(viewport={"width": 1080, "height": 2340}, device_scale_factor=1)
        for filename, builder in FRAMES:
            page.set_content(builder(), wait_until="load")
            out_path = OUT_DIR / filename
            page.screenshot(path=str(out_path), full_page=False)
            print(f"Rendered {out_path.name}")
        browser.close()


if __name__ == "__main__":
    main()
