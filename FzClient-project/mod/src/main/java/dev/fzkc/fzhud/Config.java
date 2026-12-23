package dev.fzkc.fzhud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.hud.HudElement;
import net.minecraft.client.Minecraft;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Saves everything to .minecraft/config/fzclient.json:
 * every module's on/off + settings, and HUD element positions.
 */
public final class Config {
    private Config() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Charset UTF8 = Charset.forName("UTF-8");
    /**
     * Bump when a default needs to be re-applied to existing config files.
     * 4: the 2.0.9 module list (merged / split modules, see util/Relayout).
     */
    public static final int VERSION = 4;

    private static File file() {
        return new File(new File(Minecraft.getMinecraft().mcDataDir, "config"), "fzclient.json");
    }

    /** Settings from before the rename (FzHUD) are picked up once if there is no FzClient file yet. */
    public static File readFile() {
        File f = file();
        if (f.exists()) return f;
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp"); // a save that was cut off half-way
        if (tmp.exists()) return tmp;
        File old = new File(f.getParentFile(), "fzhud.json");
        return old.exists() ? old : f;
    }

    private static List<Module> allModules() {
        List<Module> all = new ArrayList<Module>(Modules.FEATURES);
        all.addAll(FzHud.elements);
        return all;
    }

    public static void load() {
        File f = readFile();
        if (!f.exists()) return;
        Reader r = null;
        try {
            r = new InputStreamReader(new FileInputStream(f), UTF8);
            JsonElement rootEl = new JsonParser().parse(r);
            if (!rootEl.isJsonObject()) return;
            JsonObject root = rootEl.getAsJsonObject();

            int version = root.has("version") ? root.get("version").getAsInt() : 1;
            JsonObject modules = root.has("modules") ? root.getAsJsonObject("modules") : new JsonObject();
            JsonObject elements = root.has("elements") ? root.getAsJsonObject("elements") : new JsonObject();
            migrate(version, modules, elements);
            for (Module m : allModules()) {
                if (!modules.has(m.id)) continue;
                JsonObject o = modules.getAsJsonObject(m.id);
                if (o.has("enabled") && m.toggleable) m.enabled = o.get("enabled").getAsBoolean();
                if (o.has("settings")) {
                    JsonObject st = o.getAsJsonObject("settings");
                    for (Setting s : m.settings) {
                        if (st.has(s.key)) s.load(st.get(s.key));
                    }
                }
            }

            // v2: Nametags now starts OFF because it clashed with other nametag mods
            if (version < 2) Modules.nametags.enabled = false;
            // v3: Snaplook's default moved from V (the VC push-to-talk default) to B; options.txt keeps the old V
            if (version < 3) dev.fzkc.fzhud.feature.Snaplook.moveOffV = true;

            // the VC HUDs the game drew until 2.0.3: their options go to the launcher, which draws them now
            dev.fzkc.fzhud.feature.LauncherLink.setLegacy(legacyHud(root, modules));

            if (root.has("keybinds") && root.get("keybinds").isJsonObject()) {
                dev.fzkc.fzhud.feature.KeyCombos.load(root.getAsJsonObject("keybinds"));
            }

            for (HudElement e : FzHud.elements) {
                if (!elements.has(e.id)) continue;
                JsonObject o = elements.getAsJsonObject(e.id);
                if (o.has("x")) e.relX = o.get("x").getAsFloat();
                if (o.has("y")) e.relY = o.get("y").getAsFloat();
                if (o.has("anchor")) {
                    int a = o.get("anchor").getAsInt();
                    if (a >= 0 && a <= 2) e.anchor = a;
                }
                // files from older versions kept scale/enabled here
                if (!modules.has(e.id)) {
                    if (o.has("scale")) e.scaleSetting.set(o.get("scale").getAsDouble());
                    if (o.has("enabled")) e.enabled = o.get("enabled").getAsBoolean();
                }
            }
        } catch (Exception ex) {
            System.err.println("[FzClient] Could not read config: " + ex);
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
        }
    }

