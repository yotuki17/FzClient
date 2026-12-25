'use strict';
/* global fz */
const $ = id => document.getElementById(id);
let info = null;
/** A Mac: no recording, no Windows tweaks, the window buttons are the Mac's own (style.css html.mac). */
const IS_MAC = fz.platform === 'darwin';
if (IS_MAC) {
  document.documentElement.classList.add('mac');
  // only the OptiFine part of the 最適化 page works on a Mac
  const optTab = document.querySelector('.nav[data-page="opt"]');
  if (optTab) optTab.textContent = 'OptiFine';
}
let busy = false;
let gameRunning = false;   // the game's process is there (busy is also true while it is being prepared)

// ---------------------------------------------------------------- helpers
let toastTimer;
function toast(text, err) {
  const t = $('toast');
  t.textContent = text;
  t.className = 'toast on' + (err ? ' err' : '');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.className = 'toast' + (err ? ' err' : ''); }, err ? 6000 : 3000);
}
/** Messages with a part that changes ("{0} のダウンロードが見つかりませんでした"): the pattern and its i18n key. */
const ERR_FORMS = [
  [/^(.+) のダウンロードが見つかりませんでした$/, '{0} のダウンロードが見つかりませんでした'],
  [/^ffmpeg が失敗しました（コード (-?\d+)）$/, 'ffmpeg が失敗しました（コード {0}）'],
];
const rawErr = e => String((e && e.message) || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
/**
 * An error from the launcher in the page's language. "…（HTTP 404）" keeps its code after the translated text; a raw
 * network error ("net::ERR_...", "HTTP 404: https://...") becomes plain words.
 */
function errText(e) {
  const raw = rawErr(e);
  if (EN[raw] != null) return t(raw);
  if (/^net::ERR_|^fetch failed|^HTTP \d{3}: https?:|getaddrinfo|ENOTFOUND|ECONNRESET|ECONNREFUSED|ETIMEDOUT/.test(raw)) return t('インターネットに接続できませんでした。接続を確認してね');
  const http = /^(.+?)（(HTTP [^）]*)）$/.exec(raw);
  if (http) return LANG === 'en' ? `${t(http[1])} (${http[2]})` : raw;
  for (const [re, key] of ERR_FORMS) { const m = re.exec(raw); if (m) return t(key, ...m.slice(1)); }
  return t(raw);
}
/** The sign-in was cancelled (the account dialog was closed): nothing went wrong. */
const isCancel = e => rawErr(e) === 'キャンセルしました';
function el(tag, cls, html) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (html != null) e.innerHTML = html;
  return e;
}
const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const headService = uuid => `https://mc-heads.net/avatar/${uuid}/64`;
// Faces are cut out of the player's real skin (asked from Mojang by the launcher, which keeps the last one on disk).
// The head service is only for players with the default skin: it keeps showing Steve for a while after a hiccup.
const faces = new Map();   // uuid -> data URL of the 64x64 face
function cutFace(png) {
  return new Promise(ok => {
    const im = new Image();
    im.onload = () => {
      // the skin unscaled, to read its pixels the way Minecraft does
      const src = document.createElement('canvas');
      src.width = 64;
      src.height = im.naturalHeight === 32 ? 32 : 64;
      const sg = src.getContext('2d');
      sg.drawImage(im, 0, 0);
      const face = sg.getImageData(8, 8, 8, 8);
      for (let i = 3; i < face.data.length; i += 4) face.data[i] = 255;   // the face layer is always solid
      // an old 64x32 skin whose hat area has no see-through pixel: Minecraft leaves that layer out
      let hat = true;
      if (src.height === 32) {
        const area = sg.getImageData(32, 0, 32, 16).data;
        hat = false;
        for (let i = 3; i < area.length; i += 4) if (area[i] < 128) { hat = true; break; }
      }
      const small = document.createElement('canvas');
      small.width = small.height = 8;
      const g8 = small.getContext('2d');
      g8.putImageData(face, 0, 0);
      if (hat) g8.drawImage(src, 40, 8, 8, 8, 0, 0, 8, 8);
      const c = document.createElement('canvas');
      c.width = c.height = 64;
      const g = c.getContext('2d');
      g.imageSmoothingEnabled = false;
      g.drawImage(small, 0, 0, 64, 64);
      ok(c.toDataURL('image/png'));
    };
    im.onerror = () => ok(null);
    im.src = png;
  });
}
/** Shows the player's face in img (nothing while it is unknown, e.g. offline with nothing kept). */
async function setFace(img, uuid) {
  img.dataset.uuid = uuid || '';
  if (!uuid) { img.removeAttribute('src'); img.classList.remove('ok'); return; }
  const known = faces.get(uuid);
  if (known) img.src = known; else { img.removeAttribute('src'); img.classList.remove('ok'); }
  let url = null;
  // offline accounts (name-based UUID, version 3) have no Mojang profile: the head service shows their default skin
  if (uuid.replace(/-/g, '')[12] !== '4') url = headService(uuid);
  else {
    try {
      const r = await fz.skins.of(uuid);
      if (r && r.skin) url = await cutFace(r.skin);
      else if (r && r.none) url = headService(uuid);
    } catch { /* keep what is shown */ }
  }
  if (img.dataset.uuid !== uuid) return;
  if (!url) {
    // Mojang did not answer and nothing is kept yet: ask again in a while (while this picture is still shown)
    setTimeout(() => { if (img.isConnected && img.dataset.uuid === uuid) setFace(img, uuid); }, 45000);
    return;
  }
  if (!url.startsWith('https:')) faces.set(uuid, url);
  if (img.getAttribute('src') !== url) img.src = url;
}

// ---------------------------------------------------------------- theme (home screen picker)
// <html data-theme> switches the colour variables in style.css. Kept in the settings, and in localStorage too so
// the right colours are there from the first frame.
// Own themes (theme-custom.js, edited in theme-editor.js) are a built-in theme plus changes: launcherTheme keeps the
// built-in one (the log window and main.js only know those), launcherCustomId says which own theme is on top of it.
let themeBase = 'dark';
let customThemes = [];   // clean copies (FzTheme.sanitizeList), as saved
let customId = '';       // the own theme in use, '' = just the built-in one
let themesLoaded = false;   // customThemes is the saved list (until then only the localStorage copy): the editor waits for it
let foreignThemes = [];  // saved themes from a newer launcher (v > 1): not shown, but kept when the list is saved again
/** Every background picture a saved theme uses (own and newer ones), for themebg.gc. */
function themeImages() {
  const ids = [];
  for (const x of customThemes.concat(foreignThemes)) {
    const im = x && x.bg && typeof x.bg === 'object' ? x.bg.image : null;
    if (typeof im === 'string' && /^[0-9a-f]{40}$/.test(im) && !ids.includes(im)) ids.push(im);
  }
  return ids.slice(0, 50);
}
function applyTheme(name) {
  const k = name && name !== 'dark' && FzTheme.BASES.includes(name) ? name : '';
  themeBase = k || 'dark';
  if (k) document.documentElement.dataset.theme = k; else delete document.documentElement.dataset.theme;
  markThemeButtons();
}
const activeCustom = () => customThemes.find(x => x.id === customId) || null;
/** The picker's ring: on the own theme in use, else on the built-in one. */
function markThemeButtons() {
  document.querySelectorAll('#themes button[data-theme], #themes .th-custom').forEach(b =>
    b.classList.toggle('on', customId ? b.dataset.custom === customId : b.dataset.theme === themeBase));
}
/** Shows an own theme (or none: only the built-in one), with its home layout. */
function showCustom(theme) {
  if (theme) { FzTheme.applyCustom(theme, applyTheme); FzTheme.setLayout(theme.layout); }
  else { FzTheme.clearCustom(); FzTheme.setLayout(null); }
  markThemeButtons();
}
/** The copy kept in localStorage, so the right look is there from the first frame. */
function keepThemeLocally() {
  try {
    localStorage.setItem('theme', themeBase);
    const c = activeCustom();
    if (c) localStorage.setItem('customTheme', JSON.stringify(c)); else localStorage.removeItem('customTheme');
  } catch { /* private */ }
}
/**
 * One button per own theme in the home picker, before the customize button (names only as title text). At most
 * SWATCHES of them (the one in use always among them) so the picker stays one row; the rest are in the editor.
 */
const SWATCHES = 5;
function renderCustomButtons() {
  const box = $('themes'), edit = $('thEdit');
  box.querySelectorAll('.th-custom').forEach(b => b.remove());
  const act = activeCustom();
  const shown = customThemes.filter(x => x !== act).slice(0, act ? SWATCHES - 1 : SWATCHES);
  if (act) shown.unshift(act);
  const more = customThemes.length - shown.length;
  edit.title = t('カスタマイズ') + (more > 0 ? ' (+' + more + ')' : '');
  for (const ct of customThemes.filter(x => shown.includes(x))) {
    const b = document.createElement('button');
    b.className = 'th-custom';
    b.dataset.custom = ct.id;
    b.title = ct.name;
    const c = ct.colors || FzTheme.baseColors(ct.base);
    b.style.setProperty('--c0', c.bg);
    b.style.setProperty('--c1', c.accent);
    b.style.setProperty('--c2', c.accent2);
    b.onclick = () => useTheme(ct.base, ct.id);
    box.insertBefore(b, edit);
  }
  markThemeButtons();
}
/** Switches to a built-in theme (id '') or an own one, and saves that. */
function useTheme(base, id) {
  if (document.body.classList.contains('te-open')) return;   // the editor is showing its own choice
  customId = id && customThemes.some(x => x.id === id) ? id : '';
  const c = activeCustom();
  if (c) showCustom(c); else { showCustom(null); applyTheme(base); }
  keepThemeLocally();
  fz.settings.set({ launcherTheme: themeBase, launcherCustomId: customId });
}
try { applyTheme(localStorage.getItem('theme') || 'dark'); } catch { applyTheme('dark'); }
try {
  const raw = localStorage.getItem('customTheme');
  const ct = raw ? FzTheme.sanitizeTheme(JSON.parse(raw)) : null;
  if (ct) { customThemes = [ct]; customId = ct.id; showCustom(ct); }
} catch { /* a broken copy: only the built-in theme until the settings are read */ }
fz.settings.get().then(st => {
  customThemes = FzTheme.sanitizeList(st.customThemes);
  foreignThemes = (Array.isArray(st.customThemes) ? st.customThemes : [])
    .filter(x => x && typeof x === 'object' && typeof x.v === 'number' && x.v > FzTheme.VERSION).slice(0, FzTheme.MAX_THEMES);
  themesLoaded = true;
  customId = customThemes.some(x => x.id === st.launcherCustomId) ? st.launcherCustomId : '';
  const c = activeCustom();
  if (c) showCustom(c); else { showCustom(null); applyTheme(FzTheme.BASES.includes(st.launcherTheme) ? st.launcherTheme : 'dark'); }
  renderCustomButtons();
  keepThemeLocally();
  showDecor(st.launcherDecor !== false);
  // pictures picked in the editor and then not saved (cancelled, or the launcher closed) are removed here
  if (Array.isArray(st.customThemes)) Promise.resolve().then(() => fz.theme.gcImages(themeImages())).catch(() => { /* next start */ });
});
document.querySelectorAll('#themes button[data-theme]').forEach(b => b.onclick = () => useTheme(b.dataset.theme, ''));

// ---------------------------------------------------------------- decoration (decor.js), switched in the settings
/** Shows or takes away the moon, the blossoms and the cloud edges. Kept in localStorage too: right from the first frame. */
function showDecor(on) {
  FzDecor.show(on);
  $('decorOn').classList.toggle('on', on);
  $('decorOn').setAttribute('aria-pressed', String(on));
  try { localStorage.setItem('decor', on ? 'on' : 'off'); } catch { /* private */ }
}
$('decorOn').onclick = () => { const on = !$('decorOn').classList.contains('on'); showDecor(on); save({ launcherDecor: on }); };
document.body.dataset.page = 'home';   // before the decoration comes: what belongs to the other pages is not there in the first frame
{
  let on = true;
  try { on = localStorage.getItem('decor') !== 'off'; } catch { /* private */ }
  showDecor(on);
}

// ---------------------------------------------------------------- window + navigation
$('wMin').onclick = () => fz.win.min();
$('wMax').onclick = () => fz.win.max();
$('wClose').onclick = () => fz.win.close();
// the light under the active tab slides to it
function navDrop() {
  const b = document.querySelector('.nav.on'), d = $('navDrop');
  if (!b || !d || !b.offsetWidth) return;
  d.style.left = b.offsetLeft + 'px';
  d.style.width = b.offsetWidth + 'px';
}
addEventListener('resize', navDrop);
document.querySelectorAll('.nav').forEach(b => b.onclick = () => {
  // a Mac's 最適化 tab is the OptiFine part only, which is for 1.8.9 as well
  if (b.dataset.page === 'opt' && IS_MAC && document.body.classList.contains('other-ver')) { toast(t('OptiFine は 1.8.9 だけです')); return; }
  document.querySelectorAll('.nav').forEach(x => x.classList.toggle('on', x === b));
  document.querySelectorAll('.page').forEach(p => p.classList.toggle('on', p.id === 'page-' + b.dataset.page));
  document.body.dataset.page = b.dataset.page;
  navDrop();
  homeSkinPause();
  if (b.dataset.page === 'mods' && $('tab-find').classList.contains('on') && !$('mrList').children.length) mrSearch(true);
  if (b.dataset.page === 'mods') { loadMods(true); fz.settings.get().then(st => { $('modAuto').checked = st.autoUpdateMods !== false; }); }
  if (b.dataset.page === 'shots') loadShots();
  if (b.dataset.page === 'vc') openVc();
  else stopVcTest();
  if (b.dataset.page === 'settings' && !IS_MAC) loadRecorder();
  if (b.dataset.page === 'skins') loadSkins();
  if (b.dataset.page === 'opt') { if (!IS_MAC) loadOpt(); loadOptiFine(); }
  if (b.dataset.page !== 'shots') closeShot(true);
  if (b.dataset.page !== 'mods' && $('modModal').classList.contains('on')) $('mdClose').onclick();
});

// In a wide window the screenshot preview and the mod details are a panel on the right (style.css): the page
// gets narrower while one of them is open, so nothing is hidden under it.
(function paneWatch() {
  const panes = [$('viewer'), $('modModal')];
  const sync = () => document.body.classList.toggle('pane-open', panes.some(p => p.classList.contains('on')));
  const mo = new MutationObserver(sync);
  for (const p of panes) mo.observe(p, { attributes: true, attributeFilter: ['class'] });
})();

// ---------------------------------------------------------------- background particles
(function stars() {
  const c = $('stars'), g = c.getContext('2d');
  const cols = ['92,225,230', '255,255,255', '232,62,206'];
  let pts = [];
  function size() {
    c.width = innerWidth; c.height = innerHeight;
    pts = Array.from({ length: 60 }, (_, i) => ({ x: Math.random() * c.width, y: Math.random() * c.height,
      s: .6 + Math.random() * 1.6, v: 4 + Math.random() * 10, p: Math.random() * 6.28, c: cols[i % 3] }));
  }
  size();
  addEventListener('resize', size);
  let last = performance.now();
  // an own theme can turn them off (<html data-nostars>): nothing is drawn or scheduled until it is on again
  let off = false;
  new MutationObserver(() => {
    const no = document.documentElement.hasAttribute('data-nostars');
    if (no === off) return;
    off = no;
    if (off) g.clearRect(0, 0, c.width, c.height);
    else { last = performance.now(); requestAnimationFrame(frame); }
  }).observe(document.documentElement, { attributes: true, attributeFilter: ['data-nostars'] });
  function frame(now) {
    if (off) return;
    const dt = Math.min(.1, (now - last) / 1000); last = now;
    if (!document.hidden) {
      g.clearRect(0, 0, c.width, c.height);
      for (const p of pts) {
        p.y -= p.v * dt; if (p.y < -5) { p.y = c.height + 5; p.x = Math.random() * c.width; }
        const a = .25 + .5 * (.5 + .5 * Math.sin(now / 450 + p.p * 3));
        g.fillStyle = `rgba(${p.c},${a.toFixed(2)})`;
        g.fillRect(p.x + Math.sin(now / 2500 + p.p) * 6, p.y, p.s, p.s);
      }
    }
    requestAnimationFrame(frame);
  }
  off = document.documentElement.hasAttribute('data-nostars');
  if (!off) requestAnimationFrame(frame);
})();

