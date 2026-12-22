'use strict';
// The open overlay's desk: the bar, the panels (moved by their title) and the HUD's widgets (moved anywhere, with
// size and opacity). Places are kept in the launcher's settings as distances to the nearest edge (src/core/hud.js).
const PANELS = HUD.PANELS;
const NAMES = { dvc: 'Discord VC', vc: 'FzClient VC', toast: '通知', rec: '録画マーク' };
/** What each widget shows (the chips' tooltips). Off = not shown at all: the game draws no VC list itself any more. */
const ABOUT = {
  dvc: 'Discord の通話に入っている人を表示します（PC の Discord アプリから読みます）',
  vc: 'FzClient VC で同じ部屋にいる人を表示します',
  toast: '録画の開始・保存などのお知らせを表示します',
  rec: '録画中に小さな印を出します',
};
let panels = null;                                  // id -> { shown, lock, place } (null until main.js sent them)
let hud = { views: {}, layout: HUD.cleanLayout({}), on: {}, old: false, oldDvc: false, excl: false, dvcOpts: HUD.cleanDvcOpts(null), vcTop: true };
let editing = false, picked = null, dragging = null;
let sliding = null;                                 // a widget whose size / opacity slider is held (not saved yet)
let voice = null;                                   // the FzClient VC state (main.js vcState)
let top_ = 1;

// ---------------------------------------------------------------- panels

/** Cards get a little smaller on a small screen and bigger on a large one. */
const scale = () => Math.max(0.9, Math.min(1.25, Math.min(innerWidth / 1600, innerHeight / 900)));   // (smaller: 11 px text could no longer be read)

function oldShown() {   // which panels were shown, as kept before they could be moved
  try { return JSON.parse(localStorage.getItem('ovPanels') || '{}') || {}; } catch { return {}; }
}

function panelShown(id) {
  const p = panels && panels[id];
  if (p && p.shown != null) return p.shown;
  if (id === 'voice') return !!(voice && voice.room);   // by itself while in a room
  return oldShown()[id] !== false;
}

/** Not there at all now: no recording on a Mac, no quick switches without the game. */
function panelThere(id) {
  return !(id === 'rec' && state.mac) && !(id === 'quick' && !state.link);
}

function setPanel(id, patch) {
  if (!panels) panels = HUD.cleanPanels({});
  panels[id] = { ...panels[id], ...patch };
  fzo.setPanel(id, panels[id]);
  applyPanels();
}

function showPanel(id, on) {
  setPanel(id, { shown: on });
  if (on) raise($(id));
  if (id === 'gallery') { if (on) loadGallery(); else closeView(); }
}

/** The bar where it rests (it slides in, so its real place may still be a little higher). */
function barRect() {
  const r = $('bar').getBoundingClientRect(), z = Math.min(1.1, scale());
  return { left: (innerWidth - r.width) / 2, right: (innerWidth + r.width) / 2, bottom: 20 * z + r.height };
}

function raise(card) { card.style.zIndex = ++top_; }

function applyPanels() {
  for (const id of PANELS) {
    const on = panelShown(id) && panelThere(id), p = panels && panels[id];
    $(id).classList.toggle('hidden', !on);
    $(id).classList.toggle('locked', !!(p && p.lock));
    const b = document.querySelector(`#bar [data-p="${id}"]`);
    b.classList.toggle('on', on);
    b.hidden = !panelThere(id);
    const pin = $(id).querySelector('.pin');
    pin.classList.toggle('on', !!(p && p.lock));
    pin.title = t(p && p.lock ? '固定を外す' : '動かないように固定');
  }
  layoutCards();
}

