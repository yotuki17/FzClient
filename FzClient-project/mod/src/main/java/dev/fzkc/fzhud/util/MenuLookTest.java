package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.billiards.gui.BilliardMenuScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardPauseScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardResultScreen;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.PixelGridSetting;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.cosmetic.Cosmetics;
import dev.fzkc.fzhud.gui.AccountScreen;
import dev.fzkc.fzhud.gui.CosmeticsScreen;
import dev.fzkc.fzhud.gui.CrosshairEditor;
import dev.fzkc.fzhud.gui.EditScreen;
import dev.fzkc.fzhud.gui.FzMainMenu;
import dev.fzkc.fzhud.gui.GalleryScreen;
import dev.fzkc.fzhud.gui.KeyBindScreen;
import dev.fzkc.fzhud.gui.ModsScreen;
import dev.fzkc.fzhud.gui.PresetScreen;
import dev.fzkc.fzhud.gui.ServerSwitchScreen;
import dev.fzkc.fzhud.gui.SettingsScreen;
import dev.fzkc.fzhud.gui.StatsScreen;
import dev.fzkc.fzhud.gui.VcScreen;
import dev.fzkc.fzhud.hud.Crosshair;
import dev.fzkc.fzhud.hud.HudElement;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.History;
import dev.fzkc.fzhud.stats.PlayerData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiOptions;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.util.ScreenShotHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Dev check (-Dfzclient.uitest=menulook): one picture of every menu, for each style in -Dfzclient.styles (numbers of the
 * "スタイル" choice, for example 0,5; without it the current one): the module list, settings pages and their windows, all
 * the other screens, the game's own screens, then the same menu with the sidebar elsewhere, other sizes, roundness, colours
 * and a narrow window. -Dfzclient.views=mods,chat takes only the views whose names begin so.
 */
public final class MenuLookTest {
    private MenuLookTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final int TICKS = 15;

    private interface Open { void run(Minecraft mc) throws Exception; }

    private static final class View {
        final String name;
        final Open open, after;

        View(String name, Open open, Open after) {
            this.name = name;
            this.open = open;
            this.after = after;
        }
    }

    private static final List<View> VIEWS = new ArrayList<View>();
    private static int[] styles;
    private static int glErrors, failed;

    private static void view(String name, Open o) { view(name, o, null); }

    private static void view(String name, Open o, Open after) {
        String only = System.getProperty("fzclient.views", "");
        boolean want = only.isEmpty();
        for (String s : only.split(",")) want |= !s.isEmpty() && name.startsWith(s);
        if (want) VIEWS.add(new View(name, o, after));
    }

    private static Module find(String id) {
        for (Module m : Modules.FEATURES) if (m.id.equals(id)) return m;
        for (Module m : FzHud.elements) if (m.id.equals(id)) return m;
        return null;
    }

    private static Open mods(final int cat, final float scroll, final String search) {
        return new Open() {
            public void run(Minecraft mc) {
                ModsScreen.devShow(cat);
                ModsScreen s = new ModsScreen(null);
                mc.displayGuiScreen(s);
                if (search != null) s.devQuery(search);
                s.devScroll(scroll);
            }
        };
    }

    private static Open page(final String id, final int page, final float scroll, final String popup) {
        return new Open() {
            public void run(Minecraft mc) {
                SettingsScreen s = id == null ? new SettingsScreen(Modules.clientPage(), null) : new SettingsScreen(find(id), null);
                s.devPage(page);
                s.devScroll(scroll);
                mc.displayGuiScreen(s);
                if (popup != null) s.devPopup(popup);
            }
        };
    }