// ---------------------------------------------------------------- accounts
let accounts = { list: [], selected: '' };
function current() {
  return accounts.list.find(a => a.uuid === accounts.selected) || accounts.list[0];
}
async function loadAccounts() {
  const before = accounts.selected;
  accounts = await fz.accounts.list();
  if (before && before !== accounts.selected && $('page-skins').classList.contains('on')) { skinSel = null; loadSkins(); }
  const a = current();
  const img = $('acctFace');
  if (a) {
    img.onload = () => img.classList.add('ok');
    img.onerror = () => img.classList.remove('ok');
    setFace(img, a.uuid);
    $('acctInit').textContent = a.name[0].toUpperCase();
    $('who').textContent = a.name + (a.type === 'offline' ? t('（オフライン）') : '');
  } else {
    img.classList.remove('ok');
    setFace(img, null);
    $('acctInit').textContent = '?';
    $('who').textContent = t('アカウント未設定');
  }
  // the name plate under the player on the home screen
  $('homeName').textContent = a ? a.name : t('アカウント未設定');
  $('homeType').textContent = a ? (a.type === 'msa' ? t('Microsoft アカウント') : t('オフライン')) : t('クリックして追加');
  const hf = $('homeFace');
  hf.onload = () => hf.classList.add('ok');
  hf.onerror = () => hf.classList.remove('ok');   // no network: no broken picture
  hf.classList.remove('ok');
  setFace(hf, a ? a.uuid : null);
  homeSkin(a);
  dcRefresh();
  const list = $('acctList');
  list.innerHTML = '';
  if (!accounts.list.length) list.appendChild(el('div', 'empty', t('まだアカウントがありません')));
  for (const acc of accounts.list) {
    const row = el('div', 'card acc-row' + (a && acc.uuid === a.uuid ? ' sel' : ''),
      `<img class="acc-face" alt=""><div><b>${esc(acc.name)}</b><small>${acc.type === 'msa' ? 'Microsoft' : t('オフライン')}</small></div><button class="rm" title="${t('削除')}">✕</button>`);
    setFace(row.querySelector('.acc-face'), acc.uuid);
    row.onclick = async ev => {
      const x = ev.target.closest('.rm');
      if (x) {
        // the first click only asks (like the mods, skins and screenshots)
        if (!x.classList.contains('sure')) {
          x.classList.add('sure');
          x.textContent = t('本当?');
          setTimeout(() => { if (x.isConnected) { x.classList.remove('sure'); x.textContent = '✕'; } }, 3000);
          return;
        }
        try { await fz.accounts.remove(acc.uuid); toast(t('{0} を削除しました', acc.name)); } catch (e) { toast(errText(e), true); }
      } else await fz.accounts.select(acc.uuid);
      loadAccounts();
    };
    list.appendChild(row);
  }
}
$('acctBtn').onclick = () => $('acctModal').classList.add('on');
$('homePlate').onclick = () => $('acctModal').classList.add('on');

// ---------------------------------------------------------------- home: your player in 3D
let homeViewer = null;
let homeSkinFor = null;   // the account whose skin is shown
function homeViewerReady() {
  if (homeViewer || !window.skinview3d) return homeViewer;
  const canvas = $('homeSkin'), box = $('homeStage');
  try {
    homeViewer = new skinview3d.SkinViewer({ canvas, width: box.clientWidth || 300, height: box.clientHeight || 360 });
  } catch { return null; }   // no WebGL: the drawn player stays
  homeViewer.animation = new skinview3d.IdleAnimation();
  homeViewer.zoom = 0.8;
  homeViewer.fov = 35;
  if (homeViewer.controls) homeViewer.controls.enableZoom = false;
  homeViewer.playerObject.rotation.y = -0.45;   // turned a little towards the play button
  new ResizeObserver(() => { if (box.clientWidth && box.clientHeight) homeViewer.setSize(box.clientWidth, box.clientHeight); }).observe(box);
  homeSkinPause();
  return homeViewer;
}
/** No drawing while the home page is not shown or the window is minimized (e.g. while playing). */
function homeSkinPause() {
  if (homeViewer) homeViewer.renderPaused = document.hidden || document.body.dataset.page !== 'home';
}
document.addEventListener('visibilitychange', homeSkinPause);
let homeSkinStarted = false;   // the first fetch waits a moment, so starting the launcher stays quick
async function homeSkin(a, again) {
  const key = a ? a.uuid + ':' + a.type : '';
  if (key === homeSkinFor && !again) return;
  homeSkinFor = key;
  const stage = $('homeStage');
  // nothing is shown until the skin is in (also hides the last account's skin right away)
  const none = () => { stage.classList.remove('ready'); if (homeViewer) homeViewer.loadSkin(null); };
  if (!a || a.type !== 'msa') { none(); return; }
  if (!homeSkinStarted) { homeSkinStarted = true; await new Promise(r => setTimeout(r, 1500)); }
  if (homeSkinFor !== key) return;
  // not while the game is being started: that refreshes the account itself
  const starting = () => busy && !gameRunning;   // a running game is fine (e.g. the page was reloaded while playing)
  if (starting()) { homeSkinFor = null; none(); setTimeout(() => { if (!starting() && homeSkinFor === null) homeSkin(current()); }, 15000); return; }
  let skin = null;
  try { const cur = await fz.skins.current(); if (cur && cur.skin && cur.skin.image) skin = cur.skin; } catch { /* offline */ }
  if (!skin) {   // the account could not be asked: the skin Mojang shows for it (or the last one kept)
    try { const r = await fz.skins.of(a.uuid); if (r && r.skin) skin = { image: r.skin, variant: r.slim ? 'slim' : 'classic' }; } catch { /* nothing */ }
  }
  if (homeSkinFor !== key) return;   // switched account meanwhile
  const v = skin && homeViewerReady();
  if (!v) { none(); if (!skin) homeSkinFor = null; return; }   // no skin (offline): try again next time
  try {
    await v.loadSkin(skin.image, { model: skin.variant === 'slim' ? 'slim' : 'default' });
    if (homeSkinFor === key) stage.classList.add('ready');
  } catch { none(); homeSkinFor = null; }
}

/**
 * News lines "NEW：…" / "修正：…" / "改善：…" / "変更：…" become small cards with the tag on top. The tag comes from the
 * Japanese line (the English texts do not always start with "NEW:"), so this runs before translateDom and puts the
 * English text in itself, without its own "Fix:" and the like.
 */
const NEWS_TAGS = { NEW: 'new', 修正: 'fix', 改善: 'imp', 変更: 'chg' };
function newsCards() {
  document.querySelectorAll('.news li').forEach(li => {
    const all = li.textContent.trim();
    const m = all.match(/^(NEW|修正|改善|変更)\s*[：:]\s*/i);
    const kind = m ? (/^new$/i.test(m[1]) ? 'NEW' : m[1]) : null;
    let text = m ? all.slice(m[0].length) : all;
    if (LANG === 'en' && EN[all] != null) {
      text = EN[all].replace(/^(NEW|Fix(ed)?|Better|Faster|Improved|Change[ds]?)\s*[：:]\s*/i, '');
      text = text.charAt(0).toUpperCase() + text.slice(1);   // "Fix: lots of…" → "Lots of…" under the tag
    }
    li.textContent = '';
    if (kind) li.appendChild(el('span', 'tag ' + NEWS_TAGS[kind], esc(kind === 'NEW' ? 'NEW' : t(kind))));
    const p = el('p');
    p.textContent = text;
    li.appendChild(p);
    li.title = text;
  });
}
/** The Microsoft sign-in's code in the account dialog (or nothing: no sign-in waiting). */
function showMsaCode(r) {
  $('msaBtn').disabled = !!r || !(info && info.msa);
  $('msaNote').textContent = r ? t('ブラウザで {0} が開きます。このコードを入力してログインしてください。', r.url) : '';
  $('msaCode').textContent = r ? r.code : '';
  $('msaCopy').hidden = !r;
}
$('acctClose').onclick = () => {
  $('acctModal').classList.remove('on');
  // closing the dialog cancels a sign-in that waits for its code (quietly: nothing went wrong)
  if ($('msaCode').textContent || $('msaBtn').disabled) {
    fz.accounts.msaCancel();
    if (info && info.msa) showMsaCode(null);
  }
};
$('acctModal').onclick = e => { if (e.target === $('acctModal')) $('acctClose').onclick(); };
$('msaCopy').onclick = async () => {
  try {
    if (!(await fz.copyText($('msaCode').textContent))) throw new Error('no');
    toast(t('コードをコピーしました'));
  } catch { toast(t('コピーできませんでした'), true); }
};
$('offAdd').onclick = async () => {
  try {
    const a = await fz.accounts.offline($('offName').value.trim());
    $('offName').value = '';
    toast(t('{0} を追加しました', a.name));
    loadAccounts();
  } catch (e) { toast(errText(e), true); }
};
$('msaBtn').onclick = async () => {
  try {
    $('msaBtn').disabled = true;
    const r = await fz.accounts.msaStart();
    // the dialog was closed while the code was being asked for: that sign-in is not wanted any more
    if (!$('acctModal').classList.contains('on')) { fz.accounts.msaCancel(); showMsaCode(null); return; }
    showMsaCode(r);
    // the launcher already put the code on the clipboard: it only has to be pasted on the page that opens
    if (r.copied) toast(t('コードをコピーしました'));
  } catch (e) {
    $('msaBtn').disabled = false;
    if (!isCancel(e)) toast(errText(e), true);
  }
};
fz.accounts.onMsaDone(d => {
  showMsaCode(null);
  if (d.ok) { toast(t('{0} でログインしました', d.account.name)); loadAccounts(); $('acctModal').classList.remove('on'); }
  else if (!d.cancelled && !isCancel(d.error)) toast(errText(d.error), true);
});

// ---------------------------------------------------------------- version (1.8.9 with FzClient, or another one with Fabric)
let versions = { current: '1.8.9', fzVersion: '1.8.9', installed: [], installing: null };
let available = null;      // downloadable versions (asked when the dialog opens; null = not known / offline)
let verError = '';         // why the last download failed (stays until the next try)
/** The Play card, the big number and the MOD page for the version picked. */
function showVersion() {
  const v = versions.current, fz = v === versions.fzVersion;
  $('verText').textContent = 'Minecraft ' + v + (fz ? ' · Forge' : ' · Fabric');
  $('bigNum').textContent = v;
  $('eyebrow').textContent = fz ? '1.8.9 PVP CLIENT' : 'FABRIC · ' + v;
  document.body.classList.toggle('other-ver', !fz);
  // the MOD page follows: its search is for this version (CurseForge only for 1.8.9)
  $('mrQuery').placeholder = fz ? t('MOD を検索（Forge 1.8.9 対応のものだけ表示）') : t('MOD を検索（Fabric {0} 対応のものだけ表示）', v);
  if (shownVer !== v) {
    shownVer = v;
    mrToken++;
    $('mrList').innerHTML = '';
    $('mrMore').parentElement.hidden = true;
    if (!fz && mrSrc === 'curseforge') document.querySelector('#mrSource button[data-src="modrinth"]').click();
    else if ($('tab-find').classList.contains('on') && document.body.dataset.page === 'mods') mrSearch(true);
    if ($('page-mods').classList.contains('on')) loadMods();
  }
}
var shownVer = null;
async function loadVersions() {
  try { versions = await fz.versions.list(); } catch (e) { /* keep the last */ }
  showVersion();
  // a download going on (also one started before this page was reloaded): its bar
  if (versions.installing) {
    $('verProg').classList.add('on');
    if (versions.progress) showVerProgress(versions.progress);
    else $('verStatus').textContent = t('{0} をダウンロード中…', versions.installing);
  } else $('verProg').classList.remove('on');
  renderVersions();
}
async function loadAvailable() {
  try { available = await fz.versions.available(); } catch { available = null; }
  renderVersions();
}
function renderVersions() {
  const list = $('verList');
  list.innerHTML = '';
  const row = (id, sub) => {
    const c = el('div', 'card clickable' + (id === versions.current ? ' sel' : ''));
    c.appendChild(el('div', '', '<b>Minecraft ' + esc(id) + '</b><small>' + esc(sub) + '</small>'));
    if (id === versions.current) c.appendChild(el('span', 'pill', esc(t('選択中'))));
    c.onclick = async () => {
      if (busy) { toast(t('ゲームを閉じてから切り替えてください'), true); return; }
      if (versions.installing) { toast(t('ほかのバージョンをダウンロード中です'), true); return; }
      try {
        await fz.versions.select(id);
        versions.current = id;
        showVersion();
        renderVersions();
      } catch (e) { toast(errText(e), true); }
    };
    list.appendChild(c);
  };
  row(versions.fzVersion, t('FzClient（Forge）'));
  for (const id of versions.installed.slice().sort((a, b) => b.localeCompare(a, undefined, { numeric: true }))) row(id, t('Fabric + 軽量化 MOD'));
  const sel = $('verAvail');
  const keep = sel.value;
  sel.innerHTML = '';
  const avail = (available || []).filter(id => !versions.installed.includes(id));
  for (const id of avail) { const o = el('option'); o.value = id; o.textContent = id; sel.appendChild(o); }
  if (keep && avail.includes(keep)) sel.value = keep;
  $('verGet').disabled = !avail.length || !!versions.installing;
  if (versions.installing) return;
  if (verError) $('verStatus').textContent = verError;
  else if (available === null) $('verStatus').textContent = $('verModal').classList.contains('on') ? t('バージョンの一覧を取得中…') : '';
  else if (!available.length) $('verStatus').textContent = t('バージョンの一覧を取得できませんでした。インターネット接続を確認してね');
  else $('verStatus').textContent = '';
}
$('verBtn').onclick = () => { $('verModal').classList.add('on'); loadVersions(); loadAvailable(); };
$('verClose').onclick = () => $('verModal').classList.remove('on');
$('verMods').onclick = () => fz.open.folder('playmods');
$('verModal').onclick = e => { if (e.target === $('verModal')) $('verClose').onclick(); };
$('verGet').onclick = async () => {
  const id = $('verAvail').value;
  if (!id) return;
  if (busy) { toast(t('ゲームを閉じてからダウンロードしてください'), true); return; }
  $('verGet').disabled = true;
  versions.installing = id;
  verError = '';
  ownInstall = true;
  $('verProg').classList.add('on');
  $('verBar').style.width = '0%';
  $('verStatus').textContent = t('{0} をダウンロード中…', id);
  try {
    await fz.versions.install(id);
    toast(t('Minecraft {0} を入れました', id));
    $('verStatus').textContent = '';
  } catch (e) {
    verError = errText(e);
    toast(verError, true);
  } finally {
    ownInstall = false;
    versions.installing = null;
    loadVersions();
  }
};
function showVerProgress(p) {
  const frac = p.bytesTotal ? p.bytesDone / p.bytesTotal : p.total ? p.done / p.total : 0;
  $('verBar').style.width = Math.round(Math.min(1, frac) * 100) + '%';
  $('verStatus').textContent = t(p.stage) + (p.bytesTotal ? ' · ' + fmtMb(p.bytesDone) + ' / ' + fmtMb(p.bytesTotal) : p.total > 1 ? ' · ' + p.done + ' / ' + p.total : '');
}
fz.versions.onProgress(p => {
  $('verProg').classList.add('on');
  showVerProgress(p);
});
// picked / downloaded (also a download started before this page was reloaded)
fz.versions.onChanged(d => {
  if (d && d.failed && !launchingVer()) verError = errText(d.error || '');
  loadVersions();
});
/** This page is waiting for its own download (its catch shows the error itself). */
function launchingVer() { return ownInstall; }
let ownInstall = false;
loadVersions();

