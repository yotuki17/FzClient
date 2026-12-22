package dev.fzkc.fzhud.util;

import com.google.gson.JsonElement;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.chat.KnownNames;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.stats.ChatStats;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.PartyCallout;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.Stats;
import dev.fzkc.fzhud.stats.StatsApi;
import dev.fzkc.fzhud.stats.TagIgnore;
import dev.fzkc.fzhud.stats.Tags;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S38PacketPlayerListItem;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * -Dfzclient.uitest=pcallout: the Party Callout at made-up Bed Wars starts (fake tab list, teams, stats and tags,
 * nothing fetched, nothing sent: the "/pc" lines are caught by PartyCallout.devSend). One case every 35 ticks:
 * the tab list is set up, "Protect your bed..." starts the game start list, and the caught lines are checked.
 * PASS/FAIL lines and "pcallout done: N PASS, M FAIL" in the log.
 */
final class PartyCalloutTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final int FIRST = 40, STEP = 35;
    private static int pass, fail;
    private static final Map<Setting, JsonElement> saved = new IdentityHashMap<Setting, JsonElement>();
    private static final Map<Module, Boolean> savedOn = new IdentityHashMap<Module, Boolean>();
    private static int langBefore;
    private static net.minecraft.client.multiplayer.ServerData serverBefore;
    private static final List<String> sent = Collections.synchronizedList(new ArrayList<String>());
    /** Every line caught in the whole run: never more than one team named in one. */
    private static final List<String> allSent = Collections.synchronizedList(new ArrayList<String>());

    private static final Map<String, UUID> inTab = new LinkedHashMap<String, UUID>();
    private static final Map<String, UUID> ids = new HashMap<String, UUID>();
    private static Map<UUID, List<Tags.Tag>> tags = new HashMap<UUID, List<Tags.Tag>>();
    private static Game game = Game.BEDWARS;
    private static boolean done;

    private static final String RED = "§c§lR §c", BLUE = "§9§lB §9", GREEN = "§a§lG §a", YELLOW = "§e§lY §e", AQUA = "§b§lA §b";
    /** Your party member, on your own (red) team in every case. */
    private static final String MATE = "Red_Mate";

    /** One made-up start: the players (name, team, FKDR or NaN = no stats, tagged), the expected lines. */
    private static final class Case {
        final String name;
        final List<Object[]> players = new ArrayList<Object[]>();
        List<String> party = Arrays.asList(MATE);
        List<String> expect = new ArrayList<String>();
        Runnable before, check;
        boolean newGame = true;

        Case(String name) {
            this.name = name;
        }

        Case p(String n, String team, double fkdr) {
            players.add(new Object[]{n, team, fkdr, false});
            return this;
        }

        Case tag(String n, String team, double fkdr) {
            players.add(new Object[]{n, team, fkdr, true});
            return this;
        }

        Case expect(String... lines) {
            expect = Arrays.asList(lines);
            return this;
        }
    }

    private static final List<Case> CASES = new ArrayList<Case>();

    static {
        CASES.add(new Case("A cheating beats sweat").p("aBlue1", BLUE, 7.0).p("aBlue2", BLUE, 0.5)
                .tag("aGrn1", GREEN, 0.8).p("aGrn2", GREEN, 0.5).expect("/pc Green is cheating"));
        final Case b = new Case("B /tagignore tag does not count").p("bBlue1", BLUE, 7.0).tag("bGrn1", GREEN, 0.8).p("bGrn2", GREEN, 0.5)
                .expect("/pc Blue is sweat");
        b.before = () -> ClientCommandHandler.instance.executeCommand(Minecraft.getMinecraft().thePlayer, "/tagignore add bGrn1");
        CASES.add(b);
        CASES.add(new Case("C most tagged players wins").tag("cYel1", YELLOW, 0.5).tag("cYel2", YELLOW, 0.5)
                .tag("cGrn1", GREEN, 9.0).p("cGrn2", GREEN, 1.0).expect("/pc Yellow is cheating"));
        CASES.add(new Case("D tagged tie: highest FKDR").tag("dBlue1", BLUE, 1.0).p("dBlue2", BLUE, 0.5)
                .tag("dGrn1", GREEN, 3.0).p("dGrn2", GREEN, 0.5).expect("/pc Green is cheating"));
        CASES.add(new Case("E sweat beats watch, highest FKDR").p("eBlue1", BLUE, 5.5).p("eGrn1", GREEN, 8.0)
                .p("eYel1", YELLOW, 3.0).p("eAqu1", AQUA, 0.4).expect("/pc Green is sweat"));
        CASES.add(new Case("F sweat tie: TEAMS order").p("fBlue1", BLUE, 6.0).p("fGrn1", GREEN, 6.0).expect("/pc Blue is sweat"));
        CASES.add(new Case("G watch: highest FKDR team").p("gBlue1", BLUE, 2.5).p("gBlue2", BLUE, 0.3).p("gGrn1", GREEN, 3.5)
                .p("gYel1", YELLOW, 0.5).expect("/pc Green"));
        CASES.add(new Case("H Free: everyone <= 1").p("hBlue1", BLUE, 1.0).p("hBlue2", BLUE, 0.2).p("hGrn1", GREEN, 0.9)
                .p("hYel1", YELLOW, 0.4).expect("/pc Free"));
        final Case i = new Case("I in between: nothing").p("iBlue1", BLUE, 1.5).p("iGrn1", GREEN, 0.9).p("iYel1", YELLOW, 0.4);
        i.check = () -> check("I why = middle", PartyCallout.devWhy.startsWith("middle"), PartyCallout.devWhy);
        CASES.add(i);
        CASES.add(new Case("J own team skipped").tag("jRed1", RED, 9.0).p("jBlue1", BLUE, 0.5).p("jGrn1", GREEN, 0.7)
                .p("jYel1", YELLOW, 0.2).expect("/pc Free"));
        final Case k = new Case("K many without stats: nothing").p("kBlue1", BLUE, 0.5).p("kBlue2", BLUE, Double.NaN)
                .p("kGrn1", GREEN, 0.5).p("kGrn2", GREEN, Double.NaN).p("kYel1", YELLOW, 0.5).p("kYel2", YELLOW, Double.NaN)
                .p("kAqu1", AQUA, 0.5).p("kAqu2", AQUA, 0.5);
        k.check = () -> check("K why = not enough stats", PartyCallout.devWhy.startsWith("not enough stats"), PartyCallout.devWhy);
        CASES.add(k);
        CASES.add(new Case("L one without stats: still Free").p("lBlue1", BLUE, 0.5).p("lBlue2", BLUE, Double.NaN)
                .p("lGrn1", GREEN, 0.5).p("lGrn2", GREEN, 0.6).p("lYel1", YELLOW, 0.5).p("lYel2", YELLOW, 0.7)
                .p("lAqu1", AQUA, 0.5).p("lAqu2", AQUA, 0.5).expect("/pc Free"));
        final Case m = new Case("M not in a party: nothing").p("mBlue1", BLUE, 9.0);
        m.party = new ArrayList<String>();
        CASES.add(m);
        final Case n = new Case("N stale party (nobody here): nothing").p("nBlue1", BLUE, 9.0);
        n.party = Arrays.asList("Gone_Guy");
        CASES.add(n);
        final Case o = new Case("O party member on an enemy team skipped").p("Blue_Pal", BLUE, 9.0).p("oBlue1", BLUE, 0.5)
                .p("oGrn1", GREEN, 0.5).p("oYel1", YELLOW, 0.5).expect("/pc Free");
        o.party = Arrays.asList(MATE, "Blue_Pal");
        CASES.add(o);
        final Case off = new Case("P module off: nothing").p("pBlue1", BLUE, 9.0);
        off.before = () -> Modules.partyCallout.enabled = false;
        off.check = () -> Modules.partyCallout.enabled = true;
        CASES.add(off);
        final Case duels = new Case("Q not Bed Wars: nothing").p("qBlue1", BLUE, 9.0);
        duels.before = () -> game = Game.DUELS;
        duels.check = () -> game = Game.BEDWARS;
        CASES.add(duels);
        CASES.add(new Case("R first game of two").p("rBlue1", BLUE, 2.5).expect("/pc Blue"));
        // the same game again (the start list made once more, a strong late player): the callout is not sent twice
        final Case again = new Case("S once per game").p("rBlue1", BLUE, 2.5).p("sGrn1", GREEN, 9.0);
        again.newGame = false;
        CASES.add(again);
        final Case listOff = new Case("T start list off: still sent").p("tBlue1", BLUE, 6.0).p("tGrn1", GREEN, 0.5)
                .expect("/pc Blue is sweat");
        listOff.before = () -> Modules.statsChatStart.value = false;
        listOff.check = () -> {
            check("T no start list printed", headCount(Minecraft.getMinecraft()) == 0, "" + headCount(Minecraft.getMinecraft()));
            Modules.statsChatStart.value = true;
        };
        CASES.add(listOff);
        final Case tpl = new Case("U own message").p("uBlue1", BLUE, 6.0).expect("/pc Blue sweaty!!");
        tpl.before = () -> Modules.pcSweatText.value = "{team} sweaty!!";
        CASES.add(tpl);
        final Case empty = new Case("V empty Free message: nothing").p("vBlue1", BLUE, 0.5);
        empty.before = () -> Modules.pcFreeText.value = "";
        CASES.add(empty);
        // a party member under a nick, met as an opponent in the last game: "party" in the tab list, not "again"
        final Case nick = new Case("W party member under a nick").p("wBlue1", BLUE, 6.0).p("wNicky", BLUE, Double.NaN);   // (no callout: the list waits for the real UUID, and the network is off here)
        nick.party = Arrays.asList(MATE, "Real_Pal");
        nick.before = () -> {
            Modules.partyCallout.enabled = false;
            dev.fzkc.fzhud.stats.Encounters.devLast("nick:wnicky", ids.get("wBlue1").toString());
            label("W unknown nick", "wNicky", "again");
            dev.fzkc.fzhud.stats.Denick.devResolve("wNicky", "Someone", "party");
            label("W nick of someone else", "wNicky", "again");
            check("W someone else not left out of the tag alert", !dev.fzkc.fzhud.stats.TagAlert.devParty().contains("wnicky"), "");
            dev.fzkc.fzhud.stats.Denick.devResolve("wNicky", "real_pal", "party");
            label("W nick of a party member", "wNicky", "party");
            check("W party member left out of the tag alert", dev.fzkc.fzhud.stats.TagAlert.devParty().contains("wnicky"), "");
            label("W other opponent", "wBlue1", "again");
            label("W party member with the real name", MATE, "party");
        };
        nick.check = () -> {
            dev.fzkc.fzhud.stats.Encounters.devLast();
            Modules.partyCallout.enabled = true;
        };
        CASES.add(nick);
    }

    static void tick(Minecraft mc, int w) {
        if (done) return;
        try {
            step(mc, w);
        } catch (Throwable t) {
            LOG.error("pcallout FAIL (exception)", t);
            fail++;
            finish(mc);
        }
    }

    private static void step(Minecraft mc, int w) throws Exception {
        if (w >= 30) locate();
        if (w == 30) setup(mc);
        if (w < FIRST) return;
        int c = (w - FIRST) / STEP, t = (w - FIRST) % STEP;
        if (c >= CASES.size()) {
            if (t == 0) {
                // never more than one team in one line, over the whole run
                boolean one = true;
                for (String s : allSent) {
                    int teams = 0;
                    for (String word : new String[]{"Red", "Blue", "Green", "Yellow", "Aqua", "White", "Pink", "Gray"}) if (s.contains(word)) teams++;
                    if (teams > 1) one = false;
                }
                check("only one team named in every line", one, allSent.toString());
                finish(mc);
            }
            return;
        }
        Case k = CASES.get(c);
        if (t == 0) {
            clearTab(mc);
            mc.ingameGUI.getChatGUI().clearChatMessages();
            sent.clear();
            tags = new HashMap<UUID, List<Tags.Tag>>();
            add(mc, MATE, RED);
            put(MATE, 12.0);
            for (Object[] p : k.players) {
                String n = (String) p[0];
                add(mc, n, (String) p[1]);
                double f = (Double) p[2];
                if (!Double.isNaN(f)) put(n, f);
                if ((Boolean) p[3]) tags.put(ids.get(n), one(Tags.devTag("Dev", "§8[§4BC§8]", "§4§lBlatant§r §7(test)")));
            }
            Tags.devFixed = tags;
            team(mc, mc.thePlayer.getName(), RED);
            KnownNames.setParty(k.party);
            if (k.before != null) k.before.run();
        }
        if (t == 1) {
            if (k.newGame) PartyCallout.devNewGame();
            ChatStats.devNewGame();
            MinecraftForge.EVENT_BUS.post(new ClientChatReceivedEvent((byte) 0, new ChatComponentText("§f§lProtect your bed and destroy the enemy beds.")));
        }
        if (t == STEP - 2) {
            List<String> got = new ArrayList<String>(sent);
            check(k.name, got.equals(k.expect), "got " + got + ", expected " + k.expect + (PartyCallout.devWhy.isEmpty() ? "" : ", why: " + PartyCallout.devWhy));
            if (k.check != null) k.check.run();
        }
    }

    private static void label(String what, String name, String want) {
        String got = dev.fzkc.fzhud.stats.Encounters.label(Minecraft.getMinecraft().getNetHandler().getPlayerInfo(name)).replaceAll("\u00a7.", "").trim();
        check(what, got.equals(want), "got " + got + ", expected " + want);
    }

    // ------------------------------------------------------------------ setup

    private static void setup(Minecraft mc) {
        for (Module m : new Module[]{Modules.stats, Modules.watchlist, Modules.partyCallout}) {
            savedOn.put(m, m.enabled);
            for (Setting s : m.settings) saved.put(s, s.save());
            for (Setting s : m.settings) s.reset();
            m.enabled = true;
        }
        Modules.watchlist.enabled = false;   // the user's real Watchlist must not count here
        langBefore = Modules.langChoice.index;
        Modules.langChoice.index = 0;
        Modules.statsChatStart.value = true;
        Modules.statsWsEstimate.value = false;   // no Aurora requests for made-up players
        Modules.statsChatMinFkdr.set(0);
        Modules.pcDelay.set(0);
        StatsApi.devOffline = true;   // nothing fetched: the players without made-up stats fail at once
        serverBefore = mc.getCurrentServerData();
        mc.setServerData(new net.minecraft.client.multiplayer.ServerData("Hypixel", "mc.hypixel.net", false));
        TagIgnore.devClear();
        Tags.devFixed = tags;
        PartyCallout.devSend = s -> {
            sent.add(s);
            allSent.add(s);
            LOG.info("pcallout caught: " + s);
        };
        int i = 0;
        List<String> names = new ArrayList<String>();
        names.add(MATE);
        for (Case k : CASES) for (Object[] p : k.players) names.add((String) p[0]);
        for (String n : names) {
            if (ids.containsKey(n)) continue;
            ids.put(n, new UUID((n.equals("wNicky") ? 0x7063000000001000L : 0x7063000000004000L) | ((long) i << 16), 0x8000000000000000L | i));   // version 1 = a nick
            i++;
        }
    }

    /** Made-up Bed Wars stats with this FKDR. */
    private static void put(String name, double fkdr) {
        Map<String, Long> c = new HashMap<String, Long>();
        c.put("bw.star", 100L);
        c.put("bw.fk", Math.round(fkdr * 100));
        c.put("bw.fd", 100L);
        c.put("bw.w", 60L);
        c.put("bw.l", 40L);
        StatsApi.devPut(PlayerData.dev(ids.get(name), name, false, c));
    }

    private static void locate() {
        Stats.current = game;
        Stats.lobby = false;
        Stats.inLobby = false;
        Stats.located = true;
        Stats.replay = false;
        Stats.mode = null;
    }

    private static void finish(Minecraft mc) {
        done = true;
        try {
            clearTab(mc);
            mc.theWorld.getScoreboard().removePlayerFromTeams(mc.thePlayer.getName());
            for (Map.Entry<Setting, JsonElement> e : saved.entrySet()) if (!e.getValue().isJsonNull()) e.getKey().load(e.getValue());
            for (Map.Entry<Module, Boolean> e : savedOn.entrySet()) e.getKey().enabled = e.getValue();
            Modules.langChoice.index = langBefore;
            PartyCallout.devSend = null;
            PartyCallout.devNewGame();
            Tags.devFixed = null;
            StatsApi.devOffline = false;
            TagIgnore.devClear();
            KnownNames.setParty(new ArrayList<String>());
            mc.setServerData(serverBefore);
        } catch (Throwable t) {
            LOG.error("pcallout restore", t);
        }
        LOG.info("pcallout done: " + pass + " PASS, " + fail + " FAIL");
        mc.shutdown();
    }

    // ------------------------------------------------------------------ tab list and teams (as in StartListTest)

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
        team(mc, name, prefix);
    }

    private static void clearTab(Minecraft mc) throws Exception {
        for (String n : new ArrayList<String>(inTab.keySet())) {
            UUID id = inTab.remove(n);
            PacketBuffer buf = new PacketBuffer(Unpooled.buffer());
            buf.writeVarIntToBuffer(4);   // REMOVE_PLAYER
            buf.writeVarIntToBuffer(1);
            buf.writeUuid(id);
            S38PacketPlayerListItem pkt = new S38PacketPlayerListItem();
            pkt.readPacketData(buf);
            mc.getNetHandler().handlePlayerListItem(pkt);
            mc.theWorld.getScoreboard().removePlayerFromTeams(n);
        }
    }

    private static void team(Minecraft mc, String name, String prefix) {
        Scoreboard sb = mc.theWorld.getScoreboard();
        String tn = "pc" + Integer.toHexString(prefix.hashCode());
        ScorePlayerTeam t = sb.getTeam(tn) != null ? sb.getTeam(tn) : sb.createTeam(tn);
        t.setNamePrefix(prefix);
        sb.addPlayerToTeam(name, tn);
    }

    // ------------------------------------------------------------------ helpers

    private static void check(String what, boolean ok, String got) {
        if (ok) pass++;
        else fail++;
        LOG.info("pcallout " + (ok ? "PASS" : "FAIL") + " [" + what + "]" + (got == null || got.isEmpty() ? "" : " " + got));
    }

    private static <T> List<T> one(T t) {
        List<T> l = new ArrayList<T>();
        l.add(t);
        return l;
    }

    @SuppressWarnings("unchecked")
    private static int headCount(Minecraft mc) {
        List<ChatLine> l = new ArrayList<ChatLine>();
        for (String n : new String[]{"chatLines", "field_146252_h"}) {
            try {
                Field f = GuiNewChat.class.getDeclaredField(n);
                f.setAccessible(true);
                l = (List<ChatLine>) f.get(mc.ingameGUI.getChatGUI());
                break;
            } catch (Exception ignored) {
            }
        }
        int c = 0;
        for (ChatLine x : l) if (x.getChatComponent().getUnformattedText().contains("試合開始")) c++;
        return c;
    }
}
