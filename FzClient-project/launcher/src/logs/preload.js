'use strict';
// The log window's bridge (renderer/logs/logs.js): reading the logs and its own window buttons, nothing else.
// Every line it gets is already masked by the launcher (src/core/logview.js).
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('fzl', {
  platform: process.platform,
  /** { lang, theme, want (the source to show first), running, lastExit: { code, crash } | null } */
  init: () => ipcRenderer.invoke('logwin:init'),
  /** 'game' / 'latest' / 'crash': { source, lines, run, total, running, file, mtime, cut, missing, last } */
  load: source => ipcRenderer.invoke('logwin:load', String(source)),
  copy: text => ipcRenderer.invoke('logwin:copy', String(text)),
  folder: source => ipcRenderer.invoke('logwin:folder', String(source)),
  win: action => ipcRenderer.send('logwin:win', String(action)),
  /** new lines of the game's output: { run, from, lines } every 150 ms or so */
  onLines: cb => ipcRenderer.on('logwin:lines', (e, d) => cb(d)),
  /** { running, code, crash } */
  onState: cb => ipcRenderer.on('logwin:state', (e, d) => cb(d)),
  onTheme: cb => ipcRenderer.on('logwin:theme', (e, name) => cb(name)),
  /** opened again from the launcher, maybe for another source */
  onShow: cb => ipcRenderer.on('logwin:show', (e, source) => cb(source)),
});