/** Puts every panel in its place; the ones never moved: two columns left and right, the gallery between them. */
function layoutCards() {
  const W = innerWidth, H = innerHeight, M = 20, G = 12, z = scale();
  document.documentElement.style.setProperty('--z', z);
  const barBottom = barRect().bottom + G;
  const free = id => !$(id).classList.contains('hidden') && !(panels && panels[id].place) && !(dragging && dragging.id === id);
  const edge = {};
  for (const [side, ids] of [['l', ['perf', 'rec']], ['r', ['quick', 'voice']]]) {
    let y = M, off = M;
    edge[side] = M;
    for (const id of ids.filter(free)) {
      const c = $(id), w = c.offsetWidth, h = c.offsetHeight;
      if (y > M && y + h > H - M) { off += w + G; y = barBottom; }   // no room below: a second column, under the bar
      move(c, side === 'l' ? off : W - off - w, Math.max(0, Math.min(y, H - h)));
      edge[side] = off + w + G;
      y += h + G;
    }
  }
  const gal = $('gallery'), room = W - edge.l - edge.r;
  gal.style.width = Math.round(Math.max(360, Math.min(980, panels && panels.gallery.place ? W * 0.5 : room))) + 'px';
  if (free('gallery')) {
    const w = gal.offsetWidth;
    move(gal, Math.max(0, Math.min(W - w, edge.l + (room - w) / 2)), H - gal.offsetHeight - 48);
  }
  for (const id of PANELS) {
    const c = $(id), p = panels && panels[id].place;
    if (!p || c.classList.contains('hidden') || (dragging && dragging.id === id)) continue;
    const at = HUD.place(p, c.offsetWidth, c.offsetHeight, W, H);
    move(c, at.x, at.y);
  }
  coverWidgets();
}
function move(e, x, y) { e.style.left = Math.round(x) + 'px'; e.style.top = Math.round(y) + 'px'; }

const SVG = {
  grip: '<svg viewBox="0 0 10 16"><circle cx="2.5" cy="3" r="1.3"/><circle cx="7.5" cy="3" r="1.3"/><circle cx="2.5" cy="8" r="1.3"/><circle cx="7.5" cy="8" r="1.3"/><circle cx="2.5" cy="13" r="1.3"/><circle cx="7.5" cy="13" r="1.3"/></svg>',
  pin: '<svg viewBox="0 0 24 24"><path d="M9 3.5h6l-.8 6.2 3.3 3.8H6.5l3.3-3.8zM12 13.5V21"/></svg>',
  dots: '<svg viewBox="0 0 24 24"><circle class="fill" cx="5" cy="12" r="1.9"/><circle class="fill" cx="12" cy="12" r="1.9"/><circle class="fill" cx="19" cy="12" r="1.9"/></svg>',
  close: '<svg viewBox="0 0 24 24"><path d="M6.5 6.5l11 11M17.5 6.5l-11 11"/></svg>',
};
let menuFor = null;
for (const id of PANELS) {
  const card = $(id), head = card.querySelector('header');
  const grip = document.createElement('i');
  grip.className = 'grip';
  grip.innerHTML = SVG.grip;
  head.prepend(grip);
  const button = (cls, title, fn) => {
    const b = document.createElement('button');
    b.className = 'hb ' + cls;
    b.title = title;
    b.innerHTML = SVG[cls];
    b.onclick = fn;
    head.appendChild(b);
  };
  button('pin', '動かないように固定', () => setPanel(id, { lock: !(panels && panels[id].lock) }));
  button('dots', 'メニュー', e => openMenu(id, e.currentTarget));
  button('close', 'このパネルを隠す', () => showPanel(id, false));
  card.addEventListener('pointerdown', () => raise(card));
  head.addEventListener('pointerdown', e => {
    if (e.target.closest('button') || (panels && panels[id].lock)) return;
    startDrag(e, card, 20, (x, y, done) => {
      if (done) setPanel(id, { place: HUD.anchor(x, y, card.offsetWidth, card.offsetHeight, innerWidth, innerHeight) });
    }, id);
  });
  // rows come and go (the game's numbers, people): the panels below make room
  new ResizeObserver(() => { if (document.body.classList.contains('open')) layoutCards(); }).observe(card);
}

