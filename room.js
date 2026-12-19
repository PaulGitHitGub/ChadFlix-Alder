'use strict';
/* ===== Watch Party (.28), as the app's look-only demo build walks it (RoomDemo.kt, RoomPlayDemo.kt): nothing here talks to a network.
   Host: Watch Party on a film's title page → Host a Watch Party! → Choose a Source → Use This Source? → Checking Source… → Creating Room… →
   the lobby, where friends join, check their copy and press Ready → Start for Everyone → 10 … 1 → the film plays in the room.
   Guest: Join Room (first in Quick Settings, and Settings → Profile & Add-ons) → a code → Joining Room… → the lobby → Ready → the film.
   0000 Room Unavailable, 1111 Invite Expired, 2222 Room Full, 3333 You Were Removed, 6666 Too Many Tries; any other code joins. ===== */
const RP_POOL = ['Maya', 'Alex', 'Sam', 'Priya', 'Jordan', 'Riley'];
const RP_EMOJI = [['like', 'Like'], ['love', 'Love'], ['laugh', 'Laugh'], ['surprised', 'Surprised'], ['sad', 'Sad'], ['applause', 'Applause']];
const RP_LINES = ['This part gets me every time', 'the music!!', "ok who's getting snacks", 'Wait, what did he just say?'];
const RP_ICON = {
  react: 'M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2zM12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM15.5,11c0.83,0 1.5,-0.67 1.5,-1.5S16.33,8 15.5,8 14,8.67 14,9.5s0.67,1.5 1.5,1.5zM8.5,11c0.83,0 1.5,-0.67 1.5,-1.5S9.33,8 8.5,8 7,8.67 7,9.5 7.67,11 8.5,11zM12,17.5c2.33,0 4.31,-1.46 5.11,-3.5H6.89c0.8,2.04 2.78,3.5 5.11,3.5z',
  chat: 'M20,2H4c-1.1,0 -2,0.9 -2,2v18l4,-4h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM20,16H5.17L4,17.17V4h16v12zM7,9h10v2H7zM7,12h7v2H7zM7,6h10v2H7z',
  people: 'M16,11c1.66,0 2.99,-1.34 2.99,-3S17.66,5 16,5s-3,1.34 -3,3 1.34,3 3,3zM8,11c1.66,0 2.99,-1.34 2.99,-3S9.66,5 8,5 5,6.34 5,8s1.34,3 3,3zM8,13c-2.33,0 -7,1.17 -7,3.5V19h14v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5zM16,13c-0.29,0 -0.62,0.02 -0.97,0.05 1.16,0.84 1.97,1.97 1.97,3.45V19h6v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5z',
};
Object.assign(ICON, RP_ICON);
let RM = null; // the room's own screens: Join Room, Joining Room…, the lobby and its countdown
let RC = null; // a room card over any screen (Host a Watch Party!, Use This Source?, Leave Room?, the join answers)
let ROOM_NEXT = null; // the room the next player opens in (takeRoom)
let RSPEED = 1; // the scripts' pace; the checks run them faster
let roomRuns = 0;

const rFace = (name, color, cls = '') => `<i class="rf ${cls}" style="--c:${color}">${esc(initialOf(name))}</i>`;
const rPill = (label, go, cls = '') => `<div class="rpill ${cls}" data-go="${go}">${esc(label)}</div>`;
const myProfile = () => PROFILES[PROFILE];
const roomMount = (id, cls = '') => {
  let el = document.getElementById(id);
  if (!el) { el = document.createElement('div'); el.id = id; el.className = cls; $('#menu').before(el); }
  return el;
};
function hideParty() { const el = $('#party'); if (!el) return; el.classList.add('hidden'); el.innerHTML = ''; delete el.dataset.film; }
function spinDelay(ms) { return `animation-delay:-${Date.now() % ms}ms`; } // a redraw keeps a turning ring where it was

/* ===== The room's cards (roomCard, RoomCards.kt): a title, words, and pills in a row; the first starts focused, Back is the named one ===== */
function roomCard(o) { RC = Object.assign({ i: 0, zone: 'btns' }, o); renderCard(); }
function closeCard() { RC = null; renderCard(); }
function renderCard() {
  const el = roomMount('rcard');
  if (!RC) { el.innerHTML = ''; return; }
  const o = RC, chip = o.chip ? `<div class="rhchip${o.zone === 'chip' ? ' focus' : ''}" data-go="rc:chip">${rFace(o.chip.name, o.chip.color)}<span>${esc(o.chip.label)} <b>${esc(o.chip.name)}</b></span>${o.chip.more ? chevDown(22) : ''}</div>` : '';
  el.innerHTML = `<div class="chdim deep" data-go="rc:dim"></div><div class="a rcardbox">${o.spinner ? `<i class="rspin" style="${spinDelay(1100)}"></i>` : ''}<h2>${esc(o.title)}</h2>${chip}
    ${o.msg ? `<p>${esc(o.msg)}</p>` : ''}<div class="rbtns">${o.buttons.map(([label], i) => rPill(label, `rc:b:${i}`, o.zone === 'btns' && i === o.i ? 'focus' : '')).join('')}</div></div>`;
}
function cardKey(k) {
  const o = RC;
  if (k === 'Back') { closeCard(); return (o.back || (() => {}))(); }
  if (o.zone === 'chip') {
    if (k === 'Down') o.zone = 'btns';
    else if (k === 'OK') return hostPicker();
  } else if (k === 'Left' || k === 'Right') o.i = clamp(o.i + (k === 'Left' ? -1 : 1), 0, o.buttons.length - 1);
  else if (k === 'Up' && o.chip) o.zone = 'chip';
  else if (k === 'OK') { closeCard(); return o.buttons[o.i][1](); }
  renderCard();
}
function cardClick(a, b) {
  if (a === 'dim') return cardKey('Back');
  if (a === 'chip') { RC.zone = 'chip'; renderCard(); return hostPicker(); }
  if (a === 'b') { RC.zone = 'btns'; RC.i = +b; cardKey('OK'); }
}
/* The host chip's drop-down: the profiles, each with its circle; the pick hosts the room (the app's own profile stays) */
function hostPicker() {
  const o = RC, box = $('#rcard .rhchip').getBoundingClientRect(), tv = $('#tv').getBoundingClientRect(), s = tv.width / 1920;
  choose({ title: 'Hosting as', items: PROFILES.map(p => p.name), checked: PROFILES.indexOf(o.chip.profile), w: 364, x: (box.left - tv.left) / s, y: (box.bottom - tv.top) / s + 12,
    mark: i => rFace(PROFILES[i].name, PROFILES[i].color, 'mark'), pick: i => { const p = PROFILES[i]; Object.assign(o.chip, { profile: p, name: p.name, color: p.color }); renderCard(); } });
}

