// BRAND-VE1 follow-up (#1488): shared drawing helpers for the synthetic
// V01–V05 state panels. Pure string building, no dependencies, deterministic.
// Everything drawn here is a proposal, not an Android measurement.

export const DP = 3; // assumed px per dp for spatial planning only (not measured)
export const VW = 1080; // phone viewport width (portrait)
export const VH = 2340; // phone viewport height (portrait)
export const STATUS = 76; // assumed status inset (px)
export const NAV = 84; // assumed gesture navigation inset (px)
export const IME = 840; // assumed IME height incl. nav (280 dp), not measured
export const GUTTER = 460; // annotation board, outside the app viewport

export const DISPLAY = "'Funnel Display', Arial, sans-serif";
export const SANS = "'Funnel Sans', Arial, sans-serif";
export const ANNOT = '#FF5A00'; // annotation colour, never an app token

// Quiet Frame v3 tokens (docs/design/QUIET_FRAME.md, AtlasTokens.kt).
export const THEMES = {
  light: {
    name: 'light', ground: '#FFFFFF', mist: '#F2F3F8', ink: '#0E1030', muted: '#5A5F7A',
    fill: '#2639C9', text: '#2639C9', onBrand: '#FFFFFF', onBrand2: '#DCE1FF',
    imeBg: '#E3E5EE', imeKey: '#FFFFFF', imeInk: '#0E1030', scrim: 'rgba(14,16,48,0.42)',
  },
  dark: {
    name: 'dark', ground: '#000000', mist: '#14152A', ink: '#F2F3F8', muted: '#9AA0B8',
    fill: '#3448E0', text: '#8C9BFF', onBrand: '#FFFFFF', onBrand2: '#DCE1FF',
    imeBg: '#1B1C2E', imeKey: '#2C2E45', imeInk: '#F2F3F8', scrim: 'rgba(0,0,0,0.62)',
  },
};
// The viewer is black in both themes (v3 Viewer, AtlasTokens.Colors.Viewer).
export const VIEWER = {
  ground: '#000000', slab: '#3448E0', track: '#14152A', sphere: '#8C9BFF', ring: '#FFFFFF',
  ink: '#FFFFFF', muted: '#9AA0B8', scrimTop: 'rgba(0,0,0,0.72)', scrimBottom: 'rgba(0,0,0,0.80)',
};

// Type roles at the assumed 3 px/dp. 200% uses Android 14+ nonlinear scaling as an
// ASSUMPTION: body/secondary ×2.0, section ×1.5, title ×1.3. Not measured.
export function type(scale = 1) {
  const big = scale > 1;
  return {
    title: { size: big ? 148 : 114, lh: big ? 160 : 132, family: DISPLAY, weight: 700, ls: -0.03 },
    section: { size: big ? 81 : 54, lh: big ? 102 : 72, family: SANS, weight: 600 },
    date: { size: big ? 72 : 48, lh: big ? 96 : 66, family: SANS, weight: 600 },
    body: { size: big ? 90 : 45, lh: big ? 132 : 66, family: SANS, weight: 400 },
    secondary: { size: big ? 84 : 42, lh: big ? 120 : 60, family: SANS, weight: 400 },
    nav: { size: big ? 84 : 42, lh: big ? 120 : 60, family: SANS, weight: 600 },
  };
}

let uid = 0;
export const resetIds = () => { uid = 0; };
const nid = (p) => `${p}${++uid}`;

export const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

export function rect(x, y, w, h, fill, r = 0, extra = '') {
  return `<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${r}" fill="${fill}" ${extra}/>`;
}

export function text(x, y, s, { size = 45, weight = 400, fill = '#000', family = SANS, anchor = 'start', ls = 0, opacity } = {}) {
  const lsAttr = ls ? ` letter-spacing="${(ls * size).toFixed(1)}"` : '';
  const op = opacity != null ? ` opacity="${opacity}"` : '';
  return `<text x="${x}" y="${y}" font-family="${family}" font-size="${size}" font-weight="${weight}" fill="${fill}" text-anchor="${anchor}"${lsAttr}${op}>${esc(s)}</text>`;
}

