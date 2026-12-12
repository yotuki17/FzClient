'use strict';
// FzClient VC: voice chat between FzClient users in rooms. The server (worker /vc/) only knows the rooms, the
// join requests and passes the WebRTC offers / answers along; the voice itself goes straight between the players
// (renderer/voice/voice.js, a hidden window of the launcher). This side keeps the room state in step with the
// server by asking it now and then (no socket: the worker has none), and tells main.js when anything changes.
//
// Who someone is: the launcher proves the account with a Mojang session "join" once (like discordlink.js); the
// server answers with a session id that every later call carries.
const crypto = require('crypto');
const { EventEmitter } = require('events');
const { net } = require('electron');

const SERVER = 'https://fzclient-users.fuzuki-yozakura.workers.dev';
// asked every second only for a while after something changed (offers on their way), else every 5 s: each ask
// is a request to the server, which has a daily limit shared with everything else
const FAST = 1000, SLOW = 5000, HOT_MS = 10000;
const TIMEOUT = 10000;            // one request to the server / Mojang at most
const STALE = 'VC: stale';        // an answer for a VC that was turned off / another account: dropped quietly
const CODE = /^[A-HJ-NP-Z2-9]{6}$/;

const ERRORS = {
  full: '部屋がいっぱいです（8 人まで）',
  gone: 'その部屋はもうありません',
  notowner: '部屋主だけができる操作です',
  limit: '少し待ってからもう一度試してください',
  bad: '入力が正しくありません',
  proof: 'アカウントを確認できませんでした（もう一度ログインしてください）',
  inroom: '先に今の部屋から出てください',
  banned: 'この部屋からは退出させられたので戻れません',
  busy: '混んでいます。少し待ってからもう一度試してください',
  server: 'サーバーでエラーが出ました。少し待ってからもう一度試してください',
};

class VcClient extends EventEmitter {
  /** account(): resolves to a Microsoft account with a fresh accessToken (main.js msaAccount). */
  constructor({ account, log }) {
    super();
    this.account = account;
    this.log = log || (() => {});
    this.sid = null;
    this.sidFor = null;   // the account uuid the session is for
    this.enabled = false;
    this.me = null;
    this.room = null;
    this.requests = [];
    this.request = null;
    this.rooms = null;
    this.error = '';
    this.busy = false;
    this.timer = null;
    this.hotUntil = 0;
    this.polling = false;
    this.gen = 0;   // bumped when VC is turned off / the account changes: answers for the old one are dropped
    this.seq = 0;   // bumped by every action: a poll that started before it is out of date (its room / request)
  }

  state() {
    return {
      enabled: this.enabled, me: this.me, room: this.room, requests: this.requests, request: this.request,
      rooms: this.rooms, error: this.error, busy: this.busy,
    };
  }

  changed() { this.emit('state', this.state()); }

  // ---------------------------------------------------------------- server

  async post(path, body) {
    const res = await net.fetch(SERVER + path, {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
      signal: AbortSignal.timeout(TIMEOUT),   // a hung request must not stop the polling for good
    });
    let r;
    try { r = await res.json(); } catch { throw new Error('VC サーバーに接続できませんでした（HTTP ' + res.status + '）'); }
    return r || {};
  }