/* ===== Host: the title page's Watch Party ===== */
function hostParty(f) {
  const me = myProfile();
  roomCard({ title: 'Host a Watch Party!', chip: { label: 'Hosting as', profile: me, name: me.name, color: me.color, more: PROFILES.length > 1 },
    buttons: [['Choose a Source', () => chooseSource(f, RC_LAST.chip.profile)], ['Cancel', () => {}]] });
  RC_LAST = RC;
}
let RC_LAST = null;
function chooseSource(f, host, focus) {
  openStreams(f, null, i => { // Use This Source? over the list, which stays
    chooseSource(f, host, i);
    roomCard({ title: 'Use This Source?', msg: 'Playback starts at the beginning.', buttons: [['Use Source', () => createRoom(f, host, i)], ['Cancel', () => {}]] });
  }, () => updateDetails());
  $('#streams .sttitle').innerHTML = '<div>Choose a Source</div>'; // FilePick: the list in pick mode
  if (focus != null) { ST.focus = Math.max(0, ST.rows.indexOf(SOURCES[focus])); focusStream(); }
}
function createRoom(f, host, src) {
  const run = ++roomRuns, live = () => run === roomRuns && ST;
  const cancel = () => { roomRuns++; };
  roomCard({ title: 'Checking Source…', spinner: true, buttons: [['Cancel', cancel]], back: cancel });
  setTimeout(() => {
    if (!live()) return;
    roomCard({ title: 'Creating Room…', spinner: true, buttons: [['Cancel', cancel]], back: cancel });
    setTimeout(() => { if (live()) { closeCard(); streamsKey('Back'); openLobby(f, true, host, src); } }, 1500 * RSPEED);
  }, 1500 * RSPEED);
}

