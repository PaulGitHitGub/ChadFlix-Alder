'use strict';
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
  const e = X.entry || {text: '', key: 0};
  X.entry = e;
  e.people = mode === 'people';
  e.keys = mode !== 'voice';
  e.focus = e.keys ? 'keys' : 'voice';
  if (e.people) { $('#pop').innerHTML = ''; }
  if (mode === 'voice') return startEntryVoice();
  drawEntry();
}
function drawEntry() {
  const e = X.entry, host = e.people ? $('#pop') : $('#explore');
  let panel = $('#entry');
  if (!panel) { panel = document.createElement('div'); panel.id = 'entry'; host.append(panel); }
  panel.className = e.people ? 'people' : '';
  const listening = !!e.voice, label = listening ? 'Listening…' : 'Voice Search';
  const blank = !!(e.text || e.people);
  if (!panel.children.length) {
    panel.innerHTML = `<div class="entryfield">${e.people ? ico('search',26) : ''}<span></span></div>
      ${e.people ? `<button class="entryvoice" data-go="entryvoice">${micIcon(26)}<span></span></button>` : ''}
      <div class="entrykeys">${entryKeys.map((k,i) => `<button data-go="key:${i}">${k}</button>`).join('')}</div>
      <div class="erecent"></div>
      <div class="entryresults"><strong>${e.people ? 'Cast' : 'Search'} Results Aren’t Available in the Demo</strong><div class="entrycards"></div></div>
      <div class="scrollrail" aria-hidden="true"></div>`;
  }
  panel.querySelector('.entryfield span').textContent = e.text || (e.people ? 'Find a Person' : 'Search');
  const keys = panel.querySelector('.entrykeys');
  keys.style.display = e.keys ? '' : 'none';
  Array.from(keys.children).forEach((el,i) => el.classList.toggle('focus', i === e.key && e.focus === 'keys'));
  const recent = panel.querySelector('.erecent');
  recent.innerHTML = e.keys && !e.people && RECENT_SEARCHES.length ? `<div class="rhead">Recent</div><div class="rlist">${RECENT_SEARCHES.map((q,i) =>
    `<button class="rchip${e.focus === 'recent' && e.r === i ? ' focus' : ''}" data-go="entrychip:${i}">${esc(q)}</button>`).join('')}</div>` : '';
  if (e.people) {
    panel.querySelector('.entryvoice span').textContent = label;
    panel.querySelector('.entryvoice').classList.toggle('focus', e.focus === 'voice');
  }
  const cards = panel.querySelector('.entrycards'), viewport = cards.parentNode;
  if (panel.blank !== blank) {
    panel.blank = blank;
    viewport.querySelector('strong').hidden = !blank;
    cards.innerHTML = blank ? '<i></i>'.repeat(e.people ? 18 : 28) : X.items.map((f,i) => `<div data-go="entryposter:${i}">${posterArt(f)}</div>`).join('');
    viewport.scrollTop = 0;
    e.poster = 0;
  }
  if (!blank && cards.children.length) {
    Array.from(cards.children).forEach((card,i) => card.classList.toggle('focus', e.focus === 'posters' && i === e.poster));
    if (e.focus === 'posters') cards.children[e.poster].scrollIntoView({block:'nearest'});
  }
  const rail = panel.querySelector('.scrollrail');
  updateRail(rail, !blank && viewport.scrollHeight > viewport.clientHeight ? Math.ceil(X.items.length / 6) : 0, Math.floor(e.poster / 6), e.focus !== 'posters');
  panel.classList.toggle('listening', listening);
  if (!e.people) {
    const bar = $('#xbar');
    $('#explore').classList.add('inbar');
    const words = listening ? 'Listening…' : 'Voice';
    const lit = e.focus === 'voice' ? 'voice' : 'keyboard';
    bar.querySelectorAll('.v .cw').forEach(el => el.textContent = words);
    bar.classList.toggle('listening', listening);
    measureBar(); pillOn = lit; pillLit = true; restOn(lit);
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
  endVoice(e); delete X.entry; $('#entry')?.remove();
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
    else if (e.text && !e.people && e.keys) { rememberSearch(e.text); e.text = ''; }
    else { stopEntry(); return renderExplore(false); }
  } else if (e.focus === 'posters') {
    if (k === 'Left' && e.poster % 6 === 0) e.focus = 'keys';
    else if (k === 'OK') return holdOK(o, () => entryClick('entryposter', e.poster), () => explorePosterMenu(X.items[e.poster]));
    else if (k === 'Up' && e.poster < 6) e.focus = 'voice';
    else e.poster = clamp(e.poster + ({Right:1, Left:-1, Up:-6, Down:6}[k] || 0), 0, X.items.length - 1);
  } else if (e.focus === 'voice') {
    if (k === 'OK') return startEntryVoice();
    if (k === 'Down' || k === 'Left') { endVoice(e); e.keys = true; e.focus = 'keys'; }
  } else if (e.focus === 'recent') { // a hold on a chip (a repeated OK) asks to remove it; a press picks it
    if (k === 'OK') return o.rep ? forgetRecent(e.r) : pickRecent(e.r);
    if (k === 'Left') e.r = Math.max(0, e.r - 1);
    else if (k === 'Right') e.r = Math.min(RECENT_SEARCHES.length - 1, e.r + 1);
    else if (k === 'Up') e.focus = 'keys';
  } else {
    const i = e.key;
    if (k === 'OK') { if (o.rep && i === 37) e.text = ''; else return editEntry(entryKeys[i]); } // hold Delete: the whole query
    if (k === 'Up' && i < 6) e.focus = 'voice';
    else if (k === 'Up') e.key = i >= 36 ? (i === 36 ? 31 : 34) : i - 6;
    else if (k === 'Down' && i < 36) e.key = i < 30 ? i + 6 : i < 33 ? 36 : 37;
    else if (k === 'Down' && RECENT_SEARCHES.length) { e.focus = 'recent'; e.r = 0; }
    else if (k === 'Left' && (i === 37 || i % 6)) e.key--;
    else if (k === 'Right' && (i === 36 || (i < 36 && i % 6 !== 5))) e.key++;
    else if (k === 'Right' && !e.people && !e.text && X.items.length) e.focus = 'posters';
  }
  drawEntry();
}
function entryClick(g,a) {
  const e = X.entry;
  if (g === 'key') { e.focus = 'keys'; e.key = +a; editEntry(entryKeys[e.key]); }
  else if (g === 'entryvoice' || (g === 'xb' && +a === BAR_VOICE)) startEntryVoice();
  else if (g === 'xb' && +a === 1) { endVoice(e); openEntry('keyboard'); }
  else if (g === 'entrychip') pickRecent(+a);
  else if (g === 'entryposter') { stopEntry(); X.idx = +a; X.focus = 'grid'; renderExplore(false); openDetails(X.items[X.idx]); }
  else { stopEntry(); return false; }
  return true;
}
