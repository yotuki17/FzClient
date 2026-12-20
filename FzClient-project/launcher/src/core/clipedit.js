'use strict';
// Cutting and shrinking clips with the recorder's ffmpeg (recorder.js), for the gallery's trim bar and for sending a
// clip to Discord (clipsend.js). Nothing here overwrites a recording: a trim is a new file next to it, a shrunk copy
// goes to a temporary folder.
//
// The ffmpeg we download is the LGPL build: no libx264. What it can encode with is looked up once (ffmpeg -encoders)
// and tried in this order; a GPU encoder that is in the build but does not work on this PC (no such GPU) fails at
// once, then the next one is used and the one that worked is remembered.
const fs = require('fs');
const path = require('path');
const { spawn: spawn0 } = require('child_process');

/** Encoders in the order they are tried; q = options for "exact" (good quality), rate(v) = options for a bitrate. */
const ENCODERS = [
  { codec: 'h264_nvenc', name: 'NVENC', pix: 'yuv420p',
    q: ['-preset', 'p5', '-rc', 'vbr', '-cq', '21', '-b:v', '0', '-maxrate', '60M', '-bufsize', '120M', '-forced-idr', '1'],
    rate: v => ['-preset', 'p5', '-rc', 'cbr', '-b:v', k(v), '-maxrate', k(v), '-bufsize', k(v * 2), '-forced-idr', '1'] },
  { codec: 'h264_amf', name: 'AMF', pix: 'nv12',
    q: ['-quality', 'balanced', '-rc', 'cqp', '-qp_i', '20', '-qp_p', '22'],
    rate: v => ['-quality', 'balanced', '-rc', 'cbr', '-b:v', k(v), '-maxrate', k(v), '-bufsize', k(v * 2)] },
  { codec: 'h264_qsv', name: 'Quick Sync', pix: 'nv12',
    q: ['-preset', 'medium', '-global_quality', '22'],
    rate: v => ['-preset', 'medium', '-b:v', k(v), '-maxrate', k(v), '-bufsize', k(v * 2)] },
  { codec: 'libx264', name: 'x264', pix: 'yuv420p',
    q: ['-preset', 'veryfast', '-crf', '20'],
    rate: v => ['-preset', 'veryfast', '-b:v', k(v), '-maxrate', k(v), '-bufsize', k(v * 2)] },
  { codec: 'h264_mf', name: 'Media Foundation', pix: 'nv12',
    q: ['-rate_control', 'quality', '-quality', '80', '-b:v', '16M'],
    rate: v => ['-rate_control', 'cbr', '-b:v', k(v)] },
  { codec: 'libopenh264', name: 'OpenH264', pix: 'yuv420p',
    q: ['-b:v', '16M'],
    rate: v => ['-b:v', k(v), '-maxrate', k(v)] },
  // MPEG-4 part 2: always in ffmpeg, but browsers (and Discord's player) cannot play it: the very last choice
  { codec: 'mpeg4', name: 'MPEG-4', pix: 'yuv420p',
    q: ['-q:v', '3'],
    rate: v => ['-b:v', k(v), '-maxrate', k(v), '-bufsize', k(v * 2)] },
];
const k = bps => Math.max(1, Math.round(bps / 1000)) + 'k';

/** The encoders listed by "ffmpeg -encoders" that we know, in our order. */
function parseEncoders(text) {
  const have = new Set();
  for (const line of String(text).split(/\r?\n/)) {
    const m = /^\s*V[A-Z.]{5}\s+(\S+)/.exec(line);
    if (m) have.add(m[1]);
  }
  return ENCODERS.filter(e => have.has(e.codec));
}

