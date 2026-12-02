'use strict';
/* ===== Letterboxd: the Friends row and All Activity (MainActivity, LetterboxdLanding, LetterboxdText, Stremboxd) =====
   Two made-up friends (owner: Mike and Katie). Every entry is a rating; half also carry a short made-up review.
   The films are the demo's real titles. */
const DAY = 86400000;
const midnight = t => { const d = new Date(t); d.setHours(0, 0, 0, 0); return d.getTime(); };
const TODAY = midnight(Date.now());
const LAST_VISIT = TODAY; // the tab was last opened yesterday: today's entries are new (the red dot, "3 New")
// [film (FILMS index), friend, what, stars, liked, days ago, review]; what: 'rated' | 'watched' | 'watchlist' | 'activity'
const ACTIVITY = [
  [4, 'Mike', 'rated', '★★★★', false, 0, null],
  [12, 'Katie', 'rated', '★★★★½', false, 0, 'Smart, tense and very well paced.'],
  [20, 'Katie', 'rated', '★★★', false, 0, null],
  [7, 'Mike', 'rated', '★★★★', false, 1, 'Slow start, but the last act pays it all off.'],
  [27, 'Katie', 'rated', '★★★½', false, 1, null],
  [15, 'Mike', 'rated', '★★★★★', false, 1, 'A fun rewatch. It holds up well.'],
  [2, 'Katie', 'rated', '★★★★', false, 3, null],
  [31, 'Mike', 'rated', '★★★½', false, 3, 'Great performances all round, if a little long.'],
  [9, 'Mike', 'rated', '★★½', false, 4, null],
  [24, 'Katie', 'rated', '★★★★', false, 5, 'Beautifully shot, and the score does a lot of the work.'],
  [0, 'Mike', 'rated', '★★★★½', false, 9, null],
  [18, 'Katie', 'rated', '★★★★', false, 10, 'Funnier than I remembered.'],
  [33, 'Mike', 'rated', '★★★', false, 12, null],
  [6, 'Katie', 'rated', '★★★½', false, 15, 'Quiet, patient and moving.'],
  [22, 'Katie', 'rated', '★★★★', false, 18, null],
  [11, 'Mike', 'rated', '★★★★½', false, 21, 'The world it builds is the real star here.'],
];
// Stremboxd.activity's action: stars make it Rated, a heart Liked, then Added To Watchlist, else Watched
const ENTRIES = ACTIVITY.map(([fi, name, what, stars, liked, ago, review]) => {
  const action = what === 'activity' ? null : stars ? 'Rated' : liked ? 'Liked' : what === 'watchlist' ? 'Added To Watchlist' : 'Watched';
  return Object.assign(Object.create(FILMS[fi % FILMS.length]), { act: { name, action, stars, liked, day: TODAY - ago * DAY, review } });
});
const LBX_ACTIONS = ['Rated', 'Watched', 'Reviewed', 'Liked', 'Added To Watchlist'];
const lbxMatches = (a, action) => action === 'Rated' ? a.stars != null : action === 'Liked' ? a.liked : action === 'Reviewed' ? a.review != null
  : action === 'Watched' ? a.action === 'Watched' : a.action === 'Added To Watchlist';
const initialOf = n => n.slice(0, 1).toUpperCase();
const STAR = ico('star', 20), HEART = ico('heart', 20);

/* The card's pill (LetterboxdText.pill): the friend's initial, ★ and the whole stars (½ after), ♥ when liked; a red dot when new */
function friendBadge(a) {
  let s = esc(initialOf(a.name));
  if (a.stars) s += `<i></i>${STAR}<i></i>${(a.stars.match(/★/g) || []).length || ''}${a.stars.endsWith('½') ? '½' : ''}`;
  if (a.liked) s += `${a.stars ? '<i class="s"></i>' : '<i></i>'}${HEART}`;
  return `<div class="fbadge${a.day >= LAST_VISIT ? ' new' : ''}">${s}</div>`;
}
/* "Maya  •  Rated ★★★★ ♥  •  Nov 25" (LetterboxdText.facts) */
function activityFacts(a) {
  const date = a.day >= TODAY ? 'Today' : a.day >= TODAY - DAY ? 'Yesterday' : new Date(a.day).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
  const detail = a.action && (a.action + (a.stars ? ' ' + a.stars : '') + (a.liked ? ' ♥' : ''));
  return [a.name, detail, date].filter(Boolean).join('  •  ');
}
/* Under the focused card: the initial in Home's grey circle, the facts, then a review's quote in white over the plot */
function friendInfo(info, item) {
  const a = item.act;
  info.querySelector('.meta').innerHTML = `<span class="fini">${esc(initialOf(a.name))}</span>${esc(activityFacts(a))}`;
  info.querySelector('.plot').innerHTML = a.review ? `<span class="rv">“${esc(a.review)}”</span><br>${esc(item.plot)}` : esc(item.plot);
}

