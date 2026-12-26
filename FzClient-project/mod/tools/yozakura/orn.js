'use strict';
// 雲のふち (cloud edges): the ornaments of the game's menus, drawn for FzClient
//   svg    a complete SVG, white with alpha only (the drawing is a grey picture used as a mask on one white rectangle)
//   ox,oy  the point of the texture that lies on its anchor (a panel corner, or the middle)
//   tint   shade = the panel's dark colour, bloom = the accent made pale, accent = the accent, second = the second accent
// A branch is one scene drawn in three layers of the same size: *_shade (wood and the dark under the petals), *_bloom, *_heart.
(function () {
  const ORN = {};
  let seed = 1;
  const rnd = () => { seed = (seed + 0x6D2B79F5) | 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
  const R = (a, b) => a + (b - a) * rnd();
  const f = n => +n.toFixed(1), f2 = n => +n.toFixed(3);
  const RAD = Math.PI / 180;
  const wrap = (w, h, vx, vy, defs, body) => `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="${vx} ${vy} ${w} ${h}"><defs>${defs}<mask id="m" maskUnits="userSpaceOnUse" x="${vx}" y="${vy}" width="${w}" height="${h}">${body}</mask></defs><rect x="${vx}" y="${vy}" width="${w}" height="${h}" fill="#fff" mask="url(#m)"/></svg>`;
  const G = v => { const n = Math.round(Math.max(0, Math.min(1, v)) * 255); return `rgb(${n},${n},${n})`; };

  /* ---------- the petal: 100 units long, base at 0,0, notched tip */
  const petal = (h, n, k = 0) => `M0,0C${f(-h * .75 + k)},-16 ${f(-h * 1.42 + k)},-62 ${f(-h * .74 + k)},-88C${f(-h * .5 + k)},-99 ${f(-h * .2 + k)},-101 ${f(k * 1.3)},${-100 + n}C${f(h * .2 + k)},-101 ${f(h * .5 + k)},-99 ${f(h * .74 + k)},-88C${f(h * 1.42 + k)},-62 ${f(h * .75 + k)},-16 0,0Z`;
  const SHAPES = [petal(41, 15), petal(37, 11, 4), petal(44, 18, -3), petal(27, 9, 2)];
  const VEINS = 'M0,-14C-2,-40 -2,-62 -1,-78M-3,-18C-12,-40 -17,-58 -17,-76M3,-18C12,-40 17,-58 17,-76M-5,-20C-20,-38 -28,-50 -30,-64M5,-20C20,-38 28,-50 30,-64';
  function grad(id, stops) { return `<radialGradient id="${id}" gradientUnits="userSpaceOnUse" cx="0" cy="0" r="104">${stops.map(s => `<stop offset="${s[0]}" stop-color="${G(s[1])}"/>`).join('')}</radialGradient>`; }
  // stamens and sepals (fixed drawing, turned with each blossom)
  const ST = (() => { seed = 77; const o = []; for (let i = 0; i < 15; i++) { const a = (i * 24 + R(-7, 7)) * RAD, l = i % 2 ? R(36, 46) : R(22, 32); o.push([Math.sin(a) * l, -Math.cos(a) * l, Math.sin(a + .16) * l * .5, -Math.cos(a + .16) * l * .5]); } return o; })();
  const stLines = ST.map(p => `M0,0Q${f(p[2])},${f(p[3])} ${f(p[0])},${f(p[1])}`).join('');
  const stDots = r => ST.map(p => `<circle cx="${f(p[0])}" cy="${f(p[1])}" r="${r}"/>`).join('');
  const SEPAL = [0, 72, 144, 216, 288].map(a => { const p = (l, d) => `${f(Math.sin((a + d) * RAD) * l)},${f(-Math.cos((a + d) * RAD) * l)}`; return `M0,0L${p(16, -32)}L${p(40, 0)}L${p(16, 32)}Z`; }).join('');
  // young leaf, 100 long, fine teeth, drawn-out tip
  const LEAF = (() => { const l = [], r = [], n = 13; for (let i = 0; i <= n; i++) { const t = i / n, w = 25 * Math.pow(Math.sin(Math.PI * Math.pow(t, .72)), .9) * (t > .82 ? .72 : 1); const y = -t * 100, c = Math.sin(t * 2.2) * 9; l.push([c - w, y]); r.push([c + w, y]); if (i < n && i > 1) { l.push([c - w * .9 - .3, y - 6]); r.push([c + w * .9 + .3, y - 6]); } } return 'M0,0L' + l.map(p => f(p[0]) + ',' + f(p[1])).join('L') + 'L' + r.reverse().map(p => f(p[0]) + ',' + f(p[1])).join('L') + 'Z'; })();
  const LEAFV = 'M0,0C5,-30 9,-60 8,-94' + [20, 34, 48, 62].map(y => `M${f(Math.sin(y / 100 * 2.2) * 8)},${-y}l-15,-12M${f(Math.sin(y / 100 * 2.2) * 8)},${-y}l15,-12`).join('');

  /* ---------- the parts, drawn differently in each layer; the scene only says where they are */
  function parts(layer) {
    let d = '', css = '';
    const P = SHAPES;
    if (layer === 'bloom') {
      d += grad('a', [[0, .2], [.2, .42], [.46, .8], [.74, .97], [1, 1]]) + grad('b', [[0, .12], [.3, .26], [.62, .55], [.88, .84], [1, .95]]);
      P.forEach((p, i) => {
        d += `<g id="p${i}"><path d="${p}" fill="#000" stroke="#000" stroke-width="7"/><path d="${p}" fill="url(#a)"/><path class="v" d="${VEINS}"/></g>`;
        d += `<g id="q${i}"><path d="${p}" fill="#000" stroke="#000" stroke-width="7"/><path d="${p}" fill="url(#b)"/><path class="v" d="${VEINS}"/></g>`;
        d += `<path id="k${i}" d="${p}" fill="#000"/>`;
      });
      d += `<g id="st"><g fill="#fff">${stDots(3.6)}</g></g><path id="se" d="${SEPAL}" fill="${G(.12)}"/>`;
      d += `<g id="bud"><path d="M0,6C-34,-10 -34,-62 0,-92C34,-62 34,-10 0,6Z" fill="#000" stroke="#000" stroke-width="8"/><path d="M0,6C-34,-10 -34,-62 0,-92C34,-62 34,-10 0,6Z" fill="url(#a)"/><path d="M-3,0C-18,-34 -8,-66 0,-90C16,-60 14,-26 6,0" fill="none" stroke="#000" stroke-width="6" opacity=".55"/></g>`;
      d += `<path id="cal" d="M-15,12C-20,-8 -20,-22 -23,-38L-6,-20L0,-42L7,-20L23,-38C20,-22 20,-8 15,12Q0,26 -15,12Z" fill="${G(.08)}" stroke="#000" stroke-width="5"/>`;
      d += `<g id="leaf"><path d="${LEAF}" fill="${G(.36)}" stroke="${G(.62)}" stroke-width="4" stroke-linejoin="round"/><path d="${LEAFV}" fill="none" stroke="${G(.42)}" stroke-width="3.4"/></g>`;
      css = `.w{fill:${G(.07)}}.r{fill:none;stroke:${G(.6)};stroke-linecap:round}.r2{fill:none;stroke:${G(.26)};stroke-linecap:round}.s{fill:none;stroke:${G(.1)};stroke-width:2.4;stroke-linecap:round}.v{fill:none;stroke:#000;stroke-width:2.6;opacity:.2;stroke-linecap:round}`;
    } else if (layer === 'heart') {
      d += grad('a', [[0, .95], [.16, .8], [.36, .42], [.6, .16], [.84, .05], [1, .02]]) + grad('b', [[0, 1], [.3, .9], [.65, .6], [1, .34]]);
      P.forEach((p, i) => {
        d += `<g id="p${i}"><path d="${p}" fill="#000" stroke="#000" stroke-width="7"/><path d="${p}" fill="url(#a)"/></g>`;
        d += `<g id="q${i}"><path d="${p}" fill="#000" stroke="#000" stroke-width="7"/><path d="${p}" fill="url(#b)"/></g>`;
        d += `<path id="k${i}" d="${p}" fill="#000"/>`;
      });
      d += `<g id="st"><path d="${stLines}" fill="none" stroke="#fff" stroke-width="3"/><g fill="#000">${stDots(3.6)}</g></g><path id="se" d="${SEPAL}" fill="${G(.85)}"/>`;
      d += `<g id="bud"><path d="M0,6C-34,-10 -34,-62 0,-92C34,-62 34,-10 0,6Z" fill="url(#b)"/></g>`;
      d += `<path id="cal" d="M-15,12C-20,-8 -20,-22 -23,-38L-6,-20L0,-42L7,-20L23,-38C20,-22 20,-8 15,12Q0,26 -15,12Z" fill="${G(.62)}" stroke="#000" stroke-width="5"/>`;
      d += `<path id="leaf" d="${LEAF}" fill="${G(.05)}"/>`;
      css = `.w{fill:#000}.r,.r2{display:none}.s{fill:none;stroke:${G(.55)};stroke-width:1.7;stroke-linecap:round}`;
    } else {
      P.forEach((p, i) => { d += `<path id="p${i}" d="${p}" fill="${G(.9)}" stroke="${G(.9)}" stroke-width="13"/><use id="q${i}" href="#p${i}"/><g id="k${i}"/>`; });
      d += `<g id="st"/><g id="se"/><path id="bud" d="M0,6C-34,-10 -34,-62 0,-92C34,-62 34,-10 0,6Z" fill="${G(.9)}" stroke="${G(.9)}" stroke-width="13"/>`;
      d += `<path id="cal" d="M-15,12C-20,-8 -20,-22 -23,-38L-6,-20L0,-42L7,-20L23,-38C20,-22 20,-8 15,12Q0,26 -15,12Z" fill="${G(.95)}" stroke="${G(.95)}" stroke-width="10"/>`;
      d += `<path id="leaf" d="${LEAF}" fill="${G(.85)}" stroke="${G(.85)}" stroke-width="10"/>`;
      css = `.w{fill:${G(.97)}}.r,.r2{display:none}.s{fill:none;stroke:${G(.95)};stroke-width:3.4;stroke-linecap:round}`;
    }
    return `<style>${css}</style>` + d;
  }

  /* ---------- wood */
  function curve(pts, w0, w1, rough) {
    const out = [], n = pts.length; let s = 0; const ph = R(0, 9);
    for (let i = 0; i < n - 1; i++) {
      const a = pts[Math.max(0, i - 1)], b = pts[i], c = pts[i + 1], d = pts[Math.min(n - 1, i + 2)];
      const len = Math.hypot(c[0] - b[0], c[1] - b[1]), m = Math.max(3, Math.round(len / 4));
      for (let j = 0; j < m + (i === n - 2 ? 1 : 0); j++) {
        const t = j / m, t2 = t * t, t3 = t2 * t;
        const q = k => .5 * (2 * b[k] + (c[k] - a[k]) * t + (2 * a[k] - 5 * b[k] + 4 * c[k] - d[k]) * t2 + (3 * b[k] - a[k] - 3 * c[k] + d[k]) * t3);
        out.push({ x: q(0), y: q(1), s }); s += len / m;
      }
    }
    out.forEach((p, i) => {
      const a = out[Math.max(0, i - 1)], b = out[Math.min(out.length - 1, i + 1)], l = Math.hypot(b.x - a.x, b.y - a.y) || 1;
      p.dx = (b.x - a.x) / l; p.dy = (b.y - a.y) / l; p.t = i / (out.length - 1);
      const base = w0 + (w1 - w0) * Math.pow(p.t, .8);
      p.w = base * (1 + rough * (.5 * Math.sin(p.s / 13 + ph) + .5 * Math.sin(p.s / 5.7 + ph * 2)));
      p.wa = p.w * (1 + rough * .7 * Math.sin(p.s / 7.3 + ph * 3)); p.wb = p.w * (1 + rough * .7 * Math.sin(p.s / 8.9 + ph * 5));
    });
    return out;
  }
  function limb(S, pts, w0, w1, rough = .12) {
    const c = curve(pts, w0, w1, rough), L = [], Q = [];
    c.forEach(p => { L.push(f(p.x + p.dy * p.wa / 2) + ',' + f(p.y - p.dx * p.wa / 2)); Q.push(f(p.x - p.dy * p.wb / 2) + ',' + f(p.y + p.dx * p.wb / 2)); });
    let o = `<path class="w" d="M${L.join('L')}L${Q.reverse().join('L')}Z"/>`;
    // moonlight on the upper side, broken here and there; a few bark lines on thick wood
    const side = c[c.length >> 1].dx > 0 ? 1 : -1; let run = [], gap = 0;
    const flush = () => { if (run.length > 3) { const w = Math.max(1.5, Math.min(2.4, run[run.length >> 1].w * .16)); o += `<path class="r" stroke-width="${f(w)}" d="M${run.map(p => f(p.x + side * p.dy * (p.w / 2 - 1)) + ',' + f(p.y - side * p.dx * (p.w / 2 - 1))).join('L')}"/>`; } run = []; };
    c.forEach(p => { if (gap > 0) { gap--; return; } run.push(p); if (rnd() < .05) { flush(); gap = 2 + (rnd() * 3 | 0); } }); flush();
    if (w0 > 9) for (let i = 4; i < c.length - 6; i += 3 + (rnd() * 5 | 0)) { const p = c[i], q = c[i + 2 + (rnd() * 3 | 0)]; if (!q || p.w < 8) continue; const k = R(-.22, .34); o += `<path class="r2" stroke-width="1.5" d="M${f(p.x - side * p.dy * p.w * k)},${f(p.y + side * p.dx * p.w * k)}L${f(q.x - side * q.dy * q.w * k)},${f(q.y + side * q.dx * q.w * k)}"/>`; }
    S.wood.push(o); return c;
  }

  /* ---------- blossoms */
  const use = (id, tr, extra = '') => `<use href="#${id}" transform="${tr}"${extra}/>`;
  const mat = (x, y, r, rot, tilt, ax) => { const s = r / 100, c = Math.cos(ax * RAD), n = Math.sin(ax * RAD); return `matrix(${f2(s * (c * c + tilt * n * n))},${f2(s * c * n * (1 - tilt))},${f2(s * c * n * (1 - tilt))},${f2(s * (n * n + tilt * c * c))},${f(x)},${f(y)})rotate(${f(rot)})`; };
  function open(x, y, r, dim, pink, back) {
    const rot = R(0, 72), tilt = R(.68, 1), ax = R(0, 180), q = pink ? 'q' : 'p'; let o = '';
    const order = rnd() < .5 ? [0, 2, 4, 1, 3] : [1, 3, 0, 2, 4];
    for (const i of order) { const a = i * 72 + R(-5, 5), v = rnd() * 3 | 0, sc = R(.94, 1.04), t = mat(x, y, r, rot, tilt, ax) + `rotate(${f(a)})scale(${f2(sc)})`; o += use(q + v, t); const k = dim + R(0, .16); if (k > .05) o += use('k' + v, t, ` opacity="${f2(k)}"`); }
    return o + (back ? use('se', mat(x, y, r, rot + 36, tilt, ax)) : r > 7 ? use('st', mat(x, y, r * (r < 13 ? 1.15 : 1), rot, tilt, ax), dim > .4 ? ' opacity=".7"' : '') : '');
  }
  function half(x, y, r, dir, dim, pink) {   // seen from the side; dir = where it opens (degrees, 0 = up)
    const q = pink ? 'q' : 'p', s = r * 1.12; let o = '';
    const bx = x - Math.sin(dir * RAD) * r * .42, by = y + Math.cos(dir * RAD) * r * .42;
    for (const [a, k, v] of [[-26, .3, 1], [26, .3, 1], [-52, .1, 3], [52, .1, 3], [0, 0, 1]]) { const t = `translate(${f(bx)},${f(by)})rotate(${f(dir + a + R(-4, 4))})scale(${f2(s / 100 * (v === 3 ? .92 : 1))})`; o += use(q + v, t); if (k + dim > .05) o += use('k' + v, t, ` opacity="${f2(Math.min(.85, k + dim))}"`); }
    return o + use('cal', `translate(${f(bx)},${f(by)})rotate(${f(dir)})scale(${f2(s / 118)})`);
  }
  const bud = (x, y, r, dir) => { const t = `translate(${f(x)},${f(y)})rotate(${f(dir)})scale(${f2(r / 100)})`; return use('bud', t) + use('cal', t); };
  const leaf = (x, y, r, dir, flip) => use('leaf', `translate(${f(x)},${f(y)})rotate(${f(dir)})scale(${f2(r / 100 * (flip ? -1 : 1))},${f2(r / 100)})`);

  // a spur with its umbel: n blossoms around (x,y), the big bright ones in front; ok(x,y,r) keeps the room of the panel free
  function cluster(S, x, y, n, r0, r1, o = {}) {
    const sp = o.spread || 1, fl = [];
    for (let i = 0, tr = 0; i < n && tr < 90; tr++) {
      const big = i / n, r = r0 + (r1 - r0) * Math.pow(big, .8) * R(.86, 1.1);
      const a = R(0, 6.283), d = Math.sqrt(rnd()) * r1 * (1.05 + .42 * Math.sqrt(n)) * sp * (1.1 - big * .45);
      const px = x + Math.cos(a) * d * 1.12, py = y + Math.sin(a) * d * .86;
      if (!S.ok(px, py, r)) continue;
      if (S.fl.concat(fl).some(q => Math.hypot(q.x - px, q.y - py) < (q.r + r) * (i < n * .3 ? .5 : .74))) continue;
      const e = { x: px, y: py, r, big, k: rnd(), dir: Math.atan2(px - x, -(py - y)) / RAD }; fl.push(e); S.fl.push(e); i++;
    }
    let st = '', b = '';
    fl.forEach(p => { const mx = (x + p.x) / 2 + R(-4, 4), my = (y + p.y) / 2 + R(-5, 1); st += `<path class="s" d="M${f(x)},${f(y)}Q${f(mx)},${f(my)} ${f(p.x)},${f(p.y)}"/>`; });
    if (o.leaves) for (let i = 0; i < o.leaves; i++) { const a = R(0, 360), l = R(1.5, 2.1) * r1; if (S.ok(x + Math.sin(a * RAD) * l * .9, y - Math.cos(a * RAD) * l * .9, 5)) b += leaf(x, y, l, a, rnd() < .5); }
    fl.sort((p, q) => p.r - q.r).forEach(p => {
      const dim = p.big < .34 ? R(.1, .24) : p.big < .67 ? R(0, .08) : 0, pink = p.k < (S.pink || .22);
      const kind = p.k > .84 && p.big < .9 ? 'half' : 'open';
      b += kind === 'half' ? half(p.x, p.y, p.r * .95, p.dir, dim * .8, rnd() < .5) : open(p.x, p.y, p.r, dim, pink, p.k > .72 && p.k <= .84 && p.big < .7);
    });
    S.bloom.push([y + n * 2, st + b]);
  }
  function buds(S, x, y, n, dir, r) { let o = ''; for (let i = 0; i < n; i++) { const a = dir + (i - (n - 1) / 2) * R(24, 38) + R(-8, 8), l = r * R(1.1, 1.9), px = x + Math.sin(a * RAD) * l, py = y - Math.cos(a * RAD) * l; if (!S.ok(px, py, r * .5)) continue; const aa = a * .7 + (dir > 0 ? 40 : -40) * .3; o += `<path class="s" d="M${f(x)},${f(y)}Q${f((x + px) / 2)},${f((y + py) / 2 - 2)} ${f(px)},${f(py)}"/>` + bud(px, py, r * R(.85, 1.1), aa); } S.bloom.push([y, o]); }
  // a twig from a point of a limb; bends towards the light, ends in buds or an umbel
  function twig(S, p, ang, len, w, end) {
    const pts = [[p.x, p.y]]; let a = ang, x = p.x, y = p.y; const n = 3 + (len > 60 ? 1 : 0);
    for (let i = 0; i < n; i++) { x += Math.sin(a * RAD) * len / n; y -= Math.cos(a * RAD) * len / n; pts.push([x, y]); a += R(-20, 20) + (end.bend || 0); }
    const c = limb(S, pts, w, 1.6, .1), e = c[c.length - 1], d = Math.atan2(e.dx, -e.dy) / RAD;
    return { c, e, d };
  }
  function branch(name, box, build, fade) {   // box: [x0,y0,x1,y1] in anchor coordinates
    const S = { wood: [], bloom: [], fl: [], ok: () => true }; build(S);
    const body = S.wood.join('') + S.bloom.sort((a, b) => a[0] - b[0]).map(b => b[1]).join('');
    const [x0, y0, x1, y1] = box, w = x1 - x0, h = y1 - y0;
    for (const l of ['shade', 'bloom', 'heart']) ORN[name + '_' + l] = { w, h, ox: -x0, oy: -y0, tint: l === 'heart' ? 'second' : l, svg: wrap(w, h, x0, y0, parts(l) + (fade ? `<linearGradient id="fg" gradientUnits="userSpaceOnUse" x1="${fade[0]}" y1="0" x2="${fade[1]}" y2="0"><stop offset="0" stop-color="#000"/><stop offset="1" stop-color="#fff"/></linearGradient><mask id="fm" maskUnits="userSpaceOnUse" x="${x0}" y="${y0}" width="${w}" height="${h}"><rect x="${x0}" y="${y0}" width="${w}" height="${h}" fill="url(#fg)"/></mask>` : ''), fade ? `<g mask="url(#fm)">${body}</g>` : body) };
  }

  /* ==================================================================================================
     雲形: every scene is written in the game's VIRTUAL PIXELS around an anchor (0,0) and blown up by U
     ================================================================================================== */
  const U = 2.8; ORN.U = U;
  const P = a => a.map(p => [p[0] * U, p[1] * U]);
  const near = (c, k, v) => c.reduce((b, p) => Math.abs(p[k] - v * U) < Math.abs(b[k] - v * U) ? p : b);
  const V = S => ({
    S, limb: (pts, w0, w1) => limb(S, P(pts), w0 * U, w1 * U, .13),
    cl: (x, y, n, r0, r1, o) => cluster(S, x * U, y * U, n, r0 * U, r1 * U, o),
    buds: (x, y, n, dir, r) => buds(S, x * U, y * U, n, dir, r * U),
    twig: (c, k, v, ang, len, w, end) => { const t = twig(S, near(c, k, v), ang, len * U, w * U, end || {}); t.x = t.e.x / U; t.y = t.e.y / U; return t; },
    ok: fn => { S.ok = (x, y, r) => fn(x / U, y / U, r / U); }
  });
  const scene = (name, box, build, fade) => branch(name, box.map(v => v * U), S => build(V(S), S), fade && fade.map(v => v * U));   // fade = [x where it is gone, x where it is whole]

  /* 1. the branch in front of the moon (0,0 = left end of the cloud bar it comes out of; grows to the left) */
  scene('moonbough', [-92, -34, 44, 30], (v, S) => {
    seed = 24; S.pink = .3;
    v.ok((x, y, r) => y + r < 8);
    const m = v.limb([[42, 7], [18, 2], [2, 0], [-16, 0], [-34, 5], [-54, 1], [-72, 4]], 4, .8);
    v.cl(9, -4, 8, 4.4, 9.4, { leaves: 3 });
    let t = v.twig(m, 'x', -16, -34, 15, 1.2, { bend: 12 }); v.buds(t.x, t.y, 3, t.d, 3.6);
    v.cl(-59, -1, 4, 3.8, 7, { leaves: 2 });
    t = v.twig(m, 'x', -40, -20, 9, 1, { bend: -12 }); v.buds(t.x, t.y, 2, t.d, 3.2);
    v.buds(-72, 4, 3, -80, 3.6);
  }, [40, 12]);

  /* 2. the bough along the top edge (0,0 = right end of the bank it comes out of; grows to the right) */
  scene('topbough', [-40, -34, 178, 26], (v, S) => {
    seed = 7; S.pink = .27;
    v.ok((x, y, r) => y + r < 13 && y - r > -32);
    const m = v.limb([[-42, 2], [-14, 5], [12, 0], [40, 5], [70, -2], [100, 3], [130, -3], [158, 0]], 5.2, .8);
    v.cl(6, 0, 9, 4.8, 9.4, { leaves: 3 });
    let t = v.twig(m, 'x', 30, 42, 19, 1.8, { bend: 10 }); v.cl(t.x, t.y, 4, 4, 7, { leaves: 1 });
    v.cl(48, 3, 5, 4, 7.6, { leaves: 2 });
    t = v.twig(m, 'x', 66, 34, 17, 1.4, { bend: 12 }); v.buds(t.x, t.y, 3, t.d, 4);
    v.cl(84, 0, 5, 4, 7.4, { leaves: 1 });
    t = v.twig(m, 'x', 104, 46, 16, 1.2, { bend: 8 }); v.cl(t.x, t.y, 2, 3.4, 5.2);
    v.cl(122, -1, 3, 3.6, 5.8, { leaves: 1 }); v.buds(158, 0, 3, 88, 4);
  }, [-38, -6]);

  /* 3. the spray under the clouds at the bottom right (0,0 = right end of the lowest bar; grows to the right) */
  scene('lowspray', [-46, -26, 70, 26], (v, S) => {
    seed = 11; S.pink = .28;
    v.ok((x, y, r) => y + r < 17);
    const m = v.limb([[-48, 2], [-22, 6], [0, 2], [20, 7], [40, 4], [56, 8]], 4.2, .8);
    v.cl(0, 2, 8, 4.4, 8.4, { leaves: 3 });
    v.cl(24, 6, 4, 3.6, 6, { leaves: 1 }); v.cl(-24, 6, 3, 3.6, 5.4, { leaves: 1 });
    v.buds(56, 8, 3, 96, 3.8);
  }, [-46, -14]);

  /* 4. hanging twig at the right side (0,0 = under the bar it hangs from) */
  scene('hang', [-14, -16, 16, 84], (v, S) => {
    seed = 5; S.pink = .3;
    v.ok((x, y, r) => x - r > -13 && x + r < 14 && y - r > -4);
    const m = v.limb([[2, -3], [1, 6], [3, 20], [-2, 38], [1, 56], [-1, 68]], 1.8, .7);
    v.cl(1, 7, 5, 4.4, 7.4, { leaves: 2 }); v.cl(1, 31, 3, 3.8, 5.6, { leaves: 1 }); v.cl(-1, 50, 1, 3.4, 4.2); v.buds(-1, 68, 3, 182, 3.8);
  });

  /* 4b. a small tuft at the lower left corner (0,0 = left end of the lowest bars) */
  scene('cornersprig', [-22, -20, 60, 24], (v, S) => {
    seed = 58; S.pink = .42;
    v.ok((x, y, r) => y + r < 18 && x - r > -19);
    const m = v.limb([[56, 4], [36, 7], [16, 3], [0, 0], [-14, -5]], 3, .8);
    v.cl(3, 0, 8, 4, 8.4, { leaves: 3 });
    v.cl(27, 7, 2, 3.4, 5); v.buds(-14, -5, 2, -60, 3.4);
  }, [56, 34]);

  /* 5. a small twig with one open blossom for a cloud corner (0,0 = the middle of the blossom) */
  scene('sprig', [-36, -10, 14, 12], (v, S) => {
    seed = 9; S.pink = 0;
    v.limb([[-34, 1.6], [-22, -.6], [-10, 1], [0, 0]], 1.3, .7);
    v.buds(-20, -.6, 1, -20, 2.6); v.buds(-29, 1, 1, -64, 2.4);
    S.bloom.push([-1, leaf(0, 0, 11 * U, 104, false) + leaf(0, 0, 9 * U, -128, true)]);
    S.bloom.push([1, open(-9 * U, 0, 3.6 * U, .04, true, false) + open(0, 0, 6.2 * U, 0, false, false)]);
  });
  /* 6. single blossoms: large (knob, corners), small; a pair; a closed bud */
  const solo = (name, r, fn) => { for (const l of ['shade', 'bloom', 'heart']) { const w = r * 2 * U; ORN[name + '_' + l] = { w, h: w, ox: w / 2, oy: w / 2, tint: l === 'heart' ? 'second' : l, svg: wrap(w, w, -w / 2, -w / 2, parts(l), fn()) }; } };
  let keep; seed = 5; keep = open(0, 0, 10 * U, 0, false, false); solo('flower', 11.2, () => keep);
  seed = 12; keep = open(0, 0, 10 * U, 0, true, false); solo('flowerP', 11.2, () => keep);
  seed = 40; keep = half(0, 1 * U, 9 * U, 24, 0, false); solo('halfF', 11.2, () => keep);
  keep = bud(0, 4 * U, 9 * U, 20); solo('budF', 7, () => keep);
  // the knob of switches and sliders: a small full moon (radius 5 virtual pixels), its seas let the dark ground under it through
  (() => {
    const r = 5 * U, w = 2 * (r + 2 * U), box = { w, h: w, ox: w / 2, oy: w / 2 }, disc = (q, v) => `<circle r="${f2(q)}" fill="${G(v)}"/>`;
    const sea = (x, y, a, b, t) => `<ellipse cx="${f2(x * r)}" cy="${f2(y * r)}" rx="${f2(a * r)}" ry="${f2(b * r)}" transform="rotate(${t} ${f2(x * r)} ${f2(y * r)})" fill="${G(.70)}"/>`;
    ORN.knob_shade = Object.assign({ tint: 'shade', svg: wrap(w, w, -w / 2, -w / 2, '', disc(r - .12 * U, 1)) }, box);
    ORN.knob_bloom = Object.assign({ tint: 'bloom', svg: wrap(w, w, -w / 2, -w / 2, `<radialGradient id="kd" gradientUnits="userSpaceOnUse" cx="${f2(-.3 * r)}" cy="${f2(-.35 * r)}" r="${f2(1.6 * r)}"><stop offset="0" stop-color="${G(1)}"/><stop offset=".62" stop-color="${G(.98)}"/><stop offset="1" stop-color="${G(.80)}"/></radialGradient>`,
      `<circle r="${f2(r)}" fill="url(#kd)"/>` + sea(-.30, -.12, .27, .34, 24) + sea(.34, .30, .24, .19, -12) + sea(.18, -.52, .15, .11, 10)) }, box);
    const g = 11 * U;
    ORN.glow = { w: 2 * g, h: 2 * g, ox: g, oy: g, tint: 'moon', svg: wrap(2 * g, 2 * g, -g, -g, `<radialGradient id="gl" gradientUnits="userSpaceOnUse" cx="0" cy="0" r="${f2(g)}"><stop offset="0" stop-color="${G(.9)}"/><stop offset=".36" stop-color="${G(.72)}"/><stop offset=".6" stop-color="${G(.26)}"/><stop offset=".82" stop-color="${G(.06)}"/><stop offset="1" stop-color="#000"/></radialGradient>`, `<circle r="${f2(g)}" fill="url(#gl)"/>`) };
  })();

  /* 7. loose petals */
  const small = (name, w, h, body, tint, layer) => { ORN[name] = { w, h, ox: w / 2, oy: h / 2, tint, svg: wrap(w, h, 0, 0, parts(layer), body) }; };
  small('petalA', 30, 34, use('p0', 'translate(15,31)scale(.28)'), 'bloom', 'bloom');
  small('petalB', 34, 30, '<g transform="translate(17,15)rotate(64)scale(.3,.17)"><use href="#p2" y="50"/></g>', 'bloom', 'bloom');
  small('petalC', 28, 30, use('q1', 'translate(13,27)scale(.24)'), 'second', 'heart');

  /* 8. the moon: disc with seas, halo; r = 30 of a texture 120 x 120 (virtual px) */
  (() => {
    const s = 480, c = s / 2, r = 120; seed = 31; let sea = '';
    [[-50, -28, 32, 42], [-28, -58, 32, 21], [-66, 16, 21, 28], [-31, 37, 26, 16], [21, -50, 22, 19], [37, -19, 24, 20], [60, 3, 17, 22], [47, 27, 14, 11], [74, -40, 9, 12], [-12, -4, 27, 22], [8, 62, 15, 9], [5, -86, 36, 6]].forEach(([x, y, a, b]) => { sea += `<ellipse cx="${c + x}" cy="${c + y}" rx="${a}" ry="${b}" transform="rotate(${f(R(-30, 30))} ${c + x} ${c + y})"/>`; });
    const defs = `<radialGradient id="h" gradientUnits="userSpaceOnUse" cx="${c}" cy="${c}" r="${c}"><stop offset="0" stop-color="${G(.5)}"/><stop offset=".5" stop-color="${G(.42)}"/><stop offset=".62" stop-color="${G(.2)}"/><stop offset=".8" stop-color="${G(.06)}"/><stop offset="1" stop-color="#000"/></radialGradient>
      <radialGradient id="d" gradientUnits="userSpaceOnUse" cx="${c - 22}" cy="${c - 26}" r="${r + 36}"><stop offset="0" stop-color="${G(1)}"/><stop offset=".7" stop-color="${G(.93)}"/><stop offset="1" stop-color="${G(.8)}"/></radialGradient>
      <filter id="b" x="-20%" y="-20%" width="140%" height="140%"><feGaussianBlur stdDeviation="6"/></filter><clipPath id="c"><circle cx="${c}" cy="${c}" r="${r}"/></clipPath>`;
    ORN.moon = { w: s, h: s, ox: c, oy: c, r, tint: 'moon', svg: wrap(s, s, 0, 0, defs, `<rect width="${s}" height="${s}" fill="url(#h)"/><circle cx="${c}" cy="${c}" r="${r}" fill="url(#d)"/><g clip-path="url(#c)"><g filter="url(#b)" fill="#000" opacity=".34">${sea}</g></g><circle cx="${c}" cy="${c}" r="${r - 1.5}" fill="none" stroke="#fff" stroke-width="3" opacity=".7"/>`) };
  })();

  /** The three layers of one ornament as SVG addresses with their colours. tint = {shade, bloom, second, moon} */
  ORN.url = (n, colour) => { const e = ORN[n], v = e.svg, i = v.lastIndexOf('fill="#fff"'); return 'data:image/svg+xml,' + encodeURIComponent(v.slice(0, i) + `fill="${colour}"` + v.slice(i + 11)); };
  window.ORN = ORN;
})();
