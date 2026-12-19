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
  confirmBeforeExit: C_('confirmBeforeExit', 'Confirm Before Exit', 'Ask before leaving a movie or episode.', onOff),
  release: C_('release', 'Release Type', 'Which kind of file is tried first for this profile. REMUX is the full Blu-ray.', [['', 'No Preference'], ['remux', 'Full Blu-ray (REMUX)'], ['encode', 'Smaller Encodes'], ['web', 'Web Releases']], true),
  addonText: C_('addonText', 'Source List', 'How each source reads. The add-on’s text shows what your add-on wrote, in a wider list, as in Stremio.', [[false, 'Clean'], [true, 'As the Add-on Writes It']]),
  hdrPref: C_('hdrPref', 'HDR and Dolby Vision', 'Which goes first when a title has both. Off picks plain releases.', [['', ON], ['dv', 'Dolby Vision First'], ['hdr10', 'HDR10 First'], ['off', OFF]]),
  highlightReduction: C_('highlightReduction', 'Highlight Reduction', 'Dims ChadFlix controls and subtitles during HDR and Dolby Vision playback.', onOff),
  matchFrameRate: C_('matchFrameRate', 'Match Frame Rate', 'The TV switches to the film’s rate so pans don’t judder.', onOff),
  decodeAudio: C_('decodeAudio', 'Audio Output', 'Auto sends supported formats to your audio device. PCM decodes the sound in ChadFlix.', [[false, 'Auto'], [true, 'PCM']]),
  showFps: C_('showFps', 'Show FPS', 'A frames-per-second counter in the top-left corner of the home pages.', [[false, OFF], [true, ON]]),
  displayHeight: C_('displayHeight', 'My TV’s Resolution', 'Choose the TV resolution ChadFlix uses to pick a source. Use 4K if your box reports 1080p but outputs 4K.', [[0, 'Auto'], [1080, '1080p'], [2160, '4K']]),
  uiScale: C_('uiScale', 'Text and Poster Size', 'Makes text, posters and buttons bigger on every screen, for a TV far from your seat.', [[100, 'Normal'], [115, 'Large']]),
  clearDialogue: C_('clearDialogue', 'Clear Dialogue', 'Lifts voices above music and loud effects when using TV speakers.', [[false, OFF], [true, ON]]),
  wash: C_('wash', 'Blurred Background', 'A soft, dimmed blur of the focused title behind the home rows. Off: plain black.', [[true, ON], [false, OFF]]),
  trailerPreviews: C_('trailerPreviews', 'Trailer Previews', 'Play a trailer with sound when you pause on a title.', [[false, OFF], [true, ON]]),
  trailerQuality: C_('trailerQuality', 'Trailer Quality', 'For the Trailer button on title pages. Previews are not affected.', [[1080, '1080p'], [1440, '1440p'], [2160, '4K'], [0, 'Auto']]),
  previewQuality: C_('previewQuality', 'Preview Quality', 'For previews on Home, Explore and list pages. Higher quality uses more power.', [[720, '720p'], [1080, '1080p'], [1440, '1440p'], [0, 'Auto']]),
  dub: C_('dub', 'Dubbed Releases', 'Original first puts dubbed releases last. My language first uses ChadFlix’s player to check the audio before automatic playback. You can still choose any source.', [['', 'No Preference'], ['original', 'Original First'], ['mine', 'My Language First']], true),
  subPref: C_('subPref', 'Subtitles by Default', 'Subtitles in your subtitle language start with the video when available.', [['on', 'Always On'], ['foreign', 'Foreign Audio Only'], ['off', OFF]], true),
  subSize: C_('subSize', 'Subtitle Size', 'How big subtitles are on screen.', [[100, 'Medium'], [130, 'Large'], [160, 'Extra Large'], [80, 'Small']]),
  subColor: C_('subColor', 'Subtitle Color', 'The color of subtitle text.', [['white', 'White'], ['gray', 'Gray'], ['yellow', 'Yellow'], ['cyan', 'Cyan'], ['cream', 'Cream']]),
  subBackground: C_('subBackground', 'Subtitle Background', 'A dark box behind subtitles keeps them readable in bright scenes.', onOff),
  subPosition: C_('subPosition', 'Subtitle Position', 'Where subtitles sit. Black Bar puts them in the bar under a wide film.', [['low', 'Low'], ['standard', 'Standard'], ['high', 'High'], ['highest', 'Highest'], ['bar', 'Black Bar']]),
  startTab: C_('startTab', 'Default Tab', 'Which tab opens when starting the app.', [['movies', 'Movies'], ['home', 'Home'], ['shows', 'Shows'], ['library', 'My Lists']], true),
  featuredHome: C_('featuredHome', 'Featured on Home', 'Show top recommendations and trending rows below Continue Watching.', [[false, OFF], [true, ON]], true),
  ratings: C_('ratings', 'Ratings', 'Choose the ratings on title pages and Home. Letterboxd is for films only and needs an MDBList key. Shows always use IMDb.', [['imdb', 'IMDb'], ['letterboxd', 'Letterboxd'], ['both', 'Both']]),
  episodeAlerts: C_('episodeAlerts', 'New Episode Alerts', 'Check for new episodes in My Lists for shows watched in the last 90 days. Followed shows still alert when this is off. Muted shows never alert.', onOff, true),
  episodeBadges: C_('episodeBadges', 'New Episode Badges', 'Choose the number on series posters. Newly aired counts episodes that came out after you last watched. Current season counts the episodes left in the season you watch.', [['aired', 'Newly Aired'], ['season', 'Current Season'], ['off', OFF]]),
  foreignVotes: C_('foreignVotes', 'Hide Lesser-Known Foreign Titles', 'Hides movies and shows originally in a language other than English if they have fewer TMDB votes than you choose. The Anime row, language filters, searches by name and your lists are unaffected.', [[0, OFF], [100, 'Under 100 Votes'], [300, 'Under 300 Votes'], [1000, 'Under 1,000 Votes']], true),
  hideWatched: C_('hideWatched', 'Hide Watched Movies', 'Leaves out movies you’ve finished from Home, Discover and Search’s catalogue. Watched means finished in ChadFlix or logged in your Letterboxd diary. Your lists, Search results and Letterboxd still show them, marked Watched.', [[true, ON], [false, OFF]], true),
  blurThumbnails: C_('blurThumbnails', 'Blur Episode Thumbnails', 'Blur pictures and hide stories of episodes you haven’t started, to avoid spoilers.', [[false, OFF], [true, ON]], true),
};
const SV = {};
const profileSettings = () => PROFILES[PROFILE].settings ??= {};
function settingValue(k) {
  const c = SETTINGS[k], values = c?.perProfile ? profileSettings() : SV;
  return values[k] ?? (k === 'previewQuality' ? 1080 : k === 'foreignVotes' ? 300 : c?.values[0][0]) ?? '';
}
function setSetting(k, v) {
  if (SETTINGS[k]?.perProfile) { profileSettings()[k] = v; saveProfiles(); }
  else SV[k] = v;
  if (k === 'subSize' && v > 100 && SV.subPosition === 'bar') SV.subPosition = 'low';
  if (k === 'wash') document.body.classList.toggle('nowash', v === false);
  if (k === 'uiScale') document.body.classList.toggle('large-ui', v === 115);
  if (k === 'showFps') syncFps();
  if (k === 'episodeAlerts') homeOn = null;
}
const PRESETS = [['Any Release', { release: '', hdrPref: '', maxHeight: 0, maxSizeGb: 0 }], ['Best Picture', { release: 'remux', hdrPref: 'dv', maxHeight: 0, maxSizeGb: 0 }],
  ['Balanced', { release: 'encode', hdrPref: '', maxHeight: 0, maxSizeGb: 20 }], ['Fast Start', { release: 'web', hdrPref: '', maxHeight: 1080, maxSizeGb: 10 }]];
