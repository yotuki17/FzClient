'use strict';
// "Discord に送る": the player's own Discord channel webhooks (Channel settings → Integrations → Webhooks → Copy URL).
// A webhook URL is a password for posting into that channel, so:
//  - only real Discord webhook addresses are taken (https, discord.com / discordapp.com / canary / ptb, nothing else);
//  - they are kept encrypted with the system's user encryption (safeStorage, like the accounts), never in settings.json;
//  - the page only ever gets them back masked; nothing here logs them (errors name the destination, not its URL);
//  - a post never pings anyone (allowed_mentions: none) and nothing is ever sent without the player's click.
const fs = require('fs');
const crypto = require('crypto');

const HOSTS = new Set(['discord.com', 'discordapp.com', 'canary.discord.com', 'ptb.discord.com', 'canary.discordapp.com', 'ptb.discordapp.com']);
const PATH = /^\/api(?:\/v\d{1,2})?\/webhooks\/(\d{17,20})\/([A-Za-z0-9_-]{60,100})\/?$/;
const MAX_DEST = 20;
const LIMITS_MB = [10, 25, 50, 100];   // what a server's boost level allows; 10 MB = any server
const MB = 1024 * 1024;

/**
 * A webhook URL as { id, token, origin, url } (url = the canonical one we keep), or null. Only for tests:
 * allowLocal lets http://127.0.0.1:<port>/api/webhooks/... through (a fake Discord on this PC).
 */
function parseWebhook(raw, { allowLocal = false } = {}) {
  const s = String(raw == null ? '' : raw).trim();
  // the URL parser silently drops tabs and line breaks inside: such a string is not a pasted URL
  if (!s || s.length > 300 || /[\s\u0000-\u001f\u007f]/.test(s)) return null;
  let u;
  try { u = new URL(s); } catch { return null; }
  const local = allowLocal && u.protocol === 'http:' && u.hostname === '127.0.0.1' && !!u.port;
  if (!local && (u.protocol !== 'https:' || !HOSTS.has(u.hostname) || u.port)) return null;
  if (u.username || u.password || u.search || u.hash) return null;
  const m = PATH.exec(u.pathname);
  if (!m) return null;
  return { id: m[1], token: m[2], origin: u.origin, url: `${u.origin}/api/webhooks/${m[1]}/${m[2]}` };
}

/** What the page shows instead of the URL: "discord.com/…/webhooks/…6789/••••". */
function maskWebhook(url) {
  const w = parseWebhook(url, { allowLocal: true });
  if (!w) return '••••';
  return `${new URL(w.origin).host}/…/webhooks/…${w.id.slice(-4)}/••••`;
}

const cleanName = n => String(n == null ? '' : n).replace(/[\u0000-\u001f\u007f]/g, '').trim().slice(0, 40);
const cleanLimit = n => (LIMITS_MB.includes(Number(n)) ? Number(n) : 10);

/**
 * The saved destinations: [{ id, name, url, limitMb, guild, channel }], encrypted in `file`.
 * safe: Electron's safeStorage (a stub in tests). Without encryption nothing is saved (a webhook is a secret).
 */
class DestStore {
  constructor({ file, safe, allowLocal = false }) {
    Object.assign(this, { file, safe, allowLocal });
  }

  canEncrypt() {
    try { return !!this.safe.isEncryptionAvailable(); } catch { return false; }
  }

  load() {
    try {
      if (!fs.existsSync(this.file) || !this.canEncrypt()) return [];
      const list = JSON.parse(this.safe.decryptString(fs.readFileSync(this.file)));
      return Array.isArray(list) ? list.filter(d => d && parseWebhook(d.url, { allowLocal: this.allowLocal })) : [];
    } catch {
      return [];   // unreadable (another Windows user, a broken file): as if empty, the file stays until a save
    }
  }

  save(list) {
    if (!this.canEncrypt()) throw new Error('この PC では暗号化が使えないため、送り先を保存できません');
    const tmp = this.file + '.tmp';
    fs.writeFileSync(tmp, this.safe.encryptString(JSON.stringify(list)));
    fs.renameSync(tmp, this.file);
  }

  /** For the page: no URL, only its masked form. */
  publicList() {
    return this.load().map(d => ({ id: d.id, name: d.name, masked: maskWebhook(d.url), limitMb: cleanLimit(d.limitMb) }));
  }

