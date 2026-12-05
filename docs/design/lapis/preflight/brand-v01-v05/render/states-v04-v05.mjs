// V04 person page and profile picture (#788) and V05 identity decisions (#789).
// Parity sources: PersonPageScreen.kt, PersonFaceCoverChooser.kt,
// SamePersonQueueScreen.kt, featurepeopleui/UnknownFacesReviewScreen.kt and
// featurepeople/splitpreview/SplitPreviewScreen.kt on main.
import {
  DP, VW, VH, STATUS, NAV, IME, type, rect, text, para, photo, face, icon, hit, focus, reach,
  statusBar, navBar, ime, filledButton, outlineButton, textButton, selectSphere, ANNOT,
} from './lib.mjs';
import { appHeader } from './states-v03.mjs';

const T1 = type(1);
const T2 = type(2);

function justified(x, y, w, maxY, seed, rowH = 330) {
  const ratios = [0.75, 1.5, 1, 0.66, 1.33, 1.78, 0.8];
  let s = '', yy = y, i = 0;
  while (yy + rowH <= maxY + rowH * 0.6) {
    const rr = [ratios[(seed + i) % 7], ratios[(seed + i + 1) % 7], ratios[(seed + i + 2) % 7]];
    const sum = rr.reduce((a, b) => a + b, 0);
    const h = Math.round((w - 4 * DP) / sum);
    let xx = x;
    rr.forEach((r, k) => { const ww = k === 2 ? x + w - xx : Math.round(h * r); s += photo(xx, yy, ww, h, seed + i + k, 0); xx += ww + 2 * DP; });
    yy += h + 2 * DP; i += 3;
  }
  return s;
}

const TOKENS_V04 = {
  h: 'Token mapping (assumed 3 px/dp)',
  items: ['Title 38/44 sp = 114/132 px Funnel Display 700, brand-text.', 'Grid gap 2 dp = 6 px, justified real shapes.', 'Selection: brand-fill 22 dp (66 px) sphere with 2 dp (6 px) white halo; no ordered number (single choice).', 'Dialog and menu: mist, 22 dp (66 px) corners. Targets 48 dp (144 px) minimum.'],
};