function openMenu(id, by) {
  const m = $('menu'), r = by.getBoundingClientRect();
  if (menuFor === id) { closeMenu(); return; }
  menuFor = id;
  $('menuLock').textContent = t(panels && panels[id].lock ? '固定を外す' : '動かないように固定');
  m.classList.add('on');
  move(m, Math.min(innerWidth - m.offsetWidth - 8, Math.max(8, r.right - m.offsetWidth)), Math.min(innerHeight - m.offsetHeight - 8, r.bottom + 6));
}
function closeMenu() { menuFor = null; $('menu').classList.remove('on'); }
$('menuLock').onclick = () => { setPanel(menuFor, { lock: !(panels && panels[menuFor].lock) }); closeMenu(); };
$('menuReset').onclick = () => { setPanel(menuFor, { place: null }); closeMenu(); };
$('menuHide').onclick = () => { showPanel(menuFor, false); closeMenu(); };
document.addEventListener('pointerdown', e => { if (menuFor && !e.target.closest('#menu, .dots')) closeMenu(); }, true);

// ---------------------------------------------------------------- dragging (panels and widgets)

/** to(x, y, done): called for every move and at the end; nothing is called for a plain click. */
function startDrag(e, item, margin, to, id, click) {
  if (e.button !== 0) return;
  const r = item.getBoundingClientRect(), dx = e.clientX - r.left, dy = e.clientY - r.top, sx = e.clientX, sy = e.clientY;
  let moved = false, at = { x: r.left, y: r.top };
  item.setPointerCapture(e.pointerId);
  const onMove = ev => {
    if (!moved && Math.hypot(ev.clientX - sx, ev.clientY - sy) < 4) return;
    if (!moved) { moved = true; dragging = { id, item }; document.body.classList.add('dragging'); item.classList.add('drag'); }
    const w = item.offsetWidth, h = item.offsetHeight, x = ev.clientX - dx, y = ev.clientY - dy;
    at = ev.altKey ? { x: Math.max(0, Math.min(innerWidth - w, x)), y: Math.max(0, Math.min(innerHeight - h, y)), gx: null, gy: null }
      : HUD.snap(x, y, w, h, innerWidth, innerHeight, margin);
    move(item, at.x, at.y);
    guide('guideX', 'left', at.gx, innerWidth);
    guide('guideY', 'top', at.gy, innerHeight);
    to(at.x, at.y, false);
  };
  const onEnd = ev => {
    item.removeEventListener('pointermove', onMove);
    item.removeEventListener('pointerup', onEnd);
    item.removeEventListener('pointercancel', onEnd);
    guide('guideX', 'left', null);
    guide('guideY', 'top', null);
    document.body.classList.remove('dragging');
    item.classList.remove('drag');
    dragging = null;
    if (moved) to(at.x, at.y, true);
    else if (click && ev.type === 'pointerup') click();
  };
  item.addEventListener('pointermove', onMove);
  item.addEventListener('pointerup', onEnd);
  item.addEventListener('pointercancel', onEnd);
}
function guide(id, side, at, full) {
  const g = $(id);
  g.classList.toggle('on', at != null);
  if (at != null) g.style[side] = Math.min(full - 1, Math.round(at)) + 'px';
}

// ---------------------------------------------------------------- the HUD's widgets
const wdg = {};
for (const id of HUD.WIDGETS) {
  const w = document.createElement('div');
  w.className = 'wdg';
  w.dataset.w = id;
  const tag = document.createElement('span');
  tag.className = 'tag';
  const box = HudView.make(id, () => putWidget(id));
  w.append(box, tag);
  $('widgets').appendChild(w);
  wdg[id] = { w, box, tag };
  w.addEventListener('pointerdown', e => startDrag(e, w, HUD.MARGIN, (x, y, done) => {
    const a = HUD.anchor(x, y, w.offsetWidth, w.offsetHeight, innerWidth, innerHeight);
    hud.layout[id] = { ...hud.layout[id], ...a };
    HudView.draw(box, viewOf(id), hud.layout[id]);   // it turns to the side it is on
    if (picked === id) putPop();
    if (done) { fzo.setWidget(id, hud.layout[id]); putWidget(id); }
  }, id, () => pick(picked === id ? null : id)));
}

/** What a widget shows here: the real thing, or a sample while the HUD is being arranged. */
function viewOf(id) {
  if (!hud.on[id]) return null;
  const v = hud.views[id];
  const out = v && (id !== 'toast' || v.length) ? v : editing ? HUD.samples(state.lang, hud.dvcOpts, hud.vcTop)[id] : null;
  return id === 'dvc' || id === 'vc' ? HUD.fit(out, hud.layout[id].s, innerHeight) : out;   // as in the HUD's windows
}

