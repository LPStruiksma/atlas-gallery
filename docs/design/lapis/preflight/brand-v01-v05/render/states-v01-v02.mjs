// V01 viewer (#785) and V02 details (#786) state panels. Parity sources are the
// current composables on main; every panel annotates which file it mirrors.
import {
  DP, VW, VH, STATUS, NAV, VIEWER as V, type, rect, text, para, photo, face, icon, hit, focus,
  reach, gesture, statusBar, navBar, textButton, ANNOT,
} from './lib.mjs';

const T1 = type(1);
const T2 = type(2);
const LIB = 'Photo 4.812 of 12.305';
const NAME = 'IMG_20240816_183012.jpg';
const LONG = 'Zomerfeest_bij_de_waterkant_met_iedereen_samen_final_v3_export_2024-08-16.jpg';

// Geometry shared by V01 panels (px at the assumed 3 px/dp).
const TOP_Y = STATUS + 24; // top chrome hit row (48 dp)
const STRIP_Y = 1842; // 64 dp filmstrip row
const SLAB = { x: 216, y: 2064, w: 648, h: 168 }; // 56 dp slab holding four 48 dp targets
// #1530 (V01R): hit bounds are drawn at their exact geometry (x, y, width,
// height = the target), never inset, and neighbouring targets keep a 12 px
// (4 dp) gutter so no two dashed bounds share an edge. MIN is the v3 48 dp
// minimum at the assumed 3 px/dp. check-v01-geometry.mjs verifies the output.
const MIN = 48 * DP; // 144 px
const GAP = 4 * DP; // 12 px
const PITCH = MIN + GAP; // 156 px between neighbouring target origins
const STRIP_TILE = { w: 40 * DP, h: 48 * DP, r: 8 * DP }; // v3: 8 dp radius for strip tiles
function target(x, y, w, h, name) {
  return `<rect x="${x}" y="${y}" width="${w}" height="${h}" fill="none" stroke="${ANNOT}" stroke-width="4" stroke-dasharray="14 10" data-annot="hit" data-target="${name}"/>`;
}
const TOPS = [ // existing top chrome, GalleryViewer.kt ~L955-L1027
  { k: 'face', x: 492, label: 'Find this person (only when the photo has indexed faces)' },
  { k: 'imgsearch', x: 636, label: 'Find similar' },
  { k: 'more', x: 780, label: 'More photo actions (photos only; holds AI Edit, Swap person)' },
  { k: 'info', x: 924, label: 'Photo or video details' },
];
const ACTIONS = [ // existing bottom actions, GalleryViewer.kt ~L1110-L1190
  { k: 'heart', label: 'Add to favourites / Remove from favourites' },
  { k: 'edit', label: 'Edit in Samsung Gallery (only when the editor hand-off is eligible)' },
  { k: 'share', label: 'Share selected photo or video' },
  { k: 'trash', label: 'Move to Trash' },
];

function viewerPhoto(seed = 2, y = 400, h = 1440) {
  return photo(0, y, VW, h, seed, 0);
}

function topChrome({ video = false, focusFrom = null } = {}) {
  let s = rect(0, 0, VW, STATUS + 192, V.scrimTop) + statusBar(V.ink);
  s += icon('back', 12 + MIN / 2, TOP_Y + MIN / 2, V.ink) + target(12, TOP_Y, MIN, MIN, 'back');
  const items = TOPS.filter((t) => !(video && t.k === 'more'));
  let x = VW - 12 - MIN; // 924: right edge 1068, 12 px inside the viewport
  const placed = [];
  for (const t of [...items].reverse()) { placed.unshift({ ...t, x }); x -= PITCH; }
  for (const t of placed) s += icon(t.k, t.x + MIN / 2, TOP_Y + MIN / 2, V.ink) + target(t.x, TOP_Y, MIN, MIN, t.k);
  if (focusFrom) {
    s += focus(1, 150, TOP_Y + 20);
    placed.forEach((t, i) => { s += focus(focusFrom + i, t.x + 130, TOP_Y + 20); });
  }
  return { svg: s, placed };
}