    /**
     * Every move of saved values from older versions, on the file's "modules" and "elements" before they are read.
     * A file of this version is left as it is.
     */
    public static void migrate(int version, JsonObject modules, JsonObject elements) {
        if (!modules.has("chat")) migrateChat(modules);
        migrateGlass(modules);
        migrateSplit(modules);
        // v4: Performance / Unfocused FPS into Optimization (now Performance), Auto GL into Auto GG, Hurt Cam,
        // Levelhead and the Speedometer out of Low Fire, Nametags and the Clock
        if (version < 4) dev.fzkc.fzhud.util.Relayout.config(modules, elements);
        // the Nametags look choice: a changed bubble keeps its look ("カスタム"). Any version: it only runs while the
        // file has no "style" yet (every file saved since has one), so no version bump is needed
        dev.fzkc.fzhud.util.Relayout.nametagStyle(modules, "settings");
    }

    /**
     * The Discord VC / FzClient VC HUDs of 2.0.3 and older ("discordvc", "fzvc" in "modules"): whether they were on
     * and the Discord VC options, as the launcher keeps them ({"dvc":{"on","opts"},"vc":{"on"}}), or null when the
     * file has none. Kept as "legacyHud" until the launcher has them (LauncherLink); anything odd in them is left out
     * (the launcher checks every value again).
     */
    public static JsonObject legacyHud(JsonObject root, JsonObject modules) {
        try {
            if (root.has("legacyHud") && root.get("legacyHud").isJsonObject()) return root.getAsJsonObject("legacyHud");
            JsonObject d = modules.has("discordvc") && modules.get("discordvc").isJsonObject() ? modules.getAsJsonObject("discordvc") : null;
            JsonObject v = modules.has("fzvc") && modules.get("fzvc").isJsonObject() ? modules.getAsJsonObject("fzvc") : null;
            if (d == null && v == null) return null;
            JsonObject out = new JsonObject();
            if (d != null) {
                JsonObject st = d.has("settings") && d.get("settings").isJsonObject() ? d.getAsJsonObject("settings") : new JsonObject();
                JsonObject opts = new JsonObject();
                // old key -> the launcher's
                String[][] keys = {{"avatar", "avatar"}, {"names", "names"}, {"users", "users"}, {"maxusers", "max"}, {"self", "self"},
                        {"header", "header"}, {"live", "live"}, {"camera", "camera"}, {"opacity", "opacity"}, {"pillalpha", "pill"}};
                for (String[] k : keys) {
                    JsonElement e = st.get(k[0]);
                    if (e != null && e.isJsonPrimitive() && (e.getAsJsonPrimitive().isNumber() || e.getAsJsonPrimitive().isBoolean())) opts.add(k[1], e);
                }
                JsonObject dvc = new JsonObject();
                dvc.addProperty("on", flag(d, false));   // it started switched off
                dvc.add("opts", opts);
                out.add("dvc", dvc);
            }
            if (v != null) {
                JsonObject vc = new JsonObject();
                vc.addProperty("on", flag(v, true));
                out.add("vc", vc);
            }
            return out;
        } catch (Exception e) {
            return null;   // never worth a broken start
        }
    }

    private static boolean flag(JsonObject module, boolean def) {
        JsonElement e = module.get("enabled");
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() ? e.getAsBoolean() : def;
    }

    /**
     * Modules split out of Chat and Overlay in 2.0.7: new id, old id, then the setting keys that moved (same key in
     * both). A fixed list, not the modules' current settings, so a later setting with the same key is never pulled in.
     */
    public static final String[][] SPLIT = {
            {"translate", "chat", "translate", "trmode", "trscope", "trtarget", "trsendlang", "trprovider", "deeplkey",
                    "romaji", "romajiin", "romajikanji", "romajiascii", "romajidict"},
            {"chatalerts", "chat", "partysound", "mentionsound", "mentionwords", "mentionmark", "soundtype", "soundvolume",
                    "invitesound", "popupparty", "popupfriend", "popuppos", "popuptime", "voidsound", "voidparty", "voidtext", "voidpartyself"},
            {"recruit", "chat", "recruit", "recruit2", "recruit3", "recruit4", "recruitwords", "recruitexclude", "recruitdelay",
                    "recruitwait", "recruitnotice"},
            {"relay", "chat", "relay", "relayurl", "relayself"},
            {"cheatdetect", "playerstats", "cheat", "cheatns", "cheatab", "cheateg", "cheatsc", "cheatthreshold", "cheatcooldown",
                    "cheattab", "cheatnametag", "cheatchat", "cheatsound", "cheatkeep"},
    };

