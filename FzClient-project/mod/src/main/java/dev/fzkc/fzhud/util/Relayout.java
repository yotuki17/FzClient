package dev.fzkc.fzhud.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;

/**
 * The module list of 2.0.9: values saved by older versions are moved to where they live now. One engine for both
 * shapes, so a config file and a share code from before always end up the same:
 * <ul>
 *   <li>config file ("modules": {id: {"enabled", "settings"}}, "elements": {id: {"x", "y", "anchor"}}), see {@link #config};</li>
 *   <li>share code after parsing ("m": {id: {"e", "s"}}, "p": {id: [x, y, anchor]}), see {@link #code}.</li>
 * </ul>
 * What moved:
 * <ul>
 *   <li>Performance + Unfocused FPS into Optimization, now called Performance (id "optimize"). Performance's ON/OFF is
 *       the "reduce" switch, Unfocused FPS's ON/OFF the "bgfps" switch, the module is ON when any of the three was. An
 *       Optimization that was OFF becomes its settings at their "do nothing" values; a Performance that was OFF gets
 *       its menu FPS cap back to "no limit" (it only applied while Performance was ON).</li>
 *   <li>Auto GL into Auto GG: each old ON/OFF becomes that half's switch ("gg", "gl"), the module is ON when either
 *       was (when both were OFF the switches keep their defaults, gg on and gl off); Auto GL's keys get a "gl" prefix.</li>
 *   <li>Hurt Cam out of "overlays" (now Low Fire) into its own module, ON when "overlays" was.</li>
 *   <li>Levelhead out of Nametags into its own module: the old "levelhead" switch is the module's ON/OFF.</li>
 *   <li>The Clock HUD's speed line is the Speedometer HUD: each line's old switch becomes that element's ON/OFF (when
 *       the Clock was ON), the colour and size are copied, and its place is the Clock's (one line lower when both
 *       were shown).</li>
 * </ul>
 * Missing values count as that version's default (a share code only holds what differs from the default). Running it
 * again on its own result changes nothing: each part is skipped once its new module or switch is there, and the old
 * modules and keys are always taken out. Removed ids (performance, bgfps, autogl) must never be used again.
 */
public final class Relayout {
    private Relayout() {}

    /**
     * Settings that moved, as they are: old module id, old key, new module id, new key. A moved slider keeps its
     * min / max / step / default (see {@link #OLD_SLIDERS}): an old FZ2 code stores a slider as a step count, which is
     * read with the new setting.
     */
    public static final String[][] MOVE = {
            {"performance", "titlefps", "optimize", "titlefps"},
            {"performance", "items", "optimize", "items"},
            {"performance", "mobs", "optimize", "mobs"},
            {"performance", "frames", "optimize", "frames"},
            {"performance", "cull", "optimize", "cull"},
            {"performance", "noweather", "optimize", "noweather"},
            {"performance", "noclouds", "optimize", "noclouds"},
            {"performance", "lobbyplayers", "optimize", "lobbyplayers"},
            {"performance", "noanim", "optimize", "noanim"},
            {"performance", "menufps", "optimize", "menufps"},
            {"bgfps", "limit", "optimize", "bglimit"},
            {"autogl", "text", "autogg", "gltext"},
            {"autogl", "at", "autogg", "glat"},
            {"autogl", "delay", "autogg", "gldelay"},
            {"autogl", "hypixel", "autogg", "glhypixel"},
            {"overlays", "hurtcam", "hurtcam", "hurtcam"},
            {"overlays", "kbfov", "hurtcam", "kbfov"},
            {"overlays", "kbfovtime", "hurtcam", "kbfovtime"},
            {"nametags", "levelheadself", "levelhead", "self"},
            {"nametags", "levelheadnet", "levelhead", "net"},
    };

    /** The sliders in {@link #MOVE} as 2.0.8 had them: "old id.old key", min, max, step, default. */
    public static final Object[][] OLD_SLIDERS = {
            {"performance.titlefps", 30.0, 260.0, 10.0, 120.0},
            {"performance.items", 4.0, 32.0, 2.0, 12.0},
            {"performance.mobs", 8.0, 64.0, 4.0, 32.0},
            {"performance.frames", 4.0, 64.0, 4.0, 24.0},
            {"performance.lobbyplayers", 0.0, 100.0, 5.0, 30.0},
            {"performance.menufps", 15.0, 240.0, 5.0, 240.0},
            {"bgfps.limit", 5.0, 60.0, 5.0, 15.0},
            {"autogl.at", 1.0, 5.0, 1.0, 5.0},
            {"autogl.delay", 0.0, 5.0, 0.05, 0.5},
            {"overlays.hurtcam", 0.0, 1.0, 0.05, 0.0},
            {"overlays.kbfov", -30.0, 30.0, 1.0, 10.0},
            {"overlays.kbfovtime", 0.2, 1.5, 0.05, 0.5},
    };

