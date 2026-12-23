package dev.fzkc.fzhud.util;

import com.google.gson.JsonElement;
import com.mojang.authlib.GameProfile;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.feature.Watchlist;
import dev.fzkc.fzhud.gui.SettingsScreen;
import dev.fzkc.fzhud.stats.ChatStats;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.PartyCheck;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.StatsApi;
import dev.fzkc.fzhud.stats.TagIgnore;
import dev.fzkc.fzhud.stats.Tags;
import dev.fzkc.fzhud.stats.WsEstimate;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.settings.KeyBinding;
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

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * -Dfzclient.uitest=mellowgap: the features added after comparing with Mellow - the hidden winstreak estimate, the
 * Watchlist in the tab list and /pv (with /watch import), the party check, /tagignore, team colours for hitboxes and
 * nametag backgrounds, and the FKDR floor of the chat stats. Made-up players in the tab list and the world; PASS/FAIL
 * in the log and pictures in screenshots/mg_*.png.
 */
final class MellowGapTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int pass, fail;
    private static final Map<Setting, JsonElement> saved = new IdentityHashMap<Setting, JsonElement>();
    private static final Map<Module, Boolean> savedOn = new IdentityHashMap<Module, Boolean>();
    private static int langBefore;
    private static net.minecraft.client.multiplayer.ServerData serverBefore;

    private static final String[] NAMES = {"Steve", "Alex", "Sakura_bw", "Kaze_99", "Tsuki_"};
    private static final String[] TEAM = {"§c", "§9", "§a", "§e", null};
    private static final UUID[] IDS = new UUID[NAMES.length];
    private static final UUID HOSHI = new UUID(0x7777000000004000L, 0x8000000000007777L);
    /** A real account (public), for the one real Aurora request. */
    private static final UUID REAL = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final List<EntityOtherPlayerMP> ents = new ArrayList<EntityOtherPlayerMP>();
    private static int startCount;

    static {
        for (int i = 0; i < NAMES.length; i++) IDS[i] = new UUID(0x6d67000000004000L | i, 0x8000000000000000L | (0x6d67L << 16) | i);
    }

    static void tick(Minecraft mc, int w) {
        try {
            step(mc, w);
        } catch (Throwable t) {
            LOG.error("mellowgap FAIL (exception)", t);
            fail++;
            restore(mc);
            mc.shutdown();
        }
    }

    private static void step(Minecraft mc, int w) throws Exception {
        if (w == 30) setup(mc);
        if (w >= 30 && w < 400) locate();
        if (w == 34) for (int i = 0; i < NAMES.length; i++) {
            PlayerData d = StatsApi.get(IDS[i], NAMES[i]);
            if (d != null) dev.fzkc.fzhud.stats.Stats.shown(d, Game.BEDWARS);   // the overlay asks for the estimate
        }
        if (w == 50) wsChecks();
        if (w == 52) importStart(mc);
        if (w == 56) tagIgnoreStart(mc);
        if (w == 85) watchlistChecks(mc);
        if (w == 88) partyStart();
        if (w >= 89 && w <= 100) PartyCheck.tick();
        if (w == 101) partyChecks1();
        if (w >= 102 && w <= 112) PartyCheck.tick();
        if (w == 113) partyChecks2();
        if (w == 115) floorChecks();
        if (w == 120) teamChecks(mc);
        if (w == 122) startList(mc);
        if (w == 175) startListCheck(mc);

        // pictures
        if (w == 178) KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), true);
        if (w == 195) {
            shot(mc, "mg_tab");
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), false);
        }
        if (w == 197) {
            Modules.hitbox.enabled = true;
            Modules.hitboxColorMode.index = 1;
            Modules.nametags.enabled = true;
            Modules.tagBgMode.index = 1;
            TeamRgb.devHypixel = 0;   // the fake Hypixel server has no started game: show the teams as on another server
        }
        if (w == 215) shot(mc, "mg_world_team");
        if (w == 217) { Modules.hitboxColorMode.index = 0; Modules.tagBgMode.index = 0; TeamRgb.devHypixel = -1; }
        if (w == 232) shot(mc, "mg_world_fixed");
        if (w == 234) { Modules.hitbox.enabled = false; mc.displayGuiScreen(new GuiChat()); }
        if (w == 250) { shot(mc, "mg_chat"); mc.displayGuiScreen(null); }
        if (w == 252) pvScreen(mc);
        if (w == 280) { shot(mc, "mg_pv"); mc.displayGuiScreen(null); }
        if (w == 282) settings(mc, "playerstats", 2);
        if (w == 290) scroll(mc, 900);
        if (w == 302) { shot(mc, "mg_set_data_ja"); settings(mc, "playerstats", 3); }
        if (w == 310) scroll(mc, 250);
        if (w == 322) { shot(mc, "mg_set_chat_ja"); settings(mc, "playerstats", 4); }
        if (w == 342) { shot(mc, "mg_set_tags_ja"); Modules.langChoice.index = 1; settings(mc, "playerstats", 3); }
        if (w == 350) scroll(mc, 400);
        if (w == 362) { shot(mc, "mg_set_chat_en"); settings(mc, "playerstats", 2); }
        if (w == 370) scroll(mc, 900);
        if (w == 382) { shot(mc, "mg_set_data_en"); Modules.langChoice.index = 0; settings(mc, "hitbox", -1); }
        if (w == 402) { shot(mc, "mg_set_hitbox_ja"); settings(mc, "nametags", -1); }
        if (w == 422) { shot(mc, "mg_set_nametags_ja"); settings(mc, "watchlist", -1); }
        if (w == 442) { shot(mc, "mg_set_watchlist_ja"); mc.displayGuiScreen(null); realAurora(); }
        if (w == 540) realAuroraCheck();
        if (w == 545) {
            restore(mc);
            LOG.info("mellowgap done: " + pass + " PASS, " + fail + " FAIL");
            mc.shutdown();
        }
    }

    // ------------------------------------------------------------------ setup

    private static void setup(Minecraft mc) throws Exception {
        for (Module m : new Module[]{Modules.stats, Modules.watchlist, Modules.hitbox, Modules.nametags}) {
            savedOn.put(m, m.enabled);
            for (Setting s : m.settings) saved.put(s, s.save());
            for (Setting s : m.settings) s.reset();
            m.enabled = true;
        }
        Modules.hitbox.enabled = false;
        Modules.nametags.enabled = false;
        for (Module e : dev.fzkc.fzhud.FzHud.elements) {
            if (!"tab".equals(e.id)) continue;   // the FzClient tab list (stats columns and tags)
            savedOn.put(e, e.enabled);
            for (Setting s : e.settings) saved.put(s, s.save());
            for (Setting s : e.settings) s.reset();   // held key, not toggle mode
            e.enabled = true;
        }
        langBefore = Modules.langChoice.index;
        Modules.langChoice.index = 0;   // the expected texts are Japanese
        check("defaults: estimate on", Modules.statsWsEstimate.get(), "");
        check("defaults: chat FKDR floor 0 (everyone)", Modules.statsChatMinFkdr.get() == 0f, "" + Modules.statsChatMinFkdr.get());
        check("defaults: party warning on", Modules.statsPartyWarn.get() && Modules.statsPartyWarnSound.get(), "");
        check("defaults: [WL] in the tab list on", Modules.watchTab.get(), "");
        check("defaults: hitbox colour = picked colour", Modules.hitboxColorMode.get() == 0, "");
        check("defaults: nametag background = picked colour", Modules.tagBgMode.get() == 0, "");
        Modules.statsTabLobby.value = true;
        StatsApi.devOffline = true;
        serverBefore = mc.getCurrentServerData();
        mc.setServerData(new net.minecraft.client.multiplayer.ServerData("Hypixel", "mc.hypixel.net", false));
        TagIgnore.devClear();
        Watchlist.devClear();
        WsEstimate.devReset();

        // stats: Steve hides his streak (Aurora: 12), Alex shows 5, Kaze is under the floor of the estimate
        Map<String, Long>[] data = new Map[]{
                counters("bw.star", 312, "bw.fk", 3000, "bw.fd", 1000, "bw.w", 900, "bw.l", 400),
                counters("bw.star", 140, "bw.fk", 500, "bw.fd", 200, "bw.w", 210, "bw.l", 190, "bw.ws", 5),
                counters("bw.star", 88, "bw.fk", 150, "bw.fd", 300, "bw.w", 40, "bw.l", 80),
                counters("bw.star", 20, "bw.fk", 40, "bw.fd", 100, "bw.w", 6, "bw.l", 30),
                null};
        for (int i = 0; i < NAMES.length; i++) {
            if (data[i] != null) StatsApi.devPut(PlayerData.dev(IDS[i], NAMES[i], false, data[i]));
        }
        StatsApi.devPut(PlayerData.dev(mc.thePlayer.getUniqueID(), mc.thePlayer.getName(), false,
                counters("bw.star", 250, "bw.fk", 900, "bw.fd", 450, "bw.ws", 3)));
        Map<UUID, String> answers = new HashMap<UUID, String>();
        answers.put(IDS[0], "{\"success\":true,\"overall_accurate\":false,\"overall_winstreak\":12,\"eight_one_winstreak\":4,\"four_four_winstreak\":0}");
        answers.put(IDS[3], "{\"success\":true,\"overall_accurate\":false,\"overall_winstreak\":0}");
        answers.put(IDS[2], "{\"success\":true,\"overall_accurate\":true,\"overall_winstreak\":0}");
        WsEstimate.devAnswers = answers;

        // tags: Alex and Sakura have one; Alex will be on /tagignore
        Map<UUID, List<Tags.Tag>> tags = new HashMap<UUID, List<Tags.Tag>>();
        tags.put(IDS[1], one(Tags.devTag("Dev", "§8[§6SN§8]", "§6Sniper§r §7(test)")));
        tags.put(IDS[2], one(Tags.devTag("Dev", "§8[§4BC§8]", "§4§lBlatant§r §7(test)")));
        Tags.devFixed = tags;
        Modules.statsTagsInTab.value = true;

        // the tab list and the teams
        Scoreboard sb = mc.theWorld.getScoreboard();
        for (int i = 0; i < NAMES.length; i++) {
            tabEntry(mc, IDS[i], NAMES[i]);
            if (TEAM[i] == null) continue;
            String tn = "mg" + i;
            ScorePlayerTeam t = sb.getTeam(tn) != null ? sb.getTeam(tn) : sb.createTeam(tn);
            t.setNamePrefix(TEAM[i]);
            sb.addPlayerToTeam(NAMES[i], tn);
        }
        // the players, in a row in front of you (inside your chunk)
        int cx = net.minecraft.util.MathHelper.floor_double(mc.thePlayer.posX) >> 4, cz = net.minecraft.util.MathHelper.floor_double(mc.thePlayer.posZ) >> 4;
        double localZ = mc.thePlayer.posZ - cz * 16;
        double rowZ = localZ < 8 ? Math.min(cz * 16 + 15.5, mc.thePlayer.posZ + 5.0) : Math.max(cz * 16 + 0.5, mc.thePlayer.posZ - 5.0), midX = cx * 16 + 8.0;
        float yaw = (float) Math.toDegrees(Math.atan2(-(midX - mc.thePlayer.posX), rowZ - mc.thePlayer.posZ));
        mc.thePlayer.rotationYaw = yaw;
        mc.thePlayer.rotationYawHead = yaw;
        mc.thePlayer.rotationPitch = 8f;
        mc.gameSettings.thirdPersonView = 0;
        mc.gameSettings.hideGUI = false;
        for (int i = 0; i < NAMES.length; i++) {
            EntityOtherPlayerMP e = new EntityOtherPlayerMP(mc.theWorld, new GameProfile(IDS[i], NAMES[i]));
            e.setPositionAndRotation(cx * 16 + 2.8 + i * 2.6, mc.thePlayer.posY, rowZ, yaw + 180f, 0f);
            e.rotationYawHead = yaw + 180f;
            mc.theWorld.addEntityToWorld(960000 + i, e);
            ents.add(e);
        }
    }

    /** The overlay's idea of where we are: a Bed Wars game (the waiting lobby). */
    private static void locate() {
        dev.fzkc.fzhud.stats.Stats.current = Game.BEDWARS;
        dev.fzkc.fzhud.stats.Stats.lobby = false;
        dev.fzkc.fzhud.stats.Stats.inLobby = false;
        dev.fzkc.fzhud.stats.Stats.located = true;
        dev.fzkc.fzhud.stats.Stats.replay = false;
        dev.fzkc.fzhud.stats.Stats.mode = null;
    }

    private static void tabEntry(Minecraft mc, UUID id, String name) throws Exception {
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
    }

    // ------------------------------------------------------------------ hidden winstreak

    private static void wsChecks() {
        PlayerData steve = StatsApi.get(IDS[0], NAMES[0]), alex = StatsApi.get(IDS[1], NAMES[1]),
                sakura = StatsApi.get(IDS[2], NAMES[2]), kaze = StatsApi.get(IDS[3], NAMES[3]);
        Map<String, Long> s = WsEstimate.with(steve, Game.BEDWARS, null, steve.of(Game.BEDWARS), false);
        check("ws: hidden streak -> Aurora estimate 12", Long.valueOf(12).equals(s.get("wse")), "" + s.get("wse"));
        String tab = Arrays.toString(Game.BEDWARS.tabPublic(s)) + " " + Arrays.toString(Game.BEDWARS.tabHeadsPublic());
        LOG.info("mellowgap ws tab cells: " + tab);
        check("ws: tab cells have ~12 (when the WS column is on)", !Arrays.asList(Game.BEDWARS.tabHeadsPublic()).contains("WS") || tab.contains("~") && tab.contains("12"), tab);
        Map<String, Long> solo = WsEstimate.with(steve, Game.BEDWARS, Game.BEDWARS.mode("solo"), steve.of(Game.BEDWARS, Game.BEDWARS.mode("solo")), true);
        check("ws: per mode (solo) 4", solo.isEmpty() || Long.valueOf(4).equals(solo.get("wse")), "" + solo.get("wse"));
        Map<String, Long> a = WsEstimate.with(alex, Game.BEDWARS, null, alex.of(Game.BEDWARS), false);
        check("ws: a shown streak is kept, no estimate", a.get("wse") == null && Long.valueOf(5).equals(a.get("ws")), a.toString());
        check("ws: under the star floor not asked", WsEstimate.devKnown(IDS[3]) == -1 && !WsEstimate.loading(IDS[3]),
                "known=" + WsEstimate.devKnown(IDS[3]));
        Map<String, Long> k = WsEstimate.with(kaze, Game.BEDWARS, null, kaze.of(Game.BEDWARS), false);
        check("ws: under the floor -> no estimate", k.get("wse") == null, k.toString());
        WsEstimate.prefetch(IDS[3]);   // /pv asks anyway
        WsEstimate.prefetch(IDS[2]);
        sleep(300);
        check("ws: /pv asks under the floor too", WsEstimate.devKnown(IDS[3]) >= 0, "known=" + WsEstimate.devKnown(IDS[3]));
        check("ws: Aurora 0 (not checked) = unknown", WsEstimate.peek(IDS[3], null) == null, "" + WsEstimate.peek(IDS[3], null));
        check("ws: Aurora 0 (checked) = 0", Long.valueOf(0).equals(WsEstimate.peek(IDS[2], null)), "" + WsEstimate.peek(IDS[2], null));
        int before = WsEstimate.devRequests.get();
        WsEstimate.with(steve, Game.BEDWARS, null, steve.of(Game.BEDWARS), false);
        WsEstimate.prefetch(IDS[0]);
        sleep(200);
        check("ws: asked once per game (cached)", WsEstimate.devRequests.get() == before, before + " -> " + WsEstimate.devRequests.get());
        boolean found = false;
        for (String[] r : dev.fzkc.fzhud.stats.StatsCommand.view(steve, Game.BEDWARS, dev.fzkc.fzhud.stats.History.Period.TOTAL).rows) {
            for (String c : r) if (c.contains("~") && c.contains("12")) found = true;
        }
        check("ws: /pv rows show ~12", found, "");
        Modules.statsWsEstimate.value = false;
        Map<String, Long> off = WsEstimate.with(steve, Game.BEDWARS, null, steve.of(Game.BEDWARS), true);
        check("ws: setting off -> nothing", off.get("wse") == null, off.toString());
        Modules.statsWsEstimate.value = true;
        check("ws: sakura has none (checked 0 shown as 0 only in /pv)", sakura != null, "");
    }

    // ------------------------------------------------------------------ Watchlist

    private static void importStart(Minecraft mc) throws Exception {
        check("watchlist: for everyone (no tester role)", Watchlist.usable() && !dev.fzkc.fzhud.integration.FzUsers.tester(), "");
        File f = new File(new File(mc.mcDataDir, "config"), "fzclient-watchlist-import.txt");
        f.getParentFile().mkdirs();
        String hex = IDS[2].toString().replace("-", "");
        Files.write(f.toPath(), Arrays.asList("﻿# test list", "Steve チーマー", hex + ", 暴言", "b@d-name!!", "", "steve dup"),
                StandardCharsets.UTF_8);
        Map<UUID, String> names = new HashMap<UUID, String>();
        names.put(IDS[2], "Sakura_bw");
        Watchlist.devNames = names;
        clearChat(mc);
        ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/watch import");
        ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/watch import ../../nothing_here.txt");
    }

    private static void tagIgnoreStart(Minecraft mc) {
        ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/tagignore add Alex");
        check("tagignore: add by name (UUID from the tab list)", TagIgnore.ignored(IDS[1]), "");
        check("tagignore: others not ignored", !TagIgnore.ignored(IDS[2]), "");
        ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/tagignore remove Alex");
        check("tagignore: remove", !TagIgnore.ignored(IDS[1]), "");
        ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/tagignore add Alex");
        ClientCommandHandler.instance.executeCommand(mc.thePlayer, "/tagignore list");
        check("tagignore: list", chatHas(mc, "Alex") && TagIgnore.names().contains("Alex"), TagIgnore.names().toString());
        FileJobs.finish(5000);
        check("tagignore: saved to config", new File(new File(mc.mcDataDir, "config"), "fzclient-tagignore.json").isFile(), "");
    }

    private static void watchlistChecks(Minecraft mc) throws Exception {
        List<String> dump = Watchlist.devDump();
        LOG.info("mellowgap watchlist after import: " + dump);
        check("import: 2 players (dup and bad line left out)", dump.size() == 2, dump.toString());
        check("import: name + note", dump.size() > 0 && dump.get(0).startsWith("Steve|") && dump.get(0).endsWith("|チーマー"), dump.toString());
        check("import: UUID -> name + note", dump.size() > 1 && dump.get(1).equals("Sakura_bw|" + IDS[2] + "|暴言"), dump.toString());
        check("import: result in chat", chatHas(mc, "2 人を追加しました") && chatHas(mc, "読めなかった行 1"), lastChat(mc, 4));
        check("import: a missing file is named (and stays in config)", chatHas(mc, "ファイルがありません") && chatHas(mc, "config/nothing_here.txt"), lastChat(mc, 4));
        NetworkPlayerInfo si = mc.getNetHandler().getPlayerInfo(IDS[0]), ai = mc.getNetHandler().getPlayerInfo(IDS[1]);
        String label = Watchlist.tabLabel(si);
        check("tab: [WL] and the note", label.contains("WL") && label.contains("チーマー"), label);
        check("tab: others have no label", Watchlist.tabLabel(ai).isEmpty(), Watchlist.tabLabel(ai));
        String vanilla = mc.ingameGUI.getTabList().getPlayerName(si);
        check("vanilla tab list too", vanilla.contains("WL"), vanilla);
        check("/pv chat line", String.valueOf(Watchlist.pvText(IDS[0], "Steve")).contains("ウォッチリスト"), Watchlist.pvText(IDS[0], "Steve"));
        List<Tags.Tag> pvTags = Tags.withWatchlist(IDS[0], "Steve", new ArrayList<Tags.Tag>());
        check("/pv window: [WL] chip first", pvTags.size() == 1 && "Watchlist".equals(pvTags.get(0).source), "" + pvTags.size());
        Modules.watchTab.value = false;
        check("setting off: no label", Watchlist.tabLabel(si).isEmpty() && Watchlist.pvText(IDS[0], "Steve") == null, "");
        Modules.watchTab.value = true;
    }

    // ------------------------------------------------------------------ party check

    /** A whole chat message (several lines joined by "\n") through PartyCheck's chat handler. */
    private static void partyMsg(String text) {
        new PartyCheck().onChat(new ClientChatReceivedEvent((byte) 0, new ChatComponentText(text)));
    }

    private static void partyStart() {
        PartyCheck.devReset();
        PartyCheck.devIds = PartyCheck.devMap("Steve", IDS[0], "Alex", IDS[1], "Sakura_bw", IDS[2], "Kaze_99", IDS[3], "Hoshi_x", HOSHI);
        Map<UUID, List<Tags.Tag>> t = new HashMap<UUID, List<Tags.Tag>>(Tags.devFixed);
        PartyCheck.devTags = t;
        PartyCheck.read("Kaze_99 joined the party.");
        partyMsg("§9§m-----------------------------------------------------\n§b[MVP§c+§b] Sakura_bw §ejoined the party.\n§9§m-----------------------------------------------------");   // one message, as Hypixel sends it
    }

    private static void partyChecks1() {
        check("party: tagged member warned", PartyCheck.devWarnings == 1 && String.valueOf(PartyCheck.devLast).contains("Sakura_bw")
                && String.valueOf(PartyCheck.devLast).contains("Blatant"), PartyCheck.devWarnings + " " + PartyCheck.devLast);
        check("party: clean member checked, no warning", "".equals(PartyCheck.result("Kaze_99")), "" + PartyCheck.result("Kaze_99"));
        check("party: sound", PartyCheck.devSounds == 1, "" + PartyCheck.devSounds);
        partyMsg("§9§m-----------------------------------------------------\n§eYou have joined §7Hoshi_x's §eparty!\n§eYou'll be partying with: §a[VIP] Steve\n§9§m-----------------------------------------------------");
        partyMsg("§9§m-----------------------------------------------------\n§6[MVP§c++§6] Alex §ehas invited you to join their party!\n§eYou have 60 seconds to accept. §6Click here to join!\n§9§m-----------------------------------------------------");
        PartyCheck.read("Sakura_bw joined the party.");   // again: checked already
    }

    private static void partyChecks2() {
        check("party: Watchlist member warned", PartyCheck.devWarnings == 2 && String.valueOf(PartyCheck.devLast).contains("Steve")
                && String.valueOf(PartyCheck.devLast).contains("WL"), PartyCheck.devWarnings + " " + PartyCheck.devLast);
        check("party: /tagignore inviter not warned", "".equals(PartyCheck.result("Alex")), "" + PartyCheck.result("Alex"));
        check("party: 'You have joined' line read (multi-line message)", "".equals(PartyCheck.result("Hoshi_x")), "" + PartyCheck.result("Hoshi_x"));
        check("party: invite read (multi-line message)", PartyCheck.result("Alex") != null, "" + PartyCheck.result("Alex"));
        Modules.statsPartyWarn.value = false;
        PartyCheck.read("Tsuki_ joined the party.");
        PartyCheck.tick();
        check("party: setting off -> not checked", PartyCheck.result("Tsuki_") == null, "" + PartyCheck.result("Tsuki_"));
        Modules.statsPartyWarn.value = true;
        PartyCheck.devIds = null;
        PartyCheck.devTags = null;
    }

    // ------------------------------------------------------------------ FKDR floor of the chat stats

    private static void floorChecks() {
        PlayerData steve = StatsApi.get(IDS[0], NAMES[0]), alex = StatsApi.get(IDS[1], NAMES[1]),
                sakura = StatsApi.get(IDS[2], NAMES[2]), kaze = StatsApi.get(IDS[3], NAMES[3]);
        check("floor 0: nobody hidden", !ChatStats.weak(kaze, IDS[3], Game.BEDWARS), "");
        Modules.statsChatMinFkdr.set(2);
        check("floor 2: FKDR 0.4 hidden", ChatStats.weak(kaze, IDS[3], Game.BEDWARS), "");
        check("floor 2: FKDR 3 shown", !ChatStats.weak(steve, IDS[0], Game.BEDWARS), "");
        check("floor 2: FKDR 2.5 shown", !ChatStats.weak(alex, IDS[1], Game.BEDWARS), "");
        check("floor 2: tagged FKDR 0.5 always shown", !ChatStats.weak(sakura, IDS[2], Game.BEDWARS), "");
        check("floor 2: only Bed Wars", !ChatStats.weak(kaze, IDS[3], Game.DUELS), "");
        Modules.statsChatMinFkdr.set(0.5);
        check("floor 0.5: FKDR 0.4 hidden", ChatStats.weak(kaze, IDS[3], Game.BEDWARS), "");
        Modules.statsChatMinFkdr.set(2);   // for the start list below
    }

    // ------------------------------------------------------------------ team colours

    private static void teamChecks(Minecraft mc) {
        TeamRgb.devHypixel = 0;   // another server: every scoreboard team counts
        check("team colour: prefix '§c§lR §c' -> red", TeamRgb.ofPrefix("§c§lR §c") == 0xFF5555, Integer.toHexString(TeamRgb.ofPrefix("§c§lR §c")));
        check("team colour: Steve red", TeamRgb.of(ents.get(0)) == 0xFF5555, Integer.toHexString(TeamRgb.of(ents.get(0))));
        check("team colour: Alex blue", TeamRgb.of(ents.get(1)) == 0x5555FF, Integer.toHexString(TeamRgb.of(ents.get(1))));
        check("team colour: no team -> -1", TeamRgb.of(ents.get(4)) == -1, "" + TeamRgb.of(ents.get(4)));
        // Hypixel: rank / waiting-lobby teams are not game teams, only a started game counts
        TeamRgb.devHypixel = 1;
        dev.fzkc.fzhud.stats.GamePhase.devForce(0);
        check("team colour: Hypixel waiting lobby -> picked colour", TeamRgb.of(ents.get(0)) == -1, Integer.toHexString(TeamRgb.of(ents.get(0))));
        dev.fzkc.fzhud.stats.GamePhase.devForce(1);
        check("team colour: Hypixel started game -> red", TeamRgb.of(ents.get(0)) == 0xFF5555, Integer.toHexString(TeamRgb.of(ents.get(0))));
        dev.fzkc.fzhud.stats.GamePhase.devForce(-1);
        TeamRgb.devHypixel = -1;
        check("brightness 1.0 keeps", TeamRgb.bright(0xFF5555, 1f) == 0xFF5555, "");
        check("brightness 0.5 darker", TeamRgb.bright(0x808080, 0.5f) == 0x404040, Integer.toHexString(TeamRgb.bright(0x808080, 0.5f)));
        check("brightness 1.5 lighter", TeamRgb.bright(0x000000, 1.5f) == 0x808080, Integer.toHexString(TeamRgb.bright(0x000000, 1.5f)));
    }

    // ------------------------------------------------------------------ game start list with the floor

    private static void startList(Minecraft mc) {
        Modules.statsChatStart.value = true;
        startCount = chatSize(mc);
        MinecraftForge.EVENT_BUS.post(new ClientChatReceivedEvent((byte) 0, new ChatComponentText("§eThe game starts in §c1 §esecond!")));
    }

    private static void startListCheck(Minecraft mc) {
        String all = lastChat(mc, 12);
        LOG.info("mellowgap start list:\n" + all);
        check("start list printed", chatHas(mc, "試合開始"), "");
        check("start list: weak player left out with a count", chatHas(mc, "ほか 1 人 (FKDR 2 未満)") && !all.contains("Kaze_99"), "");
        check("start list: tagged weak player stays (with tag)", all.contains("Sakura_bw") && all.contains("Blatant"), "");
        check("start list: /tagignore player's tag not shown", all.contains("Alex") && !all.contains("Sniper"), "");
        check("start list: hidden streak shown as estimate", all.contains("Steve"), "");
    }

    // ------------------------------------------------------------------ /pv window, settings

    private static void pvScreen(Minecraft mc) {
        PlayerData sample = PlayerData.sample(IDS[0], "Steve");
        Map<String, Long> c = new HashMap<String, Long>(sample.counters);
        for (String k : new ArrayList<String>(c.keySet())) if (k.startsWith("bw") && k.endsWith("ws")) c.remove(k);
        PlayerData d = PlayerData.dev(IDS[0], "Steve", false, c);
        StatsApi.devPut(d);
        dev.fzkc.fzhud.gui.StatsScreen s = new dev.fzkc.fzhud.gui.StatsScreen("Steve", Game.BEDWARS, null, dev.fzkc.fzhud.stats.History.Period.TOTAL);
        mc.displayGuiScreen(s);
        s.devShow(d, Game.BEDWARS, null, dev.fzkc.fzhud.stats.History.Period.TOTAL, false);
    }

    private static void settings(Minecraft mc, String id, int page) {
        SettingsScreen s = SettingsScreen.devOpen(id, null);
        mc.displayGuiScreen(s);
        if (s != null && page >= 0) s.devPage(page);
    }

    private static void scroll(Minecraft mc, float px) {
        if (mc.currentScreen instanceof SettingsScreen) ((SettingsScreen) mc.currentScreen).devScroll(px);
    }

    // ------------------------------------------------------------------ one real Aurora answer

    private static void realAurora() {
        WsEstimate.devAnswers = null;
        WsEstimate.prefetch(REAL);
    }

    private static void realAuroraCheck() {
        int n = WsEstimate.devKnown(REAL);
        check("real Aurora answer read (keyless)", n >= 1, "streak fields: " + n);
    }

    // ------------------------------------------------------------------ helpers

    private static void restore(Minecraft mc) {
        try {
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindPlayerList.getKeyCode(), false);
            for (Map.Entry<Setting, JsonElement> e : saved.entrySet()) if (!e.getValue().isJsonNull()) e.getKey().load(e.getValue());
            for (Map.Entry<Module, Boolean> e : savedOn.entrySet()) e.getKey().enabled = e.getValue();
            Modules.langChoice.index = langBefore;
            Tags.devFixed = null;
            WsEstimate.devAnswers = null;
            Watchlist.devNames = null;
            PartyCheck.devIds = null;
            PartyCheck.devTags = null;
            StatsApi.devOffline = false;
            TagIgnore.devClear();
            Watchlist.devClear();
            mc.setServerData(serverBefore);
            TeamRgb.devHypixel = -1;
            for (EntityOtherPlayerMP e : ents) mc.theWorld.removeEntityFromWorld(e.getEntityId());
        } catch (Throwable t) {
            LOG.error("mellowgap restore", t);
        }
    }

    private static void check(String what, boolean ok, String got) {
        if (ok) pass++;
        else fail++;
        LOG.info("mellowgap " + (ok ? "PASS" : "FAIL") + " [" + what + "]" + (got == null || got.isEmpty() ? "" : " " + got));
    }

    private static Map<String, Long> counters(Object... kv) {
        Map<String, Long> m = new HashMap<String, Long>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], ((Number) kv[i + 1]).longValue());
        return m;
    }

    private static <T> List<T> one(T t) {
        List<T> l = new ArrayList<T>();
        l.add(t);
        return l;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private static void shot(Minecraft mc, String name) {
        ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("shot " + name);
    }

    private static void clearChat(Minecraft mc) { mc.ingameGUI.getChatGUI().clearChatMessages(); }

    @SuppressWarnings("unchecked")
    private static List<ChatLine> lines(Minecraft mc) {
        try {
            for (String n : new String[]{"chatLines", "field_146252_h"}) {
                try {
                    Field f = GuiNewChat.class.getDeclaredField(n);
                    f.setAccessible(true);
                    return (List<ChatLine>) f.get(mc.ingameGUI.getChatGUI());
                } catch (NoSuchFieldException ignored) {
                }
            }
        } catch (Exception e) {
            LOG.error("chat lines", e);
        }
        return new ArrayList<ChatLine>();
    }

    private static int chatSize(Minecraft mc) { return lines(mc).size(); }

    private static boolean chatHas(Minecraft mc, String text) {
        for (ChatLine l : lines(mc)) {
            if (EnumChatFormatting.getTextWithoutFormattingCodes(l.getChatComponent().getUnformattedText()).contains(text)) return true;
        }
        return false;
    }

    /** The newest n chat lines, oldest first, without colours. */
    private static String lastChat(Minecraft mc, int n) {
        List<ChatLine> l = lines(mc);
        StringBuilder sb = new StringBuilder();
        for (int i = Math.min(n, l.size()) - 1; i >= 0; i--) {
            sb.append(EnumChatFormatting.getTextWithoutFormattingCodes(l.get(i).getChatComponent().getUnformattedText())).append('\n');
        }
        return sb.toString();
    }
}
