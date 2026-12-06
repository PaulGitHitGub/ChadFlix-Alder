'use strict';
const seasonLabel = s => s ? 'Season ' + s : 'Specials';
const episodeAired = ep => !ep.date || ep.date <= new Date().toLocaleDateString('en-CA');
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
  DT.guide = saved || {s: group.s, i: Math.max(0, group.episodes.findIndex(x => x.e === current.e)), list: false};
  $('#details').insertAdjacentHTML('beforeend', `<div id="guide">
    <div class="glogo">${f.logo ? `<img src="${IMG('w500', f.logo)}" alt="${esc(f.t)}">` : esc(f.t)}</div>
    <div class="gmeta">${f.y} · ${esc(f.rt)}</div><div class="seasons">${f.seasons.map(group =>
      `<div class="dact" data-go="season:${group.s}">${seasonLabel(group.s)}<small>${group.episodes.length} Episode${group.episodes.length === 1 ? '' : 's'}</small></div>`).join('')}</div>
    <div class="gheading"></div><div class="episodes"></div><div class="scrollrail" aria-hidden="true"></div></div>`);
  renderEpisodes();
}
function selectSeason(s) {
  const g = DT.guide, ep = epOf(DT.f);
  g.s = s; g.list = false;
  g.i = ep.s === s ? Math.max(0, DT.f.seasons.find(x => x.s === s).episodes.findIndex(x => x.e === ep.e)) : 0;
  renderEpisodes();
}
function renderEpisodes() {
  const f = DT.f, g = DT.guide, saved = RESUME[f.id];
  $('#guide .gheading').textContent = seasonLabel(g.s);
  $('#guide .episodes').classList.toggle('blur', !!sv('blurThumbnails', false));
  $('#guide .episodes').innerHTML = f.seasons.find(x => x.s === g.s).episodes.map((ep, i) => {
    const progress = saved?.s === g.s && saved.e === ep.e ? saved.at / durOf(f, saved) : 0;
    const watched = watchedEpisodes.has(episodeId(f, {s: g.s, e: ep.e}));
    const badge = !episodeAired(ep) ? ' · Airs ' + esc(ep.date) : watched ? ' · ✓' : '';
    return `<div class="episode${watched ? ' watched' : ''}" data-go="episode:${i}"><div class="ethumb"><img loading="lazy" src="${IMG('w500', ep.still || f.back)}" alt=""><b>S${g.s} E${ep.e}${badge}</b>${progress ? `<div class="cwbar"><i style="width:${100 * progress}%"></i></div>` : ''}</div><div class="estory"><strong>${esc(ep.t || 'Episode ' + ep.e)}</strong><small>${ep.mins ? ep.mins + ' min' : ''}</small><p>${esc(ep.plot)}</p></div></div>`;
  }).join('');
  updateGuide();
}
function updateGuide() {
  const g = DT.guide, list = $('#guide .episodes'), seasons = $('#guide .seasons');
  for (const tile of seasons.children) {
    const selected = tile.dataset.go === 'season:' + g.s;
    tile.classList.toggle('selected', selected);
    tile.classList.toggle('focus', selected && !g.list);
    if (selected) tile.scrollIntoView({block: 'nearest'});
  }
  Array.from(list.children).forEach((tile, i) => tile.classList.toggle('focus', g.list && i === g.i));
  list.children[g.i].scrollIntoView({block: 'nearest'});
  updateRail($('#guide .scrollrail'), list.scrollHeight > list.clientHeight ? list.children.length : 0, g.i, !g.list);
}
function guideKey(k) {
  const f = DT.f, g = DT.guide, si = f.seasons.findIndex(x => x.s === g.s), episodes = f.seasons[si].episodes;
  if (k === 'Back') { $('#guide').remove(); delete DT.guide; DT.i = DT.acts.indexOf('More Episodes'); return updateDetails(); }
  if (k === 'OK' && g.list) {
    const ep = episodes[g.i];
    if (episodeAired(ep)) playTitle(f, false, {s: g.s, e: ep.e});
    return;
  }
  if (k === 'Right' || k === 'OK') g.list = true;
  if (k === 'Left') g.list = false;
  if (k === 'Up' || k === 'Down') {
    const step = k === 'Up' ? -1 : 1;
    if (!g.list) return selectSeason(f.seasons[clamp(si + step, 0, f.seasons.length - 1)].s);
    g.i = clamp(g.i + step, 0, episodes.length - 1);
  }
  updateGuide();
}
