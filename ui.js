'use strict';
/* ===== v3 shared pieces: the app's pick list (Screen.choose), its icons, the profile ===== */
// Vector paths copied from the app's res/drawable (viewport 24).
const ICON = {
  add: 'M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z',
  check: 'M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z',
  chevDown: 'M7.41,8.59L12,13.17l4.59,-4.58L18,10l-6,6 -6,-6z',
  grip: 'M7.25,6a1.75,1.75 0,1 0,3.5 0a1.75,1.75 0,1 0,-3.5 0zM13.25,6a1.75,1.75 0,1 0,3.5 0a1.75,1.75 0,1 0,-3.5 0zM7.25,12a1.75,1.75 0,1 0,3.5 0a1.75,1.75 0,1 0,-3.5 0zM13.25,12a1.75,1.75 0,1 0,3.5 0a1.75,1.75 0,1 0,-3.5 0zM7.25,18a1.75,1.75 0,1 0,3.5 0a1.75,1.75 0,1 0,-3.5 0zM13.25,18a1.75,1.75 0,1 0,3.5 0a1.75,1.75 0,1 0,-3.5 0z',
  home: 'M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z',
  info: 'M11,7h2v2h-2zM11,11h2v6h-2zM12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM12,20c-4.41,0 -8,-3.59 -8,-8s3.59,-8 8,-8 8,3.59 8,8 -3.59,8 -8,8z',
  language: 'M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM18.92,8h-2.95c-0.32,-1.25 -0.78,-2.45 -1.38,-3.56 1.84,0.63 3.37,1.91 4.33,3.56zM12,4.04c0.83,1.2 1.48,2.53 1.91,3.96h-3.82c0.43,-1.43 1.08,-2.76 1.91,-3.96zM4.26,14C4.1,13.36 4,12.69 4,12s0.1,-1.36 0.26,-2h3.38c-0.08,0.66 -0.14,1.32 -0.14,2 0,0.68 0.06,1.34 0.14,2L4.26,14zM5.08,16h2.95c0.32,1.25 0.78,2.45 1.38,3.56 -1.84,-0.63 -3.37,-1.9 -4.33,-3.56zM8.03,8L5.08,8c0.96,-1.66 2.49,-2.93 4.33,-3.56C8.81,5.55 8.35,6.75 8.03,8zM12,19.96c-0.83,-1.2 -1.48,-2.53 -1.91,-3.96h3.82c-0.43,1.43 -1.08,2.76 -1.91,3.96zM14.34,14L9.66,14c-0.09,-0.66 -0.16,-1.32 -0.16,-2 0,-0.68 0.07,-1.35 0.16,-2h4.68c0.09,0.65 0.16,1.32 0.16,2 0,0.68 -0.07,1.34 -0.16,2zM14.59,19.56c0.6,-1.11 1.06,-2.31 1.38,-3.56h2.95c-0.96,1.65 -2.49,2.93 -4.33,3.56zM16.36,14c0.08,-0.66 0.14,-1.32 0.14,-2 0,-0.68 -0.06,-1.34 -0.14,-2h3.38c0.16,0.64 0.26,1.31 0.26,2s-0.1,1.36 -0.26,2h-3.38z',
  layers: 'M11.99,18.54l-7.37,-5.73L3,14.07l9,7 9,-7 -1.63,-1.27zM12,16l7.36,-5.73L21,9l-9,-7 -9,7 1.63,1.27L12,16zM12,4.53L17.74,9 12,13.47 6.26,9 12,4.53z',
  heart: 'M12,21 C10,19 2,14 2,8.5 C2,3 8.3,1.6 12,6 C15.7,1.6 22,3 22,8.5 C22,14 14,19 12,21 Z',
  star: 'M12,2 L15,8.5 22,9.4 16.9,14.3 18.2,21.4 12,18 5.8,21.4 7.1,14.3 2,9.4 9,8.5 Z',
  lock: 'M18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10C20,8.9 19.1,8 18,8zM9,6c0,-1.66 1.34,-3 3,-3s3,1.34 3,3v2H9V6z',
  next: 'M4,4v16l12,-8zM18,4h2v16h-2z',
  pause: 'M6,19h4V5H6v14zM14,5v14h4V5h-4z',
  person: 'M12,6c1.1,0 2,0.9 2,2s-0.9,2 -2,2 -2,-0.9 -2,-2 0.9,-2 2,-2m0,10c2.7,0 5.8,1.29 6,2L6,18c0.23,-0.72 3.31,-2 6,-2m0,-12C9.79,4 8,5.79 8,8s1.79,4 4,4 4,-1.79 4,-4 -1.79,-4 -4,-4zM12,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z',
  play: 'M8,5v14l11,-7z',
  settings: 'M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z',
  subtitles: 'M20,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2zM20,18H4V6h16v12zM6,10h2v2H6zM6,14h8v2H6zM16,14h2v2h-2zM10,10h8v2h-8z',
  tv: 'M21,3H3c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h5v2h8v-2h5c1.1,0 1.99,-0.9 1.99,-2L23,5c0,-1.1 -0.9,-2 -2,-2zM21,17H3V5h18v12z',
  search: 'M10.8,2.8a8,8 0,1 0,0 16a8,8 0,0 0,0 -16zM10.8,5a5.8,5.8 0,1 1,0 11.6a5.8,5.8 0,0 1,0 -11.6zM16.7,15.2l5.1,5.1l-1.5,1.5l-5.1,-5.1z',
};
const ico = (name, s) => svg(s, s, '0 0 24 24', `<path d="${ICON[name]}"/>`);
// ic_mic is a stroked drawing in the app
const micIcon = s => svg(s, s, '0 0 24 24', '<path d="M12,2a4,4 0,0 0,-4 4v6a4,4 0,0 0,8 0V6a4,4 0,0 0,-4 -4z M5,11a7,7 0,0 0,14 0 M12,18v4 M8,22h8" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>');