// Approximate advance width; conservative so wrapped text stays inside its box.
function charW(size, family, weight) {
  const base = family === DISPLAY ? 0.56 : 0.53;
  return size * (weight >= 600 ? base + 0.03 : base);
}

export function wrap(s, maxW, size, family = SANS, weight = 400) {
  const cw = charW(size, family, weight);
  const max = Math.max(1, Math.floor(maxW / cw));
  const out = [];
  for (const para of String(s).split('\n')) {
    let line = '';
    for (const word of para.split(' ')) {
      if (word.length > max) { // break very long tokens such as filenames
        if (line) { out.push(line); line = ''; }
        let w = word;
        while (w.length > max) { out.push(w.slice(0, max)); w = w.slice(max); }
        line = w;
        continue;
      }
      const cand = line ? `${line} ${word}` : word;
      if (cand.length > max) { out.push(line); line = word; } else line = cand;
    }
    out.push(line);
  }
  return out;
}

// Paragraph: returns { svg, h } where h is the used height. y is the top edge.
export function para(x, y, s, maxW, role, fill, opts = {}) {
  const lines = wrap(s, maxW, role.size, role.family, role.weight);
  const first = y + role.lh * 0.74;
  const svg = lines.map((l, i) => text(x, first + i * role.lh, l, {
    size: role.size, weight: role.weight, family: role.family, fill, ls: role.ls || 0, anchor: opts.anchor || 'start',
  })).join('');
  return { svg, h: lines.length * role.lh, lines: lines.length };
}

// ---------- synthetic art ----------
const ART = [
  ['#C9D3E8', '#6F7FA8', '#E8C88F', '#3D4B70'],
  ['#2E3A55', '#7C8DB5', '#F2D7A1', '#1B2438'],
  ['#D8E2D3', '#7FA083', '#F0E2B6', '#40604A'],
  ['#E6D3CF', '#A07A73', '#F5E6C8', '#6A4A44'],
  ['#1F2C33', '#4F7A7C', '#CFE3D9', '#12201F'],
  ['#EAE4F2', '#8E7FB0', '#F7D9A8', '#4E4470'],
];
export function photo(x, y, w, h, seed = 0, r = 8 * DP) {
  const p = ART[seed % ART.length];
  const id = nid('ph');
  const s = (seed * 37) % 100 / 100;
  const sun = Math.min(w, h) * 0.12;
  const peak1 = x + w * (0.2 + 0.2 * s), peak2 = x + w * (0.62 + 0.15 * s);
  return `<clipPath id="${id}"><rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${r}"/></clipPath>` +
    `<g clip-path="url(#${id})">${rect(x, y, w, h, p[0])}` +
    `<circle cx="${x + w * (0.72 - 0.3 * s)}" cy="${y + h * 0.28}" r="${sun}" fill="${p[2]}"/>` +
    `<path d="M${x} ${y + h} L${x} ${y + h * 0.62} L${peak1} ${y + h * 0.38} L${x + w * 0.45} ${y + h * 0.6} L${peak2} ${y + h * 0.42} L${x + w} ${y + h * 0.66} L${x + w} ${y + h} Z" fill="${p[1]}"/>` +
    `<path d="M${x} ${y + h} L${x} ${y + h * 0.8} Q${x + w * 0.5} ${y + h * (0.7 + 0.1 * s)} ${x + w} ${y + h * 0.82} L${x + w} ${y + h} Z" fill="${p[3]}"/></g>`;
}

