'use strict';
/* ===== Settings (SettingsActivity), Switch Profile (ProfilesActivity) and My Add-ons (AddonsActivity) =====
   No account data: made-up profiles and placeholder add-ons. */
const ON = 'On', OFF = 'Off', onOff = [[true, ON], [false, OFF]];
const C_ = (key, label, hint, values, perProfile) => ({ kind: 'choice', key, label, hint, values, perProfile });
const SETTINGS = {
  alwaysList: C_('alwaysList', 'When I Press Play', 'What Play and Resume do. Holding OK always shows every source.', [[false, 'Best Source'], [true, 'Show Sources']]),
  maxHeight: C_('maxHeight', 'Highest Resolution', 'Releases above this are skipped when picking a source.', [[0, 'No Limit'], [2160, '4K'], [1080, '1080p'], [720, '720p']]),
  maxSizeGb: C_('maxSizeGb', 'Largest File', 'For slow connections: big files take longer to start.', [[0, 'No Limit'], [40, '40 GB'], [30, '30 GB'], [20, '20 GB'], [10, '10 GB'], [5, '5 GB']]),
  videoPlayer: C_('videoPlayer', 'Video Player', 'Choose the app that plays your videos. With another app, ChadFlix still picks the source and saves where you stop.', [['', 'ChadFlix']]),
  release: C_('release', 'Release Type', 'Which kind of file is tried first for this profile. REMUX is the full Blu-ray.', [['', 'No Preference'], ['remux', 'Full Blu-ray (REMUX)'], ['encode', 'Smaller Encodes'], ['web', 'Web Releases']], true),
  addonText: C_('addonText', 'Source List', 'How each source reads. The add-on’s text shows what your add-on wrote, in a wider list, as in Stremio.', [[false, 'Clean'], [true, 'As the Add-on Writes It']]),
  hdrPref: C_('hdrPref', 'HDR and Dolby Vision', 'Which goes first when a title has both. Off picks plain releases.', [['', ON], ['dv', 'Dolby Vision First'], ['hdr10', 'HDR10 First'], ['off', OFF]]),
  matchFrameRate: C_('matchFrameRate', 'Match Frame Rate', 'The TV switches to the film’s rate so pans don’t judder.', onOff),
  decodeAudio: C_('decodeAudio', 'Audio Output', 'Auto sends supported formats to your audio device. PCM decodes the sound in ChadFlix.', [[false, 'Auto'], [true, 'PCM']]),
  showFps: C_('showFps', 'Show FPS', 'A frames-per-second counter in the top-left corner of the home pages.', [[false, OFF], [true, ON]]),
  displayHeight: C_('displayHeight', 'Display Resolution', 'Choose the TV resolution ChadFlix uses to pick a source. Use 4K if your box reports 1080p but outputs 4K.', [[0, 'Auto'], [1080, '1080p'], [2160, '4K']]),
  uiScale: C_('uiScale', 'Text and Poster Size', 'Makes text, posters and buttons bigger on every screen, for a TV far from your seat.', [[100, 'Normal'], [115, 'Large']]),
  clearDialogue: C_('clearDialogue', 'Clear Dialogue', 'Lifts voices above music and loud effects when using TV speakers.', [[false, OFF], [true, ON]]),
  wash: C_('wash', 'Blurred Background', 'A soft, dimmed blur of the focused title behind the home rows. Off: plain black.', [[true, ON], [false, OFF]]),
  trailerPreviews: C_('trailerPreviews', 'Trailer Previews', 'Play a trailer with sound when you pause on a title.', [[true, ON], [false, OFF]]),
  dub: C_('dub', 'Dubbed Releases', 'Original first puts dubbed releases last. My language first uses ChadFlix’s player to check the audio before automatic playback. You can still choose any source.', [['', 'No Preference'], ['original', 'Original First'], ['mine', 'My Language First']], true),
  subPref: C_('subPref', 'Subtitles by Default', 'Subtitles in your subtitle language start with the video when available.', [['on', 'Always On'], ['foreign', 'Foreign Audio Only'], ['off', OFF]], true),
  subSize: C_('subSize', 'Subtitle Size', 'How big subtitles are on screen.', [[100, 'Medium'], [130, 'Large'], [160, 'Extra Large'], [80, 'Small']]),
  subColor: C_('subColor', 'Subtitle Color', 'The color of subtitle text.', [['white', 'White'], ['gray', 'Gray'], ['yellow', 'Yellow'], ['cyan', 'Cyan'], ['cream', 'Cream'], ['warm_white', 'Warm White']]),
  subBackground: C_('subBackground', 'Subtitle Background', 'A dark box behind subtitles keeps them readable in bright scenes.', onOff),
  startTab: C_('startTab', 'Default Tab', 'Which tab opens when starting the app.', [['movies', 'Movies'], ['home', 'Home'], ['shows', 'Shows'], ['library', 'My Lists']], true),
  featuredHome: C_('featuredHome', 'Featured on Home', 'Show top recommendations and trending rows below Continue Watching.', [[false, OFF], [true, ON]], true),
  ratings: C_('ratings', 'Ratings', 'Choose the ratings on title pages and Home. Letterboxd is for films only and needs an MDBList key. Shows always use IMDb.', [['imdb', 'IMDb'], ['letterboxd', 'Letterboxd'], ['both', 'Both']]),
  episodeBadges: C_('episodeBadges', 'New Episode Badges', 'Choose the number on series posters. Newly aired counts episodes that came out after you last watched. Current season counts the episodes left in the season you watch.', [['aired', 'Newly Aired'], ['season', 'Current Season'], ['off', OFF]]),
  blurThumbnails: C_('blurThumbnails', 'Blur Episode Thumbnails', 'Blur pictures of unwatched episodes in show guides to avoid spoilers.', [[false, OFF], [true, ON]], true),
};
const SV = {}; // the stored values; unset is the first value, as SettingsActivity.stored()
function settingValue(k) { if (k in SV) return SV[k]; const c = SETTINGS[k]; return c ? c.values[0][0] : ''; }
function setSetting(k, v) {
  SV[k] = v;
  if (k === 'wash') document.body.classList.toggle('nowash', v === false);
  if (k === 'uiScale') document.body.classList.toggle('large-ui', v === 115);
  if (k === 'startTab') saveTabs();
  if (k === 'showFps') syncFps();
}
const PRESETS = [['Any Release', { release: '', hdrPref: '', maxHeight: 0, maxSizeGb: 0 }], ['Best Picture', { release: 'remux', hdrPref: 'dv', maxHeight: 0, maxSizeGb: 0 }],
  ['Balanced', { release: 'encode', hdrPref: '', maxHeight: 0, maxSizeGb: 20 }], ['Fast Start', { release: 'web', hdrPref: '', maxHeight: 1080, maxSizeGb: 10 }]];