// Made-up profiles (no real account data)
const PROFILE_COLORS = ['#D2692B', '#2E9A62', '#3D76D6', '#8B5FD1', '#CE4C76']; // Jewel (owner 2026-12-17): orange, green, blue, violet, rose
const OLD_PROFILE_COLORS = ['#F3D9B1', '#C98E6A', '#8FA39A', '#A6A2BD', '#D3A66B']; // the pastels before, slot for slot
const PROFILE_STORE = 'chadflix-demo-profiles';
const PROFILES = [
  { name: 'Dana', color: PROFILE_COLORS[0], last: FILMS[1]?.id },
  { name: 'Sam', color: PROFILE_COLORS[1], last: SHOWS[0]?.id },
  { name: 'Kids', color: PROFILE_COLORS[2], last: FILMS.find(f => f.g.includes('Family'))?.id },
];
try {
  const saved = JSON.parse(localStorage.getItem(PROFILE_STORE));
  if (Array.isArray(saved)) saved.forEach(p => { const at = OLD_PROFILE_COLORS.indexOf(p?.color); if (at >= 0) p.color = PROFILE_COLORS[at]; });
  if (Array.isArray(saved) && saved.length && saved.every(p => p && typeof p.name === 'string' &&
    PROFILE_COLORS.includes(p.color) && (p.pin == null || (typeof p.pin === 'string' && /^\d{4}$/.test(p.pin))))) {
    PROFILES.splice(0, PROFILES.length, ...saved);
  }
} catch {}
function saveProfiles() {
  try { localStorage.setItem(PROFILE_STORE, JSON.stringify(PROFILES)); } catch {}
}
let PROFILE = 0;
const profileName = () => PROFILES[PROFILE].name;
const clockNow = () => new Date().toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });
const animationsOn = () => !document.documentElement.classList.contains('instant') && !matchMedia('(prefers-reduced-motion: reduce)').matches;

const scrollPill = '<div class="cbar scroll-pill" aria-hidden="true" hidden><i></i></div>';
function updateScrollPill(pill, visible, total, offset) {
  pill.hidden = !visible || total <= visible;
  if (pill.hidden) return;
  pill.style.setProperty('--thumb-size', `${100 * visible / total}%`);
  pill.style.setProperty('--thumb-position', `${100 * clamp(offset / (total - visible), 0, 1)}%`);
}
function scrollRow(offset, top, rowHeight, viewport, total) {
  return clamp(top < offset ? top : Math.max(offset, top + rowHeight - viewport), 0, Math.max(0, total - viewport));
}

