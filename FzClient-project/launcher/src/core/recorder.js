'use strict';
// Recording (the Alt+X overlay, see capture.js). This prepares the two programs it needs, by itself in the background
// while the "録画" switch is on (AutoPrep below; there is no button for it):
//  - ffmpeg: from BtbN/FFmpeg-Builds on GitHub (the LGPL build of the newest stable version), downloaded once.
//  - FzRecorder.exe: our helper that feeds ffmpeg the game's sound only (src/tools/FzRecorder.cs). It is built on
//    this PC with the C# compiler that comes with Windows, so no program of ours is downloaded; it is built again
//    whenever its source changes with a launcher update.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { spawn } = require('child_process');
const { app, net } = require('electron');
const AdmZip = require('adm-zip');

const REPO = 'BtbN/FFmpeg-Builds';
const ASSET = /^ffmpeg-n(\d+)\.(\d+)-latest-win64-lgpl-shared-\d+\.\d+\.zip$/;
const SOURCE = path.join(__dirname, '..', 'tools', 'FzRecorder.cs');

function dir() { return path.join(app.getPath('userData'), 'tools', 'recorder'); }
const ffmpegExe = () => path.join(dir(), 'ffmpeg.exe');
const helperExe = () => path.join(dir(), 'FzRecorder.exe');
const helperStamp = () => path.join(dir(), 'FzRecorder.sha1');

function sourceHash() {
  return crypto.createHash('sha1').update(fs.readFileSync(SOURCE)).digest('hex');
}

function helperFresh() {
  try { return fs.existsSync(helperExe()) && fs.readFileSync(helperStamp(), 'utf8').trim() === sourceHash(); } catch { return false; }
}

function status() {
  let version = '';
  try { version = fs.readFileSync(path.join(dir(), 'ffmpeg-version.txt'), 'utf8').trim(); } catch { /* not there */ }
  const ffmpeg = fs.existsSync(ffmpegExe());
  return { ready: ffmpeg && fs.existsSync(helperExe()), ffmpeg, version, busy: !!busy };
}

// ---------------------------------------------------------------- ffmpeg

/** The newest stable LGPL build: { name, url, size }. */
async function findFfmpeg(signal) {
  const res = await fetchNet(`https://api.github.com/repos/${REPO}/releases/latest`, {
    headers: { 'User-Agent': 'FzClient-Launcher', Accept: 'application/vnd.github+json' }, signal,
  });
  if (!res.ok) throw netError(`GitHub に接続できませんでした（HTTP ${res.status}）`);
  const rel = await res.json();
  const builds = (rel.assets || []).map(a => ({ a, m: ASSET.exec(a.name) })).filter(x => x.m)
    .sort((x, y) => (y.m[1] - x.m[1]) || (y.m[2] - x.m[2]));
  if (!builds.length) throw new Error('ffmpeg のダウンロードが見つかりませんでした');
  const a = builds[0].a;
  return { name: a.name, url: a.browser_download_url, size: a.size };
}

/** An error of the connection (offline, a server that does not answer...): the next try waits longer. */
function netError(message) {
  const e = new Error(message);
  e.net = true;
  return e;
}

/** net.fetch, its failures marked as network errors (a cancel stays a cancel). */
async function fetchNet(url, init) {
  try {
    return await net.fetch(url, init);
  } catch (e) {
    if (init.signal && init.signal.aborted) throw e;
    throw netError('インターネットに接続できませんでした');
  }
}

/** Downloads with progress (percent) and returns the whole file. */
async function fetchWithProgress(url, size, onPercent, signal) {
  const res = await fetchNet(url, { headers: { 'User-Agent': 'FzClient-Launcher' }, signal });
  if (!res.ok) throw netError(`ダウンロードに失敗しました（HTTP ${res.status}）`);
  const total = Number(res.headers.get('content-length')) || size || 0;
  const reader = res.body.getReader();
  const parts = [];
  let got = 0, shown = -1;
  for (;;) {
    if (signal && signal.aborted) { try { reader.cancel(); } catch { /* gone */ } throw new Error('cancelled'); }
    let r;
    try { r = await reader.read(); } catch (e) { if (signal && signal.aborted) throw e; throw netError('ダウンロードが途中で切れました'); }
    const { done, value } = r;
    if (done) break;
    parts.push(Buffer.from(value));
    got += value.length;
    const p = total ? Math.floor(got * 100 / total) : 0;
    if (p !== shown) { shown = p; onPercent(p); }
  }
  return Buffer.concat(parts);
}