/* ===== The lobby (LobbyScreen.kt): the title, how many are Ready, the buttons for who you are, six places; the countdown over the art ===== */
function roomMovie(f, src) {
  const s = SOURCES[src];
  return { f, cert: f.cert, facts: [String(f.y), f.g[0], f.rt, s && `${s.q} ${s.type}`, s?.hdr].filter(Boolean) };
}
function others(color) { return PROFILE_COLORS.filter(c => c !== color); }
function person(n, status, host = false) {
  const pool = RP_POOL.filter(p => p.toLowerCase() !== myProfile().name.toLowerCase()), colors = others(RM.me.color);
  return { id: 'p' + n, name: pool[n], color: colors[n % colors.length], status, host };
}
function stashSettings() { // Join Room is reached from Settings: the room's screens take over until it's left, then Settings is back on its row
  if (!SET) return null;
  const s = SET; SET = null; $('#settings').classList.add('hidden');
  return s;
}
function restoreSettings(s) { if (!s) return; SET = s; $('#settings').classList.remove('hidden'); renderSettings(); }
function openLobby(f, host, profile, src, from = {}) {
  const me = profile || myProfile();
  RM = Object.assign({ view: 'lobby', run: ++roomRuns, host, movie: roomMovie(f, src), src, me: { id: 'me', name: me.name, color: me.color, you: true, host, status: host ? 'ready' : 'joined' },
    seats: [], zone: 'pills', i: 0, seconds: 0, cancelled: false, matching: !host, code: '5163', hint: false }, from);
  RM.seats = host ? [RM.me] : [person(0, 'ready', true), RM.me, person(1, 'file'), person(2, 'ready')];
  renderLobby();
  if (host) hostScript(); else guestScript();
}
const rAfter = (ms, fn) => { const run = RM?.run; setTimeout(() => { if (RM && RM.run === run) fn(); }, ms * RSPEED); };
function setSeat(id, status) { const s = RM.seats.find(x => x.id === id); if (s) { s.status = status; renderLobby(); } }
function hostScript() { // RoomDemo.openRoom: each person joins, checks the file and presses Ready; the fourth has a copy ready and never presses Ready
  const script = (n, join, check, ready) => {
    rAfter(join, () => { if (RM.seats.length < 6) { RM.seats.push(person(n, 'joined')); renderLobby(); } });
    rAfter(check, () => setSeat('p' + n, 'checking'));
    rAfter(ready, () => setSeat('p' + n, 'file'));
    rAfter(ready + 1000, () => setSeat('p' + n, 'ready'));
  };
  script(1, 2000, 3500, 5000); script(2, 4000, 5000, 7000);
  rAfter(6000, () => { RM.seats.push(person(3, 'joined')); renderLobby(); });
  rAfter(7000, () => setSeat('p3', 'checking'));
  rAfter(9000, () => setSeat('p3', 'file'));
}
function guestScript() { // RoomDemo.enter: Joined, Checking Source…, Source Ready, then the lobby: press Ready
  rAfter(1500, () => setSeat('me', 'checking'));
  rAfter(3500, () => setSeat('me', 'file'));
  rAfter(6000, () => { RM.matching = false; RM.zone = 'pills'; RM.i = 0; setSeat('p1', 'ready'); });
}
const SEAT_WORD = { joined: 'Joined', checking: 'Checking Source…', file: 'Source Ready', ready: 'Ready' };
const seatWord = s => s.host && s.status === 'ready' ? 'Host' : SEAT_WORD[s.status];
function lobbySpecs() {
  const r = RM, me = r.me;
  if (r.matching) return [];
  if (r.host) {
    const block = !r.seats.some(s => !s.host && s.status === 'ready');
    return [['start', 'Start for Everyone', block], ['change', 'Choose Another Source', false], ['leave', 'Leave Room', false]];
  }
  const ready = me.status === 'ready';
  return [['ready', ready ? 'Not Ready' : 'Ready', r.seconds > 0 || (me.status !== 'file' && !ready)], ['leave', 'Leave Room', false]];
}
const focusableSeats = () => RM.seats.map((s, i) => (!s.you ? i : -1)).filter(i => i >= 0);
function lobbyStatus() {
  const r = RM, me = r.me, guests = r.seats.filter(s => !s.host);
  if (r.matching) return '';
  if (r.host) return !guests.length ? 'Waiting for someone to join.' : guests.every(s => s.status === 'ready') ? 'Everyone is ready.' : '';
  return me.status === 'ready' ? 'Waiting for the host to start.' : me.status === 'file' ? 'Press Ready when you’re set.' : 'Checking Source…';
}
function renderLobby() {
  const el = roomMount('party', 'screen'), r = RM;
  if (!r || r.view !== 'lobby') return;
  el.className = 'screen lobby' + (r.seconds > 0 ? ' counting' : '');
  const f = r.movie.f, specs = lobbySpecs();
  if (r.zone === 'pills') r.i = clamp(r.i, 0, Math.max(0, specs.length - 1));
  const head = r.matching ? { checking: 'Checking Source…', file: 'Source Ready', ready: 'Source Ready' }[r.me.status] || 'Joined' : `${r.seats.filter(s => s.status === 'ready').length} of ${r.seats.length} Ready`;
  const status = lobbyStatus(), left = durOf(f);
  const ends = r.matching || !left ? '' : `<span class="rends">${status ? '<i> • </i>' : ''}Ends at <b>${endsAt(left / 60000)}</b></span>`;
  const seat = (s, i) => {
    if (!s) return `<div class="rseat open"><i class="rf empty">+</i><b>Open Seat</b><span>&nbsp;</span><small></small></div>`;
    const ring = { joined: 'joined', checking: 'checking', file: 'file', ready: 'ready' }[s.status];
    const role = [s.host && s.status !== 'ready' && 'Host', s.you && 'You'].filter(Boolean).join(' · ');
    return `<div class="rseat${r.zone === 'seats' && r.i === i ? ' focus' : ''}" data-go="rl:seat:${i}"><i class="rf big ring-${ring}" style="--c:${s.color};${ring === 'checking' ? spinDelay(1100) : ''}">${esc(initialOf(s.name))}${ring === 'ready' ? `<s class="rtick">${tick(26)}</s>` : ''}</i><b>${esc(s.name)}</b><span>${esc(seatWord(s))}</span><small>${esc(role)}</small></div>`;
  };
  if (el.dataset.film !== String(f.id)) { // the art, the frosted art and the title: drawn once, so nothing reloads under the count
    el.dataset.film = f.id;
    el.innerHTML = `<img class="rbg" src="${IMG('w1280', f.back)}" alt=""><img class="rblur" src="${IMG('w300', f.back)}" alt=""><div class="rscrim"></div><div class="rveil"></div>
      <div class="rpage"><div class="rlogo${f.logo ? '' : ' text'}"><div class="ttl">${esc(f.t)}</div>${f.logo ? `<img src="${IMG('w500', f.logo)}" alt="${esc(f.t)}" onerror="this.parentNode.classList.add('text')">` : ''}</div><div class="rwords"></div></div>
      <div class="rdigit"></div><div class="rhint rpill" data-go="rl:stop"></div>`;
  }
  const digit = el.querySelector('.rdigit');
  if (digit.dataset.n !== String(r.seconds)) { digit.dataset.n = r.seconds; digit.innerHTML = r.seconds ? `<b>${r.seconds}</b>` : ''; }
  const hint = el.querySelector('.rhint');
  hint.textContent = r.host ? 'Cancel' : 'Not Ready'; hint.classList.toggle('on', !!r.hint); hint.classList.toggle('focus', !!r.hint);
  el.querySelector('.rwords').innerHTML = `
      <div class="rfacts">${r.movie.cert ? `<span class="cert">${esc(r.movie.cert)}</span>${DOT}` : ''}${esc(r.movie.facts.join(DOT))}</div>
      <div class="rlhead${r.matching ? ' matching' : ''}"><div class="rcount">${esc(head)}</div>${status || ends ? `<div class="rstatus">${status ? `<span>${esc(status)}</span>` : ''}${ends}</div>` : ''}</div>
      <div class="rpills">${specs.map(([key, label, off], i) => rPill(label, `rl:pill:${i}`, `${i === 0 ? 'first' : ''}${off ? ' off' : ''}${r.zone === 'pills' && r.i === i ? ' focus' : ''}`)).join('')}</div>
      ${r.host && !r.matching ? `<div class="rcode">Room Code<b>${r.code}</b></div>` : ''}
      <div class="rseats">${Array.from({ length: 6 }, (_, i) => seat(r.seats[i], i)).join('')}</div>
      ${r.cancelled ? '<div class="rnote"><b>Start Cancelled</b><span>Waiting for everyone to be ready.</span></div>' : ''}`;
  el.classList.remove('hidden');
}
function closeRoom(back = true) { // the room is left: the screen that opened it, on the control that did
  const r = RM; if (!r) return;
  RM = null; roomRuns++;
  hideParty();
  if (back && DT && r.host) { DT.zone = 'acts'; DT.i = Math.max(0, DT.acts.indexOf('Watch Party')); updateDetails(); }
  restoreSettings(r.set);
}
function askLeaveLobby() {
  const r = RM, guests = r.seats.some(s => !s.host), leave = () => closeRoom();
  if (!r.host) return roomCard({ title: 'Leave Room?', msg: 'Everyone else can stay in the room.', buttons: [['Stay', () => {}], ['Leave Room', leave]] });
  if (!guests) return roomCard({ title: 'Leave Room?', buttons: [['Stay', () => {}], ['Leave Room', leave]] });
  roomCard({ title: 'Leave Room?', msg: 'After 30 seconds, the longest-joined guest still here will host.', buttons: [['Stay', () => {}], ['Leave, Keep It Going', leave], ['End for Everyone', leave]] });
}
function countdown() {
  const r = RM, tick = r.tick = (r.tick || 0) + 1;
  r.seconds = 10; r.cancelled = false; r.hint = false; renderLobby();
  for (let i = 1; i <= 10; i++) rAfter(i * 1000, () => { if (r.tick !== tick) return; r.seconds = 10 - i; if (i === 10) playRoom(); else renderLobby(); });
}
function stopCountdown(ask = false) {
  const r = RM; r.tick++; r.seconds = 0; r.cancelled = true; r.hint = false;
  if (!r.host) r.me.status = 'file';
  r.zone = 'pills'; r.i = 0;
  renderLobby();
  rAfter(4000, () => { r.cancelled = false; renderLobby(); });
  if (ask) askLeaveLobby();
}
function lobbyKey(k, o) {
  const r = RM;
  if (r.seconds > 0) { // the count holds the screen: a key wakes Cancel (Not Ready) for 4 s, OK on it stops the start; Back stops, then asks
    if (k === 'Back') return stopCountdown(true);
    if (k === 'OK' && r.hint) return stopCountdown();
    r.hint = true; clearTimeout(r.hintT); r.hintT = setTimeout(() => { if (RM === r) { r.hint = false; renderLobby(); } }, 4000);
    return renderLobby();
  }
  if (k === 'Back') return askLeaveLobby();
  const specs = lobbySpecs(), seats = focusableSeats();
  if (r.matching) return;
  if (r.zone === 'pills') {
    if (k === 'Left' || k === 'Right') r.i = clamp(r.i + (k === 'Left' ? -1 : 1), 0, specs.length - 1);
    else if (k === 'Down' && seats.length) { r.zone = 'seats'; r.i = seats[0]; }
    else if (k === 'OK' && !o.rep) {
      const [key, , off] = specs[r.i];
      if (off) return;
      if (key === 'leave') return askLeaveLobby();
      if (key === 'start') return countdown();
      if (key === 'ready') {
        r.me.status = r.me.status === 'ready' ? 'file' : 'ready';
        if (r.me.status === 'ready') rAfter(3000, () => { if (r.seats.every(s => s.status === 'ready') && !r.seconds) countdown(); });
      }
    } else return;
  } else {
    const at = seats.indexOf(r.i);
    if (k === 'Left' || k === 'Right') r.i = seats[clamp(at + (k === 'Left' ? -1 : 1), 0, seats.length - 1)];
    else if (k === 'Up') { r.zone = 'pills'; r.i = 0; }
    else if (k === 'OK') return personMenu(r.seats[r.i]);
    else return;
  }
  renderLobby();
}
function personMenu(s) { // OK on a circle: Mute on this TV, and for the host Remove (the room code changes)
  const r = RM, items = ['Mute', ...(r.host && !s.host ? ['Remove'] : [])];
  choose({ title: s.name, message: s.status === 'file' ? `${s.name} hasn’t pressed Ready.` : seatWord(s), items, fit: true, pick: i => {
    if (!i) return toast(`${s.name} Is Muted on This TV`);
    roomCard({ title: `Remove ${s.name}?`, msg: 'The room code will change.', buttons: [['Cancel', () => {}], ['Remove', () => {
      r.seats = r.seats.filter(x => x !== s); r.code = ['4829', '7305', '1642', '9058'][(r.removed = (r.removed || 0) + 1) % 4];
      r.zone = 'pills'; r.i = 0; renderLobby();
    }]] });
  } });
}
/* 0: the player opens on the room's movie as Play does, from the beginning, in the lobby's role */
function playRoom() {
  const r = RM;
  ROOM_NEXT = { host: r.host, run: ++roomRuns, set: r.set, me: r.me, code: r.code,
    viewers: r.seats.filter(s => s.status === 'ready' || s.you).map(s => ({ ...s, host: s.host })), chat: [], rx: [], panel: null, notice: null, corner: 'bl' };
  RM = null;
  hideParty();
  const f = r.movie.f;
  delete RESUME[f.id];
  openPlayer(f, null, 0, r.src ?? firstSource(null));
}