export function v04(theme, t) {
  const panels = [];
  const add = (state, body, focusList, notes) => panels.push({ child: 'v04', state, theme, body, focusList, notes });
  const page = (title, count, seed = 2, opts = {}) => {
    const h = appHeader(t, opts.T || T1, { title, actions: ['search', 'more'], focusFrom: opts.focus ? 1 : null });
    let s = h.svg;
    const c = para(48, h.bottom + 8, count, VW - 96, (opts.T || T1).secondary, t.muted);
    s += c.svg;
    if (opts.focus) s += focus(5, VW - 60, h.bottom + 40);
    return { svg: s, y: h.bottom + 8 + c.h + 30 };
  };

  // a: person page, thousands of photos
  {
    const p = page('Avery', '4.812 photos and 233 videos', 2, { focus: true });
    add('a-person-page', p.svg + justified(0, p.y, VW, VH - NAV, 1) + focus(6, 60, p.y + 40) + navBar(t.ink) + reach(1400), [
      'Back to People', 'Avery, heading; double-tap to Edit name (existing clickable title)', 'Search in this person', 'More options', '4.812 photos and 233 videos', 'Photos, row by row',
    ], [
      { h: 'State', items: ['Separate person page (not combined with the chooser or dialog). 4.812 photos in a lazy, justified real-shape grid; it scrolls without a new jump control.', 'Copy: count line "4.812 photos and 233 videos"; the earlier "186 photos · latest 16 November" middle-dot line and the "Current cover is marked with the held sphere" instruction are removed.', 'Parity: Back, search action, menu, clickable name (PersonPageScreen.kt ~L137-L186, L329).'] },
      TOKENS_V04,
    ]);
  }
  // b: menu
  {
    const p = page('Avery', '186 photos and 12 videos');
    const items = ['Edit name', 'Change profile picture', 'Merge with…', 'Remove from this person', 'Hide this person'];
    const mx = 300, my = STATUS + 170, mw = 744;
    let m = rect(mx, my, mw, items.length * 156 + 48, t.mist, 22 * DP);
    items.forEach((it, i) => { m += text(mx + 60, my + 24 + i * 156 + 96, it, { size: T1.body.size, fill: t.ink }) + hit(mx, my + 24 + i * 156, mw, 156) + focus(i + 1, mx + mw - 36, my + 50 + i * 156); });
    add('b-menu', p.svg + justified(0, p.y, VW, VH - NAV, 1) + m + navBar(t.ink), items, [
      { h: 'State', items: ['Existing menu routes, unchanged and in the existing order: Edit name (Add name when unnamed), Change profile picture, Merge with…, Remove from this person (turns the grid into a selection with Cancel and "N selected"), Hide this person (Show this person when hidden).', 'Back or an outside tap closes; focus returns to More.'] },
    ]);
  }
  // c: no name + same person card
  {
    const p = page('Add name', '3 photos', 4, { focus: true });
    let s = p.svg;
    const cy = p.y + 10, ch = 720;
    s += rect(48, cy, VW - 96, ch, t.mist, 22 * DP);
    s += text(96, cy + 96, 'Same person?', { size: T1.section.size, weight: 600, fill: t.ink }) + focus(6, VW - 96, cy + 70);
    s += text(96, cy + 160, '4 more faces', { size: T1.secondary.size, fill: t.muted });
    for (let i = 0; i < 4; i++) s += face(96 + i * 222, cy + 210, 204, 204, 15, 8 * DP, i);
    s += outlineButton(96, cy + ch - 200, 420, 'No', t, T1.nav) + hit(96, cy + ch - 200, 420, 144);
    s += filledButton(VW - 96 - 420, cy + ch - 200, 420, 'Yes', t, T1.nav) + hit(VW - 96 - 420, cy + ch - 200, 420, 144);
    s += focus(7, 500, cy + ch - 190) + focus(8, VW - 110, cy + ch - 190);
    s += justified(0, cy + ch + 40, VW, VH - NAV, 4) + navBar(t.ink);
    add('c-no-name-same-person', s, ['Back', 'Add name, heading; double-tap to name', 'Search', 'More', '3 photos', 'Same person? 4 more faces', 'No', 'Yes'], [
      { h: 'State', items: ['Unnamed person with 3 photos: title reads "Add name" and opens naming (existing). The open "Same person?" question for this person sits under the header with No / Yes (#580).', 'Card shows the other group as synthetic face crops, not landscapes.', 'Not drawn: a person with zero photos. Whether that can be opened is not shown in current code; Strategy to confirm if it needs a state.'] },
    ]);
  }
  // chooser
  const chooser = (n, selected, automatic, loading = false) => {
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    const by = STATUS + 24;
    s += icon('back', 84, by + 72, t.ink) + hit(12, by, 144, 144) + focus(1, 150, by + 18);
    const tp = para(48, by + 168, 'Change profile picture', VW - 96, T1.title, t.text);
    s += tp.svg + focus(2, VW - 60, by + 200);
    let y = by + 168 + tp.h + 20;
    if (automatic) { s += textButton(24, y, 420, 'Use automatic', t, T1.nav, 144, 'start') + hit(24, y, 420, 144) + focus(3, 460, y + 20); y += 160; }
    const cw = (VW - 96 - 2 * DP * 4) / 2;
    for (let i = 0; i < n; i++) {
      const cx = 48 + (i % 2) * (cw + 24), cyy = y + Math.floor(i / 2) * (cw + 24);
      if (cyy > VH - NAV) break;
      if (loading) s += rect(cx, cyy, cw, cw, t.mist, 8 * DP);
      else s += face(cx, cyy, cw, cw, 23, 8 * DP, i);
      if (i === selected) s += `<rect x="${cx}" y="${cyy}" width="${cw}" height="${cw}" rx="${8 * DP}" fill="none" stroke="${t.fill}" stroke-width="${3 * DP}"/>` + selectSphere(cx + cw - 56, cyy + 56, t);
      if (i < 2) s += hit(cx, cyy, cw, cw) + focus((automatic ? 4 : 3) + i, cx + 40, cyy + 40);
    }
    return s + navBar(t.ink);
  };
  add('d-chooser-many', chooser(8, 1, true), ['Close (back arrow)', 'Change profile picture', 'Use automatic (only while a custom picture is chosen)', 'Choose profile picture, face 1', 'Selected profile picture, face 2'], [
    { h: 'State', items: ['Full-screen face-crop chooser opened from the menu. Host supplies only current permission-gated face crops (photos and video frames). Adaptive 112 dp grid gives two columns on this width; it scrolls for many faces.', 'Tapping a crop chooses it at once via the existing onChoose; no extra confirmation step is added. Close or Back leaves without change.', 'Selected: existing 3 dp brand border plus check, drawn with the v3 selection sphere (brand fill, 2 dp white halo).'] },
    { h: 'Reference decision (V04)', items: ['Immich lets a person page change its feature photo from the person detail view (docs: immich.app/docs/features/facial-recognition). Google Photos manages face groups from the group page menu (support.google.com/photos/answer/6128838). ATLAS keeps its existing full-screen face-crop chooser from the menu; no Samsung layout is claimed.'] },
  ]);
  add('e-chooser-one-automatic', chooser(1, -1, false), ['Close', 'Change profile picture', 'Choose profile picture, face 1'], [
    { h: 'State', items: ['Only one face crop available and the picture is automatic: no "Use automatic" button (it appears only when a custom picture is set and the host allows reset). Nothing is selected yet.'] },
  ]);
  add('f-chooser-loading', chooser(6, -1, false, true), ['Close', 'Change profile picture', 'Face crops (announced once loaded)'], [
    { h: 'State', items: ['Crops still decoding: mist placeholder tiles at final size so nothing jumps. No spinner; tiles fill in as crops arrive.', 'Unavailable crop: the tile stays mist and is not focusable (no broken image shown).'] },
  ]);
  // name dialog
  const dialog = (T, name, title) => {
    const p = page('Avery', '186 photos and 12 videos');
    let s = p.svg + justified(0, p.y, VW, VH, 1) + rect(0, 0, VW, VH, t.scrim);
    const x = 72, w = VW - 144;
    const titleP = para(x + 66, 0, title, w - 132, { ...T.section, size: Math.round(T.section.size * 1.2) }, t.ink);
    const fieldH = T === T2 ? 216 : 168;
    const btnH = 144;
    const stacked = T === T2;
    const h = 66 + titleP.h + 36 + fieldH + 48 + (stacked ? btnH * 2 + 24 : btnH) + 48;
    const y0 = VH - IME - 48 - h;
    s += rect(x, y0, w, h, t.mist, 22 * DP);
    s += para(x + 66, y0 + 66, title, w - 132, { ...T.section, size: Math.round(T.section.size * 1.2) }, t.ink).svg;
    const fy = y0 + 66 + titleP.h + 36;
    s += rect(x + 66, fy, w - 132, fieldH, t.ground, 12) + `<rect x="${x + 66}" y="${fy}" width="${w - 132}" height="${fieldH}" rx="12" fill="none" stroke="${t.fill}" stroke-width="6"/>`;
    const shown = name.length > 22 && T === T2 ? '…' + name.slice(-12) : name;
    s += text(x + 100, fy + fieldH / 2 + T.body.size * 0.35, shown, { size: T.body.size, fill: t.ink });
    s += hit(x + 66, fy, w - 132, fieldH);
    const byy = fy + fieldH + 48;
    if (stacked) {
      s += textButton(x + 66, byy, w - 132, 'Save', t, T.nav) + hit(x + 66, byy, w - 132, btnH);
      s += textButton(x + 66, byy + btnH + 24, w - 132, 'Cancel', t, T.nav) + hit(x + 66, byy + btnH + 24, w - 132, btnH);
      s += focus(1, x + 40, y0 + 40) + focus(2, x + w - 40, fy + 20) + focus(3, x + w - 40, byy + 20) + focus(4, x + w - 40, byy + btnH + 44);
    } else {
      s += textButton(x + w - 66 - 260 - 24 - 260, byy, 260, 'Cancel', t, T.nav) + hit(x + w - 66 - 260 - 24 - 260, byy, 260, btnH);
      s += textButton(x + w - 66 - 260, byy, 260, 'Save', t, T.nav) + hit(x + w - 66 - 260, byy, 260, btnH);
      s += focus(1, x + 40, y0 + 40) + focus(2, x + w - 40, fy + 20) + focus(3, x + w - 380, byy + 10) + focus(4, x + w - 40, byy + 10);
    }
    return s + ime(t);
  };
  add('g-name-dialog-ime', dialog(T1, 'Avery', 'Edit name'), ['Edit name (dialog title)', 'Name, edit box, "Avery"', 'Cancel', 'Save'], [
    { h: 'State', items: ['Edit name dialog (Add name when unnamed) with the keyboard up. Field, Cancel and Save sit above the assumed IME. Field is 56 dp tall; buttons have 48 dp hit rows.', 'Existing behaviour kept: single-line field, 80-character limit, Save disabled while blank, Done on the keyboard saves, Back or Cancel keeps the old name.'] },
    { h: 'Assumption', items: ['IME 280 dp drawn, not measured. Real IME can be taller; the dialog must lift with imePadding.'] },
  ]);
  add('h-name-dialog-200-long', dialog(T2, 'Alexandra van den Berg-Oosterhuis', 'Edit name'), ['Edit name', 'Name, edit box (full name read aloud)', 'Save', 'Cancel'], [
    { h: 'State', items: ['200% font with a long name. The single-line field scrolls horizontally to the caret (end of the name visible); TalkBack reads the whole name.', 'Buttons stack at full width when they no longer fit side by side, Save first, both above the assumed IME and nav.', 'Title scales 1.5x, body 2x (nonlinear assumption, not measured).'] },
  ]);
  return panels;
}