    /**
     * Once, for a file saved before the split: the moved settings and the old module's ON/OFF go to the new module
     * (Chat OFF keeps Translate, Chat Alerts, Recruit Pickup and Discord Relay OFF too). A file that already has the new
     * module is left alone, so this only ever runs once. The old keys stay in the old module until the next save.
     */
    public static void migrateSplit(JsonObject modules) {
        for (String[] row : SPLIT) {
            try {
                if (modules.has(row[0])) continue;
                JsonElement oldEl = modules.get(row[1]);
                if (oldEl == null || !oldEl.isJsonObject()) continue;
                JsonObject old = oldEl.getAsJsonObject();
                JsonObject moved = new JsonObject();
                JsonElement en = old.get("enabled");
                if (en != null && en.isJsonPrimitive() && en.getAsJsonPrimitive().isBoolean()) moved.add("enabled", en);
                JsonObject st = new JsonObject();
                JsonElement os = old.get("settings");
                if (os != null && os.isJsonObject()) {
                    for (int i = 2; i < row.length; i++) {
                        JsonElement v = os.getAsJsonObject().get(row[i]);
                        if (v != null) st.add(row[i], v);
                    }
                }
                moved.add("settings", st);
                modules.add(row[0], moved);
            } catch (Exception e) {
                System.err.println("[FzClient] Could not move " + row[0] + " settings: " + e);
            }
        }
    }

    /** The five chat modules became one "chat" module: carry their on/off states and settings over. */
    /**
     * "Liquid Glass UI" used to be switched ON/OFF as a module; it is now the "UI" page (always on) and the glass
     * look is its own switch. An old file with the module OFF keeps the classic look.
     */
    private static void migrateGlass(JsonObject modules) {
        if (!modules.has("glassui")) return;
        JsonObject o = modules.getAsJsonObject("glassui");
        JsonObject st = o.has("settings") ? o.getAsJsonObject("settings") : new JsonObject();
        if (o.has("enabled") && !st.has("glass") && !st.has("style")) st.add("glass", o.get("enabled"));
        // the glass ON/OFF switch became the "スタイル" choice (0 = liquid glass, 1 = classic, 2 = light: once "dashboard", now neo-brutalism)
        if (st.has("glass") && !st.has("style")) {
            boolean glass = true;
            try { glass = st.get("glass").getAsBoolean(); } catch (Exception ignored) { }
            st.addProperty("style", glass ? 0 : 1);
        }
        o.add("settings", st);
    }

