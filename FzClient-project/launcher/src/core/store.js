'use strict';
// Launcher settings (plain JSON) and accounts (tokens encrypted with Windows' own user encryption via safeStorage).
const fs = require('fs');
const path = require('path');
const { app, safeStorage } = require('electron');

const DEFAULTS = {
  gameDir: '',            // empty = %APPDATA%\.fzclient
  memoryMb: 3072,
  width: 1280,
  height: 720,
  fullscreen: false,
  jvmArgs: '',
  afterLaunch: 'minimize', // minimize | close | keep
  lang: 'auto',           // auto | ja | en
  selected: '',           // uuid of the selected account
  autoUpdateMods: true,   // update Modrinth mods before each launch
  optimizeJvm: false,     // 最適化 page: extra Java options
  gamePriority: 'normal', // 最適化 page: 'high' = the game gets the CPU first
  ofWant: null,           // 最適化 page: the OptiFine switch changed while the game ran (true / false), done once it is closed
  // recording (the Alt+X overlay)
  recEnabled: true,       // ffmpeg + the helper are prepared by themselves (recorder.js AutoPrep); off removes them
  recPrepFail: null,      // the last failures in a row of that: { n, at, net, error } (how long the next try waits)
  recReplay: false,       // always keep the last seconds, to save them afterwards
  recReplaySeconds: 30,
  recArea: 'game',        // game (its window) | monitor (the whole monitor it is on)
  recFps: 60,
  recBadge: true,         // the small mark in the corner while recording
  recSound: true,         // a sound when a recording starts / stops and when the last seconds are saved
  // the launcher's HUD over the game (src/core/hud.js). Since FzClient 2.0.4 the game draws no VC list itself: off = not shown
  dvcShow: null,          // Discord VC (null = never chosen = off: it talks to the Discord app; the old hudDvc meant something else)
  dvcOpts: null,          // Discord VC's options (hud.js cleanDvcOpts; null = the defaults, or the game's old ones once)
  hudMigrated: false,     // the game's old VC HUD settings were taken over once (hud.js migrateLegacy)
  hudVc: true,            // FzClient VC
  hudVcTop: true,         // FzClient VC: who talks on top (Discord VC has its own in dvcOpts.top)
  hudToast: true,         // notices: recording started / saved...
  hudRecord: false,       // the overlay and the HUD can be seen in recordings and streams
  hud: {},                // widget -> place, size, opacity (hud.js cleanLayout)
  ovPanels: {},           // the overlay's panels -> shown, locked, place (hud.js cleanPanels)
  // FzClient VC (voice chat in rooms, src/core/vc.js): off until the player turns it on
  vcEnabled: false,
  vcMode: 'ptt',          // ptt (push-to-talk, the game's key) | voice (on when you speak); other versions: voice
  vcMic: '',              // microphone deviceId ('' = the default one)
  vcSpeaker: '',          // speaker deviceId ('' = the default one)
  vcThreshold: 30,        // voice mode: how loud before it sends (0-100)
  vcMuted: false,         // my microphone muted
  vcProfile: 'isolation', // isolation (AI noise removal) | studio (no processing) | custom (the four below)
  vcNoise: 'ai',          // custom: ai (RNNoise) | standard (the browser's) | off
  vcEcho: true,           // custom: echo cancellation
  vcAgc: true,            // custom: automatic gain
  vcAutoSens: true,       // custom: voice activation finds its own threshold (above the background)
  vcVolumes: {},          // uuid -> 0-200 (%), this PC only
  vcMutes: {},            // uuid -> true: not heard here
  // the gallery's trim bar and "Discord に送る" (the webhooks themselves are in webhooks.dat, encrypted)
  trimMode: 'copy',       // copy (fast, starts at the 2-second mark before) | exact (encoded again)
  sendCopyLink: true,     // after sending, copy the message's link
  sendLastDest: '',       // the destination picked last time
  // the launcher's own themes (renderer/theme-custom.js): up to 20; launcherTheme stays the built-in one each is based on
  customThemes: [],
  launcherCustomId: '',   // the own theme in use ('' = the built-in launcherTheme)
  launcherDecor: true,    // the moon, the cherry blossoms and the cloud-shaped edges (renderer/decor.js)
};

function file(name) {
  return path.join(app.getPath('userData'), name);
}

function readJson(f, def) {
  try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch { return def; }
}

function writeJson(f, data) {
  fs.mkdirSync(path.dirname(f), { recursive: true });
  const tmp = f + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(data, null, 2));
  fs.renameSync(tmp, f);
}

const settings = {
  get() { return { ...DEFAULTS, ...readJson(file('settings.json'), {}) }; },
  set(patch) {
    const s = { ...settings.get(), ...patch };
    writeJson(file('settings.json'), s);
    return s;
  },
};

const accounts = {
  list() {
    const f = file('accounts.dat');
    try {
      const raw = fs.readFileSync(f);
      const text = safeStorage.isEncryptionAvailable() ? safeStorage.decryptString(raw) : raw.toString('utf8');
      return JSON.parse(text);
    } catch {
      // unreadable (e.g. Windows can no longer decrypt it): keep a copy before the next save overwrites it
      try { if (fs.existsSync(f) && !fs.existsSync(f + '.bak')) fs.copyFileSync(f, f + '.bak'); } catch { /* ignore */ }
      return [];
    }
  },
  save(list) {
    const text = JSON.stringify(list);
    fs.mkdirSync(path.dirname(file('accounts.dat')), { recursive: true });
    // the old file cannot be read here (a Mac whose Keychain access was denied, another Windows user...): keep it
    // under a name of its own before it is replaced, so the sign-ins in it are never lost
    // (a denied Keychain also turns encryption off, so the check reads the file the way list() would)
    try {
      const f = file('accounts.dat');
      if (fs.existsSync(f)) {
        try {
          const raw = fs.readFileSync(f);
          JSON.parse(safeStorage.isEncryptionAvailable() ? safeStorage.decryptString(raw) : raw.toString('utf8'));
        } catch { fs.copyFileSync(f, f + '.' + Date.now() + '.bak'); }
      }
    } catch { /* keep going */ }
    fs.writeFileSync(file('accounts.dat'),
      safeStorage.isEncryptionAvailable() ? safeStorage.encryptString(text) : Buffer.from(text, 'utf8'));
  },
  upsert(acc) {
    const list = accounts.list().filter(a => a.uuid !== acc.uuid);
    list.push(acc);
    accounts.save(list);
  },
  remove(uuid) {
    accounts.save(accounts.list().filter(a => a.uuid !== uuid));
  },
};

/** Where Minecraft keeps its files: the shared folder (libraries, assets, Java) and the game folder (mods, saves). */
function dirs() {
  const s = settings.get();
  const root = path.join(app.getPath('appData'), '.fzclient');
  return { root, gameDir: s.gameDir || root };
}

module.exports = { settings, accounts, dirs };