const presetIndex = () => PRESETS.findIndex(([, m]) => Object.entries(m).every(([k, v]) => settingValue(k) === v));
const COMMON_LANGUAGES = 'en es fr de pt pt-BR it hi ar ja ko zh ru'.split(' ');
// Keep the full TV language list even where Chromium ships reduced locale data.
const LANGUAGE_NAMES = Object.fromEntries((
  'aa:Afar|ab:Abkhazian|ae:Avestan|af:Afrikaans|ak:Akan|am:Amharic|an:Aragonese|ar:Arabic|' +
  'as:Assamese|av:Avaric|ay:Aymara|az:Azerbaijani|ba:Bashkir|be:Belarusian|bg:Bulgarian|bh:Bihari|' +
  'bi:Bislama|bm:Bambara|bn:Bangla|bo:Tibetan|br:Breton|bs:Bosnian|ca:Catalan|ce:Chechen|' +
  'ch:Chamorro|co:Corsican|cr:Cree|cs:Czech|cu:Church Slavic|cv:Chuvash|cy:Welsh|da:Danish|' +
  'de:German|dv:Divehi|dz:Dzongkha|ee:Ewe|el:Greek|en:English|eo:Esperanto|es:Spanish|' +
  'et:Estonian|eu:Basque|fa:Persian|ff:Fula|fi:Finnish|fj:Fijian|fo:Faroese|fr:French|' +
  'fy:Western Frisian|ga:Irish|gd:Scottish Gaelic|gl:Galician|gn:Guarani|gu:Gujarati|gv:Manx|ha:Hausa|' +
  'he:Hebrew|hi:Hindi|ho:Hiri Motu|hr:Croatian|ht:Haitian Creole|hu:Hungarian|hy:Armenian|hz:Herero|' +
  'ia:Interlingua|id:Indonesian|ie:Interlingue|ig:Igbo|ii:Sichuan Yi|ik:Inupiaq|io:Ido|is:Icelandic|' +
  'it:Italian|iu:Inuktitut|ja:Japanese|jv:Javanese|ka:Georgian|kg:Kongo|ki:Kikuyu|kj:Kuanyama|' +
  'kk:Kazakh|kl:Kalaallisut|km:Khmer|kn:Kannada|ko:Korean|kr:Kanuri|ks:Kashmiri|ku:Kurdish|' +
  'kv:Komi|kw:Cornish|ky:Kyrgyz|la:Latin|lb:Luxembourgish|lg:Ganda|li:Limburgish|ln:Lingala|' +
  'lo:Lao|lt:Lithuanian|lu:Luba-Katanga|lv:Latvian|mg:Malagasy|mh:Marshallese|mi:Māori|mk:Macedonian|' +
  'ml:Malayalam|mn:Mongolian|mr:Marathi|ms:Malay|mt:Maltese|my:Burmese|na:Nauru|nb:Norwegian Bokmål|' +
  'nd:North Ndebele|ne:Nepali|ng:Ndonga|nl:Dutch|nn:Norwegian Nynorsk|no:Norwegian|nr:South Ndebele|nv:Navajo|' +
  'ny:Nyanja|oc:Occitan|oj:Ojibwa|om:Oromo|or:Odia|os:Ossetic|pa:Punjabi|pi:Pali|' +
  'pl:Polish|ps:Pashto|pt:Portuguese|qu:Quechua|rm:Romansh|rn:Rundi|ro:Romanian|ru:Russian|' +
  'rw:Kinyarwanda|sa:Sanskrit|sc:Sardinian|sd:Sindhi|se:Northern Sami|sg:Sango|si:Sinhala|sk:Slovak|' +
  'sl:Slovenian|sm:Samoan|sn:Shona|so:Somali|sq:Albanian|sr:Serbian|ss:Swati|st:Southern Sotho|' +
  'su:Sundanese|sv:Swedish|sw:Swahili|ta:Tamil|te:Telugu|tg:Tajik|th:Thai|ti:Tigrinya|' +
  'tk:Turkmen|tl:Tagalog|tn:Tswana|to:Tongan|tr:Turkish|ts:Tsonga|tt:Tatar|tw:Twi|' +
  'ty:Tahitian|ug:Uyghur|uk:Ukrainian|ur:Urdu|uz:Uzbek|ve:Venda|vi:Vietnamese|vo:Volapük|' +
  'wa:Walloon|wo:Wolof|xh:Xhosa|yi:Yiddish|yo:Yoruba|za:Zhuang|zh:Chinese|zu:Zulu|pt-BR:Portuguese (Brazil)')
  .split('|').map(entry => entry.split(':')));
const languageName = code => LANGUAGE_NAMES[code];
const LANGUAGE_CODES = [...COMMON_LANGUAGES, ...Object.keys(LANGUAGE_NAMES).filter(code => !COMMON_LANGUAGES.includes(code)).sort((a, b) => languageName(a).localeCompare(languageName(b), 'en'))];
const languageValue = row => profileSettings()[row.key] ?? (row.key === 'audioFallback' ? 'en' : '');
const APP_LANGUAGES = ['TV Language (English)', 'English', 'Español', 'Português (Brasil)', 'Français', 'Deutsch', 'Italiano', 'हिन्दी', 'العربية'];
let ADDONS = [ // placeholders: no real add-ons, URLs or tokens
  { name: 'Example Add-on', role: 'Streams', host: 'Built-in', locked: true }, { name: 'Example Catalog Add-on', role: 'Catalogs · Titles and Details', host: 'ElfHosted' },
  { name: 'Example Subtitles Add-on', role: 'Subtitles', host: 'ElfHosted' }, { name: 'Example Lists Add-on', role: 'Catalogs', host: 'Built-in', locked: true }];
