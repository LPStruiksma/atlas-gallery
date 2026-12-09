// BRAND-VE1-V04R (#1496): corrective V04 person page and profile picture panels.
// Reuses the #1488 drawing helpers in ../../render/lib.mjs read-only; nothing in
// the shared pack changes. Hit bounds use exact-size target() rects (the #1530
// fix): the drawn rect IS the proposed 48 dp target, no 2 px inset.
// Parity sources on main af654a0b: PersonPageScreen.kt, PersonPageRoute.kt,
// PersonFaceCoverChooser.kt, PeopleDiscoveryHost.kt choosePersonCover.
import {
  DP, VW, VH, STATUS, NAV, IME, type, rect, text, para, face, photo, icon, focus,
  statusBar, navBar, selectSphere, loadingArc, ime, outlineButton, filledButton, textButton, ANNOT, SANS,
} from '../../render/lib.mjs';

const T1 = type(1);
const T2 = type(2);
const BY = STATUS + 24; // top row of 48 dp targets (100..244)
const TILE = 356; // LARGE square stop: 3 columns, 2 dp (6 px) gap
const CW = 480; // chooser tile (two adaptive columns), 8 dp (24 px) gutter
const COVER_A = { seed: 23, v: 0 }; // automatic cover (synthetic face)
const COVER_B = { seed: 23, v: 2 }; // the crop the user picks

export function target(x, y, w, h, name) {
  return `<rect x="${x}" y="${y}" width="${w}" height="${h}" fill="none" stroke="${ANNOT}" stroke-width="4" stroke-dasharray="14 10" data-annot="hit" data-target="${name}"/>`;
}

function topRow(t, { lead = 'back', leadName = 'Back', actions = [['search', 'Search in this person'], ['more', 'More options']] } = {}) {
  let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
  s += icon(lead, 84, BY + 72, t.ink) + target(12, BY, 144, 144, leadName);
  actions.forEach(([k, name], i) => {
    const x = VW - 12 - 144 - (actions.length - 1 - i) * 156; // 4 dp gutter between targets
    s += icon(k, x + 72, BY + 72, t.ink) + target(x, BY, 144, 144, name);
  });
  return s;
}

function fallback(x, y, w, h, t, r) {
  return rect(x, y, w, h, t.mist, r) + icon('people', x + w / 2, y + h / 2, t.muted, w / 120);
}

// Person identity: a 120 dp real face crop on a 22 dp secondary-surface radius
// (v3: people are not arbitrary circles), then the clickable name and plain count.
function identity(t, T, { y, name = 'Avery', count, cover = COVER_A, nameTarget = true }) {
  let s = '';
  const P = 120 * DP;
  s += cover ? face(48, y, P, P, cover.seed, 22 * DP, cover.v) : fallback(48, y, P, P, t, 22 * DP);
  const ty = y + P + 30;
  const tp = para(48, ty, name, VW - 96, T.title, t.text);
  s += tp.svg;
  const tw = Math.min(VW - 72, Math.max(...wrapLens(name, T)) + 48);
  const th = Math.max(144, tp.h + 12);
  if (nameTarget) s += target(24, ty - 6, tw, th, 'Name, heading (Edit name)');
  let yy = ty - 6 + th + 6;
  if (count != null) { const c = para(48, yy, count, VW - 96, T.secondary, t.muted); s += c.svg; yy += c.h; }
  return { svg: s, bottom: yy + 30, titleY: ty, portraitY: y };
}
function wrapLens(name, T) {
  const cw = T.title.size * 0.59;
  const max = Math.floor((VW - 96) / cw);
  const lines = []; let line = '';
  for (const w of name.split(' ')) { const c = line ? `${line} ${w}` : w; if (c.length > max) { lines.push(line); line = w; } else line = c; }
  lines.push(line);
  return lines.map((l) => l.length * cw);
}

function squareGrid(t, T, y, seed, { selected = [] } = {}) {
  let s = '';
  const dh = para(48, y, '16 November', VW - 96, T.date, t.ink); s += dh.svg;
  let yy = y + dh.h + 18, i = 0;
  while (yy < VH) {
    for (let c = 0; c < 3; c++) {
      const x = c * (TILE + 2 * DP);
      s += photo(x, yy, TILE, TILE, seed + i, 0);
      if (selected.includes(i)) s += selectSphere(x + TILE - 54, yy + 54, t);
      i++;
    }
    yy += TILE + 2 * DP;
  }
  return s;
}