const presetIndex = () => PRESETS.findIndex(([, m]) => Object.entries(m).every(([k, v]) => settingValue(k) === v));
const LANGUAGE_NAMES = ['English', 'Spanish', 'French', 'German', 'Italian', 'Portuguese', 'Japanese', 'Korean', 'Chinese', 'Hindi', 'Arabic', 'Dutch', 'Swedish', 'Polish', 'Turkish', 'Russian'];
const APP_LANGUAGES = ['TV Language (English)', 'English', 'Español', 'Português (Brasil)', 'Français', 'Deutsch', 'Italiano', 'हिन्दी', 'العربية'];
let ADDONS = [ // placeholders: no real add-ons, URLs or tokens
  { name: 'Example Add-on', role: 'Streams', host: 'Built-in', locked: true }, { name: 'Example Catalog Add-on', role: 'Catalogs · Titles and details', host: 'ElfHosted' },
  { name: 'Example Subtitles Add-on', role: 'Subtitles', host: 'ElfHosted' }, { name: 'Example Lists Add-on', role: 'Catalogs', host: 'Built-in', locked: true }];
const ORDINAL = ['first', 'second', 'third', 'fourth', 'fifth', 'sixth'];
const LETTERBOXD_ROWS = ['Friends Activity', ...Object.values(LISTS).flat().map(l => l.name)]; // as the tab orders them
const CUSTOM = { // Customize Home: each page's On rows in their order, then the rest A to Z
  movies: { on: ['All Genres', 'Action', 'Comedy', 'Drama', 'Thriller', 'Horror', 'Science Fiction', 'Animation', 'Crime', 'Romance', 'Documentary', 'A24'] },
  shows: { on: ['All Genres', 'Drama', 'Comedy', 'Crime', 'Action & Adventure', 'Sci-Fi & Fantasy', 'Animation', 'Mystery', 'Documentary', 'Reality'] },
  services: { on: NETWORKS.map(n => n[0]) },
  letterboxd: { on: LETTERBOXD_ROWS.slice() },
};
CUSTOM.movies.off = [...G_MOVIE, 'Anime'].sort().filter(g => !CUSTOM.movies.on.includes(g)); CUSTOM.shows.off = [...G_SHOW, 'Anime'].sort().filter(g => !CUSTOM.shows.on.includes(g));
CUSTOM.services.off = []; CUSTOM.letterboxd.off = [];
const homeGenres = tab => CUSTOM[tab].on;
const lbxRowOn = name => CUSTOM.letterboxd.on.includes(name);
const TABS = [['Movies', true, 'movies'], ['Shows', true, 'shows'], ['Services', true, 'services'], ['My Lists', true, 'mylists'], ['Letterboxd', true, 'letterboxd']];
function saveTabs() {
  try { localStorage.setItem('chadflix-tabs', JSON.stringify({ tabs: TABS, start: settingValue('startTab') })); } catch {}
}
function loadTabs() {
  try {
    const saved = JSON.parse(localStorage.getItem('chadflix-tabs'));
    if (saved?.tabs?.length === TABS.length && TABS.every(([, , id]) => saved.tabs.some(t => t[2] === id))) {
      TABS.splice(0, TABS.length, ...saved.tabs);
    }
    if (SETTINGS.startTab.values.some(([id]) => id === saved?.start)) SV.startTab = saved.start;
  } catch {}
}

let fpsFrame = 0, fpsStart = 0, fpsCount = 0;
function syncFps() {
  const el = $('#fps');
  el.hidden = !settingValue('showFps');
  cancelAnimationFrame(fpsFrame);
  if (el.hidden) return;
  fpsStart = 0; fpsCount = 0;
  function frame(now) {
    el.style.visibility = Trailer.home() ? '' : 'hidden';
    if (!fpsStart) fpsStart = now;
    fpsCount++;
    if (now - fpsStart >= 1000) {
      el.textContent = `${Math.round(fpsCount * 1000 / (now - fpsStart))} fps`;
      fpsStart = now; fpsCount = 0;
    }
    fpsFrame = requestAnimationFrame(frame);
  }
  fpsFrame = requestAnimationFrame(frame);
}

const GROUPS = [['Streams', 'play', 'Choose how ChadFlix finds and starts a source.'], ['Picture & Sound', 'tv', 'Choose the picture and sound this TV can play.'],
  ['Subtitles', 'subtitles', 'Set how subtitles start and appear.'], ['Language', 'language', 'Choose the languages for menus, audio and dubbing.'],
  ['Customize Home', 'home', 'How Home looks for this profile.'], ['Profile & Add-ons', 'person', 'Who’s watching, and the add-ons connected to this profile.'],
  ['Advanced', 'settings', 'Settings most people never need to change.'], ['About', 'info', 'About ChadFlix.']];
