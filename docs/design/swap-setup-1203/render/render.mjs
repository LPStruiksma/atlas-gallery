// Renders the proposed frames of the one-time download of Swap person (#1203):
//   node docs/design/swap-setup-1203/render/render.mjs [outDir] [--clean] [--only=<text in the frame id>]
// Needs Playwright with Chromium. Each frame is a 384 x 832 dp viewport at deviceScaleFactor
// 2.8125 = the S24+ 1080 x 2340 px default resolution. These are wireframes, not Compose renders.
// Stops with the list when a word is cut off, a target is under 48 dp or lies under the
// navigation inset. Also writes contact-sheet.png next to the frames folder.
import { createRequire } from 'node:module';
import { mkdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const { chromium } = createRequire(import.meta.url)('playwright');
const here = dirname(fileURLToPath(import.meta.url));
const args = process.argv.slice(2);
const clean = args.includes('--clean');
const only = args.find((a) => a.startsWith('--only='))?.slice(7);
const out = resolve(args.find((a) => !a.startsWith('--')) ?? join(here, '..', 'frames'));
mkdirSync(out, { recursive: true });

const page = pathToFileURL(join(here, 'frames.html')).href;
const browser = await chromium.launch();
const ctx = await browser.newContext({ viewport: { width: 384, height: 832 }, deviceScaleFactor: 2.8125 });
const p = await ctx.newPage();
const open = async (id) => {
  const q = `${id.includes('dark') ? '&theme=dark' : ''}${id.includes('font-200') ? '&font=2' : ''}`;
  await p.goto(`${page}?f=${id}${q}&ann=${clean ? 0 : 1}`);
  await p.waitForFunction(() => document.title === 'ready');
};
await open('03-offer');
const ids = (await p.evaluate(() => window.frameIds)).filter((id) => !only || id.includes(only));
const problems = [];
const files = [];
for (const id of ids) {
  await open(id);
  for (const problem of await p.evaluate(() => window.frameProblems)) problems.push(`${id}: ${problem}`);
  const file = join(out, `${id}${clean ? '-clean' : ''}.png`);
  await p.screenshot({ path: file });
  files.push([id, file]);
}
console.log(`${files.length} frames in ${out}`);
if (!only && !clean) {
  const columns = 8;
  const sheet = await browser.newPage({ viewport: { width: columns * 250 + 10, height: 400 } });
  await sheet.goto(pathToFileURL(join(here, 'frames.html')).href); // A file page may show file images.
  await sheet.setContent(`<body style="margin:10px;display:grid;grid-template-columns:repeat(${columns},240px);gap:10px;font:600 13px sans-serif;background:#ddd">${
    files.map(([id, file]) => `<div>${id}<img src="${pathToFileURL(file).href}" width="240"></div>`).join('')}</body>`);
  await sheet.waitForFunction(() => [...document.images].every((i) => i.complete && i.naturalWidth > 0));
  await sheet.screenshot({ path: join(out, '..', 'contact-sheet.png'), fullPage: true });
}
await browser.close();
if (problems.length) { console.error(problems.join('\n')); process.exit(1); }