const SKIN = ['#E8C4A8', '#C99A78', '#8D5E42', '#F1D3BC', '#B07D5B', '#6E4A35', '#D9B08C'];
const HAIR = ['#2B1E16', '#6B4A2B', '#C9A26B', '#1A1A1A', '#8A3B22', '#9A9A9A', '#3E2A1E'];
const TORSO = ['#3A4A6B', '#7A4E3A', '#2F5D50', '#6B5B8C', '#8C6A2F', '#44546A', '#5E3A52'];
const CROPBG = ['#B9C2D6', '#D2C3B4', '#AFC4B8', '#C7BCD6', '#C9C2A8', '#B4BCC4', '#D0B8C2'];
// Synthetic face crop: abstract head/shoulders, distinguishable by hair, skin, torso
// and accessories. Never derived from real people. Torso is never white.
export function face(x, y, w, h, seed = 0, r = 8 * DP, v = 0) {
  // v varies the crop (background, framing) so several crops of one synthetic person differ.
  const id = nid('fc');
  const k = seed % 7, hs = Math.floor(seed / 7) % 5;
  const cx = x + w / 2 + ((v % 3) - 1) * w * 0.07, hr = Math.min(w, h) * (0.2 + (v % 2) * 0.025), hy = y + h * (0.43 + ((v % 4) - 1.5) * 0.015);
  let hair = '';
  if (hs === 0) hair = `<path d="M${cx - hr * 1.05} ${hy} Q${cx} ${hy - hr * 1.9} ${cx + hr * 1.05} ${hy} Q${cx} ${hy - hr * 0.9} ${cx - hr * 1.05} ${hy} Z" fill="${HAIR[k]}"/>`;
  if (hs === 1) hair = `<path d="M${cx - hr * 1.15} ${hy + hr * 1.4} L${cx - hr * 1.15} ${hy - hr * 0.3} Q${cx} ${hy - hr * 1.8} ${cx + hr * 1.15} ${hy - hr * 0.3} L${cx + hr * 1.15} ${hy + hr * 1.4} L${cx + hr * 0.8} ${hy + hr * 1.4} L${cx + hr * 0.8} ${hy} L${cx - hr * 0.8} ${hy} L${cx - hr * 0.8} ${hy + hr * 1.4} Z" fill="${HAIR[k]}"/>`;
  if (hs === 2) hair = `<path d="M${cx - hr} ${hy - hr * 0.2} Q${cx - hr * 0.6} ${hy - hr * 1.5} ${cx + hr * 1.05} ${hy - hr * 0.5} L${cx + hr} ${hy - hr * 0.1} Q${cx} ${hy - hr * 0.8} ${cx - hr} ${hy - hr * 0.2} Z" fill="${HAIR[k]}"/>`;
  if (hs === 3) hair = `<circle cx="${cx}" cy="${hy - hr * 1.25}" r="${hr * 0.45}" fill="${HAIR[k]}"/><path d="M${cx - hr * 1.02} ${hy - hr * 0.1} Q${cx} ${hy - hr * 1.5} ${cx + hr * 1.02} ${hy - hr * 0.1} Q${cx} ${hy - hr * 0.75} ${cx - hr * 1.02} ${hy - hr * 0.1} Z" fill="${HAIR[k]}"/>`;
  const glasses = (seed % 3 === 1)
    ? `<g fill="none" stroke="#1A1A1A" stroke-width="${Math.max(2, hr * 0.07)}"><circle cx="${cx - hr * 0.38}" cy="${hy + hr * 0.05}" r="${hr * 0.26}"/><circle cx="${cx + hr * 0.38}" cy="${hy + hr * 0.05}" r="${hr * 0.26}"/></g>` : '';
  return `<clipPath id="${id}"><rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${r}"/></clipPath>` +
    `<g clip-path="url(#${id})">${rect(x, y, w, h, CROPBG[(seed + 3 + v) % 7])}` +
    `<path d="M${cx - w * 0.46} ${y + h} Q${cx - w * 0.42} ${hy + hr * 1.5} ${cx} ${hy + hr * 1.45} Q${cx + w * 0.42} ${hy + hr * 1.5} ${cx + w * 0.46} ${y + h} Z" fill="${TORSO[(seed + 2) % 7]}"/>` +
    `<rect x="${cx - hr * 0.32}" y="${hy + hr * 0.7}" width="${hr * 0.64}" height="${hr * 0.9}" fill="${SKIN[k]}"/>` +
    `<ellipse cx="${cx}" cy="${hy}" rx="${hr * 0.86}" ry="${hr}" fill="${SKIN[k]}"/>${hair}` +
    `<circle cx="${cx - hr * 0.36}" cy="${hy + hr * 0.05}" r="${hr * 0.08}" fill="#1A1A1A"/><circle cx="${cx + hr * 0.36}" cy="${hy + hr * 0.05}" r="${hr * 0.08}" fill="#1A1A1A"/>${glasses}</g>`;
}

