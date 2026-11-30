'use strict';
/* global fzl, t, setLang, translateDom */
// The log window (main.js: openLogWindow). Only the lines in sight are put in the page, so 20,000 lines stay quick.
// Everything it gets is already masked by the launcher (src/core/logview.js), so copying is safe too.
const $ = id => document.getElementById(id);
const MAX = 20000;        // lines kept (the oldest go first)
const ROW = 18;           // px, one line (logs.css --row)
const view = $('view'), size = $('size'), rows = $('rows');

let source = 'game';
let all = [];             // { t: text, l: 'i' / 'w' / 'e', fz, w: width in characters, n: number in order }
let shown = [];           // the lines the level filter lets through, in order
let level = 'all';        // 'all' / 'warn' (warnings and errors) / 'error'
let query = '', qLow = '';
let hits = [];            // shown lines with the search text
let curHit = null;        // the line the search is on (Enter / Shift+Enter)
let follow = true;        // stuck to the bottom: new lines scroll into view
let unseen = 0;           // lines that came while scrolled up
let run = -2, total = 0;  // the game's output: which start, how many of its lines are here
let running = false;
let loading = false, loadSeq = 0;
let meta = null;          // what the last load said (file, mtime, cut, missing, last)
let lastExit = null;      // { code, crash } of the game that ended last
let cleared = false;
let nWarn = 0, nErr = 0, maxChars = 0, seq = 0, lastLevel = 'i';
let charW = 7.2;

// ---------------------------------------------------------------- lines
const HEAD = /^\[\d{1,2}:\d{2}:\d{2}\] \[[^\]]*\/([A-Z]+)\]/;   // [12:34:56] [Client thread/WARN]
const STACK = /^\s+at |^\s*\.\.\. \d+ more|^Caused by: |^\s*Suppressed: /;
const EXC = /^(?:[\w$]+\.)+[\w$]*(?:Exception|Error|Throwable)\b|\b(?:EXCEPTION_ACCESS_VIOLATION|SIGSEGV|A fatal error has been detected)\b/;
const FZ = /fzclient|^\[launcher\]/i;
const WIDE = /[ᄀ-ᅟ⺀-꓏가-힣豈-﫿︰-﹏＀-｠￠-￦]/g;

