// V03 People browse and sort (#787). Parity source: featurepeopleui/PeopleHomeScreen.kt,
// PeopleStatusCopy.kt and AtlasGalleryHeader on main. Rows follow v3 Collections
// (name, count, latest date, real-shape strip), not the current circle grid.
import {
  DP, VW, VH, STATUS, NAV, IME, type, rect, text, para, strip, icon, hit, focus, reach, gesture,
  statusBar, navBar, ime, filledButton, loadingArc, ANNOT,
} from './lib.mjs';

const T1 = type(1);
const T2 = type(2);

// Shared app header: Back at left, icon actions at right, large v3 title below.
export function appHeader(t, T, { title, actions = [], back = true, focusFrom = null, w = VW, titleY = null }) {
  let s = rect(0, 0, w, VH, t.ground) + statusBar(t.ink, null, w);
  const by = STATUS + 24;
  if (back) s += icon('back', 84, by + 72, t.ink) + hit(12, by, 144, 144);
  let x = w - 12 - 144 * actions.length;
  const placed = [];
  for (const a of actions) { s += icon(a, x + 72, by + 72, t.ink) + hit(x, by, 144, 144); placed.push(x); x += 144; }
  let y = titleY ?? STATUS + 192 + 12;
  let titleH = 0;
  if (title) {
    const p = para(48, y, title, w - 96, T.title, t.text);
    s += p.svg; titleH = p.h;
  }
  if (focusFrom) {
    let n = focusFrom;
    if (back) s += focus(n++, 150, by + 18);
    if (title) s += focus(n++, Math.min(w - 60, 60 + title.length * T.title.size * 0.56), y + 40);
    placed.forEach((px) => { s += focus(n++, px + 128, by + 18); });
  }
  return { svg: s, bottom: y + titleH };
}

export function personRow(t, T, x, y, w, { name, count, date, seed }) {
  let s = '';
  let yy = y;
  const n = para(x, yy, name, w, T.section, t.ink); s += n.svg; yy += n.h;
  const c = para(x, yy, count, w, T.secondary, t.ink); s += c.svg; yy += c.h;
  const d = para(x, yy, date, w, T.secondary, t.muted); s += d.svg; yy += d.h + 12;
  const sh = T === T2 ? 200 : 240;
  s += strip(x, yy, w, sh, seed);
  yy += sh;
  return { svg: s + hit(x - 24, y - 12, w + 48, yy - y + 24), h: yy - y };
}

const PEOPLE = [
  { name: 'Avery', count: '186 photos and 12 videos', date: 'Latest 16 November', seed: 1 },
  { name: 'Noor', count: '154 photos', date: 'Latest 2 November', seed: 3 },
  { name: 'Maya Jansen', count: '97 photos and 4 videos', date: 'Latest 28 October', seed: 5 },
  { name: 'Marit', count: '61 photos', date: 'Latest 12 October', seed: 2 },
];
const LONGP = [
  { name: 'Alexandra van den Berg-Oosterhuis', count: '186 photos and 12 videos', date: 'Latest 16 November', seed: 1 },
  { name: 'Bartholomeus Wilhelmina de Vries', count: '154 photos', date: 'Latest 2 November', seed: 3 },
];

function rows(t, T, y, list, max = VH - NAV) {
  let s = '';
  for (const p of list) {
    if (y > max) break;
    const r = personRow(t, T, 48, y, VW - 96, p);
    s += r.svg; y += r.h + 20 * DP;
  }
  return s;
}

function statusLine(t, T, y, line, active) {
  let s = '';
  let x = 48;
  if (active) { s += loadingArc(48 + 66, y + 30, t, 0.58); x = 48 + 160; }
  s += text(x, y + 44, line, { size: T.secondary.size, fill: t.muted });
  return s;
}

const PARITY = 'Parity: header actions Sort people, AtlasSearch (with whole-library scope) and the menu (Scan now, Discover faces, Review unknown faces, each only when allowed); PeopleHomeScreen.kt ~L210-L240.';
const ROWS = 'Rows (v3): name, count line, latest-date line, real-shape strip with 8 dp (24 px) corners. No middle-dot meta, no circular portraits. Whole row is one 48 dp+ target.';

