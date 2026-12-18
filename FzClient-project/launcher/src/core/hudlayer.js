'use strict';
// The HUD over the game as windows (what is in them and where: hud.js, drawn by renderer/overlay/hud.html).
//
// Why one small window per widget and not one see-through window over the whole screen: Windows can hand a game's
// picture straight to the monitor only where nothing lies over it, and puts everything together itself (DWM) for the
// area a window covers. A full-screen layer costs that for every pixel of every frame, even where it is empty; four
// windows as big as their widgets cost next to nothing. A window is made the first time its widget has something to
// show, hidden as soon as it has not, and nothing in it moves by itself (no endless animations, no timers).
//
// The windows let every click through, never get the focus, and are destroyed when the game ends. On a Mac hiding the
// overlay hides the whole launcher (that gives the keys back to the game), and these windows would go with it: there
// they live in a small process of their own instead (hudhost.js), which runs this same class.
const path = require('path');
const { BrowserWindow, screen } = require('electron');
const HUD = require('./hud');

class HudLayer {
  /** record(): the windows may be seen in recordings and streams. host: in the HUD's own process (hudhost.js). */
  constructor({ record, log, host = false }) {
    this.record = record;
    this.log = log || (() => {});
    // in the launcher's own process only on Windows (see above)
    this.supported = host || process.platform !== 'darwin';
    this.wins = {};        // widget -> { win, ready, seq, sent, w, h, shown }
    this.display = null;   // the game's monitor (its id)
    this.away = 0;
    this.last = null;      // where the mouse was at the last check
    this.timer = null;
    this.model = { show: false, views: {}, layout: {}, lang: 'ja' };
    this.onDisplays = () => { for (const id of HUD.WIDGETS) if (this.wins[id] && this.wins[id].shown) this.put(id); };
  }

  // ---------------------------------------------------------------- the game's monitor

  /**
   * The game's monitor is the one with the mouse: when the overlay opens (asked for from the game) and, with again
   * false, when the game gets the focus while its monitor is not known yet. (After Alt+Tab the pause menu lets the
   * mouse go, which can then still be on another monitor: a monitor once found stays, checkDisplay corrects it.)
   */
  findDisplay(again = true) {
    if (!again && this.display != null && screen.getAllDisplays().some(x => x.id === this.display)) return null;
    const d = screen.getDisplayNearestPoint(screen.getCursorScreenPoint());
    this.away = 0;
    if (d.id === this.display) return d;
    this.display = d.id;
    this.onDisplays();
    return d;
  }

  bounds() {
    const d = screen.getAllDisplays().find(x => x.id === this.display);
    return (d || this.findDisplay()).bounds;
  }

  /**
   * The game may get the focus (Alt+Tab) while the mouse is still on another monitor; once its camera is used, the
   * mouse is held at one spot in the middle of its window. So: the mouse resting near the middle of another monitor
   * at the same spot (a hand on the mouse moves it) five checks in a row. (With chat or a menu open the game lets
   * the mouse go: a mouse left lying in the middle of another monitor can still fool this. Windows does not say
   * where another program's window is without native code.)
   */
  checkDisplay() {
    if (screen.getAllDisplays().length < 2) return;
    const p = screen.getCursorScreenPoint(), d = screen.getDisplayNearestPoint(p), b = d.bounds;
    const middle = Math.abs(p.x - b.x - b.width / 2) < b.width * 0.12 && Math.abs(p.y - b.y - b.height / 2) < b.height * 0.12;
    const still = !!this.last && Math.abs(p.x - this.last.x) <= 2 && Math.abs(p.y - this.last.y) <= 2;
    this.last = p;
    this.away = d.id !== this.display && middle && still ? this.away + 1 : 0;
    if (this.away >= 5) this.findDisplay();
  }

  // ---------------------------------------------------------------- what to show

  /** model: { show, views: { dvc, vc, toast, rec } (null = nothing), layout (hud.js cleanLayout), lang } */
  update(model) {
    this.model = model;
    for (const id of HUD.WIDGETS) {
      const view = model.views[id] || null, e = this.wins[id];
      if (!model.show) {
        if (e) { this.hide(e); e.sent = ''; }
        continue;
      }
      if (!view && !(e && e.shown)) { if (e) { e.sent = ''; e.seq++; } continue; }   // (seq: an answer on its way must not show it)
      this.send(id, e || this.open(id), view);
    }
    this.tick();
  }