const lang = (key, label, hint, empty = 'TV Language') => ({ kind: 'lang', key, label, hint, empty, perProfile: true });
const act = (label, value, hint, open, o = {}) => Object.assign({ kind: 'action', label, value, hint, open }, o);
const VERSION = '1.4-chadflix.14', DEMO_UPDATE = '1.4-chadflix.15';
let updateReady = new URLSearchParams(location.hash.slice(1)).has('update');
const updateDot = () => updateReady ? '<i class="update-dot"></i>' : '';
function groupRows(g) {
  const S = SETTINGS;
  switch (g) {
    case 0: return [{ kind: 'preset', label: 'Source Choice', hint: 'Best picture: full Blu-ray and Dolby Vision first. Balanced: smaller files. Fast start: web releases. Any release: the sharpest copy, whatever the release.' },
      S.alwaysList, S.maxHeight, S.maxSizeGb];
    case 1: return [S.displayHeight, S.uiScale, S.clearDialogue, S.wash, S.trailerPreviews];
    case 2: return [S.subPref, lang('subLang', 'Subtitle Language', 'Which subtitles start with the video, and which come first in the list while watching.'), S.subSize, S.subColor, S.subBackground];
    case 3: return [act('App Language', () => APP_LANGUAGES[SV.appLang || 0], 'Menus, buttons and settings show in this language. Titles and descriptions come from your add-ons.',
        () => choose({ title: 'App Language', items: APP_LANGUAGES, checked: SV.appLang || 0, pick: i => { SV.appLang = i; if (i > 1) toast('The demo stays in English.'); renderSettings(); } }), { right: true }),
      lang('audioLang', 'Audio Language', 'The dub to start with when a file has several. Changeable while watching.'),
      lang('audioFallback', 'Fallback Audio Language', 'With My language first, ChadFlix tries your chosen language, this fallback, then English. Select Off to use only your chosen language.', OFF), S.dub];
    case 5: return [act('Switch Profile', () => '', 'Choose who is watching.', () => openProfiles(true)),
      act('My Add-ons', () => `${ADDONS.length} Installed`, 'Add by URL, reorder or remove this profile’s add-ons.', openAddons),
      act('Share My Streaming Sources', () => SV.share ? ON : OFF, 'Other profiles on this TV can find sources with this profile’s stream add-ons. Your add-on’s provider may see what they play.', () => { SV.share = !SV.share; renderSettings(); }),
      act('Shared by Sam', () => 'Example Add-on', 'Sam shares these stream add-ons with every profile on this TV. Your history stays yours.', () => {})];
    case 6: return [S.videoPlayer, S.release, S.addonText, S.hdrPref, S.matchFrameRate, S.decodeAudio, S.showFps,
      act('MDBList Key', () => SV.mdb ? 'Set' : 'Not Set', 'Your free API key from mdblist.com/preferences. ChadFlix uses it only to get Letterboxd ratings.', () => toast('On the TV, the key is typed on your phone (a QR code). Not in this demo.')),
      act('Reload Add-ons from Stremio', () => SV.reload || '', 'Fetch this profile’s add-ons after installing some elsewhere.', () => { SV.reload = 'Reloading…'; renderSettings(); setTimeout(() => { SV.reload = `${ADDONS.length} Installed`; if (SET) renderSettings(); }, 900); }),
      act('Clear Local Storage', () => '', 'Removes profiles, settings and saved data from this TV. Stremio accounts stay as they are.', () => choose({ title: 'Clear Local Storage?', message: 'This removes saved profiles, settings and cached data from this TV. It does not cancel your Stremio account.',
        items: ['Cancel', 'Clear'], pick: i => { if (i === 1) toast('Nothing is stored in this demo.'); } }))];
    case 7: return [{ kind: 'brand' },
      act('ChadFlix', () => `Version ${VERSION}`, 'ChadFlix is a TV interface for your Stremio account.', () => choose({ title: 'ChadFlix', message: 'A TV interface for your Stremio account. This product uses the TMDB API but is not endorsed or certified by TMDB.', items: ['OK'], pick: () => {} })),
      act('Based on Alder by aradhyas8', () => '', 'ChadFlix is a fork of Alder by aradhyas8 (github.com/aradhyas8/Alder), licensed under GPL-3.0.', () => {}),
      act('What’s New', () => `Version ${VERSION}`, 'The changes in the version on this TV.', openWhatsNew),
      act('Updates', () => updateReady ? `Install ${DEMO_UPDATE}` : 'Up to Date', 'New versions come from ChadFlix’s releases on GitHub.', () => { if (updateReady) offerUpdate(); })];
  }
  return [];
}
function offerUpdate() {
  choose({ title: `ChadFlix ${DEMO_UPDATE} Is Ready`, message: 'Install it now? It takes a minute, and your profiles and settings stay.',
    items: ['Later', 'Install'], w: 700, pick: i => {
      if (i === 0) return;
      updateReady = false;
      buildHome();
      if (X?.mode === 'search') renderExplore(true);
      if (SET) renderSettings();
      toast('Update installed in the demo.');
    } });
}

const RELEASE_NOTES = [
  ['Highlights', 'Watchlist Covers in My Lists', 'Spot your watchlists by their poster collages. My Lists now uses the same layout as Letterboxd.', 'My Lists › Watchlists', 'watchlists'],
  ['', 'Find Your Place on Home', 'A slim scroll rail at the left edge of Home shows where you are as you move between rows.', 'Home', 'home-rail'],
  ['', 'See How Much Is Left', 'When you’re partway through a title, its remaining time replaces the full runtime.', 'Continue Watching', 'time-left'],
  ['Easier to Use', 'Switch Profiles from Home', 'Select the profile icon to open Switch Profile directly.', 'Home › Profile Icon'],
  ['', 'Choose Which Rows You See', 'On Movies, Shows and Services, Hide Row turns off that tab’s row toggle. Turn it back on to restore the row.', 'Settings › Customize Home'],
  ['', 'A Shorter Continue Watching Menu', 'Hold OK on a Continue Watching poster for its actions. Info has been removed from this menu.', 'Continue Watching › Hold OK'],
  ['', 'Smoother Scrolling and Tab Switches', 'After a pause on the home screen, more artwork is ready for your first scroll on Movies and Shows. Switching tabs is smoother too.'],
];
let releaseFocus = -1, releaseNote = 0, releaseThenUpdate = false;
function openWhatsNew() {
  releaseFocus = releaseNote = 0;
  $('#release').classList.remove('hidden');
  renderWhatsNew();
}
function renderWhatsNew() {
  const [, title, summary, path, art] = RELEASE_NOTES[releaseNote];
  $('#release').innerHTML = `<header><img src="wordmark.png" alt="ChadFlix"><strong>What’s New</strong><span>Version ${VERSION}</span></header>
    <div class="release-page"><section class="release-detail${art ? ' illustrated' : ''}"><h1>${title}</h1>
      ${art ? `<img src="release/${art}.webp" alt="">` : ''}<p>${summary}</p>${path ? `<div class="release-path">${path}</div>` : ''}</section>
    <aside>${RELEASE_NOTES.map(([group, name, , , thumb], i) => `${group ? `<h2>${group}</h2>` : ''}<div class="release-item${i === releaseNote ? ' selected' : ''}" data-go="release:${i}">
      ${thumb ? `<img src="release/${thumb}.webp" alt="">` : ''}${name}</div>`).join('')}
    <footer><span class="${releaseFocus === RELEASE_NOTES.length ? 'focus' : ''}" data-go="release:${RELEASE_NOTES.length}">Got It</span></footer></aside></div>`;
}
function releaseClick(i) {
  if (i === RELEASE_NOTES.length) return closeWhatsNew();
  releaseFocus = releaseNote = i;
  renderWhatsNew();
}
function releaseKey(k, repeat) {
  if (k === 'Back' || (k === 'OK' && !repeat && releaseFocus === RELEASE_NOTES.length)) return closeWhatsNew();
  if (k !== 'Up' && k !== 'Down') return;
  releaseFocus = clamp(releaseFocus + (k === 'Up' ? -1 : 1), 0, RELEASE_NOTES.length);
  if (releaseFocus < RELEASE_NOTES.length) releaseNote = releaseFocus;
  renderWhatsNew();
}
function closeWhatsNew() {
  releaseFocus = -1;
  const el = $('#release');
  el.classList.add('hidden'); el.innerHTML = '';
  if (releaseThenUpdate) { releaseThenUpdate = false; offerUpdate(); }
}
function showReleaseOnStart() {
  // The scripted screenshot entry points go straight to their requested screens.
  if (location.hash.includes('keys=')) return;
  try {
    if (localStorage.getItem('chadflix-seen-release') === VERSION) {
      if (updateReady) offerUpdate();
      return;
    }
    localStorage.setItem('chadflix-seen-release', VERSION);
  } catch {}
  releaseThenUpdate = updateReady;
  openWhatsNew();
}
function generalRows() {
  const S = SETTINGS;
  return [S.startTab, act('Tabs', () => `${TABS.filter(t => t[1]).length} of ${TABS.length} Shown`, 'Choose which tabs the top bar shows, and in what order. Home always comes first.', tabsMenu, { perProfile: true }),
    S.featuredHome, S.ratings, S.episodeBadges, S.blurThumbnails,
    ...(HIDDEN_ROWS.size ? [act('Hidden Rows', () => String(HIDDEN_ROWS.size), 'Put back a catalog row you hid.', () => {
      const rows = [...HIDDEN_ROWS].sort();
      choose({ title: 'Hidden Rows', items: rows, pick: i => { HIDDEN_ROWS.delete(rows[i]); renderSettings(); } });
    })] : []),
    act('Hidden from Continue Watching', () => String(HIDDEN_CW.size), 'Put back a title you removed from Continue Watching.', () => {
      const titles = [...HIDDEN_CW];
      if (!titles.length) return choose({ title: 'Nothing Is Hidden', message: 'Titles you remove from Continue Watching show here.', items: ['OK'], pick: () => {} });
      choose({ title: 'Hidden from Continue Watching', message: 'Select a title to put it back.', items: titles.map(f => f.t), pick: i => { HIDDEN_CW.delete(titles[i]); renderSettings(); } });
    })];
}
function tabsMenu(focus = 0) {
  choose({ title: 'Tabs', maxHeight: 0.85, message: 'Left to right, as in the top bar. Select a tab to show, hide or move it.', items: TABS.map(([n, on]) => `${n}  ·  ${on ? ON : OFF}`), focus,
    pick: i => {
      const opts = [[TABS[i][1] ? 'Hide' : 'Show', () => { TABS[i][1] = !TABS[i][1]; return i; }], ...(i > 0 ? [['Move Left', () => { TABS.splice(i - 1, 0, TABS.splice(i, 1)[0]); return i - 1; }]] : []),
        ...(i < TABS.length - 1 ? [['Move Right', () => { TABS.splice(i + 1, 0, TABS.splice(i, 1)[0]); return i + 1; }]] : [])];
      choose({ title: TABS[i][0], items: opts.map(o => o[0]), back: () => tabsMenu(i), pick: j => { const at = opts[j][1](); saveTabs(); renderSettings(); tabsMenu(at); } });
    }, back: renderSettings });
}

