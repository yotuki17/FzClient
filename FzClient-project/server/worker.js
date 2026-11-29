// FzClient users - who is playing with FzClient right now.
// Cloudflare Worker + D1 (binding name: DB). Stores only Minecraft UUIDs and the last time they were seen.
//
//   POST /hello  {"uuid":"<32 hex>"}            -> marks that player as using FzClient now
//   POST /check  {"uuids":["<32 hex>", ...]}    -> {"users":[...]} the ones seen in the last 15 minutes
//   POST /bye    {"uuid":"<32 hex>"}            -> forgets that player (setting turned off)
//   POST /discord/interactions, POST /link, cron  -> the FzClient Discord bot (see "FzClient Discord bot" below)
//   POST /cos/set  {name, serverId, data, cape?} -> stores what that player wears (FzClient cosmetics).
//        Proven like joining a server: the game did a Mojang session "join" with serverId, checked here with
//        hasJoined, so only the account's owner can change it. cape = optional PNG (base64) for a custom cape.
//   POST /cos/get  {"uuids":[...]}              -> {"cosmetics":{uuid: data}}
//   GET  /cos/cape/<sha1>                       -> a custom cape PNG
//   POST /cos/admin/remove {uuid} + header x-admin-key: ADMIN_KEY secret -> takes a player's custom cape down
//   POST /preset/put {code}                    -> {id} a 6 character id for a long FzClient preset code
//   POST /preset/get {id}                      -> {code}
//   Identity check: Mojang refuses requests from Cloudflare (403), so with the secrets VERIFY_URL (the Val Town
//        address of verify.ts) and VERIFY_SECRET set, the check is done there and its signed answer used.
//   GET  /hl/all                                -> {"limits":{"BEDWARS:Lighthouse":105, ...}} build height limits
//        that FzClient players found ("Build height limit reached!"), shared so everyone knows them.
//   POST /hl/report {name, serverId, limits:{key:y}} -> stores what that player found (proven like /cos/set).
//        Each player has one value per map; the shown value is the lowest one at least two players agree on,
//        else the lowest one (a single wrong report is outvoted as soon as two players agree on another).
//   POST /dn/get {nicks:[...]}                  -> {now, found:[{nick, name, gone, how, skin, at}]} who FzClient players
//        found behind these Hypixel nicks (by nick only: there is no lookup from a real name to a nick). name null =
//        no answer any more (gone = the name that left). Answers nobody confirmed for 7 days are not given out.
//   POST /dn/report {name, serverId, items:[{nick, real, how: skin|numbers, skin, age} | {nick, how: 'reset', age}]}
//        -> {ok, now, results} (proven like /cos/set). One name per nick and one nick per name, the newest find
//        winning either way (age = ms since it was found). 'reset' takes back an answer you sent. Limits: 20 items
//        per report, one report per 10 s and 200 items a day per player, 20,000 items a day for everyone.
//   POST /dn/admin/purge {uuid} + header x-admin-key -> takes back everything that player sent and refuses more
//   GET  /cf/v1/...                             -> CurseForge API for the launcher (Minecraft mods only).
//        The CurseForge API key stays here as the secret CF_API_KEY, so it is never inside the launcher.
//   POST /dvc/id {}                             -> {id} the Discord application of the voice chat HUD
//   POST /dvc/token {grant_type, code | refresh_token} -> Discord's OAuth2 token answer. The application's
//        secrets DISCORD_CLIENT_ID and DISCORD_SECRET stay here, so they are never inside the game.

const ONLINE_MS = 15 * 60 * 1000;

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' },
  });
}

/** Minecraft UUID as 32 lower-case hex characters, or null. */
function clean(v) {
  const s = String(v || '').toLowerCase().replace(/-/g, '');
  return /^[0-9a-f]{32}$/.test(s) ? s : null;
}

// Only the read-only CurseForge calls the launcher needs.
const CF_PATHS = [
  /^\/v1\/mods\/search$/,
  /^\/v1\/mods\/\d{1,10}$/,
  /^\/v1\/mods\/\d{1,10}\/files$/,
  /^\/v1\/mods\/\d{1,10}\/files\/\d{1,12}$/,
];

