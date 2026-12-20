'use strict';
const seasonLabel = s => s ? 'Season ' + s : 'Specials';
const episodeAired = ep => !ep.date || ep.date <= new Date().toLocaleDateString('en-CA') || ep.date <= new Date().toISOString().slice(0, 10);
const airDay = d => new Date(d + 'T12:00').toLocaleDateString('en-GB', { day: 'numeric', month: 'short' }); // "8 Dec", as the app writes it
/* DetailsActivity.addWatch: every aired episode watched, so the next one in line (not yet aired) is named; null otherwise */
function upToDate(f) {
  if (!f.show || resumeOf(f)) return null;
  const eps = f.seasons.filter(g => g.s > 0).flatMap(g => g.episodes.map(ep => ({ s: g.s, e: ep.e, ep })));
  const watched = x => watchedEpisodes.has(episodeId(f, x));
  const aired = eps.filter(x => episodeAired(x.ep));
  return aired.length && aired.every(watched) ? eps.find(x => !episodeAired(x.ep) && !watched(x)) || null : null;
}

function showGuide(saved) {
  const f = DT.f, current = epOf(f);
  const group = f.seasons.find(x => x.s === current.s) || f.seasons[0];
  const count = f.seasons.filter(g => g.s > 0).length;
  DT.guide = saved || {s: group.s, i: Math.max(0, group.episodes.findIndex(x => x.e === current.e)), list: false};
  $('#guide.closing')?.remove();
  $('#details').insertAdjacentHTML('beforeend', `<div id="guide">
    <div class="glogo">${f.logo ? `<img src="${IMG('w500', f.logo)}" alt="${esc(f.t)}">` : esc(f.t)}</div>
    <div class="gmeta">${esc(f.y)}${DOT}${count} Season${count === 1 ? '' : 's'}</div><div class="seasons">${f.seasons.map(group =>
      `<div class="dact" data-go="season:${group.s}">${seasonLabel(group.s)}<small>${partLiked(partId(f,group.s)) ? 'Liked · ' : ''}${group.episodes.length} Episode${group.episodes.length === 1 ? '' : 's'}</small></div>`).join('')}</div>
    <div class="gheading"></div><div class="episodes"></div><div class="scrollrail" aria-hidden="true"></div></div>`);
  renderEpisodes();
}
function selectSeason(s) {
  const g = DT.guide, ep = epOf(DT.f);
  g.s = s; g.list = false;
  g.i = ep.s === s ? Math.max(0, DT.f.seasons.find(x => x.s === s).episodes.findIndex(x => x.e === ep.e)) : 0;
  renderEpisodes();
}
/* More Episodes (DetailsActivity.EpisodeCard): the still with its S E badge, Home's bar and the corner's "Watched" or time left; the title with its
   runtime after it, then the story. With Blur Episode Thumbnails on, an episode neither watched nor started keeps its still blurred and its story
   hidden: soft blank lines, one fewer than the story's four, the last one short, the same on every row. */
