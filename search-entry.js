'use strict';
const entryCols = () => X.entry.keys || X.entry.people ? 5 : 7; // the keys closed: the results run across the page (SearchActivity, 1.4-chadflix.18)
const PEOPLE_ROLES = ['All People', 'Directors', 'Cast'];
const entryKeys = [...'abcdefghijklmnopqrstuvwxyz1234567890', 'Space', 'Delete'];
const RECENT_SEARCHES = []; // the last four queries left, newest first (SearchActivity.RECENT); a chip picks one, a hold removes it

function rememberSearch(query) {
  const q = query.trim();
  if (!q) return;
  const at = RECENT_SEARCHES.findIndex(x => x.toLowerCase() === q.toLowerCase());
  if (at >= 0) RECENT_SEARCHES.splice(at, 1);
  RECENT_SEARCHES.unshift(q);
  RECENT_SEARCHES.splice(4);
}
function pickRecent(i) {
  const e = X.entry;
  endVoice(e);
  e.text = RECENT_SEARCHES[i]; e.focus = 'recent'; e.r = i;
  drawEntry();
}
function forgetRecent(i) { // Remove Recent Search?: the chip's query goes, and the focus stays on the chip beside it
  choose({ title: 'Remove Recent Search?', header: false, items: [`Remove ${RECENT_SEARCHES[i]}`, 'Cancel'], pick: j => {
    if (j !== 0) return;
    RECENT_SEARCHES.splice(i, 1);
    const e = X.entry; e.r = Math.min(i, RECENT_SEARCHES.length - 1);
    if (e.r < 0) e.focus = 'keys';
    drawEntry();
  } });
}

