// Draws the frames of #1198 with the app's own fonts, colours and sizes. Design evidence, not app output.
//   NODE_PATH=$(npm root -g) node docs/design/DNA_B1_PREFLIGHT/generate.js [state]
// Needs Playwright with Chromium. Every number on a frame is counted from the fixture below.
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const assert = require('node:assert/strict')
const {createHash} = require('node:crypto')
const {pathToFileURL} = require('node:url')
const {chromium} = require('playwright')

const root = path.resolve(__dirname, '../../..')
const out = path.join(__dirname, 'frames')
const only = process.argv[2]
const ROUND = 200 // PhotoDnaBulkPlan.ROUND_LIMIT

// ---------------------------------------------------------------- fixture
const stock = Object.fromEntries([235, 49, 1011, 116, 164, 287, 244, 10, 308, 188, 28, 177, 823, 399].map(id => {
  const dir = ['one14-fold-frames', 'one14a-identity-frames', 'world-start-1777']
    .find(d => fs.existsSync(path.join(root, 'docs/design', d, 'photos', `picsum-${id}.jpg`)))
  assert(dir, `stock photo ${id}`)
  return [id, `docs/design/${dir}/photos/picsum-${id}.jpg`]
}))
const ids = [235, 49, 1011, 116, 164, 287, 244, 10, 308, 188, 28, 177, 823, 399]
const two = n => String(n).padStart(2, '0')

/** [copies]: members in all; [favourites]: which of them are protected. All members have the same bytes. */
function group(n, copies, kb, favourites = []) {
  const day = `2026${two(12 - n % 12)}${two(1 + n * 7 % 28)}_${two(8 + (n + 3) % 12)}${two((n * 13 + 24) % 60)}${two((n * 29 + 51) % 60)}`
  const members = Array.from({length: copies}, (_, i) => ({
    uri: `g${n}/${i}`, name: `${day}${i ? `(${i})` : ''}.jpg`, bytes: kb * 1000, protected: favourites.includes(i)
  }))
  return {key: `g${n}`, photo: ids[n % ids.length], members}
}
/** CurationReviewPlan: a protected copy is suggested before an ordinary one. Biggest gain first. */
const suggested = g => (g.members.find(m => m.protected) ?? g.members[0]).uri
/** PhotoDnaBulkPlan.freeze, with the left-out copies the build adds (goal lead, comment 8299270710). */
function freeze(groups, {keepers = {}, leftOut = []} = {}) {
  const rows = groups.map(g => {
    const keeper = keepers[g.key] ?? suggested(g)
    const free = g.members.filter(m => m.uri !== keeper && !m.protected)
    return {...g, keeper, free,
      go: free.filter(m => !leftOut.includes(m.uri)),
      left: free.filter(m => leftOut.includes(m.uri)),
      kept: g.members.filter(m => m.protected && m.uri !== keeper)}
  })
  const listed = rows.filter(r => r.free.length)
  const go = listed.flatMap(r => r.go)
  assert.equal(new Set(go.map(m => m.uri)).size, go.length)
  return {rows, listed, go, bytes: sum(go), kept: listed.flatMap(r => r.kept).length, whole: rows.length - listed.length}
}
const sum = files => files.reduce((n, m) => n + m.bytes, 0)
const gain = g => sum(g.members.filter(m => !m.protected && m.uri !== suggested(g)))

const order = groups => groups.sort((a, b) => gain(b) - gain(a) || (a.key < b.key ? -1 : 1))
const library = order([
  group(0, 41, 3200, [0, 3]),                                     // 1 kept, 1 more protected, 39 go
  ...Array.from({length: 85}, (_, i) => group(i + 1, 3, 3700 + i * 53 % 1900)),
  ...Array.from({length: 39}, (_, i) => group(i + 86, 2, 4100 + i * 71 % 2300)),
  group(125, 2, 4700, [0, 1])                                     // every copy protected
])
const full = freeze(library)
assert.deepEqual([library.length, full.listed.length, full.go.length, full.kept], [126, 125, 248, 1])
const big = library.find(g => g.key === 'g0')
const firstPair = library.find(g => g.members.length === 3)
const rounds = full.go.length > ROUND ? [full.go.slice(0, ROUND), full.go.slice(ROUND)] : [full.go]
assert.deepEqual(rounds.map(r => r.length), [200, 48])
const without = gone => order(library.map(g => ({...g, members: g.members.filter(m => !gone.includes(m))})).filter(g => g.members.length > 1))
const after200 = freeze(without(rounds[0])), after248 = freeze(without(rounds[1].concat(rounds[0])))
assert.equal(after200.go.length, 48)
assert.equal(after248.go.length, 0)
const some = freeze(Array.from({length: 18}, (_, i) => group(i + 20, i < 13 ? 3 : 2, 3100 + i * 90)))
const few = freeze([group(4, 3, 4800), group(7, 2, 3900), group(1, 2, 3600)])
const one = freeze([group(4, 2, 8400)])
const chosen = freeze(library, {keepers: {g0: big.members[2].uri}})
const fewer = freeze(library, {leftOut: [firstPair.members[2].uri]})
const nothing = freeze([group(4, 3, 4800)], {leftOut: ['g4/1', 'g4/2']})
assert.equal(chosen.go.length, 247)       // both favourites stay protected
assert.equal(fewer.go.length, 247)
assert.equal(nothing.go.length, 0)
const unknown = rounds[1].slice(30)       // 30 of the last 48 seen in Trash, 18 not readable

