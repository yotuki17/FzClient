'use strict';
// The bridge of one HUD window (renderer/overlay/hud.js; src/core/hudlayer.js has the other side).
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('fzh', {
  /** What to show: { id, view, place, lang, seq } */
  onSet: cb => ipcRenderer.on('hud:set', (e, m) => cb(m)),
  /** Drawn: its size in px, so the window can be made exactly that big (0 = nothing left). */
  size: (seq, w, h) => ipcRenderer.send('hud:size', seq | 0, Number(w) || 0, Number(h) || 0),
});