export function v03(theme, t) {
  const panels = [];
  const add = (state, body, focusList, notes, extra = {}) => panels.push({ child: 'v03', state, theme, body, focusList, notes, ...extra });
  const HEAD = ['sort', 'search', 'more'];

  // a: populated, 68 people
  {
    const h = appHeader(t, T1, { title: 'People', actions: HEAD, focusFrom: 1 });
    const body = h.svg + rows(t, T1, h.bottom + 40, PEOPLE) + focus(6, VW - 60, h.bottom + 70) + rect(VW - 14, h.bottom + 40, 8, 120, t.muted, 4, 'opacity="0.5"') + navBar(t.ink) + reach(1500);
    add('a-populated-68', body, ['Back to Collections', 'People (heading)', 'Sort people', 'Search people', 'More options', 'Avery, 186 photos and 12 videos, latest 16 November (row opens the person)'], [
      { h: 'State', items: ['Opened from Collections with 68 people. The list is lazy and scrolls; a thin system scroll indicator appears only while scrolling.', ROWS, PARITY] },
      { h: 'Reach', items: ['Rows fill the thumb zone; Sort, Search and More sit in the top stretch zone, as in the current header. Back = system Back.'] },
    ]);
  }
  // b: sort sheet with all ten choices
  {
    const h = appHeader(t, T1, { title: 'People', actions: HEAD });
    let s = h.svg + rows(t, T1, h.bottom + 40, PEOPLE) + rect(0, 0, VW, VH, t.scrim);
    const opts = [['Media count, most first', 1], ['Media count, fewest first'], ['Name, A to Z'], ['Name, Z to A'], ['Most recent, newest first'], ['Most recent, oldest first'], ['First appearance, newest first'], ['First appearance, oldest first'], ['Random'], ['Random, reverse']];
    const top = VH - NAV - 160 - opts.length * 144 - 48;
    s += rect(0, top, VW, VH - top + 80, t.mist, 22 * DP) + rect(VW / 2 - 48, top + 24, 96, 12, t.muted, 6, 'opacity="0.5"');
    s += text(72, top + 120, 'Sort people', { size: T1.section.size * 1.2, weight: 600, fill: t.ink }) + focus(1, VW - 60, top + 100);
    opts.forEach(([label, sel], i) => {
      const y = top + 160 + i * 144;
      s += sel ? `<circle cx="120" cy="${y + 72}" r="30" fill="none" stroke="${t.fill}" stroke-width="6"/><circle cx="120" cy="${y + 72}" r="16" fill="${t.fill}"/>`
        : `<circle cx="120" cy="${y + 72}" r="30" fill="none" stroke="${t.muted}" stroke-width="6"/>`;
      s += text(186, y + 88, label, { size: T1.body.size, fill: t.ink, weight: sel ? 600 : 400 }) + hit(24, y, VW - 48, 144);
      if (i < 2) s += focus(i + 2, VW - 60, y + 30);
    });
    add('b-sort-sheet', s + navBar(t.ink), ['Sort people (sheet title)', 'Media count, most first, selected', 'Media count, fewest first, not selected', '... all ten options in order'], [
      { h: 'State', items: ['Sort people sheet with all ten existing choices: five keys (media count, name, most recent, first appearance, random) in both directions (PeopleSortSheet). Selected choice shows the filled radio and is announced "selected".', 'Choosing an option applies it and closes the sheet (existing). Back or a scrim tap closes without change.'] },
      { h: 'Copy', items: ['Labels drop the middle dot of the current strings ("Media count · most first" becomes "Media count, most first"). Wording otherwise unchanged.'] },
      { h: 'Shape', items: ['Mist sheet, 22 dp top corners, 48 dp rows. The earlier three-option caption is withdrawn.'] },
    ]);
  }
  // c: search with IME, results
  const searchHeader = (q) => {
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    const by = STATUS + 24;
    s += icon('back', 84, by + 72, t.ink) + hit(12, by, 144, 144);
    s += rect(168, by + 6, VW - 168 - 36, 132, t.mist, 66) + text(228, by + 88, q, { size: T1.body.size, fill: t.ink });
    s += rect(228 + q.length * 25 + 6, by + 40, 4, 64, t.text) + icon('close', VW - 36 - 72, by + 72, t.muted, 0.8) + hit(VW - 36 - 144, by, 144, 144);
    s += rect(48, by + 180, 230, 96, t.fill, 48) + text(163, by + 240, 'People', { size: T1.nav.size, weight: 600, fill: t.onBrand, anchor: 'middle' });
    s += rect(296, by + 180, 330, 96, t.mist, 48) + text(461, by + 240, 'Whole library', { size: T1.nav.size, weight: 600, fill: t.text, anchor: 'middle' });
    s += hit(48, by + 156, 230, 144) + hit(296, by + 156, 330, 144);
    return s;
  };
  {
    let s = searchHeader('ma');
    s += rows(t, T1, STATUS + 24 + 340, PEOPLE.slice(2), VH - IME - 300) + ime(t);
    s += focus(1, 150, STATUS + 40) + focus(2, 900, STATUS + 40) + focus(3, 1000, STATUS + 40) + focus(4, 260, STATUS + 220) + focus(5, 600, STATUS + 220) + focus(6, VW - 60, STATUS + 400);
    add('c-search-ime', s, ['Close search', 'Search people, "ma", edit box', 'Clear search', 'People scope, selected', 'Whole library scope', 'Maya Jansen (first match)'], [
      { h: 'State', items: ['Search opened from the header; keyboard up. Matches filter by name as you type (existing scopedNameMatches); unnamed groups are not matched.', 'Scope chips mirror the existing AtlasSearch scope switch; Whole library hands off to library search.', 'Results stay above the assumed IME; the list scrolls in the space between.'] },
      { h: 'Assumption', items: ['IME 280 dp is a drawing assumption, not a device measurement.'] },
    ]);
  }
  // d: no matches
  {
    let s = searchHeader('zq');
    const cy = (STATUS + 400 + VH - IME) / 2;
    s += icon('people', VW / 2, cy - 80, t.muted, 1.1) + text(VW / 2, cy + 60, 'No matching people', { size: T1.body.size, fill: t.ink, anchor: 'middle' }) + focus(5, VW / 2 + 260, cy + 40);
    s += ime(t);
    add('d-no-match-ime', s, ['Close search', 'Search people, "zq"', 'Clear search', 'Scopes', 'No matching people'], [
      { h: 'State', items: ['No name matches. Existing empty title "No matching people" (one line, no extra action). Clear or Whole library are the next steps, both already on screen.'] },
    ]);
  }
  // e: empty, scan can start
  const emptyBody = (title, status, button) => {
    const h = appHeader(t, T1, { title: 'People', actions: ['sort', 'search', 'more'], focusFrom: 1 });
    let s = h.svg + text(48, h.bottom + 60, status, { size: T1.secondary.size, fill: t.muted });
    const cy = 1240;
    s += icon('people', VW / 2, cy - 120, t.muted, 1.1) + text(VW / 2, cy, title, { size: T1.body.size, fill: t.ink, anchor: 'middle' }) + focus(6, VW / 2 + 200, cy - 20);
    if (button) s += filledButton(VW / 2 - 260, cy + 80, 520, button, t, T1.nav) + focus(7, VW / 2 + 290, cy + 100);
    return s + navBar(t.ink);
  };
  add('e-empty-ready', emptyBody('No people', 'Not started', 'Discover faces'), ['Back', 'People', 'Sort', 'Search', 'More', 'No people', 'Discover faces'], [
    { h: 'State', items: ['Nothing scanned yet and a scan may start (phase READY and mayStartScan). Existing title "No people" with the existing "Discover faces" action; status line "Not started".', 'The button only appears when that capability is real; otherwise see panels f and h.'] },
    { h: 'Target', items: ['Discover faces is a 48 dp tall, 520 px wide filled button (the earlier 108 px Start scan is replaced).'] },
  ]);
  add('f-permission-denied', emptyBody('No people', 'Permission required', null), ['Back', 'People', 'Sort', 'Search', 'More', 'Permission required (status)', 'No people'], [
    { h: 'State', items: ['Photo access was denied or revoked. Status "Permission required" (PeopleStatusCopy.kt). No Discover faces button and no Scan now in the menu (both gated off).', 'Granting access stays in Settings > People and the system dialog; this panel adds no new route.'] },
  ]);
  // g: scanning with arc
  {
    const h = appHeader(t, T1, { title: 'People', actions: HEAD, focusFrom: 1 });
    let s = h.svg + statusLine(t, T1, h.bottom + 20, 'Finding people, 7.140 of 12.305', true) + focus(6, VW - 60, h.bottom + 50);
    s += rows(t, T1, h.bottom + 150, PEOPLE.slice(0, 3)) + navBar(t.ink);
    add('g-scanning', s, ['Back', 'People', 'Sort', 'Search', 'More', 'Finding people, 7.140 of 12.305 (polite status)', 'Rows'], [
      { h: 'State', items: ['Scan running with people already found. The held sphere sits on its arc beside a plain count; no bar or banner (BRAND-L4 PeopleScanProgress).', 'Copy proposal: "Finding people, 7.140 of 12.305". The current line "Finding people · Pause" uses a middle dot; Pause lives in Settings > People (#664), so it is not drawn here.'] },
      { h: 'Motion', items: ['The sphere moves only as progress changes; with Remove animations it jumps to each new position.'] },
    ]);
  }
  // h: paused
  {
    const h = appHeader(t, T1, { title: 'People', actions: HEAD, focusFrom: 1 });
    let s = h.svg + statusLine(t, T1, h.bottom + 20, 'Paused', false) + focus(6, 300, h.bottom + 50);
    s += rows(t, T1, h.bottom + 150, PEOPLE.slice(0, 3)) + navBar(t.ink);
    add('h-paused', s, ['Back', 'People', 'Sort', 'Search', 'More', 'Paused (status)', 'Rows'], [
      { h: 'State', items: ['Scan paused (by the user, battery or charger rules). Status shows the existing phase word: Paused, Waiting for charger, Battery low or Storage low.', 'Resume is in Settings > People (#664), not on this page. The current "Paused · Resume" string drops the dot and the inline word.'] },
    ]);
  }
  // i: needs attention
  {
    const h = appHeader(t, T1, { title: 'People', actions: HEAD, focusFrom: 1 });
    let s = h.svg + statusLine(t, T1, h.bottom + 20, 'Needs attention', false) + focus(6, 400, h.bottom + 50);
    s += rows(t, T1, h.bottom + 150, PEOPLE.slice(0, 3)) + navBar(t.ink);
    add('i-needs-attention', s, ['Back', 'People', 'Sort', 'Search', 'More', 'Needs attention (status)', 'Rows (unchanged)'], [
      { h: 'State', items: ['The scan failed. Existing status "Needs attention"; the people already found stay listed and nothing changes.', 'The earlier "Scan/search interrupted" card with Retry/Back is WITHDRAWN: People has no capability-backed retry; recovery is Settings > People, plus Scan now in the menu when allowed.'] },
    ]);
  }
  // j: 200% long names
  {
    const h = appHeader(t, T2, { title: 'People', actions: HEAD, focusFrom: 1 });
    add('j-text-200-long', h.svg + rows(t, T2, h.bottom + 40, LONGP) + navBar(t.ink), ['Back', 'People', 'Sort', 'Search', 'More', 'Alexandra van den Berg-Oosterhuis, 186 photos and 12 videos, latest 16 November'], [
      { h: 'State', items: ['200% system font with long names. Names wrap onto two lines; count and date stay on their own lines; the strip shortens to 200 px but keeps real shapes. Rows grow; nothing is ellipsised.', 'Icon actions keep 48 dp targets; the title scales nonlinearly (assumed 1.3x).'] },
    ]);
  }
  // k: landscape with insets
  {
    const LW = 2340, LH = 1080, CUT = 96;
    const T = T1;
    let s = rect(0, 0, LW, LH, t.ground) + `<g transform="translate(${CUT},0)">${statusBar(t.ink, null, LW - CUT)}</g>`;
    const by = STATUS + 8;
    s += icon('back', CUT + 84, by + 72, t.ink) + hit(CUT + 12, by, 144, 144);
    s += text(CUT + 190, by + 104, 'People', { size: 84, weight: 700, family: T.title.family, fill: t.text, ls: -0.03 });
    [0, 1, 2].forEach((i) => { const x = LW - 12 - 144 * (3 - i); s += icon(HEAD[i], x + 72, by + 72, t.ink) + hit(x, by, 144, 144); });
    const colW = (LW - CUT - 48 - 72 - 48) / 2;
    PEOPLE.slice(0, 2).forEach((p, i) => { s += personRow(t, T, CUT + 48 + i * (colW + 72), 300, colW, { ...p }).svg; });
    s += navBar(t.ink, LW, LH);
    s += `<rect x="0" y="0" width="${CUT}" height="${LH}" fill="${ANNOT}" opacity="0.10"/>` + text(CUT / 2, LH / 2, 'cutout', { size: 22, fill: ANNOT, anchor: 'middle', weight: 700 });
    add('k-landscape', s, ['Back', 'People', 'Sort', 'Search', 'More', 'Rows, left column then right'], [
      { h: 'State', items: ['Landscape 2340 x 1080 with an assumed 96 px display-cutout inset on the left (tinted). Content stays inside safe drawing insets; rows flow in two columns; header compacts the title onto the top bar.', 'Assumption only: cutout side, size and nav inset differ per device and rotation.'] },
      { h: 'Focus', items: ['Reading order goes row by row: left column item, then right column item.'] },
    ], { landscape: true, w: LW, h: LH });
  }
  return panels;
}