// ---------------------------------------------------------------- words
const num = n => n.toLocaleString('en-GB')
const count = (n, a, b) => `${num(n)} ${n === 1 ? a : b}`
/** cleanupSize() of CleanupCopy.kt. */
function size(bytes) {
  const kb = Math.ceil(bytes / 1000)
  if (kb < 1000) return `${kb}\u00a0KB`
  let value = bytes / 1e6, unit = 0
  while (true) {
    const shown = value < 100 ? Math.round(value * 10) / 10 : Math.round(value)
    if (shown < 1000) return `${value < 100 ? value.toFixed(1) : Math.round(value)}\u00a0${['MB', 'GB'][unit]}`
    value /= 1000; unit++
  }
}
const ACTION = 'Clear all duplicates', MOVE = 'Move to Trash'

// ---------------------------------------------------------------- parts
const icon = {
  back: '<path d="M20 11H7.8l5.6-5.6L12 4l-8 8 8 8 1.4-1.4L7.8 13H20z"/>',
  down: '<path d="M7.4 8.6 12 13.2l4.6-4.6L18 10l-6 6-6-6z"/>',
  up: '<path d="M7.4 15.4 12 10.8l4.6 4.6L18 14l-6-6-6 6z"/>',
  check: '<path d="M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4z"/>',
  keep: '<path d="M17 3H7a2 2 0 0 0-2 2v16l7-3 7 3V5a2 2 0 0 0-2-2z"/>',
  shield: '<path d="M12 1 3 5v6c0 5.6 3.8 10.7 9 12 5.2-1.3 9-6.4 9-12V5zm0 2.2 7 3.1V11c0 4.5-3 8.7-7 9.9-4-1.2-7-5.4-7-9.9V6.3z"/>',
  search: '<path d="M15.5 14h-.8l-.3-.3a6.5 6.5 0 1 0-.7.7l.3.3v.8l5 5 1.5-1.5zm-6 0a4.5 4.5 0 1 1 0-9 4.5 4.5 0 0 1 0 9z"/>'
}
const svg = (name, px, cls = '') => `<svg class="${cls}" width="${px}" height="${px}" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">${icon[name]}</svg>`
const img = (id, cls = '') => `<img class="${cls}" src="${pathToFileURL(path.join(root, stock[id]))}" alt="">`
const text = (cls, s, tag = 'p') => `<${tag} class="${cls}">${s}</${tag}>`
const primary = (s, off) => `<button class="primary"${off ? ' disabled' : ''}>${s}</button>`
const plain = s => `<button class="plain">${s}</button>`

/** The tile of the Exact copies page. The corner leaves a copy out; the name keeps that one. */
function tile(g, m, review, keeper = g.keeper, going = []) {
  const kept = m.uri === keeper, going1 = going.includes(m), free = !kept && !m.protected
  const mark = free ? (going1 ? `<b class="sphere">${svg('check', 15)}</b>` : '<b class="ring"></b>')
    : review ? `<b class="stay">${svg(kept ? 'keep' : 'shield', 15)}</b>` : ''
  const state = kept ? 'Keep' : m.protected ? 'Protected' : going1 ? 'Selected' : ' '
  return `<div class="tile"><div class="shot">${img(g.photo)}<span class="corner" ${free ? 'data-target role="checkbox"' : 'data-mark'}
    aria-label="${free ? `Select ${m.name}` : `${m.name}, ${kept ? 'kept' : 'protected'}`}"${free ? ` aria-checked="${going1}"` : ''}>${mark}</span></div>
    <div class="name" data-target aria-label="Keep ${m.name}">${text('body ink', m.name.replace('_', '_<wbr>').replace('(', '<wbr>('))}${text('body ink strong', state)}</div></div>`
}
const tiles = (g, review, going) => g.members.length <= 2
  ? `<div class="pair">${g.members.map(m => tile(g, m, review, g.keeper, going)).join('')}</div>`
  : `<div class="strip" data-strip>${g.members.map(m => tile(g, m, review, g.keeper, going)).join('')}</div>`