    /** Modules that no longer exist (their ON/OFF became a switch somewhere else). */
    public static final String[] REMOVED = {"performance", "bgfps", "autogl"};

    /** Old switches that became a module's ON/OFF or decide one: old module id, old key. */
    public static final String[][] FLAG_KEYS = {
            {"nametags", "levelhead"},
            {"clock", "clock"},
            {"clock", "speed"},
    };

    /** Settings copied (not moved) to a new module: old id, key, new id, key. */
    public static final String[][] COPY = {
            {"clock", "color", "speed", "color"},
            {"clock", "scale", "speed", "scale"},
    };

    /** Optimization OFF, as settings: what makes each of its old settings do nothing. */
    private static final Object[][] OPT_NEUTRAL = {
            {"holograms", false}, {"glerrors", false}, {"font", false}, {"sky", false}, {"itemcache", false},
            {"faststart", false}, {"noparticles", false}, {"noglint", false}, {"tiledist", 64}, {"maxparticles", 4000},
    };

    /** How far below the Clock the Speedometer goes when both lines were shown (a fraction of the screen height). */
    public static final float SPEED_LINE = 0.04f;

    /**
     * Every old name an older share code can hold that has no setting of its own any more: {old id, old key or null
     * for the module switch, new id, new key} (new id / key null when nothing takes the value as it is). Presets adds
     * these to its hash table so old codes decode into the old places, then {@link #code} moves them.
     */
    public static List<String[]> ghosts() {
        List<String[]> out = new ArrayList<String[]>();
        for (String id : REMOVED) out.add(new String[]{id, null, null, null});
        for (String[] m : MOVE) out.add(m.clone());
        for (String[] f : FLAG_KEYS) out.add(new String[]{f[0], f[1], null, null});
        return out;
    }

    // ------------------------------------------------------------------ entry points

    /** The "modules" and "elements" of a config file saved before 2.0.9 (version 3 or older). */
    public static void config(JsonObject modules, JsonObject elements) {
        if (modules == null) return;
        try {
            // a file so old that the HUD elements kept their ON/OFF and size in "elements" (Config.load reads those only
            // while "modules" has no entry for the element, and the rules below make one): the Clock's go to "modules" first
            if (!modules.has("clock") && elements != null && isObject(elements.get("clock"))) {
                JsonObject o = elements.getAsJsonObject("clock"), m = new JsonObject();
                if (o.has("enabled")) m.add("enabled", o.get("enabled"));
                if (o.has("scale")) {
                    JsonObject s = new JsonObject();
                    s.add("scale", o.get("scale"));
                    m.add("settings", s);
                }
                if (m.entrySet().size() > 0) modules.add("clock", m);
            }
            run(modules, "enabled", "settings", elements, false);
        } catch (Exception e) {
            System.err.println("[FzClient] Could not move settings to the new module list: " + e);
        }
    }

    /** The "m" and "p" of a share code made before 2.0.9 (no layout2 mark, and every FZ1 code). */
    public static void code(JsonObject mods, JsonObject pos) {
        if (mods == null) return;
        try {
            run(mods, "e", "s", pos, true);
        } catch (Exception e) {
            System.err.println("[FzClient] Could not move preset values to the new module list: " + e);
        }
    }

    // ------------------------------------------------------------------ the Nametags look (not part of 2.0.9)

    /**
     * Nametags' bubble settings as they were before the look choice ("style": 0 = latest Minecraft, 1 = custom), with
     * their old defaults: key, default. A colour is compared as "#RRGGBB" ("chroma" counts as changed).
     */
    public static final Object[][] TAG_BUBBLE_DEFAULTS = {
            {"bgmode", 0}, {"bgcolor", "#000000"}, {"opacity", 33.0}, {"radius", 3.0}, {"border", false}, {"shadow", false},
    };