function openEntry(mode) {
  Trailer.stop();
  const e = X.entry || {text: '', key: 0};
  X.entry = e;
  e.people = mode === 'people';
  e.keys = mode !== 'voice';
  e.focus = e.keys ? 'keys' : 'voice';
  if (e.people) { e.role = 0; $('#pop').innerHTML = ''; }
  else X.focus = 'bar';
  if (mode === 'voice') return startEntryVoice();
  drawEntry();
}
function drawEntry() {
  const e = X.entry, host = e.people ? $('#pop') : $('#explore');
  let panel = $('#entry');
  if (!panel) { panel = document.createElement('div'); panel.id = 'entry'; host.append(panel); }
  panel.className = e.people ? 'people' : e.keys ? '' : 'nokeys';
  $('#explore').classList.toggle('lookup', e.people);
  const listening = !!e.voice, label = listening ? 'Listening…' : 'Voice Search';
  const blank = !!(e.text || e.people);
  if (!panel.children.length) {
    panel.innerHTML = `<div class="entryfield">${e.people ? ico('search',26) : ''}<span></span></div>
      ${e.people ? `<button class="entryvoice" data-go="entryvoice">${micIcon(26)}<span></span></button>` : ''}
      <div class="entrykeys">${entryKeys.map((k,i) => `<button data-go="key:${i}">${k}</button>`).join('')}</div>
      <div class="erecent"></div>
      <div class="entryresults">${e.people ? `<div class="entryroles">${PEOPLE_ROLES.map((role, i) => `<button data-go="entryrole:${i}">${role}${tick(20)}</button>`).join('')}</div>` : ''}<strong>${e.people ? 'People' : 'Search'} Results Aren’t Available in the Demo</strong><div class="entrycards"></div></div>
      <div class="scrollrail" aria-hidden="true"></div>`;
  }
  panel.querySelector('.entryfield span').textContent = e.text || (e.people ? 'Search People' : catalogueHeading());
  const keys = panel.querySelector('.entrykeys');
  keys.style.display = e.keys ? '' : 'none';
  Array.from(keys.children).forEach((el,i) => el.classList.toggle('focus', i === e.key && e.focus === 'keys'));
  const recent = panel.querySelector('.erecent');
  recent.innerHTML = e.keys && !e.people && RECENT_SEARCHES.length ? `<div class="rhead">Recent</div><div class="rlist">${RECENT_SEARCHES.map((q,i) =>
    `<button class="rchip${e.focus === 'recent' && e.r === i ? ' focus' : ''}" data-go="entrychip:${i}">${esc(q)}</button>`).join('')}</div>` : '';
  if (e.people) {
    panel.querySelectorAll('.entryroles button').forEach((el, i) => {
      el.classList.toggle('focus', e.focus === 'roles' && i === e.roleFocus);
      el.classList.toggle('on', i === e.role);
      el.setAttribute('aria-pressed', i === e.role);
    });
    panel.querySelector('.entryvoice span').textContent = label;
    panel.querySelector('.entryvoice').classList.toggle('focus', e.focus === 'voice');
  }
  const cards = panel.querySelector('.entrycards'), viewport = cards.parentNode;
  if (panel.blank !== blank || panel.shownRole !== e.role) {
    panel.blank = blank; panel.shownRole = e.role; // not .role: the element's own ARIA role, which keeps only strings
    viewport.querySelector('strong').hidden = !blank;
    cards.innerHTML = blank ? '<i></i>'.repeat(e.people && e.role ? 12 : e.people ? 18 : 28) : X.items.map((f,i) => `<div data-go="entryposter:${i}">${posterArt(f)}</div>`).join('');
    viewport.scrollTop = 0;
    e.poster = 0;
  }
  if (!blank && cards.children.length) {
    Array.from(cards.children).forEach((card,i) => card.classList.toggle('focus', e.focus === 'posters' && i === e.poster));
    if (e.focus === 'posters') cards.children[e.poster].scrollIntoView({block:'nearest'});
  }
  const rail = panel.querySelector('.scrollrail');
  updateRail(rail, !blank && viewport.scrollHeight > viewport.clientHeight ? Math.ceil(X.items.length / entryCols()) : 0, Math.floor(e.poster / entryCols()), e.focus !== 'posters');
  panel.classList.toggle('listening', listening);
  if (!e.people) {
    const bar = $('#xbar');
    $('#explore').classList.add('inbar');
    const words = listening ? 'Listening…' : 'Voice';
    const lit = e.focus === 'bar' ? BAR[X.bi] : e.focus === 'voice' ? 'voice' : 'keyboard';
    bar.querySelectorAll('.v .cw').forEach(el => el.textContent = words);
    bar.classList.toggle('listening', listening);
    measureBar();
    if (e.focus === 'bar') {
      if (lit !== pillOn || !pillLit) pillFocus(lit);
      else drawPill();
    } else {
      pillOn = lit; pillLit = true; restOn(lit);
      if (e.focus !== 'voice') { PV.blackA = 0; drawPill(); }
    }
  }
}
function endVoice(e) {
  const v = e.voice;
  if (!v) return;
  delete e.voice;
  clearTimeout(v.timer);
  v.api?.abort();
}
function startEntryVoice() {
  const e = X.entry;
  if (e.voice) { endVoice(e); return drawEntry(); }
  e.focus = 'voice';
  const v = e.voice = {before: e.text};
  const current = () => X?.entry === e && e.voice === v;
  const finish = () => { if (current()) { endVoice(e); drawEntry(); } };
  function sample() {
    if (!current() || v.timer) return;
    const words = (e.people ? FILMS[0].cast[0].n : FILMS.find(f => f.t.includes(' ')).t).split(' ');
    let i = 0;
    const step = () => {
      if (!current()) return;
      e.text = words.slice(0, ++i).join(' '); drawEntry();
      v.timer = setTimeout(i < words.length ? step : finish, 410);
    };
    v.timer = setTimeout(step, 850);
  }
  drawEntry();
  const Recognition = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!Recognition) return sample();
  try {
    const api = v.api = new Recognition();
    api.interimResults = true;
    api.onresult = event => {
      if (!current()) return;
      e.text = Array.from(event.results, r => r[0].transcript).join(' ').trim();
      v.heard = !!e.text; drawEntry();
      if (event.results[event.results.length - 1].isFinal) finish();
    };
    api.onerror = () => v.heard ? finish() : sample();
    api.onend = () => v.heard ? finish() : sample();
    api.start();
  } catch { sample(); }
}
function stopEntry() {
  const e = X?.entry;
  if (!e) return;
  clearTimeout(searchSwitch);
  endVoice(e); delete X.entry; $('#entry')?.remove();
  $('#explore').classList.remove('lookup');
  if (!e.people) {
    rememberSearch(e.text);
    $('#xbar').classList.remove('listening');
    $('#xbar').querySelectorAll('.v .cw').forEach(el => el.textContent = 'Voice');
    measureBar(); restOn(inCap(BAR[X.bi]) || isName(BAR[X.bi]) ? BAR[X.bi] : 'voice');
  }
}
function editEntry(value) {
  const e = X.entry;
  endVoice(e);
  e.text = value === 'Delete' ? Array.from(e.text).slice(0,-1).join('') : e.text + (value === 'Space' ? ' ' : value);
  drawEntry();
}
function typeEntry(event) {
  if (!X || X.mode !== 'search' || DT || PL || SET || CH || (X.panel && !X.entry) || event.ctrlKey || event.metaKey || event.altKey) return false;
  if (!(event.key.length === 1 || ((event.key === 'Backspace' || event.key === 'Delete') && X.entry?.text))) return false;
  if (!X.entry && event.key === ' ') return false;
  event.preventDefault();
  if (!X.entry) openEntry('keyboard');
  editEntry(event.key.length === 1 ? event.key : 'Delete');
  return true;
}
function entryKey(k, o = {}) {
  const e = X.entry;
  if (k === 'Back') {
    if (e.voice) { e.text = e.voice.before; endVoice(e); }
    else if (e.focus === 'posters' && e.keys && !e.people) return closeEntryKeys(e);
    else if (e.text && !e.people && e.keys) { rememberSearch(e.text); e.text = ''; }
    else { stopEntry(); return renderExplore(false); }
  } else if (e.focus === 'bar') {
    if (k === 'Down') endVoice(e);
    return searchBarKey(k);
  } else if (e.focus === 'roles') {
    if (k === 'Left' && e.roleFocus === 0) e.focus = 'voice';
    else if (k === 'Left' || k === 'Right') e.roleFocus = clamp(e.roleFocus + (k === 'Left' ? -1 : 1), 0, PEOPLE_ROLES.length - 1);
    else if (k === 'OK' && !o.rep) e.role = e.role === e.roleFocus ? 0 : e.roleFocus;
  } else if (e.focus === 'posters') {
    const cols = entryCols();
    if (k === 'Left' && e.poster % cols === 0) { if (e.keys) e.focus = 'keys'; } // the keys closed: Left on the first result stays put
    else if (k === 'OK') return holdOK(o, () => entryClick('entryposter', e.poster), () => explorePosterMenu(X.items[e.poster]));
    else if (k === 'Up' && e.poster < cols) { e.focus = 'bar'; X.bi = e.keys ? BAR_VOICE : 1; } // the keys closed: Up lands on Keyboard
    else e.poster = clamp(e.poster + ({Right:1, Left:-1, Up:-cols, Down:cols}[k] || 0), 0, X.items.length - 1);
  } else if (e.focus === 'voice') {
    if (k === 'OK') return startEntryVoice();
    if (k === 'Right' && e.people) { e.focus = 'roles'; e.roleFocus = e.role; }
    else if (!e.people && (k === 'Left' || k === 'Right')) { endVoice(e); e.focus = 'bar'; X.bi = BAR_VOICE; return searchBarKey(k); }
    else if (k === 'Down' || k === 'Left') { endVoice(e); e.keys = true; e.focus = 'keys'; }
  } else if (e.focus === 'recent') {
    if (k === 'OK') return holdOK(o, () => pickRecent(e.r), () => forgetRecent(e.r));
    if (k === 'Left') e.r = Math.max(0, e.r - 1);
    else if (k === 'Right') e.r = Math.min(RECENT_SEARCHES.length - 1, e.r + 1);
    else if (k === 'Up' || k === 'Down') {
      const chips = [...document.querySelectorAll('.rchip')], at = chips[e.r];
      const next = chips.map((el, i) => ({el, i})).filter(({el}) => k === 'Up' ? el.offsetTop < at.offsetTop : el.offsetTop > at.offsetTop)
        .sort((a, b) => Math.abs(a.el.offsetLeft - at.offsetLeft) - Math.abs(b.el.offsetLeft - at.offsetLeft))[0];
      if (next) e.r = next.i;
      else if (k === 'Up') e.focus = 'keys';
    }
  } else {
    const i = e.key;
    if (k === 'OK') { if (o.rep && i === 37) e.text = ''; else return editEntry(entryKeys[i]); } // hold Delete: the whole query
    if (k === 'Up' && i < 6) { e.focus = e.people ? 'voice' : 'bar'; X.bi = BAR_VOICE; }
    else if (k === 'Up') e.key = i >= 36 ? (i === 36 ? 31 : 34) : i - 6;
    else if (k === 'Down' && i < 36) e.key = i < 30 ? i + 6 : i < 33 ? 36 : 37;
    else if (k === 'Down' && !e.people && RECENT_SEARCHES.length) { e.focus = 'recent'; e.r = 0; }
    else if (k === 'Left' && (i === 37 || i % 6)) e.key--;
    else if (k === 'Right' && (i === 36 || (i < 36 && i % 6 !== 5))) e.key++;
    else if (k === 'Right' && e.people) { e.focus = 'roles'; e.roleFocus = e.role; }
    else if (k === 'Right' && !e.text && X.items.length) e.focus = 'posters';
  }
  drawEntry();
}
function closeEntryKeys(e) { // Back from the results: the keys close and the results slide left to the catalogue's edge, the remote on the same title
  e.keys = false;
  drawEntry();
  if (!animationsOn()) return;
  const dx = 446; // .entryresults' left with the keys (514px) less its left without them (68px)
  $('#entry').querySelectorAll('.entryfield, .entryresults').forEach(el => el.animate([{ transform: `translateX(${dx}px)` }, { transform: 'none' }], { duration: 200, easing: 'cubic-bezier(.33, 1, .68, 1)' }));
}
function entryClick(g,a) {
  const e = X.entry;
  if (g === 'key') { e.focus = 'keys'; e.key = +a; editEntry(entryKeys[e.key]); }
  else if (g === 'entryvoice' || (g === 'xb' && +a === BAR_VOICE)) startEntryVoice();
  else if (g === 'xb' && +a === 1) { endVoice(e); openEntry('keyboard'); }
  else if (g === 'entryrole') { e.focus = 'roles'; e.roleFocus = +a; entryKey('OK'); }
  else if (g === 'entrychip') pickRecent(+a);
  else if (g === 'entryposter') { stopEntry(); X.idx = +a; X.focus = 'grid'; renderExplore(false); openDetails(X.items[X.idx]); }
  else { stopEntry(); return false; }
  return true;
}