/** The Exact copies page as it is on main, with the new lines under its headline. */
function page(plan, {soFar = '', access = ''} = {}) {
  const s = soFar && ' so far'
  const groups = plan.rows.length > 1 || soFar ? text('body', count(plan.rows.length, 'group', 'groups') + s) : ''
  const lead = plan.go.length
    ? text('figure', `${count(plan.go.length, 'extra copy', 'extra copies')}${s}, ${size(plan.bytes)}`, 'h2') + `<div data-see>${primary(ACTION)}</div>`
    : plan.rows.length ? text('figure', 'Nothing to clear', 'h2') + text('body', 'Every copy here is one you keep or one that is protected.') : ''
  return {title: 'Exact copies', slab: true, body: !plan.rows.length ? text('line', 'No exact copies', 'h2')
    : `${access ? text('line tight', access, 'h2') : ''}${groups}<section class="lead">${lead}</section><hr>` +
      plan.rows.slice(0, 3).map(g => `<section class="group">${text('line', `${count(g.members.length, 'copy', 'copies')}, ${gain(g) ? `up to ${size(gain(g))} to free` : 'nothing to clear'}`, 'h2')}
        ${tiles(g, false, [])}<div class="acts">${primary('Review selected…', true)}${plain('Keep or delete, one by one')}</div></section>`).join('')}
}

function row(r, open) {
  const slivers = Math.min(r.members.length - 1, 2)
  const lines = ['Keeps this one', r.kept.length && count(r.kept.length, 'protected copy stays', 'protected copies stay'),
    r.left.length && count(r.left.length, 'copy left out', 'copies left out')].filter(Boolean)
  return `<section class="set"><div class="row" role="button" aria-expanded="${!!open}" data-target>
    <div class="stack"><div class="front">${img(r.photo)}<b class="stay">${svg('keep', 13)}</b></div>${'<i></i>'.repeat(slivers).replaceAll('<i></i>', `<i>${img(r.photo)}</i>`)}</div>
    <div class="say">${text('tool', r.go.length ? `${count(r.go.length, 'copy goes', 'copies go')} to Trash` : 'Nothing goes to Trash', 'h3')}${lines.map(l => text('body', l)).join('')}</div>
    ${svg(open ? 'up' : 'down', 24, 'chev')}</div>${open ? tiles(r, true, r.go) : ''}<hr></section>`
}
function review(plan, {open = '', soFar = false, seeEnd = false} = {}) {
  const android = Math.ceil(plan.go.length / ROUND)
  const notes = [plan.kept ? `Keeps one of each, and ${count(plan.kept, 'protected copy', 'protected copies')}.` : 'Keeps one of each.',
    soFar && 'Some files are not checked yet, so there can be more copies.',
    android > 1 && `Android will ask ${android === 2 ? 'twice' : `${android} times`}.`].filter(Boolean)
  return {title: ACTION, seeEnd,
    body: `<section class="notes">${notes.map(n => text('body', n)).join('')}</section><hr>${plan.listed.map(r => row(r, r.key === open)).join('')}` +
      (plan.whole ? `<div data-last>${text('body foot', `${count(plan.whole, 'more group stays as it is. Its', 'more groups stay as they are. Their')} copies are all protected.`)}</div>` : ''),
    bar: text('total', plan.go.length ? `${count(plan.go.length, 'file goes', 'files go')} to Trash, ${size(plan.bytes)}` : 'No files chosen') + `<div class="two">${plain('Cancel')}${primary(MOVE, !plan.go.length)}</div>`}
}
const photosOf = (files, not = []) => [...new Set(files.map(m => library.find(g => g.members.includes(m)).photo))].filter(id => !not.includes(id)).slice(0, 3)
const contact = (files, not) => `<div class="contact">${photosOf(files, not).map(id => img(id)).join('')}</div>`
function working(progress, words) {
  const a = Math.PI * (1 + progress), x = 24 + 17 * Math.cos(a), y = 32.5 + 17 * Math.sin(a)
  return `<div class="working"><svg width="48" height="48" viewBox="0 0 48 48"><path d="M7 32.5a17 17 0 0 1 34 0" fill="none" stroke="var(--rule)" stroke-width="2" stroke-linecap="round"/><circle cx="${x}" cy="${y}" r="7" fill="var(--fill)"/></svg>${text('body', words)}</div>`
}
function result(title, moved, parts, buttons) {
  return {title, body: contact(moved) + parts.join(''), bar: `<div class="two">${buttons}</div>`}
}
const rest = (files, heading, why) => `<section class="rest"><hr>${text('tool', heading, 'h2')}${text('body', why)}${contact(files, photosOf(rounds[0]))}</section>`
const broken = library.find(g => g.members.includes(rounds[1][4]))
const allMembers = full.listed.flatMap(g => g.members).length