async function installFfmpeg(progress, signal) {
  progress({ stage: 'find' });
  const build = await findFfmpeg(signal);
  const zip = new AdmZip(await fetchWithProgress(build.url, build.size, p => progress({ stage: 'download', percent: p }), signal));
  if (signal && signal.aborted) throw new Error('cancelled');
  progress({ stage: 'extract' });
  fs.mkdirSync(dir(), { recursive: true });
  // ffmpeg.exe and the libraries it needs, from the bin folder (not ffplay / ffprobe)
  const files = [];
  for (const e of zip.getEntries()) {
    const m = /\/bin\/([^/]+)$/.exec(e.entryName);
    if (!m || e.isDirectory || /^(ffplay|ffprobe)\.exe$/i.test(m[1])) continue;
    files.push([m[1], e]);
  }
  const exe = files.find(([n]) => /^ffmpeg\.exe$/i.test(n));
  if (!exe) throw new Error('ffmpeg.exe が見つかりませんでした');
  // ffmpeg.exe comes last and by a rename: when it is there, everything it needs is (stopped half way, closed, a
  // full disk...: no ffmpeg.exe, so the next try downloads it again)
  for (const [n, e] of files) if (e !== exe[1]) fs.writeFileSync(path.join(dir(), n), e.getData());
  fs.writeFileSync(path.join(dir(), 'ffmpeg-version.txt'), build.name.replace(/\.zip$/, ''));
  const part = ffmpegExe() + '.part';
  fs.writeFileSync(part, exe[1].getData());
  fs.renameSync(part, ffmpegExe());
}

// ---------------------------------------------------------------- the sound helper

function cscExe() {
  return path.join(process.env.WINDIR || 'C:\\Windows', 'Microsoft.NET', 'Framework64', 'v4.0.30319', 'csc.exe');
}

/** Builds FzRecorder.exe from the source shipped with the launcher. */
function buildHelper(log) {
  return new Promise((resolve, reject) => {
    if (!fs.existsSync(cscExe())) { reject(new Error('Windows の C# コンパイラ（.NET Framework 4）が見つかりません')); return; }
    fs.mkdirSync(dir(), { recursive: true });
    // the compiler can't read inside the launcher's app.asar: give it a real file
    const src = path.join(dir(), 'FzRecorder.cs');
    fs.writeFileSync(src, fs.readFileSync(SOURCE));
    const out = helperExe() + '.new';
    const p = spawn(cscExe(), ['/nologo', '/optimize+', '/platform:x64', '/target:exe', '/out:' + out, src], { windowsHide: true });
    let text = '';
    p.stdout.on('data', d => { text += d; });
    p.stderr.on('data', d => { text += d; });
    p.on('error', reject);
    p.on('close', code => {
      if (code !== 0 || !fs.existsSync(out)) {
        if (log) log('[recorder] csc: ' + text.trim().slice(0, 2000));
        reject(new Error('録画の補助プログラムを作れませんでした'));
        return;
      }
      try {
        fs.renameSync(out, helperExe());   // fails while a game is recording with the old one: keep that one then
        fs.writeFileSync(helperStamp(), sourceHash());
      } catch (e) {
        try { fs.unlinkSync(out); } catch { /* fine */ }
      }
      resolve();
    });
  });
}

// ---------------------------------------------------------------- what the launcher calls

let busy = null;

/** True when ffmpeg is missing or the helper is older than its source: prepare() has something to do. */
function needsWork() { return !fs.existsSync(ffmpegExe()) || !helperFresh(); }

/** Downloads ffmpeg (once) and builds the helper. progress({ stage, percent }); signal: an AbortSignal (switched off). */
function prepare(progress, log, signal) {
  if (busy) return busy;
  busy = (async () => {
    try {
      if (!fs.existsSync(ffmpegExe())) await installFfmpeg(progress, signal);
      if (signal && signal.aborted) throw new Error('cancelled');
      if (!helperFresh()) {
        progress({ stage: 'build' });
        await buildHelper(log);
      }
      return status();
    } finally {
      busy = null;
    }
  })();
  return busy;
}