/** A widget that a panel lies over is hidden (half of it would look out from behind); notices are over the panels. */
function coverWidgets() {
  if (!editing) putWidget('toast');   // the panels have moved: a free spot again
  const cards = editing ? [] : PANELS.map($).filter(c => !c.classList.contains('hidden')).map(c => c.getBoundingClientRect());
  for (const id of HUD.WIDGETS) {
    const r = wdg[id].w.getBoundingClientRect();
    wdg[id].w.classList.toggle('covered', id !== 'toast' && !(dragging && dragging.id === id)
      && cards.some(c => r.left < c.right && r.right > c.left && r.top < c.bottom && r.bottom > c.top));
  }
}

/**
 * Notices outside of arranging: their own place would often be over a panel's title and buttons (the top right) for
 * seconds, so the first of a few spots where no panel (and if possible no other widget) lies: under the bar, their
 * place, the middle of the bottom and its corners.
 */
function toastSpot(w, h) {
  const W = innerWidth, H = innerHeight, M = 20, rect = e => e.getBoundingClientRect();
  const cards = PANELS.map($).filter(c => !c.classList.contains('hidden')).map(rect);
  const others = HUD.WIDGETS.filter(id => id !== 'toast').map(id => wdg[id].w).filter(e => !e.classList.contains('gone') && !e.classList.contains('covered')).map(rect);
  const spots = [{ x: (W - w) / 2, y: barRect().bottom + 12 }, HUD.place(hud.layout.toast, w, h, W, H),
    { x: (W - w) / 2, y: H - h - 44 }, { x: W - w - M, y: H - h - 44 }, { x: M, y: H - h - 44 }];
  const free = list => s => !list.some(c => s.x < c.right && s.x + w > c.left && s.y < c.bottom && s.y + h > c.top);
  return spots.find(free([...cards, ...others])) || spots.find(free(cards)) || spots[0];
}

function putWidget(id) {
  if (dragging && dragging.id === id) return;
  const { w, tag } = wdg[id];
  const at = id === 'toast' && !editing ? toastSpot(w.offsetWidth, w.offsetHeight)
    : HUD.place(hud.layout[id], w.offsetWidth, w.offsetHeight, innerWidth, innerHeight);
  move(w, at.x, at.y);
  tag.classList.toggle('under', at.y < 26);
  tag.classList.toggle('right', at.x > innerWidth / 2);
  if (picked === id) putPop();
}

function drawWidgets() {
  for (const id of HUD.WIDGETS) {
    const { w, box, tag } = wdg[id], v = viewOf(id);
    tag.textContent = t(NAMES[id]);
    HudView.draw(box, v, hud.layout[id]);
    w.classList.toggle('gone', box.classList.contains('empty'));
    putWidget(id);
    const b = document.querySelector(`#editBar [data-w="${id}"]`);
    b.classList.toggle('on', !!hud.on[id]);
    b.title = t(ABOUT[id]);
  }
  if (picked && !viewOf(picked)) pick(null);
  coverWidgets();
}

function setEditing(on) {
  editing = on;
  document.body.classList.toggle('edit', on);
  $('editBtn').classList.toggle('on', on);
  closeMenu();
  if (!on) { if (sliding) setLook({}, true); pick(null); }
  else closeView();
  drawWidgets();
}

function pick(id) {
  picked = id;
  for (const k of HUD.WIDGETS) wdg[k].w.classList.toggle('picked', k === id);
  $('pop').classList.toggle('on', !!id);
  if (!id) return;
  $('popName').textContent = t(NAMES[id]);
  $('popOn').classList.toggle('on', !!hud.on[id]);
  // exclusive fullscreen: no window can be seen over it (a game of 2.0.3 then draws its own lists; a newer one none)
  $('popNote').textContent = id === 'rec' ? '' : hud.old ? t('FzClient を新しくすると、ゲームの代わりにここで表示します')
    : hud.excl ? t(hud.oldDvc ? '全画面（F11）では見えないので、ゲームが表示します。ボーダーレスなら見えます'
      // a Mac has no Borderless (Windows only in FzClient)
      : state.mac ? '全画面（F11）では見えません。F11 でウィンドウに戻すと表示されます'
        : '排他フルスクリーンでは見えません。FzClient の設定で「Borderless Fullscreen」をオンにしてください') : '';
  popValues();
  popDvc();
  popTop();
  putPop();
}