// ---------------------------------------------------------------- play
const fmtMb = b => (b / 1048576).toFixed(1) + ' MB';
// The Play card has four states: idle, preparing (downloads...), playing and "ended badly". The launcher keeps them
// too (game:status), so a reloaded page (language change, Ctrl+R) comes back the way it was.
let launchingHere = false;   // this page waits for fz.game.launch() (a reloaded one does not)
function showLaunching() {
  busy = true;
  gameRunning = false;
  $('play').disabled = true;
  $('playLabel').textContent = t('準備中…');
  $('progress').classList.add('on');
}
function showPlaying() {
  busy = true;
  gameRunning = true;
  $('play').disabled = true;
  $('playLabel').textContent = t('プレイ中');
  $('progress').classList.add('on');
  $('bar').style.width = '100%';
  $('status').textContent = t('Minecraft を起動しました');
  statusKillButton();
}
function showIdle() {
  busy = false;
  gameRunning = false;
  $('play').disabled = false;
  $('playLabel').textContent = t('プレイ');
  $('progress').classList.remove('on');
}
/** quiet: a reloaded page showing it again (the toast was already seen) */
function showFailed(e, quiet) {
  showIdle();
  $('status').textContent = t('起動できませんでした');
  statusLogButton('game');
  if (!quiet) toast(errText(e), true);
}
/** How the last game ended: nothing when it was closed normally (or stopped here), else the code, a guess at the cause and the log. */
function showExit(s) {
  showIdle();
  const st = $('status');
  st.textContent = '';
  if (s.stopped || !(s.code || s.crash)) return;
  if (s.hint) st.appendChild(el('div', 'crashhint', esc(t(s.hint))));
  st.appendChild(document.createTextNode(s.code ? t('Minecraft が終了しました（コード {0}）', s.code) : t('Minecraft がクラッシュしました')));
  // the log is one click away (the crash report when there is one)
  statusLogButton(s.crash ? 'crash' : 'game');
}
$('play').onclick = async () => {
  if (busy) return;
  if (!current()) { $('acctModal').classList.add('on'); return; }
  showLaunching();
  $('status').textContent = '';
  launchingHere = true;
  try {
    await fz.game.launch();
    showPlaying();
  } catch (e) {
    showFailed(e);
  } finally {
    launchingHere = false;
  }
};
/** "ログを見る" after the status line on the home screen: opens the log window (main.js: openLogWindow). */
function statusLogButton(source) {
  const b = el('button', 'logbtn', esc(t('ログを見る')));
  b.onclick = () => fz.logs.view(source);
  $('status').appendChild(b);
}
/** "強制終了" while the game runs: ends a frozen game without the Task Manager (the second click does it). */
function statusKillButton() {
  const b = el('button', 'logbtn kill', esc(t('強制終了')));
  b.title = t('固まったゲームを終わらせます（保存していないものは消えます）');
  let timer = null;
  const disarm = () => { clearTimeout(timer); b.classList.remove('sure'); b.textContent = t('強制終了'); };
  b.onclick = async () => {
    if (!b.classList.contains('sure')) {
      b.classList.add('sure');
      b.textContent = t('もう一度押すと終了');
      timer = setTimeout(() => { if (!b.disabled) disarm(); }, 3000);
      return;
    }
    clearTimeout(timer);
    b.disabled = true;
    // the game ends (game:state then redraws the status line); if it could not be ended, the button starts over
    let ok = false;
    try { ok = await fz.game.kill(); } catch (e) { toast(errText(e), true); }
    if (!ok && b.isConnected) { b.disabled = false; disarm(); }
  };
  $('status').appendChild(b);
}
function showProgress(p) {
  const frac = p.bytesTotal ? p.bytesDone / p.bytesTotal : (p.total ? p.done / p.total : 0);
  $('bar').style.width = Math.round(frac * 100) + '%';
  $('playLabel').textContent = p.stage === '起動中' ? t('起動中…') : t('ダウンロード中…');
  $('status').textContent = p.bytesTotal
    ? `${t(p.stage)}  ${fmtMb(p.bytesDone)} / ${fmtMb(p.bytesTotal)}`
    : `${t(p.stage)}  ${p.done} / ${p.total}`;
}
fz.game.onProgress(showProgress);
fz.game.onState(s => {
  if (s.running) showPlaying();
  else if (s.failed != null) { if (!launchingHere) showFailed(s.failed); }   // the page that pressed Play shows it itself
  else showExit(s);
});

// ---------------------------------------------------------------- mods
const fmtNum = n => n >= 1e6 ? (n / 1e6).toFixed(1) + 'M' : n >= 1e3 ? (n / 1e3).toFixed(0) + 'K' : String(n);
let modsBusy = false;

document.querySelectorAll('.tab').forEach(b => b.onclick = () => {
  document.querySelectorAll('.tab').forEach(x => x.classList.toggle('on', x === b));
  document.querySelectorAll('.tabpage').forEach(p => p.classList.toggle('on', p.id === 'tab-' + b.dataset.tab));
  if (b.dataset.tab === 'find' && !$('mrList').children.length) mrSearch(true);
  if (b.dataset.tab === 'have') loadMods();
});

/** A mod's picture: from Modrinth / CurseForge, else the one inside the jar (mods added by hand), else its first letter. */
const modIcon = m => (m.project && m.project.icon) || m.icon || '';
function icon(src, name, pixel) {
  if (src) { const i = el('img', 'ico' + (pixel ? ' px' : '')); i.src = src; i.alt = ''; return i; }
  return el('div', 'ico blank', esc((name || '?').slice(0, 1).toUpperCase()));
}

/**
 * Mods that do the same job as a part of FzClient (with both on, the same thing happens twice) or that are known to
 * cost a lot of FPS where many players are. Matched on the file name and the site's title.
 */
const MOD_NOTES = [
  [/autogg/i, 'FzClient の Auto GG と同じ機能です（両方 ON だと GG が 2 回出ます）'],
  [/inventory ?hud/i, 'FzClient の Armor / Potions / Item Counter と同じ表示です'],
  [/keystrokes/i, 'FzClient の Keystrokes と同じ表示です'],
  [/toggle ?sprint/i, 'FzClient の Toggle Sprint と同じ機能です'],
  [/old ?animations|animatium/i, 'FzClient の Animations と同じ機能です'],
  [/item ?physic/i, 'FzClient の Item Physics と同じ機能です'],
  [/hitbox/i, 'FzClient の Hitbox と同じ機能です'],
  [/patcher/i, 'FzClient の Performance / Bug Fixes と同じ所を変えます'],
  [/skin ?layers/i, '人が多い場所（ロビーなど）では重くなります'],
  [/optifine/i, 'OptiFine の入れ直しと設定は「最適化」ページでできます'],
];
function modNote(m) {
  if (m.managed) return t('ランチャーが自動で入れる軽量化 MOD です（OFF にすると使われません）');
  if (document.body.classList.contains('other-ver')) return '';   // the notes are about 1.8.9 and FzClient
  const hit = MOD_NOTES.find(([re]) => re.test(m.file) || re.test(m.name));
  return hit ? t(hit[1]) : '';
}

let modsToken = 0;
async function loadMods(checkUpdates) {
  const token = ++modsToken;
  const list = $('modList');
  let mods;
  try { mods = await fz.mods.installed(!!checkUpdates); } catch (e) { if (token === modsToken) toast(errText(e), true); return; }
  if (token !== modsToken) return;   // a newer list (the version was switched) is on its way or shown
  list.innerHTML = '';
  if (!mods.length) list.appendChild(el('div', 'empty', t('ほかの MOD はまだありません。「MOD を探す」から入れられます。')));
  const updatable = mods.filter(m => m.update && !m.pinned);
  $('modUpdateAll').disabled = !updatable.length;
  $('modUpdateAll').textContent = updatable.length ? t('すべて更新（{0}）', updatable.length) : t('すべて更新');
  for (const m of mods) {
    const row = el('div', 'card clickable' + (m.enabled ? '' : ' off'));
    row.dataset.file = m.file;
    row.title = t('クリックで詳細');
    // the buttons in the row do their own thing; anywhere else opens the details
    row.onclick = ev => { if (!ev.target.closest('button')) openModDetails(m); };
    row.appendChild(icon(modIcon(m), m.name, !(m.project && m.project.icon) && m.iconPixel));
    const ver = m.version ? m.version.number : t('手動で追加');
    const src = m.source === 'curseforge' ? '<span class="src">CurseForge</span>' : '';
    const pin = m.pinned ? `<span class="pin">${esc(t('固定'))}</span>` : m.managed ? `<span class="pin">${esc(t('自動'))}</span>` : '';
    const note = modNote(m);
    row.appendChild(el('div', null, `<b>${esc(m.name)}${src}${pin}</b><small>${esc(ver)} · ${(m.size / 1024).toFixed(0)} KB</small>`
      + (note ? `<small class="warn">⚠ ${esc(note)}</small>` : '')));
    if (m.update) {
      row.appendChild(el('span', 'tag', esc(t('更新あり {0}', m.update.number))));
      const up = el('button', 'btn mini primary', esc(t('更新')));
      up.onclick = () => runUpdate([m.file]);
      row.appendChild(up);
    }
    const sw = el('button', 'sw' + (m.enabled ? ' on' : ''));
    sw.title = m.enabled ? 'ON' : 'OFF';
    sw.onclick = async () => {
      try {
        await fz.mods.toggle(m.file);
        // the details panel may show this mod; toggling renames the jar (foo.jar <-> foo.jar.disabled)
        if (mdMod && mdMod.file === m.file) await refreshModDetails(m.enabled ? m.file + '.disabled' : m.file.replace(/\.disabled$/i, ''));
        else loadMods();
      } catch (e) { toast(errText(e), true); }
    };
    row.appendChild(sw);
    if (m.managed) { list.appendChild(row); continue; }   // put back by the launcher: OFF instead of deleting
    const del = el('button', 'iconbtn', '🗑');
    del.title = t('削除（ごみ箱へ）');
    del.onclick = async () => {
      if (!del.classList.contains('sure')) { del.classList.add('sure'); del.textContent = t('本当?'); setTimeout(() => { del.classList.remove('sure'); del.textContent = '🗑'; }, 3000); return; }
      try { await fz.mods.remove(m.file); toast(t('{0} をごみ箱に移しました', m.name)); loadMods(); } catch (e) { toast(errText(e), true); }
    };
    row.appendChild(del);
    list.appendChild(row);
  }
  markModRow();
}

/** Highlights the mod whose details are open (useful when they are the panel next to the list). */
function markModRow() {
  document.querySelectorAll('#modList .card').forEach(r => r.classList.toggle('sel', !!mdMod && r.dataset.file === mdMod.file));
}

// ---------------------------------------------------------------- one mod's details
let mdMod = null;      // the mod shown in the dialog
let mdVersions = [];   // its versions on the site, newest first

function modPage(m) {
  if (!m.project) return '';
  if (m.project.url) return m.project.url;
  return m.source === 'curseforge' ? '' : `https://modrinth.com/mod/${encodeURIComponent(m.project.slug || m.project.id)}`;
}

function fillModDetails(m) {
  mdMod = m;
  markModRow();
  const ico = $('mdIcon');
  ico.innerHTML = '';
  ico.appendChild(icon(modIcon(m), m.name, !(m.project && m.project.icon) && m.iconPixel));
  $('mdName').textContent = m.name;
  const from = m.source === 'curseforge' ? 'CurseForge' : m.source === 'modrinth' ? 'Modrinth' : t('手動で追加');
  $('mdMeta').textContent = `${from} · ${m.version ? m.version.number : ''}${m.version ? ' · ' : ''}`
    + t('ファイル: {0} · {1} KB', m.file.replace(/\.disabled$/i, ''), (m.size / 1024).toFixed(0));
  const note = modNote(m);
  $('mdWarn').textContent = note ? '⚠ ' + note : '';
  $('mdWarn').style.display = note ? '' : 'none';
  $('mdOn').classList.toggle('on', m.enabled);
  const site = !!m.project && !m.managed;   // managed: the launcher picks its version
  $('mdAutoRow').style.display = site ? '' : 'none';
  $('mdVerSec').style.display = site ? '' : 'none';
  $('mdAuto').classList.toggle('on', !m.pinned);
  $('mdPage').style.display = modPage(m) ? '' : 'none';
  $('mdDel').classList.remove('sure');
  $('mdDel').textContent = t('削除');
  $('mdDel').style.display = m.managed ? 'none' : '';
}

async function loadModVersions(m) {
  const sel = $('mdVer');
  sel.innerHTML = `<option>${esc(t('バージョンを読み込み中…'))}</option>`;
  sel.disabled = true;
  $('mdVerApply').disabled = true;
  mdVersions = [];
  try {
    const r = await fz.mods.versions(m.file);
    if (mdMod !== m) return;   // another mod was opened meanwhile
    mdVersions = r.list;
    sel.innerHTML = '';
    r.list.forEach((v, i) => {
      const tags = [i === 0 ? t('最新') : '', v.id === r.current ? t('いま入っている版') : '', v.type !== 'release' ? v.type : '']
        .filter(Boolean).join(', ');
      const day = v.date ? new Date(v.date).toLocaleDateString() : '';
      const o = el('option', null, esc(`${v.number}${tags ? `（${tags}）` : ''}  ${day}`));
      o.value = v.id;
      if (v.id === r.current) o.selected = true;
      sel.appendChild(o);
    });
    sel.disabled = !r.list.length;
    $('mdVerApply').disabled = !r.list.length;
  } catch (e) {
    if (mdMod !== m) return;
    sel.innerHTML = `<option>${esc(t('バージョンを読み込めませんでした'))}</option>`;
    toast(errText(e), true);
  }
}

function openModDetails(m) {
  fillModDetails(m);
  $('modModal').classList.add('on');
  if (m.project) loadModVersions(m);
}

/** Re-reads the list and shows the (possibly renamed) jar again in the dialog. */
async function refreshModDetails(file) {
  await loadMods();
  const list = await fz.mods.installed(false);
  const m = list.find(x => x.file === file);
  if (m) fillModDetails(m);
  else $('modModal').classList.remove('on');
  return m;
}

$('mdClose').onclick = () => { $('modModal').classList.remove('on'); mdMod = null; markModRow(); };
$('modModal').onclick = e => { if (e.target === $('modModal') && !docked()) $('mdClose').onclick(); };
$('mdOn').onclick = async () => {
  const m = mdMod;
  try {
    await fz.mods.toggle(m.file);
    // toggling renames the jar: foo.jar <-> foo.jar.disabled
    await refreshModDetails(m.enabled ? m.file + '.disabled' : m.file.replace(/\.disabled$/i, ''));
  } catch (e) { toast(errText(e), true); }
};
$('mdAuto').onclick = async () => {
  const m = mdMod;
  try {
    await fz.mods.pin(m.file, !m.pinned);
    toast(t(m.pinned ? '{0} を自動で更新します' : '{0} は自動で更新しません', m.name));
    await refreshModDetails(m.file);
  } catch (e) { toast(errText(e), true); }
};
$('mdVerApply').onclick = async () => {
  const m = mdMod;
  const id = $('mdVer').value;
  const v = mdVersions.find(x => x.id === id);
  if (!v || (m.version && m.version.id === id)) return;
  if (v.external) { toast(t('この版は CurseForge のサイトからしかダウンロードできません'), true); return; }
  // anything but the newest would be undone by the next update: pin it; picking the newest unpins
  const older = mdVersions[0] && mdVersions[0].id !== id;
  $('mdVerApply').disabled = true;
  try {
    const file = await fz.mods.setVersion(m.file, id, older);
    toast(t('{0} を {1} にしました', m.name, v.number) + (older ? ' — ' + t('古い版なので自動更新を止めました') : ''));
    const now = await refreshModDetails(file);
    if (now) loadModVersions(now);
  } catch (e) {
    toast(errText(e), true);
    $('mdVerApply').disabled = false;
  }
};
$('mdPage').onclick = () => { const u = mdMod && modPage(mdMod); if (u) fz.open.url(u); };
$('mdConfig').onclick = () => fz.open.folder('config');
$('mdDel').onclick = async () => {
  const b = $('mdDel'), m = mdMod;
  if (!b.classList.contains('sure')) {
    b.classList.add('sure');
    b.textContent = t('本当?');
    setTimeout(() => { if (mdMod === m) { b.classList.remove('sure'); b.textContent = t('削除'); } }, 3000);
    return;
  }
  try {
    await fz.mods.remove(m.file);
    toast(t('{0} をごみ箱に移しました', m.name));
    $('modModal').classList.remove('on');
    mdMod = null;
    loadMods();
  } catch (e) { toast(errText(e), true); }
};

