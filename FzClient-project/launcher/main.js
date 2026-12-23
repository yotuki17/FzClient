'use strict';
// The HUD's own little process (a Mac: see src/core/hudhost.js): the same program, started with --fz-hud-host
if (process.argv.includes('--fz-hud-host')) return void require('./src/core/hudhost').runHost();
const { app, BrowserWindow, ipcMain, shell, globalShortcut, Notification, Menu, clipboard } = require('electron');
/** A Mac: the game, the window and the menus work a little differently; recording and the PC optimisation are Windows only. */
const MAC = process.platform === 'darwin';
const path = require('path');
const fs = require('fs');

// Every process the launcher starts (recorder helper, ffmpeg, PowerShell...) is kept here, so closing the launcher
// can end them all instead of leaving them running in the background. Done before the modules below load, as they
// take spawn from child_process when they load. The game itself is not ended (see shutdown).
const children = new Set();
{
  const cp = require('child_process');
  const spawn0 = cp.spawn;
  cp.spawn = function (...args) {
    const p = spawn0.apply(this, args);
    // detached = meant to outlive the launcher (the update installer): never ended here
    const opts = args.find(a => a && typeof a === 'object' && !Array.isArray(a));
    if (opts && opts.detached) return p;
    children.add(p);
    p.once('exit', () => children.delete(p));
    p.once('error', () => children.delete(p));
    return p;
  };
}

const { settings, accounts, dirs } = require('./src/core/store');
const auth = require('./src/core/auth');
const { Game, MC_VERSION } = require('./src/core/game');
const updater = require('./src/core/updater');
const modrinth = require('./src/core/modrinth');
const curseforge = require('./src/core/curseforge');
const { jarIcons } = require('./src/core/jaricon');
const skins = require('./src/core/skins');
const optimize = require('./src/core/optimize');
const shots = require('./src/core/shots');
const themebg = require('./src/core/themebg');
const optifine = require('./src/core/optifine');
const recorder = require('./src/core/recorder');
const { Link } = require('./src/core/link');
const { Capture } = require('./src/core/capture');
const cleanup = require('./src/core/cleanup');
const discordLink = require('./src/core/discordlink');
const logview = require('./src/core/logview');
const { ModernGame } = require('./src/core/modern');
const { VcClient } = require('./src/core/vc');
const HUD = require('./src/core/hud');
const { HudLayer } = require('./src/core/hudlayer');
const { HostedHudLayer } = require('./src/core/hudhost');
const { ClipTools } = require('./src/core/clipedit');
const { DestStore } = require('./src/core/webhooks');
const { ClipJobs } = require('./src/core/clipsend');

shots.registerScheme();   // fzshot: pictures for the screenshot page (must happen before "ready")
const modsDir = () => path.join(dirs().gameDir, 'mods');
const VERSION_RE = /^[0-9A-Za-z._+-]{1,40}$/;
/** The version picked on the home screen when it is not 1.8.9 (Fabric, no FzClient), else null. */
function otherVersion() {
  const v = settings.get().mcVersion;
  return v && v !== MC_VERSION && VERSION_RE.test(v) ? v : null;
}
/** The game folder of the version picked (1.8.9: the usual one; others have their own under instances/). */
function playDir() {
  const v = otherVersion();
  return v ? ModernGame.gameDirOf(dirs(), v) : dirs().gameDir;
}
/**
 * The mods folder of the version picked, for the MOD page (1.8.9: the usual one with Forge mods; another version:
 * its own folder with Fabric mods). Points Modrinth at that version too.
 */
function modDir() {
  const v = otherVersion();
  modrinth.setTarget(v || MC_VERSION, v ? 'fabric' : 'forge');
  return path.join(playDir(), 'mods');
}
/** The performance mods the launcher puts in another version itself (file names, see modern.js). */
function managedMods(dir) {
  try { return new Set(Object.values(JSON.parse(fs.readFileSync(path.join(dir, '.fz-managed.json'), 'utf8')) || {})); } catch { return new Set(); }
}
/** The game folder of the game running / run last (its logs and crash reports, whatever is picked now). */
let runDir = null;

let win;
let running = null;      // the Minecraft process while it runs
let loginId = 0;         // the Microsoft sign-in in progress (see accounts:msaStart)
let msaPending = null;   // its code while it waits: { code, url }
let launching = false;   // between pressing Play and the game's process being there
let launchStage = null;  // the last progress sent while launching (a reloaded page shows it again)

function ticketFile() { return path.join(app.getPath('userData'), 'launch.ticket'); }

/** "token time": good for a few minutes, read and removed by FzClient when the game starts. */
function writeTicket() {
  try {
    const token = require('crypto').randomBytes(24).toString('hex');
    fs.writeFileSync(ticketFile(), token + ' ' + Date.now());
    return token;
  } catch (e) {
    log('[ticket] ' + e.message);
    return null;
  }
}

function removeTicket() {
  try { fs.rmSync(ticketFile(), { force: true }); } catch { }
}

function bundledJar() {
  // packaged: resources/fzclient.jar next to app.asar; dev: ./resources/fzclient.jar
  const packed = path.join(process.resourcesPath || '', 'fzclient.jar');
  return fs.existsSync(packed) ? packed : path.join(__dirname, 'resources', 'fzclient.jar');
}

function logFile() {
  return path.join(app.getPath('userData'), 'launcher.log');
}

function log(line) {
  try { fs.appendFileSync(logFile(), `[${new Date().toISOString()}] ${line}\n`); } catch { /* ignore */ }
}

/**
 * launcher.log used to get every line the game printed, forever (a practice map's command blocks made it 48 GB).
 * At start a log over 5 MB is cut down to its last 512 KB.
 */
function trimLog() {
  const file = logFile(), keep = 512 * 1024;
  try {
    const size = fs.statSync(file).size;
    if (size <= 5 * 1024 * 1024) return;
    const fd = fs.openSync(file, 'r');
    const buf = Buffer.alloc(keep);
    const n = fs.readSync(fd, buf, 0, keep, size - keep);
    fs.closeSync(fd);
    const tail = buf.subarray(0, n);
    const from = tail.indexOf(10) + 1;   // start at a whole line
    fs.writeFileSync(file + '.tmp', Buffer.concat([Buffer.from(`[${new Date().toISOString()}] [log] trimmed from ${size} bytes\n`), tail.subarray(from)]));
    fs.renameSync(file + '.tmp', file);
  } catch { /* no log yet */ }
}

/**
 * The game's own output goes to game-output.log, started fresh for every launch and capped at 20 MB (the game
 * keeps its full log in logs/latest.log anyway). Written through a stream, not a file call per line.
 */
const GAME_LOG_MAX = 20 * 1024 * 1024;
function gameLog() {
  let out = null, written = 0, full = false;
  try { out = fs.createWriteStream(path.join(app.getPath('userData'), 'game-output.log'), { flags: 'w' }); } catch { /* no log */ }
  return {
    write(text) {
      if (!out || full) return;
      written += Buffer.byteLength(text);
      if (written > GAME_LOG_MAX) { full = true; out.write('\n[launcher] game output over 20 MB, the rest is only in logs/latest.log\n'); return; }
      out.write(text);
    },
    end() { if (out) out.end(); },
  };
}

function send(channel, data) {
  if (win && !win.isDestroyed()) win.webContents.send(channel, data);
}

/**
 * First start: wide enough for the side panels (screenshot preview / mod details need 1200 px), but never bigger
 * than the screen. Later starts: the size the window had when it was last closed.
 */
function windowSize() {
  const { screen } = require('electron');
  const area = screen.getPrimaryDisplay().workAreaSize;
  const saved = settings.get().winSize || {};
  const fit = (want, max, min) => Math.max(min, Math.min(want, max));
  // a small screen (or big scaling): the minimum shrinks with it, so the window never ends up bigger than the screen
  const minW = Math.min(900, area.width), minH = Math.min(560, area.height);
  return {
    width: fit(saved.width || 1300, area.width - 40, minW),
    height: fit(saved.height || 800, area.height - 40, minH),
    minW, minH,
    maximized: !!saved.maximized,
  };
}

function rememberSize() {
  if (!win || win.isDestroyed()) return;
  const b = win.getNormalBounds();
  settings.set({ winSize: { width: b.width, height: b.height, maximized: win.isMaximized() } });
}

function createWindow() {
  const size = windowSize();
  win = new BrowserWindow({
    width: size.width, height: size.height, minWidth: size.minW, minHeight: size.minH,
    // a Mac keeps its own window buttons (top left) over the page's title bar; Windows draws them in the page
    ...(MAC ? { titleBarStyle: 'hiddenInset', trafficLightPosition: { x: 14, y: 16 } } : { frame: false }),
    backgroundColor: '#0B1416', show: false, title: 'FzClient Launcher',
    icon: path.join(__dirname, 'renderer', 'assets', 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true,
      autoplayPolicy: 'no-user-gesture-required' },   // the recording sounds play while it is minimized and nobody clicked
  });
  win.setMenuBarVisibility(false);
  win.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  win.once('ready-to-show', () => {
    if (size.maximized) win.maximize();
    win.show();
  });
  win.on('close', rememberSize);
  // the hidden overlay / HUD windows would otherwise keep the launcher running in the background
  win.on('closed', () => app.quit());
  // links open in the normal browser, never inside the launcher
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https:\/\//.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', e => e.preventDefault());
}

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  // unneeded caches, every start (only this launcher's own; see src/core/cleanup.js)
  let freedEarly = 0;
  try { freedEarly = cleanup.beforeReady(); } catch { }
  const bringBack = () => { if (win && !win.isDestroyed()) { win.show(); if (win.isMinimized()) win.restore(); win.focus(); } };
  app.on('second-instance', bringBack);
  // a Mac: clicking the Dock icon brings back a launcher hidden while the game runs
  app.on('activate', bringBack);
  app.whenReady().then(() => {
    trimLog();
    // a Mac: only the usual app / edit / window menus (no reload or developer tools that would break a download)
    if (MAC) Menu.setApplicationMenu(Menu.buildFromTemplate([{ role: 'appMenu' }, { role: 'editMenu' }, { role: 'windowMenu' }]));
    // Windows / Linux: no menu at all, so Ctrl+R cannot reload the page (a reload loses a running mic test or download)
    else Menu.setApplicationMenu(null);
    // before anything can download into the update folder (the mod check starts once the window has loaded)
    try {
      const d = dirs();
      const freed = freedEarly + cleanup.afterReady({
        bundledJar: bundledJar(), gameDir: d.gameDir,
        media: { shots: path.join(d.gameDir, 'screenshots'), clips: path.join(d.gameDir, 'recordings') },
      });
      log('[cleanup] ' + cleanup.mb(freed) + ' of caches removed');
    } catch (e) { log('[cleanup] ' + e.message); }
    shots.handle(() => path.join(dirs().gameDir, 'screenshots'), () => path.join(dirs().gameDir, 'recordings'), recorder.ffmpegPath,
      (full, out) => clipTools.probe(full).then(i => clipTools.strip(full, out, i.duration)));
    clipJobs.cleanTemp();   // a send that was going on when the launcher closed
    createWindow();
    updater.startLauncherUpdates(send, log);
    // look for a new FzClient right away, so pressing Play does not have to wait for it
    win.webContents.once('did-finish-load', () => {
      updater.checkMod(bundledJar(), log, send);
      // recording's ffmpeg + helper, by itself in the background (a few seconds later: the start comes first)
      setTimeout(() => recAuto.update(), 8000);
      applyOfWant();
    });
  });
  // the overlay and the HUD are hidden windows too: closing the launcher's window quits everything
  app.on('window-all-closed', () => app.quit());
  app.on('before-quit', shutdown);
  app.on('will-quit', () => globalShortcut.unregisterAll());
}

/**
 * Closing the launcher: a recording that was running is saved, then every window, timer and process the launcher
 * started ends, so nothing stays behind in the background. A running Minecraft keeps running.
 */
let shuttingDown = false;
function shutdown(event) {
  if (shuttingDown) return;
  shuttingDown = true;
  event.preventDefault();
  try { endPlay(); } catch { /* already gone */ }
  try { vc.setEnabled(false); } catch { /* the others see us gone after 30 s anyway */ }
  for (const w of BrowserWindow.getAllWindows()) { try { w.destroy(); } catch { /* gone */ } }
  // the recorder needs about 2 seconds to finish the file; anything still running after that is ended
  const game = running;
  const waitMs = [...children].some(p => p !== game && p.exitCode === null) ? 3000 : 0;
  setTimeout(() => {
    for (const p of children) {
      if (p === game || p.exitCode !== null) continue;
      try {
        if (MAC) p.kill('SIGKILL');
        else require('child_process').spawnSync('taskkill', ['/PID', String(p.pid), '/T', '/F'], { windowsHide: true });
      } catch { /* gone */ }
    }
    // the normal quit now (a downloaded launcher update installs on it); if anything still holds it, exit anyway
    setTimeout(() => app.exit(0), 3000);
    app.quit();
  }, waitMs);
}