const ORDINAL = ['first', 'second', 'third', 'fourth', 'fifth', 'sixth'];
const LETTERBOXD_ROWS = ['Friends Activity', ...Object.values(LISTS).flat().map(l => l.name)]; // as the tab orders them
const DEFAULT_CUSTOM = { // Customize Home: each page's On rows in their order, then the rest A to Z
  movies: { on: ['Coming This Week', 'All Genres', 'Action', 'Comedy', 'Drama', 'Thriller', 'Horror', 'Science Fiction', 'Animation', 'Crime', 'Romance', 'Documentary', 'A24'] },
  shows: { on: ['All Genres', 'Drama', 'Comedy', 'Crime', 'Action & Adventure', 'Sci-Fi & Fantasy', 'Animation', 'Mystery', 'Documentary', 'Reality'] },
  services: { on: NETWORKS.map(n => n[0]) },
  letterboxd: { on: LETTERBOXD_ROWS.slice() },
};
DEFAULT_CUSTOM.movies.off = [...G_MOVIE, 'Anime'].sort().filter(g => !DEFAULT_CUSTOM.movies.on.includes(g));
DEFAULT_CUSTOM.shows.off = [...G_SHOW, 'Anime'].sort().filter(g => !DEFAULT_CUSTOM.shows.on.includes(g));
DEFAULT_CUSTOM.services.off = []; DEFAULT_CUSTOM.letterboxd.off = [];
let CUSTOM;
const homeGenres = tab => CUSTOM[tab].on;
const lbxRowOn = name => CUSTOM.letterboxd.on.includes(name);
const DEFAULT_TABS = [['Movies', true, 'movies'], ['Shows', true, 'shows'], ['Calendar', true, 'calendar'], ['Services', true, 'services'], ['My Lists', true, 'mylists'], ['Letterboxd', true, 'letterboxd'], ['Discover', false, 'discover']];
const TABS = [];
function saveTabs() {
  profileSettings().tabs = TABS.map(tab => tab.slice());
  saveProfiles();
}
function loadTabs(legacy = false) {
  const prefs = profileSettings();
  CUSTOM = prefs.custom ??= structuredClone(DEFAULT_CUSTOM);
  if (![...CUSTOM.movies.on, ...CUSTOM.movies.off].includes('Coming This Week')) CUSTOM.movies.on.unshift('Coming This Week');
  let saved = prefs.tabs;
  if (legacy && !saved) {
    try {
      const old = JSON.parse(localStorage.getItem('chadflix-tabs'));
      saved = old?.tabs;
      if (prefs.startTab == null && SETTINGS.startTab.values.some(([id]) => id === old?.start)) prefs.startTab = old.start;
    } catch {}
  }
  const order = Array.isArray(saved) ? saved.flatMap(tab => {
    const def = DEFAULT_TABS.find(([, , id]) => id === tab?.[2]);
    return def && typeof tab[1] === 'boolean' ? [[def[0], tab[1], def[2]]] : [];
  }) : [];
  if (order.length && !order.some(t => t[2] === 'calendar')) order.splice(order.findIndex(t => t[2] === 'shows') + 1, 0, ['Calendar', true, 'calendar']);
  TABS.splice(0, TABS.length, ...order, ...DEFAULT_TABS.filter(([, , id]) => !order.some(tab => tab[2] === id)).map(tab => tab.slice()));
  prefs.tabs = TABS.map(tab => tab.slice());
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

const GROUPS = [['Quick Settings', 'settings', 'Your selected settings. Hold OK on an item to remove it.'], ['Sources', 'play', 'Choose how ChadFlix finds and starts a source.'], ['Picture & Sound', 'tv', 'Choose the picture and sound this TV can play.'],
  ['Subtitles', 'subtitles', 'Set how subtitles start and appear.'], ['Language', 'language', 'Choose the languages for menus, audio and dubbing.'],
  ['Customize Home', 'home', 'How Home looks for this profile.'], ['Profile & Add-ons', 'person', 'Who’s watching, and the add-ons connected to this profile.'],
  ['Advanced', 'settings', 'Settings most people never need to change.'], ['About', 'info', 'About ChadFlix.']];
const lang = (key, label, hint, empty = 'TV Language') => ({ kind: 'lang', key, label, hint, empty, perProfile: true });
const act = (label, value, hint, open, o = {}) => Object.assign({ kind: 'action', label, value, hint, open }, o);
const VERSION = '1.4-chadflix.28', DEMO_UPDATE = '1.4-chadflix.29';
let updateReady = new URLSearchParams(location.hash.slice(1)).has('update');
const updateDot = () => updateReady ? '<i class="update-dot"></i>' : '';
function groupRows(g) {
  const S = SETTINGS;
  switch (g) {
    case 0: return [QUICK_REORDER, ...quickIds().map(quickRow)];
    case 1: return [S.alwaysList, { kind: 'preset', label: 'Source Choice', hint: 'Best picture: full Blu-ray and Dolby Vision first. Balanced: smaller files. Fast start: web releases. Any release: the sharpest copy, whatever the release.' },
      S.confirmBeforeExit, S.maxSizeGb, S.maxHeight, S.displayHeight];
    case 2: return [S.trailerPreviews, S.highlightReduction, S.uiScale, S.wash, S.clearDialogue];
    case 3: return [S.subPref, lang('subLang', 'Subtitle Language', 'Which subtitles start with the video, and which come first in the list while watching.'), S.subSize, S.subBackground, S.subPosition, S.subColor];
    case 4: return [lang('audioLang', 'Audio Language', 'The dub to start with when a file has several. Changeable while watching.'), S.dub,
      lang('audioFallback', 'Fallback Audio Language', 'With My language first, ChadFlix tries your chosen language, this fallback, then English. Select Off to use only your chosen language.', OFF),
      act('App Language', () => APP_LANGUAGES[SV.appLang || 0], 'Menus, buttons and settings show in this language. Titles and descriptions come from your add-ons.',
        () => choose({ title: 'App Language', items: APP_LANGUAGES, checked: SV.appLang || 0, pick: i => { SV.appLang = i; if (i > 1) toast('The demo stays in English.'); renderSettings(); } }), { right: true })];
    case 6: return [act('Join Room', () => '', `Joining as ${profileName()}.`, openJoin, { right: true }),
      act('Switch Profile', () => '', 'Choose who is watching.', () => openProfiles(true)),
      act('My Add-ons', () => `${ADDONS.length} Installed`, 'Add by URL, reorder or remove this profile’s add-ons.', openAddons),
      act('Reload Add-ons from Stremio', () => SV.reload || '', 'Fetch this profile’s add-ons after installing some elsewhere.', () => { SV.reload = 'Reloading…'; renderSettings(); setTimeout(() => { SV.reload = `${ADDONS.length} Installed`; if (SET) renderSettings(); }, 900); }),
      act('Share My Streaming Sources', () => profileSettings().share ? ON : OFF, 'Other profiles on this TV can find sources with this profile’s stream add-ons. Your add-on’s provider may see what they play.', () => { profileSettings().share = !profileSettings().share; saveProfiles(); renderSettings(); }),
      act('Shared by Sam', () => 'Example Add-on', 'Sam shares these stream add-ons with every profile on this TV. Your history stays yours.', () => {})];
    case 7: return [S.hdrPref, S.decodeAudio, S.matchFrameRate, S.videoPlayer, S.release, S.addonText, S.trailerQuality, S.previewQuality,
      act('MDBList Key', () => SV.mdb ? 'Set' : 'Not Set', 'Your free API key from mdblist.com/preferences. ChadFlix uses it only to get Letterboxd ratings.', openMdbKey),
      S.showFps,
      act('Clear Local Storage', () => '', 'Removes profiles, settings and saved data from this TV. Stremio accounts stay as they are.', () => choose({ title: 'Clear Local Storage?', message: 'This removes saved profiles, settings and cached data from this TV. It does not cancel your Stremio account.',
        items: ['Cancel', 'Clear'], pick: i => { if (i === 1) confirmDemoClear(); } }))];
    case 8: return [{ kind: 'brand' },
      act('Updates', () => updateReady ? `Install ${DEMO_UPDATE}` : 'Up to Date', 'New versions come from ChadFlix’s releases on GitHub.', () => { if (updateReady) installDemoUpdate(); }),
      act('What’s New', () => `Version ${VERSION}`, 'The changes in the version on this TV.', openWhatsNew),
      act('ChadFlix', () => `Version ${VERSION}`, 'ChadFlix is a TV interface for your Stremio account.', () => choose({ title: 'ChadFlix', message: 'A TV interface for your Stremio account.\n\nThis product uses the TMDB API but is not endorsed or certified by TMDB.', items: ['OK'], pick: () => {} })),
      act('Based on Alder by aradhyas8', () => '', 'ChadFlix is a fork of Alder by aradhyas8 (github.com/aradhyas8/Alder), licensed under GPL-3.0.', () => {})];
  }
  return [];
}
/* Quick Settings (QuickSettings, SettingsActivity.quickMenu): this profile's held settings, first in Settings and hidden while empty */
const QUICK_REORDER = C_('quickReorder', 'Reorder', 'Press OK to pick up or drop an item. Use Up or Down to move it.', [[false, OFF], [true, ON]]);
const NO_QUICK = ['Switch Profile', 'My Add-ons', 'Shared by Sam', 'Reload Add-ons from Stremio', 'Clear Local Storage']; // actions, not settings
const quickId = row => row.key || row.label;
const quickRows = () => [1, 2, 3, 4, 6, 7].flatMap(groupRows).concat(generalRows(), tabsShortcut).filter(r => !NO_QUICK.includes(r.label));
const quickRow = id => quickRows().find(r => quickId(r) === id);
const quickIds = () => { // Join Room is pinned first until it's removed, then stays where it's put (QuickSettings.OPTIONAL)
  const p = profileSettings(), ids = p.quick ||= [];
  if (!p.joinPinned) { p.joinPinned = true; if (!ids.includes('Join Room')) ids.unshift('Join Room'); }
  return ids.filter(quickRow);
};
function endQuickReorder() { SV.quickReorder = false; if (SET) SET.picked = null; }
function quickMenu(row) {
  const ids = quickIds(), id = quickId(row), at = ids.indexOf(id);
  choose({ title: row.label, items: [at < 0 ? 'Add to Quick Settings' : 'Remove from Quick Settings'], fit: true, pick: () => {
    if (SET.g === 0) return removeQuick(id);
    if (at < 0) ids.push(id); else ids.splice(at, 1);
    profileSettings().quick = ids; saveProfiles(); renderSettings();
  } });
}
function removeQuick(id) { // the row that fills the gap takes focus; the last one gone, Streams does
  const ids = quickIds(), at = ids.indexOf(id);
  ids.splice(at, 1);
  profileSettings().quick = ids; saveProfiles(); SET.picked = null;
  if (ids.length) SET.r = Math.min(at, ids.length - 1) + 1;
  else Object.assign(SET, { g: 1, zone: 'groups', r: 0 });
  renderSettings();
}
function offerUpdate() {
  if (!updateReady) return;
  try { localStorage.setItem('chadflix-demo-offered', DEMO_UPDATE); } catch {}
  choose({ title: `ChadFlix ${DEMO_UPDATE} Is Ready`, message: 'Install it now? It takes a minute, and your profiles and settings stay.',
    items: ['Later', 'Install'], pick: i => { if (i === 1) installDemoUpdate(); } });
}
function installDemoUpdate() {
  updateReady = false;
  try { localStorage.setItem('chadflix-demo-installed', DEMO_UPDATE); } catch {}
  buildHome();
  if (X?.mode === 'search') renderExplore(true);
  if (SET) renderSettings();
  toast(`Downloading ChadFlix ${DEMO_UPDATE}… ChadFlix closes to update. Open it again after.`);
}
function openMdbKey() {
  choose({ title: 'MDBList Key', message: 'Scan with a phone on the same Wi-Fi as this TV, then paste the key there.',
    phone: { image: 'mdblist-qr.png', url: 'https://mdblist.com/preferences/' }, w: 840,
    items: ['Cancel', 'Type It Instead'], focus: 1, pick: i => {
      if (i === 1) chooseText('MDBList Key', '', value => { SV.mdb = !!value.trim(); renderSettings(); }, true);
    } });
}
function confirmDemoClear() {
  const pin = PROFILES.some(p => p.pin);
  const done = () => toast('Local storage stays in this demo.');
  if (!pin) return done();
  const back = () => { SET.pfEdit = null; renderSettings(); animateSettings(true); };
  askProfilePin('Clear Local Storage?', digits => {
    if (!PROFILES.some(p => p.pin === digits)) return false;
    back(); done(); return true;
  }, undefined, back);
  animateSettings();
}

// Only the 1.4-chadflix.28 entries from CHANGELOG.md are listed.
const RELEASE_NOTES = [
  ["New", "Watch Party", "Watch a movie in sync with friends on their own TVs. Start a room with <b>Watch Party</b> on a movie's page, after <b>Trailer</b>. <b>Join with a Code.</b> Friends enter the <b>Room Code</b> in <b>Join Room</b>, first in <b>Quick Settings</b>. Everyone presses <b>Ready</b>, then the host presses <b>Start for Everyone</b>. <b>The Host Moves the Movie.</b> Anyone can pause or play. Only the host can skip or move through the movie. <b>Chat and Reactions.</b> Press <b>React</b> to send a reaction. For <b>Chat</b>, press <b>Pair Phone</b> and scan its code with your phone. Faces in the corner show who's watching.", null, "Settings → Profile & Add-ons → Join Room"],
  ["", "Good to Know", "Up to six people can share a room. Everyone needs this version of ChadFlix or newer. People in a room see your profile name and the movie you're watching."],
  ["Easier to use", "Player Buttons Sit Lower", "In the player, the timeline and buttons now sit closer to the bottom of the screen, for every movie and show."],
  ["", "New Profile Colors", "Profiles now come in orange, green, blue, violet and rose, with white initials."],
  ["", "Gold Ends At", "<b>Ends at</b> on a title's page is now gold."],
];
let releaseFocus = -1, releaseNote = 0, releaseThenUpdate = false, releaseDue = false; // releaseDue: What's New is about to open (the Hold OK tip waits)
function openWhatsNew() {
  releaseFocus = releaseNote = 0;
  $('#release').classList.remove('hidden');
  renderWhatsNew();
}
function renderWhatsNew() {
  const el = $('#release'), offset = el.querySelector('.release-list')?.scrollTop || 0;
  const [, title, summary, picture, path] = RELEASE_NOTES[releaseNote];
  el.innerHTML = `<header><img src="wordmark.png" alt="ChadFlix"><strong>What’s New</strong><span>Version ${VERSION}</span></header>
    <div class="release-page"><section class="release-detail${picture ? ' pictured' : ''}"><h1>${title}</h1><p>${summary}</p>${picture ? `<img class="release-picture" src="${picture}" alt="">` : ''}${path ? `<div class="release-path">${path}</div>` : ''}</section>
    <aside><div class="release-listbox"><div class="release-list">${RELEASE_NOTES.map(([group, name], i) => `${group ? `<h2>${group}</h2>` : ''}<div class="release-item${RELEASE_NOTES[i][3] ? ' highlight' : ''}${i === releaseNote ? ' selected' : ''}" data-go="release:${i}">${name}</div>`).join('')}</div>${scrollPill}</div>
    <footer><button class="settings-pill${releaseFocus === RELEASE_NOTES.length ? ' focus' : ''}" data-go="release:${RELEASE_NOTES.length}">Got It</button></footer></aside></div>`;
  const list = el.querySelector('.release-list'), row = list.querySelector('.selected'), pill = list.nextElementSibling;
  list.scrollTop = scrollRow(offset, row.offsetTop, row.offsetHeight, list.clientHeight, list.scrollHeight);
  list.onscroll = () => updateScrollPill(pill, list.clientHeight, list.scrollHeight, list.scrollTop);
  list.onscroll();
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
  releaseFocus = -1; releaseDue = false;
  const el = $('#release');
  el.classList.add('hidden'); el.innerHTML = '';
  if (releaseThenUpdate) { releaseThenUpdate = false; offerUpdate(); }
  else armTip();
}
function showReleaseOnStart() {
  // The scripted screenshot entry points go straight to their requested screens.
  if (location.hash.includes('keys=')) return;
  let releasePending = false, offerPending = updateReady;
  try {
    const seen = localStorage.getItem('chadflix-seen-release');
    releasePending = !!seen && seen !== VERSION;
    if (!seen) localStorage.setItem('chadflix-seen-release', VERSION);
    if (localStorage.getItem('chadflix-demo-installed') === DEMO_UPDATE) {
      updateReady = offerPending = false;
      buildHome();
    } else if (localStorage.getItem('chadflix-demo-offered') === DEMO_UPDATE) {
      offerPending = false;
    }
  } catch {}
  if (offerPending && !releasePending) offerUpdate();
  releaseDue = releasePending;
  if (releasePending) setTimeout(() => {
    if (!Trailer.home()) return;
    try { localStorage.setItem('chadflix-seen-release', VERSION); } catch {}
    releaseThenUpdate = offerPending;
    openWhatsNew();
  }, 1500);
}
function generalRows() {
  const S = SETTINGS;
  return [S.startTab, S.hideWatched, S.blurThumbnails, S.episodeAlerts, S.episodeBadges, S.featuredHome, S.ratings, S.foreignVotes,
    ...(HIDDEN_ROWS.size ? [act('Hidden Rows', () => String(HIDDEN_ROWS.size), 'Put back a catalog row you hid.', () => {
      const rows = [...HIDDEN_ROWS].sort();
      choose({ title: 'Hidden Rows', message: 'Select a row to put it back.', items: rows, pick: i => {
        HIDDEN_ROWS.delete(rows[i]);
        if (!HIDDEN_ROWS.size) Object.assign(SET.cust, { zone: 'tabs', i: 0 });
        renderSettings();
      } });
    })] : []),
    act('Hidden from Continue Watching', () => String(HIDDEN_CW.size), 'Put back a title you removed from Continue Watching.', () => {
      const titles = [...HIDDEN_CW];
      if (!titles.length) return choose({ title: 'Nothing Is Hidden', message: 'Titles you remove from Continue Watching show here.', items: ['OK'], pick: () => {} });
      choose({ title: 'Hidden from Continue Watching', message: 'Select a title to put it back.', items: titles.map(f => f.t), pick: i => { HIDDEN_CW.delete(titles[i]); renderSettings(); } });
    })];
}
const tabsShortcut = act('Tabs', () => 'Customize Home', 'Choose which tabs the top bar shows, and in what order.', () => {
  SET.g = 5; SET.zone = 'rows';
  Object.assign(SET.cust,{tab:1,zone:'tabs',i:1,edit:false});
  renderSettings();
}, {perProfile:true});
function tabEditor(C,pills,inC) {
  const shown = TABS.filter(t => t[1]), hidden = TABS.filter(t => !t[1]);
  const at = C.active = clamp(C.active || 0,0,shown.length-1), name = shown[at][0];
  const button = (zone,i,label) => `<button data-go="te:${zone}:${i}" class="${inC && C.zone === zone && C.i === i ? 'focus' : ''}">${label}</button>`;
  const hint = C.edit ? `Use Left or Right to move ${name}, then press OK to place it.` :
    ({bar:`Press OK to pick up and move ${name}${shown.length > 1 ? ', or Down to hide it' : ''}.`,
      hide:`Remove ${name} from the top bar for this profile.`, hidden:`Press OK to add ${hidden[C.i]?.[0]} back to the top bar.`,
      reset:'Restore ChadFlix’s default tabs and order for this profile.'})[C.zone] || tabsShortcut.hint;
  return {hint,html:pills+`<div class="editor${C.edit?' moving':''}">
    <div>Top Bar <small>${shown.length} of ${TABS.length} Shown　 •　 THIS PROFILE</small></div>
    <section>${ico('search',30)}${shown.map(([label,,id],i)=>button('bar',i,tabLabel({id,label}))).join('')}${ico('settings',30)}</section>
    <footer>${C.edit?'Moving ':''}${name}　 ·　 Position ${at+1} of ${shown.length}${shown.length>1?button('hide',0,'Hide'):''}</footer>
    Hidden Tabs<nav>${hidden.map(([label],i)=>button('hidden',i,'＋ '+label)).join('') || 'All tabs are shown.'}</nav>
    ${button('reset',0,'Reset to Default<span>'+(JSON.stringify(TABS)===JSON.stringify(DEFAULT_TABS)?'Default':'Custom')+'　›</span>')}</div>`};
}
function tabKey(C,k) {
  const shown = TABS.filter(t => t[1]), hidden = TABS.filter(t => !t[1]);
  const move = (zone,i=0) => Object.assign(C,{zone,i});
  const delta = k === 'Left' ? -1 : k === 'Right' ? 1 : 0;
  if (C.edit && (k === 'Back' || k === 'OK')) C.edit = false;
  else if (C.zone === 'bar' && delta) {
    const to = clamp(C.i+delta,0,shown.length-1);
    if (C.edit) {
      const a = TABS.indexOf(shown[C.i]), b = TABS.indexOf(shown[to]);
      [TABS[a],TABS[b]] = [TABS[b],TABS[a]]; saveTabs();
    }
    C.i = C.active = to;
  } else if (C.edit) return;
  else if (k === 'Back') move('tabs',1);
  else if (k === 'OK') {
    if (C.zone === 'bar') C.edit = true;
    else if (C.zone === 'reset') return choose({title:'Reset Tabs',message:'Restore the default tabs and order for this profile?',items:['Cancel','Reset'],pick:i=>{
      if (i) { TABS.splice(0,TABS.length,...structuredClone(DEFAULT_TABS)); C.active=0; saveTabs(); renderSettings(); }
    }});
    else {
      if (C.zone === 'hide') {
        if (shown.length <= 1) return;
        shown[C.active][1] = false; C.active = Math.min(C.active,shown.length-2);
      } else {
        hidden[C.i][1] = true; C.active = TABS.filter(t=>t[1]).indexOf(hidden[C.i]);
      }
      move('bar',C.active); saveTabs();
    }
  } else if (delta && C.zone === 'hidden') C.i = clamp(C.i+delta,0,hidden.length-1);
  else if (k === 'Up' || k === 'Down') {
    const zones = ['tabs','bar',...(shown.length>1?['hide']:[]),...(hidden.length?['hidden']:[]),'reset'];
    const next = zones[zones.indexOf(C.zone)+(k==='Up'?-1:1)];
    if (next) move(next,next==='bar'?C.active:next==='tabs'?1:0);
  }
  renderSettings();
}

/* ===== State, open and close ===== */
let SET = null;
function openSettings() {
  endQuickReorder();
  SET = { page: 'main', g: quickIds().length ? 0 : 1, zone: 'groups', r: 0, off: 0, from: X ? 'search' : 'home', scale: uiFactor(), cust: { tab: 0, zone: 'tabs', i: 0, edit: false, picked: -1, okDown: false, held: false } };
  $('#settings').classList.remove('hidden'); renderSettings(); animateSettings();
}
function animateSettings(back = false) {
  const el = $('#settings');
  el.getAnimations().forEach(animation => animation.cancel());
  if (animationsOn()) el.animate([{ opacity: 0, transform: `scale(${back ? 1.03 : .97})` }, { opacity: 1, transform: 'none' }],
    { duration: 300, easing: 'cubic-bezier(.33, 1, .68, 1)' });
  if (animationsOn() && !back) (X ? $('#explore') : $('#home')).animate([{ opacity: 1 }, { opacity: 0 }],
    { duration: 180, easing: 'cubic-bezier(.32, 0, .67, 0)' });
}
function closeSettings() {
  clearTimeout(profileClockTimer);
  const nav = BAR.join(), sizeChanged = SET.scale != null && SET.scale !== uiFactor();
  SET = null;
  const el = $('#settings');
  const hide = () => { if (!SET) { el.classList.remove('closing'); el.classList.add('hidden'); el.innerHTML = ''; } };
  if (animationsOn() && !(X && el.querySelector('.pfart.picker'))) {
    el.classList.add('closing');
    el.animate([{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'scale(.97)' }],
      { duration: 180, easing: 'cubic-bezier(.32, 0, .67, 0)' }).onfinish = hide;
    $(X ? '#explore' : '#home').animate([{ opacity: 0, transform: 'scale(1.03)' }, { opacity: 1, transform: 'none' }],
      { duration: 300, easing: 'cubic-bezier(.33, 1, .68, 1)' });
  } else hide();
  if (sizeChanged) homeOn = null;
  if (!X) return buildHome();
  syncTop();
  X.refreshHome = true; // measure Home tabs when visible, including the activity count
  if (X.ask) return drawAI();
  renderExplore(sizeChanged || (X.mode === 'search' && (!X.entry || nav !== BAR.join())));
}
/* Switch Profile: Who's here tonight? (also the avatar on Home and Search) */
function openProfiles(fromSettings) {
  if (!SET) { SET = { page: 'profiles', g: 6, zone: 'groups', r: 0, off: 0, pi: PROFILE, cust: { tab: 0, zone: 'tabs', i: 0 } }; $('#settings').classList.remove('hidden'); }
  else SET.page = 'profiles';
  SET.profileFromSettings = fromSettings;
  profilePicker(); if (!X || fromSettings) animateSettings();
}
function openAddons() { SET.page = 'addons'; SET.ai = 0; renderSettings(); animateSettings(); }

/* ===== Drawing ===== */
const rowsFor = () => SET.g === 5 ? null : groupRows(SET.g);
const isSwitch = row => row.values?.length === 2 && row.values.every(x => x[1] === ON || x[1] === OFF);
function valueHtml(row, focused) {
  if (row.kind === 'choice') {
    const v = settingValue(row.key), i = Math.max(0, row.values.findIndex(x => x[0] === v)), words = row.values[i][1];
    if (isSwitch(row)) return `<span class="sv${focused ? ' lit' : ''}">${words}</span><span class="sw${words === ON ? ' on' : ''}"><i></i></span>`;
    return `<span class="sv${focused ? ' f' : ''}">${esc(words)}  ›</span>`;
  }
  if (row.kind === 'preset') { const i = presetIndex(); return `<span class="sv${focused ? ' f' : ''}">${i < 0 ? 'Custom' : PRESETS[i][0]}  ›</span>`; }
  if (row.kind === 'lang') { const v = languageValue(row); return `<span class="sv${focused ? ' f' : ''}">${esc(v ? languageName(v) : row.empty)}  ›</span>`; }
  const v = row.value(); return `<span class="sv${focused ? ' f' : ''}">${esc(v)}${['Reload Add-ons from Stremio', 'Updates', 'Share My Streaming Sources'].includes(row.label) ? '' : v ? '  ›' : '›'}</span>`;
}
const PIN = 'M8,3.5 L16,3.5 M9.5,3.5 L9.5,9.5 L6.5,13 L6.5,14.5 L17.5,14.5 L17.5,13 L14.5,9.5 L14.5,3.5 M12,14.5 L12,21'; // ic_pin
const pinned = (row, go) => go !== 'sr' || SET?.g !== 0 ? quickIds().includes(quickId(row)) : false;
function rowHtml(row, i, focused, go) {
  if (row.kind === 'brand') return `<div class="sbrand"><img src="wordmark.png" alt="ChadFlix"></div>`;
  return `<div class="srow${focused ? ' focus' : ''}${SET?.g === 0 && SET.picked === i ? ' picked' : ''}" data-go="${go}:${i}"><span class="sl">${esc(SET.g === 3 && row.kind === 'choice' ? row.label.replace(/^Subtitle /, '') : row.label)}</span>${pinned(row, go) ? `<span class="pin">${stroke(28, PIN, 2.1)}</span>` : ''}${row.perProfile ? '<span class="tp">THIS PROFILE</span>' : ''}<span class="sp"></span>${valueHtml(row, focused)}</div>`;
}
const ROW_H = 84;
const settingsRowsMax = () => Math.round(1080 / uiFactor()) - 420;
function renderSettings() {
  clearTimeout(profileClockTimer);
  const el = $('#settings'); if (!SET) return;
  el.classList.remove('closing');
  if (SET.pfEdit) return renderProfiles(el);
  if (SET.page === 'profiles') return renderProfiles(el);
  if (SET.page === 'addons') return renderAddons(el);
  const S = SET, rows = rowsFor(), inRows = S.zone === 'rows', max = settingsRowsMax();
  let hint = GROUPS[S.g][2], body = '', liveRows = 0;
  if (rows) {
    const live = rows.filter(r => r.kind !== 'brand');
    if (inRows && live[S.r]) hint = S.g === 0 && S.r > 0 ? (SV.quickReorder ? QUICK_REORDER.hint : `${live[S.r].hint}  Hold OK to remove.`) : live[S.r].hint;
    let n = -1;
    const html = rows.map(r => r.kind === 'brand' ? rowHtml(r) : (n++, rowHtml(r, n, inRows && n === S.r, 'sr')));
    if (S.g === 0 && live.some(row => /^sub(Size|Color|Background|Position)$/.test(row.key))) html.push(subtitleTv(true));
    if (inRows && live[S.r]?.key === 'subPosition' && settingValue('subSize') > 100) hint = 'Where subtitles sit.';
    if (S.g === 3) html.push(`<div class="slook"><div>${html.splice(-4).join('')}</div>${subtitleTv()}</div>`);
    body = html.join('');
    const brand = rows[0].kind === 'brand' ? 102 : 0;
    liveRows = live.length;
    S.off = inRows ? scrollRow(S.off, 12 + brand + S.r * ROW_H, ROW_H, max, 36 + brand + liveRows * ROW_H) : 0;
  } else {
    const c = customizeHtml(); body = c.html; hint = c.hint;
    liveRows = c.count || 0;
    S.off = inRows && S.cust.zone === 'rows' ? scrollRow(S.off, 88 + S.cust.i * ROW_H, ROW_H, max, 112 + liveRows * ROW_H) : 0;
  }
  el.innerHTML = `<div class="shead"><div class="sav">${esc(initialOf(profileName()))}</div><div class="stitle">Settings</div><div class="sprof">Profile ${esc(profileName())}</div><div class="sclock">${clockNow()}</div></div>
    <div class="a sgroups">${GROUPS.map(([name, icon], i) => i === 0 && !quickIds().length ? '' : `${i === 7 ? '<i class="sdiv"></i>' : ''}<div class="sg${i === S.g ? ' sel' : ''}${S.zone === 'groups' && i === S.g ? ' focus' : ''}${i >= 7 ? ' quiet' : ''}" data-go="sg:${i}"><span class="sdot">•</span>${ico(icon, 28)}<span>${esc(name)}</span>${i === 8 ? updateDot() : ''}</div>`).join('')}</div>
    <div class="a sdetail"><div class="sdt">${esc(GROUPS[S.g][0])}</div><div class="srows" style="max-height:${max}px"><div class="sin" style="transform:translateY(${-S.off}px)">${body}</div></div>${scrollPill}<div class="shint">${esc(hint)}</div></div>`;
  if (liveRows) {
    const viewport = el.querySelector('.srows');
    layoutPanelPill(viewport, viewport.firstElementChild.offsetHeight + 36, S.off);
  }
}
// Grey Lake, at the same proportions as on the TV. Quick Settings keeps a smaller sample below the pins.
function subtitleTv(quick = false) {
  const W = quick ? 598 : uiFactor() > 1 ? 588 : 752, H = W * 9 / 16, pos = settingValue('subPosition'), bar = pos === 'bar', pic = bar ? W / 2.39 : H;
  const size = 54 * settingValue('subSize') / 100 * pic / 1080, lines = size * 1.25 * 2 + 4;
  const bottom = bar ? Math.max(2, ((H - pic) / 2 - lines) / 2) : H * subLift(pos);
  const ink = `font-size:${size.toFixed(1)}px;color:${LOOK.ink[settingValue('subColor')]};background:${settingValue('subBackground') ? 'rgba(0,0,0,.7)' : 'transparent'}`;
  return `<div class="stv" style="width:${W}px;height:${H}px" aria-hidden="true"><img src="subtitle-scene.webp" alt="" style="height:${pic.toFixed(1)}px"><div class="stvl" style="bottom:${bottom.toFixed(1)}px"><span style="${ink}">Your subtitles\nwill look like this.</span></div></div>`;
}
function layoutPanelPill(viewport, total, offset) {
  const pill = viewport.nextElementSibling, visible = viewport.clientHeight;
  pill.style.top = `${viewport.offsetTop + 8}px`;
  pill.style.height = `${visible - 16}px`;
  updateScrollPill(pill, visible, total, offset);
}

/* Customize Home: General | Movies | Shows | Services | Letterboxd pills; General's rows, or On and Off columns */
const CUST_TABS = ['General', 'Tabs', 'Movies', 'Shows', 'Services', 'Letterboxd'], CUST_KEY = [null, null, 'movies', 'shows', 'services', 'letterboxd'];
function customizeHtml() {
  const C = SET.cust, inC = SET.zone === 'rows';
  const pills = `<div class="ctabs">${CUST_TABS.map((t, i) => `<div class="ctab${i === C.tab ? ' open' : ''}${inC && C.zone === 'tabs' && C.i === i ? ' focus' : ''}" data-go="ct:${i}">${t}</div>`).join('')}</div>`;
  if (C.tab === 1) return tabEditor(C,pills,inC);
  if (C.tab === 0) {
    const rows = generalRows(), hint = inC && C.zone === 'rows' ? rows[C.i].hint : 'How Home looks for this profile.';
    return { html: pills + rows.map((r, i) => rowHtml(r, i, inC && C.zone === 'rows' && C.i === i, 'cr')).join(''), hint, count: rows.length };
  }
  const L = CUSTOM[CUST_KEY[C.tab]], COL_H = settingsRowsMax() - 160, CROW = 68;
  C.off = C.off || {};
  const col = (name, list) => {
    const locked = name === 'on' && [2,3].includes(C.tab);
    const content = 16 + (list.length + Number(locked)) * CROW, range = Math.max(0, content - COL_H);
    let off = clamp(C.off[name] || 0, 0, range);
    if (inC && C.zone === name) off = scrollRow(off, 8 + (C.i + Number(locked)) * CROW, CROW, COL_H, content);
    C.off[name] = off;
    const thumb = Math.max(48, (COL_H - 16) * COL_H / content);
    return `<div class="ccol"><div class="ch">${name === 'on' ? ON : OFF}</div><div class="clist" style="height:${COL_H}px"><div class="cin" style="transform:translateY(${-off}px)">${locked ? `<div class="crow lock">${ico('lock', 26)}<span>Continue Watching  ·  Always First</span></div>` : ''}${list.map((t, i) => {
    const f = inC && C.zone === name && C.i === i, up = name === 'on' && C.picked === i;
    return `<div class="crow${f ? ' focus' : ''}${up ? ' up' : ''}${C.edit && name === 'on' && !up ? ' wob' : ''}${name === 'off' ? ' off' : ''}" style="--d:${-(i * 83 % 280)}ms" data-go="cc:${name}:${i}"><span>${esc(t)}</span>${name === 'on' ? ico('grip', 28) : ''}</div>`; }).join('')}</div>${range ? `<div class="cbar"><i style="height:${thumb}px;top:${(COL_H - 16 - thumb) * off / range}px"></i></div>` : ''}</div></div>`;
  };
  return { html: pills + `<div class="ccols">${col('on', L.on)}${col('off', L.off)}</div>`, hint: C.edit ? 'Move up or down, then press OK to put the row in place.' : 'Hold OK to pick up a row. Press OK to turn a row on or off.' };
}

/* ===== Keys ===== */
function activate(row) {
  if (row.kind === 'choice' || row.kind === 'preset') {
    const preset = row.kind === 'preset';
    if (isSwitch(row)) setSetting(row.key, !settingValue(row.key));
    else {
      const values = preset ? PRESETS : row.values.filter(([v]) => v !== 'bar' || settingValue('subSize') <= 100);
      const checked = preset ? presetIndex() : values.findIndex(([v]) => v === settingValue(row.key));
      const sample = (SET.g === 3 || SET.g === 0) && row.key?.startsWith('sub');
      return choose({ title: row.label, items: values.map(pair => pair[preset ? 0 : 1]), checked,
        ...(sample ? { x: 276, w: 516, header: true } : {}), pick: i => {
          if (preset) Object.entries(values[i][1]).forEach(([k, v]) => setSetting(k, v));
          else setSetting(row.key, values[i][0]);
          renderSettings();
        } });
    }
  }
  else if (row.kind === 'lang') {
    const codes = ['', ...LANGUAGE_CODES];
    return choose({ title: row.label, items: [row.empty, ...LANGUAGE_CODES.map(languageName)], checked: Math.max(0, codes.indexOf(languageValue(row))), pick: i => {
      profileSettings()[row.key] = codes[i]; saveProfiles(); renderSettings();
    } });
  } else return row.open();
  renderSettings();
}
const rightOpens = row => !isSwitch(row) && (row.kind !== 'action' || row.right || ['Tabs', 'Hidden Rows', 'Hidden from Continue Watching'].includes(row.label));
function settingsKey(k, o = {}) {
  const S = SET;
  if (S.pfEdit) return profileEditKey(k);
  if (o.rep && (k === 'OK' || k === 'Right') && S.page === 'main' && !(S.g === 5 && S.zone === 'rows' && ['on', 'off'].includes(S.cust.zone)) && !(k === 'OK' && S.okDown)) return;
  if (k !== 'OK' && k !== 'OKup') S.okDown = null;
  if (S.page === 'profiles') return profilesKey(k, o);
  if (S.page === 'addons') return addonsKey(k);
  if (k === 'OKup') { const row = S.okDown; S.okDown = null; return row ? activate(row) : custOkUp(); }
  if (S.zone === 'groups') {
    if (k === 'Up') { S.g = Math.max(quickIds().length ? 0 : 1, S.g - 1); S.r = 0; } // focus on a group opens it
    else if (k === 'Down') { S.g = Math.min(GROUPS.length - 1, S.g + 1); S.r = 0; }
    else if (k === 'Right' || k === 'OK') { S.zone = 'rows'; S.r = 0; if (S.g === 5) Object.assign(S.cust, { zone: 'tabs', i: S.cust.tab }); }
    else if (k === 'Back') return closeSettings();
    else return;
    if (S.g !== 0) endQuickReorder();
    return renderSettings();
  }
  if (S.g === 5) return customizeKey(k, o);
  const rows = rowsFor().filter(r => r.kind !== 'brand'), row = rows[S.r], quick = S.g === 0 && S.r > 0;
  // Hold OK on a setting: Add to (or Remove from) Quick Settings. The keyboard's OK clicks on release.
  if (k === 'OK' && o.kb && !o.rep && (quick || quickRow(quickId(row))) && !(quick && SV.quickReorder)) { S.okDown = row; return; }
  if (k === 'OK' && o.rep) { if (S.okDown) { S.okDown = null; quickMenu(row); } return; }
  if (S.g === 0 && k === 'Right' && SV.quickReorder) return;
  if (quick && SV.quickReorder && k === 'OK') { S.picked = S.picked === S.r ? null : S.r; return renderSettings(); } // pick it up / drop it
  if (quick && S.picked === S.r && (k === 'Up' || k === 'Down')) { // carry it
    const ids = quickIds(), i = S.r - 1, j = i + (k === 'Up' ? -1 : 1);
    if (j >= 0 && j < ids.length) { [ids[i], ids[j]] = [ids[j], ids[i]]; profileSettings().quick = ids; saveProfiles(); S.picked = S.r = j + 1; }
    return renderSettings();
  }
  if (k === 'Up' || k === 'Down' || k === 'Left' || k === 'Back') S.picked = null;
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
    else if (k === 'Down' || k === 'OK') { const L = CUSTOM[CUST_KEY[C.tab]]; if (C.tab === 0) { C.zone = 'rows'; C.i = 0; } else if (C.tab === 1) { C.zone = 'bar'; C.i = C.active = 0; } else if (L.on.length) { C.zone = 'on'; C.i = 0; } else if (L.off.length) { C.zone = 'off'; C.i = 0; } }
    else if (k === 'Back') SET.zone = 'groups';
    else return;
    if (C.zone === 'tabs' && C.tab !== C.i) { C.tab = C.i; C.edit = false; C.picked = -1; } // focus on a pill opens it
    return renderSettings();
  }
  if (C.tab === 1) return tabKey(C,k);
  if (C.zone === 'rows') { // General
    const rows = generalRows(), row = rows[C.i];
    if (k === 'OK' && o.kb && !o.rep) { SET.okDown = row; return; }
    if (k === 'OK' && o.rep) { if (SET.okDown) { SET.okDown = null; quickMenu(row); } return; }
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
    if (o.rep) { if (C.okDown && !C.held) { C.held = true; if (C.zone === 'on') { C.edit = !C.edit; C.picked = C.edit ? C.i : -1; renderSettings(); } } return; }
    return custClick();
  }
  if (k === 'Back') { if (C.edit) { C.picked = -1; C.edit = false; } else SET.zone = 'groups'; return renderSettings(); }
  if (k === 'Right') { if (C.zone === 'on' && !C.edit && L.off.length) { C.zone = 'off'; C.i = Math.min(C.i, L.off.length - 1); } }
  else if (k === 'Left') { if (C.zone === 'off') { if (L.on.length) { C.zone = 'on'; C.i = Math.min(C.i, L.on.length - 1); } } else if (!C.edit) SET.zone = 'groups'; }
  else if (k === 'Up' || k === 'Down') {
    const j = C.i + (k === 'Up' ? -1 : 1);
    if (C.zone === 'on' && C.edit && C.picked === C.i) { if (j >= 0 && j < L.on.length) { [L.on[C.i], L.on[j]] = [L.on[j], L.on[C.i]]; C.picked = j; C.i = j; saveProfiles(); } } // move the picked-up row
    else if (j < 0) { if (!C.edit) { C.zone = 'tabs'; C.i = C.tab; } } // Up from the top: the open pill (not while rows wobble)
    else if (j < list.length) C.i = j;
  } else return;
  renderSettings();
}
function custOkUp() { const C = SET.cust; if (C.okDown && !C.held) { C.okDown = false; custClick(); } C.okDown = false; C.held = false; }
function custClick() {
  const C = SET.cust, L = CUSTOM[CUST_KEY[C.tab]];
  if (C.zone === 'on') {
    if (C.edit) { C.edit = false; C.picked = -1; return renderSettings(); }
    if (!L.on.length) return;
    const t = L.on.splice(C.i, 1)[0]; L.off = [...L.off, t].sort((a, b) => a.localeCompare(b)); // Off: out of the order, A to Z
    if (!L.on.length) { C.zone = L.off.length ? 'off' : 'tabs'; C.i = 0; } else C.i = Math.min(C.i, L.on.length - 1);
  } else if (C.zone === 'off') {
    const t = L.off.splice(C.i, 1)[0]; L.on.push(t); // On: at the bottom of On
    if (!L.off.length) { C.zone = 'on'; C.i = L.on.length - 1; } else C.i = Math.min(C.i, L.off.length - 1);
  }
  saveProfiles();
  renderSettings();
}