  get(id) {
    return this.load().find(d => d.id === String(id)) || null;
  }

  add(name, url, limitMb) {
    const w = parseWebhook(url, { allowLocal: this.allowLocal });
    if (!w) throw new Error('Discord のウェブフック URL ではありません（https://discord.com/api/webhooks/… の形です）');
    const n = cleanName(name);
    if (!n) throw new Error('名前を入れてください');
    const list = this.load();
    if (list.length >= MAX_DEST) throw new Error(`送り先は ${MAX_DEST} 個までです`);
    if (list.some(d => parseWebhook(d.url, { allowLocal: this.allowLocal }).id === w.id)) throw new Error('このウェブフックはもう追加されています');
    const d = { id: crypto.randomBytes(8).toString('hex'), name: n, url: w.url, limitMb: cleanLimit(limitMb), guild: '', channel: '' };
    list.push(d);
    this.save(list);
    return d;
  }

  update(id, patch) {
    const list = this.load();
    const d = list.find(x => x.id === String(id));
    if (!d) throw new Error('送り先が見つかりません');
    if (patch && 'name' in patch) { const n = cleanName(patch.name); if (n) d.name = n; }
    if (patch && 'limitMb' in patch) d.limitMb = cleanLimit(patch.limitMb);
    if (patch && typeof patch.guild === 'string' && /^\d{0,20}$/.test(patch.guild)) d.guild = patch.guild;
    if (patch && typeof patch.channel === 'string' && /^\d{0,20}$/.test(patch.channel)) d.channel = patch.channel;
    this.save(list);
    return d;
  }

  remove(id) {
    const list = this.load();
    const next = list.filter(d => d.id !== String(id));
    if (next.length !== list.length) this.save(next);
  }
}

// ---------------------------------------------------------------- the upload

/** A multipart/form-data body: payload_json (the text) + files[0]. */
function multipart({ content, filename, type, data, boundary = '----FzClient' + crypto.randomBytes(12).toString('hex') }) {
  const name = safeFileName(filename);
  const payload = {
    content: String(content || '').slice(0, 2000),
    attachments: [{ id: 0, filename: name }],
    allowed_mentions: { parse: [] },   // @everyone / @here / names in the text never ping
  };
  const head = `--${boundary}\r\nContent-Disposition: form-data; name="payload_json"\r\nContent-Type: application/json\r\n\r\n${JSON.stringify(payload)}\r\n`
    + `--${boundary}\r\nContent-Disposition: form-data; name="files[0]"; filename="${name}"\r\nContent-Type: ${type}\r\n\r\n`;
  return { body: Buffer.concat([Buffer.from(head, 'utf8'), data, Buffer.from(`\r\n--${boundary}--\r\n`, 'utf8')]), type: `multipart/form-data; boundary=${boundary}`, name };
}

function safeFileName(f) {
  const s = String(f || '').replace(/[^A-Za-z0-9._-]/g, '_').replace(/^\.+/, '').slice(-100);
  return /\.(mp4|png|jpe?g)$/i.test(s) ? s : 'clip.mp4';
}

class SendError extends Error {
  constructor(code, message, extra) { super(message); this.code = code; Object.assign(this, extra || {}); }
}

const ERRORS = {
  gone: 'この送り先のウェブフックは削除されたか、URL が変わりました。設定で追加し直してください',
  too_large: 'ファイルが大きすぎて Discord に断られました',
  forbidden: 'Discord に断られました（このチャンネルに送る権限がありません）',
  rate: 'Discord への送信が多すぎます。少し待ってからもう一度送ってください',
  server: 'Discord が応答しませんでした。少し待ってからもう一度送ってください',
  net: 'Discord に接続できませんでした。インターネット接続を確認してください',
  timeout: 'Discord への送信が時間切れになりました（回線が遅いか止まっています）。「圧縮して送る」で小さくすると送りやすくなります',
  bad: 'Discord に断られました（HTTP {0}）',
  cancelled: 'キャンセルしました',
};

