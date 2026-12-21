'use strict';
// Same fixed dates as the US demo catalog. No background lookups or actual alerts.
const ray = filmById('m940009');
ray.out = IN_THEATERS.get(ray.id);
releaseFilms.splice(4, 0, ray);
FILMS.push(foreignSample);
ALL_TITLES.push(foreignSample, ...releaseFilms.filter(f => f !== ray));
const bell = stroke(28, 'M3 17h18l-2-3V9a7 7 0 0 0-14 0v5z M10 20q2 3 4 0', 1.8);
const calendarIcon = stroke(36, 'M6,4H18Q21,4 21,7V19Q21,22 18,22H6Q3,22 3,19V7Q3,4 6,4ZM16,2V6M8,2V6M3,10H21', 2);
const releaseDay = f => (Date.parse(f.out) - Date.UTC(2026,11,15)) / 86400000;
const releaseDate = (day, options = {month:'short', day:'numeric'}) =>
  new Date(2026,11,15 + day).toLocaleDateString('en-US', options);
const shortDay = day => releaseDate(day, {weekday:'short', month:'short', day:'numeric'});
const distance = day => !day ? 'Today' : day === 1 ? 'Tomorrow' : `In ${day} Days`;
const releaseWhen = f => `Out ${shortDay(releaseDay(f))} (${distance(releaseDay(f))})`;
const alerts = new WeakMap();
function notifications() {
  const p = PROFILES[PROFILE];
  if (!alerts.has(p)) alerts.set(p, new Set());
  return alerts.get(p);
}
const notifyLabel = f => notifications().has(f) ? 'Notifying' : 'Notify Me';
function toggleNotify(f) {
  const saved = notifications();
  if (saved.has(f)) saved.delete(f); else saved.add(f);
  if (!saved.size) { cal.show = 'All'; H.cols['mylists:0'] = 0; }
  if (X) X.refreshHome = true;
  else if (myLists() || H.tab === 'movies' || H.tab === 'home') buildHome();
}
function releaseDetails(f) {
  const col = $('#details .dcol'), actions = col.querySelector('.dacts');
  col.querySelector('.dends').textContent = releaseWhen(f);
  actions.before(col.querySelector('.dicons'));
  DT.acts[0] = notifyLabel(f);
  actions.firstChild.innerHTML = bell + DT.acts[0];
  if (!col.querySelector('.notice')) actions.insertAdjacentHTML('afterend','<div class="notice"></div>');
  col.querySelector('.notice').textContent = notifications().has(f) ? '' : 'No non-cam source found from your add-ons yet.'; // Notifying: the button says it
}
function datedPoster(f, dim) {
  if (f.show) return posterArt(f,false) + '<div class="datecard">New Episode</div>';
  return `${posterArt(f,false)}<div class="datecard${dim ? ' dim' : ''}">${notifications().has(f) ? bell : ''}${releaseDate(releaseDay(f))}<br>${distance(releaseDay(f))}</div>`;
}
function notificationMenu() {
  const options = ['All', 'Ready', 'Waiting'];
  choose({title:'Notify Me',items:options,checked:options.indexOf(cal.show),pick:i => { cal.show = options[i]; buildHome(); }});
}
// Fixed example week from the TV design. Keep the catalog titles intact for Details.
const episodes = [
  ['Severance',3,'S2 · E5','Trojan’s Horse','Apple TV'],
  ['Shōgun',4,'S2 · E1','The Regent','FX','Season Premiere'],
  ['The Bear',5,'S4 · E10','Goodbye','Hulu','Finale'],
  ['Dark',1,'S1 · E1','Secrets','Netflix','Series Premiere'],
  ['Stranger Things',1,'S5 · E1','The Crawl','Netflix','Season Premiere'],
  ['Sherlock',2,'S5 · E1','The Visitor','BBC One','Season Premiere'],
  ['Arcane',3,'S1 · E1','Welcome to the Playground','Netflix','Series Premiere'],
  ['The Last of Us',16,'S3 · E1','The Coast','HBO','Season Premiere']
].map(([name,day,number,title,service,event],i) => ({
  ...SHOWS.find(f => f.t === name), out:`2026-12-${15+day}`, number,title,service,event, watching:i<3
}));
const showChoices = new WeakMap();
function choicesForShows() {
  const p = PROFILES[PROFILE];
  if (!showChoices.has(p)) showChoices.set(p,new Map());
  return showChoices.get(p);
}
const watching = f => episodes.some(e => e.id === f.id && e.watching);
const alertOn = f => choicesForShows().get(f.id) ?? (watching(f) && settingValue('episodeAlerts'));
const readyShows = () => SHOWS.filter(f => watching(f) && alertOn(f));
function showAlerts(f) {
  choose({title:'Episode Alerts',items:['On','Off'],checked:alertOn(f) ? 0 : 1,pick:i => {
    const enabled = i === 0;
    if (alertOn(f) !== enabled) choicesForShows().set(f.id,enabled);
    if (DT?.f === f) {
      const label = enabled ? 'Stop Notifying' : 'Notify Me';
      DT.acts[DT.acts.length-1] = label;
      $('#details .dacts').lastElementChild.textContent = label;
    }
    homeOn = null;
    buildHome();
  }});
}
const tvLabel = q => q.all ? 'All Upcoming TV' : "Shows I'm Watching";
const filtersNow = () => cal.tv ? cal.tvFilters : cal.filters;
function agendaItems(q = filtersNow(), week = cal.week) {
  if (!cal.tv) return weekMovies(q,week,q.month ? 17 : 365);
  return episodes.filter(f => releaseDay(f) >= week && releaseDay(f) < (q.month ? 17 : week + 365) &&
    (q.all ? f.event?.endsWith('Premiere') : f.watching || choicesForShows().get(f.id)) &&
    (q.genre === 'All Genres' || f.g.includes(q.genre))).sort((a,b) => releaseDay(a)-releaseDay(b));
}

