// Draws docs/design/stories-page-preflight/*.png: the Stories page of #792.
// node tools/design/stories_page_preflight.cjs   (needs Playwright with Chromium; no network)
const fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const root = path.join(__dirname, '../..'), out = path.join(root, 'docs/design/stories-page-preflight');
const data = (file, type) => `data:${type};base64,${fs.readFileSync(path.join(root, file)).toString('base64')}`;
const jpg = (file) => data(file, 'image/jpeg');
const T = 'docs/design/trash-1-preflight/photos/', S = 'docs/design/scene-search-248/photos/', W = 'docs/design/world-start-1777/photos/';
const portraits = data('docs/design/table1-preflight/source/portraits.png', 'image/png');
// The portrait sheet has six invented people across and eight evenings down.
const face = (person, row) => `background-image:url(${portraits});background-size:600% 800%;background-position:${person * 20}% ${row * 100 / 7}%`;
const photo = (file, at = '50% 50%') => `background-image:url(${jpg(file)});background-size:cover;background-position:${at}`;

const hero = { title: 'Years ago this week', line: '2019 to 2025', art: photo(W + 'picsum-29.jpg', '50% 60%') };
const bands = [
  ['People', [
    ['Ada', '2018 to 2026', face(0, 7)], ['Ada and Ben', '2020 to 2026', photo(S + 'p129.jpg', '60% 40%')],
    ['Noor’s first photos', 'September to December 2026', face(4, 6)], ['Piet', '2016 to 2025', face(3, 7)]]],
  ['Trips and places', [
    ['2 – 9 May 2024', '8 days, 5 stops, 212 photos', photo(T + 'santorini.jpg', '35% 50%')],
    ['The same place again', '5 visits, 2019 to 2025', photo(T + 'p77.jpg')],
    ['11 – 14 October 2025', '4 days, 3 stops, 96 photos', photo(W + 'picsum-164.jpg', '30% 50%')]]],
  ['Days and years', [
    ['2026', 'January to December', photo(T + 'p103.jpg', '55% 50%')],
    ['Earlier winters', '2019 to 2025', photo(W + 'picsum-235.jpg')],
    ['Saturday 14 June', '2025, 61 photos', photo(T + 'p1080.jpg')]]],
  ['Themes', [
    ['Dogs', '2021 to 2026', photo(S + 'p237.jpg')], ['Waterfalls', '2019 to 2024', photo(T + 's-falls.jpg', '30% 50%')],
    ['Videos from 2024', '18 videos', photo(T + 's-steps.jpg')]]],
];

