'use strict';
// Reference only. Every record is synthetic. Images come from existing stock fixtures.
const $ = s => document.querySelector(s);
const phone = $('#phone');
const clamp = (x,lo,hi) => Math.min(hi,Math.max(lo,x));
const motion = matchMedia('(prefers-reduced-motion: reduce)');
const cuts = () => motion.matches || phone.classList.contains('cut');
const sizes = ['Original proportions','Large','Medium','Small','Months','Years'];
const cols = [1,3,4,7,12,28];
const sorts = ['Date taken','Size','Name','Random'];
const directions = [['newest first','oldest first'],['largest first','smallest first'],['A to Z','Z to A']];
const fixtures = [
  ["2026-09-20","Coast","Camera","s-coast santorini s-cliff s-sand p77 s-steps"],
  ["2026-09-18","Mountain lakes","Camera","daan-lake garda s-fjord s-bay s-river s-valley"],
  ["2026-08-03","Hills","Walks","s-hills s-falls mila-sun p103 p95"],
  ["2026-06-11","In bloom","Walks","p106 p82 p365"],
  ["2025-12-04","Breakfast","Table","p42 p431 p1080 p1060 p63 p225 p292"],
  ["2025-08-02","At home","Downloads","bo p160"],
  ["2024-06-09","Shore","Downloads","p1084"]
];
const assets = {}; // Filled by the optional offline packer.
const library = fixtures.flatMap(([day,series,album,keys],n)=>keys.split(' ').map((key,i)=>{
  const ratio = ({'s-fjord':1.5,'s-coast':700/422,'s-river':700/394,'s-hills':4/3,'s-cliff':4/3,'s-sand':4/3,santorini:700/433,bo:700/419})[key]||700/467;
  return {key,day,series,album,ratio,src:assets[key]||`../trash-1-preflight/photos/${key}.jpg`,
    name:key+'.jpg',time:`${17-i}:42`,size:((n*91+i*73)%257+16)/10};
}));
const lookup = k => library.find(p=>p.key===k);
const dayName = (day,opts) => new Date(day+'T12:00:00Z').toLocaleDateString('en-GB',{...opts,timeZone:'UTC'});
const cases = [
  ['Day to year','Use View in the upper right or pinch across the photograph. Try all six stops, then come back to Medium.',
    'Day rows fill the width without bars. Small, Months and Years become 7, 12 and 28 columns. Track the same picture under the gesture unless a scroll boundary intervenes.',
    'GRID:G1–G7, T1–T2 · FLOW-1 · PINCH-FLOW-1 · ONE-2'],
  ['Order and size','Tap the order line. Switch Size from largest to smallest. Try Name and Random. Open a photo, then go back.',
    'Size order follows the fixture values. The same photo returns to focus. Random changes only on an explicit reshuffle.',
    'PERF:S4–S6 · SORT-UI #1797'],
  ['Shuffle and scrub','Drag the filmstrip both ways, fling it and interrupt midway. Tap two distant thumbnails, then return to Pictures.',
    'During drag the centre photo and the viewer agree. Taps update the photo at once. The strip eases for 260 ms, unless interrupted. Back finds the last photo in this shuffle.',
    'VIEW:V11, V14–V15, V23 · PERF:S1, S11'],
  ['Viewer gestures','Swipe left or right, tap once to hide controls, double tap to zoom and drag to pan. Zoom out and swipe up for Details. Close Details, then drag down.',
    'Double tap targets the touch point at 2.31×. Pan stays bounded. A downward drag cannot dismiss a zoomed image. Dismissal brings the settled image back into view.',
    'VIEW:V20–V23, V26–V27, V31 · FLOW-3'],
  ['Album and search','Open Albums. Sort by count, enter a folder and inspect a picture. Go back twice. Open Search, type “coast” and choose a result.',
    'Counts and latest covers agree with the sample. Back returns to the same album or results. The search sphere opens search without introducing a third place.',
    'GRID:A1–A6 · ONE-5 · NAV-1'],
  ['Selection and undo','Hold and drag across photos or use Select from More. Add the selection to Favourites. Open a photo, use Delete and then Undo.',
    'The selection follows the photo IDs. Delete advances to a neighbour. Undo restores the image and the previous order. All changes here are in memory.',
    'GRID:S1–S4, T6 · TRASH-1 · QUICK-1'],
  ['Accessible controls','Try the large type and dark controls below. Use Tab, Enter, arrows and Escape to open a photo, move by one and return.',
    'Keyboard focus follows the photo. The viewer announces a position without printing a counter. With reduced motion all transitions cut. Check touch and TalkBack separately on Android.',
    'Quiet Frame · ONE-2 · VIEW:V14 · focus and motion']
];
const paths = {
  back:'M15 5l-7 7 7 7',close:'M6 6l12 12M6 18L18 6',next:'M9 5l7 7-7 7',
  view:'M3 4h7v7H3zM14 4h7v7h-7zM3 15h7v5H3zM14 15h7v5h-7z',
  more:'M12 5h.1M12 12h.1M12 19h.1', search:'M18 10a7.5 7.5 0 1 1-15 0 7.5 7.5 0 0 1 15 0M16 16l5 5',
  down:'M6 9l6 6 6-6',up:'M5 10l7-7 7 7M12 3v18',arrow:'M5 14l7 7 7-7M12 21V3',
  info:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M12 11v6M12 7v.1',
  heart:'M12 21C9 18 2 14 2 8a5.5 5.5 0 0 1 10-3 5.5 5.5 0 0 1 10 3c0 6-7 10-10 13z',
  trash:'M3 6h18M6 6l1 15h10l1-15M9 6V3h6v3M10 10v7m4-7v7',
  zoom:'M18 10a7.5 7.5 0 1 1-15 0 7.5 7.5 0 0 1 15 0M16 16l5 5M7 10h7M10.5 6.5v7',
  shuffle:'M3 6h3c6 0 6 12 12 12h3m-3-3 3 3-3 3M3 18h3c6 0 6-12 12-12h3m-3-3 3 3-3 3',
  edit:'M3 21l5-1L21 7l-4-4L4 16zM14 6l4 4',share:'M12 16V3M6 9l6-6 6 6M4 13v8h16v-8'
};
const svg=(kind,filled=false)=>`<svg aria-hidden="true" viewBox="0 0 24 24" fill="${filled?'currentColor':'none'}" stroke="currentColor" stroke-width="${kind==='more'?3.4:1.75}" stroke-linecap="round" stroke-linejoin="round"><path d="${paths[kind]}"/></svg>`;
const icon=(action,label,name=action)=>`<button class="icon" data-a="${action}" aria-label="${label}" title="${label}">${svg(name)}</button>`;
const choice=(a,label,on=false)=>`<button class="choice${on?' on':''}" data-a="${a}" aria-pressed="${on}">${label}</button>`;
const image=p=>`<img draggable="false" alt="" style="filter:${state.edited.has(p.key)?'grayscale(1)':'none'}" src="${p.src}">`;
let route=0, state, current, tick=0, tapTimer, noticeTimer, jumpTimer, activePinch, lastSheetTrigger;
let records=cases.map(([name])=>({name,result:'Untested',note:''}));
const S=()=>state;
function hash(key){
  let h=state.seed*911;
  for(const ch of key)h=Math.imul(h^ch.charCodeAt(0),16777619);
  return h>>>0;
}
function available(){
  return library.filter(p=>!state.deleted.has(p.key));
}
function ordered(){
  let list=available();
  if(state.page==='album')list=list.filter(p=>state.album==='Favourites'? state.faves.has(p.key) : p.album===state.album);
  if(state.page==='search')list=list.filter(p=>[p.series,p.key,p.day,p.album].join(' ').toLowerCase().includes(state.query.toLowerCase().trim()));
  return list.sort((a,b)=>{
    const comp=[library.indexOf(a)-library.indexOf(b),b.size-a.size,a.key.localeCompare(b.key,'en',{numeric:true}),hash(a.key)-hash(b.key)];
    return comp[state.sort]*(state.rev?-1:1);
  });
}
function inspect(){
  const s=S(), p=s.photo||lookup(s.anchor);
  const items=[
    ['Surface',s.details?'Details':s.photo?'Viewer':s.page],
    ['Tile size',sizes[s.level]],['Order',s.sort===3?'Shuffle '+s.seed:sorts[s.sort]+' '+(s.rev?'↑':'↓')],
    [s.photo?'Current ID':'Anchor ID',p?.key||'—'],['Position',s.photo?`${current.indexOf(s.photo)+1} / ${current.length}`:`${s.selected.size} selected`],
    ['Viewer',s.photo?`${s.zoom}× · ${s.quiet?'hidden':'visible'}`:'Closed']
  ];
  $('#metrics').innerHTML=items.map(([a,b])=>`<span>${a}<b>${b}</b></span>`).join('');
}
function tile(p,hero=false){
  return `<button style="--r:${p.ratio}" class="tile${hero?' hero':''}${state.selected.has(p.key)?' selected':''}" data-k="${p.key}" aria-label="${p.name}, ${p.size} MB" ${state.select?'aria-pressed="'+state.selected.has(p.key)+'"':''}>${image(p)}</button>`;
}
function rows(list){
  let html='',i=0,n=cols[state.level];
  if(state.level>=3)return `<div class="grid" style="--cols:${n}">${list.map(p=>tile(p)).join('')}</div>`;
  // Share the remaining photos as evenly as possible. Each flex factor is its natural ratio.
  const lines=Math.max(1,Math.round(list.length/n));
  for(let j=lines;j>0;j--){
    let count=Math.ceil((list.length-i)/j);
    html+=`<div class="photos">${list.slice(i,i+count).map(p=>tile(p)).join('')}</div>`;
    i+=count;
  }
  return html;
}
function grid(list){
  if(!list.length)return '<p>No photos</p>';
  if(state.sort!==0 || state.page!=='Pictures')return rows(list);
  let result='',month='';
  const groups=new Map();
  list.forEach(p=>{
    const d=p.day.slice(0,state.level===5?4:state.level>=3?7:10);
    if(!groups.has(d))groups.set(d,[]);
    groups.get(d).push(p);
  });
  for(const [day,pics] of groups){
    if(state.level>=3){
      result+=`<h2 class="group">${day.length===4?day:dayName(day+'-01',{month:'long',year:'numeric'})}</h2>`;
    }else{
      if(month && month!==day.slice(0,7)){
        result+=`<h2 class="headline">${dayName(day,{month:'long'})}<span>${day.slice(0,4)}</span></h2>`;
      }
      month=day.slice(0,7);
      result+=`<div class="lede"><strong>${day.slice(8)}</strong><div><b>${dayName(day,{weekday:'long'})}, ${pics[0].series}</b><span>${pics.length} photo${pics.length===1?'':'s'}</span></div></div>`;
      if(pics.length>=3)result+=tile(pics.shift(),true);
    }
    result+=rows(pics);
  }
  return result;
}
function album(name,list){
  return `<button class="album" data-a="album:${name}"><b>${name}</b><small>${list.length} photo${list.length===1?'':'s'}</small><div class="photos">${list.slice(0,3).map(image).join('')}</div></button>`;
}
function collection(){
  const list=available();
  if(state.page==='Collections')return album('Favourites',list.filter(p=>state.faves.has(p.key)))+album('Albums',list);
  const names=[...new Set(list.map(p=>p.album))], count=k=>list.filter(p=>p.album===k).length;
  names.sort((a,b)=>a==='Camera'?-1:b==='Camera'?1:state.byCount?count(b)-count(a):a.localeCompare(b));
  return `<button data-a="albumSort">${state.byCount?'Count, most first':'Name, A to Z'} ${svg('down')}</button>`+names.map(key=>album(key,list.filter(p=>p.album===key))).join('');
}
function orderLine(){
  let s=S();
  return `<div class="order"><button data-a="sort">${s.sort===3?'Shuffled':sorts[s.sort]+','}${svg('down')}</button><button data-a="direction" aria-label="${s.sort===3?'Reshuffle':'Reverse direction'}">${s.sort===3?svg('shuffle'):directions[s.sort][Number(s.rev)]+svg(s.rev?'up':'arrow')}</button></div>`;
}
function page(){
  const s=S();
  current=ordered();
  const top=['Pictures','Collections'].includes(s.page), isCollection=['Collections','Albums'].includes(s.page);
  const date=s.page==='Pictures'&&s.sort===0&&s.level<3&&current.length;
  const title=date?dayName(current[0].day,{month:'long'}):s.page==='album'?s.album:s.page==='search'?'Search':s.page;
  const headline=`<h1 class="headline ${title.length>9?'long':''}">${title}${date?`<span>${current[0].day.slice(0,4)}</span>`:''}</h1>`;
  const controls=s.select?icon('end','End selection','close')+`<b>${s.selected.size} selected</b>`:top?'<span class="logo">Atlas</span>':icon('back','Back');
  const bar=`<div class="mast">${controls}<div class="line">${isCollection?'':icon('view','View')+icon('more','More')}</div></div>`;
  let content=bar+headline;
  if(s.page==='search')content+='<div class="sheet"><input id="query" type="search" aria-label="Search pictures" placeholder="Search pictures"></div>';
  content+=isCollection?collection():orderLine()+'<div id="tiles">'+grid(current)+'</div>';
  const slab=s.select?`<button data-a="selectAll">Select all</button><button data-a="saveSelection">Favourite</button>`:`<button data-a="Pictures" class="${s.page==='Pictures'?'active':''}">Pictures</button><button data-a="Collections" class="${isCollection||s.page==='album'?'active':''}">Collections</button><button class="sphere" data-a="search" aria-label="Search">${svg('search')}</button>`;
  phone.innerHTML=`<div class="page">${content}</div><div class="slab">${slab}</div>${isCollection?'':'<button hidden class="thumbjump" data-a="jump" aria-label="Jump to photo"></button>'}`;
  const el=$('.page');
  el.scrollTop=s.scroll;
  if($('#query')){
    $('#query').value=s.query;
    $('#query').oninput=e=>{
      s.query=e.target.value;
      current=ordered();
      $('#tiles').innerHTML=grid(current);
      inspect();
    };
  }
  el.onscroll=()=>{
    if(!el.isConnected)return;
    s.scroll=el.scrollTop;
    const jump=$('.thumbjump');
    if(!jump||!current.length||activePinch)return;
    const progress=el.scrollTop/Math.max(1,el.scrollHeight-el.clientHeight);
    const i=Math.round((current.length-1)*progress), p=current[i];
    jump.hidden=false;
    jump.style.top=(64+(el.clientHeight-230)*progress)+'px';
    jump.textContent=[dayName(p.day,{month:'short'}),Math.floor(p.size)+'M',p.key[0].toUpperCase(),String(i+1)][s.sort];
    clearTimeout(jumpTimer);
    jumpTimer=setTimeout(()=>jump.hidden=true,1400);
  };
  if(!isCollection){
    bindGrid(el);
    const jump=$('.thumbjump');
    let startY, moved=false;
    jump.onpointerdown=e=>{
      startY=e.clientY;
      moved=false;
      jump.setPointerCapture(e.pointerId);
      clearTimeout(jumpTimer);
    };
    jump.onpointermove=e=>{
      if(!jump.hasPointerCapture(e.pointerId))return;
      if(Math.abs(e.clientY-startY)<5&&!moved)return;
      moved=true;
      const r=el.getBoundingClientRect();
      el.scrollTop=clamp((e.clientY-r.top-88)/(r.height-230),0,1)*(el.scrollHeight-el.clientHeight);
    };
    jump.onclick=e=>{if(moved&&e.detail)e.stopPropagation()};
  }
  inspect();
}
function sheet(title,body){
  lastSheetTrigger=document.activeElement?.dataset.a;
  const v=document.createElement('div');
  v.className='veil';
  v.innerHTML=`<div class="sheet" role="dialog" aria-modal="true" aria-label="${title}"><div class="line"><h2>${title}</h2>${icon('close','Close')}</div>${body}</div>`;
  [...phone.children].forEach(el=>el.inert=true);
  phone.append(v);
  v.querySelector('button').focus();
  v.onclick=e=>{if(e.target===v)closeSheet()};
}
function closeSheet(){
  $('.veil')?.remove();
  [...phone.children].forEach(el=>el.inert=false);
  if(lastSheetTrigger)phone.querySelector('[data-a="'+lastSheetTrigger+'"]')?.focus({preventScroll:true});
  lastSheetTrigger=null;
}
function notice(message,undo=false){
  clearTimeout(noticeTimer);
  $('.notice')?.remove();
  const el=document.createElement('div');
  el.className='notice';
  el.role='status';
  el.innerHTML=message+(undo?'<button data-a="undo">Undo</button>':'');
  phone.append(el);
  if(!undo)noticeTimer=setTimeout(()=>el.remove(),2300);
}
function highlight(k,offset){
  const el=phone.querySelector('[data-k="'+k+'"]');
  if(!el)return;
  state.anchor=k;
  const bounds=phone.getBoundingClientRect(),box=el.getBoundingClientRect();
  if(typeof offset==='number')$('.page').scrollTop+=box.top+box.height/2-bounds.y-offset;
  else if(box.bottom>bounds.bottom-94||box.top<bounds.y+50)$('.page').scrollTop+=box.top+box.height/2-bounds.y-bounds.height/2;
  el.focus({preventScroll:true});
  if(!cuts()&&!activePinch)el.animate([{opacity:.55},{opacity:1}],{duration:350,easing:'ease-in-out'});
  inspect();
}
function point(x,y){return document.elementsFromPoint(x,y).find(el=>el.matches('.tile'))}
function density(n,k,y){
  state.level=clamp(n,0,5);
  page();
  highlight(k,y);
}
function bindGrid(el){
  let hold,origin,dragging=false,prev,base;
  const reset=()=>{clearTimeout(hold);el.style.overflow='';if(dragging){dragging=false;page()}};
  el.addEventListener('contextmenu',e=>e.preventDefault());
  el.onpointerdown=e=>{
    const target=e.target.closest('.tile');
    if(!target||!e.isPrimary)return;
    origin=[e.clientX,e.clientY];
    hold=setTimeout(()=>{
      dragging=state.select=true;
      el.style.overflow='hidden';
      el.setPointerCapture(e.pointerId);
      base=new Set(state.selected);
      prev=current.indexOf(lookup(target.dataset.k));
      extend(prev);
    },430);
  };
  function extend(end){
    state.selected=new Set(base);
    current.slice(Math.min(prev,end),Math.max(prev,end)+1).forEach(p=>state.selected.add(p.key));
    el.querySelectorAll('.tile').forEach(t=>t.classList.toggle('selected',state.selected.has(t.dataset.k)));
    inspect();
  }
  el.onpointermove=e=>{
    if(!origin)return;
    if(!dragging&&Math.hypot(e.clientX-origin[0],e.clientY-origin[1])>7)clearTimeout(hold);
    if(!dragging)return;
    const r=el.getBoundingClientRect(),y=e.clientY;
    if(y<r.top+55)el.scrollTop-=12;
    if(y>r.bottom-120)el.scrollTop+=12;
    const target=point(e.clientX,e.clientY);
    if(target)extend(current.indexOf(lookup(target.dataset.k)));
  };
  el.onpointerup=el.onpointercancel=reset;
  el.addEventListener('touchstart',e=>{
    if(e.touches.length!==2)return;
    clearTimeout(hold);
    const [a,b]=e.touches,x=(a.clientX+b.clientX)/2,y=(a.clientY+b.clientY)/2;
    const tile=point(x,y)||point(a.clientX,a.clientY);
    if(!tile)return;
    e.preventDefault();
    // Touch events keep their first target even after replacing the grid.
    // Bind to that target until the gesture commits or is cancelled.
    const host=e.target;
    const finish=()=>{
      host.removeEventListener('touchmove',movePinch);
      host.removeEventListener('touchend',finish);
      host.removeEventListener('touchcancel',finish);
      if(!activePinch)return;
      const p=activePinch;
      activePinch=null;
      reset();
      density(state.level,p.key,p.y);
    };
    host.addEventListener('touchmove',movePinch,{passive:false});
    host.addEventListener('touchend',finish);
    host.addEventListener('touchcancel',finish);
    activePinch={span:Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY),key:tile.dataset.k,y:y-el.getBoundingClientRect().top,level:state.level};
  },{passive:false});
  function movePinch(e){
    if(!activePinch||e.touches.length!==2)return;
    e.preventDefault();
    const [a,b]=e.touches,p=activePinch;
    const change=Math.log(p.span/Math.max(1,Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY)))/Math.log(1.42);
    const next=clamp(p.level+Math.sign(change)*Math.floor(Math.abs(change)+.8),0,5);
    if(next===state.level)return;
    state.level=next;
    $('#tiles').innerHTML=grid(current);
    highlight(p.key,p.y);
  }

}

