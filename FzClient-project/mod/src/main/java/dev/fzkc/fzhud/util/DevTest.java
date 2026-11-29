package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Dev check (-Dfzclient.uitest=itempos, namehider or pv): joins the first saved world, switches the feature on with a
 * few settings and saves pictures (screenshots/ip_*.png, nh_*.png, pv_*.png). Not registered without the option.
 */
public class DevTest {
    public static final String MODE = System.getProperty("fzclient.uitest");
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private int ticks, worldAt;

    @SubscribeEvent
    public void onRender(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START && "chunks".equals(MODE)) ChunkBench.frame();
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        int t = ++ticks;
        if ("models".equals(MODE)) {
            if (t == 60) models(mc);
            return;
        }
        if ("launchenv".equals(MODE)) {
            // the launcher's values from the environment: only yes/no is logged, never a value
            if (t == 60) {
                String want = System.getProperty("fzclient.testtoken", "");
                LOG.info("launchenv token restored=" + (!want.isEmpty() && want.equals(mc.getSession().getToken()))
                        + " guard=" + dev.fzkc.fzhud.boot.LaunchGuard.ok()
                        + " link=" + !dev.fzkc.fzhud.boot.LaunchGuard.launchValue("link").isEmpty());
                mc.shutdown();
            }
            return;
        }
        if (t == 200 && mc.theWorld == null) {
            java.io.File[] dirs = new java.io.File(mc.mcDataDir, "saves").listFiles();
            if (dirs != null) {
                for (java.io.File d : dirs) {
                    if (!new java.io.File(d, "level.dat").isFile()) continue;
                    mc.launchIntegratedServer(d.getName(), d.getName(), null);
                    break;
                }
            }
        }
        if (mc.thePlayer == null || mc.theWorld == null) return;
        if (worldAt == 0) worldAt = t;
        int w = t - worldAt;
        if (mc.thePlayer.getHealth() <= 0f && w % 40 == 5) {
            mc.thePlayer.respawnPlayer();
            mc.displayGuiScreen(null);
        }
        if ("itempos".equals(MODE)) itemPos(mc, w);
        else if ("namehider".equals(MODE)) nameHider(mc, w);
        else if ("pv".equals(MODE)) pv(mc, w);
        else if ("denick".equals(MODE)) denick(w);
        else if ("denickshare".equals(MODE)) denickShare(w);
        else if ("settings".equals(MODE)) settings(mc, w);
        else if ("mods".equals(MODE)) mods(mc, w);
        else if ("f3".equals(MODE)) f3(mc, w);
        else if ("skin".equals(MODE)) skin(w);
        else if ("hitbox".equals(MODE)) hitbox(mc, w);
        else if ("keys".equals(MODE)) keys(mc, w);
        else if ("f3win".equals(MODE)) f3win(mc, w);
        else if ("xbutton".equals(MODE)) xbutton(mc, w);
        else if ("ime".equals(MODE)) ime(mc, w);
        else if ("chunks".equals(MODE)) ChunkBench.tick(mc, w);
        else if ("vc".equals(MODE)) vc(mc, w);
        else if ("badge".equals(MODE)) badge(mc, w);
        else if ("cmds".equals(MODE)) cmds(mc, w);
        else if ("hudedit".equals(MODE)) hudEdit(mc, w);
        else if ("sneak".equals(MODE)) sneak(mc, w);
        else if ("fzlink".equals(MODE)) {
            // /fzlink: a bad code shows the usage, a good one with an offline account says "Microsoft only"
            if (w == 40) net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fzlink 12");
            if (w == 60) net.minecraftforge.client.ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/fzlink 123456");
            if (w == 140) { LOG.info("fzlink done"); mc.shutdown(); }
        }
        else if ("winkey".equals(MODE)) { if (w == 40) Modules.winKey.enabled = true; if (w == 1400) { Modules.winKey.enabled = false; LOG.info("winkey done"); mc.shutdown(); } }
    }

    /** FastStart: everything loaded at the title screen, one line each (to compare a start with and without it). */
    private void models(Minecraft mc) {
        try (java.io.PrintWriter w = new java.io.PrintWriter(System.getProperty("fzclient.dump", "models.txt"), "UTF-8")) {
            net.minecraft.client.resources.model.ModelManager mm = mc.getRenderItem().getItemModelMesher().getModelManager();
            for (java.lang.reflect.Field f : mm.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                Object o = f.get(mm);
                if (!(o instanceof net.minecraft.util.RegistrySimple)) continue;
                for (Object k : ((net.minecraft.util.RegistrySimple<?, ?>) o).getKeys()) {
                    w.println("model " + k + " " + model(mm.getModel((net.minecraft.client.resources.model.ModelResourceLocation) k), mm));
                }
            }
            for (net.minecraft.block.Block b : net.minecraft.block.Block.blockRegistry) {
                for (net.minecraft.block.state.IBlockState s : b.getBlockState().getValidStates()) {
                    w.println("state " + s + " " + model(mm.getBlockModelShapes().getModelForState(s), mm));
                }
            }
            for (net.minecraft.item.Item i : net.minecraft.item.Item.itemRegistry) {
                for (int m = 0; m < 16; m++) {
                    w.println("item " + net.minecraft.item.Item.itemRegistry.getNameForObject(i) + " " + m + " "
                            + model(mc.getRenderItem().getItemModelMesher().getItemModel(new ItemStack(i, 1, m)), mm));
                }
            }
            for (java.lang.reflect.Field f : net.minecraft.client.renderer.texture.TextureMap.class.getDeclaredFields()) {
                f.setAccessible(true);
                Object o = java.lang.reflect.Modifier.isStatic(f.getModifiers()) ? null : f.get(mc.getTextureMapBlocks());
                if (o instanceof java.util.Map) {
                    for (Object e : ((java.util.Map<?, ?>) o).values()) if (e != null) w.println("sprite " + f.getName() + " " + e);
                }
                if (o instanceof java.util.List) w.println("list " + f.getName() + " " + ((java.util.List<?>) o).size());
            }
            for (java.lang.reflect.Field f : net.minecraft.client.audio.SoundHandler.class.getDeclaredFields()) {
                f.setAccessible(true);
                Object o = java.lang.reflect.Modifier.isStatic(f.getModifiers()) ? null : f.get(mc.getSoundHandler());
                if (!(o instanceof net.minecraft.client.audio.SoundRegistry)) continue;
                for (Object k : ((net.minecraft.client.audio.SoundRegistry) o).getKeys()) {
                    net.minecraft.client.audio.SoundEventAccessorComposite c = mc.getSoundHandler().getSound((net.minecraft.util.ResourceLocation) k);
                    w.println("sound " + k + " " + c.getWeight() + " " + c.getSoundCategory());
                }
            }
            LOG.info("models dumped");
        } catch (Throwable e) {
            LOG.error("models", e);
        }
        mc.shutdown();
    }

    private static String model(net.minecraft.client.resources.model.IBakedModel m, net.minecraft.client.resources.model.ModelManager mm) {
        if (m == null) return "null";
        int h = 1, n = 0;
        try {
            java.util.List<net.minecraft.client.renderer.block.model.BakedQuad> q = new java.util.ArrayList<>(m.getGeneralQuads());
            for (net.minecraft.util.EnumFacing f : net.minecraft.util.EnumFacing.values()) q.addAll(m.getFaceQuads(f));
            for (net.minecraft.client.renderer.block.model.BakedQuad b : q) {
                h = h * 31 + java.util.Arrays.hashCode(b.getVertexData());
                n++;
            }
        } catch (Throwable e) {
            return m.getClass().getName() + " " + e.getClass().getSimpleName();
        }
        return m.getClass().getSimpleName() + " " + n + " " + h + " " + (m == mm.getMissingModel()) + " "
                + (m.getParticleTexture() == null ? null : m.getParticleTexture().getIconName());
    }

    /** SkinCache: a real player's skin from Mojang (a public profile), logged when it came. */
    private void skin(int w) {
        java.util.UUID id = java.util.UUID.fromString("1bfa795e-1b25-4dd2-bba6-57a4c0d1a858");
        dev.fzkc.fzhud.cosmetic.SkinCache.Skin sk = dev.fzkc.fzhud.cosmetic.SkinCache.mojang(id, "Fzkc");
        if (w % 20 == 0) System.out.println("[FzClient] skintest w=" + w + " skin=" + sk.skin + " slim=" + sk.slim + " cape=" + sk.cape);
    }

    /** F3 Screen: the panels, the short version smaller, and vanilla F3 to compare. */
    private void f3(Minecraft mc, int w) {
        if (w == 60) {
            mc.gameSettings.showDebugInfo = true;
            Modules.debugScreen.enabled = true;
        }
        if (w == 100) shot(mc, "f3_panels");
        if (w == 110) {
            Modules.debugSimple.value = true;
            Modules.debugScale.set(80);
        }
        if (w == 140) shot(mc, "f3_simple");
        if (w == 150) Modules.debugScreen.enabled = false;
        if (w == 180) shot(mc, "f3_vanilla");
        if (w == 190) {
            Modules.debugSimple.value = false;
            Modules.debugScale.set(100);
            Modules.debugScreen.enabled = true;
            mc.gameSettings.showDebugInfo = false;
        }
    }

    private int modsStyle = -1;
    private float modsSize = 100;
    private int modsSide;

    /** The mods screen in each style (Hypixel category), then a few more views. */
    private void mods(Minecraft mc, int w) {
        if (w == 20) modsStyle = Modules.uiStyle.index;
        for (int s = 0; s < 5; s++) {
            int b = 20 + s * 30;
            if (w == b) {
                Modules.uiStyle.index = s;
                dev.fzkc.fzhud.gui.ModsScreen.devShow(5);
                mc.displayGuiScreen(new dev.fzkc.fzhud.gui.ModsScreen(null));
            }
            if (w == b + 20) shot(mc, "mods_" + s);
        }
        if (w == 170) {
            Modules.uiStyle.index = 2;   // the "mods_2_*" shots are in the light style
            dev.fzkc.fzhud.gui.ModsScreen.devShow(6);
            mc.displayGuiScreen(new dev.fzkc.fzhud.gui.ModsScreen(null));
        }
        if (w == 190) shot(mc, "mods_2_utility");
        // a smaller menu: the tab row has to shrink to stay clear of the buttons
        if (w == 200) {
            modsSize = Modules.uiSize.get();
            Modules.uiSize.set(85);
            dev.fzkc.fzhud.gui.ModsScreen.devShow(5);
            mc.displayGuiScreen(new dev.fzkc.fzhud.gui.ModsScreen(null));
        }
        if (w == 220) shot(mc, "mods_2_small");
        // the left sidebar in a short window: all 7 rows above the Presets button
        if (w == 230) {
            Modules.uiSize.set(modsSize);
            modsSide = Modules.uiSidebarSide.index;
            Modules.uiSidebarSide.index = 0;
            Modules.uiStyle.index = 1;
            mc.displayGuiScreen(new dev.fzkc.fzhud.gui.ModsScreen(null));
        }
        if (w == 250) shot(mc, "mods_1_sidebar");
        if (w == 260) {
            Modules.uiSidebarSide.index = modsSide;
            Modules.uiStyle.index = modsStyle;
            mc.displayGuiScreen(null);
        }
    }

    private dev.fzkc.fzhud.gui.SettingsScreen set;
    private int setTheme, setType;

    /** The settings windows: crosshair rows, the type tiles, the colour window, inline choices, in dark and white. */
    private void settings(Minecraft mc, int w) {
        int base = 40;
        for (int pass = 0; pass < 2; pass++, base += 120) {
            if (w == base) {
                if (pass == 0) setTheme = Modules.uiTheme.index;
                Modules.uiTheme.index = pass;
                dev.fzkc.fzhud.gui.Themes.apply(pass);
                set = dev.fzkc.fzhud.gui.SettingsScreen.devOpen("crosshair", null);
                mc.displayGuiScreen(set);
            }
            String p = pass == 0 ? "dark_" : "white_";
            if (w == base + 15) shot(mc, "set_" + p + "rows");
            if (w == base + 20) set.devPopup("type");
            if (w == base + 35) shot(mc, "set_" + p + "type");
            if (w == base + 40) set.devPopup("color");
            if (w == base + 55) shot(mc, "set_" + p + "color");
            if (w == base + 60) {
                set = dev.fzkc.fzhud.gui.SettingsScreen.devOpen("fullbright", null);
                mc.displayGuiScreen(set);
            }
            if (w == base + 75) shot(mc, "set_" + p + "inline");
        }
        if (w == 300) {
            Modules.uiTheme.index = setTheme;
            dev.fzkc.fzhud.gui.Themes.apply(setTheme);
            mc.displayGuiScreen(null);
        }
        // every crosshair type in the world, at its real size
        dev.fzkc.fzhud.config.ChoiceSetting type = null;
        for (dev.fzkc.fzhud.hud.HudElement e : dev.fzkc.fzhud.FzHud.elements) {
            if (e instanceof dev.fzkc.fzhud.hud.Crosshair) type = ((dev.fzkc.fzhud.hud.Crosshair) e).typeSetting();
        }
        if (type != null && w >= 310 && w < 310 + type.options.length * 6) {
            int i = (w - 310) / 6;
            if ((w - 310) % 6 == 0) {
                if (i == 0) setType = type.index;
                type.index = i;
            }
            if ((w - 310) % 6 == 4) shot(mc, "xh_" + i);
        }
        if (type != null && w == 310 + type.options.length * 6) type.index = setType;
        // the crosshair editor, then the see-through (inverted) look in the world
        int e0 = 310 + (type == null ? 0 : type.options.length * 6) + 10;
        dev.fzkc.fzhud.hud.Crosshair ch = null;
        for (dev.fzkc.fzhud.hud.HudElement e : dev.fzkc.fzhud.FzHud.elements) {
            if (e instanceof dev.fzkc.fzhud.hud.Crosshair) ch = (dev.fzkc.fzhud.hud.Crosshair) e;
        }
        if (ch == null || type == null) return;
        dev.fzkc.fzhud.config.BoolSetting inv = null;
        dev.fzkc.fzhud.config.SliderSetting op = null;
        for (dev.fzkc.fzhud.config.Setting s : ch.settings) {
            if (s.key.equals("invert")) inv = (dev.fzkc.fzhud.config.BoolSetting) s;
            if (s.key.equals("opacity")) op = (dev.fzkc.fzhud.config.SliderSetting) s;
        }
        if (w == e0) mc.displayGuiScreen(new dev.fzkc.fzhud.gui.CrosshairEditor(ch.customGrid(), ch, null));
        if (w == e0 + 15) shot(mc, "set_editor");
        if (w == e0 + 20) {
            mc.displayGuiScreen(null);
            setType = type.index;
            type.index = dev.fzkc.fzhud.hud.Crosshair.CUSTOM;
        }
        if (w == e0 + 26) shot(mc, "xh_custom");
        if (w == e0 + 30 && inv != null) inv.value = true;
        if (w == e0 + 36) shot(mc, "xh_inv_custom");
        if (w == e0 + 40) type.index = 1;
        if (w == e0 + 46) shot(mc, "xh_inv_cross");
        if (w == e0 + 50 && op != null) op.set(50);
        if (w == e0 + 56) shot(mc, "xh_inv_cross_50");
        if (w == e0 + 60 && inv != null) inv.value = false;
        if (w == e0 + 66) shot(mc, "xh_cross_50");
        if (w == e0 + 70) {
            if (op != null) op.set(100);
            type.index = setType;
        }
    }

    private dev.fzkc.fzhud.gui.StatsScreen pv;
    private int pvStyle, pvLang;
    private double pvSize;
    private static final String[] PV_STEPS = {"bw", "bw_solo", "duels", "duels_list", "duels_uhc", "tnttag",
            "bowspleef", "mm", "bw_daily", "classic", "flat", "terminal", "aurora", "size70", "size130", "jp"};
    /** Fzkc's real UUID (looked up at the start), so the made-up numbers come with the real skin. */
    private volatile java.util.UUID pvId;

    /**
     * The /pv window: loading, every game and mode with made-up numbers, the mode list, the three looks, the smallest
     * and biggest menu size, Japanese; then the real numbers (fetched while the made-up ones were shown) and a name
     * nobody has.
     */
    private void pv(Minecraft mc, int w) {
        if (w == 40) {
            pvStyle = Modules.uiStyle.index;
            pvSize = Modules.uiSize.value;
            pvLang = Modules.langChoice.index;
            new Thread(() -> pvId = dev.fzkc.fzhud.stats.StatsCommand.lookup("Fzkc"), "FzClient-DevTest-Lookup").start();
        }
        if (w == 60) {
            pv = new dev.fzkc.fzhud.gui.StatsScreen("Fzkc", dev.fzkc.fzhud.stats.Game.BEDWARS, null, dev.fzkc.fzhud.stats.History.Period.TOTAL);
            mc.displayGuiScreen(pv);
        }
        if (w == 64) shot(mc, "pv_loading");
        int start = 100, every = 25;
        if (w >= start && w < start + PV_STEPS.length * every && pv != null) {
            String step = PV_STEPS[(w - start) / every];
            int d = (w - start) % every;
            if (d == 0) pvStep(step);
            if (d == 20) shot(mc, "pv_" + step);
        }
        int end = start + PV_STEPS.length * every;
        if (w == end) {
            // the first window left its answer out for the made-up numbers; the stats cache still has it
            pvLook(pvStyle, pvSize, 1);
            pv = new dev.fzkc.fzhud.gui.StatsScreen("Fzkc", dev.fzkc.fzhud.stats.Game.BEDWARS, null, dev.fzkc.fzhud.stats.History.Period.TOTAL);
            mc.displayGuiScreen(pv);
        }
        if (w == end + 100) shot(mc, "pv_real");
        if (w == end + 101) pv.devShow(null, dev.fzkc.fzhud.stats.Game.DUELS, null, dev.fzkc.fzhud.stats.History.Period.TOTAL, false);
        if (w == end + 121) shot(mc, "pv_real_duels");
        if (w == end + 125) {
            pv = new dev.fzkc.fzhud.gui.StatsScreen("qzxvnobody9921", dev.fzkc.fzhud.stats.Game.BEDWARS, null, dev.fzkc.fzhud.stats.History.Period.TOTAL);
            mc.displayGuiScreen(pv);
        }
        if (w == end + 205) shot(mc, "pv_error");
        if (w == end + 210) {
            mc.displayGuiScreen(null);
            pvLook(pvStyle, pvSize, pvLang);
            dev.fzkc.fzhud.Config.save();
            LOG.info("pv done");
        }
    }

    /** Denick: one name per nick and one nick per name, the newest answer winning (see Denick.resolve). */
    private void denick(int w) {
        if (w == 40) dev.fzkc.fzhud.stats.Denick.devResolve("NickA", "Steve", "test");
        if (w == 42) dev.fzkc.fzhud.stats.Denick.devResolve("NickB", "Steve", "test");   // NickA loses Steve
        if (w == 44) dev.fzkc.fzhud.stats.Denick.devResolve("NickB", "Alex", "test");    // NickB: Steve -> Alex
        if (w == 46) dev.fzkc.fzhud.stats.Denick.devResolve("nickc", "alex", "test");    // NickB loses Alex (any case)
        if (w == 48) dev.fzkc.fzhud.stats.Denick.devResolve("NickC", "Alex", "test");    // nothing new
        if (w == 50) {
            String r = "A=" + dn("NickA") + " B=" + dn("NickB") + " C=" + dn("NickC");
            LOG.info("denick " + r + ("A=null B=null C=alex".equals(r) ? " OK" : " WRONG"));
        }
        // shared answers count by when they were found
        if (w == 60) dev.fzkc.fzhud.stats.Denick.devResolve("NickD", "Dan", "test");
        if (w == 62) dev.fzkc.fzhud.stats.Denick.devShared("NickD", "Bob", null, "skin", 60_000);    // older: no
        if (w == 64) dev.fzkc.fzhud.stats.Denick.devShared("NickE", "Dan", null, "skin", 60_000);    // Dan known later at D: no
        if (w == 66) dev.fzkc.fzhud.stats.Denick.devShared("NickE", "Dan", null, "numbers", 0);      // newer: D loses Dan
        if (w == 68) dev.fzkc.fzhud.stats.Denick.devShared("NickE", null, "alex", "moved", 0);      // another name left: no
        if (w == 70) dev.fzkc.fzhud.stats.Denick.devShared("NickE", null, "dan", "moved", 0);       // Dan left E
        if (w == 72) dev.fzkc.fzhud.stats.Denick.devResolve("NickF", "Fred", "test");
        if (w == 74) dev.fzkc.fzhud.stats.Denick.devForget("NickF");
        if (w == 76) dev.fzkc.fzhud.stats.Denick.devShared("NickF", "Fred", null, "skin", 30_000);   // before the reset: no
        if (w == 78) dev.fzkc.fzhud.stats.Denick.devShared("NickG", "Gus", null, "skin", 0);
        if (w == 80) dev.fzkc.fzhud.stats.Denick.devResolve("NickG", "Gus", "test");                 // own check agrees
        if (w == 82) dev.fzkc.fzhud.stats.Denick.devShared("NickH", "Hal", null, "skin", 0);
        if (w == 84) dev.fzkc.fzhud.stats.Denick.devShared("NickH", "Ian", null, "skin", 0);         // newer shared replaces
        if (w == 90) {
            String r = "D=" + dn("NickD") + " E=" + dn("NickE") + " F=" + dn("NickF") + " G=" + dn("NickG") + sh("NickG")
                    + " H=" + dn("NickH") + sh("NickH");
            LOG.info("denick shared " + r + ("D=null E=null F=null G=Gus(own) H=Ian(shared)".equals(r) ? " OK" : " WRONG"));
        }
    }

    private static String sh(String nick) {
        dev.fzkc.fzhud.stats.Denick.Real r = dev.fzkc.fzhud.stats.Denick.real(nick);
        return r == null ? "" : r.shared ? "(shared)" : "(own)";
    }

    /** Sharing against a local test server (-Dfzclient.endpoint): sends a find, then asks about it. */
    private void denickShare(int w) {
        if (w == 40) {
            dev.fzkc.fzhud.stats.Denick.devShare();
            dev.fzkc.fzhud.stats.Denick.devResolve("NickT", "Steve", "skin");
            dev.fzkc.fzhud.stats.Denick.devResolve("NickU", "Alex", "party");   // never sent
        }
        if (w == 300) dev.fzkc.fzhud.stats.Denick.devShare("NickT", "NickU", "NickV");
    }

    private static String dn(String nick) {
        dev.fzkc.fzhud.stats.Denick.Real r = dev.fzkc.fzhud.stats.Denick.real(nick);
        return r == null ? "null" : r.name;
    }

    private static void pvLook(int style, double size, int lang) {
        Modules.uiStyle.index = style;
        Modules.uiSize.set(size);
        Modules.langChoice.index = lang;
    }

    private void pvStep(String step) {
        dev.fzkc.fzhud.stats.Game g = dev.fzkc.fzhud.stats.Game.BEDWARS;
        dev.fzkc.fzhud.stats.Game.Mode m = null;
        dev.fzkc.fzhud.stats.History.Period p = dev.fzkc.fzhud.stats.History.Period.TOTAL;
        boolean list = false;
        java.util.UUID id = pvId != null ? pvId : new java.util.UUID(1L, 1L);
        dev.fzkc.fzhud.stats.PlayerData d = dev.fzkc.fzhud.stats.PlayerData.sample(id, "Fzkc");
        pvLook(pvStyle, pvSize, 1);
        switch (step) {
            case "bw_solo": m = g.mode("solo"); break;
            case "duels": g = dev.fzkc.fzhud.stats.Game.DUELS; break;
            case "duels_list": g = dev.fzkc.fzhud.stats.Game.DUELS; list = true; break;
            case "duels_uhc": g = dev.fzkc.fzhud.stats.Game.DUELS; m = g.mode("uhc"); break;
            case "tnttag": g = dev.fzkc.fzhud.stats.Game.TNT_TAG; break;
            case "bowspleef": g = dev.fzkc.fzhud.stats.Game.BOW_SPLEEF; break;
            case "mm": g = dev.fzkc.fzhud.stats.Game.MURDER; break;
            case "bw_daily": p = dev.fzkc.fzhud.stats.History.Period.DAILY; break;
            case "classic": Modules.uiStyle.index = 1; break;
            case "flat": Modules.uiStyle.index = 2; break;
            case "terminal": Modules.uiStyle.index = 3; break;
            case "aurora": Modules.uiStyle.index = 4; break;
            case "size70": Modules.uiSize.set(70); break;
            case "size130": Modules.uiSize.set(130); break;
            case "jp": Modules.langChoice.index = 0; break;
            default: break;
        }
        pv.devShow(d, g, m, p, list);
    }

    /** The FzClient badge on your own nametag (F5 from the front) and in the tab list at GUI scales 2, 3 and 4, then the menu corner logo. */
    private void badge(Minecraft mc, int w) {
        if (w == 40) {
            Modules.nametags.enabled = true;
            Modules.tagSelf.value = true;
            Modules.tagFzIcon.value = true;
            mc.gameSettings.thirdPersonView = 2;
            mc.thePlayer.rotationPitch = 0f;
            try {
                java.lang.reflect.Field f = dev.fzkc.fzhud.FzHud.class.getDeclaredField("tab");
                f.setAccessible(true);
                dev.fzkc.fzhud.hud.TabList tab = (dev.fzkc.fzhud.hud.TabList) f.get(null);
                tab.enabled = true;
                tab.toggleMode.value = true;
                dev.fzkc.fzhud.FzHud.tabToggled = true;
            } catch (Exception e) {
                LOG.info("badge: no tab " + e);
            }
        }
        for (int g = 2; g <= 4; g++) {
            int b = 40 + (g - 1) * 40;
            if (w == b) mc.gameSettings.guiScale = g;
            if (w == b + 30) shot(mc, "badge_gs" + g);
        }
        // the corner logo on the pause menu: white text, then coloured text (GUI scale 2)
        if (w == 200) {
            mc.gameSettings.guiScale = 2;
            Modules.uiLogoPlace.index = 0;
            Modules.uiLogoColor.rgb = 0xFFFFFF;
            Modules.uiLogoColor.chroma = false;
            mc.displayGuiScreen(new net.minecraft.client.gui.GuiIngameMenu());
        }
        if (w == 230) shot(mc, "badge_logo_white");
        if (w == 235) Modules.uiLogoColor.rgb = 0x5CE1E6;
        if (w == 260) shot(mc, "badge_logo_color");
        if (w == 270) { LOG.info("badge done"); mc.shutdown(); }
    }

    interface Imm32 extends com.sun.jna.win32.StdCallLibrary {
        com.sun.jna.Pointer ImmGetContext(com.sun.jna.Pointer hwnd);
        boolean ImmReleaseContext(com.sun.jna.Pointer hwnd, com.sun.jna.Pointer himc);
    }

    /** Whether the game window has an IME right now (it should only while a text screen is open). */
    private static String imeState() {
        try {
            java.lang.reflect.Field f = org.lwjgl.opengl.Display.class.getDeclaredField("display_impl");
            f.setAccessible(true);
            Object impl = f.get(null);
            java.lang.reflect.Field h = impl.getClass().getDeclaredField("hwnd");
            h.setAccessible(true);
            com.sun.jna.Pointer hwnd = new com.sun.jna.Pointer(h.getLong(impl));
            Imm32 imm = (Imm32) com.sun.jna.Native.loadLibrary("imm32", Imm32.class);
            com.sun.jna.Pointer c = imm.ImmGetContext(hwnd);
            if (c == null) return "none";
            imm.ImmReleaseContext(hwnd, c);
            return "yes";
        } catch (Throwable t) {
            return "error " + t;
        }
    }

    /** The in-chat IME: none in-game before the first chat, yes in the chat, none after it, yes everywhere when switched off. */
    private void ime(Minecraft mc, int w) {
        if (w == 40) LOG.info("ime before chat: " + imeState());
        if (w == 50) mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat());
        if (w == 70) LOG.info("ime in chat: " + imeState());
        if (w == 80) mc.displayGuiScreen(null);
        if (w == 100) LOG.info("ime after chat: " + imeState());
        if (w == 110) Modules.imeOn.value = false;
        if (w == 130) LOG.info("ime setting off: " + imeState());
        if (w == 140) Modules.imeOn.value = true;
        if (w == 160) LOG.info("ime setting on again: " + imeState());
        if (w == 170) mc.displayGuiScreen(new net.minecraft.client.gui.GuiScreenAddServer(null, new net.minecraft.client.multiplayer.ServerData("a", "b", false)));
        if (w == 190) LOG.info("ime add server (text box): " + imeState());
        if (w == 200) mc.displayGuiScreen(new net.minecraft.client.gui.inventory.GuiInventory(mc.thePlayer));
        if (w == 220) { LOG.info("ime inventory: " + imeState()); mc.displayGuiScreen(null); mc.shutdown(); }
    }

    /** Right Shift screen: the HUD editor with MODS in the middle, a switched off element invisible; then MODS. */
    private static net.minecraft.client.gui.GuiScreen editor;
    private void hudEdit(Minecraft mc, int w) {
        if (w == 40) {
            for (dev.fzkc.fzhud.hud.HudElement e : dev.fzkc.fzhud.FzHud.elements) LOG.info("hudedit element " + e.name + " on=" + e.enabled);
            dev.fzkc.fzhud.hud.HudElement off = null;
            for (dev.fzkc.fzhud.hud.HudElement e : dev.fzkc.fzhud.FzHud.elements) if (e.enabled && e.movable()) { off = e; break; }
            if (off != null) { off.enabled = false; LOG.info("hudedit switched off " + off.name); }
            mc.displayGuiScreen(editor = new dev.fzkc.fzhud.gui.EditScreen(null));
        }
        if (w == 70) shot(mc, "hudedit_editor");
        if (w == 75) mc.displayGuiScreen(new dev.fzkc.fzhud.gui.ModsScreen(editor));
        if (w == 100) shot(mc, "hudedit_mods");
        if (w == 110) { mc.displayGuiScreen(null); LOG.info("hudedit done"); mc.shutdown(); }
    }

    /** Command suggestions: logs the rows for a few texts (an old sent command must not show), and one screenshot. */
    private void cmds(Minecraft mc, int w) {
        if (w == 30 && System.getProperty("fzclient.cheats") != null) net.minecraft.server.MinecraftServer.getServer().getConfigurationManager().setCommandsAllowedForAll(true);
        if (w == 40) {
            mc.ingameGUI.getChatGUI().addToSentMessages("/oldgonecmd hello");
            mc.ingameGUI.getChatGUI().addToSentMessages("/zzhistory test");
        }
        // one text every 4 ticks: asked, then logged 3 ticks later (single player answers come from the server thread)
        String[] texts = {"/", "/o", "/zz", "/g", "/ga", "/gamemode ", "/gamemode c", "/tp ", "/give " + mc.thePlayer.getName() + " diamond_s", "/setblock ", "/fz", "/pv ", "/fzs"};
        int i = (w - 60) / 4, k = (w - 60) % 4;
        if (w >= 60 && i < texts.length) {
            dev.fzkc.fzhud.chat.CommandSuggest cs = dev.fzkc.fzhud.chat.CommandSuggest.instance;
            if (k == 0) cs.testRows(texts[i]);
            if (k == 3) LOG.info("cmds '" + texts[i] + "' -> " + cs.testRows(texts[i]));
        }
        int end = 60 + 4 * texts.length;
        if (w == end) mc.displayGuiScreen(new net.minecraft.client.gui.GuiChat("/g"));
        if (w == end + 20) shot(mc, "cmds_g");
        if (w == end + 30) { mc.displayGuiScreen(null); LOG.info("cmds done"); mc.shutdown(); }
    }

    /** Closing the inventory with the sneak key "held" (-Dfzclient.testsneakheld): the player should keep sneaking. */
    private void sneak(Minecraft mc, int w) {
        if (w == 40) Modules.sprint.enabled = false;   // like the user who found it: Toggle Sprint switched off
        if (w == 60) mc.displayGuiScreen(new net.minecraft.client.gui.inventory.GuiInventory(mc.thePlayer));
        if (w == 80) mc.thePlayer.closeScreen();
        if (w >= 70 && w <= 110 && w % 5 == 0) LOG.info("sneak w=" + w + " screen=" + (mc.currentScreen != null) + " key=" + mc.gameSettings.keyBindSneak.isKeyDown() + " sneaking=" + mc.thePlayer.isSneaking());
        if (w == 130) mc.shutdown();
    }

    /** Discord VC against the fake Discord (-Dfzclient.vctest): logs the channel and the people every 2 seconds. */
    private void vc(Minecraft mc, int w) {
        if (w == 20) dev.fzkc.fzhud.hud.DiscordVcHud.instance.enabled = true;
        // the mute key twice (on, then off) and the deafen key once: the fake Discord logs what it was asked to set
        if (w == 200 || w == 260) dev.fzkc.fzhud.integration.DiscordVoice.toggle("mute");
        if (w == 320) dev.fzkc.fzhud.integration.DiscordVoice.toggle("deaf");
        if (w == 100) shot(mc, "vc_hud");   // with -Dfzclient.dvctest: the sample list (camera icon, LIVE)
        if (w % 40 == 0) {
            StringBuilder sb = new StringBuilder();
            for (dev.fzkc.fzhud.integration.DiscordVoice.Member m : dev.fzkc.fzhud.integration.DiscordVoice.snapshot()) sb.append(m.name).append(' ');
            LOG.info("vc channel=" + dev.fzkc.fzhud.integration.DiscordVoice.channel() + " members=[" + sb.toString().trim() + "]");
        }
        if (w == 1000) mc.shutdown();
    }

    private static void shot(Minecraft mc, String name) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("shot " + name);
    }

    /** Puts an item into the hotbar on the server's side (single player), so using it works like the real thing. */
    private static void give(final Minecraft mc, final int slot, final ItemStack stack) {
        final MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return;
        final String name = mc.thePlayer.getName();
        server.addScheduledTask(new Runnable() {
            @Override
            public void run() {
                EntityPlayerMP p = server.getConfigurationManager().getPlayerByUsername(name);
                if (p == null) return;
                p.inventory.setInventorySlotContents(slot, stack);
                p.inventoryContainer.detectAndSendChanges();
            }
        });
    }

    private static void use(Minecraft mc, boolean down) {
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), down);
    }

    private static void set(boolean on, double x, double y, double z, double scale) {
        Modules.itemPos.enabled = on;
        Modules.itemPosX.set(x);
        Modules.itemPosY.set(y);
        Modules.itemPosZ.set(z);
        Modules.itemPosScale.set(scale);
    }

    /** off, then three settings: the sword, the sword while blocking, a block, an apple while eating. */
    private void itemPos(Minecraft mc, int w) {
        if (w == 60) {
            give(mc, 0, new ItemStack(Items.diamond_sword));
            give(mc, 1, new ItemStack(Blocks.wool, 64, 14));
            give(mc, 2, new ItemStack(Items.golden_apple, 8));
            mc.gameSettings.thirdPersonView = 0;
            mc.gameSettings.hideGUI = false;
            mc.thePlayer.rotationPitch = 0f;
        }
        String[] names = {"off", "a", "b", "c"};
        double[][] sets = {{0, 0, 0, 100}, {-0.2, -0.1, 0.3, 60}, {0.3, 0.2, -0.2, 140}, {0, -0.16, 0, 40}};
        for (int i = 0; i < names.length; i++) {
            int s = 100 + i * 130, d = w - s;
            if (d == 0) {
                set(i > 0, sets[i][0], sets[i][1], sets[i][2], sets[i][3]);
                use(mc, false);
                mc.thePlayer.inventory.currentItem = 0;
            }
            if (d == 30) shot(mc, "ip_" + names[i] + "_sword");
            if (d == 35) use(mc, true);
            if (d == 55) shot(mc, "ip_" + names[i] + "_block");
            if (d == 58) use(mc, false);
            if (d == 60) mc.thePlayer.inventory.currentItem = 1;
            if (d == 85) shot(mc, "ip_" + names[i] + "_wool");
            if (d == 88) mc.thePlayer.inventory.currentItem = 2;
            if (d == 100) use(mc, true);
            if (d == 116) shot(mc, "ip_" + names[i] + "_eat");
            if (d == 120) use(mc, false);
        }
        int end = 100 + names.length * 130;
        if (w == end) {
            set(true, -0.2, -0.1, 0.3, 60);
            mc.thePlayer.inventory.currentItem = 0;
            mc.displayGuiScreen(new dev.fzkc.fzhud.gui.SettingsScreen(Modules.itemPos, null));
        }
        if (w == end + 40) shot(mc, "ip_settings");
        if (w == end + 45) {
            mc.displayGuiScreen(null);
            set(false, 0, 0, 0, 100);
            dev.fzkc.fzhud.Config.save();
            LOG.info("itempos done");
        }
    }

    /** The chat without and with the hider, your own name tag in third person, the settings page, the skin. */
    private void nameHider(Minecraft mc, int w) {
        net.minecraft.client.gui.FontRenderer fr = mc.fontRendererObj;
        String me = mc.thePlayer.getName();
        if (w == 60) {
            Modules.nameHider.enabled = false;
            mc.gameSettings.thirdPersonView = 0;
            mc.thePlayer.sendChatMessage("hi " + me + ", " + me.toLowerCase() + " and " + me + "123 x" + me + " " + me + "!");
            LOG.info("off: width(" + me + ") = " + fr.getStringWidth(me) + ", width(You) = " + fr.getStringWidth("You"));
        }
        if (w == 90) shot(mc, "nh_off");
        if (w == 100) {
            Modules.nameHider.enabled = true;
            Modules.nameHiderName.value = "You";
            Modules.nameHiderExtra.value = "Notch, jeb_";
            mc.thePlayer.sendChatMessage("extra: Notch jeb_ jeb_x NOTCH");
        }
        if (w == 130) {
            shot(mc, "nh_on");
            LOG.info("on: width(" + me + ") = " + fr.getStringWidth(me) + ", width(You) = " + fr.getStringWidth("You")
                    + ", width(x" + me + ") = " + fr.getStringWidth("x" + me) + ", R.measure(" + me + ") = " + dev.fzkc.fzhud.render.R.measure(me));
            LOG.info("skin before: " + mc.thePlayer.getLocationSkin() + " " + mc.thePlayer.getSkinType());
            Modules.nameHiderSkin.value = true;
        }
        if (w == 135) {
            LOG.info("skin hidden: " + mc.thePlayer.getLocationSkin() + " " + mc.thePlayer.getSkinType());
            Modules.nametags.enabled = true;
            Modules.tagSelf.value = true;
            mc.gameSettings.thirdPersonView = 2;
            mc.thePlayer.rotationPitch = -35f;   // the camera goes up, over the grass
        }
        if (w == 170) shot(mc, "nh_f5");
        if (w == 175) {
            mc.gameSettings.thirdPersonView = 0;
            mc.thePlayer.rotationPitch = 0f;
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), true);
        }
        if (w == 195) {
            shot(mc, "nh_tab");
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), false);
        }
        if (w == 200) mc.displayGuiScreen(new dev.fzkc.fzhud.gui.SettingsScreen(Modules.nameHider, null));
        if (w == 240) shot(mc, "nh_settings");
        if (w == 245) {
            mc.displayGuiScreen(null);
            Modules.nameHider.enabled = false;
            Modules.nameHiderName.value = "You";
            Modules.nameHiderExtra.value = "";
            Modules.nameHiderSkin.value = false;
            Modules.nametags.enabled = false;
            Modules.tagSelf.value = false;
            dev.fzkc.fzhud.Config.save();
            LOG.info("namehider done");
        }
    }

    /** Hitboxes around a pig in front and around the player (F5): hitbox_1st.png, hitbox_f5.png; then quits. */
    private void hitbox(Minecraft mc, int w) {
        if (w == 40) {
            Modules.hitbox.enabled = true;
            Modules.hitboxPlayersOnly.value = false;
            Modules.hitboxSelf.value = true;
            Modules.tnt.enabled = true;
            Modules.cosHalo.index = 1;
            Modules.cosmetics.enabled = true;
            mc.thePlayer.rotationPitch = 10f;
            final MinecraftServer server = MinecraftServer.getServer();
            final float yaw = mc.thePlayer.rotationYaw;
            server.addScheduledTask(() -> {
                net.minecraft.world.WorldServer ws = server.worldServers[0];
                EntityPlayerMP p = server.getConfigurationManager().playerEntityList.get(0);
                double rad = Math.toRadians(yaw);
                net.minecraft.entity.passive.EntityPig pig = new net.minecraft.entity.passive.EntityPig(ws);
                pig.setLocationAndAngles(p.posX - Math.sin(rad) * 3, p.posY, p.posZ + Math.cos(rad) * 3, 0f, 0f);
                pig.setNoAI(true);
                ws.spawnEntityInWorld(pig);
                net.minecraft.entity.item.EntityTNTPrimed tnt = new net.minecraft.entity.item.EntityTNTPrimed(ws, p.posX - Math.sin(rad + 0.5) * 4, p.posY + 1, p.posZ + Math.cos(rad + 0.5) * 4, null);
                tnt.fuse = 2000;
                tnt.motionX = tnt.motionY = tnt.motionZ = 0;
                ws.spawnEntityInWorld(tnt);
            });
        }
        if (w == 90) shot(mc, "hitbox_1st");
        if (w == 95) mc.gameSettings.thirdPersonView = 2;
        if (w == 130) shot(mc, "hitbox_f5");
        if (w == 135) {
            mc.gameSettings.thirdPersonView = 0;
            LOG.info("hitbox done");
            mc.shutdown();
        }
    }

    /** Controls screen (two keys, combinations), key presses through KeyCombos, F3 lines; logs PASS / FAIL. */
    private void keys(Minecraft mc, int w) {
        net.minecraft.client.settings.GameSettings gs = mc.gameSettings;
        if (w == 40) {
            mc.displayGuiScreen(new net.minecraft.client.gui.GuiControls(null, gs));
            check("controls screen replaced", mc.currentScreen instanceof dev.fzkc.fzhud.gui.KeyBindScreen);
            dev.fzkc.fzhud.feature.KeyCombos.set(gs.keyBindJump, 1, org.lwjgl.input.Keyboard.KEY_J, 0);
            dev.fzkc.fzhud.feature.KeyCombos.set(gs.keyBindDrop, 0, org.lwjgl.input.Keyboard.KEY_Q, dev.fzkc.fzhud.feature.KeyCombos.ALT);
            dev.fzkc.fzhud.feature.KeyCombos.set(gs.keyBindInventory, 1, org.lwjgl.input.Keyboard.KEY_Q, 0);
        }
        if (w == 70) shot(mc, "keys_screen");
        if (w == 75) {
            mc.displayGuiScreen(null);
            int J = org.lwjgl.input.Keyboard.KEY_J, Q = org.lwjgl.input.Keyboard.KEY_Q;
            KeyBinding.setKeyBindState(J, true);
            KeyBinding.onTick(J);
            check("second key holds jump", gs.keyBindJump.isKeyDown());
            check("second key presses jump", gs.keyBindJump.isPressed());
            KeyBinding.setKeyBindState(J, false);
            check("second key lets go of jump", !gs.keyBindJump.isKeyDown());
            KeyBinding.setKeyBindState(Q, true);
            KeyBinding.onTick(Q);
            check("Q without Alt does not drop", !gs.keyBindDrop.isKeyDown() && !gs.keyBindDrop.isPressed());
            check("Q without Alt opens the inventory key", gs.keyBindInventory.isKeyDown());
            KeyBinding.setKeyBindState(Q, false);
            while (gs.keyBindInventory.isPressed()) { }
            check("names", "Alt + Q".equals(dev.fzkc.fzhud.feature.KeyCombos.name(Q, dev.fzkc.fzhud.feature.KeyCombos.ALT)));
            int W = gs.keyBindForward.getKeyCode();
            KeyBinding.setKeyBindState(W, true);
            check("plain keys still work", gs.keyBindForward.isKeyDown());
            KeyBinding.setKeyBindState(W, false);
            // inventory: Hotbar 1 = Alt + E next to Inventory = E; Hotbar 2 has K as its second key
            int E = gs.keyBindInventory.getKeyCode(), K = org.lwjgl.input.Keyboard.KEY_K;
            dev.fzkc.fzhud.feature.KeyCombos.set(gs.keyBindsHotbar[0], 0, E, dev.fzkc.fzhud.feature.KeyCombos.ALT);
            dev.fzkc.fzhud.feature.KeyCombos.set(gs.keyBindsHotbar[1], 1, K, 0);
            mc.displayGuiScreen(new net.minecraft.client.gui.inventory.GuiInventory(mc.thePlayer));
            check("inventory: second key is a hotbar key", dev.fzkc.fzhud.feature.InventoryKeys.handle(mc.currentScreen, K));
            check("inventory: E without Alt is handled", dev.fzkc.fzhud.feature.InventoryKeys.handle(mc.currentScreen, E));
            check("inventory: E without Alt closes the inventory", mc.currentScreen == null);
            mc.displayGuiScreen(new net.minecraft.client.gui.inventory.GuiInventory(mc.thePlayer));
            check("inventory: other keys left to the game", !dev.fzkc.fzhud.feature.InventoryKeys.handle(mc.currentScreen, org.lwjgl.input.Keyboard.KEY_Z));
            mc.displayGuiScreen(null);
            for (KeyBinding kb : gs.keyBindings) dev.fzkc.fzhud.feature.KeyCombos.reset(kb);
            check("reset", dev.fzkc.fzhud.feature.KeyCombos.isDefault(gs.keyBindDrop) && dev.fzkc.fzhud.feature.KeyCombos.key(gs.keyBindJump, 1) == 0);
            gs.showDebugInfo = true;
            Modules.debugScreen.enabled = true;
            Modules.debugLRender.value = false;
            Modules.debugRMods.value = false;
        }
        if (w == 110) shot(mc, "keys_f3");
        if (w == 115) {
            Modules.debugLRender.value = true;
            Modules.debugRMods.value = true;
            gs.showDebugInfo = false;
            LOG.info("keys done");
            mc.shutdown();
        }
    }

    /** Chinese detection for the translator, F3 styles and colours, the Windows key hook starting; PASS / FAIL. */
    private void f3win(Minecraft mc, int w) {
        if (w == 40) {
            check("chinese: 这谁在吵架", dev.fzkc.fzhud.chat.Translator.chinese("这谁在吵架"));
            check("chinese: 你好", dev.fzkc.fzhud.chat.Translator.chinese("你好"));
            check("japanese: 了解", !dev.fzkc.fzhud.chat.Translator.chinese("了解"));
            check("japanese: 会議終了", !dev.fzkc.fzhud.chat.Translator.chinese("会議終了"));
            check("japanese: 草", !dev.fzkc.fzhud.chat.Translator.chinese("草"));
            Modules.winKey.enabled = true;
            mc.gameSettings.showDebugInfo = true;
            Modules.debugScreen.enabled = true;
            Modules.debugStyle.index = 1;
        }
        if (w == 70) shot(mc, "f3_lines");
        if (w == 75) {
            check("windows key hook running", dev.fzkc.fzhud.feature.WinKeyLock.active());
            Modules.debugStyle.index = 2;
            Modules.debugNameAccent.value = false;
            Modules.debugNameColor.setHex("#FF9900");
            Modules.debugTextColor.setHex("#AAFFAA");
        }
        if (w == 100) shot(mc, "f3_nobg");
        if (w == 105) {
            Modules.debugStyle.index = 0;
            Modules.debugRadius.value = 0;
            Modules.debugBgColor.setHex("#3050A0");
        }
        if (w == 130) shot(mc, "f3_panel");
        if (w == 135) {
            Modules.winKey.enabled = false;
            mc.gameSettings.showDebugInfo = false;
            LOG.info("f3win done");
            mc.shutdown();
        }
    }

    /** The LWJGL side-button events seen (button, down), recorded and eaten in xbutton mode. */
    private final java.util.List<int[]> seen = new java.util.ArrayList<int[]>();

    public class XListener {
        @SubscribeEvent
        public void onMouse(net.minecraftforge.client.event.MouseEvent e) {
            if (e.button < 0) return;
            seen.add(new int[] {e.button, e.buttonstate ? 1 : 0});
            LOG.info("mouse event: button " + e.button + (e.buttonstate ? " down" : " up"));
            e.setCanceled(true);   // the game never acts on these (no focus grab on the test window)
        }
    }

    interface PostUser32 extends com.sun.jna.win32.StdCallLibrary {
        boolean PostMessageW(com.sun.jna.Pointer hwnd, int msg, WinLong w, WinLong l);
    }

    public static class WinLong extends com.sun.jna.IntegerType {
        public WinLong() { this(0); }
        public WinLong(long v) { super(com.sun.jna.Pointer.SIZE, v); }
    }

    private static void post(int msg, long wParam) {
        try {
            java.lang.reflect.Field f = org.lwjgl.opengl.Display.class.getDeclaredField("display_impl");
            f.setAccessible(true);
            Object impl = f.get(null);
            java.lang.reflect.Field h = impl.getClass().getDeclaredField("hwnd");
            h.setAccessible(true);
            long hwnd = h.getLong(impl);
            PostUser32 u = (PostUser32) com.sun.jna.Native.loadLibrary("user32", PostUser32.class);
            boolean ok = u.PostMessageW(new com.sun.jna.Pointer(hwnd), msg, new WinLong(wParam), new WinLong(0));
            LOG.info("posted 0x" + Integer.toHexString(msg) + " wParam 0x" + Long.toHexString(wParam) + " ok=" + ok);
        } catch (Throwable t) {
            LOG.info("FAIL post: " + t);
        }
    }

    private int[] last() {
        return seen.isEmpty() ? new int[] {-1, -1} : seen.get(seen.size() - 1);
    }

    /** Side buttons: LWJGL's own mistake without the fix, the right button with it (messages to this window only). */
    private void xbutton(Minecraft mc, int w) {
        final int DOWN = 0x20B, UP = 0x20C;
        if (w == 40) {
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(new XListener());
            Modules.fixSideButtons.value = false;
        }
        if (w == 45) post(DOWN, (1L << 16) | 0x21);   // side button 1 while the left button is held
        if (w == 48) check("without the fix LWJGL reports Button 5 (index 4) for side button 1 + left click", last()[0] == 4 && last()[1] == 1);
        if (w == 49) post(UP, (1L << 16) | 0x01);
        if (w == 52) {
            check("release reported as Button 4 (index 3)", last()[0] == 3 && last()[1] == 0);
            Modules.fixSideButtons.value = true;
        }
        if (w == 55) post(DOWN, (1L << 16) | 0x21);
        if (w == 58) check("with the fix: side button 1 + left click = Button 4 down", last()[0] == 3 && last()[1] == 1);
        if (w == 59) post(UP, (1L << 16) | 0x01);
        if (w == 62) check("with the fix: Button 4 up", last()[0] == 3 && last()[1] == 0);
        if (w == 63) post(DOWN, (1L << 16) | 0x24);   // side button 1 + Shift
        if (w == 66) check("with the fix: side button 1 + Shift = Button 4", last()[0] == 3 && last()[1] == 1);
        if (w == 67) post(UP, (1L << 16) | 0x04);
        if (w == 70) post(DOWN, (2L << 16) | 0x4A);   // side button 2 + right click + Ctrl
        if (w == 73) check("with the fix: side button 2 + right click + Ctrl = Button 5", last()[0] == 4 && last()[1] == 1);
        if (w == 74) post(UP, (2L << 16) | 0x0A);
        if (w == 77) check("with the fix: Button 5 up", last()[0] == 4 && last()[1] == 0);
        if (w == 78) post(DOWN, (1L << 16) | 0x20);   // plain side button 1 (worked before too)
        if (w == 81) check("plain side button 1 = Button 4", last()[0] == 3 && last()[1] == 1);
        if (w == 82) post(UP, 1L << 16);
        if (w == 86) {
            check("events seen: " + seen.size(), seen.size() == 10);
            LOG.info("xbutton done");
            mc.shutdown();
        }
    }

    private static void check(String what, boolean ok) {
        LOG.info((ok ? "PASS " : "FAIL ") + what);
    }
}
