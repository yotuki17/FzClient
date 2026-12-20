'use strict';
/* global t, LANG */
// The trim bar under a clip and the "Discord に送る" dialog, for the launcher's gallery (app.js) and the Alt+X
// overlay's (overlay/overlay.js). Both pages give their bridge: api.clip (trim / send / cancel / onJob / choices /
// setChoices) and api.dest.list(). The work itself is done by the launcher (src/core/clipsend.js).
const ClipEdit = (() => {
  const jobs = new Map();   // job id -> progress callback
  let listening = null;
  const newJob = () => Math.random().toString(36).slice(2, 10) + Date.now().toString(36).slice(-4);
  function listen(api) {
    if (listening === api) return;
    listening = api;
    api.clip.onJob(p => { const cb = p && jobs.get(p.job); if (cb) cb(p); });
  }
  const mk = (tag, cls, text) => {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  };
  const clock = s => {
    s = Math.max(0, s || 0);
    const m = Math.floor(s / 60), r = s - m * 60;
    return `${m}:${r < 10 ? '0' : ''}${r.toFixed(1)}`;
  };
  const mb = n => (n >= 1024 * 1024 ? (n / 1024 / 1024).toFixed(1) + ' MB' : Math.max(1, Math.round(n / 1024)) + ' KB');
  const STAGE = { trim: '切り出し中', probe: '準備中', compress: '圧縮中', upload: 'Discord に送信中', wait: 'Discord の制限で待っています' };
  const rawErr = e => String((e && e.message) || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
  const MIN = 0.2;
  /** The launcher's error in the page's language (for the overlay; the launcher's page has its own errText). */
  function errText(e) {
    const raw = rawErr(e);
    const f = /^ffmpeg が失敗しました（コード (-?\d+)）$/.exec(raw);
    if (f) return t('ffmpeg が失敗しました（コード {0}）', f[1]);
    const h = /^(.+?)（(HTTP [^）]*)）$/.exec(raw);
    if (h) return LANG === 'en' ? `${t(h[1])} (${h[2]})` : raw;
    return t(raw);
  }

  // ---------------------------------------------------------------- the trim bar

  /**
   * o: { api, video (the page's <video>), mount (an element to put the bar in), primary ('primary' | 'main': the
   * page's button class for the main action), toast(text, err), errText(e), onSaved(file), onToggle(open) }
   */
  function trimBar(o) {
    listen(o.api);
    const root = mk('div', 'ce-trim');
    root.hidden = true;
    const track = mk('div', 'ce-track');
    const strip = mk('img', 'ce-strip');
    strip.alt = '';
    strip.draggable = false;
    const shadeL = mk('div', 'ce-shade l'), shadeR = mk('div', 'ce-shade r');
    const sel = mk('div', 'ce-sel');
    const hs = mk('button', 'ce-h s'), he = mk('button', 'ce-h e');
    sel.append(hs, he);
    const head = mk('i', 'ce-head');
    track.append(strip, shadeL, shadeR, sel, head);

    const row = mk('div', 'ce-row');
    const setS = mk('button', 'btn ce-set'), setE = mk('button', 'btn ce-set');
    const times = mk('span', 'ce-times');
    const tS = mk('b'), tE = mk('b'), len = mk('span', 'ce-len');
    times.append(tS, document.createTextNode(' – '), tE, len);
    const last = mk('span', 'ce-last');
    const lastLabel = mk('small');
    last.append(lastLabel);
    const chips = [];
    for (const n of [10, 15, 30]) {
      const b = mk('button', 'ce-chip');
      chips.push([b, n]);
      b.onclick = () => { if (!dur) return; set(Math.max(0, dur - n), dur); seek(start); };
      last.append(b);
    }
    const seg = mk('span', 'ce-seg');
    const mCopy = mk('button'), mExact = mk('button');
    seg.append(mCopy, mExact);
    const save = mk('button', 'btn ' + (o.primary || 'primary') + ' ce-save');
    row.append(setS, times, setE, last, seg, save);
    const hint = mk('div', 'ce-hint');
    const prog = mk('div', 'ce-prog');
    prog.hidden = true;
    const bar = mk('div', 'ce-bar'), fill = mk('i');
    bar.append(fill);
    const ptext = mk('span', 'ce-ptext'), stop = mk('button', 'btn ce-cancel');
    prog.append(bar, ptext, stop);
    root.append(track, row, hint, prog);
    o.mount.append(root);
    /** The words, in the page's language (set when the bar opens: the page picks its language after this was made). */
    function labels() {
      hs.setAttribute('aria-label', t('開始')); he.setAttribute('aria-label', t('終了'));
      hs.title = t('開始（I キー: 今の位置）'); he.title = t('終了（O キー: 今の位置）');
      setS.textContent = t('開始') + ' [I]'; setE.textContent = t('終了') + ' [O]';
      setS.title = t('今の再生位置を開始にする'); setE.title = t('今の再生位置を終了にする');
      lastLabel.textContent = t('最後の');
      for (const [b, n] of chips) b.textContent = t('{0} 秒', n);
      mCopy.textContent = t('速い'); mExact.textContent = t('正確');
      save.textContent = t('新しいファイルに保存');
      stop.textContent = t('中止');
    }

    const v = o.video;
    let item = null, dur = 0, start = 0, end = 0, mode = 'copy', job = null, raf = 0;

    o.api.clip.choices().then(c => { if (c && c.trimMode === 'exact') mode = 'exact'; drawMode(); }).catch(() => {});
    function drawMode() {
      mCopy.classList.toggle('on', mode === 'copy');
      mExact.classList.toggle('on', mode === 'exact');
      hint.textContent = mode === 'copy'
        ? t('速い: 作り直さずにコピーするので一瞬です。開始は直前の区切り（2 秒ごと）に合うので、少し前から始まることがあります')
        : t('正確: 選んだ通りの位置で切ります。映像を作り直すので少し時間がかかります');
    }
    const pickMode = m => { mode = m; drawMode(); o.api.clip.setChoices({ trimMode: m }).catch(() => {}); };
    mCopy.onclick = () => pickMode('copy');
    mExact.onclick = () => pickMode('exact');

    function set(s, e) {
      s = Math.max(0, Math.min(s, dur - MIN));
      e = Math.min(dur, Math.max(e, s + MIN));
      start = s;
      end = e;
      draw();
    }
    const pct = x => (dur ? (x / dur) * 100 : 0);
    function draw() {
      sel.style.left = pct(start) + '%';
      sel.style.width = (pct(end) - pct(start)) + '%';
      shadeL.style.width = pct(start) + '%';
      shadeR.style.left = pct(end) + '%';
      tS.textContent = clock(start);
      tE.textContent = clock(end);
      len.textContent = '  ' + t('長さ {0} 秒', (end - start).toFixed(1));
      const whole = isWhole();
      save.disabled = whole || !!job;
      save.title = whole ? t('両端をドラッグして範囲を選んでください') : '';
      drawHead();
    }
    function drawHead() { head.style.left = pct(v.currentTime || 0) + '%'; }
    const isWhole = () => !dur || (start < 0.05 && end > dur - 0.05);
    const seek = x => { try { v.currentTime = Math.max(0, Math.min(dur, x)); } catch { /* not loaded */ } drawHead(); };

    // the preview plays the part picked, over and over
    function loop() {
      raf = requestAnimationFrame(loop);
      if (!dur || v.paused || drag) { drawHead(); return; }
      if (v.currentTime >= end - 0.03 || v.currentTime < start - 0.3) v.currentTime = start;
      drawHead();
    }

    // dragging a handle, or a click on the strip to look at that moment
    let drag = null;
    const timeAt = x => { const r = track.getBoundingClientRect(); return Math.max(0, Math.min(1, (x - r.left) / r.width)) * dur; };
    function grab(which) {
      return e => {
        if (!dur || job) return;
        e.preventDefault();
        e.stopPropagation();
        drag = which;
        (which === 's' ? hs : he).focus();
        (which === 's' ? hs : he).setPointerCapture(e.pointerId);
      };
    }
    hs.onpointerdown = grab('s');
    he.onpointerdown = grab('e');
    const move = e => {
      if (!drag) return;
      const x = timeAt(e.clientX);
      if (drag === 's') set(x, end); else set(start, x);
      seek(drag === 's' ? start : end);
    };
    hs.onpointermove = move;
    he.onpointermove = move;
    hs.onpointerup = he.onpointerup = () => { drag = null; };
    track.onpointerdown = e => { if (dur && e.target !== hs && e.target !== he) seek(timeAt(e.clientX)); };
    // the keys on a handle: arrows move it (Shift: 1 s)
    const nudge = which => e => {
      if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
      e.preventDefault();
      e.stopPropagation();
      const d = (e.key === 'ArrowLeft' ? -1 : 1) * (e.shiftKey ? 1 : 0.1);
      if (which === 's') { set(start + d, end); seek(start); } else { set(start, end + d); seek(end); }
    };
    hs.onkeydown = nudge('s');
    he.onkeydown = nudge('e');
    setS.onclick = () => set(v.currentTime, end);
    setE.onclick = () => set(start, v.currentTime);
    function onKey(e) {
      if (root.hidden || e.ctrlKey || e.altKey || e.metaKey || job) return;
      if (e.target && /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName)) return;
      if (document.querySelector('.ce-modal')) return;
      const k = e.key.toLowerCase();
      if (k === 'i') { e.preventDefault(); e.stopPropagation(); set(v.currentTime, end); }
      else if (k === 'o') { e.preventDefault(); e.stopPropagation(); set(start, v.currentTime); }
    }
    document.addEventListener('keydown', onKey, true);

    function ready() {
      dur = Number.isFinite(v.duration) ? v.duration : 0;
      if (dur && !(end > 0)) set(0, dur);
      else if (dur) set(start, end);
    }

    function showProgress(p) {
      prog.hidden = false;
      fill.style.width = Math.max(0, Math.min(100, p.percent | 0)) + '%';
      ptext.textContent = `${t(STAGE[p.stage] || '準備中')} ${p.percent | 0}%`;
    }

    save.onclick = async () => {
      if (!item || isWhole() || job) return;
      job = newJob();
      const id = job;
      jobs.set(id, showProgress);
      row.classList.add('busy');
      draw();
      showProgress({ stage: 'trim', percent: 0 });
      try {
        const r = await o.api.clip.trim(id, item.file, start, end, mode);
        if (r && r.file) {
          o.toast(t('保存しました: {0}', r.file));
          if (o.onSaved) o.onSaved(r.file);
        }
      } catch (e) {
        if (rawErr(e) !== 'キャンセルしました') o.toast(o.errText(e), true);
      } finally {
        jobs.delete(id);
        if (job === id) job = null;
        prog.hidden = true;
        row.classList.remove('busy');
        draw();
      }
    };
    stop.onclick = () => { if (job) o.api.clip.cancel(job); };

    v.addEventListener('loadedmetadata', () => { if (item) ready(); });
    v.addEventListener('durationchange', () => { if (item && !dur) ready(); });

    const api = {
      /** Shows the bar for this clip ({ file, size }) in the video above. */
      open(it) {
        item = it;
        dur = 0; start = 0; end = 0;
        labels();
        root.hidden = false;
        strip.hidden = false;
        strip.onerror = () => { strip.hidden = true; };
        strip.src = 'fzshot://strip/' + encodeURIComponent(it.file);
        drawMode();
        if (v.readyState >= 1) ready(); else draw();
        cancelAnimationFrame(raf);
        raf = requestAnimationFrame(loop);
        if (o.onToggle) o.onToggle(true);
      },
      close() {
        if (root.hidden) return;
        root.hidden = true;
        cancelAnimationFrame(raf);
        item = null;
        if (o.onToggle) o.onToggle(false);
      },
      isOpen: () => !root.hidden,
      busy: () => !!job,
      /** The part picked, or null when it is the whole clip (or the bar is closed). */
      range: () => (root.hidden || isWhole() ? null : { start, end }),
      mode: () => mode,
      duration: () => dur,
    };
    return api;
  }

  // ---------------------------------------------------------------- "Discord に送る"

  /**
   * o: { api, item: { file, kind, size }, range: { start, end } | null (a part of the clip picked in the trim bar),
   * mode ('copy' | 'exact', how that part is cut), duration (s, for the size of a part), primary, toast, errText,
   * openSettings() (the launcher's page only: a button to add destinations) }
   */
  async function sendDialog(o) {
    listen(o.api);
    if (document.querySelector('.ce-modal')) return;
    const it = o.item;
    const modal = mk('div', 'ce-modal');
    const dlg = mk('div', 'ce-dlg');
    dlg.setAttribute('role', 'dialog');
    modal.append(dlg);
    const h = mk('div', 'ce-hd');
    h.append(mk('b', null, t('Discord に送る')));
    const x = mk('button', 'ce-x', '×');
    x.title = t('閉じる');
    h.append(x);
    const what = mk('div', 'ce-what');
    const pic = mk('img');
    pic.alt = '';
    pic.src = (it.kind === 'clip' ? 'fzshot://cthumb/' : 'fzshot://thumb/') + encodeURIComponent(it.file);
    pic.onerror = () => { pic.style.visibility = 'hidden'; };
    const wt = mk('div');
    wt.append(mk('b', null, it.file), mk('small', 'ce-meta'));
    what.append(pic, wt);

    const form = mk('div', 'ce-form');
    const fDest = mk('label', 'ce-f');
    const destSel = mk('select');
    fDest.append(mk('span', null, t('送り先')), destSel);
    const empty = mk('div', 'ce-empty');
    const fMsg = mk('label', 'ce-f');
    const msg = mk('textarea');
    msg.maxLength = 2000;
    msg.rows = 2;
    msg.placeholder = t('メッセージ（なくても OK）');
    fMsg.append(mk('span', null, t('メッセージ')), msg);
    const partRow = mk('label', 'ce-chk');
    const part = mk('input');
    part.type = 'checkbox';
    partRow.append(part, mk('span'));
    const linkRow = mk('label', 'ce-chk');
    const link = mk('input');
    link.type = 'checkbox';
    linkRow.append(link, mk('span', null, t('送ったらリンクをコピー')));
    const size = mk('div', 'ce-size');
    form.append(fDest, empty, fMsg, partRow, linkRow, size);

    const prog = mk('div', 'ce-prog');
    prog.hidden = true;
    const bar = mk('div', 'ce-bar'), fill = mk('i');
    bar.append(fill);
    const ptext = mk('span', 'ce-ptext');
    prog.append(bar, ptext);
    const result = mk('div', 'ce-result');
    result.hidden = true;

    const btns = mk('div', 'ce-btns');
    const cancel = mk('button', 'btn', t('キャンセル'));
    const shrink = mk('button', 'btn', t('圧縮して送る'));
    const go = mk('button', 'btn ' + (o.primary || 'primary'), t('送る'));
    btns.append(cancel, shrink, go);
    const note = mk('p', 'ce-note', t('ボタンを押したときだけ送ります。メッセージの @everyone などで通知は飛びません'));
    dlg.append(h, what, form, prog, result, btns, note);
    document.body.append(modal);
    requestAnimationFrame(() => modal.classList.add('on'));

    let dests = [], job = null, closed = false, tooBig = null;
    const choices = await o.api.clip.choices().catch(() => null) || {};
    try { dests = await o.api.dest.list() || []; } catch { dests = []; }
    link.checked = choices.sendCopyLink !== false;
    for (const d of dests) {
      const op = mk('option', null, `${d.name}  (${t('上限 {0} MB', d.limitMb)})`);
      op.value = d.id;
      destSel.append(op);
    }
    if (dests.some(d => d.id === choices.sendLastDest)) destSel.value = choices.sendLastDest;
    if (!dests.length) {
      fDest.hidden = true;
      empty.append(mk('span', null, t('送り先がありません。ランチャーの「設定」→「Discord に送る」で、チャンネルのウェブフックを追加してください')));
      if (o.openSettings) {
        const b = mk('button', 'btn', t('設定を開く'));
        b.onclick = () => { close(); o.openSettings(); };
        empty.append(b);
      }
    } else empty.hidden = true;
    const range = it.kind === 'clip' ? o.range : null;
    partRow.hidden = !range;
    if (range) {
      part.checked = true;
      partRow.lastChild.textContent = t('選んだ範囲だけ送る（{0} – {1}）', clock(range.start), clock(range.end));
    }
    const dest = () => dests.find(d => d.id === destSel.value) || null;
    const limit = () => (dest() ? dest().limitMb * 1024 * 1024 : 0);
    /** The size that would be sent (a part: its share of the clip, about). */
    const sizeNow = () => {
      if (!it.size) return 0;
      if (range && part.checked && o.duration > 0) return Math.round(it.size * (range.end - range.start) / o.duration);
      return it.size;
    };
    function drawSize() {
      const s = sizeNow(), l = limit(), approx = range && part.checked;
      size.textContent = '';
      if (!s || !l) { size.hidden = !s; if (s) size.textContent = t('サイズ {0}', (approx ? t('約') : '') + mb(s)); return; }
      size.hidden = false;
      size.append(mk('span', null, t('サイズ {0}・上限 {1}', (approx ? t('約') : '') + mb(s), mb(l))));
      const big = s > l || (tooBig && tooBig.dest === destSel.value);
      size.classList.toggle('warn', !!big);
      if (big) size.append(mk('em', null, it.kind === 'clip'
        ? t('このままでは大きすぎます。「圧縮して送る」で上限に合わせて小さくします')
        : t('このままでは大きすぎます。「圧縮して送る」で JPEG にして小さくします')));
      shrink.classList.toggle(o.primary || 'primary', !!big);
      go.classList.toggle(o.primary || 'primary', !big);
    }
    function drawMeta() {
      const m = [];
      if (it.size) m.push(mb(it.size));
      if (it.kind === 'clip' && o.duration > 0) m.push(clock(o.duration));
      wt.querySelector('.ce-meta').textContent = m.join(' · ');
    }
    drawMeta();
    drawSize();
    destSel.onchange = () => { drawSize(); };
    part.onchange = drawSize;
    const can = () => !!dest() && !job;
    const sync = () => {
      go.disabled = shrink.disabled = !can();
      shrink.hidden = !dests.length;
      cancel.textContent = job ? t('中止') : t('キャンセル');
      form.classList.toggle('busy', !!job);
    };
    sync();

    function close() {
      if (job) return;   // stop it first (the button says 中止)
      closed = true;
      document.removeEventListener('keydown', onKey, true);
      modal.remove();
    }
    function onKey(e) {
      // the page's own keys (arrows = next picture, Esc = close the viewer...) wait while the dialog is open;
      // typing in it still works (that is the default action, not the page's handler)
      e.stopPropagation();
      if (e.key === 'Escape') { e.preventDefault(); if (job) o.api.clip.cancel(job); else close(); }
    }
    document.addEventListener('keydown', onKey, true);
    x.onclick = () => { if (job) o.api.clip.cancel(job); else close(); };
    cancel.onclick = () => { if (job) o.api.clip.cancel(job); else close(); };
    modal.onclick = e => { if (e.target === modal && !job) close(); };

    function progress(p) {
      prog.hidden = false;
      fill.style.width = Math.max(0, Math.min(100, p.percent | 0)) + '%';
      let s = t(STAGE[p.stage] || '準備中');
      if (p.stage === 'compress' && p.attempt) s = p.attempt > 1 ? t('もう一度圧縮中（もっと小さく）') : s;
      if (p.stage === 'compress' && p.attempt) prog.dataset.attempt = p.attempt;
      if (p.stage === 'wait') s += ` (${Math.ceil((p.waitMs || 0) / 1000)} ${t('秒')})`;
      else s += ` ${p.percent | 0}%`;
      ptext.textContent = s;
    }

    async function send(compress) {
      const d = dest();
      if (!d || job) return;
      job = newJob();
      const id = job;
      jobs.set(id, progress);
      result.hidden = true;
      result.className = 'ce-result';
      sync();
      progress({ stage: compress ? 'probe' : range && part.checked ? 'trim' : 'upload', percent: 0 });
      o.api.clip.setChoices({ sendLastDest: d.id, sendCopyLink: link.checked }).catch(() => {});
      const useRange = range && part.checked;
      try {
        const r = await o.api.clip.send(id, {
          dest: d.id, kind: it.kind, file: it.file, message: msg.value,
          start: useRange ? range.start : 0, end: useRange ? range.end : 0, mode: o.mode || 'copy',
          compress, copyLink: link.checked,
        });
        if (!r) return;
        if (r.status === 'tooBig') {
          tooBig = { dest: d.id };
          result.hidden = false;
          result.className = 'ce-result warn';
          result.textContent = r.server
            ? t('Discord に「大きすぎる」と断られました（{0}）。「圧縮して送る」で小さくして送れます', mb(r.size))
            : t('{0} は上限 {1} より大きいので送れません。「圧縮して送る」で小さくして送れます', mb(r.size), mb(r.limit));
          drawSize();
          shrink.classList.add(o.primary || 'primary');
          go.classList.remove(o.primary || 'primary');
          return;
        }
        // sent
        form.hidden = true;
        btns.hidden = true;
        note.hidden = true;
        result.hidden = false;
        result.className = 'ce-result ok';
        result.append(mk('b', null, t('「{0}」に送りました', d.name)));
        if (r.before && r.size) result.append(mk('small', null, t('圧縮: {0} → {1}', mb(r.before), mb(r.size))));
        if (r.link) result.append(mk('small', null, t('メッセージのリンクをコピーしました')));
        else if (link.checked) result.append(mk('small', null, t('リンクはコピーできませんでした（サーバーが分かりませんでした）')));
        const ok = mk('button', 'btn ' + (o.primary || 'primary'), t('閉じる'));
        ok.onclick = close;
        result.append(ok);
        o.toast(t('Discord に送りました'));
      } catch (e) {
        const raw = rawErr(e);
        if (raw === 'キャンセルしました') return;
        result.hidden = false;
        result.className = 'ce-result bad';
        result.textContent = o.errText(e);
      } finally {
        jobs.delete(id);
        if (job === id) job = null;
        prog.hidden = true;
        if (!closed) sync();
      }
    }
    go.onclick = () => send(false);
    shrink.onclick = () => send(true);
    (dests.length ? msg : cancel).focus();
  }

  return { trimBar, sendDialog, clock, mb, errText };
})();