// ---------------- V05 ----------------
function faceRow(x, y, n, size, seedBase, sameLook = true) {
  let s = '';
  for (let i = 0; i < n; i++) s += face(x + i * (size + 18), y, size, size, sameLook ? seedBase : seedBase + i * 8, 8 * DP, i);
  return s;
}

export function v05(theme, t) {
  const panels = [];
  const add = (state, body, focusList, notes, extra = {}) => panels.push({ child: 'v05', state, theme, body, focusList, notes, ...extra });

  const queue = ({ mark = false, empty = false } = {}) => {
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    const by = STATUS + 24;
    s += icon('close', 84, by + 72, t.ink) + hit(12, by, 144, 144) + focus(1, 150, by + 18);
    s += text(180, by + 92, 'Same person?', { size: 66, weight: 700, family: T1.title.family, fill: t.text, ls: -0.03 }) + focus(2, 640, by + 40);
    if (mark) s += textButton(VW - 12 - 240, by, 240, 'Undo', t, T1.nav) + hit(VW - 12 - 240, by, 240, 144) + focus(3, VW - 40, by + 18);
    s += text(180, by + 160, '12 open', { size: T1.secondary.size, fill: t.muted });
    if (empty) {
      s += text(VW / 2, 1100, 'No unskipped questions.', { size: T1.body.size, fill: t.ink, anchor: 'middle' }) + focus(3, VW / 2 + 320, 1080);
      s += textButton(VW / 2 - 220, 1160, 440, 'Show skipped', t, T1.nav) + hit(VW / 2 - 220, 1160, 440, 144) + focus(4, VW / 2 + 240, 1170);
      return s + navBar(t.ink);
    }
    let y = by + 260;
    const side = (title, count, seed, sel, fn) => {
      let q = text(48, y + 54, title, { size: T1.section.size, weight: 600, fill: t.ink }) + text(48, y + 114, count, { size: T1.secondary.size, fill: t.muted });
      q += faceRow(48, y + 150, 4, 228, seed);
      const lab = sel ? 'Not one person (selected)' : 'Not one person';
      if (sel) q += rect(36, y + 400, 640, 144, t.mist, 72);
      q += textButton(36, y + 400, 640, lab, t, T1.nav, 144, 'start') + hit(36, y + 400, 640, 144);
      q += focus(fn, 690, y + 420);
      y += 560;
      return q;
    };
    s += side('Avery', '186 faces', 1, mark, mark ? 5 : 4);
    s += text(48, y + 40, 'and', { size: T1.body.size, fill: t.muted }); y += 80;
    s += side('Unnamed group', '9 faces', 8, false, mark ? 6 : 5);
    if (mark) { s += textButton(36, y - 20, 560, 'Mark this group', t, T1.nav, 144, 'start') + hit(36, y - 20, 560, 144) + focus(7, 610, y); }
    const bY = VH - NAV - 48 - 144;
    const bw = (VW - 96 - 48) / 3;
    s += outlineButton(48, bY, bw, 'No', t, T1.nav) + hit(48, bY, bw, 144);
    s += textButton(48 + bw + 24, bY, bw, 'Skip', t, T1.nav) + hit(48 + bw + 24, bY, bw, 144);
    s += filledButton(48 + 2 * (bw + 24), bY, bw, 'Yes', t, T1.nav) + hit(48 + 2 * (bw + 24), bY, bw, 144);
    const n0 = mark ? 8 : 6;
    s += focus(n0, 48 + bw - 20, bY + 10) + focus(n0 + 1, 48 + 2 * bw + 4, bY + 10) + focus(n0 + 2, VW - 70, bY + 10);
    return s + navBar(t.ink) + reach(1500);
  };
  add('a-same-person-queue', queue(), ['Close', 'Same person? (heading), 12 open', 'Avery, 186 faces (sample crops)', 'Not one person (Avery)', 'Unnamed group, 9 faces / Not one person', 'No', 'Skip', 'Yes'], [
    { h: 'State', items: ['Same-person queue (SamePersonQueueScreen.kt): named side and unnamed group as distinguishable synthetic face crops, each with "Not one person"; No, Skip and Yes in the bottom thumb zone, each a 48 dp target (the earlier 140 px buttons are now 144 px).', 'Copy without middle dots or developer words; "Same person? · explicit decision" is gone.'] },
    { h: 'Reference decision (V05)', items: ['Google Photos face groups: confirm/merge suggested groups and remove wrong results (support.google.com/photos/answer/6128838). Apple People & Pets: review and merge suggested people (support.apple.com, iPhone guide). Material search bar for Find a person (developer.android.com search-bar). ATLAS keeps its existing evidence-backed suggestions; no scores or ranking are invented.'] },
  ]);
  add('b-mixed-mark-undo', queue({ mark: true }), ['Close', 'Same person?', 'Undo', 'Avery', 'Not one person (selected)', 'Not one person (other group)', 'Mark this group', 'No', 'Skip', 'Yes'], [
    { h: 'State', items: ['User marked the named side "Not one person (selected)"; the existing "Mark this group" action appears ("Mark both groups" when both are marked). Undo shows in the header while the mixed mark can be undone (canUndoMixed).', 'Selected state is text plus mist fill, never colour only.'] },
  ]);
  add('c-queue-empty', queue({ empty: true }), ['Close', 'Same person?', 'No unskipped questions.', 'Show skipped'], [
    { h: 'State', items: ['Queue exhausted but some were skipped: existing "No unskipped questions." with "Show skipped". With none skipped: "No open questions." and no button.'] },
  ]);

  // unknown faces
  const unknownTop = (T = T1, compact = false) => {
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    const by = STATUS + 24;
    s += textButton(12, by, 440, 'Back to People', t, T.nav, 144, 'start') + hit(12, by, 440, 144);
    let y = by + 150;
    if (!compact) {
      const h = para(48, y, 'Unknown faces', VW - 96, T.title, t.text); s += h.svg; y += h.h + 6;
      const n = para(48, y, 'Detection finds faces in your photos; it doesn’t recognize or name people. Groups are suggestions, never named people.', VW - 96, T.secondary, t.muted); s += n.svg; y += n.h + 24;
    }
    return { s, y };
  };
  const groupCard = (y, T = T1, n = 4, size = 216) => {
    let s = faceRow(48, y, n, size, 30);
    s += textButton(36, y + size + 12, 400, 'See all faces', t, T.nav, 144, 'start') + hit(36, y + size + 12, 400, 144);
    return { s, y: y + size + 170 };
  };
  const field = (y, value, T = T1, label = 'Name this person') => {
    let s = text(48, y + 40, label, { size: T.secondary.size, fill: t.muted });
    const fh = T === T2 ? 216 : 168;
    s += rect(48, y + 60, VW - 96, fh, t.ground, 12) + `<rect x="48" y="${y + 60}" width="${VW - 96}" height="${fh}" rx="12" fill="none" stroke="${t.fill}" stroke-width="6"/>`;
    s += text(84, y + 60 + fh / 2 + T.body.size * 0.35, value, { size: T.body.size, fill: value ? t.ink : t.muted }) + hit(48, y + 60, VW - 96, fh);
    return { s, y: y + 60 + fh + 24 };
  };
  {
    const u = unknownTop();
    let s = u.s, y = u.y;
    const g = groupCard(y); s += g.s; y = g.y;
    s += text(48, y + 50, 'Who is this?', { size: T1.section.size, weight: 600, fill: t.ink }); y += 80;
    const f = field(y, ''); s += f.s; y = f.y;
    s += text(48, y + 50, 'Looks like someone you know?', { size: T1.secondary.size, weight: 600, fill: t.ink }); y += 80;
    for (const [nm, sd] of [['Avery', 30], ['Noor', 9]]) {
      s += face(48, y, 144, 144, sd, 8 * DP) + text(220, y + 90, nm, { size: T1.body.size, fill: t.ink });
      s += textButton(520, y, 180, 'Add', t, T1.nav) + hit(520, y, 180, 144) + textButton(720, y, 312, `Not ${nm}`, t, T1.nav) + hit(720, y, 312, 144);
      y += 168;
    }
    s += textButton(36, y, 440, 'Find a person', t, T1.nav, 144, 'start') + hit(36, y, 440, 144);
    s += textButton(36, y + 150, 640, 'Some faces are different', t, T1.nav, 144, 'start') + hit(36, y + 150, 640, 144);
    s += focus(1, 460, STATUS + 40) + focus(2, VW - 60, u.y - 200) + focus(3, VW - 60, u.y + 40) + focus(4, 460, g.y - 130) + focus(5, VW - 60, g.y + 40) + focus(6, VW - 60, g.y + 140);
    add('d-unknown-face-suggestions', s + navBar(t.ink), ['Back to People', 'Unknown faces', 'Safety note', 'Group face crops, See all faces', 'Who is this?', 'Name this person (edit box)', 'Suggestion: Avery, Add, Not Avery', 'Find a person', 'Some faces are different'], [
      { h: 'State', items: ['Unknown-face group with evidence-backed suggestions (existing "Looks like someone you know?" rows with Add and Not <name>). Each suggestion shows that person’s synthetic face crop; no score or rank is shown or invented.', 'The face group stays visible above the naming field. Nothing is assigned until Add or Create person.', 'Parity: UnknownFacesReviewScreen.kt ~L406-L590.'] },
    ]);
  }
  // e: find a person, 68+ results
  {
    const u = unknownTop(T1, true);
    let s = u.s, y = u.y;
    s += faceRow(48, y, 4, 150, 30); y += 190;
    s += textButton(36, y, 520, 'Hide person search', t, T1.nav, 144, 'start') + hit(36, y, 520, 144); y += 160;
    const f = field(y, 'a', T1, 'Search people'); s += f.s; y = f.y;
    const names = ['Aafke', 'Abdel', 'Ada', 'Aisha', 'Alexandra', 'Amir', 'Anouk', 'Arjen'];
    names.forEach((nm, i) => {
      if (y > VH - NAV - 380) return;
      s += face(48, y, 132, 132, i * 5 + 2, 8 * DP) + text(220, y + 84, nm, { size: T1.body.size, fill: t.ink });
      s += i === 1 ? `<circle cx="${VW - 108}" cy="${y + 66}" r="30" fill="none" stroke="${t.fill}" stroke-width="6"/><circle cx="${VW - 108}" cy="${y + 66}" r="16" fill="${t.fill}"/>` : `<circle cx="${VW - 108}" cy="${y + 66}" r="30" fill="none" stroke="${t.muted}" stroke-width="6"/>`;
      s += hit(24, y - 6, VW - 48, 144);
      y += 150;
    });
    const bY = VH - NAV - 48 - 144;
    s += rect(0, bY - 40, VW, VH - bY + 40, t.ground) + filledButton(48, bY, VW - 96, 'Add to selected person', t, T1.nav) + hit(48, bY, VW - 96, 144);
    s += focus(1, 460, STATUS + 40) + focus(2, 760, u.y + 230) + focus(3, VW - 60, u.y + 420) + focus(4, VW - 60, u.y + 560) + focus(5, VW - 70, bY + 10);
    add('e-find-person-68', s + navBar(t.ink), ['Back to People', 'Hide person search', 'Search people, "a"', 'Results: Aafke, Abdel (selected), ... 68 people', 'Add to selected person'], [
      { h: 'State', items: ['Find a person opened with 68 named people; typing "a" filters. Results show each person’s synthetic face crop and a radio; list scrolls under a pinned "Add to selected person" (existing).', 'Alphabetical filter only: no ranking claim. The unknown face stays visible as small crops at the top.'] },
    ]);
  }
  // f: no match, create
  const nameFlow = (value, dup) => {
    const u = unknownTop();
    let s = u.s, y = u.y;
    const g = groupCard(y); s += g.s; y = g.y;
    s += text(48, y + 50, 'Who is this?', { size: T1.section.size, weight: 600, fill: t.ink }); y += 80;
    const f = field(y, value); s += f.s; y = f.y;
    if (dup) {
      const p = para(48, y, `There’s already a person called ${value}.`, VW - 96, T1.secondary, t.ink); s += p.svg; y += p.h + 12;
      s += filledButton(48, y, VW - 96, 'Add', t, T1.nav) + hit(48, y, VW - 96, 144); y += 168;
      s += outlineButton(48, y, VW - 96, `Create another ${value}`, t, T1.nav) + hit(48, y, VW - 96, 144);
    } else {
      s += filledButton(48, y, VW - 96, 'Create person', t, T1.nav) + hit(48, y, VW - 96, 144);
    }
    return s + navBar(t.ink);
  };
  add('f-no-match-create', nameFlow('Sam', false), ['Back to People', 'Unknown faces', 'Safety note', 'Group crops', 'Who is this?', 'Name this person, "Sam"', 'Create person'], [
    { h: 'State', items: ['Typed name matches nobody: suggestions disappear and the existing "Create person" button appears. Too long shows "Use a shorter name." under the field (existing).'] },
  ]);
  add('g-duplicate-name', nameFlow('Avery', true), ['Back to People', 'Unknown faces', 'Safety note', 'Group crops', 'Who is this?', 'Name this person, "Avery"', 'There’s already a person called Avery.', 'Add', 'Create another Avery'], [
    { h: 'State', items: ['Typed name equals an existing person: existing notice, Add (to that person) and "Create another Avery". No silent merge.'] },
  ]);
  // h: keyboard 200%
  {
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    let y = STATUS + 24;
    s += faceRow(48, y, 3, 200, 30); y += 230;
    const q = para(48, y, 'Who is this?', VW - 96, T2.section, t.ink); s += q.svg; y += q.h;
    const fh = 216;
    s += rect(48, y + 12, VW - 96, fh, t.ground, 12) + `<rect x="48" y="${y + 12}" width="${VW - 96}" height="${fh}" rx="12" fill="none" stroke="${t.fill}" stroke-width="6"/>` + text(84, y + 12 + fh / 2 + 32, 'Sam', { size: T2.body.size, fill: t.ink }) + hit(48, y + 12, VW - 96, fh);
    y += fh + 40;
    s += filledButton(48, y, VW - 96, 'Create person', t, T2.nav, 192) + hit(48, y, VW - 96, 192);
    s += focus(1, VW - 60, STATUS + 40) + focus(2, VW - 60, y - fh - 120) + focus(3, VW - 60, y - fh) + focus(4, VW - 60, y + 20);
    s += ime(t);
    add('h-keyboard-200', s, ['Face crops (context)', 'Who is this?', 'Name this person, "Sam"', 'Create person'], [
      { h: 'State', items: ['200% font, keyboard up. The page scrolls so the face crops, question, field and action share one viewport above the assumed IME; the explanation and Back scroll off the top and return on scroll.', 'Button grows to 64 dp for 2x text; field 72 dp.'] },
      { h: 'Assumption', items: ['IME 280 dp and nonlinear text scaling are drawing assumptions, not measurements.'] },
    ]);
  }
  // i/i2: split preview, drawn as the existing scrolling list in two viewports
  {
    const faceRowItem = (y, sd, v, label, sel, fnum) => {
      let q = face(72, y + 12, 144, 144, sd, 8 * DP, v) + text(252, y + 98, label, { size: T1.body.size, weight: sel ? 600 : 400, fill: t.ink });
      if (sel) q += selectSphere(200, y + 30, t);
      return q + hit(48, y, VW - 96, 168) + focus(fnum, VW - 76, y + 30);
    };
    const card = (y, h) => rect(24, y, VW - 48, h, t.mist, 22 * DP);
    // top viewport
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    let y = STATUS + 60;
    const h = para(48, y, 'Split this group', VW - 96, T1.title, t.text); s += h.svg; y += h.h;
    const yCount = y; s += text(48, y + 46, '2 suggested people, 9 faces', { size: T1.secondary.size, fill: t.muted }); y += 66;
    const yNote = y;
    const n = para(48, y, 'Suggestions only. Review every face before confirming.', VW - 96, T1.secondary, t.muted); s += n.svg; y += n.h + 30;
    const g1 = ['Face 1', 'Face 2', 'Face 3', 'Selected face 4'];
    s += card(y, 150 + g1.length * 180 + 170);
    s += text(72, y + 70, 'Group 1', { size: T1.section.size, weight: 600, fill: t.ink }) + text(72, y + 124, '4 faces', { size: T1.secondary.size, fill: t.muted });
    let fy = y + 150;
    g1.forEach((lab, i) => { s += faceRowItem(fy, i === 3 ? 8 : 1, i, lab, i === 3, 5 + i); fy += 180; });
    s += outlineButton(72, fy + 10, 600, 'Move selected face here', t, T1.nav) + hit(72, fy + 10, 600, 144);
    s += focus(1, VW - 60, STATUS + 100) + focus(2, VW - 60, yCount + 20) + focus(3, VW - 60, yNote + 30) + focus(4, VW - 70, y + 60) + focus(9, 700, fy + 20);
    add('i-split-preview-top', s + navBar(t.ink), ['Split this group', '2 suggested people, 9 faces', 'Suggestions only. Review every face before confirming.', 'Group 1, 4 faces', 'Select face 1 in Group 1', 'Select face 2 in Group 1', 'Select face 3 in Group 1', 'Selected face 4 (Select face 4 in Group 1)', 'Move selected face here (Group 1)'], [
      { h: 'State', items: ['Split preview, top of the existing scrolling list (SplitPreviewScreen.kt ~L84-L135). Count line and each group card keep their counts. Faces are one row each (crop + "Face N"), every row its own focus stop and 48 dp+ target. Face 4 is selected (v3 sphere with 2 dp halo plus "Selected face 4" text).', 'Copy: "2 suggested people · 9 faces" becomes "2 suggested people, 9 faces" (no middle dot).', 'Continues in panel i2 (scrolled).'] },
    ]);
    // scrolled viewport
    let s2 = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    y = STATUS + 40;
    const g2 = ['Face 1', 'Face 2', 'Face 3'];
    s2 += card(y, 150 + g2.length * 180 + 170);
    s2 += text(72, y + 70, 'Group 2', { size: T1.section.size, weight: 600, fill: t.ink }) + text(72, y + 124, '3 faces', { size: T1.secondary.size, fill: t.muted });
    fy = y + 150;
    g2.forEach((lab, i) => { s2 += faceRowItem(fy, 8, i + 1, lab, false, 11 + i); fy += 180; });
    s2 += outlineButton(72, fy + 10, 600, 'Move selected face here', t, T1.nav) + hit(72, fy + 10, 600, 144);
    const f2 = fy + 10;
    y = fy + 200;
    const u = ['Unsure face 1', 'Unsure face 2'];
    s2 += card(y, 150 + u.length * 180 + 170);
    s2 += text(72, y + 70, 'Unsure, 2 faces', { size: T1.section.size, weight: 600, fill: t.ink }) + text(72, y + 124, 'Not assigned to a suggested person', { size: T1.secondary.size, fill: t.muted });
    fy = y + 150;
    u.forEach((lab, i) => { s2 += faceRowItem(fy, i ? 20 : 13, 0, lab, false, 16 + i); fy += 180; });
    s2 += outlineButton(72, fy + 10, 720, 'Move selected face to Unsure', t, T1.nav) + hit(72, fy + 10, 720, 144);
    const fu = fy + 10;
    const bY = fy + 210, bw = (VW - 96 - 48) / 3;
    s2 += outlineButton(48, bY, bw, 'Cancel', t, T1.nav) + hit(48, bY, bw, 144) + outlineButton(48 + bw + 24, bY, bw, 'Adjust', t, T1.nav) + hit(48 + bw + 24, bY, bw, 144) + filledButton(48 + 2 * (bw + 24), bY, bw, 'Accept', t, T1.nav) + hit(48 + 2 * (bw + 24), bY, bw, 144);
    s2 += focus(10, VW - 70, STATUS + 60) + focus(14, 700, f2 + 10) + focus(15, VW - 70, y + 50) + focus(18, 820, fu + 10) + focus(19, 48 + bw - 10, bY + 10) + focus(20, 48 + 2 * bw + 14, bY + 10) + focus(21, VW - 60, bY + 10);
    add('i2-split-preview-scrolled', s2 + navBar(t.ink), ['Group 2, 3 faces', 'Select face 1 in Group 2', 'Select face 2 in Group 2', 'Select face 3 in Group 2', 'Move selected face here (Group 2)', 'Unsure, 2 faces', 'Select unsure face 1', 'Select unsure face 2', 'Move selected face to Unsure', 'Cancel', 'Adjust', 'Accept'], [
      { h: 'State', items: ['Same split preview scrolled down: Group 2 with its count and move button, the Unsure card with both faces and the existing "Move selected face to Unsure" (onMoveFace(handle, null)), shown because a face is selected and Unsure is not empty.', 'Cancel / Adjust / Accept are the last list item, as in code (not pinned); they are reached by scrolling. Pinning them would be a layout change for Strategy, not drawn here.', 'Copy: "Unsure · 2 faces" becomes "Unsure, 2 faces".'] },
      { h: 'Focus numbering', items: ['Numbers continue from panel i (1-9). Every face row has its own stop: 5-8 in i, 11-13 and 16-17 here.'] },
    ], { focusStart: 10 });
  }
  // j: no clear split
  {
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink);
    let y = STATUS + 60;
    const h = para(48, y, 'Split this group', VW - 96, T1.title, t.text); s += h.svg; y += h.h;
    s += text(48, y + 50, 'No clear split', { size: T1.section.size, weight: 600, fill: t.ink }); y += 90;
    const n = para(48, y, 'These faces may belong together. You can split them manually.', VW - 96, T1.body, t.ink); s += n.svg; y += n.h + 24;
    for (let i = 0; i < 8; i++) s += face(48 + (i % 4) * 234, y + Math.floor(i / 4) * 236, 216, 216, 1, 8 * DP, i);
    y += 500;
    s += outlineButton(48, y, 520, 'Split manually', t, T1.nav) + hit(48, y, 520, 144);
    const bY = VH - NAV - 48 - 144;
    s += textButton(48, bY, 300, 'Cancel', t, T1.nav) + hit(48, bY, 300, 144);
    add('j-no-clear-split', s + navBar(t.ink), ['Split this group', 'No clear split', 'Explanation', 'Faces', 'Split manually', 'Cancel'], [
      { h: 'State', items: ['Model proposes only one group: existing "No clear split" copy with "Split manually". No forced suggestion.'] },
    ]);
  }
  // k: not ready / l: view only
  const message = (title, line, extra) => {
    const u = unknownTop();
    let s = u.s, y = u.y + 40;
    const p = para(48, y, line, VW - 96, T1.body, t.ink); s += p.svg; y += p.h + 30;
    if (extra) s += extra(y);
    return s + navBar(t.ink);
  };
  add('k-not-ready', message('Unknown faces', 'Faces aren’t ready to review yet. Check face discovery in People.'), ['Back to People', 'Unknown faces', 'Safety note', 'Faces aren’t ready to review yet...'], [
    { h: 'State', items: ['Discovery still running or permission missing: existing pending copy. Back to People is the next step; status lives on People (V03 g, f).'] },
  ]);
  add('l-view-only', message('Unknown faces', 'You can view faces, but can’t make changes right now.', (y) => {
    let q = rect(48, y, 220, 84, t.mist, 42) + text(158, y + 56, 'View only', { size: T1.secondary.size, weight: 600, fill: t.ink, anchor: 'middle' });
    q += faceRow(48, y + 120, 4, 216, 30);
    return q;
  }), ['Back to People', 'Unknown faces', 'Safety note', 'You can view faces, but can’t make changes right now.', 'View only, faces'], [
    { h: 'State', items: ['Read-only scope (for example a stale permission epoch): faces visible, no name field, no Add or Split. Existing copy and "View only" label.'] },
  ]);
  add('m-after-change-undo', message('Unknown faces', '', (y) => {
    let q = outlineButton(48, y - 60, VW - 96, 'Undo last People review change', t, T1.nav) + hit(48, y - 60, VW - 96, 144) + focus(2, VW - 60, y - 40);
    q += text(48, y + 160, 'Who is this?', { size: T1.section.size, weight: 600, fill: t.ink });
    q += faceRow(48, y + 220, 4, 216, 37);
    return q;
  }), ['Back to People', 'Undo last People review change', 'Next group: Who is this?'], [
    { h: 'State', items: ['Right after Add, Create person, Separate or Accept: the existing "Undo last People review change" button sits at the top and the next group follows. Undo reverses only the last change.'] },
  ]);
  return panels;
}
