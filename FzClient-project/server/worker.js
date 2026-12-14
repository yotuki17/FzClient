// FzClient users - who is playing with FzClient right now.
// Cloudflare Worker + D1 (binding name: DB). Stores only Minecraft UUIDs and the last time they were seen.
//
//   POST /hello  {"uuid":"<32 hex>"}            -> marks that player as using FzClient now
//   POST /check  {"uuids":["<32 hex>", ...]}    -> {"users":[...]} the ones seen in the last 15 minutes
//   POST /bye    {"uuid":"<32 hex>"}            -> forgets that player (setting turned off)
//        Neither is proven (only a uuid), so the Discord bot's online status does not trust them alone: see
//        "presence" in the bot part below.
//   POST /discord/interactions, POST /link, cron  -> the FzClient Discord bot (see "FzClient Discord bot" below)
//   POST /cos/set  {name, serverId, data, cape?} -> stores what that player wears (FzClient cosmetics).
//        Proven like joining a server: the game did a Mojang session "join" with serverId, checked here with
//        hasJoined, so only the account's owner can change it. cape = optional PNG (base64) for a custom cape.
//        -> {ok: true, linked: true, capeHash}. Cosmetics are only for players whose Minecraft account is linked
//        to Discord (the bot's links table: /fzclient-link + /fzlink, or the Discord button at the top of the launcher):
//        an unlinked player gets 403 {error: 'not linked', linked: false, ok: false} (checked after the identity
//        check, so it tells nothing about other players). The ok: false is for the released mod 1.5.0, which
//        only looks at whether "ok" is there: it then counts the request as done instead of retrying every minute.
//   POST /cos/linked {name, serverId}           -> {linked: true | false} (proven like /cos/set): may this player
//        use cosmetics? The game asks when the Cosmetics page opens (at most once a minute). /profile answers it too.
//   POST /unlink {name, serverId}               -> {ok: true, unlinked: true | false} (proven like /cos/set): the
//        launcher's "unlink" button. Takes this Minecraft account's link back (and the FzClient role), like /fzclient-unlink.
//   POST /cos/get  {"uuids":[...]}              -> {"cosmetics":{uuid: data}} only players linked to Discord right
//        now: stored cosmetics stay, so unlinking (/fzclient-unlink, admin unlink, the link moving to another
//        account) hides them at once and linking again brings them back.
//   GET  /cos/cape/<sha1>                       -> a custom cape PNG (404 while its owner is not linked to Discord)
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
//   POST /dvc/avatars {guild, ids[<=12]}       -> {avatars: {id: server avatar hash | null}} for servers the bot is
//        in (the bot asks Discord; cached 10 min). Servers without the bot answer {} (the HUD keeps normal pictures).
//   POST /vc/...                                -> FzClient voice chat rooms (signaling only: the voice goes peer to
//        peer between the launchers). Errors are {error: bad | auth | proof | full | gone | notowner | limit}.
//        /vc/hello {name, serverId} -> {sid, uuid, name} (proven like /unlink; the sid works 12 h after its last use).
//        Every other route takes that sid:
//        /vc/create {title, public} -> {room}       /vc/rooms -> {rooms: [{id, title, owner, count}]} (public ones)
//        /vc/join {code} -> {room}                  /vc/request {room} -> {ok} (asks the owner of a public room)
//        /vc/cancel -> {ok}                         /vc/answer {uuid, ok} -> {ok} (owner: approve / deny a request)
//        /vc/kick {uuid} -> {ok} (owner)            /vc/leave -> {ok} (the owner leaving closes the room)
//        /vc/signal {to, kind: offer|answer|ice|bye, body} -> {ok} (WebRTC signaling between members of one room)
//        /vc/poll -> {me, room, requests, request, signals} (keeps me in the room; 30 s without a poll = out)
//   POST /bl/...                                -> FzClient billiards (lobbies only, 1 vs 1 between FzClient users).
//        Errors are {error: bad | size | auth | proof | limit | none | full | self | offline | closed | room | gone |
//        alone | host | seq | slow | state}. /bl/hello {name, serverId, invites} -> {sid, uuid, name} (proven; its own
//        session, so the launcher's VC session is untouched). Every other route takes that sid:
//        /bl/inbox -> {invites, room}   /bl/settings {invites} -> {ok}   /bl/create -> {code, room}
//        /bl/join {code} -> {room}      /bl/invite {name} -> {ok, name}  /bl/decline {from} -> {ok}
//        /bl/start {state, rematch?} -> {ok, room}   /bl/move {seq, body} -> {ok, seq} | 409 {error:'seq', seq, turn}
//        /bl/aim {dx, dz, p | clear} -> {ok}   /bl/poll {since} -> {room, moves, invites}   /bl/away {away} -> {ok}
//        /bl/resign -> {ok}   /bl/leave -> {ok}. 90 s without a poll (15 min while away) = the other one wins.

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

/** Cosmetics are only for players whose Minecraft account is linked to Discord (the bot's links table). */
async function isLinked(env, uuid) {
  return !!(await env.DB.prepare('SELECT 1 AS x FROM links WHERE uuid = ?1').bind(uuid).first());
}