function notificationRow() {
  const ready = readyShows(), waiting = [...notifications()], n = waiting.length + ready.length;
  if (!n) return;
  return {kind:'media', notify:true, title:'Notify Me', items:cal.show === 'Ready' ? ready : cal.show === 'Waiting' ? waiting : [...ready, ...waiting],
    tile:i => `<div class="card showing" data-go="c:${i}:0"><div class="k">SHOWING</div><div class="v">${cal.show}  •  ${n}</div><small>${ready.length} Ready  ·  ${waiting.length} Waiting</small></div>`};
}
function homeMenu(r, f) {
  if (f.series) return choose({ title:f.t, items:['Add to a Watchlist','Remove from ' + r.title],
    pick:i => i ? removePart(f) : watchlistPicker(f) });
  if (f.show) {
    if (r.notify) return showAlerts(f);
    if (!myLists()) {
      usedHoldOk();
      const acts = [...homeActs(r,f), [alertOn(f) ? 'Stop Notifying' : 'Notify Me', () => showAlerts(f)]];
      return choose({title:named(f),items:acts.map(a => a[0]),pick:i => acts[i][1]()});
    }
  }
  if (r.notify) return choose({ title:f.t, items:['Open Details','Stop Notifying'], pick:i => i ? toggleNotify(f) : openDetails(f) });
  if (r.coming) return choose({ title:f.t, items:[notifications().has(f) ? 'Stop Notifying' : 'Notify Me','Add to a Watchlist','Hide Coming This Week'],
    pick:i => i === 0 ? toggleNotify(f) : i === 1 ? watchlistPicker(f) : hideRow(r) });
  cardMenu(r, f);
}
const defaults = {month:false, cinema:false, genre:'All Genres', foreign:false, popular:true, us:true, lists:false};
const cal = {tv:false, tvFilters:{all:false,month:false,genre:'All Genres'}, filters:{...defaults}, week:0, index:0, action:-1, show:'All'};
function weekMovies(filters = cal.filters, week = cal.week, span = 7) {
  const popularHome = filters.us && !filters.cinema && filters.genre === "All Genres" && !filters.lists;
  return releaseFilms.filter(f => releaseDay(f) >= week && releaseDay(f) < week + span && (!filters.month || releaseDay(f) <= 16) &&
    !!f.cinema === filters.cinema && (!filters.us || !f.abroad) && (filters.genre === 'All Genres' || f.g.includes(filters.genre)) &&
    (filters.foreign || f.lang === 'en' || f.pop >= 25) && (!filters.popular || f.pop >= (popularHome ? 10 : 5) || f.votes >= (popularHome ? 50 : 25)) &&
    (!filters.lists || watchlists.some(l => l.films.includes(f)))).sort((a,b) => releaseDay(a)-releaseDay(b));
}
function comingWeek() {
  const items = weekMovies(defaults, 0);
  return {kind:'media', coming:true, title:'Coming This Week', subtitle:'US', items,
    tile:i => `<div class="card showing" data-go="c:${i}:0">${calendarIcon}<div class="v">Release<br>Calendar　›</div><small>${items.length} This Week</small></div>`,
    open:() => { Object.assign(cal,{fromTile:true,tv:false,index:0,week:0,action:-1}); H.tab = 'calendar'; H.zone = 'rows'; buildHome(); }};
}
function enterCalendar() {
  H.zone = 'rows'; cal.action = -1; updateHome();
}
function leaveCalendar() {
  const {fromTile,returnTab} = cal;
  cal.fromTile = false;
  H.tab = TOP.some(t => t.id === returnTab) ? returnTab : 'home';
  const row = fromTile ? tabRows(H.tab).findIndex(r => r.coming) : -1;
  H.zone = row >= 0 ? 'rows' : 'top';
  H.top = TOP.findIndex(t => t.id === H.tab);
  H.row = Math.max(0,row);
  if (row >= 0) H.cols[H.tab + ':' + row] = 0;
  buildHome();
}
function calendarFilters() {
  const q = {...filtersNow()}, tv = cal.tv;
  const options = [...(tv ? [['TV Shows','all']] : []), ['Dates','month'],
    ...(tv ? [] : [['Release Type','cinema']]),['Genre','genre'],...(tv ? [] : [['Lesser-Known Foreign Films','foreign'],
    ['Popular Movies Only','popular'],['US Releases Only','us'],['My Watchlists Only','lists']])];
  const genres = ['All Genres', ...new Set((tv ? episodes : releaseFilms).flatMap(f => f.g).sort())];
  const change = (i, k) => {
    if (!options[i]) return;
    const key = options[i][1];
    q[key] = key === 'genre' ? genres[(genres.indexOf(q.genre) + (k === 'Left' ? -1 : 1) + genres.length) % genres.length] : !q[key];
  };
  const week = () => q.month !== filtersNow().month ? 0 : cal.week;
  const hint = tv ? 'All Upcoming TV includes series premieres and new seasons of popular shows.' :
    'Release dates include rentals and streaming. A date doesn’t guarantee a source in your add-ons.';
  choose({title:'Filters', header:true, x:568, w:784, maxHeight:.95, stay:true, items:[...options.map(r => r[0]), 'Show Results'],
    ticks:i => i >= 4 && options[i] && q[options[i][1]], flip:change, html:i => {
      if (!options[i]) {
        const n = agendaItems(q,week()).length;
        return `<small class="calHint">${hint}</small>Show ${n} ${tv ? 'Episode' : 'Movie'}${n === 1 ? '' : 's'}　›`;
      }
      const [label,key] = options[i];
      const value = {all:tvLabel(q),month:q.month ? 'This Month' : 'Upcoming',
        cinema:q.cinema ? 'Theatrical' : 'At Home',genre:q.genre,foreign:q.foreign ? 'Show' : 'Hide'}[key];
      return `<em class="direction" data-go="flip:${i}">${value ? '‹ '+value+' ›' : q[key] ? '' : 'Off'}</em>${label}`;
    }, pick:i => {
      if (options[i]) return change(i);
      closeChoose(); cal.week = week(); Object.assign(filtersNow(),q); cal.index = 0; cal.action = -1; drawCalendar();
    }});
}
// Pack whole dates together. Only a long date can continue across a line break.
function dateLines(items) {
  const wide = cal.tv && items.length <= 6;
  function pack(cols) {
    const rows = [[]];
    let line = rows[0];
    for (let i=0; i<items.length;) {
      const day = releaseDay(items[i]);
      let end = i+1;
      while (end < items.length && releaseDay(items[end]) === day) end++;
      while (i < end) {
        let room = cols-line.length;
        if (!room || (room < end-i && !wide && (end-i < 4 || room < 2))) {
          rows.push(line=[]); room = cols;
        }
        if (!wide && end-i === room+1) room--;
        for (let n=0; i<end && n<room; n++) line.push(i++);
      }
    }
    return rows;
  }
  let rows = pack(wide ? 2 : 5);
  // Keep the opening week's poster size as later dates scroll into view.
  const large = !rows[2] || releaseDay(items[rows[2][0]]) >= cal.week + 7;
  if (!large && !wide) rows = pack(6);
  return {rows,wide,large,row:rows.findIndex(r=>r.includes(cal.index))};
}
function drawCalendar() {
  clearTimeout(homeEndsTimer); Trailer.stop(); $('#rail').hidden = true;
  const items = agendaItems(), top = H.zone === 'top', q = filtersNow(), {tv,week} = cal;
  cal.index = clamp(cal.index,0,Math.max(0,items.length-1));
  const f = items[cal.index], blur = tv && settingValue('blurThumbnails');
  if (!f && cal.action < 0) cal.action = 1;
  setWash(f);
  const bar = $('#topbar');
  let page = $('#calendar');
  if (!page) {
    page = document.createElement('div'); page.id = 'calendar';
    bar.before(page); // the Home header paints and receives pointer input above the Calendar
  }
  bar.classList.toggle('calAway', !top);
  page.classList.toggle('down',top);
  const focus = i => !top && cal.action === i ? 'focus' : '';
  const {rows,row,large,wide} = dateLines(items);
  const visible = large ? 2 : 3;
  const first = clamp(cal.first || 0,Math.max(0,row-visible+1),Math.max(0,Math.min(row,rows.length-visible)));
  cal.first = first;
  const lines = rows.slice(first,first+visible).map(line => {
    const spans = [];
    for (const i of line) {
      const day = releaseDay(items[i]);
      if (spans.at(-1)?.day !== day) spans.push({day,cols:[]});
      spans.at(-1).cols.push(i);
    }
    return `<section>${spans.map(({day,cols})=>`<div class="span${day===releaseDay(f)?' selected':''}">
      <div class="dateHead"><b>${releaseDate(day,{day:'numeric'})}</b><span>${day ? releaseDate(day,{weekday:'short'}) : 'Today'}<br>${releaseDate(day,{month:'short'})}</span></div>
      <div class="covers">${cols.map(i=>{
        const m = items[i];
        return `<button class="${m===f?focus(-1):''}" data-go="cal:card:${i}">${posterArt(m,false)}${notifications().has(m)?bell:''}</button>
          ${wide?`<div class="calMeta"><b>${esc(m.t)}</b>${m.number} · ${m.service}<small>${m.title}</small><strong>${m.event || ''}</strong></div>`:''}`;
      }).join('')}</div></div>`).join('')}</section>`;
  }).join('');
  page.innerHTML = `    ${f ? `<img class="calArt" src="${IMG('w1280',f.back)}"><h1>${esc(f.t)}</h1>
      <p>${tv ? [f.number,f.title,f.service].join(DOT) : [f.y,f.g[0],f.rt,f.cert].filter(Boolean).join(DOT)}</p>
      <article class="${blur?'spoiler':''}">${blur?'':esc(f.plot)}</article>
      <div class="faces">${f.cast.slice(0,5).map(c=>`<div>${c.p?`<img src="${IMG('w185',c.p)}">`:`<b>${esc(initials(c.n))}</b>`}${esc(c.n)}</div>`).join('')}</div>` :
      `<h1>${tv ? 'No Upcoming Episodes' : 'No Matches'}</h1>`}
    <div class="calActions"><div><button class="mode ${focus(3)}" data-go="cal:mode:0"><span data-go="cal:mode:0" class="${tv?'':'active'}">Movies</span><span data-go="cal:mode:1" class="${tv?'active':''}">TV</span></button>
    <button class="${focus(1)}" data-go="cal:action:1">${tv && !q.all ? tvLabel(q) : "Filters"} ›</button></div>
    <div>${tv?`<button class="${focus(4)}" data-go="cal:action:4">Blur Spoilers<span class="sw${blur?' on':''}"><i></i></span></button>`:''}<button class="${focus(0)}" data-go="cal:action:0">${week?releaseDate(week):q.month?'This Month':'Upcoming'} ›</button></div></div>
    <div class="days ${large?'large':''}">${lines}</div>`;
}
function calendarClick(kind,i) {
  H.okDown = null;
  H.zone = 'rows';
  if (kind === 'mode') {
    cal.action = 3; return i && cal.tv ? drawCalendar() : calendarKey(i?'Right':'Left');
  }
  cal.action = kind === 'card' ? -1 : i;
  if (kind === 'card') cal.index = i;
  if (cal.action !== 4) drawCalendar(); // show the clicked focus before its menu or Details opens
  calendarKey('OK');
}
function calendarKey(k,o={}) {
  const items = agendaItems(), f = items[cal.index], action = cal.action;
  const delta = k === 'Left' ? -1 : k === 'Right' ? 1 : 0;
  if (k === 'Back' && (cal.fromTile || H.zone === 'top')) return leaveCalendar();
  const {rows,row} = dateLines(items);
  if (k === 'Back' || (k === 'Up' && (action===3 || action===1 || (action<0 && row===0)))) {
    if (cal.fromTile) return;
    H.zone = 'top'; H.top = TOP.findIndex(t => t.id === 'calendar'); return updateHome();
  }
  if (delta || k==='OK') cal.column = null;
  // The pills two by two: Movies | TV and Filters, then Blur Spoilers (TV only) and the Dates menu. Up and Down within a column,
  // Left and Right within a line, Right from a line's last to the poster selected; Up from the top line to the tab bar.
  if (action === 3) {
    if (delta && !o.rep) {
      if (delta > 0 && cal.tv) cal.action = 1;
      else if (cal.tv !== delta > 0) { cal.tv = delta > 0; cal.index = cal.week = 0; }
    } else if (k === 'OK') cal.action = f ? -1 : 1;
    else if (k === 'Down') cal.action = cal.tv ? 4 : 0;
  } else if (action === 4) {
    if (k === 'OK' && !o.rep) setSetting('blurThumbnails',!settingValue('blurThumbnails'));
    if (k === 'Right') cal.action = 0;
    if (k === 'Up') cal.action = 3;
  } else if (action === 1) {
    if (k === 'Left') cal.action = 3;
    if (k === 'Right' && f) cal.action = -1;
    if (k === 'Down') cal.action = 0;
    if (k === 'OK') return calendarFilters();
  } else if (action === 0) {
    if (k === 'Left' && cal.tv) cal.action = 4;
    if (k === 'Right' && f) cal.action = -1;
    if (k === 'Up') cal.action = cal.tv ? 1 : 3;
    if (k === 'OK') {
      const dates = [[filtersNow().month?'Today':'Upcoming',0]];
      if (cal.week) dates.push(['Previous Week',cal.week-7]);
      if (items.some(m=>releaseDay(m)>=cal.week+7)) dates.push(['Next Week',cal.week+7]);
      return choose({title:'Dates',items:dates.map(d=>d[0]),pick:i=>{
        cal.week = dates[i][1]; cal.index = 0; cal.action = -1; drawCalendar();
      }});
    }
  } else if (f) {
    const title = cal.tv ? SHOWS.find(s=>s.id===f.id) : f;
    if (k === 'OK') return holdOK(o,()=>openDetails(title),()=>choose({title:f.t,
      items:[(cal.tv?alertOn(f):notifications().has(f))?'Stop Notifying':'Notify Me','Add to a Watchlist'],
      pick:i=>{ if (i) return watchlistPicker(title); if (cal.tv) return showAlerts(f); toggleNotify(f); drawCalendar(); }}));
    const col = rows[row].indexOf(cal.index);
    if (delta) {
      const next = cal.index+delta;
      if (rows[row].includes(next) || (items[next] && releaseDay(items[next])===releaseDay(f))) cal.index = next;
      else if (delta<0) cal.action = 1;
    } else if (k === 'Up' || k === 'Down') {
      const next = rows[row+(k==='Up'?-1:1)];
      if (next) cal.index = next[Math.min(cal.column ??= col,next.length-1)];
    }
  }
  drawCalendar();
}
