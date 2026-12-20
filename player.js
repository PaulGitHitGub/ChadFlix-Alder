'use strict';
/* ===== The player (PlayerActivity, PlayerMenu, LoadingType, DrainButton): a still in place of the video, a clock in place of the stream.
   Nothing streams: the sources, tracks and timings are made up; the layout and the keys are the app's. */
const RESUME = {}; // title id -> { at (ms), s, e }: where Back left it (Resume on the title page)
const WATCHED = new Set();
const watchedEpisodes = new Set();
const episodeId = (f, ep) => `${f.id}:${ep.s}:${ep.e}`;
const libraryFinished = f => WATCHED.has(f.id) && resumeOf(f) === 0;
const NEXT_EP = {}; // show id -> { s, e }: the episode after one watched to the end
const QUIET_EPISODES = 3; // episodes in a row that end with no key pressed: then "Still Watching?" waits before the next one
// Demo only: #quiet=2 starts the count at two, so the next episode that ends with no key pressed asks
let QUIET = +((location.hash.match(/quiet=(\d+)/) || [])[1] || 0);
const SKIP = 10000, SEEK_SETTLE = 600, HIDE = 5000, DWELL = 180;
const MIN_EPISODE_MS = 120000;
const SOURCES = [ // made-up sources; Settings → Streams → Highest Resolution skips the larger ones
  [2160, 'Blu-ray', 'HDR10', 'Dolby Digital+ 5.1', 18.4],
  [2160, 'Full Blu-ray', 'Dolby Vision', 'Dolby Atmos 7.1', 24.9],
  [1080, 'Web', '', 'DTS-HD 5.1', 6.2, ['es', 'en']],
  [720, 'Web', '', 'Stereo', 2.1],
  // Keep the preferred source first. The picker sorts these by size independently.
  [2160, 'Full Blu-ray', 'Dolby Vision', 'Dolby Digital+ 5.1', 78.6],
  [2160, 'Full Blu-ray', 'Dolby Vision', 'DTS-HD 5.1', 91.2, ['en', 'fr', 'hi']],
  [2160, 'Full Blu-ray', 'HDR10', 'DTS-HD 5.1', 86.1, ['en', 'fr', 'ru']],
  [2160, 'Full Blu-ray', 'Dolby Vision', 'DTS-HD 5.1', 83.4, ['en', 'fr']],
  [2160, 'Blu-ray', 'HDR10', 'Dolby Digital 5.1', 82.6, ['en', 'hi']],
  [2160, 'Blu-ray', 'HDR10+', 'Dolby Atmos 7.1', 47.9],
  [1080, 'Full Blu-ray', '', 'DTS-HD 5.1', 42.3, ['en', 'ru']],
  [2160, 'Web', 'HDR10', 'Dolby Atmos 7.1', 28.4, ['en']],
  [1080, 'Blu-ray', 'HDR10', 'Dolby Digital+ 5.1', 19.6, ['en']],
  [1080, 'Web', '', 'Dolby Digital+ 5.1', 10.6],
  [1080, 'Blu-ray', '', 'Dolby Digital', 8.8, ['en', 'es', 'fr']],
  [1080, 'Web', '', 'Stereo', 7.2],
  [720, 'Blu-ray', '', 'Dolby Digital 5.1', 4.7],
  [720, 'Web', '', 'Stereo', 2.3],
  [480, 'Web', '', 'Stereo', 0.87],
  [480, 'HDTV', '', 'Stereo', 0.61]
].map(([h, type, hdr, audio, gb, langs = ['en']], i) => ({
  h, q: h === 2160 ? '4K' : `${h}p`, type, hdr, audio, gb, langs,
  add: i === 2 || i === 3 ? 'Another Add-on' : 'Example Add-on'
}));
const sourcesFor = ep => ep ? SOURCES.slice(0, 4) : SOURCES.slice(4);
const LOOK = { size: ['Small', 'Medium', 'Large', 'Extra Large'], sizeV: [80, 100, 130, 160],
  color: ['White', 'Gray', 'Yellow', 'Cyan', 'Cream'], colorV: ['white', 'gray', 'yellow', 'cyan', 'cream'],
  ink: { white: '#FFFFFF', gray: '#BDBDBD', yellow: '#FFEB3B', cyan: '#4DE3EE', cream: '#F3E6C8' }, bg: ['On', 'Off'],
  pos: ['Black Bar', 'Low', 'Standard', 'High', 'Highest'], posV: ['bar', 'low', 'standard', 'high', 'highest'] };
// Subtitle Position: the share of the picture's height above its bottom (positionFraction). The demo's picture is 16:9, so Black Bar acts as Standard.
const subLift = pos => ({ low: .04, high: .16, highest: .28 })[pos] ?? .08;
// positionShown and nextPosition: with no bar to use, the Position row shows the step its subtitles take (Black Bar → Standard), and stepping skips Black Bar
const shownPos = () => { const s = sv('subPosition', 'low'); return s === 'bar' ? 'standard' : s; };
const sv = (k, d) => typeof settingValue === 'function' ? settingValue(k) : d; // Settings' value (settings.js), shared with the player's Appearance
const setSv = (k, v) => { if (typeof setSetting === 'function') setSetting(k, v); };

/* ===== Continue Watching: the first row on Movies (and Shows' own): most recently played first, the red bar at each card's foot =====
   Seeded with a made-up mix of popular titles; the player keeps it live (Back adds or moves a title, the end of a film takes it off). */
const CW_ORDER = [];
[[FILMS[1], .42], [SHOWS[0], .63, 2, 5], [FILMS[5], .18], [SHOWS[3], .3, 1, 4], [FILMS[9], .71], [SHOWS[6], .55, 3, 2], [FILMS[14], .27], [SHOWS[9], .12, 1, 7]]
  .forEach(([f, frac, s, e]) => { if (!f) return; RESUME[f.id] = { at: Math.round(frac * durOf(f, {s, e})), ...(f.show ? { s, e } : {}) }; CW_ORDER.push(f.id); });
function hideRow(r) {
  const title = r.genre || r.title;
  if (['movies', 'shows', 'services'].includes(H.tab)) {
    const list = CUSTOM[H.tab], at = list.on.indexOf(title);
    if (at < 0) return;
    list.on.splice(at, 1);
    list.off.push(title);
    list.off.sort();
  } else HIDDEN_ROWS.add(title);
  buildHome();
}

function durOf(f, ep = epOf(f)) {
  const mins = f.show && f.seasons.find(group => group.s === ep.s)?.episodes.find(x => x.e === ep.e)?.mins;
  return (mins || f.mins || (f.show ? 45 : 110)) * 60000;
}
const ALL_TITLES = [...FILMS, ...SHOWS, ...CF_SERVICES.shows];
const HIDDEN_CW = new Set();
function cwRow(tab) { // Movies (the start page) mixes films and shows; Shows has its own
  const items = CW_ORDER.map(id => ALL_TITLES.find(f => f.id === id)).filter(f => f && !HIDDEN_CW.has(f) && (RESUME[f.id] || NEXT_EP[f.id]) && (tab !== 'shows' || f.show));
  return items.length ? { kind: 'media', title: 'Continue Watching', cw: true, items } : null;
}
/* The card's time left (Cards.setTimeLeft/bindTab), Title Case: on a poster, a tab in the top-end corner ("2 New · 27 Min Left" for
   a show with new episodes); widened, it moves to the right over "Ends at". No foot under the poster. */