function filmstrip({ current = 3, count = 7, offset = 0, last = false, focusN = null, placeholder = -1 } = {}) {
  let s = rect(0, 1780, VW, VH - 1780, V.scrimBottom);
  const centre = VW / 2 - MIN / 2 + offset;
  const { w: TW, h: TH, r: TR } = STRIP_TILE;
  for (let i = 0; i < count; i++) {
    const idx = i - current;
    if (last && idx > 0) continue;
    const bx = centre + idx * PITCH;
    if (bx < -PITCH || bx > VW) continue;
    const tx = bx + (MIN - TW) / 2, ty = STRIP_Y + 48;
    if (i === placeholder) s += rect(tx, ty, TW, TH, V.track, TR);
    else s += photo(tx, ty, TW, TH, i + 1, TR);
    if (idx === 0) {
      s += `<rect x="${tx}" y="${ty}" width="${TW}" height="${TH}" rx="${TR}" fill="none" stroke="${V.ring}" stroke-width="6"/>`;
      s += `<circle cx="${bx + MIN / 2}" cy="${STRIP_Y + 6 + 12}" r="12" fill="${V.sphere}"/>`;
    }
    // Annotate the current tile and its neighbours; every tile has the same bounds.
    if (Math.abs(idx) <= 1 && bx >= 0 && bx + MIN <= VW) s += target(bx, STRIP_Y, MIN, 192, `strip${idx < 0 ? idx : idx > 0 ? '+' + idx : ''}`);
  }
  if (focusN) s += focus(focusN, centre + 140, STRIP_Y + 30);
  return s;
}

function slab({ focusFrom = null, video = false } = {}) {
  let s = rect(SLAB.x, SLAB.y, SLAB.w, SLAB.h, V.slab, 24 * DP);
  const inset = (SLAB.w - (ACTIONS.length * MIN + (ACTIONS.length - 1) * GAP)) / 2; // 18 px
  ACTIONS.forEach((a, i) => {
    const hx = SLAB.x + inset + i * PITCH;
    s += icon(a.k, hx + MIN / 2, SLAB.y + 84, V.ink) + target(hx, SLAB.y + 12, MIN, MIN, a.k);
    if (focusFrom) s += focus(focusFrom + i, hx + 128, SLAB.y + 10);
  });
  return s + navBar(V.ink);
}

const VIEWER_NOTES = [
  'Black viewer ground in BOTH themes (v3 Viewer; AtlasTokens.Colors.Viewer). Theme only changes surfaces opened from the viewer, such as the More menu.',
  'Parity source: GalleryViewer.kt on main. No action is added or removed by this panel.',
];
const TOKENS_V01 = {
  h: 'Token mapping (v3 vs current code)',
  items: [
    'Targets >= 48 dp (144 px), 4 dp apart.',
    'Current: #8C9BFF 8 dp sphere above, 2 dp white ring. Slab #3448E0, 24 dp radius.',
    'Strip tile 40 x 48 dp, 8 dp corner (v3; code 4 dp).',
    'Ordered selection is a grid feature: brand-fill 22 dp sphere, 2 dp white halo, pick number (supersedes the earlier brand-text badge).',
  ],
};

