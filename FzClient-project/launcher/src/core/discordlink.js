'use strict';
// Links the selected Microsoft account to a Discord account, the same way /fzlink does in the game
// (mod: integration/DiscordLink.java): the code comes from the FzClient bot's /fzclient-link, the launcher proves
// it is this account with a Mojang session "join", and the server checks that join and links the two.
const crypto = require('crypto');
const { net } = require('electron');

const SERVER = 'https://fzclient-users.fuzuki-yozakura.workers.dev';

/** acc: a Microsoft account with a fresh accessToken. Resolves to the server's answer: { ok, role } or { error }. */
async function link(acc, code) {
  code = String(code || '').trim();
  if (!/^\d{6}$/.test(code)) return { error: 'bad code' };
  const serverId = crypto.randomBytes(16).toString('hex');
  const join = await net.fetch('https://sessionserver.mojang.com/session/minecraft/join', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ accessToken: acc.accessToken, selectedProfile: String(acc.uuid).replace(/-/g, ''), serverId }),
  });
  if (join.status !== 204 && !join.ok) return { error: 'join failed', status: join.status };
  const res = await net.fetch(SERVER + '/link', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: acc.name, serverId, code }),
  });
  try { return await res.json(); } catch { return { error: 'HTTP ' + res.status }; }
}

/** A Mojang session "join" with a fresh serverId, then POST {name, serverId} to the server, which checks that join. */
async function proven(acc, path) {
  const serverId = crypto.randomBytes(16).toString('hex');
  const join = await net.fetch('https://sessionserver.mojang.com/session/minecraft/join', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ accessToken: acc.accessToken, selectedProfile: String(acc.uuid).replace(/-/g, ''), serverId }),
  });
  if (join.status !== 204 && !join.ok) return { error: 'join failed', status: join.status };
  const res = await net.fetch(SERVER + path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: acc.name, serverId }),
  });
  try { return await res.json(); } catch { return { error: 'HTTP ' + res.status }; }
}

/** Whether this account is linked now (the server's /cos/linked). Resolves to { linked } or { error }. */
async function status(acc) {
  const r = await proven(acc, '/cos/linked');
  return typeof r.linked === 'boolean' ? { linked: r.linked } : { error: r.error || 'bad answer' };
}

/** Takes this account's link back (the server's /unlink, like /fzclient-unlink). Resolves to { ok, unlinked } or { error }. */
function unlink(acc) {
  return proven(acc, '/unlink');
}

module.exports = { link, status, unlink };