// Real-aspect photo strip (v3 Collections rows): widths follow aspect ratios.
export function strip(x, y, maxW, h, seed, gap = 2 * DP) {
  const ratios = [0.75, 1.5, 1, 0.66, 1.33, 0.8, 1.78];
  let cx = x, out = '', i = 0;
  while (cx < x + maxW - 40) {
    const rr = ratios[(seed + i) % ratios.length];
    let w = Math.round(h * rr);
    if (cx + w > x + maxW) w = x + maxW - cx;
    out += photo(cx, y, w, h, seed + i, 8 * DP);
    cx += w + gap; i++;
  }
  return out;
}

// ---------- icons (24 dp glyph centred in a 48 dp target) ----------
export function icon(kind, cx, cy, c, s = 1) {
  const sw = 7 * s;
  const g = (d) => `<path d="${d}" fill="none" stroke="${c}" stroke-width="${sw}" stroke-linecap="round" stroke-linejoin="round"/>`;
  const k = 1 * s;
  switch (kind) {
    case 'back': return g(`M${cx + 12 * k} ${cy - 26 * k} L${cx - 14 * k} ${cy} L${cx + 12 * k} ${cy + 26 * k}`);
    case 'close': return g(`M${cx - 22 * k} ${cy - 22 * k} L${cx + 22 * k} ${cy + 22 * k} M${cx + 22 * k} ${cy - 22 * k} L${cx - 22 * k} ${cy + 22 * k}`);
    case 'more': return [-24, 0, 24].map((d) => `<circle cx="${cx}" cy="${cy + d * k}" r="${7 * k}" fill="${c}"/>`).join('');
    case 'info': return `<circle cx="${cx}" cy="${cy}" r="${30 * k}" fill="none" stroke="${c}" stroke-width="${6 * s}"/>` + g(`M${cx} ${cy - 2 * k} L${cx} ${cy + 16 * k}`) + `<circle cx="${cx}" cy="${cy - 15 * k}" r="${5 * k}" fill="${c}"/>`;
    case 'search': return `<circle cx="${cx - 6 * k}" cy="${cy - 6 * k}" r="${20 * k}" fill="none" stroke="${c}" stroke-width="${sw}"/>` + g(`M${cx + 9 * k} ${cy + 9 * k} L${cx + 26 * k} ${cy + 26 * k}`);
    case 'sort': return g(`M${cx - 26 * k} ${cy - 18 * k} L${cx + 26 * k} ${cy - 18 * k} M${cx - 26 * k} ${cy} L${cx + 10 * k} ${cy} M${cx - 26 * k} ${cy + 18 * k} L${cx - 6 * k} ${cy + 18 * k}`);
    case 'face': return `<circle cx="${cx}" cy="${cy}" r="${28 * k}" fill="none" stroke="${c}" stroke-width="${6 * s}"/><circle cx="${cx - 10 * k}" cy="${cy - 6 * k}" r="${4 * k}" fill="${c}"/><circle cx="${cx + 10 * k}" cy="${cy - 6 * k}" r="${4 * k}" fill="${c}"/>` + g(`M${cx - 11 * k} ${cy + 10 * k} Q${cx} ${cy + 19 * k} ${cx + 11 * k} ${cy + 10 * k}`);
    case 'imgsearch': return `<rect x="${cx - 28 * k}" y="${cy - 24 * k}" width="${44 * k}" height="${40 * k}" rx="${5 * k}" fill="none" stroke="${c}" stroke-width="${6 * s}"/><circle cx="${cx + 12 * k}" cy="${cy + 10 * k}" r="${11 * k}" fill="none" stroke="${c}" stroke-width="${6 * s}"/>` + g(`M${cx + 20 * k} ${cy + 18 * k} L${cx + 29 * k} ${cy + 27 * k}`);
    case 'heart': return g(`M${cx} ${cy + 24 * k} C${cx - 40 * k} ${cy} ${cx - 28 * k} ${cy - 30 * k} ${cx} ${cy - 12 * k} C${cx + 28 * k} ${cy - 30 * k} ${cx + 40 * k} ${cy} ${cx} ${cy + 24 * k} Z`);
    case 'edit': return g(`M${cx - 22 * k} ${cy + 22 * k} L${cx - 18 * k} ${cy + 6 * k} L${cx + 12 * k} ${cy - 24 * k} L${cx + 24 * k} ${cy - 12 * k} L${cx - 6 * k} ${cy + 18 * k} Z`);
    case 'share': return `<circle cx="${cx + 18 * k}" cy="${cy - 20 * k}" r="${9 * k}" fill="${c}"/><circle cx="${cx - 18 * k}" cy="${cy}" r="${9 * k}" fill="${c}"/><circle cx="${cx + 18 * k}" cy="${cy + 20 * k}" r="${9 * k}" fill="${c}"/>` + g(`M${cx + 18 * k} ${cy - 20 * k} L${cx - 18 * k} ${cy} L${cx + 18 * k} ${cy + 20 * k}`);
    case 'trash': return g(`M${cx - 24 * k} ${cy - 18 * k} L${cx + 24 * k} ${cy - 18 * k} M${cx - 8 * k} ${cy - 26 * k} L${cx + 8 * k} ${cy - 26 * k} M${cx - 18 * k} ${cy - 12 * k} L${cx - 14 * k} ${cy + 26 * k} L${cx + 14 * k} ${cy + 26 * k} L${cx + 18 * k} ${cy - 12 * k}`);
    case 'play': return `<path d="M${cx - 16 * k} ${cy - 24 * k} L${cx + 24 * k} ${cy} L${cx - 16 * k} ${cy + 24 * k} Z" fill="${c}"/>`;
    case 'pause': return `${rect(cx - 18 * k, cy - 24 * k, 12 * k, 48 * k, c, 3)}${rect(cx + 6 * k, cy - 24 * k, 12 * k, 48 * k, c, 3)}`;
    case 'check': return g(`M${cx - 18 * k} ${cy} L${cx - 5 * k} ${cy + 14 * k} L${cx + 20 * k} ${cy - 14 * k}`);
    case 'people': return `<circle cx="${cx}" cy="${cy - 12 * k}" r="${13 * k}" fill="none" stroke="${c}" stroke-width="${6 * s}"/>` + g(`M${cx - 26 * k} ${cy + 26 * k} Q${cx} ${cy - 6 * k} ${cx + 26 * k} ${cy + 26 * k}`);
    case 'plus': return g(`M${cx} ${cy - 22 * k} L${cx} ${cy + 22 * k} M${cx - 22 * k} ${cy} L${cx + 22 * k} ${cy}`);
    default: return '';
  }
}