// ---------------- V01 ----------------
export function v01(theme, t) {
  const panels = [];
  const add = (state, body, focusList, notes) => panels.push({ child: 'v01', state, theme, body, focusList, notes });

  // a: chrome revealed in a huge library
  {
    const top = topChrome({ focusFrom: 3 });
    const body = rect(0, 0, VW, VH, V.ground) + viewerPhoto() + top.svg +
      focus(2, 540, 1100) + filmstrip({ focusN: 7 }) + slab({ focusFrom: 8 }) + reach(1500);
    add('a-chrome-revealed', body, [
      'Back to gallery', `Photo viewer: ${NAME}, controls visible`,
      'Find this person (if faces indexed)', 'Find similar', 'More photo actions (photos only)', 'Photo or video details',
      `${LIB}: name, Currently displayed (strip follows)`,
      'Favourites', 'Edit in Samsung Gallery (if eligible)', 'Share', 'Move to Trash',
    ], [
      { h: 'State', items: ['Photo 4.812 of 12.305, chrome visible.', VIEWER_NOTES[0]] },
      { h: 'Reach', items: ['Slab and strip sit in the thumb zone above the nav inset. Top chrome is a stretch; Back also = system Back.'] },
      TOKENS_V01,
      { h: 'Keyboard', items: ['N/A: no viewer action takes text.'] },
    ]);
  }
  // b: chrome hidden
  add('b-chrome-hidden', rect(0, 0, VW, VH, V.ground) + viewerPhoto() + statusBar(V.ink) + focus(1, 540, 1100) + gesture(540, 1250, 540, 1250), [
    `Photo viewer: ${NAME}, "Gallery controls hidden"; TalkBack action "Show gallery controls"`,
  ], [
    { h: 'State', items: ['A single tap on the photo hides chrome and filmstrip; another tap shows them (existing toggle, GalleryViewer.kt ~L1770-L1780).', 'Status bar stays readable on black. No hint or label is drawn inside the app viewport.'] },
    { h: 'Motion', items: ['Chrome fades out with the existing CHROME_EXIT; with Remove animations it disappears in the same frame.'] },
    { h: 'Gestures', items: ['Swipe left/right still pages; pinch zooms; swipe up opens details (V02). Each has a named route: strip items, details button, TalkBack actions.'] },
  ]);
  // c: More menu (theme surface)
  {
    const top = topChrome();
    const mx = 444, my = TOP_Y + 150, mw = 600;
    let menu = rect(mx, my, mw, 2 * 168 + GAP + 48, t.mist, 22 * DP);
    menu += text(mx + 60, my + 24 + 84 + 16, 'AI Edit', { size: T1.body.size, fill: t.ink }) + target(mx, my + 24, mw, 168, 'menu-ai-edit');
    menu += text(mx + 60, my + 24 + 168 + GAP + 84 + 16, 'Swap person', { size: T1.body.size, fill: t.ink }) + target(mx, my + 24 + 168 + GAP, mw, 168, 'menu-swap-person');
    menu += focus(1, mx + mw - 30, my + 60) + focus(2, mx + mw - 30, my + 228);
    add('c-more-menu', rect(0, 0, VW, VH, V.ground) + viewerPhoto() + top.svg + menu + filmstrip() + slab(), [
      'AI Edit', 'Swap person (only when the swap port is available for this photo)',
    ], [
      { h: 'State', items: ['More photo actions opened. Items are the existing DropdownMenu entries (GalleryViewer.kt ~L1000-L1018). No new item.', `Menu surface uses the ${theme} mist token with 22 dp corners (v3 secondary surface); rows are 56 dp, above the 48 dp minimum.`, 'Back or a tap outside closes the menu; focus returns to More.'] },
      { h: 'Video', items: ['The More button is not shown for videos (AI Edit is photo-only), see panel d.'] },
      { h: 'Text 200%', items: ['See panel h: rows grow, labels wrap, the menu scrolls inside the viewport.'] },
    ]);
  }
  // d: video, last item
  {
    const top = topChrome({ video: true, focusFrom: 3 });
    let v = viewerPhoto(4, 520, 1200);
    v += `<circle cx="540" cy="1120" r="108" fill="rgba(0,0,0,0.55)"/>` + icon('pause', 540, 1120, V.ink, 1.6) + target(468, 1048, MIN, MIN, 'play-pause') + focus(2, 640, 1040);
    const seekY = 1745;
    v += text(48, seekY + 14, '0:12', { size: T1.secondary.size, fill: V.ink }) + text(VW - 48, seekY + 14, '0:48', { size: T1.secondary.size, fill: V.ink, anchor: 'end' });
    v += rect(170, seekY - 3, 740, 6, V.muted, 3) + rect(170, seekY - 3, 185, 6, V.ink, 3) + `<circle cx="355" cy="${seekY}" r="18" fill="${V.ink}"/>` + target(150, seekY - 72, 780, MIN, 'seek') + focus(6, 940, seekY - 50);
    add('d-video-last-item', rect(0, 0, VW, VH, V.ground) + v + top.svg + filmstrip({ current: 6, count: 7, last: true, focusN: 7 }) + slab({ focusFrom: 8 }), [
      'Back to gallery', 'Pause video (Play video when paused)', 'Find this person (if faces indexed)', 'Find similar (uses the playing frame)', 'Photo or video details',
      'Seek video', 'Video 12.305 of 12.305: name, "Currently displayed"', ...ACTIONS.map((x) => x.label),
    ], [
      { h: 'State', items: ['Last item of the library is a video. The strip centres the last tile (content padding), so nothing sits to its right. More is absent because AI Edit is photo-only.', 'Play/Pause and Seek are existing controls (GalleryViewer.kt ~L2950-L2990).'] },
      { h: 'Edge', items: ['Swiping left at the last item does nothing new; no wrap-around is proposed.'] },
      { h: 'Reach', items: ['Seek row 48 dp tall across the thumb zone; pause target 48 dp at media centre.'] },
    ]);
  }
  // e: filmstrip drag in a huge library
  add('e-filmstrip-drag', rect(0, 0, VW, VH, V.ground) + viewerPhoto() + topChrome().svg + filmstrip({ offset: -96 }) + gesture(560, STRIP_Y + 120, 300, STRIP_Y + 120) + slab(), [
    'Strip items keep their order; the current item still reads "Currently displayed" until a new item is chosen',
  ], [
    { h: 'State', items: ['Finger dragging the filmstrip left (annotation arrow). The strip is a LazyRow with snap fling; only visible items are composed, so a 12.305-item library scrolls without a position bar.', 'The white ring and sphere stay on the displayed item while the strip moves; tapping a tile (or the existing snap/selection request) changes the displayed photo.'] },
    { h: 'Motion', items: ['Lift 200 ms on the newly chosen tile; with Remove animations the ring and sphere cut to the new tile in one frame (panel i).'] },
    { h: 'Not proposed', items: ['No scrubber, date bubble or new jump control. Fast navigation in huge libraries stays with the timeline (outside V01).'] },
  ]);
  // f: cannot open
  {
    const body = rect(0, 0, VW, VH, V.ground) + rect(0, 400, VW, 1440, V.track) +
      text(540, 1130, 'Can’t open photo', { size: T1.body.size, fill: V.ink, anchor: 'middle' }) + focus(2, 540, 1040) +
      topChrome({ focusFrom: 3 }).svg + filmstrip({ placeholder: 3 }) + slab();
    add('f-cannot-open', body, ['Back to gallery', 'Can’t open photo', 'Find similar and Details stay reachable', 'Filmstrip (other items still open)'], [
      { h: 'State', items: ['Decode failed or the grant was revoked. Existing copy "Can’t open photo" (GalleryViewer.kt ~L1838) centred on the mist track; no new retry action.', 'Share and Trash keep their existing toast fallbacks ("Sharing unavailable for this item", "Couldn’t move this item to Trash").'] },
      { h: 'Contrast', items: ['White on #14152A, well above 4.5:1 (v3 table values; composition not measured).'] },
    ]);
  }
  // g: loading
  add('g-loading', rect(0, 0, VW, VH, V.ground) + rect(0, 400, VW, 1440, V.track) + topChrome().svg + filmstrip() + slab(), ['Photo viewer: name (state announced once the preview is ready)'], [
    { h: 'State', items: ['Before the first frame: the media area shows the plain mist track; chrome and filmstrip are already usable.', 'No spinner, banner or text is proposed: the existing instant preview usually replaces this within one frame, and a loader would flash.'] },
    { h: 'Reduced motion', items: ['Nothing animates in this state, so it is identical with Remove animations on.'] },
  ]);
  // h: 200% text, long filename, menu reflow
  {
    const top = topChrome();
    const mx = 120, my = TOP_Y + 150, mw = 924;
    const r1 = para(mx + 54, my + 54, 'AI Edit', mw - 108, T2.body, t.ink);
    const r2 = para(mx + 54, my + 54 + 240 + GAP, 'Swap person', mw - 108, T2.body, t.ink);
    let menu = rect(mx, my, mw, 520 + GAP, t.mist, 22 * DP) + r1.svg + r2.svg + target(mx, my + 20, mw, 240, 'menu-ai-edit') + target(mx, my + 260 + GAP, mw, 240, 'menu-swap-person');
    menu += focus(1, mx + mw - 40, my + 70) + focus(2, mx + mw - 40, my + 310);
    add('h-text-200', rect(0, 0, VW, VH, V.ground) + viewerPhoto() + top.svg + menu + filmstrip() + slab(), [
      'AI Edit', 'Swap person',
    ], [
      { h: 'State', items: ['System font size 200% with the More menu open. Rows grow to 80 dp; labels may wrap; the menu becomes wider and scrolls if it would pass the slab.', 'Icon-only chrome does not grow; its 48 dp targets stay, so Back and More remain reachable at the same bounds. Menu rows are 80 dp (240 px), 4 dp apart, inside the viewport.'] },
      { h: 'Long filename', items: [`The filename is not drawn in the viewer. TalkBack reads it in full: "Photo viewer: ${LONG}". Details (V02 panel e) wraps it on screen.`] },
      { h: 'Assumption', items: ['Nonlinear scaling: body 2.0x (90 px). Not a measured Android render.'] },
    ]);
  }
  // i: reduced motion, selection change cut
  add('i-reduced-motion', rect(0, 0, VW, VH, V.ground) + viewerPhoto(3) + topChrome().svg + filmstrip({ current: 4 }) + slab(), [
    'Photo 4.813 of 12.305: name, "Currently displayed" (announced after the cut)',
  ], [
    { h: 'State', items: ['Remove animations is on. After tapping the next tile, the new photo, white ring and sphere appear in the same frame: no Lift, no fade, no slide.', 'Static end state equals the animated end state, so no outcome depends on motion.'] },
  ]);
  return panels;
}

