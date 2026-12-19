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
  X = {mode:'ai', previous:X, ask:{text:'',kind:0}, refreshHome:X?.refreshHome};
  aiStage('idle');
}
function aiStage(stage, zone = stage === 'idle' ? 'example' : stage === 'type' ? 'keys' : 'action', i = 0) {
  const a = X.ask;
  clearTimeout(a.timer);
  Object.assign(a,{stage,zone,i});
  if (stage !== 'results') Trailer.stop();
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
    if (/\b(shows?|series|tv)\b/.test(query)) a.kind = 1;
    else if (/\b(movies?|films?)\b/.test(query)) a.kind = 0;
    aiResults(a.kind, false);
  }, 1000);
}
const aiKinds = ['Movies','Shows','Auto'];
function aiResults(kind, onPill = true) {
  const a = X.ask;
  a.kind = kind;
  const n = kind === 2 ? Number(!a.rows[0].length) : kind;
  a.last = a.rows[n].length ? [n ? 'shows' : 'movies',0] : null;
  aiStage('results', ...(onPill || !a.last ? ['action',1] : a.last));
}
function drawResults(a) {
  const auto = a.kind === 2, controls = a.zone === 'action';
  if (!controls) a.last = [a.zone,a.i];
  const [zone,i] = a.last || [];
  const f = a.rows[Number(zone === 'shows')][i];
  const focus = n => controls && a.i === n ? ' focus' : '';
  const rails = a.rows.map((films,n) => {
    if (!films.length || (!auto && a.kind !== n)) return '';
    const z = n ? 'shows' : 'movies';
    const start = zone !== z ? 0 : auto ? Math.max(0,i-8) : Math.floor(i/9)*9;
    const cards = films.slice(start,start+(auto ? 10 : 18)).map((m,j) =>
      `<div class="poster${!controls && zone===z && i===start+j ? ' focus' : ''}" data-go="ask:${z}:${start+j}"><div class="clip">${posterArt(m)}${episodeBadge(m)}</div></div>`).join('');
    return `<section>${auto ? `<h2>${aiKinds[n]} <small>${films.length}</small></h2>` : ''}<div>${cards}</div></section>`;
  }).join('');
  $('#explore').innerHTML = `<div id="xpage"><div class="aiQuery">${esc(a.text)}</div><div id="hero"></div><div id="pic"></div>
    <div class="a btn${focus(0)}" data-go="ask:action:0" style="top:392px"><span class="v">Ask Again</span>${chevEnd()}</div>
    <div class="a btn sort${focus(1)}" data-go="ask:action:1" style="top:468px"><span class="k">Search</span><span class="v">${aiKinds[a.kind]}</span>${chevDown()}</div>
    <div id="gridclip" class="aiRails${auto?' auto':''}">${rails || '<div class="band a">No Matches for This Prompt</div>'}</div></div>`;
  if (f) drawSearchHero(f);
  setWash(f || null);
  if (auto && zone === 'shows') $('.aiRails').scrollTop = $('.aiRails section:last-child').offsetTop-16;
  Trailer.onFocus(!controls && f ? $('#pic .picture') : null, !controls && f?.id);
}
function drawAI() {
  const a = X.ask, {stage,zone,i} = a;
  const button = (z,j,content) => `<button data-go="ask:${z}:${j}" class="${z === zone && i === j ? 'focus' : ''}">${content}</button>`;
  const actions = (...names) => `<div class="askActions">${names.map((t,j) => button('action',j,t)).join('')}</div>`;
  const mic = micIcon(24), header = TOP.filter(t => t.id !== 'bell').map((t,j) => button('nav',j,j === 0 ? esc(initialOf(profileName())) :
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
  else if (stage === 'results') return drawResults(a);
 else main = (stage === 'missed' ? `<h1>Didn't Catch That</h1><p>Speak clearly into the remote and try again.</p>${actions(keyboardIcon+'Type Instead','Try Again')}` :
    `<h1>No Matches for This Prompt</h1><p>Try phrasing it differently or with fewer details.</p>${actions('Refine Prompt','Ask Again')}`) + gallery;
  $('#explore').innerHTML = `<div id="ask" class="${stage}">${['results','wait'].includes(stage) ? '' : '<nav>'+header+'</nav>'}${main}</div>`;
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
      if (i === TOP.length - 2) return openSettings(); // the gear: Ask AI's bar has no bell
      closeExplore(); H.zone = 'top'; H.top = i; return homeKey('OK');
    }
    if (stage === 'results' && zone === 'action') {
      if (!i) return aiStage('listen');
      return choose({ title:'Search', items:aiKinds, checked:a.kind, w:392, x:936,
        pick:n => { if (n !== a.kind) aiResults(n); } });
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
  } else if (stage === 'results') {
    const n = Number(zone === 'shows'), count = a.rows[n].length, auto = a.kind === 2;
    if (zone === 'action') {
      if (k === 'Up') move('action');
      if (k === 'Down') { if (!i) move('action',1); else if (a.last) move(...a.last); }
    } else if (dx) {
      if (auto || (i%9+dx >= 0 && i%9+dx < 9)) a.i = clamp(i+dx,0,count-1);
    } else if (k === 'Up') {
      if (!auto && i >= 9) a.i -= 9;
      else if (auto && n && a.rows[0].length) move('movies');
      else move('action',1);
    } else if (k === 'Down') {
      if (!auto && (Math.floor(i/9)+1)*9 < count) a.i = Math.min(i+9,count-1);
      else if (auto && !n && a.rows[1].length) move('shows');
    }
  } else if (dx) {
    if (stage === 'type' && dx < 0 && !i && zone === 'action') move('keys',5);
    else a.i = clamp(i+dx,0,document.querySelectorAll(`#ask [data-go^="ask:${zone}:"]`).length-1);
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
