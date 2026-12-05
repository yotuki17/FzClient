'use strict';
// FzClient VC: the voice itself. A hidden window of the launcher (main.js voiceWindow) with one WebRTC connection
// to every other member of the room (at most 7). The member with the smaller uuid makes the offer, so two never
// offer at once. Offers and answers carry all their ICE candidates (gathered first), which keeps the number of
// messages through the server small: one offer and one answer per pair.
//
// Sound: the microphone goes out only while "sending" (push-to-talk held, or the voice is louder than the
// threshold, and not muted). What comes in goes through Web Audio, so each person has a volume up to 200 % and a
// mute of their own, and all of it plays on the speaker picked.

const ICE = [{ urls: 'stun:stun.cloudflare.com:3478' }, { urls: 'stun:stun.l.google.com:19302' }];
const RETRIES = 3;

let me = null;
let cfg = { mode: 'voice', mic: '', speaker: '', threshold: 30, muted: false, ptt: false, volumes: {}, mutes: {}, noise: 'ai', echo: true, agc: true, autoSens: true };
// 48 kHz: what the noise suppressor (RNNoise) works at
const ctx = new AudioContext({ sampleRate: 48000 });
let mic = null;        // { stream, src, gate (0 / 1), dest, track (sent), analyser, open }
let micWant = '';      // the device the open microphone is for
let micOpening = null;
let micFailed = false;
const NOISE_ID = '@sapphi-red/web-noise-suppressor/rnnoise';   // the worklet's processor (vendor/rnnoise-worklet.js)
let noiseLoad = null;      // Promise<ArrayBuffer | null>: the wasm, once the worklet is added (null: not available)

/** Loads the noise suppressor once (null when it can not run here: then the microphone goes without it). */
function loadNoise() {
  if (!noiseLoad) {
    noiseLoad = (async () => {
      // WebAssembly SIMD (a tiny module that uses it): the faster build when there is
      const simd = WebAssembly.validate(new Uint8Array([0, 97, 115, 109, 1, 0, 0, 0, 1, 5, 1, 96, 0, 1, 123, 3, 2, 1, 0, 10, 10, 1, 8, 0, 65, 0, 253, 15, 253, 98, 11]));
      const f = await fzv.noiseFiles(simd);
      if (!f || !f.worklet || !f.wasm) return null;
      const url = URL.createObjectURL(new Blob([f.worklet], { type: 'text/javascript' }));
      try { await ctx.audioWorklet.addModule(url); } finally { URL.revokeObjectURL(url); }
      const b = f.wasm;
      return b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength);
    })().catch(e => { console.warn('noise suppressor:', e); return null; });
  }
  return noiseLoad;
}

/** What the open microphone has to match: the device and noise suppression on / off. */
function micKey() { return [cfg.mic, cfg.noise, !!cfg.echo, !!cfg.agc].join('|'); }
let offerNo = 0;           // every offer has its number; the answer carries it back (a late answer never fits a newer one)
let wanted = new Set();    // the other members now (the microphone is only open while there is someone)
let testing = false;       // the launcher's mic test: the microphone is open, nothing is sent (also in a room), you hear yourself
/** The microphone is needed: someone to talk to, or the test. */
function needMic() { return wanted.size > 0 || testing; }
const peers = new Map();   // uuid -> { pc, offerer, state, tries, gain, analyser, el, timer }

// ---------------------------------------------------------------- microphone

/** The microphone for cfg.mic (null when it can not be opened or is no longer needed). Never rejects. */
function openMic() {
  if (mic && micWant === micKey()) return Promise.resolve(mic);
  if (!micOpening) {
    const key = micKey();
    micOpening = openMicNow(cfg.mic, { noise: cfg.noise, echo: !!cfg.echo, agc: !!cfg.agc }, key).then(m => {
      micOpening = null;
      if (key !== micKey() && needMic()) return openMic();   // another one was picked (or noise switched) meanwhile
      return m;
    });
  }
  return micOpening;
}