const NEW_EPS = {}; // show id -> new episodes (made up: one seeded show has 2)
if (SHOWS[3]) NEW_EPS[SHOWS[3].id] = 2;
function newEpisodeCount(f) { // Settings → New Episode Badges: Newly Aired (the seeded counts), Current Season (the episodes left in it) or Off
  const mode = settingValue('episodeBadges');
  if (!f.show || mode === 'off') return 0;
  if (mode === 'aired') return NEW_EPS[f.id] || 0;
  const position = RESUME[f.id] || NEXT_EP[f.id];
  if (!position && ![...watchedEpisodes].some(id => id.startsWith(f.id + ':'))) return 0;
  const aired = f.seasons.flatMap(({ s, episodes }) => s > 0 ? episodes.filter(episodeAired).map(({ e }) => ({ s, e })) : []);
  const lastSeen = aired.findLastIndex(ep => watchedEpisodes.has(episodeId(f, ep)) ||
    (position && (ep.s < position.s || (ep.s === position.s && ep.e < position.e))));
  if (lastSeen < 0 || lastSeen === aired.length - 1) return 0;
  const nextSeason = aired[lastSeen + 1].s;
  return aired.slice(lastSeen + 1).filter(ep => ep.s === nextSeason).length;
}
function episodeBadge(f) {
  const count = newEpisodeCount(f);
  return count ? `<div class="episode-badge">+${count}</div>` : '';
}
const cwLeft = (f, ep) => timeLeft(durOf(f, ep) - resumeOf(f)).replace(/\b[a-z]/g, c => c.toUpperCase());
const partlyWatched = f => resumeOf(f) > 0 && resumeOf(f) < durOf(f);
const cwTab = f => { const count = newEpisodeCount(f); return [count && `${count} New`, cwLeft(f)].filter(Boolean).join(' · '); }; // widened: "3 New · 47m Left"
const progressBar = f => `<div class="cwbar"><i style="width:${Math.max(2, resumeOf(f) / durOf(f) * 100)}%"></i></div>`;
const cwBar = f => (newEpisodeCount(f) ? `<div class="corner cwtab"><b>${newEpisodeCount(f)} New</b></div>` : '') + `<div class="cwtime"><b>${cwTab(f)}</b><span></span></div>` + (partlyWatched(f) ? progressBar(f) : ''); // a waiting episode has no bar
function timeLeft(ms) { const m = Math.floor(ms / 60000); return m < 1 ? 'Under 1m left' : `${runtimeLabel(m)} left`; } // "47m left", "2h 1m left"
/* A hidden story (HomeStyle.hiddenStory): blank lines, one fewer than the box's [lines], the last one short, the same for every title */
const hiddenStory = lines => `<div class="hid">${Array.from({ length: lines - 1 }, (_, i) => `<i${i === lines - 2 ? ' style="width:54%"' : i ? ' style="width:91%"' : ''}></i>`).join('')}</div>`;
/* Blur Episode Thumbnails also hides the story of an episode neither watched nor started */
const episodeSpoils = (f, ep) => f.show && sv('blurThumbnails', false) && !watchedEpisodes.has(episodeId(f, ep)) && !(RESUME[f.id]?.at > 0 && RESUME[f.id].s === ep.s && RESUME[f.id].e === ep.e);
/* The card gives the time left, and the line underneath gives the episode or film facts. */
function cwInfo(info, f, r) {
  const ep = epOf(f);
  const episode = f.show && f.seasons.find(group => group.s === ep.s)?.episodes.find(x => x.e === ep.e);
  info.querySelector('.meta').innerHTML = (f.show ? [`S${ep.s} E${ep.e}`, episode?.t || 'Episode ' + ep.e, r.cw ? null : partlyWatched(f) ? cwLeft(f) : runtimeLabel(durOf(f)/60000)] : [f.g[0], yearLabel(f), !partlyWatched(f) && f.rt, f.cert]).filter(Boolean).map(esc).join(SEP);
  if (!r.cw) info.querySelector('.meta').insertAdjacentHTML('beforeend', SEP + '<span class="ew">Ends at </span><b class="ec"></b>');
  const plot = info.querySelector('.plot');
  if (episodeSpoils(f, ep)) plot.innerHTML = hiddenStory(['movies', 'shows'].includes(H.tab) ? 4 : 3);
  else plot.textContent = episode?.plot || f.plot;
}
const cwOpen = f => f.show ? openDetails(f) : playTitle(f, false); // OK: a movie resumes at once, a show opens its title page
/* Hold OK (or right-click) on a title (MainActivity.rowMenu): the one poster menu, headed by the film and its year (A-910),
   then the screen's own rows: Remove from Continue Watching, a Home row's Hide <row> (not Continue Watching or Letterboxd). */
const named = f => f.y ? `${f.t} (${String(f.y).slice(0, 4)})` : f.t; // Screen.named: "Dune (2021)"
const rowName = r => [r.genre || r.title, r.subtitle || (r.kind === 'media' && r.genre && showingLists()[r.showing])].filter(Boolean).join(' · ');
/* Screen.posterActions: Add to a Watchlist, the Like row, then Remove from each watchlist holding the title (asks first) */
function posterActs(f, like) {
  return [['Add to a Watchlist', () => watchlistPicker(f)], like, ...watchlists.filter(l => l.films.some(t => t.id === f.id)).map(l => {
    const remove = `Remove from ${l.name}`;
    return [remove, () => choose({ title: remove, message: named(f), items: ['Cancel', remove], pick: i => {
      if (i !== 1) return;
      l.films = l.films.filter(t => t.id !== f.id);
      toast(`Removed from ${l.name}`);
      refreshWatchlists();
    } })];
  })];
}
function cardMenu(r, f) {
  usedHoldOk();
  if (myLists()) {
    const kind = f.show ? 'Shows' : 'Movies', acts = [];
    const remove = `Remove from Liked ${kind}`, ep = f.show ? epOf(f) : null, shown = () => { // the card stays under the remote after the mark
      buildHome();
      const index = H.rows[H.row].items.indexOf(f);
      if (index >= 0) { H.cols[`mylists:${H.row}`] = index + 1; updateHome(); }
    };
    acts.push(...posterActs(f, [remove, () => choose({ title: remove, message: named(f), items: ['Cancel', remove], pick: i => {
      if (i !== 1) return;
      LIKED.splice(LIKED.indexOf(f.id), 1);
      toast(`Removed from Liked ${kind}`);
      if (!likedOf(f.show).length) { H.row = 0; H.cols['mylists:0'] = 0; }
      buildHome();
    } })]));
    // then this list's Mark rows: a show names the one episode it can mark (never a missing one), then the whole show, until it is finished
    if (ep && !libraryFinished(f) && f.seasons.find(g => g.s === ep.s)?.episodes.some(x => x.e === ep.e)) acts.push([`Mark S${ep.s} E${ep.e} as Watched`, () => {
      const next = nextEp(f, ep);
      watchedEpisodes.add(episodeId(f, ep)); delete RESUME[f.id];
      if (next) NEXT_EP[f.id] = next; else { WATCHED.add(f.id); delete NEXT_EP[f.id]; }
      shown();
    }]);
    if (!libraryFinished(f)) acts.push([f.show ? 'Mark Show as Watched' : 'Mark as Watched', () => {
      WATCHED.add(f.id); delete RESUME[f.id]; delete NEXT_EP[f.id];
      f.seasons?.forEach(s => s.episodes.filter(episodeAired).forEach(e => watchedEpisodes.add(episodeId(f, {s: s.s, e: e.e}))));
      shown();
    }]);
    return choose({ title: named(f), items: acts.map(a => a[0]), pick: i => acts[i][1]() });
  }
  const acts2 = homeActs(r, f);
  choose({ title: named(f), items: acts2.map(a => a[0]), pick: i => acts2[i][1]() });
}
/* What a Home card's menu offers (MainActivity.menuActions); the Hold OK tip names the same */
function homeActs(r, f) {
  const kind = f.show ? 'Shows' : 'Movies', liked = LIKED.includes(f.id);
  const acts = posterActs(f, [`${liked ? 'Remove from' : 'Add to'} Liked ${kind}`, () => {
    if (liked) LIKED.splice(LIKED.indexOf(f.id), 1); else LIKED.unshift(f.id); // Liked rows show the newest first
    toast(`${liked ? 'Removed from' : 'Added to'} Liked ${kind}`);
  }]);
  if (r.cw) acts.push(['Remove from Continue Watching', () => { HIDDEN_CW.add(f); buildHome(); }]);
  if (!r.cw && (r.genre || r.title) && !H.feed && H.tab !== 'letterboxd') acts.push([`Hide ${rowName(r)}`, () => hideRow(r)]);
  return acts;
}

function resumeOf(f) { const r = RESUME[f.id]; return r ? r.at : 0; }
function epOf(f) { return RESUME[f.id] || NEXT_EP[f.id] || { s: 1, e: 1, at: 0 }; }
function playLabel(f) { // DetailsActivity: "Resume" once part-watched; a show adds its episode ("Play S1 E4")
  const base = resumeOf(f) ? 'Resume' : 'Play';
  if (!f.show) return base;
  const ep = epOf(f); return `${base} S${ep.s} E${ep.e}`;
}
function nextEp(f, ep) {
  const season = f.seasons.find(group => group.s === ep.s);
  const next = season?.episodes[season.episodes.findIndex(x => x.e === ep.e) + 1];
  const after = f.seasons.find(group => group.s > ep.s);
  const target = next || after?.episodes[0];
  return target && episodeAired(target) ? {s: next ? ep.s : after.s, e: target.e} : null;
}
function firstSource(ep) {
  const sources = sourcesFor(ep);
  return SOURCES.indexOf(sources.find(streamAllowed) || sources.at(-1));
}
/* Play / Resume / Start Over. "When I Press Play: Show Sources" lists the sources first (Settings → Streams). */
function playTitle(f, over, ep = f.show ? epOf(f) : null, pick = false) {
  const saved = RESUME[f.id];
  const at = !over && saved && (!ep || (ep.s === saved.s && ep.e === saved.e)) ? saved.at : 0;
  if (pick || sv('alwaysList', false)) return openStreams(f, ep, (i, streams) => {
    const progress = RESUME[f.id];
    const resume = !ep || (ep.s === progress?.s && ep.e === progress?.e) ? progress?.at : 0;
    openPlayer(f, ep, streams.played ? resume : at, i, streams);
    streams.played = true;
  });
  openPlayer(f, ep, at, firstSource(ep));
}