async function runUpdate(files) {
  if (modsBusy) return;
  modsBusy = true;
  toast(t('更新中…'));
  try {
    const n = await fz.mods.update(files);
    toast(n ? t('{0} 個の MOD を更新しました', n) : t('すべて最新です'));
  } catch (e) { toast(errText(e), true); }
  modsBusy = false;
  loadMods(true);
}
$('modUpdateAll').onclick = () => runUpdate(null);
$('modCheck').onclick = async () => { toast(t('更新を確認中…')); await loadMods(true); if ($('modUpdateAll').disabled) toast(t('すべて最新です')); };
/** One toast for jars added by drop or "ファイルから追加" (a second toast would replace the first at once). */
function modAddResult(r) {
  if (r.added) {
    document.querySelector('#page-mods .tab[data-tab="have"]').click();
    loadMods();
  }
  const names = l => l.slice(0, 3).map(s => s.name).join(', ') + (l.length > 3 ? ' …' : '');
  const notJar = r.skipped.filter(s => s.why === 'notjar'), there = r.skipped.filter(s => s.why === 'there');
  const failed = r.skipped.filter(s => !['notjar', 'there', 'skip'].includes(s.why));   // 'skip': the user said no
  const msg = [];
  if (r.added) msg.push(t('{0} 個の MOD を追加しました', r.added));
  if (notJar.length) msg.push(t('MOD の jar ではないので入れませんでした: {0}', names(notJar)));
  if (there.length) msg.push(t('もう MOD フォルダにあります: {0}', names(there)));
  if (failed.length) msg.push(failed[0].name + ': ' + errText(failed[0].why));
  if (msg.length) toast(msg.join(' / '), notJar.length + there.length + failed.length > 0);
}
$('modAdd').onclick = async () => {
  try { modAddResult(await fz.mods.add()); } catch (e) { toast(errText(e), true); }
};
$('modFolder').onclick = () => fz.open.folder('mods');

// drop .jar files anywhere on the MOD page
(function modDrop() {
  const page = $('page-mods');
  const files = e => [...(e.dataTransfer ? e.dataTransfer.items : [])].some(i => i.kind === 'file');
  page.addEventListener('dragover', e => { if (!files(e)) return; e.preventDefault(); page.classList.add('drop'); });
  page.addEventListener('dragleave', e => { if (!page.contains(e.relatedTarget)) page.classList.remove('drop'); });
  page.addEventListener('drop', async e => {
    e.preventDefault();
    page.classList.remove('drop');
    const list = [...e.dataTransfer.files];
    if (!list.length) return;
    try { modAddResult(await fz.mods.addDropped(list)); } catch (err) { toast(errText(err), true); }
  });
})();
$('modAuto').onchange = () => save({ autoUpdateMods: $('modAuto').checked });
fz.mods.onAutoUpdated(n => toast(t('{0} 個の MOD を更新しました', n)));

// MOD search: Modrinth or CurseForge (same grid, same buttons)
const SRC = {
  modrinth: { name: 'Modrinth', site: 'https://modrinth.com', page: h => `https://modrinth.com/mod/${encodeURIComponent(h.slug)}` },
  curseforge: { name: 'CurseForge', site: 'https://www.curseforge.com/minecraft', page: h => h.url },
};
let mrSrc = 'modrinth', mrOffset = 0, mrTotal = 0, mrToken = 0, mrTimer;
async function mrSearch(reset) {
  const token = ++mrToken;
  const src = mrSrc, S = SRC[src];
  if (reset) mrOffset = 0;
  const grid = $('mrList');
  if (reset) { grid.innerHTML = ''; grid.appendChild(el('div', 'empty', t('検索中…'))); }
  let r, have;
  try {
    [r, have] = await Promise.all([fz.mods.search($('mrQuery').value, mrOffset, src), fz.mods.installedProjects(src)]);
  } catch (e) {
    if (token !== mrToken) return;
    if (reset) { grid.innerHTML = ''; grid.appendChild(el('div', 'empty', esc(errText(e)))); $('mrMore').parentElement.hidden = true; }
    else toast(errText(e), true);
    return;
  }
  if (token !== mrToken) return;   // a newer search already started
  if (reset) grid.innerHTML = '';
  mrTotal = r.total;
  mrOffset += r.count != null ? r.count : r.hits.length;
  if (reset && !r.hits.length && mrOffset >= mrTotal) grid.appendChild(el('div', 'empty', t('見つかりませんでした')));
  const installed = new Set(have);
  for (const h of r.hits) {
    const c = el('div', 'mr');
    if (h.icon) { const i = el('img'); i.src = h.icon; i.alt = ''; c.appendChild(i); } else c.appendChild(el('div', 'ph'));
    const body = el('div', 'body', `<b>${esc(h.title)}</b><small>by ${esc(h.author)} · ⬇ ${fmtNum(h.downloads)}</small><p>${esc(h.description)}</p>`);
    const act = el('div', 'act');
    const link = el('a', null, esc(S.name) + ' ↗');
    link.href = S.page(h);
    link.target = '_blank';
    link.className = 'credit';
    act.appendChild(link);
    if (installed.has(h.id)) {
      act.appendChild(el('span', 'done', esc(t('入っています'))));
    } else if (h.external) {
      // the author only allows downloads from the CurseForge site
      const b = el('button', 'btn', esc(t('サイトで入手')));
      b.title = t('作者の設定で、CurseForge のサイトからしかダウンロードできません');
      b.onclick = () => fz.open.url(S.page(h));
      act.appendChild(b);
    } else {
      const b = el('button', 'btn primary', esc(t('入れる')));
      b.onclick = async () => {
        b.disabled = true;
        b.textContent = t('ダウンロード中…');
        try {
          const n = await fz.mods.install(h.id, src);
          b.replaceWith(el('span', 'done', esc(t('入っています'))));
          toast(n > 1 ? t('{0} を入れました（必要な MOD {1} 個も一緒に）', h.title, n - 1) : t('{0} を入れました', h.title));
        } catch (e) {
          b.disabled = false;
          b.textContent = t('入れる');
          toast(errText(e), true);
        }
      };
      act.appendChild(b);
    }
    body.appendChild(act);
    c.appendChild(body);
    grid.appendChild(c);
  }
  $('mrMore').parentElement.hidden = mrOffset >= mrTotal;
  // every result on this page was dropped (no build for this version): read the next page by itself
  if (!r.hits.length && mrOffset < mrTotal && grid.children.length < 6) mrSearch(false);
}
$('mrQuery').oninput = () => { clearTimeout(mrTimer); mrTimer = setTimeout(() => mrSearch(true), 350); };
$('mrMore').onclick = () => mrSearch(false);
document.querySelectorAll('#mrSource button').forEach(b => b.onclick = () => {
  if (mrSrc === b.dataset.src) return;
  mrSrc = b.dataset.src;
  document.querySelectorAll('#mrSource button').forEach(x => x.classList.toggle('on', x === b));
  const S = SRC[mrSrc];
  $('mrCredit').innerHTML = t('MOD の情報とファイルは {0} から取得しています', `<a href="${S.site}" target="_blank">${S.name}</a>`);
  mrSearch(true);
});

// ---------------------------------------------------------------- FzClient VC (voice chat in rooms)
let vc = null;
function vcName(uuid) {
  const m = vc && vc.room && vc.room.members.find(x => x.uuid === uuid);
  return m ? m.name : '';
}
async function vcAct(a, m) {
  try { renderVc(await fz.vc.act(a, m)); return true; } catch (e) { toast(errText(e), true); return false; }
}
/** The red line: the server's / microphone's messages in the language shown. */
function vcErrText(s) {
  const mic = 'マイクを使えません: ';
  return s.startsWith(mic) ? t(mic) + s.slice(mic.length) : errText(s);
}
/** The microphone icon (index.html symbols, Lucide). */
function vcMicIcon(off) { return `<svg class="vc-ic"><use href="#${off ? 'icMicOff' : 'icMic'}"/></svg>`; }
const VC_STATE = { connecting: '接続中…', connected: '接続済み', failed: 'つながりません', self: 'あなた' };
function renderVc(s) {
  if (!s) return;
  vc = s;
  $('vcOn').checked = !!s.enabled;
  $('vcBody').classList.toggle('off', !s.enabled);
  $('vcError').textContent = s.error ? vcErrText(s.error) : '';
  if (!s.enabled) stopVcTest();   // turned off: the microphone is closed too
  const room = s.room;
  $('vcRoom').style.display = room ? '' : 'none';
  $('vcLobby').style.display = room ? 'none' : '';
  $('vcMode').value = s.mode;
  const prof = s.profile || 'isolation', cu = s.custom || {};
  $('vcProfile').value = prof;
  $('vcProfNote').textContent = t(VC_PROF_NOTE[prof]);
  $('vcCustom').style.display = prof === 'custom' ? '' : 'none';
  $('vcNoise').value = cu.noise || 'ai';
  $('vcEcho').checked = cu.echo !== false;
  $('vcAgc').checked = cu.agc !== false;
  $('vcAutoSens').checked = cu.autoSens !== false;
  // the manual sensitivity only counts when it is not found by itself
  $('vcThr').disabled = !!(s.audio && s.audio.autoSens);
  $('vcMode').disabled = !!s.other;
  $('vcModeNote').textContent = s.other ? t('1.8.9 以外のバージョンでは「声で自動」になります（押して話すはゲームのキーを使うため）')
    : s.mode === 'toggle' ? t('切り替え: ゲームの「VC 押して話す」のキー（最初は V）を押すとマイクがオン、もう一度押すとオフになります')
    : t('押して話す: ゲームの「操作設定」→ FzClient の「VC 押して話す」（最初は V）を押している間だけ聞こえます');
  if (room) {
    $('vcTitle').textContent = room.title;
    $('vcPub').textContent = room.public ? t('公開') : t('非公開');
    $('vcCode').textContent = room.code;
    $('vcCode').parentElement.style.display = room.code ? '' : 'none';   // the owner's to hand out
    // like Discord: a microphone, red with a slash while muted
    $('vcMute').innerHTML = vcMicIcon(s.muted) + esc(s.muted ? t('ミュート中') : t('マイク'));
    $('vcMute').title = s.muted ? t('ミュートを解除') : t('マイクをミュート');
    $('vcMute').classList.toggle('vc-muted', !!s.muted);
    const owner = s.me && room.owner.uuid === s.me.uuid;
    // talking and connection changes come many times a second: the rows are only made again when who is in the
    // room (or a mute) changes, so a slider being dragged or a button being pressed is not replaced under the mouse
    const reqKey = owner ? (s.requests || []).map(q => q.uuid).join() : '';
    const memKey = JSON.stringify([room.id, room.owner.uuid, s.me && s.me.uuid, !!s.muted, room.members, Object.entries(s.peers || {}).map(([u, p]) => u + (p.mute ? 'm' : ''))]);
    const reqs = $('vcReqs');
    if (reqs.dataset.key !== reqKey) { reqs.dataset.key = reqKey; reqs.innerHTML = ''; }
    if (owner && !reqs.children.length) for (const q of s.requests || []) {
      const row = el('div', 'vc-req', `<span>${esc(t('{0} が参加を申請しています', q.name))}</span>`);
      const ok = el('button', 'btn primary', esc(t('承諾')));
      const no = el('button', 'btn', esc(t('拒否')));
      ok.onclick = () => vcAct('answer', { uuid: q.uuid, ok: true });
      no.onclick = () => vcAct('answer', { uuid: q.uuid, ok: false });
      row.append(ok, no);
      reqs.appendChild(row);
    }
    const list = $('vcMembers');
    if (list.dataset.key === memKey) {
      for (const row of list.children) {
        const uuid = row.dataset.uuid;
        const me = s.me && uuid === s.me.uuid;
        const st = me ? 'self' : ((s.peers || {})[uuid] || {}).state || 'connecting';
        row.classList.toggle('talking', (s.talking || []).includes(uuid));
        const tag = row.querySelector('.vc-st');
        tag.textContent = t(VC_STATE[st] || st);
        tag.classList.toggle('bad', st === 'failed');
      }
    } else {
    list.dataset.key = memKey;
    list.innerHTML = '';
    for (const m of room.members) {
      const me = s.me && m.uuid === s.me.uuid;
      const p = (s.peers || {})[m.uuid] || {};
      const row = el('div', 'vc-member' + ((s.talking || []).includes(m.uuid) ? ' talking' : ''));
      row.dataset.uuid = m.uuid;
      const st = me ? 'self' : p.state || 'connecting';
      const silenced = me ? s.muted : p.mute;   // shown after the name, as in Discord
      row.innerHTML = `<img src="https://mc-heads.net/avatar/${esc(m.uuid)}/24" alt=""><span class="vc-name">${esc(m.name)}${m.uuid === room.owner.uuid ? ' <span class="vc-host">HOST</span>' : ''}${silenced ? ' <span class="vc-off">' + vcMicIcon(true) + '</span>' : ''}</span>`
        + `<span class="vc-st${st === 'failed' ? ' bad' : ''}">${esc(t(VC_STATE[st] || st))}</span>`;
      if (!me) {
        const vol = el('input');
        vol.type = 'range'; vol.min = 0; vol.max = 200; vol.step = 10; vol.value = p.volume != null ? p.volume : 100;
        FzDecor.slider(vol);
        vol.title = t('音量（この PC だけ）');
        vol.onchange = () => vcAct('peer', { uuid: m.uuid, volume: Number(vol.value) });
        const mute = el('button', 'btn vc-mic' + (p.mute ? ' vc-muted' : ''), vcMicIcon(p.mute));
        mute.title = p.mute ? t('ミュートを解除（この PC だけ）') : t('ミュート（この PC だけ）');
        mute.onclick = () => vcAct('peer', { uuid: m.uuid, mute: !((vc.peers || {})[m.uuid] || {}).mute });
        row.append(vol, mute);
        if (owner) {
          const kick = el('button', 'btn', esc(t('退出させる')));
          kick.onclick = () => vcAct('kick', { uuid: m.uuid });
          row.appendChild(kick);
        }
      }
      list.appendChild(row);
    }
    }
  } else {
    $('vcMembers').dataset.key = '';
    $('vcReqs').dataset.key = '';
    const mine = $('vcMyReq');
    mine.innerHTML = '';
    if (s.request) {
      const pending = s.request.status === 'pending';
      const row = el('div', 'vc-req', `<span>${esc(pending ? t('「{0}」に参加を申請中…（部屋主の承諾を待っています）', s.request.title || '') : t('「{0}」への参加は断られました', s.request.title || ''))}</span>`);
      const b = el('button', 'btn', esc(pending ? t('取り消す') : t('閉じる')));
      b.onclick = () => vcAct('cancel');
      row.appendChild(b);
      mine.appendChild(row);
    }
    const rooms = $('vcRooms');
    rooms.innerHTML = '';
    if (!s.rooms) rooms.appendChild(el('div', 'empty', esc(s.enabled ? t('「更新」で一覧を読み込みます') : t('ボイスチャットを ON にすると見られます'))));
    else if (!s.rooms.length) rooms.appendChild(el('div', 'empty', esc(t('公開されている部屋はまだありません'))));
    else for (const r of s.rooms) {
      const row = el('div', 'card vc-roomrow', `<span class="vc-name"><b>${esc(r.title)}</b> <small>${esc(r.owner)}</small></span><small>${r.count} / 8</small>`);
      const asked = s.request && s.request.room === r.id && s.request.status === 'pending';
      const b = el('button', 'btn primary', esc(asked ? t('申請中') : t('参加申請')));
      b.disabled = asked || r.count >= 8 || !!s.busy;
      b.onclick = () => vcAct('request', { room: r.id });
      row.appendChild(b);
      rooms.appendChild(row);
    }
  }
  for (const id of ['vcCreate', 'vcJoin', 'vcRefresh', 'vcLeave']) $(id).disabled = !!s.busy;
}
async function openVc() {
  renderVc(await fz.vc.get());
  if (vc.enabled && !vc.room) vcAct('rooms');
  vcDevices();
  fz.settings.get().then(st => { $('vcThr').value = st.vcThreshold != null ? st.vcThreshold : 30; vcThrMark(); });
}
fz.vc.onNotice(n => toast(t(n.text) + (n.arg || '')));
fz.vc.onState(s => { if (document.body.dataset.page === 'vc' || !vc || !!vc.room !== !!s.room) renderVc(s); else vc = s; });
$('vcOn').onchange = async () => {
  if (!(await vcAct('enable', { on: $('vcOn').checked, list: true }))) $('vcOn').checked = !$('vcOn').checked;
  else if ($('vcOn').checked) vcDevices();
};
$('vcCreate').onclick = () => vcAct('create', { title: $('vcNewTitle').value, public: $('vcNewPub').checked });
$('vcJoin').onclick = () => vcAct('join', { code: $('vcCodeIn').value });
$('vcCodeIn').oninput = () => { $('vcCodeIn').value = $('vcCodeIn').value.toUpperCase().replace(/[^A-Z0-9]/g, ''); };
$('vcCodeIn').onkeydown = e => { if (e.key === 'Enter') $('vcJoin').click(); };
$('vcRefresh').onclick = () => vcAct('rooms');
$('vcLeave').onclick = () => vcAct('leave');
$('vcMute').onclick = () => vcAct('mute', { on: !(vc && vc.muted) });
$('vcCopy').onclick = () => { navigator.clipboard.writeText($('vcCode').textContent).then(() => toast(t('コードをコピーしました'))); };
$('vcMode').onchange = () => vcAct('settings', { mode: $('vcMode').value });
$('vcMic').onchange = () => vcAct('settings', { mic: $('vcMic').value });
$('vcSpk').onchange = () => vcAct('settings', { speaker: $('vcSpk').value });
const VC_PROF_NOTE = {
  isolation: 'AI が雑音や物音を取り除いて、あなたの声だけを届けます',
  studio: '処理なしのマイクで、そのままの音を届けます',
  custom: 'ノイズ抑制などを一つずつ決めます',
};
$('vcProfile').onchange = () => vcAct('settings', { profile: $('vcProfile').value });
$('vcNoise').onchange = () => vcAct('settings', { noise: $('vcNoise').value });
$('vcEcho').onchange = () => vcAct('settings', { echo: $('vcEcho').checked });
$('vcAgc').onchange = () => vcAct('settings', { agc: $('vcAgc').checked });
$('vcAutoSens').onchange = () => vcAct('settings', { autoSens: $('vcAutoSens').checked });
$('vcThr').oninput = vcThrMark;
$('vcThr').onchange = () => vcAct('settings', { threshold: Number($('vcThr').value) });
function vcThrMark() { $('vcThrMark').style.left = $('vcThr').value + '%'; FzDecor.slider($('vcThr')); }
function vcMeter(level, sending) {
  $('vcLevel').style.width = Math.max(0, Math.min(100, level)) + '%';
  $('vcLevel').classList.toggle('on', !!sending);
}
fz.vc.onLevel(l => {
  // "voice" mode with automatic sensitivity: the mark shows where it opens now
  if (vc && vc.audio && vc.audio.autoSens && l.thr) $('vcThrMark').style.left = Math.min(100, l.thr) + '%';
  vcMeter(l.level, vcTest ? l.level >= (vc && vc.audio && vc.audio.autoSens ? l.thr : Number($('vcThr').value)) : l.sending);
});

