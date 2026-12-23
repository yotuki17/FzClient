package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import org.lwjgl.opengl.GL11;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Optimization "文字の描画を使い回す". Minecraft builds every letter of every text again in every frame. Here a
 * text that is drawn a second time (same letters, colour, shadow) is kept as a display list on the graphics card
 * and only called from then on. Texts that change all the time are never kept, and a kept text that has not been
 * drawn for 30 seconds is thrown away. One cache per font (see MixinFontRenderer).
 */
public final class FontCache {
    public static final class Entry {
        String text;
        boolean shadow, unicode;
        /** The styles (bold, italic...) that were on already when it began. */
        int style;
        float r, g, b, a;
        /** The display list (0 = seen once, not kept yet). */
        public int list;
        /** How far the text moved the pen. */
        public float width;
        /** The texture the list leaves bound (-1 = it binds none). */
        public int tex = -1;
        /** The colour of its last colour code: the font keeps that, and a text of several lines goes on with it. */
        public boolean coloured;
        public int color;
        /** The styles that are on after it: the game goes on with them (a text's shadow comes first, then the text itself). */
        public int after;
        /** World texts with a shader pack: the picture all letters are in; refused = never kept. */
        public net.minecraft.util.ResourceLocation picture;
        public boolean refused;
        int used;
        Entry next;
    }

    private static final boolean OFF = System.getProperty("fzclient.nofontcache") != null;
    private static Boolean otherMod;

    /** Switched on, and no other mod that does the same thing is installed. */
    public static boolean on() {
        if (OFF || !Modules.optimize.enabled || !Modules.optFont.get()) return false;
        if (otherMod == null) {
            boolean other = false;
            try {
                other = net.minecraftforge.fml.common.Loader.isModLoaded("patcher");
            } catch (Throwable ignored) {
            }
            otherMod = other;
        }
        return !otherMod;
    }

    private static java.lang.reflect.Field shaderPack, shaderWorld;
    private static boolean shadersLooked;

    /** A shader pack is loaded (OptiFine), also outside the world drawing. */
    public static boolean shaderPackOn() {
        shadersWorld();
        try {
            return shaderPack != null && shaderPack.getBoolean(null);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * True while OptiFine draws the world through a shader pack. Binding a texture then also binds its normal
     * and specular pictures on other texture units and sets shader values; a replayed list would do that behind
     * the game's back (wrong pictures on blocks afterwards), so texts in the world (name tags, signs) are kept
     * in another way then (see MixinFontRenderer). The HUD and menus are not affected.
     */
    public static boolean shadersWorld() {
        if (!shadersLooked) {
            shadersLooked = true;
            try {
                Class<?> c;
                try {
                    c = Class.forName("net.optifine.shaders.Shaders");
                } catch (ClassNotFoundException old) {
                    c = Class.forName("shadersmod.client.Shaders");   // OptiFine L5 and older
                }
                shaderPack = c.getField("shaderPackLoaded");
                shaderWorld = c.getField("isRenderingWorld");
            } catch (Throwable noOptiFine) {
                shaderPack = null;
                shaderWorld = null;
            }
        }
        if (shaderPack == null || shaderWorld == null) return false;
        try {
            return shaderPack.getBoolean(null) && shaderWorld.getBoolean(null);
        } catch (Throwable t) {
            return false;
        }
    }

    private static java.lang.reflect.Field glow;
    private static boolean glowLooked;

    /**
     * OptiFine draws a block or mob with glowing parts (a resource pack with "emissive" pictures) a second time, and
     * then gives an empty picture for every one that does not glow. A text recorded there would stay invisible, and a
     * recorded one would glow: so the text is drawn the normal way then.
     */
    public static boolean glowing() {
        if (!glowLooked) {
            glowLooked = true;
            try {
                java.lang.reflect.Field f = Class.forName("net.optifine.EmissiveTextures").getDeclaredField("renderEmissive");
                f.setAccessible(true);
                glow = f;
            } catch (Throwable noOptiFine) {
                // or one without this
            }
        }
        try {
            return glow != null && glow.getBoolean(null);
        } catch (IllegalAccessException e) {
            return false;
        }
    }

    /** Buckets by the text's hash; the few entries of one text (colours, shadow) hang in a chain. */
    private final Map<String, Entry> map = new HashMap<String, Entry>();
    private int purgedAt, fullAt = -1, size;
    private boolean customColors;

    /** The entry of this text and look, or null when it was never drawn. */
    public Entry find(String text, boolean shadow, boolean unicode, int style, float r, float g, float b, float a) {
        int now = Stamp.ticks;
        if (customColors != OptiFineInfo.customColors()) {
            clear();
            customColors = OptiFineInfo.customColors();
        }
        if (now - purgedAt >= 200 || now < purgedAt) purge(now, 600);
        for (Entry e = map.get(text); e != null; e = e.next) {
            if (e.shadow == shadow && e.unicode == unicode && e.style == style && e.r == r && e.g == g && e.b == b && e.a == a) {
                e.used = now;
                return e;
            }
        }
        return null;
    }

    /** No random letters and no lines through or under the text. */
    public static boolean plainStyle(String text) {
        for (int i = text.indexOf('\u00a7'); i >= 0 && i + 1 < text.length(); i = text.indexOf('\u00a7', i + 1)) {
            if ("kKmMnN".indexOf(text.charAt(i + 1)) >= 0) return false;
        }
        return true;
    }

    /** Remembers that this text was drawn once. */
    public Entry note(String text, boolean shadow, boolean unicode, int style, float r, float g, float b, float a) {
        if (size > 6000) {
            // full (rainbow or fading texts are new in every frame): clean up once a tick at most, not for every text
            int now = Stamp.ticks;
            if (now == fullAt) return null;
            fullAt = now;
            purge(now, 20);
            if (size > 6000) return null;
        }
        Entry e = new Entry();
        e.text = text;
        e.shadow = shadow;
        e.unicode = unicode;
        e.style = style;
        e.r = r;
        e.g = g;
        e.b = b;
        e.a = a;
        e.used = Stamp.ticks;
        e.next = map.get(text);
        map.put(text, e);
        size++;
        return e;
    }

    /** Throws away what was not drawn for maxAge ticks. */
    private void purge(int now, int maxAge) {
        purgedAt = now;
        for (Iterator<Map.Entry<String, Entry>> it = map.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Entry> en = it.next();
            Entry head = null, tail = null;
            for (Entry e = en.getValue(); e != null; ) {
                Entry nx = e.next;
                if (now - e.used > maxAge || now < e.used) {
                    if (e.list != 0) GL11.glDeleteLists(e.list, 1);
                    size--;
                } else {
                    e.next = null;
                    if (head == null) head = e; else tail.next = e;
                    tail = e;
                }
                e = nx;
            }
            if (head == null) it.remove(); else en.setValue(head);
        }
    }

    /** Throws everything away (the font's pictures or colours changed). */
    public void clear() {
        for (Entry head : map.values()) {
            for (Entry e = head; e != null; e = e.next) if (e.list != 0) GL11.glDeleteLists(e.list, 1);
        }
        map.clear();
        size = 0;
    }
}