function chooserTop(t, T, title = 'Change profile picture') {
  let s = topRow(t, { leadName: 'Close (back arrow)', actions: [] }) + focus(1, 150, BY + 18);
  const tp = para(48, BY + 168, title, VW - 96, T.title, t.text);
  s += tp.svg;
  return { svg: s, y: BY + 168 + tp.h + 24 };
}

function chooserGrid(t, y, n, { selected = -1, fallbackAt = [], lift = -1, focusRing = -1, focusFrom = 3, tiles = 4 } = {}) {
  let s = '';
  for (let i = 0; i < n; i++) {
    const x = 48 + (i % 2) * (CW + 24), yy = y + Math.floor(i / 2) * (CW + 24);
    if (yy > VH) break;
    const up = i === lift ? -2 * DP : 0; // Lift: rises a hair (2 dp)
    if (i === lift) s += rect(x + 6, yy + 12, CW, CW, 'rgba(14,16,48,0.22)', 8 * DP);
    if (fallbackAt.includes(i)) s += fallback(x, yy + up, CW, CW, t, 8 * DP);
    else s += face(x, yy + up, CW, CW, 23, 8 * DP, i);
    if (i === selected) s += selectSphere(x + CW - 60, yy + up + 60, t);
    if (i === focusRing) s += `<rect x="${x - 9}" y="${yy - 9}" width="${CW + 18}" height="${CW + 18}" rx="${8 * DP + 9}" fill="none" stroke="${t.ink}" stroke-width="${3 * DP}" data-focus-indicator="keyboard"/>`;
    if (yy + CW <= VH - NAV && i < tiles) s += target(x, yy, CW, CW, `Face ${i + 1}`) + focus(focusFrom + i, x + 40, yy + 40);
  }
  return s;
}

function liftAnnot(x, y) {
  // Ghost of the held sphere arriving from below the tile corner (annotation only).
  return `<g data-annot="motion"><circle cx="${x}" cy="${y + 150}" r="33" fill="none" stroke="${ANNOT}" stroke-width="5" stroke-dasharray="8 8"/>` +
    `<path d="M${x} ${y + 112} L${x} ${y + 52}" stroke="${ANNOT}" stroke-width="6" stroke-dasharray="12 8"/>` +
    `<path d="M${x - 16} ${y + 70} L${x} ${y + 48} L${x + 16} ${y + 70}" fill="none" stroke="${ANNOT}" stroke-width="6"/></g>`;
}

const SRC = 'main af654a0b';
const TOK = { h: 'Tokens (assumed 3 px/dp)', items: ['Title 38/44 sp Funnel Display 700 brand-text; secondary 14/20 sp ink-secondary.', 'Portrait 120 dp face crop, 22 dp radius (no circle).', 'Selected: lapis 22 dp sphere + 2 dp white halo. No tile outline.'] };