  open(id) {
    const win = new BrowserWindow({
      show: false, width: 40, height: 40, frame: false, transparent: true, backgroundColor: '#00000000', hasShadow: false,
      resizable: false, movable: false, minimizable: false, maximizable: false, fullscreenable: false, focusable: false,
      skipTaskbar: true, alwaysOnTop: true, title: 'FzClient HUD',
      webPreferences: { preload: path.join(__dirname, '..', 'overlay', 'hud-preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true },
    });
    const e = { win, ready: false, seq: 0, sent: '', w: 0, h: 0, shown: false };
    this.wins[id] = e;
    win.setAlwaysOnTop(true, 'screen-saver');   // over the game, which is on top itself while it has the focus
    // a Mac: also over a fullscreen game's Space (as the overlay); the HUD's process has no Dock icon anyway
    if (process.platform === 'darwin') win.setVisibleOnAllWorkspaces(true, { visibleOnFullScreen: true, skipTransformProcessType: true });
    win.setIgnoreMouseEvents(true);
    win.setContentProtection(!this.record());
    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    win.webContents.on('will-navigate', ev => ev.preventDefault());
    win.webContents.once('did-finish-load', () => { e.ready = true; if (this.wins[id] === e) this.update(this.model); });
    win.webContents.on('render-process-gone', (ev, d) => { this.log('[hud] ' + id + ': ' + d.reason); this.destroy(id); });
    win.on('closed', () => { if (this.wins[id] === e) delete this.wins[id]; });
    if (!this.listening) { screen.on('display-metrics-changed', this.onDisplays); this.listening = true; }
    win.loadFile(path.join(__dirname, '..', '..', 'renderer', 'overlay', 'hud.html'));
    return e;
  }

  /** The page draws it and answers with its size (see size): only then the window is put in place and shown. */
  send(id, e, view) {
    if (!e.ready || e.win.isDestroyed()) return;
    const place = this.model.layout[id];
    if (view && (id === 'dvc' || id === 'vc')) view = HUD.fit(view, place.s, this.bounds().height);   // never longer than the screen
    const msg = { id, view, place, lang: this.model.lang };
    const json = JSON.stringify(msg);
    if (json === e.sent) return;
    e.sent = json;
    e.win.webContents.send('hud:set', { ...msg, seq: ++e.seq, fresh: !e.shown });
  }

  /** From a page (main.js checks nothing else): the size of what it shows now, 0 = nothing left. */
  size(sender, seq, w, h) {
    const id = HUD.WIDGETS.find(i => this.wins[i] && !this.wins[i].win.isDestroyed() && this.wins[i].win.webContents === sender);
    const e = id && this.wins[id];
    if (!e || seq !== e.seq || !this.model.show) return;
    if (!(w > 0 && h > 0)) { this.hide(e); e.sent = ''; this.tick(); return; }
    e.w = Math.min(2000, Math.ceil(w));
    e.h = Math.min(2000, Math.ceil(h));
    this.put(id);
    if (!e.shown) { e.shown = true; e.win.showInactive(); e.win.moveTop(); }
    this.tick();
  }

  put(id) {
    const e = this.wins[id], b = this.bounds();
    const p = HUD.place(this.model.layout[id], e.w, e.h, b.width, b.height);
    const to = { x: b.x + p.x, y: b.y + p.y, width: e.w, height: e.h }, now = e.win.getBounds();
    if (['x', 'y', 'width', 'height'].every(k => now[k] === to[k])) return;
    e.win.setBounds(to);
    // moved to a monitor with another scaling: Windows resizes it on the way, so once more
    const after = e.win.getBounds();
    if (after.width !== to.width || after.height !== to.height) e.win.setBounds(to);
  }

  hide(e) {
    if (e.shown && !e.win.isDestroyed()) e.win.hide();
    e.shown = false;
    e.seq++;
  }

  /** The game puts itself on top again whenever it gets the focus: stay over it. Runs only while something is shown. */
  tick() {
    const on = HUD.WIDGETS.some(id => this.wins[id] && this.wins[id].shown);
    if (on && !this.timer) {
      this.timer = setInterval(() => {
        this.checkDisplay();
        for (const id of HUD.WIDGETS) { const e = this.wins[id]; if (e && e.shown && !e.win.isDestroyed()) e.win.moveTop(); }
      }, 1000);
    } else if (!on && this.timer) { clearInterval(this.timer); this.timer = null; }
  }

  /** "録画・配信に映す" changed. */
  protectChanged() {
    for (const id of HUD.WIDGETS) if (this.wins[id] && !this.wins[id].win.isDestroyed()) this.wins[id].win.setContentProtection(!this.record());
  }

  destroy(id) {
    const e = this.wins[id];
    delete this.wins[id];
    if (e && !e.win.isDestroyed()) e.win.destroy();
    this.tick();
  }

  /** The game ended: every window and the timer go. */
  close() {
    this.model = { show: false, views: {}, layout: {}, lang: 'ja' };
    for (const id of HUD.WIDGETS) this.destroy(id);
    if (this.listening) { screen.removeListener('display-metrics-changed', this.onDisplays); this.listening = false; }
    this.display = null;
    this.last = null;
  }
}

module.exports = { HudLayer };