/** Both VC widgets: who talks on top (Discord VC keeps it with its options, FzClient VC in a setting of its own). */
function popTop() {
  const vcw = picked === 'dvc' || picked === 'vc';
  $('popTopRow').hidden = !vcw;
  if (vcw) $('popTop').checked = picked === 'dvc' ? hud.dvcOpts.top : hud.vcTop !== false;
}
$('popTop').onchange = () => {
  const on = $('popTop').checked;
  if (picked === 'dvc') setDvc({ top: on });
  else if (picked === 'vc') {
    hud.vcTop = on;
    fzo.setVcTop(on);
    if (!hud.views.vc) drawWidgets();   // the sample follows at once (the real list comes back from the launcher)
  }
}

// ---------------------------------------------------------------- Discord VC's options (saved by the launcher: dvcOpts)
function popDvc() {
  const on = picked === 'dvc';
  $('popDvc').hidden = !on;
  if (!on) return;
  const o = hud.dvcOpts;
  document.querySelectorAll('#popDvc .pseg').forEach(g => {
    for (const b of g.querySelectorAll('button')) b.classList.toggle('on', +b.dataset.v === o[g.dataset.o]);
  });
  $('popMax').value = o.max;
  $('popMaxV').textContent = o.max ? String(o.max) : t('全員');
  $('popPill').value = Math.round(o.pill * 100);
  $('popPillV').textContent = Math.round(o.pill * 100) + '%';
  for (const c of document.querySelectorAll('#popDvc input[type="checkbox"]')) c.checked = !!o[c.dataset.o];
}

let dvcSliding = false;   // a slider of Discord VC's options is held (not saved yet)
/** save false: only shown here while a slider is held (saved when it is let go). */
function setDvc(patch, save = true) {
  hud.dvcOpts = HUD.cleanDvcOpts({ ...hud.dvcOpts, ...patch });
  dvcSliding = !save;
  popDvc();
  popTop();
  if (save) fzo.setDvcOpts(hud.dvcOpts);
  if (!hud.views.dvc) drawWidgets();   // the sample follows at once (the real list comes back from the launcher)
}
document.querySelectorAll('#popDvc .pseg').forEach(g => {
  for (const b of g.querySelectorAll('button')) b.onclick = () => setDvc({ [g.dataset.o]: +b.dataset.v });
});
for (const c of document.querySelectorAll('#popDvc input[type="checkbox"]')) c.onchange = () => setDvc({ [c.dataset.o]: c.checked });
$('popMax').oninput = () => setDvc({ max: +$('popMax').value }, false);
$('popMax').onchange = () => setDvc({ max: +$('popMax').value });
$('popPill').oninput = () => setDvc({ pill: +$('popPill').value / 100 }, false);
$('popPill').onchange = () => setDvc({ pill: +$('popPill').value / 100 });

function popValues() {
  const l = hud.layout[picked];
  $('popSize').value = l.s;
  $('popSizeV').textContent = l.s + '%';
  $('popAlpha').value = l.o;
  $('popAlphaV').textContent = l.o + '%';
}

/** Next to the widget, on the side with room. */
function putPop() {
  const r = wdg[picked].w.getBoundingClientRect(), p = $('pop'), w = p.offsetWidth, h = p.offsetHeight, G = 12;
  const x = r.right + G + w <= innerWidth - 8 ? r.right + G : r.left - G - w >= 8 ? r.left - G - w : Math.max(8, Math.min(innerWidth - w - 8, r.left));
  const beside = x >= r.right || x + w <= r.left;
  const bar = barRect(), min = x < bar.right && x + w > bar.left ? bar.bottom + 8 : 8;   // never over the bar
  // nor over the edit bar (its switches), as long as there is room above it
  const eb = $('editBar').getBoundingClientRect(), under = editing && x < eb.right && x + w > eb.left && eb.top - h - 8 >= min;
  const y = beside ? r.top : r.bottom + G + h <= innerHeight ? r.bottom + G : r.top - G - h;
  move(p, x, Math.max(min, Math.min((under ? eb.top : innerHeight) - h - 8, y)));
}

