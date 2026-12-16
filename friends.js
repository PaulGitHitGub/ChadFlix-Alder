'use strict';
/* ===== Letterboxd: the Friends row and All Activity (MainActivity, LetterboxdLanding, LetterboxdText, Stremboxd) =====
   Two made-up friends (owner: Mike and Katie). Entries are ratings, watches and watchlist adds; some carry a short made-up review.
   The films are the demo's real titles. */
const DAY = 86400000;
const midnight = t => { const d = new Date(t); d.setHours(0, 0, 0, 0); return d.getTime(); };
const TODAY = midnight(Date.now());
const seenFriends = new WeakSet(); // demo activity is fixed for this visit, separately for each profile
const isFresh = a => !seenFriends.has(PROFILES[PROFILE]) && a.day >= TODAY;
const freshCount = () => ENTRIES.filter(e => isFresh(e.act)).length;
function tabLabel(t) {
  if (t.id !== 'calendar' && t.id !== 'letterboxd') return t.label;
  const count = t.id === 'calendar' ? readyShows().length : friendsOn() && freshCount();
  const icon = t.id === 'calendar' ? calendarIcon :
    svg(36,36,'0 0 500 500','<path fill="currentColor" fill-rule="evenodd" d="M250,0 A250,250 0 1,1 250,500 A250,250 0 1,1 250,0 Z M131.08,180 A70.08,70 0 1,1 131.08,320 A70.08,70 0 1,1 131.08,180 Z M250,180 A70.08,70 0 1,1 250,320 A70.08,70 0 1,1 250,180 Z M368.92,180 A70.08,70 0 1,1 368.92,320 A70.08,70 0 1,1 368.92,180 Z"/>');
  return `<span class="releaseTab" role="img" aria-label="${t.label}">${icon}</span>` + (count ? `<span class="friend-count">${count > 9 ? '9+' : count}</span>` : '');
}
// [film (FILMS index or ID), friend, what, stars, liked, days ago, review]; what: 'rated' | 'watched' | 'watchlist' | 'activity'
const ACTIVITY = [
  [4, 'Mike', 'rated', '★★★★', false, 0, null],
  [12, 'Katie', 'rated', '★★★★½', false, 0, 'Smart, tense and very well paced.'],
  ['m940009', 'Katie', 'rated', '★★★', false, 0, null],
  [29, 'Katie', 'watchlist', null, false, 0, null],
  [7, 'Mike', 'rated', '★★★★', false, 1, 'Slow start, but the last act pays it all off.'],
  [27, 'Katie', 'rated', '★★★½', false, 1, null],
  [15, 'Mike', 'rated', '★★★★★', false, 1, 'A fun rewatch. It holds up well.'],
  [8, 'Katie', 'rated', '★★★★', true, 1, null],
  [5, 'Mike', 'watched', null, false, 2, 'Tighter than I expected.'],
  [2, 'Katie', 'rated', '★★★★', false, 3, null],
  [3, 'Katie', 'watchlist', null, false, 3, null],
  [31, 'Mike', 'rated', '★★★½', false, 3, 'Great performances all round, if a little long.'],
  [9, 'Mike', 'rated', '★★½', false, 4, null],
  [14, 'Katie', 'watched', null, false, 4, null],
  [24, 'Katie', 'rated', '★★★★', false, 5, 'Beautifully shot, and the score does a lot of the work.'],
  [0, 'Mike', 'rated', '★★★★½', false, 9, null],
  [18, 'Katie', 'rated', '★★★★', false, 10, 'Funnier than I remembered.'],
  [33, 'Mike', 'rated', '★★★', false, 12, null],
  [6, 'Katie', 'rated', '★★★½', false, 15, 'Quiet, patient and moving.'],
  [22, 'Katie', 'rated', '★★★★', false, 18, null],
  [11, 'Mike', 'rated', '★★★★½', false, 21, 'The world it builds is the real star here.'],
];
// Stremboxd.activity's action: stars make it Rated, a heart Liked, then Added to Watchlist, else Watched
const ENTRIES = ACTIVITY.map(([fi, name, what, stars, liked, ago, review]) => {
  const action = what === 'activity' ? null : stars ? 'Rated' : liked ? 'Liked' : what === 'watchlist' ? 'Added to Watchlist' : 'Watched';
  const film = typeof fi === 'number' ? FILMS[fi % FILMS.length] : filmById(fi);
  return Object.assign(Object.create(film), { act: { name, action, stars, liked, day: TODAY - ago * DAY, review } });
});
const LBX_ACTIONS = ['Rated', 'Watched', 'Reviewed', 'Liked', 'Added to Watchlist'];
const lbxMatches = (a, action) => action === 'Rated' ? a.stars != null : action === 'Liked' ? a.liked : action === 'Reviewed' ? a.review != null
  : action === 'Watched' ? a.action === 'Watched' : a.action === 'Added to Watchlist';
