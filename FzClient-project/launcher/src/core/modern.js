'use strict';
// Other Minecraft versions (1.14 and newer, 26.x...): vanilla from Mojang + Fabric + performance mods from Modrinth.
// FzClient itself is a 1.8.9 Forge mod, so none of its features are here; each version gets a game folder of its own
// (instances/<version>) so its mods and options never mix with 1.8.9's.
const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const AdmZip = require('adm-zip');
const { getJson, download, downloadAll } = require('./http');
const { Game, MAC } = require('./game');

const MOJANG_OS = MAC ? 'osx' : 'windows';
const VERSION_MANIFESTS = ['https://piston-meta.mojang.com/mc/game/version_manifest_v2.json',
  'https://launchermeta.mojang.com/mc/game/version_manifest_v2.json'];
const JAVA_MANIFESTS = ['https://piston-meta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json',
  'https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json'];
const FABRIC_META = 'https://meta.fabricmc.net/v2';
const MODRINTH = 'https://api.modrinth.com/v2';
const RESOURCES = 'https://resources.download.minecraft.net/';
/** Put in every version (with what they need): speed and memory, none of them change how the game plays. */
const PERF_MODS = ['fabric-api', 'sodium', 'lithium', 'ferrite-core', 'entityculling', 'immediatelyfast', 'modernfix'];
/** The file that says which mods in mods/ the launcher put there (the others are the player's own). */
const MANAGED = '.fz-managed.json';
const VERSION_ID = /^[0-9A-Za-z._+-]{1,40}$/;

async function getJsonAny(urls) {
  let last;
  for (const u of urls) {
    try { return await getJson(u); } catch (e) { last = e; }
  }
  throw last;
}

/** "group:artifact:version[:classifier]" -> relative path. */
function mavenPath(name) {
  const [group, artifact, version, cls] = name.split(':');
  return `${group.replace(/\./g, '/')}/${artifact}/${version}/${artifact}-${version}${cls ? '-' + cls : ''}.jar`;
}

/** The same library whatever its version: group, artifact and classifier (natives jars share the first two). */
function libKey(name) {
  const p = name.split(':');
  return p[0] + ':' + p[1] + (p[3] ? ':' + p[3] : '');
}

function osMatches(os) {
  if (os.name && os.name !== MOJANG_OS) return false;
  if (os.arch === 'x86') return process.arch === 'ia32';
  if (os.arch === 'arm64') return process.arch === 'arm64';
  return true;
}

/** Mojang's rules (os / features, the last matching one wins) for this system. */
function rulesAllow(rules, features) {
  if (!rules || !rules.length) return true;
  let ok = false;
  for (const r of rules) {
    const os = !r.os || osMatches(r.os);
    const feat = !r.features || Object.keys(r.features).every(k => !!features[k] === !!r.features[k]);
    if (os && feat) ok = r.action === 'allow';
  }
  return ok;
}

/** A list of arguments (strings, or {rules, value}) with ${...} filled in. */
function expandArgs(list, vars, features) {
  const out = [];
  for (const a of list || []) {
    if (typeof a === 'string') out.push(a);
    else if (a && rulesAllow(a.rules, features)) out.push(...(Array.isArray(a.value) ? a.value : [a.value]));
  }
  return out.map(s => String(s).replace(/\$\{(\w+)\}/g, (m, k) => (k in vars ? vars[k] : m)));
}

/**
 * A converter for the game's output: Mojang's log settings write each line as a <log4j:Event> XML block; these
 * become "[12:34:56] [Render thread/INFO]: text" lines (anything else passes through). Keeps an unfinished block
 * until the rest arrives.
 */