// ---------------- V02 ----------------
function detailRows(rows, y, role, roleV, maxW = VW - 144) {
  let s = '';
  for (const [label, value] of rows) {
    if (label === '#section') { s += text(72, y + role.lh, value, { size: T1.section.size * (roleV.size / T1.body.size), weight: 600, fill: V.ink }); y += role.lh * 1.6; continue; }
    s += text(72, y + role.size, label, { size: role.size, fill: V.muted });
    y += role.lh;
    const p = para(72, y - role.lh * 0.12, value, maxW, roleV, V.ink);
    s += p.svg; y += p.h + 18;
  }
  return { svg: s, y };
}

const FULL = [
  ['Name', NAME], ['Path', 'DCIM/Camera'], ['Size', '4,2 MB'], ['Resolution', '4000 × 3000'], ['Megapixels', '12 MP'],
];
const CAMERA = [['#section', 'Camera details'], ['Camera', 'Synthetic Camera S1'], ['Lens', '6,3 mm f/1.8'], ['ISO', '125'], ['Focal length', '6,3 mm'], ['Aperture', 'f/1.8'], ['Exposure', '1/250 s'], ['Flash', 'Off'], ['Location', '52.37000, 4.89000']]; // synthetic public city-centre coordinates guard: allow-public

function detailsFrame(t, { photoY = -160, photoH = 900, startY = 790, rows, scale = 1, date = '16 Aug 2024, 18:30', people = false, seed = 2 }) {
  const T = scale > 1 ? T2 : T1;
  let s = rect(0, 0, VW, VH, V.ground) + photo(0, photoY, VW, photoH, seed, 0) + statusBar(V.ink, 'rgba(0,0,0,0.6)');
  let y = startY;
  s += text(72, y + 40, 'Details', { size: T.secondary.size, weight: 600, fill: V.muted }); y += T.secondary.lh + 20;
  if (date) { s += text(72, y + T.date.size * 1.1, date, { size: Math.round(T.date.size * 1.4), weight: 400, fill: V.ink }); y += T.date.lh * 1.5 + 24; }
  const r = detailRows(rows.slice(0, people ? 5 : rows.length), y, T.secondary, T.body);
  s += r.svg; y = r.y;
  if (people) {
    y += 10;
    s += text(72, y + T.secondary.size, 'People', { size: T.secondary.size, weight: 600, fill: V.muted }); y += T.secondary.lh + 12;
    ['Avery', 'Noor', 'Add name'].forEach((n, i) => {
      const fx = 72 + i * 228;
      if (i < 2) s += face(fx, y, 180, 180, i * 9 + 1, 8 * DP); else s += rect(fx, y, 180, 180, V.track, 8 * DP) + icon('plus', fx + 90, y + 90, V.ink);
      s += text(fx + 90, y + 230, n, { size: T.secondary.size, fill: V.ink, anchor: 'middle' }) + hit(fx, y, 180, 250);
    });
    y += 290;
    const r2 = detailRows(rows.slice(5), y, T.secondary, T.body);
    s += r2.svg; y = r2.y;
  }
  return s + navBar(V.ink);
}

