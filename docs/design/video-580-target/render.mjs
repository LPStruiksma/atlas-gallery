// Draws svg/*.svg as boards/*.jpg at 1.5 px per dp, for readers without an SVG viewer.
// Each picture carries the hash of its SVG, so verify.py notices one that was not redrawn.
// Usage: node docs/design/video-580-target/render.mjs   (Playwright with Chromium)
import { createHash } from 'node:crypto';
import { mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const out = join(here, 'boards');
const { chromium } = createRequire(import.meta.url)('playwright');
rmSync(out, { recursive: true, force: true });
mkdirSync(out);
const browser = await chromium.launch();
for (const file of readdirSync(join(here, 'svg')).filter((f) => f.endsWith('.svg')).sort()) {
  const svg = readFileSync(join(here, 'svg', file), 'utf8');
  const [, width, height] = svg.match(/width="([\d.]+)" height="([\d.]+)"/).map(Number);
  const page = await browser.newPage({ viewport: { width: Math.ceil(width), height: Math.ceil(height) }, deviceScaleFactor: 1.5 });
  await page.setContent(`<body style="margin:0">${svg}</body>`);
  const jpg = await page.screenshot({ type: 'jpeg', quality: 80 });
  await page.close();
  const note = Buffer.from(`svg-sha256:${createHash('sha256').update(svg).digest('hex')}`);
  const head = Buffer.from([0xff, 0xfe, 0, note.length + 2]);   // a JPEG comment, right after the start marker
  writeFileSync(join(out, file.replace('.svg', '.jpg')), Buffer.concat([jpg.subarray(0, 2), head, note, jpg.subarray(2)]));
}
await browser.close();
