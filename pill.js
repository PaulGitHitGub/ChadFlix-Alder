'use strict';
/* ===== Search's top bar (SearchActivity.attachCapsule, SearchPill: pill-anim-20261124 variant 1 "Slingshot") =====
   The magnifier's tab is one white capsule holding Keyboard | AI | Voice. Search opens with it already at rest, Keyboard lit.
   Right from Voice to Movies closes it back onto the magnifier and the pill glides to the name (the mirror, 300 ms);
   Left from Movies opens it again with the slingshot (400 ms): the left edge thrown out past the capsule's end, the
   right edge 50 ms later, the magnifier shrinking away, the black pill popping out over Voice, the icons and words after.
   About 20 floats, each moved from its live value, so a new move carries on from wherever the last one is. */
const BAR = ['avatar', 'keyboard', 'ai', 'voice', 'bell', 'settings']; // the tabs go in between from Settings → Tabs (syncTop)
const BAR_VOICE = 3;
const bez = (x1, y1, x2, y2) => t => { // cubic-bezier, y may overshoot (PathInterpolator)
  if (t <= 0) return 0; if (t >= 1) return 1;
  let u = t;
  for (let i = 0; i < 8; i++) { const x = 3 * (1 - u) * (1 - u) * u * x1 + 3 * (1 - u) * u * u * x2 + u * u * u - t, d = 3 * (1 - u) * (1 - u) * x1 + 6 * (1 - u) * u * (x2 - x1) + 3 * u * u * (1 - x2); if (Math.abs(x) < 1e-4 || !d) break; u = clamp(u - x / d, 0, 1); }
  return 3 * (1 - u) * (1 - u) * u * y1 + 3 * (1 - u) * u * u * y2 + u * u * u;
};
const EZ = { lin: t => t, fos: bez(.4, 0, .2, 1), out: bez(0, 0, .2, 1), o4: bez(.22, .9, .3, 1.16), o2: bez(.2, .9, .3, 1.1), o1: bez(.2, .9, .3, 1.05), pop: bez(.3, 1, .3, 1.35) };
const PV = { pillL: 0, pillR: 0, squash: 1, blackL: 0, blackR: 0, blackA: 0, blackS: 1, blackSy: 1, glyphA: 0, glyphS: 1,
  kIconA: 1, kIconS: 1, kWordsA: 1, kWordsX: 0, vIconA: 1, vIconS: 1, vWordsA: 1, vWordsX: 0 };
let searchSwitch = 0;
let PA = {}, pillRaf = 0, pillLit = true, pillOn = null; // pillOn: the bar item under the pill (a capsule item or a name)
const G = {}; // places, measured once per build: slot, capsule, Keyboard, Voice, names
// anim(prop, [to, delay, duration, ease, from?], ...): each call replaces that float's moves
let PILL_SLOW = 1; // a screenshot aid (the checker's mid-animation frames), as the design prototype's speed menu
function anim(prop, ...segs) { PA[prop] = segs.map(([to, delay, dur, ease, from]) => ({ to, delay: delay * PILL_SLOW, dur: dur * PILL_SLOW, ease: ease || EZ.fos, from, v0: null })); }
function startPill() {
  const t0 = performance.now();
  Object.values(PA).forEach(segs => segs.forEach(s => { if (s.t0 == null) s.t0 = t0; }));
  if (!animationsOn()) { Object.entries(PA).forEach(([k, segs]) => { PV[k] = segs[segs.length - 1].to; }); PA = {}; drawPill(); return drawHomePill(); }
  if (!pillRaf) pillRaf = requestAnimationFrame(stepPill);
}
function stepPill(now) {
  pillRaf = 0;
  for (const [k, segs] of Object.entries(PA)) {
    let done = true;
    for (const s of segs) {
      const t = now - s.t0 - s.delay;
      if (t < 0) { done = false; continue; }
      if (s.v0 == null) s.v0 = s.from != null ? s.from : PV[k];
      const p = s.dur ? Math.min(1, t / s.dur) : 1;
      PV[k] = s.v0 + (s.to - s.v0) * s.ease(p);
      if (p < 1) done = false;
    }
    if (done) delete PA[k];
  }
  drawPill(); drawHomePill();
  if (Object.keys(PA).length && ($('#xbar') || $('#hpill'))) pillRaf = requestAnimationFrame(stepPill);
}