// ---------------------------------------------------------------- states
const states = {
  populated: [() => page(full), 'Exact copies with the new action. Back to Clean up.'],
  single: [() => page(one), 'One group. No group count, as on main.'],
  partial: [() => page(some, {soFar: true}), 'Files wait for another look, so every count says so far.'],
  limited: [() => page(few, {access: 'Selected access only'}), 'Atlas sees only the photos somebody chose. Same words as on Clean up.'],
  empty: [() => page(freeze([])), 'No copies at all. The line that is on main.'],
  'all-protected': [() => page(after248), 'Copies, but none that may go. No button. Also where Done leads after everything moved.'],
  review: [() => review(full, {seeEnd: true}), 'Every group once. The total and both buttons stay in view.'],
  'review-partial': [() => review(some, {soFar: true}), 'The same review while files are still waiting.'],
  expanded: [() => review(full, {open: 'g0'}), 'The large group open: kept, protected, selected. The strip moves sideways.', {strip: 99}],
  'changed-keeper': [() => review(chosen, {open: 'g0'}), 'Another copy is kept. Both favourites stay protected, so 247 files go.', {strip: 1}],
  'left-out': [() => review(fewer, {open: firstPair.key}), 'One sphere tapped off. 247 files go.', {strip: 99}],
  'all-left-out': [() => review(nothing, {open: 'g4'}), 'Nothing chosen: Move to Trash is off.', {strip: 99}],
  checking: [() => ({title: ACTION, body: contact(full.go) + working(.37, `Checking the files again, 140 of ${num(allMembers)}`) + text('body foot', 'Nothing has moved yet.'),
    bar: `<div class="two">${plain('Cancel')}</div>`}), 'Before the first question of Android. Back is Cancel.'],
  between: [() => ({title: '200 of 248 in Trash', body: contact(rounds[0]) + working(.5, 'Checking the last 48 files. Then Android asks again.'),
    bar: `<div class="two">${plain('Stop')}</div>`}), 'The first 200 are seen in Trash. Back is Stop.'],
  'cancelled-first': [() => result('Nothing moved', full.go, [text('body foot', 'You cancelled when Android asked. All 248 files are still in Pictures.')], primary('Done')), 'No to the first question. Done to Exact copies, same place.'],
  'cancelled-second': [() => result('200 of 248 in Trash', rounds[0], [rest(rounds[1], '48 files did not move', 'You cancelled the second time Android asked.')], primary('Done')), 'No to the second question. What moved stays moved.'],
  'check-failed-first': [() => result('Nothing moved', full.go, [text('body foot', `${broken.members[0].name} changed after you looked at it, so Atlas stopped. All 248 files are still in Pictures.`)], primary('Done')), 'A file changed before the first question.'],
  'check-failed-later': [() => result('200 of 248 in Trash', rounds[0], [`<section class="rest"><hr>${text('tool', '48 files did not move', 'h2')}${text('body', `${broken.members[0].name} is a copy to keep, and it changed after you looked at it. Atlas stopped before Android asked again.`)}<div class="contact one">${img(broken.photo)}</div></section>`], primary('Done')), 'The second check fails. The photo that changed is shown.'],
  unknown: [() => result('230 of 248 in Trash', rounds[0], [rest(unknown, '18 files are uncertain', 'Android did not say where they are. Look in Trash before you clear more.')], plain('Open Trash') + primary('Done')), 'Trash was read back: 230 seen, 18 not. Atlas asks nothing more.'],
  complete: [() => result('248 files in Trash', full.go, [text('body foot', 'One of each is still in Pictures. You can restore the rest from Trash.')], primary('Done')), 'All seen in Trash. Done to the page without extra copies.'],
  returned: [() => page(after200), 'Exact copies after Done on a stop: the 48 files that are left.']
}

