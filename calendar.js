'use strict';
// Same fixed dates as the US demo catalog. No background lookups or actual alerts.
const ray = filmById('m940009');
ray.out = IN_THEATERS.get(ray.id);
releaseFilms.splice(4, 0, ray);
FILMS.push(foreignSample);
ALL_TITLES.push(foreignSample, ...releaseFilms.filter(f => f !== ray));
const bell = stroke(28, 'M3 17h18l-2-3V9a7 7 0 0 0-14 0v5z M10 20q2 3 4 0', 1.8);
const calendarIcon = stroke(36, 'M3 5h18v16H3z M3 10h18 M8 3v4 M16 3v4', 1.8);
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
  return `${posterArt(f,false)}<div class="datecard${dim ? ' dim' : ''}">${notifications().has(f) ? bell : ''}${releaseDate(releaseDay(f))}<br>${distance(releaseDay(f))}</div>`;
}
function notificationMenu() {
  const options = ['All', 'Ready', 'Waiting'];
  choose({title:'Notify Me',items:options,checked:options.indexOf(cal.show),pick:i => { cal.show = options[i]; buildHome(); }});
}
function notificationRow() {
  const n = notifications().size;
  if (!n) return;
  return {kind:'media', notify:true, title:'Notify Me', items:cal.show === 'Ready' ? [] : [...notifications()],
    tile:i => `<div class="card showing" data-go="c:${i}:0"><div class="k">SHOWING</div><div class="v">${cal.show}  •  ${n}</div><small>0 Ready  ·  ${n} Waiting</small></div>`};
}
function homeMenu(r, f) {
  if (f.series) return choose({ title:f.t, items:['Add to a Watchlist','Remove from ' + r.title],
    pick:i => i ? removePart(f) : watchlistPicker(f) });
  if (r.notify) return choose({ title:f.t, items:['Open Details','Stop Notifying'], pick:i => i ? toggleNotify(f) : openDetails(f) });
  if (r.coming) return choose({ title:f.t, items:[notifications().has(f) ? 'Stop Notifying' : 'Notify Me','Add to a Watchlist','Hide Coming This Week'],
    pick:i => i === 0 ? toggleNotify(f) : i === 1 ? watchlistPicker(f) : hideRow(r) });
  cardMenu(r, f);
}
const defaults = {month:false, cinema:false, genre:'All Genres', foreign:false, popular:true, us:true, lists:false};
const cal = {filters:{...defaults}, week:0, index:0, action:-1, show:'All'};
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
    open:() => { cal.fromMovies = true; H.tab = 'calendar'; H.zone = 'rows'; buildHome(); }};
}
function enterCalendar() {
  H.zone = 'rows'; cal.action = 1; updateHome();
}
function calendarFilters() {
  const q = {...cal.filters};
  const options = [['Dates','month'],['Release Type','cinema'],['Genre','genre'],['Lesser-Known Foreign Films','foreign'],
    ['Popular Movies Only','popular'],['US Releases Only','us'],['My Watchlists Only','lists']];
  const genres = ['All Genres', ...[...new Set(releaseFilms.flatMap(f => f.g))].sort()];
  const change = (i, k) => {
    if (!options[i]) return;
    const key = options[i][1];
    q[key] = key === 'genre' ? genres[(genres.indexOf(q.genre) + (k === 'Left' ? -1 : 1) + genres.length) % genres.length] : !q[key];
  };
  choose({title:'Filters', header:true, x:650, w:684, maxHeight:.95, stay:true, items:[...options.map(r => r[0]), 'Show Movies'],
    ticks:i => i >= 4 && i < 7 && q[options[i][1]], flip:change, html:i => {
      if (i === 7) { const n = weekMovies(q,q.month !== cal.filters.month ? 0 : cal.week).length; return `<small class="calHint">Release dates include rentals and streaming. A date doesn’t guarantee a source in your add-ons.</small>Show ${n} Movie${n === 1 ? '' : 's'}　›`; }
      const value = [q.month ? 'This Month' : 'This Week', q.cinema ? 'Theatrical' : 'At Home', q.genre, q.foreign ? 'Show' : 'Hide'][i];
      return `<em class="direction" data-go="flip:${i}">${value ? '‹ '+value+' ›' : q[options[i][1]] ? '' : 'Off'}</em>${options[i][0]}`;
    }, pick:i => {
      if (i < 7) return change(i);
      closeChoose(); Object.assign(cal,{week:q.month !== cal.filters.month ? 0 : cal.week, filters:q, index:0, action:1}); drawCalendar();
    }});
}
function drawCalendar() {
  clearTimeout(homeEndsTimer); Trailer.stop(); $('#rail').hidden = true;
  const movies = weekMovies(), top = H.zone === 'top';
  cal.index = clamp(cal.index, 0, Math.max(0,movies.length - 1));
  const f = movies[cal.index], q = cal.filters;
  if (!f && cal.action !== 0) cal.action = 1;
  setWash(f);
  let page = $('#calendar');
  if (!page) { page = document.createElement('div'); page.id = 'calendar'; $('#layer').append(page); }
  $('#topbar').classList.toggle('calAway', !top);
  page.classList.toggle('down',top);
  const buttons = [`‹  ${cal.week ? releaseDate(cal.week) : 'This Week'}  ›`, `Filters${q.genre !== 'All Genres' ? ' · '+q.genre : q.cinema ? ' · Theatrical' : ''} ›`, bell + (f ? notifyLabel(f) : 'Notify Me')];
  page.innerHTML = `<h2>Release Calendar <small>${releaseDate(cal.week,{month:'long',year:'numeric'})}${q.us ? '  •  US' : ''}</small></h2>
    ${f ? `<img class="calArt" src="${IMG('w1280',f.back)}"><h1>${esc(f.t)}</h1><strong>Out ${releaseDate(releaseDay(f),{weekday:'long',month:'short',day:'numeric'})}</strong>
      <p>${[f.y,f.g[0],f.rt,f.cert].filter(Boolean).join(DOT)}</p><article>${esc(f.plot)}</article>` : '<h1>No Matches</h1>'}
    <div class="calActions">${buttons.map((t,i) => `<button data-go="cal:action:${i}" class="${!top && cal.action === i ? 'focus' : ''}">${t}</button>`).join('')}</div>
    <div class="days">${Array.from({length:q.month ? Math.min(7,17-cal.week) : 7},(_,i) => {
      const day = cal.week+i, column = movies.filter(m => releaseDay(m) === day), active = column.indexOf(f);
      return `<div class="${active >= 0 ? 'selected' : ''}"><h3>${day ? shortDay(day) : 'Today, Dec 15'}</h3>
        ${column.slice(Math.max(0,active)).map(m => `<button class="${!top && cal.action < 0 && m === f ? 'focus' : ''}" data-go="cal:card:${movies.indexOf(m)}">${posterArt(m,false)}${notifications().has(m) ? bell : ''}</button>`).join('')}</div>`;
    }).join('')}</div>`;
}
function calendarClick(kind, i) {
  H.zone = 'rows'; cal.action = kind === 'card' ? -1 : i;
  if (kind === 'card') cal.index = i;
  drawCalendar(); calendarKey('OK');
}
function calendarKey(k) {
  const movies = weekMovies(), f = movies[cal.index], action = cal.action;
  const delta = k === 'Left' ? -1 : k === 'Right' ? 1 : 0;
  if (k === 'Back' && cal.fromMovies) {
    cal.fromMovies = false; H.tab = 'movies'; H.row = Math.max(0,tabRows('movies').findIndex(r => r.coming)); return buildHome();
  }
  if (k === 'Back' || (k === 'Up' && action >= 0)) {
    if (cal.fromMovies && !TOP.some(t => t.id === 'calendar')) return calendarKey('Back');
    cal.fromMovies = false;
    H.zone = 'top'; H.top = TOP.findIndex(t => t.id === 'calendar'); return updateHome();
  }
  if (action >= 0) {
    if (delta && action === 0) { cal.week = clamp(cal.week + delta * 7,0,14); cal.index = 0; }
    else if (delta) cal.action = clamp(action + delta,0,f ? 2 : 1);
    if (k === 'Down' && f) cal.action = -1;
    if (k === 'OK' && action === 1) return calendarFilters();
    if (k === 'OK' && action === 2 && f) toggleNotify(f);
    if (k === 'OK' && action === 0) return choose({title:'Dates',items:[...(cal.week ? ['Previous Week'] : []),'Today',...(cal.week < 14 ? ['Next Week'] : [])],focus:cal.week ? 1 : 0,
      pick:i => { const step = i - Number(cal.week > 0); cal.week = step ? cal.week + step*7 : 0; cal.index = 0; cal.action = 1; drawCalendar(); }});
  } else if (f) {
    if (k === 'OK') return openDetails(f);
    const next = movies[cal.index + (k === 'Up' ? -1 : 1)];
    if (delta) {
      const days = [...new Set(movies.map(releaseDay))], day = days[days.indexOf(releaseDay(f)) + delta];
      if (day != null) cal.index = movies.findIndex(m => releaseDay(m) === day);
    } else if (k === 'Up' || k === 'Down') {
      if (next && releaseDay(next) === releaseDay(f)) cal.index += k === 'Up' ? -1 : 1;
      else if (k === 'Up') cal.action = 1;
    }
  }
  drawCalendar();
}
