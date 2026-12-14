'use strict';
// Background pictures for the launcher's own themes (renderer/theme-custom.js). The player picks a file; it is read
// here, made smaller if needed and saved again as a JPEG (so only the picture is kept, no other data from the file)
// in <userData>/theme-bg/<sha1>.jpg. The page shows it as fzshot://bg/<sha1>.jpg (shots.js). Share codes never
// carry these pictures.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { app, dialog, nativeImage } = require('electron');

const MAX_BYTES = 20 * 1024 * 1024;
const MAX_SIDE = 2560;          // saved pictures are at most this wide and high
const MAX_DIM = 16384;          // larger pictures are not opened at all ...
const MAX_PIXELS = 50e6;        // ... nor ones with more pixels than this (decoding them would need gigabytes)
const NAME = /^[0-9a-f]{40}\.jpg$/;
const ID = /^[0-9a-f]{40}$/;

function dir() { return path.join(app.getPath('userData'), 'theme-bg'); }

/** The saved file for an id, or null (never a path outside the folder). */
function fileOf(name) {
  const base = path.basename(String(name || ''));
  if (!NAME.test(base)) return null;
  const full = path.join(dir(), base);
  return fs.existsSync(full) ? full : null;
}

/**
 * Width and height from a PNG or JPEG file's header, without decoding it: { w, h }, or null (not one of these).
 */
function imageSize(buf) {
  if (buf.length >= 24 && buf.readUInt32BE(0) === 0x89504e47 && buf.readUInt32BE(4) === 0x0d0a1a0a && buf.toString('latin1', 12, 16) === 'IHDR') {
    return { w: buf.readUInt32BE(16), h: buf.readUInt32BE(20) };
  }
  if (buf.length >= 4 && buf[0] === 0xff && buf[1] === 0xd8) {
    let i = 2;
    while (i + 9 < buf.length) {
      if (buf[i] !== 0xff) return null;
      const m = buf[i + 1];
      if (m === 0xff) { i++; continue; }                       // fill byte
      if (m === 0xd8 || m === 0x01 || (m >= 0xd0 && m <= 0xd7)) { i += 2; continue; }   // markers without a length
      const len = buf.readUInt16BE(i + 2);
      if (len < 2) return null;
      // SOF0..SOF15 hold the size (C4, C8 and CC are other tables)
      if (m >= 0xc0 && m <= 0xcf && m !== 0xc4 && m !== 0xc8 && m !== 0xcc) return { w: buf.readUInt16BE(i + 7), h: buf.readUInt16BE(i + 5) };
      if (m === 0xda || m === 0xd9) return null;               // picture data before any size: not a usable file
      i += 2 + len;
    }
  }
  return null;
}

/** Asks for a picture: { id } when saved, { error: 'too-big' | 'too-many-px' | 'bad-image' }, or null (cancelled). */
async function pick(win) {
  const r = await dialog.showOpenDialog(win, { properties: ['openFile'], filters: [{ name: 'Image', extensions: ['png', 'jpg', 'jpeg'] }] });
  if (r.canceled || !r.filePaths[0]) return null;
  const file = r.filePaths[0];
  let st;
  try { st = fs.statSync(file); } catch { return { error: 'bad-image' }; }
  if (!st.isFile()) return { error: 'bad-image' };
  if (st.size > MAX_BYTES) return { error: 'too-big' };
  let buf;
  try { buf = fs.readFileSync(file); } catch { return { error: 'bad-image' }; }
  // the size from the header first: a small file can still be a huge picture once decoded
  const size = imageSize(buf);
  if (!size || !size.w || !size.h) return { error: 'bad-image' };
  if (size.w > MAX_DIM || size.h > MAX_DIM || size.w * size.h > MAX_PIXELS) return { error: 'too-many-px' };
  let img = nativeImage.createFromBuffer(buf);
  if (img.isEmpty()) return { error: 'bad-image' };
  const { width, height } = img.getSize();
  if (width > MAX_SIDE || height > MAX_SIDE) {
    const k = Math.min(MAX_SIDE / width, MAX_SIDE / height);
    img = img.resize({ width: Math.max(1, Math.round(width * k)), height: Math.max(1, Math.round(height * k)), quality: 'good' });
  }
  const jpg = img.toJPEG(85);
  if (!jpg || !jpg.length) return { error: 'bad-image' };
  const id = crypto.createHash('sha1').update(jpg).digest('hex');
  fs.mkdirSync(dir(), { recursive: true });
  const full = path.join(dir(), id + '.jpg');
  if (!fs.existsSync(full)) fs.writeFileSync(full, jpg);
  return { id };
}

/** Deletes the saved pictures no theme uses any more. keep: the ids still in use (only files in the folder are touched). */
function gc(keep) {
  if (!Array.isArray(keep) || keep.length > 50 || !keep.every(k => typeof k === 'string' && ID.test(k))) return false;
  const d = dir();
  if (!fs.existsSync(d)) return true;
  const want = new Set(keep.map(k => k + '.jpg'));
  for (const f of fs.readdirSync(d)) {
    if (!NAME.test(f) || want.has(f)) continue;
    try { fs.unlinkSync(path.join(d, f)); } catch { /* in use: next time */ }
  }
  return true;
}

module.exports = { dir, fileOf, pick, gc, imageSize };