/* ===== StreamsActivity ===== */
let ST = null;
const STREAM_LANGS = { '': 'All Languages', en: 'English', es: 'Spanish', fr: 'French', hi: 'Hindi', ru: 'Russian' };
const streamAllowed = s => !sv('maxHeight', 0) || s.h <= sv('maxHeight', 0);
const streamSize = gb => gb >= 1 ? `${Math.round(gb)} GB` : `${Math.round(gb * 1000)} MB`;
const streamAudioLabel = (lang, original) => STREAM_LANGS[lang] + (lang && lang !== 'en' && lang === original ? ' (Original)' : '');
function openStreams(f, ep, pick, back) {
  const sources = sourcesFor(ep), codes = new Set(sources.flatMap(s => s.langs));
  const langs = ['', ...[...codes].sort((a, b) => STREAM_LANGS[a].localeCompare(STREAM_LANGS[b]))];
  ST = { f, ep, pick, back, sources, langs, lang: codes.has(f.lang) ? f.lang : '' };
  showStreams();
}
const episodeOf = (f, ep) => ep && f.seasons.find(s => s.s === ep.s)?.episodes.find(e => e.e === ep.e);
function showStreams() {
  const { f, ep } = ST, el = $('#streams');
  const episode = episodeOf(f, ep), art = episode?.still;
  const backdrop = IMG('w1280', f.back || f.poster);
  const mins = episode?.mins;
  const runtime = ep ? mins && runtimeLabel(mins) : f.rt;
  const facts = [ep && f.t, ep && `S${ep.s} E${ep.e}`, runtime].filter(Boolean).join(DOT);
  el.innerHTML = `<img class="start${art && ep && episodeSpoils(f, ep) ? ' blur' : ''}" src="${art ? IMG('w780', art) : backdrop}" alt=""${art ? ` onerror="this.onerror=null;this.classList.remove('blur');this.src='${backdrop}'"` : ''}>
    <div class="stscrim"></div><div class="stclock">${endsAt(0)}</div>
    <div class="stpanel">
      <div class="sthead"><div class="sttitle"><div>${esc(episode?.t || f.t)}</div><small>${esc(facts)}</small></div>
        <button class="stchip" tabindex="-1" data-go="st:-1"></button></div>
      <div class="stlist"></div>${scrollPill}
    </div>`;
  el.classList.remove('hidden');
  renderStreams();
}
const streamTag = (value, type) => value ? `<span class="sttag ${type}">${esc(value)}</span>` : '';
function renderStreams() {
  const st = ST, list = $('#streams .stlist'), pill = $('#streams .stchip'), raw = sv('addonText', false);
  const matches = st.sources.filter(s => !st.lang || s.langs.includes(st.lang));
  const best = matches.find(streamAllowed);
  st.rows = matches.sort((a, b) => b.gb - a.gb);
  st.focus ??= Math.max(0, st.rows.indexOf(best));
  pill.classList.toggle('selected', !!st.lang);
  pill.innerHTML = `<span>Audio</span><b>${esc(streamAudioLabel(st.lang, st.f.lang))}</b>${chevDown(22)}`;
  list.innerHTML = st.rows.map((s, i) => {
    const size = streamSize(s.gb);
    const lang = st.lang || (s.langs.length === 1 && s.langs[0] === st.f.lang) ? ''
      : s.langs.length >= 3 ? 'Multi Audio' : s.langs.map(code => STREAM_LANGS[code]).join(' + ');
    const formats = raw ? esc([s.add, `${s.h}p ${s.type}`, s.hdr, s.audio, size].filter(Boolean).join(' · '))
      : streamTag(s.hdr, 'video') + streamTag(s.audio.replace('Dolby Atmos 7.1', 'Atmos'), 'audio') + streamTag(lang, 'language');
    return `<div class="strow${s.h < 720 ? ' low' : ''}" data-go="st:${i}"><b>${s.q}</b>
      <div class="strelease">${s.type}${streamTag(s === best && 'Best Match', 'best')}</div>
      <div class="stsize"><b>${size}</b></div>
      <div class="stformats${raw ? ' raw' : ''}">${formats}</div></div>`;
  }).join('');
  list.scrollTop = 0;
  const pillScroll = $('#streams .scroll-pill');
  list.onscroll = () => updateStreamScroll(list, pillScroll);
  focusStream();
}
function updateStreamScroll(list, pill) {
  list.classList.toggle('scrolled', list.scrollTop > 0);
  list.classList.toggle('more', list.scrollHeight - list.clientHeight - list.scrollTop > 1);
  updateScrollPill(pill, list.clientHeight, list.scrollHeight, list.scrollTop);
}
function focusStream() {
  const list = $('#streams .stlist'), pill = $('#streams .stchip');
  const row = list.children[ST.focus];
  list.querySelector('.focus')?.classList.remove('focus');
  pill.classList.toggle('focus', !row);
  if (row) {
    if (document.activeElement === pill) pill.blur();
    row.classList.add('focus');
    if (ST.focus === 0) list.scrollTop = 0;
    else if (ST.focus === ST.rows.length - 1) list.scrollTop = list.scrollHeight;
    else list.scrollTop = clamp(list.scrollTop, row.offsetTop + row.offsetHeight + 56 - list.clientHeight, row.offsetTop - 40);
  }
  updateStreamScroll(list, $('#streams .scroll-pill'));
}
function streamsKey(k, o = {}) {
  const st = ST;
  if (k === 'Back' || (k === 'OK' && !o.rep && st.focus >= 0)) {
    ST = null; $('#streams').classList.add('hidden'); $('#streams').innerHTML = '';
    if (k === 'Back') return st.back?.();
    return st.pick(SOURCES.indexOf(st.rows[st.focus]), st);
  }
  if (k === 'OK' && !o.rep) {
    focusStream();
    return choose({ title: 'Audio', items: st.langs.map(code => STREAM_LANGS[code]), checked: st.langs.indexOf(st.lang), fit: true,
      pick: i => { st.lang = st.langs[i]; renderStreams(); } });
  }
  if (k === 'Down') st.focus = Math.min(st.focus + 1, st.rows.length - 1);
  else if (k === 'Up') st.focus = Math.max(-1, st.focus - 1);
  else return;
  focusStream();
}