/** What "ffmpeg -i file" tells about a clip: { duration (s), width, height, fps, audio, bitrate (bit/s) }. */
function parseProbe(text) {
  const s = String(text);
  const d = /Duration:\s*(\d+):(\d{2}):(\d{2}(?:\.\d+)?)/.exec(s);
  const v = /Stream #\d+:\d+[^\n]*?: Video:[^\n]*?[ ,](\d{2,5})x(\d{2,5})[ ,\]]/.exec(s);
  const fps = /Stream #\d+:\d+[^\n]*?: Video:[^\n]*?(\d+(?:\.\d+)?) fps/.exec(s);
  const br = /Duration:[^\n]*bitrate:\s*(\d+) kb\/s/.exec(s);
  return {
    duration: d ? (+d[1]) * 3600 + (+d[2]) * 60 + parseFloat(d[3]) : 0,
    width: v ? +v[1] : 0,
    height: v ? +v[2] : 0,
    fps: fps ? parseFloat(fps[1]) : 0,
    audio: /Stream #\d+:\d+[^\n]*?: Audio:/.test(s),
    bitrate: br ? +br[1] * 1000 : 0,
  };
}

const sec = n => (Math.round(n * 1000) / 1000).toFixed(3);
// like the recorder: a cut can start every 2 s. Forcing alone was not enough with the real encoders (NVENC made
// non-IDR pictures there and its own key every 250, AMF every 4 s, Media Foundation every 1 s, MPEG-4 every 12
// pictures): the GOP is set to 2 s too, and NVENC makes the forced ones IDR (as the recorder does).
const keys = fps => [...(fps > 0 ? ['-g', String(Math.round(fps * 2))] : []), '-force_key_frames', 'expr:gte(t,n_forced*2)'];
// copy: our key pictures are ~0.02 s after each 2 s mark (the audio's start), so a cut from exactly 30.000 went back
// to the one at 28.02; a start this close before a key picture uses that one
const KEY_SLACK = 0.05;
const OUT = out => ['-movflags', '+faststart', '-f', 'mp4', out];

/**
 * ffmpeg's arguments for a cut [start, end] of input into out. mode 'copy': the pictures are copied as they are
 * (fast, no quality lost; the start moves back to the picture a cut can start at, at most 2 s with our recordings);
 * 'exact': encoded again with enc, to the frame.
 */
function trimArgs({ input, output, start, end, mode, enc, audio = true, fps = 0 }) {
  const map = ['-map', '0:v:0', ...(audio ? ['-map', '0:a:0?'] : [])];
  if (mode === 'copy') {
    const s = end - start > KEY_SLACK * 4 ? start + KEY_SLACK : start;
    return ['-ss', sec(s), '-i', input, '-t', sec(end - s), ...map, '-c', 'copy', '-avoid_negative_ts', 'make_zero', ...OUT(output)];
  }
  if (!enc) throw new Error('no encoder');
  return ['-ss', sec(start), '-i', input, '-t', sec(end - start), ...map, '-c:v', enc.codec, ...enc.q, '-pix_fmt', enc.pix, ...keys(fps),
    ...(audio ? ['-c:a', 'aac', '-b:a', '160k'] : []), ...OUT(output)];
}

/**
 * How to make a clip of `duration` seconds fit in `limitBytes`: the bitrates, the height and the frame rate.
 * attempt 2 gets `ratio` = how much too big the first try was (size / target). null when it cannot fit (too long).
 */
function planCompress({ duration, width, height, fps, audio, limitBytes, attempt = 1, ratio = 1 }) {
  if (!(duration > 0) || !(limitBytes > 0)) return null;
  // the file may only use ~92% of the limit: the upload's own bytes and the mp4's index come on top
  const target = Math.floor(limitBytes * 0.92);
  let audioBps = audio ? 96000 : 0;
  let total = target * 8 / duration;
  if (attempt > 1) total *= Math.min(0.9, 0.95 / Math.max(1, ratio));
  if (audio && total < 600000) audioBps = 64000;
  const videoBps = Math.floor(total - audioBps);
  if (videoBps < 150000) return null;
  // smaller pictures when there are few bits for each one
  let h = Math.min(height || 720, 720);
  if (videoBps < 1200000) h = Math.min(h, 480);
  if (videoBps < 500000) h = Math.min(h, 360);
  if (attempt > 1 && videoBps < 2000000) h = Math.min(h, 480);
  const scale = height && h < height ? h : 0;
  const r = fps > 31 && videoBps < 2500000 ? 30 : 0;
  return { target, videoBps, audioBps, height: scale, fps: r, maxSeconds: Math.floor(target * 8 / 250000) };
}

