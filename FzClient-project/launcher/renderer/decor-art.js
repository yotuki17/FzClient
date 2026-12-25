'use strict';
/*
 * The drawings of the launcher's decoration (decor.js): cherry branches, a blossom, loose petals and the moon.
 *
 * They are drawn here when the decoration starts, so there are no picture files. Every "random" number comes from a
 * fixed seed: the same blossoms every time. A drawing is an SVG in one colour with see-through parts, and the colour is
 * put in last (image()), because it belongs to the theme. A branch is one scene drawn three times, as layers of the
 * same size: shade (wood, leaves and the dark edge around the petals), bloom (the pale petals) and heart (the deeper
 * colour in the middle of the blossoms).
 *
 * Places in a scene are in units; how many px a unit is, is up to the one who shows it (decor.js). 0,0 is the point the
 * drawing is put at, e.g. where a branch leaves the edge it grows from.
 */
(function () {
  const U = 2.8;   // a unit in the SVG's own px (fine enough for the petals' veins)
  const LAYERS = ['heart', 'bloom', 'shade'];   // from top to bottom, like CSS backgrounds

  // ------------------------------------------------------------------ helpers
  let seed = 1;
  /** 0 to 1, always the same row of numbers after setting `seed` (mulberry32). */
  function rnd() {
    seed = (seed + 0x6D2B79F5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  }
  const between = (a, b) => a + (b - a) * rnd();
  const f1 = n => +n.toFixed(1), f3 = n => +n.toFixed(3);
  const RAD = Math.PI / 180;
  const sin = deg => Math.sin(deg * RAD), cos = deg => Math.cos(deg * RAD);
  /** The pictures are masks: how much of the colour shows (0 to 1), written as a grey. */
  const grey = v => { const n = Math.round(Math.max(0, Math.min(1, v)) * 255); return `rgb(${n},${n},${n})`; };
  /** A radial gradient of greys: [place, value] pairs. */
  const greys = (id, r, cx, cy, stops) => `<radialGradient id="${id}" gradientUnits="userSpaceOnUse" cx="${cx}" cy="${cy}" r="${r}">`
    + stops.map(s => `<stop offset="${s[0]}" stop-color="${grey(s[1])}"/>`).join('') + '</radialGradient>';

  /** The SVG around a drawing, for a url(): one coloured rectangle seen through the drawing; [text before, after the colour]. */
  function picture(x, y, w, h, defs, body) {
    const box = `x="${x}" y="${y}" width="${w}" height="${h}"`;
    return [`<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="${x} ${y} ${w} ${h}"><defs>${defs}`
      + `<mask id="m" maskUnits="userSpaceOnUse" ${box}>${body}</mask></defs><rect ${box} mask="url(#m)" fill="`, '"/></svg>'].map(escapeSvg);
  }
  const escapeSvg = s => s.replace(/%/g, '%25').replace(/#/g, '%23').replace(/"/g, "'").replace(/\n\s*/g, '');

  // ------------------------------------------------------------------ the parts of a blossom, 100 long
  /** A petal with its base at 0,0 and a notched tip: half as wide as h, notch n deep, leaning by k. */
  const petal = (h, n, k = 0) => `M0,0C${f1(-h * .75 + k)},-16 ${f1(-h * 1.42 + k)},-62 ${f1(-h * .74 + k)},-88C${f1(-h * .5 + k)},-99 ${f1(-h * .2 + k)},-101 ${f1(k * 1.3)},${-100 + n}`
    + `C${f1(h * .2 + k)},-101 ${f1(h * .5 + k)},-99 ${f1(h * .74 + k)},-88C${f1(h * 1.42 + k)},-62 ${f1(h * .75 + k)},-16 0,0Z`;
  const PETALS = [petal(41, 15), petal(37, 11, 4), petal(44, 18, -3), petal(27, 9, 2)];
  const VEINS = 'M0,-14C-2,-40 -2,-62 -1,-78M-3,-18C-12,-40 -17,-58 -17,-76M3,-18C12,-40 17,-58 17,-76M-5,-20C-20,-38 -28,-50 -30,-64M5,-20C20,-38 28,-50 30,-64';
  seed = 77;
  const STAMENS = Array.from({ length: 15 }, (_, i) => {
    const a = (i * 24 + between(-7, 7)) * RAD, l = i % 2 ? between(36, 46) : between(22, 32);
    return { x: Math.sin(a) * l, y: -Math.cos(a) * l, bx: Math.sin(a + .16) * l * .5, by: -Math.cos(a + .16) * l * .5 };
  });
  const STAMEN_LINES = STAMENS.map(p => `M0,0Q${f1(p.bx)},${f1(p.by)} ${f1(p.x)},${f1(p.y)}`).join('');
  const STAMEN_DOTS = STAMENS.map(p => `<circle cx="${f1(p.x)}" cy="${f1(p.y)}" r="3.6"/>`).join('');
  const SEPALS = [0, 72, 144, 216, 288].map(a => {
    const p = (l, d) => `${f1(sin(a + d) * l)},${f1(-cos(a + d) * l)}`;
    return `M0,0L${p(16, -32)}L${p(40, 0)}L${p(16, 32)}Z`;
  }).join('');
  const BUD = 'M0,6C-34,-10 -34,-62 0,-92C34,-62 34,-10 0,6Z';
  const CALYX = 'M-15,12C-20,-8 -20,-22 -23,-38L-6,-20L0,-42L7,-20L23,-38C20,-22 20,-8 15,12Q0,26 -15,12Z';
  /** A young leaf with fine teeth and a drawn-out tip. */
  const LEAF = (() => {
    const left = [], right = [], n = 13;
    for (let i = 0; i <= n; i++) {
      const t = i / n, y = -t * 100, bend = Math.sin(t * 2.2) * 9;
      const half = 25 * Math.pow(Math.sin(Math.PI * Math.pow(t, .72)), .9) * (t > .82 ? .72 : 1);
      left.push([bend - half, y]);
      right.push([bend + half, y]);
      if (i > 1 && i < n) { left.push([bend - half * .9 - .3, y - 6]); right.push([bend + half * .9 + .3, y - 6]); }
    }
    return 'M0,0L' + left.concat(right.reverse()).map(p => f1(p[0]) + ',' + f1(p[1])).join('L') + 'Z';
  })();
  const LEAF_VEINS = 'M0,0C5,-30 9,-60 8,-94' + [20, 34, 48, 62].map(y => {
    const x = f1(Math.sin(y / 100 * 2.2) * 8);
    return `M${x},${-y}l-15,-12M${x},${-y}l15,-12`;
  }).join('');

  /**
   * What the parts look like in each layer. A scene only says where they are: p0-p3 a petal (q0-q3 a pink one), k0-k3
   * the shadow on it, st stamens, se sepals, bud, cal the bud's calyx, leaf. Lines: w wood, r and r2 the moonlight and
   * bark on it, s a stalk, v the veins of a petal.
   */
  const LOOK = {
    bloom: () => {
      const edge = ' fill="#000" stroke="#000" stroke-width="7"/>';
      let d = greys('a', 104, 0, 0, [[0, .2], [.2, .42], [.46, .8], [.74, .97], [1, 1]]) + greys('b', 104, 0, 0, [[0, .12], [.3, .26], [.62, .55], [.88, .84], [1, .95]]);
      PETALS.forEach((p, i) => {
        for (const [id, fill] of [['p', 'a'], ['q', 'b']]) d += `<g id="${id}${i}"><path d="${p}"${edge}<path d="${p}" fill="url(#${fill})"/><path class="v" d="${VEINS}"/></g>`;
        d += `<path id="k${i}" d="${p}" fill="#000"/>`;
      });
      d += `<g id="st"><g fill="#fff">${STAMEN_DOTS}</g></g><path id="se" d="${SEPALS}" fill="${grey(.12)}"/>`
        + `<g id="bud"><path d="${BUD}" fill="#000" stroke="#000" stroke-width="8"/><path d="${BUD}" fill="url(#a)"/><path d="M-3,0C-18,-34 -8,-66 0,-90C16,-60 14,-26 6,0" fill="none" stroke="#000" stroke-width="6" opacity=".55"/></g>`
        + `<path id="cal" d="${CALYX}" fill="${grey(.08)}" stroke="#000" stroke-width="5"/>`
        + `<g id="leaf"><path d="${LEAF}" fill="${grey(.36)}" stroke="${grey(.62)}" stroke-width="4" stroke-linejoin="round"/><path d="${LEAF_VEINS}" fill="none" stroke="${grey(.42)}" stroke-width="3.4"/></g>`;
      return `<style>.w{fill:${grey(.07)}}.r,.r2,.s,.v{fill:none;stroke-linecap:round}.r{stroke:${grey(.6)}}.r2{stroke:${grey(.26)}}.s{stroke:${grey(.1)};stroke-width:2.4}.v{stroke:#000;stroke-width:2.6;opacity:.2}</style>` + d;
    },
    heart: () => {
      const edge = ' fill="#000" stroke="#000" stroke-width="7"/>';
      let d = greys('a', 104, 0, 0, [[0, .95], [.16, .8], [.36, .42], [.6, .16], [.84, .05], [1, .02]]) + greys('b', 104, 0, 0, [[0, 1], [.3, .9], [.65, .6], [1, .34]]);
      PETALS.forEach((p, i) => {
        for (const [id, fill] of [['p', 'a'], ['q', 'b']]) d += `<g id="${id}${i}"><path d="${p}"${edge}<path d="${p}" fill="url(#${fill})"/></g>`;
        d += `<path id="k${i}" d="${p}" fill="#000"/>`;
      });
      d += `<g id="st"><path d="${STAMEN_LINES}" fill="none" stroke="#fff" stroke-width="3"/><g fill="#000">${STAMEN_DOTS}</g></g><path id="se" d="${SEPALS}" fill="${grey(.85)}"/>`
        + `<path id="bud" d="${BUD}" fill="url(#b)"/><path id="cal" d="${CALYX}" fill="${grey(.62)}" stroke="#000" stroke-width="5"/><path id="leaf" d="${LEAF}" fill="${grey(.05)}"/>`;
      return `<style>.w{fill:#000}.r,.r2{display:none}.s{fill:none;stroke:${grey(.55)};stroke-width:1.7;stroke-linecap:round}</style>` + d;
    },
    shade: () => {
      const solid = (v, w) => ` fill="${grey(v)}" stroke="${grey(v)}" stroke-width="${w}"/>`;
      let d = '';
      PETALS.forEach((p, i) => { d += `<path id="p${i}" d="${p}"${solid(.9, 13)}<use id="q${i}" href="#p${i}"/><g id="k${i}"/>`; });
      d += `<g id="st"/><g id="se"/><path id="bud" d="${BUD}"${solid(.9, 13)}<path id="cal" d="${CALYX}"${solid(.95, 10)}<path id="leaf" d="${LEAF}"${solid(.85, 10)}`;
      return `<style>.w{fill:${grey(.97)}}.r,.r2{display:none}.s{fill:none;stroke:${grey(.95)};stroke-width:3.4;stroke-linecap:round}</style>` + d;
    },
  };
  const look = {};
  for (const l of LAYERS) look[l] = LOOK[l]();

  // ------------------------------------------------------------------ wood
  /** Points along a smooth line through pts, each with its direction and thickness (w0 to w1, uneven by `rough`). */
  function curve(pts, w0, w1, rough) {
    const out = [], n = pts.length, phase = between(0, 9);
    let way = 0;
    for (let i = 0; i < n - 1; i++) {
      const a = pts[Math.max(0, i - 1)], b = pts[i], c = pts[i + 1], d = pts[Math.min(n - 1, i + 2)];
      const len = Math.hypot(c[0] - b[0], c[1] - b[1]), steps = Math.max(3, Math.round(len / 4));
      for (let j = 0; j < steps + (i === n - 2 ? 1 : 0); j++) {
        const t = j / steps, t2 = t * t, t3 = t2 * t;
        const at = k => .5 * (2 * b[k] + (c[k] - a[k]) * t + (2 * a[k] - 5 * b[k] + 4 * c[k] - d[k]) * t2 + (3 * b[k] - a[k] - 3 * c[k] + d[k]) * t3);
        out.push({ x: at(0), y: at(1), way });
        way += len / steps;
      }
    }
    out.forEach((p, i) => {
      const a = out[Math.max(0, i - 1)], b = out[Math.min(out.length - 1, i + 1)], l = Math.hypot(b.x - a.x, b.y - a.y) || 1;
      p.dx = (b.x - a.x) / l;
      p.dy = (b.y - a.y) / l;
      p.w = (w0 + (w1 - w0) * Math.pow(i / (out.length - 1), .8)) * (1 + rough * (.5 * Math.sin(p.way / 13 + phase) + .5 * Math.sin(p.way / 5.7 + phase * 2)));
      p.wa = p.w * (1 + rough * .7 * Math.sin(p.way / 7.3 + phase * 3));
      p.wb = p.w * (1 + rough * .7 * Math.sin(p.way / 8.9 + phase * 5));
    });
    return out;
  }
  /** A limb: its outline, broken moonlight along the upper side, a few bark lines where it is thick. */
  function limb(scene, pts, w0, w1, rough) {
    const c = curve(pts, w0, w1, rough), one = [], other = [];
    for (const p of c) {
      one.push(f1(p.x + p.dy * p.wa / 2) + ',' + f1(p.y - p.dx * p.wa / 2));
      other.push(f1(p.x - p.dy * p.wb / 2) + ',' + f1(p.y + p.dx * p.wb / 2));
    }
    let o = `<path class="w" d="M${one.join('L')}L${other.reverse().join('L')}Z"/>`;
    const side = c[c.length >> 1].dx > 0 ? 1 : -1;
    let run = [], gap = 0;
    const flush = () => {
      if (run.length > 3) {
        const w = Math.max(1.5, Math.min(2.4, run[run.length >> 1].w * .16));
        o += `<path class="r" stroke-width="${f1(w)}" d="M${run.map(p => f1(p.x + side * p.dy * (p.w / 2 - 1)) + ',' + f1(p.y - side * p.dx * (p.w / 2 - 1))).join('L')}"/>`;
      }
      run = [];
    };
    for (const p of c) {
      if (gap > 0) { gap--; continue; }
      run.push(p);
      if (rnd() < .05) { flush(); gap = 2 + (rnd() * 3 | 0); }
    }
    flush();
    if (w0 > 9) for (let i = 4; i < c.length - 6; i += 3 + (rnd() * 5 | 0)) {
      const p = c[i], q = c[i + 2 + (rnd() * 3 | 0)];
      if (!q || p.w < 8) continue;
      const k = between(-.22, .34), at = v => f1(v.x - side * v.dy * v.w * k) + ',' + f1(v.y + side * v.dx * v.w * k);
      o += `<path class="r2" stroke-width="1.5" d="M${at(p)}L${at(q)}"/>`;
    }
    scene.wood.push(o);
    return c;
  }

  // ------------------------------------------------------------------ blossoms, buds, leaves
  const use = (id, place, more = '') => `<use href="#${id}" transform="${place}"${more}/>`;
  /** Puts a blossom of radius r at x,y: turned by `rot` and seen a little from the side (tilt 1 = from the front). */
  function tilted(x, y, r, rot, tilt, axis) {
    const s = r / 100, c = cos(axis), n = sin(axis), mix = f3(s * c * n * (1 - tilt));
    return `matrix(${f3(s * (c * c + tilt * n * n))},${mix},${mix},${f3(s * (n * n + tilt * c * c))},${f1(x)},${f1(y)})rotate(${f1(rot)})`;
  }
  /** An open blossom; dim = how much it lies in the shadow of the others, pink = a deeper one, back = seen from behind. */
  function openBlossom(x, y, r, dim, pink, back) {
    const rot = between(0, 72), tilt = between(.68, 1), axis = between(0, 180);
    let o = '';
    for (const i of rnd() < .5 ? [0, 2, 4, 1, 3] : [1, 3, 0, 2, 4]) {
      const a = i * 72 + between(-5, 5), v = rnd() * 3 | 0, size = between(.94, 1.04);
      const place = tilted(x, y, r, rot, tilt, axis) + `rotate(${f1(a)})scale(${f3(size)})`;
      o += use((pink ? 'q' : 'p') + v, place);
      const k = dim + between(0, .16);
      if (k > .05) o += use('k' + v, place, ` opacity="${f3(k)}"`);
    }
    if (back) return o + use('se', tilted(x, y, r, rot + 36, tilt, axis));
    return r > 7 ? o + use('st', tilted(x, y, r * (r < 13 ? 1.15 : 1), rot, tilt, axis), dim > .4 ? ' opacity=".7"' : '') : o;
  }
  /** A blossom seen from the side; dir = where it opens (degrees, 0 = up). */
  function sideBlossom(x, y, r, dir, dim, pink) {
    const bx = x - sin(dir) * r * .42, by = y + cos(dir) * r * .42;
    let o = '';
    for (const [a, k, v] of [[-26, .3, 1], [26, .3, 1], [-52, .1, 3], [52, .1, 3], [0, 0, 1]]) {
      const place = `translate(${f1(bx)},${f1(by)})rotate(${f1(dir + a + between(-4, 4))})scale(${f3(r * 1.12 / 100 * (v === 3 ? .92 : 1))})`;
      o += use((pink ? 'q' : 'p') + v, place);
      if (k + dim > .05) o += use('k' + v, place, ` opacity="${f3(Math.min(.85, k + dim))}"`);
    }
    return o + use('cal', `translate(${f1(bx)},${f1(by)})rotate(${f1(dir)})scale(${f3(r * 1.12 / 118)})`);
  }
  function bud(x, y, r, dir) {
    const place = `translate(${f1(x)},${f1(y)})rotate(${f1(dir)})scale(${f3(r / 100)})`;
    return use('bud', place) + use('cal', place);
  }
  const leaf = (x, y, r, dir, flip) => use('leaf', `translate(${f1(x)},${f1(y)})rotate(${f1(dir)})scale(${f3(r / 100 * (flip ? -1 : 1))},${f3(r / 100)})`);

  /** n blossoms on stalks around x,y, the big bright ones in front; scene.room says where they may be. */
  function cluster(scene, x, y, n, r0, r1, leaves) {
    const mine = [];
    for (let i = 0, tries = 0; i < n && tries < 90; tries++) {
      const big = i / n, r = r0 + (r1 - r0) * Math.pow(big, .8) * between(.86, 1.1);
      const a = between(0, 6.283), d = Math.sqrt(rnd()) * r1 * (1.05 + .42 * Math.sqrt(n)) * (1.1 - big * .45);
      const px = x + Math.cos(a) * d * 1.12, py = y + Math.sin(a) * d * .86;
      if (!scene.room(px, py, r)) continue;
      if (scene.blossoms.concat(mine).some(q => Math.hypot(q.x - px, q.y - py) < (q.r + r) * (i < n * .3 ? .5 : .74))) continue;
      const b = { x: px, y: py, r, big, kind: rnd(), dir: Math.atan2(px - x, y - py) / RAD };
      mine.push(b);
      scene.blossoms.push(b);
      i++;
    }
    let o = '';
    for (const b of mine) {
      const mx = (x + b.x) / 2 + between(-4, 4), my = (y + b.y) / 2 + between(-5, 1);
      o += `<path class="s" d="M${f1(x)},${f1(y)}Q${f1(mx)},${f1(my)} ${f1(b.x)},${f1(b.y)}"/>`;
    }
    for (let i = 0; i < (leaves || 0); i++) {
      const a = between(0, 360), l = between(1.5, 2.1) * r1;
      if (scene.room(x + sin(a) * l * .9, y - cos(a) * l * .9, 5)) o += leaf(x, y, l, a, rnd() < .5);
    }
    for (const b of mine.sort((p, q) => p.r - q.r)) {
      const dim = b.big < .34 ? between(.1, .24) : b.big < .67 ? between(0, .08) : 0, pink = b.kind < scene.pink;
      o += b.kind > .84 && b.big < .9 ? sideBlossom(b.x, b.y, b.r * .95, b.dir, dim * .8, rnd() < .5)
        : openBlossom(b.x, b.y, b.r, dim, pink, b.kind > .72 && b.kind <= .84 && b.big < .7);
    }
    scene.front.push([y + n * 2, o]);
  }
  /** n buds at the end of a twig that points to dir. */
  function buds(scene, x, y, n, dir, r) {
    let o = '';
    for (let i = 0; i < n; i++) {
      const a = dir + (i - (n - 1) / 2) * between(24, 38) + between(-8, 8), l = r * between(1.1, 1.9);
      const px = x + sin(a) * l, py = y - cos(a) * l;
      if (!scene.room(px, py, r * .5)) continue;
      const turn = a * .7 + (dir > 0 ? 40 : -40) * .3;
      o += `<path class="s" d="M${f1(x)},${f1(y)}Q${f1((x + px) / 2)},${f1((y + py) / 2 - 2)} ${f1(px)},${f1(py)}"/>` + bud(px, py, r * between(.85, 1.1), turn);
    }
    scene.front.push([y, o]);
  }

  // ------------------------------------------------------------------ scenes
  const art = {};   // name -> { w, h, ox, oy (in units), layers: [[layer, svg before the colour, after it], ...] }

  /**
   * A branch. box = [left, top, right, bottom] of the drawing; draw(pen) puts it together; fade = [from, to]: x where it
   * is still invisible and where it is whole (branches that come out of a cloud).
   */
  function branch(name, box, draw, fade) {
    const [x0, y0, x1, y1] = box.map(v => v * U), w = x1 - x0, h = y1 - y0;
    const scene = { wood: [], front: [], blossoms: [], pink: .22, room: () => true };
    draw({
      pink: v => { scene.pink = v; },
      room: fn => { scene.room = (x, y, r) => fn(x / U, y / U, r / U); },
      limb: (pts, w0, w1) => limb(scene, pts.map(p => [p[0] * U, p[1] * U]), w0 * U, w1 * U, .13),
      cluster: (x, y, n, r0, r1, leaves) => cluster(scene, x * U, y * U, n, r0 * U, r1 * U, leaves),
      buds: (x, y, n, dir, r) => buds(scene, x * U, y * U, n, dir, r * U),
      /** A twig that leaves a limb where it is at x, towards `dir`, bending by `bend`; answers where it ends. */
      twig: (from, x, dir, len, width, bend) => {
        const p = from.reduce((b, q) => Math.abs(q.x - x * U) < Math.abs(b.x - x * U) ? q : b);
        const way = len * U, pts = [[p.x, p.y]], n = way > 60 ? 4 : 3;
        for (let i = 0; i < n; i++) {
          const [px, py] = pts[i];
          pts.push([px + sin(dir) * way / n, py - cos(dir) * way / n]);
          dir += between(-20, 20) + bend;
        }
        const c = limb(scene, pts, width * U, 1.6, .1), e = c[c.length - 1];
        return { x: e.x / U, y: e.y / U, dir: Math.atan2(e.dx, -e.dy) / RAD };
      },
      front: (y, o) => scene.front.push([y, o]),
    });
    let body = scene.wood.join('') + scene.front.sort((a, b) => a[0] - b[0]).map(b => b[1]).join('');
    let defs = '';
    if (fade) {
      defs = `<linearGradient id="fg" gradientUnits="userSpaceOnUse" x1="${f1(fade[0] * U)}" y1="0" x2="${f1(fade[1] * U)}" y2="0"><stop offset="0" stop-color="#000"/><stop offset="1" stop-color="#fff"/></linearGradient>`
        + `<mask id="fm" maskUnits="userSpaceOnUse" x="${x0}" y="${y0}" width="${w}" height="${h}"><rect x="${x0}" y="${y0}" width="${w}" height="${h}" fill="url(#fg)"/></mask>`;
      body = `<g mask="url(#fm)">${body}</g>`;
    }
    add(name, box, l => picture(x0, y0, w, h, look[l] + defs, body));
  }
  function add(name, box, layer, layers = LAYERS) {
    art[name] = { w: box[2] - box[0], h: box[3] - box[1], ox: -box[0], oy: -box[1], layers: layers.map(l => [l, ...layer(l)]) };
  }

  /* in front of the moon: comes out of a cloud bar at the right, grows to the left */
  branch('moonbough', [-82, -24, 44, 10], pen => {
    seed = 24;
    pen.pink(.3);
    pen.room((x, y, r) => y + r < 8);
    const m = pen.limb([[42, 7], [18, 2], [2, 0], [-16, 0], [-34, 5], [-54, 1], [-72, 4]], 4, .8);
    pen.cluster(9, -4, 8, 4.4, 9.4, 3);
    let t = pen.twig(m, -16, -34, 15, 1.2, 12);
    pen.buds(t.x, t.y, 3, t.dir, 3.6);
    pen.cluster(-59, -1, 4, 3.8, 7, 2);
    t = pen.twig(m, -40, -20, 9, 1, -12);
    pen.buds(t.x, t.y, 2, t.dir, 3.2);
    pen.buds(-72, 4, 3, -80, 3.6);
  }, [40, 12]);

  /* a long bough along a panel's top edge: 0,0 = the right end of the raised part it comes out of, grows to the right */
  branch('topbough', [-40, -26, 170, 13], pen => {
    seed = 7;
    pen.pink(.27);
    pen.room((x, y, r) => y + r < 13 && y - r > -32);
    const m = pen.limb([[-42, 2], [-14, 5], [12, 0], [40, 5], [70, -2], [100, 3], [130, -3], [158, 0]], 5.2, .8);
    pen.cluster(6, 0, 9, 4.8, 9.4, 3);
    let t = pen.twig(m, 30, 42, 19, 1.8, 10);
    pen.cluster(t.x, t.y, 4, 4, 7, 1);
    pen.cluster(48, 3, 5, 4, 7.6, 2);
    t = pen.twig(m, 66, 34, 17, 1.4, 12);
    pen.buds(t.x, t.y, 3, t.dir, 4);
    pen.cluster(84, 0, 5, 4, 7.4, 1);
    t = pen.twig(m, 104, 46, 16, 1.2, 8);
    pen.cluster(t.x, t.y, 2, 3.4, 5.2);
    pen.cluster(122, -1, 3, 3.6, 5.8, 1);
    pen.buds(158, 0, 3, 88, 4);
  }, [-38, -6]);

  /* a spray under the title bar's clouds: 0,0 = the end of the bar it lies on, grows to the right */
  branch('lowspray', [-46, -19, 69, 18], pen => {
    seed = 11;
    pen.pink(.28);
    pen.room((x, y, r) => y + r < 17);
    pen.limb([[-48, 2], [-22, 6], [0, 2], [20, 7], [40, 4], [56, 8]], 4.2, .8);
    pen.cluster(0, 2, 8, 4.4, 8.4, 3);
    pen.cluster(24, 6, 4, 3.6, 6, 1);
    pen.cluster(-24, 6, 3, 3.6, 5.4, 1);
    pen.buds(56, 8, 3, 96, 3.8);
  }, [-46, -14]);

  /* a twig that hangs down from 0,0 */
  branch('hang', [-14, -6, 15, 79], pen => {
    seed = 5;
    pen.pink(.3);
    pen.room((x, y, r) => x - r > -13 && x + r < 14 && y - r > -4);
    pen.limb([[2, -3], [1, 6], [3, 20], [-2, 38], [1, 56], [-1, 68]], 1.8, .7);
    pen.cluster(1, 7, 5, 4.4, 7.4, 2);
    pen.cluster(1, 31, 3, 3.8, 5.6, 1);
    pen.cluster(-1, 50, 1, 3.4, 4.2);
    pen.buds(-1, 68, 3, 182, 3.8);
  });

  /* a tuft for the end of a cloud bar; its wood goes to the right */
  branch('tuft', [-21, -20, 58, 19], pen => {
    seed = 58;
    pen.pink(.42);
    pen.room((x, y, r) => y + r < 18 && x - r > -19);
    pen.limb([[56, 4], [36, 7], [16, 3], [0, 0], [-14, -5]], 3, .8);
    pen.cluster(3, 0, 8, 4, 8.4, 3);
    pen.cluster(27, 7, 2, 3.4, 5);
    pen.buds(-14, -5, 2, -60, 3.4);
  }, [56, 34]);

  /* a small twig with one open blossom for a panel's corner: 0,0 = the middle of the blossom */
  branch('sprig', [-37, -8, 13, 9], pen => {
    seed = 9;
    pen.pink(0);
    pen.limb([[-34, 1.6], [-22, -.6], [-10, 1], [0, 0]], 1.3, .7);
    pen.buds(-20, -.6, 1, -20, 2.6);
    pen.buds(-29, 1, 1, -64, 2.4);
    pen.front(-1, leaf(0, 0, 11 * U, 104, false) + leaf(0, 0, 9 * U, -128, true));
    pen.front(1, openBlossom(-9 * U, 0, 3.6 * U, .04, true, false) + openBlossom(0, 0, 6.2 * U, 0, false, false));
  });

  /* one blossom from the front */
  branch('blossom', [-11.2, -11.2, 11.2, 11.2], pen => {
    seed = 5;
    pen.front(0, openBlossom(0, 0, 10 * U, 0, false, false));
  });

  /* loose petals, seen from the front, from the side and a pink one; one layer is enough for something this small */
  function petalOf(name, w, h, body, layer) { add(name, [-w / 2 / U, -h / 2 / U, w / 2 / U, h / 2 / U], () => picture(0, 0, w, h, look[layer], body), [layer]); }
  petalOf('petal1', 30, 34, use('p0', 'translate(15,31)scale(.28)'), 'bloom');
  petalOf('petal2', 34, 30, '<g transform="translate(17,15)rotate(64)scale(.3,.17)"><use href="#p2" y="50"/></g>', 'bloom');
  petalOf('petal3', 28, 30, use('q1', 'translate(13,27)scale(.24)'), 'heart');

  /* the moon, radius 1 unit in a halo of radius 2: sea (its dark plains), moon (the disc), halo */
  (function moon() {
    const c = 240, r = 120, all = `<rect width="480" height="480" fill="url(#h)"/>`;
    seed = 31;
    const seas = [[-50, -28, 32, 42], [-28, -58, 32, 21], [-66, 16, 21, 28], [-31, 37, 26, 16], [21, -50, 22, 19], [37, -19, 24, 20], [60, 3, 17, 22], [47, 27, 14, 11],
      [74, -40, 9, 12], [-12, -4, 27, 22], [8, 62, 15, 9], [5, -86, 36, 6]].map(([x, y, a, b]) => `<ellipse cx="${c + x}" cy="${c + y}" rx="${a}" ry="${b}" transform="rotate(${f1(between(-30, 30))} ${c + x} ${c + y})"/>`).join('');
    const draw = {
      sea: () => ['<filter id="b" x="-20%" y="-20%" width="140%" height="140%"><feGaussianBlur stdDeviation="6"/></filter>'
        + `<clipPath id="c"><circle cx="${c}" cy="${c}" r="${r - 2}"/></clipPath>`, `<g clip-path="url(#c)"><g filter="url(#b)" fill="#fff">${seas}</g></g>`],
      moon: () => [greys('d', r + 36, c - 22, c - 26, [[0, 1], [.7, .93], [1, .8]]), `<circle cx="${c}" cy="${c}" r="${r}" fill="url(#d)"/>`
        + `<circle cx="${c}" cy="${c}" r="${r - 1.5}" fill="none" stroke="#fff" stroke-width="3" opacity=".7"/>`],
      halo: () => [greys('h', c, c, c, [[0, .5], [.5, .42], [.62, .2], [.8, .06], [1, 0]]), all],
    };
    add('moon', [-2, -2, 2, 2], l => picture(0, 0, 480, 480, ...draw[l]()), ['sea', 'moon', 'halo']);
  })();

  /** A drawing as a CSS background-image, its layers in the given colours ({ heart, bloom, shade, sea, moon, halo }). */
  const image = (name, colours) => art[name].layers.map(([l, before, after]) => `url("data:image/svg+xml,${before}${escapeSvg(colours[l])}${after}")`).join(',');

  window.FzDecorArt = { art, image };
})();
