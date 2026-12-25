'use strict';
/* global FzDecorArt */
/*
 * The launcher's decoration (設定 → 飾り): the panels get edges like the stepped cloud bars of old Japanese picture
 * scrolls (kumogata, hence "km"), and the moon and cherry blossoms sit in the openings between them.
 *
 * It all hangs on <html data-decor>: decor.css has no rule that works without it, and everything made here (elements,
 * observers, listeners, style sheets) is gone after stop(). Without the decoration the launcher is exactly what
 * index.html and style.css say.
 *
 * Who draws what:
 *  - cards, rows, dialogs and the chosen tab: CSS alone. edges() below only makes the pictures for their border-image,
 *    so lists that are made again and again need nothing from here.
 *  - title bar tabs, play card, account plate, news: an outline of their own size behind each (panel()).
 *  - clouds, branches and petals behind the page: place(). On the home page they lie at the player's feet. Own themes
 *    can put the parts of that page anywhere, so a loose drawing takes the first place where it lies on no text and no
 *    button, or stays away (fit()).
 *  - the moon: beside the title of a page (drawings(), decor.css). There is none behind the player.
 *
 * Nothing here takes the mouse, and the only endless movements are transform and opacity.
 */
(function () {
  const { art, image } = FzDecorArt;
  const SVG = 'http://www.w3.org/2000/svg';
  const root = document.documentElement, body = document.body;
  const one = q => document.querySelector(q);
  const clamp = (lo, v, hi) => Math.max(lo, Math.min(hi, v));

  // ------------------------------------------------------------------ outlines
  // An outline is a closed row of corner points with horizontal and vertical lines between them; every corner becomes
  // an arc. Most are written as bars: [top, bottom, left, right], from the top one to the bottom one.
  const rightSide = bars => bars.flatMap(b => [[b[3], b[0]], [b[3], b[1]]]);
  const leftSide = bars => bars.slice().reverse().flatMap(b => [[b[2], b[1]], [b[2], b[0]]]);
  const stack = bars => rightSide(bars).concat(leftSide(bars));
  const moved = (points, x, y) => points.map(p => [p[0] + x, p[1] + y]);

  /** The points that really are corners. */
  function corners(points) {
    const same = (a, b, k) => Math.abs(a[k] - b[k]) < .01;
    let p = points.filter((a, i) => { const b = points[(i + 1) % points.length]; return !same(a, b, 0) || !same(a, b, 1); }), n;
    do {
      n = p.length;
      p = p.filter((b, i) => { const a = p[(i + n - 1) % n], c = p[(i + 1) % n]; return ![0, 1].some(k => same(a, b, k) && same(b, c, k)); });
    } while (p.length < n);
    return p;
  }
  /** The SVG path of an outline with corners of radius r (less where a line is short), moved inwards by `gap` px. */
  function path(points, r, gap = 0) {
    const p = corners(points), n = p.length, f = v => +v.toFixed(2);
    const len = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);
    return p.map((b, i) => {
      const a = p[(i + n - 1) % n], c = p[(i + 1) % n];
      const u = [Math.sign(b[0] - a[0]), Math.sign(b[1] - a[1])], v = [Math.sign(c[0] - b[0]), Math.sign(c[1] - b[1])];
      const outer = u[0] * v[1] - u[1] * v[0] > 0;
      const x = b[0] - (u[1] + v[1]) * gap, y = b[1] + (u[0] + v[0]) * gap;
      const q = Math.max(.3, Math.min(r, len(a, b) / 2, len(b, c) / 2) + (outer ? -gap : gap));
      return `${i ? 'L' : 'M'}${f(x - u[0] * q)},${f(y - u[1] * q)}A${f(q)},${f(q)} 0 0 ${outer ? 1 : 0} ${f(x + v[0] * q)},${f(y + v[1] * q)}`;
    }).join('') + 'Z';
  }

  /** A slanting bar: the upper half reaches out by a on the left, the lower half on the right; b = how far the other ends step back. */
  const slant = (a, b) => (w, h) => stack([[0, h / 2, -a, w - b], [h / 2, h, b, w + a]]);
  /** A box whose top edge steps down by d px, `from` px before its right end. */
  const stepped = (from, d) => (w, h) => [[0, 0], [w - from, 0], [w - from, d], [w, d], [w, h], [0, h]];

  // ------------------------------------------------------------------ the theme's colours, put into pictures
  // decor.css mixes them from the theme's variables (--km-...); pictures cannot read variables and get finished values
  const INK = ['heart', 'bloom', 'shade', 'moon', 'sea', 'halo', 'line', 'far', 'far-edge'];   // for the drawings
  const LINES = ['card', 'card-edge', 'on', 'on-edge', 'hot-edge', 'sel-edge', 'tab', 'tab-edge', 'dialog', 'dialog-edge'];   // for the edges
  const picture = (w, h, inside) => `url("data:image/svg+xml,${`<svg xmlns='${SVG}' width='${w}' height='${h}'>${inside}</svg>`.replace(/#/g, '%23')}")`;

  /**
   * An outline as a CSS border-image: `keep` px at the sides [top, right, bottom, left] stay as they are, the rest is
   * stretched. out = how far it reaches out of its box on the left and right; high = the box's height when that is fixed.
   */
  function edge(shape, r, keep, fill, line, width, out = 0, high = 0) {
    const [t, rt, b, l] = [keep[0], keep[1] + out, keep[2], keep[3] + out], w = keep[1] + keep[3] + 8, h = high || t + b + 8;
    const d = path(moved(shape(w, h), out, 0), r, width / 2);
    return `${picture(w + 2 * out, h, `<path d='${d}' fill='${fill}' stroke='${line}' stroke-width='${width}'/>`)} ${t} ${rt} ${b} ${l} fill / ${t}px ${rt}px ${b}px ${l}px / 0 ${out}px`;
  }
  /** The edges of cards, tiles, the chosen tab and dialogs, for decor.css. rk = the theme's corner radius (1 = normal). */
  function edges(c, rk) {
    const card = (fill, line, width = 1.1) => edge(stepped(132, 10), 12 * rk, [13 + 12 * rk, 140, 3 + 12 * rk, 3 + 12 * rk], fill, line, width);
    const tile = (fill, line, width = 1.1) => edge(stepped(34, 6), 10 * rk, [9 + 10 * rk, 40, 3 + 10 * rk, 3 + 10 * rk], fill, line, width);
    const all = {
      card: card(c.card, c['card-edge']), 'card-hot': card(c.card, c['hot-edge']), 'card-on': card(c.on, c['on-edge']), 'card-on-hot': card(c.on, c['sel-edge']), 'card-sel': card(c.on, c['sel-edge'], 1.8),
      tile: tile(c.card, c['card-edge']), 'tile-hot': tile(c.card, c['hot-edge']), 'tile-sel': tile(c.on, c['sel-edge'], 1.8),
      dialog: card(c.dialog, c['dialog-edge']),
      tab: edge(slant(3, 7), 9 * rk, [0, 18, 0, 18], c.tab, c['tab-edge'], 1.2, 3, 34),
    };
    return `:root[data-decor]{${Object.entries(all).map(([k, v]) => `--km-e-${k}:${v};`).join('')}}`;
  }
  /** The drawings, as rules for what shows them: the elements made here and a few ::before / ::after of decor.css. */
  function drawings(c) {
    const bars = rows => picture(490, 44, `<path d='${path(stack(rows), 7, .6)}' fill='${c.far}' stroke='${c['far-edge']}' stroke-width='1.2'/><path d='${path(stack(rows), 7, 4)}' fill='none' stroke='${c.line}' stroke-opacity='.14'/>`);
    const line = picture(340, 12, `<linearGradient id='g'><stop offset='0' stop-color='${c.line}' stop-opacity='.9'/><stop offset='1' stop-color='${c.line}' stop-opacity='0'/></linearGradient>`
      + `<path fill='url(#g)' d='${path([[0, 1], [118, 1], [118, 5.5], [340, 5.5], [340, 7], [44, 7], [44, 5.5], [0, 5.5]], 2.2)}'/>`);
    const rise = b => `${image('moonbough', c)},${image('moon', c)},${b}`, over = b => `${image('moonbough', c)},${b},${image('moon', c)}`;
    const on = ':root[data-decor] ', rules = {
      ...Object.fromEntries(Object.keys(art).map(n => ['.km-' + n, image(n, c)])),
      [on + '.page :is(.set, .card, .opt)::after']: image('sprig', c),
      [on + '.topnav .drop::after']: image('blossom', c),
      [on + '.page > h1::after']: `${image('blossom', c)},${line}`,
      // the moon beside a page's title: over a long bar, on the settings page behind the first card
      [on + '.page > h1::before']: over(bars([[11, 25, 177, 399], [25, 29, 209, 313], [29, 43.4, 1, 489]])),
      [on + '#page-settings > h1::before']: rise(bars([[3, 17, 177, 399], [17, 21, 209, 313], [21, 35, 157, 489]])),
    };
    return Object.entries(rules).map(([q, v]) => `${q}{background-image:${v}}`).join('\n');
  }

  // ------------------------------------------------------------------ what is put into the page
  function node(parent, tag, cls) {
    const e = parent.appendChild(document.createElement(tag));
    e.className = cls;
    e.setAttribute('aria-hidden', 'true');
    return e;
  }
  function svgNode(parent, tag, cls) {
    const e = parent.appendChild(document.createElementNS(SVG, tag));
    e.setAttribute('class', cls);
    return e;
  }
  /** An outline in an SVG: the filled shape, a thin line inside it and its edge. Answers draw(points or null, r). */
  function outline(svg) {
    const g = svgNode(svg, 'g', 'km-cloud');
    const [fill, inner, line] = ['km-fill', 'km-in', 'km-line'].map(c => svgNode(g, 'path', c));
    line.setAttribute('stroke', 'url(#kmEdge)');
    return (points, r) => {
      g.style.display = points ? '' : 'none';
      if (!points) return;
      const d = path(points, r);
      fill.setAttribute('d', d);
      line.setAttribute('d', d);
      inner.setAttribute('d', path(points, r, 4));
    };
  }
  /** A drawing in the page. A place is [x, y, k, flip]: its 0,0 goes to x,y with k px per unit, flip = mirrored. */
  function piece(parent, name, cls = '') {
    const a = art[name], e = node(parent, 'i', `km-piece km-${name} ${cls}`);
    return {
      e,
      /** The box it fills there: [left, top, right, bottom]. */
      box: ([x, y, k, flip]) => [x - (flip ? a.w - a.ox : a.ox) * k, y - a.oy * k, x + (flip ? a.ox : a.w - a.ox) * k, y + (a.h - a.oy) * k],
      put(at) {
        e.style.display = at ? '' : 'none';
        if (!at) return;
        const [x, y, k, flip] = at, px = v => v.toFixed(1) + 'px';
        Object.assign(e.style, { left: px(x - a.ox * k), top: px(y - a.oy * k), width: px(a.w * k), height: px(a.h * k), transformOrigin: px(a.ox * k) + ' ' + px(a.oy * k), scale: flip ? '-1 1' : '' });
      },
    };
  }

  // ------------------------------------------------------------------ measuring
  /** A part's box on the screen, [left, top, right, bottom], where it will be when its opening movement is over; null = not shown. */
  function boxOf(e) {
    const r = e.getBoundingClientRect();
    if (!r.width || !r.height) return null;
    let y = 0;
    for (let p = e; p !== body; p = p.parentElement) {
      const t = getComputedStyle(p).transform;
      if (t !== 'none') y += new DOMMatrix(t).m42 * (p.getBoundingClientRect().width / p.offsetWidth || 1);
    }
    return Object.assign([r.left, r.top - y, r.right, r.bottom - y], { e });
  }
  /** The same for a line of text that is as wide as its column: only as far as the text goes. */
  function textBox(e) {
    const b = boxOf(e), r = document.createRange();
    r.selectNodeContents(e);
    if (b) b[2] = Math.min(b[2], r.getBoundingClientRect().right);
    return b;
  }
  const hits = (a, b) => a[0] < b[2] && b[0] < a[2] && a[1] < b[3] && b[1] < a[3];
  /** Puts a drawing at the first of these places where it lies on none of the boxes, or takes it away. */
  const fit = (drawing, places, boxes) => drawing.put(places.find(p => !boxes.some(b => hits(drawing.box(p), b))));
  /** The same place with the drawing smaller and smaller. */
  const shrinking = (x, y, k, flip) => [1, .85, .7, .55].map(f => [x, y, k * f, flip]);

  // ------------------------------------------------------------------ on and off
  let stop = null;   // takes everything away again; null while the decoration is off

  function start() {
    const made = [], off = new AbortController();
    const add = e => { made.push(e); return e; };
    root.setAttribute('data-decor', '');

    // two style sheets of its own: the edges change with every colour of the theme, the drawings (much larger) with a few
    const edgeSheet = new CSSStyleSheet(), artSheet = new CSSStyleSheet();
    document.adoptedStyleSheets.push(edgeSheet, artSheet);

    const back = add(node(body, 'div', 'km-back'));
    back.innerHTML = '<svg width="0" height="0"><linearGradient id="kmEdge" x1="0" y1="0" x2="1" y2="1"><stop offset="0" class="km-hi"/><stop offset=".45" class="km-mid"/><stop offset="1" class="km-lo"/></linearGradient></svg>';
    const probe = node(back, 'b', 'km-probe');
    for (const n of [...INK, ...LINES]) node(probe, 'i', '').style.color = `var(--km-${n})`;

    // ---------------------------------------------------------------- colours
    const shown = { edges: '', drawings: '', at: 0 };
    let rk = 1, later = 0;
    function paint() {
      const c = {};
      [...INK, ...LINES].forEach((n, i) => { c[n] = getComputedStyle(probe.children[i]).color; });
      const v = parseFloat(getComputedStyle(root).getPropertyValue('--rk'));
      rk = Number.isFinite(v) ? v : 1;
      const small = JSON.stringify([rk, c]), large = JSON.stringify(INK.map(n => c[n]));
      if (small !== shown.edges) { shown.edges = small; edgeSheet.replaceSync(edges(c, rk)); }
      clearTimeout(later);
      if (large === shown.drawings) return;
      // while a colour is dragged in the theme editor the drawings wait until the mouse rests: every new set of them costs memory and time
      const draw = () => { shown.drawings = large; artSheet.replaceSync(drawings(c)); };
      const now = performance.now(), dragged = shown.at && now - shown.at < 150;
      shown.at = now;
      if (dragged) later = setTimeout(draw, 150); else draw();
    }

    // ---------------------------------------------------------------- the launcher's own panels
    const [nav, launch, play, plate, news, pedestal, stage] = ['.topnav', '.launch', '.play', '.plate', '.news', '.pedestal', '.stage3d'].map(one);
    const layer = parent => svgNode(parent, 'svg', 'km-svg');

    /** Glass and an outline behind a panel; answers draw(points in the panel's own px). */
    function panel(host, r) {
      const box = add(node(host, 'div', 'km-edge')), glass = node(box, 'i', ''), draw = outline(layer(box));
      host.prepend(box);
      return points => {
        const xs = points.map(p => p[0]), ys = points.map(p => p[1]), x = Math.min(...xs), y = Math.min(...ys);
        draw(points, r * rk);
        Object.assign(glass.style, { left: x + 'px', top: y + 'px', width: Math.max(...xs) - x + 'px', height: Math.max(...ys) - y + 'px', clipPath: `path("${path(moved(points, -x, -y), r * rk)}")` });
      };
    }
    const drawNav = panel(nav, 11), drawLaunch = panel(launch, 10), drawPlate = panel(plate, 13), drawNews = panel(news, 9);
    const playRing = svgNode(launch.firstChild.lastChild, 'path', 'km-ring'), playLine = svgNode(add(layer(play)), 'path', 'km-playline');
    const [sprig, newsBough, newsTuft] = [[launch, 'sprig'], [news, 'topbough'], [news, 'tuft']].map(([host, name]) => {
      const p = piece(host, name);
      host.firstChild.after(add(p.e));
      return p;
    });

    /** The box an outline is drawn for: the panel, and more where its padding is smaller than the outline's steps need (own layouts and low windows keep theirs). */
    function frame(e, pad) {
      const s = getComputedStyle(e), more = ['Top', 'Right', 'Bottom', 'Left'].map((k, i) => Math.max(0, pad[i] - parseFloat(s['padding' + k])));
      return [-more[3], -more[0], e.offsetWidth + more[1] + more[3], e.offsetHeight + more[0] + more[2]];
    }
    /** Boxes on the screen -> in a panel's own px. */
    function inside(e, boxes) {
      const b = boxOf(e), z = (b[2] - b[0]) / e.offsetWidth;
      return boxes.map(o => o.map((v, i) => (v - b[i % 2]) / z));
    }

    // ---------------------------------------------------------------- behind the page
    const home = node(back, 'div', 'km-home'), pages = node(back, 'div', 'km-pages'), top = node(back, 'div', 'km-top');
    const drawStand = outline(layer(home)), bough = piece(home, 'topbough', 'km-sway'), tuft = piece(home, 'tuft');
    // petals: each at a fixed place in its fall, so they are spread out from the first moment on
    const petals = node(home, 'div', 'km-petals');
    let n = 11;
    const rnd = () => (n = n * 16807 % 2147483647) / 2147483647;
    for (let i = 0; i < 14; i++) {
      const p = piece(petals, ['petal1', 'petal2', 'petal2', 'petal3'][i % 4], 'km-fall'), time = 22 + rnd() * 20;
      p.put([0, 0, 1.1 + rnd() * .9]);
      Object.assign(p.e.style, { left: 46 + rnd() * 80 + '%', top: 0, animationDuration: time.toFixed(1) + 's', animationDelay: (-rnd() * time).toFixed(1) + 's' });
    }
    const pageSky = layer(pages), leftBars = outline(pageSky), rightBars = outline(pageSky);
    const leftTwig = piece(pages, 'hang', 'km-sway2'), rightTwig = piece(pages, 'hang', 'km-sway');
    const drawBank = outline(svgNode(top, 'svg', 'km-svg km-bank')), eave = piece(top, 'lowspray', 'km-sway'), twig = piece(top, 'hang', 'km-sway2');

    /** The title bar's two banks of cloud; the tabs stand in the opening between them. */
    function bank(W, covered) {
      const t = nav.getBoundingClientRect(), l = t.left - 34, r = t.right + 34;
      const win = one('.win').getBoundingClientRect(), free = win.width ? win.left - 18 : W;   // the window buttons keep clear
      const name = Math.max(...[...one('.brand').children].map(e => e.getBoundingClientRect().right)) + 14;
      const at = v => Math.min(l, Math.max(name, l - v));   // never through the name
      const left = [[-20, 8, -20, l], [8, 25, -20, at(74)], [25, 29, -20, at(150)], [29, 46, -20, l], [46, 50, -20, at(158)], [50, 66, -20, l - 118]];
      const right = [[-20, 8, r, W + 20], [8, 25, Math.max(r, Math.min(r + 66, free)), W + 20], [25, 29, W - 170, W + 20], [29, 46, r, W + 20], [46, 50, W - 112, W + 20], [50, 67, W - 236, W + 20], [67, 71, W - 40, W + 20], [71, 87, W - 118, W + 20]];
      if (covered) right.splice(4);
      return [[-20, -20], [W + 20, -20], ...rightSide(right), ...leftSide(right).slice(0, -1), [r, 2], [l, 2], ...rightSide(left).slice(1), [-20, 66]];
    }
    /** Whether the open page is scrolled: what hangs from the title bar makes room for it then (decor.css). */
    function scrolled() { const p = one('.page.on'); back.classList.toggle('km-scrolled', !!p && p.scrollTop > 4); }

    function place() {
      const W = innerWidth, H = innerHeight, onHome = body.dataset.page === 'home';
      const seen = (q, how = boxOf) => [...document.querySelectorAll(q)].map(how).filter(Boolean);
      const words = onHome ? [...seen('.eyebrow, .tagline, .news-l, .news-h', textBox), ...seen('.wordmark')] : [];
      const boxes = [...words, ...seen('.topnav, .tbi, .win'), ...(onHome ? seen('.launch, .themes, .plate, .news li') : [])];
      const main = one('main'), room = main.getBoundingClientRect(), right = room.right;
      // what covers the right side for a while, and would cut through the spray there: the panel beside the lists (wide
      // windows), the theme editor's drawer, the picture viewer, the note about an update
      const cover = body.classList.contains('te-open') && !body.classList.contains('hb-editing') ? one('.te').offsetWidth : W - right;
      const over = [[W - cover, room.top, W, cover > 0 ? H : 0], ...seen('.viewer.on, .upd')];

      const tray = onHome ? seen('.news').map(b => [b[0] - 15, b[1] - 38, b[2] + 15, b[3]]) : [];   // with the bars that reach out of it

      scrolled();
      drawNav(slant(12, 6)(nav.offsetWidth, nav.offsetHeight));
      drawBank(bank(W, cover > 0 || tray.some(b => b[1] < 87 && b[2] > W - 236)), 9 * rk);
      const t = nav.getBoundingClientRect(), below = one('.tbi').getBoundingClientRect().bottom + 4;
      fit(eave, [[W - 260, 60, 1.75, true], ...[1.3, 1.1, .9].map(k => [t.right + 8 + 69 * k, below + 19 * k, k, true])], [...boxes, ...over, ...tray]);
      // what is free at the window's sides: the margin of the pages (it is a little wider on the home page)
      const side = parseFloat(getComputedStyle(one('#page-settings')).paddingLeft) * room.width / main.offsetWidth;
      fit(twig, shrinking(side / 2, 62, Math.min(1.62, (side - 8) / 27)), boxes);

      if (onHome) { placeLaunch(boxes); placeNews(boxes); placeStand(W, boxes, words); return; }
      const q = Math.min(1, side / 52), y = H * .6, y2 = H * .36;
      const bars = (at, x, rows) => stack(rows.map(([a, b, l]) => (x ? [at + a * q, at + b * q, x - l * q, x + 20] : [at + a * q, at + b * q, -20, l * q])));
      leftBars(bars(y, 0, [[0, 15, 27], [15, 19, 12], [19, 34, 44], [34, 38, 14], [38, 53, 33]]), 8 * rk);
      rightBars(bars(y2, right, [[0, 15, 26], [15, 19, 10], [19, 34, 40], [34, 38, 14], [38, 53, 30]]), 8 * rk);
      leftTwig.put([22 * q, y + 53 * q, 1.45 * q]);
      rightTwig.put([right - 21 * q, y2 + 53 * q, 1.45 * q, true]);
    }

    function placeLaunch(boxes) {
      if (launch.offsetWidth) {
        const [x, y, w, h] = frame(launch, [24, 16, 14, 16]);
        drawLaunch(moved([...rightSide([[0, 13, 0, w - 118], [13, h - 46, 0, w], [h - 46, h - 28, 0, w + 20], [h - 28, h - 24, 0, w], [h - 24, h, 0, w + 7]]), ...leftSide([[0, 17, -14, 0], [17, h, 0, 0]])], x, y));
        const pw = play.offsetWidth, ph = play.offsetHeight, shape = stack([[0, ph / 2, 0, pw - 12], [ph / 2, ph, 12, pw]]);
        play.style.clipPath = `path("${path(shape, ph / 4 * Math.min(1, rk))}")`;
        playLine.setAttribute('d', path(shape, ph / 4 * Math.min(1, rk)));
        playRing.setAttribute('d', path(moved(shape, play.offsetLeft, play.offsetTop), ph / 4 * Math.min(1, rk), -3));
        fit(sprig, [2.9, 2.4, 2].map(k => [x + w - 34, y + 5, k]), inside(launch, boxes.filter(b => b.e !== launch)));
      }
      if (plate.offsetWidth) { const [x, y, w, h] = frame(plate, [9, 16, 9, 14]); drawPlate(moved(slant(12, 2)(w, h), x, y)); }
    }
    function placeNews(boxes) {
      if (!news.offsetWidth) return;
      const [x, y, w, h] = frame(news, [12, 18, 18, 18]), own = inside(news, boxes), around = own.map(b => b.map((v, i) => v - (i % 2 ? y : x)));
      /** How far it is up to the next thing above the tray. */
      const above = (l, r) => Math.min(...around.filter(b => b[0] < r && b[2] > l && b[1] < 0).map(b => -b[3]), 99);
      // the raised bank of the tray's edge ends left of the account plate, and stays lower where there is no room for it
      const p = around[boxes.findIndex(b => b.e === plate)];
      const e = Math.round(clamp(Math.min(300, w * .5), p && p[3] < 0 && p[0] > w * .4 ? p[0] - 290 : 560, 560));
      const raised = above(e * .13, e) > 21 ? [[-18, 0, e * .13, e]] : [];
      if (raised.length && above(e * .35 - 8, e * .664 + 8) > 44) raised.unshift([-38, -22, e * .35, e * .664], [-22, -18, e * .4, e * .59]);
      const end = w - 330 > e && above(w - 320, w - 66) > 21 ? [[-18, 0, w - 320, w - 66]] : [];
      drawNews(moved([...rightSide(raised), ...leftSide(end), ...rightSide(end), ...rightSide([[0, 17, 0, w + 15], [17, 21, 0, w], [21, h - 38, 0, w], [h - 38, h - 21, 0, w + 15], [h - 21, h - 17, 0, w], [h - 17, h, 0, w - 40]]),
        ...leftSide([[0, 21, 0, 0], [21, 38, -15, 0], [38, 42, 0, 0], [42, h - 17, 0, 0], [h - 17, h, 26, 0]]), ...leftSide(raised)], x, y));
      const [, top, right] = inside(news, [one('#page-home').getBoundingClientRect()].map(p => [p.left, p.top, p.right, p.bottom]))[0];
      const ends = [[-1e4, -1e4, 1e4, top], [Math.min(right, x + w + 15), -1e4, 1e4, 1e4]];   // not cut off by the page's top, not over the tray's end
      fit(newsBough, [1.75, 1.5, 1.25, 1].map(k => [x + e, y + (raised.length ? -14 : 3), k]), [...own, ...ends]);
      fit(newsTuft, shrinking(x + w - 74, y - 4, 1.6), [...own, ends[0]]);
    }
    /**
     * A bank of cloud at the player's feet with a branch on either side; its upper bars run to the nearer side of the
     * window. As large as fits the player (t = 1 at 1300x800), smaller where a bar would run behind a text.
     */
    function placeStand(W, boxes, words) {
      const foot = boxOf(pedestal), room = boxOf(stage), there = foot && room;
      const x = there ? (foot[0] + foot[2]) / 2 : W, y = there ? (foot[1] + foot[3]) / 2 : 0, way = x < W / 2 ? -1 : 1, rim = way > 0 ? W + 30 : -30;
      // [top, bottom, from, to] around the middle of the stand, for the side the bars run to; no "to": as far as the window's side
      const rows = [[-88, -68, 72], [-68, -63, 104], [-63, -43, -150], [-43, -38, -70], [-38, -18, -232, 214], [-18, -13, -150, 130], [-13, 7, -186, 250]];
      const bars = t => rows.map(([a, c, l, r]) => { const p = x + way * l * t, q = r === undefined ? rim : x + way * r * t; return [y + a * t, y + c * t, Math.min(p, q), Math.max(p, q)]; });
      const scales = there ? [1, .85, .7, .55].map(f => Math.min((room[3] - room[1]) * f / 483, (Math.min(x, W - x) - 12) / 150)).map(s => (s < 1 ? Math.max(.6, s) : 1 + (s - 1) * .6)) : [];
      const t = scales.find(k => !bars(k).some(([a, c, l, r]) => words.some(o => hits([l, a, r, c], o))));
      drawStand(t && stack(bars(t)), 10 * t * rk);
      fit(bough, t ? shrinking(x + way * 72 * t, y - 80 * t, 1.9 * t, way > 0) : [], boxes);
      fit(tuft, t ? shrinking(x + way * 196 * t, y - 36 * t, 1.9 * t, way < 0) : [], [...boxes, [W + 34 * t, -1e4, 1e4, 1e4], [-1e4, -1e4, -34 * t, 1e4]]);
      petals.style.scale = way < 0 ? '-1 1' : '';
    }

    // ---------------------------------------------------------------- watching
    let queued = 0;
    const soon = () => { queued = queued || requestAnimationFrame(() => { queued = 0; place(); }); };
    const sizes = new ResizeObserver(place);
    for (const e of [root, nav, one('.brand'), one('main'), launch, one('.themes'), plate, news, pedestal]) sizes.observe(e);
    const theme = new MutationObserver(() => { paint(); soon(); });
    theme.observe(root, { attributes: true });
    const page = new MutationObserver(place);
    page.observe(body, { attributes: true, attributeFilter: ['data-page', 'class'] });
    const parts = new MutationObserver(soon);   // a part moved in the layout editor, the note about an update
    for (const e of document.querySelectorAll('[data-hb], .upd')) parts.observe(e, { attributes: true, attributeFilter: ['style', 'class'] });
    document.addEventListener('scroll', scrolled, { signal: off.signal, capture: true, passive: true });
    const rest = () => back.classList.toggle('km-rest', document.hidden);
    document.addEventListener('visibilitychange', rest, { signal: off.signal });
    document.addEventListener('input', e => { if (e.target.type === 'range') fill(e.target); }, { signal: off.signal });

    stop = () => {
      stop = null;
      off.abort();
      for (const o of [sizes, theme, page, parts]) o.disconnect();
      cancelAnimationFrame(queued);
      clearTimeout(later);
      for (const e of made) e.remove();
      document.adoptedStyleSheets = document.adoptedStyleSheets.filter(s => s !== edgeSheet && s !== artSheet);
      root.removeAttribute('data-decor');
      const clean = (e, p) => { e.style.removeProperty(p); if (!e.getAttribute('style')) e.removeAttribute('style'); };
      clean(play, 'clip-path');
      for (const e of document.querySelectorAll('input[type=range]')) clean(e, '--v');
    };
    rest();
    paint();
    place();
    for (const e of document.querySelectorAll('input[type=range]')) fill(e);
  }

  /** How far a slider is filled, for decor.css. */
  function fill(e) {
    const lo = Number(e.min || 0), hi = Number(e.max || 100);
    e.style.setProperty('--v', (100 * (e.value - lo) / (hi - lo)).toFixed(1) + '%');
  }

  window.FzDecor = {
    /** Shows the decoration or takes it away, at once. */
    show(on) {
      if (on && !stop) start();
      else if (!on && stop) stop();
    },
    /** For whoever sets a slider's value from code: moving one is noticed here, setting it is not. */
    slider(e) { if (stop) fill(e); },
  };
})();
