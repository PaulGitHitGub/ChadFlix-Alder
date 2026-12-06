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
const SKIP = 10000, SEEK_SETTLE = 600, HIDE = 5000, SKIP_SHOWN = 10000, DWELL = 180;
const SOURCES = [ // made-up sources; Settings → Streams → Highest Resolution skips the larger ones
  { add: 'Example Add-on', q: '4K', hdr: 'HDR10', audio: 'Dolby Digital Plus 5.1', size: '18.4 GB', h: 2160, release: 'REMUX · DDP 5.1', tags: ['RD ⚡', 'HDR10'] },
  { add: 'Example Add-on', q: '4K', hdr: 'Dolby Vision', audio: 'Dolby Atmos 7.1', size: '24.9 GB', h: 2160, release: 'REMUX · Atmos', tags: ['RD ⚡', 'DV'] },
  { add: 'Another Add-on', q: '1080p', hdr: '', audio: 'DTS-HD MA 5.1', size: '6.2 GB', h: 1080, release: 'WEB · DTS-HD 5.1', tags: ['RD ⚡', 'Spanish + English'], spanish: true },
  { add: 'Another Add-on', q: '720p', hdr: '', audio: 'Stereo', size: '2.1 GB', h: 720, release: 'WEB · Stereo', tags: ['RD ⚡'] },
];
const srcLabel = s => `${s.add} ${s.q}${s.hdr ? ' ' + s.hdr : ''}`;
const LOOK = { size: ['Small', 'Medium', 'Large', 'Extra Large'], sizeV: [80, 100, 130, 160],
  color: ['White', 'Gray', 'Yellow', 'Cyan', 'Cream', 'Warm White'], colorV: ['white', 'gray', 'yellow', 'cyan', 'cream', 'warm_white'],
  ink: { white: '#FFFFFF', gray: '#BDBDBD', yellow: '#FFEB3B', cyan: '#4DE3EE', cream: '#F3E6C8', warm_white: '#FFF4E0' }, bg: ['On', 'Off'] };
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
const cwLeft = f => timeLeft(durOf(f) - resumeOf(f)).replace(/\b[a-z]/g, c => c.toUpperCase());
const partlyWatched = f => resumeOf(f) > 0 && resumeOf(f) < durOf(f);
const cwTab = f => { const count = newEpisodeCount(f); return [count && `${count} New`, partlyWatched(f) ? cwLeft(f) : runtimeLabel(durOf(f) / 60000)].filter(Boolean).join(' · '); };
const progressBar = f => `<div class="cwbar"><i style="width:${Math.max(2, resumeOf(f) / durOf(f) * 100)}%"></i></div>`;
const cwBar = f => `<div class="cwtab">${cwTab(f)}</div><div class="cwtime"><b>${cwTab(f)}</b><span></span></div>` + progressBar(f);
function timeLeft(ms) { const m = Math.floor(ms / 60000); return m < 1 ? 'Under 1 min left' : `${runtimeLabel(m)} left`; }
/* The card gives the time left, and the line underneath gives the episode or film facts. */
function cwInfo(info, f, r) {
  const ep = epOf(f);
  const episode = f.show && f.seasons.find(group => group.s === ep.s)?.episodes.find(x => x.e === ep.e);
  info.querySelector('.meta').innerHTML = (f.show ? [`S${ep.s} E${ep.e}`, episode?.t || 'Episode ' + ep.e, r.cw ? null : partlyWatched(f) ? cwLeft(f) : runtimeLabel(durOf(f)/60000)] : [f.g[0], yearLabel(f), !partlyWatched(f) && f.rt, f.cert]).filter(Boolean).map(esc).join(SEP);
  if (!r.cw) info.querySelector('.meta').insertAdjacentHTML('beforeend', SEP + '<span class="ew">Ends at </span><b class="ec"></b>');
  info.querySelector('.plot').textContent = episode?.plot || f.plot;
}
const cwOpen = f => f.show ? openDetails(f) : playTitle(f, false); // OK: a movie resumes at once, a show opens its title page
/* Hold OK (or right-click) on a title (MainActivity.rowMenu): Remove from Continue Watching first; then Add to a
   Watchlist and Add to (or Remove from) Liked Movies/Shows; a Home row's Hide Row last (not Continue Watching or Letterboxd). */