function renderEpisodes() {
  const f = DT.f, g = DT.guide, saved = RESUME[f.id], blur = !!sv('blurThumbnails', false);
  $('#guide .gheading').textContent = seasonLabel(g.s);
  $('#guide .episodes').innerHTML = f.seasons.find(x => x.s === g.s).episodes.map((ep, i) => {
    const progress = saved?.s === g.s && saved.e === ep.e ? saved.at / durOf(f, saved) : 0;
    const watched = watchedEpisodes.has(episodeId(f, {s: g.s, e: ep.e}));
    const spoils = blur && !watched && !progress;
    const corner = partLiked(partId(f,g.s,ep.e)) ? 'Liked' : progress ? cwLeft(f, saved) : watched ? 'Watched' : '';
    const label = (g.s > 0 ? `S${g.s} E${ep.e}` : `E${ep.e}`) + (episodeAired(ep) ? '' : '  ·  Airs ' + airDay(ep.date));
    const story = spoils && ep.plot ? hiddenStory(4) : `<p>${esc(ep.plot)}</p>`;
    return `<div class="episode${watched ? ' watched' : ''}${spoils ? ' spoils' : ''}" data-go="episode:${i}"><div class="ethumb"><img loading="lazy" src="${IMG('w500', ep.still || f.back)}" alt="">${corner ? `<div class="ecorner">${corner}</div>` : ''}<b>${esc(label)}</b>${progress || watched ? `<div class="cwbar"><i style="width:${100 * (progress || 1)}%"></i></div>` : ''}</div><div class="estory"><strong>${esc(ep.t || 'Episode ' + ep.e)}</strong>${ep.mins ? `<small>·  ${ep.mins}m</small>` : ''}${story}</div></div>`;
  }).join('');
  updateGuide();
}
function updateGuide() {
  const g = DT.guide, list = $('#guide .episodes'), seasons = $('#guide .seasons');
  for (const tile of seasons.children) {
    const selected = tile.dataset.go === 'season:' + g.s;
    tile.classList.toggle('selected', selected);
    tile.classList.toggle('focus', selected && !g.list);
    if (selected) revealGuideRow(seasons, tile);
  }
  Array.from(list.children).forEach((tile, i) => tile.classList.toggle('focus', g.list && i === g.i));
  revealGuideRow(list, list.children[g.i]);
  updateRail($('#guide .scrollrail'), list.scrollHeight > list.clientHeight ? list.children.length : 0, g.i, !g.list);
}
function revealGuideRow(list, row) {
  if (!row) return;
  const top = row.offsetTop, bottom = top + row.offsetHeight;
  list.scrollTop = clamp(list.scrollTop, bottom - list.clientHeight, top);
}
function priorEpisodes(f, s, e) {
  const out = [];
  for (const grp of f.seasons) {
    for (const ep of grp.episodes) {
      if (s > 0 ? (grp.s > 0 && (grp.s < s || (grp.s === s && ep.e < e))) : (grp.s === 0 && ep.e < e)) out.push({ s: grp.s, e: ep.e });
    }
  }
  return out;
}
function markEpisodeWatched(ref, watched) {
  const f = DT.f;
  if (watched) {
    watchedEpisodes.add(episodeId(f, ref));
    delete RESUME[f.id];
    const next = nextEp(f, ref);
    if (next) { NEXT_EP[f.id] = next; WATCHED.delete(f.id); }
    else { delete NEXT_EP[f.id]; WATCHED.add(f.id); }
  } else {
    watchedEpisodes.delete(episodeId(f, ref));
    WATCHED.delete(f.id);
    delete RESUME[f.id];
    NEXT_EP[f.id] = { s: ref.s, e: ref.e };
  }
  DT.dirty = true;
  renderEpisodes();
}
function markPreviousEpisodesWatched(ref, prior) {
  const f = DT.f;
  prior.forEach(p => watchedEpisodes.add(episodeId(f, p)));
  WATCHED.delete(f.id);
  delete RESUME[f.id];
  NEXT_EP[f.id] = { s: ref.s, e: ref.e };
  DT.dirty = true;
  renderEpisodes();
}
function markSeasonWatched(season, watched) {
  const f = DT.f, grp = f.seasons.find(x => x.s === season);
  if (!grp || !grp.episodes.length) return;
  if (watched) {
    grp.episodes.filter(episodeAired).forEach(ep => watchedEpisodes.add(episodeId(f, { s: season, e: ep.e })));
    delete RESUME[f.id];
    const after = f.seasons.find(x => x.s > season);
    const next = after && after.episodes[0] && episodeAired(after.episodes[0]) ? { s: after.s, e: after.episodes[0].e } : null;
    if (next) { NEXT_EP[f.id] = next; WATCHED.delete(f.id); }
    else { delete NEXT_EP[f.id]; WATCHED.add(f.id); }
  } else {
    grp.episodes.forEach(ep => watchedEpisodes.delete(episodeId(f, { s: season, e: ep.e })));
    WATCHED.delete(f.id);
    delete RESUME[f.id];
    NEXT_EP[f.id] = { s: season, e: grp.episodes[0].e };
  }
  DT.dirty = true;
  renderEpisodes();
}
// A saved part opens its exact position in the existing guide. The show itself is unchanged.
const likedParts = [];
const partId = (f,s,e) => f.id + ':' + s + ':' + (e ?? '');
const partLiked = id => likedParts.some(p => p.id === id);
function partRows() {
  return ['Season','Episode'].map(unit => ({kind:'media', title:'Liked ' + unit + 's', unit,
    items:likedParts.filter(p => p.unit === unit)})).filter(r => r.items.length);
}
function partActions(f, group, ep) {
  const unit = ep ? 'Episode' : 'Season', s = group.s;
  const label = ep ? `S${s} E${ep.e}` : seasonLabel(s);
  const part = {...f, id:partId(f,s,ep?.e), t:f.t + ' · ' + label, unit, label, series:f,
    caption:ep?.t || group.episodes.length + ' Episodes', s, e:ep?.e, still:ep?.still};
  const liked = partLiked(part.id), row = 'Liked ' + unit + 's';
  return [['Add to a Watchlist', () => watchlistPicker(part)],
    [liked ? 'Remove from ' + row : 'Add to ' + row, () => {
      if (liked) return removePart(part);
      likedParts.unshift(part); toast('Added to ' + row); refreshParts();
    }]];
}
function refreshParts() {
  if (DT?.guide) {
    const g = DT.guide;
    $('#guide').remove(); showGuide(g);
  }
  if (X) X.refreshHome = true;
  else if (myLists()) buildHome();
}
function removePart(part) {
  const title = 'Remove from Liked ' + part.unit + 's';
  choose({ title, message:part.t, items:['Cancel',title],pick:i => {
    if (!i) return;
    const at = likedParts.findIndex(p => p.id === part.id);
    if (at >= 0) likedParts.splice(at,1);
    refreshParts();
  }});
}
function episodeMenu() {
  const f = DT.f, g = DT.guide, episodes = f.seasons.find(x => x.s === g.s).episodes, ep = episodes[g.i];
  if (!ep || !episodeAired(ep)) return;
  const ref = { s: g.s, e: ep.e }, isWatched = watchedEpisodes.has(episodeId(f, ref));
  const prior = priorEpisodes(f, g.s, ep.e);
  const acts = [
    ['Choose a Source', () => playTitle(f, false, ref, true)],
    [isWatched ? 'Mark as Unwatched' : 'Mark as Watched', () => markEpisodeWatched(ref, !isWatched)],
  ];
  if (prior.length) acts.push(['Mark Previous Episodes Watched', () => markPreviousEpisodesWatched(ref, prior)]);
  acts.push(...partActions(f, f.seasons.find(x => x.s === g.s), ep));
  const epNum = g.s > 0 ? `S${g.s} E${ep.e}` : `E${ep.e}`;
  choose({ title: ep.t ? ep.t + " · " + epNum : epNum, episode: epNum, header: true, items: acts.map(a => a[0]), pick: i => acts[i][1]() });
}
function seasonMenu() {
  const f = DT.f, g = DT.guide, grp = f.seasons.find(x => x.s === g.s);
  if (!grp || !grp.episodes.length) return;
  const allWatched = grp.episodes.every(ep => watchedEpisodes.has(episodeId(f, { s: g.s, e: ep.e })));
  const title = seasonLabel(g.s);
  const acts = [[`Mark ${title} as ${allWatched ? 'Unwatched' : 'Watched'}`, () => markSeasonWatched(g.s,!allWatched)],
    ...partActions(f,grp), ['Cancel', () => {}]];
  choose({ title, items:acts.map(a => a[0]), pick:i => acts[i][1]() });
}
function guideKey(k, o = {}) {
  const f = DT.f, g = DT.guide, si = f.seasons.findIndex(x => x.s === g.s), episodes = f.seasons[si].episodes;
  if (k === 'Back') {
    const dirty = DT.dirty;
    const guide = $('#guide');
    delete DT.guide;
    if (dirty) {
      openDetails(f); // marked episodes can change the actions (Up to Date: More Episodes in Play's place)
      $('#details').append(guide);
    }
    guide.classList.add('closing');
    const exit = guide.getAnimations().find(animation => animation.animationName === 'guideExit');
    if (exit) exit.finished.then(() => guide.remove(), () => guide.remove());
    else guide.remove();
    DT.i = DT.acts.indexOf('More Episodes');
    return updateDetails();
  }
  if (k === 'OK') {
    const act = g.list
      ? () => { const ep = episodes[g.i]; if (episodeAired(ep)) playTitle(f, false, { s: g.s, e: ep.e }); }
      : () => { g.list = true; updateGuide(); };
    const hold = g.list ? episodeMenu : seasonMenu;
    if (o.kb && !o.rep) { g.okDown = act; g.held = false; return; }
    if (o.rep) { if (g.okDown && !g.held) { g.held = true; hold(); } return; }
    return act();
  }
  if (k === 'Right') g.list = true;
  if (k === 'Left') g.list = false;
  if (k === 'Up' || k === 'Down') {
    const step = k === 'Up' ? -1 : 1;
    if (!g.list) return selectSeason(f.seasons[clamp(si + step, 0, f.seasons.length - 1)].s);
    g.i = clamp(g.i + step, 0, episodes.length - 1);
  }
  updateGuide();
}
