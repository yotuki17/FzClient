'use strict';
// What the log window (renderer/logs) shows: the game's output while it runs, kept in memory (the last 20,000
// lines), the last run's game-output.log, and the game folder's latest.log / newest crash report.
// Every line goes through mask() first: the window (and what is copied from it) never gets a token, ticket or session
// id, only *** in their place.
const fs = require('fs');
const path = require('path');

const MAX_LINES = 20000;
const MAX_LINE = 4000;            // longer lines (a command block spamming the chat...) are cut
const TAIL_BYTES = 8 * 1024 * 1024;   // a file: only its end is read

const RULES = [
  // the launch command line
  [/(--(?:accessToken|session)[ =])(\S+)/gi, '$1***'],
  [/(-Dfzclient\.(?:ticket|link)=)(\S+)/gi, '$1***'],
  // Minecraft prints "(Session ID is token:<token>:<uuid>)" at start-up
  [/(\(Session ID is )[^)\r\n]*/gi, '$1***'],
  // Microsoft / Xbox / Minecraft tokens are JWTs
  [/\beyJ[\w-]{8,}\.[\w-]{8,}\.[\w-]{8,}/g, '***'],
  // token=..., "accessToken": "...", ticket: ..., password=...
  [/\b([\w.-]*(?:token|ticket|secret|password)[\w.-]*"?\s*[=:]\s*"?)([^\s"',;)}\]&]{6,})/gi, '$1***'],
];

/** One line with every secret replaced. secrets: exact strings this run knows (the ticket, the link token...). */
function mask(line, secrets) {
  let s = String(line);
  if (secrets) for (const v of secrets) if (s.includes(v)) s = s.split(v).join('***');
  for (const [re, to] of RULES) s = s.replace(re, to);
  return s;
}

/** Cut to MAX_LINE, without colour codes or control characters (a carriage return mid-line, a bell...). */
function clip(s) {
  s = s.replace(/\x1b\[[0-9;?]*[A-Za-z]/g, '').replace(/[\x00-\x08\x0a-\x1f\x7f]/g, ' ');
  return s.length > MAX_LINE ? s.slice(0, MAX_LINE) + ' …' : s;
}

/**
 * The game's output for the window: whole lines only (a chunk from the game can end in the middle of one), masked,
 * the last MAX_LINES kept. Each start is a new run; total counts every line of the run, so the window can tell which
 * lines of a batch it already has.
 */
class GameOutput {
  constructor() {
    this.run = 0;
    this.lines = [];
    this.total = 0;
    this.pending = [];
    this.collect = false;   // true while the window is open: lines wait in pending for the next batch
    this.running = false;
    this.started = 0;
    this.carry = { out: '', err: '' };
    this.secrets = [];
  }

  /** A new launch: secrets = the exact values to hide (short or empty ones are left out). */
  start(secrets) {
    this.run++;
    this.lines = [];
    this.total = 0;
    this.pending = [];
    this.carry = { out: '', err: '' };
    this.secrets = (secrets || []).filter(v => typeof v === 'string' && v.length >= 8);
    this.running = true;
    this.started = Date.now();
  }

  /** Text the game printed (stream 'out' / 'err'). */
  write(text, stream) {
    const k = stream === 'err' ? 'err' : 'out';
    const parts = (this.carry[k] + text).split('\n');
    this.carry[k] = parts.pop();
    for (const p of parts) this.push(p.replace(/\r$/, ''));
    // no line break for a long time (a progress bar...): shown anyway
    if (this.carry[k].length > MAX_LINE) { this.push(this.carry[k]); this.carry[k] = ''; }
  }

  /** A whole line from the launcher itself. */
  line(text) {
    this.push(String(text));
  }

  /** The game ended: the last half lines too. */
  end() {
    for (const k of ['out', 'err']) {
      if (this.carry[k]) this.push(this.carry[k].replace(/\r$/, ''));
      this.carry[k] = '';
    }
    this.running = false;
  }

  push(raw) {
    const s = clip(mask(raw, this.secrets));
    this.lines.push(s);
    this.total++;
    if (this.lines.length > MAX_LINES + 2000) this.lines.splice(0, this.lines.length - MAX_LINES);
    if (this.collect) {
      this.pending.push(s);
      if (this.pending.length > MAX_LINES + 2000) this.pending.splice(0, this.pending.length - MAX_LINES);
    }
  }

  /** The lines since the last batch: { run, from, lines } (from = the run's line number of the first one), or null. */
  take() {
    if (!this.pending.length) return null;
    const lines = this.pending;
    this.pending = [];
    return { run: this.run, from: this.total - lines.length, lines };
  }

  /** Everything kept of this run, for a window that opens (or switches back to the game). */
  snapshot() {
    const lines = this.lines.length > MAX_LINES ? this.lines.slice(-MAX_LINES) : this.lines.slice();
    return { run: this.run, total: this.total, lines, running: this.running };
  }
}

/** The end of a text file as masked lines: { lines, cut, mtime } (cut = the start was left out). */
async function readTail(file, secrets) {
  const st = await fs.promises.stat(file);
  const start = Math.max(0, st.size - TAIL_BYTES);
  const fh = await fs.promises.open(file, 'r');
  let buf;
  try {
    buf = Buffer.alloc(st.size - start);
    const { bytesRead } = await fh.read(buf, 0, buf.length, start);
    buf = buf.subarray(0, bytesRead);
  } finally { await fh.close(); }
  let text = buf.toString('utf8');
  if (start > 0) text = text.slice(text.indexOf('\n') + 1);   // start at a whole line
  const lines = text.split(/\r?\n/);
  if (lines.length && lines[lines.length - 1] === '') lines.pop();
  const cut = start > 0 || lines.length > MAX_LINES;
  return { lines: lines.slice(-MAX_LINES).map(l => clip(mask(l, secrets))), cut, mtime: st.mtimeMs };
}

/** The newest crash report: crash-reports/*.txt, or a Java crash (hs_err_pid*.log) in the game folder. */
function newestCrash(gameDir) {
  let best = null;
  const look = (dir, re) => {
    let names = [];
    try { names = fs.readdirSync(dir); } catch { return; }
    for (const n of names) {
      if (!re.test(n)) continue;
      try {
        const st = fs.statSync(path.join(dir, n));
        if (st.isFile() && (!best || st.mtimeMs > best.mtime)) best = { file: path.join(dir, n), name: n, mtime: st.mtimeMs };
      } catch { /* gone */ }
    }
  };
  look(path.join(gameDir, 'crash-reports'), /\.txt$/i);
  look(gameDir, /^hs_err_pid\d+\.log$/i);
  return best;
}

module.exports = { GameOutput, mask, readTail, newestCrash, MAX_LINES };