function searchBarHtml() {
  const item = (id, ic, words) => `<div class="ci ${id}"><span class="cico">${ic}</span><span class="cw">${words}</span></div>`;
  const cap = cls => `<div class="xcap ${cls}">${item('k', ico('search', 26), 'Keyboard')}${item('ai', '', 'AI')}${item('v', micIcon(26), 'Voice')}</div>`;
  return `<div id="xbar"><div class="tb avatar" data-go="xb:0">${esc(initialOf(profileName()))}</div>
    <div id="xpw"></div><div id="xpk"></div><div id="xglyph">${SEARCH_ICON}</div>${cap('ink')}${cap('lit')}
    <div class="xhit" data-go="xb:1"></div><div class="xhit" data-go="xb:2"></div><div class="xhit" data-go="xb:3"></div>
    ${TOP.slice(2, -2).map((t, i) => `<div class="tb tab xn" data-go="xb:${i + 4}">${tabLabel(t)}</div>`).join('')}
    <div class="tb ico xbell bell" data-go="xb:${BAR.length - 2}">${BELL_ICON}${bellCount()}</div>
    <div class="tb ico xgear" data-go="xb:${BAR.length - 1}">${GEAR_ICON}${updateDot()}</div></div>`;
}
/* Places, as Home's bar: the magnifier's room and the names centred as one group; the capsule's right edge on the magnifier's */
function measureBar() {
  const bar = $('#xbar'), names = [...bar.querySelectorAll('.xn')];
  const words = [...bar.querySelectorAll('.xcap.ink .cw')].map(el => el.offsetWidth);
  const widths = [words[0] + 84, words[1] + 44, words[2] + 84], capW = widths.reduce((a,b) => a+b) + 8;
  const available = 1536 - capW - 20 * names.length;
  names.forEach(el => el.style.padding = '0 32px');
  const total = names.reduce((s, el) => s + el.offsetWidth, 0);
  const pad = Math.max(2, 32 - Math.max(0, total - available) / names.length / 2);
  names.forEach(el => el.style.padding = '0 ' + pad + 'px');
  let x = Math.max(172 + capW - 88, 960 - (88 + total + 20 * names.length) / 2);
  G.slot = { l: x, r: x + 88 }; x += 88 + 20;
  G.names = names.map(el => { el.style.left = x + 'px'; const r = { l: x, r: x + el.offsetWidth }; x += el.offsetWidth + 20; return r; });
  G.cap = { l: G.slot.r - capW, r: G.slot.r };
  let left = G.cap.l + 4;
  widths.forEach((width, i) => {
    const key = ['k','ai','v'][i];
    G[key] = { l: left, r: left + width };
    bar.querySelectorAll('.ci.' + key + ', .xhit[data-go="xb:' + (i + 1) + '"]').forEach(el => {
      el.style.left = left + 'px'; el.style.width = width + 'px';
    });
    left += width;
  });
  $('#xglyph').style.left = (G.slot.l + 44) + 'px';
}
const rectOf = id => id === 'ai' ? G.ai : id === 'keyboard' ? G.k : id === 'voice' ? G.v : G.names[BAR.indexOf(id) - 4];
const inCap = id => id === 'keyboard' || id === 'ai' || id === 'voice';
const isName = id => BAR.indexOf(id) >= 4 && id !== 'settings' && id !== 'bell';
function restOn(id) { // no motion: the capsule at rest with [id] lit, or the pill on a name
  PA = {};
  if (inCap(id)) Object.assign(PV, { pillL: G.cap.l, pillR: G.cap.r, squash: 1, blackL: rectOf(id).l, blackR: rectOf(id).r, blackA: 1, blackS: 1, blackSy: 1, glyphA: 0, glyphS: .6, kIconA: 1, kIconS: 1, kWordsA: 1, kWordsX: 0, vIconA: 1, vIconS: 1, vWordsA: 1, vWordsX: 0 });
  else Object.assign(PV, { pillL: rectOf(id).l, pillR: rectOf(id).r, squash: 1, blackA: 0, glyphA: 1, glyphS: 1, kIconA: 0, kWordsA: 0, vIconA: 0, vWordsA: 0 });
  drawPill();
}
const items = (delay, ...props) => props.forEach(([p, to, d, dur, e, from]) => anim(p, [to, delay + d, dur, e, from]));
/* From a name: the slingshot open onto [id] (400 ms) */
function openCapsule(id) {
  const T = rectOf(id), first = id === 'voice' ? 'v' : 'k', second = first === 'v' ? 'k' : 'v';
  anim('pillL', [G.cap.l, 0, 300, EZ.o4]);
  anim('pillR', [G.cap.r, 50, 250, EZ.fos]);
  anim('squash', [.92, 0, 120, EZ.out], [1, 120, 240, EZ.pop]);
  anim('glyphA', [0, 90, 110, EZ.lin]); anim('glyphS', [.6, 90, 110, EZ.out]);
  anim('blackA', [1, 150, 1, EZ.lin, 0]);
  anim('blackR', [T.r, 150, 1, EZ.lin, T.r]);
  anim('blackL', [T.l, 150, 240, EZ.o2, T.r - 48]);
  anim('blackS', [1, 150, 200, EZ.pop, .55]); anim('blackSy', [1, 0, 1]);
  items(0, [first + 'IconA', 1, 200, 90, EZ.out, 0], [first + 'IconS', 1, 200, 160, EZ.pop, .5], [first + 'WordsA', 1, 230, 100, EZ.out, 0], [first + 'WordsX', 0, 230, 140, EZ.out, first === 'v' ? -10 : 14],
    [second + 'IconA', 1, 230, 90, EZ.out, 0], [second + 'IconS', 1, 230, 160, EZ.pop, .5], [second + 'WordsA', 1, 260, 100, EZ.out, 0], [second + 'WordsX', 0, 260, 140, EZ.out, second === 'v' ? -10 : 14]);
}
/* Onto a name: the mirror, faster (300 ms); the edge on the side of travel leads and the other trails 40 ms */
function closeCapsule(id) {
  const T = rectOf(id), right = T.l > G.cap.l;
  ['kIconA', 'kWordsA', 'vIconA', 'vWordsA'].forEach(p => anim(p, [0, 0, 70, EZ.lin]));
  anim('blackA', [0, 0, 80, EZ.lin]);
  anim(right ? 'pillR' : 'pillL', [right ? T.r : T.l, 0, 240, EZ.o4]);
  anim(right ? 'pillL' : 'pillR', [right ? T.l : T.r, 40, 220, EZ.fos]);
  anim('squash', [.92, 0, 100, EZ.out], [1, 100, 200, EZ.pop]);
  anim('glyphA', [1, 110, 110, EZ.out]); anim('glyphS', [1, 110, 200, EZ.pop, .6]);
}
/* Name to name: the pill glides, its leading edge first */
function glide(id) {
  const T = rectOf(id), right = T.l > PV.pillL;
  anim(right ? 'pillR' : 'pillL', [right ? T.r : T.l, 0, 220, EZ.o1]);
  anim(right ? 'pillL' : 'pillR', [right ? T.l : T.r, 30, 220, EZ.fos]);
}
/* Keyboard ↔ Voice (190 ms): the black pill's leading edge first, 30 ms ahead, with a small squash */
function moveBlack(id) {
  const T = rectOf(id), right = T.l > PV.blackL;
  anim('blackA', [1, 0, 80, EZ.lin]); anim('blackS', [1, 0, 80, EZ.out]);
  anim(right ? 'blackR' : 'blackL', [right ? T.r : T.l, 0, 150, EZ.o1]);
  anim(right ? 'blackL' : 'blackR', [right ? T.l : T.r, 30, 150, EZ.fos]);
  anim('blackSy', [.94, 0, 70, EZ.out], [1, 70, 120, EZ.pop]);
}
function pillFocus(to) {
  const from = pillOn;
  if (to === 'avatar' || to === 'settings' || to === 'bell') { pillLit = false; anim('blackA', [0, 0, 80, EZ.lin]); return startPill(); } // hide the capsule while the avatar or gear has focus
  pillLit = true;
  if (inCap(to)) {
    if (from && isName(from)) openCapsule(to);
    else { if (PV.blackA < 1 && !inCap(from)) Object.assign(PV, { blackL: rectOf(to).l, blackR: rectOf(to).r }); moveBlack(to); }
  } else if (from && inCap(from)) closeCapsule(to);
  else glide(to);
  pillOn = to;
  startPill();
}
function drawPill() {
  const bar = $('#xbar'); if (!bar) return;
  const inset = (1 - PV.squash) * 30;
  const pw = $('#xpw');
  pw.style.cssText = `left:${PV.pillL}px;width:${Math.max(0, PV.pillR - PV.pillL)}px;top:${34 + inset}px;height:${60 - 2 * inset}px`;
  bar.classList.toggle('pill-away', !pillLit);
  const bw = Math.max(0, (PV.blackR - PV.blackL) * PV.blackS), bh = 52 * PV.blackS * PV.blackSy, bl = (PV.blackL + PV.blackR) / 2 - bw / 2, a = pillLit ? PV.blackA : 0;
  $('#xpk').style.cssText = `left:${bl}px;width:${bw}px;top:${64 - bh / 2}px;height:${bh}px;opacity:${a}`;
  const g = $('#xglyph'), cx = G.slot.l + 44;
  g.style.opacity = PV.glyphA; g.style.transform = `translate(-50%,-50%) scale(${PV.glyphS})`;
  g.classList.toggle('on', pillLit && PV.pillL < cx && PV.pillR > cx);
  bar.querySelectorAll('.xcap').forEach(c => {
    const [k, ai, v] = c.querySelectorAll('.ci');
    ai.style.opacity = PV.kWordsA;
    k.firstChild.style.cssText = `opacity:${PV.kIconA};transform:scale(${PV.kIconS})`; k.lastChild.style.cssText = `opacity:${PV.kWordsA};transform:translateX(${PV.kWordsX}px)`;
    v.firstChild.style.cssText = `opacity:${PV.vIconA};transform:scale(${PV.vIconS})`; v.lastChild.style.cssText = `opacity:${PV.vWordsA};transform:translateX(${PV.vWordsX}px)`;
  });
  // The words turn white exactly under the black pill: a second white pass clipped to it
  const lit = bar.querySelector('.xcap.lit');
  lit.style.opacity = a;
  lit.style.clipPath = `inset(${64 - bh / 2}px ${1920 - bl - bw}px ${152 - 64 - bh / 2}px ${bl}px round ${bh / 2}px)`;
  bar.querySelectorAll('.xn').forEach((el, i) => { const r = G.names[i], c = (r.l + r.r) / 2; el.classList.toggle('on', pillLit && PV.pillL < c && PV.pillR > c); });
  bar.querySelector('.avatar').classList.toggle('focus', X && X.focus === 'bar' && BAR[X.bi] === 'avatar');
  bar.querySelector('.xgear').classList.toggle('focus', X && X.focus === 'bar' && BAR[X.bi] === 'settings');
  bar.querySelector('.xbell').classList.toggle('focus', X && X.focus === 'bar' && BAR[X.bi] === 'bell');
}
/* renderExplore's hook: a new page puts the capsule at rest; a move in the bar moves the pill; the page drops 80 px under the bar */
function styleSearchBar(full) {
  const inBar = X.focus === 'bar' && !X.panel;
  $('#explore').classList.toggle('inbar', inBar);
  if (full) { measureBar(); pillOn = BAR[X.bi]; pillLit = !['avatar', 'bell', 'settings'].includes(pillOn); restOn(inCap(pillOn) || isName(pillOn) ? pillOn : 'voice'); return; }
  if (inBar && (BAR[X.bi] !== pillOn || !pillLit)) pillFocus(BAR[X.bi]);
  else drawPill();
}
function restOnSearchTab(hovered) {
  clearTimeout(searchSwitch);
  const page = X, id = BAR[X.bi];
  if (X.focus === 'bar' && isName(id)) searchSwitch = setTimeout(() => {
    if (X === page && X.focus === 'bar' && BAR[X.bi] === id && !X.panel && !SET && !CH && !DT && !PL && (!hovered || hovered.matches(':hover'))) {
      searchBarKey('OK');
      if (hovered) { H.zone = 'top'; H.top = TOP.findIndex(t => t.id === id); updateHome(); }
    }
  }, SWITCH_WAIT);
}
function searchBarKey(k) {
  const id = BAR[X.bi];
  if (k === 'Left') X.bi = Math.max(0, X.bi - 1);
  else if (k === 'Right') X.bi = Math.min(BAR.length - 1, X.bi + 1);
  else if (k === 'Down') {
    if (X.entry) { X.entry.keys = true; X.entry.focus = 'keys'; clearTimeout(searchSwitch); return drawEntry(); }
    X.focus = 'filters';
  }
  else if (k === 'Back') return closeExplore();
  else if (k === 'OK') {
    if (id === 'avatar') return openProfiles();
    if (id === 'settings') return openSettings();
    if (id === 'bell') return openCenter();
    if (id === 'ai') return askAI();
    if (inCap(id)) return openEntry(id);
    const tab = id; closeExplore(); H.tab = tab; H.row = 0; H.zone = 'rows'; homeOn = null; return buildHome(); // a page's name: that page on Home (Search's pill already went there: Home's rests on it)
  } else return;
  if (X.entry) drawEntry(); else renderExplore(false);
  restOnSearchTab();
}

