// Renders boards/*.svg (written by generate_target.py) to 1 dp = 1 px PNGs next to them.
// Usage: node docs/design/viewer-142-target/render_boards.mjs   [--librsvg] (defaults to Playwright Chromium)
import { createRequire } from 'node:module';
import { execFileSync } from 'node:child_process';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = join(dirname(fileURLToPath(import.meta.url)), 'boards');
const files = readdirSync(dir).filter((n) => n.endsWith('.svg')).sort();
if (process.argv.includes('--librsvg')) {
  execFileSync('python3', [join(dir, '../render_librsvg.py'), ...files.map(f => join(dir, f))], { stdio: 'inherit' });
  process.exit(0);
}
const { chromium } = createRequire(import.meta.url)('playwright');
const browser = await chromium.launch();
for (const f of files) {
  const svg = readFileSync(join(dir, f), 'utf8');
  const m = svg.match(/width="([\d.]+)" height="([\d.]+)"/);
  const page = await browser.newPage({ viewport: { width: Math.ceil(+m[1]), height: Math.ceil(+m[2]) }, deviceScaleFactor: 1 });
  await page.setContent(`<body style="margin:0;background:#000">${svg}</body>`);
  await page.screenshot({ path: join(dir, f.replace(/\.svg$/, '.png')) });
  await page.close();
}
await browser.close();
