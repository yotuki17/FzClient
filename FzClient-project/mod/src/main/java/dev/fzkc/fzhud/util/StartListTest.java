package dev.fzkc.fzhud.util;

import com.google.gson.JsonElement;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.stats.ChatStats;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.Stats;
import dev.fzkc.fzhud.stats.StatsApi;
import dev.fzkc.fzhud.stats.TagAlert;
import dev.fzkc.fzhud.stats.TagIgnore;
import dev.fzkc.fzhud.stats.Tags;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S38PacketPlayerListItem;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * -Dfzclient.uitest=startlist: the game start list ("試合開始 — 参加者の統計") with a made-up tab list.
 * A: a fours game whose tab list holds only your own team at the first look, the other teams come 2-4 s later
 * (with a tagged player without stats, a /tagignore player, a weak player under the FKDR floor); a player coming
 * after the list must not print it again. B: Duels (one opponent, same team colour as you): quick. C: no teams.
 * D: only your team, the others never come: printed at the time limit. E: solo, nobody but you at the first look,
 * the others come one at a time. F: you leave for a main lobby while the list waits: no list. PASS/FAIL in the log,
 * picture sl_list.png.
 */
final class StartListTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final String HEAD = "試合開始";
    private static int pass, fail;
    private static final Map<Setting, JsonElement> saved = new IdentityHashMap<Setting, JsonElement>();
    private static final Map<Module, Boolean> savedOn = new IdentityHashMap<Module, Boolean>();
    private static int langBefore;
    private static net.minecraft.client.multiplayer.ServerData serverBefore;

    /** name -> team prefix ("" = no team) of the players in the tab list now. */
    private static final Map<String, UUID> inTab = new LinkedHashMap<String, UUID>();
    private static final Map<String, UUID> ids = new HashMap<String, UUID>();
    private static int printTick = -1, countdownTick, sounds0;
    /** Wall time: the countdown, the list printed (ms after the countdown), the last team of A back in the tab list. */
    private static long countdownAt, printMs = -1, yellowMs;
    private static Game game = Game.BEDWARS;

    // case A
    private static final String[] RED = {"Red_Aki", "Red_Bo", "Red_Chi"};
    private static final String[] BLUE = {"Blue_Dan", "AvoIez", "Blue_Eri", "Blue_Fumi"};
    private static final String[] GREEN = {"Grn_Gen", "Ign_Gr", "Grn_Hana", "Grn_Iku"};
    private static final String[] YELLOW = {"Yel_Jun", "Tag_Yel", "Weak_Yel", "Yel_Kei"};

    // case E: solo, every player a team of their own
    private static final String[] SOLO = {"Solo_Bl", "Solo_Gr", "Solo_Ye", "Solo_Aq", "Solo_Wh", "Solo_Pi", "Solo_Gy"};
    private static final String[] SOLO_TEAM = {"§9§lB §9", "§a§lG §a", "§e§lY §e", "§b§lA §b", "§f§lW §f", "§d§lP §d", "§7§lS §7"};
    /** case F: the overlay says this is a main lobby now. */
    private static boolean inMainLobby;

    static void tick(Minecraft mc, int w) {
        try {
            step(mc, w);
        } catch (Throwable t) {
            LOG.error("startlist FAIL (exception)", t);
            fail++;
            restore(mc);
            mc.shutdown();
        }
    }

    private static void step(Minecraft mc, int w) throws Exception {
        if (w >= 30) locate();
        if (w == 30) setup(mc);
        if (printTick < 0 && countdownTick > 0 && w > countdownTick && headCount(mc) > 0) {
            printTick = w;
            printMs = System.currentTimeMillis() - countdownAt;
            LOG.info("startlist: printed " + (w - countdownTick) + " ticks, " + printMs + " ms after the countdown");
        }

        // ---- A: fours, the other teams come 2-4 s after the first look
        if (w == 40) {
            clearTab(mc);
            for (String n : RED) add(mc, n, "§c§lR §c");
            for (String n : BLUE) add(mc, n, "§9§lB §9");
            for (String n : GREEN) add(mc, n, "§a§lG §a");
            for (String n : YELLOW) add(mc, n, "§e§lY §e");
            team(mc, mc.thePlayer.getName(), "§c§lR §c");
            ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/tagignore add Ign_Gr");
            check("A: /tagignore Ign_Gr", TagIgnore.ignored(ids.get("Ign_Gr")), "");
        }
        if (w == 42) countdown(mc, w);
        if (w == 45) for (String n : concat(BLUE, GREEN, YELLOW)) remove(mc, n);   // the start: only your own team
        // first look at 42 + 30 = 72
        if (w == 112) for (String n : BLUE) add(mc, n, null);
        if (w == 132) for (String n : GREEN) add(mc, n, null);
        if (w == 152) { for (String n : YELLOW) add(mc, n, null); yellowMs = System.currentTimeMillis() - countdownAt; }
        if (w == 170) check("A: not printed before the other teams came", printTick < 0 || printTick >= 152, "printTick " + printTick + " (" + printMs + " ms)");
        if (w == 205) {
            String all = chat(mc);
            LOG.info("startlist A list:\n" + all);
            check("A: printed once", headCount(mc) == 1, "" + headCount(mc));
            check("A: printed after the last team came, not at the limit", printMs >= yellowMs && printMs < 9000, printMs + " ms, last team at " + yellowMs + " ms");
            boolean everyone = true;
            for (String n : concat(RED, BLUE, GREEN, YELLOW)) if (!"Weak_Yel".equals(n) && !all.contains(n)) { everyone = false; LOG.info("startlist missing " + n); }
            check("A: every team in the list", everyone, "");
            check("A: weak player left out with a count", !all.contains("Weak_Yel") && all.contains("ほか 1 人"), "");
            String avo = lineWith(all, "AvoIez");
            check("A: tagged player without stats has the tag", avo.contains("?") && avo.contains("⚠") && avo.contains("Closet"), avo);
            String ign = lineWith(all, "Ign_Gr");
            check("A: /tagignore player without the tag", !ign.isEmpty() && !ign.contains("⚠"), ign);
            String ty = lineWith(all, "Tag_Yel");
            check("A: tagged player with stats has the tag", ty.contains("⚠") && ty.contains("Blatant"), ty);
            String[] rows = all.split("\n");
            int head = -1;
            for (int i = 0; i < rows.length; i++) if (rows[i].contains(HEAD)) head = i;
            boolean redFirst = head >= 0 && head + 3 < rows.length;
            for (int i = 1; redFirst && i <= 3; i++) redFirst = rows[head + i].contains("Red_");
            check("A: your own team first", redFirst, "");
            check("A: teams kept together (blank line between teams)", countBlank(rows, head) == 3, "" + countBlank(rows, head));
            check("A: tagged players named for the tag alert", TagAlert.named(ids.get("AvoIez")) && TagAlert.named(ids.get("Tag_Yel"))
                    && !TagAlert.named(ids.get("Ign_Gr")), "");
            mc.displayGuiScreen(new GuiChat());
        }
        if (w == 222) { shot(mc, "sl_list"); mc.displayGuiScreen(null); }
        if (w == 224) add(mc, "Late_Guy", "§e§lY §e");   // after the list: not printed again
        if (w == 250) {
            check("A: tag sound rang once", TagAlert.devSounds - sounds0 == 1, "" + (TagAlert.devSounds - sounds0));
            check("A: never printed twice", headCount(mc) == 1 && !chat(mc).contains("Late_Guy"), "" + headCount(mc));
        }

        // ---- B: Duels, one opponent with your colour
        if (w == 260) {
            clearTab(mc);
            game = Game.DUELS;
            add(mc, "Opp_Duel", "§a");
            team(mc, mc.thePlayer.getName(), "§a");
        }
        if (w == 262) countdown(mc, w);
        if (w == 380) {
            String all = chat(mc);
            LOG.info("startlist B list:\n" + all);
            check("B: Duels printed once with the opponent", headCount(mc) == 1 && all.contains("Opp_Duel"), all);
            check("B: Duels quick (<= 4.6 s after the countdown)", printMs > 0 && printMs <= 4700, printMs + " ms");
        }

        // ---- C: no teams (solo modes without team colours)
        if (w == 390) {
            clearTab(mc);
            game = Game.BEDWARS;
            noTeam(mc, mc.thePlayer.getName());
            for (String n : new String[]{"Solo_A", "Solo_B", "Solo_C", "Solo_D", "Solo_E"}) add(mc, n, "");
        }
        if (w == 392) countdown(mc, w);
        if (w == 500) {
            String all = chat(mc);
            LOG.info("startlist C list:\n" + all);
            boolean five = true;
            for (String n : new String[]{"Solo_A", "Solo_B", "Solo_C", "Solo_D", "Solo_E"}) five &= all.contains(n);
            check("C: no teams: everyone, once", headCount(mc) == 1 && five, all);
            check("C: no teams: no blank lines", countBlank(all.split("\n"), 0) == 0, "");
            check("C: no teams: as before (~3 s after the first look)", printMs > 0 && printMs <= 4700, printMs + " ms");
        }

        // ---- D: only your team, the others never come: printed at the limit with your team
        if (w == 510) {
            clearTab(mc);
            for (String n : RED) add(mc, n, null);
            for (String n : BLUE) add(mc, n, null);
            team(mc, mc.thePlayer.getName(), "§c§lR §c");
        }
        if (w == 512) countdown(mc, w);
        if (w == 515) for (String n : BLUE) remove(mc, n);
        if (w == 720) {
            String all = chat(mc);
            LOG.info("startlist D list:\n" + all);
            check("D: printed once with your team", headCount(mc) == 1 && all.contains("Red_Aki") && !all.contains("Blue_Dan"), all);
            long t = printMs;
            check("D: waited for the others (bounded, ~9.5 s after the countdown)", t >= 9000 && t <= 10500, t + " ms");
        }
        // ---- E: solo (8 teams of 1): at the first look nobody but you, the others come back one at a time
        if (w == 730) {
            clearTab(mc);
            for (int i = 0; i < SOLO.length; i++) add(mc, SOLO[i], SOLO_TEAM[i]);
            team(mc, mc.thePlayer.getName(), "§c§lR §c");
        }
        if (w == 732) countdown(mc, w);
        if (w == 735) for (String n : SOLO) remove(mc, n);
        // first look at 762; back one by one from 792, every 10 ticks, the last at 852
        for (int i = 0; i < SOLO.length; i++) {
            if (w == 792 + i * 10) {
                add(mc, SOLO[i], null);
                if (i == SOLO.length - 1) yellowMs = System.currentTimeMillis() - countdownAt;
            }
        }
        if (w == 940) {
            String all = chat(mc);
            LOG.info("startlist E list:\n" + all);
            boolean everyone = true;
            for (String n : SOLO) if (!all.contains(n)) { everyone = false; LOG.info("startlist missing " + n); }
            check("E: solo: printed once with every player", headCount(mc) == 1 && everyone, all);
            check("E: solo: printed after the last player came, not at the limit", printMs >= yellowMs && printMs < 9000, printMs + " ms, last at " + yellowMs + " ms");
        }

        // ---- F: only your team at the first look, then you leave for a main lobby (/lobby): no list from the lobby
        if (w == 950) {
            clearTab(mc);
            for (String n : RED) add(mc, n, "§c§lR §c");
            for (String n : BLUE) add(mc, n, "§9§lB §9");
            team(mc, mc.thePlayer.getName(), "§c§lR §c");
        }
        if (w == 952) countdown(mc, w);
        if (w == 955) for (String n : BLUE) remove(mc, n);
        if (w == 1030) {   // the first look (982) waits for the others; now in a main lobby with players of all ranks
            inMainLobby = true;
            clearTab(mc);
            add(mc, "Lobby_One", "§b[MVP§c+§b] ");
            add(mc, "Lobby_Two", "§a[VIP] ");
            add(mc, "Lobby_Thr", "§7");
        }
        if (w == 1200) {
            String all = chat(mc);
            LOG.info("startlist F list:\n" + all);
            check("F: left for a lobby: no start list", headCount(mc) == 0 && !all.contains("Lobby_One") && !ChatStats.devStartPending(), all);
            inMainLobby = false;
        }
        if (w == 1205) {
            restore(mc);
            LOG.info("startlist done: " + pass + " PASS, " + fail + " FAIL");
            mc.shutdown();
        }
    }

    // ------------------------------------------------------------------ setup

    private static void setup(Minecraft mc) {
        for (Module m : new Module[]{Modules.stats, Modules.watchlist}) {
            savedOn.put(m, m.enabled);
            for (Setting s : m.settings) saved.put(s, s.save());
            for (Setting s : m.settings) s.reset();
            m.enabled = true;
        }
        langBefore = Modules.langChoice.index;
        Modules.langChoice.index = 0;
        Modules.statsChatStart.value = true;
        Modules.statsTagAlert.value = true;
        Modules.statsWsEstimate.value = false;   // no Aurora requests for made-up players
        Modules.statsChatMinFkdr.set(1);
        StatsApi.devOffline = true;
        serverBefore = mc.getCurrentServerData();
        mc.setServerData(new net.minecraft.client.multiplayer.ServerData("Hypixel", "mc.hypixel.net", false));
        TagIgnore.devClear();
        int i = 0;
        for (String n : concat(RED, BLUE, GREEN, YELLOW, new String[]{"Late_Guy", "Opp_Duel", "Solo_A", "Solo_B", "Solo_C", "Solo_D", "Solo_E"}, SOLO,
                new String[]{"Lobby_One", "Lobby_Two", "Lobby_Thr"})) {
            ids.put(n, new UUID(0x736c000000004000L | (i << 16), 0x8000000000000000L | i));
            i++;
        }
        // stats for everyone but AvoIez (and the Duels opponent: Bed Wars numbers only); Weak_Yel under the floor
        for (Map.Entry<String, UUID> e : ids.entrySet()) {
            String n = e.getKey();
            if (n.equals("AvoIez")) continue;
            long fk = n.equals("Weak_Yel") ? 20 : 300 + n.length() * 37, fd = 100;
            Map<String, Long> c = new HashMap<String, Long>();
            c.put("bw.star", 50L + n.length() * 11);
            c.put("bw.fk", fk);
            c.put("bw.fd", fd);
            c.put("bw.w", 60L);
            c.put("bw.l", 40L);
            StatsApi.devPut(PlayerData.dev(e.getValue(), n, false, c));
        }
        Map<UUID, List<Tags.Tag>> tags = new HashMap<UUID, List<Tags.Tag>>();
        tags.put(ids.get("AvoIez"), one(Tags.devTag("Dev", "§8[§6CC§8]", "§6Closet Cheater§r §7(test)")));
        tags.put(ids.get("Ign_Gr"), one(Tags.devTag("Dev", "§8[§6SN§8]", "§6Sniper§r §7(test)")));
        tags.put(ids.get("Tag_Yel"), one(Tags.devTag("Dev", "§8[§4BC§8]", "§4§lBlatant§r §7(test)")));
        Tags.devFixed = tags;
    }

    private static void locate() {
        Stats.current = game;
        Stats.lobby = inMainLobby;
        Stats.inLobby = inMainLobby;
        Stats.located = true;
        Stats.replay = false;
        Stats.mode = null;
    }

    private static void countdown(Minecraft mc, int w) {
        mc.ingameGUI.getChatGUI().clearChatMessages();
        ChatStats.devNewGame();
        printTick = -1;
        printMs = -1;
        countdownAt = System.currentTimeMillis();
        countdownTick = w;
        sounds0 = TagAlert.devSounds;
        MinecraftForge.EVENT_BUS.post(new ClientChatReceivedEvent((byte) 0, new ChatComponentText("§eThe game starts in §c1 §esecond!")));
    }

    // ------------------------------------------------------------------ tab list and teams

    /** Into the tab list; prefix: the team ("" = none, null = keep the team it had). */
    private static void add(Minecraft mc, String name, String prefix) throws Exception {
        UUID id = ids.get(name);
        PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
        buf.writeVarIntToBuffer(0);   // ADD_PLAYER
        buf.writeVarIntToBuffer(1);
        buf.writeUuid(id);
        buf.writeString(name);
        buf.writeVarIntToBuffer(0);
        buf.writeVarIntToBuffer(0);
        buf.writeVarIntToBuffer(40);
        buf.writeBoolean(false);
        S38PacketPlayerListItem pkt = new S38PacketPlayerListItem();
        pkt.readPacketData(buf);
        mc.getNetHandler().handlePlayerListItem(pkt);
        inTab.put(name, id);
        if (prefix != null) {
            if (prefix.isEmpty()) noTeam(mc, name);
            else team(mc, name, prefix);
        }
    }

    private static void remove(Minecraft mc, String name) throws Exception {
        UUID id = inTab.remove(name);
        if (id == null) return;
        PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
        buf.writeVarIntToBuffer(4);   // REMOVE_PLAYER
        buf.writeVarIntToBuffer(1);
        buf.writeUuid(id);
        S38PacketPlayerListItem pkt = new S38PacketPlayerListItem();
        pkt.readPacketData(buf);
        mc.getNetHandler().handlePlayerListItem(pkt);
    }

    private static void clearTab(Minecraft mc) throws Exception {
        for (String n : new ArrayList<String>(inTab.keySet())) remove(mc, n);
    }

    private static void team(Minecraft mc, String name, String prefix) {
        Scoreboard sb = mc.theWorld.getScoreboard();
        String tn = "sl" + Integer.toHexString(prefix.hashCode());
        ScorePlayerTeam t = sb.getTeam(tn) != null ? sb.getTeam(tn) : sb.createTeam(tn);
        t.setNamePrefix(prefix);
        sb.addPlayerToTeam(name, tn);
    }

    private static void noTeam(Minecraft mc, String name) {
        mc.theWorld.getScoreboard().removePlayerFromTeams(name);
    }

    // ------------------------------------------------------------------ helpers

    private static void restore(Minecraft mc) {
        try {
            mc.displayGuiScreen(null);
            clearTab(mc);
            noTeam(mc, mc.thePlayer.getName());
            for (Map.Entry<Setting, JsonElement> e : saved.entrySet()) if (!e.getValue().isJsonNull()) e.getKey().load(e.getValue());
            for (Map.Entry<Module, Boolean> e : savedOn.entrySet()) e.getKey().enabled = e.getValue();
            Modules.langChoice.index = langBefore;
            inMainLobby = false;
            Tags.devFixed = null;
            StatsApi.devOffline = false;
            TagIgnore.devClear();
            mc.setServerData(serverBefore);
        } catch (Throwable t) {
            LOG.error("startlist restore", t);
        }
    }

    private static void check(String what, boolean ok, String got) {
        if (ok) pass++;
        else fail++;
        LOG.info("startlist " + (ok ? "PASS" : "FAIL") + " [" + what + "]" + (got == null || got.isEmpty() ? "" : " " + got));
    }

    private static String[] concat(String[]... parts) {
        List<String> l = new ArrayList<String>();
        for (String[] p : parts) for (String s : p) l.add(s);
        return l.toArray(new String[0]);
    }

    private static <T> List<T> one(T t) {
        List<T> l = new ArrayList<T>();
        l.add(t);
        return l;
    }

    private static void shot(Minecraft mc, String name) {
        ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("shot " + name);
    }

    @SuppressWarnings("unchecked")
    private static List<ChatLine> lines(Minecraft mc) {
        for (String n : new String[]{"chatLines", "field_146252_h"}) {
            try {
                Field f = GuiNewChat.class.getDeclaredField(n);
                f.setAccessible(true);
                return (List<ChatLine>) f.get(mc.ingameGUI.getChatGUI());
            } catch (Exception ignored) {
            }
        }
        return new ArrayList<ChatLine>();
    }

    /** The whole chat, oldest first, without colours. */
    private static String chat(Minecraft mc) {
        List<ChatLine> l = lines(mc);
        StringBuilder sb = new StringBuilder();
        for (int i = l.size() - 1; i >= 0; i--) {
            sb.append(EnumChatFormatting.getTextWithoutFormattingCodes(l.get(i).getChatComponent().getUnformattedText())).append('\n');
        }
        return sb.toString();
    }

    private static int headCount(Minecraft mc) {
        int n = 0;
        for (ChatLine l : lines(mc)) if (l.getChatComponent().getUnformattedText().contains(HEAD)) n++;
        return n;
    }

    private static String lineWith(String all, String name) {
        for (String r : all.split("\n")) if (r.contains(" " + name + " ") || r.contains(" " + name + "\u0000") || r.endsWith(" " + name) || r.contains("] " + name)) return r;
        for (String r : all.split("\n")) if (r.contains(name)) return r;
        return "";
    }

    /** Blank lines after the head line (the gaps between teams). */
    private static int countBlank(String[] rows, int head) {
        int n = 0;
        for (int i = Math.max(0, head + 1); i < rows.length; i++) if (rows[i].trim().isEmpty()) n++;
        return n;
    }
}