  /** The session id for the selected account (a Mojang join + /vc/hello the first time). */
  async session(gen = this.gen) {
    const acc = await this.account();
    if (gen !== this.gen) throw new Error(STALE);
    if (this.sid && this.sidFor === acc.uuid) return this.sid;
    const serverId = crypto.randomBytes(16).toString('hex');
    const join = await net.fetch('https://sessionserver.mojang.com/session/minecraft/join', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ accessToken: acc.accessToken, selectedProfile: String(acc.uuid).replace(/-/g, ''), serverId }),
      signal: AbortSignal.timeout(TIMEOUT),
    });
    if (join.status !== 204 && !join.ok) throw new Error(ERRORS.proof);
    const r = await this.post('/vc/hello', { name: acc.name, serverId });
    if (!r.sid) throw new Error(ERRORS[r.error] || ERRORS.proof);
    // VC turned off / another account picked meanwhile: this session is for what is gone (the caller drops it)
    if (gen !== this.gen) throw new Error(STALE);
    this.sid = r.sid;
    this.sidFor = acc.uuid;
    this.me = { uuid: r.uuid, name: r.name };
    return this.sid;
  }

  /** A call with the session; an expired session is made again once. Throws with a message for people. */
  async call(path, body = {}) {
    // the VC / account this call is for: a retry after an expired session must not run for a newer one
    const gen = this.gen;
    for (let i = 0; i < 2; i++) {
      const sid = await this.session(gen);
      const r = await this.post(path, { ...body, sid });
      if (gen !== this.gen && r.error) throw new Error(STALE);
      if (r.error === 'auth' && i === 0) { if (this.sid === sid) this.sid = null; continue; }
      if (r.error) throw new Error(ERRORS[r.error] || ('VC: ' + r.error));
      Object.defineProperty(r, 'sid', { value: sid });   // which session it was (to leave a room that came too late)
      return r;
    }
    throw new Error(ERRORS.proof);
  }

  // ---------------------------------------------------------------- on / off

  setEnabled(on) {
    on = !!on;
    if (on === this.enabled) return;
    this.enabled = on;
    this.gen++;
    if (!on) {
      // out of the room first (the others see it at once), then forget everything
      if (this.room && this.sid) this.post('/vc/leave', { sid: this.sid }).catch(() => {});
      else if (this.request && this.sid) this.post('/vc/cancel', { sid: this.sid }).catch(() => {});
      this.clear();
    } else {
      this.error = '';   // nothing asked yet: the server is asked when the list is shown or a room is made
    }
    this.changed();
  }

  /** Another account was picked: the session and the room were the old account's. */
  accountChanged() {
    // always a new gen, even with no session yet: a first hello / action may be on its way for the old account
    const had = !!this.sid;
    if (had && (this.room || this.request)) this.post(this.room ? '/vc/leave' : '/vc/cancel', { sid: this.sid }).catch(() => {});
    this.gen++;
    this.clear();
    this.sid = null;
    this.sidFor = null;
    if (this.enabled && had) this.hot();
    this.changed();
  }

  clear() {
    clearTimeout(this.timer);
    this.timer = null;
    this.setRoom(null);
    this.requests = [];
    this.request = null;
    this.rooms = null;
    this.busy = false;
  }

  setRoom(room) {
    const before = this.room ? this.room.id : null;
    this.room = room;
    if (!room && this.errorFrom === 'voice') { this.error = ''; this.errorFrom = ''; }   // the microphone is closed now
    if ((room ? room.id : null) !== before) this.emit('room', room);
    else if (room) this.emit('members', room);
  }

  // ---------------------------------------------------------------- asking the server

  /** Ask often for a while (something just changed: members come and go, offers are on their way). */
  hot() {
    this.hotUntil = Date.now() + HOT_MS;
    this.schedule(0);
  }

  schedule(ms) {
    clearTimeout(this.timer);
    this.timer = null;
    if (!this.enabled) return;
    // nothing to keep in step: no room and no request waiting (the list is asked for when it is shown)
    if (ms !== 0 && !this.room && !this.request) return;
    this.timer = setTimeout(() => this.poll(), ms);
  }

  async poll() {
    if (!this.enabled) return;
    if (this.polling) { this.pollAgain = true; return; }   // asked again right after the one on its way
    this.polling = true;
    this.pollAgain = false;
    const gen = this.gen, seq = this.seq;
    let next = Date.now() < this.hotUntil ? FAST : SLOW;
    try {
      const r = await this.call('/vc/poll');
      if (gen === this.gen) {
        this.apply(r, seq !== this.seq);
        if (r.signals && r.signals.length) { this.hotUntil = Date.now() + HOT_MS; next = FAST; }
        if (this.error && this.errorFrom !== 'voice') { this.error = ''; this.errorFrom = ''; this.changed(); }
      }
    } catch (e) {
      if (gen === this.gen) {
        this.log('[vc] poll: ' + e.message);
        if (this.error !== e.message) { this.error = e.message; this.errorFrom = 'poll'; this.changed(); }
        next = SLOW * 2;   // offline: keep the room shown, try again a little later
      }
    } finally {
      this.polling = false;
    }
    // also after a gen change (VC turned off and on, another account): the new one needs its polls too
    if (this.pollAgain || gen !== this.gen) this.schedule(0);
    else this.schedule(next);
  }

  /** stale: an action happened while this poll was on its way: only its signals count (the server gave them once). */
  apply(r, stale) {
    if (r.me) this.me = r.me;
    if (stale) {
      if (this.room && r.room && r.room.id === this.room.id) for (const s of r.signals || []) this.emit('signal', s);
      this.hotUntil = Date.now() + HOT_MS;
      return;
    }
    const prevReq = new Set(this.requests.map(q => q.uuid));
    const prevRequest = this.request;
    const prevRoom = this.room;
    const room = r.room || null;
    const members = room ? room.members.map(m => m.uuid).join() : '';
    const changed = JSON.stringify([room, r.requests, r.request]) !== JSON.stringify([this.room, this.requests, this.request]);
    this.requests = Array.isArray(r.requests) ? r.requests : [];
    this.request = r.request || null;
    if (room && prevRoom && prevRoom.id === room.id && prevRoom.members.map(m => m.uuid).join() !== members) this.hotUntil = Date.now() + HOT_MS;
    this.setRoom(room);
    for (const q of this.requests) if (!prevReq.has(q.uuid)) this.emit('requested', q);
    if (prevRequest && prevRequest.status === 'pending') {
      if (room && room.id === prevRequest.room) this.emit('approved', room);
      else if (this.request && this.request.status === 'denied') this.emit('denied', prevRequest);
    }
    if (prevRoom && !room) this.emit('closed', prevRoom);   // (leaving yourself clears the room first: not this)
    for (const s of r.signals || []) this.emit('signal', s);
    if (changed) this.changed();
  }

  // ---------------------------------------------------------------- what the player does

  /** Runs one action with "busy" shown and its error kept in the state. */
  async act(fn) {
    if (!this.enabled) throw new Error('VC がオフです');
    const gen = this.gen;
    this.busy = true;
    this.error = '';
    this.errorFrom = '';
    this.changed();
    try {
      const r = await fn(gen);
      this.seq++;
      if (gen === this.gen) this.hot();
      return r;
    } catch (e) {
      if (gen === this.gen) this.error = e.message;
      if (e.message === STALE) return null;   // dropped on purpose: nothing to say
      throw e;
    } finally {
      if (gen === this.gen) { this.busy = false; this.changed(); }
    }
  }

  create(title, isPublic) {
    title = String(title || '').trim().slice(0, 32);
    if (!title) return Promise.reject(new Error('部屋の名前を入れてください'));
    return this.act(async gen => {
      const r = await this.call('/vc/create', { title, public: !!isPublic });
      if (this.late(gen, r, '/vc/leave')) return null;
      this.request = null;
      this.setRoom(r.room);
      return r.room;
    });
  }

  join(code) {
    code = String(code || '').trim().toUpperCase();
    if (!CODE.test(code)) return Promise.reject(new Error('コードは 6 文字です'));
    return this.act(async gen => {
      const r = await this.call('/vc/join', { code });
      if (this.late(gen, r, '/vc/leave')) return null;
      this.request = null;
      this.setRoom(r.room);
      return r.room;
    });
  }

  ask(roomId) {
    return this.act(async gen => {
      const r = await this.call('/vc/request', { room: String(roomId) });
      if (this.late(gen, r, r.room ? '/vc/leave' : '/vc/cancel')) return null;
      if (r.room) this.setRoom(r.room);
      else {
        const listed = (this.rooms || []).find(x => x.id === String(roomId));
        this.request = { room: String(roomId), title: listed ? listed.title : '', status: 'pending' };
      }
      return r;
    });
  }

  /** An answer that came after VC was turned off / the account changed: undone on the server, not shown. */
  late(gen, r, undo) {
    if (gen === this.gen) return false;
    if (r && r.sid) this.post(undo, { sid: r.sid }).catch(() => {});
    return true;
  }

  cancel() { return this.act(async () => { await this.call('/vc/cancel'); this.request = null; }); }

  answer(uuid, ok) {
    return this.act(async () => {
      await this.call('/vc/answer', { uuid: String(uuid), ok: !!ok });
      this.requests = this.requests.filter(q => q.uuid !== uuid);
    });
  }

  kick(uuid) { return this.act(() => this.call('/vc/kick', { uuid: String(uuid) })); }

  leave() {
    return this.act(async () => {
      await this.call('/vc/leave');
      this.setRoom(null);
    });
  }

  /** The public rooms (asked when the list is shown or refreshed). */
  async listRooms() {
    if (!this.enabled) return [];
    const gen = this.gen;
    try {
      const r = await this.call('/vc/rooms');
      if (gen !== this.gen) return [];
      this.rooms = Array.isArray(r.rooms) ? r.rooms : [];
      this.changed();
      // a list shown also says where we stand (a request answered meanwhile)
      if (!this.room && !this.polling) this.schedule(0);
    } catch (e) {
      if (gen === this.gen) { this.error = e.message; this.changed(); }
    }
    return this.rooms || [];
  }

  /** A problem of the voice window (the microphone): shown until it opens or the room ends. */
  voiceError(text) {
    if (!text && this.errorFrom !== 'voice') return;   // (cleared: only its own)
    this.error = text;
    this.errorFrom = text ? 'voice' : '';
    this.changed();
  }

  /** An offer / answer / bye for one member (from the voice window). */
  signal(to, kind, body) {
    if (!this.room || !this.sid) return;
    this.call('/vc/signal', { to: String(to), kind: String(kind), body: String(body || '') })
      .catch(e => this.log('[vc] signal: ' + e.message));
    this.hotUntil = Date.now() + HOT_MS;
  }
}

module.exports = { VcClient, CODE };
