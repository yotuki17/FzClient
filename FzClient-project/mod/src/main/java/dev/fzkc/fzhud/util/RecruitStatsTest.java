package dev.fzkc.fzhud.util;

import com.google.gson.JsonElement;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.chat.RecruitPickup;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.gui.SettingsScreen;
import dev.fzkc.fzhud.stats.Denick;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.StatsApi;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S38PacketPlayerListItem;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * -Dfzclient.uitest=recruitstats: the star / FKDR / WLR limits of the recruit pickup in a made-up lobby (players in the
 * tab list with made-up stats, nothing fetched, names go to a list instead of the server), then the settings page.
 */
final class RecruitStatsTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final int STEP = 8;
    private static final List<String> sent = new ArrayList<String>();
    private static final Map<Setting, JsonElement> saved = new IdentityHashMap<Setting, JsonElement>();
    private static final Map<String, UUID> ids = new HashMap<String, UUID>();
    private static final List<Object[]> steps = new ArrayList<Object[]>();
    private static boolean recruitWas;
    private static int lang, pass, fail;

    private RecruitStatsTest() {}

    /** One step: before it, who posts, names sent after it, posts still waiting. */
    private static void step(String what, Runnable pre, String posters, String expect, int waiting) {
        steps.add(new Object[]{what, pre, posters.isEmpty() ? new String[0] : posters.split(","), expect, waiting});
    }

    private static void limits(double minStar, double maxStar, double minF, double maxF, double minW) {
        Modules.recruitMinStar.set(minStar);
        Modules.recruitMaxStar.set(maxStar);
        Modules.recruitMinFkdr.set(minF);
        Modules.recruitMaxFkdr.set(maxF);
        Modules.recruitMinWlr.set(minW);
    }

    private static UUID id(String name, boolean nick) {
        UUID u = ids.get(name);
        if (u == null) ids.put(name, u = new UUID((nick ? 0x7265000000001000L : 0x7265000000004000L) | (long) ids.size() << 16, 0x8000000000000000L | ids.size()));
        return u;
    }

    private static void stats(String name, long star, long fk, long fd, long w, long l) {
        Map<String, Long> c = new HashMap<String, Long>();
        c.put("bw.star", star);
        c.put("bw.fk", fk);
        c.put("bw.fd", fd);
        c.put("bw.w", w);
        c.put("bw.l", l);
        StatsApi.devPut(PlayerData.dev(id(name, false), name, false, c));
    }

    private static void tab(Minecraft mc, int action, String name, boolean nick) throws Exception {
        PacketBuffer b = new PacketBuffer(Unpooled.buffer());
        b.writeVarIntToBuffer(action);   // 0 = add, 4 = remove
        b.writeVarIntToBuffer(1);
        b.writeUuid(id(name, nick));
        if (action == 0) {
            b.writeString(name);
            b.writeVarIntToBuffer(0);
            b.writeVarIntToBuffer(0);
            b.writeVarIntToBuffer(40);
            b.writeBoolean(false);
        }
        S38PacketPlayerListItem p = new S38PacketPlayerListItem();
        p.readPacketData(b);
        mc.getNetHandler().handlePlayerListItem(p);
    }

    private static void setup(Minecraft mc) throws Exception {
        for (Setting s : Modules.recruit.settings) {
            saved.put(s, s.save());
            s.reset();
        }
        recruitWas = Modules.recruit.enabled;
        lang = Modules.langChoice.index;
        Modules.langChoice.index = 0;
        Modules.recruit.enabled = true;
        Modules.recruitOn.value = Modules.recruit2.value = Modules.recruit4.value = true;
        StatsApi.devOffline = true;
        RecruitPickup.devLobby = true;
        RecruitPickup.devShift = 0;
        RecruitPickup.devReset();
        RecruitPickup.devSend = sent::add;
        // name, star, FKDR, WLR
        stats("Low", 50, 40, 100, 30, 100);
        stats("Mid", 200, 300, 100, 150, 100);
        stats("High", 600, 900, 100, 400, 100);
        stats("Edge", 100, 200, 100, 100, 100);
        stats("NoDeaths", 300, 7, 0, 5, 0);
        StatsApi.devPut(PlayerData.dev(id("NeverBw", false), "NeverBw", false, new HashMap<String, Long>()));
        for (String n : new String[]{"Low", "Mid", "High", "Edge", "NoDeaths", "NeverBw", "Slow", "Silent"}) {
            id(n, false);
            tab(mc, 0, n, false);
        }
        for (String n : new String[]{"NickX", "NickY"}) {
            id(n, true);
            tab(mc, 0, n, true);
        }
        Runnable again = () -> RecruitPickup.devReset();   // everybody may be picked again

        step("no limits: anyone", () -> limits(0, 0, 0, 0, 0), "Low", "Low", 0);
        step("no limits: a nick too", null, "NickX", "NickX", 0);
        step("star 100+", () -> { again.run(); limits(100, 0, 0, 0, 0); }, "Low,Mid", "Mid", 0);
        step("star 100+: exactly 100", null, "Edge", "Edge", 0);
        step("star up to 200", () -> { again.run(); limits(0, 200, 0, 0, 0); }, "High,Mid", "Mid", 0);
        step("star 100-500", () -> { again.run(); limits(100, 500, 0, 0, 0); }, "Low,High,Mid", "Mid", 0);
        step("star limits the wrong way round", () -> { again.run(); limits(500, 100, 0, 0, 0); }, "Low,High,Mid", "Mid", 0);
        step("FKDR 2+", () -> { again.run(); limits(0, 0, 2, 0, 0); }, "Low,Edge", "Edge", 0);
        step("FKDR 5+: no final deaths", () -> { again.run(); limits(0, 0, 5, 0, 0); }, "Mid,NoDeaths", "NoDeaths", 0);
        step("FKDR up to 1", () -> { again.run(); limits(0, 0, 0, 1, 0); }, "High,Low", "Low", 0);
        step("WLR 2+", () -> { again.run(); limits(0, 0, 0, 0, 2); }, "Mid,High", "High", 0);
        step("star and FKDR both", () -> { again.run(); limits(250, 0, 8, 0, 0); }, "NoDeaths,Mid,High", "High", 0);
        step("unknown left out", () -> { again.run(); limits(100, 0, 0, 0, 0); }, "NickX,NeverBw", "", 0);
        step("unknown allowed", () -> { again.run(); Modules.recruitUnknown.value = true; }, "NickX", "NickX", 0);
        step("unknown allowed: a known one still has to fit", null, "Low", "", 0);
        step("a nick with a known real name", () -> {
            again.run();
            Modules.recruitUnknown.value = false;
            Denick.devShared("NickY", "High", null, "skin", 0);
        }, "NickY", "", -1);   // (the real UUID needs the network: only no crash and no send is checked)
        step("still loading waits, the next one goes first", () -> RecruitPickup.devReset(), "Slow,Mid", "Mid", 1);
        step("loaded: sent", () -> stats("Slow", 400, 500, 100, 100, 100), "", "Slow", 0);
        step("no answer: waits", again, "Silent", "", 1);
        step("no answer in time: dropped", () -> RecruitPickup.devShift += 5000, "", "", 0);
        step("no answer, unknown allowed: waits", () -> { again.run(); Modules.recruitUnknown.value = true; }, "Silent", "", 1);
        step("no answer in time, unknown allowed: sent", () -> RecruitPickup.devShift += 5000, "", "Silent", 0);
        step("delay and limits: waits", () -> {
            again.run();
            Modules.recruitUnknown.value = false;
            Modules.recruitDelay.set(2);
        }, "Low,Mid", "", 1);
        step("delay and limits: sent", null, "", "Mid", 0);
        step("limits changed while waiting: waits", () -> { again.run(); Modules.recruitDelay.set(6); }, "Mid", "", 1);
        step("limits changed while waiting: dropped", () -> limits(500, 0, 0, 0, 0), "", "", 0);
    }

    static void tick(Minecraft mc, int w) {
        try {
            run(mc, w);
        } catch (Exception e) {
            LOG.error("recruitstats FAIL (exception)", e);
            mc.shutdown();
        }
    }

    private static void run(Minecraft mc, int w) throws Exception {
        if (w == 30) setup(mc);
        if (w < 40) return;
        int i = (w - 40) / STEP, r = (w - 40) % STEP;
        if (i < steps.size()) {
            Object[] s = steps.get(i);
            if (r == 0) {
                if (s[1] != null) ((Runnable) s[1]).run();
                for (String n : (String[]) s[2])
                    MinecraftForge.EVENT_BUS.post(new ClientChatReceivedEvent((byte) 0, new ChatComponentText("§7" + n + "§7: bw 2/4")));
            }
            if (r == 5) {
                List<String> want = ((String) s[3]).isEmpty() ? new ArrayList<String>() : Arrays.asList(((String) s[3]).split(","));
                int q = RecruitPickup.devQueued(), wq = (Integer) s[4];
                boolean ok = sent.equals(want) && (wq < 0 || q == wq);
                if (ok) pass++; else fail++;
                LOG.info("recruitstats " + (ok ? "PASS" : "FAIL") + " [" + s[0] + "] sent=" + sent + " want=" + want + " waiting=" + q + " want=" + wq);
                sent.clear();
                RecruitPickup.devShift += 4000;
            }
            return;
        }
        int t = w - 40 - steps.size() * STEP;
        if (t == 0) {
            shot(mc, "chat");
            mc.ingameGUI.getChatGUI().clearChatMessages();
            limits(100, 500, 2, 0, 0);
            mc.displayGuiScreen(SettingsScreen.devOpen("recruit", null));
        }
        if (t == 20) shot(mc, "settings_ja");
        if (t == 21) scroll(mc);
        if (t == 45) shot(mc, "settings_ja2");
        if (t == 46) Modules.langChoice.index = 1;
        if (t == 65) shot(mc, "settings_en2");
        if (t == 70) {
            mc.displayGuiScreen(null);
            for (Map.Entry<Setting, JsonElement> e : saved.entrySet()) if (!e.getValue().isJsonNull()) e.getKey().load(e.getValue());
            Modules.recruit.enabled = recruitWas;
            Modules.langChoice.index = lang;
            StatsApi.devOffline = false;
            RecruitPickup.devSend = null;
            RecruitPickup.devLobby = false;
            RecruitPickup.devShift = 0;
            RecruitPickup.devReset();
            for (String n : ids.keySet()) tab(mc, 4, n, false);
            dev.fzkc.fzhud.Config.save();
            LOG.info("recruitstats done: " + pass + " PASS, " + fail + " FAIL");
            mc.shutdown();
        }
    }

    private static void scroll(Minecraft mc) {
        if (mc.currentScreen instanceof SettingsScreen) ((SettingsScreen) mc.currentScreen).devScroll(400);
    }

    private static void shot(Minecraft mc, String n) {
        ScreenShotHelper.saveScreenshot(mc.mcDataDir, "recruitstats_" + n + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
    }
}