/** ffmpeg's arguments for a shrunk copy (plan from planCompress); [start, end] = only that part of the clip. */
function compressArgs({ input, output, plan, enc, start = 0, end = 0, fps = 0 }) {
  const cut = end > start ? ['-ss', sec(start), '-i', input, '-t', sec(end - start)] : ['-i', input];
  const vf = plan.height ? ['-vf', `scale=-2:${plan.height}`] : [];
  return [...cut, '-map', '0:v:0', ...(plan.audioBps ? ['-map', '0:a:0?'] : []), ...vf, ...(plan.fps ? ['-r', String(plan.fps)] : []),
    '-c:v', enc.codec, ...enc.rate(plan.videoBps), '-pix_fmt', enc.pix, ...keys(plan.fps || fps),
    ...(plan.audioBps ? ['-c:a', 'aac', '-b:a', k(plan.audioBps)] : ['-an']), ...OUT(output)];
}

/**
 * The film strip under a clip: `count` small pictures side by side in one JPEG. Long clips: only key pictures are
 * decoded (one every 2 s), and the tiles spread over all but the last 2 s (the fps filter gives a tile only when a
 * picture after it comes; with the whole length the last tile stayed black). A short clip has too few key pictures,
 * so it is decoded whole.
 */
function stripArgs({ input, output, duration, count = 10 }) {
  const keys = duration >= count * 3;
  const rate = (count / Math.max(0.5, keys ? duration - 2 : duration)).toFixed(5);
  return [...(keys ? ['-skip_frame', 'nokey'] : []), '-i', input, '-an', '-vf', `fps=${rate},scale=160:90:force_original_aspect_ratio=decrease,pad=160:90:(ow-iw)/2:(oh-ih)/2,tile=${count}x1`,
    '-frames:v', '1', '-q:v', '5', '-f', 'image2', output];
}

/** "<name>_trim_<n>.mp4": the first n not taken in the folder. */
function trimName(dir, file, exists = f => fs.existsSync(f)) {
  const base = path.basename(file).replace(/\.mp4$/i, '');
  for (let n = 1; n < 10000; n++) {
    const name = `${base}_trim_${n}.mp4`;
    if (!exists(path.join(dir, name))) return name;
  }
  throw new Error('名前を決められませんでした');
}

/** An ffmpeg failure in plain words (its last lines go to the log only). */
function plainError(stderr, code) {
  const s = String(stderr || '');
  if (/No space left|ENOSPC|disk full/i.test(s)) return 'ディスクの空きが足りません';
  if (/Permission denied|EACCES|EPERM/i.test(s)) return 'ファイルに書き込めませんでした（ほかのアプリが使っていないか確認してください）';
  if (/moov atom not found|Invalid data found|could not find codec parameters/i.test(s)) return 'このクリップは読み込めませんでした（壊れているか、まだ保存中です）';
  if (/No such file|does not exist/i.test(s)) return 'クリップが見つかりません';
  return `ffmpeg が失敗しました（コード ${code}）`;
}

/** The encoder could not even start (no such GPU, a driver too old...): another one may work. */
const encoderFailed = (stderr, progressed) => !progressed || /Cannot load|No (capable )?device|not available|Could not open encoder|Error initializing|InitializeEncoder|No NVENC|OpenEncodeSession|MFX|amf|Function not implemented|Error while opening encoder/i.test(String(stderr || ''));

/**
 * One ffmpeg run with progress. args: after the common ones. onTime(seconds done). signal: an AbortSignal (kills it).
 * Resolves { ok, code, stderr, progressed, cancelled }.
 */
