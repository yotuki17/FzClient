package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.PageSetting;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.gui.ModsScreen;
import dev.fzkc.fzhud.gui.SettingsScreen;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * Dev check (-Dfzclient.uitest=settingslook): pictures of the settings screen, every page of the chat and overlay
 * modules (and the ones split out of them, when they exist), some pages that have a preview or none, the module
 * grid with a few categories and searches; in Japanese, then in English. Ids that do not exist are skipped, so the
 * same check takes the before and after pictures. -Dfzclient.looktag=before puts that word in the file names.
 */
public final class SettingsLookTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final String TAG = System.getProperty("fzclient.looktag", "look");
    private static final String[] IDS = {"chat", "translate", "chatalerts", "recruit", "relay", "playerstats", "cheatdetect",
            "debugscreen", "glassui", "clientsettings", "crosshair", "cosmetics", "partycallout", "keystrokes"};

    private interface Step { void run(Minecraft mc); }

    private static final List<Step> steps = new ArrayList<Step>();
    private static final List<String> names = new ArrayList<String>();
    private static int langBefore, styleBefore, posBefore;
    private static SettingsScreen screen;

    private SettingsLookTest() {}

    private static Module find(String id) {
        if (id.equals("clientsettings")) return Modules.clientPage();
        for (Module m : Modules.FEATURES) if (m.id.equals(id)) return m;
        for (Module m : dev.fzkc.fzhud.FzHud.elements) if (m.id.equals(id)) return m;
        return null;
    }

    private static int pages(Module m) {
        int n = 0;
        for (Setting s : m.settings) if (s instanceof PageSetting) n++;
        return Math.max(1, n);
    }

    private static void add(String name, Step s) {
        names.add(name);
        steps.add(s);
    }

    private static void openPage(final String id, final int page, final float scroll) {
        final Module m = find(id);
        add(null, new Step() {
            public void run(Minecraft mc) {
                screen = id.equals("clientsettings") ? new SettingsScreen(Modules.clientPage(), null) : SettingsScreen.devOpen(id, null);
                if (screen == null) return;
                screen.devPage(page);
                screen.devScroll(scroll);
                mc.displayGuiScreen(screen);
            }
        });
    }

    /**
     * -Dfzclient.lookonly=cleanup: the 2.0.9 module list only. Every category tab of the module grid, the merged / split
     * modules' pages and searches for old names, in Japanese and in English.
     */
    private static void cleanup() {
        String[] langs = {"ja", "en"};
        String[] ids = {"clientsettings", "optimize", "autogg", "hurtcam", "overlays", "levelhead", "nametags", "clock", "speed", "branding"};
        String[] queries = {"Optimization", "Unfocused", "Overlay", "Name Hider", "Auto GL", "Compass", "Movement"};
        add(null, new Step() { public void run(Minecraft mc) { ModsScreen.devNoTip = true; } });
        // the Clock and the Speedometer at their default places (the speed line used to be the Clock's second line)
        final Module clock = find("clock"), speed = find("speed");
        if (clock != null && speed != null) {
            final boolean[] was = {clock.enabled, speed.enabled};
            add(null, new Step() {
                public void run(Minecraft mc) {
                    clock.enabled = speed.enabled = true;
                    mc.displayGuiScreen(null);
                }
            });
            add(TAG + "_hud_clock_speed", null);
            add(null, new Step() {
                public void run(Minecraft mc) {
                    clock.enabled = was[0];
                    speed.enabled = was[1];
                }
            });
        }
        for (int li = 0; li < langs.length; li++) {
            final int lang = li;
            add(null, new Step() { public void run(Minecraft mc) { Modules.langChoice.index = lang; } });
            for (int c = 0; c <= Module.Category.values().length; c++) {
                final int cat = c;
                add(null, new Step() {
                    public void run(Minecraft mc) {
                        ModsScreen.devShow(cat);
                        mc.displayGuiScreen(new ModsScreen(null));
                    }
                });
                add(TAG + "_" + langs[li] + "_mods_cat" + c, null);
                // the cards further down (All, HUD, Hypixel have more than one screen of them)
                float[] more = c == 0 ? new float[]{400, 800, 1200, 5000} : c == 1 || c == 5 ? new float[]{5000} : new float[0];
                for (final float to : more) {
                    add(null, new Step() {
                        public void run(Minecraft mc) {
                            if (mc.currentScreen instanceof ModsScreen) ((ModsScreen) mc.currentScreen).devScroll(to);
                        }
                    });
                    add(TAG + "_" + langs[li] + "_mods_cat" + c + "_s" + (int) to, null);
                }
            }
            for (String id : ids) {
                Module m = find(id);
                if (m == null) continue;
                for (int p = 0; p < pages(m); p++) {
                    openPage(id, p, 0);
                    add(TAG + "_" + langs[li] + "_" + id + "_p" + p, null);
                }
                if (id.equals("clientsettings")) {
                    // Raw Input sits under Borderless Fullscreen, further down
                    for (int to : new int[]{500, 1000, 1500, 2000, 5000}) {
                        openPage(id, 0, to);
                        add(TAG + "_" + langs[li] + "_" + id + "_s" + to, null);
                    }
                }
                if (id.equals("autogg") || id.equals("nametags") || id.equals("branding")) {
                    openPage(id, 0, 5000);
                    add(TAG + "_" + langs[li] + "_" + id + "_end", null);
                }
            }
            for (int qi = 0; qi < queries.length; qi++) {
                final String q = queries[qi];
                add(null, new Step() {
                    public void run(Minecraft mc) {
                        ModsScreen.devShow(0);
                        ModsScreen s = new ModsScreen(null);
                        mc.displayGuiScreen(s);
                        s.devQuery(q);
                    }
                });
                add(TAG + "_" + langs[li] + "_search_" + q.replace(' ', '_'), null);
            }
        }
        add(null, new Step() {
            public void run(Minecraft mc) {
                Modules.langChoice.index = langBefore;
                ModsScreen.devNoTip = false;
            }
        });
    }

    private static void build() {
        if (NARROW_ONLY) {
            narrow();
            return;
        }
        if ("cleanup".equals(System.getProperty("fzclient.lookonly"))) {
            cleanup();
            return;
        }
        String[] langs = {"ja", "en"};
        for (int li = 0; li < langs.length; li++) {
            final int lang = li;
            add(null, new Step() { public void run(Minecraft mc) { Modules.langChoice.index = lang; } });
            for (String id : IDS) {
                Module m = find(id);
                if (m == null) continue;
                for (int p = 0; p < pages(m); p++) {
                    openPage(id, p, 0);
                    add(TAG + "_" + langs[li] + "_" + id + "_p" + p, null);
                }
            }
            // the bottom of the long pages
            if (find("chat") != null) {
                for (int p = 0; p < pages(find("chat")); p++) {
                    openPage("chat", p, 5000);
                    add(TAG + "_" + langs[li] + "_chat_p" + p + "_end", null);
                }
            }
            for (int p = 0; p < pages(find("playerstats")); p++) {
                openPage("playerstats", p, 5000);
                add(TAG + "_" + langs[li] + "_playerstats_p" + p + "_end", null);
            }
            // the module grid: all, Hypixel, the last category, searches
            final int cats = Module.Category.values().length;
            int[] showCats = {0, 5, cats};
            for (final int c : showCats) {
                add(null, new Step() {
                    public void run(Minecraft mc) {
                        ModsScreen.devShow(c);
                        mc.displayGuiScreen(new ModsScreen(null));
                    }
                });
                add(TAG + "_" + langs[li] + "_mods_cat" + c, null);
            }
            if (find("translate") != null) {
                // 設定 on a card found through a setting: the page with it, scrolled to it, lit up
                add(null, new Step() {
                    public void run(Minecraft mc) {
                        mc.displayGuiScreen(SettingsScreen.devOpen("chat", null).focus(Modules.cmdRows));
                    }
                });
                add(TAG + "_" + langs[li] + "_focus_cmdrows", null);
            }
            String[] queries = {"deepl", lang == 0 ? "翻訳" : "translat", lang == 0 ? "募集" : "recruit", "webhook"};
            for (int qi = 0; qi < queries.length; qi++) {
                final String q = queries[qi];
                add(null, new Step() {
                    public void run(Minecraft mc) {
                        ModsScreen.devShow(0);
                        ModsScreen s = new ModsScreen(null);
                        mc.displayGuiScreen(s);
                        s.devQuery(q);
                    }
                });
                add(TAG + "_" + langs[li] + "_mods_search" + qi, null);
            }
        }
        add(null, new Step() { public void run(Minecraft mc) { Modules.langChoice.index = 0; } });
        // other looks: classic, light, the menu at the top
        final int[][] looks = {{1, -1}, {2, -1}, {0, 1}};
        String[] lookNames = {"classic", "light", "otherside"};
        for (int i = 0; i < looks.length; i++) {
            final int[] l = looks[i];
            add(null, new Step() {
                public void run(Minecraft mc) {
                    Modules.uiStyle.index = l[0];
                    if (l[1] >= 0) Modules.uiSidebarSide.index = posBefore == 2 ? 0 : 2;   // the other layout than the usual one
                }
            });
            openPage(find("translate") != null ? "translate" : "chat", 0, 0);
            add(TAG + "_style_" + lookNames[i], null);
            add(null, new Step() {
                public void run(Minecraft mc) {
                    Modules.uiStyle.index = styleBefore;
                    Modules.uiSidebarSide.index = posBefore;
                }
            });
        }
        // the smallest menu (70 %), both languages: tabs go on a second line, long labels on two lines
        for (int li = 0; li < 2; li++) {
            final int lang = li;
            add(null, new Step() {
                public void run(Minecraft mc) {
                    Modules.langChoice.index = lang;
                    Modules.uiSize.set(70);
                }
            });
            String[] small = {"chat", "playerstats", "translate", "chatalerts", "recruit", "cheatdetect", "keystrokes"};
            for (String id : small) {
                if (find(id) == null) continue;
                openPage(id, 0, 0);
                add(TAG + "_small_" + (li == 0 ? "ja" : "en") + "_" + id, null);
            }
            add(null, new Step() {
                public void run(Minecraft mc) {
                    ModsScreen.devShow(0);
                    ModsScreen s = new ModsScreen(null);
                    mc.displayGuiScreen(s);
                    s.devQuery("deepl");
                }
            });
            add(TAG + "_small_" + (li == 0 ? "ja" : "en") + "_mods_deepl", null);
        }
        narrow();
    }

    /** -Dfzclient.lookonly=narrow: only the narrow window pictures. */
    private static final boolean NARROW_ONLY = "narrow".equals(System.getProperty("fzclient.lookonly"));

    /** A narrow window (as on a small screen): the page tabs must go on to a second line, long labels on two. */
    private static void narrow() {
        for (int li = 0; li < 4; li++) {
            final int lang = li % 2;
            final float maxW = li < 2 ? 430 : 300;
            final String wn = li < 2 ? "" : "300";
            add(null, new Step() {
                public void run(Minecraft mc) {
                    Modules.langChoice.index = lang;
                    Modules.uiSize.set(100);
                    SettingsScreen.devMaxW = maxW;
                }
            });
            String[] narrow = {"playerstats", "chat", "chatalerts", "translate", "cheatdetect", "keystrokes"};
            for (String id : narrow) {
                if (find(id) == null) continue;
                openPage(id, 1, 0);
                add(TAG + "_narrow" + wn + "_" + (lang == 0 ? "ja" : "en") + "_" + id, null);
            }
        }
        add(null, new Step() {
            public void run(Minecraft mc) {
                SettingsScreen.devMaxW = 0;
            }
        });
        add(null, new Step() {
            public void run(Minecraft mc) {
                Modules.uiSize.set(sizeBefore);
                Modules.langChoice.index = langBefore;
            }
        });
    }

    private static double sizeBefore;

    public static void tick(Minecraft mc, int w) {
        if (w == 30) {
            langBefore = Modules.langChoice.index;
            styleBefore = Modules.uiStyle.index;
            posBefore = Modules.uiSidebarSide.index;
            sizeBefore = Modules.uiSize.get();
            mc.ingameGUI.getChatGUI().clearChatMessages();
            build();
            LOG.info("settingslook steps " + steps.size());
        }
        if (w < 40) return;
        int i = (w - 40) / 8, k = (w - 40) % 8;
        if (i < steps.size()) {
            if (k != 0 && k != 6) return;
            String n = names.get(i);
            if (n == null) {
                if (k == 0) steps.get(i).run(mc);
            } else if (k == 6) {
                net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, n + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
                LOG.info("shot " + n);
            }
            return;
        }
        if (i == steps.size() && k == 0) {
            Modules.langChoice.index = langBefore;
            Modules.uiStyle.index = styleBefore;
            Modules.uiSidebarSide.index = posBefore;
            SettingsScreen.devMaxW = 0;
            Modules.uiSize.set(sizeBefore);
            mc.displayGuiScreen(null);
            LOG.info("settingslook done");
            mc.shutdown();
        }
    }
}
