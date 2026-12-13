// Renders boards/*.svg (written by generate_target.py) to 1 dp = 1 px PNGs next to them.
// Usage: node docs/design/viewer-142-target/render_boards.mjs   (needs playwright + chromium; not part of CI)
import { createRequire } from 'node:module';
const { chromium } = createRequire(import.meta.url)('playwright');
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = join(dirname(fileURLToPath(import.meta.url)), 'boards');
const browser = await chromium.launch();
for (const f of readdirSync(dir).filter((n) => n.endsWith('.svg')).sort()) {
  const svg = readFileSync(join(dir, f), 'utf8');
  const m = svg.match(/width="([\d.]+)" height="([\d.]+)"/);
  const page = await browser.newPage({ viewport: { width: Math.ceil(+m[1]), height: Math.ceil(+m[2]) }, deviceScaleFactor: 1 });
  await page.setContent(`<body style="margin:0;background:#000">${svg}</body>`);
  await page.screenshot({ path: join(dir, f.replace(/\.svg$/, '.png')) });
  await page.close();
}
await browser.close();
