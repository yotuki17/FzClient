'use strict';
// CI only (.github/workflows/mac-race.yml), never part of the launcher that ships.
// Opens the game's window on a Mac over and over, each time in a new Java, and counts how often that ends in a crash.
//   npx electron build/macRace.js        RACE_OUT (folder), RACE_MINUTES
const { app } = require('electron');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawn, spawnSync } = require('child_process');
const { Game } = require('../src/core/game');
const { download } = require('../src/core/http');

const out = path.resolve(process.env.RACE_OUT || 'out');
const minutes = Number(process.env.RACE_MINUTES) || 40;
fs.mkdirSync(out, { recursive: true });
const lines = [];
function log(line) {
  const s = '[' + new Date().toISOString().slice(11, 19) + '] ' + line;
  lines.push(s);
  console.log(s);
  fs.writeFileSync(path.join(out, 'race.log'), lines.join('\n') + '\n');
}

async function main() {
  const mac = spawnSync('/usr/bin/sw_vers', ['-productVersion'], { encoding: 'utf8' }).stdout.trim();
  log('macOS ' + mac + ' ' + process.arch + ', ' + os.cpus().length + ' cores');
  const root = path.join(os.tmpdir(), 'fzrace');
  fs.mkdirSync(root, { recursive: true });
  const g = new Game({ root, gameDir: root }, log);
  await g.installTemurin(() => {});
  const temurin = Game.javaBin(g.temurinDir);
  g.runtimeDir = g.legacyDir;
  await g.installMojangJava(() => {});
  const mojang = Game.javaBin(g.legacyDir);
  const v = await g.vanillaJson();
  const cp = [], natives = [];
  const allowed = lib => {
    let ok = !lib.rules;
    for (const r of lib.rules || []) if (!r.os || r.os.name === 'osx') ok = r.action === 'allow';
    return ok;
  };
  for (const lib of v.libraries) {
    if (!/^(org\.lwjgl|net\.java)/.test(lib.name) || !allowed(lib)) continue;
    const d = lib.downloads || {};
    if (d.artifact) {
      const file = path.join(g.libDir, d.artifact.path);
      await download(d.artifact.url, file, d.artifact.sha1);
      cp.push(file);
    }
    const n = lib.natives && lib.natives.osx && d.classifiers && d.classifiers[lib.natives.osx];
    if (n) {
      const file = path.join(g.libDir, n.path);
      await download(n.url, file, n.sha1);
      natives.push({ file, exclude: ['META-INF/'] });
    }
    log(lib.name);
  }
  g.extractNatives(natives);
  const classes = path.join(root, 'classes');
  fs.mkdirSync(classes, { recursive: true });
  let ok = false;
  for (const home of [process.env.JAVA_HOME_17_arm64, process.env.JAVA_HOME_21_arm64, process.env.JAVA_HOME]) {
    if (!home) continue;
    const r = spawnSync(path.join(home, 'bin', 'javac'), ['--release', '8', '-cp', cp.join(':'), '-d', classes,
      path.join(__dirname, 'WindowRace.java')], { encoding: 'utf8' });
    log('javac ' + home + ': ' + r.status + ' ' + String(r.stderr || r.error || '').trim().slice(0, 300));
    if (r.status === 0) { ok = true; break; }
  }
  if (!ok) throw new Error('not compiled');

  const base = ['-Xmx1024M', '-Xms512M', '-XX:+UseG1GC', '-Xdock:name=Minecraft 1.8.9 (FzClient)',
    '-Djava.library.path=' + g.nativesDir, '-Dorg.lwjgl.opengl.Display.allowSoftwareOpenGL=true',
    '-cp', [classes, ...cp].join(':')];
  const stat = {};
  let no = 0;
  /** One start. args = plain|hold, ms, busy threads, toggles. */
  function once(name, java, args, env, keepText) {
    return new Promise(resolve => {
      const id = String(++no).padStart(4, '0');
      const err = path.join(out, 'hs_' + id + '_' + name.replace(/\W+/g, '-') + '.log');
      const t0 = Date.now();
      let text = '', late = false;
      const p = spawn(java, ['-XX:ErrorFile=' + err, ...base, 'WindowRace', ...args.map(String)],
        { cwd: root, env: { ...process.env, ...(env || {}) }, stdio: ['ignore', 'pipe', 'pipe'] });
      p.stdout.on('data', d => { text += d; });
      p.stderr.on('data', d => { text += d; });
      const kill = setTimeout(() => { late = true; p.kill('SIGKILL'); }, 40000);
      p.on('close', (code, signal) => {
        clearTimeout(kill);
        const took = Date.now() - t0;
        const s = stat[name] || (stat[name] = { runs: 0, ok: 0, ms: 0, created: 0, ends: {} });
        s.runs++;
        s.ms += took;
        const made = /RACE created (\d+) ms/.exec(text);
        if (made) s.created += Number(made[1]);
        let end = 'ok';
        if (!/RACE ok/.test(text) || code !== 0) {
          end = late ? 'hangs' : '';
          const zombie = /\*\*\* (-\[[^\]]*\]: message sent to deallocated instance)/.exec(text);
          const reason = /reason: '([^']*)'/.exec(text);
          if (zombie) end = zombie[1];
          else if (reason) end = 'exception: ' + reason[1].slice(0, 120);
          let hs = '';
          try { hs = fs.readFileSync(err, 'utf8'); } catch { /* none */ }
          const frames = (hs.split(/Native frames:.*\n/)[1] || '').split('\n').slice(0, 9)
            .map(l => l.replace(/^[CjVvJ]\s+/, '').replace(/0x[0-9a-f]+|\+\S+/g, '').replace(/\(.*$/, '').trim()).filter(Boolean);
          if (!end) end = frames.slice(0, 6).join(' < ') || ('code ' + code + ' ' + signal);
          log('#' + id + ' ' + name + ': ' + end + (made ? '' : ' (before the window was ready)') + ' | ' + frames.join(' < '));
          fs.writeFileSync(err.replace(/hs_/, 'text_').replace(/log$/, 'txt'), text);
        } else if (keepText) fs.writeFileSync(path.join(out, keepText), text);
        s.ends[end] = (s.ends[end] || 0) + 1;
        if (end === 'ok') s.ok++;
        resolve();
      });
    });
  }
  function report(title) {
    log('---- ' + title);
    for (const n of Object.keys(stat)) {
      const s = stat[n];
      log(n.padEnd(26) + ' ' + String(s.runs - s.ok).padStart(3) + ' of ' + String(s.runs).padStart(3) + ' failed, '
        + Math.round(s.ms / s.runs) + ' ms each, window ' + Math.round(s.created / Math.max(1, s.ok)) + ' ms');
      for (const e of Object.keys(s.ends)) if (e !== 'ok') log('      ' + s.ends[e] + 'x ' + e);
    }
  }

  // which calls of the window library macOS wants on the main thread only (Apple's own checker, part of Xcode)
  const checker = ['/Applications/Xcode.app/Contents/Developer/usr/lib/libMainThreadChecker.dylib',
    ...fs.readdirSync('/Applications').filter(n => /^Xcode.*\.app$/.test(n)).map(n => '/Applications/' + n + '/Contents/Developer/usr/lib/libMainThreadChecker.dylib')]
    .find(f => fs.existsSync(f));
  log('main thread checker: ' + checker);
  if (checker) {
    await once('checker', mojang, ['plain', 0, 0, 1], { DYLD_INSERT_LIBRARIES: checker, MTC_CRASH_ON_REPORT: '0' }, 'checker.txt');
  }

  const variants = [
    ['mojang plain', mojang, ['plain', 0, 0, 0]],
    ['mojang busy plain', mojang, ['plain', 0, 4, 0]],
    ['mojang busy hold', mojang, ['hold', 500, 4, 0]],
    ['mojang busy quiet', mojang, ['quiet', 0, 4, 0]],
    ['temurin plain', temurin, ['plain', 0, 0, 0]],
    ['temurin busy plain', temurin, ['plain', 0, 4, 0]],
    ['temurin busy hold', temurin, ['hold', 500, 4, 0]],
    ['temurin busy quiet', temurin, ['quiet', 0, 4, 0]],
    ['mojang fullscreen', mojang, ['plain', 0, 0, 1]],
    ['zombies busy plain', mojang, ['plain', 0, 4, 0], { NSZombieEnabled: 'YES' }],
  ];
  const end = Date.now() + minutes * 60000;
  for (let round = 1; Date.now() < end; round++) {
    for (const [name, java, args, env] of variants) await once(name, java, args, env, round === 1 ? 'first-' + name.replace(/ /g, '-') + '.txt' : '');
    if (round === 1 || round % 10 === 0) report('after round ' + round);
  }
  report('RESULT macOS ' + mac);
  if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, '```\n' + lines.slice(-40).join('\n') + '\n```\n');
}

app.whenReady().then(async () => {
  try { if (app.dock) app.dock.hide(); } catch { /* not a Mac */ }
  let code = 0;
  try { await main(); } catch (e) { code = 1; log('FAILED ' + (e && e.stack || e)); }
  app.exit(code);
});