function setLook(patch, save) {
  if (!picked) return;
  hud.layout[picked] = HUD.cleanWidget(picked, { ...hud.layout[picked], ...patch });
  popValues();
  HudView.draw(wdg[picked].box, viewOf(picked), hud.layout[picked]);
  putWidget(picked);
  sliding = save ? null : picked;
  if (save) fzo.setWidget(picked, hud.layout[picked]);
}
$('popSize').oninput = () => setLook({ s: +$('popSize').value });
$('popSize').onchange = () => setLook({ s: +$('popSize').value }, true);
$('popAlpha').oninput = () => setLook({ o: +$('popAlpha').value });
$('popAlpha').onchange = () => setLook({ o: +$('popAlpha').value }, true);
for (const r of [$('popSize'), $('popAlpha')]) r.addEventListener('pointerup', () => { if (sliding) setLook({}, true); });
$('popReset').onclick = () => {
  hud.layout[picked] = HUD.cleanWidget(picked, null);
  if (picked === 'dvc') setDvc(HUD.DVC_OPTS);   // its options too
  if (picked === 'vc' && hud.vcTop === false) { hud.vcTop = true; fzo.setVcTop(true); popTop(); }
  setLook({}, true);
};
$('popOn').onclick = () => switchWidget(picked, false);

function switchWidget(id, on) {
  hud.on[id] = on;
  fzo.switchWidget(id, on);
  if (on && !editing) setEditing(true);   // turned on: there it is, ready to be placed
  else drawWidgets();
  if (on) pick(id);
}

$('editBtn').onclick = () => setEditing(!editing);
$('editDone').onclick = () => setEditing(false);
$('editReset').onclick = () => {
  for (const id of HUD.WIDGETS) { hud.layout[id] = HUD.cleanWidget(id, null); fzo.setWidget(id, hud.layout[id]); }
  pick(null);
  drawWidgets();
};

fzo.onHud(h => {
  if (dragging) { h.layout = hud.layout; h.panels = panels || h.panels; }   // what is being moved here counts
  // (the recording sends news every second: a held slider must not jump back to what is saved)
  else if (sliding && hud.layout[sliding]) h.layout = { ...h.layout, [sliding]: hud.layout[sliding] };
  if (dvcSliding) h.dvcOpts = hud.dvcOpts;
  hud = h;
  panels = h.panels;
  drawWidgets();
  applyPanels();
  if (picked === 'dvc' && !dvcSliding) popDvc();
  if (picked) popTop();
});

// ---------------------------------------------------------------- the bar
document.querySelectorAll('#bar [data-p]').forEach(b => {
  b.onclick = () => { if (editing) { setEditing(false); showPanel(b.dataset.p, true); } else showPanel(b.dataset.p, !panelShown(b.dataset.p)); };
});
document.querySelectorAll('#editBar [data-w]').forEach(b => { b.onclick = () => switchWidget(b.dataset.w, !hud.on[b.dataset.w]); });
$('closeBtn').onclick = () => close();

let clockTimer = null;
function drawClock() {
  const d = new Date();
  $('clock').textContent = d.getHours() + ':' + String(d.getMinutes()).padStart(2, '0');
}

/** Esc / a click beside everything: one step back; false = nothing was open, so the overlay closes. */
function stepBack() {
  if (menuFor) { closeMenu(); return true; }
  if (picked) { pick(null); return true; }
  if (editing) { setEditing(false); return true; }
  return false;
}

