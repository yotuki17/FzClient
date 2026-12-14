'use strict';
/*
 * The launcher's own themes ("カスタマイズ"). A theme is one of the 7 built-in themes (base) plus changes:
 * colours, background, shape and text, and where the home screen's parts are (layout).
 *
 * Everything from outside (settings.json, localStorage, a pasted share code) goes through sanitizeTheme(): a new
 * object is built from known keys only; colours must be #rrggbb, numbers are clamped, names of fonts and styles are
 * looked up in fixed tables. Values reach the page only through style.setProperty('--x', ...) and data-* attributes
 * on <html>, never as CSS text, so a theme cannot add url(), expression(), "}" or anything else to the style sheet.
 *
 * Share code: "FZT1:" + base64url(JSON), at most 8000 characters. Background pictures are never in it.
 *
 * Pure parts (sanitizeTheme, styleOf, encodeShare, decodeShare) also run in Node for the tests; the page gets them
 * as window.FzTheme.
 */
(function (root) {
  const VERSION = 1;
  const BASES = ['dark', 'white', 'casual', 'neon', 'sakura', 'ocean', 'midnight'];
  /** What each built-in theme looks like (style.css :root and [data-theme=...]): the editor starts from these. */
  const LOOK = {
    dark: { accent: '#5ce1e6', accent2: '#e83ece', bg: '#0b1416', text: '#e6f7f8', muted: '#8fa6aa', panelAlpha: 72, aurora: 35 },
    white: { accent: '#2f80ed', accent2: '#8b5cf6', bg: '#eef2f6', text: '#1c2730', muted: '#5d6e7a', panelAlpha: 82, aurora: 55 },
    casual: { accent: '#ff9f43', accent2: '#ff6b9d', bg: '#1e1830', text: '#fff6ec', muted: '#c8b6c9', panelAlpha: 72, aurora: 32 },
    neon: { accent: '#39ff14', accent2: '#00e5ff', bg: '#04070a', text: '#e8ffe8', muted: '#8fb79a', panelAlpha: 80, aurora: 22 },
    sakura: { accent: '#ffb7c5', accent2: '#ff7aa2', bg: '#2a1620', text: '#fff4f7', muted: '#d6aebb', panelAlpha: 70, aurora: 30 },
    ocean: { accent: '#4fc3f7', accent2: '#26e0b0', bg: '#071823', text: '#eaf8ff', muted: '#92b4c6', panelAlpha: 72, aurora: 30 },
    midnight: { accent: '#9b8cff', accent2: '#e45cff', bg: '#0b0918', text: '#edebff', muted: '#a39fc4', panelAlpha: 74, aurora: 30 },
  };
  /** Only these font stacks can be used (system fonts; the page has no font-src). */
  const FONTS = {
    default: null,
    yugothic: '"Yu Gothic UI", "Yu Gothic", YuGothic, "Hiragino Sans", sans-serif',
    meiryo: '"Meiryo UI", Meiryo, "Hiragino Sans", sans-serif',
    bizud: '"BIZ UDPGothic", "BIZ UDGothic", "Yu Gothic UI", "Hiragino Sans", sans-serif',
    msgothic: '"MS PGothic", "MS Gothic", "Hiragino Sans", sans-serif',
    mincho: '"Yu Mincho", YuMincho, "Hiragino Mincho ProN", "MS PMincho", serif',
    mono: 'Consolas, "BIZ UDGothic", "MS Gothic", Menlo, monospace',
  };
  const SIZES = [90, 100, 110, 120];
  const BUTTONS = ['solid', 'flat', 'outline', 'glass'];
  const ANCHORS = ['tl', 'tr', 'bl', 'br'];
  const BLOCKS = ['brand', 'launch', 'themes', 'bignum', 'skin', 'plate', 'news'];
  /** A part's place when a stored layout does not have it (roughly where the normal layout puts it). */
  const BLOCK_DEFAULT = {
    brand: { x: 5, y: 8, a: 'tl' }, launch: { x: 5, y: 38, a: 'tl' }, themes: { x: 5, y: 64, a: 'tl' },
    bignum: { x: 96, y: 4, a: 'tr' }, skin: { x: 79, y: 63, a: 'br' }, plate: { x: 79, y: 72, a: 'br' },
    news: { x: 2, y: 97, a: 'bl', w: 96 },
  };
  /** Parts whose width can be stored (w, % of the page width): measured when moving starts, so nothing changes size. */
  const SIZED = ['brand', 'launch', 'skin'];
  const MAX_THEMES = 20;
  const MAX_CODE = 8000;
  const MAX_JSON = 6000;

  const HEX = /^#[0-9a-f]{6}$/i;
  const ID = /^c[a-z0-9]{4,16}$/;
  const IMAGE = /^[0-9a-f]{40}$/;
  const CODE = /^FZT1:[A-Za-z0-9_-]{1,8000}$/;
  const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
  const isObj = v => v !== null && typeof v === 'object' && !Array.isArray(v);

  // ------------------------------------------------------------------ cleaning
  function color(v, def) { return typeof v === 'string' && HEX.test(v) ? v.toLowerCase() : def; }
  function num(v, lo, hi, def, step) {
    if (typeof v !== 'number' && typeof v !== 'string') return def;
    if (typeof v === 'string' && !/^\s*-?\d+(\.\d+)?\s*$/.test(v)) return def;
    const n = Number(v);
    if (!Number.isFinite(n)) return def;
    const s = step || 1;
    return Math.min(hi, Math.max(lo, Math.round(n / s) * s));
  }
  const round1 = n => Math.round(n * 10) / 10;
  function bool(v, def) { return v === true || v === false ? v : def; }
  function pick(v, list, def) { return typeof v === 'string' && list.includes(v) ? v : def; }
  /** A name for the list: no control or direction-changing characters, at most 24 characters. */
  // control characters, zero-width and text-direction characters (as code ranges, so this file stays plain ASCII)
  const STRIP = new RegExp('[' + [[0, 0x1f], [0x7f, 0x9f], [0x200b, 0x200f], [0x2028, 0x202e], [0x2066, 0x2069], [0xfeff, 0xfeff]]
    .map(r => r.map(n => '\\u' + n.toString(16).padStart(4, '0')).join('-')).join('') + ']', 'g');
  function cleanName(v) {
    if (typeof v !== 'string') return '';
    const s = v.replace(STRIP, '').trim();
    return Array.from(s).slice(0, 24).join('').trim();
  }
  function newId() {
    let s = '';
    const a = 'abcdefghijklmnopqrstuvwxyz0123456789';
    const rnd = (typeof crypto !== 'undefined' && crypto.getRandomValues) ? crypto.getRandomValues(new Uint8Array(10)) : null;
    for (let i = 0; i < 10; i++) s += a[(rnd ? rnd[i] : Math.floor(Math.random() * 256)) % a.length];
    return 'c' + s;
  }

  /** The colours of a built-in theme, as a full colors object. */
  function baseColors(base) {
    const l = LOOK[base] || LOOK.dark;
    return { accent: l.accent, accent2: l.accent2, bg: l.bg, text: l.text, muted: l.muted, panelAlpha: l.panelAlpha, glassAlpha: 38, cardAlpha: 70, aurora: l.aurora };
  }
  /** The background settings that look like a built-in theme. */
  function baseBg(base) {
    return { image: null, bright: base === 'white' ? 105 : 55, blur: 0, motion: true, stars: base !== 'white', tint: 100 };
  }
  function baseShape() { return { radius: 100, font: 'default', size: 100, button: 'solid' }; }

  function cleanColors(c, base) {
    if (!isObj(c)) return null;
    const d = baseColors(base);
    return {
      accent: color(c.accent, d.accent), accent2: color(c.accent2, d.accent2), bg: color(c.bg, d.bg),
      text: color(c.text, d.text), muted: color(c.muted, d.muted),
      panelAlpha: num(c.panelAlpha, 0, 100, d.panelAlpha), glassAlpha: num(c.glassAlpha, 0, 100, d.glassAlpha),
      cardAlpha: num(c.cardAlpha, 0, 100, d.cardAlpha), aurora: num(c.aurora, 0, 100, d.aurora),
    };
  }
  function cleanBg(b, base) {
    if (!isObj(b)) return null;
    const d = baseBg(base);
    return {
      image: typeof b.image === 'string' && IMAGE.test(b.image) ? b.image : null,
      bright: num(b.bright, 20, 120, d.bright), blur: num(b.blur, 0, 20, d.blur),
      motion: bool(b.motion, d.motion), stars: bool(b.stars, d.stars), tint: num(b.tint, 0, 100, d.tint),
    };
  }
  function cleanShape(s) {
    const d = baseShape();
    if (!isObj(s)) return d;
    return {
      radius: num(s.radius, 0, 200, d.radius), font: typeof s.font === 'string' && own(FONTS, s.font) ? s.font : d.font,
      size: SIZES.includes(Number(s.size)) ? Number(s.size) : d.size, button: pick(s.button, BUTTONS, d.button),
    };
  }
  function cleanLayout(l) {
    if (!isObj(l)) return null;
    const out = {};
    let any = false;
    for (const k of BLOCKS) {
      const d = BLOCK_DEFAULT[k];
      const b = isObj(l[k]) ? l[k] : null;
      if (b) any = true;
      const v = b || {};
      out[k] = { x: round1(num(v.x, 0, 100, d.x, 0.1)), y: round1(num(v.y, 0, 100, d.y, 0.1)), a: pick(v.a, ANCHORS, d.a), s: num(v.s, 60, 150, 100), h: k === 'launch' ? false : bool(v.h, false) };
      if (k === 'news') out[k].w = num(v.w, 30, 100, d.w || 96);
      else if (SIZED.includes(k)) { const w = num(v.w, 10, 100, null, 0.1); if (w !== null) out[k].w = round1(w); }
    }
    return any ? out : null;
  }

  /**
   * A clean copy of a theme, or null when it cannot be used. opts.newId: give it a new id (imports) instead of
   * requiring a valid one. Themes from a newer launcher (v > 1) are not read: decodeShare says so.
   */
  function sanitizeTheme(raw, opts) {
    if (!isObj(raw)) return null;
    const o = opts || {};
    const v = num(raw.v, 0, 1e6, NaN);
    if (!(v >= 1)) return null;
    if (v > VERSION) return null;
    const t = migrate(raw, v);
    const id = typeof t.id === 'string' && ID.test(t.id) ? t.id : (o.newId ? newId() : null);
    if (!id) return null;
    const base = pick(t.base, BASES, null);
    if (!base) return null;
    return {
      v: VERSION, id, name: cleanName(t.name) || (o.defaultName || 'カスタム'), base,
      colors: cleanColors(t.colors, base), bg: cleanBg(t.bg, base), shape: cleanShape(t.shape), layout: cleanLayout(t.layout),
    };
  }
  /** Older theme versions become the current one here (only v1 exists so far). */
  function migrate(t, v) {
    switch (v) {
      default: return t;
    }
  }
  /** The stored list: clean entries only, no id twice, at most 20. */
  function sanitizeList(list) {
    if (!Array.isArray(list)) return [];
    const out = [], seen = new Set();
    for (const raw of list.slice(0, 100)) {
      const t = sanitizeTheme(raw);
      if (t && !seen.has(t.id)) { seen.add(t.id); out.push(t); }
      if (out.length >= MAX_THEMES) break;
    }
    return out;
  }

  // ------------------------------------------------------------------ share code
  function b64urlEncode(bytes) {
    let bin = '';
    for (const b of bytes) bin += String.fromCharCode(b);
    return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }
  function b64urlDecode(s) {
    const b = s.replace(/-/g, '+').replace(/_/g, '/');
    const bin = atob(b + '==='.slice((b.length + 3) % 4));
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }
  /** The share code of a theme (without its id and background picture). */
  function encodeShare(theme) {
    const t = sanitizeTheme(theme);
    if (!t) return null;
    delete t.id;
    if (t.bg) t.bg.image = null;
    return 'FZT1:' + b64urlEncode(new TextEncoder().encode(JSON.stringify(t)));
  }
  /** A pasted code: { theme } (a new id, no picture) or { error: 'bad' | 'new-version' }. */
  function decodeShare(code, opts) {
    if (typeof code !== 'string' || code.length > MAX_CODE + 200) return { error: 'bad' };
    const c = code.replace(/\s+/g, '');
    if (!CODE.test(c)) return { error: 'bad' };
    let obj;
    try {
      const bytes = b64urlDecode(c.slice(5));
      if (bytes.length > MAX_JSON) return { error: 'bad' };
      obj = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes));
    } catch { return { error: 'bad' }; }
    if (!isObj(obj)) return { error: 'bad' };
    const v = num(obj.v, 0, 1e6, NaN);
    if (v > VERSION) return { error: 'new-version' };
    const copy = { ...obj, id: null };   // own keys only: a "__proto__" key stays a plain key
    const t = sanitizeTheme(copy, { newId: true, defaultName: opts && opts.defaultName });
    if (!t) return { error: 'bad' };
    if (t.bg) t.bg.image = null;
    return { theme: t };
  }

  // ------------------------------------------------------------------ colours to CSS variables
  const rgbOf = hex => [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16));
  const toHex = rgb => '#' + rgb.map(v => Math.round(Math.min(255, Math.max(0, v))).toString(16).padStart(2, '0')).join('');
  const mix = (a, b, p) => { const x = rgbOf(a), y = rgbOf(b); return toHex(x.map((v, i) => v + (y[i] - v) * p)); };
  const rgba = (hex, a) => `rgba(${rgbOf(hex).join(', ')}, ${Math.round(Math.min(1, Math.max(0, a)) * 1000) / 1000})`;
  function lum(hex) {
    const c = rgbOf(hex).map(v => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); });
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
  }
  /** Every CSS variable a theme may set (applyCustom removes these first). */
  const VARS = ['--cyan', '--magenta', '--grad', '--bg', '--text', '--muted', '--panel', '--panel2', '--line', '--hover', '--track', '--input',
    '--side', '--side2', '--dialog', '--toast', '--on-accent', '--vignette', '--title-filter', '--a1', '--a2', '--a3', '--aop', '--glass-a', '--card-a',
    '--bg-image', '--bg-bright', '--bg-blur', '--tint-a', '--bg-op', '--bg-sat', '--rk', '--font', '--zoom'];
  const ATTRS = ['data-custom', 'data-custombg', 'data-btn', 'data-nomotion', 'data-nostars', 'data-playfg', 'data-light'];

  /**
   * What a (clean) theme does to the page: { vars: [[name, value]], attrs: { name: value } }. Built only from the
   * checked values above: hex colours, numbers and entries of the fixed tables.
   */
  function styleOf(theme) {
    const t = sanitizeTheme(theme);
    const vars = [], attrs = {};
    if (!t) return { vars, attrs };
    attrs['data-custom'] = '';
    const c = t.colors;
    // light or dark: from its own background colour, or (no colours of its own) from its base
    if (c ? lum(c.bg) > 0.4 : t.base === 'white') attrs['data-light'] = '';
    if (c) {
      const light = lum(c.bg) > 0.4;
      const pa = c.panelAlpha / 100;
      vars.push(['--cyan', c.accent], ['--magenta', c.accent2], ['--grad', `linear-gradient(135deg, ${c.accent} 0%, ${mix(c.accent, c.accent2, 0.5)} 55%, ${c.accent2} 100%)`],
        ['--bg', c.bg], ['--text', c.text], ['--muted', c.muted],
        ['--panel', rgba(mix(c.bg, c.text, 0.08), pa)], ['--panel2', rgba(mix(c.bg, c.text, 0.14), Math.min(1, pa + 0.13))],
        ['--line', rgba(c.accent, light ? 0.22 : 0.2)], ['--hover', rgba(c.text, 0.06)], ['--track', rgba(c.text, 0.14)],
        ['--input', light ? '#ffffff' : rgba(mix(c.bg, '#000000', 0.4), 0.6)],
        ['--side', rgba(mix(c.bg, '#000000', light ? 0 : 0.3), 0.72)], ['--side2', rgba(mix(c.bg, '#000000', light ? 0 : 0.3), 0.28)],
        ['--dialog', mix(c.bg, c.text, light ? 0.02 : 0.06)], ['--toast', mix(c.bg, c.text, light ? 0.03 : 0.1)],
        ['--on-accent', lum(c.accent) > 0.35 ? '#0b0d12' : '#ffffff'],
        ['--vignette', light ? 'transparent' : 'rgba(0, 0, 0, 0.55)'],
        ['--title-filter', light ? 'brightness(.22)' : 'drop-shadow(0 2px 0 rgba(0,0,0,.35))'],
        ['--a1', c.accent], ['--a2', c.accent2], ['--a3', mix(c.bg, c.accent, 0.3)], ['--aop', String(c.aurora / 100)],
        ['--glass-a', c.glassAlpha + '%'], ['--card-a', c.cardAlpha + '%']);
      attrs['data-playfg'] = lum(c.accent) > 0.35 ? 'dark' : 'light';
    }
    // no background settings of its own: the base's (so the white base keeps its pale panorama and no stars)
    const b = t.bg || baseBg(t.base);
    {
      attrs['data-custombg'] = '';
      const img = !!(b.image && IMAGE.test(b.image));
      if (img) vars.push(['--bg-image', `url("fzshot://bg/${b.image}.jpg")`]);
      // the white theme shows its panorama faded; an own picture is always shown fully
      const pale = t.base === 'white' && !img;
      vars.push(['--bg-bright', String(b.bright / 100)], ['--bg-blur', b.blur + 'px'], ['--tint-a', String(b.tint / 100)],
        ['--bg-op', pale ? '0.55' : '1'], ['--bg-sat', pale ? '0.9' : '1.1']);
      if (!b.motion) attrs['data-nomotion'] = '';
      if (!b.stars) attrs['data-nostars'] = '';
    }
    const s = t.shape;
    if (s.radius !== 100) vars.push(['--rk', String(s.radius / 100)]);
    if (FONTS[s.font]) vars.push(['--font', FONTS[s.font]]);
    if (s.size !== 100) vars.push(['--zoom', String(s.size / 100)]);
    if (s.button !== 'solid') attrs['data-btn'] = s.button;
    return { vars, attrs };
  }

  // ------------------------------------------------------------------ the page (browser only)
  const doc = typeof document !== 'undefined' ? document : null;
  /** Takes off everything a theme set (the built-in theme's own look stays). */
  function clearCustom() {
    if (!doc) return;
    const r = doc.documentElement;
    for (const v of VARS) r.style.removeProperty(v);
    for (const a of ATTRS) r.removeAttribute(a);
  }
  /** Shows a theme: its base (applyBase, e.g. app.js applyTheme), then its own values on <html>. */
  function applyCustom(theme, applyBase) {
    if (!doc) return null;
    const t = sanitizeTheme(theme);
    clearCustom();
    if (!t) return null;
    if (applyBase) applyBase(t.base);
    const r = doc.documentElement;
    const st = styleOf(t);
    for (const [k, v] of st.vars) r.style.setProperty(k, v);
    for (const [k, v] of Object.entries(st.attrs)) r.setAttribute(k, v);
    return t;
  }

  // ------------------------------------------------------------------ home layout (free placement)
  const ORIGIN = { tl: '0 0', tr: '100% 0', bl: '0 100%', br: '100% 100%' };
  const page = () => doc && doc.getElementById('page-home');
  const blockEl = k => doc && doc.querySelector('[data-hb="' + k + '"]');
  let current = null;   // the layout shown (null: the normal one)

  /** Places the parts (layout object) or brings back the normal layout (null). */
  function setLayout(layout) {
    if (!doc) return;
    const l = cleanLayout(layout);
    current = l;
    doc.body.classList.toggle('free-layout', !!l);
    for (const k of BLOCKS) {
      const e = blockEl(k);
      if (!e) continue;
      if (!l) {
        for (const p of ['--l', '--r', '--t', '--b', '--o', '--s', '--w', '--wp', '--dx', '--dy', '--fit']) e.style.removeProperty(p);
        e.classList.remove('hb-hide');
        continue;
      }
      const b = l[k];
      const right = b.a[1] === 'r', bottom = b.a[0] === 'b';
      e.style.setProperty('--l', right ? 'auto' : b.x + '%');
      e.style.setProperty('--r', right ? round1(100 - b.x) + '%' : 'auto');
      e.style.setProperty('--t', bottom ? 'auto' : b.y + '%');
      e.style.setProperty('--b', bottom ? round1(100 - b.y) + '%' : 'auto');
      e.style.setProperty('--o', ORIGIN[b.a]);
      e.style.setProperty('--s', String(b.s / 100));
      if (k === 'news') e.style.setProperty('--w', String(b.w));
      else if (b.w != null) e.style.setProperty('--wp', b.w + '%'); else e.style.removeProperty('--wp');
      e.classList.toggle('hb-hide', !!b.h);
    }
    if (l) clampSoon();
  }
  const getLayout = () => current;

  /** px in the page's own units (main may be zoomed by the text size). */
  function unitRatio() {
    const p = page();
    if (!p || !p.offsetWidth) return 1;
    return p.getBoundingClientRect().width / p.offsetWidth || 1;
  }
  /**
   * Keeps every part inside the home page: a part that sticks out is moved back (--dx/--dy) and one larger than the
   * page is made smaller (--fit). The stored places do not change, so a larger window shows them as saved again.
   */
  function clampLayout() {
    const p = page();
    if (!doc || !current || !p || !p.offsetWidth) return;
    const els = BLOCKS.map(k => [k, blockEl(k)]).filter(([, e]) => e);
    for (const [, e] of els) { e.style.setProperty('--dx', '0px'); e.style.setProperty('--dy', '0px'); e.style.setProperty('--fit', '1'); }
    const P = p.getBoundingClientRect();
    const z = unitRatio();
    const pad = 8 * z;
    const writes = [];
    for (const [k, e] of els) {
      const r = e.getBoundingClientRect();
      if (!r.width || !r.height) continue;
      const a = current[k].a;
      const fit = Math.min(1, (P.width - 2 * pad) / r.width, (P.height - 2 * pad) / r.height);
      // the anchor corner stays put while the part is made smaller
      const w = r.width * fit, h = r.height * fit;
      let left = a[1] === 'r' ? r.right - w : r.left;
      let top = a[0] === 'b' ? r.bottom - h : r.top;
      let dx = 0, dy = 0;
      if (left < P.left + pad) dx = P.left + pad - left; else if (left + w > P.right - pad) dx = P.right - pad - (left + w);
      if (top < P.top + pad) dy = P.top + pad - top; else if (top + h > P.bottom - pad) dy = P.bottom - pad - (top + h);
      writes.push([e, dx / z, dy / z, fit]);
    }
    for (const [e, dx, dy, fit] of writes) {
      e.style.setProperty('--dx', dx.toFixed(1) + 'px');
      e.style.setProperty('--dy', dy.toFixed(1) + 'px');
      e.style.setProperty('--fit', fit.toFixed(3));
    }
  }
  let clampQueued = false;
  function clampSoon() {
    if (clampQueued || typeof requestAnimationFrame === 'undefined') return;
    clampQueued = true;
    requestAnimationFrame(() => { clampQueued = false; clampLayout(); });
  }
  if (doc && typeof ResizeObserver !== 'undefined') {
    // the page, and each part: a part whose content grows (launch status, a longer name) is kept inside too.
    // Moving and scaling (translate/scale) do not change these sizes, so clamping does not call itself again.
    const watch = () => {
      const p = page();
      if (!p) return;
      const ro = new ResizeObserver(() => { if (current) clampSoon(); });
      ro.observe(p);
      for (const k of BLOCKS) { const e = blockEl(k); if (e) ro.observe(e); }
    };
    if (doc.readyState === 'loading') doc.addEventListener('DOMContentLoaded', watch); else watch();
  }

  /** Where a box is, as a stored place: the corner nearest to the page's corner of its quarter. */
  function placeOf(r, P) {
    const cx = (r.left + r.width / 2 - P.left) / P.width, cy = (r.top + r.height / 2 - P.top) / P.height;
    const a = (cy < 0.5 ? 't' : 'b') + (cx < 0.5 ? 'l' : 'r');
    const x = ((a[1] === 'r' ? r.right : r.left) - P.left) / P.width * 100;
    const y = ((a[0] === 'b' ? r.bottom : r.top) - P.top) / P.height * 100;
    return { x: round1(Math.min(100, Math.max(0, x))), y: round1(Math.min(100, Math.max(0, y))), a };
  }
  /** The normal layout as it is on screen now, as a layout object (to start moving parts from there). */
  function captureLayout() {
    const p = page();
    if (!p) return null;
    const P = p.getBoundingClientRect();
    const out = {};
    for (const k of BLOCKS) {
      const e = blockEl(k);
      let rect = null;
      if (e) {
        if (getComputedStyle(e).display === 'contents') {
          // a wrapper: the box around its children
          const kids = [...e.children].map(c => c.getBoundingClientRect()).filter(r => r.width && r.height);
          if (kids.length) {
            const l = Math.min(...kids.map(r => r.left)), t = Math.min(...kids.map(r => r.top));
            const rr = Math.max(...kids.map(r => r.right)), b = Math.max(...kids.map(r => r.bottom));
            rect = { left: l, top: t, right: rr, bottom: b, width: rr - l, height: b - t };
          }
        } else {
          const r = e.getBoundingClientRect();
          if (r.width && r.height) rect = r;
        }
      }
      const d = BLOCK_DEFAULT[k];
      out[k] = rect ? Object.assign(placeOf(rect, P), { s: 100, h: false }) : { x: d.x, y: d.y, a: d.a, s: 100, h: false };
      if (k === 'news') out[k].w = rect ? Math.round(Math.min(100, Math.max(30, rect.width / P.width * 100))) : d.w;
      else if (SIZED.includes(k) && rect) out[k].w = round1(Math.min(100, Math.max(10, rect.width / P.width * 100)));
    }
    return cleanLayout(out);
  }

  const api = {
    VERSION, BASES, LOOK, FONTS, SIZES, BUTTONS, BLOCKS, ANCHORS, MAX_THEMES, MAX_CODE, MAX_JSON,
    sanitizeTheme, sanitizeList, cleanLayout, baseColors, baseBg, baseShape, newId, cleanName,
    encodeShare, decodeShare, styleOf, lum, mix,
    applyCustom, clearCustom, setLayout, getLayout, clampLayout, clampSoon, captureLayout, placeOf, blockEl, page,
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.FzTheme = api;
})(typeof window !== 'undefined' ? window : globalThis);