    /**
     * Configs and share codes from before the Nametags look choice: when the bubble was changed from its defaults
     * (background colour or how it is picked, opacity, roundness, border, text shadow), the look becomes "カスタム" so
     * it stays as it was; otherwise nothing is added and the new default (the latest Minecraft's look) is used. Done
     * only while "style" is missing, so running it again changes nothing (a file saved since always has "style").
     * Works on both shapes: S is "settings" (config file) or "s" (share code). Missing values count as the default.
     */
    public static void nametagStyle(JsonObject mods, String S) {
        if (mods == null) return;
        try {
            if (has(mods, "nametags", S, "style")) return;
            if (bubbleChanged(mods, S)) put(mods, "nametags", S, "style", new JsonPrimitive(1));
        } catch (Exception e) {
            System.err.println("[FzClient] Could not check the nametag look: " + e);
        }
    }

    private static boolean bubbleChanged(JsonObject mods, String S) {
        for (Object[] d : TAG_BUBBLE_DEFAULTS) {
            JsonElement v = get(mods, "nametags", S, (String) d[0]);
            if (v == null || !v.isJsonPrimitive()) continue;
            JsonPrimitive p = v.getAsJsonPrimitive();
            if (d[1] instanceof Boolean) {
                if (asBool(v, (Boolean) d[1]) != (Boolean) d[1]) return true;
            } else if (d[1] instanceof String) {
                String s = p.getAsString().trim();
                if (!s.startsWith("#")) s = "#" + s;
                if (!s.equalsIgnoreCase((String) d[1])) return true;
            } else {
                double want = ((Number) d[1]).doubleValue();
                double got;
                try {
                    got = p.getAsDouble();
                } catch (Exception e) {
                    continue;   // not a number: the setting falls back to its default when read
                }
                if (Math.abs(got - want) > 1e-6) return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ the rules

    private static void run(JsonObject mods, String E, String S, JsonObject pos, boolean codeShape) {
        // B1: Optimization + Performance + Unfocused FPS -> Performance (id optimize)
        if (!has(mods, "optimize", S, "reduce")) {
            boolean oOpt = flag(mods, "optimize", E, true), oPerf = flag(mods, "performance", E, false), oBg = flag(mods, "bgfps", E, true);
            moveFrom(mods, S, "performance");
            moveFrom(mods, S, "bgfps");
            put(mods, "optimize", S, "reduce", new JsonPrimitive(oPerf));
            put(mods, "optimize", S, "bgfps", new JsonPrimitive(oBg));
            if (!oOpt) {
                for (Object[] n : OPT_NEUTRAL) {
                    put(mods, "optimize", S, (String) n[0], n[1] instanceof Boolean
                            ? new JsonPrimitive((Boolean) n[1]) : new JsonPrimitive((Number) n[1]));
                }
            }
            if (!oPerf) put(mods, "optimize", S, "menufps", new JsonPrimitive(240));
            setOn(mods, "optimize", E, oOpt || oPerf || oBg);
        }

        // B2: Auto GL -> Auto GG
        if (!has(mods, "autogg", S, "gl")) {
            boolean oGG = flag(mods, "autogg", E, false), oGL = flag(mods, "autogl", E, false);
            moveFrom(mods, S, "autogl");
            // both OFF (both started OFF): the new defaults (gg on, gl off), so switching Auto GG on later does what the
            // old Auto GG did instead of nothing
            put(mods, "autogg", S, "gg", new JsonPrimitive(oGG || !oGL));
            put(mods, "autogg", S, "gl", new JsonPrimitive(oGL));
            setOn(mods, "autogg", E, oGG || oGL);
        }

        // C1: Hurt Cam out of "overlays" (Low Fire keeps its own ON/OFF)
        if (!isObject(mods.get("hurtcam"))) {
            setOn(mods, "hurtcam", E, flag(mods, "overlays", E, true));
            moveFrom(mods, S, "overlays");
        }

        // C2: Levelhead out of Nametags
        if (!isObject(mods.get("levelhead"))) {
            setOn(mods, "levelhead", E, bool(mods, "nametags", S, "levelhead", true));
            moveFrom(mods, S, "nametags");
        }

        // C3: the Clock's speed line -> Speedometer
        if (!isObject(mods.get("speed"))) {
            boolean on = flag(mods, "clock", E, false);
            boolean clock = bool(mods, "clock", S, "clock", true), speed = bool(mods, "clock", S, "speed", true);
            setOn(mods, "clock", E, on && clock);
            setOn(mods, "speed", E, on && speed);
            for (String[] c : COPY) {
                JsonElement v = get(mods, c[0], S, c[1]);
                if (v != null) put(mods, c[2], S, c[3], copy(v));
            }
            if (pos != null) speedPosition(pos, clock && speed, codeShape);
        }

        // the old places are always emptied (so a second run finds nothing to move)
        for (String id : REMOVED) mods.remove(id);
        for (String[] m : MOVE) remove(mods, m[0], S, m[1]);
        for (String[] f : FLAG_KEYS) remove(mods, f[0], S, f[1]);
    }

    /** The Speedometer goes where the Clock was: same side and x, one line lower when the Clock still shows its line. */
    private static void speedPosition(JsonObject pos, boolean lower, boolean codeShape) {
        JsonElement c = pos.get("clock");
        if (c == null || pos.has("speed")) return;
        float dy = lower ? SPEED_LINE : 0f;
        if (codeShape) {
            if (!c.isJsonArray() || c.getAsJsonArray().size() < 3) return;
            JsonArray a = c.getAsJsonArray();
            JsonArray s = new JsonArray();
            s.add(a.get(0));
            s.add(new JsonPrimitive(Math.min(1f, a.get(1).getAsFloat() + dy)));
            s.add(a.get(2));
            pos.add("speed", s);
        } else {
            if (!c.isJsonObject()) return;
            JsonObject o = c.getAsJsonObject();
            JsonObject s = new JsonObject();
            if (o.has("x")) s.add("x", o.get("x"));
            if (o.has("y")) s.addProperty("y", Math.min(1f, o.get("y").getAsFloat() + dy));
            if (o.has("anchor")) s.add("anchor", o.get("anchor"));
            pos.add("speed", s);
        }
    }

    /** Every MOVE row from this old module: the value is copied to its new place when the old place has one. */
    private static void moveFrom(JsonObject mods, String S, String oldId) {
        for (String[] m : MOVE) {
            if (!m[0].equals(oldId)) continue;
            JsonElement v = get(mods, m[0], S, m[1]);
            if (v != null) put(mods, m[2], S, m[3], copy(v));
        }
    }

    // ------------------------------------------------------------------ JSON helpers (anything odd counts as missing)

    /** A copy of a value (Gson 2.2.4, the game's, has no public deepCopy). */
    private static JsonElement copy(JsonElement v) {
        return v.isJsonPrimitive() || v.isJsonNull() ? v : new com.google.gson.JsonParser().parse(v.toString());
    }

    private static boolean isObject(JsonElement e) {
        return e != null && e.isJsonObject();
    }

    private static JsonObject module(JsonObject mods, String id, boolean create) {
        JsonElement e = mods.get(id);
        if (isObject(e)) return e.getAsJsonObject();
        if (!create) return null;
        JsonObject o = new JsonObject();
        mods.add(id, o);
        return o;
    }

    private static JsonObject settings(JsonObject mods, String id, String S, boolean create) {
        JsonObject m = module(mods, id, create);
        if (m == null) return null;
        JsonElement e = m.get(S);
        if (isObject(e)) return e.getAsJsonObject();
        if (!create) return null;
        JsonObject o = new JsonObject();
        m.add(S, o);
        return o;
    }

    private static JsonElement get(JsonObject mods, String id, String S, String key) {
        JsonObject s = settings(mods, id, S, false);
        return s == null ? null : s.get(key);
    }

    private static boolean has(JsonObject mods, String id, String S, String key) {
        return get(mods, id, S, key) != null;
    }

    private static void put(JsonObject mods, String id, String S, String key, JsonElement v) {
        settings(mods, id, S, true).add(key, v);
    }

    private static void remove(JsonObject mods, String id, String S, String key) {
        JsonObject s = settings(mods, id, S, false);
        if (s != null) s.remove(key);
    }

    private static boolean asBool(JsonElement e, boolean def) {
        if (e == null || !e.isJsonPrimitive()) return def;
        JsonPrimitive p = e.getAsJsonPrimitive();
        if (p.isBoolean()) return p.getAsBoolean();
        if (p.isString()) {
            if ("true".equals(p.getAsString())) return true;
            if ("false".equals(p.getAsString())) return false;
        }
        return def;
    }

    /** A module's ON/OFF, or its old default when it isn't there. */
    private static boolean flag(JsonObject mods, String id, String E, boolean def) {
        JsonObject m = module(mods, id, false);
        return m == null ? def : asBool(m.get(E), def);
    }

    /** A switch setting, or its old default when it isn't there. */
    private static boolean bool(JsonObject mods, String id, String S, String key, boolean def) {
        return asBool(get(mods, id, S, key), def);
    }

    private static void setOn(JsonObject mods, String id, String E, boolean on) {
        module(mods, id, true).addProperty(E, on);
    }
}