// ---------------------------------------------------------------- window controls
ipcMain.on('win:min', () => win.minimize());
ipcMain.on('win:max', () => (win.isMaximized() ? win.unmaximize() : win.maximize()));
ipcMain.on('win:close', () => win.close());

// ---------------------------------------------------------------- settings / info
ipcMain.handle('settings:get', () => settings.get());
ipcMain.handle('settings:set', (e, patch) => {
  // FzClient VC switched here: the game's old HUD setting is never taken over it any more (hud.js migrateLegacy)
  if (patch && typeof patch === 'object' && 'hudVc' in patch) patch = { ...patch, hudMigrated: true };
  const r = settings.set(patch);
  // recording options: the running recorder starts again with them
  if (patch && play && play.capture && Object.keys(patch).some(k => /^rec/.test(k))) {
    if (Object.keys(patch).some(k => /^rec(?!Badge|ReplaySeconds|Enabled|PrepFail)/.test(k))) play.capture.optionsChanged();
    pushOverlay();
  }
  if (patch && Object.keys(patch).some(k => /^(hud|dvc|recBadge|lang)/.test(k))) hudSettingsChanged();
  if (patch && 'recEnabled' in patch) recSwitched();
  // the log window follows the launcher's theme and language
  if (patch && 'launcherTheme' in patch) sendLog('logwin:theme', String(patch.launcherTheme || 'dark'));
  if (patch && 'lang' in patch && logWin && !logWin.isDestroyed()) logWin.webContents.reload();
  return r;
});
/** The most memory the settings slider offers: 3/4 of the PC's memory in 256 MB steps (2–16 GB). */
function memLimitMb() {
  const total = Math.floor(require('os').totalmem() / 1048576);
  return Math.max(2048, Math.min(16384, Math.floor(total * 0.75 / 256) * 256));
}
/** The memory the game gets: the saved value as the slider shows it (1 GB up to the limit, in 256 MB steps). */
function gameMemMb(saved) {
  const v = Math.round(((Number(saved) || 3072) - 1024) / 256) * 256 + 1024;
  return Math.max(1024, Math.min(memLimitMb(), v));
}
/** The game window's width / height within what the settings fields allow (an odd saved value: the default). */
function winDim(v, lo, hi, def) {
  const n = Math.round(Number(v));
  return n > 0 ? Math.max(lo, Math.min(hi, n)) : def;
}
ipcMain.handle('info', () => ({
  version: app.getVersion(), locale: app.getLocale(), mc: MC_VERSION, dirs: dirs(), msa: auth.msaAvailable(), platform: process.platform,
  totalMemMb: Math.floor(require('os').totalmem() / 1048576), maxMemMb: memLimitMb(),
}));
ipcMain.handle('open:folder', (e, which) => {
  const d = dirs();
  const target = which === 'mods' ? modDir()
    : which === 'logs' ? path.join(playDir(), 'logs')
    : which === 'play' ? playDir()
    : which === 'playmods' ? path.join(playDir(), 'mods')
    : which === 'screenshots' ? path.join(d.gameDir, 'screenshots')
    : which === 'config' ? path.join(d.gameDir, 'config')
    : which === 'recordings' ? path.join(d.gameDir, 'recordings') : d.gameDir;
  fs.mkdirSync(target, { recursive: true });
  return shell.openPath(target);
});
ipcMain.handle('open:url', (e, url) => { if (/^https:\/\//.test(url)) shell.openExternal(url); });
ipcMain.handle('pick:folder', async () => {
  const { dialog } = require('electron');
  const r = await dialog.showOpenDialog(win, { properties: ['openDirectory', 'createDirectory'] });
  return r.canceled ? null : r.filePaths[0];
});

// ---------------------------------------------------------------- updates
ipcMain.handle('update:status', () => updater.launcherStatus());
ipcMain.handle('update:install', () => {
  // a Mac only opens the download page, which is fine while the game runs
  if (running && !MAC) throw new Error('Minecraft を閉じてから更新してください');
  updater.installLauncherNow();
});

// ---------------------------------------------------------------- mods (enable / disable by renaming)
// Every change to mods/ waits until Minecraft is closed: the game has the jars open (Windows will not rename or
// delete them), and a mod that changes under a running game only takes effect on the next start anyway.
const MODS_LOCKED = 'Minecraft を閉じてから変更してください';
/** Also not while the game is being prepared: the automatic MOD update and the game itself read mods/ then. */
function checkModsFree() {
  if (running) throw new Error(MODS_LOCKED);
  if (launching) throw new Error('Minecraft の起動が終わるまで待ってください');
}
ipcMain.handle('mods:toggle', (e, file) => {
  checkModsFree();
  const dir = modDir();
  if (!plainFile(file)) throw new Error('bad file');
  const from = path.join(dir, file);
  const to = /\.disabled$/i.test(file) ? from.replace(/\.disabled$/i, '') : from + '.disabled';
  fs.renameSync(from, to);
});
/** "ファイルから追加": the picked jars go through the same checks as dropped ones (addModFiles). */
ipcMain.handle('mods:add', async () => {
  checkModsFree();
  const { dialog } = require('electron');
  const r = await dialog.showOpenDialog(win, { properties: ['openFile', 'multiSelections'], filters: [{ name: 'MOD (.jar)', extensions: ['jar'] }] });
  if (r.canceled) return { added: 0, skipped: [] };
  return addModFiles(r.filePaths);
});

const sameFile = (a, b) => {
  try {
    const sa = fs.statSync(a), sb = fs.statSync(b);
    if (sa.size !== sb.size) return false;
    const hash = f => require('crypto').createHash('sha1').update(fs.readFileSync(f)).digest('hex');
    return hash(a) === hash(b);
  } catch { return false; }
};

/** "name (2).jar", "name (3).jar"...: the first name that is free in mods/ (also as .disabled). */
function freeModName(dir, name) {
  const base = name.replace(/\.jar$/i, '');
  for (let i = 2; i < 100; i++) {
    const n = `${base} (${i}).jar`;
    if (!fs.existsSync(path.join(dir, n)) && !fs.existsSync(path.join(dir, n + '.disabled'))) return n;
  }
  return `${base} (${Date.now()}).jar`;
}

/**
 * A jar with the same name is in mods/ already (perhaps turned OFF) and is a different file: replace it, add the new
 * one under another name, or skip it. Resolves with 'replace', 'rename' or 'skip'.
 */
async function askModConflict(name) {
  const { dialog } = require('electron');
  const en = uiLang() === 'en';
  const r = await dialog.showMessageBox(win, {
    type: 'question', noLink: true, defaultId: 0, cancelId: 2, title: 'FzClient Launcher',
    message: en ? `${name} is already in the mods folder` : `${name} はもう MOD フォルダにあります`,
    detail: en ? 'Replace it with the new file? The old one goes to the Recycle Bin.'
      : '新しいファイルで置き換えますか？古いほうはごみ箱に移します。',
    buttons: en ? ['Replace', 'Add with another name', 'Skip'] : ['置き換える', '別の名前で追加', 'やめる'],
  });
  return ['replace', 'rename', 'skip'][r.response] || 'skip';
}

/**
 * .jar files for mods/ (dropped on the MOD page or picked with "ファイルから追加"). Only real jar files (a zip) are
 * copied; OptiFine goes the OptiFine way (an older OptiFine is moved out, two of them crash the game); a file with
 * the same name as one in mods/ is never overwritten without asking. Resolves with { added, skipped: [{ name, why }] }:
 * why is 'notjar', 'there' (already in mods/), 'skip' (the user said no) or the error text.
 */
async function addModFiles(paths) {
  checkModsFree();
  const dir = modDir();
  const fz = !otherVersion();   // OptiFine is a 1.8.9 thing
  fs.mkdirSync(dir, { recursive: true });
  let added = 0;
  const skipped = [];
  for (const p of paths.slice(0, 100)) {
    if (typeof p !== 'string' || !p) continue;
    const name = path.basename(p);
    try {
      // no network paths (\\host\share): opening one would make Windows sign in to that host
      if (!path.isAbsolute(p) || /^[\\/]{2}/.test(p) || !/\.jar$/i.test(name)) { skipped.push({ name, why: 'notjar' }); continue; }
      const st = fs.statSync(p);
      if (!st.isFile() || st.size < 22 || st.size > 500 * 1024 * 1024) { skipped.push({ name, why: 'notjar' }); continue; }
      const head = Buffer.alloc(2);
      const fd = fs.openSync(p, 'r');
      try { fs.readSync(fd, head, 0, 2, 0); } finally { fs.closeSync(fd); }
      if (head.toString('latin1') !== 'PK') { skipped.push({ name, why: 'notjar' }); continue; }
      if (path.resolve(path.dirname(p)).toLowerCase() === path.resolve(dir).toLowerCase()) { skipped.push({ name, why: 'there' }); continue; }   // already in mods/
      // the same name in mods/ (ON or OFF): the very same file is just "already there"
      const have = [name, name + '.disabled'].map(n => path.join(dir, n)).filter(f => fs.existsSync(f));
      if (have.some(f => sameFile(p, f))) { skipped.push({ name, why: 'there' }); continue; }
      if (fz && /optifine/i.test(name)) { await optifine.addJar(p, dir); added++; continue; }   // replaces the OptiFine there
      let to = name;
      if (have.length) {
        const how = await askModConflict(name);
        if (how === 'skip') { skipped.push({ name, why: 'skip' }); continue; }
        if (how === 'rename') to = freeModName(dir, name);
        else for (const f of have) await shell.trashItem(f);   // Recycle Bin: can be restored
      }
      fs.copyFileSync(p, path.join(dir, to));
      added++;
    } catch (err) {
      log('[mods] add ' + name + ': ' + err.message);
      skipped.push({ name, why: err.message });
    }
  }
  return { added, skipped };
}

/** .jar files dropped on the MOD page (see addModFiles). */
ipcMain.handle('mods:addPaths', async (e, paths) => {
  if (!Array.isArray(paths)) throw new Error('bad list');
  return addModFiles(paths);
});

// ---------------------------------------------------------------- Modrinth
const plainFile = f => typeof f === 'string' && f === path.basename(f) && /\.jar(\.disabled)?$/i.test(f);
const SOURCES = { modrinth, curseforge };
// CurseForge is for 1.8.9 only (another version's mods come from Modrinth)
const source = s => (otherVersion() ? modrinth : SOURCES[s] || modrinth);
/** "modrinth:<id>" / "curseforge:<id>": a mod's key in settings.modPins (stays the same across versions). */
const pinKey = m => (m.project ? `${m.source === 'curseforge' ? 'curseforge' : 'modrinth'}:${m.project.id}${otherVersion() ? '@' + otherVersion() : ''}` : null);
async function installedMods(checkUpdates) {
  const opts = { checkUpdates: !!checkUpdates };
  const dir = modDir();
  const other = otherVersion();
  const found = await modrinth.installed(dir, opts);
  const list = other ? found : await curseforge.annotate(found, dir, opts);
  const pins = settings.get().modPins || {};
  const auto = other ? managedMods(dir) : new Set();
  // no picture from a site (added by hand, or the site has none): the one inside the jar
  const need = list.filter(m => !(m.project && m.project.icon));
  const pics = await jarIcons(need.map(m => path.join(dir, m.file)));
  const own = new Map(need.map((m, i) => [m.file, pics[i]]));
  return list.map(m => {
    const p = own.get(m.file);
    const managed = auto.has(m.file.replace(/\.disabled$/i, ''));
    return { ...m, source: m.source || (m.project ? 'modrinth' : null), pinned: !!pins[pinKey(m)],
      managed, update: managed ? null : m.update,   // the launcher keeps those current itself
      icon: p ? p.icon : '', iconPixel: !!(p && p.pixel) };
  });
}
async function installedMod(file) {
  const m = plainFile(file) && (await installedMods(false)).find(x => x.file === file);
  if (!m) throw new Error('MOD が見つかりません');
  return m;
}
ipcMain.handle('mods:installed', (e, checkUpdates) => installedMods(checkUpdates));
/** The versions a site has for one installed mod, and which one is installed now. */
ipcMain.handle('mods:versions', async (e, file) => {
  const m = await installedMod(file);
  if (!m.project) throw new Error('手動で追加した MOD はバージョンを選べません');
  return { current: m.version && m.version.id, list: await source(m.source).versions(m.project.id) };
});
/** Installs the chosen version of one mod. An older one is pinned, or the next update would undo it. */
/** Mods being installed / updated / changed: the version picked stays until they are done. */
let modWork = 0;
async function modJob(fn) {
  modWork++;
  try { return await fn(); } finally { modWork--; }
}
ipcMain.handle('mods:setVersion', (e, file, versionId, pin) => modJob(async () => {
  checkModsFree();
  const m = await installedMod(file);
  if (!m.project) throw new Error('手動で追加した MOD はバージョンを選べません');
  if (m.managed) throw new Error('自動で入る軽量化 MOD はランチャーが最新にします');
  const key = pinKey(m);
  const name = await source(m.source).setVersion(modDir(), file, String(versionId));
  if (typeof pin === 'boolean') setPin(m, pin, key);
  return name;
}));
function setPin(m, on, key = pinKey(m)) {
  const pins = { ...(settings.get().modPins || {}) };
  if (on) pins[key] = true;
  else delete pins[key];
  settings.set({ modPins: pins });
}
ipcMain.handle('mods:pin', async (e, file, on) => {
  const m = await installedMod(file);
  if (!m.project) throw new Error('手動で追加した MOD は自動で更新されません');
  setPin(m, !!on);
});
ipcMain.handle('mods:search', (e, query, offset, src) => { modDir(); return source(src).search(String(query || '').slice(0, 100), offset); });
ipcMain.handle('mods:installedProjects', (e, src) => source(src).installedProjects(modDir()));
ipcMain.handle('mods:install', (e, projectId, src) => {
  checkModsFree();
  const cf = src === 'curseforge' && !otherVersion();
  const ok = cf ? /^\d{1,10}$/ : /^[A-Za-z0-9]{6,12}$/;
  if (!ok.test(String(projectId))) throw new Error('bad project');
  return modJob(() => source(src).install(String(projectId), modDir()));
});
/** Modrinth first, then CurseForge for the jars Modrinth does not know. No list = every mod that is not pinned. */
async function updateMods(files) {
  if (!files) files = (await installedMods(false)).filter(m => !m.pinned).map(m => m.file);
  const dir = modDir();
  if (otherVersion()) { const auto = managedMods(dir); files = files.filter(x => !auto.has(x.replace(/\.disabled$/i, ''))); }
  if (!files.length) return 0;
  const n = await modrinth.update(dir, files);
  let m = 0;
  try {
    if (!otherVersion()) m = await curseforge.update(dir, files, modrinth.knownFiles(dir));
  } catch (e) {
    log('[mods] CurseForge update skipped: ' + e.message);
  }
  return n + m;
}
ipcMain.handle('mods:update', (e, files) => {
  if (running) throw new Error('Minecraft を閉じてから更新してください');
  if (launching) throw new Error('Minecraft の起動が終わるまで待ってください');
  const list = Array.isArray(files) ? files.filter(plainFile) : null;
  return modJob(() => updateMods(list));
});
ipcMain.handle('mods:remove', async (e, file) => {
  checkModsFree();
  if (!plainFile(file) || /^fzclient/i.test(file)) throw new Error('bad file');
  const dir = modDir();
  // the launcher would only put it back on the next start: turning it OFF keeps it out
  if (otherVersion() && managedMods(dir).has(file.replace(/\.disabled$/i, ''))) throw new Error('自動で入る軽量化 MOD は削除できません。OFF にすると使われません');
  await shell.trashItem(path.join(dir, file));   // Recycle Bin: can be restored
});

// ---------------------------------------------------------------- OptiFine (installed through optifine.net only)
ipcMain.handle('optifine:status', () => {
  const want = settings.get().ofWant;
  return {
    installed: optifine.installed(modsDir()), latest: optifine.VERSION.replace(/_/g, ' '),
    preset: settings.get().ofPreset || '', canRevert: optifine.hasBackup(),
    pending: typeof want === 'boolean' ? want : null,   // the switch, waiting for the game to close
  };
});
/** The ON / OFF switch: renames the jar now, or (game running / starting) once the game is closed. */
ipcMain.handle('optifine:setEnabled', (e, on) => {
  on = !!on;
  if (running || launching) {
    const now = optifine.installed(modsDir());
    settings.set({ ofWant: now && now.enabled === on ? null : on });   // back to how it is: nothing to do
    return { pending: true };
  }
  settings.set({ ofWant: null });
  return { installed: optifine.setEnabled(modsDir(), on) };
});
/** A switch made while the game ran: done now that it is closed (also on the next start if that failed). */
function applyOfWant() {
  const want = settings.get().ofWant;
  if (typeof want !== 'boolean' || running || launching) return;
  try {
    if (optifine.installed(modsDir())) optifine.setEnabled(modsDir(), want);
    settings.set({ ofWant: null });
    log('[optifine] switched ' + (want ? 'on' : 'off'));
    send('optifine:installed', { ok: true, switched: want });
  } catch (err) {
    log('[optifine] switch: ' + err.message);   // still open: tried again later
  }
}
ipcMain.handle('optifine:install', () => {
  checkModsFree();
  optifine.startInstall(modsDir(), r => {
    if (r.ok) settings.set({ ofWant: null });
    log('[optifine] ' + JSON.stringify(r));
    send('optifine:installed', r);
  }, { busy: () => !!(running || launching) });   // the game started meanwhile: the jar waits until it is closed
});
ipcMain.handle('optifine:cancel', () => optifine.cancelInstall());
ipcMain.handle('optifine:addFile', async () => {
  checkModsFree();
  const { dialog } = require('electron');
  const r = await dialog.showOpenDialog(win, { properties: ['openFile'], filters: [{ name: 'OptiFine (.jar)', extensions: ['jar'] }] });
  if (r.canceled) return null;
  const added = await optifine.addJar(r.filePaths[0], modsDir());
  settings.set({ ofWant: null });
  return added;
});
ipcMain.handle('optifine:preset', (e, id) => {
  // Minecraft writes its option files when it closes, which would undo the change
  if (running) throw new Error('Minecraft を閉じてから変更してください');
  optifine.applyPreset(dirs().gameDir, String(id));
  settings.set({ ofPreset: String(id) });
});
ipcMain.handle('optifine:revert', () => {
  if (running) throw new Error('Minecraft を閉じてから変更してください');
  optifine.revertPresets(dirs().gameDir);
  settings.set({ ofPreset: '' });
});

// ---------------------------------------------------------------- overlay (Alt+X) and recording, while the game runs
// The overlay is a window of the launcher laid over the game (always on top, see-through). The recording is done
// here too (capture.js), so neither depends on what the game shows or on the server. FzClient in the game sends
// the keys and its numbers through the link (link.js); without it the overlay still records.
let overlay = null;
let play = null;   // while the game runs: { link, capture, active }

function recOptions() {
  const s = settings.get();
  return {
    replay: !!s.recReplay, replaySeconds: Math.max(10, Math.min(120, Number(s.recReplaySeconds) || 30)),
    area: s.recArea === 'monitor' ? 'monitor' : 'game', fps: Number(s.recFps) === 30 ? 30 : 60,
  };
}

function uiLang() {
  const pref = settings.get().lang || 'auto';
  return pref === 'auto' ? (/^ja/i.test(app.getLocale() || '') ? 'ja' : 'en') : pref;
}

function overlayState() {
  return {
    lang: uiLang(), link: !!(play && play.link.connected), prepared: !!(play && play.capture), mac: MAC,
    recOff: settings.get().recEnabled === false, recPreparing: recAuto.state === 'preparing',
    rec: play && play.capture ? play.capture.state() : null,
  };
}

function overlayVisible() { return !!(overlay && !overlay.isDestroyed() && overlay.isVisible()); }

function pushOverlay() {
  if (overlayVisible()) overlay.webContents.send('ov:state', overlayState());
}

function overlayWindow() {
  if (overlay && !overlay.isDestroyed()) return overlay;
  overlay = new BrowserWindow({
    show: false, frame: false, transparent: true, backgroundColor: '#00000000', hasShadow: false,
    resizable: false, movable: false, minimizable: false, maximizable: false, fullscreenable: false,
    skipTaskbar: true, alwaysOnTop: true, title: 'FzClient Overlay',
    webPreferences: { preload: path.join(__dirname, 'src', 'overlay', 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true },
  });
  overlay.setAlwaysOnTop(true, 'screen-saver');   // over the game, which is on top itself while it has the focus
  // also over a fullscreen game's Space; skipTransformProcessType keeps the launcher's Dock icon and menus
  if (MAC) overlay.setVisibleOnAllWorkspaces(true, { visibleOnFullScreen: true, skipTransformProcessType: true });
  overlay.setContentProtection(!settings.get().hudRecord);   // not in a recording of the whole monitor, unless wanted
  overlay.loadFile(path.join(__dirname, 'renderer', 'overlay', 'overlay.html'));
  overlay.on('blur', hideOverlay);                // Alt+Tab / a click elsewhere: out of the way
  overlay.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  overlay.webContents.on('will-navigate', e => e.preventDefault());
  return overlay;
}

/** open: { gallery: true, file } = show the gallery panel, with that file big ('' = none). */
function showOverlay(open) {
  const w = overlayWindow();
  const { screen } = require('electron');
  // the game's monitor: the mouse is there (the game holds it in the middle of its window)
  const gameDisplay = !MAC && hudLayer.findDisplay();   // (the HUD in its own process: null, it finds it itself)
  w.setBounds(gameDisplay ? gameDisplay.bounds : screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).bounds);
  const go = () => {
    if (MAC) app.focus({ steal: true });   // a Mac only gives the keys to another program's window when asked
    w.show();
    w.focus();
    w.webContents.send('ov:state', overlayState());
    w.webContents.send('ov:vc', vcState());
    updateHud();   // the page draws the widgets now, their windows go
    w.webContents.send('ov:show', open && open.gallery ? { file: open.file || '' } : null);
    if (play) play.link.send({ t: 'watch', on: true });
  };
  if (w.webContents.isLoading()) w.webContents.once('did-finish-load', go);
  else go();
}

function hideOverlay() {
  if (!overlayVisible()) return;
  overlay.hide();   // Windows gives the focus back to the window under it: the game
  if (MAC) app.hide();   // a Mac: the keys go back to the game (the launcher comes back with a click on its Dock icon)
  if (play) play.link.send({ t: 'watch', on: false });
  updateHud();
}

// ---------------------------------------------------------------- the HUD over the game: Discord VC, FzClient VC, notices, the recording mark
// What the widgets show and where: src/core/hud.js. Their windows: src/core/hudlayer.js. While the overlay is open its
// page draws them instead (there they can be moved).
// a Mac: in a process of its own (hudhost.js); FZ_HUD_HOST=1 tries that on Windows (development checks)
const hudLayer = MAC || process.env.FZ_HUD_HOST === '1'
  ? new HostedHudLayer({ record: () => !!settings.get().hudRecord, log }) : new HudLayer({ record: () => !!settings.get().hudRecord, log });
let toasts = [], toastId = 0;
const toastTimers = new Map();
// who talks on top of the VC widgets: who stopped stays there a moment (one timer only while that runs, hud.js talkKeeper)
const talkKeeper = HUD.talkKeeper({ redraw: () => updateHud() });

/** Which widgets the launcher draws now, by the settings and what the game can (hud.js owner). */
function hudOwner(s = settings.get()) {
  return HUD.owner({ s, hud: play ? play.hud : 0, excl: !!play && play.excl, supported: hudLayer.supported });
}

/** Tells the game what the launcher shows and whether it wants Discord VC, whenever that changes (only one that knows about it). */
function sendHudOwner() {
  if (!play || !play.hud || !play.link.connected) return;
  const m = HUD.hudMessage({ s: settings.get(), hud: play.hud, excl: play.excl, supported: hudLayer.supported }), json = JSON.stringify(m);
  if (json === play.ownerSent) return;
  play.ownerSent = json;
  play.link.send(m);
}

function updateHud() {
  if (!play) { talkKeeper.reset(); return; }
  const s = settings.get(), own = hudOwner(s), open = overlayVisible(), opts = HUD.cleanDvcOpts(s.dvcOpts);
  const st = vc.room ? vcState() : null;
  const top = talkKeeper.update({ dvc: own.dvc && opts.top && play.dvc ? play.dvc.members : null,
    vc: own.vc && st && HUD.talkTop(s, 'vc') ? HUD.vcTalk(st) : null });
  const dvcView = HUD.dvcView(play.dvc, opts, top.dvc), vcView = st ? HUD.vcView(st, top.vc) : null;
  const views = {
    dvc: own.dvc ? dvcView : null,
    vc: own.vc ? vcView : null,
    toast: own.toast && toasts.length ? toasts : null,
    rec: s.recBadge !== false && play.capture ? HUD.recView(play.capture.state()) : null,
  };
  const layout = HUD.cleanLayout(s.hud), lang = uiLang();
  if (hudLayer.supported) hudLayer.update({ show: HUD.visible({ running: true, linked: play.link.connected, active: play.active, excl: play.excl, hud: play.hud, overlay: open }), views, layout, lang });
  // exclusive fullscreen: no window can be seen over it. Said once per game in its chat, when there is something to show
  if (play.link.connected && !play.exclNoted && hudLayer.supported) {
    const text = HUD.exclNotice({ hud: play.hud, excl: play.excl, dvc: !MAC && HUD.widgetOn(s, 'dvc', play.hud) && !!dvcView,
      vc: HUD.widgetOn(s, 'vc', play.hud) && !!vcView, mac: MAC });
    // keep: a game of 2.0.4+ shows it once a world is loaded (on the title screen it has no chat)
    if (text) { play.exclNoted = true; play.link.send({ t: 'chat', text, keep: true }); }
  }
  if (open) {
    const on = {};
    for (const id of HUD.WIDGETS) on[id] = HUD.widgetOn(s, id, play.hud);
    overlay.webContents.send('ov:hud', { views, layout, on, panels: HUD.cleanPanels(s.ovPanels), old: play.link.connected && !play.hud,
      oldDvc: play.link.connected && play.hud === 1, excl: play.excl, dvcOpts: opts, vcTop: HUD.talkTop(s, 'vc') });
  }
}

/** A setting of the HUD changed (here, in the overlay, or the launcher's settings page). */
function hudSettingsChanged() {
  sendHudOwner();
  updateHud();
  hudLayer.protectChanged();
  if (overlay && !overlay.isDestroyed()) overlay.setContentProtection(!settings.get().hudRecord);
}

/**
 * A notice over the game: { key, kind: start | saving | saved | error | info, text, arg, file }. False when nobody
 * would see it (the game is not in front, exclusive fullscreen, turned off, an older FzClient): then it goes to the
 * chat as before, where it has a line there.
 */
function showToast(toast, ms = HUD.TOAST_MS) {
  if (!play || !hudOwner().toast || !(play.active || overlayVisible())) {
    if (toast.key) dropToasts(x => x.key === toast.key);   // "saving..." is over either way
    return false;
  }
  toasts = HUD.addToast(toasts, { ...toast, id: ++toastId });
  const shown = toast.key ? toasts.find(x => x.key === toast.key) : toasts[toasts.length - 1];
  clearTimeout(toastTimers.get(shown.id));
  toastTimers.set(shown.id, setTimeout(() => dropToasts(x => x.id === shown.id), ms));
  for (const id of [...toastTimers.keys()]) if (!toasts.some(x => x.id === id)) { clearTimeout(toastTimers.get(id)); toastTimers.delete(id); }
  updateHud();
  return true;
}

function dropToasts(which) {
  const gone = toasts.filter(which);
  if (!gone.length) return;
  for (const x of gone) { clearTimeout(toastTimers.get(x.id)); toastTimers.delete(x.id); }
  toasts = toasts.filter(x => !gone.includes(x));
  updateHud();
}

/** The recorder's state changed: the overlay, the mark, and a notice when it stopped by itself. */
function recChanged() {
  pushOverlay();
  if (play && play.capture) {
    const now = play.capture.status, fail = HUD.failNotice(play.recStatus, now);
    play.recStatus = now;
    if (fail) showToast({ ...fail, key: 'rec' }, fail.kind === 'error' ? 8000 : HUD.TOAST_MS);
  }
  updateHud();
}

ipcMain.on('hud:size', (e, seq, w, h) => hudLayer.size(e.sender, seq, w, h));

function toggleOverlay() {
  if (overlayVisible()) hideOverlay();
  else showOverlay();
}

/** A save finished (or failed): a notice over the game, else a line in its chat, else a Windows notification. */
function recNotify(text, error) {
  pushOverlay();
  if (!play) return;
  const m = /^(.*?): (.+)$/.exec(text);
  if (showToast(error ? { key: 'save', kind: 'error', text } : { key: 'save', kind: 'saved', text: m ? m[1] : text, arg: m ? m[2] : '', file: m ? 'fzshot://cthumb/' + encodeURIComponent(m[2]) : '' })) {
    if (!error) sendRecent(3);   // the title menu shows the newest
    return;
  }
  if (play.link.connected) play.link.send({ t: 'chat', text: m ? m[1] + ': ' : text, arg: m ? m[2] : '', error: !!error });
  if (!error && play.link.connected) sendRecent(3);
  else if (Notification.isSupported()) new Notification({ title: 'FzClient', body: text }).show();
}

function recNotPrepared() {
  if (MAC) return;   // no recording on a Mac
  if (settings.get().recEnabled === false) recNotify('録画は OFF です（ランチャーの「設定」→「録画」）', true);
  else recNotify('録画の準備がまだ終わっていません。少し待ってください', true);
}

/** Without the link the launcher listens for Alt+X itself (with it the game sends its keys, only while it has the focus). */
function updateShortcuts() {
  globalShortcut.unregisterAll();
  if (!play || play.link.connected) return;
  try { globalShortcut.register('Alt+X', toggleOverlay); } catch (e) { log('[overlay] Alt+X: ' + e.message); }
}

function gameMessage(m) {
  if (!play) return;
  if (m.t === 'vc') { gameVc(m); return; }
  if (m.t === 'key') {
    if (m.k === 'ptt') vcPttKey(!!m.down);
    else if (m.k === 'overlay') toggleOverlay();
    else if (m.k === 'record') { if (play.capture) play.capture.toggleRecording(); else recNotPrepared(); }
    else if (m.k === 'save') { if (play.capture) play.capture.saveReplay(); else recNotPrepared(); }
  } else if (m.t === 'state') {
    const st = HUD.cleanState(m), came = st.active && !play.active;
    play.active = st.active;
    play.excl = st.excl;
    if (play.capture) play.capture.setFullscreen(st.fs);
    if (came && !MAC) hudLayer.findDisplay(false);
    sendHudOwner();
    updateHud();
  } else if (m.t === 'hello') {
    play.hud = Math.max(0, m.hud | 0);   // 1 = it can leave its own HUDs to the launcher
    sendHudOwner();
    updateHud();
  } else if (m.t === 'dvc') {
    play.dvc = HUD.cleanDvc(m);
    // a game of 2.0.3 sends its own HUD's options each time: taken once, while the launcher has none of its own
    const sent = play.hud < 2 ? HUD.sentOpts(m) : null;
    if (sent && settings.get().dvcOpts == null) { settings.set({ dvcOpts: sent }); send('rec:settings', settings.get()); }
    updateHud();
  } else if (m.t === 'legacy') {
    // FzClient 2.0.4+: the settings of the VC HUDs it drew itself before, kept until we have them (taken once)
    const patch = HUD.migrateLegacy(settings.get(), m);
    if (Object.keys(patch).length) {
      log('[hud] took over the game\'s old VC HUD settings: ' + Object.keys(patch).join(', '));
      send('rec:settings', settings.set(patch));
      hudSettingsChanged();
    }
    play.link.send({ t: 'legacy', done: true });
  } else if (m.t === 'stats') {
    if (overlayVisible()) overlay.webContents.send('ov:stats', m);
  } else if (m.t === 'recent') {
    sendRecent(Math.max(1, Math.min(6, m.n | 0 || 3)));
  } else if (m.t === 'gallery') {
    // from the game's title menu: the overlay with its gallery, that picture / clip big (or just the gallery)
    showOverlay({ gallery: true, file: typeof m.file === 'string' ? m.file : '' });
  }
}

/** The newest screenshots / clips for the game's title menu, with their small pictures as files. */
let recentBusy = false;
async function sendRecent(n) {
  if (!play || recentBusy) return;
  recentBusy = true;
  try {
    const items = [];
    for (const s of shots.list().slice(0, n)) {
      let thumb = null;
      try { thumb = await shots.thumbFile(s.file, s.kind); } catch { /* none */ }
      items.push({ file: s.file, kind: s.kind, time: s.time, thumb: thumb || '' });
    }
    if (play) play.link.send({ t: 'recent', items });
  } finally { recentBusy = false; }
}

/** The recorder for the running game (tools: ffmpeg + helper from recorder.js). */
function makeCapture(child, tools) {
  return new Capture({
    game: { pid: child.pid, gameDir: dirs().gameDir }, tools, options: recOptions,
    notify: recNotify, changed: recChanged, log,
    sound: kind => {
      if (settings.get().recSound !== false) send('sound', kind);   // the launcher's window plays it: never in the recording
      if (kind === 'start') showToast({ kind: 'start', text: '録画を始めました' });
      else showToast({ key: 'save', kind: 'saving', text: kind === 'stop' ? '録画を止めました。保存しています…' : '直前を保存しています…' }, 60000);
    },
  });
}

function startPlay(child, link, tools) {
  // prepared while the game was being started (after Play was pressed): used right away too
  if (!tools && recAuto.state === 'ready' && settings.get().recEnabled !== false) tools = recorder.forLaunch();
  const capture = tools ? makeCapture(child, tools) : null;
  // active / excl: what the game says about its window; hud, ownerSent, dvc: see the HUD above
  play = { child, link, capture, active: false, excl: false, hud: 0, ownerSent: '', dvc: null, recStatus: '', exclNoted: false };
  link.on('message', gameMessage);
  link.on('connected', () => { hudLinkReset(); updateShortcuts(); pushOverlay(); pushVc(); });
  link.on('disconnected', () => { updateShortcuts(); pushOverlay(); vcGameOpen = false; vcPttKey(false); hudLinkReset(); });
  updateShortcuts();
  updateHud();
}

/** A new connection (or none): what the game said before counts no more. */
function hudLinkReset() {
  if (!play) return;
  Object.assign(play, { active: false, excl: false, hud: 0, ownerSent: '', dvc: null });
  updateHud();
}

function endPlay() {
  if (!play) return;
  vcGameOpen = false;
  vcPttKey(false);
  hideOverlay();
  if (play.capture) play.capture.close();
  play.link.close();
  play = null;
  hudLayer.close();
  for (const x of toastTimers.values()) clearTimeout(x);
  toastTimers.clear();
  toasts = [];
  talkKeeper.reset();
  globalShortcut.unregisterAll();
}

ipcMain.on('ov:hide', hideOverlay);
ipcMain.on('ov:record', () => { if (play && play.capture) play.capture.toggleRecording(); });
ipcMain.on('ov:save', () => { if (play && play.capture) play.capture.saveReplay(); });
ipcMain.on('ov:replay', (e, on) => {
  settings.set({ recReplay: !!on });
  if (play && play.capture) play.capture.optionsChanged();
  pushOverlay();
  send('rec:settings', settings.get());
});
ipcMain.on('ov:switch', (e, i, on) => { if (play) play.link.send({ t: 'set', i: i | 0, on: !!on }); });
ipcMain.on('ov:bind', (e, k, code, mods) => {
  if (play && ['overlay', 'record', 'save'].includes(k)) play.link.send({ t: 'bind', k, code: code | 0, mods: (mods | 0) & 7 });
});
ipcMain.on('ov:seconds', (e, sec) => {
  // read by the recorder whenever it needs it: no restart, the seconds kept so far stay
  settings.set({ recReplaySeconds: Math.max(10, Math.min(120, Math.round((sec | 0) / 5) * 5)) });
  pushOverlay();
  send('rec:settings', settings.get());
});
const fromOverlay = e => !!(overlay && !overlay.isDestroyed() && e.sender === overlay.webContents);
/** A widget moved / its size or opacity changed (place: null = back to the start), or switched on / off. */
ipcMain.on('ov:widget', (e, id, place) => {
  if (!fromOverlay(e) || !HUD.WIDGETS.includes(id)) return;
  settings.set({ hud: { ...HUD.cleanLayout(settings.get().hud), [id]: HUD.cleanWidget(id, place) } });
  updateHud();
});
ipcMain.on('ov:widgetOn', (e, id, on) => {
  if (!fromOverlay(e) || !HUD.WIDGETS.includes(id)) return;
  // (FzClient VC switched here: the game's old HUD setting is never taken over it any more, hud.js migrateLegacy)
  send('rec:settings', settings.set({ [HUD.SETTING[id]]: !!on, ...(id === 'vc' ? { hudMigrated: true } : {}) }));   // the settings page shows it too
  hudSettingsChanged();
});
/** Discord VC's options, changed in the overlay (hud.js cleanDvcOpts checks every value). */
ipcMain.on('ov:dvcOpts', (e, o) => {
  if (!fromOverlay(e)) return;
  settings.set({ dvcOpts: HUD.cleanDvcOpts(o) });
  updateHud();
});
/** FzClient VC's widget: who talks on top (on / off). */
ipcMain.on('ov:vcTop', (e, on) => {
  if (!fromOverlay(e)) return;
  settings.set({ hudVcTop: on === true });
  updateHud();
});
/** A panel of the overlay: shown, locked, where (remembered). */
ipcMain.on('ov:panel', (e, id, panel) => {
  if (!fromOverlay(e) || !HUD.PANELS.includes(id)) return;
  settings.set({ ovPanels: { ...HUD.cleanPanels(settings.get().ovPanels), [id]: HUD.cleanPanels({ [id]: panel })[id] } });
});
/** The overlay's voice panel: my microphone, one person silenced for me, leaving the room. */
ipcMain.on('ov:vcAct', (e, a, m) => {
  if (!fromOverlay(e) || !['mute', 'peer', 'leave'].includes(a)) return;
  m = m && typeof m === 'object' ? m : {};
  vcAction(a, a === 'mute' ? { on: !!m.on } : a === 'peer' ? { uuid: String(m.uuid || ''), mute: !!m.mute } : {}).then(pushVc, () => pushVc());   // the error is in the state
});
ipcMain.on('ov:menu', () => {
  if (play) play.link.send({ t: 'menu' });
  hideOverlay();
});
ipcMain.on('ov:folder', () => {
  const d = path.join(dirs().gameDir, 'recordings');
  fs.mkdirSync(d, { recursive: true });
  hideOverlay();
  shell.openPath(d);
});

// ffmpeg + the helper: prepared by themselves while the "録画" switch is on (recorder.js AutoPrep), removed when off
let gameEndedAt = 0;   // a game that just ended may still be saving its last recording with ffmpeg
const recAuto = new recorder.AutoPrep({
  enabled: () => settings.get().recEnabled !== false,
  applies: () => !MAC && !otherVersion(),
  gameBusy: () => !!(running || launching) || Date.now() - gameEndedAt < 60000,
  online: () => require('electron').net.isOnline(),
  loadFail: () => settings.get().recPrepFail || null,
  saveFail: f => { if (f || settings.get().recPrepFail) settings.set({ recPrepFail: f }); },
  changed: view => {
    send('rec:progress', view);
    if (view.state === 'ready') attachCapture();
    pushOverlay();
  },
  log,
  recorder,
});

/** Prepared while the game already runs: recording works right away (no restart of the game). */
function attachCapture() {
  if (!play || play.capture || settings.get().recEnabled === false) return;
  // switched off and on again: the old one may still be saving its recording from the same pieces folder (a new
  // one would clean those pieces up under it). Waits for it.
  if (play.closedCapture && play.closedCapture.settling) {
    if (!play.attachTimer) {
      const p = play;
      p.attachTimer = setTimeout(() => { p.attachTimer = null; if (play === p) attachCapture(); }, 3000);
    }
    return;
  }
  const tools = recorder.forLaunch();
  if (!tools) return;
  play.capture = makeCapture(play.child, tools);
  log('[recorder] ready during the game');
  pushOverlay();
  updateHud();
}

/** The switch: off ends recording and "the last seconds" now (a recording going on is saved), on prepares again. */
function recSwitched() {
  if (settings.get().recEnabled === false && play && play.capture) {
    play.capture.close();
    play.closedCapture = play.capture;   // its last save goes on: attachCapture() waits for it
    play.capture = null;
    pushOverlay();
    updateHud();
  }
  recAuto.update();
}

ipcMain.handle('rec:status', () => (MAC ? { supported: false, state: 'na' } : { supported: true, ...recAuto.view() }));
ipcMain.handle('rec:retry', () => recAuto.retry());

// ---------------------------------------------------------------- screenshots
ipcMain.handle('shots:list', () => shots.list());
ipcMain.handle('shots:copy', (e, file) => shots.copy(file));
ipcMain.handle('shots:reveal', (e, file, kind) => shots.reveal(file, kind === 'clip' ? 'clip' : 'shot'));
ipcMain.handle('shots:remove', (e, file, kind) => shots.remove(file, kind === 'clip' ? 'clip' : 'shot'));
// the overlay's gallery
ipcMain.handle('ov:gallery', () => shots.list().slice(0, 60));
ipcMain.on('ov:reveal', (e, file, kind) => { hideOverlay(); shots.reveal(file, kind === 'clip' ? 'clip' : 'shot'); });

// ---------------------------------------------------------------- trimming clips, sending to Discord (clipsend.js)
// The webhooks are secrets: encrypted in webhooks.dat, the pages only get them masked, adding / changing / removing
// one only from the launcher's own page. Trimming and sending also from the Alt+X overlay's gallery.
const clipTools = new ClipTools({ ffmpeg: recorder.ffmpegPath, log });
const destStore = new DestStore({ file: path.join(app.getPath('userData'), 'webhooks.dat'), safe: require('electron').safeStorage });
const clipJobs = new ClipJobs({
  tools: clipTools,
  store: destStore,
  request: opts => require('electron').net.request(opts),
  fileIn: (name, kind) => shots.fileIn(name, kind),
  clipsDir: () => path.join(dirs().gameDir, 'recordings'),
  tempDir: () => app.getPath('temp'),
  copyText: text => clipboard.writeText(text),
  log,
  /** A screenshot too big for the channel: a JPEG of it, smaller until it fits (null: it does not). */
  shrinkImage(full, limit) {
    let img = require('electron').nativeImage.createFromPath(full);
    for (let i = 0; i < 6 && !img.isEmpty(); i++) {
      const buf = img.toJPEG(i ? 82 : 90);
      if (buf.length <= limit) return buf;
      img = img.resize({ width: Math.max(320, Math.round(img.getSize().width * 0.75)), quality: 'good' });
    }
    return null;
  },
});
const fromLauncher = e => !!win && !win.isDestroyed() && e.sender === win.webContents;
const fromPages = e => fromLauncher(e) || (!!overlay && !overlay.isDestroyed() && e.sender === overlay.webContents);
const str = (v, n) => String(v == null ? '' : v).slice(0, n);
/** The job's progress to the page that started it. */
const jobProgress = (e, job) => p => { if (!e.sender.isDestroyed()) e.sender.send('cedit:job', { job, ...p }); };
ipcMain.handle('cedit:trim', (e, job, file, start, end, mode) => {
  if (!fromPages(e)) return null;
  return clipJobs.trim(str(job, 24), str(file, 260), Number(start), Number(end), mode === 'exact' ? 'exact' : 'copy', jobProgress(e, str(job, 24)));
});
ipcMain.handle('cedit:send', (e, job, o) => {
  if (!fromPages(e) || !o || typeof o !== 'object') return null;
  const clean = {
    dest: str(o.dest, 32), kind: o.kind === 'shot' ? 'shot' : 'clip', file: str(o.file, 260),
    start: Number(o.start), end: Number(o.end), mode: o.mode === 'exact' ? 'exact' : 'copy',
    message: str(o.message, 2000), compress: !!o.compress, copyLink: !!o.copyLink,
  };
  return clipJobs.send(str(job, 24), clean, jobProgress(e, str(job, 24)));
});
ipcMain.handle('cedit:cancel', (e, job) => { if (fromPages(e)) clipJobs.cancel(str(job, 24)); });
ipcMain.handle('dest:list', e => (fromPages(e) ? destStore.publicList() : []));
ipcMain.handle('dest:add', (e, name, url, limitMb) => {
  if (!fromLauncher(e)) return null;
  const d = destStore.add(str(name, 80), str(url, 400), Number(limitMb));
  return { id: d.id };
});
ipcMain.handle('dest:update', (e, id, patch) => {
  if (!fromLauncher(e) || !patch || typeof patch !== 'object') return null;
  destStore.update(str(id, 32), { ...('name' in patch ? { name: str(patch.name, 80) } : {}), ...('limitMb' in patch ? { limitMb: Number(patch.limitMb) } : {}) });
  return true;
});
ipcMain.handle('dest:remove', (e, id) => { if (fromLauncher(e)) destStore.remove(str(id, 32)); });
/** The send dialog's and trim bar's choices (the only settings the pages share with the overlay). */
const ceChoices = () => { const st = settings.get(); return { trimMode: st.trimMode === 'exact' ? 'exact' : 'copy', sendCopyLink: st.sendCopyLink !== false, sendLastDest: str(st.sendLastDest, 32) }; };
ipcMain.handle('cedit:choices', e => (fromPages(e) ? ceChoices() : null));
ipcMain.handle('cedit:setChoices', (e, p) => {
  if (!fromPages(e) || !p || typeof p !== 'object') return null;
  const patch = {};
  if ('trimMode' in p) patch.trimMode = p.trimMode === 'exact' ? 'exact' : 'copy';
  if ('sendCopyLink' in p) patch.sendCopyLink = !!p.sendCopyLink;
  if ('sendLastDest' in p) patch.sendLastDest = str(p.sendLastDest, 32);
  settings.set(patch);
  return ceChoices();
});
ipcMain.handle('dest:test', (e, id) => (fromLauncher(e) ? clipJobs.test(str(id, 32)) : null));

// ---------------------------------------------------------------- accounts
function publicAccount(a) {
  return { type: a.type, name: a.name, uuid: a.uuid };
}
ipcMain.handle('accounts:list', () => ({ list: accounts.list().map(publicAccount), selected: settings.get().selected }));
ipcMain.handle('accounts:select', (e, uuid) => {
  return selectAccount(uuid);
});
/** Every change of the selected account goes here: VC's room and session belong to the account they were made with. */
function selectAccount(uuid) {
  const before = settings.get().selected;
  const r = settings.set({ selected: uuid });
  if (before !== uuid) vc.accountChanged();
  return r;
}
ipcMain.handle('accounts:remove', (e, uuid) => {
  accounts.remove(uuid);
  if (settings.get().selected === uuid) selectAccount((accounts.list()[0] || {}).uuid || '');
});
ipcMain.handle('accounts:offline', (e, name) => {
  if (!/^[A-Za-z0-9_]{3,16}$/.test(name || '')) throw new Error('名前は英数字と _ の3〜16文字にしてください');
  const acc = auth.offline(name);
  accounts.upsert(acc);
  selectAccount(acc.uuid);
  return publicAccount(acc);
});
ipcMain.handle('accounts:msaStart', async () => {
  // every sign-in has its own number: closing the dialog cancels it, and an older one that is still waiting for its
  // next poll can never come back to life when the next sign-in starts
  const id = ++loginId;
  msaPending = null;
  const dc = await auth.startDeviceCode();
  if (id !== loginId) throw new Error('キャンセルしました');   // the dialog was closed meanwhile
  // the code goes to the clipboard right away: the page that opens only has to have it pasted
  let copied = false;
  try { clipboard.writeText(String(dc.user_code)); copied = true; } catch { /* no clipboard */ }
  msaPending = { code: dc.user_code, url: dc.verification_uri };
  shell.openExternal(dc.verification_uri);
  // finish in the background and tell the page when done
  auth.pollDeviceCode(dc, () => id !== loginId).then(acc => {
    if (id !== loginId) return;   // cancelled while Microsoft finished the login: the account is not added
    msaPending = null;
    accounts.upsert(acc);
    selectAccount(acc.uuid);
    send('accounts:msaDone', { ok: true, account: publicAccount(acc) });
  }).catch(err => {
    if (id !== loginId) return;   // cancelled (the dialog was closed) or replaced by a newer sign-in: nothing to say
    msaPending = null;
    send('accounts:msaDone', { ok: false, error: err.message });
  });
  return { code: dc.user_code, url: dc.verification_uri, copied };
});
ipcMain.handle('accounts:msaCancel', () => { loginId++; msaPending = null; });
/** A sign-in that waits for its code (the page was reloaded meanwhile): { code, url } or null. */
ipcMain.handle('accounts:msaPending', () => msaPending);
/** The "コピー" button next to the sign-in code. Only the launcher's own page, only short text. */
ipcMain.handle('clip:write', (e, text) => {
  if (!win || e.sender !== win.webContents || typeof text !== 'string' || text.length > 200) return false;
  clipboard.writeText(text);
  return true;
});
// ---------------------------------------------------------------- own themes (renderer/theme-custom.js)
/** A background picture for a theme: copied into the launcher's own folder as a new JPEG (themebg.js). */
ipcMain.handle('theme:pickImage', e => (win && e.sender === win.webContents ? themebg.pick(win) : null));
/** The pictures still used by a saved theme; the others are deleted. */
ipcMain.handle('theme:gcImages', (e, keep) => (win && e.sender === win.webContents ? themebg.gc(keep) : false));
/** A theme share code to the clipboard (longer than clip:write allows, but only that exact form). */
ipcMain.handle('theme:copyCode', (e, code) => {
  if (!win || e.sender !== win.webContents || typeof code !== 'string' || !/^FZT1:[A-Za-z0-9_-]{1,8000}$/.test(code)) return false;
  clipboard.writeText(code);
  return true;
});

// ---------------------------------------------------------------- skins
/** The selected Microsoft account with a fresh Minecraft token (skins can only be changed for those). */
async function msaAccount() {
  const s = settings.get();
  let acc = accounts.list().find(a => a.uuid === s.selected) || accounts.list()[0];
  if (!acc) throw new Error('先にアカウントを追加してください');
  if (acc.type !== 'msa') throw new Error('オフラインアカウントのスキンは変えられません（Microsoft アカウントだけです）');
  if (!acc.expiresAt || acc.expiresAt < Date.now() + 60000) {
    // the home screen and the skins page may both ask at once: refresh the token only once
    const uuid = acc.uuid;
    if (!msaRefreshing.has(uuid)) {
      msaRefreshing.set(uuid, auth.refresh(acc).then(fresh => { accounts.upsert(fresh); return fresh; })
        .finally(() => msaRefreshing.delete(uuid)));
    }
    acc = await msaRefreshing.get(uuid);
  }
  return acc;
}
const msaRefreshing = new Map();   // uuid -> refresh in progress
const skinName = n => String(n || '').replace(/\.png$/i, '').slice(0, 32);
ipcMain.handle('skins:list', () => skins.list());
ipcMain.handle('skins:current', async () => skins.current((await msaAccount()).accessToken));
ipcMain.handle('skins:addFile', async (e, variant) => {
  const { dialog } = require('electron');
  const r = await dialog.showOpenDialog(win, { properties: ['openFile', 'multiSelections'], filters: [{ name: 'Skin (.png)', extensions: ['png'] }] });
  if (r.canceled) return [];
  const added = [];
  for (const f of r.filePaths) added.push(skins.add(fs.readFileSync(f), skinName(path.basename(f)), variant));
  return added;
});
ipcMain.handle('skins:addData', (e, base64, name, variant) => skins.add(Buffer.from(String(base64), 'base64'), skinName(name), variant));
ipcMain.handle('skins:addPlayer', (e, name) => skins.addFromPlayer(String(name || '').trim()));
ipcMain.handle('skins:update', (e, id, patch) => skins.update(id, { name: patch && patch.name, variant: patch && patch.variant }));
ipcMain.handle('skins:remove', (e, id) => skins.remove(id));
ipcMain.handle('skins:apply', async (e, id, variant) => {
  const acc = await msaAccount();
  try { return await skins.apply(acc.accessToken, id, variant); } finally { skins.forgetFace(acc.uuid); }
});
ipcMain.handle('skins:reset', async () => {
  const acc = await msaAccount();
  try { return await skins.reset(acc.accessToken); } finally { skins.forgetFace(acc.uuid); }
});
ipcMain.handle('skins:of', (e, uuid) => skins.skinOf(uuid));
ipcMain.handle('skins:cape', async (e, id) => skins.cape((await msaAccount()).accessToken, id || null));

// ---------------------------------------------------------------- FzClient VC (voice chat in rooms)
// The rooms and requests: src/core/vc.js (the server). The voice: a hidden window (renderer/voice/voice.js) while in
// a room. The launcher's VC page and the game's VC screen (1.8.9, over the link) both show the same state and
// send the same actions.
const vc = new VcClient({ account: vcAccount, log });
let voiceWin = null, voiceReady = false, voiceQueue = [];
let vcTalking = [], vcPeerStates = {}, vcPtt = false, vcGameOpen = false, vcGameHadRoom = false, hudHadRoom = false;
let vcTalkOn = false;
let vcTesting = false;  // the VC page's mic test: the voice window is open for it (also without a room)   // "toggle": the microphone switched on with the game key (off again with the next press)

async function vcAccount() {
  const s = settings.get();
  const acc = accounts.list().find(a => a.uuid === s.selected) || accounts.list()[0];
  if (!acc) throw new Error('先にアカウントを追加してください');
  if (acc.type !== 'msa') throw new Error('VC は Microsoft アカウントだけで使えます');
  return msaAccount();
}

/** Push-to-talk and toggle need the game's key (FzClient, 1.8.9): other versions send when you speak. */
function vcMode() {
  const m = settings.get().vcMode;
  return (m === 'ptt' || m === 'toggle') && !otherVersion() ? m : 'voice';
}

/** Whether the key says "send" now: held (push to talk) or switched on (toggle). */
function vcKeySends() {
  const m = vcMode();
  return m === 'toggle' ? vcTalkOn : m === 'ptt' ? vcPtt : false;
}

function vcConfig() {
  const s = settings.get();
  return {
    // the voice window knows two ways: by the key (push to talk and toggle alike) or by the voice
    mode: vcMode() === 'voice' ? 'voice' : 'ptt', mic: String(s.vcMic || ''), speaker: String(s.vcSpeaker || ''),
    threshold: Math.max(0, Math.min(100, Number(s.vcThreshold) || 0)), muted: !!s.vcMuted, ptt: vcKeySends(),
    ...vcAudio(s),
    volumes: s.vcVolumes || {}, mutes: s.vcMutes || {},
  };
}

/** What the microphone does, from the input profile: { noise: ai|standard|off, echo, agc, autoSens }. */
function vcAudio(s) {
  const p = s.vcProfile;
  if (p === 'studio') return { noise: 'off', echo: false, agc: false, autoSens: false };
  if (p === 'custom') {
    return {
      noise: ['ai', 'standard', 'off'].includes(s.vcNoise) ? s.vcNoise : 'ai',
      echo: s.vcEcho !== false, agc: s.vcAgc !== false, autoSens: s.vcAutoSens !== false,
    };
  }
  return { noise: 'ai', echo: true, agc: true, autoSens: true };   // isolation (the default)
}

/** Everything the VC page / screen shows. */
function vcState() {
  const s = settings.get();
  const peers = {};
  for (const m of (vc.room ? vc.room.members : [])) {
    peers[m.uuid] = {
      state: vcPeerStates[m.uuid] || (vc.me && m.uuid === vc.me.uuid ? 'self' : 'connecting'),
      mute: !!(s.vcMutes || {})[m.uuid], volume: (s.vcVolumes || {})[m.uuid] != null ? s.vcVolumes[m.uuid] : 100,
    };
  }
  return { ...vc.state(), mode: vcMode(), talkOn: vcTalkOn, testing: vcTesting,
    profile: ['isolation', 'studio', 'custom'].includes(s.vcProfile) ? s.vcProfile : 'isolation', audio: vcAudio(s),
    custom: { noise: ['ai', 'standard', 'off'].includes(s.vcNoise) ? s.vcNoise : 'ai', echo: s.vcEcho !== false, agc: s.vcAgc !== false, autoSens: s.vcAutoSens !== false }, muted: !!s.vcMuted, talking: vcTalking, peers, other: !!otherVersion() };
}

function pushVc() {
  const st = vcState();
  send('vc:state', st);
  if (overlayVisible()) overlay.webContents.send('ov:vc', st);
  if (st.room || hudHadRoom) { hudHadRoom = !!st.room; updateHud(); }
  // the game: while its VC screen is open, and while in a room (its HUD shows who is talking)
  // (and once more after leaving, so its HUD clears)
  const toGame = vcGameOpen || !!st.room || vcGameHadRoom;
  vcGameHadRoom = !!st.room;
  if (toGame && play && play.link.connected) play.link.send({ t: 'vc', ...st });
}

function voiceSend(channel, data) {
  if (!voiceWin || voiceWin.isDestroyed()) return;
  if (!voiceReady) { voiceQueue.push([channel, data]); return; }
  voiceWin.webContents.send(channel, data);
}

function voiceWindow() {
  if (voiceWin && !voiceWin.isDestroyed()) return voiceWin;
  voiceReady = false;
  voiceQueue = [];
  voiceWin = new BrowserWindow({
    show: false, width: 200, height: 100, skipTaskbar: true,
    webPreferences: {
      preload: path.join(__dirname, 'src', 'voice', 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true,
      backgroundThrottling: false,   // hidden all the time: it must keep running at full speed
      autoplayPolicy: 'no-user-gesture-required',   // nobody ever clicks in it: its sound must play anyway
    },
  });
  voiceWin.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  voiceWin.webContents.on('will-navigate', e => e.preventDefault());
  voiceWin.webContents.once('did-finish-load', () => {
    voiceReady = true;
    voiceWin.webContents.send('vc:cfg', vcConfig());
    for (const [c, d] of voiceQueue) voiceWin.webContents.send(c, d);
    voiceQueue = [];
  });
  voiceWin.on('closed', () => { voiceWin = null; voiceReady = false; });
  voiceWin.loadFile(path.join(__dirname, 'renderer', 'voice', 'voice.html'));
  return voiceWin;
}

function closeVoice() {
  if (voiceWin && !voiceWin.isDestroyed()) voiceWin.destroy();
  voiceWin = null;
  voiceReady = false;
  voiceQueue = [];
}

function vcPeers(room) {
  voiceSend('vc:peers', { me: vc.me, members: room ? room.members : [] });
}

/** A line in the game's chat, else a Windows notification when the launcher is not in front. */
function vcNotify(text, arg = '') {
  if (play && play.link.connected) { play.link.send({ t: 'chat', text, arg }); return; }
  if (win && !win.isDestroyed() && win.isFocused()) { send('vc:notice', { text, arg }); return; }   // a toast on whatever page
  try { new Notification({ title: 'FzClient VC', body: (uiLang() === 'en' ? vcEn(text) : text) + arg }).show(); } catch { /* none */ }
}
const VC_EN = {
  'VC: 参加の申請:': 'VC: join request:',
  'VC: 部屋に入りました:': 'VC: joined the room:',
  'VC: 参加の申請が断られました': 'VC: your join request was declined',
  'VC: 部屋が閉じられました': 'VC: the room was closed',
};
const vcEn = t => VC_EN[t] || t;

vc.on('state', pushVc);
vc.on('room', room => {
  vcTalking = [];
  vcPeerStates = {};
  vcTalkOn = false;
  // VC turned off: a mic test still running stops too (the page that started it may have been reloaded)
  if (!room && vcTesting && !settings.get().vcEnabled) vcTesting = false;
  if (room) { voiceWindow(); vcPeers(room); } else if (vcTesting) vcPeers(null); else closeVoice();
  pushVc();
});
vc.on('members', vcPeers);
vc.on('signal', s => voiceSend('vc:signal', s));
vc.on('requested', q => vcNotify('VC: 参加の申請:', ' ' + q.name));
vc.on('approved', room => vcNotify('VC: 部屋に入りました:', ' ' + room.title));
vc.on('denied', () => vcNotify('VC: 参加の申請が断られました'));
vc.on('closed', () => vcNotify('VC: 部屋が閉じられました'));
vc.setEnabled(!!settings.get().vcEnabled);

const fromVoice = e => voiceWin && !voiceWin.isDestroyed() && e.sender === voiceWin.webContents;
/** The noise suppressor for the voice window (its sandboxed page can not read files): worklet code + wasm. */
ipcMain.handle('vc:noiseFiles', (e, simd) => {
  if (!fromVoice(e)) return null;
  const dir = path.join(__dirname, 'renderer', 'voice', 'vendor');
  return {
    worklet: fs.readFileSync(path.join(dir, 'rnnoise-worklet.js'), 'utf8'),
    wasm: fs.readFileSync(path.join(dir, simd ? 'rnnoise_simd.wasm' : 'rnnoise.wasm')),
  };
});
ipcMain.on('vc:out', (e, to, kind, body) => {
  if (!fromVoice(e) || !['offer', 'answer', 'bye'].includes(kind) || String(body).length > 16000) return;
  vc.signal(to, kind, body);
});
ipcMain.on('vc:talking', (e, list) => {
  if (!fromVoice(e)) return;
  vcTalking = Array.isArray(list) ? list.slice(0, 8).map(String) : [];
  pushVc();
});
ipcMain.on('vc:peerstate', (e, map) => {
  if (!fromVoice(e)) return;
  vcPeerStates = map && typeof map === 'object' ? map : {};
  pushVc();
});
ipcMain.on('vc:level', (e, n, sending, thr) => { if (fromVoice(e)) send('vc:level', { level: Number(n) || 0, sending: !!sending, thr: Number(thr) || 0 }); });
ipcMain.on('vc:error', (e, text) => {
  if (!fromVoice(e)) return;
  vc.voiceError(String(text || '').slice(0, 200));   // (its 'state' event pushes it)
});

/** The settings the voice window needs changed: send them along (and to whoever shows the state). */
function vcConfigChanged() {
  voiceSend('vc:cfg', vcConfig());
  pushVc();
}

/** One action from the page or the game. Errors stay in the state (shown in red) and are thrown to the page. */
function vcAction(a, m) {
  switch (a) {
    case 'enable': {
      const on = !!m.on;
      settings.set({ vcEnabled: on });
      vc.setEnabled(on);
      if (!on && vcTesting && !vc.room) { vcTesting = false; closeVoice(); pushVc(); }
      if (on && (vcGameOpen || m.list)) vc.listRooms();
      return Promise.resolve(vcState());
    }
    case 'create': return vc.create(m.title, m.public);
    case 'join': return vc.join(m.code);
    case 'request': return vc.ask(m.room);
    case 'cancel': return vc.cancel();
    case 'answer': return vc.answer(String(m.uuid), !!m.ok);
    case 'kick': return vc.kick(String(m.uuid));
    case 'leave': return vc.leave();
    case 'rooms': return vc.listRooms();
    case 'test': {
      // the test goes through the voice window: the same profile, noise removal and sensitivity as in a call
      vcTesting = !!m.on;
      if (vcTesting) { voiceWindow(); voiceSend('vc:test', true); } else if (vc.room) voiceSend('vc:test', false); else closeVoice();
      pushVc();
      return Promise.resolve();
    }
    case 'mute': settings.set({ vcMuted: !!m.on }); vcConfigChanged(); return Promise.resolve();
    case 'peer': {
      const uuid = String(m.uuid || '');
      if (!/^[0-9a-f]{32}$/.test(uuid)) return Promise.reject(new Error('bad uuid'));
      const s = settings.get();
      const mutes = { ...(s.vcMutes || {}) }, volumes = { ...(s.vcVolumes || {}) };
      if (typeof m.mute === 'boolean') { if (m.mute) mutes[uuid] = true; else delete mutes[uuid]; }
      if (m.volume != null) volumes[uuid] = Math.max(0, Math.min(200, Math.round(Number(m.volume) || 0)));
      settings.set({ vcMutes: mutes, vcVolumes: volumes });
      vcConfigChanged();
      return Promise.resolve();
    }
    case 'settings': {
      const patch = {};
      if (m.mode === 'ptt' || m.mode === 'voice' || m.mode === 'toggle') { patch.vcMode = m.mode; vcTalkOn = false; }
      if (typeof m.mic === 'string') patch.vcMic = m.mic.slice(0, 200);
      if (typeof m.speaker === 'string') patch.vcSpeaker = m.speaker.slice(0, 200);
      if (m.threshold != null) patch.vcThreshold = Math.max(0, Math.min(100, Math.round(Number(m.threshold) || 0)));
      if (['isolation', 'studio', 'custom'].includes(m.profile)) patch.vcProfile = m.profile;
      if (['ai', 'standard', 'off'].includes(m.noise)) patch.vcNoise = m.noise;
      if (typeof m.echo === 'boolean') patch.vcEcho = m.echo;
      if (typeof m.agc === 'boolean') patch.vcAgc = m.agc;
      if (typeof m.autoSens === 'boolean') patch.vcAutoSens = m.autoSens;
      settings.set(patch);
      vcConfigChanged();
      return Promise.resolve();
    }
    default: return Promise.reject(new Error('bad action'));
  }
}

ipcMain.handle('vc:get', () => vcState());
ipcMain.handle('vc:act', (e, a, m) => vcAction(String(a), m && typeof m === 'object' ? m : {}).then(() => vcState()));

/** From the game's VC screen (feature/LauncherLink.java). */
function gameVc(m) {
  const a = String(m.a || '');
  if (a === 'open') {
    vcGameOpen = true;
    if (vc.enabled && !vc.room) vc.listRooms();
    pushVc();
    return;
  }
  if (a === 'close') { vcGameOpen = false; return; }
  if (a === 'test') return;
  vcAction(a, m).then(pushVc, () => pushVc());   // the error is in the state
}

function vcPttKey(down) {
  if (vcPtt === !!down) return;
  vcPtt = !!down;
  // toggle: each press switches (letting go, or a screen opening in the game, changes nothing); only in a room
  if (vcPtt && vcMode() === 'toggle' && vc.room) {
    vcTalkOn = !vcTalkOn;
    if (play && play.link.connected) play.link.send({ t: 'chat', text: vcTalkOn ? 'VC: マイク オン' : 'VC: マイク オフ', arg: '' });
    pushVc();
  }
  voiceSend('vc:ptt', vcKeySends());
}

// ---------------------------------------------------------------- Discord link (same as /fzlink in the game)
ipcMain.handle('discord:link', async (e, code) => {
  const acc = await msaAccount();
  const r = await discordLink.link(acc, code);
  if (r && r.ok) dcLinked.set(acc.uuid, { linked: true, at: Date.now() });
  return { ...r, name: acc.name };
});
ipcMain.handle('discord:unlink', async () => {
  const acc = await msaAccount();
  const r = await discordLink.unlink(acc);
  if (r && r.ok) dcLinked.set(acc.uuid, { linked: false, at: Date.now() });
  return { ...r, name: acc.name };
});
// "linked already?" for the dialog: one Mojang join per account every 10 minutes at most
const dcLinked = new Map();
ipcMain.handle('discord:status', async () => {
  const acc = await msaAccount();
  const c = dcLinked.get(acc.uuid);
  if (c && Date.now() - c.at < 10 * 60 * 1000) return { linked: c.linked, uuid: acc.uuid };
  const r = await discordLink.status(acc);
  if (typeof r.linked === 'boolean') dcLinked.set(acc.uuid, { linked: r.linked, at: Date.now() });
  return { ...r, uuid: acc.uuid };
});

// ---------------------------------------------------------------- PC optimisation
function optJava() {
  optimize.setJavaPath(new Game(dirs(), log).javaExe());
}
// the tweaks are Windows settings (PowerShell, registry, NVIDIA): none of them exist on a Mac
const notOnMac = () => { if (MAC) throw new Error('Mac では使えません（Windows の設定です）'); };
ipcMain.handle('opt:status', async () => { notOnMac(); optJava(); return optimize.status(settings.get()); });
ipcMain.handle('opt:recommended', (e, nvidia) => optimize.recommended(!!nvidia));
ipcMain.handle('opt:change', async (e, want) => {
  notOnMac();
  if (running) throw new Error('Minecraft を閉じてから変更してください');
  optJava();
  const clean = {};
  for (const id of optimize.TWEAK_IDS) if (want && id in want) clean[id] = !!want[id];
  const r = await optimize.change(clean, settings.get());
  if (Object.keys(r.settings).length) settings.set(r.settings);
  log('[optimize] ' + JSON.stringify({ want: clean, done: r.done, errors: r.errors }));
  if (r.log) log('[optimize] script output:\n' + r.log.slice(0, 4000));
  log('[optimize] state after:\n' + optimize.lastState().slice(0, 3000));
  return { done: r.done, errors: r.errors };
});
ipcMain.handle('opt:flushDns', () => { notOnMac(); return optimize.flushDns(); });
ipcMain.handle('opt:debug', () => { notOnMac(); return optimize.debugInfo(); });
ipcMain.handle('opt:measure', (e, seconds) => {
  notOnMac();
  if (!running) throw new Error('先にゲームを起動してください');
  return optimize.measure(Math.max(5, Math.min(60, seconds | 0 || 20)));
});

// ---------------------------------------------------------------- log window ("ログを見る")
// A window of its own (renderer/logs) with the game's output as it comes, the last run's output, latest.log and the
// newest crash report. Lines are masked in logview.js before they get here, and sent in batches every 150 ms.
const gameOut = new logview.GameOutput();
let logWin = null, logReady = false, logWant = 'game', logTimer = null;
let logShown = 'game';   // the source the window shows now (kept when it reloads for another language)
let lastExit = null;   // { code, crash, stopped, hint } of the game that ended last (this launcher session)
let lastFail = null;   // why the last press of Play failed before the game started (cleared by the next one)
const LOG_SOURCES = ['game', 'latest', 'crash'];
/** each theme's background (style.css --bg), so the window does not flash dark in the white theme */
const THEME_BG = { dark: '#0b1416', white: '#eef2f6', casual: '#1e1830', neon: '#04070a', sakura: '#2a1620', ocean: '#071823', midnight: '#0b0918' };
const gameOutputFile = () => path.join(app.getPath('userData'), 'game-output.log');

function sendLog(channel, data) {
  if (logWin && !logWin.isDestroyed() && logReady) logWin.webContents.send(channel, data);
}

function flushLog() {
  const batch = gameOut.take();
  if (batch) sendLog('logwin:lines', batch);
}

function openLogWindow(source) {
  const want = LOG_SOURCES.includes(source) ? source : 'game';
  if (logWin && !logWin.isDestroyed()) {
    if (logWin.isMinimized()) logWin.restore();
    logWin.show();
    logWin.focus();
    if (logReady) sendLog('logwin:show', want); else logWant = want;
    return;
  }
  const theme = settings.get().launcherTheme || 'dark';
  logWant = want;
  logReady = false;
  logWin = new BrowserWindow({
    width: 960, height: 660, minWidth: 620, minHeight: 380,
    // the same title bar as the launcher: the Mac's own buttons top left, Windows' drawn in the page
    ...(MAC ? { titleBarStyle: 'hiddenInset', trafficLightPosition: { x: 12, y: 13 } } : { frame: false }),
    backgroundColor: THEME_BG[theme] || THEME_BG.dark, show: false, title: uiLang() === 'en' ? 'FzClient Logs' : 'FzClient ログ',
    icon: path.join(__dirname, 'renderer', 'assets', 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'src', 'logs', 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true },
  });
  logWin.setMenuBarVisibility(false);
  logWin.loadFile(path.join(__dirname, 'renderer', 'logs', 'logs.html'));
  logWin.once('ready-to-show', () => { if (logWin && !logWin.isDestroyed()) logWin.show(); });
  // a reload (language changed): it comes back on the same tab
  logWin.webContents.on('did-start-loading', () => { if (logReady) logWant = logShown; logReady = false; });
  logWin.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  logWin.webContents.on('will-navigate', e => e.preventDefault());
  logWin.on('closed', () => {
    logWin = null;
    logReady = false;
    gameOut.collect = false;
    gameOut.take();
    if (logTimer) { clearInterval(logTimer); logTimer = null; }
  });
  gameOut.collect = true;
  if (!logTimer) logTimer = setInterval(flushLog, 150);
}

const fromLog = e => !!(logWin && !logWin.isDestroyed() && e.sender === logWin.webContents);

ipcMain.handle('logwin:open', (e, source) => openLogWindow(String(source || '')));
ipcMain.on('logwin:win', (e, action) => {
  if (!fromLog(e)) return;
  if (action === 'min') logWin.minimize();
  else if (action === 'max') { if (logWin.isMaximized()) logWin.unmaximize(); else logWin.maximize(); }
  else if (action === 'close') logWin.close();
});
ipcMain.handle('logwin:init', e => {
  if (!fromLog(e)) throw new Error('not the log window');
  logReady = true;
  const want = logWant;
  logWant = 'game';
  return { lang: uiLang(), theme: settings.get().launcherTheme || 'dark', want, running: !!running, lastExit };
});
/** One source as { source, lines, run, total, running, file, mtime, cut, missing } (only masked text). */
ipcMain.handle('logwin:load', async (e, source) => {
  if (!fromLog(e)) throw new Error('not the log window');
  if (LOG_SOURCES.includes(source)) logShown = source;
  const gameDir = runDir || playDir();
  const fromFile = async (file, name) => {
    try {
      const r = await logview.readTail(file, gameOut.secrets);   // the last start's exact secrets too
      return { source, lines: r.lines, cut: r.cut, mtime: r.mtime, file: name, run: -1, total: r.lines.length, running: !!running };
    } catch {
      return { source, lines: [], missing: true, file: name, run: -1, total: 0, running: !!running };
    }
  };
  if (source === 'latest') return fromFile(path.join(gameDir, 'logs', 'latest.log'), 'latest.log');
  if (source === 'crash') {
    const c = logview.newestCrash(gameDir);
    return c ? fromFile(c.file, c.name) : { source, lines: [], missing: true, file: '', run: -1, total: 0, running: !!running };
  }
  // the game's output: this session's (live while it runs), else the last run's file
  if (gameOut.run > 0) return { source: 'game', file: '', ...gameOut.snapshot() };
  const r = await fromFile(gameOutputFile(), 'game-output.log');
  return { ...r, source: 'game', run: 0, last: true };
});
ipcMain.handle('logwin:copy', (e, text) => {
  if (!fromLog(e) || typeof text !== 'string') return false;
  clipboard.writeText(text.slice(0, 64 * 1024 * 1024));
  return true;
});
ipcMain.handle('logwin:folder', (e, source) => {
  if (!fromLog(e)) return;
  const gameDir = runDir || playDir();
  const reveal = (file, dir) => {
    if (file && fs.existsSync(file)) shell.showItemInFolder(file);
    else shell.openPath(fs.existsSync(dir) ? dir : gameDir);
  };
  if (source === 'latest') reveal(path.join(gameDir, 'logs', 'latest.log'), path.join(gameDir, 'logs'));
  else if (source === 'crash') { const c = logview.newestCrash(gameDir); reveal(c && c.file, path.join(gameDir, 'crash-reports')); }
  else reveal(gameOutputFile(), app.getPath('userData'));
});

// ---------------------------------------------------------------- play
/**
 * A download or the connection failing while the game is prepared ("HTTP 404: https://...", "net::ERR_..."): the
 * home screen says so in plain words. The exact error stays in launcher.log and the log window.
 */
function friendlyLaunchError(e, stage) {
  const msg = String((e && e.message) || e || '');
  if (!/^HTTP \d{3}\b|net::ERR_|checksum mismatch|download failed|fetch failed|getaddrinfo|ENOTFOUND|ECONNRESET|ECONNREFUSED|ETIMEDOUT|EAI_AGAIN|socket hang up/i.test(msg)) return e;
  return new Error(stage === 'ログイン中' ? 'ログインできませんでした。インターネット接続を確認してね'
    : 'ダウンロードに失敗しました。インターネット接続を確認してね');
}

/** game:progress, kept for a page that is reloaded while the game is being prepared. */
function sendProgress(p) {
  launchStage = p;
  send('game:progress', p);
}

ipcMain.handle('game:launch', async () => {
  if (launching) throw new Error('もう起動しています');
  const run = gameOut.run;
  applyOfWant();   // an OptiFine switch still waiting (the jar was busy): before the game reads mods/
  launching = true;
  launchStage = null;
  lastFail = null;
  try {
    return await launchGame();
  } catch (e) {
    log('[error] ' + (e && e.stack || e));
    const shown = friendlyLaunchError(e, launchStage && launchStage.stage);
    // it failed before the game was started (no account, sign-in, update check...): the home screen's "ログを見る"
    // then shows why instead of the run before (not when a game is already running: its output stays)
    if (!running && gameOut.run === run) {
      gameOut.start([]);
      gameOut.line('[launcher] could not start: ' + ((e && e.message) || e));
      gameOut.end();
      lastExit = null;
      flushLog();
      sendLog('logwin:state', { running: false });
    }
    // a page reloaded while this was going on is not waiting for this call: it hears it here
    if (!running) {
      lastFail = shown.message || String(shown);   // and one reloaded later still shows "起動できませんでした"
      send('game:state', { running: false, failed: lastFail });
    }
    throw shown;
  } finally {
    launching = false;
    launchStage = null;
    if (!running) applyOfWant();   // the game never started: an OptiFine switch made meanwhile is done now
  }
});

/** Running / being prepared / how the last game ended, for a page that was reloaded (language change, Ctrl+R). */
ipcMain.handle('game:status', () => ({
  running: !!running, launching: launching && !running, progress: launching && !running ? launchStage : null, lastExit,
  failed: !running && !launching ? lastFail : null,
}));

/**
 * A guess at why the game crashed, from its crash report (or its last output), only when it is quite clear.
 * Returns the Japanese hint (the page translates it) or ''.
 */
function crashHint(text) {
  if (!text) return '';
  // what went wrong is at the top; the list of every mod and setting under it would match far too much
  const head = text.split(/-- System Details --|A detailed walkthrough of the error/)[0];
  // not the Java options (-XX:+HeapDumpOnOutOfMemoryError in the command line or an hs_err file is no sign of anything)
  const body = text.replace(/-XX:\S+/g, '');
  if (/OutOfMemoryError|GC overhead limit exceeded|insufficient memory for the Java Runtime|Out of Memory Error/i.test(body)) return 'メモリ不足かも。設定でメモリを増やすか、ほかのアプリを閉じてみてね';
  if (/DuplicateModsFoundException|Duplicate Mods? Found/i.test(head)) return '同じ MOD が 2 つ入っているかも';
  if (/MissingModsException/.test(head)) return '必要な MOD が足りないかも';
  if (/UnsupportedClassVersionError|compiled by a more recent version/i.test(head)) return '1.8.9 用ではない MOD が入っているかも';
  if (/\bat (?:net\.optifine\.|optifine\.|Config\.|Reflector(?:Method|Field|Class)?\.|CustomColors\.|shadersmod\.)/.test(head)) return 'OptiFine と合わない MOD があるかも';
  if (/EXCEPTION_ACCESS_VIOLATION/.test(body) && /\b(?:atio6axx|atioglxx|nvoglv(?:32|64)|ig\d+icd(?:32|64)|igxelpicd(?:32|64))\b/i.test(body)) return 'グラフィックドライバーを更新すると直るかも';
  return '';
}

function readStart(file, max) {
  try {
    const fd = fs.openSync(file, 'r');
    try {
      const buf = Buffer.alloc(max);
      const n = fs.readSync(fd, buf, 0, max, 0);
      return buf.subarray(0, n).toString('utf8');
    } finally { fs.closeSync(fd); }
  } catch { return ''; }
}

async function launchGame() {
  if (running) throw new Error('もう起動しています');
  if (installingVersion) throw new Error('バージョンのダウンロードが終わるまで待ってください');
  const s = settings.get();
  let acc = accounts.list().find(a => a.uuid === s.selected) || accounts.list()[0];
  if (!acc) throw new Error('先にアカウントを追加してください');
  if (acc.type === 'msa' && (!acc.expiresAt || acc.expiresAt < Date.now() + 60000)) {
    sendProgress({ stage: 'ログイン中', done: 0, total: 1 });
    acc = await auth.refresh(acc);
    accounts.upsert(acc);
  } else if (acc.type === 'msa') {
    // a name change (or a token Minecraft no longer accepts) is picked up here, not only once a day
    sendProgress({ stage: 'ログイン中', done: 0, total: 1 });
    const checked = await auth.verify(acc);
    if (checked !== acc) { acc = checked; accounts.upsert(acc); }
  }
  const other = otherVersion();
  if (!other) sendProgress({ stage: 'FzClient の更新を確認中', done: 0, total: 1 });
  const mod = other ? null : await updater.checkMod(bundledJar(), log, send);
  if (s.autoUpdateMods) {
    sendProgress({ stage: 'MOD を更新中', done: 0, total: 1 });
    try {
      const n = await updateMods(null);
      if (n) send('mods:autoUpdated', n);
    } catch (e) {
      log('[mods] auto update skipped: ' + e.message);   // offline etc.: play with what is there
    }
  }
  // the launch command and the Java lines go to the log window too (masked there, see logview.js)
  const gameLine = line => { log(line); if (/^\[(launch|java|mods)\]/.test(line)) gameOut.line('[launcher] ' + line); };
  // another version: vanilla + Fabric + performance mods in a folder of its own, none of FzClient's parts
  const game = other ? new ModernGame(dirs(), other, gameLine) : new Game(dirs(), gameLine);
  const gameDir = other ? game.gameDir : dirs().gameDir;
  runDir = gameDir;
  let lastSent = 0;
  // ffmpeg + helper for recording, when they are prepared (Windows, the switch on); never waited for
  const tools = MAC || other || s.recEnabled === false ? null : recorder.forLaunch();
  // the link to FzClient in the game (overlay keys, numbers, switches)
  const link = new Link(log);
  let linkProp = null;
  if (!other) { try { linkProp = await link.start(); } catch (e) { log('[link] ' + e.message); } }
  // the launch ticket: FzClient only runs when this launcher started the game (mod: boot/LaunchGuard.java)
  const ticket = other ? null : writeTicket();
  const output = gameLog();
  // the log window: a new run, with this start's secrets hidden wherever they show up
  gameOut.start([ticket, linkProp ? linkProp.split(':').pop() : '', acc.accessToken]);
  lastExit = null;
  // when the game last printed on its error output: a crash without a report says why there, just before it ends
  // (an error long before, then the game ended from the Task Manager, is no reason to open the log window)
  let lastErrAt = 0;
  let child;
  try {
    child = await game.launch({
      account: acc, memoryMb: gameMemMb(s.memoryMb), width: winDim(s.width, 640, 7680, 1280), height: winDim(s.height, 360, 4320, 720), fullscreen: s.fullscreen,
      jvmArgs: s.jvmArgs, bundledJar: mod && mod.jar, launcherVersion: app.getVersion(),
      optimizeJvm: !!s.optimizeJvm, jvmTuning: s.optimizeJvm ? optimize.jvmTuning(s.jvmArgs) : [], jvmExtras: [...(s.optimizeJvm ? optimize.jvmExtras() : []), ...(linkProp ? [linkProp] : []), ...(ticket ? ['-Dfzclient.ticket=' + ticket] : [])],
      highPriority: s.gamePriority === 'high',
      affinityMask: !MAC && s.gameX3d && optimize.cacheCores() ? optimize.cacheCores().mask : 0,
      onProgress: (stage, done, total, bytesDone, bytesTotal) => {
        const now = Date.now();
        if (now - lastSent < 80 && done < total) return; // don't flood the page
        lastSent = now;
        sendProgress({ stage, done, total, bytesDone, bytesTotal });
      },
      onLog: (text, stream) => { output.write(text); gameOut.write(text, stream); if (stream === 'err' && text.trim()) lastErrAt = Date.now(); },
    });
  } catch (e) {
    gameOut.line('[launcher] ' + ((e && e.message) || e));
    gameOut.end();
    flushLog();
    sendLog('logwin:state', { running: false });   // the window saw a new run start: it is not running after all
    output.end();
    removeTicket();
    link.close();
    throw e;
  }
  running = child;
  if (!other) startPlay(child, link, tools);   // the overlay, Alt+X and recording are FzClient's (1.8.9)
  else link.close();
  send('game:state', { running: true });
  sendLog('logwin:state', { running: true });
  child.on('exit', (code, signal) => {
    const stopped = !!child.fzStopped;   // "強制終了" / stop: not a crash
    if (code == null && signal) code = signal;   // ended by a signal (a Mac: SIGSEGV, SIGABRT...): shown like a code
    running = null;
    gameEndedAt = Date.now();
    setTimeout(applyOfWant, 1500);   // Windows lets go of the jars a moment after the game
    removeTicket();
    endPlay();
    output.end();
    log('[exit] ' + code);
    // a crash report written during this run: the home screen and the log window offer it
    const c = logview.newestCrash(gameDir);
    const crash = c && c.mtime >= gameOut.started - 2000 ? c.name : null;
    // a guess at the cause for the home screen (from the report, else the game's last lines), only when it went wrong
    const failed = !stopped && (!!crash || !!code);
    // the game's own lines only (the launcher's [launch] line has the Java options in it)
    const outHint = () => crashHint(gameOut.lines.slice(-300).filter(l => !l.startsWith('[launcher]')).join('\n'));
    const hint = failed ? (crash ? crashHint(readStart(c.file, 1024 * 1024)) : outHint()) : '';
    lastExit = { code, crash, stopped, hint, run: gameOut.run };
    // the game's last lines can still be on their way: the log ends once its output closes (or a moment later)
    let ended = false;
    const run = gameOut.run;
    const endLog = () => {
      if (ended || gameOut.run !== run) return;   // already done, or the next game has started
      ended = true;
      gameOut.end();
      gameOut.line('[launcher] the game ended (code ' + code + ')' + (crash ? ', crash report: ' + crash : ''));
      flushLog();
      sendLog('logwin:state', { running: false, code, crash });
      // no report: the last lines (now all here) can still tell why; the home screen gets the hint then
      if (failed && !crash && !hint && !running && !launching && lastExit && lastExit.run === run) {
        const late = outHint();
        if (late) {
          lastExit.hint = late;
          send('game:state', { running: false, code, crash: false, stopped, hint: late });
        }
      }
      // it crashed: the log window opens by itself, once, on the crash report (else the game's output when it
      // printed errors right before it ended with an error code). Not after "強制終了".
      const errNear = lastErrAt > 0 && Date.now() - lastErrAt < 15000;
      if (!stopped && !shuttingDown && (crash || (code && errNear))) openLogWindow(crash ? 'crash' : 'game');
    };
    child.once('close', endLog);
    setTimeout(endLog, 1500);
    send('game:state', { running: false, code, crash: !!crash, stopped, hint });
    if (win && !win.isDestroyed()) { win.show(); win.restore(); }
  });
  // hide the launcher once the game window is up (not when the game already quit, or the launcher would stay hidden)
  setTimeout(() => {
    if (running !== child || !win || win.isDestroyed()) return;
    if (s.afterLaunch === 'close') win.hide();
    else if (s.afterLaunch === 'minimize') win.minimize();
  }, 4000);
  return true;
}
// ---------------------------------------------------------------- other versions (Fabric)
let installingVersion = null;   // the version being downloaded from the version dialog
let installingStage = null;   // its last progress (a reloaded page shows it again)
/** What is picked and downloaded: no internet needed (the home screen shows it at once). */
ipcMain.handle('versions:list', () => ({
  current: otherVersion() || MC_VERSION, fzVersion: MC_VERSION, installed: ModernGame.installed(dirs()),
  installing: installingVersion, progress: installingVersion ? installingStage : null,
}));
/** The versions that can be downloaded (null offline). */
ipcMain.handle('versions:available', async () => {
  try { return await ModernGame.available(); } catch (e) { log('[versions] ' + e.message); return null; }
});
ipcMain.handle('versions:select', (e, id) => {
  id = String(id || '');
  if (launching || running) throw new Error('ゲームを閉じてから切り替えてください');
  if (installingVersion) throw new Error('ほかのバージョンをダウンロード中です');
  if (modWork) throw new Error('MOD の追加・更新が終わるまで待ってください');
  if (id !== MC_VERSION && !(VERSION_RE.test(id) && ModernGame.installed(dirs()).includes(id))) throw new Error('先にダウンロードしてください');
  settings.set({ mcVersion: id });
  send('versions:changed', { current: id });
  vcConfigChanged();   // push-to-talk is 1.8.9's (the game's key)
  recAuto.update();    // recording is 1.8.9's: prepared once it is picked
  return id;
});
ipcMain.handle('versions:install', async (e, id) => {
  id = String(id || '');
  if (!VERSION_RE.test(id) || id === MC_VERSION) throw new Error('バージョンが正しくありません');
  if (installingVersion) throw new Error('ほかのバージョンをダウンロード中です');
  if (launching || running) throw new Error('ゲームを閉じてからダウンロードしてください');
  if (modWork) throw new Error('MOD の追加・更新が終わるまで待ってください');
  installingVersion = id;
  let lastSent = 0;
  try {
    const game = new ModernGame(dirs(), id, log);
    await game.install((stage, done, total, bytesDone, bytesTotal) => {
      const now = Date.now();
      if (now - lastSent < 100 && done < total) return;
      lastSent = now;
      installingStage = { id, stage, done, total, bytesDone, bytesTotal };
      send('versions:progress', installingStage);
    });
    settings.set({ mcVersion: id });
    vcConfigChanged();   // push-to-talk is 1.8.9's (the game's key): the new version may change the VC mode
    recAuto.update();
    log('[versions] ' + id + ' ready');
    send('versions:changed', { current: id, installed: id });
    return id;
  } catch (err) {
    log('[versions] ' + id + ' failed: ' + (err && err.stack || err));
    const shown = friendlyLaunchError(err, '');
    send('versions:changed', { failed: id, error: String((shown && shown.message) || shown) });
    throw shown;
  } finally {
    installingVersion = null;
    installingStage = null;
  }
});

ipcMain.handle('game:kill', () => {
  if (!running) return false;
  running.fzStopped = true;
  if (MAC) running.kill('SIGKILL');   // frozen: SIGTERM may never be handled
  else running.kill();                // Windows: ends the process at once
  return true;
});
