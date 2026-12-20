package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.gui.ServerSwitchScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * Dev check (-Dfzclient.uitest=srvswitch): the Esc menu's "サーバーを移動" row opens the list, one click only picks a
 * server, typing an address wins over the pick, and a second click leaves the world and connects (to a closed local
 * port, so it ends on the game's own "could not connect" screen). The test game's servers.dat is put back.
 */
public final class ServerSwitchTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail, after = -1;
    private static boolean backedUp, hadFile;

    private ServerSwitchTest() {}

    private static void check(String what, boolean ok) {
        if (ok) pass++; else fail++;
        LOG.info("srvswitch " + (ok ? "PASS " : "FAIL ") + what);
    }

    private static Object call(Object o, String name, Class<?>[] types, Object... args) throws Exception {
        Class<?> c = o instanceof Class ? (Class<?>) o : o.getClass();
        while (c != null) {
            try {
                Method m = c.getDeclaredMethod(name, types);
                m.setAccessible(true);
                return m.invoke(o instanceof Class ? null : o, args);
            } catch (NoSuchMethodException e) { c = c.getSuperclass(); }
        }
        throw new NoSuchMethodException(name);
    }

    private static Object get(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static void set(Object o, String name, Object v) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(o, v);
    }

    private static void shot(Minecraft mc, String name) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
    }

    private static File dat(Minecraft mc) { return new File(mc.mcDataDir, "servers.dat"); }
    private static File bak(Minecraft mc) { return new File(mc.mcDataDir, "servers.dat.fztestbak"); }

    private static void restore(Minecraft mc) {
        try {
            if (!backedUp) return;
            if (hadFile) Files.move(bak(mc).toPath(), dat(mc).toPath(), StandardCopyOption.REPLACE_EXISTING);
            else Files.deleteIfExists(dat(mc).toPath());
            backedUp = false;
            LOG.info("srvswitch servers.dat restored");
        } catch (Exception e) { LOG.info("srvswitch restore failed " + e); }
    }

    private static void click(GuiScreen s, float[] r) throws Exception {
        call(s, "click", new Class<?>[]{int.class, int.class, int.class}, (int) (r[0] + r[2] / 2), (int) (r[1] + r[3] / 2), 0);
    }

    private static void key(GuiScreen s, char c, int code) throws Exception {
        call(s, "key", new Class<?>[]{char.class, int.class}, c, code);
    }

    public static void tick(Minecraft mc, int w) {
        try {
            if (w == 30) {
                hadFile = dat(mc).isFile();
                if (hadFile) Files.copy(dat(mc).toPath(), bak(mc).toPath(), StandardCopyOption.REPLACE_EXISTING);
                backedUp = true;
                ServerList list = new ServerList(mc);
                while (list.countServers() > 0) list.removeServerData(0);   // only the two below, never a real one from the test game
                list.addServerData(new ServerData("Hypixel", "mc.hypixel.net", false));
                list.addServerData(new ServerData("Closed port", "127.0.0.1:1", false));
                list.saveServerList();
                Class<?> sc = ServerSwitchScreen.class;
                check("same: default port and case", (Boolean) call(sc, "same", new Class<?>[]{String.class, String.class}, "mc.hypixel.net:25565", "MC.Hypixel.net."));
                check("same: different servers", !(Boolean) call(sc, "same", new Class<?>[]{String.class, String.class}, "mc.hypixel.net", "hypixel.net"));
                check("same: nothing", !(Boolean) call(sc, "same", new Class<?>[]{String.class, String.class}, null, "a"));
            }
            if (w == 40) mc.displayGuiScreen(new GuiIngameMenu());
            if (w == 70) shot(mc, "ss_pause");
            if (w == 80) {
                call(Class.forName("dev.fzkc.fzhud.gui.PauseButtons"), "open", new Class<?>[]{GuiScreen.class, int.class, File.class}, mc.currentScreen, 4, null);
                check("the 5th row opens the switch screen", mc.currentScreen instanceof ServerSwitchScreen);
            }
            GuiScreen s = mc.currentScreen;
            if (!(s instanceof ServerSwitchScreen)) {
                if (w > 80 && w < 160) { check("still on the switch screen at " + w, false); finish(mc); }
                return;
            }
            if (w == 110) {
                shot(mc, "ss_list");
                check("both saved servers listed", ((java.util.List<?>) get(s, "servers")).size() == 2);
            }
            if (w == 115) {
                click(s, (float[]) call(s, "row", new Class<?>[]{int.class}, 1));
                check("one click only picks", (Integer) get(s, "picked") == 1 && mc.currentScreen == s && mc.theWorld != null);
                check("target is the picked server", "127.0.0.1:1".equals(call(s, "target", new Class<?>[0])));
            }
            if (w == 125) shot(mc, "ss_picked");
            if (w == 130) {
                click(s, (float[]) call(s, "addrBox", new Class<?>[0]));
                for (char c : "play.example.net".toCharArray()) key(s, c, 0);
                key(s, '\0', org.lwjgl.input.Keyboard.KEY_BACK);
                check("typed address wins", "play.example.ne".equals(call(s, "target", new Class<?>[0])));
                check("typing drops the picked row", (Integer) get(s, "picked") == -1);
                key(s, '\0', org.lwjgl.input.Keyboard.KEY_ESCAPE);
                check("Esc leaves the box, not the screen", !(Boolean) get(s, "typing") && mc.currentScreen == s);
                set(s, "addr", "");
                set(s, "cursor", 0);
                // the second click must still count as "again" (picked a moment ago)
                set(s, "picked", 1);
                set(s, "pickedAt", System.currentTimeMillis());
            }
            if (w == 135) {
                click(s, (float[]) call(s, "row", new Class<?>[]{int.class}, 1));
                after = 0;
                check("second click left the world", mc.theWorld == null);
                check("connecting screen shown", mc.currentScreen instanceof net.minecraft.client.multiplayer.GuiConnecting);
            }
        } catch (Throwable e) {
            check("no exception: " + e, false);
            LOG.info("srvswitch exception", e);
            finish(mc);
        }
    }

    /** Called every tick before the world check: follows the connection after leaving. True when it handled the tick. */
    public static boolean noWorld(Minecraft mc) {
        if (after < 0) return false;
        after++;
        if (after == 30) LOG.info("srvswitch screen after 30 ticks: " + (mc.currentScreen == null ? "none" : mc.currentScreen.getClass().getName()));
        if (after == 100) {
            shot(mc, "ss_after");
            GuiScreen cur = mc.currentScreen;
            check("ends on the game's could-not-connect screen", cur instanceof net.minecraft.client.gui.GuiDisconnected);
            check("singleplayer server stopped", mc.getIntegratedServer() == null || !mc.isIntegratedServerRunning());
            check("no world", mc.theWorld == null);
            finish(mc);
        }
        return true;
    }

    private static void finish(Minecraft mc) {
        restore(mc);
        LOG.info("srvswitch RESULT " + (fail == 0 ? "PASS" : "FAIL") + " pass=" + pass + " fail=" + fail);
        after = -2;
        mc.shutdown();
    }
}
