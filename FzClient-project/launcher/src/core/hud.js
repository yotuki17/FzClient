'use strict';
// The launcher's HUD over the game: what it shows, where, and who draws it (the launcher or the game). Only pure
// functions, no Electron: used by main.js / hudlayer.js, loaded as a plain script by the overlay's page (so both
// put a widget at exactly the same place), and tested with plain node.
(function (root) {
  /** The parts of the HUD. "rec" keeps its old setting (recBadge). */
  const WIDGETS = ['dvc', 'vc', 'toast', 'rec'];
  const SETTING = { dvc: 'hudDvc', vc: 'hudVc', toast: 'hudToast', rec: 'recBadge' };
  /** The overlay's own panels (voice: shown by itself while in a room, until it is switched by hand). */
  const PANELS = ['perf', 'rec', 'quick', 'voice', 'gallery'];
  const MARGIN = 6;          // the gap to the screen's edge that a dragged part snaps to
  const SNAP = 9;            // how near (px) it must be for that
  const TOAST_MS = 4000;
  const MAX_TOASTS = 4;

  const num = (v, lo, hi, def) => {
    const n = typeof v === 'number' ? v : NaN;
    return Number.isFinite(n) ? Math.max(lo, Math.min(hi, n)) : def;
  };
  const obj = v => (v && typeof v === 'object' && !Array.isArray(v) ? v : {});

  // ---------------------------------------------------------------- positions
  // A place is kept as the distance to the nearest edge or centre line of the game's monitor, for each direction:
  //   ax: l | c | r, x: the distance (c: of the part's middle from the screen's middle), ay / y alike (t | m | b),
  //   sw, sh: the screen it was set on. All in DIP (Windows' scaled pixels), so another scaling changes nothing.
  // A bigger screen keeps the distances; on a smaller one they shrink with it, and the part always ends up inside.
  // The edge also says which way a part grows when it gets more lines: away from it.

  const DEFAULTS = {
    dvc: { ax: 'l', ay: 'm', x: 6, y: 130, sw: 1920, sh: 1080, s: 100, o: 100 },
    // (not under Discord VC: both lists grow, and many people in both would overlap; above the recording mark and its name tag)
    vc: { ax: 'r', ay: 'b', x: 6, y: 56, sw: 1920, sh: 1080, s: 100, o: 100 },
    toast: { ax: 'r', ay: 't', x: 6, y: 6, sw: 1920, sh: 1080, s: 100, o: 100 },
    rec: { ax: 'r', ay: 'b', x: 6, y: 6, sw: 1920, sh: 1080, s: 100, o: 100 },
  };

  function cleanPlace(v) {
    v = obj(v);
    if (!['l', 'c', 'r'].includes(v.ax) || !['t', 'm', 'b'].includes(v.ay)) return null;
    if (![v.x, v.y].every(n => typeof n === 'number' && Number.isFinite(n))) return null;
    const r = n => Math.round(n * 10) / 10;
    return {
      ax: v.ax, ay: v.ay, x: r(num(v.x, -20000, 20000, 0)), y: r(num(v.y, -20000, 20000, 0)),
      sw: num(v.sw, 320, 20000, 1920), sh: num(v.sh, 200, 20000, 1080),
    };
  }

  /** One widget's saved place, size (50-200 %) and opacity (10-100 %); anything odd becomes the default. */
  function cleanWidget(id, v) {
    const def = DEFAULTS[id];
    return { ...def, ...(cleanPlace(v) || {}), s: Math.round(num(obj(v).s, 50, 200, def.s)), o: Math.round(num(obj(v).o, 10, 100, def.o)) };
  }

  function cleanLayout(v) {
    const out = {};
    for (const id of WIDGETS) out[id] = cleanWidget(id, obj(v)[id]);
    return out;
  }

  /** The overlay's panels: { shown, lock, place } each; place null = where the overlay puts it itself. */
  function cleanPanels(v) {
    const out = {};
    for (const id of PANELS) {
      const p = obj(obj(v)[id]);
      out[id] = { shown: typeof p.shown === 'boolean' ? p.shown : null, lock: p.lock === true, place: cleanPlace(p.place) };
    }
    return out;
  }

  /** Where a part of w x h goes on a screen of sw x sh: its left / top, whole pixels, never outside the screen. */
  function place(p, w, h, sw, sh) {
    const kx = Math.min(1, sw / (p.sw || sw)), ky = Math.min(1, sh / (p.sh || sh));
    const x = p.ax === 'l' ? p.x * kx : p.ax === 'r' ? sw - w - p.x * kx : (sw - w) / 2 + p.x * kx;
    const y = p.ay === 't' ? p.y * ky : p.ay === 'b' ? sh - h - p.y * ky : (sh - h) / 2 + p.y * ky;
    return { x: Math.round(Math.max(0, Math.min(sw - w, x))), y: Math.round(Math.max(0, Math.min(sh - h, y))) };
  }

  /** The other way round: a part at x / y becomes a place, measured from what it is nearest to. */
  function anchor(x, y, w, h, sw, sh) {
    const pick = (a, size, full, names) => {
      const far = full - a - size, mid = a + size / 2 - full / 2;
      const best = Math.min(Math.abs(a), Math.abs(far), Math.abs(mid));
      if (best === Math.abs(a)) return [names[0], a];
      if (best === Math.abs(far)) return [names[2], far];
      return [names[1], mid];
    };
    const [ax, px] = pick(x, w, sw, ['l', 'c', 'r']), [ay, py] = pick(y, h, sh, ['t', 'm', 'b']);
    return { ax, ay, x: Math.round(px * 10) / 10, y: Math.round(py * 10) / 10, sw, sh };
  }

  /** While dragging: pulled to the edges (with and without the usual gap) and the centre lines when near them. */
  function snap(x, y, w, h, sw, sh, margin = MARGIN) {
    const near = (v, size, full) => {
      let best = null;
      for (const [to, line] of [[margin, 0], [full - size - margin, full], [(full - size) / 2, full / 2], [0, 0], [full - size, full]]) {
        const d = Math.abs(v - to);
        if (d <= SNAP && (!best || d < best.d)) best = { d, to, line };
      }
      return best;
    };
    const keep = (v, size, full) => Math.max(0, Math.min(full - size, v));
    const bx = near(x, w, sw), by = near(y, h, sh);
    return { x: keep(bx ? bx.to : x, w, sw), y: keep(by ? by.to : y, h, sh), gx: bx ? bx.line : null, gy: by ? by.line : null };
  }

  // ---------------------------------------------------------------- what the game sends

  /** A line of text from outside: no control characters or direction marks (they can turn the text around), a length. */
  function text(v, max) {
    return typeof v === 'string' ? v.slice(0, max * 4).replace(/[\u0000-\u001f\u007f-\u009f\u200e\u200f\u2028-\u202e\u2066-\u2069]/g, '').trim().slice(0, max) : '';
  }

  /** A profile picture: only Discord's picture server, no moving ones (each frame would redraw over the game), 64 px. */
  function avatar(v) {
    if (typeof v !== 'string' || v.length > 300) return '';
    let u;
    try { u = new URL(v); } catch { return ''; }
    if (u.protocol !== 'https:' || u.hostname !== 'cdn.discordapp.com' || u.port || u.username || u.password) return '';
    if (!/^\/(avatars|guilds|embed\/avatars)\/[A-Za-z0-9_/]{1,200}\.(png|jpg|jpeg|webp|gif)$/.test(u.pathname) || u.pathname.includes('//')) return '';
    const p = u.pathname.replace(/\.(jpg|jpeg|webp|gif)$/, '.png');
    return 'https://cdn.discordapp.com' + p + (p.startsWith('/embed/') ? '' : '?size=64');
  }

  /** {"t":"dvc"} from the game, checked: null = nothing to show (not in a channel, or not a real message). */
  function cleanDvc(m) {
    m = obj(m);
    if (m.on !== true || !Array.isArray(m.members)) return null;
    const o = obj(m.opts), seen = new Set(), members = [];
    for (const raw of m.members.slice(0, 25)) {
      const p = obj(raw), id = typeof p.id === 'string' && /^[0-9A-Za-z_-]{1,32}$/.test(p.id) ? p.id : '';
      if (!id || seen.has(id)) continue;
      seen.add(id);
      members.push({ id, name: text(p.name, 48) || '?', avatar: avatar(p.avatar), talking: p.talking === true, mute: p.mute === true,
        deaf: p.deaf === true, live: p.live === true, camera: p.camera === true });
    }
    const int = (v, lo, hi, def) => Math.round(num(v, lo, hi, def));
    return {
      channel: text(m.channel, 100), me: typeof m.me === 'string' ? m.me.slice(0, 32) : '', members,
      opts: {
        avatar: int(o.avatar, 0, 2, 2), names: int(o.names, 0, 2, 0), users: int(o.users, 0, 1, 0), max: int(o.max, 0, 25, 8),
        self: o.self !== false, header: o.header !== false, opacity: num(o.opacity, 0.1, 1, 1), pill: num(o.pill, 0, 1, 0.88),
      },
    };
  }

  /** {"t":"state"} from the game. excl = exclusive fullscreen; an older game only says fullscreen: taken as that. */
  function cleanState(m) {
    m = obj(m);
    return { active: m.active === true, fs: m.fs === true, excl: typeof m.excl === 'boolean' ? m.excl : m.fs === true };
  }

  // ---------------------------------------------------------------- who draws what

  /**
   * What the launcher draws now (= what the game leaves out): { dvc, vc, toast }. s: settings, hud: the number the
   * game's hello gave (0 = an older FzClient, which keeps drawing everything itself), excl: exclusive fullscreen,
   * where no window can be seen over the game. supported: false on a Mac (see hudlayer.js).
   */
  function owner({ s, hud, excl, supported = true }) {
    const can = supported && hud >= 1 && !excl;
    return { dvc: can && s.hudDvc !== false, vc: can && s.hudVc !== false, toast: can && s.hudToast !== false };
  }

  /**
   * Whether the HUD's windows may be seen. active: the game has the focus. Without the link nothing is known about the
   * game: shown then (only the recording mark can be there, as it always was). With the overlay open its page draws
   * the widgets itself, so they can be moved.
   */
  function visible({ running, linked, active, excl, hud, overlay }) {
    if (!running || overlay) return false;
    if (!linked) return true;
    // an older FzClient (hud 0) only says "fullscreen", and its F11 is borderless by default, where the recording
    // mark (all it has here) can be seen: only a game that says exclusive fullscreen itself hides it
    return !!active && !(hud >= 1 && excl);
  }

  // ---------------------------------------------------------------- what the widgets show (null = nothing: no window)

  /** Discord VC: the people to list, as set in the game. */
  function dvcView(d) {
    if (!d) return null;
    const o = d.opts;
    const list = d.members.filter(m => (o.self || m.id !== d.me) && (o.users !== 1 || m.talking));
    if (!list.length) return null;
    const n = o.max > 0 ? Math.min(o.max, list.length) : list.length;
    return {
      // head without a channel name: the page writes "Voice channel" in the launcher's language
      size: o.avatar, opacity: o.opacity, pill: o.pill, head: o.header, title: o.header ? d.channel : '', more: list.length - n,
      rows: list.slice(0, n).map(m => ({
        id: m.id, name: o.names === 0 || (o.names === 1 && m.talking) ? m.name : '', initial: [...m.name][0] || '?', avatar: m.avatar,
        talking: m.talking, icon: m.deaf ? 'deaf' : m.mute ? 'mute' : '', camera: m.camera, live: m.live,
      })),
    };
  }

  const AVATAR = [24, 32, 40];   // the game's small / medium / large (as hudview.js draws them)

  /**
   * People that do not fit on a screen sh high (DIP) at size s (%) go into the "+N" pill: a call of 25 with big
   * pictures is higher than a 1080p screen. Rows: the picture or the pill (26), whichever is higher, and their gap.
   */
  function fit(view, s, sh) {
    if (!view || !Array.isArray(view.rows) || !(sh > 0)) return view;
    const k = (s || 100) / 100, row = Math.max(AVATAR[view.size] || 32, 26) + 8;
    const room = sh / k - 10 - 30 - 30 - 8;   // the widget's edge, the title and the "+N" pill (each with its gap), a little air
    const n = Math.max(1, Math.floor((room + 8) / row));
    return view.rows.length <= n ? view : { ...view, rows: view.rows.slice(0, n), more: (view.more || 0) + view.rows.length - n };
  }

  /** FzClient VC: the people of my room. st: main.js vcState(). */
  function vcView(st) {
    if (!st || !st.room || !Array.isArray(st.room.members)) return null;
    const me = st.me ? st.me.uuid : '', talking = st.talking || [], peers = st.peers || {};
    const rows = st.room.members.slice(0, 8).map(m => {
      const mine = m.uuid === me, name = text(String(m.name || ''), 32) || '?';
      const uuid = /^[0-9a-f-]{32,36}$/.test(m.uuid) ? m.uuid : '';
      return { id: String(m.uuid), name, initial: [...name][0], avatar: uuid ? 'https://mc-heads.net/avatar/' + uuid + '/64' : '',
        talking: talking.includes(m.uuid), icon: (mine ? st.muted : (peers[m.uuid] || {}).mute) ? 'mute' : '', camera: false, live: false };
    });
    if (!rows.length) return null;
    return { size: 1, opacity: 1, pill: 0.88, head: true, title: text(String(st.room.title || ''), 64), talkOn: st.mode === 'toggle' ? !!st.talkOn : null, more: 0, rows };
  }

  /** The recording mark: only while the recorder runs. tick: goes up every second of a recording (the mark blinks with it). */
  function recView(rec) {
    return rec && rec.running ? { recording: !!rec.recording, dim: !!rec.recording && rec.seconds % 2 === 1 } : null;
  }

  /** Notices, newest last: [{ id, key, kind, text, arg, file }]; one with the key of an older one takes its place. */
  function addToast(list, toast) {
    const i = toast.key ? list.findIndex(x => x.key === toast.key) : -1;
    if (i >= 0) return list.map((x, n) => (n === i ? { ...toast, id: x.id } : x));
    return [...list, toast].slice(-MAX_TOASTS);
  }

  /** A recording that failed only says so in its state: the notice for it when the state changed to that, else null. */
  function failNotice(before, now) {
    if (!now || now === before) return null;
    // (not "the recording stopped": that would sound like the stop the player asked for)
    if (now.startsWith('録画を始められませんでした')) return { kind: 'error', text: '録画を始められませんでした', arg: '' };
    if (now.startsWith('録画が止まりました')) return { kind: 'error', text: '録画が途中で止まりました（エラー）', arg: '' };
    if (now.startsWith('「直前の数十秒をいつも残しておく」')) return { kind: 'info', text: now, arg: '' };
    return null;
  }

  // ---------------------------------------------------------------- samples (while placing a widget that is empty)

  function samples(lang) {
    const en = lang === 'en';
    const row = (id, name, more) => ({ id, name, initial: name[0], avatar: '', talking: false, icon: '', camera: false, live: false, ...more });
    return {
      dvc: { size: 2, opacity: 1, pill: 0.88, head: true, title: en ? 'Voice channel' : 'ボイスチャンネル', more: 0,
        rows: [row('1', 'Alice', { talking: true }), row('2', 'Bob', { icon: 'mute' }), row('3', 'Charlie', { live: true, camera: true }), row('4', 'Dave', { icon: 'deaf' })] },
      vc: { size: 1, opacity: 1, pill: 0.88, head: true, title: en ? "Alice's room" : 'Alice の部屋', talkOn: null, more: 0,
        rows: [row('1', 'Alice', { talking: true }), row('2', 'Bob'), row('3', 'Charlie', { icon: 'mute' })] },
      toast: [{ id: -1, kind: 'start', text: '録画を始めました', arg: '' }, { id: -2, kind: 'saved', text: '録画を保存しました', arg: 'FzClient_2026-01-01_12.00.00.mp4' }],
      rec: { recording: true, dim: false },
    };
  }

  const api = { WIDGETS, SETTING, PANELS, MARGIN, TOAST_MS, DEFAULTS, cleanWidget, cleanLayout, cleanPanels, place, anchor, snap, text, avatar,
    cleanDvc, cleanState, owner, visible, dvcView, fit, vcView, recView, addToast, failNotice, samples };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.HUD = api;
})(this);
