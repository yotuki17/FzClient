'use strict';
// Installs everything Minecraft 1.8.9 + Forge + FzClient needs (from the official servers) and starts the game.
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { spawn, spawnSync } = require('child_process');
const AdmZip = require('adm-zip');

/** A Mac (Apple Silicon or Intel). Minecraft 1.8.9's LWJGL 2 only has Intel Mac files, so the game runs on an
 *  Intel Java 8; on an M-chip Mac macOS runs it through Rosetta 2. */
const MAC = process.platform === 'darwin';
/** The OS name in Mojang's library rules / natives. */
const MOJANG_OS = MAC ? 'osx' : 'windows';
const { getJson, download, downloadAll, isValid } = require('./http');

const MC_VERSION = '1.8.9';
const FORGE_VERSION = '1.8.9-11.15.1.2318-1.8.9';
const VERSION_MANIFESTS = ['https://piston-meta.mojang.com/mc/game/version_manifest_v2.json',
  'https://launchermeta.mojang.com/mc/game/version_manifest_v2.json'];
const JAVA_MANIFESTS = ['https://piston-meta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json',
  'https://launchermeta.mojang.com/v1/products/java-runtime/2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json'];

/** First URL that answers. */
async function getJsonAny(urls) {
  let last;
  for (const u of urls) {
    try { return await getJson(u); } catch (e) { last = e; }
  }
  throw last;
}
/** The newest Java 8 from Eclipse Temurin: same Java as Mojang's 8u51, ten years of fixes newer (GC pauses, speed). */
const TEMURIN_8 = 'https://api.adoptium.net/v3/assets/latest/8/hotspot?architecture=x64&image_type=jre&os=' + (MAC ? 'mac' : 'windows') + '&vendor=eclipse';
/** Mojang's Java 8 for this system (there is no Apple Silicon one: the Intel one runs under Rosetta). */
const MOJANG_JAVA_KEY = MAC ? 'mac-os' : 'windows-x64';
const GPU_PREFS = 'HKCU\\Software\\Microsoft\\DirectX\\UserGpuPreferences';
const LIBRARIES = 'https://libraries.minecraft.net/';
const RESOURCES = 'https://resources.download.minecraft.net/';
const FORGE_MAVEN = 'https://maven.minecraftforge.net/';
const MAVEN_CENTRAL = 'https://repo1.maven.org/maven2/';

/** Maven coordinate "group:artifact:version[:classifier]" -> relative path. */
function mavenPath(name, classifier) {
  const parts = name.split(':');
  const [group, artifact, version] = parts;
  const cls = classifier || parts[3];
  return `${group.replace(/\./g, '/')}/${artifact}/${version}/${artifact}-${version}${cls ? '-' + cls : ''}.jar`;
}

/** Vanilla library rules (os allow / disallow) for this system. */
function allowed(lib) {
  if (!lib.rules) return true;
  let ok = false;
  for (const r of lib.rules) {
    const matches = !r.os || r.os.name === MOJANG_OS;
    if (matches) ok = r.action === 'allow';
  }
  return ok;
}

class Game {
  /** dirs: { root (shared files), gameDir (saves / mods / options) } */
  constructor(dirs, log) {
    this.root = dirs.root;
    this.gameDir = dirs.gameDir;
    this.log = log || (() => {});
    this.libDir = path.join(this.root, 'libraries');
    this.assetsDir = path.join(this.root, 'assets');
    this.versionDir = path.join(this.root, 'versions', MC_VERSION);
    this.legacyDir = path.join(this.root, 'runtime', 'jre-legacy');
    this.temurinDir = path.join(this.root, 'runtime', 'temurin-8');
    // Temurin once it is installed, else Mojang's Java 8 (installJava decides for real)
    this.runtimeDir = this.javaReady(this.temurinDir) ? this.temurinDir : this.legacyDir;
    this.nativesDir = path.join(this.root, 'natives', MC_VERSION);
  }

  // ------------------------------------------------------------------ vanilla

  async vanillaJson() {
    const cache = path.join(this.versionDir, MC_VERSION + '.json');
    try {
      const manifest = await getJsonAny(VERSION_MANIFESTS);
      const v = manifest.versions.find(x => x.id === MC_VERSION);
      await download(v.url, cache, v.sha1);
    } catch (e) {
      if (!fs.existsSync(cache)) throw e; // offline: use what we have
    }
    return JSON.parse(fs.readFileSync(cache, 'utf8'));
  }