/** The microphones and speakers (their names need the microphone allowed once: asked when VC is on). */
async function vcDevices() {
  if (!vc || !vc.enabled || !navigator.mediaDevices) return;
  let list = await navigator.mediaDevices.enumerateDevices();
  if (list.some(d => d.kind === 'audioinput' && !d.label)) {
    try { (await navigator.mediaDevices.getUserMedia({ audio: true })).getTracks().forEach(tr => tr.stop()); } catch { /* no microphone */ }
    list = await navigator.mediaDevices.enumerateDevices();
  }
  const st = await fz.settings.get();
  const fill = (sel, kind, cur) => {
    sel.innerHTML = '';
    sel.appendChild(el('option', null, esc(t('既定のデバイス'))));
    sel.lastChild.value = '';
    for (const d of list.filter(x => x.kind === kind && x.deviceId !== 'default' && x.deviceId !== 'communications')) {
      const o = el('option', null, esc(d.label || d.deviceId.slice(0, 8)));
      o.value = d.deviceId;
      sel.appendChild(o);
    }
    sel.value = [...sel.options].some(o => o.value === cur) ? cur : '';
  };
  fill($('vcMic'), 'audioinput', st.vcMic || '');
  fill($('vcSpk'), 'audiooutput', st.vcSpeaker || '');
}

// the level test: the voice window opens the microphone just as in a call (profile, AI noise removal, sensitivity)
// and reports its level; a problem with the microphone shows as the red line
let vcTest = null;
let vcTestBusy = 0;   // a start / stop on its way to the launcher: a state sent before it is not looked at
function startVcTest() {
  if (vcTest) return;
  vcTest = { on: true };
  $('vcTest').textContent = t('テストを止める');
  vcTestBusy++;
  vcAct('test', { on: true }).then(ok => { vcTestBusy--; if (!ok) stopVcTest(); });
}
function stopVcTest() {
  if (!vcTest) return;
  vcTest = null;
  vcTestBusy++;
  fz.vc.act('test', { on: false }).catch(() => {}).then(() => { vcTestBusy--; });
  $('vcTest').textContent = t('テスト');
  vcMeter(0, false);
}
/** The button follows the launcher: after a page reload the test may still be running (or stopped meanwhile). */
function syncVcTest(s) {
  if (!s || vcTestBusy) return;
  if (s.testing && !vcTest) {
    vcTest = { on: true };
    $('vcTest').textContent = t('テストを止める');
  } else if (!s.testing && vcTest) {
    vcTest = null;
    $('vcTest').textContent = t('テスト');
    vcMeter(0, false);
  }
}
fz.vc.onState(syncVcTest);
fz.vc.get().then(syncVcTest).catch(() => {});
$('vcTest').onclick = () => (vcTest ? stopVcTest() : startVcTest());

// ---------------------------------------------------------------- screenshots and clips
let shotList = [], shotIdx = -1, galKind = 'all';
async function loadShots() {
  const all = await fz.shots.list();
  shotList = galKind === 'all' ? all : all.filter(s => s.kind === galKind);
  const g = $('shotGrid');
  g.innerHTML = '';
  const nShot = all.filter(s => s.kind === 'shot').length, nClip = all.length - nShot;
  $('shotCount').textContent = t('スクショ {0} 枚・クリップ {1} 本', nShot, nClip);
  if (!shotList.length) {
    g.appendChild(el('div', 'empty', galKind === 'clip'
      ? t('まだクリップがありません。ゲーム中に Alt+X から録画できます。')
      : t('まだスクリーンショットがありません。ゲーム中に F2 で撮れます。')));
  }
  shotList.forEach((s, i) => {
    const w = el('div', 'shotw');
    const b = el('button', 'shot' + (s.kind === 'clip' ? ' clip' : ''));
    const img = el('img');
    img.loading = 'lazy';
    img.alt = '';
    img.src = (s.kind === 'clip' ? 'fzshot://cthumb/' : 'fzshot://thumb/') + encodeURIComponent(s.file);
    img.onerror = () => img.replaceWith(el('div', 'noimg', t('クリップ')));
    b.appendChild(img);
    if (s.kind === 'clip') b.appendChild(el('i', 'tag', /_replay_/.test(s.file) ? t('直前') : t('クリップ')));
    b.appendChild(el('span', null, esc(new Date(s.time).toLocaleString())));
    b.onclick = () => openShot(i);
    const more = el('button', 'shot-more', '⋯');
    more.title = t('メニュー');
    more.onclick = e => { e.stopPropagation(); shotMenu(more, i); };
    w.append(b, more);
    g.appendChild(w);
  });
}
/** A card's menu: open, trim (clips), send to Discord, show in folder. */
function shotMenu(anchor, i) {
  closeShotMenu();
  const s = shotList[i];
  const m = el('div', 'shot-menu');
  const item = (label, fn) => { const b = el('button', null); b.textContent = label; b.onclick = () => { closeShotMenu(); fn(); }; m.appendChild(b); };
  item(t('開く'), () => openShot(i));
  if (s.kind === 'clip' && !IS_MAC) item(t('トリミング'), () => { openShot(i); trimBar.open(s); });
  item(t('Discord に送る'), () => sendShot(s));
  item(t('フォルダで表示'), () => fz.shots.reveal(s.file, s.kind));
  anchor.parentElement.appendChild(m);
  setTimeout(() => document.addEventListener('pointerdown', shotMenuAway, true));
}
function shotMenuAway(e) { if (!e.target.closest('.shot-menu')) closeShotMenu(); }
function closeShotMenu() {
  document.querySelectorAll('.shot-menu').forEach(m => m.remove());
  document.removeEventListener('pointerdown', shotMenuAway, true);
}
/** "Discord に送る": the trim bar's part of the clip goes along when it is open on this clip. */
function sendShot(s) {
  const here = shotIdx >= 0 && shotList[shotIdx] === s;
  ClipEdit.sendDialog({
    api: fz, item: s, primary: 'primary', toast, errText,
    range: here ? trimBar.range() : null, mode: trimBar.mode(),
    duration: here ? (trimBar.duration() || $('vVid').duration || 0) : 0,
    openSettings: () => { closeShot(); document.querySelector('.nav[data-page="settings"]').click(); setTimeout(() => $('destSet').scrollIntoView({ block: 'start' }), 50); },
  });
}
// the trim bar under a clip in the viewer (clipedit.js)
const trimBar = ClipEdit.trimBar({
  api: fz, video: $('vVid'), mount: $('vTrimBox'), primary: 'primary', toast, errText,
  onToggle: on => { $('viewer').classList.toggle('trimming', on); $('vTrim').classList.toggle('on', on); },
  onSaved: async file => {
    await loadShots();
    if (document.body.dataset.page !== 'shots' || shotIdx < 0) return;   // the viewer was closed meanwhile
    const i = shotList.findIndex(x => x.file === file);
    if (i >= 0) openShot(i);
  },
});
document.querySelectorAll('#galKind button').forEach(b => {
  b.onclick = () => {
    galKind = b.dataset.k;
    document.querySelectorAll('#galKind button').forEach(x => x.classList.toggle('on', x === b));
    closeShot();
    loadShots();
  };
});
function openShot(i) {
  if (!shotList.length) { closeShot(); return; }
  if (trimBar.busy()) return;   // a cut is being saved from this clip
  trimBar.close();
  shotIdx = (i + shotList.length) % shotList.length;
  const s = shotList[shotIdx], clip = s.kind === 'clip', v = $('vVid');
  $('viewer').classList.toggle('vid', clip);
  if (clip) {
    $('vImg').removeAttribute('src');
    v.src = 'fzshot://clip/' + encodeURIComponent(s.file);
    v.play().catch(() => {});
  } else {
    v.pause();
    v.removeAttribute('src');
    v.load();
    $('vImg').src = 'fzshot://img/' + encodeURIComponent(s.file);
  }
  $('vCopy').style.display = clip ? 'none' : '';
  $('vTrim').style.display = clip && !IS_MAC ? '' : 'none';
  $('vCap').textContent = `${s.file}  ·  ${shotIdx + 1} / ${shotList.length}`;
  $('vDel').textContent = t('削除');
  $('vDel').classList.remove('sure');
  $('viewer').classList.add('on');
  document.querySelectorAll('#shotGrid .shot').forEach((b, j) => b.classList.toggle('sel', j === shotIdx));
}
/** force: another page was opened (a cut being saved goes on, its notice comes when it is done). */
function closeShot(force) {
  if (trimBar.busy() && !force) return;
  trimBar.close();
  const v = $('vVid');
  v.pause();
  v.removeAttribute('src');
  v.load();
  $('viewer').classList.remove('on');
  shotIdx = -1;
  document.querySelectorAll('#shotGrid .shot.sel').forEach(b => b.classList.remove('sel'));
}
/** Wide window: the preview / details are a docked panel, so a click on its empty part must not close it. */
const docked = () => matchMedia('(min-width: 1200px)').matches;
$('vPrev').onclick = () => openShot(shotIdx - 1);
$('vNext').onclick = () => openShot(shotIdx + 1);
$('vClose').onclick = closeShot;
$('viewer').onclick = e => { if (e.target === $('viewer') && !docked()) closeShot(); };
$('vCopy').onclick = async () => { try { await fz.shots.copy(shotList[shotIdx].file); toast(t('画像をコピーしました')); } catch (e) { toast(errText(e), true); } };
$('vReveal').onclick = () => fz.shots.reveal(shotList[shotIdx].file, shotList[shotIdx].kind);
$('vTrim').onclick = () => { const s = shotList[shotIdx]; if (!s || s.kind !== 'clip') return; if (trimBar.isOpen()) trimBar.close(); else trimBar.open(s); };
$('vSend').onclick = () => { const s = shotList[shotIdx]; if (s) sendShot(s); };
$('vDel').onclick = async () => {
  const b = $('vDel');
  if (!b.classList.contains('sure')) { b.classList.add('sure'); b.textContent = t('もう一度押すと削除'); return; }
  try {
    await fz.shots.remove(shotList[shotIdx].file, shotList[shotIdx].kind);
    toast(t('ごみ箱に移しました'));
    const keep = shotIdx;
    await loadShots();
    if (shotList.length) openShot(Math.min(keep, shotList.length - 1)); else closeShot();
  } catch (e) { toast(errText(e), true); }
};
document.addEventListener('keydown', e => {
  if (shotIdx < 0 || e.target.tagName === 'VIDEO') return;   // the player uses the arrows to seek
  if (e.target.closest && e.target.closest('.ce-trim')) return;   // the trim bar's handles use them too
  if (e.key === 'ArrowLeft') openShot(shotIdx - 1);
  else if (e.key === 'ArrowRight') openShot(shotIdx + 1);
  else if (e.key === 'Escape') closeShot();
});
$('shotFolder').onclick = () => fz.open.folder(galKind === 'clip' ? 'recordings' : 'screenshots');
$('shotReload').onclick = loadShots;

// ---------------------------------------------------------------- settings
async function loadSettings() {
  const s = await fz.settings.get();
  // the same limit the launcher uses for the game's -Xmx (main.js: memLimitMb / gameMemMb)
  const maxMem = info.maxMemMb || Math.max(2048, Math.min(16384, Math.floor(info.totalMemMb * 0.75 / 256) * 256));
  $('mem').max = maxMem;
  $('mem').value = Math.min(s.memoryMb, maxMem);
  memLabel();
  $('w').value = winSize(s.width, 640, 7680, 1280); $('h').value = winSize(s.height, 360, 4320, 720); $('fs').checked = s.fullscreen;
  $('after').value = s.afterLaunch;
  $('jvm').value = s.jvmArgs;
  $('lang').value = s.lang || 'auto';
  $('gameDir').textContent = s.gameDir || info.dirs.root + t('（初期）');
  showRecSettings(s);
  loadDests();
}