/**
 * At launch: { ffmpeg, helper } when recording is prepared, else null. Nothing is built or downloaded here, so a
 * launch never waits for it: a helper older than its source (launcher update) is still used, AutoPrep builds the new
 * one in the background (a running one cannot be replaced anyway).
 */
function forLaunch() {
  if (!fs.existsSync(ffmpegExe()) || !fs.existsSync(helperExe())) return null;
  return { ffmpeg: ffmpegExe(), helper: helperExe() };
}

/** Removes ffmpeg and the helper again (the recordings stay). Throws while one of them still runs. */
function remove() {
  fs.rmSync(dir(), { recursive: true, force: true, maxRetries: 2 });
}

/** ffmpeg, when it is there (the gallery makes pictures of clips with it). */
function ffmpegPath() { return fs.existsSync(ffmpegExe()) ? ffmpegExe() : null; }

// ---------------------------------------------------------------- preparing by itself (the "録画" switch)

// how long the next automatic try waits after 1, 2, 3... failures in a row (kept over restarts in the settings)
const RETRY_MS = [2, 10, 60, 6 * 60, 24 * 60].map(m => m * 60000);
const retryDelay = n => RETRY_MS[Math.max(0, Math.min(RETRY_MS.length - 1, n - 1))];
// automatic tries after a failure in one run of the launcher; after that only "もう一度" or the next start
const SESSION_RETRIES = 3;

/**
 * Keeps ffmpeg + the helper there while the switch is on, removes them when it is off. Never blocks anything: it
 * runs in the background, a failure waits longer each time (RETRY_MS), and failures that repeat (offline, a
 * connection that refuses big downloads, a full disk) are not tried again before their wait is over, not even on a
 * new start.
 *
 * deps: { enabled(), applies() (Windows and 1.8.9), gameBusy() (the files are in use: removing waits),
 *   online(), loadFail() / saveFail(f) ({ n, at, net, error } | null), changed(view), log,
 *   recorder: { prepare, needsWork, remove, status } (this module; stubbed in tests), now, setTimeout, clearTimeout }
 * view(): { state: off | na | idle | preparing | ready | failed, stage, percent, error, net, retryAt, version }
 */
class AutoPrep {
  constructor(deps) {
    this.d = { now: Date.now, setTimeout, clearTimeout, log: () => {}, ...deps };
    this.state = 'idle';
    this.stage = '';
    this.percent = 0;
    this.error = '';
    this.net = false;
    this.retryAt = 0;
    this.job = null;       // the running prepare()
    this.abort = null;     // its AbortController
    this.timer = null;     // the next automatic try
    this.removeTimer = null;
    this.tries = 0;        // automatic tries after a failure, in this run of the launcher
    this.removeLater = false;
  }

  view() {
    let state = this.state;
    // before the first update() (a few seconds after the start): what it will be
    if (state === 'idle') state = !this.d.enabled() ? 'off' : !this.d.applies() ? 'na' : this.d.recorder.needsWork() ? 'idle' : 'ready';
    let version = '';
    try { version = state === 'ready' ? this.d.recorder.status().version : ''; } catch { /* none */ }
    return { state, stage: this.stage, percent: this.percent, error: this.error, net: this.net, retryAt: this.retryAt, version };
  }

  set(state, extra = {}) {
    Object.assign(this, { state, stage: '', percent: 0 }, extra);
    this.d.changed(this.view());
  }

  clearTimer() {
    if (this.timer) this.d.clearTimeout(this.timer);
    this.timer = null;
    this.retryAt = 0;
  }

