'use strict';
// The gallery's "トリミング" and "Discord に送る" (launcher page and Alt+X overlay): one job at a time, each with an id
// the page made, its progress sent back, and a cancel. Everything it needs comes in deps, so the tests run it with
// a stand-in ffmpeg and a fake Discord on 127.0.0.1.
//
// deps: { tools: ClipTools (clipedit.js), store: DestStore (webhooks.js), request (Electron net.request),
//   fileIn(name, kind) -> full path inside the recordings / screenshots folder or null, clipsDir(), tempDir(),
//   shrinkImage(full, limitBytes) -> Buffer (JPEG) | null, copyText(text), log }
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { trimName } = require('./clipedit');
const W = require('./webhooks');

const JOB = /^[a-z0-9]{6,24}$/;
const MAX_SECONDS = 24 * 3600;

/** The page's numbers: a cut inside [0, 24 h] that is at least 0.2 s long, or null (= the whole clip). */
function cleanRange(start, end) {
  const s = Number(start), e = Number(end);
  if (!Number.isFinite(s) || !Number.isFinite(e) || s < 0 || e > MAX_SECONDS || e - s < 0.2) return null;
  return { start: s, end: e };
}

class ClipJobs {
  constructor(deps) {
    this.d = { log: () => {}, ...deps };
    this.job = null;           // { id, abort }
    this.serverLimit = new Map();   // destination id -> bytes Discord said no to (HTTP 413) in this run
  }

  busy() { return !!this.job; }

  start(id) {
    if (!JOB.test(String(id))) throw new Error('bad job');
    if (this.job) throw new Error('ほかの処理が終わるまで待ってください');
    const ac = new AbortController();
    this.job = { id: String(id), abort: ac };
    return ac.signal;
  }

  end(id) { if (this.job && this.job.id === id) this.job = null; }

  cancel(id) {
    if (this.job && this.job.id === String(id)) this.job.abort.abort();
  }

  tempDir() {
    const dir = path.join(this.d.tempDir(), 'fzclient-send');
    fs.mkdirSync(dir, { recursive: true });
    return dir;
  }

  /** Left-over temporary files of an earlier run (closed while sending). */
  cleanTemp() {
    try { fs.rmSync(path.join(this.d.tempDir(), 'fzclient-send'), { recursive: true, force: true }); } catch { /* in use */ }
  }

  tempFile(ext) { return path.join(this.tempDir(), crypto.randomBytes(6).toString('hex') + ext); }

  /** "トリミング": a new <name>_trim_<n>.mp4 next to the clip. progress({ stage, percent }). -> { file, size } */
  async trim(id, file, start, end, mode, progress) {
    const full = this.d.fileIn(file, 'clip');
    if (!full) throw new Error('クリップが見つかりません');
    const r = cleanRange(start, end);
    if (!r) throw new Error('範囲が短すぎます');
    const signal = this.start(id);
    try {
      progress({ stage: 'trim', percent: 0 });
      const name = trimName(this.d.clipsDir(), full);
      const out = path.join(this.d.clipsDir(), name);
      await this.d.tools.trim(full, out, { ...r, mode: mode === 'exact' ? 'exact' : 'copy', signal, onPercent: p => progress({ stage: 'trim', percent: p }) });
      this.d.log(`[clip] trimmed ${path.basename(full)} -> ${name} (${mode})`);
      return { file: name, size: fs.statSync(out).size };
    } finally {
      this.end(String(id));
    }
  }

  limitOf(dest) {
    const mine = W.LIMITS_MB.includes(Number(dest.limitMb)) ? Number(dest.limitMb) : 10;
    const said = this.serverLimit.get(dest.id);
    return Math.min(mine * W.MB, said || Infinity);
  }

