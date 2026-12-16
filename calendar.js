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
  else if (myLists() || H.tab === 'movies') buildHome();
}
function releaseDetails(f) {
  const col = $('#details .dcol'), actions = col.querySelector('.dacts');
  col.querySelector('.dends').textContent = releaseWhen(f);
  actions.before(col.querySelector('.dicons'));
  DT.acts[0] = notifyLabel(f);
  actions.firstChild.innerHTML = bell + DT.acts[0];
  if (!col.querySelector('.notice')) actions.insertAdjacentHTML('afterend','<div class="notice"></div>');
  col.querySelector('.notice').textContent = notifications().has(f) ?
    'We’ll alert you in My Lists when a non-cam source is ready.' : 'No non-cam source found from your add-ons yet.';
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
  ['The Last of Us',4,'S3 · E1','The Coast','HBO','Season Premiere']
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
    homeOn = null;
    buildHome();
  }});
}
const tvLabel = q => q.all ? 'All Upcoming TV' : "Shows I'm Watching";
const filtersNow = () => cal.tv ? cal.tvFilters : cal.filters;
function agendaItems(q = filtersNow(), week = cal.week) {
  if (!cal.tv) return weekMovies(q,week);
  return episodes.filter(f => releaseDay(f) >= week && releaseDay(f) < week + 7 &&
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
      const acts = [...homeActs(r,f), ['Notify Me', () => showAlerts(f)]];
      return choose({title:named(f),items:acts.map(a => a[0]),pick:i => acts[i][1]()});
    }
  }
  if (r.notify) return choose({ title:f.t, items:['Open Details','Stop Notifying'], pick:i => i ? toggleNotify(f) : openDetails(f) });
  if (r.coming) return choose({ title:f.t, items:[notifications().has(f) ? 'Stop Notifying' : 'Notify Me','Add to a Watchlist','Hide Coming This Week'],
    pick:i => i === 0 ? toggleNotify(f) : i === 1 ? watchlistPicker(f) : hideRow(r) });
  cardMenu(r, f);
}
const defaults = {days:true, month:false, cinema:false, genre:'All Genres', foreign:false, popular:true, us:true, lists:false};
const cal = {tv:false, tvFilters:{days:true,all:false,month:false,genre:'All Genres'}, filters:{...defaults}, week:0, index:0, action:-1, show:'All'};
function weekMovies(filters = cal.filters, week = cal.week) {
  return releaseFilms.filter(f => releaseDay(f) >= week && releaseDay(f) < week + 7 && (!filters.month || releaseDay(f) <= 16) &&
    !!f.cinema === filters.cinema && (!filters.us || !f.abroad) && (filters.genre === 'All Genres' || f.g.includes(filters.genre)) &&
    (filters.foreign || f.lang === 'en' || f.pop >= 25) && (!filters.popular || f.pop >= 5 || f.votes >= 25) &&
    (!filters.lists || watchlists.some(l => l.films.includes(f)))).sort((a,b) => releaseDay(a)-releaseDay(b));
}
function comingWeek() {
  const items = weekMovies(defaults, 0);
  return {kind:'media', coming:true, title:'Coming This Week', subtitle:'US', items,
    tile:i => `<div class="card showing" data-go="c:${i}:0">${calendarIcon}<div class="v">Release<br>Calendar　›</div><small>${items.length} This Week</small></div>`,
    open:() => { Object.assign(cal,{fromMovies:true,tv:false,index:0,week:0,action:-1}); H.tab = 'calendar'; H.zone = 'rows'; buildHome(); }};
}
function enterCalendar() {
  H.zone = 'rows'; cal.action = 3; updateHome();
}
function calendarFilters() {
  const q = {...filtersNow()}, tv = cal.tv;
  const options = [...(tv ? [['TV Shows','all']] : []), ['Dates','month'],['Only Days with Releases','days'],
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
    ticks:i => i >= 5 && options[i] && q[options[i][1]], flip:change, html:i => {
      if (!options[i]) {
        const n = agendaItems(q,week()).length;
        return `<small class="calHint">${hint}</small>Show ${n} ${tv ? 'Episode' : 'Movie'}${n === 1 ? '' : 's'}　›`;
      }
      const [label,key] = options[i];
      const value = {all:tvLabel(q),month:q.month ? 'This Month' : 'This Week',days:q.days ? 'On' : 'Off',
        cinema:q.cinema ? 'Theatrical' : 'At Home',genre:q.genre,foreign:q.foreign ? 'Show' : 'Hide'}[key];
      return `<em class="direction" data-go="flip:${i}">${value ? '‹ '+value+' ›' : q[key] ? '' : 'Off'}</em>${label}`;
    }, pick:i => {
      if (options[i]) return change(i);
      closeChoose(); cal.week = week(); Object.assign(filtersNow(),q); cal.index = 0; cal.action = -1; drawCalendar();
    }});
}
function drawCalendar() {
  clearTimeout(homeEndsTimer); Trailer.stop(); $('#rail').hidden = true;
  const movies = agendaItems(), top = H.zone === 'top', q = filtersNow(), {tv,week} = cal;
  cal.index = clamp(cal.index, 0, Math.max(0,movies.length - 1));
  const f = movies[cal.index], day = f && releaseDay(f);
  if (!f && (cal.action === 2 || cal.action < 0)) cal.action = 1;
  setWash(f);
  let page = $('#calendar');
  if (!page) { page = document.createElement('div'); page.id = 'calendar'; $('#layer').append(page); }
  $('#topbar').classList.toggle('calAway', !top);
  page.classList.toggle('down',top);
  const focus = i => !top && cal.action === i ? 'focus' : '';
  const buttons = [`‹  ${week ? releaseDate(week) : 'This Week'}  ›`, 'Filters ›'];
  if (f) buttons.push(bell + (tv ? 'Notify Me' : notifyLabel(f)));
  const days = Array.from({length:q.month ? Math.min(7,17-week) : 7},(_,i) => week+i)
    .filter(d => !q.days || movies.some(m => releaseDay(m) === d));
  const tall = days.length <= 3, height = tall ? 304 : 224;
  const rows = days.map(d => {
    const list = movies.filter(m => releaseDay(m) === d), n = list.length;
    const visible = tv ? (tall ? 1 : 2) : (tall ? 4 : 6);
    const cards = list.slice(Math.max(0,list.indexOf(f)-visible+1)).map(m =>
      `<button class="${m === f ? focus(-1) : ''}" data-go="cal:card:${movies.indexOf(m)}">${posterArt(m,false)}
      ${notifications().has(m) ? bell : ''}</button>${tv || n === 1 ? `<div class="calMeta"><b>${esc(m.t)}</b>
      ${tv ? `${m.number} · ${m.service}<small>${m.title}</small><strong>${m.event || ''}</strong>` : m.g[0]}</div>` : ''}`).join('');
    return `<section class="${d === day ? 'selected' : ''}"><div>${d ? releaseDate(d,{weekday:'short'}) : 'Today'}<br>${releaseDate(d)}
      <small>${n} ${tv ? 'Show' : 'Movie'}${n === 1 ? '' : 's'}</small></div>${cards}</section>`;
  });
  const first = Math.max(0,days.indexOf(day)-(tall ? 2 : 3));
  const end = week + (q.month ? Math.min(6,16-week) : 6);
  const range = releaseDate(week) + '–' + (end > 16 ? releaseDate(end) : releaseDate(end,{day:'numeric'})) + (end > 16 ? ', 2027' : ', 2026');
  page.innerHTML = `<header><button class="mode ${focus(3)}" data-go="cal:action:3"><span class="${tv?'':'active'}">Movies</span><span class="${tv?'active':''}">TV</span></button>
    ${range}${!tv && q.us ? ' · US' : ''}</header>
    <nav>${days.map(d => `<span class="${day===d?'selected':''}">${releaseDate(d,{weekday:'short'})} ${releaseDate(d,{day:'numeric'})}</span>`).join('')}${tv ? `<label>${tvLabel(q)}</label>` : ''}</nav>
    ${f ? `<img class="calArt" src="${IMG('w1280',f.back)}"><h1>${esc(f.t)}</h1><strong>${tv ? f.event || 'New Episode' : q.cinema ? 'In Theaters' : 'Digital'} ${day ? 'on '+releaseDate(day,{weekday:'long',month:'short',day:'numeric'}) : 'Today, Dec 15'}</strong>
      <p>${tv ? [f.number,f.title,f.service].join(DOT) : [f.y,f.g[0],f.rt,f.cert].filter(Boolean).join(DOT)}</p><article>${esc(f.plot)}</article>` :
      `<h1>${tv ? 'No Upcoming Episodes' : 'No Matches'}</h1>`}
    <div class="calActions">${buttons.map((t,i) => `<button data-go="cal:action:${i}" class="${focus(i)}">${t}</button>`).join('')}</div>
    <div class="days" style="--height:${height}px">${rows.slice(first,first+4).join('')}</div>`;
}
function calendarClick(kind, i) {
  H.zone = 'rows'; cal.action = kind === 'card' ? -1 : i;
  if (kind === 'card') cal.index = i;
  calendarKey('OK');
}
function calendarKey(k) {
  const movies = agendaItems(), f = movies[cal.index], action = cal.action;
  const delta = k === 'Left' ? -1 : k === 'Right' ? 1 : 0;
  if (k === 'Back' && cal.fromMovies) {
    cal.fromMovies = false; H.tab = 'movies'; H.row = Math.max(0,tabRows('movies').findIndex(r => r.coming)); return buildHome();
  }
  if (k === 'Back' || (k === 'Up' && action === 3)) {
    if (cal.fromMovies && !TOP.some(t => t.id === 'calendar')) return calendarKey('Back');
    cal.fromMovies = false;
    H.zone = 'top'; H.top = TOP.findIndex(t => t.id === 'calendar'); return updateHome();
  }
  if (action === 3) {
    const tv = k === 'OK' ? !cal.tv : delta ? delta > 0 : cal.tv;
    if (tv !== cal.tv) { cal.tv = tv; cal.index = cal.week = 0; }
    if (k === 'Down') cal.action = f ? -1 : 1;
  } else if (action >= 0) {
    if (delta && action === 0) { cal.week = clamp(cal.week + delta * 7,0,14); cal.index = 0; }
    else if (delta) cal.action = action === 2 && delta > 0 ? -1 : clamp(action + delta,0,f ? 2 : 1);
    if (k === 'Down' && f) cal.action = -1;
    if (k === 'Up') cal.action = 3;
    if (k === 'OK' && action === 1) return calendarFilters();
    if (k === 'OK' && action === 2 && f) {
      if (cal.tv) return showAlerts(f);
      toggleNotify(f);
    }
    if (k === 'OK' && action === 0) return choose({title:'Dates',items:[...(cal.week ? ['Previous Week'] : []),'Today',...(cal.week < 14 ? ['Next Week'] : [])],focus:cal.week ? 1 : 0,
      pick:i => { const step = i - Number(cal.week > 0); cal.week = step ? cal.week + step*7 : 0; cal.index = 0; cal.action = 1; drawCalendar(); }});
  } else if (f) {
    if (k === 'OK') return openDetails(cal.tv ? SHOWS.find(s => s.id === f.id) : f);
    const row = movies.filter(m => releaseDay(m) === releaseDay(f)), col = row.indexOf(f);
    if (delta) {
      if (col + delta < 0) cal.action = 2;
      else if (row[col+delta]) cal.index += delta;
    } else if (k === 'Up' || k === 'Down') {
      const days = [...new Set(movies.map(releaseDay))], day = days[days.indexOf(releaseDay(f)) + (k === 'Up' ? -1 : 1)];
      const next = movies.filter(m => releaseDay(m) === day);
      if (next.length) cal.index = movies.indexOf(next[Math.min(col,next.length-1)]);
      else if (k === 'Up') cal.action = 3;
    }
  }
  drawCalendar();
}