async function cosmetics(req, env, url) {
  await tables(env);
  await botTables(env);   // the links table
  const now = Date.now();

  if (req.method === 'GET' && url.pathname.startsWith('/cos/cape/')) {
    const hash = url.pathname.slice('/cos/cape/'.length);
    if (!/^[0-9a-f]{40}$/.test(hash)) return json({ error: 'bad hash' }, 400);
    // only while its owner is linked to Discord (an unlinked player's cape is hidden like the rest)
    const row = await env.DB.prepare('SELECT p.png AS png FROM capes p JOIN links l ON l.uuid = p.owner WHERE p.hash = ?1').bind(hash).first();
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
      // only players linked to Discord right now (links.uuid is unique: one row each at most)
      const r = await env.DB.prepare('SELECT c.uuid AS uuid, c.data AS data FROM cosmetics c JOIN links l ON l.uuid = c.uuid WHERE c.uuid IN ('
        + part.map(() => '?').join(',') + ')').bind(...part).all();
      for (const row of r.results) { try { out[row.uuid] = JSON.parse(row.data); } catch { /* skip */ } }
    }
    return json({ cosmetics: out });
  }

  if (url.pathname === '/cos/set') {
    const v = await verify(env, body.name, body.serverId);
    const id = v.id;
    if (!id) return json({ error: 'not verified', mojang: v.status }, 403);
    // ok: false keeps the released mod 1.5.0 from retrying every minute (it only checks that "ok" is there)
    if (!(await isLinked(env, id))) return json({ error: 'not linked', linked: false, ok: false }, 403);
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
    return json({ ok: true, linked: true, capeHash: data.capeHash || '', mojang: v.status });
  }

  if (url.pathname === '/cos/linked') {
    const v = await verify(env, body.name, body.serverId);
    if (!v.id) return json({ error: 'not verified', mojang: v.status }, 403);
    return json({ linked: await isLinked(env, v.id) });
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

/** A code someone still shares or loads stays: `created` is moved to now on use (at most once a day, so a popular
 *  code costs one write a day). */
function presetTouch(env, id) {
  const now = Date.now();
  return env.DB.prepare('UPDATE presets SET created = ?2 WHERE id = ?1 AND created < ?3')
    .bind(id, now, now - 24 * 3600 * 1000).run();
}

/** POST /preset/put {code} -> {id}. The same code always gets the same id. */
async function presetPut(env, req, body) {
  // its own slot: sharing a preset right after a denick report (or the other way round) is not "too fast"
  if (dnBrake(req, 3000, 'preset|')) return json({ error: 'slow down' }, 429);
  const code = String(body.code || '').trim();
  if (!LONG.test(code)) return json({ error: 'bad code' }, 400);
  await presetTable(env);
  const hash = await sha1(new TextEncoder().encode(code));
  const old = await env.DB.prepare('SELECT id FROM presets WHERE hash = ?1').bind(hash).first();
  if (old) { await presetTouch(env, old.id); return json({ id: old.id }); }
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
  if (!row) return json({ error: 'not found' }, 404);
  await presetTouch(env, id);
  return json({ code: row.code });
}

// ------------------------------------------------------------------ build height limits

// Seed: Bed Wars build limits from the public Polyfrost map list (data-v2.polyfrost.org/hlm), their "maxBuild"
// minus 1 = the highest Y you may place at, as FzClient counts it (checked against 20 maps players found).
// Used only for maps no FzClient player has reported.
const HL_SEED = {
  "BEDWARS:Acropolis": 100,
  "BEDWARS:Aetius": 94,
  "BEDWARS:Airshow": 100,
  "BEDWARS:Alaric": 97,
  "BEDWARS:Amazon": 93,
  "BEDWARS:Ambush": 101,
  "BEDWARS:Antenna": 88,
  "BEDWARS:Apollo": 98,
  "BEDWARS:Aqil": 90,
  "BEDWARS:Aquarium": 110,
  "BEDWARS:Arcade": 90,
  "BEDWARS:Archway": 86,
  "BEDWARS:Arid": 83,
  "BEDWARS:Artemis": 96,
  "BEDWARS:Ashfire": 120,
  "BEDWARS:Ashore": 94,
  "BEDWARS:Atlas Prime": 95,
  "BEDWARS:Babylon": 107,
  "BEDWARS:Beeeee": 101,
  "BEDWARS:Bio-Hazard": 95,
  "BEDWARS:Blitzen": 110,
  "BEDWARS:Blizzard Bay": 92,
  "BEDWARS:Bloom": 99,
  "BEDWARS:Blossom": 96,
  "BEDWARS:Boardwalk": 92,
  "BEDWARS:Boletum": 85,
  "BEDWARS:Build Site": 96,
  "BEDWARS:Bunnywars": 99,
  "BEDWARS:Burrow": 100,
  "BEDWARS:Carapace": 94,
  "BEDWARS:Cascade": 87,
  "BEDWARS:Casita": 93,
  "BEDWARS:Catalyst": 101,
  "BEDWARS:Cauldron": -1,
  "BEDWARS:Chained": 90,
  "BEDWARS:Chalk Cliffs": 107,
  "BEDWARS:Cliffside": 100,
  "BEDWARS:Coastal": 89,
  "BEDWARS:Comet": 115,
  "BEDWARS:Crimson": 105,
  "BEDWARS:Crogorm": 123,
  "BEDWARS:Crypt": 95,
  "BEDWARS:Daolong": 90,
  "BEDWARS:Darkened": 81,
  "BEDWARS:Deadwood": 83,
  "BEDWARS:Deposit": 81,
  "BEDWARS:Dockyard": 97,
  "BEDWARS:Dragon Light": 95,
  "BEDWARS:Dragonstar": 100,
  "BEDWARS:Dreamgrove": 115,
  "BEDWARS:Duye": 94,
  "BEDWARS:Easter Basket": 93,
  "BEDWARS:Easter Garden": 98,
  "BEDWARS:Eastwood": 100,
  "BEDWARS:Echo Ruins": 98,
  "BEDWARS:Egg Factory": 92,
  "BEDWARS:Egg Hunt": 100,
  "BEDWARS:Egg Run": 98,
  "BEDWARS:Enchanted": 100,
  "BEDWARS:Extinction": 95,
  "BEDWARS:Fang Outpost": 99,
  "BEDWARS:Fireplace": 95,
  "BEDWARS:Fort Doon": 139,
  "BEDWARS:Foxtrots": 94,
  "BEDWARS:Frogiton": 90,
  "BEDWARS:Frosted": 90,
  "BEDWARS:Fruitbrawl": 100,
  "BEDWARS:Gateway": 128,
  "BEDWARS:Gelato": 80,
  "BEDWARS:Ghoulish": 86,
  "BEDWARS:Gingerbread": -1,
  "BEDWARS:Glacier": 105,
  "BEDWARS:Graveship": 123,
  "BEDWARS:Grotto": 100,
  "BEDWARS:Hanging Gardens": 107,
  "BEDWARS:Harvest": 83,
  "BEDWARS:Harvesting": 95,
  "BEDWARS:Hell Temple": 114,
  "BEDWARS:Highland Peaks": 88,
  "BEDWARS:Hollow": 88,
  "BEDWARS:Holmgang": 97,
  "BEDWARS:Horizon": 100,
  "BEDWARS:Impere": 104,
  "BEDWARS:Infinite": 88,
  "BEDWARS:Invasion": 115,
  "BEDWARS:Ironclad": 87,
  "BEDWARS:Jurassic": 94,
  "BEDWARS:Katsu": 96,
  "BEDWARS:Keep": 61,
  "BEDWARS:Kubo": 91,
  "BEDWARS:Lasagne": 90,
  "BEDWARS:Lectus": 90,
  "BEDWARS:Lighthouse": 110,
  "BEDWARS:Lightstone": 95,
  "BEDWARS:Loft": 82,
  "BEDWARS:Lost Temple": 91,
  "BEDWARS:Lotice": 90,
  "BEDWARS:Lotus": 89,
  "BEDWARS:Lucky Rush": 84,
  "BEDWARS:Lunarhouse": 110,
  "BEDWARS:Manor Royale": 93,
  "BEDWARS:Meadow": 80,
  "BEDWARS:Meso": 95,
  "BEDWARS:Mirage": 86,
  "BEDWARS:Montipora": 98,
  "BEDWARS:Mortuus": 90,
  "BEDWARS:Mystery": 92,
  "BEDWARS:Nebuc": 105,
  "BEDWARS:Nostalgia": 96,
  "BEDWARS:Nutcracker": 98,
  "BEDWARS:Obelisk": 114,
  "BEDWARS:Ominosity": 123,
  "BEDWARS:Orbit": 96,
  "BEDWARS:Orchestra": 106,
  "BEDWARS:Orchid": 86,
  "BEDWARS:Orientwood": 100,
  "BEDWARS:Paladin": 98,
  "BEDWARS:Pantheon": 97,
  "BEDWARS:Paradox": 84,
  "BEDWARS:Pavilion": 97,
  "BEDWARS:Pernicious": 90,
  "BEDWARS:Pharaoh": 95,
  "BEDWARS:Planet 98": 105,
  "BEDWARS:Playground": 100,
  "BEDWARS:Polygon": 93,
  "BEDWARS:Pool Party": 86,
  "BEDWARS:Pumpkin Bay": 85,
  "BEDWARS:Raze": 88,
  "BEDWARS:Relic": 90,
  "BEDWARS:Rigged": 94,
  "BEDWARS:Rise": 96,
  "BEDWARS:Rooftop": 91,
  "BEDWARS:Rooted": 95,
  "BEDWARS:Sanctum": 91,
  "BEDWARS:Sandcastle": 102,
  "BEDWARS:Santa's Rush": 92,
  "BEDWARS:Scareshow": 100,
  "BEDWARS:Scorched Sands": 92,
  "BEDWARS:Screamway": 90,
  "BEDWARS:Seraph": 94,
  "BEDWARS:Serenity": 93,
  "BEDWARS:Shark Attack": 94,
  "BEDWARS:Shipment": 101,
  "BEDWARS:Shipwreck": 58,
  "BEDWARS:Siege": 108,
  "BEDWARS:Silver Birch": 114,
  "BEDWARS:Sky Festival": 94,
  "BEDWARS:Sky Rise": 90,
  "BEDWARS:Slumber": 93,
  "BEDWARS:Snails": 90,
  "BEDWARS:Snowkeep": 95,
  "BEDWARS:Snowy Square": 95,
  "BEDWARS:Solace": 100,
  "BEDWARS:Speedway": 90,
  "BEDWARS:Springtide": 86,
  "BEDWARS:Station": 113,
  "BEDWARS:Steampumpkin": 99,
  "BEDWARS:Steampunk": 99,
  "BEDWARS:Stilted": 80,
  "BEDWARS:Stonekeep": 95,
  "BEDWARS:Sunflower": 95,
  "BEDWARS:Swashbuckle": 85,
  "BEDWARS:Sweet Wonderland": 94,
  "BEDWARS:Symphonic": 106,
  "BEDWARS:Temple": 106,
  "BEDWARS:Tengshe": 100,
  "BEDWARS:Terminal": 87,
  "BEDWARS:Terraced": 89,
  "BEDWARS:Tigris": 101,
  "BEDWARS:Tinselbury": 100,
  "BEDWARS:Toro": 92,
  "BEDWARS:Treenan": 95,
  "BEDWARS:Trick or Yeet": 94,
  "BEDWARS:Tuzi": 91,
  "BEDWARS:Unchained": 90,
  "BEDWARS:Unturned": 92,
  "BEDWARS:Urban Plaza": 83,
  "BEDWARS:Usagi": 96,
  "BEDWARS:Vigilante": 87,
  "BEDWARS:Waterfall": 100,
  "BEDWARS:Whiskers": 87,
  "BEDWARS:Yandi": 80,
  "BEDWARS:Yue": 101,
  "BEDWARS:Zarzul": 114,
  "BEDWARS:Zen Plaza": 83,
};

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
    for (const k of Object.keys(HL_SEED)) if (!(k in limits)) limits[k] = HL_SEED[k];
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

function dnBrake(req, gap, kind = '') {
  const ip = kind + (req.headers.get('cf-connecting-ip') || '') + '|' + gap;   // kind: a route with its own slot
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

// ------------------------------------------------------------------ FzClient voice chat rooms

// Only signaling and the room list: the voice itself goes peer to peer between the launchers (WebRTC).
// A user is in at most one room and has at most one request. Members who stop polling for 30 s are dropped,
// and a room whose owner is gone is closed, so rooms never outlive the people in them.
const VC_CODE_CHARS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';   // 32 characters: a random byte maps evenly
const VC_CODE = /^[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{6}$/;
const VC_SID = /^[0-9a-f]{32}$/;
const VC_ROOM_ID = /^[0-9a-f]{16}$/;
const VC_MAX = 8;                        // a full mesh: every member sends their voice to every other one
const VC_SESSION_MS = 12 * 3600 * 1000;  // a sid works for 12 h after its last use
const VC_STALE_MS = 30 * 1000;           // members not seen for this long are dropped
const VC_SEEN_MS = 10 * 1000;            // seen is written at most this often (polls come every 1-4 s)
const VC_TOUCH_MS = 10 * 60 * 1000;      // the session's seen only needs to be rough
const VC_REQ_MS = 10 * 60 * 1000;        // requests nobody answered are dropped after this
const VC_SIG_MS = 2 * 60 * 1000;         // signals nobody picked up are dropped after this
const VC_SIG_QUEUE = 200;                // signals waiting for one person (a stuck client cannot fill the table)
const VC_KINDS = new Set(['offer', 'answer', 'ice', 'bye']);
const VC_TRIES = 10, VC_TRIES_MS = 10 * 60 * 1000;   // wrong codes per user (guessing a private room's code)
const vcTries = new Map();               // uuid -> {n, since}; per worker instance, a light brake like DVC_LAST
let vcSwept = 0;                         // per worker instance: when old rows were last cleared

let vcReady = false;
async function vcTables(env) {
  if (vcReady) return;
  await env.DB.batch([
    env.DB.prepare('CREATE TABLE IF NOT EXISTS vc_sessions (sid TEXT PRIMARY KEY, uuid TEXT NOT NULL, name TEXT NOT NULL, seen INTEGER NOT NULL)'),
    env.DB.prepare('CREATE INDEX IF NOT EXISTS vc_sessions_uuid ON vc_sessions (uuid)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS vc_rooms (id TEXT PRIMARY KEY, code TEXT NOT NULL UNIQUE, owner TEXT NOT NULL UNIQUE, title TEXT NOT NULL, public INTEGER NOT NULL, created INTEGER NOT NULL)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS vc_members (uuid TEXT PRIMARY KEY, room TEXT NOT NULL, name TEXT NOT NULL, seen INTEGER NOT NULL)'),
    env.DB.prepare('CREATE INDEX IF NOT EXISTS vc_members_room ON vc_members (room)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS vc_requests (uuid TEXT PRIMARY KEY, room TEXT NOT NULL, name TEXT NOT NULL, status TEXT NOT NULL, at INTEGER NOT NULL)'),
    env.DB.prepare('CREATE INDEX IF NOT EXISTS vc_requests_room ON vc_requests (room)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS vc_signals (id INTEGER PRIMARY KEY AUTOINCREMENT, room TEXT NOT NULL, to_uuid TEXT NOT NULL, from_uuid TEXT NOT NULL, kind TEXT NOT NULL, body TEXT NOT NULL, at INTEGER NOT NULL)'),
    env.DB.prepare('CREATE INDEX IF NOT EXISTS vc_signals_to ON vc_signals (to_uuid)'),
    // kicked: not back in by code or request while the room lasts
    env.DB.prepare('CREATE TABLE IF NOT EXISTS vc_bans (room TEXT NOT NULL, uuid TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (room, uuid))'),
  ]);
  vcReady = true;
}

const vcErr = (code, status) => json({ error: code }, status);

function vcHex(bytes) {
  return [...crypto.getRandomValues(new Uint8Array(bytes))].map(x => x.toString(16).padStart(2, '0')).join('');
}

function vcCode() {
  let s = '';
  for (const x of crypto.getRandomValues(new Uint8Array(6))) s += VC_CODE_CHARS[x % 32];
  return s;
}

/** Room title: trimmed, 1-32 characters, no control characters. null when not allowed. */
function vcTitle(v) {
  if (typeof v !== 'string') return null;
  const t = v.trim();
  const n = [...t].length;
  // no control characters, and no § (the game would draw it as a colour / formatting code in other players' lists)
  return n >= 1 && n <= 32 && !/[\u0000-\u001f\u007f\u00a7]/.test(t) ? t : null;
}

/** The session behind a sid: {uuid, name, seen}, or null (unknown or expired = 'auth'). */
async function vcAuth(env, body, now) {
  const sid = typeof body.sid === 'string' && VC_SID.test(body.sid) ? body.sid : null;
  if (!sid) return null;
  const s = await env.DB.prepare('SELECT uuid, name, seen FROM vc_sessions WHERE sid = ?1').bind(sid).first();
  if (!s || s.seen < now - VC_SESSION_MS) return null;
  return { sid, uuid: s.uuid, name: s.name, seen: s.seen };
}

/** Writes that close a room: everyone is out and nothing of it is left. */
function vcCloseStmts(env, id) {
  return [
    env.DB.prepare('DELETE FROM vc_rooms WHERE id = ?1').bind(id),
    env.DB.prepare('DELETE FROM vc_members WHERE room = ?1').bind(id),
    env.DB.prepare('DELETE FROM vc_requests WHERE room = ?1').bind(id),
    env.DB.prepare('DELETE FROM vc_signals WHERE room = ?1').bind(id),
    env.DB.prepare('DELETE FROM vc_bans WHERE room = ?1').bind(id),
  ];
}

/** Writes that take one member out of a room (kick, stale) with the signals to and from them. */
function vcDropStmts(env, room, uuid) {
  return [
    env.DB.prepare('DELETE FROM vc_members WHERE uuid = ?1 AND room = ?2').bind(uuid, room),
    env.DB.prepare('DELETE FROM vc_signals WHERE room = ?1 AND (to_uuid = ?2 OR from_uuid = ?2)').bind(room, uuid),
  ];
}

/** Writes that take this user out of whatever room they are in; a room they own is closed. */
async function vcLeaveStmts(env, uuid) {
  const own = await env.DB.prepare('SELECT id FROM vc_rooms WHERE owner = ?1').bind(uuid).first();
  return [
    ...(own ? vcCloseStmts(env, own.id) : []),
    env.DB.prepare('DELETE FROM vc_members WHERE uuid = ?1').bind(uuid),
    env.DB.prepare('DELETE FROM vc_signals WHERE to_uuid = ?1 OR from_uuid = ?1').bind(uuid),
  ];
}

/** Adds a member only while the room has room (checked inside the write: two joins at once can not make 9). */
function vcAddStmt(env, room, uuid, name, now) {
  return env.DB.prepare('INSERT INTO vc_members (uuid, room, name, seen) SELECT ?1, ?2, ?3, ?4 '
    + 'WHERE (SELECT COUNT(*) FROM vc_members WHERE room = ?2 AND seen > ?5) < ?6')
    .bind(uuid, room, name, now, now - VC_STALE_MS, VC_MAX);
}

async function vcFreshCount(env, room, now) {
  const r = await env.DB.prepare('SELECT COUNT(*) AS n FROM vc_members WHERE room = ?1 AND seen > ?2').bind(room, now - VC_STALE_MS).first();
  return r ? r.n : 0;
}

const VC_ROOM_SQL = 'SELECT r.id, r.code, r.title, r.public, r.owner, m.uuid, m.name, m.seen FROM vc_rooms r '
  + 'JOIN vc_members m ON m.room = r.id WHERE r.id = ?1 ORDER BY m.name';

/**
 * The room object from rows of VC_ROOM_SQL (or the poll's query): null when there is no owner in it any more.
 * The code only for the owner (viewer): it lets anyone in without asking, so only the owner hands it out.
 */
function vcRoomFrom(rows, viewer) {
  if (!rows.length) return null;
  const r = rows[0];
  const owner = rows.find(m => m.uuid === r.owner);
  if (!owner) return null;
  return {
    id: r.id, code: viewer === r.owner ? r.code : '', title: r.title, public: !!r.public,
    owner: { uuid: owner.uuid, name: owner.name },
    members: rows.map(m => ({ uuid: m.uuid, name: m.name })),
  };
}

async function vcRoom(env, id, viewer) {
  return vcRoomFrom((await env.DB.prepare(VC_ROOM_SQL).bind(id).all()).results || [], viewer);
}

/** In a room already (any room): joining, asking or making another one is refused (no room is closed by surprise). */
async function vcInRoom(env, uuid) {
  return !!(await env.DB.prepare('SELECT room FROM vc_members WHERE uuid = ?1').bind(uuid).first());
}

async function vcBanned(env, room, uuid) {
  return !!(await env.DB.prepare('SELECT 1 AS x FROM vc_bans WHERE room = ?1 AND uuid = ?2').bind(room, uuid).first());
}

/** Old sessions, requests and signals, and rooms nobody is in, are cleared now and then (at most once a minute). */
function vcSweep(env, ctx, now) {
  if (now - vcSwept < 60000) return;
  vcSwept = now;
  const stale = now - VC_STALE_MS;
  ctx.waitUntil(env.DB.batch([
    env.DB.prepare('DELETE FROM vc_sessions WHERE seen < ?1').bind(now - VC_SESSION_MS),
    // the owner gone = the room is closed (the same as the owner leaving)
    env.DB.prepare('DELETE FROM vc_rooms WHERE NOT EXISTS (SELECT 1 FROM vc_members m WHERE m.uuid = vc_rooms.owner AND m.room = vc_rooms.id AND m.seen > ?1)').bind(stale),
    env.DB.prepare('DELETE FROM vc_members WHERE seen < ?1 OR room NOT IN (SELECT id FROM vc_rooms)').bind(stale),
    env.DB.prepare('DELETE FROM vc_requests WHERE at < ?1 OR room NOT IN (SELECT id FROM vc_rooms)').bind(now - VC_REQ_MS),
    env.DB.prepare('DELETE FROM vc_signals WHERE at < ?1 OR room NOT IN (SELECT id FROM vc_rooms)').bind(now - VC_SIG_MS),
    env.DB.prepare('DELETE FROM vc_bans WHERE room NOT IN (SELECT id FROM vc_rooms)'),
  ]).catch(() => {}));
  for (const [k, v] of vcTries) if (v.since < now - VC_TRIES_MS) vcTries.delete(k);
}

async function voiceChat(req, env, ctx, url) {
  if (req.method !== 'POST') return vcErr('bad', 400);
  let body;
  try { body = await req.json(); } catch { return vcErr('bad', 400); }
  if (!body || typeof body !== 'object' || Array.isArray(body)) return vcErr('bad', 400);
  await vcTables(env);
  const now = Date.now();
  const path = url.pathname;

  if (path === '/vc/hello') {
    // proven like /unlink: the launcher did a Mojang session join with serverId
    const v = await verify(env, body.name, body.serverId);
    if (!v.id) return vcErr('proof', 403);
    const name = String(body.name);
    const sid = vcHex(16);
    // one session per account: an older one (the launcher restarted) is not needed any more
    await env.DB.batch([
      env.DB.prepare('DELETE FROM vc_sessions WHERE uuid = ?1').bind(v.id),
      env.DB.prepare('INSERT INTO vc_sessions (sid, uuid, name, seen) VALUES (?1, ?2, ?3, ?4)').bind(sid, v.id, name, now),
    ]);
    vcSweep(env, ctx, now);
    return json({ sid, uuid: v.id, name });
  }

  const me = await vcAuth(env, body, now);
  if (!me) return vcErr('auth', 403);
  // the session's seen is written rarely; poll does it in its own batch below
  const touch = me.seen < now - VC_TOUCH_MS
    ? env.DB.prepare('UPDATE vc_sessions SET seen = ?2 WHERE sid = ?1').bind(me.sid, now) : null;
  if (touch && path !== '/vc/poll') await touch.run();

  if (path === '/vc/poll') {
    const r = await env.DB.batch([
      env.DB.prepare('SELECT r.id, r.code, r.title, r.public, r.owner, m.uuid, m.name, m.seen FROM vc_members me '
        + 'JOIN vc_rooms r ON r.id = me.room JOIN vc_members m ON m.room = r.id WHERE me.uuid = ?1 ORDER BY m.name').bind(me.uuid),
      env.DB.prepare('SELECT q.room, q.status, r.title FROM vc_requests q JOIN vc_rooms r ON r.id = q.room WHERE q.uuid = ?1 AND q.at > ?2')
        .bind(me.uuid, now - VC_REQ_MS),
      env.DB.prepare("SELECT q.uuid, q.name FROM vc_requests q JOIN vc_rooms r ON r.id = q.room WHERE r.owner = ?1 AND q.status = 'pending' AND q.at > ?2 ORDER BY q.at LIMIT 20")
        .bind(me.uuid, now - VC_REQ_MS),
      // read and delete in one transaction: a signal arriving in between is neither lost nor given twice
      env.DB.prepare('SELECT room, from_uuid, kind, body FROM vc_signals WHERE to_uuid = ?1 ORDER BY id').bind(me.uuid),
      env.DB.prepare('DELETE FROM vc_signals WHERE to_uuid = ?1').bind(me.uuid),
    ]);
    const rows = r[0].results || [];
    const writes = touch ? [touch] : [];
    let room = null;
    if (rows.length) {
      const id = rows[0].id;
      const mine = rows.find(m => m.uuid === me.uuid);
      if (mine && mine.seen < now - VC_SEEN_MS) {
        writes.push(env.DB.prepare('UPDATE vc_members SET seen = ?2 WHERE uuid = ?1').bind(me.uuid, now));
      }
      // I am here now, whatever my seen says; the others must have polled in the last 30 s
      const fresh = rows.filter(m => m.uuid === me.uuid || m.seen > now - VC_STALE_MS);
      room = vcRoomFrom(fresh, me.uuid);
      if (!room) writes.push(...vcCloseStmts(env, id));   // the owner is gone: the room is closed
      else for (const m of rows) if (!fresh.includes(m)) writes.push(...vcDropStmts(env, id, m.uuid));
    }
    if (writes.length) await env.DB.batch(writes);
    const q = (r[1].results || [])[0];
    const signals = (r[3].results || []).filter(s => room && s.room === room.id)
      .map(s => ({ from: s.from_uuid, kind: s.kind, body: s.body }));
    return json({
      me: { uuid: me.uuid, name: me.name },
      room,
      requests: room && room.owner.uuid === me.uuid ? (r[2].results || []).map(x => ({ uuid: x.uuid, name: x.name })) : [],
      request: q ? { room: q.room, title: q.title, status: q.status === 'denied' ? 'denied' : 'pending' } : null,
      signals,
    });
  }

  if (path === '/vc/rooms') {
    vcSweep(env, ctx, now);
    const r = await env.DB.prepare('SELECT r.id, r.title, o.name AS owner, COUNT(m.uuid) AS count FROM vc_rooms r '
      + 'JOIN vc_members o ON o.uuid = r.owner AND o.room = r.id JOIN vc_members m ON m.room = r.id AND m.seen > ?1 '
      + 'WHERE r.public = 1 GROUP BY r.id ORDER BY r.created DESC LIMIT 50').bind(now - VC_STALE_MS).all();
    return json({ rooms: (r.results || []).map(x => ({ id: x.id, title: x.title, owner: x.owner, count: x.count })) });
  }

  if (path === '/vc/create') {
    const title = vcTitle(body.title);
    if (!title || typeof body.public !== 'boolean') return vcErr('bad', 400);
    vcSweep(env, ctx, now);
    if (await vcInRoom(env, me.uuid)) return vcErr('inroom', 409);
    const id = vcHex(8);
    for (let i = 0; ; i++) {
      try {
        // all or nothing: a code someone else has makes the room insert fail and the whole batch roll back
        await env.DB.batch([
          env.DB.prepare('INSERT INTO vc_rooms (id, code, owner, title, public, created) VALUES (?1, ?2, ?3, ?4, ?5, ?6)')
            .bind(id, vcCode(), me.uuid, title, body.public ? 1 : 0, now),
          env.DB.prepare('INSERT INTO vc_members (uuid, room, name, seen) VALUES (?1, ?2, ?3, ?4)').bind(me.uuid, id, me.name, now),
          env.DB.prepare('DELETE FROM vc_requests WHERE uuid = ?1').bind(me.uuid),
        ]);
        break;
      } catch (e) {
        // only a code clash is worth another try; else a second create (or join) won the race for this player
        if (!String(e && e.message || '').includes('vc_rooms.code')) {
          if (await vcInRoom(env, me.uuid)) return vcErr('inroom', 409);
          throw e;
        }
        if (i >= 5) return vcErr('busy', 503);
      }
    }
    return json({ room: await vcRoom(env, id, me.uuid) });
  }

  if (path === '/vc/join') {
    const code = typeof body.code === 'string' ? body.code.trim().toUpperCase() : '';
    if (!VC_CODE.test(code)) return vcErr('bad', 400);
    const tries = vcTries.get(me.uuid);
    if (tries && tries.since > now - VC_TRIES_MS && tries.n >= VC_TRIES) return vcErr('limit', 429);
    const target = await env.DB.prepare('SELECT id FROM vc_rooms WHERE code = ?1').bind(code).first();
    if (!target) {
      const t = tries && tries.since > now - VC_TRIES_MS ? tries : { n: 0, since: now };
      t.n++;
      vcTries.set(me.uuid, t);
      return vcErr('gone', 404);
    }
    const cur = await env.DB.prepare('SELECT room FROM vc_members WHERE uuid = ?1').bind(me.uuid).first();
    if (cur && cur.room === target.id) return json({ room: await vcRoom(env, target.id, me.uuid) });
    if (cur) return vcErr('inroom', 409);
    if (await vcBanned(env, target.id, me.uuid)) return vcErr('banned', 403);
    if (await vcFreshCount(env, target.id, now) >= VC_MAX) return vcErr('full', 409);
    let r;
    try {
      r = await env.DB.batch([
        env.DB.prepare('DELETE FROM vc_requests WHERE uuid = ?1').bind(me.uuid),
        vcAddStmt(env, target.id, me.uuid, me.name, now),
      ]);
    } catch (e) {
      // a second join / create for this player won the race (vc_members.uuid is the key)
      if (/constraint/i.test(String(e && e.message || ''))) {
        const now2 = await env.DB.prepare('SELECT room FROM vc_members WHERE uuid = ?1').bind(me.uuid).first();
        if (now2 && now2.room === target.id) return json({ room: await vcRoom(env, target.id, me.uuid) });
        return vcErr('inroom', 409);
      }
      throw e;
    }
    if (!r[r.length - 1].meta.changes) return vcErr('full', 409);   // filled up at the same moment
    const room = await vcRoom(env, target.id, me.uuid);
    return room ? json({ room }) : vcErr('gone', 404);
  }

  if (path === '/vc/request') {
    const id = typeof body.room === 'string' && VC_ROOM_ID.test(body.room) ? body.room : null;
    if (!id) return vcErr('bad', 400);
    const target = await env.DB.prepare('SELECT id FROM vc_rooms WHERE id = ?1 AND public = 1').bind(id).first();
    if (!target) return vcErr('gone', 404);
    const cur = await env.DB.prepare('SELECT room FROM vc_members WHERE uuid = ?1').bind(me.uuid).first();
    if (cur && cur.room === id) return json({ room: await vcRoom(env, id, me.uuid) });
    if (cur) return vcErr('inroom', 409);
    if (await vcBanned(env, id, me.uuid)) return vcErr('banned', 403);
    // declined here: not asked again until that answer runs out (no request spam at the owner)
    const prev = await env.DB.prepare('SELECT room, status, at FROM vc_requests WHERE uuid = ?1').bind(me.uuid).first();
    if (prev && prev.room === id && prev.status === 'denied' && prev.at > now - VC_REQ_MS) return vcErr('limit', 429);
    // one request per user: asking again (here or elsewhere) replaces the old one
    await env.DB.prepare("INSERT OR REPLACE INTO vc_requests (uuid, room, name, status, at) VALUES (?1, ?2, ?3, 'pending', ?4)")
      .bind(me.uuid, id, me.name, now).run();
    return json({ ok: true });
  }

  if (path === '/vc/cancel') {
    await env.DB.prepare('DELETE FROM vc_requests WHERE uuid = ?1').bind(me.uuid).run();
    return json({ ok: true });
  }

  if (path === '/vc/answer' || path === '/vc/kick') {
    const who = clean(body.uuid);
    if (!who || who === me.uuid || (path === '/vc/answer' && typeof body.ok !== 'boolean')) return vcErr('bad', 400);
    const own = await env.DB.prepare('SELECT id FROM vc_rooms WHERE owner = ?1').bind(me.uuid).first();
    if (!own) return vcErr('notowner', 403);
    if (path === '/vc/kick') {
      await env.DB.batch([
        ...vcDropStmts(env, own.id, who),
        env.DB.prepare('INSERT OR REPLACE INTO vc_bans (room, uuid, at) VALUES (?1, ?2, ?3)').bind(own.id, who, now),
      ]);
      return json({ ok: true });
    }
    const q = await env.DB.prepare('SELECT name FROM vc_requests WHERE uuid = ?1 AND room = ?2 AND at > ?3').bind(who, own.id, now - VC_REQ_MS).first();
    if (!q) return vcErr('gone', 404);
    if (!body.ok) {
      // kept for a while so the one asking sees the answer (at is moved: it is dropped 10 min after the answer)
      await env.DB.prepare("UPDATE vc_requests SET status = 'denied', at = ?3 WHERE uuid = ?1 AND room = ?2").bind(who, own.id, now).run();
      return json({ ok: true });
    }
    // they went into another room meanwhile: the request is over (nobody's room is closed by an approval)
    if (await vcInRoom(env, who)) {
      await env.DB.prepare('DELETE FROM vc_requests WHERE uuid = ?1').bind(who).run();
      return vcErr('gone', 404);
    }
    if (await vcFreshCount(env, own.id, now) >= VC_MAX) return vcErr('full', 409);
    let r;
    try {
      r = await env.DB.batch([
        env.DB.prepare('DELETE FROM vc_requests WHERE uuid = ?1').bind(who),
        vcAddStmt(env, own.id, who, q.name, now),
      ]);
    } catch (e) {
      // they got into a room at the same moment (vc_members.uuid is the key)
      if (/constraint/i.test(String(e && e.message || ''))) return vcErr('inroom', 409);
      throw e;
    }
    if (!r[r.length - 1].meta.changes) return vcErr('full', 409);
    return json({ ok: true });
  }

  if (path === '/vc/leave') {
    await env.DB.batch(await vcLeaveStmts(env, me.uuid));
    return json({ ok: true });
  }

  if (path === '/vc/signal') {
    const to = clean(body.to);
    const kind = typeof body.kind === 'string' && VC_KINDS.has(body.kind) ? body.kind : null;
    if (!to || to === me.uuid || !kind || typeof body.body !== 'string' || body.body.length > 16000) return vcErr('bad', 400);
    // only between two members of the same room, and only while the receiver's queue is not full
    const r = await env.DB.prepare('INSERT INTO vc_signals (room, to_uuid, from_uuid, kind, body, at) '
      + 'SELECT a.room, ?2, ?1, ?3, ?4, ?5 FROM vc_members a JOIN vc_members b ON b.room = a.room '
      + 'WHERE a.uuid = ?1 AND b.uuid = ?2 AND (SELECT COUNT(*) FROM vc_signals WHERE to_uuid = ?2) < ?6')
      .bind(me.uuid, to, kind, body.body, now, VC_SIG_QUEUE).run();
    if (r.meta.changes) return json({ ok: true });
    const same = await env.DB.prepare('SELECT 1 AS x FROM vc_members a JOIN vc_members b ON b.room = a.room WHERE a.uuid = ?1 AND b.uuid = ?2')
      .bind(me.uuid, to).first();
    return same ? vcErr('limit', 429) : vcErr('gone', 404);
  }

  return vcErr('bad', 404);
}

// ------------------------------------------------------------------ Discord voice chat HUD

const DVC_REDIRECT = 'http://localhost';
const DVC_LAST = new Map();   // per IP: last token request (a light brake, per worker instance)

const DVC_AV = new Map();        // "guild/user" -> {h: server avatar hash or null, at}
const DVC_NOGUILD = new Map();   // guild -> when the bot found it is not in it
const DVC_AV_LAST = new Map();   // per IP: last avatars request

/** Server profile pictures of the people in a voice channel: only for servers FzClient's bot is in (others: {}). */
async function dvcAvatars(req, env) {
  if (!env.DISCORD_BOT_TOKEN) return json({ avatars: {} });
  const ip = req.headers.get('cf-connecting-ip') || '';
  const now = Date.now();
  if (now - (DVC_AV_LAST.get(ip) || 0) < 2500) return json({ error: 'slow down' }, 429);
  DVC_AV_LAST.set(ip, now);
  if (DVC_AV_LAST.size > 5000) DVC_AV_LAST.clear();
  let body;
  try { body = await req.json(); } catch { return json({ error: 'bad json' }, 400); }
  const g = String(body && body.guild || '');
  const ids = Array.isArray(body && body.ids) ? [...new Set(body.ids.map(String))].filter(s => /^\d{17,20}$/.test(s)).slice(0, 12) : [];
  if (!/^\d{17,20}$/.test(g)) return json({ error: 'bad request' }, 400);
  const out = {};
  if (now - (DVC_NOGUILD.get(g) || 0) < 30 * 60000) return json({ avatars: out });
  if (DVC_AV.size > 20000) DVC_AV.clear();
  for (const id of ids) {
    const c = DVC_AV.get(g + '/' + id);
    if (c && now - c.at < 10 * 60000) { out[id] = c.h; continue; }
    let r;
    try { r = await discordApi(env, 'GET', `/guilds/${g}/members/${id}`); } catch { break; }
    if (r.status === 200) {
      const m = await r.json();
      const h = typeof m.avatar === 'string' && /^(a_)?[0-9a-f]{32}$/.test(m.avatar) ? m.avatar : null;
      DVC_AV.set(g + '/' + id, { h, at: now });
      out[id] = h;
    } else if (r.status === 403 || r.status === 404) {
      let code = 0;
      try { code = (await r.json()).code; } catch { /* no body */ }
      if (r.status === 403 || code === 10004) { DVC_NOGUILD.set(g, now); if (DVC_NOGUILD.size > 5000) DVC_NOGUILD.clear(); break; }   // not in that server
      DVC_AV.set(g + '/' + id, { h: null, at: now });   // not a member (any more)
      out[id] = null;
    } else {
      break;   // rate limited / Discord busy: the game asks again later
    }
  }
  return json({ avatars: out });
}

async function discordVc(req, env, url) {
  if (req.method !== 'POST') return json({ error: 'post' }, 405);
  if (url.pathname === '/dvc/avatars') return dvcAvatars(req, env);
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
//        /fzclient-link           a 6 digit code; typed in the game as /fzlink <code> (or entered with the Discord
//                                 button at the top of the launcher) it links the two accounts (and gives the FzClient role
//                                 in FzClient's own server)
//        /fzclient-unlink         takes your own link back (and the FzClient role)
//        /fzclient-version        the newest version, its news lines and the download buttons (only you see it)
//        /fzclient-help           the commands and how to link (only you see it)
//        (the five above also work as a user-installed app: added to someone's own account, they work in DMs,
//        group DMs and any server, even where the bot is not a member; replies come through the interaction
//        itself, and the bot token is only used on FzClient's own server)
//        /fzclient-setup [channel] where this server gets the "new FzClient version" posts (no channel = stop;
//                                 only in servers that added the bot)
//        /fzclient-admin-unlink [user] [ign] (Manage Server, FzClient's server only) takes someone's link back
//   POST /link {name, serverId, code}  from the game (proven like /cos/set): links that player to the code's
//        Discord account -> {ok, role: granted | not_member | off | failed}. The account is checked before the
//        code, every bad code gets the same answer, and 10 bad codes in 10 minutes stop that account for a while.
//   POST /profile {name, serverId, show}  from the game at each start (proven): show = the player lets others see
//        that they use FzClient. Sets the "using FzClient since" date the first time; show false hides the player
//        from /fzclient. -> {ok, linked} (linked = linked to Discord, so cosmetics work).
//        (/hello and /bye are not proven: they move the in-game logo's 15-minute flag, but the online status of
//        /fzclient only follows a /hello or /bye sent from the same IP address as that player's last proven
//        /profile, see "presence".)
//   FzClient's server only (guild commands of DISCORD_GUILD_ID, so no other server offers them):
//   /fzclient-download <channel> (Manage Server) posts the download panel (Windows / Mac / site buttons).
//   /fzclient-verify <channel> (Manage Server) puts a panel with a "Verify" button there; pressing it is the
//        same as /fzclient-link (a code only that person sees; already linked = the role right away).
//   Cron (scheduled): registers the slash commands when they changed (global + FzClient's server; without "User
//        Install" turned on in the Developer Portal the global ones go in for servers only and are retried), and
//        posts each new GitHub release to every channel set with /fzclient-setup (the news lines come from the
//        launcher's news card of that version).
//
// Secrets / variables: DISCORD_BOT_TOKEN (secret), DISCORD_PUBLIC_KEY (the app's public key), DISCORD_CLIENT_ID
// (already there for the VC HUD), DISCORD_GUILD_ID + DISCORD_ROLE_ID (FzClient's server and its role; optional),
// DISCORD_VERIFY_ROLE_ID (optional: the role the verify panel's "Verify" button gives to anyone, for people
// without FzClient; FzClient's server only),
// DISCORD_LEVEL_ROLES (optional: role ids in FzClient's server, comma separated, that count as a "level" such as
// admin or tester; /fzclient shows the name of the highest of them a linked player has, live from Discord).
// Stores: profiles (uuid, first = first proven start, hidden, level = shown rank), links (discord id <-> uuid),
// link_codes, link_tries (bad codes per account), announce (guild -> channel), bot_state (what was announced /
// registered last, and which servers already got the newest post), presence (uuid, ip = a hash of the uuid and the
// IP address of the last proven /profile, seen = when /fzclient last saw that player online; NULL = gone).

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
    env.DB.prepare('CREATE TABLE IF NOT EXISTS presence (uuid TEXT PRIMARY KEY, ip TEXT NOT NULL, seen INTEGER)'),
  ]);
  botTablesReady = true;
}

/** The online status /fzclient shows. /hello and /bye carry only a uuid, so anyone could send them for anyone; the
 *  proven /profile (sent by the game at every start) remembers a hash of the uuid and the IP address it came from,
 *  and after that only a /hello or /bye from that same address moves the status. The mod keeps sending exactly what
 *  it sends now. A player whose address changes mid-session shows "offline" until the next start.
 *  The hash is keyed with the worker's ADMIN_KEY secret when it is set (a plain hash of an IPv4 address can be
 *  guessed back by trying them all); changing that secret only makes everyone "offline" until their next start.
 *  An IPv6 address counts by its /64 network, because computers change the rest of it on their own. */
function presenceAddr(req) {
  let ip = String(req.headers.get('cf-connecting-ip') || '').trim().toLowerCase();
  if (ip.includes(':') && !ip.includes('.')) {
    const [a, b = ''] = ip.split('::');
    const head = a ? a.split(':') : [], tail = b ? b.split(':') : [];
    const full = ip.includes('::') ? [...head, ...Array(Math.max(0, 8 - head.length - tail.length)).fill('0'), ...tail] : head;
    ip = full.slice(0, 4).map(g => (parseInt(g, 16) || 0).toString(16)).join(':') + '::/64';
  }
  return ip;
}
async function presenceTag(env, req, uuid) {
  const data = new TextEncoder().encode('fzclient-presence|' + uuid + '|' + presenceAddr(req));
  const secret = String(env.ADMIN_KEY || '');
  let d;
  if (secret) {
    const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
    d = new Uint8Array(await crypto.subtle.sign('HMAC', key, data));
  } else {
    d = new Uint8Array(await crypto.subtle.digest('SHA-256', data));
  }
  return [...d.slice(0, 16)].map(x => x.toString(16).padStart(2, '0')).join('');
}

/** Light brakes on /hello and /bye (per worker instance): the same uuid from the same address is written at most
 *  once a minute (the status counts as online for 15 min), and one IP address may speak for at most 30 different
 *  uuids in 10 min. The skip is keyed by uuid AND address: keyed by uuid alone, anyone could send /hello for someone
 *  else every minute and make the real /hello from the proven address skip its presence write ("offline"). */
const HELLO_SEEN = new Map();          // uuid|presence tag -> when that pair was last written
const HELLO_GAP_MS = 60 * 1000;
const IP_UUIDS = new Map();            // ip -> { ids: Set of uuids, since }
const IP_UUIDS_MS = 10 * 60 * 1000;
const IP_UUIDS_MAX = 30;

function ipUuidBrake(req, uuid) {
  const ip = req.headers.get('cf-connecting-ip') || '';
  const now = Date.now();
  let e = IP_UUIDS.get(ip);
  if (!e || now - e.since > IP_UUIDS_MS) {
    if (IP_UUIDS.size > 5000) IP_UUIDS.clear();
    e = { ids: new Set(), since: now };
    IP_UUIDS.set(ip, e);
  }
  if (e.ids.has(uuid)) return false;
  if (e.ids.size >= IP_UUIDS_MAX) return true;
  e.ids.add(uuid);
  return false;
}

/** POST /hello: the in-game logo flag as before (anyone may send it), and the /fzclient status when proven above. */
async function helloFromGame(env, req, body) {
  const id = clean(body.uuid);
  if (!id) return json({ error: 'bad uuid' }, 400);
  if (ipUuidBrake(req, id)) return json({ error: 'slow down' }, 429);
  const now = Date.now();
  const tag = await presenceTag(env, req, id);
  const seenKey = id + '|' + tag;
  if (now - (HELLO_SEEN.get(seenKey) || 0) < HELLO_GAP_MS) return json({ ok: true });
  if (HELLO_SEEN.size > 20000) HELLO_SEEN.clear();
  HELLO_SEEN.set(seenKey, now);
  await botTables(env);
  await env.DB.batch([
    env.DB.prepare('INSERT INTO users (uuid, seen) VALUES (?1, ?2) ON CONFLICT(uuid) DO UPDATE SET seen = ?2').bind(id, now),
    env.DB.prepare('UPDATE presence SET seen = ?1 WHERE uuid = ?2 AND ip = ?3').bind(now, id, tag),
  ]);
  return json({ ok: true });
}

/** POST /bye: a player who proved an address can only be forgotten from that address (else anybody could make
 *  them look gone). The game also sends a proven /profile with show false when the switch is turned off. */
async function byeFromGame(env, req, body) {
  const id = clean(body.uuid);
  if (!id) return json({ ok: true });
  if (ipUuidBrake(req, id)) return json({ error: 'slow down' }, 429);
  await botTables(env);
  const tag = await presenceTag(env, req, id);
  HELLO_SEEN.delete(id + '|' + tag);   // a /hello right after this must write again
  const p = await env.DB.prepare('SELECT ip FROM presence WHERE uuid = ?1').bind(id).first();
  if (!p || p.ip === tag) {
    await env.DB.batch([
      env.DB.prepare('DELETE FROM users WHERE uuid = ?1').bind(id),
      env.DB.prepare('UPDATE presence SET seen = NULL WHERE uuid = ?1 AND ip = ?2').bind(id, tag),
    ]);
  }
  return json({ ok: true });
}

/** Where a global command shows up. integration_types: 0 = added to a server (the bot), 1 = added to a user's own
 *  account ("Add App" -> "Add to My Apps"; then it works in every server, DMs and group DMs, even where the bot is
 *  not a member). contexts: 0 = a server, 1 = a DM with the bot, 2 = DMs and group DMs between users. */
const PERSONAL = { integration_types: [0, 1], contexts: [0, 1, 2] };
const SERVER_ONLY = { integration_types: [0], contexts: [0] };

/** The global slash commands (registered by the cron whenever this list changes): the personal ones work anywhere
 *  (also as a user-installed app), /fzclient-setup only in servers that added the bot. */
const COMMANDS = [
  {
    name: 'fzclient', type: 1, ...PERSONAL,
    description: 'Show a player\'s FzClient info',
    description_localizations: { ja: 'プレイヤーの FzClient 情報を表示' },
    options: [{
      name: 'ign', type: 3, required: true, min_length: 1, max_length: 16,
      description: 'Minecraft name', description_localizations: { ja: 'Minecraft の名前' },
    }],
  },
  {
    name: 'fzclient-link', type: 1, ...PERSONAL,
    description: 'Link your Discord account to your Minecraft account',
    description_localizations: { ja: 'Discord アカウントを Minecraft アカウントと連携' },
  },
  {
    name: 'fzclient-unlink', type: 1, ...PERSONAL,
    description: 'Unlink your Discord account from your Minecraft account',
    description_localizations: { ja: 'Discord と Minecraft アカウントの連携を解除' },
  },
  {
    name: 'fzclient-version', type: 1, ...PERSONAL,
    description: 'The newest FzClient version and its download',
    description_localizations: { ja: 'FzClient の最新バージョンとダウンロード' },
  },
  {
    name: 'fzclient-help', type: 1, ...PERSONAL,
    description: 'FzClient bot commands and how to link',
    description_localizations: { ja: 'FzClient bot のコマンドと連携のしかた' },
  },
  {
    name: 'fzclient-setup', type: 1, ...SERVER_ONLY, default_member_permissions: '32',   // Manage Server
    description: 'Post new FzClient versions to a channel (no channel = stop)',
    description_localizations: { ja: 'FzClient の新バージョンをお知らせするチャンネル（指定なし = やめる）' },
    options: [{
      name: 'channel', type: 7, required: false, channel_types: [0, 5],
      description: 'Channel for the posts', description_localizations: { ja: 'お知らせを流すチャンネル' },
    }],
  },
];

/** FzClient's own server only (DISCORD_GUILD_ID): registered there as guild commands, so no other server ever
 *  offers them (contexts / integration_types are for global commands only, a guild command lives in that server). */
const HOME_COMMANDS = [
  {
    name: 'fzclient-download', type: 1, default_member_permissions: '32',   // Manage Server
    description: 'Post the FzClient download panel (Windows / Mac buttons)',
    description_localizations: { ja: 'FzClient のダウンロード案内を置く（Windows / Mac ボタン）' },
    options: [{
      name: 'channel', type: 7, required: true, channel_types: [0, 5],
      description: 'Channel for the panel', description_localizations: { ja: '案内を置くチャンネル' },
    }],
  },
  {
    name: 'fzclient-verify', type: 1, default_member_permissions: '32',   // Manage Server
    description: 'Post a "link with FzClient" button (link + role in one go)',
    description_localizations: { ja: 'FzClient 認証ボタンを置く（連携とロールを一度に）' },
    options: [{
      name: 'channel', type: 7, required: true, channel_types: [0, 5],
      description: 'Channel for the button', description_localizations: { ja: 'ボタンを置くチャンネル' },
    }],
  },
  {
    name: 'fzclient-admin-unlink', type: 1, default_member_permissions: '32',   // Manage Server
    description: 'Unlink someone\'s Minecraft account (FzClient server only)',
    description_localizations: { ja: 'だれかの Minecraft 連携を解除（FzClient のサーバー専用）' },
    options: [
      { name: 'user', type: 6, required: false, description: 'Discord member', description_localizations: { ja: 'Discord のメンバー' } },
      { name: 'ign', type: 3, required: false, min_length: 1, max_length: 16, description: 'Minecraft name', description_localizations: { ja: 'Minecraft の名前' } },
    ],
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
    if (m.status === 404) return null;   // not in the server (any more)
    if (m.status !== 200) return undefined;   // Discord busy / down: could not check (undefined, not "no role")
    const has = new Set(((await m.json()).roles || []).map(String));
    const mine = ids.filter(id => has.has(id));
    if (!mine.length) return null;
    const rr = await discordApi(env, 'GET', `/guilds/${g}/roles`);
    if (rr.status !== 200) return undefined;
    // levels stack: the highest level role the player has, and every level role below it in the server's list
    const levels = (await rr.json()).filter(r => ids.includes(String(r.id))).sort((a, b) => (b.position || 0) - (a.position || 0));
    const top = levels.findIndex(r => mine.includes(String(r.id)));
    if (top < 0) return null;
    return levels.slice(top).map(r => String(r.name || '').slice(0, 64)).filter(Boolean).join('\n').slice(0, 900) || null;   // an embed field holds 1024
  } catch {
    return undefined;   // could not check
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

/** Takes the FzClient role back in FzClient's own server -> removed | not_member | off | failed. */
async function removeRole(env, discordId, reason) {
  const g = String(env.DISCORD_GUILD_ID || '').trim(), r = String(env.DISCORD_ROLE_ID || '').trim();
  if (!g || !r || !env.DISCORD_BOT_TOKEN) return 'off';
  try {
    const res = await discordApi(env, 'DELETE', `/guilds/${g}/members/${discordId}/roles/${r}`, undefined, reason || 'FzClient account unlinked');
    if (res.status === 204) return 'removed';
    if (res.status === 404) return 'not_member';
    return 'failed';
  } catch {
    return 'failed';
  }
}

const ERR = () => bi('エラーが起きました。少ししてからもう一度試してね。', 'Something went wrong. Try again in a bit.');
/** The one who used the command: it.member.user in a server, it.user in DMs / group DMs (user-installed app). */
const actor = it => (it.member && it.member.user) || it.user;
/** True in FzClient's own server (DISCORD_GUILD_ID). Only there does the bot use its token on guild endpoints. */
const atHome = (env, it) => { const g = String(env.DISCORD_GUILD_ID || '').trim(); return !!g && it.guild_id === g; };
const HOME_ONLY = () => reply(bi('このコマンドは FzClient のサーバーでだけ使えます。', 'This command only works in the FzClient server.'), true);
/** False when the command came from a server that only has the app through someone's own account (user install,
 *  the bot is not a member there). Older payloads without authorizing_integration_owners count as the bot's. */
const botInServer = it => {
  const o = it.authorizing_integration_owners;
  return !o || typeof o !== 'object' || String(o['0'] || '') === String(it.guild_id || '');
};
const isAdmin = it => {
  const perms = BigInt((it.member && it.member.permissions) || '0');
  return (perms & 0x20n) !== 0n || (perms & 0x8n) !== 0n;   // Manage Server or Administrator
};

/** Answers "thinking..." right away (Discord waits only 3 s) and fills the message in when work() is done:
 *  work() -> {content?, embeds?, components?}. ephemeral = only that person sees it. */
function later(it, ctx, ephemeral, work) {
  ctx.waitUntil((async () => {
    let out;
    try { out = (await work()) || {}; } catch { out = { content: ERR() }; }
    await fetch(`${DISCORD_API}/webhooks/${it.application_id}/${it.token}/messages/@original`, {
      method: 'PATCH', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ content: out.content || '', embeds: out.embeds || [], components: out.components || [], allowed_mentions: { parse: [] } }),
    }).catch(() => {});
  })());
  return json(ephemeral ? { type: 5, data: { flags: 64 } } : { type: 5 });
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
        // presence, not users: only what the player's own proven address said counts (see presenceTag). A player
        // who has not started the game since presence came (no row yet) still shows the old 15-minute flag.
        const u = await env.DB.prepare('SELECT seen FROM presence WHERE uuid = ?1').bind(p.id).first()
          || await env.DB.prepare('SELECT seen FROM users WHERE uuid = ?1').bind(p.id).first();
        const pr = await env.DB.prepare('SELECT first, hidden, level FROM profiles WHERE uuid = ?1').bind(p.id).first();
        if (!pr || !pr.first || pr.hidden) {
          content = bi(`**${p.name}** は FzClient を使っていないか、「FzClient を使っていることを表示」をオフにしています。`, `**${p.name}** does not use FzClient, or has "show that I use FzClient" turned off.`);
        } else {
          const now = Date.now();
          const online = u && u.seen && now - u.seen < ONLINE_MS;
          const t = ms => Math.floor(ms / 1000);
          const fields = [];
          fields.push({ name: bs('使い始めた日', 'Since'), value: pr && pr.first ? `<t:${t(pr.first)}:D>（<t:${t(pr.first)}:R>）` : bs('記録なし', 'not recorded'), inline: true });
          fields.push({ name: bs('状態', 'Status'), value: online ? '🟢 ' + bs('オンライン', 'Online') : '⚫ ' + bs('オフライン', 'Offline') + (u && u.seen ? `\n<t:${t(u.seen)}:R>` : ''), inline: true });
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
  const user = actor(it);
  if (!user || !/^\d{5,25}$/.test(user.id)) return reply(bi('エラーが起きました。', 'Something went wrong.'), true);
  await botTables(env);
  const now = Date.now();
  const linked = await env.DB.prepare('SELECT uuid FROM links WHERE discord_id = ?1').bind(user.id).first();
  let exJ = '', exE = '';
  if (linked && atHome(env, it)) {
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
    return reply(bi('✅ もう連携済みです。' + exJ + '\n別の Minecraft アカウントにつなぎ直したいときは、`/fzclient-unlink` で解除してからもう一度連携してね。',
      'You are already linked.' + exE + '\nTo link another Minecraft account, use `/fzclient-unlink` first and then link again.'), true);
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
  return reply(bi(`FzClient を起動して、チャットに \`/fzlink ${code}\` と入力してね（10分有効・他の人に見せないで）。\nランチャーの上にある Discord ボタンからコードを入れても連携できます。` + exJ,
    `Start FzClient and type \`/fzlink ${code}\` in the chat (valid for 10 minutes, keep it to yourself).\nYou can also enter the code with the Discord button at the top of the launcher.` + exE), true);
}

/** /fzclient-unlink: takes your own link back, and the FzClient role in FzClient's server. */
async function cmdUnlink(env, it) {
  const user = actor(it);
  if (!user || !/^\d{5,25}$/.test(user.id)) return reply(bi('エラーが起きました。', 'Something went wrong.'), true);
  await botTables(env);
  const linked = await env.DB.prepare('SELECT uuid FROM links WHERE discord_id = ?1').bind(user.id).first();
  await env.DB.batch([
    env.DB.prepare('DELETE FROM links WHERE discord_id = ?1').bind(user.id),
    env.DB.prepare('DELETE FROM link_codes WHERE discord_id = ?1').bind(user.id),   // an unused code goes too
  ]);
  if (!linked) return reply(bi('連携しているアカウントはありません。連携するときは `/fzclient-link` を使ってね。', 'You are not linked. Use `/fzclient-link` to link.'), true);
  const role = await removeRole(env, user.id, 'FzClient account unlinked (/fzclient-unlink)');
  let exJ = '', exE = '';
  if (role === 'failed') {
    exJ = '\nロールは外せませんでした（bot のロールの順番や権限をサーバーの管理者に確認してもらってね）。';
    exE = '\nThe role could not be taken off (ask a server admin to check the bot role order and permissions).';
  }
  return reply(bi('🔓 連携を解除しました。もう一度つなぐときは `/fzclient-link` を使ってね。' + exJ,
    'Unlinked. Use `/fzclient-link` to link again.' + exE), true);
}

/** /fzclient-admin-unlink [user] [ign]: Manage Server, FzClient's own server only. Takes back the link of that
 *  Discord member and / or of that Minecraft name (both given = both links), with the FzClient role. */
async function cmdAdminUnlink(env, it, ctx) {
  // checked here too: default_member_permissions is only a default that server admins can change
  if (!atHome(env, it)) return HOME_ONLY();
  if (!isAdmin(it)) return reply(bi('「サーバー管理」の権限がある人だけ使えます。', 'Only members who can manage the server can use this.'), true);
  const opts = it.data.options || [];
  const userOpt = opts.find(o => o.name === 'user');
  const ignOpt = opts.find(o => o.name === 'ign');
  const uid = userOpt ? String(userOpt.value) : '';
  const ign = ignOpt ? String(ignOpt.value || '').trim() : '';
  if (!uid && !ign) return reply(bi('`user` か `ign` のどちらか（両方でも OK）を入れてね。', 'Give a `user`, an `ign`, or both.'), true);
  if (uid && !/^\d{5,25}$/.test(uid)) return reply(bi('そのメンバーは使えません。', 'That member does not work.'), true);
  // the name lookup can take a moment
  return later(it, ctx, true, async () => {
    await botTables(env);
    const notes = [];
    const rows = new Map();   // discord id -> {u: uuid, n: Minecraft name when known}
    if (uid) {
      const l = await env.DB.prepare('SELECT uuid FROM links WHERE discord_id = ?1').bind(uid).first();
      if (l) rows.set(uid, { u: l.uuid, n: '' });
      else notes.push(bi(`<@${uid}> は連携していません。`, `<@${uid}> is not linked.`));
    }
    if (ign) {
      const p = await lookupName(ign);
      if (p === undefined) notes.push(bi(`\`${ign}\` を今は調べられません。少ししてからもう一度試してね。`, `Could not look \`${ign}\` up right now. Try again in a bit.`));
      else if (!p) notes.push(bi(`\`${ign}\` という Minecraft プレイヤーは見つかりませんでした。`, `No Minecraft player called \`${ign}\`.`));
      else {
        const l = await env.DB.prepare('SELECT discord_id FROM links WHERE uuid = ?1').bind(p.id).first();
        if (l) rows.set(String(l.discord_id), { u: p.id, n: p.name });
        else notes.push(bi(`\`${p.name}\` はどの Discord アカウントとも連携していません。`, `\`${p.name}\` is not linked to any Discord account.`));
      }
    }
    const done = [];
    for (const [d, { u, n }] of rows) {
      await env.DB.prepare('DELETE FROM links WHERE discord_id = ?1 AND uuid = ?2').bind(d, u).run();
      const role = await removeRole(env, d, 'FzClient account unlinked by an admin');
      const who = `<@${d}> ↔ \`${n || u}\``;
      done.push(role === 'failed'
        ? bi(`🔓 ${who} の連携を解除しました（ロールは外せませんでした。bot のロールの順番や権限を確認してね）。`, `Unlinked ${who} (the role could not be taken off; check the bot role order and permissions).`)
        : bi(`🔓 ${who} の連携を解除しました。`, `Unlinked ${who}.`));
    }
    return { content: [...done, ...notes].join('\n').slice(0, 1900) };
  });
}

async function cmdSetup(env, it) {
  if (!it.guild_id) return reply(bi('サーバーの中で使ってね。', 'Use this in a server.'), true);
  if (!botInServer(it)) {
    return reply(bi('このサーバーには FzClient bot が入っていません。お知らせを流すには、先に bot をサーバーに追加してね。',
      'The FzClient bot is not in this server. Add the bot to the server first to get the posts.'), true);
  }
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
  const user = actor(it);
  const role = String(env.DISCORD_VERIFY_ROLE_ID || '').trim();
  if (!user || !/^\d{5,25}$/.test(user.id) || !role || !atHome(env, it)) {
    return reply(bi('このサーバーではこのボタンは使えません。', 'This button does not work in this server.'), true);
  }
  if (((it.member && it.member.roles) || []).map(String).includes(role)) return reply(bi('✅ もう認証済みです。', 'You are already verified.'), true);
  const r = await grantRole(env, user.id, role, 'FzClient verify button');
  if (r === 'granted') return reply(bi(`✅ 認証しました！ <@&${role}> を付けました。`, `Verified! You got <@&${role}>.`), true);
  return reply(bi('ロールを付けられませんでした。サーバーの管理者に bot のロールの順番や権限を確認してもらってね。',
    'Could not give the role. Ask a server admin to check the bot role order and permissions.'), true);
}

/** The Windows / Mac / website buttons (always the latest release, so they never go stale). */
function downloadButtons() {
  const dl = `https://github.com/${REPO_SLUG}/releases/latest/download/`;
  return [{ type: 1, components: [
    { type: 2, style: 5, label: 'Windows', emoji: { name: '🪟' }, url: dl + 'FzClient-Launcher-Setup.exe' },
    { type: 2, style: 5, label: 'Mac (Apple Silicon)', emoji: { name: '🍎' }, url: dl + 'FzClient-Launcher-mac-arm64.dmg' },
    { type: 2, style: 5, label: bs('公式サイト', 'Website'), emoji: { name: '🌐' }, url: 'https://yotuki17.github.io/FzClient/' },
  ] }];
}

/** /fzclient-version: the newest release with its news lines and the download buttons, only for that person.
 *  A found answer is kept for 5 minutes (per isolate), so many people asking do not use up GitHub's limit. */
let versionCache = null;   // {at, embed}
function cmdVersion(env, it, ctx) {
  return later(it, ctx, true, async () => {
    if (versionCache && Date.now() - versionCache.at < 5 * 60 * 1000) return { embeds: [versionCache.embed], components: downloadButtons() };
    await botTables(env);
    const rel = await latestRelease(env).catch(() => null);
    const tag = rel ? String(rel.tag_name || '') : '';
    if (!/^v\d+(\.\d+){1,3}$/.test(tag)) {
      return { content: bi('最新バージョンを今は調べられません。少ししてからもう一度試してね。', 'Could not check the newest version right now. Try again in a bit.'), components: downloadButtons() };
    }
    const embed = releaseEmbed(rel, tag, await releaseNews(tag));
    if (!rel.published_at) delete embed.timestamp;   // the fallback lookup does not know the date
    versionCache = { at: Date.now(), embed };
    return { embeds: [embed], components: downloadButtons() };
  });
}

/** /fzclient-help: the commands and how to link, only for that person. */
function cmdHelp(env, it) {
  const app = String(env.DISCORD_CLIENT_ID || '').trim();
  // the user-install link (scope applications.commands only: a user install can not carry the bot scope)
  const add = /^\d{5,25}$/.test(app) ? `https://discord.com/oauth2/authorize?client_id=${app}&integration_type=1&scope=applications.commands` : '';
  const ja = '**コマンド**\n'
    + '`/fzclient ign:<名前>` … そのプレイヤーが FzClient を使い始めた日・オンラインかどうか・レベル\n'
    + '`/fzclient-link` … Discord と Minecraft アカウントを連携するコードを出す\n'
    + '`/fzclient-unlink` … 連携を解除する\n'
    + '`/fzclient-version` … 最新バージョンとダウンロード\n'
    + '`/fzclient-help` … このヘルプ\n'
    + 'サーバー管理の権限がある人向け：`/fzclient-setup`（bot を入れたサーバー）、FzClient のサーバーだけ：`/fzclient-download` `/fzclient-verify` `/fzclient-admin-unlink`\n\n'
    + '**どこでも使う**\n'
    + '　bot のプロフィールの「アプリを追加」から自分のアカウントに追加すると、上の 5 つのコマンドが DM・グループ DM・bot のいないサーバーでも使えます'
    + (add ? `（[ここから追加](${add})）` : '') + '\n\n'
    + '**連携のしかた**\n'
    + '　1. `/fzclient-link` を使う（認証パネルの「FzClient と連携」ボタンでも OK）。あなたにだけ 6 桁のコードが出ます\n'
    + '　2. FzClient のチャットに `/fzlink 123456` のように入力するか、ランチャーの上にある Discord ボタンからコードを入れる\n'
    + '　コードは 10 分有効。FzClient のサーバーでは連携するとロールが付きます。';
  const en = '**Commands**\n'
    + '`/fzclient ign:<name>` … when that player started using FzClient, online or not, their level\n'
    + '`/fzclient-link` … a code to link your Discord and Minecraft accounts\n'
    + '`/fzclient-unlink` … take the link back\n'
    + '`/fzclient-version` … the newest version and its download\n'
    + '`/fzclient-help` … this help\n'
    + 'For members who can manage the server: `/fzclient-setup` (servers with the bot), FzClient server only: `/fzclient-download` `/fzclient-verify` `/fzclient-admin-unlink`\n\n'
    + '**Use it anywhere**\n'
    + '　Add the app to your own account (the bot\'s profile → Add App → Add to My Apps) and the five commands above work in DMs, group DMs and servers without the bot'
    + (add ? ` ([add it here](${add}))` : '') + '\n\n'
    + '**How to link**\n'
    + '　1. Use `/fzclient-link` (or the "Link FzClient" button on the verify panel). A 6-digit code is shown only to you\n'
    + '　2. Type it in the FzClient chat, like `/fzlink 123456`, or use the Discord button at the top of the launcher\n'
    + '　The code is valid for 10 minutes. In the FzClient server, linking gives you the role.';
  return json({ type: 4, data: {
    embeds: [{ title: 'FzClient bot ヘルプ / Help', description: ja + '\n\n───────────────\n\n' + en, color: 0x8b5cf6 }],
    flags: 64, allowed_mentions: { parse: [] },
  } });
}

/** /fzclient-download: posts the download panel (always the latest release, so it never goes stale). */
async function cmdDownloadPanel(env, it) {
  // a guild command of FzClient's server; checked here too in case an old global registration is still shown
  if (!atHome(env, it)) return HOME_ONLY();
  const perms = BigInt((it.member && it.member.permissions) || '0');
  if ((perms & 0x20n) === 0n && (perms & 0x8n) === 0n) return reply(bi('「サーバー管理」の権限がある人だけ使えます。', 'Only members who can manage the server can use this.'), true);
  const opt = (it.data.options || []).find(o => o.name === 'channel');
  const ch = opt ? String(opt.value) : '';
  if (!/^\d{5,25}$/.test(ch)) return reply(bi('チャンネルが正しくありません。', 'That channel does not work.'), true);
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
    components: downloadButtons(),
    allowed_mentions: { parse: [] },
  }).catch(() => null);
  if (!res || res.status !== 200) {
    return reply(bi(`<#${ch}> に書き込めませんでした。bot にそのチャンネルの「チャンネルを見る」「メッセージを送信」「埋め込みリンク」の権限があるか確認してね。`, `Could not post in <#${ch}>. Check that the bot may view the channel, send messages and embed links there.`), true);
  }
  return reply(bi(`<#${ch}> にダウンロード案内を置きました。`, `The download panel is now in <#${ch}>.`), true);
}

/** /fzclient-verify: posts the verify panel (an embed with the Verify and Link buttons) in a channel. */
async function cmdVerifyPanel(env, it) {
  if (!atHome(env, it)) return HOME_ONLY();   // a guild command of FzClient's server (see cmdDownloadPanel)
  const perms = BigInt((it.member && it.member.permissions) || '0');
  if ((perms & 0x20n) === 0n && (perms & 0x8n) === 0n) return reply(bi('「サーバー管理」の権限がある人だけ使えます。', 'Only members who can manage the server can use this.'), true);
  const opt = (it.data.options || []).find(o => o.name === 'channel');
  const ch = opt ? String(opt.value) : '';
  if (!/^\d{5,25}$/.test(ch)) return reply(bi('チャンネルが正しくありません。', 'That channel does not work.'), true);
  const linkRole = String(env.DISCORD_ROLE_ID || '').trim();
  const guestRole = String(env.DISCORD_VERIFY_ROLE_ID || '').trim();
  const linkGets = linkRole ? ` <@&${linkRole}>` : '';   // role mentions in an embed show the name and ping nobody
  const ja = (guestRole ? `**✅ 認証する** … だれでも押すだけで <@&${guestRole}> がもらえて、サーバーのチャンネルが見られるようになります。\n\n` : '')
    + `**🔗 FzClient と連携** … Discord と Minecraft アカウントを連携${linkGets ? 'すると' + linkGets + ' がもらえます' : 'します'}。\n`
    + '　1. ボタンを押す（あなたにだけ 6 桁のコードが表示されます。連携済みの人はロールだけ付きます）\n'
    + '　2. FzClient を起動して、チャットに `/fzlink 123456` のようにコードを入力（ランチャーの上にある Discord ボタンから入れても OK）\n'
    + '　コードは 10 分有効。Microsoft アカウントでログインしている FzClient 1.5.0 以降が必要です。\n'
    + '　連携をやめるときは `/fzclient-unlink`。';
  const en = (guestRole ? `**✅ Verify** … anyone gets <@&${guestRole}> with one press and can see the server channels.\n\n` : '')
    + `**🔗 Link FzClient** … link your Discord and Minecraft accounts${linkGets ? ' to get' + linkGets : ''}.\n`
    + '　1. Press the button (a 6-digit code is shown only to you; already linked? you just get the role)\n'
    + '　2. Start FzClient and type the code in the chat, like `/fzlink 123456` (or use the Discord button at the top of the launcher)\n'
    + '　The code is valid for 10 minutes. Needs FzClient 1.5.0 or newer, signed in with a Microsoft account.\n'
    + '　To take the link back, use `/fzclient-unlink`.';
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
  if (it.type === 4) return json({ type: 8, data: { choices: [] } });   // autocomplete: none of the commands uses it
  if (it.type === 3) {   // a button of an old panel this bot no longer knows
    return reply(bi('このボタンはもう使えません。`/fzclient-help` でコマンドの一覧が見られます。', 'This button no longer works. See `/fzclient-help` for the commands.'), true);
  }
  if (it.type !== 2 || !it.data) {   // anything else Discord may send (modal submit, ...)
    return reply(bi('この操作にはまだ対応していません。`/fzclient-help` でコマンドの一覧が見られます。', 'This is not supported yet. See `/fzclient-help` for the commands.'), true);
  }
  try {
    if (it.data.name === 'fzclient-verify') return await cmdVerifyPanel(env, it);
    if (it.data.name === 'fzclient-download') return await cmdDownloadPanel(env, it);
    if (it.data.name === 'fzclient') return await cmdInfo(env, it, ctx);
    if (it.data.name === 'fzclient-link') return await cmdLink(env, it);
    if (it.data.name === 'fzclient-unlink') return await cmdUnlink(env, it);
    if (it.data.name === 'fzclient-admin-unlink') return await cmdAdminUnlink(env, it, ctx);
    if (it.data.name === 'fzclient-version') return cmdVersion(env, it, ctx);
    if (it.data.name === 'fzclient-help') return cmdHelp(env, it);
    if (it.data.name === 'fzclient-setup') return await cmdSetup(env, it);
  } catch {
    return reply(ERR(), true);
  }
  // a command that was removed (Discord can still show it for a moment) or not handled here yet
  return reply(bi('このコマンドはもう使えないか、まだ準備中です。`/fzclient-help` でコマンドの一覧が見られます。', 'This command is no longer available or not ready yet. See `/fzclient-help` for the commands.'), true);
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
  // this Minecraft account moves away from another Discord account: that one loses the role below
  const old = ((await env.DB.prepare('SELECT discord_id FROM links WHERE uuid = ?1 AND discord_id <> ?2').bind(v.id, row.discord_id).all()).results || [])
    .map(r => String(r.discord_id));
  await env.DB.batch([
    env.DB.prepare('DELETE FROM link_tries WHERE uuid = ?1').bind(v.id),
    env.DB.prepare('DELETE FROM link_codes WHERE code = ?1').bind(code),
    env.DB.prepare('DELETE FROM links WHERE uuid = ?1 AND discord_id <> ?2').bind(v.id, row.discord_id),
    env.DB.prepare('INSERT INTO links (discord_id, uuid, at) VALUES (?1, ?2, ?3) ON CONFLICT(discord_id) DO UPDATE SET uuid = ?2, at = ?3')
      .bind(row.discord_id, v.id, now),
  ]);
  for (const d of old) await removeRole(env, d, 'FzClient account linked to another Discord account');
  return json({ ok: true, role: await grantRole(env, row.discord_id) });
}

/** POST /unlink from the launcher: takes the link of this (proven) Minecraft account back, like /fzclient-unlink. */
async function unlinkFromLauncher(env, body) {
  const v = await verify(env, body.name, body.serverId);
  if (!v.id) return json({ error: 'not verified', status: v.status }, 403);
  await botTables(env);
  const ids = ((await env.DB.prepare('SELECT discord_id FROM links WHERE uuid = ?1').bind(v.id).all()).results || [])
    .map(r => String(r.discord_id));
  if (!ids.length) return json({ ok: true, unlinked: false });
  await env.DB.prepare('DELETE FROM links WHERE uuid = ?1').bind(v.id).run();
  for (const d of ids) await removeRole(env, d, 'FzClient account unlinked (launcher)');
  return json({ ok: true, unlinked: true });
}

/** POST /profile from the game at each start: "using FzClient since" and whether others may see it (proven).
 *  It also remembers the address it came from for the /fzclient online status (see presenceTag). */
async function profileFromGame(env, req, body) {
  const v = await verify(env, body.name, body.serverId);
  if (!v.id) return json({ error: 'not verified', status: v.status }, 403);
  await botTables(env);
  const hidden = body.show === false ? 1 : 0;
  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare('INSERT INTO profiles (uuid, first, hidden) VALUES (?1, ?2, ?3) ON CONFLICT(uuid) DO UPDATE SET first = COALESCE(profiles.first, ?2), hidden = ?3')
      .bind(v.id, now, hidden),
    env.DB.prepare('INSERT INTO presence (uuid, ip, seen) VALUES (?1, ?2, ?3) ON CONFLICT(uuid) DO UPDATE SET ip = ?2, seen = ?3')
      .bind(v.id, await presenceTag(env, req, v.id), hidden ? null : now),
    // proven "I am here" / "forget me" for the in-game logo too (a /bye from a new address would not count)
    hidden ? env.DB.prepare('DELETE FROM users WHERE uuid = ?1').bind(v.id)
      : env.DB.prepare('INSERT INTO users (uuid, seen) VALUES (?1, ?2) ON CONFLICT(uuid) DO UPDATE SET seen = ?2').bind(v.id, now),
  ]);
  // linked: may this player use cosmetics (the game shows the Cosmetics page's notice from it)
  const linked = await isLinked(env, v.id);
  // tester: a level role (tester, admin...) in FzClient's server, or a level set by hand; unlocks tester-only features
  let tester = false;
  if (linked) {
    const pr = await env.DB.prepare('SELECT level FROM profiles WHERE uuid = ?1').bind(v.id).first();
    const lv = await levelFromRoles(env, v.id);
    // Discord could not be asked: no "ok", so the game keeps the token it has and asks again later
    if (lv === undefined && !(pr && pr.level)) return json({ linked, retry: true });
    tester = !!lv || !!(pr && pr.level);
  }
  // tester_token: the same, signed (TESTER_KEY) and tied to this request (serverId), so the game can check it was
  // this server that said so just now (an old answer replayed later does not count)
  const tester_token = tester ? await testerToken(env, v.id, body.serverId) : null;
  return json(tester_token ? { ok: true, linked, tester, tester_token } : { ok: true, linked, tester });
}