/* ===== The pick list (Screen.choose): a title, rows, a tick on the chosen ones; centred, or hanging under a pill ===== */
// o: { title, items, message, checked (index), ticks (i => bool), focus, w (px), fit (size to options), x, y (px: hangs from there), stay (stays open on a pick),
//      mark (i => html before the words), pick (i), back (), left (), right (i => fn|null), header (centred title),
//      html (i => the words as html, or null), rule (i => a rule above row i), dim (i => a quiet row, TEXT_2 until focused) }
let CH = null;
function choose(o) {
  const ticked = i => o.ticks ? o.ticks(i) : i === o.checked;
  CH = Object.assign({ header: o.x == null && !o.message, i: o.focus != null ? o.focus : Math.max(0, o.checked == null ? 0 : o.checked), off: 0, ticked }, o);
  renderChoose();
}
function closeChoose() { CH = null; renderChoose(); }
function chooseText(title, initial, done, secret = false) {
  CH = { text: true };
  $('#menu').innerHTML = `<div class="chdim deep" data-go="chd"></div>
    <form class="a choose chtext${secret ? ' chsecret' : ''}" role="dialog" aria-modal="true" aria-label="${esc(title)}">
      <label for="choose-text">${esc(title)}</label>
      <input class="chfield" id="choose-text" type="${secret ? 'password' : 'text'}" autocomplete="off">
      <div><button type="button">Cancel</button><button type="submit">OK</button></div>
    </form>`;
  const form = $('.chtext'), [field, cancel] = form.elements;
  cancel.onclick = closeChoose;
  form.onsubmit = e => { e.preventDefault(); const name = field.value.trim(); closeChoose(); done(name); };
  field.value = initial;
  field.focus();
}
const CH_ROW = 88; // a row 40 dp high and 4 dp apart
function renderChoose() {
  const m = $('#menu');
  if (!CH) { m.innerHTML = ''; return; }
  const o = CH, w = o.fit ? 'max-content' : `${o.w || (o.items.length > 8 ? 512 : 552)}px`;
  const head = 44 + (o.header ? 64 : 62) + (o.message ? 40 * Math.ceil(o.message.length / 46) : 0);
  const room = Math.max(CH_ROW * 3, 1080 * (o.maxHeight || 0.80) / uiFactor() - head - 24);
  // centred; beside a pill, centred top to bottom (Sort); or hanging under a pill (All Activity's lists)
  const pos = o.x == null ? 'left:50%;top:50%;transform:translate(-50%,-50%)' : o.y == null ? `left:${o.x}px;top:50%;transform:translateY(-50%)` : `left:${o.x}px;top:${o.y}px`;
  m.innerHTML = `<div class="chdim${o.x == null ? ' deep' : ''}" data-go="chd"></div><div class="a choose${o.fit ? ' chfit' : ''}" style="${pos};width:${w}">
    <div class="chtitle${o.header ? ' header' : ''}">${o.episode && o.title !== o.episode ? '<span>' + esc(o.title.slice(0, -o.episode.length - 3)) + '</span> · ' + esc(o.episode) : esc(o.title)}${o.message ? `<div class="chmsg">${esc(o.message)}</div>` : ''}</div>
    <div class="chviewport"><div class="chlist" style="max-height:${Math.floor(room / CH_ROW) * CH_ROW}px"><div class="chin">${o.items.map((t, i) =>
      `${o.rule && o.rule(i) ? '<div class="chrule"></div>' : ''}<div class="chrow${o.ticked(i) ? ' set' : ''}${o.dim && o.dim(i) ? ' dim' : ''}${i === o.i ? ' focus' : ''}" data-go="ch:${i}">${o.mark ? o.mark(i) : ''}<span>${(o.html && o.html(i)) || esc(t)}</span>${o.ticked(i) ? ico('check', 32) : ''}</div>`).join('')}</div>
    </div>${scrollPill}</div></div>`;
  if (o.phone) {
    const box = m.querySelector('.choose');
    box.classList.add('chphone');
    box.querySelector('.chtitle').insertAdjacentHTML('beforeend',
      `<img src="${esc(o.phone.image)}" alt="QR code for MDBList preferences"><div class="churl">${esc(o.phone.url)}</div>`);
    box.querySelectorAll('.chrow').forEach((row, i) => row.classList.add(i === 1 ? 'settings-pill' : 'pfchip'));
  }
  const list = m.querySelector('.chlist'), row = list.querySelector('.chrow.focus');
  const pill = m.querySelector('.scroll-pill');
  list.scrollTop = row ? scrollRow(o.off, row.offsetTop, row.offsetHeight, list.clientHeight, list.scrollHeight) : 0;
  const sync = () => {
    o.off = list.scrollTop;
    updateScrollPill(pill, list.clientHeight, list.scrollHeight, o.off);
  };
  list.onscroll = sync;
  sync();
}
function chooseKey(k, ko = {}) {
  const o = CH;
  if (k === 'OK' && ko.rep) return; // the OK held to open a menu doesn't pick in it
  if (o.text) {
    const form = $('.chtext'), [field, cancel, ok] = form.elements, at = document.activeElement;
    if (k === 'Back') closeChoose();
    else if (k === 'OK') { if (at === cancel) closeChoose(); else form.requestSubmit(); }
    else if (k === 'Up') field.focus();
    else if (k === 'Down' && at === field) ok.focus();
    else if (k === 'Left' && at === ok) cancel.focus();
    else if (k === 'Right' && at === cancel) ok.focus();
    return;
  }
  if (o.flip && (k === 'Left' || k === 'Right')) { if (!ko.rep) o.flip(o.i, k); return renderChoose(); }
  const previous = o.i;
  if (k === 'Up' || (o.phone && k === 'Left')) o.i = Math.max(0, o.i - 1);
  else if (k === 'Down' || (o.phone && k === 'Right')) o.i = Math.min(o.items.length - 1, o.i + 1);
  else if (k === 'Left' && o.left) { closeChoose(); o.left(); return; }
  else if (k === 'Right' && o.right) { const act = o.right(o.i); if (act) { closeChoose(); act(); } return; }
  else if (k === 'Back') { closeChoose(); if (o.back) o.back(); return; }
  else if (k === 'OK') {
    if (!o.stay) closeChoose();
    o.pick(o.i);
    if (CH === o) renderChoose();
    return;
  } else return;
  if (previous !== o.i) o.move?.();
  renderChoose();
}
function chooseClick(g, a) {
  if (g === 'chd') return press('Back');
  if (g === 'flip' && CH.flip) { CH.i = +a; return press('Right'); }
  if (g === 'ch') { CH.i = +a; press('OK'); }
}