function xmlLog() {
  let buf = '';
  const unc = s => s.replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1');
  const attr = (tag, name) => { const m = new RegExp(name + '="([^"]*)"').exec(tag); return m ? m[1] : ''; };
  return chunk => {
    buf += chunk;
    let out = '';
    for (;;) {
      const start = buf.indexOf('<log4j:Event');
      if (start < 0) {
        // no event: everything but a possible beginning of one goes out
        const lt = buf.lastIndexOf('<');
        const cut = lt >= 0 && '<log4j:Event'.startsWith(buf.slice(lt)) ? lt : buf.length;
        out += buf.slice(0, cut);
        buf = buf.slice(cut);
        break;
      }
      const before = buf.slice(0, start);
      if (before.trim()) out += before;   // the indent between events is not text
      buf = buf.slice(start);
      const end = buf.indexOf('</log4j:Event>');
      if (end < 0) {
        if (buf.length > 1 << 20) { out += buf; buf = ''; }   // never ends: give up on it
        break;
      }
      const block = buf.slice(0, end);
      buf = buf.slice(end + '</log4j:Event>'.length).replace(/^\r?\n/, '');
      const tag = block.slice(0, block.indexOf('>') + 1);
      const ts = Number(attr(tag, 'timestamp'));
      const time = ts ? new Date(ts).toTimeString().slice(0, 8) : '';
      const msg = /<log4j:Message>([\s\S]*?)<\/log4j:Message>/.exec(block);
      const thr = /<log4j:Throwable>([\s\S]*?)<\/log4j:Throwable>/.exec(block);
      out += `[${time}] [${attr(tag, 'thread')}/${attr(tag, 'level')}]: ${msg ? unc(msg[1]) : ''}\n`;
      if (thr) out += unc(thr[1]).replace(/\s+$/, '') + '\n';
    }
    return out;
  };
}

class ModernGame {
  /** dirs: { root (shared libraries / assets / Java), gameDir (1.8.9's folder; this version's is inside it) } */
  constructor(dirs, version, log) {
    if (!VERSION_ID.test(String(version || ''))) throw new Error('バージョンが正しくありません');
    this.id = version;
    this.root = dirs.root;
    this.log = log || (() => {});
    this.libDir = path.join(this.root, 'libraries');
    this.assetsDir = path.join(this.root, 'assets');
    this.versionDir = path.join(this.root, 'versions', version);
    this.nativesDir = path.join(this.root, 'natives', version);
    this.gameDir = ModernGame.gameDirOf(dirs, version);
  }

  /** The game folder of a version (its saves, mods, options, logs). */
  static gameDirOf(dirs, version) {
    return path.join(dirs.gameDir, 'instances', version);
  }

  /** The release versions Fabric runs on, newest first (1.8.9 is FzClient's own and not in this list). */
  static async available() {
    const [fabric, manifest] = await Promise.all([getJson(FABRIC_META + '/versions/game'), getJsonAny(VERSION_MANIFESTS)]);
    const releases = new Set(manifest.versions.filter(v => v.type === 'release').map(v => v.id));
    return fabric.filter(v => v.stable && releases.has(v.version) && VERSION_ID.test(v.version)).map(v => v.version);
  }

  /** Versions downloaded before (they start without the internet). */
  static installed(dirs) {
    const dir = path.join(dirs.root, 'versions');
    try {
      return fs.readdirSync(dir).filter(id => VERSION_ID.test(id) && fs.existsSync(path.join(dir, id, '.fz-fabric')));
    } catch { return []; }
  }

  // ------------------------------------------------------------------ vanilla

  async vanillaJson() {
    const cache = path.join(this.versionDir, this.id + '.json');
    try {
      const manifest = await getJsonAny(VERSION_MANIFESTS);
      const v = manifest.versions.find(x => x.id === this.id);
      if (!v) throw new Error('このバージョンは見つかりませんでした');
      await download(v.url, cache, v.sha1);
    } catch (e) {
      if (!fs.existsSync(cache)) throw e;   // offline: what was downloaded before
    }
    return JSON.parse(fs.readFileSync(cache, 'utf8'));
  }

