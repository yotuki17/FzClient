'use strict';
// CI only (.github/workflows/mac-race.yml), never part of the launcher that ships.
// Makes the game's window on a Mac over and over, dozens of times in each Java, and counts how often that ends in a crash.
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
  /** One start. args = plain|park|rest|restpark, loop|toggle, how often, busy threads. */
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
      const kill = setTimeout(() => { late = true; p.kill('SIGKILL'); }, 120000);
      p.on('close', (code, signal) => {
        clearTimeout(kill);
        const took = Date.now() - t0;
        const s = stat[name] || (stat[name] = { runs: 0, ok: 0, ms: 0, windows: 0, slowest: 0, held: 0, missed: 0, late: 0, ends: {} });
        s.runs++;
        s.ms += took;
        const windows = (text.match(/RACE n=/g) || []).length;
        s.windows += windows;
        const last = /RACE ok, slowest (\d+) ms, (\d+) held, (\d+) missed, (\d+) late/.exec(text);
        if (last) {
          s.slowest = Math.max(s.slowest, Number(last[1]));
          s.held += Number(last[2]);
          s.missed += Number(last[3]);
          s.late += Number(last[4]);
        }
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
          log('#' + id + ' ' + name + ': ' + end + ' (window ' + windows + ')' + ' | ' + frames.join(' < '));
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
      log(n.padEnd(26) + ' ' + String(s.runs - s.ok).padStart(3) + ' crashes in ' + String(s.windows).padStart(4) + ' windows, '
        + s.runs + ' starts, ' + Math.round(s.ms / Math.max(1, s.windows)) + ' ms a window, slowest ' + s.slowest
        + ' ms, held ' + s.held + ', missed ' + s.missed + ', late ' + s.late);
      for (const e of Object.keys(s.ends)) if (e !== 'ok') log('      ' + s.ends[e] + 'x ' + e);
    }
  }

  // which object is released once too often: a zombie of it says its name, and macOS writes down what every thread did
  const reports = path.join(os.homedir(), 'Library', 'Logs', 'DiagnosticReports');
  for (let i = 1; i <= 5; i++) await once('zombies', mojang, ['rest', 'loop', 4, 3], { NSZombieEnabled: 'YES' }, i === 1 ? 'first-zombies.txt' : '');
  await new Promise(r => setTimeout(r, 15000));
  let kept = 0;
  const keepReports = most => {
    try {
      for (const n of fs.readdirSync(reports)) {
        if (!/^java.*\.(ips|crash)$/.test(n) || fs.existsSync(path.join(out, n)) || kept >= most) continue;
        fs.copyFileSync(path.join(reports, n), path.join(out, n));
        kept++;
      }
    } catch (e) { log('no crash reports: ' + e.message); }
  };
  keepReports(5);
  log('crash reports of macOS: ' + kept);

  const variants = [];
  for (const [j, java] of [['temurin', temurin], ['mojang', mojang]]) {
    for (const kind of ['loop', 'toggle']) {
      const many = kind === 'loop' ? 24 : 10, few = kind === 'loop' ? 8 : 4;
      variants.push([j + ' ' + kind + ' plain', java, ['plain', kind, many, 0]], [j + ' ' + kind + ' park', java, ['park', kind, many, 0]],
        [j + ' ' + kind + ' rest', java, ['rest', kind, few, 3]], [j + ' ' + kind + ' restpark', java, ['restpark', kind, few, 3]]);
    }
  }
  const end = Date.now() + minutes * 60000;
  for (let round = 1; Date.now() < end; round++) {
    for (const [name, java, args, env] of variants) if (Date.now() < end + 60000) await once(name, java, args, env, round === 1 ? 'first-' + name.replace(/ /g, '-') + '.txt' : '');
    report('after round ' + round);
    keepReports(12);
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