function cardMenu(r, f) {
  const kind = f.show ? 'Shows' : 'Movies', liked = LIKED.includes(f.id), acts = [];
  if (myLists()) {
    const list = H.watchlist, add = ['Add to a Watchlist', () => watchlistPicker(f)];
    const remove = `Remove from Liked ${kind}`;
    if (list) acts.push(['Remove from Watchlist', () => {
      list.films = list.films.filter(t => t.id !== f.id);
      if (!list.films.length) H.zone = 'top';
      buildHome();
    }]);
    else {
      if (!libraryFinished(f)) acts.push(['Mark as Watched', () => {
        WATCHED.add(f.id); delete RESUME[f.id]; delete NEXT_EP[f.id];
        f.seasons?.forEach(s => s.episodes.forEach(e => watchedEpisodes.add(episodeId(f, {s: s.s, e: e.e}))));
        buildHome();
        const index = H.rows[H.row].items.indexOf(f);
        if (index >= 0) { H.cols[`mylists:${H.row}`] = index + 1; updateHome(); }
      }]);
      acts.push([remove, () => choose({ title: remove, message: f.t, items: ['Cancel', remove], pick: i => {
        if (i !== 1) return;
        LIKED.splice(LIKED.indexOf(f.id), 1);
        toast(`Removed from Liked ${kind}`);
        if (!likedOf(f.show).length) { H.row = 0; H.cols['mylists:0'] = 0; }
        buildHome();
      } })]);
    }
    acts.push(add);
    return choose({ title: f.t, items: acts.map(a => a[0]), pick: i => acts[i][1]() });
  }
  if (r.cw) {
    acts.push(['Remove from Continue Watching', () => { HIDDEN_CW.add(f); buildHome(); }]);
  }
  acts.push(['Add to a Watchlist', () => watchlistPicker(f)]);
  acts.push([`${liked ? 'Remove from' : 'Add to'} Liked ${kind}`, () => {
    if (liked) LIKED.splice(LIKED.indexOf(f.id), 1); else LIKED.unshift(f.id); // Liked rows show the newest first
    toast(`${liked ? 'Removed from' : 'Added to'} Liked ${kind}`);
  }]);
  if (!r.cw && (r.genre || r.title) && !H.feed && H.tab !== 'letterboxd') acts.push(['Hide Row', () => hideRow(r)]);
  choose({ title: f.t, items: acts.map(a => a[0]), pick: i => acts[i][1]() });
}

function resumeOf(f) { const r = RESUME[f.id]; return r ? r.at : 0; }
function epOf(f) { return RESUME[f.id] || NEXT_EP[f.id] || { s: 1, e: 1, at: 0 }; }
function playLabel(f) { // DetailsActivity: "Resume" once part-watched; a show adds its episode ("Play S1: E4")
  const base = resumeOf(f) ? 'Resume' : 'Play';
  if (!f.show) return base;
  const ep = epOf(f); return `${base} S${ep.s}: E${ep.e}`;
}
function nextEp(f, ep) {
  const season = f.seasons.find(group => group.s === ep.s);
  const next = season?.episodes[season.episodes.findIndex(x => x.e === ep.e) + 1];
  const after = f.seasons.find(group => group.s > ep.s);
  const target = next || after?.episodes[0];
  return target && episodeAired(target) ? {s: next ? ep.s : after.s, e: target.e} : null;
}
function firstSource() { const i = SOURCES.findIndex(streamAllowed); return i < 0 ? SOURCES.length - 1 : i; }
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
  openPlayer(f, ep, at, firstSource());
}