  /** The launcher started, or the switch / the version picked changed: do what fits now. */
  update() {
    // off first: the files go whatever version is picked (the switch is shown for every version)
    if (!this.d.enabled()) {
      this.clearTimer();
      if (this.abort) this.abort.abort();   // a download going on stops; the files go once it has ended
      if (this.state !== 'off') this.set('off', { error: '' });
      if (!this.job) this.removeFiles();
      return;
    }
    if (!this.d.applies()) {
      this.clearTimer();
      if (this.state !== 'na') this.set('na');
      return;
    }
    if (this.job || this.timer) return;     // already on its way
    // its automatic tries in this run are used up: only "もう一度" or the next start (not picking 1.8.9 again)
    if (this.state === 'failed' && this.tries >= SESSION_RETRIES) return;
    this.run(false);
  }

  /** "もう一度": now, whatever the wait. */
  retry() {
    if (!this.d.applies() || !this.d.enabled() || this.job) return;
    this.clearTimer();
    this.tries = 0;
    this.run(true);
  }

  run(force) {
    if (this.job) return;
    if (!this.d.recorder.needsWork()) {
      this.d.saveFail(null);
      this.set('ready', { error: '' });
      return;
    }
    const fail = this.d.loadFail();
    // failures that repeat (offline, a connection that refuses big downloads, a full disk...): no download before
    // the wait is over, also not on a new start
    if (!force && fail && fail.n >= 2) {
      const due = (Number(fail.at) || 0) + retryDelay(fail.n);
      if (this.d.now() < due) {
        this.set('failed', { error: String(fail.error || ''), net: !!fail.net });
        this.schedule(due - this.d.now());
        return;
      }
    }
    if (!this.d.online()) {
      const e = new Error('インターネットに接続されていません');
      e.net = true;
      this.failed(e);
      return;
    }
    const ac = new AbortController();
    this.abort = ac;
    this.set('preparing', { error: '' });
    const progress = p => {
      if (ac.signal.aborted) return;
      this.stage = String(p.stage || '');
      this.percent = Math.max(0, Math.min(100, p.percent | 0));
      this.d.changed(this.view());
    };
    this.job = Promise.resolve()
      .then(() => this.d.recorder.prepare(progress, this.d.log, ac.signal))
      .then(() => {
        if (ac.signal.aborted) return;
        this.tries = 0;
        this.d.saveFail(null);
        this.d.log('[recorder] ready');
        this.set('ready', { error: '' });
      }, e => {
        if (ac.signal.aborted) return;
        this.failed(e);
      })
      .finally(() => {
        this.job = null;
        this.abort = null;
        // switched off meanwhile: the files go now; switched off and on again: prepared again
        if (ac.signal.aborted) this.update();
      });
  }

  failed(e) {
    const old = this.d.loadFail();
    const n = (old ? Number(old.n) || 0 : 0) + 1;
    const f = { n, at: this.d.now(), net: !!(e && e.net), error: String((e && e.message) || e).slice(0, 200) };
    this.d.saveFail(f);
    this.d.log('[recorder] prepare failed (' + n + '): ' + f.error);
    this.set('failed', { error: f.error, net: f.net });
    // a few more tries in this run, each waiting longer; then only "もう一度" or the next start
    if (this.tries < SESSION_RETRIES) {
      this.tries++;
      this.schedule(retryDelay(n));
    }
  }

  schedule(ms) {
    this.clearTimer();
    this.retryAt = this.d.now() + ms;
    this.timer = this.d.setTimeout(() => {
      this.timer = null;
      this.retryAt = 0;
      if (this.d.applies() && this.d.enabled()) this.run(false);
    }, ms);
    this.d.changed(this.view());
  }

  /** Switched off: ffmpeg and the helper go (the recordings stay). Not while the game may still use them. */
  removeFiles() {
    if (this.removeTimer) return;
    const go = () => {
      this.removeTimer = null;
      if (this.d.enabled() || this.job) return;
      if (this.d.gameBusy()) { this.removeTimer = this.d.setTimeout(go, 30000); return; }
      try {
        this.d.recorder.remove();
        this.removeLater = false;
        this.d.saveFail(null);
      } catch (e) {
        // still open (a picture for the gallery being made...): once more a bit later, else on the next start
        this.d.log('[recorder] remove: ' + e.message);
        if (!this.removeLater) { this.removeLater = true; this.removeTimer = this.d.setTimeout(go, 60000); }
      }
    };
    go();
  }
}

module.exports = { status, prepare, needsWork, forLaunch, remove, ffmpegPath, AutoPrep, retryDelay };