/** How long a tester token is good for: the game asks again at each start, so a lost role ends with it. */
const TESTER_TOKEN_MS = 2 * 24 * 60 * 60 * 1000;

/**
 * "fzt1.<uuid without dashes>.<expiry, unix seconds>.<nonce>.<RSA-SHA256 signature, base64>" for a tester, signed
 * with the secret TESTER_KEY (a PKCS#8 RSA private key, base64). The nonce is the serverId of the game's /profile
 * request, so the game accepts only the answer to the request it just made. The game holds the public key and accepts
 * the token only for the account it is playing as, its own nonce and before the expiry. No TESTER_KEY = no token.
 */
async function testerToken(env, uuid, nonce) {
  const secret = env.TESTER_KEY || env['TESTER-KEY'];   // the dashboard secret may be named either way
  if (!secret) return null;
  nonce = String(nonce || '');
  if (!/^[0-9a-f]{1,64}$/.test(nonce)) return null;
  try {
    const der = Uint8Array.from(atob(String(secret).replace(/\s+/g, '')), c => c.charCodeAt(0));
    const key = await crypto.subtle.importKey('pkcs8', der, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign']);
    const body = `fzt1.${String(uuid).replace(/-/g, '').toLowerCase()}.${Math.floor((Date.now() + TESTER_TOKEN_MS) / 1000)}.${nonce}`;
    const sig = new Uint8Array(await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(body)));
    let bin = '';
    for (const b of sig) bin += String.fromCharCode(b);
    return `${body}.${btoa(bin)}`;
  } catch (e) {
    return null;
  }
}