// ---------------------------------------------------------------- "Discord に送る": the channel webhooks
// The launcher keeps the URLs encrypted and only gives them back masked (src/core/webhooks.js).
async function loadDests() {
  let list = [];
  try { list = await fz.dest.list() || []; } catch { list = []; }
  const box = $('destList');
  box.innerHTML = '';
  if (!list.length) box.appendChild(el('div', 'note', esc(t('まだ送り先がありません'))));
  for (const d of list) {
    const row = el('div', 'dest');
    const txt = el('div');
    txt.appendChild(el('b')).textContent = d.name;
    txt.appendChild(el('small')).textContent = d.masked;
    const lim = el('select');
    for (const n of [10, 25, 50, 100]) { const o = el('option'); o.value = n; o.textContent = t('上限 {0} MB', n); lim.appendChild(o); }
    lim.value = String(d.limitMb);
    lim.title = t('サーバーのアップロード上限（ブーストで増えます）');
    lim.onchange = () => fz.dest.update(d.id, { limitMb: +lim.value }).catch(e => toast(errText(e), true));
    const test = el('button', 'btn');
    test.textContent = t('テスト');
    test.title = t('ウェブフックが使えるか確かめます（チャンネルには何も送りません）');
    test.onclick = async () => {
      test.disabled = true;
      try { const r = await fz.dest.test(d.id); toast(t('使えます: {0}', r && r.name ? r.name : d.name)); } catch (e) { toast(errText(e), true); }
      test.disabled = false;
    };
    const del = el('button', 'btn danger');
    del.textContent = t('削除');
    del.onclick = async () => {
      if (!del.classList.contains('sure')) { del.classList.add('sure'); del.textContent = t('もう一度押すと削除'); return; }
      try { await fz.dest.remove(d.id); loadDests(); } catch (e) { toast(errText(e), true); }
    };
    row.append(txt, lim, test, del);
    box.appendChild(row);
  }
}
$('destAdd').onclick = async () => {
  $('destErr').textContent = '';
  const url = $('destUrl').value.trim();
  const name = $('destName').value.trim() || t('Discord');
  if (!url) { $('destErr').textContent = t('ウェブフック URL を貼り付けてください'); return; }
  $('destAdd').disabled = true;
  try {
    await fz.dest.add(name, url, +$('destLimit').value);
    $('destUrl').value = '';
    $('destName').value = '';
    toast(t('送り先を追加しました'));
    loadDests();
  } catch (e) { $('destErr').textContent = errText(e); }
  $('destAdd').disabled = false;
};
$('destUrl').onkeydown = e => { if (e.key === 'Enter') $('destAdd').click(); };
const save = patch => fz.settings.set(patch);
/** The slider's own value (already within 1 GB … 3/4 of the PC's memory): what the game really gets. */
function memLabel() { $('memVal').textContent = (+$('mem').value / 1024).toFixed(2).replace(/\.?0+$/, '') + ' GB'; FzDecor.slider($('mem')); }
/** A window size within what the fields allow (an empty or odd value: the default). */
const winSize = (v, lo, hi, def) => { const n = Math.round(+v); return n > 0 ? Math.max(lo, Math.min(hi, n)) : def; };
$('mem').oninput = memLabel;
$('mem').onchange = () => { memLabel(); save({ memoryMb: +$('mem').value }); };
$('w').onchange = () => { const v = winSize($('w').value, 640, 7680, 1280); $('w').value = v; save({ width: v }); };
$('h').onchange = () => { const v = winSize($('h').value, 360, 4320, 720); $('h').value = v; save({ height: v }); };
$('fs').onchange = () => save({ fullscreen: $('fs').checked });
$('after').onchange = () => save({ afterLaunch: $('after').value });
$('jvm').onchange = () => save({ jvmArgs: $('jvm').value.trim() });
$('dirPick').onclick = async () => { const d = await fz.pickFolder(); if (d) { await save({ gameDir: d }); info = await fz.info(); loadSettings(); } };
$('dirReset').onclick = async () => { await save({ gameDir: '' }); info = await fz.info(); loadSettings(); };
$('dirOpen').onclick = () => fz.open.folder('game');
$('lang').onchange = async () => { await save({ lang: $('lang').value }); location.reload(); };
$('logsOpen').onclick = () => fz.open.folder('logs');
$('logsView').onclick = () => fz.logs.view('game');

// ---------------------------------------------------------------- Discord link (the bot's /fzclient-link code)
// One dialog (#dcModal), opened from the Discord button in the title bar.
// It links the selected account: only a Microsoft one can be checked by the server, so an offline one cannot link.
let dcLinking = false;
/** The dialog's account row and whether the code can be entered (also called when the account changes). */
function dcRefresh() {
  const a = current();
  const msa = !!a && a.type === 'msa';
  $('dcName').textContent = a ? a.name : t('アカウント未設定');
  $('dcType').textContent = a ? (msa ? t('Microsoft アカウント') : t('オフライン')) : '';
  $('dcSwitch').textContent = a ? t('切り替え') : t('追加');
  $('dcInit').textContent = a ? a.name[0].toUpperCase() : '?';
  const img = $('dcFace');
  img.onload = () => img.classList.add('ok');
  img.onerror = () => img.classList.remove('ok');   // no network: the first letter instead of a broken picture
  setFace(img, a ? a.uuid : null);
  $('dcWho').textContent = msa ? t('{0} を Discord と連携します。コスメを使うには連携が必要です', a.name) : t('コスメを使うには Discord 連携が必要です');
  const off = $('dcOff');
  off.hidden = msa;
  off.textContent = !a ? t('先に Microsoft アカウントでログインしてね') : msa ? '' : t('オフラインのアカウントは連携できません。Microsoft アカウントに切り替えてね');
  $('dlCode').disabled = !msa;
  $('dlLink').disabled = !msa || dcLinking;
}
function dcShowDone(r) {
  dcView('done');
  $('dcDoneTitle').textContent = t('{0} を Discord と連携しました！', r.name);
  $('dcDoneNote').textContent = r.role === 'granted' ? t('Member ロールを付けました。コスメも使えます')
    : r.role === 'not_member' ? t('サーバーに入ってから /fzclient-link をもう一度使うとロールが付きます') : t('コスメも使えます');
  $('dcDoneClose').focus();
}
/** Which part of the dialog shows: 'check' (asking the server), 'linked', 'form' or 'done'. */
function dcView(v) {
  $('dcCheck').hidden = v !== 'check';
  $('dcLinkedSec').hidden = v !== 'linked';
  $('dcForm').hidden = v !== 'form';
  $('dcDone').hidden = v !== 'done';
  $('dcSure').hidden = true;
  $('dcUnlink').hidden = false;
  $('dcWho').hidden = v === 'linked' || v === 'check';
  if (v === 'form' && !$('dlCode').disabled) setTimeout(() => $('dlCode').focus(), 50);
}
let dcAsk = 0;
/** Asks the server whether the selected account is linked; the code form if not (or if it cannot tell). */
async function dcCheck() {
  const a = current();
  if (!a || a.type !== 'msa') { dcView('form'); return; }
  const n = ++dcAsk;
  dcView('check');
  let r = null;
  try { r = await fz.discord.status(); } catch { r = null; }
  if (n !== dcAsk || !$('dcModal').classList.contains('on')) return;   // closed or switched meanwhile
  const now = current();
  if (!now || !r || r.uuid !== now.uuid) { dcView('form'); return; }
  dcView(r.linked ? 'linked' : 'form');
}
function openDiscord() {
  closeShot(true);   // the screenshot viewer sits above the dialogs and takes the arrow keys and Esc
  dcRefresh();
  $('dcModal').classList.add('on');
  dcCheck();
}
function closeDiscord() { $('dcModal').classList.remove('on'); dcAsk++; }
// unlinking asks first (cosmetics stop working and the server role goes)
let dcUnlinking = false;
$('dcUnlink').onclick = () => { $('dcUnlink').hidden = true; $('dcSure').hidden = false; $('dcSureNo').focus(); };
$('dcSureNo').onclick = () => { $('dcSure').hidden = true; $('dcUnlink').hidden = false; };
$('dcSureYes').onclick = async () => {
  if (dcUnlinking) return;
  dcUnlinking = true;
  $('dcSureYes').disabled = $('dcSureNo').disabled = true;
  try {
    const r = await fz.discord.unlink();
    if (r && r.ok) {
      toast(t('{0} の Discord 連携を解除しました', r.name));
      dcView('form');
    } else {
      const who = r && (r.error === 'not verified' || r.error === 'join failed');
      toast(who ? t('アカウントの確認に失敗しました。少ししてからもう一度試してね') : t('解除できませんでした。少ししてからもう一度試してね'), true);
    }
  } catch (e) {
    toast(errText(e), true);
  } finally {
    dcUnlinking = false;
    $('dcSureYes').disabled = $('dcSureNo').disabled = false;
  }
};
$('dcBtn').onclick = openDiscord;
$('dcClose').onclick = closeDiscord;
$('dcDoneClose').onclick = closeDiscord;
$('dcModal').onclick = e => { if (e.target === $('dcModal')) closeDiscord(); };
$('dcSwitch').onclick = () => { closeDiscord(); $('acctModal').classList.add('on'); };
document.addEventListener('keydown', e => { if (e.key === 'Escape' && $('dcModal').classList.contains('on')) closeDiscord(); });
$('dlJoin').onclick = () => fz.open.url('https://discord.gg/Py4BYRwbxt');
$('dlCode').oninput = () => { $('dlCode').value = $('dlCode').value.replace(/\D/g, '').slice(0, 6); };
$('dlCode').onkeydown = e => { if (e.key === 'Enter') $('dlLink').click(); };
$('dlLink').onclick = async () => {
  if (dcLinking) return;
  const code = $('dlCode').value.trim();
  if (!/^\d{6}$/.test(code)) { toast(t('Discord で /fzclient-link を使って出た6桁のコードを入れてね'), true); return; }
  dcLinking = true;
  $('dlLink').disabled = true;
  try {
    const r = await fz.discord.link(code);
    if (r && r.ok) {
      $('dlCode').value = '';
      if (r.role === 'granted') toast(t('{0} を Discord と連携しました！Member ロールを付けました', r.name));
      else if (r.role === 'not_member') toast(t('{0} を Discord と連携しました！サーバーに入ってから /fzclient-link をもう一度使うとロールが付きます', r.name));
      else toast(t('{0} を Discord と連携しました！', r.name));
      dcShowDone(r);
    } else {
      const err = (r && r.error) || '';
      if (err === 'unknown code' || err === 'bad code') toast(t('コードが違うか、期限（10分）が切れています。Discord で /fzclient-link をやり直してね'), true);
      else if (err === 'not verified' || err === 'join failed') toast(t('アカウントの確認に失敗しました。少ししてからもう一度試してね'), true);
      else toast(t('連携できませんでした。少ししてからもう一度試してね'), true);
    }
  } catch (e) {
    toast(errText(e), true);
  } finally {
    dcLinking = false;
    $('dlLink').disabled = $('dlCode').disabled;
  }
};

// ---------------------------------------------------------------- recording (prepared by the launcher, used in the game)
// The switch (recEnabled): on = ffmpeg + the helper are prepared by themselves in the background (main.js recAuto),
// off = recording is off and they are removed. Here only the switch, one line of state and "もう一度" after a failure.
let recOn = true;
/** recorder.js's reason (Japanese), translated; an HTTP status stays as a number at the end. */
function recReason(err) {
  const m = /^(.*?)（HTTP (\d+)）$/.exec(err || '');
  return m ? t(m[1]) + ' (HTTP ' + m[2] + ')' : t(err || '?');
}
function showRecState(v) {
  const st = $('recState');
  let text = '', bad = false;
  if (!recOn || v.state === 'off') text = t('OFF（ffmpeg は削除されます。録画したファイルは残ります）');
  else if (v.state === 'na') text = t('録画は 1.8.9 だけです');
  else if (v.state === 'ready') {
    const n = /-n(\d+(?:\.\d+)*)-/.exec(v.version || '');   // ffmpeg-n7.1-latest-win64-lgpl-shared-7.1 -> ffmpeg 7.1
    text = t('準備できています（{0}）。ゲーム中に Alt+X で録画できます', n ? 'ffmpeg ' + n[1] : 'ffmpeg');
  }
  else if (v.state === 'preparing') {
    text = v.stage === 'download' ? t('準備中 {0}%', v.percent || 0) : v.stage === 'build' ? t('準備中（補助プログラムを作っています）') : t('準備中…');
  } else if (v.state === 'failed') {
    bad = true;
    text = t('失敗: {0}', recReason(v.error));
    if (v.retryAt) text += ' ' + t('（{0} にもう一度試します）', new Date(v.retryAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }));
  } else text = t('準備中…');
  st.textContent = text;
  st.classList.toggle('bad', bad);
  $('recRetry').style.display = recOn && v.state === 'failed' ? '' : 'none';
}
async function loadRecorder() {
  try { showRecState(await fz.rec.status()); } catch (e) { $('recState').textContent = errText(e); }
}
fz.rec.onProgress(showRecState);
function showRecSwitch(on) {
  recOn = on;
  $('recOn').classList.toggle('on', on);
  $('recOn').setAttribute('aria-pressed', String(on));
  for (const el of document.querySelectorAll('.set.rec-sub')) el.classList.toggle('dim', !on);
}
$('recOn').onclick = async () => {
  showRecSwitch(!recOn);
  await save({ recEnabled: recOn });
  loadRecorder();
};
$('recRetry').onclick = async () => {
  try { await fz.rec.retry(); } catch (e) { toast(errText(e), true); }
  loadRecorder();
};
const HUD_KEYS = ['hudVc', 'hudToast'];
function showRecSettings(s) {
  showRecSwitch(s.recEnabled !== false);
  $('recArea').value = s.recArea === 'monitor' ? 'monitor' : 'game';
  $('recFps').value = String(Number(s.recFps) === 30 ? 30 : 60);
  $('recReplay').checked = !!s.recReplay;
  $('recSec').value = s.recReplaySeconds || 30;
  $('recBadge').checked = s.recBadge !== false;
  $('recSound').checked = s.recSound !== false;
  for (const k of HUD_KEYS) $(k).checked = s[k] !== false;
  $('dvcShow').checked = s.dvcShow === true;   // null = never chosen = off (src/core/hud.js widgetOn)
  $('hudRecord').checked = !!s.hudRecord;
}
// the launcher's HUD over the game (src/core/hud.js)
for (const k of [...HUD_KEYS, 'dvcShow', 'hudRecord']) $(k).onchange = () => save({ [k]: $(k).checked });
$('recBadge').onchange = () => save({ recBadge: $('recBadge').checked });
$('recSound').onchange = () => save({ recSound: $('recSound').checked });
$('recArea').onchange = () => save({ recArea: $('recArea').value });
$('recFps').onchange = () => save({ recFps: +$('recFps').value });
$('recReplay').onchange = () => save({ recReplay: $('recReplay').checked });
$('recSec').onchange = () => {
  const v = Math.max(10, Math.min(120, Math.round((+$('recSec').value || 30) / 5) * 5));
  $('recSec').value = v;
  save({ recReplaySeconds: v });
};
fz.rec.onSettings(showRecSettings);   // switched in the overlay
$('recOpen').onclick = () => fz.open.folder('recordings');

// ---------------------------------------------------------------- start
(async () => {
  info = await fz.info();
  const st = await fz.settings.get();
  const pref = st.lang || 'auto';
  setLang(pref === 'auto' ? (/^ja/i.test(info.locale || '') ? 'ja' : 'en') : pref);
  newsCards();   // before translateDom: it reads the Japanese tags
  translateDom();
  if (versions.current) showVersion();   // texts made before the language was known
  document.body.style.visibility = 'visible';
  navDrop();
  // the tab labels change width once the font is in (and in English)
  if (document.fonts) document.fonts.ready.then(navDrop);
  $('ver').textContent = `FzClient Launcher ${info.version} · Minecraft ${info.mc}`;
  if (!info.msa) {
    $('msaBtn').disabled = true;
    $('msaNote').textContent = t('Microsoft ログインは準備中です（Mojang の許可待ち）。今はオフラインで試せます。');
  }
  // the page was reloaded (language change, Ctrl+R): the game / sign-in going on comes back as it was
  try {
    const g = await fz.game.status();
    if (g.running) showPlaying();
    else if (g.launching) { showLaunching(); if (g.progress) showProgress(g.progress); }
    else if (g.failed) showFailed(g.failed, true);
    else if (g.lastExit) showExit(g.lastExit);
  } catch { /* fine */ }
  // a sign-in waiting for its code: the dialog was open (closing it cancels the sign-in), so it opens again
  try {
    const p = await fz.accounts.msaPending();
    if (p && info.msa) { showMsaCode(p); $('acctModal').classList.add('on'); }
  } catch { /* fine */ }
  await loadAccounts();
  await loadSettings();
  // no OptiFine: offer it (again a few days after "あとで"; × and "もう聞かない" end it)
  try {
    const of = await fz.optifine.status();
    if (!of.installed && !st.ofAsked && !(Number(st.ofAskAfter) > Date.now()) && !document.body.classList.contains('other-ver')) $('ofModal').classList.add('on');
  } catch { /* fine */ }
})();

