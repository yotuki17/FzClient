package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.feature.LauncherLink;
import dev.fzkc.fzhud.feature.Vc;
import dev.fzkc.fzhud.hud.DiscordVcHud;
import dev.fzkc.fzhud.hud.FzVcHud;
import dev.fzkc.fzhud.hud.HudElement;
import dev.fzkc.fzhud.integration.DiscordVoice;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ScreenShotHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.Display;

import java.util.Arrays;
import java.util.HashSet;

/**
 * Dev check (-Dfzclient.uitest=hudreal): like hudlink, but with the real launcher (its link from the launcher's
 * stdin handover). Only a made-up Discord VC state (Fuzuki_flan17, Steve) and a log line every second; the launcher's
 * side checks itself. Ends when the launcher went away (after a picture) or when -Dfzclient.hudreal.quit names a file
 * that exists (the game ending), at the latest after 4 minutes.
 */
final class HudRealTest {
    private HudRealTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final String ME = "100000000000000001", OTHER = "100000000000000002";
    private static final String[] PEOPLE = {ME + ":Fuzuki_flan17", OTHER + ":Steve"};
    private static boolean was, talk;
    private static int goneAt = -1;

    private static FzVcHud fzVc() {
        for (HudElement e : FzHud.elements) if (e instanceof FzVcHud) return (FzVcHud) e;
        return null;
    }

    private static void voice(boolean meTalking) {
        DiscordVoice.devSet("テスト", ME, PEOPLE, new HashSet<>(Arrays.asList(meTalking ? ME : OTHER)));
    }

    private static void shot(Minecraft mc, String name) {
        ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("hudreal shot " + name);
    }

    private static String status(DiscordVcHud dvc, FzVcHud fz) {
        return "connected=" + LauncherLink.connected() + " drawsDvc=" + LauncherLink.drawsDvc() + " drawsVc=" + LauncherLink.drawsVc()
                + " drawsToasts=" + LauncherLink.drawsToasts() + " gameDrawsDvc=" + dvc.active()
                + " gameDrawsVc=" + (fz != null && fz.active()) + " vcRoom=" + Vc.inRoom() + " focus=" + Display.isActive();
    }

    static void tick(Minecraft mc, int w) {
        DiscordVcHud dvc = DiscordVcHud.instance;
        FzVcHud fz = fzVc();
        if (w == 1) {
            mc.gameSettings.pauseOnLostFocus = false;   // the launcher's windows never take the focus, but a click might
            dvc.enabled = true;
            if (fz != null) fz.enabled = true;
            voice(false);
        }
        if (w > 0 && w % 100 == 0) voice(talk = !talk);   // a change the launcher must draw
        if (w % 20 == 0) LOG.info("hudreal w=" + w + " " + status(dvc, fz));
        if (w == 160 || w == 400) shot(mc, "hudreal_" + w);
        boolean c = LauncherLink.connected();
        if (c) { was = true; goneAt = -1; }
        if (was && !c && goneAt < 0) {
            goneAt = w;
            LOG.info("hudreal launcher gone at w=" + w);
        }
        if (goneAt >= 0 && w == goneAt + 40) {
            LOG.info("hudreal after launcher gone: " + status(dvc, fz));
            shot(mc, "hudreal_after");
        }
        String quit = System.getProperty("fzclient.hudreal.quit", "");
        boolean end = goneAt >= 0 && w == goneAt + 60 || w >= 4800
                || w % 10 == 0 && !quit.isEmpty() && new java.io.File(quit).isFile();
        if (end) {
            LOG.info("hudreal end at w=" + w);
            mc.shutdown();
        }
    }
}