function runFfmpeg(exe, args, { onTime, signal, spawn = spawn0, timeoutMs = 0 } = {}) {
  return new Promise(resolve => {
    if (signal && signal.aborted) { resolve({ ok: false, cancelled: true, code: -1, stderr: '', progressed: false }); return; }
    let p;
    try {
      p = spawn(exe, ['-hide_banner', '-nostdin', '-loglevel', 'error', '-progress', 'pipe:1', '-nostats', '-y', ...args], { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
    } catch (e) {
      resolve({ ok: false, code: -1, stderr: String(e.message), progressed: false });
      return;
    }
    let stderr = '', buf = '', progressed = false, done = false;
    const finish = r => { if (done) return; done = true; clearTimeout(timer); if (signal) signal.removeEventListener('abort', abort); resolve(r); };
    const abort = () => { try { p.kill(); } catch { /* gone */ } };
    if (signal) signal.addEventListener('abort', abort);
    const timer = timeoutMs ? setTimeout(abort, timeoutMs) : null;
    p.stdout.on('data', d => {
      buf += d;
      let i;
      while ((i = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, i).trim();
        buf = buf.slice(i + 1);
        const m = /^out_time_(?:us|ms)=(\d+)/.exec(line);
        if (m) { progressed = progressed || +m[1] > 0; if (onTime) onTime(+m[1] / 1e6); }
      }
    });
    p.stderr.on('data', d => { stderr = (stderr + d).slice(-8000); });
    p.on('error', e => finish({ ok: false, code: -1, stderr: stderr + String(e.message), progressed }));
    p.on('close', code => finish({ ok: code === 0 && !(signal && signal.aborted), code, stderr, progressed, cancelled: !!(signal && signal.aborted) }));
  });
}

/** Runs ffmpeg once and gives back all it printed (for -encoders and -i). */
function capture(exe, args, spawn = spawn0, timeoutMs = 15000) {
  return new Promise(resolve => {
    let out = '';
    let p;
    try { p = spawn(exe, args, { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] }); } catch { resolve(''); return; }
    const timer = setTimeout(() => { try { p.kill(); } catch { /* gone */ } }, timeoutMs);
    p.stdout.on('data', d => { out += d; });
    p.stderr.on('data', d => { out += d; });
    p.on('error', () => { clearTimeout(timer); resolve(out); });
    p.on('close', () => { clearTimeout(timer); resolve(out); });
  });
}

/**
 * The editor for one ffmpeg: ffmpeg() gives its path (or null), spawn can be replaced in tests.
 * log(text): the launcher's log (never the webhook's address: nothing here knows it).
 */
class ClipTools {
  constructor({ ffmpeg, spawn = spawn0, log = () => {} }) {
    this.ffmpeg = ffmpeg;
    this.spawn = spawn;
    this.log = log;
    this.encoders = null;   // [encoder] once looked up
    this.good = null;       // the encoder that worked
    this.bad = new Set();   // ones that failed to start on this PC
  }

  exe() {
    const f = this.ffmpeg();
    if (!f) throw new Error('ffmpeg がありません（設定 →「録画」を ON にすると用意されます）');
    return f;
  }

  async listEncoders() {
    if (!this.encoders) {
      this.encoders = parseEncoders(await capture(this.exe(), ['-hide_banner', '-encoders'], this.spawn));
      this.log('[clip] encoders: ' + (this.encoders.map(e => e.codec).join(', ') || 'none'));
    }
    return this.encoders;
  }

  /** The encoders still worth trying, the one that worked first. */
  async candidates() {
    const all = (await this.listEncoders()).filter(e => !this.bad.has(e.codec));
    if (this.good && all.includes(this.good)) return [this.good, ...all.filter(e => e !== this.good)];
    return all;
  }

  async probe(file) {
    const info = parseProbe(await capture(this.exe(), ['-hide_banner', '-i', file], this.spawn));
    if (!info.duration) throw new Error('このクリップは読み込めませんでした（壊れているか、まだ保存中です）');
    return info;
  }

  /**
   * Encodes with the first encoder that works: build(enc) gives the arguments. The output is written as <out>.part
   * and renamed when it is complete, so a cut stopped half way never shows up in the gallery.
   */
  async encode(build, out, { duration, onPercent, signal }) {
    const exe = this.exe();
    const part = out + '.part';
    const onTime = t => { if (onPercent && duration > 0) onPercent(Math.max(0, Math.min(99, Math.floor(t * 100 / duration)))); };
    const tries = build.copy ? [null] : await this.candidates();
    if (!tries.length) throw new Error('この ffmpeg では動画を作れませんでした');
    let last = null;
    for (const enc of tries) {
      const r = await runFfmpeg(exe, build(enc, part), { onTime, signal, spawn: this.spawn });
      if (r.cancelled) { rm(part); throw cancelled(); }
      if (r.ok && fs.existsSync(part) && fs.statSync(part).size > 0) {
        if (enc) this.good = enc;
        fs.renameSync(part, out);
        if (onPercent) onPercent(100);
        return { encoder: enc ? enc.name : 'copy' };
      }
      rm(part);
      last = r;
      this.log(`[clip] ffmpeg ${enc ? enc.codec : 'copy'} failed (${r.code}): ${String(r.stderr).trim().split(/\r?\n/).slice(-3).join(' | ').slice(0, 400)}`);
      // the clip itself or the disk is the problem (not the encoder): another encoder would fail the same way
      if (!enc || !encoderFailed(r.stderr, r.progressed) || !/^ffmpeg が失敗/.test(plainError(r.stderr, r.code))) break;
      this.bad.add(enc.codec);
    }
    throw new Error(plainError(last && last.stderr, last ? last.code : -1));
  }

  /** A new file with [start, end] of the clip (mode copy | exact). */
  async trim(input, output, { start, end, mode, onPercent, signal, info }) {
    const i = info || await this.probe(input);
    const build = (enc, out) => trimArgs({ input, output: out, start, end, mode, enc, audio: i.audio, fps: i.fps });
    build.copy = mode === 'copy';
    return this.encode(build, output, { duration: end - start, onPercent, signal });
  }

  /** A copy small enough for limitBytes (two tries at most): { size, plan, tries }. */
  async compress(input, output, { limitBytes, start = 0, end = 0, onPercent, onTry, signal, info }) {
    const i = info || await this.probe(input);
    const duration = end > start ? end - start : i.duration;
    let ratio = 1, plan = null;
    for (let attempt = 1; attempt <= 2; attempt++) {
      plan = planCompress({ duration, width: i.width, height: i.height, fps: i.fps, audio: i.audio, limitBytes, attempt, ratio });
      if (!plan) throw Object.assign(new Error('長すぎて小さくできません。もっと短く切ってから送ってください'), { code: 'too_long' });
      if (onTry) onTry(attempt);
      await this.encode((enc, out) => compressArgs({ input, output: out, plan, enc, start, end, fps: i.fps }), output, { duration, onPercent, signal });
      const size = fs.statSync(output).size;
      if (size <= limitBytes) return { size, plan, tries: attempt };
      ratio = size / plan.target;
      this.log(`[clip] compressed ${size} bytes > ${limitBytes}: again`);
    }
    rm(output);
    throw Object.assign(new Error('上限まで小さくできませんでした。もっと短く切ってから送ってください'), { code: 'too_big' });
  }

  /** The film strip JPEG (made once, then cached by the caller). */
  async strip(input, output, duration) {
    const r = await runFfmpeg(this.exe(), stripArgs({ input, output, duration }), { spawn: this.spawn, timeoutMs: 30000 });
    return r.ok && fs.existsSync(output);
  }
}

function rm(f) { try { fs.unlinkSync(f); } catch { /* not there */ } }
function cancelled() { return Object.assign(new Error('キャンセルしました'), { code: 'cancelled' }); }

module.exports = { ClipTools, ENCODERS, parseEncoders, parseProbe, trimArgs, planCompress, compressArgs, stripArgs, trimName, plainError, runFfmpeg, encoderFailed };
