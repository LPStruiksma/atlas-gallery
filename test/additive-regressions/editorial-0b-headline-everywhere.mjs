// EDITORIAL-0B (#2044): every shared-header screen shows the Editorial
// headline (52 sp Page on top-level pages, 32 sp Sub on sub-screens), and the
// hosts keep rows still when the tall headline gives way.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';

const SRC = 'app/src/main/java/nl/atlas/gallery';
const read = (p) => readFileSync(join(SRC, p), 'utf8');

function kotlinFiles(dir) {
  return readdirSync(dir).flatMap((name) => {
    const p = join(dir, name);
    return statSync(p).isDirectory() ? kotlinFiles(p) : p.endsWith('.kt') ? [p] : [];
  });
}

/** The argument text of each `AtlasGalleryHeader(` call, up to its matching `)`. */
function headerCalls(text) {
  const calls = [];
  let at = 0;
  while ((at = text.indexOf('AtlasGalleryHeader(', at)) >= 0) {
    if (text.slice(Math.max(0, at - 4), at).includes('fun ')) { at++; continue; }
    let depth = 0, i = at + 'AtlasGalleryHeader'.length;
    for (; i < text.length; i++) {
      if (text[i] === '(') depth++;
      else if (text[i] === ')' && --depth === 0) break;
    }
    calls.push({ line: text.slice(0, at).split('\n').length, args: text.slice(at, i + 1) });
    at = i;
  }
  return calls;
}

// Leaves the slim bar on purpose: blank titles (the page draws its own name),
// the day layer (EDITORIAL-1 #2028 owns the day lede) and the design showcase.
const SLIM_OK = [
  /title = ""/,
  /title = parts\.month/,
];

test('every titled AtlasGalleryHeader call picks a Page or Sub headline', () => {
  const missing = [];
  for (const file of kotlinFiles(SRC)) {
    if (file.includes('featuredesign/')) continue;
    for (const call of headerCalls(readFileSync(file, 'utf8'))) {
      if (SLIM_OK.some((re) => re.test(call.args))) continue;
      if (!/headline = (AtlasHeadline\.(Page|Sub)|if \()/.test(call.args)) {
        missing.push(`${file}:${call.line}`);
      }
    }
  }
  assert.deepEqual(missing, [], 'slim headers left: ' + missing.join(', '));
});

test('Stories uses the shared header at the Page size and keeps its Back tag', () => {
  const s = read('featurestories/AtlasStoriesScreen.kt');
  assert.match(s, /AtlasGalleryHeader\(\s*title = "Stories",\s*headline = AtlasHeadline\.Page/);
  assert.match(s, /backTag = "atlas-stories-back"/);
});

test('Search start opens with the Search headline', () => {
  assert.match(read('featuresearch/LocalSearchControls.kt'),
    /if \(filters == LocalSearchFacets\(\) && !hasResults\) AtlasPageHeadline\("Search"\)/);
});

test('the headline folds while the keyboard is up', () => {
  const d = read('featuredesign/AtlasGalleryDesign.kt');
  assert.match(d, /val inBar = imeUp \|\| atlasShortWindow/);
  assert.match(d, /if \(atlasShortWindow\(LocalConfiguration\.current\.screenHeightDp\) \|\| atlasImeUp\(\)\) return/);
});

test('Pictures, Settings and album pages are Page; status is Sub', () => {
  assert.match(read('MainActivity.kt'),
    /headline = if \(statusOpen\) AtlasHeadline\.Sub else AtlasHeadline\.Page/);
});

test('the headline folds above the original-proportion rows while they scroll', () => {
  assert.match(read('MainActivity.kt'),
    /AtlasFoldWhenScrolled\(\s*if \(photosControls && originalProportions\) ratioListState else null, galleryHeader\)/);
});

test('a selection bar in the headline\'s place never shrinks the rows\' top padding', () => {
  // One place since #2353: Pictures and every page with a scroll-away header draw it this way.
  assert.match(read('featuredesign/AtlasHeaderMotion.kt'),
    /if \(!photos\.scrolledFromTop\(\) && !keepsRoom \|\| size\.height > open\.px\) open\.px = size\.height/);
  assert.match(read('featuregrid/AtlasTimelineGallery.kt'), 
    /val headerMotion = rememberAtlasHeaderMotion\(gridState, openHeader\)[\s\S]*AtlasHeaderOverGrid\(headerMotion, pinned = false,[\s\S]{0,300}keepsRoom = pinHeader\)/);
  assert.match(read('featuregrid/AtlasRatioGallery.kt'),
    /val motion = rememberAtlasHeaderMotion\(state, openHeader\)[\s\S]*AtlasHeaderOverGrid\(motion, pinned = false, Modifier\.zIndex\(2f\), keepsRoom = pinHeader, header\)/);
  assert.match(read('featuredesign/AtlasGalleryDesign.kt'), /AtlasHeaderOverGrid\(rememberAtlasHeaderMotion\(gridState, openHeader\), pinned, header = header\)/);
  assert.match(read('featuredesign/AtlasHeaderMotion.kt'), /motion\.sizeChanged\(it, pinned \|\| keepsRoom\)/);
});