function deskOpen() {
  document.body.classList.add('open');
  document.body.classList.toggle('mac', !!state.mac);   // no recording and no Discord VC on a Mac
  drawClock();
  clearInterval(clockTimer);
  clockTimer = setInterval(drawClock, 5000);
  drawWidgets();
  applyPanels();
}
/** Closed: nothing of this page runs on behind the game. */
function deskClose() {
  clearInterval(clockTimer);
  document.body.classList.remove('open');
  if (editing) setEditing(false);
  pick(null);
  closeMenu();
}
window.addEventListener('blur', deskClose);
document.addEventListener('visibilitychange', () => { if (document.hidden) deskClose(); });
window.addEventListener('resize', () => { drawWidgets(); layoutCards(); });

// ---------------------------------------------------------------- the voice panel (FzClient VC)
const PEER = { connecting: '接続中…', failed: '接続できません' };
const SPEAKER = on => '<svg viewBox="0 0 24 24"><path class="fill" d="M3.5 9.2h3.8L12 5v14l-4.7-4.2H3.5z"/>'
  + (on ? '<path d="M15.5 9.5l5 5M20.5 9.5l-5 5"/>' : '<path d="M15.5 9.2a4 4 0 0 1 0 5.6M18 6.6a7.6 7.6 0 0 1 0 10.8"/>') + '</svg>';

function drawVoice() {
  const st = voice || {}, room = st.room;
  $('vcRoom').style.display = room ? '' : 'none';
  $('vcNone').style.display = room ? 'none' : '';
  $('vcNone').textContent = t(st.enabled ? '部屋に入ると、ここに話している人が出ます（部屋はゲームの VC 画面かランチャーから）' : 'FzClient VC はオフです。ランチャーの「VC」でオンにできます');
  $('vcCount').textContent = room ? t('{0} 人', room.members.length) : '';
  if (!room) return;
  const me = st.me ? st.me.uuid : '';
  $('vcTitle').textContent = room.title;
  $('vcError').textContent = st.error ? t(st.error) : '';
  $('vcError').style.display = st.error ? '' : 'none';
  const box = $('vcList');
  const rows = HUD.vcView(st);
  const have = new Map([...box.children].map(r => [r.dataset.id, r]));
  (rows ? rows.rows : []).forEach((m, i) => {
    let r = have.get(m.id);
    have.delete(m.id);
    if (!r) {
      r = document.createElement('div');
      r.className = 'vc-row';
      r.dataset.id = m.id;
      r.innerHTML = '<span class="ava"><span class="ini"></span></span><span class="nm"></span><small></small><button class="hb"></button>';
      r.querySelector('.ini').textContent = m.initial;
      if (m.avatar) {
        const img = document.createElement('img');
        img.alt = '';
        img.onerror = () => img.remove();
        img.src = m.avatar;
        r.firstChild.appendChild(img);
      }
      r.lastChild.onclick = () => fzo.vc('peer', { uuid: m.id, mute: !r.lastChild.classList.contains('on') });
    }
    if (box.children[i] !== r) box.insertBefore(r, box.children[i] || null);
    r.classList.toggle('talk', m.talking);
    r.querySelector('.nm').textContent = m.name;
    const peer = (st.peers || {})[m.id] || {};
    r.querySelector('small').textContent = m.id === me ? t('自分') : PEER[peer.state] ? t(PEER[peer.state]) : '';
    const b = r.lastChild;
    b.style.display = m.id === me ? 'none' : '';
    if (b.classList.contains('on') !== (m.icon === 'mute') || !b.firstChild) b.innerHTML = SPEAKER(m.icon === 'mute');
    b.classList.toggle('on', m.icon === 'mute');
    b.title = t(m.icon === 'mute' ? 'また聞く' : 'この人を聞こえなくする');
  });
  for (const r of have.values()) r.remove();
  $('vcMute').textContent = t(st.muted ? 'ミュートを解除' : 'ミュート');
  $('vcMute').classList.toggle('rec', !!st.muted);
}
$('vcMute').onclick = () => fzo.vc('mute', { on: !(voice && voice.muted) });
$('vcLeave').onclick = () => fzo.vc('leave');
fzo.onVc(st => {
  const was = !!(voice && voice.room);
  voice = st;
  drawVoice();
  if (was !== !!st.room) applyPanels();
});