/* ===== Join Room (JoinRoomScreen.kt): a four-digit code on a number pad, Joining Room…, then the lobby or a card that says why not ===== */
const PAD_KEYS = ['1', '2', '3', '4', '5', '6', '7', '8', '9', 'Clear', '0', 'Delete'];
function openJoin() {
  const set = stashSettings();
  RM = { view: 'join', code: '', zone: 'pad', i: 0, run: ++roomRuns, set };
  renderJoin();
}
function renderJoin() {
  const el = roomMount('party', 'screen'), r = RM, me = myProfile();
  el.className = 'screen join'; delete el.dataset.film;
  const tiles = [0, 1, 2, 3].map(i => `<div class="rtile${i === r.code.length ? ' next' : ''}${i < r.code.length ? ' has' : ''}">${i < r.code.length ? r.code[i] : '•'}</div>`).join('');
  el.innerHTML = `<h1>Join Room</h1><div class="rhchip">${rFace(me.name, me.color)}<span>Joining as <b>${esc(me.name)}</b></span></div>
    <div class="rlabel">Room Code</div><div class="rtiles">${tiles}</div>
    <div class="rjoinbtns">${rPill('Join Room', 'rj:join', `first${r.code.length < 4 ? ' off' : ''}${r.zone === 'join' ? ' focus' : ''}`)}${rPill('Cancel', 'rj:cancel', r.zone === 'cancel' ? 'focus' : '')}</div>
    <div class="rpad">${PAD_KEYS.map((key, i) => `<div class="rkey${key.length > 1 ? ' word' : ''}${r.zone === 'pad' && r.i === i ? ' focus' : ''}" data-go="rj:key:${i}">${key}</div>`).join('')}</div>
    ${r.view === 'joining' ? `<div class="rjoining"><i class="rf big ring-checking" style="--c:${me.color};${spinDelay(1100)}">${esc(initialOf(me.name))}</i><b>Joining Room…</b>${rPill('Cancel', 'rj:stop', 'focus')}</div>` : ''}`;
  el.classList.remove('hidden');
}
function typeDigit(d) {
  const r = RM; if (r.code.length >= 4) return;
  r.code += d;
  if (r.code.length === 4) r.zone = 'join'; // the fourth digit lands on Join Room
  renderJoin();
}
function joinKey(k, o) {
  const r = RM;
  if (r.view === 'joining') { if (k === 'Back' || k === 'OK') { r.view = 'join'; roomRuns++; r.run = roomRuns; renderJoin(); } return; }
  if (k === 'Back') return leaveJoin();
  if (r.zone === 'pad') {
    const c = r.i % 3, row = Math.floor(r.i / 3);
    if (k === 'Left') { if (c) r.i--; else if (r.i === 6) r.zone = 'cancel'; }
    else if (k === 'Right') { if (c < 2) r.i++; }
    else if (k === 'Up') { if (row) r.i -= 3; }
    else if (k === 'Down') { if (row < 3) r.i += 3; }
    else if (k === 'OK' && !o.rep) {
      const key = PAD_KEYS[r.i];
      if (key === 'Clear') r.code = ''; else if (key === 'Delete') r.code = r.code.slice(0, -1); else return typeDigit(key);
    } else return;
  } else if (k === 'Left' && r.zone === 'cancel') r.zone = 'join';
  else if (k === 'Right') { if (r.zone === 'join') r.zone = 'cancel'; else { r.zone = 'pad'; r.i = 6; } }
  else if (k === 'OK' && !o.rep) {
    if (r.zone === 'cancel') return leaveJoin();
    if (r.code.length === 4) return joinRoom();
  } else return;
  renderJoin();
}
function leaveJoin() { const r = RM; RM = null; hideParty(); restoreSettings(r.set); }
const JOIN_ANSWERS = { '0000': ['Room Unavailable', 'Check the code or ask for a new invite.', true], '1111': ['Invite Expired', 'Check the code or ask for a new invite.', true],
  '2222': ['Room Full', 'This room has six people.'], '3333': ['You Were Removed', 'The host removed you from this room.'], '6666': ['Too Many Tries', 'Try again in a few minutes.'] };
