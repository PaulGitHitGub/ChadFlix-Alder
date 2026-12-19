'use strict';
/* ===== The Notification Center (NotifyCenter, NotifyLog): the bell beside the gear on Home, Search and Calendar opens one panel
   over the page with Now Available films and New Episodes from Notify Me, newest first, under Today and Earlier. The rows are the
   app's demo-build pretend notifications on real titles; nothing here comes from a network check. OK opens the film or the show;
   × and Clear All remove notifications only, never Notify Me; Mark All Read clears the dots. Each profile keeps its own log. */
const MIN = 60000, HOUR = 60 * MIN, MID = ' · '; // the center's own separator (NotifyCenter), not Home's dot
const NOTICES = [ // [title ID, minutes ago, unread, what: film tier, or [season, first, last] for episodes]
  ['m693134', 25, true, '4K · Web'],
  ['s95396', 3 * 60, true, [2, 7, 7]],
  ['m872585', 7 * 60, false, '1080p · Web'],
  ['s136315', 30 * 60, true, [4, 1, 3]],
  ['m27205', 49 * 60, true, '4K · Web'],
  ['s66732', 4 * 24 * 60, false, [5, 8, 8]],
  ['m155', 6 * 24 * 60, false, '1080p · Web'],
  ['s1396', 9 * 24 * 60, false, [5, 16, 16]],
];
const noticeLogs = new WeakMap();
function noticeLog() {
  const p = PROFILES[PROFILE];
  if (!noticeLogs.has(p)) noticeLogs.set(p, NOTICES.map(([id, ago, unread, what]) =>
    ({ f: [...FILMS, ...SHOWS].find(t => t.id === id), ago, unread, what })).filter(n => n.f));
  return noticeLogs.get(p);
}
const unreadNotices = () => noticeLog().filter(n => n.unread).length;
const BELL_GLYPH = 'M12,22c1.1,0 2,-0.9 2,-2h-4c0,1.1 0.89,2 2,2zM18,16v-5c0,-3.07 -1.63,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68C7.64,5.36 6,7.92 6,11v5l-2,2v1h16v-1l-2,-2zM16,17H8v-6c0,-2.48 1.51,-4.5 4,-4.5s4,2.02 4,4.5v6z';
// The bell's red count on its mark's corner, as Letterboxd's; none at zero
const bellCount = () => { const n = unreadNotices(); return `<span class="friend-count tbcount bellcount"${n ? '' : ' hidden'}>${n > 9 ? '9+' : n}</span>`; };
function syncBells() {
  const n = unreadNotices();
  document.querySelectorAll('.bellcount').forEach(el => { el.hidden = !n; el.textContent = n > 9 ? '9+' : n; });
  document.querySelectorAll('.tb.bell').forEach(el => el.classList.toggle('ncopen', !!NC));
}
const agoLabel = m => m < 1 ? 'Just Now' : m < 60 ? `${m}m Ago` : m < 24 * 60 ? `${Math.floor(m / 60)}h Ago` : m < 48 * 60 ? 'Yesterday' : `${Math.floor(m / 1440)}d Ago`;
function noticeLine(n) {
  if (!Array.isArray(n.what)) return `<b>Now Available</b>${MID}${esc(n.what)}`;
  const [s, a, z] = n.what;
  if (a !== z) return `<b>New Episodes</b>${MID}S${s} E${a} – E${z}`;
  const ep = n.f.seasons?.find(x => x.s === s)?.episodes.find(e => e.e === a);
  return `<b>New Episode</b>${MID}${[`S${s} E${a}`, ep?.t.replace(/^Chapter \w+: /, '')].filter(Boolean).map(esc).join(MID)}`;
}
let NC = null; // { zone: 'list' | 'head' | 'empty', i, x (on the row's ×), h (header pill) }
function openCenter() {
  clearTimeout(homeSwitch); Trailer.stop();
  NC = { zone: noticeLog().length ? 'list' : 'empty', i: 0, x: false, h: 0 };
  drawCenter();
}
function closeCenter() {
  NC = null;
  $('#ncenter')?.remove();
  syncBells();
  if (X) { if (X.entry) drawEntry(); else renderExplore(false); } else updateHome();
}
function drawCenter() {
  let el = $('#ncenter');
  if (!el) { el = document.createElement('div'); el.id = 'ncenter'; $('#menu').before(el); }
  const log = noticeLog(), unread = unreadNotices();
  const heads = [...(unread ? ['Mark All Read'] : []), ...(log.length ? ['Clear All'] : [])];
  NC.h = clamp(NC.h, 0, Math.max(0, heads.length - 1));
  if (NC.zone === 'head' && !heads.length) NC.zone = 'empty';
  const on = (zone, i) => NC.zone === zone && NC.i === i;
  let groups = '', last = '';
  log.forEach((n, i) => {
    const group = n.ago < 24 * 60 ? 'Today' : 'Earlier';
    if (group !== last) { groups += `<h3>${group}</h3>`; last = group; }
    const focus = on('list', i);
    groups += `<div class="ncrow${focus ? ' focus' : ''}${n.unread ? ' unread' : ''}" data-go="nc:row:${i}"><i class="ncdot"></i>
      <div class="ncposter">${lazyImg('', IMG('w185', n.f.poster))}</div>
      <div class="nctext"><strong>${esc(n.f.t)}</strong><span>${noticeLine(n)}</span></div>
      <em>${agoLabel(n.ago)}</em>${focus ? `<button class="ncx${NC.x ? ' focus' : ''}" data-go="nc:x:${i}" aria-label="Clear">${stroke(26, 'M6,6L18,18M18,6L6,18', 2.4)}</button>` : ''}</div>`;
  });
  const kept = el.querySelector('.nclist')?.scrollTop || 0; // the list is drawn again: it keeps its place
  el.innerHTML = `<div class="ncscrim" data-go="nc:close"></div><section>
    <header><h2>Notifications${unread ? `<small>${MID}${unread} New</small>` : ''}</h2>
      ${heads.map((h, j) => `<button class="${NC.zone === 'head' && NC.h === j ? 'focus' : ''}" data-go="nc:head:${j}">${h}</button>`).join('')}</header>
    ${log.length ? `<div class="nclist">${groups}</div>` : `<div class="ncempty">${svg(96, 96, '0 0 24 24', `<path d="${BELL_GLYPH}"/>`)}<strong>All Caught Up</strong>
      <p>Now Available films and new episodes from Notify Me show up here.</p><button class="focus" data-go="nc:mylists">Open Notify Me</button></div>`}</section>`;
  loadLazy(el);
  const row = el.querySelector('.ncrow.focus'), list = el.querySelector('.nclist');
  if (list) list.scrollTop = kept;
  if (row && list) {
    const head = NC.i === 0 ? row.previousElementSibling : null; // the first row keeps Today over it
    const top = (head || row).offsetTop - list.offsetTop, bottom = row.offsetTop - list.offsetTop + row.offsetHeight;
    if (top < list.scrollTop) list.scrollTop = top;
    else if (bottom > list.scrollTop + list.clientHeight) list.scrollTop = bottom - list.clientHeight;
  }
  syncBells();
}
function openNotice(n) {
  n.unread = false;
  NC = null; $('#ncenter')?.remove(); syncBells();
  openDetails(n.f);
}
function openNotifyMe() {
  NC = null; $('#ncenter')?.remove();
  if (X) closeExplore();
  H.tab = 'mylists'; buildHome();
  const at = H.rows.findIndex(r => r.notify);
  H.zone = H.rows.length ? 'rows' : 'top'; H.row = Math.max(0, at);
  updateHome(); syncBells();
}
function centerKey(k, o = {}) {
  const log = noticeLog(), n = log[NC.i];
  if (k === 'Back') return closeCenter();
  if (NC.zone === 'empty') { if (k === 'OK') return openNotifyMe(); return; }
  if (NC.zone === 'head') {
    const heads = $('#ncenter header').querySelectorAll('button');
    if (k === 'Left') NC.h = Math.max(0, NC.h - 1);
    else if (k === 'Right') NC.h = Math.min(heads.length - 1, NC.h + 1);
    else if (k === 'Down') { NC.zone = 'list'; NC.i = 0; NC.x = false; }
    else if (k === 'OK' && !o.rep) {
      if (heads[NC.h].textContent === 'Mark All Read') log.forEach(m => { m.unread = false; }); // Clear All slides into its place, the remote with it
      else { log.splice(0); NC.zone = 'empty'; }
    }
  } else {
    if (k === 'Up') { if (NC.i) NC.i--; else { NC.zone = 'head'; NC.h = 0; NC.x = false; } }
    else if (k === 'Down') NC.i = Math.min(log.length - 1, NC.i + 1);
    else if (k === 'Right') NC.x = true;
    else if (k === 'Left') NC.x = false;
    else if (k === 'OK' && !o.rep) {
      if (!NC.x) return openNotice(n);
      log.splice(NC.i, 1);
      if (!log.length) NC.zone = 'empty';
      NC.i = Math.min(NC.i, log.length - 1);
    }
  }
  drawCenter();
}
function centerClick(g, a, b) {
  if (g !== 'nc') return;
  if (a === 'close') return closeCenter();
  if (a === 'mylists') return openNotifyMe();
  if (a === 'head') { NC.zone = 'head'; NC.h = +b; }
  else { NC.zone = 'list'; NC.i = +b; NC.x = a === 'x'; }
  centerKey('OK');
}