/* ===== StreamsActivity ===== */
let ST = null;
const STREAM_LANGS = ['All Languages', 'English', 'Spanish'];
const streamAllowed = s => !sv('maxHeight', 0) || s.h <= sv('maxHeight', 0);
function openStreams(f, ep, pick, back) {
  const preferred = sv('audioLang', '');
  const langs = preferred === 'Spanish' ? [STREAM_LANGS[0], 'Spanish', 'English'] : STREAM_LANGS;
  ST = { f, ep, pick, back, langs, lang: sv('dub', '') === 'mine' && langs.includes(preferred) ? preferred : langs[0], focus: langs.length };
  showStreams();
}
const episodeOf = (f, ep) => ep && f.seasons.find(s => s.s === ep.s)?.episodes.find(e => e.e === ep.e);
function showStreams() {
  const { f, ep } = ST, el = $('#streams');
  const episode = episodeOf(f, ep), art = episode?.still;
  const backdrop = IMG('w1280', f.back || f.poster);
  const runtime = ep ? episode?.mins && runtimeLabel(episode.mins) : f.rt;
  const facts = [ep && `S${ep.s} E${ep.e}`, runtime].filter(Boolean).join(' · ');
  const preset = PRESETS[presetIndex()]?.[0] || 'Custom';
  el.innerHTML = `<img class="start${art && sv('blurThumbnails', false) && !watchedEpisodes.has(episodeId(f, ep)) ? ' blur' : ''}" src="${art ? IMG('w780', art) : backdrop}" alt=""${art ? ` onerror="this.onerror=null;this.classList.remove('blur');this.src='${backdrop}'"` : ''}>
    <div class="stscrim"></div><div class="stclock">${endsAt(0)}</div>
    <div class="stpanel${sv('addonText', false) ? ' raw' : ''}">
      <div class="sthead"><div class="stbrand">${esc(f.t)}${f.logo ? `<img src="${IMG('w500', f.logo)}" alt="" onload="this.parentNode.classList.add('logo')" onerror="this.hidden=true">` : ''}</div>
        <div class="sttitle"><small>${esc(facts)}</small><div>${esc(episode?.t || f.t)}</div></div><div class="stcount"></div></div>
      <div class="stlangs"></div><div class="stcols"><span>Quality</span><span>Release</span><span>Size</span></div>
      <div class="stlist"></div><div class="staddon"></div>
      <div class="sthelp"><kbd>OK</kbd><span>Play this source  ·  Best match follows your stream settings: <b>${esc(preset)}</b>.</span></div>
    </div>`;
  el.classList.remove('hidden');
  renderStreams();
}
function addonWords(s) { return [`${s.h}p ${s.release}`, s.hdr, s.audio, s.size].filter(Boolean).join(' · '); }
function renderStreams() {
  const st = ST, el = $('#streams'), raw = sv('addonText', false), n = st.langs.length;
  st.rows = [...SOURCES.filter(streamAllowed), ...SOURCES.filter(s => !streamAllowed(s))].filter(s => st.lang !== 'Spanish' || s.spanish);
  const best = st.rows.find(streamAllowed), current = st.rows[st.focus - n];
  if (current) st.words = `${current.add} · ${addonWords(current)}`;
  el.querySelector('.stcount').textContent = `${st.rows.length} ${st.rows.length === 1 ? 'source' : 'sources'}`;
  el.querySelector('.stlangs').innerHTML = st.langs.map((lang, i) => `<div class="stchip${i === st.focus ? ' focus' : ''}${st.lang === lang ? ' selected' : ''}" data-go="st:${i}">${lang}</div>`).join('');
  el.querySelector('.stlist').innerHTML = st.rows.map((s, i) => {
    const tag = s === best ? '<span class="sttag best">Best Match</span>' : '';
    return `<div class="strow${s === current ? ' focus' : ''}" data-go="st:${i + n}"><b>${s.h}p</b><div class="strelease">${tag}${raw
      ? `<div><b>${s.add}</b><small>${addonWords(s)}</small></div>`
      : `<b>${s.release}</b>${s.tags.map(t => `<span class="sttag">${t}</span>`).join('')}<small>${s.add}</small>`}</div><b>${s.size}</b></div>`;
  }).join('');
  el.querySelector('.staddon').textContent = st.words || '';
}
function streamsKey(k, o = {}) {
  const st = ST, n = st.langs.length, chip = st.focus < n;
  if (k === 'Back' || (k === 'OK' && !o.rep && !chip)) {
    ST = null; $('#streams').classList.add('hidden'); $('#streams').innerHTML = '';
    if (k === 'Back') return st.back?.();
    return st.pick(SOURCES.indexOf(st.rows[st.focus - n]), st);
  }
  if (k === 'OK' && !o.rep) st.lang = st.langs[st.focus];
  else if (k === 'Down') st.focus = chip ? n : Math.min(st.focus + 1, n + st.rows.length - 1);
  else if (k === 'Up' && !chip) st.focus = st.focus === n ? st.langs.indexOf(st.lang) : st.focus - 1;
  else if (chip && (k === 'Left' || k === 'Right')) st.focus = clamp(st.focus + (k === 'Left' ? -1 : 1), 0, n - 1);
  else return;
  renderStreams();
}