  /**
   * "Discord に送る". o: { dest, kind: clip | shot, file, start, end (a part of a clip), mode (copy | exact: how
   * that part is cut), message, compress (shrink to fit), copyLink }.
   * -> { status: 'sent', link, size, before? } | { status: 'tooBig', size, limit, server? }
   */
  async send(id, o, progress) {
    const dest = this.d.store.get(o && o.dest);
    if (!dest) throw new Error('送り先が見つかりません');
    const kind = o.kind === 'shot' ? 'shot' : 'clip';
    const full = this.d.fileIn(o.file, kind);
    if (!full) throw new Error(kind === 'clip' ? 'クリップが見つかりません' : 'ファイルが見つかりません');
    const range = kind === 'clip' ? cleanRange(o.start, o.end) : null;
    const signal = this.start(id);
    const temps = [];
    try {
      const limit = this.limitOf(dest);
      let src = full, data = null, before = 0, name = path.basename(full);
      if (kind === 'clip' && o.compress) {
        progress({ stage: 'probe', percent: 0 });
        const info = await this.d.tools.probe(full);
        before = range ? Math.round(fs.statSync(full).size * (range.end - range.start) / info.duration) : fs.statSync(full).size;
        src = this.tempFile('.mp4');
        temps.push(src);
        await this.d.tools.compress(full, src, {
          limitBytes: limit, ...(range || {}), info, signal,
          onTry: n => progress({ stage: 'compress', percent: 0, attempt: n }),
          onPercent: p => progress({ stage: 'compress', percent: p }),
        });
      } else if (kind === 'clip' && range) {
        // only the part picked in the trim bar: cut into a temporary file first
        src = this.tempFile('.mp4');
        temps.push(src);
        progress({ stage: 'trim', percent: 0 });
        await this.d.tools.trim(full, src, { ...range, mode: o.mode === 'exact' ? 'exact' : 'copy', signal, onPercent: p => progress({ stage: 'trim', percent: p }) });
      }
      let size = fs.statSync(src).size;
      if (kind === 'shot' && size > limit && o.compress) {
        before = size;
        data = this.d.shrinkImage(full, limit);
        if (!data) throw new Error('上限まで小さくできませんでした');
        size = data.length;
        name = name.replace(/\.(png|jpe?g)$/i, '') + '.jpg';
      }
      if (size > limit) return { status: 'tooBig', size, limit };
      if (signal.aborted) throw new W.SendError('cancelled', W.ERRORS.cancelled);
      if (!data) data = fs.readFileSync(src);
      const type = /\.mp4$/i.test(name) ? 'video/mp4' : /\.png$/i.test(name) ? 'image/png' : 'image/jpeg';
      if (kind === 'clip' && range) name = name.replace(/\.mp4$/i, '') + '_cut.mp4';
      progress({ stage: 'upload', percent: 0 });
      let msg;
      try {
        msg = await W.postFile(this.d.request, dest.url, {
          content: String((o && o.message) || '').slice(0, 2000), filename: name, type, data, signal, allowLocal: !!this.d.store.allowLocal,
          onProgress: p => progress({ stage: 'upload', percent: p }),
          onWait: ms => progress({ stage: 'wait', percent: 0, waitMs: ms }),
        });
      } catch (e) {
        if (e.code === 'too_large') {
          // the server allows less than the destination says: remembered, and shrinking aims below this size
          const said = Math.max(1, Math.min(size - 1, Math.floor(size * 0.9)));
          this.serverLimit.set(dest.id, Math.min(said, this.serverLimit.get(dest.id) || Infinity));
          return { status: 'tooBig', size, limit: this.limitOf(dest), server: true };
        }
        throw e;
      }
      this.d.log(`[send] sent ${name} (${size} bytes) to "${dest.name}"`);
      let link = '';
      if (o.copyLink && msg && msg.id) {
        let { guild, channel } = dest;
        if (msg.channel_id) channel = String(msg.channel_id);
        if (!guild) {
          try {
            const i = await W.getInfo(this.d.request, dest.url, { signal, allowLocal: !!this.d.store.allowLocal });
            guild = i.guild;
            this.d.store.update(dest.id, { guild: i.guild, channel: i.channel });
          } catch { /* no link then */ }
        }
        link = W.messageLink(guild, channel, String(msg.id));
        if (link) this.d.copyText(link);
      }
      return { status: 'sent', link, size, before };
    } finally {
      for (const f of temps) { try { fs.unlinkSync(f); } catch { /* gone */ } }
      this.end(String(id));
    }
  }

  /** "テスト": asks Discord about the webhook (sends nothing into the channel). -> { name } */
  async test(destId) {
    const dest = this.d.store.get(destId);
    if (!dest) throw new Error('送り先が見つかりません');
    const i = await W.getInfo(this.d.request, dest.url, { allowLocal: !!this.d.store.allowLocal });
    this.d.store.update(dest.id, { guild: i.guild, channel: i.channel });
    return { name: i.name };
  }
}

module.exports = { ClipJobs, cleanRange };
