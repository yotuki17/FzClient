package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.cosmetic.Equip;
import dev.fzkc.fzhud.gui.CosmeticsScreen;
import dev.fzkc.fzhud.gui.FzMainMenu;
import dev.fzkc.fzhud.gui.SettingsScreen;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Dev check (-Dfzclient.uitest=coslook): pictures of the places that show the player with a cape (Cosmetics page, title
 * screen, the module's page), with a cape that moves and with a plain one.
 */
public final class CosLookTest {
    private CosLookTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");

    private static void cape(String id) {
        Modules.cosmetics.enabled = true;
        for (int i = 0; i < Equip.CAPES.length; i++) if (Equip.CAPES[i].equals(id)) Modules.cosCape.index = i;
    }

    public static void tick(Minecraft mc, int w) {
        int part = (w - 40) / 200, t = (w - 40) % 200;
        if (w < 40) return;
        String[] capes = {"galaxy", plain()};
        if (part >= capes.length) {
            LOG.info("coslook done");
            mc.shutdown();
            return;
        }
        if (t == 0) {
            cape(capes[part]);
            mc.displayGuiScreen(new CosmeticsScreen(null));
        }
        if (t == 60) DevTest.shot(mc, "coslook_page" + part);
        if (t == 65) mc.displayGuiScreen(new FzMainMenu());
        if (t == 125) DevTest.shot(mc, "coslook_title" + part);
        if (t == 130) {
            SettingsScreen s = SettingsScreen.devOpen("cosmetics", null);
            if (s != null) mc.displayGuiScreen(s);
        }
        if (t == 190) DevTest.shot(mc, "coslook_module" + part);
    }

    /** The first cape that does not move. */
    private static String plain() {
        for (String c : Equip.CAPES) if (!c.isEmpty() && !dev.fzkc.fzhud.cosmetic.AnimatedCapes.has(c)) return c;
        return "";
    }
}