// ---------- annotation overlays (drawn in ANNOT, never app chrome) ----------
export function hit(x, y, w, h) {
  return `<rect x="${x + 2}" y="${y + 2}" width="${w - 4}" height="${h - 4}" fill="none" stroke="${ANNOT}" stroke-width="4" stroke-dasharray="14 10" data-annot="hit"/>`;
}
export function focus(n, x, y) {
  return `<g data-annot="focus"><circle cx="${x}" cy="${y}" r="24" fill="${ANNOT}"/>${text(x, y + 9, String(n), { size: 26, weight: 700, fill: '#FFFFFF', anchor: 'middle' })}</g>`;
}
export function reach(fromY = 1380) {
  return `<g data-annot="reach"><path d="M${VW} ${fromY} A 980 980 0 0 0 ${150} ${VH - NAV}" fill="none" stroke="${ANNOT}" stroke-width="5" stroke-dasharray="4 14" stroke-linecap="round" opacity="0.85"/>` +
    `</g>`;
}
export function gesture(x1, y1, x2, y2) {
  return `<g data-annot="gesture"><circle cx="${x1}" cy="${y1}" r="34" fill="none" stroke="${ANNOT}" stroke-width="6"/>` +
    `<path d="M${x1} ${y1} L${x2} ${y2}" stroke="${ANNOT}" stroke-width="6" stroke-dasharray="16 10"/>` +
    `<circle cx="${x2}" cy="${y2}" r="12" fill="${ANNOT}"/></g>`;
}