/* ===== Open, tick, close ===== */
let PL = null, plTimer = 0;
function openPlayer(f, ep, at, src, streams = null) {
  const dur = durOf(f, ep), show = !!f.show;
  const upAt = dur - clamp(dur / 60, 15000, 25000);
  PROFILES[PROFILE].last = f.id;
  HIDDEN_CW.delete(f);
  CW_ORDER.splice(0, CW_ORDER.length, f.id, ...CW_ORDER.filter(id => id !== f.id)); // played: first in Continue Watching
  const chapters = show ? [0.2, 0.45, 0.7, 0.88].map((p, i) => ({ t: Math.round(dur * p), title: `Chapter ${i + 2}` }))
    : [0.11, 0.24, 0.36, 0.5, 0.63, 0.77, 0.9].map((p, i) => ({ t: Math.round(dur * p), title: `Chapter ${i + 2}` }));
  chapters.unshift({ t: 0, title: 'Chapter 1' });
  PL = { f, ep: ep ? { s: ep.s, e: ep.e } : null, src, streams, dur, pos: Math.min(at || 0, dur - 60000), playing: false, phase: 'start', phaseAt: performance.now(), pct: -1,
    shown: false, focus: 'btn', bi: 0, menu: null, info: false, scrubTo: -1, snap: false, rep: 0, last: performance.now(),
    btns: show && ep && nextEp(f, ep) ? ['stream', 'audio', 'play', 'next', 'info'] : ['stream', 'audio', 'play', 'info'],
    chapters, segs: show ? [{ name: 'Skip Recap', start: 0, end: 8000, skipped: false }, { name: 'Skip Intro', start: 8000, end: 72000, skipped: false }] : [],
    skipOf: null, skipAt: 0, upAt, upNext: false, upFrom: 0, upDismissed: false,
    audio: 'a0', sub: show ? 's1' : 'off', exp: { audio: false, subs: false } };
  PL.bi = PL.btns.indexOf('play');
  buildPlayer();
  clearInterval(plTimer); plTimer = setInterval(plTick, 100);
}
function closePlayer() {
  const p = PL; if (!p) return;
  clearInterval(plTimer); clearTimeout(p.hideT); clearTimeout(p.seekT); clearTimeout(p.dwellT);
  const done = p.pos >= p.dur * 0.95, f = p.f;
  if (done && p.ep) watchedEpisodes.add(episodeId(f, p.ep));
  if (p.phase !== 'start' || p.pos > 0) {
    if (done) { WATCHED.add(f.id); delete RESUME[f.id]; const n = f.show && nextEp(f, p.ep); if (n) NEXT_EP[f.id] = n; else delete NEXT_EP[f.id]; }
    else if (p.pos > 60000) RESUME[f.id] = Object.assign({ at: p.pos }, p.ep || {});
    else if (p.ep && !RESUME[f.id]) NEXT_EP[f.id] = { s: p.ep.s, e: p.ep.e }; // left in its first minute: Play names this episode
  }
  PL = null;
  const el = $('#player'); el.classList.add('hidden'); el.innerHTML = '';
  if (DT && DT.f === f) {
    const guide = DT.guide;
    openDetails(f);
    if (guide) { DT.i = DT.acts.indexOf('More Episodes'); showGuide(guide); }
  }
  else if (!X && !SET) { // from Continue Watching: Home again, on the title just played (now first)
    buildHome();
    if (H.rows[H.row] && H.rows[H.row].cw) { H.cols[H.tab + ':' + H.row] = Math.max(0, H.rows[H.row].items.indexOf(f)); updateHome(); }
  }
  if (p.streams) { ST = p.streams; showStreams(); }
}
function plTick() {
  const p = PL; if (!p) return;
  const now = performance.now(), dt = now - p.last; p.last = now;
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
  if (!n || p.upDismissed) return closePlayer();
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
const BTN = { stream: ['Change Stream', 'layers'], audio: ['Audio & Subtitles', 'subtitles'], play: ['Pause', 'pause'], next: ['Next Episode', 'next'], info: ['Info', 'info'] };
const BAR_W = 1728;
function buildPlayer() {
  const p = PL, f = p.f, el = $('#player');
  const markers = [...p.chapters.slice(1), ...p.segs.filter(g => g.start > 0).map(g => ({ t: g.start, accent: true }))];
  if (p.btns.includes('next')) markers.push({ t: p.upAt, accent: true }); // simulated credits start
  const btn = (id, i) => `<div class="pcell${id === 'play' ? ' prim' : ''}" data-b="${id}"><div class="pbtn" data-go="pl:btn:${i}">${ico(BTN[id][1], id === 'play' ? 50 : 40)}</div><div class="plab">${BTN[id][0]}</div></div>`;
  const left = p.btns.slice(0, p.btns.indexOf('play')), right = p.btns.slice(p.btns.indexOf('play') + 1);
  el.innerHTML = `<img class="pv" src="${IMG('w1280', f.back)}" alt="" data-go="pl:wake">
    <div class="pshade" data-go="pl:wake"></div><div class="psample"><span>Your subtitles will look like this.</span></div><div class="pinfoshade"></div>
    <div class="pctl">
      <div class="ptop"></div><div class="pbot"></div>
      <div class="a pends"></div>
      <div class="a ppause"><div class="ptn">${esc(episodeOf(f, p.ep)?.t || f.t)}</div><div class="pf">${p.ep ? `S${p.ep.s} E${p.ep.e}` : esc(f.y || '')}</div></div>
      <div class="a pchap"></div>
      <div class="a pbar" data-go="pl:bar"><div class="trk"></div>${p.segs.map(() => '<div class="seg"></div>').join('')}<div class="buf"></div><div class="pld"></div>${markers.map(m => `<i class="tk${m.accent ? ' accent' : ''}" data-at="${m.t}"></i>`).join('')}<div class="knob"></div></div>
      <div class="a pel"></div><div class="a prem"></div>
      <div class="pmenu"></div><div class="pinfo"></div>
      <div class="a pbtns"><div class="pside l">${left.map(id => btn(id, p.btns.indexOf(id))).join('')}<i class="pdiv"></i></div>${btn('play', p.btns.indexOf('play'))}<div class="pside r"><i class="pdiv"></i>${right.map(id => btn(id, p.btns.indexOf(id))).join('')}</div></div>
    </div>
    <div class="pskip"></div><div class="pstill"></div><div class="pload"></div>`;
  el.classList.remove('hidden', 'started', 'shown');
  el.querySelector('.pbar').addEventListener('click', e => { // a click on the bar seeks there
    if (!PL || PL.phase === 'start') return;
    e.stopPropagation();
    const r = e.currentTarget.getBoundingClientRect(), x = (e.clientX - r.left) / r.width;
    PL.focus = 'bar'; showControls(null); commitSeek(clamp(x, 0, 1) * PL.dur);
  });
  renderLoading(); renderControls(); renderProgress(); renderSample();
}

/* LoadingType: while a title starts, its name with a slow cream glint, a hairline that fills and "Starting · source";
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
        <div class="lts"><span class="m">Starting</span><span class="d">  ·  ${esc(srcLabel(src))}</span></div></div>`;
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
  play.querySelector('.pbtn').innerHTML = ico(p.playing ? 'pause' : 'play', 50);
  play.querySelector('.plab').textContent = p.playing ? 'Pause' : 'Play';
  el.querySelector('.pbar').classList.toggle('focus', p.shown && p.focus === 'bar');
  el.querySelector('.ppause').style.visibility = p.menu || p.info ? 'hidden' : '';
  renderProgress(); renderMenu(); renderInfo();
}
function renderProgress() {
  const p = PL, el = $('#player'); if (!el || !p || !el.querySelector('.pbar')) return;
  p.drawnAt = performance.now();
  const pos = p.scrubTo >= 0 ? p.scrubTo : p.pos, focused = p.shown && p.focus === 'bar';
  const r = focused ? 18 : 12, x = t => r + (BAR_W - 2 * r) * clamp(t / p.dur, 0, 1);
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
  if ((focused || p.scrubTo >= 0 || p.snap) && active) {
    chap.textContent = p.snap ? `‹  ${active.title}  ›` : focused && p.scrubTo < 0 ? `${active.title}  ·  ▲ Chapters` : active.title;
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
function togglePlay() { const p = PL; p.playing = !p.playing; showControls(null); }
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
  p.pos = to; p.scrubTo = -1;
  p.segs.forEach(g => { if (to < g.start) g.skipped = false; });
  if (far) { p.phase = 'buf'; p.phaseAt = performance.now(); p.pct = -1; renderLoading(); } // a long jump buffers a moment
  renderProgress();
}

/* ===== Skip Intro and Next Episode: one button each, its cream fill the timer (DrainButton) ===== */
function drain(label, detail, frac) {
  const words = `${esc(label)}${detail ? `<span class="dd"> · ${esc(detail)}</span>` : ''}`;
  return `<div class="drain" data-go="pl:drain"><div class="dw">${words}</div><div class="dfill" style="clip-path:inset(0 ${100 - frac * 100}% 0 0)"><div class="dw">${words}</div></div></div>`;
}
function checkSegments() {
  const p = PL, el = $('#player .pskip'); if (!el) return;
  const now = Date.now();
  // Simulated credits start at the app's fallback window.
  if (p.btns.includes('next') && !p.upDismissed && p.pos >= p.upAt && p.phase === 'play') {
    if (!p.upNext) { p.upNext = true; p.upFrom = p.pos; if (p.shown) hideControls(true); }
    const n = nextEp(p.f, p.ep);
    el.innerHTML = drain('Next Episode', `S${n.s} E${n.e}`, (p.pos - p.upFrom) / Math.max(1, p.dur - p.upFrom));
    el.className = 'pskip on up';
    return;
  }
  if (p.upNext) { p.upNext = false; }
  // Skip Recap, then Skip Intro: inside the segment, while the controls are down, for 10 s
  const seg = p.segs.find(g => p.pos >= g.start && p.pos < g.end - 1000 && !g.skipped);
  if (seg && !p.shown) {
    if (p.skipOf !== seg) { p.skipOf = seg; p.skipAt = now; }
    const t = (now - p.skipAt) / SKIP_SHOWN;
    if (t >= 1) { seg.skipped = true; el.className = 'pskip'; el.innerHTML = ''; return; }
    el.innerHTML = drain(seg.name, '', t); el.className = 'pskip on';
    return;
  }
  p.skipOf = null; p.skipAt = 0;
  el.className = 'pskip'; el.innerHTML = '';
}

/* ===== Audio & Subtitles: Audio | Subtitles | Appearance over the picture dimmed black at 0.6 ===== */
const LANG_NAME = Object.fromEntries(LANGS);
function audioItems() {
  const orig = PL.f.lang && PL.f.lang !== 'en' ? LANG_NAME[PL.f.lang] || 'Original' : null;
  const list = [];
  if (orig) list.push({ id: 'a0', name: orig, fmt: 'Dolby Digital 5.1', def: true });
  list.push({ id: orig ? 'a1' : 'a0', name: 'English', fmt: 'Dolby Digital Plus 5.1', def: true });
  list.push({ id: 'a2', name: 'English', role: 'Commentary', fmt: 'AAC 2.0' }, { id: 'a3', name: orig === 'Spanish' ? 'French' : 'Spanish', fmt: 'Dolby Digital 5.1' }, { id: 'a4', name: 'German', fmt: 'Dolby Digital 5.1' });
  return list;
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
  const shown = items.filter(t => t.id === chosen || (col === 'audio' ? t.def && t.name !== selected?.name
    : t.id === 'off' || (!t.role && t.name !== selected?.name && (t.name === 'English' || t.name === original))));
  return shown.length < items.length ? [...shown, { id: 'more', name: 'More' }] : shown;
}
const lookRows = () => [['Size', 'size'], ['Color', 'color'], ['Background', 'bg']];
function lookIndex(k) {
  if (k === 'size') return Math.max(0, LOOK.sizeV.indexOf(sv('subSize', 100)));
  if (k === 'color') return Math.max(0, LOOK.colorV.indexOf(sv('subColor', 'white')));
  return sv('subBackground', false) ? 0 : 1;
}
function stepLook(k) {
  const i = lookIndex(k);
  if (k === 'size') setSv('subSize', LOOK.sizeV[(i + 1) % 4]);
  else if (k === 'color') setSv('subColor', LOOK.colorV[(i + 1) % 6]);
  else setSv('subBackground', i !== 0);
}
function renderMenu() {
  const p = PL, el = $('#player .pmenu'); if (!el) return;
  if (!p.menu) { el.classList.remove('on'); renderSample(); return; }
  const m = p.menu, col = (name, title) => {
    const rows = colRows(name), chosen = name === 'audio' ? p.audio : p.sub;
    const off = m.off[name] || 0;
    return `<div class="mcol" style="min-width:172px;max-width:${name === 'audio' ? 548 : 440}px;${p.exp[name] ? 'width:100vw' : 'width:max-content'}"><div class="mh">${title}</div><div class="mlist" style="height:${Math.min(rows.length, MENU_ROWS) * 68}px"><div class="min" style="transform:translateY(${-off * 68}px)">${rows.map((r, i) =>
      `<div class="mrow${m.col === name && m.i === i ? ' focus' : ''}" data-go="pm:${name}:${i}"><span class="mc">${r.id === chosen ? ico('check', 36) : ''}</span><span class="mn">${esc(r.name)}</span>${p.exp[name] && (r.role || r.fmt) ? `<span class="md">${esc([r.role, r.fmt].filter(Boolean).join(' · '))}</span>` : ''}</div>`).join('')}</div></div>${rows.length > MENU_ROWS ? `<i class="rail" style="height:${68 * MENU_ROWS * MENU_ROWS / rows.length}px;transform:translateY(${68 * off * MENU_ROWS / rows.length}px)"></i>` : ''}</div>`;
  };
  const look = `<div class="mcol look"><div class="mh">Appearance</div>${lookRows().map(([label, k], i) => {
    const v = k === 'size' ? LOOK.size[lookIndex(k)] : k === 'color' ? LOOK.color[lookIndex(k)] : LOOK.bg[lookIndex(k)];
    const dot = k === 'color' ? `<i class="dot" style="background:${LOOK.ink[LOOK.colorV[lookIndex(k)]]}"></i>` : '';
    return `<div class="mrow lk${m.col === 'look' && m.i === i ? ' focus' : ''}" data-go="pm:look:${i}"><span class="mn">${label}</span><span class="lv">${dot}${v}${chevEnd(28)}</span></div>`; }).join('')}</div>`;
  el.innerHTML = `<div class="mdim"></div><div class="a mpanel">${col('audio', 'Audio')}${col('subs', 'Subtitles')}${look}</div>`;
  const panel = el.querySelector('.mpanel');
  const spare = Math.max(0, 1920 - panel.offsetWidth);
  if (m.left == null || (!p.exp.audio && !p.exp.subs)) m.left = spare / 2;
  panel.style.left = (spare < 192 ? spare / 2 : Math.min(m.left, spare - 96)) + 'px';
  el.classList.add('on');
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
  el.style.bottom = (panel ? 1080 - panel.offsetTop + 48 : 600) + 'px';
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
    else if (k === 'Down') { if (m.i < 2) m.i++; else m.col = null; }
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
  const disc = /^REMUX\b/.test(s.release) ? '<span>BLU-RAY</span>' : '';
  return `<span${s.q === '4K' ? ' class="acc"' : ''}>${esc(s.q)}</span>${hdr || ''}${audio}<span>${esc(channels)}</span>${disc}`;
}
function renderInfo() {
  const p = PL, el = $('#player .pinfo'); if (!el) return;
  $('#player .pinfoshade').classList.toggle('on', p.info);
  if (!p.info) { el.classList.remove('on'); return; }
  const f = p.f, s = SOURCES[p.src], len = Math.floor(p.dur / 60000);
  const rt = [len >= 60 && `${Math.floor(len / 60)} hr`, len % 60 && `${len % 60} mins`].filter(Boolean).join(' ');
  const left = p.pos > 0 && p.pos < p.dur ? timeLeft(p.dur - p.pos).replace(/\b[a-z]/g, c => c.toUpperCase()) : null; // as the card's time left; the runtime until it starts
  const facts = [f.y, f.cert, left || rt].filter(Boolean).join(' • ');
  el.innerHTML = `<div class="a istack"><div class="ilogo${f.logo ? '' : ' text'}"><div class="ttl">${esc(f.t)}</div>${f.logo ? `<img src="${IMG('w500', f.logo)}" alt="${esc(f.t)}" onerror="this.parentNode.classList.add('text')">` : ''}</div>
    <div class="ifacts">${esc(facts)}</div><div class="iplot">${esc(f.plot)}</div>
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
function playerKey(k, o) {
  const p = PL;
  QUIET = 0; // someone is awake: the count of episodes with no key pressed starts again
  if (p.still) return stillKey(k);
  if (p.phase === 'start') { if (k === 'Back') closePlayer(); return; } // only Back works before the picture
  if (k === 'PlayPause') return togglePlay();
  if (k === 'FF' || k === 'RW') { showControls('bar'); return scrub(k === 'FF' ? SKIP : -SKIP); }
  const skip = $('#player .pskip');
  if (p.upNext) { // Next Episode has the remote
    if (k === 'OK') return playNext();
    if (k === 'Back') { p.upDismissed = true; p.upNext = false; checkSegments(); }
    return;
  }
  if (skip.classList.contains('on') && !p.shown && k === 'OK') { p.pos = p.skipOf.end; p.skipOf.skipped = true; p.skipOf = null; p.skipAt = 0; checkSegments(); return; } // Skip Recap / Skip Intro
  if (k === 'Back') { // with the controls up: closes the menu, then chapters, then the controls; the next Back leaves
    if (!p.shown) return closePlayer();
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
/* Change Stream: the source list over the paused picture; Back comes back to it at once, a pick plays from the same second */
function changeStream() {
  const p = PL, was = p.playing;
  p.playing = false; renderControls();
  const resume = () => { p.playing = was; showControls(null); };
  openStreams(p.f, p.ep, i => i === p.src ? resume() : reload(i), resume);
}
function playerClick(g, a, b) {
  const p = PL;
  if (g === 'pl' && a === 'wake') { if (p.phase !== 'start') { if (p.shown) hideControls(true); else showControls('play'); } return; }
  if (p.phase === 'start') return;
  if (g === 'pl' && a === 'drain') return press('OK');
  if (g === 'pl' && a === 'still') { QUIET = 0; p.still.i = +b; return stillKey('OK'); }
  if (g === 'pl' && a === 'btn') { if (!p.shown) showControls(null); p.focus = 'btn'; p.menu = p.btns[+b] === 'audio' ? p.menu : null; p.bi = +b; landed(); renderControls(); return press('OK'); }
  if (g === 'pm') {
    if (!p.menu) return;
    focusCol(a, +b);
    if (a === 'look') { stepLook(lookRows()[+b][1]); return renderControls(); }
    return menuKey('OK');
  }
}