  async installVanilla(progress) {
    const v = await this.vanillaJson();
    const jobs = [];
    // client jar
    jobs.push({ urls: [v.downloads.client.url], file: path.join(this.versionDir, MC_VERSION + '.jar'),
      sha1: v.downloads.client.sha1, size: v.downloads.client.size });
    // libraries (+ this system's natives)
    const natives = [];
    for (const lib of v.libraries) {
      if (!allowed(lib)) continue;
      const d = lib.downloads || {};
      if (d.artifact) {
        jobs.push({ urls: [d.artifact.url], file: path.join(this.libDir, d.artifact.path), sha1: d.artifact.sha1, size: d.artifact.size });
      }
      if (lib.natives && lib.natives[MOJANG_OS]) {
        const key = lib.natives[MOJANG_OS].replace('${arch}', '64');
        const n = d.classifiers && d.classifiers[key];
        if (n) {
          const file = path.join(this.libDir, n.path);
          jobs.push({ urls: [n.url], file, sha1: n.sha1, size: n.size });
          natives.push({ file, exclude: (lib.extract && lib.extract.exclude) || ['META-INF/'] });
        }
      }
    }
    // assets
    const idx = v.assetIndex;
    const idxFile = path.join(this.assetsDir, 'indexes', idx.id + '.json');
    await download(idx.url, idxFile, idx.sha1).catch(e => { if (!fs.existsSync(idxFile)) throw e; });
    const objects = JSON.parse(fs.readFileSync(idxFile, 'utf8')).objects;
    for (const k of Object.keys(objects)) {
      const o = objects[k];
      const sub = o.hash.substring(0, 2) + '/' + o.hash;
      jobs.push({ urls: [RESOURCES + sub], file: path.join(this.assetsDir, 'objects', sub), sha1: o.hash, size: o.size });
    }
    await downloadAll(jobs, (d, t, bd, bt) => progress('Minecraft 1.8.9', d, t, bd, bt));
    this.extractNatives(natives);
    return v;
  }

  extractNatives(natives) {
    fs.mkdirSync(this.nativesDir, { recursive: true });
    for (const n of natives) {
      const zip = new AdmZip(n.file);
      for (const e of zip.getEntries()) {
        if (e.isDirectory || n.exclude.some(x => e.entryName.startsWith(x))) continue;
        const out = path.join(this.nativesDir, path.basename(e.entryName));
        if (!fs.existsSync(out)) fs.writeFileSync(out, e.getData());
      }
    }
  }

  // ------------------------------------------------------------------ Forge