    private static void migrateChat(JsonObject modules) {
        JsonObject st = new JsonObject();
        // old module id, old key -> new key
        String[][] map = {
                {"smoothchat", "speed", "smoothspeed"},
                {"chattweaks", "timestamps", "timestamps"}, {"chattweaks", "seconds", "seconds"},
                {"chattweaks", "compact", "compact"}, {"chattweaks", "copy", "copy"},
                {"translator", "mode", "trmode"}, {"translator", "scope", "trscope"}, {"translator", "target", "trtarget"},
                {"translator", "sendlang", "trsendlang"}, {"translator", "provider", "trprovider"}, {"translator", "deeplkey", "deeplkey"},
                {"chathistory", "keep", "keep"}, {"chathistory", "sent", "sent"}, {"chathistory", "restore", "restore"},
                {"chathistory", "lines", "lines"}, {"chathistory", "log", "log"},
                {"ime", "mode", "imemode"}, {"ime", "cmdascii", "cmdascii"}, {"ime", "auto", "imeauto"}, {"ime", "send", "imesend"},
        };
        boolean any = false;
        for (String[] m : map) {
            JsonObject old = modules.has(m[0]) ? modules.getAsJsonObject(m[0]) : null;
            if (old == null || !old.has("settings")) continue;
            JsonObject os = old.getAsJsonObject("settings");
            if (os.has(m[1])) {
                st.add(m[2], os.get(m[1]));
                any = true;
            }
        }
        // each old module's ON/OFF becomes that section's switch
        String[][] on = {{"smoothchat", "smooth"}, {"translator", "translate"}, {"chathistory", "history"}, {"ime", "ime"}};
        for (String[] m : on) {
            if (modules.has(m[0]) && modules.getAsJsonObject(m[0]).has("enabled")) {
                st.add(m[1], modules.getAsJsonObject(m[0]).get("enabled"));
                any = true;
            }
        }
        // Chat Tweaks had no switches of its own: if it was off, its options were effectively off
        if (modules.has("chattweaks") && modules.getAsJsonObject("chattweaks").has("enabled")
                && !modules.getAsJsonObject("chattweaks").get("enabled").getAsBoolean()) {
            for (String k : new String[]{"timestamps", "compact", "copy"}) st.addProperty(k, false);
        }
        if (!any) return;
        JsonObject chat = new JsonObject();
        chat.addProperty("enabled", true);
        chat.add("settings", st);
        modules.add("chat", chat);
    }

    /** JSON of the last save, written or on its way (skip writing when nothing changed); null after one that failed. */
    private static volatile String lastSaved;
    private static final dev.fzkc.fzhud.util.FileJobs.Newest<String> FILE = new dev.fzkc.fzhud.util.FileJobs.Newest<String>(Config::write);

    /** Takes the settings as they are now; the file is written in the background (closing a menu must not wait for it). */
    public static void save() {
        JsonObject root = snapshot();

        // nothing changed since the last save -> don't touch the disk (menus save every time they close)
        String json = GSON.toJson(root);
        if (json.equals(lastSaved)) return;
        lastSaved = json;
        FILE.write(json);
    }

    /** What save() writes, as JSON (nothing is written). */
    public static JsonObject snapshot() {
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        JsonObject modules = new JsonObject();
        for (Module m : allModules()) {
            JsonObject o = new JsonObject();
            o.addProperty("enabled", m.enabled);
            JsonObject st = new JsonObject();
            for (Setting s : m.settings) st.add(s.key, s.save());
            o.add("settings", st);
            modules.add(m.id, o);
        }
        root.add("modules", modules);

        JsonObject elements = new JsonObject();
        for (HudElement e : FzHud.elements) {
            JsonObject o = new JsonObject();
            o.addProperty("x", e.relX);
            o.addProperty("y", e.relY);
            o.addProperty("anchor", e.anchor);
            elements.add(e.id, o);
        }
        root.add("elements", elements);
        root.add("keybinds", dev.fzkc.fzhud.feature.KeyCombos.save());   // second keys and Ctrl / Shift / Alt
        JsonObject legacyHud = dev.fzkc.fzhud.feature.LauncherLink.legacy();
        if (legacyHud != null) root.add("legacyHud", legacyHud);   // until the launcher has taken it
        return root;
    }

    private static void write(String json) {
        // write to a temp file and swap it in, so a crash mid-write can't leave a broken config
        File f = file();
        f.getParentFile().mkdirs();
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        Writer w = null;
        try {
            w = new OutputStreamWriter(new FileOutputStream(tmp), UTF8);
            w.write(json);
            w.close();
            w = null;
            dev.fzkc.fzhud.util.FileJobs.replace(tmp, f);
        } catch (Exception ex) {
            lastSaved = null;   // the next save writes, changed or not
            System.err.println("[FzClient] Could not save config: " + ex);
        } finally {
            if (w != null) try { w.close(); } catch (Exception ignored) {}
        }
    }
}