function actions(){
  const fav=state.faves.has(state.photo.key);
  return `<div class="actions">
    <button data-a="favourite" aria-pressed="${fav}">${svg('heart',fav)}Favourite</button>
    <button data-a="edit">${svg('edit')}Edit</button>
    <button data-a="share">${svg('share')}Share</button>
    <button data-a="trash">${svg('trash')}Delete</button>
  </div>`;
}
function details(){
  const p=state.photo;
  return `<div class="detail"><div class="line"><time>${dayName(p.day,{dateStyle:'long'})}, ${p.time}</time>${icon('details','Close Details','close')}</div>
    <h2>${p.series}</h2><p>${p.album} · ${p.name} · ${p.size} MB</p>
    ${actions()}<h3>More from ${p.album}</h3>
    <div class="mini">${current.filter(q=>q.album===p.album&&q!==p).slice(0,3).map(q=>`<button data-a="item:${q.key}" aria-label="${q.name}">${image(q)}</button>`).join('')}</div></div>`;
}
function stop(){
  cancelAnimationFrame(tick);
  clearTimeout(tapTimer);
}
function quiet(next){
  state.quiet=next;
  $('.viewer').classList.toggle('quiet',next);
  phone.querySelectorAll('.chrome').forEach(el=>el.inert=next);
  inspect();
}
function transitionTile(tile,photo,opening){
  if(cuts()||!tile)return;
  const r=tile.getBoundingClientRect(), box=phone.getBoundingClientRect();
  const h=Math.min(box.height,box.width/photo.ratio),w=h*photo.ratio;
  const start={transform:`translate(${r.x-box.x}px,${r.y-box.y}px) scale(${r.width/w},${r.height/h})`};
  const end={transform:`translate(${(box.width-w)/2}px,${(box.height-h)/2}px)`};
  return ()=>{
    const ghost=new Image();
    ghost.src=photo.src;
    ghost.alt='';
    Object.assign(ghost.style,{width:w+'px',height:h+'px',position:'absolute',top:'0',left:'0',pointerEvents:'none',transformOrigin:'0 0'});
    phone.append(ghost);
    const anim=ghost.animate(opening?[start,end]:[end,start],{duration:200,easing:'ease-in-out'});
    anim.onfinish=anim.oncancel=()=>ghost.remove();
  };
}
function viewer(photo,withDetails=false){
  const carry=!state.photo&&transitionTile(phone.querySelector('[data-k="'+photo.key+'"]'),photo,true);
  stop();
  current=ordered();
  const s=S();
  Object.assign(s,{photo,details:withDetails,zoom:1,quiet:false,anchor:photo.key});
  phone.innerHTML=`<div class="viewer${withDetails?' withDetails':''}">
    <div class="media" tabindex="0" role="button" aria-label="Toggle viewer controls"><img id="mainPhoto" draggable="false" alt=""></div>
    <div class="chrome top">${icon('back','Back')}<div class="line">${icon('details','Details','info')}${icon('viewerMore','More','more')}</div></div>
    <div class="chrome foot"><div class="strip" role="slider" aria-label="Picture position" tabindex="0" aria-valuemin="1" aria-valuemax="${current.length}"><div class="track">${current.map(p=>`<button class="thumb" tabindex="-1" aria-label="${p.name}" data-id="${p.key}">${image(p)}</button>`).join('')}</div></div>
    ${withDetails?'':actions()}</div>
    ${withDetails?details():''}</div>`;
  const strip=$('.strip'), track=$('.track'), media=$('.media'), main=$('#mainPhoto');
  let i=current.indexOf(photo), offset=i, trail, start, x=0,y=0;
  function show(n){
    i=clamp(n,0,current.length-1);
    const p=current[i];
    s.photo=p;
    s.anchor=p.key;
    main.src=p.src;
    main.alt=`${p.series}, ${i+1} of ${current.length}`;
    main.style.filter=s.edited.has(p.key)?'grayscale(1)':'';
    strip.setAttribute('aria-valuenow',i+1);
    strip.setAttribute('aria-valuetext',main.alt);
    track.querySelector('[aria-current=true]')?.removeAttribute('aria-current');
    track.children[i].setAttribute('aria-current','true');
    const fav=$('[data-a=favourite]'), on=s.faves.has(p.key);
    fav.setAttribute('aria-pressed',on);
    fav.firstElementChild.setAttribute('fill',on?'currentColor':'none');
    s.zoom=1;
    main.style.transform='';
    inspect();
  }
  function position(n,update=false){
    offset=clamp(n,0,current.length-1);
    track.style.transform=`translateX(${-32*offset}px)`;
    if(update&&i!==Math.round(offset))show(Math.round(offset));
  }
  show(i);
  position(i);
  if(carry)carry();
  (withDetails?$('.detail button'):media).focus({preventScroll:true});
  if(!cuts())$('.viewer').animate([{opacity:0},{opacity:1}],{duration:200,easing:'ease-in-out'});
  // Stop a live glide without discarding focus, zoom, chromeless mode or Undo.
  strip.finishMotion=()=>{
    cancelAnimationFrame(tick);
    track.style.transition='none';
    position(i);
  };
  function tap(n){
    show(n);
    track.style.transition=cuts()?'none':'transform 260ms cubic-bezier(.22,.25,0,1)';
    position(n);
  }
  function freeze(){
    stop();
    const transform=getComputedStyle(track).transform;
    const px=transform==='none'?0:new DOMMatrixReadOnly(transform).m41;
    track.style.transition='none';
    position(-px/32);
    void track.offsetWidth;
  }
  function settle(velocity){
    let t0=performance.now();
    const advance=t=>{
      const dt=clamp(t-t0,0,32);
      t0=t;
      velocity*=Math.exp(-dt/195);
      const next=offset+velocity*dt;
      if(Math.abs(velocity)>.0009&&next>0&&next<current.length-1){
        position(next,true);
        tick=requestAnimationFrame(advance);
      }else{
        track.style.transition=cuts()?'none':'transform 140ms ease-out';
        position(i);
      }
    };
    if(cuts())position(i);
    else tick=requestAnimationFrame(advance);
  }
  strip.onpointerdown=e=>{
    if(!e.isPrimary)return;
    freeze();
    strip.setPointerCapture(e.pointerId);
    trail={x:e.clientX,base:offset,t:e.timeStamp,last:e.clientX,v:0,drag:false,k:e.target.closest('.thumb')?.dataset.id};
  };
  strip.onpointermove=e=>{
    if(!trail)return;
    const dx=e.clientX-trail.x;
    if(Math.abs(dx)>4)trail.drag=true;
    if(!trail.drag)return;
    position(trail.base-dx/32,true);
    const dt=e.timeStamp-trail.t;
    if(dt>0)trail.v=(trail.last-e.clientX)/32/dt;
    trail.t=e.timeStamp;
    trail.last=e.clientX;
  };
  strip.onpointerup=e=>{
    if(!trail)return;
    if(trail.drag)settle(e.timeStamp-trail.t>65?0:trail.v);
    else if(trail.k)tap(current.indexOf(lookup(trail.k)));
    else position(i);
    trail=null;
  };
  strip.onpointercancel=()=>{trail=null;position(i)};
  function pan(dx,dy){
    const w=media.clientWidth,h=media.clientHeight;
    const fit=Math.min(w/s.photo.ratio,h)*s.zoom;
    const maxX=Math.max(0,(fit*s.photo.ratio-w)/2),maxY=Math.max(0,(fit-h)/2);
    x=clamp(dx,-maxX,maxX);
    y=clamp(dy,-maxY,maxY);
    main.style.transform=`translate(${x}px,${y}px) scale(${s.zoom})`;
  }
  function zoom(x0,y0){
    const r=media.getBoundingClientRect();
    s.zoom=s.zoom===1?2.31:1;
    pan((r.x+r.width/2-x0)*(s.zoom-1),(r.y+r.height/2-y0)*(s.zoom-1));
    inspect();
  }
  media.zoomCentre=()=>zoom(media.getBoundingClientRect().x+media.clientWidth/2,media.getBoundingClientRect().y+media.clientHeight/2);
  let lastTap=0;
  media.onpointerdown=e=>{
    if(!e.isPrimary)return;
    freeze();
    position(i);
    media.setPointerCapture(e.pointerId);
    start={x:e.clientX,y:e.clientY,panX:x,panY:y};
  };
  media.onpointermove=e=>{
    if(!start||!e.isPrimary)return;
    const dx=e.clientX-start.x,dy=e.clientY-start.y;
    if(Math.max(Math.abs(dx),Math.abs(dy))<5&&!start.moved)return;
    start.moved=true;
    media.classList.add('drag');
    if(s.zoom>1){pan(start.panX+dx,start.panY+dy);return}
    if(s.details)return;
    const dir=dx<0?1:-1, next=current[i+dir];
    let other=$('#neighbor');
    if(Math.abs(dx)>Math.abs(dy)&&next){
      if(!other){
        other=document.createElement('img');
        other.id='neighbor';
        other.alt='';
        media.append(other);
      }
      if(other.getAttribute('src')!==next.src)other.src=next.src;
      const shift=media.clientWidth+12;
      other.style.transform=`translateX(${dx+dir*shift}px)`;
      main.style.transform=`translateX(${dx}px)`;
      position(i-dx/shift);
    }else{
      other?.remove();
      main.style.transform=dy>0&&Math.abs(dy)>Math.abs(dx)?`translateY(${dy}px) scale(${Math.max(.7,1-dy/media.clientHeight)})`:'';
      position(i);
    }
  };
  function finish(){
    start=null;
    media.classList.remove('drag');
    $('#neighbor')?.remove();
    if(s.zoom===1)main.style.transform='';
    position(i);
  }
  media.onpointercancel=finish;
  media.onpointerup=e=>{
    if(!start||!e.isPrimary)return;
    const dx=e.clientX-start.x,dy=e.clientY-start.y, edge=s.zoom>1&&Math.abs(x-start.panX)<2;
    const moved=start.moved||Math.hypot(dx,dy)>8;
    finish();
    if(!moved){
      if(s.details){viewer(s.photo);return}
      if(e.timeStamp-lastTap<280&&lastTap){lastTap=0;zoom(e.clientX,e.clientY)}
      else{lastTap=e.timeStamp;tapTimer=setTimeout(()=>quiet(!s.quiet),275)}
      return;
    }
    lastTap=0;
    if(Math.abs(dx)>Math.abs(dy)&&Math.abs(dx)>50&&(s.zoom===1||edge)){
      const n=clamp(i+(dx<0?1:-1),0,current.length-1);
      if(s.details)viewer(current[n],true);
      else if(n!==i){show(n);position(n)}
    }else if(Math.abs(dy)>65&&Math.abs(dy)>Math.abs(dx)&&s.zoom===1){
      if(s.details)viewer(s.photo);
      else if(dy<0)viewer(s.photo,true);
      else back();
    }
  };
}
function go(name){
  stop();
  Object.assign(state,{page:name,scroll:0,anchor:null,selected:new Set(),photo:null,details:false,select:false});
  page();
  if(name==='search')$('#query').focus();
}
function back(){
  const s=S();
  stop();
  if($('.veil'))return closeSheet();
  if(s.details)return viewer(s.photo);
  if(s.photo){
    const p=s.photo;
    s.photo=null;
    page();
    highlight(p.key);
    transitionTile(phone.querySelector('[data-k="'+p.key+'"]'),p,false)?.();
    return;
  }
  if(s.select)return action('end');
  if(s.page==='album')return go(s.album==='Favourites'?'Collections':'Albums');
  if(s.page==='Albums')return go('Collections');
  if(s.page==='search')return go(s.origin||'Pictures');
  go('Pictures');
}
function action(a){
  const [cmd,arg]=a.split(':'),s=S();
  if($('.veil'))closeSheet();
  switch(cmd){
    case 'close': return;
    case 'back': return back();
    case 'Pictures':case 'Collections':case 'search':return go(cmd);
    case 'album': s.album=arg;return go(arg==='Albums'?'Albums':'album');
    case 'albumSort': s.byCount=!s.byCount;return page();
    case 'item': return viewer(lookup(arg));
    case 'details':return viewer(s.photo,!s.details);
    case 'viewerMore':return sheet('More',choice('details','Details')+choice('zoom',s.zoom===1?'Zoom in':'Zoom out')+choice('previous','Previous picture')+choice('next','Next picture'));
    case 'next':case 'previous':{
      const n=clamp(current.indexOf(s.photo)+(cmd==='next'?1:-1),0,current.length-1);
      return viewer(current[n],s.details);
    }
    case 'zoom':return $('.media').zoomCentre();
    case 'trash':{
      const i=current.indexOf(s.photo);
      s.undo=s.photo;
      s.deleted.add(s.photo.key);
      current=ordered();
      if(current.length)viewer(current[Math.min(i,current.length-1)]);
      else go('Pictures');
      return notice('Moved to Trash',true);
    }
    case 'undo': s.deleted.delete(s.undo.key);return viewer(s.undo);
    case 'favourite':{
      const p=s.photo;
      if(s.faves.has(p.key))s.faves.delete(p.key);
      else s.faves.add(p.key);
      const list=ordered();
      if(list.includes(p))return viewer(p,s.details);
      return list.length?viewer(list[0]):go('Collections');
    }
    case 'edit':return sheet('Edit',choice('mono',s.edited.has(s.photo.key)?'Remove monochrome':'Apply monochrome'));
    case 'mono':if(s.edited.has(s.photo.key))s.edited.delete(s.photo.key);else s.edited.add(s.photo.key);return viewer(s.photo);
    case 'share': return sheet('Share preview',`<p>${s.photo.name} · ${s.photo.size} MB</p><p>Mock selection only. Sharing is disabled in this reference.</p>`);
    case 'view':return sheet('Tile size',sizes.map((name,i)=>choice('level:'+i,name,s.level===i)).join(''));
    case 'level':{
      const bounds=phone.getBoundingClientRect();
      let el=phone.querySelector('[data-k="'+s.anchor+'"]');
      const box=el?.getBoundingClientRect();
      if(!box||box.bottom<bounds.top||box.top>bounds.bottom-100)el=point(bounds.left+bounds.width*.43,bounds.top+bounds.height*.46);
      if(!el)el=phone.querySelector('.tile');
      const r=el?.getBoundingClientRect();
      return density(+arg,el?.dataset.k,r?r.top+r.height/2-bounds.y:0);
    }
    case 'more':return sheet('Pictures',choice('select','Select')+choice('jump','Jump to photo'));
    case 'jump':return sheet('Jump to photo',current.map(p=>choice('jumpId:'+p.key,p.name+' · '+p.size+' MB')).join(''));
    case 'jumpId':return highlight(arg);
    case 'select':s.select=true;return page();
    case 'selectAll':s.selected=new Set(current.map(p=>p.key));return page();
    case 'saveSelection':s.selected.forEach(k=>s.faves.add(k));action('end');return notice('Added to Favourites');
    case 'end':s.select=false;s.selected.clear();return page();
    case 'sort':return sheet('Order',sorts.map((name,i)=>choice('order:'+i,name,s.sort===i)).join(''));
    case 'order':s.sort=+arg;s.rev=false;s.scroll=0;s.anchor=null;return page();
    case 'direction':if(s.sort===3)s.seed++;else s.rev=!s.rev;s.scroll=0;s.anchor=null;return page();
  }
}
phone.onclick=e=>{
  const button=e.target.closest('button');
  if(!button)return;
  const {a,k}=button.dataset;
  if(a==='search'&&state.page!=='search')state.origin=state.page;
  if(a)return action(a);
  if(!k)return;
  if(state.select){
    state.selected.has(k)?state.selected.delete(k):state.selected.add(k);
    page();
    highlight(k);
  }else viewer(lookup(k));
};
phone.onkeydown=e=>{
  if(e.key==='Escape'){e.preventDefault();return back()}
  if(!state.photo||$('.veil'))return;
  if(['ArrowRight','ArrowLeft'].includes(e.key)){
    e.preventDefault();
    action(e.key==='ArrowRight'?'next':'previous');
  }
  if(['Enter',' '].includes(e.key)&&e.target.classList.contains('media')){
    e.preventDefault();
    quiet(!state.quiet);
  }
};


