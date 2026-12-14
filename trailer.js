'use strict';
/* ===== Home trailer previews (HomeTrailerPreview.kt, MainActivity.watchPreview, MediaCardView.attachPreview) =====
   Rest on a wide Home card and its trailer plays inside the card, under the backdrop; then the backdrop and logo fade
   out over 400 ms; 2 s later the rating badge and friend pills fade over 300 ms, and come back when it stops. Like the app it starts 6 s in (previewStartMs: trailers over a minute skip
   their studio logos), plays to the end for as long as the card keeps focus, and then snaps straight back to the still
   without starting again (STATE_ENDED → stop()). Muted, from YouTube (trailers.js, picked by tools/fetch_trailers.py).
   One iframe at a time. No trailer, an embed error, nothing playing within 8 s, reduced motion, file:// or
   Settings › Trailer Previews Off: the still stays, silently.
   YouTube draws its own title bar and pause button for the first seconds of playback, so the player starts hidden
   under the backdrop and is shown once that chrome has gone.
   API: Trailer.onFocus(cardEl, titleId) on every Home focus change (null when no card has focus), Trailer.stop(),
   Trailer.home = () => <Home is the screen on top>. */
const Trailer = (() => {
  const LOAD_MS = 400;     // TITLE_AHEAD_MS: the app starts its trailer lookup after this much rest
  const DWELL_MS = 2000;   // watchPreview: never shown before 2 s of rest
  const CHROME_MS = 4600;  // YouTube's start-of-playback title bar and pause button: still up at 3.8 s, gone by 4.5 s
  const RATING_MS = 2000; // hideRating: the card's ratings fade this long after the trailer shows
  const FAIL_MS = 8000;    // nothing playing by then (blocked embed, slow network): stay on the still
  const START_S = 6, SHORT_S = 60; // previewStartMs: skip 6 s, unless the trailer is a minute or shorter
  const YT = 'https://www.youtube-nocookie.com';
  const reduce = matchMedia('(prefers-reduced-motion: reduce)');
  const css = document.createElement('style');
  // The fade is on the trailer state only, so it fades in and snaps back (stop() sets previewArtAlpha = 1 at once).
  // Embedded video frames cannot be measured. Approximate the .22 crop for a 2.39:1 film in a 16:9 card.
  const quality = k => ({ 720: 'hd720', 1080: 'hd1080', 1440: 'hd1440', 2160: 'hd2160' }[settingValue(k)] || 'auto');
  css.textContent = `.still iframe.trailer { position: absolute; left: 50%; top: 50%; width: 1920px; height: 1080px; border: 0; pointer-events: none;
  transform: translate(-50%, -50%) scale(var(--fit-x), var(--fit-y)); }
.still iframe.trailer.zoom { width: 2580px; height: 1451px; }
.card.trailer .still > img, .picture.trailer .still > img { opacity: 0; transition: opacity .4s linear; }`;
  document.head.appendChild(css);

  let card = null, id = null, frame = null, timer = 0, hail = 0, rated = 0, focusAt = 0, playAt = 0, checkedLength = false;
  const api = { home: () => true, explore: () => false, onFocus, stop, play };
  let ended = null;
  const allowed = () => /^https?:$/.test(location.protocol) && !reduce.matches &&
    (typeof settingValue !== 'function' || settingValue('trailerPreviews') !== false);
  const current = () => card && card.isConnected && !document.hidden && allowed() &&
    (card.classList.contains('picture') ? api.explore() : card.classList.contains('focus') && api.home());

  function play(panel, key, done) {
    stop(); ended = done;
    frame = document.createElement('iframe');
    frame.allow = 'autoplay; encrypted-media'; frame.tabIndex = -1;
    frame.src = `${YT}/embed/${key}?autoplay=1&playsinline=1&vq=${quality('trailerQuality')}&enablejsapi=1&origin=${encodeURIComponent(location.origin)}`;
    frame.addEventListener('load', () => { if (ended) { hail = setInterval(listen,250); listen(); } });
    panel.appendChild(frame);
    timer = setTimeout(() => { if (ended) { stop(); toast('Trailer Unavailable'); } },15000);
  }
  function onFocus(el, tid) {
    if (el === card && tid === id) return; // the same card: keep playing, or stay ended
    stop();
    const key = el && tid && window.TRAILERS && window.TRAILERS[tid];
    if (!key || !allowed()) return;
    card = el; id = tid; focusAt = performance.now();
    timer = setTimeout(load, LOAD_MS, key);
  }

  function load(key) {
    timer = 0;
    const still = current() && card.querySelector('.still'), back = still && still.querySelector('img:not(.logo)');
    if (!back || back.classList.contains('broken')) return;
    const el = card; // the app waits for the backdrop (hasBackdrop) before it starts
    if (!back.complete || !back.naturalWidth) return back.addEventListener('load', () => { if (card === el && !frame) load(key); }, { once: true });
    frame = document.createElement('iframe');
    frame.className = 'trailer' + (id[0] === 'm' ? ' zoom' : '');
    frame.style.setProperty('--fit-x', still.clientWidth / 1920);
    frame.style.setProperty('--fit-y', still.clientHeight / 1080);
    frame.allow = 'autoplay; encrypted-media';
    frame.tabIndex = -1;
    frame.setAttribute('aria-hidden', 'true');
    frame.src = `${YT}/embed/${key}?autoplay=1&mute=1&controls=0&start=${START_S}&playsinline=1&rel=0&modestbranding=1&iv_load_policy=3` +
      `&disablekb=1&fs=0&cc_load_policy=0&vq=${quality('previewQuality')}&enablejsapi=1&origin=${encodeURIComponent(location.origin)}`;
    // The player reports its state only once asked (the iframe API's "listening" handshake), so ask until it answers.
    frame.addEventListener('load', () => { clearInterval(hail); hail = setInterval(listen, 250); listen(); });
    still.insertBefore(frame, still.firstChild); // under the backdrop, as attachPreview's index 0
    timer = setTimeout(end, FAIL_MS);
  }

  const command = (func, args = []) => frame && frame.contentWindow &&
    frame.contentWindow.postMessage(JSON.stringify({ event: 'command', func, args, id: 1, channel: 'widget' }), YT);
  function listen() {
    if (frame && frame.contentWindow) frame.contentWindow.postMessage(JSON.stringify({ event: 'listening', id: 1, channel: 'widget' }), YT);
  }

  function reveal() { // onRenderedFirstFrame's fade, once YouTube's chrome is gone and the 2 s rest is over
    timer = 0;
    if (!current()) return stop();
    card.classList.add('trailer');
    const el = card; rated = setTimeout(() => el.classList.add('rfade'), RATING_MS); // the ratings and friend pills go 2 s in
  }

  addEventListener('message', e => {
    if (!frame || e.source !== frame.contentWindow || e.origin !== YT) return;
    let d; try { d = JSON.parse(e.data); } catch (_) { return; }
    clearInterval(hail);
    if (ended) {
      const state = d.event === 'onStateChange' ? d.info : d.info?.playerState;
      if (state === 1) clearTimeout(timer);
      if (state === 0 || d.event === 'onError') { stop(); if (d.event === 'onError') toast('Trailer Unavailable'); }
      return;
    }
    if (!current()) return stop();
    if (d.event === 'onError') return end();
    const info = d.info, state = d.event === 'onStateChange' ? info : d.event === 'infoDelivery' && info ? info.playerState : undefined;
    if (state === 0) return end(); // STATE_ENDED → stop(): back to the still, and it doesn't start again
    if (info && info.duration > 0 && !checkedLength) {
      checkedLength = true;
      if (info.duration <= SHORT_S) command('seekTo', [0, true]); // a short clip plays from its start
    }
    if (state === 1 && !playAt) {
      playAt = performance.now();
      command('unloadModule', ['captions']); // some channels force captions on; the app shows none
      clearTimeout(timer);
      timer = setTimeout(reveal, Math.max(playAt + CHROME_MS, focusAt + DWELL_MS) - performance.now());
    }
  });

  // Ends this card's preview but remembers the card, so it doesn't start again until the focus moves.
  function end() {
    clearTimeout(timer); clearInterval(hail); clearTimeout(rated); timer = hail = rated = 0;
    if (frame) { frame.remove(); frame = null; }
    if (card) card.classList.remove('trailer', 'rfade');
    playAt = 0; checkedLength = false;
  }

  function stop() { end(); card = id = null; if (ended) { const done = ended; ended = null; done(); } }

  // A page opened by a key or a click, Trailer Previews turned Off, or a hidden tab stops it at once.
  const check = () => { if (card && !current()) stop(); };
  document.addEventListener('keydown', () => setTimeout(check), true);
  document.addEventListener('click', () => setTimeout(check), true);
  document.addEventListener('visibilitychange', check);
  reduce.addEventListener && reduce.addEventListener('change', check);
  return api;
})();