// Ask AI uses the TV's example prompts and a small set of nearby titles from the demo catalog.
// No microphone or add-on calls. Results reuse the list hero, poster grid and title actions.
const examples = [
  ['Slow-Burn Sci-Fi About Grief', 'Arrival', 'Interstellar', 'Dark', 'Severance', 'The Last of Us'],
  ['Cozy British Mysteries from the 90s', 'Sherlock', 'Knives Out', 'Only Murders in the Building'],
  ['Heist Movies Where the Plan Goes Wrong', 'Inception', 'The Dark Knight', 'Pulp Fiction'],
  ['Animated Shows for Adults Like Arcane', 'Arcane', 'Attack on Titan']
];
const aiHistory = new WeakMap();
function askAI() {
  Trailer.stop();
  $('#home').classList.add('hidden');
  $('#explore').classList.remove('hidden', 'inbar', 'list');
  if (!X) X = { mode: 'ai' };
  X.ask = { col: aiHistory.get(PROFILES[PROFILE])?.length ? 0 : 1, row: 0 };
  drawAI();
}
function drawAI() {
  const { col, row } = X.ask;
  const recent = aiHistory.get(PROFILES[PROFILE]) || [];
  const column = (title, items, c) => `<section><h2>${title}</h2>${items.map((name, i) =>
    `<button data-go="ask:${c}:${i}" class="${col === c && row === i ? 'focus' : ''}">${esc(name)}</button>`).join('')}</section>`;
  $('#explore').innerHTML = `<div id="ask"><div class="askmic">${micIcon(68)}</div>
    <button class="tb ico${row < 0 ? ' focus' : ''}" aria-label="Search" data-go="ask:1:-1">${SEARCH_ICON}</button>
    <h1>Ask AI</h1><p>Choose a sample prompt to see matches from the demo.</p>
    <div class="prompts">${column('Recent', recent, 0)}${column('Try Asking', examples.map(e => e[0]), 1)}</div></div>`;
}
function askKey(k, o) {
  if (k === 'OK' && o.rep && !H.okDown) return;
  const a = X.ask, recent = aiHistory.get(PROFILES[PROFILE]) || [];
  if (k === 'Back') {
    if (!X.ai) return closeExplore();
    delete X.ask;
    return renderExplore(true);
  }
  if (a.row < 0 && k === 'OK') return openExplore({ mode: 'search', refreshHome: X.refreshHome });
  if (k === 'Left' && recent.length) a.col = 0;
  if (k === 'Right') a.col = 1;
  a.row = clamp(a.row + (k === 'Down' ? 1 : k === 'Up' ? -1 : 0), -1, (a.col ? examples : recent).length - 1);
  if (k !== 'OK') return drawAI();
  const [name, ...titles] = a.col ? examples[a.row] : examples.find(e => e[0] === recent[a.row]);
  const show = () => openExplore({ mode: 'list', ai: true, name, owner: 'Ask AI · Sample Matches',
    films: titles.map(t => ALL_TITLES.find(f => f.t === t)).filter(Boolean) });
  if (a.col) return show();
  const remove = () => {
    recent.splice(a.row, 1);
    if (!recent.length) a.col = 1;
    askKey('Refresh', {});
  };
  if (o.context) remove(); else holdOK(o, show, remove);
}
function rememberPrompt() {
  const profile = PROFILES[PROFILE], recent = aiHistory.get(profile) || [];
  aiHistory.set(profile, [X.name, ...recent.filter(q => q !== X.name)]);
}