// ---------------------------------------------------------------- look
/** Android 14, FontScaleConverterFactory, table for 2.0. https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/core/java/android/content/res/FontScaleConverterFactory.java */
const sp = [8, 10, 12, 14, 18, 20, 24, 30, 100], dp = [16, 20, 24, 26, 30, 34, 36, 38, 100]
function scaled(n, font) {
  if (font === 100) return n
  const i = sp.findIndex(v => n <= v)
  return sp[i] === n ? dp[i] : dp[i - 1] + (n - sp[i - 1]) * (dp[i] - dp[i - 1]) / (sp[i] - sp[i - 1])
}
const themes = { // AtlasTokens.Colors
  light: {paper: '#FBFBF8', surface: '#F2F3F8', ink: '#0E1030', muted: '#5A5F7A', rule: '#E3E4EC', fill: '#2639C9'},
  dark: {paper: '#000000', surface: '#14152A', ink: '#F2F3F8', muted: '#9AA0B8', rule: '#24263A', fill: '#3448E0'}
}
function css(theme, font, wide) {
  const type = (px, line) => `font-size:${scaled(px, font)}px;line-height:${scaled(px, font) * line / px}px;`
  const tileW = Math.min(290, (wide ? 832 : 384) * .43), tileH = wide ? 126 : 172
  return `@font-face{font-family:FS;src:url(${pathToFileURL(path.join(root, 'app/src/main/res/font/funnel_sans.ttf'))});font-weight:300 800}
@font-face{font-family:FD;src:url(${pathToFileURL(path.join(root, 'app/src/main/res/font/funnel_display.ttf'))});font-weight:300 800}
:root{${Object.entries(themes[theme]).map(([k, v]) => `--${k}:${v}`).join(';')}}
*{box-sizing:border-box;margin:0;padding:0}html,body{width:${wide ? 832 : 384}px;height:${wide ? 384 : 832}px;overflow:hidden;background:var(--paper);color:var(--ink)}
body{font-family:FS;display:flex;flex-direction:column;position:relative${wide ? ';padding:0 36px' : ''}}
.status{height:36px;flex:none;display:flex;justify-content:space-between;align-items:center;padding:0 20px;font:600 13px FS}
.head{min-height:56px;flex:none;display:flex;align-items:center;gap:4px;padding:0 4px}.head span{width:48px;height:48px;display:grid;place-items:center;flex:none}
.head p{font-family:FD;font-weight:700;letter-spacing:-.03em;${type(20, 26)}}.headrule{margin:0 16px;height:1px;flex:none}
main{flex:1;min-height:0;overflow:hidden;position:relative}main>.in{padding-bottom:${28}px}main.slabbed>.in{padding-bottom:124px}
h1{font-family:FD;font-weight:700;letter-spacing:-.045em;padding:8px 16px 10px;${type(32, 36)}}
hr{border:0;height:1px;background:var(--rule);margin:0 16px}
.body,.figure,.line,.tool,.total{padding:0 16px}.body{color:var(--muted);${type(15, 22)}}.ink{color:var(--ink)}.strong{font-weight:600}
.figure{font-family:FD;font-weight:500;${type(22, 28)}}.line,.tool{font-weight:600;${type(18, 24)}text-wrap:balance}.line{padding-top:16px;padding-bottom:14px}.tight{padding:0 16px 4px}
.lead{padding:10px 0 12px}.lead .primary{margin:12px 16px 0;width:calc(100% - 32px)}.lead .body{padding-top:4px}
.in.short .lead{padding-top:4px}
button{font-family:FS;font-weight:600;${type(14, 20)}min-height:48px;padding:12px 24px;border:0;border-radius:24px;background:none;color:var(--ink);text-wrap:balance}
.primary{background:var(--fill);color:#fff}.primary:disabled{background:color-mix(in srgb,var(--ink) 12%,transparent);color:color-mix(in srgb,var(--ink) 38%,transparent)}
.pair,.strip{display:flex;gap:2px;padding:0 16px}.strip{overflow:hidden}.pair .tile{flex:1;max-width:290px}.strip .tile{width:${tileW}px;flex:none}.strip .tile:last-child{margin-right:16px}
.shot{position:relative;height:${tileH}px}img{display:block;width:100%;height:100%;object-fit:cover;border-radius:4px}
.corner{position:absolute;right:0;top:0;width:48px;height:48px;display:grid;place-items:center}
.sphere,.ring,.stay{width:24px;height:24px;border-radius:50%;display:grid;place-items:center;color:#fff}
.sphere{background:var(--fill);border:2px solid #fff}.ring{background:#00000047;border:2px solid #fff}.stay{background:#000000b3}
.name{min-height:48px;padding:8px 4px 4px 0}.name .body{padding:0;overflow-wrap:anywhere;min-height:${scaled(15, font) * 22 / 15}px}.name .strong{font-weight:600}
.acts{padding:12px 16px 20px;display:flex;flex-direction:column;gap:12px}.acts button{width:100%}
.notes{padding-bottom:14px}.in.short .notes{padding-top:0}
.row{display:flex;align-items:center;gap:14px;padding:14px 16px;min-height:100px}.stack{display:flex;gap:2px;flex:none}.front{width:96px;height:72px;position:relative}
.front .stay{position:absolute;left:6px;bottom:6px;width:22px;height:22px}.stack i{width:9px;height:72px;overflow:hidden;border-radius:3px}.stack i img{width:96px;border-radius:0}
.say{flex:1;min-width:0}.say p,.say h3{padding:0}.say .tool{text-wrap:wrap}.chev{color:var(--muted);flex:none}.set .strip,.set .pair{padding-bottom:12px}
.foot{padding-top:14px;text-wrap:pretty}
.contact{display:flex;gap:2px;height:${wide ? 104 : 156}px;margin:4px 16px 0}.contact img{flex:1 1 0;min-width:0}.contact img:first-child{flex:1.5 1 0}${wide ? '.contact{max-width:520px}' : ''}
.one{max-width:${wide ? 200 : 232}px}.rest{padding-top:20px}.rest .tool{padding-top:16px}.rest .body{padding:2px 16px 10px;text-wrap:pretty}
.working{display:flex;align-items:center;gap:10px;min-height:48px;padding:0 16px;margin-top:10px}.working svg{flex:none}.working .body{padding:0}
.bar{flex:none;background:var(--paper);border-top:1px solid var(--rule);padding:10px 16px 34px;${wide ? 'display:flex;align-items:center;gap:8px 20px;padding-bottom:30px' : ''}}
.total{font-weight:600;padding:2px 0 10px;${type(15, 22)}${wide ? 'flex:1;padding:0;' : ''}}.two{display:flex;gap:8px;${wide ? 'flex:0 0 auto;margin-left:auto' : ''}}
.two .primary{flex:1;${wide ? 'min-width:220px' : ''}}.two .plain:only-child{flex:1}.two .plain{padding:12px 18px}
.gesture{position:absolute;bottom:9px;left:50%;margin-left:-60px;width:120px;height:4px;border-radius:2px;background:var(--muted)}
.nav{position:absolute;left:12px;right:12px;bottom:36px;display:flex;justify-content:center;pointer-events:none}
.nav div{background:var(--fill);color:#fff;border-radius:24px;padding:4px;display:flex;flex-wrap:wrap;justify-content:center;gap:2px;font-weight:600;${type(14, 20)}}
.nav span{min-height:48px;min-width:48px;border-radius:26px;padding:6px 20px;display:grid;place-items:center}.nav .on{background:#fff;color:var(--fill)}.nav .find{width:48px;padding:0;border-radius:50%}`
}
const status = '<div class="status"><span>9:41</span><svg width="44" height="12" viewBox="0 0 44 12" fill="currentColor"><path d="M0 9h3v3H0zM5 6h3v6H5zM10 3h3v9h-3zM15 0h3v12h-3zM23 1h17a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H23a2 2 0 0 1-2-2V3a2 2 0 0 1 2-2zM42.500 4h1.500v4h-1.500z"/></svg></div>'
const html = (s, theme, font, wide) => `<!doctype html><html lang="en"><meta charset="utf-8"><style>${css(theme, font, wide)}</style><body>${status}
<div class="head"><span data-target aria-label="Back">${svg('back', 24)}</span><p class="bartitle">${wide ? s.title : ''}</p></div><div class="headrule"></div>
<main class="${s.slab ? 'slabbed' : ''}"><div class="in${wide ? ' short' : ''}">${wide ? '<div style="height:12px"></div>' : `<h1>${s.title}</h1>`}${s.body}</div></main>
${s.bar ? `<div class="bar">${s.bar}</div>` : ''}${s.slab ? `<div class="nav"><div><span>Pictures</span><span class="on">Collections</span><span class="on find">${svg('search', 24)}</span></div></div>` : ''}<div class="gesture"></div></body></html>`