async function curseforge(req, env, ctx, url) {
  if (req.method !== 'GET') return json({ error: 'method' }, 405);
  // the key exactly as CurseForge gave it: spaces, line breaks or quotes from copy & paste are dropped
  const apiKey = String(env.CF_API_KEY || '').trim().replace(/^["'`]+|["'`]+$/g, '').trim();
  if (!apiKey) return json({ error: 'no key' }, 503);
  const sub = url.pathname.slice(3);   // "/cf/v1/..." -> "/v1/..."
  if (!CF_PATHS.some(r => r.test(sub))) return json({ error: 'not allowed' }, 403);
  if (sub === '/v1/mods/search' && url.searchParams.get('gameId') !== '432') return json({ error: 'minecraft only' }, 403);

  // the same answer for 10 minutes: fewer calls against the key's limit
  const cache = caches.default;
  const key = new Request('https://cf-cache.fzclient' + sub + url.search);
  const hit = await cache.match(key);
  if (hit) return hit;
  const res = await fetch('https://api.curseforge.com' + sub + url.search, {
    // CurseForge turns away requests without a User-Agent (the answer is then "API Key missing or invalid")
    headers: { 'x-api-key': apiKey, Accept: 'application/json', 'User-Agent': 'FzClient-Launcher (github.com/yotuki17/FzClient)' },
  });
  const out = new Response(res.body, {
    status: res.status,
    headers: { 'Content-Type': 'application/json', 'Cache-Control': res.ok ? 'public, max-age=600' : 'no-store' },
  });
  if (res.ok) ctx.waitUntil(cache.put(key, out.clone()));
  return out;
}

// ---------------------------------------------------------------- cosmetics

// Any short lowercase id is kept: the game ignores ids it does not know, so new cosmetics in the mod
// do not need a Worker update. 'custom' (an uploaded cape) is handled below.
const ID = /^[a-z0-9_]{1,24}$/;

let tablesReady = false;
async function tables(env) {
  if (tablesReady) return;
  await env.DB.batch([
    env.DB.prepare('CREATE TABLE IF NOT EXISTS cosmetics (uuid TEXT PRIMARY KEY, data TEXT NOT NULL, updated INTEGER NOT NULL)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS capes (hash TEXT PRIMARY KEY, png BLOB NOT NULL, owner TEXT NOT NULL, created INTEGER NOT NULL)'),
  ]);
  tablesReady = true;
}

const pick = v => (typeof v === 'string' && ID.test(v) ? v : '');

/** Only the known fields, with values the game can draw. */
function cleanData(d) {
  d = d && typeof d === 'object' ? d : {};
  const out = { cape: pick(d.cape), aura: pick(d.aura) };
  const halo = pick(d.halo);
  if (halo) out.halo = halo;
  const pet = pick(d.pet);
  if (pet) out.pet = pet;
  return out;
}

/** Width / height of a PNG, or null. */
function pngSize(b) {
  if (b.length < 24 || b[0] !== 0x89 || b[1] !== 0x50 || b[2] !== 0x4e || b[3] !== 0x47) return null;
  const v = new DataView(b.buffer, b.byteOffset, b.byteLength);
  return { w: v.getUint32(16), h: v.getUint32(20) };
}

async function sha1(bytes) {
  const d = new Uint8Array(await crypto.subtle.digest('SHA-1', bytes));
  return [...d].map(x => x.toString(16).padStart(2, '0')).join('');
}

/**
 * Mojang says this account did a session "join" with this serverId just now: the request really is from them.
 * {id} when proven, else {status}: Mojang's HTTP status (204 = no such join, others = Mojang could not answer).
 */
async function verify(env, name, serverId) {
  if (!/^[A-Za-z0-9_]{1,16}$/.test(String(name || '')) || !/^-?[0-9a-f]{1,64}$/.test(String(serverId || ''))) return { status: 0 };
  if (env.VERIFY_URL && env.VERIFY_SECRET) return verifyRemote(env, name, serverId);
  const url = 'https://sessionserver.mojang.com/session/minecraft/hasJoined?username=' + encodeURIComponent(name)
    + '&serverId=' + encodeURIComponent(serverId);
  // Mojang sometimes turns Cloudflare away (403): ask a few different ways, report every answer.
  const ways = [
    { headers: { 'User-Agent': 'FzClient-Users' } },
    { headers: { Accept: 'application/json' } },
    { headers: { 'User-Agent': 'FzClient-Users (github.com/yotuki17/FzClient)', Accept: 'application/json' }, cf: { cacheTtl: 0, cacheEverything: false } },
  ];
  const statuses = [];
  for (const w of ways) {
    let res;
    try {
      res = await fetch(url, w);
    } catch {
      statuses.push(-1);
      continue;
    }
    statuses.push(res.status);
    if (res.status === 200) {
      try {
        const id = clean((await res.json()).id);
        if (id) return { id, status: statuses };
      } catch { /* try the next way */ }
    }
    if (res.status === 204) break;   // Mojang answered: no such join
  }
  return { status: statuses };
}

/**
 * The same check done by verify.ts on Val Town (Mojang turns Cloudflare away). Its answer is signed with
 * HMAC-SHA256 and the shared secret VERIFY_SECRET, so nobody in between can fake it; answers older than a minute
 * are refused.
 */
async function verifyRemote(env, name, serverId) {
  let p;
  try {
    const base = String(env.VERIFY_URL).trim().replace(/\/+$/, '');
    const res = await fetch(base + '/?username=' + encodeURIComponent(name) + '&serverId=' + encodeURIComponent(serverId));
    if (res.status !== 200) return { status: 'verifier ' + res.status };
    p = await res.json();
  } catch {
    return { status: 'verifier unreachable' };
  }
  const id = typeof p.id === 'string' ? p.id : '';
  const status = Number(p.status);
  const ts = Number(p.ts);
  if (!Number.isFinite(ts) || Math.abs(Date.now() - ts) > 60000) return { status: 'verifier stale' };
  const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(String(env.VERIFY_SECRET).trim()),
    { name: 'HMAC', hash: 'SHA-256' }, false, ['verify']);
  const sig = String(p.sig || '');
  if (!/^[0-9a-f]{64}$/.test(sig)) return { status: 'verifier bad signature' };
  const sigBytes = new Uint8Array(sig.match(/../g).map(h => parseInt(h, 16)));
  const ok = await crypto.subtle.verify('HMAC', key, sigBytes, new TextEncoder().encode(`${id}|${name}|${serverId}|${status}|${ts}`));
  if (!ok) return { status: 'verifier bad signature' };
  const clean_id = clean(id);
  return clean_id ? { id: clean_id, status } : { status };
}

async function cosmetics(req, env, url) {
  await tables(env);
  const now = Date.now();

  if (req.method === 'GET' && url.pathname.startsWith('/cos/cape/')) {
    const hash = url.pathname.slice('/cos/cape/'.length);
    if (!/^[0-9a-f]{40}$/.test(hash)) return json({ error: 'bad hash' }, 400);
    const row = await env.DB.prepare('SELECT png FROM capes WHERE hash = ?1').bind(hash).first();
    if (!row) return json({ error: 'not found' }, 404);
    return new Response(new Uint8Array(row.png), { headers: { 'Content-Type': 'image/png', 'Cache-Control': 'public, max-age=86400' } });
  }
  if (req.method !== 'POST') return json({ error: 'method' }, 405);
  let body;
  try { body = await req.json(); } catch { return json({ error: 'bad json' }, 400); }

  if (url.pathname === '/cos/get') {
    const ids = [...new Set((Array.isArray(body.uuids) ? body.uuids : []).map(clean).filter(Boolean))].slice(0, 300);
    const out = {};
    for (let i = 0; i < ids.length; i += 90) {
      const part = ids.slice(i, i + 90);
      const r = await env.DB.prepare('SELECT uuid, data FROM cosmetics WHERE uuid IN (' + part.map(() => '?').join(',') + ')').bind(...part).all();
      for (const row of r.results) { try { out[row.uuid] = JSON.parse(row.data); } catch { /* skip */ } }
    }
    return json({ cosmetics: out });
  }

  if (url.pathname === '/cos/set') {
    const v = await verify(env, body.name, body.serverId);
    const id = v.id;
    if (!id) return json({ error: 'not verified', mojang: v.status }, 403);
    const old = await env.DB.prepare('SELECT data, updated FROM cosmetics WHERE uuid = ?1').bind(id).first();
    if (old && now - old.updated < 3000) return json({ error: 'too fast' }, 429);
    const data = cleanData(body.data);
    let capeHash = '';
    try { capeHash = old ? (JSON.parse(old.data).capeHash || '') : ''; } catch { /* none */ }

    if (typeof body.cape === 'string' && body.cape) {
      let bytes;
      try { bytes = Uint8Array.from(atob(body.cape), c => c.charCodeAt(0)); } catch { return json({ error: 'bad cape' }, 400); }
      const size = pngSize(bytes);
      if (!size || bytes.length > 256 * 1024 || size.w !== size.h * 2 || size.w < 64 || size.w > 1024) {
        return json({ error: 'cape must be a PNG, twice as wide as tall, 64-1024 wide, up to 256KB' }, 400);
      }
      capeHash = await sha1(bytes);
      await env.DB.prepare('INSERT OR IGNORE INTO capes (hash, png, owner, created) VALUES (?1, ?2, ?3, ?4)').bind(capeHash, bytes, id, now).run();
    }
    if (data.cape === 'custom' && capeHash) data.capeHash = capeHash;
    else if (data.cape === 'custom') data.cape = '';
    await env.DB.prepare('INSERT INTO cosmetics (uuid, data, updated) VALUES (?1, ?2, ?3) ON CONFLICT(uuid) DO UPDATE SET data = ?2, updated = ?3')
      .bind(id, JSON.stringify(data), now).run();
    // custom capes nobody uses any more
    await env.DB.prepare('DELETE FROM capes WHERE owner = ?1 AND hash != ?2').bind(id, data.capeHash || '').run();
    return json({ ok: true, capeHash: data.capeHash || '', mojang: v.status });
  }

  if (url.pathname === '/cos/admin/remove') {
    if (!env.ADMIN_KEY || req.headers.get('x-admin-key') !== env.ADMIN_KEY) return json({ error: 'forbidden' }, 403);
    const id = clean(body.uuid);
    if (!id) return json({ error: 'bad uuid' }, 400);
    const row = await env.DB.prepare('SELECT data FROM cosmetics WHERE uuid = ?1').bind(id).first();
    if (row) {
      const d = JSON.parse(row.data);
      if (d.capeHash) await env.DB.prepare('DELETE FROM capes WHERE hash = ?1').bind(d.capeHash).run();
      d.cape = ''; delete d.capeHash;
      await env.DB.prepare('UPDATE cosmetics SET data = ?2 WHERE uuid = ?1').bind(id, JSON.stringify(d)).run();
    }
    return json({ ok: true });
  }
  return json({ error: 'not found' }, 404);
}

// ---------------------------------------------------------------- short preset codes

// 6 characters from 31 that are hard to mix up (no 0/O, 1/I/L): about 887 million codes.
const SHORT_CHARS = '23456789ABCDEFGHJKMNPQRSTUVWXYZ';
const SHORT = /^[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{6}$/;
const LONG = /^FZ[12]-[A-Za-z0-9_-]{1,6000}$/;

let presetsReady = false;
async function presetTable(env) {
  if (presetsReady) return;
  await env.DB.batch([
    env.DB.prepare('CREATE TABLE IF NOT EXISTS presets (id TEXT PRIMARY KEY, hash TEXT NOT NULL UNIQUE, code TEXT NOT NULL, created INTEGER NOT NULL)'),
  ]);
  presetsReady = true;
}

function shortId() {
  const b = crypto.getRandomValues(new Uint8Array(6));
  let s = '';
  for (const x of b) s += SHORT_CHARS[x % SHORT_CHARS.length];
  return s;
}

/** POST /preset/put {code} -> {id}. The same code always gets the same id. */
async function presetPut(env, body) {
  const code = String(body.code || '').trim();
  if (!LONG.test(code)) return json({ error: 'bad code' }, 400);
  await presetTable(env);
  const hash = await sha1(new TextEncoder().encode(code));
  const old = await env.DB.prepare('SELECT id FROM presets WHERE hash = ?1').bind(hash).first();
  if (old) return json({ id: old.id });
  for (let i = 0; i < 6; i++) {
    const id = shortId();
    const r = await env.DB.prepare('INSERT OR IGNORE INTO presets (id, hash, code, created) VALUES (?1, ?2, ?3, ?4)')
      .bind(id, hash, code, Date.now()).run();
    if (r.meta && r.meta.changes > 0) return json({ id });
    const again = await env.DB.prepare('SELECT id FROM presets WHERE hash = ?1').bind(hash).first();
    if (again) return json({ id: again.id });   // saved by someone else at the same moment
  }
  return json({ error: 'busy' }, 503);
}

/** POST /preset/get {id} -> {code} */
async function presetGet(env, body) {
  const id = String(body.id || '').trim().toUpperCase();
  if (!SHORT.test(id)) return json({ error: 'bad id' }, 400);
  await presetTable(env);
  const row = await env.DB.prepare('SELECT code FROM presets WHERE id = ?1').bind(id).first();
  return row ? json({ code: row.code }) : json({ error: 'not found' }, 404);
}

// ------------------------------------------------------------------ build height limits

const HL_KEY = /^[A-Z_?]{1,24}:[^\u0000-\u001f"\\]{1,40}$/;
let hlReady = false;
async function hlTable(env) {
  if (hlReady) return;
  await env.DB.batch([
    env.DB.prepare('CREATE TABLE IF NOT EXISTS heightlimits (key TEXT NOT NULL, uuid TEXT NOT NULL, y INTEGER NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (key, uuid))'),
    env.DB.prepare('CREATE INDEX IF NOT EXISTS heightlimits_uuid ON heightlimits (uuid, at)'),
  ]);
  hlReady = true;
}

async function heightLimits(req, env, url) {
  await hlTable(env);
  if (url.pathname === '/hl/all') {
    const r = await env.DB.prepare('SELECT key, y, COUNT(*) AS n FROM heightlimits GROUP BY key, y').all();
    const best = {};
    for (const row of r.results) {
      const b = best[row.key];
      // agreed on by two or more players beats a lone report; then the lower one
      const agreed = row.n >= 2;
      if (!b || (agreed && !b.agreed) || (agreed === b.agreed && row.y < b.y)) best[row.key] = { y: row.y, agreed };
    }
    const limits = {};
    for (const k of Object.keys(best)) limits[k] = best[k].y;
    return json({ limits });
  }
  if (url.pathname === '/hl/report' && req.method === 'POST') {
    let body;
    try { body = await req.json(); } catch { return json({ error: 'bad json' }, 400); }
    const v = await verify(env, body.name, body.serverId);
    const id = v.id;
    if (!id) return json({ error: 'not verified', mojang: v.status }, 403);
    const now = Date.now();
    const recent = await env.DB.prepare('SELECT COUNT(*) AS n FROM heightlimits WHERE uuid = ?1 AND at > ?2').bind(id, now - 20000).first();
    if (recent && recent.n > 0) return json({ error: 'too fast' }, 429);
    const total = await env.DB.prepare('SELECT COUNT(*) AS n FROM heightlimits WHERE uuid = ?1').bind(id).first();
    const room = Math.max(0, 1000 - (total ? total.n : 0));
    const src = body.limits && typeof body.limits === 'object' ? body.limits : {};
    const rows = [];
    for (const k of Object.keys(src).slice(0, 50)) {
      const y = src[k];
      if (!HL_KEY.test(k) || !Number.isInteger(y) || y < 1 || y > 255) continue;
      rows.push(env.DB.prepare('INSERT INTO heightlimits (key, uuid, y, at) VALUES (?1, ?2, ?3, ?4) ON CONFLICT(key, uuid) DO UPDATE SET y = ?3, at = ?4')
        .bind(k, id, y, now));
    }
    if (rows.length > room) rows.length = room;
    if (rows.length) await env.DB.batch(rows);
    return json({ ok: true, saved: rows.length });
  }
  return json({ error: 'not found' }, 404);
}

// ------------------------------------------------------------------ shared denick answers

// One name per nick and one nick per name, the newest answer winning either way (the same rule as Denick.resolve
// in the mod). "Newest" = when the answer was found (the client sends its age), not when it got here.
// Only skin and numbers answers (public data); party and by-hand answers stay in the game that found them.
const DN_NAME = /^[A-Za-z0-9_]{1,16}$/;
const DN_SKIN = /^[0-9a-f]{0,64}$/;
const DN_HOW = new Set(['skin', 'numbers']);
const DN_DAY = 86400000;
const DN_TTL = 7 * DN_DAY;            // an answer nobody confirmed for a week is not given out any more
const DN_MAX_AGE = 10 * 60 * 1000;   // how old a reported find may say it is
const DN_ITEMS_DAY = 200;             // per player per day
const DN_ITEMS_ALL = 20000;           // everyone together per day (keeps D1's free daily writes safe)
const DN_LAST = new Map();            // per IP: last request (a light brake, per worker instance)

let dnReady = false;
async function dnTables(env) {
  if (dnReady) return;
  await env.DB.batch([
    // nick / name_l lower case; name as written; name NULL = no answer any more (gone = the name that left)
    env.DB.prepare('CREATE TABLE IF NOT EXISTS denicks (nick TEXT PRIMARY KEY, name TEXT, name_l TEXT, gone TEXT, how TEXT NOT NULL, skin TEXT NOT NULL, at INTEGER NOT NULL, seen INTEGER NOT NULL, uuid TEXT NOT NULL)'),
    env.DB.prepare('CREATE UNIQUE INDEX IF NOT EXISTS denicks_name ON denicks (name_l)'),
    env.DB.prepare('CREATE INDEX IF NOT EXISTS denicks_seen ON denicks (seen)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS dn_quota (uuid TEXT NOT NULL, day INTEGER NOT NULL, n INTEGER NOT NULL, last INTEGER NOT NULL, PRIMARY KEY (uuid, day))'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS dn_banned (uuid TEXT PRIMARY KEY, at INTEGER NOT NULL)'),
  ]);
  dnReady = true;
}

function dnBrake(req, gap) {
  const ip = (req.headers.get('cf-connecting-ip') || '') + '|' + gap;
  const now = Date.now();
  if (now - (DN_LAST.get(ip) || 0) < gap) return true;
  DN_LAST.set(ip, now);
  if (DN_LAST.size > 5000) DN_LAST.clear();
  return false;
}

const dnStr = (v, re) => (typeof v === 'string' && re.test(v) ? v : null);

async function denicks(req, env, ctx, url) {
  if (req.method !== 'POST') return json({ error: 'post' }, 405);
  let body;
  try { body = await req.json(); } catch { return json({ error: 'bad json' }, 400); }
  if (!body || typeof body !== 'object') return json({ error: 'bad json' }, 400);
  await dnTables(env);

  if (url.pathname === '/dn/get') {
    if (dnBrake(req, 300)) return json({ error: 'too fast' }, 429);
    const nicks = [...new Set((Array.isArray(body.nicks) ? body.nicks : []).map(v => dnStr(v, DN_NAME)).filter(Boolean)
      .map(v => v.toLowerCase()))].slice(0, 100);
    const now = Date.now();
    const found = [];
    for (let i = 0; i < nicks.length; i += 90) {   // D1 allows up to 100 bound values per query
      const part = nicks.slice(i, i + 90);
      const r = await env.DB.prepare('SELECT nick, name, gone, how, skin, at FROM denicks WHERE seen > ? AND nick IN ('
        + part.map(() => '?').join(',') + ')').bind(now - DN_TTL, ...part).all();
      for (const row of r.results) found.push({ nick: row.nick, name: row.name, gone: row.gone, how: row.how, skin: row.skin, at: row.at });
    }
    return json({ now, found });
  }

  if (url.pathname === '/dn/report') {
    if (dnBrake(req, 3000)) return json({ error: 'too fast' }, 429);
    // the items first: nothing usable = no identity check
    const byNick = new Map();   // in order; a later item for the same nick replaces an earlier one
    for (const it of (Array.isArray(body.items) ? body.items : []).slice(0, 20)) {
      if (!it || typeof it !== 'object') continue;
      const nick = dnStr(it.nick, DN_NAME);
      const age = Number(it.age);
      if (!nick || !Number.isFinite(age)) continue;
      const k = nick.toLowerCase();
      const a = Math.min(DN_MAX_AGE, Math.max(0, Math.floor(age)));
      if (it.how === 'reset') {
        byNick.delete(k);
        byNick.set(k, { k, reset: true, age: a });
        continue;
      }
      const real = dnStr(it.real, DN_NAME);
      const skin = typeof it.skin === 'string' && DN_SKIN.test(it.skin) ? it.skin : null;
      if (!real || real.toLowerCase() === k || !DN_HOW.has(it.how) || skin == null) continue;
      byNick.delete(k);
      byNick.set(k, { k, real, rl: real.toLowerCase(), how: it.how, skin, age: a });
    }
    const items = [...byNick.values()];
    if (!items.length) return json({ error: 'nothing' }, 400);
    const v = await verify(env, body.name, body.serverId);
    const id = v.id;
    if (!id) return json({ error: 'not verified', mojang: v.status }, 403);
    if (await env.DB.prepare('SELECT uuid FROM dn_banned WHERE uuid = ?1').bind(id).first()) return json({ error: 'blocked' }, 403);
    const now = Date.now();
    const day = Math.floor(now / DN_DAY);
    const mine = await env.DB.prepare('SELECT n, last FROM dn_quota WHERE uuid = ?1 AND day = ?2').bind(id, day).first();
    if (mine && now - mine.last < 10000) return json({ error: 'too fast' }, 429);
    if (mine && mine.n + items.length > DN_ITEMS_DAY) return json({ error: 'daily limit' }, 429);
    const all = await env.DB.prepare('SELECT n FROM dn_quota WHERE uuid = ?1 AND day = ?2').bind('*', day).first();
    if (all && all.n + items.length > DN_ITEMS_ALL) return json({ error: 'busy' }, 503);
    // counted in one step each (two reports at the same moment both count), then checked on the result
    const upQuota = 'INSERT INTO dn_quota (uuid, day, n, last) VALUES (?1, ?2, ?3, ?4) ON CONFLICT(uuid, day) DO UPDATE SET n = dn_quota.n + excluded.n, last = excluded.last';
    await env.DB.batch([
      env.DB.prepare(upQuota).bind(id, day, items.length, now),
      env.DB.prepare(upQuota).bind('*', day, items.length, now),
    ]);
    const counted = await env.DB.prepare('SELECT n FROM dn_quota WHERE uuid = ?1 AND day = ?2').bind(id, day).first();
    if (counted && counted.n > DN_ITEMS_DAY) return json({ error: 'daily limit' }, 429);

    const results = [];
    for (const it of items) {
      try {
        results.push(await dnApply(env, it, id, now));
      } catch (e) {
        results.push('error');   // e.g. another report changed the same rows at the same moment
      }
    }
    if (Math.random() < 0.02) {
      ctx.waitUntil(env.DB.batch([
        env.DB.prepare('DELETE FROM denicks WHERE seen < ?1').bind(now - DN_TTL),
        env.DB.prepare('DELETE FROM dn_quota WHERE day < ?1').bind(day - 1),
      ]).catch(() => {}));
    }
    return json({ ok: true, now, results });
  }

  if (url.pathname === '/dn/admin/purge') {
    // takes back everything one player sent (they become "no answer" for everyone) and refuses their reports
    if (!env.ADMIN_KEY || req.headers.get('x-admin-key') !== env.ADMIN_KEY) return json({ error: 'forbidden' }, 403);
    const id = clean(body.uuid);
    if (!id) return json({ error: 'bad uuid' }, 400);
    const now = Date.now();
    const r = await env.DB.batch([
      env.DB.prepare('INSERT OR IGNORE INTO dn_banned (uuid, at) VALUES (?1, ?2)').bind(id, now),
      env.DB.prepare("UPDATE denicks SET gone = name_l, name = NULL, name_l = NULL, how = 'purged', at = ?2, seen = ?2 WHERE uuid = ?1 AND name_l IS NOT NULL").bind(id, now),
    ]);
    return json({ ok: true, removed: r[1].meta.changes });
  }
  return json({ error: 'not found' }, 404);
}

/** One reported item, by the rule above. The answer: 'new', 'same', 'older', 'moved', 'reset' or 'ignored'. */
async function dnApply(env, it, id, now) {
  const row = await env.DB.prepare('SELECT name_l, gone, uuid, at FROM denicks WHERE nick = ?1').bind(it.k).first();
  if (it.reset) {
    // taking back an answer: only one you sent yourself
    if (!row || row.name_l == null || row.uuid !== id) return 'ignored';
    const when = now - it.age;   // when it was typed
    if (row.at > when) return 'older';
    await env.DB.prepare("UPDATE denicks SET gone = name_l, name = NULL, name_l = NULL, how = 'reset', at = ?2, seen = ?4 WHERE nick = ?1 AND uuid = ?3 AND at <= ?2")
      .bind(it.k, when, id, now).run();
    return 'reset';
  }
  const at = now - it.age;
  if (row && row.name_l === it.rl) {
    // the same answer again: the name stays as it is; it now counts from this newer find (as in the game) and does
    // not run out
    await env.DB.batch([
      env.DB.prepare('UPDATE denicks SET at = ?2, skin = ?3 WHERE nick = ?1 AND at < ?2').bind(it.k, at, it.skin),
      env.DB.prepare('UPDATE denicks SET seen = ?2 WHERE nick = ?1').bind(it.k, now),
    ]);
    return 'same';
  }
  // something newer is known about this nick (another answer, or this very name leaving it)
  if (row && row.at > at && (row.name_l != null || row.gone === it.rl)) return 'older';
  const holder = await env.DB.prepare('SELECT nick, at FROM denicks WHERE name_l = ?1').bind(it.rl).first();
  if (holder && holder.at > at) {   // a tie: the later report (or item) wins
    // this player was found under another nick later: in time order this answer came and went again, so the
    // nick's earlier answer is gone too
    if (row && row.name_l != null) {
      await env.DB.prepare("UPDATE denicks SET gone = name_l, name = NULL, name_l = NULL, how = 'moved', at = ?2, seen = ?3 WHERE nick = ?1 AND at <= ?2")
        .bind(it.k, at, now).run();
    }
    return 'moved';
  }
  await env.DB.batch([
    // the same player under another nick: that nick loses the name
    // (the times are checked again in the writes: another report may have changed the rows since they were read)
    env.DB.prepare("UPDATE denicks SET gone = name_l, name = NULL, name_l = NULL, how = 'moved', at = ?3, seen = ?4 WHERE name_l = ?1 AND nick <> ?2 AND at <= ?3")
      .bind(it.rl, it.k, at, now),
    env.DB.prepare('INSERT INTO denicks (nick, name, name_l, gone, how, skin, at, seen, uuid) VALUES (?1, ?2, ?3, NULL, ?4, ?5, ?6, ?7, ?8) '
      + 'ON CONFLICT(nick) DO UPDATE SET name = excluded.name, name_l = excluded.name_l, gone = NULL, how = excluded.how, '
      + 'skin = excluded.skin, at = excluded.at, seen = excluded.seen, uuid = excluded.uuid WHERE denicks.at <= excluded.at OR denicks.name_l IS NULL')
      .bind(it.k, it.real, it.rl, it.how, it.skin, at, now, id),
  ]);
  return 'new';
}

// ------------------------------------------------------------------ Discord voice chat HUD

const DVC_REDIRECT = 'http://localhost';
const DVC_LAST = new Map();   // per IP: last token request (a light brake, per worker instance)

async function discordVc(req, env, url) {
  if (req.method !== 'POST') return json({ error: 'post' }, 405);
  const id = String(env.DISCORD_CLIENT_ID || '');
  if (!/^\d{17,20}$/.test(id) || !env.DISCORD_SECRET) return json({ error: 'not set up' }, 503);
  if (url.pathname === '/dvc/id') return json({ id });
  if (url.pathname !== '/dvc/token') return json({ error: 'not found' }, 404);
  const ip = req.headers.get('cf-connecting-ip') || '';
  const now = Date.now();
  if (now - (DVC_LAST.get(ip) || 0) < 2000) return json({ error: 'slow down' }, 429);
  DVC_LAST.set(ip, now);
  if (DVC_LAST.size > 5000) DVC_LAST.clear();
  let body;
  try { body = await req.json(); } catch { return json({ error: 'bad json' }, 400); }
  const p = new URLSearchParams();
  p.set('client_id', id);
  p.set('client_secret', env.DISCORD_SECRET);
  if (body.grant_type === 'authorization_code' && typeof body.code === 'string' && /^[\w-]{10,100}$/.test(body.code)) {
    p.set('grant_type', 'authorization_code');
    p.set('code', body.code);
    p.set('redirect_uri', DVC_REDIRECT);
  } else if (body.grant_type === 'refresh_token' && typeof body.refresh_token === 'string' && /^[\w-]{10,200}$/.test(body.refresh_token)) {
    p.set('grant_type', 'refresh_token');
    p.set('refresh_token', body.refresh_token);
  } else {
    return json({ error: 'bad request' }, 400);
  }
  const r = await fetch('https://discord.com/api/oauth2/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'User-Agent': 'FzClient (voice hud)' },
    body: p.toString(),
  });
  const text = await r.text();
  return new Response(text, { status: r.status, headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' } });
}

// ---- FzClient Discord bot --------------------------------------------------------------------------------------
//
//   POST /discord/interactions   Discord's Interactions Endpoint URL (slash commands, signed with Ed25519):
//        /fzclient ign:<name>     when that player started using FzClient, online now or not, their level
//        /fzclient-link           a 6 digit code; typed in the game as /fzlink <code> it links the two accounts
//                                 (and gives the FzClient role in FzClient's own server)
//        /fzclient-setup [channel] where this server gets the "new FzClient version" posts (no channel = stop)
//   POST /link {name, serverId, code}  from the game (proven like /cos/set): links that player to the code's
//        Discord account -> {ok, role: granted | not_member | off | failed}. The account is checked before the
//        code, every bad code gets the same answer, and 10 bad codes in 10 minutes stop that account for a while.
//   POST /profile {name, serverId, show}  from the game at each start (proven): show = the player lets others see
//        that they use FzClient. Sets the "using FzClient since" date the first time; show false hides the player
//        from /fzclient. (/hello and /bye are not proven, so they only move the 15-minute online flag.)
//   /fzclient-download <channel> (Manage Server) posts the download panel (Windows / Mac / site buttons).
//   /fzclient-verify <channel> (Manage Server) puts a panel with a "Verify" button there; pressing it is the
//        same as /fzclient-link (a code only that person sees; already linked = the role right away).
//   Cron (scheduled): registers the slash commands when they changed, and posts each new GitHub release to every
//        channel set with /fzclient-setup (the news lines come from the launcher's news card of that version).
//
// Secrets / variables: DISCORD_BOT_TOKEN (secret), DISCORD_PUBLIC_KEY (the app's public key), DISCORD_CLIENT_ID
// (already there for the VC HUD), DISCORD_GUILD_ID + DISCORD_ROLE_ID (FzClient's server and its role; optional),
// DISCORD_VERIFY_ROLE_ID (optional: the role the verify panel's "Verify" button gives to anyone, for people
// without FzClient; FzClient's server only),
// DISCORD_LEVEL_ROLES (optional: role ids in FzClient's server, comma separated, that count as a "level" such as
// admin or tester; /fzclient shows the name of the highest of them a linked player has, live from Discord).
// Stores: profiles (uuid, first = first proven start, hidden, level = shown rank), links (discord id <-> uuid),
// link_codes, link_tries (bad codes per account), announce (guild -> channel), bot_state (what was announced /
// registered last, and which servers already got the newest post).

const DISCORD_API = 'https://discord.com/api/v10';
const REPO_SLUG = 'yotuki17/FzClient';
const LINK_CODE_MS = 10 * 60 * 1000;
let botTablesReady = false;

async function botTables(env) {
  if (botTablesReady) return;
  await env.DB.batch([
    env.DB.prepare('CREATE TABLE IF NOT EXISTS profiles (uuid TEXT PRIMARY KEY, first INTEGER, hidden INTEGER NOT NULL DEFAULT 0, level TEXT)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS link_tries (uuid TEXT PRIMARY KEY, n INTEGER NOT NULL, since INTEGER NOT NULL)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS links (discord_id TEXT PRIMARY KEY, uuid TEXT NOT NULL UNIQUE, at INTEGER NOT NULL)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS link_codes (code TEXT PRIMARY KEY, discord_id TEXT NOT NULL, exp INTEGER NOT NULL)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS announce (guild_id TEXT PRIMARY KEY, channel_id TEXT NOT NULL, at INTEGER NOT NULL)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS bot_state (k TEXT PRIMARY KEY, v TEXT NOT NULL)'),
  ]);
  botTablesReady = true;
}

/** The slash commands (registered by the cron whenever this list changes). */
const COMMANDS = [
  {
    name: 'fzclient', type: 1,
    description: 'Show a player\'s FzClient info',
    description_localizations: { ja: 'プレイヤーの FzClient 情報を表示' },
    options: [{
      name: 'ign', type: 3, required: true, min_length: 1, max_length: 16,
      description: 'Minecraft name', description_localizations: { ja: 'Minecraft の名前' },
    }],
  },
  {
    name: 'fzclient-link', type: 1,
    description: 'Link your Discord account to your Minecraft account',
    description_localizations: { ja: 'Discord アカウントを Minecraft アカウントと連携' },
  },
  {
    name: 'fzclient-setup', type: 1, dm_permission: false, default_member_permissions: '32',   // Manage Server
    description: 'Post new FzClient versions to a channel (no channel = stop)',
    description_localizations: { ja: 'FzClient の新バージョンをお知らせするチャンネル（指定なし = やめる）' },
    options: [{
      name: 'channel', type: 7, required: false, channel_types: [0, 5],
      description: 'Channel for the posts', description_localizations: { ja: 'お知らせを流すチャンネル' },
    }],
  },
  {
    name: 'fzclient-download', type: 1, dm_permission: false, default_member_permissions: '32',   // Manage Server
    description: 'Post the FzClient download panel (Windows / Mac buttons)',
    description_localizations: { ja: 'FzClient のダウンロード案内を置く（Windows / Mac ボタン）' },
    options: [{
      name: 'channel', type: 7, required: true, channel_types: [0, 5],
      description: 'Channel for the panel', description_localizations: { ja: '案内を置くチャンネル' },
    }],
  },
  {
    name: 'fzclient-verify', type: 1, dm_permission: false, default_member_permissions: '32',   // Manage Server
    description: 'Post a "link with FzClient" button (link + role in one go)',
    description_localizations: { ja: 'FzClient 認証ボタンを置く（連携とロールを一度に）' },
    options: [{
      name: 'channel', type: 7, required: true, channel_types: [0, 5],
      description: 'Channel for the button', description_localizations: { ja: 'ボタンを置くチャンネル' },
    }],
  },
];

/** custom_id of the button on the verify panel (pressing it is the same as /fzclient-link). */
const VERIFY_BUTTON = 'fzclient:link';
/** custom_id of the panel's plain "Verify" button (no game needed: gives DISCORD_VERIFY_ROLE_ID). */
const GUEST_BUTTON = 'fzclient:verify';

function hexBytes(h) {
  const s = String(h || '').trim();
  if (!/^([0-9a-f]{2})+$/i.test(s)) return null;
  return new Uint8Array(s.match(/../g).map(x => parseInt(x, 16)));
}

/** True when Discord signed this request (Interactions Endpoint URL requirement). */
async function discordSigned(env, req, body) {
  const sig = hexBytes(req.headers.get('X-Signature-Ed25519'));
  const ts = req.headers.get('X-Signature-Timestamp') || '';
  const pub = hexBytes(env.DISCORD_PUBLIC_KEY);
  if (!sig || !ts || !pub) return false;
  const data = new TextEncoder().encode(ts + body);
  for (const alg of [{ name: 'Ed25519' }, { name: 'NODE-ED25519', namedCurve: 'NODE-ED25519' }]) {
    try {
      const key = await crypto.subtle.importKey('raw', pub, alg, false, ['verify']);
      return await crypto.subtle.verify(alg.name === 'Ed25519' ? 'Ed25519' : alg, key, sig, data);
    } catch { /* this runtime calls it the other way */ }
  }
  return false;
}

function botHeaders(env) {
  return { Authorization: 'Bot ' + String(env.DISCORD_BOT_TOKEN || '').trim(), 'Content-Type': 'application/json', 'User-Agent': 'DiscordBot (https://github.com/' + REPO_SLUG + ', 1)' };
}

async function discordApi(env, method, path, body, reason) {
  const headers = botHeaders(env);
  if (reason) headers['X-Audit-Log-Reason'] = encodeURIComponent(reason);
  return fetch(DISCORD_API + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
}

/** Every bot message: Japanese first, the English version under it (small text in plain messages). */
const bi = (j, e) => j + '\n-# ' + e.replace(/\n/g, '\n-# ');
/** Short labels (embed field names / values): "日本語 / English". */
const bs = (j, e) => j + ' / ' + e;
const reply = (content, ephemeral) => json({ type: 4, data: { content, flags: ephemeral ? 64 : 0, allowed_mentions: { parse: [] } } });

/** Minecraft name -> {id, name}, from public lookups (Mojang itself turns Cloudflare away). */
async function lookupName(ign) {
  if (!/^[A-Za-z0-9_]{1,16}$/.test(ign)) return null;
  const tries = [
    async () => {
      const r = await fetch('https://playerdb.co/api/player/minecraft/' + ign, { headers: { 'User-Agent': 'FzClient-Bot (github.com/' + REPO_SLUG + ')' } });
      if (r.status !== 200) return r.status === 400 || r.status === 404 ? false : null;
      const j = await r.json();
      const p = j && j.data && j.data.player;
      return p && clean(p.id) ? { id: clean(p.id), name: p.username } : false;
    },
    async () => {
      const r = await fetch('https://api.minetools.eu/uuid/' + ign);
      if (r.status !== 200) return null;
      const j = await r.json();
      return j && clean(j.id) ? { id: clean(j.id), name: j.name } : false;
    },
  ];
  for (const t of tries) {
    try {
      const v = await t();
      if (v !== null) return v || null;   // false = "no such player" for sure
    } catch { /* next one */ }
  }
  return undefined;   // nobody could answer
}

/** The levels shown by /fzclient: the highest DISCORD_LEVEL_ROLES role the player's linked Discord account has in
 *  FzClient's server and every level role below it (admin -> admin, tester; tester -> tester), one per line, by
 *  their current names (renaming a role in Discord renames the level). "Member" is added by the caller. null = none. */
async function levelFromRoles(env, uuid) {
  const g = String(env.DISCORD_GUILD_ID || '').trim();
  const ids = String(env.DISCORD_LEVEL_ROLES || '').split(',').map(s => s.trim()).filter(s => /^\d{5,25}$/.test(s));
  if (!g || !ids.length || !env.DISCORD_BOT_TOKEN) return null;
  const link = await env.DB.prepare('SELECT discord_id FROM links WHERE uuid = ?1').bind(uuid).first();
  if (!link) return null;
  try {
    const m = await discordApi(env, 'GET', `/guilds/${g}/members/${link.discord_id}`);
    if (m.status !== 200) return null;   // not in the server (any more)
    const has = new Set(((await m.json()).roles || []).map(String));
    const mine = ids.filter(id => has.has(id));
    if (!mine.length) return null;
    const rr = await discordApi(env, 'GET', `/guilds/${g}/roles`);
    if (rr.status !== 200) return null;
    // levels stack: the highest level role the player has, and every level role below it in the server's list
    const levels = (await rr.json()).filter(r => ids.includes(String(r.id))).sort((a, b) => (b.position || 0) - (a.position || 0));
    const top = levels.findIndex(r => mine.includes(String(r.id)));
    if (top < 0) return null;
    return levels.slice(top).map(r => String(r.name || '').slice(0, 64)).filter(Boolean).join('\n').slice(0, 900) || null;   // an embed field holds 1024
  } catch {
    return null;
  }
}

/** Gives the FzClient role in FzClient's own server -> granted | not_member | off | failed. */
async function grantRole(env, discordId, roleId, reason) {
  const g = String(env.DISCORD_GUILD_ID || '').trim(), r = String(roleId === undefined ? env.DISCORD_ROLE_ID || '' : roleId).trim();
  if (!g || !r || !env.DISCORD_BOT_TOKEN) return 'off';
  try {
    const res = await discordApi(env, 'PUT', `/guilds/${g}/members/${discordId}/roles/${r}`, undefined, reason || 'FzClient account linked');
    if (res.status === 204) return 'granted';
    if (res.status === 404) return 'not_member';
    return 'failed';
  } catch {
    return 'failed';
  }
}

async function cmdInfo(env, it, ctx) {
  const opt = (it.data.options || []).find(o => o.name === 'ign');
  const ign = String(opt && opt.value || '').trim();
  // looking the name up can take a moment: answer "thinking..." now, the result follows
  ctx.waitUntil((async () => {
    let content;
    const embeds = [];
    try {
      const p = await lookupName(ign);
      if (p === undefined) content = bi('Minecraft の名前を今は調べられません。少ししてからもう一度試してね。', 'Could not look the name up right now. Try again in a bit.');
      else if (!p) content = bi(`\`${ign}\` という Minecraft プレイヤーは見つかりませんでした。`, `No Minecraft player called \`${ign}\`.`);
      else {
        await botTables(env);
        const u = await env.DB.prepare('SELECT seen FROM users WHERE uuid = ?1').bind(p.id).first();
        const pr = await env.DB.prepare('SELECT first, hidden, level FROM profiles WHERE uuid = ?1').bind(p.id).first();
        if (!pr || !pr.first || pr.hidden) {
          content = bi(`**${p.name}** は FzClient を使っていないか、「FzClient を使っていることを表示」をオフにしています。`, `**${p.name}** does not use FzClient, or has "show that I use FzClient" turned off.`);
        } else {
          const now = Date.now();
          const online = u && now - u.seen < ONLINE_MS;
          const t = ms => Math.floor(ms / 1000);
          const fields = [];
          fields.push({ name: bs('使い始めた日', 'Since'), value: pr && pr.first ? `<t:${t(pr.first)}:D>（<t:${t(pr.first)}:R>）` : bs('記録なし', 'not recorded'), inline: true });
          fields.push({ name: bs('状態', 'Status'), value: online ? '🟢 ' + bs('オンライン', 'Online') : '⚫ ' + bs('オフライン', 'Offline') + (u ? `\n<t:${t(u.seen)}:R>` : ''), inline: true });
          const level = await levelFromRoles(env, p.id) || (pr && pr.level ? String(pr.level).slice(0, 64) : null);
          fields.push({ name: bs('レベル', 'Level'), value: (level ? level + '\n' : '') + bs('メンバー', 'Member'), inline: true });   // everyone is a member too
          embeds.push({ title: p.name, color: 0x8e5cff, thumbnail: { url: `https://mc-heads.net/avatar/${p.id}/64` }, fields, footer: { text: 'FzClient' } });
        }
      }
    } catch {
      content = bi('エラーが起きました。少ししてからもう一度試してね。', 'Something went wrong. Try again in a bit.');
    }
    await fetch(`${DISCORD_API}/webhooks/${it.application_id}/${it.token}/messages/@original`, {
      method: 'PATCH', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ content: content || '', embeds, allowed_mentions: { parse: [] } }),
    }).catch(() => {});
  })());
  return json({ type: 5 });
}

async function cmdLink(env, it) {
  const user = (it.member && it.member.user) || it.user;
  if (!user || !/^\d{5,25}$/.test(user.id)) return reply(bi('エラーが起きました。', 'Something went wrong.'), true);
  await botTables(env);
  const now = Date.now();
  const linked = await env.DB.prepare('SELECT uuid FROM links WHERE discord_id = ?1').bind(user.id).first();
  let exJ = '', exE = '';
  if (linked && it.guild_id && it.guild_id === String(env.DISCORD_GUILD_ID || '').trim()) {
    // already linked (e.g. joined the server after linking): the role now
    const role = await grantRole(env, user.id);
    // a role mention shows the role's current name (no ping: replies send allowed_mentions parse [])
    const rn = `<@&${String(env.DISCORD_ROLE_ID || '').trim()}>`;
    if (role === 'granted') { exJ = `\nもう連携済みなので、${rn} ロールを付けました。`; exE = `\nYou are already linked, so you got the ${rn} role.`; }
    else if (role === 'failed') {
      exJ = `\n${rn} ロールを付けられませんでした（bot のロールの順番や権限をサーバーの管理者に確認してもらってね）。`;
      exE = `\nCould not give the ${rn} role (ask a server admin to check the bot role order and permissions).`;
    }
  }
  // already linked (the panel button or /fzclient-link): no new code, just the role
  if (linked) {
    return reply(bi('✅ もう連携済みです。' + exJ + '\n別の Minecraft アカウントにつなぎ直したいときは、サーバーの管理者に言ってね。',
      'You are already linked.' + exE + '\nTo link another Minecraft account, ask a server admin.'), true);
  }
  await env.DB.prepare('DELETE FROM link_codes WHERE discord_id = ?1 OR exp < ?2').bind(user.id, now).run();
  let code = '';
  for (let i = 0; i < 8 && !code; i++) {
    const n = new Uint32Array(1);
    crypto.getRandomValues(n);
    const c = String(100000 + (n[0] % 900000));
    // INSERT OR IGNORE: a code someone else holds right now is never taken over, another one is drawn
    const r = await env.DB.prepare('INSERT OR IGNORE INTO link_codes (code, discord_id, exp) VALUES (?1, ?2, ?3)').bind(c, user.id, now + LINK_CODE_MS).run();
    if (r && r.meta && r.meta.changes === 1) code = c;
  }
  if (!code) return reply(bi('エラーが起きました。少ししてからもう一度試してね。', 'Something went wrong. Try again in a bit.'), true);
  return reply(bi(`FzClient を起動して、チャットに \`/fzlink ${code}\` と入力してね（10分有効・他の人に見せないで）。` + exJ,
    `Start FzClient and type \`/fzlink ${code}\` in the chat (valid for 10 minutes, keep it to yourself).` + exE), true);
}

async function cmdSetup(env, it) {
  if (!it.guild_id) return reply(bi('サーバーの中で使ってね。', 'Use this in a server.'), true);
  const perms = BigInt((it.member && it.member.permissions) || '0');
  if ((perms & 0x20n) === 0n && (perms & 0x8n) === 0n) return reply(bi('「サーバー管理」の権限がある人だけ使えます。', 'Only members who can manage the server can use this.'), true);
  await botTables(env);
  const opt = (it.data.options || []).find(o => o.name === 'channel');
  if (!opt) {
    await env.DB.prepare('DELETE FROM announce WHERE guild_id = ?1').bind(it.guild_id).run();
    return reply(bi('このサーバーへの新バージョンのお知らせをやめました。', 'This server will no longer get new version posts.'), true);
  }
  const ch = String(opt.value);
  if (!/^\d{5,25}$/.test(ch)) return reply(bi('チャンネルが正しくありません。', 'That channel does not work.'), true);
  // a first post right away: it also shows whether the bot may write there
  const res = await discordApi(env, 'POST', `/channels/${ch}/messages`, {
    content: bi('📢 このチャンネルに FzClient の新バージョンのお知らせを流します。', '📢 New FzClient versions will be posted in this channel.'),
    allowed_mentions: { parse: [] },
  }).catch(() => null);
  if (!res || res.status !== 200) {
    return reply(bi(`<#${ch}> に書き込めませんでした。bot にそのチャンネルの「チャンネルを見る」「メッセージを送信」「埋め込みリンク」の権限があるか確認してね。`, `Could not post in <#${ch}>. Check that the bot may view the channel, send messages and embed links there.`), true);
  }
  await env.DB.prepare('INSERT INTO announce (guild_id, channel_id, at) VALUES (?1, ?2, ?3) ON CONFLICT(guild_id) DO UPDATE SET channel_id = ?2, at = ?3')
    .bind(it.guild_id, ch, Date.now()).run();
  return reply(bi(`新バージョンのお知らせを <#${ch}> に流します。`, `New versions will be posted in <#${ch}>.`), true);
}

/** The panel's "Verify" button: DISCORD_VERIFY_ROLE_ID for whoever presses it, in FzClient's server only. */
async function guestVerify(env, it) {
  const user = (it.member && it.member.user) || it.user;
  const role = String(env.DISCORD_VERIFY_ROLE_ID || '').trim();
  if (!user || !/^\d{5,25}$/.test(user.id) || !role || it.guild_id !== String(env.DISCORD_GUILD_ID || '').trim()) {
    return reply(bi('このサーバーではこのボタンは使えません。', 'This button does not work in this server.'), true);
  }
  if (((it.member && it.member.roles) || []).map(String).includes(role)) return reply(bi('✅ もう認証済みです。', 'You are already verified.'), true);
  const r = await grantRole(env, user.id, role, 'FzClient verify button');
  if (r === 'granted') return reply(bi(`✅ 認証しました！ <@&${role}> を付けました。`, `Verified! You got <@&${role}>.`), true);
  return reply(bi('ロールを付けられませんでした。サーバーの管理者に bot のロールの順番や権限を確認してもらってね。',
    'Could not give the role. Ask a server admin to check the bot role order and permissions.'), true);
}

/** /fzclient-download: posts the download panel (always the latest release, so it never goes stale). */
async function cmdDownloadPanel(env, it) {
  if (!it.guild_id) return reply(bi('サーバーの中で使ってね。', 'Use this in a server.'), true);
  const perms = BigInt((it.member && it.member.permissions) || '0');
  if ((perms & 0x20n) === 0n && (perms & 0x8n) === 0n) return reply(bi('「サーバー管理」の権限がある人だけ使えます。', 'Only members who can manage the server can use this.'), true);
  const opt = (it.data.options || []).find(o => o.name === 'channel');
  const ch = opt ? String(opt.value) : '';
  if (!/^\d{5,25}$/.test(ch)) return reply(bi('チャンネルが正しくありません。', 'That channel does not work.'), true);
  const dl = `https://github.com/${REPO_SLUG}/releases/latest/download/`;
  const ja = 'Minecraft 1.8.9 Forge 用の PvP クライアントです。FzClient ランチャーから遊ぶと、Forge や Mod の導入も更新も全部自動です。\n\n'
    + '**🪟 Windows**\n'
    + '　1. 下の「Windows」ボタンでインストーラーをダウンロード（約 85 MB）\n'
    + '　2. exe を開いてインストール（デスクトップにショートカットができます）\n'
    + '　3. Microsoft アカウントでログインして「プレイ」\n\n'
    + '**🍎 Mac（Apple Silicon）**\n'
    + '　dmg を開いて FzClient Launcher を「アプリケーション」へドラッグ。Apple の公証がないので、初回は「システム設定 → プライバシーとセキュリティ」で「このまま開く」を押してね。\n\n'
    + '必要なもの：Windows 10 / 11（64bit）または M1 以降の Mac（macOS 11+）、Minecraft: Java Edition のアカウント';
  const en = 'A PvP client for Minecraft 1.8.9 Forge. Play through the FzClient Launcher and Forge, mods and updates are all handled for you.\n\n'
    + '**🪟 Windows**\n'
    + '　1. Download the installer with the "Windows" button below (about 85 MB)\n'
    + '　2. Open the exe and install it (a desktop shortcut appears)\n'
    + '　3. Sign in with your Microsoft account and press Play\n\n'
    + '**🍎 Mac (Apple Silicon)**\n'
    + '　Open the dmg and drag FzClient Launcher into Applications. It is not notarized by Apple, so the first time open System Settings → Privacy & Security and press Open Anyway.\n\n'
    + 'Needs Windows 10 / 11 (64-bit) or a Mac with M1 or later (macOS 11+), and a Minecraft: Java Edition account';
  const embed = { title: 'FzClient ダウンロード / Download', url: 'https://yotuki17.github.io/FzClient/', description: ja + '\n\n───────────────\n\n' + en, color: 0x22d3ee };
  const res = await discordApi(env, 'POST', `/channels/${ch}/messages`, {
    embeds: [embed],
    components: [{ type: 1, components: [
      { type: 2, style: 5, label: 'Windows', emoji: { name: '🪟' }, url: dl + 'FzClient-Launcher-Setup.exe' },
      { type: 2, style: 5, label: 'Mac (Apple Silicon)', emoji: { name: '🍎' }, url: dl + 'FzClient-Launcher-mac-arm64.dmg' },
      { type: 2, style: 5, label: bs('公式サイト', 'Website'), emoji: { name: '🌐' }, url: 'https://yotuki17.github.io/FzClient/' },
    ] }],
    allowed_mentions: { parse: [] },
  }).catch(() => null);
  if (!res || res.status !== 200) {
    return reply(bi(`<#${ch}> に書き込めませんでした。bot にそのチャンネルの「チャンネルを見る」「メッセージを送信」「埋め込みリンク」の権限があるか確認してね。`, `Could not post in <#${ch}>. Check that the bot may view the channel, send messages and embed links there.`), true);
  }
  return reply(bi(`<#${ch}> にダウンロード案内を置きました。`, `The download panel is now in <#${ch}>.`), true);
}

/** /fzclient-verify: posts the verify panel (an embed with the Verify and Link buttons) in a channel. */
async function cmdVerifyPanel(env, it) {
  if (!it.guild_id) return reply(bi('サーバーの中で使ってね。', 'Use this in a server.'), true);
  const perms = BigInt((it.member && it.member.permissions) || '0');
  if ((perms & 0x20n) === 0n && (perms & 0x8n) === 0n) return reply(bi('「サーバー管理」の権限がある人だけ使えます。', 'Only members who can manage the server can use this.'), true);
  const opt = (it.data.options || []).find(o => o.name === 'channel');
  const ch = opt ? String(opt.value) : '';
  if (!/^\d{5,25}$/.test(ch)) return reply(bi('チャンネルが正しくありません。', 'That channel does not work.'), true);
  const isHome = it.guild_id === String(env.DISCORD_GUILD_ID || '').trim();
  const linkRole = isHome ? String(env.DISCORD_ROLE_ID || '').trim() : '';
  const guestRole = isHome ? String(env.DISCORD_VERIFY_ROLE_ID || '').trim() : '';
  const linkGets = linkRole ? ` <@&${linkRole}>` : '';   // role mentions in an embed show the name and ping nobody
  const ja = (guestRole ? `**✅ 認証する** … だれでも押すだけで <@&${guestRole}> がもらえて、サーバーのチャンネルが見られるようになります。\n\n` : '')
    + `**🔗 FzClient と連携** … Discord と Minecraft アカウントを連携${linkGets ? 'すると' + linkGets + ' がもらえます' : 'します'}。\n`
    + '　1. ボタンを押す（あなたにだけ 6 桁のコードが表示されます。連携済みの人はロールだけ付きます）\n'
    + '　2. FzClient を起動して、チャットに `/fzlink 123456` のようにコードを入力\n'
    + '　コードは 10 分有効。Microsoft アカウントでログインしている FzClient 1.5.0 以降が必要です。';
  const en = (guestRole ? `**✅ Verify** … anyone gets <@&${guestRole}> with one press and can see the server channels.\n\n` : '')
    + `**🔗 Link FzClient** … link your Discord and Minecraft accounts${linkGets ? ' to get' + linkGets : ''}.\n`
    + '　1. Press the button (a 6-digit code is shown only to you; already linked? you just get the role)\n'
    + '　2. Start FzClient and type the code in the chat, like `/fzlink 123456`\n'
    + '　The code is valid for 10 minutes. Needs FzClient 1.5.0 or newer, signed in with a Microsoft account.';
  const embed = { title: 'FzClient 認証 / Verification', description: ja + '\n\n───────────────\n\n' + en, color: 0x8b5cf6 };
  const buttons = [];
  if (guestRole) buttons.push({ type: 2, style: 3, custom_id: GUEST_BUTTON, label: bs('認証する', 'Verify'), emoji: { name: '✅' } });
  buttons.push({ type: 2, style: 1, custom_id: VERIFY_BUTTON, label: bs('FzClient と連携', 'Link FzClient'), emoji: { name: '🔗' } });
  const res = await discordApi(env, 'POST', `/channels/${ch}/messages`, {
    embeds: [embed],
    components: [{ type: 1, components: buttons }],
    allowed_mentions: { parse: [] },
  }).catch(() => null);
  if (!res || res.status !== 200) {
    return reply(bi(`<#${ch}> に書き込めませんでした。bot にそのチャンネルの「チャンネルを見る」「メッセージを送信」「埋め込みリンク」の権限があるか確認してね。`, `Could not post in <#${ch}>. Check that the bot may view the channel, send messages and embed links there.`), true);
  }
  return reply(bi(`<#${ch}> に認証ボタンを置きました。`, `The verify button is now in <#${ch}>.`), true);
}

async function discordInteractions(req, env, ctx) {
  if (req.method !== 'POST') return json({ error: 'method' }, 405);
  const raw = await req.text();
  if (!(await discordSigned(env, req, raw))) return new Response('bad signature', { status: 401 });
  let it;
  try {
    it = JSON.parse(raw);
  } catch {
    return json({ error: 'bad json' }, 400);
  }
  if (it.type === 1) return json({ type: 1 });   // Discord's PING when the URL is saved
  if (it.type === 3 && it.data && it.data.custom_id === GUEST_BUTTON) {   // the panel's plain "Verify" button
    try {
      return await guestVerify(env, it);
    } catch {
      return reply(bi('エラーが起きました。少ししてからもう一度試してね。', 'Something went wrong. Try again in a bit.'), true);
    }
  }
  if (it.type === 3 && it.data && it.data.custom_id === VERIFY_BUTTON) {   // the verify panel's link button
    try {
      return await cmdLink(env, it);
    } catch {
      return reply(bi('エラーが起きました。少ししてからもう一度試してね。', 'Something went wrong. Try again in a bit.'), true);
    }
  }
  if (it.type !== 2 || !it.data) return json({ error: 'unknown' }, 400);
  try {
    if (it.data.name === 'fzclient-verify') return await cmdVerifyPanel(env, it);
    if (it.data.name === 'fzclient-download') return await cmdDownloadPanel(env, it);
    if (it.data.name === 'fzclient') return await cmdInfo(env, it, ctx);
    if (it.data.name === 'fzclient-link') return await cmdLink(env, it);
    if (it.data.name === 'fzclient-setup') return await cmdSetup(env, it);
  } catch {
    return reply(bi('エラーが起きました。少ししてからもう一度試してね。', 'Something went wrong. Try again in a bit.'), true);
  }
  return reply('?', true);
}

/** POST /link from the game: the Minecraft side of /fzclient-link. */
async function linkFromGame(env, body) {
  const code = String(body.code || '').trim();
  if (!/^\d{6}$/.test(code)) return json({ error: 'bad code' }, 400);
  await botTables(env);
  const now = Date.now();
  // the account first: guessing codes then costs a real Mojang login each time
  const v = await verify(env, body.name, body.serverId);
  if (!v.id) return json({ error: 'not verified', status: v.status }, 403);
  // every try counts, in one statement before the code is looked at (requests sent all at once count too)
  const t = await env.DB.prepare('INSERT INTO link_tries (uuid, n, since) VALUES (?1, 1, ?2) ON CONFLICT(uuid) DO UPDATE SET '
    + 'n = CASE WHEN ?2 - link_tries.since > ?3 THEN 1 ELSE link_tries.n + 1 END, '
    + 'since = CASE WHEN ?2 - link_tries.since > ?3 THEN ?2 ELSE link_tries.since END RETURNING n').bind(v.id, now, LINK_CODE_MS).first();
  if (!t || t.n > 10) return json({ error: 'unknown code' }, 404);
  const row = await env.DB.prepare('SELECT discord_id FROM link_codes WHERE code = ?1 AND exp > ?2').bind(code, now).first();
  if (!row) return json({ error: 'unknown code' }, 404);
  await env.DB.batch([
    env.DB.prepare('DELETE FROM link_tries WHERE uuid = ?1').bind(v.id),
    env.DB.prepare('DELETE FROM link_codes WHERE code = ?1').bind(code),
    env.DB.prepare('DELETE FROM links WHERE uuid = ?1 AND discord_id <> ?2').bind(v.id, row.discord_id),
    env.DB.prepare('INSERT INTO links (discord_id, uuid, at) VALUES (?1, ?2, ?3) ON CONFLICT(discord_id) DO UPDATE SET uuid = ?2, at = ?3')
      .bind(row.discord_id, v.id, now),
  ]);
  return json({ ok: true, role: await grantRole(env, row.discord_id) });
}

/** POST /profile from the game at each start: "using FzClient since" and whether others may see it (proven). */
async function profileFromGame(env, body) {
  const v = await verify(env, body.name, body.serverId);
  if (!v.id) return json({ error: 'not verified', status: v.status }, 403);
  await botTables(env);
  const hidden = body.show === false ? 1 : 0;
  await env.DB.prepare('INSERT INTO profiles (uuid, first, hidden) VALUES (?1, ?2, ?3) ON CONFLICT(uuid) DO UPDATE SET first = COALESCE(profiles.first, ?2), hidden = ?3')
    .bind(v.id, Date.now(), hidden).run();
  return json({ ok: true });
}

async function stateGet(env, k) {
  const r = await env.DB.prepare('SELECT v FROM bot_state WHERE k = ?1').bind(k).first();
  return r ? r.v : null;
}

async function stateSet(env, k, v) {
  await env.DB.prepare('INSERT INTO bot_state (k, v) VALUES (?1, ?2) ON CONFLICT(k) DO UPDATE SET v = ?2').bind(k, v).run();
}

/** Registers the slash commands when the list above changed since the last time. The outcome (Discord's status
 *  and error text, never a secret) is kept in bot_state 'commands_status' and shown by GET /discord/status. */
async function registerCommands(env) {
  const app = String(env.DISCORD_CLIENT_ID || '').trim();
  if (!app || !env.DISCORD_BOT_TOKEN) { await stateSet(env, 'commands_status', 'missing client id or bot token'); return; }
  const want = await sha1(new TextEncoder().encode(JSON.stringify(COMMANDS)));
  if ((await stateGet(env, 'commands')) === want) return;
  const res = await discordApi(env, 'PUT', `/applications/${app}/commands`, COMMANDS);
  if (res.status === 200) {
    await stateSet(env, 'commands', want);
    await stateSet(env, 'commands_status', 'ok ' + new Date().toISOString());
  } else {
    const text = (await res.text().catch(() => '')).slice(0, 300);
    await stateSet(env, 'commands_status', res.status + ' ' + text);
  }
}

/** Requests also register the commands (at most once a minute per isolate), so it does not wait for the cron. */
let lastRegisterTry = 0;
function registerSoon(env, ctx) {
  const now = Date.now();
  if (now - lastRegisterTry < 60 * 1000) return;
  lastRegisterTry = now;
  ctx.waitUntil(botTables(env).then(() => registerCommands(env)).catch(() => {}));
}

/** GET /discord/status: whether the slash commands are registered (no secrets in it). */
async function botStatus(env, ctx) {
  await botTables(env);
  registerSoon(env, ctx);
  return json({ commands: await stateGet(env, 'commands_status'), announced: await stateGet(env, 'announced'), cron: await stateGet(env, 'cron_last'), github: await stateGet(env, 'announce_status') });
}

const unescapeHtml = s => s.replace(/<[^>]+>/g, '').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, '&').trim();

/** The news lines of that version from the launcher's news card (FzClient-project/launcher/renderer/index.html),
 *  each with its English version from the launcher's i18n.js ({ja, en}; en is '' when there is none). */
async function releaseNews(tag) {
  try {
    const base = `https://raw.githubusercontent.com/${REPO_SLUG}/${tag}/FzClient-project/launcher/renderer/`;
    const r = await fetch(base + 'index.html');
    if (r.status !== 200) return [];
    const html = await r.text();
    const ver = tag.replace(/^v/, '').replace(/[.]/g, '\\.');
    const m = new RegExp('<div class="news-h">FzClient ' + ver + '</div>\\s*<ul>([\\s\\S]*?)</ul>').exec(html);
    if (!m) return [];
    const lines = [...m[1].matchAll(/<li>([\s\S]*?)<\/li>/g)].map(x => unescapeHtml(x[1])).filter(Boolean).slice(0, 10);
    // i18n.js lines look like:  'NEW：…': 'English…',
    const en = new Map();
    try {
      const i = await fetch(base + 'i18n.js');
      if (i.status === 200) {
        for (const x of (await i.text()).matchAll(/^\s*'((?:[^'\\]|\\.)*)'\s*:\s*'((?:[^'\\]|\\.)*)',?\s*$/gm)) en.set(x[1].replace(/\\'/g, "'"), x[2].replace(/\\'/g, "'"));
      }
    } catch {}
    return lines.map(j => ({ ja: j, en: en.get(j) || '' }));
  } catch {
    return [];
  }
}

/** Posts a new GitHub release to every channel set with /fzclient-setup (once per release). */
/** The newest published release. GitHub's API often turns Cloudflare away (shared rate limit), so the
 *  github.com/.../releases/latest redirect (which also skips drafts and pre-releases) is the fallback. */
async function latestRelease(env) {
  const r = await fetch(`https://api.github.com/repos/${REPO_SLUG}/releases/latest`, { headers: { 'User-Agent': 'FzClient-Bot', Accept: 'application/vnd.github+json' } });
  if (r.status === 200) return r.json();
  const p = await fetch(`https://github.com/${REPO_SLUG}/releases/latest`, { method: 'HEAD', redirect: 'manual', headers: { 'User-Agent': 'FzClient-Bot' } });
  const m = /\/releases\/tag\/([^/?#]+)$/.exec(p.headers.get('Location') || '');
  if (m) return { tag_name: decodeURIComponent(m[1]) };
  await stateSet(env, 'announce_status', 'github ' + r.status + ' / ' + p.status);
  return null;
}

async function announceRelease(env) {
  if (!env.DISCORD_BOT_TOKEN) return;
  const rel = await latestRelease(env);
  if (!rel) return;
  const tag = String(rel.tag_name || '');
  if (!/^v\d+(\.\d+){1,3}$/.test(tag) || rel.draft || rel.prerelease) return;
  const last = await stateGet(env, 'announced');
  // the keys that belong together are written in one batch: never "announced" without its progress
  const setAll = pairs => env.DB.batch(pairs.map(([k, v]) => env.DB.prepare('INSERT INTO bot_state (k, v) VALUES (?1, ?2) ON CONFLICT(k) DO UPDATE SET v = ?2').bind(k, v)));
  if (last === null) {   // the very first run only remembers where things are
    await setAll([['announced', tag], ['announce_done', 'all']]);
    return;
  }
  if (last === tag && (await stateGet(env, 'announce_done')) === 'all') return;
  if (last !== tag) await setAll([['announced', tag], ['announce_done', '[]'], ['announce_runs', '0']]);
  // a server Discord keeps failing for (5xx) is given up on after a dozen runs
  const runs = Number(await stateGet(env, 'announce_runs')) || 0;
  await stateSet(env, 'announce_runs', String(runs + 1));
  if (runs >= 12) { await stateSet(env, 'announce_done', 'all'); return; }
  // which servers already got it: a run may make only so many requests (Workers: 50), the next run goes on
  let done;
  try { done = new Set(JSON.parse((await stateGet(env, 'announce_done')) || '[]')); } catch { done = new Set(); }
  const news = await releaseNews(tag);
  const embed = {
    title: `FzClient ${tag.slice(1)}`,
    url: rel.html_url || `https://github.com/${REPO_SLUG}/releases/tag/${tag}`,
    color: 0x8e5cff,
    // Japanese list first, the English list under it
    description: ((news.length ? news.map(l => '• ' + l.ja).join('\n') : '新しいバージョンが出ました。') + '\nランチャーを開くと自動で更新されます。').slice(0, 1700)
      + '\n\n' + ((news.some(l => l.en) ? news.filter(l => l.en).map(l => '• ' + l.en).join('\n') : 'A new version is out.') + '\nThe launcher updates itself when opened.').slice(0, 1700)
      + '\n\nhttps://yotuki17.github.io/FzClient/',
    timestamp: new Date(rel.published_at || Date.now()).toISOString(),
  };
  const rows = ((await env.DB.prepare('SELECT guild_id, channel_id FROM announce').all()).results || []).filter(r => !done.has(r.guild_id));
  let sent = 0;
  for (const row of rows) {
    if (sent >= 35) break;   // the rest in the next run
    sent++;
    try {
      const res = await discordApi(env, 'POST', `/channels/${row.channel_id}/messages`, { embeds: [embed], allowed_mentions: { parse: [] } });
      if (res.status === 429) break;   // slowed down by Discord: the rest in the next run
      if (res.status >= 500) continue;   // Discord had a problem: tried again in the next run
      if (res.status === 404) await env.DB.prepare('DELETE FROM announce WHERE guild_id = ?1').bind(row.guild_id).run();   // channel gone
      done.add(row.guild_id);   // posted, or this server can not get it (no permission): not tried again
    } catch { /* tried again in the next run */ }
  }
  const left = rows.filter(r => !done.has(r.guild_id)).length;
  await stateSet(env, 'announce_done', left === 0 ? 'all' : JSON.stringify([...done]));
}

export default {
  async scheduled(event, env, ctx) {
    await botTables(env);
    await stateSet(env, 'cron_last', new Date().toISOString());
    ctx.waitUntil(registerCommands(env).catch(() => {}));
    ctx.waitUntil(announceRelease(env).catch(() => {}));
  },

  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    if (url.pathname === '/discord/interactions') { registerSoon(env, ctx); return discordInteractions(req, env, ctx); }
    if (url.pathname === '/discord/status') return botStatus(env, ctx);
    if (url.pathname.startsWith('/cf/')) return curseforge(req, env, ctx, url);
    if (url.pathname.startsWith('/cos/')) return cosmetics(req, env, url);
    if (url.pathname.startsWith('/hl/')) return heightLimits(req, env, url);
    if (url.pathname.startsWith('/dvc/')) return discordVc(req, env, url);
    if (url.pathname.startsWith('/dn/')) return denicks(req, env, ctx, url);
    if (req.method !== 'POST') return new Response('FzClient users', { status: 200 });
    let body;
    try {
      body = await req.json();
    } catch {
      return json({ error: 'bad json' }, 400);
    }
    const now = Date.now();

    if (url.pathname === '/preset/put') return presetPut(env, body);
    if (url.pathname === '/preset/get') return presetGet(env, body);

    if (url.pathname === '/hello') {
      const id = clean(body.uuid);
      if (!id) return json({ error: 'bad uuid' }, 400);
      await env.DB.prepare('INSERT INTO users (uuid, seen) VALUES (?1, ?2) ON CONFLICT(uuid) DO UPDATE SET seen = ?2')
        .bind(id, now).run();
      return json({ ok: true });
    }

    if (url.pathname === '/bye') {
      const id = clean(body.uuid);
      if (id) await env.DB.prepare('DELETE FROM users WHERE uuid = ?1').bind(id).run();
      return json({ ok: true });
    }

    if (url.pathname === '/link') return linkFromGame(env, body);
    if (url.pathname === '/profile') return profileFromGame(env, body);

    if (url.pathname === '/check') {
      const ids = [...new Set((Array.isArray(body.uuids) ? body.uuids : []).map(clean).filter(Boolean))].slice(0, 300);
      const users = [];
      for (let i = 0; i < ids.length; i += 90) {   // D1 allows up to 100 bound values per query
        const part = ids.slice(i, i + 90);
        const q = 'SELECT uuid FROM users WHERE seen > ? AND uuid IN (' + part.map(() => '?').join(',') + ')';
        const r = await env.DB.prepare(q).bind(now - ONLINE_MS, ...part).all();
        for (const row of r.results) users.push(row.uuid);
      }
      return json({ users });
    }

    return json({ error: 'not found' }, 404);
  },
};