/* ===== Open, tick, close ===== */
let PL = null, plTimer = 0;
function openPlayer(f, ep, at, src, streams = null) {
  const dur = durOf(f, ep), show = !!f.show;
  PROFILES[PROFILE].last = f.id;
  HIDDEN_CW.delete(f);
  CW_ORDER.splice(0, CW_ORDER.length, f.id, ...CW_ORDER.filter(id => id !== f.id)); // played: first in Continue Watching
  const chapters = show ? [0.2, 0.45, 0.7, 0.88].map((p, i) => ({ t: Math.round(dur * p), title: `Chapter ${i + 2}` }))
    : [0.11, 0.24, 0.36, 0.5, 0.63, 0.77, 0.9].map((p, i) => ({ t: Math.round(dur * p), title: `Chapter ${i + 2}` }));
  chapters.unshift({ t: 0, title: 'Chapter 1' });
  PL = { f, ep: ep ? { s: ep.s, e: ep.e } : null, src, streams, dur, pos: Math.min(at || 0, dur - 60000), playing: false, phase: 'start', phaseAt: performance.now(), pct: -1,
    shown: false, focus: 'btn', bi: 0, menu: null, info: false, scrubTo: -1, snap: false, rep: 0, last: performance.now(),
    btns: ['play', 'audio', 'info', ...(show && ep && nextEp(f, ep) ? ['next'] : []), 'stream'], // the dock, left to right
    chapters, segs: show ? [{ name: 'Skip Recap', start: 0, end: 8000, skipped: false }, { name: 'Skip Intro', start: 8000, end: 72000, skipped: false }] : [],
    skipOf: null, upAt: dur - clamp(dur / 30, 40000, 90000), upNext: false, upDismissed: false, // the made-up credits start: Next Episode opens there and fills to the end
    audio: 'a0', sub: show ? 's1' : 'off', exp: { audio: false, subs: false } };
  PL.room = typeof takeRoom === 'function' ? takeRoom() : null; // a Watch Party's film (room.js): React, Chat and People take the right
  if (PL.room) PL.btns = ['play', 'audio', 'info', 'react', 'chat', 'people'];
  PL.bi = PL.btns.indexOf('play');
  buildPlayer();
  if (PL.room) roomLayer();
  clearInterval(plTimer); plTimer = setInterval(plTick, 100);
}
function closePlayer(creditsExit = false) {
  const p = PL; if (!p) return;
  clearInterval(plTimer); clearTimeout(p.hideT); clearTimeout(p.seekT); clearTimeout(p.dwellT);
  const done = creditsExit || p.pos >= p.dur * 0.95, f = p.f;
  if (done && p.ep) watchedEpisodes.add(episodeId(f, p.ep));
  if (p.phase !== 'start' || p.pos > 0) {
    if (done) { WATCHED.add(f.id); delete RESUME[f.id]; const n = f.show && nextEp(f, p.ep); if (n) NEXT_EP[f.id] = n; else delete NEXT_EP[f.id]; }
    else if (p.pos > 60000) RESUME[f.id] = Object.assign({ at: p.pos }, p.ep || {});
    else if (p.ep && !RESUME[f.id]) NEXT_EP[f.id] = { s: p.ep.s, e: p.ep.e }; // left in its first minute: Play names this episode
  }
  PL = null;
  const el = $('#player'); el.classList.add('hidden'); el.innerHTML = '';
  if (creditsExit && X) X.refreshHome = true;
  if (DT && DT.f === f) {
    if (creditsExit && !X) buildHome();
    const guide = DT.guide;
    openDetails(f);
    if (guide) { DT.i = DT.acts.indexOf('More Episodes'); showGuide(guide); }
  }
  else if (!X && !SET) { // from Continue Watching: Home again, on the title just played (now first)
    buildHome();
    if (H.rows[H.row] && H.rows[H.row].cw) { H.cols[H.tab + ':' + H.row] = Math.max(0, H.rows[H.row].items.indexOf(f)); updateHome(); }
  }
  if (p.streams) { ST = p.streams; showStreams(); }
  if (p.room || p.roomLeft) roomClosed(p.room || p.roomLeft); // back where the room was opened
}
function plTick() {
  const p = PL; if (!p) return;
  const now = performance.now(), dt = now - p.last; p.last = now;
  if (p.exit) return;
  if (p.phase === 'start' || p.phase === 'buf') {
    const t = now - p.phaseAt, need = p.phase === 'start' ? 2600 : 900;
    const want = Math.min(99, Math.floor(t / (need - 300) * 100));
    if (want > p.pct && now - (p.pctAt || 0) >= 350) { p.prevPct = p.pct; p.pct = want; p.pctAt = now; renderLoading(); } // steps, as LoadingType's
    if (t >= need) started();
    return;
  }
  if (p.playing) {
    p.pos = Math.min(p.dur, p.pos + dt);
    if (p.pos >= p.dur) return ended();
  }
  checkSegments();
  if (p.shown && now - (p.drawnAt || 0) > 240) renderProgress();
}
function started() {
  const p = PL, first = p.phase === 'start';
  p.phase = 'play'; p.pct = -1;
  if (first) p.playing = true; // after a mid-play wait it stays as it was (paused stays paused)
  renderLoading();
  $('#player').classList.add('started');
  if (p.shown) showControls(null);
  else renderControls();
  checkSegments();
}
function ended() {
  const p = PL, n = p.f.show && nextEp(p.f, p.ep);
  p.pos = p.dur;
  if (!n) return closePlayer(); // Next Episode hidden with Back still plays on
  if (++QUIET >= QUIET_EPISODES) return showStill(n);
  playNext();
}
/* Still Watching? (PlayerActivity.showStillWatching): paused, bottom right, Play the next episode or Exit to Home */
function showStill(n) {
  const p = PL; p.still = { n, i: 0 }; p.playing = false; p.upDismissed = true; hideControls(true);
  renderStill();
}
function renderStill() {
  const p = PL, el = $('#player .pstill'); if (!el) return;
  const s = p.still; el.classList.toggle('on', !!s);
  if (!s) { el.innerHTML = ''; return; }
  const title = p.f.seasons.find(g => g.s === s.n.s)?.episodes.find(x => x.e === s.n.e)?.t || `Episode ${s.n.e}`;
  el.innerHTML = `<div class="cap">Still Watching?</div><div class="ttl">${esc(title)}</div><div class="why">${QUIET_EPISODES} episodes played with no remote press.</div>
    <div class="acts"><div class="pact${s.i === 0 ? ' focus' : ''}" data-go="pl:still:0">${ico('play', 32)}Play S${s.n.s} E${s.n.e}</div><div class="pact${s.i === 1 ? ' focus' : ''}" data-go="pl:still:1">Exit to Home</div></div>`;
}
function stillKey(k) {
  const s = PL.still;
  if (k === 'OK') return s.i === 0 ? playNext() : closePlayer();
  if (k === 'Back') return closePlayer();
  if (k === 'Left' || k === 'Right') s.i = k === 'Left' ? 0 : 1;
  renderStill();
}
function playNext() {
  const p = PL, n = nextEp(p.f, p.ep); if (!n) return;
  if (p.pos >= p.dur * .95) watchedEpisodes.add(episodeId(p.f, p.ep));
  delete RESUME[p.f.id];
  const f = p.f, src = p.src;
  clearInterval(plTimer);
  openPlayer(f, n, 0, src, p.streams);
}
/* A new source, or a long jump: the wait again (from the same second) */
function reload(src) { const p = PL; p.src = src; p.phase = 'start'; p.phaseAt = performance.now(); p.pct = -1; p.playing = false; hideControls(true); $('#player').classList.remove('started'); renderLoading(); }