// ---------------------------------------------------------------- draw and check
/** Runs in the page: moves it like the app does, and says what stands in view. */
function move({y, title}) {
  const main = document.querySelector('main'), named = y > 0 || innerWidth > innerHeight
  main.scrollTop = y
  document.querySelector('.bartitle').textContent = named ? title : ''
  document.querySelector('.headrule').style.background = named ? 'var(--rule)' : ''
  return main.scrollTop
}
function measure() {
  const main = document.querySelector('main').getBoundingClientRect(), nav = document.querySelector('.nav div')?.getBoundingClientRect()
  const floor = nav ? nav.top : main.bottom, faults = []
  for (const p of document.querySelectorAll('p,h1,h2,h3,button,.nav span')) {
    if (p.scrollWidth > p.clientWidth + 1) faults.push('cut: ' + p.textContent)
    const b = p.getBoundingClientRect()
    if (!p.closest('.strip') && b.width && (b.left < 0 || b.right > innerWidth)) faults.push('off screen: ' + p.textContent)
  }
  for (const p of document.querySelectorAll('button,[data-target],.nav span')) {
    const b = p.getBoundingClientRect()
    if (b.width < 47.9 || b.height < 47.9) faults.push(`small target ${b.width} x ${b.height}: ${p.textContent}`)
  }
  for (const b of document.querySelectorAll('.bar button')) if (b.getBoundingClientRect().bottom > innerHeight - 24) faults.push('in the gesture area: ' + b.textContent)
  if (!document.fonts.check('700 20px FD') || !document.fonts.check('400 15px FS')) faults.push('fonts')
  for (const i of document.images) if (!i.naturalWidth) faults.push('photo ' + i.src)
  const shown = [...document.querySelectorAll('h1,h2,h3,p,button')].filter(p => {
    const b = p.getBoundingClientRect()
    return b.height && p.textContent.trim() && b.left < innerWidth && b.right > 0 && (p.closest('main') ? b.top >= main.top - 1 && b.bottom <= floor + 1 : true)
  }).map(p => p.textContent)
  return {faults, shown, room: floor - main.top, height: document.querySelector('.in').scrollHeight}
}
const place = selector => {
  const p = document.querySelector(selector)
  if (!p) return null
  const main = document.querySelector('main').getBoundingClientRect(), b = p.getBoundingClientRect()
  const floor = document.querySelector('.nav div')?.getBoundingClientRect().top ?? main.bottom
  return {top: b.top - main.top, bottom: b.bottom - main.top, room: floor - main.top}
}