const css = `
@font-face{font-family:FD;src:url(${data('app/src/main/res/font/funnel_display.ttf', 'font/ttf')});font-weight:300 800}
@font-face{font-family:FS;src:url(${data('app/src/main/res/font/funnel_sans.ttf', 'font/ttf')});font-weight:300 800}
*{box-sizing:border-box;margin:0}
body{--s:1;--ground:#FBFBF8;--rule:#E3E4EC;--ink:#0E1030;--ink2:#5A5F7A;--brand:#2639C9;--fill:#2639C9;--field:#F2F3F8;
  width:384px;height:832px;overflow:hidden;background:var(--ground);color:var(--ink);font-family:FS;position:relative}
body.dark{--ground:#000;--rule:#24263A;--ink:#F2F3F8;--ink2:#9AA0B8;--brand:#8C9BFF;--fill:#3448E0;--field:#16182A}
.status{position:absolute;inset:0 0 auto;height:29px;background:var(--ground);z-index:3;font:600 13px/29px FS;padding:2px 24px;display:flex;justify-content:space-between}
.page{position:absolute;inset:29px 0 0}
.bar{height:48px;display:flex;justify-content:space-between;align-items:center;padding:0 8px}
.key{width:48px;height:48px;display:grid;place-items:center}
h1{font:700 calc(52px*var(--s))/calc(54px*var(--s)) FD;letter-spacing:-.045em;margin:6px 20px 0}
.rule{height:1px;background:var(--rule);margin:14px 20px 0}
.order{margin:0 20px;height:48px;display:flex;align-items:center;gap:6px;font:500 calc(14px*var(--s))/1.3 FS;color:var(--ink2)}
.art{border-radius:4px;background-color:var(--rule);background-repeat:no-repeat}
.hero{margin:0 20px}.hero .art{height:228px}
.hero h2{font:700 calc(32px*var(--s))/calc(36px*var(--s)) FD;letter-spacing:-.045em;margin-top:12px}
.wide .hero{display:grid;grid-template-columns:300px 1fr;column-gap:20px;align-content:start}
.wide .hero{grid-template-rows:auto auto 1fr}.wide .hero .art{height:200px;grid-row:1/4}.wide .hero h2{margin-top:0}
.line{font:400 calc(14px*var(--s))/calc(19px*var(--s)) FS;color:var(--ink2);margin-top:2px}
h3{font:600 calc(18px*var(--s))/calc(24px*var(--s)) FD;margin:28px 20px 10px}
.row{display:flex;gap:8px;padding:0 20px;width:max-content}
.tile{width:var(--w,144px)}.tile .art{height:var(--h,180px)}
.tile b{display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;font:600 calc(14px*var(--s))/calc(19px*var(--s)) FS;margin-top:8px}
.tile .line{font-size:calc(12.5px*var(--s));line-height:calc(17px*var(--s))}
.grid{display:grid;grid-template-columns:1fr 1fr;gap:20px 8px;padding:0 20px;--w:auto;--h:200px}
.slab{position:absolute;left:50%;bottom:28px;transform:translateX(-50%);height:56px;border-radius:28px;background:var(--fill);color:#fff;display:flex;align-items:center;padding:4px;font:600 14px FS;z-index:3;white-space:nowrap}
.slab span{padding:0 18px 0 26px}.slab .on{background:#fff;color:#2639C9;border-radius:24px;height:48px;display:grid;place-items:center;padding:0 20px;margin-right:2px}
.slab .key{background:#fff;border-radius:24px}
.big .slab{height:110px;width:252px;flex-wrap:wrap;justify-content:center;align-content:center;border-radius:28px;font-size:26px;gap:2px}
.big .slab span{width:100%;text-align:center;padding:0;line-height:50px}.big .slab .on{padding:0 16px;height:50px}.big .slab .key{height:50px}
.field{margin:8px 12px 0;height:calc(40px + 16px*var(--s));border-radius:28px;background:var(--field);display:flex;align-items:center;font:400 calc(16px*var(--s)) FS}
.field span{flex:1}.field i{display:inline-block;width:2px;height:1.2em;background:var(--brand);margin-left:2px;vertical-align:-.2em}
.chips{display:flex;gap:8px;padding:12px 20px 0;font:500 14px FS}.chips b{font-weight:600;background:var(--field);border-radius:8px;padding:9px 16px}
.chips em{font-style:normal;color:var(--ink2);border:1px solid var(--rule);border-radius:8px;padding:8px 16px}
.none{text-align:center;font:600 18px/24px FD;padding-top:56px}
.keys{position:absolute;inset:auto 0 0;height:300px;background:var(--rule);z-index:4;padding:44px 4px 0;display:grid;gap:8px;align-content:start}
.keys div{display:flex;gap:5px;justify-content:center}.keys b{height:46px;flex:0 1 33px;border-radius:6px;background:var(--ground);display:grid;place-items:center;font:400 19px FS}
.keys .w{flex:0 1 50px;font-size:14px}.keys .sp{flex:0 1 190px}.keys .go{background:var(--fill)}
.nav{position:absolute;bottom:8px;left:50%;width:118px;height:4px;margin-left:-59px;border-radius:2px;background:var(--ink);z-index:3}`;
const icon = (d, c = 'currentColor') => `<svg width="24" height="24" fill="none" stroke="${c}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${d}</svg>`;
const back = icon('<path d="M21 12H3m7-7-7 7 7 7"/>'), search = (c) => icon('<circle cx="10.5" cy="10.5" r="6.5"/><path d="m15.5 15.5 5 5"/>', c);
const tile = ([title, line, art]) => `<div class="tile"><div class="art" style='${art}'></div><b>${title}</b><p class="line">${line}</p></div>`;
const heroHtml = `<div class="hero"><div class="art" style='${hero.art}'></div><h2>${hero.title}</h2><p class="line">${hero.line}</p><i></i></div>`;
const bandHtml = (list, shift = {}) => list.map(([name, tiles]) =>
  `<h3>${name}</h3><div class="row" style="margin-left:-${shift[name] || 0}px">${tiles.map(tile).join('')}</div>`).join('');
const slim = `<div class="bar" style="justify-content:flex-start"><div class="key">${back}</div><b style="font:600 20px FD;flex:1">Stories</b><div class="key">${search()}</div></div>
  <div class="order">Suggested<svg width="16" height="16" fill="none" stroke="currentColor" stroke-width="2"><path d="m3 6 5 5 5-5"/></svg></div>`;