/* ===== State, open and close ===== */
let SET = null;
function openSettings() {
  SET = { page: 'main', g: 0, zone: 'groups', r: 0, off: 0, from: X ? 'search' : 'home', scale: uiFactor(), cust: { tab: 0, zone: 'tabs', i: 0, edit: false, picked: -1, okDown: false, held: false } };
  $('#settings').classList.remove('hidden'); renderSettings();
}
function closeSettings() {
  clearTimeout(profileClockTimer);
  const nav = BAR.join(), sizeChanged = SET.scale != null && SET.scale !== uiFactor();
  SET = null; const el = $('#settings'); el.classList.add('hidden'); el.innerHTML = '';
  if (sizeChanged) homeOn = null;
  buildHome(); // Customize Home's rows and the wash show at once
  if (X) renderExplore(sizeChanged || (X.mode === 'search' && nav !== BAR.join()));
}
/* Switch Profile: Who's here tonight? (also the avatar on Home and Search) */
function openProfiles(fromSettings) {
  if (!SET) { SET = { page: 'profiles', g: 5, zone: 'groups', r: 0, off: 0, alone: true, pi: PROFILE, cust: { tab: 0, zone: 'tabs', i: 0 } }; $('#settings').classList.remove('hidden'); }
  else SET.page = 'profiles';
  profilePicker();
}
function openAddons() { SET.page = 'addons'; SET.ai = 0; renderSettings(); }

/* ===== Drawing ===== */
const rowsFor = () => SET.g === 4 ? null : groupRows(SET.g);
function valueHtml(row, focused) {
  if (row.kind === 'choice') {
    const v = settingValue(row.key), i = Math.max(0, row.values.findIndex(x => x[0] === v)), words = row.values[i][1];
    const isSwitch = row.values.length === 2 && row.values.every(x => x[1] === ON || x[1] === OFF);
    if (isSwitch) return `<span class="sv${focused ? ' lit' : ''}">${words}</span><span class="sw${words === ON ? ' on' : ''}"><i></i></span>`;
    return `<span class="sv${focused ? ' f' : ''}">${esc(words)}  ›</span>`;
  }
  if (row.kind === 'preset') { const i = presetIndex(); return `<span class="sv${focused ? ' f' : ''}">${i < 0 ? 'Custom' : PRESETS[i][0]}  ›</span>`; }
  if (row.kind === 'lang') { const v = SV[row.key]; return `<span class="sv${focused ? ' f' : ''}">${esc(v || row.empty)}  ›</span>`; }
  const v = row.value(); return `<span class="sv${focused ? ' f' : ''}">${v ? esc(v) + '  ›' : '›'}</span>`;
}
function rowHtml(row, i, focused, go) {
  if (row.kind === 'brand') return `<div class="sbrand"><img src="wordmark.png" alt="ChadFlix"></div>`;
  return `<div class="srow${focused ? ' focus' : ''}" data-go="${go}:${i}"><span class="sl">${esc(row.label)}</span>${row.perProfile ? '<span class="tp">THIS PROFILE</span>' : ''}<span class="sp"></span>${valueHtml(row, focused)}</div>`;
}
const ROW_H = 84, ROWS_MAX = 660;
function renderSettings() {
  clearTimeout(profileClockTimer);
  const el = $('#settings'); if (!SET) return;
  if (SET.page === 'profiles') return renderProfiles(el);
  if (SET.page === 'addons') return renderAddons(el);
  const S = SET, rows = rowsFor(), inRows = S.zone === 'rows';
  let hint = GROUPS[S.g][2], body = '';
  if (rows) {
    const live = rows.filter(r => r.kind !== 'brand');
    if (inRows && live[S.r]) hint = live[S.r].hint;
    let n = -1;
    body = rows.map(r => r.kind === 'brand' ? rowHtml(r) : (n++, rowHtml(r, n, inRows && n === S.r, 'sr'))).join('');
    const before = rows.findIndex(r => r === live[S.r]), top = (rows[0].kind === 'brand' ? 92 : 0) + (before - (rows[0].kind === 'brand' ? 1 : 0)) * ROW_H;
    if (inRows) { if (top < S.off) S.off = top; else if (top + ROW_H > S.off + ROWS_MAX) S.off = top + ROW_H - ROWS_MAX; } else S.off = 0;
  } else { const c = customizeHtml(); body = c.html; hint = c.hint; }
  el.innerHTML = `<div class="shead"><div class="sav">${esc(initialOf(profileName()))}</div><div class="stitle">Settings</div><div class="sprof">Profile ${esc(profileName())}</div><div class="sclock">${clockNow()}</div></div>
    <div class="a sgroups">${GROUPS.map(([name, icon], i) => `${i === 6 ? '<i class="sdiv"></i>' : ''}<div class="sg${i === S.g ? ' sel' : ''}${S.zone === 'groups' && i === S.g ? ' focus' : ''}${i >= 6 ? ' quiet' : ''}" data-go="sg:${i}"><span class="sdot">•</span>${ico(icon, 28)}<span>${esc(name)}</span>${i === 7 ? updateDot() : ''}</div>`).join('')}</div>
    <div class="a sdetail"><div class="sdt">${esc(GROUPS[S.g][0])}</div><div class="srows${rows ? '' : ' cust'}"${rows ? ` style="max-height:${ROWS_MAX}px"` : ''}><div class="sin" style="transform:translateY(${-S.off}px)">${body}</div></div><div class="shint">${esc(hint)}</div></div>`;
  if (rows) {
    const panel = el.querySelector('.sdetail'), viewport = panel.querySelector('.srows');
    panelRail(panel, viewport, viewport.firstElementChild.offsetHeight > ROWS_MAX ? rows.filter(r => r.kind !== 'brand').length : 0, S.r, !inRows);
  }
}
function panelRail(panel, viewport, count, row, header) {
  const rail = SET.rail || (SET.rail = document.createElement('div'));
  rail.className = 'scrollrail';
  rail.setAttribute('aria-hidden', 'true');
  panel.append(rail);
  const height = Math.min(496, viewport.clientHeight);
  Object.assign(rail.style, {left: '-48px', top: viewport.offsetTop + (viewport.clientHeight - height) / 2 + 'px', height: height + 'px'});
  updateRail(rail, count, row, header, false, height);
}