const initialOf = n => n.slice(0, 1).toUpperCase();
const STAR = ico('star', 20), HEART = ico('heart', 20);

/* The card's pill (LetterboxdText.pill): the friend's initial, ★ and the whole stars (½ after), ♥ when liked; a red dot when new */
function friendBadge(a) {
  let s = esc(initialOf(a.name));
  if (a.stars) s += `<i></i>${STAR}<i></i>${(a.stars.match(/★/g) || []).length || ''}${a.stars.endsWith('½') ? '½' : ''}`;
  if (a.liked) s += `${a.stars ? '<i class="s"></i>' : '<i></i>'}${HEART}`;
  return `<div class="fbadge${isFresh(a) ? ' new' : ''}">${s}</div>`;
}
/* "Maya  •  Rated ★★★★ ♥  •  Nov 25" (LetterboxdText.facts), then the title’s "Ends at" (titleFacts) */
function activityFacts(a) {
  const date = a.day >= TODAY ? 'Today' : a.day >= TODAY - DAY ? 'Yesterday' : new Date(a.day).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
  const detail = a.action && (a.action + (a.stars ? ' ' + a.stars : '') + (a.liked ? ' ♥' : ''));
  return [a.name, detail, date].filter(Boolean);
}
/* Under the focused card: the initial in Home's grey circle, the facts, then a review's quote in white over the plot */
function friendInfo(info, item, r) {
  const a = item.act;
  info.querySelector('.meta').innerHTML = `<span class="fini">${esc(initialOf(a.name))}</span>${titleFacts(r, item, activityFacts(a))}`;
  info.querySelector('.plot').innerHTML = a.review ? `<span class="rv">“${esc(a.review)}”</span><br>${esc(item.plot)}` : esc(item.plot);
}

/* The Letterboxd tab's first row: "Friends · 3 New", the All Activity tile ("9 This Week"), then every entry newest first */
const friendsOn = () => typeof lbxRowOn !== 'function' || lbxRowOn('Friends Activity');
function weekStart() { const d = new Date(TODAY); return TODAY - d.getDay() * DAY; } // en-US weeks start on Sunday
function dayOf(a) { return a.day >= TODAY ? 'Today' : a.day >= TODAY - DAY ? 'Yesterday' : a.day >= weekStart() ? 'This Week' : 'Earlier'; }
function friendsRow() {
  const fresh = freshCount(), week = ENTRIES.filter(e => dayOf(e.act) !== 'Earlier').length;
  return { kind: 'friends', title: 'Friends', heading: `Friends${fresh ? `<span class="nw"> · ${fresh} New</span>` : ''}`, items: ENTRIES,
    tile: ri => `<div class="card showing lbtile" data-go="c:${ri}:0"><div class="lt">All Activity${chevEnd(22)}</div>${week ? `<div class="lc">${week} This Week</div>` : ''}</div>` };
}

/* ===== All Activity (design B): "Friends Activity · Rated" over Home's day rows, newest first; the first row starts with a SHOWING tile
   whose menu ("Friends Activity · Showing") picks the friends and the actions. No Sort. ===== */
let FEED = null;
const feedFriends = () => [...new Set(ENTRIES.map(e => e.act.name))]; // newest first: the Friends list
const feedDefault = () => !FEED.friends.size && FEED.actions.size === 1 && FEED.actions.has('Rated');
function openFeed() {
  FEED = { friends: new Set(), actions: new Set(['Rated']), timer: 0, from: H.row }; // Rated and every friend on each visit
  H.feed = true; H.tab = 'feed'; H.row = 0; H.zone = 'rows';
  Object.keys(H.cols).forEach(k => { if (k.startsWith('feed:')) delete H.cols[k]; });
  buildHome();
}
function closeFeed() {
  clearTimeout(FEED.timer);
  H.feed = false; H.tab = 'letterboxd'; H.row = FEED.from; H.zone = 'rows'; FEED = null; // back on the All Activity tile
  buildHome();
}
/* "Rated, Liked" (All for none) in the actions' order; "Mike", or "Mike +1" for more (null for All) */
const actionsShown = () => FEED.actions.size ? LBX_ACTIONS.filter(a => FEED.actions.has(a)).join(', ') : 'All';
function friendsShown() { const s = feedFriends().filter(n => FEED.friends.has(n)); return s.length ? s[0] + (s.length > 1 ? ` +${s.length - 1}` : '') : null; }
// LetterboxdLanding.activityRows: the day rows of the picked friends and actions. The first row leads with the SHOWING tile; when
// nothing matches, it stays alone beside "Nothing Matches These Choices", so the remote is never stuck.
function feedRows() {
  const rows = ['Today', 'Yesterday', 'This Week', 'Earlier'].map(day => ({ kind: 'acts', title: day, items: ENTRIES.filter(e => dayOf(e.act) === day &&
    (!FEED.friends.size || FEED.friends.has(e.act.name)) && (!FEED.actions.size || [...FEED.actions].some(a => lbxMatches(e.act, a)))) })).filter(r => r.items.length);
  if (!rows.length) rows.push({ kind: 'acts', title: '', items: [], empty: true });
  Object.assign(rows[0], { tile: feedTile, open: () => activityMenu() });
  return rows;
}
const feedTile = ri => { const fr = friendsShown();
  return `<div class="card showing" data-go="c:${ri}:0"><div class="k">SHOWING</div><div class="v ftv">${esc(actionsShown())}</div>${fr ? `<div class="sub">${esc(fr)}</div>` : ''}<div class="menu">${MENU_ICON}</div></div>`; };