async function stateGet(env, k) {
  const r = await env.DB.prepare('SELECT v FROM bot_state WHERE k = ?1').bind(k).first();
  return r ? r.v : null;
}

async function stateSet(env, k, v) {
  await env.DB.prepare('INSERT INTO bot_state (k, v) VALUES (?1, ?2) ON CONFLICT(k) DO UPDATE SET v = ?2').bind(k, v).run();
}

/** COMMANDS for an app without "User Install" turned on in the Developer Portal: no integration_types / contexts
 *  (the old dm_permission instead), so the bot still works where it was added while the full list is retried. */
const guildInstallOnly = () => COMMANDS.map(c => {
  const { integration_types, contexts, ...rest } = c;
  return contexts && !contexts.includes(1) ? { ...rest, dm_permission: false } : rest;
});
const FALLBACK_RETRY_MS = 15 * 60 * 1000;

/** Registers the slash commands when the lists above (or DISCORD_GUILD_ID) changed since the last time: COMMANDS
 *  globally (one PUT replaces the whole global list, so a command moved to HOME_COMMANDS disappears everywhere
 *  else) and HOME_COMMANDS in FzClient's server only. The outcome (Discord's status and error text, never a secret)
 *  is kept in bot_state 'commands_status' and shown by GET /discord/status. */