/* Customize Home: General | Movies | Shows | Services | Letterboxd pills; General's rows, or On and Off columns */
const CUST_TABS = ['General', 'Movies', 'Shows', 'Services', 'Letterboxd'], CUST_KEY = [null, 'movies', 'shows', 'services', 'letterboxd'];
function customizeHtml() {
  const C = SET.cust, inC = SET.zone === 'rows';
  const pills = `<div class="ctabs">${CUST_TABS.map((t, i) => `<div class="ctab${i === C.tab ? ' open' : ''}${inC && C.zone === 'tabs' && C.i === i ? ' focus' : ''}" data-go="ct:${i}">${t}</div>`).join('')}</div>`;
  if (C.tab === 0) {
    const rows = generalRows(), hint = inC && C.zone === 'rows' ? rows[C.i].hint : 'How Home looks for this profile.';
    return { html: pills + rows.map((r, i) => rowHtml(r, i, inC && C.zone === 'rows' && C.i === i, 'cr')).join(''), hint };
  }
  const L = CUSTOM[CUST_KEY[C.tab]], COL_H = 500, CROW = 68;
  C.off = C.off || {};
  const scroll = (name, n, lead) => { // the focused row always shows; the list scrolls by rows
    let off = C.off[name] || 0;
    if (inC && C.zone === name) { const top = (C.i + lead) * CROW; if (top < off) off = top; else if (top + CROW > off + COL_H) off = top + CROW - COL_H; }
    return (C.off[name] = clamp(off, 0, Math.max(0, (n + lead) * CROW - COL_H)));
  };
  const col = (name, list) => `<div class="ccol"><div class="ch">${name === 'on' ? ON : OFF}</div><div class="clist" style="height:${COL_H}px"><div class="cin" style="transform:translateY(${-scroll(name, list.length, name === 'on' && C.tab < 3 ? 1 : 0)}px)">${name === 'on' && C.tab < 3 ?`<div class="crow lock">${ico('lock', 26)}<span>Continue Watching  ·  Always First</span></div>` : ''}${list.map((t, i) => {
    const f = inC && C.zone === name && C.i === i, up = name === 'on' && C.picked === i;
    return `<div class="crow${f ? ' focus' : ''}${up ? ' up' : ''}${C.edit && name === 'on' && !up ? ' wob' : ''}${name === 'off' ? ' off' : ''}" style="--d:${-(i * 83 % 280)}ms" data-go="cc:${name}:${i}"><span>${esc(t)}</span>${name === 'on' ? ico('grip', 28) : ''}</div>`; }).join('')}</div></div></div>`;
  return { html: pills + `<div class="ccols">${col('on', L.on)}${col('off', L.off)}</div>`, hint: 'Choose which rows appear on this page and set their order for this profile.' };
}