async function openMicNow(want, a, key) {
  try {
    // AI: the browser's own (weaker) suppressor is off then (the two together make the voice sound thin);
    // if the AI one can not run here, the browser's is used instead
    const wasm = a.noise === 'ai' ? await loadNoise() : null;
    const ns = a.noise === 'standard' || (a.noise === 'ai' && !wasm);
    let stream;
    try {
      stream = await navigator.mediaDevices.getUserMedia({
        audio: { deviceId: want ? { exact: want } : undefined, echoCancellation: a.echo, noiseSuppression: ns, autoGainControl: a.agc },
        video: false,
      });
    } catch (e) {
      if (want) {
        // the microphone picked is gone (unplugged): the default one
        stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: a.echo, noiseSuppression: ns, autoGainControl: a.agc } });
      } else {
        throw e;
      }
    }
    if (!needMic()) { stream.getTracks().forEach(tr => tr.stop()); return null; }   // everyone left meanwhile
    // microphone -> level (always, "voice" mode has to hear you first) and -> gate -> the track that is sent.
    // The gate is a volume of 0 or 1: switching the track itself off would silence the level too.
    const src = ctx.createMediaStreamSource(stream);
    // microphone -> noise suppressor (one channel) -> the rest
    let denoise = null, input = src;
    if (wasm) {
      try {
        denoise = new AudioWorkletNode(ctx, NOISE_ID, {
          channelCount: 1, channelCountMode: 'explicit', channelInterpretation: 'speakers',
          processorOptions: { maxChannels: 1, wasmBinary: wasm },
        });
        src.connect(denoise);
        input = denoise;
      } catch (e) {
        console.warn('noise suppressor:', e);
        denoise = null;
      }
    }
    const analyser = ctx.createAnalyser();
    analyser.fftSize = 512;
    const gate = ctx.createGain();
    gate.gain.value = 0;
    const dest = ctx.createMediaStreamDestination();
    input.connect(analyser);
    input.connect(gate).connect(dest);
    // the mic test: your own voice on the speaker, exactly as the others would hear it (opens with the same gate)
    const monitor = ctx.createGain();
    monitor.gain.value = 0;
    input.connect(monitor).connect(ctx.destination);
    const track = dest.stream.getAudioTracks()[0];
    const old = mic;
    mic = { stream, src, denoise, gate, monitor, dest, track, analyser, open: false, hear: false };
    micWant = key;
    for (const p of peers.values()) {
      const tr = audioTransceiver(p.pc);
      if (tr) tr.sender.replaceTrack(track).catch(() => {});
    }
    if (old) dropMic(old);
    if (micFailed) { micFailed = false; fzv.error(''); }
    return mic;
  } catch (e) {
    micFailed = true;
    fzv.error('マイクを使えません: ' + (e.message || e.name));
    return null;
  }
}

/** The audio line both sides agreed on (or the one that will be offered). */
function audioTransceiver(pc) {
  const all = pc.getTransceivers();
  return all.find(t => t.mid != null) || all[0] || null;
}

function dropMic(m) {
  try { m.src.disconnect(); m.gate.disconnect(); m.monitor.disconnect(); } catch { /* gone */ }
  if (m.denoise) { try { m.denoise.disconnect(); m.denoise.port.postMessage('destroy'); } catch { /* gone */ } }
  m.stream.getTracks().forEach(tr => tr.stop());
  m.track.stop();
}

function closeMic() {
  if (!mic) return;
  dropMic(mic);
  mic = null;
  micWant = '';
}

/** 0..100 from an analyser (RMS, scaled so speaking normally is around 30-60). */
function levelOf(analyser) {
  const buf = new Float32Array(analyser.fftSize);
  analyser.getFloatTimeDomainData(buf);
  let sum = 0;
  for (const v of buf) sum += v * v;
  const rms = Math.sqrt(sum / buf.length);
  return Math.max(0, Math.min(100, Math.round(Math.sqrt(rms) * 160)));
}

// ---------------------------------------------------------------- connections

function peerState() {
  const out = {};
  for (const [uuid, p] of peers) out[uuid] = p.state;
  fzv.peerState(out);
}

function setState(p, state) {
  if (p.state === state) return;
  p.state = state;
  peerState();
}

function gathered(pc) {
  if (pc.iceGatheringState === 'complete') return Promise.resolve();
  return new Promise(resolve => {
    const done = () => { if (pc.iceGatheringState === 'complete') { pc.removeEventListener('icegatheringstatechange', done); resolve(); } };
    pc.addEventListener('icegatheringstatechange', done);
    setTimeout(resolve, 3000);   // STUN slow / unreachable: what was found so far
  });
}

