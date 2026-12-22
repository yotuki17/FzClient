'use strict';
// The launcher's HUD over the game: what it shows, where, and with which options. Since FzClient 2.0.4 the game draws
// no VC list of its own: Discord VC and FzClient VC are only these widgets (a game of 2.0.3, "hud" 1 in its hello,
// still draws its own when a widget is not the launcher's; see owner). Only pure
// functions, no Electron: used by main.js / hudlayer.js, loaded as a plain script by the overlay's page (so both
// put a widget at exactly the same place), and tested with plain node.
(function (root) {
  /**
   * The parts of the HUD and their on / off setting. "rec" keeps its old setting (recBadge). Discord VC has a new one
   * (dvcShow, null = never chosen = off): hudDvc meant "the launcher draws it, else the game does" and was on for
   * everyone, but Discord VC opens a connection to the Discord app (and its login), so nobody gets it unasked.
   */
  const WIDGETS = ['dvc', 'vc', 'toast', 'rec'];
  const SETTING = { dvc: 'dvcShow', vc: 'hudVc', toast: 'hudToast', rec: 'recBadge' };
  /** The overlay's own panels (voice: shown by itself while in a room, until it is switched by hand). */
  const PANELS = ['perf', 'rec', 'quick', 'voice', 'gallery'];
  const MARGIN = 6;          // the gap to the screen's edge that a dragged part snaps to
  const SNAP = 9;            // how near (px) it must be for that
  const TOAST_MS = 4000;
  const TALK_HOLD = 2500;    // ms someone who stopped talking stays among the talkers on top (no jumping between words)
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

  // ---------------------------------------------------------------- Discord VC's options (the launcher's settings: dvcOpts)

  /**
   * avatar: small / medium / large, names: always / while talking / never, users: everyone / only who talks, max (0 = no
   * limit), top: who talks is moved to the top (see talkKeeper).
   */
  const DVC_OPTS = { avatar: 2, names: 0, users: 0, max: 8, self: true, header: true, live: true, camera: true, opacity: 1, pill: 0.88, top: true };

  /** Saved or sent options, every value checked; anything missing or odd is the default. */
  function cleanDvcOpts(v) {
    const o = obj(v), int = (x, lo, hi, def) => Math.round(num(x, lo, hi, def)), bool = (x, def) => (typeof x === 'boolean' ? x : def);
    const r2 = n => Math.round(n * 100) / 100;
    return {
      avatar: int(o.avatar, 0, 2, DVC_OPTS.avatar), names: int(o.names, 0, 2, DVC_OPTS.names), users: int(o.users, 0, 1, DVC_OPTS.users),
      max: int(o.max, 0, 25, DVC_OPTS.max), self: bool(o.self, true), header: bool(o.header, true), live: bool(o.live, true),
      camera: bool(o.camera, true), opacity: r2(num(o.opacity, 0.1, 1, 1)), pill: r2(num(o.pill, 0, 1, DVC_OPTS.pill)), top: bool(o.top, true),
    };
  }

  /** The options a game of 2.0.3 sends with its Discord VC state (its own HUD's settings), checked; null = none sent. */
  function sentOpts(m) {
    m = obj(m);
    return m.opts && typeof m.opts === 'object' && !Array.isArray(m.opts) ? cleanDvcOpts(m.opts) : null;
  }

  /**
   * The settings of the game's old VC HUDs ({"t":"legacy","dvc":{"on","opts"},"vc":{"on"}} from FzClient 2.0.4+, sent
   * while its config still has them) as a patch of the launcher's settings, taken once: Discord VC's on / off and
   * options only while the launcher has none of its own, FzClient VC's on / off once (hudMigrated). The old HUD's
   * opacity becomes the widget's (the widget has one already: two sliders for the same would be confusing).
   */
  function migrateLegacy(s, legacy) {
    s = obj(s);
    const l = obj(legacy), d = obj(l.dvc), v = obj(l.vc), patch = {};
    if (s.dvcShow == null && typeof d.on === 'boolean') patch.dvcShow = d.on;
    if (s.dvcOpts == null && d.opts && typeof d.opts === 'object' && !Array.isArray(d.opts)) {
      const o = cleanDvcOpts(d.opts);
      if (o.opacity < 1) {
        const lay = cleanLayout(s.hud);
        patch.hud = { ...lay, dvc: { ...lay.dvc, o: Math.round(Math.max(10, Math.min(100, lay.dvc.o * o.opacity))) } };
      }
      patch.dvcOpts = { ...o, opacity: 1 };
    }
    if (s.hudMigrated !== true) {
      // until now "off" meant "the game draws it": FzClient VC as the game had it (its HUD on = shown)
      if (typeof v.on === 'boolean') patch.hudVc = v.on;
      patch.hudMigrated = true;
    }
    return patch;
  }

  /** {"t":"dvc"} from the game, checked: null = nothing to show (not in a channel, or not a real message). */
  function cleanDvc(m) {
    m = obj(m);
    if (m.on !== true || !Array.isArray(m.members)) return null;
    const seen = new Set(), members = [];
    for (const raw of m.members.slice(0, 25)) {
      const p = obj(raw), id = typeof p.id === 'string' && /^[0-9A-Za-z_-]{1,32}$/.test(p.id) ? p.id : '';
      if (!id || seen.has(id)) continue;
      seen.add(id);
      members.push({ id, name: text(p.name, 48) || '?', avatar: avatar(p.avatar), talking: p.talking === true, mute: p.mute === true,
        deaf: p.deaf === true, live: p.live === true, camera: p.camera === true });
    }
    return { channel: text(m.channel, 100), me: typeof m.me === 'string' ? m.me.slice(0, 32) : '', members };
  }

  /** {"t":"state"} from the game. excl = exclusive fullscreen; an older game only says fullscreen: taken as that. */
  function cleanState(m) {
    m = obj(m);
    return { active: m.active === true, fs: m.fs === true, excl: typeof m.excl === 'boolean' ? m.excl : m.fs === true };
  }

  // ---------------------------------------------------------------- what is shown

  /**
   * Whether a widget is switched on. hud: the game's hello. Discord VC with a game of 2.0.3 (hud 1): never chosen
   * counts as on there, as it did with the launcher of 2.0.3 (off = the game draws its own).
   */
  function widgetOn(s, id, hud) {
    s = obj(s);
    if (id === 'dvc') return hud === 1 ? s.dvcShow !== false : s.dvcShow === true;
    return s[SETTING[id]] !== false;
  }

  /**
   * What the launcher draws now: { dvc, vc, toast }. s: settings, hud: the number the game's hello gave (0 = an older
   * FzClient, which keeps drawing everything itself; 1 = 2.0.3, which draws a VC list itself while it is not the
   * launcher's; 2 = draws none), excl: exclusive fullscreen, where no window can be seen over the game. supported:
   * false where the HUD's windows cannot be shown (see hudlayer.js).
   */
  function owner({ s, hud, excl, supported = true }) {
    const can = supported && hud >= 1 && !excl;
    return { dvc: can && widgetOn(s, 'dvc', hud), vc: can && widgetOn(s, 'vc', hud), toast: can && widgetOn(s, 'toast', hud) };
  }

  /**
   * {"t":"hud"} for the game. dvc / vc / toast: what the launcher draws (a game of 2.0.3 leaves those out). dvcWant:
   * the Discord VC widget is on, so the game (2.0.4+) reads Discord's voice state; only then does it talk to the
   * Discord app. Not tied to exclusive fullscreen (the widget is only hidden there: no reconnecting on every F11).
   */
  function hudMessage({ s, hud, excl, supported = true }) {
    return { t: 'hud', ...owner({ s, hud, excl, supported }), dvcWant: hud >= 2 && widgetOn(s, 'dvc', hud) };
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

  // ---------------------------------------------------------------- who talks goes on top

  /** Whether a VC widget moves who talks to the top: Discord VC by its options, FzClient VC by hudVcTop (unset = on). */
  function talkTop(s, id) {
    s = obj(s);
    return id === 'dvc' ? cleanDvcOpts(s.dvcOpts).top : s.hudVcTop !== false;
  }

  /** list with the people of top (ids, in that order) first, everyone else after them as they were. */
  function talkFirst(list, top) {
    if (!Array.isArray(top) || !top.length) return list;
    const at = new Map(top.map((id, i) => [id, i])), first = [], rest = [];
    for (const m of list) (at.has(m.id) ? first : rest).push(m);
    first.sort((a, b) => at.get(a.id) - at.get(b.id));
    return first.concat(rest);
  }

  /**
   * One step of "who is on top". mem: id -> { since, until } from the last step (since: when they began talking, until:
   * Infinity while they talk, else when their hold ends). members: [{ id, talking }] in their usual order. Someone
   * who begins to talk comes up at once; who stops stays up for hold ms (talking again in that time keeps the old
   * place: no jumping between words). Among them: who began first is higher, then the usual order. Returns the new
   * mem, top (the ids to put first, in order) and next (when the next hold ends, null = none: nothing to wait for).
   */
  function talkHold(mem, members, now, hold = TALK_HOLD) {
    mem = obj(mem);
    const out = {}, up = [];
    let next = null;
    (Array.isArray(members) ? members : []).forEach((m, i) => {
      const id = m && typeof m.id === 'string' ? m.id : '';
      if (!id || out[id]) return;
      const was = Object.prototype.hasOwnProperty.call(mem, id) ? mem[id] : null;
      const held = was && was.until > now;   // (Infinity: was talking at the last step)
      let e = null;
      if (m.talking) e = { since: held ? was.since : now, until: Infinity };
      else if (held) e = { since: was.since, until: was.until === Infinity ? now + hold : was.until };
      if (!e) return;
      out[id] = e;
      up.push({ id, since: e.since, i });
      if (e.until !== Infinity && (next == null || e.until < next)) next = e.until;
    });
    up.sort((a, b) => a.since - b.since || a.i - b.i);
    return { mem: out, top: up.map(x => x.id), next };
  }

  /**
   * The launcher's "who is on top" for both VC widgets, kept between updates (main.js). update({ dvc, vc }): each
   * [{ id, talking }], or null when that widget shows nothing or has it switched off (forgotten then). Returns the
   * ids to put first for each (null = none). While a hold is running there is exactly one timer, for the first hold
   * to end: redraw() is called then (once), and the next update finds that person back in their place. No timer
   * otherwise. now / setTimer / clearTimer: for tests.
   */
  function talkKeeper({ redraw, hold = TALK_HOLD, now = () => Date.now(), setTimer = (f, ms) => setTimeout(f, ms), clearTimer = t => clearTimeout(t) }) {
    let mem = { dvc: {}, vc: {} }, timer = null, at = null;
    const stop = () => { if (timer != null) clearTimer(timer); timer = null; at = null; };
    return {
      update(lists) {
        const t = now(), top = {};
        let next = null;
        for (const id of ['dvc', 'vc']) {
          const l = obj(lists)[id];
          if (!Array.isArray(l)) { mem[id] = {}; top[id] = null; continue; }
          const r = talkHold(mem[id], l, t, hold);
          mem[id] = r.mem;
          top[id] = r.top;
          if (r.next != null && (next == null || r.next < next)) next = r.next;
        }
        if (next !== at) {
          stop();
          // (a little late on purpose: a timer may fire a millisecond early, and the hold must be over by then)
          if (next != null) { at = next; timer = setTimer(() => { timer = null; at = null; redraw(); }, Math.max(0, next - t) + 15); }
        }
        return top;
      },
      /** The game has gone: nothing held, no timer. */
      reset() { stop(); mem = { dvc: {}, vc: {} }; },
      get waiting() { return timer != null; },
    };
  }

  // ---------------------------------------------------------------- what the widgets show (null = nothing: no window)

  /**
   * Discord VC: the people to list, with the launcher's options (cleanDvcOpts). top: who goes first (talkKeeper; not
   * given: who talks now), only with the option on. Before the cut to max, so who talks is never cut off.
   */
  function dvcView(d, opts, top) {
    if (!d) return null;
    const o = cleanDvcOpts(opts);
    let list = d.members.filter(m => (o.self || m.id !== d.me) && (o.users !== 1 || m.talking));
    if (o.top) list = talkFirst(list, Array.isArray(top) ? top : list.filter(m => m.talking).map(m => m.id));
    if (!list.length) return null;
    const n = o.max > 0 ? Math.min(o.max, list.length) : list.length;
    return {
      // head without a channel name: the page writes "Voice channel" in the launcher's language
      size: o.avatar, opacity: o.opacity, pill: o.pill, head: o.header, title: o.header ? d.channel : '', more: list.length - n,
      rows: list.slice(0, n).map(m => ({
        id: m.id, name: o.names === 0 || (o.names === 1 && m.talking) ? m.name : '', initial: [...m.name][0] || '?', avatar: m.avatar,
        talking: m.talking, icon: m.deaf ? 'deaf' : m.mute ? 'mute' : '', camera: o.camera && m.camera, live: o.live && m.live,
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

  /** FzClient VC's people as talkKeeper takes them: [{ id, talking }]. */
  function vcTalk(st) {
    if (!st || !st.room || !Array.isArray(st.room.members)) return null;
    const talking = st.talking || [];
    return st.room.members.map(m => ({ id: String(m.uuid), talking: talking.includes(m.uuid) }));
  }

  /**
   * FzClient VC: the people of my room. st: main.js vcState(). top: the ids to put first (talkKeeper), none = the
   * room's order (the overlay's voice panel: its rows have buttons, which must not move away under the mouse).
   */
  function vcView(st, top) {
    if (!st || !st.room || !Array.isArray(st.room.members)) return null;
    const me = st.me ? st.me.uuid : '', talking = st.talking || [], peers = st.peers || {};
    const members = Array.isArray(top) ? talkFirst(st.room.members.map(m => ({ ...m, id: String(m.uuid) })), top) : st.room.members;
    const rows = members.slice(0, 8).map(m => {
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

  /**
   * dvcOpts: Discord VC's options (the sample shows what they change; Alice is "me"). vcTop: FzClient VC's "who talks
   * on top" (unset = on). Charlie talks too, so that switch shows what it does.
   */
  function samples(lang, dvcOpts, vcTop = true) {
    const en = lang === 'en';
    const row = (id, name, more) => ({ id, name, initial: name[0], avatar: '', talking: false, icon: '', camera: false, live: false, ...more });
    const dvc = dvcView({ channel: en ? 'Voice channel' : 'ボイスチャンネル', me: '1', members: [
      { id: '1', name: 'Alice', avatar: '', talking: true, mute: false, deaf: false, live: false, camera: false },
      { id: '2', name: 'Bob', avatar: '', talking: false, mute: true, deaf: false, live: false, camera: false },
      { id: '3', name: 'Charlie', avatar: '', talking: true, mute: false, deaf: false, live: true, camera: true },
      { id: '4', name: 'Dave', avatar: '', talking: false, mute: true, deaf: true, live: false, camera: false },
    ] }, dvcOpts);
    return {
      // (null when the options leave nobody: "only who talks" without "me")
      dvc: dvc || { size: 2, opacity: 1, pill: 0.88, head: true, title: en ? 'Voice channel' : 'ボイスチャンネル', more: 0, rows: [] },
      vc: { size: 1, opacity: 1, pill: 0.88, head: true, title: en ? "Alice's room" : 'Alice の部屋', talkOn: null, more: 0,
        rows: talkFirst([row('1', 'Alice', { talking: true }), row('2', 'Bob', { icon: 'mute' }), row('3', 'Charlie', { talking: true })], vcTop !== false ? ['1', '3'] : []) },
      toast: [{ id: -1, kind: 'start', text: '録画を始めました', arg: '' }, { id: -2, kind: 'saved', text: '録画を保存しました', arg: 'FzClient_2026-01-01_12.00.00.mp4' }],
      rec: { recording: true, dim: false },
    };
  }

  /**
   * The one line for the chat when the game is in exclusive fullscreen while a VC widget has something to show (no
   * window can be seen over it there), or null. Only for a game that draws no VC list itself (hud 2+). mac: a Mac has
   * no Borderless (FzClient's is Windows only) and only FzClient VC: back to a window with F11 is all there is.
   */
  function exclNotice({ hud, excl, dvc, vc, mac = false }) {
    if (!(hud >= 2 && excl && (dvc || vc))) return null;
    return mac ? 'FzClient VC の表示は、全画面（F11）の上では見えません。F11 でウィンドウに戻すと表示されます'
      : 'Discord VC・FzClient VC の表示は、排他フルスクリーンの上では見えません。設定 →「Borderless Fullscreen」をオンにして、F11 で全画面にし直してください';
  }

  const api = { WIDGETS, SETTING, PANELS, MARGIN, TOAST_MS, TALK_HOLD, DEFAULTS, DVC_OPTS, talkTop, talkFirst, talkHold, talkKeeper, vcTalk, cleanWidget, cleanLayout, cleanPanels, place, anchor, snap, text, avatar,
    cleanDvcOpts, sentOpts, migrateLegacy, cleanDvc, cleanState, widgetOn, owner, hudMessage, visible, dvcView, fit, vcView, recView, addToast,
    failNotice, exclNotice, samples };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.HUD = api;
})(this);