/* ===== Keys ===== */
function activate(row) {
  if (row.kind === 'choice') { const i = Math.max(0, row.values.findIndex(x => x[0] === settingValue(row.key))); setSetting(row.key, row.values[(i + 1) % row.values.length][0]); }
  else if (row.kind === 'preset') { const i = presetIndex(); Object.entries(PRESETS[(i + 1) % PRESETS.length][1]).forEach(([k, v]) => setSetting(k, v)); }
  else if (row.kind === 'lang') {
    const items = [row.empty, ...LANGUAGE_NAMES];
    return choose({ title: row.label, items, checked: Math.max(0, items.indexOf(SV[row.key] || row.empty)), pick: i => { SV[row.key] = i ? items[i] : ''; renderSettings(); } });
  } else return row.open();
  renderSettings();
}
const rightOpens = row => row.kind !== 'action' || row.right; // choice, language and preset rows open on Right too (clickOnRight)
function settingsKey(k, o = {}) {
  const S = SET;
  if (S.page === 'profiles') return profilesKey(k, o);
  if (S.page === 'addons') return addonsKey(k);
  if (k === 'OKup') return custOkUp();
  if (S.zone === 'groups') {
    if (k === 'Up') { S.g = Math.max(0, S.g - 1); S.r = 0; } // focus on a group opens it
    else if (k === 'Down') { S.g = Math.min(GROUPS.length - 1, S.g + 1); S.r = 0; }
    else if (k === 'Right' || k === 'OK') { S.zone = 'rows'; S.r = 0; if (S.g === 4) Object.assign(S.cust, { zone: 'tabs', i: S.cust.tab }); }
    else if (k === 'Back') return closeSettings();
    else return;
    return renderSettings();
  }
  if (S.g === 4) return customizeKey(k, o);
  const rows = rowsFor().filter(r => r.kind !== 'brand'), row = rows[S.r];
  if (k === 'Up') { if (S.r > 0) S.r--; else S.zone = 'groups'; }
  else if (k === 'Down') { if (S.r < rows.length - 1) S.r++; } // the rows end where they end
  else if (k === 'Left' || k === 'Back') S.zone = 'groups';
  else if (k === 'OK' || (k === 'Right' && rightOpens(row))) return activate(row);
  else return;
  renderSettings();
}
function customizeKey(k, o) {
  const C = SET.cust;
  if (C.zone === 'tabs') {
    if (k === 'Left') { if (C.i === 0) SET.zone = 'groups'; else C.i--; }
    else if (k === 'Right') C.i = Math.min(CUST_TABS.length - 1, C.i + 1);
    else if (k === 'Down' || k === 'OK') { const L = CUSTOM[CUST_KEY[C.tab]]; if (C.tab === 0) { C.zone = 'rows'; C.i = 0; } else if (L.on.length) { C.zone = 'on'; C.i = 0; } else if (L.off.length) { C.zone = 'off'; C.i = 0; } }
    else if (k === 'Back') SET.zone = 'groups';
    else return;
    if (C.zone === 'tabs' && C.tab !== C.i) { C.tab = C.i; C.edit = false; C.picked = -1; } // focus on a pill opens it
    return renderSettings();
  }
  if (C.zone === 'rows') { // General
    const rows = generalRows(), row = rows[C.i];
    if (k === 'Up') { if (C.i > 0) C.i--; else { C.zone = 'tabs'; C.i = 0; } }
    else if (k === 'Down') { if (C.i < rows.length - 1) C.i++; }
    else if (k === 'Left' || k === 'Back') SET.zone = 'groups';
    else if (k === 'OK' || (k === 'Right' && rightOpens(row))) return activate(row);
    else return;
    return renderSettings();
  }
  const L = CUSTOM[CUST_KEY[C.tab]], list = C.zone === 'on' ? L.on : L.off;
  if (k === 'OK') {
    if (o.kb && !o.rep) { C.okDown = true; C.held = false; return; } // the keyboard's OK clicks on release; held, it's edit mode
    if (o.rep) { if (C.okDown && !C.held) { C.held = true; if (C.zone === 'on') { C.edit = !C.edit; C.picked = -1; renderSettings(); } } return; }
    return custClick();
  }
  if (k === 'Back') { if (C.picked >= 0) C.picked = -1; else if (C.edit) C.edit = false; else SET.zone = 'groups'; return renderSettings(); }
  if (k === 'Right') { if (C.zone === 'on' && !C.edit && L.off.length) { C.zone = 'off'; C.i = Math.min(C.i, L.off.length - 1); } }
  else if (k === 'Left') { if (C.zone === 'off') { if (L.on.length) { C.zone = 'on'; C.i = Math.min(C.i, L.on.length - 1); } } else if (!C.edit) SET.zone = 'groups'; }
  else if (k === 'Up' || k === 'Down') {
    const j = C.i + (k === 'Up' ? -1 : 1);
    if (C.zone === 'on' && C.edit && C.picked === C.i) { if (j >= 0 && j < L.on.length) { [L.on[C.i], L.on[j]] = [L.on[j], L.on[C.i]]; C.picked = j; C.i = j; } } // move the picked-up row
    else if (j < 0) { if (!C.edit) { C.zone = 'tabs'; C.i = C.tab; } } // Up from the top: the open pill (not while rows wobble)
    else if (j < list.length) C.i = j;
  } else return;
  renderSettings();
}
function custOkUp() { const C = SET.cust; if (C.okDown && !C.held) { C.okDown = false; custClick(); } C.okDown = false; C.held = false; }
function custClick() {
  const C = SET.cust, L = CUSTOM[CUST_KEY[C.tab]];
  if (C.zone === 'on') {
    if (C.edit) { C.picked = C.picked === C.i ? -1 : C.i; return renderSettings(); } // pick it up / drop it
    if (!L.on.length) return;
    const t = L.on.splice(C.i, 1)[0]; L.off = [...L.off, t].sort((a, b) => a.localeCompare(b)); // Off: out of the order, A to Z
    if (!L.on.length) { C.zone = L.off.length ? 'off' : 'tabs'; C.i = 0; } else C.i = Math.min(C.i, L.on.length - 1);
  } else if (C.zone === 'off') {
    const t = L.off.splice(C.i, 1)[0]; L.on.push(t); // On: at the bottom of On
    if (!L.off.length) { C.zone = 'on'; C.i = L.on.length - 1; } else C.i = Math.min(C.i, L.off.length - 1);
  }
  renderSettings();
}

/* ===== Switch Profile ===== */
const PF_BRAND = '<img class="pfbrand" src="wordmark.png" alt="ChadFlix">';
const PF_COLOURS = ['Tungsten', 'Clay', 'Sage', 'Lavender', 'Honey'];
const PF_KEYS = ['abcdef', 'ghijkl', 'mnopqr', 'stuvwx', 'yz'].map(row => [...row])
  .concat([['⇧', 'SPACE', '⌫', '⌨']]);