  async installForge(progress) {
    const forgeJar = path.join(this.libDir, mavenPath('net.minecraftforge:forge:' + FORGE_VERSION));
    const universal = `${FORGE_MAVEN}net/minecraftforge/forge/${FORGE_VERSION}/forge-${FORGE_VERSION}-universal.jar`;
    if (!(await isValid(forgeJar))) {
      progress('Forge', 0, 1, 0, 0);
      await download([universal], forgeJar);
    }
    // the universal jar carries its own version.json (library list, main class, arguments);
    // if it doesn't, the installer's install_profile.json has the same thing under "versionInfo"
    let fv;
    const inJar = new AdmZip(forgeJar).getEntry('version.json');
    if (inJar) {
      fv = JSON.parse(inJar.getData().toString('utf8'));
    } else {
      const inst = path.join(this.root, 'cache', `forge-${FORGE_VERSION}-installer.jar`);
      if (!(await isValid(inst))) await download([`${FORGE_MAVEN}net/minecraftforge/forge/${FORGE_VERSION}/forge-${FORGE_VERSION}-installer.jar`], inst);
      fv = JSON.parse(new AdmZip(inst).readAsText('install_profile.json')).versionInfo;
    }
    const jobs = [];
    fv.libraries = fv.libraries.filter(l => l.clientreq !== false); // server-only libraries (jline) aren't needed
    for (const lib of fv.libraries) {
      if (lib.name.startsWith('net.minecraftforge:forge:')) continue;
      const rel = mavenPath(lib.name);
      const file = path.join(this.libDir, rel);
      const urls = [];
      if (lib.url) urls.push(lib.url.replace(/^https?:\/\/files\.minecraftforge\.net\/maven\//, FORGE_MAVEN).replace(/\/?$/, '/') + rel);
      urls.push(LIBRARIES + rel, FORGE_MAVEN + rel, MAVEN_CENTRAL + rel);
      jobs.push({ urls: [...new Set(urls)], file, sha1: lib.checksums && lib.checksums.length === 1 ? lib.checksums[0] : undefined });
    }
    await downloadAll(jobs, (d, t) => progress('Forge', d, t, 0, 0));
    return fv;
  }

  // ------------------------------------------------------------------ Java 8 (Temurin, or Mojang's own runtime)

  /** Java's home inside a runtime folder: the folder itself on Windows, Contents/Home of the bundle on a Mac. */
  static javaHome(dir) {
    if (!MAC) return dir;
    for (const sub of ['jre.bundle/Contents/Home', 'Contents/Home', '']) {
      const home = path.join(dir, sub);
      if (fs.existsSync(path.join(home, 'bin', 'java'))) return home;
    }
    return path.join(dir, 'Contents', 'Home');
  }

  /** The java program that starts Java (javaw.exe / bin/java). */
  static javaBin(dir) {
    return MAC ? path.join(Game.javaHome(dir), 'bin', 'java') : path.join(dir, 'bin', 'javaw.exe');
  }

  /** Java under its own name, so Discord (and Task Manager) see "FzClient.exe" instead of a generic javaw.exe. */
  javaExe() {
    if (MAC) return Game.javaBin(this.runtimeDir);   // a copy would lose its place next to libjli
    return path.join(this.runtimeDir, 'bin', 'FzClient.exe');
  }

  /** Keeps bin/FzClient.exe an exact copy of bin/javaw.exe (Java runs fine under another name). */
  ensureNamedJava() {
    if (MAC) return;
    const src = path.join(this.runtimeDir, 'bin', 'javaw.exe');
    const dst = this.javaExe();
    if (!fs.existsSync(src)) return;
    if (fs.existsSync(dst) && fs.statSync(dst).size === fs.statSync(src).size) return;
    fs.copyFileSync(src, dst);
  }

  javaReady(dir) {
    return fs.existsSync(path.join(dir, '.fz-ok')) && fs.existsSync(Game.javaBin(dir))
      && !this.temurinBlocked(dir);
  }

  /**
   * True while a Java is set aside after failing to start the game (.fz-failed). Only for a day: then it is tried
   * again, so one bad start (a mod, a full disk, a game closed at once) does not keep the old Java for good.
   */
  temurinBlocked(dir) {
    const mark = path.join(dir, '.fz-failed');
    let age;
    try { age = Date.now() - fs.statSync(mark).mtimeMs; } catch { return false; }
    if (age < Game.FAILED_FOR) return true;
    try {
      fs.rmSync(mark, { force: true });
      fs.rmSync(path.join(dir, '.fz-fails'), { force: true });
    } catch { return true; }
    this.log('[java] trying Temurin again (set aside ' + Math.round(age / 3600000) + ' h ago)');
    this.unblocked = true;   // installTemurin brings over a GPU choice made for Mojang's Java in the meantime
    return false;
  }

  /** Temurin 8 when it can be had (FZ_MOJANG_JAVA=1 keeps Mojang's), else Mojang's Java 8. */
  async installJava(progress) {
    if (MAC) checkRosetta();
    if (process.env.FZ_MOJANG_JAVA !== '1' && await this.installTemurin(progress)) return;
    this.runtimeDir = this.legacyDir;
    await this.installMojangJava(progress);
  }

  /** Downloads Temurin's package (checked with its SHA-256) and unpacks it into tmp; returns the folder with the Java. */
  async unpackTemurin(pkg, progress, tmp, zipFile) {
    progress('Java 8', 0, 1, 0, pkg.size || 0);
    await download(pkg.link, zipFile);
    const got = crypto.createHash('sha256').update(fs.readFileSync(zipFile)).digest('hex');
    if (got !== String(pkg.checksum).toLowerCase()) throw new Error('checksum mismatch');
    fs.rmSync(tmp, { recursive: true, force: true });
    if (MAC) {
      // macOS' own tar keeps the programs runnable (adm-zip would drop that)
      fs.mkdirSync(tmp, { recursive: true });
      const t = spawnSync('/usr/bin/tar', ['-xzf', zipFile, '-C', tmp], { encoding: 'utf8' });
      if (t.status !== 0) throw new Error('tar: ' + (t.stderr || t.status));
    } else {
      new AdmZip(zipFile).extractAllTo(tmp, true);
    }
    // the archive holds one folder ("jdk8u512-b09-jre") with bin/javaw.exe (Mac: Contents/Home/bin/java) inside
    if (fs.existsSync(Game.javaBin(tmp))) return tmp;
    const sub = fs.readdirSync(tmp).map(n => path.join(tmp, n)).find(p => fs.existsSync(Game.javaBin(p)));
    if (!sub) throw new Error('java not in the archive');
    return sub;
  }

  /** True when a program from this folder is running (or when that can't be told, to be safe). */
  javaInUse(dir) {
    try {
      const want = path.resolve(dir).toLowerCase() + path.sep;
      let paths;
      if (MAC) {
        const r = spawnSync('/bin/ps', ['-axo', 'comm='], { encoding: 'utf8' });
        if (r.status !== 0) return true;
        paths = r.stdout.split('\n');
      } else {
        const r = spawnSync('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command',
          // UTF-8 out, so a Japanese user name in the path compares right
          '[Console]::OutputEncoding = [Text.Encoding]::UTF8; (Get-CimInstance Win32_Process).ExecutablePath'],{ encoding: 'utf8', windowsHide: true, timeout: 15000 });
        if (r.status !== 0) return true;
        paths = r.stdout.split(/\r?\n/);
      }
      return paths.some(p => p.trim().toLowerCase().startsWith(want));
    } catch {
      return true;
    }
  }

  /** "jdk8u512-b09" -> a number that grows with every Temurin 8 release (0 when it can't be read). */
  static temurinBuild(name) {
    const m = /8u(\d+)-b(\d+)/.exec(String(name || ''));
    return m ? Number(m[1]) * 1000 + Number(m[2]) : 0;
  }

  /**
   * Fetches a newer Temurin 8 release (security fixes) into temurin-8.new, in the background while the game
   * plays: nothing waits for it. Checked at most every 6 hours (also after a failure, so a broken download is not
   * repeated on every start). The next start puts it in place (applyTemurinUpdate).
   */
  async updateTemurin() {
    if (Game.temurinUpdating) return;
    const dir = this.temurinDir;
    const stamp = path.join(dir, '.fz-checked');
    try { if (Date.now() - fs.statSync(stamp).mtimeMs < 6 * 3600 * 1000) return; } catch {}
    Game.temurinUpdating = true;
    const next = dir + '.new', tmp = dir + '.dl';
    const zipFile = path.join(this.root, 'runtime', MAC ? 'temurin-8-update.tar.gz' : 'temurin-8-update.zip');
    try {
      const list = await getJson(TEMURIN_8);
      try { fs.writeFileSync(stamp, String(Date.now())); } catch {}
      let have = '';
      try { have = fs.readFileSync(path.join(dir, '.fz-ok'), 'utf8').trim(); } catch {}
      const latest = list && list[0] && list[0].release_name;
      const pkg = list && list[0] && list[0].binary && list[0].binary.package;
      if (!latest || !pkg || !pkg.link || !pkg.checksum) return;
      if (Game.temurinBuild(latest) <= Game.temurinBuild(have)) return;
      if (this.javaReady(next) && Game.temurinBuild(fs.readFileSync(path.join(next, '.fz-ok'), 'utf8')) >= Game.temurinBuild(latest)) return;
      this.log('[java] downloading Temurin ' + latest + ' (now ' + have + '), used from the next start');
      const home = await this.unpackTemurin(pkg, () => {}, tmp, zipFile);
      fs.rmSync(next, { recursive: true, force: true });
      fs.renameSync(home, next);
      fs.writeFileSync(path.join(next, '.fz-ok'), latest);
      this.log('[java] Temurin ' + latest + ' is ready for the next start');
    } catch (e) {
      this.log('[java] Temurin update failed (tried again later): ' + (e && e.message));
      try { fs.rmSync(next, { recursive: true, force: true }); } catch {}
    } finally {
      for (const p of [tmp, zipFile]) { try { fs.rmSync(p, { recursive: true, force: true }); } catch {} }
      Game.temurinUpdating = false;
    }
  }

  /**
   * Puts a downloaded newer Temurin (temurin-8.new) in place, before the game starts. Only when no program runs
   * from the current one (a game still open would break if its files moved). If the swap can't finish, the old
   * Java goes back. Quick: two folder renames.
   */
  applyTemurinUpdate() {
    const dir = this.temurinDir, next = dir + '.new', old = dir + '.old';
    if (Game.temurinUpdating || !fs.existsSync(next)) return;
    try {
      const build = d => Game.temurinBuild(fs.readFileSync(path.join(d, '.fz-ok'), 'utf8'));
      if (!this.javaReady(next) || build(next) <= build(dir)) {
        fs.rmSync(next, { recursive: true, force: true });
        return;
      }
      if (this.javaInUse(dir)) {
        this.log('[java] a game is still running on the old Temurin: the update waits for the next start');
        return;
      }
      fs.rmSync(old, { recursive: true, force: true });
      fs.renameSync(dir, old);
      try {
        fs.renameSync(next, dir);
      } catch (e) {
        fs.renameSync(old, dir);
        throw e;
      }
      try { fs.rmSync(old, { recursive: true, force: true }); } catch {}
      this.log('[java] now using Temurin ' + fs.readFileSync(path.join(dir, '.fz-ok'), 'utf8'));
    } catch (e) {
      this.log('[java] Temurin update not put in place (next start): ' + (e && e.message));
    }
  }

  /** Downloads the newest Temurin 8 JRE (checked with its SHA-256) and keeps it up to date. False when it can't. */
  async installTemurin(progress) {
    const dir = this.temurinDir;
    // the game failed to start with it twice in a row: Mojang's Java for a day (temurinBlocked)
    if (this.temurinBlocked(dir)) return false;
    // left over from an update that was cut off: the old Java goes back if the new one never took its place
    try {
      if (!fs.existsSync(dir) && this.javaReady(dir + '.old')) fs.renameSync(dir + '.old', dir);
      else fs.rmSync(dir + '.old', { recursive: true, force: true });
    } catch {}
    if (this.javaReady(dir)) {
      this.applyTemurinUpdate();
      if (this.javaReady(dir)) {
        this.runtimeDir = dir;
        this.ensureNamedJava();
        // back from a day on Mojang's Java: the GPU set for it (最適化 page) goes with the game
        if (this.unblocked && !MAC) this.copyGpuChoice(path.join(this.legacyDir, 'bin', 'FzClient.exe'), this.javaExe());
        this.unblocked = false;
        this.updateTemurin().catch(() => {});   // in the background: the game does not wait
        return true;
      }
    }
    const zipFile = path.join(this.root, 'runtime', MAC ? 'temurin-8.tar.gz' : 'temurin-8.zip');
    const tmp = dir + '.tmp';
    try {
      const list = await getJson(TEMURIN_8);
      const pkg = list && list[0] && list[0].binary && list[0].binary.package;
      if (!pkg || !pkg.link || !pkg.checksum) throw new Error('no Temurin 8 package');
      const home = await this.unpackTemurin(pkg, progress, tmp, zipFile);
      fs.rmSync(dir, { recursive: true, force: true });
      fs.renameSync(home, dir);
      fs.writeFileSync(path.join(dir, '.fz-ok'), list[0].release_name || 'ok');
      progress('Java 8', 1, 1, pkg.size || 0, pkg.size || 0);
      this.runtimeDir = dir;
      this.ensureNamedJava();
      if (!MAC) this.copyGpuChoice(path.join(this.legacyDir, 'bin', 'FzClient.exe'), this.javaExe());
      this.log('[java] using Temurin ' + (list[0].release_name || ''));
      return true;
    } catch (e) {
      this.log('[java] Temurin 8 could not be installed, using Mojang Java 8: ' + (e && e.message));
      return false;
    } finally {
      try { fs.rmSync(tmp, { recursive: true, force: true }); } catch {}
      try { fs.rmSync(zipFile, { force: true }); } catch {}
    }
  }

  /** Windows keeps the graphics card choice per program: the new Java gets the one the old Java had. */
  copyGpuChoice(fromExe, toExe) {
    try {
      const q = spawnSync('reg', ['query', GPU_PREFS, '/v', fromExe], { encoding: 'utf8', windowsHide: true });
      const m = q.status === 0 && /REG_SZ\s+(.+)\s*$/m.exec(q.stdout || '');
      if (!m) return;
      spawnSync('reg', ['add', GPU_PREFS, '/v', toExe, '/t', 'REG_SZ', '/d', m[1].trim(), '/f'], { windowsHide: true });
    } catch {}
  }

  async installMojangJava(progress) {
    const marker = path.join(this.runtimeDir, '.fz-ok');
    if (fs.existsSync(marker) && fs.existsSync(Game.javaBin(this.runtimeDir))) {
      this.ensureNamedJava();
      return;
    }
    const all = await getJsonAny(JAVA_MANIFESTS);
    const entry = all[MOJANG_JAVA_KEY] && all[MOJANG_JAVA_KEY]['jre-legacy'] && all[MOJANG_JAVA_KEY]['jre-legacy'][0];
    if (!entry) throw new Error('Java 8 runtime not found');
    const files = (await getJson(entry.manifest.url)).files;
    const jobs = [], runnable = [], links = [];
    for (const rel of Object.keys(files)) {
      const f = files[rel];
      const out = path.join(this.runtimeDir, rel);
      if (f.type === 'directory') { fs.mkdirSync(out, { recursive: true }); continue; }
      if (f.type === 'link' && MAC && f.target) { links.push([out, f.target]); continue; }
      if (f.type !== 'file') continue;
      const raw = f.downloads.raw;
      jobs.push({ urls: [raw.url], file: out, sha1: raw.sha1, size: raw.size });
      if (f.executable) runnable.push(out);
    }
    await downloadAll(jobs, (d, t, bd, bt) => progress('Java 8', d, t, bd, bt));
    if (MAC) {
      for (const file of runnable) { try { fs.chmodSync(file, 0o755); } catch {} }
      for (const [file, target] of links) {
        try { fs.rmSync(file, { force: true }); fs.mkdirSync(path.dirname(file), { recursive: true }); fs.symlinkSync(target, file); } catch {}
      }
    }
    fs.writeFileSync(marker, entry.version ? entry.version.name : 'ok');
    this.ensureNamedJava();
  }

  // ------------------------------------------------------------------ FzClient + mods

  /** Puts the bundled FzClient jar into mods/ (replacing older FzClient / FzHUD jars). */
  installFzClient(bundledJar) {
    const mods = path.join(this.gameDir, 'mods');
    fs.mkdirSync(mods, { recursive: true });
    const target = path.join(mods, 'FzClient.jar');
    for (const f of fs.readdirSync(mods)) {
      if (/^(fzclient|fzhud)-.*\.jar$/i.test(f)) fs.renameSync(path.join(mods, f), path.join(mods, f + '.old'));
    }
    const want = fs.readFileSync(bundledJar);
    const same = fs.existsSync(target) && crypto.createHash('sha1').update(fs.readFileSync(target)).digest('hex')
      === crypto.createHash('sha1').update(want).digest('hex');
    if (!same) fs.writeFileSync(target, want);
    this.installFzClientOpt(bundledJar);
  }

  /** Puts the bundled FzClientOpt (performance mod) into mods/. Respects a user-disabled copy. */
  installFzClientOpt(bundledJar) {
    // next to the jar in use, or in the install folder (the jar may come from an update download)
    const opt = [path.join(path.dirname(bundledJar), 'fzclientopt.jar'), path.join(process.resourcesPath || '', 'fzclientopt.jar')]
      .find(f => fs.existsSync(f));
    if (!opt) return;
    const mods = path.join(this.gameDir, 'mods');
    if (fs.existsSync(path.join(mods, 'FzClientOpt.jar.disabled'))) return;
    const target = path.join(mods, 'FzClientOpt.jar');
    // a copy put in by hand ("FzClientOpt-1.0.0.jar") would load twice: Forge stops with "Duplicate mods"
    for (const f of fs.readdirSync(mods)) {
      if (/^fzclientopt-.*\.jar$/i.test(f)) fs.renameSync(path.join(mods, f), path.join(mods, f + '.old'));
    }
    const want = fs.readFileSync(opt);
    const same = fs.existsSync(target) && crypto.createHash('sha1').update(fs.readFileSync(target)).digest('hex')
      === crypto.createHash('sha1').update(want).digest('hex');
    if (!same) fs.writeFileSync(target, want);
  }

  // ------------------------------------------------------------------ launch

  /**
   * A Mac: the game's fullscreen can show nothing but a white screen there, and the game remembers it in
   * options.txt ("fullscreen:true", after F11 or the video settings), so every start was white from then on.
   * The remembered fullscreen is turned off before each start; FzClient refuses it while the game starts as well.
   */
  startInWindow() {
    const file = path.join(this.gameDir, 'options.txt');
    try {
      const text = fs.readFileSync(file, 'utf8');
      const fixed = text.replace(/^fullscreen:true[ \t]*(\r?)$/m, 'fullscreen:false$1');
      if (fixed === text) return;
      fs.writeFileSync(file, fixed);
      this.log('[launch] options.txt: fullscreen turned off (a Mac starts the game in its window)');
    } catch { /* no options.txt yet */ }
  }

  buildClasspath(vanilla, forge) {
    const seen = new Set();
    const cp = [];
    const add = (name, file) => {
      const ga = name.split(':').slice(0, 2).join(':');
      if (seen.has(ga)) return;
      seen.add(ga);
      cp.push(file);
    };
    for (const lib of forge.libraries) add(lib.name, path.join(this.libDir, mavenPath(lib.name)));
    for (const lib of vanilla.libraries) {
      if (!allowed(lib) || lib.natives || !(lib.downloads && lib.downloads.artifact)) continue;
      add(lib.name, path.join(this.libDir, lib.downloads.artifact.path));
    }
    cp.push(path.join(this.versionDir, MC_VERSION + '.jar'));
    return cp;
  }

  /**
   * opts: { account: {name, uuid, accessToken, type}, memoryMb, width, height, fullscreen, jvmArgs, bundledJar,
   *         onProgress(stage, done, total, bytesDone, bytesTotal), onLog(text, stream) }
   * Resolves with the child process once Minecraft has started.
   */
  async launch(opts) {
    const progress = opts.onProgress || (() => {});
    await this.installJava(progress);
    const vanilla = await this.installVanilla(progress);
    const forge = await this.installForge(progress);
    this.installFzClient(opts.bundledJar);
    progress('起動中', 1, 1, 0, 0);

    fs.mkdirSync(this.gameDir, { recursive: true });
    const acc = opts.account;
    // Everything that changes from one start to the next goes to the game through its standard input, not on its
    // command line: Discord remembers a game you add by hand ("追加済みのゲーム") with its whole command line, so a
    // new token / ticket / link port every start meant it never knew the game again. It also keeps the Minecraft
    // token out of Task Manager and Discord's saved list, and (unlike environment variables) nothing the game opens
    // later inherits it. FzClient reads it once at start-up (LaunchGuard); FZCLIENT_STDIN tells it to.
    const handover = {};
    let token = acc.accessToken;
    if (token && token !== '0') {
      handover.token = token;
      token = Game.TOKEN_PLACEHOLDER;
    }
    const jvmExtras = [];
    for (const a of opts.jvmExtras || []) {
      const m = /^-Dfzclient\.(link|ticket)=(.*)$/.exec(a);
      if (m) handover[m[1]] = m[2];
      else jvmExtras.push(a);
    }
    const env = { ...process.env, FZCLIENT_STDIN: '1' };
    // (see optimize.js jvmTuning; what the player has in this variable already comes last and wins)
    if (opts.jvmTuning && opts.jvmTuning.length) {
      env._JAVA_OPTIONS = [...opts.jvmTuning, process.env._JAVA_OPTIONS].filter(Boolean).join(' ');
      this.log('[launch] in _JAVA_OPTIONS: ' + opts.jvmTuning.join(' '));
    }
    const vars = {
      auth_player_name: acc.name,
      version_name: FORGE_VERSION,
      game_directory: this.gameDir,
      assets_root: this.assetsDir,
      assets_index_name: vanilla.assetIndex.id,
      auth_uuid: acc.uuid.replace(/-/g, ''),
      auth_access_token: token,
      user_properties: '{}',
      user_type: acc.type === 'msa' ? 'msa' : 'legacy',
    };
    const gameArgs = forge.minecraftArguments.split(' ').map(a => a.replace(/\$\{(\w+)\}/g, (m, k) => (k in vars ? vars[k] : m)));
    // a Mac always starts the game in its window (see startInWindow)
    if (MAC) this.startInWindow();
    // Forge (FMLTweaker) reads the game's arguments as "--name value" pairs and drops a "--fullscreen" with nothing
    // after it, so the setting never reached the game: the word after it makes it a pair (the game ignores the word)
    if (opts.fullscreen && !MAC) gameArgs.push('--fullscreen', 'true');
    else if (opts.width && opts.height) gameArgs.push('--width', String(opts.width), '--height', String(opts.height));

    const mem = Math.max(1024, opts.memoryMb || 3072);
    const jvm = [
      // "Java の最適化" (最適化 page): the whole heap from the start, so it never has to grow mid-game
      `-Xmx${mem}M`, `-Xms${opts.optimizeJvm ? mem : Math.min(mem, 1024)}M`,
      '-XX:+UseG1GC', '-XX:+UnlockExperimentalVMOptions', '-XX:G1NewSizePercent=20', '-XX:G1ReservePercent=20',
      '-XX:MaxGCPauseMillis=50', '-XX:G1HeapRegionSize=32M',
      ...(MAC ? [] : ['-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump']),
      // a Mac: the dock shows the game's name instead of "java" (LWJGL 2 must not get -XstartOnFirstThread)
      ...(MAC ? ['-Xdock:name=Minecraft 1.8.9 (FzClient)'] : []),
      `-Djava.library.path=${this.nativesDir}`,
      '-Dfml.ignoreInvalidMinecraftCertificates=true', '-Dfml.ignorePatchDiscrepancies=true',
      // no -Dminecraft.launcher.version: the launcher's version on the command line made Discord forget a hand-added
      // FzClient after every launcher update (nothing in the game reads it)
      '-Dminecraft.launcher.brand=FzClient',
      ...jvmExtras,
      ...(opts.jvmArgs ? opts.jvmArgs.split(/\s+/).filter(Boolean) : []),
      '-cp', this.buildClasspath(vanilla, forge).join(path.delimiter),
      forge.mainClass,
    ];
    const args = [...jvm, ...gameArgs];
    this.log('[launch] ' + this.javaExe() + ' ' + args.map(a => a === acc.accessToken ? '***' : a).join(' '));
    const child = spawn(this.javaExe(), args, { cwd: this.gameDir, env, detached: false, windowsHide: false });
    try {
      child.stdin.on('error', () => {});   // the game gone before it read: nothing to hand over then
      child.stdin.end(JSON.stringify(handover) + '\n');
    } catch (e) { this.log('[launch] handover: ' + e.message); }
    if (opts.highPriority && child.pid) {
      // "ゲームの優先度を高く" (最適化 page): Windows gives the game the CPU first
      try { require('os').setPriority(child.pid, require('os').constants.priority.PRIORITY_HIGH); } catch (e) { this.log('[launch] priority: ' + e.message); }
    }
    if (opts.affinityMask && child.pid && !MAC) {
      // "キャッシュの大きいコアで動かす" (最適化 page): Node has no call for this, Windows' own PowerShell does
      const ps = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command',
        `(Get-Process -Id ${child.pid}).ProcessorAffinity = [IntPtr]${Number(opts.affinityMask)}`], { windowsHide: true });
      ps.on('error', e => this.log('[launch] affinity: ' + e.message));
      ps.on('close', code => this.log('[launch] affinity 0x' + Number(opts.affinityMask).toString(16) + (code ? ' failed (' + code + ')' : ' set')));
    }
    // the last lines the game printed, for the log when it fails to start
    let tail = '';
    const keep = d => { tail = (tail + d.toString()).slice(-1500); };
    if (this.runtimeDir === this.temurinDir) {
      // a game that ends with an error within a minute and a half on Temurin, twice in a row: Mojang's Java for a
      // day (one failure can be anything: a mod, a full disk). A start that gets past that resets the count.
      const started = Date.now();
      const dir = this.temurinDir, fails = path.join(dir, '.fz-fails');
      const ok = setTimeout(() => { try { fs.rmSync(fails, { force: true }); } catch {} }, Game.FAST_FAIL);
      // a Mac: a Java that crashes ends on a signal (SIGABRT / SIGSEGV), not an exit code; "停止" in the launcher
      // (child.fzStopped) is not a crash
      child.on('exit', (code, signal) => {
        clearTimeout(ok);
        if (!(code || signal) || child.fzStopped || Date.now() - started >= Game.FAST_FAIL) {
          try { fs.rmSync(fails, { force: true }); } catch {}
          return;
        }
        // "in a row" = the last failure was a few minutes ago (a good start the launcher did not see to its
        // 90 seconds, because it was closed, then never reset the count)
        let n = 0;
        try {
          if (Date.now() - fs.statSync(fails).mtimeMs < Game.IN_A_ROW) n = parseInt(fs.readFileSync(fails, 'utf8'), 10) || 0;
        } catch {}
        n++;
        try { fs.writeFileSync(fails, String(n)); } catch {}
        // no secrets in the log: the session line, and the token itself (not an offline account's "0")
        let text = tail.replace(/\(Session ID is[^)\n]*\)?/g, '(Session ID is ***)');
        if (acc.accessToken && acc.accessToken.length > 8) text = text.split(acc.accessToken).join('***');
        const last = text.trim().split(/\r?\n/).slice(-6).join(' | ');
        this.log('[java] the game ended (' + (code || signal) + ') soon after starting on Temurin (' + n + ' in a row)'
          + (last ? ': ' + last : ''));
        if (n >= 2) {
          try { fs.writeFileSync(path.join(dir, '.fz-failed'), 'exit ' + (code || signal)); } catch {}
          this.log('[java] Mojang Java 8 for the next day, then Temurin again');
        }
      });
    }
    // onLog(text, 'out' / 'err'); a decoder per stream, so a character split between two chunks stays whole
    const onLog = opts.onLog || (() => {});
    const { StringDecoder } = require('string_decoder');
    for (const k of ['out', 'err']) {
      const dec = new StringDecoder('utf8');
      child['std' + k].on('data', d => { keep(d); const s = dec.write(d); if (s) onLog(s, k); });
    }
    return child;
  }
}

/**
 * An M-chip Mac runs the Intel Java 8 only with Rosetta 2 installed. Without it the game would fail with
 * "Bad CPU type in executable", so this says how to install it instead.
 */
function checkRosetta() {
  if (process.arch !== 'arm64') return;   // an Intel Mac runs it directly
  const r = spawnSync('/usr/bin/arch', ['-x86_64', '/usr/bin/true']);
  if (r.status === 0) return;
  const e = new Error('Rosetta 2 が入っていません。ターミナルで「softwareupdate --install-rosetta --agree-to-license」を実行してから、もう一度プレイを押してください');
  e.rosetta = true;
  throw e;
}

/** How long a Java that failed to start the game is set aside, and how soon an exit counts as failing to start. */
Game.FAILED_FOR = 24 * 3600 * 1000;
Game.FAST_FAIL = 90000;
/** Stands in for the Minecraft token on the command line; the real one comes through stdin (mod: LaunchGuard). */
Game.TOKEN_PLACEHOLDER = 'fzclient-env';
Game.IN_A_ROW = 15 * 60 * 1000;

module.exports = { Game, MC_VERSION, FORGE_VERSION, MAC };
