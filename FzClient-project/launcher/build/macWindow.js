'use strict';
// CI only (.github/workflows/mac-smoke.yml), never part of the launcher that ships.
// Starts the real game on a Mac several times with the launcher's own code (src/core/game.js) and a made-up offline
// player, and counts the starts it survives. The game ends by itself (the mod's test "macwin").
//   npx electron build/macWindow.js
//   SMOKE_OUT (folder), SMOKE_JAR (fzclient.jar), SMOKE_RUNS, SMOKE_SECONDS (longest start), SMOKE_JVM, FZ_MOJANG_JAVA=1
const { app } = require('electron');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');

const out = path.resolve(process.env.SMOKE_OUT || 'out');
const jar = path.resolve(process.env.SMOKE_JAR || 'resources/fzclient.jar');
const runs = Number(process.env.SMOKE_RUNS) || 3;
const seconds = Number(process.env.SMOKE_SECONDS) || 180;
fs.mkdirSync(out, { recursive: true });

const lines = [];
function log(line) {
  const s = `[${new Date().toISOString()}] ${line}`;
  lines.push(s);
  console.log(s);
  try { fs.writeFileSync(path.join(out, 'smoke.log'), lines.join('\n') + '\n'); } catch { /* keep going */ }
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
const shot = name => spawnSync('/usr/sbin/screencapture', ['-x', '-t', 'jpg', path.join(out, name + '.jpg')]);

async function run() {
  const { Game } = require('../src/core/game');
  const appData = path.join(os.homedir(), 'Library', 'Application Support');
  const root = path.join(appData, '.fzclient');
  const userData = path.join(appData, 'FzClient Launcher');
  fs.mkdirSync(root, { recursive: true });
  fs.mkdirSync(userData, { recursive: true });
  const mac = spawnSync('/usr/bin/sw_vers', ['-productVersion'], { encoding: 'utf8' }).stdout.trim();
  log('[smoke] macOS ' + mac + ' ' + process.arch + ', jar ' + fs.statSync(jar).size + ' bytes, ' + (process.env.SMOKE_JVM || ''));
  const results = [];
  for (let i = 1; i <= runs; i++) {
    // two bad starts in a row would make the launcher take Mojang's Java: every start counts on its own here
    for (const f of ['.fz-fails', '.fz-failed']) fs.rmSync(path.join(root, 'runtime', 'temurin-8', f), { force: true });
    const token = require('crypto').randomBytes(24).toString('hex');
    fs.writeFileSync(path.join(userData, 'launch.ticket'), token + ' ' + Date.now());
    const game = new Game({ root, gameDir: root }, log);
    let text = '', stage0 = '';
    const child = await game.launch({
      account: { name: 'FzSmokeTest', uuid: '00000000000000000000000000000001', accessToken: '0', type: 'legacy' },
      memoryMb: 2048, width: 960, height: 540, fullscreen: false, jvmArgs: process.env.SMOKE_JVM || '', bundledJar: jar,
      launcherVersion: 'smoke', jvmExtras: ['-Dfzclient.ticket=' + token],
      onProgress: s => { if (s !== stage0) { stage0 = s; log('[progress] ' + s); } },
      onLog: t => { text += t; },
    });
    if (i === 1) {
      const v = spawnSync(game.javaExe(), ['-version'], { encoding: 'utf8' });
      log('[smoke] java: ' + String(v.stderr || v.stdout).replace(/\s+/g, ' ').trim());
    }
    let ended = null;
    child.on('exit', (code, signal) => { ended = { code, signal }; });
    const t0 = Date.now();
    let shots = 0;
    while (!ended && Date.now() - t0 < seconds * 1000) {
      await sleep(1000);
      if (Date.now() - t0 > (shots + 1) * 12000 && shots < 12) shot('run' + i + '-' + String(++shots * 12).padStart(3, '0') + 's');
    }
    const took = Math.round((Date.now() - t0) / 1000);
    if (!ended) { try { child.kill('SIGKILL'); } catch { /* gone */ } await sleep(1500); }
    fs.writeFileSync(path.join(out, 'game-' + i + '.log'), text);
    const why = (/reason: '([^']*)'/.exec(text) || [])[1] || '';
    const done = /macwin done, (\d+) failed/.exec(text);
    for (const l of text.split(/\r?\n/)) if (/macwin |FzClient-Mac|Terminating app|nSetResizable|setStyleMask/.test(l)) log('   ' + l.slice(0, 220));
    const r = done && done[1] === '0' && (!ended || !ended.signal) ? 'ok' : done ? 'checks failed' : why ? 'CRASH: ' + why : ended ? 'ended early' : 'no end';
    results.push(r);
    log('[smoke] start ' + i + ': ' + r + ' after ' + took + ' s (' + (ended ? 'code ' + ended.code + ', signal ' + ended.signal : 'stopped by the test') + ')');
  }
  for (const d of ['logs', 'crash-reports']) {
    try { if (fs.existsSync(path.join(root, d))) fs.cpSync(path.join(root, d), path.join(out, d), { recursive: true }); } catch { /* not needed */ }
  }
  for (const f of fs.readdirSync(root)) if (/^hs_err/.test(f)) fs.copyFileSync(path.join(root, f), path.join(out, f));
  const line = 'macOS ' + mac + ', ' + (process.env.FZ_MOJANG_JAVA ? 'Mojang' : 'Temurin') + ', ' + (process.env.SMOKE_NAME || '') + ': ' + results.join(' | ');
  log('[smoke] RESULT ' + line);
  if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, line + '\n');
}

app.whenReady().then(async () => {
  try { if (app.dock) app.dock.hide(); } catch { /* not a Mac */ }
  let code = 0;
  try { await run(); } catch (e) { code = 1; log('[smoke] FAILED ' + (e && e.stack || e)); }
  app.exit(code);
});