function makePeer(uuid) {
  closePeer(uuid, false);
  const pc = new RTCPeerConnection({ iceServers: ICE });
  const p = { pc, offerer: !!me && me.uuid < uuid, state: 'connecting', tries: 0, gain: null, analyser: null, el: null, timer: null };
  peers.set(uuid, p);
  // the offerer adds the audio line (always send+receive, so a microphone that opens later just goes in it);
  // the answerer takes the one in the offer (onSignal)
  if (p.offerer) pc.addTransceiver(mic ? mic.track : 'audio', { direction: 'sendrecv', streams: mic ? [mic.dest.stream] : [] });
  pc.ontrack = e => {
    const stream = e.streams[0] || new MediaStream([e.track]);
    // Chrome plays a WebRTC stream through Web Audio only while a media element holds it too (muted here)
    const el = new Audio();
    el.muted = true;
    el.srcObject = stream;
    el.play().catch(() => {});
    const src = ctx.createMediaStreamSource(stream);
    const gain = ctx.createGain();
    const analyser = ctx.createAnalyser();
    analyser.fftSize = 512;
    src.connect(analyser);
    src.connect(gain).connect(ctx.destination);
    p.el = el; p.src = src; p.gain = gain; p.analyser = analyser;
    applyVolume(uuid);
  };
  pc.onconnectionstatechange = () => {
    if (peers.get(uuid) !== p) return;
    const s = pc.connectionState;
    if (s === 'connected') { p.tries = 0; clearTimeout(p.timer); setState(p, 'connected'); }
    else if (s === 'failed') { setState(p, 'failed'); retry(uuid, p); }
    else if (s === 'disconnected') setState(p, 'connecting');
  };
  peerState();
  return p;
}

function closePeer(uuid, report = true) {
  const p = peers.get(uuid);
  if (!p) return;
  clearTimeout(p.timer);
  try { p.pc.close(); } catch { /* closed */ }
  if (p.el) { p.el.pause(); p.el.srcObject = null; }
  try { if (p.src) p.src.disconnect(); if (p.analyser) p.analyser.disconnect(); if (p.gain) p.gain.disconnect(); } catch { /* gone */ }
  peers.delete(uuid);
  if (report) peerState();
}

/** The offerer tries again (a new connection) a few times; the other side waits for its next offer. */
function retry(uuid, p) {
  if (!p.offerer || p.tries >= RETRIES) return;
  clearTimeout(p.timer);
  p.timer = setTimeout(() => { if (peers.get(uuid) === p) offer(uuid); }, 2000 + p.tries * 2000);
}

async function offer(uuid) {
  const tries = (peers.get(uuid) || { tries: 0 }).tries + 1;
  const p = makePeer(uuid);
  p.tries = tries;
  try {
    await p.pc.setLocalDescription(await p.pc.createOffer());
    await gathered(p.pc);
    if (peers.get(uuid) !== p) return;
    p.n = String(++offerNo) + '.' + Date.now();
    fzv.signal(uuid, 'offer', JSON.stringify({ n: p.n, sdp: p.pc.localDescription.sdp }));
    // no answer (their window not up yet, a message lost): offer again
    p.timer = setTimeout(() => { if (peers.get(uuid) === p && p.state !== 'connected') { setState(p, 'failed'); retry(uuid, p); } }, 15000);
  } catch (e) {
    setState(p, 'failed');
    retry(uuid, p);
  }
}

/** { n, sdp } of an offer / answer (n: which offer it is). */
function unpack(body) {
  try { const o = JSON.parse(body); if (o && typeof o.sdp === 'string') return { n: String(o.n || ''), sdp: o.sdp }; } catch { /* not ours */ }
  return null;
}

async function onSignal(s) {
  if (!me || !s || !s.from) return;
  const uuid = s.from;
  let p = null;
  try {
    if (s.kind === 'offer') {
      const o = unpack(s.body);
      if (!o) return;
      p = makePeer(uuid);   // a new offer always means a new connection
      p.offerer = false;
      p.n = o.n;
      await p.pc.setRemoteDescription({ type: 'offer', sdp: o.sdp });
      // answer send+receive even with no microphone yet: when it opens, its track goes in without a new offer
      const tr = audioTransceiver(p.pc);
      if (tr) {
        tr.direction = 'sendrecv';
        if (mic) await tr.sender.replaceTrack(mic.track);
      }
      await p.pc.setLocalDescription(await p.pc.createAnswer());
      await gathered(p.pc);
      if (peers.get(uuid) !== p) return;
      fzv.signal(uuid, 'answer', JSON.stringify({ n: p.n, sdp: p.pc.localDescription.sdp }));
    } else if (s.kind === 'answer') {
      const o = unpack(s.body);
      p = peers.get(uuid) || null;
      // only the answer to the offer this connection made (an older one may still arrive after a new offer)
      if (o && p && p.n === o.n && p.pc.signalingState === 'have-local-offer') await p.pc.setRemoteDescription({ type: 'answer', sdp: o.sdp });
    } else if (s.kind === 'bye') {
      closePeer(uuid);
    }
  } catch (e) {
    // only this signal's connection failed (a newer one made meanwhile is left alone)
    if (p && peers.get(uuid) === p) { setState(p, 'failed'); retry(uuid, p); }
  }
}