/* ===== Switch Profile ===== */
const PF_BRAND = '<img class="pfbrand" src="wordmark.png" alt="ChadFlix">';
const PF_COLOURS = ['Orange', 'Green', 'Blue', 'Violet', 'Rose']; // Jewel (Profiles.COLORS)
const PF_KEYS = ['abcdef', 'ghijkl', 'mnopqr', 'stuvwx', 'yz'].map(row => [...row])
  .concat([['⇧', 'SPACE', '⌫', '⌨']]);
let profileClockTimer;
function updateProfileClock(clock) {
  clock.textContent = clockNow();
  profileClockTimer = setTimeout(() => updateProfileClock(clock), 60000 - Date.now() % 60000);
}
const pfTitle = p => p.name.charAt(0).toUpperCase() + p.name.slice(1);
const pfFace = p => `<div class="pfa" style="background-color:${p.color}">${esc(initialOf(p.name))}</div>`;
function profileArt(p, style = '') {
  return `<div class="pfart ${style}"><div style="background-image:${profileArtUrl(p)}"></div></div>`;
}
function profileArtUrl(p) {
  const art = IMG('w1280', ALL_TITLES.find(f => f.id === p?.last)?.back);
  return art ? `url('${art}')` : 'none';
}
function updateProfileFocus() {
  const S = SET, el = $('#settings');
  el.querySelectorAll('.pfrow .pf').forEach((tile, i) => tile.classList.toggle('focus', !S.pfManage && i === S.pi));
  el.querySelector('.pfmanage').classList.toggle('focus', !!S.pfManage);
  if (PROFILES[S.pi]) el.querySelector('.pfart > div').style.backgroundImage = profileArtUrl(PROFILES[S.pi]);
}
function renderProfiles(el) {
  const S = SET, E = S.pfEdit;
  if (E) {
    const art = profileArt(PROFILES[PROFILE]);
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
      <div class="pferror" role="status">${E.error || ''}</div><button class="settings-pill${E.r === PF_KEYS.length ? ' focus' : ''}" data-go="pfsave">Save</button>
      </div><div class="pfpreview">${pfFace({...E.p, name: E.name})}<b>${esc(E.name)}</b></div></div>`;
    el.querySelector('input').oninput = e => {
      E.name = e.target.value; E.error = '';
      el.querySelector('.pfpreview b').textContent = E.name;
      el.querySelector('.pfpreview .pfa').textContent = initialOf(E.name);
      el.querySelector('.pferror').textContent = '';
    };
    return;
  }
  el.innerHTML = `${profileArt(PROFILES[S.pi], 'picker')}<div class="pfwrap">${PF_BRAND}<div class="sclock"></div>
    <div class="pfh">Who's Here Tonight?</div><div class="pfrow">${[...PROFILES, null].map((p, i) =>
    `<div class="pf${i === S.pi && !S.pfManage ? ' focus' : ''}${p ? '' : ' add'}" data-go="pf:${i}">${p ? pfFace(p) : '<div class="pfa pfglass">+</div>'}<div class="pfn">${p ? esc(pfTitle(p)) + (p.pin ? '  🔒' : '') : 'Add'}</div></div>`).join('')}</div>
    <button class="pfchip pfmanage${S.pfManage ? ' focus' : ''}" data-go="pfmanage">Manage Profiles</button>
    <div class="pfk"><kbd>Hold OK</kbd>Rename · PIN · Colour · Remove</div></div>`;
  updateProfileClock(el.querySelector('.sclock'));
}
function profilePicker() {
  Object.assign(SET, { pfEdit: null, pfDown: null, pfManage: false, pi: PROFILE });
  renderSettings();
}
function profileChange() { saveProfiles(); profilePicker(); }
function openProfileHome(p) {
  PROFILE = PROFILES.indexOf(p);
  loadTabs();
  if (X) closeExplore();
  const tab = settingValue('startTab');
  Object.assign(H, { tab: tab === 'library' ? 'mylists' : tab, zone: 'rows', row: 0, cols: {}, showing: {}, feed: null });
  closeSettings();
  H.top = TOP.findIndex(t => t.id === H.tab);
  updateHome();
}
function profilesKey(k, o) {
  const S = SET;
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
    if (S.profileFromSettings) return openProfileHome(PROFILES[PROFILE]);
    closeSettings();
  });
  else if (k === 'OK' && !o.rep) {
    if (S.pfManage) return choose({ title: 'Manage Profiles', items: PROFILES.map(p => p.name), pick: i => profileMenu(PROFILES[i]) });
    const p = PROFILES[S.pi];
    if (!p) return toast('Adding a profile isn’t in this demo.');
    return withProfilePin(p, () => openProfileHome(p));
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
          loadTabs();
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
function askProfilePin(title, check, message = 'Incorrect PIN. Try again.', back = profilePicker) {
  SET.pfEdit = { kind: 'pin', title, check, message, back, digits: [-1, -1, -1, -1], i: 0 };
  renderSettings();
}
function profileEditKey(k) {
  const E = SET.pfEdit;
  if (k === 'OKup') return;
  if (k === 'Back') return (E.back || profilePicker)();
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
  const S = SET, rows = [...ADDONS, null], offset = el.querySelector('.adrows')?.scrollTop || 0;
  const a = ADDONS[S.ai];
  el.innerHTML = `${profileArt(PROFILES[PROFILE], 'addons')}<div class="a adpanel"><div class="adt">My Add-ons</div><div class="adg">The first add-on that has something answers first. <span>Changes apply to Stremio on all your devices.</span></div>
    <div class="adrows">${rows.map((x, i) => `<div class="adrow${i === S.ai ? ' focus' : ''}${x ? '' : ' add'}" data-go="ad:${i}"><span class="adn">${x ? i + 1 : '+'}</span><div class="adw"><b>${esc(x ? x.name : 'Add by URL')}</b><span>${esc(x ? x.role : 'Install from a Manifest Address')}</span></div>${x ? `<span class="adtag">${esc(x.host)}</span>` : ''}${x && i === S.ai ? '<span class="adk"><kbd>OK</kbd>Move</span>' : ''}</div>`).join('')}
    </div>${scrollPill}<div class="adf"><kbd>OK</kbd>Move or Remove</div></div>
    <div class="sclock ad">${clockNow()}</div>
    ${a ? `<div class="a adhelp"><div class="ahn">${esc(a.name.toUpperCase())}</div><div class="ahb">${esc(a.role)}. It answers ${ORDINAL[S.ai] || S.ai + 1}.</div></div>` : ''}`;
  const panel = el.querySelector('.adpanel'), list = panel.querySelector('.adrows');
  list.style.maxHeight = panel.querySelector('.adf').offsetTop - list.offsetTop - 16 + 'px';
  const row = list.children[S.ai], pill = list.nextElementSibling;
  list.scrollTop = scrollRow(offset, row.offsetTop, row.offsetHeight, list.clientHeight, list.scrollHeight);
  layoutPanelPill(list, list.scrollHeight, list.scrollTop);
  list.onscroll = () => updateScrollPill(pill, list.clientHeight, list.scrollHeight, list.scrollTop);
}
function addonsKey(k) {
  const S = SET, n = ADDONS.length + 1;
  if (k === 'Up') S.ai = Math.max(0, S.ai - 1);
  else if (k === 'Down') S.ai = Math.min(n - 1, S.ai + 1);
  else if (k === 'Back') { S.page = 'main'; renderSettings(); return animateSettings(true); }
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
  if (g === 'pfd' && S.pfEdit) { S.pfEdit.i = +a; return renderSettings(); }
  if (S.page === 'profiles') {
    if (g === 'pf') { S.pi = +a; S.pfManage = false; press('OK'); }
    if (g === 'pfmanage') { S.pfManage = true; renderSettings(); press('OK'); }
    if (g === 'pfkey') { Object.assign(S.pfEdit, { r: +a, c: +b }); profileEditKey('OK'); }
    if (g === 'pfsave') profileEditKey('Save');
    return;
  }
  if (S.page === 'addons') { if (g === 'ad') { S.ai = +a; press('OK'); } return; }
  if (g === 'sg') { S.g = +a; S.zone = 'groups'; S.r = 0; return renderSettings(); }
  if (g === 'sr') { S.zone = 'rows'; S.r = +a; renderSettings(); return press('OK'); }
  if (g === 'te') {
    S.zone = 'rows';
    if (S.cust.edit && a === 'bar') {
      const shown = TABS.filter(t=>t[1]), from = TABS.indexOf(shown[S.cust.active]), to = TABS.indexOf(shown[+b]);
      TABS.splice(to,0,TABS.splice(from,1)[0]); saveTabs();
      Object.assign(S.cust,{active:+b,i:+b,edit:false}); return renderSettings();
    }
    Object.assign(S.cust, {zone:a,i:+b,edit:false});
    if (a === 'bar') S.cust.active = +b;
    return tabKey(S.cust,'OK');
  }
  if (g === 'ct') { S.zone = 'rows'; Object.assign(S.cust, { zone: 'tabs', i: +a, tab: +a, edit: false, picked: -1 }); return renderSettings(); }
  if (g === 'cr') { S.zone = 'rows'; Object.assign(S.cust, { zone: 'rows', i: +a }); renderSettings(); return press('OK'); }
  if (g === 'cc') { S.zone = 'rows'; Object.assign(S.cust, { zone: a, i: +b }); renderSettings(); return custClick(); }
}