/* ===== Layout ===== */
const clock = ms => { const s = Math.floor(ms / 1000); return s >= 3600 ? `${Math.floor(s / 3600)}:${String(Math.floor(s / 60) % 60).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}` : `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; };
const BTN = { stream: ['Change Source', 'layers'], audio: ['Audio & Subtitles', 'subtitles'], play: ['Pause', 'pause'], next: ['Next Episode', 'next'], info: ['Info', 'info'],
  react: ['React', 'react'], chat: ['Chat', 'chat'], people: ['People', 'people'] }; // a Watch Party's three (room.js)
const BAR_W = 1468;
function buildPlayer() {
  const p = PL, f = p.f, el = $('#player');
  const markers = [...p.chapters.slice(1), ...p.segs.filter(g => g.start > 0).map(g => ({ t: g.start, accent: true }))];
  if (p.btns.includes('next')) markers.push({ t: p.upAt, accent: true }); // the credits start
  // The dock (PlayerActivity.buildDock): each pill its icon and words, Info round; a guest's host in the middle of a Watch Party's row
  const btn = (id, i) => `<div class="pcell${id === 'play' ? ' prim' : ''}${id === 'info' ? ' round' : ''}" data-b="${id}"><div class="pbtn" data-go="pl:btn:${i}">${ico(BTN[id][1], 36)}${id === 'info' ? '' : `<span class="plab">${BTN[id][0]}</span>`}</div></div>`;
  const left = p.btns.slice(0, 3), right = p.btns.slice(3);
  el.innerHTML = `<img class="pv" src="${IMG('w1280', f.back)}" alt="" data-go="pl:wake">
    <div class="pshade" data-go="pl:wake"></div><div class="psample"><span>Your subtitles will look like this.</span></div><div class="pinfoshade"></div>
    <div class="pctl">
      <div class="ptop"></div><div class="pbot"></div>
      <div class="a pends"></div>
      <div class="a ptimes"></div><div class="a pchap"></div>
      <div class="a pbar" data-go="pl:bar"><div class="trk"></div>${p.segs.map(() => '<div class="seg"></div>').join('')}<div class="buf"></div><div class="pld"></div>${markers.map(m => `<i class="tk${m.accent ? ' accent' : ''}" data-at="${m.t}"></i>`).join('')}<div class="knob"></div></div>
      <div class="a pel"></div><div class="a prem"></div>
      <div class="pmenu"></div><div class="pinfo"></div>
      <div class="a pbtns">${left.map(id => btn(id, p.btns.indexOf(id))).join('')}<i class="pgap"></i>${p.room ? '<div class="phost"></div><i class="pgap"></i>' : ''}${right.map(id => btn(id, p.btns.indexOf(id))).join('')}</div>
    </div>
    <div class="pskip"></div><div class="pstill"></div><div class="pload"></div>
    <div class="pexit" role="dialog" aria-modal="true" aria-labelledby="pexit-title" aria-describedby="pexit-hint" inert>
      <div class="pexit-body"><h2 id="pexit-title">Exit?</h2>
        <div class="pexit-actions"><button class="stchip" data-go="pl:exit:no">No</button><button class="stchip" data-go="pl:exit:yes">Yes</button></div>
        <p class="pexit-hint" id="pexit-hint">No or <kbd>Back</kbd> to Resume</p>
      </div>
    </div>`;
  el.classList.remove('hidden', 'started', 'shown', 'exiting');
  const dialog = el.querySelector('.pexit');
  dialog.addEventListener('keydown', e => {
    if (e.key !== 'Tab') return;
    e.preventDefault();
    playerKey(e.target === el.querySelector('[data-go="pl:exit:no"]') ? 'Right' : 'Left', {});
  });
  el.querySelector('.pbar').addEventListener('click', e => { // a click on the bar seeks there
    if (!PL || PL.phase === 'start') return;
    e.stopPropagation();
    const r = e.currentTarget.getBoundingClientRect(), x = (e.clientX - r.left) / r.width;
    PL.focus = 'bar'; showControls(null); commitSeek(clamp(x, 0, 1) * PL.dur);
  });
  renderLoading(); renderControls(); renderProgress(); renderSample();
}

/* LoadingType: while a title starts, its name with a slow cream glint, a hairline that fills and the source's resolution · size · format chips (as on Sources);
   after a long jump, LOADING, the percent and where you are, in the middle */
function renderLoading() {
  const p = PL, el = $('#player .pload'); if (!el) return;
  if (p.phase === 'play') { el.className = 'pload'; el.innerHTML = ''; return; }
  const pct = p.pct >= 0 ? p.pct : 0, src = SOURCES[p.src];
  if (p.phase === 'start') {
    if (!el.classList.contains('start')) {
      const name = episodeOf(p.f, p.ep)?.t || p.f.t;
      el.className = 'pload start';
      el.innerHTML = `<div class="ltscrim"></div><div class="lt"><div class="ltn">${esc(name)}<span class="glint" aria-hidden="true">${esc(name)}</span></div>
        <div class="ltl"><div class="trk"></div><div class="fill"></div><div class="glint"></div><span class="pc"></span></div>
        <div class="lts">${[src.q, streamSize(src.gb)].filter(Boolean).map(esc).join('<span class="sep">  ·  </span>')}${src.hdr || src.audio ? `<span class="sep">  ·  </span>${streamTag(src.hdr, 'video')}${streamTag(src.audio.replace('Dolby Atmos 7.1', 'Atmos'), 'audio')}` : ''}</div></div>`;
      const n = el.querySelector('.ltn'); el.querySelector('.lt').style.setProperty('--w', n.offsetWidth + 'px');
    }
    el.querySelector('.fill').style.transform = `scaleX(${pct / 100})`;
    el.querySelector('.pc').textContent = p.pct >= 0 ? p.pct + '%' : '';
  } else {
    if (!el.classList.contains('buf')) {
      el.className = 'pload buf';
      el.innerHTML = `<div class="lbv"></div><div class="lb"><div class="lbl">LOADING<span class="glint" aria-hidden="true">LOADING</span></div><div class="lbp"><b></b><span>%</span></div>
        <div class="ltl"><div class="trk"></div><div class="fill"></div></div><div class="lbw">${esc(p.f.t)}  ·  ${clock(p.pos)}</div></div>`;
    }
    el.querySelector('.lbp b').textContent = pct;
    el.querySelector('.fill').style.transform = `scaleX(${pct / 100})`;
  }
}

function renderControls() {
  const p = PL, el = $('#player'); if (!el || !p) return;
  el.classList.toggle('shown', p.shown);
  el.classList.toggle('paused', !p.playing);
  el.querySelectorAll('.pcell').forEach(c => {
    const i = p.btns.indexOf(c.dataset.b), on = p.shown && p.focus === 'btn' && p.bi === i && !(p.menu && p.menu.col);
    c.classList.toggle('focus', on);
    c.classList.toggle('dim', !!p.menu && c.dataset.b !== 'audio');
  });
  const play = el.querySelector('.pcell[data-b="play"]');
  play.querySelector('.pbtn').innerHTML = ico(p.playing ? 'pause' : 'play', 36) + `<span class="plab">${p.playing ? 'Pause' : 'Play'}</span>`;
  el.querySelector('.pbar').classList.toggle('focus', p.shown && p.focus === 'bar');
  el.querySelector('.ptimes').classList.toggle('focus', p.shown && p.focus === 'bar');
  renderProgress(); renderMenu(); renderInfo();
  if (p.room) renderRoom();
}
function renderProgress() {
  const p = PL, el = $('#player'); if (!el || !p || !el.querySelector('.pbar')) return;
  p.drawnAt = performance.now();
  const pos = p.scrubTo >= 0 ? p.scrubTo : p.pos, focused = p.shown && p.focus === 'bar';
  const r = focused ? 15 : 9, x = t => r + (BAR_W - 2 * r) * clamp(t / p.dur, 0, 1);
  const bar = el.querySelector('.pbar');
  bar.querySelector('.buf').style.width = x(Math.min(p.dur, p.pos + (p.phase === 'play' ? 150000 : 0))) - r + 'px';
  bar.querySelector('.pld').style.width = x(pos) - r + 'px';
  bar.querySelector('.knob').style.left = x(pos) + 'px';
  bar.querySelectorAll('.seg').forEach((s, i) => { const g = p.segs[i]; s.style.left = x(g.start) + 'px'; s.style.width = x(g.end) - x(g.start) + 'px'; });
  bar.querySelectorAll('.tk').forEach(t => { t.style.left = x(+t.dataset.at) + 'px'; });
  el.querySelector('.pel').textContent = clock(pos);
  el.querySelector('.prem').textContent = '−' + clock(Math.max(0, p.dur - pos));
  // "Ends at 2:40 PM" at the top left, from now and what is left
  el.querySelector('.pends').textContent = 'Ends at ' + new Date(Date.now() + p.dur - pos).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });
  // The chapter pill over the knob while the bar has the remote or a skip is waiting ("Chapter 3  ·  ▲ Chapters", "‹  Chapter 3  ›")
  const chap = el.querySelector('.pchap'), active = [...p.chapters].reverse().find(c => c.t <= pos);
  if ((focused || p.scrubTo >= 0 || p.snap) && active && !p.skipOf) { // Skip Intro takes the chapter pill's place over the bar
    chap.textContent = p.snap ? `‹  ${active.title}  ›` : focused && p.scrubTo < 0 ? `${active.title}  ·  Chapters` : active.title;
    chap.style.visibility = 'visible';
    chap.style.transform = `translateX(${clamp(x(pos) - chap.offsetWidth / 2, 0, BAR_W - chap.offsetWidth)}px)`;
    chap.classList.toggle('snap', p.snap);
  } else chap.style.visibility = 'hidden';
}

/* ===== Controls up and down (showControls / hideControls) ===== */
function showControls(focus) {
  const p = PL; clearTimeout(p.hideT);
  if (!p.shown) { p.shown = true; if (focus == null) focus = 'play'; }
  if (focus === 'bar') p.focus = 'bar';
  else if (focus) { p.focus = 'btn'; p.bi = p.btns.indexOf(focus); landed(); }
  if (p.playing && !p.menu && !p.info) p.hideT = setTimeout(() => hideControls(false), HIDE);
  renderControls();
}
function hideControls(force) {
  const p = PL; if (!p) return;
  if (!force && (!p.playing || p.menu || p.info)) return; // an open menu or pop-up keeps the controls up
  clearTimeout(p.hideT); clearTimeout(p.dwellT);
  p.menu = null; p.info = false; p.snap = false; p.shown = false;
  if (p.scrubTo >= 0) commitSeek(p.scrubTo);
  renderControls(); renderSample();
}
function togglePlay() { const p = PL; p.playing = !p.playing; if (!p.upNext) showControls(null); } // paused under Next Episode, the fill holds and no controls come up
/* Moves the playing point; the seek itself waits until the presses stop (SEEK_SETTLE) */
function scrub(by) {
  const p = PL;
  p.scrubTo = clamp((p.scrubTo >= 0 ? p.scrubTo : p.pos) + by, 0, p.dur - 1000);
  clearTimeout(p.seekT); p.seekT = setTimeout(() => commitSeek(p.scrubTo), SEEK_SETTLE);
  renderProgress();
}
function commitSeek(to) {
  const p = PL; if (!p || to < 0) return;
  clearTimeout(p.seekT);
  const far = Math.abs(to - p.pos) > 180000;
  if (p.upDismissed && p.dur >= MIN_EPISODE_MS && to < p.pos && to < p.upAt) p.upDismissed = false;
  const from = p.pos;
  p.pos = to; p.scrubTo = -1;
  // A pill passed on with Back comes back after a seek before its intro, to 0:00, or into it from outside (TimelineMarkers.seekReoffers)
  p.segs.forEach(g => { if (to < g.start || to === 0 || (to >= g.start && to < g.end && !(from >= g.start && from < g.end))) g.skipped = false; });
  if (far) { p.phase = 'buf'; p.phaseAt = performance.now(); p.pct = -1; renderLoading(); } // a long jump buffers a moment
  renderProgress();
}

/* ===== Skip Intro and Next Episode: one button each, its cream fill the timer (DrainButton) ===== */
function drain(label, detail, frac) {
  const words = `${esc(label)}${detail ? `<span class="dd"> · ${esc(detail)}</span>` : ''}`;
  return `<div class="drain" data-go="pl:drain"><div class="dw">${words}</div><div class="dfill" style="clip-path:inset(0 ${100 - frac * 100}% 0 0)"><div class="dw">${words}</div></div></div>`;
}
/* The pill is built once per button and only its fill moves, so it rises in once (BUTTON_RISE) and never restarts */
function showPill(el, key, cls, frac, build) {
  if (el.dataset.key !== key) { el.dataset.key = key; el.innerHTML = build(); }
  el.className = cls;
  el.querySelector('.dfill').style.clipPath = `inset(0 ${100 - clamp(frac, 0, 1) * 100}% 0 0)`;
}
function hidePill(el) { el.className = 'pskip'; el.innerHTML = ''; delete el.dataset.key; }
/* Next Episode: Back hides it for the rest of this episode (the next one still starts at the end); a seek back before it brings it back */
function dismissUpNext() { const p = PL; p.upDismissed = true; p.upNext = false; checkSegments(); }
function checkSegments() {
  const p = PL, el = $('#player .pskip'); if (!el) return;
  // Next Episode: from the credits start, filling to the end, with the next episode's "Ends at" under it
  if (p.btns.includes('next') && p.dur >= MIN_EPISODE_MS && !p.upDismissed && p.pos >= p.upAt && p.pos <= p.dur && p.phase === 'play') {
    if (!p.upNext && p.shown) {
      hideControls(true); // may commit a pending seek
      if (p.phase !== 'play' || p.pos < p.upAt) return;
    }
    p.upNext = true; p.skipOf = null;
    const n = nextEp(p.f, p.ep);
    showPill(el, 'next', 'pskip on up', (p.pos - p.upAt) / (p.dur - p.upAt), () => `${drain('Next Episode', `S${n.s} E${n.e}`, 0)}<div class="nends"></div>`);
    el.querySelector('.nends').textContent = 'Ends at ' + new Date(Date.now() + p.dur - p.pos + durOf(p.f, n)).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });
    return;
  }
  p.upNext = false;
  // Skip Recap, then Skip Intro: the whole segment, over the picture or (raised, focusable) above the bar with the controls up. A menu, the Info
  // pop-up, the exit prompt, the chapter picker and the loading screen hide it; a scrub out of the segment hides it at once
  const seg = p.segs.find(g => p.pos >= g.start && p.pos < g.end - 1000 && !g.skipped);
  const covered = p.menu || p.info || p.exit || p.snap || p.phase !== 'play' || (p.scrubTo >= 0 && !(seg && p.scrubTo >= seg.start && p.scrubTo < seg.end - 1000));
  if (seg && !covered) {
    p.skipOf = seg;
    showPill(el, seg.name, `pskip on${p.shown ? ' raise' : ''}${p.shown && p.focus === 'skip' ? ' focus' : ''}`, (p.pos - seg.start) / (seg.end - seg.start), () => drain(seg.name, '', 0));
    return;
  }
  if (p.focus === 'skip') p.focus = 'bar';
  p.skipOf = null;
  hidePill(el);
}
/* OK jumps past the segment; Back passes it on for the rest of this intro */
function closeSkip(jump) {
  const p = PL, g = p.skipOf; if (!g) return;
  if (jump) { p.scrubTo = -1; clearTimeout(p.seekT); p.pos = g.end; }
  g.skipped = true; p.skipOf = null;
  if (p.focus === 'skip') p.focus = 'bar';
  checkSegments(); renderControls();
}

/* ===== Audio & Subtitles: Audio | Subtitles | Appearance over the picture dimmed black at 0.6 ===== */
const LANG_NAME = Object.fromEntries(LANGS);
function audioItems() {
  const orig = PL.f.lang && PL.f.lang !== 'en' ? LANG_NAME[PL.f.lang] || 'Original' : null;
  const list = [];
  if (orig) list.push({ id: 'a0', name: orig, fmt: 'Dolby Digital 5.1', def: true });
  list.push({ id: orig ? 'a1' : 'a0', name: 'English', fmt: 'Dolby Digital Plus 5.1', def: true });
  list.push({ id: 'a2', name: 'English', role: 'Commentary', fmt: 'AAC 2.0' }, { id: 'a3', name: orig === 'Spanish' ? 'French' : 'Spanish', fmt: 'Dolby Digital 5.1' }, { id: 'a4', name: 'German', fmt: 'Dolby Digital 5.1' });
  const rank = t => t.name === 'English' ? 0 : t.name === 'Spanish' ? 1 : 2;
  return list.sort((a, b) => rank(a) - rank(b));
}
function subItems() {
  return [{ id: 'off', name: 'Off' }, { id: 's1', name: 'English' }, { id: 's2', name: 'English', role: 'Forced' },
    { id: 's3', name: 'Spanish' }, { id: 's4', name: 'French' }, { id: 's5', name: 'German' }, { id: 's6', name: 'Portuguese' }, { id: 's7', name: 'Japanese' }];
}
const MENU_ROWS = 5;
function colRows(col) { // the defaults and More, or every track once More is open; a track in use always shows
  const items = col === 'audio' ? audioItems() : subItems(), chosen = col === 'audio' ? PL.audio : PL.sub;
  if (PL.exp[col]) return items;
  const selected = items.find(t => t.id === chosen);
  const original = LANG_NAME[PL.f.lang];
  const shown = items.filter(t => t.id === chosen || (col === 'audio' ? (t.def || t.name === 'Spanish') && t.name !== selected?.name
    : t.id === 'off' || (!t.role && t.name !== selected?.name && (t.name === 'English' || t.name === 'Spanish' || t.name === original))));
  return shown.length < items.length ? [...shown, { id: 'more', name: 'More' }] : shown;
}
const lookRows = () => [['Size', 'size'], ['Color', 'color'], ['Background', 'bg'], ['Position', 'pos']];
function lookIndex(k) {
  if (k === 'size') return Math.max(0, LOOK.sizeV.indexOf(sv('subSize', 100)));
  if (k === 'color') return Math.max(0, LOOK.colorV.indexOf(sv('subColor', 'white')));
  if (k === 'pos') return Math.max(0, LOOK.posV.indexOf(shownPos()));
  return sv('subBackground', false) ? 0 : 1;
}
function stepLook(k) {
  const i = lookIndex(k);
  if (k === 'size') setSv('subSize', LOOK.sizeV[(i + 1) % 4]);
  else if (k === 'color') setSv('subColor', LOOK.colorV[(i + 1) % 5]);
  else if (k === 'pos') setSv('subPosition', LOOK.posV[i % 4 + 1]); // Low, Standard, High, Highest, Low: only a pick saves a step
  else setSv('subBackground', i !== 0);
}
function renderMenu() {
  const p = PL, el = $('#player .pmenu'); if (!el) return;
  if (!p.menu) { el.classList.remove('on', 'dock'); $('#player').classList.remove('docked'); renderSample(); return; }
  const m = p.menu, col = (name, title) => {
    const rows = colRows(name), chosen = name === 'audio' ? p.audio : p.sub;
    const off = m.off[name] || 0;
    return `<div class="mcol" style="min-width:172px;max-width:${name === 'audio' ? 548 : 440}px;${p.exp[name] ? 'width:100vw' : 'width:max-content'}"><div class="mh">${title}</div><div class="mlist" style="height:${Math.min(rows.length, MENU_ROWS) * 68}px"><div class="min" style="transform:translateY(${-off * 68}px)">${rows.map((r, i) =>
      `<div class="mrow${m.col === name && m.i === i ? ' focus' : ''}" data-go="pm:${name}:${i}"><span class="mc">${r.id === chosen ? ico('check', 36) : ''}</span><span class="mn">${esc(r.name)}</span>${p.exp[name] && (r.role || r.fmt) ? `<span class="md">${esc([r.role, r.fmt].filter(Boolean).join(' · '))}</span>` : ''}</div>`).join('')}</div></div>${rows.length > MENU_ROWS ? `<i class="rail" style="height:${68 * MENU_ROWS * MENU_ROWS / rows.length}px;transform:translateY(${68 * off * MENU_ROWS / rows.length}px)"></i>` : ''}</div>`;
  };
  const look = `<div class="mcol look"><div class="mh">Appearance</div>${lookRows().map(([label, k], i) => {
    const v = k === 'size' ? LOOK.size[lookIndex(k)] : k === 'color' ? LOOK.color[lookIndex(k)] : LOOK[k][lookIndex(k)];
    const dot = k === 'color' ? `<i class="dot" style="background:${LOOK.ink[LOOK.colorV[lookIndex(k)]]}"></i>` : '';
    return `<div class="mrow lk${m.col === 'look' && m.i === i ? ' focus' : ''}" data-go="pm:look:${i}"><span class="mn">${label}</span><span class="lv">${dot}${v}${chevEnd(28)}</span></div>`; }).join('')}</div>`;
  el.innerHTML = `<div class="mdim"></div><div class="a mpanel">${col('audio', 'Audio')}${col('subs', 'Subtitles')}${look}</div>`;
  const panel = el.querySelector('.mpanel');
  const spare = Math.max(0, 1920 - panel.offsetWidth);
  if (m.left == null || (!p.exp.audio && !p.exp.subs)) m.left = spare / 2;
  panel.style.left = (spare < 192 ? spare / 2 : Math.min(m.left, spare - 96)) + 'px';
  el.classList.add('on');
  // Position has the remote (design C): the dim, the controls and the rest of the menu fade, and its row docks at the top centre of the picture (POSITION_DOCK_TOP)
  const dock = m.col === 'look' && lookRows()[m.i][1] === 'pos';
  el.classList.toggle('dock', dock); $('#player').classList.toggle('docked', dock);
  if (dock) {
    const row = el.querySelector('.mrow.focus'), pr = panel.getBoundingClientRect(), rr = row.getBoundingClientRect(), scale = pr.width / panel.offsetWidth;
    panel.style.transform = `translate(${(1920 - row.offsetWidth) / 2 - panel.offsetLeft - (rr.left - pr.left) / scale}px, ${168 - panel.offsetTop - (rr.top - pr.top) / scale}px)`;
  }
  renderSample();
}
/* The sample line above the menu while an Appearance row has the remote, in the chosen size, colour and background */
function renderSample() {
  const el = $('#player .psample'); if (!el) return;
  const on = PL && PL.menu && PL.menu.col === 'look';
  el.classList.toggle('on', !!on);
  if (!on) return;
  const s = el.querySelector('span'), size = sv('subSize', 100), panel = $('#player .mpanel');
  s.style.fontSize = Math.round(54 * size / 100) + 'px';
  s.style.color = LOOK.ink[sv('subColor', 'white')];
  s.style.background = sv('subBackground', false) ? 'rgba(0,0,0,.7)' : 'transparent';
  // Position: two lines where the subtitles really go once the controls hide (placeSample); the other rows: one line above the menu
  const docked = $('#player .pmenu.dock');
  s.textContent = docked ? 'Your subtitles\nwill look like this.' : 'Your subtitles will look like this.';
  el.classList.toggle('real', !!docked);
  el.style.bottom = (docked ? 1080 * subLift(shownPos()) : panel ? 1080 - panel.offsetTop + 48 : 600) + 'px';
}
function menuScroll(name) { const m = PL.menu, n = colRows(name).length, vis = Math.min(n, MENU_ROWS); let at = m.off[name] || 0; if (m.i < at) at = m.i; else if (m.i > at + vis - 1) at = m.i - vis + 1; m.off[name] = clamp(at, 0, Math.max(0, n - vis)); }
function openMenu() {
  const p = PL; if (p.menu) return;
  clearTimeout(p.hideT); p.info = false;
  p.exp = { audio: false, subs: false };
  p.menu = { col: null, i: 0, off: {} };
  renderControls();
}
const checkedIndex = name => Math.max(0, colRows(name).findIndex(r => r.id === (name === 'audio' ? PL.audio : PL.sub)));
function focusCol(name, i) {
  const m = PL.menu;
  if (name !== m.col && PL.exp[m.col]) foldMore();
  m.col = name; m.i = i == null ? checkedIndex(name) : i;
  if (name !== 'look') menuScroll(name);
}
/* OK or Up on the button: the menu opens if it's shut, and the remote goes in, to the subtitle in use */
function enterMenu() { openMenu(); focusCol('subs'); renderControls(); }
function closeMenu(focusButton) {
  const p = PL; if (!p.menu) return;
  p.menu = null;
  if (focusButton) { p.focus = 'btn'; p.bi = p.btns.indexOf('audio'); p.suppress = true; }
  showControls(null);
}
function backInMenu() {
  const m = PL.menu;
  if (m.col === 'look') { focusCol('subs'); return renderControls(); } // Back from Appearance: on to the subtitle in use
  if (m.col && PL.exp[m.col]) { foldMore(); focusCol(m.col); return renderControls(); } // More folds first
  closeMenu(true);
}
function foldMore() {
  for (const name of ['audio', 'subs']) if (PL.exp[name]) {
    PL.exp[name] = false;
    PL.menu.off[name] = 0;
  }
}
function menuKey(k, o = {}) {
  const p = PL, m = p.menu;
  if (m.col === 'look') {
    if (o.rep && ['OK', 'Left', 'Right'].includes(k)) return;
    if (k === 'Up') m.i = Math.max(0, m.i - 1);
    else if (k === 'Down') { if (m.i < lookRows().length - 1) m.i++; else m.col = null; }
    else if (k === 'Left') focusCol('subs');
    else if (k === 'OK' || k === 'Right') stepLook(lookRows()[m.i][1]); // steps the value, wrapping; it applies at once
    return renderControls();
  }
  const rows = colRows(m.col);
  if (k === 'Up') { if (m.i > 0) m.i--; }
  else if (k === 'Down') { if (m.i < rows.length - 1) m.i++; else { foldMore(); m.col = null; } } // off the last row: back to the button
  else if (k === 'Right') { if (m.col === 'audio') focusCol('subs'); else focusCol('look', 0); }
  else if (k === 'Left') { if (m.col === 'subs') focusCol('audio'); }
  else if (k === 'OK') {
    const r = rows[m.i];
    if (r.id === 'more') { // More: every track of this column, from the first that was hidden
      foldMore(); p.exp[m.col] = true;
      m.i = colRows(m.col).findIndex(track => !rows.some(shown => shown.id === track.id));
      menuScroll(m.col); return renderControls();
    }
    if (m.col === 'audio') p.audio = r.id; else p.sub = r.id;
    toast(m.col === 'audio' ? `Audio: ${r.name}${r.role ? ' ' + r.role : ''}. Nothing plays in this demo.` : r.id === 'off' ? 'Subtitles Off.' : `Subtitles: ${r.name}${r.role ? ' (' + r.role + ')' : ''}.`);
  }
  if (m.col && m.col !== 'look') menuScroll(m.col);
  renderControls();
}

/* ===== Info: the pop-up while the button has the remote, the picture dimmed 0.72 ===== */
/* The Info pop-up's badges (PlayerActivity.badgeView): the quality, then the Dolby and DTS marks drawn in place, each with its channels */
const DOLBY_MARK = '<svg width="27" height="19" viewBox="0 0 13 9" fill="currentColor"><path d="M0,0H1.2A4.5,4.5 0 0 1 5.7,4.5A4.5,4.5 0 0 1 1.2,9H0Z"/><path d="M13,0H11.8A4.5,4.5 0 0 0 7.3,4.5A4.5,4.5 0 0 0 11.8,9H13Z"/></svg>';
const DTS_MARK = '<svg width="19" height="19" viewBox="0 0 9 9" fill="currentColor"><rect y="2.7" width="2" height="3.6" rx="1"/><rect x="3.5" y="1.3" width="2" height="6.5" rx="1"/><rect x="7" width="2" height="9" rx="1"/></svg>';
function badgeChips(s) {
  const hdr = s.hdr === 'Dolby Vision' ? `<span class="dl acc">${DOLBY_MARK}DOLBY VISION</span>` : s.hdr && '<span class="acc">HDR</span>';
  const audio = /Atmos/.test(s.audio) ? `<span class="dl acc">${DOLBY_MARK}DOLBY ATMOS</span>`
    : /^Dolby/.test(s.audio) ? `<span class="dl">${DOLBY_MARK}DOLBY AUDIO</span>`
    : /^DTS/.test(s.audio) ? `<span class="dl">${DTS_MARK}DTS-HD</span>` : '';
  const channels = s.audio === 'Stereo' ? '2.0' : s.audio.split(' ').pop();
  const disc = s.type.endsWith('Blu-ray') ? '<span>BLU-RAY</span>' : '';
  return `<span${s.q === '4K' ? ' class="acc"' : ''}>${esc(s.q)}</span>${hdr || ''}${audio}<span>${esc(channels)}</span>${disc}`;
}
function renderInfo() {
  const p = PL, el = $('#player .pinfo'); if (!el) return;
  $('#player .pinfoshade').classList.toggle('on', p.info);
  if (!p.info) { el.classList.remove('on'); return; }
  const f = p.f, s = SOURCES[p.src], ep = f.show && p.ep, episode = ep && episodeOf(f, ep);
  // .19: a show says which episode plays and how much of its season is left ("S1 E7  ·  Defiant Jazz  •  2 Episodes Left", the count
  // gold); no rating, year or time left for shows or films ("Ends at" is the one time)
  const season = ep && ep.s > 0 ? f.seasons.find(g => g.s === ep.s)?.episodes || [] : [], n = season.filter(x => x.e > ep.e).length;
  const tail = season.length < 2 ? '' : `${SEP}<span class="ileft">${n ? `${n} Episode${n === 1 ? '' : 's'} Left` : 'Season Finale'}</span>`;
  const line = ep ? `<div class="ifacts"><span>${esc(`S${ep.s} E${ep.e}  ·  ${episode?.t || 'Episode ' + ep.e}`)}</span>${tail}</div>` : '';
  el.innerHTML = `<div class="a istack"><div class="ilogo${f.logo ? '' : ' text'}"><div class="ttl">${esc(f.t)}</div>${f.logo ? `<img src="${IMG('w500', f.logo)}" alt="${esc(f.t)}" onerror="this.parentNode.classList.add('text')">` : ''}</div>
    ${line}<div class="iplot">${esc(episode?.plot || f.plot)}</div>
    ${ratingHtml('iscore', f)}
    <div class="ibadges">${badgeChips(s)}</div></div>`;
  el.classList.add('on');
}

/* Landing on Audio & Subtitles opens its menu, landing on Info shows the pop-up, after a short dwell; leaving either closes it */
function landed() {
  const p = PL, id = p.btns[p.bi];
  clearTimeout(p.dwellT);
  if (id !== 'audio' && p.menu) p.menu = null;
  if (id !== 'info' && p.info) p.info = false;
  if (id === 'audio' && !p.menu && !p.suppress) p.dwellT = setTimeout(() => { if (PL && PL.shown && PL.focus === 'btn' && PL.btns[PL.bi] === 'audio') { openMenu(); } }, DWELL);
  if (id === 'info' && !p.info) p.dwellT = setTimeout(() => { if (PL && PL.shown && PL.focus === 'btn' && PL.btns[PL.bi] === 'info') { PL.info = true; clearTimeout(PL.hideT); renderControls(); } }, DWELL);
  p.suppress = false;
}

/* ===== Keys (PlayerActivity.dispatchKeyEvent) ===== */
function focusExit(button) {
  button.parentNode.querySelector('.focus')?.classList.remove('focus');
  button.classList.add('focus');
  button.focus();
}
function setExitConfirm(open) {
  PL.exit = open;
  PL.playing = !open;
  PL.last = performance.now();
  const el = $('#player'), dialog = el.querySelector('.pexit');
  el.classList.toggle('exiting', open);
  dialog.inert = !open;
  if (open) focusExit(dialog.querySelector('button'));
  else renderControls();
}
function playerKey(k, o) {
  const p = PL;
  QUIET = 0; // someone is awake: the count of episodes with no key pressed starts again
  if (p.exit) {
    const yes = $('#player [data-go="pl:exit:yes"]'), no = $('#player [data-go="pl:exit:no"]');
    if (k === 'Left') focusExit(no);
    if (k === 'Right') focusExit(yes);
    if (!o.rep && (k === 'Back' || k === 'OK')) {
      if (k === 'OK' && yes.classList.contains('focus')) return closePlayer();
      setExitConfirm(false);
    }
    return;
  }
  if (p.still) return stillKey(k);
  if (p.phase === 'start') { if (k === 'Back') closePlayer(); return; } // only Back works before the picture
  if (p.room && roomPlayerKey(k, o)) return; // the room's panels, Leave Room? and a guest's seek keys first (RoomPlayLayer.key)
  if (k === 'PlayPause') return togglePlay();
  if (k === 'FF' || k === 'RW') { if (p.upNext) dismissUpNext(); showControls('bar'); return scrub(k === 'FF' ? SKIP : -SKIP); }
  // Back during credits skips Sources. Returning to More Episodes keeps its place.
  if (k === 'Back' && !p.shown && (p.ep ? p.pos >= p.upAt : p.dur > 600000 && p.dur - p.pos <= 300000)) {
    if (o.rep) return;
    p.streams = null;
    closePlayer(true);
    if (!p.ep && !DT) openDetails(p.f);
    return;
  }
  if (p.upNext) {
    if (k === 'OK') return playNext();
    if (k !== 'Left' && k !== 'Right') return;
    dismissUpNext();
  }
  if (p.skipOf) { // Skip Recap / Skip Intro: OK jumps past it, Back passes it on; with the controls up, Up from the bar reaches it and Down returns
    if (k === 'OK' && (!p.shown || p.focus === 'skip')) return closeSkip(true);
    if (k === 'Back' && (!p.shown || p.focus === 'skip')) { if (!o.rep) closeSkip(false); return; }
    if (p.shown && p.focus === 'skip') { if (k === 'Down') { p.focus = 'bar'; showControls(null); checkSegments(); } return; }
    if (p.shown && p.focus === 'bar' && k === 'Up' && !p.snap) { p.focus = 'skip'; showControls(null); renderProgress(); return checkSegments(); }
  }
  if (k === 'Back') { // closes the menu, then chapters, then the controls; with the picture alone, asks to exit (Confirm Before Exit) or leaves
    if (!p.shown) { if (!o.rep) settingValue('confirmBeforeExit') ? setExitConfirm(true) : closePlayer(); return; }
    if (p.menu && p.menu.col) return backInMenu();
    if (p.menu) return closeMenu(true);
    if (p.snap) { p.snap = false; return renderProgress(); }
    return hideControls(true);
  }
  if (!p.shown) {
    if (k === 'Left' || k === 'Right') return showControls('bar');
    if (k === 'OK') { p.playing = !p.playing; return showControls('play'); }
    if (k === 'Up' || k === 'Down') return showControls('play');
    return;
  }
  showControls(null); // any key keeps them up a while longer
  if (p.menu && p.menu.col) return menuKey(k, o);
  if (p.focus === 'bar') return barKey(k, o);
  const id = p.btns[p.bi];
  if (k === 'Left' || k === 'Right') {
    const to = clamp(p.bi + (k === 'Left' ? -1 : 1), 0, p.btns.length - 1);
    if (to !== p.bi) { p.bi = to; landed(); }
  } else if (k === 'Up') { if (id === 'audio') return enterMenu(); if (p.menu) p.menu = null; p.info = false; p.focus = 'bar'; }
  else if (k === 'OK') {
    if (id === 'play') return togglePlay();
    if (id === 'audio') return enterMenu();
    if (id === 'next') return playNext();
    if (id === 'stream') return changeStream();
    return; // Info: OK does nothing, the pop-up shows while it has the remote
  }
  renderControls();
}
function barKey(k, o) {
  const p = PL, cur = p.scrubTo >= 0 ? p.scrubTo : p.pos;
  if (p.snap) { // chapters: Left / Right jump between them, OK or Down leaves
    if (k === 'Right' || k === 'Left') {
      const c = k === 'Right' ? p.chapters.find(c => c.t > cur + 500) : [...p.chapters].reverse().find(c => c.t < cur - 3000);
      if (c) { p.scrubTo = c.t; clearTimeout(p.seekT); p.seekT = setTimeout(() => commitSeek(p.scrubTo), SEEK_SETTLE); }
    } else if (k === 'OK') { if (p.scrubTo >= 0) commitSeek(p.scrubTo); p.snap = false; }
    else if (k === 'Down') p.snap = false;
    return renderProgress();
  }
  if (k === 'Left' || k === 'Right') { // a held key speeds up: 10 s, then 30 s after ten repeats, then a minute after thirty
    p.rep = o.rep ? p.rep + 1 : 0;
    return scrub((k === 'Left' ? -1 : 1) * (p.rep < 10 ? SKIP : p.rep < 30 ? 30000 : 60000));
  }
  if (k === 'Up') { if (p.chapters.length > 1) { p.snap = true; renderProgress(); } return; }
  if (k === 'Down') { if (p.scrubTo >= 0) { clearTimeout(p.seekT); p.scrubTo = -1; } p.focus = 'btn'; p.bi = p.btns.indexOf('play'); landed(); return renderControls(); }
  if (k === 'OK') return togglePlay();
}
/* Change Source: the source list over the paused picture; Back comes back to it at once (the remote on Change Source), a pick plays from the same second */
function changeStream() {
  const p = PL, was = p.playing;
  p.playing = false; renderControls();
  const resume = () => { p.playing = was; showControls('stream'); };
  openStreams(p.f, p.ep, i => i === p.src ? resume() : reload(i), resume);
}
function playerClick(g, a, b) {
  const p = PL;
  if (p.exit) {
    if (g === 'pl' && a === 'exit') return b === 'yes' ? closePlayer() : setExitConfirm(false);
    return;
  }
  if (g === 'rp') return roomClick(a, b);
  if (g === 'pl' && a === 'wake') { if (p.phase !== 'start') { if (p.shown) hideControls(true); else showControls('play'); } return; }
  if (p.phase === 'start') return;
  if (g === 'pl' && a === 'drain') return p.upNext ? playNext() : closeSkip(true);
  if (g === 'pl' && a === 'still') { QUIET = 0; p.still.i = +b; return stillKey('OK'); }
  if (g === 'pl' && a === 'btn') { if (!p.shown) showControls(null); p.focus = 'btn'; p.menu = p.btns[+b] === 'audio' ? p.menu : null; p.bi = +b; landed(); renderControls(); return press('OK'); }
  if (g === 'pm') {
    if (!p.menu) return;
    focusCol(a, +b);
    if (a === 'look') { stepLook(lookRows()[+b][1]); return renderControls(); }
    return menuKey('OK');
  }
}