async function registerCommands(env) {
  const app = String(env.DISCORD_CLIENT_ID || '').trim();
  if (!app || !env.DISCORD_BOT_TOKEN) { await stateSet(env, 'commands_status', 'missing client id or bot token'); return; }
  const guild = String(env.DISCORD_GUILD_ID || '').trim();
  const homeOk = /^\d{5,25}$/.test(guild);
  const want = await sha1(new TextEncoder().encode(JSON.stringify({ global: COMMANDS, home: HOME_COMMANDS, guild: homeOk ? guild : '' })));
  const have = await stateGet(env, 'commands');
  if (have === want) return;
  // registered without user install a moment ago: the full list is tried again after a while, not every minute
  const fb = /^fallback (\S+) (\d+)$/.exec(have || '');
  if (fb && fb[1] === want && Date.now() - Number(fb[2]) < FALLBACK_RETRY_MS) return;
  const errText = async (res, n = 300) => (await res.text().catch(() => '')).replace(/\s+/g, ' ').slice(0, n);

  // FzClient's own server first: its commands are about to leave the global list
  let homeStatus = 'home skipped (DISCORD_GUILD_ID not set)', homeDone = true;
  if (homeOk) {
    const h = await discordApi(env, 'PUT', `/applications/${app}/guilds/${guild}/commands`, HOME_COMMANDS);
    homeDone = h.status === 200;
    homeStatus = homeDone ? 'home ok' : 'home ' + h.status + ' ' + await errText(h);
  }

  let globalStatus, globalDone = false, fallback = false;
  const res = await discordApi(env, 'PUT', `/applications/${app}/commands`, COMMANDS);
  if (res.status === 200) {
    globalDone = true;
    globalStatus = 'ok';
  } else {
    // the whole error is looked at (one error per command can push the field names past a short cut), and both
    // fields count: Discord may name "contexts" (group DMs need User Install) rather than "integration_types"
    const full = await errText(res, 20000);
    const text = full.slice(0, 300);
    if (res.status === 400 && /integration[_ ]?types?|"contexts"/i.test(full)) {
      // "User Install" is off for this app: register for servers only, so nothing breaks
      const f = await discordApi(env, 'PUT', `/applications/${app}/commands`, guildInstallOnly());
      fallback = f.status === 200;
      globalStatus = '400 user install not enabled in the Developer Portal (Installation > Installation Contexts > User Install); '
        + (fallback ? 'registered for servers only for now' : 'servers-only fallback failed too: ' + f.status + ' ' + await errText(f))
        + ' (Discord: ' + text.slice(0, 160) + ')';
    } else {
      globalStatus = res.status + ' ' + text;
    }
  }

  if (globalDone && homeDone) await stateSet(env, 'commands', want);
  else if (fallback && homeDone) await stateSet(env, 'commands', 'fallback ' + want + ' ' + Date.now());
  await stateSet(env, 'commands_status', globalStatus + ' ' + new Date().toISOString() + ' / ' + homeStatus);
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
  return json({ commands: await stateGet(env, 'commands_status'), announced: await stateGet(env, 'announced'), since_post: await stateGet(env, 'announce_count'), cron: await stateGet(env, 'cron_last'), github: await stateGet(env, 'announce_status') });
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

/** The release post (also the answer of /fzclient-version): the Japanese news list first, the English list under it. */
function releaseEmbed(rel, tag, news) {
  return {
    title: `FzClient ${tag.slice(1)}`,
    url: rel.html_url || `https://github.com/${REPO_SLUG}/releases/tag/${tag}`,
    color: 0x8e5cff,
    description: ((news.length ? news.map(l => '• ' + l.ja).join('\n') : '新しいバージョンが出ました。') + '\nランチャーを開くと自動で更新されます。').slice(0, 1700)
      + '\n\n' + ((news.some(l => l.en) ? news.filter(l => l.en).map(l => '• ' + l.en).join('\n') : 'A new version is out.') + '\nThe launcher updates itself when opened.').slice(0, 1700)
      + '\n\nhttps://yotuki17.github.io/FzClient/',
    timestamp: new Date(rel.published_at || Date.now()).toISOString(),
  };
}

/** A release post goes out for every 5th release only (asked on 2026-12-01). */
const ANNOUNCE_EVERY = 5;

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
  if (last !== tag) {
    // only every ANNOUNCE_EVERY-th release is posted; the others are just remembered (announce_count = releases since the last post)
    const count = (Number(await stateGet(env, 'announce_count')) || 0) + 1;
    if (count < ANNOUNCE_EVERY) {
      await setAll([['announced', tag], ['announce_done', 'all'], ['announce_count', String(count)]]);
      return;
    }
    await setAll([['announced', tag], ['announce_done', '[]'], ['announce_runs', '0'], ['announce_count', '0']]);
  }
  // a server Discord keeps failing for (5xx) is given up on after a dozen runs
  const runs = Number(await stateGet(env, 'announce_runs')) || 0;
  await stateSet(env, 'announce_runs', String(runs + 1));
  if (runs >= 12) { await stateSet(env, 'announce_done', 'all'); return; }
  // which servers already got it: a run may make only so many requests (Workers: 50), the next run goes on
  let done;
  try { done = new Set(JSON.parse((await stateGet(env, 'announce_done')) || '[]')); } catch { done = new Set(); }
  const embed = releaseEmbed(rel, tag, await releaseNews(tag));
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

// ------------------------------------------------------------------ FzClient billiards (lobbies only, 1 vs 1)

// Two FzClient players share one table. Every shot is simulated by the shooter's game, which sends the inputs and
// the table at rest afterwards; the worker only keeps order (seq), whose turn it is and the latest table, so a
// player who comes back (or misses moves) just takes the stored table. A session of its own (not vc_sessions:
// /vc/hello keeps one session per account and would cut off the launcher's voice chat).
const BL_CODE_CHARS = VC_CODE_CHARS;
const BL_CODE = /^[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{4}$/;
const BL_STATE = /^v1;[0-9;:.\-]{1,560}$/;
/** A table as the games send it; the winner field (7th) must be -1, 0 or 1 (a client shows it as a player index). */
const blState = s => typeof s === 'string' && BL_STATE.test(s) && ['-1', '0', '1'].includes(s.split(';')[6]);
const BL_SESSION_MS = 12 * 3600 * 1000;  // a sid works for 12 h after its last use
const BL_TOUCH_MS = 5 * 60 * 1000;       // the session's seen is written at most every 5 min (the inbox asks every 3 min)
const BL_SEEN_MS = 5 * 1000;             // a member's seen in the room at most every 5 s
const BL_ONLINE_MS = 20 * 1000;          // "online" in the room: polled in the last 20 s
const BL_INVITE_MS = 5 * 60 * 1000;      // invites run out after 5 min (the game looks every 3 min)
const BL_TARGET_MS = 15 * 60 * 1000;     // only players whose game said hello in the last 15 min can be invited
const BL_AIM_MS = 3 * 1000;              // the shooter's aim preview is shown for 3 s
const BL_GONE_MS = 90 * 1000;            // a member who stops polling for this long loses (forfeit)
const BL_AWAY_MS = 15 * 60 * 1000;       // ... or this long while away (in a Hypixel game: billiards paused)
const BL_IDLE_MS = 30 * 60 * 1000;       // rooms nobody touched for this long are deleted
const BL_OVER_MS = 10 * 60 * 1000;       // finished matches are kept this long (rematch)
const BL_KEEP = 30;                      // moves kept per room (further back = take the stored table)
const BL_GAP_MS = 300;                   // per player: at most one move every 300 ms
const BL_BODY = 2048, BL_MOVE_BODY = 1024;
const BL_TRIES = 10, BL_TRIES_MS = 10 * 60 * 1000;    // wrong codes per player
const BL_INVITES = 10, BL_INVITES_MS = 10 * 60 * 1000; // invites sent per player
const blTries = new Map();               // uuid -> {n, since}; per worker instance like vcTries
const blInvited = new Map();             // uuid -> {n, since}
const blMoveAt = new Map();              // uuid -> last move time
const blCreateAt = new Map();            // uuid -> last room made (at most one every 2 s)
const blAimAt = new Map();               // uuid -> last aim (at most one a second; the game sends one every 1.5 s)
let blSwept = 0;

let blReady = false;
async function blTables(env) {
  if (blReady) return;
  await env.DB.batch([
    env.DB.prepare('CREATE TABLE IF NOT EXISTS bl_sessions (sid TEXT PRIMARY KEY, uuid TEXT NOT NULL UNIQUE, name TEXT NOT NULL, lname TEXT NOT NULL, seen INTEGER NOT NULL, invites INTEGER NOT NULL DEFAULT 1)'),
    env.DB.prepare('CREATE INDEX IF NOT EXISTS bl_sessions_lname ON bl_sessions (lname)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS bl_rooms (id INTEGER PRIMARY KEY AUTOINCREMENT, code TEXT NOT NULL UNIQUE, host TEXT NOT NULL UNIQUE, host_name TEXT NOT NULL, '
      + 'guest TEXT UNIQUE, guest_name TEXT, status TEXT NOT NULL, round INTEGER NOT NULL DEFAULT 0, seq INTEGER NOT NULL DEFAULT 0, turn INTEGER NOT NULL DEFAULT 1, state TEXT, '
      + 'host_seen INTEGER NOT NULL DEFAULT 0, guest_seen INTEGER NOT NULL DEFAULT 0, host_away INTEGER NOT NULL DEFAULT 0, guest_away INTEGER NOT NULL DEFAULT 0, '
      + 'aim TEXT, aim_at INTEGER NOT NULL DEFAULT 0, result TEXT, created INTEGER NOT NULL, touched INTEGER NOT NULL)'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS bl_moves (room INTEGER NOT NULL, seq INTEGER NOT NULL, side INTEGER NOT NULL, body TEXT NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (room, seq))'),
    env.DB.prepare('CREATE TABLE IF NOT EXISTS bl_invites (to_uuid TEXT NOT NULL, from_uuid TEXT NOT NULL, from_name TEXT NOT NULL, room INTEGER NOT NULL, at INTEGER NOT NULL, PRIMARY KEY (to_uuid, from_uuid))'),
  ]);
  blReady = true;
}

function blCode() {
  let s = '';
  for (const x of crypto.getRandomValues(new Uint8Array(4))) s += BL_CODE_CHARS[x % 32];
  return s;
}

/** Counts one more for this player; true when the limit was already reached (the try is refused). */
function blOver(map, uuid, max, ms, now, count = true) {
  let e = map.get(uuid);
  if (!e || now - e.since > ms) {
    if (map.size > 5000) map.clear();
    e = { n: 0, since: now };
    map.set(uuid, e);
  }
  if (e.n >= max) return true;
  if (count) e.n++;
  return false;
}

async function blAuth(env, body, now) {
  const sid = typeof body.sid === 'string' && VC_SID.test(body.sid) ? body.sid : null;
  if (!sid) return null;
  const s = await env.DB.prepare('SELECT uuid, name, seen, invites FROM bl_sessions WHERE sid = ?1').bind(sid).first();
  if (!s || s.seen < now - BL_SESSION_MS) return null;
  return { sid, uuid: s.uuid, name: s.name, seen: s.seen, invites: s.invites };
}

async function blRoomOf(env, uuid) {
  return env.DB.prepare('SELECT * FROM bl_rooms WHERE host = ?1 OR guest = ?1').bind(uuid).first();
}

/** The room as the caller sees it. state only when asked for (since < 0) or when the moves kept do not reach back. */
function blView(r, uuid, now, since) {
  if (!r) return null;
  const side = r.host === uuid ? 0 : 1;
  const v = {
    id: r.id, code: r.code, side, host: r.host, host_name: r.host_name, guest: r.guest || '', guest_name: r.guest_name || '',
    status: r.status, round: r.round, seq: r.seq, turn: r.turn,
    online: [r.host_seen > now - BL_ONLINE_MS, !!r.guest && r.guest_seen > now - BL_ONLINE_MS],
    away: [!!r.host_away, !!r.guest_away],
    aim: r.aim && r.aim_at > now - BL_AIM_MS && r.status === 'playing' ? r.aim : '',
    result: r.result || '',
  };
  if (r.state && (since < 0 || since < r.seq - BL_KEEP)) v.state = r.state;
  return v;
}

/** Gone too long: the other one wins. The room stays as an open room of the one left (the result says who won). */
function blGone(r, now) {
  const gone = (seen, away) => seen < now - (away ? BL_AWAY_MS : BL_GONE_MS);
  return { host: gone(r.host_seen, r.host_away), guest: !!r.guest && gone(r.guest_seen, r.guest_away) };
}

// The same 'gone' test as blGone, inside the statement: r may be a stale read (the sweep), so a player who polled
// in between is not removed. a / g = the parameter numbers of now - BL_AWAY_MS and now - BL_GONE_MS.
const blHostGone = (a, g) => `(host_seen < CASE WHEN host_away = 1 THEN ?${a} ELSE ?${g} END)`;
const blGuestGone = (a, g) => `(guest_seen < CASE WHEN guest_away = 1 THEN ?${a} ELSE ?${g} END)`;
// moves go only when the room is no longer that match (deleted, or turned back into an open room)
const BL_MOVES_IF_ENDED = "DELETE FROM bl_moves WHERE room = ?1 AND NOT EXISTS (SELECT 1 FROM bl_rooms WHERE id = ?1 AND status = 'playing')";

function blForfeitStmts(env, r, now) {
  const g = blGone(r, now);
  const A = now - BL_AWAY_MS, G = now - BL_GONE_MS;
  if (g.host && (g.guest || !r.guest)) return [
    env.DB.prepare('DELETE FROM bl_rooms WHERE id = ?1 AND host = ?2 AND ' + blHostGone(3, 4) + ' AND (guest IS NULL OR ' + blGuestGone(3, 4) + ')')
      .bind(r.id, r.host, A, G),
    env.DB.prepare('DELETE FROM bl_moves WHERE room = ?1 AND NOT EXISTS (SELECT 1 FROM bl_rooms WHERE id = ?1)').bind(r.id),
  ];
  const result = r.status === 'playing' ? 'w:0:forfeit' : null;
  if (g.guest) return [
    env.DB.prepare("UPDATE bl_rooms SET guest = NULL, guest_name = NULL, guest_seen = 0, guest_away = 0, status = 'open', result = ?3, aim = NULL, touched = ?4 WHERE id = ?1 AND guest = ?2 AND " + blGuestGone(5, 6))
      .bind(r.id, r.guest, result, now, A, G),
    env.DB.prepare(BL_MOVES_IF_ENDED).bind(r.id),
  ];
  if (g.host) return [
    // the guest takes the room over (side 0 from now on, so 'w:0' is them)
    env.DB.prepare("UPDATE bl_rooms SET host = guest, host_name = guest_name, host_seen = guest_seen, host_away = guest_away, guest = NULL, guest_name = NULL, guest_seen = 0, guest_away = 0, status = 'open', result = ?3, aim = NULL, touched = ?4 WHERE id = ?1 AND host = ?2 AND " + blHostGone(5, 6))
      .bind(r.id, r.host, result, now, A, G),
    env.DB.prepare(BL_MOVES_IF_ENDED).bind(r.id),
  ];
  return [];
}

/** Takes this player out of their room. The host leaving an open / finished room deletes it; leaving a match = resigning. */
function blLeaveStmts(env, r, uuid, now) {
  if (!r) return [];
  const host = r.host === uuid;
  const playing = r.status === 'playing';
  if (host && !(playing && r.guest)) return [
    env.DB.prepare('DELETE FROM bl_rooms WHERE id = ?1').bind(r.id),
    env.DB.prepare('DELETE FROM bl_moves WHERE room = ?1').bind(r.id),
    env.DB.prepare('DELETE FROM bl_invites WHERE room = ?1').bind(r.id),
  ];
  const result = playing ? 'w:0:leave' : (r.result || null);
  if (host) return [
    env.DB.prepare("UPDATE bl_rooms SET host = guest, host_name = guest_name, host_seen = guest_seen, host_away = guest_away, guest = NULL, guest_name = NULL, guest_seen = 0, guest_away = 0, status = 'open', result = ?2, aim = NULL, touched = ?3 WHERE id = ?1")
      .bind(r.id, result, now),
    env.DB.prepare('DELETE FROM bl_moves WHERE room = ?1').bind(r.id),
    env.DB.prepare('DELETE FROM bl_invites WHERE room = ?1').bind(r.id),
  ];
  return [
    env.DB.prepare("UPDATE bl_rooms SET guest = NULL, guest_name = NULL, guest_seen = 0, guest_away = 0, status = 'open', result = ?2, aim = NULL, touched = ?3 WHERE id = ?1")
      .bind(r.id, result, now),
    env.DB.prepare('DELETE FROM bl_moves WHERE room = ?1').bind(r.id),
  ];
}

const BL_INVITES_SQL = "SELECT i.from_uuid, i.from_name, i.room, i.at, r.code FROM bl_invites i JOIN bl_rooms r ON r.id = i.room "
  + "WHERE i.to_uuid = ?1 AND i.at > ?2 AND r.status = 'open' AND r.guest IS NULL ORDER BY i.at DESC LIMIT 10";

function blInvitesOut(rows, now) {
  return (rows || []).map(i => ({ from: i.from_uuid, name: i.from_name, room: i.room, code: i.code, age: Math.max(0, now - i.at) }));
}

/** Old sessions, invites, rooms and players who stopped polling are cleared now and then (at most once a minute). */
function blSweep(env, ctx, now, caller = '') {
  if (now - blSwept < 60000) return;
  blSwept = now;
  ctx.waitUntil((async () => {
    const r = await env.DB.prepare('SELECT * FROM bl_rooms WHERE host_seen < ?1 OR (guest IS NOT NULL AND guest_seen < ?1)').bind(now - BL_GONE_MS).all();
    const stmts = [];
    // the caller's own room is left to their request (they are here, their seen is just not written yet)
    for (const room of r.results || []) if (room.host !== caller && room.guest !== caller) stmts.push(...blForfeitStmts(env, room, now));
    stmts.push(
      env.DB.prepare("DELETE FROM bl_rooms WHERE touched < ?1 OR (status = 'over' AND touched < ?2)").bind(now - BL_IDLE_MS, now - BL_OVER_MS),
      env.DB.prepare('DELETE FROM bl_moves WHERE room NOT IN (SELECT id FROM bl_rooms)'),
      env.DB.prepare('DELETE FROM bl_invites WHERE at < ?1 OR room NOT IN (SELECT id FROM bl_rooms)').bind(now - BL_INVITE_MS),
      env.DB.prepare('DELETE FROM bl_sessions WHERE seen < ?1').bind(now - BL_SESSION_MS),
    );
    await env.DB.batch(stmts);
  })().catch(() => {}));
  for (const m of [blTries, blInvited]) for (const [k, v] of m) if (v.since < now - BL_TRIES_MS) m.delete(k);
  for (const m of [blMoveAt, blCreateAt, blAimAt]) for (const [k, v] of m) if (v < now - 60000) m.delete(k);
}

const blNum = (v, lo, hi) => (typeof v === 'number' && Number.isFinite(v) && v >= lo && v <= hi ? v : null);

async function billiards(req, env, ctx, url) {
  if (req.method !== 'POST') return vcErr('bad', 400);
  const raw = await req.text();
  if (new TextEncoder().encode(raw).length > BL_BODY) return vcErr('size', 413);
  let body;
  try { body = JSON.parse(raw); } catch { return vcErr('bad', 400); }
  if (!body || typeof body !== 'object' || Array.isArray(body)) return vcErr('bad', 400);
  await blTables(env);
  const now = Date.now();
  const path = url.pathname;

  if (path === '/bl/hello') {
    const v = await verify(env, body.name, body.serverId);
    if (!v.id) return vcErr('proof', 403);
    if (ipUuidBrake(req, v.id)) return vcErr('limit', 429);
    const name = String(body.name);
    const sid = vcHex(16);
    await env.DB.batch([
      env.DB.prepare('DELETE FROM bl_sessions WHERE uuid = ?1').bind(v.id),
      env.DB.prepare('INSERT INTO bl_sessions (sid, uuid, name, lname, seen, invites) VALUES (?1, ?2, ?3, ?4, ?5, ?6)')
        .bind(sid, v.id, name, name.toLowerCase(), now, body.invites === false || body.invites === 0 ? 0 : 1),
    ]);
    blSweep(env, ctx, now);
    return json({ sid, uuid: v.id, name });
  }

  const me = await blAuth(env, body, now);
  if (!me) return vcErr('auth', 403);
  if (me.seen < now - BL_TOUCH_MS) await env.DB.prepare('UPDATE bl_sessions SET seen = ?2 WHERE sid = ?1').bind(me.sid, now).run();
  blSweep(env, ctx, now, me.uuid);

  if (path === '/bl/settings') {
    const on = body.invites === false || body.invites === 0 ? 0 : 1;
    await env.DB.prepare('UPDATE bl_sessions SET invites = ?2 WHERE sid = ?1').bind(me.sid, on).run();
    return json({ ok: true });
  }

  if (path === '/bl/inbox') {
    const r = await env.DB.prepare(BL_INVITES_SQL).bind(me.uuid, now - BL_INVITE_MS).all();
    const room = await blRoomOf(env, me.uuid);
    return json({ invites: blInvitesOut(r.results, now), room: blView(room, me.uuid, now, 0) });
  }

  if (path === '/bl/create') {
    if (now - (blCreateAt.get(me.uuid) || 0) < 2000) return vcErr('slow', 429);
    blCreateAt.set(me.uuid, now);
    const old = await blRoomOf(env, me.uuid);
    if (old) await env.DB.batch(blLeaveStmts(env, old, me.uuid, now));
    for (let i = 0; i < 6; i++) {
      const r = await env.DB.prepare("INSERT OR IGNORE INTO bl_rooms (code, host, host_name, status, round, seq, turn, host_seen, created, touched) VALUES (?1, ?2, ?3, 'open', 0, 0, 1, ?4, ?4, ?4)")
        .bind(blCode(), me.uuid, me.name, now).run();
      if (r.meta.changes === 1) {
        const room = await blRoomOf(env, me.uuid);
        return json({ code: room.code, room: blView(room, me.uuid, now, -1) });
      }
    }
    return vcErr('busy', 503);   // six codes in a row were taken (practically never)
  }

  if (path === '/bl/join') {
    const code = typeof body.code === 'string' ? body.code.toUpperCase() : '';
    if (blOver(blTries, me.uuid, BL_TRIES, BL_TRIES_MS, now, false)) return vcErr('limit', 429);
    const r = BL_CODE.test(code) ? await env.DB.prepare('SELECT * FROM bl_rooms WHERE code = ?1').bind(code).first() : null;
    if (!r) {
      blOver(blTries, me.uuid, BL_TRIES, BL_TRIES_MS, now);
      return vcErr('none', 404);
    }
    if (r.host === me.uuid) return vcErr('self', 409);
    if (r.guest === me.uuid) return json({ room: blView(r, me.uuid, now, -1) });
    if (r.guest || r.status !== 'open') return vcErr('full', 409);
    const old = await blRoomOf(env, me.uuid);
    if (old) await env.DB.batch(blLeaveStmts(env, old, me.uuid, now));
    const up = await env.DB.prepare("UPDATE bl_rooms SET guest = ?1, guest_name = ?2, guest_seen = ?3, guest_away = 0, touched = ?3, result = NULL WHERE code = ?4 AND guest IS NULL AND host <> ?1 AND status = 'open'")
      .bind(me.uuid, me.name, now, code).run();
    if (up.meta.changes !== 1) return vcErr('full', 409);
    await env.DB.prepare('DELETE FROM bl_invites WHERE to_uuid = ?1 AND room = ?2').bind(me.uuid, r.id).run();
    return json({ room: blView(await blRoomOf(env, me.uuid), me.uuid, now, -1) });
  }

  const room = await blRoomOf(env, me.uuid);

  if (path === '/bl/invite') {
    if (!room || room.host !== me.uuid || room.status !== 'open' || room.guest) return vcErr('room', 409);
    const name = typeof body.name === 'string' && /^[A-Za-z0-9_]{1,16}$/.test(body.name) ? body.name.toLowerCase() : null;
    if (!name) return vcErr('bad', 400);
    if (name === me.name.toLowerCase()) return vcErr('self', 400);
    const t = await env.DB.prepare('SELECT uuid, name, invites, seen FROM bl_sessions WHERE lname = ?1 AND seen > ?2 ORDER BY seen DESC LIMIT 1')
      .bind(name, now - BL_TARGET_MS).first();
    if (!t) return vcErr('offline', 404);
    if (!t.invites) return vcErr('closed', 403);
    if (blOver(blInvited, me.uuid, BL_INVITES, BL_INVITES_MS, now)) return vcErr('limit', 429);
    await env.DB.batch([
      env.DB.prepare('INSERT INTO bl_invites (to_uuid, from_uuid, from_name, room, at) VALUES (?1, ?2, ?3, ?4, ?5) '
        + 'ON CONFLICT (to_uuid, from_uuid) DO UPDATE SET from_name = excluded.from_name, room = excluded.room, at = excluded.at')
        .bind(t.uuid, me.uuid, me.name, room.id, now),
      env.DB.prepare('UPDATE bl_rooms SET result = NULL, touched = ?2 WHERE id = ?1').bind(room.id, now),
    ]);
    return json({ ok: true, name: t.name });
  }

  if (path === '/bl/decline') {
    const from = clean(body.from);
    if (!from) return vcErr('bad', 400);
    // only an invite that was really sent to me can be turned down (the note first, while the invite is still there)
    await env.DB.batch([
      env.DB.prepare("UPDATE bl_rooms SET result = ?2 WHERE host = ?1 AND status = 'open' AND guest IS NULL "
        + 'AND EXISTS (SELECT 1 FROM bl_invites WHERE to_uuid = ?3 AND from_uuid = ?1 AND room = bl_rooms.id)').bind(from, 'declined:' + me.name, me.uuid),
      env.DB.prepare('DELETE FROM bl_invites WHERE to_uuid = ?1 AND from_uuid = ?2').bind(me.uuid, from),
    ]);
    return json({ ok: true });
  }

  if (path === '/bl/poll') {
    const since = Number.isInteger(body.since) ? body.since : -1;
    let r = room;
    if (r) {
      // the caller is here right now: only the other player can be gone
      const f = blForfeitStmts(env, r.host === me.uuid ? { ...r, host_seen: now, host_away: 0 } : { ...r, guest_seen: now, guest_away: 0 }, now);
      if (f.length) {
        await env.DB.batch(f);
        r = await blRoomOf(env, me.uuid);
      }
    }
    const stmts = [env.DB.prepare(BL_INVITES_SQL).bind(me.uuid, now - BL_INVITE_MS)];
    if (r) {
      stmts.push(env.DB.prepare('SELECT seq, side, body FROM bl_moves WHERE room = ?1 AND seq > ?2 ORDER BY seq LIMIT 40').bind(r.id, Math.max(0, since)));
      const side = r.host === me.uuid ? 0 : 1;
      const seen = side === 0 ? r.host_seen : r.guest_seen;
      const away = side === 0 ? r.host_away : r.guest_away;
      // the game only polls while billiards is allowed (a lobby): polling means back, so away is cleared here too
      // (an away sent while leaving the server is otherwise never taken back)
      if (seen < now - BL_SEEN_MS || away) {
        stmts.push(env.DB.prepare(side === 0 ? 'UPDATE bl_rooms SET host_seen = ?2, host_away = 0, touched = ?2 WHERE id = ?1' : 'UPDATE bl_rooms SET guest_seen = ?2, guest_away = 0, touched = ?2 WHERE id = ?1').bind(r.id, now));
        if (side === 0) { r.host_seen = now; r.host_away = 0; } else { r.guest_seen = now; r.guest_away = 0; }
      }
    }
    const out = await env.DB.batch(stmts);
    const moves = r ? (out[1].results || []).map(m => ({ seq: m.seq, side: m.side, body: m.body })) : [];
    return json({ room: blView(r, me.uuid, now, since), moves, invites: blInvitesOut(out[0].results, now) });
  }

  if (!room) return vcErr('gone', 404);
  const side = room.host === me.uuid ? 0 : 1;

  if (path === '/bl/leave') {
    await env.DB.batch(blLeaveStmts(env, room, me.uuid, now));
    return json({ ok: true });
  }

  if (path === '/bl/away') {
    const away = body.away === true || body.away === 1 ? 1 : 0;
    await env.DB.prepare(side === 0 ? 'UPDATE bl_rooms SET host_away = ?2, host_seen = ?3 WHERE id = ?1' : 'UPDATE bl_rooms SET guest_away = ?2, guest_seen = ?3 WHERE id = ?1')
      .bind(room.id, away, now).run();
    return json({ ok: true });
  }

  if (path === '/bl/start') {
    const state = blState(body.state) ? body.state : null;
    if (!state) return vcErr('bad', 400);
    if (!room.guest) return vcErr('alone', 409);
    if (side !== 0 && !(body.rematch && room.status === 'over')) return vcErr('host', 403);
    if (room.status === 'playing') return json({ ok: true, already: true, room: blView(room, me.uuid, now, -1) });
    const r = await env.DB.batch([
      env.DB.prepare("UPDATE bl_rooms SET status = 'playing', round = round + 1, seq = 0, turn = 1, state = ?2, result = NULL, aim = NULL, aim_at = 0, host_away = 0, guest_away = 0, touched = ?3 WHERE id = ?1 AND status <> 'playing' AND guest IS NOT NULL")
        .bind(room.id, state, now),
      env.DB.prepare('DELETE FROM bl_moves WHERE room = ?1').bind(room.id),
    ]);
    return json({ ok: true, already: r[0].meta.changes !== 1, room: blView(await blRoomOf(env, me.uuid), me.uuid, now, -1) });
  }

  if (path === '/bl/move') {
    const text = typeof body.body === 'string' ? body.body : '';
    if (new TextEncoder().encode(text).length > BL_MOVE_BODY) return vcErr('size', 413);
    if (!Number.isInteger(body.seq) || body.seq < 1) return vcErr('bad', 400);
    let m;
    try { m = JSON.parse(text); } catch { return vcErr('bad', 400); }
    if (!m || (m.k !== 's' && m.k !== 'p') || !blState(m.post)) return vcErr('bad', 400);
    const next = m.next;
    if (next !== -1 && next !== 0 && next !== 1) return vcErr('bad', 400);
    if (next === -1 && m.w !== 0 && m.w !== 1) return vcErr('bad', 400);
    if (now - (blMoveAt.get(me.uuid) || 0) < BL_GAP_MS) return vcErr('slow', 429);
    blMoveAt.set(me.uuid, now);
    const over = next === -1;
    const r = await env.DB.batch([
      env.DB.prepare("UPDATE bl_rooms SET seq = ?2, turn = ?3, state = ?4, status = ?5, result = ?6, aim = NULL, touched = ?7 WHERE id = ?1 AND seq = ?8 AND status = 'playing' AND turn = ?9")
        .bind(room.id, body.seq, over ? side : next, m.post, over ? 'over' : 'playing', over ? 'w:' + m.w + ':win' : null, now, body.seq - 1, side),
      env.DB.prepare('INSERT OR IGNORE INTO bl_moves (room, seq, side, body, at) SELECT ?1, ?2, ?3, ?4, ?5 WHERE (SELECT seq FROM bl_rooms WHERE id = ?1) = ?2')
        .bind(room.id, body.seq, side, text, now),
      env.DB.prepare('DELETE FROM bl_moves WHERE room = ?1 AND seq <= ?2').bind(room.id, body.seq - BL_KEEP),
    ]);
    if (r[0].meta.changes !== 1) {
      const now2 = await blRoomOf(env, me.uuid);
      return json({ error: 'seq', seq: now2 ? now2.seq : 0, turn: now2 ? now2.turn : 0, status: now2 ? now2.status : '' }, 409);
    }
    return json({ ok: true, seq: body.seq });
  }

  if (path === '/bl/aim') {
    let aim = null;
    if (!body.clear) {
      const dx = blNum(body.dx, -1.001, 1.001), dz = blNum(body.dz, -1.001, 1.001), p = blNum(body.p, 0, 1);
      if (dx === null || dz === null || p === null) return vcErr('bad', 400);
      if (now - (blAimAt.get(me.uuid) || 0) < 1000) return json({ ok: false });
      blAimAt.set(me.uuid, now);
      aim = dx.toFixed(3) + ',' + dz.toFixed(3) + ',' + p.toFixed(2);
    }
    const r = await env.DB.prepare("UPDATE bl_rooms SET aim = ?2, aim_at = ?3 WHERE id = ?1 AND status = 'playing' AND turn = ?4")
      .bind(room.id, aim, now, side).run();
    return json({ ok: r.meta.changes === 1 });
  }

  if (path === '/bl/resign') {
    if (room.status !== 'playing') return vcErr('state', 409);
    await env.DB.prepare("UPDATE bl_rooms SET status = 'over', result = ?2, aim = NULL, touched = ?3 WHERE id = ?1 AND status = 'playing'")
      .bind(room.id, 'w:' + (1 - side) + ':resign', now).run();
    return json({ ok: true });
  }

  return vcErr('bad', 404);
}

export default {
  async scheduled(event, env, ctx) {
    await botTables(env);
    await stateSet(env, 'cron_last', new Date().toISOString());
    ctx.waitUntil(registerCommands(env).catch(() => {}));
    ctx.waitUntil(announceRelease(env).catch(() => {}));
  },

  async fetch(req, env, ctx) {
    try {
      return await route(req, env, ctx);
    } catch (e) {
      console.error(e);
      return json({ error: 'server' }, 500);
    }
  },
};

/** The request router (fetch above wraps it so an unexpected error is a JSON 500, not a bare exception). */
async function route(req, env, ctx) {
    const url = new URL(req.url);
    if (url.pathname === '/discord/interactions') { registerSoon(env, ctx); return discordInteractions(req, env, ctx); }
    if (url.pathname === '/discord/status') return botStatus(env, ctx);
    if (url.pathname.startsWith('/cf/')) return curseforge(req, env, ctx, url);
    if (url.pathname.startsWith('/cos/')) return cosmetics(req, env, url);
    if (url.pathname.startsWith('/hl/')) return heightLimits(req, env, url);
    if (url.pathname.startsWith('/dvc/')) return discordVc(req, env, url);
    if (url.pathname.startsWith('/dn/')) return denicks(req, env, ctx, url);
    if (url.pathname.startsWith('/vc/')) return voiceChat(req, env, ctx, url);
    if (url.pathname.startsWith('/bl/')) return billiards(req, env, ctx, url);
    if (req.method !== 'POST') return new Response('FzClient users', { status: 200 });
    let body;
    try {
      body = await req.json();
    } catch {
      return json({ error: 'bad json' }, 400);
    }
    const now = Date.now();

    if (url.pathname === '/preset/put') return presetPut(env, req, body);
    if (url.pathname === '/preset/get') return presetGet(env, body);

    if (url.pathname === '/hello') return helloFromGame(env, req, body);
    if (url.pathname === '/bye') return byeFromGame(env, req, body);
    if (url.pathname === '/link') return linkFromGame(env, body);
    if (url.pathname === '/unlink') return unlinkFromLauncher(env, body);
    if (url.pathname === '/profile') return profileFromGame(env, req, body);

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
}
