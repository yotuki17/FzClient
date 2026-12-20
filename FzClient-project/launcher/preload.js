'use strict';
// The only bridge between the page and the launcher: a fixed list of calls, nothing else.
const { contextBridge, ipcRenderer, webUtils } = require('electron');

contextBridge.exposeInMainWorld('fz', {
  platform: process.platform,   // 'win32' / 'darwin': the page hides what a Mac does not have
  win: {
    min: () => ipcRenderer.send('win:min'),
    max: () => ipcRenderer.send('win:max'),
    close: () => ipcRenderer.send('win:close'),
  },
  info: () => ipcRenderer.invoke('info'),
  settings: {
    get: () => ipcRenderer.invoke('settings:get'),
    set: patch => ipcRenderer.invoke('settings:set', patch),
  },
  open: {
    folder: which => ipcRenderer.invoke('open:folder', which),
    url: url => ipcRenderer.invoke('open:url', url),
  },
  pickFolder: () => ipcRenderer.invoke('pick:folder'),
  /** The launcher's own themes: a background picture (main makes a JPEG copy), unused pictures removed, a share code copied. */
  theme: {
    pickImage: () => ipcRenderer.invoke('theme:pickImage'),
    gcImages: keep => ipcRenderer.invoke('theme:gcImages', keep),
    copyCode: code => ipcRenderer.invoke('theme:copyCode', code),
  },
  /** Short text to the clipboard (the sign-in code). */
  copyText: text => ipcRenderer.invoke('clip:write', text),
  /** The log window: 'game' (the game's output), 'latest' (latest.log) or 'crash' (the newest crash report). */
  logs: {
    view: source => ipcRenderer.invoke('logwin:open', source),
  },
  mods: {
    toggle: file => ipcRenderer.invoke('mods:toggle', file),
    add: () => ipcRenderer.invoke('mods:add'),
    /** Files dropped on the page (File objects): only their paths go to the launcher, which checks them. */
    addDropped: files => ipcRenderer.invoke('mods:addPaths', [...files].map(f => { try { return webUtils.getPathForFile(f); } catch { return ''; } })),
    installed: checkUpdates => ipcRenderer.invoke('mods:installed', checkUpdates),
    search: (query, offset, src) => ipcRenderer.invoke('mods:search', query, offset, src),
    installedProjects: src => ipcRenderer.invoke('mods:installedProjects', src),
    install: (projectId, src) => ipcRenderer.invoke('mods:install', projectId, src),
    update: files => ipcRenderer.invoke('mods:update', files),
    remove: file => ipcRenderer.invoke('mods:remove', file),
    versions: file => ipcRenderer.invoke('mods:versions', file),
    setVersion: (file, versionId, pin) => ipcRenderer.invoke('mods:setVersion', file, versionId, pin),
    pin: (file, on) => ipcRenderer.invoke('mods:pin', file, on),
    onAutoUpdated: cb => ipcRenderer.on('mods:autoUpdated', (e, n) => cb(n)),
  },
  opt: {
    status: () => ipcRenderer.invoke('opt:status'),
    recommended: nvidia => ipcRenderer.invoke('opt:recommended', nvidia),
    change: want => ipcRenderer.invoke('opt:change', want),
    flushDns: () => ipcRenderer.invoke('opt:flushDns'),
    debug: () => ipcRenderer.invoke('opt:debug'),
    measure: seconds => ipcRenderer.invoke('opt:measure', seconds),
  },
  rec: {
    status: () => ipcRenderer.invoke('rec:status'),
    retry: () => ipcRenderer.invoke('rec:retry'),
    onProgress: cb => ipcRenderer.on('rec:progress', (e, d) => cb(d)),
    onSettings: cb => ipcRenderer.on('rec:settings', (e, d) => cb(d)),
    onSound: cb => ipcRenderer.on('sound', (e, kind) => cb(kind)),
  },
  optifine: {
    status: () => ipcRenderer.invoke('optifine:status'),
    install: () => ipcRenderer.invoke('optifine:install'),
    cancel: () => ipcRenderer.invoke('optifine:cancel'),
    addFile: () => ipcRenderer.invoke('optifine:addFile'),
    setEnabled: on => ipcRenderer.invoke('optifine:setEnabled', on),
    preset: id => ipcRenderer.invoke('optifine:preset', id),
    revert: () => ipcRenderer.invoke('optifine:revert'),
    onInstalled: cb => ipcRenderer.on('optifine:installed', (e, d) => cb(d)),
  },
  skins: {
    list: () => ipcRenderer.invoke('skins:list'),
    current: () => ipcRenderer.invoke('skins:current'),
    of: uuid => ipcRenderer.invoke('skins:of', uuid),
    addFile: variant => ipcRenderer.invoke('skins:addFile', variant),
    addData: (base64, name, variant) => ipcRenderer.invoke('skins:addData', base64, name, variant),
    addPlayer: name => ipcRenderer.invoke('skins:addPlayer', name),
    update: (id, patch) => ipcRenderer.invoke('skins:update', id, patch),
    remove: id => ipcRenderer.invoke('skins:remove', id),
    apply: (id, variant) => ipcRenderer.invoke('skins:apply', id, variant),
    reset: () => ipcRenderer.invoke('skins:reset'),
    cape: id => ipcRenderer.invoke('skins:cape', id),
  },
  shots: {
    list: () => ipcRenderer.invoke('shots:list'),
    copy: file => ipcRenderer.invoke('shots:copy', file),
    reveal: (file, kind) => ipcRenderer.invoke('shots:reveal', file, kind),
    remove: (file, kind) => ipcRenderer.invoke('shots:remove', file, kind),
  },
  /** Trimming a clip and sending to Discord (src/core/clipsend.js): the page makes the job id, progress comes in onJob. */
  clip: {
    trim: (job, file, start, end, mode) => ipcRenderer.invoke('cedit:trim', String(job), String(file), Number(start), Number(end), String(mode)),
    send: (job, o) => ipcRenderer.invoke('cedit:send', String(job), o && typeof o === 'object' ? o : {}),
    cancel: job => ipcRenderer.invoke('cedit:cancel', String(job)),
    onJob: cb => ipcRenderer.on('cedit:job', (e, p) => cb(p)),
    /** { trimMode, sendCopyLink, sendLastDest }: the choices the trim bar and the send dialog remember */
    choices: () => ipcRenderer.invoke('cedit:choices'),
    setChoices: p => ipcRenderer.invoke('cedit:setChoices', p && typeof p === 'object' ? p : {}),
  },
  /** Discord destinations (webhooks): only masked here; adding / changing / removing only from this page. */
  dest: {
    list: () => ipcRenderer.invoke('dest:list'),
    add: (name, url, limitMb) => ipcRenderer.invoke('dest:add', String(name), String(url), Number(limitMb)),
    update: (id, patch) => ipcRenderer.invoke('dest:update', String(id), patch && typeof patch === 'object' ? patch : {}),
    remove: id => ipcRenderer.invoke('dest:remove', String(id)),
    test: id => ipcRenderer.invoke('dest:test', String(id)),
  },
  accounts: {
    list: () => ipcRenderer.invoke('accounts:list'),
    select: uuid => ipcRenderer.invoke('accounts:select', uuid),
    remove: uuid => ipcRenderer.invoke('accounts:remove', uuid),
    offline: name => ipcRenderer.invoke('accounts:offline', name),
    msaStart: () => ipcRenderer.invoke('accounts:msaStart'),
    msaCancel: () => ipcRenderer.invoke('accounts:msaCancel'),
    msaPending: () => ipcRenderer.invoke('accounts:msaPending'),
    onMsaDone: cb => ipcRenderer.on('accounts:msaDone', (e, d) => cb(d)),
  },
  discord: {
    link: code => ipcRenderer.invoke('discord:link', code),
    status: () => ipcRenderer.invoke('discord:status'),
    unlink: () => ipcRenderer.invoke('discord:unlink'),
  },
  update: {
    status: () => ipcRenderer.invoke('update:status'),
    install: () => ipcRenderer.invoke('update:install'),
    onLauncher: cb => ipcRenderer.on('update:launcher', (e, d) => cb(d)),
    onMod: cb => ipcRenderer.on('update:mod', (e, d) => cb(d)),
  },
  vc: {
    /** { enabled, me, room, requests, request, rooms, error, busy, mode, muted, talking, peers, other } */
    get: () => ipcRenderer.invoke('vc:get'),
    /** a: enable | create | join | request | cancel | answer | kick | leave | rooms | mute | peer | settings; resolves to the new state */
    act: (a, m) => ipcRenderer.invoke('vc:act', String(a), m && typeof m === 'object' ? m : {}),
    onState: cb => ipcRenderer.on('vc:state', (e, s) => cb(s)),
    /** the microphone level while in a room: { level 0-100, sending } */
    onLevel: cb => ipcRenderer.on('vc:level', (e, l) => cb(l)),
    /** a join request / approval / room closed while the launcher is in front: { text, arg } */
    onNotice: cb => ipcRenderer.on('vc:notice', (e, n) => cb(n)),
  },
  versions: {
    /** { current, fzVersion, installed: [id], available: [id] | null (offline), installing } */
    list: () => ipcRenderer.invoke('versions:list'),
    available: () => ipcRenderer.invoke('versions:available'),
    /** a version picked or downloaded (also from another page of the launcher, before a reload) */
    onChanged: cb => ipcRenderer.on('versions:changed', (e, d) => cb(d)),
    select: id => ipcRenderer.invoke('versions:select', String(id)),
    install: id => ipcRenderer.invoke('versions:install', String(id)),
    onProgress: cb => ipcRenderer.on('versions:progress', (e, d) => cb(d)),
  },
  game: {
    launch: () => ipcRenderer.invoke('game:launch'),
    kill: () => ipcRenderer.invoke('game:kill'),
    /** { running, launching, progress, lastExit }: for a page that was reloaded. */
    status: () => ipcRenderer.invoke('game:status'),
    onProgress: cb => ipcRenderer.on('game:progress', (e, d) => cb(d)),
    onState: cb => ipcRenderer.on('game:state', (e, d) => cb(d)),
  },
});