  async installVanilla(progress) {
    const v = await this.vanillaJson();
    const label = 'Minecraft ' + this.id;
    const jobs = [];
    jobs.push({ urls: [v.downloads.client.url], file: path.join(this.versionDir, this.id + '.jar'),
      sha1: v.downloads.client.sha1, size: v.downloads.client.size });
    const natives = [];
    for (const lib of v.libraries) {
      if (!rulesAllow(lib.rules, {})) continue;
      const d = lib.downloads || {};
      if (d.artifact && d.artifact.url) jobs.push({ urls: [d.artifact.url], file: path.join(this.libDir, d.artifact.path), sha1: d.artifact.sha1, size: d.artifact.size });
      // up to 1.18: natives in a "classifiers" jar that is unpacked (newer versions have them as plain libraries)
      if (lib.natives && lib.natives[MOJANG_OS]) {
        const n = d.classifiers && d.classifiers[lib.natives[MOJANG_OS].replace('${arch}', '64')];
        if (n) {
          const file = path.join(this.libDir, n.path);
          jobs.push({ urls: [n.url], file, sha1: n.sha1, size: n.size });
          natives.push({ file, exclude: (lib.extract && lib.extract.exclude) || ['META-INF/'] });
        }
      }
    }
    const idx = v.assetIndex;
    const idxFile = path.join(this.assetsDir, 'indexes', idx.id + '.json');
    await download(idx.url, idxFile, idx.sha1).catch(e => { if (!fs.existsSync(idxFile)) throw e; });
    const objects = JSON.parse(fs.readFileSync(idxFile, 'utf8')).objects;
    for (const k of Object.keys(objects)) {
      const o = objects[k];
      const sub = o.hash.substring(0, 2) + '/' + o.hash;
      jobs.push({ urls: [RESOURCES + sub], file: path.join(this.assetsDir, 'objects', sub), sha1: o.hash, size: o.size });
    }
    // the game's log settings (fixed ones from Mojang: the old versions' Log4Shell hole is closed there)
    const lc = v.logging && v.logging.client;
    if (lc && lc.file && lc.file.url && VERSION_ID.test(String(lc.file.id || '').replace(/\.xml$/, ''))) {
      jobs.push({ urls: [lc.file.url], file: path.join(this.assetsDir, 'log_configs', lc.file.id), sha1: lc.file.sha1, size: lc.file.size });
    }
    await downloadAll(jobs, (d, t, bd, bt) => progress(label, d, t, bd, bt));
    fs.mkdirSync(this.nativesDir, { recursive: true });
    for (const n of natives) {
      const zip = new AdmZip(n.file);
      for (const e of zip.getEntries()) {
        if (e.isDirectory || n.exclude.some(x => e.entryName.startsWith(x))) continue;
        const out = path.join(this.nativesDir, path.basename(e.entryName));
        if (!fs.existsSync(out)) fs.writeFileSync(out, e.getData());
      }
    }
    return v;
  }

  // ------------------------------------------------------------------ Java (Mojang's, the one this version asks for)

  /** Mojang's runtime list key for this computer, and the Intel / x64 one to fall back to. */
  static javaKeys() {
    if (MAC) return process.arch === 'arm64' ? ['mac-os-arm64', 'mac-os'] : ['mac-os'];
    return process.arch === 'arm64' ? ['windows-arm64', 'windows-x64'] : ['windows-x64'];
  }

  async installJava(v, progress) {
    const component = (v.javaVersion && /^[a-z0-9-]{1,40}$/.test(v.javaVersion.component) && v.javaVersion.component) || 'java-runtime-delta';
    const dir = path.join(this.root, 'runtime', component);
    const marker = path.join(dir, '.fz-ok');
    if (fs.existsSync(marker) && fs.existsSync(Game.javaBin(dir))) return dir;
    const all = await getJsonAny(JAVA_MANIFESTS);
    let entry;
    for (const k of ModernGame.javaKeys()) {
      entry = all[k] && all[k][component] && all[k][component][0];
      if (entry) break;
    }
    if (!entry) throw new Error('このバージョン用の Java が見つかりませんでした');
    const files = (await getJson(entry.manifest.url)).files;
    const jobs = [], runnable = [], links = [];
    for (const rel of Object.keys(files)) {
      const f = files[rel];
      const out = path.join(dir, rel);
      if (!out.startsWith(dir + path.sep)) continue;   // a path out of the folder: never
      if (f.type === 'directory') { fs.mkdirSync(out, { recursive: true }); continue; }
      if (f.type === 'link' && MAC && f.target) { links.push([out, f.target]); continue; }
      if (f.type !== 'file') continue;
      const raw = f.downloads.raw;
      jobs.push({ urls: [raw.url], file: out, sha1: raw.sha1, size: raw.size });
      if (f.executable) runnable.push(out);
    }
    await downloadAll(jobs, (d, t, bd, bt) => progress('Java (' + component + ')', d, t, bd, bt));
    if (MAC) {
      for (const file of runnable) { try { fs.chmodSync(file, 0o755); } catch {} }
      for (const [file, target] of links) {
        try { fs.rmSync(file, { force: true }); fs.mkdirSync(path.dirname(file), { recursive: true }); fs.symlinkSync(target, file); } catch {}
      }
    }
    fs.writeFileSync(marker, entry.version ? entry.version.name : 'ok');
    return dir;
  }

