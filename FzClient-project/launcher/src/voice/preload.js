'use strict';
// The voice window's bridge (renderer/voice/voice.js): WebRTC runs there, the room comes from main.js (src/core/vc.js).
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('fzv', {
  /** { me: {uuid, name}, members: [{uuid, name}] } whenever the room's members change. */
  onPeers: cb => ipcRenderer.on('vc:peers', (e, p) => cb(p)),
  /** An offer / answer / bye from another member: { from, kind, body }. */
  onSignal: cb => ipcRenderer.on('vc:signal', (e, s) => cb(s)),
  /** { mode: 'ptt' | 'voice', mic, speaker, threshold, muted, ptt, volumes, mutes } */
  onConfig: cb => ipcRenderer.on('vc:cfg', (e, c) => cb(c)),
  /** The push-to-talk key held / let go (fast path, no whole config). */
  onPtt: cb => ipcRenderer.on('vc:ptt', (e, down) => cb(!!down)),
  /** The launcher's mic test on / off (the microphone opens without a room). */
  onTest: cb => ipcRenderer.on('vc:test', (e, on) => cb(!!on)),
  signal: (to, kind, body) => ipcRenderer.send('vc:out', String(to), String(kind), String(body || '')),
  talking: list => ipcRenderer.send('vc:talking', Array.isArray(list) ? list.map(String) : []),
  peerState: map => ipcRenderer.send('vc:peerstate', map && typeof map === 'object' ? map : {}),
  level: (n, sending, thr) => ipcRenderer.send('vc:level', Number(n) || 0, !!sending, Number(thr) || 0),
  error: text => ipcRenderer.send('vc:error', String(text || '')),
  /** The noise suppressor's worklet code and wasm: { worklet, wasm } (null when refused). */
  noiseFiles: simd => ipcRenderer.invoke('vc:noiseFiles', !!simd),
});
