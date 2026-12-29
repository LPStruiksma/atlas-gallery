// Render the PINCH-ALL frames: node render.js DIR FONTDIR
// Each SVG is loaded from its own folder so ./photos resolves; Funnel fonts come from the app.
// Sheet size is read from each SVG (portrait 2020x2340, landscape 2340x2340). Any failure
// prints its full error and stack and exits non-zero (no swallowed output).
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path');
const [dir, fontDir] = process.argv.slice(2).map(p => path.resolve(p));
(async () => {
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: 2340, height: 2340 }, deviceScaleFactor: 1 });
  const css = `@font-face{font-family:'Funnel Sans';src:url('file://${fontDir}/funnel_sans.ttf')}
@font-face{font-family:'Funnel Display';src:url('file://${fontDir}/funnel_display.ttf')}
body{margin:0}`;
  for (const f of fs.readdirSync(dir).filter(f => f.endsWith('.svg')).sort()) {
    const svg = fs.readFileSync(path.join(dir, f), 'utf8');
    const [, w, h] = svg.match(/width="(\d+)" height="(\d+)"/);
    const page = path.join(dir, '.render.html');
    fs.writeFileSync(page, `<html><head><style>${css}</style></head><body>${svg}</body></html>`);
    await p.goto('file://' + page); await p.evaluate(() => document.fonts.ready);
    await p.waitForLoadState('networkidle');
    await p.screenshot({ path: path.join(dir, f.replace('.svg', '.png')), clip: { x: 0, y: 0, width: +w, height: +h } });
  }
  fs.unlinkSync(path.join(dir, '.render.html'));
  await b.close();
})().catch(e => { console.error(e && e.stack || e); process.exit(1); });