function classify(text) {
  let l = 'i';
  const m = HEAD.exec(text);
  if (m) {
    l = m[1] === 'ERROR' || m[1] === 'FATAL' ? 'e' : m[1] === 'WARN' ? 'w' : 'i';
    // a stack trace the game printed (System.err) comes as INFO lines of [STDERR]
    if (l === 'i' && text.includes('[STDERR]') && /(?:Exception|Error)\b|\sat [\w$.<>]+\(/.test(text)) l = 'e';
  } else if (STACK.test(text)) l = lastLevel === 'i' ? 'e' : lastLevel;
  else if (EXC.test(text)) l = 'e';
  lastLevel = l;
  return l;
}

function make(text) {
  const l = classify(text);
  const wide = text.match(WIDE);
  const tabs = text.split('\t').length - 1;
  return { t: text, l, fz: l === 'i' && FZ.test(text), w: text.length + (wide ? wide.length : 0) + tabs * 7, n: seq++ };
}

const passes = e => level === 'all' || (level === 'warn' ? e.l !== 'i' : e.l === 'e');
const matches = e => !!qLow && e.t.toLowerCase().includes(qLow);
function count(e, d) {
  if (e.l === 'w') nWarn += d;
  else if (e.l === 'e') nErr += d;
}

function reset() {
  all = []; shown = []; hits = []; curHit = null;
  nWarn = nErr = maxChars = 0; lastLevel = 'i'; unseen = 0; cleared = false;
}

function append(lines) {
  let added = 0;
  for (const s of lines) {
    const e = make(String(s));
    all.push(e);
    count(e, 1);
    if (e.w > maxChars) maxChars = e.w;
    if (passes(e)) {
      shown.push(e);
      added++;
      if (matches(e)) hits.push(e);
    }
  }
  if (!follow) unseen += added;
  trim();
  schedule();
}

/** Over MAX: the oldest lines go (a little at a time over, so it is not every line). */
function trim() {
  if (all.length <= MAX + 1000) return;
  const k = all.length - MAX;
  for (let i = 0; i < k; i++) { all[i].gone = true; count(all[i], -1); }
  all.splice(0, k);
  let r = 0;
  while (r < shown.length && shown[r].gone) r++;
  if (!r) return;
  shown.splice(0, r);
  hits = hits.filter(e => !e.gone);
  if (curHit && curHit.gone) curHit = null;
  if (!follow) view.scrollTop = Math.max(0, view.scrollTop - r * ROW);   // the same lines stay in sight
}

/** The level filter changed: the line at the top stays at the top (or the next one that is still shown). */
function refilter() {
  const anchor = shown[Math.floor(view.scrollTop / ROW)];
  shown = all.filter(passes);
  hits = shown.filter(matches);
  if (curHit && !passes(curHit)) curHit = null;
  if (!follow && anchor) {
    let lo = 0, hi = shown.length;
    while (lo < hi) { const mid = (lo + hi) >> 1; if (shown[mid].n < anchor.n) lo = mid + 1; else hi = mid; }
    view.scrollTop = lo * ROW;
  }
  schedule();
}

// ---------------------------------------------------------------- drawing (only what is in sight)
const esc = s => s.replace(/[&<>]/g, c => (c === '&' ? '&amp;' : c === '<' ? '&lt;' : '&gt;'));
function marked(s, cur) {
  const low = s.toLowerCase();
  let out = '', i = 0, j;
  while ((j = low.indexOf(qLow, i)) !== -1) {
    out += esc(s.slice(i, j)) + (cur ? '<mark class="c">' : '<mark>') + esc(s.slice(j, j + qLow.length)) + '</mark>';
    i = j + qLow.length;
  }
  return out + esc(s.slice(i));
}
function rowHtml(e) {
  const cls = 'r' + (e.l !== 'i' ? ' ' + e.l : e.fz ? ' fz' : '') + (e === curHit ? ' cur' : '');
  return '<div class="' + cls + '">' + (qLow ? marked(e.t, e === curHit) : esc(e.t)) + '</div>';
}

let raf = 0, lastHtml = '';
function schedule() { if (!raf) raf = requestAnimationFrame(render); }
function render() {
  raf = 0;
  const height = shown.length * ROW + 12;   // 6 px of room above and below
  size.style.height = height + 'px';
  size.style.width = Math.ceil(maxChars * charW + 28) + 'px';
  if (follow) view.scrollTop = view.scrollHeight;
  // scrollTop can still be the old one right after the list got shorter (a filter): never past the end
  const h = view.clientHeight, top = Math.min(view.scrollTop, Math.max(0, height - h));
  const first = Math.max(0, Math.floor(top / ROW) - 10);
  const last = Math.min(shown.length, Math.ceil((top + h) / ROW) + 10);
  rows.style.transform = 'translateY(' + first * ROW + 'px)';
  let html = '';
  for (let i = first; i < last; i++) html += rowHtml(shown[i]);
  if (html !== lastHtml) { rows.innerHTML = html; lastHtml = html; }
  status();
}

view.addEventListener('scroll', () => {
  const bottom = view.scrollTop + view.clientHeight >= view.scrollHeight - ROW;
  if (bottom !== follow) {
    follow = bottom;
    if (follow) unseen = 0;
  }
  schedule();
}, { passive: true });
window.addEventListener('resize', schedule);

function toBottom() {
  follow = true;
  unseen = 0;
  view.scrollTop = view.scrollHeight;
  schedule();
}

// ---------------------------------------------------------------- everything around the log
const fmtTime = ms => new Date(ms).toLocaleString(document.documentElement.lang === 'en' ? 'en-US' : 'ja-JP',
  { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' });

function status() {
  const badge = n => (n > 999 ? '999+' : n ? String(n) : '');
  $('nWarn').textContent = badge(nWarn + nErr);   // the 警告 filter shows the errors too
  $('nErr').textContent = badge(nErr);
  // search
  if (!qLow) $('hits').textContent = '';
  else if (!hits.length) $('hits').textContent = t('見つかりません');
  else $('hits').textContent = curHit ? `${hits.indexOf(curHit) + 1} / ${hits.length}` : t('{0} 件', hits.length);
  // nothing to show
  let msg = '';
  if (!shown.length && !loading) {
    if (cleared) msg = source === 'game' ? t('表示をクリアしました。新しい行はここに出ます') : t('表示をクリアしました。上のボタンを押すと読み直します');
    else if (all.length) msg = level === 'error' ? t('エラーはありません') : t('警告やエラーはありません');
    else if (source === 'game') msg = running ? t('ゲームの出力を待っています…') : t('まだゲームの出力はありません。\nプレイを押すと、ここにそのまま表示されます');
    else if (source === 'latest') msg = t('latest.log がまだありません。\nゲームを一度起動すると作られます');
    else msg = t('クラッシュレポートはありません');
  }
  $('empty').textContent = msg;
  $('empty').classList.toggle('on', !!msg);
  // jump to the newest
  const jump = !follow && shown.length * ROW + 12 > view.clientHeight;   // only when there is a bottom to go to
  $('jump').classList.toggle('on', jump);
  $('jumpText').textContent = unseen ? t('新しい行 {0}', unseen > 9999 ? '9999+' : unseen)
    : source === 'game' ? t('最新へ') : t('いちばん下へ');
  // bottom line
  const parts = [t('{0} 行', all.length.toLocaleString())];
  if (meta && meta.file) parts.push(meta.file);
  if (source === 'game' && meta && meta.last && meta.mtime) parts.push(t('前回の起動（{0}）', fmtTime(meta.mtime)));
  else if (meta && meta.mtime && source !== 'game') parts.push(t('更新 {0}', fmtTime(meta.mtime)));
  if (meta && meta.cut) parts.push(t('最後の {0} 行だけ', MAX.toLocaleString()));
  $('info').textContent = parts.join(' · ');
  $('follow').textContent = source === 'game' && running ? (follow ? t('自動スクロール中') : t('一時停止中（いちばん下で再開）')) : '';
}

function showRunning() {
  $('live').classList.toggle('on', running);
}

/** A crash report from the game that just ended: offered above the log (unless it is already shown). */
function showNote() {
  const crash = lastExit && lastExit.crash;
  const on = !!crash && !running && (source !== 'crash' || !meta || meta.file !== crash);   // on the crash tab: an older one shown
  $('noteText').textContent = on ? t('ゲームがクラッシュしました（{0}）', crash) : '';
  $('note').classList.toggle('on', on);
}

async function load(src) {
  source = ['game', 'latest', 'crash'].includes(src) ? src : 'game';
  document.querySelectorAll('#src button').forEach(b => b.classList.toggle('on', b.dataset.src === source));
  const my = ++loadSeq;
  loading = true;
  reset();
  meta = null;
  schedule();
  let r;
  try { r = await fzl.load(source); } catch { r = { lines: [], missing: true, run: -1, total: 0 }; }
  if (my !== loadSeq) return;   // another tab was pressed meanwhile
  loading = false;
  meta = r;
  if (source === 'game') { run = r.run; total = r.total; }
  if (typeof r.running === 'boolean') running = r.running;
  append(r.lines || []);
  // a crash report reads from the top (what went wrong is there), the others from the newest line
  if (source === 'crash') { follow = false; unseen = 0; view.scrollTop = 0; view.scrollLeft = 0; } else toBottom();
  showRunning();
  showNote();
  schedule();
}

// new lines of the game's output (every 150 ms or so while the game runs)
fzl.onLines(b => {
  if (source !== 'game' || loading || !b) return;
  if (b.run !== run) {
    if (b.from !== 0) { load('game'); return; }
    // the game was started again: a fresh log
    reset();
    meta = { file: '' };
    run = b.run; total = 0;
    running = true;
    follow = true;
    showRunning();
    showNote();
  }
  if (b.from > total) { load('game'); return; }   // some were missed: everything again
  const lines = b.from < total ? b.lines.slice(total - b.from) : b.lines;
  total = b.from + b.lines.length;
  if (lines.length) append(lines);
});

fzl.onState(s => {
  running = !!s.running;
  if (s.running) lastExit = null;
  else lastExit = { code: s.code, crash: s.crash || null };
  showRunning();
  showNote();
  schedule();
});

// latest.log and the crash report are files that may have changed (a new crash): read again even on the same tab
fzl.onShow(src => { if (src && (src !== source || src !== 'game')) load(src); });

// ---------------------------------------------------------------- search
let qTimer = 0;
$('q').addEventListener('input', () => {
  clearTimeout(qTimer);
  qTimer = setTimeout(() => {
    query = $('q').value;
    qLow = query.toLowerCase();
    hits = qLow ? shown.filter(matches) : [];
    curHit = null;
    lastHtml = '';
    schedule();
  }, 120);
});

/** The next (dir 1) or previous (-1) line with the search text, from the current one or from what is in sight. */
function gotoHit(dir) {
  if (!hits.length) return;
  let i = curHit ? hits.indexOf(curHit) : -1;
  if (i < 0) {
    const topN = (shown[Math.floor(view.scrollTop / ROW)] || {}).n || 0;
    i = hits.findIndex(e => e.n >= topN);
    if (i < 0) i = 0;
    if (dir < 0) i = (i - 1 + hits.length) % hits.length;
  } else i = (i + dir + hits.length) % hits.length;
  curHit = hits[i];
  const row = shown.indexOf(curHit);
  follow = false;
  view.scrollTop = Math.max(0, row * ROW - view.clientHeight / 2 + ROW);
  // sideways too, when the match is out of sight
  const x = curHit.t.toLowerCase().indexOf(qLow) * charW;
  if (x < view.scrollLeft || x > view.scrollLeft + view.clientWidth - 80) view.scrollLeft = Math.max(0, x - 60);
  lastHtml = '';
  schedule();
}
$('next').onclick = () => gotoHit(1);
$('prev').onclick = () => gotoHit(-1);
$('q').addEventListener('keydown', e => {
  if (e.key === 'Enter') {
    e.preventDefault();
    // the debounce may still be waiting: search now
    if ($('q').value !== query) { clearTimeout(qTimer); query = $('q').value; qLow = query.toLowerCase(); hits = qLow ? shown.filter(matches) : []; curHit = null; }
    gotoHit(e.shiftKey ? -1 : 1);
  } else if (e.key === 'Escape') {
    if ($('q').value) { $('q').value = ''; $('q').dispatchEvent(new Event('input')); } else $('q').blur();
  }
});
document.addEventListener('keydown', e => {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f') { e.preventDefault(); $('q').focus(); $('q').select(); }
  else if (e.key === 'End' && e.ctrlKey && document.activeElement !== $('q')) toBottom();
});

// ---------------------------------------------------------------- buttons
document.querySelectorAll('#src button').forEach(b => b.onclick = () => load(b.dataset.src));
document.querySelectorAll('#lvl button').forEach(b => b.onclick = () => {
  level = b.dataset.lvl;
  document.querySelectorAll('#lvl button').forEach(x => x.classList.toggle('on', x === b));
  refilter();
});
$('jump').onclick = toBottom;
$('noteBtn').onclick = () => load('crash');

let toastTimer = 0;
function toast(text) {
  const el = $('toast');
  el.textContent = text;
  el.classList.add('on');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove('on'), 2500);
}
$('copy').onclick = async () => {
  if (!shown.length) { toast(t('コピーする行がありません')); return; }
  const ok = await fzl.copy(shown.map(e => e.t).join('\n')).catch(() => false);
  toast(ok ? t('{0} 行をコピーしました', shown.length.toLocaleString()) : t('コピーできませんでした'));
};
$('folder').onclick = () => fzl.folder(source);
$('clear').onclick = () => {
  reset();
  cleared = true;
  follow = true;
  lastHtml = '';
  schedule();
};

$('wMin').onclick = () => fzl.win('min');
$('wMax').onclick = () => fzl.win('max');
$('wClose').onclick = () => fzl.win('close');

// ---------------------------------------------------------------- theme / start
function applyTheme(name) {
  const k = name && name !== 'dark' ? name : '';
  if (k) document.documentElement.dataset.theme = k; else delete document.documentElement.dataset.theme;
}
fzl.onTheme(applyTheme);

/** The width of one character of the log's font, for the sideways scroll. */
function measure() {
  const probe = document.createElement('span');
  probe.textContent = '0'.repeat(200);
  probe.style.visibility = 'hidden';
  rows.appendChild(probe);
  const w = probe.getBoundingClientRect().width / 200;
  probe.remove();
  lastHtml = '';
  if (w > 3) charW = w;
}

(async () => {
  if (fzl.platform === 'darwin') document.documentElement.classList.add('mac');
  let st = { lang: 'ja', theme: 'dark', want: 'game', running: false, lastExit: null };
  try { st = await fzl.init(); } catch { /* defaults */ }
  setLang(st.lang);
  translateDom();
  document.title = t('FzClient ログ');
  if (fzl.platform === 'darwin') $('q').placeholder = t('検索（⌘F）');
  applyTheme(st.theme);
  running = !!st.running;
  lastExit = st.lastExit || null;
  measure();
  if (document.fonts) document.fonts.ready.then(() => { measure(); schedule(); });
  document.body.classList.remove('boot');
  await load(st.want);
})();
