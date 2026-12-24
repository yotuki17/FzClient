package dev.fzkc.fzhud.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.fzkc.fzhud.Config;
import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.ChoiceSetting;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.config.SliderSetting;
import dev.fzkc.fzhud.hud.HudElement;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dev check (-Dfzclient.uitest=relayout): the 2.0.9 module list (util/Relayout). All in memory, nothing goes to the
 * network and no file is read:
 * <ul>
 *   <li>config files of 2.0.8 (version 3) made by hand, moved by Config.migrate, then read into the modules the way
 *       Config.load does: Performance / Unfocused FPS / Optimization, Auto GL, Hurt Cam, Levelhead, the Clock's speed
 *       line; a second run changes nothing; a version 4 file is left alone; what save() would write;</li>
 *   <li>share codes: hand-made FZ2 codes with the old names (with and without the split mark, and one with the new
 *       layout mark), an FZ1 code, and an export / parse / apply round trip;</li>
 *   <li>no two names share a hash in the code table, and every moved slider has the same range as before;</li>
 *   <li>a choice that lost an option (ChoiceSetting.removed): the stats source without Bedlify reads every old number
 *       and writes numbers 2.1.3 reads the same.</li>
 * </ul>
 * Every module and setting is put back afterwards. Logs "relayout PASS/FAIL ..." lines, then "relayout done fails=N".
 */