    private static Open screen(final GuiScreen s) {
        return new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(s); } };
    }

    /** The same two menus after a change of a setting, which is taken back afterwards. */
    private static void with(String name, final Runnable set, final Runnable back) {
        final Open list = mods(0, 0, null), chat = page("chat", 0, 0, null);
        Open undo = new Open() { public void run(Minecraft mc) { back.run(); } };
        view(name + "_mods", new Open() { public void run(Minecraft mc) throws Exception { set.run(); list.run(mc); } }, undo);
        view(name + "_chat", new Open() { public void run(Minecraft mc) throws Exception { set.run(); chat.run(mc); } }, undo);
    }

    /** Billiards is only there while its setting is on; {@code match}: during a game against the computer. */
    private static void billiards(String name, final boolean match, final Open o) {
        final boolean before = Modules.billiards.enabled;
        view(name, new Open() {
            public void run(Minecraft mc) throws Exception {
                Modules.billiards.enabled = true;
                if (match) BilliardSession.startCpu(false);
                o.run(mc);
            }
        }, new Open() {
            public void run(Minecraft mc) {
                if (match) BilliardSession.quit();
                Modules.billiards.enabled = before;
            }
        });
    }

    private static void views() {
        view("mods", mods(0, 0, null));
        view("mods_down", mods(0, 230, null));
        view("mods_few", mods(4, 0, null));
        view("mods_search", mods(0, 0, "chat"));
        view("mods_none", mods(0, 0, "zzzz"));
        view("chat", page("chat", 0, 0, null));
        view("appearance", page("glassui", 0, 0, null));
        view("appearance_end", page("glassui", 0, 5000, null));
        view("stats", page("playerstats", 0, 0, null));
        view("keystrokes", page("keystrokes", 0, 0, null));
        view("client", page(null, 0, 0, null));
        view("window_choice", page("glassui", 0, 0, "theme"));
        view("window_colour", page("glassui", 0, 0, "accent"));
        view("accounts", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new AccountScreen(null)); } });
        view("cosmetics", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new CosmeticsScreen(null)); } });
        final int language = Modules.langChoice.index;
        for (final int lang : new int[]{0, 1}) {
            view((lang == 0 ? "" : "english_") + "cosmetics_unlinked", new Open() {
                public void run(Minecraft mc) {
                    Modules.langChoice.index = lang;
                    CosmeticsScreen.devLink(Cosmetics.LINK_NO);
                    mc.displayGuiScreen(new CosmeticsScreen(null));
                }
            }, new Open() {
                public void run(Minecraft mc) {
                    Modules.langChoice.index = language;
                    CosmeticsScreen.devLink(-1);
                }
            });
        }
        view("gallery", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new GalleryScreen(null, null)); } });
        view("presets", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new PresetScreen(null)); } });
        view("servers", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new ServerSwitchScreen(null)); } });
        view("voice", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new VcScreen(null)); } });
        view("keybinds", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new KeyBindScreen(null)); } });
        for (final HudElement e : FzHud.elements) {
            if (!(e instanceof Crosshair)) continue;
            for (Setting s : e.settings) {
                if (!(s instanceof PixelGridSetting)) continue;
                final PixelGridSetting grid = (PixelGridSetting) s;
                view("crosshair", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new CrosshairEditor(grid, (Crosshair) e, null)); } });
                break;
            }
        }
        for (final boolean list : new boolean[]{false, true}) view(list ? "pv_list" : "pv", new Open() {
            public void run(Minecraft mc) {
                Map<String, Long> c = new HashMap<String, Long>();
                Object[] v = {"bw.star", 462, "bw.w", 1000, "bw.l", 1923, "bw.fk", 6390, "bw.fd", 3000, "bw.k", 5300, "bw.d", 10000,
                        "bw.bb", 1420, "bw.bl", 1000, "bw.wse", 12};
                for (int i = 0; i < v.length; i += 2) c.put((String) v[i], ((Number) v[i + 1]).longValue());
                StatsScreen s = new StatsScreen("Test", Game.BEDWARS, null, History.Period.TOTAL);
                mc.displayGuiScreen(s);
                s.devShow(PlayerData.dev(new UUID(1, 1), "Test", false, c), Game.BEDWARS, null, History.Period.TOTAL, list);
            }
        });
        billiards("billiards", false, new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new BilliardMenuScreen(null)); } });
        billiards("billiards_paused", true, new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new BilliardPauseScreen(null)); } });
        billiards("billiards_playing", true, new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(null); } });
        billiards("billiards_won", true, new Open() {
            public void run(Minecraft mc) {
                BilliardSession.resultWin = true;
                BilliardSession.resultTitle = Lang.t("勝ち！");
                mc.displayGuiScreen(new BilliardResultScreen(null));
            }
        });
        // the card right on the game picture, for a match that ends while another screen is open
        billiards("billiards_lost", true, new Open() {
            public void run(Minecraft mc) {
                mc.displayGuiScreen(null);
                BilliardSession.resultWin = false;
                BilliardSession.resultTitle = Lang.t("負け…");
                BilliardSession.resultAt = System.currentTimeMillis();
            }
        });
        view("hudedit", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new EditScreen(null)); } });
        view("esc", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new GuiIngameMenu()); } });
        view("options", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new GuiOptions(null, mc.gameSettings)); } });
        view("title", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new FzMainMenu()); } });

        final int side = Modules.uiSidebarSide.index, place = Modules.uiPosition.index, columns = Modules.uiColumns.index;
        final double size = Modules.uiSize.get(), radius = Modules.uiRadius.get(), solid = Modules.uiPanelOpacity.get(), tint = Modules.glassTint.get();
        final int accent = Modules.uiAccent.rgb, panel = Modules.uiPanelColor.rgb;
        with("sideright", new Runnable() { public void run() { Modules.uiSidebarSide.index = 1; } }, new Runnable() { public void run() { Modules.uiSidebarSide.index = side; } });
        with("sidetop", new Runnable() { public void run() { Modules.uiSidebarSide.index = 2; } }, new Runnable() { public void run() { Modules.uiSidebarSide.index = side; } });
        with("menuleft", new Runnable() { public void run() { Modules.uiPosition.index = 1; Modules.uiSize.set(80); } },
                new Runnable() { public void run() { Modules.uiPosition.index = place; Modules.uiSize.set(size); } });
        with("menuright", new Runnable() { public void run() { Modules.uiPosition.index = 2; } }, new Runnable() { public void run() { Modules.uiPosition.index = place; } });
        with("small", new Runnable() { public void run() { Modules.uiSize.set(70); } }, new Runnable() { public void run() { Modules.uiSize.set(size); } });
        with("square", new Runnable() { public void run() { Modules.uiRadius.set(0); } }, new Runnable() { public void run() { Modules.uiRadius.set(radius); } });
        with("round", new Runnable() { public void run() { Modules.uiRadius.set(200); } }, new Runnable() { public void run() { Modules.uiRadius.set(radius); } });
        with("clear", new Runnable() { public void run() { Modules.uiPanelOpacity.set(40); } }, new Runnable() { public void run() { Modules.uiPanelOpacity.set(solid); } });
        with("tint0", new Runnable() { public void run() { Modules.glassTint.set(0); } }, new Runnable() { public void run() { Modules.glassTint.set(tint); } });
        with("tint100", new Runnable() { public void run() { Modules.glassTint.set(100); } }, new Runnable() { public void run() { Modules.glassTint.set(tint); } });
        with("columns4", new Runnable() { public void run() { Modules.uiColumns.index = 4; } }, new Runnable() { public void run() { Modules.uiColumns.index = columns; } });
        with("pink", new Runnable() { public void run() { Modules.uiAccent.rgb = 0xFFB7C5; Modules.uiPanelColor.rgb = 0x2A1622; } },
                new Runnable() { public void run() { Modules.uiAccent.rgb = accent; Modules.uiPanelColor.rgb = panel; } });
        with("violet", new Runnable() { public void run() { Modules.uiAccent.rgb = 0x9B8CFF; Modules.uiPanelColor.rgb = 0x0E0B1E; } },
                new Runnable() { public void run() { Modules.uiAccent.rgb = accent; Modules.uiPanelColor.rgb = panel; } });
        with("lightpanel", new Runnable() { public void run() { Modules.uiPanelColor.rgb = 0xDDE6EA; } }, new Runnable() { public void run() { Modules.uiPanelColor.rgb = panel; } });
        final int decor = Modules.uiDecor.index;
        with("plain", new Runnable() { public void run() { Modules.uiDecor.index = 1; } }, new Runnable() { public void run() { Modules.uiDecor.index = decor; } });
        final boolean flows = Modules.uiAccent.chroma;
        with("chroma", new Runnable() { public void run() { Modules.uiAccent.chroma = true; } }, new Runnable() { public void run() { Modules.uiAccent.chroma = flows; } });
        final Open chat = page("chat", 0, 0, null);
        view("narrow_chat", new Open() { public void run(Minecraft mc) throws Exception { SettingsScreen.devMaxW = 430; chat.run(mc); } },
                new Open() { public void run(Minecraft mc) { SettingsScreen.devMaxW = 0; } });
        final int lang = Modules.langChoice.index;
        view("english_mods", new Open() { public void run(Minecraft mc) throws Exception { Modules.langChoice.index = 1; mods(0, 0, null).run(mc); } },
                new Open() { public void run(Minecraft mc) { Modules.langChoice.index = lang; } });
        view("english_appearance", new Open() { public void run(Minecraft mc) throws Exception { Modules.langChoice.index = 1; page("glassui", 0, 0, null).run(mc); } },
                new Open() { public void run(Minecraft mc) { Modules.langChoice.index = lang; } });
    }

    /** How long the open menu takes to draw, with everything the graphics card has to do for it (-Dfzclient.menutime=true). */
    private static void time(Minecraft mc, String name, int style) {
        mc.entityRenderer.setupOverlayRendering();
        long start = 0;
        for (int i = 0; i < 260; i++) {
            if (i == 60) {
                GL11.glFinish();
                start = System.nanoTime();
            }
            mc.currentScreen.drawScreen(2, 2, 0f);
        }
        GL11.glFinish();
        LOG.info("menulook time " + name + " (style " + style + "): " + (System.nanoTime() - start) / 200 / 1000 + " us per frame");
    }

    private static int before;

    /** A mob in its red flash: the game leaves another texture mode behind after it, for the rest of the session. */
    private static void hurt(Minecraft mc) {
        if (mc.theWorld == null) return;
        EntityZombie mob = new EntityZombie(mc.theWorld);
        mob.hurtTime = mob.maxHurtTime = 10;
        GuiInventory.drawEntityOnScreen(60, 90, 30, 0, 0, mob);
        LOG.info("menulook a mob was hurt, texture mode 0x" + Integer.toHexString(GL11.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE)));
    }

    public static void tick(Minecraft mc, int w) {
        if (w == 30) {
            mc.ingameGUI.getChatGUI().clearChatMessages();
            before = Modules.uiStyle.index;
            String[] want = System.getProperty("fzclient.styles", "" + before).split(",");
            styles = new int[want.length];
            for (int i = 0; i < want.length; i++) styles[i] = Math.min(Integer.parseInt(want[i].trim()), Modules.uiStyle.options.length - 1);
            // a few cards that are switched on, so both looks are in the pictures
            for (String id : new String[]{"keystrokes", "fps", "cps", "potion", "chat"}) if (find(id) != null) find(id).enabled = true;
            ModsScreen.devNoTip = true;
            hurt(mc);
            views();
            LOG.info("menulook views " + VIEWS.size() + " x " + styles.length);
        }
        if (w < 40) return;
        int i = (w - 40) / TICKS, k = (w - 40) % TICKS;
        if (i >= VIEWS.size() * styles.length) {
            if (k != 0 || i > VIEWS.size() * styles.length) return;
            Modules.uiStyle.index = before;
            mc.displayGuiScreen(null);
            LOG.info("menulook " + (glErrors == 0 && failed == 0 ? "PASS" : "FAIL") + ": GL errors " + glErrors + ", views that failed " + failed);
            LOG.info("menulook done");
            mc.shutdown();
            return;
        }
        View v = VIEWS.get(i % VIEWS.size());
        int style = styles[i / VIEWS.size()];
        try {
            if (k == 0) {
                Modules.uiStyle.index = style;
                GL11.glGetError();
                v.open.run(mc);
            } else if (k == TICKS - 2) {
                int e = GL11.glGetError();
                if (e != 0) {
                    glErrors++;
                    LOG.info("menulook GL error " + e + " in " + v.name + " (style " + style + ")");
                }
                ScreenShotHelper.saveScreenshot(mc.mcDataDir, "s" + style + "_" + v.name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
                if (Boolean.getBoolean("fzclient.menutime") && mc.currentScreen != null) time(mc, v.name, style);
            } else if (k == TICKS - 1 && v.after != null) {
                v.after.run(mc);
            }
        } catch (Throwable t) {
            failed++;
            LOG.warn("menulook FAIL " + v.name + " (style " + style + ")", t);
        }
    }
}
