'use strict';
// Draws the HUD's widgets: in their own windows (hud.js) and in the open overlay, where they can be moved
// (overlay.js). Rows are kept and only changed where something changed, so pictures never flicker.
const HudView = (() => {
  const svg = inner => `<svg viewBox="0 0 24 24">${inner}</svg>`;
  const SLASH = '<path class="cut" d="M4 4l16 16"/><path d="M4 4l16 16"/>';
  const ICON = {
    mute: svg('<rect class="fill" x="8.6" y="2.5" width="6.8" height="11.5" rx="3.4"/><path d="M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3.2M8.8 21.2h6.4"/>' + SLASH),
    deaf: svg('<path d="M4 15v-2.5a8 8 0 0 1 16 0V15"/><rect class="fill" x="3" y="13.5" width="5" height="7.5" rx="2"/><rect class="fill" x="16" y="13.5" width="5" height="7.5" rx="2"/>' + SLASH),
    camera: svg('<rect class="fill" x="2" y="6" width="13.5" height="12" rx="3"/><path class="fill" d="M17.5 10.8 22 7.6v8.8l-4.5-3.2z"/>'),
    start: svg('<circle class="fill" cx="12" cy="12" r="6"/>'),
    saving: svg('<path d="M12 4v10M7.5 10 12 14.5 16.5 10M5 19.5h14"/>'),
    saved: svg('<path d="m5 12.5 4.5 4.5L19 7.5"/>'),
    error: svg('<path d="M12 5.5v8M12 18v.1"/>'),
    info: svg('<path d="M12 11v7M12 6.5v.1"/>'),
  };
  const AVATAR = [24, 32, 40];   // the game's small / medium / large (hud.js fit counts with them too)

  function el(cls, parent, tag = 'div') {
    const d = document.createElement(tag);
    if (cls) d.className = cls;
    if (parent) parent.appendChild(d);
    return d;
  }
  function icon(name, parent, cls) {
    const i = el('ic ' + (cls || ''), parent, 'i');
    i.innerHTML = ICON[name];
    return i;
  }
  const setText = (e, s) => { if (e.textContent !== s) e.textContent = s; };

  // ---------------------------------------------------------------- people (Discord VC, FzClient VC)

  function person() {
    const r = el('row');
    const a = el('ava', r);
    el('ini', a, 'span');
    const p = el('pill', r);
    el('nm', p, 'span');
    icon('mute', p, 'mute');
    icon('deaf', p, 'deaf');
    icon('camera', p, 'cam');
    el('live', p, 'b').textContent = 'LIVE';
    return r;
  }

  function drawPerson(r, m, size) {
    const a = r.firstChild, p = r.lastChild;
    a.style.width = a.style.height = size + 'px';
    r.classList.toggle('talk', m.talking);
    setText(a.firstChild, m.initial);
    if (r.dataset.src !== m.avatar) {
      r.dataset.src = m.avatar;
      a.querySelectorAll('img').forEach(i => i.remove());
      if (m.avatar) {
        const i = el('', a, 'img');
        i.alt = '';
        i.referrerPolicy = 'no-referrer';
        i.onerror = () => i.remove();   // the letter under it stays
        i.src = m.avatar;
      }
    }
    setText(p.querySelector('.nm'), m.name);
    p.querySelector('.nm').hidden = !m.name;
    p.querySelector('.mute').hidden = m.icon !== 'mute';
    p.querySelector('.deaf').hidden = m.icon !== 'deaf';
    p.querySelector('.cam').hidden = !m.camera;
    p.querySelector('.live').hidden = !m.live;
    p.hidden = !m.name && !m.icon && !m.camera && !m.live;
  }

  /** from: id -> where a row was (px under the list's top): it starts there and slides to where it is now (CSS transition). */
  function glide(list, from) {
    const go = [], top0 = list.getBoundingClientRect().top;
    for (const r of list.children) {
      const top = from.get(r.dataset.id);
      if (top == null) continue;
      r.style.transition = 'none';
      r.style.transform = '';
      const b = r.getBoundingClientRect(), k = b.height > 0 ? r.offsetHeight / b.height : 1;   // (the widget's size: zoom)
      const dy = Math.round((top - (b.top - top0)) * k);
      if (dy) { r.style.transform = 'translateY(' + dy + 'px)'; go.push(r); }
    }
    if (!go.length) return;
    void list.offsetHeight;   // (the start is laid out before the transition begins)
    for (const r of go) { r.style.transition = 'transform .2s ease-out'; r.style.transform = ''; }
  }

  function drawPeople(w, v) {
    if (!w.firstChild) { el('list', w); el('pill more', w); el('pill title', w); }
    const list = w.children[0], more = w.children[1], title = w.children[2];
    const have = new Map([...list.children].map(r => [r.dataset.id, r]));
    // who talks went up (hud.js talkFirst): the rows that stay glide to their new place. Only measured when the order
    // of the people who were already there changed; nothing runs otherwise
    const was = [...list.children].map(r => r.dataset.id), ids = new Set(v.rows.map(m => m.id));
    const kept = was.filter(id => ids.has(id)), next = v.rows.map(m => m.id).filter(id => have.has(id));
    const moved = kept.some((id, i) => id !== next[i]);
    const top0 = moved ? list.getBoundingClientRect().top : 0;   // (from the list's top: the widget itself may move too)
    const from = moved ? new Map(kept.map(id => [id, have.get(id).getBoundingClientRect().top - top0])) : null;
    v.rows.forEach((m, i) => {
      let r = have.get(m.id);
      have.delete(m.id);
      if (!r) { r = person(); r.dataset.id = m.id; }
      if (list.children[i] !== r) list.insertBefore(r, list.children[i] || null);
      drawPerson(r, m, AVATAR[v.size] || 32);
    });
    for (const r of have.values()) r.remove();
    if (from) glide(list, from);
    more.hidden = !v.more;
    setText(more, '+' + v.more);
    title.hidden = !v.head;
    const on = v.talkOn == null ? '' : ' · ' + t(v.talkOn ? 'マイク ON' : 'マイク OFF');   // "toggle": whether my microphone is switched on
    setText(title, (v.title || t('ボイスチャンネル')) + on);
    w.style.setProperty('--pill', v.pill);
  }

  // ---------------------------------------------------------------- notices

  function notice(n) {
    const c = el('toast');
    c.dataset.id = n.id;
    const i = el('ti', c);
    i.appendChild(el('', null, 'i'));
    const tx = el('tx', c);
    el('', tx, 'b');
    el('', tx, 'span');
    return c;
  }

  function drawNotice(c, n) {
    if (c.dataset.kind !== n.kind) {
      c.dataset.kind = n.kind;
      c.querySelector('.ti').innerHTML = ICON[n.kind] || ICON.info;
    }
    setText(c.querySelector('b'), t(n.text));
    const sub = c.querySelector('.tx span');
    setText(sub, n.arg || '');
    sub.hidden = !n.arg;
    if (n.file && c.dataset.file !== n.file) {
      c.dataset.file = n.file;
      const i = el('pic', c, 'img');
      i.alt = '';
      i.onerror = () => i.remove();   // no picture could be made: just the text
      i.src = n.file;
    }
  }

  function drawNotices(w, list, done) {
    const have = new Map([...w.children].map(c => [c.dataset.id, c]));
    for (const n of list) {
      let c = have.get(String(n.id));
      if (c && c.classList.contains('out')) c = null;
      else have.delete(String(n.id));
      if (!c) { c = notice(n); w.appendChild(c); }
      drawNotice(c, n);
    }
    for (const c of have.values()) {
      if (c.classList.contains('out')) continue;
      c.classList.add('out');
      setTimeout(() => { c.remove(); if (done) done(); }, 170);   // (a timer: animation events do not come in a hidden window)
    }
  }

  // ---------------------------------------------------------------- one widget

  /** done(): called when the widget got smaller by itself (a notice has left). */
  function make(id, done) {
    const box = el('box empty');
    box.dataset.w = id;
    el('hw hw-' + id, box);
    box.done = () => { if (id === 'toast') box.classList.toggle('empty', !box.firstChild.children.length); if (done) done(); };
    return box;
  }

  /** view: hud.js dvcView / vcView / recView or the list of notices, null = nothing. place: edge, size, opacity. */
  function draw(box, view, place) {
    const id = box.dataset.w, w = box.firstChild;
    for (const c of ['l', 'c', 'r', 't', 'm', 'b']) box.classList.toggle(c, c === place.ax || c === place.ay);
    w.style.zoom = place.s / 100;
    w.style.opacity = place.o / 100 * ((view && view.opacity) || 1);
    if (id === 'toast') drawNotices(w, view || [], box.done);
    else if (view && id === 'rec') w.className = 'hw hw-rec' + (view.recording ? ' on' : '') + (view.dim ? ' dim' : '');
    else if (view) drawPeople(w, view);
    box.classList.toggle('empty', id === 'toast' ? !w.children.length : !view);
  }

  return { make, draw, icon, ICON };
})();