// ---------- phone chrome ----------
export function statusBar(fg, bg = null, w = VW) {
  return (bg ? rect(0, 0, w, STATUS, bg) : '') +
    text(48, 52, '09:41', { size: 30, weight: 600, fill: fg }) +
    `<g fill="${fg}"><rect x="${w - 168}" y="30" width="44" height="24" rx="5"/><rect x="${w - 112}" y="26" width="10" height="30" rx="3"/><rect x="${w - 96}" y="34" width="10" height="22" rx="3"/><rect x="${w - 80}" y="42" width="10" height="14" rx="3"/></g>`;
}
export function navBar(fg, w = VW, h = VH) {
  return rect(w / 2 - 54, h - 44, 108, 12, fg, 6, 'opacity="0.7"');
}
export function ime(t, y = VH - IME, w = VW, label = 'Assumed IME, 280 dp (840 px), not measured') {
  const rows = ['qwertyuiop', 'asdfghjkl', 'zxcvbnm'];
  let s = rect(0, y, w, VH - y, t.imeBg);
  const kw = (w - 24) / 10;
  rows.forEach((r, ri) => {
    const off = (10 - r.length) * kw / 2;
    [...r].forEach((ch, i) => {
      const kx = 12 + off + i * kw, ky = y + 30 + ri * 150;
      s += rect(kx + 6, ky, kw - 12, 126, t.imeKey, 14) + text(kx + kw / 2, ky + 80, ch, { size: 44, fill: t.imeInk, anchor: 'middle' });
    });
  });
  s += rect(12 + kw * 2 + 6, y + 480, kw * 6 - 12, 126, t.imeKey, 14);
  s += rect(12 + kw * 8 + 6, y + 480, kw * 2 - 12, 126, t.fill, 14);
  return `<g data-ime="${esc(label)}">${s}</g>`;
}

// Material-like buttons with Quiet Frame tokens. Visual height 48 dp == hit height.
export function filledButton(x, y, w, label, t, role, h = 48 * DP) {
  return rect(x, y, w, h, t.fill, h / 2) + text(x + w / 2, y + h / 2 + role.size * 0.35, label, { size: role.size, weight: 600, fill: t.onBrand, anchor: 'middle' });
}
export function outlineButton(x, y, w, label, t, role, h = 48 * DP) {
  return rect(x, y, w, h, t.mist, h / 2) + text(x + w / 2, y + h / 2 + role.size * 0.35, label, { size: role.size, weight: 600, fill: t.text, anchor: 'middle' });
}
export function textButton(x, y, w, label, t, role, h = 48 * DP, anchor = 'middle') {
  const tx = anchor === 'middle' ? x + w / 2 : x + 24;
  return text(tx, y + h / 2 + role.size * 0.35, label, { size: role.size, weight: 600, fill: t.text, anchor });
}

// Held sphere states.
export function selectSphere(cx, cy, t, n = null) {
  const r = 11 * DP;
  return `<circle cx="${cx}" cy="${cy}" r="${r + 2 * DP}" fill="#FFFFFF"/><circle cx="${cx}" cy="${cy}" r="${r}" fill="${t.fill}"/>` +
    (n != null ? text(cx, cy + 12, String(n), { size: 34, weight: 700, fill: '#FFFFFF', anchor: 'middle' }) : icon('check', cx, cy, '#FFFFFF', 0.8));
}
export function loadingArc(cx, cy, t, progress = 0.58) {
  const R = 22 * DP; // 48 dp arc box (AtlasTokens.Sphere.LoadingArc), drawn static
  const a0 = Math.PI * 0.85, a1 = a0 - Math.PI * 0.7 * progress;
  const sx = cx + R * Math.cos(Math.PI * 0.85), sy = cy + R * 0.6 - R * Math.sin(Math.PI * 0.85) * 0.6;
  const ex = cx + R * Math.cos(a1), ey = cy + R * 0.6 - R * Math.sin(a1) * 0.6;
  return `<path d="M${sx} ${sy} A ${R} ${R * 0.6} 0 0 1 ${cx + R * Math.cos(Math.PI * 0.15)} ${cy + R * 0.6 - R * Math.sin(Math.PI * 0.15) * 0.6}" fill="none" stroke="${t.mist}" stroke-width="6" stroke-linecap="round"/>` +
    `<circle cx="${ex}" cy="${ey}" r="${7 * DP}" fill="${t.fill}"/>`;
}