// ---------------------------------------------------------------- OptiFine (最適化 page + first-start dialog)
let ofWaiting = false;
async function loadOptiFine() {
  let s;
  try { s = await fz.optifine.status(); } catch (e) { $('ofState').textContent = errText(e); return; }
  const i = s.installed;
  if (ofWaiting) {
    $('ofState').textContent = t('ダウンロードを待っています…');
    $('ofNote').textContent = t('開いたページで「Download」を押してください。終わると自動で入ります');
  } else if (i) {
    // the switch shows what it will be (a change made while the game runs is done once it is closed)
    const on = typeof s.pending === 'boolean' ? s.pending : i.enabled;
    $('ofState').textContent = t('OptiFine {0}', i.version || '') + ' — ' + (on ? 'ON' : 'OFF');
    $('ofNote').textContent = typeof s.pending === 'boolean'
      ? t(on ? 'ゲームを閉じたら ON にします' : 'ゲームを閉じたら OFF にします')
      : !on ? t('OFF: ゲームで読み込まれません（ファイルは残っています）')
        : i.preview ? t('プレビュー版です。不安定なときは安定版の {0} を入れてください', s.latest)
          : t('ON: 次の起動から使われます');
    $('ofState').classList.toggle('off', !on);
    $('ofOn').classList.toggle('on', on);
    $('ofOn').setAttribute('aria-pressed', String(on));
  } else {
    $('ofState').textContent = t('OptiFine は入っていません');
    $('ofNote').textContent = t('FPS を大きく上げる定番の MOD です');
    $('ofState').classList.remove('off');
  }
  // installed: the switch; "入れ直す" / "ファイルから" stay as small extras
  const sub = !!i && !ofWaiting;
  $('ofOn').style.display = sub ? '' : 'none';
  $('ofInstall').textContent = ofWaiting ? t('やめる') : i ? t('入れ直す') : t('OptiFine を入れる');
  $('ofInstall').classList.toggle('primary', !sub);
  for (const b of ['ofInstall', 'ofFile']) $(b).classList.toggle('sub', sub);
  $('ofFile').style.display = ofWaiting ? 'none' : '';
  $('ofPvp').classList.toggle('on-preset', s.preset === 'pvp');
  $('ofFps').classList.toggle('on-preset', s.preset === 'fps');
  $('ofRevert').disabled = !s.canRevert;
}

async function startOptiFine() {
  if (ofWaiting) {
    ofWaiting = false;
    await fz.optifine.cancel();
  } else {
    try {
      await fz.optifine.install();
      ofWaiting = true;
      toast(t('optifine.net を開きました。「Download」を押してください'));
    } catch (e) { toast(errText(e), true); }   // e.g. the game is running
  }
  loadOptiFine();
}

fz.optifine.onInstalled(r => {
  if (typeof r.switched === 'boolean') { loadOptiFine(); return; }   // a switch made during the game, done now
  ofWaiting = false;
  if (r.ok) toast(t('OptiFine {0} を入れました', r.version || ''));
  else toast(t(r.error || 'OptiFine を入れられませんでした'), true);
  loadOptiFine();
  if ($('page-mods').classList.contains('on')) loadMods();
});
$('ofInstall').onclick = startOptiFine;
let ofSwitching = false;
$('ofOn').onclick = async () => {
  if (ofSwitching) return;
  ofSwitching = true;
  const on = !$('ofOn').classList.contains('on');
  try {
    const r = await fz.optifine.setEnabled(on);
    if (r && r.pending) toast(t(on ? 'ゲームを閉じたら ON にします' : 'ゲームを閉じたら OFF にします'));
    if ($('page-mods').classList.contains('on')) loadMods();
  } catch (e) { toast(errText(e), true); }
  ofSwitching = false;
  loadOptiFine();
};
$('ofFile').onclick = async () => {
  try {
    const r = await fz.optifine.addFile();
    if (r) { toast(t('OptiFine {0} を入れました', r.version || '')); loadOptiFine(); }
  } catch (e) { toast(errText(e), true); }
};
async function ofPreset(id) {
  try {
    await fz.optifine.preset(id);
    toast(t('OptiFine の設定を変えました。次にゲームを起動すると効きます'));
  } catch (e) { toast(errText(e), true); }
  loadOptiFine();
}
$('ofPvp').onclick = () => ofPreset('pvp');
$('ofFps').onclick = () => ofPreset('fps');
$('ofRevert').onclick = async () => {
  try { await fz.optifine.revert(); toast(t('OptiFine の設定を元に戻しました')); } catch (e) { toast(errText(e), true); }
  loadOptiFine();
};
// the first-start dialog: "あとで" asks again in 3 days, × / "もう聞かない" / installing never again
const OF_LATER_DAYS = 3;
const ofDone = patch => { $('ofModal').classList.remove('on'); fz.settings.set(patch); };
$('ofClose').onclick = () => ofDone({ ofAsked: true });
$('ofNever').onclick = () => ofDone({ ofAsked: true });
$('ofLater').onclick = () => ofDone({ ofAskAfter: Date.now() + OF_LATER_DAYS * 86400000 });
$('ofModalInstall').onclick = () => { ofDone({ ofAsked: true }); if (!ofWaiting) startOptiFine(); };

// ---------------------------------------------------------------- automatic updates
(function updates() {
  const pill = $('upd'), text = $('updText');
  let readyVersion = null;
  // a Mac: the launcher cannot replace itself, the pill opens the download instead
  const readyText = v => IS_MAC ? t('v{0} が出ています — クリックでダウンロード', v) : t('v{0} に更新できます — クリックで再起動', v);
  const show = (msg, ready) => { text.textContent = msg; pill.className = 'upd on' + (ready ? ' ready' : ''); };
  fz.update.onLauncher(d => {
    if (d.state === 'downloading') show(t('ランチャーの更新をダウンロード中… {0}%', d.percent || 0), false);
    if (d.state === 'ready') { readyVersion = d.version; show(readyText(d.version), true); }
  });
  fz.update.onMod(d => {
    if (d.state === 'done') toast(t('FzClient を {0} に更新しました', d.version));
    if (d.state === 'failed') toast(t('FzClient の更新をダウンロードできませんでした（今のまま起動します）'), true);
  });
  pill.onclick = async () => {
    if (!readyVersion) return;
    try { await fz.update.install(); } catch (e) { toast(errText(e), true); }
  };
  fz.update.status().then(s => { if (s && s.ready) { readyVersion = s.ready; show(readyText(s.ready), true); } });
})();


// ---------------------------------------------------------------- skins
// The 3D preview on the left, the library and the account's current skin / capes on the right.
let skinViewer = null, skinSel = null, skinCur = null, skinBusy = false, skinCapeId = null;

function skinImg(src) {
  return new Promise((ok, bad) => { const i = new Image(); i.onload = () => ok(i); i.onerror = bad; i.src = src; });
}

/** Front view of a skin as a small 16×32 picture (head, body, arms, legs and their outer layers). */
async function skinFront(src, slim) {
  const img = await skinImg(src);
  const c = document.createElement('canvas');
  c.width = 16; c.height = 32;
  const g = c.getContext('2d');
  g.imageSmoothingEnabled = false;
  const old = img.height === 32, aw = slim ? 3 : 4;
  const part = (sx, sy, w, h, dx, dy, flip) => {
    if (!flip) { g.drawImage(img, sx, sy, w, h, dx, dy, w, h); return; }
    g.save(); g.translate(dx + w, dy); g.scale(-1, 1); g.drawImage(img, sx, sy, w, h, 0, 0, w, h); g.restore();
  };
  part(8, 8, 8, 8, 4, 0);                                   // head
  part(20, 20, 8, 12, 4, 8);                                // body
  part(44, 20, aw, 12, 4 - aw, 8);                          // right arm (left on screen)
  part(4, 20, 4, 12, 4, 20);                                // right leg
  if (old) { part(44, 20, aw, 12, 12, 8, true); part(4, 20, 4, 12, 8, 20, true); }
  else { part(36, 52, aw, 12, 12, 8); part(20, 52, 4, 12, 8, 20); }
  part(40, 8, 8, 8, 4, 0);                                  // hat
  if (!old) {
    part(20, 36, 8, 12, 4, 8); part(44, 36, aw, 12, 4 - aw, 8); part(52, 52, aw, 12, 12, 8);
    part(4, 36, 4, 12, 4, 20); part(4, 52, 4, 12, 8, 20);
  }
  return c;
}

/** Back of a cape (the part you see in game) as a small picture. */
async function capeFront(src) {
  const img = await skinImg(src);
  const c = document.createElement('canvas');
  c.width = 10; c.height = 16;
  const g = c.getContext('2d');
  g.imageSmoothingEnabled = false;
  g.drawImage(img, 1, 1, 10, 16, 0, 0, 10, 16);
  return c;
}

function skinViewerReady() {
  if (skinViewer || !window.skinview3d) return skinViewer;
  const canvas = $('skinView');
  const box = canvas.parentElement;
  skinViewer = new skinview3d.SkinViewer({ canvas, width: box.clientWidth || 300, height: box.clientHeight || 360 });
  skinViewer.animation = new skinview3d.IdleAnimation();
  skinViewer.autoRotate = true;
  skinViewer.autoRotateSpeed = 0.6;
  skinViewer.zoom = 0.7;
  skinViewer.fov = 40;
  canvas.addEventListener('pointerdown', () => { skinViewer.autoRotate = false; });
  new ResizeObserver(() => { if (box.clientWidth && box.clientHeight) skinViewer.setSize(box.clientWidth, box.clientHeight); }).observe(box);
  return skinViewer;
}

async function skinShow() {
  const v = skinViewerReady();
  const sel = skinSel;
  $('skinTitle').textContent = sel ? sel.name : t('スキンがありません');
  document.querySelectorAll('#skinModel button').forEach(b => b.classList.toggle('on', sel && b.dataset.v === sel.variant));
  if (v) {
    if (sel && sel.image) await v.loadSkin(sel.image, { model: sel.variant === 'slim' ? 'slim' : 'default' });
    else v.loadSkin(null);
    const cape = skinCur && skinCur.capes.find(c => c.id === skinCapeId);
    if (cape && cape.image) await v.loadCape(cape.image); else v.loadCape(null);
  }
  const msa = skinCur && !skinCur.error;
  const isNow = sel && sel.kind === 'now';
  $('skinApply').disabled = !msa || !sel || isNow || skinBusy;
  $('skinReset').disabled = !msa || skinBusy;
  $('skinApply').textContent = isNow ? t('いま使っているスキンです') : t('このスキンにする');
  $('skinSave').hidden = !isNow || !sel.image;
  $('skinNote').textContent = skinCur && skinCur.error ? skinCur.error
    : isNow ? t('アカウントで使っているスキン') : sel ? t('ライブラリのスキン') : '';
  document.querySelectorAll('#skinNow .sk, #skinLib .sk').forEach(e => e.classList.toggle('sel', !!sel && e.dataset.key === sel.key));
}

function skinCard(item, onRemove) {
  const card = el('div', 'sk');
  card.dataset.key = item.key;
  skinFront(item.image, item.variant === 'slim').then(c => card.prepend(c)).catch(() => {});
  card.appendChild(el('span', null, esc(item.name)));
  if (item.kind === 'now') card.appendChild(el('span', 'badge', esc(t('使用中'))));
  card.onclick = () => { skinSel = item; skinShow(); };
  if (onRemove) {
    const x = el('button', 'x', '✕');
    x.title = t('ライブラリから消す');
    x.onclick = async ev => {
      ev.stopPropagation();
      if (!x.classList.contains('sure')) { x.classList.add('sure'); x.textContent = t('消す?'); setTimeout(() => { x.classList.remove('sure'); x.textContent = '✕'; }, 3000); return; }
      await onRemove();
    };
    card.appendChild(x);
  }
  return card;
}

async function skinLibrary(selectId) {
  const list = await fz.skins.list();
  const box = $('skinLib');
  box.innerHTML = '';
  if (!list.length) box.appendChild(el('div', 'empty', t('まだありません。PNG かプレイヤー名から追加できます。')));
  for (const e of list) {
    const item = { kind: 'lib', key: 'lib:' + e.id, id: e.id, name: e.name, variant: e.variant, image: e.image };
    box.appendChild(skinCard(item, async () => {
      await fz.skins.remove(e.id);
      if (skinSel && skinSel.key === item.key) skinSel = null;
      await skinLibrary();
      if (!skinSel) skinSel = skinNowItem() || null;
      skinShow();
    }));
    if (selectId && e.id === selectId) skinSel = item;
  }
  return list;
}

function skinNowItem() {
  if (!skinCur || !skinCur.skin) return null;
  const acc = current();
  return { kind: 'now', key: 'now', name: acc ? acc.name : t('いまのスキン'), variant: skinCur.skin.variant, image: skinCur.skin.image };
}

function skinCapes() {
  const box = $('skinCapes');
  box.innerHTML = '';
  if (!skinCur || skinCur.error) { box.appendChild(el('div', 'empty', esc(skinCur ? skinCur.error : ''))); return; }
  if (!skinCur.capes.length) { box.appendChild(el('div', 'empty', t('このアカウントはマントを持っていません'))); return; }
  const opts = [{ id: null, name: t('なし') }, ...skinCur.capes];
  for (const c of opts) {
    const card = el('div', 'cp' + ((skinCapeId || null) === c.id ? ' sel' : ''));
    if (c.image) capeFront(c.image).then(cv => card.prepend(cv)).catch(() => {});
    else card.appendChild(el('div', 'none', '–'));
    card.appendChild(el('span', null, esc(c.name)));
    card.onclick = async () => {
      if (skinBusy || (skinCapeId || null) === c.id) return;
      skinBusy = true;
      try {
        skinCur = await fz.skins.cape(c.id);
        skinCapeId = (skinCur.capes.find(x => x.active) || {}).id || null;
        toast(c.id ? t('マントを {0} にしました', c.name) : t('マントを外しました'));
      } catch (e) { toast(errText(e), true); }
      skinBusy = false;
      skinCapes();
      skinShow();
    };
    box.appendChild(card);
  }
}

async function loadSkins() {
  skinViewerReady();
  const now = $('skinNow');
  now.innerHTML = '';
  now.appendChild(el('div', 'empty', t('読み込み中…')));
  const libP = skinLibrary();
  try {
    skinCur = await fz.skins.current();
  } catch (e) {
    skinCur = { error: errText(e), capes: [] };
  }
  await libP;
  skinCapeId = (skinCur.capes.find(c => c.active) || {}).id || null;
  now.innerHTML = '';
  const item = skinNowItem();
  if (item) now.appendChild(skinCard(item));
  else now.appendChild(el('div', 'empty', esc(skinCur.error || t('標準のスキン（Steve / Alex）です'))));
  if (!skinSel || (skinSel.kind === 'now')) skinSel = item;
  if (!skinSel) { const first = document.querySelector('#skinLib .sk'); if (first) first.click(); }
  skinCapes();
  skinShow();
}

document.querySelectorAll('#skinModel button').forEach(b => b.onclick = async () => {
  if (!skinSel || skinSel.variant === b.dataset.v) return;
  skinSel.variant = b.dataset.v;
  if (skinSel.kind === 'lib') { try { await fz.skins.update(skinSel.id, { variant: b.dataset.v }); } catch (e) { toast(errText(e), true); } }
  skinShow();
  if (skinSel.kind === 'lib') skinLibrary(skinSel.id).then(skinShow);
});