function joinRoom() {
  const r = RM; r.view = 'joining'; renderJoin();
  const run = r.run;
  setTimeout(() => {
    if (RM !== r || r.run !== run || r.view !== 'joining') return;
    r.view = 'join';
    const no = JOIN_ANSWERS[r.code];
    const edit = () => { r.code = ''; r.zone = 'pad'; r.i = 0; renderJoin(); };
    if (no) { renderJoin(); return roomCard({ title: no[0], msg: no[1], buttons: no[2] ? [['Edit Code', edit], ['Cancel', leaveJoin]] : [['Back to Join Room', edit]], back: edit }); }
    const f = FILMS.find(t => t.t === 'Interstellar') || FILMS.find(t => !t.out && t.logo) || FILMS[0];
    RM = null;
    openLobby(f, false, null, firstSource(null), { set: r.set, code: r.code });
  }, 1400 * RSPEED);
}

/* ===== The movie in the room (RoomPlayLayer.kt, RoomPlayDemo.kt): faces in the corner, the top pill, chat and reactions, React, Chat and People ===== */
function takeRoom() { const r = ROOM_NEXT; ROOM_NEXT = null; return r; }
const rpAfter = (ms, fn) => { const run = PL?.room?.run; setTimeout(() => { if (PL?.room && PL.room.run === run) fn(); }, ms * RSPEED); };
const friend = n => PL.room.viewers.filter(v => !v.you)[n];
function roomLayer() {
  const R = PL.room;
  $('#player').insertAdjacentHTML('beforeend', '<div class="proom"></div>');
  R.joinedAt = performance.now();
  renderRoom();
  roomPlayScript();
}
function roomPlayScript() { // the host's loop repeats every 40 s; a guest's adds the host moving the movie
  const say = (n, line) => { const v = friend(n); if (v) { PL.room.chat = [...PL.room.chat, { who: v, text: line }].slice(-4); renderRoom(); } };
  const react = (n, e) => { const v = friend(n); if (v) addReaction(v, e); };
  rpAfter(2000, () => say(0, RP_LINES[0]));
  rpAfter(4000, () => react(1, 2));
  rpAfter(5000, () => say(1, RP_LINES[1]));
  rpAfter(6000, () => react(2, 1));
  if (!PL.room.host) rpAfter(10000, () => roomNotice(`Moved to ${clock(PL.pos)}`));
  rpAfter(15000, () => { say(2, RP_LINES[2]); react(0, 5); });
  rpAfter(37000, () => say(0, RP_LINES[3]));
  rpAfter(40000, roomPlayScript);
}
function addReaction(who, e) {
  const R = PL.room; if (R.hideReactions) return;
  let line = R.rx.find(l => l.who === who);
  if (!line) { line = { who, runs: [] }; R.rx.push(line); }
  line.runs = [...line.runs, e].slice(-10);
  clearTimeout(line.t); line.t = setTimeout(() => { if (PL?.room === R) { R.rx = R.rx.filter(l => l !== line); renderRoom(); } }, 3000);
  renderRoom();
}
function roomNotice(words, ms = 2600) {
  const R = PL.room; R.notice = words; clearTimeout(R.noticeT);
  R.noticeT = setTimeout(() => { if (PL?.room === R) { R.notice = null; renderRoom(); } }, ms);
  renderRoom();
}
const rpLine = (who, body) => `<div class="rpline">${rFace(who.name, who.color)}<div><b>${esc(who.name)}</b>${body}</div></div>`;
const emojiImg = e => `<img src="emoji/emoji_${RP_EMOJI[e][0]}.png" alt="${RP_EMOJI[e][1]}">`;
function renderRoom() {
  const p = PL, R = p?.room, el = $('#player .proom'); if (!R || !el) return;
  const host = R.viewers.find(v => v.host), lit = p.shown || performance.now() - R.joinedAt < 2600;
  if (!p.shown) p.barOnly = false;
  $('#player').classList.toggle('baronly', !!(p.shown && p.barOnly));
  const chatUp = !p.shown && !R.hideChat && R.panel !== 'people' && (R.chat.length || R.rx.length);
  const panel = R.panel === 'react' ? `<div class="a rptray${R.trayAlone ? ' alone' : ''}">${RP_EMOJI.map((_, i) => `<div class="rptile${R.tray === i ? ' focus' : ''}" data-go="rp:rx:${i}">${emojiImg(i)}</div>`).join('')}</div>`
    : R.panel === 'chat' ? `<div class="a rpchatcard" style="left:${R.chatX}px"><p>Pair your phone to chat.</p>${['Pair Phone', R.hideChat ? 'Show Chat' : 'Hide Chat', 'Chat Position'].map((t, i) => rPill(t, `rp:cm:${i}`, R.ci === i ? 'focus' : '')).join('')}</div>`
    : R.panel === 'people' ? peoplePanel(R) : '';
  el.className = `proom corner-${R.corner}${p.shown ? ' up' : ''}`;
  el.innerHTML = `<div class="rpstack${lit ? ' lit' : ''}${R.panel === 'people' ? ' gone' : ''}"><div class="rpfaces">${R.viewers.map(v => rFace(v.name, v.color)).join('')}</div>${p.shown ? `<div class="rptag">Watch Party · ${R.viewers.length}</div>` : ''}</div>
    ${R.notice && R.panel !== 'people' ? `<div class="rptop">${esc(R.notice)}</div>` : ''}
    <div class="rpshade${chatUp ? ' on' : ''}"></div>
    <div class="rpchat${chatUp ? ' on' : ''}">${R.chat.map(l => rpLine(l.who, `<span>${esc(l.text)}</span>`)).join('')}${R.rx.map(l => rpLine(l.who, `<em>${l.runs.map(emojiImg).join('')}</em>`)).join('')}</div>
    ${panel}${R.ask ? askHtml(R) : ''}`;
  const people = p.btns.indexOf('people');
  if (people >= 0) { const lab = $(`#player .pcell[data-b="people"] .plab`); if (lab) lab.textContent = `People (${R.viewers.length})`; }
  const chip = $('#player .phost');
  if (chip) chip.innerHTML = !R.host && host ? `${rFace(host.name, host.color)}<b>${esc(host.name)}</b><small>Host</small>` : '';
}
function peoplePanel(R) {
  const rows = R.viewers.map((v, i) => `<div class="rprow${R.pi === i ? ' focus' : ''}" data-go="rp:pp:${i}">${rFace(v.name, v.color)}<div><b>${esc(v.name)}${v.you ? '<small> · You</small>' : ''}${v.host ? '<small class="gold"> · Host</small>' : ''}</b><span>Watching</span></div><em>In Sync</em></div>`).join('');
  const foot = [R.hideReactions ? 'Show Reactions' : 'Hide Reactions', 'Leave Room'];
  return `<div class="a rppeople"><h2>People (${R.viewers.length})</h2>${R.host ? `<div class="rpcode">Room Code <b>${R.code}</b></div>` : ''}<div class="rprows">${rows}</div>
    <div class="rpfoot">${foot.map((t, i) => rPill(t, `rp:pf:${i}`, R.pi === R.viewers.length + i ? 'focus' : '')).join('')}</div></div>`;
}
function askHtml(R) {
  const a = R.ask;
  return `<div class="rpask"><h2>${esc(a.title)}</h2>${a.msg ? `<p>${esc(a.msg)}</p>` : ''}<div class="rbtns">${a.buttons.map(([t], i) => rPill(t, `rp:ask:${i}`, a.i === i ? 'focus' : '')).join('')}</div></div>`;
}
function askLeavePlayer() { // Back over the picture, or Leave Room in People: Stay, Exit and Continue Alone, with the host's End for Everyone
  const R = PL.room, shape = !R.host ? 0 : R.viewers.length > 1 ? 1 : 2;
  hideControls(true);
  const buttons = [['Stay', () => {}], ['Exit', () => closePlayer()]];
  if (shape < 2) buttons.push(['Continue Alone', continueAlone]);
  if (shape === 1) buttons.push(['End for Everyone', () => closePlayer()]);
  R.panel = null;
  R.ask = { title: 'Leave Room?', msg: shape === 0 ? 'Everyone else can keep watching.' : shape === 1 ? 'After 30 seconds, the longest-joined guest still here will host.' : null, buttons, i: 0 };
  renderRoom();
}
function continueAlone() { // the room goes, the film plays on with the player's own buttons, "Watching on Your Own" says so once
  const p = PL, R = p.room;
  roomEnded(R);
  p.room = null; p.roomLeft = R; // closing the player later still lands where the room was opened
  p.btns = p.btns.filter(b => !['react', 'chat', 'people'].includes(b)).concat('stream');
  buildPlayer(); $('#player').classList.add('started');
  $('#player').insertAdjacentHTML('beforeend', '<div class="proom"><div class="rptop">Watching on Your Own</div></div>');
  setTimeout(() => $('#player .proom')?.remove(), 2600 * RSPEED);
  p.playing = true; p.shown = false; renderControls();
}
function roomEnded(R) { roomRuns++; R.run = -1; }
function roomClosed(R) { // the player closed: the room is over on this TV; Back lands where the room was opened
  roomEnded(R);
  if (DT && R.host) { DT.zone = 'acts'; DT.i = Math.max(0, DT.acts.indexOf('Watch Party')); updateDetails(); }
  restoreSettings(R.set);
}
function openPanel(which) {
  const p = PL, R = p.room;
  clearTimeout(p.hideT);
  R.panel = which;
  if (which === 'react') { R.tray = R.lastRx || 0; R.trayAlone = !p.shown; armTray(); }
  if (which === 'chat') { R.ci = 0; const b = $('#player .pcell[data-b="chat"]'), tv = $('#tv').getBoundingClientRect(), s = tv.width / 1920, rect = b.getBoundingClientRect(); R.chatX = Math.round((rect.left - tv.left + rect.width / 2) / s); }
  if (which === 'people') { R.pi = R.host ? Math.max(0, R.viewers.findIndex(v => !v.you)) : 0; p.shown = false; renderControls(); }
  renderRoom();
}
function armTray() { const R = PL.room; clearTimeout(R.trayT); if (R.trayAlone) R.trayT = setTimeout(() => { if (PL?.room === R && R.panel === 'react') closePanel(); }, 4000 * RSPEED); }
function closePanel() {
  const p = PL, R = p.room, was = R.panel, alone = R.trayAlone;
  R.panel = null; R.trayAlone = false; clearTimeout(R.trayT);
  if (was && !(was === 'react' && alone)) showControls(was); // back on the button that opened it
  renderRoom();
}
/* The keys the room has a say in, before the player's own; true: done */
function roomPlayerKey(k, o) {
  const p = PL, R = p.room;
  if (R.ask) {
    const a = R.ask;
    if (k === 'Left' || k === 'Right') a.i = clamp(a.i + (k === 'Left' ? -1 : 1), 0, a.buttons.length - 1);
    else if (k === 'Back' || (k === 'OK' && !o.rep)) { R.ask = null; const go = k === 'Back' ? a.buttons[0][1] : a.buttons[a.i][1]; renderRoom(); go(); return true; }
    renderRoom(); return true;
  }
  if (R.panel === 'react') {
    armTray();
    if (k === 'Left' || k === 'Right') R.tray = clamp(R.tray + (k === 'Left' ? -1 : 1), 0, 5);
    else if (k === 'OK' && !o.rep) { R.lastRx = R.tray; addReaction(R.viewers.find(v => v.you), R.tray); }
    else if (k === 'Down' || k === 'Back') { closePanel(); return true; }
    renderRoom(); return true;
  }
  if (R.panel === 'chat') {
    clearTimeout(p.hideT);
    if (k === 'Up' || k === 'Down') R.ci = clamp(R.ci + (k === 'Up' ? -1 : 1), 0, 2);
    else if (k === 'Back') { closePanel(); return true; }
    else if (k === 'OK' && !o.rep) {
      if (R.ci === 0) toast('Pairing a phone isn’t in this demo.');
      if (R.ci === 1) { R.hideChat = !R.hideChat; closePanel(); return true; }
      if (R.ci === 2) {
        const corners = [['bl', 'Bottom Left'], ['br', 'Bottom Right'], ['tl', 'Top Left'], ['tr', 'Top Right']];
        choose({ title: 'Chat Position', items: corners.map(c => c[1]), checked: corners.findIndex(c => c[0] === R.corner), fit: true, pick: i => { R.corner = corners[i][0]; renderRoom(); } });
        return true;
      }
    }
    renderRoom(); return true;
  }
  if (R.panel === 'people') {
    const n = R.viewers.length;
    if (k === 'Up') R.pi = R.pi >= n ? n - 1 : Math.max(0, R.pi - 1);
    else if (k === 'Down') R.pi = R.pi >= n ? R.pi : R.pi + 1;
    else if ((k === 'Left' || k === 'Right') && R.pi >= n) R.pi = clamp(R.pi + (k === 'Left' ? -1 : 1), n, n + 1);
    else if (k === 'Back') { closePanel(); return true; }
    else if (k === 'OK' && !o.rep) {
      if (R.pi === n) { R.hideReactions = !R.hideReactions; if (R.hideReactions) R.rx = []; }
      else if (R.pi === n + 1) { askLeavePlayer(); return true; }
      else {
        const v = R.viewers[R.pi]; if (v.you) return true;
        choose({ title: v.name, message: v.host ? 'Host' : 'Watching', items: ['Mute', ...(R.host ? ['Remove'] : [])], fit: true, pick: i => {
          if (!i) return toast(`${v.name} Is Muted on This TV`);
          R.viewers = R.viewers.filter(x => x !== v); R.pi = Math.min(R.pi, R.viewers.length - 1); renderRoom();
        } });
        return true;
      }
    }
    renderRoom(); return true;
  }
  if (p.barOnly && !(!R.host && (k === 'Left' || k === 'Right' || k === 'FF' || k === 'RW'))) { p.barOnly = false; renderRoom(); }
  const seek = k === 'FF' || k === 'RW' || (!p.shown && (k === 'Left' || k === 'Right'));
  if (!R.host && seek) { // a guest's seek keys: the timeline alone, low, and the note that only the host moves the movie
    if (!o.rep) roomNotice('Only the host can move the movie.', 3000);
    if (!p.shown) { p.barOnly = true; showControls(null); }
    renderRoom(); return true;
  }
  if (!p.shown && k === 'Back') { if (!o.rep) askLeavePlayer(); return true; }
  if (!p.shown && k === 'Up') { openPanel('react'); return true; } // the tray alone, where the buttons would be
  if (p.shown && p.focus === 'btn' && !(p.menu && p.menu.col)) {
    const id = p.btns[p.bi];
    if (k === 'OK' && !o.rep && ['react', 'chat', 'people'].includes(id)) { openPanel(id); return true; }
    if (k === 'Up' && !R.host && id !== 'audio') { showControls(null); openPanel('react'); return true; } // a guest has no timeline to move: the tray
  }
  return false;
}
function roomClick(a, b) {
  const R = PL?.room; if (!R) return;
  if (a === 'ask') { R.ask.i = +b; return roomPlayerKey('OK', {}); }
  if (a === 'rx') { R.tray = +b; return roomPlayerKey('OK', {}); }
  if (a === 'cm') { R.ci = +b; return roomPlayerKey('OK', {}); }
  if (a === 'pp') { R.pi = +b; return roomPlayerKey('OK', {}); }
  if (a === 'pf') { R.pi = R.viewers.length + +b; return roomPlayerKey('OK', {}); }
}

