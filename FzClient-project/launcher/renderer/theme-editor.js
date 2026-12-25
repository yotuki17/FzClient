'use strict';
/* global FzTheme, fz, $, t, toast, el, errText, customThemes, customId, themeBase, themesLoaded, foreignThemes, themeImages, applyTheme, showCustom, activeCustom, keepThemeLocally, renderCustomButtons */
/*
 * The theme editor (a drawer on the right, #themeEditor) and moving the home screen's parts (layout editing).
 * Everything changes the page right away (a draft); 保存 keeps it, キャンセル brings back what was saved.
 * The values themselves are checked by theme-custom.js (sanitizeTheme) every time they are shown.
 */
(function themeEditor() {
  const BUILTIN_NAMES = { dark: 'ダーク', white: 'ホワイト', casual: 'カジュアル', neon: 'ネオン', sakura: 'サクラ', ocean: 'オーシャン', midnight: 'ミッドナイト' };
  const BLOCK_NAMES = { brand: 'ロゴ', launch: 'プレイ', themes: 'テーマ', bignum: '大きな数字', skin: 'スキンの3D表示', plate: 'アカウント', news: 'ニュース' };
  const IMAGE = /^[0-9a-f]{40}$/;
  const ed = $('themeEditor');
  const clone = o => JSON.parse(JSON.stringify(o));

  let open = false;
  let list = [];          // the draft list of own themes
  let selId = '';         // the own theme being edited ('' = a built-in one is chosen: selBase)
  let selBase = 'dark';
  let saved = null;       // { base, id } when the drawer was opened
  let dirty = false;

  const draft = () => list.find(x => x.id === selId) || null;
  const groupDefaults = (g, base) => (g === 'colors' ? FzTheme.baseColors(base) : g === 'bg' ? FzTheme.baseBg(base) : FzTheme.baseShape());

  // ------------------------------------------------------------------ preview (once per frame)
  let queued = false;
  function preview() {
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => {
      queued = false;
      const d = draft();
      if (d) showCustom(FzTheme.sanitizeTheme(d));
      else { showCustom(null); applyTheme(selBase); }
    });
  }
  const changed = () => { dirty = true; preview(); };

  /** A button that has to be pressed twice (like the rest of the launcher): true on the second press within 3 s. */
  function armed(b, label, sureText) {
    if (b.classList.contains('sure')) { disarm(b, label); return true; }
    b.classList.add('sure', 'danger');
    b.textContent = t(sureText);
    clearTimeout(b._fzT);
    b._fzT = setTimeout(() => disarm(b, label), 3000);
    return false;
  }
  function disarm(b, label) { clearTimeout(b._fzT); b.classList.remove('sure', 'danger'); b.textContent = t(label); }

  // ------------------------------------------------------------------ the drawer's fields
  function fillSelect() {
    const sel = $('teSel');
    sel.textContent = '';
    const g1 = document.createElement('optgroup');
    g1.label = t('標準');
    for (const b of FzTheme.BASES) { const o = new Option(t(BUILTIN_NAMES[b]), 'b:' + b); g1.appendChild(o); }
    sel.appendChild(g1);
    if (list.length) {
      const g2 = document.createElement('optgroup');
      g2.label = t('カスタム');
      for (const x of list) g2.appendChild(new Option(x.name, 'c:' + x.id));   // Option(): the name is text, never HTML
      sel.appendChild(g2);
    }
    sel.value = selId ? 'c:' + selId : 'b:' + selBase;
  }
  function outText(input) {
    const k = input.dataset.k, v = input.value;
    if (k === 'bg.blur') return v + 'px';
    return v + '%';
  }
  function fill() {
    const d = draft();
    disarm($('teDel'), '削除');
    ed.classList.toggle('locked', !d);
    $('teHint').hidden = !!d;
    $('teName').value = d ? d.name : '';
    $('teName').disabled = !d;
    $('teDel').disabled = !d;
    $('teDup').disabled = !d;
    const base = d ? d.base : selBase;
    for (const input of ed.querySelectorAll('[data-k]')) {
      const [g, key] = input.dataset.k.split('.');
      const src = (d && d[g]) || groupDefaults(g, base);
      const v = src[key];
      if (input.type === 'checkbox') input.checked = !!v;
      else input.value = String(v);
      if (input.type === 'range') FzDecor.slider(input);
      const out = input.parentElement.querySelector('output');
      if (out) out.textContent = outText(input);
    }
    const img = d && d.bg && IMAGE.test(d.bg.image || '') ? d.bg.image : null;
    if (img) $('teThumb').src = 'fzshot://bg/' + img + '.jpg'; else $('teThumb').removeAttribute('src');
    $('teUnpick').disabled = !img;
    $('teLayoutState').textContent = t(d && d.layout ? 'カスタム配置' : '標準の配置');
    $('teLayoutReset').disabled = !(d && d.layout);
    $('teCode').hidden = true;
    $('teCode').value = '';
    $('teErr').textContent = '';
  }
  function fillAll() { fillSelect(); fill(); }

  for (const input of ed.querySelectorAll('[data-k]')) {
    input.addEventListener(input.type === 'checkbox' || input.tagName === 'SELECT' ? 'change' : 'input', () => {
      const d = draft();
      if (!d) return;
      const [g, key] = input.dataset.k.split('.');
      if (!d[g]) d[g] = groupDefaults(g, d.base);
      let v;
      if (input.type === 'checkbox') v = input.checked;
      else if (input.type === 'range' || key === 'size') v = Number(input.value);
      else v = input.value;
      d[g][key] = v;
      const out = input.parentElement.querySelector('output');
      if (out) out.textContent = outText(input);
      changed();
    });
  }
  $('teThumb').onerror = () => $('teThumb').removeAttribute('src');   // a picture that is gone: the panorama behind it shows
  // each font shown in itself
  for (const o of $('teFont').options) if (FzTheme.FONTS[o.value]) o.style.fontFamily = FzTheme.FONTS[o.value];

  $('teSel').onchange = () => {
    const v = $('teSel').value;
    if (v.startsWith('c:')) { selId = v.slice(2); selBase = (draft() || {}).base || selBase; } else { selId = ''; selBase = v.slice(2); }
    dirty = true;
    fill();
    preview();
  };
  $('teName').oninput = () => {
    const d = draft();
    if (!d) return;
    d.name = FzTheme.cleanName($('teName').value) || t('カスタム');
    const o = [...$('teSel').options].find(x => x.value === 'c:' + d.id);
    if (o) o.textContent = d.name;
    dirty = true;
  };
  function addTheme(th) {
    if (list.length >= FzTheme.MAX_THEMES) { toast(t('テーマは {0} 個までです', FzTheme.MAX_THEMES), true); return false; }
    list.push(th);
    selId = th.id;
    selBase = th.base;
    dirty = true;
    fillAll();
    preview();
    return true;
  }
  const nextName = () => {
    const used = new Set(list.map(x => x.name));
    for (let i = 1; ; i++) { const n = t('カスタム') + ' ' + i; if (!used.has(n)) return n; }
  };
  // 新規: a new own theme that looks like the chosen one's built-in base (複製 copies all the changes too)
  $('teNew').onclick = () => {
    const d = draft();
    const base = d ? d.base : selBase;
    addTheme(FzTheme.sanitizeTheme({ v: 1, id: FzTheme.newId(), name: nextName(), base, colors: null, bg: null, shape: null, layout: null }));
  };
  // 複製: an exact copy of the own theme
  $('teDup').onclick = () => {
    const d = draft();
    if (!d) return;
    const c = clone(d);
    c.id = FzTheme.newId();
    c.name = FzTheme.cleanName(d.name + ' 2');
    addTheme(FzTheme.sanitizeTheme(c));
  };
  $('teDel').onclick = () => {
    const d = draft();
    if (!d || !armed($('teDel'), '削除', 'もう一度押すと削除')) return;
    list = list.filter(x => x !== d);
    selId = '';
    selBase = d.base;
    dirty = true;
    fillAll();
    preview();
  };

  // background picture: chosen and copied by the launcher (main.js theme:pickImage)
  $('tePick').onclick = async () => {
    const d = draft();
    if (!d) return;
    let r = null;
    try { r = await fz.theme.pickImage(); } catch (e) { toast(errText(e), true); return; }
    if (!r) return;
    if (r.error) { toast(t(r.error === 'too-big' ? '画像が大きすぎます（20MBまで）' : r.error === 'too-many-px' ? '画像の解像度が高すぎます' : '画像を読み込めませんでした'), true); return; }
    if (!IMAGE.test(r.id || '')) return;
    if (!d.bg) d.bg = FzTheme.baseBg(d.base);
    d.bg.image = r.id;
    fill();
    changed();
  };
  $('teUnpick').onclick = () => {
    const d = draft();
    if (!d || !d.bg) return;
    d.bg.image = null;
    fill();
    changed();
  };

  // share codes
  $('teExport').onclick = async () => {
    const d = draft();
    if (!d) return;
    const code = FzTheme.encodeShare(d);
    if (!code) return;
    $('teCode').value = code;
    $('teCode').hidden = false;
    $('teCode').select();
    try { if (await fz.theme.copyCode(code)) toast(t('コピーしました')); } catch { /* the text is there to copy by hand */ }
  };
  $('teImport').onclick = () => {
    const r = FzTheme.decodeShare($('teImportCode').value, { defaultName: t('読み込んだテーマ') });
    if (r.error) { $('teErr').textContent = t(r.error === 'new-version' ? 'このランチャーより新しいテーマです' : 'コードが正しくありません'); return; }
    if (addTheme(r.theme)) $('teImportCode').value = '';
  };
  $('teImportCode').oninput = () => { $('teErr').textContent = ''; };

  // ------------------------------------------------------------------ open / save / cancel
  function goHome() { const b = document.querySelector('.nav[data-page="home"]'); if (b && !b.classList.contains('on')) b.click(); }
  function openEditor() {
    if (open || !themesLoaded) return;   // the saved list is not read yet: saving now would lose the other themes
    open = true;
    list = clone(customThemes);
    selId = customId;
    selBase = themeBase;
    saved = { base: themeBase, id: customId };
    dirty = false;
    goHome();
    fillAll();
    $('teBody').scrollTop = 0;
    document.body.classList.add('te-open');
    ed.classList.add('on');
  }
  function closeEditor() {
    if (hb) hbEnd(false);
    open = false;
    disarm($('teCancel'), 'キャンセル');
    ed.classList.remove('on');
    document.body.classList.remove('te-open');
    requestAnimationFrame(() => FzTheme.clampSoon());
  }
  function cancelEditor() {
    if (dirty && !armed($('teCancel'), 'キャンセル', 'もう一度押すと破棄')) {
      $('teCancel').focus();
      toast(t('変更を破棄しますか？'));
      return;
    }
    if (hb) hbEnd(false);
    const c = activeCustom();
    if (c) showCustom(c); else { showCustom(null); applyTheme(saved ? saved.base : themeBase); }
    closeEditor();
    // pictures picked meanwhile are not used by any saved theme
    fz.theme.gcImages(themeImages()).catch(() => { /* next start */ });
  }
  async function saveEditor() {
    if (hb) hbEnd(true);
    customThemes = FzTheme.sanitizeList(list);
    customId = customThemes.some(x => x.id === selId) ? selId : '';
    const c = activeCustom();
    if (c) showCustom(c); else { showCustom(null); applyTheme(selBase); }
    renderCustomButtons();
    keepThemeLocally();
    try {
      // themes from a newer launcher stay in the list (they are not shown here)
      await fz.settings.set({ customThemes: customThemes.concat(foreignThemes), launcherCustomId: customId, launcherTheme: themeBase });
      fz.theme.gcImages(themeImages()).catch(() => { /* next start */ });
      toast(t('保存しました'));
    } catch (e) { toast(errText(e), true); }
    dirty = false;
    closeEditor();
  }
  $('thEdit').onclick = openEditor;
  $('setTheme').onclick = openEditor;
  $('teClose').onclick = cancelEditor;
  $('teCancel').onclick = cancelEditor;
  $('teSave').onclick = saveEditor;

  // ------------------------------------------------------------------ moving the home screen's parts
  let hb = null;   // { before, guides } while editing
  const page = () => FzTheme.page();
  const EYE = '<svg viewBox="0 0 16 16"><path d="M1.5 8s2.4-4.5 6.5-4.5S14.5 8 14.5 8s-2.4 4.5-6.5 4.5S1.5 8 1.5 8z"/><circle cx="8" cy="8" r="2"/></svg>';
  const EYE_OFF = '<svg viewBox="0 0 16 16"><path d="M2 2l12 12M6.4 4A7 7 0 0 1 8 3.5C12.1 3.5 14.5 8 14.5 8a12 12 0 0 1-1.7 2.3M10 11.9a6.5 6.5 0 0 1-2 .6C3.9 12.5 1.5 8 1.5 8a12 12 0 0 1 2.4-3"/></svg>';

  function hbStart() {
    const d = draft();
    if (!d) return;
    goHome();
    hb = { before: d.layout ? clone(d.layout) : null, dirty };
    document.body.classList.add('hb-editing');   // the page gets its full width first (the drawer goes away)
    if (!d.layout) d.layout = FzTheme.captureLayout();   // start from where everything is now: nothing jumps
    FzTheme.setLayout(d.layout);
    const p = page();
    hb.guides = ['v', 'h'].map(k => { const g = el('div', 'hb-guide ' + k); p.appendChild(g); return g; });
    for (const k of FzTheme.BLOCKS) addGrip(k);
    $('hbBar').hidden = false;
    $('hbMenu').hidden = true;
    hbMenu();
    FzTheme.clampSoon();
    toast(t('ドラッグで移動、角で大きさ変更（Altでスナップ解除）'));
  }
  function hbEnd(keep) {
    if (!hb) return;
    const d = draft();
    if (!keep && d) d.layout = hb.before;
    // moving parts and then cancelling is no change to the theme
    dirty = hb.dirty || !!(keep && d && JSON.stringify(d.layout) !== JSON.stringify(hb.before));
    document.querySelectorAll('.hb-grip').forEach(g => g.remove());
    hb.guides.forEach(g => g.remove());
    hb = null;
    document.body.classList.remove('hb-editing', 'hb-grid');
    $('hbGrid').classList.remove('on');
    $('hbBar').hidden = true;
    FzTheme.setLayout(d && d.layout);
    if (open) fill();
  }
  function setLayoutNow() { const d = draft(); FzTheme.setLayout(d.layout); d.layout = FzTheme.getLayout(); }

  function addGrip(k) {
    const e = FzTheme.blockEl(k);
    if (!e) return;
    const grip = el('div', 'hb-grip');
    const lab = el('span', 'hb-lab');
    lab.appendChild(document.createTextNode(t(BLOCK_NAMES[k])));
    if (k !== 'launch') {   // the play button can never be hidden
      const eye = el('button', 'hb-eye', EYE);
      eye.title = t('隠す');
      eye.onclick = ev => { ev.stopPropagation(); ev.preventDefault(); toggleHidden(k); };
      lab.appendChild(eye);
    }
    grip.appendChild(lab);
    const size = el('i', 'hb-size' + (k === 'news' ? ' ew' : ''));
    grip.appendChild(size);
    grip.title = t('ドラッグで移動、角で大きさ変更（Altでスナップ解除）');
    grip.addEventListener('click', ev => { ev.stopPropagation(); ev.preventDefault(); });   // the account plate is a button
    grip.addEventListener('pointerdown', ev => startDrag(ev, k, e, grip, !!ev.target.closest('.hb-size')));
    e.appendChild(grip);
    eyeIcon(k);
  }
  function eyeIcon(k) {
    const e = FzTheme.blockEl(k), d = draft();
    const eye = e && e.querySelector('.hb-eye');
    if (!eye || !d || !d.layout) return;
    const h = d.layout[k].h;
    eye.innerHTML = h ? EYE_OFF : EYE;
    eye.title = t(h ? '表示' : '隠す');
  }
  function toggleHidden(k) {
    const d = draft();
    if (!d || !d.layout || k === 'launch') return;
    d.layout[k].h = !d.layout[k].h;
    setLayoutNow();
    eyeIcon(k);
    hbMenu();
    dirty = true;
  }
  function hbMenu() {
    const d = draft();
    const hidden = d && d.layout ? FzTheme.BLOCKS.filter(k => d.layout[k].h) : [];
    $('hbHiddenBtn').textContent = t('非表示のパーツ') + (hidden.length ? ' (' + hidden.length + ')' : '');
    const m = $('hbMenu');
    m.textContent = '';
    if (!hidden.length) { m.appendChild(el('div', 'empty', '—')); return; }
    for (const k of hidden) {
      const row = el('div');
      row.appendChild(el('span'));
      row.firstChild.textContent = t(BLOCK_NAMES[k]);
      const b = el('button', 'btn');
      b.textContent = t('表示');
      b.onclick = () => toggleHidden(k);
      row.appendChild(b);
      m.appendChild(row);
    }
  }

  function guide(kind, px) {
    const g = hb && hb.guides[kind === 'v' ? 0 : 1];
    if (!g) return;
    if (px == null) { g.classList.remove('on'); return; }
    g.classList.add('on');
    if (kind === 'v') g.style.left = px + '%'; else g.style.top = px + '%';
  }
  function startDrag(ev, k, e, grip, sizing) {
    if (ev.button !== 0 || ev.target.closest('.hb-eye') || !hb) return;
    const d = draft();
    if (!d || !d.layout) return;
    ev.preventDefault();
    ev.stopPropagation();
    try { grip.setPointerCapture(ev.pointerId); } catch { /* a synthetic event */ }
    grip.classList.add('drag');
    const P = page().getBoundingClientRect();
    const R0 = e.getBoundingClientRect();
    const b0 = Object.assign({}, d.layout[k]);
    const sx = ev.clientX, sy = ev.clientY;
    if (sizing) {   // grows from its top left corner while resizing
      Object.assign(d.layout[k], { a: 'tl', x: (R0.left - P.left) / P.width * 100, y: (R0.top - P.top) / P.height * 100 });
      setLayoutNow();
    }
    const move = m => {
      const dx = m.clientX - sx, dy = m.clientY - sy;
      const b = d.layout[k];
      if (sizing) {
        if (k === 'news') b.w = Math.round(Math.min(100, Math.max(30, b0.w * (R0.width + dx) / R0.width)));
        else {
          const f = ((R0.width + dx) / R0.width + (R0.height + dy) / R0.height) / 2;
          b.s = Math.round(Math.min(150, Math.max(60, b0.s * f)));
        }
        setLayoutNow();
        return;
      }
      const w = R0.width, h = R0.height;
      let left = Math.min(P.right - w, Math.max(P.left, R0.left + dx));
      let top = Math.min(P.bottom - h, Math.max(P.top, R0.top + dy));
      let gv = null, gh = null, snapX = false, snapY = false;
      if (!m.altKey) {
        const mx = P.width * 0.02, my = P.height * 0.02, tx = P.width * 0.015, ty = P.height * 0.015;
        const cx = P.left + P.width / 2, cy = P.top + P.height / 2;
        if (Math.abs(left - (P.left + mx)) < tx) { left = P.left + mx; gv = 2; snapX = true; }
        else if (Math.abs(left + w - (P.right - mx)) < tx) { left = P.right - mx - w; gv = 98; snapX = true; }
        else if (Math.abs(left + w / 2 - cx) < tx) { left = cx - w / 2; gv = 50; snapX = true; }
        if (Math.abs(top - (P.top + my)) < ty) { top = P.top + my; gh = 2; snapY = true; }
        else if (Math.abs(top + h - (P.bottom - my)) < ty) { top = P.bottom - my - h; gh = 98; snapY = true; }
        else if (Math.abs(top + h / 2 - cy) < ty) { top = cy - h / 2; gh = 50; snapY = true; }
      }
      const place = FzTheme.placeOf({ left, top, right: left + w, bottom: top + h, width: w, height: h }, P);
      if (!m.altKey) {   // a 1% grid, except where it was snapped to an edge or the middle
        if (!snapX) place.x = Math.round(place.x);
        if (!snapY) place.y = Math.round(place.y);
      }
      Object.assign(b, place);
      guide('v', gv);
      guide('h', gh);
      setLayoutNow();
    };
    const up = () => {
      grip.removeEventListener('pointermove', move);
      grip.removeEventListener('pointerup', up);
      grip.removeEventListener('pointercancel', up);
      grip.classList.remove('drag');
      guide('v', null);
      guide('h', null);
      // the corner it sticks to is the one nearest the page's corner (so it stays near that edge in any window size)
      const r = e.getBoundingClientRect(), P2 = page().getBoundingClientRect();
      if (r.width && r.height) {
        const s = d.layout[k].s;
        // the place of its unscaled box: measured with the corrections (--dx/--dy/--fit) it has now
        Object.assign(d.layout[k], FzTheme.placeOf(r, P2), { s });
      }
      setLayoutNow();
      dirty = true;
    };
    grip.addEventListener('pointermove', move);
    grip.addEventListener('pointerup', up);
    grip.addEventListener('pointercancel', up);
  }

  $('teLayoutEdit').onclick = hbStart;
  $('teLayoutReset').onclick = () => { const d = draft(); if (!d) return; d.layout = null; fill(); changed(); };
  $('hbDone').onclick = () => hbEnd(true);
  $('hbCancel').onclick = () => hbEnd(false);
  $('hbReset').onclick = () => {
    const d = draft();
    if (!hb || !d) return;
    const d0 = hb.dirty, had = hb.before !== null;
    hbEnd(true);
    d.layout = null;
    dirty = d0 || had;
    FzTheme.setLayout(null);
    fill();
  };
  $('hbGrid').onclick = () => { const on = document.body.classList.toggle('hb-grid'); $('hbGrid').classList.toggle('on', on); };
  $('hbHiddenBtn').onclick = ev => { ev.stopPropagation(); $('hbMenu').hidden = !$('hbMenu').hidden; };
  document.addEventListener('click', ev => { if (!$('hbMenu').hidden && !ev.target.closest('.hb-hidden')) $('hbMenu').hidden = true; });
  // another page while moving parts: keep what was done
  document.querySelectorAll('.nav').forEach(b => b.addEventListener('click', () => { if (hb && b.dataset.page !== 'home') hbEnd(true); }));
  document.addEventListener('keydown', e => {
    if (e.key !== 'Escape') return;
    if (hb) { hbEnd(false); e.preventDefault(); return; }
    // Esc in the name, a list or the code box only leaves that field
    if (e.target && e.target.closest && e.target.closest('input, textarea, select')) { e.target.blur(); return; }
    if (open && !document.querySelector('.modal.on')) cancelEditor();
  });

})();