function checkRating(){
  $('#total').textContent=records.filter(r=>r.result!=='Untested').length+' of '+records.length;
  $('#rating').querySelectorAll('button').forEach(el=>el.setAttribute('aria-pressed',el.textContent===records[route].result));
}
function setup(n){
  stop();
  activePinch=null;
  route=(n+cases.length)%cases.length;
  const [title,prompt,contract,source]=cases[route];
  $('#routes').value=route;
  $('#heading').textContent=title;
  $('#step').textContent=`0${route+1} / 0${cases.length}`;
  $('#prompt').textContent=prompt;
  $('#contract').textContent=contract;
  $('#source').textContent=source;
  $('#notes').value=records[route].note;
  checkRating();
  state={page:route===4?'Collections':'Pictures',level:2,sort:route===2?3:route===1?1:0,rev:false,
    seed:23,scroll:0,select:false,selected:new Set(),deleted:new Set(),faves:new Set(['s-fjord','s-coast','p103']),
    edited:new Set(),photo:null,anchor:null,query:''};
  page();
  if(route===2||route===3)viewer(current[route===2?13:2]);
}
$('#routes').innerHTML=cases.map(([t],i)=>`<option value="${i}">${i+1}. ${t}</option>`).join('');
$('#routes').onchange=e=>setup(+e.target.value);
$('#prev').onclick=()=>setup(route-1);
$('#next').onclick=()=>setup(route+1);
$('#restart').onclick=()=>setup(route);
for(const [id,key] of [['theme','dark'],['scale','big'],['reduce','cut']]){
  $('#'+id).onclick=e=>{
    e.currentTarget.setAttribute('aria-pressed',phone.classList.toggle(key));
    if(key==='cut')finishReducedMotion();
  };
}
function finishReducedMotion(){
  if(!cuts())return;
  phone.querySelector('.strip')?.finishMotion();
  for(const animation of phone.getAnimations({subtree:true}))animation.finish();
}
motion.addEventListener('change',finishReducedMotion);
$('#rating').onclick=e=>{
  if(e.target.tagName!=='BUTTON')return;
  const {page,photo,anchor,level,seed,sort,rev}=state;
  Object.assign(records[route],{result:e.target.textContent,
    observed:{page,selectedIds:[...state.selected],selecting:state.select,photo:photo?.key||null,anchor,size:sizes[level],seed,sort:sorts[sort],reverse:rev,controls:phone.className,viewport:[phone.clientWidth,phone.clientHeight],motionReduced:cuts()}});
  checkRating();
};
$('#notes').oninput=e=>records[route].note=e.target.value;
$('#download').onclick=()=>{
  const link=document.createElement('a');
  link.href=URL.createObjectURL(new Blob([JSON.stringify({format:'atlas-reference/1',scope:'Manual checks against a browser reference',records},null,2)],{type:'application/json'}));
  link.download='Atlas-review.json';
  link.click();
  setTimeout(()=>URL.revokeObjectURL(link.href),2000);
};
const overlay=$('#compare');
function removeCapture(){
  if(overlay.src)URL.revokeObjectURL(overlay.src);
  overlay.removeAttribute('src');
  overlay.hidden=true;
  $('#ratio').textContent='';
}
$('#clear').onclick=()=>{removeCapture();$('#upload').value=''};
$('#opacity').oninput=e=>overlay.style.opacity=e.target.value/100;
$('#upload').onchange=e=>{
  removeCapture();
  const file=e.target.files[0];
  if(!file)return;
  overlay.onload=()=>{
    overlay.style.opacity=$('#opacity').value/100;
    overlay.hidden=false;
    measure();
  };
  overlay.onerror=()=>{removeCapture();$('#ratio').textContent='Capture cannot be decoded. Choose a PNG, JPEG or WebP.'};
  overlay.src=URL.createObjectURL(file);
};
function measure(){
  $('#dimensions').textContent=`${phone.clientWidth} × ${phone.clientHeight} CSS px`;
  if(overlay.hidden)return;
  const w=overlay.naturalWidth,h=overlay.naturalHeight;
  const mismatch=Math.abs(w/h-phone.clientWidth/phone.clientHeight)>.006;
  $('#ratio').textContent=`${w} × ${h} · ${mismatch?'Different aspect ratio. Capture fits within the frame.':'Matching aspect ratio.'}`;
}
new ResizeObserver(measure).observe(phone);
setup(0);

$('#reference').onclick=e=>{
  e.target.setAttribute('aria-pressed',$('#device').classList.toggle('reference'));
};