function onPeers(info) {
  me = info && info.me;
  const members = (info && info.members) || [];
  wanted = new Set(members.map(m => m.uuid).filter(u => me && u !== me.uuid));
  for (const uuid of [...peers.keys()]) if (!wanted.has(uuid)) closePeer(uuid);
  if (!wanted.size) { if (!testing) closeMic(); return; }   // alone in the room: the microphone is not needed
  openMic().then(() => {
    // the members may have changed while the microphone opened: the ones there now
    if (!wanted.size) { if (!testing) closeMic(); return; }
    for (const uuid of wanted) {
      if (peers.has(uuid)) continue;
      if (me.uuid < uuid) offer(uuid);
      else {
        // they offer; shown as connecting until then
        const p = { pc: new RTCPeerConnection({ iceServers: ICE }), offerer: false, state: 'connecting', tries: 0, gain: null, analyser: null, el: null, timer: null };
        peers.set(uuid, p);
        peerState();
      }
    }
  });
}

// ---------------------------------------------------------------- volume, sending, talking

function applyVolume(uuid) {
  const p = peers.get(uuid);
  if (!p || !p.gain) return;
  const v = cfg.mutes && cfg.mutes[uuid] ? 0 : Math.max(0, Math.min(200, cfg.volumes && cfg.volumes[uuid] != null ? cfg.volumes[uuid] : 100)) / 100;
  p.gain.gain.value = v;
}

async function onConfig(c) {
  const before = cfg;
  cfg = { ...cfg, ...c };
  if (cfg.speaker !== before.speaker && ctx.setSinkId) ctx.setSinkId(cfg.speaker || '').catch(() => ctx.setSinkId('').catch(() => {}));
  // also when the last one could not be opened (or is still opening): try the newly picked one
  if (micKey() !== [before.mic, before.noise, !!before.echo, !!before.agc].join('|') && (mic || needMic())) openMic();
  for (const uuid of peers.keys()) applyVolume(uuid);
}

let hang = 0, lastTalking = '', lastLevel = 0;
let floor = 20;   // the background's level (auto sensitivity): follows quiet moments down at once, louder ones slowly
setInterval(() => {
  if (ctx.state === 'suspended') ctx.resume().catch(() => {});
  let level = 0, sending = false, meterOn = false, thr = cfg.threshold;
  if (mic) {
    level = levelOf(mic.analyser);
    let want;
    // (the test is heard even when muted or without holding the key: nothing goes out then anyway)
    if (cfg.muted && !testing) want = false;
    else if (cfg.mode === 'ptt') want = !!cfg.ptt || testing;
    else {
      // voice: on above the threshold, kept on a little after so words are not cut off
      // auto: a little above the background (what is left of it after the noise removal)
      if (level < floor) floor = level; else floor += (level - floor) * 0.004;
      thr = cfg.autoSens ? Math.max(10, Math.min(60, floor + 12)) : cfg.threshold;
      if (level >= thr) hang = Date.now() + 400;
      want = Date.now() < hang;
    }
    // while testing nothing goes to the room (as if muted); you hear yourself instead
    const send = want && !testing, hear = want && testing;
    if (mic.open !== send) { mic.open = send; mic.gate.gain.setTargetAtTime(send ? 1 : 0, ctx.currentTime, 0.01); }
    if (mic.hear !== hear) { mic.hear = hear; mic.monitor.gain.setTargetAtTime(hear ? 1 : 0, ctx.currentTime, 0.01); }
    sending = send;
    meterOn = want;
  }
  const talking = [];
  if (sending && me && level >= 6) talking.push(me.uuid);
  for (const [uuid, p] of peers) if (p.analyser && !(cfg.mutes && cfg.mutes[uuid]) && levelOf(p.analyser) >= 8) talking.push(uuid);
  const key = talking.join();
  if (key !== lastTalking) { lastTalking = key; fzv.talking(talking); }
  // (thr: where "voice" mode opens now, for the meter's mark when it is found automatically)
  if (Date.now() - lastLevel > 100) { lastLevel = Date.now(); fzv.level(level, meterOn, Math.round(thr)); }
}, 50);

fzv.onPeers(onPeers);
fzv.onSignal(onSignal);
fzv.onConfig(onConfig);
fzv.onPtt(down => { cfg.ptt = down; });
fzv.onTest(on => {
  testing = !!on;
  if (testing) openMic();
  else if (!wanted.size) closeMic();
});