/* The Letterboxd tab's first row: "Friends · 3 New", the All Activity tile ("9 This Week"), then every entry newest first */
const friendsOn = () => typeof lbxRowOn !== 'function' || lbxRowOn('Friends Activity');
function weekStart() { const d = new Date(TODAY); return TODAY - d.getDay() * DAY; } // en-US weeks start on Sunday
function dayOf(a) { return a.day >= TODAY ? 'Today' : a.day >= TODAY - DAY ? 'Yesterday' : a.day >= weekStart() ? 'This Week' : 'Earlier'; }
function friendsRow() {
  const fresh = ENTRIES.filter(e => e.act.day >= LAST_VISIT).length, week = ENTRIES.filter(e => dayOf(e.act) !== 'Earlier').length;
  return { kind: 'friends', title: 'Friends', heading: `Friends${fresh ? `<span class="nw"> · ${fresh} New</span>` : ''}`, items: ENTRIES,
    tile: ri => `<div class="card showing lbtile" data-go="c:${ri}:0"><div class="lt">All Activity${chevEnd(22)}</div>${week ? `<div class="lc">${week} This Week</div>` : ''}</div>` };
}

/* ===== All Activity (design 1B): the band (Friends Activity, Friends ⌄, Action ⌄, Clear All Filters, Sort ⌄) over Home's day rows ===== */
let FEED = null;
const feedFriends = () => [...new Set(ENTRIES.map(e => e.act.name))]; // newest first: the Friends list
function openFeed() {
  FEED = { friends: new Set(), actions: new Set(), oldest: false, timer: 0, from: H.row }; // filters start clear on every visit
  H.feed = true; H.tab = 'feed'; H.row = 0; H.zone = 'rows';
  Object.keys(H.cols).forEach(k => { if (k.startsWith('feed:')) delete H.cols[k]; });
  buildHome();
}
function closeFeed() {
  clearTimeout(FEED.timer);
  H.feed = false; H.tab = 'letterboxd'; H.row = FEED.from; H.zone = 'rows'; FEED = null; // back on the All Activity tile
  buildHome();
}
// LetterboxdLanding.activityRows: the day rows of the whole feed, then only the picked friends and actions; Oldest First turns them round
function feedRows() {
  const rows = ['Today', 'Yesterday', 'This Week', 'Earlier'].map(day => {
    let items = ENTRIES.filter(e => dayOf(e.act) === day && (!FEED.friends.size || FEED.friends.has(e.act.name)) &&
      (!FEED.actions.size || [...FEED.actions].some(a => lbxMatches(e.act, a))));
    if (FEED.oldest) items = items.reverse();
    return { kind: 'acts', title: day, items };
  }).filter(r => r.items.length);
  return FEED.oldest ? rows.reverse() : rows;
}
const bandIds = () => ['friends', 'action', ...(FEED.friends.size || FEED.actions.size ? ['clear'] : []), 'sort'];
function feedBand() {
  const shown = feedFriends().filter(n => FEED.friends.has(n));
  const fv = !shown.length ? '<span class="v">All</span>' : shown.slice(0, 3).map(n => `<span class="ini">${esc(initialOf(n))}</span>`).join('') + (shown.length > 3 ? `<span class="v">+${shown.length - 3}</span>` : '');
  const av = FEED.actions.size ? LBX_ACTIONS.filter(a => FEED.actions.has(a)).join(', ') : 'All';
  const html = { friends: `<span class="k">Friends</span>${fv}${chevDown(18)}`, action: `<span class="k">Action</span><span class="v">${esc(av)}</span>${chevDown(18)}`,
    clear: 'Clear All Filters', sort: `<span class="k">Sort</span><span class="v">${FEED.oldest ? 'Oldest First' : 'Newest First'}</span>${chevDown(18)}` };
  return `<div class="bt">Friends Activity</div>` + bandIds().map((id, i) => `<div class="bp ${id}" data-go="t:${i}" data-id="${id}">${html[id]}</div>`).join('');
}
function styleBand() {
  const ids = bandIds();
  $('#topbar').querySelectorAll('.bp').forEach(el => {
    const i = ids.indexOf(el.dataset.id);
    el.classList.toggle('focus', H.zone === 'top' && i === H.top && !CH);
    el.classList.toggle('chosen', (el.dataset.id === 'friends' && FEED.friends.size > 0) || (el.dataset.id === 'action' && FEED.actions.size > 0));
  });
}
const feedEmpty = () => `<div class="a feedempty">Nothing Matches These Choices · Try Fewer Of Them</div>`;
function renderBand() {
  const id = H.zone === 'top' ? bandIds()[H.top] : null;
  $('#topbar').innerHTML = feedBand();
  if (id) H.top = Math.max(0, bandIds().indexOf(id));
  styleBand();
}
/* A pick shows in the band at once; the rows follow 300 ms after the last one, as Search's do */
function filtersChanged() {
  renderBand();
  clearTimeout(FEED.timer);
  FEED.timer = setTimeout(() => { if (!FEED) return; FEED.timer = 0; const id = bandIds()[H.top]; buildHome(); if (H.zone === 'top') { H.top = Math.max(0, bandIds().indexOf(id)); updateHome(); } }, 300);
}
function focusBand(id) { H.zone = 'top'; H.top = bandIds().indexOf(id); updateHome(); }
/* Under the pill: [title] list; Back closes onto the pill, or onto Clear All Filters when nothing matches */
function under(id) {
  const el = $(`#topbar .bp.${id}`);
  return { x: clamp(el.offsetLeft, 66, 1920 - 66 - 560), y: el.offsetTop + el.offsetHeight + 12 };
}
function afterList() { if (FEED && !feedRows().length && bandIds().includes('clear')) focusBand('clear'); else styleBand(); }
function pickMany(id, title, names, set, w, mark) {
  const p = under(id);
  choose({ title, items: ['All', ...names], ticks: i => i === 0 ? !set.size : set.has(names[i - 1]), focus: Math.max(0, names.findIndex(n => set.has(n)) + 1),
    w, x: p.x, y: p.y, stay: true, mark, back: afterList,
    pick: i => { if (i === 0) set.clear(); else if (!set.delete(names[i - 1])) set.add(names[i - 1]); filtersChanged(); } });
  styleBand();
}
function feedBandKey(k) {
  const ids = bandIds();
  if (k === 'Left') H.top = Math.max(0, H.top - 1);
  else if (k === 'Right') H.top = Math.min(ids.length - 1, H.top + 1); // Right stops at Sort
  else if (k === 'Down') {
    if (FEED.timer) { clearTimeout(FEED.timer); FEED.timer = 0; buildHome(); } // a pick inside its 300 ms: Down lands on the new rows
    if (!H.rows.length) return;
    H.zone = 'rows'; H.row = 0; H.cols['feed:0'] = 0;
  } else if (k === 'Back') return closeFeed();
  else if (k === 'OK') {
    const id = ids[H.top], names = feedFriends();
    if (id === 'friends') return pickMany('friends', 'Friends', names, FEED.friends, 480, i => i ? `<span class="imark">${esc(initialOf(names[i - 1]))}</span>` : '');
    if (id === 'action') return pickMany('action', 'Action', LBX_ACTIONS, FEED.actions, 560);
    if (id === 'clear') { FEED.friends.clear(); FEED.actions.clear(); H.top = ids.indexOf('sort') - 1; return filtersChanged(); } // the remote goes to Sort
    const p = under('sort');
    choose({ title: 'Sort', items: ['Newest First', 'Oldest First'], checked: FEED.oldest ? 1 : 0, w: 440, x: p.x, y: p.y, back: styleBand,
      pick: i => { if ((i === 1) !== FEED.oldest) { FEED.oldest = i === 1; filtersChanged(); } else styleBand(); } });
    return styleBand();
  } else return;
  updateHome();
}
/* Up from the top day row: the band's pill nearest above the card (Search's Down rule, turned round) */
function pillAbove() {
  const col = colOf(0), lead = Math.max(0, col - 1), mid = 66 + 320 * (col - lead) + 441;
  let best = 0, gap = 1e9;
  $('#topbar').querySelectorAll('.bp').forEach((el, i) => { const d = Math.abs(el.offsetLeft + el.offsetWidth / 2 - mid); if (d < gap) { gap = d; best = i; } });
  H.zone = 'top'; H.top = best; updateHome();
}
