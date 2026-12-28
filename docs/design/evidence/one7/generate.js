// Offline SVG layout in dp, rasterised with the app fonts.
const fs = require('node:fs')
const path = require('node:path')
const {execFileSync} = require('node:child_process')
const assert = require('node:assert/strict')
const root = path.resolve(__dirname, '../../../..')
const write = (file, data) => fs.writeFileSync(path.join(__dirname, file), data)
const scratch = fs.mkdtempSync(path.join(require('node:os').tmpdir(),'one7-'))
process.on('exit',()=>fs.rmSync(scratch,{recursive:true,force:true}))
const render = `
import ctypes as c, sys, pathlib, json
P,I,S=c.c_void_p,c.c_int,c.c_char_p
def bind(lib,name,result,*args):
    f=getattr(c.CDLL("lib"+lib),name)
    f.restype,f.argtypes=result,args
    return f
font=bind("fontconfig.so.1","FcConfigAppFontAddFile",I,P,S)
for path in pathlib.Path("app/src/main/res/font").glob("*.ttf"):
    assert font(None,bytes(path))
directory = pathlib.Path(sys.argv[1])
for frame in json.loads((directory/'jobs.json').read_text()):
    target = frame['file']
    data = (directory/(target+'.svg')).read_bytes()
    doc=bind("rsvg-2.so.2","rsvg_handle_new_from_data",P,S,c.c_size_t,P)(data,len(data),None)
    assert doc
    surface=bind("cairo.so.2","cairo_image_surface_create",P,I,I,I)(0,frame['width'],frame['height'])
    ctx=bind("cairo.so.2","cairo_create",P,P)(surface)
    assert bind("rsvg-2.so.2","rsvg_handle_render_cairo",I,P,P)(doc,ctx)
    assert bind("cairo.so.2","cairo_surface_write_to_png",I,P,S)(surface,bytes(pathlib.Path(sys.argv[2])/target))==0
    bind("cairo.so.2","cairo_destroy",None,P)(ctx)
    bind("cairo.so.2","cairo_surface_destroy",None,P)(surface)
    bind("gobject-2.0.so.0","g_object_unref",None,P)(doc)
`
const themes = {
  light: ['#FBFBF8','#0E1030','#5A5F7A','#E3E4EC','#2639C9','#2639C9'],
  dark: ['#000000','#F2F3F8','#9AA0B8','#24263A','#8C9BFF','#3448E0']
}
const photos = {}
for (const id of [10,116,49,235,308]) {
  photos[id] = fs.readFileSync(path.join(root, 'docs/design/one14-fold-frames/photos/picsum-'+id+'.jpg'), 'base64')
}
const tools = ['Exact copies','Similar photos','Largest files','Keep or delete, one by one','Storage']
const frames = []
const notes = {
  entry: 'Collections at library care. Clean up stays when access is off. Back to Pictures.',
  off: 'Collections without access. Clean up remains a destination. Back to Pictures.',
  ready: 'One summary, five buttons. Only redundant copies carry potential savings. Back to Collections.',
  huge: 'Long numbers and a deferred pass. Counts are provisional. Back to Collections.',
  small: 'Eight visible files. Largest includes all eight. Back to Collections.',
  unstarted: 'Start checking runs the shared planner. File tools work now. Back to Collections.',
  running: 'Arc and live count share one group. File tools stay live. Back to Collections.',
  partial: 'Only checked results shown. Continue within the existing budget. Back to Collections.',
  zero: 'Both completed zeros open their reviews. Back to Collections.',
  empty: 'Authorised and empty. No scan or grant prompt. Back to Collections.',
  limited: 'Selected subset only. Change access through the existing flow. Back to Collections.',
  denied: 'No totals or stale previews. Allow access re-enters the grant flow. Back to Collections.',
  failed: 'One planner failure affects both match rows. Try again retries it alone. Back to Collections.',
  refreshed: 'After confirmed removal and re-query. Same row anchor, revised totals. Back to Collections.',
  chooser: 'Browse sheet. Tap a source, or dismiss to row four. Last month clears gesture area.',
  resume: 'Next unsaved picture. Start again uses existing reset confirmation. Back or Not now to row four.',
  deck: 'Same source and order. Back through leave guard to row four or the actual contextual source.',
  source: 'Contextual return to Coast, same filter, order and position. Back to Albums.',
  exact: 'Keeper excluded from selection. One other copy picked for review. Back to row one.',
  similar: 'Two versions of one view. Compare opens the pair. Back to row two.',
  largest: 'Descending size. Viewer returns here. Back to row three.',
  storage: 'Choose folder, type or year. Back to row five.',
  drill: 'Camera only, descending size. Back to Storage at Camera, then row five.'
}