/**
 * One HTTP request through `request` (Electron's net.request; Node's http.request adapter in tests: both give a
 * ClientRequest with setHeader / write(chunk, cb) / end / abort and a 'response' with statusCode, headers, data, end).
 * Redirects are refused: the webhook's token must never be sent anywhere else. onSent(bytes) while uploading.
 * timeoutMs is an idle limit, not a limit for the whole request: it starts again whenever bytes go out or come back,
 * so a big file on a slow line is never cut off while it is still moving. When it runs out: SendError 'timeout'.
 */
function rawRequest(request, url, { method = 'GET', headers = {}, body = null, onSent, signal, timeoutMs = 60000 }) {
  return new Promise((resolve, reject) => {
    if (signal && signal.aborted) { reject(new SendError('cancelled', ERRORS.cancelled)); return; }
    let req;
    let finished = false;
    const done = (fn, v) => {
      if (finished) return;
      finished = true;
      clearTimeout(timer);
      if (signal) signal.removeEventListener('abort', onAbort);
      fn(v);
    };
    const kill = () => { try { (req.abort || req.destroy).call(req); } catch { /* gone */ } };
    const onAbort = () => { kill(); done(reject, new SendError('cancelled', ERRORS.cancelled)); };
    let timer = null;
    const arm = () => {
      if (finished) return;
      clearTimeout(timer);
      timer = setTimeout(() => { kill(); done(reject, new SendError('timeout', ERRORS.timeout)); }, timeoutMs);
    };
    arm();
    try {
      req = request({ method, url, redirect: 'error' });
    } catch (e) {
      done(reject, new SendError('net', ERRORS.net));
      return;
    }
    if (signal) signal.addEventListener('abort', onAbort);
    for (const [k, v] of Object.entries(headers)) req.setHeader(k, v);
    req.on('response', res => {
      const parts = [];
      arm();
      res.on('data', c => { arm(); parts.push(Buffer.from(c)); });
      res.on('end', () => done(resolve, { status: res.statusCode, headers: res.headers || {}, text: Buffer.concat(parts).toString('utf8') }));
      res.on('error', () => done(reject, new SendError('net', ERRORS.net)));
    });
    req.on('redirect', () => { kill(); done(reject, new SendError('net', ERRORS.net)); });
    req.on('error', () => done(reject, new SendError(signal && signal.aborted ? 'cancelled' : 'net', signal && signal.aborted ? ERRORS.cancelled : ERRORS.net)));
    if (!body) { req.end(); return; }
    // Electron's net keeps a body that is not chunked until end() and sends it with its length then: its real
    // progress comes from getUploadProgress(). Node's http (tests) sends what is written: the writes are the progress.
    const electron = typeof req.getUploadProgress === 'function';
    if (!electron) req.setHeader('Content-Length', String(body.length));
    if (electron) {
      // polled even without onSent: bytes going out keep the idle timer from running out
      let last = -1;
      const poll = setInterval(() => {
        if (finished) { clearInterval(poll); return; }
        try {
          const p = req.getUploadProgress();
          if (p && p.started && p.current !== last) {
            last = p.current;
            arm();
            if (onSent) onSent(Math.min(body.length, p.current));
          }
        } catch { /* gone */ }
      }, 200);
    }
    const CHUNK = 64 * 1024;
    let at = 0;
    const next = () => {
      if (finished) return;
      if (at >= body.length) { req.end(); return; }
      const piece = body.subarray(at, Math.min(body.length, at + CHUNK));
      at += piece.length;
      req.write(piece, () => { if (!electron) { arm(); if (onSent) onSent(at); } next(); });
    };
    next();
  });
}

const header = (h, name) => { const v = h[name] != null ? h[name] : h[name.toLowerCase()]; return Array.isArray(v) ? v[0] : v; };
const json = t => { try { return JSON.parse(t); } catch { return null; } };
const sleep = (ms, signal) => new Promise((resolve, reject) => {
  const t = setTimeout(() => { if (signal) signal.removeEventListener('abort', a); resolve(); }, ms);
  const a = () => { clearTimeout(t); reject(new SendError('cancelled', ERRORS.cancelled)); };
  if (signal) { if (signal.aborted) { a(); return; } signal.addEventListener('abort', a); }
});