let profileClockTimer;
function updateProfileClock(clock) {
  clock.textContent = clockNow();
  profileClockTimer = setTimeout(() => updateProfileClock(clock), 60000 - Date.now() % 60000);
}
const pfTitle = p => p.name.charAt(0).toUpperCase() + p.name.slice(1);
const pfFace = p => `<div class="pfa" style="background-color:${p.color}">${esc(initialOf(p.name))}</div>`;
function profileArt(p, picker) {
  return `<div class="pfart${picker ? ' picker' : ''}"><div style="background-image:${profileArtUrl(p)}"></div></div>`;
}
function profileArtUrl(p) {
  const art = IMG('w1280', ALL_TITLES.find(f => f.id === p?.last)?.back);
  return art ? `url('${art}')` : 'none';
}
function updateProfileFocus() {
  const S = SET, el = $('#settings');
  el.querySelectorAll('.pfrow .pf').forEach((tile, i) => tile.classList.toggle('focus', !S.pfManage && i === S.pi));
  el.querySelector('.pfmanage').classList.toggle('focus', !!S.pfManage);
  el.querySelector('.pfart > div').style.backgroundImage = profileArtUrl(PROFILES[S.pi]);
}
function renderProfiles(el) {
  const S = SET, E = S.pfEdit;
  if (E) {
    const art = profileArt(PROFILES[PROFILE], false);
    if (E.kind === 'pin') {
      el.innerHTML = `${art}<div class="pfpin"><h2>${esc(E.title)}</h2>
        <div class="pfboxes${E.error ? ' shake' : ''}">${E.digits.map((d, i) =>
          `<button class="pfglass${i === E.i ? ' focus' : ''}" data-go="pfd:${i}" aria-label="Digit ${i + 1}">${d < 0 ? '' : i === E.i ? d : '•'}</button>`).join('')}</div>
        <div class="pferror" role="status">${E.error || ''}</div>
        <div class="pfpinhelp">▲ ▼ Change a Digit &nbsp;&nbsp; ◀ ▶ Move &nbsp;&nbsp; OK to Confirm</div></div>`;
      return;
    }
    el.innerHTML = `${art}${PF_BRAND}<div class="pfrename"><div><h2>Rename ${esc(E.p.name)}</h2>
      <p>History and add-ons stay as they are.</p>
      <input class="pfglass${E.r < 0 ? ' focus' : ''}" aria-label="Your Name" placeholder="Your Name" value="${esc(E.name)}">
      <div class="pfkeyboard pfglass">${PF_KEYS.map((row, r) => `<div>${row.map((key, c) =>
        `<button class="${E.r === r && E.c === c ? 'focus' : ''}" data-go="pfkey:${r}:${c}">${E.upper ? key.toUpperCase() : key}</button>`).join('')}</div>`).join('')}</div>
      <div class="pferror" role="status">${E.error || ''}</div><button class="pfchip${E.r === PF_KEYS.length ? ' focus' : ''}" data-go="pfsave">Save</button>
      </div><div class="pfpreview">${pfFace({...E.p, name: E.name})}<b>${esc(E.name)}</b></div></div>`;
    el.querySelector('input').oninput = e => {
      E.name = e.target.value; E.error = '';
      el.querySelector('.pfpreview b').textContent = E.name;
      el.querySelector('.pfpreview .pfa').textContent = initialOf(E.name);
      el.querySelector('.pferror').textContent = '';
    };
    return;
  }
  el.innerHTML = `${profileArt(PROFILES[S.pi], true)}<div class="pfwrap">${PF_BRAND}<div class="sclock"></div>
    <div class="pfh">Who's Here Tonight?</div><div class="pfrow">${[...PROFILES, null].map((p, i) =>
    `<div class="pf${i === S.pi && !S.pfManage ? ' focus' : ''}${p ? '' : ' add'}" data-go="pf:${i}">${p ? pfFace(p) : '<div class="pfa pfglass">+</div>'}<div class="pfn">${p ? esc(pfTitle(p)) + (p.pin ? ico('lock', 24) : '') : 'Add'}</div></div>`).join('')}</div>
    <button class="pfchip pfmanage${S.pfManage ? ' focus' : ''}" data-go="pfmanage">Manage Profiles</button>
    <div class="pfk"><kbd>Hold OK</kbd>Rename · PIN · Colour · Remove</div></div>`;
  updateProfileClock(el.querySelector('.sclock'));
}
function profilePicker() {
  Object.assign(SET, { pfEdit: null, pfDown: null, pfManage: false, pi: PROFILE });
  renderSettings();
}
function profileChange() { saveProfiles(); profilePicker(); }
function profilesKey(k, o) {
  const S = SET;
  if (S.pfEdit) return profileEditKey(k);
  if (k === 'OK' && o.kb && !S.pfManage && PROFILES[S.pi]) {
    if (!o.rep) S.pfDown = S.pi;
    else if (S.pfDown === S.pi) { S.pfDown = null; profileMenu(PROFILES[S.pi]); }
    return;
  }
  if (k === 'OKup') {
    if (S.pfDown == null || S.pfDown !== S.pi) return;
    k = 'OK';
  }
  S.pfDown = null;
  if (k === 'Left' && !S.pfManage) S.pi = Math.max(0, S.pi - 1);
  else if (k === 'Right' && !S.pfManage) S.pi = Math.min(PROFILES.length, S.pi + 1);
  else if (k === 'Down') S.pfManage = true;
  else if (k === 'Up') S.pfManage = false;
  else if (k === 'Back') return withProfilePin(PROFILES[PROFILE], () => {
    if (S.alone) return closeSettings();
    S.pfEdit = null; S.page = 'main'; renderSettings();
  });
  else if (k === 'OK' && !o.rep) {
    if (S.pfManage) return choose({ title: 'Manage Profiles', items: PROFILES.map(p => p.name), pick: i => profileMenu(PROFILES[i]) });
    const p = PROFILES[S.pi];
    if (!p) return toast('Adding a profile isn’t in this demo.');
    return withProfilePin(p, () => {
      PROFILE = PROFILES.indexOf(p);
      if (X) closeExplore();
      H.zone = 'rows'; H.row = 0;
      closeSettings();
    });
  } else return;
  updateProfileFocus();
}
function profileMenu(p) {
  const actions = [
    ['Rename', () => { SET.pfEdit = { kind: 'name', p, name: p.name, r: 0, c: 0 }; renderSettings(); }],
    [p.pin ? 'Change PIN' : 'Set a PIN', () => askProfilePin(`Choose a PIN for ${p.name}`, first => {
      askProfilePin('Enter It Again', second => {
        if (first !== second) return false;
        p.pin = second; profileChange(); return true;
      }, "PINs don't match. Try again.");
      return true;
    })],
    ['Colour', () => choose({ title: `${p.name}'s Portrait`, items: PF_COLOURS, checked: PROFILE_COLORS.indexOf(p.color),
      pick: i => { p.color = PROFILE_COLORS[i]; profileChange(); } })],
    ...(p.pin ? [['Remove PIN', () => { delete p.pin; profileChange(); }]] : []),
    ['Remove Profile', () => {
      profilePicker();
      choose({ title: `Remove ${p.name}?`, message: `This signs ${p.name} out on this TV. Their Stremio account, history and addons stay as they are.`,
        items: ['Cancel', 'Remove'], pick: i => {
          if (!i) return;
          if (PROFILES.length === 1) return toast('Keep One Profile in the Demo');
          const active = PROFILES[PROFILE];
          PROFILES.splice(PROFILES.indexOf(p), 1);
          PROFILE = Math.max(0, PROFILES.indexOf(active));
          profileChange();
        } });
    }],
  ];
  choose({ title: p.name, items: actions.map(([label]) => label), pick: i => withProfilePin(p, actions[i][1]) });
}
function withProfilePin(p, action) {
  if (!p.pin) return action();
  askProfilePin(`Enter ${p.name}'s PIN`, digits => {
    if (digits !== p.pin) return false;
    profilePicker(); action(); return true;
  });
}
function askProfilePin(title, check, message = 'Incorrect PIN. Try again.') {
  SET.pfEdit = { kind: 'pin', title, check, message, digits: [-1, -1, -1, -1], i: 0 };
  renderSettings();
}
function profileEditKey(k) {
  const E = SET.pfEdit;
  if (k === 'OKup') return;
  if (k === 'Back') return profilePicker();
  E.error = '';
  if (E.kind === 'pin') {
    const d = E.digits[E.i], number = /^\d$/.test(k);
    const submit = k === 'OK' || (number && E.i === 3);
    if (number) { E.digits[E.i] = +k; E.i = Math.min(3, E.i + 1); }
    else if (k === 'Up') E.digits[E.i] = (d + 1) % 10;
    else if (k === 'Down') E.digits[E.i] = d <= 0 ? 9 : d - 1;
    else if (k === 'Left') E.i = Math.max(0, E.i - 1);
    else if (k === 'Right' && d >= 0) E.i = Math.min(3, E.i + 1);
    if (submit && E.digits.every(d => d >= 0)) {
      if (E.check(E.digits.join(''))) return;
      E.digits.fill(-1); E.i = 0; E.error = E.message;
    }
    return renderSettings();
  }
  if (k === 'Up' || k === 'Down') E.r = Math.max(-1, Math.min(PF_KEYS.length, E.r + (k === 'Up' ? -1 : 1)));
  else if (k === 'Left' && PF_KEYS[E.r]) E.c--;
  else if (k === 'Right' && PF_KEYS[E.r]) E.c++;
  else if (k === 'Save' || (k === 'OK' && E.r === PF_KEYS.length)) {
    if (E.name.trim()) { E.p.name = E.name.trim(); return profileChange(); }
    E.error = 'Enter a name to save.';
  } else if (k === 'OK') {
    const key = PF_KEYS[E.r]?.[E.c];
    if (!key || key === '⌨') return $('#settings input').focus();
    if (key === '⇧') E.upper = !E.upper;
    else if (key === '⌫') E.name = [...E.name].slice(0, -1).join('');
    else { E.name += key === 'SPACE' ? ' ' : E.upper ? key.toUpperCase() : key; E.upper = false; }
  }
  if (!E.name) E.upper = true;
  if (PF_KEYS[E.r]) E.c = Math.max(0, Math.min(PF_KEYS[E.r].length - 1, E.c));
  renderSettings();
}
function profileTyping(e) {
  const E = SET?.pfEdit;
  if (!E || CH) return false;
  const key = e.key;
  if (E.kind === 'pin') {
    if (!/^\d$/.test(key)) return false;
    if (!e.repeat) profileEditKey(key);
  } else if (e.target.matches('input')) {
    if (e.isComposing || !['Enter', 'Escape', 'ArrowDown', 'ArrowUp'].includes(key)) return true;
    if (key === 'Enter') profileEditKey('Save');
    else if (key === 'Escape') profilePicker();
    else { E.r = -1; profileEditKey('Down'); }
  } else {
    if (e.altKey || e.ctrlKey || e.metaKey || (key.length !== 1 && key !== 'Delete') || key === ' ') return false;
    E.name = key === 'Delete' ? [...E.name].slice(0, -1).join('') : E.name + key;
    E.upper = !E.name; E.error = ''; renderSettings();
  }
  e.preventDefault(); return true;
}