function draw(state, theme, scale, wide) {
  const [paper, ink, muted, rule, brand, fill] = themes[theme]
  const large = scale === 2
  const W = wide ? 936 : 432, H = wide ? 432 : 936
  const x = wide ? 52 : 20, w = W - 2*x
  const top = 88, slab = !['chooser','resume','deck'].includes(state)
  const wrapNav = large && !wide
  const bottom = H - 24 - (slab ? (wrapNav ? 134 : large ? 80 : 76) : 0)
  const height = bottom - top
  const rect = (a,b,c,d,color,r=0) => `<rect x="${a}" y="${b}" width="${c}" height="${d}" rx="${r}" fill="${color}"/>`
  const dot = (a,b,r,color) => `<circle cx="${a}" cy="${b}" r="${r}" fill="${color}"/>`
  const line = (d,color=ink,n=2) => `<path d="${d}" fill="none" stroke="${color}" stroke-width="${n}" stroke-linecap="round" stroke-linejoin="round"/>`
  const text = (s,a,b,size=14,weight=400,color=ink,display=false,anchor='start',factor=scale) =>
    `<text x="${a}" y="${b}" font-family="Funnel ${display?'Display':'Sans'}" font-size="${size*factor}" font-weight="${weight}" letter-spacing="${display && size>=32 ? -0.045*size*factor : 0}" fill="${color}" text-anchor="${anchor}">${s}</text>`
  let photoId = 0
  function photo(id,a,b,c,d,zoom=1) {
    const key = 'photo'+photoId++
    return `<clipPath id="${key}">${rect(a,b,c,d,'white',4)}</clipPath><g clip-path="url(#${key})"><image x="${a}" y="${b}" width="${c*zoom}" height="${d*zoom}" preserveAspectRatio="xMidYMid slice" xlink:href="data:image/jpeg;base64,${photos[id]}"/></g>`
  }
  const split = s => large && !wide ? s.split('|') : [s.replaceAll('|',' ')]
  let body = '', y = 0, title = 'Clean up'
  const blocks = []
  function block(name, start) { blocks.push({name:name.replaceAll('|',' '),start,end:y}) }
  function paragraph(s,size=14,h=20,weight=400,color=muted,a=x,display=false) {
    for (const part of split(s)) {
      body += text(part,a,y+(h*.5+size*.35)*scale,size,weight,color,display)
      y += h*scale
    }
  }
  function heading(s,sub=false) {
    title = s.replaceAll('|',' ')
    if (wide) return
    const small = large || sub
    y += 8
    paragraph(s,small?32:52,small?36:54,700,ink,x,true)
    y += 14
  }
  function divider() { body += rect(x,y,w,1,rule); y++ }
  function section(s) {
    const start = y
    y += 16
    paragraph(s,18,24,600,ink)
    y += 8
    block(s,start)
  }
  function row(name,result='',id=null) {
    const start = y
    const a = x + (id ? 78 : 0)
    y += wide ? 10 : 18
    paragraph(name,18,24,600,ink,a)
    if (result) {
      y += 3
      paragraph(result,14,20,400,muted,a)
    }
    y = Math.max(start+(id?82:56),y+(wide?10:18))
    const cy = (start+y)/2
    if (id) body += photo(id,x,cy-28,64,56)
    body += line(`M${W-x-13} ${cy-6}l6 6-6 6`,muted)
    divider()
    block(name,start)
  }
  function action(label,primary=false) {
    const start = y
    const parts = split(label)
    const h = Math.max(56,parts.length*22*scale+16)
    y += 6
    if (primary) body += rect(x,y,w,h,fill,24)
    parts.forEach((s,i) => {
      body += text(s,W/2,y+h/2+(5+(i-(parts.length-1)/2)*22)*scale,15,600,primary?'white':ink,false,'middle')
    })
    y += h+6
    block(label,start)
  }
  function summary(size,count) {
    paragraph(size,22,28,500,ink,x,true)
    y += 4
    paragraph(count)
    y += 16
    divider()
  }
  function hero(id) {
    const h = wide ? 156 : 210
    body += photo(id,x,y,wide?360:w,h)
    const start=y
    y += h+12
    block('Next photo',start)
  }
  const normal = ['48.6 GB','12,480 photos and|620 videos']
  const small = ['84.0 MB','7 photos and 1 video']
  const totals = {
    huge:['1.4 TB','1,248,032 photos|and 42,106 videos'],
    small, limited:small, refreshed:['48.5 GB','12,479 photos and|620 videos']
  }
  const standard = ['24 extra copies,|up to 1.2 GB to free','36 pairs','50 files, 9.8 GB in total',
    'Go through an album|or a month','31.2 GB in photos,|17.4 GB in videos']
  const eight = ['1 extra copy,|up to 4.0 MB to free','1 pair','8 files, 84.0 MB in total',standard[3],'28.0 MB in photos,|56.0 MB in video']
  const results = {
    small:eight,limited:eight,
    huge:['1,204 extra copies|so far, up to 2.4 GB|to free','183 pairs so far','50 files, 82.4 GB|in total',standard[3],'920 GB in photos,|480 GB in videos'],
    zero:['0 extra copies','0 pairs'],
    running:[standard[0],'Checking pairs…'],
    unstarted:['Not checked yet','Not checked yet'],
    partial:['8 extra copies so far,|up to 400 MB to free','12 pairs so far'],
    failed:['Check failed','Check failed'],
    refreshed:['23 extra copies,|up to 1.1 GB to free','36 pairs',standard[2],standard[3],'31.1 GB in photos,|17.4 GB in videos']
  }
  switch (state) {
    case 'off':
      title = 'Collections'
      section('Collections need|photo access')
      action('Allow access',true)
      section('Look after your|library')
      row('Clean up')
      break
    case 'entry':
      title = 'Collections'
      row('Screenshots','128 photos',308)
      row('Videos','620 videos',10)
      section('Look after your|library')
      row('Clean up')
      row('Hidden','4 albums')
      row('Trash','3 photos')
      break
    case 'chooser':
      heading('Choose a|source',true)
      section('Albums')
      row('Coast','42 photos',49)
      row('Summer on the|west coast of|Scotland','3,818 photos|and 220 videos',10)
      row('Camera','8,620 photos|and 400 videos',116)
      section('Months')
      for (const [month,count,id] of [
        ['December 2026','2,300',49],['November 2026','2,100',116],
        ['October 2026','2,200',308],['September 2026','2,000',10],['August 2025','4,500',235]
      ]) {
        row(month,count+' files',id)
      }
      break
    case 'resume':
    case 'deck':
      heading('Keep or|delete',true)
      paragraph('Coast',18,24,600,ink)
      paragraph(state==='resume'?'12 of 42 reviewed':'14 of 42 reviewed,|1 set aside')
      y+=14
      hero(state==='resume'?49:308)
      if (state==='resume') {
        action('Resume',true)
        action('Start again')
        action('Not now')
      } else {
        action('Keep',true)
        action('Set aside')
        action('Undo')
        action('Review set aside (1)')
        action('Compare similar')
        action('File to folder')
      }
      break
    case 'source':
      heading('Coast')
      paragraph('42 photos')
      paragraph('Date taken, oldest first')
      y+=12
      hero(308)
      const stripStart=y
      body += photo(49,x,y,w/2-1,132)+photo(10,W/2+1,y,w/2-1,132)
      y+=148
      block('Coast strip',stripStart)
      action('Keep or delete,|one by one')
      break
    case 'similar':
    case 'exact': {
      const exact = state==='exact'
      heading(exact?'Exact copies':'Similar|photos',true)
      paragraph(exact?'2 copies, up to|100 MB to free':'Pair 1 of 36',18,24,600,ink)
      y+=16
      const pairStart=y
      const tile = Math.min(290,w/2-1), h = wide?126:172
      const id = exact?235:116
      body += photo(id,x,y,tile,h)+photo(id,x+tile+2,y,tile,h,exact?1:1.32)
      if (exact) body += dot(x+tile*2-18,y+20,13,'white')+dot(x+tile*2-18,y+20,11,fill)
      y+=h+10
      body += text(exact?'Lake 01':'Field 01',x,y+16*scale)+text(exact?'Lake 02':'Field 02',x+tile+2,y+16*scale)
      y+=22*scale
      if (exact) {
        body += text('Keep',x,y+17*scale,15,600)+text('Selected',x+tile+2,y+17*scale,15,600)
        y+=52
      }
      block('Pair and captions',pairStart)
      action(exact?'Review selected…':'Compare photos',true)
      action('Keep or delete,|one by one')
      break
    }
    case 'largest':
    case 'drill':
      heading(state==='largest'?'Largest files':'Camera',true)
      paragraph('File size, largest first')
      y+=12
      divider()
      for (const [name,n,id] of [['Hills',480,116],['Shore',420,10],['Village',400,49],['Pass',360,235],['Canal',320,308]]) {
        row(name+'.mp4',n+' MB',id)
      }
      break
    case 'storage':
      heading('Storage',true)
      summary(...normal)
      section('Folders')
      row('Camera','9,020 files, 36.0 GB')
      row('Summer on the|west coast of|Scotland','4,038 files, 12.4 GB')
      row('Coast','42 photos, 200 MB')
      section('Types')
      row('Photos','12,480 photos, 31.2 GB')
      row('Videos','620 videos, 17.4 GB')
      section('Years')
      row('2026','8,600 files, 30.0 GB')
      row('2025','4,500 files, 18.6 GB')
      action('Review exact copies')
      break
    case 'empty':
    case 'denied':
      heading('Clean up')
      if (state==='empty') summary('0 KB','0 photos and 0 videos')
      y+=wide?10:90
      section(state==='empty'?'No photos or videos yet':'No access to photos|or videos')
      if (state==='denied') action('Allow access',true)
      break
    default: {
      heading('Clean up')
      if (state==='limited') paragraph('Selected access only',18,24,600,ink)
      summary(...(totals[state]||normal))
      y+=12
      if (!wide && !large && ['ready','refreshed'].includes(state)) {
        // A single strip from this publication. Drop it before displacing choices.
        body += photo(235,x,y,180,120)+photo(49,x+182,y,110,120)+photo(116,x+294,y,98,120)
        y+=126
      }
      if (state==='running') {
        const cy = y+10*scale
        body += line(`M${x+1} ${cy+6}q10 -20 22 0`,brand,2.5)+dot(x+17,cy-5,5,fill)
        paragraph('Checking 1,840|of 12,480 photos',14,20,400,muted,x+34)
        y+=10
      }
      if (state==='huge') paragraph('1,228,032 photos left|to check')
      if (state==='partial') paragraph('4,000 photos checked,|8,480 left')
      if (state==='failed') paragraph('Atlas couldn’t check|for copies or pairs.')
      const cta = {limited:'Manage access',unstarted:'Start checking',partial:'Continue checking',failed:'Try again'}
      if (cta[state]) action(cta[state],true)
      tools.forEach((name,i)=>row(i===3?'Keep or delete,|one by one':name,results[state]?.[i]??standard[i]))
      assert.deepEqual(blocks.slice(-5).map(b=>b.name), tools)
    }
  }
  let chrome = text('9:41',x,22,13,600,ink,false,'start',1)
  chrome += rect(W-x-24,12,22,10,ink,3)+rect(W-x-1,15,2,4,ink)
  for (let i=0;i<4;i++) chrome+=rect(W-x-48+i*4,20-i*3,3,3+i*3,ink)
  chrome += rect(W/2-60,H-11,120,4,muted,2)
  if (title==='Collections') {
    for (const cy of [50,56,62]) chrome+=dot(W-x-18,cy,2,ink)
  } else if (state==='chooser') {
    chrome+=rect(W/2-22,39,44,4,muted,2)+line(`M${x+6} 52l16 16m0 -16l-16 16`)
  } else chrome+=line(`M${x+16} 48l-11 11 11 11m-11 -11h24`)
  if (slab) {
    const mid=W/2, sy=bottom+8, ph=large?52:48
    const width=large?(wrapNav?352:408):270
    const a=mid-width/2
    chrome+=rect(a,sy,width,H-36-sy,fill,24)
    const p=a+(large?152:104)
    chrome+=rect(p,sy+4,large?192:110,ph,'white',26)
    const base=sy+4+ph/2+5*scale
    chrome+=text('Pictures',(a+p)/2,base,14,600,'white',false,'middle')
    chrome+=text('Collections',p+(large?96:55),base,14,600,fill,false,'middle')
    const cx=wrapNav?mid:a+width-28, cy=sy+(wrapNav?82:large?30:28)
    chrome+=dot(cx,cy,23,'white')+dot(cx-2,cy-2,9,fill)+dot(cx-2,cy-2,6.6,'white')
    chrome+=line(`M${cx+4} ${cy+4}l6 6`,fill,2.5)
  }
  // Cover every row fully at least once, retaining natural partial rows at the fold.
  const end=y<=height ? 0 : y+16-height
  const offsets=[0]
  for (const b of blocks) {
    assert(b.end-b.start>=48 && b.end-b.start<=height)
    if (b.end>offsets.at(-1)+height) offsets.push(Math.min(b.start,end))
  }
  if (offsets.at(-1)<end) offsets.push(end)
  for (const b of blocks) {
    assert(offsets.some(o => o <= b.start && b.end <= o+height),b.name)
  }
  for (const [i,offset] of offsets.entries()) {
    const fold=i===0?'top':offset===end?'end':'mid'+i
    const file=[state,wide?'wide':'tall',theme,scale*100,fold].join('-')+'.png'
    let bar=chrome
    if (wide || offset || title==='Collections') {
      bar+=text(title,title==='Collections'?x:x+52,60+7*scale,20,700,ink,true)
    }
    const width=W*2.5, pixelHeight=H*2.5
    const svg=`<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="${width}" height="${pixelHeight}" viewBox="0 0 ${W} ${H}">
      ${rect(0,0,W,H,paper)}
      <clipPath id="window">${rect(0,top,W,height,'white')}</clipPath>
      <g clip-path="url(#window)"><g transform="translate(0 ${top-offset})">${body}</g></g>${bar}</svg>`
    fs.writeFileSync(path.join(scratch,file+'.svg'),svg)
    frames.push({file,state,theme,font:scale*100,wide,fold,width,height:pixelHeight,top,bottom,offset,
      visible:blocks.filter(b=>b.start>=offset && b.end<=offset+height).map(b=>b.name)})
  }
}
let index=''
for (const wide of [false,true]) {
  index+='\n### '+(wide?'Landscape':'Portrait')+'\n\n| State | Light 100% | Dark 100% | Light 200% | Dark 200% | Annotation |\n|---|---|---|---|---|---|\n'
  for (const [state,note] of Object.entries(notes)) {
    const cells=[]
    for (const scale of [1,2]) for (const theme of Object.keys(themes)) {
      const first=frames.length
      draw(state,theme,scale,wide)
      cells.push(frames.slice(first).map(f=>'['+f.fold+'](evidence/one7/'+f.file+')').join(' '))
    }
    index+='| '+[state,...cells,note].join(' | ')+' |\n'
  }
}
assert.equal(new Set(frames.map(f=>f.file)).size,frames.length)
fs.writeFileSync(path.join(scratch,'jobs.json'),JSON.stringify(frames))
execFileSync('python3',['-c',render,scratch,__dirname],{cwd:root,stdio:'inherit'})
for (const frame of frames) {
  const png=fs.readFileSync(path.join(__dirname,frame.file))
  assert.equal(png.readUInt32BE(16),frame.width)
  assert.equal(png.readUInt32BE(20),frame.height)
}
write('manifest.json', JSON.stringify({themes,notes,frames},null,2)+'\n')
const doc=path.resolve(__dirname,'../../ONE7_PREFLIGHT.md')
const intro=fs.readFileSync(doc,'utf8').split('## Frame index')[0]
fs.writeFileSync(doc,intro+'## Frame index\n'+index)
console.log(frames.length+' frames')