/** A Discord answer that is not a success, as a SendError (null = success). */
function answerError(r) {
  const s = r.status;
  if (s >= 200 && s < 300) return null;
  const j = json(r.text) || {};
  if (s === 401 || s === 404 || j.code === 10015 || j.code === 50027) return new SendError('gone', ERRORS.gone, { status: s });
  if (s === 413 || j.code === 40005) return new SendError('too_large', ERRORS.too_large, { status: s });
  if (s === 403) return new SendError('forbidden', ERRORS.forbidden, { status: s });
  if (s === 429) return new SendError('rate', ERRORS.rate, { status: s });
  if (s >= 500) return new SendError('server', ERRORS.server, { status: s });
  return new SendError('bad', ERRORS.bad.replace('{0}', s), { status: s });
}

/** How long a 429 asks to wait, in ms (body retry_after in seconds, else the Retry-After header). */
function retryAfterMs(r) {
  const j = json(r.text);
  let s = j && Number(j.retry_after);
  if (!(s >= 0)) s = Number(header(r.headers, 'retry-after'));
  if (!(s >= 0)) s = 1;
  return Math.ceil(s * 1000) + 250;
}

/**
 * Posts a file into the webhook's channel and waits for the message (?wait=true). allowLocal: tests only (127.0.0.1).
 * Resolves the message { id, channel_id, ... }. 429: waits what Discord asks (up to 3 times, never more than 60 s
 * in all); 5xx: once more. onProgress(0-100), onWait(ms) while waiting for a rate limit.
 */
async function postFile(request, hookUrl, { content, filename, type, data, onProgress, onWait, signal, sleepFn = sleep, allowLocal = false, timeoutMs }) {
  const w = parseWebhook(hookUrl, { allowLocal });
  if (!w) throw new SendError('gone', ERRORS.gone);
  const url = `${w.origin}/api/v10/webhooks/${w.id}/${w.token}?wait=true`;
  const { body, type: ctype } = multipart({ content, filename, type, data });
  let waited = 0, server = 0;
  for (let attempt = 0; attempt < 6; attempt++) {
    if (onProgress) onProgress(0);
    const r = await rawRequest(request, url, {
      method: 'POST', body, signal, timeoutMs,
      headers: { 'Content-Type': ctype, 'User-Agent': 'FzClient-Launcher' },
      onSent: n => { if (onProgress) onProgress(Math.min(99, Math.floor(n * 100 / body.length))); },
    });
    const err = answerError(r);
    if (!err) { if (onProgress) onProgress(100); return json(r.text) || {}; }
    if (err.code === 'rate') {
      const ms = retryAfterMs(r);
      if (waited + ms > 60000 || attempt >= 3) throw err;
      waited += ms;
      if (onWait) onWait(ms);
      await sleepFn(ms, signal);
      continue;
    }
    if (err.code === 'server' && server++ < 1) { await sleepFn(2000, signal); continue; }
    throw err;
  }
  throw new SendError('rate', ERRORS.rate);
}

/** The webhook's own data (GET: posts nothing): { name, channel_id, guild_id } - the "テスト" button. */
async function getInfo(request, hookUrl, { signal, allowLocal = false } = {}) {
  const w = parseWebhook(hookUrl, { allowLocal });
  if (!w) throw new SendError('gone', ERRORS.gone);
  const r = await rawRequest(request, `${w.origin}/api/v10/webhooks/${w.id}/${w.token}`, { headers: { 'User-Agent': 'FzClient-Launcher' }, signal, timeoutMs: 20000 });
  const err = answerError(r);
  if (err) throw err;
  const j = json(r.text) || {};
  return { name: String(j.name || ''), channel: /^\d{1,20}$/.test(j.channel_id) ? j.channel_id : '', guild: /^\d{1,20}$/.test(j.guild_id) ? j.guild_id : '' };
}

/** The message's link (for "送ったらリンクをコピー"), or '' when its server is not known. */
function messageLink(guild, channel, id) {
  return /^\d{1,20}$/.test(guild) && /^\d{1,20}$/.test(channel) && /^\d{1,20}$/.test(id) ? `https://discord.com/channels/${guild}/${channel}/${id}` : '';
}

module.exports = { parseWebhook, maskWebhook, DestStore, multipart, safeFileName, rawRequest, postFile, getInfo, messageLink, answerError, retryAfterMs, SendError, ERRORS, LIMITS_MB, MB };