/* ===== My Add-ons ===== */
function renderAddons(el) {
  const S = SET, rows = [...ADDONS, null];
  const a = ADDONS[S.ai];
  el.innerHTML = `<div class="a adpanel"><div class="adt">My Add-ons</div><div class="adg">The first add-on that has something answers first. <span>Changes apply to Stremio on all your devices.</span></div>
    <div class="adrows">${rows.map((x, i) => `<div class="adrow${i === S.ai ? ' focus' : ''}${x ? '' : ' add'}" data-go="ad:${i}"><span class="adn">${x ? i + 1 : '+'}</span><div class="adw"><b>${esc(x ? x.name : 'Add by URL')}</b><span>${esc(x ? x.role : 'Install from a Manifest Address')}</span></div>${x ? `<span class="adtag">${esc(x.host)}</span>` : ''}${x && i === S.ai ? '<span class="adk"><kbd>OK</kbd>Move</span>' : ''}</div>`).join('')}
    </div><div class="adf"><kbd>OK</kbd>Move or Remove</div></div>
    <div class="sclock ad">${clockNow()}</div>
    ${a ? `<div class="a adhelp"><div class="ahn">${esc(a.name.toUpperCase())}</div><div class="ahb">${esc(a.role)}. It answers ${ORDINAL[S.ai] || S.ai + 1}.</div></div>` : ''}`;
  const panel = el.querySelector('.adpanel'), list = panel.querySelector('.adrows');
  list.style.maxHeight = panel.querySelector('.adf').offsetTop - list.offsetTop - 16 + 'px';
  list.style.overflow = 'hidden';
  list.children[S.ai].scrollIntoView({block: 'nearest'});
  panelRail(panel, list, list.scrollHeight > list.clientHeight ? rows.length : 0, S.ai, false);

}
function addonsKey(k) {
  const S = SET, n = ADDONS.length + 1;
  if (k === 'Up') S.ai = Math.max(0, S.ai - 1);
  else if (k === 'Down') S.ai = Math.min(n - 1, S.ai + 1);
  else if (k === 'Back') { S.page = 'main'; }
  else if (k === 'OK') {
    if (S.ai === ADDONS.length) return toast('Adding by URL isn’t in this demo.');
    const i = S.ai, a = ADDONS[i], opts = [...(i > 0 ? ['Move Up'] : []), ...(i < ADDONS.length - 1 ? ['Move Down'] : []), ...(a.locked ? [] : ['Remove'])];
    if (!opts.length) return; // a built-in add-on with nowhere to move: nothing to open
    return choose({ title: a.name, items: opts, pick: j => {
      const o = opts[j];
      if (o === 'Move Up') { ADDONS.splice(i - 1, 0, ADDONS.splice(i, 1)[0]); S.ai = i - 1; }
      else if (o === 'Move Down') { ADDONS.splice(i + 1, 0, ADDONS.splice(i, 1)[0]); S.ai = i + 1; }
      else return choose({ title: `Remove ${a.name}?`, message: 'This changes Stremio on all your devices.', items: ['Cancel', 'Remove'], pick: c => { if (c === 1) { ADDONS.splice(i, 1); S.ai = Math.min(i, ADDONS.length); } renderSettings(); } });
      renderSettings();
    } });
  } else return;
  renderSettings();
}

function settingsClick(g, a, b) {
  const S = SET;
  if (S.page === 'profiles') {
    if (g === 'pf') { S.pi = +a; S.pfManage = false; press('OK'); }
    if (g === 'pfmanage') { S.pfManage = true; renderSettings(); press('OK'); }
    if (g === 'pfd') { S.pfEdit.i = +a; renderSettings(); }
    if (g === 'pfkey') { Object.assign(S.pfEdit, { r: +a, c: +b }); profileEditKey('OK'); }
    if (g === 'pfsave') profileEditKey('Save');
    return;
  }
  if (S.page === 'addons') { if (g === 'ad') { S.ai = +a; press('OK'); } return; }
  if (g === 'sg') { S.g = +a; S.zone = 'groups'; S.r = 0; return renderSettings(); }
  if (g === 'sr') { S.zone = 'rows'; S.r = +a; renderSettings(); return press('OK'); }
  if (g === 'ct') { S.zone = 'rows'; Object.assign(S.cust, { zone: 'tabs', i: +a, tab: +a, edit: false, picked: -1 }); return renderSettings(); }
  if (g === 'cr') { S.zone = 'rows'; Object.assign(S.cust, { zone: 'rows', i: +a }); renderSettings(); return press('OK'); }
  if (g === 'cc') { S.zone = 'rows'; Object.assign(S.cust, { zone: a, i: +b }); renderSettings(); return custClick(); }
}
