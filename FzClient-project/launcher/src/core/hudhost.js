'use strict';
// The HUD over the game in a small process of its own (a Mac; see hudlayer.js for the windows themselves).
//
// Why: on a Mac, closing the overlay has to hide the whole launcher (app.hide()): that is the only way Electron has to
// give the keys back to the game. Hidden with it would be every HUD window, and windows of a hidden app cannot be
// shown again without bringing the app to the front (which would take the keys from the game every time someone
// talks). So the HUD's windows belong to a second process of the launcher's own program, started with
// --fz-hud-host: it has no Dock icon and no menu (an "accessory" app), never comes to the front, and is not hidden
// with the launcher. It only draws what the launcher sends it, one JSON line per message on its stdin:
//   { t: 'update', model }   (hudlayer.js update)        { t: 'record', on }   (may be seen in recordings)
//   { t: 'close' }           (the game ended: the windows go, the process ends)
// and answers on stdout with log lines only ({ t: 'log', m }). It ends by itself when the launcher goes (stdin closes).
//
// HostedHudLayer is the launcher's side: the same few methods main.js uses of HudLayer.
const path = require('path');

const FLAG = '--fz-hud-host';

/** The launcher's side. */
class HostedHudLayer {
  constructor({ record, log }) {
    this.record = record;
    this.log = log || (() => {});
    this.proc = null;
    this.supported = true;
    this.failed = 0;
    this.lastModel = null;
  }

  /** The program to start: a packaged launcher starts itself; a development one (electron .) needs its folder. */
  static command() {
    const { app } = require('electron');
    return { exe: process.execPath, args: app.isPackaged ? [FLAG] : [app.getAppPath(), FLAG] };
  }

  start() {
    if (this.proc || this.failed >= 3) return this.proc;
    const { exe, args } = HostedHudLayer.command();
    let p;
    try {
      p = require('child_process').spawn(exe, args, { stdio: ['pipe', 'pipe', 'ignore'], windowsHide: true });
    } catch (e) {
      this.failed++;
      this.log('[hud] host: ' + e.message);
      return null;
    }
    this.proc = p;
    let buf = '';
    p.stdout.setEncoding('utf8');
    p.stdout.on('data', d => {
      buf += d;
      let i;
      while ((i = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, i);
        buf = buf.slice(i + 1);
        try { const m = JSON.parse(line); if (m && m.t === 'log') this.log('[hud] ' + String(m.m).slice(0, 300)); } catch { /* not ours */ }
        if (buf.length > 65536) buf = '';
      }
    });
    p.stdin.on('error', () => { });
    p.on('error', e => { this.log('[hud] host: ' + e.message); });
    p.on('exit', code => {
      if (this.proc !== p) return;
      this.proc = null;
      if (code) { this.failed++; this.log('[hud] host ended: ' + code); }
      // ended by itself while a game runs: once more with what it showed
      if (this.lastModel && this.lastModel.show && this.failed < 3) setTimeout(() => { if (!this.proc && this.lastModel) this.update(this.lastModel); }, 1000);
    });
    this.write({ t: 'record', on: !!this.record() });
    return p;
  }

  write(m) {
    const p = this.proc;
    if (!p || !p.stdin.writable) return;
    try { p.stdin.write(JSON.stringify(m) + '\n'); } catch { /* gone: exit says so */ }
  }

  /** As HudLayer.update. The process starts the first time there is something to show. */
  update(model) {
    this.lastModel = model;
    const any = model.show && Object.values(model.views || {}).some(v => v && (!Array.isArray(v) || v.length));
    if (!this.proc && !any) return;
    if (!this.start()) return;
    this.write({ t: 'update', model });
  }

  /** The game's monitor: the host finds it itself (the mouse), nothing to do here. */
  findDisplay() { return null; }

  protectChanged() { this.write({ t: 'record', on: !!this.record() }); }

  /** Answers come to the host's own windows: never here. */
  size() { }

  close() {
    this.lastModel = null;
    const p = this.proc;
    this.proc = null;
    if (!p) return;
    try { if (p.stdin.writable) p.stdin.write(JSON.stringify({ t: 'close' }) + '\n'); } catch { /* gone */ }
    try { p.stdin.end(); } catch { /* gone */ }
    setTimeout(() => { try { if (p.exitCode === null) p.kill(); } catch { /* gone */ } }, 3000);
  }
}

/** The host process itself (main.js runs this instead of the launcher when started with --fz-hud-host). */
function runHost() {
  const { app, ipcMain } = require('electron');
  const { HudLayer } = require('./hudlayer');
  const out = m => { try { process.stdout.write(JSON.stringify(m) + '\n'); } catch { /* the launcher is gone */ } };
  // its own folder: two processes on one profile would fight over its files
  app.setPath('userData', path.join(app.getPath('userData'), 'hud-host'));
  app.commandLine.appendSwitch('disable-features', 'CalculateNativeWinOcclusion');
  if (process.platform === 'darwin') {
    // no Dock icon, no menu bar, never the frontmost app
    try { app.setActivationPolicy('accessory'); } catch { /* older */ }
    try { if (app.dock) app.dock.hide(); } catch { /* fine */ }
  }
  let record = false;
  const layer = new HudLayer({ record: () => record, log: m => out({ t: 'log', m }), host: true });
  app.on('window-all-closed', () => { /* stays until the launcher says so (windows come and go) */ });
  ipcMain.on('hud:size', (e, seq, w, h) => layer.size(e.sender, seq, w, h));
  const end = () => { try { layer.close(); } catch { /* fine */ } app.exit(0); };
  app.whenReady().then(() => {
    let buf = '';
    process.stdin.setEncoding('utf8');
    process.stdin.on('data', d => {
      buf += d;
      let i;
      while ((i = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, i);
        buf = buf.slice(i + 1);
        let m;
        try { m = JSON.parse(line); } catch { continue; }
        if (!m || typeof m !== 'object') continue;
        if (m.t === 'update' && m.model && typeof m.model === 'object') {
          const md = m.model;
          layer.update({ show: !!md.show, views: md.views && typeof md.views === 'object' ? md.views : {}, layout: md.layout || {}, lang: md.lang === 'en' ? 'en' : 'ja' });
        } else if (m.t === 'record') { record = !!m.on; layer.protectChanged(); }
        else if (m.t === 'close') end();
      }
      if (buf.length > 4194304) buf = '';
    });
    process.stdin.on('end', end);
    process.stdin.on('error', end);
    out({ t: 'log', m: 'host ready' });
  });
}

module.exports = { FLAG, HostedHudLayer, runHost };