export function v04r(theme, t) {
  const out = [];
  const add = (state, body, focusList, notes) => out.push({ child: 'v04 revision (#1496)', state, theme, body, focusList, notes });
  const PAGE_FOCUS = ['Back to People', 'Search in this person', 'More options', 'Avery, heading; double-tap to Edit name', 'Count', 'Photos, row by row'];
  const page = (T, opts) => {
    let s = topRow(t);
    const id = identity(t, T, { y: BY + 168, ...opts });
    s += id.svg;
    s += focus(1, 150, BY + 18) + focus(2, VW - 12 - 144 - 156 + 128, BY + 18) + focus(3, VW - 40, BY + 18);
    if (opts.nameTarget !== false) s += focus(4, VW - 60, id.titleY + 40);
    return { svg: s, id };
  };

  // 01 before: automatic cover visible on the page
  {
    const p = page(T1, { count: '4.812 photos and 233 videos' });
    add('01-page-before-automatic-cover', p.svg + squareGrid(t, T1, p.id.bottom, 1) + focus(5, VW - 60, p.id.titleY + 180) + navBar(t.ink), PAGE_FOCUS, [
      { h: 'State', items: ['Supersedes v04 a. The person page keeps its visible portrait: here the automatic cover (no custom choice yet).', `Source: PersonPageScreen.kt L308-L315 (portrait box) and PersonPageRoute.kt L385-L386 (canonical/custom face), ${SRC}.`, 'Timeline keeps its existing stops: square 3/4/7 columns, month 12, year 28, and pinch-out past the largest square enters the real-ratio rows (#527, Screen L187-L208). This panel shows the LARGE square stop.'] },
      { h: 'Flow', items: ['01 before > 02 chooser tap > 03 after. 04-05 reset to automatic.'] },
      TOK,
    ]);
  }
  // 02 chooser: tap face 3, Lift
  {
    const c = chooserTop(t, T1);
    const body = c.svg + chooserGrid(t, c.y, 8, { lift: 2, focusFrom: 3 }) + liftAnnot(48 + CW - 60, c.y + CW + 24 + 60) + navBar(t.ink);
    add('02-chooser-pick-lift', body + focus(2, VW - 60, BY + 200), ['Close', 'Change profile picture', 'Choose profile picture, face 1', 'Choose profile picture, face 2', 'Choose profile picture, face 3 (tapped)', 'Choose profile picture, face 4'], [
      { h: 'State', items: ['Automatic cover, so nothing is selected and "Use automatic" is hidden (Chooser L71-L77).', 'User taps face 3: one tap chooses, no confirm step (Chooser L86-L87, Route L473-L481).'] },
      { h: 'Motion', items: ['Lift, user-triggered: the tapped tile rises 2 dp and the held sphere arrives from below its corner over 200 ms (orange ghost).', 'Remove animations on: the tile does not rise; sphere and close cut at once.', 'Nothing moves on its own.'] },
      { h: 'Async save', items: ['The save runs off the main thread (host.choosePersonCover). Only when it returns true does the chooser close (Route L479). See 06 for false.'] },
    ]);
  }
  // 03 after: chooser closed, chosen face visible
  {
    const p = page(T1, { count: '4.812 photos and 233 videos', cover: COVER_B });
    add('03-page-after-choose', p.svg + squareGrid(t, T1, p.id.bottom, 1) + focus(5, VW - 60, p.id.titleY + 180) + navBar(t.ink), PAGE_FOCUS, [
      { h: 'State', items: ['Back on the page after a successful save: the portrait now shows face 3 (custom cover).', 'Same zoom stop and scroll as 01: the chooser is a dialog over the page, so the grid state is untouched (Route L468-L492).', 'No toast or extra confirmation is added; the changed portrait is the feedback.'] },
      { h: 'Back', items: ['Back or Close in the chooser returns here without change (onDismiss, Route L490).'] },
      TOK,
    ]);
  }
  // 04 chooser with custom cover: selected sphere, Use automatic, keyboard focus on another tile
  {
    const c = chooserTop(t, T1);
    let s = c.svg;
    s += `${text(72, c.y + 72 + T1.nav.size * 0.35, 'Use automatic', { size: T1.nav.size, weight: 600, fill: t.text })}` + target(24, c.y, 444, 144, 'Use automatic') + focus(3, 440, c.y + 20);
    s += chooserGrid(t, c.y + 168, 8, { selected: 2, focusRing: 3, focusFrom: 4 });
    add('04-chooser-custom-selected', s + focus(2, VW - 60, BY + 200) + navBar(t.ink), ['Close', 'Change profile picture', 'Use automatic', 'Choose profile picture, face 1', 'Choose profile picture, face 2', 'Selected profile picture, face 3', 'Choose profile picture, face 4 (keyboard focus)'], [
      { h: 'State', items: ['Supersedes v04 d. Custom cover face 3 is selected: lapis sphere with 2 dp white halo on the corner. The 3 dp lapis tile outline is removed (v3: lapis never a thin outline).', 'Selected is announced: "Selected profile picture" (Chooser L88-L90).', '"Use automatic" shows only while a custom cover is set (Chooser L71).'] },
      { h: 'Focus', items: ['Keyboard/switch focus (face 4) is a 3 dp ink ring 3 dp outside the tile: never lapis, never the sphere, so focus and selection cannot be confused.'] },
    ]);
  }
  // 05 after reset to automatic
  {
    const p = page(T1, { count: '4.812 photos and 233 videos', cover: COVER_A });
    add('05-page-after-reset', p.svg + squareGrid(t, T1, p.id.bottom, 1) + focus(5, VW - 60, p.id.titleY + 180) + navBar(t.ink), PAGE_FOCUS, [
      { h: 'State', items: ['After "Use automatic" saves (host.choosePersonCover with null returns true, Route L482-L489) the chooser closes and the portrait returns to the automatic face, as in 01.', 'If the reset returns false the chooser stays open with face 3 still selected (same rule as 06).'] },
      TOK,
    ]);
  }
  // 06 save failed / grant changed: chooser stays
  {
    const c = chooserTop(t, T1);
    let s = c.svg;
    s += `${text(72, c.y + 72 + T1.nav.size * 0.35, 'Use automatic', { size: T1.nav.size, weight: 600, fill: t.text })}` + target(24, c.y, 444, 144, 'Use automatic') + focus(3, 440, c.y + 20);
    s += chooserGrid(t, c.y + 168, 8, { selected: 2, focusFrom: 4 });
    add('06-chooser-save-failed', s + focus(2, VW - 60, BY + 200) + navBar(t.ink), ['Close', 'Change profile picture', 'Use automatic', 'Choose profile picture, face 1', 'Choose profile picture, face 2 (tapped, not saved)', 'Selected profile picture, face 3', 'Choose profile picture, face 4'], [
      { h: 'State', items: ['User tapped face 2 but the save returned false. Actual behaviour: the chooser stays open, the selection stays on the stored cover (face 3) and the list keeps its scroll (Route L479; selectedUid comes from the store).', 'Today no message is shown. This panel adds none: a failure message would be new behaviour for Strategy.'] },
      { h: 'Permission or grant change', items: ['choosePersonCover returns false when the display epoch is no longer current (PeopleDiscoveryHost.kt L2363-L2379), so a mid-save grant change looks like this panel.', 'If the epoch or the person facts vanish, the chooser is removed (Route L469), and if the person is gone or discovery is off the page closes (Route L173-L174). Nothing new is added.'] },
    ]);
  }
  // 07 crop fallback stays clickable
  {
    const c = chooserTop(t, T1);
    const s = c.svg + chooserGrid(t, c.y, 8, { fallbackAt: [1, 2, 5], focusFrom: 3 }) + focus(2, VW - 60, BY + 200) + navBar(t.ink);
    add('07-chooser-crop-fallback', s, ['Close', 'Change profile picture', 'Choose profile picture, face 1', 'Choose profile picture, face 2 (no crop yet)', 'Choose profile picture, face 3 (no crop yet)', 'Choose profile picture, face 4'], [
      { h: 'State', items: ['Supersedes v04 f. While a crop decodes, or if it is unavailable, the tile shows the neutral person glyph on mist (PersonFaceImage fallback, Route L502-L515).', 'Strategy resolution kept: the tile stays focusable and clickable with the same label (Chooser L83-L92). No loading gate, no grant bypass: the host only lists current permission-gated faces (Chooser L42-L46).'] },
    ]);
  }
  // 08 page loading
  {
    const p = page(T1, { count: null });
    const ly = p.id.bottom + 120;
    const R = 22 * DP, track = `<path d="M${VW / 2 - R * 0.891} ${ly + R * 0.6 - R * 0.6 * 0.454} A ${R} ${R * 0.6} 0 0 1 ${VW / 2 + R * 0.891} ${ly + R * 0.6 - R * 0.6 * 0.454}" fill="none" stroke="${t.muted}" stroke-opacity="0.7" stroke-width="8" stroke-linecap="round"/>`;
    const s = p.svg + track + loadingArc(VW / 2, ly, t, 0.5) + focus(5, VW / 2 + 130, ly - 20) + navBar(t.ink);
    add('08-page-loading', s, ['Back to People', 'Search in this person', 'More options', 'Avery, heading; double-tap to Edit name', 'Loading photos (announced once)'], [
      { h: 'State', items: ['items == null (Screen L179-L186): header and portrait show, the count is not known yet so it is not shown.', 'The 28 dp spinner becomes the v3 held sphere on its arc. No number, no invented progress, no banner.', 'Distinct from 09: loading has no count line at all.'] },
    ]);
  }
  // 09 zero photos
  {
    const p = page(T1, { count: '0 photos' });
    let s = p.svg + focus(5, VW - 60, p.id.titleY + 180);
    const ey = p.id.bottom + 200;
    s += text(VW / 2, ey, 'No photos yet', { size: T1.section.size, weight: 600, fill: t.ink, anchor: 'middle' }) + focus(6, VW / 2 + 260, ey - 30);
    add('09-page-zero-photos', s + navBar(t.ink), ['Back to People', 'Search in this person', 'More options', 'Avery, heading; double-tap to Edit name', '0 photos', 'No photos yet'], [
      { h: 'State', items: ['Reachable result: when host.personPageFaces returns null the route resolves PersonPageMedia(emptyList(), emptyMap()) (Route L176-L186), so items is an empty list, not null.', 'Shown: portrait, name, plain count "0 photos" and the existing timeline empty title "No photos yet" (AtlasTimelineGallery L612-L618). No new copy or action.', 'Menu: Remove from this person is disabled (needs more than 1 item, Screen L151-L153).'] },
    ]);
  }
  // 10 page at 200% with a long name
  {
    const p = page(T2, { name: 'Alexandra van den Berg-\nOosterhuis', count: '4.812 photos and 233 videos' });
    add('10-page-200-long-name', p.svg + squareGrid(t, T2, p.id.bottom, 1) + focus(5, VW - 60, p.id.bottom - 80) + navBar(t.ink), ['Back to People', 'Search in this person', 'More options', 'Alexandra van den Berg-Oosterhuis, heading; double-tap to Edit name', 'Count', 'Photos'], [
      { h: 'State', items: ['200% font, long name. Proposal: the name wraps in full instead of the current 1-line ellipsis (Screen L326), because the header scrolls away with the grid (it is the grid header, Screen L163-L177).', 'Count wraps; icons and 48 dp targets do not scale; the photo grid keeps its dp size.', 'Title 1.3x, body 2x nonlinear: assumption, not measured.'] },
    ]);
  }
  // 11 chooser at 200%
  {
    const c = chooserTop(t, T2);
    let s = c.svg;
    const bh = 144;
    s += text(72, c.y + bh / 2 + T2.nav.size * 0.35, 'Use automatic', { size: T2.nav.size, weight: 600, fill: t.text }) + target(24, c.y, VW - 48, bh, 'Use automatic') + focus(3, VW - 60, c.y + 20);
    s += chooserGrid(t, c.y + bh + 24, 6, { selected: 0, focusFrom: 4, tiles: 4 });
    add('11-chooser-200', s + focus(2, VW - 60, BY + 200) + navBar(t.ink), ['Close', 'Change profile picture', 'Use automatic', 'Selected profile picture, face 1', 'Choose profile picture, face 2', 'Choose profile picture, face 3', 'Choose profile picture, face 4'], [
      { h: 'State', items: ['200% font. The chooser has no person name (title is "Change profile picture", Chooser L68), so the long name only affects 10.', 'Title wraps to three lines; "Use automatic" takes the full width. Face tiles keep their dp size; the grid scrolls.'] },
    ]);
  }
  // 12 remove selection
  {
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    s += icon('close', 84, BY + 72, t.ink) + target(12, BY, 144, 144, 'Cancel');
    s += text(180, BY + 72 + T1.section.size * 0.35, '2 selected', { size: T1.section.size, weight: 600, fill: t.ink });
    const id = identity(t, T1, { y: BY + 168, count: '4.812 photos and 233 videos', nameTarget: false });
    s += id.svg + squareGrid(t, T1, id.bottom, 1, { selected: [1, 3] });
    const barH = 64 * DP, barY = VH - NAV - barH;
    s += rect(0, barY, VW, VH - barY, t.mist) + text(VW / 2, barY + barH / 2 + T1.nav.size * 0.35, 'Remove from this person', { size: T1.nav.size, weight: 600, fill: t.text, anchor: 'middle' });
    s += target(48, barY + 24, VW - 96, 144, 'Remove from this person');
    s += focus(1, 150, BY + 18) + focus(2, 470, BY + 40) + focus(3, VW - 60, barY + 40);
    add('12-remove-selection', s + navBar(t.ink), ['Cancel (close selection)', '2 selected', 'Remove from this person', 'Photos (selected ones announced as selected)'], [
      { h: 'State', items: ['Compact removal selection from the menu: Cancel + "2 selected" replace the top row; the identity stays (portrait phones never use the compact header, Screen L142).', 'Selected photos: lapis sphere + 2 dp white halo, no number (unordered).', 'Remove from this person sits on a 64 dp mist bar above the nav inset with a 48 dp target. One tap removes; there is no confirm dialog today and none is added (Route L451-L466). Cancel or Back leaves unchanged.'] },
    ]);
  }

  // 13 menu over the page (supersedes v04 b): exact 56 dp rows, 4 dp apart
  {
    const p = page(T1, { count: '186 photos and 12 videos' });
    const items = ['Edit name', 'Change profile picture', 'Merge with…', 'Remove from this person', 'Hide this person'];
    const mx = 300, my = BY + 156, mw = VW - 12 - 300, rh = 56 * DP, pad = 24;
    let m = rect(mx, my, mw, items.length * (rh + 12) - 12 + pad * 2, t.mist, 22 * DP);
    items.forEach((it, i) => {
      const ry = my + pad + i * (rh + 12);
      m += text(mx + 60, ry + rh / 2 + T1.body.size * 0.35, it, { size: T1.body.size, fill: t.ink }) + target(mx + 12, ry, mw - 24, rh, it) + focus(i + 1, mx + mw - 48, ry + 30);
    });
    add('13-menu', p.svg.replace(/<g data-annot="focus">.*?<\/g>/g, '').replace(/<rect [^>]*data-annot="hit"[^>]*\/>/g, '') + squareGrid(t, T1, p.id.bottom, 1) + m + navBar(t.ink), items, [
      { h: 'State', items: ['Supersedes v04 b, now over the page with its portrait. Existing items in existing order (Screen L144-L157): Edit name (Add name when unnamed), Change profile picture (only a named person with current faces, Route L442-L443), Merge with…, Remove from this person (disabled at 1 item or less), Hide/Show this person.', 'Rows 56 dp with 4 dp between targets. Back or an outside tap closes; focus returns to More.'] },
    ]);
  }
  // 14 unnamed person + Same person? card (supersedes v04 c)
  {
    const p = page(T1, { name: 'Add name', count: '3 photos', cover: { seed: 15, v: 1 } });
    let s = p.svg + focus(5, VW - 60, p.id.titleY + 180);
    const cy = p.id.bottom, ch = 720;
    s += rect(48, cy, VW - 96, ch, t.mist, 22 * DP);
    s += text(96, cy + 96, 'Same person?', { size: T1.section.size, weight: 600, fill: t.ink }) + focus(6, VW - 96, cy + 70);
    s += text(96, cy + 160, '4 more faces', { size: T1.secondary.size, fill: t.muted });
    for (let i = 0; i < 4; i++) s += face(96 + i * 222, cy + 210, 204, 204, 8, 8 * DP, i);
    s += outlineButton(96, cy + ch - 192, 420, 'No', t, T1.nav) + target(96, cy + ch - 192, 420, 144, 'No');
    s += filledButton(VW - 96 - 420, cy + ch - 192, 420, 'Yes', t, T1.nav) + target(VW - 96 - 420, cy + ch - 192, 420, 144, 'Yes');
    s += focus(7, 500, cy + ch - 182) + focus(8, VW - 110, cy + ch - 182);
    const g = squareGrid(t, T1, cy + ch + 30, 4);
    add('14-no-name-same-person', s + g + navBar(t.ink), ['Back', 'Search', 'More', 'Add name, heading; double-tap to name', '3 photos', 'Same person? 4 more faces', 'No', 'Yes'], [
      { h: 'State', items: ['Supersedes v04 c, now with the portrait. Unnamed person: the title reads "Add name" and opens naming (Screen L143, L327-L329). The open "Same person?" question sits under the header (#580, Screen L176).', 'Change profile picture is offered only with a person key and current faces (Route L442-L443).', 'Zero photos is now drawn in 09; loading in 08.'] },
    ]);
  }
  // 15 one crop, automatic (supersedes v04 e)
  {
    const c = chooserTop(t, T1);
    add('15-chooser-one-automatic', c.svg + chooserGrid(t, c.y, 1, { focusFrom: 3 }) + focus(2, VW - 60, BY + 200) + navBar(t.ink), ['Close', 'Change profile picture', 'Choose profile picture, face 1'], [
      { h: 'State', items: ['Supersedes v04 e. One face crop, cover automatic: no "Use automatic" (Chooser L71-L77) and nothing selected.'] },
    ]);
  }
  // 16/17 name dialog (supersedes v04 g/h): solid field, exact targets
  const dialog = (T, name) => {
    const p = page(T1, { count: '186 photos and 12 videos' });
    let s = p.svg.replace(/<g data-annot="focus">.*?<\/g>/g, '').replace(/<rect [^>]*data-annot="hit"[^>]*\/>/g, '') + squareGrid(t, T1, p.id.bottom, 1) + rect(0, 0, VW, VH, t.scrim);
    const x = 72, w = VW - 144;
    const role = { ...T.section, size: Math.round(T.section.size * 1.2) };
    const titleP = para(x + 66, 0, 'Edit name', w - 132, role, t.ink);
    const fieldH = T === T2 ? 216 : 168, btnH = 144, stacked = T === T2;
    const h = 66 + titleP.h + 36 + fieldH + 48 + (stacked ? btnH * 2 + 24 : btnH) + 48;
    const y0 = VH - IME - 48 - h;
    s += rect(x, y0, w, h, t.mist, 22 * DP) + para(x + 66, y0 + 66, 'Edit name', w - 132, role, t.ink).svg;
    const fy = y0 + 66 + titleP.h + 36;
    s += rect(x + 66, fy, w - 132, fieldH, t.ground, 12);
    const shown = name.length > 22 && T === T2 ? '…' + name.slice(-12) : name;
    const tx = x + 100;
    s += text(tx, fy + fieldH / 2 + T.body.size * 0.35, shown, { size: T.body.size, fill: t.ink });
    const caretX = tx + shown.length * T.body.size * 0.53 + 8;
    s += rect(Math.round(caretX), fy + fieldH / 2 - T.body.size * 0.6, 2 * DP, Math.round(T.body.size * 1.2), t.fill);
    s += target(x + 66, fy, w - 132, fieldH, 'Name field');
    const byy = fy + fieldH + 48;
    if (stacked) {
      s += textButton(x + 66, byy, w - 132, 'Save', t, T.nav) + target(x + 66, byy, w - 132, btnH, 'Save');
      s += textButton(x + 66, byy + btnH + 24, w - 132, 'Cancel', t, T.nav) + target(x + 66, byy + btnH + 24, w - 132, btnH, 'Cancel');
      s += focus(1, x + 40, y0 + 40) + focus(2, x + w - 40, fy + 20) + focus(3, x + w - 40, byy + 20) + focus(4, x + w - 40, byy + btnH + 44);
    } else {
      s += textButton(x + w - 66 - 520 - 24, byy, 260, 'Cancel', t, T.nav) + target(x + w - 66 - 520 - 24, byy, 260, btnH, 'Cancel');
      s += textButton(x + w - 66 - 260, byy, 260, 'Save', t, T.nav) + target(x + w - 66 - 260, byy, 260, btnH, 'Save');
      s += focus(1, x + 40, y0 + 40) + focus(2, x + w - 40, fy + 20) + focus(3, x + w - 380, byy + 10) + focus(4, x + w - 40, byy + 10);
    }
    return s + ime(t);
  };
  add('16-name-dialog-ime', dialog(T1, 'Avery'), ['Edit name (dialog title)', 'Name, edit box, "Avery"', 'Cancel', 'Save'], [
    { h: 'State', items: ['Supersedes v04 g; copy and behaviour unchanged: single-line field, 80-character limit, Save disabled while blank, Done saves, Back or Cancel keeps the old name (Screen L398-L450).', 'Field is a solid ground field on the mist dialog; input focus shows as the lapis caret with the keyboard up, not a thin lapis outline (v3).'] },
    { h: 'Assumption', items: ['IME 280 dp drawn, not measured; the dialog must lift with imePadding.'] },
  ]);
  add('17-name-dialog-200-long', dialog(T2, 'Alexandra van den Berg-Oosterhuis'), ['Edit name', 'Name, edit box (full name read aloud)', 'Save', 'Cancel'], [
    { h: 'State', items: ['Supersedes v04 h. 200% font, long name: the single-line field scrolls to the caret; TalkBack reads the whole name. Buttons stack full width, Save first, above the assumed IME.'] },
  ]);
  return out;
}
export { T1, T2, SANS };