export function v02(theme, t) {
  const panels = [];
  const add = (state, body, focusList, notes) => panels.push({ child: 'v02', state, theme, body, focusList, notes });
  const CONTRACT = 'One continuous black viewer surface: no sheet window, scrim, handle, corner change or Close button during or after the drag (existing contract, ViewerDetailsSheet.kt). The earlier V02 sheet with a white/black card and Close is withdrawn.';
  const DISMISS = 'Dismiss: swipe down at the top of the list, or system Back (existing). No visible Close is proposed; TalkBack users use Back.';

  add('a-settled-full', detailsFrame(t, { rows: [...FULL, ...CAMERA], people: true }) + focus(1, 1000, 815) + focus(2, 1000, 900) + focus(3, 1000, 1020) + focus(4, 1000, 1750) + focus(5, 1000, 2125), [
    'Details', 'Capture date', 'Name, then each row label + value in order', 'People row: Avery, Noor, Add name (existing interactive section)', 'Camera details heading, then rows',
  ], [
    { h: 'State', items: ['Details settled after swipe-up on a photo with full EXIF and GPS. Photo slides up and stays visible above the facts.', CONTRACT, DISMISS] },
    { h: 'Rows', items: ['Exactly the existing rows: Name, Path, Size, Resolution, Megapixels, People section, Camera details (Camera, Lens, ISO, Focal length, Aperture, Exposure, Flash, Location), then Type, Album, Date modified below the fold.'] },
    { h: 'v3 question for Strategy', items: ['The #786 brief asks for a mist secondary surface; the code contract keeps one black surface. Drawn here as the code contract (fidelity). If Strategy wants mist, that is a behaviour change outside this docs unit.', 'People crops drawn as 8 dp rounded rectangles per v3 (no arbitrary circles); current PhotoPeopleRow uses round crops.'] },
  ]);
  add('b-partial-drag', detailsFrame(t, { photoY: 76, photoH: 1440, startY: 1600, rows: FULL }) + gesture(540, 1900, 540, 1640), ['Photo viewer stays focused until the details settle'], [
    { h: 'State', items: ['Mid swipe-up: the photo moves with the finger and the facts follow from below on the same black ground. Releasing below the threshold returns to the photo.', CONTRACT] },
    { h: 'Reduced motion', items: ['With Remove animations, release cuts straight to settled (panel a) or back to the photo; the drag itself still follows the finger.'] },
  ]);
  add('c-absent-exif-loading', detailsFrame(t, { rows: [['Name', NAME], ['Path', 'DCIM/Screenshots'], ['Size', '812 KB'], ['Resolution', 'Reading…'], ['Type', 'Photo'], ['Album', 'Screenshots']], date: null, seed: 5 }), [
    'Details', 'Name', 'Path', 'Size', 'Resolution, "Reading…"', 'Type', 'Album',
  ], [
    { h: 'State', items: ['No EXIF and no GPS: there is no capture date line and the Camera details section is omitted entirely (existing behaviour), not shown with empty values.', 'Resolution reads "Reading…" while the on-demand query runs (existing copy).'] },
    { h: 'Copy', items: ['No placeholder such as "Camera unknown" is invented.'] },
  ]);
  add('d-unavailable', detailsFrame(t, { rows: [['Name', 'Unnamed item'], ['Size', 'Unknown'], ['Resolution', 'Unavailable'], ['Type', 'Photo'], ['Album', 'Download']], date: null, seed: 1 }), [
    'Details', 'Name, "Unnamed item"', 'Size, "Unknown"', 'Resolution, "Unavailable"', 'Type', 'Album',
  ], [
    { h: 'State', items: ['The MediaStore grant was revoked or the provider refused width/height: Resolution "Unavailable", missing name "Unnamed item", negative size "Unknown", Path row omitted (existing ViewerDetailsFacts/ViewerDetailsSheet copy).', 'No new metadata read is proposed to fill gaps.'] },
  ]);
  add('e-text-200-long', detailsFrame(t, { photoY: -1400, photoH: 1440, startY: 120, scale: 2, date: '16 Aug 2024, 18:30', rows: [['Name', LONG], ['Path', 'DCIM/Camera/Familie/2024/Zomer/Waterkant/Exports'], ['Size', '4,2 MB'], ['Resolution', '4000 × 3000']] }), [
    'Details', 'Capture date', 'Name (read in full)', 'Path', 'Size', 'Resolution',
  ], [
    { h: 'State', items: ['200% system font, scrolled to the top of the facts. Long filename and path wrap onto several lines; nothing is ellipsised.', 'The list scrolls inside the viewer; the 84 px nav inset stays clear.', DISMISS] },
    { h: 'Assumption', items: ['Body 2.0x, label 2.0x, date 1.5x (nonlinear scaling assumed). Not measured.'] },
  ]);
  add('f-video-ai-people', detailsFrame(t, { rows: [['Name', 'VID_20240816_190455.mp4'], ['Edited with AI', 'Yes'], ['AI versions (2)', 'Saved AI edits'], ['Size', '38 MB'], ['Resolution', '1920 × 1080'], ['#section', 'Video details'], ['Duration', '0:48'], ['Codec', 'video/hevc'], ['Frame rate', '30.00 fps']], seed: 4 }), [
    'Details', 'Capture date', 'Name', 'Edited with AI', 'AI versions (2)', 'Size', 'Resolution', 'Video details heading, then rows',
  ], [
    { h: 'State', items: ['A video that is also an AI-edit original: existing "Edited with AI" row, "AI versions (2) Saved AI edits" lineage row, and the Video details section (Duration, Codec, Frame rate). Camera details never show for video.'] },
  ]);

  // g/h: Settings > Advanced > Photo details dialog (mist surface)
  const settingsBg = (T) => {
    let s = rect(0, 0, VW, VH, t.ground) + statusBar(t.ink) + icon('back', 84, 172, t.ink);
    s += text(48, 400, 'Settings', { size: T1.title.size, weight: 700, family: T1.title.family, fill: t.text, ls: -0.03 });
    ['Appearance', 'People', 'Advanced', 'Photo details'].forEach((r, i) => { s += text(48, 560 + i * 170, r, { size: T1.body.size, fill: t.ink }); });
    return s + navBar(t.ink);
  };
  const dialog = (scale) => {
    const T = scale > 1 ? T2 : T1;
    const x = scale > 1 ? 48 : 84, w = VW - 2 * x;
    const y0 = scale > 1 ? STATUS + 60 : 330;
    let s = rect(0, 0, VW, VH, t.scrim);
    let y = y0 + 60, inner = '';
    const add2 = (p) => { inner += p.svg; y += p.h; };
    add2(para(x + 66, y, 'Photo details', w - 132, { ...T.section, size: Math.round(T.section.size * 1.2) }, t.ink)); y += 24;
    add2(para(x + 66, y, 'How many of your photos are missing details Android normally stores. Missing details don’t change your photos.', w - 132, T.secondary, t.muted)); y += 30;
    for (const l of ['Photos checked: 48.213', 'Missing some details: 1.204', 'Skipped: 37']) add2(para(x + 66, y, l, w - 132, T.body, t.ink));
    y += 30;
    const rows = [['Rotation not recorded', '1.150 (2,39%)', 'Common and usually harmless. The image decoder reads rotation when a photo opens; some grid shapes may be approximate.'],
      ['Width/height unknown', '212 (0,44%)', 'The original-proportions grid may use a fallback shape.'],
      ['Library change marker missing', '64 (0,13%)', 'ATLAS uses a less precise change check when preparing People scans.']];
    for (const [a, b, c] of rows) { add2(para(x + 66, y, a, w - 132, { ...T.body, weight: 600 }, t.ink)); add2(para(x + 66, y, b, w - 132, T.body, t.ink)); add2(para(x + 66, y, c, w - 132, T.secondary, t.muted)); y += 24; }
    add2(para(x + 66, y, 'Skipped photos could not be included in the People scan because their library identity was incomplete. They remain in your gallery.', w - 132, T.secondary, t.muted));
    const bottomLimit = VH - NAV - 60 - 144 - 48;
    const contentBottom = Math.min(y + 24, bottomLimit);
    const h = contentBottom - y0 + 144 + 48;
    s += rect(x, y0, w, h, t.mist, 22 * DP);
    const clipId = `dlg${scale}${theme}`;
    s += `<clipPath id="${clipId}"><rect x="${x}" y="${y0}" width="${w}" height="${contentBottom - y0}"/></clipPath><g clip-path="url(#${clipId})">${inner}</g>`;
    if (y + 24 > bottomLimit) s += rect(x + w - 30, y0 + 40, 10, 260, t.muted, 5, 'opacity="0.6"');
    const by = y0 + h - 48 - 144;
    s += textButton(x + w - 66 - 300, by, 300, 'Close', t, T.nav) + hit(x + w - 66 - 300, by, 300, 144);
    s += focus(1, x + 40, y0 + 40) + focus(5, x + w - 40, by + 20);
    return s;
  };
  add('g-settings-dialog', settingsBg() + dialog(1), ['Photo details (dialog title, modal)', 'Explanation', 'Counts (three lines)', 'Rows: label, count, note', 'Close'], [
    { h: 'State', items: ['Settings > Advanced > Photo details count dialog with a huge library (48.213 photos). Separate from the viewer details; uses the mist secondary surface with 22 dp corners.', 'Existing copy is kept except the summary: the current "Photos checked: … · missing some details: … · skipped: …" line is proposed as three plain lines (v3: no middle-dot meta strings).', 'Close is 48 dp tall, inset 16 dp from the dialog edge (fixes the earlier Close-on-edge nit).'] },
    { h: 'Dismiss', items: ['Close, Back or a tap on the scrim (existing AlertDialog behaviour).'] },
  ]);
  add('h-settings-dialog-200', settingsBg() + dialog(2), ['Photo details', 'Explanation', 'Counts', 'Rows', 'Close (always visible)'], [
    { h: 'State', items: ['200% system font. The dialog grows to the safe area; its content scrolls (scroll indicator at right) while Close stays pinned and visible above the nav inset.', 'Proposal: pinned Close is the standard AlertDialog button row; verify scroll behaviour on device.'] },
    { h: 'Assumption', items: ['Body 2.0x, title 1.5x; not measured.'] },
  ]);
  return panels;
}