/** The tiles that stand whole between the edges; with a part named, only those whose part is in view from top to bottom. */
function wholeTiles(part) {
  const main = document.querySelector('main').getBoundingClientRect()
  return [...document.querySelectorAll('main [data-strip] .tile')].flatMap((t, n) => {
    const b = t.getBoundingClientRect(), p = part && t.querySelector('.' + part).getBoundingClientRect()
    return b.left >= -1 && b.right <= innerWidth + 1 && (!p || p.top >= main.top - 1 && p.bottom <= main.bottom + 1) ? [n] : []
  })
}

async function main() {
  fs.mkdirSync(out, {recursive: true})
  if (!only) for (const f of fs.readdirSync(out)) fs.rmSync(path.join(out, f))
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'dna-b1-'))
  const browser = await chromium.launch(), frames = []
  try {
    await Promise.all([[false, 'light'], [false, 'dark'], [true, 'light'], [true, 'dark']].map(async ([wide, theme], job) => {
      const context = await browser.newContext({viewport: wide ? {width: 832, height: 384} : {width: 384, height: 832}, deviceScaleFactor: 2.8125})
      const tab = await context.newPage(), cdp = await context.newCDPSession(tab)
      for (const [state, [build, note, extra = {}]] of Object.entries(states)) for (const font of [100, 200]) {
        if (only && state !== only) continue
        const s = build(), file = path.join(scratch, job + '.html')
        fs.writeFileSync(file, html(s, theme, font, wide))
        await tab.goto(pathToFileURL(file).href)
        await tab.evaluate(() => Promise.all([document.fonts.load('700 20px FD'), document.fonts.load('400 15px FS'), ...[...document.images].map(i => i.decode())]))
        const shot = async fold => {
          const seen = await tab.evaluate(measure), name = [state, wide ? 'wide' : 'tall', theme, font, fold].join('-') + '.webp'
          assert.deepEqual(seen.faults, [], name)
          const {data} = await cdp.send('Page.captureScreenshot', {format: 'webp', quality: 86, clip: {x: 0, y: 0, width: wide ? 832 : 384, height: wide ? 384 : 832, scale: 2.8125}})
          const bytes = Buffer.from(data, 'base64')
          fs.writeFileSync(path.join(out, name), bytes)
          frames.push({file: 'frames/' + name, state, theme, font, wide, fold, width: wide ? 2340 : 1080, height: wide ? 1080 : 2340,
            sha256: createHash('sha256').update(bytes).digest('hex'), shown: seen.shown})
          return seen
        }
        const go = y => tab.evaluate(move, {y, title: s.title})
        const first = await shot('top')
        const see = async (selector, fold, align = 'bottom') => {
          const at = await tab.evaluate(place, selector)
          if (!at || at.bottom <= at.room && at.top >= 0) return false
          const now = await tab.evaluate(() => document.querySelector('main').scrollTop)
          await go(now + (align === 'top' ? at.top - 8 : Math.min(at.bottom - at.room + 12, at.bottom - at.top > at.room ? Infinity : at.top)))
          await shot(fold)
          return true
        }
        if (s.slab) await see('[data-see]', 'action')
        else if (extra.strip || s.body.includes('aria-expanded="true"')) {
          // Where photos and names do not fit together, each of them gets a frame.
          const part = '.row[aria-expanded="true"] + *', at = await tab.evaluate(place, part)
          const tall = at.bottom - at.top > at.room
          await see(part, 'open', tall ? 'top' : 'bottom')
          if (tall) await see(part, 'names')
          if (extra.strip) {
            await tab.evaluate(n => { const p = document.querySelector('main [data-strip]'); p.scrollLeft = n * (p.firstElementChild.offsetWidth + 2) }, extra.strip)
            // Moved sideways, every tile that stands whole between the edges shows its corner and its words.
            const seen = {corner: new Set(), name: new Set()}
            const add = async () => {
              for (const kind of Object.keys(seen)) for (const n of await tab.evaluate(wholeTiles, kind)) seen[kind].add(n)
            }
            if (tall) await go(await tab.evaluate(() => document.querySelector('main').scrollTop) + (await tab.evaluate(place, part)).top - 8)
            await shot('strip')
            await add()
            if (tall) { await see(part, 'strip-names'); await add() }
            const tiles = await tab.evaluate(wholeTiles, '')
            assert.ok(tiles.length > 1, `${state} ${font} ${wide}: tiles`)
            for (const kind of Object.keys(seen)) assert.deepEqual(tiles.filter(n => !seen[kind].has(n)), [], `${state} ${font} ${wide}: a tile without its ${kind} in view`)
          }
        }
        if (s.seeEnd) { await go(1e6); await shot('end') }
        else if (!s.slab && !s.body.includes('class="row"')) {
          const read = new Set(first.shown)
          for (let y = first.room - 60, n = 1; y < first.height - 28 - 60; y += first.room - 60, n++) {
            const last = y + first.room >= first.height
            await go(y)
            for (const t of (await shot(last ? 'end' : 'mid' + n)).shown) read.add(t)
            if (last) break
          }
          const all = await tab.evaluate(() => [...document.querySelectorAll('.in p,.in h2')].map(p => p.textContent))
          assert.deepEqual(all.filter(t => !read.has(t)), [], `${state} ${font} ${wide}: words that no frame shows whole`)
        }
      }
      await context.close()
    }))
    if (!only) {
      const sheet = await browser.newPage({viewport: {width: 1620, height: 1440}}), pick = ['populated', 'review', 'expanded', 'between', 'complete']
      const page = path.join(scratch, 'sheet.html')
      fs.writeFileSync(page, `<body style="margin:0;background:#8b8e9c;display:grid;grid-template-columns:repeat(5,300px);gap:20px;padding:20px 20px">` +
        ['light', 'dark'].map(t => pick.map(n => `<img width="300" height="650" style="border-radius:18px" src="${pathToFileURL(path.join(out, `${n}-tall-${t}-100-top.webp`))}">`).join('')).join(''))
      await sheet.goto(pathToFileURL(page).href)
      await sheet.evaluate(() => Promise.all([...document.images].map(i => i.decode())))
      const {data} = await (await sheet.context().newCDPSession(sheet)).send('Page.captureScreenshot', {format: 'webp', quality: 86, clip: {x: 0, y: 0, width: 1620, height: 1360, scale: 1}})
      fs.writeFileSync(path.join(__dirname, 'overview.webp'), Buffer.from(data, 'base64'))
    }
  } finally { await browser.close(); fs.rmSync(scratch, {recursive: true, force: true}) }
  frames.sort((a, b) => a.wide - b.wide || Object.keys(states).indexOf(a.state) - Object.keys(states).indexOf(b.state))
  console.log(frames.length + ' frames')
  if (only) return
  assert.equal(new Set(frames.map(f => f.file)).size, frames.length)
  const fixture = {groups: library.length, reviewed: full.listed.length, files: full.go.length, bytes: full.bytes, protectedToo: full.kept,
    untouchedGroups: full.whole, rounds: rounds.map(r => r.length), checkedFiles: allMembers, changedKeeperFiles: chosen.go.length, leftOutFiles: fewer.go.length,
    afterSecondCancel: {groups: after200.rows.length, files: after200.go.length, bytes: after200.bytes},
    unknown: unknown.length, partial: {groups: some.rows.length, files: some.go.length, bytes: some.bytes}, limited: {groups: few.rows.length, files: few.go.length, bytes: few.bytes}}
  fs.writeFileSync(path.join(__dirname, 'manifest.json'), JSON.stringify({fixture, stock, scale200: {sp, dp}, themes, frames}, null, 1) + '\n')
  let index = ''
  for (const wide of [false, true]) {
    index += `\n### ${wide ? 'Landscape, 2340 × 1080' : 'Portrait, 1080 × 2340'}\n\n| State | Light | Dark | Light, 200% | Dark, 200% | What it shows |\n|---|---|---|---|---|---|\n`
    for (const [state, [, note]] of Object.entries(states)) {
      const cell = (theme, font) => frames.filter(f => f.state === state && f.wide === wide && f.theme === theme && f.font === font).map(f => `[${f.fold}](${f.file})`).join(' ')
      index += `| ${state} | ${cell('light', 100)} | ${cell('dark', 100)} | ${cell('light', 200)} | ${cell('dark', 200)} | ${note} |\n`
    }
  }
  const doc = path.join(__dirname, 'README.md')
  fs.writeFileSync(doc, fs.readFileSync(doc, 'utf8').split('## Frame index')[0] + '## Frame index\n' + index)
  console.log(JSON.stringify(fixture))
}
main().catch(e => { console.error(e); process.exit(1) })