// ---------- panel ----------
// notes: [{ h: 'Heading', items: ['line', ...] }]; focusList: ['label', ...]
export function panel({ id, child, state, theme, notes = [], focusList = [], focusStart = 1, body, w = VW, h = VH, landscape = false }) {
  // The public text guard reads one-line SVGs; synthetic coordinates are declared here.
  const allow = body.includes('52.37000') ? ' Location value is a synthetic public city-centre coordinate (guard: allow-public).' : '';
  const W = landscape ? w : w + GUTTER;
  const H = landscape ? h + 760 : h;
  const gx = landscape ? 0 : w, gy = landscape ? h : 0;
  const gw = landscape ? w : GUTTER;
  let g = rect(gx, gy, gw, H - gy, '#ECECEC');
  const cols = landscape ? 3 : 1;
  const colW = landscape ? (gw - 80) / 3 : gw - 56;
  let col = 0, cx = gx + 28, cy = gy + 56;
  const lineH = 34, size = 25;
  g += text(cx, cy, child.toUpperCase(), { size: 30, weight: 700, fill: '#1A1A1A' }); cy += 38;
  for (const wl of wrap(state, colW, 26, SANS, 700)) { g += text(cx, cy, wl, { size: 26, weight: 700, fill: '#1A1A1A' }); cy += 34; }
  for (const wl of wrap(`${theme} theme. Synthetic proposal, not a screenshot.`, colW, 23)) { g += text(cx, cy, wl, { size: 23, fill: '#555' }); cy += 30; }
  cy += 20;
  const legend = [`dashed = proposed 48 dp hit bound (144 px at assumed 3 px/dp)`, `numbers = proposed TalkBack focus order`];
  if (body.includes('data-annot="reach"')) legend.push('dotted arc = assumed right-thumb reach');
  if (body.includes('data-annot="cutout"')) legend.push('tinted strip = assumed display cutout inset');
  const imeM = body.match(/data-ime="([^"]+)"/);
  if (imeM) notes = [...notes, { h: 'Keyboard', items: [`${imeM[1]}. Drawn keyboard is a stand-in for the system IME, not app chrome.`] }];
  for (const l of legend) for (const wl of wrap(l, colW, 23)) { g += text(cx, cy, wl, { size: 23, fill: ANNOT, weight: 600 }); cy += 30; }
  cy += 20;
  const blocks = [];
  if (focusList.length) blocks.push({ h: 'Focus order', items: focusList.map((f, i) => `${i + focusStart}. ${f}`) });
  blocks.push(...notes);
  const maxY = H - 40;
  for (const b of blocks) {
    const lines = [];
    for (const it of b.items) wrap(it, colW, size).forEach((wl, i) => lines.push((i ? '   ' : '') + wl));
    if (landscape && cy + 40 + lines.length * lineH > maxY && col < cols - 1) { col++; cx = gx + 28 + col * (colW + 24); cy = gy + 56; }
    g += text(cx, cy, b.h, { size: 26, weight: 700, fill: '#1A1A1A' }); cy += 36;
    for (const l of lines) { g += text(cx, cy, l, { size, fill: '#222' }); cy += lineH; }
    cy += 18;
  }
  if (cy > maxY) g += text(gx + 28, H - 12, 'NOTE OVERFLOW', { size: 24, fill: 'red' });
  const clip = nid('vp');
  return `<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}" role="img" data-overflow="${cy > maxY}">` +
    `<title>${esc(`${child} ${state} (${theme}) synthetic pre-build state panel`)}</title>` +
    `<desc>Synthetic illustration for atlas-gallery #1488. No real faces, photos or metadata. App viewport is the left ${w} x ${h} px area; the grey board holds annotations only. Insets, IME, type scale, focus order and hit bounds are proposals, not Android measurements.${allow}</desc>` +
    `<clipPath id="${clip}"><rect x="0" y="0" width="${w}" height="${h}"/></clipPath><g clip-path="url(#${clip})" data-viewport="${w}x${h}">${body}</g>` +
    `<rect x="0.5" y="0.5" width="${w - 1}" height="${h - 1}" fill="none" stroke="#9A9A9A" stroke-width="1" data-annot="frame"/>${g}</svg>`;
}
