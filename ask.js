'use strict';
// TV examples and backdrops from AiViews. Answers use only the demo catalog.
// Simulate the listening timeout without requesting a microphone or sending prompts.
const examples = [
  ['Slow-Burn Sci-Fi About Grief',[["Her", "/eCOtqtfvn7mxGl6nfmq4b1exJRc.jpg", 36], ["Dark", "/wiiyc3m6HKaQhFBYeuM7ySCNQsG.jpg", 50], ["Interstellar", "/yQvGrMoipbRoddT0ZR8tPoR7NfX.jpg", 62], ["Arrival", "/pEzNVQfdzYDzVK0XqxERIw2x2se.jpg", 27]],'/8sNiAPPYU14PUepFNeSNGUTiHW.jpg', /sci.fi|grief|space|arrival/i, ['Arrival','Interstellar','The Martian','The Matrix','Dune: Part Two','Dark','Severance','The Last of Us']],
  ['Cozy British Mysteries from the 90s',[["Poirot", "/6f4IVfbn8knb7RjdZlGLuW5guDc.jpg", 22], ["Cadfael", "/gZUCGw4DOJZXMVcPnoUQi7cfY3n.jpg", 30], ["Midsomer Murders", "/pz7tsWxe0TTdfJnWPjZAEnrSl5M.jpg", 22], ["Lovejoy", "/d433J9jLaOI3T99mPIudkW6b9RO.jpg", 28]],'/jB3CQHS4zBzD00yZG936WmsH6P4.jpg', /cozy|british|mysteri|mystery/i, ['Knives Out','Sherlock','Only Murders in the Building']],
  ['Heist Movies Where the Plan Goes Wrong',[["The Town", "/mBkUUTrUpn2FfQHibMBupflBNSU.jpg", 30], ["Heat", "/umSVjVdbVwtx5ryCA2QXL44Durm.jpg", 30], ["Inception", "/ljsZTbVsrQSqZgWeep2B1QiDKuh.jpg", 52], ["Reservoir Dogs", "/xi8Iu6qyTfyZVDVy60raIOYJJmk.jpg", 32]],'/8ZTVqvKDQ8emSGUEMjsS4yHAwrp.jpg', /heist|inception|robber/i, ['Inception','The Dark Knight','Pulp Fiction']],
  ['Animated Shows for Adults Like Arcane',[["Castlevania", "/WzFHnJY44uDERER0xi1jOdoafT.jpg", 40], ["Arcane", "/87C0wecB8bHb1PsrKBI4kJiEkgV.jpg", 20], ["Invincible", "/4tblBrslcKSifMVZ3TmtT2ukMor.jpg", 36], ["Pantheon", "/28xQt18ryWRcx9tBkK0MBsNNRw5.jpg", 36]],'/5cvnxEHT3e39DvT6ARw4GNCFrB0.jpg', /animat|arcane/i, ['Arcane','Attack on Titan']]
];
const keyboardIcon = stroke(24,'M2 5h20v14H2z M5 9h1m3 0h1m3 0h1m3 0h1 M5 12h1m3 0h1m3 0h1m3 0h1 M8 15h8',1.8);
function askAI() {
  clearTimeout(searchSwitch); stopEntry(); Trailer.stop();
  $('#home').classList.add('hidden');
  $('#explore').classList.remove('hidden','inbar','list');
  X = {mode:'ai', previous:X, ask:{text:''}, refreshHome:X?.refreshHome};
  aiStage('idle');
}
function aiStage(stage, zone = stage === 'idle' ? 'example' : stage === 'type' ? 'keys' : 'action', i = 0) {
  const a = X.ask;
  clearTimeout(a.timer);
  Object.assign(a,{stage,zone,i});
  if (stage === 'idle') { a.text = ''; a.rows = null; }
  drawAI();
  if (stage === 'listen') a.timer = setTimeout(() => { if (X?.ask === a) aiStage('missed'); }, 3800);
}
function aiSubmit(words) {
  const a = X.ask;
  a.text = words.trim();
  if (!a.text) return aiStage('type');
  a.rows = null;
  aiStage('wait');
  a.timer = setTimeout(() => {
    if (X?.ask !== a) return;
    const query = a.text.toLowerCase(), sample = examples.find(e => e[3].test(query));
    const matches = sample ? sample[4].map(t => ALL_TITLES.find(f => f.t === t)).filter(Boolean) :
      [...FILMS,...SHOWS].filter(f => f.t.toLowerCase().includes(query) || f.g.some(g => query.includes(g.toLowerCase())));
    if (!matches.length) return aiStage('empty');
    a.rows = [matches.filter(f => !f.show),matches.filter(f => f.show)];
    aiStage('results',a.rows[0].length ? 'movies' : 'shows');
  }, 1000);
}
function drawAI() {
  const a = X.ask, {stage,zone,i} = a;
  const button = (z,j,content) => `<button data-go="ask:${z}:${j}" class="${z === zone && i === j ? 'focus' : ''}">${content}</button>`;
  const actions = (...names) => `<div class="askActions">${names.map((t,j) => button('action',j,t)).join('')}</div>`;
  const mic = micIcon(24), header = TOP.map((t,j) => button('nav',j,j === 0 ? esc(initialOf(profileName())) :
    t.icon || tabLabel(t))).join('');
  const gallery = `<div class="prompts"><h2>Try Asking</h2>${examples.slice(0,stage === 'listen' ? 2 : 4).map(([title,posters],j) =>
    button('example',j,`<span class="slices">${posters.map(([,path,y]) =>
      `<img src="${IMG('w342',path)}" style="object-position:center ${y}%">`).join('')}</span>
      <b>${title}</b><small>${posters.map(p => p[0]).join(' / ')} and More</small>`)).join('')}</div>`;
  let main = '';
  setWash(stage === 'idle' || stage === 'listen' || stage === 'wait' ? {back:examples[zone === 'example' ? i : 0][2]} : null);
  if (stage === 'idle') main = `<h1>Ask AI</h1><p>Say a Mood, Plot, or Genre</p>${actions(mic+'Voice',keyboardIcon+'Keyboard')}${gallery}`;
  else if (stage === 'listen') main = `<div class="listeningMic">${micIcon(60)}</div><p>Listening…　<span>ııIıIıı</span></p><h1>Say a Mood, Plot, or Genre</h1>${actions('Stop Listening','Switch to Keyboard')}${gallery}`;
  else if (stage === 'type') main = `<div class="entrykeys">${entryKeys.map((t,j) => button('keys',j,t)).join('')}</div><h2>Ask AI</h2><div class="aiField">${esc(a.text)}│</div>${actions('Ask AI',mic+'Voice','Clear')}${gallery}`;
  else if (stage === 'wait') main = `<h1>“${esc(a.text)}”</h1><div class="progress"></div><p>● Reading Your Prompt　　 ● Finding Matches…　　 ● Building Your Rows</p><p>AI search usually takes 10 to 30 seconds.</p>${actions('Cancel')}<div class="skeleton">${'<i></i>'.repeat(16)}</div>`;
  else if (stage === 'results') {
    const row = zone === 'action' ? a.last : [zone,i];
    a.last = row;
    const f = a.rows[Number(row[0] === 'shows')][row[1]];
    const rails = a.rows.map((films,n) => `<section><h2>${n ? 'Shows' : 'Movies'} <small>${films.length}</small></h2><div>${films.length ?
      films.map((m,j) => button(n ? 'shows' : 'movies',j,posterArt(m,false)+cardBadge(m))).join('') : 'No matches in this row.'}</div></section>`).join('');
    main = `<div class="aiQuery"><span>AI · ${a.rows.flat().length}</span>${esc(a.text)}</div><img class="calArt" src="${IMG('w1280',f.back)}">
      <h1>${esc(f.t)}</h1><p>${[f.y,f.g[0],f.rt].filter(Boolean).join(DOT)} ${ratingHtml('score',f,'both')}</p><article>${esc(f.plot)}</article>
      ${actions(mic+'Ask Again',stroke(24,'M4 16l12-12 4 4-12 12H4z M3 21h18',2)+'Refine Prompt')}<div class="aiRails">${rails}</div>`;
  } else main = (stage === 'missed' ? `<h1>Didn't Catch That</h1><p>Speak clearly into the remote and try again.</p>${actions(keyboardIcon+'Type Instead','Try Again')}` :
    `<h1>No Matches for This Prompt</h1><p>Try phrasing it differently or with fewer details.</p>${actions('Refine Prompt','Ask Again')}`) + gallery;
  $('#explore').innerHTML = `<div id="ask" class="${stage}">${['results','wait'].includes(stage) ? '' : '<nav>'+header+'</nav>'}${main}</div>`;
  const card = $('#ask .aiRails button.focus');
  if (card) {
    const rail = card.parentElement;
    rail.scrollLeft = Math.max(0,card.offsetLeft + card.offsetWidth - rail.clientWidth + 8);
    $('.aiRails').scrollTop = rail.parentElement.offsetTop;
  }
  if (stage === 'type') $('.aiField').scrollLeft = $('.aiField').scrollWidth;
}
function typeAI(e) {
  if (e.ctrlKey || e.metaKey || e.altKey || !['idle','type'].includes(X.ask.stage)) return false;
  if (e.key.length !== 1 && !['Backspace','Delete'].includes(e.key)) return false;
  if (X.ask.stage === 'idle' && e.key.trim().length !== 1) return false;
  e.preventDefault();
  if (X.ask.stage !== 'type') X.ask.stage = 'type';
  aiEdit(e.key.length === 1 ? e.key : 'Delete');
  X.ask.zone = 'action'; X.ask.i = 0; drawAI();
  return true;
}
function aiEdit(key) {
  const a = X.ask;
  a.text = key === 'Delete' ? Array.from(a.text).slice(0,-1).join('') : (a.text + (key === 'Space' ? ' ' : key)).slice(0,180);
}
function askClick(g,zone,i,context = false) {
  if (g !== 'ask') return;
  Object.assign(X.ask,{zone,i}); askKey('OK',{context});
}
function askKey(k, o = {}) {
  const a = X.ask, {zone,i,stage} = a;
  const move = (zone,i = 0) => Object.assign(a,{zone,i});
  if (k === 'Back') {
    if (stage !== 'idle') return a.rows && stage !== 'results' ? aiStage('results','action') : aiStage('idle');
    if (!X.previous) return closeExplore();
    const refresh = X.refreshHome; X = X.previous; X.refreshHome ||= refresh; return renderExplore(true);
  }
  if (k === 'OK') {
    if (o.rep && !H.okDown) return;
    if (zone === 'nav') {
      clearTimeout(a.timer);
      if (stage === 'listen') aiStage('idle');
      if (!i) return openProfiles();
      if (i === 1) return openExplore({mode:'search', refreshHome:X.refreshHome});
      if (i === TOP.length - 1) return openSettings();
      closeExplore(); H.zone = 'top'; H.top = i; return homeKey('OK');
    }
    if (zone === 'example') return aiSubmit(examples[i][0]);
    if (zone === 'keys') { aiEdit(entryKeys[i]); return drawAI(); }
    if (zone === 'movies' || zone === 'shows') {
      drawAI();
      const f = a.rows[Number(zone === 'shows')][i];
      return openDetails(f);
    }
    if (stage === 'wait') return aiStage('idle');
    if (stage === 'listen') return aiStage(i ? 'type' : 'missed');
    if (stage === 'type') {
      if (!i) return aiSubmit(a.text);
      if (i === 2) { a.text = ''; return aiStage('type'); }
      return aiStage('listen');
    }
    const typing = stage === 'missed' || stage === 'empty' ? i === 0 : i === 1;
    return aiStage(typing ? 'type' : 'listen');
  }
  const dx = k === 'Left' ? -1 : k === 'Right' ? 1 : 0;
  if (stage === 'wait') return;
  if (zone === 'keys') {
    if (dx > 0 && (i % 6 === 5 || i === 37)) move('action');
    else if (dx && (dx > 0 || i % 6)) a.i += dx;
    else if (k === 'Up') i < 6 ? move('nav',1) : move('keys',i >= 36 ? (i === 36 ? 31 : 34) : i-6);
    else if (k === 'Down' && i < 36) a.i = i < 30 ? i+6 : i < 33 ? 36 : 37;
  } else if (dx) {
    if (stage === 'type' && dx < 0 && !i && zone === 'action') move('keys',5);
    else a.i = clamp(i+dx,0,document.querySelectorAll(`#ask [data-go^="ask:${zone}:"]`).length-1);
  } else if (stage === 'results') {
    if (k === 'Up') zone === 'shows' && a.rows[0].length ? move('movies') : move('action');
    if (k === 'Down') {
      if (zone === 'action') move(...a.last);
      else if (a.rows[1].length) move('shows');
    }
  } else if (stage === 'listen') {
    if (k === 'Down') return aiStage('idle');
  } else if (k === 'Up') {
    if (zone === 'example' && ['idle','type'].includes(stage) && i >= 2) a.i -= 2;
    else if (zone === 'example') move('action',stage === 'idle' ? 1 : 0);
    else move('nav',1);
  } else if (k === 'Down') {
    if (zone === 'nav') move(stage === 'type' ? 'keys' : 'action');
    else if (zone === 'action') move('example');
    else if (zone === 'example' && ['idle','type'].includes(stage) && i < 2) a.i += 2;
  }
  drawAI();
}