  // ------------------------------------------------------------------ Fabric

  async installFabric(progress) {
    const cache = path.join(this.versionDir, 'fabric.json');
    let fv;
    try {
      const loaders = await getJson(`${FABRIC_META}/versions/loader/${encodeURIComponent(this.id)}`);
      const pick = loaders.find(l => l.loader && l.loader.stable) || loaders[0];
      if (!pick) throw new Error('このバージョンの Fabric が見つかりませんでした');
      fv = await getJson(`${FABRIC_META}/versions/loader/${encodeURIComponent(this.id)}/${encodeURIComponent(pick.loader.version)}/profile/json`);
      fs.mkdirSync(this.versionDir, { recursive: true });
      fs.writeFileSync(cache, JSON.stringify(fv));
    } catch (e) {
      if (!fs.existsSync(cache)) throw e;
      fv = JSON.parse(fs.readFileSync(cache, 'utf8'));
    }
    const jobs = [];
    for (const lib of fv.libraries || []) {
      const rel = mavenPath(lib.name);
      const base = String(lib.url || 'https://maven.fabricmc.net/').replace(/\/?$/, '/');
      if (!/^https:\/\//.test(base)) continue;
      jobs.push({ urls: [base + rel], file: path.join(this.libDir, rel), sha1: lib.sha1, size: lib.size });
    }
    await downloadAll(jobs, (d, t) => progress('Fabric', d, t, 0, 0));
    return fv;
  }

  // ------------------------------------------------------------------ performance mods (Modrinth)

  /** The newest Fabric file of a Modrinth project for this version (a release if there is one), or null. */
  async modVersion(project) {
    const q = `loaders=${encodeURIComponent('["fabric"]')}&game_versions=${encodeURIComponent(JSON.stringify([this.id]))}`;
    const list = await getJson(`${MODRINTH}/project/${encodeURIComponent(project)}/version?${q}`);
    return list.find(v => v.version_type === 'release') || list[0] || null;
  }

  /**
   * Puts PERF_MODS (and the mods they need) into mods/, replacing older copies the launcher put there. The player's
   * own mods are never touched; a mod turned off (".disabled") stays off. Offline: the game starts with what is there.
   */
  async installMods(progress) {
    const mods = path.join(this.gameDir, 'mods');
    fs.mkdirSync(mods, { recursive: true });
    const mfile = path.join(mods, MANAGED);
    let managed = {};
    try { managed = JSON.parse(fs.readFileSync(mfile, 'utf8')) || {}; } catch {}
    const queue = [...PERF_MODS], seen = new Set(), jobs = [], next = {};
    progress('軽量化 MOD', 0, 1, 0, 0);
    while (queue.length) {
      const project = queue.shift();
      if (seen.has(project)) continue;
      seen.add(project);
      let v;
      try { v = await this.modVersion(project); } catch (e) {
        this.log('[mods] ' + project + ': ' + e.message);
        if (managed[project]) next[project] = managed[project];   // keep the one there
        continue;
      }
      if (!v) { this.log('[mods] ' + project + ': no Fabric ' + this.id + ' version yet'); continue; }
      // turned off by the player (the copy the launcher put there, renamed ".disabled"): stays off, not updated
      if (managed[project] && fs.existsSync(path.join(mods, managed[project] + '.disabled'))) {
        next[project] = managed[project];
        seen.add(v.project_id || project);
        continue;
      }
      const file = (v.files || []).find(f => f.primary) || (v.files || [])[0];
      if (!file || !/^[^\\/:*?"<>|]+\.jar$/.test(file.filename) || !/^https:\/\//.test(file.url)) continue;
      const key = v.project_id || project;
      // a project known by its slug and its id is one project
      seen.add(key);
      next[project] = file.filename;
      for (const dep of v.dependencies || []) {
        if (dep.dependency_type === 'required' && dep.project_id && !seen.has(dep.project_id)) queue.push(dep.project_id);
      }
      if (fs.existsSync(path.join(mods, file.filename + '.disabled'))) continue;
      jobs.push({ project, old: managed[project], urls: [file.url], file: path.join(mods, file.filename), sha1: file.hashes && file.hashes.sha1, size: file.size });
    }
    // one at a time in the queue: a file that fails keeps the copy there (the game still starts)
    let done = 0;
    const bytesTotal = jobs.reduce((s, j) => s + (j.size || 0), 0);
    let bytesDone = 0;
    await Promise.all(Array.from({ length: Math.min(4, jobs.length) }, async () => {
      while (jobs.length) {
        const j = jobs.shift();
        try {
          await downloadAll([j], null, 1);
        } catch (e) {
          this.log('[mods] ' + j.project + ': download failed, keeping the one there: ' + e.message);
          if (j.old && fs.existsSync(path.join(mods, j.old))) next[j.project] = j.old;
          else delete next[j.project];
        }
        done++;
        bytesDone += j.size || 0;
        progress('軽量化 MOD', done, done + jobs.length, bytesDone, bytesTotal);
      }
    }));
    // the player's own copy of the same mod (another file name) wins: Fabric stops on a mod that is there twice
    const own = new Set();
    const managedNames = new Set([...Object.values(next), ...Object.values(managed)]);   // ours, old copies too
    for (const f of fs.readdirSync(mods)) {
      if (!/\.jar$/i.test(f) || managedNames.has(f)) continue;
      const id = ModernGame.modId(path.join(mods, f));
      if (id) own.add(id);
    }
    for (const [project, f] of Object.entries(next)) {
      const id = ModernGame.modId(path.join(mods, f));
      if (id && own.has(id)) {
        this.log('[mods] ' + project + ': the player has their own ' + id + ', not adding ours');
        try { fs.rmSync(path.join(mods, f), { force: true }); } catch {}
        delete next[project];
      }
    }
    // the launcher's older copies go (only files it put there itself)
    const keep = new Set(Object.values(next));
    for (const old of Object.values(managed)) {
      if (typeof old !== 'string' || keep.has(old) || !/^[^\\/:*?"<>|]+\.jar$/.test(old)) continue;
      try { fs.rmSync(path.join(mods, old), { force: true }); } catch {}
    }
    fs.writeFileSync(mfile, JSON.stringify(next, null, 2));
  }

  /** The mod id in a Fabric mod jar (fabric.mod.json), or null. */
  static modId(file) {
    try {
      const e = new AdmZip(file).getEntry('fabric.mod.json');
      const id = e && JSON.parse(e.getData().toString('utf8').replace(/^\uFEFF/, '')).id;
      return typeof id === 'string' ? id : null;
    } catch { return null; }
  }

  // ------------------------------------------------------------------ install / launch

  /** Downloads everything this version needs; progress(stage, done, total, bytesDone, bytesTotal). */
  async install(progress) {
    const v = await this.installVanilla(progress);
    const javaDir = await this.installJava(v, progress);
    const fabric = await this.installFabric(progress);
    await this.installMods(progress);
    fs.writeFileSync(path.join(this.versionDir, '.fz-fabric'), fabric.id || 'fabric');
    return { v, javaDir, fabric };
  }

  classpath(v, fabric) {
    const seen = new Set(), cp = [];
    const add = (name, file) => {
      const k = libKey(name);
      if (seen.has(k)) return;   // Fabric's copy first (it may need a newer one, ASM...)
      seen.add(k);
      cp.push(file);
    };
    for (const lib of fabric.libraries || []) add(lib.name, path.join(this.libDir, mavenPath(lib.name)));
    for (const lib of v.libraries) {
      if (!rulesAllow(lib.rules, {}) || !(lib.downloads && lib.downloads.artifact && lib.downloads.artifact.path)) continue;
      add(lib.name, path.join(this.libDir, lib.downloads.artifact.path));
    }
    cp.push(path.join(this.versionDir, this.id + '.jar'));
    return cp;
  }

  /**
   * opts: { account, memoryMb, width, height, fullscreen, jvmArgs, launcherVersion, onProgress, onLog }
   * Resolves with the game's process.
   */
  async launch(opts) {
    const progress = opts.onProgress || (() => {});
    const { v, javaDir, fabric } = await this.install(progress);
    progress('起動中', 1, 1, 0, 0);
    fs.mkdirSync(this.gameDir, { recursive: true });
    const acc = opts.account;
    const custom = !opts.fullscreen && opts.width && opts.height;
    const features = { has_custom_resolution: !!custom, is_demo_user: false };
    const vars = {
      auth_player_name: acc.name,
      version_name: fabric.id || this.id,
      game_directory: this.gameDir,
      assets_root: this.assetsDir,
      game_assets: this.assetsDir,
      assets_index_name: v.assetIndex.id,
      auth_uuid: acc.uuid.replace(/-/g, ''),
      auth_access_token: acc.accessToken || '0',
      auth_session: acc.accessToken || '0',
      clientid: '',
      auth_xuid: '',
      user_type: acc.type === 'msa' ? 'msa' : 'legacy',
      user_properties: '{}',
      version_type: 'release',
      resolution_width: String(opts.width || 854),
      resolution_height: String(opts.height || 480),
      natives_directory: this.nativesDir,
      launcher_name: 'FzClient',
      launcher_version: String(opts.launcherVersion || '1'),
      classpath: this.classpath(v, fabric).join(path.delimiter),
      classpath_separator: path.delimiter,
      library_directory: this.libDir,
    };
    const vjvm = v.arguments ? expandArgs(v.arguments.jvm, vars, features)
      : [`-Djava.library.path=${this.nativesDir}`, '-cp', vars.classpath];
    if (!vjvm.includes('-cp') && !vjvm.includes('-classpath')) vjvm.push('-cp', vars.classpath);
    const fjvm = fabric.arguments ? expandArgs(fabric.arguments.jvm, vars, features) : [];
    const game = v.arguments ? expandArgs(v.arguments.game, vars, features)
      : String(v.minecraftArguments || '').split(' ').filter(Boolean).map(a => a.replace(/\$\{(\w+)\}/g, (m, k) => (k in vars ? vars[k] : m)));
    const fgame = fabric.arguments ? expandArgs(fabric.arguments.game, vars, features) : [];
    if (opts.fullscreen) game.push('--fullscreen');
    const lc = v.logging && v.logging.client;
    const logArg = lc && lc.argument && lc.file && fs.existsSync(path.join(this.assetsDir, 'log_configs', lc.file.id))
      ? [lc.argument.replace('${path}', path.join(this.assetsDir, 'log_configs', lc.file.id))] : [];
    const mem = Math.max(1024, opts.memoryMb || 3072);
    const args = [
      `-Xmx${mem}M`, `-Xms${Math.min(mem, 1024)}M`,
      '-XX:+UseG1GC', '-XX:+UnlockExperimentalVMOptions', '-XX:G1NewSizePercent=20', '-XX:G1ReservePercent=20',
      '-XX:MaxGCPauseMillis=50', '-XX:G1HeapRegionSize=32M',
      '-Dminecraft.launcher.brand=FzClient',
      ...logArg,
      ...(opts.jvmArgs ? opts.jvmArgs.split(/\s+/).filter(Boolean) : []),
      ...fjvm,
      ...vjvm,
      fabric.mainClass,
      ...game,
      ...fgame,
    ];
    const java = Game.javaBin(javaDir);
    const token = acc.accessToken;
    this.log('[launch] ' + java + ' ' + args.map(a => (token && token.length > 8 ? a.split(token).join('***') : a)).join(' '));
    const child = spawn(java, args, { cwd: this.gameDir, env: { ...process.env }, detached: false, windowsHide: false });
    try { child.stdin.end(); } catch {}
    if (opts.highPriority && child.pid) {
      try { require('os').setPriority(child.pid, require('os').constants.priority.PRIORITY_HIGH); } catch (e) { this.log('[launch] priority: ' + e.message); }
    }
    const onLog = opts.onLog || (() => {});
    const { StringDecoder } = require('string_decoder');
    for (const k of ['out', 'err']) {
      const dec = new StringDecoder('utf8');
      const plain = xmlLog();   // Mojang's log settings print XML events: shown as plain lines
      child['std' + k].on('data', d => { const s = plain(dec.write(d)); if (s) onLog(s, k); });
    }
    return child;
  }
}

module.exports = { ModernGame, xmlLog, rulesAllow, expandArgs, libKey, PERF_MODS };