/* ===== Home's bar (MainActivity.styleNav, SearchPill.moveTo): the same one white pill, on the focused name or the magnifier, else
   the open page's name, its words black. It moves with the Taffy (tab-anim-20261124 variant 1): the leading edge leaps, the
   trailing one sets off 25 ms later and catches up, the pill thinning a little; no pill while the avatar or the gear has the
   remote (a 120 ms fade). Resting on a page's name opens it (SWITCH_WAIT), so passing over names opens nothing. */
Object.assign(PV, { hL: 0, hR: 0, hS: 1, hA: 1 });
EZ.snap = bez(.2, .9, .3, 1); // no overshoot: the last name, nothing past the bar's end
const SWITCH_WAIT = 300;
let searchFocused = false;
addEventListener('blur', () => { if (searchFocused) clearTimeout(homeSwitch); });
let homeOn = null, homeLit = true, homeMids = [], homeSwitch = 0; // homeOn null: the pill rests on its place at the next style
const homeRect = el => ({ l: el.offsetLeft, r: el.offsetLeft + el.offsetWidth });
function styleHomeBar() {
  const tbs = [...$('#topbar').querySelectorAll('.tb')].slice(1, -2), rects = tbs.map(homeRect); // the magnifier and the names
  homeMids = rects.map(r => (r.l + r.r) / 2);
  const id = H.zone === 'top' ? TOP[H.top].id : H.tab, lit = id !== 'avatar' && id !== 'settings' && id !== 'bell';
  const to = lit ? id : homeOn || H.tab, T = rects[TOP.findIndex(t => t.id === to) - 1];
  if (lit !== homeLit) { homeLit = lit; anim('hA', [lit ? 1 : 0, 0, 120, EZ.lin]); }
  if (homeOn == null) { delete PA.hL; delete PA.hR; Object.assign(PV, { hL: T.l, hR: T.r, hS: 1, hA: lit ? 1 : 0 }); }
  else if (to !== homeOn) {
    const from = (PV.hL + PV.hR) / 2, c = (T.l + T.r) / 2, right = c > from;
    const names = 1 + homeMids.filter(m => m > Math.min(from, c) + 1 && m < Math.max(from, c) - 1).length, leadMs = 170 + 30 * (names - 1);
    const last = right && rects.every(r => r.r <= T.r + 1);
    anim(right ? 'hR' : 'hL', [right ? T.r : T.l, 0, leadMs, last ? EZ.snap : names > 1 ? EZ.o1 : EZ.o2]);
    anim(right ? 'hL' : 'hR', [right ? T.l : T.r, 25, leadMs - 10, EZ.fos]);
    anim('hS', [names > 1 ? .93 : .95, 0, 70, EZ.out], [1, 70, 140, EZ.pop]);
  }
  const enteringSearch = id === 'search' && !searchFocused;
  searchFocused = id === 'search';
  homeOn = to;
  if (!searchFocused) clearTimeout(homeSwitch);
  if (H.zone === 'top' && isName(id) && id !== H.tab) homeSwitch = setTimeout(() => { if (H.zone === 'top' && TOP[H.top].id === id && Trailer.home()) { H.tab = id; H.row = 0; buildHome(); } }, SWITCH_WAIT);
  drawHomePill(); startPill();
  if (enteringSearch) {
    clearTimeout(homeSwitch);
    const landsAt = Math.max(0, ...[PA.hL, PA.hR].filter(Boolean).map(([s]) => s.t0 + s.delay + s.dur));
    homeSwitch = setTimeout(() => {
      if (searchFocused && Trailer.home() && document.hasFocus()) openExplore({ mode: 'search' });
    }, Math.max(0, landsAt - performance.now()));
  }
}
function drawHomePill() {
  const pill = $('#hpill'); if (!pill) return;
  const inset = (1 - PV.hS) * 29;
  pill.style.cssText = `left:${PV.hL}px;width:${Math.max(0, PV.hR - PV.hL)}px;top:${35 + inset}px;height:${58 - 2 * inset}px;opacity:${PV.hA}`;
  $('#topbar').querySelectorAll('.tb').forEach((el, i) => { if (i >= 1 && i <= homeMids.length) el.classList.toggle('on', homeLit && PV.hL < homeMids[i - 1] && PV.hR > homeMids[i - 1]); });
}