$('skinApply').onclick = async () => {
  if (!skinSel || skinSel.kind !== 'lib' || skinBusy) return;
  skinBusy = true;
  $('skinApply').disabled = true;
  $('skinApply').textContent = t('変更中…');
  try {
    skinCur = await fz.skins.apply(skinSel.id, skinSel.variant);
    toast(t('スキンを {0} にしました（ゲームには次に入ったときから反映されます）', skinSel.name));
    homeSkin(current(), true);
    // the faces at once from the skin just put on (Mojang may still answer with the old one for a moment)
    const me = current();
    if (me && skinCur && skinCur.skin && skinCur.skin.image) {
      const url = await cutFace(skinCur.skin.image);
      if (url) {
        faces.set(me.uuid, url);
        for (const im of [$('acctFace'), $('homeFace'), ...document.querySelectorAll('.acc-face')]) {
          if (im.dataset.uuid === me.uuid) im.src = url;
        }
      }
    }
    skinBusy = false;
    skinSel = null;
    await loadSkins();
  } catch (e) {
    skinBusy = false;
    toast(errText(e), true);
    skinShow();
  }
};

/** "デフォルトに戻す": the account goes back to a standard skin (Steve / Alex...). The second click does it. */
let skinResetTimer = null;
$('skinReset').onclick = async () => {
  const b = $('skinReset');
  if (skinBusy) return;
  if (!b.classList.contains('sure')) {
    b.classList.add('sure', 'danger');
    b.textContent = t('もう一度押すと戻します');
    // back to normal after 3 s, whatever happens meanwhile (another skin being applied must not leave it armed)
    clearTimeout(skinResetTimer);
    skinResetTimer = setTimeout(() => {
      if (b.classList.contains('sure')) { b.classList.remove('sure', 'danger'); b.textContent = t('デフォルトに戻す'); }
    }, 3000);
    return;
  }
  clearTimeout(skinResetTimer);
  b.classList.remove('sure', 'danger');
  b.textContent = t('変更中…');
  skinBusy = true;
  skinShow();
  try {
    skinCur = await fz.skins.reset();
    toast(t('スキンをデフォルトに戻しました（ゲームには次に入ったときから反映されます）'));
    const me = current();
    homeSkin(me, true);
    // the faces at once from the standard skin the account has now
    if (me && skinCur && skinCur.skin && skinCur.skin.image) {
      const url = await cutFace(skinCur.skin.image);
      if (url) {
        faces.set(me.uuid, url);
        for (const im of [$('acctFace'), $('homeFace'), ...document.querySelectorAll('.acc-face')]) if (im.dataset.uuid === me.uuid) im.src = url;
      }
    }
    skinBusy = false;
    skinSel = null;
    await loadSkins();
  } catch (e) {
    skinBusy = false;
    toast(errText(e), true);
    skinShow();
  }
  b.textContent = t('デフォルトに戻す');
};

$('skinSave').onclick = async () => {
  if (!skinSel || skinSel.kind !== 'now') return;
  try {
    const e = await fz.skins.addData(skinSel.image.split(',')[1], skinSel.name, skinSel.variant);
    toast(t('ライブラリに保存しました'));
    await skinLibrary();
    skinShow();
    void e;
  } catch (e) { toast(errText(e), true); }
};

$('skinAddFile').onclick = async () => {
  try {
    const added = await fz.skins.addFile(skinSel ? skinSel.variant : 'classic');
    if (!added.length) return;
    await skinLibrary(added[0].id);
    skinShow();
    toast(t('{0} 個のスキンを追加しました', added.length));
  } catch (e) { toast(errText(e), true); }
};

async function skinAddPlayer() {
  const name = $('skinPlayer').value.trim();
  if (!name) return;
  $('skinAddPlayer').disabled = true;
  try {
    const e = await fz.skins.addPlayer(name);
    $('skinPlayer').value = '';
    await skinLibrary(e.id);
    skinShow();
    toast(t('{0} のスキンを追加しました', e.name));
  } catch (e) { toast(errText(e), true); }
  $('skinAddPlayer').disabled = false;
}
$('skinAddPlayer').onclick = skinAddPlayer;
$('skinPlayer').onkeydown = e => { if (e.key === 'Enter') skinAddPlayer(); };

// drop PNG files anywhere on the skin page
(function skinDrop() {
  const page = $('page-skins');
  page.addEventListener('dragover', e => { e.preventDefault(); page.classList.add('drop'); });
  page.addEventListener('dragleave', e => { if (e.target === page) page.classList.remove('drop'); });
  page.addEventListener('drop', async e => {
    e.preventDefault();
    page.classList.remove('drop');
    let last = null, n = 0;
    for (const f of e.dataTransfer.files) {
      if (!/\.png$/i.test(f.name)) continue;
      try {
        const b64 = await new Promise((ok, bad) => { const r = new FileReader(); r.onload = () => ok(String(r.result).split(',')[1]); r.onerror = bad; r.readAsDataURL(f); });
        last = await fz.skins.addData(b64, f.name, skinSel ? skinSel.variant : 'classic');
        n++;
      } catch (err) { toast(errText(err), true); }
    }
    if (last) { await skinLibrary(last.id); skinShow(); toast(t('{0} 個のスキンを追加しました', n)); }
  });
})();


// ---------------------------------------------------------------- PC optimisation
const OPT_GROUPS = [['windows', 'Windows'], ['network', 'ネットワーク'], ['gpu', 'グラフィック'], ['minecraft', 'Minecraft']];
const OPT_TEXT = {
  mouseAccel: ['マウス加速をオフ', '動かす速さで移動量が変わらなくなり、エイムが安定します。'],
  gameMode: ['ゲームモードをオン', 'ゲーム中は Windows Update などの裏の処理を抑えます。'],
  gameDvr: ['ゲームの録画（Xbox Game Bar）をオフ', '裏で録画し続ける機能を止めて、FPS が下がるのを防ぎます。'],
  gpuPref: ['Minecraft を高性能 GPU で動かす', 'ノート PC で、内蔵 GPU ではなく性能の高い GPU を使わせます。'],
  powerPlan: ['電源プランを「高パフォーマンス」に', 'CPU が省電力で遅くなるのを防ぎます（消費電力は増えます）。'],
  coreParking: ['CPU コアを眠らせない', 'コアパーキングを止めて、急に重くなったときのカクつきを減らします。'],
  sysResp: ['ゲームを優先する（マルチメディア設定）', '裏の処理に取っておく CPU の割合を減らします。'],
  prioSep: ['前面のウィンドウを優先', '今操作しているウィンドウに CPU の時間を多く回します。'],
  netThrottle: ['通信の制限を外す', '音楽や動画の再生中に通信を絞る Windows の機能を止めます。'],
  nicPower: ['LAN カードの省電力をオフ', '省電力で通信が一瞬止まるのを防ぎます（PC を再起動すると効きます）。'],
  nvidia: ['NVIDIA：FzClient 専用の設定', '電源を最大パフォーマンス、テクスチャ品質を高パフォーマンス、スレッド最適化をオンにします。ほかのゲームには影響しません。'],
  jvm: ['Java の最適化', 'メモリを最初から確保して、ガベージコレクションを Minecraft 向けに整えます。'],
  priority: ['ゲームの優先度を高く', '起動した Minecraft の CPU 優先度を「高」にします。'],
  x3d: ['キャッシュの大きいコアで動かす（Ryzen X3D）', 'Minecraft を 3D V-Cache の付いたコアだけで動かします。Windows がゲームだと気づかず、キャッシュの無いコアで動いてしまうのを防ぎます。'],
};
let optState = null, optWant = {}, optErrors = {}, optBusy = false;

async function loadOpt() {
  if (optBusy) return;
  const list = $('optList');
  if (!optState) list.innerHTML = '<div class="empty">' + esc(t('読み込み中…')) + '</div>';
  try {
    optState = await fz.opt.status();
  } catch (e) {
    list.innerHTML = '';
    list.appendChild(el('div', 'empty', esc(errText(e))));
    return;
  }
  optWant = {};
  renderOpt();
  renderOptResults();
  try {
    const d = await fz.opt.debug();
    $('optDebugText').textContent = '[state]\n' + (d.state || '-') + '\n\n[last change]\n' + (d.run || '-');
  } catch { /* fine */ }
}

function renderOpt() {
  const list = $('optList');
  list.innerHTML = '';
  for (const [g, label] of OPT_GROUPS) {
    const items = optState.tweaks.filter(x => x.group === g);
    if (!items.length) continue;
    list.appendChild(el('h3', null, esc(t(label))));
    for (const tw of items) {
      const want = tw.id in optWant ? optWant[tw.id] : tw.on;
      const row = el('div', 'opt' + (tw.id in optWant ? ' changed' : '') + (tw.available ? '' : ' na'));
      const [title, desc] = OPT_TEXT[tw.id] || [tw.id, ''];
      const tags = [];
      if (tw.recommended) tags.push(`<span class="tg rec">${esc(t('おすすめ'))}</span>`);
      if (tw.admin) tags.push(`<span class="tg adm">🛡 ${esc(t('管理者'))}</span>`);
      if (!tw.available) tags.push(`<span class="tg">${esc(t('この PC では使えません'))}</span>`);
      if (tw.id === 'coreParking' && optState.cpu) tags.push(`<span class="tg err">${esc(t('X3D の CPU では OFF がおすすめ'))}</span>`);
      if (optErrors[tw.id]) tags.push(`<span class="tg err">${esc(t(optErrors[tw.id]))}</span>`);
      row.appendChild(el('div', 'txt', `<b>${esc(t(title))}</b><small>${esc(t(desc))}</small><div class="tags">${tags.join('')}</div>`));
      row.appendChild(el('span', 'state' + (tw.on ? ' on' : ''), esc(t(tw.on ? '適用中' : '未適用'))));
      const sw = el('button', 'sw' + (want ? ' on' : ''));
      sw.disabled = !tw.available;
      sw.onclick = () => {
        const next = !want;
        if (next === tw.on) delete optWant[tw.id]; else optWant[tw.id] = next;
        renderOpt();
      };
      row.appendChild(sw);
      if (tw.id === 'netThrottle') {
        const dns = el('button', 'btn mini', esc(t('DNS キャッシュを消す')));
        dns.onclick = async () => { try { await fz.opt.flushDns(); toast(t('DNS キャッシュを消しました')); } catch (e) { toast(errText(e), true); } };
        row.insertBefore(dns, row.querySelector('.state'));
      }
      list.appendChild(row);
    }
  }
  const n = Object.keys(optWant).length;
  $('optApply').disabled = !n || optBusy;
  $('optApply').textContent = n ? t('適用（{0}）', n) : t('適用');
  const admin = optState.tweaks.some(x => x.admin && x.id in optWant);
  $('optMsg').textContent = admin ? t('🛡 のついた項目は、Windows が管理者の許可を求めます') : '';
}

async function optRun(want) {
  if (optBusy || !Object.keys(want).length) return;
  optBusy = true;
  $('optApply').disabled = true;
  $('optMsg').textContent = t('変更中…');
  try {
    const r = await fz.opt.change(want);
    optErrors = r.errors || {};
    const failed = Object.keys(optErrors).filter(k => k !== '_admin').length;
    const first = optErrors._admin || Object.values(optErrors)[0];
    toast(failed || optErrors._admin ? t('{0} 個は変更できませんでした', failed) + (first ? ' ― ' + t(first) : '') : t('{0} 個の設定を変更しました', r.done.length), !!(failed || optErrors._admin));
  } catch (e) {
    toast(errText(e), true);
  }
  optBusy = false;
  await loadOpt();
}

$('optApply').onclick = () => optRun(optWant);
$('optRec').onclick = async () => {
  if (!optState) return;
  const ids = await fz.opt.recommended(optState.nvidia);
  optWant = {};
  for (const tw of optState.tweaks) if (ids.includes(tw.id) && tw.available && !tw.on) optWant[tw.id] = true;
  renderOpt();
  if (!Object.keys(optWant).length) toast(t('おすすめの設定はもう全部適用されています'));
};
$('optRevert').onclick = () => {
  if (!optState) return;
  const btn = $('optRevert');
  if (!btn.classList.contains('sure')) {
    btn.classList.add('sure', 'danger');
    btn.textContent = t('本当に元に戻す?');
    setTimeout(() => { btn.classList.remove('sure', 'danger'); btn.textContent = t('すべて元に戻す'); }, 3000);
    return;
  }
  btn.classList.remove('sure', 'danger');
  btn.textContent = t('すべて元に戻す');
  const want = {};
  for (const tw of optState.tweaks) if (tw.on) want[tw.id] = false;
  if (!Object.keys(want).length) { toast(t('元に戻すものはありません')); return; }
  optRun(want);
};

// ---- measuring
function optHistory() {
  try { return JSON.parse(localStorage.getItem('fzOptResults') || '[]'); } catch { return []; }
}
function renderOptResults() {
  const box = $('optResults');
  box.innerHTML = '';
  const hist = optHistory();
  hist.forEach((r, i) => {
    const prev = hist[i + 1];
    const d = (k, better) => {
      if (!prev) return '';
      const diff = r[k] - prev[k];
      if (!diff) return '';
      const good = better === 'up' ? diff > 0 : diff < 0;
      return `<span class="${good ? 'up' : 'down'}">${diff > 0 ? '+' : ''}${Math.round(diff * 10) / 10}</span>`;
    };
    const card = el('div', 'res', `<div class="when">${esc(new Date(r.at).toLocaleString())} · ${r.seconds}${esc(t('秒'))} · ${r.frames} ${esc(t('フレーム'))}</div>
      <div class="nums">
        <div><b>${r.avgFps}</b><small>${esc(t('平均 FPS'))}</small>${d('avgFps', 'up')}</div>
        <div><b>${r.low1}</b><small>1% Low</small>${d('low1', 'up')}</div>
        <div><b>${r.low01}</b><small>0.1% Low</small>${d('low01', 'up')}</div>
        <div><b>${r.avgMs}</b><small>${esc(t('平均 ms'))}</small>${d('avgMs', 'down')}</div>
        <div><b>${r.worstMs}</b><small>${esc(t('最大 ms'))}</small>${d('worstMs', 'down')}</div>
        <div><b>${r.stutters}</b><small>${esc(t('カクつき'))}</small>${d('stutters', 'down')}</div>
      </div>`);
    box.appendChild(card);
  });
}
$('optMeasure').onclick = async () => {
  const btn = $('optMeasure');
  if (btn.disabled) return;
  const sec = +$('optSec').value || 20;
  btn.disabled = true;
  btn.textContent = t('計測中…');
  toast(t('{0} 秒間、ゲームの画面に戻って遊んでください', sec));
  try {
    const r = await fz.opt.measure(sec);
    r.at = Date.now();
    const hist = [r, ...optHistory()].slice(0, 5);
    try { localStorage.setItem('fzOptResults', JSON.stringify(hist)); } catch { /* fine */ }
    renderOptResults();
    toast(t('計測しました：平均 {0} FPS', r.avgFps));
  } catch (e) {
    toast(errText(e), true);
  }
  btn.disabled = false;
  btn.textContent = t('計測');
};

// ---------------------------------------------------------------- recording sounds (played here, so they are never recorded)
// start: two notes going up, stop: two going down, "saved the last seconds": one short chime.
// A new AudioContext for every sound, closed right after: one kept for hours could end up suspended (the window is
// minimized while the game runs) or tied to an output device Windows no longer uses, and then nothing was heard.
fz.rec.onSound(async kind => {
  const notes = { start: [660, 990], stop: [990, 660], save: [1320] }[kind];
  if (!notes) return;
  let ctx = null;
  try {
    ctx = new AudioContext();
    if (ctx.state !== 'running') await ctx.resume();
    const now = ctx.currentTime + 0.02;
    notes.forEach((f, i) => {
      const o = ctx.createOscillator(), g = ctx.createGain();
      o.type = 'sine';
      o.frequency.value = f;
      const at = now + i * 0.11;
      g.gain.setValueAtTime(0.0001, at);
      g.gain.exponentialRampToValueAtTime(0.18, at + 0.015);
      g.gain.exponentialRampToValueAtTime(0.0001, at + (kind === 'save' ? 0.35 : 0.16));
      o.connect(g).connect(ctx.destination);
      o.start(at);
      o.stop(at + 0.4);
    });
    setTimeout(() => { ctx.close().catch(() => {}); }, 900);
  } catch {
    if (ctx) ctx.close().catch(() => {});   // no sound device
  }
});
