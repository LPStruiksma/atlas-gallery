// Renders the SWAP-P1E (#1298) proposed chooser frames:
//   node docs/design/swap-p1-preflight/render/render.mjs [outDir] [--clean] [--only=<frame>]
// Needs Playwright with Chromium. Each frame is a 384 x 832 dp viewport at deviceScaleFactor
// 2.8125 = the S24+ 1080 x 2340 px default resolution. These are wireframes, not Compose renders.
import { createRequire } from 'node:module';
import { mkdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');
const here = dirname(fileURLToPath(import.meta.url));
const args = process.argv.slice(2);
const clean = args.includes('--clean');
const out = resolve(args.find((a) => !a.startsWith('--')) ?? join(here, '..', 'frames'));
mkdirSync(out, { recursive: true });
const only = args.find((a) => a.startsWith('--only='))?.slice(7);

// [frame id, query]. Dark and 200 % font reuse the person/all-photos layout.
const FRAMES = [
  ['01-loading', ''], ['02-no-matches', ''], ['03-error-retry', ''], ['04-person-and-all-photos', ''],
  ['05-deep-timeline-scrubber', ''], ['06-search-keyboard', ''], ['07-albums', ''], ['08-album-open', ''],
  ['09-sort-menu', ''], ['10-no-usable-face', ''], ['11-multiple-faces', ''], ['12-twelve-selected-limit', ''],
  ['13-dark', '&theme=dark'], ['14-font-200', '&font=2'], ['15-close-with-choices', ''],
];
const page = pathToFileURL(join(here, 'frames.html')).href;
const browser = await chromium.launch();
const ctx = await browser.newContext({ viewport: { width: 384, height: 832 }, deviceScaleFactor: 2.8125 });
const p = await ctx.newPage();
for (const [f, q] of FRAMES.filter(([x]) => !only || x === only)) {
  await p.goto(`${page}?f=${f}${q}&ann=${clean ? 0 : 1}`);
  await p.waitForFunction(() => document.title === 'ready');
  const file = join(out, `${f}${clean ? '-clean' : ''}.png`);
  await p.screenshot({ path: file });
  console.log(file);
}
await browser.close();