/* ===== Keys and clicks for the room's screens (index.html's press and click hand these over) ===== */
function roomKey(k, o = {}) {
  if (RC) return cardKey(k, o);
  if (RM.view === 'lobby') return lobbyKey(k, o);
  return joinKey(k, o);
}
function partyClick(g, a, b) {
  if (RC) return g === 'rc' ? cardClick(a, b) : undefined;
  if (!RM) return;
  if (g === 'rj') {
    if (a === 'key') { RM.zone = 'pad'; RM.i = +b; return joinKey('OK', {}); }
    if (a === 'join') { RM.zone = 'join'; return joinKey('OK', {}); }
    if (a === 'cancel' || a === 'stop') return joinKey(a === 'stop' ? 'Back' : 'Back', {});
  }
  if (g === 'rl') {
    if (a === 'pill') { RM.zone = 'pills'; RM.i = +b; return lobbyKey('OK', {}); }
    if (a === 'seat') { RM.zone = 'seats'; RM.i = +b; return lobbyKey('OK', {}); }
    if (a === 'stop') { RM.hint = true; return lobbyKey('OK', {}); }
  }
}
document.addEventListener('keydown', e => { // the remote's number keys type the code too
  if (RM?.view !== 'join' || RC || CH || !/^\d$/.test(e.key)) return;
  e.preventDefault(); e.stopImmediatePropagation(); typeDigit(e.key);
}, true);