public final class RelayoutTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail;

    private RelayoutTest() {}

    private static void check(String what, boolean ok, Object got) {
        if (ok) pass++; else fail++;
        LOG.info("relayout " + (ok ? "PASS " : "FAIL ") + what + " (got " + got + ")");
    }

    public static void tick(Minecraft mc, int w) {
        if (w != 40) return;
        Map<Module, Boolean> on = new HashMap<Module, Boolean>();
        Map<Setting, JsonElement> vals = new HashMap<Setting, JsonElement>();
        Map<HudElement, float[]> places = new HashMap<HudElement, float[]>();
        for (Module m : all()) {
            on.put(m, m.enabled);
            for (Setting s : m.settings) vals.put(s, s.save());
        }
        for (HudElement e : FzHud.elements) places.put(e, new float[]{e.relX, e.relY, e.anchor});
        try {
            configCases();
            secondRunAndV4();
            saveShape();
            codeCases();
            fz1();
            roundTrip();
            hashes();
            sliderSpecs();
            tagStyleCases();
            sourceCases();
        } catch (Throwable t) {
            LOG.error("relayout FAIL (exception)", t);
            fail++;
        } finally {
            for (Map.Entry<Module, Boolean> e : on.entrySet()) e.getKey().enabled = e.getValue();
            for (Map.Entry<Setting, JsonElement> e : vals.entrySet()) e.getKey().load(e.getValue());
            for (Map.Entry<HudElement, float[]> e : places.entrySet()) {
                e.getKey().relX = e.getValue()[0];
                e.getKey().relY = e.getValue()[1];
                e.getKey().anchor = (int) e.getValue()[2];
            }
            Config.save();
        }
        LOG.info("relayout result: " + pass + " pass, " + fail + " fail");
        LOG.info("relayout done fails=" + fail);
        mc.shutdown();
    }

    // ------------------------------------------------------------------ helpers

    private static List<Module> all() {
        List<Module> all = new ArrayList<Module>(Modules.FEATURES);
        all.addAll(FzHud.elements);
        return all;
    }

    private static Module mod(String id) {
        for (Module m : all()) if (m.id.equals(id)) return m;
        return null;
    }

    private static JsonObject json(String s) {
        return new JsonParser().parse(s).getAsJsonObject();
    }

    private static JsonObject obj(JsonObject o, String key) {
        return o != null && o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : null;
    }

    /** "enabled" / "e" of a module in either shape, as text (null when missing). */
    private static String en(JsonObject mods, String id, String E) {
        JsonObject m = obj(mods, id);
        return m != null && m.has(E) ? m.get(E).getAsString() : null;
    }

    private static JsonElement sv(JsonObject mods, String id, String S, String key) {
        JsonObject s = obj(obj(mods, id), S);
        return s == null ? null : s.get(key);
    }

    private static String str(JsonObject mods, String id, String S, String key) {
        JsonElement v = sv(mods, id, S, key);
        return v == null ? null : v.getAsString();
    }

    private static boolean numIs(JsonObject mods, String id, String S, String key, double want) {
        JsonElement v = sv(mods, id, S, key);
        return v != null && Math.abs(v.getAsDouble() - want) < 1e-4;
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 1e-4;
    }

    /** The config file's "modules" as 2.0.8 saved them with everything at its default (only what this test reads). */
    private static JsonObject v3Modules() {
        return json("{"
                + "\"optimize\":{\"enabled\":true,\"settings\":{\"holograms\":true,\"glerrors\":true,\"font\":true,\"sky\":true,"
                + "\"faststart\":true,\"tiledist\":64.0,\"maxparticles\":4000.0,\"noparticles\":false,\"noglint\":false,\"itemcache\":true}},"
                + "\"performance\":{\"enabled\":false,\"settings\":{\"titlefps\":120.0,\"items\":12.0,\"mobs\":32.0,\"frames\":24.0,"
                + "\"cull\":false,\"noweather\":false,\"noclouds\":false,\"lobbyplayers\":30.0,\"noanim\":false,\"menufps\":240.0}},"
                + "\"bgfps\":{\"enabled\":true,\"settings\":{\"limit\":15.0}},"
                + "\"autogg\":{\"enabled\":false,\"settings\":{\"text\":\"gg\",\"delay\":1.0,\"second\":false,\"text2\":\"gg wp\",\"delay2\":0.5,\"hypixel\":true}},"
                + "\"autogl\":{\"enabled\":false,\"settings\":{\"text\":\"gl\",\"at\":5.0,\"delay\":0.5,\"hypixel\":true}},"
                + "\"overlays\":{\"enabled\":true,\"settings\":{\"hurtcam\":0.0,\"fire\":1,\"pumpkin\":false,\"fireheight\":0.3,\"kbfov\":10.0,\"kbfovtime\":0.5}},"
                + "\"nametags\":{\"enabled\":false,\"settings\":{\"shadow\":false,\"levelhead\":true,\"levelheadself\":false,\"levelheadnet\":true}},"
                + "\"clock\":{\"enabled\":false,\"settings\":{\"scale\":1.0,\"clock\":true,\"24h\":true,\"speed\":true,\"color\":\"#5CE1E6\"}},"
                + "\"chat\":{\"enabled\":true,\"settings\":{}}"
                + "}");
    }

    private static JsonObject v3Elements() {
        return json("{\"clock\":{\"x\":0.95,\"y\":0.225,\"anchor\":1}}");
    }

    private static void setOn(JsonObject mods, String id, boolean on) {
        mods.getAsJsonObject(id).addProperty("enabled", on);
    }

    private static void setVal(JsonObject mods, String id, String key, JsonElement v) {
        mods.getAsJsonObject(id).getAsJsonObject("settings").add(key, v);
    }

    /** Puts every module back to its defaults, then reads modules / elements in like Config.load (no file). */
    private static void loadLive(JsonObject modules, JsonObject elements) {
        for (Module m : all()) {
            if (m.toggleable) m.enabled = m.defaultEnabled;
            for (Setting s : m.settings) {
                if (s instanceof dev.fzkc.fzhud.config.PixelGridSetting) continue;
                s.reset();
            }
        }
        for (HudElement e : FzHud.elements) e.resetPosition();
        for (Module m : all()) {
            JsonObject o = obj(modules, m.id);
            if (o == null) continue;
            if (o.has("enabled") && m.toggleable) m.enabled = o.get("enabled").getAsBoolean();
            JsonObject st = obj(o, "settings");
            if (st != null) for (Setting s : m.settings) if (st.has(s.key)) s.load(st.get(s.key));
        }
        for (HudElement e : FzHud.elements) {
            JsonObject o = obj(elements, e.id);
            if (o == null) continue;
            if (o.has("x")) e.relX = o.get("x").getAsFloat();
            if (o.has("y")) e.relY = o.get("y").getAsFloat();
            if (o.has("anchor")) e.anchor = o.get("anchor").getAsInt();
        }
    }

    private static void noOld(String tag, JsonObject mods, String S) {
        check(tag + ": old modules gone", !mods.has("performance") && !mods.has("bgfps") && !mods.has("autogl"), mods.entrySet().size());
        JsonObject ov = obj(obj(mods, "overlays"), S), nt = obj(obj(mods, "nametags"), S), ck = obj(obj(mods, "clock"), S);
        check(tag + ": old keys gone", (ov == null || !ov.has("hurtcam") && !ov.has("kbfov") && !ov.has("kbfovtime"))
                && (nt == null || !nt.has("levelhead") && !nt.has("levelheadself") && !nt.has("levelheadnet"))
                && (ck == null || !ck.has("clock") && !ck.has("speed")), ov + " " + nt + " " + ck);
    }

    // ------------------------------------------------------------------ config files (design F.a 1-8)

    private static void configCases() {
        final String E = "enabled", S = "settings";

        // (1) everything at its default
        JsonObject m = v3Modules(), el = v3Elements();
        Config.migrate(3, m, el);
        check("file1: Performance ON", "true".equals(en(m, "optimize", E)), en(m, "optimize", E));
        check("file1: reduce off, bgfps on", "false".equals(str(m, "optimize", S, "reduce")) && "true".equals(str(m, "optimize", S, "bgfps")), sv(m, "optimize", S, "reduce") + "/" + sv(m, "optimize", S, "bgfps"));
        check("file1: same-look settings kept", "true".equals(str(m, "optimize", S, "holograms")) && "true".equals(str(m, "optimize", S, "faststart")), obj(m, "optimize"));
        check("file1: Auto GG OFF, gg on, gl off", "false".equals(en(m, "autogg", E)) && "true".equals(str(m, "autogg", S, "gg")) && "false".equals(str(m, "autogg", S, "gl")), obj(m, "autogg"));
        check("file1: Hurt Cam ON, Low Fire ON", "true".equals(en(m, "hurtcam", E)) && "true".equals(en(m, "overlays", E)), en(m, "hurtcam", E));
        check("file1: hurt cam values moved", numIs(m, "hurtcam", S, "kbfov", 10) && numIs(m, "hurtcam", S, "hurtcam", 0), obj(m, "hurtcam"));
        check("file1: Levelhead ON (Nametags OFF)", "true".equals(en(m, "levelhead", E)) && "false".equals(en(m, "nametags", E)), en(m, "levelhead", E));
        check("file1: Levelhead self off, net on", "false".equals(str(m, "levelhead", S, "self")) && "true".equals(str(m, "levelhead", S, "net")), obj(m, "levelhead"));
        check("file1: Clock and Speedometer OFF", "false".equals(en(m, "clock", E)) && "false".equals(en(m, "speed", E)), en(m, "clock", E) + "/" + en(m, "speed", E));
        JsonObject sp = obj(el, "speed");
        check("file1: speed one line under the clock", sp != null && near(sp.get("x").getAsDouble(), 0.95) && near(sp.get("y").getAsDouble(), 0.225 + Relayout.SPEED_LINE) && sp.get("anchor").getAsInt() == 1, sp);
        noOld("file1", m, S);
        loadLive(m, el);
        check("file1 live: Performance ON, reduce off, bg cap on", Modules.optimize.enabled && !Modules.reduceOn() && Modules.bgFpsOn(), Modules.optimize.enabled + "/" + Modules.reduceOn() + "/" + Modules.bgFpsOn());
        check("file1 live: Auto GG off", !Modules.autoGGEnabled() && !Modules.autoGLEnabled(), Modules.autoGG.enabled);

        // (2) Optimization OFF, Performance ON (cull, items 8, menu 60), Unfocused FPS OFF
        m = v3Modules();
        el = v3Elements();
        setOn(m, "optimize", false);
        setOn(m, "performance", true);
        setVal(m, "performance", "cull", new JsonPrimitive(true));
        setVal(m, "performance", "items", new JsonPrimitive(8.0));
        setVal(m, "performance", "menufps", new JsonPrimitive(60.0));
        setOn(m, "bgfps", false);
        Config.migrate(3, m, el);
        check("file2: Performance ON", "true".equals(en(m, "optimize", E)), en(m, "optimize", E));
        check("file2: reduce on, cull, items 8", "true".equals(str(m, "optimize", S, "reduce")) && "true".equals(str(m, "optimize", S, "cull")) && numIs(m, "optimize", S, "items", 8), obj(m, "optimize"));
        check("file2: menu cap 60 kept", numIs(m, "optimize", S, "menufps", 60), sv(m, "optimize", S, "menufps"));
        check("file2: bgfps off", "false".equals(str(m, "optimize", S, "bgfps")), sv(m, "optimize", S, "bgfps"));
        boolean neutral = true;
        for (String k : new String[]{"holograms", "font", "sky", "glerrors", "itemcache", "faststart", "noparticles", "noglint"}) {
            neutral &= "false".equals(str(m, "optimize", S, k));
        }
        check("file2: Optimization OFF -> same-look switches off", neutral, obj(m, "optimize"));
        check("file2: tiledist 64, maxparticles 4000", numIs(m, "optimize", S, "tiledist", 64) && numIs(m, "optimize", S, "maxparticles", 4000), sv(m, "optimize", S, "tiledist") + "/" + sv(m, "optimize", S, "maxparticles"));
        noOld("file2", m, S);
        String file2 = m.toString();
        loadLive(m, el);
        check("file2 live: reduce on, bg cap off", Modules.reduceOn() && !Modules.bgFpsOn(), Modules.reduceOn() + "/" + Modules.bgFpsOn());
        check("file2 live: items 8, cull, menu 60", near(Modules.perfItems.get(), 8) && Modules.perfCull.get() && near(Modules.perfMenuFps.get(), 60), Modules.perfItems.get());
        check("file2 live: holograms / font / fast start off", !Modules.optHolograms.get() && !Modules.optFont.get() && !Modules.optFastStart.get() && !Modules.optItemCache.get(), "");
        check("file2: second run changes nothing", rerun(file2).equals(file2), "");

        // (3) only Unfocused FPS ON, limit 30 (Performance OFF with a menu cap that never applied)
        m = v3Modules();
        el = v3Elements();
        setOn(m, "optimize", false);
        setVal(m, "performance", "menufps", new JsonPrimitive(60.0));
        setVal(m, "bgfps", "limit", new JsonPrimitive(30.0));
        Config.migrate(3, m, el);
        check("file3: Performance ON", "true".equals(en(m, "optimize", E)), en(m, "optimize", E));
        check("file3: bglimit 30, bgfps on", numIs(m, "optimize", S, "bglimit", 30) && "true".equals(str(m, "optimize", S, "bgfps")), obj(m, "optimize"));
        check("file3: reduce off, menu cap back to 240", "false".equals(str(m, "optimize", S, "reduce")) && numIs(m, "optimize", S, "menufps", 240), sv(m, "optimize", S, "menufps"));
        check("file3: same-look switches off", "false".equals(str(m, "optimize", S, "holograms")), sv(m, "optimize", S, "holograms"));
        loadLive(m, el);
        check("file3 live: bg cap 30 on, reduce off", Modules.bgFpsOn() && near(Modules.optBgLimit.get(), 30) && !Modules.reduceOn(), Modules.optBgLimit.get());

        // all three OFF -> Performance OFF
        m = v3Modules();
        setOn(m, "optimize", false);
        setOn(m, "bgfps", false);
        Config.migrate(3, m, v3Elements());
        check("file: all three OFF -> Performance OFF", "false".equals(en(m, "optimize", E)), en(m, "optimize", E));

        // (4) only Auto GL ON, text glhf
        m = v3Modules();
        el = v3Elements();
        setOn(m, "autogl", true);
        setVal(m, "autogl", "text", new JsonPrimitive("glhf"));
        setVal(m, "autogl", "at", new JsonPrimitive(3.0));
        Config.migrate(3, m, el);
        check("file4: Auto GG ON, gg off, gl on", "true".equals(en(m, "autogg", E)) && "false".equals(str(m, "autogg", S, "gg")) && "true".equals(str(m, "autogg", S, "gl")), obj(m, "autogg"));
        check("file4: gltext glhf, glat 3", "glhf".equals(str(m, "autogg", S, "gltext")) && numIs(m, "autogg", S, "glat", 3), obj(m, "autogg"));
        check("file4: gg text kept", "gg".equals(str(m, "autogg", S, "text")), sv(m, "autogg", S, "text"));
        String file4 = m.toString();
        loadLive(m, el);
        check("file4 live: gl on, gg off", Modules.autoGLEnabled() && !Modules.autoGGEnabled() && "glhf".equals(Modules.autoGLText.get()) && near(Modules.autoGLAt.get(), 3), Modules.autoGLText.get());
        check("file4: second run changes nothing", rerun(file4).equals(file4), "");

        // only Auto GG ON
        m = v3Modules();
        setOn(m, "autogg", true);
        Config.migrate(3, m, v3Elements());
        check("file: Auto GG alone -> gg on, gl off", "true".equals(en(m, "autogg", E)) && "true".equals(str(m, "autogg", S, "gg")) && "false".equals(str(m, "autogg", S, "gl")), obj(m, "autogg"));

        // (5) Hurt Cam / Low Fire OFF, kbfov -5
        m = v3Modules();
        el = v3Elements();
        setOn(m, "overlays", false);
        setVal(m, "overlays", "kbfov", new JsonPrimitive(-5.0));
        Config.migrate(3, m, el);
        check("file5: Hurt Cam OFF, kbfov -5", "false".equals(en(m, "hurtcam", E)) && numIs(m, "hurtcam", S, "kbfov", -5), obj(m, "hurtcam"));
        check("file5: Low Fire stays OFF", "false".equals(en(m, "overlays", E)), en(m, "overlays", E));
        loadLive(m, el);
        check("file5 live: Hurt Cam OFF, kbfov -5", !Modules.hurtCamMod.enabled && near(Modules.kbFov.get(), -5) && !Modules.overlays.enabled, Modules.kbFov.get());

        // (6) Nametags OFF, levelhead off, self on
        m = v3Modules();
        el = v3Elements();
        setVal(m, "nametags", "levelhead", new JsonPrimitive(false));
        setVal(m, "nametags", "levelheadself", new JsonPrimitive(true));
        Config.migrate(3, m, el);
        check("file6: Levelhead OFF, self on", "false".equals(en(m, "levelhead", E)) && "true".equals(str(m, "levelhead", S, "self")), obj(m, "levelhead"));
        loadLive(m, el);
        check("file6 live: Levelhead OFF, self on", !Modules.levelheadMod.enabled && Modules.levelheadSelf.get(), Modules.levelheadMod.enabled);

        // (7) Clock ON showing only the speed, moved to the left
        m = v3Modules();
        el = json("{\"clock\":{\"x\":0.1,\"y\":0.5,\"anchor\":0}}");
        setOn(m, "clock", true);
        setVal(m, "clock", "clock", new JsonPrimitive(false));
        setVal(m, "clock", "color", new JsonPrimitive("#FF0000"));
        setVal(m, "clock", "scale", new JsonPrimitive(1.5));
        Config.migrate(3, m, el);
        check("file7: Clock OFF, Speedometer ON", "false".equals(en(m, "clock", E)) && "true".equals(en(m, "speed", E)), en(m, "clock", E) + "/" + en(m, "speed", E));
        sp = obj(el, "speed");
        check("file7: speed in the clock's place", sp != null && near(sp.get("x").getAsDouble(), 0.1) && near(sp.get("y").getAsDouble(), 0.5) && sp.get("anchor").getAsInt() == 0, sp);
        check("file7: colour and size copied", "#FF0000".equalsIgnoreCase(str(m, "speed", S, "color")) && numIs(m, "speed", S, "scale", 1.5)
                && "#FF0000".equalsIgnoreCase(str(m, "clock", S, "color")), obj(m, "speed"));
        loadLive(m, el);
        HudElement speed = (HudElement) mod("speed");
        check("file7 live: Speedometer ON at 0.1 / 0.5 left", speed != null && speed.enabled && !mod("clock").enabled && near(speed.relX, 0.1)
                && near(speed.relY, 0.5) && speed.anchor == 0 && near(speed.scale(), 1.5), speed == null ? null : speed.relX + "," + speed.relY + "," + speed.anchor);

        // (8) Clock ON showing both
        m = v3Modules();
        el = json("{\"clock\":{\"x\":0.3,\"y\":0.4,\"anchor\":2}}");
        setOn(m, "clock", true);
        Config.migrate(3, m, el);
        check("file8: both ON", "true".equals(en(m, "clock", E)) && "true".equals(en(m, "speed", E)), en(m, "clock", E) + "/" + en(m, "speed", E));
        sp = obj(el, "speed");
        check("file8: speed one line lower", sp != null && near(sp.get("x").getAsDouble(), 0.3) && near(sp.get("y").getAsDouble(), 0.4 + Relayout.SPEED_LINE) && sp.get("anchor").getAsInt() == 2, sp);
        String file8 = m.toString() + el.toString();
        JsonObject m2 = json(m.toString()), el2 = json(el.toString());
        Relayout.config(m2, el2);
        check("file8: second run changes nothing", (m2.toString() + el2.toString()).equals(file8), "");
    }

    private static String rerun(String modules) {
        JsonObject m = json(modules);
        Relayout.config(m, new JsonObject());
        return m.toString();
    }

    // ------------------------------------------------------------------ (9) idempotent, (10) version 4 untouched

    private static void secondRunAndV4() {
        JsonObject m = v3Modules(), el = v3Elements();
        setOn(m, "optimize", false);
        setOn(m, "performance", true);
        setOn(m, "autogl", true);
        setOn(m, "overlays", false);
        setOn(m, "clock", true);
        Config.migrate(3, m, el);
        String once = m.toString() + el.toString();
        // the game stopped before saving: the next start runs it again on the same (already moved) data
        Config.migrate(3, m, el);
        check("run twice: same result", (m.toString() + el.toString()).equals(once), "");

        // a version 4 file keeps even names that look old (nothing is moved)
        JsonObject v4 = json("{\"chat\":{\"enabled\":true,\"settings\":{}},\"translate\":{\"enabled\":true},\"chatalerts\":{\"enabled\":true},"
                + "\"recruit\":{\"enabled\":true},\"relay\":{\"enabled\":true},\"cheatdetect\":{\"enabled\":true},"
                + "\"optimize\":{\"enabled\":false,\"settings\":{\"holograms\":true}},\"performance\":{\"enabled\":true},"
                + "\"clock\":{\"enabled\":true,\"settings\":{\"clock\":false}}}");
        JsonObject v4el = json("{\"clock\":{\"x\":0.1,\"y\":0.2,\"anchor\":0}}");
        String before = v4.toString() + v4el.toString();
        Config.migrate(4, v4, v4el);
        check("version 4: untouched", (v4.toString() + v4el.toString()).equals(before), v4);
    }

    private static void saveShape() {
        JsonObject root = Config.snapshot();
        check("save: version 4", root.get("version").getAsInt() == 4, root.get("version"));
        JsonObject mods = root.getAsJsonObject("modules");
        check("save: no performance / bgfps / autogl", !mods.has("performance") && !mods.has("bgfps") && !mods.has("autogl"), "");
        check("save: hurtcam / levelhead / speed there", mods.has("hurtcam") && mods.has("levelhead") && mods.has("speed")
                && root.getAsJsonObject("elements").has("speed"), "");
        check("save: optimize has reduce / bgfps / bglimit", obj(obj(mods, "optimize"), "settings").has("reduce")
                && obj(obj(mods, "optimize"), "settings").has("bgfps") && obj(obj(mods, "optimize"), "settings").has("bglimit"), "");
        check("save: no old keys left in live modules", !obj(obj(mods, "nametags"), "settings").has("levelhead")
                && !obj(obj(mods, "overlays"), "settings").has("kbfov") && !obj(obj(mods, "clock"), "settings").has("speed"), "");
    }

    // ------------------------------------------------------------------ share codes (design F.b)

    private static final int T_ON = 0, T_OFF = 1, T_TRUE = 2, T_FALSE = 3, T_NUM = 4, T_TEXT = 7;

    /** An FZ2 code by hand, as 2.0.8 or older would write it. */
    private static final class Code {
        final ByteArrayOutputStream e = new ByteArrayOutputStream(), p = new ByteArrayOutputStream();
        int n, pn;

        Code(boolean split, boolean layout) {
            if (split) add(Presets.SPLIT_MARK, T_ON);
            if (layout) add(Presets.LAYOUT_MARK, T_ON);
        }

        Code add(String id, int type) {
            int v = Presets.hash21(id) << 3 | type;
            e.write(v >>> 16);
            e.write(v >>> 8);
            e.write(v);
            n++;
            return this;
        }

        Code num(String id, int steps) {
            add(id, T_NUM);
            varint(e, steps);
            return this;
        }

        Code text(String id, String s) {
            add(id, T_TEXT);
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            varint(e, b.length);
            e.write(b, 0, b.length);
            return this;
        }

        Code pos(String id, float x, float y, int anchor) {
            int v = Presets.hash21("p:" + id) << 3 | anchor;
            p.write(v >>> 16);
            p.write(v >>> 8);
            p.write(v);
            int xi = Math.round(x * 65535f), yi = Math.round(y * 65535f);
            p.write(xi >>> 8);
            p.write(xi);
            p.write(yi >>> 8);
            p.write(yi);
            pn++;
            return this;
        }

        String build() {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            varint(body, n);
            byte[] b = e.toByteArray();
            body.write(b, 0, b.length);
            varint(body, pn);
            b = p.toByteArray();
            body.write(b, 0, b.length);
            byte[] raw = body.toByteArray();
            byte[] out = new byte[raw.length + 1];
            out[0] = 0x02;
            System.arraycopy(raw, 0, out, 1, raw.length);
            return Presets.PREFIX2 + Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        }
    }

    private static void varint(ByteArrayOutputStream out, int v) {
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    /** Parses and applies a code; false when it does not parse. */
    private static boolean load(String code) {
        JsonObject root = Presets.parse(code);
        if (root == null) return false;
        Presets.apply(root);
        return true;
    }

    private static void codeCases() {
        for (boolean split : new boolean[]{false, true}) {
            String t = split ? "code+split1" : "code";

            // (2) Optimization OFF, Performance ON (cull, items 8 = 2 steps of 2 from 4), Unfocused FPS OFF
            boolean ok = load(new Code(split, false).add("m:optimize", T_OFF).add("m:performance", T_ON).add("performance.cull", T_TRUE)
                    .num("performance.items", 2).add("m:bgfps", T_OFF).build());
            check(t + "2: parses", ok, ok);
            check(t + "2: Performance ON, reduce on, cull, items 8", Modules.optimize.enabled && Modules.perfReduce.get() && Modules.perfCull.get()
                    && near(Modules.perfItems.get(), 8), Modules.perfItems.get());
            check(t + "2: bg cap off", !Modules.optBgFps.get(), Modules.optBgFps.get());
            check(t + "2: same-look switches off, limits neutral", !Modules.optHolograms.get() && !Modules.optFont.get() && !Modules.optSky.get()
                    && !Modules.optGlErrors.get() && !Modules.optItemCache.get() && !Modules.optFastStart.get()
                    && near(Modules.optTileDist.get(), 64) && near(Modules.optParticles.get(), 4000), "");

            // (3) only Unfocused FPS (its default ON), limit 30 = 5 steps of 5 from 5; Performance's menu cap 60 never applied
            ok = load(new Code(split, false).add("m:optimize", T_OFF).num("bgfps.limit", 5).num("performance.menufps", 9).build());
            check(t + "3: Performance ON, bg cap 30, reduce off, menu 240", ok && Modules.optimize.enabled && Modules.optBgFps.get()
                    && near(Modules.optBgLimit.get(), 30) && !Modules.perfReduce.get() && near(Modules.perfMenuFps.get(), 240), Modules.optBgLimit.get() + "/" + Modules.perfMenuFps.get());

            // (4) Auto GL ON, text glhf, at 3 = 2 steps from 1
            ok = load(new Code(split, false).add("m:autogl", T_ON).text("autogl.text", "glhf").num("autogl.at", 2).build());
            check(t + "4: Auto GG ON, gl on, gg off, glhf, at 3", ok && Modules.autoGG.enabled && Modules.autoGLOn.get() && !Modules.autoGGOn.get()
                    && "glhf".equals(Modules.autoGLText.get()) && near(Modules.autoGLAt.get(), 3), Modules.autoGLText.get());

            // (5) Hurt Cam / Low Fire OFF, kbfov -5 = 25 steps from -30
            ok = load(new Code(split, false).add("m:overlays", T_OFF).num("overlays.kbfov", 25).build());
            check(t + "5: Hurt Cam OFF, kbfov -5, Low Fire OFF", ok && !Modules.hurtCamMod.enabled && near(Modules.kbFov.get(), -5) && !Modules.overlays.enabled, Modules.kbFov.get());

            // (6) levelhead off, self on
            ok = load(new Code(split, false).add("nametags.levelhead", T_FALSE).add("nametags.levelheadself", T_TRUE).build());
            check(t + "6: Levelhead OFF, self on", ok && !Modules.levelheadMod.enabled && Modules.levelheadSelf.get(), Modules.levelheadMod.enabled);

            // (7) Clock ON showing only the speed, at the left
            ok = load(new Code(split, false).add("m:clock", T_ON).add("clock.clock", T_FALSE).pos("clock", 0.1f, 0.5f, 0).build());
            HudElement speed = (HudElement) mod("speed");
            check(t + "7: Clock OFF, Speedometer ON in its place", ok && !mod("clock").enabled && speed.enabled && near(speed.relX, 0.1)
                    && near(speed.relY, 0.5) && speed.anchor == 0, speed.relX + "," + speed.relY + "," + speed.anchor);

            // (8) Clock ON showing both, at the right
            ok = load(new Code(split, false).add("m:clock", T_ON).pos("clock", 0.3f, 0.4f, 2).build());
            check(t + "8: both ON, speed one line lower", ok && mod("clock").enabled && speed.enabled && near(speed.relX, 0.3)
                    && Math.abs(speed.relY - (0.4 + Relayout.SPEED_LINE)) < 1e-3 && speed.anchor == 2, speed.relX + "," + speed.relY + "," + speed.anchor);

            // an old code with nothing about the moved modules: the new defaults
            ok = load(new Code(split, false).add("m:fullbright", T_OFF).build());
            check(t + ": nothing moved -> defaults", ok && Modules.optimize.enabled && !Modules.perfReduce.get() && Modules.optBgFps.get()
                    && !Modules.autoGG.enabled && Modules.autoGGOn.get() && Modules.hurtCamMod.enabled && Modules.levelheadMod.enabled
                    && !mod("clock").enabled && !mod("speed").enabled, "");
        }
        // a new code (layout mark): nothing is moved, the Clock switch is the Clock only
        boolean ok = load(new Code(true, true).add("m:clock", T_ON).build());
        check("code+layout2: Clock ON only", ok && mod("clock").enabled && !mod("speed").enabled, mod("speed").enabled);
    }

    private static void fz1() throws Exception {
        byte[] js = ("{\"v\":1,\"m\":{\"optimize\":{\"e\":false},\"performance\":{\"e\":true,\"s\":{\"cull\":true,\"items\":8}},"
                + "\"bgfps\":{\"e\":false}},\"p\":{\"clock\":[0.1,0.5,0]}}").getBytes(StandardCharsets.UTF_8);
        java.util.zip.Deflater def = new java.util.zip.Deflater(9, true);
        def.setInput(js);
        def.finish();
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        while (!def.finished()) z.write(buf, 0, def.deflate(buf));
        JsonObject root = Presets.parse(Presets.PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(z.toByteArray()));
        JsonObject m = root == null ? null : root.getAsJsonObject("m");
        check("fz1: parses", m != null, root);
        if (m == null) return;
        check("fz1: Performance ON, reduce, cull, items 8, bgfps off", "true".equals(en(m, "optimize", "e")) && "true".equals(str(m, "optimize", "s", "reduce"))
                && "true".equals(str(m, "optimize", "s", "cull")) && numIs(m, "optimize", "s", "items", 8) && "false".equals(str(m, "optimize", "s", "bgfps")), m);
        check("fz1: same-look switches off", "false".equals(str(m, "optimize", "s", "holograms")) && "false".equals(str(m, "optimize", "s", "faststart")), obj(m, "optimize"));
        check("fz1: old modules gone", !m.has("performance") && !m.has("bgfps") && !m.has("autogl"), m.entrySet().size());
        JsonArray sp = root.has("p") && root.getAsJsonObject("p").has("speed") ? root.getAsJsonObject("p").getAsJsonArray("speed") : null;
        check("fz1: speed place from the clock (default clock both lines)", sp != null && near(sp.get(1).getAsDouble(), 0.5 + Relayout.SPEED_LINE), sp);
    }

    /** The current setup with some moved values set, exported, read back and applied: every value the same. */
    private static void roundTrip() throws Exception {
        Modules.optimize.enabled = true;
        Modules.perfReduce.value = true;
        Modules.perfItems.set(8);
        Modules.optBgFps.value = false;
        Modules.optBgLimit.set(30);
        Modules.autoGG.enabled = true;
        Modules.autoGGOn.value = false;
        Modules.autoGLOn.value = true;
        Modules.autoGLText.value = "glhf";
        Modules.hurtCamMod.enabled = false;
        Modules.kbFov.set(-5);
        Modules.levelheadMod.enabled = false;
        Modules.levelheadSelf.value = true;
        HudElement speed = (HudElement) mod("speed"), clock = (HudElement) mod("clock");
        speed.enabled = true;
        clock.enabled = false;
        speed.relX = 0.2f;
        speed.relY = 0.6f;
        speed.anchor = 0;

        Map<String, JsonElement> before = new HashMap<String, JsonElement>();
        for (Module m : all()) {
            before.put("m:" + m.id, new JsonPrimitive(m.enabled));
            for (Setting s : m.settings) before.put(m.id + "." + s.key, s.save());
        }
        for (HudElement e : FzHud.elements) before.put("p:" + e.id, new JsonPrimitive(e.relX + "," + e.relY + "," + e.anchor));

        String code = Presets.export();
        JsonObject root = Presets.parse(code);
        check("round trip: parses", root != null, code.length());
        if (root == null) return;
        check("round trip: has the layout mark", codeHashes(code).contains(Presets.hash21(Presets.LAYOUT_MARK)), "");
        Presets.apply(root);
        int diff = 0;
        String first = null;
        for (Module m : all()) {
            if (!same(before.get("m:" + m.id), new JsonPrimitive(m.enabled))) { diff++; if (first == null) first = "m:" + m.id; }
            for (Setting s : m.settings) {
                if (!same(before.get(m.id + "." + s.key), s.save())) { diff++; if (first == null) first = m.id + "." + s.key; }
            }
        }
        for (HudElement e : FzHud.elements) {
            String[] b = before.get("p:" + e.id).getAsString().split(",");
            if (Math.abs(Float.parseFloat(b[0]) - e.relX) > 1e-4 || Math.abs(Float.parseFloat(b[1]) - e.relY) > 1e-4 || Integer.parseInt(b[2]) != e.anchor) {
                diff++;
                if (first == null) first = "p:" + e.id;
            }
        }
        check("round trip: every value the same", diff == 0, diff + " differ, first " + first);
    }

    private static boolean same(JsonElement a, JsonElement b) {
        if (a == null || b == null) return a == b;
        if (a.isJsonPrimitive() && b.isJsonPrimitive() && a.getAsJsonPrimitive().isNumber() && b.getAsJsonPrimitive().isNumber()) {
            return Math.abs(a.getAsDouble() - b.getAsDouble()) < 1e-4;
        }
        return a.equals(b);
    }

    private static Set<Integer> codeHashes(String code) throws Exception {
        byte[] d = Base64.getUrlDecoder().decode(code.substring(Presets.PREFIX2.length()));
        byte[] body;
        if ((d[0] & 0xFF) == 0x82) {
            java.util.zip.Inflater inf = new java.util.zip.Inflater(true);
            inf.setInput(d, 1, d.length - 1);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            while (!inf.finished()) {
                int k = inf.inflate(buf);
                if (k == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                o.write(buf, 0, k);
            }
            body = o.toByteArray();
        } else {
            body = java.util.Arrays.copyOfRange(d, 1, d.length);
        }
        int[] at = {0};
        int count = readVarint(body, at);
        Set<Integer> out = new HashSet<Integer>();
        for (int i = 0; i < count; i++) {
            int h = (body[at[0]] & 0xFF) << 16 | (body[at[0] + 1] & 0xFF) << 8 | (body[at[0] + 2] & 0xFF);
            at[0] += 3;
            out.add(h >>> 3);
            int type = h & 7;
            if (type == 4) readVarint(body, at);
            else if (type == 5) at[0] += 3;
            else if (type == 7) {
                int len = readVarint(body, at);
                at[0] += len;
            }
        }
        return out;
    }

    private static int readVarint(byte[] b, int[] at) {
        int v = 0, shift = 0;
        while (true) {
            int x = b[at[0]++] & 0xFF;
            v |= (x & 0x7F) << shift;
            if ((x & 0x80) == 0) return v;
            shift += 7;
        }
    }

    // ------------------------------------------------------------------ the Nametags look choice (Relayout.nametagStyle)

    /** A config "modules" with only Nametags and these settings (JSON object body). */
    private static JsonObject tagFile(String settings) {
        return json("{\"nametags\":{\"enabled\":true,\"settings\":{" + settings + "}}}");
    }

    private static void tagStyleCases() throws Exception {
        // config files: the 2.0.8 defaults stay on the new default (latest look), a changed bubble becomes custom
        JsonObject m = v3Modules();
        Config.migrate(3, m, v3Elements());
        check("tags file: default bubble -> no style (latest)", sv(m, "nametags", "settings", "style") == null, obj(m, "nametags"));
        m = tagFile("\"bgmode\":0,\"bgcolor\":\"#000000\",\"opacity\":33.0,\"radius\":3.0,\"border\":false,\"shadow\":false,\"self\":true");
        Config.migrate(4, m, new JsonObject());
        check("tags file: old defaults written out -> no style", sv(m, "nametags", "settings", "style") == null, m);
        String[][] changed = {{"opacity", "50.0"}, {"radius", "0.0"}, {"bgmode", "1"}, {"bgcolor", "\"#202020\""},
                {"bgcolor", "\"chroma\""}, {"border", "true"}, {"shadow", "true"}};
        for (String[] c : changed) {
            m = tagFile("\"" + c[0] + "\":" + c[1]);
            Config.migrate(4, m, new JsonObject());
            check("tags file: " + c[0] + "=" + c[1] + " -> custom", numIs(m, "nametags", "settings", "style", 1), m);
        }
        m = tagFile("\"opacity\":50.0");
        Config.migrate(3, m, new JsonObject());
        String once = m.toString();
        Config.migrate(4, m, new JsonObject());
        check("tags file: run twice the same", m.toString().equals(once), m);
        m = tagFile("\"style\":0,\"opacity\":50.0");
        Config.migrate(4, m, new JsonObject());
        check("tags file: saved style kept", numIs(m, "nametags", "settings", "style", 0), m);
        m = json("{\"chat\":{\"enabled\":true}}");
        Config.migrate(4, m, new JsonObject());
        check("tags file: no nametags entry -> none made", !m.has("nametags"), m);
        m = tagFile("\"opacity\":60.0");
        Config.migrate(4, m, new JsonObject());
        loadLive(m, new JsonObject());
        check("tags file: loaded custom keeps its opacity", Modules.tagStyle.get() == 1 && Math.abs(Modules.tagOpacity.get() - 60) < 1e-4, Modules.tagStyle.get());

        // share codes: without the mark a changed bubble becomes custom, with it the code is taken as it is
        boolean ok = load(new Code(true, true).num("nametags.opacity", 50).build());
        check("tags code (no mark): custom", ok && Modules.tagStyle.get() == 1 && Math.abs(Modules.tagOpacity.get() - 50) < 1e-4, Modules.tagStyle.get());
        ok = load(new Code(true, true).add("nametags.border", T_TRUE).build());
        check("tags code (no mark): border -> custom", ok && Modules.tagStyle.get() == 1, Modules.tagStyle.get());
        ok = load(new Code(true, true).add("m:nametags", T_ON).build());
        check("tags code (no mark): default bubble -> latest", ok && Modules.tagStyle.get() == 0 && Modules.nametags.enabled, Modules.tagStyle.get());
        ok = load(new Code(true, true).add(Presets.TAGSTYLE_MARK, T_ON).num("nametags.opacity", 50).build());
        check("tags code (mark): latest kept", ok && Modules.tagStyle.get() == 0 && Math.abs(Modules.tagOpacity.get() - 50) < 1e-4, Modules.tagStyle.get());
        ok = load(new Code(false, false).add("nametags.shadow", T_TRUE).build());
        check("tags code (2.0.6 shape): shadow -> custom", ok && Modules.tagStyle.get() == 1, Modules.tagStyle.get());

        byte[] js = "{\"v\":1,\"m\":{\"nametags\":{\"e\":true,\"s\":{\"radius\":0.0}}}}".getBytes(StandardCharsets.UTF_8);
        java.util.zip.Deflater def = new java.util.zip.Deflater(9, true);
        def.setInput(js);
        def.finish();
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        while (!def.finished()) z.write(buf, 0, def.deflate(buf));
        JsonObject root = Presets.parse(Presets.PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(z.toByteArray()));
        JsonObject fm = root == null ? null : root.getAsJsonObject("m");
        check("tags fz1: radius 0 -> custom", fm != null && numIs(fm, "nametags", "s", "style", 1), fm);

        // a code made now: has the mark, and latest + a changed opacity comes back as latest
        Modules.tagStyle.index = 0;
        Modules.tagOpacity.set(50);
        String code = Presets.export();
        check("tags round trip: has the mark", codeHashes(code).contains(Presets.hash21(Presets.TAGSTYLE_MARK)), "");
        ok = load(code);
        check("tags round trip: latest kept", ok && Modules.tagStyle.get() == 0 && Math.abs(Modules.tagOpacity.get() - 50) < 1e-4, Modules.tagStyle.get());
    }

    // ------------------------------------------------------------------ an option taken out of a choice (ChoiceSetting.removed)

    /** The stats sources lost Bedlify (number 2) after 2.1.3: that number is Bordic now, and Urchin keeps its 3. */
    private static void sourceCases() throws Exception {
        // the number 2.1.3 and older wrote, the option it must be now, the number written now
        int[][] want = {{0, 0, 0}, {1, 1, 1}, {2, 1, 1}, {3, 2, 3}};
        String[] names = {"Hypixel", "Bordic", "Urchin"};
        Object[] sources = Class.forName("dev.fzkc.fzhud.stats.StatsApi$Source").getEnumConstants();
        for (ChoiceSetting s : new ChoiceSetting[]{Modules.statsSource, Modules.statsLobbySource}) {
            boolean order = s.options.length == names.length && sources.length == names.length;
            for (int i = 0; order && i < names.length; i++) {
                order = s.options[i].startsWith(names[i]) && sources[i].toString().equalsIgnoreCase(names[i]);
            }
            check("source " + s.key + ": Hypixel, Bordic, Urchin, as in StatsApi", order, java.util.Arrays.toString(s.options) + " " + java.util.Arrays.toString(sources));
            for (int[] w : want) {
                String what = "source " + s.key + " " + w[0] + " -> " + names[w[1]];
                loadLive(json("{\"playerstats\":{\"enabled\":true,\"settings\":{\"" + s.key + "\":" + w[0] + "}}}"), new JsonObject());
                JsonElement again = sv(Config.snapshot().getAsJsonObject("modules"), "playerstats", "settings", s.key);
                check(what + " (config file, saved as " + w[2] + ")", s.get() == w[1] && again.getAsInt() == w[2], s.get() + ", saved " + again);
                s.reset();
                boolean ok = load(new Code(true, true).add(Presets.TAGSTYLE_MARK, T_ON).num("playerstats." + s.key, w[0]).build());
                check(what + " (FZ2 code)", ok && s.get() == w[1], s.get());
                s.reset();
                ok = load(fz1Code("{\"v\":1,\"m\":{\"playerstats\":{\"s\":{\"" + s.key + "\":" + w[0] + "}}}}"));
                check(what + " (FZ1 code)", ok && s.get() == w[1], s.get());
            }
            // a number no version ever wrote is ignored
            for (int odd : new int[]{4, 99, -1}) {
                s.reset();
                s.load(new JsonPrimitive(odd));
                check("source " + s.key + ": " + odd + " ignored", s.get() == s.def, s.get());
            }
        }
        // a code made now: 2.1.3 finds Urchin under 3, and it comes back as Urchin
        Modules.statsSource.index = Modules.statsLobbySource.index = 2;
        String code = Presets.export();
        JsonObject m = Presets.parse(code).getAsJsonObject("m");
        check("source: Urchin leaves in a code as 3", numIs(m, "playerstats", "s", "source", 3) && numIs(m, "playerstats", "s", "lobbysource", 3), obj(m, "playerstats"));
        boolean ok = load(code);
        check("source: Urchin comes back from it", ok && Modules.statsSource.get() == 2 && Modules.statsLobbySource.get() == 2, Modules.statsSource.display());
        // a choice that lost nothing is saved as before
        int style = Modules.statsTabStyle.index;
        Modules.statsTabStyle.index = 2;
        check("source: other choices keep their numbers", Modules.statsTabStyle.save().getAsInt() == 2, Modules.statsTabStyle.save());
        Modules.statsTabStyle.index = style;
    }

    /** An FZ1 code (the first format: JSON, deflated). */
    private static String fz1Code(String js) {
        java.util.zip.Deflater def = new java.util.zip.Deflater(9, true);
        def.setInput(js.getBytes(StandardCharsets.UTF_8));
        def.finish();
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        while (!def.finished()) z.write(buf, 0, def.deflate(buf));
        def.end();
        return Presets.PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(z.toByteArray());
    }

    // ------------------------------------------------------------------ hash collisions, slider ranges (risks 3 and 4)

    private static void hashes() {
        Map<Integer, String> seen = new HashMap<Integer, String>();
        List<String> clashes = new ArrayList<String>();
        List<String> names = new ArrayList<String>();
        names.add(Presets.SPLIT_MARK);
        names.add(Presets.LAYOUT_MARK);
        names.add(Presets.TAGSTYLE_MARK);
        for (Module m : all()) {
            names.add("m:" + m.id);
            for (Setting s : m.settings) names.add(m.id + "." + s.key);
        }
        for (String[] row : Config.SPLIT) for (int k = 2; k < row.length; k++) names.add(row[1] + "." + row[k]);
        for (String[] g : Relayout.ghosts()) names.add(g[1] == null ? "m:" + g[0] : g[0] + "." + g[1]);
        for (String n : names) {
            int h = Presets.hash21(n);
            String o = seen.get(h);
            if (o != null && !o.equals(n)) clashes.add(o + " = " + n);
            else seen.put(h, n);
        }
        check("hash: no two names share a hash", clashes.isEmpty(), clashes);
        // positions are their own table
        Set<Integer> pos = new HashSet<Integer>();
        boolean posOk = true;
        for (HudElement e : FzHud.elements) posOk &= pos.add(Presets.hash21("p:" + e.id));
        check("hash: HUD positions unique", posOk, pos.size());
        // every ghost reaches the table and decodes into its old place
        Map<Integer, Object[]> table = Presets.hashTable();
        boolean ghostsOk = true;
        for (String[] g : Relayout.ghosts()) {
            Object[] t = table.get(Presets.hash21(g[1] == null ? "m:" + g[0] : g[0] + "." + g[1]));
            ghostsOk &= t != null && g[0].equals(t[0]) && (g[1] == null ? t[1] == null : g[1].equals(t[1]));
        }
        check("hash: every ghost decodes into its old place", ghostsOk, Relayout.ghosts().size());
    }

    private static void sliderSpecs() {
        int checked = 0;
        List<String> bad = new ArrayList<String>();
        for (String[] mv : Relayout.MOVE) {
            Module nw = mod(mv[2]);
            Setting target = null;
            if (nw != null) for (Setting s : nw.settings) if (s.key.equals(mv[3])) target = s;
            if (target == null) {
                bad.add("missing " + mv[2] + "." + mv[3]);
                continue;
            }
            if (!(target instanceof SliderSetting)) continue;
            SliderSetting sl = (SliderSetting) target;
            Object[] old = null;
            for (Object[] o : Relayout.OLD_SLIDERS) if (o[0].equals(mv[0] + "." + mv[1])) old = o;
            if (old == null) {
                bad.add("no old spec " + mv[0] + "." + mv[1]);
                continue;
            }
            checked++;
            if (!near(sl.min, (Double) old[1]) || !near(sl.max, (Double) old[2]) || !near(sl.step, (Double) old[3]) || !near(sl.def, (Double) old[4])) {
                bad.add(mv[0] + "." + mv[1] + " -> " + mv[2] + "." + mv[3]);
            }
        }
        check("sliders: every moved slider keeps min / max / step / default", bad.isEmpty() && checked == Relayout.OLD_SLIDERS.length, checked + " " + bad);
        // copied settings: same kind and range
        boolean copyOk = true;
        for (String[] c : Relayout.COPY) {
            Setting a = null, b = null;
            for (Setting s : mod(c[0]).settings) if (s.key.equals(c[1])) a = s;
            for (Setting s : mod(c[2]).settings) if (s.key.equals(c[3])) b = s;
            copyOk &= a != null && b != null && a.getClass() == b.getClass();
            if (a instanceof SliderSetting && b instanceof SliderSetting) {
                copyOk &= near(((SliderSetting) a).min, ((SliderSetting) b).min) && near(((SliderSetting) a).step, ((SliderSetting) b).step);
            }
        }
        check("sliders: copied clock settings match", copyOk, "");
    }
}
