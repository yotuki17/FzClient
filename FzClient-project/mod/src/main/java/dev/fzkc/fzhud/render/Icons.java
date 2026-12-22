package dev.fzkc.fzhud.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

import java.util.HashMap;
import java.util.Map;

/**
 * Menu icons (Lucide, ISC license) packed into one small texture: textures/icons.png, 48px cells, 16 per row (768x336).
 * Drawn white, 24-unit Lucide grid scaled to 42px with 3px padding, 4px stroke.
 * One texture bind per icon, tinted with any colour (chroma works too).
 */
public final class Icons {
    private Icons() {}

    private static final ResourceLocation ATLAS = new ResourceLocation("fzclient", "textures/icons.png");
    private static final int CELL = 48, COLS = 16, W = 768, H = 336;
    // Cell number = position in this list: only append, never reorder (mic / mic_off are cells 86 and 87,
    // winkey .. relay are cells 88 .. 110). "performance" and "bgfps" stay although no module uses them now.
    private static final String[] KEYS = {
            "cat_all",
            "cat_hud",
            "cat_pvp",
            "cat_visual",
            "cat_chat",
            "cat_server",
            "cat_utility",
            "animations",
            "armor",
            "autogg",
            "bgfps",
            "blockoutline",
            "borderless",
            "branding",
            "chathistory",
            "chattweaks",
            "clock",
            "combo",
            "compass",
            "coords",
            "cps",
            "crosshair",
            "deathcoords",
            "discord",
            "fps",
            "fullbright",
            "guiscale",
            "hotbarscroll",
            "ime",
            "itemcounter",
            "itemphysics",
            "keystrokes",
            "lowhp",
            "memory",
            "motionblur",
            "nametags",
            "noloading",
            "overlays",
            "particles",
            "ping",
            "potions",
            "reach",
            "reconnect",
            "saturation",
            "scoreboard",
            "screenshot",
            "server",
            "smoothchat",
            "spotify",
            "status",
            "tab",
            "theme",
            "timechanger",
            "tnttimer",
            "togglesprint",
            "tps",
            "translator",
            "zoom",
            "chat",
            "menu_single",
            "menu_multi",
            "menu_hypixel",
            "menu_fz",
            "menu_options",
            "menu_mods",
            "menu_quit",
            "menu_account",
            "fallback",
            "hitbox",
            "hitdelayfix",
            "rawinput",
            "glassui",
            "targethud",
            "performance",
            "optimize",
            "fixes",
            "discordvc",
            "cosmetics",
            "skinlayers",
            "partydetect",
            "playerstats",
            "droplock",
            "launcherkeys",
            "language",
            "menusound",
            "clientsettings",
            "mic",
            "mic_off",
            "winkey",          // 88 keyboard-off
            "snaplook",        // rotate-ccw
            "itempos",         // move-3d
            "partywarp",       // user-plus
            "requeue",         // repeat
            "watchlist",       // binoculars
            "heightlimit",     // arrow-up-to-line
            "hypixel",         // eraser (Hypixel Cleanup)
            "billiards",       // 96 circle-dot
            "partycallout",    // megaphone
            "namehider",       // venetian-mask
            "hurtcam",         // heart-crack
            "levelhead",       // star
            "speed",           // gauge
            "gentimer",        // hourglass
            "bwteam",          // flag
            "teamupgrades",    // chevrons-up
            "debugscreen",     // square-terminal
            "colorgrade",      // palette
            "cheatdetect",     // shield-alert
            "recruit",         // user-search
            "chatalerts",      // bell-ring
            "relay"            // 110 webhook
    };
    private static final Map<String, Integer> INDEX = new HashMap<String, Integer>();

    static {
        for (int i = 0; i < KEYS.length; i++) INDEX.put(KEYS[i], i);
    }

    /** Stamp.resources when the smooth filter was last set (a resource reload makes a new texture). */
    private static int filteredStamp = -1;

    /** Ids that share another one's picture (a HUD element uses its feature's icon). */
    private static String alias(String key) {
        if ("translate".equals(key)) return "translator";
        if ("parties".equals(key)) return "partydetect";
        if ("watchhud".equals(key)) return "watchlist";
        if ("fzvc".equals(key)) return "discordvc";   // legacy id
        return key;
    }

    /** Draws the icon for a module id (or "cat_xxx"); unknown ids get a plain circle. */
    public static void draw(String key, float x, float y, float size, int argb) {
        // modules that share another one's picture (FzClient VC uses the voice chat icon of Discord VC)
        Integer i = INDEX.get(alias(key));
        if (i == null) i = INDEX.get("fallback");
        if (((argb >>> 24) & 0xFF) == 0) return;
        int c = R.solid(argb);

        Minecraft.getMinecraft().getTextureManager().bindTexture(ATLAS);
        if (filteredStamp != dev.fzkc.fzhud.util.Stamp.resources) {
            // smooth scaling for the small sizes the menu uses (stored with the texture; set again after a reload)
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            filteredStamp = dev.fzkc.fzhud.util.Stamp.resources;
        }
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.disableAlpha();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.color(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f, ((argb >>> 24) & 0xFF) / 255f);

        float u0 = (i % COLS) * CELL / (float) W, v0 = (i / COLS) * CELL / (float) H;
        float u1 = u0 + CELL / (float) W, v1 = v0 + CELL / (float) H;
        Tessellator t = Tessellator.getInstance();
        WorldRenderer r = t.getWorldRenderer();
        r.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        r.pos(x, y + size, 0).tex(u0, v1).endVertex();
        r.pos(x + size, y + size, 0).tex(u1, v1).endVertex();
        r.pos(x + size, y, 0).tex(u1, v0).endVertex();
        r.pos(x, y, 0).tex(u0, v0).endVertex();
        t.draw();
        GlStateManager.enableAlpha();
        GlStateManager.color(1f, 1f, 1f, 1f);
    }

    public static String category(int menuIndex) {
        switch (menuIndex) {
            case 1: return "cat_hud";
            case 2: return "cat_pvp";
            case 3: return "cat_visual";
            case 4: return "cat_server";
            case 5: return "menu_hypixel";
            case 6: return "cat_utility";
            case 7: return "cat_chat";
            default: return "cat_all";
        }
    }
}