const head = (order) => `<div class="bar"><div class="key">${back}</div><div class="key">${search()}</div></div><h1>Stories</h1><div class="rule"></div>
  <div class="order">${order}<svg width="16" height="16" fill="none" stroke="currentColor" stroke-width="2"><path d="m3 6 5 5 5-5"/></svg></div>`;
const cross = icon('<path d="m6 6 12 12M18 6 6 18"/>');
const searching = (words, line) => `<div class="field"><div class="key">${back}</div><span>${words}<i></i></span><div class="key">${cross}</div></div>
  <div class="chips"><b>This screen</b><em>Whole library</em></div>` + (line ? `<div class="order">Relevance<svg width="16" height="16" fill="none" stroke="currentColor" stroke-width="2"><path d="m3 6 5 5 5-5"/></svg></div>
  <p class="line" style="margin:0 20px 10px">${line}</p>` : '');
const keyboard = '<div class="keys">' + ['qwertyuiop', 'asdfghjkl', 'zxcvbnm'].map((row, i) =>
  `<div>${i === 2 ? '<b class="w">⇧</b>' : ''}${[...row].map((c) => `<b>${c}</b>`).join('')}${i === 2 ? '<b class="w">⌫</b>' : ''}</div>`).join('') +
  `<div><b class="w">?123</b><b>,</b><b class="sp"></b><b>.</b><b class="w go">${search('#fff')}</b></div></div>`;
const own = ['Your stories', [['Our garden', '24 photos', photo(T + 'p106.jpg')], ['Coffee places', '31 photos', photo(T + 'p1060.jpg')]]];
const all = bands.flatMap(([, tiles]) => tiles);
const frames = {
  '01-light': { body: head('Suggested') + heroHtml + bandHtml(bands) },
  '02-further-down': { body: head('Suggested') + heroHtml + bandHtml(bands, { 'Trips and places': 96 }), top: 660 },
  '03-dark': { dark: true, body: head('Suggested') + heroHtml + bandHtml(bands) },
  '04-large-text': { scale: 2, body: head('Suggested') + heroHtml + bandHtml(bands), top: 250 },
  '05-few': { body: head('Suggested') + heroHtml + `<div style="height:24px"></div><div class="grid">${[all[0], all[8]].map(tile).join('')}</div>` },
  '06-by-date': { body: head('Date taken, newest first') + `<div class="grid">${[all[7], all[2], all[6], all[9], all[4], all[1]].map(tile).join('')}</div>` },
  '08-last-row': { body: head('Suggested') + heroHtml + bandHtml([...bands, own]), end: 96 },
  '09-last-row-large-text': { scale: 2, body: head('Suggested') + heroHtml + bandHtml([...bands, own]), end: 150 },
  '10-search': { keys: true, body: searching('dogs', '1 story, best match first') + `<div class="grid">${tile(all[10])}</div>` },
  '11-search-nothing': { keys: true, body: searching('sailing') + '<p class="none">No matching stories</p>' },
  '07-landscape': { wide: true, body: slim + heroHtml + bandHtml(bands), top: 0 },
};
(async () => {
  fs.mkdirSync(out, { recursive: true });
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 384, height: 832 }, deviceScaleFactor: 2.8125 });
  for (const [name, f] of Object.entries(frames)) {
    const s = f.scale || 1;
    await page.setViewportSize(f.wide ? { width: 832, height: 384 } : { width: 384, height: 832 });
    await page.setContent(`<style>${css}</style><body class="${f.dark ? 'dark' : ''}${f.wide ? 'wide' : ''}${s > 1 ? 'big' : ''}" style="--s:${s};${s > 1 ? '--w:240px;--h:240px' : ''}${f.wide ? 'width:832px;height:384px' : ''}">
      <div class="status"><i style="font-style:normal">9:41</i></div><div class="page" style="top:${29 - (f.top || 0)}px">${f.body}</div>
      <div class="slab"><span>Pictures</span><div class="on">Collections</div><div class="key">${search('#2639C9')}</div></div>${f.keys ? keyboard : ''}<div class="nav"></div>`);
    // The end of the page: the last row stands clear of the slab, its margins and the gesture bar.
    if (f.end) await page.evaluate((room) => { const p = document.querySelector('.page'); p.style.top = `${832 - room - p.scrollHeight}px`; p.style.bottom = 'auto'; }, f.end + 16);
    await page.evaluate(() => document.fonts.ready);
    await page.screenshot({ path: path.join(out, name + '.png') });
  }
  await browser.close();
})();
