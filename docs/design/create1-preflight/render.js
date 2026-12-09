const { chromium } = require('playwright');
const fs = require('fs'), path = require('path');
const [dir, fontDir, scale] = process.argv.slice(2);
(async () => {
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: 2020, height: 2340 }, deviceScaleFactor: Number(scale || 1) });
  const css = `@font-face{font-family:'Funnel Sans';src:url('file://${fontDir}/funnel_sans.ttf')}
@font-face{font-family:'Funnel Display';src:url('file://${fontDir}/funnel_display.ttf')}
body{margin:0}`;
  for (const f of fs.readdirSync(dir).filter(f => f.endsWith('.svg')).sort()) {
    const svg = fs.readFileSync(path.join(dir, f), 'utf8');
    const file = path.join('/tmp/create1', 'page.html');
    fs.writeFileSync(file, `<html><head><style>${css}</style></head><body>${svg}</body></html>`);
    await p.goto('file://' + file); await p.evaluate(() => document.fonts.ready);
    await p.screenshot({ path: path.join(dir, f.replace('.svg', '.png')), clip: { x: 0, y: 0, width: 2020, height: 2340 } });
  }
  await b.close();
})();