const feedTitle = () => `<div class="atitle">Friends Activity<span class="nw"> · ${esc([actionsShown(), friendsShown()].filter(Boolean).join(' · '))}</span></div>`;
const feedEmpty = () => `<div class="feedempty">Nothing Matches These Choices · Try Fewer of Them</div>`;
/* A pick shows in the title and the tile at once; the rows follow 300 ms after the last one, as Search's do */
function filtersChanged() {
  $('#topbar').innerHTML = feedTitle();
  const tile = $('#layer .row .card.showing'); if (tile) tile.outerHTML = feedTile(0).replace('class="card showing"', `class="${tile.className}"`);
  clearTimeout(FEED.timer);
  FEED.timer = setTimeout(flushFeed, 300);
}
function flushFeed() { if (!FEED || !FEED.timer) return; clearTimeout(FEED.timer); FEED.timer = 0; H.row = 0; H.cols['feed:0'] = 0; buildHome(); } // the remote on the tile
/* OK on the tile (MainActivity.activityMenu): "Friends   All  ›" (OK or Right opens the friends), a rule, then Rated (Default), All and
   the actions, ticked in place; All clears them and unticking the last goes back to Rated. Clear All Filters while a filter isn't its
   default. Back closes it onto the tile. */
const ACT_ROWS = ['Rated', null, 'Watched', 'Reviewed', 'Liked', 'Added to Watchlist']; // null: All
function activityMenu(focus) {
  const fr = friendsShown(), clear = !feedDefault();
  const picked = i => i > 0 && i <= ACT_ROWS.length && (ACT_ROWS[i - 1] ? FEED.actions.has(ACT_ROWS[i - 1]) : !FEED.actions.size);
  const items = ['Friends', ...ACT_ROWS.map(a => a ? a + (a === 'Rated' ? ' (Default)' : '') : 'All'), ...(clear ? ['Clear All Filters'] : [])];
  choose({ title: 'Friends Activity · Showing', maxHeight: 0.85, items, stay: true, ticks: picked,
    focus: focus != null ? Math.min(focus, items.length - 1) : Math.max(1, items.findIndex((_, i) => picked(i))),
    html: i => i === 0 ? `Friends   <em class="${fr ? 'set' : ''}">${esc(fr || 'All')}</em>  ›` : null,
    rule: i => i === 1 || i === ACT_ROWS.length + 1, dim: i => i === ACT_ROWS.length + 1,
    right: i => i === 0 ? friendsMenu : null, back: flushFeed,
    pick: i => {
      if (i === 0) return friendsMenu();
      if (i > ACT_ROWS.length) { FEED.friends.clear(); FEED.actions = new Set(['Rated']); closeChoose(); filtersChanged(); return flushFeed(); }
      const a = ACT_ROWS[i - 1];
      if (!a) FEED.actions.clear(); else if (!FEED.actions.delete(a)) FEED.actions.add(a);
      if (a && !FEED.actions.size) FEED.actions.add('Rated');
      filtersChanged(); activityMenu(i); // the ✓ and Clear All Filters follow at once
    } });
}
/* Friends ›: All (Default), then the feed's friends with their initials, ticked in place; Left or Back come back on the Friends line */
function friendsMenu() {
  const names = feedFriends(), back = () => activityMenu(0);
  choose({ title: 'Friends Activity · Friends', header: true, items: ['All (Default)', ...names], stay: true,
    ticks: i => i === 0 ? !FEED.friends.size : FEED.friends.has(names[i - 1]), focus: Math.max(0, names.findIndex(n => FEED.friends.has(n)) + 1),
    mark: i => i ? `<span class="imark">${esc(initialOf(names[i - 1]))}</span>` : '', left: back, back,
    pick: i => { if (i === 0) FEED.friends.clear(); else if (!FEED.friends.delete(names[i - 1])) FEED.friends.add(names[i - 1]); filtersChanged(); } });
}
