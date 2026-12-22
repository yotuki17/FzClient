package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Dev check (-Dfzclient.uitest=autogl): Auto GG's gl half (Auto GL) sends once, at the chosen countdown line, only for system lines. */
public final class AutoGlTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail, before;

    private AutoGlTest() {}

    private static void say(String s) {
        MinecraftForge.EVENT_BUS.post(new ClientChatReceivedEvent((byte) 0, new ChatComponentText(s)));
    }

    private static int sent() {
        try {
            java.lang.reflect.Field f = Class.forName("dev.fzkc.fzhud.feature.Extras").getDeclaredField("glSent");
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Exception e) { return -1; }
    }

    private static void check(String what, boolean ok) {
        if (ok) pass++; else fail++;
        LOG.info("autogl " + (ok ? "PASS " : "FAIL ") + what);
    }

    public static void tick(Minecraft mc, int w) {
        if (w == 40) {
            Modules.autoGG.enabled = true;   // Auto GL is the gl half of Auto GG since 2.0.9
            Modules.autoGGOn.value = false;
            Modules.autoGLOn.value = true;
            Modules.autoGLHypixelOnly.value = false;
            Modules.autoGLText.value = "gl";
            Modules.autoGLAt.set(5);
            Modules.autoGLDelay.set(0.5);
            before = sent();
            say("Player123: The game starts in 5 seconds!");   // a player's line
            say("The game starts in 10 seconds!");               // not the chosen second
        }
        if (w == 70) {
            check("not sent for a player's line or another second", sent() == before);
            say("The game starts in 5 seconds!");
        }
        if (w == 76) check("not sent before the delay", sent() == before);
        if (w == 100) {
            check("sent once after the delay", sent() == before + 1);
            say("The game starts in 5 seconds!");   // countdown again in the same lobby
        }
        if (w == 140) {
            check("not sent twice in the same lobby", sent() == before + 1);
            Modules.autoGLOn.value = false;   // the gl switch off (the module stays on)
            before = sent();
        }
        if (w == 141) {
            // switched off: nothing (fresh lobby is simulated by the world check, so only the off switch here)
            say("The match starts in 5 seconds!");
        }
        if (w == 180) {
            check("off: nothing sent", sent() == before);
            LOG.info("autogl result: " + pass + " pass, " + fail + " fail");
            LOG.info("autogl done");
            mc.shutdown();
        }
    }
}
